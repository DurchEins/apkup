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
import com.google.common.util.concurrent.ListenableFuture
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

    internal interface CoordinatorAdapter {
        fun hasActiveTasks(): Boolean
        fun buildInitialForegroundNotification(): Notification
        suspend fun drainActiveQueue(onForegroundNotification: (Notification) -> Unit)
        fun onWorkerCancelled()
        fun reportWorkerExecutionIssue(tag: String, error: Throwable, isForegroundBlocked: Boolean)
    }

    companion object {
        private const val TAG = "UpdateDownloadWorker"
    }

    private val coordinator: DownloadCoordinator by inject()

    internal var coordinatorAdapterOverride: CoordinatorAdapter? = null
    internal var setForegroundOverride: (suspend (ForegroundInfo) -> Unit)? = null
    internal var setForegroundAsyncOverride: ((ForegroundInfo) -> ListenableFuture<Void>)? = null

    override suspend fun getForegroundInfo(): ForegroundInfo {
        return wrapForegroundInfo(buildInitialForegroundNotification())
    }

    override suspend fun doWork(): Result {
        if (!hasActiveTasks()) {
            return Result.success()
        }

        promoteToForegroundOrReport()

        return try {
            do {
                drainActiveQueue { notification ->
                    updateForegroundNotificationOrReport(notification)
                }
            } while (hasActiveTasks())
            Result.success()
        } catch (cancelled: CancellationException) {
            onWorkerCancelled()
            throw cancelled
        }
    }

    private suspend fun promoteToForegroundOrReport() {
        try {
            val info = getForegroundInfo()
            val override = setForegroundOverride
            if (override != null) {
                override(info)
            } else {
                setForeground(info)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            handleForegroundException("setForeground", error, isInitialStart = true)
        }
    }

    private fun updateForegroundNotificationOrReport(notification: Notification) {
        try {
            val info = wrapForegroundInfo(notification)
            val future = setForegroundAsyncOverride?.invoke(info) ?: setForegroundAsync(info)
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
        reportWorkerExecutionIssue(
            tag = "DownloadWorker",
            error = error,
            isForegroundBlocked = isInitialStart || isExpectedRestriction
        )
    }

    internal fun wrapForegroundInfo(
        notification: Notification,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): ForegroundInfo {
        return if (sdkInt >= Build.VERSION_CODES.Q) {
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

    private fun hasActiveTasks(): Boolean =
        coordinatorAdapterOverride?.hasActiveTasks() ?: coordinator.hasActiveTasks()

    private fun buildInitialForegroundNotification(): Notification =
        coordinatorAdapterOverride?.buildInitialForegroundNotification()
            ?: coordinator.buildInitialForegroundNotification()

    private suspend fun drainActiveQueue(onForegroundNotification: (Notification) -> Unit) {
        val override = coordinatorAdapterOverride
        if (override != null) {
            override.drainActiveQueue(onForegroundNotification)
        } else {
            coordinator.drainActiveQueue(onForegroundNotification)
        }
    }

    private fun onWorkerCancelled() {
        coordinatorAdapterOverride?.onWorkerCancelled() ?: coordinator.onWorkerCancelled()
    }

    private fun reportWorkerExecutionIssue(
        tag: String,
        error: Throwable,
        isForegroundBlocked: Boolean
    ) {
        coordinatorAdapterOverride?.reportWorkerExecutionIssue(tag, error, isForegroundBlocked)
            ?: coordinator.reportWorkerExecutionIssue(tag, error, isForegroundBlocked)
    }
}
