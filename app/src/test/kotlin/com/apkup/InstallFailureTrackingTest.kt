package com.apkup

import com.apkup.data.ui.AppInstallStatus
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.ApkMirrorSource
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.JumpToErrorAction
import com.apkup.data.ui.UpdateFailure
import com.apkup.data.ui.applyInstallStatusToFailures
import com.apkup.data.ui.isUpdateFailed
import com.apkup.data.ui.resolveJumpToErrorAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
