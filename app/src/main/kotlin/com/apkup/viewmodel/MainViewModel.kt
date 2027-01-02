package com.apkup.viewmodel

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.work.WorkManager
import com.apkup.BuildConfig
import com.apkup.R
import com.apkup.appfunctions.AgentAutomationPolicy
import com.apkup.appfunctions.ApkUpAppFunctionExecutor
import com.apkup.data.deeplink.DeepLinkAction
import com.apkup.data.deeplink.DeepLinkParser
import com.apkup.data.selfupdate.SelfUpdateInfo
import com.apkup.data.selfupdate.SelfUpdateState
import com.apkup.data.snack.SnackVisualType
import com.apkup.data.snack.TextSnack
import com.apkup.data.ui.AppInstallStatus
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.Screen
import com.apkup.data.ui.classifyThrowableFailureReason
import com.apkup.data.ui.resolveFailureGuidanceRes
import com.apkup.prefs.Prefs
import com.apkup.repository.SelfUpdateRepository
import com.apkup.ui.activity.NotificationActionGate
import com.apkup.ui.activity.NotificationActionTrampolineActivity
import com.apkup.ui.activity.VerifiedNotificationAction
import com.apkup.util.ApkIntegrityVerifier
import com.apkup.util.Downloader
import com.apkup.util.InstallLog
import com.apkup.util.InstallPart
import com.apkup.util.SessionInstaller
import com.apkup.util.SnackBar
import com.apkup.util.Stringer
import com.apkup.util.UpdatesNotification
import com.apkup.worker.UpdatesWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.util.Locale

data class OnboardingSourceSelection(
    val usePlay: Boolean,
    val useApkMirror: Boolean,
    val useIzzyOnDroid: Boolean,
    val useGitHub: Boolean,
    val useGitLab: Boolean
)

