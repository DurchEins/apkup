package com.apkup.data.starred

import com.apkup.BuildConfig
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.ui.CodebergSource
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.GitLabSource
import com.apkup.repository.RepoHostValidator
import com.apkup.util.ApkIntegrityVerifier
import com.apkup.util.SourceHealthTracker
import com.apkup.util.readUtf8Bounded
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStreamReader
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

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
    val hasApkRelease: Boolean? = null
)

data class ApkProbeResult(
    val hasApkRelease: Boolean,
    val detectedPackageId: String? = null,
    val latestTag: String? = null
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
    private val USERNAME_REGEX = Regex("^[A-Za-z0-9_.-]+$")
    private val GRADLE_APP_ID_REGEX = Regex("""applicationId\s*(?:[=(]\s*)?["']([a-zA-Z][a-zA-Z0-9_]*(?:\.[a-zA-Z0-9_]+)+)["']""")
    private val GRADLE_NAMESPACE_REGEX = Regex("""namespace\s*(?:[=(]\s*)?["']([a-zA-Z][a-zA-Z0-9_]*(?:\.[a-zA-Z0-9_]+)+)["']""")
    private val MANIFEST_PKG_REGEX = Regex("""package\s*=\s*["']([a-zA-Z][a-zA-Z0-9_]*(?:\.[a-zA-Z0-9_]+)+)["']""")
    private val SETTINGS_INCLUDE_QUOTED_REGEX = Regex("""["'](:[A-Za-z0-9_.:-]+)["']""")
    private val APK_FILENAME_PKG_REGEX = Regex("""^([a-zA-Z][a-zA-Z0-9_]*(?:\.[a-zA-Z0-9_]+)+?)(?:[-_.]v?\d.*)?\.apk$""", RegexOption.IGNORE_CASE)
    private val APK_LINK_REGEX = Regex("""[^\s)"']+\.apk""", RegexOption.IGNORE_CASE)
    private val GENERIC_PKG_PREFIXES = setOf("app", "build", "signed", "release", "debug", "universal")
    private val GENERIC_LOCAL_REPO_NAMES = setOf("app", "apps", "android", "mobile", "client", "manager")
    private val ANDROID_HINT_KEYWORDS = setOf(
        "android",
        "apk",
        "f-droid",
        "fdroid",
        "kotlin",
        "revanced",
        "shizuku",
        "magisk",
        "lsposed",
        "foss"
    )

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
                    if (response.code == 403 || response.code == 429) {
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
                    val parsed = when (forge) {
                        StarredForge.GITHUB -> parseGitHubStarredJson(bodyStr)
                        StarredForge.GITLAB -> parseGitLabStarredJson(bodyStr)
                        StarredForge.CODEBERG -> parseCodebergStarredJson(bodyStr)
                    }
                    collected.addAll(parsed)
                    if (parsed.size < perPage) {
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
                errorMessage = io.message ?: io.javaClass.simpleName
            )
        } catch (t: Throwable) {
            StarredFetchResult(
                forge = forge,
                usedToken = token.isNotEmpty(),
                errorMessage = t.message ?: t.javaClass.simpleName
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

    fun parseGitHubStarredJson(rawJson: String): List<StarredRepoItem> =
        parseArray(rawJson) { obj ->
            val slug = obj.safeString("full_name")
            val segments = slug.split("/").filter { it.isNotBlank() }
            if (segments.size != 2 || !RepoHostValidator.isValidRepoSlugSegments(segments)) return@parseArray null
            val name = obj.safeString("name").ifBlank { segments.last() }
            StarredRepoItem(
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

    fun parseGitLabStarredJson(rawJson: String): List<StarredRepoItem> =
        parseArray(rawJson) { obj ->
            val slug = obj.safeString("path_with_namespace")
            val segments = slug.split("/").filter { it.isNotBlank() }
            if (segments.size < 2 || !RepoHostValidator.isValidRepoSlugSegments(segments)) return@parseArray null
            val name = obj.safeString("name").ifBlank { segments.last() }
            val tagList = obj.safeStringList("tag_list").ifEmpty { obj.safeStringList("topics") }
            StarredRepoItem(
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

    fun parseCodebergStarredJson(rawJson: String): List<StarredRepoItem> =
        parseArray(rawJson) { obj ->
            val slug = obj.safeString("full_name")
            val segments = slug.split("/").filter { it.isNotBlank() }
            if (segments.size != 2 || !RepoHostValidator.isValidRepoSlugSegments(segments)) return@parseArray null
            val name = obj.safeString("name").ifBlank { segments.last() }
            val lang = obj.safeString("language")
            val topics = obj.safeStringList("topics")
            StarredRepoItem(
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
        val mergedByPkg = LinkedHashMap<String, RepoBinding>(knownBindings.size + customBindings.size)
        mergedByPkg.putAll(knownBindings)
        mergedByPkg.putAll(customBindings)

        val pkgsByForgeRepo = HashMap<Pair<String, String>, MutableList<String>>()
        for ((pkg, binding) in mergedByPkg) {
            val host = binding.resolvedHost.lowercase(Locale.ROOT)
            val isDefaultForgeHost = when (binding.type.lowercase(Locale.ROOT)) {
                "github" -> host == "github.com" || host == "www.github.com"
                "gitlab" -> host == "gitlab.com" || host == "www.gitlab.com"
                "codeberg" -> host == "codeberg.org" || host == "www.codeberg.org"
                else -> false
            }
            if (!isDefaultForgeHost) continue
            val key = binding.type.lowercase(Locale.ROOT) to binding.repo.trim().lowercase(Locale.ROOT)
            pkgsByForgeRepo.getOrPut(key) { mutableListOf() }.add(pkg)
        }

        val distinctRepos = repos.distinctBy { it.forge.typeKey to it.fullSlug.lowercase(Locale.ROOT) }
        val directMatchedAll = hashSetOf<String>()
        val precomputedDirect = distinctRepos.associate { item ->
            val lookupKey = item.forge.typeKey to item.fullSlug.lowercase(Locale.ROOT)
            val canonicalHost = when (item.forge) {
                StarredForge.GITHUB -> "github.com"
                StarredForge.GITLAB -> "gitlab.com"
                StarredForge.CODEBERG -> "codeberg.org"
            }
            val fdroidKey = "$canonicalHost/${item.fullSlug.trim().trim('/').lowercase(Locale.ROOT).removeSuffix(".git")}"
            val directPkgs = pkgsByForgeRepo[lookupKey].orEmpty()
            val fdroidPkgs = fdroidRepoToPkgs[fdroidKey].orEmpty()
            val combined = (directPkgs + fdroidPkgs).distinct()
            directMatchedAll.addAll(combined)
            lookupKey to combined
        }

        val localMatchCandidates = HashMap<Pair<String, String>, String>()
        val localMatchCountByPkg = HashMap<String, Int>()
        for (item in distinctRepos) {
            val lookupKey = item.forge.typeKey to item.fullSlug.lowercase(Locale.ROOT)
            if (precomputedDirect[lookupKey].orEmpty().isNotEmpty()) continue
            val localPkg = findUnambiguousLocalInstalledMatch(
                item = item,
                installedAppsByPkg = installedAppsByPkg,
                alreadyBoundPackages = mergedByPkg.keys + directMatchedAll
            )
            if (localPkg != null) {
                localMatchCandidates[lookupKey] = localPkg
                localMatchCountByPkg[localPkg] = (localMatchCountByPkg[localPkg] ?: 0) + 1
            }
        }

        val candidates = distinctRepos.map { item ->
            val lookupKey = item.forge.typeKey to item.fullSlug.lowercase(Locale.ROOT)
            val directAndFdroidPkgs = precomputedDirect[lookupKey].orEmpty()
            val localMatchedPkg = localMatchCandidates[lookupKey]?.takeIf { localMatchCountByPkg[it] == 1 }
            val matchedPkgs = if (directAndFdroidPkgs.isNotEmpty()) {
                directAndFdroidPkgs
            } else {
                listOfNotNull(localMatchedPkg)
            }
            val installedPkg = matchedPkgs.firstOrNull { it in installedAppsByPkg }
            val chosenPkg = installedPkg ?: matchedPkgs.firstOrNull()
                val existingCustom = if (chosenPkg != null) customBindings[chosenPkg] else null
                val baseBinding = RepoBinding(
                    type = item.forge.typeKey,
                    repo = item.fullSlug,
                    host = null,
                    assetFilter = existingCustom?.assetFilter ?: chosenPkg?.let { mergedByPkg[it]?.assetFilter },
                    assetFilterRegex = existingCustom?.assetFilterRegex ?: chosenPkg?.let { mergedByPkg[it]?.assetFilterRegex },
                    displayLabel = existingCustom?.displayLabel
                )
                val matchKind = when {
                    installedPkg != null -> StarredMatchKind.MATCHED_INSTALLED
                    chosenPkg != null -> StarredMatchKind.MATCHED_WATCHLIST
                    hasAndroidHint(item) -> StarredMatchKind.UNMAPPED_ANDROID_HINT
                    else -> StarredMatchKind.UNMAPPED_OTHER
                }
                StarredImportCandidate(
                    item = item,
                    binding = baseBinding,
                    matchedPackageName = chosenPkg,
                    matchedAppName = installedPkg?.let { installedAppsByPkg[it] },
                    alreadyCustomLinked = chosenPkg != null && customBindings.containsKey(chosenPkg),
                    matchKind = matchKind
                )
            }

        return candidates.sortedWith(
            compareBy<StarredImportCandidate> { it.matchKind.ordinal }
                .thenBy { it.item.isArchived }
                .thenByDescending { it.item.starsCount }
                .thenBy { it.item.name.lowercase(Locale.ROOT) }
        )
    }

    internal fun hasAndroidHint(item: StarredRepoItem): Boolean {
        val languageLower = item.language.lowercase(Locale.ROOT)
        if (languageLower == "kotlin" || languageLower == "java" || languageLower == "dart") {
            return true
        }
        val topicLower = item.topics.map { it.lowercase(Locale.ROOT) }
        if (topicLower.any { t -> ANDROID_HINT_KEYWORDS.any { kw -> t.contains(kw) } }) {
            return true
        }
        val descLower = item.description.lowercase(Locale.ROOT)
        return ANDROID_HINT_KEYWORDS.any { kw -> descLower.contains(kw) }
    }

    private fun normalizeMatchToken(raw: String): String =
        raw.trim().lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "")

    private fun findUnambiguousLocalInstalledMatch(
        item: StarredRepoItem,
        installedAppsByPkg: Map<String, String>,
        alreadyBoundPackages: Set<String>
    ): String? {
        if (installedAppsByPkg.isEmpty()) return null
        val slugParts = item.fullSlug.trim().trim('/').split('/').filter { it.isNotBlank() }
        if (slugParts.size < 2) return null
        val ownerRaw = slugParts.first().lowercase(Locale.ROOT)
        val repoRaw = slugParts.last().removeSuffix(".git")
        val normRepo = normalizeMatchToken(repoRaw)
        if (normRepo.length < 4) return null

        val ownerTokens = ownerRaw.split('-', '_', '.')
            .map { normalizeMatchToken(it) }
            .filter { it.length >= 4 }
            .plus(normalizeMatchToken(ownerRaw).takeIf { it.length >= 4 })
            .filterNotNull()
            .distinct()
        val hasHint = hasAndroidHint(item)
        val isGenericRepoName = normRepo in GENERIC_LOCAL_REPO_NAMES

        val matches = installedAppsByPkg.entries.mapNotNull { (pkg, appName) ->
            if (pkg in alreadyBoundPackages) return@mapNotNull null
            val pkgLower = pkg.lowercase(Locale.ROOT)
            val pkgSegments = pkgLower.split('.').map { normalizeMatchToken(it) }
            val pkgTail = pkgSegments.lastOrNull().orEmpty()
            val normAppName = normalizeMatchToken(appName)
            val nameMatches = normRepo == normAppName || normRepo == pkgTail
            if (!nameMatches) return@mapNotNull null

            val ownerInPackage = ownerTokens.any { token ->
                pkgSegments.any { seg -> seg == token || seg.contains(token) }
            }
            if (!ownerInPackage && (!hasHint || isGenericRepoName)) {
                return@mapNotNull null
            }
            pkg
        }
        return matches.singleOrNull()
    }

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

    internal fun extractPackageIdFromSourceText(text: String): String? {
        if (text.isBlank()) return null
        val candidates = sequence {
            GRADLE_APP_ID_REGEX.findAll(text).forEach { yield(it.groupValues[1]) }
            GRADLE_NAMESPACE_REGEX.findAll(text).forEach { yield(it.groupValues[1]) }
            MANIFEST_PKG_REGEX.findAll(text).forEach { yield(it.groupValues[1]) }
        }
        return candidates
            .map { it.trim() }
            .firstOrNull { candidate ->
                val firstSeg = candidate.substringBefore('.').lowercase(Locale.ROOT)
                firstSeg !in GENERIC_PKG_PREFIXES && ApkIntegrityVerifier.isValidPackageName(candidate)
            }
    }

    internal fun extractPackageIdFromApkFilename(filename: String): String? {
        val clean = filename.trim().substringAfterLast('/')
        val match = APK_FILENAME_PKG_REGEX.matchEntire(clean) ?: return null
        val pkg = match.groupValues[1].trim()
        val firstSeg = pkg.substringBefore('.').lowercase(Locale.ROOT)
        if (firstSeg in GENERIC_PKG_PREFIXES) return null
        return pkg.takeIf { ApkIntegrityVerifier.isValidPackageName(it) }
    }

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
    ): Map<String, ApkProbeResult> = coroutineScope {
        val gate = Semaphore(4)
        val targets = candidates.take(maxCount.coerceIn(1, 30))
        targets.map { candidate ->
            async {
                gate.withPermit {
                    val releaseResult = probeApkReleaseAndPackageId(
                        okHttpClient = okHttpClient,
                        forge = forge,
                        fullSlug = candidate.item.fullSlug,
                        rawToken = rawToken,
                        detectPackageId = false,
                        fdroidCacheDir = fdroidCacheDir
                    )
                    // Also check zero-cost local F-Droid/Izzy cache during batch probing without spending API calls.
                    val cachedPkg = if (candidate.matchedPackageName == null && releaseResult.detectedPackageId == null) {
                        lookupPackageIdInFDroidCache(forge, candidate.item.fullSlug, fdroidCacheDir)
                    } else null
                    candidate.item.fullSlug to releaseResult.copy(
                        detectedPackageId = releaseResult.detectedPackageId ?: cachedPkg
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
            var detectedPkg = releaseProbe.pkgFromName

            if (detectPackageId && detectedPkg == null) {
                // Stage 1: Zero-cost offline F-Droid / IzzyOnDroid index lookup
                detectedPkg = lookupPackageIdInFDroidCache(forge, fullSlug, fdroidCacheDir)
            }

            if (detectPackageId && detectedPkg == null) {
                // Stage 2: Check default `app/` first, then discover multi-module paths from
                // root and `android/` settings.gradle(.kts), plus Flutter/KMP/root conventions.
                val probedModules = linkedSetOf("app")
                detectedPkg = probeGradleModuleFiles(
                    okHttpClient = okHttpClient,
                    forge = forge,
                    baseUrl = baseHttpUrl,
                    slugParts = parts,
                    moduleDir = "app",
                    token = token
                )
                if (detectedPkg == null) {
                    val settingsText = fetchRepoRawFileText(
                        okHttpClient = okHttpClient,
                        forge = forge,
                        baseUrl = baseHttpUrl,
                        slugParts = parts,
                        relativePath = "settings.gradle.kts",
                        token = token
                    ) ?: fetchRepoRawFileText(
                        okHttpClient = okHttpClient,
                        forge = forge,
                        baseUrl = baseHttpUrl,
                        slugParts = parts,
                        relativePath = "settings.gradle",
                        token = token
                    )
                    if (!settingsText.isNullOrBlank()) {
                        val candidateModules = extractGradleModulePaths(settingsText)
                            .filterNot { it in probedModules }
                            .take(4)
                        for (moduleDir in candidateModules) {
                            probedModules.add(moduleDir)
                            detectedPkg = probeGradleModuleFiles(
                                okHttpClient = okHttpClient,
                                forge = forge,
                                baseUrl = baseHttpUrl,
                                slugParts = parts,
                                moduleDir = moduleDir,
                                token = token
                            )
                            if (detectedPkg != null) break
                        }
                    }
                }
                if (detectedPkg == null) {
                    val androidSettingsText = fetchRepoRawFileText(
                        okHttpClient = okHttpClient,
                        forge = forge,
                        baseUrl = baseHttpUrl,
                        slugParts = parts,
                        relativePath = "android/settings.gradle.kts",
                        token = token
                    ) ?: fetchRepoRawFileText(
                        okHttpClient = okHttpClient,
                        forge = forge,
                        baseUrl = baseHttpUrl,
                        slugParts = parts,
                        relativePath = "android/settings.gradle",
                        token = token
                    )
                    if (!androidSettingsText.isNullOrBlank()) {
                        val androidModules = extractGradleModulePaths(androidSettingsText)
                            .map { "android/${it.trim('/')}" }
                            .filterNot { it in probedModules }
                            .take(4)
                        for (moduleDir in androidModules) {
                            probedModules.add(moduleDir)
                            detectedPkg = probeGradleModuleFiles(
                                okHttpClient = okHttpClient,
                                forge = forge,
                                baseUrl = baseHttpUrl,
                                slugParts = parts,
                                moduleDir = moduleDir,
                                token = token
                            )
                            if (detectedPkg != null) break
                        }
                    }
                }
                if (detectedPkg == null) {
                    val fallbackModules = listOf("android/app", "composeApp", "androidApp", "mobile", "")
                        .filterNot { it in probedModules }
                    for (moduleDir in fallbackModules) {
                        probedModules.add(moduleDir)
                        detectedPkg = probeGradleModuleFiles(
                            okHttpClient = okHttpClient,
                            forge = forge,
                            baseUrl = baseHttpUrl,
                            slugParts = parts,
                            moduleDir = moduleDir,
                            token = token
                        )
                        if (detectedPkg != null) break
                    }
                }
            }

            if (detectPackageId && detectedPkg == null && !releaseProbe.firstApkDownloadUrl.isNullOrBlank()) {
                // Stage 3: Bounded zero-token HTTP-Range ZIP + binary AXML AndroidManifest.xml reader
                detectedPkg = ApkManifestRangeReader.readPackageIdFromRemoteApk(
                    okHttpClient = okHttpClient,
                    apkUrl = releaseProbe.firstApkDownloadUrl,
                    allowLoopbackForTest = allowLoopback
                )
            }

            ApkProbeResult(
                hasApkRelease = releaseProbe.hasApk,
                detectedPackageId = detectedPkg,
                latestTag = releaseProbe.latestTag
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            ApkProbeResult(hasApkRelease = false)
        }
    }

    private fun probeGradleModuleFiles(
        okHttpClient: OkHttpClient,
        forge: StarredForge,
        baseUrl: HttpUrl,
        slugParts: List<String>,
        moduleDir: String,
        token: String
    ): String? {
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
        for (relPath in relPaths) {
            val text = fetchRepoRawFileText(
                okHttpClient = okHttpClient,
                forge = forge,
                baseUrl = baseUrl,
                slugParts = slugParts,
                relativePath = relPath,
                token = token
            )
            if (!text.isNullOrBlank()) {
                val found = extractPackageIdFromSourceText(text)
                if (found != null) return found
            }
        }
        return null
    }

    internal fun extractGradleModulePaths(settingsText: String): List<String> {
        if (settingsText.isBlank()) return emptyList()
        val seen = LinkedHashSet<String>()
        SETTINGS_INCLUDE_QUOTED_REGEX.findAll(settingsText).forEach { match ->
            val raw = match.groupValues[1].trim()
            val segments = raw.trimStart(':')
                .split(':')
                .filter { it.isNotBlank() && it != "." && it != ".." && !it.contains('/') && !it.contains('\\') }
            if (segments.isNotEmpty() && segments.size <= 6) {
                val path = segments.joinToString("/")
                if (path.length <= 128) seen.add(path)
            }
        }
        return seen.sortedByDescending { path ->
            val lower = path.lowercase(Locale.ROOT)
            when {
                lower == "app" -> 100
                lower.endsWith("-app") || lower.endsWith("_app") || lower.endsWith("/app") -> 90
                lower.contains("android") -> 80
                lower.contains("mobile") || lower.contains("phone") || lower.contains("client") -> 70
                lower.contains("app") -> 60
                lower.contains("wear") || lower.contains("tv") -> 20
                lower.contains("test") || lower.contains("lib") || lower.contains("core") || lower.contains("common") -> 10
                else -> 40
            }
        }.take(32)
    }

    internal fun buildFDroidRepoToPackageIndex(fdroidCacheDir: File?): Map<String, List<String>> {
        if (fdroidCacheDir == null || !fdroidCacheDir.isDirectory) return emptyMap()
        val index = HashMap<String, MutableList<String>>()
        val candidateDirs = buildList {
            add(fdroidCacheDir)
            fdroidCacheDir.listFiles()?.filter { it.isDirectory }?.let { addAll(it) }
        }
        val collector: (String, String) -> Boolean = { repoKey, pkgName ->
            val list = index.getOrPut(repoKey) { mutableListOf() }
            if (pkgName !in list) list.add(pkgName)
            true
        }
        for (dir in candidateDirs) {
            val v2 = File(dir, "index-v2.json")
            if (v2.isFile && v2.length() > 0L) {
                runCatching { streamIndexV2RepoMappings(v2, collector) }
            }
            val v1 = File(dir, "index-v1.json")
            if (v1.isFile && v1.length() > 0L) {
                runCatching { streamIndexV1RepoMappings(v1, collector) }
            }
        }
        return index
    }

    internal fun lookupPackageIdInFDroidCache(
        forge: StarredForge,
        fullSlug: String,
        fdroidCacheDir: File?
    ): String? {
        if (fdroidCacheDir == null || !fdroidCacheDir.isDirectory) return null
        val targetHost = when (forge) {
            StarredForge.GITHUB -> "github.com"
            StarredForge.GITLAB -> "gitlab.com"
            StarredForge.CODEBERG -> "codeberg.org"
        }
        val cleanSlug = fullSlug.trim().trim('/').lowercase(Locale.ROOT).removeSuffix(".git")
        if (cleanSlug.isEmpty()) return null
        val targetKey = "$targetHost/$cleanSlug"

        val candidateDirs = buildList {
            add(fdroidCacheDir)
            fdroidCacheDir.listFiles()?.filter { it.isDirectory }?.let { addAll(it) }
        }
        var foundPkg: String? = null
        val matcher: (String, String) -> Boolean = { repoKey, pkgName ->
            if (repoKey == targetKey) {
                foundPkg = pkgName
                false
            } else true
        }
        for (dir in candidateDirs) {
            val v2 = File(dir, "index-v2.json")
            if (v2.isFile && v2.length() > 0L) {
                runCatching { streamIndexV2RepoMappings(v2, matcher) }
                if (foundPkg != null) return foundPkg
            }
            val v1 = File(dir, "index-v1.json")
            if (v1.isFile && v1.length() > 0L) {
                runCatching { streamIndexV1RepoMappings(v1, matcher) }
                if (foundPkg != null) return foundPkg
            }
        }
        return null
    }

    private fun normalizeSourceRepoKey(rawUrl: String?): String? {
        val clean = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val url = clean.toHttpUrlOrNull() ?: return null
        val host = url.host.lowercase(Locale.ROOT).removePrefix("www.")
        val segments = url.pathSegments.filter { it.isNotBlank() }
        if (segments.size < 2) return null
        val normalizedSegments = segments.mapIndexed { index, seg ->
            val low = seg.lowercase(Locale.ROOT)
            if (index == segments.lastIndex) low.removeSuffix(".git") else low
        }
        val repoSlug = if (host == "github.com" || host == "codeberg.org") {
            "${normalizedSegments[0]}/${normalizedSegments[1]}"
        } else {
            normalizedSegments.joinToString("/")
        }
        return "$host/$repoSlug"
    }

    private fun streamIndexV2RepoMappings(
        indexFile: File,
        onEntry: (repoKey: String, pkgName: String) -> Boolean
    ) {
        JsonReader(InputStreamReader(FileInputStream(indexFile).buffered(32_768), StandardCharsets.UTF_8)).use { reader ->
            if (reader.peek() != JsonToken.BEGIN_OBJECT) return
            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "packages" -> {
                        if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                            reader.beginObject()
                            while (reader.hasNext()) {
                                val pkgName = reader.nextName()
                                var matchedRepoKey: String? = null
                                if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                    reader.beginObject()
                                    while (reader.hasNext()) {
                                        if (reader.nextName() == "metadata" && reader.peek() == JsonToken.BEGIN_OBJECT) {
                                            reader.beginObject()
                                            while (reader.hasNext()) {
                                                if (reader.nextName() == "sourceCode" && reader.peek() == JsonToken.STRING) {
                                                    matchedRepoKey = normalizeSourceRepoKey(reader.nextString())
                                                } else {
                                                    reader.skipValue()
                                                }
                                            }
                                            reader.endObject()
                                        } else {
                                            reader.skipValue()
                                        }
                                    }
                                    reader.endObject()
                                } else {
                                    reader.skipValue()
                                }
                                if (matchedRepoKey != null && ApkIntegrityVerifier.isValidPackageName(pkgName)) {
                                    if (!onEntry(matchedRepoKey, pkgName)) return
                                }
                            }
                            reader.endObject()
                        } else {
                            reader.skipValue()
                        }
                    }
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
        }
    }

    private fun streamIndexV1RepoMappings(
        indexFile: File,
        onEntry: (repoKey: String, pkgName: String) -> Boolean
    ) {
        JsonReader(InputStreamReader(FileInputStream(indexFile).buffered(32_768), StandardCharsets.UTF_8)).use { reader ->
            if (reader.peek() != JsonToken.BEGIN_OBJECT) return
            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "apps" -> {
                        if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                            reader.beginArray()
                            while (reader.hasNext()) {
                                if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                    var pkgName = ""
                                    var sourceCode = ""
                                    reader.beginObject()
                                    while (reader.hasNext()) {
                                        when (reader.nextName()) {
                                            "packageName" -> if (reader.peek() == JsonToken.STRING) pkgName = reader.nextString() else reader.skipValue()
                                            "sourceCode" -> if (reader.peek() == JsonToken.STRING) sourceCode = reader.nextString() else reader.skipValue()
                                            else -> reader.skipValue()
                                        }
                                    }
                                    reader.endObject()
                                    val repoKey = normalizeSourceRepoKey(sourceCode)
                                    if (repoKey != null && ApkIntegrityVerifier.isValidPackageName(pkgName)) {
                                        if (!onEntry(repoKey, pkgName)) return
                                    }
                                } else {
                                    reader.skipValue()
                                }
                            }
                            reader.endArray()
                        } else {
                            reader.skipValue()
                        }
                    }
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
        }
    }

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
                    .addQueryParameter("per_page", "1")
                    .build()
            )
            StarredForge.GITLAB -> listOf(
                baseUrl.newBuilder()
                    .addPathSegments("api/v4/projects")
                    .addPathSegment(encodedGitLabProject)
                    .addPathSegment("releases")
                    .addQueryParameter("per_page", "1")
                    .build()
            )
            StarredForge.CODEBERG -> listOf(
                baseUrl.newBuilder()
                    .addPathSegments("api/v1/repos")
                    .addPathSegment(slugParts[0])
                    .addPathSegment(slugParts[1])
                    .addPathSegment("releases")
                    .addQueryParameter("limit", "1")
                    .build()
            )
        }

        val acceptHeader = if (forge == StarredForge.GITHUB) "application/vnd.github+json" else "application/json"
        for (url in candidateUrls) {
            val req = newForgeApiRequest(forge, url, token, acceptHeader)
            okHttpClient.newCall(req).execute().use { resp ->
                recordForgeHeaders(forge, resp)
                if (resp.code == 404) return@use
                if (!resp.isSuccessful) return ReleaseApkProbe(false, null, null, null)
                val body = resp.body.byteStream().use { readUtf8Bounded(it, MAX_PROBE_JSON_BYTES) }
                val el = runCatching { JsonParser.parseString(body) }.getOrNull()
                    ?: return ReleaseApkProbe(false, null, null, null)
                val relObj = when {
                    el.isJsonObject -> el.asJsonObject
                    el.isJsonArray && el.asJsonArray.size() > 0 && el.asJsonArray[0].isJsonObject ->
                        el.asJsonArray[0].asJsonObject
                    else -> null
                } ?: continue

                val tag = relObj.safeString("tag_name").takeIf { it.isNotEmpty() }
                val forgeHost = baseUrl.host.lowercase(Locale.ROOT)
                val allowLoopback = forgeHost == "localhost" || forgeHost == "127.0.0.1"
                if (forge == StarredForge.GITLAB) {
                    val links = relObj.get("assets")?.takeIf { it.isJsonObject }
                        ?.asJsonObject?.get("links")?.takeIf { it.isJsonArray }?.asJsonArray
                    val linkApks = links?.mapNotNull { linkEl ->
                        val lObj = linkEl.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                        val u = lObj.safeString("direct_asset_url").ifBlank { lObj.safeString("url") }
                        val n = lObj.safeString("name")
                        val isApk = n.endsWith(".apk", ignoreCase = true) || u.endsWith(".apk", ignoreCase = true) || APK_LINK_REGEX.containsMatchIn(u)
                        if (isApk) {
                            val safeUrl = u.takeIf { isSafeReleaseApkProbeUrl(it, forge, forgeHost, allowLoopback) }
                            (n.ifBlank { u } to safeUrl)
                        } else null
                    }.orEmpty()
                    val descApks = APK_LINK_REGEX.findAll(relObj.safeString("description")).map { link ->
                        link.value to null // Never auto-probe arbitrary domains scraped from Markdown descriptions
                    }.toList()
                    val combined = linkApks + descApks
                    val pkg = combined.firstNotNullOfOrNull { (label, _) -> extractPackageIdFromApkFilename(label) }
                    val firstUrl = linkApks.firstNotNullOfOrNull { (_, dlUrl) -> dlUrl }
                    return ReleaseApkProbe(combined.isNotEmpty(), tag, pkg, firstUrl)
                } else {
                    val assets = relObj.get("assets")?.takeIf { it.isJsonArray }?.asJsonArray
                    val apkAssets = assets?.mapNotNull { assetEl ->
                        val aObj = assetEl.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                        val name = aObj.safeString("name")
                        if (!name.endsWith(".apk", ignoreCase = true)) return@mapNotNull null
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
        }
        return ReleaseApkProbe(false, null, null, null)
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

    private fun fetchRepoRawFileText(
        okHttpClient: OkHttpClient,
        forge: StarredForge,
        baseUrl: HttpUrl,
        slugParts: List<String>,
        relativePath: String,
        token: String
    ): String? {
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
        return runCatching {
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                resp.body.byteStream().use { readUtf8Bounded(it, MAX_SOURCE_TEXT_BYTES) }
            }
        }.getOrNull()
    }

    private inline fun parseArray(
        rawJson: String,
        mapper: (com.google.gson.JsonObject) -> StarredRepoItem?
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

    private fun com.google.gson.JsonObject.safeString(member: String): String {
        val el = get(member) ?: return ""
        return if (el.isJsonPrimitive && el.asJsonPrimitive.isString) el.asString.trim() else ""
    }

    private fun com.google.gson.JsonObject.safeInt(member: String): Int {
        val el = get(member) ?: return 0
        return if (el.isJsonPrimitive && el.asJsonPrimitive.isNumber) {
            runCatching { el.asInt }.getOrDefault(0)
        } else 0
    }

    private fun com.google.gson.JsonObject.safeBoolean(member: String): Boolean {
        val el = get(member) ?: return false
        return if (el.isJsonPrimitive && el.asJsonPrimitive.isBoolean) {
            runCatching { el.asBoolean }.getOrDefault(false)
        } else false
    }

    private fun com.google.gson.JsonObject.safeStringList(member: String): List<String> {
        val el = get(member) ?: return emptyList()
        if (!el.isJsonArray) return emptyList()
        return el.asJsonArray.mapNotNull { item ->
            if (item.isJsonPrimitive && item.asJsonPrimitive.isString) {
                item.asString.trim().takeIf { it.isNotEmpty() }
            } else null
        }
    }
}
