package com.apkup.repository

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.apkup.BuildConfig
import com.apkup.data.repomapping.GitLabLinkDto
import com.apkup.data.repomapping.GitLabReleaseDto
import com.apkup.data.repomapping.ReleaseAssetFilter
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.GitLabSource
import com.apkup.data.ui.InstallOrigin
import com.apkup.data.ui.Link
import com.apkup.data.ui.SourceUpdateResult
import com.apkup.data.ui.isMeaningfulVersionUpgrade
import com.apkup.prefs.Prefs
import com.apkup.util.Rfc3986Decoder
import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.util.Locale

class GitLabRepository(
    private val context: Context? = null,
    private val okHttpClient: OkHttpClient,
    private val gson: Gson,
    private val prefs: Prefs,
    private val repoMappingManager: RepoMappingManager,
    private val cacheDirectory: File? = null
) {
    companion object {
        private const val BATCH_NOTIFY_SIZE = 10
        private const val MAX_CONCURRENT_REQUESTS = 4
        private const val RELEASES_PER_PAGE = 10
        private const val CACHE_FILE_NAME = "gitlab_etag_cache.json"
        private val PROJECT_UPLOAD_PATH_REGEX = Regex("""^/-/project/\d+/uploads/""", RegexOption.IGNORE_CASE)
    }

    private enum class CheckStatus { SUCCESS, FAILED, SKIPPED }

    private data class AppCheckOutcome(
        val status: CheckStatus,
        val update: AppUpdate? = null,
        val failureReason: String? = null
    )

    private val releaseCache = PersistentForgeReleaseCache<List<GitLabReleaseDto>>(
        cacheFileProvider = { (cacheDirectory ?: context?.cacheDir)?.let { File(it, CACHE_FILE_NAME) } },
        gson = gson,
        valueType = object : TypeToken<List<GitLabReleaseDto>>() {}.type,
        isValueValid = { list -> list.none { @Suppress("SENSELESS_COMPARISON") it == null } }
    )
    private val preReleasePolicy = PreReleasePolicy(prefs)

    fun updates(
        apps: List<AppInstalled>,
        onBatchSuccess: suspend (List<String>) -> Unit = {},
        awaitHarvestReady: (suspend () -> Unit)? = null
    ): Flow<SourceUpdateResult<AppUpdate>> = flow {
        val startedAt = SystemClock.elapsedRealtime()
        releaseCache.ensureLoaded()

        try {

        suspend fun checkMappedApps(
            mappedEntries: List<Pair<AppInstalled, RepoBinding>>
        ): List<AppCheckOutcome> {
            if (mappedEntries.isEmpty()) return emptyList()
            val requestSemaphore = Semaphore(MAX_CONCURRENT_REQUESTS)
            val notifyMutex = Mutex()
            val notifyBuffer = ArrayList<String>(BATCH_NOTIFY_SIZE)

            suspend fun markCompleted(packageName: String) {
                var batchToEmit: List<String>? = null
                notifyMutex.withLock {
                    notifyBuffer.add(packageName)
                    if (notifyBuffer.size >= BATCH_NOTIFY_SIZE) {
                        batchToEmit = notifyBuffer.toList()
                        notifyBuffer.clear()
                    }
                }
                batchToEmit?.let { onBatchSuccess(it) }
            }

            val outcomes = coroutineScope {
                mappedEntries.map { (app, binding) ->
                    async(Dispatchers.IO) {
                        val outcome = requestSemaphore.withPermit {
                            val isManualCustom = repoMappingManager.hasCustomBinding(app.packageName)
                            val isConfiguredLanBinding =
                                isManualCustom && RepoHostValidator.isLanHostOrLocalDomain(binding.resolvedHost)
                            if (!RepoHostValidator.isAllowedRepoHost(binding.resolvedHost, allowLanHosts = isConfiguredLanBinding)) {
                                AppCheckOutcome(status = CheckStatus.SKIPPED)
                            } else {
                                try {
                                    val allowedCustomPort = binding.resolvedPort?.takeIf { isManualCustom }
                                    val releases = fetchReleases(
                                        binding = binding,
                                        allowLanHost = isConfiguredLanBinding,
                                        allowCustomPort = isManualCustom
                                    )
                                    val allowPreReleases = preReleasePolicy.shouldAllowPreReleases(app.packageName)
                                    val selected = ForgeReleaseSelector.selectBest(
                                        releases = releases,
                                        preReleasePolicy = preReleasePolicy,
                                        packageName = app.packageName,
                                        includePreReleases = allowPreReleases,
                                        installedVersion = app.version,
                                        isDraft = { false },
                                        isExplicitPreRelease = { it.upcoming_release },
                                        versionOrTag = { it.safeTagName.ifBlank { it.safeName } },
                                        selectAsset = { release ->
                                            val apkLink = extractBestApkLink(
                                                release = release,
                                                expectedHost = binding.resolvedHost,
                                                requiredSubstring = binding.assetFilter,
                                                assetFilterRegex = binding.assetFilterRegex,
                                                preferFossFlavor = app.installOrigin == InstallOrigin.FDROID,
                                                repoPath = binding.repo,
                                                expectedPort = allowedCustomPort,
                                                allowLanHost = isConfiguredLanBinding
                                            ) ?: return@selectBest null
                                            val downloadUrl = resolveSafeGitLabAssetUrl(
                                                rawUrl = apkLink.safeDirectAssetUrl.ifBlank { apkLink.safeUrl },
                                                expectedHost = binding.resolvedHost,
                                                allowLanHost = isConfiguredLanBinding,
                                                expectedPort = allowedCustomPort,
                                                repoPath = binding.repo
                                            ) ?: return@selectBest null
                                            apkLink to downloadUrl
                                        }
                                    )
                                    val builtUpdate = selected?.let { selection ->
                                        val release = selection.release
                                        val (_, downloadUrl) = selection.apk
                                        AppUpdate(
                                            name = app.name,
                                            packageName = app.packageName,
                                            version = selection.cleanVersion,
                                            oldVersion = app.version,
                                            versionCode = maxOf(1L, app.versionCode + 1L),
                                            oldVersionCode = app.versionCode,
                                            source = GitLabSource,
                                            link = Link.Url(link = downloadUrl, size = 0L),
                                            whatsNew = release.safeDescription,
                                            totalSize = 0L,
                                            updatedOn = (release.released_at as String?).orEmpty(),
                                            installOrigin = app.installOrigin,
                                            installerPackageName = app.installerPackageName
                                        ).takeIf { it.isMeaningfulVersionUpgrade() }
                                    }
                                    AppCheckOutcome(status = CheckStatus.SUCCESS, update = builtUpdate)
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (e: Exception) {
                                    Log.w("GitLabRepository", "GitLab check failed for ${binding.repo}: ${e.javaClass.simpleName}")
                                    AppCheckOutcome(
                                        status = CheckStatus.FAILED,
                                        failureReason = e.message ?: e.javaClass.simpleName
                                    )
                                }
                            }
                        }
                        markCompleted(app.packageName)
                        outcome
                    }
                }.awaitAll()
            }

            val remainingToNotify = notifyMutex.withLock {
                if (notifyBuffer.isNotEmpty()) {
                    notifyBuffer.toList().also { notifyBuffer.clear() }
                } else {
                    emptyList()
                }
            }
            if (remainingToNotify.isNotEmpty()) {
                onBatchSuccess(remainingToNotify)
            }
            return outcomes
        }

        val phase1Mapped = mutableListOf<Pair<AppInstalled, RepoBinding>>()
        val remainingApps = mutableListOf<AppInstalled>()
        for (app in apps) {
            val binding = repoMappingManager.getCompatibleBinding(app.packageName, app.signatureSha256)
            if (binding != null && binding.isGitLab) {
                phase1Mapped.add(app to binding)
            } else {
                remainingApps.add(app)
            }
        }

        val allOutcomes = mutableListOf<AppCheckOutcome>()
        allOutcomes.addAll(checkMappedApps(phase1Mapped))

        if (awaitHarvestReady != null) {
            awaitHarvestReady.invoke()
            val phase2Mapped = mutableListOf<Pair<AppInstalled, RepoBinding>>()
            val stillUnmapped = mutableListOf<AppInstalled>()
            for (app in remainingApps) {
                val binding = repoMappingManager.getCompatibleBinding(app.packageName, app.signatureSha256)
                if (binding != null && binding.isGitLab) {
                    phase2Mapped.add(app to binding)
                } else {
                    stillUnmapped.add(app)
                }
            }
            allOutcomes.addAll(checkMappedApps(phase2Mapped))
            stillUnmapped.chunked(BATCH_NOTIFY_SIZE).forEach { batch ->
                onBatchSuccess(batch.map { it.packageName })
            }
        } else {
            remainingApps.chunked(BATCH_NOTIFY_SIZE).forEach { batch ->
                onBatchSuccess(batch.map { it.packageName })
            }
        }

        val updates = mutableListOf<AppUpdate>()
        var successfulRequests = 0
        var failedRequests = 0
        var firstFailureReason: String? = null
        for (outcome in allOutcomes) {
            when (outcome.status) {
                CheckStatus.SUCCESS -> {
                    successfulRequests++
                    outcome.update?.let { updates.add(it) }
                }
                CheckStatus.FAILED -> {
                    failedRequests++
                    if (firstFailureReason == null) {
                        firstFailureReason = outcome.failureReason
                    }
                }
                CheckStatus.SKIPPED -> Unit
            }
        }

        if (BuildConfig.DEBUG) {
            Log.d(
                "GitLabRepository",
                "Checked GitLab in ${SystemClock.elapsedRealtime() - startedAt} ms: " +
                    "ok=$successfulRequests, failed=$failedRequests, updates=${updates.size}"
            )
        }

        emit(
            SourceUpdateResult(
                updates = updates,
                successfulRequests = successfulRequests,
                failedRequests = failedRequests,
                failureSummary = if (failedRequests > 0) (firstFailureReason ?: "GitLab request failed") else null
            )
        )
        } finally {
            withContext(NonCancellable) {
                releaseCache.persistIfDirty()
            }
        }
    }.catch { error ->
        if (error is CancellationException) throw error
        Log.e("GitLabRepository", "GitLab update check failed (${error.javaClass.simpleName})")
        emit(
            SourceUpdateResult(
                updates = emptyList(),
                successfulRequests = 0,
                failedRequests = 1,
                failureSummary = error.message ?: "network error"
            )
        )
    }

    private fun containsUnsafePathTraversal(rawPath: String): Boolean {
        val pathOnly = rawPath.substringBefore('#').substringBefore('?')
        if (pathOnly.contains('\\') || pathOnly.contains("..")) return true
        val lowered = pathOnly.lowercase(Locale.ROOT)
        return lowered.contains("%2e%2e") ||
            lowered.contains(".%2e") ||
            lowered.contains("%2e.") ||
            lowered.contains("%5c")
    }

    private fun normalizeGitLabRepoPath(repoPath: String?): String? {
        val raw = repoPath?.trim() ?: return null
        if (raw.isEmpty()) return null
        if (containsUnsafePathTraversal(raw)) return null
        val segments = raw.trim('/').split('/').filter { it.isNotBlank() }
        if (!RepoHostValidator.isValidRepoSlugSegments(segments)) return null
        return segments.joinToString("/")
    }

    /**
     * Resolves a GitLab release asset URL, strictly requiring HTTPS and forbidding cross-domain
     * redirection in Markdown fallback links (`HIGH-05`).
     */
    internal fun resolveSafeGitLabAssetUrl(
        rawUrl: String,
        expectedHost: String,
        allowLanHost: Boolean = false,
        expectedPort: Int? = null,
        repoPath: String? = null
    ): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return null
        if (containsUnsafePathTraversal(trimmed)) return null
        val normalizedRepoPath = if (repoPath != null && repoPath.isNotBlank()) {
            normalizeGitLabRepoPath(repoPath) ?: return null
        } else {
            null
        }
        val normalizedExpectedHost = RepoHostValidator.normalizeHost(expectedHost)
        val hostForUrl = if (normalizedExpectedHost.contains(':')) "[$normalizedExpectedHost]" else normalizedExpectedHost
        val validExpectedPort = expectedPort?.takeIf { it in 1..65535 && it != 443 }
        val portSuffix = validExpectedPort?.let { ":$it" }.orEmpty()
        val candidate = when {
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("/") && !trimmed.startsWith("//") -> {
                if (hostForUrl.isEmpty()) return null
                val alreadyPrefixed = normalizedRepoPath != null &&
                    trimmed.startsWith("/$normalizedRepoPath/uploads/", ignoreCase = true)
                val resolvedPath = if (
                    normalizedRepoPath != null &&
                    !alreadyPrefixed &&
                    trimmed.startsWith("/uploads/", ignoreCase = true)
                ) {
                    "/$normalizedRepoPath$trimmed"
                } else {
                    trimmed
                }
                "https://$hostForUrl$portSuffix$resolvedPath"
            }
            else -> return null // Never silently upgrade arbitrary http:// or scheme-relative links
        }
        val uri = runCatching { URI.create(candidate) }.getOrNull() ?: return null
        if (uri.userInfo != null) return null
        val urlHost = RepoHostValidator.normalizeHost(uri.host)
        if (urlHost.isEmpty()) return null
        val isAllowedPort = uri.port == -1 ||
            uri.port == 443 ||
            (validExpectedPort != null && uri.port == validExpectedPort && urlHost == normalizedExpectedHost)
        if (!isAllowedPort) return null
        val isAllowedHost = if (RepoHostValidator.isLanHostOrLocalDomain(urlHost)) {
            allowLanHost &&
                RepoHostValidator.isLanHostOrLocalDomain(normalizedExpectedHost) &&
                urlHost == normalizedExpectedHost
        } else {
            RepoHostValidator.isAllowedRepoHost(urlHost, allowLanHosts = false)
        }
        if (!isAllowedHost) {
            return null
        }
        return candidate
    }

    private fun extractApkFilenameFromUrl(rawUrl: String): String? {
        val pathOnly = rawUrl.trim().substringBefore('#').substringBefore('?')
        if (pathOnly.isEmpty()) return null
        val rawSegment = pathOnly.trimEnd('/').substringAfterLast('/')
        if (rawSegment.isEmpty()) return null
        return Rfc3986Decoder.decodeFileName(rawSegment)
    }

    private fun resolveGitLabLinkApkFilename(link: GitLabLinkDto): String {
        val directUrl = link.safeDirectAssetUrl.trim()
        val directFilename = if (directUrl.isNotEmpty()) {
            extractApkFilenameFromUrl(directUrl) ?: return ""
        } else {
            null
        }
        val fallbackUrl = link.safeUrl.trim()
        val urlFilename = if (fallbackUrl.isNotEmpty()) {
            extractApkFilenameFromUrl(fallbackUrl) ?: if (directUrl.isEmpty()) return "" else null
        } else {
            null
        }
        val trimmedName = link.safeName.trim()
        if (trimmedName.endsWith(".apk", ignoreCase = true)) {
            return trimmedName
        }
        if (directFilename != null && directFilename.endsWith(".apk", ignoreCase = true)) {
            return directFilename
        }
        if (urlFilename != null && urlFilename.endsWith(".apk", ignoreCase = true)) {
            return urlFilename
        }
        return trimmedName.ifBlank { directFilename.orEmpty().ifBlank { urlFilename.orEmpty() } }
    }

    internal fun extractBestApkLink(
        release: GitLabReleaseDto,
        expectedHost: String = "gitlab.com",
        requiredSubstring: String? = null,
        assetFilterRegex: String? = null,
        preferFossFlavor: Boolean = false,
        supportedAbis: Array<String> = Build.SUPPORTED_ABIS ?: emptyArray(),
        repoPath: String? = null,
        expectedPort: Int? = null,
        allowLanHost: Boolean = false
    ): GitLabLinkDto? {
        val linkAssets = release.safeLinks.filter { link ->
            if (!resolveGitLabLinkApkFilename(link).endsWith(".apk", ignoreCase = true)) {
                return@filter false
            }
            resolveSafeGitLabAssetUrl(
                rawUrl = link.safeDirectAssetUrl.ifBlank { link.safeUrl },
                expectedHost = expectedHost,
                allowLanHost = allowLanHost,
                expectedPort = expectedPort,
                repoPath = repoPath
            ) != null
        }
        if (linkAssets.isNotEmpty()) {
            val bestLink = ReleaseAssetFilter.findBestApk(
                assets = linkAssets,
                getFilename = ::resolveGitLabLinkApkFilename,
                supportedAbis = supportedAbis,
                requiredSubstring = requiredSubstring,
                assetFilterRegex = assetFilterRegex,
                preferFossFlavor = preferFossFlavor
            )
            if (bestLink != null) return bestLink
        }

        // Fallback: extract APK URLs from Markdown description ONLY if hosted on the SAME GitLab host (HIGH-05)
        val normalizedExpectedHost = RepoHostValidator.normalizeHost(expectedHost)
        val validExpectedPort = expectedPort?.takeIf { it in 1..65535 && it != 443 }
        val apkUrlRegex = Regex("""https://[^\s")<>]+\.apk(?:\?[^\s")<>#]*)?""", RegexOption.IGNORE_CASE)
        val absoluteMatches = if (normalizedExpectedHost.isNotEmpty()) {
            apkUrlRegex.findAll(release.safeDescription)
                .map { it.value }
                .filter { matchedUrl ->
                    if (containsUnsafePathTraversal(matchedUrl)) return@filter false
                    val uri = runCatching { URI.create(matchedUrl) }.getOrNull() ?: return@filter false
                    if (uri.userInfo != null) return@filter false
                    val matchedHost = RepoHostValidator.normalizeHost(uri.host)
                    if (matchedHost.isEmpty()) return@filter false
                    val isSameHost = matchedHost == normalizedExpectedHost ||
                        matchedHost.endsWith(".$normalizedExpectedHost")
                    val isAllowedPort = uri.port == -1 ||
                        uri.port == 443 ||
                        (validExpectedPort != null && uri.port == validExpectedPort && matchedHost == normalizedExpectedHost)
                    isSameHost && isAllowedPort && resolveSafeGitLabAssetUrl(
                        rawUrl = matchedUrl,
                        expectedHost = expectedHost,
                        allowLanHost = allowLanHost,
                        expectedPort = expectedPort,
                        repoPath = repoPath
                    ) != null
                }
                .toList()
        } else {
            emptyList()
        }

        val normalizedRepoPath = normalizeGitLabRepoPath(repoPath)
        val relativeUploadMatches = if (normalizedExpectedHost.isNotEmpty()) {
            val relativeUploadMarkdownRegex = Regex(
                """\[[^\]]*]\(\s*<?(/[^/\s")<>]+(?:/[^\s")<>]*)?\.apk(?:\?[^\s")<>#]*)?)>?(?:\s+"[^"]*")?\s*\)""",
                RegexOption.IGNORE_CASE
            )
            relativeUploadMarkdownRegex.findAll(release.safeDescription)
                .map { it.groupValues[1] }
                .filter { relativePath ->
                    PROJECT_UPLOAD_PATH_REGEX.containsMatchIn(relativePath) ||
                        (
                            normalizedRepoPath != null && (
                                relativePath.startsWith("/uploads/", ignoreCase = true) ||
                                    relativePath.startsWith("/$normalizedRepoPath/uploads/", ignoreCase = true)
                                )
                            )
                }
                .mapNotNull { relativePath ->
                    resolveSafeGitLabAssetUrl(
                        rawUrl = relativePath,
                        expectedHost = expectedHost,
                        allowLanHost = allowLanHost,
                        expectedPort = expectedPort,
                        repoPath = repoPath
                    )
                }
                .toList()
        } else {
            emptyList()
        }

        val sameHostMatches = (absoluteMatches + relativeUploadMatches).distinct()

        if (sameHostMatches.isNotEmpty()) {
            val virtualLinks = sameHostMatches.mapNotNull { url ->
                val filename = extractApkFilenameFromUrl(url) ?: return@mapNotNull null
                GitLabLinkDto(name = filename, url = url, direct_asset_url = url)
            }
            if (virtualLinks.isNotEmpty()) {
                return ReleaseAssetFilter.findBestApk(
                    assets = virtualLinks,
                    getFilename = { it.safeName },
                    supportedAbis = supportedAbis,
                    requiredSubstring = requiredSubstring,
                    assetFilterRegex = assetFilterRegex,
                    preferFossFlavor = preferFossFlavor
                )
            }
        }

        return null
    }

    internal suspend fun fetchLatestRelease(
        binding: RepoBinding,
        allowLanHost: Boolean = false,
        clientOverride: OkHttpClient? = null,
        allowCustomPort: Boolean = allowLanHost
    ): GitLabReleaseDto? = fetchReleases(
        binding = binding,
        allowLanHost = allowLanHost,
        clientOverride = clientOverride,
        allowCustomPort = allowCustomPort
    ).firstOrNull()

    internal suspend fun fetchReleases(
        binding: RepoBinding,
        allowLanHost: Boolean = false,
        clientOverride: OkHttpClient? = null,
        allowCustomPort: Boolean = allowLanHost
    ): List<GitLabReleaseDto> = withContext(Dispatchers.IO) {
        val host = binding.resolvedHost.trim().lowercase(Locale.ROOT)
        if (!RepoHostValidator.isAllowedRepoHost(host, allowLanHosts = allowLanHost)) {
            return@withContext emptyList()
        }
        val cleanSegments = binding.repo.trim().trim('/').split('/').filter { it.isNotBlank() }
        if (!RepoHostValidator.isValidRepoSlugSegments(cleanSegments)) {
            return@withContext emptyList()
        }
        val normalizedRepo = cleanSegments.joinToString("/")
        val encodedRepo = URLEncoder.encode(normalizedRepo, "UTF-8").replace("+", "%20")
        val configuredPort = binding.resolvedPort?.takeIf { allowCustomPort }

        val url = HttpUrl.Builder()
            .scheme("https")
            .host(host)
            .apply { if (configuredPort != null) port(configuredPort) }
            .addPathSegment("api")
            .addPathSegment("v4")
            .addPathSegment("projects")
            .addEncodedPathSegment(encodedRepo)
            .addPathSegment("releases")
            .addQueryParameter("per_page", RELEASES_PER_PAGE.toString())
            .build()

        releaseCache.ensureLoaded()
        val cacheKey = "$host${configuredPort?.let { ":$it" }.orEmpty()}/$normalizedRepo"
        val cached = releaseCache.get(cacheKey)

        val requestBuilder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "ApkUp/${BuildConfig.VERSION_NAME}")

        // F-10 Option A: Send standard RFC 6750 Bearer token ONLY to gitlab.com (never third-party hosts)
        val token = prefs.gitlabToken.get().trim().filter { it in '!'..'~' }
        if (token.isNotEmpty() && host.equals("gitlab.com", ignoreCase = true)) {
            requestBuilder.header("Authorization", "Bearer $token")
        }

        if (cached?.etag != null) {
            requestBuilder.header("If-None-Match", cached.etag)
        }

        (clientOverride ?: okHttpClient).newCall(requestBuilder.build()).execute().use { response ->
            val cooldownMs = if (host.equals("gitlab.com", ignoreCase = true)) {
                com.apkup.util.SourceHealthTracker.recordRateLimitHeaders(
                    sourceName = GitLabSource.name,
                    remainingRaw = response.header("RateLimit-Remaining"),
                    totalRaw = response.header("RateLimit-Limit"),
                    resetEpochSecondsRaw = response.header("RateLimit-Reset")
                )
            } else {
                10 * 60_000L
            }

            if (response.code == 304 && cached != null) {
                return@withContext cached.value
            }

            if (response.code == 401) {
                throw IOException("HTTP 401 (Invalid GitLab Personal Access Token)")
            }

            if (response.code == 403 || response.code == 429) {
                if (host.equals("gitlab.com", ignoreCase = true)) {
                    com.apkup.util.SourceHealthTracker.recordError(
                        sourceName = GitLabSource.name,
                        message = "HTTP ${response.code} (GitLab API rate limit)",
                        cooldownDurationMillis = cooldownMs
                    )
                }
                if (cached != null) return@withContext cached.value
                throw IOException("HTTP ${response.code} (GitLab API rate limit)")
            }

            if (response.code == 404) {
                return@withContext emptyList()
            }

            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code}")
            }

            val etag = response.header("ETag")
            val parsedReleases = parseReleasesJson(response.body.charStream())
            if (parsedReleases.isNotEmpty()) {
                releaseCache.put(cacheKey, etag, parsedReleases)
            }
            parsedReleases
        }
    }

    private fun parseReleasesJson(reader: java.io.Reader): List<GitLabReleaseDto> {
        val root = try {
            JsonParser.parseReader(reader)
        } catch (e: JsonParseException) {
            throw IOException("Malformed GitLab JSON response", e)
        }
        if (root == null || root.isJsonNull) {
            throw IOException("Empty or null GitLab JSON response")
        }
        return when {
            root.isJsonArray -> {
                val array = root.asJsonArray
                if (array.size() == 0) return emptyList()
                val parsed = ArrayList<GitLabReleaseDto>(minOf(array.size(), RELEASES_PER_PAGE))
                for (elem in array) {
                    if (parsed.size >= RELEASES_PER_PAGE) break
                    if (elem == null || !elem.isJsonObject) {
                        throw IOException("Unexpected non-object element in GitLab releases JSON array")
                    }
                    val dto = try {
                        gson.fromJson(elem, GitLabReleaseDto::class.java)
                    } catch (e: JsonParseException) {
                        throw IOException("Malformed GitLab release entry", e)
                    } ?: throw IOException("Null GitLab release entry")
                    parsed.add(dto)
                }
                parsed
            }
            root.isJsonObject -> {
                val dto = try {
                    gson.fromJson(root, GitLabReleaseDto::class.java)
                } catch (e: JsonParseException) {
                    throw IOException("Malformed GitLab release object", e)
                } ?: throw IOException("Null GitLab release object")
                listOf(dto)
            }
            else -> throw IOException("Unexpected GitLab JSON root type")
        }
    }
}
