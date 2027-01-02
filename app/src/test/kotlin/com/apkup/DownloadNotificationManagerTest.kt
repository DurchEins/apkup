package com.apkup

import com.apkup.util.BatchProgressSummary
import com.apkup.util.DownloadNotificationContent
import com.apkup.util.resolveDownloadNotificationSpec
import com.apkup.worker.DownloadCancelReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadNotificationManagerTest {

    @Test
    fun `title switching queueRemaining clamping and smallIcon selection cover single vs batch states`() {
        val single = resolveDownloadNotificationSpec(
            appName = "Signal",
            currentBytes = 0L,
            totalBytes = 0L,
            isInstalling = false,
            activeUpdateId = 42,
            batchIndex = 1,
            batchTotal = 1
        )
        assertFalse(single.useBatchTitle)
        assertEquals(0, single.queueRemaining)
        assertEquals(R.drawable.ic_download, single.smallIconRes)

        val batch = resolveDownloadNotificationSpec(
            appName = "Firefox",
            currentBytes = 50L,
            totalBytes = 100L,
            isInstalling = true,
            activeUpdateId = 43,
            batchIndex = 2,
            batchTotal = 5
        )
        assertTrue(batch.useBatchTitle)
        assertEquals(3, batch.queueRemaining)
        assertEquals(R.drawable.ic_install, batch.smallIconRes)

        // batchIndex > batchTotal clamps queueRemaining to 0
        val overIndexed = resolveDownloadNotificationSpec(
            appName = "Neo Store",
            currentBytes = 10L,
            totalBytes = 100L,
            isInstalling = false,
            activeUpdateId = 44,
            batchIndex = 7,
            batchTotal = 3
        )
        assertEquals(0, overIndexed.queueRemaining)
    }

    @Test
    fun `all eight content branches state precedence percent clamping and ETA formatting resolve deterministically`() {
        val summaryWithEta = BatchProgressSummary(
            currentStep = 2,
            totalCount = 4,
            completedCount = 1,
            transferredBytes = 40_000_000L,
            totalKnownBytes = 80_000_000L,
            overallPercent = 50,
            speedBytesPerSec = 4_000_000L,
            etaSeconds = 10L
        )

        // 1. isInstalling && isSaveOnly takes top precedence over waiting, resolving, and batch progress
        val saving = resolveDownloadNotificationSpec(
            appName = "Aegis",
            currentBytes = 100L,
            totalBytes = 100L,
            isInstalling = true,
            isSaveOnly = true,
            isWaitingForInstall = true,
            isResolvingLink = true,
            activeUpdateId = 1,
            batchIndex = 1,
            batchTotal = 3,
            batchSummary = summaryWithEta
        )
        assertEquals(DownloadNotificationContent.SavingNamed("Aegis"), saving.content)
        assertEquals(0, saving.progressPercent)
        assertTrue(saving.indeterminate)

        // 2. isInstalling (non-saveOnly) takes precedence over waiting, resolving, and progress
        val installing = resolveDownloadNotificationSpec(
            appName = "Aegis",
            currentBytes = 100L,
            totalBytes = 100L,
            isInstalling = true,
            isSaveOnly = false,
            isWaitingForInstall = true,
            activeUpdateId = 1,
            batchIndex = 1,
            batchTotal = 3,
            batchSummary = summaryWithEta
        )
        assertEquals(DownloadNotificationContent.InstallingNamed("Aegis"), installing.content)
        assertEquals(0, installing.progressPercent)
        assertTrue(installing.indeterminate)

        // 3. isWaitingForInstall -> 100%, determinate
        val waiting = resolveDownloadNotificationSpec(
            appName = "Aegis",
            currentBytes = 100L,
            totalBytes = 100L,
            isInstalling = false,
            isWaitingForInstall = true,
            isResolvingLink = true,
            activeUpdateId = 1
        )
        assertEquals(DownloadNotificationContent.WaitingForInstall, waiting.content)
        assertEquals(100, waiting.progressPercent)
        assertFalse(waiting.indeterminate)

        // 4. isResolvingLink triggers ONLY when currentBytes == 0L; once bytes flow, falls through to progress
        val resolvingZero = resolveDownloadNotificationSpec(
            appName = "APKMirror App",
            currentBytes = 0L,
            totalBytes = 1_000L,
            isInstalling = false,
            isResolvingLink = true,
            activeUpdateId = 2
        )
        assertEquals(DownloadNotificationContent.ResolvingApkMirrorLink, resolvingZero.content)
        assertTrue(resolvingZero.indeterminate)

        val resolvingAfterBytes = resolveDownloadNotificationSpec(
            appName = "APKMirror App",
            currentBytes = 250L,
            totalBytes = 1_000L,
            isInstalling = false,
            isResolvingLink = true,
            activeUpdateId = 2
        )
        assertTrue(resolvingAfterBytes.content is DownloadNotificationContent.SingleKnownProgress)
        assertEquals(25, resolvingAfterBytes.progressPercent)

        // 5. BatchKnownProgress when batchTotal > 1, overallPercent != null, totalKnownBytes > 0
        val batchProgress = resolveDownloadNotificationSpec(
            appName = "Batch App",
            currentBytes = 10L,
            totalBytes = 100L,
            isInstalling = false,
            activeUpdateId = 3,
            batchIndex = 2,
            batchTotal = 4,
            batchSummary = summaryWithEta
        )
        val batchContent = batchProgress.content as DownloadNotificationContent.BatchKnownProgress
        assertEquals(50, batchContent.overallPercent)
        assertNotNull(batchContent.etaText)
        assertFalse(batchProgress.indeterminate)

        // Batch fallback when totalKnownBytes == 0 or overallPercent == null falls back to SingleKnownProgress
        val batchFallback = resolveDownloadNotificationSpec(
            appName = "Batch Fallback",
            currentBytes = 300L,
            totalBytes = 1_000L,
            isInstalling = false,
            activeUpdateId = 4,
            batchIndex = 1,
            batchTotal = 3,
            batchSummary = summaryWithEta.copy(overallPercent = null)
        )
        val singleQueued = batchFallback.content as DownloadNotificationContent.SingleKnownProgress
        assertEquals(30, singleQueued.percent)
        assertEquals(2, singleQueued.queueRemaining)
        assertNull("Queued suffix suppresses single-item ETA text", singleQueued.etaText)

        // 6. SingleKnownProgress clamps < 0% and > 100%, and includes ETA when queueRemaining == 0
        val clampedHigh = resolveDownloadNotificationSpec(
            appName = "Overshoot",
            currentBytes = 2_500L,
            totalBytes = 1_000L,
            isInstalling = false,
            activeUpdateId = 5,
            batchIndex = 1,
            batchTotal = 1,
            batchSummary = summaryWithEta.copy(etaSeconds = 90L)
        )
        val highContent = clampedHigh.content as DownloadNotificationContent.SingleKnownProgress
        assertEquals(100, highContent.percent)
        assertNotNull(highContent.etaText)

        val clampedLow = resolveDownloadNotificationSpec(
            appName = "NegativeBytes",
            currentBytes = -50L,
            totalBytes = 1_000L,
            isInstalling = false,
            activeUpdateId = 6
        )
        assertEquals(0, clampedLow.progressPercent)

        // 7. DownloadStarting when currentBytes == 0L && totalBytes == 0L
        val starting = resolveDownloadNotificationSpec(
            appName = "Starting App",
            currentBytes = 0L,
            totalBytes = 0L,
            isInstalling = false,
            activeUpdateId = 7
        )
        assertEquals(DownloadNotificationContent.DownloadStarting, starting.content)
        assertTrue(starting.indeterminate)

        // 8. DownloadUnknownSize when totalBytes <= 0L and currentBytes > 0L (chunked stream without Content-Length)
        val unknownSize = resolveDownloadNotificationSpec(
            appName = "Chunked App",
            currentBytes = 16_384L,
            totalBytes = -1L,
            isInstalling = false,
            activeUpdateId = 8
        )
        assertEquals(DownloadNotificationContent.DownloadUnknownSize, unknownSize.content)
        assertTrue(unknownSize.indeterminate)
    }

    @Test
    fun `cancelAction truth table omits action when installing or activeUpdateId null and selects single vs batch action`() {
        // Installing -> null cancelAction
        assertNull(
            resolveDownloadNotificationSpec(
                appName = "App",
                currentBytes = 50L,
                totalBytes = 100L,
                isInstalling = true,
                activeUpdateId = 10,
                batchTotal = 1
            ).cancelAction
        )

        // activeUpdateId == null -> null cancelAction
        assertNull(
            resolveDownloadNotificationSpec(
                appName = "App",
                currentBytes = 50L,
                totalBytes = 100L,
                isInstalling = false,
                activeUpdateId = null,
                batchTotal = 3
            ).cancelAction
        )

        // Single active download -> ACTION_CANCEL_DOWNLOAD + R.string.action_cancel
        val singleCancel = resolveDownloadNotificationSpec(
            appName = "App",
            currentBytes = 50L,
            totalBytes = 100L,
            isInstalling = false,
            activeUpdateId = 77,
            batchTotal = 1
        ).cancelAction
        assertNotNull(singleCancel)
        assertEquals(DownloadCancelReceiver.ACTION_CANCEL_DOWNLOAD, singleCancel!!.action)
        assertEquals(77, singleCancel.updateId)
        assertEquals(R.string.action_cancel, singleCancel.labelRes)

        // Batch active download -> ACTION_CANCEL_ALL + R.string.queue_cancel_all
        val batchCancel = resolveDownloadNotificationSpec(
            appName = "App",
            currentBytes = 50L,
            totalBytes = 100L,
            isInstalling = false,
            activeUpdateId = 88,
            batchIndex = 1,
            batchTotal = 4
        ).cancelAction
        assertNotNull(batchCancel)
        assertEquals(DownloadCancelReceiver.ACTION_CANCEL_ALL, batchCancel!!.action)
        assertEquals(88, batchCancel.updateId)
        assertEquals(R.string.queue_cancel_all, batchCancel.labelRes)
    }
}
