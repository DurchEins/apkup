package com.apkup.worker

/**
 * A periodic WorkManager job that runs daily to clean up leftover download files.
 * It delegates the actual deletion logic to [DownloadStorageManager] to ensure the device
 * storage isn't cluttered by old, abandoned, or already installed APK files.
 */
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.apkup.prefs.Prefs
import com.apkup.util.DownloadStorageManager
import com.apkup.util.RollbackBackupManager
import org.koin.java.KoinJavaComponent
import java.util.concurrent.TimeUnit

class DownloadCleanupWorker(
    context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    companion object {
        internal const val UNIQUE_WORK_NAME = "DownloadCleanupWorker"

        internal fun buildPeriodicWorkRequest(): androidx.work.PeriodicWorkRequest =
            PeriodicWorkRequestBuilder<DownloadCleanupWorker>(24, TimeUnit.HOURS)
                .build()

        internal fun schedule(
            enqueuePeriodic: (String, ExistingPeriodicWorkPolicy, androidx.work.PeriodicWorkRequest) -> Unit
        ) {
            enqueuePeriodic(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                buildPeriodicWorkRequest()
            )
        }

        fun schedule(workManager: WorkManager) {
            schedule { name, policy, request ->
                workManager.enqueueUniquePeriodicWork(name, policy, request)
            }
        }

        internal fun executeCleanup(
            appContext: Context,
            prefsProvider: () -> Prefs,
            managerProvider: () -> RollbackBackupManager
        ): Result {
            DownloadStorageManager.cleanExpiredDownloads(appContext)
            runCatching {
                val prefs = prefsProvider()
                val manager = managerProvider()
                val maxBudgetBytes = RollbackBackupManager.budgetMbToBytes(prefs.rollbackMaxBudgetMb.get())
                val maxAgeDays = RollbackBackupManager.normalizeMaxAgeDays(prefs.rollbackMaxAgeDays.get())
                manager.cleanExpiredBackups(maxAgeDays = maxAgeDays, maxTotalBytes = maxBudgetBytes)
            }
            return Result.success()
        }
    }

    override suspend fun doWork(): Result = executeCleanup(
        appContext = applicationContext,
        prefsProvider = {
            KoinJavaComponent.getKoin().getOrNull<Prefs>()
                ?: Prefs(com.apkup.prefs.TinkSecurePrefsBackend.create(applicationContext))
        },
        managerProvider = {
            KoinJavaComponent.getKoin().getOrNull<RollbackBackupManager>()
                ?: RollbackBackupManager(applicationContext)
        }
    )
}
