package com.apkup

import com.apkup.data.ui.IgnoredVersionEntry
import com.apkup.data.ui.SnoozedUpdateEntry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateManagementModelsFilterTest {

    @Test
    fun `SnoozedUpdateEntry isActiveFor enforces expiry, case-insensitive package matching, versionCode, version fallback, and wildcard`() {
        val fixedNow = 1_750_000_000_000L

        // 1. Expired or exact-boundary snoozeUntilMillis -> inactive
        val atBoundary = SnoozedUpdateEntry(
            packageName = "org.schabi.newpipe",
            version = "0.27.4",
            versionCode = 998L,
            snoozeUntilMillis = fixedNow
        )
        assertFalse(atBoundary.isActiveFor("org.schabi.newpipe", 998L, "0.27.4", nowMillis = fixedNow))
        assertFalse(atBoundary.copy(snoozeUntilMillis = fixedNow - 1L).isActiveFor("org.schabi.newpipe", 998L, "0.27.4", nowMillis = fixedNow))

        // 2. Active with versionCode match (case-insensitive package name) vs versionCode mismatch
        val activeWithCode = atBoundary.copy(snoozeUntilMillis = fixedNow + 60_000L)
        assertTrue(activeWithCode.isActiveFor("ORG.SCHABI.NEWPIPE", 998L, "0.27.4", nowMillis = fixedNow))
        assertFalse("Newer versionCode must break snooze even if version string were identical", activeWithCode.isActiveFor("org.schabi.newpipe", 999L, "0.27.4", nowMillis = fixedNow))
        assertFalse(activeWithCode.isActiveFor("org.other.app", 998L, "0.27.4", nowMillis = fixedNow))
        assertFalse(activeWithCode.copy(packageName = "  ").isActiveFor("  ", 998L, "0.27.4", nowMillis = fixedNow))

        // 3. Version-string fallback when either versionCode <= 0L
        val versionOnlySnooze = SnoozedUpdateEntry(
            packageName = "com.example.gitapp",
            version = "2.5.0",
            versionCode = 0L,
            snoozeUntilMillis = fixedNow + 60_000L
        )
        assertTrue(versionOnlySnooze.isActiveFor("com.example.gitapp", 0L, "2.5.0", nowMillis = fixedNow))
        assertTrue(versionOnlySnooze.isActiveFor("com.example.gitapp", 250L, "2.5.0", nowMillis = fixedNow))
        assertFalse(versionOnlySnooze.isActiveFor("com.example.gitapp", 260L, "2.6.0", nowMillis = fixedNow))

        // 4. Wildcard snooze when both versionCode == 0L and version is blank
        val wildcardSnooze = SnoozedUpdateEntry(
            packageName = "com.example.wildcard",
            version = "",
            versionCode = 0L,
            snoozeUntilMillis = fixedNow + 60_000L
        )
        assertTrue(wildcardSnooze.isActiveFor("com.example.wildcard", 42L, "1.2.3", nowMillis = fixedNow))
    }

    @Test
    fun `IgnoredVersionEntry matchesUpdate covers non-zero id shortcut, package checks, versionCode match, and version fallback`() {
        val entry = IgnoredVersionEntry(
            id = 777,
            packageName = "org.fdroid.fdroid",
            version = "1.21.0",
            versionCode = 1021050L
        )

        // 1. Exact non-zero id shortcut matches immediately, while id == 0 never shortcuts
        assertTrue(entry.matchesUpdate(targetPackageName = "any.pkg", targetVersionCode = 1L, targetVersion = "0.1", targetId = 777))
        assertFalse(entry.copy(id = 0).matchesUpdate(targetPackageName = "other.pkg", targetVersionCode = 1021050L, targetVersion = "1.21.0", targetId = 0))

        // 2. Blank or mismatched packageName returns false when id does not match
        assertFalse(entry.matchesUpdate("org.other.app", 1021050L, "1.21.0", targetId = 123))
        assertFalse(entry.copy(id = 0, packageName = "").matchesUpdate("", 1021050L, "1.21.0"))

        // 3. versionCode match when both > 0L
        assertTrue(entry.matchesUpdate("org.fdroid.fdroid", 1021050L, "different-tag", targetId = 0))

        // 4. version fallback when versionCode is 0L or synthetic
        val tagOnlyEntry = IgnoredVersionEntry(
            id = 0,
            packageName = "org.fdroid.fdroid",
            version = "1.21.0",
            versionCode = 0L
        )
        assertTrue(tagOnlyEntry.matchesUpdate("org.fdroid.fdroid", 999L, "1.21.0"))
        assertFalse(tagOnlyEntry.matchesUpdate("org.fdroid.fdroid", 999L, "1.22.0"))
        assertFalse(entry.matchesUpdate("org.fdroid.fdroid", 1022000L, "1.22.0", targetId = 0))
    }
}
