package com.apkup.viewmodel

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.repomapping.RepoUrlParser
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppSourceGroup
import com.apkup.data.ui.AppSourceSubFilter
import com.apkup.data.ui.AppStatusFilter
import com.apkup.data.ui.AppsFilterState
import com.apkup.data.ui.AppsQuickFilter
import com.apkup.data.ui.AppsSortOrder
import com.apkup.data.ui.AppsUiState
import com.apkup.data.ui.WatchedAppEntry
import com.apkup.data.ui.filterAndSortInstalledApps
import com.apkup.prefs.Prefs
import com.apkup.repository.AppsRepository
import com.apkup.repository.RepoMappingManager
import com.apkup.util.ApkIntegrityVerifier
import com.apkup.util.AppDiskUsage
import com.apkup.util.AppDiskUsageCalculator
import com.apkup.util.Badger
import com.apkup.util.ExternalUpdateTracker
import com.apkup.util.UsageStatsPermissionHelper
import com.apkup.util.launchWithMutex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class AppsViewModel(
	private val repository: AppsRepository,
	private val prefs: Prefs,
	private val badger: Badger,
	private val repoMappingManager: RepoMappingManager? = null,
	internal val appsLoader: (suspend (Boolean) -> Result<List<AppInstalled>>)? = null
) : ViewModel() {

	enum class ScopeTab {
		USER,
		SYSTEM
	}

	enum class ShareAppsScope {
		USER,
		SYSTEM,
		ALL
	}

	enum class WatchAppAddResult {
		SUCCESS,
		INVALID_PACKAGE,
		INVALID_REPO
	}

	private val mutex = Mutex()
	private val state = MutableStateFlow<AppsUiState>(buildLoadingState())
	private val searchQueryState = MutableStateFlow("")
	private val quickFilterState = MutableStateFlow(AppsQuickFilter.ALL)
	private val filterStateFlow = MutableStateFlow(AppsFilterState())
	private val scopeTabState = MutableStateFlow(ScopeTab.USER)
	private val viewModeState = MutableStateFlow(prefs.appsViewMode.get().ifBlank { "list" })
	private val diskUsageByPackageState = MutableStateFlow<Map<String, AppDiskUsage>>(emptyMap())
	private val isLoadingDiskUsageState = MutableStateFlow(false)
	private val hasUsageStatsPermissionState = MutableStateFlow(false)
	@Volatile
	private var diskUsageCachedWithPermission: Boolean? = null
	@Volatile
	private var lastKnownAppFingerprints: Map<String, Pair<Long, String>> = emptyMap()
	private val diskUsageJobLock = Any()
	private var diskUsageJob: Job? = null
	private var activeDiskUsageRequestKey: Pair<Set<String>, Boolean>? = null

	val showSystemAppsFlow: StateFlow<Boolean> = prefs.showSystemAppsFlow
	val customRepoBindingsFlow: StateFlow<Map<String, RepoBinding>> = prefs.customRepoBindingsFlow
	val lastInstalledUpdateSourcesFlow: StateFlow<Map<String, String>> = prefs.lastInstalledUpdateSourcesFlow

	init {
		viewModelScope.launch {
			prefs.showSystemAppsFlow.collect {
				refresh(false)
			}
		}
	}

	fun state(): StateFlow<AppsUiState> = state
	fun searchQuery(): StateFlow<String> = searchQueryState
	fun quickFilter(): StateFlow<AppsQuickFilter> = quickFilterState
	fun filterState(): StateFlow<AppsFilterState> = filterStateFlow
	fun scopeTab(): StateFlow<ScopeTab> = scopeTabState
	fun viewMode(): StateFlow<String> = viewModeState
	fun diskUsageByPackage(): StateFlow<Map<String, AppDiskUsage>> = diskUsageByPackageState
	fun isLoadingDiskUsage(): StateFlow<Boolean> = isLoadingDiskUsageState
	fun hasUsageStatsPermission(): StateFlow<Boolean> = hasUsageStatsPermissionState
	fun watchedApps(): StateFlow<List<WatchedAppEntry>> = prefs.watchedAppsFlow
	fun pinnedAppSources(): StateFlow<Map<String, String>> = prefs.pinnedAppSourcesFlow
	fun manualAppSourceOverridesFlow(): StateFlow<Map<String, String>> = prefs.manualAppSourceOverridesFlow
	fun appPreReleaseOverrides(): StateFlow<Map<String, String>> = prefs.appPreReleaseOverridesFlow

	fun getPinnedAppSource(packageName: String): String? = prefs.getPinnedAppSource(packageName)

	fun pinAppSource(packageName: String, sourceKey: String?) {
		prefs.pinAppSource(packageName, sourceKey)
	}

	fun setManualAppSourceOverride(packageName: String, subFilter: com.apkup.data.ui.AppSourceSubFilter?) {
		prefs.setManualAppSourceOverride(packageName, subFilter?.name)
	}

	fun getAppPreReleaseOverride(packageName: String): String = prefs.getAppPreReleaseOverride(packageName)

	fun setAppPreReleaseOverride(packageName: String, mode: String?) {
		prefs.setAppPreReleaseOverride(packageName, mode)
	}

	fun getAppsSortOrder(): AppsSortOrder = runCatching {
		AppsSortOrder.valueOf(prefs.appsSortOrder.get())
	}.getOrDefault(AppsSortOrder.NAME_ASC)

	fun setAppsSortOrder(order: AppsSortOrder) {
		prefs.appsSortOrder.put(order.name)
	}

	fun refreshUsageStatsPermission(context: Context): Boolean {
		val granted = UsageStatsPermissionHelper.hasUsageStatsPermission(context)
		return applyUsageStatsPermissionResult(granted)
	}

	suspend fun refreshUsageStatsPermissionAsync(context: Context): Boolean {
		val granted = UsageStatsPermissionHelper.hasUsageStatsPermissionAsync(context)
		return applyUsageStatsPermissionResult(granted)
	}

	private fun applyUsageStatsPermissionResult(granted: Boolean): Boolean {
		val previous = hasUsageStatsPermissionState.value
		hasUsageStatsPermissionState.value = granted
		if (diskUsageCachedWithPermission != null && diskUsageCachedWithPermission != granted) {
			synchronized(diskUsageJobLock) {
				diskUsageJob?.cancel()
				diskUsageJob = null
				activeDiskUsageRequestKey = null
			}
			diskUsageCachedWithPermission = null
			diskUsageByPackageState.value = emptyMap()
		}
		return granted != previous
	}

	fun ensureDiskUsageLoaded(
		context: Context,
		packageNames: Collection<String>,
		forceRefresh: Boolean = false
	) {
		val appContext = context.applicationContext ?: context
		val targetPackages = packageNames.filter { it.isNotBlank() }.distinct()
		if (targetPackages.isEmpty()) return

		viewModelScope.launch(Dispatchers.IO) {
			val granted = UsageStatsPermissionHelper.hasUsageStatsPermissionAsync(appContext)
			hasUsageStatsPermissionState.value = granted

			val existing = diskUsageByPackageState.value
			val permissionChanged = diskUsageCachedWithPermission != null && diskUsageCachedWithPermission != granted
			val missingPackages = if (forceRefresh || permissionChanged || diskUsageCachedWithPermission == null) {
				targetPackages
			} else {
				targetPackages.filterNot { it in existing }
			}
			if (missingPackages.isEmpty()) return@launch

			val requestKey = missingPackages.toSet() to granted
			val jobToStart = synchronized(diskUsageJobLock) {
				val currentJob = diskUsageJob
				val currentKey = activeDiskUsageRequestKey
				if (!forceRefresh && currentJob?.isActive == true && currentKey != null &&
					currentKey.second == granted && requestKey.first.all { it in currentKey.first }
				) {
					return@synchronized null
				}
				currentJob?.cancel()
				activeDiskUsageRequestKey = requestKey
				val newJob = viewModelScope.launch(Dispatchers.IO) {
					isLoadingDiskUsageState.value = true
					try {
						val queried = AppDiskUsageCalculator.queryAllAppDiskUsage(
							context = appContext,
							packageNames = missingPackages,
							hasUsageStatsPermission = granted
						)
						val base = if (forceRefresh || permissionChanged) emptyMap() else diskUsageByPackageState.value
						diskUsageByPackageState.value = base + queried
						diskUsageCachedWithPermission = granted
					} finally {
						synchronized(diskUsageJobLock) {
							if (activeDiskUsageRequestKey == requestKey) {
								activeDiskUsageRequestKey = null
								isLoadingDiskUsageState.value = false
							}
						}
					}
				}
				diskUsageJob = newJob
				newJob
			}
			jobToStart?.join()
		}
	}

	fun loadSingleAppDiskUsage(context: Context, packageName: String) {
		if (packageName.isBlank()) return
		val appContext = context.applicationContext ?: context
		viewModelScope.launch(Dispatchers.IO) {
			val granted = UsageStatsPermissionHelper.hasUsageStatsPermissionAsync(appContext)
			hasUsageStatsPermissionState.value = granted
			if (diskUsageCachedWithPermission == granted && packageName in diskUsageByPackageState.value) {
				return@launch
			}
			val usage = AppDiskUsageCalculator.queryAppDiskUsage(
				context = appContext,
				packageName = packageName,
				hasUsageStatsPermission = granted
			)
			if (usage != null) {
				val base = if (diskUsageCachedWithPermission != null && diskUsageCachedWithPermission != granted) {
					emptyMap()
				} else {
					diskUsageByPackageState.value
				}
				diskUsageByPackageState.value = base + (packageName to usage)
				diskUsageCachedWithPermission = granted
			}
		}
	}

	fun invalidateDiskUsageCache() {
		synchronized(diskUsageJobLock) {
			diskUsageJob?.cancel()
			diskUsageJob = null
			activeDiskUsageRequestKey = null
		}
		isLoadingDiskUsageState.value = false
		diskUsageCachedWithPermission = null
		lastKnownAppFingerprints = emptyMap()
		diskUsageByPackageState.value = emptyMap()
	}

	fun addWatchedApp(
		packageName: String,
		appName: String = "",
		repoUrlOrSlug: String = "",
		platformType: String = ""
	): Boolean = addWatchedAppDetailed(
		packageName = packageName,
		appName = appName,
		repoUrlOrSlug = repoUrlOrSlug,
		platformType = platformType
	) == WatchAppAddResult.SUCCESS

	fun addWatchedAppDetailed(
		packageName: String,
		appName: String = "",
		repoUrlOrSlug: String = "",
		platformType: String = ""
	): WatchAppAddResult {
		val pkg = packageName.trim()
		if (!ApkIntegrityVerifier.isValidPackageName(pkg)) {
			return WatchAppAddResult.INVALID_PACKAGE
		}
		val repoInput = repoUrlOrSlug.trim()
		if (repoInput.isNotBlank()) {
			val binding = RepoUrlParser.parseRepoUrl(
				input = repoInput,
				hintSource = platformType.ifBlank { null },
				allowLanHosts = true
			) ?: return WatchAppAddResult.INVALID_REPO
			if (repoMappingManager != null) {
				repoMappingManager.setCustomBinding(pkg, binding)
			} else {
				val bindings = prefs.readCustomRepoBindingsSafe().toMutableMap()
				bindings[pkg] = binding
				prefs.writeCustomRepoBindings(bindings)
			}
		}
		prefs.addWatchedApp(
			WatchedAppEntry(
				packageName = pkg,
				appName = appName.trim().ifBlank { pkg },
				addedAtMillis = System.currentTimeMillis()
			)
		)
		refresh(false)
		return WatchAppAddResult.SUCCESS
	}

	fun removeWatchedApp(packageName: String) {
		prefs.removeWatchedApp(packageName)
		refresh(false)
	}

	fun getMappedPackages(): Set<String> =
		repoMappingManager?.getMappedPackages().orEmpty() + prefs.readCustomRepoBindingsSafe().keys

	fun getKnownBindings(): Map<String, RepoBinding> =
		repoMappingManager?.getKnownBindings().orEmpty()

	fun setSearchQuery(query: String) {
		searchQueryState.value = query
	}

	fun setQuickFilter(filter: AppsQuickFilter) {
		quickFilterState.value = filter
	}

	fun toggleSourceSubFilter(sub: AppSourceSubFilter) {
		val current = filterStateFlow.value
		val updated = if (sub in current.selectedSources) {
			current.selectedSources - sub
		} else {
			current.selectedSources + sub
		}
		filterStateFlow.value = current.copy(selectedSources = updated)
	}

	fun toggleSourceGroup(group: AppSourceGroup, availableSubs: List<AppSourceSubFilter>) {
		val groupSubs = availableSubs.filter { it.group == group }.toSet()
		if (groupSubs.isEmpty()) return
		val current = filterStateFlow.value
		val allSelected = groupSubs.all { it in current.selectedSources }
		val updated = if (allSelected) {
			current.selectedSources - groupSubs
		} else {
			current.selectedSources + groupSubs
		}
		filterStateFlow.value = current.copy(selectedSources = updated)
	}

	fun toggleStatusFilter(flag: AppStatusFilter) {
		val current = filterStateFlow.value
		val updated = if (flag in current.selectedFlags) {
			current.selectedFlags - flag
		} else {
			current.selectedFlags + flag
		}
		filterStateFlow.value = current.copy(selectedFlags = updated)
	}

	fun clearFilters() {
		filterStateFlow.value = AppsFilterState()
		quickFilterState.value = AppsQuickFilter.ALL
	}

	fun clearSourceFilters() {
		filterStateFlow.value = filterStateFlow.value.copy(selectedSources = emptySet())
	}

	fun clearStatusFilters() {
		filterStateFlow.value = filterStateFlow.value.copy(selectedFlags = emptySet())
	}

	fun focusWatchlist() {
		scopeTabState.value = ScopeTab.USER
		filterStateFlow.value = AppsFilterState(selectedFlags = setOf(AppStatusFilter.WATCHED))
		quickFilterState.value = AppsQuickFilter.ALL
	}

	fun focusPackageSearch(packageName: String) {
		val normalized = packageName.trim()
		if (normalized.isNotEmpty()) {
			searchQueryState.value = normalized
		}
	}

	fun setScopeTab(tab: ScopeTab) {
		scopeTabState.value = tab
	}

	fun setViewMode(mode: String) {
		viewModeState.value = mode
		prefs.appsViewMode.put(mode)
	}

	fun refresh(load: Boolean = true) = viewModelScope.launchWithMutex(mutex, Dispatchers.IO) {
		refreshAndGetLocked(load)
	}

	suspend fun refreshAndGet(load: Boolean = false) = withContext(Dispatchers.IO) {
		mutex.withLock { refreshAndGetLocked(load) }
	}

	@Suppress("SENSELESS_COMPARISON")
	private suspend fun refreshAndGetLocked(load: Boolean): Result<List<AppInstalled>> {
		if (load) state.value = buildLoadingState()
		badger.changeAppsBadge("")
		val result = repository.getApps().map { installedApps ->
			ExternalUpdateTracker.reconcileInstalledApps(installedApps, prefs)
			val installedPackages = installedApps.mapTo(HashSet()) { it.packageName }
			val watchedOnlyApps = prefs.readWatchedAppsSafe()
				.mapNotNull { entry ->
					val safePkg = (entry.packageName as String?)?.trim().orEmpty()
					if (safePkg.isBlank() || safePkg in installedPackages) return@mapNotNull null
					val safeName = (entry.appName as String?)?.trim().orEmpty()
					AppInstalled(
						name = safeName.ifBlank { safePkg },
						packageName = safePkg,
						version = "",
						versionCode = -1L,
						signatureSha256 = "",
						isWatchedOnly = true
					)
				}
			installedApps + watchedOnlyApps
		}
		result.onSuccess { apps ->
			val nextFingerprints = HashMap<String, Pair<Long, String>>(apps.size)
			for (app in apps) {
				if (!app.isWatchedOnly) {
					nextFingerprints[app.packageName] = app.versionCode to app.version
				}
			}
			val previousFingerprints = lastKnownAppFingerprints
			val existingCache = diskUsageByPackageState.value
			if (existingCache.isNotEmpty()) {
				val retainedCache = existingCache.filterKeys { pkg ->
					val nextFp = nextFingerprints[pkg]
					nextFp != null && (previousFingerprints.isEmpty() || previousFingerprints[pkg] == nextFp)
				}
				if (retainedCache.size != existingCache.size) {
					diskUsageByPackageState.value = retainedCache
				}
			}
			lastKnownAppFingerprints = nextFingerprints
			state.value = AppsUiState.Success(apps)
			badger.changeAppsBadge("")
		}.onFailure { ex ->
			state.value = AppsUiState.Error
			badger.changeAppsBadge("!")
			Log.e("InstalledViewModel", "Could not load installed apps (${ex.javaClass.simpleName})")
		}
		return result
	}

	fun ignore(packageName: String) = viewModelScope.launchWithMutex(mutex, Dispatchers.IO) {
		prefs.toggleIgnoredApp(packageName)
		refreshAndGetLocked(false)
	}

	fun setAppsIgnored(packageNames: Collection<String>, ignored: Boolean) =
		viewModelScope.launchWithMutex(mutex, Dispatchers.IO) {
			if (packageNames.isEmpty()) return@launchWithMutex
			prefs.setIgnoredApps(packageNames, ignored)
			refreshAndGetLocked(false)
		}

	suspend fun loadAppsForShare(
		scope: ShareAppsScope,
		sortOrder: AppsSortOrder
	): List<AppInstalled> = withContext(Dispatchers.IO) {
		val includeSystem = scope != ShareAppsScope.USER
		val installed = (appsLoader?.invoke(includeSystem) ?: repository.getApps(includeSystem = includeSystem))
			.getOrDefault(emptyList())
		val scoped = when (scope) {
			ShareAppsScope.USER -> installed.filterNot { it.isSystemApp }
			ShareAppsScope.SYSTEM -> installed.filter { it.isSystemApp }
			ShareAppsScope.ALL -> installed
		}
		filterAndSortInstalledApps(
			apps = scoped,
			searchQuery = "",
			quickFilter = AppsQuickFilter.ALL,
			sortOrder = sortOrder,
			diskUsageByPackage = diskUsageByPackageState.value,
			mappedPackages = getMappedPackages()
		)
	}

	private fun buildLoadingState() = AppsUiState.Loading

}
