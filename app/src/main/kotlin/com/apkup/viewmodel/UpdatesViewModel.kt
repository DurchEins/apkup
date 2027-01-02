package com.apkup.viewmodel

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import androidx.compose.material3.SnackbarDuration
import androidx.compose.ui.platform.UriHandler
import androidx.lifecycle.viewModelScope
import com.apkup.R
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.snack.TextSnack
import com.apkup.data.ui.ApkMirrorSource
import com.apkup.data.ui.AppInstallStatus
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.CodebergSource
import com.apkup.data.ui.CustomFDroidSource
import com.apkup.data.ui.FDroidSource
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.GitLabSource
import com.apkup.data.ui.IgnoredVersionEntry
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.IzzyOnDroidSource
import com.apkup.data.ui.Link
import com.apkup.data.ui.OpenFailureDetailsRequest
import com.apkup.data.ui.PlaySource
import com.apkup.data.ui.Source
import com.apkup.data.ui.TrackedUpdateFailure
import com.apkup.data.ui.UpdateCheckResult
import com.apkup.data.ui.UpdateHistoryEntry
import com.apkup.data.ui.UpdateInstallMode
import com.apkup.data.ui.UpdatesUiState
import com.apkup.data.ui.findMatchingUpdate
import com.apkup.data.ui.isMeaningfulVersionUpgrade
import com.apkup.data.ui.mergeRetainedUpdatesDuringCheck
import com.apkup.data.ui.removeId
import com.apkup.data.ui.removePackageName
import com.apkup.data.ui.selectNonApkMirrorDirectAlternative
import com.apkup.data.ui.setProgress
import com.apkup.data.ui.toUpdatesUiState
import com.apkup.data.ui.updateCheckLoadingState
import com.apkup.prefs.Prefs
import com.apkup.repository.ApkMirrorResolver
import com.apkup.repository.UpdatesRepository
import com.apkup.service.DownloadTaskState
import com.apkup.util.AppJournal
import com.apkup.util.Badger
import com.apkup.util.BatchProgressSummary
import com.apkup.util.DownloadStorageManager
import com.apkup.util.Downloader
import com.apkup.util.InstallLog
import com.apkup.util.SessionInstaller
import com.apkup.util.SnackBar
import com.apkup.util.Stringer
import com.apkup.util.UpdatesNotification
import com.apkup.util.buildUpdateHistoryEntry
import com.apkup.util.openSafeHttpsUri
import com.apkup.util.launchWithMutex
import com.apkup.worker.DownloadCoordinator
import com.apkup.worker.DownloadWorkerIssueType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong

