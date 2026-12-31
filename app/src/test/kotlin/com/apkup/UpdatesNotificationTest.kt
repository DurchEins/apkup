package com.apkup

import com.apkup.util.AutoUpdateAbortReason
import com.apkup.util.AutoUpdateSummaryRoute
import com.apkup.util.computeAutomationFailureNotificationId
import com.apkup.util.formatAutoUpdateSummary
import com.apkup.util.resolveAbortNotificationSpec
import com.apkup.util.resolveAutoUpdateSummaryDecision
import com.apkup.util.resolveAutomationFailureNotificationSpec
import com.apkup.util.resolveCheckProgressDecision
import com.apkup.util.shouldAttachInstallAllAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesNotificationTest {

    @Test
    fun `resolveCheckProgressDecision handles indeterminate, clamped determinate, and activeSource title switching`() {
        val indeterminateNulls = resolveCheckProgressDecision(checkedApps = null, totalApps = null, activeSource = null)
        assertFalse(indeterminateNulls.useSourceTitle)
        assertNull(indeterminateNulls.cleanActiveSource)
        assertFalse(indeterminateNulls.hasDeterminateProgress)
        assertEquals(0, indeterminateNulls.progressMax)
        assertEquals(0, indeterminateNulls.progressCurrent)
        assertTrue(indeterminateNulls.indeterminate)

        val zeroTotal = resolveCheckProgressDecision(checkedApps = 3, totalApps = 0, activeSource = "   ")
        assertFalse(zeroTotal.useSourceTitle)
        assertFalse(zeroTotal.hasDeterminateProgress)
        assertTrue(zeroTotal.indeterminate)

        val negativeChecked = resolveCheckProgressDecision(checkedApps = -5, totalApps = 20, activeSource = "GitHub")
        assertTrue(negativeChecked.useSourceTitle)
        assertEquals("GitHub", negativeChecked.cleanActiveSource)
        assertTrue(negativeChecked.hasDeterminateProgress)
        assertEquals(20, negativeChecked.progressMax)
        assertEquals(0, negativeChecked.progressCurrent)
        assertFalse(negativeChecked.indeterminate)

        val overflowChecked = resolveCheckProgressDecision(checkedApps = 35, totalApps = 20, activeSource = "F-Droid")
        assertEquals(20, overflowChecked.clampedCheckedApps)
        assertEquals(20, overflowChecked.progressMax)
        assertEquals(20, overflowChecked.progressCurrent)
        assertFalse(overflowChecked.indeterminate)
    }

    @Test
    fun `shouldAttachInstallAllAction covers complete truth table`() {
        for (configured in listOf(false, true)) {
            for (ready in listOf(false, true)) {
                for (num in listOf(-1, 0, 1, 5)) {
                    val expected = configured && ready && num > 0
                    assertEquals(
                        "configured=$configured, ready=$ready, num=$num",
                        expected,
                        shouldAttachInstallAllAction(configured, ready, num)
                    )
                }
            }
        }
    }

    @Test
    fun `resolveAbortNotificationSpec maps all five AutoUpdateAbortReason values and attaches storage action only on LOW_STORAGE`() {
        val shizukuStopped = resolveAbortNotificationSpec(AutoUpdateAbortReason.SHIZUKU_NOT_RUNNING)
        assertEquals(R.string.notification_auto_update_aborted_title, shizukuStopped.titleRes)
        assertEquals(R.string.notification_auto_update_abort_shizuku_not_running, shizukuStopped.descRes)
        assertFalse(shizukuStopped.attachStorageSettingsAction)

        val shizukuPerm = resolveAbortNotificationSpec(AutoUpdateAbortReason.SHIZUKU_PERMISSION_MISSING)
        assertEquals(R.string.notification_auto_update_aborted_title, shizukuPerm.titleRes)
        assertEquals(R.string.notification_auto_update_abort_shizuku_permission, shizukuPerm.descRes)
        assertFalse(shizukuPerm.attachStorageSettingsAction)

        val rootUnavailable = resolveAbortNotificationSpec(AutoUpdateAbortReason.ROOT_UNAVAILABLE)
        assertEquals(R.string.notification_auto_update_aborted_title, rootUnavailable.titleRes)
        assertEquals(R.string.notification_auto_update_abort_root_unavailable, rootUnavailable.descRes)
        assertFalse(rootUnavailable.attachStorageSettingsAction)

        val lowBattery = resolveAbortNotificationSpec(AutoUpdateAbortReason.LOW_BATTERY)
        assertEquals(R.string.notification_auto_update_paused_title, lowBattery.titleRes)
        assertEquals(R.string.notification_auto_update_abort_low_battery, lowBattery.descRes)
        assertFalse(lowBattery.attachStorageSettingsAction)

        val lowStorage = resolveAbortNotificationSpec(AutoUpdateAbortReason.LOW_STORAGE)
        assertEquals(R.string.notification_auto_update_paused_title, lowStorage.titleRes)
        assertEquals(R.string.notification_auto_update_abort_low_storage, lowStorage.descRes)
        assertTrue(lowStorage.attachStorageSettingsAction)
    }

    @Test
    fun `resolveAutomationFailureNotificationSpec enforces displayName fallback chain, BROWSER_REQUIRED flag, and bounded ID`() {
        val withAppName = resolveAutomationFailureNotificationSpec(
            packageName = "org.schabi.newpipe",
            appName = "NewPipe",
            status = "BROWSER_REQUIRED",
            message = "",
            fallbackAppName = "ApkUp"
        )
        assertEquals("NewPipe", withAppName.displayName)
        assertTrue(withAppName.isBrowserRequired)
        assertNull(withAppName.customMessage)
        assertTrue(withAppName.notificationId in 6100..(6100 + 0x0FFF))

        val blankAppName = resolveAutomationFailureNotificationSpec(
            packageName = "com.termux",
            appName = "   ",
            status = "FAILED",
            message = "Signature mismatch",
            fallbackAppName = "ApkUp"
        )
        assertEquals("com.termux", blankAppName.displayName)
        assertFalse(blankAppName.isBrowserRequired)
        assertEquals("Signature mismatch", blankAppName.customMessage)
        assertEquals(computeAutomationFailureNotificationId("com.termux"), blankAppName.notificationId)

        val bothBlank = resolveAutomationFailureNotificationSpec(
            packageName = "  ",
            appName = null,
            status = "DENIED",
            message = "   ",
            fallbackAppName = "ApkUp"
        )
        assertEquals("ApkUp", bothBlank.displayName)
        assertFalse(bothBlank.isBrowserRequired)
        assertNull(bothBlank.customMessage)
    }

    @Test
    fun `resolveAutoUpdateSummaryDecision subtracts cloudflare apps from manual before retry gating and routes empty or manual-only sets`() {
        // 1. All empty -> NO_OP
        val emptyDecision = resolveAutoUpdateSummaryDecision(
            updatedAppNames = listOf(" ", ""),
            manualRequiredAppNames = emptyList(),
            manualRequiredPackageNames = emptyList(),
            pairipSkippedAppNames = emptyList(),
            cloudflareBlockedAppNames = emptyList()
        )
        assertEquals(AutoUpdateSummaryRoute.NO_OP, emptyDecision.route)
        assertFalse(emptyDecision.attachRetryAction)

        // 2. Manual-only -> DELEGATE_UPDATE_COUNT
        val manualOnly = resolveAutoUpdateSummaryDecision(
            updatedAppNames = emptyList(),
            manualRequiredAppNames = listOf("App A", " App B ", "App A"),
            manualRequiredPackageNames = listOf("com.a", "com.b"),
            pairipSkippedAppNames = emptyList(),
            cloudflareBlockedAppNames = emptyList()
        )
        assertEquals(AutoUpdateSummaryRoute.DELEGATE_UPDATE_COUNT, manualOnly.route)
        assertEquals(listOf("App A", "App B"), manualOnly.manual)
        assertFalse(manualOnly.attachRetryAction)

        // 3. Regression fix (#53): Cloudflare-blocked app also listed in manualRequiredAppNames
        // must be subtracted from manual so NO useless Retry action is attached when no real manual failure remains!
        val cloudflareOverlapOnly = resolveAutoUpdateSummaryDecision(
            updatedAppNames = listOf("Signal"),
            manualRequiredAppNames = listOf("YouTube"),
            manualRequiredPackageNames = listOf("com.google.android.youtube"),
            pairipSkippedAppNames = emptyList(),
            cloudflareBlockedAppNames = listOf("YouTube")
        )
        assertEquals(AutoUpdateSummaryRoute.SHOW_SUMMARY, cloudflareOverlapOnly.route)
        assertTrue("Cloudflare app must be subtracted from manual list", cloudflareOverlapOnly.manual.isEmpty())
        assertEquals(listOf("YouTube"), cloudflareOverlapOnly.cloudflare)
        assertFalse("Retry action must NOT be attached when only Cloudflare apps failed", cloudflareOverlapOnly.attachRetryAction)
        assertTrue(cloudflareOverlapOnly.retryFailedPackages.isEmpty())

        // 4. Cloudflare-only with zero updated apps must NOT delegate to manual count notification
        val pureCloudflareNoUpdates = resolveAutoUpdateSummaryDecision(
            updatedAppNames = emptyList(),
            manualRequiredAppNames = listOf("Maps"),
            manualRequiredPackageNames = listOf("com.google.android.apps.maps"),
            pairipSkippedAppNames = emptyList(),
            cloudflareBlockedAppNames = listOf("Maps")
        )
        assertEquals(AutoUpdateSummaryRoute.SHOW_SUMMARY, pureCloudflareNoUpdates.route)
        assertFalse(pureCloudflareNoUpdates.attachRetryAction)

        // 5. Mixed genuine manual failure + Cloudflare app -> attaches Retry action cleanly
        val mixedManualAndCloudflare = resolveAutoUpdateSummaryDecision(
            updatedAppNames = listOf("Signal"),
            manualRequiredAppNames = listOf("YouTube", "NewPipe"),
            manualRequiredPackageNames = listOf(" org.schabi.newpipe ", "org.schabi.newpipe"),
            pairipSkippedAppNames = listOf("BankingApp"),
            cloudflareBlockedAppNames = listOf("YouTube")
        )
        assertEquals(AutoUpdateSummaryRoute.SHOW_SUMMARY, mixedManualAndCloudflare.route)
        assertEquals(listOf("NewPipe"), mixedManualAndCloudflare.manual)
        assertEquals(listOf("YouTube"), mixedManualAndCloudflare.cloudflare)
        assertTrue(mixedManualAndCloudflare.attachRetryAction)
        assertEquals(listOf("org.schabi.newpipe"), mixedManualAndCloudflare.retryFailedPackages)

        val formatted = formatAutoUpdateSummary(
            updatedAppNames = mixedManualAndCloudflare.updated,
            manualRequiredAppNames = mixedManualAndCloudflare.manual,
            completeTitle = "Complete",
            partialTitle = "Partial",
            completeDescProvider = { "$it updated" },
            partialDescProvider = { u, m -> "$u updated, $m pending" },
            updatedListProvider = { "Updated: $it" },
            manualReadyListProvider = { "Manual: $it" },
            pairipSkippedAppNames = mixedManualAndCloudflare.pairip,
            cloudflareBlockedAppNames = mixedManualAndCloudflare.cloudflare
        )!!
        assertEquals("Partial", formatted.title)
        assertEquals("1 updated, 2 pending", formatted.contentText)
        assertTrue(formatted.bigText.contains("Manual: NewPipe"))
        assertFalse(formatted.bigText.contains("Manual: YouTube"))
    }
}
