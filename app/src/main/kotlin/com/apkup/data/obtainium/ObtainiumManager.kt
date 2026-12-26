package com.apkup.data.obtainium

import com.apkup.data.fdroid.FDroidRepoConfig
import com.apkup.data.repomapping.ReleaseAssetFilter
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.ui.CustomFDroidRepo
import com.apkup.prefs.Prefs
import com.apkup.repository.RepoHostValidator
import com.apkup.repository.RepoMappingManager
import com.apkup.util.ApkIntegrityVerifier
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import java.net.URI
import java.net.URLDecoder
import java.util.Locale

object ObtainiumManager {

    private val gson: Gson by lazy {
        GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create()
    }

    private val URL_QUERY_TOKEN_REGEX = Regex(
        """([?&](?:private_token|access_token|token|auth|api_key|apikey|secret)=)([^&#\s]+)""",
        RegexOption.IGNORE_CASE
    )
    private val URL_BASIC_AUTH_REGEX = Regex(
        """([a-zA-Z][a-zA-Z0-9+.-]*://)([^/@\s]+)@""",
        RegexOption.IGNORE_CASE
    )
    private val AUTH_HEADER_WITH_SCHEME_REGEX = Regex(
        """(\bAuthorization\s*[:=]\s*(?:Bearer|token|Basic)\s+)([^\s,;,"']+)""",
        RegexOption.IGNORE_CASE
    )
    private val AUTH_HEADER_GENERIC_REGEX = Regex(
        """(\bAuthorization\s*[:=]\s*)([^\s,;,"']+)""",
        RegexOption.IGNORE_CASE
    )
    private val BEARER_TOKEN_REGEX = Regex(
        """(\bBearer\s+)([A-Za-z0-9._~+/=-]{4,})""",
        RegexOption.IGNORE_CASE
    )
    private val KV_SECRET_REGEX = Regex(
        """(\b(?:private_token|access_token|token|private-token|x-gitlab-token)\s*=\s*)([^\s&;,"']+)""",
        RegexOption.IGNORE_CASE
    )
    private val COLON_SECRET_REGEX = Regex(
        """(\b(?:private_token|access_token|private-token|x-gitlab-token)\s*:\s*)([^\s,;,"']+)""",
        RegexOption.IGNORE_CASE
    )

    fun redactDiagnosticUrl(rawUrl: String): String {
        if (rawUrl.isBlank()) return ""
        var clean = rawUrl.trim()
        clean = URL_BASIC_AUTH_REGEX.replace(clean, "$1[REDACTED]@")
        clean = URL_QUERY_TOKEN_REGEX.replace(clean, "$1[REDACTED]")
        return redactDiagnosticSecrets(clean)
    }

    fun redactDiagnosticSecrets(rawText: String): String {
        if (rawText.isBlank()) return ""
        var clean = rawText
        clean = URL_BASIC_AUTH_REGEX.replace(clean, "$1[REDACTED]@")
        clean = URL_QUERY_TOKEN_REGEX.replace(clean, "$1[REDACTED]")
        clean = AUTH_HEADER_WITH_SCHEME_REGEX.replace(clean, "$1[REDACTED]")
        clean = AUTH_HEADER_GENERIC_REGEX.replace(clean, "$1[REDACTED]")
        clean = BEARER_TOKEN_REGEX.replace(clean, "$1[REDACTED]")
        clean = KV_SECRET_REGEX.replace(clean, "$1[REDACTED]")
        clean = COLON_SECRET_REGEX.replace(clean, "$1[REDACTED]")
        return clean
    }

    private fun hasNonBlankString(obj: JsonObject, key: String): Boolean {
        val el = obj.get(key) ?: return false
        if (!el.isJsonPrimitive) return false
        return runCatching { el.asString.isNotBlank() }.getOrDefault(false)
    }

    private fun hasAppWatcherIndicator(obj: JsonObject): Boolean =
        obj.has("packageName") ||
            obj.has("title") ||
            obj.has("status") ||
            obj.has("versionCode")

    private fun isObtainiumAppArray(array: JsonArray): Boolean {
        if (array.size() == 0) return true
        val objects = array.mapNotNull { it.takeIf { el -> el.isJsonObject }?.asJsonObject }
        if (objects.isEmpty()) return false
        if (objects.any { hasAppWatcherIndicator(it) && !hasNonBlankString(it, "url") }) {
            return false
        }
        return objects.any { obj ->
            hasNonBlankString(obj, "url") || hasNonBlankString(obj, "overrideSource")
        }
    }

    private fun JsonObject.optStringOrEmpty(key: String): String {
        val el = get(key) ?: return ""
        if (!el.isJsonPrimitive) return ""
        return runCatching { el.asString }.getOrDefault("")
    }

    private fun JsonObject.optNullableString(key: String): String? {
        val el = get(key) ?: return null
        if (!el.isJsonPrimitive) return null
        return runCatching { el.asString }.getOrNull()
    }

    private fun JsonObject.optNullableInt(key: String): Int? {
        val el = get(key) ?: return null
        if (!el.isJsonPrimitive) return null
        val prim = el.asJsonPrimitive
        return when {
            prim.isNumber -> runCatching { prim.asInt }.getOrNull()
            prim.isString -> prim.asString.trim().toIntOrNull()
            else -> null
        }
    }

    private fun parseObtainiumEntry(element: JsonElement?): ObtainiumAppEntry? {
        if (element == null || element.isJsonNull || !element.isJsonObject) return null
        return runCatching {
            val obj = element.asJsonObject
            ObtainiumAppEntry(
                id = obj.optStringOrEmpty("id"),
                url = obj.optStringOrEmpty("url"),
                author = obj.optStringOrEmpty("author"),
                name = obj.optStringOrEmpty("name"),
                overrideSource = obj.optNullableString("overrideSource"),
                version = obj.optNullableString("version"),
                preferredApkIndex = obj.optNullableInt("preferredApkIndex"),
                additionalSettings = obj.get("additionalSettings")?.takeUnless { it.isJsonNull }
            )
        }.getOrNull()
    }

    fun isObtainiumJson(rawJson: String): Boolean {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return false

        return runCatching {
            val element: JsonElement = JsonParser.parseString(trimmed)
            when {
                element.isJsonArray -> isObtainiumAppArray(element.asJsonArray)
                element.isJsonObject -> {
                    val obj = element.asJsonObject
                    val isApkUpBackup = obj.has("customRepoBindings") ||
                        obj.has("exportedAtMillis") ||
                        obj.has("sourcePriorityOrder") ||
                        obj.has("useApkMirror") ||
                        obj.has("watchedApps") ||
                        obj.has("ignoredApps") ||
                        (obj.has("schemaVersion") && !obj.has("apps"))
                    if (isApkUpBackup) return false
                    val appsEl = obj.get("apps")
                    if (appsEl != null && appsEl.isJsonArray) {
                        isObtainiumAppArray(appsEl.asJsonArray)
                    } else false
                }
                else -> false
            }
        }.getOrDefault(false)
    }

    fun parseObtainiumApps(rawJson: String): List<ObtainiumAppEntry> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return emptyList()

