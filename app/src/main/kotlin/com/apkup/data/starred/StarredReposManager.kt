package com.apkup.data.starred

import com.apkup.BuildConfig
import com.apkup.data.obtainium.ObtainiumManager
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.ui.CodebergSource
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.GitLabSource
import com.apkup.repository.RepoHostValidator
import com.apkup.util.SourceHealthTracker
import com.apkup.util.readUtf8Bounded
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

enum class StarredForge(val typeKey: String, val displayName: String) {
    GITHUB("github", "GitHub"),
    GITLAB("gitlab", "GitLab"),
    CODEBERG("codeberg", "Codeberg")
}

data class StarredRepoItem(
    val forge: StarredForge,
    val fullSlug: String,
    val name: String,
    val description: String = "",
    val htmlUrl: String = "",
    val language: String = "",
    val topics: List<String> = emptyList(),
    val starsCount: Int = 0,
    val isArchived: Boolean = false
)

enum class StarredMatchKind {
    MATCHED_INSTALLED,
    MATCHED_WATCHLIST,
    UNMAPPED_ANDROID_HINT,
    UNMAPPED_OTHER
}

data class StarredImportCandidate(
    val item: StarredRepoItem,
    val binding: RepoBinding,
    val matchedPackageName: String? = null,
    val matchedAppName: String? = null,
    val alreadyCustomLinked: Boolean = false,
    val matchKind: StarredMatchKind = StarredMatchKind.UNMAPPED_OTHER,
    val hasApkRelease: Boolean? = null,
    val evidenceTier: DiscoveryEvidenceTier? = null
)

data class ApkProbeResult(
    val hasApkRelease: Boolean,
    val detectedPackageId: String? = null,
    val latestTag: String? = null,
    val evidenceTier: DiscoveryEvidenceTier? = null
)

data class StarredFetchResult(
    val forge: StarredForge,
    val candidates: List<StarredImportCandidate> = emptyList(),
    val totalFetched: Int = 0,
    val usedToken: Boolean = false,
    val httpErrorCode: Int? = null,
    val errorMessage: String? = null
)

object StarredReposManager {
    private const val MAX_PAGE_BYTES = 2 * 1024 * 1024 // 2 MB cap per page
    private const val MAX_PROBE_JSON_BYTES = 256 * 1024
    private const val MAX_SOURCE_TEXT_BYTES = 64 * 1024
    private const val DEFAULT_MAX_PAGES = 3
    private const val RELEASE_PROBE_LIMIT = 5
    private val USERNAME_REGEX = Regex("^[A-Za-z0-9_.-]+$")
    private val APK_LINK_REGEX = Regex("""[^\s)"']+\.apk""", RegexOption.IGNORE_CASE)

    internal data class ParsedStarredPage(
        val items: List<StarredRepoItem>,
        val rawCount: Int
    )

    private val diagnosticGson by lazy {
        GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create()
    }

    fun isValidUsername(raw: String): Boolean {
        val clean = raw.trim()
        return clean.length in 1..64 &&
            clean != "." &&
            clean != ".." &&
            USERNAME_REGEX.matches(clean)
    }

    internal fun sanitizeToken(rawToken: String?): String =
        rawToken?.trim()?.filter { it in '!'..'~' }.orEmpty()

    private fun isTrustedForgeApiUrl(forge: StarredForge, url: HttpUrl, allowLoopbackForTest: Boolean): Boolean {
        if (allowLoopbackForTest && url.scheme == "http" && (url.host == "localhost" || url.host == "127.0.0.1")) {
            return true
        }
        if (url.scheme != "https") return false
        val expectedHost = when (forge) {
            StarredForge.GITHUB -> "api.github.com"
            StarredForge.GITLAB -> "gitlab.com"
            StarredForge.CODEBERG -> "codeberg.org"
        }
        return url.host.equals(expectedHost, ignoreCase = true)
    }

    suspend fun fetchStarredRepos(
        okHttpClient: OkHttpClient,
        forge: StarredForge,
        username: String = "",
        rawToken: String = "",
        knownBindings: Map<String, RepoBinding> = emptyMap(),
        customBindings: Map<String, RepoBinding> = emptyMap(),
        installedAppsByPkg: Map<String, String> = emptyMap(),
        fdroidCacheDir: File? = null,
        maxPages: Int = DEFAULT_MAX_PAGES
    ): StarredFetchResult = fetchStarredReposInternal(
        okHttpClient = okHttpClient,
        forge = forge,
        username = username,
        rawToken = rawToken,
        knownBindings = knownBindings,
        customBindings = customBindings,
        installedAppsByPkg = installedAppsByPkg,
        fdroidCacheDir = fdroidCacheDir,
        maxPages = maxPages,
        baseApiUrlOverride = null
    )

    internal suspend fun fetchStarredReposForTest(
        okHttpClient: OkHttpClient,
        forge: StarredForge,
        username: String = "",
        rawToken: String = "",
        knownBindings: Map<String, RepoBinding> = emptyMap(),
        customBindings: Map<String, RepoBinding> = emptyMap(),
        installedAppsByPkg: Map<String, String> = emptyMap(),
        fdroidCacheDir: File? = null,
        maxPages: Int = DEFAULT_MAX_PAGES,
        baseApiUrlOverride: String? = null
    ): StarredFetchResult = fetchStarredReposInternal(
        okHttpClient = okHttpClient,
        forge = forge,
        username = username,
        rawToken = rawToken,
        knownBindings = knownBindings,
        customBindings = customBindings,
        installedAppsByPkg = installedAppsByPkg,
        fdroidCacheDir = fdroidCacheDir,
        maxPages = maxPages,
        baseApiUrlOverride = baseApiUrlOverride
    )

