package com.apkup.prefs

import com.apkup.data.fdroid.FDroidRepoConfig
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.ui.CachedUpdateSnapshot
import com.apkup.data.ui.CustomFDroidRepo
import com.apkup.data.ui.IgnoredVersionEntry
import com.apkup.data.ui.InstallOrigin
import com.apkup.data.ui.isPersistableStoreOrigin
import com.apkup.data.ui.UpdateHistoryEntry
import com.apkup.data.ui.WatchedAppEntry
import com.apkup.util.ApkIntegrityVerifier
import com.apkup.util.SolarScheduleCalculator
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.reflect.Type
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

data class StoredPlaySession(
    val gsfId: String = "",
    val deviceConfigToken: String = "",
    val checkinConsistencyToken: String = "",
    val localeTag: String = "",
    val mintedAtMillis: Long = 0L
)

class PrefSlot<T>(
    private val getter: () -> T,
    private val setter: (T) -> Unit
) {
    fun get(): T = getter()
    fun put(value: T) = setter(value)
}

class Prefs(
    private val backend: PrefsBackend = InMemoryPrefsBackend(),
    private val gson: Gson = Gson()
) {
    private val lock = Any()

    @Volatile
    private var legacyCustomFDroidReposMigrated: Boolean = false

    private inner class LazyStateFlow<T>(initializer: () -> T) {
        private val mutableFlowDelegate = lazy(lock) { MutableStateFlow(initializer()) }
        private val readOnlyFlowDelegate = lazy(lock) { mutableFlowDelegate.value.asStateFlow() }

        val flow: StateFlow<T>
            get() = readOnlyFlowDelegate.value

        fun updateIfInitialized(value: T) {
            if (mutableFlowDelegate.isInitialized()) {
                mutableFlowDelegate.value.value = value
            }
        }
    }

    @Volatile
    private var cachedCustomFDroidRepos: List<CustomFDroidRepo>? = null
    @Volatile
    private var cachedWatchedApps: List<WatchedAppEntry>? = null
    @Volatile
    private var cachedIncompatibleRepoSignatures: Map<String, String>? = null
    @Volatile
    private var cachedFDroidRepos: List<FDroidRepoConfig>? = null
    @Volatile
    private var cachedCustomRepoBindings: Map<String, RepoBinding>? = null
    @Volatile
    private var cachedSourcePriorityOrder: List<String>? = null
    @Volatile
    private var cachedPinnedAppSources: Map<String, String>? = null
    @Volatile
    private var cachedManualAppSourceOverrides: Map<String, String>? = null
    @Volatile
    private var cachedAllowedPreReleaseChannels: Set<String>? = null
    @Volatile
    private var cachedAppPreReleaseOverrides: Map<String, String>? = null
    @Volatile
    private var cachedIncompatibleVersionKeySet: Set<String>? = null
    @Volatile
    private var cachedPendingExternalUpdates: Map<String, com.apkup.util.ExternalUpdateTracker.PendingExternalUpdate>? = null

    private fun <T> cachedSlot(
        readBackend: () -> T,
        writeBackend: (T) -> Unit,
        onCacheWrite: (() -> Unit)? = null,
        onChanged: ((T) -> Unit)? = null
    ): PrefSlot<T> {
        val cachedRef = AtomicReference<Any?>(UNSET_CACHE)
        return PrefSlot(
            getter = {
                val cached = cachedRef.get()
                if (cached !== UNSET_CACHE) {
                    @Suppress("UNCHECKED_CAST")
                    cached as T
                } else {
                    synchronized(lock) {
                        val recheck = cachedRef.get()
                        if (recheck !== UNSET_CACHE) {
                            @Suppress("UNCHECKED_CAST")
                            recheck as T
                        } else {
                            val loaded = readBackend()
                            cachedRef.set(loaded)
                            loaded
                        }
                    }
                }
            },
            setter = { value ->
                synchronized(lock) {
                    writeBackend(value)
                    onCacheWrite?.invoke()
                    cachedRef.set(value)
                    onChanged?.invoke(value)
                }
            }
        )
    }

    private fun booleanSlot(
        key: String,
        defValue: Boolean,
        onChanged: ((Boolean) -> Unit)? = null
    ): PrefSlot<Boolean> = cachedSlot(
        readBackend = { backend.getBoolean(key, defValue) },
        writeBackend = { value -> backend.putBoolean(key, value) },
        onChanged = onChanged
    )

    private fun intSlot(
        key: String,
        defValue: Int,
        onChanged: ((Int) -> Unit)? = null
    ): PrefSlot<Int> = cachedSlot(
        readBackend = { backend.getInt(key, defValue) },
        writeBackend = { value -> backend.putInt(key, value) },
        onChanged = onChanged
    )

    private fun longSlot(
        key: String,
        defValue: Long,
        onChanged: ((Long) -> Unit)? = null
    ): PrefSlot<Long> = cachedSlot(
        readBackend = { backend.getLong(key, defValue) },
        writeBackend = { value -> backend.putLong(key, value) },
        onChanged = onChanged
    )

    private fun stringSlot(
        key: String,
        defValue: String,
        onChanged: ((String) -> Unit)? = null
    ): PrefSlot<String> = cachedSlot(
        readBackend = { backend.getString(key, defValue) ?: defValue },
        writeBackend = { value -> backend.putString(key, value) },
        onChanged = onChanged
    )

    private fun <T> jsonSlot(
        key: String,
        type: Type,
        defProvider: () -> T,
        onCacheWrite: (() -> Unit)? = null,
        onChanged: ((T) -> Unit)? = null
    ): PrefSlot<T> = cachedSlot(
        readBackend = {
            val raw = backend.getString(key, null)
            if (raw.isNullOrBlank()) {
                defProvider()
            } else {
                runCatching {
                    @Suppress("UNCHECKED_CAST")
                    (gson.fromJson<T>(raw, type) ?: defProvider())
                }.getOrElse {
                    val fallback = defProvider()
                    runCatching { backend.putString(key, gson.toJson(fallback, type)) }
                    fallback
                }
            }
        },
        writeBackend = { value ->
            backend.putString(key, gson.toJson(value, type))
        },
        onCacheWrite = onCacheWrite,
        onChanged = onChanged
    )

    val ignoredApps: PrefSlot<List<String>> = jsonSlot(
        key = "ignoredApps",
        type = object : TypeToken<List<String>>() {}.type,
        defProvider = { emptyList() },
        onChanged = { _ignoredAppsFlow.updateIfInitialized(it) }
    )
    private val _ignoredAppsFlow = LazyStateFlow { ignoredApps.get() }
    val ignoredAppsFlow: StateFlow<List<String>>
        get() = _ignoredAppsFlow.flow

    val showSystemApps: PrefSlot<Boolean> = booleanSlot(
        key = "showSystemApps",
        defValue = false,
        onChanged = { _showSystemAppsFlow.updateIfInitialized(it) }
    )
    private val _showSystemAppsFlow = LazyStateFlow { showSystemApps.get() }
    val showSystemAppsFlow: StateFlow<Boolean>
        get() = _showSystemAppsFlow.flow

    fun setShowSystemApps(show: Boolean) {
        showSystemApps.put(show)
    }

    val hasSeenInstallPermissionPrompt: PrefSlot<Boolean> =
        booleanSlot("hasSeenInstallPermissionPrompt", defValue = false)

    val hasRequestedNotificationPermission: PrefSlot<Boolean> =
        booleanSlot("hasRequestedNotificationPermission", defValue = false)

    val hasCompletedOnboarding: PrefSlot<Boolean> = booleanSlot(
        key = "hasCompletedOnboarding",
        defValue = false,
        onChanged = { _hasCompletedOnboardingFlow.updateIfInitialized(it) }
    )
    private val _hasCompletedOnboardingFlow = LazyStateFlow { hasCompletedOnboarding.get() }
    val hasCompletedOnboardingFlow: StateFlow<Boolean>
        get() = _hasCompletedOnboardingFlow.flow

    val ignoredVersions: PrefSlot<List<Int>> = jsonSlot(
        key = "ignoredVersions",
        type = object : TypeToken<List<Int>>() {}.type,
        defProvider = { emptyList() }
    )

    val ignoredVersionEntries: PrefSlot<List<IgnoredVersionEntry>> = jsonSlot(
        key = "ignoredVersionEntries",
        type = object : TypeToken<List<IgnoredVersionEntry>>() {}.type,
        defProvider = { emptyList() },
        onChanged = { _ignoredVersionEntriesFlow.updateIfInitialized(it) }
    )
    private val _ignoredVersionEntriesFlow = LazyStateFlow { ignoredVersionEntries.get() }
    val ignoredVersionEntriesFlow: StateFlow<List<IgnoredVersionEntry>>
        get() = _ignoredVersionEntriesFlow.flow

    val ignoreAppsFilterActive: PrefSlot<Boolean> = booleanSlot("ignoreAppsFilterActive", defValue = true)
    val ignoreVersionsFilterActive: PrefSlot<Boolean> = booleanSlot("ignoreVersionsFilterActive", defValue = true)

    val snoozedUpdates: PrefSlot<List<com.apkup.data.ui.SnoozedUpdateEntry>> = jsonSlot(
        key = "snoozedUpdates",
        type = object : TypeToken<List<com.apkup.data.ui.SnoozedUpdateEntry>>() {}.type,
        defProvider = { emptyList() },
        onChanged = { _snoozedUpdatesFlow.updateIfInitialized(it) }
    )
    private val _snoozedUpdatesFlow = LazyStateFlow { readSnoozedUpdatesSafe() }
    val snoozedUpdatesFlow: StateFlow<List<com.apkup.data.ui.SnoozedUpdateEntry>>
        get() = _snoozedUpdatesFlow.flow
    val appsViewMode: PrefSlot<String> = stringSlot("appsViewMode", defValue = "list")
    val appsGridColumns: PrefSlot<Int> = intSlot("appsGridColumns", defValue = 2)
    val appsSortOrder: PrefSlot<String> = stringSlot("appsSortOrder", defValue = "NAME_ASC")
    val updatesSortOrder: PrefSlot<String> = stringSlot("updatesSortOrder", defValue = "NAME_ASC")
    val appLanguageTag: PrefSlot<String> = stringSlot("appLanguageTag", defValue = "")

    val useApkMirror: PrefSlot<Boolean> = booleanSlot("useApkMirror", defValue = true)
    val directApkMirrorDownloads: PrefSlot<Boolean> = booleanSlot("directApkMirrorDownloads", defValue = true)
    val apkMirrorCustomApiUser: PrefSlot<String> = stringSlot("apkMirrorCustomApiUser", defValue = "")
    val apkMirrorCustomApiKey: PrefSlot<String> = stringSlot("apkMirrorCustomApiKey", defValue = "")

    val usePlay: PrefSlot<Boolean> = booleanSlot("usePlay", defValue = true)
    val playStoreRegion: PrefSlot<String> = stringSlot("playStoreRegion", defValue = "")
    val useIzzyOnDroid: PrefSlot<Boolean> = booleanSlot("useIzzyOnDroid", defValue = true)
    val useGitHub: PrefSlot<Boolean> = booleanSlot("useGitHub", defValue = true)
    val useGitLab: PrefSlot<Boolean> = booleanSlot("useGitLab", defValue = true)
    val useCodeberg: PrefSlot<Boolean> = booleanSlot("useCodeberg", defValue = true)
    val useCustomFDroidRepos: PrefSlot<Boolean> = booleanSlot("useCustomFDroidRepos", defValue = true)

    val customFDroidRepos: PrefSlot<List<CustomFDroidRepo>> = jsonSlot(
        key = "customFDroidRepos",
        type = object : TypeToken<List<CustomFDroidRepo>>() {}.type,
        defProvider = { emptyList() },
        onCacheWrite = { cachedCustomFDroidRepos = null },
        onChanged = { _customFDroidReposFlow.updateIfInitialized(it) }
    )
    private val _customFDroidReposFlow = LazyStateFlow { readCustomFDroidReposSafe() }
    val customFDroidReposFlow: StateFlow<List<CustomFDroidRepo>>
        get() = _customFDroidReposFlow.flow

    val watchedApps: PrefSlot<List<WatchedAppEntry>> = jsonSlot(
        key = "watchedApps",
        type = object : TypeToken<List<WatchedAppEntry>>() {}.type,
        defProvider = { emptyList() },
        onCacheWrite = { cachedWatchedApps = null },
        onChanged = { _watchedAppsFlow.updateIfInitialized(it) }
    )
    private val _watchedAppsFlow = LazyStateFlow { readWatchedAppsSafe() }
    val watchedAppsFlow: StateFlow<List<WatchedAppEntry>>
        get() = _watchedAppsFlow.flow

    val incompatibleRepoSignatures: PrefSlot<Map<String, String>> = jsonSlot(
        key = "incompatibleRepoSignatures",
        type = object : TypeToken<Map<String, String>>() {}.type,
        defProvider = { emptyMap() },
        onCacheWrite = { cachedIncompatibleRepoSignatures = null }
    )

    val incompatibleRepoSignaturesMigrationV1Done: PrefSlot<Boolean> = booleanSlot(
        key = "incompatibleRepoSignaturesMigrationV1Done",
        defValue = false
    )

    @Volatile
    private var incompatibleRepoSignaturesMigrationChecked: Boolean = false

    val fdroidRepos: PrefSlot<List<FDroidRepoConfig>> = jsonSlot(
        key = "fdroidRepos",
        type = object : TypeToken<List<FDroidRepoConfig>>() {}.type,
        defProvider = { FDroidRepoConfig.defaultPresets() },
        onCacheWrite = { cachedFDroidRepos = null },
        onChanged = { _fdroidReposFlow.updateIfInitialized(it) }
    )
    private val _fdroidReposFlow = LazyStateFlow { readFDroidReposSafe() }
    val fdroidReposFlow: StateFlow<List<FDroidRepoConfig>>
        get() = _fdroidReposFlow.flow

    val fdroidRepoTimestamps: PrefSlot<Map<String, Long>> = jsonSlot(
        key = "fdroidRepoTimestamps",
        type = object : TypeToken<Map<String, Long>>() {}.type,
        defProvider = { emptyMap() }
    )

    val githubToken: PrefSlot<String> = stringSlot(
        "githubToken",
        defValue = "",
        onChanged = { _githubTokenFlow.updateIfInitialized(it) }
    )
    private val _githubTokenFlow = LazyStateFlow { githubToken.get() }
    val githubTokenFlow: StateFlow<String>
        get() = _githubTokenFlow.flow

    val gitlabToken: PrefSlot<String> = stringSlot(
        "gitlabToken",
        defValue = "",
        onChanged = { _gitlabTokenFlow.updateIfInitialized(it) }
    )
    private val _gitlabTokenFlow = LazyStateFlow { gitlabToken.get() }
    val gitlabTokenFlow: StateFlow<String>
        get() = _gitlabTokenFlow.flow

    val codebergToken: PrefSlot<String> = stringSlot(
        "codebergToken",
        defValue = "",
        onChanged = { _codebergTokenFlow.updateIfInitialized(it) }
    )
    private val _codebergTokenFlow = LazyStateFlow { codebergToken.get() }
    val codebergTokenFlow: StateFlow<String>
        get() = _codebergTokenFlow.flow

    val selfUpdateReleasesEtag: PrefSlot<String> = stringSlot("selfUpdateReleasesEtag", defValue = "")

    val pendingExternalUpdates: PrefSlot<Map<String, com.apkup.util.ExternalUpdateTracker.PendingExternalUpdate>> = jsonSlot(
        key = "pendingExternalUpdates",
        type = object : TypeToken<Map<String, com.apkup.util.ExternalUpdateTracker.PendingExternalUpdate>>() {}.type,
        defProvider = { emptyMap() },
        onCacheWrite = { cachedPendingExternalUpdates = null }
    )

    val lastInstalledUpdateSources: PrefSlot<Map<String, String>> = jsonSlot(
        key = "lastInstalledUpdateSources",
        type = object : TypeToken<Map<String, String>>() {}.type,
        defProvider = { emptyMap() },
        onChanged = { _lastInstalledUpdateSourcesFlow.updateIfInitialized(it) }
    )
    private val _lastInstalledUpdateSourcesFlow = LazyStateFlow { readLastInstalledUpdateSourcesSafe() }
    val lastInstalledUpdateSourcesFlow: StateFlow<Map<String, String>>
        get() = _lastInstalledUpdateSourcesFlow.flow

    val originalInstallOrigins: PrefSlot<Map<String, String>> = jsonSlot(
        key = "originalInstallOrigins",
        type = object : TypeToken<Map<String, String>>() {}.type,
        defProvider = { emptyMap() },
        onChanged = { _originalInstallOriginsFlow.updateIfInitialized(it) }
    )
    private val _originalInstallOriginsFlow = LazyStateFlow { readOriginalInstallOriginsSafe() }
    val originalInstallOriginsFlow: StateFlow<Map<String, String>>
        get() = _originalInstallOriginsFlow.flow

    val customRepoBindings: PrefSlot<Map<String, RepoBinding>> = jsonSlot(
        key = "customRepoBindings",
        type = object : TypeToken<Map<String, RepoBinding>>() {}.type,
        defProvider = { emptyMap() },
        onCacheWrite = { cachedCustomRepoBindings = null },
        onChanged = { _customRepoBindingsFlow.updateIfInitialized(it) }
    )
    private val _customRepoBindingsFlow = LazyStateFlow { customRepoBindings.get() }
    val customRepoBindingsFlow: StateFlow<Map<String, RepoBinding>>
        get() = _customRepoBindingsFlow.flow

    val sourcePriorityOrder: PrefSlot<List<String>> = jsonSlot(
        key = "sourcePriorityOrder",
        type = object : TypeToken<List<String>>() {}.type,
        defProvider = { com.apkup.data.ui.SourcePriorityKeys.DEFAULT_ORDER },
        onCacheWrite = { cachedSourcePriorityOrder = null },
        onChanged = { _sourcePriorityOrderFlow.updateIfInitialized(com.apkup.data.ui.SourcePriorityKeys.normalizeOrder(it)) }
    )
    private val _sourcePriorityOrderFlow = LazyStateFlow { readSourcePriorityOrderSafe() }
    val sourcePriorityOrderFlow: StateFlow<List<String>>
        get() = _sourcePriorityOrderFlow.flow

    val pinnedAppSources: PrefSlot<Map<String, String>> = jsonSlot(
        key = "pinnedAppSources",
        type = object : TypeToken<Map<String, String>>() {}.type,
        defProvider = { emptyMap() },
        onCacheWrite = { cachedPinnedAppSources = null },
        onChanged = { _pinnedAppSourcesFlow.updateIfInitialized(it) }
    )
    private val _pinnedAppSourcesFlow = LazyStateFlow { readPinnedAppSourcesSafe() }
    val pinnedAppSourcesFlow: StateFlow<Map<String, String>>
        get() = _pinnedAppSourcesFlow.flow

    val manualAppSourceOverrides: PrefSlot<Map<String, String>> = jsonSlot(
        key = "manualAppSourceOverrides",
        type = object : TypeToken<Map<String, String>>() {}.type,
        defProvider = { emptyMap() },
        onCacheWrite = { cachedManualAppSourceOverrides = null },
        onChanged = { _manualAppSourceOverridesFlow.updateIfInitialized(it) }
    )
    private val _manualAppSourceOverridesFlow = LazyStateFlow { readManualAppSourceOverridesSafe() }
    val manualAppSourceOverridesFlow: StateFlow<Map<String, String>>
        get() = _manualAppSourceOverridesFlow.flow

    val includePreReleasesGlobal: PrefSlot<Boolean> = booleanSlot("includePreReleasesGlobal", defValue = false)
    val includeSelfUpdatePreReleases: PrefSlot<Boolean> =
        booleanSlot("includeSelfUpdatePreReleases", defValue = false)

    val preReleaseChannels: PrefSlot<List<String>> = jsonSlot(
        key = "preReleaseChannels",
        type = object : TypeToken<List<String>>() {}.type,
        defProvider = { com.apkup.data.repomapping.ReleaseAssetFilter.PreReleaseChannel.DEFAULT.toList() },
        onCacheWrite = { cachedAllowedPreReleaseChannels = null }
    )

    val appPreReleaseOverrides: PrefSlot<Map<String, String>> = jsonSlot(
        key = "appPreReleaseOverrides",
        type = object : TypeToken<Map<String, String>>() {}.type,
        defProvider = { emptyMap() },
        onCacheWrite = { cachedAppPreReleaseOverrides = null },
        onChanged = { _appPreReleaseOverridesFlow.updateIfInitialized(it) }
    )
    private val _appPreReleaseOverridesFlow = LazyStateFlow { readAppPreReleaseOverridesSafe() }
    val appPreReleaseOverridesFlow: StateFlow<Map<String, String>>
        get() = _appPreReleaseOverridesFlow.flow

    val autoUpdateWindowEnabled: PrefSlot<Boolean> = booleanSlot("autoUpdateWindowEnabled", defValue = false)
    val autoUpdateWindowMode: PrefSlot<String> = stringSlot(
        "autoUpdateWindowMode",
        defValue = com.apkup.data.ui.UpdateWindowMode.QUIET_PAUSE
    )
    val autoUpdateWindowStartMinutes: PrefSlot<Int> = intSlot("autoUpdateWindowStartMinutes", defValue = 22 * 60)
    val autoUpdateWindowEndMinutes: PrefSlot<Int> = intSlot("autoUpdateWindowEndMinutes", defValue = 7 * 60)

    val enableRollbackBackups: PrefSlot<Boolean> = booleanSlot("enableRollbackBackups", defValue = true)
    val rollbackMaxBudgetMb: PrefSlot<Int> = intSlot(
        "rollbackMaxBudgetMb",
        defValue = com.apkup.util.RollbackBackupManager.DEFAULT_MAX_BUDGET_MB
    )
    val rollbackMaxAgeDays: PrefSlot<Int> = intSlot(
        "rollbackMaxAgeDays",
        defValue = com.apkup.util.RollbackBackupManager.DEFAULT_MAX_AGE_DAYS
    )

    val incompatibleVersionKeys: PrefSlot<List<String>> = jsonSlot(
        key = "incompatibleVersionKeys",
        type = object : TypeToken<List<String>>() {}.type,
        defProvider = { emptyList() },
        onCacheWrite = { cachedIncompatibleVersionKeySet = null }
    )

    val enableBackgroundChecks: PrefSlot<Boolean> = booleanSlot("enableAlarm", defValue = true)
    val backgroundCheckIntervalHours: PrefSlot<Int> = intSlot("backgroundCheckIntervalHours", defValue = 24)
    val theme: PrefSlot<Int> = intSlot("theme", defValue = 1)
    val a11yThemeSubMode: PrefSlot<Int> = intSlot("a11yThemeSubMode", defValue = SolarScheduleCalculator.SUBMODE_AUTO_SUN)
    val a11ySunriseMinutes: PrefSlot<Int> = intSlot("a11ySunriseMinutes", defValue = SolarScheduleCalculator.UNSET_MINUTES)
    val a11ySunsetMinutes: PrefSlot<Int> = intSlot("a11ySunsetMinutes", defValue = SolarScheduleCalculator.UNSET_MINUTES)
    val a11yAccessibleUi: PrefSlot<Boolean> = booleanSlot("a11yAccessibleUi", defValue = true)
    val dynamicColor: PrefSlot<Boolean> = booleanSlot("dynamicColor", defValue = false)

    val playAuthData: PrefSlot<StoredPlaySession> = jsonSlot(
        key = "playAuthData",
        type = object : TypeToken<StoredPlaySession>() {}.type,
        defProvider = { StoredPlaySession() }
    )
    val lastPlayCheck: PrefSlot<Long> = longSlot("lastPlayCheck", defValue = 0L)

    val useShizukuInstaller: PrefSlot<Boolean> = booleanSlot("useShizukuInstaller", defValue = false)
    val useRootInstaller: PrefSlot<Boolean> = booleanSlot("useRootInstaller", defValue = false)
    val customDownloadFolderUri: PrefSlot<String> = stringSlot("customDownloadFolderUri", defValue = "")
    val autoInstallUpdates: PrefSlot<Boolean> = booleanSlot("autoInstallUpdates", defValue = false)
    val autoInstallWifiOnly: PrefSlot<Boolean> = booleanSlot("autoInstallWifiOnly", defValue = true)
    val autoInstallChargingOnly: PrefSlot<Boolean> = booleanSlot("autoInstallChargingOnly", defValue = true)
    val autoUpdateDeferMode: PrefSlot<String> = stringSlot(
        "autoUpdateDeferMode",
        defValue = com.apkup.data.ui.AutoUpdateDeferMode.OFF
    )
    val downloadWifiOnly: PrefSlot<Boolean> = booleanSlot("downloadWifiOnly", defValue = false)
    val downloadChargingOnly: PrefSlot<Boolean> = booleanSlot("downloadChargingOnly", defValue = false)
    val backgroundCheckWifiOnly: PrefSlot<Boolean> = booleanSlot("backgroundCheckWifiOnly", defValue = false)

    val lastSeenVersionCode: PrefSlot<Long> = longSlot("last_seen_version_code", defValue = 0L)
    val firstLaunchTimestampMillis: PrefSlot<Long> = longSlot("first_launch_timestamp_millis", defValue = 0L)
    val successfulUpdatesCount: PrefSlot<Int> = intSlot("successful_updates_count", defValue = 0)
    val supportPromptDismissedPermanently: PrefSlot<Boolean> = booleanSlot("support_prompt_dismissed_permanently", defValue = false)
    val supportPromptSnoozedUntilMillis: PrefSlot<Long> = longSlot("support_prompt_snoozed_until_millis", defValue = 0L)

    // External AI agent & automation integration flags (all disabled by default, never imported from backups)
    val agentAutomationMasterEnabled: PrefSlot<Boolean> = booleanSlot("agentAutomationMasterEnabled", defValue = false)
    val broadcastAutomationEnabled: PrefSlot<Boolean> = booleanSlot("broadcastAutomationEnabled", defValue = false)
    val agentAutomationReadCheckEnabled: PrefSlot<Boolean> = booleanSlot("agentAutomationReadCheckEnabled", defValue = false)
    val agentAutomationInteractiveAskEnabled: PrefSlot<Boolean> = booleanSlot("agentAutomationInteractiveAskEnabled", defValue = false)
    val agentAutomationInstallOnCommandEnabled: PrefSlot<Boolean> = booleanSlot("agentAutomationInstallOnCommandEnabled", defValue = false)

    val cachedUpdateSnapshot: PrefSlot<CachedUpdateSnapshot> = jsonSlot(
        key = "cachedUpdateSnapshot",
        type = object : TypeToken<CachedUpdateSnapshot>() {}.type,
        defProvider = { CachedUpdateSnapshot() }
    )

    private val updateHistoryEntries: PrefSlot<List<UpdateHistoryEntry>> = jsonSlot(
        key = "updateHistoryEntries",
        type = object : TypeToken<List<UpdateHistoryEntry>>() {}.type,
        defProvider = { emptyList() }
    )
    private val _updateHistoryFlow = LazyStateFlow { readUpdateHistorySafe() }
    val updateHistoryFlow: StateFlow<List<UpdateHistoryEntry>>
        get() = _updateHistoryFlow.flow

    /**
     * Preloads frequently accessed first-frame preferences into in-memory slot & backend caches.
     * Intended to run on [kotlinx.coroutines.Dispatchers.IO] during cold start.
     */
    fun prewarmCachedValues() {
        runCatching { theme.get() }
        runCatching { dynamicColor.get() }
        runCatching { a11yThemeSubMode.get() }
        runCatching { a11ySunriseMinutes.get() }
        runCatching { a11ySunsetMinutes.get() }
        runCatching { a11yAccessibleUi.get() }
        runCatching { appsGridColumns.get() }
        runCatching { hasCompletedOnboarding.get() }
        runCatching { showSystemApps.get() }
        runCatching { appsViewMode.get() }
        runCatching { appsSortOrder.get() }
        runCatching { updatesSortOrder.get() }
        runCatching { useShizukuInstaller.get() }
        runCatching { useRootInstaller.get() }
    }

    companion object {
        const val MAX_UPDATE_HISTORY_ENTRIES = 50
        const val MAX_PERSISTED_UPDATE_FAILURES = 25
        const val UPDATE_FAILURE_RETENTION_MS = 7L * 24L * 60L * 60L * 1_000L
        internal const val KEY_PERSISTED_UPDATE_FAILURES = "persistedUpdateFailures"
        private const val DEDUP_WINDOW_MILLIS = 5L * 60L * 1_000L
        private val UNSET_CACHE = Any()
    }

    fun addIgnoredApp(packageName: String) = synchronized(lock) {
        if (packageName.isBlank()) return@synchronized
        val updated = (ignoredApps.get() + packageName).distinct()
        ignoredApps.put(updated)
    }

    fun removeIgnoredApp(packageName: String) = synchronized(lock) {
        val updated = ignoredApps.get().filterNot { it == packageName }
        ignoredApps.put(updated)
    }

    fun toggleIgnoredApp(packageName: String): Boolean = synchronized(lock) {
        val current = ignoredApps.get()
        val nowIgnored = if (packageName in current) {
            ignoredApps.put(current.filterNot { it == packageName })
            false
        } else {
            ignoredApps.put((current + packageName).distinct())
            true
        }
        nowIgnored
    }

    fun setIgnoredApps(packageNames: Collection<String>, ignored: Boolean): Int = synchronized(lock) {
        val normalized = packageNames.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        if (normalized.isEmpty()) return@synchronized 0
        val current = ignoredApps.get()
        val currentSet = current.toSet()
        val updated = if (ignored) {
            (current + normalized).distinct()
        } else {
            val toRemove = normalized.toSet()
            current.filterNot { it in toRemove }
        }
        val changedCount = if (ignored) {
            normalized.count { it !in currentSet }
        } else {
            normalized.count { it in currentSet }
        }
        if (updated != current) {
            ignoredApps.put(updated)
        }
        changedCount
    }

    fun addIgnoredVersionEntry(entry: IgnoredVersionEntry) = synchronized(lock) {
        val updatedEntries = ignoredVersionEntries.get()
            .filterNot { it.packageName == entry.packageName && it.versionCode == entry.versionCode } + entry
        ignoredVersionEntries.put(updatedEntries)
    }

    fun removeIgnoredVersionEntry(entry: IgnoredVersionEntry, legacyIdToRemove: Int? = null) = synchronized(lock) {
        val updatedEntries = ignoredVersionEntries.get().filterNot {
            it.packageName == entry.packageName &&
                it.versionCode == entry.versionCode &&
                it.version == entry.version
        }
        ignoredVersionEntries.put(updatedEntries)
        if (legacyIdToRemove != null) {
            ignoredVersions.put(ignoredVersions.get().filterNot { it == legacyIdToRemove })
        }
    }

    fun clearAllIgnoredVersions() = synchronized(lock) {
        ignoredVersionEntries.put(emptyList())
        ignoredVersions.put(emptyList())
    }

    fun getFDroidRepos(): List<FDroidRepoConfig> = readFDroidReposSafe()

    fun readFDroidReposSafe(): List<FDroidRepoConfig> {
        cachedFDroidRepos?.let { return it }
        return synchronized(lock) {
            cachedFDroidRepos?.let { return@synchronized it }
            val stored = runCatching { fdroidRepos.get() }.getOrDefault(emptyList())
            val presets = FDroidRepoConfig.defaultPresets()
            val resolved = if (stored.isEmpty()) {
                presets
            } else {
                val byId = stored.associateBy { it.id }
                val mergedBuiltIns = presets.map { preset ->
                    val existing = byId[preset.id]
                    if (existing != null) {
                        preset.copy(enabled = existing.enabled)
                    } else {
                        preset
                    }
                }
                val customs = stored.filter { !it.isBuiltIn && it.id.isNotBlank() && it.url.isNotBlank() }
                mergedBuiltIns + customs
            }
            cachedFDroidRepos = resolved
            resolved
        }
    }

    fun setFDroidRepoEnabled(repoId: String, enabled: Boolean) = synchronized(lock) {
        val updated = readFDroidReposSafe().map { repo ->
            if (repo.id == repoId) repo.copy(enabled = enabled) else repo
        }
        fdroidRepos.put(updated)
    }

    fun renameCustomFDroidRepo(repoId: String, newName: String): Boolean = synchronized(lock) {
        val cleanName = newName.trim()
        if (cleanName.isEmpty()) return@synchronized false
        var changed = false
        val updated = readFDroidReposSafe().map { repo ->
            if (!repo.isBuiltIn && repo.id == repoId) {
                changed = true
                repo.copy(name = cleanName)
            } else {
                repo
            }
        }
        if (changed) {
            fdroidRepos.put(updated)
        }
        changed
    }

    fun addCustomFDroidRepo(repo: FDroidRepoConfig): Boolean = synchronized(lock) {
        val normalizedUrl = repo.normalizedUrl
        val current = readFDroidReposSafe()
        val matchIdx = current.indexOfFirst { it.normalizedUrl.equals(normalizedUrl, ignoreCase = true) }
        if (matchIdx >= 0) {
            val existing = current[matchIdx]
            if (existing.isBuiltIn) {
                val updated = current.toMutableList()
                updated[matchIdx] = existing.copy(enabled = true)
                fdroidRepos.put(updated)
                return@synchronized true
            }
            return@synchronized false
        }
        fdroidRepos.put(
            current + repo.copy(
                url = normalizedUrl,
                isBuiltIn = false,
                enabled = true,
                isTofuPinned = false
            )
        )
        true
    }

    fun pinFDroidRepoTofu(repoId: String, fingerprint: String): Boolean = synchronized(lock) {
        val cleanFp = FDroidRepoConfig.normalizeFingerprint(fingerprint)
        if (!FDroidRepoConfig.isValidSha256Fingerprint(cleanFp)) return@synchronized false
        var changed = false
        val updated = readFDroidReposSafe().map { repo ->
            if (!repo.isBuiltIn && repo.id == repoId && repo.normalizedFingerprint.isEmpty()) {
                changed = true
                repo.copy(fingerprint = cleanFp, isTofuPinned = true)
            } else {
                repo
            }
        }
        if (changed) {
            fdroidRepos.put(updated)
        }
        changed
    }

    @Suppress("SENSELESS_COMPARISON")
    fun migrateLegacyCustomFDroidRepos() {
        if (legacyCustomFDroidReposMigrated) return
        synchronized(lock) {
            if (legacyCustomFDroidReposMigrated) return
            val legacy = readCustomFDroidReposSafe()
            val useLegacy = useCustomFDroidRepos.get()
            if (legacy.isEmpty()) {
                if (useLegacy) {
                    useCustomFDroidRepos.put(false)
                }
                legacyCustomFDroidReposMigrated = true
                return
            }
            val current = readFDroidReposSafe().toMutableList()
            var enableFDroidSource = false
            for (item in legacy) {
                val normUrl = FDroidRepoConfig.normalizeRepoBaseUrl(item.baseUrl) ?: continue
                val cleanFp = FDroidRepoConfig.normalizeFingerprint((item.fingerprint as String?).orEmpty())
                if (cleanFp.isNotEmpty() && !FDroidRepoConfig.isValidSha256Fingerprint(cleanFp)) continue
                val itemActive = item.enabled && useLegacy
                val existingIdx = current.indexOfFirst { it.normalizedUrl.equals(normUrl, ignoreCase = true) }
                if (existingIdx >= 0) {
                    val existing = current[existingIdx]
                    var updated = if (itemActive && !existing.enabled) existing.copy(enabled = true) else existing
                    if (!updated.isBuiltIn && updated.normalizedFingerprint.isEmpty() && cleanFp.isNotEmpty()) {
                        updated = updated.copy(fingerprint = cleanFp, isTofuPinned = item.isTofuPinned)
                    }
                    current[existingIdx] = updated
                } else {
                    val safeId = item.id.ifBlank {
                        "custom_" + normUrl.lowercase(java.util.Locale.ROOT).hashCode().toUInt().toString(16)
                    }
                    val safeName = item.name.trim().ifBlank { normUrl }
                    current.add(
                        FDroidRepoConfig(
                            id = safeId,
                            name = safeName,
                            url = normUrl,
                            fingerprint = cleanFp,
                            enabled = itemActive,
                            isBuiltIn = false,
                            isTofuPinned = item.isTofuPinned && cleanFp.isNotEmpty()
                        )
                    )
                }
                if (itemActive) {
                    enableFDroidSource = true
                }
            }
            fdroidRepos.put(current)
            if (enableFDroidSource && !useIzzyOnDroid.get()) {
                useIzzyOnDroid.put(true)
            }
            customFDroidRepos.put(emptyList())
            useCustomFDroidRepos.put(false)
            legacyCustomFDroidReposMigrated = true
        }
    }

    fun removeCustomFDroidRepo(repoId: String) = synchronized(lock) {
        val updated = readFDroidReposSafe().filterNot { !it.isBuiltIn && it.id == repoId }
        fdroidRepos.put(updated)
        val timestamps = fdroidRepoTimestamps.get().toMutableMap()
        if (timestamps.remove(repoId) != null) {
            fdroidRepoTimestamps.put(timestamps)
        }
    }

    fun recordFDroidRepoTimestamp(repoId: String, timestampMillis: Long) = synchronized(lock) {
        val current = fdroidRepoTimestamps.get().toMutableMap()
        val prev = current[repoId] ?: 0L
        if (timestampMillis > prev) {
            current[repoId] = timestampMillis
            fdroidRepoTimestamps.put(current)
        }
    }

    fun getFDroidRepoTimestamp(repoId: String): Long = synchronized(lock) {
        fdroidRepoTimestamps.get()[repoId] ?: 0L
    }

    fun readUpdateHistorySafe(): List<UpdateHistoryEntry> = synchronized(lock) {
        runCatching {
            updateHistoryEntries.get().map { entry ->
                if ((entry.whatsNew as String?) == null) {
                    entry.copy(whatsNew = "")
                } else {
                    entry
                }
            }
        }.getOrElse {
            runCatching { updateHistoryEntries.put(emptyList()) }
            emptyList()
        }
    }

    fun recordUpdateHistory(
        entry: UpdateHistoryEntry,
        maxEntries: Int = MAX_UPDATE_HISTORY_ENTRIES
    ) = synchronized(lock) {
        if (entry.packageName.isBlank()) return@synchronized
        val sanitizedEntry = entry.copy(
            whatsNew = com.apkup.util.sanitizeHistoryWhatsNew(entry.safeWhatsNew)
        )
        val current = readUpdateHistorySafe().toMutableList()
        val duplicateIndex = current.indexOfFirst { existing ->
            existing.packageName == sanitizedEntry.packageName &&
                existing.newVersionCode == sanitizedEntry.newVersionCode &&
                existing.newVersion == sanitizedEntry.newVersion &&
                abs(existing.installedAtMillis - sanitizedEntry.installedAtMillis) <= DEDUP_WINDOW_MILLIS
        }
        if (duplicateIndex != -1) {
            return@synchronized
        }
        current.add(0, sanitizedEntry)
        val trimmed = current.take(maxEntries.coerceAtLeast(1))
        runCatching { updateHistoryEntries.put(trimmed) }
        runCatching { successfulUpdatesCount.put(successfulUpdatesCount.get() + 1) }
        _updateHistoryFlow.updateIfInitialized(trimmed)
        recordLastInstalledUpdateSource(sanitizedEntry.packageName, sanitizedEntry.sourceName)
    }

    fun readLastInstalledUpdateSourcesSafe(): Map<String, String> = synchronized(lock) {
        runCatching { lastInstalledUpdateSources.get() }.getOrElse {
            runCatching { lastInstalledUpdateSources.put(emptyMap()) }
            emptyMap()
        }
    }

    fun recordLastInstalledUpdateSource(packageName: String, sourceName: String) = synchronized(lock) {
        val pkg = packageName.trim()
        val src = sourceName.trim()
        if (pkg.isBlank() || src.isBlank()) return@synchronized
        val current = readLastInstalledUpdateSourcesSafe()
        if (current[pkg] == src) return@synchronized
        lastInstalledUpdateSources.put(current + (pkg to src))
    }

    fun readOriginalInstallOriginsSafe(): Map<String, String> = synchronized(lock) {
        runCatching { originalInstallOrigins.get() }.getOrElse {
            runCatching { originalInstallOrigins.put(emptyMap()) }
            emptyMap()
        }
    }

    private fun isPersistedStoreOriginName(originName: String?): Boolean {
        val clean = originName?.trim().orEmpty()
        if (clean.isEmpty()) return false
        val parsed = InstallOrigin.entries.firstOrNull {
            it.name.equals(clean, ignoreCase = true)
        }
        return parsed?.isPersistableStoreOrigin() == true
    }

    fun recordOriginalInstallOriginIfAbsent(
        packageName: String,
        origin: InstallOrigin
    ) {
        if (!origin.isPersistableStoreOrigin()) return
        recordOriginalInstallOriginIfAbsent(packageName, origin.name)
    }

    fun recordOriginalInstallOriginIfAbsent(packageName: String, originName: String) = synchronized(lock) {
        val pkg = packageName.trim()
        val origin = originName.trim()
        if (pkg.isBlank() || origin.isBlank()) return@synchronized
        val parsed = InstallOrigin.entries.firstOrNull {
            it.name.equals(origin, ignoreCase = true)
        }
        if (parsed == null || !parsed.isPersistableStoreOrigin()) return@synchronized
        val current = readOriginalInstallOriginsSafe()
        if (isPersistedStoreOriginName(current[pkg])) return@synchronized
        originalInstallOrigins.put(current + (pkg to parsed.name))
    }

    fun recordOriginalInstallOriginsIfAbsent(originsByPackage: Map<String, InstallOrigin>): Int =
        synchronized(lock) {
            if (originsByPackage.isEmpty()) return@synchronized 0
            val current = readOriginalInstallOriginsSafe()
            val additions = LinkedHashMap<String, String>()
            for ((rawPkg, origin) in originsByPackage) {
                val pkg = rawPkg.trim()
                if (pkg.isBlank() || !origin.isPersistableStoreOrigin()) continue
                if (!isPersistedStoreOriginName(current[pkg]) && !additions.containsKey(pkg)) {
                    additions[pkg] = origin.name
                }
            }
            if (additions.isEmpty()) return@synchronized 0
            originalInstallOrigins.put(current + additions)
            additions.size
        }

    fun ensureFirstLaunchTimestamp(nowMillis: Long = System.currentTimeMillis()): Long = synchronized(lock) {
        val existing = firstLaunchTimestampMillis.get()
        if (existing > 0L) return@synchronized existing
        firstLaunchTimestampMillis.put(nowMillis)
        nowMillis
    }

    fun replaceUpdateHistory(
        entries: List<UpdateHistoryEntry>,
        maxEntries: Int = MAX_UPDATE_HISTORY_ENTRIES
    ) = synchronized(lock) {
        val sanitized = entries
            .filter { it.packageName.isNotBlank() }
            .map { it.copy(whatsNew = com.apkup.util.sanitizeHistoryWhatsNew(it.safeWhatsNew)) }
            .sortedByDescending { it.installedAtMillis }
            .take(maxEntries.coerceAtLeast(1))
        runCatching { updateHistoryEntries.put(sanitized) }
        _updateHistoryFlow.updateIfInitialized(sanitized)
    }

    fun clearUpdateHistory() = synchronized(lock) {
        runCatching { updateHistoryEntries.put(emptyList()) }
        _updateHistoryFlow.updateIfInitialized(emptyList())
    }

    fun readCachedSnapshotSafe(): CachedUpdateSnapshot = synchronized(lock) {
        runCatching { cachedUpdateSnapshot.get() }.getOrElse {
            val empty = CachedUpdateSnapshot()
            runCatching { cachedUpdateSnapshot.put(empty) }
            empty
        }
    }

    fun writeCachedSnapshot(snapshot: CachedUpdateSnapshot) = synchronized(lock) {
        runCatching { cachedUpdateSnapshot.put(snapshot) }
    }

    fun pruneCachedSnapshotPackages(packageNames: Set<String>) = synchronized(lock) {
        if (packageNames.isEmpty()) return@synchronized
        val current = readCachedSnapshotSafe()
        val updates = current.updates.orEmpty()
        if (updates.none { it.packageName in packageNames }) return@synchronized
        val pruned = current.copy(updates = updates.filterNot { it.packageName in packageNames })
        runCatching { cachedUpdateSnapshot.put(pruned) }
    }

    fun readIgnoredVersionEntriesSafe(): List<IgnoredVersionEntry> = synchronized(lock) {
        runCatching { ignoredVersionEntries.get() }.getOrElse {
            runCatching { ignoredVersionEntries.put(emptyList()) }
            emptyList()
        }
    }

    fun readCustomRepoBindingsSafe(): Map<String, RepoBinding> {
        cachedCustomRepoBindings?.let { return it }
        return synchronized(lock) {
            cachedCustomRepoBindings?.let { return@synchronized it }
            val resolved = runCatching { customRepoBindings.get() }.getOrElse {
                val empty = emptyMap<String, RepoBinding>()
                runCatching { customRepoBindings.put(empty) }
                empty
            }
            cachedCustomRepoBindings = resolved
            resolved
        }
    }

    fun writeCustomRepoBindings(bindings: Map<String, RepoBinding>) = synchronized(lock) {
        runCatching { customRepoBindings.put(bindings) }
    }

    fun putCustomRepoBinding(packageName: String, binding: RepoBinding) = synchronized(lock) {
        val current = readCustomRepoBindingsSafe().toMutableMap()
        current[packageName] = binding
        writeCustomRepoBindings(current)
    }

    fun removeCustomRepoBinding(packageName: String) = synchronized(lock) {
        val current = readCustomRepoBindingsSafe().toMutableMap()
        if (current.remove(packageName) != null) {
            writeCustomRepoBindings(current)
        }
    }

    fun readIncompatibleRepoSignaturesSafe(): Map<String, String> {
        if (!incompatibleRepoSignaturesMigrationChecked) {
            migrateLegacyIncompatibleRepoSignatures()
        }
        cachedIncompatibleRepoSignatures?.let { return it }
        return synchronized(lock) {
            if (!incompatibleRepoSignaturesMigrationChecked) {
                migrateLegacyIncompatibleRepoSignatures()
            }
            cachedIncompatibleRepoSignatures?.let { return@synchronized it }
            val resolved = runCatching { incompatibleRepoSignatures.get() }
                .getOrDefault(emptyMap())
                .filter { (k, v) -> k.isNotBlank() && v.isNotBlank() }
            cachedIncompatibleRepoSignatures = resolved
            resolved
        }
    }

    fun writeIncompatibleRepoSignatures(entries: Map<String, String>) = synchronized(lock) {
        if (!incompatibleRepoSignaturesMigrationChecked) {
            migrateLegacyIncompatibleRepoSignatures()
        }
        incompatibleRepoSignatures.put(entries.filter { (k, v) -> k.isNotBlank() && v.isNotBlank() })
    }

    /**
     * One-time migration clearing historical unattributed `incompatibleRepoSignatures` entries
     * that may have been written by F-Droid index harvesting in earlier versions.
     * Runs lazily on first access (avoiding cold-start Main-Thread prefs I/O) and at most once
     * per installation so future verified `apksig` blocks are preserved.
     */
    fun migrateLegacyIncompatibleRepoSignatures() = synchronized(lock) {
        if (incompatibleRepoSignaturesMigrationChecked) return@synchronized
        if (incompatibleRepoSignaturesMigrationV1Done.get()) {
            incompatibleRepoSignaturesMigrationChecked = true
            return@synchronized
        }
        val existing = runCatching { incompatibleRepoSignatures.get() }
            .getOrDefault(emptyMap())
            .filter { (k, v) -> k.isNotBlank() && v.isNotBlank() }
        if (existing.isNotEmpty()) {
            incompatibleRepoSignatures.put(emptyMap())
        }
        incompatibleRepoSignaturesMigrationV1Done.put(true)
        incompatibleRepoSignaturesMigrationChecked = true
    }

    @Suppress("SENSELESS_COMPARISON")
    private fun sanitizeCustomFDroidRepo(repo: CustomFDroidRepo): CustomFDroidRepo =
        CustomFDroidRepo(
            id = (repo.id as String?).orEmpty(),
            name = (repo.name as String?).orEmpty(),
            baseUrl = (repo.baseUrl as String?).orEmpty(),
            fingerprint = (repo.fingerprint as String?).orEmpty(),
            enabled = repo.enabled,
            isTofuPinned = repo.isTofuPinned
        )

    @Suppress("SENSELESS_COMPARISON")
    fun readCustomFDroidReposSafe(): List<CustomFDroidRepo> {
        cachedCustomFDroidRepos?.let { return it }
        return synchronized(lock) {
            cachedCustomFDroidRepos?.let { return@synchronized it }
            val resolved = runCatching { customFDroidRepos.get() }
                .getOrDefault(emptyList())
                .filter { (it.baseUrl as String?)?.isNotBlank() == true }
                .map(::sanitizeCustomFDroidRepo)
            cachedCustomFDroidRepos = resolved
            resolved
        }
    }

    @Suppress("SENSELESS_COMPARISON")
    fun writeCustomFDroidRepos(repos: List<CustomFDroidRepo>) = synchronized(lock) {
        val cleaned = repos
            .filter { (it.baseUrl as String?)?.isNotBlank() == true }
            .map(::sanitizeCustomFDroidRepo)
            .distinctBy { it.normalizedBaseUrl().lowercase() }
        customFDroidRepos.put(cleaned)
    }

    @Suppress("SENSELESS_COMPARISON")
    fun pinCustomFDroidRepoTofu(normalizedUrl: String, fingerprint: String): Boolean = synchronized(lock) {
        val cleanFp = FDroidRepoConfig.normalizeFingerprint(fingerprint)
        if (!FDroidRepoConfig.isValidSha256Fingerprint(cleanFp)) return@synchronized false
        val targetNorm = FDroidRepoConfig.normalizeRepoBaseUrl(normalizedUrl) ?: normalizedUrl.trim().trimEnd('/')
        var changed = false
        val updated = readCustomFDroidReposSafe().map { rawRepo ->
            val repo = sanitizeCustomFDroidRepo(rawRepo)
            val repoNorm = FDroidRepoConfig.normalizeRepoBaseUrl(repo.normalizedBaseUrl())
                ?: repo.normalizedBaseUrl().trimEnd('/')
            if (repoNorm.equals(targetNorm, ignoreCase = true) &&
                FDroidRepoConfig.normalizeFingerprint(repo.fingerprint).isEmpty()
            ) {
                changed = true
                repo.copy(fingerprint = cleanFp, isTofuPinned = true)
            } else {
                repo
            }
        }
        if (changed) {
            writeCustomFDroidRepos(updated)
        }
        changed
    }

    @Suppress("SENSELESS_COMPARISON")
    private fun sanitizeWatchedAppEntry(entry: WatchedAppEntry): WatchedAppEntry =
        WatchedAppEntry(
            packageName = (entry.packageName as String?).orEmpty(),
            appName = (entry.appName as String?).orEmpty(),
            addedAtMillis = entry.addedAtMillis,
            seenVersion = (entry.seenVersion as String?).orEmpty(),
            seenVersionCode = entry.seenVersionCode
        )

    @Suppress("SENSELESS_COMPARISON")
    fun readWatchedAppsSafe(): List<WatchedAppEntry> {
        cachedWatchedApps?.let { return it }
        return synchronized(lock) {
            cachedWatchedApps?.let { return@synchronized it }
            val resolved = runCatching { watchedApps.get() }
                .getOrDefault(emptyList())
                .filter { (it.packageName as String?)?.isNotBlank() == true }
                .map(::sanitizeWatchedAppEntry)
            cachedWatchedApps = resolved
            resolved
        }
    }

    @Suppress("SENSELESS_COMPARISON")
    fun writeWatchedApps(entries: List<WatchedAppEntry>) = synchronized(lock) {
        val cleaned = entries
            .filter { (it.packageName as String?)?.isNotBlank() == true }
            .map { entry ->
                val safe = sanitizeWatchedAppEntry(entry)
                safe.copy(packageName = safe.packageName.trim())
            }
            .distinctBy { it.packageName }
        watchedApps.put(cleaned)
    }

    fun addWatchedApp(entry: WatchedAppEntry) = synchronized(lock) {
        addWatchedAppsBatch(listOf(entry))
    }

    fun addWatchedAppsBatch(entries: Collection<WatchedAppEntry>): Int = synchronized(lock) {
        if (entries.isEmpty()) return@synchronized 0
        val normalizedByLower = LinkedHashMap<String, WatchedAppEntry>()
        for (entry in entries) {
            val pkg = entry.packageName.trim()
            if (!ApkIntegrityVerifier.isValidPackageName(pkg)) continue
            normalizedByLower[pkg.lowercase()] = entry.copy(
                packageName = pkg,
                appName = entry.appName.trim().take(200).ifBlank { pkg },
                seenVersion = entry.seenVersion.trim().take(100)
            )
        }
        if (normalizedByLower.isEmpty()) return@synchronized 0
        val existingFiltered = readWatchedAppsSafe()
            .filterNot { it.packageName.trim().lowercase() in normalizedByLower }
        writeWatchedApps(existingFiltered + normalizedByLower.values)
        normalizedByLower.size
    }

    fun removeWatchedApp(packageName: String) = synchronized(lock) {
        val pkg = packageName.trim()
        if (pkg.isBlank()) return@synchronized
        val updated = readWatchedAppsSafe()
            .filterNot { it.packageName.equals(pkg, ignoreCase = true) }
        writeWatchedApps(updated)
    }

    fun removeInstalledWatchedApps(installedPackages: Set<String>): List<WatchedAppEntry> = synchronized(lock) {
        if (installedPackages.isEmpty()) return@synchronized emptyList()
        val lowerInstalled = installedPackages.map { it.trim().lowercase() }.toSet()
        val current = readWatchedAppsSafe()
        val removed = current.filter { it.packageName.trim().lowercase() in lowerInstalled }
        if (removed.isNotEmpty()) {
            writeWatchedApps(current.filterNot { it.packageName.trim().lowercase() in lowerInstalled })
        }
        removed
    }

    fun readSnoozedUpdatesSafe(nowMillis: Long = System.currentTimeMillis()): List<com.apkup.data.ui.SnoozedUpdateEntry> =
        runCatching { snoozedUpdates.get() }
            .getOrDefault(emptyList())
            .filter { it.packageName.isNotBlank() && it.snoozeUntilMillis > nowMillis }

    fun snoozeUpdate(
        packageName: String,
        appName: String,
        version: String,
        versionCode: Long,
        durationMillis: Long,
        nowMillis: Long = System.currentTimeMillis()
    ) = synchronized(lock) {
        val pkg = packageName.trim()
        if (pkg.isBlank() || durationMillis <= 0L) return@synchronized
        val entry = com.apkup.data.ui.SnoozedUpdateEntry(
            packageName = pkg,
            appName = appName.trim().ifBlank { pkg },
            version = version,
            versionCode = versionCode,
            snoozeUntilMillis = nowMillis + durationMillis
        )
        val updated = readSnoozedUpdatesSafe(nowMillis)
            .filterNot { it.packageName.equals(pkg, ignoreCase = true) } + entry
        snoozedUpdates.put(updated)
    }

    fun unsnoozeUpdate(packageName: String) = synchronized(lock) {
        val pkg = packageName.trim()
        if (pkg.isBlank()) return@synchronized
        val updated = readSnoozedUpdatesSafe()
            .filterNot { it.packageName.equals(pkg, ignoreCase = true) }
        snoozedUpdates.put(updated)
    }

    fun isUpdateSnoozed(
        packageName: String,
        versionCode: Long,
        version: String,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean = readSnoozedUpdatesSafe(nowMillis).any {
        it.isActiveFor(packageName, versionCode, version, nowMillis)
    }

    fun readSourcePriorityOrderSafe(): List<String> {
        cachedSourcePriorityOrder?.let { return it }
        return synchronized(lock) {
            cachedSourcePriorityOrder?.let { return@synchronized it }
            val raw = runCatching { sourcePriorityOrder.get() }.getOrNull()
            val resolved = com.apkup.data.ui.SourcePriorityKeys.normalizeOrder(raw)
            cachedSourcePriorityOrder = resolved
            resolved
        }
    }

    fun writeSourcePriorityOrder(order: List<String>) = synchronized(lock) {
        sourcePriorityOrder.put(com.apkup.data.ui.SourcePriorityKeys.normalizeOrder(order))
    }

    fun readPinnedAppSourcesSafe(): Map<String, String> {
        cachedPinnedAppSources?.let { return it }
        return synchronized(lock) {
            cachedPinnedAppSources?.let { return@synchronized it }
            val resolved = runCatching { pinnedAppSources.get() }
                .getOrDefault(emptyMap())
                .filter { (pkg, key) ->
                    pkg.isNotBlank() && key in com.apkup.data.ui.SourcePriorityKeys.DEFAULT_ORDER
                }
            cachedPinnedAppSources = resolved
            resolved
        }
    }

    fun getPinnedAppSource(packageName: String): String? {
        val pkg = packageName.trim()
        if (pkg.isBlank()) return null
        return readPinnedAppSourcesSafe()[pkg]
    }

    fun pinAppSource(packageName: String, sourceKey: String?) = synchronized(lock) {
        val pkg = packageName.trim()
        if (pkg.isBlank()) return@synchronized
        val current = readPinnedAppSourcesSafe().toMutableMap()
        val normalizedKey = sourceKey?.trim()?.takeIf {
            it in com.apkup.data.ui.SourcePriorityKeys.DEFAULT_ORDER
        }
        if (normalizedKey == null) {
            current.remove(pkg)
        } else {
            current[pkg] = normalizedKey
        }
        pinnedAppSources.put(current)
    }

    fun readManualAppSourceOverridesSafe(): Map<String, String> {
        cachedManualAppSourceOverrides?.let { return it }
        return synchronized(lock) {
            cachedManualAppSourceOverrides?.let { return@synchronized it }
            val validNames = com.apkup.data.ui.AppSourceSubFilter.entries.mapTo(HashSet()) { it.name }
            val resolved = runCatching { manualAppSourceOverrides.get() }
                .getOrDefault(emptyMap())
                .filter { (pkg, subName) ->
                    pkg.isNotBlank() && subName in validNames
                }
            cachedManualAppSourceOverrides = resolved
            resolved
        }
    }

    fun setManualAppSourceOverride(packageName: String, subFilterName: String?) = synchronized(lock) {
        val pkg = packageName.trim()
        if (pkg.isBlank()) return@synchronized
        val current = readManualAppSourceOverridesSafe().toMutableMap()
        val validNames = com.apkup.data.ui.AppSourceSubFilter.entries.mapTo(HashSet()) { it.name }
        val normalized = subFilterName?.trim()?.takeIf { it in validNames }
        if (normalized == null) {
            current.remove(pkg)
        } else {
            current[pkg] = normalized
        }
        manualAppSourceOverrides.put(current)
    }

    fun markWatchedAppSeen(packageName: String, versionName: String, versionCode: Long) = synchronized(lock) {
        val pkg = packageName.trim()
        if (pkg.isBlank()) return@synchronized
        val current = readWatchedAppsSafe()
        val updated = current.map { entry ->
            if (entry.packageName.equals(pkg, ignoreCase = true)) {
                entry.copy(
                    seenVersion = versionName.trim().ifBlank { entry.seenVersion },
                    seenVersionCode = maxOf(entry.seenVersionCode, versionCode.coerceAtLeast(0L))
                )
            } else {
                entry
            }
        }
        writeWatchedApps(updated)
    }

    fun readAppPreReleaseOverridesSafe(): Map<String, String> {
        cachedAppPreReleaseOverrides?.let { return it }
        return synchronized(lock) {
            cachedAppPreReleaseOverrides?.let { return@synchronized it }
            val resolved = runCatching { appPreReleaseOverrides.get() }
                .getOrDefault(emptyMap())
                .filter { (pkg, mode) ->
                    pkg.isNotBlank() && (
                        mode == com.apkup.data.ui.PreReleaseOverride.ALLOW ||
                            mode == com.apkup.data.ui.PreReleaseOverride.BLOCK
                        )
                }
            cachedAppPreReleaseOverrides = resolved
            resolved
        }
    }

    fun getAppPreReleaseOverride(packageName: String): String {
        val pkg = packageName.trim()
        if (pkg.isBlank()) return com.apkup.data.ui.PreReleaseOverride.DEFAULT
        return readAppPreReleaseOverridesSafe()[pkg] ?: com.apkup.data.ui.PreReleaseOverride.DEFAULT
    }

    fun setAppPreReleaseOverride(packageName: String, overrideMode: String?) = synchronized(lock) {
        setAppPreReleaseOverridesBatch(mapOf(packageName to overrideMode))
    }

    fun setAppPreReleaseOverridesBatch(updates: Map<String, String?>) = synchronized(lock) {
        if (updates.isEmpty()) return@synchronized
        val current = readAppPreReleaseOverridesSafe().toMutableMap()
        var changed = false
        for ((rawPkg, overrideMode) in updates) {
            val pkg = rawPkg.trim()
            if (pkg.isBlank()) continue
            val normalized = overrideMode?.trim().orEmpty()
            if (normalized == com.apkup.data.ui.PreReleaseOverride.ALLOW ||
                normalized == com.apkup.data.ui.PreReleaseOverride.BLOCK
            ) {
                if (current.put(pkg, normalized) != normalized) {
                    changed = true
                }
            } else {
                if (current.remove(pkg) != null) {
                    changed = true
                }
            }
        }
        if (changed) {
            appPreReleaseOverrides.put(current)
        }
    }

    fun shouldAllowPreReleases(packageName: String): Boolean {
        val pkg = packageName.trim()
        if (pkg.isNotBlank()) {
            when (readAppPreReleaseOverridesSafe()[pkg]) {
                com.apkup.data.ui.PreReleaseOverride.ALLOW -> return true
                com.apkup.data.ui.PreReleaseOverride.BLOCK -> return false
            }
        }
        return runCatching { includePreReleasesGlobal.get() }.getOrDefault(false) &&
            readAllowedPreReleaseChannelsSafe().isNotEmpty()
    }

    fun readAllowedPreReleaseChannelsSafe(): Set<String> {
        cachedAllowedPreReleaseChannels?.let { return it }
        return synchronized(lock) {
            cachedAllowedPreReleaseChannels?.let { return@synchronized it }
            val valid = com.apkup.data.repomapping.ReleaseAssetFilter.PreReleaseChannel.ALL
            val resolved = runCatching { preReleaseChannels.get() }
                .getOrDefault(com.apkup.data.repomapping.ReleaseAssetFilter.PreReleaseChannel.DEFAULT.toList())
                .filter { it in valid }
                .toSet()
            cachedAllowedPreReleaseChannels = resolved
            resolved
        }
    }

    fun setPreReleaseChannelEnabled(channel: String, enabled: Boolean) = synchronized(lock) {
        val valid = com.apkup.data.repomapping.ReleaseAssetFilter.PreReleaseChannel.ALL
        if (channel !in valid) return@synchronized
        val current = readAllowedPreReleaseChannelsSafe().toMutableSet()
        if (enabled) current.add(channel) else current.remove(channel)
        preReleaseChannels.put(current.toList())
    }

    fun isPreReleaseCandidateAllowed(
        packageName: String,
        versionOrTag: String,
        isPrereleaseFlag: Boolean = false
    ): Boolean {
        if (!com.apkup.data.repomapping.ReleaseAssetFilter.isPreReleaseVersion(versionOrTag, isPrereleaseFlag)) {
            return true
        }
        val pkg = packageName.trim()
        if (pkg.isNotBlank()) {
            when (readAppPreReleaseOverridesSafe()[pkg]) {
                com.apkup.data.ui.PreReleaseOverride.ALLOW -> return true
                com.apkup.data.ui.PreReleaseOverride.BLOCK -> return false
            }
        }
        if (!runCatching { includePreReleasesGlobal.get() }.getOrDefault(false)) {
            return false
        }
        return com.apkup.data.repomapping.ReleaseAssetFilter.isPreReleaseAllowedByChannels(
            versionOrTag = versionOrTag,
            allowedChannels = readAllowedPreReleaseChannelsSafe(),
            isPrereleaseFlag = isPrereleaseFlag
        )
    }

    fun hasAnyPreReleaseAllowed(): Boolean {
        if (runCatching { includePreReleasesGlobal.get() }.getOrDefault(false)) return true
        return readAppPreReleaseOverridesSafe().values.any { it == com.apkup.data.ui.PreReleaseOverride.ALLOW }
    }

    fun readAutoUpdateDeferModeSafe(): String =
        com.apkup.data.ui.AutoUpdateDeferMode.normalize(runCatching { autoUpdateDeferMode.get() }.getOrNull())

    fun isUpdateWindowAllowedNow(nowMinuteOfDay: Int = currentMinuteOfDay()): Boolean = synchronized(lock) {
        com.apkup.data.ui.UpdateWindowEvaluator.isAllowedNow(
            enabled = runCatching { autoUpdateWindowEnabled.get() }.getOrDefault(false),
            mode = runCatching { autoUpdateWindowMode.get() }.getOrDefault(com.apkup.data.ui.UpdateWindowMode.QUIET_PAUSE),
            startMinutes = runCatching { autoUpdateWindowStartMinutes.get() }.getOrDefault(22 * 60),
            endMinutes = runCatching { autoUpdateWindowEndMinutes.get() }.getOrDefault(7 * 60),
            nowMinuteOfDay = nowMinuteOfDay
        )
    }

    fun minutesUntilNextUpdateWindow(nowMinuteOfDay: Int = currentMinuteOfDay()): Int = synchronized(lock) {
        com.apkup.data.ui.UpdateWindowEvaluator.minutesUntilNextAllowedWindow(
            enabled = runCatching { autoUpdateWindowEnabled.get() }.getOrDefault(false),
            mode = runCatching { autoUpdateWindowMode.get() }.getOrDefault(com.apkup.data.ui.UpdateWindowMode.QUIET_PAUSE),
            startMinutes = runCatching { autoUpdateWindowStartMinutes.get() }.getOrDefault(22 * 60),
            endMinutes = runCatching { autoUpdateWindowEndMinutes.get() }.getOrDefault(7 * 60),
            nowMinuteOfDay = nowMinuteOfDay
        )
    }

    private fun currentMinuteOfDay(): Int {
        val cal = java.util.Calendar.getInstance()
        return cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
    }

    private fun buildIncompatibleKey(packageName: String, versionCode: Long, versionName: String = ""): String? {
        val pkg = packageName.trim()
        if (pkg.isBlank()) return null
        if (versionCode > 0L) return "$pkg:$versionCode"
        val cleanVer = versionName.trim()
        if (cleanVer.isBlank()) return null
        return "$pkg:v:$cleanVer"
    }

    @JvmOverloads
    fun markVersionIncompatible(packageName: String, versionCode: Long, versionName: String = "") = synchronized(lock) {
        val key = buildIncompatibleKey(packageName, versionCode, versionName) ?: return@synchronized
        val current = runCatching { incompatibleVersionKeys.get() }.getOrDefault(emptyList())
        if (key !in current) {
            incompatibleVersionKeys.put((current + key).takeLast(200))
        }
    }

    @JvmOverloads
    fun clearIncompatibleVersion(packageName: String, versionCode: Long, versionName: String = "") {
        if (!isVersionMarkedIncompatible(packageName, versionCode, versionName)) return
        synchronized(lock) {
            val pkg = packageName.trim()
            if (pkg.isBlank()) return@synchronized
            val keysToRemove = buildSet {
                if (versionCode > 0L) add("$pkg:$versionCode")
                val cleanVer = versionName.trim()
                if (cleanVer.isNotBlank()) add("$pkg:v:$cleanVer")
            }
            if (keysToRemove.isEmpty()) return@synchronized
            val current = runCatching { incompatibleVersionKeys.get() }.getOrDefault(emptyList())
            val updated = current.filterNot { it in keysToRemove }
            if (updated.size != current.size) {
                incompatibleVersionKeys.put(updated)
            }
        }
    }

    fun clearAllIncompatibleVersions() = synchronized(lock) {
        val current = runCatching { incompatibleVersionKeys.get() }.getOrDefault(emptyList())
        if (current.isNotEmpty()) {
            incompatibleVersionKeys.put(emptyList())
        }
    }

    fun readPendingExternalUpdatesSafe(): Map<String, com.apkup.util.ExternalUpdateTracker.PendingExternalUpdate> {
        cachedPendingExternalUpdates?.let { return it }
        return synchronized(lock) {
            cachedPendingExternalUpdates?.let { return@synchronized it }
            val resolved = runCatching { pendingExternalUpdates.get() }
                .getOrDefault(emptyMap())
                .filter { (pkg, entry) -> pkg.isNotBlank() && entry.packageName.isNotBlank() }
            cachedPendingExternalUpdates = resolved
            resolved
        }
    }

    fun writePendingExternalUpdates(
        entries: Map<String, com.apkup.util.ExternalUpdateTracker.PendingExternalUpdate>
    ) = synchronized(lock) {
        pendingExternalUpdates.put(entries.filter { (pkg, entry) -> pkg.isNotBlank() && entry.packageName.isNotBlank() })
    }

    @JvmOverloads
    fun isVersionMarkedIncompatible(packageName: String, versionCode: Long, versionName: String = ""): Boolean {
        val pkg = packageName.trim()
        if (pkg.isBlank()) return false
        val codeKey = if (versionCode > 0L) "$pkg:$versionCode" else null
        val versionKey = versionName.trim().takeIf { it.isNotBlank() }?.let { "$pkg:v:$it" }
        if (codeKey == null && versionKey == null) return false
        val keySet = cachedIncompatibleVersionKeySet ?: synchronized(lock) {
            cachedIncompatibleVersionKeySet ?: runCatching { incompatibleVersionKeys.get() }
                .getOrDefault(emptyList())
                .toHashSet()
                .also { cachedIncompatibleVersionKeySet = it }
        }
        return (codeKey != null && codeKey in keySet) || (versionKey != null && versionKey in keySet)
    }

    fun readPersistedUpdateFailuresSafe(
        nowMs: Long = System.currentTimeMillis()
    ): List<com.apkup.data.ui.UpdateFailure> = synchronized(lock) {
        val raw = runCatching { backend.getString(KEY_PERSISTED_UPDATE_FAILURES, null) }.getOrNull()
        if (raw.isNullOrBlank()) return@synchronized emptyList()

        val parsedArray = runCatching {
            com.google.gson.JsonParser.parseString(raw).takeIf { it.isJsonArray }?.asJsonArray
        }.getOrNull()
        if (parsedArray == null) {
            runCatching { backend.putString(KEY_PERSISTED_UPDATE_FAILURES, "[]") }
            return@synchronized emptyList()
        }

        val validByKey = LinkedHashMap<String, com.apkup.data.ui.UpdateFailure>()
        var droppedAny = false
        for (element in parsedArray) {
            val dto = runCatching {
                if (element == null || !element.isJsonObject) {
                    null
                } else {
                    gson.fromJson(element, com.apkup.data.ui.PersistedUpdateFailure::class.java)
                }
            }.getOrNull()
            val failure = com.apkup.data.ui.FailurePersistenceSanitizer.fromPersisted(dto)
            if (failure == null || nowMs - failure.timestampMs > UPDATE_FAILURE_RETENTION_MS) {
                droppedAny = true
                continue
            }
            val existing = validByKey[failure.stableKey]
            if (existing == null || failure.timestampMs >= existing.timestampMs) {
                validByKey[failure.stableKey] = failure
            } else {
                droppedAny = true
            }
        }

        val bounded = validByKey.values
            .sortedByDescending { it.timestampMs }
            .take(MAX_PERSISTED_UPDATE_FAILURES)
        if (droppedAny || bounded.size != validByKey.size) {
            writePersistedUpdateFailuresInternal(bounded, nowMs)
        }
        bounded
    }

    fun writePersistedUpdateFailures(
        failures: Collection<com.apkup.data.ui.UpdateFailure>,
        nowMs: Long = System.currentTimeMillis()
    ) = synchronized(lock) {
        writePersistedUpdateFailuresInternal(failures, nowMs)
    }

    private fun writePersistedUpdateFailuresInternal(
        failures: Collection<com.apkup.data.ui.UpdateFailure>,
        nowMs: Long
    ) {
        val deduped = LinkedHashMap<String, com.apkup.data.ui.PersistedUpdateFailure>()
        val sanitized = failures
            .asSequence()
            .filter { nowMs - it.timestampMs <= UPDATE_FAILURE_RETENTION_MS }
            .sortedByDescending { it.timestampMs }
            .mapNotNull { com.apkup.data.ui.FailurePersistenceSanitizer.toPersisted(it) }
        for (entry in sanitized) {
            val key = entry.packageName?.trim().orEmpty().ifBlank { "id:${entry.updateId}" }
            if (key !in deduped) {
                deduped[key] = entry
                if (deduped.size >= MAX_PERSISTED_UPDATE_FAILURES) break
            }
        }
        runCatching {
            val payload = gson.toJson(deduped.values.toList())
            backend.putString(KEY_PERSISTED_UPDATE_FAILURES, payload)
        }
    }

    /**
     * Resets all external AI agent and automation flags to their safe disabled defaults.
     */
    fun resetAgentAutomationDefaults() = synchronized(lock) {
        agentAutomationMasterEnabled.put(false)
        broadcastAutomationEnabled.put(false)
        agentAutomationReadCheckEnabled.put(false)
        agentAutomationInteractiveAskEnabled.put(false)
        agentAutomationInstallOnCommandEnabled.put(false)
    }
}
