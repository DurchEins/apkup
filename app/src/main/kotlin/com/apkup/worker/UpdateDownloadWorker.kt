package com.apkup.worker

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.apkup.util.DownloadNotificationManager
import kotlinx.coroutines.CancellationException
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.util.concurrent.ExecutionException

/**
 * WorkManager `dataSync` foreground worker (`FOREGROUND_SERVICE_TYPE_DATA_SYNC`) executing the
 * active download & installation queue inside `doWork()` and surfacing foreground promotion or
 * interruption errors explicitly to `AppJournal` and `DownloadCoordinator`.
 */
class UpdateDownloadWorker(
    context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams), KoinComponent {

    companion object {
        private const val TAG = "UpdateDownloadWorker"
    }

    private val coordinator: DownloadCoordinator by inject()

    override suspend fun getForegroundInfo(): ForegroundInfo {
        return wrapForegroundInfo(coordinator.buildInitialForegroundNotification())
    }

    override suspend fun doWork(): Result {
        if (!coordinator.hasActiveTasks()) {
            return Result.success()
        }

        promoteToForegroundOrReport()

        return try {
            do {
                coordinator.drainActiveQueue { notification ->
                    updateForegroundNotificationOrReport(notification)
                }
            } while (coordinator.hasActiveTasks())
            Result.success()
        } catch (cancelled: CancellationException) {
            coordinator.onWorkerCancelled()
            throw cancelled
        }
    }

    private suspend fun promoteToForegroundOrReport() {
        try {
            setForeground(getForegroundInfo())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            handleForegroundException("setForeground", error, isInitialStart = true)
        }
    }

    private fun updateForegroundNotificationOrReport(notification: Notification) {
        try {
            val future = setForegroundAsync(wrapForegroundInfo(notification))
            future.addListener(
                {
                    try {
                        future.get()
                    } catch (_: CancellationException) {
                    } catch (exec: ExecutionException) {
                        handleForegroundException(
                            "setForegroundAsync",
                            exec.cause ?: exec,
                            isInitialStart = false
                        )
                    } catch (error: Throwable) {
                        handleForegroundException(
                            "setForegroundAsync",
                            error,
                            isInitialStart = false
                        )
                    }
                },
                Runnable::run
            )
        } catch (error: Throwable) {
            handleForegroundException("setForegroundAsync", error, isInitialStart = false)
        }
    }

    private fun handleForegroundException(
        operation: String,
        error: Throwable,
        isInitialStart: Boolean
    ) {
        val isExpectedRestriction =
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && error is ForegroundServiceStartNotAllowedException) ||
                error is SecurityException ||
                error is IllegalStateException
        if (isExpectedRestriction) {
            Log.w(TAG, "$operation rejected by system (${error.javaClass.simpleName}): ${error.message}")
        } else {
            Log.e(TAG, "$operation failed unexpectedly (${error.javaClass.simpleName}): ${error.message}")
        }
        coordinator.reportWorkerExecutionIssue(
            tag = "DownloadWorker",
            error = error,
            isForegroundBlocked = isInitialStart || isExpectedRestriction
        )
    }

    private fun wrapForegroundInfo(notification: Notification): ForegroundInfo {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                DownloadNotificationManager.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(
                DownloadNotificationManager.NOTIFICATION_ID,
                notification
            )
        }
    }
}
