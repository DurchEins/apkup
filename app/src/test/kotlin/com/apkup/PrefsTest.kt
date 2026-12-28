package com.apkup

import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrefsTest {

    @Test
    fun bothUpdateSourcesAndDailyChecksDefaultToEnabled() {
        val prefs = Prefs(InMemoryPrefsBackend())

        assertTrue(prefs.useApkMirror.get())
        assertTrue(prefs.usePlay.get())
        assertTrue(prefs.useIzzyOnDroid.get())
        assertTrue(prefs.enableBackgroundChecks.get())
    }

    @Test
    fun savedSourceAndBackgroundChoicesOverrideFreshInstallDefaults() {
        val storage = InMemoryPrefsBackend()
        val firstRunPrefs = Prefs(storage)
        firstRunPrefs.useApkMirror.put(false)
        firstRunPrefs.usePlay.put(false)
        firstRunPrefs.useIzzyOnDroid.put(false)
        firstRunPrefs.enableBackgroundChecks.put(false)

        val reopenedPrefs = Prefs(storage)

        assertFalse(reopenedPrefs.useApkMirror.get())
        assertFalse(reopenedPrefs.usePlay.get())
        assertFalse(reopenedPrefs.useIzzyOnDroid.get())
        assertFalse(reopenedPrefs.enableBackgroundChecks.get())
    }

    @Test
    fun shizukuDefaultsAndSavedValuesRemainAvailable() {
        val storage = InMemoryPrefsBackend()
        val freshPrefs = Prefs(storage)

        assertFalse(freshPrefs.useShizukuInstaller.get())

        freshPrefs.useShizukuInstaller.put(true)
        val reopenedPrefs = Prefs(storage)

        assertTrue(reopenedPrefs.useShizukuInstaller.get())
    }

    @Test
    fun systemAppsAreHiddenByDefaultAndPreferencePersistsWithoutResettingOthers() {
        val storage = InMemoryPrefsBackend()
        val freshPrefs = Prefs(storage)

        assertFalse(freshPrefs.showSystemApps.get())
        freshPrefs.showSystemApps.put(true)
        freshPrefs.usePlay.put(false)

        val reopenedPrefs = Prefs(storage)

        assertTrue(reopenedPrefs.showSystemApps.get())
        assertFalse(reopenedPrefs.usePlay.get())
    }

    @Test
    fun showSystemAppsFlowEmitsUpdatesImmediatelyWhenChanged() {
        val storage = InMemoryPrefsBackend()
        val prefs = Prefs(storage)

        assertFalse(prefs.showSystemAppsFlow.value)
        prefs.setShowSystemApps(true)
        assertTrue(prefs.showSystemAppsFlow.value)
        assertTrue(prefs.showSystemApps.get())

        prefs.setShowSystemApps(false)
        assertFalse(prefs.showSystemAppsFlow.value)
        assertFalse(prefs.showSystemApps.get())
    }

    @Test
    fun installPermissionPromptDefaultIsFalseAndPersists() {
        val storage = InMemoryPrefsBackend()
        val prefs = Prefs(storage)

        assertFalse(prefs.hasSeenInstallPermissionPrompt.get())
        prefs.hasSeenInstallPermissionPrompt.put(true)
        assertTrue(prefs.hasSeenInstallPermissionPrompt.get())
    }

    @Test
    fun notificationPermissionRequestedFlagDefaultsToFalseAndPersists() {
        val storage = InMemoryPrefsBackend()
        val firstRunPrefs = Prefs(storage)

        assertFalse(firstRunPrefs.hasRequestedNotificationPermission.get())
        firstRunPrefs.hasRequestedNotificationPermission.put(true)

        val reopenedPrefs = Prefs(storage)
        assertTrue(reopenedPrefs.hasRequestedNotificationPermission.get())
    }

    @Test
    fun clearIncompatibleVersionAndClearAllIncompatibleVersionsUpdateStorageAndCache() {
        val storage = InMemoryPrefsBackend()
        val prefs = Prefs(storage)

        assertFalse(prefs.isVersionMarkedIncompatible("com.example.a", 10L))
        // Clearing an unmarked version is a safe no-op
        prefs.clearIncompatibleVersion("com.example.a", 10L)
        assertTrue(prefs.incompatibleVersionKeys.get().isEmpty())

        prefs.markVersionIncompatible("com.example.a", 10L)
        prefs.markVersionIncompatible("com.example.b", 20L)
        assertTrue(prefs.isVersionMarkedIncompatible("com.example.a", 10L))
        assertTrue(prefs.isVersionMarkedIncompatible("com.example.b", 20L))

        // Clearing a single version removes only that entry and invalidates the cache
        prefs.clearIncompatibleVersion("com.example.a", 10L)
        assertFalse(prefs.isVersionMarkedIncompatible("com.example.a", 10L))
        assertTrue(prefs.isVersionMarkedIncompatible("com.example.b", 20L))

        // Reopening against the same backend confirms persistence
        val reopened = Prefs(storage)
        assertFalse(reopened.isVersionMarkedIncompatible("com.example.a", 10L))
        assertTrue(reopened.isVersionMarkedIncompatible("com.example.b", 20L))

        // Clearing all removes remaining entries
        reopened.clearAllIncompatibleVersions()
        assertFalse(reopened.isVersionMarkedIncompatible("com.example.b", 20L))
        assertTrue(reopened.incompatibleVersionKeys.get().isEmpty())
    }
}
