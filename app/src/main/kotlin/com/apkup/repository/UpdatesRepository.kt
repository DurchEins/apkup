package com.apkup.repository

import android.os.SystemClock
import android.util.Log
import com.apkup.BuildConfig
import com.apkup.data.ui.ApkMirrorSource
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.CachedUpdateSnapshot
import com.apkup.data.ui.CodebergSource
import com.apkup.data.ui.CustomFDroidSource
import com.apkup.data.ui.FDroidSource
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.GitLabSource
import com.apkup.data.ui.InstallOrigin
import com.apkup.data.ui.IzzyOnDroidSource
import com.apkup.data.ui.Link
import com.apkup.data.ui.PINNED_SOURCE_PRIORITY_THRESHOLD
import com.apkup.data.ui.PlaySource
import com.apkup.data.ui.SourcePriorityKeys
import com.apkup.data.ui.SourceUpdateResult
import com.apkup.data.ui.UpdateCheckResult
import com.apkup.data.ui.combineSourceResults
import com.apkup.data.ui.getPackageNames
import com.apkup.data.ui.isMeaningfulVersionUpgrade
import com.apkup.data.ui.isWatchedApp
import com.apkup.data.ui.toAppUpdate
import com.apkup.data.ui.toCachedDto
import com.apkup.prefs.Prefs
import com.apkup.util.AppJournal
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class UpdatesRepository(
    private val appsRepository: AppsRepository,
    private val apkMirrorRepository: ApkMirrorRepository,
    private val playRepository: PlayRepository,
    private val izzyOnDroidRepository: IzzyOnDroidRepository,
    private val gitHubRepository: GitHubRepository,
    private val gitLabRepository: GitLabRepository,
    private val prefs: Prefs,
    private val repoMappingManager: RepoMappingManager? = null,
    private val codebergRepository: CodebergRepository? = null,
    private val customFDroidReposRepository: CustomFDroidReposRepository? = null,
    private val harvestBarrierTimeoutMs: Long = DEFAULT_HARVEST_BARRIER_TIMEOUT_MS
) {

    private val preReleasePolicy = PreReleasePolicy(prefs)

    companion object {
        internal const val DEFAULT_HARVEST_BARRIER_TIMEOUT_MS = 12_000L
    }

    suspend fun getInstalledApps(): Result<List<AppInstalled>> = appsRepository.getApps()

    fun updates(installedAppsSnapshot: Result<List<AppInstalled>>? = null) = channelFlow<UpdateCheckResult<AppUpdate>> {
        val checkStartedAt = SystemClock.elapsedRealtime()
        val appLoadStartedAt = SystemClock.elapsedRealtime()
        val installedAppsResult = installedAppsSnapshot ?: appsRepository.getApps()
        val installedApps = installedAppsResult.getOrElse {
            Log.e("UpdatesRepository", "Could not read installed apps (${it.javaClass.simpleName})")
            send(UpdateCheckResult(emptyList(), successfulRequests = 0, failedRequests = 0, installedAppsFailed = true))
            return@channelFlow
        }
        val appLoadDuration = if (installedAppsSnapshot == null) {
            SystemClock.elapsedRealtime() - appLoadStartedAt
        } else null

        val appsToCheck = (
            installedApps.filter { !it.ignored && (prefs.showSystemApps.get() || !it.isSystemApp) } +
                buildWatchedAppPlaceholders(installedApps)
            )
        val installedOnlyToCheck = appsToCheck.filterNot { it.isWatchedOnly }
        val hasEnabledFDroidRepo = prefs.useIzzyOnDroid.get() && prefs.getFDroidRepos().any { it.enabled }
        val useCustomFDroid = prefs.useCustomFDroidRepos.get() && prefs.readCustomFDroidReposSafe().any { it.enabled }
        val useGitSources = prefs.useGitHub.get() || prefs.useGitLab.get() || prefs.useCodeberg.get()
        val izzyHarvestReady = if (hasEnabledFDroidRepo && useGitSources) CompletableDeferred<Unit>() else null
        val awaitHarvestReady: (suspend () -> Unit)? = if (izzyHarvestReady != null) {
            { withTimeoutOrNull(harvestBarrierTimeoutMs) { izzyHarvestReady.await() } }
        } else {
            null
        }

        val sourceChecks = mutableListOf<Pair<String, suspend (suspend (List<String>) -> Unit) -> SourceUpdateResult<AppUpdate>>>()
        if (prefs.useApkMirror.get()) {
            sourceChecks.add("APKMirror" to { onBatchSuccess -> apkMirrorRepository.updates(appsToCheck, onBatchSuccess).first() })
        }
        if (prefs.usePlay.get()) {
            sourceChecks.add("Google Play" to { onBatchSuccess ->
                val watchedPkgs = appsToCheck.filter { it.isWatchedOnly }.map { it.packageName }
                if (watchedPkgs.isNotEmpty()) onBatchSuccess(watchedPkgs)
                playRepository.updates(installedOnlyToCheck, onBatchSuccess).first()
            })
        }
        if (hasEnabledFDroidRepo) {
            sourceChecks.add("F-Droid / IzzyOnDroid" to { onBatchSuccess ->
                try {
                    izzyOnDroidRepository.updates(
                        apps = appsToCheck,
                        onBatchSuccess = onBatchSuccess,
                        onHarvestComplete = { izzyHarvestReady?.complete(Unit) }
                    ).first()
                } finally {
                    izzyHarvestReady?.complete(Unit)
                }
            })
        }
        if (useCustomFDroid && customFDroidReposRepository != null) {
            sourceChecks.add("Custom F-Droid" to { onBatchSuccess ->
                customFDroidReposRepository.updates(appsToCheck, onBatchSuccess).first()
            })
        }
        if (prefs.useGitHub.get()) {
            sourceChecks.add("GitHub" to { onBatchSuccess ->
                gitHubRepository.updates(
                    apps = appsToCheck,
                    onBatchSuccess = onBatchSuccess,
                    awaitHarvestReady = awaitHarvestReady
                ).first()
            })
        }
        if (prefs.useGitLab.get()) {
            sourceChecks.add("GitLab" to { onBatchSuccess ->
                gitLabRepository.updates(
                    apps = appsToCheck,
                    onBatchSuccess = onBatchSuccess,
                    awaitHarvestReady = awaitHarvestReady
                ).first()
            })
        }
        if (prefs.useCodeberg.get() && codebergRepository != null) {
            sourceChecks.add("Codeberg" to { onBatchSuccess ->
                codebergRepository.updates(
                    apps = appsToCheck,
                    onBatchSuccess = onBatchSuccess,
                    awaitHarvestReady = awaitHarvestReady
                ).first()
            })
        }

        val activeSourceLabels = sourceChecks.joinToString(", ") { it.first }
        if (BuildConfig.DEBUG) {
            Log.d("UpdatesRepository", "Starting update check across active sources ($activeSourceLabels) for ${appsToCheck.size} apps")
        }
        AppJournal.record("Updates", "Started update check (${appsToCheck.size} apps, sources: $activeSourceLabels)")
        val completedSourceCount = runSourceChecks(
            appsToCheck = appsToCheck,
            sourceChecks = sourceChecks,
            emit = { send(it) }
        )
        if (BuildConfig.DEBUG) {
            Log.d(
                "UpdatesRepository",
                "Update check completed: ${installedApps.size} installed app(s), " +
                    "$completedSourceCount source(s), app scan ${appLoadDuration?.let { "$it ms" } ?: "shared"}, " +
                    "total ${SystemClock.elapsedRealtime() - checkStartedAt} ms"
            )
        }
    }.flowOn(Dispatchers.IO)

    internal suspend fun runSourceChecks(
        appsToCheck: List<AppInstalled>,
        sourceChecks: List<Pair<String, suspend (suspend (List<String>) -> Unit) -> SourceUpdateResult<AppUpdate>>>,
        emit: suspend (UpdateCheckResult<AppUpdate>) -> Unit,
        onSnapshotRecomputed: () -> Unit = {}
    ): Int {
        if (sourceChecks.isEmpty()) {
            val emptyResult = UpdateCheckResult<AppUpdate>(emptyList(), successfulRequests = 0, failedRequests = 0)
            saveSnapshotToCache(emptyResult)
            emit(emptyResult)
            return 0
        }

        val sourceResults = mutableListOf<SourceUpdateResult<AppUpdate>>()
        coroutineScope {
            val packageNames = appsToCheck.getPackageNames()
            val progressTracker = UpdateCheckProgressTracker(packageNames, sourceChecks.map { it.first })
            val totalApps = progressTracker.totalApps
            val totalAppsOrNull = totalApps.takeIf { it > 0 }

            // Scan-invariant lookup structures computed once per scan instead of per emission.
            val pinnedSources = prefs.readPinnedAppSourcesSafe()
            val normalizedPriorityOrder = SourcePriorityKeys.normalizeOrder(prefs.readSourcePriorityOrderSafe())
            val normalizedPriorityScores = buildSourcePriorityScoreMap(normalizedPriorityOrder)
            val appsByPackage = appsToCheck.associateBy { it.packageName }
            val watchedByPkg = prefs.readWatchedAppsSafe().associateBy { it.packageName }
            val prioritySelector: (AppUpdate) -> Int = { candidate ->
                computeUpdateSourcePriority(
                    update = candidate,
                    repoMappingManager = repoMappingManager,
                    pinnedSources = pinnedSources,
                    sourcePriorityOrder = normalizedPriorityOrder,
                    preNormalizedPriorityScores = normalizedPriorityScores
                )
            }

            fun filterSourceResult(sourceResult: SourceUpdateResult<AppUpdate>): SourceUpdateResult<AppUpdate> {
                if (sourceResult.updates.isEmpty()) return sourceResult
                val filteredUpdates = sourceResult.updates.filter { candidate ->
                    if (!candidate.isMeaningfulVersionUpgrade()) return@filter false
                    if (!preReleasePolicy.isCandidateAllowed(candidate.packageName, candidate.version)) {
                        return@filter false
                    }
                    if (candidate.oldVersionCode < 0L) {
                        val watchedEntry = watchedByPkg[candidate.packageName]
                        if (watchedEntry != null && !watchedEntry.isCandidateUnseen(candidate.version, candidate.versionCode)) {
                            return@filter false
                        }
                    }
                    true
                }
                return if (filteredUpdates.size == sourceResult.updates.size) {
                    sourceResult
                } else {
                    sourceResult.copy(updates = filteredUpdates)
                }
            }

            fun computeCombinedSnapshot(): UpdateCheckResult<AppUpdate> {
                onSnapshotRecomputed()
                val combined = combineSourceResults(
                    sourceResults,
                    packageName = AppUpdate::packageName,
                    versionCode = AppUpdate::versionCode,
                    sourcePriority = prioritySelector
                )
                val enrichedUpdates = enrichWithSourceAlternatives(
                    primaryUpdates = combined.updates,
                    allCandidates = sourceResults.flatMap { it.updates },
                    sourcePriority = prioritySelector
                ).map { update ->
                    val installed = appsByPackage[update.packageName]
                    val shortHash = installed?.shortSha256.orEmpty()
                    val resolvedShortSha = if (shortHash.isNotEmpty() && update.installedShortSha256.isEmpty()) {
                        shortHash
                    } else {
                        update.installedShortSha256
                    }
                    val resolvedCanUninstall = resolveUpdateCanUninstall(update, installed)
                    val resolvedHasLauncherIntent = resolveUpdateHasLauncherIntent(update, installed)
                    val enrichedAlternatives = if (update.alternativeUpdates.isEmpty()) {
                        update.alternativeUpdates
                    } else {
                        update.alternativeUpdates.map { alt ->
                            alt.copy(
                                canUninstall = resolveUpdateCanUninstall(alt, installed),
                                hasLauncherIntent = resolveUpdateHasLauncherIntent(alt, installed)
                            )
                        }
                    }
                    if (
                        resolvedShortSha != update.installedShortSha256 ||
                        resolvedCanUninstall != update.canUninstall ||
                        resolvedHasLauncherIntent != update.hasLauncherIntent ||
                        enrichedAlternatives != update.alternativeUpdates
                    ) {
                        update.copy(
                            installedShortSha256 = resolvedShortSha,
                            canUninstall = resolvedCanUninstall,
                            hasLauncherIntent = resolvedHasLauncherIntent,
                            alternativeUpdates = enrichedAlternatives
                        )
                    } else {
                        update
                    }
                }
                return combined.copy(updates = enrichedUpdates)
            }

            val emitMutex = Mutex()
            val initialVisibleChecked = visibleCheckedApps(progressTracker.checkedApps(), totalApps, isChecking = true)
            val initialActiveSource = progressTracker.activeSourceName()
            val initialSnapshot = computeCombinedSnapshot()
            var lastCombinedUpdates: List<AppUpdate> = initialSnapshot.updates
            var totalSuccessfulRequests = 0
            var totalFailedRequests = 0
            val accumulatedSourceErrors = LinkedHashMap<String, String>()
            var latestSourceSnapshot = initialSnapshot.copy(
                isChecking = true,
                checkedApps = initialVisibleChecked,
                totalApps = totalAppsOrNull,
                activeSourceName = initialActiveSource
            )
            var lastEmittedVisibleCheckedApps: Int? = if (totalApps > 0) initialVisibleChecked else null
            var lastEmittedActiveSourceName: String? = if (totalApps > 0) initialActiveSource else null
            var scanFinished = false

            if (totalApps > 0) {
                emit(latestSourceSnapshot)
            }

            val pending = sourceChecks.map { (sourceName, check) ->
                async {
                    val sourceStartedAt = SystemClock.elapsedRealtime()
                    val result = captureUpdateSourceCheck({
                        check { batch ->
                            progressTracker.markBatchSucceeded(sourceName, batch)
                            emitMutex.withLock {
                                if (scanFinished) return@withLock
                                val visibleChecked = visibleCheckedApps(
                                    checkedApps = progressTracker.checkedApps(),
                                    totalApps = totalApps,
                                    isChecking = true
                                )
                                val activeSource = progressTracker.activeSourceName()
                                if (
                                    visibleChecked == lastEmittedVisibleCheckedApps &&
                                    activeSource == lastEmittedActiveSourceName
                                ) {
                                    return@withLock
                                }
                                lastEmittedVisibleCheckedApps = visibleChecked
                                lastEmittedActiveSourceName = activeSource
                                val progressSnapshot = latestSourceSnapshot.copy(
                                    isChecking = true,
                                    checkedApps = visibleChecked,
                                    totalApps = totalAppsOrNull,
                                    activeSourceName = activeSource
                                )
                                emit(progressSnapshot)
                            }
                        }
                    }) { exception ->
                        val failure = when (exception) {
                            is java.net.SocketTimeoutException -> "timeout"
                            is retrofit2.HttpException -> "HTTP ${exception.code()}"
                            is java.io.IOException -> "network error"
                            else -> "processing error (${exception.javaClass.simpleName})"
                        }
                        Log.w("UpdatesRepository", "$sourceName update source failed: $failure")
                        AppJournal.record("Updates", "$sourceName failed: $failure")
                    }.copy(sourceName = sourceName)
                    result.failureSummary?.let { failure ->
                        AppJournal.record("Updates", "$sourceName failure details: $failure")
                    }
                    val elapsedMs = SystemClock.elapsedRealtime() - sourceStartedAt
                    val uniqueUpdateCount = countUniqueUpdatePackages(result.updates)
                    recordSourceHealthOutcome(sourceName, result, elapsedMs)
                    if (BuildConfig.DEBUG) {
                        Log.d(
                            "UpdatesRepository",
                            "$sourceName completed: ${result.successfulRequests} request(s) succeeded, " +
                                "${result.failedRequests} failed, $uniqueUpdateCount update(s) returned in " +
                                "$elapsedMs ms"
                        )
                    }
                    AppJournal.record(
                        "Updates",
                        "$sourceName finished: ok=${result.successfulRequests}, fail=${result.failedRequests}, updates=$uniqueUpdateCount (${elapsedMs}ms)"
                    )
                    sourceName to result
                }
            }.toMutableList()

            while (pending.isNotEmpty()) {
                val (completed, result) = awaitNextCompleted(pending)
                pending.remove(completed)
                progressTracker.markSourceFinished(result.first)
                val filteredResult = filterSourceResult(result.second)
                sourceResults += filteredResult
                totalSuccessfulRequests += filteredResult.successfulRequests
                totalFailedRequests += filteredResult.failedRequests
                if (
                    filteredResult.sourceName.isNotBlank() &&
                    (filteredResult.failedRequests > 0 || !filteredResult.failureSummary.isNullOrBlank())
                ) {
                    accumulatedSourceErrors[filteredResult.sourceName] =
                        filteredResult.failureSummary?.takeIf { it.isNotBlank() } ?: "request failed"
                }
                val isStillChecking = pending.isNotEmpty()
                // Heavy snapshot recomputation runs outside emitMutex so parallel batch callbacks are never blocked.
                // Skip full recomputation when the completed source contributed no valid updates, keeping
                // lastCombinedUpdates' reference intact so UpdatesViewModel.setSuccess() can take its fast-path.
                val recomputedBase = if (filteredResult.updates.isNotEmpty()) {
                    computeCombinedSnapshot().also { snapshot ->
                        lastCombinedUpdates = snapshot.updates
                    }
                } else {
                    UpdateCheckResult(
                        updates = lastCombinedUpdates,
                        successfulRequests = totalSuccessfulRequests,
                        failedRequests = totalFailedRequests,
                        sourceErrors = if (accumulatedSourceErrors.isEmpty()) {
                            emptyMap()
                        } else {
                            accumulatedSourceErrors.toMap()
                        }
                    )
                }
                if (!isStillChecking) {
                    val finalVisibleChecked = visibleCheckedApps(
                        checkedApps = progressTracker.checkedApps(),
                        totalApps = totalApps,
                        isChecking = false
                    )
                    val finalResult = recomputedBase.copy(
                        isChecking = false,
                        checkedApps = finalVisibleChecked,
                        totalApps = totalAppsOrNull,
                        activeSourceName = null
                    )
                    if (!finalResult.isCompleteFailure) {
                        saveSnapshotToCache(finalResult)
                    }
                    emitMutex.withLock {
                        latestSourceSnapshot = finalResult
                        lastEmittedVisibleCheckedApps = finalVisibleChecked
                        lastEmittedActiveSourceName = null
                        scanFinished = true
                        emit(finalResult)
                    }
                } else {
                    emitMutex.withLock {
                        val visibleChecked = visibleCheckedApps(
                            checkedApps = progressTracker.checkedApps(),
                            totalApps = totalApps,
                            isChecking = true
                        )
                        val activeSource = progressTracker.activeSourceName()
                        val nextResult = recomputedBase.copy(
                            isChecking = true,
                            checkedApps = visibleChecked,
                            totalApps = totalAppsOrNull,
                            activeSourceName = activeSource
                        )
                        latestSourceSnapshot = nextResult
                        lastEmittedVisibleCheckedApps = visibleChecked
                        lastEmittedActiveSourceName = activeSource
                        emit(nextResult)
                    }
                }
            }
        }
        return sourceResults.size
    }

    internal fun saveSnapshotToCache(
        result: UpdateCheckResult<AppUpdate>,
        timestampMillis: Long = System.currentTimeMillis()
    ) {
        runCatching {
            val snapshot = CachedUpdateSnapshot(
                timestampMillis = timestampMillis,
                updates = result.updates.map { it.toCachedDto() },
                hasSourceErrors = result.hasFailures,
                sourceErrors = result.sourceErrors,
                totalApps = result.totalApps
            )
            prefs.writeCachedSnapshot(snapshot)
        }.onFailure {
            Log.w("UpdatesRepository", "Could not persist update cache snapshot (${it.javaClass.simpleName})")
        }
    }

    internal fun restoreCachedResult(
        installedApps: List<AppInstalled>? = null
    ): Pair<Long, UpdateCheckResult<AppUpdate>>? {
        val snapshot = prefs.readCachedSnapshotSafe()
        if (snapshot.timestampMillis <= 0L) return null
        val installedByPackage = installedApps?.associateBy { it.packageName }
        val watchedByPackage = if (installedApps == null) {
            emptyMap()
        } else {
            buildWatchedAppPlaceholders(installedApps).associateBy { it.packageName }
        }
        val watchedEntriesByPkg = prefs.readWatchedAppsSafe().associateBy { it.packageName }
        val pinnedSources = prefs.readPinnedAppSourcesSafe()
        val priorityOrder = prefs.readSourcePriorityOrderSafe()
        val prioritySelector: (AppUpdate) -> Int = { candidate ->
            computeUpdateSourcePriority(candidate, repoMappingManager, pinnedSources, priorityOrder)
        }
        val primaryComparator = compareByDescending<AppUpdate> {
            prioritySelector(it) >= PINNED_SOURCE_PRIORITY_THRESHOLD
        }
            .thenByDescending { it.versionCode }
            .thenByDescending { prioritySelector(it) }
            .thenBy { it.source.name }
        val alternativeComparator = compareByDescending<AppUpdate> { prioritySelector(it) }
            .thenByDescending { it.versionCode }
            .thenBy { it.source.name }

        fun isWatchedCandidateEligible(candidate: AppUpdate): Boolean {
            if (candidate.oldVersionCode >= 0L) return true
            val watchedEntry = watchedEntriesByPkg[candidate.packageName] ?: return false
            return watchedEntry.isCandidateUnseen(candidate.version, candidate.versionCode)
        }

        fun mergeAndSelectPrimary(eligiblePool: List<AppUpdate>): AppUpdate? {
            if (eligiblePool.isEmpty()) return null
            val distinctBySource = eligiblePool
                .groupBy { it.source.name }
                .values
                .map { sameSource -> sameSource.maxByOrNull { it.versionCode }!! }
            val winner = distinctBySource.sortedWith(primaryComparator).firstOrNull() ?: return null
            val sortedAlternatives = if (distinctBySource.size > 1) {
                distinctBySource.sortedWith(alternativeComparator)
            } else {
                emptyList()
            }
            return winner.copy(alternativeUpdates = sortedAlternatives)
        }

        val showSystemApps = prefs.showSystemApps.get()
        val restoredUpdates = snapshot.updates
            .orEmpty()
            .map { dto ->
                dto.toAppUpdate { pkg, vCode, offer ->
                    playRepository.getInstallFilesForPackage(pkg, vCode, offer)
                }
            }
            .mapNotNull { update ->
                if (installedByPackage == null) {
                    val primaryClean = update.copy(alternativeUpdates = emptyList())
                    val eligiblePool = buildList {
                        if (preReleasePolicy.isCandidateAllowed(primaryClean.packageName, primaryClean.version) &&
                            primaryClean.isMeaningfulVersionUpgrade() &&
                            isWatchedCandidateEligible(primaryClean)
                        ) {
                            add(primaryClean)
                        }
                        for (alt in update.alternativeUpdates) {
                            val altClean = alt.copy(alternativeUpdates = emptyList())
                            if (preReleasePolicy.isCandidateAllowed(altClean.packageName, altClean.version) &&
                                altClean.isMeaningfulVersionUpgrade() &&
                                isWatchedCandidateEligible(altClean)
                            ) {
                                add(altClean)
                            }
                        }
                    }
                    mergeAndSelectPrimary(eligiblePool)
                } else {
                    val installed = installedByPackage[update.packageName]
                        ?: watchedByPackage[update.packageName]
                        ?: return@mapNotNull null
                    if (installed.ignored) return@mapNotNull null
                    if (!showSystemApps && !installed.isWatchedOnly && installed.isSystemApp) {
                        return@mapNotNull null
                    }
                    fun refreshCandidate(candidate: AppUpdate): AppUpdate {
                        val refreshed = candidate.copy(
                            name = installed.name.ifBlank { candidate.name },
                            oldVersion = installed.version,
                            oldVersionCode = installed.versionCode,
                            installOrigin = installed.installOrigin,
                            installerPackageName = installed.installerPackageName,
                            alternativeUpdates = emptyList()
                        )
                        return refreshed.copy(
                            canUninstall = resolveUpdateCanUninstall(refreshed, installed),
                            hasLauncherIntent = resolveUpdateHasLauncherIntent(refreshed, installed)
                        )
                    }
                    fun isEligibleForInstalled(candidate: AppUpdate): Boolean =
                        preReleasePolicy.isCandidateAllowed(candidate.packageName, candidate.version) &&
                            isCachedSourceCompatible(candidate, installed) &&
                            candidate.isMeaningfulVersionUpgrade() &&
                            isWatchedCandidateEligible(candidate)

                    val eligiblePool = buildList {
                        val primaryRefreshed = refreshCandidate(update)
                        if (isEligibleForInstalled(primaryRefreshed)) {
                            add(primaryRefreshed)
                        }
                        for (alt in update.alternativeUpdates) {
                            val altRefreshed = refreshCandidate(alt)
                            if (isEligibleForInstalled(altRefreshed)) {
                                add(altRefreshed)
                            }
                        }
                    }
                    mergeAndSelectPrimary(eligiblePool)
                }
            }
        val checkResult = UpdateCheckResult(
            updates = restoredUpdates,
            successfulRequests = 1,
            failedRequests = if (snapshot.hasSourceErrors) 1 else 0,
            isChecking = false,
            checkedApps = snapshot.totalApps,
            totalApps = snapshot.totalApps,
            sourceErrors = snapshot.sourceErrors.orEmpty()
        )
        return snapshot.timestampMillis to checkResult
    }

    internal suspend fun enrichUpdatesWithCapabilities(
        updates: List<AppUpdate>
    ): List<AppUpdate> = withContext(Dispatchers.IO) {
        if (updates.isEmpty()) return@withContext updates
        val packageNames = buildSet {
            for (update in updates) {
                if (!update.isWatchedApp()) add(update.packageName)
                for (alt in update.alternativeUpdates) {
                    if (!alt.isWatchedApp()) add(alt.packageName)
                }
            }
        }
        val capabilitiesByPackage = appsRepository.resolvePackageCapabilities(packageNames)
        updates.map { update ->
            val cap = capabilitiesByPackage[update.packageName]
            val resolvedCanUninstall = !update.isWatchedApp() &&
                update.installOrigin != InstallOrigin.SYSTEM &&
                (cap?.canUninstall == true)
            val resolvedHasLauncherIntent = !update.isWatchedApp() && (cap?.hasLauncherIntent == true)
            val enrichedAlternatives = if (update.alternativeUpdates.isEmpty()) {
                update.alternativeUpdates
            } else {
                update.alternativeUpdates.map { alt ->
                    val altCap = capabilitiesByPackage[alt.packageName]
                    alt.copy(
                        canUninstall = !alt.isWatchedApp() &&
                            alt.installOrigin != InstallOrigin.SYSTEM &&
                            (altCap?.canUninstall == true),
                        hasLauncherIntent = !alt.isWatchedApp() && (altCap?.hasLauncherIntent == true)
                    )
                }
            }
            if (
                resolvedCanUninstall != update.canUninstall ||
                resolvedHasLauncherIntent != update.hasLauncherIntent ||
                enrichedAlternatives != update.alternativeUpdates
            ) {
                update.copy(
                    canUninstall = resolvedCanUninstall,
                    hasLauncherIntent = resolvedHasLauncherIntent,
                    alternativeUpdates = enrichedAlternatives
                )
            } else {
                update
            }
        }
    }

    private fun buildWatchedAppPlaceholders(installedApps: List<AppInstalled>): List<AppInstalled> {
        val installedPackages = installedApps.mapTo(HashSet()) { it.packageName }
        return prefs.readWatchedAppsSafe()
            .filter { entry -> entry.packageName.isNotBlank() && entry.packageName !in installedPackages }
            .map { entry ->
                AppInstalled(
                    name = entry.appName.ifBlank { entry.packageName },
                    packageName = entry.packageName,
                    version = "",
                    versionCode = -1L,
                    signatureSha256 = "",
                    isWatchedOnly = true
                )
            }
    }

    private fun isCachedSourceCompatible(candidate: AppUpdate, installed: AppInstalled): Boolean {
        if (candidate.source != GitHubSource && candidate.source != GitLabSource && candidate.source != CodebergSource) {
            return true
        }
        val manager = repoMappingManager ?: return true
        val binding = (candidate.link as? Link.Url)?.link?.let { manager.parseRepoUrl(it) }
            ?: manager.getBinding(installed.packageName)
            ?: return true
        return !manager.isSignatureIncompatible(installed.packageName, binding, installed.signatureSha256)
    }
}

