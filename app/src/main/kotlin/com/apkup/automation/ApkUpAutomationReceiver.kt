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
import com.apkup.appfunctions.filterVisibleUpdates
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.isWatchedApp
import com.apkup.prefs.Prefs
import com.apkup.repository.UpdatesRepository
import com.apkup.util.ApkIntegrityVerifier
import com.apkup.worker.ShizukuAutoUpdateWorker
import com.apkup.worker.UpdatesWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import java.util.concurrent.atomic.AtomicBoolean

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
        private const val BROADCAST_FINISH_TIMEOUT_MS = 8_000L
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val appContext = context.applicationContext
        val action = intent.action
        val packageName = intent.getStringExtra(ApkUpAutomationContract.EXTRA_PACKAGE_NAME)
        val ordered = isOrderedBroadcast
        val pendingResult = goAsync()

        if (pendingResult == null) {
            val policy = runCatching { get<AgentAutomationPolicy>() }.getOrNull() ?: return
            val updatesRepository = runCatching { get<UpdatesRepository>() }.getOrNull() ?: return
            val prefs = runCatching { get<Prefs>() }.getOrNull() ?: return
            val result = buildDispatcher(
                appContext = appContext,
                policy = policy,
                updatesRepository = updatesRepository,
                prefs = prefs,
                installedApps = null
            ).dispatch(action, packageName)
            if (ordered) {
                val (payloadJson, extras) = buildResultPayload(result)
                setResult(result.resultCode, payloadJson, extras)
            }
            return
        }

        val finished = AtomicBoolean(false)
        fun finishOnce() {
            if (finished.compareAndSet(false, true)) {
                runCatching { pendingResult.finish() }
            }
        }

        val broadcastScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val timeoutJob = broadcastScope.launch {
            delay(BROADCAST_FINISH_TIMEOUT_MS)
            if (finished.compareAndSet(false, true)) {
                runCatching { Log.w(TAG, "Automation broadcast timed out before completion") }
                if (ordered) {
                    val fallback = AutomationDispatchResult(
                        resultCode = ApkUpAutomationContract.RESULT_INSTALLER_NOT_READY,
                        status = ApkUpAutomationContract.STATUS_INSTALLER_NOT_READY,
                        message = "Timed out processing automation broadcast."
                    )
                    val (payloadJson, extras) = buildResultPayload(fallback)
                    runCatching { pendingResult.setResult(fallback.resultCode, payloadJson, extras) }
                }
                runCatching { pendingResult.finish() }
            }
        }

        broadcastScope.launch {
            try {
                val policy = runCatching { get<AgentAutomationPolicy>() }.getOrNull() ?: return@launch
                val updatesRepository = runCatching { get<UpdatesRepository>() }.getOrNull() ?: return@launch
                val prefs = runCatching { get<Prefs>() }.getOrNull() ?: return@launch

                val isInstallAction = action == ApkUpAutomationContract.ACTION_INSTALL_UPDATE ||
                    action == ApkUpAutomationContract.ACTION_INSTALL_ALL_UPDATES
                val policyAllowsInstall = policy.isBroadcastAutomationEnabled() && policy.isInstallOnCommandAllowed()
                val hasValidPackageArg = action != ApkUpAutomationContract.ACTION_INSTALL_UPDATE ||
                    ApkIntegrityVerifier.isValidPackageName(packageName?.trim().orEmpty())

                val preflight = if (isInstallAction) {
                    runCatching { get<AutomationInstallPreflight>() }.getOrNull()
                } else {
                    null
                }

                val installedApps = if (
                    action == ApkUpAutomationContract.ACTION_GET_STATUS &&
                    policy.isBroadcastReadCheckAllowed()
                ) {
                    runCatching { updatesRepository.getInstalledApps().getOrNull() }.getOrNull()
                } else {
                    null
                }

                val shouldRunPreflight = isInstallAction &&
                    policyAllowsInstall &&
                    hasValidPackageArg &&
                    (action != ApkUpAutomationContract.ACTION_INSTALL_ALL_UPDATES || policy.isSilentInstallerConfigured())

                val preflightResult = if (shouldRunPreflight) {
                    withTimeoutOrNull(PREFLIGHT_TIMEOUT_MS) {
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
                } else {
                    null
                }

                val result = buildDispatcher(
                    appContext = appContext,
                    policy = policy,
                    updatesRepository = updatesRepository,
                    prefs = prefs,
                    installedApps = installedApps,
                    onSingleInstallPreflight = {
                        preflightResult ?: InstallPreflightResult.PermissionRequired(
                            "Install preflight did not complete."
                        )
                    },
                    onBatchInstallPreflight = {
                        preflightResult ?: InstallPreflightResult.SilentInstallerNotReady(
                            "Install preflight did not complete."
                        )
                    }
                ).dispatch(action, packageName)
                if (ordered && !finished.get()) {
                    val (payloadJson, extras) = buildResultPayload(result)
                    pendingResult.setResult(result.resultCode, payloadJson, extras)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                runCatching { Log.w(TAG, "Async automation broadcast failed: ${t.message}") }
                if (ordered && !finished.get()) {
                    val fallback = AutomationDispatchResult(
                        resultCode = ApkUpAutomationContract.RESULT_INSTALLER_NOT_READY,
                        status = ApkUpAutomationContract.STATUS_INSTALLER_NOT_READY,
                        message = "Failed to verify installer readiness."
                    )
                    val (payloadJson, extras) = buildResultPayload(fallback)
                    pendingResult.setResult(fallback.resultCode, payloadJson, extras)
                }
            } finally {
                timeoutJob.cancel()
                finishOnce()
            }
        }
    }

    private fun buildDispatcher(
        appContext: Context,
        policy: AgentAutomationPolicy,
        updatesRepository: UpdatesRepository,
        prefs: Prefs,
        installedApps: List<AppInstalled>?,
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
        onScheduleInstallPackage = { packageName ->
            AutomationInstallWorker.enqueuePackage(WorkManager.getInstance(appContext), packageName)
        },
        onScheduleInstallAll = {
            val request = OneTimeWorkRequestBuilder<ShizukuAutoUpdateWorker>()
                .setInputData(
                    workDataOf(
                        ShizukuAutoUpdateWorker.KEY_FORCE_IMMEDIATE to true,
                        ShizukuAutoUpdateWorker.KEY_FROM_AUTOMATION to true
                    )
                )
                .build()
            WorkManager.getInstance(appContext).enqueueUniqueWork(
                "AutomationInstallAll",
                ExistingWorkPolicy.KEEP,
                request
            )
        },
        onReadCachedStatus = {
            readFilteredCachedStatusSnapshot(
                updatesRepository = updatesRepository,
                prefs = prefs,
                installedApps = installedApps
            )
        },
        onSingleInstallPreflight = onSingleInstallPreflight,
        onBatchInstallPreflight = onBatchInstallPreflight
    )

    private fun buildResultPayload(result: AutomationDispatchResult): Pair<String, Bundle> {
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

internal fun readFilteredCachedStatusSnapshot(
    updatesRepository: UpdatesRepository,
    prefs: Prefs,
    installedApps: List<AppInstalled>?
): CachedStatusSnapshot {
    val restored = runCatching { updatesRepository.restoreCachedResult(installedApps) }.getOrNull()
        ?: return CachedStatusSnapshot(pendingUpdatesCount = 0, lastCheckEpochMillis = 0L)
    val installableCount = restored.second.updates
        .filterVisibleUpdates(prefs)
        .count { !it.isWatchedApp() }
    return CachedStatusSnapshot(
        pendingUpdatesCount = installableCount,
        lastCheckEpochMillis = restored.first
    )
}
