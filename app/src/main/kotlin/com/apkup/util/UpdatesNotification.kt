package com.apkup.util

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.apkup.R
import com.apkup.ui.activity.NotificationActionTrampolineActivity

internal data class AutoUpdateSummaryContent(
    val title: String,
    val contentText: String,
    val bigText: String
)

internal fun formatAutoUpdateSummary(
    updatedAppNames: List<String>,
    manualRequiredAppNames: List<String>,
    completeTitle: String,
    partialTitle: String,
    completeDescProvider: (Int) -> String,
    partialDescProvider: (Int, Int) -> String,
    updatedListProvider: (String) -> String,
    manualReadyListProvider: (String) -> String,
    pairipSkippedAppNames: List<String> = emptyList(),
    pairipOnlyTitle: String = partialTitle,
    pairipOnlyDescProvider: (Int) -> String = { count -> "$count skipped (Play Integrity)" },
    partialPairipDescProvider: (Int, Int) -> String = { updatedCount, pairipCount ->
        "${completeDescProvider(updatedCount)} • ${pairipOnlyDescProvider(pairipCount)}"
    },
    pairipSkippedListProvider: (String) -> String = { names ->
        "Skipped (Play Integrity — update via Google Play): $names"
    },
    cloudflareBlockedAppNames: List<String> = emptyList(),
    cloudflareOnlyDescProvider: (Int) -> String = { count -> "$count require browser check (APKMirror)" },
    cloudflareBlockedListProvider: (String) -> String = { names ->
        "Browser download required (APKMirror Cloudflare): $names"
    }
): AutoUpdateSummaryContent? {
    val updated = updatedAppNames.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    val cloudflare = cloudflareBlockedAppNames.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    val cloudflareSet = cloudflare.toSet()
    val manual = manualRequiredAppNames.map { it.trim() }.filter { it.isNotEmpty() && it !in cloudflareSet }.distinct()
    val pairip = pairipSkippedAppNames.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    if (updated.isEmpty() && pairip.isEmpty() && cloudflare.isEmpty()) return null

    if (updated.isEmpty()) {
        val contentText = when {
            pairip.isNotEmpty() && cloudflare.isNotEmpty() ->
                "${pairipOnlyDescProvider(pairip.size)} • ${cloudflareOnlyDescProvider(cloudflare.size)}"
            pairip.isNotEmpty() -> pairipOnlyDescProvider(pairip.size)
            else -> cloudflareOnlyDescProvider(cloudflare.size)
        }
        val bigText = buildString {
            appendLine(contentText)
            val lines = buildList {
                if (pairip.isNotEmpty()) add(pairipSkippedListProvider(pairip.joinToString(", ")))
                if (cloudflare.isNotEmpty()) add(cloudflareBlockedListProvider(cloudflare.joinToString(", ")))
                if (manual.isNotEmpty()) add(manualReadyListProvider(manual.joinToString(", ")))
            }
            append(lines.joinToString("\n"))
        }
        return AutoUpdateSummaryContent(
            title = if (pairip.isNotEmpty() && cloudflare.isEmpty()) pairipOnlyTitle else partialTitle,
            contentText = contentText,
            bigText = bigText
        )
    }

    val nonUpdatedCount = manual.size + cloudflare.size
    return when {
        nonUpdatedCount == 0 && pairip.isEmpty() -> {
            val contentText = completeDescProvider(updated.size)
            val bigText = buildString {
                appendLine(contentText)
                append(updatedListProvider(updated.joinToString(", ")))
            }
            AutoUpdateSummaryContent(
                title = completeTitle,
                contentText = contentText,
                bigText = bigText
            )
        }
        nonUpdatedCount == 0 -> {
            val contentText = partialPairipDescProvider(updated.size, pairip.size)
            val bigText = buildString {
                appendLine(contentText)
                appendLine(updatedListProvider(updated.joinToString(", ")))
                append(pairipSkippedListProvider(pairip.joinToString(", ")))
            }
            AutoUpdateSummaryContent(
                title = partialTitle,
                contentText = contentText,
                bigText = bigText
            )
        }
        else -> {
            val contentText = partialDescProvider(updated.size, nonUpdatedCount)
            val bigText = buildString {
                appendLine(contentText)
                val lines = buildList {
                    add(updatedListProvider(updated.joinToString(", ")))
                    if (cloudflare.isNotEmpty()) add(cloudflareBlockedListProvider(cloudflare.joinToString(", ")))
                    if (manual.isNotEmpty()) add(manualReadyListProvider(manual.joinToString(", ")))
                    if (pairip.isNotEmpty()) add(pairipSkippedListProvider(pairip.joinToString(", ")))
                }
                append(lines.joinToString("\n"))
            }
            AutoUpdateSummaryContent(
                title = partialTitle,
                contentText = contentText,
                bigText = bigText
            )
        }
    }
}

