package com.apkup.data.starred

import android.content.Context
import com.apkup.BuildConfig
import com.apkup.data.obtainium.ObtainiumManager
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.ui.CodebergSource
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.GitLabSource
import com.apkup.prefs.Prefs
import com.apkup.repository.CodebergRepository
import com.apkup.repository.GitHubRepository
import com.apkup.repository.GitLabRepository
import com.apkup.repository.RepoHostValidator
import com.apkup.repository.RepoMappingManager
import com.apkup.util.SourceHealthTracker
import com.apkup.util.readUtf8Bounded
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class AutoDetectForgeWarningKind {
    RATE_LIMITED,
    NETWORK_OR_HTTP_ERROR
}

data class AutoDetectForgeWarning(
    val forge: StarredForge,
    val kind: AutoDetectForgeWarningKind,
    val detail: String
)

data class AutoDetectCandidate(
    val forge: StarredForge,
    val binding: RepoBinding,
    val starsCount: Int,
    val isFork: Boolean,
    val isArchived: Boolean,
    val hasApkRelease: Boolean,
    val latestReleaseTag: String?,
    val evidenceTier: DiscoveryEvidenceTier,
    val isFDroidMatch: Boolean,
    val description: String = ""
)

data class AutoDetectResult(
    val candidates: List<AutoDetectCandidate>,
    val warnings: List<AutoDetectForgeWarning>,
    val fromCache: Boolean = false
)

/**
 * Multi-stage repository auto-discovery engine for [LinkRepoDialog] (#67).
 *
 * Stage 0: Offline lookup in local F-Droid / IzzyOnDroid cache (`index-v2.json` / `index-v1.json`).
 * Stage 1: Bounded parallel search (at most 1 request per forge: GitHub, GitLab, Codeberg).
 * Stage 2: Latest-release APK verification for the top 3 non-archived candidates.
 */
