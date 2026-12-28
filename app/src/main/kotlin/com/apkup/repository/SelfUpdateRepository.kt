package com.apkup.repository

import android.os.Build
import android.util.Log
import com.apkup.BuildConfig
import com.apkup.data.repomapping.ReleaseAssetFilter
import com.apkup.data.selfupdate.GitHubAsset
import com.apkup.data.selfupdate.GitHubRelease
import com.apkup.data.selfupdate.SelfUpdateInfo
import com.apkup.data.ui.GitHubSource
import com.apkup.prefs.Prefs
import com.apkup.util.ApkIntegrityVerifier
import com.apkup.util.Rfc3986Decoder
import com.apkup.util.SourceHealthTracker
import com.apkup.util.readUtf8Bounded
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.io.File
import java.io.IOException
import java.net.URI
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale

class SelfUpdateRepository(
    private val okHttpClient: OkHttpClient,
    private val gson: Gson,
    private val releasesEndpointUrl: String = GITHUB_RELEASES_LIST_URL,
    private val prefs: Prefs? = null,
    private val webLatestReleaseUrl: String = GITHUB_LATEST_WEB_URL,
    private val cacheDirectory: File? = null,
    private val supportedAbisProvider: () -> Array<String> = { Build.SUPPORTED_ABIS ?: emptyArray() }
) {
    companion object {
        const val GITHUB_RELEASES_LIST_URL =
            "https://api.github.com/repos/DurchEins/apkup/releases?per_page=20"
        const val GITHUB_LATEST_WEB_URL =
            "https://github.com/DurchEins/apkup/releases/latest"
        private const val MAX_SHA256_SIDECAR_BYTES = 4096
        private const val MAX_RELEASES_JSON_BYTES = 4 * 1024 * 1024 // 4 MB cap
        private const val MAX_WEB_HTML_BYTES = 512 * 1024 // 512 KB cap
        private val ALLOWED_SELF_UPDATE_HOSTS = setOf(
            "github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com"
        )
    }

    private data class ReleasesCacheEnvelope(
        val etag: String = "",
        val payload: String = ""
    )

    private val cacheLock = Any()
    private var inMemoryCache: ReleasesCacheEnvelope? = null

    private fun resolveCacheFile(): File? =
        cacheDirectory?.let { File(it, "self_update_releases_cache.json") }

    private fun parseCacheEnvelope(raw: String): ReleasesCacheEnvelope? {
        if (raw.isBlank()) return null
        return runCatching {
            val element = gson.fromJson(raw, JsonElement::class.java) ?: return null
            if (!element.isJsonObject) return null
            val obj = element.asJsonObject
            val etagEl = obj.get("etag") ?: return null
            val payloadEl = obj.get("payload") ?: return null
            if (!etagEl.isJsonPrimitive || !etagEl.asJsonPrimitive.isString) return null
            if (!payloadEl.isJsonPrimitive || !payloadEl.asJsonPrimitive.isString) return null
            val etag = etagEl.asString.trim()
            val payload = payloadEl.asString
            if (etag.isBlank() || payload.isBlank()) return null
            ReleasesCacheEnvelope(etag = etag, payload = payload)
        }.getOrNull()
    }

    private fun readCachedReleasesEnvelopeLocked(): ReleasesCacheEnvelope? {
        val file = resolveCacheFile()
        if (file != null) {
            val raw = runCatching {
                if (file.isFile) file.readText(Charsets.UTF_8) else ""
            }.getOrDefault("")
            return parseCacheEnvelope(raw)
        }
        return inMemoryCache?.takeIf { it.etag.isNotBlank() && it.payload.isNotBlank() }
    }

    private fun readVerifiedCacheEnvelope(): ReleasesCacheEnvelope? = synchronized(cacheLock) {
        val envelope = readCachedReleasesEnvelopeLocked() ?: return null
        val prefEtag = prefs?.selfUpdateReleasesEtag?.get()?.trim()
        if (prefEtag != null && (prefEtag.isBlank() || prefEtag != envelope.etag)) {
            return null
        }
        envelope
    }

    private fun readCachedReleasesJson(): String =
        readVerifiedCacheEnvelope()?.payload.orEmpty()

    private fun replaceFileAtomically(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
        }
    }

    private fun writeCachedReleasesJson(rawJson: String, etag: String) {
        val normalizedEtag = etag.trim()
        if (normalizedEtag.isBlank() || rawJson.isBlank()) return
        val envelope = ReleasesCacheEnvelope(etag = normalizedEtag, payload = rawJson)
        synchronized(cacheLock) {
            val file = resolveCacheFile()
            if (file != null) {
                var tmpFile: File? = null
                val written = try {
                    val parent = file.parentFile ?: throw IOException("Cache file has no parent directory")
                    if (!parent.exists() && !parent.mkdirs()) {
                        throw IOException("Could not create cache directory: ${parent.absolutePath}")
                    }
                    tmpFile = File.createTempFile("self_update_releases_cache_", ".tmp", parent)
                    tmpFile.writeText(gson.toJson(envelope), Charsets.UTF_8)
                    replaceFileAtomically(tmpFile, file)
                    true
                } catch (_: Throwable) {
                    false
                } finally {
                    tmpFile?.let { tmp ->
                        if (tmp.exists()) {
                            runCatching { tmp.delete() }
                        }
                    }
                }
                if (written) {
                    prefs?.selfUpdateReleasesEtag?.put(normalizedEtag)
                }
            } else {
                inMemoryCache = envelope
                prefs?.selfUpdateReleasesEtag?.put(normalizedEtag)
            }
        }
    }

    private fun clearReleasesCache() {
        synchronized(cacheLock) {
            prefs?.selfUpdateReleasesEtag?.put("")
            inMemoryCache = null
            resolveCacheFile()?.let { runCatching { if (it.exists()) it.delete() } }
        }
    }

    internal sealed interface WebFallbackOutcome {
        data class UpdateAvailable(val info: SelfUpdateInfo) : WebFallbackOutcome
        data object UpToDate : WebFallbackOutcome
        data object Unavailable : WebFallbackOutcome
    }

    private fun getSanitizedGitHubToken(): String =
        prefs?.githubToken?.get()?.trim()?.filter { it in '!'..'~' }.orEmpty()

    private fun isApiGitHubHost(url: String): Boolean {
        val parsed = runCatching { URI.create(url) }.getOrNull() ?: return false
        val host = parsed.host?.lowercase(Locale.ROOT) ?: return false
        return parsed.scheme.equals("https", ignoreCase = true) && host == "api.github.com"
    }

    private fun isLocalhostEndpoint(url: String): Boolean {
        val parsed = runCatching { URI.create(url) }.getOrNull() ?: return false
        val host = parsed.host?.lowercase(Locale.ROOT) ?: return false
        return parsed.scheme.equals("http", ignoreCase = true) &&
            (host == "localhost" || host == "127.0.0.1")
    }

    suspend fun checkForUpdate(
        currentVersionName: String = BuildConfig.VERSION_NAME,
        includePreReleases: Boolean = false
    ): Result<SelfUpdateInfo?> = withContext(Dispatchers.IO) {
        try {
            val token = getSanitizedGitHubToken()
            val sendAuth = token.isNotBlank() &&
                (isApiGitHubHost(releasesEndpointUrl) || isLocalhostEndpoint(releasesEndpointUrl))

            val rawJson = executeReleasesRequest(
                currentVersionName = currentVersionName,
                includePreReleases = includePreReleases,
                authToken = if (sendAuth) token else null,
                allowEtagCache = true
            ) ?: return@withContext Result.success(null)

            val releases = parseReleasesPayload(rawJson)
            val bestCandidate = selectNewestEligibleRelease(
                releases = releases,
                currentVersionName = currentVersionName,
                includePreReleases = includePreReleases
            ) ?: return@withContext Result.success(null)

            val (release, candidateTag, apkAsset) = bestCandidate
            val sha256 = resolveAssetSha256(release, apkAsset)
            val isPreRelease = isPreReleaseRelease(release, candidateTag)

            Result.success(
                SelfUpdateInfo(
                    versionName = candidateTag.trim().removePrefix("v").removePrefix("V"),
                    tagName = candidateTag,
                    releaseNotes = release.safeBody,
                    downloadUrl = apkAsset.safeDownloadUrl,
                    apkSize = apkAsset.size,
                    expectedSha256 = sha256,
                    isPreRelease = isPreRelease
                )
            )
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (fallbackSuccess: WebFallbackOutcomeException) {
            Result.success(fallbackSuccess.info)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private class WebFallbackOutcomeException(val info: SelfUpdateInfo?) : Exception()

    private fun executeReleasesRequest(
        currentVersionName: String,
        includePreReleases: Boolean,
        authToken: String?,
        allowEtagCache: Boolean
    ): String? {
        val requestBuilder = Request.Builder()
            .url(releasesEndpointUrl)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "ApkUp/${BuildConfig.VERSION_NAME}")

        if (!authToken.isNullOrBlank()) {
            requestBuilder.header("Authorization", "Bearer $authToken")
        }

        val cachedEnvelope = if (allowEtagCache) readVerifiedCacheEnvelope() else null
        val cachedEtag = cachedEnvelope?.etag.orEmpty()
        val cachedJson = cachedEnvelope?.payload.orEmpty()
        if (cachedEtag.isNotBlank() && cachedJson.isNotBlank()) {
            requestBuilder.header("If-None-Match", cachedEtag)
        }

        return okHttpClient.newCall(requestBuilder.build()).execute().use { response ->
            val cooldownMs = SourceHealthTracker.recordRateLimitHeaders(
                sourceName = GitHubSource.name,
                remainingRaw = response.header("x-ratelimit-remaining"),
                totalRaw = response.header("x-ratelimit-limit"),
                resetEpochSecondsRaw = response.header("x-ratelimit-reset")
            )

            when {
                response.code == 304 && cachedEtag.isNotBlank() -> {
                    val responseEtag = response.header("ETag").orEmpty().trim()
                    val currentEnvelope = readVerifiedCacheEnvelope()
                    val etagMatches = currentEnvelope != null &&
                        currentEnvelope.etag == cachedEtag &&
                        (responseEtag.isBlank() || responseEtag == cachedEtag)
                    val validCache = etagMatches &&
                        runCatching { parseReleasesPayload(currentEnvelope.payload) }.isSuccess
                    if (validCache) {
                        currentEnvelope.payload
                    } else {
                        clearReleasesCache()
                        executeReleasesRequest(
                            currentVersionName = currentVersionName,
                            includePreReleases = includePreReleases,
                            authToken = authToken,
                            allowEtagCache = false
                        )
                    }
                }
                response.code == 401 && !authToken.isNullOrBlank() -> {
                    SourceHealthTracker.recordError(
                        sourceName = GitHubSource.name,
                        message = "HTTP 401 (GitHub token rejected; retried anonymously)",
                        cooldownDurationMillis = 0L
                    )
                    executeReleasesRequest(
                        currentVersionName = currentVersionName,
                        includePreReleases = includePreReleases,
                        authToken = null,
                        allowEtagCache = allowEtagCache
                    )
                }
                response.code == 403 || response.code == 429 -> {
                    SourceHealthTracker.recordError(
                        sourceName = GitHubSource.name,
                        message = "HTTP ${response.code} (GitHub API rate limit)",
                        cooldownDurationMillis = cooldownMs
                    )
                    if (!includePreReleases && webLatestReleaseUrl.isNotBlank()) {
                        when (val outcome = evaluateWebReleaseFallback(currentVersionName)) {
                            is WebFallbackOutcome.UpdateAvailable -> throw WebFallbackOutcomeException(outcome.info)
                            WebFallbackOutcome.UpToDate -> throw WebFallbackOutcomeException(null)
                            WebFallbackOutcome.Unavailable -> Unit
                        }
                    }
                    if (cachedJson.isNotBlank()) {
                        val validCached = runCatching { parseReleasesPayload(cachedJson) }.isSuccess
                        if (validCached) {
                            cachedJson
                        } else {
                            clearReleasesCache()
                            throw IOException("HTTP ${response.code} when checking GitHub releases (cached payload invalid)")
                        }
                    } else {
                        throw IOException("HTTP ${response.code} when checking GitHub releases")
                    }
                }
                !response.isSuccessful -> {
                    throw IOException("HTTP ${response.code} when checking GitHub releases")
                }
                else -> {
                    val freshJson = response.body.byteStream().use { input ->
                        readUtf8Bounded(input, MAX_RELEASES_JSON_BYTES)
                    }
                    parseReleasesPayload(freshJson)
                    val freshEtag = response.header("ETag").orEmpty().trim()
                    if (freshEtag.isNotBlank()) {
                        writeCachedReleasesJson(freshJson, freshEtag)
                    }
                    freshJson
                }
            }
        }
    }

    internal fun checkViaWebReleaseFallback(
        currentVersionName: String,
        supportedAbis: Array<String> = supportedAbisProvider()
    ): SelfUpdateInfo? =
        (evaluateWebReleaseFallback(currentVersionName, supportedAbis) as? WebFallbackOutcome.UpdateAvailable)?.info

    internal fun evaluateWebReleaseFallback(
        currentVersionName: String,
        supportedAbis: Array<String> = supportedAbisProvider()
    ): WebFallbackOutcome {
        return runCatching {
            val latestReq = Request.Builder()
                .url(webLatestReleaseUrl)
                .header("User-Agent", "ApkUp/${BuildConfig.VERSION_NAME}")
                .build()
            val resolvedTag = okHttpClient.newCall(latestReq).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching WebFallbackOutcome.Unavailable
                val finalUrl = resp.request.url
                val isAllowedGitHubTarget = finalUrl.scheme.equals("https", ignoreCase = true) &&
                    finalUrl.host.equals("github.com", ignoreCase = true)
                val isAllowedLocalhostTarget = isLocalhostEndpoint(webLatestReleaseUrl) &&
                    isLocalhostEndpoint(finalUrl.toString())
                if (!isAllowedGitHubTarget && !isAllowedLocalhostTarget) {
                    return@runCatching WebFallbackOutcome.Unavailable
                }
                val segments = finalUrl.pathSegments.filter { it.isNotBlank() }
                val isCanonicalRepoTagPath = segments.size == 5 &&
                    segments[0].equals("DurchEins", ignoreCase = true) &&
                    segments[1].equals("apkup", ignoreCase = true) &&
                    segments[2].equals("releases", ignoreCase = true) &&
                    segments[3].equals("tag", ignoreCase = true)
                val isLocalhostShortTagPath = isAllowedLocalhostTarget &&
                    segments.size == 3 &&
                    segments[0].equals("releases", ignoreCase = true) &&
                    segments[1].equals("tag", ignoreCase = true)
                val tag = when {
                    isCanonicalRepoTagPath -> segments[4]
                    isLocalhostShortTagPath -> segments[2]
                    else -> ""
                }
                tag.takeIf { it.isNotBlank() && !it.equals("latest", ignoreCase = true) }
            } ?: return@runCatching WebFallbackOutcome.Unavailable

            if (!hasNumericVersion(resolvedTag)) return@runCatching WebFallbackOutcome.Unavailable
            if (parseVersion(resolvedTag).preRelease != null) return@runCatching WebFallbackOutcome.Unavailable
            if (!isNewerVersion(currentVersionName, resolvedTag)) return@runCatching WebFallbackOutcome.UpToDate

            val webBase = webLatestReleaseUrl.substringBefore("/releases/latest")
            val expandedUrl = webBase.toHttpUrlOrNull()?.newBuilder()
                ?.addPathSegment("releases")
                ?.addPathSegment("expanded_assets")
                ?.addPathSegment(resolvedTag)
                ?.build()
                ?: return@runCatching WebFallbackOutcome.Unavailable
            val assetsReq = Request.Builder()
                .url(expandedUrl)
                .header("User-Agent", "ApkUp/${BuildConfig.VERSION_NAME}")
                .build()
            val html = okHttpClient.newCall(assetsReq).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching WebFallbackOutcome.Unavailable
                resp.body.byteStream().use { input -> readUtf8Bounded(input, MAX_WEB_HTML_BYTES) }
            }

            val doc = Jsoup.parse(html, webBase)
            val assetLinks = doc.select("a[href]").mapNotNull { el ->
                val absUrl = el.absUrl("href").trim()
                if (!isTrustedDownloadUrl(absUrl)) return@mapNotNull null
                val parsed = runCatching { URI.create(absUrl) }.getOrNull() ?: return@mapNotNull null
                if (parsed.host?.equals("github.com", ignoreCase = true) == true &&
                    !parsed.path.orEmpty().startsWith("/DurchEins/apkup/releases/download/", ignoreCase = true)
                ) {
                    return@mapNotNull null
                }
                val rawFileName = absUrl.substringBefore('#').substringBefore('?').substringAfterLast('/')
                val fileName = Rfc3986Decoder.decodeFileName(rawFileName) ?: return@mapNotNull null
                GitHubAsset(
                    name = fileName,
                    size = 0L,
                    browser_download_url = absUrl
                )
            }
            val apkAsset = selectBestApkAsset(assetLinks, supportedAbis)
                ?: return@runCatching WebFallbackOutcome.Unavailable

            val syntheticRelease = GitHubRelease(
                tag_name = resolvedTag,
                name = resolvedTag,
                assets = assetLinks
            )
            val sha256 = resolveAssetSha256(syntheticRelease, apkAsset)
            WebFallbackOutcome.UpdateAvailable(
                SelfUpdateInfo(
                    versionName = resolvedTag.trim().removePrefix("v").removePrefix("V"),
                    tagName = resolvedTag,
                    releaseNotes = "",
                    downloadUrl = apkAsset.safeDownloadUrl,
                    apkSize = apkAsset.size,
                    expectedSha256 = sha256,
                    isPreRelease = false
                )
            )
        }.getOrElse { WebFallbackOutcome.Unavailable }
    }

    internal fun parseReleasesPayload(rawJson: String): List<GitHubRelease> {
        val element: JsonElement = try {
            gson.fromJson(rawJson, JsonElement::class.java)
        } catch (e: Exception) {
            throw IOException("Could not parse GitHub release JSON", e)
        } ?: throw IOException("Could not parse GitHub release JSON")
        return when {
            element.isJsonArray -> {
                val listType = object : TypeToken<List<GitHubRelease>>() {}.type
                try {
                    gson.fromJson<List<GitHubRelease>>(element, listType).orEmpty().filterNotNull()
                } catch (e: Exception) {
                    throw IOException("Could not parse GitHub release JSON array", e)
                }
            }
            element.isJsonObject -> {
                try {
                    listOfNotNull(gson.fromJson(element, GitHubRelease::class.java))
                } catch (e: Exception) {
                    throw IOException("Could not parse GitHub release JSON object", e)
                }
            }
            else -> throw IOException("Unexpected JSON payload type for GitHub releases")
        }
    }

    internal fun isPreReleaseRelease(release: GitHubRelease, candidateTag: String): Boolean =
        release.prerelease || parseVersion(candidateTag).preRelease != null

    internal fun selectNewestEligibleRelease(
        releases: List<GitHubRelease>,
        currentVersionName: String,
        includePreReleases: Boolean = false,
        supportedAbis: Array<String> = supportedAbisProvider()
    ): Triple<GitHubRelease, String, GitHubAsset>? {
        var best: Triple<GitHubRelease, String, GitHubAsset>? = null

        for (release in releases) {
            if (release.draft) continue
            val candidateTag = release.safeTagName.ifBlank { release.safeName }
            if (candidateTag.isBlank()) continue
            val isPreRelease = isPreReleaseRelease(release, candidateTag)
            if (isPreRelease && !includePreReleases) continue
            if (!isNewerVersion(currentVersionName, candidateTag)) continue

            val apkAsset = selectBestApkAsset(release.safeAssets, supportedAbis) ?: continue

            val currentBest = best
            if (currentBest == null || isNewerVersion(currentBest.second, candidateTag)) {
                best = Triple(release, candidateTag, apkAsset)
            }
        }
        return best
    }

    internal fun selectBestApkAsset(
        assets: List<GitHubAsset>,
        supportedAbis: Array<String> = supportedAbisProvider()
    ): GitHubAsset? {
        val trustedAssets = assets.filter { isTrustedDownloadUrl(it.safeDownloadUrl) }
        if (trustedAssets.isEmpty()) return null

        val apkUpPreferred = trustedAssets.filter {
            it.safeName.startsWith("ApkUp-", ignoreCase = true)
        }
        return ReleaseAssetFilter.findBestApk(
            assets = apkUpPreferred,
            getFilename = { it.safeName },
            supportedAbis = supportedAbis
        ) ?: ReleaseAssetFilter.findBestApk(
            assets = trustedAssets,
            getFilename = { it.safeName },
            supportedAbis = supportedAbis
        )
    }

    internal fun isEligibleApkAsset(asset: GitHubAsset): Boolean {
        val name = asset.safeName
        return name.endsWith(".apk", ignoreCase = true) &&
            !ReleaseAssetFilter.isExcludedApkFilename(name) &&
            isTrustedDownloadUrl(asset.safeDownloadUrl)
    }

    internal fun isTrustedDownloadUrl(url: String): Boolean {
        if (!url.startsWith("https://", ignoreCase = true)) return false
        val host = runCatching { java.net.URI.create(url).host?.lowercase(Locale.ROOT) }.getOrNull() ?: return false
        return host in ALLOWED_SELF_UPDATE_HOSTS
    }

    private fun resolveAssetSha256(release: GitHubRelease, apkAsset: GitHubAsset): String? {
        ApkIntegrityVerifier.normalizeSha256Hex(apkAsset.digest)?.let { return it }

        val exactSidecar = release.safeAssets.firstOrNull { asset ->
            asset.safeName.equals("${apkAsset.safeName}.sha256", ignoreCase = true) ||
                asset.safeName.equals("${apkAsset.safeName}.sha256sum", ignoreCase = true)
        }
        val sidecar = exactSidecar ?: release.safeAssets.firstOrNull { asset ->
            asset.safeName.equals("SHA256SUMS", ignoreCase = true) ||
                asset.safeName.equals("SHA256SUMS.txt", ignoreCase = true) ||
                asset.safeName.endsWith(".sha256", ignoreCase = true) ||
                asset.safeName.endsWith(".sha256sum", ignoreCase = true)
        } ?: return null

        if (!isTrustedDownloadUrl(sidecar.safeDownloadUrl)) return null
        return runCatching {
            val req = Request.Builder()
                .url(sidecar.safeDownloadUrl)
                .header("User-Agent", "ApkUp/${BuildConfig.VERSION_NAME}")
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val snippet = resp.body.byteStream().use { input ->
                    readUtf8Bounded(input, MAX_SHA256_SIDECAR_BYTES)
                }
                val hashRegex = Regex("\\b([0-9a-fA-F]{64})\\b")
                val sha256LineRegex = Regex("^([0-9a-fA-F]{64})\\s+\\*?(.+)$")
                val matchingHash = snippet.lineSequence().firstNotNullOfOrNull { line ->
                    val match = sha256LineRegex.matchEntire(line.trim()) ?: return@firstNotNullOfOrNull null
                    val fileCol = match.groupValues[2].trim().substringAfterLast('/')
                    if (fileCol.equals(apkAsset.safeName, ignoreCase = true)) {
                        match.groupValues[1]
                    } else {
                        null
                    }
                }
                val token = matchingHash ?: if (exactSidecar != null) {
                    hashRegex.find(snippet)?.groupValues?.getOrNull(1)
                } else {
                    null
                }
                ApkIntegrityVerifier.normalizeSha256Hex(token)
            }
        }.getOrNull()
    }

    internal data class ParsedVersion(
        val segments: List<Long>,
        val preRelease: String?,
        val buildNumber: Int = 0
    ) {
        val major: Int get() = segments.getOrNull(0)?.toInt() ?: 0
        val minor: Int get() = segments.getOrNull(1)?.toInt() ?: 0
        val patch: Int get() = segments.getOrNull(2)?.toInt() ?: 0
    }

    private fun cleanVersionString(versionStr: String): String {
        var clean = versionStr
            .substringBefore("+")
            .substringBefore("(")
            .trim()
        if (clean.endsWith(".apk", ignoreCase = true)) {
            clean = clean.dropLast(4)
        }
        return clean
            .removePrefix("ApkUp-")
            .removePrefix("apkup-")
            .removePrefix("v")
            .removePrefix("V")
            .trim()
            .replace(Regex("(?i)-build\\d+$"), "")
            .trimEnd('-')
    }

    internal fun hasNumericVersion(versionStr: String): Boolean {
        val clean = cleanVersionString(versionStr)
        if (clean.isBlank()) return false
        val base = clean.split("-", limit = 2)[0].trim()
        if (base.isBlank()) return false
        val parts = base.split(".")
        return parts.isNotEmpty() && parts.all { part ->
            val trimmed = part.trim()
            trimmed.isNotEmpty() && trimmed.all { it.isDigit() } && trimmed.toLongOrNull() != null
        }
    }

    internal fun parseVersion(versionStr: String): ParsedVersion {
        // SemVer 2.0.0 strictly ignores build metadata after '+'; keep "(build)" tie-breaker only for legacy strings
        val hasBuildMetadata = versionStr.contains("+")
        val buildNum = if (hasBuildMetadata) {
            0
        } else {
            Regex("\\((\\d+)\\)").find(versionStr)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        }
        val clean = cleanVersionString(versionStr)
        val baseAndPre = clean.split("-", limit = 2)
        val baseParts = baseAndPre[0].trim().split(".")
        val segments = baseParts.map { it.trim().toLongOrNull() ?: 0L }
        val preRelease = baseAndPre.getOrNull(1)?.trim()?.trimEnd('-')?.takeIf { it.isNotEmpty() }
        return ParsedVersion(segments = segments, preRelease = preRelease, buildNumber = buildNum)
    }

    internal fun isNewerVersion(currentVersionName: String, candidateTagName: String): Boolean {
        val current = parseVersion(currentVersionName)
        val candidate = parseVersion(candidateTagName)

        val maxSegments = maxOf(current.segments.size, candidate.segments.size)
        for (i in 0 until maxSegments) {
            val currentSeg = current.segments.getOrElse(i) { 0L }
            val candidateSeg = candidate.segments.getOrElse(i) { 0L }
            if (candidateSeg != currentSeg) return candidateSeg > currentSeg
        }

        if (current.preRelease != null && candidate.preRelease == null) return true
        if (current.preRelease == null && candidate.preRelease != null) return false

        if (current.preRelease != null && candidate.preRelease != null) {
            val preCmp = comparePreRelease(candidate.preRelease, current.preRelease)
            if (preCmp != 0) return preCmp > 0
        }

        if (current.buildNumber > 0 && candidate.buildNumber > 0 && candidate.buildNumber != current.buildNumber) {
            return candidate.buildNumber > current.buildNumber
        }

        return false
    }

    private fun preReleaseRank(type: String): Int? = when (type) {
        "dev", "nightly", "canary", "snapshot" -> 0
        "alpha", "a" -> 1
        "beta", "b" -> 2
        "rc" -> 3
        else -> null
    }

    private fun comparePreRelease(candidate: String, current: String): Int {
        val cType = candidate.replace(Regex("\\d+"), "").trim('.', '-', '_').lowercase(Locale.ROOT)
        val curType = current.replace(Regex("\\d+"), "").trim('.', '-', '_').lowercase(Locale.ROOT)
        if (cType != curType) {
            val cRank = preReleaseRank(cType)
            val curRank = preReleaseRank(curType)
            return if (cRank != null && curRank != null && cRank != curRank) {
                cRank.compareTo(curRank)
            } else {
                cType.compareTo(curType)
            }
        }
        val cNums = Regex("\\d+").findAll(candidate).mapNotNull { it.value.toIntOrNull() }.toList()
        val curNums = Regex("\\d+").findAll(current).mapNotNull { it.value.toIntOrNull() }.toList()
        val maxLen = maxOf(cNums.size, curNums.size)
        for (i in 0 until maxLen) {
            val cmp = cNums.getOrElse(i) { 0 }.compareTo(curNums.getOrElse(i) { 0 })
            if (cmp != 0) return cmp
        }
        return 0
    }
}