enum class AutoUpdateAbortReason {
    SHIZUKU_NOT_RUNNING,
    SHIZUKU_PERMISSION_MISSING,
    ROOT_UNAVAILABLE,
    LOW_BATTERY,
    LOW_STORAGE
}

interface AutoUpdateNotifier {
    fun showUpdateNotification(num: Int)
    fun showAutoUpdateSummaryNotification(
        updatedAppNames: List<String>,
        manualRequiredAppNames: List<String>
    )
    fun showAutoUpdateSummaryNotification(
        updatedAppNames: List<String>,
        manualRequiredAppNames: List<String>,
        manualRequiredPackageNames: List<String>
    ) {
        showAutoUpdateSummaryNotification(updatedAppNames, manualRequiredAppNames)
    }
    fun showAutoUpdateSummaryNotification(
        updatedAppNames: List<String>,
        manualRequiredAppNames: List<String>,
        manualRequiredPackageNames: List<String>,
        pairipSkippedAppNames: List<String> = emptyList()
    ) {
        showAutoUpdateSummaryNotification(
            updatedAppNames = updatedAppNames,
            manualRequiredAppNames = manualRequiredAppNames,
            manualRequiredPackageNames = manualRequiredPackageNames
        )
    }
    fun showAutoUpdateSummaryNotification(
        updatedAppNames: List<String>,
        manualRequiredAppNames: List<String>,
        manualRequiredPackageNames: List<String>,
        pairipSkippedAppNames: List<String>,
        cloudflareBlockedAppNames: List<String>
    ) {
        showAutoUpdateSummaryNotification(
            updatedAppNames = updatedAppNames,
            manualRequiredAppNames = manualRequiredAppNames,
            manualRequiredPackageNames = manualRequiredPackageNames,
            pairipSkippedAppNames = pairipSkippedAppNames
        )
    }
    fun showAutoUpdateAbortedNotification(reason: AutoUpdateAbortReason) {}
}

open class UpdatesNotification(private val context: Context) : AutoUpdateNotifier {

    companion object {
        const val UpdateAction = "com.apkup.action.OPEN_UPDATES"
        const val RETRY_FAILED_ACTION = "com.apkup.action.RETRY_FAILED_UPDATES"
        const val OPEN_FAILURE_DETAILS_ACTION = "com.apkup.action.OPEN_FAILURE_DETAILS"
        const val EXTRA_FAILED_PACKAGES = "com.apkup.extra.FAILED_PACKAGES"
        const val EXTRA_FAILURE_PACKAGE = "com.apkup.extra.FAILURE_PACKAGE"
        const val UPDATE_CHANNEL_ID = "update_notification_channel"
        const val CHECK_PROGRESS_NOTIFICATION_ID = 43
        private const val CHECK_PROGRESS_CHANNEL_ID = "update_check_progress_channel"
        private const val AUTOMATION_FAILURE_NOTIFICATION_BASE_ID = 6100
    }

    private val notificationManager get() = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val updateId = 42
    private val checkProgressId = CHECK_PROGRESS_NOTIFICATION_ID

