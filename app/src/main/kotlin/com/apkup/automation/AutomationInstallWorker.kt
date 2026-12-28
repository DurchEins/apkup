package com.apkup.automation

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.apkup.appfunctions.AgentAutomationPolicy
import com.apkup.appfunctions.ApkUpAgentException
import com.apkup.appfunctions.ApkUpAppFunctionExecutor
import com.apkup.appfunctions.InstallRequestResult
import com.apkup.util.ApkIntegrityVerifier
import com.apkup.util.AppJournal
import com.apkup.util.UpdatesNotification
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Executes a single-package update installation queued by [ApkUpAutomationReceiver] through
 * [ApkUpAppFunctionExecutor], preserving full SHA-256 and APK signature checks and surfacing
 * failures or browser-required outcomes via [AppJournal], [UpdatesNotification], and outputData.
 */
class AutomationInstallWorker(
    context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams), KoinComponent {

    companion object {
        private const val TAG = "AutomationInstallWorker"
        const val KEY_PACKAGE_NAME = ApkUpAutomationContract.EXTRA_PACKAGE_NAME
        const val KEY_RESULT_STATUS = ApkUpAutomationContract.EXTRA_RESULT_STATUS
        const val KEY_RESULT_MESSAGE = ApkUpAutomationContract.EXTRA_RESULT_MESSAGE

        fun enqueuePackage(workManager: WorkManager, packageName: String) {
            val request = OneTimeWorkRequestBuilder<AutomationInstallWorker>()
                .setInputData(workDataOf(KEY_PACKAGE_NAME to packageName))
                .build()
            workManager.enqueueUniqueWork(
                "AutomationInstall_$packageName",
                ExistingWorkPolicy.KEEP,
                request
            )
        }

        internal suspend fun executeInstall(
            packageName: String?,
            isInstallAllowed: () -> Boolean,
            requestInstall: suspend (String) -> InstallRequestResult,
            appJournal: AppJournal?,
            onNotifyFailure: (packageName: String, appName: String?, status: String, message: String) -> Unit,
            onRecordFailure: (packageName: String, appName: String?, status: String, message: String) -> Unit = { _, _, _, _ -> }
        ): Result {
            val cleanPackage = packageName?.trim().orEmpty()
            if (!isInstallAllowed()) {
                val message = "Skipped automation install: command-triggered installation is disabled in ApkUp settings."
                runCatching { Log.i(TAG, message) }
                appJournal?.log(TAG, "Rejected automation install for ${cleanPackage.ifEmpty { "<unknown>" }} (DENIED): $message")
                onRecordFailure(cleanPackage, null, "DENIED", message)
                onNotifyFailure(cleanPackage, null, "DENIED", message)
                return Result.failure(
                    workDataOf(
                        KEY_PACKAGE_NAME to cleanPackage,
                        KEY_RESULT_STATUS to "DENIED",
                        KEY_RESULT_MESSAGE to message
                    )
                )
            }
            if (!ApkIntegrityVerifier.isValidPackageName(cleanPackage)) {
                val message = "Skipped automation install: invalid Android package name."
                runCatching { Log.w(TAG, "$message ('$cleanPackage')") }
                appJournal?.log(TAG, "Rejected automation install for invalid package '$cleanPackage' (INVALID_ARGUMENT): $message")
                onRecordFailure(cleanPackage, null, "INVALID_ARGUMENT", message)
                onNotifyFailure(cleanPackage, null, "INVALID_ARGUMENT", message)
                return Result.failure(
                    workDataOf(
                        KEY_PACKAGE_NAME to cleanPackage,
                        KEY_RESULT_STATUS to "INVALID_ARGUMENT",
                        KEY_RESULT_MESSAGE to message
                    )
                )
            }

            val outcome = runCatching { requestInstall(cleanPackage) }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
            return outcome.fold(
                onSuccess = { result ->
                    if (result.status == "QUEUED") {
                        runCatching {
                            Log.i(
                                TAG,
                                "Automation install queued for $cleanPackage (requiresConfirmation=${result.requiresUserConfirmation})"
                            )
                        }
                        Result.success(
                            workDataOf(
                                KEY_PACKAGE_NAME to cleanPackage,
                                KEY_RESULT_STATUS to result.status,
                                KEY_RESULT_MESSAGE to result.message
                            )
                        )
                    } else {
                        val status = result.status.ifBlank { "FAILED" }
                        val message = result.message.ifBlank {
                            "Automation install did not queue ($status)."
                        }
                        runCatching {
                            Log.w(TAG, "Automation install failed for $cleanPackage ($status): $message")
                        }
                        appJournal?.log(TAG, "Failed automation install for $cleanPackage ($status): $message")
                        onRecordFailure(cleanPackage, result.appName, status, message)
                        onNotifyFailure(cleanPackage, result.appName, status, message)
                        Result.failure(
                            workDataOf(
                                KEY_PACKAGE_NAME to cleanPackage,
                                KEY_RESULT_STATUS to status,
                                KEY_RESULT_MESSAGE to message
                            )
                        )
                    }
                },
                onFailure = { error ->
                    val status = when (error) {
                        is ApkUpAgentException.Denied -> "DENIED"
                        is ApkUpAgentException.InvalidArgument -> "INVALID_ARGUMENT"
                        is ApkUpAgentException.NotFound -> "NOT_FOUND"
                        else -> "FAILED"
                    }
                    val message = error.message?.takeIf { it.isNotBlank() }
                        ?: "Automation install failed (${error::class.simpleName})."
                    runCatching {
                        Log.w(TAG, "Automation install rejected for $cleanPackage ($status): $message")
                    }
                    appJournal?.log(TAG, "Rejected automation install for $cleanPackage ($status): $message")
                    onRecordFailure(cleanPackage, null, status, message)
                    onNotifyFailure(cleanPackage, null, status, message)
                    Result.failure(
                        workDataOf(
                            KEY_PACKAGE_NAME to cleanPackage,
                            KEY_RESULT_STATUS to status,
                            KEY_RESULT_MESSAGE to message
                        )
                    )
                }
            )
        }
    }

    private val policy: AgentAutomationPolicy by inject()
    private val executor: ApkUpAppFunctionExecutor by inject()
    private val appJournal: AppJournal by inject()
    private val updatesNotification: UpdatesNotification by inject()
    private val downloadCoordinator: com.apkup.worker.DownloadCoordinator by inject()

    override suspend fun doWork(): Result = executeInstall(
        packageName = inputData.getString(KEY_PACKAGE_NAME),
        isInstallAllowed = { policy.isBroadcastInstallOnCommandAllowed() },
        requestInstall = { pkg -> executor.requestUpdateInstall(pkg, fromBroadcast = true) },
        appJournal = appJournal,
        onNotifyFailure = { pkg, appName, status, message ->
            updatesNotification.showAutomationInstallFailureNotification(
                packageName = pkg,
                appName = appName,
                status = status,
                message = message
            )
        },
        onRecordFailure = { pkg, appName, status, message ->
            downloadCoordinator.recordAutomationFailure(
                packageName = pkg,
                appName = appName,
                status = status,
                message = message
            )
        }
    )
}