        return runCatching {
            val element = JsonParser.parseString(trimmed)
            val appsArray: JsonArray = when {
                element.isJsonArray -> element.asJsonArray
                element.isJsonObject -> {
                    val appsEl = element.asJsonObject.get("apps")
                    if (appsEl != null && appsEl.isJsonArray) appsEl.asJsonArray else return@runCatching emptyList()
                }
                else -> return@runCatching emptyList()
            }
            appsArray.mapNotNull { parseObtainiumEntry(it) }
        }.getOrElse { emptyList() }
    }

    /**
     * Converts an Obtainium repository or release URL into an ApkUp [RepoBinding] (`F-03`, `F-04b`, `HIGH-03`).
     * Supports GitHub, GitLab, and Codeberg / Forgejo URLs over HTTPS (or `owner/repo` slugs) and
     * NEVER hijacks unrelated domains (such as `f-droid.org`, `apkpure.com`, `apkmirror.com`, or private LAN hosts) to GitHub.
     */
    fun convertUrlToBinding(url: String, overrideSource: String? = null): RepoBinding? {
        val raw = url.trim()
        if (raw.isBlank()) return null
        val lower = raw.lowercase(Locale.ROOT)
        val lowerSource = overrideSource?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (lower.startsWith("fdroidrepo://") ||
            lower.startsWith("fdroidrepos://") ||
            lowerSource.contains("fdroid") ||
            lowerSource.contains("apkmirror") ||
            lower.contains("f-droid.org") ||
            lower.contains("izzysoft.de") ||
            lower.contains("apkmirror.com")
        ) {
            return null
        }
        return RepoMappingManager.parseRepoUrlStatic(raw, allowLanHosts = false, hintSource = overrideSource)
    }

    /**
     * Extracts a custom F-Droid repository configuration from an Obtainium app entry if applicable.
     */
    @Suppress("SENSELESS_COMPARISON")
    fun parseFDroidRepoFromEntry(entry: ObtainiumAppEntry): CustomFDroidRepo? {
        val rawUrl = (entry.url as String?).orEmpty().trim()
        if (rawUrl.isEmpty()) return null
        val urlWithoutFragment = rawUrl.substringBefore("#").trim()
        if (urlWithoutFragment.isEmpty()) return null
        val lowerUrl = urlWithoutFragment.lowercase(Locale.ROOT)
        val lowerSource = entry.overrideSource?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val isExplicitFDroidRepoSource = lowerSource.contains("fdroid") &&
            (lowerSource.contains("thirdparty") || lowerSource.contains("repo"))
        val isFDroidScheme = lowerUrl.startsWith("fdroidrepo://") || lowerUrl.startsWith("fdroidrepos://")
        val pathWithoutQuery = urlWithoutFragment.substringBefore("?").trim().trimEnd('/')
        val isRepoPath = pathWithoutQuery.endsWith("/repo", ignoreCase = true) ||
            pathWithoutQuery.endsWith("/fdroid/repo", ignoreCase = true)
        val isFDroidPackagePage = lowerUrl.contains("/packages/") || lowerUrl.contains("/index/apk/")
        if (isFDroidPackagePage && !isFDroidScheme && !isExplicitFDroidRepoSource) {
            return null
        }
        if (!isFDroidScheme && !isExplicitFDroidRepoSource && !(lowerUrl.contains("fdroid") && isRepoPath)) {
            return null
        }

        val httpUrl = if (isFDroidScheme) {
            "https://" + pathWithoutQuery.substringAfter("://")
        } else {
            pathWithoutQuery
        }
        if (!httpUrl.startsWith("https://", ignoreCase = true)) {
            return null
        }
        val parsedUri = runCatching { URI.create(httpUrl) }.getOrNull() ?: return null
        if (parsedUri.userInfo != null) {
            return null
        }
        val parsedHost = parsedUri.host
        if (!RepoHostValidator.isAllowedRepoHost(parsedHost, allowLanHosts = false)) {
            return null
        }
        if (isOfficialStoreRepoHost(parsedHost)) {
            return null
        }

        val query = urlWithoutFragment.substringAfter("?", missingDelimiterValue = "")
        val rawFingerprintValue = query
            .split('&')
            .asSequence()
            .mapNotNull { param ->
                val eqIdx = param.indexOf('=')
                if (eqIdx <= 0) return@mapNotNull null
                val key = param.substring(0, eqIdx).trim()
                if (!key.equals("fingerprint", ignoreCase = true)) return@mapNotNull null
                param.substring(eqIdx + 1)
            }
            .firstOrNull()
            .orEmpty()
        val decodedFingerprint = runCatching {
            URLDecoder.decode(rawFingerprintValue, "UTF-8")
        }.getOrDefault(rawFingerprintValue)
        val normalizedFingerprint = FDroidRepoConfig.normalizeFingerprint(decodedFingerprint)
        val fingerprint = if (FDroidRepoConfig.isValidSha256Fingerprint(normalizedFingerprint)) {
            normalizedFingerprint.lowercase(Locale.ROOT)
        } else {
            ""
        }

        val derivedName = (entry.name as String?).orEmpty().trim().ifBlank {
            runCatching { URI(httpUrl).host?.removePrefix("www.") ?: httpUrl }.getOrDefault(httpUrl)
        }
        return CustomFDroidRepo(
            name = derivedName,
            baseUrl = httpUrl.trimEnd('/'),
            fingerprint = fingerprint,
            enabled = true
        )
    }

    private data class SeenPackageClaim(
        val index: Int,
        val sourceLabel: String,
        val sourceKey: String,
        val sanitizedUrl: String
    )

    private data class SeenRepoClaim(
        val index: Int,
        val repo: CustomFDroidRepo,
        val sanitizedUrl: String
    )

    internal fun normalizeCustomRepoKey(rawBaseUrl: String): String =
        (FDroidRepoConfig.normalizeRepoBaseUrl(rawBaseUrl) ?: rawBaseUrl.trim().trimEnd('/'))
            .lowercase(Locale.ROOT)

    private fun isOfficialFDroidHost(host: String): Boolean {
        val clean = host.trim().lowercase(Locale.ROOT)
        return clean == "f-droid.org" || clean == "www.f-droid.org"
    }

    private fun isIzzyOnDroidHost(host: String): Boolean {
        val clean = host.trim().lowercase(Locale.ROOT)
        return clean == "apt.izzysoft.de" ||
            clean.endsWith(".izzysoft.de") ||
            clean.contains("izzyondroid")
    }

    private fun isOfficialStoreRepoHost(host: String?): Boolean {
        val clean = host.orEmpty().trim().lowercase(Locale.ROOT)
        if (clean.isEmpty()) return false
        return isOfficialFDroidHost(clean) || isIzzyOnDroidHost(clean)
    }

    private fun isApkMirrorHost(host: String): Boolean {
        val clean = host.trim().lowercase(Locale.ROOT)
        return clean == "apkmirror.com" || clean.endsWith(".apkmirror.com")
    }

    private fun isUnsafeOrInvalidUrl(entryUrl: String, parsedHost: String): Boolean {
        if (entryUrl.isBlank()) return true
        val uri = runCatching { URI.create(entryUrl) }.getOrNull() ?: return true
        if (uri.userInfo != null || uri.port != -1) return true
        val scheme = uri.scheme
        if (scheme == null || !scheme.equals("https", ignoreCase = true)) return true
        if (parsedHost.isBlank()) return true
        return !RepoHostValidator.isAllowedRepoHost(parsedHost, allowLanHosts = false)
    }

    /**
     * Builds a lossless, interactive preview for the Obtainium import sheet.
     * Guarantees strict reconciliation: every entry in [parseObtainiumApps] is counted exactly once.
     */
    @Suppress("SENSELESS_COMPARISON")
    fun buildImportPreview(
        rawJson: String,
        installedPackageNames: Set<String>
    ): ObtainiumImportPreview {
        val entries = parseObtainiumApps(rawJson)
        val matchedBindings = linkedMapOf<String, RepoBinding>()
        val matchedNames = linkedMapOf<String, String>()
        val matchedFDroidInstalled = mutableListOf<ObtainiumMatchedApp>()
        val matchedIzzyInstalled = mutableListOf<ObtainiumMatchedApp>()
        val watchedCandidates = mutableListOf<ObtainiumWatchedCandidate>()
        val fDroidRepos = linkedMapOf<String, SeenRepoClaim>()
        val preReleasePackages = linkedSetOf<String>()
        val skippedEntries = mutableListOf<ObtainiumSkippedEntry>()
        val duplicateConflicts = mutableListOf<ObtainiumDuplicateConflict>()
        val repoFingerprintConflicts = mutableListOf<ObtainiumRepoFingerprintConflict>()
        val itemResults = mutableListOf<ObtainiumImportItemResult>()
        val outcomeCounts = linkedMapOf<ObtainiumItemOutcome, Int>()
        val seenPackages = linkedMapOf<String, SeenPackageClaim>()
        var enableOfficialFDroid = false
        var enableIzzyOnDroid = false

        fun recordOutcome(item: ObtainiumImportItemResult) {
            itemResults.add(item)
            outcomeCounts[item.outcome] = (outcomeCounts[item.outcome] ?: 0) + 1
        }

        entries.forEachIndexed { index, entry ->
            val pkg = (entry.id as String?).orEmpty().trim()
            val entryUrl = (entry.url as String?).orEmpty().trim()
            val entryName = (entry.name as String?).orEmpty().trim()
            val sanitizedUrl = redactDiagnosticUrl(entryUrl)
            val parsedHost = runCatching { URI.create(entryUrl).host?.lowercase(Locale.ROOT) }
                .getOrNull()
                .orEmpty()
            val displayName = entryName.ifBlank { pkg.ifBlank { "?" } }

            val parsedSettings = parseAdditionalSettings(entry.additionalSettings)
            if (parsedSettings.trackOnly) {
                skippedEntries.add(
                    ObtainiumSkippedEntry(
                        appName = displayName,
                        packageId = pkg,
                        host = parsedHost,
                        reason = ObtainiumSkipReason.UNSUPPORTED_SOURCE,
                        detail = ObtainiumSkipDetail.TRACK_ONLY
                    )
                )
                recordOutcome(
                    ObtainiumImportItemResult(
                        index = index,
                        packageName = pkg,
                        appName = displayName,
                        sanitizedUrl = sanitizedUrl,
                        host = parsedHost,
                        overrideSource = entry.overrideSource,
                        outcome = ObtainiumItemOutcome.TRACK_ONLY,
                        reasonDetail = "Entry marked trackOnly in Obtainium settings"
                    )
                )
                return@forEachIndexed
            }

            val repo = parseFDroidRepoFromEntry(entry)
            if (repo != null) {
                val repoKey = normalizeCustomRepoKey(repo.baseUrl)
                val existingRepo = fDroidRepos[repoKey]
                if (existingRepo == null) {
                    fDroidRepos[repoKey] = SeenRepoClaim(index = index, repo = repo, sanitizedUrl = sanitizedUrl)
                } else {
                    val existingFp = existingRepo.repo.fingerprint.trim().lowercase(Locale.ROOT)
                    val newFp = repo.fingerprint.trim().lowercase(Locale.ROOT)
                    val hasFingerprintConflict = existingFp.isNotEmpty() && newFp.isNotEmpty() && existingFp != newFp
                    if (hasFingerprintConflict) {
                        repoFingerprintConflicts.add(
                            ObtainiumRepoFingerprintConflict(
                                normalizedBaseUrl = repoKey,
                                primaryName = existingRepo.repo.name,
                                primaryFingerprint = existingFp,
                                conflictingName = repo.name,
                                conflictingFingerprint = newFp,
                                primaryIndex = existingRepo.index,
                                conflictingIndex = index
                            )
                        )
                        duplicateConflicts.add(
                            ObtainiumDuplicateConflict(
                                packageName = pkg.ifBlank { repoKey },
                                appName = repo.name,
                                primaryIndex = existingRepo.index,
                                primarySourceLabel = "F-Droid Repo",
                                primaryUrl = existingRepo.sanitizedUrl,
                                conflictingIndex = index,
                                conflictingSourceLabel = "F-Droid Repo",
                                conflictingUrl = sanitizedUrl,
                                isMultiSourceConflict = true
                            )
                        )
                        recordOutcome(
                            ObtainiumImportItemResult(
                                index = index,
                                packageName = pkg,
                                appName = repo.name,
                                sanitizedUrl = sanitizedUrl,
                                host = parsedHost,
                                overrideSource = entry.overrideSource,
                                outcome = ObtainiumItemOutcome.DUPLICATE_CONFLICT,
                                reasonDetail = "Custom F-Droid repo fingerprint conflict on $repoKey",
                                conflictingWithIndex = existingRepo.index
                            )
                        )
                        return@forEachIndexed
                    } else if (existingFp.isEmpty() &&
                        newFp.isNotEmpty() &&
                        FDroidRepoConfig.isValidSha256Fingerprint(FDroidRepoConfig.normalizeFingerprint(newFp))
                    ) {
                        fDroidRepos[repoKey] = existingRepo.copy(
                            repo = existingRepo.repo.copy(fingerprint = newFp)
                        )
                    }
                }

                if (!ApkIntegrityVerifier.isValidPackageName(pkg)) {
                    recordOutcome(
                        ObtainiumImportItemResult(
                            index = index,
                            packageName = pkg,
                            appName = repo.name,
                            sanitizedUrl = sanitizedUrl,
                            host = parsedHost,
                            overrideSource = entry.overrideSource,
                            outcome = ObtainiumItemOutcome.CUSTOM_FDROID_REPO,
                            reasonDetail = "Custom F-Droid repository detected"
                        )
                    )
                    return@forEachIndexed
                }

                val customSourceKey = "custom_fdroid:$repoKey"
                val existingPkg = seenPackages[pkg]
                if (existingPkg != null) {
                    duplicateConflicts.add(
                        ObtainiumDuplicateConflict(
                            packageName = pkg,
                            appName = displayName,
                            primaryIndex = existingPkg.index,
                            primarySourceLabel = existingPkg.sourceLabel,
                            primaryUrl = existingPkg.sanitizedUrl,
                            conflictingIndex = index,
                            conflictingSourceLabel = "F-Droid Repo",
                            conflictingUrl = sanitizedUrl,
                            isMultiSourceConflict = existingPkg.sourceKey != customSourceKey
                        )
                    )
                    recordOutcome(
                        ObtainiumImportItemResult(
                            index = index,
                            packageName = pkg,
                            appName = displayName,
                            sanitizedUrl = sanitizedUrl,
                            host = parsedHost,
                            overrideSource = entry.overrideSource,
                            outcome = ObtainiumItemOutcome.DUPLICATE_CONFLICT,
                            reasonDetail = "Duplicate package entry (already claimed by ${existingPkg.sourceLabel})",
                            conflictingWithIndex = existingPkg.index
                        )
                    )
                    return@forEachIndexed
                }

                seenPackages[pkg] = SeenPackageClaim(
                    index = index,
                    sourceLabel = "F-Droid Repo",
                    sourceKey = customSourceKey,
                    sanitizedUrl = sanitizedUrl
                )
                if (parsedSettings.includePrereleases) {
                    preReleasePackages.add(pkg)
                }

                if (pkg in installedPackageNames) {
                    recordOutcome(
                        ObtainiumImportItemResult(
                            index = index,
                            packageName = pkg,
                            appName = repo.name,
                            sanitizedUrl = sanitizedUrl,
                            host = parsedHost,
                            overrideSource = entry.overrideSource,
                            outcome = ObtainiumItemOutcome.CUSTOM_FDROID_REPO,
                            reasonDetail = "Custom F-Droid repository detected"
                        )
                    )
                } else {
                    watchedCandidates.add(
                        ObtainiumWatchedCandidate(
                            packageName = pkg,
                            appName = entryName.ifBlank { pkg },
                            repoUrl = repo.baseUrl,
                            binding = null,
                            sourceType = ObtainiumWatchedSourceType.CUSTOM_FDROID_REPO,
                            customFDroidRepoKey = repoKey
                        )
                    )
                    recordOutcome(
                        ObtainiumImportItemResult(
                            index = index,
                            packageName = pkg,
                            appName = displayName,
                            sanitizedUrl = sanitizedUrl,
                            host = parsedHost,
                            overrideSource = entry.overrideSource,
                            outcome = ObtainiumItemOutcome.WATCHLIST_CANDIDATE,
                            reasonDetail = "Uninstalled custom F-Droid repo watchlist candidate (${repo.name})"
                        )
                    )
                }
                return@forEachIndexed
            }

            if (!ApkIntegrityVerifier.isValidPackageName(pkg)) {
                skippedEntries.add(
                    ObtainiumSkippedEntry(
                        appName = displayName,
                        packageId = pkg,
                        host = parsedHost,
                        reason = ObtainiumSkipReason.INVALID_PACKAGE_ID
                    )
                )
                recordOutcome(
                    ObtainiumImportItemResult(
                        index = index,
                        packageName = pkg,
                        appName = displayName,
                        sanitizedUrl = sanitizedUrl,
                        host = parsedHost,
                        overrideSource = entry.overrideSource,
                        outcome = ObtainiumItemOutcome.INVALID_PACKAGE_ID,
                        reasonDetail = "Invalid Android package ID"
                    )
                )
                return@forEachIndexed
            }

            when (detectSpecialStore(entryUrl, entry.overrideSource)) {
                SpecialStoreType.FDROID_OFFICIAL -> {
                    enableOfficialFDroid = true
                    val existing = seenPackages[pkg]
                    if (existing != null) {
                        duplicateConflicts.add(
                            ObtainiumDuplicateConflict(
                                packageName = pkg,
                                appName = displayName,
                                primaryIndex = existing.index,
                                primarySourceLabel = existing.sourceLabel,
                                primaryUrl = existing.sanitizedUrl,
                                conflictingIndex = index,
                                conflictingSourceLabel = "F-Droid",
                                conflictingUrl = sanitizedUrl,
                                isMultiSourceConflict = existing.sourceKey != "fdroid_official"
                            )
                        )
                        recordOutcome(
                            ObtainiumImportItemResult(
                                index = index,
                                packageName = pkg,
                                appName = displayName,
                                sanitizedUrl = sanitizedUrl,
                                host = parsedHost,
                                overrideSource = entry.overrideSource,
                                outcome = ObtainiumItemOutcome.DUPLICATE_CONFLICT,
                                reasonDetail = "Duplicate package entry (already claimed by ${existing.sourceLabel})",
                                conflictingWithIndex = existing.index
                            )
                        )
                        return@forEachIndexed
                    }
                    seenPackages[pkg] = SeenPackageClaim(
                        index = index,
                        sourceLabel = "F-Droid",
                        sourceKey = "fdroid_official",
                        sanitizedUrl = sanitizedUrl
                    )
                    if (parsedSettings.includePrereleases) {
                        preReleasePackages.add(pkg)
                    }
                    if (pkg in installedPackageNames) {
                        matchedFDroidInstalled.add(
                            ObtainiumMatchedApp(
                                packageName = pkg,
                                appName = entryName.ifBlank { pkg }
                            )
                        )
                        recordOutcome(
                            ObtainiumImportItemResult(
                                index = index,
                                packageName = pkg,
                                appName = displayName,
                                sanitizedUrl = sanitizedUrl,
                                host = parsedHost,
                                overrideSource = entry.overrideSource,
                                outcome = ObtainiumItemOutcome.IMPORTED_FDROID,
                                reasonDetail = "Installed app matched to official F-Droid"
                            )
                        )
                    } else {
                        watchedCandidates.add(
                            ObtainiumWatchedCandidate(
                                packageName = pkg,
                                appName = entryName.ifBlank { pkg },
                                repoUrl = sanitizedUrl,
                                binding = null,
                                sourceType = ObtainiumWatchedSourceType.FDROID_OFFICIAL
                            )
                        )
                        recordOutcome(
                            ObtainiumImportItemResult(
                                index = index,
                                packageName = pkg,
                                appName = displayName,
                                sanitizedUrl = sanitizedUrl,
                                host = parsedHost,
                                overrideSource = entry.overrideSource,
                                outcome = ObtainiumItemOutcome.WATCHLIST_CANDIDATE,
                                reasonDetail = "Uninstalled F-Droid watchlist candidate"
                            )
                        )
                    }
                    return@forEachIndexed
                }
                SpecialStoreType.IZZYONDROID -> {
                    enableIzzyOnDroid = true
                    val existing = seenPackages[pkg]
                    if (existing != null) {
                        duplicateConflicts.add(
                            ObtainiumDuplicateConflict(
                                packageName = pkg,
                                appName = displayName,
                                primaryIndex = existing.index,
                                primarySourceLabel = existing.sourceLabel,
                                primaryUrl = existing.sanitizedUrl,
                                conflictingIndex = index,
                                conflictingSourceLabel = "IzzyOnDroid",
                                conflictingUrl = sanitizedUrl,
                                isMultiSourceConflict = existing.sourceKey != "izzyondroid"
                            )
                        )
                        recordOutcome(
                            ObtainiumImportItemResult(
                                index = index,
                                packageName = pkg,
                                appName = displayName,
                                sanitizedUrl = sanitizedUrl,
                                host = parsedHost,
                                overrideSource = entry.overrideSource,
                                outcome = ObtainiumItemOutcome.DUPLICATE_CONFLICT,
                                reasonDetail = "Duplicate package entry (already claimed by ${existing.sourceLabel})",
                                conflictingWithIndex = existing.index
                            )
                        )
                        return@forEachIndexed
                    }
                    seenPackages[pkg] = SeenPackageClaim(
                        index = index,
                        sourceLabel = "IzzyOnDroid",
                        sourceKey = "izzyondroid",
                        sanitizedUrl = sanitizedUrl
                    )
                    if (parsedSettings.includePrereleases) {
                        preReleasePackages.add(pkg)
                    }
                    if (pkg in installedPackageNames) {
                        matchedIzzyInstalled.add(
                            ObtainiumMatchedApp(
                                packageName = pkg,
                                appName = entryName.ifBlank { pkg }
                            )
                        )
                        recordOutcome(
                            ObtainiumImportItemResult(
                                index = index,
                                packageName = pkg,
                                appName = displayName,
                                sanitizedUrl = sanitizedUrl,
                                host = parsedHost,
                                overrideSource = entry.overrideSource,
                                outcome = ObtainiumItemOutcome.IMPORTED_IZZY,
                                reasonDetail = "Installed app matched to IzzyOnDroid"
                            )
                        )
                    } else {
                        watchedCandidates.add(
                            ObtainiumWatchedCandidate(
                                packageName = pkg,
                                appName = entryName.ifBlank { pkg },
                                repoUrl = sanitizedUrl,
                                binding = null,
                                sourceType = ObtainiumWatchedSourceType.IZZYONDROID
                            )
                        )
                        recordOutcome(
                            ObtainiumImportItemResult(
                                index = index,
                                packageName = pkg,
                                appName = displayName,
                                sanitizedUrl = sanitizedUrl,
                                host = parsedHost,
                                overrideSource = entry.overrideSource,
                                outcome = ObtainiumItemOutcome.WATCHLIST_CANDIDATE,
                                reasonDetail = "Uninstalled IzzyOnDroid watchlist candidate"
                            )
                        )
                    }
                    return@forEachIndexed
                }
                SpecialStoreType.NONE -> Unit
            }

            val baseBinding = convertUrlToBinding(entryUrl, entry.overrideSource)
            if (baseBinding == null) {
                val unsafeOrInvalid = isUnsafeOrInvalidUrl(entryUrl, parsedHost)
                val isApkMirror = !unsafeOrInvalid &&
                    (isApkMirrorHost(parsedHost) || entry.overrideSource?.contains("apkmirror", ignoreCase = true) == true)
                val skipReason = if (unsafeOrInvalid) {
                    ObtainiumSkipReason.INVALID_OR_UNSAFE_URL
                } else {
                    ObtainiumSkipReason.UNSUPPORTED_SOURCE
                }
                val skipDetail = if (isApkMirror) {
                    ObtainiumSkipDetail.APK_MIRROR_UNSUPPORTED
                } else {
                    ObtainiumSkipDetail.NONE
                }
                val outcome = when {
                    unsafeOrInvalid -> ObtainiumItemOutcome.INVALID_OR_UNSAFE_URL
                    isApkMirror -> ObtainiumItemOutcome.UNSUPPORTED_APKMIRROR
                    else -> ObtainiumItemOutcome.UNSUPPORTED_SOURCE
                }
                skippedEntries.add(
                    ObtainiumSkippedEntry(
                        appName = displayName,
                        packageId = pkg,
                        host = parsedHost,
                        reason = skipReason,
                        detail = skipDetail
                    )
                )
                recordOutcome(
                    ObtainiumImportItemResult(
                        index = index,
                        packageName = pkg,
                        appName = displayName,
                        sanitizedUrl = sanitizedUrl,
                        host = parsedHost,
                        overrideSource = entry.overrideSource,
                        outcome = outcome,
                        reasonDetail = when (outcome) {
                            ObtainiumItemOutcome.UNSUPPORTED_APKMIRROR -> "APKMirror URL is not importable as an Obtainium binding"
                            ObtainiumItemOutcome.INVALID_OR_UNSAFE_URL -> "Invalid, non-HTTPS, credential-bearing, or unsafe host URL"
                            else -> "Unsupported source domain ($parsedHost)"
                        }
                    )
                )
                return@forEachIndexed
            }

            val filterRegex = parsedSettings.apkFilterRegex
            val binding = if (filterRegex != null) baseBinding.copy(assetFilterRegex = filterRegex) else baseBinding
            val existing = seenPackages[pkg]
            if (existing != null) {
                duplicateConflicts.add(
                    ObtainiumDuplicateConflict(
                        packageName = pkg,
                        appName = displayName,
                        primaryIndex = existing.index,
                        primarySourceLabel = existing.sourceLabel,
                        primaryUrl = existing.sanitizedUrl,
                        conflictingIndex = index,
                        conflictingSourceLabel = binding.type,
                        conflictingUrl = sanitizedUrl,
                        isMultiSourceConflict = existing.sourceKey != binding.canonicalKey()
                    )
                )
                recordOutcome(
                    ObtainiumImportItemResult(
                        index = index,
                        packageName = pkg,
                        appName = displayName,
                        sanitizedUrl = sanitizedUrl,
                        host = parsedHost,
                        overrideSource = entry.overrideSource,
                        outcome = ObtainiumItemOutcome.DUPLICATE_CONFLICT,
                        reasonDetail = "Duplicate package entry (already claimed by ${existing.sourceLabel})",
                        conflictingWithIndex = existing.index
                    )
                )
                return@forEachIndexed
            }

            seenPackages[pkg] = SeenPackageClaim(
                index = index,
                sourceLabel = binding.type,
                sourceKey = binding.canonicalKey(),
                sanitizedUrl = sanitizedUrl
            )
            if (parsedSettings.includePrereleases) {
                preReleasePackages.add(pkg)
            }

            if (pkg in installedPackageNames) {
                matchedBindings[pkg] = binding
                if (entryName.isNotBlank()) {
                    matchedNames[pkg] = entryName
                }
                recordOutcome(
                    ObtainiumImportItemResult(
                        index = index,
                        packageName = pkg,
                        appName = displayName,
                        sanitizedUrl = sanitizedUrl,
                        host = parsedHost,
                        overrideSource = entry.overrideSource,
                        outcome = ObtainiumItemOutcome.IMPORTED_INSTALLED,
                        reasonDetail = "Installed app matched to ${binding.type} (${binding.repo})"
                    )
                )
            } else {
                watchedCandidates.add(
                    ObtainiumWatchedCandidate(
                        packageName = pkg,
                        appName = entryName.ifBlank { pkg },
                        repoUrl = sanitizedUrl,
                        binding = binding,
                        sourceType = ObtainiumWatchedSourceType.GIT_FORGE
                    )
                )
                recordOutcome(
                    ObtainiumImportItemResult(
                        index = index,
                        packageName = pkg,
                        appName = displayName,
                        sanitizedUrl = sanitizedUrl,
                        host = parsedHost,
                        overrideSource = entry.overrideSource,
                        outcome = ObtainiumItemOutcome.WATCHLIST_CANDIDATE,
                        reasonDetail = "Uninstalled ${binding.type} watchlist candidate (${binding.repo})"
                    )
                )
            }
        }

        return ObtainiumImportPreview(
            totalEntries = entries.size,
            matchedInstalledBindings = matchedBindings,
            matchedInstalledNames = matchedNames,
            matchedFDroidInstalledApps = matchedFDroidInstalled,
            matchedIzzyInstalledApps = matchedIzzyInstalled,
            uninstalledCandidateApps = watchedCandidates,
            detectedFDroidRepos = fDroidRepos.values.map { it.repo },
            skippedEntriesCount = skippedEntries.size,
            skippedEntries = skippedEntries,
            preReleasePackages = preReleasePackages,
            enableOfficialFDroid = enableOfficialFDroid,
            enableIzzyOnDroid = enableIzzyOnDroid,
            duplicateConflicts = duplicateConflicts,
            repoFingerprintConflicts = repoFingerprintConflicts,
            itemResults = itemResults,
            outcomeCounts = outcomeCounts
        )
    }

    internal data class ParsedAdditionalSettings(
        val apkFilterRegex: String? = null,
        val includePrereleases: Boolean = false,
        val trackOnly: Boolean = false
    )

    private fun JsonObject.readBooleanFlag(key: String): Boolean {
        val el = get(key) ?: return false
        if (!el.isJsonPrimitive) return false
        val prim = el.asJsonPrimitive
        return when {
            prim.isBoolean -> runCatching { prim.asBoolean }.getOrDefault(false)
            prim.isString -> prim.asString.trim().equals("true", ignoreCase = true)
            else -> false
        }
    }

    internal fun parseAdditionalSettings(additionalSettings: JsonElement?): ParsedAdditionalSettings {
        if (additionalSettings == null || additionalSettings.isJsonNull) {
            return ParsedAdditionalSettings()
        }
        return runCatching {
            val obj = when {
                additionalSettings.isJsonObject -> additionalSettings.asJsonObject
                additionalSettings.isJsonPrimitive && additionalSettings.asJsonPrimitive.isString -> {
                    val raw = additionalSettings.asString.trim()
                    if (raw.isEmpty()) return@runCatching ParsedAdditionalSettings()
                    var parsed = JsonParser.parseString(raw)
                    if (parsed.isJsonPrimitive && parsed.asJsonPrimitive.isString) {
                        val inner = parsed.asString.trim()
                        if (inner.startsWith("{")) {
                            parsed = JsonParser.parseString(inner)
                        }
                    }
                    if (parsed.isJsonObject) parsed.asJsonObject else return@runCatching ParsedAdditionalSettings()
                }
                else -> return@runCatching ParsedAdditionalSettings()
            }

            val includePrereleases = obj.readBooleanFlag("includePrereleases")
            val invertApkFilter = obj.readBooleanFlag("invertAPKFilter")
            val trackOnly = obj.readBooleanFlag("trackOnly")
            val rawRegex = obj.get("apkFilterRegEx")
                ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                ?.asString
                ?.trim()
                ?.takeIf { it.isNotEmpty() }

            val resolvedRegex = if (rawRegex != null && ReleaseAssetFilter.isValidRegex(rawRegex)) {
                if (!invertApkFilter) {
                    rawRegex
                } else {
                    val inverted = "^(?!.*(?:$rawRegex)).*$"
                    if (ReleaseAssetFilter.isValidRegex(inverted)) inverted else null
                }
            } else {
                null
            }
            ParsedAdditionalSettings(
                apkFilterRegex = resolvedRegex,
                includePrereleases = includePrereleases,
                trackOnly = trackOnly
            )
        }.getOrElse { ParsedAdditionalSettings() }
    }

    internal enum class SpecialStoreType {
        FDROID_OFFICIAL,
        IZZYONDROID,
        NONE
    }

    internal fun detectSpecialStore(url: String?, overrideSource: String?): SpecialStoreType {
        val host = runCatching { URI.create(url.orEmpty().trim()).host?.lowercase(Locale.ROOT) }.getOrNull().orEmpty()
        val src = overrideSource.orEmpty().lowercase(Locale.ROOT)
        return when {
            isIzzyOnDroidHost(host) ->
                SpecialStoreType.IZZYONDROID
            isOfficialFDroidHost(host) || src == "fdroid" ->
                SpecialStoreType.FDROID_OFFICIAL
            else -> SpecialStoreType.NONE
        }
    }

    /**
     * Imports an Obtainium JSON payload (`F-03`) with lossless duplicate/conflict tracking:
     * - Maps supported GitHub / GitLab / Codeberg repositories into [RepoMappingManager] (first-wins, no silent overwrite).
     * - Automatically activates F-Droid / IzzyOnDroid in [prefs] when F-Droid / Izzy URLs are present.
     * - Handles `trackOnly`, `apkmirror.com`, and unsupported/unsafe domains cleanly with full reconciliation.
     */
    @Suppress("SENSELESS_COMPARISON")
    fun importObtainium(
        rawJson: String,
        repoMappingManager: RepoMappingManager? = null,
        prefs: Prefs? = null
    ): ObtainiumImportResult {
        val apps = parseObtainiumApps(rawJson)
        if (apps.isEmpty()) {
            return ObtainiumImportResult()
        }

        val newBindings = linkedMapOf<String, RepoBinding>()
        val importedPackages = mutableListOf<String>()
        val unsupportedDomains = linkedSetOf<String>()
        val duplicateConflicts = mutableListOf<ObtainiumDuplicateConflict>()
        val repoFingerprintConflicts = mutableListOf<ObtainiumRepoFingerprintConflict>()
        val itemResults = mutableListOf<ObtainiumImportItemResult>()
        val outcomeCounts = linkedMapOf<ObtainiumItemOutcome, Int>()
        val seenPackages = linkedMapOf<String, SeenPackageClaim>()
        val seenRepos = linkedMapOf<String, SeenRepoClaim>()
        var skipped = 0
        var fdroidCount = 0
        var izzyCount = 0
        var trackOnlyCount = 0
        var apkMirrorCount = 0

        fun recordOutcome(item: ObtainiumImportItemResult) {
            itemResults.add(item)
            outcomeCounts[item.outcome] = (outcomeCounts[item.outcome] ?: 0) + 1
        }

        apps.forEachIndexed { index, app ->
            val packageName = (app.id as String?).orEmpty().trim()
            val rawUrl = (app.url as String?).orEmpty().trim()
            val appName = (app.name as String?).orEmpty().trim().ifBlank { packageName.ifBlank { "?" } }
            val sanitizedUrl = redactDiagnosticUrl(rawUrl)
            val parsedHost = runCatching { URI.create(rawUrl).host?.lowercase(Locale.ROOT) }
                .getOrNull()
                .orEmpty()

            val parsedSettings = parseAdditionalSettings(app.additionalSettings)
            if (parsedSettings.trackOnly) {
                skipped++
                trackOnlyCount++
                recordOutcome(
                    ObtainiumImportItemResult(
                        index = index,
                        packageName = packageName,
                        appName = appName,
                        sanitizedUrl = sanitizedUrl,
                        host = parsedHost,
                        overrideSource = app.overrideSource,
                        outcome = ObtainiumItemOutcome.TRACK_ONLY,
                        reasonDetail = "Entry marked trackOnly in Obtainium settings"
                    )
                )
                return@forEachIndexed
            }

            val repo = parseFDroidRepoFromEntry(app)
            if (repo != null) {
                val repoKey = normalizeCustomRepoKey(repo.baseUrl)
                val existingRepo = seenRepos[repoKey]
                if (existingRepo == null) {
                    seenRepos[repoKey] = SeenRepoClaim(index = index, repo = repo, sanitizedUrl = sanitizedUrl)
                } else {
                    val existingFp = existingRepo.repo.fingerprint.trim().lowercase(Locale.ROOT)
                    val newFp = repo.fingerprint.trim().lowercase(Locale.ROOT)
                    val hasFingerprintConflict = existingFp.isNotEmpty() && newFp.isNotEmpty() && existingFp != newFp
                    if (hasFingerprintConflict) {
                        repoFingerprintConflicts.add(
                            ObtainiumRepoFingerprintConflict(
                                normalizedBaseUrl = repoKey,
                                primaryName = existingRepo.repo.name,
                                primaryFingerprint = existingFp,
                                conflictingName = repo.name,
                                conflictingFingerprint = newFp,
                                primaryIndex = existingRepo.index,
                                conflictingIndex = index
                            )
                        )
                        duplicateConflicts.add(
                            ObtainiumDuplicateConflict(
                                packageName = packageName.ifBlank { repoKey },
                                appName = repo.name,
                                primaryIndex = existingRepo.index,
                                primarySourceLabel = "F-Droid Repo",
                                primaryUrl = existingRepo.sanitizedUrl,
                                conflictingIndex = index,
                                conflictingSourceLabel = "F-Droid Repo",
                                conflictingUrl = sanitizedUrl,
                                isMultiSourceConflict = true
                            )
                        )
                        recordOutcome(
                            ObtainiumImportItemResult(
                                index = index,
                                packageName = packageName,
                                appName = repo.name,
                                sanitizedUrl = sanitizedUrl,
                                host = parsedHost,
                                overrideSource = app.overrideSource,
                                outcome = ObtainiumItemOutcome.DUPLICATE_CONFLICT,
                                reasonDetail = "Custom F-Droid repo fingerprint conflict on $repoKey",
                                conflictingWithIndex = existingRepo.index
                            )
                        )
                        return@forEachIndexed
                    } else if (existingFp.isEmpty() &&
                        newFp.isNotEmpty() &&
                        FDroidRepoConfig.isValidSha256Fingerprint(FDroidRepoConfig.normalizeFingerprint(newFp))
                    ) {
                        seenRepos[repoKey] = existingRepo.copy(
                            repo = existingRepo.repo.copy(fingerprint = newFp)
                        )
                    }
                }

                if (ApkIntegrityVerifier.isValidPackageName(packageName)) {
                    val customSourceKey = "custom_fdroid:$repoKey"
                    val existingPkg = seenPackages[packageName]
                    if (existingPkg != null) {
                        duplicateConflicts.add(
                            ObtainiumDuplicateConflict(
                                packageName = packageName,
                                appName = appName,
                                primaryIndex = existingPkg.index,
                                primarySourceLabel = existingPkg.sourceLabel,
                                primaryUrl = existingPkg.sanitizedUrl,
                                conflictingIndex = index,
                                conflictingSourceLabel = "F-Droid Repo",
                                conflictingUrl = sanitizedUrl,
                                isMultiSourceConflict = existingPkg.sourceKey != customSourceKey
                            )
                        )
                        recordOutcome(
                            ObtainiumImportItemResult(
                                index = index,
                                packageName = packageName,
                                appName = appName,
                                sanitizedUrl = sanitizedUrl,
                                host = parsedHost,
                                overrideSource = app.overrideSource,
                                outcome = ObtainiumItemOutcome.DUPLICATE_CONFLICT,
                                reasonDetail = "Duplicate package entry (already claimed by ${existingPkg.sourceLabel})",
                                conflictingWithIndex = existingPkg.index
                            )
                        )
                        return@forEachIndexed
                    }
                    seenPackages[packageName] = SeenPackageClaim(
                        index = index,
                        sourceLabel = "F-Droid Repo",
                        sourceKey = customSourceKey,
                        sanitizedUrl = sanitizedUrl
                    )
                    if (parsedSettings.includePrereleases) {
                        prefs?.setAppPreReleaseOverride(packageName, com.apkup.data.ui.PreReleaseOverride.ALLOW)
                    }
                }

                recordOutcome(
                    ObtainiumImportItemResult(
                        index = index,
                        packageName = packageName,
                        appName = repo.name,
                        sanitizedUrl = sanitizedUrl,
                        host = parsedHost,
                        overrideSource = app.overrideSource,
                        outcome = ObtainiumItemOutcome.CUSTOM_FDROID_REPO,
                        reasonDetail = "Custom F-Droid repository detected"
                    )
                )
                return@forEachIndexed
            }

            if (!ApkIntegrityVerifier.isValidPackageName(packageName)) {
                skipped++
                recordOutcome(
                    ObtainiumImportItemResult(
                        index = index,
                        packageName = packageName,
                        appName = appName,
                        sanitizedUrl = sanitizedUrl,
                        host = parsedHost,
                        overrideSource = app.overrideSource,
                        outcome = ObtainiumItemOutcome.INVALID_PACKAGE_ID,
                        reasonDetail = "Invalid Android package ID"
                    )
                )
                return@forEachIndexed
            }

            when (detectSpecialStore(rawUrl, app.overrideSource)) {
                SpecialStoreType.FDROID_OFFICIAL -> {
                    val existing = seenPackages[packageName]
                    if (existing != null) {
                        duplicateConflicts.add(
                            ObtainiumDuplicateConflict(
                                packageName = packageName,
                                appName = appName,
                                primaryIndex = existing.index,
                                primarySourceLabel = existing.sourceLabel,
                                primaryUrl = existing.sanitizedUrl,
                                conflictingIndex = index,
                                conflictingSourceLabel = "F-Droid",
                                conflictingUrl = sanitizedUrl,
                                isMultiSourceConflict = existing.sourceKey != "fdroid_official"
                            )
                        )
                        recordOutcome(
                            ObtainiumImportItemResult(
                                index = index,
                                packageName = packageName,
                                appName = appName,
                                sanitizedUrl = sanitizedUrl,
                                host = parsedHost,
                                overrideSource = app.overrideSource,
                                outcome = ObtainiumItemOutcome.DUPLICATE_CONFLICT,
                                reasonDetail = "Duplicate package entry (already claimed by ${existing.sourceLabel})",
                                conflictingWithIndex = existing.index
                            )
                        )
                        return@forEachIndexed
                    }
                    seenPackages[packageName] = SeenPackageClaim(index, "F-Droid", "fdroid_official", sanitizedUrl)
                    fdroidCount++
                    importedPackages.add(packageName)
                    if (parsedSettings.includePrereleases) {
                        prefs?.setAppPreReleaseOverride(packageName, com.apkup.data.ui.PreReleaseOverride.ALLOW)
                    }
                    recordOutcome(
                        ObtainiumImportItemResult(
                            index = index,
                            packageName = packageName,
                            appName = appName,
                            sanitizedUrl = sanitizedUrl,
                            host = parsedHost,
                            overrideSource = app.overrideSource,
                            outcome = ObtainiumItemOutcome.IMPORTED_FDROID,
                            reasonDetail = "Matched to official F-Droid"
                        )
                    )
                    return@forEachIndexed
                }
                SpecialStoreType.IZZYONDROID -> {
                    val existing = seenPackages[packageName]
                    if (existing != null) {
                        duplicateConflicts.add(
                            ObtainiumDuplicateConflict(
                                packageName = packageName,
                                appName = appName,
                                primaryIndex = existing.index,
                                primarySourceLabel = existing.sourceLabel,
                                primaryUrl = existing.sanitizedUrl,
                                conflictingIndex = index,
                                conflictingSourceLabel = "IzzyOnDroid",
                                conflictingUrl = sanitizedUrl,
                                isMultiSourceConflict = existing.sourceKey != "izzyondroid"
                            )
                        )
                        recordOutcome(
                            ObtainiumImportItemResult(
                                index = index,
                                packageName = packageName,
                                appName = appName,
                                sanitizedUrl = sanitizedUrl,
                                host = parsedHost,
                                overrideSource = app.overrideSource,
                                outcome = ObtainiumItemOutcome.DUPLICATE_CONFLICT,
                                reasonDetail = "Duplicate package entry (already claimed by ${existing.sourceLabel})",
                                conflictingWithIndex = existing.index
                            )
                        )
                        return@forEachIndexed
                    }
                    seenPackages[packageName] = SeenPackageClaim(index, "IzzyOnDroid", "izzyondroid", sanitizedUrl)
                    izzyCount++
                    importedPackages.add(packageName)
                    if (parsedSettings.includePrereleases) {
                        prefs?.setAppPreReleaseOverride(packageName, com.apkup.data.ui.PreReleaseOverride.ALLOW)
                    }
                    recordOutcome(
                        ObtainiumImportItemResult(
                            index = index,
                            packageName = packageName,
                            appName = appName,
                            sanitizedUrl = sanitizedUrl,
                            host = parsedHost,
                            overrideSource = app.overrideSource,
                            outcome = ObtainiumItemOutcome.IMPORTED_IZZY,
                            reasonDetail = "Matched to IzzyOnDroid"
                        )
                    )
                    return@forEachIndexed
                }
                SpecialStoreType.NONE -> Unit
            }

            val binding = convertUrlToBinding(rawUrl, app.overrideSource)
            if (binding != null) {
                val filterRegex = parsedSettings.apkFilterRegex
                val resolvedBinding = if (filterRegex != null) binding.copy(assetFilterRegex = filterRegex) else binding
                val existing = seenPackages[packageName]
                if (existing != null) {
                    duplicateConflicts.add(
                        ObtainiumDuplicateConflict(
                            packageName = packageName,
                            appName = appName,
                            primaryIndex = existing.index,
                            primarySourceLabel = existing.sourceLabel,
                            primaryUrl = existing.sanitizedUrl,
                            conflictingIndex = index,
                            conflictingSourceLabel = resolvedBinding.type,
                            conflictingUrl = sanitizedUrl,
                            isMultiSourceConflict = existing.sourceKey != resolvedBinding.canonicalKey()
                        )
                    )
                    recordOutcome(
                        ObtainiumImportItemResult(
                            index = index,
                            packageName = packageName,
                            appName = appName,
                            sanitizedUrl = sanitizedUrl,
                            host = parsedHost,
                            overrideSource = app.overrideSource,
                            outcome = ObtainiumItemOutcome.DUPLICATE_CONFLICT,
                            reasonDetail = "Duplicate package entry (already claimed by ${existing.sourceLabel})",
                            conflictingWithIndex = existing.index
                        )
                    )
                    return@forEachIndexed
                }
                seenPackages[packageName] = SeenPackageClaim(
                    index = index,
                    sourceLabel = resolvedBinding.type,
                    sourceKey = resolvedBinding.canonicalKey(),
                    sanitizedUrl = sanitizedUrl
                )
                if (parsedSettings.includePrereleases) {
                    prefs?.setAppPreReleaseOverride(packageName, com.apkup.data.ui.PreReleaseOverride.ALLOW)
                }
                newBindings[packageName] = resolvedBinding
                importedPackages.add(packageName)
                recordOutcome(
                    ObtainiumImportItemResult(
                        index = index,
                        packageName = packageName,
                        appName = appName,
                        sanitizedUrl = sanitizedUrl,
                        host = parsedHost,
                        overrideSource = app.overrideSource,
                        outcome = ObtainiumItemOutcome.IMPORTED_INSTALLED,
                        reasonDetail = "Mapped to ${resolvedBinding.type} (${resolvedBinding.repo})"
                    )
                )
            } else {
                skipped++
                val unsafeOrInvalid = isUnsafeOrInvalidUrl(rawUrl, parsedHost)
                val isApkMirror = !unsafeOrInvalid &&
                    (isApkMirrorHost(parsedHost) || app.overrideSource?.contains("apkmirror", ignoreCase = true) == true)
                if (isApkMirror) {
                    apkMirrorCount++
                }
                if (parsedHost.isNotBlank()) {
                    unsupportedDomains.add(parsedHost)
                }
                val outcome = when {
                    unsafeOrInvalid -> ObtainiumItemOutcome.INVALID_OR_UNSAFE_URL
                    isApkMirror -> ObtainiumItemOutcome.UNSUPPORTED_APKMIRROR
                    else -> ObtainiumItemOutcome.UNSUPPORTED_SOURCE
                }
                recordOutcome(
                    ObtainiumImportItemResult(
                        index = index,
                        packageName = packageName,
                        appName = appName,
                        sanitizedUrl = sanitizedUrl,
                        host = parsedHost,
                        overrideSource = app.overrideSource,
                        outcome = outcome,
                        reasonDetail = when (outcome) {
                            ObtainiumItemOutcome.UNSUPPORTED_APKMIRROR -> "APKMirror URL is not importable as an Obtainium binding"
                            ObtainiumItemOutcome.INVALID_OR_UNSAFE_URL -> "Invalid or unsafe URL"
                            else -> "Unsupported source domain ($parsedHost)"
                        }
                    )
                )
            }
        }

        if (newBindings.isNotEmpty()) {
            if (repoMappingManager != null) {
                repoMappingManager.setCustomBindings(newBindings)
            } else if (prefs != null) {
                val current = prefs.readCustomRepoBindingsSafe().toMutableMap()
                current.putAll(newBindings)
                prefs.writeCustomRepoBindings(current)
            }
        }

        var importedCustomReposCount = 0
        if (prefs != null && seenRepos.isNotEmpty()) {
            for (claim in seenRepos.values) {
                val repo = claim.repo
                val parsedRepo = FDroidRepoConfig.parseShareInput(
                    rawUrl = repo.baseUrl,
                    explicitName = repo.name,
                    explicitFingerprint = repo.fingerprint
                ).getOrNull() ?: continue
                val host = runCatching { URI.create(parsedRepo.url).host }.getOrNull()
                if (!RepoHostValidator.isAllowedRepoHost(host, allowLanHosts = false)) {
                    continue
                }
                if (prefs.addCustomFDroidRepo(parsedRepo)) {
                    importedCustomReposCount++
                }
            }
        }

        if (prefs != null && (fdroidCount > 0 || izzyCount > 0 || importedCustomReposCount > 0)) {
            prefs.useIzzyOnDroid.put(true)
            if (fdroidCount > 0) {
                prefs.setFDroidRepoEnabled(FDroidRepoConfig.ID_FDROID_OFFICIAL, true)
            }
            if (izzyCount > 0) {
                prefs.setFDroidRepoEnabled(FDroidRepoConfig.ID_IZZYONDROID, true)
            }
        }

        return ObtainiumImportResult(
            totalEntries = apps.size,
            importedBindingsCount = newBindings.size + fdroidCount + izzyCount,
            skippedCount = skipped,
            importedPackages = importedPackages,
            detectedFDroidCount = fdroidCount,
            detectedIzzyCount = izzyCount,
            unsupportedDomains = unsupportedDomains.toList(),
            duplicateConflictsCount = duplicateConflicts.size,
            duplicateConflicts = duplicateConflicts,
            repoFingerprintConflicts = repoFingerprintConflicts,
            trackOnlyCount = trackOnlyCount,
            apkMirrorUnsupportedCount = apkMirrorCount,
            itemResults = itemResults,
            outcomeCounts = outcomeCounts,
            importedCustomFDroidReposCount = importedCustomReposCount
        )
    }

    /**
     * Builds an exportable, token-redacted JSON diagnostic report for an Obtainium import preview.
     */
    fun buildImportDiagnosticReportJson(
        preview: ObtainiumImportPreview,
        rawErrorLogs: List<String> = emptyList(),
        generatedAtMillis: Long = System.currentTimeMillis()
    ): String {
        val root = JsonObject().apply {
            addProperty("reportType", "obtainium_import")
            addProperty("generatedAtMillis", generatedAtMillis)
            add(
                "summary",
                JsonObject().apply {
                    addProperty("totalEntries", preview.totalEntries)
                    addProperty("importedInstalledCount", preview.matchedInstalledBindings.size)
                    addProperty("importedFDroidCount", preview.matchedFDroidInstalledApps.size)
                    addProperty("importedIzzyCount", preview.matchedIzzyInstalledApps.size)
                    addProperty("watchlistCandidateCount", preview.uninstalledCandidateApps.size)
                    addProperty("customFDroidRepoCount", preview.detectedFDroidRepos.size)
                    addProperty("duplicateConflictCount", preview.duplicateConflicts.size)
                    addProperty("repoFingerprintConflictCount", preview.repoFingerprintConflicts.size)
                    addProperty("skippedCount", preview.skippedEntriesCount)
                    addProperty("reconciliationValid", preview.isReconciliationValid)
                    addProperty("enableOfficialFDroid", preview.enableOfficialFDroid)
                    addProperty("enableIzzyOnDroid", preview.enableIzzyOnDroid)
                }
            )
            add(
                "outcomeCounts",
                JsonObject().apply {
                    ObtainiumItemOutcome.entries.forEach { outcome ->
                        addProperty(outcome.name, preview.outcomeCounts[outcome] ?: 0)
                    }
                }
            )
            add(
                "duplicateConflicts",
                JsonArray().apply {
                    preview.duplicateConflicts.forEach { conflict ->
                        add(
                            JsonObject().apply {
                                addProperty("packageName", conflict.packageName)
                                addProperty("appName", conflict.appName)
                                addProperty("primaryIndex", conflict.primaryIndex)
                                addProperty("primarySourceLabel", conflict.primarySourceLabel)
                                addProperty("primaryUrl", redactDiagnosticUrl(conflict.primaryUrl))
                                addProperty("conflictingIndex", conflict.conflictingIndex)
                                addProperty("conflictingSourceLabel", conflict.conflictingSourceLabel)
                                addProperty("conflictingUrl", redactDiagnosticUrl(conflict.conflictingUrl))
                                addProperty("isMultiSourceConflict", conflict.isMultiSourceConflict)
                            }
                        )
                    }
                }
            )
            add(
                "repoFingerprintConflicts",
                JsonArray().apply {
                    preview.repoFingerprintConflicts.forEach { fpConflict ->
                        add(
                            JsonObject().apply {
                                addProperty("normalizedBaseUrl", redactDiagnosticUrl(fpConflict.normalizedBaseUrl))
                                addProperty("primaryName", fpConflict.primaryName)
                                addProperty("primaryFingerprint", fpConflict.primaryFingerprint)
                                addProperty("conflictingName", fpConflict.conflictingName)
                                addProperty("conflictingFingerprint", fpConflict.conflictingFingerprint)
                                addProperty("primaryIndex", fpConflict.primaryIndex)
                                addProperty("conflictingIndex", fpConflict.conflictingIndex)
                            }
                        )
                    }
                }
            )
            add(
                "itemResults",
                JsonArray().apply {
                    preview.itemResults.forEach { item ->
                        add(
                            JsonObject().apply {
                                addProperty("index", item.index)
                                addProperty("packageName", item.packageName)
                                addProperty("appName", item.appName)
                                addProperty("sanitizedUrl", redactDiagnosticUrl(item.sanitizedUrl))
                                addProperty("host", item.host)
                                if (item.overrideSource != null) {
                                    addProperty("overrideSource", item.overrideSource)
                                }
                                addProperty("outcome", item.outcome.name)
                                addProperty("reasonDetail", redactDiagnosticSecrets(item.reasonDetail))
                                if (item.conflictingWithIndex != null) {
                                    addProperty("conflictingWithIndex", item.conflictingWithIndex)
                                }
                            }
                        )
                    }
                }
            )
            add(
                "logs",
                JsonArray().apply {
                    rawErrorLogs.forEach { line ->
                        add(redactDiagnosticSecrets(line))
                    }
                }
            )
        }
        return gson.toJson(root)
    }

    fun exportObtainium(
        bindings: Map<String, RepoBinding>,
        appNamesByPackage: Map<String, String> = emptyMap()
    ): String {
        val obtainiumList = bindings.map { (packageName, binding) ->
            val owner = binding.repo.substringBefore("/").trim()
            val repoName = binding.repo.substringAfterLast("/").trim()
            val displayName = appNamesByPackage[packageName]?.takeIf { it.isNotBlank() } ?: repoName

            val additionalSettingsJson = binding.assetFilterRegex
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { regex ->
                    JsonObject().apply {
                        addProperty("apkFilterRegEx", regex)
                    }.toString()
                }

            ObtainiumAppEntry(
                id = packageName,
                url = binding.webUrl,
                author = owner,
                name = displayName,
                overrideSource = when {
                    binding.isCodeberg -> "Codeberg"
                    binding.isGitLab -> "GitLab"
                    else -> "GitHub"
                },
                additionalSettings = additionalSettingsJson?.let { JsonPrimitive(it) }
            )
        }

        return gson.toJson(obtainiumList)
    }
}