    private suspend fun fetchStarredReposInternal(
        okHttpClient: OkHttpClient,
        forge: StarredForge,
        username: String = "",
        rawToken: String = "",
        knownBindings: Map<String, RepoBinding> = emptyMap(),
        customBindings: Map<String, RepoBinding> = emptyMap(),
        installedAppsByPkg: Map<String, String> = emptyMap(),
        fdroidCacheDir: File? = null,
        maxPages: Int = DEFAULT_MAX_PAGES,
        baseApiUrlOverride: String? = null
    ): StarredFetchResult = withContext(Dispatchers.IO) {
        val cleanUser = username.trim()
        val token = sanitizeToken(rawToken)
        if (cleanUser.isEmpty() && token.isEmpty()) {
            return@withContext StarredFetchResult(
                forge = forge,
                errorMessage = "Enter a public username or configure a token first."
            )
        }
        if (cleanUser.isNotEmpty() && !isValidUsername(cleanUser)) {
            return@withContext StarredFetchResult(
                forge = forge,
                errorMessage = "Invalid username format."
            )
        }

        val defaultBase = when (forge) {
            StarredForge.GITHUB -> "https://api.github.com"
            StarredForge.GITLAB -> "https://gitlab.com"
            StarredForge.CODEBERG -> "https://codeberg.org"
        }
        val cleanOverride = baseApiUrlOverride?.trim()?.takeIf { it.isNotEmpty() }
        val baseHttpUrl = (cleanOverride ?: defaultBase)
            .toHttpUrlOrNull()
            ?: return@withContext StarredFetchResult(forge = forge, errorMessage = "Invalid API base URL.")

        if (!isTrustedForgeApiUrl(forge, baseHttpUrl, allowLoopbackForTest = cleanOverride != null)) {
            return@withContext StarredFetchResult(forge = forge, errorMessage = "Untrusted API host.")
        }

        val perPage = if (forge == StarredForge.CODEBERG) 50 else 100
        val collected = mutableListOf<StarredRepoItem>()
        val safeMaxPages = maxPages.coerceIn(1, 10)

        try {
            for (page in 1..safeMaxPages) {
                val pageUrl = buildPageUrl(
                    forge = forge,
                    baseUrl = baseHttpUrl,
                    username = cleanUser,
                    page = page,
                    perPage = perPage
                )
                val req = newForgeApiRequest(
                    forge = forge,
                    url = pageUrl,
                    token = token,
                    acceptHeader = if (forge == StarredForge.GITHUB) "application/vnd.github+json" else "application/json"
                )

                okHttpClient.newCall(req).execute().use { response ->
                    val cooldownMs = recordForgeHeaders(forge, response)
                    if (response.code == 401) {
                        return@withContext StarredFetchResult(
                            forge = forge,
                            usedToken = token.isNotEmpty(),
                            httpErrorCode = 401,
                            errorMessage = "HTTP 401"
                        )
                    }
                    if (isRateLimitResponse(forge, response)) {
                        SourceHealthTracker.recordError(
                            sourceName = forgeSourceName(forge),
                            message = "HTTP ${response.code} (${forge.displayName} starred API rate limit)",
                            cooldownDurationMillis = cooldownMs
                        )
                        return@withContext StarredFetchResult(
                            forge = forge,
                            usedToken = token.isNotEmpty(),
                            httpErrorCode = response.code,
                            errorMessage = "HTTP ${response.code}"
                        )
                    }
                    if (response.code == 403) {
                        return@withContext StarredFetchResult(
                            forge = forge,
                            usedToken = token.isNotEmpty(),
                            httpErrorCode = 403,
                            errorMessage = "HTTP 403"
                        )
                    }
                    if (response.code == 404) {
                        return@withContext StarredFetchResult(
                            forge = forge,
                            usedToken = token.isNotEmpty(),
                            httpErrorCode = 404,
                            errorMessage = "HTTP 404"
                        )
                    }
                    if (!response.isSuccessful) {
                        return@withContext StarredFetchResult(
                            forge = forge,
                            usedToken = token.isNotEmpty(),
                            httpErrorCode = response.code,
                            errorMessage = "HTTP ${response.code}"
                        )
                    }

                    val bodyStr = response.body.byteStream().use { readUtf8Bounded(it, MAX_PAGE_BYTES) }
                    val parsedPage = parseStarredPage(forge, bodyStr)
                    collected.addAll(parsedPage.items)
                    if (parsedPage.rawCount < perPage) {
                        val fdroidRepoIndex = buildFDroidRepoToPackageIndex(fdroidCacheDir)
                        return@withContext StarredFetchResult(
                            forge = forge,
                            candidates = matchStarredRepos(
                                repos = collected,
                                knownBindings = knownBindings,
                                customBindings = customBindings,
                                installedAppsByPkg = installedAppsByPkg,
                                fdroidRepoToPkgs = fdroidRepoIndex
                            ),
                            totalFetched = collected.size,
                            usedToken = token.isNotEmpty()
                        )
                    }
                }
            }

            val fdroidRepoIndex = buildFDroidRepoToPackageIndex(fdroidCacheDir)
            StarredFetchResult(
                forge = forge,
                candidates = matchStarredRepos(
                    repos = collected,
                    knownBindings = knownBindings,
                    customBindings = customBindings,
                    installedAppsByPkg = installedAppsByPkg,
                    fdroidRepoToPkgs = fdroidRepoIndex
                ),
                totalFetched = collected.size,
                usedToken = token.isNotEmpty()
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (io: IOException) {
            StarredFetchResult(
                forge = forge,
                usedToken = token.isNotEmpty(),
                errorMessage = ObtainiumManager.redactDiagnosticSecrets(io.message ?: io.javaClass.simpleName)
            )
        } catch (t: Throwable) {
            StarredFetchResult(
                forge = forge,
                usedToken = token.isNotEmpty(),
                errorMessage = ObtainiumManager.redactDiagnosticSecrets(t.message ?: t.javaClass.simpleName)
            )
        }
    }

    private fun buildPageUrl(
        forge: StarredForge,
        baseUrl: HttpUrl,
        username: String,
        page: Int,
        perPage: Int
    ): HttpUrl {
        val builder = baseUrl.newBuilder()
        when (forge) {
            StarredForge.GITHUB -> {
                if (username.isNotEmpty()) {
                    builder.addPathSegment("users")
                    builder.addPathSegment(username)
                    builder.addPathSegment("starred")
                } else {
                    builder.addPathSegment("user")
                    builder.addPathSegment("starred")
                }
                builder.addQueryParameter("per_page", perPage.toString())
                builder.addQueryParameter("page", page.toString())
            }
            StarredForge.GITLAB -> {
                builder.addPathSegment("api")
                builder.addPathSegment("v4")
                if (username.isNotEmpty()) {
                    builder.addPathSegment("users")
                    builder.addPathSegment(username)
                    builder.addPathSegment("starred_projects")
                } else {
                    builder.addPathSegment("projects")
                    builder.addQueryParameter("starred", "true")
                }
                builder.addQueryParameter("simple", "true")
                builder.addQueryParameter("per_page", perPage.toString())
                builder.addQueryParameter("page", page.toString())
            }
            StarredForge.CODEBERG -> {
                builder.addPathSegment("api")
                builder.addPathSegment("v1")
                if (username.isNotEmpty()) {
                    builder.addPathSegment("users")
                    builder.addPathSegment(username)
                    builder.addPathSegment("starred")
                } else {
                    builder.addPathSegment("user")
                    builder.addPathSegment("starred")
                }
                builder.addQueryParameter("limit", perPage.toString())
                builder.addQueryParameter("page", page.toString())
            }
        }
        return builder.build()
    }

    private fun isRateLimitResponse(forge: StarredForge, response: okhttp3.Response): Boolean {
        if (response.code == 429) return true
        if (response.code != 403) return false
        val remainingHeader = when (forge) {
            StarredForge.GITHUB -> response.header("x-ratelimit-remaining")
            StarredForge.GITLAB -> response.header("RateLimit-Remaining")
            StarredForge.CODEBERG -> response.header("X-RateLimit-Remaining")
        }
        val remaining = remainingHeader?.trim()?.toIntOrNull()
        if (remaining != null && remaining <= 0) return true
        return !response.header("Retry-After")?.trim().isNullOrEmpty()
    }

    private fun recordForgeHeaders(forge: StarredForge, response: okhttp3.Response): Long {
        return when (forge) {
            StarredForge.GITHUB -> SourceHealthTracker.recordRateLimitHeaders(
                sourceName = GitHubSource.name,
                remainingRaw = response.header("x-ratelimit-remaining"),
                totalRaw = response.header("x-ratelimit-limit"),
                resetEpochSecondsRaw = response.header("x-ratelimit-reset")
            )
            StarredForge.GITLAB -> SourceHealthTracker.recordRateLimitHeaders(
                sourceName = GitLabSource.name,
                remainingRaw = response.header("RateLimit-Remaining"),
                totalRaw = response.header("RateLimit-Limit"),
                resetEpochSecondsRaw = response.header("RateLimit-Reset")
            )
            StarredForge.CODEBERG -> SourceHealthTracker.recordRateLimitHeaders(
                sourceName = CodebergSource.name,
                remainingRaw = response.header("X-RateLimit-Remaining"),
                totalRaw = response.header("X-RateLimit-Limit"),
                resetEpochSecondsRaw = response.header("X-RateLimit-Reset")
            )
        }
    }

    private fun forgeSourceName(forge: StarredForge): String = when (forge) {
        StarredForge.GITHUB -> GitHubSource.name
        StarredForge.GITLAB -> GitLabSource.name
        StarredForge.CODEBERG -> CodebergSource.name
    }

    internal fun parseStarredPage(forge: StarredForge, rawJson: String): ParsedStarredPage = when (forge) {
        StarredForge.GITHUB -> parseArrayStrict(forge, rawJson, ::mapGitHubStarredObject)
        StarredForge.GITLAB -> parseArrayStrict(forge, rawJson, ::mapGitLabStarredObject)
        StarredForge.CODEBERG -> parseArrayStrict(forge, rawJson, ::mapCodebergStarredObject)
    }

    fun parseGitHubStarredJson(rawJson: String): List<StarredRepoItem> =
        parseArray(rawJson, ::mapGitHubStarredObject)

    fun parseGitLabStarredJson(rawJson: String): List<StarredRepoItem> =
        parseArray(rawJson, ::mapGitLabStarredObject)

    fun parseCodebergStarredJson(rawJson: String): List<StarredRepoItem> =
        parseArray(rawJson, ::mapCodebergStarredObject)

    private fun mapGitHubStarredObject(obj: JsonObject): StarredRepoItem? {
        val slug = obj.safeString("full_name")
        val segments = slug.split("/").filter { it.isNotBlank() }
        if (segments.size != 2 || !RepoHostValidator.isValidRepoSlugSegments(segments)) return null
        val name = obj.safeString("name").ifBlank { segments.last() }
        return StarredRepoItem(
            forge = StarredForge.GITHUB,
            fullSlug = segments.joinToString("/"),
            name = name,
            description = obj.safeString("description"),
            htmlUrl = obj.safeString("html_url"),
            language = obj.safeString("language"),
            topics = obj.safeStringList("topics"),
            starsCount = obj.safeInt("stargazers_count"),
            isArchived = obj.safeBoolean("archived")
        )
    }

    private fun mapGitLabStarredObject(obj: JsonObject): StarredRepoItem? {
        val slug = obj.safeString("path_with_namespace")
        val segments = slug.split("/").filter { it.isNotBlank() }
        if (segments.size < 2 || !RepoHostValidator.isValidRepoSlugSegments(segments)) return null
        val name = obj.safeString("name").ifBlank { segments.last() }
        val tagList = obj.safeStringList("tag_list").ifEmpty { obj.safeStringList("topics") }
        return StarredRepoItem(
            forge = StarredForge.GITLAB,
            fullSlug = segments.joinToString("/"),
            name = name,
            description = obj.safeString("description"),
            htmlUrl = obj.safeString("web_url"),
            language = obj.safeString("language"),
            topics = tagList,
            starsCount = obj.safeInt("star_count"),
            isArchived = obj.safeBoolean("archived")
        )
    }

    private fun mapCodebergStarredObject(obj: JsonObject): StarredRepoItem? {
        val slug = obj.safeString("full_name")
        val segments = slug.split("/").filter { it.isNotBlank() }
        if (segments.size != 2 || !RepoHostValidator.isValidRepoSlugSegments(segments)) return null
        val name = obj.safeString("name").ifBlank { segments.last() }
        val lang = obj.safeString("language")
        val topics = obj.safeStringList("topics")
        return StarredRepoItem(
            forge = StarredForge.CODEBERG,
            fullSlug = segments.joinToString("/"),
            name = name,
            description = obj.safeString("description"),
            htmlUrl = obj.safeString("html_url"),
            language = lang,
            topics = topics,
            starsCount = obj.safeInt("stars_count"),
            isArchived = obj.safeBoolean("archived")
        )
    }

    fun matchStarredRepos(
        repos: List<StarredRepoItem>,
        knownBindings: Map<String, RepoBinding>,
        customBindings: Map<String, RepoBinding>,
        installedAppsByPkg: Map<String, String>,
        fdroidRepoToPkgs: Map<String, List<String>> = emptyMap()
    ): List<StarredImportCandidate> {
        val discoveryMatches = RepoDiscoveryEngine.discoverStarredRepoMatches(
            repos = repos,
            knownBindings = knownBindings,
            customBindings = customBindings,
            installedAppsByPkg = installedAppsByPkg,
            fdroidRepoToPkgs = fdroidRepoToPkgs
        )

        val candidates = discoveryMatches.map { match ->
            StarredImportCandidate(
                item = match.item,
                binding = match.binding,
                matchedPackageName = match.matchedPackageName,
                matchedAppName = match.matchedAppName,
                alreadyCustomLinked = match.alreadyCustomLinked,
                matchKind = match.matchKind,
                evidenceTier = match.highestTier
            )
        }

        return candidates.sortedWith(
            compareBy<StarredImportCandidate> { it.matchKind.ordinal }
                .thenBy { it.item.isArchived }
                .thenByDescending { it.item.starsCount }
                .thenBy { it.item.name.lowercase(Locale.ROOT) }
        )
    }

    internal fun hasAndroidHint(item: StarredRepoItem): Boolean =
        RepoDiscoveryEngine.hasAndroidHint(item)

    private fun newForgeApiRequest(
        forge: StarredForge,
        url: HttpUrl,
        token: String,
        acceptHeader: String
    ): Request {
        val builder = Request.Builder()
            .url(url)
            .cacheControl(CacheControl.FORCE_NETWORK)
            .header("User-Agent", "ApkUp/${BuildConfig.VERSION_NAME}")
            .header("Accept", acceptHeader)
        if (token.isNotEmpty()) {
            val authPrefix = if (forge == StarredForge.CODEBERG) "token" else "Bearer"
            builder.header("Authorization", "$authPrefix $token")
        }
        return builder.build()
    }

    internal fun extractPackageIdFromSourceText(text: String): String? =
        RepoDiscoveryEngine.extractPackageIdFromSourceText(text)

    internal fun extractPackageIdFromApkFilename(filename: String): String? =
        RepoDiscoveryEngine.extractPackageIdFromApkFilename(filename)

    suspend fun probeApkReleaseAndPackageId(
        okHttpClient: OkHttpClient,
        forge: StarredForge,
        fullSlug: String,
        rawToken: String = "",
        detectPackageId: Boolean = true,
        fdroidCacheDir: File? = null
    ): ApkProbeResult = probeApkReleaseAndPackageIdInternal(
        okHttpClient = okHttpClient,
        forge = forge,
        fullSlug = fullSlug,
        rawToken = rawToken,
        detectPackageId = detectPackageId,
        fdroidCacheDir = fdroidCacheDir,
        baseApiUrlOverride = null
    )

    internal suspend fun probeApkReleaseAndPackageIdForTest(
        okHttpClient: OkHttpClient,
        forge: StarredForge,
        fullSlug: String,
        rawToken: String = "",
        detectPackageId: Boolean = true,
        fdroidCacheDir: File? = null,
        baseApiUrlOverride: String? = null
    ): ApkProbeResult = probeApkReleaseAndPackageIdInternal(
        okHttpClient = okHttpClient,
        forge = forge,
        fullSlug = fullSlug,
        rawToken = rawToken,
        detectPackageId = detectPackageId,
        fdroidCacheDir = fdroidCacheDir,
        baseApiUrlOverride = baseApiUrlOverride
    )

    suspend fun probeCandidatesBatch(
        okHttpClient: OkHttpClient,
        forge: StarredForge,
        candidates: List<StarredImportCandidate>,
        rawToken: String = "",
        fdroidCacheDir: File? = null,
        maxCount: Int = 25
    ): Map<String, ApkProbeResult> = probeCandidatesBatchInternal(
        okHttpClient = okHttpClient,
        forge = forge,
        candidates = candidates,
        rawToken = rawToken,
        fdroidCacheDir = fdroidCacheDir,
        maxCount = maxCount
    )

    internal suspend fun probeCandidatesBatchInternal(
        okHttpClient: OkHttpClient,
        forge: StarredForge,
        candidates: List<StarredImportCandidate>,
        rawToken: String = "",
        fdroidCacheDir: File? = null,
        maxCount: Int = 25,
        indexBuilder: (File?) -> Map<String, List<String>> = ::buildFDroidRepoToPackageIndex,
        baseApiUrlOverride: String? = null
    ): Map<String, ApkProbeResult> = coroutineScope {
        val gate = Semaphore(4)
        val targets = candidates.take(maxCount.coerceIn(1, 30))
        val hasUnmappedTargets = fdroidCacheDir != null && targets.any { it.matchedPackageName == null }
        val fdroidRepoIndex = if (hasUnmappedTargets) {
            withContext(Dispatchers.IO) {
                indexBuilder(fdroidCacheDir)
            }
        } else {
            emptyMap()
        }
        targets.map { candidate ->
            async {
                gate.withPermit {
                    val releaseResult = probeApkReleaseAndPackageIdInternal(
                        okHttpClient = okHttpClient,
                        forge = forge,
                        fullSlug = candidate.item.fullSlug,
                        rawToken = rawToken,
                        detectPackageId = false,
                        fdroidCacheDir = null,
                        baseApiUrlOverride = baseApiUrlOverride
                    )
                    // Resolve local F-Droid/Izzy cache hits via O(1) lookup BEFORE APK filename heuristics.
                    val cachedPkg = if (candidate.matchedPackageName == null) {
                        buildFDroidRepoKey(forge, candidate.item.fullSlug)?.let { key ->
                            fdroidRepoIndex[key]?.firstOrNull()
                        }
                    } else null
                    val finalPkg = cachedPkg ?: releaseResult.detectedPackageId
                    val finalTier = when {
                        cachedPkg != null -> DiscoveryEvidenceTier.FDROID_INDEX_CACHE
                        releaseResult.detectedPackageId != null -> releaseResult.evidenceTier
                        else -> null
                    }
                    candidate.item.fullSlug to releaseResult.copy(
                        detectedPackageId = finalPkg,
                        evidenceTier = finalTier
                    )
                }
            }
        }.awaitAll().toMap()
    }

    private data class ReleaseApkProbe(
        val hasApk: Boolean,
        val latestTag: String?,
        val pkgFromName: String?,
        val firstApkDownloadUrl: String?
    )

    private suspend fun probeApkReleaseAndPackageIdInternal(
        okHttpClient: OkHttpClient,
        forge: StarredForge,
        fullSlug: String,
        rawToken: String,
        detectPackageId: Boolean,
        fdroidCacheDir: File?,
        baseApiUrlOverride: String?
    ): ApkProbeResult = withContext(Dispatchers.IO) {
        val parts = fullSlug.trim().trim('/').split('/').filter { it.isNotBlank() }
        val validArity = if (forge == StarredForge.GITLAB) parts.size >= 2 else parts.size == 2
        if (!validArity || !RepoHostValidator.isValidRepoSlugSegments(parts)) {
            return@withContext ApkProbeResult(hasApkRelease = false)
        }

        val defaultBase = when (forge) {
            StarredForge.GITHUB -> "https://api.github.com"
            StarredForge.GITLAB -> "https://gitlab.com"
            StarredForge.CODEBERG -> "https://codeberg.org"
        }
        val cleanOverride = baseApiUrlOverride?.trim()?.takeIf { it.isNotEmpty() }
        val baseHttpUrl = (cleanOverride ?: defaultBase).toHttpUrlOrNull()
            ?: return@withContext ApkProbeResult(hasApkRelease = false)
        if (!isTrustedForgeApiUrl(forge, baseHttpUrl, allowLoopbackForTest = cleanOverride != null)) {
            return@withContext ApkProbeResult(hasApkRelease = false)
        }

        val token = sanitizeToken(rawToken)
        val allowLoopback = cleanOverride != null
        try {
            val releaseProbe = probeLatestReleaseForApk(
                okHttpClient = okHttpClient,
                forge = forge,
                baseUrl = baseHttpUrl,
                slugParts = parts,
                token = token
            )
            // Stage 1: Zero-cost offline F-Droid / IzzyOnDroid index lookup BEFORE APK filename heuristic
            var detectedPkg: String? = lookupPackageIdInFDroidCache(forge, fullSlug, fdroidCacheDir)
            var evidenceTier: DiscoveryEvidenceTier? = if (detectedPkg != null) {
                DiscoveryEvidenceTier.FDROID_INDEX_CACHE
            } else {
                null
            }

            if (detectedPkg == null && releaseProbe.pkgFromName != null) {
                detectedPkg = releaseProbe.pkgFromName
                evidenceTier = DiscoveryEvidenceTier.RELEASE_APK_EVIDENCE
            }

            if (detectPackageId && detectedPkg == null && !releaseProbe.firstApkDownloadUrl.isNullOrBlank()) {
                // Stage 3 (prioritized before Stage 2): Bounded zero-token HTTP-Range ZIP + binary AXML AndroidManifest.xml reader
                detectedPkg = ApkManifestRangeReader.readPackageIdFromRemoteApk(
                    okHttpClient = okHttpClient,
                    apkUrl = releaseProbe.firstApkDownloadUrl,
                    allowLoopbackForTest = allowLoopback
                )
                if (detectedPkg != null) {
                    evidenceTier = DiscoveryEvidenceTier.EXACT_PACKAGE_ID
                }
            }

            if (detectPackageId && detectedPkg == null) {
                // Stage 2: Check default `app/` first, then discover multi-module paths from
                // root and `android/` settings.gradle(.kts) in parallel, plus Flutter/KMP/root conventions.
                // Strictly prefer explicit `applicationId` over `namespace`, and ignore `com.android.library` modules.
                val probedModules = linkedSetOf<String>()
                val rateLimited = AtomicBoolean(false)
                val stage2Gate = Semaphore(4)
                var fallbackNamespacePkg: String? = null

                val (appExplicit, appFallback) = probeModulesBoundedParallel(
                    modules = listOf("app"),
                    probedModules = probedModules,
                    semaphore = stage2Gate,
                    rateLimited = rateLimited,
                    okHttpClient = okHttpClient,
                    forge = forge,
                    baseUrl = baseHttpUrl,
                    slugParts = parts,
                    token = token
                )
                if (appExplicit != null) {
                    detectedPkg = appExplicit
                } else if (fallbackNamespacePkg == null && appFallback != null) {
                    fallbackNamespacePkg = appFallback
                }

                if (detectedPkg == null && !rateLimited.get()) {
                    // Fetch all 4 settings files in parallel (capped by Semaphore(4))
                    val settingsPaths = listOf(
                        "settings.gradle.kts",
                        "settings.gradle",
                        "android/settings.gradle.kts",
                        "android/settings.gradle"
                    )
                    val settingsContents = coroutineScope {
                        settingsPaths.map { path ->
                            async {
                                if (rateLimited.get()) return@async null
                                stage2Gate.withPermit {
                                    if (rateLimited.get()) return@withPermit null
                                    when (
                                        val res = fetchRepoRawFileText(
                                            okHttpClient = okHttpClient,
                                            forge = forge,
                                            baseUrl = baseHttpUrl,
                                            slugParts = parts,
                                            relativePath = path,
                                            token = token,
                                            rateLimited = rateLimited
                                        )
                                    ) {
                                        is RawFileFetchResult.Found -> res.text
                                        RawFileFetchResult.NotFound, RawFileFetchResult.RateLimited -> null
                                    }
                                }
                            }
                        }.awaitAll()
                    }
                    val rootSettingsText = settingsContents[0]?.takeIf { it.isNotBlank() }
                        ?: settingsContents[1]?.takeIf { it.isNotBlank() }
                    val androidSettingsText = settingsContents[2]?.takeIf { it.isNotBlank() }
                        ?: settingsContents[3]?.takeIf { it.isNotBlank() }

                    val rootCandidateModules = if (!rootSettingsText.isNullOrBlank()) {
                        extractGradleModulePaths(rootSettingsText)
                            .filterNot { it in probedModules }
                            .take(4)
                    } else {
                        emptyList()
                    }
                    val androidCandidateModules = if (!androidSettingsText.isNullOrBlank()) {
                        extractGradleModulePaths(androidSettingsText)
                            .map { "android/${it.trim('/')}" }
                            .filterNot { it in probedModules || it in rootCandidateModules }
                            .take(4)
                    } else {
                        emptyList()
                    }

                    val discoveredModules = rootCandidateModules + androidCandidateModules
                    if (discoveredModules.isNotEmpty() && !rateLimited.get()) {
                        val (explicitPkg, fbPkg) = probeModulesBoundedParallel(
                            modules = discoveredModules,
                            probedModules = probedModules,
                            semaphore = stage2Gate,
                            rateLimited = rateLimited,
                            okHttpClient = okHttpClient,
                            forge = forge,
                            baseUrl = baseHttpUrl,
                            slugParts = parts,
                            token = token
                        )
                        if (explicitPkg != null) {
                            detectedPkg = explicitPkg
                        } else if (fallbackNamespacePkg == null && fbPkg != null) {
                            fallbackNamespacePkg = fbPkg
                        }
                    }
                }

                if (detectedPkg == null && !rateLimited.get()) {
                    val fallbackModules = listOf("android/app", "composeApp", "androidApp", "mobile", "")
                        .filterNot { it in probedModules }
                    val (explicitPkg, fbPkg) = probeModulesBoundedParallel(
                        modules = fallbackModules,
                        probedModules = probedModules,
                        semaphore = stage2Gate,
                        rateLimited = rateLimited,
                        okHttpClient = okHttpClient,
                        forge = forge,
                        baseUrl = baseHttpUrl,
                        slugParts = parts,
                        token = token
                    )
                    if (explicitPkg != null) {
                        detectedPkg = explicitPkg
                    } else if (fallbackNamespacePkg == null && fbPkg != null) {
                        fallbackNamespacePkg = fbPkg
                    }
                }

                if (detectedPkg == null && fallbackNamespacePkg != null) {
                    detectedPkg = fallbackNamespacePkg
                }
                if (detectedPkg != null) {
                    evidenceTier = DiscoveryEvidenceTier.MANIFEST_APP_ID
                }
            }

            ApkProbeResult(
                hasApkRelease = releaseProbe.hasApk,
                detectedPackageId = detectedPkg,
                latestTag = releaseProbe.latestTag,
                evidenceTier = evidenceTier
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            ApkProbeResult(hasApkRelease = false)
        }
    }

    private sealed class RawFileFetchResult {
        data class Found(val text: String) : RawFileFetchResult()
        data object NotFound : RawFileFetchResult()
        data object RateLimited : RawFileFetchResult()
    }

    private suspend fun probeModulesBoundedParallel(
        modules: List<String>,
        probedModules: MutableSet<String>,
        semaphore: Semaphore,
        rateLimited: AtomicBoolean,
        okHttpClient: OkHttpClient,
        forge: StarredForge,
        baseUrl: HttpUrl,
        slugParts: List<String>,
        token: String
    ): Pair<String?, String?> {
        val toProbe = modules.filter { probedModules.add(it) }
        if (toProbe.isEmpty() || rateLimited.get()) return null to null
        val results = arrayOfNulls<RepoDiscoveryEngine.SourcePackageIdMatch>(toProbe.size)
        try {
            coroutineScope {
                val foundExplicitAt = AtomicInteger(Int.MAX_VALUE)
                val jobs = ArrayList<Job>(toProbe.size)
                for (idx in toProbe.indices) {
                    val moduleDir = toProbe[idx]
                    val job = launch(start = CoroutineStart.LAZY) {
                        if (rateLimited.get() || idx >= foundExplicitAt.get()) return@launch
                        val match = semaphore.withPermit {
                            if (rateLimited.get() || idx >= foundExplicitAt.get()) return@withPermit null
                            probeGradleModuleFiles(
                                okHttpClient = okHttpClient,
                                forge = forge,
                                baseUrl = baseUrl,
                                slugParts = slugParts,
                                moduleDir = moduleDir,
                                token = token,
                                rateLimited = rateLimited
                            )
                        } ?: return@launch
                        results[idx] = match
                        if (!match.isAndroidLibrary && match.applicationId != null) {
                            var prev = foundExplicitAt.get()
                            while (idx < prev && !foundExplicitAt.compareAndSet(prev, idx)) {
                                prev = foundExplicitAt.get()
                            }
                            for (j in (idx + 1) until jobs.size) {
                                jobs[j].cancel()
                            }
                        }
                        if (rateLimited.get()) {
                            for (j in jobs.indices) {
                                if (j != idx) jobs[j].cancel()
                            }
                        }
                    }
                    jobs.add(job)
                }
                jobs.forEach { it.start() }
                jobs.forEach { it.join() }
            }
        } catch (ce: CancellationException) {
            if (!currentCoroutineContext().isActive) throw ce
        }
        var firstFallbackNamespace: String? = null
        for (match in results) {
            if (match == null || match.isAndroidLibrary) continue
            if (match.applicationId != null) {
                return match.applicationId to firstFallbackNamespace
            }
            if (firstFallbackNamespace == null && match.fallbackNamespace != null) {
                firstFallbackNamespace = match.fallbackNamespace
            }
        }
        return null to firstFallbackNamespace
    }

    private suspend fun probeGradleModuleFiles(
        okHttpClient: OkHttpClient,
        forge: StarredForge,
        baseUrl: HttpUrl,
        slugParts: List<String>,
        moduleDir: String,
        token: String,
        rateLimited: AtomicBoolean
    ): RepoDiscoveryEngine.SourcePackageIdMatch {
        val cleanModule = moduleDir.trim('/')
        val relPaths = if (cleanModule.isEmpty()) {
            listOf("build.gradle.kts", "build.gradle", "src/main/AndroidManifest.xml")
        } else {
            listOf(
                "$cleanModule/build.gradle.kts",
                "$cleanModule/build.gradle",
                "$cleanModule/src/main/AndroidManifest.xml"
            )
        }
        var fallbackNamespace: String? = null
        for (relPath in relPaths) {
            if (rateLimited.get()) break
            val fetchRes = fetchRepoRawFileText(
                okHttpClient = okHttpClient,
                forge = forge,
                baseUrl = baseUrl,
                slugParts = slugParts,
                relativePath = relPath,
                token = token,
                rateLimited = rateLimited
            )
            when (fetchRes) {
                RawFileFetchResult.RateLimited -> return RepoDiscoveryEngine.SourcePackageIdMatch(
                    fallbackNamespace = fallbackNamespace
                )
                RawFileFetchResult.NotFound -> continue
                is RawFileFetchResult.Found -> {
                    val text = fetchRes.text
                    if (text.isNotBlank()) {
                        val match = RepoDiscoveryEngine.extractSourcePackageIdMatch(text)
                        if (match.isAndroidLibrary) {
                            // Library module: stop probing this module (do not fall through to AndroidManifest.xml)
                            return match
                        }
                        if (match.applicationId != null) {
                            return match
                        }
                        if (fallbackNamespace == null && match.fallbackNamespace != null) {
                            fallbackNamespace = match.fallbackNamespace
                        }
                    }
                }
            }
        }
        return RepoDiscoveryEngine.SourcePackageIdMatch(fallbackNamespace = fallbackNamespace)
    }

    internal fun extractGradleModulePaths(settingsText: String): List<String> =
        RepoDiscoveryEngine.extractGradleModulePaths(settingsText)

    internal fun buildFDroidRepoKey(forge: StarredForge, fullSlug: String): String? {
        val cleanSlug = fullSlug.trim().trim('/').lowercase(Locale.ROOT).removeSuffix(".git")
        if (cleanSlug.isEmpty()) return null
        return RepoDiscoveryEngine.canonicalFDroidRepoKey(forge, cleanSlug)
    }

    internal fun buildFDroidRepoToPackageIndex(fdroidCacheDir: File?): Map<String, List<String>> =
        RepoDiscoveryEngine.buildFDroidRepoToPackageIndex(fdroidCacheDir)

    internal fun lookupPackageIdInFDroidCache(
        forge: StarredForge,
        fullSlug: String,
        fdroidCacheDir: File?
    ): String? = RepoDiscoveryEngine.lookupPackageIdInFDroidCache(forge, fullSlug, fdroidCacheDir)

    private fun probeLatestReleaseForApk(
        okHttpClient: OkHttpClient,
        forge: StarredForge,
        baseUrl: HttpUrl,
        slugParts: List<String>,
        token: String
    ): ReleaseApkProbe {
        val encodedGitLabProject = slugParts.joinToString("/")
        val candidateUrls = when (forge) {
            StarredForge.GITHUB -> listOf(
                baseUrl.newBuilder()
                    .addPathSegments("repos")
                    .addPathSegment(slugParts[0])
                    .addPathSegment(slugParts[1])
                    .addPathSegments("releases/latest")
                    .build(),
                baseUrl.newBuilder()
                    .addPathSegments("repos")
                    .addPathSegment(slugParts[0])
                    .addPathSegment(slugParts[1])
                    .addPathSegment("releases")
                    .addQueryParameter("per_page", RELEASE_PROBE_LIMIT.toString())
                    .build()
            )
            StarredForge.GITLAB -> listOf(
                baseUrl.newBuilder()
                    .addPathSegments("api/v4/projects")
                    .addPathSegment(encodedGitLabProject)
                    .addPathSegment("releases")
                    .addQueryParameter("per_page", RELEASE_PROBE_LIMIT.toString())
                    .build()
            )
            StarredForge.CODEBERG -> listOf(
                baseUrl.newBuilder()
                    .addPathSegments("api/v1/repos")
                    .addPathSegment(slugParts[0])
                    .addPathSegment(slugParts[1])
                    .addPathSegment("releases")
                    .addQueryParameter("limit", RELEASE_PROBE_LIMIT.toString())
                    .build()
            )
        }

        val acceptHeader = if (forge == StarredForge.GITHUB) "application/vnd.github+json" else "application/json"
        val forgeHost = baseUrl.host.lowercase(Locale.ROOT)
        val allowLoopback = forgeHost == "localhost" || forgeHost == "127.0.0.1"
        var fallbackPreReleaseProbe: ReleaseApkProbe? = null

        for (url in candidateUrls) {
            val req = newForgeApiRequest(forge, url, token, acceptHeader)
            okHttpClient.newCall(req).execute().use { resp ->
                recordForgeHeaders(forge, resp)
                if (resp.code == 404) return@use
                if (!resp.isSuccessful) return fallbackPreReleaseProbe ?: ReleaseApkProbe(false, null, null, null)
                val body = resp.body.byteStream().use { readUtf8Bounded(it, MAX_PROBE_JSON_BYTES) }
                val el = runCatching { JsonParser.parseString(body) }.getOrNull()
                    ?: return fallbackPreReleaseProbe ?: ReleaseApkProbe(false, null, null, null)
                val releaseObjects: List<JsonObject> = when {
                    el.isJsonObject -> listOf(el.asJsonObject)
                    el.isJsonArray -> el.asJsonArray.mapNotNull { entry ->
                        entry?.takeIf { it.isJsonObject }?.asJsonObject
                    }
                    else -> emptyList()
                }
                if (releaseObjects.isEmpty()) return@use

                for (relObj in releaseObjects) {
                    if (relObj.safeBoolean("draft")) continue
                    val probe = extractReleaseApkProbe(
                        relObj = relObj,
                        forge = forge,
                        forgeHost = forgeHost,
                        allowLoopback = allowLoopback
                    )
                    if (!probe.hasApk) continue
                    val isPreRelease = relObj.safeBoolean("prerelease") ||
                        (forge == StarredForge.GITLAB && relObj.safeBoolean("upcoming_release"))
                    if (isPreRelease) {
                        if (fallbackPreReleaseProbe == null) {
                            fallbackPreReleaseProbe = probe
                        }
                        continue
                    }
                    return probe
                }
            }
        }
        return fallbackPreReleaseProbe ?: ReleaseApkProbe(false, null, null, null)
    }

    private fun extractReleaseApkProbe(
        relObj: JsonObject,
        forge: StarredForge,
        forgeHost: String,
        allowLoopback: Boolean
    ): ReleaseApkProbe {
        val tag = relObj.safeString("tag_name").takeIf { it.isNotEmpty() }
        if (forge == StarredForge.GITLAB) {
            val links = relObj.get("assets")?.takeIf { it.isJsonObject }
                ?.asJsonObject?.get("links")?.takeIf { it.isJsonArray }?.asJsonArray
            val linkApks = links?.mapNotNull { linkEl ->
                val lObj = linkEl.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                val u = lObj.safeString("direct_asset_url").ifBlank { lObj.safeString("url") }
                val n = lObj.safeString("name")
                val urlPath = u.substringBefore('?').substringBefore('#')
                val nameHasApk = n.endsWith(".apk", ignoreCase = true)
                val urlHasApk = urlPath.endsWith(".apk", ignoreCase = true)
                val isInstallableApk = when {
                    nameHasApk && !SourceAutoDiscoveryManager.isInstallableApkName(n) -> false
                    urlHasApk && !SourceAutoDiscoveryManager.isInstallableApkName(urlPath) -> false
                    nameHasApk || urlHasApk -> true
                    else -> {
                        val matchedLink = APK_LINK_REGEX.find(u)?.value
                            ?.substringBefore('?')
                            ?.substringBefore('#')
                        matchedLink != null && SourceAutoDiscoveryManager.isInstallableApkName(matchedLink)
                    }
                }
                if (isInstallableApk) {
                    val safeUrl = u.takeIf { isSafeReleaseApkProbeUrl(it, forge, forgeHost, allowLoopback) }
                    val label = n.takeIf { it.endsWith(".apk", ignoreCase = true) }
                        ?: urlPath.substringAfterLast('/').ifBlank { n.ifBlank { u } }
                    label to safeUrl
                } else null
            }.orEmpty()
            val descApks = APK_LINK_REGEX.findAll(relObj.safeString("description"))
                .map { it.value }
                .filter { link ->
                    SourceAutoDiscoveryManager.isInstallableApkName(
                        link.substringBefore('?').substringBefore('#')
                    )
                }
                .map { link ->
                    link to null // Never auto-probe arbitrary domains scraped from Markdown descriptions
                }
                .toList()
            val combined = linkApks + descApks
            val pkg = combined.firstNotNullOfOrNull { (label, _) -> extractPackageIdFromApkFilename(label) }
            val preferredUrl = linkApks.firstOrNull { (label, dlUrl) ->
                dlUrl != null && (label.contains("universal", ignoreCase = true) || label.contains("arm64", ignoreCase = true))
            }?.second ?: linkApks.firstNotNullOfOrNull { (_, dlUrl) -> dlUrl }
            return ReleaseApkProbe(combined.isNotEmpty(), tag, pkg, preferredUrl)
        } else {
            val assets = relObj.get("assets")?.takeIf { it.isJsonArray }?.asJsonArray
            val apkAssets = assets?.mapNotNull { assetEl ->
                val aObj = assetEl.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                val name = aObj.safeString("name")
                if (!SourceAutoDiscoveryManager.isInstallableApkName(name)) return@mapNotNull null
                val dlUrl = aObj.safeString("browser_download_url")
                    .takeIf { it.isNotEmpty() && isSafeReleaseApkProbeUrl(it, forge, forgeHost, allowLoopback) }
                name to dlUrl
            }.orEmpty()
            val pkg = apkAssets.firstNotNullOfOrNull { (name, _) -> extractPackageIdFromApkFilename(name) }
            val preferredUrl = apkAssets.firstOrNull { (name, dlUrl) ->
                dlUrl != null && (name.contains("universal", ignoreCase = true) || name.contains("arm64", ignoreCase = true))
            }?.second ?: apkAssets.firstNotNullOfOrNull { (_, dlUrl) -> dlUrl }
            return ReleaseApkProbe(apkAssets.isNotEmpty(), tag, pkg, preferredUrl)
        }
    }

    internal fun isSafeReleaseApkProbeUrl(
        rawUrl: String,
        forge: StarredForge,
        forgeHost: String,
        allowLoopback: Boolean
    ): Boolean {
        val parsed = rawUrl.trim().toHttpUrlOrNull() ?: return false
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return false
        val host = parsed.host.lowercase(Locale.ROOT)
        if (allowLoopback && parsed.scheme == "http" && (host == "localhost" || host == "127.0.0.1")) {
            return true
        }
        if (parsed.scheme != "https") return false
        if (!RepoHostValidator.isAllowedRepoHost(host, allowLanHosts = false)) return false
        val normalizedForgeHost = forgeHost.trim().lowercase(Locale.ROOT)
        return when (forge) {
            StarredForge.GITHUB ->
                host == "github.com" ||
                    host == "api.github.com" ||
                    host.endsWith(".githubusercontent.com") ||
                    (normalizedForgeHost.isNotEmpty() && (host == normalizedForgeHost || host.endsWith(".$normalizedForgeHost")))
            StarredForge.GITLAB ->
                (normalizedForgeHost.isNotEmpty() && (host == normalizedForgeHost || host.endsWith(".$normalizedForgeHost"))) ||
                    (normalizedForgeHost == "gitlab.com" && (host.endsWith(".gitlab.com") || host.endsWith(".gitlab.io")))
            StarredForge.CODEBERG ->
                host == "codeberg.org" ||
                    (normalizedForgeHost.isNotEmpty() && (host == normalizedForgeHost || host.endsWith(".$normalizedForgeHost")))
        }
    }

    private suspend fun fetchRepoRawFileText(
        okHttpClient: OkHttpClient,
        forge: StarredForge,
        baseUrl: HttpUrl,
        slugParts: List<String>,
        relativePath: String,
        token: String,
        rateLimited: AtomicBoolean
    ): RawFileFetchResult {
        if (rateLimited.get()) return RawFileFetchResult.RateLimited
        val url = when (forge) {
            StarredForge.GITHUB -> baseUrl.newBuilder()
                .addPathSegment("repos")
                .addPathSegment(slugParts[0])
                .addPathSegment(slugParts[1])
                .addPathSegment("contents")
                .addPathSegments(relativePath)
                .build()
            StarredForge.GITLAB -> {
                val encodedSlug = slugParts.joinToString("/")
                val encodedPath = URLEncoder.encode(relativePath, "UTF-8")
                baseUrl.newBuilder()
                    .addPathSegments("api/v4/projects")
                    .addPathSegment(encodedSlug)
                    .addPathSegments("repository/files")
                    .addEncodedPathSegment(encodedPath)
                    .addPathSegment("raw")
                    .build()
            }
            StarredForge.CODEBERG -> baseUrl.newBuilder()
                .addPathSegments("api/v1/repos")
                .addPathSegment(slugParts[0])
                .addPathSegment(slugParts[1])
                .addPathSegment("raw")
                .addPathSegments(relativePath)
                .build()
        }
        val accept = if (forge == StarredForge.GITHUB) "application/vnd.github.raw+json" else "text/plain"
        val req = newForgeApiRequest(forge, url, token, accept)
        val call = okHttpClient.newCall(req)
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation {
                runCatching { call.cancel() }
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) {
                        cont.resume(RawFileFetchResult.NotFound)
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    val outcome = runCatching {
                        response.use { resp ->
                            recordForgeHeaders(forge, resp)
                            if (resp.code == 403 || resp.code == 429 || isRateLimitResponse(forge, resp)) {
                                rateLimited.set(true)
                                SourceHealthTracker.recordError(
                                    forgeSourceName(forge),
                                    "HTTP ${resp.code}"
                                )
                                return@use RawFileFetchResult.RateLimited
                            }
                            if (!resp.isSuccessful) return@use RawFileFetchResult.NotFound
                            val text = resp.body.byteStream().use { readUtf8Bounded(it, MAX_SOURCE_TEXT_BYTES) }
                            RawFileFetchResult.Found(text)
                        }
                    }.getOrDefault(RawFileFetchResult.NotFound)
                    if (cont.isActive) {
                        cont.resume(outcome)
                    }
                }
            })
        }
    }

