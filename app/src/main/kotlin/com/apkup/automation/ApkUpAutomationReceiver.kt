package com.apkup.automation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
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
import com.apkup.worker.ShizukuAutoUpdateWorker
import com.apkup.worker.UpdatesWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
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

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val appContext = context.applicationContext
        val policy = runCatching { get<AgentAutomationPolicy>() }.getOrNull() ?: return
        val updatesRepository = runCatching { get<UpdatesRepository>() }.getOrNull() ?: return
        val prefs = runCatching { get<Prefs>() }.getOrNull() ?: return

        val action = intent.action
        val packageName = intent.getStringExtra(ApkUpAutomationContract.EXTRA_PACKAGE_NAME)
        val ordered = isOrderedBroadcast
        val pendingResult = goAsync()

        if (pendingResult == null) {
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

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val installedApps = if (
                    action == ApkUpAutomationContract.ACTION_GET_STATUS &&
                    policy.isBroadcastReadCheckAllowed()
                ) {
                    runCatching { updatesRepository.getInstalledApps().getOrNull() }.getOrNull()
                } else {
                    null
                }
                val result = buildDispatcher(
                    appContext = appContext,
                    policy = policy,
                    updatesRepository = updatesRepository,
                    prefs = prefs,
                    installedApps = installedApps
                ).dispatch(action, packageName)
                if (ordered) {
                    val (payloadJson, extras) = buildResultPayload(result)
                    pendingResult.setResult(result.resultCode, payloadJson, extras)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun buildDispatcher(
        appContext: Context,
        policy: AgentAutomationPolicy,
        updatesRepository: UpdatesRepository,
        prefs: Prefs,
        installedApps: List<AppInstalled>?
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
        }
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
