package com.apkup.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkManager
import com.apkup.BuildConfig
import com.apkup.R
import com.apkup.appfunctions.AgentServiceComponentController
import com.apkup.data.fdroid.FDroidRepoConfig
import com.apkup.data.fdroid.FDroidRepoError
import com.apkup.data.fdroid.FDroidRepoValidationException
import com.apkup.data.obtainium.ObtainiumImportPreview
import com.apkup.data.obtainium.ObtainiumItemOutcome
import com.apkup.data.obtainium.ObtainiumManager
import com.apkup.data.obtainium.ObtainiumWatchedSourceType
import com.apkup.data.repomapping.ReleaseAssetFilter
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.snack.TextSnack
import com.apkup.data.starred.ApkProbeResult
import com.apkup.data.starred.StarredFetchResult
import com.apkup.data.starred.StarredForge
import com.apkup.data.starred.StarredImportCandidate
import com.apkup.data.starred.StarredReposManager
import com.apkup.data.ui.ApkUpBackupConfig
import com.apkup.data.ui.BackgroundCheckInterval
import com.apkup.data.ui.CustomFDroidRepo
import com.apkup.data.ui.IgnoredVersionEntry
import com.apkup.data.ui.ShizukuSetupStatus
import com.apkup.data.ui.SilentInstallMethod
import com.apkup.data.ui.SourcePriorityKeys
import com.apkup.data.ui.WatchedAppEntry
import com.apkup.data.ui.isPersistableStoreOrigin
import com.apkup.prefs.Prefs
import com.apkup.repository.RepoHostValidator
import com.apkup.repository.RepoMappingManager
import com.apkup.ui.theme.THEME_ACCESSIBILITY
import com.apkup.ui.theme.THEME_SYSTEM
import com.apkup.ui.theme.isDarkTheme
import com.apkup.util.ApkIntegrityVerifier
import com.apkup.util.AppJournal
import com.apkup.util.AppLocaleManager
import com.apkup.util.SessionInstaller
import com.apkup.util.SnackBar
import com.apkup.util.SolarScheduleCalculator
import com.apkup.util.Stringer
import com.apkup.util.Themer
import com.apkup.util.UpdatesNotification
import com.apkup.worker.ShizukuAutoUpdateWorker
import com.apkup.worker.UpdatesWorker
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.Reader

sealed class TokenValidationResult {
	data class Valid(
		val username: String,
		val rateLimitRemaining: String? = null,
		val rateLimitTotal: String? = null
	) : TokenValidationResult()

	data class Invalid(val httpCode: Int) : TokenValidationResult()
	data class Error(val message: String) : TokenValidationResult()
}

enum class CustomFDroidAddResult {
	SUCCESS,
	INVALID_URL,
	DISALLOWED_HOST,
	INVALID_FINGERPRINT
}

data class BackupImportResult(
	val success: Boolean,
	val rootResetForSecurity: Boolean = false
)

sealed class SettingsImportPreview {
	data class Obtainium(val preview: ObtainiumImportPreview) : SettingsImportPreview()
	data object ObtainiumInvalid : SettingsImportPreview()
	data class AppWatcher(val summary: com.apkup.util.AppWatcherImportSummary) : SettingsImportPreview()
	data object AppWatcherInvalid : SettingsImportPreview()
	data class ApkUpBackup(
		val rawJson: String,
		val diff: SettingsViewModel.BackupDiffPreview
	) : SettingsImportPreview()
	data class RawFallback(val rawJson: String) : SettingsImportPreview()
}

