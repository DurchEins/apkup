package com.apkup.data.ui

import com.apkup.R
import com.apkup.data.fdroid.FDroidRepoConfig
import com.apkup.data.repomapping.ReleaseAssetFilter
import com.apkup.data.repomapping.RepoBinding
import com.aurora.gplayapi.model.AppFile
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class UpdateInstallMode {
    AUTO_SHIZUKU,
    MANUAL_SHIZUKU,
    MANUAL,
    AUTO_ROOT,
    MANUAL_ROOT
}

data class UpdateHistoryEntry(
    val packageName: String = "",
    val appName: String = "",
    val oldVersion: String = "",
    val newVersion: String = "",
    val oldVersionCode: Long = 0L,
    val newVersionCode: Long = 0L,
    val sourceName: String = "",
    val installedAtMillis: Long = 0L,
    val installModeName: String = UpdateInstallMode.MANUAL.name,
    val previousVersionUrl: String = "",
    val whatsNew: String = ""
) {
    val installMode: UpdateInstallMode
        get() = runCatching { UpdateInstallMode.valueOf(installModeName.orEmpty()) }
            .getOrDefault(UpdateInstallMode.MANUAL)

    val safeWhatsNew: String
        get() = (whatsNew as String?).orEmpty()
}

data class IgnoredVersionEntry(
    val id: Int = 0,
    val packageName: String = "",
    val appName: String = "",
    val version: String = "",
    val versionCode: Long = 0L,
    val sourceName: String = "",
    val ignoredAtMillis: Long = 0L
) {
    fun matchesUpdate(
        targetPackageName: String,
        targetVersionCode: Long,
        targetVersion: String,
        targetId: Int = 0
    ): Boolean {
        if (id != 0 && targetId != 0 && id == targetId) return true
        if (packageName.isBlank() || packageName != targetPackageName) return false
        if (versionCode > 0L && targetVersionCode > 0L && versionCode == targetVersionCode) return true
        if (version.isNotBlank() && targetVersion.isNotBlank() && version == targetVersion) return true
        return false
    }
}

@androidx.annotation.Keep
data class SnoozedUpdateEntry(
    @com.google.gson.annotations.SerializedName("packageName")
    val packageName: String = "",
    @com.google.gson.annotations.SerializedName("appName")
    val appName: String = "",
    @com.google.gson.annotations.SerializedName("version")
    val version: String = "",
    @com.google.gson.annotations.SerializedName("versionCode")
    val versionCode: Long = 0L,
    @com.google.gson.annotations.SerializedName("snoozeUntilMillis")
    val snoozeUntilMillis: Long = 0L
) {
    fun isActiveFor(
        targetPackageName: String,
        targetVersionCode: Long,
        targetVersion: String,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (snoozeUntilMillis <= nowMillis) return false
        if (packageName.isBlank() || !packageName.equals(targetPackageName, ignoreCase = true)) return false
        if (versionCode > 0L && targetVersionCode > 0L) return versionCode == targetVersionCode
        if (version.isNotBlank() && targetVersion.isNotBlank()) return version == targetVersion
        return true
    }
}

data class CachedAppUpdateDto(
    val name: String = "",
    val packageName: String = "",
    val version: String = "",
    val oldVersion: String = "",
    val versionCode: Long = 0L,
    val oldVersionCode: Long = 0L,
    val sourceName: String = "",
    val linkUrl: String = "",
    val linkSize: Long = 0L,
    val expectedSha256: String? = null,
    val isPlayLink: Boolean = false,
    val offerType: Int = 1,
    val whatsNew: String = "",
    val totalSize: Long = 0L,
    val updatedOn: String = "",
    val installerPackageName: String = "",
    val installOriginName: String = InstallOrigin.SYSTEM.name,
    val alternatives: List<CachedAppUpdateDto>? = emptyList(),
    val canUninstall: Boolean = false,
    val hasLauncherIntent: Boolean = false
)

data class CachedUpdateSnapshot(
    val timestampMillis: Long = 0L,
    val updates: List<CachedAppUpdateDto>? = emptyList(),
    val hasSourceErrors: Boolean = false,
    val sourceErrors: Map<String, String>? = emptyMap(),
    val totalApps: Int? = null
)

