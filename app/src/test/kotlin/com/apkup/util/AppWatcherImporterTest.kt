package com.apkup.util

import com.apkup.data.ui.WatchedAppEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppWatcherImporterTest {

    @Test
    fun `parseExportJson upserts existingWatched for newer versionCode or missing seenVersion and counts alreadyWatched`() {
        val fixedNow = 1_700_000_000_000L
        val existingWatched = listOf(
            WatchedAppEntry(
                packageName = "org.example.newer",
                appName = "Existing Name",
                addedAtMillis = 100L,
                seenVersion = "1.0.0",
                seenVersionCode = 10L
            ),
            WatchedAppEntry(
                packageName = "org.example.blankseen",
                appName = "",
                addedAtMillis = 200L,
                seenVersion = "",
                seenVersionCode = 20L
            ),
            WatchedAppEntry(
                packageName = "org.example.same",
                appName = "Unchanged App",
                addedAtMillis = 300L,
                seenVersion = "3.0.0",
                seenVersionCode = 30L
            ),
            WatchedAppEntry(
                packageName = "org.example.older",
                appName = "Older Export App",
                addedAtMillis = 400L,
                seenVersion = "4.0.0",
                seenVersionCode = 40L
            )
        )

        val json = """
            {
              "apps": [
                {
                  "packageName": "org.example.newer",
                  "title": "Newer Title From Export",
                  "versionName": "2.0.0",
                  "versionCode": "25",
                  "status": "1"
                },
                {
                  "packageName": "ORG.EXAMPLE.BLANKSEEN",
                  "title": "Filled Name",
                  "versionName": "2.0-beta",
                  "versionCode": "20",
                  "status": "1"
                },
                {
                  "packageName": "org.example.same",
                  "title": "Unchanged App",
                  "versionName": "3.0.0",
                  "versionCode": "30",
                  "status": "1"
                },
                {
                  "packageName": "org.example.older",
                  "title": "Older Export App",
                  "versionName": "3.5.0",
                  "versionCode": "35",
                  "status": "1"
                },
                {
                  "packageName": "org.example.brandnew",
                  "title": "Brand New",
                  "versionName": "1.2.3",
                  "versionCode": "12",
                  "status": "1"
                },
                {
                  "packageName": "org.example.installed",
                  "title": "Already Installed",
                  "versionName": "5.0.0",
                  "versionCode": "50",
                  "status": "1"
                },
                {
                  "packageName": "org.example.deleted",
                  "title": "Deleted Entry",
                  "versionName": "1.0.0",
                  "versionCode": "1",
                  "status": "2"
                }
              ]
            }
        """.trimIndent()

        val summary = AppWatcherImporter.parseExportJson(
            rawJson = json,
            installedPackages = setOf("ORG.EXAMPLE.INSTALLED"),
            existingWatched = existingWatched,
            nowMillis = fixedNow
        )

        assertNotNull(summary)
        summary!!
        assertEquals(2, summary.updatedSeenCount)
        assertEquals(2, summary.alreadyWatchedCount)
        assertEquals(1, summary.skippedInstalledCount)
        assertEquals(3, summary.addedEntries.size)

        val byPkg = summary.addedEntries.associateBy { it.packageName.lowercase() }

        // Higher versionCode: preserves existing appName and addedAtMillis, updates seenVersion/Code
        val newer = byPkg["org.example.newer"]!!
        assertEquals("Existing Name", newer.appName)
        assertEquals(100L, newer.addedAtMillis)
        assertEquals("2.0.0", newer.seenVersion)
        assertEquals(25L, newer.seenVersionCode)

        // Blank existing seenVersion with non-blank versionName triggers upsert and fills blank appName
        val blankSeen = byPkg["org.example.blankseen"]!!
        assertEquals("Filled Name", blankSeen.appName)
        assertEquals(200L, blankSeen.addedAtMillis)
        assertEquals("2.0-beta", blankSeen.seenVersion)
        assertEquals(20L, blankSeen.seenVersionCode)

        // New entry uses fixed nowMillis
        val brandNew = byPkg["org.example.brandnew"]!!
        assertEquals("Brand New", brandNew.appName)
        assertEquals(fixedNow, brandNew.addedAtMillis)
        assertEquals("1.2.3", brandNew.seenVersion)
        assertEquals(12L, brandNew.seenVersionCode)

        // Unchanged/older entries are not re-emitted in addedEntries
        assertFalse(byPkg.containsKey("org.example.same"))
        assertFalse(byPkg.containsKey("org.example.older"))
    }

    @Test
    fun `parseExportJson supports root-array payloads and fallback keys id, name and version`() {
        val fixedNow = 1_750_000_000_000L
        val rootArrayJson = """
            [
              {
                "id": "com.example.fallback",
                "name": "Fallback Name",
                "version": "4.2.1",
                "versionCode": "42",
                "status": "1"
              },
              {
                "id": "com.example.notitle",
                "version": "1.0",
                "status": "1"
              }
            ]
        """.trimIndent()

        assertTrue(AppWatcherImporter.isAppWatcherJson(rootArrayJson))

        val summary = AppWatcherImporter.parseExportJson(
            rawJson = rootArrayJson,
            installedPackages = emptySet(),
            existingWatched = emptyList(),
            nowMillis = fixedNow
        )

        assertNotNull(summary)
        summary!!
        assertEquals(2, summary.addedEntries.size)
        assertEquals(0, summary.updatedSeenCount)
        assertEquals(0, summary.skippedInstalledCount)
        assertEquals(0, summary.alreadyWatchedCount)

        val first = summary.addedEntries[0]
        assertEquals("com.example.fallback", first.packageName)
        assertEquals("Fallback Name", first.appName)
        assertEquals("4.2.1", first.seenVersion)
        assertEquals(42L, first.seenVersionCode)
        assertEquals(fixedNow, first.addedAtMillis)

        // Blank title and name fall back to packageName
        val second = summary.addedEntries[1]
        assertEquals("com.example.notitle", second.packageName)
        assertEquals("com.example.notitle", second.appName)
        assertEquals("1.0", second.seenVersion)
        assertEquals(0L, second.seenVersionCode)
    }

    @Test
    fun `parseExportJson returns null for empty, invalid, oversized or no-op payloads`() {
        assertNull(AppWatcherImporter.parseExportJson("", emptySet(), emptyList()))
        assertNull(AppWatcherImporter.parseExportJson("   \n\t  ", emptySet(), emptyList()))
        assertNull(AppWatcherImporter.parseExportJson("{not-json", emptySet(), emptyList()))
        assertNull(AppWatcherImporter.parseExportJson("[]", emptySet(), emptyList()))
        assertNull(AppWatcherImporter.parseExportJson("""{"apps": []}""", emptySet(), emptyList()))
        assertNull(
            AppWatcherImporter.parseExportJson(
                rawJson = """{"apps": [{"packageName": "org.example.deleted", "status": "2"}, {"packageName": "invalid pkg"}]}""",
                installedPackages = emptySet(),
                existingWatched = emptyList()
            )
        )
        val oversized = " ".repeat(AppWatcherImporter.MAX_EXPORT_JSON_CHARS + 1)
        assertNull(AppWatcherImporter.parseExportJson(oversized, emptySet(), emptyList()))
    }
}
