package com.apkup.worker

/**
 * A periodic WorkManager background job that checks for updates of installed apps.
 * It silently connects to the configured repositories (GitHub, Play Store, etc.) in the background,
 * compares versions, and triggers a system notification or autonomous Shizuku installation if new updates are available.
 */
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.apkup.data.ui.UpdateCheckResult
import com.apkup.data.ui.isMeaningfulVersionUpgrade
import com.apkup.data.ui.isWatchedApp
import com.apkup.prefs.Prefs
import com.apkup.repository.ApkMirrorResolver
import com.apkup.repository.RepoMappingManager
import com.apkup.repository.UpdatesRepository
import com.apkup.util.DownloadStorageManager
import com.apkup.util.Downloader
import com.apkup.util.SessionInstaller
import com.apkup.util.UpdatesNotification
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.util.concurrent.TimeUnit
import kotlin.random.Random

class UpdatesWorker(
    context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams), KoinComponent {

    companion object : KoinComponent {
        internal const val TAG = "UpdatesWorker"
        internal const val WINDOW_CATCHUP_WORK_NAME = "UpdatesWorkerWindowCatchUp"
        const val KEY_USER_INITIATED = "user_initiated"
        private val prefs: Prefs by inject()

        internal fun cancel(cancelUnique: (String) -> Unit) {
            cancelUnique(TAG)
            cancelUnique(WINDOW_CATCHUP_WORK_NAME)
        }

        fun cancel(workManager: WorkManager) {
            cancel { name -> workManager.cancelUniqueWork(name) }
        }

        internal fun scheduleWindowCatchUp(
            delayMinutes: Int,
            wifiOnly: Boolean,
            enqueueUnique: (String, ExistingWorkPolicy, OneTimeWorkRequest) -> Unit
        ) {
            val safeMinutes = delayMinutes.coerceAtLeast(1)
            val delayMillis = safeMinutes * 60_000L + 30_000L
            val networkType = if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(networkType)
                .build()
            val request = OneTimeWorkRequestBuilder<UpdatesWorker>()
                .setConstraints(constraints)
                .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
                .build()
            enqueueUnique(
                WINDOW_CATCHUP_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }

        fun scheduleWindowCatchUp(workManager: WorkManager, delayMinutes: Int) {
            scheduleWindowCatchUp(
                delayMinutes = delayMinutes,
                wifiOnly = prefs.backgroundCheckWifiOnly.get()
            ) { name, policy, request ->
                workManager.enqueueUniqueWork(name, policy, request)
            }
        }

        /**
         * Schedules periodic background update checks (`MED-13`).
         * @param replaceExisting Pass `false` (`ExistingPeriodicWorkPolicy.KEEP`) on routine app startups
         * so the existing timer isn't reset; pass `true` (`ExistingPeriodicWorkPolicy.UPDATE`) when the user
         * explicitly modifies interval or Wi-Fi constraints in Settings.
         */
        internal fun schedulePeriodicLaunch(
            rawIntervalHours: Int,
            wifiOnly: Boolean,
            useApkMirror: Boolean,
            replaceExisting: Boolean = false,
            jitterProvider: (boundExclusiveMillis: Long) -> Long = { bound -> Random.nextLong(0L, bound) },
            enqueuePeriodic: (String, ExistingPeriodicWorkPolicy, androidx.work.PeriodicWorkRequest) -> Unit
        ) {
            val intervalHours = resolvePeriodicIntervalHours(rawIntervalHours)
            val jitterBound = if (useApkMirror) 45L * 60L * 1_000L else 10L * 60L * 1_000L
            val jitterMillis = jitterProvider(jitterBound)
            val initialDelayMillis = (intervalHours * 60L * 60L * 1_000L / 2L + jitterMillis)
                .coerceAtLeast(15L * 60L * 1_000L)
            val networkType = if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(networkType)
                .build()
            val request = PeriodicWorkRequestBuilder<UpdatesWorker>(intervalHours, TimeUnit.HOURS)
                .setConstraints(constraints)
                .setInitialDelay(initialDelayMillis, TimeUnit.MILLISECONDS)
                .build()
            val policy = if (replaceExisting) {
                ExistingPeriodicWorkPolicy.UPDATE
            } else {
                ExistingPeriodicWorkPolicy.KEEP
            }
            enqueuePeriodic(TAG, policy, request)
        }

        fun launch(workManager: WorkManager, replaceExisting: Boolean = false) {
            schedulePeriodicLaunch(
                rawIntervalHours = prefs.backgroundCheckIntervalHours.get(),
                wifiOnly = prefs.backgroundCheckWifiOnly.get(),
                useApkMirror = prefs.useApkMirror.get(),
                replaceExisting = replaceExisting
            ) { name, policy, request ->
                workManager.enqueueUniquePeriodicWork(name, policy, request)
            }
        }

        internal fun scheduleImmediateLaunch(
            enqueueUnique: (String, ExistingWorkPolicy, OneTimeWorkRequest) -> Unit
        ) {
            val request = OneTimeWorkRequestBuilder<UpdatesWorker>()
                .setInputData(workDataOf(KEY_USER_INITIATED to true))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            enqueueUnique(
                "${TAG}_immediate",
                ExistingWorkPolicy.REPLACE,
                request
            )
        }

        fun launchImmediate(workManager: WorkManager) {
            scheduleImmediateLaunch { name, policy, request ->
                workManager.enqueueUniqueWork(name, policy, request)
            }
        }

        internal fun scheduleAutoUpdateFollowUp(
            workManager: WorkManager,
            summary: AutoUpdateExecutionSummary,
            wifiOnly: Boolean,
            chargingOnly: Boolean
        ): ShizukuAutoUpdateWorker.FollowUpSchedule = ShizukuAutoUpdateWorker.enqueueFollowUp(
            workManager = workManager,
            summary = summary,
            wifiOnly = wifiOnly,
            chargingOnly = chargingOnly,
            continuationChunk = 0,
            deferredRetryAttempt = 0
        )

        internal fun scheduleAutoUpdateFollowUp(
            summary: AutoUpdateExecutionSummary,
            wifiOnly: Boolean,
            chargingOnly: Boolean,
            enqueueWork: (workName: String, policy: ExistingWorkPolicy, request: OneTimeWorkRequest) -> Unit
        ): ShizukuAutoUpdateWorker.FollowUpSchedule = ShizukuAutoUpdateWorker.enqueueFollowUp(
            summary = summary,
            wifiOnly = wifiOnly,
            chargingOnly = chargingOnly,
            continuationChunk = 0,
            deferredRetryAttempt = 0,
            enqueueWork = enqueueWork
        )

        internal suspend fun executeUpdatesWork(
            userInitiated: Boolean,
            runAttemptCount: Int,
            prefs: Prefs,
            nowMinuteOfDayProvider: (() -> Int)? = null,
            checkTimeoutMs: Long = 90_000L,
            updatesFlowProvider: () -> kotlinx.coroutines.flow.Flow<UpdateCheckResult<com.apkup.data.ui.AppUpdate>>,
            onScheduleWindowCatchUp: (delayMinutes: Int) -> Unit,
            onShowCheckProgress: (checkedApps: Int?, totalApps: Int?, activeSource: String?) -> Unit,
            onShowUpdateCheckFailed: () -> Unit,
            onShowUpdateNotification: (count: Int) -> Unit,
            onShowUpToDate: () -> Unit,
            onCancelCheckProgress: () -> Unit,
            onNotifyWidgetChanged: () -> Unit,
            safetyStatusProvider: (List<com.apkup.data.ui.AppUpdate>) -> com.apkup.util.BatchSafetyStatus,
            constraintsMetProvider: (wifiOnly: Boolean, chargingOnly: Boolean) -> Boolean,
            onRunInlineAutoInstall: suspend (updates: List<com.apkup.data.ui.AppUpdate>, wifiOnly: Boolean, chargingOnly: Boolean) -> Unit,
            onEnqueueDeferredAutoUpdate: (wifiOnly: Boolean, chargingOnly: Boolean) -> Unit
        ): Result {
            try {
                if (!prefs.hasCompletedOnboarding.get()) {
                    return Result.success()
                }
                val windowAllowed = if (nowMinuteOfDayProvider != null) {
                    prefs.isUpdateWindowAllowedNow(nowMinuteOfDayProvider())
                } else {
                    prefs.isUpdateWindowAllowedNow()
                }
                if (!userInitiated && !windowAllowed) {
                    val delayMins = if (nowMinuteOfDayProvider != null) {
                        prefs.minutesUntilNextUpdateWindow(nowMinuteOfDayProvider())
                    } else {
                        prefs.minutesUntilNextUpdateWindow()
                    }
                    if (delayMins > 0) {
                        onScheduleWindowCatchUp(delayMins)
                    }
                    return Result.success()
                }
                var finalResult: UpdateCheckResult<com.apkup.data.ui.AppUpdate>? = null
                withTimeoutOrNull(checkTimeoutMs) {
                    updatesFlowProvider().collect { emission ->
                        if (userInitiated && emission.isChecking) {
                            onShowCheckProgress(
                                emission.checkedApps,
                                emission.totalApps,
                                emission.activeSourceName
                            )
                        }
                        if (!emission.isChecking) {
                            finalResult = emission
                        }
                    }
                }
                val completed = finalResult ?: run {
                    if (userInitiated) {
                        onShowUpdateCheckFailed()
                    }
                    return if (runAttemptCount < 3) Result.retry() else Result.failure()
                }
                val versionsFilterActive = prefs.ignoreVersionsFilterActive.get()
                val notifiableUpdates = filterNotifiableUpdates(
                    result = completed,
                    ignoredVersionIds = if (versionsFilterActive) prefs.ignoredVersions.get() else emptyList(),
                    ignoredPackages = if (prefs.ignoreAppsFilterActive.get()) prefs.ignoredApps.get() else emptyList(),
                    ignoredVersionEntries = if (versionsFilterActive) prefs.readIgnoredVersionEntriesSafe() else emptyList()
                ).filterNot { prefs.isUpdateSnoozed(it.packageName, it.versionCode, it.version) }
                if (notifiableUpdates.isNotEmpty()) {
                    val autoInstallEnabled = (prefs.useShizukuInstaller.get() || prefs.useRootInstaller.get()) &&
                        prefs.autoInstallUpdates.get()
                    if (autoInstallEnabled) {
                        val wifiOnly = prefs.autoInstallWifiOnly.get()
                        val chargingOnly = prefs.autoInstallChargingOnly.get()
                        val safetyStatus = safetyStatusProvider(notifiableUpdates)
                        if (constraintsMetProvider(wifiOnly, chargingOnly) && !safetyStatus.hasAnyWarning) {
                            onRunInlineAutoInstall(notifiableUpdates, wifiOnly, chargingOnly)
                        } else if (safetyStatus.hasAnyWarning) {
                            onShowUpdateNotification(notifiableUpdates.size)
                            onEnqueueDeferredAutoUpdate(wifiOnly, chargingOnly)
                        } else {
                            if (userInitiated) {
                                onShowUpdateNotification(notifiableUpdates.size)
                            }
                            onEnqueueDeferredAutoUpdate(wifiOnly, chargingOnly)
                        }
                    } else {
                        onShowUpdateNotification(notifiableUpdates.size)
                    }
                } else if (userInitiated) {
                    if (completed.isCompleteFailure) {
                        onShowUpdateCheckFailed()
                    } else {
                        onShowUpToDate()
                    }
                }
                return if (completed.isCompleteFailure && runAttemptCount < 3) Result.retry() else Result.success()
            } finally {
                onCancelCheckProgress()
                onNotifyWidgetChanged()
            }
        }
    }

    private val updatesRepository: UpdatesRepository by inject()
    private val notification: UpdatesNotification by inject()
    private val downloader: Downloader by inject()
    private val apkMirrorResolver: ApkMirrorResolver by inject()
    private val installer: SessionInstaller by inject()
    private val repoMappingManager: RepoMappingManager by inject()
    private val rollbackBackupManager: com.apkup.util.RollbackBackupManager by inject()
    private val failureStore: UpdateFailureStore by inject()

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val progressNotification = notification.buildCheckProgressNotification()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                UpdatesNotification.CHECK_PROGRESS_NOTIFICATION_ID,
                progressNotification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(
                UpdatesNotification.CHECK_PROGRESS_NOTIFICATION_ID,
                progressNotification
            )
        }
    }

    override suspend fun doWork(): Result = executeUpdatesWork(
        userInitiated = inputData.getBoolean(KEY_USER_INITIATED, false),
        runAttemptCount = runAttemptCount,
        prefs = prefs,
        updatesFlowProvider = { updatesRepository.updates() },
        onScheduleWindowCatchUp = { delayMins ->
            scheduleWindowCatchUp(WorkManager.getInstance(applicationContext), delayMins)
        },
        onShowCheckProgress = { checked, total, activeSource ->
            notification.showCheckProgressNotification(
                checkedApps = checked,
                totalApps = total,
                activeSource = activeSource
            )
        },
        onShowUpdateCheckFailed = { notification.showUpdateCheckFailedNotification() },
        onShowUpdateNotification = { count -> notification.showUpdateNotification(count) },
        onShowUpToDate = { notification.showUpToDateNotification() },
        onCancelCheckProgress = { notification.cancelCheckProgressNotification() },
        onNotifyWidgetChanged = {
            com.apkup.widget.UpdatesWidgetProvider.notifyWidgetDataChanged(
                context = applicationContext,
                isChecking = false
            )
        },
        safetyStatusProvider = { notifiableUpdates ->
            val storageDir = DownloadStorageManager.getDownloadDir(applicationContext)
            com.apkup.util.checkUpdateSafetyStatus(
                context = applicationContext,
                storageDir = storageDir,
                updates = notifiableUpdates,
                isCachedReady = { candidate ->
                    downloader.hasReadyCachedApkMetadata(storageDir, candidate.id, candidate.versionCode)
                }
            )
        },
        constraintsMetProvider = { wifiOnly, chargingOnly ->
            areAutoInstallConstraintsMet(applicationContext, wifiOnly, chargingOnly)
        },
        onRunInlineAutoInstall = { notifiableUpdates, wifiOnly, chargingOnly ->
            val storageDir = DownloadStorageManager.getDownloadDir(applicationContext)
            val runner = ShizukuAutoUpdateRunner(
                storageBaseDir = storageDir,
                prefs = prefs,
                downloader = downloader,
                apkMirrorResolver = apkMirrorResolver,
                installer = installer,
                notification = notification,
                repoMappingManager = repoMappingManager,
                context = applicationContext,
                rollbackBackupManager = rollbackBackupManager,
                failureStore = failureStore
            )
            val summary = runner.execute(notifiableUpdates)
            scheduleAutoUpdateFollowUp(
                workManager = WorkManager.getInstance(applicationContext),
                summary = summary,
                wifiOnly = wifiOnly,
                chargingOnly = chargingOnly
            )
        },
        onEnqueueDeferredAutoUpdate = { wifiOnly, chargingOnly ->
            ShizukuAutoUpdateWorker.enqueue(
                workManager = WorkManager.getInstance(applicationContext),
                wifiOnly = wifiOnly,
                chargingOnly = chargingOnly
            )
        }
    )
}

internal fun filterNotifiableUpdates(
    result: UpdateCheckResult<com.apkup.data.ui.AppUpdate>,
    ignoredVersionIds: Collection<Int>,
    ignoredPackages: Collection<String> = emptySet(),
    ignoredVersionEntries: Collection<com.apkup.data.ui.IgnoredVersionEntry> = emptyList()
): List<com.apkup.data.ui.AppUpdate> {
    if (result.isChecking) return emptyList()
    val ignoredIdSet = ignoredVersionIds.toSet()
    val ignoredPackageSet = ignoredPackages.toSet()
    return result.updates.filter { update ->
        !update.isWatchedApp() &&
            update.isMeaningfulVersionUpgrade() &&
            update.id !in ignoredIdSet &&
            update.packageName !in ignoredPackageSet &&
            ignoredVersionEntries.none { entry ->
                entry.matchesUpdate(
                    targetPackageName = update.packageName,
                    targetVersionCode = update.versionCode,
                    targetVersion = update.version,
                    targetId = update.id
                )
            }
    }
}

internal fun resolvePeriodicIntervalHours(rawHours: Int): Long =
    com.apkup.data.ui.BackgroundCheckInterval.fromHours(rawHours).hours.toLong()