data class ApkUpBackupConfig(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val exportedAtMillis: Long = 0L,
    val ignoredApps: List<String>? = emptyList(),
    val ignoredVersions: List<Int>? = emptyList(),
    val ignoredVersionEntries: List<IgnoredVersionEntry>? = emptyList(),
    val showSystemApps: Boolean? = false,
    val useApkMirror: Boolean? = true,
    val directApkMirrorDownloads: Boolean? = true,
    val usePlay: Boolean? = true,
    val playStoreRegion: String? = null,
    val useIzzyOnDroid: Boolean? = true,
    val useGitHub: Boolean? = true,
    val useGitLab: Boolean? = true,
    val useCodeberg: Boolean? = true,
    val useCustomFDroidRepos: Boolean? = true,
    val customFDroidRepos: List<CustomFDroidRepo>? = emptyList(),
    val watchedApps: List<WatchedAppEntry>? = emptyList(),
    val customRepoBindings: Map<String, RepoBinding>? = emptyMap(),
    val fdroidRepos: List<FDroidRepoConfig>? = null,
    val enableBackgroundChecks: Boolean? = true,
    val backgroundCheckIntervalHours: Int? = 24,
    val theme: Int? = 0,
    val useShizukuInstaller: Boolean? = false,
    val useRootInstaller: Boolean? = false,
    val autoInstallUpdates: Boolean? = false,
    val autoInstallWifiOnly: Boolean? = true,
    val autoInstallChargingOnly: Boolean? = true,
    val autoUpdateDeferMode: String? = null,
    val downloadWifiOnly: Boolean? = false,
    val downloadChargingOnly: Boolean? = false,
    val backgroundCheckWifiOnly: Boolean? = false,
    val customDownloadFolderUri: String? = "",
    val updateHistory: List<UpdateHistoryEntry>? = null,
    val sourcePriorityOrder: List<String>? = null,
    val pinnedAppSources: Map<String, String>? = null,
    val includePreReleasesGlobal: Boolean? = null,
    val preReleaseChannels: List<String>? = null,
    val appPreReleaseOverrides: Map<String, String>? = null,
    val autoUpdateWindowEnabled: Boolean? = null,
    val autoUpdateWindowMode: String? = null,
    val autoUpdateWindowStartMinutes: Int? = null,
    val autoUpdateWindowEndMinutes: Int? = null,
    val enableRollbackBackups: Boolean? = null,
    val rollbackMaxBudgetMb: Int? = null,
    val rollbackMaxAgeDays: Int? = null,
    val includeSelfUpdatePreReleases: Boolean? = null,
    val a11yThemeSubMode: Int? = null,
    val a11ySunriseMinutes: Int? = null,
    val a11ySunsetMinutes: Int? = null,
    val a11yAccessibleUi: Boolean? = null,
    val appsGridColumns: Int? = null,
    val manualAppSourceOverrides: Map<String, String>? = null,
    val originalInstallOrigins: Map<String, String>? = null,
    val lastInstalledUpdateSources: Map<String, String>? = null
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 2
        const val MAX_SUPPORTED_SCHEMA_VERSION = 2
    }

    val isSupportedSchemaVersion: Boolean
        get() = schemaVersion in 1..MAX_SUPPORTED_SCHEMA_VERSION
}

/**
 * Policy controlling whether background auto-updates defer installation while the target app
 * is currently open on screen or still present in Android Recent Apps.
 */
object AutoUpdateDeferMode {
    const val OFF = "off"
    const val FOREGROUND_ONLY = "foreground"
    const val FOREGROUND_AND_RECENTS = "foreground_and_recents"

    val ALL: Set<String> = setOf(OFF, FOREGROUND_ONLY, FOREGROUND_AND_RECENTS)

    fun normalize(raw: String?): String {
        val cleaned = raw?.trim()?.lowercase(java.util.Locale.ROOT)
        return if (cleaned in ALL) cleaned!! else OFF
    }
}

enum class BackgroundCheckInterval(val hours: Int) {
    HOURS_3(3),
    HOURS_6(6),
    HOURS_12(12),
    HOURS_24(24),
    HOURS_48(48),
    DAYS_7(168);

    companion object {
        fun fromHours(rawHours: Int): BackgroundCheckInterval =
            entries.firstOrNull { it.hours == rawHours } ?: HOURS_24
    }
}

enum class BulkIgnoreAction {
    IGNORE,
    UNIGNORE
}

fun resolveBulkIgnoreAction(selectedApps: List<AppInstalled>): BulkIgnoreAction =
    if (selectedApps.isNotEmpty() && selectedApps.all { it.ignored }) {
        BulkIgnoreAction.UNIGNORE
    } else {
        BulkIgnoreAction.IGNORE
    }

data class ShizukuSetupStatus(
    val isInstalled: Boolean = false,
    val isBinderRunning: Boolean = false,
    val isPermissionGranted: Boolean = false
) {
    val isReady: Boolean
        get() = isInstalled && isBinderRunning && isPermissionGranted
}

enum class AppsQuickFilter {
    ALL,
    USER_ONLY,
    SYSTEM_ONLY,
    SIDELOAD_ONLY,
    IGNORED_ONLY,
    RECENTLY_UPDATED,
    WATCHED
}

enum class AppSourceGroup {
    PLAY_STORE,
    APKMIRROR,
    FDROID,
    GIT,
    SIDELOAD
}

enum class AppSourceSubFilter(val group: AppSourceGroup) {
    PLAY_STORE(AppSourceGroup.PLAY_STORE),
    APKMIRROR(AppSourceGroup.APKMIRROR),
    FDROID_OFFICIAL(AppSourceGroup.FDROID),
    IZZY_ON_DROID(AppSourceGroup.FDROID),
    FDROID_CUSTOM(AppSourceGroup.FDROID),
    GITHUB(AppSourceGroup.GIT),
    GITLAB(AppSourceGroup.GIT),
    CODEBERG(AppSourceGroup.GIT),
    MANUAL_SIDELOAD(AppSourceGroup.SIDELOAD),
    REVANCED(AppSourceGroup.SIDELOAD),
    OEM_STORE(AppSourceGroup.SIDELOAD)
}

