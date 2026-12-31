package com.apkup.repository

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.apkup.BuildConfig
import com.apkup.data.repomapping.GitHubAssetDto
import com.apkup.data.repomapping.GitHubReleaseDto
import com.apkup.data.repomapping.ReleaseAssetFilter
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.InstallOrigin
import com.apkup.data.ui.Link
import com.apkup.data.ui.SourceUpdateResult
import com.apkup.data.ui.isMeaningfulVersionUpgrade
import com.apkup.prefs.Prefs
import com.apkup.util.ApkIntegrityVerifier
import com.apkup.util.Rfc3986Decoder
import com.apkup.util.SourceHealthTracker
import com.apkup.util.readUtf8Bounded
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

class GitHubRepository(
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
        private const val GRAPHQL_BATCH_SIZE = 20
        private const val PRE_RELEASE_PAGE_SIZE = 20
        private const val CACHE_TTL_MS = 5L * 60L * 1_000L
        private const val WARM_CACHE_WINDOW_MS = 30_000L
        private const val MAX_SIDECAR_SHA256_BYTES = 4096
        private const val MAX_PERSISTENT_CACHE_ENTRIES = 200
        private const val MAX_CACHED_BODY_CHARS = 2_048
        private const val MAX_ATOM_FALLBACK_PER_SCAN = 20
        private const val MAX_ATOM_TAG_PROBES = 5
        private const val ATOM_FALLBACK_STAGGER_MS = 250L
        private const val MAX_ATOM_OR_HTML_BYTES = 512 * 1024
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val ALLOWED_GITHUB_ASSET_HOSTS = setOf(
            "github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com",
            "codeload.github.com"
        )
    }

    private data class CachedRelease(
        val etag: String?,
        val release: GitHubReleaseDto? = null,
        val timestamp: Long = 0L,
        val releases: List<GitHubReleaseDto>? = null,
        val assetsTruncated: Boolean = false
    ) {
        fun resolvedReleases(): List<GitHubReleaseDto> {
            val nonDraftList = releases?.filter { !it.draft }.orEmpty()
            if (nonDraftList.isNotEmpty()) return nonDraftList
            return listOfNotNull(release?.takeIf { !it.draft })
        }

        fun primaryRelease(): GitHubReleaseDto? =
            release ?: releases?.firstOrNull { !it.draft }
    }

    private val releaseCache = ConcurrentHashMap<String, CachedRelease>()
    private val listFetchLocks = ConcurrentHashMap<String, Mutex>()
    private val preReleasePolicy = PreReleasePolicy(prefs)
    private val cachePersistLock = Any()
    @Volatile
    private var persistentCacheLoaded = false
    @Volatile
    private var cacheDirty = false

    private fun resolveCacheFile(): File? {
        val dir = cacheDirectory ?: context?.cacheDir ?: return null
        return File(dir, "github_etag_cache.json")
    }

    private fun compactReleaseForCache(release: GitHubReleaseDto): GitHubReleaseDto {
        val rawBody = release.safeBody
        val compactBody = if (rawBody.length > MAX_CACHED_BODY_CHARS) {
            rawBody.take(MAX_CACHED_BODY_CHARS)
        } else {
            rawBody
        }
        val compactAssets = release.safeAssets
            .filter { asset ->
                val name = asset.safeName
                name.endsWith(".apk", ignoreCase = true) ||
                    name.endsWith(".apk.sha256", ignoreCase = true) ||
                    name.endsWith(".apk.sha256sum", ignoreCase = true)
            }
            .map { asset -> asset.copy(content_type = null) }
        return release.copy(
            tag_name = release.safeTagName,
            name = release.safeName,
            body = compactBody,
            published_at = (release.published_at as String?).orEmpty(),
            assets = compactAssets
        )
    }

    private suspend fun ensurePersistentCacheLoaded() = withContext(Dispatchers.IO) {
        if (persistentCacheLoaded) return@withContext
        synchronized(cachePersistLock) {
            if (persistentCacheLoaded) return@synchronized
            persistentCacheLoaded = true
            val file = resolveCacheFile() ?: return@synchronized
            if (!file.isFile) return@synchronized
            runCatching {
                val type = object : TypeToken<Map<String, CachedRelease?>>() {}.type
                val loaded: Map<String, CachedRelease?> = file.reader(Charsets.UTF_8).use {
                    gson.fromJson(it, type)
                } ?: emptyMap()
                loaded.forEach { (k, v) ->
                    if (k.isNotBlank() && v != null && (v.release != null || !v.releases.isNullOrEmpty())) {
                        releaseCache.putIfAbsent(k, v)
                    }
                }
            }
        }
    }

    private suspend fun persistCacheIfDirty() = withContext(Dispatchers.IO) {
        if (!cacheDirty) return@withContext
        val file = resolveCacheFile() ?: return@withContext
        synchronized(cachePersistLock) {
            if (!cacheDirty) return@synchronized
            cacheDirty = false
            runCatching {
                file.parentFile?.mkdirs()
                val snapshot = releaseCache.entries
                    .sortedByDescending { it.value.timestamp }
                    .take(MAX_PERSISTENT_CACHE_ENTRIES)
                    .associate { it.key to it.value }
                val tempFile = File(file.parentFile, "${file.name}.tmp")
                tempFile.writer(Charsets.UTF_8).use { gson.toJson(snapshot, it) }
                if (file.exists()) file.delete()
                if (!tempFile.renameTo(file)) {
                    tempFile.copyTo(file, overwrite = true)
                    tempFile.delete()
                }
            }
        }
    }

    private data class AppCheckOutcome(
        val update: AppUpdate? = null,
        val succeeded: Boolean = false,
        val failureReason: String? = null
    )

    fun updates(
        apps: List<AppInstalled>,
        onBatchSuccess: suspend (List<String>) -> Unit = {},
        awaitHarvestReady: (suspend () -> Unit)? = null
    ): Flow<SourceUpdateResult<AppUpdate>> = flow {
        val startedAt = SystemClock.elapsedRealtime()
        ensurePersistentCacheLoaded()
        val token = getSanitizedToken()
        val atomFallbackMutex = Mutex()
        var atomFallbackCount = 0
        var atomFallbackBlocked = false
        var batchAuthFailure: IOException? = null

        suspend fun checkMappedApps(
            mappedEntries: List<Pair<AppInstalled, RepoBinding>>
        ): List<AppCheckOutcome> {
            if (mappedEntries.isEmpty()) return emptyList()

            // P-18 Part 1: When a GitHub token is configured, batch uncached repository checks into
            // compact GraphQL queries instead of issuing 1 REST call per repository.
            val notFoundSlugs = HashSet<String>()
            val latestMissingSlugs = HashSet<String>()
            if (token.isNotBlank() && batchAuthFailure == null) {
                val now = System.currentTimeMillis()
                val reposToPrefetch = LinkedHashMap<String, Pair<String, String>>()
                for ((app, binding) in mappedEntries) {
                    if (preReleasePolicy.shouldAllowPreReleases(app.packageName)) continue
                    if (!binding.assetFilter.isNullOrBlank() || !binding.assetFilterRegex.isNullOrBlank()) continue
                    val slug = parseOwnerAndRepo(binding.repo) ?: continue
                    val key = "${slug.first}/${slug.second}"
                    val cached = releaseCache[key]
                    if (cached == null || now - cached.timestamp >= WARM_CACHE_WINDOW_MS) {
                        reposToPrefetch.putIfAbsent(key, slug)
                    }
                }
                for (chunk in reposToPrefetch.entries.chunked(GRAPHQL_BATCH_SIZE)) {
                    try {
                        val result = fetchBatchViaGraphQl(chunk.map { it.key to it.value }, token)
                        notFoundSlugs.addAll(result.notFoundSlugs)
                        latestMissingSlugs.addAll(result.latestMissingSlugs)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (authOrErr: IOException) {
                        if (authOrErr.message?.startsWith("HTTP 401") == true) {
                            batchAuthFailure = authOrErr
                            break
                        }
                        if (authOrErr.message?.contains("rate limit", ignoreCase = true) == true) {
                            Log.w("GitHubRepository", "Aborting remaining GraphQL chunks due to rate limit: ${authOrErr.message}")
                            break
                        }
                        Log.w("GitHubRepository", "GraphQL batch fallback to REST: ${authOrErr.message}")
                    } catch (t: Throwable) {
                        Log.w("GitHubRepository", "GraphQL batch fallback to REST: ${t.javaClass.simpleName}")
                    }
                }
            }

            val authFailure = batchAuthFailure
            if (authFailure != null) {
                val reason = authFailure.message ?: authFailure.javaClass.simpleName
                val outcomes = List(mappedEntries.size) {
                    AppCheckOutcome(succeeded = false, failureReason = reason)
                }
                mappedEntries.chunked(BATCH_NOTIFY_SIZE).forEach { batch ->
                    onBatchSuccess(batch.map { it.first.packageName })
                }
                return outcomes
            }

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
                            val slugPair = parseOwnerAndRepo(binding.repo)
                            val normalizedKey = slugPair?.let { "${it.first}/${it.second}" }
                            val allowPreReleases = preReleasePolicy.shouldAllowPreReleases(app.packageName)
                            if (normalizedKey != null && normalizedKey in notFoundSlugs) {
                                AppCheckOutcome(succeeded = true)
                            } else {
                                val skipLatestEndpoint = normalizedKey != null &&
                                    !allowPreReleases &&
                                    normalizedKey in latestMissingSlugs
                                try {
                                    val release = fetchLatestRelease(
                                        repo = binding.repo,
                                        includePreReleases = allowPreReleases,
                                        packageName = app.packageName,
                                        assetFilter = binding.assetFilter,
                                        assetFilterRegex = binding.assetFilterRegex,
                                        preferFossFlavor = app.installOrigin == InstallOrigin.FDROID,
                                        installedVersion = app.version,
                                        skipLatestEndpoint = skipLatestEndpoint
                                    )
                                    val built = if (release != null && isReleaseAllowed(
                                            release = release,
                                            includePreReleases = allowPreReleases,
                                            packageName = app.packageName
                                        )
                                    ) {
                                        buildAppUpdate(app, binding, release)
                                    } else {
                                        null
                                    }
                                    AppCheckOutcome(update = built, succeeded = true)
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (e: Exception) {
                                    val isRateLimited = e.message?.contains("rate limit", ignoreCase = true) == true
                                    val fallbackRelease = if (isRateLimited && slugPair != null) {
                                        atomFallbackMutex.withLock {
                                            if (!atomFallbackBlocked && atomFallbackCount < MAX_ATOM_FALLBACK_PER_SCAN) {
                                                if (atomFallbackCount > 0) delay(ATOM_FALLBACK_STAGGER_MS)
                                                atomFallbackCount++
                                                val allowPre = preReleasePolicy.shouldAllowPreReleases(app.packageName)
                                                val atomRes = fetchReleaseViaAtomFallback(
                                                    owner = slugPair.first,
                                                    repoName = slugPair.second,
                                                    includePreReleases = allowPre,
                                                    packageName = app.packageName,
                                                    assetFilter = binding.assetFilter,
                                                    assetFilterRegex = binding.assetFilterRegex,
                                                    preferFossFlavor = app.installOrigin == InstallOrigin.FDROID,
                                                    installedVersion = app.version
                                                )
                                                if (atomRes.rateLimited) atomFallbackBlocked = true
                                                atomRes.release
                                            } else {
                                                null
                                            }
                                        }
                                    } else {
                                        null
                                    }

                                    if (fallbackRelease != null) {
                                        val allowPre = preReleasePolicy.shouldAllowPreReleases(app.packageName)
                                        val built = if (isReleaseAllowed(
                                                release = fallbackRelease,
                                                includePreReleases = allowPre,
                                                packageName = app.packageName
                                            )
                                        ) {
                                            buildAppUpdate(app, binding, fallbackRelease)
                                        } else {
                                            null
                                        }
                                        AppCheckOutcome(update = built, succeeded = true)
                                    } else {
                                        Log.w("GitHubRepository", "GitHub check failed for ${binding.repo}: ${e.javaClass.simpleName}")
                                        AppCheckOutcome(
                                            succeeded = false,
                                            failureReason = e.message ?: e.javaClass.simpleName
                                        )
                                    }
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
                ?.takeIf { it.isGitHub }
            if (binding != null) {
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
                    ?.takeIf { it.isGitHub }
                if (binding != null) {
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
            if (outcome.succeeded) {
                successfulRequests++
                outcome.update?.let { updates.add(it) }
            } else {
                failedRequests++
                if (firstFailureReason == null) {
                    firstFailureReason = outcome.failureReason
                }
            }
        }

        persistCacheIfDirty()
        if (BuildConfig.DEBUG) {
            Log.d(
                "GitHubRepository",
                "Checked GitHub in ${SystemClock.elapsedRealtime() - startedAt} ms: " +
                    "ok=$successfulRequests, failed=$failedRequests, updates=${updates.size}"
            )
        }

        emit(
            SourceUpdateResult(
                updates = updates,
                successfulRequests = successfulRequests,
                failedRequests = failedRequests,
                failureSummary = if (failedRequests > 0) (firstFailureReason ?: "GitHub request failed") else null
            )
        )
    }.catch { error ->
        if (error is CancellationException) throw error
        Log.e("GitHubRepository", "GitHub update check failed (${error.javaClass.simpleName})")
        emit(
            SourceUpdateResult(
                updates = emptyList(),
                successfulRequests = 0,
                failedRequests = 1,
                failureSummary = error.message ?: "network error"
            )
        )
    }

    internal fun isAllowedGitHubAssetUrl(url: String): Boolean {
        if (!url.startsWith("https://", ignoreCase = true)) return false
        val host = runCatching { URI.create(url).host?.lowercase(Locale.ROOT) }.getOrNull() ?: return false
        return host in ALLOWED_GITHUB_ASSET_HOSTS || host.endsWith(".githubusercontent.com")
    }

    private fun resolveGitHubAssetSha256(release: GitHubReleaseDto, apkAsset: GitHubAssetDto): String? {
        ApkIntegrityVerifier.normalizeSha256Hex(apkAsset.digest)?.let { return it }

        val sidecar = release.safeAssets.firstOrNull { asset ->
            asset.safeName.equals("${apkAsset.safeName}.sha256", ignoreCase = true) ||
                asset.safeName.equals("${apkAsset.safeName}.sha256sum", ignoreCase = true)
        } ?: return null

        if (!isAllowedGitHubAssetUrl(sidecar.safeDownloadUrl)) return null
        return runCatching {
            val req = Request.Builder()
                .url(sidecar.safeDownloadUrl)
                .header("User-Agent", "ApkUp/${BuildConfig.VERSION_NAME}")
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val snippet = resp.body.byteStream().use { input ->
                    readUtf8Bounded(input, MAX_SIDECAR_SHA256_BYTES)
                }
                val token = Regex("\\b([0-9a-fA-F]{64})\\b").find(snippet)?.groupValues?.getOrNull(1)
                ApkIntegrityVerifier.normalizeSha256Hex(token)
            }
        }.getOrNull()
    }

    internal data class GraphQlBatchResult(
        val resolvedCount: Int,
        val notFoundSlugs: Set<String> = emptySet(),
        val latestMissingSlugs: Set<String> = emptySet()
    )

    private fun getSanitizedToken(): String {
        val rawToken = prefs.githubToken.get().trim()
        return rawToken.filter { it in '!'..'~' }
    }

    private fun parseOwnerAndRepo(repo: String): Pair<String, String>? {
        val parts = repo.trim().trim('/').split('/').filter { it.isNotBlank() }
        if (parts.size != 2 || !RepoHostValidator.isValidRepoSlugSegments(parts)) {
            return null
        }
        return parts[0] to parts[1].removeSuffix(".git")
    }

    private fun findMatchingApk(
        release: GitHubReleaseDto,
        packageName: String?,
        assetFilter: String?,
        assetFilterRegex: String?,
        preferFossFlavor: Boolean
    ): GitHubAssetDto? {
        val candidateAssets = if (packageName != null) {
            release.safeAssets.filter { isAllowedGitHubAssetUrl(it.safeDownloadUrl) }
        } else {
            release.safeAssets
        }
        if (candidateAssets.isEmpty()) return null
        return ReleaseAssetFilter.findBestApk(
            assets = candidateAssets,
            getFilename = { it.safeName },
            requiredSubstring = assetFilter,
            assetFilterRegex = assetFilterRegex,
            preferFossFlavor = preferFossFlavor
        )
    }

    private fun isLatestOlderThanInstalled(
        release: GitHubReleaseDto,
        installedVersion: String?
    ): Boolean {
        if (installedVersion.isNullOrBlank()) return false
        val latestTag = release.safeTagName.ifBlank { release.safeName }
        if (latestTag.isBlank()) return false
        val latestClean = ReleaseAssetFilter.cleanVersionString(latestTag)
        val installedClean = ReleaseAssetFilter.cleanVersionString(installedVersion)
        if (latestClean.isBlank() || installedClean.isBlank()) return false
        return ReleaseAssetFilter.compareVersions(latestClean, installedClean) < 0
    }

    private fun buildAppUpdate(
        app: AppInstalled,
        binding: RepoBinding,
        release: GitHubReleaseDto
    ): AppUpdate? {
        val candidateTag = release.safeTagName.ifBlank { release.safeName }
        val cleanCandidate = ReleaseAssetFilter.cleanVersionString(candidateTag)
        if (!ReleaseAssetFilter.isNewer(app.version, cleanCandidate)) return null

        val bestApk = findMatchingApk(
            release = release,
            packageName = app.packageName,
            assetFilter = binding.assetFilter,
            assetFilterRegex = binding.assetFilterRegex,
            preferFossFlavor = app.installOrigin == InstallOrigin.FDROID
        ) ?: return null
        val downloadUrl = bestApk.safeDownloadUrl

        val expectedSha256 = resolveGitHubAssetSha256(release, bestApk)
        val update = AppUpdate(
            name = app.name,
            packageName = app.packageName,
            version = cleanCandidate,
            oldVersion = app.version,
            versionCode = maxOf(1L, app.versionCode + 1L),
            oldVersionCode = app.versionCode,
            source = GitHubSource,
            link = Link.Url(
                link = downloadUrl,
                size = bestApk.size,
                expectedSha256 = expectedSha256
            ),
            whatsNew = release.safeBody,
            totalSize = bestApk.size,
            updatedOn = (release.published_at as String?).orEmpty(),
            installOrigin = app.installOrigin,
            installerPackageName = app.installerPackageName
        )
        return update.takeIf { it.isMeaningfulVersionUpgrade() }
    }

    internal suspend fun fetchBatchViaGraphQl(
        repos: List<Pair<String, Pair<String, String>>>,
        token: String
    ): GraphQlBatchResult = withContext(Dispatchers.IO) {
        if (repos.isEmpty()) return@withContext GraphQlBatchResult(0)

        val varDecls = repos.indices.joinToString(", ") { i -> "\$o$i: String!, \$n$i: String!" }
        val selections = repos.indices.joinToString("\n") { i ->
            """
            r$i: repository(owner: ${'$'}o$i, name: ${'$'}n$i) {
              latestRelease {
                tagName
                name
                description
                isDraft
                isPrerelease
                publishedAt
                releaseAssets(first: 50) {
                  pageInfo {
                    hasNextPage
                  }
                  nodes {
                    name
                    downloadUrl
                    size
                    digest
                  }
                }
              }
            }
            """.trimIndent()
        }
        val queryString = "query($varDecls) {\n$selections\n}"
        val variables = JsonObject().apply {
            repos.forEachIndexed { idx, (_, ownerRepo) ->
                addProperty("o$idx", ownerRepo.first)
                addProperty("n$idx", ownerRepo.second)
            }
        }
        val payloadObj = JsonObject().apply {
            addProperty("query", queryString)
            add("variables", variables)
        }

        val graphqlUrl = HttpUrl.Builder()
            .scheme("https")
            .host("api.github.com")
            .addPathSegment("graphql")
            .build()

        val req = Request.Builder()
            .url(graphqlUrl)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "ApkUp/${BuildConfig.VERSION_NAME}")
            .header("Authorization", "Bearer $token")
            .post(gson.toJson(payloadObj).toRequestBody(JSON_MEDIA_TYPE))
            .build()

        okHttpClient.newCall(req).execute().use { response ->
            val cooldownMs = SourceHealthTracker.recordRateLimitHeaders(
                sourceName = GitHubSource.name,
                remainingRaw = response.header("x-ratelimit-remaining"),
                totalRaw = response.header("x-ratelimit-limit"),
                resetEpochSecondsRaw = response.header("x-ratelimit-reset")
            )
            if (response.code == 401) {
                throw IOException("HTTP 401 (Invalid GitHub Personal Access Token)")
            }
            if (response.code == 403 || response.code == 429) {
                val remaining = response.header("x-ratelimit-remaining")
                Log.w("GitHubRepository", "GitHub GraphQL rate limit / HTTP ${response.code} (remaining=$remaining)")
                SourceHealthTracker.recordError(
                    sourceName = GitHubSource.name,
                    message = "HTTP ${response.code} (GitHub API rate limit)",
                    cooldownDurationMillis = cooldownMs
                )
                throw IOException("HTTP ${response.code} (GitHub API rate limit)")
            }
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} on GitHub GraphQL batch")
            }
            val root = response.body.charStream().use { JsonParser.parseReader(it) }
            if (root == null || !root.isJsonObject) {
                throw IOException("Malformed GitHub GraphQL response")
            }
            val rootObj = root.asJsonObject

            val errorTypesByAlias = HashMap<String, String>()
            var hasRateLimitedError = false
            var hasDigestSchemaError = false
            rootObj.get("errors")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { errElem ->
                val errObj = errElem?.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
                val alias = errObj.get("path")?.takeIf { it.isJsonArray }?.asJsonArray
                    ?.firstOrNull()?.takeIf { it.isJsonPrimitive }?.asString
                val type = errObj.get("type")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                val extensions = errObj.get("extensions")?.takeIf { it.isJsonObject }?.asJsonObject
                val extCode = extensions?.get("code")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                val extFieldName = extensions?.get("fieldName")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                val message = errObj.get("message")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()

                if (type.equals("RATE_LIMITED", ignoreCase = true) ||
                    extCode.equals("RATE_LIMITED", ignoreCase = true)
                ) {
                    hasRateLimitedError = true
                }
                if (extFieldName.equals("digest", ignoreCase = true) ||
                    (extCode.equals("undefinedField", ignoreCase = true) && message.contains("digest", ignoreCase = true)) ||
                    (message.contains("digest", ignoreCase = true) &&
                        (message.contains("doesn't exist", ignoreCase = true) ||
                            message.contains("cannot query field", ignoreCase = true) ||
                            message.contains("unknown field", ignoreCase = true)))
                ) {
                    hasDigestSchemaError = true
                }
                if (!alias.isNullOrBlank()) {
                    errorTypesByAlias[alias] = type
                }
            }

            if (hasRateLimitedError) {
                Log.w("GitHubRepository", "GitHub GraphQL returned RATE_LIMITED error")
                SourceHealthTracker.recordError(
                    sourceName = GitHubSource.name,
                    message = "GraphQL RATE_LIMITED (GitHub API rate limit)",
                    cooldownDurationMillis = cooldownMs
                )
                throw IOException("GraphQL RATE_LIMITED (GitHub API rate limit)")
            }
            if (hasDigestSchemaError) {
                throw IOException("GitHub GraphQL schema error for field 'digest'")
            }

            val dataObj = rootObj.get("data")?.takeIf { it.isJsonObject }?.asJsonObject
                ?: throw IOException("GitHub GraphQL response missing 'data' object")

            val now = System.currentTimeMillis()
            val notFoundSlugs = HashSet<String>()
            val latestMissingSlugs = HashSet<String>()
            var resolved = 0
            repos.forEachIndexed { idx, (slugKey, _) ->
                val alias = "r$idx"
                val repoElem = dataObj.get(alias)
                if (repoElem != null && repoElem.isJsonObject) {
                    val repoObj = repoElem.asJsonObject
                    val latestElem = repoObj.get("latestRelease")
                    if (latestElem == null || latestElem.isJsonNull) {
                        latestMissingSlugs.add(slugKey)
                        resolved++
                    } else if (latestElem.isJsonObject) {
                        val parsed = parseGraphQlRelease(latestElem.asJsonObject)
                        val relDto = parsed?.release?.let(::compactReleaseForCache)
                        if (relDto != null && !relDto.draft) {
                            val existing = releaseCache[slugKey]
                            val preservedEtag = if (
                                existing != null &&
                                relDto.safeTagName.isNotBlank() &&
                                existing.primaryRelease()?.safeTagName == relDto.safeTagName
                            ) {
                                existing.etag
                            } else {
                                null
                            }
                            val unchanged = existing != null &&
                                existing.etag == preservedEtag &&
                                existing.release == relDto &&
                                existing.releases == null &&
                                existing.assetsTruncated == parsed.assetsTruncated
                            if (unchanged) {
                                releaseCache[slugKey] = existing.copy(timestamp = now)
                            } else {
                                releaseCache[slugKey] = CachedRelease(
                                    etag = preservedEtag,
                                    release = relDto,
                                    timestamp = now,
                                    assetsTruncated = parsed.assetsTruncated
                                )
                                cacheDirty = true
                            }
                            resolved++
                        } else if (relDto?.draft == true) {
                            latestMissingSlugs.add(slugKey)
                            resolved++
                        }
                    }
                } else if (errorTypesByAlias[alias] == "NOT_FOUND") {
                    notFoundSlugs.add(slugKey)
                    resolved++
                }
            }
            GraphQlBatchResult(
                resolvedCount = resolved,
                notFoundSlugs = notFoundSlugs,
                latestMissingSlugs = latestMissingSlugs
            )
        }
    }

    private data class ParsedGraphQlRelease(
        val release: GitHubReleaseDto,
        val assetsTruncated: Boolean
    )

    private fun parseGraphQlRelease(relObj: JsonObject): ParsedGraphQlRelease? {
        val tagName = relObj.get("tagName")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val name = relObj.get("name")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val body = relObj.get("description")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val draft = relObj.get("isDraft")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false
        val prerelease = relObj.get("isPrerelease")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false
        val publishedAt = relObj.get("publishedAt")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val releaseAssetsObj = relObj.get("releaseAssets")?.takeIf { it.isJsonObject }?.asJsonObject
        val assetsTruncated = releaseAssetsObj
            ?.get("pageInfo")?.takeIf { it.isJsonObject }?.asJsonObject
            ?.get("hasNextPage")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false
        val assetNodes = releaseAssetsObj?.get("nodes")?.takeIf { it.isJsonArray }?.asJsonArray

        val assets = mutableListOf<GitHubAssetDto>()
        assetNodes?.forEach { nodeElem ->
            val node = nodeElem?.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
            val assetName = node.get("name")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
            val downloadUrl = node.get("downloadUrl")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
            val size = runCatching {
                node.get("size")?.takeIf { it.isJsonPrimitive }?.asLong ?: 0L
            }.getOrDefault(0L)
            val digest = node.get("digest")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }
            if (assetName.isNotBlank() && downloadUrl.isNotBlank()) {
                assets.add(
                    GitHubAssetDto(
                        name = assetName,
                        browser_download_url = downloadUrl,
                        size = size,
                        digest = digest
                    )
                )
            }
        }

        return ParsedGraphQlRelease(
            release = GitHubReleaseDto(
                tag_name = tagName,
                name = name,
                body = body,
                draft = draft,
                prerelease = prerelease,
                published_at = publishedAt,
                assets = assets
            ),
            assetsTruncated = assetsTruncated
        )
    }

    private fun isReleaseAllowed(
        release: GitHubReleaseDto,
        includePreReleases: Boolean,
        packageName: String?
    ): Boolean = ForgeReleaseSelector.isCandidateAllowed(
        preReleasePolicy = preReleasePolicy,
        packageName = packageName,
        includePreReleases = includePreReleases,
        isDraft = release.draft,
        isExplicitPreRelease = release.prerelease,
        versionOrTag = release.safeTagName.ifBlank { release.safeName }
    )

    private fun selectReleaseCandidate(
        candidates: List<GitHubReleaseDto>,
        includePreReleases: Boolean,
        packageName: String?,
        assetFilter: String?,
        assetFilterRegex: String?,
        preferFossFlavor: Boolean,
        installedVersion: String? = null
    ): GitHubReleaseDto? {
        val selected = ForgeReleaseSelector.selectBest(
            releases = candidates,
            preReleasePolicy = preReleasePolicy,
            packageName = packageName,
            includePreReleases = includePreReleases,
            installedVersion = installedVersion,
            isDraft = { it.draft },
            isExplicitPreRelease = { it.prerelease },
            versionOrTag = { it.safeTagName.ifBlank { it.safeName } },
            selectAsset = { release ->
                findMatchingApk(
                    release = release,
                    packageName = packageName,
                    assetFilter = assetFilter,
                    assetFilterRegex = assetFilterRegex,
                    preferFossFlavor = preferFossFlavor
                )
            }
        )
        if (selected != null) return selected.release
        if (packageName == null && assetFilter.isNullOrBlank() && assetFilterRegex.isNullOrBlank()) {
            return ForgeReleaseSelector.selectBestAllowedRelease(
                releases = candidates,
                preReleasePolicy = preReleasePolicy,
                packageName = null,
                includePreReleases = includePreReleases,
                isDraft = { it.draft },
                isExplicitPreRelease = { it.prerelease },
                versionOrTag = { it.safeTagName.ifBlank { it.safeName } },
                predicate = { release ->
                    release.safeAssets.any { a -> a.safeName.endsWith(".apk", ignoreCase = true) }
                }
            ) ?: ForgeReleaseSelector.selectBestAllowedRelease(
                releases = candidates,
                preReleasePolicy = preReleasePolicy,
                packageName = null,
                includePreReleases = includePreReleases,
                isDraft = { it.draft },
                isExplicitPreRelease = { it.prerelease },
                versionOrTag = { it.safeTagName.ifBlank { it.safeName } }
            )
        }
        return null
    }

    private suspend fun fetchReleaseList(
        owner: String,
        repoName: String,
        includePreReleases: Boolean,
        packageName: String?,
        assetFilter: String?,
        assetFilterRegex: String?,
        preferFossFlavor: Boolean,
        installedVersion: String? = null
    ): GitHubReleaseDto? {
        val listCacheKey = "$owner/$repoName#pre"
        val lock = listFetchLocks.computeIfAbsent(listCacheKey) { Mutex() }
        return lock.withLock {
            val cached = releaseCache[listCacheKey]
            if (cached != null && System.currentTimeMillis() - cached.timestamp < WARM_CACHE_WINDOW_MS) {
                return@withLock selectReleaseCandidate(
                    candidates = cached.resolvedReleases(),
                    includePreReleases = includePreReleases,
                    packageName = packageName,
                    assetFilter = assetFilter,
                    assetFilterRegex = assetFilterRegex,
                    preferFossFlavor = preferFossFlavor,
                    installedVersion = installedVersion
                )
            }

            val url = HttpUrl.Builder()
                .scheme("https")
                .host("api.github.com")
                .addPathSegment("repos")
                .addPathSegment(owner)
                .addPathSegment(repoName)
                .addPathSegment("releases")
                .addQueryParameter("per_page", PRE_RELEASE_PAGE_SIZE.toString())
                .build()

            val requestBuilder = Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "ApkUp/${BuildConfig.VERSION_NAME}")

            val token = getSanitizedToken()
            if (token.isNotBlank()) {
                requestBuilder.header("Authorization", "Bearer $token")
            }

            if (cached?.etag != null && System.currentTimeMillis() - cached.timestamp <= CACHE_TTL_MS * 12) {
                requestBuilder.header("If-None-Match", cached.etag)
            }

            okHttpClient.newCall(requestBuilder.build()).execute().use { response ->
                val cooldownMs = SourceHealthTracker.recordRateLimitHeaders(
                    sourceName = GitHubSource.name,
                    remainingRaw = response.header("x-ratelimit-remaining"),
                    totalRaw = response.header("x-ratelimit-limit"),
                    resetEpochSecondsRaw = response.header("x-ratelimit-reset")
                )
                if (response.code == 304 && cached != null) {
                    releaseCache[listCacheKey] = cached.copy(timestamp = System.currentTimeMillis())
                    return@use selectReleaseCandidate(
                        candidates = cached.resolvedReleases(),
                        includePreReleases = includePreReleases,
                        packageName = packageName,
                        assetFilter = assetFilter,
                        assetFilterRegex = assetFilterRegex,
                        preferFossFlavor = preferFossFlavor,
                        installedVersion = installedVersion
                    )
                }

                if (response.code == 403 || response.code == 429) {
                    val remaining = response.header("x-ratelimit-remaining")
                    Log.w("GitHubRepository", "GitHub rate limit / HTTP ${response.code} for $listCacheKey (remaining=$remaining)")
                    SourceHealthTracker.recordError(
                        sourceName = GitHubSource.name,
                        message = "HTTP ${response.code} (GitHub API rate limit)",
                        cooldownDurationMillis = cooldownMs
                    )
                    throw IOException("HTTP ${response.code} (GitHub API rate limit)")
                }

                if (response.code == 401) {
                    throw IOException("HTTP 401 (Invalid GitHub Personal Access Token)")
                }

                if (response.code == 404) {
                    return@use null
                }

                if (!response.isSuccessful) {
                    throw IOException("HTTP ${response.code}")
                }

                val etag = response.header("ETag")
                val now = System.currentTimeMillis()
                val root = try {
                    JsonParser.parseReader(response.body.charStream())
                } catch (e: JsonParseException) {
                    throw IOException("Malformed GitHub releases JSON response", e)
                }
                if (root == null || root.isJsonNull || !root.isJsonArray) {
                    throw IOException("Unexpected GitHub releases JSON root")
                }
                val listType = object : TypeToken<List<GitHubReleaseDto?>>() {}.type
                val parsedList = try {
                    gson.fromJson<List<GitHubReleaseDto?>>(root, listType)
                } catch (e: JsonParseException) {
                    throw IOException("Malformed GitHub releases JSON array", e)
                } ?: throw IOException("Null GitHub releases JSON list")
                val nonDraftList: List<GitHubReleaseDto> = parsedList.filterNotNull().filter { !it.draft }
                val compactNonDraftList = nonDraftList.map(::compactReleaseForCache)
                val releasesWithApk = compactNonDraftList.filter { rel ->
                    rel.safeAssets.any { it.safeName.endsWith(".apk", ignoreCase = true) }
                }
                val cachedReleases = releasesWithApk.ifEmpty {
                    listOfNotNull(compactNonDraftList.firstOrNull())
                }
                if (cachedReleases.isNotEmpty()) {
                    releaseCache[listCacheKey] = CachedRelease(
                        etag = etag,
                        release = null,
                        timestamp = now,
                        releases = cachedReleases
                    )
                    cacheDirty = true
                }
                selectReleaseCandidate(
                    candidates = compactNonDraftList,
                    includePreReleases = includePreReleases,
                    packageName = packageName,
                    assetFilter = assetFilter,
                    assetFilterRegex = assetFilterRegex,
                    preferFossFlavor = preferFossFlavor,
                    installedVersion = installedVersion
                )
            }
        }
    }

    internal suspend fun fetchLatestRelease(
        repo: String,
        includePreReleases: Boolean = false,
        packageName: String? = null,
        assetFilter: String? = null,
        assetFilterRegex: String? = null,
        preferFossFlavor: Boolean = false,
        installedVersion: String? = null,
        skipLatestEndpoint: Boolean = false
    ): GitHubReleaseDto? = withContext(Dispatchers.IO) {
        val (owner, repoName) = parseOwnerAndRepo(repo) ?: return@withContext null
        if (includePreReleases) {
            return@withContext fetchReleaseList(
                owner = owner,
                repoName = repoName,
                includePreReleases = true,
                packageName = packageName,
                assetFilter = assetFilter,
                assetFilterRegex = assetFilterRegex,
                preferFossFlavor = preferFossFlavor,
                installedVersion = installedVersion
            )
        }

        val normalizedKey = "$owner/$repoName"
        val hasAssetFilter = !assetFilter.isNullOrBlank() || !assetFilterRegex.isNullOrBlank()
        if (hasAssetFilter || skipLatestEndpoint) {
            return@withContext fetchReleaseList(
                owner = owner,
                repoName = repoName,
                includePreReleases = false,
                packageName = packageName,
                assetFilter = assetFilter,
                assetFilterRegex = assetFilterRegex,
                preferFossFlavor = preferFossFlavor,
                installedVersion = installedVersion
            )
        }

        val cached = releaseCache[normalizedKey]
        if (cached != null && System.currentTimeMillis() - cached.timestamp < WARM_CACHE_WINDOW_MS) {
            val primary = cached.primaryRelease()
            if (primary != null &&
                isReleaseAllowed(primary, includePreReleases = false, packageName = packageName) &&
                !cached.assetsTruncated &&
                !isLatestOlderThanInstalled(primary, installedVersion) &&
                findMatchingApk(
                    release = primary,
                    packageName = packageName,
                    assetFilter = assetFilter,
                    assetFilterRegex = assetFilterRegex,
                    preferFossFlavor = preferFossFlavor
                ) != null
            ) {
                return@withContext primary
            }
            val listCandidate = fetchReleaseList(
                owner = owner,
                repoName = repoName,
                includePreReleases = false,
                packageName = packageName,
                assetFilter = assetFilter,
                assetFilterRegex = assetFilterRegex,
                preferFossFlavor = preferFossFlavor,
                installedVersion = installedVersion
            )
            return@withContext listCandidate ?: primary?.takeIf {
                packageName == null &&
                    isReleaseAllowed(it, includePreReleases = false, packageName = null)
            }
        }

        val url = HttpUrl.Builder()
            .scheme("https")
            .host("api.github.com")
            .addPathSegment("repos")
            .addPathSegment(owner)
            .addPathSegment(repoName)
            .addPathSegment("releases")
            .addPathSegment("latest")
            .build()

        val requestBuilder = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "ApkUp/${BuildConfig.VERSION_NAME}")

        val token = getSanitizedToken()
        if (token.isNotBlank()) {
            requestBuilder.header("Authorization", "Bearer $token")
        }

        if (cached?.etag != null && System.currentTimeMillis() - cached.timestamp <= CACHE_TTL_MS * 12) {
            requestBuilder.header("If-None-Match", cached.etag)
        }

        val singleReleaseResult = okHttpClient.newCall(requestBuilder.build()).execute().use { response ->
            val cooldownMs = SourceHealthTracker.recordRateLimitHeaders(
                sourceName = GitHubSource.name,
                remainingRaw = response.header("x-ratelimit-remaining"),
                totalRaw = response.header("x-ratelimit-limit"),
                resetEpochSecondsRaw = response.header("x-ratelimit-reset")
            )
            if (response.code == 304 && cached != null) {
                releaseCache[normalizedKey] = cached.copy(timestamp = System.currentTimeMillis())
                return@use cached.primaryRelease() to cached.assetsTruncated
            }

            if (response.code == 403 || response.code == 429) {
                val remaining = response.header("x-ratelimit-remaining")
                Log.w("GitHubRepository", "GitHub rate limit / HTTP ${response.code} for $normalizedKey (remaining=$remaining)")
                SourceHealthTracker.recordError(
                    sourceName = GitHubSource.name,
                    message = "HTTP ${response.code} (GitHub API rate limit)",
                    cooldownDurationMillis = cooldownMs
                )
                throw IOException("HTTP ${response.code} (GitHub API rate limit)")
            }

            if (response.code == 401) {
                throw IOException("HTTP 401 (Invalid GitHub Personal Access Token)")
            }

            if (response.code == 404) {
                return@use null to false
            }

            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code}")
            }

            val etag = response.header("ETag")
            val now = System.currentTimeMillis()
            val root = try {
                JsonParser.parseReader(response.body.charStream())
            } catch (e: JsonParseException) {
                throw IOException("Malformed GitHub latest release JSON response", e)
            }
            if (root == null || root.isJsonNull || !root.isJsonObject) {
                throw IOException("Unexpected GitHub latest release JSON root")
            }
            val parsedRelease = try {
                gson.fromJson(root, GitHubReleaseDto::class.java)
            } catch (e: JsonParseException) {
                throw IOException("Malformed GitHub latest release JSON object", e)
            } ?: throw IOException("Null GitHub latest release JSON object")
            val release = compactReleaseForCache(parsedRelease)
            releaseCache[normalizedKey] = CachedRelease(
                etag = etag,
                release = release,
                timestamp = now,
                assetsTruncated = false
            )
            cacheDirty = true
            release to false
        }

        val (release, assetsTruncated) = singleReleaseResult
        if (release != null &&
            isReleaseAllowed(release, includePreReleases = false, packageName = packageName) &&
            !assetsTruncated &&
            !isLatestOlderThanInstalled(release, installedVersion) &&
            findMatchingApk(
                release = release,
                packageName = packageName,
                assetFilter = assetFilter,
                assetFilterRegex = assetFilterRegex,
                preferFossFlavor = preferFossFlavor
            ) != null
        ) {
            return@withContext release
        }

        val listCandidate = fetchReleaseList(
            owner = owner,
            repoName = repoName,
            includePreReleases = false,
            packageName = packageName,
            assetFilter = assetFilter,
            assetFilterRegex = assetFilterRegex,
            preferFossFlavor = preferFossFlavor,
            installedVersion = installedVersion
        )
        listCandidate ?: release?.takeIf {
            packageName == null && isReleaseAllowed(it, includePreReleases = false, packageName = null)
        }
    }

    private data class AtomFallbackResult(
        val release: GitHubReleaseDto? = null,
        val rateLimited: Boolean = false
    )

    private fun extractRawTagFromAtomId(idText: String?): String {
        val trimmed = idText?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        val fromReleaseTag = trimmed.substringAfter("/releases/tag/", "")
            .substringBefore('#')
            .substringBefore('?')
        if (fromReleaseTag.isNotBlank()) return fromReleaseTag
        val afterRepository = trimmed.substringAfter("Repository/", "")
        if (afterRepository.isNotEmpty()) {
            val afterRepoId = afterRepository.substringAfter('/', "")
            if (afterRepoId.isNotBlank()) return afterRepoId
        }
        return trimmed.substringAfterLast('/')
    }

    internal fun decodeRfc3986Tag(raw: String): String? = Rfc3986Decoder.decodeTag(raw)

    private suspend fun fetchReleaseViaAtomFallback(
        owner: String,
        repoName: String,
        includePreReleases: Boolean,
        packageName: String? = null,
        assetFilter: String? = null,
        assetFilterRegex: String? = null,
        preferFossFlavor: Boolean = false,
        installedVersion: String? = null
    ): AtomFallbackResult = withContext(Dispatchers.IO) {
        return@withContext runCatching {
            val atomHttpUrl = HttpUrl.Builder()
                .scheme("https")
                .host("github.com")
                .addPathSegment(owner)
                .addPathSegment(repoName)
                .addPathSegment("releases.atom")
                .build()
            val atomUrl = atomHttpUrl.toString()
            val atomReq = Request.Builder()
                .url(atomHttpUrl)
                .header("User-Agent", "ApkUp/${BuildConfig.VERSION_NAME}")
                .build()
            val atomXml = okHttpClient.newCall(atomReq).execute().use { resp ->
                if (resp.code == 403 || resp.code == 429) {
                    return@runCatching AtomFallbackResult(rateLimited = true)
                }
                if (!resp.isSuccessful) return@runCatching AtomFallbackResult()
                resp.body.byteStream().use { readUtf8Bounded(it, MAX_ATOM_OR_HTML_BYTES) }
            }

            val feed = Jsoup.parse(atomXml, atomUrl, Parser.xmlParser())
            val entries = feed.select("entry")
            if (entries.isEmpty()) return@runCatching AtomFallbackResult()

            val seenTags = HashSet<String>()
            val matchedCandidates = mutableListOf<GitHubReleaseDto>()
            var bestMatchedVersion: String? = null
            var probedTags = 0
            for (entry in entries) {
                val linkHref = entry.selectFirst("link[href]")?.attr("href").orEmpty()
                val rawTag = linkHref.substringAfter("/releases/tag/", "")
                    .substringBefore('#')
                    .substringBefore('?')
                    .ifBlank {
                        extractRawTagFromAtomId(entry.selectFirst("id")?.text())
                    }.trim()
                if (rawTag.isBlank()) continue
                val decodedTag = decodeRfc3986Tag(rawTag) ?: continue
                if (!seenTags.add(decodedTag)) continue
                val clean = ReleaseAssetFilter.cleanVersionString(decodedTag)
                val isPre = ReleaseAssetFilter.isPreReleaseVersion(decodedTag) ||
                    ReleaseAssetFilter.isPreReleaseVersion(clean)
                if (!ForgeReleaseSelector.isCandidateAllowed(
                        preReleasePolicy = preReleasePolicy,
                        packageName = packageName,
                        includePreReleases = includePreReleases,
                        isDraft = false,
                        isExplicitPreRelease = isPre,
                        versionOrTag = decodedTag
                    )
                ) {
                    continue
                }
                if (installedVersion != null && !ReleaseAssetFilter.isNewer(installedVersion, clean)) {
                    continue
                }
                if (bestMatchedVersion != null && ReleaseAssetFilter.compareVersions(clean, bestMatchedVersion) <= 0) {
                    continue
                }
                val tagSegments = decodedTag.split('/').filter { it.isNotEmpty() }
                if (tagSegments.isEmpty()) continue
                if (probedTags >= MAX_ATOM_TAG_PROBES) break
                probedTags++

                val title = entry.selectFirst("title")?.text()?.trim().orEmpty().ifBlank { decodedTag }
                val updated = entry.selectFirst("updated")?.text()?.trim().orEmpty()

                val expandedHttpUrl = HttpUrl.Builder()
                    .scheme("https")
                    .host("github.com")
                    .addPathSegment(owner)
                    .addPathSegment(repoName)
                    .addPathSegment("releases")
                    .addPathSegment("expanded_assets")
                    .apply {
                        tagSegments.forEach { addPathSegment(it) }
                    }
                    .build()
                val assetsReq = Request.Builder()
                    .url(expandedHttpUrl)
                    .header("User-Agent", "ApkUp/${BuildConfig.VERSION_NAME}")
                    .build()
                val html = okHttpClient.newCall(assetsReq).execute().use { resp ->
                    if (resp.code == 403 || resp.code == 429) {
                        val bestSoFar = selectReleaseCandidate(
                            candidates = matchedCandidates,
                            includePreReleases = includePreReleases,
                            packageName = packageName,
                            assetFilter = assetFilter,
                            assetFilterRegex = assetFilterRegex,
                            preferFossFlavor = preferFossFlavor,
                            installedVersion = installedVersion
                        )
                        return@runCatching AtomFallbackResult(release = bestSoFar, rateLimited = true)
                    }
                    if (!resp.isSuccessful) return@use null
                    resp.body.byteStream().use { readUtf8Bounded(it, MAX_ATOM_OR_HTML_BYTES) }
                } ?: continue

                val htmlDoc = Jsoup.parse(html, "https://github.com")
                val assets = htmlDoc.select("a[href]").mapNotNull { el ->
                    val absUrl = el.absUrl("href").trim()
                    if (!isAllowedGitHubAssetUrl(absUrl)) return@mapNotNull null
                    val rawFileName = absUrl.substringBefore('#').substringBefore('?').substringAfterLast('/')
                    val fileName = Rfc3986Decoder.decodeFileName(rawFileName) ?: return@mapNotNull null
                    GitHubAssetDto(
                        name = fileName,
                        size = 0L,
                        browser_download_url = absUrl
                    )
                }
                if (assets.isEmpty()) continue

                val candidate = GitHubReleaseDto(
                    tag_name = decodedTag,
                    name = title,
                    published_at = updated,
                    prerelease = isPre,
                    assets = assets
                )
                if (findMatchingApk(
                        release = candidate,
                        packageName = packageName,
                        assetFilter = assetFilter,
                        assetFilterRegex = assetFilterRegex,
                        preferFossFlavor = preferFossFlavor
                    ) != null
                ) {
                    matchedCandidates.add(candidate)
                    if (bestMatchedVersion == null ||
                        ReleaseAssetFilter.compareVersions(clean, bestMatchedVersion) > 0
                    ) {
                        bestMatchedVersion = clean
                    }
                }
            }
            val selected = selectReleaseCandidate(
                candidates = matchedCandidates,
                includePreReleases = includePreReleases,
                packageName = packageName,
                assetFilter = assetFilter,
                assetFilterRegex = assetFilterRegex,
                preferFossFlavor = preferFossFlavor,
                installedVersion = installedVersion
            )
            AtomFallbackResult(release = selected)
        }.getOrElse { ce ->
            if (ce is CancellationException) throw ce
            AtomFallbackResult()
        }
    }
}
