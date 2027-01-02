package com.apkup.worker

import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationInstallAllReceiverTest {

    @Test
    fun `handleInstallAllBroadcast cancels update notification 42 and enqueues immediate REPLACE auto-update work`() {
        var cancelled = false
        var capturedName: String? = null
        var capturedPolicy: ExistingWorkPolicy? = null
        var capturedRequest: OneTimeWorkRequest? = null

        NotificationInstallAllReceiver.handleInstallAllBroadcast(
            cancelNotification = { cancelled = true },
            enqueueWork = { name, policy, request ->
                capturedName = name
                capturedPolicy = policy
                capturedRequest = request
            }
        )

        assertTrue(cancelled)
        assertEquals(42, NotificationInstallAllReceiver.UPDATE_NOTIFICATION_ID)
        assertEquals(ShizukuAutoUpdateWorker.WORK_NAME, capturedName)
        assertEquals(ExistingWorkPolicy.REPLACE, capturedPolicy)
        assertNotNull(capturedRequest)
        assertTrue(
            "Request must carry KEY_FORCE_IMMEDIATE = true",
            capturedRequest!!.workSpec.input.getBoolean(ShizukuAutoUpdateWorker.KEY_FORCE_IMMEDIATE, false)
        )
        assertEquals(
            false,
            capturedRequest!!.workSpec.input.getBoolean(ShizukuAutoUpdateWorker.KEY_FROM_AUTOMATION, true)
        )
    }

    @Test
    fun `handleInstallAllBroadcast still enqueues work even if notification cancellation throws`() {
        var enqueued = false

        NotificationInstallAllReceiver.handleInstallAllBroadcast(
            cancelNotification = { throw SecurityException("Notification service unavailable") },
            enqueueWork = { _, _, request ->
                enqueued = request.workSpec.input.getBoolean(ShizukuAutoUpdateWorker.KEY_FORCE_IMMEDIATE, false)
            }
        )

        assertTrue("Immediate install work must still enqueue when notification cancel fails", enqueued)
    }
}