enum class AppStatusFilter {
    WATCHED,
    RECENTLY_UPDATED,
    IGNORED
}

data class AppsFilterState(
    val selectedSources: Set<AppSourceSubFilter> = emptySet(),
    val selectedFlags: Set<AppStatusFilter> = emptySet()
) {
    val isEmpty: Boolean
        get() = selectedSources.isEmpty() && selectedFlags.isEmpty()
}

data class CustomFDroidRepo(
    val id: String = "",
    val name: String = "",
    val baseUrl: String = "",
    val fingerprint: String = "",
    val enabled: Boolean = true,
    val isTofuPinned: Boolean = false
) {
    @Suppress("SENSELESS_COMPARISON")
    fun normalizedBaseUrl(): String {
        val clean = (baseUrl as String?).orEmpty()
            .trim()
            .substringBefore("?")
            .substringBefore("#")
            .trimEnd('/')
        if (clean.isEmpty()) return ""
        val parsed = clean.toHttpUrlOrNull()
        if (parsed != null) {
            val segments = parsed.pathSegments.filter { it.isNotEmpty() }
            val needsRepoSuffix = segments.isEmpty() ||
                (segments.size == 1 && segments[0].equals("fdroid", ignoreCase = true))
            return if (needsRepoSuffix) "$clean/repo/" else "$clean/"
        }
        return if (clean.endsWith("/fdroid", ignoreCase = true)) "$clean/repo/" else "$clean/"
    }
}

object CustomFDroidPresets {
    val presets: List<CustomFDroidRepo> = listOf(
        CustomFDroidRepo(
            id = "fdroid_official",
            name = "F-Droid Offiziell",
            baseUrl = "https://f-droid.org/repo/",
            fingerprint = "43238D512C1E5EB2D6569F4A3AFBF5523418B82E0A3ED1552770ABB9A9C9CCAB"
        ),
        CustomFDroidRepo(
            id = "newpipe",
            name = "NewPipe Repo",
            baseUrl = "https://archive.newpipe.net/fdroid/repo/",
            fingerprint = "E2402C78F9B97C6C89E97DB914A2751FDA1D02FE2039CC0897A462BDB57E7501"
        ),
        CustomFDroidRepo(
            id = "guardian_project",
            name = "Guardian Project",
            baseUrl = "https://guardianproject.info/fdroid/repo/",
            fingerprint = "B7C2EEFD8DAC7806AF67DFCD92EB18126BC08312A7F2D6F3862E46013C7A6135"
        ),
        CustomFDroidRepo(
            id = "microg",
            name = "microG Project",
            baseUrl = "https://microg.org/fdroid/repo/",
            fingerprint = FDroidRepoConfig.MICROG_FINGERPRINT
        )
    )
}

data class WatchedAppEntry(
    val packageName: String = "",
    val appName: String = "",
    val addedAtMillis: Long = 0L,
    val seenVersion: String = "",
    val seenVersionCode: Long = 0L
) {
    fun isCandidateUnseen(candidateVersion: String, candidateVersionCode: Long): Boolean {
        val cleanSeen = seenVersion.trim()
        val cleanCand = candidateVersion.trim()
        if (seenVersionCode <= 0L && cleanSeen.isEmpty()) return true
        if (cleanSeen.isNotEmpty() && cleanCand.isNotEmpty()) {
            if (cleanSeen.equals(cleanCand, ignoreCase = true)) return false
            val parsedSeen = ReleaseAssetFilter.parseSemVer(cleanSeen)
            val parsedCand = ReleaseAssetFilter.parseSemVer(cleanCand)
            if (parsedSeen.segments.isNotEmpty() && parsedCand.segments.isNotEmpty()) {
                return ReleaseAssetFilter.isNewer(cleanSeen, cleanCand)
            }
        }
        return candidateVersionCode > seenVersionCode
    }
}

object PreReleaseOverride {
    const val DEFAULT = ""
    const val ALLOW = "ALLOW"
    const val BLOCK = "BLOCK"
}

object UpdateWindowMode {
    const val ALLOW_ONLY = "ALLOW_ONLY"
    const val QUIET_PAUSE = "QUIET_PAUSE"
}

object UpdateWindowEvaluator {
    private const val MINUTES_PER_DAY = 24 * 60

    fun normalizeMinutes(minutes: Int): Int =
        ((minutes % MINUTES_PER_DAY) + MINUTES_PER_DAY) % MINUTES_PER_DAY

    fun isMinuteInRange(minuteOfDay: Int, startMinutes: Int, endMinutes: Int): Boolean {
        val m = normalizeMinutes(minuteOfDay)
        val s = normalizeMinutes(startMinutes)
        val e = normalizeMinutes(endMinutes)
        if (s == e) return true
        return if (s < e) {
            m in s until e
        } else {
            m >= s || m < e
        }
    }