class UpdatesViewModel(
	private val updatesRepository: UpdatesRepository,
	private val installer: SessionInstaller,
	private val prefs: Prefs,
	private val badger: Badger,
	private val downloader: Downloader,
	private val snackBar: SnackBar,
	private val stringer: Stringer,
	private val installLog: InstallLog,
	context: Context? = null,
	private val apkMirrorResolver: ApkMirrorResolver? = null,
	private val updatesNotification: UpdatesNotification? = null,
	private val downloadCoordinator: DownloadCoordinator? = null,
	internal val isUnmeteredWifiConnectedOverride: (() -> Boolean)? = null,
	internal val isDeviceChargingOverride: (() -> Boolean)? = null,
	internal val batchSafetyCheckerOverride: ((Context, File) -> com.apkup.util.BatchSafetyStatus)? = null
) : InstallViewModel(downloader, installer, snackBar, stringer, installLog, prefs) {

	private val appContext: Context? = context?.applicationContext ?: context
	private val scanMutex = Mutex()
	private val uiStateMutex = Mutex()
	private var updateCheckJob: Job? = null

	@Volatile
	private var rawLatestUpdates: List<AppUpdate> = emptyList()

	@Volatile
	private var retainedUpdatesDuringCheck: List<AppUpdate> = emptyList()

	private val state = MutableStateFlow<UpdatesUiState>(UpdatesUiState.Loading)

	private val _showInstallPermissionDialog = MutableStateFlow(false)
	val showInstallPermissionDialog: StateFlow<Boolean> = _showInstallPermissionDialog.asStateFlow()

	private val installPermissionContinuationLock = Any()
	private var pendingInstallPermissionAction: (() -> Unit)? = null
	private var reopenInstallPermissionDialogIfStillMissing: Boolean = false

	private val _showMobileDataDialog = MutableStateFlow(false)
	val showMobileDataDialog: StateFlow<Boolean> = _showMobileDataDialog.asStateFlow()

	private val _showBatteryPromptDialog = MutableStateFlow(false)
	val showBatteryPromptDialog: StateFlow<Boolean> = _showBatteryPromptDialog.asStateFlow()

	private val _batchSafetyWarning = MutableStateFlow<com.apkup.util.BatchSafetyStatus?>(null)
	val batchSafetyWarning: StateFlow<com.apkup.util.BatchSafetyStatus?> = _batchSafetyWarning.asStateFlow()

	enum class OfflineSilentInstallerType {
		NONE,
		SHIZUKU,
		ROOT,
		BOTH
	}

	data class PlayIntegrityGuardPrompt(
		val pairipApps: List<AppUpdate>,
		val shizukuOfflinePlayApps: List<AppUpdate>,
		val totalCandidates: Int,
		val offlineInstallerType: OfflineSilentInstallerType = if (shizukuOfflinePlayApps.isNotEmpty()) {
			OfflineSilentInstallerType.SHIZUKU
		} else {
			OfflineSilentInstallerType.NONE
		}
	) {
		val isBatch: Boolean get() = totalCandidates > 1
		val hasPairip: Boolean get() = pairipApps.isNotEmpty()
		val hasShizukuOffline: Boolean
			get() = shizukuOfflinePlayApps.isNotEmpty() &&
				(offlineInstallerType == OfflineSilentInstallerType.SHIZUKU ||
					offlineInstallerType == OfflineSilentInstallerType.BOTH)
		val hasRootOffline: Boolean
			get() = shizukuOfflinePlayApps.isNotEmpty() &&
				(offlineInstallerType == OfflineSilentInstallerType.ROOT ||
					offlineInstallerType == OfflineSilentInstallerType.BOTH)
		val hasOfflineSilentInstaller: Boolean get() = shizukuOfflinePlayApps.isNotEmpty()
		val offlineSilentPlayApps: List<AppUpdate> get() = shizukuOfflinePlayApps
		val protectedPackages: Set<String>
			get() = (pairipApps + shizukuOfflinePlayApps).map { it.packageName }.toSet()
		val hasSafeRemaining: Boolean
			get() = totalCandidates > protectedPackages.size
	}

	private data class PendingPlayIntegrityGuard(
		val prompt: PlayIntegrityGuardPrompt,
		val onProceedAll: () -> Unit,
		val onSkipProtected: (() -> Unit)? = null
	)

	private val playIntegrityGuardLock = Any()
	private var pendingPlayIntegrityGuard: PendingPlayIntegrityGuard? = null
	private val _playIntegrityGuardPrompt = MutableStateFlow<PlayIntegrityGuardPrompt?>(null)
	val playIntegrityGuardPrompt: StateFlow<PlayIntegrityGuardPrompt?> = _playIntegrityGuardPrompt.asStateFlow()
	private val refreshJobLock = Any()

	private val _readyUpdateIds = MutableStateFlow<Set<Int>>(emptySet())
	val readyUpdateIds: StateFlow<Set<Int>> = _readyUpdateIds.asStateFlow()

	private val openFailureDetailsRequestSeq = AtomicLong(0L)
	private val _pendingOpenFailureDetailsRequest = MutableStateFlow<OpenFailureDetailsRequest?>(null)
	val pendingOpenFailureDetailsRequest: StateFlow<OpenFailureDetailsRequest?> =
		_pendingOpenFailureDetailsRequest.asStateFlow()

	val hasCompletedOnboardingFlow: StateFlow<Boolean> = prefs.hasCompletedOnboardingFlow

	fun requestOpenFailureDetails(packageName: String = "", updateId: Int = 0) {
		_pendingOpenFailureDetailsRequest.value = OpenFailureDetailsRequest(
			packageName = packageName.trim(),
			updateId = updateId,
			requestId = openFailureDetailsRequestSeq.incrementAndGet()
		)
	}

	fun consumePendingOpenFailureDetailsRequest(request: OpenFailureDetailsRequest) {
		_pendingOpenFailureDetailsRequest.compareAndSet(request, null)
	}

	private val emptyActiveTasks = MutableStateFlow<Map<Int, DownloadTaskState>>(emptyMap())
	val activeTasksFlow: StateFlow<Map<Int, DownloadTaskState>> =
		downloadCoordinator?.activeTasksFlow ?: emptyActiveTasks.asStateFlow()

	private val emptyCompletedTasks = MutableStateFlow<List<DownloadTaskState>>(emptyList())
	val completedTasksFlow: StateFlow<List<DownloadTaskState>> =
		downloadCoordinator?.completedTasksFlow ?: emptyCompletedTasks.asStateFlow()

	private val emptyBatchProgress = MutableStateFlow<BatchProgressSummary?>(null)
	val batchProgressFlow: StateFlow<BatchProgressSummary?> =
		downloadCoordinator?.batchProgressFlow ?: emptyBatchProgress.asStateFlow()

	private val emptyFailedUpdates = MutableStateFlow<Map<String, TrackedUpdateFailure>>(emptyMap())
	val failedUpdatesFlow: StateFlow<Map<String, TrackedUpdateFailure>> =
		downloadCoordinator?.failedUpdatesFlow ?: emptyFailedUpdates.asStateFlow()

	private val emptyFailedBatchUpdates = MutableStateFlow<List<AppUpdate>>(emptyList())
	val failedBatchUpdatesFlow: StateFlow<List<AppUpdate>> =
		downloadCoordinator?.failedBatchUpdatesFlow ?: emptyFailedBatchUpdates.asStateFlow()

	val updateHistoryFlow: StateFlow<List<UpdateHistoryEntry>> = prefs.updateHistoryFlow
	val pinnedAppSourcesFlow: StateFlow<Map<String, String>> = prefs.pinnedAppSourcesFlow

	private var pendingMobileDataInstallAction: (() -> Unit)? = null
	private var pendingBatteryInstallAction: (() -> Unit)? = null
	private var pendingBatchSafetyAction: (() -> Unit)? = null

	private data class TaskPhaseSnapshot(
		val isQueued: Boolean,
		val isWaitingForInstall: Boolean,
		val isInstalling: Boolean,
		val isResolvingLink: Boolean,
		val isSaveOnly: Boolean
	)

	@Volatile
	private var isAppInForeground: Boolean = true

	@Volatile
	private var lastEvaluatedReadyCandidateKeys: Set<Pair<Int, Long>> = emptySet()

	@Volatile
	private var lastCheckEmissionUpdatesRef: List<AppUpdate>? = null

	@Volatile
	private var lastCheckEmissionSourceErrors: Map<String, String>? = null

	@Volatile
	private var lastCheckEmissionHasFailures: Boolean? = null

	internal var fullCheckResultProcessingCountForTest: Int = 0
		private set

	internal var progressFastPathCountForTest: Int = 0
		private set

	private fun resetCheckEmissionTracking() {
		lastCheckEmissionUpdatesRef = null
		lastCheckEmissionSourceErrors = null
		lastCheckEmissionHasFailures = null
	}

	private fun getCacheDir(): File =
		appContext?.let { DownloadStorageManager.getDownloadDir(it) }
			?: File(System.getProperty("java.io.tmpdir") ?: ".", "apkup_cache")

	init {
		viewModelScope.launch(Dispatchers.IO) {
			downloader.cleanupOrphanStagingFilesOnIo(
				cacheDir = getCacheDir(),
				unreadyMinAgeMs = DownloadStorageManager.ABANDONED_TEMP_MAX_AGE_MS
			)
		}
		subscribeToInstallStatus()
		subscribeToInstallProgress { progress ->
			viewModelScope.launch(Dispatchers.IO) {
				uiStateMutex.withLock {
					if (downloadCoordinator == null || activeTasksFlow.value.containsKey(progress.id)) {
						state.value = successState(state.value.mutableUpdates().setProgress(progress))
					}
				}
			}
		}
		if (downloadCoordinator != null) {
			viewModelScope.launch(Dispatchers.Main.immediate) {
				downloadCoordinator.safFallbackEvents.collect { labelOrLocation ->
					notifySafFallbackUsed(labelOrLocation)
				}
			}
			viewModelScope.launch(Dispatchers.IO) {
				downloadCoordinator.workerIssueEvents.collect { issue ->
					val (msgRes, visualType) = when (issue.type) {
						DownloadWorkerIssueType.FOREGROUND_START_BLOCKED,
						DownloadWorkerIssueType.FOREGROUND_UPDATE_FAILED ->
							R.string.download_worker_foreground_blocked to com.apkup.data.snack.SnackVisualType.WARNING
						DownloadWorkerIssueType.WORKER_ENQUEUE_FAILED ->
							R.string.download_worker_enqueue_failed to com.apkup.data.snack.SnackVisualType.ERROR
						DownloadWorkerIssueType.WORKER_INTERRUPTED ->
							R.string.download_worker_interrupted to com.apkup.data.snack.SnackVisualType.WARNING
					}
					val msg = runCatching { stringer.get(msgRes) }.getOrNull()
					if (!msg.isNullOrBlank()) {
						snackBar.snackBar(viewModelScope, TextSnack(msg, visualType = visualType))
					}
				}
			}
			viewModelScope.launch(Dispatchers.IO) {
				var lastTaskPhases: Map<Int, TaskPhaseSnapshot> = emptyMap()
				downloadCoordinator.activeTasksFlow.collect { activeMap ->
					uiStateMutex.withLock {
						val currentList = state.value.mutableUpdates()
						var modified = false
						currentList.forEachIndexed { index, appUpdate ->
							val task = activeMap[appUpdate.id]
								?: activeMap.values.firstOrNull { it.packageName == appUpdate.packageName }
							if (task != null) {
								val updated = appUpdate.copy(
									isInstalling = task.isInstalling,
									isQueued = task.isQueued || task.isWaitingForInstall,
									progress = task.progress,
									total = if (task.total > 0) task.total else appUpdate.total
								)
								if (currentList[index] != updated) {
									currentList[index] = updated
									modified = true
								}
							} else if (appUpdate.isInstalling || appUpdate.isQueued || appUpdate.progress > 0L) {
								val reset = appUpdate.copy(
									isInstalling = false,
									isQueued = false,
									progress = 0L
								)
								currentList[index] = reset
								modified = true
							}
						}
						if (modified) {
							state.value = successState(currentList)
						}
						val currentTaskPhases = activeMap.mapValues { (_, task) ->
							TaskPhaseSnapshot(
								isQueued = task.isQueued,
								isWaitingForInstall = task.isWaitingForInstall,
								isInstalling = task.isInstalling,
								isResolvingLink = task.isResolvingLink,
								isSaveOnly = task.isSaveOnly
							)
						}
						if (currentTaskPhases != lastTaskPhases) {
							lastTaskPhases = currentTaskPhases
							refreshReadyUpdateIds()
						}
					}
				}
			}
		}
		viewModelScope.launch(Dispatchers.IO) {
			prefs.showSystemAppsFlow
				.drop(1)
				.collect {
					val updatedApps = updatesRepository.getInstalledApps()
					refresh(
						load = true,
						installedAppsSnapshot = updatedApps,
						filterRetainedBySnapshot = true
					)
				}
		}
	}

	fun clearUpdateHistory() = prefs.clearUpdateHistory()

	fun clearCompletedDownloadTasks() {
		downloadCoordinator?.clearCompletedTasks()
	}

	fun getUpdatesSortOrder(): String = prefs.updatesSortOrder.get()

	fun setUpdatesSortOrder(orderName: String) = prefs.updatesSortOrder.put(orderName)

	fun getCustomRepoBinding(packageName: String): RepoBinding? =
		prefs.readCustomRepoBindingsSafe()[packageName]

	fun pinAppSource(packageName: String, sourceKey: String?) =
		prefs.pinAppSource(packageName, sourceKey)

	val appPreReleaseOverridesFlow: StateFlow<Map<String, String>> = prefs.appPreReleaseOverridesFlow

	fun getAppPreReleaseOverride(packageName: String): String =
		prefs.getAppPreReleaseOverride(packageName)

	fun setAppPreReleaseOverride(packageName: String, mode: String?) =
		prefs.setAppPreReleaseOverride(packageName, mode)

	fun isRootReady(): Boolean = installer.isRootReady()

	suspend fun executeRollback(
		packageName: String,
		backupTarget: File,
		cleanReinstallWithRoot: Boolean = false
	): com.apkup.util.RollbackInstallResult =
		installer.executeRollbackInstall(packageName, backupTarget, cleanReinstallWithRoot)

	fun markWatchedAppSeen(update: AppUpdate) = viewModelScope.launchWithMutex(uiStateMutex, Dispatchers.IO) {
		prefs.markWatchedAppSeen(update.packageName, update.version, update.versionCode)
		rawLatestUpdates = rawLatestUpdates.filterNot { it.packageName == update.packageName }
		val updatedList = state.value.mutableUpdates().removePackageName(update.packageName)
		setSuccess(
			updates = updatedList,
			hasSourceErrors = state.value.hasSourceErrors(),
			sourceErrors = state.value.sourceErrors(),
			lastCheckedAtMillis = state.value.lastCheckedAtMillis(),
			refreshWidget = false
		)
		updatesRepository.saveSnapshotToCache(
			result = UpdateCheckResult(
				updates = updatedList,
				successfulRequests = 1,
				failedRequests = if (state.value.hasSourceErrors()) 1 else 0,
				totalApps = state.value.totalApps(),
				sourceErrors = state.value.sourceErrors()
			),
			timestampMillis = state.value.lastCheckedAtMillis() ?: System.currentTimeMillis()
		)
		appContext?.let { com.apkup.widget.UpdatesWidgetProvider.notifyWidgetDataChanged(it, isChecking = false) }
		val msg = runCatching { stringer.get(R.string.watched_mark_seen_snack, update.version) }
			.getOrDefault("Marked v${update.version} as seen")
		snackBar.snackBar(viewModelScope, TextSnack(msg, visualType = com.apkup.data.snack.SnackVisualType.SUCCESS))
	}

	fun isDirectApkMirrorEnabled(): Boolean = prefs.directApkMirrorDownloads.get()

	fun isUseApkMirrorEnabled(): Boolean = prefs.useApkMirror.get()

	fun isUsePlayEnabled(): Boolean = prefs.usePlay.get()

	fun getEnabledFDroidRepoNames(): List<String> = buildList {
		if (prefs.useIzzyOnDroid.get()) {
			prefs.getFDroidRepos().filter { it.enabled }.forEach { add(it.name) }
		}
	}

	fun getActiveSourceNames(): List<String> = buildList {
		if (prefs.useApkMirror.get()) add("APKMirror")
		if (prefs.usePlay.get()) add("Google Play")
		if (prefs.useIzzyOnDroid.get()) {
			val enabledFDroidRepos = prefs.getFDroidRepos().filter { it.enabled }
			enabledFDroidRepos.forEach { add(it.name) }
		}
		if (prefs.useGitHub.get()) add("GitHub")
		if (prefs.useGitLab.get()) add("GitLab")
		if (prefs.useCodeberg.get()) add("Codeberg")
		if (prefs.useCustomFDroidRepos.get()) {
			val customRepos = prefs.readCustomFDroidReposSafe().filter { it.enabled }
			customRepos.forEach { add(it.name) }
		}
	}

	fun canProceedWithInstall(): Boolean =
		installer.isSilentInstallerReady() || installer.canRequestPackageInstalls()

	suspend fun canProceedWithInstallAsync(): Boolean = withContext(Dispatchers.IO) {
		installer.isSilentInstallerReadyAsync() || installer.canRequestPackageInstalls()
	}

	fun triggerInstallPermissionPrompt(onPermissionGranted: (() -> Unit)? = null) {
		synchronized(installPermissionContinuationLock) {
			if (onPermissionGranted != null) {
				pendingInstallPermissionAction = onPermissionGranted
			}
			reopenInstallPermissionDialogIfStillMissing = false
		}
		_showInstallPermissionDialog.value = true
	}

	fun dismissInstallPermissionDialog(
		clearPendingAction: Boolean = true,
		reopenOnReturnIfStillMissing: Boolean = false
	) {
		synchronized(installPermissionContinuationLock) {
			if (clearPendingAction) {
				pendingInstallPermissionAction = null
				reopenInstallPermissionDialogIfStillMissing = false
			} else {
				reopenInstallPermissionDialogIfStillMissing = reopenOnReturnIfStillMissing
			}
		}
		_showInstallPermissionDialog.value = false
	}

	fun resumePendingInstallAfterPermissionReturn(): Job = viewModelScope.launch(Dispatchers.IO) {
		val hasPending = synchronized(installPermissionContinuationLock) {
			pendingInstallPermissionAction != null || reopenInstallPermissionDialogIfStillMissing
		}
		if (!hasPending) return@launch
		if (canProceedWithInstallAsync()) {
			val action = synchronized(installPermissionContinuationLock) {
				val next = pendingInstallPermissionAction
				pendingInstallPermissionAction = null
				reopenInstallPermissionDialogIfStillMissing = false
				next
			}
			_showInstallPermissionDialog.value = false
			action?.invoke()
		} else {
			val shouldReopen = synchronized(installPermissionContinuationLock) {
				val reopen = reopenInstallPermissionDialogIfStillMissing
				reopenInstallPermissionDialogIfStillMissing = false
				if (!reopen) {
					pendingInstallPermissionAction = null
				}
				reopen
			}
			if (shouldReopen) {
				_showInstallPermissionDialog.value = true
			}
		}
	}

	fun setAppInForeground(inForeground: Boolean) {
		isAppInForeground = inForeground
		if (inForeground) {
			updatesNotification?.cancelCheckProgressNotification()
		} else {
			val currentState = state.value
			val checking = currentState is UpdatesUiState.Loading || currentState.isChecking()
			if (checking) {
				updatesNotification?.showCheckProgressNotification(
					checkedApps = currentState.checkedApps(),
					totalApps = currentState.totalApps(),
					activeSource = currentState.activeSourceName()
				)
			}
		}
	}

	private fun isUnmeteredWifiConnected(): Boolean {
		val ctx = appContext ?: return true
		return runCatching {
			val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
			val network = cm.activeNetwork ?: return false
			val caps = cm.getNetworkCapabilities(network) ?: return false
			caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
				caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
				caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
		}.getOrDefault(true)
	}

	private fun isDeviceCharging(): Boolean {
		val ctx = appContext ?: return true
		return runCatching {
			val intent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return true
			val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
			val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
			status == BatteryManager.BATTERY_STATUS_CHARGING ||
				status == BatteryManager.BATTERY_STATUS_FULL ||
				plugged != 0
		}.getOrDefault(true)
	}

	private fun shouldPromptForMobileData(): Boolean =
		prefs.downloadWifiOnly.get() && !(isUnmeteredWifiConnectedOverride?.invoke() ?: isUnmeteredWifiConnected())

	private fun shouldPromptForBattery(): Boolean =
		prefs.downloadChargingOnly.get() && !(isDeviceChargingOverride?.invoke() ?: isDeviceCharging())

	internal fun runWithDownloadGuards(isCachedReady: Boolean, onProceed: () -> Unit) {
		if (!isCachedReady && shouldPromptForMobileData()) {
			pendingMobileDataInstallAction = {
				checkBatteryGuardOrProceed(isCachedReady, onProceed)
			}
			_showMobileDataDialog.value = true
			return
		}
		checkBatteryGuardOrProceed(isCachedReady, onProceed)
	}

	internal fun checkBatteryGuardOrProceed(isCachedReady: Boolean, onProceed: () -> Unit) {
		if (!isCachedReady && shouldPromptForBattery()) {
			pendingBatteryInstallAction = onProceed
			_showBatteryPromptDialog.value = true
			return
		}
		onProceed()
	}

	fun confirmMobileDataDownload() {
		val action = pendingMobileDataInstallAction
		pendingMobileDataInstallAction = null
		_showMobileDataDialog.value = false
		action?.invoke()
	}

	fun dismissMobileDataDialog() {
		pendingMobileDataInstallAction = null
		_showMobileDataDialog.value = false
	}

	fun confirmBatteryDownload() {
		val action = pendingBatteryInstallAction
		pendingBatteryInstallAction = null
		_showBatteryPromptDialog.value = false
		action?.invoke()
	}

	fun dismissBatteryPromptDialog() {
		pendingBatteryInstallAction = null
		_showBatteryPromptDialog.value = false
	}

	fun confirmBatchSafetyProceed() {
		val action = pendingBatchSafetyAction
		pendingBatchSafetyAction = null
		_batchSafetyWarning.value = null
		action?.invoke()
	}

	fun dismissBatchSafetyDialog() {
		pendingBatchSafetyAction = null
		_batchSafetyWarning.value = null
	}

	private fun showPlayIntegrityGuardIfIdle(pending: PendingPlayIntegrityGuard): Boolean =
		synchronized(playIntegrityGuardLock) {
			if (pendingPlayIntegrityGuard != null) return false
			pendingPlayIntegrityGuard = pending
			_playIntegrityGuardPrompt.value = pending.prompt
			true
		}

	private fun consumePendingPlayIntegrityGuard(): PendingPlayIntegrityGuard? =
		synchronized(playIntegrityGuardLock) {
			val current = pendingPlayIntegrityGuard ?: return null
			pendingPlayIntegrityGuard = null
			_playIntegrityGuardPrompt.value = null
			current
		}

	fun confirmPlayIntegrityProceedAll() {
		val pending = consumePendingPlayIntegrityGuard() ?: return
		viewModelScope.launch(Dispatchers.IO) {
			pending.onProceedAll()
		}
	}

	fun confirmPlayIntegritySkipProtected() {
		val pending = consumePendingPlayIntegrityGuard() ?: return
		val action = pending.onSkipProtected ?: return
		viewModelScope.launch(Dispatchers.IO) {
			action()
		}
	}

	fun dismissPlayIntegrityGuard() {
		consumePendingPlayIntegrityGuard()
	}

	internal suspend fun evaluatePlayIntegrityGuard(candidates: List<AppUpdate>): PlayIntegrityGuardPrompt? =
		withContext(Dispatchers.IO) {
			val ctx = appContext ?: return@withContext null
			if (candidates.isEmpty()) return@withContext null
			val installedCandidates = candidates.filter { it.oldVersionCode >= 0L }
			if (installedCandidates.isEmpty()) return@withContext null

			val pairipApps = installedCandidates.filter { candidate ->
				com.apkup.util.PlayIntegrityProtectionDetector.isInstalledAppPairipProtected(ctx, candidate.packageName)
			}
			val pairipPkgs = pairipApps.map { it.packageName }.toSet()

			val shizukuEnabled = prefs.useShizukuInstaller.get()
			val rootEnabled = prefs.useRootInstaller.get()
			val silentInstallerOffline = (shizukuEnabled || rootEnabled) && !installer.isSilentInstallerReadyAsync()
			val offlineInstallerType = when {
				!silentInstallerOffline -> OfflineSilentInstallerType.NONE
				shizukuEnabled && rootEnabled -> OfflineSilentInstallerType.BOTH
				shizukuEnabled -> OfflineSilentInstallerType.SHIZUKU
				rootEnabled -> OfflineSilentInstallerType.ROOT
				else -> OfflineSilentInstallerType.NONE
			}
			val offlineSilentPlayApps = if (silentInstallerOffline) {
				installedCandidates.filter { candidate ->
					candidate.packageName !in pairipPkgs &&
						com.apkup.util.PlayIntegrityProtectionDetector.isPlayStoreOriginApp(ctx, prefs, candidate.packageName)
				}
			} else {
				emptyList()
			}

			if (pairipApps.isEmpty() && offlineSilentPlayApps.isEmpty()) return@withContext null
			PlayIntegrityGuardPrompt(
				pairipApps = pairipApps,
				shizukuOfflinePlayApps = offlineSilentPlayApps,
				totalCandidates = candidates.size,
				offlineInstallerType = if (offlineSilentPlayApps.isEmpty()) {
					OfflineSilentInstallerType.NONE
				} else {
					offlineInstallerType
				}
			)
		}

	fun retryFailedBatchUpdates() {
		val currentUpdates = state.value.updates()
		val retryableEntries = failedUpdatesFlow.value.values.filter { it.retryableInBatch }
		if (retryableEntries.isEmpty()) return

		val installCandidates = mutableListOf<AppUpdate>()
		val saveOnlyCandidates = mutableListOf<AppUpdate>()

		for (entry in retryableEntries) {
			val targetUpdate = entry.update ?: findMatchingUpdate(entry.failure, currentUpdates) ?: continue
			if (entry.failure.isSaveOnly) {
				saveOnlyCandidates += targetUpdate
			} else {
				installCandidates += targetUpdate
			}
		}

		if (installCandidates.isNotEmpty()) {
			installBatchAsync(installCandidates)
		}
		if (saveOnlyCandidates.isNotEmpty()) {
			downloadCoordinator?.enqueueBatch(saveOnlyCandidates, saveOnly = true)
		}
	}

	fun retryPackagesByName(packageNames: List<String>) {
		retryPackagesByNameAsync(packageNames)
	}

	internal fun retryPackagesByNameAsync(packageNames: List<String>): Job {
		val targetPackages = packageNames.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
		return viewModelScope.launch(Dispatchers.IO) {
			val failedEntries = failedUpdatesFlow.value.values
			val hasRetryableFailures = failedEntries.any { it.retryableInBatch && !it.failure.isSaveOnly }
			if (!hasRetryableFailures) return@launch

			val installedSnapshot = updatesRepository.getInstalledApps()
			if (state.value.updates().isEmpty()) {
				restoreCacheImmediately(installedSnapshot)
			}
			var currentUpdates = state.value.updates()
			if (currentUpdates.isEmpty()) {
				refresh(load = true, installedAppsSnapshot = installedSnapshot).join()
				currentUpdates = state.value.updates()
			}
			val matching = selectRetryableFailedUpdates(
				failedEntries = failedUpdatesFlow.value.values,
				currentUpdates = currentUpdates,
				requestedPackages = targetPackages
			)
			if (matching.isNotEmpty()) {
				installBatch(matching)
			}
		}
	}

	fun dismissFailure(stableKey: String) {
		downloadCoordinator?.dismissFailure(stableKey)
	}

	fun dismissAllFailures() {
		downloadCoordinator?.clearFailedUpdates()
	}

	fun dismissFailedBatchUpdates() {
		dismissAllFailures()
	}

	private fun installBatchAsync(candidates: List<AppUpdate>) {
		viewModelScope.launch(Dispatchers.IO) {
			installBatch(candidates)
		}
	}

	fun snoozeUpdate(update: AppUpdate, durationMillis: Long) = viewModelScope.launchWithMutex(uiStateMutex, Dispatchers.IO) {
		prefs.snoozeUpdate(
			packageName = update.packageName,
			appName = update.name,
			version = update.version,
			versionCode = update.versionCode,
			durationMillis = durationMillis
		)
		val current = state.value.updates().filterNot { it.id == update.id || it.packageName.equals(update.packageName, ignoreCase = true) }
		if (state.value is UpdatesUiState.Success) {
			state.value = successState(current)
			badger.changeUpdatesBadge(if (current.isEmpty()) "" else current.size.toString())
			appContext?.let { com.apkup.widget.UpdatesWidgetProvider.notifyWidgetDataChanged(it, isChecking = false) }
		}
		snackBar.snackBar(
			viewModelScope,
			TextSnack(stringer.get(R.string.update_snoozed_snack, update.name))
		)
	}

	fun state(): StateFlow<UpdatesUiState> = state

	fun beginRefresh() {
		synchronized(refreshJobLock) {
			updateCheckJob?.cancel()
			updateCheckJob = null
		}
		resetCheckEmissionTracking()
		retainedUpdatesDuringCheck = rawLatestUpdates.ifEmpty { state.value.updates() }
		state.value = updateCheckLoadingState(state.value)
		appContext?.let { com.apkup.widget.UpdatesWidgetProvider.notifyWidgetDataChanged(it, isChecking = true) }
	}

	fun restoreCacheImmediately(
		installedAppsSnapshot: Result<List<AppInstalled>>? = null
	): Boolean {
		val cached = updatesRepository.restoreCachedResult(installedAppsSnapshot?.getOrNull()) ?: return false
		val (timestampMillis, cachedResult) = cached
		rawLatestUpdates = cachedResult.updates
		retainedUpdatesDuringCheck = cachedResult.updates
		setSuccess(
			updates = cachedResult.updates,
			hasSourceErrors = cachedResult.hasFailures,
			isChecking = state.value.isChecking(),
			checkedApps = cachedResult.checkedApps,
			totalApps = cachedResult.totalApps,
			sourceErrors = cachedResult.sourceErrors,
			lastCheckedAtMillis = timestampMillis
		)
		return true
	}

	fun loadCachedOrRefresh(
		installedAppsSnapshot: Result<List<AppInstalled>>? = null
	): Job {
		val cached = updatesRepository.restoreCachedResult(installedAppsSnapshot?.getOrNull())
		if (cached != null) {
			val (timestampMillis, cachedResult) = cached
			return viewModelScope.launch(Dispatchers.IO) {
				uiStateMutex.withLock {
					rawLatestUpdates = cachedResult.updates
					retainedUpdatesDuringCheck = cachedResult.updates
					setSuccess(
						updates = cachedResult.updates,
						hasSourceErrors = cachedResult.hasFailures,
						isChecking = false,
						checkedApps = cachedResult.checkedApps,
						totalApps = cachedResult.totalApps,
						sourceErrors = cachedResult.sourceErrors,
						lastCheckedAtMillis = timestampMillis
					)
				}
				if (installedAppsSnapshot == null && cachedResult.updates.isNotEmpty()) {
					val enrichedUpdates = updatesRepository.enrichUpdatesWithCapabilities(cachedResult.updates)
					if (enrichedUpdates != cachedResult.updates) {
						uiStateMutex.withLock {
							if (rawLatestUpdates === cachedResult.updates) {
								rawLatestUpdates = enrichedUpdates
								retainedUpdatesDuringCheck = enrichedUpdates
								setSuccess(
									updates = enrichedUpdates,
									hasSourceErrors = cachedResult.hasFailures,
									isChecking = state.value.isChecking(),
									checkedApps = cachedResult.checkedApps,
									totalApps = cachedResult.totalApps,
									sourceErrors = cachedResult.sourceErrors,
									lastCheckedAtMillis = timestampMillis
								)
							}
						}
					}
				}
			}
		}
		return refresh(load = true, installedAppsSnapshot = installedAppsSnapshot)
	}

	fun refresh(
		load: Boolean = true,
		installedAppsSnapshot: Result<List<AppInstalled>>? = null,
		filterRetainedBySnapshot: Boolean = false
	): Job {
		if (filterRetainedBySnapshot) {
			val allowedPackages = installedAppsSnapshot?.getOrNull()
				?.asSequence()
				?.filterNot { it.ignored }
				?.map { it.packageName }
				?.toSet()
			if (allowedPackages != null) {
				rawLatestUpdates = rawLatestUpdates.filter { it.packageName in allowedPackages }
				val filteredCurrent = state.value.updates().filter { it.packageName in allowedPackages }
				if (state.value is UpdatesUiState.Success) {
					setSuccess(
						updates = filteredCurrent,
						hasSourceErrors = state.value.hasSourceErrors(),
						isChecking = true,
						checkedApps = 0,
						totalApps = allowedPackages.size,
						sourceErrors = state.value.sourceErrors(),
						lastCheckedAtMillis = state.value.lastCheckedAtMillis()
					)
				}
			}
		}
		if (load) beginRefresh() else {
			synchronized(refreshJobLock) {
				updateCheckJob?.cancel()
				updateCheckJob = null
			}
			resetCheckEmissionTracking()
			retainedUpdatesDuringCheck = rawLatestUpdates.ifEmpty { state.value.updates() }
		}
		return viewModelScope.launch(Dispatchers.IO) {
			scanMutex.withLock {
				uiStateMutex.withLock {
					resetCheckEmissionTracking()
				}
				if (retainedUpdatesDuringCheck.isEmpty()) {
					badger.changeUpdatesBadge("")
				}
				updatesRepository.updates(installedAppsSnapshot).collect { checkResult ->
					uiStateMutex.withLock {
						setSuccess(checkResult)
					}
				}
			}
		}.also { job ->
			synchronized(refreshJobLock) {
				updateCheckJob = job
			}
		}
	}

	fun refreshReadyUpdateIds() {
		val currentUpdates = state.value.updates()
		if (currentUpdates.isEmpty()) {
			lastEvaluatedReadyCandidateKeys = emptySet()
			_readyUpdateIds.value = emptySet()
			return
		}
		val cache = getCacheDir()
		val uniqueCandidates = LinkedHashMap<Pair<Int, Long>, AppUpdate>()
		for (update in currentUpdates) {
			uniqueCandidates.putIfAbsent(update.id to update.versionCode, update)
			for (alt in update.alternativeUpdates) {
				uniqueCandidates.putIfAbsent(alt.id to alt.versionCode, alt)
			}
		}
		lastEvaluatedReadyCandidateKeys = uniqueCandidates.keys.toSet()
		val ready = uniqueCandidates.values.asSequence()
			.filter { update -> downloader.hasReadyCachedApkMetadata(cache, update.id, update.versionCode) }
			.map { it.id }
			.toSet()
		_readyUpdateIds.value = ready
	}

	private fun launchRefreshReadyUpdateIds() {
		viewModelScope.launch(Dispatchers.IO) {
			refreshReadyUpdateIds()
		}
	}

	override fun isApkMirrorBlocked(): Boolean =
		apkMirrorResolver?.isCloudflareBlocked() ?: false

	override fun isApkMirrorBlocked(update: AppUpdate): Boolean =
		apkMirrorResolver?.isAppInCooldown(
			variantUrl = (update.link as? Link.Url)?.link,
			packageName = update.packageName
		) ?: false

	private fun localizedSourceLabel(source: Source): String = when (source) {
		PlaySource -> runCatching { stringer.get(R.string.source_play) }.getOrNull()
		GitHubSource -> runCatching { stringer.get(R.string.source_github) }.getOrNull()
		GitLabSource -> runCatching { stringer.get(R.string.source_gitlab) }.getOrNull()
		CodebergSource -> runCatching { stringer.get(R.string.source_codeberg) }.getOrNull()
		FDroidSource -> runCatching { stringer.get(R.string.source_fdroid) }.getOrNull()
		IzzyOnDroidSource -> runCatching { stringer.get(R.string.source_izzyondroid) }.getOrNull()
		CustomFDroidSource -> runCatching { stringer.get(R.string.source_custom_fdroid) }.getOrNull()
		ApkMirrorSource -> runCatching { stringer.get(R.string.source_apkmirror) }.getOrNull()
		else -> null
	}?.takeIf { it.isNotBlank() } ?: source.name

	fun markExternalBrowserFallbackOpened(update: AppUpdate) {
		com.apkup.util.ExternalUpdateTracker.markOpened(update, prefs = prefs)
	}

	private fun runWithUpdateSafetyGuard(
		updates: List<AppUpdate>,
		checkBattery: Boolean,
		saveOnly: Boolean,
		proceedAction: () -> Unit
	) {
		val ctx = appContext
		if (ctx == null || updates.isEmpty()) {
			proceedAction()
			return
		}
		val cacheDir = getCacheDir()
		val safetyStatus = batchSafetyCheckerOverride?.invoke(ctx, cacheDir)
			?: com.apkup.util.checkUpdateSafetyStatus(
				context = ctx,
				storageDir = cacheDir,
				updates = updates,
				isCachedReady = { candidate ->
					downloader.hasReadyCachedApkMetadata(cacheDir, candidate.id, candidate.versionCode)
				},
				checkBattery = checkBattery,
				saveOnly = saveOnly
			)
		val effectiveStatus = if (!checkBattery && safetyStatus.isLowBattery) {
			safetyStatus.copy(isLowBattery = false)
		} else {
			safetyStatus
		}
		if (effectiveStatus.hasAnyWarning) {
			pendingBatchSafetyAction = proceedAction
			_batchSafetyWarning.value = effectiveStatus
		} else {
			proceedAction()
		}
	}

	override fun install(update: AppUpdate, uriHandler: UriHandler) {
		val inCooldown = isApkMirrorBlocked(update)
		val directMirror = prefs.directApkMirrorDownloads.get()
		var effectiveUpdate = update
		if (update.source == ApkMirrorSource && directMirror && inCooldown) {
			val fallbackAlt = update.selectNonApkMirrorDirectAlternative { pkg, vc ->
				prefs.isVersionMarkedIncompatible(pkg, vc)
			}
			if (fallbackAlt != null) {
				AppJournal.record(
					"ApkMirror",
					"Cooldown active on tap for ${update.packageName}; switching automatically to ${fallbackAlt.source.name} v${fallbackAlt.version}"
				)
				val msg = runCatching {
					stringer.get(
						R.string.apkmirror_fallback_alternative_source,
						update.name.ifBlank { update.packageName },
						localizedSourceLabel(fallbackAlt.source)
					)
				}.getOrNull()?.takeIf { it.isNotBlank() }
					?: "APKMirror protected by Cloudflare for ${update.name.ifBlank { update.packageName }} — switching to ${fallbackAlt.source.name}."
				snackBar.snackBar(
					viewModelScope,
					TextSnack(msg, visualType = com.apkup.data.snack.SnackVisualType.INFO)
				)
				effectiveUpdate = fallbackAlt
			} else {
				AppJournal.record("ApkMirror", "Cooldown active on tap for ${update.packageName}; opening browser fallback")
			}
		}
		val isDirectApkMirror = effectiveUpdate.source == ApkMirrorSource && directMirror && !inCooldown
		val isDirectDownload = effectiveUpdate.source != ApkMirrorSource || isDirectApkMirror
		if (!isDirectDownload) {
			super.install(effectiveUpdate, uriHandler)
			return
		}
		viewModelScope.launch(Dispatchers.IO) {
			val isCachedReady = downloader.hasReadyCachedApkMetadata(getCacheDir(), effectiveUpdate.id, effectiveUpdate.versionCode)
			if (!canProceedWithInstallAsync()) {
				triggerInstallPermissionPrompt {
					install(effectiveUpdate, uriHandler)
				}
				return@launch
			}
			val proceedSingle: (Boolean) -> Unit = { bypassPairipGuard ->
				val startSingle = {
					runWithDownloadGuards(isCachedReady = isCachedReady) {
						if (bypassPairipGuard) {
							downloadAndInstall(effectiveUpdate, bypassPairipGuard = true)
						} else {
							super.install(effectiveUpdate, uriHandler)
						}
					}
				}
				runWithUpdateSafetyGuard(
					updates = listOf(effectiveUpdate),
					checkBattery = true,
					saveOnly = false,
					proceedAction = startSingle
				)
			}
			val integrityPrompt = evaluatePlayIntegrityGuard(listOf(effectiveUpdate))
			if (integrityPrompt != null) {
				showPlayIntegrityGuardIfIdle(
					PendingPlayIntegrityGuard(
						prompt = integrityPrompt,
						onProceedAll = { proceedSingle(true) },
						onSkipProtected = null
					)
				)
				return@launch
			}
			proceedSingle(false)
		}
	}

	fun saveApk(update: AppUpdate, uriHandler: UriHandler) {
		val inCooldown = isApkMirrorBlocked(update)
		val directMirror = prefs.directApkMirrorDownloads.get()
		var effectiveUpdate = update
		if (update.source == ApkMirrorSource && directMirror && inCooldown) {
			val fallbackAlt = update.selectNonApkMirrorDirectAlternative { pkg, vc ->
				prefs.isVersionMarkedIncompatible(pkg, vc)
			}
			if (fallbackAlt != null) {
				AppJournal.record(
					"ApkMirror",
					"Cooldown active on Save APK for ${update.packageName}; switching automatically to ${fallbackAlt.source.name} v${fallbackAlt.version}"
				)
				val msg = runCatching {
					stringer.get(
						R.string.apkmirror_fallback_alternative_source,
						update.name.ifBlank { update.packageName },
						localizedSourceLabel(fallbackAlt.source)
					)
				}.getOrNull()?.takeIf { it.isNotBlank() }
					?: "APKMirror protected by Cloudflare for ${update.name.ifBlank { update.packageName }} — switching to ${fallbackAlt.source.name}."
				snackBar.snackBar(
					viewModelScope,
					TextSnack(msg, visualType = com.apkup.data.snack.SnackVisualType.INFO)
				)
				effectiveUpdate = fallbackAlt
			}
		}
		val isDirectApkMirror = effectiveUpdate.source == ApkMirrorSource && directMirror && !inCooldown
		if (effectiveUpdate.source == ApkMirrorSource && (!directMirror || inCooldown)) {
			val url = (effectiveUpdate.link as? Link.Url)?.link.orEmpty()
			if (url.isNotBlank()) {
				if (directMirror && inCooldown) {
					snackBar.snackBar(
						viewModelScope,
						TextSnack(stringer.get(R.string.apkmirror_cooldown_browser_fallback, effectiveUpdate.name), visualType = com.apkup.data.snack.SnackVisualType.WARNING)
					)
				}
				com.apkup.util.ExternalUpdateTracker.markOpened(effectiveUpdate, prefs = prefs)
				uriHandler.openSafeHttpsUri(url)
			}
			return
		}
		if (effectiveUpdate.link is Link.Empty) return
		val isDirectDownload = effectiveUpdate.source != ApkMirrorSource || isDirectApkMirror
		if (!isDirectDownload) {
			saveApkDirect(effectiveUpdate)
			return
		}
		viewModelScope.launch(Dispatchers.IO) {
			val isCachedReady = downloader.hasReadyCachedApkMetadata(getCacheDir(), effectiveUpdate.id, effectiveUpdate.versionCode)
			runWithUpdateSafetyGuard(
				updates = listOf(effectiveUpdate),
				checkBattery = false,
				saveOnly = true
			) {
				runWithDownloadGuards(isCachedReady = isCachedReady) {
					saveApkDirect(effectiveUpdate)
				}
			}
		}
	}

	private fun saveApkDirect(update: AppUpdate) {
		downloadCoordinator?.enqueue(update, saveOnly = true)
	}

	/**
	 * Enqueues direct-installable updates (`F-19`: when [targetUpdates] is supplied by a filtered view,
	 * only those filtered updates are queued instead of all unfiltered updates).
	 */
	fun installAll(targetUpdates: List<AppUpdate>? = null) = viewModelScope.launch(Dispatchers.IO) {
		installBatch(targetUpdates ?: state.value.updates())
	}

	fun installSelected(selectedUpdates: List<AppUpdate>) = viewModelScope.launch(Dispatchers.IO) {
		if (selectedUpdates.isEmpty()) return@launch
		installBatch(selectedUpdates)
	}

	private suspend fun installBatch(candidates: List<AppUpdate>) {
		val directMirror = prefs.directApkMirrorDownloads.get()
		val (directInstallable, browserOnly) = partitionInstallQueueCandidates(
			updates = candidates,
			directApkMirrorEnabled = directMirror,
			isApkMirrorBlocked = ::isApkMirrorBlocked,
			isVersionIncompatible = { pkg, vc -> prefs.isVersionMarkedIncompatible(pkg, vc) }
		)
		val switchedCount = directInstallable.count { resolved ->
			val original = candidates.firstOrNull { it.packageName == resolved.packageName }
			original != null && original.source == ApkMirrorSource && resolved.source != ApkMirrorSource && isApkMirrorBlocked(original)
		}
		if (switchedCount > 0) {
			AppJournal.record("ApkMirror", "Batch install automatically switched $switchedCount cooldown-blocked app(s) to alternative sources")
		}
		if (directInstallable.isEmpty()) {
			if (browserOnly.isNotEmpty()) {
				snackBar.snackBar(
					viewModelScope,
					TextSnack(stringer.get(R.string.install_all_browser_only_hint))
				)
			}
			return
		}
		if (!canProceedWithInstallAsync()) {
			triggerInstallPermissionPrompt {
				installBatchAsync(candidates)
			}
			return
		}

		val launchBatchWithSafety: (List<AppUpdate>, Boolean) -> Unit = { selectedDirect, bypassPairipGuard ->
			if (selectedDirect.isNotEmpty()) {
				val batchCachedReady = selectedDirect.all { candidate ->
					downloader.hasReadyCachedApkMetadata(getCacheDir(), candidate.id, candidate.versionCode)
				}
				val proceedInstall = {
					runWithDownloadGuards(isCachedReady = batchCachedReady) {
						viewModelScope.launch(Dispatchers.IO) {
							if (browserOnly.isNotEmpty()) {
								snackBar.snackBar(
									viewModelScope,
									TextSnack(stringer.get(R.string.install_all_skipped_browser_hint, browserOnly.size))
								)
							}
							enqueueInstallations(selectedDirect, bypassPairipGuard = bypassPairipGuard)
						}
					}
				}
				runWithUpdateSafetyGuard(
					updates = selectedDirect,
					checkBattery = true,
					saveOnly = false,
					proceedAction = proceedInstall
				)
			}
		}

		val integrityPrompt = evaluatePlayIntegrityGuard(directInstallable)
		if (integrityPrompt != null) {
			val protectedPkgs = integrityPrompt.protectedPackages
			val safeRemaining = directInstallable.filterNot { it.packageName in protectedPkgs }
			showPlayIntegrityGuardIfIdle(
				PendingPlayIntegrityGuard(
					prompt = integrityPrompt,
					onProceedAll = { launchBatchWithSafety(directInstallable, true) },
					onSkipProtected = if (safeRemaining.isNotEmpty()) {
						{ launchBatchWithSafety(safeRemaining, false) }
					} else {
						null
					}
				)
			)
			return
		}
		launchBatchWithSafety(directInstallable, false)
	}

	private suspend fun enqueueInstallations(
		candidates: List<AppUpdate>,
		bypassPairipGuard: Boolean = false
	) {
		val newlyQueued = uiStateMutex.withLock {
			val queued = mutableListOf<AppUpdate>()
			val current = state.value.mutableUpdates()
			val serviceActiveMap = activeTasksFlow.value
			candidates.forEach { candidate ->
				val idx = current.indexOfFirst { it.id == candidate.id || it.packageName == candidate.packageName }
				if (idx != -1) {
					val inState = current[idx]
					val isSameId = inState.id == candidate.id
					val isCachedReady = candidate.id in readyUpdateIds.value || inState.id in readyUpdateIds.value
					val isCurrentlyActive = if (downloadCoordinator != null) {
						if (isCachedReady && candidates.size == 1) {
							false
						} else {
							serviceActiveMap.containsKey(candidate.id) ||
								(isSameId && serviceActiveMap.containsKey(inState.id))
						}
					} else {
						if (isCachedReady && candidates.size == 1) {
							false
						} else {
							inState.isInstalling || (inState.isQueued && isSameId)
						}
					}
					if (!isCurrentlyActive) {
						val queuedCandidate = if (!isSameId) {
							candidate.copy(
								isQueued = true,
								isInstalling = false,
								progress = 0L,
								alternativeUpdates = inState.alternativeUpdates.ifEmpty { candidate.alternativeUpdates }
							)
						} else {
							candidate.copy(
								isQueued = true,
								isInstalling = false,
								progress = 0L
							)
						}
						current[idx] = queuedCandidate
						queued.add(queuedCandidate)
					}
				}
			}
			if (queued.isNotEmpty()) {
				state.value = successState(current)
			}
			queued
		}
		if (newlyQueued.isNotEmpty()) {
			newlyQueued.forEach { candidate ->
				prefs.recordOriginalInstallOriginIfAbsent(candidate.packageName, candidate.installOrigin)
			}
			downloadCoordinator?.enqueueBatch(newlyQueued, bypassPairipGuard = bypassPairipGuard)
		}
	}

	fun ignoreVersion(id: Int) = viewModelScope.launchWithMutex(uiStateMutex, Dispatchers.IO) {
		val targetUpdate = state.value.updates().find { it.id == id }
			?: rawLatestUpdates.find { it.id == id }
		val ignored = prefs.ignoredVersions.get().toMutableList()
		val entries = prefs.readIgnoredVersionEntriesSafe().toMutableList()
		if (ignored.contains(id) || (targetUpdate != null && entries.any { it.matchesUpdate(targetUpdate.packageName, targetUpdate.versionCode, targetUpdate.version, id) })) {
			ignored.remove(id)
			entries.removeAll { entry ->
				entry.id == id || (targetUpdate != null && entry.matchesUpdate(targetUpdate.packageName, targetUpdate.versionCode, targetUpdate.version, id))
			}
		} else {
			ignored.add(id)
			if (targetUpdate != null && entries.none { it.id == id }) {
				entries.add(
					IgnoredVersionEntry(
						id = id,
						packageName = targetUpdate.packageName,
						appName = targetUpdate.name.ifBlank { targetUpdate.packageName },
						version = targetUpdate.version,
						versionCode = targetUpdate.versionCode,
						sourceName = targetUpdate.source.name,
						ignoredAtMillis = System.currentTimeMillis()
					)
				)
			}
		}
		prefs.ignoredVersions.put(ignored)
		prefs.ignoredVersionEntries.put(entries)
		setSuccess(
			updates = rawLatestUpdates.ifEmpty { state.value.mutableUpdates() },
			hasSourceErrors = state.value.hasSourceErrors(),
			sourceErrors = state.value.sourceErrors(),
			lastCheckedAtMillis = state.value.lastCheckedAtMillis()
		)
	}

	fun ignoreAppPermanently(packageName: String) = viewModelScope.launchWithMutex(uiStateMutex, Dispatchers.IO) {
		prefs.addIgnoredApp(packageName)
		removeUninstalledOrIgnoredPackage(packageName)
	}

	/**
	 * Removes [packageName] from the active updates list, snapshot cache, badge, and widget
	 * immediately after the package is uninstalled from the device.
	 */
	fun onPackageUninstalled(packageName: String) = viewModelScope.launchWithMutex(uiStateMutex, Dispatchers.IO) {
		removeUninstalledOrIgnoredPackage(packageName)
	}

	/**
	 * Immediately clears stale update entries for [packageName] when an external installer
	 * (e.g. Play Store, browser download, or sideload) updates the app while ApkUp is running.
	 */
	fun onPackageExternallyUpdated(packageName: String) = viewModelScope.launchWithMutex(uiStateMutex, Dispatchers.IO) {
		removeUninstalledOrIgnoredPackage(packageName)
	}

	private suspend fun removeUninstalledOrIgnoredPackage(packageName: String) {
		downloadCoordinator?.dismissFailure(packageName)
		rawLatestUpdates = rawLatestUpdates.filterNot { it.packageName == packageName }
		retainedUpdatesDuringCheck = retainedUpdatesDuringCheck.filterNot { it.packageName == packageName }
		val updatedList = state.value.mutableUpdates().removePackageName(packageName)
		setSuccess(
			updates = updatedList,
			hasSourceErrors = state.value.hasSourceErrors(),
			sourceErrors = state.value.sourceErrors(),
			lastCheckedAtMillis = state.value.lastCheckedAtMillis(),
			refreshWidget = false
		)
		updatesRepository.saveSnapshotToCache(
			result = UpdateCheckResult(
				updates = updatedList,
				successfulRequests = 1,
				failedRequests = if (state.value.hasSourceErrors()) 1 else 0,
				totalApps = state.value.totalApps(),
				sourceErrors = state.value.sourceErrors()
			),
			timestampMillis = state.value.lastCheckedAtMillis() ?: System.currentTimeMillis()
		)
		appContext?.let { com.apkup.widget.UpdatesWidgetProvider.notifyWidgetDataChanged(it, isChecking = false) }
	}

	fun syncIgnoredFromPrefs() = viewModelScope.launchWithMutex(uiStateMutex, Dispatchers.IO) {
		val ignoredPackages = prefs.ignoredApps.get().toSet()
		val baseUpdates = if (rawLatestUpdates.isNotEmpty()) {
			rawLatestUpdates
		} else {
			updatesRepository.restoreCachedResult()?.second?.updates ?: state.value.updates()
		}
		val afterPackageFilter = baseUpdates.filterNot { it.packageName in ignoredPackages }
		setSuccess(
			updates = afterPackageFilter,
			hasSourceErrors = state.value.hasSourceErrors(),
			sourceErrors = state.value.sourceErrors(),
			lastCheckedAtMillis = state.value.lastCheckedAtMillis()
		)
	}

	override fun onInstallFailed(status: AppInstallStatus): Job {
		if (status.failureReason == InstallFailureReason.INSTALL_PERMISSION_REQUIRED && isAppInForeground) {
			val findCandidate: (List<AppUpdate>) -> AppUpdate? = { list ->
				list.firstNotNullOfOrNull { candidate ->
					when {
						candidate.id == status.id -> candidate
						status.packageName.isNotBlank() && candidate.packageName.equals(status.packageName, ignoreCase = true) -> candidate
						else -> candidate.alternativeUpdates.firstOrNull { alt -> alt.id == status.id }
					}
				}
			}
			val retryCandidate = findCandidate(state.value.updates()) ?: findCandidate(rawLatestUpdates)
			if (retryCandidate != null) {
				triggerInstallPermissionPrompt {
					installBatchAsync(listOf(retryCandidate))
				}
			} else {
				triggerInstallPermissionPrompt()
			}
		}
		if (status.failureReason == InstallFailureReason.SIGNATURE_MISMATCH &&
			!status.isSaveOnly &&
			!status.isInternalVerifierError
		) {
			AppJournal.record("Install", "Signature mismatch pruned candidate (updateId=${status.id})")
			return viewModelScope.launchWithMutex(uiStateMutex, Dispatchers.IO) {
				val id = status.id
				downloadCoordinator?.cancelTask(id)
				runCatching {
					File(getCacheDir(), "download_staging_$id").deleteRecursively()
				}
				rawLatestUpdates = pruneSignatureMismatchedCandidate(rawLatestUpdates, id)
				val updatedList = pruneSignatureMismatchedCandidate(state.value.mutableUpdates(), id)
				setSuccess(
					updates = updatedList,
					hasSourceErrors = state.value.hasSourceErrors(),
					sourceErrors = state.value.sourceErrors(),
					lastCheckedAtMillis = state.value.lastCheckedAtMillis(),
					refreshWidget = false
				)
				updatesRepository.saveSnapshotToCache(
					result = UpdateCheckResult(
						updates = updatedList,
						successfulRequests = 1,
						failedRequests = if (state.value.hasSourceErrors()) 1 else 0,
						totalApps = state.value.totalApps(),
						sourceErrors = state.value.sourceErrors()
					),
					timestampMillis = state.value.lastCheckedAtMillis() ?: System.currentTimeMillis()
				)
				appContext?.let { com.apkup.widget.UpdatesWidgetProvider.notifyWidgetDataChanged(it, isChecking = false) }
				installer.finish(id)
				refreshReadyUpdateIds()
			}
		}
		return onInstallFailed(status.id)
	}

	private fun hasVerifiedCachedApk(stagingDir: File): Boolean =
		File(stagingDir, Downloader.READY_MARKER_FILE).exists() &&
			stagingDir.listFiles()?.any { it.isFile && it.length() > 0L && it.name.endsWith(".apk", ignoreCase = true) } == true

	/**
	 * Notifies the user when saving to a custom SAF folder failed and ApkUp fell back to `Download/ApkUp/`.
	 * Collected from `downloadCoordinator.safFallbackEvents` (which emits the app label) or called directly with a location.
	 */
	fun notifySafFallbackUsed(displayLocation: String = "") {
		val clean = displayLocation.trim()
		val msg = when {
			clean.isEmpty() -> stringer.get(R.string.download_saf_fallback_snack)
			'/' in clean || '\\' in clean -> stringer.get(R.string.download_saf_fallback_snack_named, clean)
			else -> "$clean: ${stringer.get(R.string.download_saf_fallback_snack)}"
		}
		snackBar.snackBar(viewModelScope, TextSnack(msg, visualType = com.apkup.data.snack.SnackVisualType.WARNING))
	}

	override fun onInstallFailed(id: Int): Job = viewModelScope.launchWithMutex(uiStateMutex, Dispatchers.IO) {
		val stagingDir = File(getCacheDir(), "download_staging_$id")
		if (!hasVerifiedCachedApk(stagingDir)) {
			runCatching { stagingDir.deleteRecursively() }
		}
		state.value = successState(
			state.value.mutableUpdates().map { update ->
				if (update.id == id || update.alternativeUpdates.any { alt -> alt.id == id }) {
					update.copy(isQueued = false, isInstalling = false, progress = 0L)
				} else {
					update
				}
			}
		)
		refreshReadyUpdateIds()
	}

	public override fun cancelInstall(id: Int) = viewModelScope.launchWithMutex(uiStateMutex, Dispatchers.IO) {
		downloadCoordinator?.cancelTask(id)
		apkMirrorResolver?.cancelResolution("update_$id")
		downloader.cancel("update_$id")
		val stagingDir = File(getCacheDir(), "download_staging_$id")
		if (!hasVerifiedCachedApk(stagingDir)) {
			runCatching { stagingDir.deleteRecursively() }
		}
		state.value = successState(
			state.value.mutableUpdates().map { update ->
				if (update.id == id || update.alternativeUpdates.any { alt -> alt.id == id }) {
					update.copy(isQueued = false, isInstalling = false, progress = 0L)
				} else {
					update
				}
			}
		)
		installer.finish(id)
		refreshReadyUpdateIds()
	}

	fun cancelAllInstalls() = viewModelScope.launchWithMutex(uiStateMutex, Dispatchers.IO) {
		downloadCoordinator?.cancelAll()
		val current = state.value.mutableUpdates()
		val resetList = current.map { update ->
			if (update.isInstalling || update.isQueued || update.progress > 0L) {
				apkMirrorResolver?.cancelResolution("update_${update.id}")
				downloader.cancel("update_${update.id}")
				val stagingDir = File(getCacheDir(), "download_staging_${update.id}")
				if (!hasVerifiedCachedApk(stagingDir)) {
					runCatching { stagingDir.deleteRecursively() }
				}
				installer.finish(update.id)
				update.copy(isQueued = false, isInstalling = false, progress = 0L)
			} else {
				update
			}
		}
		state.value = successState(resetList)
		refreshReadyUpdateIds()
	}

	override fun finishInstall(id: Int) = viewModelScope.launchWithMutex(uiStateMutex, Dispatchers.IO) {
		runCatching {
			File(getCacheDir(), "download_staging_$id").deleteRecursively()
		}
		rawLatestUpdates = rawLatestUpdates.filterNot {
			it.id == id || it.alternativeUpdates.any { alt -> alt.id == id }
		}
		val remaining = state.value.mutableUpdates().removeId(id)
		setSuccess(
			updates = remaining,
			hasSourceErrors = state.value.hasSourceErrors(),
			sourceErrors = state.value.sourceErrors(),
			lastCheckedAtMillis = state.value.lastCheckedAtMillis(),
			refreshWidget = false
		)
		updatesRepository.saveSnapshotToCache(
			result = UpdateCheckResult(
				updates = remaining,
				successfulRequests = 1,
				failedRequests = if (state.value.hasSourceErrors()) 1 else 0,
				totalApps = state.value.totalApps(),
				sourceErrors = state.value.sourceErrors()
			),
			timestampMillis = state.value.lastCheckedAtMillis() ?: System.currentTimeMillis()
		)
		appContext?.let { com.apkup.widget.UpdatesWidgetProvider.notifyWidgetDataChanged(it, isChecking = false) }
		installer.finish(id)
		refreshReadyUpdateIds()
	}

	override fun downloadAndInstall(update: AppUpdate) = downloadAndInstall(update, bypassPairipGuard = false)

	private fun downloadAndInstall(update: AppUpdate, bypassPairipGuard: Boolean) = viewModelScope.launch(Dispatchers.IO) {
		if (installer.checkPermission()) {
			enqueueInstallations(listOf(update), bypassPairipGuard = bypassPairipGuard)
		}
	}

	override fun sendInstallSnack(log: AppInstallStatus) {
		if (log.isSelfUpdate) return
		if (log.snack) {
			val matchedUpdate = state.value.updates().firstNotNullOfOrNull { candidate ->
				when {
					candidate.id == log.id -> candidate
					else -> candidate.alternativeUpdates.firstOrNull { alt -> alt.id == log.id }
				}
			}
			matchedUpdate?.let { app ->
				if (log.success && downloadCoordinator == null) {
					val mode = when {
						installer.isShizukuReady() -> UpdateInstallMode.MANUAL_SHIZUKU
						installer.isRootReady() -> UpdateInstallMode.MANUAL_ROOT
						else -> UpdateInstallMode.MANUAL
					}
					val binding = prefs.readCustomRepoBindingsSafe()[app.packageName]
					prefs.recordUpdateHistory(
						buildUpdateHistoryEntry(
							update = app,
							installMode = mode,
							repoBinding = binding
						)
					)
				}
				if (log.success) {
					snackBar.snackBar(
						viewModelScope,
						TextSnack(
							message = stringer.get(R.string.install_success, app.name),
							visualType = com.apkup.data.snack.SnackVisualType.SUCCESS
						)
					)
				} else {
					val conflictingPkg = log.conflictingPackageName?.trim()?.takeIf { it.isNotBlank() }
					val snackMessage = if (log.failureReason == InstallFailureReason.PACKAGE_CONFLICT && conflictingPkg != null) {
						stringer.get(R.string.install_failure_package_conflict_with_package, app.name, conflictingPkg)
					} else {
						val messageRes = resolveInstallFailureSnackMessageRes(log.failureReason)
						stringer.get(messageRes, app.name)
					}
					val targetPackage = log.packageName.ifBlank { app.packageName }
					val targetUpdateId = log.id
					val actionLabel = runCatching {
						stringer.get(R.string.install_failure_snack_details_action)
					}.getOrNull()?.takeIf { it.isNotBlank() } ?: "Details"
					snackBar.snackBar(
						viewModelScope,
						TextSnack(
							message = snackMessage,
							actionLabel = actionLabel,
							duration = SnackbarDuration.Long,
							visualType = com.apkup.data.snack.SnackVisualType.ERROR,
							onAction = {
								requestOpenFailureDetails(
									packageName = targetPackage,
									updateId = targetUpdateId
								)
							}
						)
					)
				}
			}
		}
	}

	private fun List<AppUpdate>.filterIgnoredVersions(ignoredVersions: List<Int>): List<AppUpdate> {
		val isVersionsFilterActive = prefs.ignoreVersionsFilterActive.get()
		val isAppsFilterActive = prefs.ignoreAppsFilterActive.get()
		val ignoredSet = if (isVersionsFilterActive) ignoredVersions.toSet() else emptySet()
		val ignoredEntries = if (isVersionsFilterActive) prefs.readIgnoredVersionEntriesSafe() else emptyList()
		val ignoredPackages = if (isAppsFilterActive) prefs.ignoredApps.get().toSet() else emptySet()
		return filter { update ->
			val matchesEntry = ignoredEntries.any { entry ->
				entry.matchesUpdate(update.packageName, update.versionCode, update.version, update.id)
			}
			update.id !in ignoredSet && !matchesEntry && update.packageName !in ignoredPackages
		}
	}

	internal fun setSuccess(result: UpdateCheckResult<AppUpdate>) {
		val currentSuccess = state.value as? UpdatesUiState.Success
		if (
			result.isChecking &&
			currentSuccess != null &&
			currentSuccess.isChecking &&
			lastCheckEmissionUpdatesRef === result.updates &&
			lastCheckEmissionSourceErrors == result.sourceErrors &&
			lastCheckEmissionHasFailures == result.hasFailures
		) {
			progressFastPathCountForTest++
			if (
				currentSuccess.checkedApps != result.checkedApps ||
				currentSuccess.totalApps != result.totalApps ||
				currentSuccess.activeSourceName != result.activeSourceName
			) {
				state.value = currentSuccess.copy(
					checkedApps = result.checkedApps,
					totalApps = result.totalApps,
					activeSourceName = result.activeSourceName
				)
			}
			if (!isAppInForeground) {
				updatesNotification?.showCheckProgressNotification(
					checkedApps = result.checkedApps,
					totalApps = result.totalApps,
					activeSource = result.activeSourceName
				)
			}
			return
		}

		fullCheckResultProcessingCountForTest++
		when (val mappedState = result.toUpdatesUiState()) {
			UpdatesUiState.Error -> {
				resetCheckEmissionTracking()
				updatesNotification?.cancelCheckProgressNotification()
				if (retainedUpdatesDuringCheck.isNotEmpty()) {
					setSuccess(
						updates = retainedUpdatesDuringCheck,
						hasSourceErrors = true,
						isChecking = false,
						checkedApps = result.checkedApps,
						totalApps = result.totalApps,
						activeSourceName = null,
						sourceErrors = result.sourceErrors,
						lastCheckedAtMillis = state.value.lastCheckedAtMillis()
					)
				} else {
					state.value = UpdatesUiState.Error
					badger.changeUpdatesBadge("")
					appContext?.let { com.apkup.widget.UpdatesWidgetProvider.notifyWidgetDataChanged(it, isChecking = false) }
				}
			}
			is UpdatesUiState.Success -> {
				if (mappedState.isChecking) {
					lastCheckEmissionUpdatesRef = result.updates
					lastCheckEmissionSourceErrors = result.sourceErrors
					lastCheckEmissionHasFailures = result.hasFailures
				} else {
					resetCheckEmissionTracking()
				}
				val wasChecking = state.value is UpdatesUiState.Loading || state.value.isChecking()
				val effectiveUpdates = mergeRetainedUpdatesDuringCheck(
					retainedUpdates = retainedUpdatesDuringCheck,
					incomingUpdates = mappedState.updates,
					isChecking = mappedState.isChecking
				)
				rawLatestUpdates = effectiveUpdates
				if (!mappedState.isChecking) {
					retainedUpdatesDuringCheck = effectiveUpdates
				}
				val checkedTimestamp = if (!mappedState.isChecking) {
					System.currentTimeMillis()
				} else {
					state.value.lastCheckedAtMillis()
				}
				setSuccess(
					updates = effectiveUpdates,
					hasSourceErrors = mappedState.hasSourceErrors,
					isChecking = mappedState.isChecking,
					checkedApps = mappedState.checkedApps,
					totalApps = mappedState.totalApps,
					activeSourceName = mappedState.activeSourceName,
					sourceErrors = mappedState.sourceErrors,
					lastCheckedAtMillis = checkedTimestamp,
					notifyCompletionIfBackground = wasChecking && !mappedState.isChecking
				)
			}
			UpdatesUiState.Loading -> Unit
		}
	}

	private fun setSuccess(
		updates: List<AppUpdate>,
		hasSourceErrors: Boolean = false,
		isChecking: Boolean = state.value.isChecking(),
		checkedApps: Int? = state.value.checkedApps(),
		totalApps: Int? = state.value.totalApps(),
		activeSourceName: String? = state.value.activeSourceName(),
		sourceErrors: Map<String, String> = state.value.sourceErrors(),
		lastCheckedAtMillis: Long? = state.value.lastCheckedAtMillis(),
		notifyCompletionIfBackground: Boolean = false,
		refreshWidget: Boolean = !isChecking
	) {
		val installedNonWatched = updates.filter { it.oldVersionCode >= 0L }.map { it.packageName }.toSet()
		val autoRemovedWatched = prefs.removeInstalledWatchedApps(installedNonWatched)
		if (autoRemovedWatched.isNotEmpty()) {
			val names = autoRemovedWatched.joinToString(", ") { it.appName }
			snackBar.snackBar(
				viewModelScope,
				TextSnack(stringer.get(R.string.watchlist_auto_removed_installed, names))
			)
		}

		val filtered = updates
			.filterIgnoredVersions(prefs.ignoredVersions.get())
			.filterNot { prefs.isUpdateSnoozed(it.packageName, it.versionCode, it.version) }
		state.value = UpdatesUiState.Success(
			updates = filtered,
			hasSourceErrors = hasSourceErrors,
			isChecking = isChecking,
			checkedApps = checkedApps,
			totalApps = totalApps,
			activeSourceName = if (isChecking) activeSourceName else null,
			sourceErrors = sourceErrors,
			lastCheckedAtMillis = lastCheckedAtMillis
		)
		badger.changeUpdatesBadge(if (filtered.isEmpty()) "" else filtered.size.toString())
		val candidateKeys = HashSet<Pair<Int, Long>>(filtered.size)
		for (u in filtered) {
			candidateKeys.add(u.id to u.versionCode)
			for (alt in u.alternativeUpdates) {
				candidateKeys.add(alt.id to alt.versionCode)
			}
		}
		if (!isChecking || candidateKeys != lastEvaluatedReadyCandidateKeys) {
			launchRefreshReadyUpdateIds()
		}
		if (isChecking) {
			if (!isAppInForeground) {
				updatesNotification?.showCheckProgressNotification(
					checkedApps = checkedApps,
					totalApps = totalApps,
					activeSource = activeSourceName
				)
			}
		} else {
			updatesNotification?.cancelCheckProgressNotification()
			if (notifyCompletionIfBackground && !isAppInForeground && filtered.isNotEmpty()) {
				updatesNotification?.showUpdateNotification(filtered.size)
			}
			if (refreshWidget) {
				appContext?.let { com.apkup.widget.UpdatesWidgetProvider.notifyWidgetDataChanged(it, isChecking = false) }
			}
		}
	}

	private fun successState(updates: List<AppUpdate>) =
		UpdatesUiState.Success(
			updates = updates,
			hasSourceErrors = state.value.hasSourceErrors(),
			isChecking = state.value.isChecking(),
			checkedApps = state.value.checkedApps(),
			totalApps = state.value.totalApps(),
			activeSourceName = state.value.activeSourceName(),
			sourceErrors = state.value.sourceErrors(),
			lastCheckedAtMillis = state.value.lastCheckedAtMillis()
		)

	private fun UpdatesUiState.hasSourceErrors() = this is UpdatesUiState.Success && hasSourceErrors
	private fun UpdatesUiState.isChecking() = this is UpdatesUiState.Success && isChecking
	private fun UpdatesUiState.checkedApps() = (this as? UpdatesUiState.Success)?.checkedApps
	private fun UpdatesUiState.totalApps() = (this as? UpdatesUiState.Success)?.totalApps
	private fun UpdatesUiState.activeSourceName() = (this as? UpdatesUiState.Success)?.activeSourceName
	private fun UpdatesUiState.sourceErrors() = (this as? UpdatesUiState.Success)?.sourceErrors.orEmpty()
	private fun UpdatesUiState.lastCheckedAtMillis() = (this as? UpdatesUiState.Success)?.lastCheckedAtMillis

}

