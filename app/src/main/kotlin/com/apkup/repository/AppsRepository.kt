package com.apkup.repository

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import com.apkup.BuildConfig
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.InstallOrigin
import com.apkup.data.ui.isPersistableStoreOrigin
import com.apkup.prefs.Prefs
import com.apkup.transform.toAppInstalled
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AppsRepository(
    private val context: Context,
    private val prefs: Prefs
) {

    suspend fun getApps(includeSystem: Boolean = prefs.showSystemApps.get()): Result<List<AppInstalled>> =
        withContext(Dispatchers.IO) {
            try {
                val startedAt = SystemClock.elapsedRealtime()
                val ignoredPackages = ignoredApps()
                val persistedOrigins = prefs.readOriginalInstallOriginsSafe()
                val scannedApps = context.packageManager
                    .getInstalledPackages(PackageManager.MATCH_ALL or PackageManager.GET_SIGNING_CERTIFICATES)
                    .asSequence()
                    .filter { includeSystemApp(it.applicationInfo?.flags ?: 0, includeSystem) }
                    .map {
                        it.toAppInstalled(
                            context = context,
                            ignored = ignoredPackages,
                            persistedOriginalOrigin = persistedOrigins[it.packageName].orEmpty()
                        )
                    }
                    .sortedWith(compareBy<AppInstalled> { it.ignored }.thenBy { it.name })
                    .toList()
                val seededOrigins = seedMissingStoreOrigins(scannedApps, persistedOrigins, prefs)
                val apps = if (seededOrigins.isEmpty()) {
                    scannedApps
                } else {
                    scannedApps.map { app ->
                        val seeded = seededOrigins[app.packageName]
                        if (seeded != null) app.copy(persistedOriginalOrigin = seeded.name) else app
                    }
                }
                if (BuildConfig.DEBUG) {
                    Log.d(
                        "AppsRepository",
                        "Read ${apps.size} installed app(s) in ${SystemClock.elapsedRealtime() - startedAt} ms"
                    )
                }
                com.apkup.util.ExternalUpdateTracker.reconcileInstalledApps(apps, prefs)
                Result.success(apps)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (exception: Exception) {
                Log.e("AppsRepository", "Could not read installed apps (${exception.javaClass.simpleName})")
                Result.failure(exception)
            }
        }

    private fun ignoredApps() = if (prefs.ignoreAppsFilterActive.get()) prefs.ignoredApps.get() else emptyList()
}

internal fun seedMissingStoreOrigins(
    apps: List<AppInstalled>,
    persistedOrigins: Map<String, String>,
    prefs: Prefs
): Map<String, InstallOrigin> {
    val originsToSeed = LinkedHashMap<String, InstallOrigin>()
    for (app in apps) {
        val existingRaw = persistedOrigins[app.packageName].orEmpty().trim()
        val existingOrigin = InstallOrigin.entries.firstOrNull {
            it.name.equals(existingRaw, ignoreCase = true)
        }
        if (existingOrigin?.isPersistableStoreOrigin() == true) continue
        val resolved = app.installOrigin
        if (resolved.isPersistableStoreOrigin()) {
            originsToSeed[app.packageName] = resolved
        }
    }
    if (originsToSeed.isNotEmpty()) {
        prefs.recordOriginalInstallOriginsIfAbsent(originsToSeed)
    }
    return originsToSeed
}

internal fun Int.isSystemAppFlags(): Boolean =
    this and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0

internal fun includeSystemApp(flags: Int, showSystemApps: Boolean): Boolean =
    showSystemApps || !flags.isSystemAppFlags()
