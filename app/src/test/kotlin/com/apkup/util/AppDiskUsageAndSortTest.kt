package com.apkup.util

import android.app.AppOpsManager
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppsFilterState
import com.apkup.data.ui.AppsQuickFilter
import com.apkup.data.ui.AppsSortOrder
import com.apkup.data.ui.filterAndSortInstalledApps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppDiskUsageAndSortTest {

    @Test
    fun `fromRawStorageStats avoids cache double-counting`() {
        // Android StorageStats.dataBytes already includes cacheBytes.
        val usage = AppDiskUsageCalculator.fromRawStorageStats(
            appBytes = 100_000_000L,
            dataBytes = 80_000_000L,
            cacheBytes = 30_000_000L
        )

        assertTrue(usage.isFullStats)
        assertEquals(180_000_000L, usage.totalBytes)
        assertEquals(100_000_000L, usage.appBytes)
        assertEquals(50_000_000L, usage.userDataBytes)
        assertEquals(30_000_000L, usage.cacheBytes)
    }

    @Test
    fun `fromRawStorageStats clamps userDataBytes to zero when cache exceeds dataBytes`() {
        val usage = AppDiskUsageCalculator.fromRawStorageStats(
            appBytes = 50_000L,
            dataBytes = 10_000L,
            cacheBytes = 25_000L
        )

        assertEquals(60_000L, usage.totalBytes)
        assertEquals(0L, usage.userDataBytes)
        assertEquals(25_000L, usage.cacheBytes)
    }

    @Test
    fun `fromRawStorageStats coerces negative inputs to zero`() {
        val usage = AppDiskUsageCalculator.fromRawStorageStats(
            appBytes = -5L,
            dataBytes = -10L,
            cacheBytes = -2L
        )

        assertEquals(0L, usage.totalBytes)
        assertEquals(0L, usage.appBytes)
        assertEquals(0L, usage.userDataBytes)
        assertEquals(0L, usage.cacheBytes)
    }

    @Test
    fun `fromApkPaths deduplicates split dirs and marks fallback`() {
        val sizes = mapOf(
            "/data/app/base.apk" to 40_000L,
            "/data/app/split_arm64.apk" to 15_000L,
            "/data/app/split_de.apk" to 5_000L
        )

        val usage = AppDiskUsageCalculator.fromApkPaths(
            sourceDir = "/data/app/base.apk",
            splitSourceDirs = arrayOf(
                "/data/app/base.apk",
                "/data/app/split_arm64.apk",
                "/data/app/split_arm64.apk",
                "/data/app/split_de.apk",
                ""
            ),
            fileSizeResolver = { sizes[it] ?: 0L }
        )

        assertFalse(usage.isFullStats)
        assertEquals(60_000L, usage.totalBytes)
        assertEquals(60_000L, usage.appBytes)
        assertEquals(0L, usage.userDataBytes)
        assertEquals(0L, usage.cacheBytes)
    }

    @Test
    fun `resolveAppOpsMode handles allowed, ignored, errored, and default fallback`() {
        assertTrue(UsageStatsPermissionHelper.resolveAppOpsMode(AppOpsManager.MODE_ALLOWED) { false })
        assertFalse(UsageStatsPermissionHelper.resolveAppOpsMode(AppOpsManager.MODE_IGNORED) { true })
        assertFalse(UsageStatsPermissionHelper.resolveAppOpsMode(AppOpsManager.MODE_ERRORED) { true })
        assertTrue(UsageStatsPermissionHelper.resolveAppOpsMode(AppOpsManager.MODE_DEFAULT) { true })
        assertFalse(UsageStatsPermissionHelper.resolveAppOpsMode(AppOpsManager.MODE_DEFAULT) { false })
    }

    @Test
    fun `DISK_SIZE sort orders largest first, ties alphabetically, and places watchlist and nulls last`() {
        val apps = listOf(
            app("Watchlist Alpha", "com.watch.alpha", isWatchedOnly = true),
            app("Small App", "com.example.small"),
            app("Tie Beta", "com.example.beta"),
            app("Tie Alpha", "com.example.alpha"),
            app("Huge App", "com.example.huge"),
            app("Missing Size", "com.example.missing")
        )
        val diskUsage = mapOf(
            "com.example.small" to AppDiskUsage(10_000L, 10_000L, 0L, 0L, isFullStats = false),
            "com.example.beta" to AppDiskUsage(50_000L, 30_000L, 15_000L, 5_000L, isFullStats = true),
            "com.example.alpha" to AppDiskUsage(50_000L, 40_000L, 10_000L, 0L, isFullStats = true),
            "com.example.huge" to AppDiskUsage(500_000L, 200_000L, 250_000L, 50_000L, isFullStats = true),
            // Even if a stale entry exists for a watched-only app, it must stay at the bottom.
            "com.watch.alpha" to AppDiskUsage(999_999L, 999_999L, 0L, 0L, isFullStats = true)
        )

        val sortedModern = filterAndSortInstalledApps(
            apps = apps,
            searchQuery = "",
            filterState = AppsFilterState(),
            sortOrder = AppsSortOrder.DISK_SIZE,
            diskUsageByPackage = diskUsage
        )
        assertEquals(
            listOf(
                "com.example.huge",
                "com.example.alpha",
                "com.example.beta",
                "com.example.small",
                "com.example.missing",
                "com.watch.alpha"
            ),
            sortedModern.map { it.packageName }
        )

        val sortedQuick = filterAndSortInstalledApps(
            apps = apps,
            searchQuery = "",
            quickFilter = AppsQuickFilter.ALL,
            sortOrder = AppsSortOrder.DISK_SIZE,
            diskUsageByPackage = diskUsage
        )
        assertEquals(sortedModern.map { it.packageName }, sortedQuick.map { it.packageName })
    }

    private fun app(
        name: String,
        packageName: String,
        isWatchedOnly: Boolean = false
    ) = AppInstalled(
        name = name,
        packageName = packageName,
        version = "1.0.0",
        versionCode = 1L,
        signatureSha256 = "",
        isWatchedOnly = isWatchedOnly
    )
}
