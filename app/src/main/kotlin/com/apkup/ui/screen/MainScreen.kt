package com.apkup.ui.screen

import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.core.util.Consumer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.apkup.BuildConfig
import com.apkup.R
import com.apkup.data.ui.Screen
import com.apkup.data.ui.UpdatesUiState
import com.apkup.ui.component.ApkUpAlertDialog
import com.apkup.ui.component.DialogTitle
import com.apkup.ui.component.ChangelogBottomSheet
import com.apkup.ui.component.DeepLinkActionSheetHost
import com.apkup.ui.component.InstallPermissionDialog
import com.apkup.ui.component.SelfUpdateDialog
import com.apkup.ui.component.SupportCommunityBottomSheet
import com.apkup.ui.component.SupportLinks
import com.apkup.ui.component.SupportReminderDialog
import com.apkup.ui.component.apkUpPaneTitle
import com.apkup.ui.theme.ApkUpTheme
import com.apkup.ui.theme.AppTheme
import com.apkup.ui.theme.THEME_ACCESSIBILITY
import com.apkup.util.Badger
import com.apkup.data.snack.SnackVisualType
import com.apkup.data.snack.TextSnack
import com.apkup.util.SessionInstaller
import com.apkup.util.SnackBar
import com.apkup.util.SolarScheduleCalculator
import com.apkup.util.Themer
import com.apkup.viewmodel.AppsViewModel
import com.apkup.viewmodel.MainViewModel
import com.apkup.viewmodel.SettingsViewModel
import com.apkup.viewmodel.UpdatesViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    mainViewModel: MainViewModel = koinViewModel(),
    isColdStart: Boolean = true
) {
    val context = LocalContext.current
    val badger = koinInject<Badger>()
    val themer = koinInject<Themer>()
    val prefs = koinInject<com.apkup.prefs.Prefs>()
    val sessionInstaller = koinInject<SessionInstaller>()

    val appsViewModel: AppsViewModel = koinViewModel()
    val updatesViewModel: UpdatesViewModel = koinViewModel()
    val settingsViewModel: SettingsViewModel = koinViewModel()

    val showOnboardingConsent by mainViewModel.showOnboardingConsent.collectAsStateWithLifecycle()
    val showPermissionDialog by updatesViewModel.showInstallPermissionDialog.collectAsStateWithLifecycle()
    val updatesState by updatesViewModel.state().collectAsStateWithLifecycle()
    val shizukuEnabled by settingsViewModel.shizukuEnabled().collectAsStateWithLifecycle()
    val shizukuSetupStatus by settingsViewModel.shizukuSetupStatus().collectAsStateWithLifecycle()
    val rootEnabled by settingsViewModel.rootEnabled().collectAsStateWithLifecycle()
    val rootAvailable by settingsViewModel.rootAvailable().collectAsStateWithLifecycle()
    var settingsBadgeRefreshTick by remember { mutableIntStateOf(0) }
    val isCheckingUpdates = !showOnboardingConsent && (
        updatesState is UpdatesUiState.Loading ||
            (updatesState as? UpdatesUiState.Success)?.isChecking == true
        )
    val rootView = LocalView.current
    DisposableEffect(isCheckingUpdates) {
        rootView.keepScreenOn = isCheckingUpdates
        onDispose { rootView.keepScreenOn = false }
    }
    LaunchedEffect(
        shizukuEnabled,
        shizukuSetupStatus,
        rootEnabled,
        rootAvailable,
        settingsBadgeRefreshTick
    ) {
        runCatching {
            val powerManager = context.getSystemService(android.content.Context.POWER_SERVICE) as? PowerManager
            val isBatteryIgnoring = powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true
            val notificationBlockState = SessionInstaller.resolveConfirmNotificationBlockState(context)
            val hasInstallPermission = context.packageManager.canRequestPackageInstalls()
            val shizukuIssue = shizukuEnabled &&
                (!shizukuSetupStatus.isBinderRunning || !shizukuSetupStatus.isPermissionGranted)
            val rootIssue = rootEnabled && rootAvailable == false
            val hasWarning = shouldShowSettingsWarningBadge(
                isBatteryIgnoring = isBatteryIgnoring,
                notificationBlockState = notificationBlockState,
                hasInstallPermission = hasInstallPermission,
                shizukuIssue = shizukuIssue,
                rootIssue = rootIssue
            )
            badger.changeSettingsBadge(if (hasWarning) "!" else "")
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START,
                Lifecycle.Event.ON_RESUME -> {
                    themer.refreshSolarTheme()
                    updatesViewModel.setAppInForeground(true)
                    settingsViewModel.refreshShizukuStatus()
                    if (settingsViewModel.rootEnabled().value) {
                        settingsViewModel.refreshRootStatus(interactive = false)
                    }
                    if (event == Lifecycle.Event.ON_RESUME) {
                        updatesViewModel.resumePendingInstallAfterPermissionReturn()
                        if (com.apkup.util.ExternalUpdateTracker.hasPending(prefs)) {
                            appsViewModel.refresh(load = false)
                        }
                    }
                    settingsBadgeRefreshTick++
                }
                Lifecycle.Event.ON_STOP -> {
                    updatesViewModel.setAppInForeground(false)
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val navController = rememberNavController()
    val isRefreshing = mainViewModel.isRefreshing.collectAsStateWithLifecycle()
    val pullToRefreshState = rememberPullToRefreshState()
    val currentDestinationRoute = navController.currentBackStackEntryAsState().value?.destination?.route
    val isUpdatesScreen = !shouldShowDefaultPullToRefreshIndicator(currentDestinationRoute)
    val currentVersionCode = BuildConfig.VERSION_CODE.toLong()
    val showChangelogSheet by mainViewModel.showChangelogSheet.collectAsStateWithLifecycle()
    val showSupportPrompt by mainViewModel.showSupportPrompt.collectAsStateWithLifecycle()
    var showSupportCommunitySheet by rememberSaveable { mutableStateOf(false) }
    val selfUpdateState by mainViewModel.selfUpdateState.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        mainViewModel.checkChangelogPrompt(context, currentVersionCode)
        mainViewModel.initializeOnStart(appsViewModel, updatesViewModel, isColdStart)
        mainViewModel.checkSupportPrompt()
    }

    LaunchedEffect(isColdStart, showOnboardingConsent) {
        if (isColdStart && !showOnboardingConsent) {
            mainViewModel.checkAndMarkInstallPermissionPrompt(updatesViewModel)
        }
        if (!showOnboardingConsent) {
            mainViewModel.checkSupportPrompt()
        }
    }

    CheckNotificationIntent(mainViewModel, updatesViewModel, navController, appsViewModel)
    IntentListener(mainViewModel, updatesViewModel, navController, appsViewModel)
    PackageChangeListener(appsViewModel, updatesViewModel)

    LaunchedEffect(sessionInstaller, navController) {
        sessionInstaller.navigationEvents.collect { event ->
            mainViewModel.navigateTo(navController, Screen.Settings.route)
            if (event == com.apkup.util.InstallerNavigationEvent.SHIZUKU_SETUP) {
                settingsViewModel.openShizukuSetupSheet()
            }
        }
    }

    val theme = themer.flow().collectAsStateWithLifecycle().value
    val dynamicColor = themer.dynamicColorFlow().collectAsStateWithLifecycle().value
    val themeMode = themer.themeModeFlow().collectAsStateWithLifecycle().value
    val highContrast = themer.highContrastFlow().collectAsStateWithLifecycle().value
    val a11ySubMode = themer.a11ySubModeFlow().collectAsStateWithLifecycle().value
    val a11ySunriseMinutes = themer.a11ySunriseMinutesFlow().collectAsStateWithLifecycle().value
    val a11ySunsetMinutes = themer.a11ySunsetMinutesFlow().collectAsStateWithLifecycle().value
    val a11yAccessibleUiPref = themer.a11yAccessibleUiFlow().collectAsStateWithLifecycle().value
    val effectiveAccessibleUi = highContrast && a11yAccessibleUiPref
    val snackBarHostState = handleSnackBar()

    LaunchedEffect(themeMode, a11ySubMode, a11ySunriseMinutes, a11ySunsetMinutes) {
        themer.refreshSolarTheme()
        while (themeMode == THEME_ACCESSIBILITY && a11ySubMode == SolarScheduleCalculator.SUBMODE_AUTO_SUN) {
            val waitMillis = SolarScheduleCalculator.millisUntilNextTransition(
                customSunriseMinutes = a11ySunriseMinutes,
                customSunsetMinutes = a11ySunsetMinutes
            )
            kotlinx.coroutines.delay(waitMillis)
            themer.refreshSolarTheme()
        }
    }

    AppTheme(
        darkTheme = theme,
        dynamicColor = dynamicColor,
        highContrast = highContrast,
        accessibleUi = effectiveAccessibleUi
    ) {
        val isAccessibleUi = ApkUpTheme.isAccessibleUi
        val useAccessibleBottomBar = isAccessibleUi || ApkUpTheme.isLargeFontScale
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background
        ) { padding ->
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = padding.calculateTopPadding())
            ) {
                val useNavigationRail = maxWidth >= 600.dp

                Row(modifier = Modifier.fillMaxSize()) {
                    if (useNavigationRail) {
                        ApkUpNavigationRail(
                            mainViewModel = mainViewModel,
                            updatesViewModel = updatesViewModel,
                            navController = navController
                        )
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .semantics { isTraversalGroup = true }
                        ) {
                            PullToRefreshBox(
                                isRefreshing = isRefreshing.value,
                                onRefresh = { mainViewModel.refresh(appsViewModel, updatesViewModel) },
                                state = pullToRefreshState,
                                modifier = Modifier.semantics {
                                    isTraversalGroup = true
                                    traversalIndex = 0f
                                },
                                indicator = {
                                    if (!isUpdatesScreen) {
                                        PullToRefreshDefaults.Indicator(
                                            modifier = Modifier.align(Alignment.TopCenter),
                                            isRefreshing = isRefreshing.value,
                                            state = pullToRefreshState
                                        )
                                    }
                                }
                            ) {
                                NavHost(navController, PaddingValues(0.dp), mainViewModel, appsViewModel, updatesViewModel, settingsViewModel)
                            }

                            BackHandler(enabled = currentDestinationRoute != null && currentDestinationRoute != Screen.Updates.route) {
                                mainViewModel.navigateTo(navController, Screen.Updates.route)
                            }

                            ApkUpSnackbarHost(
                                hostState = snackBarHostState,
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .semantics {
                                        isTraversalGroup = true
                                        traversalIndex = 1f
                                    }
                                    .let { mod ->
                                        if (!useNavigationRail && useAccessibleBottomBar) mod else mod.navigationBarsPadding()
                                    }
                                    .padding(
                                        bottom = when {
                                            useNavigationRail -> 20.dp
                                            useAccessibleBottomBar -> 14.dp
                                            else -> 94.dp
                                        },
                                        start = 20.dp,
                                        end = 20.dp
                                    )
                                    .widthIn(max = 460.dp)
                            )

                            if (!useNavigationRail && !useAccessibleBottomBar) {
                                FloatingCapsuleDock(
                                    mainViewModel = mainViewModel,
                                    updatesViewModel = updatesViewModel,
                                    navController = navController,
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .semantics {
                                            isTraversalGroup = true
                                            traversalIndex = 2f
                                        }
                                        .navigationBarsPadding()
                                        .padding(bottom = 12.dp, start = 20.dp, end = 20.dp)
                                        .fillMaxWidth()
                                        .widthIn(max = 420.dp)
                                        .heightIn(min = 68.dp)
                                )
                            }
                        }

                        if (!useNavigationRail && useAccessibleBottomBar) {
                            AccessibleDockedBottomBar(
                                mainViewModel = mainViewModel,
                                updatesViewModel = updatesViewModel,
                                navController = navController
                            )
                        }
                    }
                }
            }
        }

        val openSettingsErrorText = stringResource(R.string.permission_open_settings_failed)

        if (showOnboardingConsent) {
            val initial = remember { mainViewModel.getInitialSourceSelection() }
            OnboardingSourceConsentDialog(
                initialPlay = initial.usePlay,
                initialApkMirror = initial.useApkMirror,
                initialIzzy = initial.useIzzyOnDroid,
                initialGitHub = initial.useGitHub,
                initialGitLab = initial.useGitLab,
                initialAccessibleMode = effectiveAccessibleUi,
                initialStandardTheme = if (themeMode == THEME_ACCESSIBILITY) com.apkup.ui.theme.THEME_DARK else themeMode,
                initialA11ySubMode = a11ySubMode,
                onSelectAccessibleMode = { enabled, standardTheme ->
                    settingsViewModel.setA11yAccessibleUi(enabled)
                    settingsViewModel.setTheme(
                        if (enabled) THEME_ACCESSIBILITY else standardTheme
                    )
                },
                onSelectStandardTheme = { standardTheme ->
                    settingsViewModel.setA11yAccessibleUi(false)
                    settingsViewModel.setTheme(standardTheme)
                },
                onSelectA11ySubMode = { subMode ->
                    settingsViewModel.setA11yThemeSubMode(subMode)
                },
                onSettingsLaunchFailed = {
                    settingsViewModel.notifyTextSnack(
                        openSettingsErrorText,
                        SnackVisualType.ERROR
                    )
                },
                onConfirm = { play, apkMirror, izzy, gitHub, gitLab ->
                    mainViewModel.markInstallPermissionPromptSeen()
                    mainViewModel.confirmOnboardingConsent(
                        usePlay = play,
                        useApkMirror = apkMirror,
                        useIzzyOnDroid = izzy,
                        useGitHub = gitHub,
                        useGitLab = gitLab,
                        appsViewModel = appsViewModel,
                        updatesViewModel = updatesViewModel
                    )
                }
            )
        }

        if (showPermissionDialog && !showOnboardingConsent) {
            InstallPermissionDialog(
                onDismiss = {
                    updatesViewModel.dismissInstallPermissionDialog(clearPendingAction = true)
                },
                onOpenSettings = {
                    updatesViewModel.dismissInstallPermissionDialog(
                        clearPendingAction = false,
                        reopenOnReturnIfStillMissing = false
                    )
                    if (!SessionInstaller.openInstallPermissionSettings(context)) {
                        settingsViewModel.notifyTextSnack(
                            openSettingsErrorText,
                            SnackVisualType.ERROR
                        )
                    }
                },
                onOpenAppInfo = {
                    updatesViewModel.dismissInstallPermissionDialog(
                        clearPendingAction = false,
                        reopenOnReturnIfStillMissing = true
                    )
                    if (!SessionInstaller.openAppInfoSettings(context)) {
                        settingsViewModel.notifyTextSnack(
                            openSettingsErrorText,
                            SnackVisualType.ERROR
                        )
                    }
                }
            )
        }

        if (showChangelogSheet && !showOnboardingConsent) {
            ChangelogBottomSheet(
                onDismiss = {
                    mainViewModel.dismissChangelogSheet(currentVersionCode)
                    mainViewModel.checkSupportPrompt()
                },
                onOpenSupport = {
                    mainViewModel.dismissChangelogSheet(currentVersionCode)
                    showSupportCommunitySheet = true
                }
            )
        }

        if (showSupportPrompt && !showOnboardingConsent && !showChangelogSheet) {
            val openUrl = com.apkup.ui.component.rememberCustomTabOpener()
            SupportReminderDialog(
                onStarOnGitHub = {
                    mainViewModel.dismissSupportPrompt()
                    openUrl(SupportLinks.GITHUB)
                },
                onOpenSupportSheet = {
                    mainViewModel.dismissSupportPrompt()
                    showSupportCommunitySheet = true
                },
                onSnooze = {
                    mainViewModel.snoozeSupportPrompt()
                },
                onDismissPermanently = {
                    mainViewModel.dismissSupportPrompt()
                }
            )
        }

        if (showSupportCommunitySheet) {
            SupportCommunityBottomSheet(
                onDismiss = { showSupportCommunitySheet = false }
            )
        }

        val snackBar = koinInject<com.apkup.util.SnackBar>()
        val selfUpdateSnackScope = rememberCoroutineScope()
        val copiedDetailsMsg = stringResource(R.string.install_failure_copied_snack)
        if (!showPermissionDialog || selfUpdateState !is com.apkup.data.selfupdate.SelfUpdateState.Available) {
            SelfUpdateDialog(
                state = selfUpdateState,
                onDismiss = { mainViewModel.dismissSelfUpdate() },
                onConfirmUpdate = { info ->
                    val appCtx = context.applicationContext ?: context
                    mainViewModel.startSelfUpdate(
                        info = info,
                        context = appCtx,
                        onPermissionMissing = {
                            updatesViewModel.triggerInstallPermissionPrompt {
                                mainViewModel.startSelfUpdate(
                                    info = info,
                                    context = appCtx
                                )
                            }
                        }
                    )
                },
                onCopiedDetails = {
                    selfUpdateSnackScope.launch {
                        snackBar.emit(
                            com.apkup.data.snack.TextSnack(
                                copiedDetailsMsg,
                                visualType = com.apkup.data.snack.SnackVisualType.INFO
                            )
                        )
                    }
                },
                onRecoveryActionFailed = {
                    settingsViewModel.notifyTextSnack(
                        openSettingsErrorText,
                        SnackVisualType.ERROR
                    )
                },
                onOpenInstallerSettings = {
                    mainViewModel.navigateTo(navController, Screen.Settings.route)
                }
            )
        }

        val pendingDeepLinkAction by mainViewModel.pendingDeepLinkAction.collectAsStateWithLifecycle()
        if (!showOnboardingConsent) {
            pendingDeepLinkAction?.let { deepLinkAction ->
                DeepLinkActionSheetHost(
                    action = deepLinkAction,
                    appsViewModel = appsViewModel,
                    settingsViewModel = settingsViewModel,
                    onDismiss = { mainViewModel.dismissPendingDeepLink() }
                )
            }
        }
    }
}