internal fun resolveUpdateCanUninstall(update: AppUpdate, installed: AppInstalled?): Boolean {
    if (update.isWatchedApp()) return false
    if (update.installOrigin == InstallOrigin.SYSTEM) return false
    if (installed == null || installed.isWatchedOnly || installed.isSystemApp) return false
    return installed.canUninstall
}

internal fun resolveUpdateHasLauncherIntent(update: AppUpdate, installed: AppInstalled?): Boolean {
    if (update.isWatchedApp()) return false
    if (installed == null || installed.isWatchedOnly) return false
    return installed.hasLauncherIntent
}

/**
 * Source deduplication priority (P-15):
 * 1. Explicit per-app pinned source (with fallback if unavailable) -> 200
 * 2. Explicit user custom repo binding (GitHub/GitLab/Codeberg) -> 100
 * 3. Matching installOrigin (Play->Play, F-Droid->F-Droid/Izzy, APKMirror->APKMirror, Sideload->GitHub/Codeberg/GitLab) -> 84..90
 * 4. Configurable global source priority order (default: Play > GitHub > Codeberg > F-Droid/Izzy > CustomFDroid > GitLab > APKMirror) -> 0..6
 */
internal fun computeUpdateSourcePriority(
    update: AppUpdate,
    repoMappingManager: RepoMappingManager? = null,
    pinnedSources: Map<String, String> = emptyMap(),
    sourcePriorityOrder: List<String> = SourcePriorityKeys.DEFAULT_ORDER,
    preNormalizedPriorityScores: Map<String, Int>? = null
): Int {
    val pinnedKey = pinnedSources[update.packageName]
    if (pinnedKey != null && pinnedKey == SourcePriorityKeys.fromSource(update.source)) {
        return 200
    }

    val customBinding = repoMappingManager?.getCustomBinding(update.packageName)
    if (customBinding != null) {
        val matchesCustomType = (customBinding.isGitHub && update.source == GitHubSource) ||
            (customBinding.isGitLab && update.source == GitLabSource) ||
            (customBinding.isCodeberg && update.source == CodebergSource)
        if (matchesCustomType) return 100
    }

    val isFDroidFamily = update.source == IzzyOnDroidSource ||
        update.source == FDroidSource ||
        update.source == CustomFDroidSource ||
        (update.source != PlaySource && update.source != GitHubSource && update.source != GitLabSource && update.source != CodebergSource && update.source != ApkMirrorSource)

    when (update.installOrigin) {
        InstallOrigin.PLAY_STORE -> if (update.source == PlaySource) return 90
        InstallOrigin.FDROID -> if (isFDroidFamily) return 90
        InstallOrigin.APKMIRROR -> if (update.source == ApkMirrorSource) return 90
        InstallOrigin.SIDELOAD -> {
            if (update.source == GitHubSource) return 86
            if (update.source == CodebergSource) return 85
            if (update.source == GitLabSource) return 85
            if (isFDroidFamily) return 84
        }
        else -> Unit
    }

    if (preNormalizedPriorityScores != null) {
        return preNormalizedPriorityScores[SourcePriorityKeys.fromSource(update.source)] ?: 2
    }
    return defaultSourcePriority(update, sourcePriorityOrder)
}

