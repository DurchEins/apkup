package com.apkup.worker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf

class NotificationInstallAllReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        handleInstallAllBroadcast(
            cancelNotification = {
                NotificationManagerCompat.from(context).cancel(UPDATE_NOTIFICATION_ID)
            },
            enqueueWork = { workName, policy, request ->
                WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                    workName,
                    policy,
                    request
                )
            }
        )
    }

    companion object {
        internal const val UPDATE_NOTIFICATION_ID = 42
        internal const val UNIQUE_WORK_NAME = "NotificationInstallAll"

        internal fun buildImmediateAutoUpdateRequest() =
            OneTimeWorkRequestBuilder<ShizukuAutoUpdateWorker>()
                .setInputData(workDataOf(ShizukuAutoUpdateWorker.KEY_FORCE_IMMEDIATE to true))
                .build()

        internal fun handleInstallAllBroadcast(
            cancelNotification: () -> Unit,
            enqueueWork: (String, ExistingWorkPolicy, androidx.work.OneTimeWorkRequest) -> Unit
        ) {
            runCatching { cancelNotification() }
            val request = buildImmediateAutoUpdateRequest()
            enqueueWork(UNIQUE_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
