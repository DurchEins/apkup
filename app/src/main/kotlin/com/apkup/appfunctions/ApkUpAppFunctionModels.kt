package com.apkup.appfunctions

import android.app.PendingIntent
import androidx.appfunctions.AppFunctionSerializable

/** Represents a single pending app update discovered by ApkUp. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class PendingUpdateItem(
    /** The Android application package name, such as org.mozilla.firefox. */
    val packageName: String,
    /** The user-visible display name of the application. */
    val appName: String,
    /** The currently installed version string, or empty for watched-only apps. */
    val installedVersion: String,
    /** The available target version string. */
    val availableVersion: String,
    /** The name of the update source providing this update, such as GitHub or Google Play. */
    val sourceName: String,
    /** Whether ApkUp can download and queue this update directly without a browser step. */
    val isDirectInstallable: Boolean,
    /** Whether the app is tracked only on the watchlist and not currently installed. */
    val isWatchedOnly: Boolean
)

/** Summary of cached pending app updates available in ApkUp. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class PendingUpdatesSummary(
    /** Total number of pending updates currently available before applying the result limit. */
    val totalPendingCount: Int,
    /** Epoch timestamp in milliseconds when the cached update check was recorded, or 0 if none. */
    val checkedAtEpochMillis: Long,
    /** List of pending update items up to the requested limit. */
    val updates: List<PendingUpdateItem>
)

/** Summary returned after running a live update check across enabled sources. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class UpdateCheckSummary(
    /** Total number of pending updates discovered across all checked sources. */
    val totalPendingCount: Int,
    /** Number of update source requests that succeeded. */
    val successfulSources: Int,
    /** Number of update source requests that failed. */
    val failedSources: Int,
    /** List of discovered pending update items up to the requested limit. */
    val updates: List<PendingUpdateItem>
)

/** Status snapshot for an installed application tracked by ApkUp. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class InstalledAppStatusItem(
    /** The Android application package name. */
    val packageName: String,
    /** The user-visible display name of the application. */
    val appName: String,
    /** The currently installed version name. */
    val versionName: String,
    /** The currently installed numeric version code. */
    val versionCode: Long,
    /** The detected original installation origin, such as PLAY_STORE, FDROID, or SIDELOAD. */
    val installOrigin: String,
    /** Whether the package is an Android system app. */
    val isSystemApp: Boolean,
    /** Whether updates for this package are currently ignored in ApkUp. */
    val isIgnored: Boolean
)

/** Filtered list of installed applications and their tracked versions and origins. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class InstalledAppsStatusSummary(
    /** Total number of installed apps matching the filter before applying the result limit. */
    val totalMatchedCount: Int,
    /** List of matching installed app status items up to the requested limit. */
    val apps: List<InstalledAppStatusItem>
)

/** Diagnostic entry describing a recent update check or installation failure. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class UpdateFailureEntry(
    /** Timestamp or event label associated with the failure. */
    val timestamp: String,
    /** Category or source tag associated with the failure. */
    val tag: String,
    /** Sanitized summary of the failure without credentials or personal data. */
    val summary: String
)

/** Recent update check or installation failures recorded by ApkUp. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class RecentFailuresSummary(
    /** Total number of matching recent failures before applying the result limit. */
    val totalFailureCount: Int,
    /** List of recent failure entries up to the requested limit. */
    val failures: List<UpdateFailureEntry>
)

/** Result of queueing an app update download and installation in ApkUp. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class InstallRequestResult(
    /** The target Android application package name. */
    val packageName: String,
    /** The user-visible display name of the target application. */
    val appName: String,
    /** The version string queued for installation. */
    val targetVersion: String,
    /** Queue outcome status: QUEUED or BROWSER_REQUIRED. */
    val status: String,
    /** Whether the user still needs to confirm in Android or complete a browser step. */
    val requiresUserConfirmation: Boolean,
    /** Plain-language summary of the queued action and next step. */
    val message: String
)

/** Result providing a safe navigation target to open a screen inside ApkUp. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class ScreenNavigationResult(
    /** Normalized destination screen identifier: updates, apps, settings, or watchlist. */
    val destination: String,
    /** Plain-language description of the screen to open. */
    val message: String,
    /** Immutable PendingIntent that opens the requested ApkUp screen. */
    val launchIntent: PendingIntent?
)