class SourceAutoDiscoveryManager(
    private val context: Context? = null,
    private val okHttpClient: OkHttpClient,
    private val prefs: Prefs,
    private val gitHubRepository: GitHubRepository? = null,
    private val gitLabRepository: GitLabRepository? = null,
    private val codebergRepository: CodebergRepository? = null,
    private val githubBaseUrl: String = DEFAULT_GITHUB_BASE_URL,
    private val gitlabBaseUrl: String = DEFAULT_GITLAB_BASE_URL,
    private val codebergBaseUrl: String = DEFAULT_CODEBERG_BASE_URL,
    private val clockMillis: () -> Long = { System.currentTimeMillis() }
) {
    private data class CachedAutoDetectResult(
        val result: AutoDetectResult,
        val cachedAtMillis: Long
    )

    private data class FDroidIndexFileFingerprint(
        val canonicalPath: String,
        val length: Long,
        val lastModified: Long
    )

    private data class CachedFDroidIndex(
        val fingerprint: List<FDroidIndexFileFingerprint>,
        val packageToRepos: Map<String, List<String>>
    )

    private val resultCache = ConcurrentHashMap<String, CachedAutoDetectResult>()
    private val fdroidIndexCache = ConcurrentHashMap<String, CachedFDroidIndex>()
    private val fdroidIndexLocks = ConcurrentHashMap<String, Any>()

    @Volatile
    internal var fdroidIndexBuilder: (File) -> Map<String, List<String>> = { dir ->
        RepoDiscoveryEngine.buildFDroidPackageToRepoIndex(dir)
    }

    fun clearCache() {
        resultCache.clear()
        fdroidIndexCache.clear()
    }

    fun discoverFromFDroidCache(
        packageName: String,
        fdroidCacheDir: File? = null
    ): List<AutoDetectCandidate> {
        val cleanPkg = packageName.trim()
        if (cleanPkg.isEmpty()) return emptyList()

        val cacheDirs = resolveFDroidCacheDirs(fdroidCacheDir)
        if (cacheDirs.isEmpty()) return emptyList()

        val seenKeys = LinkedHashSet<Triple<StarredForge, String, String>>()
        val matches = mutableListOf<AutoDetectCandidate>()

        for (dir in cacheDirs) {
            val pkgToRepos = getOrBuildFDroidIndex(dir)
            val repoKeys = pkgToRepos[cleanPkg].orEmpty()
            for (repoKey in repoKeys) {
                val parsed = RepoMappingManager.parseRepoUrlStatic(
                    input = "https://$repoKey",
                    allowLanHosts = false
                ) ?: continue
                val forge = forgeForType(parsed.type) ?: continue
                val dedupKey = Triple(
                    forge,
                    parsed.resolvedHost.lowercase(Locale.ROOT),
                    parsed.repo.lowercase(Locale.ROOT)
                )
                if (!seenKeys.add(dedupKey)) continue
                matches += AutoDetectCandidate(
                    forge = forge,
                    binding = parsed,
                    starsCount = 0,
                    isFork = false,
                    isArchived = false,
                    hasApkRelease = false,
                    latestReleaseTag = null,
                    evidenceTier = DiscoveryEvidenceTier.FDROID_INDEX_CACHE,
                    isFDroidMatch = true,
                    description = ""
                )
            }
        }
        return rankCandidates(matches)
    }

    suspend fun discoverSources(
        packageName: String,
        appName: String,
        fdroidCacheDir: File? = null,
        forceRefresh: Boolean = false
    ): AutoDetectResult = discoverSourcesInternal(
        packageName = packageName,
        appName = appName,
        fdroidCacheDir = fdroidCacheDir,
        forceRefresh = forceRefresh,
        includeOnlineSearch = true
    )

    internal suspend fun discoverSourcesInternal(
        packageName: String,
        appName: String,
        fdroidCacheDir: File? = null,
        forceRefresh: Boolean = false,
        includeOnlineSearch: Boolean = true
    ): AutoDetectResult {
        val cleanPkg = packageName.trim()
        if (cleanPkg.isEmpty()) {
            return AutoDetectResult(candidates = emptyList(), warnings = emptyList(), fromCache = false)
        }

        val cacheKey = cleanPkg.lowercase(Locale.ROOT)
        if (!forceRefresh) {
            val cached = resultCache[cacheKey]
            if (cached != null && (clockMillis() - cached.cachedAtMillis) < CACHE_TTL_MS) {
                return cached.result.copy(fromCache = true)
            }
        }

        val mergedMap = LinkedHashMap<Triple<StarredForge, String, String>, AutoDetectCandidate>()
        val warnings = mutableListOf<AutoDetectForgeWarning>()

        if (includeOnlineSearch) {
            // Stage 0 (offline F-Droid cache) and Stage 1 (bounded parallel forge search) run in parallel
            val (stage0Candidates, stage1Outcomes) = coroutineScope {
                val stage0Deferred = async(Dispatchers.IO) {
                    discoverFromFDroidCache(cleanPkg, fdroidCacheDir)
                }
                val stage1Deferreds = listOf(
                    StarredForge.GITHUB,
                    StarredForge.GITLAB,
                    StarredForge.CODEBERG
                ).map { forge ->
                    async(Dispatchers.IO) {
                        searchForge(forge = forge, packageName = cleanPkg, appName = appName)
                    }
                }
                stage0Deferred.await() to stage1Deferreds.awaitAll()
            }

            for (candidate in stage0Candidates) {
                mergedMap[candidateKey(candidate)] = candidate
            }

            for (outcome in stage1Outcomes) {
                outcome.warning?.let { warnings += it }
                for (online in outcome.candidates) {
                    val key = candidateKey(online)
                    val existing = mergedMap[key]
                    if (existing == null) {
                        mergedMap[key] = online
                    } else {
                        val mergedTier = if (existing.evidenceTier.priorityScore >= online.evidenceTier.priorityScore) {
                            existing.evidenceTier
                        } else {
                            online.evidenceTier
                        }
                        mergedMap[key] = existing.copy(
                            binding = online.binding.copy(host = existing.binding.host ?: online.binding.host),
                            starsCount = maxOf(existing.starsCount, online.starsCount),
                            isFork = online.isFork,
                            isArchived = online.isArchived,
                            evidenceTier = mergedTier,
                            isFDroidMatch = existing.isFDroidMatch || online.isFDroidMatch,
                            description = online.description.ifBlank { existing.description }
                        )
                    }
                }
            }

            // Stage 2: Verify latest release APK assets for top 3 non-archived candidates in parallel
            val topCandidates = rankCandidates(mergedMap.values)
                .filter { !it.isArchived }
                .take(TOP_RELEASE_CHECK_COUNT)

            if (topCandidates.isNotEmpty()) {
                val verifiedTop = coroutineScope {
                    topCandidates.map { candidate ->
                        async(Dispatchers.IO) {
                            probeCandidateReleaseApk(candidate, cleanPkg)
                        }
                    }.awaitAll()
                }
                for (updated in verifiedTop) {
                    mergedMap[candidateKey(updated)] = updated
                }
            }
        } else {
            // Stage 0: Offline F-Droid / IzzyOnDroid cache lookup (0 API calls)
            val stage0Candidates = withContext(Dispatchers.IO) {
                discoverFromFDroidCache(cleanPkg, fdroidCacheDir)
            }
            for (candidate in stage0Candidates) {
                mergedMap[candidateKey(candidate)] = candidate
            }
        }

        val finalResult = AutoDetectResult(
            candidates = rankCandidates(mergedMap.values),
            warnings = warnings.toList(),
            fromCache = false
        )
        if (finalResult.warnings.isEmpty()) {
            resultCache[cacheKey] = CachedAutoDetectResult(
                result = finalResult,
                cachedAtMillis = clockMillis()
            )
        }
        return finalResult
    }

    private data class ForgeSearchOutcome(
        val candidates: List<AutoDetectCandidate> = emptyList(),
        val warning: AutoDetectForgeWarning? = null
    )

    private fun searchForge(
        forge: StarredForge,
        packageName: String,
        appName: String
    ): ForgeSearchOutcome {
        val searchUrl = buildSearchUrl(forge, packageName)
            ?: return ForgeSearchOutcome(
                warning = AutoDetectForgeWarning(
                    forge = forge,
                    kind = AutoDetectForgeWarningKind.NETWORK_OR_HTTP_ERROR,
                    detail = "Invalid forge base URL"
                )
            )

        val rawToken = when (forge) {
            StarredForge.GITHUB -> prefs.githubToken.get()
            StarredForge.GITLAB -> prefs.gitlabToken.get()
            StarredForge.CODEBERG -> prefs.codebergToken.get()
        }
        val cleanToken = sanitizeToken(rawToken)
        val acceptHeader = if (forge == StarredForge.GITHUB) {
            "application/vnd.github+json"
        } else {
            "application/json"
        }

        val requestBuilder = Request.Builder()
            .url(searchUrl)
            .cacheControl(CacheControl.FORCE_NETWORK)
            .header("User-Agent", "ApkUp/${BuildConfig.VERSION_NAME}")
            .header("Accept", acceptHeader)

        // Attach PAT header ONLY to its canonical HTTPS host
        if (cleanToken.isNotEmpty() && isCanonicalAuthHost(forge, searchUrl)) {
            val authPrefix = if (forge == StarredForge.CODEBERG) "token" else "Bearer"
            requestBuilder.header("Authorization", "$authPrefix $cleanToken")
        }

        return try {
            okHttpClient.newCall(requestBuilder.build()).execute().use { response ->
                val cooldownMs = recordForgeHeaders(forge, response)
                if (isRateLimitResponse(forge, response)) {
                    SourceHealthTracker.recordError(
                        sourceName = forgeSearchSourceName(forge),
                        message = "HTTP ${response.code} (${forge.displayName} search rate limit)",
                        cooldownDurationMillis = cooldownMs
                    )
                    return ForgeSearchOutcome(
                        warning = AutoDetectForgeWarning(
                            forge = forge,
                            kind = AutoDetectForgeWarningKind.RATE_LIMITED,
                            detail = redactSecrets("HTTP ${response.code}")
                        )
                    )
                }
                if (!response.isSuccessful) {
                    return ForgeSearchOutcome(
                        warning = AutoDetectForgeWarning(
                            forge = forge,
                            kind = AutoDetectForgeWarningKind.NETWORK_OR_HTTP_ERROR,
                            detail = redactSecrets("HTTP ${response.code}")
                        )
                    )
                }

                val body = response.body.byteStream().use { readUtf8Bounded(it, MAX_SEARCH_RESPONSE_BYTES) }
                val candidates = parseSearchResults(
                    forge = forge,
                    rawJson = body,
                    packageName = packageName,
                    appName = appName
                )
                ForgeSearchOutcome(candidates = candidates)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: IOException) {
            ForgeSearchOutcome(
                warning = AutoDetectForgeWarning(
                    forge = forge,
                    kind = AutoDetectForgeWarningKind.NETWORK_OR_HTTP_ERROR,
                    detail = redactSecrets(e.message ?: e.javaClass.simpleName)
                )
            )
        } catch (t: Throwable) {
            ForgeSearchOutcome(
                warning = AutoDetectForgeWarning(
                    forge = forge,
                    kind = AutoDetectForgeWarningKind.NETWORK_OR_HTTP_ERROR,
                    detail = redactSecrets(t.message ?: t.javaClass.simpleName)
                )
            )
        }
    }

    private fun buildSearchUrl(forge: StarredForge, packageName: String): HttpUrl? {
        val baseUrl = when (forge) {
            StarredForge.GITHUB -> githubBaseUrl
            StarredForge.GITLAB -> gitlabBaseUrl
            StarredForge.CODEBERG -> codebergBaseUrl
        }.trim().toHttpUrlOrNull() ?: return null

        val builder = baseUrl.newBuilder()
        when (forge) {
            StarredForge.GITHUB -> {
                builder.addPathSegment("search")
                    .addPathSegment("repositories")
                    .addQueryParameter("q", packageName)
                    .addQueryParameter("per_page", SEARCH_RESULTS_LIMIT.toString())
            }
            StarredForge.GITLAB -> {
                builder.addPathSegment("api")
                    .addPathSegment("v4")
                    .addPathSegment("projects")
                    .addQueryParameter("search", packageName)
                    .addQueryParameter("per_page", SEARCH_RESULTS_LIMIT.toString())
            }
            StarredForge.CODEBERG -> {
                builder.addPathSegment("api")
                    .addPathSegment("v1")
                    .addPathSegment("repos")
                    .addPathSegment("search")
                    .addQueryParameter("q", packageName)
                    .addQueryParameter("limit", SEARCH_RESULTS_LIMIT.toString())
            }
        }
        return builder.build()
    }

    private fun parseSearchResults(
        forge: StarredForge,
        rawJson: String,
        packageName: String,
        appName: String
    ): List<AutoDetectCandidate> {
        if (rawJson.isBlank()) {
            throw IOException("Empty ${forge.displayName} search response")
        }
        val root = JsonParser.parseString(rawJson)
        val itemsArray = when (forge) {
            StarredForge.GITHUB -> {
                if (!root.isJsonObject) throw IOException("Invalid GitHub search response")
                root.asJsonObject.safeJsonArray("items")
            }
            StarredForge.GITLAB -> {
                if (!root.isJsonArray) throw IOException("Invalid GitLab search response")
                root.asJsonArray
            }
            StarredForge.CODEBERG -> when {
                root.isJsonObject -> root.asJsonObject.safeJsonArray("data")
                root.isJsonArray -> root.asJsonArray
                else -> throw IOException("Invalid Codeberg search response")
            }
        } ?: return emptyList()

        val candidates = mutableListOf<AutoDetectCandidate>()
        for (element in itemsArray) {
            val obj = element?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val rawSlug = when (forge) {
                StarredForge.GITLAB -> obj.safeString("path_with_namespace")
                else -> obj.safeString("full_name")
            }
            val segments = rawSlug.trim().trim('/').split('/').filter { it.isNotBlank() }
            val validArity = if (forge == StarredForge.GITLAB) segments.size >= 2 else segments.size == 2
            if (!validArity || !RepoHostValidator.isValidRepoSlugSegments(segments)) continue

            val cleanSlug = segments.mapIndexed { idx, seg ->
                if (idx == segments.lastIndex) seg.removeSuffix(".git") else seg
            }.joinToString("/")

            val starsCount = when (forge) {
                StarredForge.GITHUB -> obj.safeInt("stargazers_count")
                StarredForge.GITLAB -> obj.safeInt("star_count")
                StarredForge.CODEBERG -> obj.safeInt("stars_count")
            }
            val isFork = when (forge) {
                StarredForge.GITLAB -> obj.safeBoolean("fork") ||
                    (obj.has("forked_from_project") && !obj.get("forked_from_project").isJsonNull)
                else -> obj.safeBoolean("fork")
            }
            val isArchived = obj.safeBoolean("archived")
            val description = obj.safeString("description")
            val language = obj.safeString("language")
            val topics = when (forge) {
                StarredForge.GITLAB -> obj.safeStringList("topics").ifEmpty { obj.safeStringList("tag_list") }
                else -> obj.safeStringList("topics")
            }
            val repoShortName = obj.safeString("name").ifBlank { segments.last() }

            val starredItem = StarredRepoItem(
                forge = forge,
                fullSlug = cleanSlug,
                name = repoShortName,
                description = description,
                htmlUrl = obj.safeString(if (forge == StarredForge.GITLAB) "web_url" else "html_url"),
                language = language,
                topics = topics,
                starsCount = starsCount,
                isArchived = isArchived
            )

            val tier = classifySearchEvidenceTier(
                item = starredItem,
                packageName = packageName,
                appName = appName
            )

            candidates += AutoDetectCandidate(
                forge = forge,
                binding = RepoBinding(
                    type = forge.typeKey,
                    repo = cleanSlug,
                    host = null
                ),
                starsCount = starsCount,
                isFork = isFork,
                isArchived = isArchived,
                hasApkRelease = false,
                latestReleaseTag = null,
                evidenceTier = tier,
                isFDroidMatch = false,
                description = description
            )
        }
        return candidates
    }

    internal fun classifySearchEvidenceTier(
        item: StarredRepoItem,
        packageName: String,
        appName: String
    ): DiscoveryEvidenceTier {
        val mentionsPackageId = item.description.contains(packageName, ignoreCase = true) ||
            item.topics.any { it.equals(packageName, ignoreCase = true) } ||
            item.name.equals(packageName, ignoreCase = true)
        if (mentionsPackageId || RepoDiscoveryEngine.hasAndroidHint(item)) {
            return DiscoveryEvidenceTier.REPO_METADATA
        }
        val normRepo = RepoDiscoveryEngine.normalizeMatchToken(item.name)
        val normApp = RepoDiscoveryEngine.normalizeMatchToken(appName)
        val pkgTail = RepoDiscoveryEngine.normalizeMatchToken(packageName.substringAfterLast('.'))
        if (normRepo.isNotEmpty() && (normRepo == normApp || (pkgTail.length >= 4 && normRepo == pkgTail))) {
            return DiscoveryEvidenceTier.NAME_SIMILARITY_SUGGESTION_ONLY
        }
        return DiscoveryEvidenceTier.NAME_SIMILARITY_SUGGESTION_ONLY
    }

    internal suspend fun probeCandidateReleaseApk(
        candidate: AutoDetectCandidate,
        packageName: String
    ): AutoDetectCandidate {
        return try {
            when (candidate.forge) {
                StarredForge.GITHUB -> {
                    val repo = gitHubRepository ?: return candidate
                    val release = repo.fetchLatestRelease(candidate.binding.repo) ?: return candidate
                    val tag = release.safeTagName.ifBlank { release.safeName }.takeIf { it.isNotBlank() }
                    val apkAssets = release.safeAssets.filter { isInstallableApkName(it.safeName) }
                    applyReleaseProbeOutcome(
                        candidate = candidate,
                        packageName = packageName,
                        tag = tag,
                        apkFilenames = apkAssets.map { it.safeName }
                    )
                }
                StarredForge.GITLAB -> {
                    val repo = gitLabRepository ?: return candidate
                    val release = repo.fetchLatestRelease(candidate.binding, allowLanHost = false) ?: return candidate
                    val tag = release.safeTagName.ifBlank { release.safeName }.takeIf { it.isNotBlank() }
                    val bestLink = repo.extractBestApkLink(
                        release = release,
                        expectedHost = candidate.binding.resolvedHost,
                        repoPath = candidate.binding.repo
                    )
                    val linkNames = release.safeLinks.map {
                        it.safeName.ifBlank { it.safeUrl.substringBefore('?').substringAfterLast('/') }
                    }.filter { isInstallableApkName(it) }
                    val bestName = bestLink?.let {
                        it.safeName.ifBlank { it.safeUrl.substringBefore('?').substringAfterLast('/') }
                    }
                    val allNames = (listOfNotNull(bestName) + linkNames).distinct()
                    applyReleaseProbeOutcome(
                        candidate = candidate,
                        packageName = packageName,
                        tag = tag,
                        apkFilenames = allNames
                    )
                }
                StarredForge.CODEBERG -> {
                    val repo = codebergRepository ?: return candidate
                    val release = repo.fetchLatestRelease(candidate.binding, allowLanHost = false) ?: return candidate
                    val tag = release.safeTagName.ifBlank { release.safeName }.takeIf { it.isNotBlank() }
                    val apkAssets = release.safeAssets.filter { isInstallableApkName(it.safeName) }
                    applyReleaseProbeOutcome(
                        candidate = candidate,
                        packageName = packageName,
                        tag = tag,
                        apkFilenames = apkAssets.map { it.safeName }
                    )
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            candidate
        }
    }

    internal fun applyReleaseProbeOutcome(
        candidate: AutoDetectCandidate,
        packageName: String,
        tag: String?,
        apkFilenames: List<String>
    ): AutoDetectCandidate {
        val hasApk = apkFilenames.isNotEmpty()
        val matchesExactPackage = apkFilenames.any { matchesPackageNameInApkFilename(it, packageName) }
        val promotedTier = when {
            matchesExactPackage -> DiscoveryEvidenceTier.EXACT_PACKAGE_ID
            hasApk && candidate.evidenceTier.priorityScore < DiscoveryEvidenceTier.RELEASE_APK_EVIDENCE.priorityScore ->
                DiscoveryEvidenceTier.RELEASE_APK_EVIDENCE
            else -> candidate.evidenceTier
        }
        return candidate.copy(
            hasApkRelease = candidate.hasApkRelease || hasApk,
            latestReleaseTag = tag ?: candidate.latestReleaseTag,
            evidenceTier = promotedTier
        )
    }

    private fun getOrBuildFDroidIndex(dir: File): Map<String, List<String>> {
        val dirKey = runCatching { dir.canonicalPath }.getOrElse { dir.absolutePath }
        val fingerprint = computeFDroidCacheFingerprint(dir)
        fdroidIndexCache[dirKey]?.let { cached ->
            if (cached.fingerprint == fingerprint) {
                return cached.packageToRepos
            }
        }
        val lock = fdroidIndexLocks.computeIfAbsent(dirKey) { Any() }
        return synchronized(lock) {
            val currentFingerprint = computeFDroidCacheFingerprint(dir)
            fdroidIndexCache[dirKey]?.let { cached ->
                if (cached.fingerprint == currentFingerprint) {
                    return@synchronized cached.packageToRepos
                }
            }
            val rebuilt = fdroidIndexBuilder(dir)
            fdroidIndexCache[dirKey] = CachedFDroidIndex(
                fingerprint = currentFingerprint,
                packageToRepos = rebuilt
            )
            rebuilt
        }
    }

    private fun computeFDroidCacheFingerprint(dir: File): List<FDroidIndexFileFingerprint> {
        if (!dir.isDirectory) return emptyList()
        val candidateDirs = buildList {
            add(dir)
            dir.listFiles()?.filter { it.isDirectory }?.let { addAll(it) }
        }
        val entries = mutableListOf<FDroidIndexFileFingerprint>()
        for (candidateDir in candidateDirs) {
            for (filename in FDROID_INDEX_FILENAMES) {
                val file = File(candidateDir, filename)
                if (file.isFile) {
                    val path = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
                    entries += FDroidIndexFileFingerprint(
                        canonicalPath = path,
                        length = file.length(),
                        lastModified = file.lastModified()
                    )
                }
            }
        }
        entries.sortBy { it.canonicalPath }
        return entries
    }

    private fun resolveFDroidCacheDirs(fdroidCacheDir: File?): List<File> {
        val dirs = LinkedHashSet<File>()
        if (fdroidCacheDir != null) {
            if (fdroidCacheDir.isDirectory) dirs += fdroidCacheDir
            if (fdroidCacheDir.name == "fdroid_cache") {
                fdroidCacheDir.parentFile?.let { parent ->
                    val customDir = File(parent, "fdroid_custom_repos")
                    if (customDir.isDirectory) dirs += customDir
                }
            }
        } else {
            context?.cacheDir?.let { cacheRoot ->
                val defaultDir = File(cacheRoot, "fdroid_cache")
                if (defaultDir.isDirectory) dirs += defaultDir
                val customDir = File(cacheRoot, "fdroid_custom_repos")
                if (customDir.isDirectory) dirs += customDir
            }
        }
        return dirs.toList()
    }

    private fun candidateKey(candidate: AutoDetectCandidate): Triple<StarredForge, String, String> =
        Triple(
            candidate.forge,
            candidate.binding.resolvedHost.lowercase(Locale.ROOT),
            candidate.binding.repo.trim().lowercase(Locale.ROOT)
        )

    private fun forgeForType(type: String): StarredForge? = when (type.trim().lowercase(Locale.ROOT)) {
        "github" -> StarredForge.GITHUB
        "gitlab" -> StarredForge.GITLAB
        "codeberg", "forgejo", "gitea" -> StarredForge.CODEBERG
        else -> null
    }

    private fun isRateLimitResponse(forge: StarredForge, response: Response): Boolean {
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

    private fun recordForgeHeaders(forge: StarredForge, response: Response): Long = when (forge) {
        StarredForge.GITHUB -> SourceHealthTracker.recordRateLimitHeaders(
            sourceName = forgeSearchSourceName(forge),
            remainingRaw = response.header("x-ratelimit-remaining"),
            totalRaw = response.header("x-ratelimit-limit"),
            resetEpochSecondsRaw = response.header("x-ratelimit-reset")
        )
        StarredForge.GITLAB -> SourceHealthTracker.recordRateLimitHeaders(
            sourceName = forgeSearchSourceName(forge),
            remainingRaw = response.header("RateLimit-Remaining"),
            totalRaw = response.header("RateLimit-Limit"),
            resetEpochSecondsRaw = response.header("RateLimit-Reset")
        )
        StarredForge.CODEBERG -> SourceHealthTracker.recordRateLimitHeaders(
            sourceName = forgeSearchSourceName(forge),
            remainingRaw = response.header("X-RateLimit-Remaining"),
            totalRaw = response.header("X-RateLimit-Limit"),
            resetEpochSecondsRaw = response.header("X-RateLimit-Reset")
        )
    }

    internal fun forgeSearchSourceName(forge: StarredForge): String = when (forge) {
        StarredForge.GITHUB -> "${GitHubSource.name} Search"
        StarredForge.GITLAB -> "${GitLabSource.name} Search"
        StarredForge.CODEBERG -> "${CodebergSource.name} Search"
    }

    private fun JsonObject.safeJsonArray(key: String): JsonArray? =
        get(key)?.takeIf { it.isJsonArray }?.asJsonArray

    private fun JsonObject.safeString(key: String): String {
        val el = get(key) ?: return ""
        return if (el.isJsonPrimitive) el.asString.orEmpty() else ""
    }

    private fun JsonObject.safeInt(key: String): Int {
        val el = get(key) ?: return 0
        return if (el.isJsonPrimitive) runCatching { el.asInt }.getOrDefault(0) else 0
    }

    private fun JsonObject.safeBoolean(key: String): Boolean {
        val el = get(key) ?: return false
        return if (el.isJsonPrimitive) runCatching { el.asBoolean }.getOrDefault(false) else false
    }

    private fun JsonObject.safeStringList(key: String): List<String> {
        val el: JsonElement = get(key) ?: return emptyList()
        if (!el.isJsonArray) return emptyList()
        return el.asJsonArray.mapNotNull { item ->
            item?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() }
        }
    }

    companion object {
        internal const val CACHE_TTL_MS = 10L * 60L * 1_000L
        private val FDROID_INDEX_FILENAMES = listOf("index-v2.json", "index-v1.json")
        private const val SEARCH_RESULTS_LIMIT = 5
        private const val TOP_RELEASE_CHECK_COUNT = 3
        private const val MAX_SEARCH_RESPONSE_BYTES = 2 * 1024 * 1024
        internal const val DEFAULT_GITHUB_BASE_URL = "https://api.github.com"
        internal const val DEFAULT_GITLAB_BASE_URL = "https://gitlab.com"
        internal const val DEFAULT_CODEBERG_BASE_URL = "https://codeberg.org"

        private val TOKEN_SCHEME_REGEX = Regex(
            """(\btoken\s+)([A-Za-z0-9._~+/=-]{4,})""",
            RegexOption.IGNORE_CASE
        )

        fun isSafeOneTapSave(candidate: AutoDetectCandidate): Boolean =
            !candidate.isFork &&
                !candidate.isArchived &&
                (candidate.isFDroidMatch ||
                    candidate.evidenceTier == DiscoveryEvidenceTier.EXACT_PACKAGE_ID ||
                    candidate.evidenceTier == DiscoveryEvidenceTier.MANIFEST_APP_ID)

        fun rankCandidates(candidates: Collection<AutoDetectCandidate>): List<AutoDetectCandidate> =
            candidates.sortedWith(
                compareByDescending<AutoDetectCandidate> { isSafeOneTapSave(it) }
                    .thenByDescending { it.isFDroidMatch }
                    .thenByDescending { it.evidenceTier.priorityScore }
                    .thenByDescending { it.hasApkRelease }
                    .thenBy { it.isFork }
                    .thenBy { it.isArchived }
                    .thenByDescending { it.starsCount }
                    .thenBy { it.binding.repo.lowercase(Locale.ROOT) }
            )

        fun redactSecrets(raw: String): String {
            if (raw.isBlank()) return ""
            val pass1 = ObtainiumManager.redactDiagnosticSecrets(raw)
            return TOKEN_SCHEME_REGEX.replace(pass1, "$1[REDACTED]")
        }

        internal fun sanitizeToken(rawToken: String?): String =
            rawToken?.trim()?.filter { it in '!'..'~' }.orEmpty()

        internal fun isCanonicalAuthHost(forge: StarredForge, url: HttpUrl): Boolean {
            if (!url.scheme.equals("https", ignoreCase = true)) return false
            val expectedHost = when (forge) {
                StarredForge.GITHUB -> "api.github.com"
                StarredForge.GITLAB -> "gitlab.com"
                StarredForge.CODEBERG -> "codeberg.org"
            }
            return url.host.equals(expectedHost, ignoreCase = true)
        }

        internal fun isInstallableApkName(filename: String): Boolean {
            val lower = filename.trim().substringAfterLast('/').lowercase(Locale.ROOT)
            return lower.endsWith(".apk") &&
                !lower.endsWith("-unaligned.apk") &&
                !lower.endsWith("-sources.apk") &&
                !lower.endsWith("-debug.apk") &&
                !lower.endsWith("_debug.apk") &&
                !lower.contains("-debug-")
        }

        internal fun matchesPackageNameInApkFilename(filename: String, packageName: String): Boolean {
            val target = packageName.trim()
            if (target.isEmpty()) return false
            val extracted = RepoDiscoveryEngine.extractPackageIdFromApkFilename(filename)
            if (extracted != null && extracted.equals(target, ignoreCase = true)) {
                return true
            }
            val clean = filename.trim().substringAfterLast('/')
            if (!clean.endsWith(".apk", ignoreCase = true)) return false
            val stem = clean.dropLast(4)
            if (stem.isEmpty()) return false
            if (stem.equals(target, ignoreCase = true)) return true
            if (stem.length <= target.length) return false
            if (!stem.startsWith(target, ignoreCase = true)) return false
            val sep = stem[target.length]
            if (sep == '-') return true
            if (sep != '.' && sep != '_') return false
            val nextToken = stem.substring(target.length + 1)
                .takeWhile { it != '.' && it != '_' && it != '-' }
            return nextToken.isNotEmpty() && RepoDiscoveryEngine.isApkSuffixToken(nextToken)
        }
    }
}