@Composable
private fun OnboardingSourceConsentDialog(
    initialPlay: Boolean,
    initialApkMirror: Boolean,
    initialIzzy: Boolean,
    initialGitHub: Boolean,
    initialGitLab: Boolean,
    initialAccessibleMode: Boolean,
    initialStandardTheme: Int,
    initialA11ySubMode: Int,
    onSelectAccessibleMode: (Boolean, Int) -> Unit,
    onSelectStandardTheme: (Int) -> Unit,
    onSelectA11ySubMode: (Int) -> Unit,
    onSettingsLaunchFailed: () -> Unit = {},
    onConfirm: (Boolean, Boolean, Boolean, Boolean, Boolean) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var currentStep by rememberSaveable { mutableStateOf(0) }
    var useAccessibleMode by rememberSaveable { mutableStateOf(initialAccessibleMode) }
    var selectedStandardTheme by rememberSaveable { mutableStateOf(initialStandardTheme) }
    var selectedSubMode by rememberSaveable { mutableStateOf(initialA11ySubMode) }
    var usePlay by rememberSaveable { mutableStateOf(initialPlay) }
    var useApkMirror by rememberSaveable { mutableStateOf(initialApkMirror) }
    var useIzzy by rememberSaveable { mutableStateOf(initialIzzy) }
    var useGitHub by rememberSaveable { mutableStateOf(initialGitHub) }
    var useGitLab by rememberSaveable { mutableStateOf(initialGitLab) }

    fun readPermissionStates(): Pair<Boolean, Boolean> {
        val canInstall = runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
        val batteryIgnored = runCatching {
            val pm = context.getSystemService(android.content.Context.POWER_SERVICE) as? PowerManager
            pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        }.getOrDefault(false)
        return canInstall to batteryIgnored
    }

    var permStates by remember { mutableStateOf(readPermissionStates()) }
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permStates = readPermissionStates()
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    val notificationCoordinator = com.apkup.ui.component.rememberNotificationPermissionCoordinator(
        onPermanentlyDenied = { openSettings -> openSettings() },
        onSettingsLaunchFailed = onSettingsLaunchFailed
    )

    val stepTitle = when (currentStep) {
        0 -> stringResource(R.string.onboarding_step_design_title)
        1 -> stringResource(R.string.onboarding_step_sources_title)
        else -> stringResource(R.string.onboarding_step_permissions_title)
    }

    ApkUpAlertDialog(
        onDismissRequest = { /* Mandatory setup wizard before first package scan */ },
        paneTitle = stepTitle,
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        shape = RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            DialogTitle(
                text = stepTitle,
                stepIndicator = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.onboarding_step_indicator, currentStep + 1, 3),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            repeat(3) { idx ->
                                Box(
                                    modifier = Modifier
                                        .width(if (idx == currentStep) 22.dp else 10.dp)
                                        .height(6.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (idx <= currentStep) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.outlineVariant
                                        )
                                )
                            }
                        }
                    }
                }
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (currentStep) {
                    0 -> {
                        Text(
                            text = stringResource(R.string.onboarding_mode_title),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectableGroup(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OnboardingModeOptionRow(
                                title = stringResource(R.string.onboarding_mode_standard_title),
                                subtitle = stringResource(R.string.onboarding_mode_standard_desc),
                                selected = !useAccessibleMode,
                                onClick = {
                                    useAccessibleMode = false
                                    onSelectAccessibleMode(false, selectedStandardTheme)
                                }
                            )
                            OnboardingModeOptionRow(
                                title = stringResource(R.string.onboarding_mode_a11y_title),
                                subtitle = stringResource(R.string.onboarding_mode_a11y_desc),
                                selected = useAccessibleMode,
                                onClick = {
                                    useAccessibleMode = true
                                    onSelectAccessibleMode(true, selectedStandardTheme)
                                }
                            )
                        }
                        if (!useAccessibleMode) {
                            val standardThemes = listOf(
                                com.apkup.ui.theme.THEME_DARK to R.string.theme_dark,
                                com.apkup.ui.theme.THEME_LIGHT to R.string.theme_light,
                                com.apkup.ui.theme.THEME_SYSTEM to R.string.theme_system
                            )
                            OnboardingThemeChoiceGroup(
                                options = standardThemes,
                                selectedValue = selectedStandardTheme,
                                onSelect = { themeVal ->
                                    selectedStandardTheme = themeVal
                                    onSelectStandardTheme(themeVal)
                                }
                            )
                        } else {
                            val subModes = listOf(
                                SolarScheduleCalculator.SUBMODE_AUTO_SUN to R.string.a11y_submode_auto_sun,
                                SolarScheduleCalculator.SUBMODE_LIGHT_AAA to R.string.a11y_submode_light,
                                SolarScheduleCalculator.SUBMODE_DARK_AAA to R.string.a11y_submode_dark
                            )
                            OnboardingThemeChoiceGroup(
                                options = subModes,
                                selectedValue = selectedSubMode,
                                onSelect = { mode ->
                                    selectedSubMode = mode
                                    onSelectA11ySubMode(mode)
                                }
                            )
                        }
                    }

                    1 -> {
                        Text(
                            text = stringResource(R.string.onboarding_consent_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OnboardingSourceToggleRow(
                            iconRes = R.drawable.ic_play,
                            title = stringResource(R.string.source_play),
                            subtitle = stringResource(R.string.onboarding_consent_play_desc),
                            checked = usePlay,
                            onCheckedChange = { usePlay = it }
                        )
                        OnboardingSourceToggleRow(
                            iconRes = R.drawable.ic_apkmirror,
                            title = stringResource(R.string.source_apkmirror),
                            subtitle = stringResource(R.string.onboarding_consent_apkmirror_desc),
                            checked = useApkMirror,
                            onCheckedChange = { useApkMirror = it }
                        )
                        OnboardingSourceToggleRow(
                            iconRes = R.drawable.ic_izzy,
                            title = stringResource(R.string.source_izzyondroid),
                            subtitle = stringResource(R.string.onboarding_consent_fdroid_desc),
                            checked = useIzzy,
                            onCheckedChange = { useIzzy = it }
                        )
                        OnboardingSourceToggleRow(
                            iconRes = R.drawable.ic_github,
                            title = stringResource(R.string.source_github),
                            subtitle = stringResource(R.string.onboarding_consent_git_desc),
                            checked = useGitHub,
                            onCheckedChange = { useGitHub = it }
                        )
                        OnboardingSourceToggleRow(
                            iconRes = R.drawable.ic_gitlab,
                            title = stringResource(R.string.source_gitlab),
                            subtitle = stringResource(R.string.onboarding_consent_git_desc),
                            checked = useGitLab,
                            onCheckedChange = { useGitLab = it }
                        )
                    }

                    else -> {
                        val (canInstall, batteryIgnored) = permStates
                        val notifGranted = notificationCoordinator.isGranted
                        Text(
                            text = stringResource(R.string.onboarding_step_permissions_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OnboardingPermissionRow(
                            title = stringResource(R.string.onboarding_perm_install_title),
                            subtitle = stringResource(R.string.onboarding_perm_install_desc),
                            granted = canInstall,
                            onRequest = {
                                if (!SessionInstaller.openInstallPermissionSettings(context)) {
                                    onSettingsLaunchFailed()
                                }
                            }
                        )
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU && !canInstall) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.permission_install_restricted_settings_hint),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                    androidx.compose.material3.OutlinedButton(
                                        onClick = {
                                            if (!SessionInstaller.openAppInfoSettings(context)) {
                                                onSettingsLaunchFailed()
                                            }
                                        },
                                        shape = CircleShape,
                                        modifier = Modifier.heightIn(min = 40.dp)
                                    ) {
                                        Text(
                                            text = stringResource(R.string.permission_open_app_info_button),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                            OnboardingPermissionRow(
                                title = stringResource(R.string.onboarding_perm_notifications_title),
                                subtitle = stringResource(R.string.onboarding_perm_notifications_desc),
                                granted = notifGranted,
                                onRequest = { notificationCoordinator.requestPermission() }
                            )
                        }
                        OnboardingPermissionRow(
                            title = stringResource(R.string.onboarding_perm_battery_title),
                            subtitle = stringResource(R.string.onboarding_perm_battery_desc),
                            granted = batteryIgnored,
                            onRequest = {
                                if (!SessionInstaller.openBatteryOptimizationSettings(context)) {
                                    onSettingsLaunchFailed()
                                }
                            }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (currentStep > 0) {
                    androidx.compose.material3.OutlinedButton(
                        onClick = { currentStep -= 1 },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        shape = CircleShape
                    ) {
                        Text(text = stringResource(R.string.onboarding_back))
                    }
                }
                Button(
                    onClick = {
                        if (currentStep < 2) {
                            currentStep += 1
                        } else {
                            onConfirm(usePlay, useApkMirror, useIzzy, useGitHub, useGitLab)
                        }
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    shape = CircleShape
                ) {
                    Text(
                        text = stringResource(
                            if (currentStep < 2) R.string.onboarding_next else R.string.onboarding_consent_confirm
                        ),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    )
}

@Composable
private fun OnboardingPermissionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    onRequest: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (granted) {
                Surface(
                    shape = CircleShape,
                    color = ApkUpTheme.colors.successContainer
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = null,
                            tint = ApkUpTheme.colors.success,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = stringResource(R.string.onboarding_perm_granted),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = ApkUpTheme.colors.success
                        )
                    }
                }
            } else {
                androidx.compose.material3.FilledTonalButton(
                    onClick = onRequest,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.heightIn(min = 40.dp)
                ) {
                    Text(
                        text = stringResource(R.string.onboarding_perm_allow),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
internal fun <T> OnboardingThemeChoiceGroup(
    options: List<Pair<T, Int>>,
    selectedValue: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        options.forEach { (value, labelRes) ->
            val isChosen = selectedValue == value
            Surface(
                shape = CircleShape,
                color = if (isChosen) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(
                    width = if (isChosen) 1.5.dp else 1.dp,
                    color = if (isChosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(CircleShape)
                    .selectable(
                        selected = isChosen,
                        role = Role.RadioButton,
                        onClick = { onSelect(value) }
                    )
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(labelRes),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isChosen) FontWeight.Bold else FontWeight.Medium,
                        color = if (isChosen) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
private fun OnboardingModeOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .semantics {
                role = Role.RadioButton
                this.selected = selected
            }
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            RadioButton(
                selected = selected,
                onClick = null
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun OnboardingSourceToggleRow(
    iconRes: Int,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .toggleable(
                    value = checked,
                    role = Role.Switch,
                    onValueChange = onCheckedChange
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = checked,
                onCheckedChange = null
            )
        }
    }
}

internal fun shouldShowDefaultPullToRefreshIndicator(route: String?): Boolean = route != Screen.Updates.route

@Composable
fun handleSnackBar(): SnackbarHostState {
    val snackBarHostState = remember { SnackbarHostState() }
    koinInject<SnackBar>().flow().CollectAsEffect(Dispatchers.IO) {
        val result = snackBarHostState.showSnackbar(it)
        if (result == SnackbarResult.ActionPerformed) {
            (it as? TextSnack)?.onAction?.invoke()
        }
    }
    return snackBarHostState
}

@Composable
fun ApkUpSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier
) {
    SnackbarHost(
        hostState = hostState,
        modifier = modifier
    ) { snackbarData ->
        val showDismissAction = snackbarData.visuals.withDismissAction
        val actionLabel = snackbarData.visuals.actionLabel
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .semantics { liveRegion = LiveRegionMode.Polite },
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            shadowElevation = 10.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = 14.dp,
                        end = if (showDismissAction) 6.dp else 14.dp,
                        top = 12.dp,
                        bottom = if (!actionLabel.isNullOrBlank()) 6.dp else 12.dp
                    ),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val visualType = (snackbarData.visuals as? TextSnack)?.visualType ?: SnackVisualType.INFO
                    val extendedColors = ApkUpTheme.colors
                    val (badgeBg, badgeTint, badgeIcon) = when (visualType) {
                        SnackVisualType.SUCCESS -> Triple(
                            extendedColors.successContainer,
                            extendedColors.success,
                            Icons.Default.Check
                        )
                        SnackVisualType.WARNING -> Triple(
                            extendedColors.warningContainer,
                            extendedColors.warning,
                            Icons.Default.Warning
                        )
                        SnackVisualType.ERROR -> Triple(
                            MaterialTheme.colorScheme.errorContainer,
                            MaterialTheme.colorScheme.error,
                            Icons.Default.Warning
                        )
                        SnackVisualType.INFO -> Triple(
                            extendedColors.infoContainer,
                            extendedColors.info,
                            Icons.Default.Info
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(badgeBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = badgeIcon,
                            contentDescription = null,
                            tint = badgeTint,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Text(
                        text = snackbarData.visuals.message,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    if (showDismissAction) {
                        IconButton(
                            onClick = { snackbarData.dismiss() },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.a11y_close_action),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
                if (!actionLabel.isNullOrBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = if (showDismissAction) 8.dp else 0.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = { snackbarData.performAction() },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Text(
                                text = actionLabel,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun <T> Flow<T>.CollectAsEffect(
    context: CoroutineContext = Dispatchers.IO,
    block: suspend (T) -> Unit
) = LaunchedEffect(Unit) {
    onEach(block).flowOn(context).launchIn(this)
}

@Composable
fun IntentListener(
    mainViewModel: MainViewModel,
    updatesViewModel: UpdatesViewModel,
    navController: NavController,
    appsViewModel: AppsViewModel? = null
) {
    val activity = LocalActivity.current as? ComponentActivity ?: return
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val listener = Consumer<Intent> {
            mainViewModel.processIntent(it, updatesViewModel, navController, context, appsViewModel)
        }
        activity.addOnNewIntentListener(listener)
        onDispose { activity.removeOnNewIntentListener(listener) }
    }
}

@Composable
fun CheckNotificationIntent(
    mainViewModel: MainViewModel,
    updatesViewModel: UpdatesViewModel,
    navController: NavController,
    appsViewModel: AppsViewModel? = null
) {
    val activity = LocalActivity.current as? ComponentActivity ?: return
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        mainViewModel.processIntent(activity.intent, updatesViewModel, navController, context, appsViewModel)
    }
}

internal fun handlePackageChangeAction(
    action: String,
    packageName: String,
    isReplacing: Boolean,
    onInvalidateIconCache: (String) -> Unit,
    onPackageUninstalled: (String) -> Unit,
    onPackageExternallyUpdated: (String) -> Unit,
    onRefreshApps: () -> Unit
) {
    when (action) {
        Intent.ACTION_PACKAGE_REMOVED -> {
            if (isReplacing) return
            onInvalidateIconCache(packageName)
            onPackageUninstalled(packageName)
            onRefreshApps()
        }
        Intent.ACTION_PACKAGE_REPLACED -> {
            onInvalidateIconCache(packageName)
            onPackageExternallyUpdated(packageName)
            onRefreshApps()
        }
        Intent.ACTION_PACKAGE_ADDED -> {
            if (!isReplacing) {
                onRefreshApps()
            }
        }
    }
}

@Composable
private fun PackageChangeListener(
    appsViewModel: AppsViewModel,
    updatesViewModel: UpdatesViewModel
) {
    val context = LocalContext.current
    DisposableEffect(context) {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(ctx: android.content.Context?, intent: Intent?) {
                val action = intent?.action ?: return
                val pkg = intent.data?.schemeSpecificPart?.trim().orEmpty()
                if (pkg.isEmpty()) return
                val isReplacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
                handlePackageChangeAction(
                    action = action,
                    packageName = pkg,
                    isReplacing = isReplacing,
                    onInvalidateIconCache = { com.apkup.util.invalidateAppIconCache(context, it) },
                    onPackageUninstalled = { updatesViewModel.onPackageUninstalled(it) },
                    onPackageExternallyUpdated = { updatesViewModel.onPackageExternallyUpdated(it) },
                    onRefreshApps = { appsViewModel.refresh(false) }
                )
            }
        }
        val filter = android.content.IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        androidx.core.content.ContextCompat.registerReceiver(
            context,
            receiver,
            filter,
            androidx.core.content.ContextCompat.RECEIVER_EXPORTED
        )
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }
}

@Composable
fun AccessibleDockedBottomBar(
    mainViewModel: MainViewModel,
    updatesViewModel: UpdatesViewModel,
    navController: NavController,
    modifier: Modifier = Modifier
) {
    val badges = koinInject<Badger>().flow().collectAsStateWithLifecycle().value
    val updatesState = updatesViewModel.state().collectAsStateWithLifecycle().value
    val isChecking = updatesState.isChecking
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val haptics = LocalHapticFeedback.current
    val extendedColors = ApkUpTheme.colors

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
        ) {
            HorizontalDivider(
                thickness = 1.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp)
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                mainViewModel.screens.forEach { screen ->
                    val selected = currentRoute == screen.route
                    val badge = if (screen == Screen.Apps) "" else badges[screen.route].orEmpty()
                    val isLiveChecking = screen == Screen.Updates && isChecking
                    Surface(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            mainViewModel.navigateTo(navController, screen.route)
                        },
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(
                            width = 1.5.dp,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 64.dp)
                            .semantics {
                                role = Role.Tab
                                this.selected = selected
                            }
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = if (selected) screen.iconSelected else screen.icon,
                                    contentDescription = null,
                                    tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(24.dp)
                                )
                                if (badge.isNotEmpty()) {
                                    val isWarning = badge == "!"
                                    val displayText = if (isWarning) "!" else formatCapsuleBadge(badge)
                                    val badgeDesc = if (isWarning) {
                                        stringResource(R.string.a11y_nav_badge_attention)
                                    } else {
                                        stringResource(R.string.a11y_nav_badge_count, displayText)
                                    }
                                    Badge(
                                        containerColor = if (isWarning) extendedColors.warning else MaterialTheme.colorScheme.error,
                                        contentColor = if (isWarning) extendedColors.onWarning else MaterialTheme.colorScheme.onError,
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = 24.dp, minHeight = 24.dp)
                                            .clearAndSetSemantics { contentDescription = badgeDesc }
                                    ) {
                                        Text(
                                            text = displayText,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold
                                            ),
                                            modifier = Modifier.padding(horizontal = 4.dp)
                                        )
                                    }
                                } else if (isLiveChecking) {
                                    val checkingUpdatesCd = stringResource(R.string.a11y_nav_checking_updates)
                                    CircularProgressIndicator(
                                        modifier = Modifier
                                            .size(14.dp)
                                            .clearAndSetSemantics {
                                                contentDescription = checkingUpdatesCd
                                                progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                                            },
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = stringResource(screen.resourceId),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                softWrap = true,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FloatingCapsuleDock(
    mainViewModel: MainViewModel,
    updatesViewModel: UpdatesViewModel,
    navController: NavController,
    modifier: Modifier = Modifier
) {
    val badges = koinInject<Badger>().flow().collectAsStateWithLifecycle().value
    val updatesState = updatesViewModel.state().collectAsStateWithLifecycle().value
    val isChecking = updatesState.isChecking
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    Surface(
        modifier = modifier.heightIn(min = 68.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 4.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            mainViewModel.screens.forEach { screen ->
                val selected = currentRoute == screen.route
                val isLiveChecking = screen == Screen.Updates && isChecking
                CapsuleDockItem(
                    screen = screen,
                    selected = selected,
                    badge = if (screen == Screen.Apps) "" else badges[screen.route].orEmpty(),
                    isLoadingUpdates = isLiveChecking,
                    onClick = { mainViewModel.navigateTo(navController, screen.route) },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 60.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApkUpNavigationRail(
    mainViewModel: MainViewModel,
    updatesViewModel: UpdatesViewModel,
    navController: NavController,
    modifier: Modifier = Modifier
) {
    val badges = koinInject<Badger>().flow().collectAsStateWithLifecycle().value
    val updatesState = updatesViewModel.state().collectAsStateWithLifecycle().value
    val isChecking = updatesState.isChecking
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val haptics = LocalHapticFeedback.current
    val extendedColors = ApkUpTheme.colors

    NavigationRail(
        modifier = modifier
            .fillMaxHeight()
            .navigationBarsPadding(),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Spacer(modifier = Modifier.height(12.dp))
        mainViewModel.screens.forEach { screen ->
            val selected = currentRoute == screen.route
            val badge = if (screen == Screen.Apps) "" else badges[screen.route].orEmpty()
            val isLiveChecking = screen == Screen.Updates && isChecking
            NavigationRailItem(
                selected = selected,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    mainViewModel.navigateTo(navController, screen.route)
                },
                colors = NavigationRailItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    selectedTextColor = MaterialTheme.colorScheme.onSurface,
                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                icon = {
                    val isReducedMotion = ApkUpTheme.isReducedMotion
                    val iconScale = remember { Animatable(1f) }
                    LaunchedEffect(selected) {
                        if (selected && !isReducedMotion) {
                            iconScale.snapTo(0.84f)
                            iconScale.animateTo(
                                targetValue = 1f,
                                animationSpec = spring(dampingRatio = 0.45f, stiffness = 560f)
                            )
                        }
                    }
                    NavigationBadgeBox(
                        badge = badge,
                        isLoadingUpdates = isLiveChecking,
                        warningContainer = extendedColors.warning,
                        onWarning = extendedColors.onWarning
                    ) {
                        Icon(
                            imageVector = if (selected) screen.iconSelected else screen.icon,
                            contentDescription = null,
                            modifier = Modifier
                                .size(24.dp)
                                .graphicsLayer {
                                    scaleX = iconScale.value
                                    scaleY = iconScale.value
                                }
                        )
                    }
                },
                label = {
                    Text(
                        text = stringResource(screen.resourceId),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 2,
                        softWrap = true,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
            )
        }
    }
}

@Composable
private fun NavigationBadgeBox(
    badge: String,
    isLoadingUpdates: Boolean,
    warningContainer: Color,
    onWarning: Color,
    content: @Composable () -> Unit
) {
    BadgedBox(
        badge = {
            if (badge.isNotEmpty()) {
                val isWarning = badge == "!"
                val displayText = if (isWarning) "!" else formatCapsuleBadge(badge)
                val isReducedMotion = ApkUpTheme.isReducedMotion
                val isAccessibleUi = ApkUpTheme.isAccessibleUi
                val badgeDesc = if (isWarning) {
                    stringResource(R.string.a11y_nav_badge_attention)
                } else {
                    stringResource(R.string.a11y_nav_badge_count, displayText)
                }
                Badge(
                    containerColor = if (isWarning) warningContainer else MaterialTheme.colorScheme.error,
                    contentColor = if (isWarning) onWarning else MaterialTheme.colorScheme.onError,
                    modifier = if (isAccessibleUi) {
                        Modifier
                            .defaultMinSize(minWidth = 22.dp, minHeight = 22.dp)
                            .clearAndSetSemantics { contentDescription = badgeDesc }
                    } else {
                        Modifier.clearAndSetSemantics { contentDescription = badgeDesc }
                    }
                ) {
                    AnimatedContent(
                        targetState = displayText,
                        transitionSpec = {
                            if (isReducedMotion) {
                                fadeIn(tween(80)) togetherWith fadeOut(tween(80))
                            } else {
                                val prevNum = initialState.trimEnd('+').toIntOrNull()
                                val nextNum = targetState.trimEnd('+').toIntOrNull()
                                val goingUp = prevNum == null || nextNum == null || nextNum >= prevNum
                                (slideInVertically(tween(220)) { if (goingUp) it else -it } + fadeIn(tween(180))) togetherWith
                                    (slideOutVertically(tween(220)) { if (goingUp) -it else it } + fadeOut(tween(140)))
                            }
                        },
                        label = "BadgeOdometer"
                    ) { target ->
                        Text(
                            text = target,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = if (isAccessibleUi) 12.sp else if (isWarning) 11.sp else 10.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            modifier = if (isAccessibleUi) Modifier.padding(horizontal = 3.dp) else Modifier
                        )
                    }
                }
            } else if (isLoadingUpdates) {
                val checkingUpdatesCd = stringResource(R.string.a11y_nav_checking_updates)
                CircularProgressIndicator(
                    modifier = Modifier
                        .size(10.dp)
                        .clearAndSetSemantics {
                            contentDescription = checkingUpdatesCd
                            progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                        },
                    strokeWidth = 1.5.dp,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    ) {
        content()
    }
}

internal fun formatCapsuleBadge(badge: String): String {
    val count = badge.toIntOrNull()
    return if (count != null && count > 99) "99+" else badge
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CapsuleDockItem(
    screen: Screen,
    selected: Boolean,
    badge: String,
    isLoadingUpdates: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    val motion = ApkUpTheme.motion
    val extendedColors = ApkUpTheme.colors
    val indicatorColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        animationSpec = motion.defaultEffectsSpec(),
        label = "CapsuleIndicatorColor"
    )
    val indicatorWidth by animateDpAsState(
        targetValue = if (selected) 64.dp else 32.dp,
        animationSpec = motion.fastSpatialSpec(),
        label = "CapsuleIndicatorWidth"
    )
    val iconColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = motion.defaultEffectsSpec(),
        label = "CapsuleIconColor"
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = motion.defaultEffectsSpec(),
        label = "CapsuleTextColor"
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .heightIn(min = 60.dp)
            .clip(CircleShape)
            .semantics {
                role = Role.Tab
                this.selected = selected
            }
            .clickable {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(vertical = 4.dp)
    ) {
        Box(
            modifier = Modifier
                .height(34.dp)
                .widthIn(min = 64.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .height(34.dp)
                    .width(indicatorWidth)
                    .clip(CircleShape)
                    .background(indicatorColor)
            )
            val isReducedMotion = ApkUpTheme.isReducedMotion
            val iconScale = remember { Animatable(1f) }
            LaunchedEffect(selected) {
                if (selected && !isReducedMotion) {
                    iconScale.snapTo(0.84f)
                    iconScale.animateTo(
                        targetValue = 1f,
                        animationSpec = spring(dampingRatio = 0.45f, stiffness = 560f)
                    )
                }
            }
            NavigationBadgeBox(
                badge = badge,
                isLoadingUpdates = isLoadingUpdates,
                warningContainer = extendedColors.warning,
                onWarning = extendedColors.onWarning
            ) {
                Icon(
                    imageVector = if (selected) screen.iconSelected else screen.icon,
                    contentDescription = null,
                    modifier = Modifier
                        .size(24.dp)
                        .graphicsLayer {
                            scaleX = iconScale.value
                            scaleY = iconScale.value
                        },
                    tint = iconColor
                )
            }
        }

        Text(
            text = stringResource(screen.resourceId),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = textColor,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(top = 3.dp)
        )
    }
}

@Composable
fun NavHost(
    navController: NavHostController,
    padding: PaddingValues,
    mainViewModel: MainViewModel,
    appsViewModel: AppsViewModel,
    updatesViewModel: UpdatesViewModel,
    settingsViewModel: SettingsViewModel
) {
    val transitionSpec = ApkUpTheme.motion.fastEffectsSpec<Float>()
    NavHost(
        navController = navController,
        startDestination = Screen.Updates.route,
        modifier = Modifier.padding(padding),
        enterTransition = { fadeIn(animationSpec = transitionSpec) },
        exitTransition = { fadeOut(animationSpec = transitionSpec) },
        popEnterTransition = { fadeIn(animationSpec = transitionSpec) },
        popExitTransition = { fadeOut(animationSpec = transitionSpec) }
    ) {
    composable(Screen.Apps.route) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .apkUpPaneTitle(stringResource(R.string.tab_apps))
        ) {
            AppsScreen(
                viewModel = appsViewModel,
                updatesViewModel = updatesViewModel,
                settingsViewModel = settingsViewModel,
                onOpenSettings = { mainViewModel.navigateTo(navController, Screen.Settings.route) }
            )
        }
    }
    composable(Screen.Updates.route) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .apkUpPaneTitle(stringResource(R.string.tab_updates))
        ) {
            UpdatesScreen(
                viewModel = updatesViewModel,
                appsViewModel = appsViewModel,
                settingsViewModel = settingsViewModel,
                onOpenSettings = { mainViewModel.navigateTo(navController, Screen.Settings.route) }
            )
        }
    }
    composable(Screen.Settings.route) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .apkUpPaneTitle(stringResource(R.string.tab_settings))
        ) {
            SettingsScreen(settingsViewModel, appsViewModel, updatesViewModel, mainViewModel)
        }
    }
    }
}

internal fun shouldShowSettingsWarningBadge(
    isBatteryIgnoring: Boolean,
    notificationBlockState: SessionInstaller.NotificationBlockState,
    hasInstallPermission: Boolean,
    shizukuIssue: Boolean,
    rootIssue: Boolean
): Boolean =
    !isBatteryIgnoring ||
        notificationBlockState != SessionInstaller.NotificationBlockState.ALLOWED ||
        !hasInstallPermission ||
        shizukuIssue ||
        rootIssue
