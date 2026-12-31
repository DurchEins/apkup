package com.apkup.util

import android.Manifest
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Helper for checking and requesting optional [Manifest.permission.PACKAGE_USAGE_STATS]
 * (Usage Access), used exclusively to query full app storage sizes via StorageStatsManager.
 */
object UsageStatsPermissionHelper {

    @Suppress("DEPRECATION")
    fun hasUsageStatsPermission(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
            ?: return false
        val mode = runCatching {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        }.getOrDefault(AppOpsManager.MODE_ERRORED)
        return resolveAppOpsMode(mode) {
            context.checkCallingOrSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    suspend fun hasUsageStatsPermissionAsync(context: Context): Boolean = withContext(Dispatchers.IO) {
        hasUsageStatsPermission(context.applicationContext ?: context)
    }

    internal fun resolveAppOpsMode(
        mode: Int,
        fallbackPermissionCheck: () -> Boolean
    ): Boolean = when (mode) {
        AppOpsManager.MODE_ALLOWED -> true
        AppOpsManager.MODE_DEFAULT -> fallbackPermissionCheck()
        else -> false
    }

    fun openUsageAccessSettings(context: Context): Boolean {
        val packageSpecific = buildUsageAccessSettingsIntent(context.packageName, withPackageUri = true)
        val openedDirect = runCatching {
            context.startActivity(packageSpecific)
            true
        }.getOrDefault(false)
        if (openedDirect) return true

        val fallback = buildUsageAccessSettingsIntent(context.packageName, withPackageUri = false)
        return runCatching {
            context.startActivity(fallback)
            true
        }.getOrDefault(false)
    }

    fun openAppDetailsSettings(context: Context): Boolean {
        val intent = buildAppDetailsSettingsIntent(context.packageName)
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    internal fun buildUsageAccessSettingsIntent(
        packageName: String,
        withPackageUri: Boolean = true
    ): Intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
        if (withPackageUri && packageName.isNotBlank()) {
            data = Uri.fromParts("package", packageName, null)
        }
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    internal fun buildAppDetailsSettingsIntent(packageName: String): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
}