    fun isAllowedNow(
        enabled: Boolean,
        mode: String,
        startMinutes: Int,
        endMinutes: Int,
        nowMinuteOfDay: Int
    ): Boolean {
        if (!enabled) return true
        val inRange = isMinuteInRange(nowMinuteOfDay, startMinutes, endMinutes)
        return when (mode) {
            UpdateWindowMode.ALLOW_ONLY -> inRange
            else -> !inRange // QUIET_PAUSE: pause inside range, allow outside
        }
    }

    fun minutesUntilNextAllowedWindow(
        enabled: Boolean,
        mode: String,
        startMinutes: Int,
        endMinutes: Int,
        nowMinuteOfDay: Int
    ): Int {
        if (isAllowedNow(enabled, mode, startMinutes, endMinutes, nowMinuteOfDay)) return 0
        val now = normalizeMinutes(nowMinuteOfDay)
        val targetMinute = when (mode) {
            UpdateWindowMode.ALLOW_ONLY -> normalizeMinutes(startMinutes)
            else -> normalizeMinutes(endMinutes) // QUIET_PAUSE ends at endMinutes
        }
        val diff = (targetMinute - now + MINUTES_PER_DAY) % MINUTES_PER_DAY
        return if (diff == 0) MINUTES_PER_DAY else diff
    }

    fun formatMinutesOfDay(minutes: Int): String {
        val norm = normalizeMinutes(minutes)
        val h = norm / 60
        val m = norm % 60
        return String.format(java.util.Locale.ROOT, "%02d:%02d", h, m)
    }
}

enum class AppsSortOrder {
    NAME_ASC,
    NAME_DESC,
    SOURCE,
    LAST_UPDATED,
    DISK_SIZE
}

internal const val RECENTLY_UPDATED_WINDOW_MILLIS = 14L * 24L * 60L * 60L * 1_000L

internal fun installOriginSortOrder(origin: InstallOrigin): Int = when (origin) {
    InstallOrigin.PLAY_STORE -> 0
    InstallOrigin.FDROID -> 1
    InstallOrigin.APKMIRROR -> 2
    InstallOrigin.REVANCED -> 3
    InstallOrigin.SIDELOAD -> 4
    InstallOrigin.OEM_STORE -> 5
    InstallOrigin.RESTORED -> 6
    InstallOrigin.UNKNOWN -> 7
    InstallOrigin.SYSTEM -> 8
}

internal fun sourceSubFilterSortOrder(sub: AppSourceSubFilter): Int = when (sub) {
    AppSourceSubFilter.PLAY_STORE -> 0
    AppSourceSubFilter.FDROID_OFFICIAL -> 1
    AppSourceSubFilter.IZZY_ON_DROID -> 2
    AppSourceSubFilter.FDROID_CUSTOM -> 3
    AppSourceSubFilter.GITHUB -> 4
    AppSourceSubFilter.GITLAB -> 5
    AppSourceSubFilter.CODEBERG -> 6
    AppSourceSubFilter.APKMIRROR -> 7
    AppSourceSubFilter.REVANCED -> 8
    AppSourceSubFilter.OEM_STORE -> 9
    AppSourceSubFilter.MANUAL_SIDELOAD -> 10
}

internal fun mapSourceNameToSubFilter(
    rawSource: String,
    fallbackToCustomFDroid: Boolean = false
): AppSourceSubFilter? {
    val normalized = rawSource.trim().lowercase(java.util.Locale.ROOT)
    if (normalized.isEmpty()) return null
    return when (normalized) {
        "play", "google play", "playstore", "play_store" -> AppSourceSubFilter.PLAY_STORE
        "apkmirror", "apkmirror.com" -> AppSourceSubFilter.APKMIRROR
        "fdroid", "f-droid" -> AppSourceSubFilter.FDROID_OFFICIAL
        "izzyondroid", "izzy" -> AppSourceSubFilter.IZZY_ON_DROID
        "customfdroid", "custom_fdroid", "custom f-droid" -> AppSourceSubFilter.FDROID_CUSTOM
        "github" -> AppSourceSubFilter.GITHUB
        "gitlab" -> AppSourceSubFilter.GITLAB
        "codeberg", "forgejo", "gitea" -> AppSourceSubFilter.CODEBERG
        "revanced", "vanced" -> AppSourceSubFilter.REVANCED
        "oem", "oem_store", "oem store" -> AppSourceSubFilter.OEM_STORE
        else -> if (fallbackToCustomFDroid && normalized !in setOf("sideload", "system", "manual", "unknown")) {
            AppSourceSubFilter.FDROID_CUSTOM
        } else {
            null
        }
    }
}

private fun InstallOrigin.toDefaultSubFilter(app: AppInstalled): AppSourceSubFilter = when (this) {
    InstallOrigin.PLAY_STORE -> AppSourceSubFilter.PLAY_STORE
    InstallOrigin.APKMIRROR -> AppSourceSubFilter.APKMIRROR
    InstallOrigin.FDROID -> {
        val isIzzy = app.installerPackageName.contains("izzy", ignoreCase = true) ||
            app.initiatingPackageName.contains("izzy", ignoreCase = true) ||
            app.originatingPackageName.contains("izzy", ignoreCase = true)
        if (isIzzy) AppSourceSubFilter.IZZY_ON_DROID else AppSourceSubFilter.FDROID_OFFICIAL
    }
    InstallOrigin.REVANCED -> AppSourceSubFilter.REVANCED
    InstallOrigin.OEM_STORE -> AppSourceSubFilter.OEM_STORE
    InstallOrigin.RESTORED,
    InstallOrigin.SIDELOAD,
    InstallOrigin.SYSTEM,
    InstallOrigin.UNKNOWN -> AppSourceSubFilter.MANUAL_SIDELOAD
}