    /**
     * Builds an exportable, token-redacted JSON diagnostic report for Starred Repo imports.
     */
    fun buildStarredDiagnosticReportJson(
        fetchResults: List<StarredFetchResult>,
        rawErrorLogs: List<String> = emptyList(),
        generatedAtMillis: Long = System.currentTimeMillis()
    ): String {
        val root = JsonObject().apply {
            addProperty("reportType", "starred_repos_import")
            addProperty("generatedAtMillis", generatedAtMillis)
            add(
                "forges",
                JsonArray().apply {
                    fetchResults.forEach { result ->
                        add(
                            JsonObject().apply {
                                addProperty("forge", result.forge.typeKey)
                                addProperty("totalFetched", result.totalFetched)
                                addProperty("candidateCount", result.candidates.size)
                                addProperty("usedToken", result.usedToken)
                                if (result.httpErrorCode != null) {
                                    addProperty("httpErrorCode", result.httpErrorCode)
                                }
                                if (!result.errorMessage.isNullOrBlank()) {
                                    addProperty(
                                        "errorMessage",
                                        ObtainiumManager.redactDiagnosticSecrets(result.errorMessage)
                                    )
                                }
                                val kindCounts = JsonObject().apply {
                                    StarredMatchKind.entries.forEach { kind ->
                                        addProperty(kind.name, result.candidates.count { it.matchKind == kind })
                                    }
                                }
                                add("matchKindCounts", kindCounts)
                                add(
                                    "candidates",
                                    JsonArray().apply {
                                        result.candidates.forEach { cand ->
                                            add(
                                                JsonObject().apply {
                                                    addProperty("fullSlug", cand.item.fullSlug)
                                                    addProperty(
                                                        "htmlUrl",
                                                        ObtainiumManager.redactDiagnosticUrl(cand.item.htmlUrl)
                                                    )
                                                    addProperty("matchKind", cand.matchKind.name)
                                                    if (cand.matchedPackageName != null) {
                                                        addProperty("matchedPackageName", cand.matchedPackageName)
                                                    }
                                                    if (cand.evidenceTier != null) {
                                                        addProperty("evidenceTier", cand.evidenceTier.name)
                                                    }
                                                }
                                            )
                                        }
                                    }
                                )
                            }
                        )
                    }
                }
            )
            add(
                "logs",
                JsonArray().apply {
                    rawErrorLogs.forEach { line ->
                        add(ObtainiumManager.redactDiagnosticSecrets(line))
                    }
                }
            )
        }
        return diagnosticGson.toJson(root)
    }

