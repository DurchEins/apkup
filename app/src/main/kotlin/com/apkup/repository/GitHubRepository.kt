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
import com.apkup.util.SourceHealthTracker
import com.apkup.util.readUtf8Bounded
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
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
        private const val GRAPHQL_BATCH_SIZE = 20
        private const val CACHE_TTL_MS = 5L * 60L * 1_000L
        private const val WARM_CACHE_WINDOW_MS = 30_000L
        private const val MAX_SIDECAR_SHA256_BYTES = 4096
        private const val MAX_PERSISTENT_CACHE_ENTRIES = 200
        private const val MAX_ATOM_FALLBACK_PER_SCAN = 20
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
        val release: GitHubReleaseDto,
        val timestamp: Long
    )

    private val releaseCache = ConcurrentHashMap<String, CachedRelease>()
    private val cachePersistLock = Any()
    @Volatile
    private var persistentCacheLoaded = false
    @Volatile
    private var cacheDirty = false

    private fun resolveCacheFile(): File? {
        val dir = cacheDirectory ?: context?.cacheDir ?: return null
        return File(dir, "github_etag_cache.json")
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
                    val release = v?.release
                    if (k.isNotBlank() && v != null && release != null) {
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

    fun updates(
        apps: List<AppInstalled>,
        onBatchSuccess: suspend (List<String>) -> Unit = {}
    ): Flow<SourceUpdateResult<AppUpdate>> = flow {
        val startedAt = SystemClock.elapsedRealtime()
        ensurePersistentCacheLoaded()
        val updates = mutableListOf<AppUpdate>()
        var successfulRequests = 0
        var failedRequests = 0
        var firstFailureReason: String? = null
        var atomFallbackCount = 0
        var atomFallbackBlocked = false

        val appBindings = apps.map { app ->
            app to repoMappingManager.getCompatibleBinding(app.packageName, app.signatureSha256)
                ?.takeIf { it.isGitHub }
        }

        // P-18 Part 1: When a GitHub token is configured, batch uncached repository checks into
        // compact GraphQL queries instead of issuing 1 REST call per repository.
        val noReleaseSlugs = HashSet<String>()
        val token = getSanitizedToken()
        var batchAuthFailure: IOException? = null
        if (token.isNotBlank()) {
            val now = System.currentTimeMillis()
            val reposToPrefetch = LinkedHashMap<String, Pair<String, String>>()
            for ((app, binding) in appBindings) {
                if (prefs.shouldAllowPreReleases(app.packageName)) continue
                val slug = binding?.repo?.let(::parseOwnerAndRepo) ?: continue
                val key = "${slug.first}/${slug.second}"
                val cached = releaseCache[key]
                if (cached == null || now - cached.timestamp >= WARM_CACHE_WINDOW_MS) {
                    reposToPrefetch.putIfAbsent(key, slug)
                }
            }
            for (chunk in reposToPrefetch.entries.chunked(GRAPHQL_BATCH_SIZE)) {
                try {
                    val result = fetchBatchViaGraphQl(chunk.map { it.key to it.value }, token)
                    noReleaseSlugs.addAll(result.noReleaseSlugs)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (authOrErr: IOException) {
                    if (authOrErr.message?.startsWith("HTTP 401") == true) {
                        batchAuthFailure = authOrErr
                        break
                    }
                    Log.w("GitHubRepository", "GraphQL batch fallback to REST: ${authOrErr.message}")
                } catch (t: Throwable) {
                    Log.w("GitHubRepository", "GraphQL batch fallback to REST: ${t.javaClass.simpleName}")
                }
            }
        }

        appBindings.chunked(BATCH_NOTIFY_SIZE).forEach { batch ->
            for ((app, binding) in batch) {
                if (binding != null) {
                    val slugPair = parseOwnerAndRepo(binding.repo)
                    val normalizedKey = slugPair?.let { "${it.first}/${it.second}" }
                    if (batchAuthFailure != null) {
                        failedRequests++
                        if (firstFailureReason == null) {
                            firstFailureReason = batchAuthFailure.message ?: batchAuthFailure.javaClass.simpleName
                        }
                        continue
                    }
                    if (normalizedKey != null && normalizedKey in noReleaseSlugs) {
                        successfulRequests++
                        continue
                    }
                    try {
                        val allowPreReleases = prefs.shouldAllowPreReleases(app.packageName)
                        val release = fetchLatestRelease(binding.repo, includePreReleases = allowPreReleases)
                        successfulRequests++
                        if (release != null && !release.draft && (allowPreReleases || !release.prerelease)) {
                            buildAppUpdate(app, binding, release)?.let { update ->
                                updates.add(update)
                            }
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        val isRateLimited = e.message?.contains("rate limit", ignoreCase = true) == true
                        val fallbackRelease = if (isRateLimited && !atomFallbackBlocked &&
                            atomFallbackCount < MAX_ATOM_FALLBACK_PER_SCAN && slugPair != null
                        ) {
                            if (atomFallbackCount > 0) delay(ATOM_FALLBACK_STAGGER_MS)
                            atomFallbackCount++
                            val allowPre = prefs.shouldAllowPreReleases(app.packageName)
                            val atomRes = fetchReleaseViaAtomFallback(slugPair.first, slugPair.second, allowPre)
                            if (atomRes.rateLimited) atomFallbackBlocked = true
                            atomRes.release
                        } else null

                        if (fallbackRelease != null) {
                            successfulRequests++
                            val allowPre = prefs.shouldAllowPreReleases(app.packageName)
                            if (!fallbackRelease.draft && (allowPre || !fallbackRelease.prerelease)) {
                                buildAppUpdate(app, binding, fallbackRelease)?.let { update ->
                                    updates.add(update)
                                }
                            }
                        } else {
                            failedRequests++
                            if (firstFailureReason == null) {
                                firstFailureReason = e.message ?: e.javaClass.simpleName
                            }
                            Log.w("GitHubRepository", "GitHub check failed for ${binding.repo}: ${e.javaClass.simpleName}")
                        }
                    }
                }
            }
            onBatchSuccess(batch.map { it.first.packageName })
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
                successfulRequests = if (successfulRequests == 0 && failedRequests == 0) 1 else successfulRequests,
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
        val noReleaseSlugs: Set<String>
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

    private fun buildAppUpdate(
        app: AppInstalled,
        binding: RepoBinding,
        release: GitHubReleaseDto
    ): AppUpdate? {
        val candidateTag = release.safeTagName.ifBlank { release.safeName }
        val cleanCandidate = ReleaseAssetFilter.cleanVersionString(candidateTag)
        if (!ReleaseAssetFilter.isNewer(app.version, cleanCandidate)) return null

        val bestApk = ReleaseAssetFilter.findBestApk(
            assets = release.safeAssets,
            getFilename = { it.safeName },
            requiredSubstring = binding.assetFilter,
            assetFilterRegex = binding.assetFilterRegex,
            preferFossFlavor = app.installOrigin == InstallOrigin.FDROID
        )
        val downloadUrl = bestApk?.safeDownloadUrl.orEmpty()
        if (bestApk == null || !isAllowedGitHubAssetUrl(downloadUrl)) return null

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
        if (repos.isEmpty()) return@withContext GraphQlBatchResult(0, emptySet())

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
                  nodes {
                    name
                    downloadUrl
                    size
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
            SourceHealthTracker.recordRateLimitHeaders(
                sourceName = GitHubSource.name,
                remainingRaw = response.header("x-ratelimit-remaining"),
                totalRaw = response.header("x-ratelimit-limit"),
                resetEpochSecondsRaw = response.header("x-ratelimit-reset")
            )
            if (response.code == 401) {
                throw IOException("HTTP 401 (Invalid GitHub Personal Access Token)")
            }
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} on GitHub GraphQL batch")
            }
            val root = response.body.charStream().use { JsonParser.parseReader(it) }
            if (root == null || !root.isJsonObject) {
                throw IOException("Malformed GitHub GraphQL response")
            }
            val rootObj = root.asJsonObject
            val dataObj = rootObj.get("data")?.takeIf { it.isJsonObject }?.asJsonObject
                ?: throw IOException("GitHub GraphQL response missing 'data' object")

            val errorTypesByAlias = HashMap<String, String>()
            rootObj.get("errors")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { errElem ->
                val errObj = errElem?.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
                val alias = errObj.get("path")?.takeIf { it.isJsonArray }?.asJsonArray
                    ?.firstOrNull()?.takeIf { it.isJsonPrimitive }?.asString
                val type = errObj.get("type")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                if (!alias.isNullOrBlank()) {
                    errorTypesByAlias[alias] = type
                }
            }

            val now = System.currentTimeMillis()
            val noReleaseSlugs = HashSet<String>()
            var resolved = 0
            repos.forEachIndexed { idx, (slugKey, _) ->
                val alias = "r$idx"
                val repoElem = dataObj.get(alias)
                if (repoElem != null && repoElem.isJsonObject) {
                    val repoObj = repoElem.asJsonObject
                    val latestElem = repoObj.get("latestRelease")
                    if (latestElem == null || latestElem.isJsonNull) {
                        noReleaseSlugs.add(slugKey)
                        resolved++
                    } else if (latestElem.isJsonObject) {
                        val relDto = parseGraphQlRelease(latestElem.asJsonObject)
                        if (relDto != null && !relDto.draft) {
                            releaseCache[slugKey] = CachedRelease(etag = null, release = relDto, timestamp = now)
                            resolved++
                        } else if (relDto?.draft == true) {
                            noReleaseSlugs.add(slugKey)
                            resolved++
                        }
                    }
                } else if (errorTypesByAlias[alias] == "NOT_FOUND") {
                    noReleaseSlugs.add(slugKey)
                    resolved++
                }
            }
            GraphQlBatchResult(resolvedCount = resolved, noReleaseSlugs = noReleaseSlugs)
        }
    }

    private fun parseGraphQlRelease(relObj: JsonObject): GitHubReleaseDto? {
        val tagName = relObj.get("tagName")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val name = relObj.get("name")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val body = relObj.get("description")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val draft = relObj.get("isDraft")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false
        val prerelease = relObj.get("isPrerelease")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false
        val publishedAt = relObj.get("publishedAt")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val assetNodes = relObj.get("releaseAssets")
            ?.takeIf { it.isJsonObject }?.asJsonObject
            ?.get("nodes")?.takeIf { it.isJsonArray }?.asJsonArray

        val assets = mutableListOf<GitHubAssetDto>()
        assetNodes?.forEach { nodeElem ->
            val node = nodeElem?.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
            val assetName = node.get("name")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
            val downloadUrl = node.get("downloadUrl")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
            val size = runCatching {
                node.get("size")?.takeIf { it.isJsonPrimitive }?.asLong ?: 0L
            }.getOrDefault(0L)
            if (assetName.isNotBlank() && downloadUrl.isNotBlank()) {
                assets.add(
                    GitHubAssetDto(
                        name = assetName,
                        browser_download_url = downloadUrl,
                        size = size
                    )
                )
            }
        }

        return GitHubReleaseDto(
            tag_name = tagName,
            name = name,
            body = body,
            draft = draft,
            prerelease = prerelease,
            published_at = publishedAt,
            assets = assets
        )
    }

    internal suspend fun fetchLatestRelease(
        repo: String,
        includePreReleases: Boolean = false
    ): GitHubReleaseDto? = withContext(Dispatchers.IO) {
        val (owner, repoName) = parseOwnerAndRepo(repo) ?: return@withContext null
        val normalizedKey = if (includePreReleases) "$owner/$repoName#pre" else "$owner/$repoName"

        val cached = releaseCache[normalizedKey]
        if (cached != null && System.currentTimeMillis() - cached.timestamp < WARM_CACHE_WINDOW_MS) {
            return@withContext cached.release
        }

        val urlBuilder = HttpUrl.Builder()
            .scheme("https")
            .host("api.github.com")
            .addPathSegment("repos")
            .addPathSegment(owner)
            .addPathSegment(repoName)
            .addPathSegment("releases")
        val url = if (includePreReleases) {
            urlBuilder.addQueryParameter("per_page", "5").build()
        } else {
            urlBuilder.addPathSegment("latest").build()
        }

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
                releaseCache[normalizedKey] = cached.copy(timestamp = System.currentTimeMillis())
                cacheDirty = true
                return@withContext cached.release
            }

            if (response.code == 403 || response.code == 429) {
                val remaining = response.header("x-ratelimit-remaining")
                Log.w("GitHubRepository", "GitHub rate limit / HTTP ${response.code} for $normalizedKey (remaining=$remaining)")
                SourceHealthTracker.recordError(
                    sourceName = GitHubSource.name,
                    message = "HTTP ${response.code} (GitHub API rate limit)",
                    cooldownDurationMillis = cooldownMs
                )
                if (cached != null) return@withContext cached.release
                throw IOException("HTTP ${response.code} (GitHub API rate limit)")
            }

            if (response.code == 401) {
                throw IOException("HTTP 401 (Invalid GitHub Personal Access Token)")
            }

            if (response.code == 404) {
                return@withContext null
            }

            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code}")
            }

            val etag = response.header("ETag")
            val release = if (includePreReleases) {
                val listType = object : TypeToken<List<GitHubReleaseDto>>() {}.type
                val list: List<GitHubReleaseDto> = runCatching {
                    gson.fromJson<List<GitHubReleaseDto>>(response.body.charStream(), listType)
                }.getOrNull().orEmpty()
                list.firstOrNull { !it.draft && it.safeAssets.any { a -> a.safeName.endsWith(".apk", ignoreCase = true) } }
                    ?: list.firstOrNull { !it.draft }
            } else {
                gson.fromJson(response.body.charStream(), GitHubReleaseDto::class.java)
            }
            if (release != null) {
                releaseCache[normalizedKey] = CachedRelease(etag, release, System.currentTimeMillis())
                cacheDirty = true
            }
            release
        }
    }

    private data class AtomFallbackResult(
        val release: GitHubReleaseDto? = null,
        val rateLimited: Boolean = false
    )

    private suspend fun fetchReleaseViaAtomFallback(
        owner: String,
        repoName: String,
        includePreReleases: Boolean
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

            var selectedTag: String? = null
            var selectedTitle = ""
            var selectedUpdated = ""
            var selectedIsPre = false
            for (entry in entries) {
                val linkHref = entry.selectFirst("link[href]")?.attr("href").orEmpty()
                val rawTag = linkHref.substringAfter("/releases/tag/", "").substringBefore('?').ifBlank {
                    entry.selectFirst("id")?.text()?.substringAfterLast('/').orEmpty()
                }.trim()
                if (rawTag.isBlank()) continue
                val clean = ReleaseAssetFilter.cleanVersionString(rawTag)
                val isPre = ReleaseAssetFilter.isPreReleaseVersion(rawTag) ||
                    ReleaseAssetFilter.isPreReleaseVersion(clean)
                if (isPre && !includePreReleases) continue
                selectedTag = rawTag
                selectedTitle = entry.selectFirst("title")?.text()?.trim().orEmpty().ifBlank { rawTag }
                selectedUpdated = entry.selectFirst("updated")?.text()?.trim().orEmpty()
                selectedIsPre = isPre
                break
            }
            val tag = selectedTag ?: return@runCatching AtomFallbackResult()

            val expandedHttpUrl = HttpUrl.Builder()
                .scheme("https")
                .host("github.com")
                .addPathSegment(owner)
                .addPathSegment(repoName)
                .addPathSegment("releases")
                .addPathSegment("expanded_assets")
                .addPathSegment(tag)
                .build()
            val assetsReq = Request.Builder()
                .url(expandedHttpUrl)
                .header("User-Agent", "ApkUp/${BuildConfig.VERSION_NAME}")
                .build()
            val html = okHttpClient.newCall(assetsReq).execute().use { resp ->
                if (resp.code == 403 || resp.code == 429) {
                    return@runCatching AtomFallbackResult(rateLimited = true)
                }
                if (!resp.isSuccessful) return@runCatching AtomFallbackResult()
                resp.body.byteStream().use { readUtf8Bounded(it, MAX_ATOM_OR_HTML_BYTES) }
            }

            val htmlDoc = Jsoup.parse(html, "https://github.com")
            val assets = htmlDoc.select("a[href]").mapNotNull { el ->
                val absUrl = el.absUrl("href").trim()
                if (!isAllowedGitHubAssetUrl(absUrl)) return@mapNotNull null
                val fileName = absUrl.substringAfterLast('/').substringBefore('?')
                if (fileName.isBlank()) return@mapNotNull null
                GitHubAssetDto(
                    name = fileName,
                    size = 0L,
                    browser_download_url = absUrl
                )
            }
            if (assets.isEmpty()) return@runCatching AtomFallbackResult()

            AtomFallbackResult(
                release = GitHubReleaseDto(
                    tag_name = tag,
                    name = selectedTitle,
                    published_at = selectedUpdated,
                    prerelease = selectedIsPre,
                    assets = assets
                )
            )
        }.getOrElse { ce ->
            if (ce is CancellationException) throw ce
            AtomFallbackResult()
        }
    }
}
