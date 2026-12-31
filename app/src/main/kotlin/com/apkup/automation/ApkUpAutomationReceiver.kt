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
import com.apkup.util.ProcessRootShellExecutor
import com.apkup.worker.ShizukuAutoUpdateWorker
import com.apkup.worker.UpdatesWorker
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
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
        internal const val PREFLIGHT_TIMEOUT_MS =
            (ProcessRootShellExecutor.DEFAULT_PROBE_TIMEOUT_SECONDS + 1L) * 1_000L
        internal const val SILENT_CHECK_TIMEOUT_MS = 4_500L
        internal const val BROADCAST_FINISH_TIMEOUT_MS = 8_000L

        private val payloadGson = Gson()

        internal interface PendingBroadcastHandle {
            fun setResult(code: Int, data: String, extras: Map<String, Any>)
            fun finish()
        }

        internal data class ReceiverDependencies(
            val policyProvider: () -> AgentAutomationPolicy?,
            val updatesRepositoryProvider: () -> UpdatesRepository?,
            val prefsProvider: () -> Prefs?,
            val preflightProvider: () -> AutomationInstallPreflight?,
            val installedAppsLoader: suspend (UpdatesRepository) -> List<AppInstalled>? = { repo ->
                runCatching { repo.getInstalledApps().getOrNull() }.getOrNull()
            },
            val onScheduleCheckUpdates: () -> Unit,
            val onScheduleInstallPackage: (String) -> Unit,
            val onScheduleInstallAll: () -> Unit
        )

        internal fun buildResultPayloadFields(result: AutomationDispatchResult): LinkedHashMap<String, Any> =
            linkedMapOf<String, Any>(
                ApkUpAutomationContract.EXTRA_RESULT_STATUS to result.status,
                ApkUpAutomationContract.EXTRA_RESULT_MESSAGE to result.message
            ).apply {
                result.pendingUpdatesCount?.let {
                    put(ApkUpAutomationContract.EXTRA_PENDING_UPDATES_COUNT, it)
                }
                result.lastCheckEpochMillis?.let {
                    put(ApkUpAutomationContract.EXTRA_LAST_CHECK_EPOCH_MILLIS, it)
                }
            }

        internal fun encodeResultPayloadJson(fields: Map<String, Any>): String =
            payloadGson.toJson(fields)

        internal fun executeBroadcastReceive(
            hasIntent: Boolean,
            action: String?,
            packageName: String?,
            ordered: Boolean,
            pendingHandle: PendingBroadcastHandle?,
            onSyncSetResult: (code: Int, data: String, extras: Map<String, Any>) -> Unit = { _, _, _ -> },
            deps: ReceiverDependencies,
            scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            preflightTimeoutMs: Long = PREFLIGHT_TIMEOUT_MS,
            silentCheckTimeoutMs: Long = SILENT_CHECK_TIMEOUT_MS,
            broadcastFinishTimeoutMs: Long = BROADCAST_FINISH_TIMEOUT_MS
        ): Job? {
            if (!hasIntent) return null

            fun createDispatcher(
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
                onScheduleCheckUpdates = deps.onScheduleCheckUpdates,
                onScheduleInstallPackage = deps.onScheduleInstallPackage,
                onScheduleInstallAll = deps.onScheduleInstallAll,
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

            if (pendingHandle == null) {
                val policy = runCatching { deps.policyProvider() }.getOrNull() ?: return null
                val updatesRepository = runCatching { deps.updatesRepositoryProvider() }.getOrNull() ?: return null
                val prefs = runCatching { deps.prefsProvider() }.getOrNull() ?: return null
                val result = createDispatcher(
                    policy = policy,
                    updatesRepository = updatesRepository,
                    prefs = prefs,
                    installedApps = null
                ).dispatch(action, packageName)
                if (ordered) {
                    val fields = buildResultPayloadFields(result)
                    onSyncSetResult(result.resultCode, encodeResultPayloadJson(fields), fields)
                }
                return null
            }

            val finished = AtomicBoolean(false)
            fun finishOnce() {
                if (finished.compareAndSet(false, true)) {
                    runCatching { pendingHandle.finish() }
                }
            }

            val timeoutJob = scope.launch {
                delay(broadcastFinishTimeoutMs)
                if (finished.compareAndSet(false, true)) {
                    runCatching { Log.w(TAG, "Automation broadcast timed out before completion") }
                    if (ordered) {
                        val fallback = AutomationDispatchResult(
                            resultCode = ApkUpAutomationContract.RESULT_INSTALLER_NOT_READY,
                            status = ApkUpAutomationContract.STATUS_INSTALLER_NOT_READY,
                            message = "Timed out processing automation broadcast."
                        )
                        val fields = buildResultPayloadFields(fallback)
                        runCatching {
                            pendingHandle.setResult(fallback.resultCode, encodeResultPayloadJson(fields), fields)
                        }
                    }
                    runCatching { pendingHandle.finish() }
                }
            }

            return scope.launch {
                try {
                    val policy = runCatching { deps.policyProvider() }.getOrNull() ?: return@launch
                    val updatesRepository = runCatching { deps.updatesRepositoryProvider() }.getOrNull() ?: return@launch
                    val prefs = runCatching { deps.prefsProvider() }.getOrNull() ?: return@launch

                    val isInstallAction = action == ApkUpAutomationContract.ACTION_INSTALL_UPDATE ||
                        action == ApkUpAutomationContract.ACTION_INSTALL_ALL_UPDATES
                    val policyAllowsInstall = policy.isBroadcastInstallOnCommandAllowed()
                    val hasValidPackageArg = action != ApkUpAutomationContract.ACTION_INSTALL_UPDATE ||
                        ApkIntegrityVerifier.isValidPackageName(packageName?.trim().orEmpty())

                    val preflight = if (isInstallAction) {
                        runCatching { deps.preflightProvider() }.getOrNull()
                    } else {
                        null
                    }

                    val installedApps = if (
                        action == ApkUpAutomationContract.ACTION_GET_STATUS &&
                        policy.isBroadcastReadCheckAllowed()
                    ) {
                        runCatching { deps.installedAppsLoader(updatesRepository) }.getOrNull()
                    } else {
                        null
                    }

                    val shouldRunPreflight = isInstallAction &&
                        policyAllowsInstall &&
                        hasValidPackageArg &&
                        (action != ApkUpAutomationContract.ACTION_INSTALL_ALL_UPDATES || policy.isSilentInstallerConfigured())

                    val preflightResult = if (shouldRunPreflight) {
                        runInstallPreflight(
                            action = action,
                            preflight = preflight,
                            preflightTimeoutMs = preflightTimeoutMs,
                            silentCheckTimeoutMs = silentCheckTimeoutMs
                        )
                    } else {
                        null
                    }

                    val result = createDispatcher(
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
                        val fields = buildResultPayloadFields(result)
                        pendingHandle.setResult(result.resultCode, encodeResultPayloadJson(fields), fields)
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
                        val fields = buildResultPayloadFields(fallback)
                        pendingHandle.setResult(fallback.resultCode, encodeResultPayloadJson(fields), fields)
                    }
                } finally {
                    timeoutJob.cancel()
                    finishOnce()
                }
            }
        }

        internal suspend fun runInstallPreflight(
            action: String?,
            preflight: AutomationInstallPreflight?,
            preflightTimeoutMs: Long = PREFLIGHT_TIMEOUT_MS,
            silentCheckTimeoutMs: Long = SILENT_CHECK_TIMEOUT_MS
        ): InstallPreflightResult = withTimeoutOrNull(preflightTimeoutMs) {
            if (action == ApkUpAutomationContract.ACTION_INSTALL_ALL_UPDATES) {
                preflight?.checkBatchInstall(silentCheckTimeoutMs = silentCheckTimeoutMs)
                    ?: InstallPreflightResult.SilentInstallerNotReady(
                        "Install preflight component is unavailable."
                    )
            } else {
                preflight?.checkSingleInstall(silentCheckTimeoutMs = silentCheckTimeoutMs)
                    ?: InstallPreflightResult.PermissionRequired(
                        "Install preflight component is unavailable."
                    )
            }
        } ?: InstallPreflightResult.SilentInstallerNotReady(
            "Timed out checking installer readiness."
        )
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val appContext = context.applicationContext
        val action = intent.action
        val packageName = intent.getStringExtra(ApkUpAutomationContract.EXTRA_PACKAGE_NAME)
        val ordered = isOrderedBroadcast
        val pendingResult = goAsync()

        val handle = pendingResult?.let { pr ->
            object : PendingBroadcastHandle {
                override fun setResult(code: Int, data: String, extras: Map<String, Any>) {
                    pr.setResult(code, data, mapToBundle(extras))
                }

                override fun finish() {
                    pr.finish()
                }
            }
        }

        executeBroadcastReceive(
            hasIntent = true,
            action = action,
            packageName = packageName,
            ordered = ordered,
            pendingHandle = handle,
            onSyncSetResult = { code, data, extras ->
                setResult(code, data, mapToBundle(extras))
            },
            deps = ReceiverDependencies(
                policyProvider = { get<AgentAutomationPolicy>() },
                updatesRepositoryProvider = { get<UpdatesRepository>() },
                prefsProvider = { get<Prefs>() },
                preflightProvider = { get<AutomationInstallPreflight>() },
                onScheduleCheckUpdates = {
                    UpdatesWorker.launchImmediate(WorkManager.getInstance(appContext))
                },
                onScheduleInstallPackage = { pkg ->
                    AutomationInstallWorker.enqueuePackage(WorkManager.getInstance(appContext), pkg)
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
                }
            )
        )
    }

    private fun mapToBundle(fields: Map<String, Any>): Bundle = Bundle().apply {
        fields.forEach { (key, value) ->
            when (value) {
                is String -> putString(key, value)
                is Int -> putInt(key, value)
                is Long -> putLong(key, value)
                is Boolean -> putBoolean(key, value)
            }
        }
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
