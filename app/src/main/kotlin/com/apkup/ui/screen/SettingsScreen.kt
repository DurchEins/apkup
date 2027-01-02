package com.apkup.ui.screen

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import java.io.File
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Search
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import com.apkup.ui.component.RestrictedSettingsHelperCard
import com.apkup.util.UsageStatsPermissionHelper
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.ButtonDefaults
import com.apkup.util.Badger
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import com.apkup.ui.component.rememberExpandedModalSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Alignment.Companion.CenterHorizontally
import androidx.compose.ui.Alignment.Companion.CenterVertically
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.os.PowerManager
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.math.roundToInt
import com.apkup.BuildConfig
import com.apkup.appfunctions.AgentServiceComponentController
import com.apkup.data.fdroid.FDroidRepoConfig
import com.apkup.data.fdroid.FDroidRepoError
import com.apkup.data.fdroid.FDroidRepoValidationException
import com.apkup.data.obtainium.ObtainiumImportPreview
import com.apkup.data.ui.AppsUiState
import com.apkup.R
import com.apkup.ui.component.StatusAnnouncementRegion
import com.apkup.ui.theme.ApkUpTheme
import com.apkup.ui.theme.THEME_ACCESSIBILITY
import com.apkup.data.selfupdate.SelfUpdateState
import com.apkup.data.snack.TextSnack
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AutomationPreset
import com.apkup.data.ui.BackgroundCheckInterval
import com.apkup.data.ui.IgnoredVersionEntry
import com.apkup.data.ui.ShizukuSetupStatus
import com.apkup.data.ui.AutoUpdateDeferMode
import com.apkup.data.ui.SilentInstallMethod
import com.apkup.data.ui.UpdateWindowEvaluator
import com.apkup.data.ui.UpdateWindowMode
import com.apkup.data.ui.detectAutomationPreset
import com.apkup.data.ui.resolveCurrentInstallMethod
import com.apkup.data.ui.resolveSilentInstallMethod
import com.apkup.ui.component.ApkUpActionSurface
import com.apkup.ui.component.ApkUpAdaptiveSingleChoiceSelector
import com.apkup.ui.component.ApkUpAlertDialog
import com.apkup.ui.component.ApkUpModalBottomSheet
import com.apkup.ui.component.DialogTitle
import com.apkup.ui.component.expandableTriggerSemantics
import com.apkup.ui.component.ModalSheetHeader
import com.apkup.ui.component.ApkUpSearchField
import com.apkup.ui.component.ApkUpValidatedOutlinedTextField
import com.apkup.ui.component.LoadingImageApp
import com.apkup.ui.component.semanticsError
import com.apkup.ui.component.SegmentedButtonSetting
import com.apkup.ui.component.SettingsSection
import com.apkup.ui.component.SwitchSetting
import com.apkup.ui.component.SplitSwitchSetting
import com.apkup.ui.component.NavigationSettingItem
import com.apkup.util.AppJournal
import com.apkup.util.AppLocaleManager
import com.apkup.util.DownloadStorageManager
import com.apkup.util.SessionInstaller
import com.apkup.util.SnackBar
import com.apkup.util.SolarScheduleCalculator
import com.apkup.util.openSafeHttpsUri
import com.apkup.viewmodel.AppsViewModel
import com.apkup.viewmodel.MainViewModel
import com.apkup.viewmodel.SettingsViewModel
import com.apkup.viewmodel.TokenValidationResult
import com.apkup.viewmodel.UpdatesViewModel
import com.apkup.ui.component.ChangelogBottomSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel


@Composable
fun SettingsScreen(
	viewModel: SettingsViewModel = koinViewModel(),
	appsViewModel: AppsViewModel = koinViewModel(),
	updatesViewModel: UpdatesViewModel = koinViewModel(),
	mainViewModel: MainViewModel = koinViewModel()
) = Column(
	modifier = Modifier
		.fillMaxSize()
		.background(MaterialTheme.colorScheme.background)
) {
	SettingsTopBar()
	Settings(viewModel, appsViewModel, updatesViewModel, mainViewModel)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun Settings(
	viewModel: SettingsViewModel,
	appsViewModel: AppsViewModel,
	updatesViewModel: UpdatesViewModel,
	mainViewModel: MainViewModel,
	handler: UriHandler = LocalUriHandler.current
) {
	val context = LocalContext.current
	val haptic = LocalHapticFeedback.current
	val snackBar: SnackBar = koinInject()
	val lifecycleOwner = LocalLifecycleOwner.current
	val coroutineScope = rememberCoroutineScope()
	val listState = rememberLazyListState()
	val density = LocalDensity.current
	var highlightPermissions by remember { mutableStateOf(false) }
	var configRefreshKey by remember { mutableIntStateOf(0) }
	var hasInstallPermission by remember {
		mutableStateOf(context.packageManager.canRequestPackageInstalls())
	}

	DisposableEffect(lifecycleOwner) {
		val observer = LifecycleEventObserver { _, event ->
			if (event == Lifecycle.Event.ON_RESUME) {
				hasInstallPermission = context.packageManager.canRequestPackageInstalls()
				viewModel.refreshIgnoredVersions()
				viewModel.refreshIgnoredApps()
				viewModel.refreshShizukuStatus()
				if (viewModel.getUseRootInstaller()) {
					viewModel.refreshRootStatus()
				}
				configRefreshKey++
			}
		}
		lifecycleOwner.lifecycle.addObserver(observer)
		onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
	}
	val ignoredVersions = viewModel.ignoredVersions().collectAsStateWithLifecycle().value
	val ignoredApps = viewModel.ignoredApps().collectAsStateWithLifecycle().value
	val shizukuEnabled = viewModel.shizukuEnabled().collectAsStateWithLifecycle().value
	val rootEnabled = viewModel.rootEnabled().collectAsStateWithLifecycle().value
	val rootAvailable = viewModel.rootAvailable().collectAsStateWithLifecycle().value
	val customDownloadFolderUri = viewModel.customDownloadFolderUri().collectAsStateWithLifecycle().value
	val shizukuStatus = viewModel.shizukuSetupStatus().collectAsStateWithLifecycle().value
	val showShizukuSheet = viewModel.showShizukuSetupSheet().collectAsStateWithLifecycle().value
	val fdroidRepos = viewModel.fdroidReposFlow.collectAsStateWithLifecycle().value
	val sourcePriorityOrder = viewModel.sourcePriorityOrderFlow.collectAsStateWithLifecycle().value
	val showSystemAppsLive by viewModel.showSystemAppsFlow.collectAsStateWithLifecycle()
	val githubTokenLive = viewModel.githubTokenFlow.collectAsStateWithLifecycle().value
	val gitlabTokenLive = viewModel.gitlabTokenFlow.collectAsStateWithLifecycle().value
	val codebergTokenLive = viewModel.codebergTokenFlow.collectAsStateWithLifecycle().value
	val agentAutomationMasterEnabled = viewModel.agentAutomationMasterEnabledFlow.collectAsStateWithLifecycle().value
	val broadcastAutomationEnabled = viewModel.broadcastAutomationEnabledFlow.collectAsStateWithLifecycle().value
	val agentAutomationReadCheckEnabled = viewModel.agentAutomationReadCheckEnabledFlow.collectAsStateWithLifecycle().value
	val agentAutomationInteractiveAskEnabled = viewModel.agentAutomationInteractiveAskEnabledFlow.collectAsStateWithLifecycle().value
	val agentAutomationInstallOnCommandEnabled = viewModel.agentAutomationInstallOnCommandEnabledFlow.collectAsStateWithLifecycle().value
	val healthEntries by com.apkup.util.SourceHealthTracker.entriesFlow.collectAsStateWithLifecycle()
	var showIgnoredAppsAndVersionsSheet by remember { mutableStateOf(false) }
	var showChangelogSheet by remember { mutableStateOf(false) }
	var showApkMirrorSheet by remember { mutableStateOf(false) }
	var showPlaySettingsSheet by remember { mutableStateOf(false) }
	var showFDroidReposSheet by remember { mutableStateOf(false) }
	var showLanguageSheet by rememberSaveable { mutableStateOf(false) }
	var showSourcePriorityHealthSheet by remember { mutableStateOf(false) }
	var showPreReleaseSheet by remember { mutableStateOf(false) }
	var showUpdateWindowSheet by remember { mutableStateOf(false) }
	var showAutomationSheet by remember { mutableStateOf(false) }
	var automationTabIndex by rememberSaveable { mutableIntStateOf(0) }
	var returnToAutomationSheet by rememberSaveable { mutableStateOf(false) }
	var rollbackStats by remember { mutableStateOf(0 to 0L) }
	var showSupportCommunitySheet by rememberSaveable { mutableStateOf(false) }
	var showStarredImportSheet by rememberSaveable { mutableStateOf(false) }
	var showBackupImportSheet by rememberSaveable { mutableStateOf(false) }
	var showAgentAutomationSheet by rememberSaveable { mutableStateOf(false) }
	var backupHubTabIndex by rememberSaveable { mutableIntStateOf(0) }
	var returnToBackupHubSheet by rememberSaveable { mutableStateOf(false) }
	LaunchedEffect(configRefreshKey, showBackupImportSheet) {
		rollbackStats = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
			viewModel.getRollbackBackupStats()
		}
	}
	var showGitHubTokenDialog by remember { mutableStateOf(false) }
	var showGitLabTokenDialog by remember { mutableStateOf(false) }
	var showCodebergTokenDialog by remember { mutableStateOf(false) }
	var showRootSetupSheet by rememberSaveable { mutableStateOf(false) }
	val openCustomTab = com.apkup.ui.component.rememberCustomTabOpener()
	var obtainiumImportPreview by remember { mutableStateOf<ObtainiumImportPreview?>(null) }
	var isAdvancedExpanded by rememberSaveable { mutableStateOf(false) }
	val isAccessibleUi = ApkUpTheme.isAccessibleUi
	LaunchedEffect(isAccessibleUi) {
		if (isAccessibleUi) {
			isAdvancedExpanded = true
		}
	}
	var includeLogcatInDiagnostics by rememberSaveable { mutableStateOf(false) }
	var isSharingDiagnosticLog by remember { mutableStateOf(false) }

	var exportSuccessWaveTick by remember { mutableIntStateOf(0) }

	val exportBackupLauncher = rememberLauncherForActivityResult(
		ActivityResultContracts.CreateDocument("application/json")
	) { uri ->
		if (uri != null) {
			returnToBackupHubSheet = false
			coroutineScope.launch(Dispatchers.IO) {
				val success = runCatching {
					val json = viewModel.exportBackupJson()
					context.contentResolver.openOutputStream(uri, "wt")?.use { stream ->
						stream.write(json.toByteArray(Charsets.UTF_8))
						stream.flush()
					} ?: throw IllegalStateException("Unable to open output stream")
				}.isSuccess
				withContext(Dispatchers.Main) {
					viewModel.notifyBackupExported(success)
					if (success) exportSuccessWaveTick++
				}
			}
		} else if (returnToBackupHubSheet) {
			returnToBackupHubSheet = false
			showBackupImportSheet = true
		}
	}

	val exportObtainiumLauncher = rememberLauncherForActivityResult(
		ActivityResultContracts.CreateDocument("application/json")
	) { uri ->
		if (uri != null) {
			returnToBackupHubSheet = false
			coroutineScope.launch(Dispatchers.IO) {
				val success = runCatching {
					val appNames = (appsViewModel.state().value as? AppsUiState.Success)
						?.apps?.associate { it.packageName to it.name }.orEmpty()
					val json = viewModel.exportObtainiumJson(appNames)
					context.contentResolver.openOutputStream(uri, "wt")?.use { stream ->
						stream.write(json.toByteArray(Charsets.UTF_8))
						stream.flush()
					} ?: throw IllegalStateException("Unable to open output stream")
				}.isSuccess
				withContext(Dispatchers.Main) {
					viewModel.notifyObtainiumExported(success)
					if (success) exportSuccessWaveTick++
				}
			}
		} else if (returnToBackupHubSheet) {
			returnToBackupHubSheet = false
			showBackupImportSheet = true
		}
	}

	val exportDiagnosticLogLauncher = rememberLauncherForActivityResult(
		ActivityResultContracts.CreateDocument("text/plain")
	) { uri ->
		if (uri != null) {
			coroutineScope.launch(Dispatchers.IO) {
				val success = runCatching {
					val report = viewModel.buildDiagnosticLogReport(includeLogcat = includeLogcatInDiagnostics)
					context.contentResolver.openOutputStream(uri, "wt")?.use { stream ->
						stream.write(report.toByteArray(Charsets.UTF_8))
						stream.flush()
					} ?: throw IllegalStateException("Unable to open output stream")
				}.isSuccess
				withContext(Dispatchers.Main) {
					viewModel.notifyDiagnosticLogExported(success)
				}
			}
		}
	}

	val downloadFolderPermissionErrorText = stringResource(R.string.settings_apk_download_folder_permission_error)
	val pickDownloadFolderLauncher = rememberLauncherForActivityResult(
		PersistableOpenDocumentTreeContract()
	) { uri ->
		if (uri != null) {
			val takeResult = runCatching {
				context.contentResolver.takePersistableUriPermission(
					uri,
					Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
				)
			}
			val uriString = uri.toString()
			if (takeResult.isSuccess && DownloadStorageManager.hasPersistedSafWritePermission(context, uriString)) {
				val previousUri = viewModel.getCustomDownloadFolderUri()
				if (previousUri.isNotBlank() && previousUri != uriString) {
					DownloadStorageManager.releasePersistedSafPermission(context, previousUri)
				}
				viewModel.setCustomDownloadFolderUri(uriString)
				configRefreshKey++
			} else {
				viewModel.notifyTextSnack(
					downloadFolderPermissionErrorText,
					com.apkup.data.snack.SnackVisualType.ERROR
				)
			}
		}
	}

	var pendingBackupDiff by remember { mutableStateOf<Pair<String, com.apkup.viewmodel.SettingsViewModel.BackupDiffPreview>?>(null) }
	var backupMergeMode by rememberSaveable { mutableStateOf(true) }
	var pendingAppWatcherPreview by remember { mutableStateOf<com.apkup.util.AppWatcherImportSummary?>(null) }

	val executeBackupImport: (String, Boolean) -> Unit = { rawJson, merge ->
		viewModel.runImportAsync(
			onFinished = {
				configRefreshKey++
				appsViewModel.refresh(false)
				updatesViewModel.syncIgnoredFromPrefs()
			}
		) {
			val imported = viewModel.importBackupJson(rawJson, mergeMode = merge)
			if (imported) {
				AgentServiceComponentController.syncServiceEnabled(context, false)
				AgentServiceComponentController.syncAutomationReceiverEnabled(context, false)
			}
		}
	}

	val importBackupLauncher = rememberLauncherForActivityResult(
		ActivityResultContracts.OpenDocument()
	) { uri ->
		if (uri != null) {
			val fallbackInstalledPkgs = (appsViewModel.state().value as? AppsUiState.Success)?.apps
				?.filterNot { it.isWatchedOnly }
				?.mapTo(HashSet()) { it.packageName }
				.orEmpty()
			coroutineScope.launch(Dispatchers.IO) {
				val rawJson = readUtf8FromSafUri(context, uri)
				if (rawJson.isNullOrBlank()) {
					withContext(Dispatchers.Main) {
						viewModel.notifyBackupExported(false)
						if (returnToBackupHubSheet) {
							returnToBackupHubSheet = false
							showBackupImportSheet = true
						}
					}
					return@launch
				}
				val installedPkgs = runCatching {
					context.packageManager.getInstalledPackages(android.content.pm.PackageManager.MATCH_ALL)
						.mapTo(HashSet()) { it.packageName }
				}.getOrElse { emptySet() }
				val effectiveInstalledPkgs = if (installedPkgs.isNotEmpty()) installedPkgs else fallbackInstalledPkgs
				val previewResult = viewModel.classifyAndPreviewImportJson(rawJson, effectiveInstalledPkgs)
				withContext(Dispatchers.Main) {
					when (previewResult) {
						is com.apkup.viewmodel.SettingsImportPreview.Obtainium -> {
							obtainiumImportPreview = previewResult.preview
						}
						com.apkup.viewmodel.SettingsImportPreview.ObtainiumInvalid -> {
							returnToBackupHubSheet = false
							viewModel.notifyObtainiumImportInvalid()
						}
						is com.apkup.viewmodel.SettingsImportPreview.AppWatcher -> {
							pendingAppWatcherPreview = previewResult.summary
						}
						com.apkup.viewmodel.SettingsImportPreview.AppWatcherInvalid -> {
							returnToBackupHubSheet = false
							viewModel.runImportAsync(
								onFinished = {
									configRefreshKey++
									appsViewModel.refresh(false)
									updatesViewModel.refresh(false)
								}
							) {
								viewModel.importAppWatcherJson(rawJson, installedPkgs)
							}
						}
						is com.apkup.viewmodel.SettingsImportPreview.ApkUpBackup -> {
							backupMergeMode = true
							pendingBackupDiff = previewResult.rawJson to previewResult.diff
						}
						is com.apkup.viewmodel.SettingsImportPreview.RawFallback -> {
							returnToBackupHubSheet = false
							executeBackupImport(previewResult.rawJson, false)
						}
					}
				}
			}
		} else if (returnToBackupHubSheet) {
			returnToBackupHubSheet = false
			showBackupImportSheet = true
		}
	}

	SettingsBackupPreviewDialogs(
		pendingAppWatcherPreview = pendingAppWatcherPreview,
		onDismissAppWatcher = {
			pendingAppWatcherPreview = null
			if (returnToBackupHubSheet) {
				returnToBackupHubSheet = false
				showBackupImportSheet = true
			}
		},
		onConfirmAppWatcher = { awSummary ->
			pendingAppWatcherPreview = null
			returnToBackupHubSheet = false
			viewModel.runImportAsync(
				onFinished = {
					configRefreshKey++
					appsViewModel.refresh(false)
					updatesViewModel.refresh(false)
				}
			) {
				viewModel.applyAppWatcherImport(awSummary)
			}
		},
		pendingBackupDiff = pendingBackupDiff,
		backupMergeMode = backupMergeMode,
		onBackupMergeModeChange = { backupMergeMode = it },
		onDismissBackupDiff = {
			pendingBackupDiff = null
			if (returnToBackupHubSheet) {
				returnToBackupHubSheet = false
				showBackupImportSheet = true
			}
		},
		onConfirmBackupDiff = { rawJson, merge ->
			pendingBackupDiff = null
			returnToBackupHubSheet = false
			executeBackupImport(rawJson, merge)
		}
	)

	var overscrollOffset by remember { mutableFloatStateOf(0f) }
	var hasTriggeredOverscrollHaptic by remember { mutableStateOf(false) }

	val nestedScrollConnection = remember(context, haptic) {
		object : NestedScrollConnection {
			override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
				if (overscrollOffset < 0f && available.y > 0f) {
					val newOffset = (overscrollOffset + available.y).coerceAtMost(0f)
					val consumed = newOffset - overscrollOffset
					overscrollOffset = newOffset
					return Offset(0f, consumed)
				}
				return Offset.Zero
			}

			override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
				if (available.y < 0f && source == NestedScrollSource.UserInput) {
					val dampened = available.y * 0.42f
					val newOffset = (overscrollOffset + dampened).coerceIn(-220f, 0f)
					val delta = newOffset - overscrollOffset
					overscrollOffset = newOffset
					if (newOffset <= -120f && !hasTriggeredOverscrollHaptic) {
						hasTriggeredOverscrollHaptic = true
						performHeartbeatHaptic(context, haptic)
					}
					return Offset(0f, delta)
				}
				return Offset.Zero
			}

			override suspend fun onPreFling(available: Velocity): Velocity {
				if (overscrollOffset < 0f) {
					hasTriggeredOverscrollHaptic = false
					animate(
						initialValue = overscrollOffset,
						targetValue = 0f,
						animationSpec = spring(
							dampingRatio = Spring.DampingRatioMediumBouncy,
							stiffness = Spring.StiffnessLow
						)
					) { value, _ ->
						overscrollOffset = value
					}
				}
				return Velocity.Zero
			}

			override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
				if (overscrollOffset < 0f) {
					hasTriggeredOverscrollHaptic = false
					animate(
						initialValue = overscrollOffset,
						targetValue = 0f,
						animationSpec = spring(
							dampingRatio = Spring.DampingRatioMediumBouncy,
							stiffness = Spring.StiffnessLow
						)
					) { value, _ ->
						overscrollOffset = value
					}
				}
				return Velocity.Zero
			}
		}
	}

	val pullDistance = -overscrollOffset
	val pullProgress = (pullDistance / 130f).coerceIn(0f, 1f)

	Box(
		modifier = Modifier
			.fillMaxSize()
			.nestedScroll(nestedScrollConnection)
	) {
		val powerManager = remember { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }
		val isBatteryIgnoring = remember(configRefreshKey) {
			powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true
		}
		val notificationBlockState = remember(configRefreshKey) {
			SessionInstaller.resolveConfirmNotificationBlockState(context)
		}
		val areNotificationsAllowed = notificationBlockState == SessionInstaller.NotificationBlockState.ALLOWED
		var hasUsageStatsPermission by remember { mutableStateOf(false) }
		var pendingUsageAccessReturn by rememberSaveable { mutableStateOf(false) }
		var showUsageRestrictedHelp by rememberSaveable { mutableStateOf(false) }
		LaunchedEffect(configRefreshKey) {
			val granted = UsageStatsPermissionHelper.hasUsageStatsPermissionAsync(context)
			hasUsageStatsPermission = granted
			appsViewModel.refreshUsageStatsPermissionAsync(context)
			if (granted) {
				pendingUsageAccessReturn = false
				showUsageRestrictedHelp = false
			} else if (pendingUsageAccessReturn) {
				pendingUsageAccessReturn = false
				showUsageRestrictedHelp = true
			}
		}

		val openBatterySettings: () -> Unit = remember(context, isBatteryIgnoring) {
			{
				val requestPopup: () -> Unit = {
					val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
						data = "package:${context.packageName}".toUri()
						addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
					}
					context.startActivity(intent)
				}
				val openSystemDetails: () -> Unit = {
					runCatching {
						val intent = Intent("android.settings.VIEW_ADVANCED_POWER_USAGE_DETAIL").apply {
							data = "package:${context.packageName}".toUri()
							addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
						}
						context.startActivity(intent)
					}.recoverCatching {
						val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
							data = "package:${context.packageName}".toUri()
							addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
						}
						context.startActivity(intent)
					}.recoverCatching {
						val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
							addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
						}
						context.startActivity(intent)
					}.recoverCatching {
						context.startActivity(Intent(Settings.ACTION_SETTINGS).apply {
							addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
						})
					}
				}
				if (!isBatteryIgnoring) {
					runCatching { requestPopup() }.onFailure { openSystemDetails() }
				} else {
					openSystemDetails()
				}
			}
		}

		val openSettingsFailedText = stringResource(R.string.permission_open_settings_failed)
		val openNotificationSettings: () -> Unit = remember(context, openSettingsFailedText) {
			{
				if (!SessionInstaller.openNotificationSettings(context)) {
					viewModel.notifyTextSnack(
						openSettingsFailedText,
						com.apkup.data.snack.SnackVisualType.ERROR
					)
				}
			}
		}

		val badger = koinInject<Badger>()
		val resources = LocalResources.current
		val activeIssues = remember(
			resources,
			isBatteryIgnoring,
			notificationBlockState,
			hasInstallPermission,
			shizukuEnabled,
			shizukuStatus.isBinderRunning,
			shizukuStatus.isPermissionGranted,
			rootEnabled,
			rootAvailable
		) {
			buildActiveSetupWarnings(
				context = context,
				resources = resources,
				isBatteryIgnoring = isBatteryIgnoring,
				notificationBlockState = notificationBlockState,
				hasInstallPermission = hasInstallPermission,
				shizukuEnabled = shizukuEnabled,
				shizukuBinderRunning = shizukuStatus.isBinderRunning,
				shizukuPermissionGranted = shizukuStatus.isPermissionGranted,
				rootEnabled = rootEnabled,
				rootAvailable = rootAvailable,
				onOpenBatterySettings = openBatterySettings,
				onOpenNotificationSettings = openNotificationSettings,
				onOpenShizukuSetup = { viewModel.openShizukuSetupSheet() },
				onRefreshRootStatus = { viewModel.refreshRootStatus() }
			)
		}

		val allPermissionsGranted = isBatteryIgnoring && areNotificationsAllowed && hasInstallPermission
		var isPermissionsExpanded by rememberSaveable { mutableStateOf(!allPermissionsGranted) }
		LaunchedEffect(allPermissionsGranted) {
			isPermissionsExpanded = !allPermissionsGranted
		}

		LaunchedEffect(activeIssues.size) {
			badger.changeSettingsBadge(if (activeIssues.isNotEmpty()) "!" else "")
		}

		val scrollToPermissions: () -> Unit = {
			isAdvancedExpanded = true
			isPermissionsExpanded = true
			highlightPermissions = true
			coroutineScope.launch {
				delay(120)
				val targetIndex = if (activeIssues.isNotEmpty()) 5 else 4
				listState.animateScrollToItem(
					index = targetIndex,
					scrollOffset = with(density) { 240.dp.roundToPx() }
				)
				delay(2500)
				highlightPermissions = false
			}
		}

		LazyColumn(
			state = listState,
			modifier = Modifier
				.fillMaxSize()
				.offset { IntOffset(0, overscrollOffset.roundToInt()) },
			contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 120.dp),
			verticalArrangement = Arrangement.spacedBy(14.dp)
		) {
			// Temporäre Status-Warnkarte (nur sichtbar, wenn Einstellungen fehlen)
			if (activeIssues.isNotEmpty()) {
				item(key = "setup_active_warnings") {
					SettingsActiveWarningsCard(
						activeIssues = activeIssues,
						onScrollToPermissions = scrollToPermissions
					)
				}
			}

			// Sektion 1: Erscheinungsbild & Layout
			item(key = "section_appearance", contentType = "settings_section") {
				SettingsAppearanceSection(
					viewModel = viewModel,
					configRefreshKey = configRefreshKey,
					isAccessibleUi = isAccessibleUi,
					onOpenLanguageSheet = { showLanguageSheet = true }
				)
			}

		// Sektion 2: Update-Quellen
		item(key = "section_sources", contentType = "settings_section") {
			SettingsSourcesSection(
				viewModel = viewModel,
				configRefreshKey = configRefreshKey,
				onRefreshConfig = { configRefreshKey++ },
				fdroidRepos = fdroidRepos,
				sourcePriorityOrder = sourcePriorityOrder,
				healthEntries = healthEntries,
				githubTokenLive = githubTokenLive,
				gitlabTokenLive = gitlabTokenLive,
				codebergTokenLive = codebergTokenLive,
				onOpenApkMirrorSheet = { showApkMirrorSheet = true },
				onOpenPlaySettingsSheet = { showPlaySettingsSheet = true },
				onOpenFDroidReposSheet = { showFDroidReposSheet = true },
				onOpenGitHubTokenDialog = { showGitHubTokenDialog = true },
				onOpenGitLabTokenDialog = { showGitLabTokenDialog = true },
				onOpenCodebergTokenDialog = { showCodebergTokenDialog = true },
				onOpenPreReleaseSheet = { showPreReleaseSheet = true },
				onOpenSourcePriorityHealthSheet = { showSourcePriorityHealthSheet = true }
			)
		}

		// Sektion 3+4 (Lösung 6): Automatisierung & Installation als 1 Master-Zeile + 2-Tab Sheet
		item(key = "section_automation_install", contentType = "settings_section") {
			SettingsAutomationInstallSection(
				viewModel = viewModel,
				configRefreshKey = configRefreshKey,
				shizukuEnabled = shizukuEnabled,
				shizukuStatus = shizukuStatus,
				rootEnabled = rootEnabled,
				rootAvailable = rootAvailable,
				onOpenAutomationSheet = { showAutomationSheet = true }
			)
		}

		// Sektion 5: Erweiterte Einstellungen (App-Verwaltung, System & Datensicherung - einklappbar)
		item(key = "section_advanced") {
			SettingsAdvancedSection(
				viewModel = viewModel,
				appsViewModel = appsViewModel,
				updatesViewModel = updatesViewModel,
				configRefreshKey = configRefreshKey,
				onRefreshConfig = { configRefreshKey++ },
				isAdvancedExpanded = isAdvancedExpanded,
				onToggleAdvancedExpanded = { isAdvancedExpanded = !isAdvancedExpanded },
				isAccessibleUi = isAccessibleUi,
				showSystemAppsLive = showSystemAppsLive,
				ignoredApps = ignoredApps,
				ignoredVersions = ignoredVersions,
				highlightPermissions = highlightPermissions,
				isPermissionsExpanded = isPermissionsExpanded,
				onTogglePermissionsExpanded = { isPermissionsExpanded = !isPermissionsExpanded },
				allPermissionsGranted = allPermissionsGranted,
				isBatteryIgnoring = isBatteryIgnoring,
				notificationBlockState = notificationBlockState,
				hasInstallPermission = hasInstallPermission,
				hasUsageStatsPermission = hasUsageStatsPermission,
				showUsageRestrictedHelp = showUsageRestrictedHelp,
				openBatterySettings = openBatterySettings,
				openNotificationSettings = openNotificationSettings,
				onOpenUsageAccessSettings = {
					pendingUsageAccessReturn = true
					UsageStatsPermissionHelper.openUsageAccessSettings(context)
				},
				onOpenAppDetailsSettings = {
					UsageStatsPermissionHelper.openAppDetailsSettings(context)
				},
				customDownloadFolderUri = customDownloadFolderUri,
				exportSuccessWaveTick = exportSuccessWaveTick,
				agentAutomationMasterEnabled = agentAutomationMasterEnabled,
				broadcastAutomationEnabled = broadcastAutomationEnabled,
				onOpenAgentAutomationHub = { showAgentAutomationSheet = true },
				onPickDownloadFolder = { pickDownloadFolderLauncher.launch(null) },
				onOpenIgnoredSheet = { showIgnoredAppsAndVersionsSheet = true },
				onOpenBackupHub = { showBackupImportSheet = true }
			)
		}
		item(key = "section_about") {
			SettingsAboutSection(
				mainViewModel = mainViewModel,
				pullProgress = pullProgress,
				snackBar = snackBar,
				openCustomTab = openCustomTab,
				showSupportCommunitySheet = showSupportCommunitySheet,
				onOpenSupportCommunitySheet = { showSupportCommunitySheet = true },
				onDismissSupportCommunitySheet = { showSupportCommunitySheet = false },
				onOpenChangelogSheet = { showChangelogSheet = true }
			)
		}
	}

	SettingsOverlaySheets(
		viewModel = viewModel,
		appsViewModel = appsViewModel,
		updatesViewModel = updatesViewModel,
		mainViewModel = mainViewModel,
		isAccessibleUi = isAccessibleUi,
		configRefreshKey = configRefreshKey,
		onRefreshConfig = { configRefreshKey++ },
		ignoredApps = ignoredApps,
		ignoredVersions = ignoredVersions,
		shizukuEnabled = shizukuEnabled,
		shizukuStatus = shizukuStatus,
		showShizukuSheet = showShizukuSheet,
		rootEnabled = rootEnabled,
		rootAvailable = rootAvailable,
		fdroidRepos = fdroidRepos,
		sourcePriorityOrder = sourcePriorityOrder,
		githubTokenLive = githubTokenLive,
		gitlabTokenLive = gitlabTokenLive,
		codebergTokenLive = codebergTokenLive,
		rollbackStats = rollbackStats,
		onRollbackStatsChange = { rollbackStats = it },
		showIgnoredAppsAndVersionsSheet = showIgnoredAppsAndVersionsSheet,
		onDismissIgnoredAppsAndVersionsSheet = { showIgnoredAppsAndVersionsSheet = false },
		showRootSetupSheet = showRootSetupSheet,
		onShowRootSetupSheetChange = { showRootSetupSheet = it },
		showAutomationSheet = showAutomationSheet,
		onShowAutomationSheetChange = { showAutomationSheet = it },
		automationTabIndex = automationTabIndex,
		onAutomationTabIndexChange = { automationTabIndex = it },
		returnToAutomationSheet = returnToAutomationSheet,
		onReturnToAutomationSheetChange = { returnToAutomationSheet = it },
		showApkMirrorSheet = showApkMirrorSheet,
		onDismissApkMirrorSheet = { showApkMirrorSheet = false },
		showPlaySettingsSheet = showPlaySettingsSheet,
		onDismissPlaySettingsSheet = { showPlaySettingsSheet = false },
		showLanguageSheet = showLanguageSheet,
		onShowLanguageSheetChange = { showLanguageSheet = it },
		showFDroidReposSheet = showFDroidReposSheet,
		onDismissFDroidReposSheet = { showFDroidReposSheet = false },
		showSourcePriorityHealthSheet = showSourcePriorityHealthSheet,
		onDismissSourcePriorityHealthSheet = { showSourcePriorityHealthSheet = false },
		showPreReleaseSheet = showPreReleaseSheet,
		onDismissPreReleaseSheet = { showPreReleaseSheet = false },
		showUpdateWindowSheet = showUpdateWindowSheet,
		onShowUpdateWindowSheetChange = { showUpdateWindowSheet = it },
		showChangelogSheet = showChangelogSheet,
		onDismissChangelogSheet = { showChangelogSheet = false },
		onOpenSupportFromChangelog = {
			showChangelogSheet = false
			showSupportCommunitySheet = true
		},
		showGitHubTokenDialog = showGitHubTokenDialog,
		onDismissGitHubTokenDialog = { showGitHubTokenDialog = false },
		showGitLabTokenDialog = showGitLabTokenDialog,
		onDismissGitLabTokenDialog = { showGitLabTokenDialog = false },
		showCodebergTokenDialog = showCodebergTokenDialog,
		onDismissCodebergTokenDialog = { showCodebergTokenDialog = false },
		obtainiumImportPreview = obtainiumImportPreview,
		onObtainiumImportPreviewChange = { obtainiumImportPreview = it },
		showBackupImportSheet = showBackupImportSheet,
		onShowBackupImportSheetChange = { showBackupImportSheet = it },
		backupHubTabIndex = backupHubTabIndex,
		onBackupHubTabIndexChange = { backupHubTabIndex = it },
		returnToBackupHubSheet = returnToBackupHubSheet,
		onReturnToBackupHubSheetChange = { returnToBackupHubSheet = it },
		showStarredImportSheet = showStarredImportSheet,
		onShowStarredImportSheetChange = { showStarredImportSheet = it },
		includeLogcatInDiagnostics = includeLogcatInDiagnostics,
		onIncludeLogcatChange = { includeLogcatInDiagnostics = it },
		isSharingDiagnosticLog = isSharingDiagnosticLog,
		onIsSharingDiagnosticLogChange = { isSharingDiagnosticLog = it },
		onLaunchImportBackup = { importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
		onLaunchExportBackup = { exportBackupLauncher.launch("apkup-backup.json") },
		onLaunchExportObtainium = { exportObtainiumLauncher.launch("apkup-obtainium-export.json") },
		onLaunchExportDiagnosticLog = { exportDiagnosticLogLauncher.launch("apkup-diagnostic-log.txt") },
		openCustomTab = openCustomTab
	)

	if (showAgentAutomationSheet) {
		val sheetState = rememberExpandedModalSheetState()
		@Suppress("DEPRECATION")
		val clipboard = LocalClipboardManager.current
		val haptic = LocalHapticFeedback.current
		val permissionName = "${BuildConfig.APPLICATION_ID}.permission.AUTOMATION"
		val sheetTitle = stringResource(R.string.settings_agent_automation_section)
		val agentSheetSnackbarHostState = remember { SnackbarHostState() }
		ApkUpModalBottomSheet(
			onDismissRequest = { showAgentAutomationSheet = false },
			paneTitle = sheetTitle,
			sheetState = sheetState,
			containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
			contentColor = MaterialTheme.colorScheme.onSurface,
			dragHandle = if (isAccessibleUi) null else {
				{
					Box(
						modifier = Modifier
							.padding(vertical = 12.dp)
							.width(36.dp)
							.height(4.dp)
							.clip(CircleShape)
							.background(MaterialTheme.colorScheme.outlineVariant)
					)
				}
			}
		) {
			Box(modifier = Modifier.fillMaxWidth()) {
				Column(
					modifier = Modifier
						.fillMaxWidth()
						.verticalScroll(rememberScrollState())
						.navigationBarsPadding()
						.padding(horizontal = 20.dp)
						.padding(top = if (isAccessibleUi) 16.dp else 0.dp, bottom = 28.dp),
					verticalArrangement = Arrangement.spacedBy(14.dp)
				) {
					SettingsAgentAutomationContent(
						masterEnabled = agentAutomationMasterEnabled,
						broadcastAutomationEnabled = broadcastAutomationEnabled,
						readCheckEnabled = agentAutomationReadCheckEnabled,
						interactiveAskEnabled = agentAutomationInteractiveAskEnabled,
						installOnCommandEnabled = agentAutomationInstallOnCommandEnabled,
						permissionName = permissionName,
						onMasterChanged = { enabled ->
							viewModel.setAgentAutomationMasterEnabled(context, enabled)
						},
						onBroadcastAutomationChanged = { enabled ->
							viewModel.setBroadcastAutomationEnabled(context, enabled)
						},
						onReadCheckChanged = viewModel::setAgentAutomationReadCheckEnabled,
						onInteractiveAskChanged = viewModel::setAgentAutomationInteractiveAskEnabled,
						onInstallOnCommandChanged = viewModel::setAgentAutomationInstallOnCommandEnabled,
						onCopyPermission = {
							clipboard.setText(AnnotatedString(permissionName))
							haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
							coroutineScope.launch {
								agentSheetSnackbarHostState.currentSnackbarData?.dismiss()
								agentSheetSnackbarHostState.showSnackbar(
									TextSnack(
										message = resources.getString(R.string.settings_agent_automation_permission_copied, permissionName),
										visualType = com.apkup.data.snack.SnackVisualType.SUCCESS,
										withDismissAction = true
									)
								)
							}
						},
						onOpenAutomationWiki = {
							openCustomTab("https://github.com/DurchEins/apkup/wiki/AI-Agents,-AppFunctions-&-Automation")
						},
						onOpenAiWiki = {
							openCustomTab("https://github.com/DurchEins/apkup/wiki/AI-Agents,-AppFunctions-&-Automation#4-ai-assistants-android-16-appfunctions")
						}
					)
					if (isAccessibleUi) {
						OutlinedButton(
							onClick = { showAgentAutomationSheet = false },
							shape = CircleShape,
							modifier = Modifier
								.fillMaxWidth()
								.heightIn(min = 48.dp)
						) {
							Text(text = stringResource(R.string.a11y_close_action))
						}
					}
				}
				ApkUpSnackbarHost(
					hostState = agentSheetSnackbarHostState,
					modifier = Modifier
						.align(Alignment.BottomCenter)
						.navigationBarsPadding()
						.padding(horizontal = 16.dp, vertical = 12.dp)
				)
			}
		}
	}
}
}

private fun openInstallUnknownAppsSettings(context: Context) {
	runCatching {
		val intent = Intent(
			Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
			"package:${context.packageName}".toUri()
		).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
		context.startActivity(intent)
	}.onFailure {
		runCatching {
			val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
				data = "package:${context.packageName}".toUri()
				addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
			}
			context.startActivity(intent)
		}
	}
}

private fun buildActiveSetupWarnings(
	context: Context,
	resources: android.content.res.Resources,
	isBatteryIgnoring: Boolean,
	notificationBlockState: SessionInstaller.NotificationBlockState,
	hasInstallPermission: Boolean,
	shizukuEnabled: Boolean,
	shizukuBinderRunning: Boolean,
	shizukuPermissionGranted: Boolean,
	rootEnabled: Boolean,
	rootAvailable: Boolean?,
	onOpenBatterySettings: () -> Unit,
	onOpenNotificationSettings: () -> Unit,
	onOpenShizukuSetup: () -> Unit,
	onRefreshRootStatus: () -> Unit
): List<SetupWarningItem> {
	val list = mutableListOf<SetupWarningItem>()
	if (!hasInstallPermission) {
		list.add(
			SetupWarningItem(
				id = "install",
				title = resources.getString(R.string.warning_install_title),
				subtitle = resources.getString(R.string.warning_install_subtitle),
				shortName = resources.getString(R.string.settings_install_unknown_apps),
				actionText = resources.getString(R.string.warning_action_allow),
				onClick = { openInstallUnknownAppsSettings(context) }
			)
		)
	}
	when (notificationBlockState) {
		SessionInstaller.NotificationBlockState.APP_NOTIFICATIONS_DISABLED -> {
			list.add(
				SetupWarningItem(
					id = "notifications",
					title = resources.getString(R.string.warning_notifications_title),
					subtitle = resources.getString(R.string.warning_notifications_subtitle),
					shortName = resources.getString(R.string.settings_notifications),
					actionText = resources.getString(R.string.warning_action_enable),
					onClick = onOpenNotificationSettings
				)
			)
		}
		SessionInstaller.NotificationBlockState.CONFIRM_CHANNEL_BLOCKED -> {
			list.add(
				SetupWarningItem(
					id = "notifications",
					title = resources.getString(R.string.warning_notifications_channel_title),
					subtitle = resources.getString(R.string.warning_notifications_channel_subtitle),
					shortName = resources.getString(R.string.settings_notifications),
					actionText = resources.getString(R.string.warning_action_enable),
					onClick = onOpenNotificationSettings
				)
			)
		}
		SessionInstaller.NotificationBlockState.ALLOWED -> Unit
	}
	if (!isBatteryIgnoring) {
		list.add(
			SetupWarningItem(
				id = "battery",
				title = resources.getString(R.string.warning_battery_title),
				subtitle = resources.getString(R.string.warning_battery_subtitle),
				shortName = resources.getString(R.string.settings_battery_optimization),
				actionText = resources.getString(R.string.warning_action_exempt),
				onClick = onOpenBatterySettings
			)
		)
	}
	if (shizukuEnabled && (!shizukuBinderRunning || !shizukuPermissionGranted)) {
		val isBinderMissing = !shizukuBinderRunning
		list.add(
			SetupWarningItem(
				id = "shizuku",
				title = resources.getString(
					if (isBinderMissing) R.string.warning_shizuku_title
					else R.string.warning_shizuku_permission_title
				),
				subtitle = resources.getString(
					if (isBinderMissing) R.string.warning_shizuku_subtitle
					else R.string.warning_shizuku_permission_subtitle
				),
				shortName = "Shizuku",
				actionText = resources.getString(R.string.warning_action_check),
				onClick = onOpenShizukuSetup
			)
		)
	}
	if (rootEnabled && rootAvailable == false) {
		list.add(
			SetupWarningItem(
				id = "root",
				title = resources.getString(R.string.warning_root_title),
				subtitle = resources.getString(R.string.warning_root_subtitle),
				shortName = "Root (su)",
				actionText = resources.getString(R.string.warning_action_check),
				onClick = onRefreshRootStatus
			)
		)
	}
	return list
}

@Composable
private fun SettingsBackupPreviewDialogs(
	pendingAppWatcherPreview: com.apkup.util.AppWatcherImportSummary?,
	onDismissAppWatcher: () -> Unit,
	onConfirmAppWatcher: (com.apkup.util.AppWatcherImportSummary) -> Unit,
	pendingBackupDiff: Pair<String, com.apkup.viewmodel.SettingsViewModel.BackupDiffPreview>?,
	backupMergeMode: Boolean,
	onBackupMergeModeChange: (Boolean) -> Unit,
	onDismissBackupDiff: () -> Unit,
	onConfirmBackupDiff: (String, Boolean) -> Unit
) {
	pendingAppWatcherPreview?.let { awSummary ->
		ApkUpAlertDialog(
			onDismissRequest = onDismissAppWatcher,
			paneTitle = stringResource(R.string.app_watcher_preview_title),
			title = {
				DialogTitle(
					text = stringResource(R.string.app_watcher_preview_title)
				)
			},
			text = {
				Text(
					text = stringResource(
						R.string.app_watcher_preview_summary,
						awSummary.addedEntries.size,
						awSummary.updatedSeenCount,
						awSummary.skippedInstalledCount,
						awSummary.alreadyWatchedCount
					),
					style = MaterialTheme.typography.bodyMedium
				)
			},
			confirmButton = {
				Button(onClick = { onConfirmAppWatcher(awSummary) }) {
					Text(text = stringResource(R.string.backup_diff_confirm))
				}
			},
			dismissButton = {
				TextButton(onClick = onDismissAppWatcher) {
					Text(text = stringResource(R.string.action_cancel))
				}
			}
		)
	}

	pendingBackupDiff?.let { (rawJson, diff) ->
		ApkUpAlertDialog(
			onDismissRequest = onDismissBackupDiff,
			paneTitle = stringResource(R.string.backup_diff_detected_apkup),
			title = {
				DialogTitle(
					text = stringResource(R.string.backup_diff_detected_apkup)
				)
			},
			text = {
				val targetRepos = if (backupMergeMode) diff.customReposMerged else diff.customReposBackup
				val targetWatched = if (backupMergeMode) diff.watchedAppsMerged else diff.watchedAppsBackup
				val targetIgnored = if (backupMergeMode) diff.ignoredAppsMerged else diff.ignoredAppsBackup
				val targetSkipped = if (backupMergeMode) diff.skippedVersionsMerged else diff.skippedVersionsBackup
				val targetFDroid = if (backupMergeMode) diff.customFDroidMerged else diff.customFDroidBackup
				Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
					Text(
						text = stringResource(R.string.backup_diff_repos, diff.customReposCurrent, targetRepos),
						style = MaterialTheme.typography.bodyMedium
					)
					Text(
						text = stringResource(R.string.backup_diff_watchlist, diff.watchedAppsCurrent, targetWatched),
						style = MaterialTheme.typography.bodyMedium
					)
					Text(
						text = stringResource(R.string.backup_diff_ignored, diff.ignoredAppsCurrent, targetIgnored),
						style = MaterialTheme.typography.bodyMedium
					)
					Text(
						text = stringResource(R.string.backup_diff_skipped, diff.skippedVersionsCurrent, targetSkipped),
						style = MaterialTheme.typography.bodyMedium
					)
					Text(
						text = stringResource(R.string.backup_diff_fdroid, diff.customFDroidCurrent, targetFDroid),
						style = MaterialTheme.typography.bodyMedium
					)
					ApkUpAdaptiveSingleChoiceSelector(
						options = listOf(
							stringResource(R.string.backup_mode_merge),
							stringResource(R.string.backup_mode_replace)
						),
						selectedIndex = if (backupMergeMode) 0 else 1,
						onSelect = { onBackupMergeModeChange(it == 0) },
						modifier = Modifier.fillMaxWidth()
					)
				}
			},
			confirmButton = {
				androidx.compose.material3.Button(
					onClick = { onConfirmBackupDiff(rawJson, backupMergeMode) }
				) {
					Text(text = stringResource(R.string.backup_diff_confirm))
				}
			},
			dismissButton = {
				androidx.compose.material3.TextButton(onClick = onDismissBackupDiff) {
					Text(text = stringResource(R.string.action_cancel))
				}
			}
		)
	}
}

@Composable
private fun SettingsActiveWarningsCard(
	activeIssues: List<SetupWarningItem>,
	onScrollToPermissions: () -> Unit
) {
	val warningColors = ApkUpTheme.colors
	Surface(
		modifier = Modifier
			.fillMaxWidth()
			.clickable(role = Role.Button, onClick = onScrollToPermissions),
		shape = RoundedCornerShape(16.dp),
		color = warningColors.warningContainer,
		border = BorderStroke(1.dp, warningColors.warning)
	) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = 14.dp, vertical = 12.dp),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(12.dp)
		) {
			Box(
				modifier = Modifier
					.size(36.dp)
					.clip(RoundedCornerShape(10.dp))
					.background(warningColors.warning),
				contentAlignment = Alignment.Center
			) {
				Icon(
					imageVector = Icons.Default.Warning,
					contentDescription = null,
					tint = warningColors.onWarning,
					modifier = Modifier.size(20.dp)
				)
			}
			Column(modifier = Modifier.weight(1f)) {
				Text(
					text = if (activeIssues.size == 1) activeIssues.first().title
					       else stringResource(R.string.setup_warnings_multiple_title, activeIssues.size),
					style = MaterialTheme.typography.titleSmall,
					fontWeight = FontWeight.Bold,
					color = warningColors.onWarningContainer
				)
				Text(
					text = if (activeIssues.size == 1) activeIssues.first().subtitle
					       else activeIssues.joinToString(" • ") { it.shortName },
					style = MaterialTheme.typography.bodySmall,
					color = warningColors.onWarningContainer,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis
				)
			}
			FilledTonalButton(
				onClick = {
					if (activeIssues.size > 1) {
						onScrollToPermissions()
					} else {
						activeIssues.first().onClick()
					}
				},
				colors = ButtonDefaults.filledTonalButtonColors(
					containerColor = warningColors.warning,
					contentColor = warningColors.onWarning
				),
				shape = CircleShape,
				contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
				modifier = Modifier.heightIn(min = 48.dp)
			) {
				Text(
					text = if (activeIssues.size == 1) activeIssues.first().actionText else stringResource(R.string.setup_warning_action_resolve),
					style = MaterialTheme.typography.labelSmall,
					fontWeight = FontWeight.Bold
				)
			}
		}
	}
}

@Composable
private fun SettingsAppearanceSection(
	viewModel: SettingsViewModel,
	configRefreshKey: Int,
	isAccessibleUi: Boolean,
	onOpenLanguageSheet: () -> Unit
) {
	val context = LocalContext.current
	var currentThemeMode by remember(configRefreshKey) {
		mutableIntStateOf(viewModel.getTheme())
	}
	var currentA11ySubMode by remember(configRefreshKey) {
		mutableIntStateOf(viewModel.getA11yThemeSubMode())
	}
	var currentSunriseMinutes by remember(configRefreshKey) {
		mutableIntStateOf(viewModel.getA11ySunriseMinutes())
	}
	var currentSunsetMinutes by remember(configRefreshKey) {
		mutableIntStateOf(viewModel.getA11ySunsetMinutes())
	}
	var currentAccessibleUi by remember(configRefreshKey) {
		mutableStateOf(viewModel.getA11yAccessibleUi())
	}
	SettingsSection(stringResource(R.string.settings_section_appearance)) {
		SegmentedButtonSetting(
			text = stringResource(R.string.theme_mode_section_title),
			options = listOf(
				stringResource(R.string.theme_system),
				stringResource(R.string.theme_dark),
				stringResource(R.string.theme_light),
				stringResource(R.string.theme_a11y)
			),
			getValue = { currentThemeMode },
			setValue = { selectedTheme ->
				currentThemeMode = selectedTheme
				viewModel.setTheme(selectedTheme)
			},
			icon = R.drawable.ic_theme
		)
		AnimatedVisibility(visible = currentThemeMode == THEME_ACCESSIBILITY) {
			Column(
				modifier = Modifier
					.fillMaxWidth()
					.padding(top = 4.dp, bottom = 4.dp),
				verticalArrangement = Arrangement.spacedBy(8.dp)
			) {
				SegmentedButtonSetting(
					text = stringResource(R.string.a11y_theme_mode_title),
					options = listOf(
						stringResource(R.string.a11y_submode_auto_sun),
						stringResource(R.string.a11y_submode_light),
						stringResource(R.string.a11y_submode_dark)
					),
					getValue = { currentA11ySubMode },
					setValue = { subMode ->
						currentA11ySubMode = subMode
						viewModel.setA11yThemeSubMode(subMode)
					},
					icon = R.drawable.ic_theme
				)
				if (currentA11ySubMode == SolarScheduleCalculator.SUBMODE_AUTO_SUN) {
					val window = remember(currentSunriseMinutes, currentSunsetMinutes) {
						SolarScheduleCalculator.resolveEffectiveWindow(
							customSunriseMinutes = currentSunriseMinutes,
							customSunsetMinutes = currentSunsetMinutes
						)
					}
					val sunriseText = SolarScheduleCalculator.formatMinutesHHmm(window.sunriseMinutes)
					val sunsetText = SolarScheduleCalculator.formatMinutesHHmm(window.sunsetMinutes)
					val highContrast = ApkUpTheme.isHighContrast
					Surface(
						shape = MaterialTheme.shapes.medium,
						color = MaterialTheme.colorScheme.surfaceContainer,
						border = BorderStroke(
							if (highContrast) 1.5.dp else 1.dp,
							if (highContrast) MaterialTheme.colorScheme.outlineVariant else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
						),
						modifier = Modifier.fillMaxWidth()
					) {
						Column(
							modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
							verticalArrangement = Arrangement.spacedBy(8.dp)
						) {
							Text(
								text = stringResource(
									if (window.isCustom) R.string.a11y_sun_custom_info else R.string.a11y_sun_schedule_info,
									sunriseText,
									sunsetText
								),
								style = MaterialTheme.typography.bodySmall,
								color = MaterialTheme.colorScheme.onSurface
							)
							Row(
								modifier = Modifier.fillMaxWidth(),
								horizontalArrangement = Arrangement.spacedBy(8.dp),
								verticalAlignment = CenterVertically
							) {
								OutlinedButton(
									onClick = {
										val is24h = android.text.format.DateFormat.is24HourFormat(context)
										val initSunriseHour = window.sunriseMinutes / 60
										val initSunriseMin = window.sunriseMinutes % 60
										android.app.TimePickerDialog(
											context,
											{ _, sunriseHour, sunriseMin ->
												val chosenSunrise = sunriseHour * 60 + sunriseMin
												val initSunsetHour = window.sunsetMinutes / 60
												val initSunsetMin = window.sunsetMinutes % 60
												android.app.TimePickerDialog(
													context,
													{ _, sunsetHour, sunsetMin ->
														val chosenSunset = sunsetHour * 60 + sunsetMin
														currentSunriseMinutes = chosenSunrise
														currentSunsetMinutes = chosenSunset
														viewModel.setA11ySunTimes(chosenSunrise, chosenSunset)
													},
													initSunsetHour,
													initSunsetMin,
													is24h
												).show()
											},
											initSunriseHour,
											initSunriseMin,
											is24h
										).show()
									},
									modifier = Modifier.heightIn(min = 48.dp)
								) {
									Text(
										text = stringResource(R.string.a11y_sun_customize_btn),
										style = MaterialTheme.typography.labelMedium
									)
								}
								if (window.isCustom) {
									TextButton(
										onClick = {
											currentSunriseMinutes = SolarScheduleCalculator.UNSET_MINUTES
											currentSunsetMinutes = SolarScheduleCalculator.UNSET_MINUTES
											viewModel.resetA11ySunSchedule()
										},
										modifier = Modifier.heightIn(min = 48.dp)
									) {
										Text(
											text = stringResource(R.string.a11y_sun_reset_btn),
											style = MaterialTheme.typography.labelMedium
										)
									}
								}
							}
							if (currentAccessibleUi) {
								val shiftTime: (Int, Int) -> Unit = { sunriseDelta, sunsetDelta ->
									val newSunrise = (window.sunriseMinutes + sunriseDelta + 1440) % 1440
									val newSunset = (window.sunsetMinutes + sunsetDelta + 1440) % 1440
									currentSunriseMinutes = newSunrise
									currentSunsetMinutes = newSunset
									viewModel.setA11ySunTimes(newSunrise, newSunset)
								}
								val shiftMinus15Label = stringResource(R.string.a11y_sun_shift_minus_15)
								val shiftPlus15Label = stringResource(R.string.a11y_sun_shift_plus_15)
								val sunriseMinus15Cd = stringResource(R.string.a11y_sun_sunrise_minus_15_cd)
								val sunrisePlus15Cd = stringResource(R.string.a11y_sun_sunrise_plus_15_cd)
								val sunsetMinus15Cd = stringResource(R.string.a11y_sun_sunset_minus_15_cd)
								val sunsetPlus15Cd = stringResource(R.string.a11y_sun_sunset_plus_15_cd)
								Row(
									modifier = Modifier.fillMaxWidth(),
									horizontalArrangement = Arrangement.spacedBy(8.dp),
									verticalAlignment = CenterVertically
								) {
									Text(
										text = stringResource(R.string.a11y_sun_sunrise_label, sunriseText),
										style = MaterialTheme.typography.labelMedium,
										modifier = Modifier.weight(1f)
									)
									OutlinedButton(
										onClick = { shiftTime(-15, 0) },
										modifier = Modifier
											.heightIn(min = 48.dp)
											.semantics { contentDescription = sunriseMinus15Cd }
									) {
										Text(
											text = shiftMinus15Label,
											modifier = Modifier.clearAndSetSemantics {}
										)
									}
									OutlinedButton(
										onClick = { shiftTime(15, 0) },
										modifier = Modifier
											.heightIn(min = 48.dp)
											.semantics { contentDescription = sunrisePlus15Cd }
									) {
										Text(
											text = shiftPlus15Label,
											modifier = Modifier.clearAndSetSemantics {}
										)
									}
								}
								Row(
									modifier = Modifier.fillMaxWidth(),
									horizontalArrangement = Arrangement.spacedBy(8.dp),
									verticalAlignment = CenterVertically
								) {
									Text(
										text = stringResource(R.string.a11y_sun_sunset_label, sunsetText),
										style = MaterialTheme.typography.labelMedium,
										modifier = Modifier.weight(1f)
									)
									OutlinedButton(
										onClick = { shiftTime(0, -15) },
										modifier = Modifier
											.heightIn(min = 48.dp)
											.semantics { contentDescription = sunsetMinus15Cd }
									) {
										Text(
											text = shiftMinus15Label,
											modifier = Modifier.clearAndSetSemantics {}
										)
									}
									OutlinedButton(
										onClick = { shiftTime(0, 15) },
										modifier = Modifier
											.heightIn(min = 48.dp)
											.semantics { contentDescription = sunsetPlus15Cd }
									) {
										Text(
											text = shiftPlus15Label,
											modifier = Modifier.clearAndSetSemantics {}
										)
									}
								}
							}
						}
					}
				}
				SwitchSetting(
					getValue = { currentAccessibleUi },
					setValue = { enabled ->
						currentAccessibleUi = enabled
						viewModel.setA11yAccessibleUi(enabled)
					},
					text = stringResource(R.string.a11y_accessible_ui_title),
					subtitle = stringResource(R.string.a11y_accessible_ui_subtitle),
					icon = R.drawable.ic_theme
				)
			}
		}
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !isAccessibleUi) {
			SwitchSetting(
				getValue = { viewModel.getDynamicColor() },
				setValue = { viewModel.setDynamicColor(it) },
				text = stringResource(R.string.dynamic_color_title),
				subtitle = if (currentThemeMode == THEME_ACCESSIBILITY) {
					stringResource(R.string.dynamic_color_paused_a11y)
				} else null,
				icon = R.drawable.ic_theme
			)
		}
		if (isAccessibleUi) {
			Text(
				text = stringResource(R.string.a11y_lists_active_note),
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 4.dp)
			)
		}
		val systemLanguageLabel = stringResource(R.string.settings_language_system)
		val activeLanguageTag = remember(configRefreshKey) {
			viewModel.getAppLanguageTag(context)
		}
		val activeLanguageName = remember(activeLanguageTag, systemLanguageLabel) {
			AppLocaleManager.displayNameForTag(activeLanguageTag, systemLanguageLabel)
		}
		NavigationSettingItem(
			title = stringResource(R.string.settings_language_title),
			subtitle = activeLanguageName,
			icon = R.drawable.ic_language,
			onClick = onOpenLanguageSheet
		)
	}
}

@Composable
private fun SettingsSourcesSection(
	viewModel: SettingsViewModel,
	configRefreshKey: Int,
	onRefreshConfig: () -> Unit,
	fdroidRepos: List<FDroidRepoConfig>,
	sourcePriorityOrder: List<String>,
	healthEntries: Map<String, com.apkup.util.SourceHealthEntry>,
	githubTokenLive: String,
	gitlabTokenLive: String,
	codebergTokenLive: String,
	onOpenApkMirrorSheet: () -> Unit,
	onOpenPlaySettingsSheet: () -> Unit,
	onOpenFDroidReposSheet: () -> Unit,
	onOpenGitHubTokenDialog: () -> Unit,
	onOpenGitLabTokenDialog: () -> Unit,
	onOpenCodebergTokenDialog: () -> Unit,
	onOpenPreReleaseSheet: () -> Unit,
	onOpenSourcePriorityHealthSheet: () -> Unit
) {
	SettingsSection(stringResource(R.string.settings_section_sources)) {
		val directApkMirrorEnabled = remember(configRefreshKey) { viewModel.getDirectApkMirrorDownloads() }
		SwitchSetting(
			getValue = { viewModel.getUseApkMirror() },
			setValue = { enabled ->
				viewModel.setUseApkMirror(enabled)
				onRefreshConfig()
			},
			text = stringResource(R.string.source_apkmirror),
			icon = R.drawable.ic_apkmirror,
			subtitle = if (viewModel.getUseApkMirror()) {
				if (directApkMirrorEnabled) {
					stringResource(R.string.settings_apkmirror_direct_active)
				} else {
					stringResource(R.string.settings_apkmirror_direct_inactive)
				}
			} else null,
			onClick = onOpenApkMirrorSheet
		)
		val playRegionOverride = remember(configRefreshKey) { viewModel.getPlayStoreRegion() }
		val resolvedAutoPlayRegion = remember(configRefreshKey) {
			com.apkup.repository.resolveActivePlayStoreLocale().country.ifBlank { "US" }
		}
		val playRegionSubtitle = if (viewModel.getUsePlay()) {
			if (playRegionOverride.isEmpty()) {
				stringResource(R.string.settings_play_region_subtitle_auto, resolvedAutoPlayRegion)
			} else {
				stringResource(
					R.string.settings_play_region_subtitle_manual,
					com.apkup.util.play.PlayStoreRegion.localizedDisplayName(playRegionOverride),
					playRegionOverride
				)
			}
		} else {
			null
		}
		SwitchSetting(
			getValue = { viewModel.getUsePlay() },
			setValue = { enabled ->
				viewModel.setUsePlay(enabled)
				onRefreshConfig()
			},
			text = stringResource(R.string.source_play),
			icon = R.drawable.ic_play,
			subtitle = playRegionSubtitle,
			onClick = onOpenPlaySettingsSheet
		)
		val enabledFDroidCount = fdroidRepos.count { it.enabled }
		SplitSwitchSetting(
			getValue = { viewModel.getUseIzzyOnDroid() },
			setValue = { enabled ->
				viewModel.setUseIzzyOnDroid(enabled)
				onRefreshConfig()
			},
			text = stringResource(R.string.source_fdroid_izzyondroid),
			icon = R.drawable.ic_izzy,
			subtitle = if (viewModel.getUseIzzyOnDroid()) {
				stringResource(R.string.fdroid_repos_enabled_subtitle, enabledFDroidCount)
			} else {
				stringResource(R.string.fdroid_repos_tap_to_manage)
			},
			onClick = onOpenFDroidReposSheet
		)
		val githubEntry = healthEntries[com.apkup.data.ui.GitHubSource.name]
		ForgeSwitchSetting(
			entry = githubEntry,
			hasToken = githubTokenLive.isNotEmpty(),
			tokenSetText = stringResource(R.string.github_token_status_set),
			defaultNoTokenText = stringResource(R.string.settings_source_github_desc),
			getValue = { viewModel.getUseGitHub() },
			setValue = {
				viewModel.setUseGitHub(it)
				onRefreshConfig()
			},
			text = stringResource(R.string.source_github),
			icon = R.drawable.ic_github,
			onClick = onOpenGitHubTokenDialog
		)
		val gitlabEntry = healthEntries[com.apkup.data.ui.GitLabSource.name]
		ForgeSwitchSetting(
			entry = gitlabEntry,
			hasToken = gitlabTokenLive.isNotEmpty(),
			tokenSetText = stringResource(R.string.gitlab_token_status_set),
			defaultNoTokenText = stringResource(R.string.settings_source_gitlab_desc),
			getValue = { viewModel.getUseGitLab() },
			setValue = {
				viewModel.setUseGitLab(it)
				onRefreshConfig()
			},
			text = stringResource(R.string.source_gitlab),
			icon = R.drawable.ic_gitlab,
			onClick = onOpenGitLabTokenDialog
		)
		val codebergEntry = healthEntries[com.apkup.data.ui.CodebergSource.name]
		ForgeSwitchSetting(
			entry = codebergEntry,
			hasToken = codebergTokenLive.isNotEmpty(),
			tokenSetText = stringResource(R.string.codeberg_token_status_set),
			defaultNoTokenText = stringResource(R.string.settings_source_codeberg_desc),
			getValue = { viewModel.getUseCodeberg() },
			setValue = {
				viewModel.setUseCodeberg(it)
				onRefreshConfig()
			},
			text = stringResource(R.string.source_codeberg),
			icon = R.drawable.ic_codeberg,
			onClick = onOpenCodebergTokenDialog
		)
		var includePreReleases by remember(configRefreshKey) {
			mutableStateOf(viewModel.getIncludePreReleasesGlobal())
		}
		val allowedChannels = remember(configRefreshKey) {
			viewModel.getAllowedPreReleaseChannels()
		}
		val preReleaseSubtitle = if (!includePreReleases) {
			stringResource(R.string.prerelease_summary_off)
		} else if (allowedChannels.isEmpty()) {
			stringResource(R.string.prerelease_summary_none)
		} else {
			listOfNotNull(
				if (com.apkup.data.repomapping.ReleaseAssetFilter.PreReleaseChannel.BETA in allowedChannels) stringResource(R.string.prerelease_channel_beta) else null,
				if (com.apkup.data.repomapping.ReleaseAssetFilter.PreReleaseChannel.RC in allowedChannels) "RC" else null,
				if (com.apkup.data.repomapping.ReleaseAssetFilter.PreReleaseChannel.ALPHA in allowedChannels) stringResource(R.string.prerelease_channel_alpha) else null,
				if (com.apkup.data.repomapping.ReleaseAssetFilter.PreReleaseChannel.NIGHTLY in allowedChannels) "Nightly" else null
			).joinToString(", ")
		}
		SwitchSetting(
			getValue = { includePreReleases },
			setValue = { enabled ->
				viewModel.setIncludePreReleasesGlobal(enabled)
				includePreReleases = enabled
				onRefreshConfig()
			},
			text = stringResource(R.string.settings_include_prereleases_title),
			icon = R.drawable.ic_refresh,
			subtitle = preReleaseSubtitle,
			onClick = onOpenPreReleaseSheet
		)
		val priorityPreview = sourcePriorityOrder.take(3).map { com.apkup.ui.component.sourcePriorityLabel(it) }.joinToString(" → ") +
			if (sourcePriorityOrder.size > 3) " → …" else ""
		val healthNowMillis = System.currentTimeMillis()
		val hasHealthError = healthEntries.values.any { it.hasRecentError }
		val hasHealthLimit = healthEntries.values.any {
			it.isCooldownActive(healthNowMillis) ||
				(it.rateLimitRemaining == 0 && it.remainingRateLimitResetSeconds(healthNowMillis) > 0L)
		}
		val healthDotColor = when {
			hasHealthError -> MaterialTheme.colorScheme.error
			hasHealthLimit -> MaterialTheme.colorScheme.tertiary
			else -> ApkUpTheme.colors.success
		}
		val healthStatusText = when {
			hasHealthError -> stringResource(R.string.settings_source_health_pill_error)
			hasHealthLimit -> stringResource(R.string.settings_source_health_pill_limit)
			else -> stringResource(R.string.settings_source_health_pill_ready)
		}
		Surface(
			modifier = Modifier
				.fillMaxWidth()
				.clip(RoundedCornerShape(14.dp))
				.clickable(role = Role.Button, onClick = onOpenSourcePriorityHealthSheet),
			color = Color.Transparent
		) {
			Row(
				modifier = Modifier
					.fillMaxWidth()
					.heightIn(min = 48.dp)
					.padding(horizontal = 4.dp, vertical = 6.dp),
				verticalAlignment = Alignment.CenterVertically
			) {
				Box(
					modifier = Modifier
						.size(32.dp)
						.clip(RoundedCornerShape(10.dp))
						.background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)),
					contentAlignment = Alignment.Center
				) {
					Icon(
						imageVector = Icons.Rounded.SwapVert,
						contentDescription = null,
						tint = MaterialTheme.colorScheme.primary,
						modifier = Modifier.size(18.dp)
					)
				}
				Spacer(modifier = Modifier.width(10.dp))
				Column(
					modifier = Modifier.weight(1f),
					verticalArrangement = Arrangement.spacedBy(2.dp)
				) {
					Row(
						modifier = Modifier.fillMaxWidth(),
						verticalAlignment = Alignment.CenterVertically,
						horizontalArrangement = Arrangement.SpaceBetween
					) {
						Text(
							text = stringResource(R.string.settings_source_priority_status_title),
							style = MaterialTheme.typography.bodyMedium,
							fontWeight = FontWeight.Medium,
							color = MaterialTheme.colorScheme.onSurface,
							maxLines = 1,
							overflow = TextOverflow.Ellipsis,
							modifier = Modifier
								.weight(1f)
								.padding(end = 6.dp)
						)
						if (hasHealthError || hasHealthLimit) {
							Surface(
								shape = CircleShape,
								color = healthDotColor.copy(alpha = 0.14f)
							) {
								Row(
									modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
									verticalAlignment = Alignment.CenterVertically,
									horizontalArrangement = Arrangement.spacedBy(5.dp)
								) {
									Box(
										modifier = Modifier
											.size(6.dp)
											.clip(CircleShape)
											.background(healthDotColor)
									)
									Text(
										text = healthStatusText,
										style = MaterialTheme.typography.labelSmall,
										fontWeight = FontWeight.SemiBold,
										color = healthDotColor,
										maxLines = 1
									)
								}
							}
						}
					}
					Text(
						text = priorityPreview,
						style = MaterialTheme.typography.labelSmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis
					)
				}
				Spacer(modifier = Modifier.width(6.dp))
				Icon(
					imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
					contentDescription = null,
					tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
					modifier = Modifier.size(20.dp)
				)
			}
		}
	}
}

@Composable
private fun SettingsAutomationInstallSection(
	viewModel: SettingsViewModel,
	configRefreshKey: Int,
	shizukuEnabled: Boolean,
	shizukuStatus: ShizukuSetupStatus,
	rootEnabled: Boolean,
	rootAvailable: Boolean?,
	onOpenAutomationSheet: () -> Unit
) {
	val bgChecksEnabled = remember(configRefreshKey) { viewModel.getBackgroundChecksEnabled() }
	val selectedIntervalHours = remember(configRefreshKey) { viewModel.getBackgroundCheckIntervalHours() }
	val windowEnabled = remember(configRefreshKey) { viewModel.getAutoUpdateWindowEnabled() }
	val windowMode = remember(configRefreshKey) { viewModel.getAutoUpdateWindowMode() }
	val windowStartMins = remember(configRefreshKey) { viewModel.getAutoUpdateWindowStartMinutes() }
	val windowEndMins = remember(configRefreshKey) { viewModel.getAutoUpdateWindowEndMinutes() }
	val downloadWifiOnly = remember(configRefreshKey) { viewModel.getDownloadWifiOnly() }
	val bgCheckWifiOnly = remember(configRefreshKey) { viewModel.getBackgroundCheckWifiOnly() }

	val activePreset = remember(
		bgChecksEnabled,
		selectedIntervalHours,
		windowEnabled,
		windowMode,
		windowStartMins,
		windowEndMins,
		downloadWifiOnly,
		bgCheckWifiOnly,
		shizukuEnabled,
		shizukuStatus.isReady,
		rootEnabled,
		rootAvailable
	) {
		detectAutomationPreset(
			bgChecksEnabled = bgChecksEnabled,
			intervalHours = selectedIntervalHours,
			windowEnabled = windowEnabled,
			windowMode = windowMode,
			windowStartMinutes = windowStartMins,
			windowEndMinutes = windowEndMins,
			downloadWifiOnly = downloadWifiOnly,
			bgCheckWifiOnly = bgCheckWifiOnly,
			useShizuku = shizukuEnabled,
			shizukuReady = shizukuStatus.isReady,
			useRoot = rootEnabled,
			rootAvailable = rootAvailable
		)
	}

	val intervalLabels = mapOf(
		6 to R.string.settings_interval_6h,
		12 to R.string.settings_interval_12h,
		24 to R.string.settings_interval_24h,
		48 to R.string.settings_interval_48h,
		168 to R.string.settings_interval_7d
	)
	val intervalShort = if (bgChecksEnabled) {
		intervalLabels[selectedIntervalHours]?.let { stringResource(it) } ?: "${selectedIntervalHours}h"
	} else {
		stringResource(R.string.settings_automation_preset_manual)
	}
	val networkShort = if (downloadWifiOnly) {
		stringResource(R.string.settings_automation_summary_wifi_only)
	} else {
		stringResource(R.string.settings_automation_summary_all_networks)
	}
	val installShort = when (resolveCurrentInstallMethod(
		useShizuku = shizukuEnabled,
		shizukuReady = shizukuStatus.isReady,
		useRoot = rootEnabled,
		rootAvailable = rootAvailable
	)) {
		SilentInstallMethod.SHIZUKU -> "Shizuku"
		SilentInstallMethod.ROOT -> "Root (su)"
		SilentInstallMethod.STANDARD -> stringResource(R.string.settings_automation_install_standard)
	}
	val presetBadgeText = when (activePreset) {
		AutomationPreset.MANUAL -> stringResource(R.string.settings_automation_preset_manual)
		AutomationPreset.BALANCED -> stringResource(R.string.settings_automation_preset_balanced)
		AutomationPreset.FULL_AUTO -> stringResource(R.string.settings_automation_preset_full_auto)
		AutomationPreset.CUSTOM -> stringResource(R.string.settings_automation_preset_custom)
	}

	SettingsSection(stringResource(R.string.settings_section_automation_install)) {
		Surface(
			modifier = Modifier
				.fillMaxWidth()
				.clip(RoundedCornerShape(14.dp))
				.clickable(role = Role.Button, onClick = onOpenAutomationSheet),
			color = Color.Transparent
		) {
			Row(
				modifier = Modifier
					.fillMaxWidth()
					.heightIn(min = 52.dp)
					.padding(horizontal = 4.dp, vertical = 6.dp),
				verticalAlignment = Alignment.CenterVertically
			) {
				Box(
					modifier = Modifier
						.size(34.dp)
						.clip(RoundedCornerShape(10.dp))
						.background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)),
					contentAlignment = Alignment.Center
				) {
					Icon(
						painter = painterResource(R.drawable.ic_install),
						contentDescription = null,
						tint = MaterialTheme.colorScheme.primary,
						modifier = Modifier.size(18.dp)
					)
				}
				Spacer(modifier = Modifier.width(10.dp))
				Column(
					modifier = Modifier.weight(1f),
					verticalArrangement = Arrangement.spacedBy(2.dp)
				) {
					Row(
						modifier = Modifier.fillMaxWidth(),
						verticalAlignment = Alignment.CenterVertically,
						horizontalArrangement = Arrangement.SpaceBetween
					) {
						Text(
							text = stringResource(R.string.settings_section_automation_install),
							style = MaterialTheme.typography.bodyMedium,
							fontWeight = FontWeight.Medium,
							color = MaterialTheme.colorScheme.onSurface,
							maxLines = 1,
							overflow = TextOverflow.Ellipsis,
							modifier = Modifier
								.weight(1f)
								.padding(end = 6.dp)
						)
						if (activePreset != AutomationPreset.CUSTOM) {
							Surface(
								shape = CircleShape,
								color = MaterialTheme.colorScheme.primaryContainer
							) {
								Text(
									text = presetBadgeText,
									style = MaterialTheme.typography.labelSmall,
									fontWeight = FontWeight.SemiBold,
									color = MaterialTheme.colorScheme.onPrimaryContainer,
									maxLines = 1,
									modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
								)
							}
						}
					}
					Text(
						text = "$intervalShort · $networkShort · $installShort",
						style = MaterialTheme.typography.labelSmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						maxLines = 2,
						overflow = TextOverflow.Ellipsis
					)
				}
				Spacer(modifier = Modifier.width(6.dp))
				Icon(
					imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
					contentDescription = null,
					tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
					modifier = Modifier.size(20.dp)
				)
			}
		}

		if (shizukuEnabled && (!shizukuStatus.isBinderRunning || !shizukuStatus.isPermissionGranted)) {
			val isBinderMissing = !shizukuStatus.isBinderRunning
			ApkUpActionSurface(
				onClick = { viewModel.openShizukuSetupSheet() },
				modifier = Modifier
					.fillMaxWidth()
					.padding(vertical = 4.dp),
				shape = RoundedCornerShape(16.dp),
				color = MaterialTheme.colorScheme.errorContainer,
				border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f))
			) {
				Row(
					modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(10.dp)
				) {
					Icon(
						imageVector = Icons.Default.Warning,
						contentDescription = null,
						tint = MaterialTheme.colorScheme.error,
						modifier = Modifier.size(22.dp)
					)
					Column(modifier = Modifier.weight(1f)) {
						Text(
							text = stringResource(
								if (isBinderMissing) R.string.shizuku_status_not_running
								else R.string.shizuku_status_missing_permission
							),
							style = MaterialTheme.typography.titleSmall,
							fontWeight = FontWeight.Bold,
							color = MaterialTheme.colorScheme.onErrorContainer
						)
						Text(
							text = stringResource(
								if (isBinderMissing) R.string.shizuku_step2_desc_missing
								else R.string.shizuku_step3_desc_missing
							),
							style = MaterialTheme.typography.bodySmall,
							color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f)
						)
					}
				}
			}
		}

		if (rootEnabled && rootAvailable == false) {
			ApkUpActionSurface(
				onClick = { viewModel.refreshRootStatus() },
				modifier = Modifier
					.fillMaxWidth()
					.padding(vertical = 4.dp),
				shape = RoundedCornerShape(16.dp),
				color = MaterialTheme.colorScheme.errorContainer,
				border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f))
			) {
				Row(
					modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(10.dp)
				) {
					Icon(
						imageVector = Icons.Default.Warning,
						contentDescription = null,
						tint = MaterialTheme.colorScheme.error,
						modifier = Modifier.size(22.dp)
					)
					Column(modifier = Modifier.weight(1f)) {
						Text(
							text = stringResource(R.string.warning_root_title),
							style = MaterialTheme.typography.titleSmall,
							fontWeight = FontWeight.Bold,
							color = MaterialTheme.colorScheme.onErrorContainer
						)
						Text(
							text = stringResource(R.string.warning_root_subtitle),
							style = MaterialTheme.typography.bodySmall,
							color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f)
						)
					}
				}
			}
		}
	}
}

@Composable
private fun SettingsAdvancedSection(
	viewModel: SettingsViewModel,
	appsViewModel: AppsViewModel,
	updatesViewModel: UpdatesViewModel,
	configRefreshKey: Int,
	onRefreshConfig: () -> Unit,
	isAdvancedExpanded: Boolean,
	onToggleAdvancedExpanded: () -> Unit,
	isAccessibleUi: Boolean,
	showSystemAppsLive: Boolean,
	ignoredApps: List<String>,
	ignoredVersions: List<IgnoredVersionEntry>,
	highlightPermissions: Boolean,
	isPermissionsExpanded: Boolean,
	onTogglePermissionsExpanded: () -> Unit,
	allPermissionsGranted: Boolean,
	isBatteryIgnoring: Boolean,
	notificationBlockState: SessionInstaller.NotificationBlockState,
	hasInstallPermission: Boolean,
	hasUsageStatsPermission: Boolean,
	showUsageRestrictedHelp: Boolean,
	openBatterySettings: () -> Unit,
	openNotificationSettings: () -> Unit,
	onOpenUsageAccessSettings: () -> Unit,
	onOpenAppDetailsSettings: () -> Unit,
	customDownloadFolderUri: String,
	exportSuccessWaveTick: Int,
	agentAutomationMasterEnabled: Boolean,
	broadcastAutomationEnabled: Boolean,
	onOpenAgentAutomationHub: () -> Unit,
	onPickDownloadFolder: () -> Unit,
	onOpenIgnoredSheet: () -> Unit,
	onOpenBackupHub: () -> Unit
) {
	Surface(
		modifier = Modifier.fillMaxWidth(),
		shape = RoundedCornerShape(20.dp),
		color = MaterialTheme.colorScheme.surfaceContainerLow
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.padding(14.dp),
			verticalArrangement = Arrangement.spacedBy(10.dp)
		) {
			val advancedStateDesc = stringResource(
				if (isAdvancedExpanded) R.string.a11y_state_expanded else R.string.a11y_state_collapsed
			)
			Row(
				modifier = Modifier
					.fillMaxWidth()
					.heightIn(min = 48.dp)
					.clip(RoundedCornerShape(12.dp))
					.clickable(role = Role.Button, onClick = onToggleAdvancedExpanded)
					.semantics(mergeDescendants = true) {
						heading()
						stateDescription = advancedStateDesc
					}
					.padding(vertical = 4.dp),
				verticalAlignment = CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(10.dp)
			) {
				Box(
					modifier = Modifier
						.size(36.dp)
						.clip(RoundedCornerShape(10.dp))
						.background(MaterialTheme.colorScheme.surfaceContainerHigh),
					contentAlignment = Alignment.Center
				) {
					Icon(
						painter = painterResource(R.drawable.ic_system),
						contentDescription = null,
						tint = MaterialTheme.colorScheme.primary,
						modifier = Modifier.size(20.dp)
					)
				}
				Column(modifier = Modifier.weight(1f)) {
					Text(
						text = stringResource(R.string.settings_advanced_section),
						style = MaterialTheme.typography.titleSmall,
						fontWeight = FontWeight.SemiBold,
						color = MaterialTheme.colorScheme.onSurface
					)
					Text(
						text = stringResource(R.string.settings_advanced_subtitle),
						style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant
					)
				}
				if (isAccessibleUi) {
					Text(
						text = stringResource(if (isAdvancedExpanded) R.string.a11y_action_collapse else R.string.a11y_action_expand),
						style = MaterialTheme.typography.labelMedium,
						fontWeight = FontWeight.Bold,
						color = MaterialTheme.colorScheme.primary
					)
				}
				val advancedChevronRotation by animateFloatAsState(
					targetValue = if (isAdvancedExpanded) 180f else 0f,
					animationSpec = if (ApkUpTheme.isReducedMotion) tween(60) else spring(stiffness = Spring.StiffnessMediumLow),
					label = "advanced_chevron"
				)
				Icon(
					imageVector = Icons.Default.KeyboardArrowDown,
					contentDescription = null,
					tint = MaterialTheme.colorScheme.onSurfaceVariant,
					modifier = Modifier
						.size(22.dp)
						.graphicsLayer { rotationZ = advancedChevronRotation }
				)
			}

			AnimatedVisibility(
				visible = isAdvancedExpanded,
				enter = expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
				exit = shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
			) {
				Column(
					modifier = Modifier.fillMaxWidth(),
					verticalArrangement = Arrangement.spacedBy(14.dp)
				) {
					Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
						Text(
							text = stringResource(R.string.settings_section_app_management),
							style = MaterialTheme.typography.labelLarge,
							fontWeight = FontWeight.Bold,
							color = MaterialTheme.colorScheme.primary,
							modifier = Modifier.semantics { heading() }
						)
						SwitchSetting(
							getValue = { showSystemAppsLive },
							setValue = { show ->
								viewModel.onShowSystemAppsChanged(
									show = show,
									appsViewModel = appsViewModel,
									updatesViewModel = updatesViewModel
								)
							},
							text = stringResource(R.string.settings_show_system_apps),
							icon = R.drawable.ic_system,
							subtitle = stringResource(R.string.settings_show_system_apps_desc)
						)
						val hasAnyIgnored = ignoredApps.isNotEmpty() || ignoredVersions.isNotEmpty()
						NavigationSettingItem(
							title = stringResource(R.string.settings_ignored_combined_title),
							subtitle = if (!hasAnyIgnored) {
								stringResource(R.string.hidden_apps_none)
							} else {
								stringResource(
									R.string.settings_ignored_combined_subtitle,
									ignoredApps.size,
									ignoredVersions.size
								)
							},
							icon = R.drawable.ic_visible_off,
							badgeText = null,
							onClick = onOpenIgnoredSheet
						)
					}

					HorizontalDivider(
						thickness = 1.dp,
						color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
					)

					SettingsAdvancedPermissionsBlock(
						highlightPermissions = highlightPermissions,
						isPermissionsExpanded = isPermissionsExpanded,
						onTogglePermissionsExpanded = onTogglePermissionsExpanded,
						allPermissionsGranted = allPermissionsGranted,
						isBatteryIgnoring = isBatteryIgnoring,
						notificationBlockState = notificationBlockState,
						hasInstallPermission = hasInstallPermission,
						hasUsageStatsPermission = hasUsageStatsPermission,
						showUsageRestrictedHelp = showUsageRestrictedHelp,
						openBatterySettings = openBatterySettings,
						openNotificationSettings = openNotificationSettings,
						onOpenUsageAccessSettings = onOpenUsageAccessSettings,
						onOpenAppDetailsSettings = onOpenAppDetailsSettings
					)

					HorizontalDivider(
						thickness = 1.dp,
						color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
					)

					SettingsAdvancedStorageBlock(
						viewModel = viewModel,
						customDownloadFolderUri = customDownloadFolderUri,
						configRefreshKey = configRefreshKey,
						onRefreshConfig = onRefreshConfig,
						onPickDownloadFolder = onPickDownloadFolder
					)

					HorizontalDivider(
						thickness = 1.dp,
						color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
					)

					SettingsAdvancedAgentAutomationBlock(
						masterEnabled = agentAutomationMasterEnabled,
						broadcastAutomationEnabled = broadcastAutomationEnabled,
						onOpenAgentAutomationHub = onOpenAgentAutomationHub
					)

					HorizontalDivider(
						color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
					)

					SettingsAdvancedBackupBlock(
						exportSuccessWaveTick = exportSuccessWaveTick,
						onOpenBackupHub = onOpenBackupHub
					)
				}
			}
		}
	}
}

@Composable
private fun SettingsAdvancedPermissionsBlock(
	highlightPermissions: Boolean,
	isPermissionsExpanded: Boolean,
	onTogglePermissionsExpanded: () -> Unit,
	allPermissionsGranted: Boolean,
	isBatteryIgnoring: Boolean,
	notificationBlockState: SessionInstaller.NotificationBlockState,
	hasInstallPermission: Boolean,
	hasUsageStatsPermission: Boolean,
	showUsageRestrictedHelp: Boolean,
	openBatterySettings: () -> Unit,
	openNotificationSettings: () -> Unit,
	onOpenUsageAccessSettings: () -> Unit,
	onOpenAppDetailsSettings: () -> Unit
) {
	val context = LocalContext.current
	val highlightAlpha by animateFloatAsState(
		targetValue = if (highlightPermissions) 1f else 0f,
		animationSpec = tween(durationMillis = 450),
		label = "permissions_highlight"
	)
	Column(
		modifier = Modifier
			.fillMaxWidth()
			.then(
				if (highlightAlpha > 0f) {
					Modifier
						.clip(RoundedCornerShape(16.dp))
						.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f * highlightAlpha))
						.border(
							width = (1.5 * highlightAlpha).dp,
							color = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f * highlightAlpha),
							shape = RoundedCornerShape(16.dp)
						)
				} else {
					Modifier
				}
			)
			.padding(
				horizontal = (6 * highlightAlpha).dp,
				vertical = 2.dp + (4 * highlightAlpha).dp
			),
		verticalArrangement = Arrangement.spacedBy(8.dp)
	) {
		val permissionsStateDesc = stringResource(
			if (isPermissionsExpanded) R.string.a11y_state_expanded else R.string.a11y_state_collapsed
		)
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.clip(RoundedCornerShape(12.dp))
				.clickable(role = Role.Button, onClick = onTogglePermissionsExpanded)
				.semantics(mergeDescendants = true) {
					heading()
					stateDescription = permissionsStateDesc
				}
				.padding(horizontal = 4.dp, vertical = 6.dp),
			verticalAlignment = CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(8.dp)
		) {
			Text(
				text = stringResource(R.string.settings_section_system_permissions),
				style = MaterialTheme.typography.labelLarge,
				fontWeight = FontWeight.Bold,
				color = MaterialTheme.colorScheme.primary,
				modifier = Modifier.weight(1f)
			)
			if (allPermissionsGranted) {
				Surface(
					shape = CircleShape,
					color = ApkUpTheme.colors.successContainer
				) {
					Row(
						modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
						verticalAlignment = CenterVertically,
						horizontalArrangement = Arrangement.spacedBy(4.dp)
					) {
						Icon(
							imageVector = Icons.Default.Check,
							contentDescription = null,
							tint = ApkUpTheme.colors.onSuccessContainer,
							modifier = Modifier.size(13.dp)
						)
						Text(
							text = stringResource(R.string.settings_permissions_all_granted),
							style = MaterialTheme.typography.labelSmall,
							fontWeight = FontWeight.SemiBold,
							color = ApkUpTheme.colors.onSuccessContainer
						)
					}
				}
			}
			val permissionsChevronRotation by animateFloatAsState(
				targetValue = if (isPermissionsExpanded) 180f else 0f,
				animationSpec = if (ApkUpTheme.isReducedMotion) tween(60) else spring(stiffness = Spring.StiffnessMediumLow),
				label = "permissions_chevron"
			)
			Icon(
				imageVector = Icons.Default.KeyboardArrowDown,
				contentDescription = null,
				tint = MaterialTheme.colorScheme.onSurfaceVariant,
				modifier = Modifier
					.size(20.dp)
					.graphicsLayer { rotationZ = permissionsChevronRotation }
			)
		}
		AnimatedVisibility(
			visible = isPermissionsExpanded,
			enter = expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
			exit = shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
		) {
			Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
				PermissionSettingItem(
					title = stringResource(R.string.settings_battery_optimization),
					subtitle = stringResource(
						if (isBatteryIgnoring) R.string.settings_battery_optimization_exempted
						else R.string.settings_battery_optimization_optimized
					),
					iconRes = R.drawable.ic_battery,
					isGranted = isBatteryIgnoring,
					statusText = stringResource(
						if (isBatteryIgnoring) R.string.settings_status_exempted
						else R.string.settings_status_optimized
					),
					onClick = openBatterySettings
				)
				PermissionSettingItem(
					title = stringResource(R.string.settings_notifications),
					subtitle = stringResource(
						when (notificationBlockState) {
							SessionInstaller.NotificationBlockState.ALLOWED -> R.string.settings_notifications_enabled
							SessionInstaller.NotificationBlockState.CONFIRM_CHANNEL_BLOCKED -> R.string.settings_notifications_confirm_channel_blocked
							SessionInstaller.NotificationBlockState.APP_NOTIFICATIONS_DISABLED -> R.string.settings_notifications_disabled
						}
					),
					iconRes = R.drawable.ic_notifications,
					isGranted = notificationBlockState == SessionInstaller.NotificationBlockState.ALLOWED,
					statusText = stringResource(
						when (notificationBlockState) {
							SessionInstaller.NotificationBlockState.ALLOWED -> R.string.settings_status_active
							SessionInstaller.NotificationBlockState.CONFIRM_CHANNEL_BLOCKED -> R.string.settings_status_blocked
							SessionInstaller.NotificationBlockState.APP_NOTIFICATIONS_DISABLED -> R.string.settings_status_disabled
						}
					),
					onClick = openNotificationSettings
				)
				PermissionSettingItem(
					title = stringResource(R.string.settings_install_unknown_apps),
					subtitle = stringResource(
						if (hasInstallPermission) R.string.settings_install_unknown_apps_allowed
						else R.string.settings_install_unknown_apps_denied
					),
					iconRes = R.drawable.ic_install,
					isGranted = hasInstallPermission,
					statusText = stringResource(
						if (hasInstallPermission) R.string.settings_status_allowed
						else R.string.settings_status_blocked
					),
					onClick = { openInstallUnknownAppsSettings(context) }
				)
				PermissionSettingItem(
					title = stringResource(R.string.settings_usage_access_title),
					subtitle = stringResource(
						if (hasUsageStatsPermission) R.string.settings_usage_access_subtitle_granted
						else R.string.settings_usage_access_subtitle_optional
					),
					iconRes = R.drawable.ic_storage,
					isGranted = hasUsageStatsPermission,
					statusText = stringResource(
						if (hasUsageStatsPermission) R.string.settings_status_allowed
						else R.string.settings_status_optional
					),
					isOptional = true,
					onClick = onOpenUsageAccessSettings
				)
				AnimatedVisibility(
					visible = showUsageRestrictedHelp && !hasUsageStatsPermission,
					enter = if (ApkUpTheme.isReducedMotion) androidx.compose.animation.EnterTransition.None
						else expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
					exit = if (ApkUpTheme.isReducedMotion) androidx.compose.animation.ExitTransition.None
						else shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
				) {
					RestrictedSettingsHelperCard(onOpenAppInfo = onOpenAppDetailsSettings)
				}
			}
		}
	}
}

@Composable
private fun SettingsAdvancedStorageBlock(
	viewModel: SettingsViewModel,
	customDownloadFolderUri: String,
	configRefreshKey: Int,
	onRefreshConfig: () -> Unit,
	onPickDownloadFolder: () -> Unit
) {
	val context = LocalContext.current
	val hasCustomFolderWritePermission = remember(customDownloadFolderUri, configRefreshKey) {
		customDownloadFolderUri.isBlank() ||
			DownloadStorageManager.hasPersistedSafWritePermission(context, customDownloadFolderUri)
	}
	Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
		Text(
			text = stringResource(R.string.settings_section_apk_download_folder),
			style = MaterialTheme.typography.labelLarge,
			fontWeight = FontWeight.Bold,
			color = MaterialTheme.colorScheme.primary
		)
		Text(
			text = DownloadStorageManager.resolveSafFolderDisplayName(customDownloadFolderUri),
			style = MaterialTheme.typography.bodySmall,
			fontWeight = FontWeight.Medium,
			color = MaterialTheme.colorScheme.onSurface
		)
		if (customDownloadFolderUri.isNotBlank() && !hasCustomFolderWritePermission) {
			Text(
				text = stringResource(R.string.settings_apk_download_folder_permission_missing),
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.error
			)
		}
		Text(
			text = stringResource(R.string.settings_apk_download_folder_desc),
			style = MaterialTheme.typography.bodySmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant
		)
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(top = 4.dp),
			horizontalArrangement = Arrangement.spacedBy(10.dp),
			verticalAlignment = CenterVertically
		) {
			FilledTonalButton(
				onClick = onPickDownloadFolder,
				modifier = Modifier.weight(1f),
				shape = CircleShape
			) {
				Icon(
					painter = painterResource(R.drawable.ic_download),
					contentDescription = null,
					modifier = Modifier.size(16.dp)
				)
				Spacer(modifier = Modifier.width(6.dp))
				Text(
					text = stringResource(R.string.action_choose_folder),
					maxLines = 1,
					overflow = TextOverflow.Ellipsis
				)
			}
			if (customDownloadFolderUri.isNotBlank()) {
				OutlinedButton(
					onClick = {
						DownloadStorageManager.releasePersistedSafPermission(context, customDownloadFolderUri)
						viewModel.setCustomDownloadFolderUri("")
						onRefreshConfig()
					},
					modifier = Modifier.weight(1f),
					shape = CircleShape
				) {
					Text(
						text = stringResource(R.string.action_reset_default_folder),
						maxLines = 1,
						overflow = TextOverflow.Ellipsis
					)
				}
			}
		}
	}
}

@Composable
private fun SettingsAdvancedBackupBlock(
	exportSuccessWaveTick: Int,
	onOpenBackupHub: () -> Unit
) {
	val isReducedMotionExport = ApkUpTheme.isReducedMotion
	val exportWaveProgress = remember { Animatable(1f) }
	LaunchedEffect(exportSuccessWaveTick) {
		if (exportSuccessWaveTick > 0 && !isReducedMotionExport) {
			exportWaveProgress.snapTo(0f)
			exportWaveProgress.animateTo(
				targetValue = 1f,
				animationSpec = tween(durationMillis = 850, easing = FastOutSlowInEasing)
			)
		}
	}
	val exportWaveColor = MaterialTheme.colorScheme.primary
	Column(
		verticalArrangement = Arrangement.spacedBy(8.dp),
		modifier = Modifier
			.clip(RoundedCornerShape(14.dp))
			.drawWithContent {
				drawContent()
				val p = exportWaveProgress.value
				if (!isReducedMotionExport && p < 1f) {
					val sweepX = size.width * (p * 1.4f - 0.2f)
					val alpha = (1f - p).coerceIn(0f, 1f) * 0.24f
					drawRect(
						brush = Brush.linearGradient(
							colors = listOf(
								Color.Transparent,
								exportWaveColor.copy(alpha = alpha),
								Color.Transparent
							),
							start = Offset(sweepX - size.width * 0.2f, 0f),
							end = Offset(sweepX + size.width * 0.2f, size.height)
						)
					)
				}
			}
	) {
		Text(
			text = stringResource(R.string.settings_backup_hub_title),
			style = MaterialTheme.typography.labelLarge,
			fontWeight = FontWeight.Bold,
			color = MaterialTheme.colorScheme.primary
		)
		Text(
			text = stringResource(R.string.settings_backup_description),
			style = MaterialTheme.typography.bodySmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant
		)
		ApkUpActionSurface(
			onClick = onOpenBackupHub,
			shape = RoundedCornerShape(14.dp),
			color = MaterialTheme.colorScheme.surfaceContainerHigh,
			modifier = Modifier
				.fillMaxWidth()
				.heightIn(min = 52.dp)
		) {
			Row(
				modifier = Modifier
					.fillMaxWidth()
					.padding(horizontal = 14.dp, vertical = 12.dp),
				verticalAlignment = CenterVertically,
				horizontalArrangement = Arrangement.SpaceBetween
			) {
				Column(
					modifier = Modifier
						.weight(1f)
						.padding(end = 10.dp),
					verticalArrangement = Arrangement.spacedBy(2.dp)
				) {
					Text(
						text = stringResource(R.string.settings_backup_hub_title),
						style = MaterialTheme.typography.bodyMedium,
						fontWeight = FontWeight.SemiBold,
						color = MaterialTheme.colorScheme.onSurface
					)
					Text(
						text = stringResource(R.string.settings_backup_hub_subtitle),
						style = MaterialTheme.typography.labelSmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						maxLines = 2,
						overflow = TextOverflow.Ellipsis
					)
				}
				Icon(
					imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
					contentDescription = null,
					tint = MaterialTheme.colorScheme.onSurfaceVariant
				)
			}
		}
	}
}

@Composable
private fun SettingsAdvancedAgentAutomationBlock(
	masterEnabled: Boolean,
	broadcastAutomationEnabled: Boolean,
	onOpenAgentAutomationHub: () -> Unit
) {
	val statusText = when {
		broadcastAutomationEnabled && masterEnabled ->
			stringResource(R.string.settings_agent_automation_status_both)
		broadcastAutomationEnabled ->
			stringResource(R.string.settings_agent_automation_status_automation_only)
		masterEnabled ->
			stringResource(R.string.settings_agent_automation_status_ai_only)
		else ->
			stringResource(R.string.settings_agent_automation_status_off)
	}

	Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
		Text(
			text = stringResource(R.string.settings_agent_automation_section),
			style = MaterialTheme.typography.labelLarge,
			fontWeight = FontWeight.Bold,
			color = MaterialTheme.colorScheme.primary
		)
		Text(
			text = stringResource(R.string.settings_agent_automation_subtitle),
			style = MaterialTheme.typography.bodySmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant
		)
		ApkUpActionSurface(
			onClick = onOpenAgentAutomationHub,
			shape = RoundedCornerShape(14.dp),
			color = MaterialTheme.colorScheme.surfaceContainerHigh,
			modifier = Modifier
				.fillMaxWidth()
				.heightIn(min = 52.dp)
		) {
			Row(
				modifier = Modifier
					.fillMaxWidth()
					.padding(horizontal = 14.dp, vertical = 12.dp),
				verticalAlignment = CenterVertically,
				horizontalArrangement = Arrangement.SpaceBetween
			) {
				Column(
					modifier = Modifier
						.weight(1f)
						.padding(end = 10.dp),
					verticalArrangement = Arrangement.spacedBy(2.dp)
				) {
					Text(
						text = stringResource(R.string.settings_agent_automation_section),
						style = MaterialTheme.typography.bodyMedium,
						fontWeight = FontWeight.SemiBold,
						color = MaterialTheme.colorScheme.onSurface
					)
					Text(
						text = statusText,
						style = MaterialTheme.typography.labelSmall,
						color = if (broadcastAutomationEnabled || masterEnabled) {
							MaterialTheme.colorScheme.primary
						} else {
							MaterialTheme.colorScheme.onSurfaceVariant
						},
						maxLines = 1,
						overflow = TextOverflow.Ellipsis
					)
				}
				Icon(
					imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
					contentDescription = null,
					tint = MaterialTheme.colorScheme.onSurfaceVariant
				)
			}
		}
	}
}

@Composable
internal fun SettingsAgentAutomationContent(
	masterEnabled: Boolean,
	broadcastAutomationEnabled: Boolean,
	readCheckEnabled: Boolean,
	interactiveAskEnabled: Boolean,
	installOnCommandEnabled: Boolean,
	permissionName: String,
	onMasterChanged: (Boolean) -> Unit,
	onBroadcastAutomationChanged: (Boolean) -> Unit,
	onReadCheckChanged: (Boolean) -> Unit,
	onInteractiveAskChanged: (Boolean) -> Unit,
	onInstallOnCommandChanged: (Boolean) -> Unit,
	onCopyPermission: () -> Unit,
	onOpenAutomationWiki: () -> Unit = {},
	onOpenAiWiki: () -> Unit = {}
) {
	var copiedRecently by remember { mutableStateOf(false) }
	LaunchedEffect(copiedRecently) {
		if (copiedRecently) {
			delay(2000L)
			copiedRecently = false
		}
	}
	val isReducedMotion = ApkUpTheme.isReducedMotion
	val anyExternalControlEnabled = broadcastAutomationEnabled || masterEnabled
	val actionsShownAnnouncement = stringResource(R.string.a11y_agent_automation_actions_shown)
	val installWarningAnnouncement = stringResource(R.string.a11y_agent_automation_install_warning_active)
	var prevAnyExternalControlEnabled by remember { mutableStateOf(anyExternalControlEnabled) }
	var prevInstallOnCommandEnabled by remember { mutableStateOf(installOnCommandEnabled) }
	var liveStatusAnnouncement by remember { mutableStateOf<String?>(null) }

	LaunchedEffect(anyExternalControlEnabled, installOnCommandEnabled) {
		when {
			!prevAnyExternalControlEnabled && anyExternalControlEnabled -> {
				liveStatusAnnouncement = actionsShownAnnouncement
			}
			!prevInstallOnCommandEnabled && installOnCommandEnabled -> {
				liveStatusAnnouncement = installWarningAnnouncement
			}
		}
		prevAnyExternalControlEnabled = anyExternalControlEnabled
		prevInstallOnCommandEnabled = installOnCommandEnabled
	}

	Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
		StatusAnnouncementRegion(
			announcement = liveStatusAnnouncement,
			mode = LiveRegionMode.Polite
		)
		Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
			Text(
				text = stringResource(R.string.settings_agent_automation_section),
				style = MaterialTheme.typography.titleLarge,
				fontWeight = FontWeight.Bold,
				color = MaterialTheme.colorScheme.onSurface,
				modifier = Modifier.semantics { heading() }
			)
			Text(
				text = stringResource(R.string.settings_agent_automation_subtitle),
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant
			)
		}

		// 1. Primary section: External Automation (Tasker, MacroDroid, Home Assistant)
		Surface(
			shape = RoundedCornerShape(16.dp),
			color = MaterialTheme.colorScheme.surfaceContainerHigh,
			modifier = Modifier.fillMaxWidth()
		) {
			Column(
				modifier = Modifier
					.fillMaxWidth()
					.padding(14.dp),
				verticalArrangement = Arrangement.spacedBy(10.dp)
			) {
				Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
					Text(
						text = stringResource(R.string.settings_agent_automation_card_automation_title),
						style = MaterialTheme.typography.titleSmall,
						fontWeight = FontWeight.Bold,
						color = MaterialTheme.colorScheme.primary,
						modifier = Modifier.semantics { heading() }
					)
					Text(
						text = stringResource(R.string.settings_agent_automation_card_automation_tools),
						style = MaterialTheme.typography.labelSmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant
					)
				}

				SwitchSetting(
					getValue = { broadcastAutomationEnabled },
					setValue = onBroadcastAutomationChanged,
					text = stringResource(R.string.settings_agent_automation_broadcast_title),
					icon = R.drawable.ic_system,
					subtitle = stringResource(R.string.settings_agent_automation_broadcast_desc)
				)

				AnimatedVisibility(
					visible = broadcastAutomationEnabled,
					enter = if (isReducedMotion) androidx.compose.animation.EnterTransition.None else expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
					exit = if (isReducedMotion) androidx.compose.animation.ExitTransition.None else shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
				) {
					val copyPermissionActionLabel = stringResource(R.string.settings_agent_automation_permission_copy_action)
					val copiedPermissionStateDesc = stringResource(R.string.settings_agent_automation_permission_copied, permissionName)
					Column(
						modifier = Modifier.fillMaxWidth(),
						verticalArrangement = Arrangement.spacedBy(8.dp)
					) {
						Surface(
							onClick = {
								copiedRecently = true
								onCopyPermission()
							},
							shape = RoundedCornerShape(12.dp),
							color = MaterialTheme.colorScheme.surfaceContainerHighest,
							modifier = Modifier
								.fillMaxWidth()
								.heightIn(min = 48.dp)
								.semantics {
									role = Role.Button
									liveRegion = LiveRegionMode.Polite
									onClick(label = copyPermissionActionLabel, action = null)
									if (copiedRecently) {
										stateDescription = copiedPermissionStateDesc
									}
								}
						) {
							Row(
								modifier = Modifier
									.fillMaxWidth()
									.padding(horizontal = 12.dp, vertical = 10.dp),
								horizontalArrangement = Arrangement.SpaceBetween,
								verticalAlignment = CenterVertically
							) {
								Column(
									modifier = Modifier
										.weight(1f)
										.padding(end = 8.dp),
									verticalArrangement = Arrangement.spacedBy(2.dp)
								) {
									Text(
										text = stringResource(R.string.settings_agent_automation_permission_label),
										style = MaterialTheme.typography.labelSmall,
										color = MaterialTheme.colorScheme.onSurfaceVariant
									)
									Text(
										text = permissionName,
										style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
										color = MaterialTheme.colorScheme.onSurface,
										maxLines = 1,
										overflow = TextOverflow.Ellipsis
									)
								}
								Icon(
									imageVector = if (copiedRecently) Icons.Filled.Check else Icons.Rounded.ContentCopy,
									contentDescription = null,
									tint = if (copiedRecently) {
										MaterialTheme.colorScheme.primary
									} else {
										MaterialTheme.colorScheme.onSurfaceVariant
									},
									modifier = Modifier.size(18.dp)
								)
							}
						}
						Text(
							text = stringResource(R.string.settings_agent_automation_permission_hint, permissionName),
							style = MaterialTheme.typography.bodySmall,
							color = MaterialTheme.colorScheme.onSurfaceVariant
						)
					}
				}

				OutlinedButton(
					onClick = onOpenAutomationWiki,
					modifier = Modifier
						.fillMaxWidth()
						.heightIn(min = 48.dp)
				) {
					Icon(
						imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
						contentDescription = null,
						modifier = Modifier.size(16.dp)
					)
					Spacer(modifier = Modifier.width(8.dp))
					Text(text = stringResource(R.string.settings_agent_automation_wiki_automation_button))
				}
			}
		}

		// 2. Shared allowed actions (shown whenever Automation OR AI Assistants is active)
		AnimatedVisibility(
			visible = anyExternalControlEnabled,
			enter = if (isReducedMotion) androidx.compose.animation.EnterTransition.None else expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
			exit = if (isReducedMotion) androidx.compose.animation.ExitTransition.None else shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
		) {
			Surface(
				shape = RoundedCornerShape(16.dp),
				color = MaterialTheme.colorScheme.surfaceContainerHigh,
				modifier = Modifier.fillMaxWidth()
			) {
				Column(
					modifier = Modifier
						.fillMaxWidth()
						.padding(14.dp),
					verticalArrangement = Arrangement.spacedBy(8.dp)
				) {
					Text(
						text = stringResource(R.string.settings_agent_automation_card_actions_title),
						style = MaterialTheme.typography.titleSmall,
						fontWeight = FontWeight.Bold,
						color = MaterialTheme.colorScheme.primary,
						modifier = Modifier.semantics { heading() }
					)
					SwitchSetting(
						getValue = { readCheckEnabled },
						setValue = onReadCheckChanged,
						text = stringResource(R.string.settings_agent_automation_read_title),
						icon = R.drawable.ic_visible,
						subtitle = stringResource(R.string.settings_agent_automation_read_desc)
					)
					SwitchSetting(
						getValue = { interactiveAskEnabled },
						setValue = onInteractiveAskChanged,
						text = stringResource(R.string.settings_agent_automation_ask_title),
						icon = R.drawable.ic_open_in_new,
						subtitle = stringResource(R.string.settings_agent_automation_ask_desc)
					)
					SwitchSetting(
						getValue = { installOnCommandEnabled },
						setValue = onInstallOnCommandChanged,
						text = stringResource(R.string.settings_agent_automation_install_title),
						icon = R.drawable.ic_install,
						subtitle = stringResource(R.string.settings_agent_automation_install_desc)
					)

					val noteContainer = if (installOnCommandEnabled) {
						MaterialTheme.colorScheme.errorContainer
					} else {
						MaterialTheme.colorScheme.surfaceContainer
					}
					val noteContent = if (installOnCommandEnabled) {
						MaterialTheme.colorScheme.onErrorContainer
					} else {
						MaterialTheme.colorScheme.onSurfaceVariant
					}
					Surface(
						shape = RoundedCornerShape(12.dp),
						color = noteContainer,
						modifier = Modifier.fillMaxWidth()
					) {
						Row(
							modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
							horizontalArrangement = Arrangement.spacedBy(10.dp),
							verticalAlignment = CenterVertically
						) {
							Icon(
								imageVector = if (installOnCommandEnabled) Icons.Filled.Warning else Icons.Filled.Info,
								contentDescription = null,
								tint = noteContent,
								modifier = Modifier.size(18.dp)
							)
							Text(
								text = stringResource(R.string.settings_agent_automation_security_note),
								style = MaterialTheme.typography.bodySmall,
								color = noteContent
							)
						}
					}
				}
			}
		}

		// 3. Secondary section: AI Assistants (Android 16+ AppFunctions — calmer styling + transparent status)
		Surface(
			shape = RoundedCornerShape(16.dp),
			color = MaterialTheme.colorScheme.surfaceContainer,
			border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
			modifier = Modifier.fillMaxWidth()
		) {
			Column(
				modifier = Modifier
					.fillMaxWidth()
					.padding(14.dp),
				verticalArrangement = Arrangement.spacedBy(10.dp)
			) {
				Row(
					modifier = Modifier.fillMaxWidth(),
					horizontalArrangement = Arrangement.SpaceBetween,
					verticalAlignment = CenterVertically
				) {
					Text(
						text = stringResource(R.string.settings_agent_automation_card_ai_title),
						style = MaterialTheme.typography.titleSmall,
						fontWeight = FontWeight.SemiBold,
						color = MaterialTheme.colorScheme.onSurface,
						modifier = Modifier
							.weight(1f)
							.padding(end = 8.dp)
							.semantics { heading() }
					)
					Surface(
						shape = RoundedCornerShape(8.dp),
						color = MaterialTheme.colorScheme.surfaceContainerHighest
					) {
						Text(
							text = stringResource(R.string.settings_agent_automation_card_ai_badge),
							style = MaterialTheme.typography.labelSmall,
							color = MaterialTheme.colorScheme.onSurfaceVariant,
							modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
						)
					}
				}

				Surface(
					shape = RoundedCornerShape(12.dp),
					color = MaterialTheme.colorScheme.surfaceContainerLow,
					modifier = Modifier.fillMaxWidth()
				) {
					Column(
						modifier = Modifier
							.fillMaxWidth()
							.padding(12.dp),
						verticalArrangement = Arrangement.spacedBy(6.dp)
					) {
						Text(
							text = buildAnnotatedString {
								withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)) {
									append(stringResource(R.string.settings_agent_automation_ai_works_label))
									append(" ")
								}
								append(stringResource(R.string.settings_agent_automation_ai_works_body))
							},
							style = MaterialTheme.typography.bodySmall,
							color = MaterialTheme.colorScheme.onSurfaceVariant
						)
						Text(
							text = buildAnnotatedString {
								withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)) {
									append(stringResource(R.string.settings_agent_automation_ai_limits_label))
									append(" ")
								}
								append(stringResource(R.string.settings_agent_automation_ai_limits_body))
							},
							style = MaterialTheme.typography.bodySmall,
							color = MaterialTheme.colorScheme.onSurfaceVariant
						)
						TextButton(
							onClick = onOpenAiWiki,
							contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
							modifier = Modifier.heightIn(min = 48.dp)
						) {
							Icon(
								imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
								contentDescription = null,
								modifier = Modifier.size(16.dp)
							)
							Spacer(modifier = Modifier.width(6.dp))
							Text(
								text = stringResource(R.string.settings_agent_automation_wiki_ai_button),
								style = MaterialTheme.typography.labelLarge
							)
						}
					}
				}

				SwitchSetting(
					getValue = { masterEnabled },
					setValue = onMasterChanged,
					text = stringResource(R.string.settings_agent_automation_master_title),
					icon = R.drawable.ic_system,
					subtitle = stringResource(R.string.settings_agent_automation_master_desc)
				)
			}
		}
	}
}

@Composable
private fun SettingsAboutSection(
	mainViewModel: MainViewModel,
	pullProgress: Float,
	snackBar: SnackBar,
	openCustomTab: (String) -> Unit,
	showSupportCommunitySheet: Boolean,
	onOpenSupportCommunitySheet: () -> Unit,
	onDismissSupportCommunitySheet: () -> Unit,
	onOpenChangelogSheet: () -> Unit
) {
	val viewModel: SettingsViewModel = koinViewModel()
	var showOpenSourceLicensesSheet by rememberSaveable { mutableStateOf(false) }

	Column(modifier = Modifier.fillMaxWidth()) {
		SettingsSection(stringResource(R.string.about)) {
			SettingsAboutHeroCard(snackBar = snackBar)
			SettingsAboutUpdateBentoGrid(
				mainViewModel = mainViewModel,
				onOpenChangelogSheet = onOpenChangelogSheet
			)
			SettingsAboutBetaRow(viewModel = viewModel)
			SettingsAboutLinksBentoRow(openCustomTab = openCustomTab)
			SettingsAboutSupportAndFooter(
				onOpenSupportCommunitySheet = onOpenSupportCommunitySheet,
				onOpenLicensesSheet = { showOpenSourceLicensesSheet = true }
			)
			if (showSupportCommunitySheet) {
				com.apkup.ui.component.SupportCommunityBottomSheet(
					onDismiss = onDismissSupportCommunitySheet
				)
			}
			if (showOpenSourceLicensesSheet) {
				com.apkup.ui.component.OpenSourceLicensesBottomSheet(
					onDismiss = { showOpenSourceLicensesSheet = false }
				)
			}
		}
		SettingsAboutOverscrollEasterEgg(pullProgress = pullProgress)
	}
}

@Composable
private fun SettingsAboutHeroCard(snackBar: SnackBar) {
	val context = LocalContext.current
	val haptic = LocalHapticFeedback.current
	val coroutineScope = rememberCoroutineScope()
	val resources = LocalResources.current
	var easterEggActiveUntil by remember { mutableLongStateOf(0L) }
	val isEasterEggActive = easterEggActiveUntil > System.currentTimeMillis()
	LaunchedEffect(easterEggActiveUntil) {
		if (easterEggActiveUntil > System.currentTimeMillis()) {
			val remaining = easterEggActiveUntil - System.currentTimeMillis()
			if (remaining > 0L) {
				delay(remaining)
			}
			easterEggActiveUntil = 0L
		}
	}
	val triggerEasterEgg: () -> Unit = remember(context, haptic) {
		{
			performHeartbeatHaptic(context, haptic)
			easterEggActiveUntil = System.currentTimeMillis() + 6500L
		}
	}
	val iconTapTimestamps = remember { mutableStateListOf<Long>() }

	Surface(
		modifier = Modifier.fillMaxWidth(),
		shape = RoundedCornerShape(20.dp),
		color = MaterialTheme.colorScheme.surfaceContainerHigh,
		border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.padding(top = 16.dp, bottom = 14.dp, start = 16.dp, end = 16.dp),
			horizontalAlignment = CenterHorizontally,
			verticalArrangement = Arrangement.spacedBy(4.dp)
		) {
			val iconInteractionSource = remember { MutableInteractionSource() }
			val isIconFocused by iconInteractionSource.collectIsFocusedAsState()
			Box(
				modifier = Modifier
					.size(52.dp)
					.clip(RoundedCornerShape(14.dp))
					.then(
						if (isIconFocused) {
							Modifier.border(
								width = 2.5.dp,
								color = MaterialTheme.colorScheme.primary,
								shape = RoundedCornerShape(14.dp)
							)
						} else {
							Modifier
						}
					)
					.clickable(
						interactionSource = iconInteractionSource,
						indication = null,
						role = Role.Button
					) {
						val now = System.currentTimeMillis()
						iconTapTimestamps.removeAll { now - it > 2500L }
						iconTapTimestamps.add(now)
						if (iconTapTimestamps.size >= 5) {
							iconTapTimestamps.clear()
							triggerEasterEgg()
						}
					},
				contentAlignment = Alignment.Center
			) {
				Icon(
					painter = painterResource(R.drawable.ic_launcher_background),
					contentDescription = null,
					tint = Color.Unspecified,
					modifier = Modifier.fillMaxSize()
				)
				Icon(
					painter = painterResource(R.drawable.ic_launcher_foreground),
					contentDescription = stringResource(R.string.app_name),
					tint = Color.Unspecified,
					modifier = Modifier.fillMaxSize()
				)
			}
			Spacer(modifier = Modifier.heightIn(min = 2.dp))
			AboutHeaderVersionRow(
				appName = stringResource(R.string.app_name),
				versionName = BuildConfig.VERSION_NAME,
				versionCode = BuildConfig.VERSION_CODE,
				onCopyFeedback = { payload ->
					snackBar.snackBar(
						coroutineScope,
						TextSnack(
							resources.getString(R.string.version_copied_snack, payload),
							visualType = com.apkup.data.snack.SnackVisualType.SUCCESS
						)
					)
				}
			)
			AnimatedContent(
				targetState = isEasterEggActive,
				transitionSpec = {
					(fadeIn(animationSpec = tween(400)) + scaleIn(initialScale = 0.85f, animationSpec = tween(400)))
						.togetherWith(fadeOut(animationSpec = tween(300)) + scaleOut(targetScale = 0.85f, animationSpec = tween(300)))
				},
				label = "AboutEasterEggTransform"
			) { active ->
				if (active) {
					val pulseScaleState = if (!ApkUpTheme.isReducedMotion) {
						val infiniteTransition = rememberInfiniteTransition(label = "HeartbeatPillPulse")
						infiniteTransition.animateFloat(
							initialValue = 1.0f,
							targetValue = 1.06f,
							animationSpec = infiniteRepeatable(
								animation = tween(650, easing = FastOutSlowInEasing),
								repeatMode = RepeatMode.Reverse
							),
							label = "HeartbeatPillScale"
						)
					} else {
						null
					}
					Surface(
						shape = RoundedCornerShape(50),
						color = MaterialTheme.colorScheme.primaryContainer,
						modifier = Modifier
							.graphicsLayer {
								val scale = pulseScaleState?.value ?: 1.0f
								scaleX = scale
								scaleY = scale
							}
							.padding(vertical = 2.dp)
					) {
						Text(
							text = "n² \u2764\uFE0F\u200D\uD83D\uDD25",
							style = MaterialTheme.typography.labelLarge,
							fontWeight = FontWeight.Bold,
							color = MaterialTheme.colorScheme.onPrimaryContainer,
							modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
						)
					}
				} else {
					Box(
						modifier = Modifier.pointerInput(triggerEasterEgg) {
							awaitEachGesture {
								awaitFirstDown(requireUnconsumed = false)
								val passed = withTimeoutOrNull(2000L) {
									waitForUpOrCancellation()
								}
								if (passed == null) {
									triggerEasterEgg()
									waitForUpOrCancellation()
								}
							}
						},
						contentAlignment = Alignment.Center
					) {
						Text(
							text = stringResource(R.string.about_copyright),
							style = MaterialTheme.typography.bodySmall,
							fontWeight = FontWeight.Medium,
							color = MaterialTheme.colorScheme.onSurface
						)
					}
				}
			}
			Text(
				text = stringResource(R.string.about_tribute),
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				textAlign = TextAlign.Center,
				modifier = Modifier.padding(horizontal = 4.dp)
			)
		}
	}
}

@Composable
private fun SettingsAboutUpdateBentoGrid(
	mainViewModel: MainViewModel,
	onOpenChangelogSheet: () -> Unit
) {
	val context = LocalContext.current
	val selfUpdateState by mainViewModel.selfUpdateState.collectAsStateWithLifecycle()
	val isCheckingSelfUpdate = selfUpdateState is SelfUpdateState.Checking
	val isUpToDateSelfUpdate = selfUpdateState is SelfUpdateState.UpToDate
	val isErrorSelfUpdate = selfUpdateState is SelfUpdateState.Error
	val successGreen = ApkUpTheme.colors.success
	val updateTileBorderColor by animateColorAsState(
		targetValue = when {
			isUpToDateSelfUpdate -> successGreen.copy(alpha = 0.65f)
			isErrorSelfUpdate -> MaterialTheme.colorScheme.error.copy(alpha = 0.65f)
			isCheckingSelfUpdate -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
			else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
		},
		animationSpec = tween(250),
		label = "UpdateTileBorderColor"
	)
	val updateIconBgColor by animateColorAsState(
		targetValue = when {
			isUpToDateSelfUpdate -> successGreen.copy(alpha = 0.20f)
			isErrorSelfUpdate -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
			else -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
		},
		animationSpec = tween(250),
		label = "UpdateIconBgColor"
	)
	val updateTitleColor by animateColorAsState(
		targetValue = when {
			isUpToDateSelfUpdate -> successGreen
			isErrorSelfUpdate -> MaterialTheme.colorScheme.error
			else -> MaterialTheme.colorScheme.onSurface
		},
		animationSpec = tween(250),
		label = "UpdateTitleColor"
	)

	Row(
		modifier = Modifier
			.fillMaxWidth()
			.height(IntrinsicSize.Min),
		horizontalArrangement = Arrangement.spacedBy(8.dp)
	) {
		ApkUpActionSurface(
			onClick = {
				if (!isCheckingSelfUpdate) {
					mainViewModel.checkForSelfUpdate(manual = true, context = context)
				}
			},
			modifier = Modifier
				.weight(1f)
				.fillMaxHeight(),
			shape = RoundedCornerShape(14.dp),
			color = MaterialTheme.colorScheme.surfaceContainerHigh,
			border = BorderStroke(1.dp, updateTileBorderColor)
		) {
			Row(
				modifier = Modifier
					.fillMaxSize()
					.padding(horizontal = 10.dp, vertical = 8.dp),
				verticalAlignment = CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(8.dp)
			) {
				Box(
					modifier = Modifier
						.size(28.dp)
						.clip(RoundedCornerShape(8.dp))
						.background(updateIconBgColor),
					contentAlignment = Alignment.Center
				) {
					AnimatedContent(
						targetState = when {
							isCheckingSelfUpdate -> 1
							isUpToDateSelfUpdate -> 2
							isErrorSelfUpdate -> 3
							else -> 0
						},
						transitionSpec = {
							(fadeIn(tween(220)) + scaleIn(initialScale = 0.7f, animationSpec = tween(220)))
								.togetherWith(fadeOut(tween(180)) + scaleOut(targetScale = 0.7f, animationSpec = tween(180)))
						},
						label = "SelfUpdateBentoIcon"
					) { iconState ->
						when (iconState) {
							1 -> {
								val rotationState = if (!ApkUpTheme.isReducedMotion) {
									val spinTransition = rememberInfiniteTransition(label = "SelfUpdateRefreshSpin")
									spinTransition.animateFloat(
										initialValue = 0f,
										targetValue = 360f,
										animationSpec = infiniteRepeatable(
											animation = tween(durationMillis = 850, easing = LinearEasing),
											repeatMode = RepeatMode.Restart
										),
										label = "SelfUpdateRotationAngle"
									)
								} else {
									null
								}
								Icon(
									painter = painterResource(R.drawable.ic_refresh),
									contentDescription = null,
									tint = MaterialTheme.colorScheme.primary,
									modifier = Modifier
										.size(15.dp)
										.graphicsLayer { rotationZ = rotationState?.value ?: 0f }
								)
							}
							2 -> {
								Icon(
									imageVector = Icons.Default.Check,
									contentDescription = null,
									tint = successGreen,
									modifier = Modifier.size(16.dp)
								)
							}
							3 -> {
								Icon(
									imageVector = Icons.Default.Warning,
									contentDescription = null,
									tint = MaterialTheme.colorScheme.error,
									modifier = Modifier.size(15.dp)
								)
							}
							else -> {
								Icon(
									painter = painterResource(R.drawable.ic_refresh),
									contentDescription = null,
									tint = MaterialTheme.colorScheme.primary,
									modifier = Modifier.size(15.dp)
								)
							}
						}
					}
				}
				Column(
					modifier = Modifier.weight(1f),
					verticalArrangement = Arrangement.spacedBy(1.dp)
				) {
					Text(
						text = when {
							isCheckingSelfUpdate -> stringResource(R.string.self_update_bento_checking_title)
							isUpToDateSelfUpdate -> stringResource(R.string.self_update_bento_uptodate_title)
							isErrorSelfUpdate -> stringResource(R.string.self_update_bento_error_title)
							else -> stringResource(R.string.self_update_bento_title)
						},
						style = MaterialTheme.typography.labelMedium,
						fontWeight = FontWeight.SemiBold,
						color = updateTitleColor,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis
					)
					Text(
						text = when {
							isCheckingSelfUpdate -> stringResource(R.string.self_update_bento_checking_subtitle)
							isUpToDateSelfUpdate -> stringResource(R.string.self_update_bento_uptodate_subtitle)
							isErrorSelfUpdate -> stringResource(R.string.self_update_bento_error_subtitle)
							else -> stringResource(R.string.self_update_bento_subtitle)
						},
						style = MaterialTheme.typography.labelSmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis
					)
				}
			}
		}

		ApkUpActionSurface(
			onClick = onOpenChangelogSheet,
			modifier = Modifier
				.weight(1f)
				.fillMaxHeight(),
			shape = RoundedCornerShape(14.dp),
			color = MaterialTheme.colorScheme.surfaceContainerHigh,
			border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
		) {
			Row(
				modifier = Modifier
					.fillMaxSize()
					.padding(horizontal = 10.dp, vertical = 8.dp),
				verticalAlignment = CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(8.dp)
			) {
				Box(
					modifier = Modifier
						.size(28.dp)
						.clip(RoundedCornerShape(8.dp))
						.background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)),
					contentAlignment = Alignment.Center
				) {
					Icon(
						painter = painterResource(R.drawable.ic_changelog),
						contentDescription = null,
						tint = MaterialTheme.colorScheme.primary,
						modifier = Modifier.size(15.dp)
					)
				}
				Column(
					modifier = Modifier.weight(1f),
					verticalArrangement = Arrangement.spacedBy(1.dp)
				) {
					Text(
						text = stringResource(R.string.changelog_bento_title),
						style = MaterialTheme.typography.labelMedium,
						fontWeight = FontWeight.SemiBold,
						color = MaterialTheme.colorScheme.onSurface,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis
					)
					Text(
						text = stringResource(R.string.changelog_bento_subtitle),
						style = MaterialTheme.typography.labelSmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis
					)
				}
			}
		}
	}
}

@Composable
private fun SettingsAboutBetaRow(viewModel: SettingsViewModel) {
	var includeSelfUpdatePreReleases by remember {
		mutableStateOf(viewModel.getIncludeSelfUpdatePreReleases())
	}
	var showSelfUpdateBetaInfoDialog by remember { mutableStateOf(false) }
	Surface(
		modifier = Modifier.fillMaxWidth(),
		shape = RoundedCornerShape(14.dp),
		color = MaterialTheme.colorScheme.surfaceContainerHigh,
		border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
	) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.clip(RoundedCornerShape(14.dp))
				.toggleable(
					value = includeSelfUpdatePreReleases,
					role = Role.Switch,
					onValueChange = { enabled ->
						viewModel.setIncludeSelfUpdatePreReleases(enabled)
						includeSelfUpdatePreReleases = enabled
					}
				)
				.padding(horizontal = 10.dp, vertical = 7.dp),
			verticalAlignment = CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(8.dp)
		) {
			Box(
				modifier = Modifier
					.size(28.dp)
					.clip(RoundedCornerShape(8.dp))
					.background(
						if (includeSelfUpdatePreReleases) {
							MaterialTheme.colorScheme.tertiaryContainer
						} else {
							MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
						}
					),
				contentAlignment = Alignment.Center
			) {
				Icon(
					painter = painterResource(R.drawable.ic_refresh),
					contentDescription = null,
					tint = if (includeSelfUpdatePreReleases) {
						MaterialTheme.colorScheme.onTertiaryContainer
					} else {
						MaterialTheme.colorScheme.primary
					},
					modifier = Modifier.size(15.dp)
				)
			}
			Column(
				modifier = Modifier.weight(1f),
				verticalArrangement = Arrangement.spacedBy(1.dp)
			) {
				Text(
					text = stringResource(R.string.self_update_prerelease_title),
					style = MaterialTheme.typography.labelMedium,
					fontWeight = FontWeight.SemiBold,
					color = MaterialTheme.colorScheme.onSurface,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis
				)
				Text(
					text = stringResource(R.string.self_update_prerelease_subtitle_short),
					style = MaterialTheme.typography.labelSmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis
				)
			}
			Box(
				modifier = Modifier
					.minimumInteractiveComponentSize()
					.clip(CircleShape)
					.clickable(role = Role.Button) { showSelfUpdateBetaInfoDialog = true },
				contentAlignment = Alignment.Center
			) {
				Icon(
					painter = painterResource(R.drawable.ic_info),
					contentDescription = stringResource(R.string.self_update_prerelease_title),
					tint = MaterialTheme.colorScheme.onSurfaceVariant,
					modifier = Modifier.size(16.dp)
				)
			}
			Switch(
				checked = includeSelfUpdatePreReleases,
				onCheckedChange = null,
				thumbContent = {
					Icon(
						imageVector = if (includeSelfUpdatePreReleases) Icons.Default.Check else Icons.Default.Close,
						contentDescription = null,
						modifier = Modifier.size(SwitchDefaults.IconSize)
					)
				}
			)
		}
	}

	if (showSelfUpdateBetaInfoDialog) {
		ApkUpAlertDialog(
			onDismissRequest = { showSelfUpdateBetaInfoDialog = false },
			paneTitle = stringResource(R.string.self_update_prerelease_title),
			shape = RoundedCornerShape(24.dp),
			containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
			title = {
				DialogTitle(
					text = stringResource(R.string.self_update_prerelease_title),
					style = MaterialTheme.typography.titleMedium
				)
			},
			text = {
				Text(
					text = stringResource(R.string.self_update_prerelease_subtitle),
					style = MaterialTheme.typography.bodyMedium,
					color = MaterialTheme.colorScheme.onSurfaceVariant
				)
			},
			confirmButton = {
				TextButton(onClick = { showSelfUpdateBetaInfoDialog = false }) {
					Text(stringResource(android.R.string.ok))
				}
			}
		)
	}
}

@Composable
private fun SettingsAboutLinksBentoRow(openCustomTab: (String) -> Unit) {
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.height(IntrinsicSize.Min),
		horizontalArrangement = Arrangement.spacedBy(8.dp)
	) {
		ApkUpActionSurface(
			onClick = { openCustomTab("https://github.com/DurchEins/apkup") },
			modifier = Modifier
				.weight(1f)
				.fillMaxHeight(),
			shape = RoundedCornerShape(14.dp),
			color = MaterialTheme.colorScheme.surfaceContainerHigh,
			border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
		) {
			Row(
				modifier = Modifier
					.fillMaxSize()
					.padding(horizontal = 10.dp, vertical = 8.dp),
				verticalAlignment = CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(8.dp)
			) {
				Box(
					modifier = Modifier
						.size(28.dp)
						.clip(RoundedCornerShape(8.dp))
						.background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)),
					contentAlignment = Alignment.Center
				) {
					Icon(
						painter = painterResource(R.drawable.ic_github),
						contentDescription = null,
						tint = MaterialTheme.colorScheme.primary,
						modifier = Modifier.size(15.dp)
					)
				}
				Column(
					modifier = Modifier.weight(1f),
					verticalArrangement = Arrangement.spacedBy(1.dp)
				) {
					Text(
						text = stringResource(R.string.about_github_bento_short_title),
						style = MaterialTheme.typography.labelMedium,
						fontWeight = FontWeight.SemiBold,
						color = MaterialTheme.colorScheme.onSurface,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis
					)
					Text(
						text = stringResource(R.string.about_github_bento_short_subtitle),
						style = MaterialTheme.typography.labelSmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis
					)
				}
				Icon(
					painter = painterResource(R.drawable.ic_open_in_new),
					contentDescription = null,
					tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
					modifier = Modifier.size(13.dp)
				)
			}
		}

		ApkUpActionSurface(
			onClick = { openCustomTab("https://durcheins.github.io/apkup/wiki/") },
			modifier = Modifier
				.weight(1f)
				.fillMaxHeight(),
			shape = RoundedCornerShape(14.dp),
			color = MaterialTheme.colorScheme.surfaceContainerHigh,
			border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
		) {
			Row(
				modifier = Modifier
					.fillMaxSize()
					.padding(horizontal = 10.dp, vertical = 8.dp),
				verticalAlignment = CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(8.dp)
			) {
				Box(
					modifier = Modifier
						.size(28.dp)
						.clip(RoundedCornerShape(8.dp))
						.background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)),
					contentAlignment = Alignment.Center
				) {
					Icon(
						painter = painterResource(R.drawable.ic_info),
						contentDescription = null,
						tint = MaterialTheme.colorScheme.primary,
						modifier = Modifier.size(15.dp)
					)
				}
				Column(
					modifier = Modifier.weight(1f),
					verticalArrangement = Arrangement.spacedBy(1.dp)
				) {
					Text(
						text = stringResource(R.string.about_wiki_bento_title),
						style = MaterialTheme.typography.labelMedium,
						fontWeight = FontWeight.SemiBold,
						color = MaterialTheme.colorScheme.onSurface,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis
					)
					Text(
						text = stringResource(R.string.about_wiki_bento_subtitle),
						style = MaterialTheme.typography.labelSmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis
					)
				}
				Icon(
					painter = painterResource(R.drawable.ic_open_in_new),
					contentDescription = null,
					tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
					modifier = Modifier.size(13.dp)
				)
			}
		}
	}
}

@Composable
private fun SettingsAboutSupportAndFooter(
	onOpenSupportCommunitySheet: () -> Unit,
	onOpenLicensesSheet: () -> Unit
) {
	ApkUpActionSurface(
		onClick = onOpenSupportCommunitySheet,
		modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
		shape = RoundedCornerShape(14.dp),
		color = MaterialTheme.colorScheme.surfaceContainerHigh,
		border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
	) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = 12.dp, vertical = 10.dp),
			verticalAlignment = CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(10.dp)
		) {
			Box(
				modifier = Modifier
					.size(28.dp)
					.clip(RoundedCornerShape(8.dp))
					.background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)),
				contentAlignment = Alignment.Center
			) {
				Icon(
					imageVector = Icons.Rounded.Favorite,
					contentDescription = null,
					tint = MaterialTheme.colorScheme.primary,
					modifier = Modifier.size(15.dp)
				)
			}
			Column(
				modifier = Modifier.weight(1f),
				verticalArrangement = Arrangement.spacedBy(1.dp)
			) {
				Text(
					text = stringResource(R.string.about_support_bento_title),
					style = MaterialTheme.typography.labelMedium,
					fontWeight = FontWeight.SemiBold,
					color = MaterialTheme.colorScheme.onSurface,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis
				)
				Text(
					text = stringResource(R.string.about_support_bento_subtitle),
					style = MaterialTheme.typography.labelSmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis
				)
			}
			Icon(
				imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
				contentDescription = null,
				tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
				modifier = Modifier.size(16.dp)
			)
		}
	}

	Row(
		modifier = Modifier
			.fillMaxWidth()
			.heightIn(min = 48.dp)
			.clip(RoundedCornerShape(10.dp))
			.clickable(onClick = onOpenLicensesSheet)
			.padding(horizontal = 8.dp, vertical = 6.dp),
		verticalAlignment = CenterVertically,
		horizontalArrangement = Arrangement.Center
	) {
		Icon(
			painter = painterResource(R.drawable.ic_info),
			contentDescription = null,
			tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
			modifier = Modifier.size(13.dp)
		)
		Spacer(modifier = Modifier.width(6.dp))
		Text(
			text = stringResource(R.string.about_oss_footer_link),
			style = MaterialTheme.typography.labelSmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
			textAlign = TextAlign.Center
		)
		Spacer(modifier = Modifier.width(4.dp))
		Icon(
			imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
			contentDescription = null,
			tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
			modifier = Modifier.size(14.dp)
		)
	}
}

@Composable
private fun SettingsAboutOverscrollEasterEgg(pullProgress: Float) {
	val revealHeight = (72.dp * pullProgress)
	Box(
		modifier = Modifier
			.fillMaxWidth()
			.height(revealHeight)
			.graphicsLayer {
				alpha = (pullProgress * 1.15f).coerceIn(0f, 1f)
				scaleX = 0.85f + 0.15f * pullProgress
				scaleY = 0.85f + 0.15f * pullProgress
			},
		contentAlignment = Alignment.Center
	) {
		if (pullProgress > 0.005f) {
			Column(
				modifier = Modifier
					.fillMaxWidth()
					.padding(top = 12.dp),
				horizontalAlignment = CenterHorizontally,
				verticalArrangement = Arrangement.spacedBy(4.dp)
			) {
				Text(
					text = "n² \u2764\uFE0F\u200D\uD83D\uDD25",
					style = MaterialTheme.typography.labelMedium,
					fontWeight = FontWeight.SemiBold,
					color = MaterialTheme.colorScheme.onSurface
				)
				Surface(
					shape = RoundedCornerShape(50),
					color = MaterialTheme.colorScheme.surfaceContainerHighest
				) {
					Text(
						text = "Version: Für immer • Since 2021",
						style = MaterialTheme.typography.labelSmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
					)
				}
			}
		}
	}
}

@Composable
private fun SettingsOverlaySheets(
	viewModel: SettingsViewModel,
	appsViewModel: AppsViewModel,
	updatesViewModel: UpdatesViewModel,
	mainViewModel: MainViewModel,
	isAccessibleUi: Boolean,
	configRefreshKey: Int,
	onRefreshConfig: () -> Unit,
	ignoredApps: List<String>,
	ignoredVersions: List<IgnoredVersionEntry>,
	shizukuEnabled: Boolean,
	shizukuStatus: ShizukuSetupStatus,
	showShizukuSheet: Boolean,
	rootEnabled: Boolean,
	rootAvailable: Boolean?,
	fdroidRepos: List<FDroidRepoConfig>,
	sourcePriorityOrder: List<String>,
	githubTokenLive: String,
	gitlabTokenLive: String,
	codebergTokenLive: String,
	rollbackStats: Pair<Int, Long>,
	onRollbackStatsChange: (Pair<Int, Long>) -> Unit,
	showIgnoredAppsAndVersionsSheet: Boolean,
	onDismissIgnoredAppsAndVersionsSheet: () -> Unit,
	showRootSetupSheet: Boolean,
	onShowRootSetupSheetChange: (Boolean) -> Unit,
	showAutomationSheet: Boolean,
	onShowAutomationSheetChange: (Boolean) -> Unit,
	automationTabIndex: Int,
	onAutomationTabIndexChange: (Int) -> Unit,
	returnToAutomationSheet: Boolean,
	onReturnToAutomationSheetChange: (Boolean) -> Unit,
	showApkMirrorSheet: Boolean,
	onDismissApkMirrorSheet: () -> Unit,
	showPlaySettingsSheet: Boolean,
	onDismissPlaySettingsSheet: () -> Unit,
	showLanguageSheet: Boolean,
	onShowLanguageSheetChange: (Boolean) -> Unit,
	showFDroidReposSheet: Boolean,
	onDismissFDroidReposSheet: () -> Unit,
	showSourcePriorityHealthSheet: Boolean,
	onDismissSourcePriorityHealthSheet: () -> Unit,
	showPreReleaseSheet: Boolean,
	onDismissPreReleaseSheet: () -> Unit,
	showUpdateWindowSheet: Boolean,
	onShowUpdateWindowSheetChange: (Boolean) -> Unit,
	showChangelogSheet: Boolean,
	onDismissChangelogSheet: () -> Unit,
	onOpenSupportFromChangelog: () -> Unit,
	showGitHubTokenDialog: Boolean,
	onDismissGitHubTokenDialog: () -> Unit,
	showGitLabTokenDialog: Boolean,
	onDismissGitLabTokenDialog: () -> Unit,
	showCodebergTokenDialog: Boolean,
	onDismissCodebergTokenDialog: () -> Unit,
	obtainiumImportPreview: ObtainiumImportPreview?,
	onObtainiumImportPreviewChange: (ObtainiumImportPreview?) -> Unit,
	showBackupImportSheet: Boolean,
	onShowBackupImportSheetChange: (Boolean) -> Unit,
	backupHubTabIndex: Int,
	onBackupHubTabIndexChange: (Int) -> Unit,
	returnToBackupHubSheet: Boolean,
	onReturnToBackupHubSheetChange: (Boolean) -> Unit,
	showStarredImportSheet: Boolean,
	onShowStarredImportSheetChange: (Boolean) -> Unit,
	includeLogcatInDiagnostics: Boolean,
	onIncludeLogcatChange: (Boolean) -> Unit,
	isSharingDiagnosticLog: Boolean,
	onIsSharingDiagnosticLogChange: (Boolean) -> Unit,
	onLaunchImportBackup: () -> Unit,
	onLaunchExportBackup: () -> Unit,
	onLaunchExportObtainium: () -> Unit,
	onLaunchExportDiagnosticLog: () -> Unit,
	openCustomTab: (String) -> Unit
) {
	SettingsPrimaryOverlaySheets(
		viewModel = viewModel,
		appsViewModel = appsViewModel,
		updatesViewModel = updatesViewModel,
		mainViewModel = mainViewModel,
		configRefreshKey = configRefreshKey,
		onRefreshConfig = onRefreshConfig,
		ignoredApps = ignoredApps,
		ignoredVersions = ignoredVersions,
		shizukuEnabled = shizukuEnabled,
		shizukuStatus = shizukuStatus,
		showShizukuSheet = showShizukuSheet,
		rootEnabled = rootEnabled,
		rootAvailable = rootAvailable,
		fdroidRepos = fdroidRepos,
		sourcePriorityOrder = sourcePriorityOrder,
		showIgnoredAppsAndVersionsSheet = showIgnoredAppsAndVersionsSheet,
		onDismissIgnoredAppsAndVersionsSheet = onDismissIgnoredAppsAndVersionsSheet,
		showRootSetupSheet = showRootSetupSheet,
		onShowRootSetupSheetChange = onShowRootSetupSheetChange,
		showAutomationSheet = showAutomationSheet,
		onShowAutomationSheetChange = onShowAutomationSheetChange,
		automationTabIndex = automationTabIndex,
		onAutomationTabIndexChange = onAutomationTabIndexChange,
		returnToAutomationSheet = returnToAutomationSheet,
		onReturnToAutomationSheetChange = onReturnToAutomationSheetChange,
		showApkMirrorSheet = showApkMirrorSheet,
		onDismissApkMirrorSheet = onDismissApkMirrorSheet,
		showPlaySettingsSheet = showPlaySettingsSheet,
		onDismissPlaySettingsSheet = onDismissPlaySettingsSheet,
		showLanguageSheet = showLanguageSheet,
		onShowLanguageSheetChange = onShowLanguageSheetChange,
		showFDroidReposSheet = showFDroidReposSheet,
		onDismissFDroidReposSheet = onDismissFDroidReposSheet,
		showSourcePriorityHealthSheet = showSourcePriorityHealthSheet,
		onDismissSourcePriorityHealthSheet = onDismissSourcePriorityHealthSheet,
		showPreReleaseSheet = showPreReleaseSheet,
		onDismissPreReleaseSheet = onDismissPreReleaseSheet,
		showUpdateWindowSheet = showUpdateWindowSheet,
		onShowUpdateWindowSheetChange = onShowUpdateWindowSheetChange,
		showChangelogSheet = showChangelogSheet,
		onDismissChangelogSheet = onDismissChangelogSheet,
		onOpenSupportFromChangelog = onOpenSupportFromChangelog,
		openCustomTab = openCustomTab
	)

	SettingsTokenAndImportOverlaySheets(
		viewModel = viewModel,
		appsViewModel = appsViewModel,
		isAccessibleUi = isAccessibleUi,
		configRefreshKey = configRefreshKey,
		onRefreshConfig = onRefreshConfig,
		githubTokenLive = githubTokenLive,
		gitlabTokenLive = gitlabTokenLive,
		codebergTokenLive = codebergTokenLive,
		rollbackStats = rollbackStats,
		onRollbackStatsChange = onRollbackStatsChange,
		showGitHubTokenDialog = showGitHubTokenDialog,
		onDismissGitHubTokenDialog = onDismissGitHubTokenDialog,
		showGitLabTokenDialog = showGitLabTokenDialog,
		onDismissGitLabTokenDialog = onDismissGitLabTokenDialog,
		showCodebergTokenDialog = showCodebergTokenDialog,
		onDismissCodebergTokenDialog = onDismissCodebergTokenDialog,
		obtainiumImportPreview = obtainiumImportPreview,
		onObtainiumImportPreviewChange = onObtainiumImportPreviewChange,
		showBackupImportSheet = showBackupImportSheet,
		onShowBackupImportSheetChange = onShowBackupImportSheetChange,
		backupHubTabIndex = backupHubTabIndex,
		onBackupHubTabIndexChange = onBackupHubTabIndexChange,
		returnToBackupHubSheet = returnToBackupHubSheet,
		onReturnToBackupHubSheetChange = onReturnToBackupHubSheetChange,
		showStarredImportSheet = showStarredImportSheet,
		onShowStarredImportSheetChange = onShowStarredImportSheetChange,
		includeLogcatInDiagnostics = includeLogcatInDiagnostics,
		onIncludeLogcatChange = onIncludeLogcatChange,
		isSharingDiagnosticLog = isSharingDiagnosticLog,
		onIsSharingDiagnosticLogChange = onIsSharingDiagnosticLogChange,
		onLaunchImportBackup = onLaunchImportBackup,
		onLaunchExportBackup = onLaunchExportBackup,
		onLaunchExportObtainium = onLaunchExportObtainium,
		onLaunchExportDiagnosticLog = onLaunchExportDiagnosticLog
	)
}

@Composable
private fun SettingsPrimaryOverlaySheets(
	viewModel: SettingsViewModel,
	appsViewModel: AppsViewModel,
	updatesViewModel: UpdatesViewModel,
	mainViewModel: MainViewModel,
	configRefreshKey: Int,
	onRefreshConfig: () -> Unit,
	ignoredApps: List<String>,
	ignoredVersions: List<IgnoredVersionEntry>,
	shizukuEnabled: Boolean,
	shizukuStatus: ShizukuSetupStatus,
	showShizukuSheet: Boolean,
	rootEnabled: Boolean,
	rootAvailable: Boolean?,
	fdroidRepos: List<FDroidRepoConfig>,
	sourcePriorityOrder: List<String>,
	showIgnoredAppsAndVersionsSheet: Boolean,
	onDismissIgnoredAppsAndVersionsSheet: () -> Unit,
	showRootSetupSheet: Boolean,
	onShowRootSetupSheetChange: (Boolean) -> Unit,
	showAutomationSheet: Boolean,
	onShowAutomationSheetChange: (Boolean) -> Unit,
	automationTabIndex: Int,
	onAutomationTabIndexChange: (Int) -> Unit,
	returnToAutomationSheet: Boolean,
	onReturnToAutomationSheetChange: (Boolean) -> Unit,
	showApkMirrorSheet: Boolean,
	onDismissApkMirrorSheet: () -> Unit,
	showPlaySettingsSheet: Boolean,
	onDismissPlaySettingsSheet: () -> Unit,
	showLanguageSheet: Boolean,
	onShowLanguageSheetChange: (Boolean) -> Unit,
	showFDroidReposSheet: Boolean,
	onDismissFDroidReposSheet: () -> Unit,
	showSourcePriorityHealthSheet: Boolean,
	onDismissSourcePriorityHealthSheet: () -> Unit,
	showPreReleaseSheet: Boolean,
	onDismissPreReleaseSheet: () -> Unit,
	showUpdateWindowSheet: Boolean,
	onShowUpdateWindowSheetChange: (Boolean) -> Unit,
	showChangelogSheet: Boolean,
	onDismissChangelogSheet: () -> Unit,
	onOpenSupportFromChangelog: () -> Unit,
	openCustomTab: (String) -> Unit
) {
	val context = LocalContext.current
	val isCheckingRoot by viewModel.isCheckingRoot().collectAsStateWithLifecycle()
	val shizukuPermissionDenied by viewModel.shizukuPermissionDenied().collectAsStateWithLifecycle()
	val openSettingsFailedText = stringResource(R.string.permission_open_settings_failed)

	if (showIgnoredAppsAndVersionsSheet) {
		val installedApps = appsViewModel.state().collectAsStateWithLifecycle().value.apps()
		IgnoredAppsAndVersionsBottomSheet(
			ignoredPackages = ignoredApps,
			installedApps = installedApps,
			onRestoreSelected = { selected ->
				viewModel.unignoreApps(selected, appsViewModel, updatesViewModel)
			},
			onHideMore = { toHide ->
				viewModel.ignoreApps(toHide, appsViewModel, updatesViewModel)
			},
			ignoredVersions = ignoredVersions,
			onUnignoreVersion = { id ->
				viewModel.unignoreVersion(id)
				updatesViewModel.syncIgnoredFromPrefs()
			},
			onClearAllVersions = {
				viewModel.clearAllIgnoredVersions()
				updatesViewModel.syncIgnoredFromPrefs()
			},
			onDismiss = onDismissIgnoredAppsAndVersionsSheet
		)
	}

	var wasShizukuSheetVisible by remember { mutableStateOf(false) }
	LaunchedEffect(showShizukuSheet, showAutomationSheet) {
		if (showShizukuSheet && showAutomationSheet) {
			onReturnToAutomationSheetChange(true)
			onShowAutomationSheetChange(false)
		}
	}
	LaunchedEffect(showShizukuSheet) {
		if (showShizukuSheet) {
			wasShizukuSheetVisible = true
		} else if (wasShizukuSheetVisible) {
			wasShizukuSheetVisible = false
			if (returnToAutomationSheet) {
				onReturnToAutomationSheetChange(false)
				onRefreshConfig()
				onShowAutomationSheetChange(true)
			}
		}
	}

	if (showShizukuSheet) {
		ShizukuSetupBottomSheet(
			status = shizukuStatus,
			isPermissionDenied = shizukuPermissionDenied,
			onDismiss = { viewModel.dismissShizukuSetupSheet() },
			onOpenPlayStore = {
				val marketIntent = Intent(
					Intent.ACTION_VIEW,
					"market://details?id=${SessionInstaller.SHIZUKU_PACKAGE_NAME}".toUri()
				).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
				runCatching { context.startActivity(marketIntent) }
					.onFailure {
						openCustomTab("https://play.google.com/store/apps/details?id=${SessionInstaller.SHIZUKU_PACKAGE_NAME}")
					}
			},
			onOpenShizukuApp = {
				val launched = context.packageManager
					.getLaunchIntentForPackage(SessionInstaller.SHIZUKU_PACKAGE_NAME)
					?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
					?.let { launchIntent ->
						runCatching { context.startActivity(launchIntent) }.isSuccess
					} == true
				if (!launched) {
					viewModel.notifyTextSnack(
						openSettingsFailedText,
						com.apkup.data.snack.SnackVisualType.ERROR
					)
				}
			},
			onRequestPermission = { viewModel.requestShizukuPermissionFromSheet() },
			onRecheck = { viewModel.refreshShizukuStatus() }
		)
	}

	if (showRootSetupSheet) {
		RootSetupBottomSheet(
			rootEnabled = rootEnabled,
			rootAvailable = rootAvailable,
			isChecking = isCheckingRoot,
			onRecheck = { viewModel.refreshRootStatus(interactive = true) },
			onToggleRoot = { enable ->
				viewModel.selectInstallMethod(
					if (enable) SilentInstallMethod.ROOT else SilentInstallMethod.STANDARD
				) { onRefreshConfig() }
			},
			onDismiss = {
				onShowRootSetupSheetChange(false)
				if (returnToAutomationSheet) {
					onReturnToAutomationSheetChange(false)
					onRefreshConfig()
					onShowAutomationSheetChange(true)
				}
			}
		)
	}

	if (showAutomationSheet) {
		val notificationCoordinator = com.apkup.ui.component.rememberNotificationPermissionCoordinator(
			onSettingsLaunchFailed = {
				viewModel.notifyTextSnack(
					openSettingsFailedText,
					com.apkup.data.snack.SnackVisualType.ERROR
				)
			}
		)
		val bgChecksEnabled = remember(configRefreshKey) { viewModel.getBackgroundChecksEnabled() }
		val intervalHours = remember(configRefreshKey) { viewModel.getBackgroundCheckIntervalHours() }
		val windowEnabled = remember(configRefreshKey) { viewModel.getAutoUpdateWindowEnabled() }
		val windowMode = remember(configRefreshKey) { viewModel.getAutoUpdateWindowMode() }
		val windowStartMins = remember(configRefreshKey) { viewModel.getAutoUpdateWindowStartMinutes() }
		val windowEndMins = remember(configRefreshKey) { viewModel.getAutoUpdateWindowEndMinutes() }
		val downloadWifiOnly = remember(configRefreshKey) { viewModel.getDownloadWifiOnly() }
		val bgCheckWifiOnly = remember(configRefreshKey) { viewModel.getBackgroundCheckWifiOnly() }
		val downloadChargingOnly = remember(configRefreshKey) { viewModel.getDownloadChargingOnly() }
		val autoInstallEnabled = remember(configRefreshKey, shizukuEnabled, rootEnabled) { viewModel.getAutoInstallUpdates() }
		val autoInstallWifiOnly = remember(configRefreshKey) { viewModel.getAutoInstallWifiOnly() }
		val autoInstallChargingOnly = remember(configRefreshKey) { viewModel.getAutoInstallChargingOnly() }
		val autoUpdateDeferMode = remember(configRefreshKey) { viewModel.getAutoUpdateDeferMode() }

		AutomationAndInstallBottomSheet(
			selectedTabIndex = automationTabIndex,
			onSelectTabIndex = onAutomationTabIndexChange,
			bgChecksEnabled = bgChecksEnabled,
			showNotificationBlockedWarning = bgChecksEnabled &&
				(notificationCoordinator.isPermanentlyDenied || notificationCoordinator.isChannelBlocked),
			isNotificationChannelBlocked = notificationCoordinator.isChannelBlocked,
			onOpenNotificationSettings = { notificationCoordinator.openNotificationSettings() },
			intervalHours = intervalHours,
			windowEnabled = windowEnabled,
			windowMode = windowMode,
			windowStartMinutes = windowStartMins,
			windowEndMinutes = windowEndMins,
			downloadWifiOnly = downloadWifiOnly,
			bgCheckWifiOnly = bgCheckWifiOnly,
			downloadChargingOnly = downloadChargingOnly,
			useShizuku = shizukuEnabled,
			shizukuStatus = shizukuStatus,
			useRoot = rootEnabled,
			rootAvailable = rootAvailable,
			autoInstallEnabled = autoInstallEnabled,
			autoInstallWifiOnly = autoInstallWifiOnly,
			autoInstallChargingOnly = autoInstallChargingOnly,
			autoUpdateDeferMode = autoUpdateDeferMode,
			onApplyPreset = { preset ->
				if (preset == AutomationPreset.BALANCED || preset == AutomationPreset.FULL_AUTO) {
					notificationCoordinator.requestPermission()
				}
				viewModel.applyAutomationPreset(preset) { onRefreshConfig() }
			},
			onToggleBackgroundChecks = { enabled ->
				if (enabled) {
					notificationCoordinator.requestPermission()
				}
				viewModel.setBackgroundChecksEnabled(enabled)
				onRefreshConfig()
			},
			onSelectIntervalHours = { hours ->
				viewModel.setBackgroundCheckIntervalHours(hours)
				onRefreshConfig()
			},
			onToggleWindowEnabled = { enabled ->
				viewModel.setAutoUpdateWindowEnabled(enabled)
				onRefreshConfig()
			},
			onOpenWindowConfig = {
				onReturnToAutomationSheetChange(true)
				onShowAutomationSheetChange(false)
				onShowUpdateWindowSheetChange(true)
			},
			onDownloadWifiOnlyChanged = { enabled ->
				viewModel.setDownloadWifiOnly(enabled)
				onRefreshConfig()
			},
			onBgCheckWifiOnlyChanged = { enabled ->
				viewModel.setBackgroundCheckWifiOnly(enabled)
				onRefreshConfig()
			},
			onDownloadChargingOnlyChanged = { enabled ->
				viewModel.setDownloadChargingOnly(enabled)
				onRefreshConfig()
			},
			onSelectInstallMethod = { method ->
				if (method == SilentInstallMethod.SHIZUKU && !shizukuStatus.isReady) {
					onReturnToAutomationSheetChange(true)
					onShowAutomationSheetChange(false)
				}
				viewModel.selectInstallMethod(method) { onRefreshConfig() }
			},
			onOpenShizukuSetup = {
				onReturnToAutomationSheetChange(true)
				onShowAutomationSheetChange(false)
				viewModel.openShizukuSetupSheet()
			},
			onOpenRootSetup = {
				onReturnToAutomationSheetChange(true)
				onShowAutomationSheetChange(false)
				viewModel.refreshRootStatus()
				onShowRootSetupSheetChange(true)
			},
			onAutoInstallChanged = { enabled ->
				viewModel.setAutoInstallUpdates(enabled)
				onRefreshConfig()
			},
			onAutoInstallWifiOnlyChanged = { enabled ->
				viewModel.setAutoInstallWifiOnly(enabled)
				onRefreshConfig()
			},
			onAutoInstallChargingOnlyChanged = { enabled ->
				viewModel.setAutoInstallChargingOnly(enabled)
				onRefreshConfig()
			},
			onAutoUpdateDeferModeChanged = { mode ->
				viewModel.setAutoUpdateDeferMode(mode)
				onRefreshConfig()
			},
			onDismiss = { onShowAutomationSheetChange(false) }
		)
	}

	if (showApkMirrorSheet) {
		ApkMirrorSettingsBottomSheet(
			directEnabled = viewModel.getDirectApkMirrorDownloads(),
			onDirectChanged = {
				viewModel.setDirectApkMirrorDownloads(it)
				onRefreshConfig()
			},
			onDismiss = onDismissApkMirrorSheet
		)
	}

	if (showPlaySettingsSheet) {
		val currentPlayRegion = remember(configRefreshKey, showPlaySettingsSheet) {
			viewModel.getPlayStoreRegion()
		}
		PlayStoreSettingsBottomSheet(
			selectedRegionCode = currentPlayRegion,
			onSelectRegion = { chosenRegion ->
				viewModel.setPlayStoreRegion(chosenRegion)
				onRefreshConfig()
				onDismissPlaySettingsSheet()
			},
			onDismiss = onDismissPlaySettingsSheet
		)
	}

	if (showLanguageSheet) {
		val currentLanguageTag = remember(configRefreshKey, showLanguageSheet) {
			viewModel.getAppLanguageTag(context)
		}
		AppLanguageBottomSheet(
			selectedTag = currentLanguageTag,
			onSelectTag = { chosenTag ->
				onShowLanguageSheetChange(false)
				viewModel.setAppLanguageTag(context, chosenTag)
				onRefreshConfig()
			},
			onDismiss = { onShowLanguageSheetChange(false) }
		)
	}

	if (showFDroidReposSheet) {
		val installedApps = appsViewModel.state().collectAsStateWithLifecycle().value.apps()
		val installedPackages = remember(installedApps) {
			installedApps.mapTo(HashSet(installedApps.size)) { it.packageName }
		}
		FDroidReposBottomSheet(
			repos = fdroidRepos,
			installedPackages = installedPackages,
			onToggleRepo = { repoId, enabled ->
				viewModel.setFDroidRepoEnabled(repoId, enabled)
				onRefreshConfig()
			},
			onAddCustomRepo = { rawUrl, explicitName, explicitFingerprint ->
				val res = viewModel.addFDroidRepoConfig(rawUrl, explicitName, explicitFingerprint)
				if (res.isSuccess) {
					onRefreshConfig()
				}
				res
			},
			onRemoveCustomRepo = { repoId ->
				viewModel.removeFDroidRepoConfig(repoId)
				onRefreshConfig()
			},
			onRenameCustomRepo = { repoId, newName ->
				val ok = viewModel.renameCustomFDroidRepo(repoId, newName)
				if (ok) onRefreshConfig()
				ok
			},
			onDismiss = onDismissFDroidReposSheet
		)
	}

	if (showSourcePriorityHealthSheet) {
		com.apkup.ui.component.SourcePriorityAndHealthBottomSheet(
			order = sourcePriorityOrder,
			onMove = { index, delta -> viewModel.moveSourcePriority(index, delta) },
			onReset = { viewModel.resetSourcePriorityOrder() },
			onDismiss = onDismissSourcePriorityHealthSheet
		)
	}

	if (showPreReleaseSheet) {
		com.apkup.ui.component.PreReleaseBottomSheet(
			enabled = viewModel.getIncludePreReleasesGlobal(),
			selectedChannels = viewModel.getAllowedPreReleaseChannels(),
			onToggleEnabled = { enabled ->
				viewModel.setIncludePreReleasesGlobal(enabled)
				onRefreshConfig()
			},
			onToggleChannel = { channel, active ->
				viewModel.setPreReleaseChannelEnabled(channel, active)
				onRefreshConfig()
			},
			onDismiss = onDismissPreReleaseSheet
		)
	}

	if (showUpdateWindowSheet) {
		com.apkup.ui.component.UpdateWindowBottomSheet(
			enabled = viewModel.getAutoUpdateWindowEnabled(),
			mode = viewModel.getAutoUpdateWindowMode(),
			startMinutes = viewModel.getAutoUpdateWindowStartMinutes(),
			endMinutes = viewModel.getAutoUpdateWindowEndMinutes(),
			onToggleEnabled = { enabled ->
				viewModel.setAutoUpdateWindowEnabled(enabled)
				onRefreshConfig()
			},
			onModeChanged = { newMode ->
				viewModel.setAutoUpdateWindowMode(newMode)
				onRefreshConfig()
			},
			onStartMinutesChanged = { mins ->
				viewModel.setAutoUpdateWindowStartMinutes(mins)
				onRefreshConfig()
			},
			onEndMinutesChanged = { mins ->
				viewModel.setAutoUpdateWindowEndMinutes(mins)
				onRefreshConfig()
			},
			onDismiss = {
				onShowUpdateWindowSheetChange(false)
				if (returnToAutomationSheet) {
					onReturnToAutomationSheetChange(false)
					onShowAutomationSheetChange(true)
				}
			}
		)
	}

	if (showChangelogSheet) {
		ChangelogBottomSheet(
			onDismiss = {
				onDismissChangelogSheet()
				mainViewModel.dismissChangelogSheet(BuildConfig.VERSION_CODE.toLong())
			},
			onOpenSupport = {
				mainViewModel.dismissChangelogSheet(BuildConfig.VERSION_CODE.toLong())
				onOpenSupportFromChangelog()
			}
		)
	}
}

@Composable
private fun SettingsTokenAndImportOverlaySheets(
	viewModel: SettingsViewModel,
	appsViewModel: AppsViewModel,
	isAccessibleUi: Boolean,
	configRefreshKey: Int,
	onRefreshConfig: () -> Unit,
	githubTokenLive: String,
	gitlabTokenLive: String,
	codebergTokenLive: String,
	rollbackStats: Pair<Int, Long>,
	onRollbackStatsChange: (Pair<Int, Long>) -> Unit,
	showGitHubTokenDialog: Boolean,
	onDismissGitHubTokenDialog: () -> Unit,
	showGitLabTokenDialog: Boolean,
	onDismissGitLabTokenDialog: () -> Unit,
	showCodebergTokenDialog: Boolean,
	onDismissCodebergTokenDialog: () -> Unit,
	obtainiumImportPreview: ObtainiumImportPreview?,
	onObtainiumImportPreviewChange: (ObtainiumImportPreview?) -> Unit,
	showBackupImportSheet: Boolean,
	onShowBackupImportSheetChange: (Boolean) -> Unit,
	backupHubTabIndex: Int,
	onBackupHubTabIndexChange: (Int) -> Unit,
	returnToBackupHubSheet: Boolean,
	onReturnToBackupHubSheetChange: (Boolean) -> Unit,
	showStarredImportSheet: Boolean,
	onShowStarredImportSheetChange: (Boolean) -> Unit,
	includeLogcatInDiagnostics: Boolean,
	onIncludeLogcatChange: (Boolean) -> Unit,
	isSharingDiagnosticLog: Boolean,
	onIsSharingDiagnosticLogChange: (Boolean) -> Unit,
	onLaunchImportBackup: () -> Unit,
	onLaunchExportBackup: () -> Unit,
	onLaunchExportObtainium: () -> Unit,
	onLaunchExportDiagnosticLog: () -> Unit
) {
	val context = LocalContext.current
	val coroutineScope = rememberCoroutineScope()
	val resources = LocalResources.current

	if (showGitHubTokenDialog) {
		val initialGitHubToken = viewModel.getGitHubToken()
		ApiTokenBottomSheet(
			iconRes = R.drawable.ic_github,
			title = stringResource(R.string.source_github),
			statusSubtitle = if (initialGitHubToken.isNotEmpty()) {
				stringResource(R.string.github_token_status_set)
			} else {
				stringResource(R.string.settings_source_github_desc)
			},
			description = stringResource(R.string.github_token_dialog_desc),
			placeholder = stringResource(R.string.github_token_dialog_hint),
			initialToken = initialGitHubToken,
			createTokenUrl = "https://github.com/settings/personal-access-tokens/new",
			createTokenButtonText = stringResource(R.string.token_action_generate_github),
			guideUrl = "https://github.com/DurchEins/apkup/wiki/Configuring-GitHub-&-GitLab-Tokens",
			onDismiss = onDismissGitHubTokenDialog,
			onVerifyToken = { raw -> viewModel.validateGitHubToken(raw) },
			onVerifiedMessage = { msg -> viewModel.notifyTextSnack(msg, com.apkup.data.snack.SnackVisualType.SUCCESS) },
			onSaveToken = { token ->
				viewModel.setGitHubToken(token)
				onRefreshConfig()
			}
		)
	}

	if (showGitLabTokenDialog) {
		val initialGitLabToken = viewModel.getGitLabToken()
		ApiTokenBottomSheet(
			iconRes = R.drawable.ic_gitlab,
			title = stringResource(R.string.source_gitlab),
			statusSubtitle = if (initialGitLabToken.isNotEmpty()) {
				stringResource(R.string.gitlab_token_status_set)
			} else {
				stringResource(R.string.settings_source_gitlab_desc)
			},
			description = stringResource(R.string.gitlab_token_dialog_desc),
			placeholder = stringResource(R.string.gitlab_token_dialog_hint),
			initialToken = initialGitLabToken,
			createTokenUrl = "https://gitlab.com/-/user_settings/personal_access_tokens?name=ApkUp&scopes=read_api",
			createTokenButtonText = stringResource(R.string.token_action_generate_gitlab),
			guideUrl = "https://github.com/DurchEins/apkup/wiki/Configuring-GitHub-&-GitLab-Tokens",
			onDismiss = onDismissGitLabTokenDialog,
			onVerifyToken = { raw -> viewModel.validateGitLabToken(raw) },
			onVerifiedMessage = { msg -> viewModel.notifyTextSnack(msg, com.apkup.data.snack.SnackVisualType.SUCCESS) },
			onSaveToken = { token ->
				viewModel.setGitLabToken(token)
				onRefreshConfig()
			}
		)
	}

	if (showCodebergTokenDialog) {
		val initialCodebergToken = viewModel.getCodebergToken()
		ApiTokenBottomSheet(
			iconRes = R.drawable.ic_codeberg,
			title = stringResource(R.string.source_codeberg),
			statusSubtitle = if (initialCodebergToken.isNotEmpty()) {
				stringResource(R.string.codeberg_token_status_set)
			} else {
				stringResource(R.string.settings_source_codeberg_desc)
			},
			description = stringResource(R.string.codeberg_token_dialog_desc),
			placeholder = stringResource(R.string.codeberg_token_dialog_hint),
			initialToken = initialCodebergToken,
			createTokenUrl = "https://codeberg.org/user/settings/applications",
			createTokenButtonText = stringResource(R.string.token_action_generate_codeberg),
			guideUrl = "https://github.com/DurchEins/apkup/wiki/Configuring-GitHub-&-GitLab-Tokens",
			onDismiss = onDismissCodebergTokenDialog,
			onVerifyToken = { raw -> viewModel.validateCodebergToken(raw) },
			onVerifiedMessage = { msg -> viewModel.notifyTextSnack(msg, com.apkup.data.snack.SnackVisualType.SUCCESS) },
			onSaveToken = { token ->
				viewModel.setCodebergToken(token)
				onRefreshConfig()
			}
		)
	}

	obtainiumImportPreview?.let { preview ->
		ObtainiumImportBottomSheet(
			preview = preview,
			onDismiss = {
				onObtainiumImportPreviewChange(null)
				if (returnToBackupHubSheet) {
					onReturnToBackupHubSheetChange(false)
					onShowBackupImportSheetChange(true)
				}
			},
			onConfirmImport = { importMappings, importFDroidRepos, selectedWatchedPackages ->
				onReturnToBackupHubSheetChange(false)
				onObtainiumImportPreviewChange(null)
				viewModel.runImportAsync(
					onFinished = {
						appsViewModel.refresh(false)
						onRefreshConfig()
					}
				) {
					viewModel.applyObtainiumImport(
						preview = preview,
						importInstalledMappings = importMappings,
						importFDroidRepos = importFDroidRepos,
						selectedWatchedPackages = selectedWatchedPackages
					)
				}
			}
		)
	}

	if (showBackupImportSheet) {
		val rollbackBackupsEnabled = remember(configRefreshKey) { viewModel.getEnableRollbackBackups() }
		val rollbackBudgetMb = remember(configRefreshKey) { viewModel.getRollbackMaxBudgetMb() }
		val rollbackMaxAgeDays = remember(configRefreshKey) { viewModel.getRollbackMaxAgeDays() }
		ImportExportBackupBottomSheet(
			isAccessibleUi = isAccessibleUi,
			selectedTabIndex = backupHubTabIndex,
			onSelectTabIndex = onBackupHubTabIndexChange,
			onDismiss = { onShowBackupImportSheetChange(false) },
			onAutoImportFile = {
				onReturnToBackupHubSheetChange(true)
				onShowBackupImportSheetChange(false)
				onLaunchImportBackup()
			},
			onOpenStarredImport = {
				onReturnToBackupHubSheetChange(true)
				onShowBackupImportSheetChange(false)
				onShowStarredImportSheetChange(true)
			},
			onExportBackup = {
				onReturnToBackupHubSheetChange(true)
				onShowBackupImportSheetChange(false)
				onLaunchExportBackup()
			},
			onExportObtainium = {
				onReturnToBackupHubSheetChange(true)
				onShowBackupImportSheetChange(false)
				onLaunchExportObtainium()
			},
			rollbackEnabled = rollbackBackupsEnabled,
			rollbackBudgetMb = rollbackBudgetMb,
			rollbackMaxAgeDays = rollbackMaxAgeDays,
			rollbackBackupCount = rollbackStats.first,
			rollbackBackupTotalBytes = rollbackStats.second,
			onToggleRollbackEnabled = { enabled ->
				viewModel.setEnableRollbackBackups(enabled)
				onRefreshConfig()
			},
			onRollbackBudgetSelected = { budgetMb ->
				viewModel.setRollbackMaxBudgetMb(budgetMb) { count, bytes ->
					onRollbackStatsChange(count to bytes)
				}
				onRefreshConfig()
			},
			onRollbackMaxAgeSelected = { maxAgeDays ->
				viewModel.setRollbackMaxAgeDays(maxAgeDays) { count, bytes ->
					onRollbackStatsChange(count to bytes)
				}
				onRefreshConfig()
			},
			onClearAllRollbackBackups = {
				viewModel.clearAllRollbackBackups { count, bytes ->
					onRollbackStatsChange(count to bytes)
					onRefreshConfig()
				}
			},
			includeLogcatInDiagnostics = includeLogcatInDiagnostics,
			onToggleIncludeLogcat = onIncludeLogcatChange,
			isSharingDiagnosticLog = isSharingDiagnosticLog,
			onSaveDiagnosticLog = onLaunchExportDiagnosticLog,
			onShareDiagnosticLog = {
				if (!isSharingDiagnosticLog) {
					onIsSharingDiagnosticLogChange(true)
					coroutineScope.launch {
						val shareResult = withContext(Dispatchers.IO) {
							runCatching {
								val report = viewModel.buildDiagnosticLogReport(
									includeLogcat = includeLogcatInDiagnostics
								)
								AppJournal.cleanupDiagnosticLogShareFiles(context)
								val dir = File(
									context.cacheDir,
									AppJournal.DIAGNOSTIC_LOGS_CACHE_DIR
								).apply { mkdirs() }
								val file = File(dir, "apkup-diagnostic-log-${System.currentTimeMillis()}.txt")
								file.writeText(report, Charsets.UTF_8)
								FileProvider.getUriForFile(
									context,
									"${context.packageName}.fileprovider",
									file
								)
							}
						}
						onIsSharingDiagnosticLogChange(false)
						shareResult.onSuccess { contentUri ->
							runCatching {
								val shareIntent = Intent(Intent.ACTION_SEND).apply {
									type = "text/plain"
									putExtra(Intent.EXTRA_STREAM, contentUri)
									putExtra(
										Intent.EXTRA_SUBJECT,
										resources.getString(R.string.diagnostic_log_share_subject)
									)
									addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
								}
								context.startActivity(
									Intent.createChooser(
										shareIntent,
										resources.getString(R.string.action_share_diagnostic_log)
									)
								)
							}.onFailure {
								viewModel.notifyDiagnosticLogExported(false)
							}
						}.onFailure {
							viewModel.notifyDiagnosticLogExported(false)
						}
					}
				}
			}
		)
	}

	if (showStarredImportSheet) {
		val appsState by appsViewModel.state().collectAsStateWithLifecycle()
		val installedAppsMap = remember(appsState) {
			(appsState as? AppsUiState.Success)?.apps
				?.filterNot { it.isWatchedOnly }
				?.associate { it.packageName to it.name }
				.orEmpty()
		}
		val installedAppsSorted = remember(installedAppsMap) {
			installedAppsMap.entries
				.sortedBy { (pkg, name) -> name.ifBlank { pkg }.lowercase() }
				.map { it.key to it.value }
		}
		com.apkup.ui.component.StarredReposImportSheet(
			hasGitHubToken = githubTokenLive.isNotBlank(),
			hasGitLabToken = gitlabTokenLive.isNotBlank(),
			hasCodebergToken = codebergTokenLive.isNotBlank(),
			installedAppsList = installedAppsSorted,
			onDismiss = {
				onShowStarredImportSheetChange(false)
				if (returnToBackupHubSheet) {
					onReturnToBackupHubSheetChange(false)
					onShowBackupImportSheetChange(true)
				}
			},
			onFetch = { forge, username ->
				viewModel.fetchStarredRepos(forge, username, installedAppsMap, File(context.cacheDir, "fdroid_cache"))
			},
			onProbeApkReleases = { forge, candidates ->
				viewModel.probeStarredCandidatesForApk(forge, candidates, File(context.cacheDir, "fdroid_cache"))
			},
			onDetectPackageId = { forge, slug ->
				viewModel.probeStarredRepoApkAndPackage(forge, slug, File(context.cacheDir, "fdroid_cache"))
			},
			onConfirmImport = { targets ->
				onReturnToBackupHubSheetChange(false)
				onShowStarredImportSheetChange(false)
				viewModel.runImportAsync(
					onFinished = {
						appsViewModel.refresh(false)
						onRefreshConfig()
					}
				) {
					viewModel.applyStarredReposImport(targets, installedAppsMap.keys)
				}
			}
		)
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ApiTokenBottomSheet(
	iconRes: Int,
	title: String,
	statusSubtitle: String,
	description: String,
	placeholder: String,
	initialToken: String,
	createTokenUrl: String? = null,
	createTokenButtonText: String? = null,
	guideUrl: String? = null,
	onDismiss: () -> Unit,
	onVerifyToken: (suspend (String) -> TokenValidationResult)? = null,
	onVerifiedMessage: ((String) -> Unit)? = null,
	onSaveToken: (String) -> Unit
) {
	val resources = LocalResources.current
	val uriHandler = LocalUriHandler.current
	val coroutineScope = rememberCoroutineScope()
	val sheetState = rememberExpandedModalSheetState()
	val tokenState = rememberTextFieldState(initialText = initialToken)
	var isTokenVisible by remember { mutableStateOf(false) }
	var isVerifying by remember { mutableStateOf(false) }
	var isSaving by remember { mutableStateOf(false) }
	var validationResult by remember { mutableStateOf<TokenValidationResult?>(null) }
	var validatedTokenValue by remember { mutableStateOf<String?>(null) }
	var isGuideExpanded by rememberSaveable { mutableStateOf(initialToken.isBlank()) }

	LaunchedEffect(tokenState.text) {
		if (tokenState.text.toString().trim() != validatedTokenValue) {
			validationResult = null
		}
	}

	fun formatValidationMessage(result: TokenValidationResult): String {
		return when (result) {
			is TokenValidationResult.Valid -> {
				if (!result.rateLimitRemaining.isNullOrBlank() && !result.rateLimitTotal.isNullOrBlank()) {
					resources.getString(
						R.string.token_validation_valid_with_limit,
						result.username,
						result.rateLimitRemaining,
						result.rateLimitTotal
					)
				} else {
					resources.getString(R.string.token_validation_valid_user, result.username)
				}
			}
			is TokenValidationResult.Invalid -> {
				resources.getString(R.string.token_validation_invalid, result.httpCode)
			}
			is TokenValidationResult.Error -> {
				resources.getString(R.string.token_validation_error, result.message)
			}
		}
	}

	ApkUpModalBottomSheet(
		onDismissRequest = { if (!isSaving) onDismiss() },
		paneTitle = title,
		sheetState = sheetState,
		containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
		contentColor = MaterialTheme.colorScheme.onSurface
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.verticalScroll(rememberScrollState())
				.navigationBarsPadding()
				.imePadding()
				.padding(horizontal = 24.dp)
				.padding(bottom = 28.dp),
			verticalArrangement = Arrangement.spacedBy(14.dp)
		) {
			ModalSheetHeader(
				title = title,
				subtitle = statusSubtitle,
				titleStyle = MaterialTheme.typography.titleMedium,
				leadingIcon = {
					Box(
						modifier = Modifier
							.size(40.dp)
							.clip(RoundedCornerShape(12.dp))
							.background(MaterialTheme.colorScheme.surfaceContainerHigh),
						contentAlignment = Alignment.Center
					) {
						Icon(
							painter = painterResource(iconRes),
							contentDescription = null,
							tint = MaterialTheme.colorScheme.primary,
							modifier = Modifier.size(22.dp)
						)
					}
				}
			)

			Text(
				text = description,
				style = MaterialTheme.typography.bodyMedium,
				color = MaterialTheme.colorScheme.onSurfaceVariant
			)

			if (!createTokenUrl.isNullOrBlank() || !guideUrl.isNullOrBlank()) {
				Surface(
					shape = RoundedCornerShape(16.dp),
					color = MaterialTheme.colorScheme.surfaceContainer,
					modifier = Modifier.fillMaxWidth()
				) {
					Column(
						modifier = Modifier
							.fillMaxWidth()
							.padding(14.dp),
						verticalArrangement = Arrangement.spacedBy(8.dp)
					) {
						val guideStateDesc = stringResource(
							if (isGuideExpanded) R.string.a11y_state_expanded else R.string.a11y_state_collapsed
						)
						Row(
							modifier = Modifier
								.fillMaxWidth()
								.clip(RoundedCornerShape(8.dp))
								.clickable(role = Role.Button) { isGuideExpanded = !isGuideExpanded }
								.semantics(mergeDescendants = true) {
									stateDescription = guideStateDesc
								},
							horizontalArrangement = Arrangement.SpaceBetween,
							verticalAlignment = CenterVertically
						) {
							Row(
								verticalAlignment = CenterVertically,
								horizontalArrangement = Arrangement.spacedBy(8.dp)
							) {
								Icon(
									imageVector = Icons.Default.Info,
									contentDescription = null,
									tint = MaterialTheme.colorScheme.primary,
									modifier = Modifier.size(18.dp)
								)
								Text(
									text = stringResource(R.string.token_guide_header),
									style = MaterialTheme.typography.labelLarge,
									fontWeight = FontWeight.SemiBold,
									color = MaterialTheme.colorScheme.onSurface
								)
							}
							Icon(
								imageVector = if (isGuideExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
								contentDescription = null,
								tint = MaterialTheme.colorScheme.primary,
								modifier = Modifier.size(18.dp)
							)
						}

						AnimatedVisibility(visible = isGuideExpanded) {
							val tokenCustomTab = com.apkup.ui.component.rememberCustomTabOpener()
							Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
								Text(
									text = stringResource(R.string.token_guide_hint),
									style = MaterialTheme.typography.bodySmall,
									color = MaterialTheme.colorScheme.onSurfaceVariant
								)
								Row(
									modifier = Modifier.fillMaxWidth(),
									horizontalArrangement = Arrangement.spacedBy(8.dp)
								) {
									if (!createTokenUrl.isNullOrBlank() && !createTokenButtonText.isNullOrBlank()) {
										FilledTonalButton(
											onClick = { tokenCustomTab(createTokenUrl) },
											modifier = Modifier.weight(1f),
											shape = RoundedCornerShape(14.dp),
											contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
										) {
											Text(
												text = createTokenButtonText,
												style = MaterialTheme.typography.labelSmall,
												fontWeight = FontWeight.SemiBold,
												maxLines = 1,
												overflow = TextOverflow.Ellipsis
											)
										}
									}
									if (!guideUrl.isNullOrBlank()) {
										OutlinedButton(
											onClick = { tokenCustomTab(guideUrl) },
											modifier = Modifier.weight(1f),
											shape = RoundedCornerShape(14.dp),
											contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
										) {
											Text(
												text = stringResource(R.string.token_action_guide_wiki),
												style = MaterialTheme.typography.labelSmall,
												maxLines = 1,
												overflow = TextOverflow.Ellipsis
											)
										}
									}
								}
							}
						}
					}
				}
			}

			Surface(
				shape = RoundedCornerShape(16.dp),
				color = MaterialTheme.colorScheme.surfaceContainer,
				modifier = Modifier.fillMaxWidth()
			) {
				Column(
					modifier = Modifier
						.fillMaxWidth()
						.padding(14.dp),
					verticalArrangement = Arrangement.spacedBy(10.dp)
				) {
					val tokenErrorMessage = (validationResult as? TokenValidationResult.Invalid)?.let {
						formatValidationMessage(it)
					}
					OutlinedSecureTextField(
						state = tokenState,
						label = { Text(stringResource(R.string.token_input_label)) },
						placeholder = { Text(placeholder) },
						isError = tokenErrorMessage != null,
						keyboardOptions = KeyboardOptions(
							keyboardType = KeyboardType.Password,
							autoCorrectEnabled = false
						),
						textObfuscationMode = if (isTokenVisible) {
							TextObfuscationMode.Visible
						} else {
							TextObfuscationMode.Hidden
						},
						trailingIcon = {
							androidx.compose.material3.IconButton(onClick = { isTokenVisible = !isTokenVisible }) {
								Icon(
									painter = painterResource(
										if (isTokenVisible) R.drawable.ic_visible_off else R.drawable.ic_visible
									),
									contentDescription = stringResource(R.string.token_toggle_visibility)
								)
							}
						},
						modifier = Modifier
							.fillMaxWidth()
							.heightIn(min = 56.dp)
							.semanticsError(tokenErrorMessage)
					)

					if (onVerifyToken != null) {
						OutlinedButton(
							onClick = {
								val trimmed = tokenState.text.toString().trim()
								if (trimmed.isNotEmpty() && !isVerifying && !isSaving) {
									isVerifying = true
									coroutineScope.launch {
										val res = onVerifyToken(trimmed)
										validationResult = res
										validatedTokenValue = trimmed
										isVerifying = false
									}
								}
							},
							enabled = tokenState.text.isNotBlank() && !isVerifying && !isSaving,
							modifier = Modifier.fillMaxWidth(),
							shape = RoundedCornerShape(14.dp)
						) {
							if (isVerifying) {
								CircularProgressIndicator(
									modifier = Modifier.size(16.dp),
									strokeWidth = 2.dp
								)
								Spacer(modifier = Modifier.width(8.dp))
								Text(stringResource(R.string.token_validation_checking))
							} else {
								Icon(
									imageVector = Icons.Default.Check,
									contentDescription = null,
									modifier = Modifier.size(16.dp)
								)
								Spacer(modifier = Modifier.width(6.dp))
								Text(stringResource(R.string.token_dialog_verify_button))
							}
						}
					}

					val currentResult = validationResult
					val tokenStatusAnnouncement: Pair<String?, LiveRegionMode> = when {
						isVerifying || isSaving ->
							stringResource(R.string.token_validation_checking) to LiveRegionMode.Polite
						currentResult is TokenValidationResult.Invalid ->
							formatValidationMessage(currentResult) to LiveRegionMode.Assertive
						currentResult != null ->
							formatValidationMessage(currentResult) to LiveRegionMode.Polite
						else -> null to LiveRegionMode.Polite
					}
					StatusAnnouncementRegion(
						announcement = tokenStatusAnnouncement.first,
						mode = tokenStatusAnnouncement.second
					)
					if (currentResult != null) {
						val bannerBg = when (currentResult) {
							is TokenValidationResult.Valid -> MaterialTheme.colorScheme.primaryContainer
							is TokenValidationResult.Invalid -> MaterialTheme.colorScheme.errorContainer
							is TokenValidationResult.Error -> MaterialTheme.colorScheme.surfaceContainerHighest
						}
						val bannerFg = when (currentResult) {
							is TokenValidationResult.Valid -> MaterialTheme.colorScheme.onPrimaryContainer
							is TokenValidationResult.Invalid -> MaterialTheme.colorScheme.onErrorContainer
							is TokenValidationResult.Error -> MaterialTheme.colorScheme.onSurfaceVariant
						}
						val bannerIcon = when (currentResult) {
							is TokenValidationResult.Valid -> Icons.Default.Check
							is TokenValidationResult.Invalid -> Icons.Default.Warning
							is TokenValidationResult.Error -> Icons.Default.Info
						}
						Surface(
							modifier = Modifier.fillMaxWidth(),
							shape = RoundedCornerShape(14.dp),
							color = bannerBg
						) {
							Row(
								modifier = Modifier
									.fillMaxWidth()
									.padding(horizontal = 12.dp, vertical = 10.dp),
								verticalAlignment = CenterVertically,
								horizontalArrangement = Arrangement.spacedBy(8.dp)
							) {
								Icon(
									imageVector = bannerIcon,
									contentDescription = null,
									tint = bannerFg,
									modifier = Modifier.size(18.dp)
								)
								Text(
									text = formatValidationMessage(currentResult),
									style = MaterialTheme.typography.bodySmall,
									fontWeight = FontWeight.Medium,
									color = bannerFg
								)
							}
						}
					}
				}
			}

			Row(
				modifier = Modifier.fillMaxWidth(),
				horizontalArrangement = Arrangement.spacedBy(10.dp)
			) {
				FilledTonalButton(
					onClick = onDismiss,
					enabled = !isSaving && !isVerifying,
					modifier = Modifier.weight(1f),
					shape = RoundedCornerShape(14.dp)
				) {
					Text(stringResource(android.R.string.cancel))
				}
				Button(
					onClick = {
						val trimmed = tokenState.text.toString().trim()
						if (trimmed.isEmpty() || onVerifyToken == null) {
							onSaveToken(trimmed)
							onDismiss()
						} else if (validatedTokenValue == trimmed && validationResult != null) {
							onSaveToken(trimmed)
							validationResult?.let { res ->
								onVerifiedMessage?.invoke(formatValidationMessage(res))
							}
							onDismiss()
						} else if (!isSaving && !isVerifying) {
							isSaving = true
							coroutineScope.launch {
								val res = onVerifyToken(trimmed)
								validationResult = res
								validatedTokenValue = trimmed
								isSaving = false
								when (res) {
									is TokenValidationResult.Valid,
									is TokenValidationResult.Error -> {
										onSaveToken(trimmed)
										onVerifiedMessage?.invoke(formatValidationMessage(res))
										onDismiss()
									}
									is TokenValidationResult.Invalid -> {
										// Bei ungültigem Token bleibt das Sheet geöffnet zur Korrektur.
									}
								}
							}
						}
					},
					enabled = !isSaving && !isVerifying,
					modifier = Modifier.weight(1f),
					shape = RoundedCornerShape(14.dp)
				) {
					if (isSaving) {
						CircularProgressIndicator(
							modifier = Modifier.size(16.dp),
							strokeWidth = 2.dp,
							color = MaterialTheme.colorScheme.onPrimary
						)
						Spacer(modifier = Modifier.width(8.dp))
						Text(
							text = stringResource(R.string.token_validation_checking),
							maxLines = 1,
							overflow = TextOverflow.Ellipsis
						)
					} else {
						Text(stringResource(R.string.github_token_dialog_save))
					}
				}
			}

			if (initialToken.isNotEmpty()) {
				TextButton(
					onClick = {
						onSaveToken("")
						onDismiss()
					},
					enabled = !isSaving && !isVerifying,
					modifier = Modifier.fillMaxWidth()
				) {
					Text(
						text = stringResource(R.string.github_token_dialog_clear),
						color = MaterialTheme.colorScheme.error
					)
				}
			}
		}
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShizukuSetupBottomSheet(
	status: ShizukuSetupStatus,
	isPermissionDenied: Boolean = false,
	onDismiss: () -> Unit,
	onOpenPlayStore: () -> Unit,
	onOpenShizukuApp: () -> Unit,
	onRequestPermission: () -> Unit,
	onRecheck: () -> Unit
) {
	val sheetState = rememberExpandedModalSheetState()
	var recheckPulseCount by remember { mutableIntStateOf(0) }
	var showRecheckedFeedback by remember { mutableStateOf(false) }

	LaunchedEffect(recheckPulseCount) {
		if (recheckPulseCount > 0) {
			showRecheckedFeedback = true
			delay(1600L)
			showRecheckedFeedback = false
		}
	}

	ApkUpModalBottomSheet(
		onDismissRequest = onDismiss,
		paneTitle = stringResource(R.string.shizuku_setup_title),
		sheetState = sheetState,
		shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
		containerColor = MaterialTheme.colorScheme.surfaceContainerLow
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.verticalScroll(rememberScrollState())
				.padding(start = 24.dp, end = 24.dp, bottom = 28.dp),
			verticalArrangement = Arrangement.spacedBy(14.dp)
		) {
			ModalSheetHeader(
				title = stringResource(R.string.shizuku_setup_title),
				subtitle = stringResource(R.string.shizuku_setup_explanation),
				horizontalSpacing = 14.dp,
				leadingIcon = {
					Box(
						modifier = Modifier
							.size(48.dp)
							.clip(RoundedCornerShape(14.dp))
							.background(MaterialTheme.colorScheme.primaryContainer),
						contentAlignment = Alignment.Center
					) {
						Icon(
							painter = painterResource(R.drawable.ic_shizuku),
							contentDescription = null,
							tint = MaterialTheme.colorScheme.onPrimaryContainer,
							modifier = Modifier.size(24.dp)
						)
					}
				}
			)

			// Prominent Reboot Notice for Non-Root Shizuku (Task 10)
			Surface(
				modifier = Modifier.fillMaxWidth(),
				shape = RoundedCornerShape(18.dp),
				color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.75f)
			) {
				Row(
					modifier = Modifier
						.fillMaxWidth()
						.padding(horizontal = 14.dp, vertical = 12.dp),
					verticalAlignment = Alignment.Top,
					horizontalArrangement = Arrangement.spacedBy(10.dp)
				) {
					Icon(
						imageVector = Icons.Default.Info,
						contentDescription = null,
						tint = MaterialTheme.colorScheme.onTertiaryContainer,
						modifier = Modifier
							.padding(top = 2.dp)
							.size(20.dp)
					)
					Text(
						text = stringResource(R.string.shizuku_setup_reboot_notice),
						style = MaterialTheme.typography.bodySmall,
						fontWeight = FontWeight.Medium,
						color = MaterialTheme.colorScheme.onTertiaryContainer
					)
				}
			}

			// Step 1: Shizuku App installed
			val shizukuStep1Status = stringResource(
				if (status.isInstalled) R.string.shizuku_status_installed else R.string.shizuku_status_not_installed
			)
			val shizukuStep2Status = stringResource(
				if (status.isBinderRunning) R.string.shizuku_status_running else R.string.shizuku_status_not_running
			)
			val shizukuStep3Status = stringResource(
				if (status.isPermissionGranted) R.string.shizuku_status_granted else R.string.shizuku_status_missing_permission
			)
			val shizukuSummaryText = stringResource(
				R.string.a11y_shizuku_status_summary,
				shizukuStep1Status,
				shizukuStep2Status,
				shizukuStep3Status
			)
			val shizukuAnnouncement = if (showRecheckedFeedback) {
				"${stringResource(R.string.shizuku_setup_rechecked_feedback)}. $shizukuSummaryText"
			} else {
				shizukuSummaryText
			}
			StatusAnnouncementRegion(
				announcement = shizukuAnnouncement,
				mode = LiveRegionMode.Polite
			)
			ShizukuStepCard(
				stepNumber = 1,
				title = stringResource(R.string.shizuku_step1_title),
				description = stringResource(
					if (status.isInstalled) R.string.shizuku_step1_desc_ok else R.string.shizuku_step1_desc_missing
				),
				statusBadgeText = shizukuStep1Status,
				isCompleted = status.isInstalled,
				actionLabel = if (!status.isInstalled) stringResource(R.string.shizuku_step1_action) else null,
				onActionClick = onOpenPlayStore
			)

			// Step 2: Shizuku Binder running
			ShizukuStepCard(
				stepNumber = 2,
				title = stringResource(R.string.shizuku_step2_title),
				description = stringResource(
					if (status.isBinderRunning) R.string.shizuku_step2_desc_ok else R.string.shizuku_step2_desc_missing
				),
				statusBadgeText = shizukuStep2Status,
				isCompleted = status.isBinderRunning,
				actionLabel = if (status.isInstalled && !status.isBinderRunning) {
					stringResource(R.string.shizuku_step2_action)
				} else null,
				onActionClick = onOpenShizukuApp
			)

			// Step 3: Shizuku Permission granted
			ShizukuStepCard(
				stepNumber = 3,
				title = stringResource(R.string.shizuku_step3_title),
				description = stringResource(
					when {
						status.isPermissionGranted -> R.string.shizuku_step3_desc_ok
						isPermissionDenied -> R.string.shizuku_step3_desc_denied
						else -> R.string.shizuku_step3_desc_missing
					}
				),
				statusBadgeText = shizukuStep3Status,
				isCompleted = status.isPermissionGranted,
				actionLabel = if (status.isBinderRunning && !status.isPermissionGranted) {
					stringResource(R.string.shizuku_step3_action)
				} else null,
				onActionClick = onRequestPermission,
				secondaryActionLabel = if (isPermissionDenied && status.isInstalled && !status.isPermissionGranted) {
					stringResource(R.string.shizuku_step2_action)
				} else null,
				onSecondaryActionClick = onOpenShizukuApp
			)

			Row(
				modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
				horizontalArrangement = Arrangement.spacedBy(10.dp)
			) {
				OutlinedButton(
					onClick = {
						onRecheck()
						recheckPulseCount++
					},
					modifier = Modifier.weight(1f).heightIn(min = 48.dp),
					shape = CircleShape
				) {
					Icon(
						imageVector = if (showRecheckedFeedback) Icons.Default.Check else Icons.Default.Refresh,
						contentDescription = null,
						modifier = Modifier.size(18.dp)
					)
					Spacer(modifier = Modifier.width(6.dp))
					Text(
						text = stringResource(
							if (showRecheckedFeedback) R.string.shizuku_setup_rechecked_feedback else R.string.shizuku_setup_recheck
						)
					)
				}
				TextButton(
					onClick = onDismiss,
					modifier = Modifier.heightIn(min = 48.dp)
				) {
					Text(text = stringResource(R.string.shizuku_setup_close))
				}
			}
		}
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RootSetupBottomSheet(
	rootEnabled: Boolean,
	rootAvailable: Boolean?,
	isChecking: Boolean = false,
	onRecheck: () -> Unit,
	onToggleRoot: (Boolean) -> Unit,
	onDismiss: () -> Unit
) {
	val sheetState = rememberExpandedModalSheetState()
	var recheckPulseCount by remember { mutableIntStateOf(0) }
	var showRecheckedFeedback by remember { mutableStateOf(false) }
	var awaitingRecheckCompletion by remember { mutableStateOf(false) }
	var previousIsChecking by remember { mutableStateOf(isChecking) }

	LaunchedEffect(isChecking) {
		if (isChecking) {
			showRecheckedFeedback = false
		} else if (previousIsChecking && awaitingRecheckCompletion) {
			awaitingRecheckCompletion = false
			recheckPulseCount++
		}
		previousIsChecking = isChecking
	}

	LaunchedEffect(recheckPulseCount) {
		if (recheckPulseCount > 0 && !isChecking) {
			showRecheckedFeedback = true
			delay(1600L)
			showRecheckedFeedback = false
		}
	}

	val effectiveRootAvailable = if (isChecking) null else rootAvailable
	val statusTitle = when (effectiveRootAvailable) {
		true -> stringResource(R.string.root_setup_status_granted)
		false -> stringResource(R.string.root_setup_status_denied)
		null -> stringResource(R.string.root_setup_status_checking)
	}
	val statusDesc = when (effectiveRootAvailable) {
		true -> stringResource(R.string.root_setup_status_desc_granted)
		false -> stringResource(R.string.root_setup_status_desc_denied)
		null -> stringResource(R.string.root_setup_status_desc_checking)
	}

	ApkUpModalBottomSheet(
		onDismissRequest = onDismiss,
		paneTitle = stringResource(R.string.settings_root_installer),
		sheetState = sheetState,
		shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
		containerColor = MaterialTheme.colorScheme.surfaceContainerLow
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.verticalScroll(rememberScrollState())
				.padding(start = 24.dp, end = 24.dp, bottom = 28.dp),
			verticalArrangement = Arrangement.spacedBy(14.dp)
		) {
			ModalSheetHeader(
				title = stringResource(R.string.settings_root_installer),
				subtitle = stringResource(R.string.root_setup_sheet_desc),
				horizontalSpacing = 14.dp,
				leadingIcon = {
					Box(
						modifier = Modifier
							.size(48.dp)
							.clip(RoundedCornerShape(14.dp))
							.background(MaterialTheme.colorScheme.primaryContainer),
						contentAlignment = Alignment.Center
					) {
						Icon(
							painter = painterResource(R.drawable.ic_root),
							contentDescription = null,
							tint = MaterialTheme.colorScheme.onPrimaryContainer,
							modifier = Modifier.size(24.dp)
						)
					}
				}
			)

			val isGranted = effectiveRootAvailable == true
			val rootSummaryText = stringResource(R.string.a11y_root_status_summary, statusTitle, statusDesc)
			val rootAnnouncement = if (showRecheckedFeedback) {
				"${stringResource(R.string.shizuku_setup_rechecked_feedback)}. $rootSummaryText"
			} else {
				rootSummaryText
			}
			StatusAnnouncementRegion(
				announcement = rootAnnouncement,
				mode = LiveRegionMode.Polite
			)
			Surface(
				modifier = Modifier.fillMaxWidth(),
				shape = RoundedCornerShape(20.dp),
				color = when (effectiveRootAvailable) {
					true -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
					false -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
					null -> MaterialTheme.colorScheme.surfaceContainerHigh
				}
			) {
				Row(
					modifier = Modifier
						.fillMaxWidth()
						.padding(14.dp),
					verticalAlignment = Alignment.Top,
					horizontalArrangement = Arrangement.spacedBy(12.dp)
				) {
					Box(
						modifier = Modifier
							.size(30.dp)
							.clip(CircleShape)
							.background(
								when (effectiveRootAvailable) {
									true -> ApkUpTheme.colors.success
									false -> MaterialTheme.colorScheme.error
									null -> MaterialTheme.colorScheme.surfaceContainerHighest
								}
							),
						contentAlignment = Alignment.Center
					) {
						if (isChecking) {
							CircularProgressIndicator(
								modifier = Modifier.size(16.dp),
								strokeWidth = 2.dp,
								color = MaterialTheme.colorScheme.primary
							)
						} else {
							Icon(
								imageVector = when (effectiveRootAvailable) {
									true -> Icons.Default.Check
									false -> Icons.Default.Close
									null -> Icons.Default.Refresh
								},
								contentDescription = null,
								tint = when (effectiveRootAvailable) {
									true -> ApkUpTheme.colors.onSuccess
									false -> MaterialTheme.colorScheme.onError
									null -> MaterialTheme.colorScheme.onSurfaceVariant
								},
								modifier = Modifier.size(18.dp)
							)
						}
					}
					Column(
						modifier = Modifier.weight(1f),
						verticalArrangement = Arrangement.spacedBy(4.dp)
					) {
						Text(
							text = stringResource(R.string.root_setup_status_title),
							style = MaterialTheme.typography.labelMedium,
							color = MaterialTheme.colorScheme.onSurfaceVariant
						)
						Text(
							text = statusTitle,
							style = MaterialTheme.typography.titleSmall,
							fontWeight = FontWeight.Bold,
							color = MaterialTheme.colorScheme.onSurface
						)
						Text(
							text = statusDesc,
							style = MaterialTheme.typography.bodySmall,
							color = MaterialTheme.colorScheme.onSurfaceVariant
						)
					}
				}
			}

			if (!isChecking && effectiveRootAvailable == false) {
				Surface(
					modifier = Modifier.fillMaxWidth(),
					shape = RoundedCornerShape(18.dp),
					color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.75f)
				) {
					Row(
						modifier = Modifier
							.fillMaxWidth()
							.padding(horizontal = 14.dp, vertical = 12.dp),
						verticalAlignment = Alignment.Top,
						horizontalArrangement = Arrangement.spacedBy(10.dp)
					) {
						Icon(
							imageVector = Icons.Default.Info,
							contentDescription = null,
							tint = MaterialTheme.colorScheme.onTertiaryContainer,
							modifier = Modifier
								.padding(top = 2.dp)
								.size(20.dp)
						)
						Text(
							text = stringResource(R.string.root_setup_fallback_note),
							style = MaterialTheme.typography.bodySmall,
							fontWeight = FontWeight.Medium,
							color = MaterialTheme.colorScheme.onTertiaryContainer
						)
					}
				}
			}

			if (isGranted || rootEnabled) {
				Button(
					onClick = { onToggleRoot(!rootEnabled) },
					shape = CircleShape,
					modifier = Modifier
						.fillMaxWidth()
						.heightIn(min = 48.dp)
				) {
					Text(
						text = stringResource(
							if (rootEnabled) R.string.root_setup_btn_disable else R.string.root_setup_btn_enable
						)
					)
				}
			}

			Row(
				modifier = Modifier.fillMaxWidth(),
				horizontalArrangement = Arrangement.SpaceBetween,
				verticalAlignment = CenterVertically
			) {
				OutlinedButton(
					onClick = {
						awaitingRecheckCompletion = true
						showRecheckedFeedback = false
						onRecheck()
					},
					enabled = !isChecking,
					shape = CircleShape,
					modifier = Modifier.heightIn(min = 48.dp)
				) {
					if (isChecking) {
						CircularProgressIndicator(
							modifier = Modifier.size(16.dp),
							strokeWidth = 2.dp
						)
					} else {
						Icon(
							imageVector = if (showRecheckedFeedback) Icons.Default.Check else Icons.Default.Refresh,
							contentDescription = null,
							modifier = Modifier.size(18.dp)
						)
					}
					Spacer(modifier = Modifier.width(6.dp))
					Text(
						text = stringResource(
							when {
								isChecking -> R.string.root_setup_rechecking
								showRecheckedFeedback -> R.string.shizuku_setup_rechecked_feedback
								else -> R.string.shizuku_setup_recheck
							}
						)
					)
				}
				TextButton(
					onClick = onDismiss,
					modifier = Modifier.heightIn(min = 48.dp)
				) {
					Text(text = stringResource(R.string.shizuku_setup_close))
				}
			}
		}
	}
}

@Composable
private fun ShizukuStepCard(
	stepNumber: Int,
	title: String,
	description: String,
	statusBadgeText: String,
	isCompleted: Boolean,
	actionLabel: String?,
	onActionClick: () -> Unit,
	secondaryActionLabel: String? = null,
	onSecondaryActionClick: () -> Unit = {}
) {
	val successGreen = ApkUpTheme.colors.onSuccessContainer
	val successGreenContainer = ApkUpTheme.colors.successContainer

	Surface(
		modifier = Modifier.fillMaxWidth(),
		shape = RoundedCornerShape(20.dp),
		color = if (isCompleted) {
			MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
		} else {
			MaterialTheme.colorScheme.surfaceContainerHigh
		}
	) {
		Column(
			modifier = Modifier.fillMaxWidth().padding(14.dp),
			verticalArrangement = Arrangement.spacedBy(10.dp)
		) {
			Row(
				verticalAlignment = CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(12.dp)
			) {
				Box(
					modifier = Modifier
						.size(30.dp)
						.clip(CircleShape)
						.background(
							if (isCompleted) successGreen
							else MaterialTheme.colorScheme.surfaceContainerHighest
						),
					contentAlignment = Alignment.Center
				) {
					if (isCompleted) {
						Icon(
							imageVector = Icons.Default.Check,
							contentDescription = null,
							tint = Color.White,
							modifier = Modifier.size(18.dp)
						)
					} else {
						Text(
							text = stepNumber.toString(),
							style = MaterialTheme.typography.labelLarge,
							fontWeight = FontWeight.Bold,
							color = MaterialTheme.colorScheme.onSurfaceVariant
						)
					}
				}
				Column(
					modifier = Modifier.weight(1f),
					verticalArrangement = Arrangement.spacedBy(4.dp)
				) {
					Row(
						modifier = Modifier.fillMaxWidth(),
						verticalAlignment = CenterVertically,
						horizontalArrangement = Arrangement.SpaceBetween
					) {
						Text(
							text = title,
							style = MaterialTheme.typography.titleSmall,
							fontWeight = FontWeight.SemiBold,
							color = MaterialTheme.colorScheme.onSurface,
							modifier = Modifier.weight(1f, fill = false)
						)
						Spacer(modifier = Modifier.width(8.dp))
						Surface(
							shape = RoundedCornerShape(999.dp),
							color = if (isCompleted) {
								successGreenContainer
							} else {
								MaterialTheme.colorScheme.errorContainer
							}
						) {
							Row(
								modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
								verticalAlignment = CenterVertically,
								horizontalArrangement = Arrangement.spacedBy(4.dp)
							) {
								Icon(
									imageVector = if (isCompleted) Icons.Default.Check else Icons.Default.Warning,
									contentDescription = null,
									tint = if (isCompleted) successGreen else MaterialTheme.colorScheme.onErrorContainer,
									modifier = Modifier.size(12.dp)
								)
								Text(
									text = statusBadgeText,
									style = MaterialTheme.typography.labelSmall,
									fontWeight = FontWeight.SemiBold,
									color = if (isCompleted) successGreen else MaterialTheme.colorScheme.onErrorContainer,
									maxLines = 1
								)
							}
						}
					}
					Text(
						text = description,
						style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant
					)
				}
			}

			if (!actionLabel.isNullOrBlank()) {
				Button(
					onClick = onActionClick,
					modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
					shape = CircleShape
				) {
					Text(text = actionLabel)
				}
			}
			if (!secondaryActionLabel.isNullOrBlank()) {
				OutlinedButton(
					onClick = onSecondaryActionClick,
					modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
					shape = CircleShape
				) {
					Text(text = secondaryActionLabel)
				}
			}
		}
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IgnoredAppsAndVersionsBottomSheet(
	ignoredPackages: List<String>,
	installedApps: List<AppInstalled>,
	onRestoreSelected: (Set<String>) -> Unit,
	onHideMore: (Set<String>) -> Unit,
	ignoredVersions: List<IgnoredVersionEntry>,
	onUnignoreVersion: (Int) -> Unit,
	onClearAllVersions: () -> Unit,
	onDismiss: () -> Unit,
	initialTabIndex: Int = 0
) {
	val isAccessibleSheet = ApkUpTheme.isAccessibleUi
	var selectedTabIndex by rememberSaveable(initialTabIndex) {
		mutableIntStateOf(initialTabIndex.coerceIn(0, 1))
	}
	var isAddingMore by rememberSaveable { mutableStateOf(false) }
	val sheetState = rememberExpandedModalSheetState(
		confirmValueChange = { target ->
			if (target == androidx.compose.material3.SheetValue.Hidden && selectedTabIndex == 0 && isAddingMore) {
				isAddingMore = false
				false
			} else {
				true
			}
		}
	)

	ApkUpModalBottomSheet(
		onDismissRequest = {
			if (selectedTabIndex == 0 && isAddingMore) {
				isAddingMore = false
			} else {
				onDismiss()
			}
		},
		paneTitle = stringResource(R.string.settings_ignored_combined_title),
		sheetState = sheetState,
		dragHandle = if (isAccessibleSheet) null else {
			{ BottomSheetDefaults.DragHandle() }
		},
		shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
		containerColor = MaterialTheme.colorScheme.surfaceContainerLow
	) {
		androidx.activity.compose.BackHandler(enabled = selectedTabIndex == 0 && isAddingMore) {
			isAddingMore = false
		}
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.padding(
					start = 20.dp,
					end = 20.dp,
					top = if (isAccessibleSheet) 18.dp else 8.dp,
					bottom = 16.dp
				)
				.navigationBarsPadding(),
			verticalArrangement = Arrangement.spacedBy(12.dp)
		) {
			ModalSheetHeader(
				title = stringResource(R.string.settings_ignored_combined_title),
				trailingAction = {
					TextButton(
						onClick = {
							if (selectedTabIndex == 0 && isAddingMore) {
								isAddingMore = false
							} else {
								onDismiss()
							}
						}
					) {
						Text(
							stringResource(
								if (selectedTabIndex == 0 && isAddingMore) R.string.action_back
								else R.string.shizuku_setup_close
							)
						)
					}
				}
			)

			val tabLabels = listOf(
				stringResource(R.string.settings_ignored_tab_apps, ignoredPackages.size),
				stringResource(R.string.settings_ignored_tab_versions, ignoredVersions.size)
			)
			ApkUpAdaptiveSingleChoiceSelector(
				options = tabLabels,
				selectedIndex = selectedTabIndex,
				onSelect = { idx ->
					selectedTabIndex = idx
					if (idx != 0) isAddingMore = false
				},
				modifier = Modifier.fillMaxWidth()
			)

			if (selectedTabIndex == 0) {
				HiddenAppsTabContent(
					ignoredPackages = ignoredPackages,
					installedApps = installedApps,
					isAccessibleSheet = isAccessibleSheet,
					isAddingMore = isAddingMore,
					onSetAddingMore = { isAddingMore = it },
					onRestoreSelected = onRestoreSelected,
					onHideMore = onHideMore,
					onDismiss = onDismiss
				)
			} else {
				IgnoredVersionsTabContent(
					entries = ignoredVersions,
					isAccessibleSheet = isAccessibleSheet,
					onUnignore = onUnignoreVersion,
					onClearAll = onClearAllVersions,
					onDismiss = onDismiss
				)
			}
		}
	}
}

@Composable
private fun HiddenAppsTabContent(
	ignoredPackages: List<String>,
	installedApps: List<AppInstalled>,
	isAccessibleSheet: Boolean,
	isAddingMore: Boolean,
	onSetAddingMore: (Boolean) -> Unit,
	onRestoreSelected: (Set<String>) -> Unit,
	onHideMore: (Set<String>) -> Unit,
	onDismiss: () -> Unit
) {
	var searchQuery by remember { mutableStateOf("") }
	val selectedToRestore = remember(ignoredPackages) { mutableStateMapOf<String, Boolean>() }
	val selectedToHide = remember(isAddingMore) { mutableStateMapOf<String, Boolean>() }

	val installedByPackage = remember(installedApps) {
		installedApps.associateBy { it.packageName }
	}
	val actionMinHeight = if (isAccessibleSheet) 48.dp else 40.dp

	Column(
		modifier = Modifier.fillMaxWidth(),
		verticalArrangement = Arrangement.spacedBy(10.dp)
	) {
		if (!isAddingMore) {
			Text(
				text = stringResource(R.string.hidden_apps_explanation),
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant
			)

			if (ignoredPackages.isNotEmpty()) {
				Row(
					modifier = Modifier.fillMaxWidth(),
					horizontalArrangement = Arrangement.spacedBy(8.dp)
				) {
					TextButton(onClick = {
						ignoredPackages.forEach { selectedToRestore[it] = true }
					}) {
						Text(stringResource(R.string.hidden_apps_select_all))
					}
					TextButton(onClick = {
						selectedToRestore.clear()
					}) {
						Text(stringResource(R.string.hidden_apps_unselect_all))
					}
				}

				LazyColumn(
					modifier = Modifier
						.fillMaxWidth()
						.heightIn(max = 320.dp),
					verticalArrangement = Arrangement.spacedBy(8.dp)
				) {
					items(ignoredPackages, key = { it }) { pkg ->
						val appName = installedByPackage[pkg]?.name ?: pkg
						val isChecked = selectedToRestore[pkg] == true
						Surface(
							modifier = Modifier.fillMaxWidth(),
							shape = RoundedCornerShape(16.dp),
							color = MaterialTheme.colorScheme.surfaceContainerHigh
						) {
							Row(
								modifier = Modifier
									.fillMaxWidth()
									.clip(RoundedCornerShape(16.dp))
									.toggleable(
										value = isChecked,
										role = Role.Checkbox,
										onValueChange = { selectedToRestore[pkg] = it }
									)
									.padding(horizontal = 12.dp, vertical = 10.dp),
								verticalAlignment = CenterVertically,
								horizontalArrangement = Arrangement.spacedBy(12.dp)
							) {
								Checkbox(
									checked = isChecked,
									onCheckedChange = null
								)
								Box(
									modifier = Modifier
										.size(38.dp)
										.clip(RoundedCornerShape(10.dp))
										.background(MaterialTheme.colorScheme.surfaceContainerHighest),
									contentAlignment = Alignment.Center
								) {
									LoadingImageApp(pkg, Modifier.requiredSize(48.dp))
								}
								Column(modifier = Modifier.weight(1f)) {
									Text(
										text = appName,
										style = MaterialTheme.typography.titleSmall,
										fontWeight = FontWeight.SemiBold,
										maxLines = 1,
										overflow = TextOverflow.Ellipsis
									)
									Text(
										text = pkg,
										style = MaterialTheme.typography.bodySmall,
										color = MaterialTheme.colorScheme.onSurfaceVariant,
										maxLines = 1,
										overflow = TextOverflow.Ellipsis
									)
								}
							}
						}
					}
				}
			}

			val selectedCount = selectedToRestore.values.count { it }
			Column(
				modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
				verticalArrangement = Arrangement.spacedBy(8.dp)
			) {
				Button(
					onClick = {
						val toRestore = selectedToRestore.filter { it.value }.keys
						if (toRestore.isNotEmpty()) {
							onRestoreSelected(toRestore)
							selectedToRestore.clear()
						}
					},
					enabled = selectedCount > 0,
					modifier = Modifier.fillMaxWidth().heightIn(min = actionMinHeight),
					shape = CircleShape
				) {
					Text(
						text = if (selectedCount > 0) {
							stringResource(R.string.hidden_apps_restore_selected) + " ($selectedCount)"
						} else {
							stringResource(R.string.hidden_apps_restore_selected)
						}
					)
				}

				OutlinedButton(
					onClick = {
						searchQuery = ""
						selectedToHide.clear()
						onSetAddingMore(true)
					},
					modifier = Modifier.fillMaxWidth().heightIn(min = actionMinHeight),
					shape = CircleShape
				) {
					Icon(
						painter = painterResource(R.drawable.ic_visible_off),
						contentDescription = null,
						modifier = Modifier.size(18.dp)
					)
					Spacer(modifier = Modifier.width(6.dp))
					Text(stringResource(R.string.hidden_apps_hide_more))
				}
				if (isAccessibleSheet) {
					OutlinedButton(
						onClick = onDismiss,
						modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
						shape = CircleShape
					) {
						Text(stringResource(R.string.a11y_close_action))
					}
				}
			}
		} else {
			Row(
				modifier = Modifier.fillMaxWidth(),
				verticalAlignment = CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(8.dp)
			) {
				TextButton(onClick = { onSetAddingMore(false) }) {
					Text(stringResource(R.string.action_back))
				}
				Text(
					text = stringResource(R.string.hidden_apps_hide_more),
					style = MaterialTheme.typography.titleMedium,
					fontWeight = FontWeight.Bold,
					modifier = Modifier.weight(1f)
				)
			}

			val candidates = remember(installedApps, ignoredPackages, searchQuery) {
				val ignoredSet = ignoredPackages.toSet()
				installedApps.filterNot { it.packageName in ignoredSet }
					.filter {
						if (searchQuery.isBlank()) true
						else it.name.contains(searchQuery, ignoreCase = true) ||
							 it.packageName.contains(searchQuery, ignoreCase = true)
					}
			}
			val hiddenSearchAnnouncement = if (searchQuery.isNotBlank()) {
				if (candidates.isEmpty()) {
					stringResource(R.string.a11y_search_no_results)
				} else {
					stringResource(R.string.a11y_search_results_count, candidates.size)
				}
			} else {
				null
			}

			ApkUpSearchField(
				query = searchQuery,
				onQueryChange = { searchQuery = it },
				label = stringResource(R.string.hidden_apps_search),
				shape = RoundedCornerShape(16.dp),
				containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
				resultsAnnouncement = hiddenSearchAnnouncement,
				modifier = Modifier.fillMaxWidth()
			)

			Row(
				modifier = Modifier.fillMaxWidth(),
				horizontalArrangement = Arrangement.spacedBy(8.dp)
			) {
				TextButton(onClick = {
					candidates.forEach { selectedToHide[it.packageName] = true }
				}) {
					Text(stringResource(R.string.hidden_apps_select_all))
				}
				TextButton(onClick = {
					selectedToHide.clear()
				}) {
					Text(stringResource(R.string.hidden_apps_unselect_all))
				}
			}

			LazyColumn(
				modifier = Modifier
					.fillMaxWidth()
					.heightIn(max = 300.dp),
				verticalArrangement = Arrangement.spacedBy(6.dp)
			) {
				items(candidates, key = { it.packageName }) { app ->
					val isChecked = selectedToHide[app.packageName] == true
					Surface(
						modifier = Modifier.fillMaxWidth(),
						shape = RoundedCornerShape(14.dp),
						color = MaterialTheme.colorScheme.surfaceContainerHigh
					) {
						Row(
							modifier = Modifier
								.fillMaxWidth()
								.clip(RoundedCornerShape(14.dp))
								.toggleable(
									value = isChecked,
									role = Role.Checkbox,
									onValueChange = { selectedToHide[app.packageName] = it }
								)
								.padding(horizontal = 12.dp, vertical = 8.dp),
							verticalAlignment = CenterVertically,
							horizontalArrangement = Arrangement.spacedBy(12.dp)
						) {
							Checkbox(
								checked = isChecked,
								onCheckedChange = null
							)
							Box(
								modifier = Modifier
									.size(36.dp)
									.clip(RoundedCornerShape(8.dp))
									.background(MaterialTheme.colorScheme.surfaceContainerHighest),
								contentAlignment = Alignment.Center
							) {
								LoadingImageApp(app.packageName, Modifier.requiredSize(44.dp))
							}
							Column(modifier = Modifier.weight(1f)) {
								Text(
									text = app.name,
									style = MaterialTheme.typography.titleSmall,
									fontWeight = FontWeight.SemiBold,
									maxLines = 1,
									overflow = TextOverflow.Ellipsis
								)
								Text(
									text = app.packageName,
									style = MaterialTheme.typography.bodySmall,
									color = MaterialTheme.colorScheme.onSurfaceVariant,
									maxLines = 1,
									overflow = TextOverflow.Ellipsis
								)
							}
						}
					}
				}
			}

			val selectedCountToHide = selectedToHide.values.count { it }
			Button(
				onClick = {
					val toHide = selectedToHide.filter { it.value }.keys
					if (toHide.isNotEmpty()) {
						onHideMore(toHide)
						onSetAddingMore(false)
					}
				},
				enabled = selectedCountToHide > 0,
				modifier = Modifier.fillMaxWidth().heightIn(min = actionMinHeight),
				shape = CircleShape
			) {
				Text(
					text = if (selectedCountToHide > 0) {
						stringResource(R.string.hidden_apps_hide_selected) + " ($selectedCountToHide)"
					} else {
						stringResource(R.string.hidden_apps_hide_selected)
					}
				)
			}
		}
	}
}

@Composable
private fun IgnoredVersionsTabContent(
	entries: List<IgnoredVersionEntry>,
	isAccessibleSheet: Boolean,
	onUnignore: (Int) -> Unit,
	onClearAll: () -> Unit,
	onDismiss: () -> Unit
) {
	val actionMinHeight = if (isAccessibleSheet) 48.dp else 40.dp
	Column(
		modifier = Modifier
			.fillMaxWidth()
			.verticalScroll(rememberScrollState()),
		verticalArrangement = Arrangement.spacedBy(12.dp)
	) {
		Text(
			text = stringResource(R.string.settings_ignored_versions_explanation),
			style = MaterialTheme.typography.bodySmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant
		)

		if (entries.isEmpty()) {
			Surface(
				modifier = Modifier.fillMaxWidth(),
				shape = RoundedCornerShape(16.dp),
				color = MaterialTheme.colorScheme.surfaceContainerHigh
			) {
				Text(
					text = stringResource(R.string.settings_ignored_versions_empty),
					style = MaterialTheme.typography.bodyMedium,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
					modifier = Modifier.padding(16.dp)
				)
			}
		} else {
			Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
				entries.forEach { entry ->
					Surface(
						modifier = Modifier.fillMaxWidth(),
						shape = RoundedCornerShape(14.dp),
						color = MaterialTheme.colorScheme.surfaceContainerHigh
					) {
						Row(
							modifier = Modifier
								.fillMaxWidth()
								.padding(horizontal = 12.dp, vertical = 10.dp),
							verticalAlignment = CenterVertically,
							horizontalArrangement = Arrangement.spacedBy(10.dp)
						) {
							if (entry.packageName.isNotBlank()) {
								Box(
									modifier = Modifier
										.size(32.dp)
										.clip(RoundedCornerShape(8.dp))
										.background(MaterialTheme.colorScheme.surfaceContainer),
									contentAlignment = Alignment.Center
								) {
									LoadingImageApp(entry.packageName, Modifier.requiredSize(40.dp))
								}
							}
							Column(modifier = Modifier.weight(1f)) {
								Text(
									text = entry.appName.ifBlank { entry.packageName.ifBlank { "ID #${entry.id}" } },
									style = MaterialTheme.typography.bodyMedium,
									fontWeight = FontWeight.SemiBold,
									color = MaterialTheme.colorScheme.onSurface,
									maxLines = if (isAccessibleSheet) 2 else 1,
									overflow = TextOverflow.Ellipsis
								)
								val subtitleParts = buildList {
									if (entry.version.isNotBlank()) add(entry.version)
									if (entry.versionCode > 0L) add("(${entry.versionCode})")
									if (entry.sourceName.isNotBlank()) add("• ${entry.sourceName}")
								}
								if (subtitleParts.isNotEmpty()) {
									Text(
										text = subtitleParts.joinToString(" "),
										style = MaterialTheme.typography.labelSmall,
										color = MaterialTheme.colorScheme.onSurfaceVariant,
										maxLines = if (isAccessibleSheet) 2 else 1,
										overflow = TextOverflow.Ellipsis
									)
								}
							}
							FilledTonalButton(
								onClick = { onUnignore(entry.id) },
								contentPadding = PaddingValues(horizontal = 12.dp, vertical = if (isAccessibleSheet) 8.dp else 4.dp),
								modifier = if (isAccessibleSheet) Modifier.heightIn(min = 48.dp) else Modifier,
								shape = CircleShape
							) {
								Icon(
									imageVector = Icons.Default.Refresh,
									contentDescription = null,
									modifier = Modifier.size(14.dp)
								)
								Spacer(modifier = Modifier.width(4.dp))
								Text(
									text = stringResource(R.string.action_unignore_version),
									style = if (isAccessibleSheet) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelSmall,
									fontWeight = FontWeight.SemiBold
								)
							}
						}
					}
				}

				OutlinedButton(
					onClick = onClearAll,
					modifier = Modifier
						.fillMaxWidth()
						.heightIn(min = actionMinHeight)
						.padding(top = 4.dp),
					shape = CircleShape
				) {
					Icon(
						imageVector = Icons.Default.Delete,
						contentDescription = null,
						modifier = Modifier.size(16.dp)
					)
					Spacer(modifier = Modifier.width(6.dp))
					Text(stringResource(R.string.action_clear_ignored_versions))
				}
			}
		}
		if (isAccessibleSheet) {
			OutlinedButton(
				onClick = onDismiss,
				modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
				shape = CircleShape
			) {
				Text(stringResource(R.string.a11y_close_action))
			}
		}
	}
}



@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsTopBar() = TopAppBar(
	title = {
		Text(
			text = stringResource(R.string.tab_settings),
			style = MaterialTheme.typography.headlineMedium,
			fontWeight = FontWeight.Bold,
			modifier = Modifier.semantics { heading() }
		)
	},
	colors = TopAppBarDefaults.topAppBarColors(
		containerColor = MaterialTheme.colorScheme.background,
		scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer
	),
	windowInsets = WindowInsets(0),
	navigationIcon = {
		Box(
			modifier = Modifier
				.minimumInteractiveComponentSize()
				.padding(start = 8.dp, end = 4.dp)
				.size(36.dp)
				.clip(MaterialTheme.shapes.small)
				.background(MaterialTheme.colorScheme.primaryContainer),
			contentAlignment = Alignment.Center
		) {
			Icon(
				imageVector = Icons.Filled.Settings,
				contentDescription = null,
				tint = MaterialTheme.colorScheme.onPrimaryContainer,
				modifier = Modifier.size(18.dp)
			)
		}
	}
)

internal fun performHeartbeatHaptic(
	context: Context,
	hapticFeedback: HapticFeedback? = null
) {
	var succeeded = false
	try {
		val timings = longArrayOf(0, 50, 110, 75, 120, 50, 110, 75)
		val amplitudes = intArrayOf(0, 180, 0, 255, 0, 180, 0, 255)
		val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
			val vibratorManager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
			vibratorManager?.defaultVibrator
		} else {
			@Suppress("DEPRECATION")
			context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
		}
		if (vibrator != null && vibrator.hasVibrator()) {
			if (vibrator.hasAmplitudeControl()) {
				vibrator.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1))
				succeeded = true
			} else {
				vibrator.vibrate(VibrationEffect.createWaveform(timings, -1))
				succeeded = true
			}
		}
	} catch (_: Exception) {}

	if (!succeeded) {
		hapticFeedback?.performHapticFeedback(HapticFeedbackType.LongPress)
	}
}



@Composable
private fun PermissionSettingItem(
	title: String,
	subtitle: String,
	iconRes: Int,
	isGranted: Boolean,
	statusText: String,
	isOptional: Boolean = false,
	onClick: () -> Unit
) {
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.heightIn(min = 48.dp)
			.clip(RoundedCornerShape(12.dp))
			.clickable(onClick = onClick)
			.padding(horizontal = 4.dp, vertical = 6.dp),
		verticalAlignment = CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(10.dp)
	) {
		Box(
			modifier = Modifier
				.size(32.dp)
				.clip(RoundedCornerShape(10.dp))
				.background(MaterialTheme.colorScheme.surfaceContainerHigh),
			contentAlignment = Alignment.Center
		) {
			Icon(
				painter = painterResource(iconRes),
				contentDescription = null,
				tint = MaterialTheme.colorScheme.primary,
				modifier = Modifier.size(18.dp)
			)
		}
		Column(modifier = Modifier.weight(1f)) {
			Text(
				text = title,
				style = MaterialTheme.typography.bodyMedium,
				fontWeight = FontWeight.Medium,
				color = MaterialTheme.colorScheme.onSurface,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis
			)
			Text(
				text = subtitle,
				style = MaterialTheme.typography.labelSmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis
			)
		}
		val isReducedMotion = ApkUpTheme.isReducedMotion
		val targetBadgeBg = when {
			isGranted -> ApkUpTheme.colors.successContainer
			isOptional -> MaterialTheme.colorScheme.surfaceContainerHighest
			else -> MaterialTheme.colorScheme.errorContainer
		}
		val targetBadgeColor = when {
			isGranted -> ApkUpTheme.colors.onSuccessContainer
			isOptional -> MaterialTheme.colorScheme.onSurfaceVariant
			else -> MaterialTheme.colorScheme.onErrorContainer
		}
		val badgeBg by animateColorAsState(
			targetValue = targetBadgeBg,
			animationSpec = if (isReducedMotion) tween(60) else tween(260),
			label = "PermissionBadgeBg"
		)
		val badgeColor by animateColorAsState(
			targetValue = targetBadgeColor,
			animationSpec = if (isReducedMotion) tween(60) else tween(260),
			label = "PermissionBadgeColor"
		)
		val checkScale = remember { Animatable(1f) }
		var prevGranted by remember { mutableStateOf(isGranted) }
		LaunchedEffect(isGranted) {
			if (isGranted && !prevGranted && !isReducedMotion) {
				checkScale.snapTo(0.25f)
				checkScale.animateTo(
					targetValue = 1f,
					animationSpec = spring(dampingRatio = 0.45f, stiffness = 420f)
				)
			}
			prevGranted = isGranted
		}
		Surface(
			shape = CircleShape,
			color = badgeBg
		) {
			Row(
				modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
				verticalAlignment = CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(4.dp)
			) {
				AnimatedContent(
					targetState = isGranted,
					transitionSpec = {
						if (isReducedMotion) {
							fadeIn(tween(60)) togetherWith fadeOut(tween(60))
						} else {
							(scaleIn(spring(dampingRatio = 0.55f, stiffness = 500f), initialScale = 0.5f) + fadeIn()) togetherWith
								(scaleOut(targetScale = 0.5f) + fadeOut())
						}
					},
					label = "PermissionCheckIcon"
				) { granted ->
					Icon(
						imageVector = if (granted) Icons.Default.Check else Icons.Default.Close,
						contentDescription = null,
						tint = badgeColor,
						modifier = Modifier
							.size(11.dp)
							.graphicsLayer {
								scaleX = if (granted) checkScale.value else 1f
								scaleY = if (granted) checkScale.value else 1f
							}
					)
				}
				Text(
					text = statusText,
					style = MaterialTheme.typography.labelSmall,
					fontWeight = FontWeight.SemiBold,
					color = badgeColor
				)
			}
		}
		Icon(
			imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
			contentDescription = null,
			tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
			modifier = Modifier.size(16.dp)
		)
	}
}

private data class SetupWarningItem(
	val id: String,
	val title: String,
	val subtitle: String,
	val shortName: String,
	val actionText: String,
	val onClick: () -> Unit
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AutomationAndInstallBottomSheet(
	selectedTabIndex: Int,
	onSelectTabIndex: (Int) -> Unit,
	bgChecksEnabled: Boolean,
	showNotificationBlockedWarning: Boolean = false,
	isNotificationChannelBlocked: Boolean = false,
	onOpenNotificationSettings: () -> Unit = {},
	intervalHours: Int,
	windowEnabled: Boolean,
	windowMode: String,
	windowStartMinutes: Int,
	windowEndMinutes: Int,
	downloadWifiOnly: Boolean,
	bgCheckWifiOnly: Boolean,
	downloadChargingOnly: Boolean,
	useShizuku: Boolean,
	shizukuStatus: ShizukuSetupStatus,
	useRoot: Boolean,
	rootAvailable: Boolean?,
	autoInstallEnabled: Boolean,
	autoInstallWifiOnly: Boolean,
	autoInstallChargingOnly: Boolean,
	autoUpdateDeferMode: String = AutoUpdateDeferMode.OFF,
	onApplyPreset: (AutomationPreset) -> Unit,
	onToggleBackgroundChecks: (Boolean) -> Unit,
	onSelectIntervalHours: (Int) -> Unit,
	onToggleWindowEnabled: (Boolean) -> Unit,
	onOpenWindowConfig: () -> Unit,
	onDownloadWifiOnlyChanged: (Boolean) -> Unit,
	onBgCheckWifiOnlyChanged: (Boolean) -> Unit,
	onDownloadChargingOnlyChanged: (Boolean) -> Unit,
	onSelectInstallMethod: (SilentInstallMethod) -> Unit,
	onOpenShizukuSetup: () -> Unit,
	onOpenRootSetup: () -> Unit,
	onAutoInstallChanged: (Boolean) -> Unit,
	onAutoInstallWifiOnlyChanged: (Boolean) -> Unit,
	onAutoInstallChargingOnlyChanged: (Boolean) -> Unit,
	onAutoUpdateDeferModeChanged: (String) -> Unit = {},
	onDismiss: () -> Unit
) {
	val sheetState = rememberExpandedModalSheetState()
	val isAccessibleSheet = ApkUpTheme.isAccessibleUi

	val activePreset = detectAutomationPreset(
		bgChecksEnabled = bgChecksEnabled,
		intervalHours = intervalHours,
		windowEnabled = windowEnabled,
		windowMode = windowMode,
		windowStartMinutes = windowStartMinutes,
		windowEndMinutes = windowEndMinutes,
		downloadWifiOnly = downloadWifiOnly,
		bgCheckWifiOnly = bgCheckWifiOnly,
		useShizuku = useShizuku,
		shizukuReady = shizukuStatus.isReady,
		useRoot = useRoot,
		rootAvailable = rootAvailable
	)
	val currentInstallMethod = resolveCurrentInstallMethod(
		useShizuku = useShizuku,
		shizukuReady = shizukuStatus.isReady,
		useRoot = useRoot,
		rootAvailable = rootAvailable
	)

	ApkUpModalBottomSheet(
		onDismissRequest = onDismiss,
		paneTitle = stringResource(R.string.settings_section_automation_install),
		sheetState = sheetState,
		containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
		contentColor = MaterialTheme.colorScheme.onSurface,
		dragHandle = if (isAccessibleSheet) null else {
			{ BottomSheetDefaults.DragHandle() }
		}
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.verticalScroll(rememberScrollState())
				.navigationBarsPadding()
				.padding(horizontal = 20.dp)
				.padding(top = if (isAccessibleSheet) 18.dp else 4.dp, bottom = 28.dp),
			verticalArrangement = Arrangement.spacedBy(12.dp)
		) {
			Row(
				modifier = Modifier.fillMaxWidth(),
				verticalAlignment = CenterVertically,
				horizontalArrangement = Arrangement.SpaceBetween
			) {
				Text(
					text = stringResource(R.string.settings_section_automation_install),
					style = MaterialTheme.typography.titleMedium,
					fontWeight = FontWeight.Bold,
					modifier = Modifier.weight(1f).semantics { heading() }
				)
				if (activePreset == AutomationPreset.CUSTOM) {
					Surface(
						shape = CircleShape,
						color = MaterialTheme.colorScheme.secondaryContainer
					) {
						Text(
							text = stringResource(R.string.settings_automation_preset_custom),
							style = MaterialTheme.typography.labelSmall,
							fontWeight = FontWeight.SemiBold,
							color = MaterialTheme.colorScheme.onSecondaryContainer,
							modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
						)
					}
				}
			}

			// 3 Schnell-Presets oben
			val presetOptions = listOf(
				AutomationPreset.MANUAL to stringResource(R.string.settings_automation_preset_manual),
				AutomationPreset.BALANCED to stringResource(R.string.settings_automation_preset_balanced),
				AutomationPreset.FULL_AUTO to stringResource(R.string.settings_automation_preset_full_auto)
			)
			ApkUpAdaptiveSingleChoiceSelector(
				options = presetOptions.map { it.second },
				selectedIndex = presetOptions.indexOfFirst { it.first == activePreset },
				onSelect = { idx -> onApplyPreset(presetOptions[idx].first) },
				modifier = Modifier.fillMaxWidth()
			)

			// Fallback-Hinweis, falls Ausgewogen/Vollauto ohne Shizuku läuft
			if ((activePreset == AutomationPreset.BALANCED || activePreset == AutomationPreset.FULL_AUTO) && !shizukuStatus.isReady) {
				val hintRes = if (useRoot && rootAvailable == true) {
					R.string.settings_automation_fallback_root_hint
				} else {
					R.string.settings_automation_fallback_standard_hint
				}
				Surface(
					shape = RoundedCornerShape(12.dp),
					color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
					modifier = Modifier.fillMaxWidth()
				) {
					Text(
						text = stringResource(hintRes),
						style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.onPrimaryContainer,
						modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
					)
				}
			}

			if (showNotificationBlockedWarning) {
				Surface(
					shape = RoundedCornerShape(14.dp),
					color = MaterialTheme.colorScheme.errorContainer,
					modifier = Modifier.fillMaxWidth()
				) {
					Column(
						modifier = Modifier
							.fillMaxWidth()
							.padding(12.dp),
						verticalArrangement = Arrangement.spacedBy(8.dp)
					) {
						Text(
							text = stringResource(
								if (isNotificationChannelBlocked) {
									R.string.notification_channel_blocked_title
								} else {
									R.string.notification_permission_blocked_title
								}
							),
							style = MaterialTheme.typography.labelLarge,
							fontWeight = FontWeight.SemiBold,
							color = MaterialTheme.colorScheme.onErrorContainer
						)
						Text(
							text = stringResource(
								if (isNotificationChannelBlocked) {
									R.string.notification_channel_blocked_automation_desc
								} else {
									R.string.notification_permission_blocked_automation_desc
								}
							),
							style = MaterialTheme.typography.bodySmall,
							color = MaterialTheme.colorScheme.onErrorContainer
						)
						OutlinedButton(
							onClick = onOpenNotificationSettings,
							shape = CircleShape,
							modifier = Modifier.heightIn(min = 48.dp)
						) {
							Text(
								text = stringResource(R.string.notification_permission_open_settings),
								style = MaterialTheme.typography.labelLarge,
								fontWeight = FontWeight.SemiBold
							)
						}
					}
				}
			}

			// 2 Tabs: Suche & Netz | Installation
			val tabTitles = listOf(
				stringResource(R.string.settings_automation_tab_search_network),
				stringResource(R.string.settings_automation_tab_install)
			)
			ApkUpAdaptiveSingleChoiceSelector(
				options = tabTitles,
				selectedIndex = selectedTabIndex,
				onSelect = onSelectTabIndex,
				modifier = Modifier.fillMaxWidth()
			)

			if (selectedTabIndex == 0) {
				// TAB 0: Suche & Netz
				Surface(
					shape = RoundedCornerShape(16.dp),
					color = MaterialTheme.colorScheme.surfaceContainer,
					modifier = Modifier.fillMaxWidth()
				) {
					Column(
						modifier = Modifier.padding(14.dp),
						verticalArrangement = Arrangement.spacedBy(10.dp)
					) {
						Row(
							modifier = Modifier
								.fillMaxWidth()
								.clip(RoundedCornerShape(10.dp))
								.toggleable(
									value = bgChecksEnabled,
									role = Role.Switch,
									onValueChange = onToggleBackgroundChecks
								),
							verticalAlignment = CenterVertically,
							horizontalArrangement = Arrangement.spacedBy(10.dp)
						) {
							Column(modifier = Modifier.weight(1f)) {
								Text(
									text = stringResource(R.string.settings_background_checks),
									style = MaterialTheme.typography.bodyMedium,
									fontWeight = FontWeight.SemiBold
								)
								Text(
									text = stringResource(R.string.settings_background_interval_title),
									style = MaterialTheme.typography.bodySmall,
									color = MaterialTheme.colorScheme.onSurfaceVariant
								)
							}
							Switch(checked = bgChecksEnabled, onCheckedChange = null)
						}

						if (bgChecksEnabled) {
							val intervalOptions = listOf(
								BackgroundCheckInterval.HOURS_3.hours to "3h",
								BackgroundCheckInterval.HOURS_6.hours to "6h",
								BackgroundCheckInterval.HOURS_12.hours to "12h",
								BackgroundCheckInterval.HOURS_24.hours to "24h",
								BackgroundCheckInterval.HOURS_48.hours to "48h",
								BackgroundCheckInterval.DAYS_7.hours to "7d"
							)
							FlowRow(
								modifier = Modifier.fillMaxWidth(),
								horizontalArrangement = Arrangement.spacedBy(8.dp),
								verticalArrangement = Arrangement.spacedBy(6.dp)
							) {
								intervalOptions.forEach { (hours, shortLabel) ->
									FilterChip(
										selected = intervalHours == hours,
										onClick = { onSelectIntervalHours(hours) },
										leadingIcon = if (intervalHours == hours) {
											{
												Icon(
													imageVector = Icons.Default.Check,
													contentDescription = null,
													modifier = Modifier.size(FilterChipDefaults.IconSize)
												)
											}
										} else null,
										label = { Text(text = shortLabel, maxLines = 1) }
									)
								}
							}
						}

						HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

						val windowSubtitle = if (!windowEnabled) {
							stringResource(R.string.update_window_summary_off)
						} else {
							val startFmt = UpdateWindowEvaluator.formatMinutesOfDay(windowStartMinutes)
							val endFmt = UpdateWindowEvaluator.formatMinutesOfDay(windowEndMinutes)
							val modePrefix = if (windowMode == UpdateWindowMode.ALLOW_ONLY) {
								stringResource(R.string.settings_update_window_mode_allow)
							} else {
								stringResource(R.string.settings_update_window_mode_quiet)
							}
							"$modePrefix ($startFmt – $endFmt)"
						}
						val updateWindowTitle = stringResource(R.string.settings_update_window_title)
						Row(
							modifier = Modifier.fillMaxWidth(),
							verticalAlignment = CenterVertically
						) {
							Row(
								modifier = Modifier
									.weight(1f)
									.clip(RoundedCornerShape(10.dp))
									.clickable(role = Role.Button, onClick = onOpenWindowConfig)
									.padding(vertical = 4.dp),
								verticalAlignment = CenterVertically
							) {
								Column(modifier = Modifier.weight(1f)) {
									Text(
										text = updateWindowTitle,
										style = MaterialTheme.typography.bodyMedium,
										fontWeight = FontWeight.SemiBold
									)
									Text(
										text = windowSubtitle,
										style = MaterialTheme.typography.bodySmall,
										color = MaterialTheme.colorScheme.onSurfaceVariant
									)
								}
								Icon(
									imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
									contentDescription = null,
									tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
									modifier = Modifier
										.padding(horizontal = 4.dp)
										.size(20.dp)
								)
							}
							Box(
								modifier = Modifier
									.padding(horizontal = 4.dp)
									.width(1.dp)
									.height(26.dp)
									.background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
							)
							Switch(
								checked = windowEnabled,
								onCheckedChange = onToggleWindowEnabled,
								modifier = Modifier
									.padding(start = 4.dp)
									.semantics { contentDescription = updateWindowTitle }
							)
						}
					}
				}

				Surface(
					shape = RoundedCornerShape(16.dp),
					color = MaterialTheme.colorScheme.surfaceContainer,
					modifier = Modifier.fillMaxWidth()
				) {
					Column(modifier = Modifier.fillMaxWidth()) {
						Row(
							modifier = Modifier
								.fillMaxWidth()
								.toggleable(
									value = downloadWifiOnly,
									role = Role.Switch,
									onValueChange = onDownloadWifiOnlyChanged
								)
								.padding(horizontal = 14.dp, vertical = 12.dp),
							verticalAlignment = CenterVertically,
							horizontalArrangement = Arrangement.spacedBy(10.dp)
						) {
							Column(modifier = Modifier.weight(1f)) {
								Text(
									text = stringResource(R.string.settings_download_wifi_only),
									style = MaterialTheme.typography.bodyMedium,
									fontWeight = FontWeight.SemiBold
								)
								Text(
									text = stringResource(R.string.settings_download_wifi_only_desc),
									style = MaterialTheme.typography.bodySmall,
									color = MaterialTheme.colorScheme.onSurfaceVariant
								)
							}
							Switch(checked = downloadWifiOnly, onCheckedChange = null)
						}
						HorizontalDivider(
							modifier = Modifier.padding(horizontal = 14.dp),
							color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
						)
						Row(
							modifier = Modifier
								.fillMaxWidth()
								.toggleable(
									value = bgCheckWifiOnly,
									role = Role.Switch,
									onValueChange = onBgCheckWifiOnlyChanged
								)
								.padding(horizontal = 14.dp, vertical = 12.dp),
							verticalAlignment = CenterVertically,
							horizontalArrangement = Arrangement.spacedBy(10.dp)
						) {
							Column(modifier = Modifier.weight(1f)) {
								Text(
									text = stringResource(R.string.settings_bg_check_wifi_only),
									style = MaterialTheme.typography.bodyMedium,
									fontWeight = FontWeight.SemiBold
								)
								Text(
									text = stringResource(R.string.settings_bg_check_wifi_only_desc),
									style = MaterialTheme.typography.bodySmall,
									color = MaterialTheme.colorScheme.onSurfaceVariant
								)
							}
							Switch(checked = bgCheckWifiOnly, onCheckedChange = null)
						}
						HorizontalDivider(
							modifier = Modifier.padding(horizontal = 14.dp),
							color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
						)
						Row(
							modifier = Modifier
								.fillMaxWidth()
								.toggleable(
									value = downloadChargingOnly,
									role = Role.Switch,
									onValueChange = onDownloadChargingOnlyChanged
								)
								.padding(horizontal = 14.dp, vertical = 12.dp),
							verticalAlignment = CenterVertically,
							horizontalArrangement = Arrangement.spacedBy(10.dp)
						) {
							Column(modifier = Modifier.weight(1f)) {
								Text(
									text = stringResource(R.string.settings_auto_install_charging_only),
									style = MaterialTheme.typography.bodyMedium,
									fontWeight = FontWeight.SemiBold
								)
								Text(
									text = stringResource(R.string.settings_download_charging_only_desc),
									style = MaterialTheme.typography.bodySmall,
									color = MaterialTheme.colorScheme.onSurfaceVariant
								)
							}
							Switch(checked = downloadChargingOnly, onCheckedChange = null)
						}
					}
				}
			} else {
				// TAB 1: Installation (Standard | Shizuku | Root)
				Surface(
					shape = RoundedCornerShape(16.dp),
					color = MaterialTheme.colorScheme.surfaceContainer,
					modifier = Modifier.fillMaxWidth()
				) {
					Column(
						modifier = Modifier.padding(14.dp),
						verticalArrangement = Arrangement.spacedBy(10.dp)
					) {
						Text(
							text = stringResource(R.string.settings_automation_install_method_title),
							style = MaterialTheme.typography.labelLarge,
							fontWeight = FontWeight.Bold,
							color = MaterialTheme.colorScheme.primary
						)
						val methodOptions = listOf(
							SilentInstallMethod.STANDARD to stringResource(R.string.settings_automation_install_standard),
							SilentInstallMethod.SHIZUKU to "Shizuku",
							SilentInstallMethod.ROOT to "Root (su)"
						)
						ApkUpAdaptiveSingleChoiceSelector(
							options = methodOptions.map { it.second },
							selectedIndex = methodOptions.indexOfFirst { it.first == currentInstallMethod },
							onSelect = { idx -> onSelectInstallMethod(methodOptions[idx].first) },
							modifier = Modifier.fillMaxWidth()
						)

						val setupMinHeight = if (isAccessibleSheet) 48.dp else 40.dp
						Row(
							modifier = Modifier.fillMaxWidth(),
							horizontalArrangement = Arrangement.spacedBy(8.dp)
						) {
							OutlinedButton(
								onClick = onOpenShizukuSetup,
								shape = CircleShape,
								contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
								modifier = Modifier.weight(1f).heightIn(min = setupMinHeight)
							) {
								Text(
									text = if (shizukuStatus.isReady) {
										stringResource(R.string.settings_automation_shizuku_status_ok)
									} else {
										stringResource(R.string.settings_automation_shizuku_setup)
									},
									maxLines = 1,
									overflow = TextOverflow.Ellipsis
								)
							}
							OutlinedButton(
								onClick = onOpenRootSetup,
								shape = CircleShape,
								contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
								modifier = Modifier.weight(1f).heightIn(min = setupMinHeight)
							) {
								Text(
									text = if (useRoot && rootAvailable == true) {
										stringResource(R.string.settings_automation_root_status_ok)
									} else {
										stringResource(R.string.settings_automation_root_check)
									},
									maxLines = 1,
									overflow = TextOverflow.Ellipsis
								)
							}
						}
					}
				}

				if (useShizuku || useRoot) {
					Surface(
						shape = RoundedCornerShape(16.dp),
						color = MaterialTheme.colorScheme.surfaceContainer,
						modifier = Modifier.fillMaxWidth()
					) {
						Column(
							modifier = Modifier.padding(14.dp),
							verticalArrangement = Arrangement.spacedBy(8.dp)
						) {
							Row(
								modifier = Modifier
									.fillMaxWidth()
									.clip(RoundedCornerShape(10.dp))
									.toggleable(
										value = autoInstallEnabled,
										role = Role.Switch,
										onValueChange = onAutoInstallChanged
									),
								verticalAlignment = CenterVertically,
								horizontalArrangement = Arrangement.spacedBy(10.dp)
							) {
								Column(modifier = Modifier.weight(1f)) {
									Text(
										text = stringResource(R.string.settings_auto_install_title),
										style = MaterialTheme.typography.bodyMedium,
										fontWeight = FontWeight.SemiBold
									)
									Text(
										text = stringResource(R.string.settings_auto_install_desc),
										style = MaterialTheme.typography.bodySmall,
										color = MaterialTheme.colorScheme.onSurfaceVariant
									)
								}
								Switch(checked = autoInstallEnabled, onCheckedChange = null)
							}

							if (autoInstallEnabled) {
								Row(
									modifier = Modifier
										.fillMaxWidth()
										.horizontalScroll(rememberScrollState()),
									horizontalArrangement = Arrangement.spacedBy(8.dp),
									verticalAlignment = CenterVertically
								) {
									FilterChip(
										selected = autoInstallWifiOnly,
										onClick = { onAutoInstallWifiOnlyChanged(!autoInstallWifiOnly) },
										leadingIcon = if (autoInstallWifiOnly) {
											{
												Icon(
													imageVector = Icons.Default.Check,
													contentDescription = null,
													modifier = Modifier.size(FilterChipDefaults.IconSize)
												)
											}
										} else null,
										label = {
											Text(
												text = stringResource(R.string.settings_auto_install_wifi_only),
												style = MaterialTheme.typography.labelMedium,
												maxLines = 1
											)
										}
									)
									FilterChip(
										selected = autoInstallChargingOnly,
										onClick = { onAutoInstallChargingOnlyChanged(!autoInstallChargingOnly) },
										leadingIcon = if (autoInstallChargingOnly) {
											{
												Icon(
													imageVector = Icons.Default.Check,
													contentDescription = null,
													modifier = Modifier.size(FilterChipDefaults.IconSize)
												)
											}
										} else null,
										label = {
											Text(
												text = stringResource(R.string.settings_auto_install_charging_only),
												style = MaterialTheme.typography.labelMedium,
												maxLines = 1
											)
										}
									)
								}
								HorizontalDivider(
									color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
								)
								AutoUpdateDeferModeSection(
									selectedMode = autoUpdateDeferMode,
									isAccessible = isAccessibleSheet,
									onSelectMode = onAutoUpdateDeferModeChanged
								)
							}
						}
					}
				}
			}

			if (isAccessibleSheet) {
				OutlinedButton(
					onClick = onDismiss,
					modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
					shape = CircleShape
				) {
					Text(stringResource(R.string.a11y_close_action))
				}
			}
		}
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AutoUpdateDeferModeSection(
	selectedMode: String,
	isAccessible: Boolean,
	onSelectMode: (String) -> Unit,
	modifier: Modifier = Modifier
) {
	val normalized = AutoUpdateDeferMode.normalize(selectedMode)
	val deferOptions = listOf(
		AutoUpdateDeferMode.OFF to stringResource(R.string.settings_auto_install_defer_off),
		AutoUpdateDeferMode.FOREGROUND_ONLY to stringResource(R.string.settings_auto_install_defer_foreground),
		AutoUpdateDeferMode.FOREGROUND_AND_RECENTS to stringResource(R.string.settings_auto_install_defer_recents)
	)
	val descriptionText = when (normalized) {
		AutoUpdateDeferMode.FOREGROUND_ONLY -> stringResource(R.string.settings_auto_install_defer_desc_foreground)
		AutoUpdateDeferMode.FOREGROUND_AND_RECENTS -> stringResource(R.string.settings_auto_install_defer_desc_recents)
		else -> stringResource(R.string.settings_auto_install_defer_desc_off)
	}
	Column(
		modifier = modifier.fillMaxWidth(),
		verticalArrangement = Arrangement.spacedBy(6.dp)
	) {
		Text(
			text = stringResource(R.string.settings_auto_install_defer_title),
			style = MaterialTheme.typography.bodyMedium,
			fontWeight = FontWeight.SemiBold
		)
		Text(
			text = descriptionText,
			style = MaterialTheme.typography.bodySmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
			modifier = Modifier.semantics {
				liveRegion = LiveRegionMode.Polite
			}
		)
		ApkUpAdaptiveSingleChoiceSelector(
			options = deferOptions.map { it.second },
			selectedIndex = deferOptions.indexOfFirst { it.first == normalized },
			onSelect = { idx -> onSelectMode(deferOptions[idx].first) },
			modifier = Modifier
				.fillMaxWidth()
				.heightIn(min = if (isAccessible) 48.dp else 40.dp)
		)
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppLanguageBottomSheet(
	selectedTag: String,
	onSelectTag: (String) -> Unit,
	onDismiss: () -> Unit
) {
	val sheetState = rememberExpandedModalSheetState()
	val normalizedSelected = AppLocaleManager.normalizeLanguageTag(selectedTag)
	var searchQuery by rememberSaveable { mutableStateOf("") }
	val configuration = LocalConfiguration.current
	val activeLocale = remember(configuration) {
		if (configuration.locales.isEmpty) Locale.getDefault() else configuration.locales[0] ?: Locale.getDefault()
	}
	val languageItems = remember(activeLocale) {
		AppLocaleManager.SUPPORTED_LOCALES.map { option ->
			option to AppLocaleManager.localizedDisplayName(option.tag, activeLocale)
		}
	}
	val filteredItems = remember(languageItems, searchQuery) {
		val query = searchQuery.trim()
		if (query.isEmpty()) {
			languageItems
		} else {
			languageItems.filter { (option, subtitle) ->
				option.nativeName.contains(query, ignoreCase = true) ||
					(subtitle?.contains(query, ignoreCase = true) == true) ||
					option.tag.contains(query, ignoreCase = true)
			}
		}
	}

	ApkUpModalBottomSheet(
		onDismissRequest = onDismiss,
		paneTitle = stringResource(R.string.settings_language_sheet_title),
		sheetState = sheetState,
		containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
		contentColor = MaterialTheme.colorScheme.onSurface
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.navigationBarsPadding()
				.imePadding()
				.padding(horizontal = 24.dp)
				.padding(bottom = 24.dp),
			verticalArrangement = Arrangement.spacedBy(12.dp)
		) {
			ModalSheetHeader(
				title = stringResource(R.string.settings_language_sheet_title),
				subtitle = stringResource(R.string.settings_language_sheet_desc),
				titleStyle = MaterialTheme.typography.titleMedium,
				leadingIcon = {
					Box(
						modifier = Modifier
							.size(40.dp)
							.clip(RoundedCornerShape(12.dp))
							.background(MaterialTheme.colorScheme.surfaceContainerHigh),
						contentAlignment = Alignment.Center
					) {
						Icon(
							painter = painterResource(R.drawable.ic_language),
							contentDescription = null,
							tint = MaterialTheme.colorScheme.primary,
							modifier = Modifier.size(22.dp)
						)
					}
				},
				trailingAction = {
					IconButton(
						onClick = onDismiss,
						modifier = Modifier.size(48.dp)
					) {
						Icon(
							imageVector = Icons.Filled.Close,
							contentDescription = stringResource(R.string.a11y_close_action)
						)
					}
				}
			)

			val languageSearchAnnouncement = if (searchQuery.isNotBlank()) {
				if (filteredItems.isEmpty()) {
					stringResource(R.string.a11y_search_no_results)
				} else {
					stringResource(R.string.a11y_search_results_count, filteredItems.size)
				}
			} else {
				null
			}
			ApkUpSearchField(
				query = searchQuery,
				onQueryChange = { searchQuery = it },
				label = stringResource(R.string.settings_language_title),
				shape = RoundedCornerShape(28.dp),
				containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
				resultsAnnouncement = languageSearchAnnouncement,
				modifier = Modifier.fillMaxWidth()
			)

			LazyColumn(
				modifier = Modifier
					.fillMaxWidth()
					.weight(1f, fill = false)
					.selectableGroup(),
				verticalArrangement = Arrangement.spacedBy(6.dp)
			) {
				if (searchQuery.isBlank()) {
					item(key = "system_default") {
						val systemSelected = normalizedSelected == AppLocaleManager.SYSTEM_DEFAULT_TAG
						Surface(
							shape = RoundedCornerShape(14.dp),
							color = if (systemSelected) {
								MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
							} else {
								MaterialTheme.colorScheme.surfaceContainer
							},
							border = if (systemSelected) {
								BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
							} else {
								null
							},
							modifier = Modifier
								.fillMaxWidth()
								.heightIn(min = 48.dp)
								.clip(RoundedCornerShape(14.dp))
								.selectable(
									selected = systemSelected,
									role = Role.RadioButton,
									onClick = { onSelectTag(AppLocaleManager.SYSTEM_DEFAULT_TAG) }
								)
						) {
							Row(
								modifier = Modifier
									.fillMaxWidth()
									.heightIn(min = 48.dp)
									.padding(horizontal = 14.dp, vertical = 10.dp),
								verticalAlignment = Alignment.CenterVertically,
								horizontalArrangement = Arrangement.spacedBy(12.dp)
							) {
								RadioButton(selected = systemSelected, onClick = null)
								Column(modifier = Modifier.weight(1f)) {
									Text(
										text = stringResource(R.string.settings_language_system),
										style = MaterialTheme.typography.bodyMedium,
										fontWeight = if (systemSelected) FontWeight.SemiBold else FontWeight.Medium,
										color = MaterialTheme.colorScheme.onSurface
									)
									Text(
										text = stringResource(R.string.settings_language_system_desc),
										style = MaterialTheme.typography.bodySmall,
										color = MaterialTheme.colorScheme.onSurfaceVariant
									)
								}
							}
						}
					}
				}

				if (filteredItems.isEmpty() && searchQuery.isNotBlank()) {
					item(key = "language_search_empty") {
						Surface(
							shape = RoundedCornerShape(14.dp),
							color = MaterialTheme.colorScheme.surfaceContainerHigh,
							modifier = Modifier.fillMaxWidth()
						) {
							Text(
								text = stringResource(R.string.settings_language_search_empty),
								style = MaterialTheme.typography.bodyMedium,
								color = MaterialTheme.colorScheme.onSurfaceVariant,
								modifier = Modifier.padding(16.dp)
							)
						}
					}
				}
				items(filteredItems, key = { (option, _) -> option.tag }) { (option, localizedSubtitle) ->
					val isSelected = normalizedSelected == option.tag
					Surface(
						shape = RoundedCornerShape(14.dp),
						color = if (isSelected) {
							MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
						} else {
							MaterialTheme.colorScheme.surfaceContainer
						},
						border = if (isSelected) {
							BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
						} else {
							null
						},
						modifier = Modifier
							.fillMaxWidth()
							.heightIn(min = 48.dp)
							.clip(RoundedCornerShape(14.dp))
							.selectable(
								selected = isSelected,
								role = Role.RadioButton,
								onClick = { onSelectTag(option.tag) }
							)
					) {
						Row(
							modifier = Modifier
								.fillMaxWidth()
								.heightIn(min = 48.dp)
								.padding(horizontal = 14.dp, vertical = 10.dp),
							verticalAlignment = Alignment.CenterVertically,
							horizontalArrangement = Arrangement.spacedBy(12.dp)
						) {
							RadioButton(selected = isSelected, onClick = null)
							Column(modifier = Modifier.weight(1f)) {
								Text(
									text = option.nativeName,
									style = MaterialTheme.typography.bodyMedium,
									fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
									color = MaterialTheme.colorScheme.onSurface
								)
								if (localizedSubtitle != null) {
									Text(
										text = localizedSubtitle,
										style = MaterialTheme.typography.bodySmall,
										color = MaterialTheme.colorScheme.onSurfaceVariant
									)
								}
							}
							Text(
								text = option.tag,
								style = MaterialTheme.typography.labelSmall,
								color = MaterialTheme.colorScheme.onSurfaceVariant
							)
						}
					}
				}
			}
		}
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayStoreSettingsBottomSheet(
	selectedRegionCode: String,
	onSelectRegion: (String) -> Unit,
	onDismiss: () -> Unit
) {
	val sheetState = rememberExpandedModalSheetState()
	val normalizedSelected = com.apkup.util.play.PlayStoreRegion.normalizeRegionCode(selectedRegionCode)
	var searchQuery by rememberSaveable { mutableStateOf("") }
	val configuration = LocalConfiguration.current
	val activeLocale = remember(configuration) {
		if (configuration.locales.isEmpty) Locale.getDefault() else configuration.locales[0] ?: Locale.getDefault()
	}
	val autoCountryCode = remember(activeLocale) {
		com.apkup.repository.resolveActivePlayStoreLocale(activeLocale).country.ifBlank { "US" }
	}
	val autoCountryName = remember(autoCountryCode, activeLocale) {
		com.apkup.util.play.PlayStoreRegion.localizedDisplayName(autoCountryCode, activeLocale)
	}
	val regionItems = remember(activeLocale) {
		com.apkup.util.play.PlayStoreRegion.SUPPORTED_REGIONS
			.map { profile ->
				profile.countryCode to com.apkup.util.play.PlayStoreRegion.localizedDisplayName(
					profile.countryCode,
					activeLocale
				)
			}
			.sortedBy { (_, displayName) -> displayName.lowercase(activeLocale) }
	}
	val filteredRegions = remember(regionItems, searchQuery) {
		val query = searchQuery.trim()
		if (query.isEmpty()) {
			regionItems
		} else {
			regionItems.filter { (code, displayName) ->
				displayName.contains(query, ignoreCase = true) ||
					code.contains(query, ignoreCase = true)
			}
		}
	}

	ApkUpModalBottomSheet(
		onDismissRequest = onDismiss,
		paneTitle = stringResource(R.string.source_play),
		sheetState = sheetState,
		containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
		contentColor = MaterialTheme.colorScheme.onSurface
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.navigationBarsPadding()
				.imePadding()
				.padding(horizontal = 24.dp)
				.padding(bottom = 24.dp),
			verticalArrangement = Arrangement.spacedBy(12.dp)
		) {
			ModalSheetHeader(
				title = stringResource(R.string.source_play),
				subtitle = stringResource(R.string.settings_play_sheet_subtitle),
				titleStyle = MaterialTheme.typography.titleMedium,
				leadingIcon = {
					Box(
						modifier = Modifier
							.size(40.dp)
							.clip(RoundedCornerShape(12.dp))
							.background(MaterialTheme.colorScheme.surfaceContainerHigh),
						contentAlignment = Alignment.Center
					) {
						Icon(
							painter = painterResource(R.drawable.ic_play),
							contentDescription = null,
							tint = MaterialTheme.colorScheme.primary,
							modifier = Modifier.size(22.dp)
						)
					}
				},
				trailingAction = {
					IconButton(
						onClick = onDismiss,
						modifier = Modifier.size(48.dp)
					) {
						Icon(
							imageVector = Icons.Filled.Close,
							contentDescription = stringResource(R.string.a11y_close_action)
						)
					}
				}
			)

			Surface(
				modifier = Modifier.fillMaxWidth(),
				shape = RoundedCornerShape(14.dp),
				color = MaterialTheme.colorScheme.surfaceContainer
			) {
				Row(
					modifier = Modifier
						.fillMaxWidth()
						.padding(horizontal = 14.dp, vertical = 12.dp),
					verticalAlignment = Alignment.Top,
					horizontalArrangement = Arrangement.spacedBy(10.dp)
				) {
					Icon(
						imageVector = Icons.Filled.Info,
						contentDescription = null,
						tint = MaterialTheme.colorScheme.primary,
						modifier = Modifier
							.padding(top = 2.dp)
							.size(18.dp)
					)
					Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
						Text(
							text = stringResource(R.string.settings_play_rollout_notice_title),
							style = MaterialTheme.typography.labelLarge,
							fontWeight = FontWeight.SemiBold,
							color = MaterialTheme.colorScheme.onSurface
						)
						Text(
							text = stringResource(R.string.settings_play_rollout_notice_desc),
							style = MaterialTheme.typography.bodySmall,
							color = MaterialTheme.colorScheme.onSurfaceVariant
						)
					}
				}
			}

			Text(
				text = stringResource(R.string.settings_play_region_section_title),
				style = MaterialTheme.typography.labelLarge,
				fontWeight = FontWeight.SemiBold,
				color = MaterialTheme.colorScheme.onSurfaceVariant
			)

			val regionSearchAnnouncement = if (searchQuery.isNotBlank()) {
				if (filteredRegions.isEmpty()) {
					stringResource(R.string.a11y_search_no_results)
				} else {
					stringResource(R.string.a11y_search_results_count, filteredRegions.size)
				}
			} else {
				null
			}
			ApkUpSearchField(
				query = searchQuery,
				onQueryChange = { searchQuery = it },
				label = stringResource(R.string.settings_play_region_search_label),
				shape = RoundedCornerShape(28.dp),
				containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
				resultsAnnouncement = regionSearchAnnouncement,
				modifier = Modifier.fillMaxWidth()
			)

			LazyColumn(
				modifier = Modifier
					.fillMaxWidth()
					.weight(1f, fill = false)
					.selectableGroup(),
				verticalArrangement = Arrangement.spacedBy(6.dp)
			) {
				if (searchQuery.isBlank()) {
					item(key = "play_region_auto") {
						val autoSelected = normalizedSelected.isEmpty()
						Surface(
							shape = RoundedCornerShape(14.dp),
							color = if (autoSelected) {
								MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
							} else {
								MaterialTheme.colorScheme.surfaceContainer
							},
							border = if (autoSelected) {
								BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
							} else {
								null
							},
							modifier = Modifier
								.fillMaxWidth()
								.heightIn(min = 48.dp)
								.clip(RoundedCornerShape(14.dp))
								.selectable(
									selected = autoSelected,
									role = Role.RadioButton,
									onClick = { onSelectRegion(com.apkup.util.play.PlayStoreRegion.AUTO_REGION_CODE) }
								)
						) {
							Row(
								modifier = Modifier
									.fillMaxWidth()
									.heightIn(min = 48.dp)
									.padding(horizontal = 14.dp, vertical = 10.dp),
								verticalAlignment = Alignment.CenterVertically,
								horizontalArrangement = Arrangement.spacedBy(12.dp)
							) {
								RadioButton(selected = autoSelected, onClick = null)
								Column(modifier = Modifier.weight(1f)) {
									Text(
										text = stringResource(R.string.settings_play_region_auto),
										style = MaterialTheme.typography.bodyMedium,
										fontWeight = if (autoSelected) FontWeight.SemiBold else FontWeight.Medium,
										color = MaterialTheme.colorScheme.onSurface
									)
									Text(
										text = stringResource(
											R.string.settings_play_region_auto_desc,
											autoCountryName,
											autoCountryCode
										),
										style = MaterialTheme.typography.bodySmall,
										color = MaterialTheme.colorScheme.onSurfaceVariant
									)
								}
							}
						}
					}
				}

				if (filteredRegions.isEmpty() && searchQuery.isNotBlank()) {
					item(key = "play_region_search_empty") {
						Surface(
							shape = RoundedCornerShape(14.dp),
							color = MaterialTheme.colorScheme.surfaceContainerHigh,
							modifier = Modifier.fillMaxWidth()
						) {
							Text(
								text = stringResource(R.string.settings_play_region_search_empty),
								style = MaterialTheme.typography.bodyMedium,
								color = MaterialTheme.colorScheme.onSurfaceVariant,
								modifier = Modifier.padding(16.dp)
							)
						}
					}
				}
				items(filteredRegions, key = { (code, _) -> code }) { (code, displayName) ->
					val isSelected = normalizedSelected == code
					Surface(
						shape = RoundedCornerShape(14.dp),
						color = if (isSelected) {
							MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
						} else {
							MaterialTheme.colorScheme.surfaceContainer
						},
						border = if (isSelected) {
							BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
						} else {
							null
						},
						modifier = Modifier
							.fillMaxWidth()
							.heightIn(min = 48.dp)
							.clip(RoundedCornerShape(14.dp))
							.selectable(
								selected = isSelected,
								role = Role.RadioButton,
								onClick = { onSelectRegion(code) }
							)
					) {
						Row(
							modifier = Modifier
								.fillMaxWidth()
								.heightIn(min = 48.dp)
								.padding(horizontal = 14.dp, vertical = 10.dp),
							verticalAlignment = Alignment.CenterVertically,
							horizontalArrangement = Arrangement.spacedBy(12.dp)
						) {
							RadioButton(selected = isSelected, onClick = null)
							Text(
								text = displayName,
								style = MaterialTheme.typography.bodyMedium,
								fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
								color = MaterialTheme.colorScheme.onSurface,
								modifier = Modifier.weight(1f)
							)
							Text(
								text = code,
								style = MaterialTheme.typography.labelMedium,
								color = MaterialTheme.colorScheme.onSurfaceVariant
							)
						}
					}
				}
			}
		}
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ApkMirrorSettingsBottomSheet(
	directEnabled: Boolean,
	onDirectChanged: (Boolean) -> Unit,
	onDismiss: () -> Unit
) {
	val sheetState = rememberExpandedModalSheetState()

	ApkUpModalBottomSheet(
		onDismissRequest = onDismiss,
		paneTitle = stringResource(R.string.source_apkmirror),
		sheetState = sheetState,
		containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
		contentColor = MaterialTheme.colorScheme.onSurface
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.verticalScroll(rememberScrollState())
				.padding(horizontal = 24.dp)
				.padding(bottom = 32.dp),
			verticalArrangement = Arrangement.spacedBy(16.dp)
		) {
			ModalSheetHeader(
				title = stringResource(R.string.source_apkmirror),
				subtitle = stringResource(R.string.settings_apkmirror_direct_downloads),
				titleStyle = MaterialTheme.typography.titleMedium,
				leadingIcon = {
					Box(
						modifier = Modifier
							.size(40.dp)
							.clip(RoundedCornerShape(12.dp))
							.background(MaterialTheme.colorScheme.surfaceContainerHigh),
						contentAlignment = Alignment.Center
					) {
						Icon(
							painter = painterResource(R.drawable.ic_apkmirror),
							contentDescription = null,
							tint = MaterialTheme.colorScheme.primary,
							modifier = Modifier.size(22.dp)
						)
					}
				}
			)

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
							value = directEnabled,
							role = Role.Switch,
							onValueChange = onDirectChanged
						)
						.padding(horizontal = 16.dp, vertical = 14.dp),
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(12.dp)
				) {
					Column(modifier = Modifier.weight(1f)) {
						Text(
							text = stringResource(R.string.settings_apkmirror_direct_downloads),
							style = MaterialTheme.typography.bodyMedium,
							fontWeight = FontWeight.SemiBold
						)
						Text(
							text = stringResource(R.string.settings_apkmirror_direct_downloads_desc),
							style = MaterialTheme.typography.bodySmall,
							color = MaterialTheme.colorScheme.onSurfaceVariant
						)
					}
					Switch(
						checked = directEnabled,
						onCheckedChange = null
					)
				}
			}

			Surface(
				modifier = Modifier.fillMaxWidth(),
				shape = RoundedCornerShape(14.dp),
				color = MaterialTheme.colorScheme.surfaceContainer
			) {
				Row(
					modifier = Modifier
						.fillMaxWidth()
						.padding(horizontal = 14.dp, vertical = 10.dp),
					verticalAlignment = CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(10.dp)
				) {
					Icon(
						imageVector = Icons.Default.Info,
						contentDescription = null,
						tint = MaterialTheme.colorScheme.primary,
						modifier = Modifier.size(18.dp)
					)
					Text(
						text = stringResource(R.string.apkmirror_cloudflare_auto_hint),
						style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						modifier = Modifier.weight(1f)
					)
				}
			}

			FilledTonalButton(
				onClick = onDismiss,
				modifier = Modifier.fillMaxWidth(),
				shape = RoundedCornerShape(14.dp)
			) {
				Text(text = stringResource(R.string.shizuku_setup_close))
			}
		}
	}
}

internal fun detectSuggestedProjectRepos(
	repos: List<FDroidRepoConfig>,
	installedPackages: Set<String>
): List<Pair<FDroidRepoConfig, String>> {
	if (installedPackages.isEmpty()) return emptyList()
	return repos.mapNotNull { repo ->
		if (!repo.isBuiltIn || repo.enabled) return@mapNotNull null
		val matchedLabel = when (repo.id) {
			FDroidRepoConfig.ID_NEWPIPE -> {
				val hasNewPipe = installedPackages.any {
					it == "org.schabi.newpipe" || it == "org.polymorphicshade.newpipe"
				}
				if (hasNewPipe) "NewPipe" else null
			}
			FDroidRepoConfig.ID_MICROG -> {
				val hasMicroG = installedPackages.any {
					it.startsWith("org.microg.") ||
						it == "com.mgoogle.android.gms" ||
						it == "app.revanced.android.gms"
				}
				if (hasMicroG) "microG" else null
			}
			FDroidRepoConfig.ID_GUARDIAN -> {
				val hasGuardian = installedPackages.any {
					it.startsWith("info.guardianproject.") ||
						it == "org.torproject.android" ||
						it == "org.witness.proofmode" ||
						it == "org.havenapp.main"
				}
				if (hasGuardian) "Guardian Project" else null
			}
			else -> null
		}
		matchedLabel?.let { repo to it }
	}
}

private fun resolveBuiltInRepoDescriptionRes(repoId: String): Int? = when (repoId) {
	FDroidRepoConfig.ID_IZZYONDROID -> R.string.fdroid_repo_desc_izzy
	FDroidRepoConfig.ID_FDROID_OFFICIAL -> R.string.fdroid_repo_desc_fdroid
	FDroidRepoConfig.ID_NEWPIPE -> R.string.fdroid_repo_desc_newpipe
	FDroidRepoConfig.ID_MICROG -> R.string.fdroid_repo_desc_microg
	FDroidRepoConfig.ID_GUARDIAN -> R.string.fdroid_repo_desc_guardian
	else -> null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FDroidReposBottomSheet(
	repos: List<FDroidRepoConfig>,
	installedPackages: Set<String>,
	onToggleRepo: (String, Boolean) -> Unit,
	onAddCustomRepo: (rawUrl: String, explicitName: String, explicitFingerprint: String) -> Result<FDroidRepoConfig>,
	onRemoveCustomRepo: (String) -> Unit,
	onRenameCustomRepo: (repoId: String, newName: String) -> Boolean,
	onDismiss: () -> Unit
) {
	val sheetState = rememberExpandedModalSheetState()
	var showAddDialog by remember { mutableStateOf(false) }
	var renameTargetRepo by remember { mutableStateOf<FDroidRepoConfig?>(null) }

	ApkUpModalBottomSheet(
		onDismissRequest = onDismiss,
		paneTitle = stringResource(R.string.fdroid_repos_sheet_title),
		sheetState = sheetState,
		containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
		contentColor = MaterialTheme.colorScheme.onSurface
	) {
		FDroidReposSheetContent(
			repos = repos,
			installedPackages = installedPackages,
			onToggleRepo = onToggleRepo,
			onRequestAddCustomRepo = { showAddDialog = true },
			onRenameCustomRepo = { repo -> renameTargetRepo = repo },
			onRemoveCustomRepo = onRemoveCustomRepo,
			onDismiss = onDismiss
		)
	}

	if (showAddDialog) {
		var rawUrl by remember { mutableStateOf("") }
		var customName by remember { mutableStateOf("") }
		var customFingerprint by remember { mutableStateOf("") }
		var errorThrowable by remember { mutableStateOf<Throwable?>(null) }

		ApkUpAlertDialog(
			onDismissRequest = { showAddDialog = false },
			paneTitle = stringResource(R.string.fdroid_repo_add_title),
			shape = RoundedCornerShape(28.dp),
			containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
			title = { DialogTitle(text = stringResource(R.string.fdroid_repo_add_title)) },
			text = {
				Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
					Text(
						text = stringResource(R.string.fdroid_repo_add_desc),
						style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant
					)
					val isFingerprintError = (errorThrowable as? FDroidRepoValidationException)?.error in setOf(
						FDroidRepoError.INVALID_FINGERPRINT,
						FDroidRepoError.FINGERPRINT_REQUIRED
					)
					val localizedError = errorThrowable?.let { err ->
						when (err) {
							is FDroidRepoValidationException -> stringResource(err.error.toStringRes())
							else -> err.message ?: stringResource(R.string.deeplink_error_generic)
						}
					}
					val urlErrorMessage = if (!isFingerprintError) localizedError else null
					val fingerprintErrorMessage = if (isFingerprintError) localizedError else null
					ApkUpValidatedOutlinedTextField(
						value = rawUrl,
						onValueChange = {
							rawUrl = it
							errorThrowable = null
						},
						label = stringResource(R.string.fdroid_repo_url_label),
						placeholder = stringResource(R.string.fdroid_repo_url_hint),
						errorMessage = urlErrorMessage,
						singleLine = true,
						modifier = Modifier.fillMaxWidth()
					)
					OutlinedTextField(
						value = customName,
						onValueChange = { customName = it },
						label = { Text(stringResource(R.string.fdroid_repo_name_label)) },
						singleLine = true,
						modifier = Modifier.fillMaxWidth()
					)
					ApkUpValidatedOutlinedTextField(
						value = customFingerprint,
						onValueChange = {
							customFingerprint = it
							errorThrowable = null
						},
						label = stringResource(R.string.fdroid_repo_fingerprint_label),
						errorMessage = fingerprintErrorMessage,
						singleLine = true,
						modifier = Modifier.fillMaxWidth()
					)
				}
			},
			confirmButton = {
				Button(
					onClick = {
						val res = onAddCustomRepo(rawUrl, customName, customFingerprint)
						if (res.isSuccess) {
							showAddDialog = false
						} else {
							errorThrowable = res.exceptionOrNull()
						}
					},
					enabled = rawUrl.isNotBlank(),
					shape = CircleShape
				) {
					Text(stringResource(R.string.github_token_dialog_save))
				}
			},
			dismissButton = {
				TextButton(onClick = { showAddDialog = false }) {
					Text(stringResource(R.string.action_cancel))
				}
			}
		)
	}

	renameTargetRepo?.let { target ->
		var editedName by remember(target.id) { mutableStateOf(target.name) }
		ApkUpAlertDialog(
			onDismissRequest = { renameTargetRepo = null },
			paneTitle = stringResource(R.string.fdroid_repo_rename_title),
			title = { DialogTitle(text = stringResource(R.string.fdroid_repo_rename_title)) },
			text = {
				OutlinedTextField(
					value = editedName,
					onValueChange = { editedName = it },
					label = { Text(stringResource(R.string.fdroid_repo_name_label)) },
					singleLine = true,
					modifier = Modifier.fillMaxWidth()
				)
			},
			confirmButton = {
				Button(
					onClick = {
						if (onRenameCustomRepo(target.id, editedName)) {
							renameTargetRepo = null
						}
					},
					enabled = editedName.trim().isNotEmpty(),
					shape = CircleShape
				) {
					Text(stringResource(R.string.github_token_dialog_save))
				}
			},
			dismissButton = {
				TextButton(onClick = { renameTargetRepo = null }) {
					Text(stringResource(R.string.action_cancel))
				}
			}
		)
	}
}

@Composable
internal fun FDroidReposSheetContent(
	repos: List<FDroidRepoConfig>,
	installedPackages: Set<String>,
	onToggleRepo: (String, Boolean) -> Unit,
	onRequestAddCustomRepo: () -> Unit,
	onRenameCustomRepo: (FDroidRepoConfig) -> Unit,
	onRemoveCustomRepo: (String) -> Unit,
	onDismiss: () -> Unit,
	initialShowMoreOfficial: Boolean = false
) {
	val mainCatalogIds = remember {
		setOf(FDroidRepoConfig.ID_IZZYONDROID, FDroidRepoConfig.ID_FDROID_OFFICIAL)
	}
	val suggestions = remember(repos, installedPackages) {
		detectSuggestedProjectRepos(repos, installedPackages)
	}
	val primaryRepos = remember(repos, mainCatalogIds) {
		repos.filter { repo ->
			repo.id in mainCatalogIds || !repo.isBuiltIn || repo.enabled
		}
	}
	val collapsedProjectRepos = remember(repos, mainCatalogIds) {
		repos.filter { repo ->
			repo.isBuiltIn && repo.id !in mainCatalogIds && !repo.enabled
		}
	}
	var showMoreOfficialRepos by remember(initialShowMoreOfficial) {
		mutableStateOf(initialShowMoreOfficial)
	}

	Column(
		modifier = Modifier
			.fillMaxWidth()
			.verticalScroll(rememberScrollState())
			.padding(horizontal = 24.dp)
			.padding(bottom = 32.dp),
		verticalArrangement = Arrangement.spacedBy(14.dp)
	) {
		ModalSheetHeader(
			title = stringResource(R.string.fdroid_repos_sheet_title),
			subtitle = stringResource(R.string.fdroid_repos_sheet_desc),
			titleStyle = MaterialTheme.typography.titleMedium,
			leadingIcon = {
				Box(
					modifier = Modifier
						.size(40.dp)
						.clip(RoundedCornerShape(12.dp))
						.background(MaterialTheme.colorScheme.surfaceContainerHigh),
					contentAlignment = Alignment.Center
				) {
					Icon(
						painter = painterResource(R.drawable.ic_izzy),
						contentDescription = null,
						tint = MaterialTheme.colorScheme.primary,
						modifier = Modifier.size(22.dp)
					)
				}
			}
		)

		// Variante 3: Smart context banner when a matching app is installed and its official repo is off
		if (suggestions.isNotEmpty()) {
			Column(
				modifier = Modifier.fillMaxWidth(),
				verticalArrangement = Arrangement.spacedBy(8.dp)
			) {
				suggestions.forEach { (repo, appLabel) ->
					Surface(
						modifier = Modifier.fillMaxWidth(),
						shape = RoundedCornerShape(16.dp),
						color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
						border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
					) {
						Row(
							modifier = Modifier
								.fillMaxWidth()
								.padding(horizontal = 14.dp, vertical = 12.dp),
							verticalAlignment = Alignment.CenterVertically,
							horizontalArrangement = Arrangement.spacedBy(10.dp)
						) {
							Box(
								modifier = Modifier
									.size(34.dp)
									.clip(RoundedCornerShape(10.dp))
									.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
								contentAlignment = Alignment.Center
							) {
								Icon(
									painter = painterResource(com.apkup.ui.component.resolveScanSourceIcon(repo.name)),
									contentDescription = null,
									tint = MaterialTheme.colorScheme.primary,
									modifier = Modifier.size(18.dp)
								)
							}
							Column(modifier = Modifier.weight(1f)) {
								Text(
									text = stringResource(
										R.string.fdroid_repo_smart_suggestion_title,
										appLabel,
										repo.name
									),
									style = MaterialTheme.typography.bodyMedium,
									fontWeight = FontWeight.SemiBold,
									color = MaterialTheme.colorScheme.onPrimaryContainer
								)
								Text(
									text = stringResource(R.string.fdroid_repo_smart_suggestion_desc),
									style = MaterialTheme.typography.labelSmall,
									color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f)
								)
							}
							FilledTonalButton(
								onClick = { onToggleRepo(repo.id, true) },
								shape = CircleShape,
								contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
							) {
								Text(
									text = stringResource(R.string.fdroid_repo_activate_action),
									style = MaterialTheme.typography.labelMedium,
									fontWeight = FontWeight.SemiBold
								)
							}
						}
					}
				}
			}
		}

		Column(
			modifier = Modifier.fillMaxWidth(),
			verticalArrangement = Arrangement.spacedBy(8.dp)
		) {
			primaryRepos.forEach { repo ->
				FDroidRepoCard(
					repo = repo,
					onToggleRepo = onToggleRepo,
					onRenameCustomRepo = onRenameCustomRepo,
					onRemoveCustomRepo = onRemoveCustomRepo
				)
			}
		}

		// Variante 1: Collapse inactive official project repos behind a compact toggle
		if (collapsedProjectRepos.isNotEmpty()) {
			Column(
				modifier = Modifier.fillMaxWidth(),
				verticalArrangement = Arrangement.spacedBy(8.dp)
			) {
				Surface(
					modifier = Modifier
						.fillMaxWidth()
						.clip(RoundedCornerShape(14.dp))
						.clickable { showMoreOfficialRepos = !showMoreOfficialRepos },
					shape = RoundedCornerShape(14.dp),
					color = MaterialTheme.colorScheme.surfaceContainer,
					border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
				) {
					Row(
						modifier = Modifier
							.fillMaxWidth()
							.padding(horizontal = 16.dp, vertical = 12.dp),
						verticalAlignment = Alignment.CenterVertically,
						horizontalArrangement = Arrangement.SpaceBetween
					) {
						Text(
							text = stringResource(
								R.string.fdroid_repos_more_official,
								collapsedProjectRepos.size
							),
							style = MaterialTheme.typography.labelLarge,
							fontWeight = FontWeight.SemiBold,
							color = MaterialTheme.colorScheme.onSurface
						)
						Icon(
							imageVector = if (showMoreOfficialRepos) {
								Icons.Filled.KeyboardArrowUp
							} else {
								Icons.Filled.KeyboardArrowDown
							},
							contentDescription = null,
							tint = MaterialTheme.colorScheme.onSurfaceVariant,
							modifier = Modifier.size(20.dp)
						)
					}
				}

				AnimatedVisibility(
					visible = showMoreOfficialRepos,
					enter = expandVertically() + fadeIn(),
					exit = shrinkVertically() + fadeOut()
				) {
					Column(
						modifier = Modifier.fillMaxWidth(),
						verticalArrangement = Arrangement.spacedBy(8.dp)
					) {
						collapsedProjectRepos.forEach { repo ->
							FDroidRepoCard(
								repo = repo,
								onToggleRepo = onToggleRepo,
								onRenameCustomRepo = onRenameCustomRepo,
								onRemoveCustomRepo = onRemoveCustomRepo
							)
						}
					}
				}
			}
		}

		OutlinedButton(
			onClick = onRequestAddCustomRepo,
			modifier = Modifier.fillMaxWidth(),
			shape = RoundedCornerShape(14.dp)
		) {
			Icon(
				imageVector = Icons.Default.Add,
				contentDescription = null,
				modifier = Modifier.size(18.dp)
			)
			Spacer(Modifier.width(8.dp))
			Text(text = stringResource(R.string.fdroid_repo_add_button))
		}

		FilledTonalButton(
			onClick = onDismiss,
			modifier = Modifier.fillMaxWidth(),
			shape = RoundedCornerShape(14.dp)
		) {
			Text(text = stringResource(R.string.shizuku_setup_close))
		}
	}
}

@Composable
private fun FDroidRepoCard(
	repo: FDroidRepoConfig,
	onToggleRepo: (String, Boolean) -> Unit,
	onRenameCustomRepo: (FDroidRepoConfig) -> Unit,
	onRemoveCustomRepo: (String) -> Unit
) {
	var showTechDetails by remember(repo.id) { mutableStateOf(false) }
	val descriptionRes = remember(repo.id) { resolveBuiltInRepoDescriptionRes(repo.id) }

	Surface(
		modifier = Modifier.fillMaxWidth(),
		shape = RoundedCornerShape(16.dp),
		color = MaterialTheme.colorScheme.surfaceContainer
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = 16.dp, vertical = 12.dp),
			verticalArrangement = Arrangement.spacedBy(6.dp)
		) {
			Row(
				modifier = Modifier.fillMaxWidth(),
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(10.dp)
			) {
				Row(
					modifier = Modifier
						.weight(1f)
						.heightIn(min = 48.dp)
						.clip(RoundedCornerShape(12.dp))
						.expandableTriggerSemantics(
							expanded = showTechDetails,
							onClick = { showTechDetails = !showTechDetails }
						),
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(10.dp)
				) {
					Box(
						modifier = Modifier
							.size(34.dp)
							.clip(RoundedCornerShape(10.dp))
							.background(MaterialTheme.colorScheme.surfaceContainerHigh),
						contentAlignment = Alignment.Center
					) {
						Icon(
							painter = painterResource(com.apkup.ui.component.resolveScanSourceIcon(repo.name)),
							contentDescription = null,
							tint = if (repo.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
							modifier = Modifier.size(18.dp)
						)
					}
					Column(modifier = Modifier.weight(1f)) {
						Text(
							text = repo.name,
							style = MaterialTheme.typography.bodyMedium,
							fontWeight = FontWeight.SemiBold,
							maxLines = 1,
							overflow = TextOverflow.Ellipsis
						)
						if (descriptionRes != null) {
							Text(
								text = stringResource(descriptionRes),
								style = MaterialTheme.typography.bodySmall,
								color = MaterialTheme.colorScheme.onSurfaceVariant,
								maxLines = 2,
								overflow = TextOverflow.Ellipsis
							)
						} else {
							Text(
								text = repo.normalizedUrl,
								style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
								color = MaterialTheme.colorScheme.onSurfaceVariant,
								maxLines = 1,
								overflow = TextOverflow.Ellipsis
							)
						}
						Row(
							verticalAlignment = Alignment.CenterVertically,
							horizontalArrangement = Arrangement.spacedBy(4.dp)
						) {
							Text(
								text = stringResource(R.string.fdroid_repo_tech_details_toggle),
								style = MaterialTheme.typography.labelSmall,
								color = MaterialTheme.colorScheme.primary
							)
							Icon(
								imageVector = if (showTechDetails) {
									Icons.Filled.KeyboardArrowUp
								} else {
									Icons.Filled.KeyboardArrowDown
								},
								contentDescription = null,
								tint = MaterialTheme.colorScheme.primary,
								modifier = Modifier.size(14.dp)
							)
						}
					}
				}
				if (!repo.isBuiltIn) {
					androidx.compose.material3.IconButton(
						onClick = { onRenameCustomRepo(repo) }
					) {
						Icon(
							imageVector = Icons.Outlined.Edit,
							contentDescription = "${stringResource(R.string.fdroid_repo_rename_cd)}: ${repo.name}",
							tint = MaterialTheme.colorScheme.onSurfaceVariant
						)
					}
					androidx.compose.material3.IconButton(
						onClick = { onRemoveCustomRepo(repo.id) }
					) {
						Icon(
							imageVector = Icons.Default.Delete,
							contentDescription = "${stringResource(R.string.fdroid_repo_delete_cd)}: ${repo.name}",
							tint = MaterialTheme.colorScheme.error
						)
					}
				}
				Switch(
					checked = repo.enabled,
					onCheckedChange = { enabled -> onToggleRepo(repo.id, enabled) },
					modifier = Modifier.semantics { contentDescription = repo.name }
				)
			}

			// Always keep unpinned & TOFU trust badges visible on custom repos
			if (repo.normalizedFingerprint.isBlank()) {
				Surface(
					shape = CircleShape,
					color = MaterialTheme.colorScheme.tertiaryContainer
				) {
					Row(
						modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
						verticalAlignment = Alignment.CenterVertically,
						horizontalArrangement = Arrangement.spacedBy(4.dp)
					) {
						Icon(
							imageVector = Icons.Filled.Warning,
							contentDescription = null,
							tint = MaterialTheme.colorScheme.onTertiaryContainer,
							modifier = Modifier.size(12.dp)
						)
						Text(
							text = stringResource(R.string.custom_fdroid_unpinned_badge),
							style = MaterialTheme.typography.labelSmall,
							fontWeight = FontWeight.SemiBold,
							color = MaterialTheme.colorScheme.onTertiaryContainer
						)
					}
				}
				Text(
					text = stringResource(R.string.custom_fdroid_unpinned_hint),
					style = MaterialTheme.typography.labelSmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant
				)
			} else if (repo.isTofuPinned) {
				Surface(
					shape = CircleShape,
					color = MaterialTheme.colorScheme.secondaryContainer
				) {
					Row(
						modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
						verticalAlignment = Alignment.CenterVertically,
						horizontalArrangement = Arrangement.spacedBy(4.dp)
					) {
						Icon(
							imageVector = Icons.Filled.Info,
							contentDescription = null,
							tint = MaterialTheme.colorScheme.onSecondaryContainer,
							modifier = Modifier.size(12.dp)
						)
						Text(
							text = stringResource(R.string.custom_fdroid_tofu_pinned_badge),
							style = MaterialTheme.typography.labelSmall,
							fontWeight = FontWeight.SemiBold,
							color = MaterialTheme.colorScheme.onSecondaryContainer
						)
					}
				}
				Text(
					text = stringResource(
						R.string.custom_fdroid_tofu_pinned_hint,
						repo.normalizedFingerprint.take(16)
					),
					style = MaterialTheme.typography.labelSmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant
				)
			}

			AnimatedVisibility(
				visible = showTechDetails,
				enter = expandVertically() + fadeIn(),
				exit = shrinkVertically() + fadeOut()
			) {
				Column(
					modifier = Modifier
						.fillMaxWidth()
						.clip(RoundedCornerShape(10.dp))
						.background(MaterialTheme.colorScheme.surfaceContainerHigh)
						.padding(horizontal = 10.dp, vertical = 8.dp),
					verticalArrangement = Arrangement.spacedBy(4.dp)
				) {
					Text(
						text = repo.normalizedUrl,
						style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
						color = MaterialTheme.colorScheme.onSurfaceVariant
					)
					if (repo.normalizedFingerprint.length >= 16) {
						val shortFp = repo.normalizedFingerprint.take(8) + "…" + repo.normalizedFingerprint.takeLast(8)
						Text(
							text = "SHA-256: $shortFp",
							style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
							color = MaterialTheme.colorScheme.primary
						)
					}
				}
			}
		}
	}
}

@Composable
private fun ForgeSwitchSetting(
	entry: com.apkup.util.SourceHealthEntry?,
	hasToken: Boolean,
	tokenSetText: String,
	defaultNoTokenText: String,
	getValue: () -> Boolean,
	setValue: (Boolean) -> Unit,
	text: String,
	icon: Int,
	onClick: () -> Unit
) {
	val targetMillis = remember(entry) { entry?.activeCountdownTargetMillis() ?: 0L }
	val countdownSec = com.apkup.ui.component.rememberCountdownRemainingSeconds(targetMillis)
	val subtitle = buildForgeLiveSubtitle(
		entry = entry,
		hasToken = hasToken,
		tokenSetText = tokenSetText,
		defaultNoTokenText = defaultNoTokenText,
		countdownSec = countdownSec
	)
	SwitchSetting(
		getValue = getValue,
		setValue = setValue,
		text = text,
		icon = icon,
		subtitle = subtitle,
		onClick = onClick
	)
}

@Composable
private fun buildForgeLiveSubtitle(
	entry: com.apkup.util.SourceHealthEntry?,
	hasToken: Boolean,
	tokenSetText: String,
	defaultNoTokenText: String,
	countdownSec: Long
): String {
	val quota = if (entry?.rateLimitRemaining != null && entry.rateLimitTotal != null) {
		"${entry.rateLimitRemaining}/${entry.rateLimitTotal}"
	} else null

	return when {
		countdownSec > 0L -> {
			val resetLabel = stringResource(
				R.string.forge_live_reset_in,
				com.apkup.ui.component.formatLiveCountdown(countdownSec)
			)
			if (quota != null) "$quota · $resetLabel" else resetLabel
		}
		quota != null && hasToken -> "$quota · $tokenSetText"
		quota != null -> "$quota · ${stringResource(R.string.forge_live_tap_for_token)}"
		hasToken -> tokenSetText
		else -> defaultNoTokenText
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ObtainiumImportBottomSheet(
	preview: ObtainiumImportPreview,
	onDismiss: () -> Unit,
	onConfirmImport: (importMappings: Boolean, importFDroidRepos: Boolean, selectedWatchedPackages: Set<String>) -> Unit
) {
	val sheetState = rememberExpandedModalSheetState()
	var importMappings by remember(preview) { mutableStateOf(preview.matchedInstalledBindings.isNotEmpty()) }
	var importFDroidRepos by remember(preview) { mutableStateOf(preview.detectedFDroidRepos.isNotEmpty()) }
	var showSkippedDetails by remember(preview) { mutableStateOf(false) }
	val selectedWatched = remember(preview) {
		mutableStateMapOf<String, Boolean>().apply {
			preview.uninstalledCandidateApps.forEach { put(it.packageName, false) }
		}
	}

	val chosenWatchedSet = selectedWatched.filterValues { it }.keys
	val selectedActionCount = (if (importMappings) preview.matchedInstalledBindings.size else 0) +
		(if (importFDroidRepos) preview.detectedFDroidRepos.size else 0) +
		chosenWatchedSet.size +
		preview.matchedFDroidInstalledApps.size +
		preview.matchedIzzyInstalledApps.size
	val hasSelection = (importMappings && preview.matchedInstalledBindings.isNotEmpty()) ||
		(importFDroidRepos && preview.detectedFDroidRepos.isNotEmpty()) ||
		preview.enableOfficialFDroid ||
		preview.enableIzzyOnDroid ||
		chosenWatchedSet.isNotEmpty()
	val displayCount = if (selectedActionCount > 0) {
		selectedActionCount
	} else {
		(if (preview.enableOfficialFDroid) 1 else 0) + (if (preview.enableIzzyOnDroid) 1 else 0)
	}

	ApkUpModalBottomSheet(
		onDismissRequest = onDismiss,
		paneTitle = stringResource(R.string.obtainium_import_title),
		sheetState = sheetState,
		containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
		contentColor = MaterialTheme.colorScheme.onSurface
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.navigationBarsPadding()
				.imePadding()
		) {
			ModalSheetHeader(
				title = stringResource(R.string.obtainium_import_title),
				subtitle = stringResource(R.string.obtainium_import_subtitle, preview.totalEntries),
				titleStyle = MaterialTheme.typography.titleMedium,
				modifier = Modifier
					.padding(horizontal = 24.dp)
					.padding(bottom = 8.dp)
			)

			LazyColumn(
				modifier = Modifier
					.fillMaxWidth()
					.weight(1f, fill = false),
				contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp),
				verticalArrangement = Arrangement.spacedBy(12.dp)
			) {
				if (!preview.hasAnyImportableData) {
					item(key = "empty") {
						Surface(
							modifier = Modifier.fillMaxWidth(),
							shape = RoundedCornerShape(14.dp),
							color = MaterialTheme.colorScheme.surfaceContainer
						) {
							Text(
								text = stringResource(R.string.obtainium_import_nothing),
								style = MaterialTheme.typography.bodyMedium,
								modifier = Modifier.padding(14.dp)
							)
						}
					}
				} else {
					if (preview.matchedInstalledBindings.isNotEmpty()) {
						item(key = "matched_forge") {
							Surface(
								modifier = Modifier.fillMaxWidth(),
								shape = RoundedCornerShape(14.dp),
								color = MaterialTheme.colorScheme.surfaceContainer
							) {
								Row(
									modifier = Modifier
										.fillMaxWidth()
										.clip(RoundedCornerShape(14.dp))
										.toggleable(
											value = importMappings,
											role = Role.Checkbox,
											onValueChange = { importMappings = it }
										)
										.padding(horizontal = 12.dp, vertical = 10.dp),
									verticalAlignment = Alignment.CenterVertically,
									horizontalArrangement = Arrangement.spacedBy(8.dp)
								) {
									Checkbox(checked = importMappings, onCheckedChange = null)
									Column(modifier = Modifier.weight(1f)) {
										Text(
											text = stringResource(R.string.obtainium_import_section_mappings, preview.matchedInstalledBindings.size),
											style = MaterialTheme.typography.bodyMedium,
											fontWeight = FontWeight.SemiBold
										)
										val sampleNames = preview.matchedInstalledBindings.keys.take(4).joinToString(", ") { pkg ->
											preview.matchedInstalledNames[pkg] ?: pkg
										}
										Text(
											text = sampleNames,
											style = MaterialTheme.typography.bodySmall,
											color = MaterialTheme.colorScheme.onSurfaceVariant,
											maxLines = 2,
											overflow = TextOverflow.Ellipsis
										)
									}
								}
							}
						}
					}

					if (preview.matchedFDroidInstalledApps.isNotEmpty() || preview.matchedIzzyInstalledApps.isNotEmpty()) {
						item(key = "matched_fdroid_izzy") {
							Surface(
								modifier = Modifier.fillMaxWidth(),
								shape = RoundedCornerShape(14.dp),
								color = MaterialTheme.colorScheme.surfaceContainer
							) {
								Column(
									modifier = Modifier.padding(12.dp),
									verticalArrangement = Arrangement.spacedBy(4.dp)
								) {
									val totalStoreApps = preview.matchedFDroidInstalledApps.size + preview.matchedIzzyInstalledApps.size
									Text(
										text = stringResource(R.string.obtainium_import_section_store_apps, totalStoreApps),
										style = MaterialTheme.typography.bodyMedium,
										fontWeight = FontWeight.SemiBold
									)
									if (preview.matchedFDroidInstalledApps.isNotEmpty()) {
										val names = preview.matchedFDroidInstalledApps.take(4).joinToString(", ") { it.appName }
										Text(
											text = stringResource(
												R.string.obtainium_import_store_line,
												"F-Droid",
												preview.matchedFDroidInstalledApps.size,
												names
											),
											style = MaterialTheme.typography.bodySmall,
											color = MaterialTheme.colorScheme.onSurfaceVariant,
											maxLines = 2,
											overflow = TextOverflow.Ellipsis
										)
									}
									if (preview.matchedIzzyInstalledApps.isNotEmpty()) {
										val names = preview.matchedIzzyInstalledApps.take(4).joinToString(", ") { it.appName }
										Text(
											text = stringResource(
												R.string.obtainium_import_store_line,
												"IzzyOnDroid",
												preview.matchedIzzyInstalledApps.size,
												names
											),
											style = MaterialTheme.typography.bodySmall,
											color = MaterialTheme.colorScheme.onSurfaceVariant,
											maxLines = 2,
											overflow = TextOverflow.Ellipsis
										)
									}
								}
							}
						}
					}

					if (preview.detectedFDroidRepos.isNotEmpty()) {
						item(key = "detected_fdroid_repos") {
							Surface(
								modifier = Modifier.fillMaxWidth(),
								shape = RoundedCornerShape(14.dp),
								color = MaterialTheme.colorScheme.surfaceContainer
							) {
								Row(
									modifier = Modifier
										.fillMaxWidth()
										.clip(RoundedCornerShape(14.dp))
										.toggleable(
											value = importFDroidRepos,
											role = Role.Checkbox,
											onValueChange = { importFDroidRepos = it }
										)
										.padding(horizontal = 12.dp, vertical = 10.dp),
									verticalAlignment = Alignment.CenterVertically,
									horizontalArrangement = Arrangement.spacedBy(8.dp)
								) {
									Checkbox(checked = importFDroidRepos, onCheckedChange = null)
									Column(modifier = Modifier.weight(1f)) {
										Text(
											text = stringResource(R.string.obtainium_import_section_fdroid, preview.detectedFDroidRepos.size),
											style = MaterialTheme.typography.bodyMedium,
											fontWeight = FontWeight.SemiBold
										)
										Text(
											text = preview.detectedFDroidRepos.joinToString(", ") { it.name },
											style = MaterialTheme.typography.bodySmall,
											color = MaterialTheme.colorScheme.onSurfaceVariant,
											maxLines = 2,
											overflow = TextOverflow.Ellipsis
										)
									}
								}
							}
						}
					}

					if (preview.enableOfficialFDroid || preview.enableIzzyOnDroid) {
						item(key = "official_fdroid_hint") {
							Surface(
								modifier = Modifier.fillMaxWidth(),
								shape = RoundedCornerShape(14.dp),
								color = MaterialTheme.colorScheme.surfaceContainer
							) {
								val enabledSourcesLabel = buildList {
									if (preview.enableOfficialFDroid) add("F-Droid")
									if (preview.enableIzzyOnDroid) add("IzzyOnDroid")
								}.joinToString(" & ")
								Text(
									text = stringResource(R.string.obtainium_import_official_fdroid_hint, enabledSourcesLabel),
									style = MaterialTheme.typography.bodySmall,
									color = MaterialTheme.colorScheme.onSurfaceVariant,
									modifier = Modifier.padding(12.dp)
								)
							}
						}
					}

					if (preview.uninstalledCandidateApps.isNotEmpty()) {
						item(key = "watched_header") {
							Surface(
								modifier = Modifier.fillMaxWidth(),
								shape = RoundedCornerShape(14.dp),
								color = MaterialTheme.colorScheme.surfaceContainer
							) {
								Column(
									modifier = Modifier.padding(12.dp),
									verticalArrangement = Arrangement.spacedBy(4.dp)
								) {
									Text(
										text = stringResource(R.string.obtainium_import_section_watched, preview.uninstalledCandidateApps.size),
										style = MaterialTheme.typography.bodyMedium,
										fontWeight = FontWeight.SemiBold
									)
									Text(
										text = stringResource(R.string.obtainium_import_watched_desc),
										style = MaterialTheme.typography.bodySmall,
										color = MaterialTheme.colorScheme.onSurfaceVariant
									)
								}
							}
						}
						items(preview.uninstalledCandidateApps, key = { "watch_${it.packageName}" }) { candidate ->
							val checked = selectedWatched[candidate.packageName] == true
							Surface(
								modifier = Modifier.fillMaxWidth(),
								shape = RoundedCornerShape(12.dp),
								color = MaterialTheme.colorScheme.surfaceContainer
							) {
								Row(
									modifier = Modifier
										.fillMaxWidth()
										.clip(RoundedCornerShape(12.dp))
										.toggleable(
											value = checked,
											role = Role.Checkbox,
											onValueChange = { selectedWatched[candidate.packageName] = it }
										)
										.padding(horizontal = 12.dp, vertical = 8.dp),
									verticalAlignment = Alignment.CenterVertically,
									horizontalArrangement = Arrangement.spacedBy(8.dp)
								) {
									Checkbox(
										checked = checked,
										onCheckedChange = null
									)
									Column(modifier = Modifier.weight(1f)) {
										Text(
											text = candidate.appName,
											style = MaterialTheme.typography.bodySmall,
											fontWeight = FontWeight.SemiBold,
											maxLines = 1,
											overflow = TextOverflow.Ellipsis
										)
										Text(
											text = candidate.packageName,
											style = MaterialTheme.typography.labelSmall,
											color = MaterialTheme.colorScheme.onSurfaceVariant,
											maxLines = 1,
											overflow = TextOverflow.Ellipsis
										)
									}
								}
							}
						}
					}
				}

				if (preview.skippedEntries.isNotEmpty() || preview.skippedEntriesCount > 0) {
					val skippedTotal = maxOf(preview.skippedEntries.size, preview.skippedEntriesCount)
					item(key = "skipped_entries") {
						Surface(
							modifier = Modifier.fillMaxWidth(),
							shape = RoundedCornerShape(14.dp),
							color = MaterialTheme.colorScheme.surfaceContainer
						) {
							Column(modifier = Modifier.fillMaxWidth()) {
								Row(
									modifier = Modifier
										.fillMaxWidth()
										.clip(RoundedCornerShape(14.dp))
										.clickable(enabled = preview.skippedEntries.isNotEmpty()) {
											showSkippedDetails = !showSkippedDetails
										}
										.padding(horizontal = 12.dp, vertical = 10.dp),
									verticalAlignment = Alignment.CenterVertically,
									horizontalArrangement = Arrangement.spacedBy(8.dp)
								) {
									Text(
										text = stringResource(R.string.obtainium_import_skipped_hint, skippedTotal),
										style = MaterialTheme.typography.labelMedium,
										color = MaterialTheme.colorScheme.onSurfaceVariant,
										modifier = Modifier.weight(1f)
									)
									if (preview.skippedEntries.isNotEmpty()) {
										Icon(
											imageVector = if (showSkippedDetails) {
												Icons.Filled.KeyboardArrowUp
											} else {
												Icons.Filled.KeyboardArrowDown
											},
											contentDescription = null,
											tint = MaterialTheme.colorScheme.onSurfaceVariant,
											modifier = Modifier.size(18.dp)
										)
									}
								}
								AnimatedVisibility(visible = showSkippedDetails) {
									Column(
										modifier = Modifier
											.fillMaxWidth()
											.padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
										verticalArrangement = Arrangement.spacedBy(6.dp)
									) {
										preview.skippedEntries.forEach { skipped ->
											val reasonText = when (skipped.reason) {
												com.apkup.data.obtainium.ObtainiumSkipReason.INVALID_PACKAGE_ID ->
													stringResource(R.string.obtainium_skip_reason_invalid_pkg)
												com.apkup.data.obtainium.ObtainiumSkipReason.UNSUPPORTED_SOURCE ->
													stringResource(R.string.obtainium_skip_reason_unsupported_source)
												com.apkup.data.obtainium.ObtainiumSkipReason.INVALID_OR_UNSAFE_URL ->
													stringResource(R.string.obtainium_skip_reason_invalid_url)
											}
											val metaParts = buildList {
												if (skipped.packageId.isNotBlank()) add(skipped.packageId)
												if (skipped.host.isNotBlank()) add(skipped.host)
												add(reasonText)
											}.joinToString(" · ")
											Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
												Text(
													text = skipped.appName,
													style = MaterialTheme.typography.bodySmall,
													fontWeight = FontWeight.SemiBold,
													maxLines = 1,
													overflow = TextOverflow.Ellipsis
												)
												Text(
													text = metaParts,
													style = MaterialTheme.typography.labelSmall,
													color = MaterialTheme.colorScheme.onSurfaceVariant,
													maxLines = 2,
													overflow = TextOverflow.Ellipsis
												)
											}
										}
									}
								}
							}
						}
					}
				}
			}

			HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
			Row(
				modifier = Modifier
					.fillMaxWidth()
					.padding(horizontal = 24.dp, vertical = 14.dp),
				horizontalArrangement = Arrangement.spacedBy(10.dp)
			) {
				FilledTonalButton(
					onClick = onDismiss,
					modifier = Modifier.weight(1f),
					shape = CircleShape
				) {
					Text(text = stringResource(android.R.string.cancel))
				}
				Button(
					onClick = { onConfirmImport(importMappings, importFDroidRepos, chosenWatchedSet) },
					enabled = hasSelection,
					modifier = Modifier.weight(1f),
					shape = CircleShape
				) {
					Text(
						text = if (displayCount > 0) {
							stringResource(R.string.starred_import_btn_apply, displayCount)
						} else {
							stringResource(R.string.obtainium_import_btn_apply)
						},
						maxLines = 1,
						overflow = TextOverflow.Ellipsis
					)
				}
			}
		}
	}
}

private fun readUtf8FromSafUri(
	context: Context,
	uri: android.net.Uri,
	maxBytes: Int = SettingsViewModel.MAX_BACKUP_JSON_CHARS
): String? = runCatching {
	context.contentResolver.openInputStream(uri)?.use { stream ->
		val out = java.io.ByteArrayOutputStream()
		val buf = ByteArray(8192)
		var total = 0
		while (true) {
			val read = stream.read(buf)
			if (read == -1) break
			total += read
			if (total > maxBytes) {
				throw IllegalArgumentException("SAF file exceeds maximum allowed size ($maxBytes bytes)")
			}
			out.write(buf, 0, read)
		}
		out.toString(Charsets.UTF_8.name())
	}
}.getOrNull()

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AboutHeaderVersionRow(
	appName: String,
	versionName: String,
	versionCode: Int,
	modifier: Modifier = Modifier,
	onCopyFeedback: (String) -> Unit = {}
) {
	FlowRow(
		modifier = modifier,
		horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
		verticalArrangement = Arrangement.spacedBy(2.dp, CenterVertically),
		itemVerticalAlignment = CenterVertically
	) {
		Text(
			text = appName,
			style = MaterialTheme.typography.titleMedium,
			fontWeight = FontWeight.Bold,
			color = MaterialTheme.colorScheme.onSurface,
			maxLines = 1
		)
		Text(
			text = "•",
			style = MaterialTheme.typography.labelMedium,
			color = MaterialTheme.colorScheme.onSurfaceVariant
		)
		CopyableVersionBadge(
			versionName = versionName,
			versionCode = versionCode,
			onCopyFeedback = onCopyFeedback
		)
	}
}

@Composable
internal fun CopyableVersionBadge(
	versionName: String,
	versionCode: Int,
	modifier: Modifier = Modifier,
	onCopyFeedback: (String) -> Unit = {}
) {
	@Suppress("DEPRECATION")
	val clipboard = LocalClipboardManager.current
	val haptic = LocalHapticFeedback.current
	val isAccessibleUi = ApkUpTheme.isAccessibleUi
	val isReducedMotion = ApkUpTheme.isReducedMotion

	val shortSemVer = versionName
		.substringBefore("+")
		.removePrefix("v")
		.removePrefix("V")
		.trim()
	val displayVersion = "v$shortSemVer ($versionCode)"
	val copyPayload = "v${versionName.removePrefix("v").removePrefix("V")} (Build $versionCode)"
	val copyActionLabel = stringResource(R.string.a11y_copy_version_action)
	var copied by remember(copyPayload) { mutableStateOf(false) }

	LaunchedEffect(copied) {
		if (copied) {
			delay(1500L)
			copied = false
		}
	}

	Surface(
		shape = RoundedCornerShape(8.dp),
		color = if (copied) ApkUpTheme.colors.successContainer else Color.Transparent,
		modifier = modifier
			.then(if (isAccessibleUi) Modifier.heightIn(min = 48.dp) else Modifier)
			.clip(RoundedCornerShape(8.dp))
			.clickable(role = Role.Button, onClickLabel = copyActionLabel) {
				clipboard.setText(AnnotatedString(copyPayload))
				haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
				copied = true
				onCopyFeedback(copyPayload)
			}
	) {
		AnimatedContent(
			targetState = copied,
			transitionSpec = {
				if (isReducedMotion) {
					fadeIn(tween(80)) togetherWith fadeOut(tween(80))
				} else {
					(scaleIn(initialScale = 0.94f) + fadeIn(tween(160))) togetherWith
						(scaleOut(targetScale = 0.94f) + fadeOut(tween(120)))
				}
			},
			label = "VersionCopyMorph"
		) { isCopied ->
			Row(
				modifier = Modifier.padding(
					horizontal = if (isAccessibleUi) 10.dp else 4.dp,
					vertical = if (isAccessibleUi) 10.dp else 2.dp
				),
				verticalAlignment = CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(4.dp)
			) {
				if (isCopied) {
					Icon(
						imageVector = Icons.Filled.Check,
						contentDescription = null,
						tint = ApkUpTheme.colors.onSuccessContainer,
						modifier = Modifier.size(if (isAccessibleUi) 16.dp else 13.dp)
					)
					Text(
						text = stringResource(R.string.version_copied_snack, copyPayload),
						style = MaterialTheme.typography.labelMedium,
						fontWeight = FontWeight.SemiBold,
						color = ApkUpTheme.colors.onSuccessContainer,
						maxLines = 2
					)
				} else {
					Text(
						text = displayVersion,
						style = MaterialTheme.typography.labelMedium,
						fontWeight = FontWeight.SemiBold,
						color = MaterialTheme.colorScheme.primary,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis
					)
				}
			}
		}
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImportExportBackupBottomSheet(
	isAccessibleUi: Boolean,
	selectedTabIndex: Int,
	onSelectTabIndex: (Int) -> Unit,
	onDismiss: () -> Unit,
	onAutoImportFile: () -> Unit,
	onOpenStarredImport: () -> Unit,
	onExportBackup: () -> Unit,
	onExportObtainium: () -> Unit,
	rollbackEnabled: Boolean,
	rollbackBudgetMb: Int,
	rollbackMaxAgeDays: Int,
	rollbackBackupCount: Int,
	rollbackBackupTotalBytes: Long,
	onToggleRollbackEnabled: (Boolean) -> Unit,
	onRollbackBudgetSelected: (Int) -> Unit,
	onRollbackMaxAgeSelected: (Int) -> Unit,
	onClearAllRollbackBackups: () -> Unit,
	includeLogcatInDiagnostics: Boolean,
	onToggleIncludeLogcat: (Boolean) -> Unit,
	isSharingDiagnosticLog: Boolean,
	onSaveDiagnosticLog: () -> Unit,
	onShareDiagnosticLog: () -> Unit
) {
	val sheetState = rememberExpandedModalSheetState()
	ApkUpModalBottomSheet(
		onDismissRequest = onDismiss,
		paneTitle = stringResource(R.string.settings_backup_hub_title),
		sheetState = sheetState,
		containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
		contentColor = MaterialTheme.colorScheme.onSurface,
		dragHandle = if (isAccessibleUi) null else {
			{
				Box(
					modifier = Modifier
						.padding(vertical = 12.dp)
						.width(36.dp)
						.height(4.dp)
						.clip(CircleShape)
						.background(MaterialTheme.colorScheme.outlineVariant)
				)
			}
		}
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.verticalScroll(rememberScrollState())
				.navigationBarsPadding()
				.padding(horizontal = 24.dp)
				.padding(top = if (isAccessibleUi) 18.dp else 0.dp, bottom = 28.dp)
		) {
			ImportExportBackupSheetContent(
				isAccessibleUi = isAccessibleUi,
				selectedTabIndexOverride = selectedTabIndex,
				onSelectTabIndexOverride = onSelectTabIndex,
				onAutoImportFile = onAutoImportFile,
				onOpenStarredImport = onOpenStarredImport,
				onExportBackup = onExportBackup,
				onExportObtainium = onExportObtainium,
				rollbackEnabled = rollbackEnabled,
				rollbackBudgetMb = rollbackBudgetMb,
				rollbackMaxAgeDays = rollbackMaxAgeDays,
				rollbackBackupCount = rollbackBackupCount,
				rollbackBackupTotalBytes = rollbackBackupTotalBytes,
				onToggleRollbackEnabled = onToggleRollbackEnabled,
				onRollbackBudgetSelected = onRollbackBudgetSelected,
				onRollbackMaxAgeSelected = onRollbackMaxAgeSelected,
				onClearAllRollbackBackups = onClearAllRollbackBackups,
				includeLogcatInDiagnostics = includeLogcatInDiagnostics,
				onToggleIncludeLogcat = onToggleIncludeLogcat,
				isSharingDiagnosticLog = isSharingDiagnosticLog,
				onSaveDiagnosticLog = onSaveDiagnosticLog,
				onShareDiagnosticLog = onShareDiagnosticLog
			)
		}
	}
}

@Composable
internal fun ImportExportBackupSheetContent(
	isAccessibleUi: Boolean,
	onAutoImportFile: () -> Unit,
	onOpenStarredImport: () -> Unit,
	onExportBackup: () -> Unit,
	onExportObtainium: () -> Unit,
	rollbackEnabled: Boolean = true,
	rollbackBudgetMb: Int = 1024,
	rollbackMaxAgeDays: Int = 14,
	rollbackBackupCount: Int = 0,
	rollbackBackupTotalBytes: Long = 0L,
	onToggleRollbackEnabled: (Boolean) -> Unit = {},
	onRollbackBudgetSelected: (Int) -> Unit = {},
	onRollbackMaxAgeSelected: (Int) -> Unit = {},
	onClearAllRollbackBackups: () -> Unit = {},
	includeLogcatInDiagnostics: Boolean = false,
	onToggleIncludeLogcat: (Boolean) -> Unit = {},
	isSharingDiagnosticLog: Boolean = false,
	onSaveDiagnosticLog: () -> Unit = {},
	onShareDiagnosticLog: () -> Unit = {},
	initialTabIndex: Int = 0,
	selectedTabIndexOverride: Int? = null,
	onSelectTabIndexOverride: ((Int) -> Unit)? = null
) {
	val compactButtonHeight = if (isAccessibleUi) 48.dp else 40.dp
	val twoColContentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
	var internalTabIndex by rememberSaveable(initialTabIndex) { mutableIntStateOf(initialTabIndex.coerceIn(0, 2)) }
	val selectedTabIndex = (selectedTabIndexOverride ?: internalTabIndex).coerceIn(0, 2)
	val updateTab: (Int) -> Unit = { next ->
		val clamped = next.coerceIn(0, 2)
		if (onSelectTabIndexOverride != null) onSelectTabIndexOverride(clamped)
		else internalTabIndex = clamped
	}

	Column(
		modifier = Modifier.fillMaxWidth(),
		verticalArrangement = Arrangement.spacedBy(12.dp)
	) {
		Text(
			text = stringResource(R.string.settings_backup_hub_title),
			style = MaterialTheme.typography.titleMedium,
			fontWeight = FontWeight.Bold,
			modifier = Modifier.semantics { heading() }
		)

		val tabLabels = listOf(
			stringResource(R.string.settings_backup_tab_import_export),
			stringResource(R.string.settings_backup_tab_rollbacks),
			stringResource(R.string.settings_backup_tab_diagnostics)
		)
		ApkUpAdaptiveSingleChoiceSelector(
			options = tabLabels,
			selectedIndex = selectedTabIndex,
			onSelect = updateTab,
			modifier = Modifier.fillMaxWidth()
		)

		when (selectedTabIndex) {
			0 -> {
				// 1 gemeinsame Import-Karte (Datei + Stars nebeneinander, kompakte 40dp Buttons)
				Surface(
					shape = RoundedCornerShape(16.dp),
					color = MaterialTheme.colorScheme.surfaceContainer,
					modifier = Modifier.fillMaxWidth()
				) {
					Column(
						modifier = Modifier.padding(14.dp),
						verticalArrangement = Arrangement.spacedBy(8.dp)
					) {
						Text(
							text = stringResource(R.string.settings_backup_section_import),
							style = MaterialTheme.typography.labelLarge,
							fontWeight = FontWeight.Bold,
							color = MaterialTheme.colorScheme.primary
						)
						Text(
							text = stringResource(R.string.settings_backup_import_combined_desc),
							style = MaterialTheme.typography.bodySmall,
							color = MaterialTheme.colorScheme.onSurfaceVariant
						)
						Row(
							modifier = Modifier.fillMaxWidth(),
							horizontalArrangement = Arrangement.spacedBy(10.dp),
							verticalAlignment = CenterVertically
						) {
							Button(
								onClick = onAutoImportFile,
								shape = CircleShape,
								contentPadding = twoColContentPadding,
								modifier = Modifier
									.weight(1f)
									.heightIn(min = compactButtonHeight)
							) {
								Icon(
									painter = painterResource(R.drawable.ic_download),
									contentDescription = null,
									modifier = Modifier.size(16.dp)
								)
								Spacer(modifier = Modifier.width(6.dp))
								Text(
									text = stringResource(R.string.settings_backup_import_file_short),
									maxLines = 1,
									overflow = TextOverflow.Ellipsis
								)
							}
							FilledTonalButton(
								onClick = onOpenStarredImport,
								shape = CircleShape,
								contentPadding = twoColContentPadding,
								modifier = Modifier
									.weight(1f)
									.heightIn(min = compactButtonHeight)
							) {
								Icon(
									painter = painterResource(R.drawable.ic_github),
									contentDescription = null,
									modifier = Modifier.size(16.dp)
								)
								Spacer(modifier = Modifier.width(6.dp))
								Text(
									text = stringResource(R.string.settings_backup_import_stars_short),
									maxLines = 1,
									overflow = TextOverflow.Ellipsis
								)
							}
						}
					}
				}

				// 2. Exportieren (ApkUp / Obtainium & ObtainX)
				Surface(
					shape = RoundedCornerShape(16.dp),
					color = MaterialTheme.colorScheme.surfaceContainer,
					modifier = Modifier.fillMaxWidth()
				) {
					Column(
						modifier = Modifier.padding(14.dp),
						verticalArrangement = Arrangement.spacedBy(8.dp)
					) {
						Text(
							text = stringResource(R.string.settings_backup_section_export),
							style = MaterialTheme.typography.labelLarge,
							fontWeight = FontWeight.Bold,
							color = MaterialTheme.colorScheme.primary
						)
						Row(
							modifier = Modifier.fillMaxWidth(),
							horizontalArrangement = Arrangement.spacedBy(10.dp),
							verticalAlignment = CenterVertically
						) {
							OutlinedButton(
								onClick = onExportBackup,
								shape = CircleShape,
								contentPadding = twoColContentPadding,
								modifier = Modifier
									.weight(1f)
									.heightIn(min = compactButtonHeight)
							) {
								Icon(
									imageVector = Icons.Default.Share,
									contentDescription = null,
									modifier = Modifier.size(16.dp)
								)
								Spacer(modifier = Modifier.width(6.dp))
								Text(
									text = stringResource(R.string.settings_backup_export_apkup),
									maxLines = 1,
									overflow = TextOverflow.Ellipsis
								)
							}
							OutlinedButton(
								onClick = onExportObtainium,
								shape = CircleShape,
								contentPadding = twoColContentPadding,
								modifier = Modifier
									.weight(1f)
									.heightIn(min = compactButtonHeight)
							) {
								Icon(
									imageVector = Icons.Default.Share,
									contentDescription = null,
									modifier = Modifier.size(16.dp)
								)
								Spacer(modifier = Modifier.width(6.dp))
								Text(
									text = stringResource(R.string.settings_backup_export_obtainium),
									maxLines = 1,
									overflow = TextOverflow.Ellipsis
								)
							}
						}
					}
				}
			}

			1 -> {
				com.apkup.ui.component.RollbackSettingsContent(
					enabled = rollbackEnabled,
					budgetMb = rollbackBudgetMb,
					maxAgeDays = rollbackMaxAgeDays,
					backupCount = rollbackBackupCount,
					backupTotalBytes = rollbackBackupTotalBytes,
					onToggleEnabled = onToggleRollbackEnabled,
					onBudgetSelected = onRollbackBudgetSelected,
					onMaxAgeSelected = onRollbackMaxAgeSelected,
					onClearAllBackups = onClearAllRollbackBackups
				)
			}

			else -> {
				Surface(
					shape = RoundedCornerShape(16.dp),
					color = MaterialTheme.colorScheme.surfaceContainer,
					modifier = Modifier.fillMaxWidth()
				) {
					Column(
						modifier = Modifier.padding(14.dp),
						verticalArrangement = Arrangement.spacedBy(10.dp)
					) {
						Text(
							text = stringResource(R.string.settings_section_diagnostics),
							style = MaterialTheme.typography.labelLarge,
							fontWeight = FontWeight.Bold,
							color = MaterialTheme.colorScheme.primary,
							modifier = Modifier.semantics { heading() }
						)
						Text(
							text = stringResource(R.string.settings_diagnostics_description),
							style = MaterialTheme.typography.bodySmall,
							color = MaterialTheme.colorScheme.onSurfaceVariant
						)
						Row(
							modifier = Modifier
								.fillMaxWidth()
								.clip(RoundedCornerShape(12.dp))
								.toggleable(
									value = includeLogcatInDiagnostics,
									role = Role.Checkbox,
									onValueChange = onToggleIncludeLogcat
								)
								.padding(vertical = 2.dp),
							verticalAlignment = CenterVertically,
							horizontalArrangement = Arrangement.spacedBy(8.dp)
						) {
							Checkbox(
								checked = includeLogcatInDiagnostics,
								onCheckedChange = null
							)
							Text(
								text = stringResource(R.string.settings_diagnostics_include_logcat),
								style = MaterialTheme.typography.bodySmall,
								color = MaterialTheme.colorScheme.onSurface
							)
						}
						Row(
							modifier = Modifier.fillMaxWidth(),
							horizontalArrangement = Arrangement.spacedBy(10.dp),
							verticalAlignment = CenterVertically
						) {
							OutlinedButton(
								onClick = onSaveDiagnosticLog,
								shape = CircleShape,
								contentPadding = twoColContentPadding,
								modifier = Modifier
									.weight(1f)
									.heightIn(min = compactButtonHeight)
							) {
								Icon(
									painter = painterResource(R.drawable.ic_download),
									contentDescription = null,
									modifier = Modifier.size(16.dp)
								)
								Spacer(modifier = Modifier.width(6.dp))
								Text(
									text = stringResource(R.string.action_save_diagnostic_log),
									maxLines = 1,
									overflow = TextOverflow.Ellipsis
								)
							}
							FilledTonalButton(
								onClick = onShareDiagnosticLog,
								enabled = !isSharingDiagnosticLog,
								shape = CircleShape,
								contentPadding = twoColContentPadding,
								modifier = Modifier
									.weight(1f)
									.heightIn(min = compactButtonHeight)
							) {
								Icon(
									imageVector = Icons.Default.Share,
									contentDescription = null,
									modifier = Modifier.size(16.dp)
								)
								Spacer(modifier = Modifier.width(6.dp))
								Text(
									text = stringResource(R.string.action_share_diagnostic_log),
									maxLines = 1,
									overflow = TextOverflow.Ellipsis
								)
							}
						}
					}
				}
			}
		}
	}
}

private class PersistableOpenDocumentTreeContract : ActivityResultContracts.OpenDocumentTree() {
	override fun createIntent(context: Context, input: Uri?): Intent {
		return super.createIntent(context, input).apply {
			addFlags(
				Intent.FLAG_GRANT_READ_URI_PERMISSION or
					Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
					Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
					Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
			)
		}
	}
}