    private fun openUpdatesPendingIntent(requestCode: Int, action: String = UpdateAction): PendingIntent {
        val intent = NotificationActionTrampolineActivity.createIntent(
            context = context,
            action = action
        )
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun buildCheckProgressNotification(
        checkedApps: Int? = null,
        totalApps: Int? = null,
        activeSource: String? = null
    ): Notification {
        createCheckProgressChannel()

        val title = if (!activeSource.isNullOrBlank()) {
            context.getString(R.string.notification_check_title_source, activeSource)
        } else {
            context.getString(R.string.notification_check_title)
        }

        val hasDeterminateProgress = checkedApps != null && totalApps != null && totalApps > 0
        val contentText = if (hasDeterminateProgress) {
            context.getString(
                R.string.notification_check_progress_text,
                checkedApps.coerceAtMost(totalApps),
                totalApps
            )
        } else {
            context.getString(R.string.updates_checking)
        }

        return NotificationCompat.Builder(context, CHECK_PROGRESS_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_refresh)
            .setContentTitle(title)
            .setContentText(contentText)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setProgress(
                if (hasDeterminateProgress) totalApps else 0,
                if (hasDeterminateProgress) checkedApps.coerceIn(0, totalApps) else 0,
                !hasDeterminateProgress
            )
            .setContentIntent(openUpdatesPendingIntent(requestCode = 1))
            .build()
    }

    @SuppressLint("MissingPermission")
    fun showCheckProgressNotification(
        checkedApps: Int?,
        totalApps: Int?,
        activeSource: String?
    ) {
        if (!areNotificationsEnabled()) return
        NotificationManagerCompat.from(context).notify(
            checkProgressId,
            buildCheckProgressNotification(checkedApps, totalApps, activeSource)
        )
    }

    fun cancelCheckProgressNotification() {
        runCatching {
            NotificationManagerCompat.from(context).cancel(checkProgressId)
        }
    }

    @SuppressLint("MissingPermission")
    fun showUpToDateNotification() {
        if (!areNotificationsEnabled()) return
        createNotificationChannel()
        val builder = NotificationCompat.Builder(context, UPDATE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_install)
            .setContentTitle(context.getString(R.string.notification_up_to_date_title))
            .setContentText(context.getString(R.string.notification_up_to_date_desc))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openUpdatesPendingIntent(requestCode = 5))
            .setAutoCancel(true)
        NotificationManagerCompat.from(context).notify(updateId, builder.build())
    }

