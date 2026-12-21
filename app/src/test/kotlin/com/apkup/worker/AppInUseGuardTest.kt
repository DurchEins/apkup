package com.apkup.worker

import com.apkup.data.ui.AutoUpdateDeferMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppInUseGuardTest {

    @Test
    fun `parseForegroundPackages extracts active apps across Android 14-17 dumpsys formats`() {
        val dump = """
            ACTIVITY MANAGER ACTIVITIES (dumpsys activity activities)
            Display #0 (activities from top to bottom):
              * Task{a1b2c3 #42 type=standard A=10234:org.mozilla.firefox}
                topResumedActivity=ActivityRecord{12345 u0 org.mozilla.firefox/.App t42}
                mResumedActivity: ActivityRecord{67890 u0 com.whatsapp/.HomeActivity t43}
                ResumedActivity: ActivityRecord{99999 u10 de.danoeh.antennapod/.activity.MainActivity t44}
                mFocusedApp=ActivityRecord{77777 u0 com.spotify.music/.MainActivity t45}
                topResumedActivity=ActivityRecord{bad u0 ../invalid/.Evil t46}
        """.trimIndent()

        val parsed = AppInUseGuard.parseForegroundPackages(dump)
        assertEquals(
            setOf(
                "org.mozilla.firefox",
                "com.whatsapp",
                "de.danoeh.antennapod",
                "com.spotify.music"
            ),
            parsed
        )
    }

    @Test
    fun `parseRecentPackages extracts packages only inside Recent #N blocks`() {
        val dump = """
            ACTIVITY MANAGER RECENT TASKS (dumpsys activity recents)
            mRecentsUid=10123
            Recent tasks:
            * Recent #0: Task{1111 #100 type=standard A=10200:org.signal.android U=0 visible=false}
                affinity=10200:org.signal.android
                intent={act=android.intent.action.MAIN cmp=org.signal.android/.MainActivity}
                realActivity=org.signal.android/.MainActivity
            * Recent #1: Task{2222 #101 type=standard A=u0:com.discord U=0 visible=false}
                origActivity=com.discord/.MainActivity
            OtherTopLevelSection:
                realActivity=com.should.not.be.included/.IgnoredActivity
        """.trimIndent()

        val parsed = AppInUseGuard.parseRecentPackages(dump)
        assertEquals(
            setOf("org.signal.android", "com.discord"),
            parsed
        )
        assertFalse("com.should.not.be.included" in parsed)
    }

    @Test
    fun `isPackageInUse respects OFF, FOREGROUND_ONLY, FOREGROUND_AND_RECENTS, and fails open on null dump`() {
        val queried = mutableListOf<String>()
        val activitiesDump = "topResumedActivity=ActivityRecord{1 u0 org.mozilla.firefox/.App t1}"
        val recentsDump = """
            * Recent #0: Task{2 #2 type=standard A=10200:org.signal.android}
                realActivity=org.signal.android/.MainActivity
        """.trimIndent()

        val provider: (String) -> String? = { sub ->
            queried += sub
            when (sub) {
                AppInUseGuard.SUBCOMMAND_ACTIVITIES -> activitiesDump
                AppInUseGuard.SUBCOMMAND_RECENTS -> recentsDump
                else -> null
            }
        }

        // OFF never queries dumpsys
        assertFalse(AppInUseGuard.isPackageInUse("org.mozilla.firefox", AutoUpdateDeferMode.OFF, provider))
        assertTrue(queried.isEmpty())

        // FOREGROUND_ONLY catches foreground app and never queries recents
        assertTrue(AppInUseGuard.isPackageInUse("org.mozilla.firefox", AutoUpdateDeferMode.FOREGROUND_ONLY, provider))
        assertFalse(AppInUseGuard.isPackageInUse("org.signal.android", AutoUpdateDeferMode.FOREGROUND_ONLY, provider))
        assertTrue(queried.all { it == AppInUseGuard.SUBCOMMAND_ACTIVITIES })

        // FOREGROUND_AND_RECENTS catches both foreground and recent apps
        queried.clear()
        assertTrue(AppInUseGuard.isPackageInUse("org.signal.android", AutoUpdateDeferMode.FOREGROUND_AND_RECENTS, provider))
        assertEquals(
            listOf(AppInUseGuard.SUBCOMMAND_ACTIVITIES, AppInUseGuard.SUBCOMMAND_RECENTS),
            queried
        )

        // Closed app is not in use
        assertFalse(AppInUseGuard.isPackageInUse("com.example.closed", AutoUpdateDeferMode.FOREGROUND_AND_RECENTS, provider))

        // Invalid package name is rejected without querying
        queried.clear()
        assertFalse(AppInUseGuard.isPackageInUse("../evil", AutoUpdateDeferMode.FOREGROUND_AND_RECENTS, provider))
        assertTrue(queried.isEmpty())

        // Null/failing probe fails open so updates are not starved
        assertFalse(AppInUseGuard.isPackageInUse("org.mozilla.firefox", AutoUpdateDeferMode.FOREGROUND_AND_RECENTS) { null })
        assertFalse(AppInUseGuard.isPackageInUse("org.mozilla.firefox", AutoUpdateDeferMode.FOREGROUND_AND_RECENTS) {
            error("shell unavailable")
        })
    }

    @Test
    fun `AutoUpdateDeferMode normalize handles case, whitespace, and invalid values`() {
        assertEquals(AutoUpdateDeferMode.OFF, AutoUpdateDeferMode.normalize(null))
        assertEquals(AutoUpdateDeferMode.OFF, AutoUpdateDeferMode.normalize(""))
        assertEquals(AutoUpdateDeferMode.OFF, AutoUpdateDeferMode.normalize("unknown_mode"))
        assertEquals(AutoUpdateDeferMode.FOREGROUND_ONLY, AutoUpdateDeferMode.normalize("  FOREGROUND "))
        assertEquals(AutoUpdateDeferMode.FOREGROUND_AND_RECENTS, AutoUpdateDeferMode.normalize("foreground_and_recents"))
    }

    @Test
    fun `SnapshotSession reuses parsed snapshots within TTL and refreshes independently after expiry`() {
        var nowMs = 1_000L
        val queried = mutableListOf<String>()
        var activitiesDump = "topResumedActivity=ActivityRecord{1 u0 org.mozilla.firefox/.App t1}"
        var recentsDump = """
            * Recent #0: Task{2 #2 type=standard A=10200:org.signal.android}
                realActivity=org.signal.android/.MainActivity
        """.trimIndent()

        val session = AppInUseGuard.SnapshotSession(
            queryDump = { sub ->
                queried += sub
                when (sub) {
                    AppInUseGuard.SUBCOMMAND_ACTIVITIES -> activitiesDump
                    AppInUseGuard.SUBCOMMAND_RECENTS -> recentsDump
                    else -> null
                }
            },
            clockMs = { nowMs },
            ttlMs = 5_000L
        )

        // OFF and invalid package name never trigger any dumpsys query
        assertFalse(session.isPackageInUse("org.mozilla.firefox", AutoUpdateDeferMode.OFF))
        assertFalse(session.isPackageInUse("../evil", AutoUpdateDeferMode.FOREGROUND_AND_RECENTS))
        assertTrue(queried.isEmpty())

        // Foreground match lazily skips recents even in FOREGROUND_AND_RECENTS mode
        assertTrue(session.isPackageInUse("org.mozilla.firefox", AutoUpdateDeferMode.FOREGROUND_AND_RECENTS))
        assertEquals(listOf(AppInUseGuard.SUBCOMMAND_ACTIVITIES), queried)

        // Non-foreground check in FOREGROUND_ONLY reuses cached activities and does not query recents
        nowMs = 2_000L
        assertFalse(session.isPackageInUse("org.signal.android", AutoUpdateDeferMode.FOREGROUND_ONLY))
        assertEquals(listOf(AppInUseGuard.SUBCOMMAND_ACTIVITIES), queried)

        // Non-foreground check in FOREGROUND_AND_RECENTS reuses activities and lazily fetches recents at t=3000
        nowMs = 3_000L
        assertTrue(session.isPackageInUse("org.signal.android", AutoUpdateDeferMode.FOREGROUND_AND_RECENTS))
        assertEquals(
            listOf(AppInUseGuard.SUBCOMMAND_ACTIVITIES, AppInUseGuard.SUBCOMMAND_RECENTS),
            queried
        )

        // Additional packages within TTL reuse both cached snapshots with zero extra queries
        nowMs = 5_999L
        assertFalse(session.isPackageInUse("com.example.one", AutoUpdateDeferMode.FOREGROUND_AND_RECENTS))
        assertFalse(session.isPackageInUse("com.example.two", AutoUpdateDeferMode.FOREGROUND_AND_RECENTS))
        assertEquals(
            listOf(AppInUseGuard.SUBCOMMAND_ACTIVITIES, AppInUseGuard.SUBCOMMAND_RECENTS),
            queried
        )

        // At t=6000, activities (captured at 1000) expired, while recents (captured at 3000) is still fresh
        nowMs = 6_000L
        activitiesDump = "topResumedActivity=ActivityRecord{2 u0 com.spotify.music/.MainActivity t2}"
        assertFalse(session.isPackageInUse("org.mozilla.firefox", AutoUpdateDeferMode.FOREGROUND_AND_RECENTS))
        assertTrue(session.isPackageInUse("com.spotify.music", AutoUpdateDeferMode.FOREGROUND_AND_RECENTS))
        assertTrue(session.isPackageInUse("org.signal.android", AutoUpdateDeferMode.FOREGROUND_AND_RECENTS))
        assertEquals(
            listOf(
                AppInUseGuard.SUBCOMMAND_ACTIVITIES,
                AppInUseGuard.SUBCOMMAND_RECENTS,
                AppInUseGuard.SUBCOMMAND_ACTIVITIES
            ),
            queried
        )

        // At t=8000, recents (captured at 3000) also expires and refreshes
        nowMs = 8_000L
        recentsDump = """
            * Recent #0: Task{3 #3 type=standard A=10200:com.discord}
                realActivity=com.discord/.MainActivity
        """.trimIndent()
        assertFalse(session.isPackageInUse("org.signal.android", AutoUpdateDeferMode.FOREGROUND_AND_RECENTS))
        assertTrue(session.isPackageInUse("com.discord", AutoUpdateDeferMode.FOREGROUND_AND_RECENTS))
        assertEquals(
            listOf(
                AppInUseGuard.SUBCOMMAND_ACTIVITIES,
                AppInUseGuard.SUBCOMMAND_RECENTS,
                AppInUseGuard.SUBCOMMAND_ACTIVITIES,
                AppInUseGuard.SUBCOMMAND_RECENTS
            ),
            queried
        )
    }

    @Test
    fun `SnapshotSession fails open on null or exception without caching failures`() {
        var nowMs = 10_000L
        var mode = 0
        var calls = 0

        val session = AppInUseGuard.SnapshotSession(
            queryDump = { sub ->
                calls++
                when (mode) {
                    0 -> null
                    1 -> error("shell unavailable")
                    else -> when (sub) {
                        AppInUseGuard.SUBCOMMAND_ACTIVITIES ->
                            "topResumedActivity=ActivityRecord{1 u0 org.mozilla.firefox/.App t1}"
                        else -> ""
                    }
                }
            },
            clockMs = { nowMs },
            ttlMs = 5_000L
        )

        // null dump fails open and is not cached
        assertFalse(session.isPackageInUse("org.mozilla.firefox", AutoUpdateDeferMode.FOREGROUND_AND_RECENTS))
        assertEquals(2, calls)

        // exception fails open and is not cached
        mode = 1
        nowMs += 100L
        assertFalse(session.isPackageInUse("org.mozilla.firefox", AutoUpdateDeferMode.FOREGROUND_AND_RECENTS))
        assertEquals(4, calls)

        // once provider recovers within the same TTL window, session immediately retries and caches the valid snapshot
        mode = 2
        nowMs += 100L
        assertTrue(session.isPackageInUse("org.mozilla.firefox", AutoUpdateDeferMode.FOREGROUND_AND_RECENTS))
        assertEquals(5, calls)
        assertTrue(session.isPackageInUse("org.mozilla.firefox", AutoUpdateDeferMode.FOREGROUND_AND_RECENTS))
        assertEquals(5, calls)
    }
}