class MainViewModel(
    private val prefs: Prefs,
    private val workManager: WorkManager? = null,
    private val selfUpdateRepository: SelfUpdateRepository? = null,
    private val downloader: Downloader? = null,
    private val sessionInstaller: SessionInstaller? = null,
    private val snackBar: SnackBar? = null,
    private val stringer: Stringer? = null,
    private val installLog: InstallLog? = null,
    private val agentAutomationPolicy: AgentAutomationPolicy? = null
) : ViewModel() {
    val screens = listOf(Screen.Apps, Screen.Updates, Screen.Settings)

    private val _showOnboardingConsent = MutableStateFlow(!prefs.hasCompletedOnboarding.get())
    val showOnboardingConsent: StateFlow<Boolean> = _showOnboardingConsent.asStateFlow()

    init {
        prefs.ensureFirstLaunchTimestamp()
        if (prefs.hasCompletedOnboarding.get() && prefs.enableBackgroundChecks.get()) {
            workManager?.let { UpdatesWorker.launch(it, replaceExisting = false) }
        }
    }

    val isRefreshing = MutableStateFlow(false)
    private var hasInitializedColdStart = false
    private val _showChangelogSheet = MutableStateFlow(false)
    val showChangelogSheet: StateFlow<Boolean> = _showChangelogSheet.asStateFlow()

    private val _showSupportPrompt = MutableStateFlow(false)
    val showSupportPrompt: StateFlow<Boolean> = _showSupportPrompt.asStateFlow()

    private val _selfUpdateState = MutableStateFlow<SelfUpdateState>(SelfUpdateState.Idle)
    val selfUpdateState: StateFlow<SelfUpdateState> = _selfUpdateState.asStateFlow()
    private val selfUpdateCheckMutex = Mutex()
    private val selfUpdateInstallMutex = Mutex()

    private val _pendingDeepLinkAction = MutableStateFlow<DeepLinkAction?>(null)
    val pendingDeepLinkAction: StateFlow<DeepLinkAction?> = _pendingDeepLinkAction.asStateFlow()

    private val consumedDeepLinkIntentTokens = ArrayDeque<Int>()

    fun dismissPendingDeepLink() {
        _pendingDeepLinkAction.value = null
    }

    fun getInitialSourceSelection(): OnboardingSourceSelection = OnboardingSourceSelection(
        usePlay = prefs.usePlay.get(),
        useApkMirror = prefs.useApkMirror.get(),
        useIzzyOnDroid = prefs.useIzzyOnDroid.get(),
        useGitHub = prefs.useGitHub.get(),
        useGitLab = prefs.useGitLab.get()
    )

    fun confirmOnboardingConsent(
        usePlay: Boolean,
        useApkMirror: Boolean,
        useIzzyOnDroid: Boolean,
        useGitHub: Boolean,
        useGitLab: Boolean,
        appsViewModel: AppsViewModel,
        updatesViewModel: UpdatesViewModel
    ) {
        prefs.usePlay.put(usePlay)
        prefs.useApkMirror.put(useApkMirror)
        prefs.useIzzyOnDroid.put(useIzzyOnDroid)
        prefs.useGitHub.put(useGitHub)
        prefs.useGitLab.put(useGitLab)
        prefs.hasCompletedOnboarding.put(true)
        _showOnboardingConsent.value = false

        if (prefs.enableBackgroundChecks.get()) {
            workManager?.let { UpdatesWorker.launch(it, replaceExisting = false) }
        }

        hasInitializedColdStart = true
        runInitialScan(appsViewModel, updatesViewModel)
    }

    fun checkAndMarkInstallPermissionPrompt(updatesViewModel: UpdatesViewModel) {
        if (!prefs.hasCompletedOnboarding.get() || prefs.hasSeenInstallPermissionPrompt.get()) return
        val inst = sessionInstaller ?: return
        viewModelScope.launch(Dispatchers.IO) {
            if (!inst.isSilentInstallerReadyAsync() && !inst.canRequestPackageInstalls()) {
                updatesViewModel.triggerInstallPermissionPrompt()
                prefs.hasSeenInstallPermissionPrompt.put(true)
            }
        }
    }

    fun markInstallPermissionPromptSeen() {
        prefs.hasSeenInstallPermissionPrompt.put(true)
    }

    fun dismissSelfUpdate() {
        _selfUpdateState.value = SelfUpdateState.Idle
    }

    fun checkForSelfUpdate(manual: Boolean = false, context: Context? = null) = viewModelScope.launch(Dispatchers.IO) {
        val repo = selfUpdateRepository ?: return@launch
        if (manual && _selfUpdateState.value is SelfUpdateState.Checking) return@launch
        if (manual) {
            selfUpdateCheckMutex.lock()
        } else {
            if (!selfUpdateCheckMutex.tryLock()) return@launch
        }
        try {
            if (manual && _selfUpdateState.value is SelfUpdateState.Checking) return@launch
            val startMs = System.currentTimeMillis()
            if (manual) {
                _selfUpdateState.value = SelfUpdateState.Checking
            }
            val result = repo.checkForUpdate(
                includePreReleases = prefs.includeSelfUpdatePreReleases.get()
            )
            if (manual) {
                val elapsed = System.currentTimeMillis() - startMs
                if (elapsed < 650L) {
                    delay(650L - elapsed)
                }
            }
            if (result.isSuccess) {
                val info = result.getOrNull()
                if (info != null) {
                    _selfUpdateState.value = SelfUpdateState.Available(info)
                } else if (manual) {
                    _selfUpdateState.value = SelfUpdateState.UpToDate(BuildConfig.VERSION_NAME)
                    delay(2500L)
                    if (_selfUpdateState.value is SelfUpdateState.UpToDate) {
                        _selfUpdateState.value = SelfUpdateState.Idle
                    }
                } else {
                    _selfUpdateState.value = SelfUpdateState.Idle
                }
            } else {
                val error = result.exceptionOrNull()
                Log.e("MainViewModel", "Self update check failed", error)
                if (manual) {
                    val errMsg = context?.getString(R.string.self_update_error) ?: (error?.message ?: "Error")
                    _selfUpdateState.value = SelfUpdateState.Error(errMsg)
                    delay(2500L)
                    if (_selfUpdateState.value is SelfUpdateState.Error) {
                        _selfUpdateState.value = SelfUpdateState.Idle
                    }
                } else {
                    _selfUpdateState.value = SelfUpdateState.Idle
                }
            }
        } finally {
            selfUpdateCheckMutex.unlock()
        }
    }

    fun startSelfUpdate(
        info: SelfUpdateInfo,
        context: Context,
        onPermissionMissing: (() -> Unit)? = null
    ) = viewModelScope.launch(Dispatchers.IO) {
        if (!selfUpdateInstallMutex.tryLock()) return@launch
        try {
            val dl = downloader ?: return@launch
            val inst = sessionInstaller ?: return@launch
            if (!inst.isSilentInstallerReadyAsync() && !inst.canRequestPackageInstalls()) {
                if (onPermissionMissing != null) {
                    onPermissionMissing()
                } else {
                    inst.checkPermission()
                }
                return@launch
            }

            val appCtx = context.applicationContext ?: context
            val cacheDir = appCtx.cacheDir ?: File(System.getProperty("java.io.tmpdir") ?: ".", "apkup_cache")
            val stagingDir = File(cacheDir, com.apkup.util.DownloadStorageManager.SELF_UPDATE_STAGING_DIR_NAME)
            val targetFile = File(stagingDir, "self_update.apk")

            var inInstallPhase = false
            var statusCollectorJob: kotlinx.coroutines.Job? = null
            var statusDeferred: CompletableDeferred<AppInstallStatus>? = null

            com.apkup.util.DownloadStorageManager.acquireStagingLease(
                com.apkup.util.DownloadStorageManager.SELF_UPDATE_STAGING_DIR_NAME
            )
            try {
            stagingDir.apply {
                deleteRecursively()
                mkdirs()
            }

            _selfUpdateState.value = SelfUpdateState.Downloading(info, 0)
            var downloadedBytes = 0L
            val totalBytes = info.apkSize
            dl.downloadToFileOrThrow(
                url = info.downloadUrl,
                targetFile = targetFile,
                callTag = "self_update"
            ) { chunk ->
                downloadedBytes += chunk
                val percent = if (totalBytes > 0) ((downloadedBytes * 100) / totalBytes).toInt().coerceIn(0, 100) else 0
                _selfUpdateState.value = SelfUpdateState.Downloading(info, percent)
            }

            inInstallPhase = true
            _selfUpdateState.value = SelfUpdateState.Installing(info)
            val selfUpdateInstallId = "${appCtx.packageName}.selfupdate".hashCode()
            val parts = listOf(
                InstallPart(
                    name = "base.apk",
                    sizeBytes = targetFile.length(),
                    expectedSha256 = info.expectedSha256,
                    backingFile = targetFile,
                    openStream = { targetFile.inputStream() }
                )
            )

            installLog?.let { log ->
                val deferred = CompletableDeferred<AppInstallStatus>()
                statusDeferred = deferred
                statusCollectorJob = launch(start = CoroutineStart.UNDISPATCHED) {
                    log.status().collect { status ->
                        if (status.id == selfUpdateInstallId) {
                            deferred.complete(status)
                        }
                    }
                }
            }

            val installed = inst.installParts(
                id = selfUpdateInstallId,
                packageName = appCtx.packageName,
                parts = parts,
                isSelfUpdate = true
            )
            if (installed) {
                _selfUpdateState.value = SelfUpdateState.Idle
            } else {
                val capturedStatus = statusDeferred?.let { deferred ->
                    if (deferred.isCompleted) deferred.getCompleted() else withTimeoutOrNull(200L) { deferred.await() }
                }
                val reason = capturedStatus?.failureReason ?: InstallFailureReason.SESSION_ERROR
                val guidanceRes = resolveFailureGuidanceRes(reason)
                val localizedGuidance = runCatching {
                    stringer?.get(guidanceRes) ?: appCtx.getString(guidanceRes)
                }.getOrNull()?.takeIf { it.isNotBlank() }
                _selfUpdateState.value = SelfUpdateState.InstallFailed(
                    info = info,
                    reason = reason,
                    userMessage = capturedStatus?.userMessage?.takeIf { it.isNotBlank() } ?: localizedGuidance,
                    technicalDetail = capturedStatus?.technicalDetail?.takeIf { it.isNotBlank() },
                    conflictingPackageName = capturedStatus?.conflictingPackageName?.trim()?.takeIf { it.isNotBlank() },
                    isDownloadFailure = false
                )
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.e("MainViewModel", "Failed to download/install self update", e)
            val capturedStatus = if (inInstallPhase) {
                statusDeferred?.let { deferred ->
                    if (deferred.isCompleted) deferred.getCompleted() else withTimeoutOrNull(200L) { deferred.await() }
                }
            } else {
                null
            }
            val classifiedReason = capturedStatus?.failureReason
                ?: classifyThrowableFailureReason(e, isInstallPhase = inInstallPhase)
            val guidanceRes = resolveFailureGuidanceRes(classifiedReason)
            val localizedGuidance = runCatching {
                stringer?.get(guidanceRes) ?: appCtx.getString(guidanceRes)
            }.getOrNull()?.takeIf { it.isNotBlank() }
            val fallbackUserMessage = capturedStatus?.userMessage?.takeIf { it.isNotBlank() }
                ?: localizedGuidance
                ?: runCatching {
                    stringer?.get(R.string.self_update_error) ?: appCtx.getString(R.string.self_update_error)
                }.getOrNull()
            _selfUpdateState.value = SelfUpdateState.InstallFailed(
                info = info,
                reason = classifiedReason,
                userMessage = fallbackUserMessage,
                technicalDetail = capturedStatus?.technicalDetail?.takeIf { it.isNotBlank() }
                    ?: e.message?.takeIf { it.isNotBlank() }
                    ?: e.javaClass.simpleName,
                conflictingPackageName = capturedStatus?.conflictingPackageName?.trim()?.takeIf { it.isNotBlank() },
                isDownloadFailure = !inInstallPhase
            )
            } finally {
                statusCollectorJob?.cancel()
                runCatching { stagingDir.deleteRecursively() }
                com.apkup.util.DownloadStorageManager.releaseStagingLease(
                    com.apkup.util.DownloadStorageManager.SELF_UPDATE_STAGING_DIR_NAME
                )
            }
        } finally {
            selfUpdateInstallMutex.unlock()
        }
    }

    fun checkChangelogPrompt(context: Context, currentVersionCode: Long) {
        val lastSeen = prefs.lastSeenVersionCode.get()
        val isFreshInstall = runCatching {
            val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            packageInfo.firstInstallTime == packageInfo.lastUpdateTime
        }.getOrDefault(false)

        when {
            lastSeen == 0L && !isFreshInstall -> {
                _showChangelogSheet.value = true
            }
            lastSeen in 1 until currentVersionCode -> {
                _showChangelogSheet.value = true
            }
            lastSeen == 0L && isFreshInstall -> {
                prefs.lastSeenVersionCode.put(currentVersionCode)
            }
        }
    }

    fun dismissChangelogSheet(currentVersionCode: Long) {
        _showChangelogSheet.value = false
        prefs.lastSeenVersionCode.put(currentVersionCode)
    }

    fun checkSupportPrompt(nowMillis: Long = System.currentTimeMillis()) {
        val firstLaunch = prefs.ensureFirstLaunchTimestamp(nowMillis)
        val isBlocking = _showChangelogSheet.value ||
            _selfUpdateState.value is SelfUpdateState.Available ||
            _selfUpdateState.value is SelfUpdateState.InstallFailed ||
            !prefs.hasCompletedOnboarding.get()
        _showSupportPrompt.value = com.apkup.util.SupportPromptPolicy.shouldShowSupportPrompt(
            hasCompletedOnboarding = prefs.hasCompletedOnboarding.get(),
            isBlockingPromptVisible = isBlocking,
            dismissedPermanently = prefs.supportPromptDismissedPermanently.get(),
            snoozedUntilMillis = prefs.supportPromptSnoozedUntilMillis.get(),
            firstLaunchTimestampMillis = firstLaunch,
            successfulUpdatesCount = prefs.successfulUpdatesCount.get(),
            nowMillis = nowMillis
        )
    }

    fun dismissSupportPrompt() {
        _showSupportPrompt.value = false
        prefs.supportPromptDismissedPermanently.put(true)
    }

    fun snoozeSupportPrompt(nowMillis: Long = System.currentTimeMillis()) {
        _showSupportPrompt.value = false
        prefs.supportPromptSnoozedUntilMillis.put(
            nowMillis + com.apkup.util.SupportPromptPolicy.SNOOZE_DURATION_MILLIS
        )
    }

    fun initializeOnStart(
        appsViewModel: AppsViewModel,
        updatesViewModel: UpdatesViewModel,
        isColdStart: Boolean = true
    ) {
        if (hasInitializedColdStart) return
        if (!prefs.hasCompletedOnboarding.get()) {
            _showOnboardingConsent.value = true
            return
        }
        hasInitializedColdStart = true
        runInitialScan(appsViewModel, updatesViewModel)
    }

    private fun runInitialScan(
        appsViewModel: AppsViewModel,
        updatesViewModel: UpdatesViewModel
    ) = viewModelScope.launch(Dispatchers.IO) {
        updatesViewModel.restoreCacheImmediately()
        val installedApps = appsViewModel.refreshAndGet(false)
        val hadCache = updatesViewModel.restoreCacheImmediately(installedApps)
        if (!hadCache) {
            updatesViewModel.refresh(load = true, installedAppsSnapshot = installedApps).join()
        }
        checkForSelfUpdate(manual = false)
    }

    fun refresh(
        appsViewModel: AppsViewModel,
        updatesViewModel: UpdatesViewModel
    ) = viewModelScope.launch(Dispatchers.IO) {
        if (!prefs.hasCompletedOnboarding.get()) {
            _showOnboardingConsent.value = true
            return@launch
        }
        isRefreshing.value = true
        updatesViewModel.beginRefresh()
        try {
            val installedApps = appsViewModel.refreshAndGet(false)
            updatesViewModel.refresh(false, installedApps).join()
        } finally {
            isRefreshing.value = false
        }
    }

    fun processIntent(
        intent: Intent,
        updatesViewModel: UpdatesViewModel,
        navController: NavController,
        context: Context? = null,
        appsViewModel: AppsViewModel? = null
    ) {
        if (intent.action == UpdatesNotification.RETRY_FAILED_ACTION) {
            val isFromHistory = (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0
            val token = intent.getStringExtra(NotificationActionGate.EXTRA_ACTION_TOKEN)
            val verified = consumeVerifiedNotificationAction(
                action = UpdatesNotification.RETRY_FAILED_ACTION,
                token = token,
                isFromHistory = isFromHistory
            )
            intent.action = null
            intent.removeExtra(UpdatesNotification.EXTRA_FAILED_PACKAGES)
            intent.removeExtra(NotificationActionGate.EXTRA_ACTION_TOKEN)
            if (verified == null) {
                Log.w("MainViewModel", "Ignored unauthenticated RETRY_FAILED_ACTION intent")
                return
            }
            navigateTo(navController, Screen.Updates.route)
            if (prefs.hasCompletedOnboarding.get()) {
                updatesViewModel.retryPackagesByName(verified.failedPackages)
            }
            return
        }

        if (intent.action == UpdatesNotification.OPEN_FAILURE_DETAILS_ACTION) {
            val isFromHistory = (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0
            val token = intent.getStringExtra(NotificationActionGate.EXTRA_ACTION_TOKEN)
            val verified = consumeVerifiedNotificationAction(
                action = UpdatesNotification.OPEN_FAILURE_DETAILS_ACTION,
                token = token,
                isFromHistory = isFromHistory
            )
            intent.action = null
            intent.removeExtra(UpdatesNotification.EXTRA_FAILURE_PACKAGE)
            intent.removeExtra(NotificationActionGate.EXTRA_ACTION_TOKEN)
            if (verified == null) {
                Log.w("MainViewModel", "Ignored unauthenticated OPEN_FAILURE_DETAILS_ACTION intent")
                return
            }
            navigateTo(navController, Screen.Updates.route)
            updatesViewModel.requestOpenFailureDetails(
                packageName = verified.failurePackageName.orEmpty()
            )
            return
        }

        if (intent.action == UpdatesNotification.UpdateAction) {
            val isFromHistory = (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0
            val token = intent.getStringExtra(NotificationActionGate.EXTRA_ACTION_TOKEN)
            val verified = consumeVerifiedNotificationAction(
                action = UpdatesNotification.UpdateAction,
                token = token,
                isFromHistory = isFromHistory
            )
            intent.action = null
            intent.removeExtra(NotificationActionGate.EXTRA_ACTION_TOKEN)
            if (verified == null) {
                Log.w("MainViewModel", "Ignored unauthenticated UpdateAction intent")
                return
            }
            navigateTo(navController, Screen.Updates.route)
            if (prefs.hasCompletedOnboarding.get()) {
                updatesViewModel.refresh()
            }
            return
        }

        val appFunctionDest = intent.getStringExtra(ApkUpAppFunctionExecutor.EXTRA_DESTINATION)
            ?.trim()
            ?.lowercase(Locale.ROOT)
        val appFunctionPkg = intent.getStringExtra(ApkUpAppFunctionExecutor.EXTRA_PACKAGE_NAME)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        intent.removeExtra(ApkUpAppFunctionExecutor.EXTRA_DESTINATION)
        intent.removeExtra(ApkUpAppFunctionExecutor.EXTRA_PACKAGE_NAME)
        if (!appFunctionDest.isNullOrEmpty()) {
            if (agentAutomationPolicy?.isInteractiveAskAllowed() == true) {
                handleNavigationDestination(
                    destination = appFunctionDest,
                    triggerCheck = false,
                    packageName = appFunctionPkg,
                    navController = navController,
                    updatesViewModel = updatesViewModel,
                    appsViewModel = appsViewModel
                )
            } else {
                Log.d("MainViewModel", "Ignored AppFunction navigation extra (automation disabled)")
            }
            return
        }

        if (intent.action == Intent.ACTION_VIEW) {
            val isFromHistory = (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0
            val rawUri = intent.dataString?.trim()
            val isLauncherShortcut = com.apkup.ui.activity.LauncherShortcutGate.consume(rawUri)
            val intentToken = System.identityHashCode(intent)
            intent.data = null
            if (isFromHistory || rawUri.isNullOrEmpty()) {
                return
            }
            if (intentToken in consumedDeepLinkIntentTokens) {
                return
            }
            if (consumedDeepLinkIntentTokens.size >= 32) {
                consumedDeepLinkIntentTokens.removeFirst()
            }
            consumedDeepLinkIntentTokens.addLast(intentToken)

            when (val action = DeepLinkParser.parse(rawUri)) {
                is DeepLinkAction.Invalid -> {
                    Log.w("MainViewModel", "Rejected incoming deep link (${action.reason})")
                    val msg = stringer?.get(R.string.deeplink_error_generic)
                        ?: context?.getString(R.string.deeplink_error_generic)
                        ?: "Invalid or unsupported link"
                    snackBar?.snackBar(
                        viewModelScope,
                        TextSnack(msg, visualType = SnackVisualType.ERROR)
                    )
                }
                DeepLinkAction.OpenApp -> {
                    // Bare /apkup/open link: open the app cleanly without an error toast or sheet.
                }
                is DeepLinkAction.NavigateScreen -> {
                    if (isNavigationDeepLinkAllowed(action, agentAutomationPolicy, isLauncherShortcut)) {
                        handleNavigationDestination(
                            destination = action.destination,
                            triggerCheck = action.triggerCheck,
                            packageName = action.packageName,
                            navController = navController,
                            updatesViewModel = updatesViewModel,
                            appsViewModel = appsViewModel
                        )
                    } else {
                        Log.d("MainViewModel", "Ignored apkup:// navigation deep link (automation disabled)")
                    }
                }
                else -> {
                    _pendingDeepLinkAction.value = action
                }
            }
        }
    }

    private fun handleNavigationDestination(
        destination: String,
        triggerCheck: Boolean,
        packageName: String?,
        navController: NavController,
        updatesViewModel: UpdatesViewModel,
        appsViewModel: AppsViewModel?
    ) {
        when (destination) {
            "updates" -> {
                navigateTo(navController, Screen.Updates.route)
                if (triggerCheck && prefs.hasCompletedOnboarding.get()) {
                    updatesViewModel.refresh()
                }
            }
            "apps" -> {
                if (!packageName.isNullOrBlank() && ApkIntegrityVerifier.isValidPackageName(packageName)) {
                    appsViewModel?.focusPackageSearch(packageName)
                }
                navigateTo(navController, Screen.Apps.route)
            }
            "watchlist" -> {
                appsViewModel?.focusWatchlist()
                navigateTo(navController, Screen.Apps.route)
            }
            "settings" -> {
                navigateTo(navController, Screen.Settings.route)
            }
        }
    }

    fun navigateTo(navController: NavController, route: String) = navController.navigate(route) {
        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }

    companion object {

        internal fun consumeVerifiedNotificationAction(
            action: String?,
            token: String?,
            isFromHistory: Boolean = false
        ): VerifiedNotificationAction? {
            if (isFromHistory || action == null || !NotificationActionTrampolineActivity.isSupportedAction(action)) {
                return null
            }
            return NotificationActionGate.consume(token = token, expectedAction = action)
        }

        internal fun isNavigationDeepLinkAllowed(
            action: DeepLinkAction.NavigateScreen,
            policy: AgentAutomationPolicy?,
            isLauncherShortcut: Boolean = false
        ): Boolean = if (!action.triggerCheck) {
            // Pure navigation is harmless and always allowed.
            true
        } else {
            // Update checks need a genuine (unspoofable) launcher shortcut or the automation opt-in.
            isLauncherShortcut || policy?.isReadCheckAllowed() == true
        }
    }
}
