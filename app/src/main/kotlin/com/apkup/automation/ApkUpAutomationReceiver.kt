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
import com.apkup.data.ui.isWatchedApp
import com.apkup.repository.UpdatesRepository
import com.apkup.worker.ShizukuAutoUpdateWorker
import com.apkup.worker.UpdatesWorker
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

        val dispatcher = ApkUpAutomationDispatcher(
            policy = policy,
            onScheduleCheckUpdates = {
                UpdatesWorker.launchImmediate(WorkManager.getInstance(appContext))
            },
            onScheduleInstallPackage = { packageName ->
                AutomationInstallWorker.enqueuePackage(WorkManager.getInstance(appContext), packageName)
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
            }
        )

        val packageName = intent.getStringExtra(ApkUpAutomationContract.EXTRA_PACKAGE_NAME)
        val result = dispatcher.dispatch(intent.action, packageName)

        if (isOrderedBroadcast) {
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
            setResult(result.resultCode, payloadJson, extras)
        }
    }
}
