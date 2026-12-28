package com.apkup.worker

import android.app.Notification
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import com.apkup.R
import com.apkup.data.snack.TextSnack
import com.apkup.data.ui.ApkMirrorSource
import com.apkup.data.ui.AppInstallProgress
import com.apkup.data.ui.AppInstallStatus
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.CodebergSource
import com.apkup.data.ui.CustomFDroidSource
import com.apkup.data.ui.FDroidSource
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.GitLabSource
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.IzzyOnDroidSource
import com.apkup.data.ui.Link
import com.apkup.data.ui.PlaySource
import com.apkup.data.ui.Source
import com.apkup.data.ui.TrackedUpdateFailure
import com.apkup.data.ui.UpdateFailure
import com.apkup.data.ui.UpdateInstallMode
import com.apkup.data.ui.classifyThrowableFailureReason
import com.apkup.data.ui.resolveFailureGuidanceRes
import com.apkup.data.ui.selectNonApkMirrorDirectAlternative
import com.apkup.prefs.Prefs
import com.apkup.repository.ApkMirrorResolutionResult
import com.apkup.repository.ApkMirrorResolver
import com.apkup.repository.RepoMappingManager
import com.apkup.service.DownloadTaskState
import com.apkup.util.ApkExportResult
import com.apkup.util.ApkIntegrityException
import com.apkup.util.ApkIntegrityVerifier
import com.apkup.util.ApkSignatureCheckResult
import com.apkup.util.ApkSignatureVerifier
import com.apkup.util.ApkmExtractionException
import com.apkup.util.ApkmExtractor
import com.apkup.util.AppJournal
import com.apkup.util.AppLifecycleTracker
import com.apkup.util.BatchProgressCalculator
import com.apkup.util.BatchProgressSummary
import com.apkup.util.DownloadNotificationManager
import com.apkup.util.DownloadStorageManager
import com.apkup.util.Downloader
import com.apkup.util.InstallLog
import com.apkup.util.InstallPart
import com.apkup.util.PlayIntegrityProtectionDetector
import com.apkup.util.SessionInstaller
import com.apkup.util.SnackBar
import com.apkup.util.Stringer
import com.apkup.util.buildUpdateHistoryEntry
import com.apkup.util.openUrl
import com.aurora.gplayapi.model.AppFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

private class ApkMirrorChallengeFallbackException(val fallbackUrl: String) :
    IOException("APKMirror interactive challenge required")

private class ApkMirrorDirectResolutionException(val fallbackUrl: String, message: String) :
    IOException(message)

private class OfflineDownloadException(message: String) :
    IOException(message)

/**
 * Coalesces high-frequency 8-KiB download chunk callbacks so UI/notification flows only emit on:
 * initial tick, >= [minIntervalMs] elapsed, >= [minPercentDelta]% progress jump, total discovery,
 * or terminal completion (`currentBytes >= totalBytes`).
 */
internal class ProgressEmissionThrottler(
    private val minIntervalMs: Long = 150L,
    private val minPercentDelta: Int = 2,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L }
) {
    private var hasEmitted = false
    private var lastEmittedAtMs = 0L
    private var lastEmittedBytes = -1L
    private var lastEmittedTotal = -1L
    private var lastEmittedPercent = -1

    @Synchronized
    fun shouldEmit(currentBytes: Long, totalBytes: Long): Boolean {
        val now = clockMs()
        val safeCurrent = currentBytes.coerceAtLeast(0L)
        val safeTotal = totalBytes.coerceAtLeast(0L)
        val currentPercent = if (safeTotal > 0L) {
            ((safeCurrent * 100L) / safeTotal).toInt().coerceIn(0, 100)
        } else {
            -1
        }
        val isCompletion = safeTotal > 0L && safeCurrent >= safeTotal
        val shouldEmit = when {
            !hasEmitted -> true
            isCompletion && (lastEmittedBytes < safeCurrent || lastEmittedTotal != safeTotal) -> true
            lastEmittedTotal <= 0L && safeTotal > 0L -> true
            safeTotal > 0L && currentPercent - lastEmittedPercent >= minPercentDelta -> true
            now - lastEmittedAtMs >= minIntervalMs &&
                (safeCurrent != lastEmittedBytes || safeTotal != lastEmittedTotal) -> true
            else -> false
        }
        if (shouldEmit) {
            hasEmitted = true
            lastEmittedAtMs = now
            lastEmittedBytes = safeCurrent
            lastEmittedTotal = safeTotal
            lastEmittedPercent = currentPercent
        }
        return shouldEmit
    }
}

enum class DownloadWorkerIssueType {
    FOREGROUND_START_BLOCKED,
    FOREGROUND_UPDATE_FAILED,
    WORKER_ENQUEUE_FAILED,
    WORKER_INTERRUPTED
}

data class DownloadWorkerIssue(
    val type: DownloadWorkerIssueType,
    val detail: String
)

/**
 * Application-scoped download & installation coordinator (`F-21`) backing `UpdateDownloadWorker`.
 * Decouples user downloads from `UpdatesViewModel` scan locks, provides live `StateFlow` updates
 * to Compose UI, dynamically computes batch indices (`MED-14`), and enforces SHA-256 / certificate
 * verification via `SessionInstaller` (`F-01`, `F-02`).
 */