internal fun shouldShowUpdatedViaPill(
    app: AppInstalled,
    resolvedSourceSubFilter: AppSourceSubFilter?,
    lastInstalledSourceName: String?
): Boolean {
    val clean = lastInstalledSourceName?.trim().orEmpty()
    if (clean.isEmpty()) return false
    val lastSub = mapSourceNameToSubFilter(clean, fallbackToCustomFDroid = true) ?: return false
    val originSub = app.installOrigin.toDefaultSubFilter(app)
    val effectiveSub = resolvedSourceSubFilter ?: originSub
    return lastSub != originSub && lastSub != effectiveSub
}

internal fun formatUpdatedViaSourceLabel(rawSourceName: String): String {
    val trimmed = rawSourceName.trim()
    return when (trimmed.lowercase(java.util.Locale.ROOT)) {
        "apkmirror", "apkmirror.com" -> "APKMirror"
        "play", "playstore", "play_store" -> "Google Play"
        "izzyondroid", "izzy" -> "IzzyOnDroid"
        "fdroid", "f-droid" -> "F-Droid"
        "customfdroid", "custom_fdroid" -> "Custom F-Droid"
        "github" -> "GitHub"
        "gitlab" -> "GitLab"
        "codeberg" -> "Codeberg"
        else -> trimmed
    }
}

internal fun resolveAppSourceSubFilter(
    app: AppInstalled,
    customBinding: com.apkup.data.repomapping.RepoBinding? = null,
    builtInBinding: com.apkup.data.repomapping.RepoBinding? = null,
    pinnedSourceKey: String? = null,
    lastInstalledSourceName: String? = null,
    manualOverrideSubFilter: AppSourceSubFilter? = null
): AppSourceSubFilter {
    // 0. Explicit user manual source badge/filter override
    if (manualOverrideSubFilter != null) {
        return manualOverrideSubFilter
    }
    // 1. User-configured custom repo binding or explicitly pinned update source
    if (customBinding != null) {
        return when {
            customBinding.isGitHub -> AppSourceSubFilter.GITHUB
            customBinding.isGitLab -> AppSourceSubFilter.GITLAB
            customBinding.isCodeberg -> AppSourceSubFilter.CODEBERG
            else -> AppSourceSubFilter.GITHUB
        }
    }
    val pinned = pinnedSourceKey?.trim().orEmpty()
    if (pinned.isNotEmpty()) {
        mapSourceNameToSubFilter(pinned)?.let { return it }
    }

    val lastSource = lastInstalledSourceName?.trim().orEmpty()

    // 2. Preserve genuine store installOrigin over lastInstalledSourceName (#42)
    when (app.installOrigin) {
        InstallOrigin.PLAY_STORE -> return AppSourceSubFilter.PLAY_STORE
        InstallOrigin.APKMIRROR -> return AppSourceSubFilter.APKMIRROR
        InstallOrigin.REVANCED -> return AppSourceSubFilter.REVANCED
        InstallOrigin.OEM_STORE -> return AppSourceSubFilter.OEM_STORE
        InstallOrigin.FDROID -> {
            val lastSub = mapSourceNameToSubFilter(lastSource, fallbackToCustomFDroid = true)
            if (lastSub == AppSourceSubFilter.FDROID_OFFICIAL ||
                lastSub == AppSourceSubFilter.IZZY_ON_DROID ||
                lastSub == AppSourceSubFilter.FDROID_CUSTOM
            ) {
                return lastSub
            }
            return app.installOrigin.toDefaultSubFilter(app)
        }
        InstallOrigin.RESTORED,
        InstallOrigin.SIDELOAD,
        InstallOrigin.SYSTEM,
        InstallOrigin.UNKNOWN -> Unit
    }

    // 3. Last update source actually installed via ApkUp (Standard, Shizuku, Root, or Browser-Fallback)
    if (lastSource.isNotEmpty()) {
        mapSourceNameToSubFilter(lastSource, fallbackToCustomFDroid = true)?.let { return it }
    }

    // 4. For genuine sideloaded apps, recognize curated built-in Git bindings (#43),
    // while never leaking Play Store / F-Droid / APKMirror / OEM / Restored / Unknown apps (#42).
    if (app.installOrigin == InstallOrigin.SIDELOAD && builtInBinding != null) {
        return when {
            builtInBinding.isGitHub -> AppSourceSubFilter.GITHUB
            builtInBinding.isGitLab -> AppSourceSubFilter.GITLAB
            builtInBinding.isCodeberg -> AppSourceSubFilter.CODEBERG
            else -> AppSourceSubFilter.GITHUB
        }
    }

    // 5. Fallback
    return AppSourceSubFilter.MANUAL_SIDELOAD
}