    private inline fun parseArrayStrict(
        forge: StarredForge,
        rawJson: String,
        mapper: (JsonObject) -> StarredRepoItem?
    ): ParsedStarredPage {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) {
            throw IOException("Empty ${forge.displayName} starred response")
        }
        val el: JsonElement = try {
            JsonParser.parseString(trimmed)
        } catch (e: Exception) {
            throw IOException("Invalid ${forge.displayName} starred JSON response", e)
        }
        if (!el.isJsonArray) {
            throw IOException("Invalid ${forge.displayName} starred response (expected JSON array)")
        }
        val jsonArray = el.asJsonArray
        val items = jsonArray.mapNotNull { entry ->
            if (!entry.isJsonObject) return@mapNotNull null
            mapper(entry.asJsonObject)
        }
        return ParsedStarredPage(items = items, rawCount = jsonArray.size())
    }

    private inline fun parseArray(
        rawJson: String,
        mapper: (JsonObject) -> StarredRepoItem?
    ): List<StarredRepoItem> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return emptyList()
        return runCatching {
            val el: JsonElement = JsonParser.parseString(trimmed)
            if (!el.isJsonArray) return emptyList()
            el.asJsonArray.mapNotNull { entry ->
                if (!entry.isJsonObject) return@mapNotNull null
                mapper(entry.asJsonObject)
            }
        }.getOrDefault(emptyList())
    }

    private fun JsonObject.safeString(member: String): String {
        val el = get(member) ?: return ""
        return if (el.isJsonPrimitive && el.asJsonPrimitive.isString) el.asString.trim() else ""
    }

    private fun JsonObject.safeInt(member: String): Int {
        val el = get(member) ?: return 0
        return if (el.isJsonPrimitive && el.asJsonPrimitive.isNumber) {
            runCatching { el.asInt }.getOrDefault(0)
        } else 0
    }

    private fun JsonObject.safeBoolean(member: String): Boolean {
        val el = get(member) ?: return false
        return if (el.isJsonPrimitive && el.asJsonPrimitive.isBoolean) {
            runCatching { el.asBoolean }.getOrDefault(false)
        } else false
    }

    private fun JsonObject.safeStringList(member: String): List<String> {
        val el = get(member) ?: return emptyList()
        if (!el.isJsonArray) return emptyList()
        return el.asJsonArray.mapNotNull { item ->
            if (item.isJsonPrimitive && item.asJsonPrimitive.isString) {
                item.asString.trim().takeIf { it.isNotEmpty() }
            } else null
        }
    }
}
