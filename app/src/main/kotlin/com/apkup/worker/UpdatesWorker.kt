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
        private const val TAG = "UpdatesWorker"
        private const val WINDOW_CATCHUP_WORK_NAME = "UpdatesWorkerWindowCatchUp"
        const val KEY_USER_INITIATED = "user_initiated"
        private val prefs: Prefs by inject()

        fun cancel(workManager: WorkManager) {
            workManager.cancelUniqueWork(TAG)
            workManager.cancelUniqueWork(WINDOW_CATCHUP_WORK_NAME)
        }

        fun scheduleWindowCatchUp(workManager: WorkManager, delayMinutes: Int) {
            val safeMinutes = delayMinutes.coerceAtLeast(1)
            val delayMillis = safeMinutes * 60_000L + 30_000L
            val networkType = if (prefs.backgroundCheckWifiOnly.get()) NetworkType.UNMETERED else NetworkType.CONNECTED
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(networkType)
                .build()
            val request = OneTimeWorkRequestBuilder<UpdatesWorker>()
                .setConstraints(constraints)
                .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
                .build()
            workManager.enqueueUniqueWork(
                WINDOW_CATCHUP_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }

        /**
         * Schedules periodic background update checks (`MED-13`).
         * @param replaceExisting Pass `false` (`ExistingPeriodicWorkPolicy.KEEP`) on routine app startups
         * so the existing timer isn't reset; pass `true` (`ExistingPeriodicWorkPolicy.UPDATE`) when the user
         * explicitly modifies interval or Wi-Fi constraints in Settings.
         */
        fun launch(workManager: WorkManager, replaceExisting: Boolean = false) {
            val intervalHours = resolvePeriodicIntervalHours(prefs.backgroundCheckIntervalHours.get())
            val jitterMillis = randomDelayMillis()
            val initialDelayMillis = (intervalHours * 60L * 60L * 1_000L / 2L + jitterMillis)
                .coerceAtLeast(15L * 60L * 1_000L)
            val networkType = if (prefs.backgroundCheckWifiOnly.get()) NetworkType.UNMETERED else NetworkType.CONNECTED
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
            workManager.enqueueUniquePeriodicWork(TAG, policy, request)
        }

        fun launchImmediate(workManager: WorkManager) {
            val request = OneTimeWorkRequestBuilder<UpdatesWorker>()
                .setInputData(workDataOf(KEY_USER_INITIATED to true))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            workManager.enqueueUniqueWork(
                "${TAG}_immediate",
                ExistingWorkPolicy.REPLACE,
                request
            )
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

        private fun randomDelayMillis(): Long = if (prefs.useApkMirror.get()) {
            Random.nextLong(0L, 45L * 60L * 1_000L)
        } else {
            Random.nextLong(0L, 10L * 60L * 1_000L)
        }
    }

    private val updatesRepository: UpdatesRepository by inject()
    private val notification: UpdatesNotification by inject()
    private val downloader: Downloader by inject()
    private val apkMirrorResolver: ApkMirrorResolver by inject()
    private val installer: SessionInstaller by inject()
    private val repoMappingManager: RepoMappingManager by inject()
    private val rollbackBackupManager: com.apkup.util.RollbackBackupManager by inject()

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

    override suspend fun doWork(): Result {
        val userInitiated = inputData.getBoolean(KEY_USER_INITIATED, false)
        try {
            if (!prefs.hasCompletedOnboarding.get()) {
                return Result.success()
            }
            if (!userInitiated && !prefs.isUpdateWindowAllowedNow()) {
                val delayMins = prefs.minutesUntilNextUpdateWindow()
                if (delayMins > 0) {
                    scheduleWindowCatchUp(WorkManager.getInstance(applicationContext), delayMins)
                }
                return Result.success()
            }
            var finalResult: UpdateCheckResult<com.apkup.data.ui.AppUpdate>? = null
            withTimeoutOrNull(90_000L) {
                updatesRepository.updates().collect { emission ->
                    if (userInitiated && emission.isChecking) {
                        notification.showCheckProgressNotification(
                            checkedApps = emission.checkedApps,
                            totalApps = emission.totalApps,
                            activeSource = emission.activeSourceName
                        )
                    }
                    if (!emission.isChecking) {
                        finalResult = emission
                    }
                }
            }
            val completed = finalResult ?: run {
                if (userInitiated) {
                    notification.showUpdateCheckFailedNotification()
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
                    val storageDir = DownloadStorageManager.getDownloadDir(applicationContext)
                    val safetyStatus = com.apkup.util.checkBatchSafetyStatus(applicationContext, storageDir)
                    if (areAutoInstallConstraintsMet(applicationContext, wifiOnly, chargingOnly) && !safetyStatus.hasAnyWarning) {
                        val runner = ShizukuAutoUpdateRunner(
                            storageBaseDir = storageDir,
                            prefs = prefs,
                            downloader = downloader,
                            apkMirrorResolver = apkMirrorResolver,
                            installer = installer,
                            notification = notification,
                            repoMappingManager = repoMappingManager,
                            context = applicationContext,
                            rollbackBackupManager = rollbackBackupManager
                        )
                        val summary = runner.execute(notifiableUpdates)
                        scheduleAutoUpdateFollowUp(
                            workManager = WorkManager.getInstance(applicationContext),
                            summary = summary,
                            wifiOnly = wifiOnly,
                            chargingOnly = chargingOnly
                        )
                    } else if (safetyStatus.hasAnyWarning) {
                        notification.showUpdateNotification(notifiableUpdates.size)
                    } else {
                        if (userInitiated) {
                            notification.showUpdateNotification(notifiableUpdates.size)
                        }
                        ShizukuAutoUpdateWorker.enqueue(
                            workManager = WorkManager.getInstance(applicationContext),
                            wifiOnly = wifiOnly,
                            chargingOnly = chargingOnly
                        )
                    }
                } else {
                    notification.showUpdateNotification(notifiableUpdates.size)
                }
            } else if (userInitiated) {
                if (completed.isCompleteFailure) {
                    notification.showUpdateCheckFailedNotification()
                } else {
                    notification.showUpToDateNotification()
                }
            }
            return if (completed.isCompleteFailure && runAttemptCount < 3) Result.retry() else Result.success()
        } finally {
            notification.cancelCheckProgressNotification()
            com.apkup.widget.UpdatesWidgetProvider.notifyWidgetDataChanged(
                context = applicationContext,
                isChecking = false
            )
        }
    }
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
            com.apkup.data.ui.isVerifiableVersionUpgrade(
                installedVersion = update.oldVersion,
                availableVersion = update.version,
                installedVersionCode = update.oldVersionCode,
                availableVersionCode = update.versionCode
            ) &&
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