internal fun buildSourcePriorityScoreMap(
    normalizedPriorityOrder: List<String>
): Map<String, Int> = buildMap(normalizedPriorityOrder.size) {
    normalizedPriorityOrder.forEachIndexed { index, key ->
        put(key, normalizedPriorityOrder.size - 1 - index)
    }
}

internal fun defaultSourcePriority(
    update: AppUpdate,
    sourcePriorityOrder: List<String> = SourcePriorityKeys.DEFAULT_ORDER
): Int {
    val normalized = SourcePriorityKeys.normalizeOrder(sourcePriorityOrder)
    val key = SourcePriorityKeys.fromSource(update.source)
    val index = normalized.indexOf(key)
    return if (index >= 0) (normalized.size - 1 - index) else 2
}

internal fun enrichWithSourceAlternatives(
    primaryUpdates: List<AppUpdate>,
    allCandidates: List<AppUpdate>,
    sourcePriority: (AppUpdate) -> Int = ::defaultSourcePriority
): List<AppUpdate> {
    if (primaryUpdates.isEmpty()) return emptyList()
    val candidatesByPackage = allCandidates
        .filter { it.isMeaningfulVersionUpgrade() }
        .groupBy { it.packageName }

    return primaryUpdates.map { primary ->
        val distinctSources = candidatesByPackage[primary.packageName]
            .orEmpty()
            .groupBy { it.source.name }
            .values
            .map { sameSourceCandidates ->
                sameSourceCandidates.maxByOrNull { it.versionCode }!!
            }
            .sortedWith(
                compareByDescending<AppUpdate> { sourcePriority(it) }
                    .thenByDescending { it.versionCode }
                    .thenBy { it.source.name }
            )
        if (distinctSources.size > 1) {
            primary.copy(alternativeUpdates = distinctSources)
        } else {
            primary
        }
    }
}