class DownloadCoordinator(
    context: Context,
    private val downloader: Downloader,
    private val installer: SessionInstaller,
    private val installLog: InstallLog,
    private val snackBar: SnackBar,
    private val stringer: Stringer,
    private val prefs: Prefs,
    private val apkMirrorResolver: ApkMirrorResolver,
    private val repoMappingManager: RepoMappingManager,
    private val notificationManager: DownloadNotificationManager,
    private val workSchedulerOverride: ((ExistingWorkPolicy, OneTimeWorkRequest) -> Unit)? = null,
    private val isNetworkAvailableOverride: (() -> Boolean)? = null,
    private val compatibilityCheckerOverride: ((File) -> com.apkup.util.ApkCompatibilityResult)? = null,
    private val rollbackBackupManager: com.apkup.util.RollbackBackupManager? = null,
    private val integrityVerifierOverride: ((expectedPackageName: String, stagedFiles: List<Pair<File, String?>>, verifyAgainstInstalled: Boolean) -> Unit)? = null,
    private val signatureVerifierOverride: ((packageName: String, apkFiles: List<File>) -> ApkSignatureCheckResult)? = null,
    private val isAppInForegroundOverride: (() -> Boolean)? = null,
    private val clock: () -> Long = System::currentTimeMillis
) {
    companion object {
        private const val TAG = "DownloadCoordinator"
        const val UNIQUE_WORK_NAME = "ApkUpUserInitiatedDownloadQueue"
        private const val MAX_CONCURRENT_DOWNLOADS = 3
    }

    private val appContext = context.applicationContext
    private val effectiveRollbackBackupManager: com.apkup.util.RollbackBackupManager by lazy {
        rollbackBackupManager ?: com.apkup.util.RollbackBackupManager(appContext ?: context)
    }
    private val scopeExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        runCatching {
            Log.e(TAG, "Unhandled coroutine exception in DownloadCoordinator", throwable)
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + scopeExceptionHandler)
    private val fallbackDrainActive = AtomicBoolean(false)
    private val downloadSemaphore = Semaphore(MAX_CONCURRENT_DOWNLOADS)
    private val enqueueLock = Any()

    private val activeTasks = ConcurrentHashMap<Int, DownloadTaskState>()
    private val _activeTasksFlow = MutableStateFlow<Map<Int, DownloadTaskState>>(emptyMap())
    val activeTasksFlow: StateFlow<Map<Int, DownloadTaskState>> = _activeTasksFlow.asStateFlow()

    private val completedTasks = CopyOnWriteArrayList<DownloadTaskState>()
    private val _completedTasksFlow = MutableStateFlow<List<DownloadTaskState>>(emptyList())
    val completedTasksFlow: StateFlow<List<DownloadTaskState>> = _completedTasksFlow.asStateFlow()

    private val trackedFailures = ConcurrentHashMap<String, TrackedUpdateFailure>()
    private val retryingPreviousCounts = ConcurrentHashMap<String, Int>()
    private val _failedUpdatesFlow = MutableStateFlow<Map<String, TrackedUpdateFailure>>(emptyMap())
    val failedUpdatesFlow: StateFlow<Map<String, TrackedUpdateFailure>> = _failedUpdatesFlow.asStateFlow()

    private val _failedBatchUpdatesFlow = MutableStateFlow<List<AppUpdate>>(emptyList())
    val failedBatchUpdatesFlow: StateFlow<List<AppUpdate>> = _failedBatchUpdatesFlow.asStateFlow()

    private val _batchProgressFlow = MutableStateFlow<BatchProgressSummary?>(null)
    val batchProgressFlow: StateFlow<BatchProgressSummary?> = _batchProgressFlow.asStateFlow()

    private val _safFallbackEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val safFallbackEvents: SharedFlow<String> = _safFallbackEvents.asSharedFlow()

    private val _workerIssueEvents = MutableSharedFlow<DownloadWorkerIssue>(extraBufferCapacity = 8)
    val workerIssueEvents: SharedFlow<DownloadWorkerIssue> = _workerIssueEvents.asSharedFlow()

    @Volatile
    private var batchStartedAtMs = 0L
    private val saveOnlyTaskIds: MutableSet<Int> = ConcurrentHashMap.newKeySet()
    private val pairipBypassTaskIds: MutableSet<Int> = ConcurrentHashMap.newKeySet()

    private data class PreparedInstallTask(
        val update: AppUpdate,
        val readyFiles: List<File>,
        val expectedSha256: String?,
        val stagingDir: File,
        val allowPlayOriginFallback: Boolean = false
    )

    private val taskOrder = CopyOnWriteArrayList<Int>()
    private val knownUpdatesById = ConcurrentHashMap<Int, AppUpdate>()
    private val activeDownloadJobs = ConcurrentHashMap<Int, Job>()
    private val dispatchedTaskIds: MutableSet<Int> = ConcurrentHashMap.newKeySet()
    private val installStateLock = Any()
    private val pendingInstalls = ConcurrentHashMap<Int, PreparedInstallTask>()
    private val installQueueSignal = Channel<Unit>(Channel.CONFLATED)
    private val downloadQueueSignal = Channel<Unit>(Channel.CONFLATED)
    private var activeInstallJob: Job? = null
    private var activeInstallTaskId: Int? = null
    private val installExecutionMutex = Mutex()
    private val drainMutex = Mutex()
    private val isDraining = AtomicBoolean(false)
    private val foregroundPromoterRef = AtomicReference<((Notification) -> Unit)?>(null)

    @Volatile
    private var lastNotificationRefreshMs = 0L

    init {
        restorePersistedFailures()
        observeInstallEvents()
    }

    internal fun close() {
        scope.cancel()
    }

    fun hasActiveTasks(): Boolean = synchronized(enqueueLock) { activeTasks.isNotEmpty() }

    private fun isNetworkAvailable(): Boolean {
        isNetworkAvailableOverride?.let { return it() }
        val cm = runCatching {
            appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        }.getOrNull() ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun clearCompletedTasks() {
        completedTasks.clear()
        _completedTasksFlow.value = emptyList()
    }

    fun clearFailedUpdates() {
        trackedFailures.clear()
        retryingPreviousCounts.clear()
        publishFailedUpdates()
    }

    fun clearFailedBatchUpdates() {
        clearFailedUpdates()
    }

    fun dismissFailure(stableKey: String) {
        val normalizedKey = stableKey.trim()
        if (normalizedKey.isEmpty()) return
        val keysToRemove = trackedFailures.entries.mapNotNull { (key, entry) ->
            if (key == normalizedKey ||
                entry.failure.packageName == normalizedKey ||
                entry.failure.stableKey == normalizedKey
            ) {
                key to entry
            } else {
                null
            }
        }
        if (keysToRemove.isNotEmpty()) {
            for ((key, removed) in keysToRemove) {
                trackedFailures.remove(key)
                retryingPreviousCounts.remove(key)
                retryingPreviousCounts.remove(removed.failure.stableKey)
                if (removed.failure.updateId != 0) {
                    retryingPreviousCounts.remove("id:${removed.failure.updateId}")
                }
            }
            publishFailedUpdates()
        }
    }

    fun recordAutomationFailure(
        packageName: String,
        appName: String? = null,
        status: String,
        message: String?,
        reason: InstallFailureReason? = null,
        update: AppUpdate? = null,
        fallbackUrl: String? = null,
        timestampMs: Long = clock()
    ) {
        val resolvedPackage = packageName.trim().ifBlank { update?.packageName?.trim().orEmpty() }
        val resolvedUpdateId = update?.id ?: 0
        if (resolvedPackage.isBlank() && resolvedUpdateId == 0) return

        val candidateKey = resolvedPackage.ifBlank { "id:$resolvedUpdateId" }
        val existing = trackedFailures[candidateKey]
            ?: if (resolvedUpdateId != 0) trackedFailures["id:$resolvedUpdateId"] else null

        val normalizedStatus = status.trim().uppercase(java.util.Locale.ROOT).ifBlank { "FAILED" }
        val normalizedMessage = message?.trim()?.takeIf { it.isNotEmpty() }
        val technicalDetail = "AUTOMATION_STATUS: $normalizedStatus"
        val resolvedReason = reason ?: run {
            val derived = com.apkup.data.ui.resolveAutomationFailureReason(normalizedStatus, normalizedMessage)
            val preserveExisting = existing != null &&
                existing.failure.technicalDetail == technicalDetail &&
                existing.failure.reason != InstallFailureReason.GENERIC &&
                (derived == InstallFailureReason.GENERIC || existing.failure.userMessage == normalizedMessage)
            if (preserveExisting) {
                existing.failure.reason
            } else {
                derived
            }
        }
        val resolvedName = appName?.trim()?.takeIf { it.isNotEmpty() }
            ?: update?.name?.trim()?.takeIf { it.isNotEmpty() }
            ?: existing?.failure?.appName.orEmpty()
        val resolvedSource = update?.source?.name?.trim()?.takeIf { it.isNotEmpty() }
            ?: existing?.failure?.sourceName.orEmpty()
        val resolvedUserMessage = normalizedMessage
            ?: runCatching { stringer.get(resolveFailureGuidanceRes(resolvedReason)) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
        val resolvedFallbackUrl = fallbackUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: existing?.failure?.fallbackUrl
        val finalUpdateId = resolvedUpdateId.takeIf { it != 0 } ?: (existing?.failure?.updateId ?: 0)

        val failure = UpdateFailure(
            updateId = finalUpdateId,
            packageName = resolvedPackage,
            appName = resolvedName,
            sourceName = resolvedSource,
            reason = resolvedReason,
            userMessage = resolvedUserMessage,
            technicalDetail = technicalDetail,
            conflictingPackageName = null,
            isSaveOnly = false,
            timestampMs = timestampMs,
            retryCount = existing?.failure?.retryCount ?: 0,
            fallbackUrl = resolvedFallbackUrl
        )
        if (failure.packageName.isNotBlank() && failure.updateId != 0) {
            trackedFailures.remove("id:${failure.updateId}")
        }
        trackedFailures[failure.stableKey] = TrackedUpdateFailure(
            failure = failure,
            update = update ?: existing?.update,
            retryableInBatch = false
        )
        publishFailedUpdates()
    }

    private fun restorePersistedFailures() {
        val restored = runCatching { prefs.readPersistedUpdateFailuresSafe(clock()) }.getOrDefault(emptyList())
        if (restored.isEmpty()) return
        synchronized(trackedFailures) {
            for (failure in restored) {
                trackedFailures[failure.stableKey] = TrackedUpdateFailure(
                    failure = failure,
                    update = null,
                    retryableInBatch = failure.isRetryableInBatch
                )
            }
            val snapshot = trackedFailures.toMap()
            _failedUpdatesFlow.value = snapshot
            _failedBatchUpdatesFlow.value = snapshot.values
                .filter { it.retryableInBatch }
                .mapNotNull { it.update }
        }
    }

    internal fun prepareRetryForKeys(keys: Collection<String>) {
        if (keys.isEmpty()) return
        var modified = false
        for (key in keys) {
            val existing = trackedFailures.remove(key) ?: continue
            retryingPreviousCounts[existing.failure.stableKey] = existing.failure.retryCount
            if (existing.failure.updateId != 0) {
                retryingPreviousCounts["id:${existing.failure.updateId}"] = existing.failure.retryCount
            }
            modified = true
        }
        if (modified) {
            publishFailedUpdates()
        }
    }

    private fun prepareRetryForUpdate(update: AppUpdate): Boolean {
        val keysToRemove = trackedFailures.entries.mapNotNull { (key, entry) ->
            val matchesPkg = update.packageName.isNotBlank() &&
                (entry.failure.packageName == update.packageName || key == update.packageName)
            val matchesId = update.id != 0 && (
                entry.failure.updateId == update.id ||
                    entry.update?.id == update.id ||
                    update.alternativeUpdates.any { it.id == entry.failure.updateId }
                )
            if (matchesPkg || matchesId) key to entry else null
        }
        if (keysToRemove.isEmpty()) return false
        for ((key, entry) in keysToRemove) {
            trackedFailures.remove(key)
            retryingPreviousCounts[entry.failure.stableKey] = entry.failure.retryCount
            if (entry.failure.updateId != 0) {
                retryingPreviousCounts["id:${entry.failure.updateId}"] = entry.failure.retryCount
            }
            if (update.id != 0) {
                retryingPreviousCounts["id:${update.id}"] = entry.failure.retryCount
            }
        }
        return true
    }

    private fun isAlreadyRecorded(status: AppInstallStatus): Boolean {
        val pkgKey = status.packageName.trim()
        val existing = when {
            pkgKey.isNotEmpty() -> trackedFailures[pkgKey]
            status.id != 0 -> trackedFailures["id:${status.id}"]
            else -> null
        } ?: return false
        return existing.failure.updateId == status.id &&
            existing.failure.timestampMs == status.timestampMs &&
            existing.failure.reason == (status.failureReason ?: InstallFailureReason.GENERIC)
    }

    private fun recordFailure(status: AppInstallStatus, update: AppUpdate?) {
        if (status.isSelfUpdate) return
        val resolvedPackage = status.packageName.ifBlank { update?.packageName.orEmpty() }
        val resolvedName = status.appName.ifBlank { update?.name.orEmpty() }
        val resolvedSource = status.sourceName.ifBlank { update?.source?.name.orEmpty() }
        val resolvedUpdateId = status.id.takeIf { it != 0 } ?: (update?.id ?: 0)
        if (resolvedUpdateId == 0 && resolvedPackage.isBlank()) return

        val candidateKey = resolvedPackage.trim().ifBlank { "id:$resolvedUpdateId" }
        val existing = trackedFailures[candidateKey]
            ?: if (resolvedUpdateId != 0) trackedFailures["id:$resolvedUpdateId"] else null

        val prevFromRetry = retryingPreviousCounts.remove(candidateKey)
            ?: if (resolvedUpdateId != 0) retryingPreviousCounts.remove("id:$resolvedUpdateId") else null
        if (resolvedUpdateId != 0) {
            retryingPreviousCounts.remove("id:$resolvedUpdateId")
        }

        val nextRetryCount = if (prevFromRetry != null) {
            prevFromRetry + 1
        } else {
            existing?.failure?.retryCount ?: 0
        }

        val reason = status.failureReason ?: InstallFailureReason.GENERIC
        val resolvedUserMessage = status.userMessage?.takeIf { it.isNotBlank() }
            ?: runCatching { stringer.get(resolveFailureGuidanceRes(reason)) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }

        val failure = UpdateFailure(
            updateId = resolvedUpdateId,
            packageName = resolvedPackage,
            appName = resolvedName,
            sourceName = resolvedSource,
            reason = reason,
            userMessage = resolvedUserMessage,
            technicalDetail = status.technicalDetail?.takeIf { it.isNotBlank() },
            conflictingPackageName = status.conflictingPackageName?.trim()?.takeIf { it.isNotBlank() },
            isSaveOnly = status.isSaveOnly,
            timestampMs = status.timestampMs,
            retryCount = nextRetryCount,
            fallbackUrl = status.fallbackUrl?.trim()?.takeIf { it.isNotBlank() }
        )
        if (failure.packageName.isNotBlank() && failure.updateId != 0) {
            trackedFailures.remove("id:${failure.updateId}")
        }
        trackedFailures[failure.stableKey] = TrackedUpdateFailure(
            failure = failure,
            update = update ?: existing?.update,
            retryableInBatch = failure.isRetryableInBatch
        )
        publishFailedUpdates()
    }

    private fun clearFailureForSuccess(status: AppInstallStatus, resolvedPackageName: String) {
        val pkg = resolvedPackageName.trim()
        if (pkg.isNotEmpty()) {
            retryingPreviousCounts.remove(pkg)
        }
        if (status.id != 0) {
            retryingPreviousCounts.remove("id:${status.id}")
        }
        if (trackedFailures.isEmpty()) return
        val keysToRemove = trackedFailures.entries.mapNotNull { (key, entry) ->
            val matchesPkg = pkg.isNotEmpty() && (entry.failure.packageName == pkg || key == pkg)
            val matchesId = status.id != 0 && (
                entry.failure.updateId == status.id ||
                    entry.update?.id == status.id ||
                    entry.update?.alternativeUpdates?.any { it.id == status.id } == true
                )
            if (matchesPkg || matchesId) key else null
        }
        if (keysToRemove.isNotEmpty()) {
            keysToRemove.forEach { trackedFailures.remove(it) }
            publishFailedUpdates()
        }
    }

    private fun publishFailedUpdates() {
        val nowMs = clock()
        val snapshot = synchronized(trackedFailures) {
            val expiredKeys = trackedFailures.entries.mapNotNull { (key, entry) ->
                if (nowMs - entry.failure.timestampMs > Prefs.UPDATE_FAILURE_RETENTION_MS) key else null
            }
            expiredKeys.forEach { trackedFailures.remove(it) }
            if (trackedFailures.size > Prefs.MAX_PERSISTED_UPDATE_FAILURES) {
                val keysToDrop = trackedFailures.entries
                    .sortedByDescending { it.value.failure.timestampMs }
                    .drop(Prefs.MAX_PERSISTED_UPDATE_FAILURES)
                    .map { it.key }
                keysToDrop.forEach { trackedFailures.remove(it) }
            }
            val current = trackedFailures.toMap()
            _failedUpdatesFlow.value = current
            _failedBatchUpdatesFlow.value = current.values
                .filter { it.retryableInBatch }
                .mapNotNull { it.update }
            current
        }
        runCatching {
            prefs.writePersistedUpdateFailures(
                failures = snapshot.values.map { it.failure },
                nowMs = nowMs
            )
        }
    }

    private fun expectedInitialTotalBytes(update: AppUpdate): Long = when {
        update.totalSize > 0L -> update.totalSize
        update.total > 0L -> update.total
        update.link is Link.Url && update.link.size > 0L -> update.link.size
        else -> 0L
    }

    fun enqueue(update: AppUpdate, saveOnly: Boolean = false, bypassPairipGuard: Boolean = false) {
        enqueueBatch(listOf(update), saveOnly = saveOnly, bypassPairipGuard = bypassPairipGuard)
    }

    fun enqueueBatch(updates: List<AppUpdate>, saveOnly: Boolean = false, bypassPairipGuard: Boolean = false) {
        if (updates.isEmpty()) return
        val newlyScheduled = mutableListOf<AppUpdate>()

        synchronized(enqueueLock) {
            if (activeTasks.isEmpty()) {
                completedTasks.clear()
                _completedTasksFlow.value = emptyList()
                batchStartedAtMs = System.currentTimeMillis()
            }
            var failuresModified = false
            for (update in updates) {
                if (activeTasks.containsKey(update.id) ||
                    dispatchedTaskIds.contains(update.id) ||
                    activeDownloadJobs[update.id]?.isActive == true ||
                    activeTasks[update.id]?.isInstalling == true ||
                    activeTasks[update.id]?.isWaitingForInstall == true ||
                    pendingInstalls.containsKey(update.id)
                ) {
                    continue
                }
                if (prepareRetryForUpdate(update)) {
                    failuresModified = true
                }
                if (saveOnly) {
                    saveOnlyTaskIds.add(update.id)
                } else {
                    saveOnlyTaskIds.remove(update.id)
                }
                if (bypassPairipGuard && !saveOnly) {
                    pairipBypassTaskIds.add(update.id)
                } else {
                    pairipBypassTaskIds.remove(update.id)
                }
                dispatchedTaskIds.remove(update.id)
                if (!taskOrder.contains(update.id)) {
                    taskOrder.add(update.id)
                }
                knownUpdatesById[update.id] = update
                activeTasks[update.id] = DownloadTaskState(
                    id = update.id,
                    packageName = update.packageName,
                    appName = update.name.ifBlank { update.packageName },
                    version = update.version,
                    source = update.source,
                    progress = 0L,
                    total = expectedInitialTotalBytes(update),
                    isInstalling = false,
                    isQueued = true,
                    isWaitingForInstall = false,
                    isResolvingLink = false,
                    isSaveOnly = saveOnly
                )
                newlyScheduled += update
            }
            if (failuresModified) {
                publishFailedUpdates()
            }
            publishActiveTasks()
            if (newlyScheduled.isNotEmpty()) {
                downloadQueueSignal.trySend(Unit)
            }
        }

        if (newlyScheduled.isEmpty()) return

        ensureWorkerScheduled(replaceExisting = false)
        refreshNotification(force = true)
    }

    fun cancelTask(id: Int) {
        activeDownloadJobs.remove(id)?.cancel()
        synchronized(installStateLock) {
            pendingInstalls.remove(id)
            if (activeInstallTaskId == id) {
                activeInstallJob?.cancel()
            }
        }
        dispatchedTaskIds.remove(id)
        knownUpdatesById.remove(id)
        saveOnlyTaskIds.remove(id)
        pairipBypassTaskIds.remove(id)
        removeTask(id)
        installQueueSignal.trySend(Unit)
        downloadQueueSignal.trySend(Unit)
        refreshNotification(force = true)

        scope.launch {
            downloader.cancel("update_$id")
            apkMirrorResolver.cancelResolution("update_$id")
            val stagingDir = DownloadStorageManager.getStagingDir(appContext, id)
            if (!File(stagingDir, Downloader.READY_MARKER_FILE).exists()) {
                runCatching { stagingDir.deleteRecursively() }
            }
            installer.finish(id)
            installLog.cancelInstall(id, snack = false)
        }
    }

    fun cancelAll() {
        val ids = synchronized(enqueueLock) {
            val copy = taskOrder.toList()
            for (id in copy) {
                activeDownloadJobs.remove(id)?.cancel()
            }
            synchronized(installStateLock) {
                pendingInstalls.clear()
                activeInstallJob?.cancel()
                activeInstallJob = null
                activeInstallTaskId = null
            }
            dispatchedTaskIds.clear()
            saveOnlyTaskIds.clear()
            pairipBypassTaskIds.clear()
            activeTasks.clear()
            taskOrder.clear()
            knownUpdatesById.clear()
            publishActiveTasks()
            copy
        }
        installQueueSignal.trySend(Unit)
        downloadQueueSignal.trySend(Unit)
        scope.launch {
            downloader.cancelAll()
            for (id in ids) {
                apkMirrorResolver.cancelResolution("update_$id")
                val stagingDir = DownloadStorageManager.getStagingDir(appContext, id)
                if (!File(stagingDir, Downloader.READY_MARKER_FILE).exists()) {
                    runCatching { stagingDir.deleteRecursively() }
                }
                installer.finish(id)
                installLog.cancelInstall(id, snack = false)
            }
            runCatching { notificationManager.cancel() }
            runCatching {
                if (WorkManager.isInitialized()) {
                    WorkManager.getInstance(appContext).cancelUniqueWork(UNIQUE_WORK_NAME)
                }
            }
        }
    }

    internal fun ensureWorkerScheduled(replaceExisting: Boolean) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
            .build()
        val request = OneTimeWorkRequestBuilder<UpdateDownloadWorker>()
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setConstraints(constraints)
            .build()
        val policy = if (replaceExisting) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.APPEND_OR_REPLACE

        val override = workSchedulerOverride
        if (override != null) {
            runCatching {
                override(policy, request)
            }.onFailure { error ->
                handleWorkerEnqueueFailure(error)
            }
            return
        }

        if (!WorkManager.isInitialized()) {
            // Uninitialized WorkManager in JVM unit tests: drain directly on coordinator IO scope.
            if (fallbackDrainActive.compareAndSet(false, true)) {
                scope.launch {
                    try {
                        while (true) {
                            drainActiveQueue {}
                            val shouldExitLoop = synchronized(enqueueLock) {
                                if (activeTasks.isEmpty()) {
                                    fallbackDrainActive.set(false)
                                    true
                                } else {
                                    false
                                }
                            }
                            if (shouldExitLoop) break
                        }
                    } catch (t: Throwable) {
                        fallbackDrainActive.set(false)
                        throw t
                    }
                }
            }
            return
        }

        runCatching {
            WorkManager.getInstance(appContext).enqueueUniqueWork(UNIQUE_WORK_NAME, policy, request)
        }.onFailure { error ->
            handleWorkerEnqueueFailure(error)
        }
    }

    private fun handleWorkerEnqueueFailure(error: Throwable) {
        val detail = "${error.javaClass.simpleName}: ${error.message.orEmpty()}".trim()
        Log.e(TAG, "WorkManager enqueueUniqueWork failed: $detail")
        AppJournal.record("DownloadWorker", "WorkManager enqueue failed: $detail")
        _workerIssueEvents.tryEmit(
            DownloadWorkerIssue(
                type = DownloadWorkerIssueType.WORKER_ENQUEUE_FAILED,
                detail = detail
            )
        )
        if (!isDraining.get()) {
            movePendingTasksToFailed(recordFailures = true, detail = detail)
        }
    }

    internal fun reportWorkerExecutionIssue(
        tag: String,
        error: Throwable,
        isForegroundBlocked: Boolean
    ) {
        val detail = "${error.javaClass.simpleName}: ${error.message.orEmpty()}".trim()
        AppJournal.record(tag, detail)
        _workerIssueEvents.tryEmit(
            DownloadWorkerIssue(
                type = if (isForegroundBlocked) {
                    DownloadWorkerIssueType.FOREGROUND_START_BLOCKED
                } else {
                    DownloadWorkerIssueType.FOREGROUND_UPDATE_FAILED
                },
                detail = detail
            )
        )
    }

    private fun movePendingTasksToFailed(recordFailures: Boolean, detail: String): Pair<List<Int>, Int> {
        val allIds: List<Int>
        val failedUpdates = mutableListOf<AppUpdate>()
        synchronized(enqueueLock) {
            allIds = (taskOrder.toList() + knownUpdatesById.keys.toList()).distinct()
            synchronized(installStateLock) {
                pendingInstalls.clear()
                activeInstallJob?.cancel()
                activeInstallJob = null
                activeInstallTaskId = null
            }
            for (id in allIds) {
                activeDownloadJobs.remove(id)?.cancel()
                dispatchedTaskIds.remove(id)
                val isSaveOnly = saveOnlyTaskIds.remove(id) || activeTasks[id]?.isSaveOnly == true
                val update = knownUpdatesById.remove(id)
                if (recordFailures && update != null && !isSaveOnly) {
                    failedUpdates += update
                }
                activeTasks.remove(id)
                taskOrder.remove(id)
            }
            if (failedUpdates.isNotEmpty()) {
                failedUpdates.forEach { update ->
                    recordFailure(
                        status = AppInstallStatus(
                            success = false,
                            id = update.id,
                            snack = false,
                            failureReason = InstallFailureReason.GENERIC,
                            packageName = update.packageName,
                            appName = update.name,
                            sourceName = update.source.name,
                            technicalDetail = detail
                        ),
                        update = update
                    )
                }
            }
            publishActiveTasks()
        }
        installQueueSignal.trySend(Unit)
        downloadQueueSignal.trySend(Unit)
        return allIds to failedUpdates.size
    }

    internal fun onWorkerCancelled() {
        val (affectedIds, movedCount) = movePendingTasksToFailed(
            recordFailures = true,
            detail = "Download worker interrupted"
        )
        AppJournal.record(
            "DownloadWorker",
            "Download worker cancelled (${affectedIds.size} active task(s), $movedCount moved to retry)"
        )
        if (affectedIds.isNotEmpty()) {
            _workerIssueEvents.tryEmit(
                DownloadWorkerIssue(
                    type = DownloadWorkerIssueType.WORKER_INTERRUPTED,
                    detail = "Cancelled with ${affectedIds.size} active task(s)"
                )
            )
        }
        scope.launch {
            downloader.cancelAll()
            for (id in affectedIds) {
                apkMirrorResolver.cancelResolution("update_$id")
                val stagingDir = DownloadStorageManager.getStagingDir(appContext, id)
                if (!File(stagingDir, Downloader.READY_MARKER_FILE).exists()) {
                    runCatching { stagingDir.deleteRecursively() }
                }
                installer.finish(id)
                installLog.cancelInstall(id, snack = false)
            }
            runCatching { notificationManager.cancel() }
        }
    }

    internal fun buildInitialForegroundNotification(): Notification {
        val firstId = selectNotificationTaskId()
        val task = firstId?.let { activeTasks[it] }
        val (batchIndex, batchTotal) = computeDynamicBatchPosition(firstId)
        return if (task != null) {
            notificationManager.buildNotification(
                appName = task.appName,
                currentBytes = task.progress,
                totalBytes = task.total,
                isInstalling = task.isInstalling,
                activeUpdateId = task.id,
                batchIndex = batchIndex,
                batchTotal = batchTotal,
                isResolvingLink = task.isResolvingLink,
                batchSummary = _batchProgressFlow.value,
                isSaveOnly = task.isSaveOnly,
                isWaitingForInstall = task.isWaitingForInstall
            )
        } else {
            notificationManager.buildNotification(
                appName = appContext.getString(R.string.app_name),
                currentBytes = 0L,
                totalBytes = 0L,
                isInstalling = false,
                activeUpdateId = null
            )
        }
    }

    internal suspend fun drainActiveQueue(onForegroundNotification: (Notification) -> Unit) {
        drainMutex.withLock {
            synchronized(enqueueLock) {
                isDraining.set(true)
            }
            downloadQueueSignal.tryReceive()
            foregroundPromoterRef.set(onForegroundNotification)
            try {
                coroutineScope {
                    val installLoopJob = launch(Dispatchers.IO) {
                        runSerialInstallLoop()
                    }
                    try {
                        while (true) {
                            val toLaunch = synchronized(enqueueLock) {
                                taskOrder.mapNotNull { id ->
                                    val update = knownUpdatesById[id] ?: return@mapNotNull null
                                    if (dispatchedTaskIds.add(id)) update else null
                                }
                            }
                            for (update in toLaunch) {
                                val job = launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                                    val prepared = executeDownloadAndVerify(update)
                                    if (prepared != null) {
                                        enqueuePreparedInstall(prepared)
                                    }
                                }
                                val shouldStart = synchronized(enqueueLock) {
                                    if (activeTasks.containsKey(update.id)) {
                                        activeDownloadJobs[update.id] = job
                                        true
                                    } else {
                                        false
                                    }
                                }
                                if (shouldStart) {
                                    job.invokeOnCompletion {
                                        activeDownloadJobs.remove(update.id, job)
                                        downloadQueueSignal.trySend(Unit)
                                    }
                                    job.start()
                                } else {
                                    job.cancel()
                                }
                            }
                            refreshNotification(force = true)

                            var shouldExit = false
                            var hasUndispatchedTasks = false
                            synchronized(enqueueLock) {
                                synchronized(installStateLock) {
                                    hasUndispatchedTasks = taskOrder.any { id ->
                                        id !in dispatchedTaskIds && knownUpdatesById.containsKey(id)
                                    }
                                    val canExit = !hasUndispatchedTasks &&
                                        activeDownloadJobs.isEmpty() &&
                                        activeTasks.isEmpty() &&
                                        pendingInstalls.isEmpty() &&
                                        activeInstallJob == null
                                    if (canExit) {
                                        isDraining.set(false)
                                        shouldExit = true
                                    }
                                }
                            }
                            if (shouldExit) break
                            if (hasUndispatchedTasks) continue
                            downloadQueueSignal.receive()
                        }
                    } finally {
                        installLoopJob.cancel()
                    }
                }
            } finally {
                synchronized(enqueueLock) {
                    isDraining.set(false)
                }
                foregroundPromoterRef.compareAndSet(onForegroundNotification, null)
                if (activeTasks.isEmpty()) {
                    notificationManager.cancel()
                }
            }
        }
    }

    private fun enqueuePreparedInstall(prepared: PreparedInstallTask) {
        val totalPayloadSize = prepared.readyFiles.sumOf { it.length() }
        val enqueued = synchronized(installStateLock) {
            if (!activeTasks.containsKey(prepared.update.id)) {
                false
            } else {
                pendingInstalls[prepared.update.id] = prepared
                true
            }
        }
        if (!enqueued) return
        mutateTask(prepared.update.id) {
            it.copy(
                isQueued = false,
                isResolvingLink = false,
                isWaitingForInstall = true,
                isInstalling = false,
                progress = totalPayloadSize,
                total = if (totalPayloadSize > 0L) totalPayloadSize else it.total
            )
        }
        refreshNotification(force = true)
        installQueueSignal.trySend(Unit)
    }

    private suspend fun runSerialInstallLoop() = coroutineScope {
        while (currentCoroutineContext().isActive) {
            var nextTask: PreparedInstallTask? = null
            var childJob: Job? = null
            synchronized(installStateLock) {
                val nextId = taskOrder.firstOrNull { id -> pendingInstalls.containsKey(id) }
                    ?: pendingInstalls.keys.firstOrNull()
                val candidate = nextId?.let { pendingInstalls.remove(it) }
                if (candidate != null && activeTasks.containsKey(candidate.update.id)) {
                    nextTask = candidate
                    val job = launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                        executeVerifiedInstall(candidate)
                    }
                    activeInstallTaskId = candidate.update.id
                    activeInstallJob = job
                    childJob = job
                } else {
                    nextTask = candidate
                }
            }
            if (nextTask == null) {
                installQueueSignal.receive()
                continue
            }
            val jobToRun = childJob ?: continue
            jobToRun.start()
            try {
                jobToRun.join()
            } finally {
                synchronized(installStateLock) {
                    if (activeInstallJob === jobToRun) {
                        activeInstallJob = null
                        activeInstallTaskId = null
                    }
                }
                downloadQueueSignal.trySend(Unit)
            }
        }
    }

    internal suspend fun executeDownloadAndInstall(
        update: AppUpdate,
        bypassPairipGuard: Boolean = false
    ) {
        val prepared = executeDownloadAndVerify(update, bypassPairipGuardOverride = bypassPairipGuard) ?: return
        executeVerifiedInstall(prepared)
    }

    private fun localizedSourceLabel(source: Source): String = when (source) {
        PlaySource -> runCatching { stringer.get(R.string.source_play) }.getOrNull()
        GitHubSource -> runCatching { stringer.get(R.string.source_github) }.getOrNull()
        GitLabSource -> runCatching { stringer.get(R.string.source_gitlab) }.getOrNull()
        CodebergSource -> runCatching { stringer.get(R.string.source_codeberg) }.getOrNull()
        FDroidSource -> runCatching { stringer.get(R.string.source_fdroid) }.getOrNull()
        IzzyOnDroidSource -> runCatching { stringer.get(R.string.source_izzyondroid) }.getOrNull()
        CustomFDroidSource -> runCatching { stringer.get(R.string.source_custom_fdroid) }.getOrNull()
        ApkMirrorSource -> runCatching { stringer.get(R.string.source_apkmirror) }.getOrNull()
        else -> null
    }?.takeIf { it.isNotBlank() } ?: source.name

    private suspend fun executeDownloadAndVerify(
        update: AppUpdate,
        bypassPairipGuardOverride: Boolean = false
    ): PreparedInstallTask? {
        val storageDir = DownloadStorageManager.getDownloadDir(appContext)
        val stagingDir = DownloadStorageManager.getStagingDir(appContext, update.id)
        var effectiveUpdate = update
        installLog.resetAttempt(update.id)

        try {
            val (readyFiles, wasCached) = downloadSemaphore.withPermit {
                val cached = downloader.getReadyStagingFiles(storageDir, effectiveUpdate.id, effectiveUpdate.versionCode)
                if (cached != null && cached.isNotEmpty()) {
                    mutateTask(update.id) { it.copy(isQueued = false, isResolvingLink = false) }
                    cached to true
                } else {
                    if (!isNetworkAvailable()) {
                        val offlineMessage = runCatching {
                            stringer.get(R.string.download_error_offline)
                        }.getOrNull().takeUnless { it.isNullOrBlank() }
                            ?: "No internet connection available. Connect to a network and retry."
                        throw OfflineDownloadException(offlineMessage)
                    }
                    if (stagingDir.exists()) {
                        runCatching { stagingDir.deleteRecursively() }
                    }
                    stagingDir.mkdirs()

                    mutateTask(update.id) {
                        it.copy(
                            isQueued = false,
                            isResolvingLink = effectiveUpdate.source == ApkMirrorSource
                        )
                    }
                    refreshNotification(force = true)

                    val progressThrottler = ProgressEmissionThrottler()
                    val onDownloadProgress: (Long, Long) -> Unit = { current, total ->
                        if (progressThrottler.shouldEmit(current, total)) {
                            mutateTask(update.id) { task ->
                                task.copy(
                                    isQueued = false,
                                    isResolvingLink = false,
                                    progress = current,
                                    total = total
                                )
                            }
                            refreshNotification(force = false)
                        }
                    }
                    val downloaded = try {
                        downloadUpdateFiles(effectiveUpdate, stagingDir, onDownloadProgress)
                    } catch (apkMirrorErr: Exception) {
                        val isApkMirrorFallbackErr = apkMirrorErr is ApkMirrorChallengeFallbackException ||
                            apkMirrorErr is ApkMirrorDirectResolutionException
                        val fallbackAlt = if (isApkMirrorFallbackErr && effectiveUpdate.source == ApkMirrorSource) {
                            effectiveUpdate.selectNonApkMirrorDirectAlternative { pkg, vc ->
                                prefs.isVersionMarkedIncompatible(pkg, vc)
                            }
                        } else null
                        if (fallbackAlt != null) {
                            val appLabel = effectiveUpdate.name.ifBlank { effectiveUpdate.packageName }
                            AppJournal.record(
                                "ApkMirror",
                                "APKMirror blocked/failed for ${effectiveUpdate.packageName}; falling back automatically to ${fallbackAlt.source.name} v${fallbackAlt.version}"
                            )
                            val fallbackMsg = runCatching {
                                stringer.get(
                                    R.string.apkmirror_fallback_alternative_source,
                                    appLabel,
                                    localizedSourceLabel(fallbackAlt.source)
                                )
                            }.getOrNull()?.takeIf { it.isNotBlank() }
                                ?: "APKMirror protected by Cloudflare for $appLabel — switching to ${fallbackAlt.source.name}."
                            snackBar.emit(TextSnack(fallbackMsg, visualType = com.apkup.data.snack.SnackVisualType.INFO))
                            runCatching { stagingDir.deleteRecursively() }
                            stagingDir.mkdirs()
                            effectiveUpdate = fallbackAlt.copy(
                                id = update.id,
                                alternativeUpdates = effectiveUpdate.alternativeUpdates
                            )
                            knownUpdatesById[update.id] = effectiveUpdate
                            mutateTask(update.id) { task ->
                                task.copy(
                                    isQueued = false,
                                    isResolvingLink = false,
                                    progress = 0L,
                                    total = effectiveUpdate.totalSize
                                )
                            }
                            refreshNotification(force = true)
                            downloadUpdateFiles(effectiveUpdate, stagingDir, onDownloadProgress)
                        } else {
                            throw apkMirrorErr
                        }
                    }
                    if (downloaded.isEmpty()) {
                        throw IOException("No APK files downloaded for ${effectiveUpdate.packageName}")
                    }
                    downloaded to false
                }
            }

            val expectedSha256 = if (readyFiles.size == 1) {
                (effectiveUpdate.link as? Link.Url)?.expectedSha256
            } else {
                null
            }

            val isSaveOnly = saveOnlyTaskIds.remove(update.id) || activeTasks[update.id]?.isSaveOnly == true
            val bypassPairipGuard = pairipBypassTaskIds.remove(update.id) || bypassPairipGuardOverride

            val stagedWithHashes = readyFiles.map { it to expectedSha256 }
            if (integrityVerifierOverride != null) {
                integrityVerifierOverride.invoke(effectiveUpdate.packageName, stagedWithHashes, !isSaveOnly)
            } else {
                ApkIntegrityVerifier.verifyStagedApkFiles(
                    context = appContext,
                    expectedPackageName = effectiveUpdate.packageName,
                    stagedFiles = stagedWithHashes,
                    verifyAgainstInstalled = !isSaveOnly
                )
            }
            if (!wasCached) {
                downloader.markStagingReady(stagingDir, effectiveUpdate.versionCode)
            }

            if (isSaveOnly) {
                val totalPayloadSize = readyFiles.sumOf { it.length() }
                mutateTask(update.id) {
                    it.copy(
                        isQueued = false,
                        isResolvingLink = false,
                        isInstalling = true,
                        isSaveOnly = true,
                        progress = totalPayloadSize,
                        total = if (totalPayloadSize > 0L) totalPayloadSize else it.total
                    )
                }
                refreshNotification(force = true)

                val exportResult = DownloadStorageManager.exportApkFiles(
                    context = appContext,
                    files = readyFiles,
                    appName = effectiveUpdate.name,
                    packageName = effectiveUpdate.packageName,
                    version = effectiveUpdate.version,
                    customFolderUri = prefs.customDownloadFolderUri.get()
                )
                AppJournal.record(
                    "SaveAPK",
                    "Exported ${effectiveUpdate.packageName} v${effectiveUpdate.version} (${effectiveUpdate.source.name}, success=${exportResult.success}, safFallback=${exportResult.usedSafFallback}, safError=${exportResult.safErrorReason ?: "none"}, error=${exportResult.errorMessage ?: "none"}, dest=${exportResult.displayLocation})"
                )
                if (exportResult.success) {
                    activeTasks[update.id]?.let { finishedTask ->
                        if (completedTasks.none { it.id == finishedTask.id }) {
                            completedTasks.add(
                                0,
                                finishedTask.copy(isInstalling = false, isQueued = false, isResolvingLink = false)
                            )
                            _completedTasksFlow.value = completedTasks.toList()
                        }
                    }
                    if (exportResult.usedSafFallback) {
                        _safFallbackEvents.tryEmit(update.name.ifBlank { update.packageName })
                    } else {
                        val msg = runCatching { stringer.get(R.string.apk_save_success, exportResult.displayLocation) }.getOrDefault("")
                        snackBar.emit(TextSnack(msg, visualType = com.apkup.data.snack.SnackVisualType.SUCCESS))
                    }
                    val saveSuccessStatus = AppInstallStatus(
                        success = true,
                        id = update.id,
                        snack = false,
                        packageName = effectiveUpdate.packageName,
                        appName = effectiveUpdate.name,
                        sourceName = effectiveUpdate.source.name,
                        isSaveOnly = true
                    )
                    clearFailureForSuccess(saveSuccessStatus, effectiveUpdate.packageName)
                    installLog.emitStatus(saveSuccessStatus)
                } else {
                    val msg = runCatching { stringer.get(R.string.apk_save_error) }.getOrDefault("")
                    snackBar.emit(TextSnack(msg, visualType = com.apkup.data.snack.SnackVisualType.ERROR))
                    val saveFailStatus = AppInstallStatus(
                        success = false,
                        id = update.id,
                        snack = false,
                        failureReason = InstallFailureReason.SAVE_APK_FAILED,
                        packageName = effectiveUpdate.packageName,
                        appName = effectiveUpdate.name,
                        sourceName = effectiveUpdate.source.name,
                        userMessage = null,
                        technicalDetail = formatApkExportFailureDetail(exportResult),
                        isSaveOnly = true
                    )
                    recordFailure(saveFailStatus, effectiveUpdate)
                    installLog.emitStatus(saveFailStatus)
                }
                installLog.emitProgress(AppInstallProgress(update.id, 0L))
                knownUpdatesById.remove(update.id)
                removeTask(update.id)
                refreshNotification(force = true)
                return null
            }

            val compatTarget = if (readyFiles.size == 1) readyFiles.first() else stagingDir
            val compat = compatibilityCheckerOverride?.invoke(compatTarget)
                ?: com.apkup.util.ApkCompatibilityChecker.checkStagedTarget(
                    context = appContext,
                    target = compatTarget
                )
            if (!compat.isCompatible) {
                if (compat.isPermanentDeviceIncompatibility) {
                    prefs.markVersionIncompatible(effectiveUpdate.packageName, effectiveUpdate.versionCode)
                }
                val isUnreadableArchive =
                    compat.failureReason == com.apkup.util.ApkCompatibilityResult.FailureReason.UNREADABLE_ARCHIVE
                AppJournal.record(
                    if (isUnreadableArchive) "Security" else "Compatibility",
                    if (isUnreadableArchive) {
                        "Blocked unreadable APK archive for ${effectiveUpdate.packageName} v${effectiveUpdate.version} (${compat.failureReason})"
                    } else {
                        "Blocked incompatible APK for ${effectiveUpdate.packageName} v${effectiveUpdate.version} (${compat.failureReason})"
                    }
                )
                runCatching { stagingDir.deleteRecursively() }
                knownUpdatesById.remove(update.id)
                removeTask(update.id)
                installLog.emitProgress(AppInstallProgress(update.id, 0L))
                val errMsg = when (compat.failureReason) {
                    com.apkup.util.ApkCompatibilityResult.FailureReason.MIN_SDK_TOO_HIGH ->
                        runCatching { stringer.get(R.string.install_error_incompatible_sdk, compat.requiredMinSdk) }
                            .getOrDefault("Requires Android API ${compat.requiredMinSdk}+")
                    com.apkup.util.ApkCompatibilityResult.FailureReason.NO_MATCHING_ABI ->
                        runCatching { stringer.get(R.string.install_error_incompatible_abi, compat.apkAbis.joinToString(", ")) }
                            .getOrDefault("Incompatible CPU architecture (${compat.apkAbis.joinToString(", ")})")
                    else -> runCatching { stringer.get(R.string.install_error_integrity_failed) }.getOrDefault("Incompatible APK")
                }
                val failureReason = when (compat.failureReason) {
                    com.apkup.util.ApkCompatibilityResult.FailureReason.UNREADABLE_ARCHIVE ->
                        InstallFailureReason.INTEGRITY_INVALID_ARCHIVE
                    com.apkup.util.ApkCompatibilityResult.FailureReason.MIN_SDK_TOO_HIGH,
                    com.apkup.util.ApkCompatibilityResult.FailureReason.NO_MATCHING_ABI,
                    null -> InstallFailureReason.COMPATIBILITY_ERROR
                }
                snackBar.emit(TextSnack(errMsg, visualType = com.apkup.data.snack.SnackVisualType.ERROR))
                val compatFailStatus = AppInstallStatus(
                    success = false,
                    id = update.id,
                    snack = false,
                    failureReason = failureReason,
                    packageName = effectiveUpdate.packageName,
                    appName = effectiveUpdate.name,
                    sourceName = effectiveUpdate.source.name,
                    userMessage = errMsg,
                    technicalDetail = "Compatibility=${compat.failureReason}, minSdk=${compat.requiredMinSdk}, abis=${compat.apkAbis.joinToString()}"
                )
                recordFailure(compatFailStatus, effectiveUpdate)
                installLog.emitStatus(compatFailStatus)
                refreshNotification(force = true)
                return null
            } else {
                prefs.clearIncompatibleVersion(effectiveUpdate.packageName, effectiveUpdate.versionCode)
            }

            val sigCheck = signatureVerifierOverride?.invoke(effectiveUpdate.packageName, readyFiles)
                ?: ApkSignatureVerifier.verifyApkFilesAgainstInstalled(
                    context = appContext,
                    packageName = effectiveUpdate.packageName,
                    apkFiles = readyFiles
                )
            if (sigCheck is ApkSignatureCheckResult.Mismatch) {
                AppJournal.record(
                    "Install",
                    "Signature mismatch aborted install for ${effectiveUpdate.packageName} v${effectiveUpdate.version} (${effectiveUpdate.source.name})"
                )
                runCatching { stagingDir.deleteRecursively() }
                recordIncompatibleRepoIfApplicable(effectiveUpdate, sigCheck.installedSignersSha256.firstOrNull())
                knownUpdatesById.remove(update.id)
                removeTask(update.id)
                installLog.emitProgress(AppInstallProgress(update.id, 0L))
                val sigFailStatus = AppInstallStatus(
                    success = false,
                    id = update.id,
                    snack = true,
                    failureReason = InstallFailureReason.SIGNATURE_MISMATCH,
                    packageName = effectiveUpdate.packageName,
                    appName = effectiveUpdate.name,
                    sourceName = effectiveUpdate.source.name,
                    userMessage = runCatching {
                        stringer.get(R.string.install_failure_signature_mismatch, effectiveUpdate.name.ifBlank { effectiveUpdate.packageName })
                    }.getOrNull(),
                    technicalDetail = "Signature mismatch: installed=${sigCheck.installedSignersSha256.joinToString()}, archive=${sigCheck.archiveSignersSha256.joinToString()}"
                )
                recordFailure(sigFailStatus, effectiveUpdate)
                installLog.emitStatus(sigFailStatus)
                refreshNotification(force = true)
                return null
            }

            if (!bypassPairipGuard && PlayIntegrityProtectionDetector.hasPairipProtection(readyFiles)) {
                AppJournal.record(
                    "Security",
                    "Blocked install for ${effectiveUpdate.packageName} v${effectiveUpdate.version} (${effectiveUpdate.source.name}): downloaded APK contains Google Play Automatic Integrity Protection (Pairip). Update via Google Play Store."
                )
                runCatching { stagingDir.deleteRecursively() }
                knownUpdatesById.remove(update.id)
                removeTask(update.id)
                installLog.emitProgress(AppInstallProgress(update.id, 0L))
                val appLabel = effectiveUpdate.name.ifBlank { effectiveUpdate.packageName }
                val pairipFailStatus = AppInstallStatus(
                    success = false,
                    id = update.id,
                    snack = true,
                    failureReason = InstallFailureReason.PLAY_INTEGRITY_PROTECTED,
                    packageName = effectiveUpdate.packageName,
                    appName = effectiveUpdate.name,
                    sourceName = effectiveUpdate.source.name,
                    userMessage = runCatching {
                        stringer.get(R.string.install_failure_play_integrity_protected, appLabel)
                    }.getOrNull()?.takeIf { it.isNotBlank() }
                        ?: "$appLabel uses Google Play Integrity Protection (Pairip). Update it via Google Play Store.",
                    technicalDetail = "Google Play Automatic Integrity Protection (Pairip) detected in staged APK"
                )
                recordFailure(pairipFailStatus, effectiveUpdate)
                installLog.emitStatus(pairipFailStatus)
                refreshNotification(force = true)
                return null
            }

            return PreparedInstallTask(
                update = effectiveUpdate,
                readyFiles = readyFiles,
                expectedSha256 = expectedSha256,
                stagingDir = stagingDir,
                allowPlayOriginFallback = bypassPairipGuard
            )
        } catch (cancelled: CancellationException) {
            if (!File(stagingDir, Downloader.READY_MARKER_FILE).exists()) {
                runCatching { stagingDir.deleteRecursively() }
            }
            removeTask(update.id)
            refreshNotification(force = true)
            throw cancelled
        } catch (challenge: ApkMirrorChallengeFallbackException) {
            AppJournal.record("ApkMirror", "Cloudflare challenge fallback to browser for ${effectiveUpdate.packageName} (no alternative source)")
            if (!File(stagingDir, Downloader.READY_MARKER_FILE).exists()) {
                runCatching { stagingDir.deleteRecursively() }
            }
            val appLabel = effectiveUpdate.name.ifBlank { effectiveUpdate.packageName }
            val wasSaveOnly = saveOnlyTaskIds.remove(update.id) || activeTasks[update.id]?.isSaveOnly == true
            val isSingleForegroundAttempt = (isAppInForegroundOverride?.invoke() ?: AppLifecycleTracker.isAppInForeground) && activeTasks.size <= 1
            val detailMsg = runCatching {
                stringer.get(R.string.install_failure_apkmirror_cloudflare_detail, appLabel)
            }.getOrNull()?.takeIf { it.isNotBlank() }
                ?: "$appLabel is protected by an interactive Cloudflare check on APKMirror and no alternative direct source is available."
            val cfStatus = AppInstallStatus(
                success = false,
                id = update.id,
                snack = !isSingleForegroundAttempt,
                failureReason = InstallFailureReason.APKMIRROR_CLOUDFLARE_BLOCKED,
                packageName = effectiveUpdate.packageName,
                appName = effectiveUpdate.name,
                sourceName = effectiveUpdate.source.name,
                userMessage = detailMsg,
                technicalDetail = "Cloudflare interactive security challenge on APKMirror (${challenge.fallbackUrl}); no alternative direct source available",
                isSaveOnly = wasSaveOnly,
                fallbackUrl = challenge.fallbackUrl
            )
            recordFailure(cfStatus, effectiveUpdate)
            if (isSingleForegroundAttempt) {
                val snackMsg = runCatching {
                    stringer.get(R.string.apkmirror_challenge_fallback_named, appLabel)
                }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: runCatching { stringer.get(R.string.apkmirror_challenge_fallback) }.getOrDefault("APKMirror security challenge detected. Opening browser…")
                snackBar.emit(TextSnack(snackMsg, visualType = com.apkup.data.snack.SnackVisualType.WARNING))
                com.apkup.util.ExternalUpdateTracker.markOpened(effectiveUpdate, prefs = prefs)
                appContext.openUrl(challenge.fallbackUrl)
            }
            knownUpdatesById.remove(update.id)
            removeTask(update.id)
            installLog.emitStatus(cfStatus)
            refreshNotification(force = true)
            return null
        } catch (resolutionErr: ApkMirrorDirectResolutionException) {
            AppJournal.record("ApkMirror", "Resolution failed (${resolutionErr.message ?: "error"}) for ${effectiveUpdate.packageName}; browser fallback")
            if (!File(stagingDir, Downloader.READY_MARKER_FILE).exists()) {
                runCatching { stagingDir.deleteRecursively() }
            }
            val isSingleForegroundAttempt = (isAppInForegroundOverride?.invoke() ?: AppLifecycleTracker.isAppInForeground) && activeTasks.size <= 1
            if (isSingleForegroundAttempt) {
                snackBar.emit(TextSnack(stringer.get(R.string.apkmirror_resolution_failed_fallback), visualType = com.apkup.data.snack.SnackVisualType.WARNING))
                com.apkup.util.ExternalUpdateTracker.markOpened(effectiveUpdate, prefs = prefs)
                appContext.openUrl(resolutionErr.fallbackUrl)
            }
            knownUpdatesById.remove(update.id)
            removeTask(update.id)
            installLog.emitStatus(AppInstallStatus(success = false, id = update.id, snack = false))
            refreshNotification(force = true)
            return null
        } catch (integrityErr: ApkIntegrityException) {
            if (com.apkup.BuildConfig.DEBUG) {
                Log.e(TAG, "APK integrity check failed for ${update.packageName} (${integrityErr.reason}): ${integrityErr.message}")
            }
            AppJournal.record(
                "Security",
                "APK integrity failed for ${update.packageName} v${update.version} (${update.source.name}, reason=${integrityErr.reason}): ${integrityErr.message.orEmpty()}"
            )
            runCatching { stagingDir.deleteRecursively() }
            val wasSaveOnly = saveOnlyTaskIds.remove(update.id) || activeTasks[update.id]?.isSaveOnly == true
            val isSigMismatch = integrityErr.reason == ApkIntegrityException.Reason.SIGNATURE_MISMATCH
            if (isSigMismatch && !wasSaveOnly && !integrityErr.isInternalVerifierError) {
                val installedSha = ApkSignatureVerifier.getInstalledPrimarySha256(appContext, update.packageName)
                recordIncompatibleRepoIfApplicable(update, installedSha)
            }
            val mappedReason = when (integrityErr.reason) {
                ApkIntegrityException.Reason.SIGNATURE_MISMATCH -> InstallFailureReason.SIGNATURE_MISMATCH
                ApkIntegrityException.Reason.INVALID_ARCHIVE -> InstallFailureReason.INTEGRITY_INVALID_ARCHIVE
                ApkIntegrityException.Reason.HASH_MISMATCH -> InstallFailureReason.INTEGRITY_HASH_MISMATCH
                ApkIntegrityException.Reason.PACKAGE_MISMATCH -> InstallFailureReason.INTEGRITY_PACKAGE_MISMATCH
                ApkIntegrityException.Reason.VERSION_DOWNGRADE -> InstallFailureReason.INTEGRITY_DOWNGRADE
            }
            val userMsg = when (integrityErr.reason) {
                ApkIntegrityException.Reason.SIGNATURE_MISMATCH ->
                    if (wasSaveOnly || integrityErr.isInternalVerifierError) {
                        runCatching { stringer.get(R.string.install_error_integrity_failed) }.getOrNull()
                    } else {
                        runCatching { stringer.get(R.string.install_failure_signature_mismatch, update.name.ifBlank { update.packageName }) }.getOrNull()
                    }
                ApkIntegrityException.Reason.HASH_MISMATCH ->
                    runCatching { stringer.get(R.string.install_error_hash_mismatch) }.getOrNull()
                ApkIntegrityException.Reason.VERSION_DOWNGRADE ->
                    runCatching { stringer.get(R.string.install_error_downgrade_blocked) }.getOrNull()
                ApkIntegrityException.Reason.INVALID_ARCHIVE,
                ApkIntegrityException.Reason.PACKAGE_MISMATCH ->
                    runCatching { stringer.get(R.string.install_error_integrity_failed) }.getOrNull()
            }
            if (wasSaveOnly) {
                val saveErrMsg = runCatching { stringer.get(R.string.apk_save_error) }.getOrDefault("")
                val msg = formatSaveOnlyIntegrityErrorMessage(saveErrMsg, userMsg)
                snackBar.emit(TextSnack(msg, visualType = com.apkup.data.snack.SnackVisualType.ERROR))
            }
            knownUpdatesById.remove(update.id)
            removeTask(update.id)
            installLog.emitProgress(AppInstallProgress(update.id, 0L))
            val integrityFailStatus = AppInstallStatus(
                success = false,
                id = update.id,
                snack = !wasSaveOnly,
                failureReason = mappedReason,
                packageName = update.packageName,
                appName = update.name,
                sourceName = update.source.name,
                userMessage = userMsg,
                technicalDetail = "${integrityErr.reason}: ${integrityErr.message.orEmpty()}",
                isSaveOnly = wasSaveOnly,
                isInternalVerifierError = integrityErr.isInternalVerifierError
            )
            recordFailure(integrityFailStatus, update)
            installLog.emitStatus(integrityFailStatus)
            refreshNotification(force = true)
            return null
        } catch (extractErr: ApkmExtractionException) {
            if (com.apkup.BuildConfig.DEBUG) {
                Log.e(TAG, "APKM extraction failed for ${update.packageName} (${extractErr.reason}): ${extractErr.message}")
            }
            AppJournal.record(
                "Security",
                "APKM extraction failed for ${update.packageName} v${update.version} (${update.source.name}, reason=${extractErr.reason}): ${extractErr.message.orEmpty()}"
            )
            runCatching { stagingDir.deleteRecursively() }
            val wasSaveOnly = saveOnlyTaskIds.remove(update.id) || activeTasks[update.id]?.isSaveOnly == true
            val userMsg = runCatching { stringer.get(R.string.install_error_integrity_failed) }.getOrNull()
            if (wasSaveOnly) {
                val saveErrMsg = runCatching { stringer.get(R.string.apk_save_error) }.getOrDefault("")
                val msg = formatSaveOnlyIntegrityErrorMessage(saveErrMsg, userMsg)
                snackBar.emit(TextSnack(msg, visualType = com.apkup.data.snack.SnackVisualType.ERROR))
            }
            knownUpdatesById.remove(update.id)
            removeTask(update.id)
            installLog.emitProgress(AppInstallProgress(update.id, 0L))
            val extractFailStatus = AppInstallStatus(
                success = false,
                id = update.id,
                snack = !wasSaveOnly,
                failureReason = InstallFailureReason.INTEGRITY_INVALID_ARCHIVE,
                packageName = update.packageName,
                appName = update.name,
                sourceName = update.source.name,
                userMessage = userMsg,
                technicalDetail = "${extractErr.reason}: ${extractErr.message.orEmpty()}",
                isSaveOnly = wasSaveOnly
            )
            recordFailure(extractFailStatus, update)
            installLog.emitStatus(extractFailStatus)
            refreshNotification(force = true)
            return null
        } catch (error: Throwable) {
            if (com.apkup.BuildConfig.DEBUG) {
                Log.e(TAG, "Download/install failed for ${update.packageName}: ${error.message}")
            }
            AppJournal.record("Download", "Failed for ${update.packageName} (${update.source.name}): ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
            if (error is SecurityException || !File(stagingDir, Downloader.READY_MARKER_FILE).exists()) {
                runCatching { stagingDir.deleteRecursively() }
            }
            val wasSaveOnly = saveOnlyTaskIds.remove(update.id) || activeTasks[update.id]?.isSaveOnly == true
            val classifiedReason = classifyThrowableFailureReason(error, isInstallPhase = false)
            val localizedGuidance = runCatching {
                stringer.get(resolveFailureGuidanceRes(classifiedReason))
            }.getOrNull()
            val genericFailStatus = AppInstallStatus(
                success = false,
                id = update.id,
                snack = true,
                failureReason = classifiedReason,
                packageName = update.packageName,
                appName = update.name,
                sourceName = update.source.name,
                userMessage = localizedGuidance,
                technicalDetail = "${error.javaClass.simpleName}: ${error.message.orEmpty()}",
                isSaveOnly = wasSaveOnly
            )
            recordFailure(genericFailStatus, update)
            knownUpdatesById.remove(update.id)
            removeTask(update.id)
            installLog.emitStatus(genericFailStatus)
            refreshNotification(force = true)
            return null
        }
    }

    private suspend fun executeVerifiedInstall(prepared: PreparedInstallTask) = installExecutionMutex.withLock {
        val update = prepared.update
        val readyFiles = prepared.readyFiles
        val stagingDir = prepared.stagingDir
        try {
            if (isDraining.get() && !activeTasks.containsKey(update.id)) {
                return@withLock
            }
            val totalPayloadSize = readyFiles.sumOf { it.length() }
            mutateTask(update.id) {
                it.copy(
                    isQueued = false,
                    isResolvingLink = false,
                    isWaitingForInstall = false,
                    isInstalling = true,
                    progress = totalPayloadSize,
                    total = totalPayloadSize
                )
            }
            refreshNotification(force = true)

            val parts = readyFiles.map { file ->
                InstallPart(
                    name = file.name,
                    sizeBytes = file.length(),
                    expectedSha256 = prepared.expectedSha256,
                    backingFile = file,
                    openStream = { file.inputStream() }
                )
            }

            if (update.oldVersionCode >= 0L && prefs.enableRollbackBackups.get()) {
                val maxBudgetBytes = com.apkup.util.RollbackBackupManager.budgetMbToBytes(
                    prefs.rollbackMaxBudgetMb.get()
                )
                val maxAgeDays = com.apkup.util.RollbackBackupManager.normalizeMaxAgeDays(
                    prefs.rollbackMaxAgeDays.get()
                )
                effectiveRollbackBackupManager
                    .backupInstalledPackageBeforeUpdate(
                        packageName = update.packageName,
                        maxTotalBytes = maxBudgetBytes,
                        maxAgeDays = maxAgeDays
                    )
            }
            prefs.recordOriginalInstallOriginIfAbsent(update.packageName, update.installOrigin)
            val started = installer.installParts(
                id = update.id,
                packageName = update.packageName,
                parts = parts,
                allowPlayOriginFallback = prepared.allowPlayOriginFallback
            )
            AppJournal.record(
                "Install",
                "Submitted ${update.packageName} v${update.version} (${update.source.name}, started=$started)"
            )
        } catch (cancelled: CancellationException) {
            if (!File(stagingDir, Downloader.READY_MARKER_FILE).exists()) {
                runCatching { stagingDir.deleteRecursively() }
            }
            removeTask(update.id)
            refreshNotification(force = true)
            throw cancelled
        } catch (error: Throwable) {
            if (com.apkup.BuildConfig.DEBUG) {
                Log.e(TAG, "Install failed for ${update.packageName}: ${error.message}")
            }
            AppJournal.record("Install", "Failed for ${update.packageName} (${update.source.name}): ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
            if (error is SecurityException || !File(stagingDir, Downloader.READY_MARKER_FILE).exists()) {
                runCatching { stagingDir.deleteRecursively() }
            }
            val classifiedReason = classifyThrowableFailureReason(error, isInstallPhase = true)
            val localizedGuidance = runCatching {
                stringer.get(resolveFailureGuidanceRes(classifiedReason))
            }.getOrNull()
            val installFailStatus = AppInstallStatus(
                success = false,
                id = update.id,
                snack = true,
                failureReason = classifiedReason,
                packageName = update.packageName,
                appName = update.name,
                sourceName = update.source.name,
                userMessage = localizedGuidance,
                technicalDetail = "${error.javaClass.simpleName}: ${error.message.orEmpty()}"
            )
            recordFailure(installFailStatus, update)
            knownUpdatesById.remove(update.id)
            removeTask(update.id)
            installLog.emitStatus(installFailStatus)
            refreshNotification(force = true)
        } finally {
            mutateTask(update.id) { task ->
                if (task.isInstalling) task.copy(isInstalling = false) else task
            }
        }
    }

    private suspend fun downloadUpdateFiles(
        update: AppUpdate,
        stagingDir: File,
        onProgress: (current: Long, total: Long) -> Unit
    ): List<File> {
        val callTag = "update_${update.id}"
        return when (val link = update.link) {
            Link.Empty -> throw IOException("Empty download link for ${update.packageName}")
            is Link.Play -> {
                val playFiles = link.getInstallFiles()
                if (playFiles.isEmpty()) {
                    throw IOException("No Play Store APK files returned for ${update.packageName}")
                }
                val sortedFiles = playFiles.sortedWith(
                    compareByDescending<AppFile> { it.type == AppFile.Type.BASE }
                        .thenBy { it.name }
                )
                var totalBytes = sortedFiles.sumOf { it.size.coerceAtLeast(0L) }
                var downloadedBytes = 0L
                onProgress(0L, totalBytes)

                sortedFiles.mapIndexed { index, playFile ->
                    val partName = if (playFile.type == AppFile.Type.BASE) {
                        "base.apk"
                    } else {
                        ApkIntegrityVerifier.sanitizePartFileName(playFile.name, index.coerceAtLeast(1))
                    }
                    val targetFile = File(stagingDir, partName)
                    downloader.downloadToFileOrThrow(
                        url = playFile.url,
                        targetFile = targetFile,
                        callTag = callTag,
                        onContentLength = { cl ->
                            if (totalBytes <= 0L && cl > 0L) {
                                totalBytes = cl
                            }
                        },
                        onBytesRead = { chunk ->
                            downloadedBytes += chunk
                            onProgress(downloadedBytes, totalBytes)
                        }
                    )
                    targetFile
                }
            }
            is Link.Url -> {
                if (link.link.isBlank()) {
                    throw IOException("Blank download URL for ${update.packageName}")
                }
                if (update.source == ApkMirrorSource) {
                    when (val resolution = apkMirrorResolver.resolveDirectDownload(link.link, callTag, update.packageName)) {
                        is ApkMirrorResolutionResult.CloudflareBlocked -> {
                            throw ApkMirrorChallengeFallbackException(resolution.fallbackUrl)
                        }
                        is ApkMirrorResolutionResult.Failed -> {
                            throw ApkMirrorDirectResolutionException(
                                resolution.fallbackUrl,
                                resolution.error.message ?: "APKMirror direct resolution failed"
                            )
                        }
                        is ApkMirrorResolutionResult.Success -> {
                            val isApkmHint = resolution.isApkm || resolution.filename.endsWith(".apkm", ignoreCase = true)
                            val tempPayload = File(stagingDir, if (isApkmHint) "bundle.apkm" else "download.bin")
                            var totalBytes = link.size
                            var downloadedBytes = 0L
                            onProgress(0L, totalBytes)

                            downloader.downloadToFileOrThrow(
                                url = resolution.directUrl,
                                targetFile = tempPayload,
                                callTag = callTag,
                                onContentLength = { cl ->
                                    if (cl > 0L) totalBytes = cl
                                },
                                onBytesRead = { chunk ->
                                    downloadedBytes += chunk
                                    onProgress(downloadedBytes, totalBytes)
                                }
                            )
                            (update.link as? Link.Url)?.expectedSha256?.takeIf { it.isNotBlank() }?.let { expectedBundleSha ->
                                try {
                                    ApkIntegrityVerifier.verifyFileSha256(tempPayload, expectedBundleSha)
                                } catch (t: Throwable) {
                                    tempPayload.delete()
                                    throw t
                                }
                            }
                            if (ApkmExtractor.isApkmArchive(tempPayload)) {
                                val extractedFiles = ApkmExtractor.extractApkm(tempPayload, stagingDir)
                                tempPayload.delete()
                                extractedFiles
                            } else {
                                val baseApk = File(stagingDir, "base.apk")
                                if (tempPayload != baseApk) {
                                    if (baseApk.exists()) baseApk.delete()
                                    tempPayload.renameTo(baseApk)
                                }
                                listOf(baseApk)
                            }
                        }
                    }
                } else {
                    var totalBytes = link.size
                    var downloadedBytes = 0L
                    onProgress(0L, totalBytes)
                    val tempFile = File(stagingDir, "base.apk.part")
                    val targetFile = File(stagingDir, "base.apk")
                    try {
                        downloader.downloadToFileOrThrow(
                            url = link.link,
                            targetFile = tempFile,
                            callTag = callTag,
                            onContentLength = { cl ->
                                if (cl > 0L) totalBytes = cl
                            },
                            onBytesRead = { chunk ->
                                downloadedBytes += chunk
                                onProgress(downloadedBytes, totalBytes)
                            }
                        )
                    } catch (e: Throwable) {
                        runCatching { tempFile.delete() }
                        throw e
                    }
                    if (targetFile.exists()) targetFile.delete()
                    if (!tempFile.renameTo(targetFile)) {
                        tempFile.copyTo(targetFile, overwrite = true)
                        tempFile.delete()
                    }
                    listOf(targetFile)
                }
            }
        }
    }

    private fun observeInstallEvents() {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            installLog.progress().collectLatest { prog ->
                try {
                    val updated = mutateTask(prog.id) { task ->
                        task.copy(
                            progress = prog.progress ?: task.progress,
                            total = prog.total ?: task.total
                        )
                    }
                    if (updated != null && updated.isInstalling) {
                        refreshNotification(force = false)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    runCatching { Log.e(TAG, "Install progress observer error", t) }
                }
            }
        }

        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            installLog.status().collect { status ->
                try {
                    if (status.isSelfUpdate) return@collect
                    if (status.success) {
                        runCatching {
                            DownloadStorageManager.getStagingDir(appContext, status.id).deleteRecursively()
                        }
                        val resolvedSuccessPkg = status.packageName
                            .ifBlank { knownUpdatesById[status.id]?.packageName.orEmpty() }
                            .ifBlank { activeTasks[status.id]?.packageName.orEmpty() }
                        clearFailureForSuccess(status, resolvedSuccessPkg)
                        activeTasks[status.id]?.let { completedTask ->
                            if (completedTasks.none { it.id == completedTask.id }) {
                                completedTasks.add(
                                    0,
                                    completedTask.copy(
                                        isInstalling = false,
                                        isQueued = false,
                                        isWaitingForInstall = false,
                                        isResolvingLink = false
                                    )
                                )
                                _completedTasksFlow.value = completedTasks.toList()
                            }
                        }
                        if (status.snack) {
                            knownUpdatesById.remove(status.id)?.let { finishedUpdate ->
                                val mode = when {
                                    installer.isShizukuReady() -> UpdateInstallMode.MANUAL_SHIZUKU
                                    installer.isRootReady() -> UpdateInstallMode.MANUAL_ROOT
                                    else -> UpdateInstallMode.MANUAL
                                }
                                val binding = repoMappingManager.getBinding(finishedUpdate.packageName)
                                    ?: prefs.readCustomRepoBindingsSafe()[finishedUpdate.packageName]
                                prefs.recordUpdateHistory(
                                    buildUpdateHistoryEntry(
                                        update = finishedUpdate,
                                        installMode = mode,
                                        repoBinding = binding
                                    )
                                )
                            }
                        } else {
                            knownUpdatesById.remove(status.id)
                        }
                    } else {
                        val failedUpdate = knownUpdatesById.remove(status.id)
                        if (status.failureReason == InstallFailureReason.SIGNATURE_MISMATCH) {
                            runCatching {
                                DownloadStorageManager.getStagingDir(appContext, status.id).deleteRecursively()
                            }
                            if (failedUpdate != null && !status.isSaveOnly && !status.isInternalVerifierError) {
                                val installedSha = ApkSignatureVerifier.getInstalledPrimarySha256(
                                    appContext,
                                    failedUpdate.packageName
                                )
                                recordIncompatibleRepoIfApplicable(failedUpdate, installedSha)
                            }
                        }
                        if (failedUpdate != null) {
                            recordFailure(status, failedUpdate)
                        } else if ((status.failureReason != null || status.packageName.isNotBlank()) && !isAlreadyRecorded(status)) {
                            recordFailure(status, null)
                        }
                        installer.finish(status.id)
                    }
                    removeTask(status.id)
                    refreshNotification(force = true)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    runCatching { Log.e(TAG, "Install status observer error", t) }
                }
            }
        }
    }

    private fun recordIncompatibleRepoIfApplicable(update: AppUpdate, installedSha256: String?) {
        if (update.source != GitHubSource && update.source != GitLabSource && update.source != CodebergSource) return
        val binding = repoMappingManager.getBinding(update.packageName)
            ?: (update.link as? Link.Url)?.link?.let { repoMappingManager.parseRepoUrl(it) }
            ?: return
        repoMappingManager.markSignatureIncompatible(update.packageName, binding, installedSha256)
    }

    private fun computeDynamicBatchPosition(activeId: Int?): Pair<Int, Int> {
        val doneCount = completedTasks.size
        val remainingCount = taskOrder.size
        val total = (doneCount + remainingCount).coerceAtLeast(1)
        val offsetInRemaining = if (activeId != null) {
            taskOrder.indexOf(activeId).takeIf { it >= 0 } ?: 0
        } else {
            0
        }
        val current = (doneCount + offsetInRemaining + 1).coerceIn(1, total)
        return current to total
    }

    private fun publishActiveTasks() {
        synchronized(enqueueLock) {
            val ordered = linkedMapOf<Int, DownloadTaskState>()
            for (id in taskOrder) {
                activeTasks[id]?.let { ordered[id] = it }
            }
            for ((id, task) in activeTasks) {
                if (!ordered.containsKey(id)) {
                    ordered[id] = task
                }
            }
            _activeTasksFlow.value = ordered
            _batchProgressFlow.value = if (ordered.isEmpty()) {
                null
            } else {
                BatchProgressCalculator.calculate(
                    activeTasks = ordered.values,
                    completedTasks = completedTasks,
                    batchStartedAtMs = batchStartedAtMs
                )
            }
        }
    }

    private fun mutateTask(id: Int, transform: (DownloadTaskState) -> DownloadTaskState): DownloadTaskState? =
        synchronized(enqueueLock) {
            val updated = activeTasks.computeIfPresent(id) { _, existing -> transform(existing) }
            if (updated != null) {
                publishActiveTasks()
            }
            updated
        }

    internal fun hasSaveOnlyTask(id: Int): Boolean = id in saveOnlyTaskIds

    private fun removeTask(id: Int) {
        synchronized(enqueueLock) {
            saveOnlyTaskIds.remove(id)
            dispatchedTaskIds.remove(id)
            activeTasks.remove(id)
            taskOrder.remove(id)
            publishActiveTasks()
            downloadQueueSignal.trySend(Unit)
        }
        if (activeTasks.isEmpty()) {
            runCatching { notificationManager.cancel() }
        }
    }

    private fun selectNotificationTaskId(): Int? =
        taskOrder.firstOrNull { id ->
            val task = activeTasks[id]
            task != null && task.isInstalling && !task.isSaveOnly
        }
            ?: taskOrder.firstOrNull { id -> activeTasks[id]?.isInstalling == true }
            ?: taskOrder.firstOrNull { id ->
                val task = activeTasks[id]
                task != null && !task.isQueued && !task.isWaitingForInstall
            }
            ?: taskOrder.firstOrNull { id -> activeTasks[id]?.isWaitingForInstall == true }
            ?: taskOrder.firstOrNull()

    private fun refreshNotification(force: Boolean) {
        val currentActiveId = selectNotificationTaskId()

        if (currentActiveId == null) {
            runCatching { notificationManager.cancel() }
            return
        }

        val activeTask = activeTasks[currentActiveId] ?: return
        val batchSummary = _batchProgressFlow.value
        val (batchIndex, batchTotal) = computeDynamicBatchPosition(currentActiveId)

        val percent = batchSummary?.overallPercent ?: if (activeTask.total > 0L) {
            ((activeTask.progress * 100) / activeTask.total).toInt().coerceIn(0, 100)
        } else {
            0
        }

        val now = System.currentTimeMillis()
        if (!force && now - lastNotificationRefreshMs < 500L) {
            return
        }
        if (notificationManager.shouldThrottle(percent, force)) {
            return
        }
        lastNotificationRefreshMs = now

        runCatching {
            val notification = notificationManager.buildNotification(
                appName = activeTask.appName,
                currentBytes = activeTask.progress,
                totalBytes = activeTask.total,
                isInstalling = activeTask.isInstalling,
                activeUpdateId = activeTask.id,
                batchIndex = batchIndex,
                batchTotal = batchTotal,
                isResolvingLink = activeTask.isResolvingLink,
                batchSummary = batchSummary,
                isSaveOnly = activeTask.isSaveOnly,
                isWaitingForInstall = activeTask.isWaitingForInstall
            )
            val promoter = foregroundPromoterRef.get()
            if (promoter != null) {
                promoter(notification)
            } else {
                notificationManager.update(notification)
            }
        }
    }
}

internal fun formatSaveOnlyIntegrityErrorMessage(saveError: String, causeMessage: String?): String {
    val base = saveError.trim()
    val cause = causeMessage?.trim().orEmpty()
    return when {
        base.isNotEmpty() && cause.isNotEmpty() -> "$base — $cause"
        cause.isNotEmpty() -> cause
        else -> base
    }
}

internal fun formatApkExportFailureDetail(exportResult: ApkExportResult): String {
    fun normalizeSegment(value: String?, maxLength: Int): String? {
        val normalized = value?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
        if (normalized.isEmpty()) return null
        return if (normalized.length <= maxLength) {
            normalized
        } else {
            normalized.take(maxLength - 1).trimEnd() + "…"
        }
    }

    val destination = normalizeSegment(exportResult.displayLocation, maxLength = 110).orEmpty()
    val parts = buildList {
        add("destination=$destination")
        normalizeSegment(exportResult.errorMessage, maxLength = 120)?.let { add("error=$it") }
        normalizeSegment(exportResult.safErrorReason, maxLength = 120)?.let { add("safError=$it") }
    }
    return "Export failed (${parts.joinToString(", ")})"
}

