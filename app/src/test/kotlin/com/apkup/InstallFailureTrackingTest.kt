package com.apkup

import com.apkup.data.ui.AppInstallStatus
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.ApkMirrorSource
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.InstallRecoveryAction
import com.apkup.data.ui.JumpToErrorAction
import com.apkup.data.ui.UpdateFailure
import com.apkup.data.ui.applyInstallStatusToFailures
import com.apkup.data.ui.buildGitHubIssueUrlForInstallFailure
import com.apkup.data.ui.isUpdateFailed
import com.apkup.data.ui.resolveDirectRecoveryActions
import com.apkup.data.ui.resolveJumpToErrorAction
import com.apkup.data.ui.resolveWikiUrlForInstallFailure
import com.apkup.data.ui.shouldShowReportIssueButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InstallFailureTrackingTest {

    private fun sampleUpdate(
        pkg: String,
        name: String,
        id: Int,
        altIds: List<Int> = emptyList()
    ): AppUpdate = AppUpdate(
        name = name,
        packageName = pkg,
        version = "2.0.0",
        oldVersion = "1.0.0",
        versionCode = 20L,
        oldVersionCode = 10L,
        source = ApkMirrorSource,
        id = id,
        alternativeUpdates = altIds.mapIndexed { idx, altId ->
            AppUpdate(
                name = name,
                packageName = pkg,
                version = "2.0.0",
                oldVersion = "1.0.0",
                versionCode = 20L,
                oldVersionCode = 10L,
                source = GitHubSource,
                id = altId + idx * 0
            )
        }
    )

    @Test
    fun `failure tracking keys stably by packageName and matches alternative update ids`() {
        val playStore = sampleUpdate("com.android.vending", "Google Play Store", id = 101, altIds = listOf(102))
        val updates = listOf(playStore)

        val status = AppInstallStatus(
            success = false,
            id = 102, // failed via alternative source id
            failureReason = InstallFailureReason.INTEGRITY_INVALID_ARCHIVE,
            packageName = "com.android.vending",
            appName = "Google Play Store",
            sourceName = "APKMirror",
            userMessage = "Package verification failed",
            technicalDetail = "INVALID_ARCHIVE: split_config.ar.apk"
        )
        val afterFail = applyInstallStatusToFailures(emptyMap(), status, updates)
        assertEquals(1, afterFail.size)
        assertTrue(afterFail.containsKey("com.android.vending"))
        assertTrue(isUpdateFailed(playStore, afterFail))
        assertTrue(afterFail["com.android.vending"]!!.isPermanentSecurityError)

        // Succeeding install for same package clears failure even if id differs
        val afterSuccess = applyInstallStatusToFailures(
            afterFail,
            AppInstallStatus(success = true, id = 999, packageName = "com.android.vending"),
            updates
        )
        assertTrue(afterSuccess.isEmpty())
        assertFalse(isUpdateFailed(playStore, afterSuccess))
    }

    @Test
    fun `resolveJumpToErrorAction handles visible single, filtered single, and multiple failures without no-op`() {
        val u1 = sampleUpdate("com.android.vending", "Play Store", id = 1)
        val u2 = sampleUpdate("com.google.android.gms", "Play Services", id = 2)

        val f1 = UpdateFailure(
            updateId = 1,
            packageName = u1.packageName,
            appName = u1.name,
            sourceName = "APKMirror",
            reason = InstallFailureReason.INTEGRITY_INVALID_ARCHIVE,
            userMessage = "Archive invalid",
            technicalDetail = "split_config.ar.apk",
            timestampMs = 100L
        )
        val f2 = UpdateFailure(
            updateId = 2,
            packageName = u2.packageName,
            appName = u2.name,
            sourceName = "APKMirror",
            reason = InstallFailureReason.SIGNATURE_MISMATCH,
            userMessage = "Signature mismatch",
            technicalDetail = "cert mismatch",
            timestampMs = 200L
        )

        // 1. Single visible failure -> ScrollAndOpenSingle at index 1
        val singleVisible = resolveJumpToErrorAction(
            failures = mapOf(f1.stableKey to f1),
            displayedUpdates = listOf(u2, u1)
        )
        assertTrue(singleVisible is JumpToErrorAction.ScrollAndOpenSingle)
        assertEquals(1, (singleVisible as JumpToErrorAction.ScrollAndOpenSingle).index)

        // 2. Single failure hidden by active filter -> OpenFailureSheet (never a silent no-op!)
        val singleFiltered = resolveJumpToErrorAction(
            failures = mapOf(f1.stableKey to f1),
            displayedUpdates = listOf(u2)
        )
        assertTrue(singleFiltered is JumpToErrorAction.OpenFailureSheet)
        assertEquals(1, (singleFiltered as JumpToErrorAction.OpenFailureSheet).failures.size)

        // 3. Multiple failures -> OpenFailureSheet sorted newest-first
        val multi = resolveJumpToErrorAction(
            failures = mapOf(f1.stableKey to f1, f2.stableKey to f2),
            displayedUpdates = listOf(u1, u2)
        )
        assertTrue(multi is JumpToErrorAction.OpenFailureSheet)
        val ordered = (multi as JumpToErrorAction.OpenFailureSheet).failures
        assertEquals(listOf("com.google.android.gms", "com.android.vending"), ordered.map { it.packageName })
    }

    @Test
    fun `save-only failures are retained in failure tracker`() {
        val u1 = sampleUpdate("org.example.app", "Example", id = 55)
        val saveFail = AppInstallStatus(
            success = false,
            id = 55,
            snack = false,
            failureReason = InstallFailureReason.SAVE_APK_FAILED,
            packageName = u1.packageName,
            appName = u1.name,
            sourceName = "GitHub",
            userMessage = "Export failed",
            technicalDetail = "SAF tree permission missing",
            isSaveOnly = true
        )
        val tracked = applyInstallStatusToFailures(emptyMap(), saveFail, listOf(u1))
        assertEquals(1, tracked.size)
        val item = tracked.getValue("org.example.app")
        assertTrue(item.isSaveOnly)
        assertFalse(item.isPermanentSecurityError)
    }

    @Test
    fun `retryCount increments across failed retries and triggers GitHub issue button at threshold 2`() {
        val u1 = sampleUpdate("com.google.android.gms", "Play Services", id = 77)
        val updates = listOf(u1)
        val failStatus = AppInstallStatus(
            success = false,
            id = 77,
            failureReason = InstallFailureReason.INTEGRITY_INVALID_ARCHIVE,
            packageName = u1.packageName,
            appName = u1.name,
            sourceName = "APKMirror",
            userMessage = "Archive invalid",
            technicalDetail = "split_AdsDynamite.apk"
        )

        val initial = applyInstallStatusToFailures(emptyMap(), failStatus, updates)
        assertEquals(0, initial.getValue(u1.packageName).retryCount)
        assertFalse(shouldShowReportIssueButton(initial.getValue(u1.packageName)))

        val afterRetry1 = applyInstallStatusToFailures(
            initial,
            failStatus,
            updates,
            retryingKeys = setOf(u1.packageName)
        )
        assertEquals(1, afterRetry1.getValue(u1.packageName).retryCount)
        assertFalse(shouldShowReportIssueButton(afterRetry1.getValue(u1.packageName)))

        val afterRetry2 = applyInstallStatusToFailures(
            afterRetry1,
            failStatus,
            updates,
            retryingKeys = setOf(u1.packageName)
        )
        val failedTwice = afterRetry2.getValue(u1.packageName)
        assertEquals(2, failedTwice.retryCount)
        assertTrue(shouldShowReportIssueButton(failedTwice))

        val issueUrl = buildGitHubIssueUrlForInstallFailure(
            failure = failedTwice,
            appVersion = "1.50.3",
            androidRelease = "16",
            sdkInt = 36
        )
        assertTrue(issueUrl.startsWith("https://github.com/DurchEins/apkup/issues/new?"))
        assertTrue(issueUrl.contains("template=bug_report.yml"))
        assertTrue(issueUrl.contains("labels=bug"))
        assertTrue(issueUrl.contains("com.google.android.gms"))
        assertTrue(issueUrl.contains("INTEGRITY_INVALID_ARCHIVE"))
    }

    @Test
    fun `wiki URL and report issue visibility respect failure categories`() {
        fun failure(
            reason: InstallFailureReason,
            source: String = "GitHub",
            detail: String? = null,
            retryCount: Int = 3
        ) = UpdateFailure(
            updateId = 1,
            packageName = "org.example.app",
            appName = "Example",
            sourceName = source,
            reason = reason,
            userMessage = null,
            technicalDetail = detail,
            retryCount = retryCount
        )

        assertNull(resolveWikiUrlForInstallFailure(failure(InstallFailureReason.ABORTED)))
        assertNull(resolveWikiUrlForInstallFailure(failure(InstallFailureReason.STORAGE_FULL)))
        assertFalse(shouldShowReportIssueButton(failure(InstallFailureReason.ABORTED)))
        assertFalse(shouldShowReportIssueButton(failure(InstallFailureReason.STORAGE_FULL)))
        assertFalse(shouldShowReportIssueButton(failure(InstallFailureReason.SIGNATURE_MISMATCH)))

        assertTrue(
            resolveWikiUrlForInstallFailure(failure(InstallFailureReason.SIGNATURE_MISMATCH))!!
                .contains("#signature-conflicts")
        )
        assertTrue(
            resolveWikiUrlForInstallFailure(failure(InstallFailureReason.INTEGRITY_INVALID_ARCHIVE, source = "APKMirror"))!!
                .contains("#23-direct-apkmirror-resolution")
        )
        assertTrue(
            resolveWikiUrlForInstallFailure(failure(InstallFailureReason.GENERIC, detail = "Shizuku binder not running"))!!
                .contains("Shizuku-&-Background-Installation")
        )
        assertTrue(
            resolveWikiUrlForInstallFailure(failure(InstallFailureReason.GENERIC, detail = "INSTALL_FAILED_VERIFICATION_FAILURE Play Protect"))!!
                .contains("Google-24h-Lock")
        )

        val permissionFailure = failure(InstallFailureReason.INSTALL_PERMISSION_REQUIRED, retryCount = 4)
        assertEquals(
            "https://github.com/DurchEins/apkup/wiki/Installing-Unknown-Apps",
            resolveWikiUrlForInstallFailure(permissionFailure)
        )
        assertFalse(shouldShowReportIssueButton(permissionFailure))
        assertFalse(permissionFailure.isPermanentSecurityError)
    }

    @Test
    fun `INSTALL_PERMISSION_REQUIRED status is tracked and cleared on subsequent success`() {
        val update = sampleUpdate("org.example.perm", "Perm App", id = 88)
        val updates = listOf(update)
        val status = AppInstallStatus(
            success = false,
            id = 88,
            snack = true,
            failureReason = InstallFailureReason.INSTALL_PERMISSION_REQUIRED,
            packageName = update.packageName,
            userMessage = "Permission Required",
            technicalDetail = "REQUEST_INSTALL_PACKAGES denied"
        )
        val tracked = applyInstallStatusToFailures(emptyMap(), status, updates)
        assertEquals(1, tracked.size)
        val item = tracked.getValue(update.packageName)
        assertEquals(InstallFailureReason.INSTALL_PERMISSION_REQUIRED, item.reason)
        assertFalse(item.isPermanentSecurityError)
        assertEquals(
            "https://github.com/DurchEins/apkup/wiki/Installing-Unknown-Apps",
            resolveWikiUrlForInstallFailure(item)
        )
        assertFalse(shouldShowReportIssueButton(item.copy(retryCount = 3)))

        val cleared = applyInstallStatusToFailures(
            tracked,
            AppInstallStatus(success = true, id = 88, packageName = update.packageName),
            updates
        )
        assertTrue(cleared.isEmpty())
    }

    @Test
    fun `isRetryableInBatch classifies permanent and aborted errors as false and transient errors as true`() {
        fun failure(reason: InstallFailureReason) = UpdateFailure(
            updateId = 1,
            packageName = "org.example.app",
            appName = "Example",
            sourceName = "APKMirror",
            reason = reason,
            userMessage = null,
            technicalDetail = null
        )

        // Permanent security errors -> never retryable in batch
        assertFalse(failure(InstallFailureReason.SIGNATURE_MISMATCH).isRetryableInBatch)
        assertFalse(failure(InstallFailureReason.INTEGRITY_INVALID_ARCHIVE).isRetryableInBatch)
        assertFalse(failure(InstallFailureReason.INTEGRITY_HASH_MISMATCH).isRetryableInBatch)
        assertFalse(failure(InstallFailureReason.INTEGRITY_PACKAGE_MISMATCH).isRetryableInBatch)
        assertFalse(failure(InstallFailureReason.INTEGRITY_DOWNGRADE).isRetryableInBatch)

        // Permanent compatibility / downgrade / low-SDK / aborted -> never retryable in batch
        assertFalse(failure(InstallFailureReason.COMPATIBILITY_ERROR).isRetryableInBatch)
        assertFalse(failure(InstallFailureReason.ABORTED).isRetryableInBatch)
        assertFalse(failure(InstallFailureReason.VERSION_DOWNGRADE).isRetryableInBatch)
        assertFalse(failure(InstallFailureReason.LOW_TARGET_SDK_BLOCKED).isRetryableInBatch)

        // Transient storage / export / generic network errors -> retryable in batch
        assertTrue(failure(InstallFailureReason.STORAGE_FULL).isRetryableInBatch)
        assertTrue(failure(InstallFailureReason.SAVE_APK_FAILED).isRetryableInBatch)
        assertTrue(failure(InstallFailureReason.GENERIC).isRetryableInBatch)
    }

    @Test
    fun `applyInstallStatusToFailures ignores self-update status events`() {
        val regularUpdate = sampleUpdate("com.example.app", "Example App", id = 42)
        val existingFailure = UpdateFailure(
            updateId = 42,
            packageName = regularUpdate.packageName,
            appName = regularUpdate.name,
            sourceName = "APKMirror",
            reason = InstallFailureReason.STORAGE_FULL,
            userMessage = "Storage full",
            technicalDetail = "STATUS_FAILURE_STORAGE"
        )
        val initialFailures = mapOf(existingFailure.stableKey to existingFailure)

        val selfUpdateFailure = AppInstallStatus(
            success = false,
            id = "com.apkup.selfupdate".hashCode(),
            failureReason = InstallFailureReason.SIGNATURE_MISMATCH,
            packageName = "com.apkup",
            technicalDetail = "INSTALL_FAILED_UPDATE_INCOMPATIBLE",
            isSelfUpdate = true
        )
        val selfUpdateSuccess = AppInstallStatus(
            success = true,
            id = 42,
            packageName = regularUpdate.packageName,
            isSelfUpdate = true
        )

        assertTrue(applyInstallStatusToFailures(emptyMap(), selfUpdateFailure, listOf(regularUpdate)).isEmpty())
        assertEquals(initialFailures, applyInstallStatusToFailures(initialFailures, selfUpdateFailure, listOf(regularUpdate)))
        assertEquals(initialFailures, applyInstallStatusToFailures(initialFailures, selfUpdateSuccess, listOf(regularUpdate)))
    }

    @Test
    fun `resolveDirectRecoveryActions prioritizes OPEN_NOTIFICATION_SETTINGS before OPEN_APP_INFO for CONFIRMATION_FAILED`() {
        assertEquals(
            listOf(
                InstallRecoveryAction.OPEN_NOTIFICATION_SETTINGS,
                InstallRecoveryAction.OPEN_APP_INFO
            ),
            resolveDirectRecoveryActions(InstallFailureReason.CONFIRMATION_FAILED)
        )
        assertEquals(
            listOf(InstallRecoveryAction.OPEN_APP_INFO),
            resolveDirectRecoveryActions(InstallFailureReason.INSTALL_BLOCKED)
        )
    }
}