    @SuppressLint("MissingPermission")
    fun showUpdateCheckFailedNotification() {
        if (!areNotificationsEnabled()) return
        createNotificationChannel()
        val builder = NotificationCompat.Builder(context, UPDATE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_install)
            .setContentTitle(context.getString(R.string.updates_error_title))
            .setContentText(context.getString(R.string.updates_error_message))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openUpdatesPendingIntent(requestCode = 6))
            .setAutoCancel(true)
        NotificationManagerCompat.from(context).notify(updateId, builder.build())
    }

    @SuppressLint("MissingPermission")
    override fun showUpdateNotification(num: Int) {
        showUpdateNotification(num = num, silentInstallerReadyOverride = null)
    }

    @SuppressLint("MissingPermission")
    fun showUpdateNotification(num: Int, silentInstallerReadyOverride: Boolean? = null) {
        if (!areNotificationsEnabled()) return
        createNotificationChannel()

        val builder = NotificationCompat.Builder(context, UPDATE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_install)
            .setContentTitle(context.getString(R.string.notification_update_title))
            .setContentText(context.resources.getQuantityString(R.plurals.notification_update_description, num, num))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(openUpdatesPendingIntent(requestCode = 0))
            .setAutoCancel(true)

        val koin = runCatching { org.koin.java.KoinJavaComponent.getKoin() }.getOrNull()
        val prefs = runCatching { koin?.getOrNull<com.apkup.prefs.Prefs>() }.getOrNull()
        val sessionInstaller = runCatching { koin?.getOrNull<SessionInstaller>() }.getOrNull()
        val installerConfigured = prefs != null && (prefs.useShizukuInstaller.get() || prefs.useRootInstaller.get())
        val installerReady = silentInstallerReadyOverride ?: (sessionInstaller?.isSilentInstallerReady() ?: false)
        if (installerConfigured && installerReady && num > 0) {
            val installIntent = Intent(context, com.apkup.worker.NotificationInstallAllReceiver::class.java).apply {
                setPackage(context.packageName)
            }
            val installPendingIntent = PendingIntent.getBroadcast(
                context,
                4,
                installIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(
                R.drawable.ic_install,
                context.getString(R.string.notification_install_all_action),
                installPendingIntent
            )
        }

        NotificationManagerCompat.from(context).notify(updateId, builder.build())
    }

    @SuppressLint("MissingPermission")
    override fun showAutoUpdateAbortedNotification(reason: AutoUpdateAbortReason) {
        if (!areNotificationsEnabled()) return
        createNotificationChannel()

        val (titleRes, descRes) = when (reason) {
            AutoUpdateAbortReason.SHIZUKU_NOT_RUNNING ->
                R.string.notification_auto_update_aborted_title to R.string.notification_auto_update_abort_shizuku_not_running
            AutoUpdateAbortReason.SHIZUKU_PERMISSION_MISSING ->
                R.string.notification_auto_update_aborted_title to R.string.notification_auto_update_abort_shizuku_permission
            AutoUpdateAbortReason.ROOT_UNAVAILABLE ->
                R.string.notification_auto_update_aborted_title to R.string.notification_auto_update_abort_root_unavailable
            AutoUpdateAbortReason.LOW_BATTERY ->
                R.string.notification_auto_update_paused_title to R.string.notification_auto_update_abort_low_battery
            AutoUpdateAbortReason.LOW_STORAGE ->
                R.string.notification_auto_update_paused_title to R.string.notification_auto_update_abort_low_storage
        }
        val desc = context.getString(descRes)
        val builder = NotificationCompat.Builder(context, UPDATE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_install)
            .setContentTitle(context.getString(titleRes))
            .setContentText(desc)
            .setStyle(NotificationCompat.BigTextStyle().bigText(desc))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(openUpdatesPendingIntent(requestCode = 7))
            .setAutoCancel(true)
        if (reason == AutoUpdateAbortReason.LOW_STORAGE) {
            val storageIntent = SessionInstaller.buildStorageSettingsIntent(context)
            val storagePendingIntent = PendingIntent.getActivity(
                context,
                9,
                storageIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(
                R.drawable.ic_install,
                context.getString(R.string.install_failure_action_storage_settings),
                storagePendingIntent
            )
        }
        NotificationManagerCompat.from(context).notify(updateId, builder.build())
    }

    @SuppressLint("MissingPermission")
    open fun showAutomationInstallFailureNotification(
        packageName: String,
        appName: String?,
        status: String,
        message: String
    ) {
        if (!areNotificationsEnabled()) return
        createNotificationChannel()

        val displayName = appName?.takeIf { it.isNotBlank() }
            ?: packageName.ifBlank { context.getString(R.string.app_name) }
        val title = if (status == "BROWSER_REQUIRED") {
            context.getString(R.string.notification_automation_browser_required_title, displayName)
        } else {
            context.getString(R.string.notification_automation_install_failed_title, displayName)
        }
        val contentText = message.ifBlank {
            if (status == "BROWSER_REQUIRED") {
                context.getString(R.string.notification_automation_browser_required_text)
            } else {
                context.getString(R.string.notification_automation_install_failed_text)
            }
        }
        val notificationId = AUTOMATION_FAILURE_NOTIFICATION_BASE_ID + (packageName.hashCode() and 0x0FFF)
        val detailsIntent = NotificationActionTrampolineActivity.createIntent(
            context = context,
            action = OPEN_FAILURE_DETAILS_ACTION,
            failurePackageName = packageName
        )
        val detailsPendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            detailsIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(context, UPDATE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_install)
            .setContentTitle(title)
            .setContentText(contentText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(contentText))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(openUpdatesPendingIntent(requestCode = 8))
            .addAction(
                R.drawable.ic_install,
                context.getString(R.string.install_failure_action_error_details),
                detailsPendingIntent
            )
            .setAutoCancel(true)
        NotificationManagerCompat.from(context).notify(notificationId, builder.build())
    }

    @SuppressLint("MissingPermission")
    override fun showAutoUpdateSummaryNotification(
        updatedAppNames: List<String>,
        manualRequiredAppNames: List<String>
    ) {
        showAutoUpdateSummaryNotification(
            updatedAppNames = updatedAppNames,
            manualRequiredAppNames = manualRequiredAppNames,
            manualRequiredPackageNames = emptyList()
        )
    }

    @SuppressLint("MissingPermission")
    override fun showAutoUpdateSummaryNotification(
        updatedAppNames: List<String>,
        manualRequiredAppNames: List<String>,
        manualRequiredPackageNames: List<String>
    ) {
        showAutoUpdateSummaryNotification(
            updatedAppNames = updatedAppNames,
            manualRequiredAppNames = manualRequiredAppNames,
            manualRequiredPackageNames = manualRequiredPackageNames,
            pairipSkippedAppNames = emptyList()
        )
    }

    @SuppressLint("MissingPermission")
    override fun showAutoUpdateSummaryNotification(
        updatedAppNames: List<String>,
        manualRequiredAppNames: List<String>,
        manualRequiredPackageNames: List<String>,
        pairipSkippedAppNames: List<String>
    ) {
        showAutoUpdateSummaryNotification(
            updatedAppNames = updatedAppNames,
            manualRequiredAppNames = manualRequiredAppNames,
            manualRequiredPackageNames = manualRequiredPackageNames,
            pairipSkippedAppNames = pairipSkippedAppNames,
            cloudflareBlockedAppNames = emptyList()
        )
    }

    @SuppressLint("MissingPermission")
    override fun showAutoUpdateSummaryNotification(
        updatedAppNames: List<String>,
        manualRequiredAppNames: List<String>,
        manualRequiredPackageNames: List<String>,
        pairipSkippedAppNames: List<String>,
        cloudflareBlockedAppNames: List<String>
    ) {
        val updated = updatedAppNames.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val cloudflare = cloudflareBlockedAppNames.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val manual = manualRequiredAppNames.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val pairip = pairipSkippedAppNames.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (updated.isEmpty() && manual.isEmpty() && pairip.isEmpty() && cloudflare.isEmpty()) return
        if (updated.isEmpty() && pairip.isEmpty() && cloudflare.isEmpty()) {
            showUpdateNotification(manual.size)
            return
        }
        if (!areNotificationsEnabled()) return

        val summary = formatAutoUpdateSummary(
            updatedAppNames = updated,
            manualRequiredAppNames = manual,
            completeTitle = context.getString(R.string.notification_auto_update_complete_title),
            partialTitle = context.getString(R.string.notification_auto_update_partial_title),
            completeDescProvider = { count ->
                context.resources.getQuantityString(
                    R.plurals.notification_auto_update_complete_desc,
                    count,
                    count
                )
            },
            partialDescProvider = { updatedCount, manualCount ->
                context.getString(
                    R.string.notification_auto_update_partial_desc,
                    updatedCount,
                    manualCount
                )
            },
            updatedListProvider = { names ->
                context.getString(R.string.notification_auto_update_updated_list, names)
            },
            manualReadyListProvider = { names ->
                context.getString(R.string.notification_auto_update_manual_ready_list, names)
            },
            pairipSkippedAppNames = pairip,
            pairipOnlyTitle = context.getString(R.string.notification_auto_update_pairip_only_title),
            pairipOnlyDescProvider = { count ->
                context.getString(R.string.notification_auto_update_pairip_only_desc, count)
            },
            partialPairipDescProvider = { updatedCount, pairipCount ->
                context.getString(
                    R.string.notification_auto_update_partial_pairip_desc,
                    updatedCount,
                    pairipCount
                )
            },
            pairipSkippedListProvider = { names ->
                context.getString(R.string.notification_auto_update_pairip_skipped_list, names)
            },
            cloudflareBlockedAppNames = cloudflare,
            cloudflareOnlyDescProvider = { count ->
                context.getString(R.string.notification_auto_update_cloudflare_only_desc, count)
            },
            cloudflareBlockedListProvider = { names ->
                context.getString(R.string.notification_auto_update_cloudflare_list, names)
            }
        ) ?: return

        createNotificationChannel()

        val builder = NotificationCompat.Builder(context, UPDATE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_install)
            .setContentTitle(summary.title)
            .setContentText(summary.contentText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(summary.bigText))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(openUpdatesPendingIntent(requestCode = 2))
            .setAutoCancel(true)

        if (manual.isNotEmpty()) {
            val failedPackages = manualRequiredPackageNames
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
            val retryIntent = NotificationActionTrampolineActivity.createIntent(
                context = context,
                action = RETRY_FAILED_ACTION,
                failedPackages = failedPackages
            )
            val retryPendingIntent = PendingIntent.getActivity(
                context,
                3,
                retryIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(
                R.drawable.ic_install,
                context.getString(R.string.batch_retry_failed_short),
                retryPendingIntent
            )
        }

        NotificationManagerCompat.from(context).notify(updateId, builder.build())
    }

    private fun areNotificationsEnabled() = NotificationManagerCompat
        .from(context)
        .areNotificationsEnabled()

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            UPDATE_CHANNEL_ID,
            context.getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.notification_channel_description)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun createCheckProgressChannel() {
        val channel = NotificationChannel(
            CHECK_PROGRESS_CHANNEL_ID,
            context.getString(R.string.notification_check_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.notification_check_channel_desc)
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        notificationManager.createNotificationChannel(channel)
    }
}