internal fun partitionInstallQueueCandidates(
	updates: List<AppUpdate>,
	directApkMirrorEnabled: Boolean = false,
	isApkMirrorBlocked: (AppUpdate) -> Boolean = { false },
	isVersionIncompatible: (packageName: String, versionCode: Long) -> Boolean = { _, _ -> false }
): Pair<List<AppUpdate>, List<AppUpdate>> {
	val direct = mutableListOf<AppUpdate>()
	val browserOnly = mutableListOf<AppUpdate>()
	updates.forEach { update ->
		val blockedOnApkMirror = update.source == ApkMirrorSource && isApkMirrorBlocked(update)
		val isDirect = update.isDirectInstallable(directApkMirrorEnabled) && !blockedOnApkMirror
		val directAlt = if (!isDirect) {
			update.alternativeUpdates.firstOrNull { alt ->
				alt.source != ApkMirrorSource &&
					alt.isDirectInstallable(directApkMirrorEnabled = false) &&
					alt.isMeaningfulVersionUpgrade() &&
					!isVersionIncompatible(alt.packageName, alt.versionCode)
			} ?: update.alternativeUpdates.firstOrNull { alt ->
				alt.isDirectInstallable(directApkMirrorEnabled) &&
					!(alt.source == ApkMirrorSource && isApkMirrorBlocked(alt)) &&
					!isVersionIncompatible(alt.packageName, alt.versionCode)
			}
		} else null
		val isBrowser = blockedOnApkMirror ||
			update.isBrowserOnlyUpdate(directApkMirrorEnabled) ||
			update.alternativeUpdates.any { it.isBrowserOnlyUpdate(directApkMirrorEnabled) }

		when {
			isDirect -> direct.add(update)
			directAlt != null -> direct.add(directAlt)
			isBrowser -> browserOnly.add(update)
		}
	}
	return direct to browserOnly
}

