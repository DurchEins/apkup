package com.apkup.util

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import com.apkup.R
import com.apkup.ui.activity.NotificationActionTrampolineActivity
import com.apkup.worker.DownloadCancelReceiver

internal sealed class DownloadNotificationContent {
    data class SavingNamed(val appName: String) : DownloadNotificationContent()
    data class InstallingNamed(val appName: String) : DownloadNotificationContent()
    data object WaitingForInstall : DownloadNotificationContent()
    data object ResolvingApkMirrorLink : DownloadNotificationContent()
    data class BatchKnownProgress(
        val transferredBytes: Long,
        val totalKnownBytes: Long,
        val overallPercent: Int,
        val etaText: String?
    ) : DownloadNotificationContent()
    data class SingleKnownProgress(
        val currentBytes: Long,
        val totalBytes: Long,
        val percent: Int,
        val queueRemaining: Int,
        val etaText: String?
    ) : DownloadNotificationContent()
    data object DownloadStarting : DownloadNotificationContent()
    data object DownloadUnknownSize : DownloadNotificationContent()
}

internal data class DownloadCancelActionSpec(
    val action: String,
    val updateId: Int,
    val labelRes: Int
)

internal data class DownloadNotificationSpec(
    val useBatchTitle: Boolean,
    val appName: String,
    val batchIndex: Int,
    val batchTotal: Int,
    val queueRemaining: Int,
    val smallIconRes: Int,
    val content: DownloadNotificationContent,
    val progressPercent: Int,
    val indeterminate: Boolean,
    val cancelAction: DownloadCancelActionSpec?
)

internal fun resolveDownloadNotificationSpec(
    appName: String,
    currentBytes: Long,
    totalBytes: Long,
    isInstalling: Boolean,
    activeUpdateId: Int?,
    batchIndex: Int = 1,
    batchTotal: Int = 1,
    isResolvingLink: Boolean = false,
    batchSummary: BatchProgressSummary? = null,
    isSaveOnly: Boolean = false,
    isWaitingForInstall: Boolean = false
): DownloadNotificationSpec {
    val useBatchTitle = batchTotal > 1
    val queueRemaining = (batchTotal - batchIndex).coerceAtLeast(0)
    val batchPct = batchSummary?.overallPercent
    val etaText = batchSummary?.etaSeconds?.let { BatchProgressCalculator.formatEta(it) }

    val (content, percent, indeterminate) = when {
        isInstalling && isSaveOnly -> {
            Triple(DownloadNotificationContent.SavingNamed(appName), 0, true)
        }
        isInstalling -> {
            Triple(DownloadNotificationContent.InstallingNamed(appName), 0, true)
        }
        isWaitingForInstall -> {
            Triple(DownloadNotificationContent.WaitingForInstall, 100, false)
        }
        isResolvingLink && currentBytes == 0L -> {
            Triple(DownloadNotificationContent.ResolvingApkMirrorLink, 0, true)
        }
        batchTotal > 1 && batchPct != null && batchSummary.totalKnownBytes > 0L -> {
            val clampedBatchPct = batchPct.coerceIn(0, 100)
            Triple(
                DownloadNotificationContent.BatchKnownProgress(
                    transferredBytes = batchSummary.transferredBytes,
                    totalKnownBytes = batchSummary.totalKnownBytes,
                    overallPercent = clampedBatchPct,
                    etaText = etaText
                ),
                clampedBatchPct,
                false
            )
        }
        totalBytes > 0L -> {
            val pct = ((currentBytes * 100) / totalBytes).toInt().coerceIn(0, 100)
            Triple(
                DownloadNotificationContent.SingleKnownProgress(
                    currentBytes = currentBytes,
                    totalBytes = totalBytes,
                    percent = pct,
                    queueRemaining = queueRemaining,
                    etaText = if (queueRemaining > 0) null else etaText
                ),
                pct,
                false
            )
        }
        currentBytes == 0L && totalBytes == 0L -> {
            Triple(DownloadNotificationContent.DownloadStarting, 0, true)
        }
        else -> {
            Triple(DownloadNotificationContent.DownloadUnknownSize, 0, true)
        }
    }

    val smallIconRes = if (isInstalling) R.drawable.ic_install else R.drawable.ic_download
    val cancelAction = if (!isInstalling && activeUpdateId != null) {
        DownloadCancelActionSpec(
            action = if (batchTotal > 1) {
                DownloadCancelReceiver.ACTION_CANCEL_ALL
            } else {
                DownloadCancelReceiver.ACTION_CANCEL_DOWNLOAD
            },
            updateId = activeUpdateId,
            labelRes = if (batchTotal > 1) R.string.queue_cancel_all else R.string.action_cancel
        )
    } else {
        null
    }

    return DownloadNotificationSpec(
        useBatchTitle = useBatchTitle,
        appName = appName,
        batchIndex = batchIndex,
        batchTotal = batchTotal,
        queueRemaining = queueRemaining,
        smallIconRes = smallIconRes,
        content = content,
        progressPercent = percent,
        indeterminate = indeterminate,
        cancelAction = cancelAction
    )
}