internal data class AppSourceFilterDistribution(
    val counts: Map<AppSourceSubFilter, Int>,
    val byPackage: Map<String, AppSourceSubFilter>
)

internal fun resolveAppSourceSubFilterForApp(
    app: AppInstalled,
    customBindings: Map<String, com.apkup.data.repomapping.RepoBinding> = emptyMap(),
    builtInBindings: Map<String, com.apkup.data.repomapping.RepoBinding> = emptyMap(),
    pinnedSources: Map<String, String> = emptyMap(),
    lastInstalledUpdateSources: Map<String, String> = emptyMap(),
    manualSourceOverrides: Map<String, String> = emptyMap()
): AppSourceSubFilter {
    val manualSub = manualSourceOverrides[app.packageName]?.let { raw ->
        AppSourceSubFilter.entries.firstOrNull { it.name == raw }
    }
    return resolveAppSourceSubFilter(
        app = app,
        customBinding = customBindings[app.packageName],
        builtInBinding = builtInBindings[app.packageName],
        pinnedSourceKey = pinnedSources[app.packageName],
        lastInstalledSourceName = lastInstalledUpdateSources[app.packageName],
        manualOverrideSubFilter = manualSub
    )
}

internal fun computeAppSourceSubFilterDistribution(
    apps: List<AppInstalled>,
    customBindings: Map<String, com.apkup.data.repomapping.RepoBinding> = emptyMap(),
    builtInBindings: Map<String, com.apkup.data.repomapping.RepoBinding> = emptyMap(),
    pinnedSources: Map<String, String> = emptyMap(),
    lastInstalledUpdateSources: Map<String, String> = emptyMap(),
    manualSourceOverrides: Map<String, String> = emptyMap()
): AppSourceFilterDistribution {
    val counts = mutableMapOf<AppSourceSubFilter, Int>()
    val byPkg = HashMap<String, AppSourceSubFilter>(apps.size)
    for (app in apps) {
        val sub = resolveAppSourceSubFilterForApp(
            app = app,
            customBindings = customBindings,
            builtInBindings = builtInBindings,
            pinnedSources = pinnedSources,
            lastInstalledUpdateSources = lastInstalledUpdateSources,
            manualSourceOverrides = manualSourceOverrides
        )
        byPkg[app.packageName] = sub
        counts[sub] = (counts[sub] ?: 0) + 1
    }
    return AppSourceFilterDistribution(counts = counts, byPackage = byPkg)
}

internal fun filterInstalledApps(
    apps: List<AppInstalled>,
    searchQuery: String,
    quickFilter: AppsQuickFilter,
    nowMillis: Long = System.currentTimeMillis(),
    mappedPackages: Set<String> = emptySet()
): List<AppInstalled> {
    val trimmedQuery = searchQuery.trim()
    val filteredByChip = when (quickFilter) {
        AppsQuickFilter.ALL -> apps
        AppsQuickFilter.USER_ONLY -> apps.filter { !it.isSystemApp }
        AppsQuickFilter.SYSTEM_ONLY -> apps.filter { it.isSystemApp }
        AppsQuickFilter.SIDELOAD_ONLY -> apps.filter { app ->
            !app.isSystemApp &&
                app.installOrigin != InstallOrigin.PLAY_STORE &&
                app.installOrigin != InstallOrigin.OEM_STORE && (
                    app.packageName in mappedPackages ||
                        app.installOrigin in setOf(
                            InstallOrigin.SIDELOAD,
                            InstallOrigin.FDROID,
                            InstallOrigin.APKMIRROR,
                            InstallOrigin.REVANCED
                        )
                )
        }
        AppsQuickFilter.IGNORED_ONLY -> apps.filter { it.ignored }
        AppsQuickFilter.RECENTLY_UPDATED -> {
            val cutoff = nowMillis - RECENTLY_UPDATED_WINDOW_MILLIS
            apps.filter { it.lastUpdateTime >= cutoff }
                .sortedByDescending { it.lastUpdateTime }
        }
        AppsQuickFilter.WATCHED -> apps.filter { it.isWatchedOnly }
    }
    if (trimmedQuery.isEmpty()) return filteredByChip
    return filteredByChip.filter { app ->
        app.name.contains(trimmedQuery, ignoreCase = true) ||
            app.packageName.contains(trimmedQuery, ignoreCase = true)
    }
}

