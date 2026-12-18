package com.apkup.data.deeplink

import com.apkup.appfunctions.AgentAutomationPolicy
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.viewmodel.MainViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApkUpNavigationDeepLinkTest {

    @Test
    fun `parses valid apkup navigation URIs accurately`() {
        assertEquals(
            DeepLinkAction.NavigateScreen(destination = "updates", triggerCheck = false),
            DeepLinkParser.parse("apkup://updates")
        )
        assertEquals(
            DeepLinkAction.NavigateScreen(destination = "updates", triggerCheck = false),
            DeepLinkParser.parse("apkup://UPDATES/")
        )
        assertEquals(
            DeepLinkAction.NavigateScreen(destination = "updates", triggerCheck = true),
            DeepLinkParser.parse("apkup://updates/check")
        )
        assertEquals(
            DeepLinkAction.NavigateScreen(destination = "apps", triggerCheck = false, packageName = null),
            DeepLinkParser.parse("apkup://apps")
        )
        assertEquals(
            DeepLinkAction.NavigateScreen(
                destination = "apps",
                triggerCheck = false,
                packageName = "org.example.app"
            ),
            DeepLinkParser.parse("apkup://apps?package=org.example.app")
        )
        assertEquals(
            DeepLinkAction.NavigateScreen(destination = "watchlist", triggerCheck = false),
            DeepLinkParser.parse("apkup://watchlist")
        )
        assertEquals(
            DeepLinkAction.NavigateScreen(destination = "settings", triggerCheck = false),
            DeepLinkParser.parse("apkup://settings")
        )
    }

    @Test
    fun `rejects invalid or unsafe apkup URIs`() {
        assertEquals(
            DeepLinkAction.Invalid(DeepLinkRejectReason.UNSUPPORTED_SCHEME_OR_HOST),
            DeepLinkParser.parse("apkup://unknown")
        )
        assertEquals(
            DeepLinkAction.Invalid(DeepLinkRejectReason.UNSUPPORTED_SCHEME_OR_HOST),
            DeepLinkParser.parse("apkup://updates/install")
        )
        assertEquals(
            DeepLinkAction.Invalid(DeepLinkRejectReason.UNSUPPORTED_SCHEME_OR_HOST),
            DeepLinkParser.parse("apkup://updates:8080")
        )
        assertEquals(
            DeepLinkAction.Invalid(DeepLinkRejectReason.INVALID_PACKAGE),
            DeepLinkParser.parse("apkup://apps?package=not-a-valid-package!")
        )
        assertEquals(
            DeepLinkAction.Invalid(DeepLinkRejectReason.EMBEDDED_CREDENTIALS),
            DeepLinkParser.parse("apkup://user@updates")
        )
        assertEquals(
            DeepLinkAction.Invalid(DeepLinkRejectReason.PATH_TRAVERSAL),
            DeepLinkParser.parse("apkup://updates/../settings")
        )
        val overlong = "apkup://apps?package=" + "a".repeat(DeepLinkParser.MAX_TARGET_URL_LENGTH + 10)
        assertEquals(
            DeepLinkAction.Invalid(DeepLinkRejectReason.PAYLOAD_TOO_LARGE),
            DeepLinkParser.parse(overlong)
        )
    }

    @Test
    fun `navigation deep links stay fail-closed behind agent automation flags`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val policy = AgentAutomationPolicy(prefs)
        val navOnly = DeepLinkAction.NavigateScreen(destination = "updates", triggerCheck = false)
        val navWithCheck = DeepLinkAction.NavigateScreen(destination = "updates", triggerCheck = true)

        assertFalse(MainViewModel.isNavigationDeepLinkAllowed(navOnly, null))
        assertFalse(MainViewModel.isNavigationDeepLinkAllowed(navOnly, policy))
        assertFalse(MainViewModel.isNavigationDeepLinkAllowed(navWithCheck, policy))

        // Static launcher shortcuts must always work even while AI automation is disabled.
        assertTrue(MainViewModel.isNavigationDeepLinkAllowed(navOnly, null, isLauncherShortcut = true))
        assertTrue(MainViewModel.isNavigationDeepLinkAllowed(navOnly, policy, isLauncherShortcut = true))
        assertTrue(MainViewModel.isNavigationDeepLinkAllowed(navWithCheck, policy, isLauncherShortcut = true))

        prefs.agentAutomationMasterEnabled.put(true)
        assertTrue(MainViewModel.isNavigationDeepLinkAllowed(navOnly, policy))
        assertFalse(MainViewModel.isNavigationDeepLinkAllowed(navWithCheck, policy))

        prefs.agentAutomationReadCheckEnabled.put(true)
        assertTrue(MainViewModel.isNavigationDeepLinkAllowed(navWithCheck, policy))
    }
}