class DownloadNotificationManager @JvmOverloads constructor(
    private val context: Context,
    private val clockMillis: () -> Long = { System.currentTimeMillis() }
) {

    companion object {
        const val CHANNEL_ID = "download_install_channel"
        const val NOTIFICATION_ID = 2001
        private const val THROTTLE_MS = 250L
    }

    private val notificationManager by lazy {
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    }

    @Volatile
    private var lastUpdateTime = 0L

    @Volatile
    private var lastPercent = -1

    init {
        runCatching { createNotificationChannel() }
    }

    fun createNotificationChannel() {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.notification_channel_downloads),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.notification_channel_downloads_desc)
                setShowBadge(false)
                enableLights(false)
                enableVibration(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    /**
     * Determines whether to throttle a notification update based on elapsed time and progress delta.
     */
    @Synchronized
    fun shouldThrottle(percent: Int, force: Boolean = false): Boolean {
        val now = clockMillis()
        if (force) {
            lastUpdateTime = now
            lastPercent = percent
            return false
        }
        val timeDelta = now - lastUpdateTime
        val percentDelta = kotlin.math.abs(percent - lastPercent)

        return if (timeDelta >= THROTTLE_MS || percentDelta >= 2 || percent == 100 || percent == 0) {
            lastUpdateTime = now
            lastPercent = percent
            false
        } else {
            true
        }
    }

    /**
     * Builds ongoing notification for active download or installation.
     */
    fun buildNotification(
        appName: String,
        currentBytes: Long,
        totalBytes: Long,
        isInstalling: Boolean,
        activeUpdateId: Int?,
        batchIndex: Int = 1,
        batchTotal: Int = 1,
        isResolvingLink: Boolean = false,
        batchSummary: BatchProgressSummary? = null,
        isSaveOnly: Boolean = false,
        isWaitingForInstall: Boolean = false
    ): Notification {
        val spec = resolveDownloadNotificationSpec(
            appName = appName,
            currentBytes = currentBytes,
            totalBytes = totalBytes,
            isInstalling = isInstalling,
            activeUpdateId = activeUpdateId,
            batchIndex = batchIndex,
            batchTotal = batchTotal,
            isResolvingLink = isResolvingLink,
            batchSummary = batchSummary,
            isSaveOnly = isSaveOnly,
            isWaitingForInstall = isWaitingForInstall
        )

        val title = if (spec.useBatchTitle) {
            context.getString(R.string.notification_batch_title, spec.appName, spec.batchIndex, spec.batchTotal)
        } else {
            spec.appName
        }

        val contentText = when (val content = spec.content) {
            is DownloadNotificationContent.SavingNamed ->
                context.getString(R.string.notification_saving_named, content.appName)
            is DownloadNotificationContent.InstallingNamed ->
                context.getString(R.string.notification_installing_named, content.appName)
            DownloadNotificationContent.WaitingForInstall ->
                context.getString(R.string.queue_status_waiting_install)
            DownloadNotificationContent.ResolvingApkMirrorLink ->
                context.getString(R.string.queue_status_resolving_apkmirror)
            is DownloadNotificationContent.BatchKnownProgress -> {
                val currFormatted = Formatter.formatFileSize(context, content.transferredBytes)
                val totFormatted = Formatter.formatFileSize(context, content.totalKnownBytes)
                if (content.etaText != null) {
                    "$currFormatted / $totFormatted · ${content.overallPercent}% (${content.etaText})"
                } else {
                    "$currFormatted / $totFormatted · ${content.overallPercent}%"
                }
            }
            is DownloadNotificationContent.SingleKnownProgress -> {
                val currFormatted = Formatter.formatFileSize(context, content.currentBytes)
                val totFormatted = Formatter.formatFileSize(context, content.totalBytes)
                if (content.queueRemaining > 0) {
                    context.getString(
                        R.string.notification_download_progress_queued,
                        currFormatted,
                        totFormatted,
                        content.percent,
                        content.queueRemaining
                    )
                } else if (content.etaText != null) {
                    "${context.getString(R.string.notification_download_progress, currFormatted, totFormatted, content.percent)} · ${content.etaText}"
                } else {
                    context.getString(R.string.notification_download_progress, currFormatted, totFormatted, content.percent)
                }
            }
            DownloadNotificationContent.DownloadStarting ->
                context.getString(R.string.notification_download_starting)
            DownloadNotificationContent.DownloadUnknownSize ->
                context.getString(R.string.notification_download_unknown)
        }

        val tapIntent = NotificationActionTrampolineActivity.createIntent(
            context = context,
            action = UpdatesNotification.UpdateAction
        )
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            0,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(spec.smallIconRes)
            .setContentTitle(title)
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(contentPendingIntent)

        if (spec.indeterminate) {
            builder.setProgress(0, 0, true)
        } else {
            builder.setProgress(100, spec.progressPercent, false)
        }

        spec.cancelAction?.let { cancelSpec ->
            val cancelIntent = Intent(context, DownloadCancelReceiver::class.java).apply {
                action = cancelSpec.action
                putExtra(DownloadCancelReceiver.EXTRA_UPDATE_ID, cancelSpec.updateId)
                setPackage(context.packageName)
            }
            val cancelPendingIntent = PendingIntent.getBroadcast(
                context,
                cancelSpec.updateId,
                cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                context.getString(cancelSpec.labelRes),
                cancelPendingIntent
            )
        }

        return builder.build()
    }

    fun update(notification: Notification) {
        runCatching { notificationManager.notify(NOTIFICATION_ID, notification) }
    }

    fun cancel() {
        runCatching { notificationManager.cancel(NOTIFICATION_ID) }
    }
}