internal fun filterInstalledApps(
    apps: List<AppInstalled>,
    searchQuery: String,
    filterState: AppsFilterState,
    customBindings: Map<String, com.apkup.data.repomapping.RepoBinding> = emptyMap(),
    builtInBindings: Map<String, com.apkup.data.repomapping.RepoBinding> = emptyMap(),
    pinnedSources: Map<String, String> = emptyMap(),
    lastInstalledUpdateSources: Map<String, String> = emptyMap(),
    manualSourceOverrides: Map<String, String> = emptyMap(),
    diskUsageByPackage: Map<String, com.apkup.util.AppDiskUsage> = emptyMap(),
    nowMillis: Long = System.currentTimeMillis()
): List<AppInstalled> {
    val trimmedQuery = searchQuery.trim()
    val recentCutoff = nowMillis - RECENTLY_UPDATED_WINDOW_MILLIS
    val filtered = apps.filter { app ->
        val matchesSource = if (filterState.selectedSources.isEmpty()) {
            true
        } else {
            val resolved = resolveAppSourceSubFilterForApp(
                app = app,
                customBindings = customBindings,
                builtInBindings = builtInBindings,
                pinnedSources = pinnedSources,
                lastInstalledUpdateSources = lastInstalledUpdateSources,
                manualSourceOverrides = manualSourceOverrides
            )
            resolved in filterState.selectedSources
        }
        if (!matchesSource) return@filter false

        val matchesFlags = filterState.selectedFlags.all { flag ->
            when (flag) {
                AppStatusFilter.WATCHED -> app.isWatchedOnly
                AppStatusFilter.RECENTLY_UPDATED -> app.lastUpdateTime >= recentCutoff
                AppStatusFilter.IGNORED -> app.ignored
            }
        }
        if (!matchesFlags) return@filter false

        if (trimmedQuery.isEmpty()) {
            true
        } else {
            app.name.contains(trimmedQuery, ignoreCase = true) ||
                app.packageName.contains(trimmedQuery, ignoreCase = true)
        }
    }
    return if (AppStatusFilter.RECENTLY_UPDATED in filterState.selectedFlags) {
        filtered.sortedByDescending { it.lastUpdateTime }
    } else {
        filtered
    }
}

internal fun filterAndSortInstalledApps(
    apps: List<AppInstalled>,
    searchQuery: String,
    filterState: AppsFilterState,
    sortOrder: AppsSortOrder = AppsSortOrder.NAME_ASC,
    customBindings: Map<String, com.apkup.data.repomapping.RepoBinding> = emptyMap(),
    builtInBindings: Map<String, com.apkup.data.repomapping.RepoBinding> = emptyMap(),
    pinnedSources: Map<String, String> = emptyMap(),
    lastInstalledUpdateSources: Map<String, String> = emptyMap(),
    manualSourceOverrides: Map<String, String> = emptyMap(),
    diskUsageByPackage: Map<String, com.apkup.util.AppDiskUsage> = emptyMap(),
    nowMillis: Long = System.currentTimeMillis()
): List<AppInstalled> {
    val filtered = filterInstalledApps(
        apps = apps,
        searchQuery = searchQuery,
        filterState = filterState,
        customBindings = customBindings,
        builtInBindings = builtInBindings,
        pinnedSources = pinnedSources,
        lastInstalledUpdateSources = lastInstalledUpdateSources,
        manualSourceOverrides = manualSourceOverrides,
        nowMillis = nowMillis
    )
    return when (sortOrder) {
        AppsSortOrder.NAME_ASC -> filtered.sortedWith(
            compareBy<AppInstalled> { it.name.trim().ifEmpty { it.packageName }.lowercase() }
                .thenBy { it.packageName.lowercase() }
        )
        AppsSortOrder.NAME_DESC -> filtered.sortedWith(
            compareByDescending<AppInstalled> { it.name.trim().ifEmpty { it.packageName }.lowercase() }
                .thenByDescending { it.packageName.lowercase() }
        )
        AppsSortOrder.SOURCE -> {
            val resolvedByPkg = filtered.associate { app ->
                app.packageName to resolveAppSourceSubFilterForApp(
                    app = app,
                    customBindings = customBindings,
                    builtInBindings = builtInBindings,
                    pinnedSources = pinnedSources,
                    lastInstalledUpdateSources = lastInstalledUpdateSources,
                    manualSourceOverrides = manualSourceOverrides
                )
            }
            filtered.sortedWith(
                compareBy<AppInstalled> {
                    sourceSubFilterSortOrder(resolvedByPkg[it.packageName] ?: AppSourceSubFilter.MANUAL_SIDELOAD)
                }
                    .thenBy { it.name.trim().ifEmpty { it.packageName }.lowercase() }
                    .thenBy { it.packageName.lowercase() }
            )
        }
        AppsSortOrder.LAST_UPDATED -> filtered.sortedWith(
            compareByDescending<AppInstalled> { it.lastUpdateTime }
                .thenBy { it.name.trim().ifEmpty { it.packageName }.lowercase() }
        )
        AppsSortOrder.DISK_SIZE -> filtered.sortedWith(
            compareBy<AppInstalled> { it.isWatchedOnly || diskUsageByPackage[it.packageName] == null }
                .thenByDescending { if (it.isWatchedOnly) -1L else diskUsageByPackage[it.packageName]?.totalBytes ?: -1L }
                .thenBy { it.name.trim().ifEmpty { it.packageName }.lowercase() }
                .thenBy { it.packageName.lowercase() }
        )
    }
}