internal fun pruneSignatureMismatchedCandidate(
	updates: List<AppUpdate>,
	failedId: Int
): List<AppUpdate> = updates.mapNotNull { update ->
	val matchesPrimary = update.id == failedId
	val matchesAlternative = update.alternativeUpdates.any { it.id == failedId }
	if (!matchesPrimary && !matchesAlternative) {
		update
	} else {
		val remainingAlternatives = update.alternativeUpdates.filterNot { it.id == failedId }
		if (!matchesPrimary) {
			update.copy(
				isQueued = false,
				isInstalling = false,
				progress = 0L,
				alternativeUpdates = if (remainingAlternatives.size > 1) remainingAlternatives else emptyList()
			)
		} else {
			val nextPrimary = remainingAlternatives.firstOrNull { it.id != failedId } ?: return@mapNotNull null
			nextPrimary.copy(
				isQueued = false,
				isInstalling = false,
				progress = 0L,
				alternativeUpdates = if (remainingAlternatives.size > 1) remainingAlternatives else emptyList()
			)
		}
	}
}

internal fun resolveInstallFailureSnackMessageRes(reason: InstallFailureReason?): Int =
	when (reason ?: InstallFailureReason.GENERIC) {
		InstallFailureReason.SIGNATURE_MISMATCH -> R.string.install_failure_signature_mismatch
		InstallFailureReason.INTEGRITY_INVALID_ARCHIVE -> R.string.install_failure_invalid_archive
		InstallFailureReason.INTEGRITY_HASH_MISMATCH -> R.string.install_failure_hash_mismatch
		InstallFailureReason.INTEGRITY_PACKAGE_MISMATCH -> R.string.install_failure_package_mismatch
		InstallFailureReason.INTEGRITY_DOWNGRADE -> R.string.install_failure_integrity_downgrade
		InstallFailureReason.VERSION_DOWNGRADE -> R.string.install_failure_version_downgrade
		InstallFailureReason.PACKAGE_CONFLICT -> R.string.install_failure_package_conflict
		InstallFailureReason.COMPATIBILITY_ERROR -> R.string.install_failure_compatibility
		InstallFailureReason.LOW_TARGET_SDK_BLOCKED -> R.string.install_failure_low_target_sdk
		InstallFailureReason.PLAY_INTEGRITY_PROTECTED -> R.string.install_failure_play_integrity_protected
		InstallFailureReason.PLAY_ORIGIN_FALLBACK_BLOCKED -> R.string.install_failure_play_origin_fallback_blocked
		InstallFailureReason.INSTALL_PERMISSION_REQUIRED -> R.string.install_failure_permission_required
		InstallFailureReason.SAVE_APK_FAILED -> R.string.install_failure_save_apk
		InstallFailureReason.ABORTED -> R.string.install_failure_aborted
		InstallFailureReason.STORAGE_FULL -> R.string.install_failure_storage_full
		InstallFailureReason.INSTALL_BLOCKED -> R.string.install_failure_blocked
		InstallFailureReason.INVALID_PACKAGE -> R.string.install_failure_invalid_package
		InstallFailureReason.INSTALL_TIMEOUT -> R.string.install_failure_timeout
		InstallFailureReason.CONFIRMATION_FAILED -> R.string.install_failure_confirmation_failed
		InstallFailureReason.NETWORK_OFFLINE -> R.string.install_failure_network_offline
		InstallFailureReason.DOWNLOAD_HTTP_ERROR -> R.string.install_failure_http_error
		InstallFailureReason.DOWNLOAD_TRUNCATED -> R.string.install_failure_truncated
		InstallFailureReason.DOWNLOAD_OVERSIZED -> R.string.install_failure_oversized
		InstallFailureReason.SESSION_ERROR -> R.string.install_failure_session_error
		InstallFailureReason.APKMIRROR_CLOUDFLARE_BLOCKED -> R.string.install_failure_apkmirror_cloudflare
		InstallFailureReason.GENERIC -> R.string.install_failure
	}

internal fun selectRetryableFailedUpdates(
	failedEntries: Collection<TrackedUpdateFailure>,
	currentUpdates: List<AppUpdate>,
	requestedPackages: Set<String>
): List<AppUpdate> {
	return failedEntries
		.asSequence()
		.filter { it.retryableInBatch && !it.failure.isSaveOnly }
		.mapNotNull { entry ->
			val matched = entry.update ?: findMatchingUpdate(entry.failure, currentUpdates) ?: return@mapNotNull null
			if (requestedPackages.isNotEmpty()) {
				val resolvedPackage = matched.packageName.trim().ifEmpty { entry.failure.packageName.trim() }
				if (resolvedPackage !in requestedPackages) return@mapNotNull null
			}
			matched
		}
		.distinctBy { it.id }
		.toList()
}