internal fun countUniqueUpdatePackages(updates: List<*>): Int {
    if (updates.isEmpty()) return 0
    val seenPackages = HashSet<String>(updates.size)
    var nonAppUpdates = 0
    for (item in updates) {
        if (item is AppUpdate) {
            seenPackages.add(item.packageName)
        } else {
            nonAppUpdates++
        }
    }
    return seenPackages.size + nonAppUpdates
}

internal fun recordSourceHealthOutcome(
    sourceName: String,
    result: SourceUpdateResult<*>,
    elapsedMs: Long,
    nowMillis: Long = System.currentTimeMillis()
) {
    if (result.failureSummary == null &&
        result.failedRequests == 0 &&
        result.successfulRequests == 0 &&
        result.updates.isEmpty()
    ) {
        return
    }
    if (result.failureSummary != null || result.failedRequests > 0) {
        val errorMessage = result.failureSummary?.takeIf { it.isNotBlank() }
            ?: "${result.failedRequests} request(s) failed"
        com.apkup.util.SourceHealthTracker.recordError(
            sourceName = sourceName,
            message = errorMessage,
            nowMillis = nowMillis
        )
    } else {
        com.apkup.util.SourceHealthTracker.recordSuccess(
            sourceName = sourceName,
            foundUpdates = countUniqueUpdatePackages(result.updates),
            durationMillis = elapsedMs,
            nowMillis = nowMillis
        )
    }
}

internal suspend fun <T> awaitNextCompleted(
    pending: Collection<Deferred<T>>
): Pair<Deferred<T>, T> = select {
    pending.forEach { deferred ->
        deferred.onAwait { result -> deferred to result }
    }
}
