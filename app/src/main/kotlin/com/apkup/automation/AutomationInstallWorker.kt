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
import com.apkup.appfunctions.ApkUpAppFunctionExecutor
import com.apkup.util.ApkIntegrityVerifier
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Executes a single-package update installation queued by [ApkUpAutomationReceiver] through
 * [ApkUpAppFunctionExecutor], preserving full SHA-256 and APK signature checks.
 */
class AutomationInstallWorker(
    context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams), KoinComponent {

    companion object {
        private const val TAG = "AutomationInstallWorker"
        const val KEY_PACKAGE_NAME = ApkUpAutomationContract.EXTRA_PACKAGE_NAME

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
    }

    private val policy: AgentAutomationPolicy by inject()
    private val executor: ApkUpAppFunctionExecutor by inject()

    override suspend fun doWork(): Result {
        if (!policy.isInstallOnCommandAllowed()) {
            runCatching { Log.i(TAG, "Skipped automation install: policy disabled.") }
            return Result.failure()
        }
        val packageName = inputData.getString(KEY_PACKAGE_NAME)?.trim().orEmpty()
        if (!ApkIntegrityVerifier.isValidPackageName(packageName)) {
            runCatching { Log.w(TAG, "Skipped automation install: invalid package name.") }
            return Result.failure()
        }
        val outcome = runCatching { executor.requestUpdateInstall(packageName) }
        return outcome.fold(
            onSuccess = { result ->
                runCatching {
                    Log.i(TAG, "Automation install outcome for $packageName: ${result.status}")
                }
                if (result.status == "QUEUED" || result.status == "BROWSER_REQUIRED") {
                    Result.success()
                } else {
                    Result.failure()
                }
            },
            onFailure = { error ->
                runCatching {
                    Log.w(TAG, "Automation install rejected for $packageName: ${error.message}")
                }
                Result.failure()
            }
        )
    }
}
