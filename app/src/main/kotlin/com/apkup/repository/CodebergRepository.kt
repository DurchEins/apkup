package com.apkup.repository

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.apkup.BuildConfig
import com.apkup.data.repomapping.GitHubReleaseDto
import com.apkup.data.repomapping.ReleaseAssetFilter
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.CodebergSource
import com.apkup.data.ui.InstallOrigin
import com.apkup.data.ui.Link
import com.apkup.data.ui.SourceUpdateResult
import com.apkup.data.ui.isMeaningfulVersionUpgrade
import com.apkup.prefs.Prefs
import com.apkup.util.ApkIntegrityVerifier
import com.google.gson.Gson
import com.google.gson.JsonParseException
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
import java.util.Locale

/**
 * Checks Codeberg (`codeberg.org`) and self-hosted Forgejo/Gitea repositories
 * via the v1 Releases REST API (`/api/v1/repos/{owner}/{repo}/releases`).
 */
class CodebergRepository(
    private val context: Context? = null,
    private val okHttpClient: OkHttpClient,
    private val gson: Gson,
    private val prefs: Prefs,
    private val repoMappingManager: RepoMappingManager? = null,
    private val cacheDirectory: File? = null,
    private val supportedAbisProvider: () -> Array<String> = { Build.SUPPORTED_ABIS ?: emptyArray() }
) {
    companion object {
        private const val TAG = "CodebergRepository"
        private const val BATCH_NOTIFY_SIZE = 10
        private const val MAX_CONCURRENT_REQUESTS = 4
        private const val CACHE_FILE_NAME = "codeberg_etag_cache.json"
    }

    private enum class CheckStatus { SUCCESS, FAILED, SKIPPED }

    private data class AppCheckOutcome(
        val status: CheckStatus,
        val update: AppUpdate? = null,
        val failureReason: String? = null
    )

    private val releaseCache = PersistentForgeReleaseCache<List<GitHubReleaseDto>>(
        cacheFileProvider = { (cacheDirectory ?: context?.cacheDir)?.let { File(it, CACHE_FILE_NAME) } },
        gson = gson,
        valueType = object : TypeToken<List<GitHubReleaseDto>>() {}.type,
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
        val manager = repoMappingManager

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
                            val isManualCustom = manager?.hasCustomBinding(app.packageName) == true
                            val isConfiguredLanBinding =
                                isManualCustom && RepoHostValidator.isLanHostOrLocalDomain(binding.resolvedHost)
                            if (!RepoHostValidator.isAllowedRepoHost(binding.resolvedHost, allowLanHosts = isConfiguredLanBinding)) {
                                AppCheckOutcome(status = CheckStatus.SKIPPED)
                            } else {
                                try {
                                    val allowPreReleases = preReleasePolicy.shouldAllowPreReleases(app.packageName)
                                    val allowedCustomPort = binding.resolvedPort?.takeIf { isManualCustom }
                                    val releases = fetchReleases(
                                        binding = binding,
                                        allowLanHost = isConfiguredLanBinding,
                                        includePreReleases = allowPreReleases,
                                        allowCustomPort = isManualCustom
                                    )
                                    val selected = ForgeReleaseSelector.selectBestWithAssetFilter(
                                        releases = releases,
                                        preReleasePolicy = preReleasePolicy,
                                        packageName = app.packageName,
                                        includePreReleases = allowPreReleases,
                                        installedVersion = app.version,
                                        assetFilter = binding.assetFilter,
                                        assetFilterRegex = binding.assetFilterRegex,
                                        preferFossFlavor = app.installOrigin == InstallOrigin.FDROID,
                                        supportedAbis = supportedAbisProvider(),
                                        isDraft = { it.draft },
                                        isExplicitPreRelease = { it.prerelease },
                                        versionOrTag = { it.safeTagName.ifBlank { it.safeName } },
                                        assetsOf = { it.safeAssets },
                                        assetFilename = { it.safeName },
                                        isAssetValid = { asset ->
                                            isAllowedDownloadUrl(
                                                downloadUrl = asset.safeDownloadUrl,
                                                binding = binding,
                                                isConfiguredLanBinding = isConfiguredLanBinding,
                                                allowedCustomPort = allowedCustomPort
                                            )
                                        }
                                    )
                                    var builtUpdate: AppUpdate? = null
                                    if (selected != null) {
                                        val release = selected.release
                                        val bestApk = selected.apk
                                        val cleanCandidate = selected.cleanVersion
                                        val downloadUrl = bestApk.safeDownloadUrl
                                        val expectedSha256 = ApkIntegrityVerifier.normalizeSha256Hex(bestApk.digest)
                                        val candidateUpdate = AppUpdate(
                                            name = app.name,
                                            packageName = app.packageName,
                                            version = cleanCandidate,
                                            oldVersion = app.version,
                                            versionCode = maxOf(1L, app.versionCode + 1),
                                            oldVersionCode = app.versionCode,
                                            source = CodebergSource,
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
                                        if (candidateUpdate.isMeaningfulVersionUpgrade()) {
                                            builtUpdate = candidateUpdate
                                            Log.i(TAG, "Valid Codeberg update found for ${app.packageName}: v$cleanCandidate (${bestApk.safeName})")
                                        }
                                    } else if (BuildConfig.DEBUG && releases.isNotEmpty()) {
                                        Log.d(TAG, "App ${app.packageName} has no compatible newer Codeberg release")
                                    }
                                    AppCheckOutcome(status = CheckStatus.SUCCESS, update = builtUpdate)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Throwable) {
                                    Log.w(TAG, "Failed Codeberg check for ${app.packageName} (${binding.webUrl}): ${e.message}")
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
            val binding = manager?.getCompatibleBinding(app.packageName, app.signatureSha256)
            if (binding != null && binding.isCodeberg) {
                phase1Mapped.add(app to binding)
            } else {
                remainingApps.add(app)
            }
        }

        Log.i(TAG, "Checking Codeberg/Forgejo updates for ${phase1Mapped.size} mapped apps (out of ${apps.size})")
        val allOutcomes = mutableListOf<AppCheckOutcome>()
        allOutcomes.addAll(checkMappedApps(phase1Mapped))

        if (awaitHarvestReady != null) {
            awaitHarvestReady.invoke()
            val phase2Mapped = mutableListOf<Pair<AppInstalled, RepoBinding>>()
            val stillUnmapped = mutableListOf<AppInstalled>()
            for (app in remainingApps) {
                val binding = manager?.getCompatibleBinding(app.packageName, app.signatureSha256)
                if (binding != null && binding.isCodeberg) {
                    phase2Mapped.add(app to binding)
                } else {
                    stillUnmapped.add(app)
                }
            }
            if (phase2Mapped.isNotEmpty()) {
                Log.i(TAG, "Checking ${phase2Mapped.size} newly harvested Codeberg/Forgejo repo(s)")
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

        Log.i(TAG, "Found ${updates.size} Codeberg/Forgejo update(s) in ${SystemClock.elapsedRealtime() - startedAt} ms")
        emit(
            SourceUpdateResult(
                updates = updates,
                successfulRequests = if (successfulRequests == 0 && failedRequests == 0) 1 else successfulRequests,
                failedRequests = failedRequests,
                failureSummary = if (failedRequests > 0) (firstFailureReason ?: "Codeberg request failed") else null
            )
        )
        } finally {
            withContext(NonCancellable) {
                releaseCache.persistIfDirty()
            }
        }
    }.catch { error ->
        if (error is CancellationException) throw error
        Log.e(TAG, "Codeberg/Forgejo update check failed", error)
        emit(
            SourceUpdateResult(
                updates = emptyList(),
                successfulRequests = 0,
                failedRequests = 1,
                failureSummary = error.message ?: "network error"
            )
        )
    }

    private fun isAllowedDownloadUrl(
        downloadUrl: String,
        binding: RepoBinding,
        isConfiguredLanBinding: Boolean,
        allowedCustomPort: Int?
    ): Boolean {
        if (!downloadUrl.startsWith("https://", ignoreCase = true)) return false
        val downloadUri = runCatching { URI.create(downloadUrl) }.getOrNull() ?: return false
        if (downloadUri.userInfo != null) return false
        val normalizedDownloadHost = RepoHostValidator.normalizeHost(downloadUri.host)
        val normalizedBindingHost = RepoHostValidator.normalizeHost(binding.resolvedHost)
        val isAllowedDownloadHost =
            if (RepoHostValidator.isLanHostOrLocalDomain(normalizedDownloadHost)) {
                isConfiguredLanBinding && normalizedDownloadHost == normalizedBindingHost
            } else {
                RepoHostValidator.isAllowedRepoHost(normalizedDownloadHost, allowLanHosts = false)
            }
        val isAllowedDownloadPort = downloadUri.port == -1 ||
            downloadUri.port == 443 ||
            (allowedCustomPort != null &&
                downloadUri.port == allowedCustomPort &&
                normalizedDownloadHost == normalizedBindingHost)
        return isAllowedDownloadPort && isAllowedDownloadHost
    }

    internal suspend fun fetchLatestRelease(
        binding: RepoBinding,
        allowLanHost: Boolean = false,
        includePreReleases: Boolean = false,
        clientOverride: OkHttpClient? = null,
        allowCustomPort: Boolean = allowLanHost
    ): GitHubReleaseDto? {
        val releases = fetchReleases(
            binding = binding,
            allowLanHost = allowLanHost,
            includePreReleases = includePreReleases,
            clientOverride = clientOverride,
            allowCustomPort = allowCustomPort
        )
        if (releases.isEmpty()) return null
        val selected = ForgeReleaseSelector.selectBestWithAssetFilter(
            releases = releases,
            preReleasePolicy = preReleasePolicy,
            packageName = null,
            includePreReleases = includePreReleases,
            assetFilter = binding.assetFilter,
            assetFilterRegex = binding.assetFilterRegex,
            supportedAbis = supportedAbisProvider(),
            isDraft = { it.draft },
            isExplicitPreRelease = { it.prerelease },
            versionOrTag = { it.safeTagName.ifBlank { it.safeName } },
            assetsOf = { it.safeAssets },
            assetFilename = { it.safeName }
        )
        if (selected != null) return selected.release
        return ForgeReleaseSelector.selectBestAllowedRelease(
            releases = releases,
            preReleasePolicy = preReleasePolicy,
            packageName = null,
            includePreReleases = includePreReleases,
            isDraft = { it.draft },
            isExplicitPreRelease = { it.prerelease },
            versionOrTag = { it.safeTagName.ifBlank { it.safeName } }
        )
    }

    internal suspend fun fetchReleases(
        binding: RepoBinding,
        allowLanHost: Boolean = false,
        includePreReleases: Boolean = false,
        clientOverride: OkHttpClient? = null,
        allowCustomPort: Boolean = allowLanHost
    ): List<GitHubReleaseDto> = withContext(Dispatchers.IO) {
        val host = binding.resolvedHost.trim().lowercase(Locale.ROOT)
        if (!RepoHostValidator.isAllowedRepoHost(host, allowLanHosts = allowLanHost)) {
            return@withContext emptyList()
        }
        val rawParts = binding.repo.trim().trim('/').split('/').filter { it.isNotBlank() }
        if (rawParts.size != 2) return@withContext emptyList()
        val owner = rawParts[0]
        val repoName = rawParts[1].removeSuffix(".git")
        if (!RepoHostValidator.isValidRepoSlugSegments(listOf(owner, repoName))) {
            return@withContext emptyList()
        }
        val repo = "$owner/$repoName"
        val configuredPort = binding.resolvedPort?.takeIf { allowCustomPort }

        val urlBuilder = HttpUrl.Builder()
            .scheme("https")
            .host(host)
            .apply { if (configuredPort != null) port(configuredPort) }
            .addPathSegment("api")
            .addPathSegment("v1")
            .addPathSegment("repos")
            .addPathSegment(owner)
            .addPathSegment(repoName)
            .addPathSegment("releases")
            .addQueryParameter("draft", "false")
        if (!includePreReleases) {
            urlBuilder.addQueryParameter("pre-release", "false")
        }
        val url = urlBuilder
            .addQueryParameter("limit", "10")
            .build()
        releaseCache.ensureLoaded()
        val cacheKey = if (includePreReleases) "${binding.canonicalKey()}#pre" else binding.canonicalKey()
        val cached = releaseCache.get(cacheKey)

        val requestBuilder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "ApkUp")

        val rawToken = prefs.codebergToken.get().trim()
        val token = rawToken.filter { it in '!'..'~' }
        if (token.isNotBlank() && (host == "codeberg.org" || host.endsWith(".codeberg.org"))) {
            requestBuilder.header("Authorization", "token $token")
        }

        if (cached?.etag != null) {
            requestBuilder.header("If-None-Match", cached.etag)
        }

        (clientOverride ?: okHttpClient).newCall(requestBuilder.build()).execute().use { response ->
            if (response.code == 304 && cached != null) {
                return@withContext cached.value
            }
            if (response.code == 404) {
                Log.w(TAG, "Repository or releases not found for $host/$repo (HTTP 404)")
                return@withContext emptyList()
            }
            if (response.code == 401 || response.code == 403) {
                Log.w(TAG, "Codeberg/Forgejo auth or rate limit (${response.code}) for $host/$repo")
                throw IOException("HTTP ${response.code} when fetching Codeberg/Forgejo releases for $repo")
            }
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} when fetching Codeberg/Forgejo releases for $repo")
            }

            val etag = response.header("ETag")
            val listType = object : TypeToken<List<GitHubReleaseDto>>() {}.type
            val releases: List<GitHubReleaseDto> = try {
                gson.fromJson<List<GitHubReleaseDto>>(response.body.charStream(), listType)
                    ?.filterNotNull()
                    ?: throw IOException("Empty or null JSON response when fetching Codeberg/Forgejo releases for $repo")
            } catch (e: JsonParseException) {
                throw IOException("Invalid JSON response when fetching Codeberg/Forgejo releases for $repo", e)
            }

            if (releases.isNotEmpty() || etag != null) {
                releaseCache.put(cacheKey, etag, releases)
            }
            releases
        }
    }
}
