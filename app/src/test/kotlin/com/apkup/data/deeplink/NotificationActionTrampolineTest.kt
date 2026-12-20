package com.apkup.data.deeplink

import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.Link
import com.apkup.data.ui.TrackedUpdateFailure
import com.apkup.data.ui.UpdateFailure
import com.apkup.ui.activity.NotificationActionGate
import com.apkup.ui.activity.NotificationActionTrampolineActivity
import com.apkup.util.UpdatesNotification
import com.apkup.viewmodel.MainViewModel
import com.apkup.viewmodel.selectRetryableFailedUpdates
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class NotificationActionTrampolineTest {

    @Before
    fun setUp() {
        NotificationActionGate.clearForTests()
    }

    @After
    fun tearDown() {
        NotificationActionGate.clearForTests()
    }

    @Test
    fun `external intents without in-process gate token are rejected`() {
        assertNull(
            MainViewModel.consumeVerifiedNotificationAction(
                action = UpdatesNotification.RETRY_FAILED_ACTION,
                token = null,
                isFromHistory = false
            )
        )
        assertNull(
            MainViewModel.consumeVerifiedNotificationAction(
                action = UpdatesNotification.RETRY_FAILED_ACTION,
                token = "forged-external-token",
                isFromHistory = false
            )
        )
        assertNull(
            MainViewModel.consumeVerifiedNotificationAction(
                action = UpdatesNotification.UpdateAction,
                token = null,
                isFromHistory = false
            )
        )
        assertNull(
            MainViewModel.consumeVerifiedNotificationAction(
                action = UpdatesNotification.UpdateAction,
                token = "forged-external-token",
                isFromHistory = false
            )
        )
    }

    @Test
    fun `authenticated trampoline actions succeed once and resist replay or action mismatch`() {
        val retryToken = NotificationActionGate.mark(
            action = UpdatesNotification.RETRY_FAILED_ACTION,
            failedPackages = listOf(" org.example.failed ", "", "org.example.failed", "org.example.second")
        )

        // Token issued for RETRY_FAILED_ACTION must not authorize UpdateAction.
        assertNull(
            MainViewModel.consumeVerifiedNotificationAction(
                action = UpdatesNotification.UpdateAction,
                token = retryToken,
                isFromHistory = false
            )
        )

        // Matching action consumes the token and returns normalized failed packages.
        val verifiedRetry = MainViewModel.consumeVerifiedNotificationAction(
            action = UpdatesNotification.RETRY_FAILED_ACTION,
            token = retryToken,
            isFromHistory = false
        )
        assertNotNull(verifiedRetry)
        assertEquals(UpdatesNotification.RETRY_FAILED_ACTION, verifiedRetry!!.action)
        assertEquals(listOf("org.example.failed", "org.example.second"), verifiedRetry.failedPackages)

        // One-shot: replaying the same token must fail.
        assertNull(
            MainViewModel.consumeVerifiedNotificationAction(
                action = UpdatesNotification.RETRY_FAILED_ACTION,
                token = retryToken,
                isFromHistory = false
            )
        )

        // Authenticated UpdateAction also works once.
        val openToken = NotificationActionGate.mark(action = UpdatesNotification.UpdateAction)
        val verifiedOpen = MainViewModel.consumeVerifiedNotificationAction(
            action = UpdatesNotification.UpdateAction,
            token = openToken,
            isFromHistory = false
        )
        assertNotNull(verifiedOpen)
        assertEquals(UpdatesNotification.UpdateAction, verifiedOpen!!.action)
        assertTrue(verifiedOpen.failedPackages.isEmpty())
        assertNull(
            MainViewModel.consumeVerifiedNotificationAction(
                action = UpdatesNotification.UpdateAction,
                token = openToken,
                isFromHistory = false
            )
        )
    }

    @Test
    fun `intents launched from history are rejected even with a valid token`() {
        val openToken = NotificationActionGate.mark(action = UpdatesNotification.UpdateAction)
        assertNull(
            MainViewModel.consumeVerifiedNotificationAction(
                action = UpdatesNotification.UpdateAction,
                token = openToken,
                isFromHistory = true
            )
        )

        val retryToken = NotificationActionGate.mark(
            action = UpdatesNotification.RETRY_FAILED_ACTION,
            failedPackages = listOf("org.example.failed")
        )
        assertNull(
            MainViewModel.consumeVerifiedNotificationAction(
                action = UpdatesNotification.RETRY_FAILED_ACTION,
                token = retryToken,
                isFromHistory = true
            )
        )
    }

    @Test
    fun `rapid consecutive notification clicks issue independent non-overwriting tokens`() {
        val token1 = NotificationActionGate.mark(
            action = UpdatesNotification.UpdateAction
        )
        val token2 = NotificationActionGate.mark(
            action = UpdatesNotification.RETRY_FAILED_ACTION,
            failedPackages = listOf("org.example.app1")
        )
        val token3 = NotificationActionGate.mark(
            action = UpdatesNotification.RETRY_FAILED_ACTION,
            failedPackages = listOf("org.example.app2")
        )

        val consumed1 = MainViewModel.consumeVerifiedNotificationAction(
            action = UpdatesNotification.UpdateAction,
            token = token1
        )
        val consumed3 = MainViewModel.consumeVerifiedNotificationAction(
            action = UpdatesNotification.RETRY_FAILED_ACTION,
            token = token3
        )
        val consumed2 = MainViewModel.consumeVerifiedNotificationAction(
            action = UpdatesNotification.RETRY_FAILED_ACTION,
            token = token2
        )

        assertNotNull(consumed1)
        assertEquals(listOf("org.example.app2"), consumed3?.failedPackages)
        assertEquals(listOf("org.example.app1"), consumed2?.failedPackages)
    }

    @Test
    fun `trampoline only supports internal notification actions`() {
        assertTrue(NotificationActionTrampolineActivity.isSupportedAction(UpdatesNotification.UpdateAction))
        assertTrue(NotificationActionTrampolineActivity.isSupportedAction(UpdatesNotification.RETRY_FAILED_ACTION))
        assertFalse(NotificationActionTrampolineActivity.isSupportedAction(null))
        assertFalse(NotificationActionTrampolineActivity.isSupportedAction(""))
        assertFalse(NotificationActionTrampolineActivity.isSupportedAction("android.intent.action.VIEW"))
        assertFalse(NotificationActionTrampolineActivity.isSupportedAction("com.apkup.action.INSTALL_ALL_UPDATES"))
    }

    @Test
    fun `selectRetryableFailedUpdates refuses arbitrary non-failed or non-retryable updates`() {
        val failedUpdate = sampleUpdate(id = 1, packageName = "org.example.failed")
        val unfailedUpdate = sampleUpdate(id = 2, packageName = "org.example.trackedapp")
        val securityFailedUpdate = sampleUpdate(id = 3, packageName = "org.example.sigmismatch")
        val saveOnlyFailedUpdate = sampleUpdate(id = 4, packageName = "org.example.saveonly")
        val currentUpdates = listOf(failedUpdate, unfailedUpdate, securityFailedUpdate, saveOnlyFailedUpdate)

        val failedEntries = listOf(
            TrackedUpdateFailure(
                failure = UpdateFailure(
                    updateId = failedUpdate.id,
                    packageName = failedUpdate.packageName,
                    appName = failedUpdate.name,
                    sourceName = GitHubSource.name,
                    reason = InstallFailureReason.INSTALL_TIMEOUT,
                    userMessage = "Timed out",
                    technicalDetail = null,
                    isSaveOnly = false
                ),
                update = failedUpdate
            ),
            TrackedUpdateFailure(
                failure = UpdateFailure(
                    updateId = securityFailedUpdate.id,
                    packageName = securityFailedUpdate.packageName,
                    appName = securityFailedUpdate.name,
                    sourceName = GitHubSource.name,
                    reason = InstallFailureReason.SIGNATURE_MISMATCH,
                    userMessage = "Signature mismatch",
                    technicalDetail = null,
                    isSaveOnly = false
                ),
                update = securityFailedUpdate
            ),
            TrackedUpdateFailure(
                failure = UpdateFailure(
                    updateId = saveOnlyFailedUpdate.id,
                    packageName = saveOnlyFailedUpdate.packageName,
                    appName = saveOnlyFailedUpdate.name,
                    sourceName = GitHubSource.name,
                    reason = InstallFailureReason.SAVE_APK_FAILED,
                    userMessage = "Save failed",
                    technicalDetail = null,
                    isSaveOnly = true
                ),
                update = saveOnlyFailedUpdate
            )
        )

        // Requesting an available update that never failed must yield nothing.
        assertTrue(
            selectRetryableFailedUpdates(
                failedEntries = failedEntries,
                currentUpdates = currentUpdates,
                requestedPackages = setOf("org.example.trackedapp")
            ).isEmpty()
        )

        // Requesting permanent security failure or save-only failure must yield nothing.
        assertTrue(
            selectRetryableFailedUpdates(
                failedEntries = failedEntries,
                currentUpdates = currentUpdates,
                requestedPackages = setOf("org.example.sigmismatch", "org.example.saveonly")
            ).isEmpty()
        )

        // Mixed request returns only the genuinely failed, retryable, non-save-only update.
        val mixedResult = selectRetryableFailedUpdates(
            failedEntries = failedEntries,
            currentUpdates = currentUpdates,
            requestedPackages = setOf("org.example.failed", "org.example.trackedapp", "org.example.sigmismatch")
        )
        assertEquals(listOf(failedUpdate), mixedResult)

        // Empty request returns all retryable non-save-only failures.
        val allRetryable = selectRetryableFailedUpdates(
            failedEntries = failedEntries,
            currentUpdates = currentUpdates,
            requestedPackages = emptySet()
        )
        assertEquals(listOf(failedUpdate), allRetryable)
    }

    private fun sampleUpdate(id: Int, packageName: String): AppUpdate = AppUpdate(
        id = id,
        name = "App $id",
        packageName = packageName,
        version = "2.0.0",
        oldVersion = "1.0.0",
        versionCode = 20L,
        oldVersionCode = 10L,
        source = GitHubSource,
        link = Link.Url("https://github.com/example/$packageName/releases/download/v2.0.0/app.apk")
    )
}