class SettingsViewModel(
	private val prefs: Prefs,
	@Suppress("UNUSED_PARAMETER")
	notification: UpdatesNotification? = null,
	private val workManager: WorkManager? = null,
	private val themer: Themer? = null,
	private val sessionInstaller: SessionInstaller? = null,
	private val snackBar: SnackBar? = null,
	private val stringer: Stringer? = null,
	private val gson: Gson = GsonBuilder().setPrettyPrinting().create(),
	private val okHttpClient: OkHttpClient = OkHttpClient(),
	private val repoMappingManager: RepoMappingManager? = null,
	private val appJournal: AppJournal? = null,
	private val rollbackBackupManager: com.apkup.util.RollbackBackupManager? = null
) : ViewModel() {

	companion object {
		const val MAX_BACKUP_JSON_CHARS = 10 * 1024 * 1024
		private const val MAX_AUTH_RESPONSE_CHARS = 65_536
		private val APKUP_BACKUP_SPECIFIC_KEYS = setOf(
			"exportedAtMillis",
			"ignoredApps",
			"ignoredVersions",
			"ignoredVersionEntries",
			"showSystemApps",
			"useApkMirror",
			"directApkMirrorDownloads",
			"usePlay",
			"playStoreRegion",
			"useIzzyOnDroid",
			"useGitHub",
			"useGitLab",
			"useCodeberg",
			"useCustomFDroidRepos",
			"customFDroidRepos",
			"watchedApps",
			"customRepoBindings",
			"fdroidRepos",
			"enableBackgroundChecks",
			"backgroundCheckIntervalHours",
			"theme",
			"useShizukuInstaller",
			"useRootInstaller",
			"autoInstallUpdates",
			"autoInstallWifiOnly",
			"autoInstallChargingOnly",
			"autoUpdateDeferMode",
			"downloadWifiOnly",
			"downloadChargingOnly",
			"backgroundCheckWifiOnly",
			"customDownloadFolderUri",
			"updateHistory",
			"sourcePriorityOrder",
			"pinnedAppSources",
			"includePreReleasesGlobal",
			"preReleaseChannels",
			"appPreReleaseOverrides",
			"autoUpdateWindowEnabled",
			"autoUpdateWindowMode",
			"autoUpdateWindowStartMinutes",
			"autoUpdateWindowEndMinutes",
			"enableRollbackBackups",
			"rollbackMaxBudgetMb",
			"rollbackMaxAgeDays",
			"includeSelfUpdatePreReleases",
			"a11yThemeSubMode",
			"a11ySunriseMinutes",
			"a11ySunsetMinutes",
			"a11yAccessibleUi",
			"appsGridColumns",
			"manualAppSourceOverrides",
			"originalInstallOrigins",
			"lastInstalledUpdateSources"
		)
	}

	private val ignoredVersionsFlow = MutableStateFlow(buildIgnoredVersionEntries())
	private val ignoredAppsFlow = MutableStateFlow(prefs.ignoredApps.get())
	private val shizukuSetupStatusFlow = MutableStateFlow(
		sessionInstaller?.getShizukuSetupStatus() ?: ShizukuSetupStatus()
	)
	private val shizukuEnabledFlow = MutableStateFlow(prefs.useShizukuInstaller.get())
	private val rootEnabledFlow = MutableStateFlow(prefs.useRootInstaller.get())

	val sourcePriorityOrderFlow: StateFlow<List<String>> = prefs.sourcePriorityOrderFlow
	val showSystemAppsFlow: StateFlow<Boolean> = prefs.showSystemAppsFlow

	fun getSourcePriorityOrder(): List<String> = prefs.readSourcePriorityOrderSafe()

	fun moveSourcePriority(index: Int, delta: Int) {
		val current = prefs.readSourcePriorityOrderSafe().toMutableList()
		val target = index + delta
		if (index !in current.indices || target !in current.indices) return
		val item = current.removeAt(index)
		current.add(target, item)
		prefs.writeSourcePriorityOrder(current)
	}

	fun resetSourcePriorityOrder() {
		prefs.writeSourcePriorityOrder(SourcePriorityKeys.DEFAULT_ORDER)
	}
	private val rootAvailableFlow = MutableStateFlow<Boolean?>(null)
	private val isCheckingRootFlow = MutableStateFlow(false)
	private val shizukuPermissionDeniedFlow = MutableStateFlow(false)
	private val customDownloadFolderUriFlow = MutableStateFlow(prefs.customDownloadFolderUri.get())
	private val showShizukuSetupSheetFlow = MutableStateFlow(false)
	private var pendingEnableOnReady = false
	private var unregisterShizukuListeners: (() -> Unit)? = null

	val fdroidReposFlow: StateFlow<List<FDroidRepoConfig>> = prefs.fdroidReposFlow
	val githubTokenFlow: StateFlow<String> = prefs.githubTokenFlow
	val gitlabTokenFlow: StateFlow<String> = prefs.gitlabTokenFlow
	val codebergTokenFlow: StateFlow<String> = prefs.codebergTokenFlow

	private val _agentAutomationMasterEnabledFlow = MutableStateFlow(prefs.agentAutomationMasterEnabled.get())
	val agentAutomationMasterEnabledFlow: StateFlow<Boolean> = _agentAutomationMasterEnabledFlow.asStateFlow()

	private val _broadcastAutomationEnabledFlow = MutableStateFlow(prefs.broadcastAutomationEnabled.get())
	val broadcastAutomationEnabledFlow: StateFlow<Boolean> = _broadcastAutomationEnabledFlow.asStateFlow()

	private val _agentAutomationReadCheckEnabledFlow = MutableStateFlow(prefs.agentAutomationReadCheckEnabled.get())
	val agentAutomationReadCheckEnabledFlow: StateFlow<Boolean> = _agentAutomationReadCheckEnabledFlow.asStateFlow()

	private val _agentAutomationInteractiveAskEnabledFlow = MutableStateFlow(prefs.agentAutomationInteractiveAskEnabled.get())
	val agentAutomationInteractiveAskEnabledFlow: StateFlow<Boolean> = _agentAutomationInteractiveAskEnabledFlow.asStateFlow()

	private val _agentAutomationInstallOnCommandEnabledFlow = MutableStateFlow(prefs.agentAutomationInstallOnCommandEnabled.get())
	val agentAutomationInstallOnCommandEnabledFlow: StateFlow<Boolean> = _agentAutomationInstallOnCommandEnabledFlow.asStateFlow()

	fun setAgentAutomationMasterEnabled(context: Context, enabled: Boolean) {
		prefs.agentAutomationMasterEnabled.put(enabled)
		_agentAutomationMasterEnabledFlow.value = enabled
		AgentServiceComponentController.syncServiceEnabled(context, enabled)
	}

	fun setBroadcastAutomationEnabled(context: Context, enabled: Boolean) {
		prefs.broadcastAutomationEnabled.put(enabled)
		_broadcastAutomationEnabledFlow.value = enabled
		AgentServiceComponentController.syncAutomationReceiverEnabled(context, enabled)
	}

	fun setAgentAutomationReadCheckEnabled(enabled: Boolean) {
		prefs.agentAutomationReadCheckEnabled.put(enabled)
		_agentAutomationReadCheckEnabledFlow.value = enabled
	}

	fun setAgentAutomationInteractiveAskEnabled(enabled: Boolean) {
		prefs.agentAutomationInteractiveAskEnabled.put(enabled)
		_agentAutomationInteractiveAskEnabledFlow.value = enabled
	}

	fun setAgentAutomationInstallOnCommandEnabled(enabled: Boolean) {
		prefs.agentAutomationInstallOnCommandEnabled.put(enabled)
		_agentAutomationInstallOnCommandEnabledFlow.value = enabled
	}

	init {
		val initialMethod = when {
			prefs.useShizukuInstaller.get() -> SilentInstallMethod.SHIZUKU
			prefs.useRootInstaller.get() -> SilentInstallMethod.ROOT
			else -> SilentInstallMethod.STANDARD
		}
		applySilentInstallMethod(initialMethod)
		unregisterShizukuListeners = sessionInstaller?.observeShizukuEvents(
			onPermissionResult = { granted ->
				val latest = sessionInstaller.getShizukuSetupStatus()
				shizukuSetupStatusFlow.value = latest
				if (granted && latest.isReady) {
					shizukuPermissionDeniedFlow.value = false
					applySilentInstallMethod(SilentInstallMethod.SHIZUKU)
					pendingEnableOnReady = false
					showShizukuSetupSheetFlow.value = false
				} else {
					if (!granted) {
						pendingEnableOnReady = false
						shizukuPermissionDeniedFlow.value = true
					}
					if (!latest.isReady && (prefs.useShizukuInstaller.get() || shizukuEnabledFlow.value)) {
						val fallbackMethod = if (prefs.useRootInstaller.get()) {
							SilentInstallMethod.ROOT
						} else {
							SilentInstallMethod.STANDARD
						}
						applySilentInstallMethod(fallbackMethod)
					}
				}
			},
			onBinderChanged = {
				refreshShizukuStatus()
			}
		)
	}

	private fun applySilentInstallMethod(method: SilentInstallMethod) {
		when (method) {
			SilentInstallMethod.STANDARD -> {
				prefs.useShizukuInstaller.put(false)
				shizukuEnabledFlow.value = false
				prefs.useRootInstaller.put(false)
				rootEnabledFlow.value = false
				prefs.autoInstallUpdates.put(false)
				workManager?.let { ShizukuAutoUpdateWorker.cancel(it) }
			}
			SilentInstallMethod.SHIZUKU -> {
				prefs.useShizukuInstaller.put(true)
				shizukuEnabledFlow.value = true
				prefs.useRootInstaller.put(false)
				rootEnabledFlow.value = false
			}
			SilentInstallMethod.ROOT -> {
				prefs.useShizukuInstaller.put(false)
				shizukuEnabledFlow.value = false
				prefs.useRootInstaller.put(true)
				rootEnabledFlow.value = true
			}
		}
	}

	override fun onCleared() {
		unregisterShizukuListeners?.invoke()
		unregisterShizukuListeners = null
		super.onCleared()
	}

	fun ignoredVersions(): StateFlow<List<IgnoredVersionEntry>> = ignoredVersionsFlow
	fun shizukuEnabled(): StateFlow<Boolean> = shizukuEnabledFlow
	fun rootEnabled(): StateFlow<Boolean> = rootEnabledFlow
	fun rootAvailable(): StateFlow<Boolean?> = rootAvailableFlow
	fun isCheckingRoot(): StateFlow<Boolean> = isCheckingRootFlow
	fun shizukuPermissionDenied(): StateFlow<Boolean> = shizukuPermissionDeniedFlow
	fun customDownloadFolderUri(): StateFlow<String> = customDownloadFolderUriFlow
	fun shizukuSetupStatus(): StateFlow<ShizukuSetupStatus> = shizukuSetupStatusFlow
	fun showShizukuSetupSheet(): StateFlow<Boolean> = showShizukuSetupSheetFlow

	fun getUseRootInstaller(): Boolean = rootEnabledFlow.value

	fun setUseRootInstaller(enabled: Boolean) {
		if (!enabled) {
			sessionInstaller?.invalidateRootCache()
			val fallbackMethod = if (getUseShizukuInstaller()) {
				SilentInstallMethod.SHIZUKU
			} else {
				SilentInstallMethod.STANDARD
			}
			applySilentInstallMethod(fallbackMethod)
			return
		}
		selectInstallMethod(SilentInstallMethod.ROOT)
	}

	fun refreshRootStatus(interactive: Boolean = true) {
		if (isCheckingRootFlow.value) return
		sessionInstaller?.invalidateRootCache()
		isCheckingRootFlow.value = true
		rootAvailableFlow.value = null
		viewModelScope.launch(Dispatchers.IO) {
			try {
				val available = sessionInstaller?.testRootAvailability(
					forceRefresh = true,
					interactive = interactive
				) ?: false
				rootAvailableFlow.value = available
			} finally {
				isCheckingRootFlow.value = false
			}
		}
	}

	fun getCustomDownloadFolderUri(): String = customDownloadFolderUriFlow.value

	fun setCustomDownloadFolderUri(uriString: String) {
		val cleaned = uriString.trim()
		prefs.customDownloadFolderUri.put(cleaned)
		customDownloadFolderUriFlow.value = cleaned
	}

	fun refreshShizukuStatus() {
		val status = sessionInstaller?.getShizukuSetupStatus() ?: ShizukuSetupStatus()
		shizukuSetupStatusFlow.value = status
		if (status.isReady) {
			shizukuPermissionDeniedFlow.value = false
		}
		if (pendingEnableOnReady && status.isReady) {
			applySilentInstallMethod(SilentInstallMethod.SHIZUKU)
			pendingEnableOnReady = false
			showShizukuSetupSheetFlow.value = false
		} else {
			val currentMethod = when {
				prefs.useShizukuInstaller.get() -> SilentInstallMethod.SHIZUKU
				prefs.useRootInstaller.get() -> SilentInstallMethod.ROOT
				else -> SilentInstallMethod.STANDARD
			}
			applySilentInstallMethod(currentMethod)
		}
	}

	fun getUseShizukuInstaller() = shizukuEnabledFlow.value

	fun setUseShizukuInstaller(requested: Boolean) {
		val status = sessionInstaller?.getShizukuSetupStatus() ?: ShizukuSetupStatus()
		shizukuSetupStatusFlow.value = status
		if (!requested) {
			pendingEnableOnReady = false
			val fallbackMethod = if (getUseRootInstaller()) {
				SilentInstallMethod.ROOT
			} else {
				SilentInstallMethod.STANDARD
			}
			applySilentInstallMethod(fallbackMethod)
			return
		}
		if (!status.isReady) {
			pendingEnableOnReady = true
			showShizukuSetupSheetFlow.value = true
			return
		}
		applySilentInstallMethod(SilentInstallMethod.SHIZUKU)
		pendingEnableOnReady = false
		showShizukuSetupSheetFlow.value = false
	}

	fun selectInstallMethod(
		method: SilentInstallMethod,
		onApplied: (() -> Unit)? = null
	) {
		when (method) {
			SilentInstallMethod.STANDARD -> {
				pendingEnableOnReady = false
				applySilentInstallMethod(SilentInstallMethod.STANDARD)
				onApplied?.invoke()
			}
			SilentInstallMethod.SHIZUKU -> {
				val status = sessionInstaller?.getShizukuSetupStatus() ?: ShizukuSetupStatus()
				shizukuSetupStatusFlow.value = status
				if (status.isReady) {
					applySilentInstallMethod(SilentInstallMethod.SHIZUKU)
					pendingEnableOnReady = false
					showShizukuSetupSheetFlow.value = false
					onApplied?.invoke()
				} else {
					setUseShizukuInstaller(true)
					onApplied?.invoke()
				}
			}
			SilentInstallMethod.ROOT -> {
				if (isCheckingRootFlow.value) return
				sessionInstaller?.invalidateRootCache()
				isCheckingRootFlow.value = true
				rootAvailableFlow.value = null
				viewModelScope.launch(Dispatchers.IO) {
					try {
						val available = sessionInstaller?.testRootAvailability(
							forceRefresh = true,
							interactive = true
						) ?: false
						rootAvailableFlow.value = available
						if (available) {
							pendingEnableOnReady = false
							applySilentInstallMethod(SilentInstallMethod.ROOT)
							notifySnack(R.string.root_installer_enabled_ok)
						} else {
							val fallbackMethod = if (getUseShizukuInstaller()) {
								SilentInstallMethod.SHIZUKU
							} else {
								SilentInstallMethod.STANDARD
							}
							applySilentInstallMethod(fallbackMethod)
							notifySnack(R.string.root_installer_unavailable)
						}
						if (onApplied != null) {
							withContext(Dispatchers.Main) {
								onApplied.invoke()
							}
						}
					} finally {
						isCheckingRootFlow.value = false
					}
				}
			}
		}
	}

	val isImportRunningFlow = MutableStateFlow(false)

	fun runImportAsync(
		onFinished: () -> Unit = {},
		block: () -> Unit
	) {
		if (!isImportRunningFlow.compareAndSet(false, true)) return
		viewModelScope.launch(Dispatchers.IO) {
			try {
				block()
			} finally {
				isImportRunningFlow.value = false
				withContext(Dispatchers.Main) {
					onFinished()
				}
			}
		}
	}

	suspend fun classifyAndPreviewImportJson(
		rawJson: String,
		installedPackages: Set<String>
	): SettingsImportPreview = withContext(Dispatchers.Default) {
		if (rawJson.length > MAX_BACKUP_JSON_CHARS) {
			return@withContext SettingsImportPreview.RawFallback(rawJson)
		}
		val parsedEl = runCatching {
			JsonParser.parseString(rawJson.trim())
		}.getOrNull() ?: return@withContext SettingsImportPreview.RawFallback(rawJson)

		if (parsedEl.isJsonArray) {
			return@withContext if (com.apkup.util.AppWatcherImporter.isAppWatcherJson(rawJson)) {
				val summary = previewAppWatcherJson(rawJson, installedPackages)
				if (summary == null) SettingsImportPreview.AppWatcherInvalid
				else SettingsImportPreview.AppWatcher(summary)
			} else {
				SettingsImportPreview.RawFallback(rawJson)
			}
		}
		if (!parsedEl.isJsonObject) {
			return@withContext SettingsImportPreview.RawFallback(rawJson)
		}
		val parsedObj = parsedEl.asJsonObject
		when {
			ObtainiumManager.isObtainiumJson(rawJson) -> {
				val preview = ObtainiumManager.buildImportPreview(rawJson, installedPackages)
				if (preview == null) SettingsImportPreview.ObtainiumInvalid
				else SettingsImportPreview.Obtainium(preview)
			}
			com.apkup.util.AppWatcherImporter.isAppWatcherJson(rawJson) -> {
				val summary = previewAppWatcherJson(rawJson, installedPackages)
				if (summary == null) SettingsImportPreview.AppWatcherInvalid
				else SettingsImportPreview.AppWatcher(summary)
			}
			else -> {
				val diff = previewBackupJsonFromObject(parsedObj)
				if (diff != null) SettingsImportPreview.ApkUpBackup(rawJson, diff)
				else SettingsImportPreview.RawFallback(rawJson)
			}
		}
	}

	fun applyAutomationPreset(
		preset: com.apkup.data.ui.AutomationPreset,
		onApplied: (() -> Unit)? = null
	) {
		if (preset == com.apkup.data.ui.AutomationPreset.CUSTOM) return
		if (preset == com.apkup.data.ui.AutomationPreset.MANUAL) {
			pendingEnableOnReady = false
			prefs.enableBackgroundChecks.put(false)
			prefs.autoUpdateWindowEnabled.put(false)
			prefs.downloadWifiOnly.put(false)
			prefs.backgroundCheckWifiOnly.put(false)
			prefs.autoInstallWifiOnly.put(false)
			applySilentInstallMethod(SilentInstallMethod.STANDARD)
			workManager?.let {
				UpdatesWorker.cancel(it)
			}
			onApplied?.invoke()
			return
		}

		if (isCheckingRootFlow.value) return

		val status = sessionInstaller?.getShizukuSetupStatus() ?: ShizukuSetupStatus()
		shizukuSetupStatusFlow.value = status
		val applyWithRootFlag: (Boolean) -> Unit = { rootReady ->
			val silentMethod = com.apkup.data.ui.resolveSilentInstallMethod(
				shizukuReady = status.isReady,
				rootAvailable = rootReady
			)
			val isBalanced = preset == com.apkup.data.ui.AutomationPreset.BALANCED
			prefs.enableBackgroundChecks.put(true)
			prefs.backgroundCheckIntervalHours.put(
				if (isBalanced) BackgroundCheckInterval.HOURS_24.hours else BackgroundCheckInterval.HOURS_12.hours
			)
			if (isBalanced) {
				prefs.autoUpdateWindowEnabled.put(false)
				prefs.downloadWifiOnly.put(true)
				prefs.backgroundCheckWifiOnly.put(true)
				prefs.autoInstallWifiOnly.put(true)
			} else {
				prefs.autoUpdateWindowEnabled.put(true)
				prefs.autoUpdateWindowMode.put(com.apkup.data.ui.UpdateWindowMode.ALLOW_ONLY)
				prefs.autoUpdateWindowStartMinutes.put(com.apkup.data.ui.FULL_AUTO_WINDOW_START_MINUTES)
				prefs.autoUpdateWindowEndMinutes.put(com.apkup.data.ui.FULL_AUTO_WINDOW_END_MINUTES)
				prefs.downloadWifiOnly.put(false)
				prefs.backgroundCheckWifiOnly.put(false)
				prefs.autoInstallWifiOnly.put(false)
			}
			pendingEnableOnReady = false
			applySilentInstallMethod(silentMethod)
			setAutoInstallUpdates(silentMethod != SilentInstallMethod.STANDARD)
			if (silentMethod == SilentInstallMethod.STANDARD) {
				notifySnack(
					R.string.automation_preset_fallback_standard,
					com.apkup.data.snack.SnackVisualType.WARNING
				)
			}
			workManager?.let { UpdatesWorker.launch(it, replaceExisting = true) }
			onApplied?.invoke()
		}

		val cachedRoot = rootAvailableFlow.value
		if (status.isReady || cachedRoot != null) {
			applyWithRootFlag(cachedRoot == true)
		} else {
			isCheckingRootFlow.value = true
			viewModelScope.launch(Dispatchers.IO) {
				try {
					val probedRoot = sessionInstaller?.testRootAvailability(
						forceRefresh = false,
						interactive = true
					) ?: false
					rootAvailableFlow.value = probedRoot
					withContext(Dispatchers.Main) {
						applyWithRootFlag(probedRoot)
					}
				} finally {
					isCheckingRootFlow.value = false
				}
			}
		}
	}

	fun requestShizukuPermissionFromSheet() {
		shizukuPermissionDeniedFlow.value = false
		pendingEnableOnReady = true
		val alreadyGranted = sessionInstaller?.requestShizukuPermission() == true
		if (alreadyGranted) {
			refreshShizukuStatus()
		}
	}

	fun openShizukuSetupSheet() {
		shizukuPermissionDeniedFlow.value = false
		showShizukuSetupSheetFlow.value = true
	}

	fun dismissShizukuSetupSheet() {
		pendingEnableOnReady = false
		shizukuPermissionDeniedFlow.value = false
		showShizukuSetupSheetFlow.value = false
	}

	fun refreshIgnoredVersions() {
		ignoredVersionsFlow.value = buildIgnoredVersionEntries()
	}

	private fun buildIgnoredVersionEntries(): List<IgnoredVersionEntry> {
		val ids = prefs.ignoredVersions.get()
		val storedEntries = prefs.readIgnoredVersionEntriesSafe()
		val byId = storedEntries.associateBy { it.id }
		val mappedLegacy = ids.map { id ->
			byId[id] ?: IgnoredVersionEntry(
				id = id,
				packageName = "",
				appName = "ID #$id",
				version = "",
				versionCode = 0L,
				sourceName = ""
			)
		}
		val extraEntries = storedEntries.filter { it.id !in byId.keys || it.id !in ids.toSet() }
		return (mappedLegacy + extraEntries).distinctBy { "${it.id}_${it.packageName}_${it.versionCode}" }
	}

	fun unignoreVersion(id: Int) {
		val ids = prefs.ignoredVersions.get().toMutableList()
		ids.remove(id)
		prefs.ignoredVersions.put(ids)

		val entries = prefs.readIgnoredVersionEntriesSafe().toMutableList()
		entries.removeAll { it.id == id }
		prefs.ignoredVersionEntries.put(entries)

		refreshIgnoredVersions()
	}

	fun clearAllIgnoredVersions() {
		prefs.clearAllIgnoredVersions()
		refreshIgnoredVersions()
	}

	fun ignoredApps(): StateFlow<List<String>> = ignoredAppsFlow

	fun getIgnoreAppsFilterActive(): Boolean = prefs.ignoreAppsFilterActive.get()
	fun setIgnoreAppsFilterActive(active: Boolean, appsViewModel: AppsViewModel, updatesViewModel: UpdatesViewModel) {
		prefs.ignoreAppsFilterActive.put(active)
		refreshIgnoredApps()
		appsViewModel.refresh(false)
		updatesViewModel.syncIgnoredFromPrefs()
	}

	fun getIgnoreVersionsFilterActive(): Boolean = prefs.ignoreVersionsFilterActive.get()
	fun setIgnoreVersionsFilterActive(active: Boolean, updatesViewModel: UpdatesViewModel) {
		prefs.ignoreVersionsFilterActive.put(active)
		refreshIgnoredVersions()
		updatesViewModel.syncIgnoredFromPrefs()
	}

	fun refreshIgnoredApps() {
		ignoredAppsFlow.value = prefs.ignoredApps.get()
	}

	fun unignoreApps(
		packagesToRestore: Set<String>,
		appsViewModel: AppsViewModel,
		updatesViewModel: UpdatesViewModel
	) {
		val current = prefs.ignoredApps.get().toMutableList()
		current.removeAll(packagesToRestore)
		prefs.ignoredApps.put(current)
		refreshIgnoredApps()
		appsViewModel.refresh(false)
		updatesViewModel.syncIgnoredFromPrefs()
	}

	fun ignoreApps(
		packagesToIgnore: Set<String>,
		appsViewModel: AppsViewModel,
		updatesViewModel: UpdatesViewModel
	) {
		val current = prefs.ignoredApps.get().toMutableList()
		current.addAll(packagesToIgnore)
		prefs.ignoredApps.put(current.distinct())
		refreshIgnoredApps()
		appsViewModel.refresh(false)
		updatesViewModel.syncIgnoredFromPrefs()
	}

	fun canRequestPackageInstalls(): Boolean =
		sessionInstaller?.canRequestPackageInstalls() ?: false

	fun getShowSystemApps() = prefs.showSystemApps.get()
	fun setShowSystemApps(show: Boolean) = prefs.setShowSystemApps(show)

	fun onShowSystemAppsChanged(
		show: Boolean,
		appsViewModel: AppsViewModel,
		updatesViewModel: UpdatesViewModel
	) {
		prefs.setShowSystemApps(show)
		viewModelScope.launch(Dispatchers.IO) {
			val updatedApps = appsViewModel.refreshAndGet(false)
			updatesViewModel.refresh(
				load = true,
				installedAppsSnapshot = updatedApps,
				filterRetainedBySnapshot = true
			)
		}
	}

	fun getUseApkMirror() = prefs.useApkMirror.get()
	fun setUseApkMirror(b: Boolean) = prefs.useApkMirror.put(b)
	fun getDirectApkMirrorDownloads(): Boolean = prefs.directApkMirrorDownloads.get()
	fun setDirectApkMirrorDownloads(b: Boolean) = prefs.directApkMirrorDownloads.put(b)

	fun getApkMirrorCustomApiUser(): String = prefs.apkMirrorCustomApiUser.get()
	fun getApkMirrorCustomApiKey(): String = prefs.apkMirrorCustomApiKey.get()
	fun setApkMirrorCustomCredentials(user: String, key: String) {
		prefs.apkMirrorCustomApiUser.put(user.trim().filter { it in '!'..'~' })
		prefs.apkMirrorCustomApiKey.put(key.trim().filter { it in '!'..'~' })
	}

	fun getUsePlay() = prefs.usePlay.get()
	fun setUsePlay(b: Boolean) = prefs.usePlay.put(b)
	fun getPlayStoreRegion(): String = com.apkup.util.play.PlayStoreRegion.normalizeRegionCode(prefs.playStoreRegion.get())
	fun setPlayStoreRegion(regionCode: String) {
		val normalized = com.apkup.util.play.PlayStoreRegion.normalizeRegionCode(regionCode)
		val previous = com.apkup.util.play.PlayStoreRegion.normalizeRegionCode(prefs.playStoreRegion.get())
		if (normalized != previous) {
			prefs.playStoreRegion.put(normalized)
			prefs.playAuthData.put(com.apkup.prefs.StoredPlaySession())
		} else if (prefs.playStoreRegion.get() != normalized) {
			prefs.playStoreRegion.put(normalized)
		}
	}
	fun getUseIzzyOnDroid() = prefs.useIzzyOnDroid.get()
	fun setUseIzzyOnDroid(b: Boolean) = prefs.useIzzyOnDroid.put(b)

	fun getFDroidRepos(): List<FDroidRepoConfig> = prefs.getFDroidRepos()

	fun setFDroidRepoEnabled(repoId: String, enabled: Boolean) {
		prefs.setFDroidRepoEnabled(repoId, enabled)
		if (enabled && !prefs.useIzzyOnDroid.get()) {
			prefs.useIzzyOnDroid.put(true)
		}
	}

	fun addFDroidRepoConfig(
		rawUrl: String,
		explicitName: String = "",
		explicitFingerprint: String = "",
		allowLanHosts: Boolean = true
	): Result<FDroidRepoConfig> {
		val parsedResult = FDroidRepoConfig.parseShareInput(
			rawUrl = rawUrl,
			explicitName = explicitName,
			explicitFingerprint = explicitFingerprint
		)
		val repo = parsedResult.getOrElse { return Result.failure(it) }
		val host = repo.url.toHttpUrlOrNull()?.host.orEmpty()
		if (!RepoHostValidator.isAllowedRepoHost(host, allowLanHosts = allowLanHosts)) {
			return Result.failure(
				FDroidRepoValidationException(
					error = FDroidRepoError.DISALLOWED_HOST,
					message = "Disallowed repository host: $host",
					detail = host
				)
			)
		}
		if (!prefs.addCustomFDroidRepo(repo)) {
			return Result.failure(
				FDroidRepoValidationException(
					error = FDroidRepoError.ALREADY_CONFIGURED,
					message = "Repository URL is already configured"
				)
			)
		}
		if (!prefs.useIzzyOnDroid.get()) {
			prefs.useIzzyOnDroid.put(true)
		}
		return Result.success(repo)
	}

	fun removeFDroidRepoConfig(repoId: String) {
		prefs.removeCustomFDroidRepo(repoId)
	}

	fun renameCustomFDroidRepo(repoId: String, newName: String): Boolean =
		prefs.renameCustomFDroidRepo(repoId, newName)

	fun getUseGitHub() = prefs.useGitHub.get()
	fun setUseGitHub(b: Boolean) = prefs.useGitHub.put(b)
	fun getUseGitLab() = prefs.useGitLab.get()
	fun setUseGitLab(b: Boolean) = prefs.useGitLab.put(b)
	fun getUseCodeberg() = prefs.useCodeberg.get()
	fun setUseCodeberg(b: Boolean) = prefs.useCodeberg.put(b)
	fun getUseCustomFDroidRepos() = prefs.useCustomFDroidRepos.get()
	fun setUseCustomFDroidRepos(b: Boolean) = prefs.useCustomFDroidRepos.put(b)
	fun customFDroidRepos(): StateFlow<List<CustomFDroidRepo>> = prefs.customFDroidReposFlow
	fun getCustomFDroidRepos(): List<CustomFDroidRepo> = prefs.readCustomFDroidReposSafe()

	fun addCustomFDroidRepo(name: String, rawUrl: String, fingerprint: String = ""): Boolean =
		addCustomFDroidRepoDetailed(name, rawUrl, fingerprint) == CustomFDroidAddResult.SUCCESS

	fun addCustomFDroidRepoDetailed(
		name: String,
		rawUrl: String,
		fingerprint: String = "",
		allowLanHosts: Boolean = true
	): CustomFDroidAddResult {
		val trimmed = rawUrl.trim()
		if (trimmed.isBlank()) return CustomFDroidAddResult.INVALID_URL
		val candidateUrl = if (trimmed.startsWith("fdroidrepo://", ignoreCase = true)) {
			"https://" + trimmed.substringAfter("://")
		} else {
			trimmed
		}
		val parsed = candidateUrl.toHttpUrlOrNull() ?: return CustomFDroidAddResult.INVALID_URL
		if (!parsed.scheme.equals("https", ignoreCase = true)) {
			return CustomFDroidAddResult.INVALID_URL
		}
		if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
			return CustomFDroidAddResult.INVALID_URL
		}
		if (!RepoHostValidator.isAllowedRepoHost(parsed.host, allowLanHosts = allowLanHosts)) {
			return CustomFDroidAddResult.DISALLOWED_HOST
		}

		val queryFingerprint = parsed.queryParameter("fingerprint")
			?: parsed.queryParameter("FINGERPRINT")
		val rawFingerprint = fingerprint.trim().ifBlank { queryFingerprint.orEmpty().trim() }
		val normalizedFingerprint = FDroidRepoConfig.normalizeFingerprint(rawFingerprint)
		if (normalizedFingerprint.isNotEmpty() && !FDroidRepoConfig.isValidSha256Fingerprint(normalizedFingerprint)) {
			return CustomFDroidAddResult.INVALID_FINGERPRINT
		}

		val cleanBaseUrl = parsed.newBuilder()
			.query(null)
			.fragment(null)
			.build()
			.toString()
			.trimEnd('/')
		val finalName = name.trim().ifBlank { parsed.host.removePrefix("www.") }
		val current = prefs.readCustomFDroidReposSafe().toMutableList()
		val existingIdx = current.indexOfFirst { it.baseUrl.equals(cleanBaseUrl, ignoreCase = true) }
		val updated = CustomFDroidRepo(
			name = finalName,
			baseUrl = cleanBaseUrl,
			fingerprint = normalizedFingerprint,
			enabled = true
		)
		if (existingIdx >= 0) {
			current[existingIdx] = updated
		} else {
			current.add(updated)
		}
		prefs.writeCustomFDroidRepos(current)
		if (!prefs.useCustomFDroidRepos.get()) {
			prefs.useCustomFDroidRepos.put(true)
		}
		return CustomFDroidAddResult.SUCCESS
	}

	fun toggleCustomFDroidRepo(baseUrl: String, enabled: Boolean) {
		val current = prefs.readCustomFDroidReposSafe().map { repo ->
			if (repo.baseUrl.equals(baseUrl, ignoreCase = true)) repo.copy(enabled = enabled) else repo
		}
		prefs.writeCustomFDroidRepos(current)
	}

	fun removeCustomFDroidRepo(baseUrl: String) {
		val current = prefs.readCustomFDroidReposSafe().filterNot {
			it.baseUrl.equals(baseUrl, ignoreCase = true)
		}
		prefs.writeCustomFDroidRepos(current)
	}

	fun getGitHubToken(): String = prefs.githubToken.get()
	fun setGitHubToken(token: String) = prefs.githubToken.put(token.trim().filter { it in '!'..'~' })
	fun getGitLabToken(): String = prefs.gitlabToken.get()
	fun setGitLabToken(token: String) = prefs.gitlabToken.put(token.trim().filter { it in '!'..'~' })
	fun getCodebergToken(): String = prefs.codebergToken.get()
	fun setCodebergToken(token: String) = prefs.codebergToken.put(token.trim().filter { it in '!'..'~' })

	private fun readBoundedBody(reader: Reader, maxChars: Int = MAX_AUTH_RESPONSE_CHARS): String {
		val sb = StringBuilder()
		val buf = CharArray(4096)
		var total = 0
		while (total < maxChars) {
			val read = reader.read(buf, 0, minOf(buf.size, maxChars - total))
			if (read == -1) break
			sb.append(buf, 0, read)
			total += read
		}
		return sb.toString()
	}

	suspend fun validateGitHubToken(rawToken: String): TokenValidationResult = withContext(Dispatchers.IO) {
		val cleanToken = rawToken.trim().filter { it in '!'..'~' }
		if (cleanToken.isBlank()) {
			return@withContext TokenValidationResult.Invalid(401)
		}
		try {
			val request = Request.Builder()
				.url("https://api.github.com/user")
				.cacheControl(CacheControl.FORCE_NETWORK)
				.header("Accept", "application/vnd.github.v3+json")
				.header("User-Agent", "ApkUp/${BuildConfig.VERSION_NAME}")
				.header("Authorization", "Bearer $cleanToken")
				.build()
			okHttpClient.newCall(request).execute().use { response ->
				when {
					response.isSuccessful -> {
						val body = response.body.charStream().use { readBoundedBody(it) }
						val login = runCatching {
							JsonParser.parseString(body).asJsonObject.get("login")?.asString
						}.getOrNull().orEmpty().ifBlank { "GitHub" }
						val remaining = response.header("x-ratelimit-remaining")
						val limit = response.header("x-ratelimit-limit")
						com.apkup.util.SourceHealthTracker.recordRateLimitHeaders(
							sourceName = com.apkup.data.ui.GitHubSource.name,
							remainingRaw = remaining,
							totalRaw = limit,
							resetEpochSecondsRaw = response.header("x-ratelimit-reset")
						)
						TokenValidationResult.Valid(
							username = login,
							rateLimitRemaining = remaining,
							rateLimitTotal = limit
						)
					}
					response.code == 401 || response.code == 403 -> {
						TokenValidationResult.Invalid(response.code)
					}
					else -> {
						TokenValidationResult.Error("HTTP ${response.code}")
					}
				}
			}
		} catch (e: CancellationException) {
			throw e
		} catch (error: Throwable) {
			TokenValidationResult.Error(error.message ?: "Network error")
		}
	}

	suspend fun validateGitLabToken(rawToken: String): TokenValidationResult = withContext(Dispatchers.IO) {
		val cleanToken = rawToken.trim().filter { it in '!'..'~' }
		if (cleanToken.isBlank()) {
			return@withContext TokenValidationResult.Invalid(401)
		}
		try {
			val request = Request.Builder()
				.url("https://gitlab.com/api/v4/user")
				.cacheControl(CacheControl.FORCE_NETWORK)
				.header("Accept", "application/json")
				.header("User-Agent", "ApkUp/${BuildConfig.VERSION_NAME}")
				.header("Authorization", "Bearer $cleanToken")
				.build()
			okHttpClient.newCall(request).execute().use { response ->
				when {
					response.isSuccessful -> {
						val body = response.body.charStream().use { readBoundedBody(it) }
						val username = runCatching {
							JsonParser.parseString(body).asJsonObject.get("username")?.asString
						}.getOrNull().orEmpty().ifBlank { "GitLab" }
						val remaining = response.header("RateLimit-Remaining")
						val limit = response.header("RateLimit-Limit")
						com.apkup.util.SourceHealthTracker.recordRateLimitHeaders(
							sourceName = com.apkup.data.ui.GitLabSource.name,
							remainingRaw = remaining,
							totalRaw = limit,
							resetEpochSecondsRaw = response.header("RateLimit-Reset")
						)
						TokenValidationResult.Valid(
							username = username,
							rateLimitRemaining = remaining,
							rateLimitTotal = limit
						)
					}
					response.code == 401 || response.code == 403 -> {
						TokenValidationResult.Invalid(response.code)
					}
					else -> {
						TokenValidationResult.Error("HTTP ${response.code}")
					}
				}
			}
		} catch (e: CancellationException) {
			throw e
		} catch (error: Throwable) {
			TokenValidationResult.Error(error.message ?: "Network error")
		}
	}

	suspend fun validateCodebergToken(rawToken: String): TokenValidationResult = withContext(Dispatchers.IO) {
		val cleanToken = rawToken.trim().filter { it in '!'..'~' }
		if (cleanToken.isBlank()) {
			return@withContext TokenValidationResult.Invalid(401)
		}
		try {
			val request = Request.Builder()
				.url("https://codeberg.org/api/v1/user")
				.cacheControl(CacheControl.FORCE_NETWORK)
				.header("Accept", "application/json")
				.header("User-Agent", "ApkUp/${BuildConfig.VERSION_NAME}")
				.header("Authorization", "token $cleanToken")
				.build()
			okHttpClient.newCall(request).execute().use { response ->
				when {
					response.isSuccessful -> {
						val body = response.body.charStream().use { readBoundedBody(it) }
						val jsonObj = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull()
						val username = jsonObj?.get("login")?.asString?.takeIf { it.isNotBlank() }
							?: jsonObj?.get("username")?.asString?.takeIf { it.isNotBlank() }
							?: "Codeberg"
						TokenValidationResult.Valid(username = username)
					}
					response.code == 401 || response.code == 403 -> {
						TokenValidationResult.Invalid(response.code)
					}
					else -> {
						TokenValidationResult.Error("HTTP ${response.code}")
					}
				}
			}
		} catch (e: CancellationException) {
			throw e
		} catch (error: Throwable) {
			TokenValidationResult.Error(error.message ?: "Network error")
		}
	}

	fun notifyTextSnack(
		message: String,
		visualType: com.apkup.data.snack.SnackVisualType = com.apkup.data.snack.SnackVisualType.INFO
	) {
		val snack = snackBar ?: return
		snack.snackBar(viewModelScope, TextSnack(message, visualType = visualType))
	}

	fun getDownloadWifiOnly(): Boolean = prefs.downloadWifiOnly.get()
	fun setDownloadWifiOnly(wifiOnly: Boolean) = prefs.downloadWifiOnly.put(wifiOnly)

	fun getDownloadChargingOnly(): Boolean = prefs.downloadChargingOnly.get()
	fun setDownloadChargingOnly(chargingOnly: Boolean) = prefs.downloadChargingOnly.put(chargingOnly)

	fun getBackgroundCheckWifiOnly(): Boolean = prefs.backgroundCheckWifiOnly.get()
	fun setBackgroundCheckWifiOnly(wifiOnly: Boolean) {
		prefs.backgroundCheckWifiOnly.put(wifiOnly)
		if (getBackgroundChecksEnabled()) {
			workManager?.let { UpdatesWorker.launch(it, replaceExisting = true) }
		}
	}

	fun getAutoInstallUpdates(): Boolean = prefs.autoInstallUpdates.get()

	fun setAutoInstallUpdates(enabled: Boolean) {
		val effectiveEnabled = enabled && (getUseShizukuInstaller() || getUseRootInstaller())
		prefs.autoInstallUpdates.put(effectiveEnabled)
		val wm = workManager ?: return
		if (effectiveEnabled) {
			if (prefs.readCachedSnapshotSafe().updates.orEmpty().isNotEmpty()) {
				ShizukuAutoUpdateWorker.enqueue(
					workManager = wm,
					wifiOnly = prefs.autoInstallWifiOnly.get(),
					chargingOnly = prefs.autoInstallChargingOnly.get()
				)
			}
		} else {
			ShizukuAutoUpdateWorker.cancel(wm)
		}
	}

	fun getAutoInstallWifiOnly(): Boolean = prefs.autoInstallWifiOnly.get()

	fun setAutoInstallWifiOnly(wifiOnly: Boolean) {
		prefs.autoInstallWifiOnly.put(wifiOnly)
		if (prefs.autoInstallUpdates.get() && (getUseShizukuInstaller() || getUseRootInstaller()) && prefs.readCachedSnapshotSafe().updates.orEmpty().isNotEmpty()) {
			workManager?.let { wm ->
				ShizukuAutoUpdateWorker.enqueue(
					workManager = wm,
					wifiOnly = wifiOnly,
					chargingOnly = prefs.autoInstallChargingOnly.get()
				)
			}
		}
	}

	fun getAutoInstallChargingOnly(): Boolean = prefs.autoInstallChargingOnly.get()

	fun setAutoInstallChargingOnly(chargingOnly: Boolean) {
		prefs.autoInstallChargingOnly.put(chargingOnly)
		if (prefs.autoInstallUpdates.get() && (getUseShizukuInstaller() || getUseRootInstaller()) && prefs.readCachedSnapshotSafe().updates.orEmpty().isNotEmpty()) {
			workManager?.let { wm ->
				ShizukuAutoUpdateWorker.enqueue(
					workManager = wm,
					wifiOnly = prefs.autoInstallWifiOnly.get(),
					chargingOnly = chargingOnly
				)
			}
		}
	}

	fun getAutoUpdateDeferMode(): String = prefs.readAutoUpdateDeferModeSafe()

	fun setAutoUpdateDeferMode(mode: String) {
		prefs.autoUpdateDeferMode.put(com.apkup.data.ui.AutoUpdateDeferMode.normalize(mode))
	}

	fun getBackgroundChecksEnabled() = prefs.enableBackgroundChecks.get()
	fun getBackgroundCheckIntervalHours(): Int =
		BackgroundCheckInterval.fromHours(prefs.backgroundCheckIntervalHours.get()).hours

	fun setBackgroundCheckIntervalHours(hours: Int) {
		val normalized = BackgroundCheckInterval.fromHours(hours).hours
		prefs.backgroundCheckIntervalHours.put(normalized)
		if (prefs.enableBackgroundChecks.get()) {
			workManager?.let { UpdatesWorker.launch(it, replaceExisting = true) }
		}
	}

	fun getTheme() = prefs.theme.get()

	fun setTheme(theme: Int) {
		val normalized = theme.coerceIn(THEME_SYSTEM, THEME_ACCESSIBILITY)
		prefs.theme.put(normalized)
		themer?.refreshFromPrefs()
	}

	fun getA11yThemeSubMode(): Int = prefs.a11yThemeSubMode.get()

	fun setA11yThemeSubMode(subMode: Int) {
		val normalized = subMode.coerceIn(
			SolarScheduleCalculator.SUBMODE_AUTO_SUN,
			SolarScheduleCalculator.SUBMODE_DARK_AAA
		)
		prefs.a11yThemeSubMode.put(normalized)
		themer?.refreshFromPrefs()
	}

	fun getA11ySunriseMinutes(): Int = prefs.a11ySunriseMinutes.get()

	fun getA11ySunsetMinutes(): Int = prefs.a11ySunsetMinutes.get()

	fun setA11ySunTimes(sunriseMinutes: Int, sunsetMinutes: Int) {
		prefs.a11ySunriseMinutes.put(
			if (sunriseMinutes in 0..1439) sunriseMinutes else SolarScheduleCalculator.UNSET_MINUTES
		)
		prefs.a11ySunsetMinutes.put(
			if (sunsetMinutes in 0..1439) sunsetMinutes else SolarScheduleCalculator.UNSET_MINUTES
		)
		themer?.refreshFromPrefs()
	}

	fun resetA11ySunSchedule() {
		prefs.a11ySunriseMinutes.put(SolarScheduleCalculator.UNSET_MINUTES)
		prefs.a11ySunsetMinutes.put(SolarScheduleCalculator.UNSET_MINUTES)
		themer?.refreshFromPrefs()
	}

	fun getAppsGridColumns(): Int = prefs.appsGridColumns.get().coerceIn(2, 3)

	fun getA11yAccessibleUi(): Boolean = prefs.a11yAccessibleUi.get()

	fun setA11yAccessibleUi(enabled: Boolean) {
		prefs.a11yAccessibleUi.put(enabled)
		themer?.refreshFromPrefs()
	}

	fun setAppsGridColumns(columns: Int) {
		prefs.appsGridColumns.put(columns.coerceIn(2, 3))
		themer?.refreshFromPrefs()
	}

	fun getDynamicColor(): Boolean = prefs.dynamicColor.get()

	fun setDynamicColor(enabled: Boolean) {
		prefs.dynamicColor.put(enabled)
		themer?.setDynamicColor(enabled)
	}

	fun getAppLanguageTag(context: android.content.Context): String =
		AppLocaleManager.getActiveLanguageTag(context, prefs)

	fun setAppLanguageTag(context: android.content.Context, tag: String): String =
		AppLocaleManager.applyLanguageTag(context, tag, prefs)

	fun setBackgroundChecksEnabled(b: Boolean) {
		prefs.enableBackgroundChecks.put(b)
		if (b) {
			workManager?.let { UpdatesWorker.launch(it, replaceExisting = true) }
		} else {
			workManager?.let { UpdatesWorker.cancel(it) }
		}
	}

	fun exportBackupJson(): String {
		val config = ApkUpBackupConfig(
			schemaVersion = ApkUpBackupConfig.CURRENT_SCHEMA_VERSION,
			exportedAtMillis = System.currentTimeMillis(),
			ignoredApps = prefs.ignoredApps.get(),
			ignoredVersions = prefs.ignoredVersions.get(),
			ignoredVersionEntries = prefs.readIgnoredVersionEntriesSafe(),
			showSystemApps = prefs.showSystemApps.get(),
			useApkMirror = prefs.useApkMirror.get(),
			directApkMirrorDownloads = prefs.directApkMirrorDownloads.get(),
			usePlay = prefs.usePlay.get(),
			playStoreRegion = getPlayStoreRegion(),
			useIzzyOnDroid = prefs.useIzzyOnDroid.get(),
			useGitHub = prefs.useGitHub.get(),
			useGitLab = prefs.useGitLab.get(),
			useCodeberg = prefs.useCodeberg.get(),
			useCustomFDroidRepos = prefs.useCustomFDroidRepos.get(),
			customFDroidRepos = prefs.readCustomFDroidReposSafe(),
			watchedApps = prefs.readWatchedAppsSafe(),
			customRepoBindings = prefs.readCustomRepoBindingsSafe(),
			fdroidRepos = prefs.getFDroidRepos(),
			enableBackgroundChecks = prefs.enableBackgroundChecks.get(),
			backgroundCheckIntervalHours = getBackgroundCheckIntervalHours(),
			theme = prefs.theme.get(),
			useShizukuInstaller = prefs.useShizukuInstaller.get(),
			useRootInstaller = prefs.useRootInstaller.get(),
			autoInstallUpdates = prefs.autoInstallUpdates.get(),
			autoInstallWifiOnly = prefs.autoInstallWifiOnly.get(),
			autoInstallChargingOnly = prefs.autoInstallChargingOnly.get(),
			autoUpdateDeferMode = prefs.readAutoUpdateDeferModeSafe(),
			downloadWifiOnly = prefs.downloadWifiOnly.get(),
			downloadChargingOnly = prefs.downloadChargingOnly.get(),
			backgroundCheckWifiOnly = prefs.backgroundCheckWifiOnly.get(),
			customDownloadFolderUri = prefs.customDownloadFolderUri.get(),
			updateHistory = prefs.readUpdateHistorySafe(),
			sourcePriorityOrder = prefs.readSourcePriorityOrderSafe(),
			pinnedAppSources = prefs.readPinnedAppSourcesSafe(),
			includePreReleasesGlobal = prefs.includePreReleasesGlobal.get(),
			preReleaseChannels = prefs.readAllowedPreReleaseChannelsSafe().toList(),
			appPreReleaseOverrides = prefs.readAppPreReleaseOverridesSafe(),
			autoUpdateWindowEnabled = prefs.autoUpdateWindowEnabled.get(),
			autoUpdateWindowMode = prefs.autoUpdateWindowMode.get(),
			autoUpdateWindowStartMinutes = prefs.autoUpdateWindowStartMinutes.get(),
			autoUpdateWindowEndMinutes = prefs.autoUpdateWindowEndMinutes.get(),
			enableRollbackBackups = prefs.enableRollbackBackups.get(),
			rollbackMaxBudgetMb = getRollbackMaxBudgetMb(),
			rollbackMaxAgeDays = getRollbackMaxAgeDays(),
			includeSelfUpdatePreReleases = prefs.includeSelfUpdatePreReleases.get(),
			a11yThemeSubMode = prefs.a11yThemeSubMode.get(),
			a11ySunriseMinutes = prefs.a11ySunriseMinutes.get(),
			a11ySunsetMinutes = prefs.a11ySunsetMinutes.get(),
			a11yAccessibleUi = prefs.a11yAccessibleUi.get(),
			appsGridColumns = getAppsGridColumns(),
			manualAppSourceOverrides = prefs.readManualAppSourceOverridesSafe(),
			originalInstallOrigins = prefs.readOriginalInstallOriginsSafe(),
			lastInstalledUpdateSources = prefs.readLastInstalledUpdateSourcesSafe()
		)
		return gson.toJson(config)
	}

	private fun isValidApkUpBackupJson(rawJson: String): Boolean = runCatching {
		val element = JsonParser.parseString(rawJson.trim())
		if (!element.isJsonObject) return@runCatching false
		val obj = element.asJsonObject
		if (obj.has("apps") || obj.has("settingsObtainX")) return@runCatching false
		APKUP_BACKUP_SPECIFIC_KEYS.any { obj.has(it) }
	}.getOrDefault(false)

	fun importBackupJson(rawJson: String, mergeMode: Boolean = false): Boolean =
		importBackupJsonDetailed(rawJson, mergeMode = mergeMode).success

	data class BackupDiffPreview(
		val customReposBackup: Int,
		val customReposCurrent: Int,
		val watchedAppsBackup: Int,
		val watchedAppsCurrent: Int,
		val ignoredAppsBackup: Int,
		val ignoredAppsCurrent: Int,
		val skippedVersionsBackup: Int,
		val skippedVersionsCurrent: Int,
		val customFDroidBackup: Int,
		val customFDroidCurrent: Int,
		val customReposMerged: Int = customReposBackup,
		val watchedAppsMerged: Int = watchedAppsBackup,
		val ignoredAppsMerged: Int = ignoredAppsBackup,
		val skippedVersionsMerged: Int = skippedVersionsBackup,
		val customFDroidMerged: Int = customFDroidBackup
	)

	fun previewBackupJson(rawJson: String): BackupDiffPreview? {
		if (rawJson.length > MAX_BACKUP_JSON_CHARS) return null
		val obj = runCatching {
			val el = JsonParser.parseString(rawJson.trim())
			if (el.isJsonObject) el.asJsonObject else null
		}.getOrNull() ?: return null
		return previewBackupJsonFromObject(obj)
	}

	private fun previewBackupJsonFromObject(obj: com.google.gson.JsonObject): BackupDiffPreview? {
		if (obj.has("apps") || obj.has("settingsObtainX")) return null
		if (!APKUP_BACKUP_SPECIFIC_KEYS.any { obj.has(it) }) return null
		return runCatching {
			val config = gson.fromJson(obj, ApkUpBackupConfig::class.java) ?: return null
			if (!config.isSupportedSchemaVersion) return null
			val currentRepos = prefs.readCustomRepoBindingsSafe()
			val backupRepos = config.customRepoBindings.orEmpty()
			val currentWatched = prefs.readWatchedAppsSafe()
			val backupWatched = config.watchedApps.orEmpty()
			val currentIgnored = prefs.ignoredApps.get()
			val backupIgnored = config.ignoredApps.orEmpty()
			val currentSkipped = prefs.readIgnoredVersionEntriesSafe()
			val backupSkipped = config.ignoredVersionEntries.orEmpty()
			val currentFDroid = prefs.readCustomFDroidReposSafe()
			val backupFDroid = config.customFDroidRepos.orEmpty()

			val mergedReposCount = (currentRepos.keys + backupRepos.keys).size
			val mergedWatchedCount = (
				currentWatched.mapNotNull { (it.packageName as String?)?.trim()?.takeIf { p -> p.isNotEmpty() } } +
					backupWatched.mapNotNull { (it.packageName as String?)?.trim()?.takeIf { p -> p.isNotEmpty() } }
				).distinct().size
			val mergedIgnoredCount = (currentIgnored + backupIgnored)
				.mapNotNull { (it as String?)?.trim()?.takeIf { p -> p.isNotEmpty() } }
				.distinct()
				.size
			val mergedSkippedCount = (currentSkipped + backupSkipped)
				.distinctBy { "${it.id}_${it.packageName}_${it.versionCode}" }
				.size
			val existingFDroidUrls = currentFDroid.mapTo(HashSet()) {
				(FDroidRepoConfig.normalizeRepoBaseUrl((it.baseUrl as String?).orEmpty()) ?: it.baseUrl)
					.lowercase(java.util.Locale.ROOT)
			}
			val addedFDroidCount = backupFDroid.count { repo ->
				val base = FDroidRepoConfig.normalizeRepoBaseUrl((repo.baseUrl as String?).orEmpty())
					?: return@count false
				base.lowercase(java.util.Locale.ROOT) !in existingFDroidUrls
			}

			BackupDiffPreview(
				customReposBackup = backupRepos.size,
				customReposCurrent = currentRepos.size,
				watchedAppsBackup = backupWatched.size,
				watchedAppsCurrent = currentWatched.size,
				ignoredAppsBackup = backupIgnored.size,
				ignoredAppsCurrent = currentIgnored.size,
				skippedVersionsBackup = backupSkipped.size,
				skippedVersionsCurrent = currentSkipped.size,
				customFDroidBackup = backupFDroid.size,
				customFDroidCurrent = currentFDroid.size,
				customReposMerged = mergedReposCount,
				watchedAppsMerged = mergedWatchedCount,
				ignoredAppsMerged = mergedIgnoredCount,
				skippedVersionsMerged = mergedSkippedCount,
				customFDroidMerged = currentFDroid.size + addedFDroidCount
			)
		}.getOrNull()
	}

	@Suppress("SENSELESS_COMPARISON", "USELESS_CAST")
	fun importBackupJsonDetailed(rawJson: String, mergeMode: Boolean = false): BackupImportResult {
		if (rawJson.length > MAX_BACKUP_JSON_CHARS) {
			notifySnack(R.string.backup_import_error)
			return BackupImportResult(success = false)
		}

		if (ObtainiumManager.isObtainiumJson(rawJson)) {
			val result = ObtainiumManager.importObtainium(
				rawJson = rawJson,
				repoMappingManager = repoMappingManager,
				prefs = prefs
			)
			val totalImportedCount = result.importedBindingsCount + result.importedCustomFDroidReposCount
			return if (totalImportedCount > 0) {
				val baseStr = stringer?.get(R.string.backup_obtainium_import_success)
				val baseMessage = if (baseStr != null) {
					runCatching { baseStr.format(totalImportedCount, result.totalEntries) }.getOrDefault(baseStr)
				} else {
					"Imported $totalImportedCount/${result.totalEntries} apps from Obtainium"
				}
				val finalMessage = if (result.unsupportedDomains.isNotEmpty()) {
					val domainsText = result.unsupportedDomains.take(3).joinToString(", ")
					val warnStr = stringer?.get(R.string.backup_obtainium_skipped_domains)
					val warnFormatted = if (warnStr != null) {
						runCatching { warnStr.format(result.skippedCount, domainsText) }.getOrDefault(warnStr)
					} else {
						"Skipped ${result.skippedCount} unsupported entries ($domainsText)"
					}
					"$baseMessage • $warnFormatted"
				} else {
					baseMessage
				}
				notifyTextSnack(finalMessage, com.apkup.data.snack.SnackVisualType.SUCCESS)
				BackupImportResult(success = true)
			} else {
				if (result.unsupportedDomains.isNotEmpty()) {
					val domainsText = result.unsupportedDomains.take(3).joinToString(", ")
					val warnStr = stringer?.get(R.string.backup_obtainium_skipped_domains)
					val warnFormatted = if (warnStr != null) {
						runCatching { warnStr.format(result.skippedCount, domainsText) }.getOrDefault(warnStr)
					} else {
						"Skipped ${result.skippedCount} unsupported entries ($domainsText)"
					}
					notifyTextSnack(warnFormatted, com.apkup.data.snack.SnackVisualType.WARNING)
				} else {
					notifySnack(R.string.backup_import_error, com.apkup.data.snack.SnackVisualType.ERROR)
				}
				BackupImportResult(success = false)
			}
		}

		return runCatching {
			if (!isValidApkUpBackupJson(rawJson)) {
				throw IllegalArgumentException("Invalid or unrecognized ApkUp backup JSON")
			}
			val config = gson.fromJson(rawJson, ApkUpBackupConfig::class.java)
				?: throw IllegalArgumentException("Empty backup JSON")
			if (!config.isSupportedSchemaVersion) {
				throw IllegalArgumentException("Unsupported backup schemaVersion=${config.schemaVersion}")
			}

			val sanitizedIgnoredApps = (config.ignoredApps as List<String>?).orEmpty()
				.mapNotNull { (it as String?)?.trim()?.takeIf { pkg -> ApkIntegrityVerifier.isValidPackageName(pkg) } }
				.distinct()
			val sanitizedIgnoredVersions = (config.ignoredVersions as List<Int>?).orEmpty().distinct()
			val sanitizedEntries = (config.ignoredVersionEntries as List<IgnoredVersionEntry>?).orEmpty()
				.mapNotNull { candidate ->
					val entry = candidate as IgnoredVersionEntry? ?: return@mapNotNull null
					val safePkg = (entry.packageName as String?).orEmpty()
					entry.copy(
						packageName = safePkg,
						appName = (entry.appName as String?).orEmpty(),
						version = (entry.version as String?).orEmpty(),
						sourceName = (entry.sourceName as String?).orEmpty()
					)
				}
				.distinctBy { "${it.id}_${it.packageName}_${it.versionCode}" }

			if (mergeMode) {
				prefs.ignoredApps.put((prefs.ignoredApps.get() + sanitizedIgnoredApps).distinct())
				prefs.ignoredVersions.put((prefs.ignoredVersions.get() + sanitizedIgnoredVersions).distinct())
				val mergedEntries = (prefs.readIgnoredVersionEntriesSafe() + sanitizedEntries)
					.distinctBy { "${it.id}_${it.packageName}_${it.versionCode}" }
				prefs.ignoredVersionEntries.put(mergedEntries)
			} else {
				prefs.ignoredApps.put(sanitizedIgnoredApps)
				prefs.ignoredVersions.put(sanitizedIgnoredVersions)
				prefs.ignoredVersionEntries.put(sanitizedEntries)
			}
			prefs.setShowSystemApps(config.showSystemApps ?: false)
			prefs.useApkMirror.put(config.useApkMirror ?: true)
			prefs.directApkMirrorDownloads.put(config.directApkMirrorDownloads ?: true)
			prefs.usePlay.put(config.usePlay ?: true)
			config.playStoreRegion?.let { setPlayStoreRegion(it) }
			prefs.useIzzyOnDroid.put(config.useIzzyOnDroid ?: true)
			prefs.useGitHub.put(config.useGitHub ?: true)
			prefs.useGitLab.put(config.useGitLab ?: true)
			config.useCodeberg?.let { prefs.useCodeberg.put(it) }
			config.useCustomFDroidRepos?.let { prefs.useCustomFDroidRepos.put(it) }
			config.customFDroidRepos?.let { repos ->
				val validatedCustomFDroid = repos.mapNotNull { candidate ->
					val repo = candidate as CustomFDroidRepo? ?: return@mapNotNull null
					val safeBaseUrl = (repo.baseUrl as String?).orEmpty()
					val cleanBase = FDroidRepoConfig.normalizeRepoBaseUrl(safeBaseUrl) ?: return@mapNotNull null
					val host = cleanBase.toHttpUrlOrNull()?.host ?: return@mapNotNull null
					if (!RepoHostValidator.isAllowedRepoHost(host, allowLanHosts = false)) return@mapNotNull null
					val safeFp = (repo.fingerprint as String?).orEmpty()
					val cleanFp = FDroidRepoConfig.normalizeFingerprint(safeFp)
					if (cleanFp.isNotEmpty() && !FDroidRepoConfig.isValidSha256Fingerprint(cleanFp)) return@mapNotNull null
					val safeName = (repo.name as String?)?.trim().orEmpty().ifBlank { host.removePrefix("www.") }
					val safeId = (repo.id as String?).orEmpty()
					repo.copy(
						id = safeId,
						name = safeName,
						baseUrl = cleanBase,
						fingerprint = cleanFp
					)
				}
				if (mergeMode) {
					val mergedFDroid = prefs.readCustomFDroidReposSafe().toMutableList()
					for (incoming in validatedCustomFDroid) {
						if (mergedFDroid.none { it.baseUrl.equals(incoming.baseUrl, ignoreCase = true) }) {
							mergedFDroid.add(incoming)
						}
					}
					prefs.writeCustomFDroidRepos(mergedFDroid)
				} else {
					prefs.writeCustomFDroidRepos(validatedCustomFDroid)
				}
			}
			config.watchedApps?.let { watched ->
				val sanitizedWatched = watched.mapNotNull { candidate ->
					val entry = candidate as WatchedAppEntry? ?: return@mapNotNull null
					val safePkg = (entry.packageName as String?)?.trim().orEmpty()
					if (!ApkIntegrityVerifier.isValidPackageName(safePkg)) return@mapNotNull null
					val safeName = (entry.appName as String?)?.trim().orEmpty().ifBlank { safePkg }
					entry.copy(packageName = safePkg, appName = safeName)
				}.distinctBy { it.packageName }
				if (mergeMode) {
					val existingByPkg = LinkedHashMap<String, WatchedAppEntry>()
					prefs.readWatchedAppsSafe().forEach { existingByPkg[it.packageName] = it }
					sanitizedWatched.forEach { existingByPkg[it.packageName] = it }
					prefs.writeWatchedApps(existingByPkg.values.toList())
				} else {
					prefs.writeWatchedApps(sanitizedWatched)
				}
			}

			val rawBindings = (config.customRepoBindings as Map<String, RepoBinding>?).orEmpty()
			val sanitizedBindings = LinkedHashMap<String, RepoBinding>()
			for ((rawPkg, rawBinding) in rawBindings) {
				val pkg = (rawPkg as String?)?.trim().orEmpty()
				val binding = rawBinding as RepoBinding?
				if (!ApkIntegrityVerifier.isValidPackageName(pkg) || binding == null) continue
				val normalizedType = (binding.type as String?)?.trim()?.lowercase().orEmpty()
				if (normalizedType !in setOf("github", "gitlab", "codeberg")) continue
				val rawParts = (binding.repo as String?)?.trim()?.trim('/')?.split('/')?.filter { it.isNotBlank() }.orEmpty()
				val cleanParts = rawParts.mapIndexed { idx, seg ->
					if (idx == rawParts.lastIndex) seg.removeSuffix(".git") else seg
				}
				val validArity = if (normalizedType == "gitlab") cleanParts.size >= 2 else cleanParts.size == 2
				if (!validArity || !RepoHostValidator.isValidRepoSlugSegments(cleanParts)) continue
				val cleanRegex = (binding.assetFilterRegex as String?)?.trim()?.takeIf { it.isNotEmpty() }
				if (cleanRegex != null && !ReleaseAssetFilter.isValidRegex(cleanRegex)) continue
				val cleanCandidate = binding.copy(
					type = normalizedType,
					repo = cleanParts.joinToString("/"),
					host = (binding.host as String?)?.trim()?.takeIf { it.isNotEmpty() },
					assetFilterRegex = cleanRegex
				)
				if (!RepoHostValidator.isAllowedRepoHost(cleanCandidate.resolvedHost, allowLanHosts = false)) continue
				sanitizedBindings[pkg] = cleanCandidate
			}
			if (sanitizedBindings.isNotEmpty()) {
				val finalBindings = if (mergeMode) {
					val merged = prefs.readCustomRepoBindingsSafe().toMutableMap()
					merged.putAll(sanitizedBindings)
					merged
				} else sanitizedBindings
				if (repoMappingManager != null) {
					repoMappingManager.setCustomBindings(finalBindings)
				} else {
					prefs.writeCustomRepoBindings(finalBindings)
				}
			}

			config.sourcePriorityOrder?.let { importedOrder ->
				val safeOrder = importedOrder.filterIsInstance<String>()
				prefs.writeSourcePriorityOrder(safeOrder)
			}
			config.pinnedAppSources?.let { rawPinned ->
				val safePinned = rawPinned.entries.mapNotNull { (pkg, key) ->
					val cleanPkg = (pkg as String?)?.trim().orEmpty()
					val cleanKey = (key as String?)?.trim().orEmpty()
					if (ApkIntegrityVerifier.isValidPackageName(cleanPkg) && cleanKey in SourcePriorityKeys.DEFAULT_ORDER) {
						cleanPkg to cleanKey
					} else null
				}.toMap()
				val finalPinned = if (mergeMode) prefs.readPinnedAppSourcesSafe() + safePinned else safePinned
				prefs.pinnedAppSources.put(finalPinned)
			}
			config.manualAppSourceOverrides?.let { rawManual ->
				val validNames = com.apkup.data.ui.AppSourceSubFilter.entries.mapTo(HashSet()) { it.name }
				val safeManual = rawManual.entries.mapNotNull { (pkg, subName) ->
					val cleanPkg = (pkg as String?)?.trim().orEmpty()
					val cleanSub = (subName as String?)?.trim().orEmpty()
					if (ApkIntegrityVerifier.isValidPackageName(cleanPkg) && cleanSub in validNames) {
						cleanPkg to cleanSub
					} else null
				}.toMap()
				val finalManual = if (mergeMode) prefs.readManualAppSourceOverridesSafe() + safeManual else safeManual
				prefs.manualAppSourceOverrides.put(finalManual)
			}
			config.originalInstallOrigins?.let { rawOrigins ->
				val validOrigins = com.apkup.data.ui.InstallOrigin.entries
					.filter { it.isPersistableStoreOrigin() }
					.mapTo(HashSet()) { it.name }
				val safeOrigins = rawOrigins.entries.mapNotNull { (pkg, originName) ->
					val cleanPkg = (pkg as String?)?.trim().orEmpty()
					val cleanOrigin = (originName as String?)?.trim().orEmpty()
					if (ApkIntegrityVerifier.isValidPackageName(cleanPkg) && cleanOrigin in validOrigins) {
						cleanPkg to cleanOrigin
					} else null
				}.toMap()
				val finalOrigins = if (mergeMode) prefs.readOriginalInstallOriginsSafe() + safeOrigins else safeOrigins
				prefs.originalInstallOrigins.put(finalOrigins)
			}
			config.lastInstalledUpdateSources?.let { rawLastSources ->
				val safeLastSources = rawLastSources.entries.mapNotNull { (pkg, srcName) ->
					val cleanPkg = (pkg as String?)?.trim().orEmpty()
					val cleanSrc = (srcName as String?)?.trim().orEmpty()
					if (ApkIntegrityVerifier.isValidPackageName(cleanPkg) && cleanSrc.isNotEmpty() && cleanSrc.length <= 128) {
						cleanPkg to cleanSrc
					} else null
				}.toMap()
				val finalLastSources = if (mergeMode) prefs.readLastInstalledUpdateSourcesSafe() + safeLastSources else safeLastSources
				prefs.lastInstalledUpdateSources.put(finalLastSources)
			}
			config.includePreReleasesGlobal?.let { prefs.includePreReleasesGlobal.put(it) }
			config.preReleaseChannels?.let { channels ->
				val valid = com.apkup.data.repomapping.ReleaseAssetFilter.PreReleaseChannel.ALL
				prefs.preReleaseChannels.put(channels.filter { it in valid }.distinct())
			}
			config.appPreReleaseOverrides?.let { rawOverrides ->
				val safeOverrides = rawOverrides.entries.mapNotNull { (pkg, mode) ->
					val cleanPkg = (pkg as String?)?.trim().orEmpty()
					val cleanMode = (mode as String?)?.trim().orEmpty()
					if (ApkIntegrityVerifier.isValidPackageName(cleanPkg) && (cleanMode == com.apkup.data.ui.PreReleaseOverride.ALLOW || cleanMode == com.apkup.data.ui.PreReleaseOverride.BLOCK)) {
						cleanPkg to cleanMode
					} else null
				}.toMap()
				val finalOverrides = if (mergeMode) prefs.readAppPreReleaseOverridesSafe() + safeOverrides else safeOverrides
				prefs.appPreReleaseOverrides.put(finalOverrides)
			}
			config.autoUpdateWindowEnabled?.let { prefs.autoUpdateWindowEnabled.put(it) }
			config.autoUpdateWindowMode?.let { mode ->
				if (mode == com.apkup.data.ui.UpdateWindowMode.ALLOW_ONLY || mode == com.apkup.data.ui.UpdateWindowMode.QUIET_PAUSE) {
					prefs.autoUpdateWindowMode.put(mode)
				}
			}
			config.autoUpdateWindowStartMinutes?.let { prefs.autoUpdateWindowStartMinutes.put(com.apkup.data.ui.UpdateWindowEvaluator.normalizeMinutes(it)) }
			config.autoUpdateWindowEndMinutes?.let { prefs.autoUpdateWindowEndMinutes.put(com.apkup.data.ui.UpdateWindowEvaluator.normalizeMinutes(it)) }
			config.enableRollbackBackups?.let { prefs.enableRollbackBackups.put(it) }
			config.rollbackMaxBudgetMb?.let {
				prefs.rollbackMaxBudgetMb.put(com.apkup.util.RollbackBackupManager.normalizeBudgetMb(it))
			}
			config.rollbackMaxAgeDays?.let {
				prefs.rollbackMaxAgeDays.put(com.apkup.util.RollbackBackupManager.normalizeMaxAgeDays(it))
			}
			prefs.includeSelfUpdatePreReleases.put(config.includeSelfUpdatePreReleases ?: false)
			config.fdroidRepos?.let { importedRepos ->
				val presetsById = FDroidRepoConfig.defaultPresets().associateBy { it.id }
				val validatedRepos = importedRepos.mapNotNull { candidate ->
					if (candidate == null) return@mapNotNull null
					val safeId = (candidate.id as String?).orEmpty()
					val preset = presetsById[safeId]
					if (preset != null) {
						preset.copy(enabled = candidate.enabled)
					} else {
						val safeUrl = (candidate.url as String?).orEmpty()
						val cleanBase = FDroidRepoConfig.normalizeRepoBaseUrl(safeUrl) ?: return@mapNotNull null
						val host = cleanBase.toHttpUrlOrNull()?.host ?: return@mapNotNull null
						if (!RepoHostValidator.isAllowedRepoHost(host, allowLanHosts = false)) return@mapNotNull null
						val safeFp = (candidate.fingerprint as String?).orEmpty()
						val cleanFp = FDroidRepoConfig.normalizeFingerprint(safeFp)
						if (cleanFp.isNotEmpty() && !FDroidRepoConfig.isValidSha256Fingerprint(cleanFp)) return@mapNotNull null
						val safeName = (candidate.name as String?)?.trim().orEmpty().ifBlank { host.removePrefix("www.") }
						candidate.copy(
							id = safeId.ifBlank {
								"custom_" + cleanBase.lowercase(java.util.Locale.ROOT).hashCode().toUInt().toString(16)
							},
							name = safeName,
							url = cleanBase,
							fingerprint = cleanFp,
							isBuiltIn = false,
							isTofuPinned = candidate.isTofuPinned && cleanFp.isNotEmpty()
						)
					}
				}
				if (validatedRepos.isNotEmpty()) {
					prefs.fdroidRepos.put(validatedRepos)
				}
			}
			// Also surface any valid legacy customFDroidRepos inside the unified fdroidRepos list
			// while preserving prefs.customFDroidRepos for legacy compatibility.
			val legacyValidRepos = prefs.readCustomFDroidReposSafe()
			if (legacyValidRepos.isNotEmpty()) {
				val useLegacy = config.useCustomFDroidRepos == true
				val currentFDroid = prefs.readFDroidReposSafe().toMutableList()
				var changedFDroid = false
				for (legacy in legacyValidRepos) {
					val cleanBase = FDroidRepoConfig.normalizeRepoBaseUrl(legacy.baseUrl) ?: continue
					val cleanFp = FDroidRepoConfig.normalizeFingerprint((legacy.fingerprint as String?).orEmpty())
					if (cleanFp.isNotEmpty() && !FDroidRepoConfig.isValidSha256Fingerprint(cleanFp)) continue
					val legacyActive = legacy.enabled && useLegacy
					val existingIdx = currentFDroid.indexOfFirst { it.normalizedUrl.equals(cleanBase, ignoreCase = true) }
					if (existingIdx >= 0) {
						val existing = currentFDroid[existingIdx]
						if (legacyActive && !existing.enabled) {
							currentFDroid[existingIdx] = existing.copy(enabled = true)
							changedFDroid = true
						}
					} else {
						val safeId = legacy.id.ifBlank {
							"custom_" + cleanBase.lowercase(java.util.Locale.ROOT).hashCode().toUInt().toString(16)
						}
						currentFDroid.add(
							FDroidRepoConfig(
								id = safeId,
								name = legacy.name.trim().ifBlank { cleanBase },
								url = cleanBase,
								fingerprint = cleanFp,
								enabled = legacyActive,
								isBuiltIn = false,
								isTofuPinned = legacy.isTofuPinned && cleanFp.isNotEmpty()
							)
						)
						changedFDroid = true
					}
				}
				if (changedFDroid) {
					prefs.fdroidRepos.put(currentFDroid)
				}
			}

			val bgChecksEnabled = config.enableBackgroundChecks ?: true
			prefs.enableBackgroundChecks.put(bgChecksEnabled)
			prefs.backgroundCheckIntervalHours.put(
				BackgroundCheckInterval.fromHours(config.backgroundCheckIntervalHours ?: 24).hours
			)
			prefs.a11yThemeSubMode.put(
				(config.a11yThemeSubMode ?: SolarScheduleCalculator.SUBMODE_AUTO_SUN).coerceIn(
					SolarScheduleCalculator.SUBMODE_AUTO_SUN,
					SolarScheduleCalculator.SUBMODE_DARK_AAA
				)
			)
			config.a11ySunriseMinutes?.takeIf { it == SolarScheduleCalculator.UNSET_MINUTES || it in 0..1439 }?.let {
				prefs.a11ySunriseMinutes.put(it)
			}
			config.a11ySunsetMinutes?.takeIf { it == SolarScheduleCalculator.UNSET_MINUTES || it in 0..1439 }?.let {
				prefs.a11ySunsetMinutes.put(it)
			}
			config.a11yAccessibleUi?.let {
				prefs.a11yAccessibleUi.put(it)
			}
			config.appsGridColumns?.let {
				prefs.appsGridColumns.put(it.coerceIn(2, 3))
			}
			setTheme((config.theme ?: 0).coerceIn(THEME_SYSTEM, THEME_ACCESSIBILITY))
			val canEnableShizuku = (config.useShizukuInstaller ?: false) &&
				(sessionInstaller?.getShizukuSetupStatus()?.isReady == true)
			// Never auto-enable root installer or external agent automation from imported backup JSON (Q-01d).
			val requestedRootFromBackup = config.useRootInstaller == true
			val useRoot = false
			pendingEnableOnReady = false
			applySilentInstallMethod(
				when {
					canEnableShizuku -> SilentInstallMethod.SHIZUKU
					useRoot -> SilentInstallMethod.ROOT
					else -> SilentInstallMethod.STANDARD
				}
			)
			prefs.resetAgentAutomationDefaults()
			_agentAutomationMasterEnabledFlow.value = false
			_broadcastAutomationEnabledFlow.value = false
			_agentAutomationReadCheckEnabledFlow.value = false
			_agentAutomationInteractiveAskEnabledFlow.value = false
			_agentAutomationInstallOnCommandEnabledFlow.value = false
			val autoInstallEnabled = (config.autoInstallUpdates ?: false) && (canEnableShizuku || useRoot)
			prefs.autoInstallUpdates.put(autoInstallEnabled)
			prefs.autoInstallWifiOnly.put(config.autoInstallWifiOnly ?: true)
			prefs.autoInstallChargingOnly.put(config.autoInstallChargingOnly ?: true)
			config.autoUpdateDeferMode?.let { mode ->
				prefs.autoUpdateDeferMode.put(com.apkup.data.ui.AutoUpdateDeferMode.normalize(mode))
			}
			if (!autoInstallEnabled) {
				workManager?.let { ShizukuAutoUpdateWorker.cancel(it) }
			}
			prefs.downloadWifiOnly.put(config.downloadWifiOnly ?: false)
			prefs.downloadChargingOnly.put(config.downloadChargingOnly ?: false)
			prefs.backgroundCheckWifiOnly.put(config.backgroundCheckWifiOnly ?: false)
			val customFolderUri = (config.customDownloadFolderUri as String?).orEmpty()
			prefs.customDownloadFolderUri.put(customFolderUri)
			customDownloadFolderUriFlow.value = customFolderUri
			config.updateHistory?.let { importedHistory ->
				val sanitizedHistory = importedHistory.mapNotNull { candidate ->
					val entry = candidate as com.apkup.data.ui.UpdateHistoryEntry? ?: return@mapNotNull null
					val safePkg = (entry.packageName as String?).orEmpty().trim()
					if (!ApkIntegrityVerifier.isValidPackageName(safePkg)) return@mapNotNull null
					val rawPrevUrl = (entry.previousVersionUrl as String?).orEmpty().trim()
					val safePrevUrl = if (rawPrevUrl.startsWith("https://", ignoreCase = true)) rawPrevUrl else ""
					entry.copy(
						packageName = safePkg,
						appName = (entry.appName as String?).orEmpty().trim().take(200).ifBlank { safePkg },
						oldVersion = (entry.oldVersion as String?).orEmpty().take(100),
						newVersion = (entry.newVersion as String?).orEmpty().take(100),
						sourceName = (entry.sourceName as String?).orEmpty().take(100),
						installModeName = (entry.installModeName as String?).orEmpty().take(64),
						previousVersionUrl = safePrevUrl,
						whatsNew = com.apkup.util.sanitizeHistoryWhatsNew(entry.safeWhatsNew)
					)
				}
				if (mergeMode) {
					val existing = prefs.readUpdateHistorySafe()
					val mergedHistory = (sanitizedHistory + existing)
						.distinctBy { "${it.packageName}_${it.newVersionCode}_${it.installedAtMillis}" }
					prefs.replaceUpdateHistory(mergedHistory)
				} else {
					prefs.replaceUpdateHistory(sanitizedHistory)
				}
			}
			if (bgChecksEnabled) {
				workManager?.let { UpdatesWorker.launch(it, replaceExisting = true) }
			} else {
				workManager?.let { UpdatesWorker.cancel(it) }
			}
			refreshIgnoredVersions()
			refreshIgnoredApps()
			notifySnack(
				if (requestedRootFromBackup) R.string.backup_import_success_root_disabled
				else R.string.backup_import_success,
				if (requestedRootFromBackup) com.apkup.data.snack.SnackVisualType.WARNING
				else com.apkup.data.snack.SnackVisualType.SUCCESS
			)
			BackupImportResult(success = true, rootResetForSecurity = requestedRootFromBackup)
		}.getOrElse {
			notifySnack(R.string.backup_import_error, com.apkup.data.snack.SnackVisualType.ERROR)
			BackupImportResult(success = false)
		}
	}

	fun exportObtainiumJson(appNamesByPackage: Map<String, String> = emptyMap()): String {
		val bindings = prefs.readCustomRepoBindingsSafe()
		return ObtainiumManager.exportObtainium(bindings, appNamesByPackage)
	}

	fun parseObtainiumImportPreview(
		rawJson: String,
		installedPackageNames: Set<String>
	): ObtainiumImportPreview? {
		if (rawJson.length > MAX_BACKUP_JSON_CHARS) return null
		if (!ObtainiumManager.isObtainiumJson(rawJson)) return null
		return ObtainiumManager.buildImportPreview(rawJson, installedPackageNames)
	}

	fun applyObtainiumImport(
		preview: ObtainiumImportPreview,
		importInstalledMappings: Boolean,
		importFDroidRepos: Boolean,
		selectedWatchedPackages: Set<String>
	): Triple<Int, Int, Int> {
		var importedMappingsCount = 0
		var importedReposCount = 0
		var importedWatchedCount = 0

		val newBindings = mutableMapOf<String, RepoBinding>()
		if (importInstalledMappings && preview.matchedInstalledBindings.isNotEmpty()) {
			newBindings.putAll(preview.matchedInstalledBindings)
			importedMappingsCount += preview.matchedInstalledBindings.size
		}

		val installedPkgsInPreview = buildSet {
			addAll(preview.matchedInstalledBindings.keys)
			preview.matchedFDroidInstalledApps.forEach { add(it.packageName) }
			preview.matchedIzzyInstalledApps.forEach { add(it.packageName) }
			preview.itemResults
				.filter {
					it.outcome == ObtainiumItemOutcome.CUSTOM_FDROID_REPO &&
						ApkIntegrityVerifier.isValidPackageName(it.packageName)
				}
				.forEach { add(it.packageName) }
		}
		val selectedWatched = preview.uninstalledCandidateApps
			.filter { it.packageName in selectedWatchedPackages && it.packageName !in installedPkgsInPreview }
		var enableFDroidForWatched = preview.enableOfficialFDroid
		var enableIzzyForWatched = preview.enableIzzyOnDroid
		val requiredCustomRepoKeys = linkedSetOf<String>()
		val watchedToAdd = mutableListOf<WatchedAppEntry>()
		val nowMillis = System.currentTimeMillis()
		for (candidate in selectedWatched) {
			watchedToAdd += WatchedAppEntry(
				packageName = candidate.packageName,
				appName = candidate.appName,
				addedAtMillis = nowMillis
			)
			candidate.binding?.let { newBindings[candidate.packageName] = it }
			when (candidate.sourceType) {
				ObtainiumWatchedSourceType.FDROID_OFFICIAL -> enableFDroidForWatched = true
				ObtainiumWatchedSourceType.IZZYONDROID -> enableIzzyForWatched = true
				ObtainiumWatchedSourceType.CUSTOM_FDROID_REPO -> {
					val repoKey = candidate.customFDroidRepoKey?.takeIf { it.isNotBlank() }
						?: ObtainiumManager.normalizeCustomRepoKey(candidate.repoUrl)
					if (repoKey.isNotBlank()) {
						requiredCustomRepoKeys.add(repoKey)
					}
				}
				ObtainiumWatchedSourceType.GIT_FORGE -> Unit
			}
			importedWatchedCount++
		}
		if (watchedToAdd.isNotEmpty()) {
			prefs.addWatchedAppsBatch(watchedToAdd)
		}

		if (newBindings.isNotEmpty()) {
			if (repoMappingManager != null) {
				repoMappingManager.setCustomBindings(newBindings)
			} else {
				val merged = prefs.readCustomRepoBindingsSafe().toMutableMap()
				merged.putAll(newBindings)
				prefs.writeCustomRepoBindings(merged)
			}
			if (newBindings.values.any { it.isCodeberg } && !prefs.useCodeberg.get()) {
				prefs.useCodeberg.put(true)
			}
			if (newBindings.values.any { it.isGitLab } && !prefs.useGitLab.get()) {
				prefs.useGitLab.put(true)
			}
			if (newBindings.values.any { it.isGitHub } && !prefs.useGitHub.get()) {
				prefs.useGitHub.put(true)
			}
		}

		val reposToImport = when {
			importFDroidRepos -> preview.detectedFDroidRepos
			requiredCustomRepoKeys.isNotEmpty() -> preview.detectedFDroidRepos.filter { repo ->
				ObtainiumManager.normalizeCustomRepoKey(repo.baseUrl) in requiredCustomRepoKeys
			}
			else -> emptyList()
		}
		if (reposToImport.isNotEmpty()) {
			for (repo in reposToImport) {
				val host = repo.baseUrl.toHttpUrlOrNull()?.host
				if (RepoHostValidator.isAllowedRepoHost(host, allowLanHosts = false) &&
					addFDroidRepoConfig(
						rawUrl = repo.baseUrl,
						explicitName = repo.name,
						explicitFingerprint = repo.fingerprint
					).isSuccess
				) {
					importedReposCount++
				}
			}
		}

		if (enableFDroidForWatched) {
			if (!prefs.useIzzyOnDroid.get()) {
				prefs.useIzzyOnDroid.put(true)
			}
			prefs.setFDroidRepoEnabled(com.apkup.data.fdroid.FDroidRepoConfig.ID_FDROID_OFFICIAL, true)
		}
		if (enableIzzyForWatched) {
			if (!prefs.useIzzyOnDroid.get()) {
				prefs.useIzzyOnDroid.put(true)
			}
			prefs.setFDroidRepoEnabled(com.apkup.data.fdroid.FDroidRepoConfig.ID_IZZYONDROID, true)
		}

		val importedPreReleasePkgs = buildSet {
			if (importInstalledMappings) {
				addAll(preview.matchedInstalledBindings.keys)
			}
			addAll(preview.matchedFDroidInstalledApps.map { it.packageName })
			addAll(preview.matchedIzzyInstalledApps.map { it.packageName })
			addAll(selectedWatched.map { it.packageName })
			if (importFDroidRepos) {
				preview.itemResults
					.filter { it.outcome == ObtainiumItemOutcome.CUSTOM_FDROID_REPO && it.packageName.isNotBlank() }
					.forEach { add(it.packageName) }
			}
		}
		val preReleaseBatch = preview.preReleasePackages
			.filter { it in importedPreReleasePkgs }
			.associateWith { com.apkup.data.ui.PreReleaseOverride.ALLOW }
		if (preReleaseBatch.isNotEmpty()) {
			prefs.setAppPreReleaseOverridesBatch(preReleaseBatch)
		}

		val enabledStoreCount = (if (enableFDroidForWatched) 1 else 0) + (if (enableIzzyForWatched) 1 else 0)
		val totalReposImported = importedReposCount + enabledStoreCount
		val summaryMsg = stringer?.get(
			R.string.obtainium_import_success_summary,
			importedMappingsCount,
			totalReposImported,
			importedWatchedCount
		)
		if (summaryMsg != null) {
			notifyTextSnack(summaryMsg, com.apkup.data.snack.SnackVisualType.SUCCESS)
		} else {
			notifySnack(R.string.obtainium_import_success, com.apkup.data.snack.SnackVisualType.SUCCESS)
		}
		return Triple(importedMappingsCount, importedReposCount, importedWatchedCount)
	}

	fun notifyObtainiumImportInvalid() {
		notifySnack(R.string.backup_import_error, com.apkup.data.snack.SnackVisualType.ERROR)
	}

	fun notifyObtainiumExported(success: Boolean) {
		notifySnack(
			if (success) R.string.backup_obtainium_export_success else R.string.backup_import_error,
			if (success) com.apkup.data.snack.SnackVisualType.SUCCESS else com.apkup.data.snack.SnackVisualType.ERROR
		)
	}

	fun buildObtainiumDiagnosticReportJson(
		preview: ObtainiumImportPreview,
		rawErrorLogs: List<String> = emptyList()
	): String = ObtainiumManager.buildImportDiagnosticReportJson(
		preview = preview,
		rawErrorLogs = rawErrorLogs
	)

	fun buildStarredDiagnosticReportJson(
		fetchResults: List<StarredFetchResult>,
		rawErrorLogs: List<String> = emptyList()
	): String = StarredReposManager.buildStarredDiagnosticReportJson(
		fetchResults = fetchResults,
		rawErrorLogs = rawErrorLogs
	)

	private fun readForgeToken(forge: StarredForge): String = when (forge) {
		StarredForge.GITHUB -> prefs.githubToken.get()
		StarredForge.GITLAB -> prefs.gitlabToken.get()
		StarredForge.CODEBERG -> prefs.codebergToken.get()
	}

	suspend fun fetchStarredRepos(
		forge: StarredForge,
		username: String,
		installedAppsByPkg: Map<String, String>,
		fdroidCacheDir: File? = null
	): StarredFetchResult {
		return StarredReposManager.fetchStarredRepos(
			okHttpClient = okHttpClient,
			forge = forge,
			username = username,
			rawToken = readForgeToken(forge),
			knownBindings = repoMappingManager?.getKnownBindings().orEmpty(),
			customBindings = prefs.readCustomRepoBindingsSafe(),
			installedAppsByPkg = installedAppsByPkg,
			fdroidCacheDir = fdroidCacheDir
		)
	}

	suspend fun probeStarredRepoApkAndPackage(
		forge: StarredForge,
		fullSlug: String,
		fdroidCacheDir: File? = null
	): ApkProbeResult = StarredReposManager.probeApkReleaseAndPackageId(
		okHttpClient = okHttpClient,
		forge = forge,
		fullSlug = fullSlug,
		rawToken = readForgeToken(forge),
		detectPackageId = true,
		fdroidCacheDir = fdroidCacheDir
	)

	suspend fun probeStarredCandidatesForApk(
		forge: StarredForge,
		candidates: List<StarredImportCandidate>,
		fdroidCacheDir: File? = null
	): Map<String, ApkProbeResult> = StarredReposManager.probeCandidatesBatch(
		okHttpClient = okHttpClient,
		forge = forge,
		candidates = candidates,
		rawToken = readForgeToken(forge),
		fdroidCacheDir = fdroidCacheDir
	)

	fun applyStarredReposImport(
		selectedTargets: List<Pair<String, StarredImportCandidate>>,
		installedPackages: Set<String>
	): Pair<Int, Int> {
		var linkedInstalledCount = 0
		var watchedAddedCount = 0
		val uniqueByPkg = linkedMapOf<String, StarredImportCandidate>()
		for ((rawPkg, candidate) in selectedTargets) {
			val pkg = rawPkg.trim()
			if (!ApkIntegrityVerifier.isValidPackageName(pkg)) continue
			uniqueByPkg[pkg] = candidate
		}

		val newBindings = mutableMapOf<String, RepoBinding>()
		val watchedToAdd = mutableListOf<WatchedAppEntry>()
		val nowMillis = System.currentTimeMillis()
		for ((pkg, candidate) in uniqueByPkg) {
			newBindings[pkg] = candidate.binding
			if (pkg in installedPackages) {
				linkedInstalledCount++
			} else {
				val displayName = candidate.matchedAppName?.trim()?.takeIf { it.isNotEmpty() }
					?: candidate.item.name.trim().ifBlank { pkg }
				watchedToAdd += WatchedAppEntry(
					packageName = pkg,
					appName = displayName,
					addedAtMillis = nowMillis
				)
				watchedAddedCount++
			}
		}
		if (watchedToAdd.isNotEmpty()) {
			prefs.addWatchedAppsBatch(watchedToAdd)
		}

		if (newBindings.isNotEmpty()) {
			if (repoMappingManager != null) {
				repoMappingManager.setCustomBindings(newBindings)
			} else {
				val merged = prefs.readCustomRepoBindingsSafe().toMutableMap()
				merged.putAll(newBindings)
				prefs.writeCustomRepoBindings(merged)
			}
			if (newBindings.values.any { it.isCodeberg } && !prefs.useCodeberg.get()) {
				prefs.useCodeberg.put(true)
			}
			if (newBindings.values.any { it.isGitLab } && !prefs.useGitLab.get()) {
				prefs.useGitLab.put(true)
			}
			if (newBindings.values.any { it.isGitHub } && !prefs.useGitHub.get()) {
				prefs.useGitHub.put(true)
			}
		}

		val msg = stringer?.get(R.string.starred_import_success, linkedInstalledCount, watchedAddedCount)
		if (msg != null) {
			notifyTextSnack(msg, com.apkup.data.snack.SnackVisualType.SUCCESS)
		} else {
			notifySnack(R.string.obtainium_import_success, com.apkup.data.snack.SnackVisualType.SUCCESS)
		}
		return linkedInstalledCount to watchedAddedCount
	}

	fun notifyBackupExported(success: Boolean) {
		notifySnack(
			if (success) R.string.backup_export_success else R.string.backup_import_error,
			if (success) com.apkup.data.snack.SnackVisualType.SUCCESS else com.apkup.data.snack.SnackVisualType.ERROR
		)
	}

	fun buildDiagnosticLogReport(includeLogcat: Boolean = false): String {
		val journal = appJournal ?: AppJournal(journalFile = null)
		val activeSources = buildList {
			if (prefs.useApkMirror.get()) add("ApkMirror")
			if (prefs.usePlay.get()) add("Google Play")
			if (prefs.useIzzyOnDroid.get()) add("IzzyOnDroid")
			if (prefs.useGitHub.get()) add("GitHub")
			if (prefs.useGitLab.get()) add("GitLab")
			if (prefs.useCodeberg.get()) add("Codeberg")
			if (prefs.useCustomFDroidRepos.get()) {
				val activeCustom = prefs.readCustomFDroidReposSafe().count { it.enabled }
				if (activeCustom > 0) {
					add("Custom F-Droid ($activeCustom)")
				}
			}
		}
		// Logcat is strictly opt-in (Q-04d).
		return journal.buildDiagnosticReport(
			appVersionName = BuildConfig.VERSION_NAME,
			appVersionCode = BuildConfig.VERSION_CODE,
			packageName = BuildConfig.APPLICATION_ID,
			shizukuStatus = sessionInstaller?.getShizukuSetupStatus(),
			activeSources = activeSources,
			includeLogcat = includeLogcat
		)
	}

	fun notifyDiagnosticLogExported(success: Boolean) {
		notifySnack(
			if (success) R.string.diagnostic_log_export_success else R.string.diagnostic_log_export_error,
			if (success) com.apkup.data.snack.SnackVisualType.SUCCESS else com.apkup.data.snack.SnackVisualType.ERROR
		)
	}

	fun getIncludePreReleasesGlobal(): Boolean = prefs.includePreReleasesGlobal.get()
	fun setIncludePreReleasesGlobal(enabled: Boolean) {
		prefs.includePreReleasesGlobal.put(enabled)
	}

	fun getIncludeSelfUpdatePreReleases(): Boolean = prefs.includeSelfUpdatePreReleases.get()
	fun setIncludeSelfUpdatePreReleases(enabled: Boolean) {
		prefs.includeSelfUpdatePreReleases.put(enabled)
	}

	fun getAllowedPreReleaseChannels(): Set<String> = prefs.readAllowedPreReleaseChannelsSafe()
	fun setPreReleaseChannelEnabled(channel: String, enabled: Boolean) {
		prefs.setPreReleaseChannelEnabled(channel, enabled)
	}

	fun getAutoUpdateWindowEnabled(): Boolean = prefs.autoUpdateWindowEnabled.get()
	fun setAutoUpdateWindowEnabled(enabled: Boolean) {
		prefs.autoUpdateWindowEnabled.put(enabled)
	}

	fun getAutoUpdateWindowMode(): String = prefs.autoUpdateWindowMode.get()
	fun setAutoUpdateWindowMode(mode: String) {
		if (mode == com.apkup.data.ui.UpdateWindowMode.ALLOW_ONLY || mode == com.apkup.data.ui.UpdateWindowMode.QUIET_PAUSE) {
			prefs.autoUpdateWindowMode.put(mode)
		}
	}

	fun getAutoUpdateWindowStartMinutes(): Int = prefs.autoUpdateWindowStartMinutes.get()
	fun setAutoUpdateWindowStartMinutes(minutes: Int) {
		prefs.autoUpdateWindowStartMinutes.put(com.apkup.data.ui.UpdateWindowEvaluator.normalizeMinutes(minutes))
	}

	fun getAutoUpdateWindowEndMinutes(): Int = prefs.autoUpdateWindowEndMinutes.get()
	fun setAutoUpdateWindowEndMinutes(minutes: Int) {
		prefs.autoUpdateWindowEndMinutes.put(com.apkup.data.ui.UpdateWindowEvaluator.normalizeMinutes(minutes))
	}

	fun getEnableRollbackBackups(): Boolean = prefs.enableRollbackBackups.get()
	fun setEnableRollbackBackups(enabled: Boolean) {
		prefs.enableRollbackBackups.put(enabled)
	}

	fun getRollbackMaxBudgetMb(): Int =
		com.apkup.util.RollbackBackupManager.normalizeBudgetMb(prefs.rollbackMaxBudgetMb.get())

	fun setRollbackMaxBudgetMb(budgetMb: Int, onApplied: ((Int, Long) -> Unit)? = null) {
		val normalized = com.apkup.util.RollbackBackupManager.normalizeBudgetMb(budgetMb)
		prefs.rollbackMaxBudgetMb.put(normalized)
		applyRollbackRetentionNow(onApplied)
	}

	fun getRollbackMaxAgeDays(): Int =
		com.apkup.util.RollbackBackupManager.normalizeMaxAgeDays(prefs.rollbackMaxAgeDays.get())

	fun setRollbackMaxAgeDays(maxAgeDays: Int, onApplied: ((Int, Long) -> Unit)? = null) {
		val normalized = com.apkup.util.RollbackBackupManager.normalizeMaxAgeDays(maxAgeDays)
		prefs.rollbackMaxAgeDays.put(normalized)
		applyRollbackRetentionNow(onApplied)
	}

	fun getRollbackBackupStats(): Pair<Int, Long> =
		rollbackBackupManager?.getBackupStats() ?: (0 to 0L)

	fun applyRollbackRetentionNow(onApplied: ((Int, Long) -> Unit)? = null) {
		val manager = rollbackBackupManager ?: return
		val budgetBytes = com.apkup.util.RollbackBackupManager.budgetMbToBytes(getRollbackMaxBudgetMb())
		val maxAgeDays = getRollbackMaxAgeDays()
		viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
			val result = runCatching {
				manager.cleanExpiredBackupsWithStats(maxAgeDays = maxAgeDays, maxTotalBytes = budgetBytes)
			}.getOrNull()
			val updatedCount = result?.remainingCount ?: 0
			val updatedBytes = result?.remainingBytes ?: 0L
			kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
				onApplied?.invoke(updatedCount, updatedBytes)
			}
		}
	}

	fun clearAllRollbackBackups(onFinished: ((Int, Long) -> Unit)? = null) {
		val manager = rollbackBackupManager ?: return
		viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
			val (oldCount, _) = runCatching { manager.getBackupStats() }.getOrDefault(0 to 0L)
			runCatching { manager.clearAllBackups() }
			val updated = runCatching { manager.getBackupStats() }.getOrDefault(0 to 0L)
			if (oldCount > 0) {
				notifySnack(R.string.rollback_backups_cleared_snack, com.apkup.data.snack.SnackVisualType.SUCCESS)
			}
			kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
				onFinished?.invoke(updated.first, updated.second)
			}
		}
	}

	fun previewAppWatcherJson(
		rawJson: String,
		installedPackages: Set<String>
	): com.apkup.util.AppWatcherImportSummary? {
		if (rawJson.length > MAX_BACKUP_JSON_CHARS) return null
		return com.apkup.util.AppWatcherImporter.parseExportJson(
			rawJson = rawJson,
			installedPackages = installedPackages,
			existingWatched = prefs.readWatchedAppsSafe()
		)
	}

	fun applyAppWatcherImport(summary: com.apkup.util.AppWatcherImportSummary) {
		prefs.addWatchedAppsBatch(summary.addedEntries)
		val msg = stringer?.let { str ->
			runCatching {
				str.get(
					R.string.app_watcher_import_success,
					summary.addedEntries.size,
					summary.skippedInstalledCount
				)
			}.getOrNull()
		} ?: "App Watcher: ${summary.addedEntries.size} imported (${summary.skippedInstalledCount} installed skipped)"
		notifyTextSnack(msg, com.apkup.data.snack.SnackVisualType.SUCCESS)
	}

	fun importAppWatcherJson(
		rawJson: String,
		installedPackages: Set<String>
	): com.apkup.util.AppWatcherImportSummary? {
		val summary = previewAppWatcherJson(rawJson, installedPackages)
		if (summary == null) {
			notifySnack(R.string.app_watcher_import_error, com.apkup.data.snack.SnackVisualType.ERROR)
			return null
		}
		applyAppWatcherImport(summary)
		return summary
	}

	private fun notifySnack(
		resId: Int,
		visualType: com.apkup.data.snack.SnackVisualType = com.apkup.data.snack.SnackVisualType.INFO
	) {
		val snack = snackBar ?: return
		val str = stringer ?: return
		snack.snackBar(viewModelScope, TextSnack(str.get(resId), visualType = visualType))
	}

}
