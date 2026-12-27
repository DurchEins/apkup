package com.apkup.util

import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Process
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Storage footprint for an installed Android package.
 *
 * When [isFullStats] is true, values come from Android's [StorageStatsManager] and include
 * app binary, user data, and cache without double-counting cache.
 * When [isFullStats] is false, values represent the zero-permission APK-only fallback.
 */
data class AppDiskUsage(
    val totalBytes: Long,
    val appBytes: Long,
    val userDataBytes: Long,
    val cacheBytes: Long,
    val isFullStats: Boolean
)

object AppDiskUsageCalculator {

    /**
     * Converts raw [android.app.usage.StorageStats] byte counters into [AppDiskUsage].
     *
     * Important Android contract: `dataBytes` already includes `cacheBytes`.
     * Therefore:
     * - `totalBytes = appBytes + dataBytes` (no cache double-counting)
     * - `userDataBytes = (dataBytes - cacheBytes).coerceAtLeast(0L)`
     */
    fun fromRawStorageStats(
        appBytes: Long,
        dataBytes: Long,
        cacheBytes: Long
    ): AppDiskUsage {
        val safeApp = appBytes.coerceAtLeast(0L)
        val safeData = dataBytes.coerceAtLeast(0L)
        val safeCache = cacheBytes.coerceAtLeast(0L)
        val userData = (safeData - safeCache).coerceAtLeast(0L)
        return AppDiskUsage(
            totalBytes = safeApp + safeData,
            appBytes = safeApp,
            userDataBytes = userData,
            cacheBytes = safeCache,
            isFullStats = true
        )
    }

    /**
     * Computes the zero-permission APK-only footprint from deduplicated APK file paths.
     */
    fun fromApkPaths(
        sourceDir: String?,
        splitSourceDirs: Array<String>?,
        fileSizeResolver: (String) -> Long = { path ->
            runCatching { File(path).length().coerceAtLeast(0L) }.getOrDefault(0L)
        }
    ): AppDiskUsage {
        val uniquePaths = LinkedHashSet<String>()
        if (!sourceDir.isNullOrBlank()) {
            uniquePaths.add(sourceDir)
        }
        splitSourceDirs?.forEach { split ->
            if (split.isNotBlank()) uniquePaths.add(split)
        }
        var apkBytes = 0L
        for (path in uniquePaths) {
            apkBytes += fileSizeResolver(path).coerceAtLeast(0L)
        }
        return AppDiskUsage(
            totalBytes = apkBytes,
            appBytes = apkBytes,
            userDataBytes = 0L,
            cacheBytes = 0L,
            isFullStats = false
        )
    }

    suspend fun queryAppDiskUsage(
        context: Context,
        packageName: String,
        hasUsageStatsPermission: Boolean
    ): AppDiskUsage? = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val storageStatsManager = if (hasUsageStatsPermission) {
            context.getSystemService(Context.STORAGE_STATS_SERVICE) as? StorageStatsManager
        } else {
            null
        }
        querySingleSync(pm, storageStatsManager, packageName, hasUsageStatsPermission)
    }

    suspend fun queryAllAppDiskUsage(
        context: Context,
        packageNames: Collection<String>,
        hasUsageStatsPermission: Boolean
    ): Map<String, AppDiskUsage> = withContext(Dispatchers.IO) {
        if (packageNames.isEmpty()) return@withContext emptyMap()
        val pm = context.packageManager
        val storageStatsManager = if (hasUsageStatsPermission) {
            context.getSystemService(Context.STORAGE_STATS_SERVICE) as? StorageStatsManager
        } else {
            null
        }
        val result = HashMap<String, AppDiskUsage>(packageNames.size)
        for (pkg in packageNames) {
            val usage = querySingleSync(pm, storageStatsManager, pkg, hasUsageStatsPermission)
            if (usage != null) {
                result[pkg] = usage
            }
        }
        result
    }

    private fun querySingleSync(
        pm: PackageManager,
        storageStatsManager: StorageStatsManager?,
        packageName: String,
        hasUsageStatsPermission: Boolean
    ): AppDiskUsage? {
        val appInfo: ApplicationInfo = try {
            pm.getApplicationInfo(packageName, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return null
        } catch (_: SecurityException) {
            return null
        }

        if (hasUsageStatsPermission && storageStatsManager != null) {
            val stats = runCatching {
                storageStatsManager.queryStatsForPackage(
                    appInfo.storageUuid,
                    packageName,
                    Process.myUserHandle()
                )
            }.getOrNull()
            if (stats != null) {
                return fromRawStorageStats(
                    appBytes = stats.appBytes,
                    dataBytes = stats.dataBytes,
                    cacheBytes = stats.cacheBytes
                )
            }
        }

        return fromApkPaths(
            sourceDir = appInfo.sourceDir,
            splitSourceDirs = appInfo.splitSourceDirs
        )
    }
}