internal fun filterAndSortInstalledApps(
    apps: List<AppInstalled>,
    searchQuery: String,
    quickFilter: AppsQuickFilter,
    sortOrder: AppsSortOrder = AppsSortOrder.NAME_ASC,
    diskUsageByPackage: Map<String, com.apkup.util.AppDiskUsage> = emptyMap(),
    nowMillis: Long = System.currentTimeMillis(),
    mappedPackages: Set<String> = emptySet()
): List<AppInstalled> {
    val filtered = filterInstalledApps(
        apps = apps,
        searchQuery = searchQuery,
        quickFilter = quickFilter,
        nowMillis = nowMillis,
        mappedPackages = mappedPackages
    )
    return when (sortOrder) {
        AppsSortOrder.NAME_ASC -> filtered.sortedWith(
            compareBy<AppInstalled> { it.name.trim().ifEmpty { it.packageName }.lowercase() }
                .thenBy { it.packageName.lowercase() }
        )
        AppsSortOrder.NAME_DESC -> filtered.sortedWith(
            compareByDescending<AppInstalled> { it.name.trim().ifEmpty { it.packageName }.lowercase() }
                .thenByDescending { it.packageName.lowercase() }
        )
        AppsSortOrder.SOURCE -> filtered.sortedWith(
            compareBy<AppInstalled> { sourceSubFilterSortOrder(resolveAppSourceSubFilter(it)) }
                .thenBy { it.name.trim().ifEmpty { it.packageName }.lowercase() }
                .thenBy { it.packageName.lowercase() }
        )
        AppsSortOrder.LAST_UPDATED -> filtered.sortedWith(
            compareByDescending<AppInstalled> { it.lastUpdateTime }
                .thenBy { it.name.trim().ifEmpty { it.packageName }.lowercase() }
        )
        AppsSortOrder.DISK_SIZE -> filtered.sortedWith(
            compareBy<AppInstalled> { it.isWatchedOnly || diskUsageByPackage[it.packageName] == null }
                .thenByDescending { if (it.isWatchedOnly) -1L else diskUsageByPackage[it.packageName]?.totalBytes ?: -1L }
                .thenBy { it.name.trim().ifEmpty { it.packageName }.lowercase() }
                .thenBy { it.packageName.lowercase() }
        )
    }
}

internal fun AppUpdate.toCachedDto(includeAlternatives: Boolean = true): CachedAppUpdateDto {
    val urlLink = link as? Link.Url
    return CachedAppUpdateDto(
        name = name,
        packageName = packageName,
        version = version,
        oldVersion = oldVersion,
        versionCode = versionCode,
        oldVersionCode = oldVersionCode,
        sourceName = source.name,
        linkUrl = urlLink?.link.orEmpty(),
        linkSize = urlLink?.size ?: 0L,
        expectedSha256 = urlLink?.expectedSha256,
        isPlayLink = link is Link.Play || source == PlaySource,
        offerType = offerType,
        whatsNew = whatsNew,
        totalSize = totalSize,
        updatedOn = updatedOn,
        installerPackageName = installerPackageName,
        installOriginName = installOrigin.name,
        alternatives = if (includeAlternatives) {
            alternativeUpdates.map { it.toCachedDto(includeAlternatives = false) }
        } else {
            emptyList()
        },
        canUninstall = canUninstall,
        hasLauncherIntent = hasLauncherIntent
    )
}

@Suppress("SENSELESS_COMPARISON")
internal fun CachedAppUpdateDto.toAppUpdate(
    playFilesProvider: (packageName: String, versionCode: Long, offerType: Int) -> List<AppFile>
): AppUpdate {
    val safeSourceName = sourceName.orEmpty()
    val safePackageName = packageName.orEmpty()
    val safeLinkUrl = linkUrl.orEmpty()
    val resolvedSource = when (safeSourceName) {
        PlaySource.name -> PlaySource
        IzzyOnDroidSource.name -> IzzyOnDroidSource
        FDroidSource.name -> FDroidSource
        GitHubSource.name -> GitHubSource
        GitLabSource.name -> GitLabSource
        CodebergSource.name -> CodebergSource
        CustomFDroidSource.name -> CustomFDroidSource
        ApkMirrorSource.name, "" -> ApkMirrorSource
        else -> Source(safeSourceName, R.drawable.ic_izzy)
    }
    val resolvedLink = when {
        isPlayLink || resolvedSource == PlaySource -> Link.Play {
            playFilesProvider(safePackageName, versionCode, offerType)
        }
        safeLinkUrl.isNotBlank() -> Link.Url(safeLinkUrl, linkSize, expectedSha256)
        else -> Link.Empty
    }
    val resolvedOrigin = runCatching { InstallOrigin.valueOf(installOriginName.orEmpty()) }
        .getOrDefault(InstallOrigin.SYSTEM)

    return AppUpdate(
        name = name.orEmpty(),
        packageName = safePackageName,
        version = version.orEmpty(),
        oldVersion = oldVersion.orEmpty(),
        versionCode = versionCode,
        oldVersionCode = oldVersionCode,
        source = resolvedSource,
        link = resolvedLink,
        whatsNew = whatsNew.orEmpty(),
        totalSize = totalSize,
        updatedOn = updatedOn.orEmpty(),
        offerType = offerType,
        installOrigin = resolvedOrigin,
        installerPackageName = installerPackageName.orEmpty(),
        alternativeUpdates = alternatives.orEmpty().map { it.toAppUpdate(playFilesProvider) },
        canUninstall = canUninstall,
        hasLauncherIntent = hasLauncherIntent
    )
}
