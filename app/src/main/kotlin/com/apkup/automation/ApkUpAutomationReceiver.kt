package com.apkup.automation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.apkup.appfunctions.AgentAutomationPolicy
import com.apkup.data.ui.isWatchedApp
import com.apkup.repository.UpdatesRepository
import com.apkup.util.ApkIntegrityVerifier
import com.apkup.worker.ShizukuAutoUpdateWorker
import com.apkup.worker.UpdatesWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.koin.core.component.KoinComponent
import org.koin.core.component.get

/**
 * Explicit BroadcastReceiver for Tasker, MacroDroid, Automate, and Home Assistant Companion.
 * Protected at manifest level by the `dangerous` `${applicationId}.permission.AUTOMATION`
 * runtime permission and disabled until the user explicitly enables Broadcast Automation
 * in Advanced Settings.
 */
class ApkUpAutomationReceiver : BroadcastReceiver(), KoinComponent {

    companion object {
        private const val TAG = "ApkUpAutomationReceiver"
        internal const val PREFLIGHT_TIMEOUT_MS = 2_500L
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val appContext = context.applicationContext
        val policy = runCatching { get<AgentAutomationPolicy>() }.getOrNull() ?: return
        val updatesRepository = runCatching { get<UpdatesRepository>() }.getOrNull() ?: return
        val action = intent.action
        val packageName = intent.getStringExtra(ApkUpAutomationContract.EXTRA_PACKAGE_NAME)
        val ordered = isOrderedBroadcast

        val isInstallAction = action == ApkUpAutomationContract.ACTION_INSTALL_UPDATE ||
            action == ApkUpAutomationContract.ACTION_INSTALL_ALL_UPDATES
        val policyAllowsInstall = policy.isBroadcastAutomationEnabled() && policy.isInstallOnCommandAllowed()
        val hasValidPackageArg = action != ApkUpAutomationContract.ACTION_INSTALL_UPDATE ||
            ApkIntegrityVerifier.isValidPackageName(packageName?.trim().orEmpty())

        if (!isInstallAction || !policyAllowsInstall || !hasValidPackageArg) {
            val dispatcher = createDispatcher(appContext, policy, updatesRepository)
            val result = dispatcher.dispatch(action, packageName)
            if (ordered) {
                val (payloadJson, extras) = buildOrderedResultPayload(result)
                setResult(result.resultCode, payloadJson, extras)
            }
            return
        }

        val preflight = runCatching { get<AutomationInstallPreflight>() }.getOrNull()
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val preflightResult = withTimeoutOrNull(PREFLIGHT_TIMEOUT_MS) {
                    if (action == ApkUpAutomationContract.ACTION_INSTALL_ALL_UPDATES) {
                        preflight?.checkBatchInstall()
                            ?: InstallPreflightResult.SilentInstallerNotReady(
                                "Install preflight component is unavailable."
                            )
                    } else {
                        preflight?.checkSingleInstall()
                            ?: InstallPreflightResult.PermissionRequired(
                                "Install preflight component is unavailable."
                            )
                    }
                } ?: InstallPreflightResult.SilentInstallerNotReady(
                    "Timed out checking installer readiness."
                )

                val dispatcher = createDispatcher(
                    appContext = appContext,
                    policy = policy,
                    updatesRepository = updatesRepository,
                    onSingleInstallPreflight = { preflightResult },
                    onBatchInstallPreflight = { preflightResult }
                )
                val result = dispatcher.dispatch(action, packageName)
                if (ordered) {
                    val (payloadJson, extras) = buildOrderedResultPayload(result)
                    pendingResult.setResult(result.resultCode, payloadJson, extras)
                }
            } catch (t: Throwable) {
                runCatching { Log.w(TAG, "Async automation broadcast failed: ${t.message}") }
                if (ordered) {
                    val fallback = AutomationDispatchResult(
                        resultCode = ApkUpAutomationContract.RESULT_INSTALLER_NOT_READY,
                        status = ApkUpAutomationContract.STATUS_INSTALLER_NOT_READY,
                        message = "Failed to verify installer readiness."
                    )
                    val (payloadJson, extras) = buildOrderedResultPayload(fallback)
                    pendingResult.setResult(fallback.resultCode, payloadJson, extras)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun createDispatcher(
        appContext: Context,
        policy: AgentAutomationPolicy,
        updatesRepository: UpdatesRepository,
        onSingleInstallPreflight: () -> InstallPreflightResult = {
            InstallPreflightResult.ReadyWithUserConfirmation()
        },
        onBatchInstallPreflight: () -> InstallPreflightResult = {
            InstallPreflightResult.ReadySilent()
        }
    ): ApkUpAutomationDispatcher = ApkUpAutomationDispatcher(
        policy = policy,
        onScheduleCheckUpdates = {
            UpdatesWorker.launchImmediate(WorkManager.getInstance(appContext))
        },
        onScheduleInstallPackage = { pkg ->
            AutomationInstallWorker.enqueuePackage(WorkManager.getInstance(appContext), pkg)
        },
        onScheduleInstallAll = {
            val request = OneTimeWorkRequestBuilder<ShizukuAutoUpdateWorker>()
                .setInputData(workDataOf(ShizukuAutoUpdateWorker.KEY_FORCE_IMMEDIATE to true))
                .build()
            WorkManager.getInstance(appContext).enqueueUniqueWork(
                "AutomationInstallAll",
                ExistingWorkPolicy.KEEP,
                request
            )
        },
        onReadCachedStatus = {
            val restored = runCatching { updatesRepository.restoreCachedResult(null) }.getOrNull()
            if (restored == null) {
                CachedStatusSnapshot(pendingUpdatesCount = 0, lastCheckEpochMillis = 0L)
            } else {
                val installableCount = restored.second.updates.count { !it.isWatchedApp() }
                CachedStatusSnapshot(
                    pendingUpdatesCount = installableCount,
                    lastCheckEpochMillis = restored.first
                )
            }
        },
        onSingleInstallPreflight = onSingleInstallPreflight,
        onBatchInstallPreflight = onBatchInstallPreflight
    )

    private fun buildOrderedResultPayload(result: AutomationDispatchResult): Pair<String, Bundle> {
        val payloadJson = JSONObject().apply {
            put(ApkUpAutomationContract.EXTRA_RESULT_STATUS, result.status)
            put(ApkUpAutomationContract.EXTRA_RESULT_MESSAGE, result.message)
            result.pendingUpdatesCount?.let {
                put(ApkUpAutomationContract.EXTRA_PENDING_UPDATES_COUNT, it)
            }
            result.lastCheckEpochMillis?.let {
                put(ApkUpAutomationContract.EXTRA_LAST_CHECK_EPOCH_MILLIS, it)
            }
        }.toString()

        val extras = Bundle().apply {
            putString(ApkUpAutomationContract.EXTRA_RESULT_STATUS, result.status)
            putString(ApkUpAutomationContract.EXTRA_RESULT_MESSAGE, result.message)
            result.pendingUpdatesCount?.let {
                putInt(ApkUpAutomationContract.EXTRA_PENDING_UPDATES_COUNT, it)
            }
            result.lastCheckEpochMillis?.let {
                putLong(ApkUpAutomationContract.EXTRA_LAST_CHECK_EPOCH_MILLIS, it)
            }
        }
        return payloadJson to extras
    }
}
