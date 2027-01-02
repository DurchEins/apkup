package com.apkup.ui.screen

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.DateUtils
import androidx.annotation.VisibleForTesting
import androidx.core.content.FileProvider
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import com.apkup.ui.component.AutoResizeText
import com.apkup.ui.component.ApkUpActionSurface
import com.apkup.ui.component.StatusAnnouncementRegion
import com.apkup.ui.component.selectableMenuItemSemantics
import com.apkup.ui.component.triStateFilterGroup
import com.apkup.ui.component.installedAppsGridColumnCount
import com.apkup.ui.component.rememberExpandedModalSheetState
import com.apkup.util.Themer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.apkup.R
import com.apkup.ui.component.AppDiskUsageCard
import com.apkup.ui.component.DiskUsageInlineBanner
import com.apkup.ui.component.DiskUsageSizePill
import com.apkup.util.AppDiskUsage
import com.apkup.util.UsageStatsPermissionHelper
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.snack.TextSnack
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppSourceGroup
import com.apkup.data.ui.AppSourceSubFilter
import com.apkup.data.ui.AppStatusFilter
import com.apkup.data.ui.AppsFilterState
import com.apkup.data.ui.AppsSortOrder
import com.apkup.data.ui.AppsUiState
import com.apkup.data.ui.BulkIgnoreAction
import com.apkup.data.ui.InstallOrigin
import com.apkup.data.ui.RECENTLY_UPDATED_WINDOW_MILLIS
import com.apkup.data.ui.filterAndSortInstalledApps
import com.apkup.data.ui.formatUpdatedViaSourceLabel
import com.apkup.data.ui.resolveAppSourceSubFilter
import com.apkup.data.ui.resolveBulkIgnoreAction
import com.apkup.data.ui.shouldShowUpdatedViaPill
import com.apkup.repository.RepoMappingManager
import com.apkup.ui.component.ApkUpAlertDialog
import com.apkup.ui.component.ApkUpModalBottomSheet
import com.apkup.ui.component.ModalSheetHeader
import com.apkup.ui.component.ApkUpSearchField
import com.apkup.ui.component.ApkUpSearchFieldVariant
import com.apkup.ui.component.ApkUpValidatedOutlinedTextField
import com.apkup.ui.component.AppEmptyState
import com.apkup.ui.component.CollapsibleScrollHeader
import com.apkup.ui.component.LinkRepoDialog
import com.apkup.ui.theme.ApkUpTheme
import com.apkup.ui.component.PinAppSourceBottomSheet
import com.apkup.ui.component.RefreshIcon
import com.apkup.ui.component.sourcePriorityLabel
import com.apkup.ui.component.LoadingGrid
import com.apkup.ui.component.LoadingImageApp
import com.apkup.ui.component.UpdateHistoryBottomSheet
import com.apkup.ui.component.rememberCollapsibleHeaderState
import com.apkup.util.SnackBar
import com.apkup.util.openAppInPlayStore
import com.apkup.util.openAppSystemSettings
import com.apkup.util.openUrl
import com.apkup.util.requestAppUninstall
import com.apkup.viewmodel.AppsViewModel
import com.apkup.viewmodel.AppsViewModel.ScopeTab
import com.apkup.viewmodel.SettingsViewModel
import com.apkup.viewmodel.UpdatesViewModel
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun AppsScreen(
	viewModel: AppsViewModel = koinViewModel(),
	updatesViewModel: UpdatesViewModel = koinViewModel(),
	settingsViewModel: SettingsViewModel = koinViewModel(),
	onOpenSettings: () -> Unit = {}
) {
	viewModel.state().collectAsStateWithLifecycle().value.onLoading {
		AppsScreenLoading()
	}.onError {
		AppsScreenError()
	}.onSuccess {
		AppsScreenSuccess(viewModel, updatesViewModel, settingsViewModel, it, onOpenSettings = onOpenSettings)
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppsScreenSuccess(
	viewModel: AppsViewModel,
	updatesViewModel: UpdatesViewModel,
	settingsViewModel: SettingsViewModel = koinViewModel(),
	state: AppsUiState.Success,
	onOpenSettings: () -> Unit = {}
) = Column(
	modifier = Modifier
		.fillMaxSize()
		.background(MaterialTheme.colorScheme.background)
) {
	val resources = LocalResources.current
	val searchQuery by viewModel.searchQuery().collectAsStateWithLifecycle()
	val pinnedAppSources by viewModel.pinnedAppSources().collectAsStateWithLifecycle()
	var pinTargetApp by remember { mutableStateOf<AppInstalled?>(null) }
	val filterState by viewModel.filterState().collectAsStateWithLifecycle()
	val scopeTab by viewModel.scopeTab().collectAsStateWithLifecycle()
	val viewMode by viewModel.viewMode().collectAsStateWithLifecycle()
	val showSystemApps by viewModel.showSystemAppsFlow.collectAsStateWithLifecycle()
	val customBindings by viewModel.customRepoBindingsFlow.collectAsStateWithLifecycle()
	val lastInstalledUpdateSources by viewModel.lastInstalledUpdateSourcesFlow.collectAsStateWithLifecycle()
	val manualAppSourceOverrides by viewModel.manualAppSourceOverridesFlow().collectAsStateWithLifecycle()
	val builtInBindings = remember(state.apps) { viewModel.getKnownBindings() }
	var searchExpanded by rememberSaveable { mutableStateOf(false) }
	var showHistorySheet by rememberSaveable { mutableStateOf(false) }
	var historySheetPackageFilter by rememberSaveable { mutableStateOf<String?>(null) }
	var historySheetAppName by rememberSaveable { mutableStateOf<String?>(null) }
	val updateHistoryEntries by updatesViewModel.updateHistoryFlow.collectAsStateWithLifecycle()
	val historyCountByPackage = remember(updateHistoryEntries) {
		updateHistoryEntries.groupingBy { it.packageName }.eachCount()
	}
	var showWatchAppSheet by rememberSaveable { mutableStateOf(false) }
	var watchAddedEasterEggTick by remember { mutableIntStateOf(0) }
	var showShareScopeDialog by rememberSaveable { mutableStateOf(false) }
	var showFDroidReposSheet by rememberSaveable { mutableStateOf(false) }
	var showApkMirrorSheet by rememberSaveable { mutableStateOf(false) }
	val fdroidRepos by settingsViewModel.fdroidReposFlow.collectAsStateWithLifecycle()
	var sortOrder by rememberSaveable { mutableStateOf(viewModel.getAppsSortOrder()) }
	val context = LocalContext.current
	val lifecycleOwner = LocalLifecycleOwner.current
	val diskUsageByPackage by viewModel.diskUsageByPackage().collectAsStateWithLifecycle()
	val isLoadingDiskUsage by viewModel.isLoadingDiskUsage().collectAsStateWithLifecycle()
	val hasUsageStatsPermission by viewModel.hasUsageStatsPermission().collectAsStateWithLifecycle()
	var diskBannerDismissed by rememberSaveable { mutableStateOf(false) }
	var pendingUsageAccessReturn by rememberSaveable { mutableStateOf(false) }
	var showUsageRestrictedHelp by rememberSaveable { mutableStateOf(false) }

	val onGrantUsageAccess: () -> Unit = remember(context) {
		{
			pendingUsageAccessReturn = true
			UsageStatsPermissionHelper.openUsageAccessSettings(context)
		}
	}
	val onOpenAppInfoSettings: () -> Unit = remember(context) {
		{
			UsageStatsPermissionHelper.openAppDetailsSettings(context)
		}
	}

	val snackBar: SnackBar = koinInject()
	val themer: Themer = koinInject()
	val configuredGridColumns by themer.appsGridColumnsFlow().collectAsStateWithLifecycle()
	var isSelectionModeActive by remember { mutableStateOf(false) }
	var selectedPackages by remember { mutableStateOf<Set<String>>(emptySet()) }
	val isSelectionMode = isSelectionModeActive || selectedPackages.isNotEmpty()

	// Tier 1 Predictive Back: Exit selection mode first, then search
	BackHandler(enabled = isSelectionMode) {
		selectedPackages = emptySet()
		isSelectionModeActive = false
	}
	BackHandler(enabled = !isSelectionMode && (searchExpanded || searchQuery.isNotBlank())) {
		viewModel.setSearchQuery("")
		searchExpanded = false
	}

	val userAppsCount = remember(state.apps) { state.apps.count { !it.isSystemApp } }
	val systemAppsCount = remember(state.apps) { state.apps.count { it.isSystemApp } }

	// Scope filter (User vs System)
	val scopedApps = remember(state.apps, scopeTab, showSystemApps) {
		if (!showSystemApps) {
			state.apps.filter { !it.isSystemApp }
		} else {
			when (scopeTab) {
				ScopeTab.USER -> state.apps.filter { !it.isSystemApp }
				ScopeTab.SYSTEM -> state.apps.filter { it.isSystemApp }
			}
		}
	}

	LaunchedEffect(sortOrder, scopedApps, hasUsageStatsPermission) {
		if (sortOrder == AppsSortOrder.DISK_SIZE) {
			val installedPkgs = scopedApps.asSequence()
				.filterNot { it.isWatchedOnly }
				.map { it.packageName }
				.toList()
			viewModel.ensureDiskUsageLoaded(context, installedPkgs)
		}
	}

	val usageStatsScope = rememberCoroutineScope()
	DisposableEffect(lifecycleOwner, sortOrder, scopedApps) {
		val observer = LifecycleEventObserver { _, event ->
			if (event == Lifecycle.Event.ON_RESUME) {
				usageStatsScope.launch {
					val changed = viewModel.refreshUsageStatsPermissionAsync(context)
					val grantedNow = viewModel.hasUsageStatsPermission().value
					if (grantedNow) {
						pendingUsageAccessReturn = false
						showUsageRestrictedHelp = false
					} else if (pendingUsageAccessReturn) {
						pendingUsageAccessReturn = false
						showUsageRestrictedHelp = true
					}
					if ((changed || grantedNow) && sortOrder == AppsSortOrder.DISK_SIZE) {
						val installedPkgs = scopedApps.asSequence()
							.filterNot { it.isWatchedOnly }
							.map { it.packageName }
							.toList()
						viewModel.ensureDiskUsageLoaded(context, installedPkgs, forceRefresh = changed)
					}
				}
			}
		}
		lifecycleOwner.lifecycle.addObserver(observer)
		onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
	}

	val (subFilterCounts, resolvedSubFilterByPkg) = remember(
		scopedApps,
		customBindings,
		builtInBindings,
		pinnedAppSources,
		lastInstalledUpdateSources,
		manualAppSourceOverrides
	) {
		val counts = mutableMapOf<AppSourceSubFilter, Int>()
		val byPkg = HashMap<String, AppSourceSubFilter>(scopedApps.size)
		for (app in scopedApps) {
			val manualSub = manualAppSourceOverrides[app.packageName]?.let { raw ->
				AppSourceSubFilter.entries.firstOrNull { it.name == raw }
			}
			val sub = resolveAppSourceSubFilter(
				app = app,
				customBinding = customBindings[app.packageName],
				builtInBinding = builtInBindings[app.packageName],
				pinnedSourceKey = pinnedAppSources[app.packageName],
				lastInstalledSourceName = lastInstalledUpdateSources[app.packageName],
				manualOverrideSubFilter = manualSub
			)
			byPkg[app.packageName] = sub
			counts[sub] = (counts[sub] ?: 0) + 1
		}
		counts to byPkg
	}

	val statusCounts = remember(scopedApps) {
		val recentCutoff = System.currentTimeMillis() - RECENTLY_UPDATED_WINDOW_MILLIS
		mapOf(
			AppStatusFilter.WATCHED to scopedApps.count { it.isWatchedOnly },
			AppStatusFilter.RECENTLY_UPDATED to scopedApps.count { it.lastUpdateTime >= recentCutoff },
			AppStatusFilter.IGNORED to scopedApps.count { it.ignored }
		)
	}

	// Secondary filter chips, search & sorting
	val filteredApps = remember(
		scopedApps,
		searchQuery,
		filterState,
		sortOrder,
		customBindings,
		builtInBindings,
		pinnedAppSources,
		lastInstalledUpdateSources,
		manualAppSourceOverrides,
		diskUsageByPackage
	) {
		filterAndSortInstalledApps(
			apps = scopedApps,
			searchQuery = searchQuery,
			filterState = filterState,
			sortOrder = sortOrder,
			customBindings = customBindings,
			builtInBindings = builtInBindings,
			pinnedSources = pinnedAppSources,
			lastInstalledUpdateSources = lastInstalledUpdateSources,
			manualSourceOverrides = manualAppSourceOverrides,
			diskUsageByPackage = if (sortOrder == AppsSortOrder.DISK_SIZE) diskUsageByPackage else emptyMap()
		)
	}

	val selectablePackages = remember(filteredApps) {
		filteredApps.asSequence()
			.filter { !it.isWatchedOnly }
			.map { it.packageName }
			.toSet()
	}

	LaunchedEffect(filterState, scopeTab, searchQuery) {
		if (isSelectionModeActive || selectedPackages.isNotEmpty()) {
			selectedPackages = emptySet()
			isSelectionModeActive = false
		}
	}

	LaunchedEffect(selectablePackages) {
		if (selectedPackages.isNotEmpty()) {
			val pruned = selectedPackages.intersect(selectablePackages)
			if (pruned != selectedPackages) {
				selectedPackages = pruned
			}
		}
		if (isSelectionModeActive && selectablePackages.isEmpty()) {
			isSelectionModeActive = false
		}
	}

	val selectedApps = remember(filteredApps, selectedPackages) {
		filteredApps.filter { it.packageName in selectedPackages && !it.isWatchedOnly }
	}
	val allSelectableSelected = selectablePackages.isNotEmpty() && selectablePackages.all { it in selectedPackages }
	val bulkIgnoreAction = remember(selectedApps) {
		resolveBulkIgnoreAction(selectedApps)
	}
	val togglePackageSelection: (String) -> Unit = { pkg ->
		if (pkg in selectablePackages) {
			isSelectionModeActive = true
			selectedPackages = if (pkg in selectedPackages) {
				selectedPackages - pkg
			} else {
				selectedPackages + pkg
			}
		}
	}
	val startSelectionWithPackage: (String) -> Unit = { pkg ->
		if (pkg in selectablePackages) {
			isSelectionModeActive = true
			selectedPackages = selectedPackages + pkg
		}
	}

	val subFilterLabels = AppSourceSubFilter.entries.associateWith { sourceSubFilterLabel(it) }

	// Group apps preserving active sort order (flat when sorted by recently updated)
	val groupedApps = remember(
		filteredApps,
		sortOrder,
		resolvedSubFilterByPkg,
		subFilterLabels
	) {
		when (sortOrder) {
			AppsSortOrder.NAME_ASC, AppsSortOrder.NAME_DESC -> {
				val map = linkedMapOf<String, MutableList<AppInstalled>>()
				for (app in filteredApps) {
					val firstChar = app.name.trim().firstOrNull()?.uppercaseChar() ?: '#'
					val key = if (firstChar in 'A'..'Z') firstChar.toString() else "#"
					map.getOrPut(key) { mutableListOf() }.add(app)
				}
				map
			}
			AppsSortOrder.SOURCE -> {
				val map = linkedMapOf<String, MutableList<AppInstalled>>()
				for (app in filteredApps) {
					val sub = resolvedSubFilterByPkg[app.packageName] ?: resolveAppSourceSubFilter(app)
					val key = subFilterLabels[sub] ?: sub.name
					map.getOrPut(key) { mutableListOf() }.add(app)
				}
				map
			}
			AppsSortOrder.LAST_UPDATED, AppsSortOrder.DISK_SIZE -> emptyMap()
		}
	}

	val isAccessibleUi = ApkUpTheme.isAccessibleUi
	val effectiveViewMode = if (isAccessibleUi) "list" else viewMode
	val listState = rememberLazyListState()
	val gridState = rememberLazyGridState()
	val coroutineScope = rememberCoroutineScope()
	var lastScrollResetKey by remember {
		mutableStateOf(Triple(sortOrder, filterState, scopeTab to searchQuery.trim()))
	}
	LaunchedEffect(sortOrder, filterState, scopeTab, searchQuery, effectiveViewMode) {
		val currentKey = Triple(sortOrder, filterState, scopeTab to searchQuery.trim())
		if (lastScrollResetKey != currentKey) {
			lastScrollResetKey = currentKey
			if (effectiveViewMode == "list") {
				listState.scrollToItem(0)
			} else {
				gridState.scrollToItem(0)
			}
		}
	}
	var isScrollingDown by remember { mutableStateOf(true) }
	var prevIndex by remember { mutableIntStateOf(0) }
	var prevOffset by remember { mutableIntStateOf(0) }

	// Scroll tracker for floating button
	LaunchedEffect(effectiveViewMode, listState, gridState) {
		if (effectiveViewMode == "list") {
			snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
				.collect { (index, offset) ->
					val movedDown = index > prevIndex || (index == prevIndex && offset > prevOffset + 6)
					val movedUp = index < prevIndex || (index == prevIndex && offset < prevOffset - 6)
					when {
						!listState.canScrollForward && listState.canScrollBackward -> isScrollingDown = false
						!listState.canScrollBackward && listState.canScrollForward -> isScrollingDown = true
						movedDown && listState.canScrollForward -> isScrollingDown = true
						movedUp && listState.canScrollBackward -> isScrollingDown = false
					}
					prevIndex = index
					prevOffset = offset
				}
		} else {
			snapshotFlow { gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset }
				.collect { (index, offset) ->
					val movedDown = index > prevIndex || (index == prevIndex && offset > prevOffset + 6)
					val movedUp = index < prevIndex || (index == prevIndex && offset < prevOffset - 6)
					when {
						!gridState.canScrollForward && gridState.canScrollBackward -> isScrollingDown = false
						!gridState.canScrollBackward && gridState.canScrollForward -> isScrollingDown = true
						movedDown && gridState.canScrollForward -> isScrollingDown = true
						movedUp && gridState.canScrollBackward -> isScrollingDown = false
					}
					prevIndex = index
					prevOffset = offset
				}
		}
	}

	val showFastScrollFab by remember(filteredApps.size, effectiveViewMode) {
		derivedStateOf {
			if (effectiveViewMode == "list") {
				filteredApps.size > 12 &&
					(listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 20)
			} else {
				filteredApps.size > 12 &&
					(gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 20)
			}
		}
	}

	val collapsibleHeaderState = rememberCollapsibleHeaderState(
		pinned = isAccessibleUi || isSelectionMode || searchExpanded || searchQuery.isNotBlank() || filteredApps.isEmpty()
	)

	// 1. Top Bar
	val shareContext = LocalContext.current
	val shareScope = rememberCoroutineScope()
	val shareChooserTitle = stringResource(R.string.apps_share_list_action)
	AppsTopBar(
		totalCount = filteredApps.size,
		isSelectionMode = isSelectionMode,
		selectedCount = selectedApps.size,
		allSelectableSelected = allSelectableSelected,
		bulkIgnoreAction = bulkIgnoreAction,
		onStartSelectionMode = if (selectablePackages.isNotEmpty()) {
			{
				isSelectionModeActive = true
			}
		} else null,
		onClearSelection = {
			selectedPackages = emptySet()
			isSelectionModeActive = false
		},
		onToggleSelectAll = {
			selectedPackages = if (allSelectableSelected) emptySet() else selectablePackages
		},
		onBulkIgnoreAction = if (selectedApps.isNotEmpty()) {
			{
				val targetPackages = selectedApps.map { it.packageName }
				val shouldIgnore = bulkIgnoreAction == BulkIgnoreAction.IGNORE
				viewModel.setAppsIgnored(targetPackages, ignored = shouldIgnore)
				updatesViewModel.syncIgnoredFromPrefs()
				selectedPackages = emptySet()
				isSelectionModeActive = false
				val snackMsg = resources.getString(
					if (shouldIgnore) R.string.apps_bulk_ignored_snack else R.string.apps_bulk_unignored_snack,
					targetPackages.size
				)
				snackBar.snackBar(
					coroutineScope,
					TextSnack(snackMsg, visualType = com.apkup.data.snack.SnackVisualType.SUCCESS)
				)
			}
		} else null,
		searchExpanded = searchExpanded || searchQuery.isNotBlank(),
		onToggleSearch = {
			if (searchExpanded && searchQuery.isNotBlank()) {
				viewModel.setSearchQuery("")
			}
			searchExpanded = !searchExpanded
		},
		onAddWatchApp = { showWatchAppSheet = true },
		watchAddedEasterEggTick = watchAddedEasterEggTick,
		onShareApps = if (state.apps.isNotEmpty()) {
			{ showShareScopeDialog = true }
		} else null,
		sortOrder = sortOrder,
		onSortOrderChange = { newOrder ->
			sortOrder = newOrder
			viewModel.setAppsSortOrder(newOrder)
		},
		onRefresh = { viewModel.refresh() }
	)

	// 2. Docked Search Bar
	AnimatedVisibility(
		visible = !isSelectionMode && (searchExpanded || searchQuery.isNotBlank()),
		enter = expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
		exit = shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
	) {
		DockedAppsSearchBar(
			query = searchQuery,
			onQueryChange = { viewModel.setSearchQuery(it) },
			onClear = {
				viewModel.setSearchQuery("")
				searchExpanded = false
			}
		)
	}

	// 3. Einklappbarer Bereich: Segmented Control Tabs + Sekundäre Filterchips + Info-Banner
	CollapsibleScrollHeader(state = collapsibleHeaderState) {
		Column(modifier = Modifier.fillMaxWidth()) {
			if (showSystemApps) {
				Surface(
					modifier = Modifier
						.fillMaxWidth()
						.padding(horizontal = 14.dp, vertical = 4.dp),
					color = Color.Transparent
				) {
					SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
						SegmentedButton(
							selected = scopeTab == ScopeTab.USER,
							onClick = { viewModel.setScopeTab(ScopeTab.USER) },
							shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
							colors = SegmentedButtonDefaults.colors(
								activeContainerColor = MaterialTheme.colorScheme.primaryContainer,
								activeContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
								inactiveContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
								inactiveContentColor = MaterialTheme.colorScheme.onSurfaceVariant
							)
						) {
							Text(
								text = "${stringResource(R.string.apps_filter_user)} ($userAppsCount)",
								style = MaterialTheme.typography.labelMedium,
								fontWeight = if (scopeTab == ScopeTab.USER) FontWeight.Bold else FontWeight.Medium
							)
						}
						SegmentedButton(
							selected = scopeTab == ScopeTab.SYSTEM,
							onClick = { viewModel.setScopeTab(ScopeTab.SYSTEM) },
							shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
							colors = SegmentedButtonDefaults.colors(
								activeContainerColor = MaterialTheme.colorScheme.primaryContainer,
								activeContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
								inactiveContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
								inactiveContentColor = MaterialTheme.colorScheme.onSurfaceVariant
							)
						) {
							Text(
								text = "${stringResource(R.string.apps_filter_system)} ($systemAppsCount)",
								style = MaterialTheme.typography.labelMedium,
								fontWeight = if (scopeTab == ScopeTab.SYSTEM) FontWeight.Bold else FontWeight.Medium
							)
						}
					}
				}
			}

			// 4. Kompakte Dropdown-Pills (Quelle & Status)
			AppsQuickFilterRow(
				filterState = filterState,
				subFilterCounts = subFilterCounts,
				statusCounts = statusCounts,
				scopeResetKey = scopeTab,
				onToggleSourceSub = { viewModel.toggleSourceSubFilter(it) },
				onToggleSourceGroup = { grp, subs -> viewModel.toggleSourceGroup(grp, subs) },
				onToggleStatus = { viewModel.toggleStatusFilter(it) },
				onClearSources = { viewModel.clearSourceFilters() },
				onClearStatuses = { viewModel.clearStatusFilters() },
				onClearAll = { viewModel.clearFilters() }
			)

			// Information banner when Recently Updated filter is active
			AnimatedVisibility(
				visible = AppStatusFilter.RECENTLY_UPDATED in filterState.selectedFlags,
				enter = expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
				exit = shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
			) {
				RecentFilterSystemInfoRow(
					onOpenHistory = {
						historySheetPackageFilter = null
						historySheetAppName = null
						showHistorySheet = true
					}
				)
			}
		}
	}

	// 5. Toolbar & Ansichts-Umschalter (Sub-Header)
	val activeSortLabel = when (sortOrder) {
		AppsSortOrder.NAME_ASC -> stringResource(R.string.apps_sort_name_asc)
		AppsSortOrder.NAME_DESC -> stringResource(R.string.apps_sort_name_desc)
		AppsSortOrder.SOURCE -> stringResource(R.string.apps_sort_source)
		AppsSortOrder.LAST_UPDATED -> stringResource(R.string.apps_sort_recent)
		AppsSortOrder.DISK_SIZE -> stringResource(R.string.apps_sort_disk_size)
	}
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 4.dp),
		horizontalArrangement = Arrangement.SpaceBetween,
		verticalAlignment = Alignment.CenterVertically
	) {
		Row(
			modifier = Modifier
				.weight(1f)
				.padding(end = 8.dp),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(8.dp)
		) {
			val filterResultAnnouncement = when {
				isSelectionMode -> stringResource(R.string.updates_selected_count, selectedApps.size)
				!filterState.isEmpty || searchQuery.isNotBlank() || state.apps.isNotEmpty() ->
					stringResource(R.string.a11y_apps_filter_results, filteredApps.size, activeSortLabel)
				else -> null
			}
			StatusAnnouncementRegion(
				announcement = filterResultAnnouncement,
				mode = LiveRegionMode.Polite
			)
			Text(
				text = stringResource(R.string.apps_sort_count_label, filteredApps.size, activeSortLabel),
				style = MaterialTheme.typography.labelMedium,
				fontWeight = FontWeight.SemiBold,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
				modifier = Modifier.weight(1f, fill = false)
			)
			if (!filterState.isEmpty || searchQuery.isNotBlank()) {
				AppsFilterResetPill(
					isAccessibleUi = isAccessibleUi,
					onClick = {
						viewModel.setSearchQuery("")
						searchExpanded = false
						viewModel.clearFilters()
					}
				)
			}
		}

		if (isAccessibleUi) {
			Text(
				text = stringResource(R.string.a11y_apps_list_active_hint),
				style = MaterialTheme.typography.labelSmall,
				fontWeight = FontWeight.SemiBold,
				color = MaterialTheme.colorScheme.primary
			)
		} else {
			Surface(
				shape = CircleShape,
				color = MaterialTheme.colorScheme.surfaceContainerLow
			) {
				Row(
					modifier = Modifier
						.padding(2.dp)
						.selectableGroup(),
					horizontalArrangement = Arrangement.spacedBy(2.dp),
					verticalAlignment = Alignment.CenterVertically
				) {
					val isList = effectiveViewMode == "list"
					Surface(
						onClick = { viewModel.setViewMode("list") },
						shape = CircleShape,
						color = if (isList) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
						modifier = Modifier.semantics {
							role = Role.Tab
							selected = isList
						}
					) {
						Icon(
							imageVector = Icons.AutoMirrored.Rounded.List,
							contentDescription = stringResource(R.string.apps_view_list),
							tint = if (isList) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
							modifier = Modifier
								.padding(horizontal = 8.dp, vertical = 4.dp)
								.size(18.dp)
						)
					}
					Surface(
						onClick = { viewModel.setViewMode("grid") },
						shape = CircleShape,
						color = if (!isList) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
						modifier = Modifier.semantics {
							role = Role.Tab
							selected = !isList
						}
					) {
						Icon(
							imageVector = Icons.Rounded.GridView,
							contentDescription = stringResource(R.string.apps_view_grid),
							tint = if (!isList) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
							modifier = Modifier
								.padding(horizontal = 8.dp, vertical = 4.dp)
								.size(18.dp)
						)
					}
				}
			}
		}
	}

	// 5b. Optional inline banner for DISK_SIZE without Usage Access
	val isReducedMotionBanner = ApkUpTheme.isReducedMotion
	AnimatedVisibility(
		visible = sortOrder == AppsSortOrder.DISK_SIZE && !hasUsageStatsPermission && !diskBannerDismissed,
		enter = if (isReducedMotionBanner) androidx.compose.animation.EnterTransition.None
			else expandVertically(spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
		exit = if (isReducedMotionBanner) androidx.compose.animation.ExitTransition.None
			else shrinkVertically(spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
	) {
		DiskUsageInlineBanner(
			showRestrictedSettingsHelp = showUsageRestrictedHelp,
			onGrantUsageAccess = onGrantUsageAccess,
			onOpenAppInfo = onOpenAppInfoSettings,
			onDismiss = { diskBannerDismissed = true },
			modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
		)
	}

	// 6. Content: 1-Spalten-Liste vs 2-Spalten-Grid
	if (filteredApps.isEmpty()) {
		val hasSearchOrFilter = searchQuery.isNotBlank() || !filterState.isEmpty
		val isFilterOnly = searchQuery.isBlank() && !filterState.isEmpty
		AppEmptyState(
			title = stringResource(
				if (isFilterOnly) R.string.apps_filter_empty_title else R.string.apps_search_empty_title
			),
			message = stringResource(
				if (isFilterOnly) R.string.apps_filter_empty_message else R.string.apps_search_empty_message
			),
			icon = Icons.Filled.Search,
			actionLabel = if (hasSearchOrFilter) stringResource(R.string.apps_filter_reset_action) else null,
			onAction = if (hasSearchOrFilter) {
				{
					viewModel.setSearchQuery("")
					searchExpanded = false
					viewModel.clearFilters()
				}
			} else null,
			modifier = Modifier.weight(1f)
		)
	} else {
		Box(
			modifier = Modifier
				.weight(1f)
				.nestedScroll(collapsibleHeaderState.nestedScrollConnection)
		) {
			val isReducedMotionApps = ApkUpTheme.isReducedMotion
			AnimatedContent(
				targetState = effectiveViewMode,
				transitionSpec = {
					if (isReducedMotionApps) androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
					else fadeIn(spring(stiffness = Spring.StiffnessMediumLow)) togetherWith fadeOut()
				},
				label = "AppsViewModeTransition"
			) { mode ->
				if (mode == "list") {
					// 1-Spalten-Listenansicht mit gruppierten Headern oder flacher Sortierung
					LazyColumn(
						state = listState,
						modifier = Modifier.fillMaxSize(),
						contentPadding = PaddingValues(start = 14.dp, top = 4.dp, end = 14.dp, bottom = if (isAccessibleUi) 24.dp else 140.dp),
						verticalArrangement = Arrangement.spacedBy(if (isAccessibleUi) 12.dp else 8.dp)
					) {
						if (sortOrder == AppsSortOrder.LAST_UPDATED || sortOrder == AppsSortOrder.DISK_SIZE) {
							items(filteredApps, key = { it.packageName }) { app ->
								Box(modifier = Modifier.animateItem()) {
									AppListItem(
										app = app,
										diskUsage = diskUsageByPackage[app.packageName],
										showDiskSizePill = sortOrder == AppsSortOrder.DISK_SIZE,
										isLoadingDiskUsage = isLoadingDiskUsage,
										showUsageRestrictedHelp = showUsageRestrictedHelp,
										onRequestDiskUsage = {
											if (!app.isWatchedOnly) viewModel.loadSingleAppDiskUsage(context, app.packageName)
										},
										onGrantUsageAccess = onGrantUsageAccess,
										onOpenAppInfo = onOpenAppInfoSettings,
										pinnedSourceKey = pinnedAppSources[app.packageName],
										resolvedSourceSubFilter = resolvedSubFilterByPkg[app.packageName],
										lastInstalledSourceName = lastInstalledUpdateSources[app.packageName],
										hasManualSourceOverride = manualAppSourceOverrides.containsKey(app.packageName),
										onSelectManualSourceOverride = { sub ->
											viewModel.setManualAppSourceOverride(app.packageName, sub)
										},
										onOpenPinSource = { pinTargetApp = app },
										historyEntryCount = historyCountByPackage[app.packageName] ?: 0,
										onOpenAppHistory = {
											historySheetPackageFilter = app.packageName
											historySheetAppName = app.name.ifBlank { app.packageName }
											showHistorySheet = true
										},
										onOpenFDroidRepos = { showFDroidReposSheet = true },
										onOpenApkMirrorSettings = { showApkMirrorSheet = true },
										isSelectionMode = isSelectionMode,
										isSelected = app.packageName in selectedPackages,
										isSelectable = !app.isWatchedOnly,
										onToggleSelection = { togglePackageSelection(app.packageName) },
										onStartSelection = { startSelectionWithPackage(app.packageName) },
										onIgnore = { pkg ->
											viewModel.ignore(pkg)
											updatesViewModel.syncIgnoredFromPrefs()
										},
										onRemoveWatched = { pkg ->
											viewModel.removeWatchedApp(pkg)
											snackBar.snackBar(
												coroutineScope,
												TextSnack(resources.getString(R.string.apps_watch_removed_snack, app.name.ifBlank { pkg }), visualType = com.apkup.data.snack.SnackVisualType.SUCCESS)
											)
										}
									)
								}
							}
						} else {
							groupedApps.forEach { (initial, appsInGroup) ->
								stickyHeader(key = "header_$initial") {
									Surface(
										modifier = Modifier.fillMaxWidth(),
										color = MaterialTheme.colorScheme.background.copy(alpha = 0.95f)
									) {
										Row(
											modifier = Modifier
												.fillMaxWidth()
												.padding(vertical = if (isAccessibleUi) 8.dp else 4.dp)
												.semantics(mergeDescendants = true) {
													heading()
													isTraversalGroup = true
												},
											verticalAlignment = Alignment.CenterVertically,
											horizontalArrangement = Arrangement.spacedBy(8.dp)
										) {
											if (isAccessibleUi) {
												Text(
													text = stringResource(R.string.a11y_apps_section_header, initial, appsInGroup.size),
													style = MaterialTheme.typography.titleMedium,
													fontWeight = FontWeight.Bold,
													color = MaterialTheme.colorScheme.primary
												)
												HorizontalDivider(
													modifier = Modifier.weight(1f),
													color = MaterialTheme.colorScheme.outlineVariant,
													thickness = 1.5.dp
												)
											} else {
												Text(
													text = initial,
													style = MaterialTheme.typography.titleMedium,
													fontWeight = FontWeight.Bold,
													color = MaterialTheme.colorScheme.primary
												)
												HorizontalDivider(
													modifier = Modifier.weight(1f),
													color = MaterialTheme.colorScheme.surfaceContainerHigh,
													thickness = 1.dp
												)
												Text(
													text = "${appsInGroup.size}",
													style = MaterialTheme.typography.labelSmall,
													color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
												)
											}
										}
									}
								}
								items(appsInGroup, key = { it.packageName }) { app ->
									Box(modifier = Modifier.animateItem()) {
										AppListItem(
											app = app,
											diskUsage = diskUsageByPackage[app.packageName],
											showDiskSizePill = false,
											isLoadingDiskUsage = isLoadingDiskUsage,
											showUsageRestrictedHelp = showUsageRestrictedHelp,
											onRequestDiskUsage = {
												if (!app.isWatchedOnly) viewModel.loadSingleAppDiskUsage(context, app.packageName)
											},
											onGrantUsageAccess = onGrantUsageAccess,
											onOpenAppInfo = onOpenAppInfoSettings,
											pinnedSourceKey = pinnedAppSources[app.packageName],
											resolvedSourceSubFilter = resolvedSubFilterByPkg[app.packageName],
											lastInstalledSourceName = lastInstalledUpdateSources[app.packageName],
											hasManualSourceOverride = manualAppSourceOverrides.containsKey(app.packageName),
											onSelectManualSourceOverride = { sub ->
												viewModel.setManualAppSourceOverride(app.packageName, sub)
											},
											onOpenPinSource = { pinTargetApp = app },
											historyEntryCount = historyCountByPackage[app.packageName] ?: 0,
											onOpenAppHistory = {
												historySheetPackageFilter = app.packageName
												historySheetAppName = app.name.ifBlank { app.packageName }
												showHistorySheet = true
											},
											onOpenFDroidRepos = { showFDroidReposSheet = true },
											onOpenApkMirrorSettings = { showApkMirrorSheet = true },
											isSelectionMode = isSelectionMode,
											isSelected = app.packageName in selectedPackages,
											isSelectable = !app.isWatchedOnly,
											onToggleSelection = { togglePackageSelection(app.packageName) },
											onStartSelection = { startSelectionWithPackage(app.packageName) },
											onIgnore = { pkg ->
												viewModel.ignore(pkg)
												updatesViewModel.syncIgnoredFromPrefs()
											},
											onRemoveWatched = { pkg ->
												viewModel.removeWatchedApp(pkg)
												snackBar.snackBar(
													coroutineScope,
													TextSnack(resources.getString(R.string.apps_watch_removed_snack, app.name.ifBlank { pkg }), visualType = com.apkup.data.snack.SnackVisualType.SUCCESS)
												)
											}
										)
									}
								}
							}
						}
					}
				} else {
					// Konfigurierbares Raster: 2 große Spalten (48dp) oder kompakt 3 Spalten
					val highContrast = ApkUpTheme.isHighContrast
					BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
						val columns = installedAppsGridColumnCount(
							availableWidthDp = maxWidth.value,
							preferredPortraitColumns = configuredGridColumns,
							forceAccessibleGrid = false
						)
						val useLargeTouchTargets = highContrast || columns <= 2
						LazyVerticalGrid(
							columns = GridCells.Fixed(columns),
							state = gridState,
							modifier = Modifier.fillMaxSize(),
							contentPadding = PaddingValues(start = 12.dp, top = 4.dp, end = 12.dp, bottom = 140.dp),
							verticalArrangement = Arrangement.spacedBy(8.dp),
							horizontalArrangement = Arrangement.spacedBy(8.dp)
						) {
							if (sortOrder == AppsSortOrder.LAST_UPDATED || sortOrder == AppsSortOrder.DISK_SIZE) {
								items(filteredApps, key = { it.packageName }) { app ->
									Box(modifier = Modifier.animateItem()) {
										AppGridItem(
											app = app,
											diskUsage = diskUsageByPackage[app.packageName],
											showDiskSizePill = sortOrder == AppsSortOrder.DISK_SIZE,
											isLoadingDiskUsage = isLoadingDiskUsage,
											showUsageRestrictedHelp = showUsageRestrictedHelp,
											onRequestDiskUsage = {
												if (!app.isWatchedOnly) viewModel.loadSingleAppDiskUsage(context, app.packageName)
											},
											onGrantUsageAccess = onGrantUsageAccess,
											onOpenAppInfo = onOpenAppInfoSettings,
											pinnedSourceKey = pinnedAppSources[app.packageName],
											resolvedSourceSubFilter = resolvedSubFilterByPkg[app.packageName],
											lastInstalledSourceName = lastInstalledUpdateSources[app.packageName],
											hasManualSourceOverride = manualAppSourceOverrides.containsKey(app.packageName),
											onSelectManualSourceOverride = { sub ->
												viewModel.setManualAppSourceOverride(app.packageName, sub)
											},
											enlargedTouchTargets = useLargeTouchTargets,
											onOpenPinSource = { pinTargetApp = app },
											historyEntryCount = historyCountByPackage[app.packageName] ?: 0,
											onOpenAppHistory = {
												historySheetPackageFilter = app.packageName
												historySheetAppName = app.name.ifBlank { app.packageName }
												showHistorySheet = true
											},
											onOpenFDroidRepos = { showFDroidReposSheet = true },
											onOpenApkMirrorSettings = { showApkMirrorSheet = true },
											isSelectionMode = isSelectionMode,
											isSelected = app.packageName in selectedPackages,
											isSelectable = !app.isWatchedOnly,
											onToggleSelection = { togglePackageSelection(app.packageName) },
											onStartSelection = { startSelectionWithPackage(app.packageName) },
											onIgnore = { pkg ->
												viewModel.ignore(pkg)
												updatesViewModel.syncIgnoredFromPrefs()
											},
											onRemoveWatched = { pkg ->
												viewModel.removeWatchedApp(pkg)
												snackBar.snackBar(
													coroutineScope,
													TextSnack(resources.getString(R.string.apps_watch_removed_snack, app.name.ifBlank { pkg }), visualType = com.apkup.data.snack.SnackVisualType.SUCCESS)
												)
											}
										)
									}
								}
							} else {
								groupedApps.forEach { (initial, appsInGroup) ->
									item(key = "grid_header_$initial", span = { GridItemSpan(columns) }) {
										Row(
											modifier = Modifier
												.fillMaxWidth()
												.padding(top = 8.dp, bottom = 2.dp),
											verticalAlignment = Alignment.CenterVertically,
											horizontalArrangement = Arrangement.spacedBy(8.dp)
										) {
											Text(
												text = initial,
												style = MaterialTheme.typography.titleMedium,
												fontWeight = FontWeight.Bold,
												color = MaterialTheme.colorScheme.primary
											)
											HorizontalDivider(
												modifier = Modifier.weight(1f),
												color = MaterialTheme.colorScheme.surfaceContainerHigh,
												thickness = 1.dp
											)
											Text(
												text = "${appsInGroup.size}",
												style = MaterialTheme.typography.labelSmall,
												color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
											)
										}
									}
									items(appsInGroup, key = { it.packageName }) { app ->
										Box(modifier = Modifier.animateItem()) {
											AppGridItem(
												app = app,
												diskUsage = diskUsageByPackage[app.packageName],
												showDiskSizePill = false,
												isLoadingDiskUsage = isLoadingDiskUsage,
												showUsageRestrictedHelp = showUsageRestrictedHelp,
												onRequestDiskUsage = {
													if (!app.isWatchedOnly) viewModel.loadSingleAppDiskUsage(context, app.packageName)
												},
												onGrantUsageAccess = onGrantUsageAccess,
												onOpenAppInfo = onOpenAppInfoSettings,
												pinnedSourceKey = pinnedAppSources[app.packageName],
												resolvedSourceSubFilter = resolvedSubFilterByPkg[app.packageName],
												lastInstalledSourceName = lastInstalledUpdateSources[app.packageName],
												hasManualSourceOverride = manualAppSourceOverrides.containsKey(app.packageName),
												onSelectManualSourceOverride = { sub ->
													viewModel.setManualAppSourceOverride(app.packageName, sub)
												},
												enlargedTouchTargets = useLargeTouchTargets,
												onOpenPinSource = { pinTargetApp = app },
												historyEntryCount = historyCountByPackage[app.packageName] ?: 0,
												onOpenAppHistory = {
													historySheetPackageFilter = app.packageName
													historySheetAppName = app.name.ifBlank { app.packageName }
													showHistorySheet = true
												},
												onOpenFDroidRepos = { showFDroidReposSheet = true },
												onOpenApkMirrorSettings = { showApkMirrorSheet = true },
												isSelectionMode = isSelectionMode,
												isSelected = app.packageName in selectedPackages,
												isSelectable = !app.isWatchedOnly,
												onToggleSelection = { togglePackageSelection(app.packageName) },
												onStartSelection = { startSelectionWithPackage(app.packageName) },
												onIgnore = { pkg ->
													viewModel.ignore(pkg)
													updatesViewModel.syncIgnoredFromPrefs()
												},
												onRemoveWatched = { pkg ->
													viewModel.removeWatchedApp(pkg)
													snackBar.snackBar(
														coroutineScope,
														TextSnack(resources.getString(R.string.apps_watch_removed_snack, app.name.ifBlank { pkg }), visualType = com.apkup.data.snack.SnackVisualType.SUCCESS)
													)
												}
											)
										}
									}
								}
							}
						}
					}
				}
			}

			// Schneller Scroll-FAB
			androidx.compose.animation.AnimatedVisibility(
				visible = showFastScrollFab,
				modifier = Modifier
					.align(Alignment.BottomEnd)
					.padding(16.dp),
				enter = if (ApkUpTheme.isReducedMotion) fadeIn() else fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) +
					scaleIn(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)),
				exit = if (ApkUpTheme.isReducedMotion) fadeOut() else fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) +
					scaleOut(animationSpec = spring(stiffness = Spring.StiffnessMediumLow))
			) {
				val isReducedMotionFab = ApkUpTheme.isReducedMotion
				val scrollAction = {
					coroutineScope.launch {
						if (effectiveViewMode == "list") {
							if (isScrollingDown) {
								val lastIndex = (groupedApps.size + filteredApps.size - 1).coerceAtLeast(0)
								if (isReducedMotionFab) listState.scrollToItem(lastIndex) else listState.animateScrollToItem(lastIndex)
								isScrollingDown = false
							} else {
								if (isReducedMotionFab) listState.scrollToItem(0) else listState.animateScrollToItem(0)
								isScrollingDown = true
							}
						} else {
							if (isScrollingDown) {
								val lastIndex = (groupedApps.size + filteredApps.size - 1).coerceAtLeast(0)
								gridState.animateScrollToItem(lastIndex)
								isScrollingDown = false
							} else {
								gridState.animateScrollToItem(0)
								isScrollingDown = true
							}
						}
					}
				}
				if (isAccessibleUi) {
					Button(
						onClick = { scrollAction() },
						shape = CircleShape,
						border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline),
						modifier = Modifier.heightIn(min = 48.dp)
					) {
						Icon(
							imageVector = if (isScrollingDown) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
							contentDescription = null,
							modifier = Modifier.size(18.dp)
						)
						androidx.compose.foundation.layout.Spacer(Modifier.width(6.dp))
						Text(
							text = stringResource(
								if (isScrollingDown) R.string.apps_scroll_to_bottom else R.string.apps_scroll_to_top
							)
						)
					}
				} else {
					FloatingActionButton(
						onClick = { scrollAction() },
						shape = CircleShape,
						containerColor = MaterialTheme.colorScheme.primaryContainer,
						contentColor = MaterialTheme.colorScheme.onPrimaryContainer
					) {
						Icon(
							imageVector = if (isScrollingDown) {
								Icons.Filled.KeyboardArrowDown
							} else {
								Icons.Filled.KeyboardArrowUp
							},
							contentDescription = stringResource(
								if (isScrollingDown) R.string.apps_scroll_to_bottom else R.string.apps_scroll_to_top
							)
						)
					}
				}
			}
		}
	}

	if (showShareScopeDialog) {
		val shareScopeItems = listOf(
			AppsViewModel.ShareAppsScope.USER to stringResource(R.string.apps_filter_user),
			AppsViewModel.ShareAppsScope.SYSTEM to stringResource(R.string.apps_filter_system),
			AppsViewModel.ShareAppsScope.ALL to stringResource(R.string.apps_filter_all)
		)
		ApkUpAlertDialog(
			onDismissRequest = { showShareScopeDialog = false },
			paneTitle = stringResource(R.string.apps_share_list_action),
			title = {
				Text(
					text = stringResource(R.string.apps_share_list_action),
					modifier = Modifier.semantics { heading() }
				)
			},
			text = {
				Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
					Text(
						text = stringResource(R.string.apps_share_scope_message),
						style = MaterialTheme.typography.bodyMedium,
						color = MaterialTheme.colorScheme.onSurfaceVariant
					)
					shareScopeItems.forEach { (scope, label) ->
						FilledTonalButton(
							onClick = {
								showShareScopeDialog = false
								shareScope.launch {
									val appsToShare = viewModel.loadAppsForShare(scope, sortOrder)
									if (appsToShare.isEmpty()) return@launch
									val repoUrls = appsToShare.associate { app ->
										app.packageName to (customBindings[app.packageName]?.webUrl.orEmpty())
									}
									val shareText = com.apkup.util.formatShareableAppList(
										apps = appsToShare,
										repoUrls = repoUrls,
										scopeLabel = label
									)
									runCatching {
										if (shareText.length <= 4_000) {
											val sendIntent = Intent(Intent.ACTION_SEND).apply {
												type = "text/plain"
												putExtra(Intent.EXTRA_TEXT, shareText)
											}
											shareContext.startActivity(
												Intent.createChooser(sendIntent, shareChooserTitle)
											)
										} else {
											val uri = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
												val exportsDir = java.io.File(shareContext.cacheDir, "exports").apply { mkdirs() }
												val exportFile = java.io.File(exportsDir, "apkup-app-list.txt")
												exportFile.writeText(shareText, Charsets.UTF_8)
												FileProvider.getUriForFile(
													shareContext,
													"${shareContext.packageName}.fileprovider",
													exportFile
												)
											}
											val sendIntent = Intent(Intent.ACTION_SEND).apply {
												type = "text/plain"
												putExtra(Intent.EXTRA_STREAM, uri)
												putExtra(Intent.EXTRA_SUBJECT, shareChooserTitle)
												clipData = ClipData.newRawUri("ApkUp App List", uri)
												addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
											}
											shareContext.startActivity(
												Intent.createChooser(sendIntent, shareChooserTitle)
													.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
											)
										}
									}
								}
							},
							modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
						) {
							Text(label)
						}
					}
				}
			},
			confirmButton = {},
			dismissButton = {
				TextButton(
					onClick = { showShareScopeDialog = false },
					modifier = Modifier.heightIn(min = 48.dp)
				) {
					Text(stringResource(R.string.action_cancel))
				}
			}
		)
	}

	if (showHistorySheet) {
		UpdateHistoryBottomSheet(
			onDismiss = {
				showHistorySheet = false
				historySheetPackageFilter = null
				historySheetAppName = null
			},
			initialPackageName = historySheetPackageFilter,
			initialAppName = historySheetAppName,
			onOpenSettings = onOpenSettings
		)
	}

	if (showWatchAppSheet) {
		WatchAppBottomSheet(
			onDismiss = { showWatchAppSheet = false },
			onConfirmWatch = { pkg, name, repo ->
				val result = viewModel.addWatchedAppDetailed(pkg, name, repo)
				if (result == AppsViewModel.WatchAppAddResult.SUCCESS) {
					watchAddedEasterEggTick++
					snackBar.snackBar(
						coroutineScope,
						TextSnack(resources.getString(R.string.apps_watch_added_snack, name.ifBlank { pkg }), visualType = com.apkup.data.snack.SnackVisualType.SUCCESS)
					)
					showWatchAppSheet = false
				}
				result
			}
		)
	}

	pinTargetApp?.let { target ->
		PinAppSourceBottomSheet(
			appName = target.name.ifBlank { target.packageName },
			currentPinnedKey = pinnedAppSources[target.packageName],
			onSelectSourceKey = { selectedKey ->
				viewModel.pinAppSource(target.packageName, selectedKey)
			},
			onDismiss = { pinTargetApp = null },
			currentPreReleaseOverride = viewModel.getAppPreReleaseOverride(target.packageName),
			onSelectPreReleaseOverride = { mode ->
				viewModel.setAppPreReleaseOverride(target.packageName, mode)
			}
		)
	}

	if (showFDroidReposSheet) {
		val installedPackages = remember(state.apps) {
			state.apps.mapTo(HashSet(state.apps.size)) { it.packageName }
		}
		FDroidReposBottomSheet(
			repos = fdroidRepos,
			installedPackages = installedPackages,
			onToggleRepo = { repoId, enabled -> settingsViewModel.setFDroidRepoEnabled(repoId, enabled) },
			onAddCustomRepo = { rawUrl, explicitName, explicitFingerprint ->
				settingsViewModel.addFDroidRepoConfig(rawUrl, explicitName, explicitFingerprint)
			},
			onRemoveCustomRepo = { repoId -> settingsViewModel.removeFDroidRepoConfig(repoId) },
			onRenameCustomRepo = { repoId, newName -> settingsViewModel.renameCustomFDroidRepo(repoId, newName) },
			onDismiss = { showFDroidReposSheet = false }
		)
	}

	if (showApkMirrorSheet) {
		var directEnabled by remember(showApkMirrorSheet) {
			mutableStateOf(settingsViewModel.getDirectApkMirrorDownloads())
		}
		ApkMirrorSettingsBottomSheet(
			directEnabled = directEnabled,
			onDirectChanged = { enabled ->
				directEnabled = enabled
				settingsViewModel.setDirectApkMirrorDownloads(enabled)
			},
			onDismiss = { showApkMirrorSheet = false }
		)
	}
}

@Composable
internal fun CopyableFingerprintPill(
	fingerprint: String,
	modifier: Modifier = Modifier
) {
	@Suppress("DEPRECATION")
	val clipboard = LocalClipboardManager.current
	val haptics = LocalHapticFeedback.current
	val isReducedMotion = ApkUpTheme.isReducedMotion
	val isAccessibleUi = ApkUpTheme.isAccessibleUi
	val copyActionLabel = stringResource(R.string.apps_fingerprint_copy_action)
	val copiedStateDesc = stringResource(R.string.apps_fingerprint_copied)
	var copied by remember(fingerprint) { mutableStateOf(false) }
	LaunchedEffect(copied) {
		if (copied) {
			kotlinx.coroutines.delay(1500L)
			copied = false
		}
	}
	val shortFp = remember(fingerprint) {
		val clean = fingerprint.trim()
		if (clean.length > 20) "${clean.take(10)}…${clean.takeLast(8)}" else clean
	}
	Surface(
		onClick = {
			clipboard.setText(AnnotatedString(fingerprint.trim()))
			haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
			copied = true
		},
		shape = RoundedCornerShape(10.dp),
		color = if (copied) ApkUpTheme.colors.successContainer else MaterialTheme.colorScheme.surfaceContainer,
		border = BorderStroke(
			1.dp,
			if (copied) ApkUpTheme.colors.success.copy(alpha = 0.45f)
			else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
		),
		modifier = modifier
			.minimumInteractiveComponentSize()
			.then(if (isAccessibleUi) Modifier.heightIn(min = 48.dp) else Modifier)
			.semantics {
				role = Role.Button
				onClick(label = copyActionLabel, action = null)
				if (copied) {
					stateDescription = copiedStateDesc
					liveRegion = LiveRegionMode.Polite
				}
			}
	) {
		AnimatedContent(
			targetState = copied,
			transitionSpec = {
				if (isReducedMotion) {
					fadeIn(tween(80)) togetherWith fadeOut(tween(80))
				} else {
					(scaleIn(initialScale = 0.92f) + fadeIn(tween(160))) togetherWith
						(scaleOut(targetScale = 0.92f) + fadeOut(tween(120)))
				}
			},
			label = "FingerprintCopyMorph"
		) { isCopied ->
			Row(
				modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(6.dp)
			) {
				if (isCopied) {
					Icon(
						imageVector = Icons.Filled.Check,
						contentDescription = null,
						tint = ApkUpTheme.colors.onSuccessContainer,
						modifier = Modifier.size(14.dp)
					)
					Text(
						text = stringResource(R.string.apps_fingerprint_copied),
						style = MaterialTheme.typography.labelMedium,
						fontWeight = FontWeight.SemiBold,
						color = ApkUpTheme.colors.onSuccessContainer
					)
				} else {
					Text(
						text = shortFp,
						style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis
					)
				}
			}
		}
	}
}

@VisibleForTesting
@Composable
internal fun NewlyUpdatedPulseDot(
	lastUpdateTime: Long,
	modifier: Modifier = Modifier
) {
	val isRecent = remember(lastUpdateTime) {
		lastUpdateTime > 0L && (System.currentTimeMillis() - lastUpdateTime) <= 24L * 60L * 60L * 1000L
	}
	if (!isRecent) return
	val badgeLabel = stringResource(R.string.apps_newly_updated_badge)
	if (ApkUpTheme.isAccessibleUi) {
		Surface(
			modifier = modifier,
			shape = RoundedCornerShape(8.dp),
			color = ApkUpTheme.colors.warningContainer,
			contentColor = ApkUpTheme.colors.onWarningContainer
		) {
			Text(
				text = badgeLabel,
				style = MaterialTheme.typography.labelSmall,
				fontWeight = FontWeight.SemiBold,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
				modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
			)
		}
		return
	}
	val dotColor = ApkUpTheme.colors.warning
	if (ApkUpTheme.isReducedMotion) {
		Box(
			modifier = modifier
				.semantics { contentDescription = badgeLabel }
				.size(7.dp)
				.graphicsLayer {
					scaleX = 1f
					scaleY = 1f
					alpha = 0.9f
				}
				.clip(CircleShape)
				.background(dotColor)
		)
		return
	}
	val transition = rememberInfiniteTransition(label = "NewDotPulse")
	val pulseScaleState: State<Float> = transition.animateFloat(
		initialValue = 0.85f,
		targetValue = 1.15f,
		animationSpec = infiniteRepeatable(
			animation = tween(durationMillis = 1200, easing = LinearEasing),
			repeatMode = RepeatMode.Reverse
		),
		label = "NewDotScale"
	)
	val pulseAlphaState: State<Float> = transition.animateFloat(
		initialValue = 0.55f,
		targetValue = 1f,
		animationSpec = infiniteRepeatable(
			animation = tween(durationMillis = 1200, easing = LinearEasing),
			repeatMode = RepeatMode.Reverse
		),
		label = "NewDotAlpha"
	)
	Box(
		modifier = modifier
			.semantics { contentDescription = badgeLabel }
			.size(7.dp)
			.graphicsLayer {
				val pulseScale = pulseScaleState.value
				scaleX = pulseScale
				scaleY = pulseScale
				alpha = pulseAlphaState.value
			}
			.clip(CircleShape)
			.background(dotColor)
	)
}

// -------------------------------------------------------------
// 1-Spalten-Listenzeile („Die Symbiose“)
// -------------------------------------------------------------
@Composable
private fun rememberRepoLinkGlowBorder(
	repoBinding: RepoBinding?,
	isDialogOpen: Boolean,
	isFocused: Boolean = false,
	isSelected: Boolean = false
): BorderStroke {
	val haptics = LocalHapticFeedback.current
	var wasDialogOpen by remember { mutableStateOf(false) }
	var previousRepo by remember { mutableStateOf(repoBinding?.repo) }
	var isGlowing by remember { mutableStateOf(false) }

	LaunchedEffect(isDialogOpen, repoBinding?.repo) {
		val currentRepo = repoBinding?.repo
		if (wasDialogOpen && !isDialogOpen && currentRepo != null && currentRepo != previousRepo) {
			isGlowing = true
			haptics.performHapticFeedback(HapticFeedbackType.LongPress)
			kotlinx.coroutines.delay(1400L)
			isGlowing = false
		}
		wasDialogOpen = isDialogOpen
		previousRepo = currentRepo
	}

	val highContrast = ApkUpTheme.isHighContrast
	val borderColor by androidx.compose.animation.animateColorAsState(
		targetValue = when {
			isFocused && isSelected -> MaterialTheme.colorScheme.onPrimaryContainer
			isFocused -> MaterialTheme.colorScheme.primary
			isSelected -> MaterialTheme.colorScheme.primary
			isGlowing -> MaterialTheme.colorScheme.primary
			highContrast -> MaterialTheme.colorScheme.outlineVariant
			else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
		},
		animationSpec = ApkUpTheme.motion.fastEffectsSpec(),
		label = "RepoLinkGlowBorderColor"
	)
	val borderWidth by androidx.compose.animation.core.animateDpAsState(
		targetValue = when {
			isFocused && isSelected -> 3.dp
			isFocused -> 2.5.dp
			isSelected -> 1.5.dp
			isGlowing -> 2.dp
			highContrast -> 1.5.dp
			else -> 1.dp
		},
		animationSpec = ApkUpTheme.motion.fastSpatialSpec(),
		label = "RepoLinkGlowBorderWidth"
	)
	return BorderStroke(borderWidth, borderColor)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppListItem(
	app: AppInstalled,
	diskUsage: AppDiskUsage? = null,
	showDiskSizePill: Boolean = false,
	isLoadingDiskUsage: Boolean = false,
	showUsageRestrictedHelp: Boolean = false,
	onRequestDiskUsage: () -> Unit = {},
	onGrantUsageAccess: () -> Unit = {},
	onOpenAppInfo: () -> Unit = {},
	pinnedSourceKey: String? = null,
	resolvedSourceSubFilter: AppSourceSubFilter? = null,
	lastInstalledSourceName: String? = null,
	hasManualSourceOverride: Boolean = false,
	onSelectManualSourceOverride: (AppSourceSubFilter?) -> Unit = {},
	onOpenPinSource: () -> Unit = {},
	historyEntryCount: Int = 0,
	onOpenAppHistory: (() -> Unit)? = null,
	onOpenFDroidRepos: () -> Unit = {},
	onOpenApkMirrorSettings: () -> Unit = {},
	repoMappingManager: RepoMappingManager = koinInject(),
	isSelectionMode: Boolean = false,
	isSelected: Boolean = false,
	isSelectable: Boolean = !app.isWatchedOnly,
	onToggleSelection: (() -> Unit)? = null,
	onStartSelection: (() -> Unit)? = null,
	onIgnore: (String) -> Unit,
	onRemoveWatched: ((String) -> Unit)? = null
) {
	val context = LocalContext.current
	val haptics = LocalHapticFeedback.current
	val appDisplayName = app.name.ifBlank { app.packageName }
	val selectActionLabel = stringResource(
		if (isSelected) R.string.a11y_deselect_item else R.string.a11y_select_item,
		appDisplayName
	)
	var showActionsSheet by remember { mutableStateOf(false) }
	var showLinkRepoDialog by remember { mutableStateOf(false) }
	var returnToActionsOnLinkDismiss by remember { mutableStateOf(false) }
	val repoBinding = remember(app.packageName, showLinkRepoDialog) {
		repoMappingManager.getBinding(app.packageName)
	}
	val interactionSource = remember { MutableInteractionSource() }
	val isPressed by interactionSource.collectIsPressedAsState()
	val isFocused by interactionSource.collectIsFocusedAsState()
	val cardBorder = rememberRepoLinkGlowBorder(
		repoBinding = repoBinding,
		isDialogOpen = showLinkRepoDialog,
		isFocused = isFocused,
		isSelected = isSelected
	)
	val isCardInteractive = !isSelectionMode || isSelectable
	val notSelectableWatchedLabel = stringResource(R.string.a11y_not_selectable_watched)
	val scale by animateFloatAsState(
		targetValue = if (isPressed && isCardInteractive && !ApkUpTheme.isReducedMotion) 0.97f else 1f,
		animationSpec = ApkUpTheme.motion.fastSpatialSpec(),
		label = "AppListItemPressScale"
	)

	val isAccessibleUi = ApkUpTheme.isAccessibleUi
	val cardShape = MaterialTheme.shapes.large
	Surface(
		modifier = Modifier
			.fillMaxWidth()
			.graphicsLayer {
				scaleX = scale
				scaleY = scale
			}
			.clip(cardShape)
			.combinedClickable(
				enabled = isCardInteractive,
				interactionSource = interactionSource,
				indication = null,
				onClick = {
					if (isSelectionMode) {
						if (isSelectable) {
							haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
							onToggleSelection?.invoke()
						}
					} else {
						haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
						showActionsSheet = true
					}
				},
				onLongClick = {
					haptics.performHapticFeedback(HapticFeedbackType.LongPress)
					if (isSelectable) {
						if (isSelectionMode) {
							onToggleSelection?.invoke()
						} else {
							onStartSelection?.invoke()
						}
					} else if (!isSelectionMode) {
						showActionsSheet = true
					}
				},
				onLongClickLabel = if (isSelectable) selectActionLabel else null
			)
			.semantics {
				if (isSelectable) {
					customActions = listOf(
						CustomAccessibilityAction(selectActionLabel) {
							if (isSelectionMode) onToggleSelection?.invoke() else onStartSelection?.invoke()
							true
						}
					)
				}
				if (isSelectionMode && isSelectable) {
					selected = isSelected
				} else if (isSelectionMode && !isSelectable) {
					disabled()
					stateDescription = notSelectableWatchedLabel
				}
			}
			.animateContentSize(animationSpec = ApkUpTheme.motion.defaultSpatialSpec()),
		shape = cardShape,
		color = if (isSelected) {
			MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
		} else {
			MaterialTheme.colorScheme.surfaceContainerLow
		},
		border = cardBorder
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.padding(if (isAccessibleUi) 18.dp else 12.dp),
			verticalArrangement = Arrangement.spacedBy(10.dp)
		) {
			Row(
				modifier = Modifier.fillMaxWidth(),
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(12.dp)
			) {
				// 46dp App-Icon + Selection Indicator
				Box(modifier = Modifier.size(46.dp)) {
					Box(
						modifier = Modifier
							.fillMaxSize()
							.clip(RoundedCornerShape(13.dp))
							.background(MaterialTheme.colorScheme.surfaceContainerHigh),
						contentAlignment = Alignment.Center
					) {
						LoadingImageApp(app.packageName, Modifier.fillMaxSize())
					}
					if (isSelected) {
						Surface(
							shape = CircleShape,
							color = MaterialTheme.colorScheme.primary,
							border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.surface),
							modifier = Modifier
								.align(Alignment.BottomEnd)
								.size(20.dp)
						) {
							Box(contentAlignment = Alignment.Center) {
								Icon(
									imageVector = Icons.Filled.Check,
									contentDescription = null,
									tint = MaterialTheme.colorScheme.onPrimary,
									modifier = Modifier.size(12.dp)
								)
							}
						}
					} else if (isSelectionMode && isSelectable) {
						Box(
							modifier = Modifier
								.align(Alignment.BottomEnd)
								.size(20.dp)
								.clip(CircleShape)
								.background(MaterialTheme.colorScheme.surfaceContainerHigh)
								.border(1.5.dp, MaterialTheme.colorScheme.outline, CircleShape)
						)
					}
				}

				// Flexible Middle Content
				Column(
					modifier = Modifier.weight(1f),
					verticalArrangement = Arrangement.spacedBy(3.dp)
				) {
					Row(
						verticalAlignment = Alignment.CenterVertically,
						horizontalArrangement = Arrangement.spacedBy(6.dp)
					) {
						Text(
							text = app.name.ifBlank { app.packageName },
							style = MaterialTheme.typography.titleMedium.copy(fontSize = if (isAccessibleUi) 16.sp else 14.sp),
							fontWeight = FontWeight.Bold,
							color = MaterialTheme.colorScheme.onSurface,
							maxLines = if (isAccessibleUi) 3 else 1,
							overflow = TextOverflow.Ellipsis,
							modifier = Modifier.weight(1f, fill = false)
						)
						NewlyUpdatedPulseDot(lastUpdateTime = app.lastUpdateTime)
					}
					Text(
						text = app.packageName,
						style = MaterialTheme.typography.bodySmall.copy(
							fontSize = if (isAccessibleUi) 12.5.sp else 11.sp,
							fontFamily = FontFamily.Monospace
						),
						color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (isAccessibleUi) 1f else 0.75f),
						maxLines = if (isAccessibleUi) 2 else 1,
						overflow = TextOverflow.Ellipsis
					)
				Row(
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(6.dp)
				) {
					if (app.isWatchedOnly) {
						Surface(
							shape = RoundedCornerShape(6.dp),
							color = MaterialTheme.colorScheme.secondaryContainer
						) {
							Text(
								text = stringResource(R.string.apps_watched_badge),
								style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
								color = MaterialTheme.colorScheme.onSecondaryContainer,
								modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
								maxLines = 1,
								overflow = TextOverflow.Ellipsis
							)
						}
					} else {
						Surface(
							shape = RoundedCornerShape(6.dp),
							color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
						) {
							Text(
								text = "v${app.version.ifBlank { "—" }}",
								style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
								color = MaterialTheme.colorScheme.onPrimaryContainer,
								modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
								maxLines = 1,
								overflow = TextOverflow.Ellipsis
							)
						}
						if (showDiskSizePill) {
							DiskUsageSizePill(
								diskUsage = diskUsage,
								isLoading = isLoadingDiskUsage
							)
						}
						AppSourceBadgeChip(
							subFilter = resolvedSourceSubFilter,
							origin = app.installOrigin,
							hasManualOverride = hasManualSourceOverride,
							onClick = if (isSelectionMode) {
								null
							} else {
								resolveAppBadgeClickAction(
									subFilter = resolvedSourceSubFilter,
									origin = app.installOrigin,
									hasRepoBinding = repoBinding != null,
									onOpenLinkRepo = {
										returnToActionsOnLinkDismiss = false
										showLinkRepoDialog = true
									},
									onOpenFDroidRepos = onOpenFDroidRepos,
									onOpenApkMirrorSettings = onOpenApkMirrorSettings,
									onOpenPinSource = onOpenPinSource
								)
							}
						)
					}
					if (pinnedSourceKey != null) {
						Icon(
							imageVector = Icons.Rounded.PushPin,
							contentDescription = stringResource(R.string.pin_source_chip_label),
							tint = MaterialTheme.colorScheme.primary,
							modifier = Modifier.size(13.dp)
						)
					}
					if (app.ignored) {
						Surface(
							shape = RoundedCornerShape(6.dp),
							color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
						) {
							Text(
								text = stringResource(R.string.apps_filter_ignored),
								style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Bold),
								color = MaterialTheme.colorScheme.onErrorContainer,
								modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
								maxLines = 1
							)
						}
					}
				}
			}

			// Right Actions: Relative Date + Quick Launch Button + 3-Dots Menu (in Standard mode)
			if (!isAccessibleUi && !isSelectionMode) {
				Column(
					horizontalAlignment = Alignment.End,
					verticalArrangement = Arrangement.spacedBy(4.dp)
				) {
					if (app.lastUpdateTime > 0L) {
						val relativeTime = DateUtils.getRelativeTimeSpanString(
							app.lastUpdateTime,
							System.currentTimeMillis(),
							DateUtils.MINUTE_IN_MILLIS
						).toString()
						Text(
							text = relativeTime,
							style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
							color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
							maxLines = 1
						)
					}
					Row(
						verticalAlignment = Alignment.CenterVertically,
						horizontalArrangement = Arrangement.spacedBy(4.dp)
					) {
						Box(
							modifier = Modifier
								.minimumInteractiveComponentSize()
								.clip(CircleShape)
								.clearAndSetSemantics {}
								.clickable(
									role = Role.Button,
									onClick = { showActionsSheet = true }
								),
							contentAlignment = Alignment.Center
						) {
							Icon(
								imageVector = Icons.Rounded.MoreVert,
								contentDescription = null,
								tint = MaterialTheme.colorScheme.onSurfaceVariant,
								modifier = Modifier.size(18.dp)
							)
						}
					}
				}
			}
			}
			if (isAccessibleUi) {
				val launchActionText = stringResource(R.string.apps_launch_action)
				val optionsActionText = stringResource(R.string.a11y_options_action)
				if (isSelectionMode && isSelectable) {
					FilledTonalButton(
						onClick = { onToggleSelection?.invoke() },
						shape = CircleShape,
						modifier = Modifier
							.fillMaxWidth()
							.heightIn(min = 48.dp)
							.semantics {
								contentDescription = selectActionLabel
							}
					) {
						if (isSelected) {
							Icon(
								imageVector = Icons.Rounded.CheckCircle,
								contentDescription = null,
								modifier = Modifier.size(18.dp)
							)
						} else {
							Box(
								modifier = Modifier
									.size(18.dp)
									.border(1.5.dp, MaterialTheme.colorScheme.outline, CircleShape)
							)
						}
						Spacer(Modifier.width(8.dp))
						Text(
							text = stringResource(if (isSelected) R.string.a11y_selected_label else R.string.updates_select_action),
							maxLines = 1,
							overflow = TextOverflow.Ellipsis
						)
					}
				} else if (!isSelectionMode) {
					Row(
						modifier = Modifier.fillMaxWidth(),
						horizontalArrangement = Arrangement.spacedBy(8.dp),
						verticalAlignment = Alignment.CenterVertically
					) {
						if (!app.isWatchedOnly) {
							FilledTonalButton(
								onClick = { launchAppOrSettings(context, app.packageName) },
								shape = CircleShape,
								modifier = Modifier
									.weight(1f)
									.heightIn(min = 48.dp)
									.semantics {
										contentDescription = "$launchActionText $appDisplayName"
									}
							) {
								Text(
									text = launchActionText,
									maxLines = 1,
									overflow = TextOverflow.Ellipsis
								)
							}
						}
						androidx.compose.material3.OutlinedButton(
							onClick = { showActionsSheet = true },
							shape = CircleShape,
							border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline),
							modifier = Modifier
								.weight(1f)
								.heightIn(min = 48.dp)
								.semantics {
									contentDescription = "$optionsActionText $appDisplayName"
								}
						) {
							Text(
								text = optionsActionText,
								maxLines = 1,
								overflow = TextOverflow.Ellipsis
							)
						}
					}
				}
			}
		}
	}

	if (showActionsSheet) {
		AppActionsBottomSheet(
			onDismiss = { showActionsSheet = false },
			app = app,
			diskUsage = diskUsage,
			isLoadingDiskUsage = isLoadingDiskUsage,
			showUsageRestrictedHelp = showUsageRestrictedHelp,
			onRequestDiskUsage = onRequestDiskUsage,
			onGrantUsageAccess = onGrantUsageAccess,
			onOpenAppInfo = onOpenAppInfo,
			repoBinding = repoBinding,
			pinnedSourceKey = pinnedSourceKey,
			resolvedSourceSubFilter = resolvedSourceSubFilter,
			lastInstalledSourceName = lastInstalledSourceName,
			hasManualSourceOverride = hasManualSourceOverride,
			onSelectManualSourceOverride = onSelectManualSourceOverride,
			onOpenLinkRepoDialog = {
				returnToActionsOnLinkDismiss = true
				showLinkRepoDialog = true
			},
			onOpenPinSource = onOpenPinSource,
			historyEntryCount = historyEntryCount,
			onOpenAppHistory = onOpenAppHistory,
			onIgnore = onIgnore,
			onRemoveWatched = onRemoveWatched
		)
	}

	if (showLinkRepoDialog) {
		LinkRepoDialog(
			packageName = app.packageName,
			appName = app.name.ifBlank { app.packageName },
			onDismiss = {
				showLinkRepoDialog = false
				if (returnToActionsOnLinkDismiss) {
					returnToActionsOnLinkDismiss = false
					showActionsSheet = true
				}
			}
		)
	}
}

// -------------------------------------------------------------
// 2-Spalten-Grid-Kachel („Die Symbiose“)
// -------------------------------------------------------------
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppGridItem(
	app: AppInstalled,
	diskUsage: AppDiskUsage? = null,
	showDiskSizePill: Boolean = false,
	isLoadingDiskUsage: Boolean = false,
	showUsageRestrictedHelp: Boolean = false,
	onRequestDiskUsage: () -> Unit = {},
	onGrantUsageAccess: () -> Unit = {},
	onOpenAppInfo: () -> Unit = {},
	pinnedSourceKey: String? = null,
	resolvedSourceSubFilter: AppSourceSubFilter? = null,
	lastInstalledSourceName: String? = null,
	hasManualSourceOverride: Boolean = false,
	onSelectManualSourceOverride: (AppSourceSubFilter?) -> Unit = {},
	enlargedTouchTargets: Boolean = false,
	onOpenPinSource: () -> Unit = {},
	historyEntryCount: Int = 0,
	onOpenAppHistory: (() -> Unit)? = null,
	onOpenFDroidRepos: () -> Unit = {},
	onOpenApkMirrorSettings: () -> Unit = {},
	repoMappingManager: RepoMappingManager = koinInject(),
	isSelectionMode: Boolean = false,
	isSelected: Boolean = false,
	isSelectable: Boolean = !app.isWatchedOnly,
	onToggleSelection: (() -> Unit)? = null,
	onStartSelection: (() -> Unit)? = null,
	onIgnore: (String) -> Unit,
	onRemoveWatched: ((String) -> Unit)? = null
) {
	val context = LocalContext.current
	val haptics = LocalHapticFeedback.current
	val appDisplayName = app.name.ifBlank { app.packageName }
	val selectActionLabel = stringResource(
		if (isSelected) R.string.a11y_deselect_item else R.string.a11y_select_item,
		appDisplayName
	)
	var showActionsSheet by remember { mutableStateOf(false) }
	var showLinkRepoDialog by remember { mutableStateOf(false) }
	var returnToActionsOnLinkDismiss by remember { mutableStateOf(false) }
	val repoBinding = remember(app.packageName, showLinkRepoDialog) {
		repoMappingManager.getBinding(app.packageName)
	}
	val interactionSource = remember { MutableInteractionSource() }
	val isPressed by interactionSource.collectIsPressedAsState()
	val isFocused by interactionSource.collectIsFocusedAsState()
	val cardBorder = rememberRepoLinkGlowBorder(
		repoBinding = repoBinding,
		isDialogOpen = showLinkRepoDialog,
		isFocused = isFocused,
		isSelected = isSelected
	)
	val isCardInteractive = !isSelectionMode || isSelectable
	val notSelectableWatchedLabel = stringResource(R.string.a11y_not_selectable_watched)
	val scale by animateFloatAsState(
		targetValue = if (isPressed && isCardInteractive && !ApkUpTheme.isReducedMotion) 0.97f else 1f,
		animationSpec = ApkUpTheme.motion.fastSpatialSpec(),
		label = "AppGridItemPressScale"
	)

	val cardShape = MaterialTheme.shapes.medium
	Surface(
		modifier = Modifier
			.fillMaxWidth()
			.graphicsLayer {
				scaleX = scale
				scaleY = scale
			}
			.clip(cardShape)
			.combinedClickable(
				enabled = isCardInteractive,
				interactionSource = interactionSource,
				indication = null,
				onClick = {
					if (isSelectionMode) {
						if (isSelectable) {
							haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
							onToggleSelection?.invoke()
						}
					} else {
						haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
						showActionsSheet = true
					}
				},
				onLongClick = {
					haptics.performHapticFeedback(HapticFeedbackType.LongPress)
					if (isSelectable) {
						if (isSelectionMode) {
							onToggleSelection?.invoke()
						} else {
							onStartSelection?.invoke()
						}
					} else if (!isSelectionMode) {
						showActionsSheet = true
					}
				},
				onLongClickLabel = if (isSelectable) selectActionLabel else null
			)
			.semantics {
				if (isSelectable) {
					customActions = listOf(
						CustomAccessibilityAction(selectActionLabel) {
							if (isSelectionMode) onToggleSelection?.invoke() else onStartSelection?.invoke()
							true
						}
					)
				}
				if (isSelectionMode && isSelectable) {
					selected = isSelected
				} else if (isSelectionMode && !isSelectable) {
					disabled()
					stateDescription = notSelectableWatchedLabel
				}
			}
			.animateContentSize(animationSpec = ApkUpTheme.motion.defaultSpatialSpec()),
		shape = cardShape,
		color = if (isSelected) {
			MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
		} else {
			MaterialTheme.colorScheme.surfaceContainerLow
		},
		border = cardBorder
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.padding(if (enlargedTouchTargets) 10.dp else 12.dp),
			verticalArrangement = Arrangement.spacedBy(8.dp)
		) {
			// Top Row: App Icon + Selection Indicator / Menu
			Row(
				modifier = Modifier.fillMaxWidth(),
				horizontalArrangement = Arrangement.SpaceBetween,
				verticalAlignment = Alignment.Top
			) {
				Box(modifier = Modifier.size(if (enlargedTouchTargets) 40.dp else 44.dp)) {
					Box(
						modifier = Modifier
							.fillMaxSize()
							.clip(RoundedCornerShape(12.dp))
							.background(MaterialTheme.colorScheme.surfaceContainerHigh),
						contentAlignment = Alignment.Center
					) {
						LoadingImageApp(app.packageName, Modifier.fillMaxSize())
					}
					if (isSelected) {
						Surface(
							shape = CircleShape,
							color = MaterialTheme.colorScheme.primary,
							border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.surface),
							modifier = Modifier
								.align(Alignment.BottomEnd)
								.size(18.dp)
						) {
							Box(contentAlignment = Alignment.Center) {
								Icon(
									imageVector = Icons.Filled.Check,
									contentDescription = null,
									tint = MaterialTheme.colorScheme.onPrimary,
									modifier = Modifier.size(11.dp)
								)
							}
						}
					} else if (isSelectionMode && isSelectable) {
						Box(
							modifier = Modifier
								.align(Alignment.BottomEnd)
								.size(18.dp)
								.clip(CircleShape)
								.background(MaterialTheme.colorScheme.surfaceContainerHigh)
								.border(1.5.dp, MaterialTheme.colorScheme.outline, CircleShape)
						)
					}
				}
				if (!isSelectionMode) {
					Row(
						horizontalArrangement = Arrangement.spacedBy(if (enlargedTouchTargets) 0.dp else 2.dp),
						verticalAlignment = Alignment.CenterVertically
					) {
						Box(
							modifier = Modifier
								.minimumInteractiveComponentSize()
								.clip(CircleShape)
								.clearAndSetSemantics {}
								.clickable(
									role = Role.Button,
									onClick = { showActionsSheet = true }
								),
							contentAlignment = Alignment.Center
						) {
							Surface(
								shape = CircleShape,
								color = Color.Transparent,
								modifier = Modifier.size(28.dp)
							) {
								Box(contentAlignment = Alignment.Center) {
									Icon(
										imageVector = Icons.Rounded.MoreVert,
										contentDescription = null,
										tint = MaterialTheme.colorScheme.onSurfaceVariant,
										modifier = Modifier.size(18.dp)
									)
								}
							}
						}
					}
				}
			}

			// App Name & Package Name
			Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
				Row(
					verticalAlignment = Alignment.Top,
					horizontalArrangement = Arrangement.spacedBy(5.dp)
				) {
					Text(
						text = app.name.ifBlank { app.packageName },
						style = MaterialTheme.typography.titleMedium.copy(fontSize = 13.5.sp),
						fontWeight = FontWeight.Bold,
						color = MaterialTheme.colorScheme.onSurface,
						maxLines = 2,
						minLines = 2,
						overflow = TextOverflow.Ellipsis,
						modifier = Modifier.weight(1f)
					)
					NewlyUpdatedPulseDot(
						lastUpdateTime = app.lastUpdateTime,
						modifier = Modifier.padding(top = 5.dp)
					)
				}
				Text(
					text = app.packageName,
					style = MaterialTheme.typography.bodySmall.copy(
						fontSize = 10.sp,
						fontFamily = FontFamily.Monospace
					),
					color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
					maxLines = 1,
					overflow = TextOverflow.Ellipsis
				)
				if (showDiskSizePill && !app.isWatchedOnly) {
					DiskUsageSizePill(
						diskUsage = diskUsage,
						isLoading = isLoadingDiskUsage,
						modifier = Modifier.padding(top = 2.dp)
					)
				}
			}

			// Footer: Version Pill + Source Badge + Relative Date
			Row(
				modifier = Modifier.fillMaxWidth(),
				horizontalArrangement = Arrangement.SpaceBetween,
				verticalAlignment = Alignment.CenterVertically
			) {
				Row(
					horizontalArrangement = Arrangement.spacedBy(4.dp),
					verticalAlignment = Alignment.CenterVertically,
					modifier = Modifier.weight(1f, fill = false)
				) {
					if (app.isWatchedOnly) {
						Surface(
							shape = RoundedCornerShape(6.dp),
							color = MaterialTheme.colorScheme.secondaryContainer
						) {
							Text(
								text = stringResource(R.string.apps_watched_badge),
								style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
								color = MaterialTheme.colorScheme.onSecondaryContainer,
								modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
								maxLines = 1,
								overflow = TextOverflow.Ellipsis
							)
						}
					} else {
						Surface(
							shape = RoundedCornerShape(6.dp),
							color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
						) {
							Text(
								text = "v${app.version.ifBlank { "—" }}",
								style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
								color = MaterialTheme.colorScheme.onPrimaryContainer,
								modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
								maxLines = 1,
								overflow = TextOverflow.Ellipsis
							)
						}
						AppSourceBadgeChip(
							subFilter = resolvedSourceSubFilter,
							origin = app.installOrigin,
							hasManualOverride = hasManualSourceOverride,
							compact = true,
							onClick = if (isSelectionMode) {
								null
							} else {
								resolveAppBadgeClickAction(
									subFilter = resolvedSourceSubFilter,
									origin = app.installOrigin,
									hasRepoBinding = repoBinding != null,
									onOpenLinkRepo = {
										returnToActionsOnLinkDismiss = false
										showLinkRepoDialog = true
									},
									onOpenFDroidRepos = onOpenFDroidRepos,
									onOpenApkMirrorSettings = onOpenApkMirrorSettings,
									onOpenPinSource = onOpenPinSource
								)
							}
						)
						if (pinnedSourceKey != null) {
							Icon(
								imageVector = Icons.Rounded.PushPin,
								contentDescription = stringResource(R.string.pin_source_chip_label),
								tint = MaterialTheme.colorScheme.primary,
								modifier = Modifier.size(12.dp)
							)
						}
					}
				}
				if (app.lastUpdateTime > 0L) {
					val relativeTime = DateUtils.getRelativeTimeSpanString(
						app.lastUpdateTime,
						System.currentTimeMillis(),
						DateUtils.MINUTE_IN_MILLIS
					).toString()
					Text(
						text = relativeTime,
						style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
						color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
						maxLines = 1
					)
				}
			}
		}
	}

	if (showActionsSheet) {
		AppActionsBottomSheet(
			onDismiss = { showActionsSheet = false },
			app = app,
			diskUsage = diskUsage,
			isLoadingDiskUsage = isLoadingDiskUsage,
			showUsageRestrictedHelp = showUsageRestrictedHelp,
			onRequestDiskUsage = onRequestDiskUsage,
			onGrantUsageAccess = onGrantUsageAccess,
			onOpenAppInfo = onOpenAppInfo,
			repoBinding = repoBinding,
			pinnedSourceKey = pinnedSourceKey,
			resolvedSourceSubFilter = resolvedSourceSubFilter,
			lastInstalledSourceName = lastInstalledSourceName,
			hasManualSourceOverride = hasManualSourceOverride,
			onSelectManualSourceOverride = onSelectManualSourceOverride,
			onOpenLinkRepoDialog = {
				returnToActionsOnLinkDismiss = true
				showLinkRepoDialog = true
			},
			onOpenPinSource = onOpenPinSource,
			historyEntryCount = historyEntryCount,
			onOpenAppHistory = onOpenAppHistory,
			onIgnore = onIgnore,
			onRemoveWatched = onRemoveWatched
		)
	}

	if (showLinkRepoDialog) {
		LinkRepoDialog(
			packageName = app.packageName,
			appName = app.name.ifBlank { app.packageName },
			onDismiss = {
				showLinkRepoDialog = false
				if (returnToActionsOnLinkDismiss) {
					returnToActionsOnLinkDismiss = false
					showActionsSheet = true
				}
			}
		)
	}
}

// -------------------------------------------------------------
// Unified ModalBottomSheet for App Details & Context Actions
// -------------------------------------------------------------
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AppActionsBottomSheet(
	onDismiss: () -> Unit,
	app: AppInstalled,
	diskUsage: AppDiskUsage? = null,
	isLoadingDiskUsage: Boolean = false,
	showUsageRestrictedHelp: Boolean = false,
	onRequestDiskUsage: () -> Unit = {},
	onGrantUsageAccess: () -> Unit = {},
	onOpenAppInfo: () -> Unit = {},
	repoBinding: RepoBinding?,
	pinnedSourceKey: String? = null,
	resolvedSourceSubFilter: AppSourceSubFilter? = null,
	lastInstalledSourceName: String? = null,
	hasManualSourceOverride: Boolean = false,
	onSelectManualSourceOverride: (AppSourceSubFilter?) -> Unit = {},
	onOpenLinkRepoDialog: () -> Unit,
	onOpenPinSource: () -> Unit = {},
	historyEntryCount: Int = 0,
	onOpenAppHistory: (() -> Unit)? = null,
	onIgnore: (String) -> Unit,
	onRemoveWatched: ((String) -> Unit)? = null
) {
	val context = LocalContext.current
	val sheetState = rememberExpandedModalSheetState()
	val lastUpdatedFormatted = remember(app.lastUpdateTime) {
		if (app.lastUpdateTime > 0L) {
			DateUtils.getRelativeTimeSpanString(
				app.lastUpdateTime,
				System.currentTimeMillis(),
				DateUtils.MINUTE_IN_MILLIS
			).toString()
		} else {
			"—"
		}
	}

	val isAccessibleSheet = ApkUpTheme.isAccessibleUi
	ApkUpModalBottomSheet(
		onDismissRequest = onDismiss,
		paneTitle = app.name.ifBlank { app.packageName }.ifBlank { stringResource(R.string.tab_apps) },
		sheetState = sheetState,
		containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
		contentColor = MaterialTheme.colorScheme.onSurface,
		dragHandle = if (isAccessibleSheet) null else {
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
				.padding(horizontal = 20.dp)
				.padding(top = if (isAccessibleSheet) 18.dp else 0.dp, bottom = 24.dp),
			verticalArrangement = Arrangement.spacedBy(12.dp)
		) {
			// Top Header: Icon, Name, Package Name
			Row(
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(12.dp)
			) {
				Box(
					modifier = Modifier
						.size(48.dp)
						.clip(RoundedCornerShape(14.dp))
						.background(MaterialTheme.colorScheme.surfaceContainerHigh),
					contentAlignment = Alignment.Center
				) {
					LoadingImageApp(app.packageName, Modifier.fillMaxSize())
				}
				Column(
					modifier = Modifier.weight(1f),
					verticalArrangement = Arrangement.spacedBy(2.dp)
				) {
					Row(
						verticalAlignment = Alignment.CenterVertically,
						horizontalArrangement = Arrangement.spacedBy(6.dp)
					) {
						Text(
							text = app.name.ifBlank { app.packageName },
							style = MaterialTheme.typography.titleMedium,
							fontWeight = FontWeight.Bold,
							color = MaterialTheme.colorScheme.onSurface,
							maxLines = 1,
							overflow = TextOverflow.Ellipsis,
							modifier = Modifier
								.weight(1f, fill = false)
								.semantics { heading() }
						)
						NewlyUpdatedPulseDot(lastUpdateTime = app.lastUpdateTime)
					}
					Text(
						text = app.packageName,
						style = MaterialTheme.typography.bodySmall.copy(
							fontSize = 11.5.sp,
							fontFamily = FontFamily.Monospace
						),
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis
					)
				}
			}

			// Metadata Pills: Version, Install Origin, Last Updated
			FlowRow(
				horizontalArrangement = Arrangement.spacedBy(6.dp),
				verticalArrangement = Arrangement.spacedBy(6.dp),
				itemVerticalAlignment = Alignment.CenterVertically
			) {
				if (app.isWatchedOnly) {
					Surface(
						shape = RoundedCornerShape(8.dp),
						color = MaterialTheme.colorScheme.secondaryContainer
					) {
						Text(
							text = stringResource(R.string.apps_watched_badge),
							style = MaterialTheme.typography.labelMedium,
							fontWeight = FontWeight.SemiBold,
							color = MaterialTheme.colorScheme.onSecondaryContainer,
							modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
						)
					}
				} else {
					if (app.version.isNotBlank()) {
						Surface(
							shape = RoundedCornerShape(8.dp),
							color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
						) {
							Text(
								text = com.apkup.util.formatVersionWithShortHash(
									version = "v${app.version}",
									versionCode = app.versionCode,
									shortSha256 = app.shortSha256
								),
								style = MaterialTheme.typography.labelMedium,
								fontWeight = FontWeight.SemiBold,
								color = MaterialTheme.colorScheme.onPrimaryContainer,
								modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
							)
						}
					}
					val (originIcon, originLabel) = resolveEffectiveSourceBadge(resolvedSourceSubFilter, app.installOrigin, hasManualSourceOverride)
					var showSourceOverrideMenu by remember { mutableStateOf(false) }
					val changeSourceDesc = stringResource(R.string.apps_source_override_a11y)
					Box {
						ApkUpActionSurface(
							onClick = { showSourceOverrideMenu = true },
							shape = RoundedCornerShape(8.dp),
							color = if (hasManualSourceOverride) {
								MaterialTheme.colorScheme.secondaryContainer
							} else {
								MaterialTheme.colorScheme.surfaceContainerHigh
							},
							border = if (hasManualSourceOverride) {
								BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f))
							} else null,
							modifier = Modifier
								.minimumInteractiveComponentSize()
								.semantics { contentDescription = changeSourceDesc }
						) {
							Row(
								modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
								verticalAlignment = Alignment.CenterVertically,
								horizontalArrangement = Arrangement.spacedBy(5.dp)
							) {
								Icon(
									painter = painterResource(originIcon),
									contentDescription = null,
									tint = if (hasManualSourceOverride) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
									modifier = Modifier.size(13.dp)
								)
								Text(
									text = originLabel,
									style = MaterialTheme.typography.labelMedium,
									color = if (hasManualSourceOverride) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
								)
								Icon(
									imageVector = Icons.Outlined.Edit,
									contentDescription = null,
									tint = if (hasManualSourceOverride) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
									modifier = Modifier.size(11.dp)
								)
							}
						}
						DropdownMenu(
							expanded = showSourceOverrideMenu,
							onDismissRequest = { showSourceOverrideMenu = false }
						) {
							Text(
								text = stringResource(R.string.apps_source_override_title),
								style = MaterialTheme.typography.labelSmall,
								fontWeight = FontWeight.Bold,
								color = MaterialTheme.colorScheme.primary,
								modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
							)
							DropdownMenuItem(
								text = { Text(stringResource(R.string.apps_source_override_auto)) },
								leadingIcon = if (!hasManualSourceOverride) {
									{ Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
								} else null,
								onClick = {
									showSourceOverrideMenu = false
									onSelectManualSourceOverride(null)
								}
							)
							HorizontalDivider()
							AppSourceSubFilter.entries.forEach { sub ->
								val isChosen = hasManualSourceOverride && resolvedSourceSubFilter == sub
								DropdownMenuItem(
									text = { Text(sourceSubFilterLabel(sub)) },
									leadingIcon = if (isChosen) {
										{ Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
									} else null,
									onClick = {
										showSourceOverrideMenu = false
										onSelectManualSourceOverride(sub)
									}
								)
							}
						}
					}
					if (shouldShowUpdatedViaPill(app, resolvedSourceSubFilter, lastInstalledSourceName)) {
						val updatedViaLabel = formatUpdatedViaSourceLabel(lastInstalledSourceName.orEmpty())
						Surface(
							shape = RoundedCornerShape(8.dp),
							color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.75f)
						) {
							Text(
								text = stringResource(R.string.apps_updated_via_pill, updatedViaLabel),
								style = MaterialTheme.typography.labelMedium,
								color = MaterialTheme.colorScheme.onTertiaryContainer,
								modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
							)
						}
					}
				}

				if (app.lastUpdateTime > 0L) {
					Surface(
						shape = RoundedCornerShape(8.dp),
						color = MaterialTheme.colorScheme.surfaceContainerHigh
					) {
						Text(
							text = "${stringResource(R.string.apps_peek_last_updated)}: $lastUpdatedFormatted",
							style = MaterialTheme.typography.labelMedium,
							color = MaterialTheme.colorScheme.onSurfaceVariant,
							modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
						)
					}
				}
			}

			// Storage usage card (always shown for installed apps)
			if (!app.isWatchedOnly) {
				LaunchedEffect(app.packageName, diskUsage?.isFullStats) {
					onRequestDiskUsage()
				}
				AppDiskUsageCard(
					diskUsage = diskUsage,
					isLoading = isLoadingDiskUsage && diskUsage == null,
					showRestrictedSettingsHelp = showUsageRestrictedHelp,
					onGrantUsageAccess = onGrantUsageAccess,
					onOpenAppInfo = onOpenAppInfo
				)
			}

			// Tappable SHA-256 Signer Fingerprint Chip
			if (app.signatureSha256.isNotBlank()) {
				Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
					Text(
						text = stringResource(R.string.apps_peek_signature),
						style = MaterialTheme.typography.labelSmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant
					)
					CopyableFingerprintPill(fingerprint = app.signatureSha256)
				}
			}

			HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

			// Action Rows
			Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
				// 1. Open App (if installed)
				if (!app.isWatchedOnly) {
					AppSheetActionRow(
						title = stringResource(R.string.apps_launch_action),
						icon = {
							Icon(
								imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
								contentDescription = null,
								tint = MaterialTheme.colorScheme.primary,
								modifier = Modifier.size(20.dp)
							)
						},
						onClick = {
							onDismiss()
							launchAppOrSettings(context, app.packageName)
						}
					)

					// 2. App Info in Android Settings
					AppSheetActionRow(
						title = stringResource(R.string.apps_context_details),
						icon = {
							Icon(
								imageVector = Icons.Filled.Info,
								contentDescription = null,
								tint = MaterialTheme.colorScheme.primary,
								modifier = Modifier.size(20.dp)
							)
						},
						onClick = {
							onDismiss()
							context.openAppSystemSettings(app.packageName)
						}
					)

					// 2b. Direct Uninstall (Issue #34)
					if (!app.isSystemApp && app.canUninstall) {
						AppSheetActionRow(
							title = stringResource(R.string.action_uninstall_app),
							titleColor = MaterialTheme.colorScheme.error,
							icon = {
								Icon(
									imageVector = Icons.Filled.Delete,
									contentDescription = null,
									tint = MaterialTheme.colorScheme.error,
									modifier = Modifier.size(20.dp)
								)
							},
							onClick = {
								onDismiss()
								context.requestAppUninstall(app.packageName)
							}
						)
					}
				}

				// 2c. Per-App Update History & What's new (Issue #216)
				if (historyEntryCount > 0 && onOpenAppHistory != null) {
					AppSheetActionRow(
						title = stringResource(R.string.apps_context_update_history),
						subtitle = pluralStringResource(
							R.plurals.apps_context_update_history_count,
							historyEntryCount,
							historyEntryCount
						),
						icon = {
							Icon(
								imageVector = Icons.Rounded.History,
								contentDescription = null,
								tint = MaterialTheme.colorScheme.primary,
								modifier = Modifier.size(20.dp)
							)
						},
						onClick = {
							onDismiss()
							onOpenAppHistory()
						}
					)
				}

				// 3. View on GitHub / GitLab / Codeberg (or Play Store)
				if (repoBinding != null) {
					AppSheetActionRow(
						title = stringResource(
							when {
								repoBinding.isCodeberg -> R.string.repo_view_on_codeberg
								repoBinding.isGitLab -> R.string.repo_view_on_gitlab
								else -> R.string.repo_view_on_github
							}
						),
						subtitle = repoBinding.webUrl,
						icon = {
							Icon(
								painter = painterResource(
									when {
										repoBinding.isCodeberg -> R.drawable.ic_codeberg
										repoBinding.isGitLab -> R.drawable.ic_gitlab
										else -> R.drawable.ic_github
									}
								),
								contentDescription = null,
								tint = MaterialTheme.colorScheme.primary,
								modifier = Modifier.size(20.dp)
							)
						},
						onClick = {
							onDismiss()
							context.openUrl(repoBinding.webUrl)
						}
					)
				} else if (!app.isWatchedOnly) {
					val isPlayStore = canOpenAppInPlayStore(app, resolvedSourceSubFilter)
					AppSheetActionRow(
						title = stringResource(R.string.apps_context_store),
						enabled = isPlayStore,
						icon = {
							Icon(
								imageVector = Icons.Outlined.PlayArrow,
								contentDescription = null,
								tint = if (isPlayStore) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
								modifier = Modifier.size(20.dp)
							)
						},
						onClick = {
							onDismiss()
							if (isPlayStore) {
								context.openAppInPlayStore(app.packageName)
							}
						}
					)
				}

				// 4. Link / Edit Repository
				val providerLabel = when {
					repoBinding?.isCodeberg == true -> "Codeberg"
					repoBinding?.isGitLab == true -> "GitLab"
					else -> "GitHub"
				}
				AppSheetActionRow(
					title = stringResource(
						if (repoBinding != null) R.string.repo_menu_linked
						else R.string.repo_menu_link
					),
					subtitle = repoBinding?.let { binding ->
						val customLabel = binding.displayLabel?.trim()?.takeIf { it.isNotEmpty() }
						if (customLabel != null) "$customLabel ($providerLabel: ${binding.repo})"
						else "$providerLabel: ${binding.repo}"
					},
					icon = {
						Icon(
							painter = painterResource(
								when {
									repoBinding?.isCodeberg == true -> R.drawable.ic_codeberg
									repoBinding?.isGitLab == true -> R.drawable.ic_gitlab
									else -> R.drawable.ic_github
								}
							),
							contentDescription = null,
							tint = if (repoBinding != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
							modifier = Modifier.size(20.dp)
						)
					},
					onClick = {
						onDismiss()
						onOpenLinkRepoDialog()
					}
				)

				// 5. Pin Update Source
				AppSheetActionRow(
					title = stringResource(R.string.pin_source_menu_action),
					subtitle = pinnedSourceKey?.let {
						stringResource(R.string.pin_source_menu_pinned, sourcePriorityLabel(it))
					},
					subtitleColor = MaterialTheme.colorScheme.primary,
					icon = {
						Icon(
							imageVector = Icons.Rounded.PushPin,
							contentDescription = null,
							tint = if (pinnedSourceKey != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
							modifier = Modifier.size(20.dp)
						)
					},
					onClick = {
						onDismiss()
						onOpenPinSource()
					}
				)

				// 6. Remove from Watchlist or Ignore / Unignore App
				if (app.isWatchedOnly && onRemoveWatched != null) {
					AppSheetActionRow(
						title = stringResource(R.string.apps_watch_remove_action),
						titleColor = MaterialTheme.colorScheme.error,
						icon = {
							Icon(
								imageVector = Icons.Filled.Delete,
								contentDescription = null,
								tint = MaterialTheme.colorScheme.error,
								modifier = Modifier.size(20.dp)
							)
						},
						onClick = {
							onDismiss()
							onRemoveWatched(app.packageName)
						}
					)
				} else {
					AppSheetActionRow(
						title = stringResource(
							if (app.ignored) R.string.apps_context_unignore
							else R.string.apps_context_ignore
						),
						icon = {
							Icon(
								painter = painterResource(if (app.ignored) R.drawable.ic_visible else R.drawable.ic_visible_off),
								contentDescription = null,
								tint = if (app.ignored) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
								modifier = Modifier.size(20.dp)
							)
						},
						onClick = {
							onDismiss()
							onIgnore(app.packageName)
						}
					)
				}
				if (ApkUpTheme.isAccessibleUi) {
					androidx.compose.material3.OutlinedButton(
						onClick = onDismiss,
						shape = CircleShape,
						border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline),
						modifier = Modifier
							.fillMaxWidth()
							.padding(top = 6.dp)
							.heightIn(min = 48.dp)
					) {
						Text(stringResource(R.string.a11y_close_action))
					}
				}
			}
		}
	}
}

@Composable
private fun AppSheetActionRow(
	title: String,
	subtitle: String? = null,
	enabled: Boolean = true,
	titleColor: Color = MaterialTheme.colorScheme.onSurface,
	subtitleColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
	icon: @Composable () -> Unit,
	onClick: () -> Unit
) {
	ApkUpActionSurface(
		onClick = onClick,
		enabled = enabled,
		shape = RoundedCornerShape(14.dp),
		color = MaterialTheme.colorScheme.surfaceContainer,
		modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
	) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = 14.dp, vertical = 12.dp),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(12.dp)
		) {
			icon()
			Column(
				modifier = Modifier.weight(1f),
				verticalArrangement = Arrangement.spacedBy(2.dp)
			) {
				Text(
					text = title,
					style = MaterialTheme.typography.bodyMedium,
					fontWeight = FontWeight.Medium,
					color = if (enabled) titleColor else titleColor.copy(alpha = 0.45f),
					maxLines = 1,
					overflow = TextOverflow.Ellipsis
				)
				if (!subtitle.isNullOrBlank()) {
					Text(
						text = subtitle,
						style = MaterialTheme.typography.labelSmall,
						color = if (enabled) subtitleColor else subtitleColor.copy(alpha = 0.45f),
						maxLines = 1,
						overflow = TextOverflow.Ellipsis
					)
				}
			}
		}
	}
}

private fun launchAppOrSettings(context: Context, packageName: String) {
	val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
	if (launchIntent != null) {
		runCatching { context.startActivity(launchIntent) }
	} else {
		runCatching {
			val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
				data = Uri.fromParts("package", packageName, null)
				addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
			}
			context.startActivity(intent)
		}
	}
}

internal fun canOpenAppInPlayStore(
	app: AppInstalled,
	resolvedSourceSubFilter: AppSourceSubFilter?
): Boolean = !app.isWatchedOnly && (
	resolvedSourceSubFilter == AppSourceSubFilter.PLAY_STORE ||
		app.installOrigin == InstallOrigin.PLAY_STORE
	)

internal fun resolveEffectiveSourceDisplay(
	subFilter: AppSourceSubFilter?,
	origin: InstallOrigin,
	hasManualOverride: Boolean = false
): Pair<Int, String> = when (subFilter) {
	AppSourceSubFilter.PLAY_STORE -> R.drawable.ic_play to "Google Play"
	AppSourceSubFilter.APKMIRROR -> R.drawable.ic_apkmirror to "APKMirror"
	AppSourceSubFilter.FDROID_OFFICIAL -> R.drawable.ic_fdroid to "F-Droid"
	AppSourceSubFilter.IZZY_ON_DROID -> R.drawable.ic_izzy to "IzzyOnDroid"
	AppSourceSubFilter.FDROID_CUSTOM -> R.drawable.ic_fdroid to "F-Droid"
	AppSourceSubFilter.GITHUB -> R.drawable.ic_github to "GitHub"
	AppSourceSubFilter.GITLAB -> R.drawable.ic_gitlab to "GitLab"
	AppSourceSubFilter.CODEBERG -> R.drawable.ic_codeberg to "Codeberg"
	AppSourceSubFilter.REVANCED -> R.drawable.ic_system to "ReVanced"
	AppSourceSubFilter.OEM_STORE -> R.drawable.ic_system to "OEM"
	AppSourceSubFilter.MANUAL_SIDELOAD -> when {
		hasManualOverride -> R.drawable.ic_install to "Manual / Browser"
		origin == InstallOrigin.UNKNOWN || origin == InstallOrigin.RESTORED -> resolveOriginDisplay(origin)
		else -> R.drawable.ic_install to "Sideload"
	}
	null -> resolveOriginDisplay(origin)
}

@Composable
internal fun resolveEffectiveSourceBadge(
	subFilter: AppSourceSubFilter?,
	origin: InstallOrigin,
	hasManualOverride: Boolean = false
): Pair<Int, String> {
	val (icon, fallbackLabel) = resolveEffectiveSourceDisplay(subFilter, origin, hasManualOverride)
	val resolvedLabel = when {
		hasManualOverride && subFilter != null -> sourceSubFilterLabel(subFilter)
		(subFilter == null || subFilter == AppSourceSubFilter.MANUAL_SIDELOAD) && origin == InstallOrigin.UNKNOWN ->
			stringResource(R.string.origin_unknown)
		(subFilter == null || subFilter == AppSourceSubFilter.MANUAL_SIDELOAD) && origin == InstallOrigin.RESTORED ->
			stringResource(R.string.origin_restored)
		else -> fallbackLabel
	}
	return icon to resolvedLabel
}

private fun resolveAppBadgeClickAction(
	subFilter: AppSourceSubFilter?,
	origin: InstallOrigin,
	hasRepoBinding: Boolean,
	onOpenLinkRepo: () -> Unit,
	onOpenFDroidRepos: () -> Unit,
	onOpenApkMirrorSettings: () -> Unit,
	onOpenPinSource: () -> Unit
): () -> Unit = when {
	subFilter == AppSourceSubFilter.GITHUB ||
		subFilter == AppSourceSubFilter.GITLAB ||
		subFilter == AppSourceSubFilter.CODEBERG ||
		hasRepoBinding -> onOpenLinkRepo
	subFilter == AppSourceSubFilter.FDROID_OFFICIAL ||
		subFilter == AppSourceSubFilter.IZZY_ON_DROID ||
		subFilter == AppSourceSubFilter.FDROID_CUSTOM ||
		(subFilter == null && origin == InstallOrigin.FDROID) -> onOpenFDroidRepos
	subFilter == AppSourceSubFilter.APKMIRROR ||
		(subFilter == null && origin == InstallOrigin.APKMIRROR) -> onOpenApkMirrorSettings
	else -> onOpenPinSource
}

@Composable
internal fun AppSourceBadgeChip(
	subFilter: AppSourceSubFilter?,
	origin: InstallOrigin,
	hasManualOverride: Boolean = false,
	compact: Boolean = false,
	onClick: (() -> Unit)? = null
) {
	val (originIcon, originLabel) = resolveEffectiveSourceBadge(subFilter, origin, hasManualOverride)
	val isAccessibleUi = ApkUpTheme.isAccessibleUi
	val badgeShape = RoundedCornerShape(6.dp)
	val badgeA11y = stringResource(R.string.source_badge_open_a11y, originLabel)
	val clickModifier = if (onClick != null) {
		Modifier
			.clip(badgeShape)
			.then(if (isAccessibleUi) Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp) else Modifier)
			.clickable(role = Role.Button, onClick = onClick)
			.semantics { contentDescription = badgeA11y }
	} else {
		Modifier
	}
	Surface(
		shape = badgeShape,
		color = MaterialTheme.colorScheme.surfaceContainer,
		modifier = clickModifier
	) {
		Box(contentAlignment = Alignment.Center) {
			if (compact) {
				Icon(
					painter = painterResource(originIcon),
					contentDescription = null,
					tint = MaterialTheme.colorScheme.onSurfaceVariant,
					modifier = Modifier
						.padding(horizontal = 4.dp, vertical = 2.dp)
						.size(13.dp)
				)
			} else {
				Row(
					modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(4.dp)
				) {
					Icon(
						painter = painterResource(originIcon),
						contentDescription = null,
						tint = MaterialTheme.colorScheme.onSurfaceVariant,
						modifier = Modifier.size(10.dp)
					)
					Text(
						text = originLabel,
						style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						maxLines = 1
					)
				}
			}
		}
	}
}

@Composable
internal fun AppsFilterResetPill(
	isAccessibleUi: Boolean,
	onClick: () -> Unit
) {
	ApkUpActionSurface(
		onClick = onClick,
		shape = CircleShape,
		color = MaterialTheme.colorScheme.secondaryContainer,
		contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
		modifier = if (isAccessibleUi) Modifier.heightIn(min = 48.dp) else Modifier.minimumInteractiveComponentSize()
	) {
		Row(
			modifier = Modifier.padding(
				horizontal = if (isAccessibleUi) 12.dp else 8.dp,
				vertical = if (isAccessibleUi) 8.dp else 4.dp
			),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(4.dp)
		) {
			Icon(
				imageVector = Icons.Filled.Clear,
				contentDescription = null,
				modifier = Modifier.size(14.dp)
			)
			Text(
				text = stringResource(R.string.apps_filter_reset_action),
				style = MaterialTheme.typography.labelSmall,
				fontWeight = FontWeight.SemiBold,
				maxLines = 1
			)
		}
	}
}

private fun resolveOriginDisplay(origin: InstallOrigin): Pair<Int, String> = when (origin) {
	InstallOrigin.PLAY_STORE -> R.drawable.ic_play to "Google Play"
	InstallOrigin.FDROID -> R.drawable.ic_izzy to "F-Droid"
	InstallOrigin.APKMIRROR -> R.drawable.ic_apkmirror to "APKMirror"
	InstallOrigin.REVANCED -> R.drawable.ic_system to "ReVanced"
	InstallOrigin.OEM_STORE -> R.drawable.ic_system to "OEM"
	InstallOrigin.RESTORED -> R.drawable.ic_system to "Restored"
	InstallOrigin.SIDELOAD -> R.drawable.ic_install to "Sideload"
	InstallOrigin.SYSTEM -> R.drawable.ic_system to "System"
	InstallOrigin.UNKNOWN -> R.drawable.ic_info to "Unknown"
}

@Composable
private fun sourceGroupLabel(group: AppSourceGroup): String = when (group) {
	AppSourceGroup.PLAY_STORE -> stringResource(R.string.source_play)
	AppSourceGroup.APKMIRROR -> stringResource(R.string.source_apkmirror)
	AppSourceGroup.FDROID -> stringResource(R.string.source_fdroid)
	AppSourceGroup.GIT -> stringResource(R.string.apps_filter_group_git)
	AppSourceGroup.SIDELOAD -> stringResource(R.string.apps_filter_sideload)
}

@Composable
private fun sourceSubFilterLabel(sub: AppSourceSubFilter): String = when (sub) {
	AppSourceSubFilter.PLAY_STORE -> stringResource(R.string.source_play)
	AppSourceSubFilter.APKMIRROR -> stringResource(R.string.source_apkmirror)
	AppSourceSubFilter.FDROID_OFFICIAL -> stringResource(R.string.apps_filter_sub_fdroid_official)
	AppSourceSubFilter.IZZY_ON_DROID -> stringResource(R.string.source_izzyondroid)
	AppSourceSubFilter.FDROID_CUSTOM -> stringResource(R.string.apps_filter_sub_fdroid_custom)
	AppSourceSubFilter.GITHUB -> stringResource(R.string.source_github)
	AppSourceSubFilter.GITLAB -> stringResource(R.string.source_gitlab)
	AppSourceSubFilter.CODEBERG -> stringResource(R.string.source_codeberg)
	AppSourceSubFilter.MANUAL_SIDELOAD -> stringResource(R.string.apps_filter_sub_manual_sideload)
	AppSourceSubFilter.REVANCED -> stringResource(R.string.origin_revanced)
	AppSourceSubFilter.OEM_STORE -> stringResource(R.string.apps_filter_sub_oem_store)
}

// -------------------------------------------------------------
// Alternative 1: Compact Dropdown Pills (Quelle + Status)
// -------------------------------------------------------------
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppsQuickFilterRow(
	filterState: AppsFilterState,
	subFilterCounts: Map<AppSourceSubFilter, Int>,
	statusCounts: Map<AppStatusFilter, Int> = emptyMap(),
	scopeResetKey: Any = Unit,
	initialExpandedGroup: AppSourceGroup? = null,
	onToggleSourceSub: (AppSourceSubFilter) -> Unit,
	onToggleSourceGroup: (AppSourceGroup, List<AppSourceSubFilter>) -> Unit,
	onToggleStatus: (AppStatusFilter) -> Unit,
	onClearSources: () -> Unit = {},
	onClearStatuses: () -> Unit = {},
	onClearAll: () -> Unit
) {
	val isAccessibleUi = ApkUpTheme.isAccessibleUi
	val isReducedMotion = ApkUpTheme.isReducedMotion
	var sourceMenuExpanded by remember { mutableStateOf(false) }
	var statusMenuExpanded by remember { mutableStateOf(false) }
	var expandedMenuGroup by rememberSaveable { mutableStateOf<AppSourceGroup?>(initialExpandedGroup) }

	var lastScopeResetKey by remember { mutableStateOf(scopeResetKey) }
	LaunchedEffect(scopeResetKey) {
		if (lastScopeResetKey != scopeResetKey) {
			lastScopeResetKey = scopeResetKey
			sourceMenuExpanded = false
			statusMenuExpanded = false
			expandedMenuGroup = null
		}
	}

	val selectedSources = filterState.selectedSources
	val singleFullGroup = AppSourceGroup.entries.firstOrNull { group ->
		val subs = AppSourceSubFilter.entries.filter { it.group == group }
		subs.size > 1 && selectedSources.size == subs.size && subs.all { it in selectedSources }
	}
	val sourceValueText = when {
		selectedSources.isEmpty() -> stringResource(R.string.apps_filter_all_status)
		singleFullGroup != null -> sourceGroupLabel(singleFullGroup)
		selectedSources.size == 1 -> sourceSubFilterLabel(selectedSources.first())
		else -> stringResource(R.string.apps_filter_count_selected, selectedSources.size)
	}
	val sourcePillLabel = stringResource(R.string.apps_filter_pill_source, sourceValueText)

	val selectedFlags = filterState.selectedFlags
	val statusValueText = when {
		selectedFlags.isEmpty() -> stringResource(R.string.apps_filter_all_status)
		selectedFlags.size == 1 -> when (selectedFlags.first()) {
			AppStatusFilter.WATCHED -> stringResource(R.string.apps_filter_watched)
			AppStatusFilter.RECENTLY_UPDATED -> stringResource(R.string.apps_filter_recent)
			AppStatusFilter.IGNORED -> stringResource(R.string.apps_filter_ignored)
		}
		else -> stringResource(R.string.apps_filter_count_selected, selectedFlags.size)
	}
	val statusPillLabel = stringResource(R.string.apps_filter_pill_status, statusValueText)

	val sourcePillBox: @Composable (Modifier) -> Unit = { boxModifier ->
		Box(modifier = boxModifier) {
			AppsStyledFilterChip(
				label = sourcePillLabel,
				selected = selectedSources.isNotEmpty(),
				isAccessibleUi = isAccessibleUi,
				isReducedMotion = isReducedMotion,
				trailingIcon = if (sourceMenuExpanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
				stateDescriptionText = stringResource(if (sourceMenuExpanded) R.string.a11y_state_expanded else R.string.a11y_state_collapsed),
				modifier = Modifier,
				onClick = { sourceMenuExpanded = true }
			)
			DropdownMenu(
				expanded = sourceMenuExpanded,
				onDismissRequest = { sourceMenuExpanded = false },
				modifier = Modifier
					.widthIn(min = 250.dp)
					.heightIn(max = 420.dp)
			) {
				DropdownMenuItem(
					modifier = Modifier.selectableMenuItemSemantics(selectedSources.isEmpty()),
					text = {
						Text(
							text = stringResource(R.string.apps_filter_all_sources),
							fontWeight = if (selectedSources.isEmpty()) FontWeight.SemiBold else FontWeight.Normal
						)
					},
					leadingIcon = if (selectedSources.isEmpty()) {
						{ Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
					} else null,
					onClick = {
						expandedMenuGroup = null
						if (selectedFlags.isEmpty()) onClearAll() else onClearSources()
						sourceMenuExpanded = false
					}
				)
				HorizontalDivider()

				AppSourceGroup.entries.forEach { group ->
					val groupSubs = AppSourceSubFilter.entries.filter { it.group == group }
					val groupCount = groupSubs.sumOf { subFilterCounts[it] ?: 0 }
					val selectedInGroup = groupSubs.filter { it in selectedSources }
					val isExpandable = group in setOf(AppSourceGroup.FDROID, AppSourceGroup.GIT, AppSourceGroup.SIDELOAD)

					if (!isExpandable && groupSubs.size == 1) {
						val sub = groupSubs.first()
						val isSubSelected = sub in selectedSources
						DropdownMenuItem(
							modifier = Modifier.selectableMenuItemSemantics(isSubSelected),
							text = {
								Row(
									modifier = Modifier.fillMaxWidth(),
									horizontalArrangement = Arrangement.SpaceBetween,
									verticalAlignment = Alignment.CenterVertically
								) {
									Text(
										text = sourceGroupLabel(group),
										color = if (groupCount == 0 && !isSubSelected) {
											MaterialTheme.colorScheme.onSurfaceVariant
										} else MaterialTheme.colorScheme.onSurface
									)
									Spacer(Modifier.width(12.dp))
									Text(
										text = "($groupCount)",
										style = MaterialTheme.typography.labelSmall,
										color = MaterialTheme.colorScheme.onSurfaceVariant
									)
								}
							},
							leadingIcon = if (isSubSelected) {
								{ Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
							} else null,
							onClick = { onToggleSourceSub(sub) }
						)
					} else {
						val isGroupExpanded = expandedMenuGroup == group
						val allGroupSelected = groupSubs.isNotEmpty() && groupSubs.all { it in selectedSources }
						val someGroupSelected = selectedInGroup.isNotEmpty() && !allGroupSelected
						val expandStateDesc = stringResource(
							if (isGroupExpanded) R.string.a11y_state_expanded else R.string.a11y_state_collapsed
						)
						Row(
							modifier = Modifier
								.fillMaxWidth()
								.heightIn(min = 48.dp),
							verticalAlignment = Alignment.CenterVertically
						) {
							val groupTriState = when {
								allGroupSelected -> ToggleableState.On
								someGroupSelected -> ToggleableState.Indeterminate
								else -> ToggleableState.Off
							}
							Row(
								modifier = Modifier
									.weight(1f)
									.heightIn(min = 48.dp)
									.triStateFilterGroup(
										state = groupTriState,
										onClick = { onToggleSourceGroup(group, groupSubs) }
									)
									.padding(start = 12.dp, end = 4.dp),
								verticalAlignment = Alignment.CenterVertically
							) {
								Box(
									modifier = Modifier.size(20.dp),
									contentAlignment = Alignment.Center
								) {
									if (allGroupSelected) {
										Icon(
											imageVector = Icons.Filled.Check,
											contentDescription = null,
											modifier = Modifier.size(16.dp),
											tint = MaterialTheme.colorScheme.primary
										)
									} else if (someGroupSelected) {
										Icon(
											imageVector = Icons.Filled.Remove,
											contentDescription = null,
											modifier = Modifier.size(16.dp),
											tint = MaterialTheme.colorScheme.primary
										)
									}
								}
								Spacer(Modifier.width(10.dp))
								Text(
									text = sourceGroupLabel(group),
									fontWeight = if (allGroupSelected || someGroupSelected || isGroupExpanded) FontWeight.SemiBold else FontWeight.Normal,
									color = if (groupCount == 0 && selectedInGroup.isEmpty()) {
										MaterialTheme.colorScheme.onSurfaceVariant
									} else MaterialTheme.colorScheme.onSurface,
									modifier = Modifier.weight(1f)
								)
								Spacer(Modifier.width(8.dp))
								Text(
									text = "($groupCount)",
									style = MaterialTheme.typography.labelSmall,
									color = MaterialTheme.colorScheme.onSurfaceVariant
								)
							}
							IconButton(
								onClick = { expandedMenuGroup = if (isGroupExpanded) null else group },
								modifier = Modifier
									.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
									.semantics { stateDescription = expandStateDesc }
							) {
								Icon(
									imageVector = if (isGroupExpanded) Icons.Filled.KeyboardArrowDown else Icons.AutoMirrored.Rounded.KeyboardArrowRight,
									contentDescription = sourceGroupLabel(group),
									modifier = Modifier.size(18.dp)
								)
							}
						}
						if (isGroupExpanded) {
							groupSubs.forEach { sub ->
								val subCount = subFilterCounts[sub] ?: 0
								val isSubSelected = sub in selectedSources
								DropdownMenuItem(
									modifier = Modifier.selectableMenuItemSemantics(isSubSelected),
									text = {
										Row(
											modifier = Modifier
												.fillMaxWidth()
												.padding(start = 16.dp),
											horizontalArrangement = Arrangement.SpaceBetween,
											verticalAlignment = Alignment.CenterVertically
										) {
											Text(
												text = sourceSubFilterLabel(sub),
												style = MaterialTheme.typography.bodyMedium,
												color = if (subCount == 0 && !isSubSelected) {
													MaterialTheme.colorScheme.onSurfaceVariant
												} else MaterialTheme.colorScheme.onSurface
											)
											Spacer(Modifier.width(10.dp))
											Text(
												text = "($subCount)",
												style = MaterialTheme.typography.labelSmall,
												color = MaterialTheme.colorScheme.onSurfaceVariant
											)
										}
									},
									leadingIcon = if (isSubSelected) {
										{ Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
									} else null,
									onClick = { onToggleSourceSub(sub) }
								)
							}
						}
					}
				}
			}
		}
	}

	val statusPillBox: @Composable (Modifier) -> Unit = { boxModifier ->
		Box(modifier = boxModifier) {
			AppsStyledFilterChip(
				label = statusPillLabel,
				selected = selectedFlags.isNotEmpty(),
				isAccessibleUi = isAccessibleUi,
				isReducedMotion = isReducedMotion,
				trailingIcon = if (statusMenuExpanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
				stateDescriptionText = stringResource(if (statusMenuExpanded) R.string.a11y_state_expanded else R.string.a11y_state_collapsed),
				modifier = Modifier,
				onClick = { statusMenuExpanded = true }
			)
			DropdownMenu(
				expanded = statusMenuExpanded,
				onDismissRequest = { statusMenuExpanded = false },
				modifier = Modifier.widthIn(min = 210.dp)
			) {
				DropdownMenuItem(
					modifier = Modifier.selectableMenuItemSemantics(selectedFlags.isEmpty()),
					text = {
						Text(
							text = stringResource(R.string.apps_filter_all_status),
							fontWeight = if (selectedFlags.isEmpty()) FontWeight.SemiBold else FontWeight.Normal
						)
					},
					leadingIcon = if (selectedFlags.isEmpty()) {
						{ Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
					} else null,
					onClick = {
						if (selectedSources.isEmpty()) onClearAll() else onClearStatuses()
						statusMenuExpanded = false
					}
				)
				HorizontalDivider()
				val statusItems = listOf(
					AppStatusFilter.WATCHED to R.string.apps_filter_watched,
					AppStatusFilter.RECENTLY_UPDATED to R.string.apps_filter_recent,
					AppStatusFilter.IGNORED to R.string.apps_filter_ignored
				)
				statusItems.forEach { (flag, labelRes) ->
					val isFlagSelected = flag in selectedFlags
					val flagCount = statusCounts[flag]
					DropdownMenuItem(
						modifier = Modifier.selectableMenuItemSemantics(isFlagSelected),
						text = {
							Row(
								modifier = Modifier.fillMaxWidth(),
								horizontalArrangement = Arrangement.SpaceBetween,
								verticalAlignment = Alignment.CenterVertically
							) {
								Text(stringResource(labelRes))
								if (flagCount != null) {
									Spacer(Modifier.width(12.dp))
									Text(
										text = "($flagCount)",
										style = MaterialTheme.typography.labelSmall,
										color = MaterialTheme.colorScheme.onSurfaceVariant
									)
								}
							}
						},
						leadingIcon = if (isFlagSelected) {
							{ Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
						} else null,
						onClick = { onToggleStatus(flag) }
					)
				}
			}
		}
	}

	FlowRow(
		modifier = Modifier
			.fillMaxWidth()
			.padding(horizontal = 14.dp, vertical = 4.dp),
		horizontalArrangement = Arrangement.spacedBy(8.dp),
		verticalArrangement = Arrangement.spacedBy(8.dp)
	) {
		sourcePillBox(Modifier)
		statusPillBox(Modifier)
	}
}

@Composable
private fun AppsStyledFilterChip(
	label: String,
	selected: Boolean,
	isMuted: Boolean = false,
	isAccessibleUi: Boolean,
	isReducedMotion: Boolean,
	trailingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
	stateDescriptionText: String? = null,
	modifier: Modifier = Modifier,
	onClick: () -> Unit
) {
	val chipScale = remember { Animatable(1f) }
	val iconRotation = remember { Animatable(0f) }
	var wasSelected by remember { mutableStateOf(selected) }
	LaunchedEffect(selected) {
		if (selected && !wasSelected && !isReducedMotion) {
			chipScale.snapTo(0.94f)
			iconRotation.snapTo(-28f)
			kotlinx.coroutines.coroutineScope {
				launch {
					chipScale.animateTo(
						targetValue = 1f,
						animationSpec = spring(dampingRatio = 0.52f, stiffness = 560f)
					)
				}
				launch {
					iconRotation.animateTo(
						targetValue = 0f,
						animationSpec = spring(dampingRatio = 0.65f, stiffness = 480f)
					)
				}
			}
		}
		wasSelected = selected
	}
	FilterChip(
		selected = selected,
		onClick = onClick,
		modifier = modifier
			.then(if (isAccessibleUi) Modifier.heightIn(min = 48.dp) else Modifier)
			.then(
				if (stateDescriptionText != null) {
					Modifier.semantics { stateDescription = stateDescriptionText }
				} else Modifier
			)
			.graphicsLayer {
				scaleX = chipScale.value
				scaleY = chipScale.value
			},
		label = {
			Text(
				text = label,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
				style = if (isAccessibleUi) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelMedium,
				fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
			)
		},
		leadingIcon = if (selected) {
			{
				Icon(
					imageVector = Icons.Filled.Check,
					contentDescription = null,
					modifier = Modifier
						.size(FilterChipDefaults.IconSize)
						.graphicsLayer { rotationZ = iconRotation.value }
				)
			}
		} else null,
		trailingIcon = if (trailingIcon != null) {
			{
				Icon(
					imageVector = trailingIcon,
					contentDescription = null,
					modifier = Modifier.size(FilterChipDefaults.IconSize)
				)
			}
		} else null,
		shape = CircleShape,
		border = if (isAccessibleUi) {
			FilterChipDefaults.filterChipBorder(
				enabled = true,
				selected = selected,
				borderColor = MaterialTheme.colorScheme.outline.copy(alpha = if (isMuted && !selected) 0.55f else 1f),
				selectedBorderColor = MaterialTheme.colorScheme.primary,
				borderWidth = 1.5.dp,
				selectedBorderWidth = 1.5.dp
			)
		} else null,
		colors = FilterChipDefaults.filterChipColors(
			selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
			selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer,
			selectedLeadingIconColor = MaterialTheme.colorScheme.onSecondaryContainer,
			selectedTrailingIconColor = MaterialTheme.colorScheme.onSecondaryContainer,
			containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
			labelColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(
				alpha = when {
					selected -> 1f
					isMuted && isAccessibleUi -> 0.78f
					isMuted -> 0.65f
					else -> 1f
				}
			)
		)
	)
}

@Composable
private fun RecentFilterSystemInfoRow(
	onOpenHistory: () -> Unit
) {
	Surface(
		modifier = Modifier
			.fillMaxWidth()
			.padding(horizontal = 14.dp, vertical = 4.dp),
			shape = RoundedCornerShape(14.dp),
		color = MaterialTheme.colorScheme.surfaceContainerLow
	) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = 10.dp, vertical = 7.dp),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(8.dp)
		) {
			Icon(
				imageVector = Icons.Filled.Info,
				contentDescription = null,
				tint = MaterialTheme.colorScheme.onSurfaceVariant,
				modifier = Modifier.size(14.dp)
			)
			Text(
				text = stringResource(R.string.apps_recent_filter_hint),
				style = MaterialTheme.typography.labelSmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				modifier = Modifier.weight(1f)
			)
			val accessibleUi = ApkUpTheme.isAccessibleUi
			ApkUpActionSurface(
				onClick = onOpenHistory,
				shape = CircleShape,
				color = MaterialTheme.colorScheme.secondaryContainer,
				modifier = if (accessibleUi) Modifier.heightIn(min = 48.dp) else Modifier.minimumInteractiveComponentSize()
			) {
				Row(
					modifier = Modifier.padding(horizontal = 11.dp, vertical = if (accessibleUi) 12.dp else 4.dp),
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(4.dp)
				) {
					Icon(
						imageVector = Icons.Rounded.History,
						contentDescription = null,
						tint = MaterialTheme.colorScheme.onSecondaryContainer,
						modifier = Modifier.size(12.dp)
					)
					Text(
						text = stringResource(R.string.apps_open_apkup_history),
						style = MaterialTheme.typography.labelSmall,
						fontWeight = FontWeight.SemiBold,
						color = MaterialTheme.colorScheme.onSecondaryContainer,
						maxLines = 1
					)
					Icon(
						imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
						contentDescription = null,
						tint = MaterialTheme.colorScheme.onSecondaryContainer,
						modifier = Modifier.size(11.dp)
					)
				}
			}
		}
	}
}

@Composable
private fun DockedAppsSearchBar(
	query: String,
	onValueChange: (String) -> Unit = {},
	onQueryChange: (String) -> Unit = onValueChange,
	onClear: () -> Unit
) {
	val searchFocusRequester = remember { FocusRequester() }
	LaunchedEffect(Unit) {
		runCatching { searchFocusRequester.requestFocus() }
	}
	ApkUpSearchField(
		query = query,
		onQueryChange = onQueryChange,
		label = stringResource(R.string.apps_search_placeholder),
		onClear = onClear,
		variant = ApkUpSearchFieldVariant.DockedPill,
		modifier = Modifier
			.fillMaxWidth()
			.padding(horizontal = 14.dp, vertical = 4.dp)
			.focusRequester(searchFocusRequester)
	)
}

@Composable
fun AppsScreenLoading() = Column(Modifier.fillMaxSize()) {
	AppsTopBar()
	LoadingGrid()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppsTopBar(
	totalCount: Int? = null,
	isSelectionMode: Boolean = false,
	selectedCount: Int = 0,
	allSelectableSelected: Boolean = false,
	bulkIgnoreAction: BulkIgnoreAction = BulkIgnoreAction.IGNORE,
	onStartSelectionMode: (() -> Unit)? = null,
	onClearSelection: (() -> Unit)? = null,
	onToggleSelectAll: (() -> Unit)? = null,
	onBulkIgnoreAction: (() -> Unit)? = null,
	searchExpanded: Boolean = false,
	onToggleSearch: (() -> Unit)? = null,
	onAddWatchApp: (() -> Unit)? = null,
	watchAddedEasterEggTick: Int = 0,
	onShareApps: (() -> Unit)? = null,
	sortOrder: AppsSortOrder = AppsSortOrder.NAME_ASC,
	onSortOrderChange: ((AppsSortOrder) -> Unit)? = null,
	onRefresh: (() -> Unit)? = null
) {
	if (isSelectionMode) {
		val selectionBarFocusRequester = remember { FocusRequester() }
		LaunchedEffect(isSelectionMode) {
			runCatching { selectionBarFocusRequester.requestFocus() }
		}
		if (ApkUpTheme.isLargeFontScale) {
			Surface(
				color = MaterialTheme.colorScheme.surfaceContainer,
				modifier = Modifier
					.fillMaxWidth()
					.focusRequester(selectionBarFocusRequester)
			) {
				Column(
					modifier = Modifier
						.fillMaxWidth()
						.padding(horizontal = 8.dp, vertical = 6.dp),
					verticalArrangement = Arrangement.spacedBy(4.dp)
				) {
					Row(
						modifier = Modifier.fillMaxWidth(),
						verticalAlignment = Alignment.CenterVertically,
						horizontalArrangement = Arrangement.spacedBy(8.dp)
					) {
						IconButton(
							onClick = { onClearSelection?.invoke() },
							modifier = Modifier.minimumInteractiveComponentSize()
						) {
							Icon(
								imageVector = Icons.Filled.Close,
								contentDescription = stringResource(R.string.updates_clear_selection)
							)
						}
						Text(
							text = stringResource(R.string.updates_selected_count, selectedCount),
							style = MaterialTheme.typography.titleLarge,
							fontWeight = FontWeight.Bold,
							maxLines = 2,
							overflow = TextOverflow.Ellipsis,
							modifier = Modifier
								.weight(1f)
								.semantics { heading() }
						)
					}
					FlowRow(
						modifier = Modifier
							.fillMaxWidth()
							.padding(horizontal = 8.dp),
						horizontalArrangement = Arrangement.spacedBy(8.dp),
						verticalArrangement = Arrangement.spacedBy(6.dp)
					) {
						if (onToggleSelectAll != null) {
							TextButton(
								onClick = onToggleSelectAll,
								modifier = Modifier.heightIn(min = 48.dp)
							) {
								Text(
									text = stringResource(
										if (allSelectableSelected) R.string.updates_deselect_all else R.string.updates_select_all
									),
									style = MaterialTheme.typography.labelLarge,
									fontWeight = FontWeight.SemiBold
								)
							}
						}
						Button(
							onClick = { onBulkIgnoreAction?.invoke() },
							enabled = selectedCount > 0 && onBulkIgnoreAction != null,
							shape = CircleShape,
							contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
							modifier = Modifier.heightIn(min = 48.dp)
						) {
							Icon(
								painter = painterResource(
									if (bulkIgnoreAction == BulkIgnoreAction.IGNORE) R.drawable.ic_visible_off else R.drawable.ic_visible
								),
								contentDescription = null,
								modifier = Modifier.size(16.dp)
							)
							Spacer(Modifier.width(5.dp))
							Text(
								text = stringResource(
									if (bulkIgnoreAction == BulkIgnoreAction.IGNORE) {
										R.string.apps_bulk_ignore_selected
									} else {
										R.string.apps_bulk_unignore_selected
									},
									selectedCount
								),
								style = MaterialTheme.typography.labelMedium,
								fontWeight = FontWeight.Bold
							)
						}
					}
				}
			}
			return
		}
		TopAppBar(
			modifier = Modifier.focusRequester(selectionBarFocusRequester),
			title = {
				Text(
					text = stringResource(R.string.updates_selected_count, selectedCount),
					style = MaterialTheme.typography.titleLarge,
					fontWeight = FontWeight.Bold,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
					modifier = Modifier.semantics { heading() }
				)
			},
			colors = TopAppBarDefaults.topAppBarColors(
				containerColor = MaterialTheme.colorScheme.surfaceContainer,
				scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh
			),
			navigationIcon = {
				IconButton(
					onClick = { onClearSelection?.invoke() },
					modifier = Modifier.minimumInteractiveComponentSize()
				) {
					Icon(
						imageVector = Icons.Filled.Close,
						contentDescription = stringResource(R.string.updates_clear_selection)
					)
				}
			},
			actions = {
				if (onToggleSelectAll != null) {
					TextButton(onClick = onToggleSelectAll) {
						Text(
							text = stringResource(
								if (allSelectableSelected) R.string.updates_deselect_all else R.string.updates_select_all
							),
							style = MaterialTheme.typography.labelLarge,
							fontWeight = FontWeight.SemiBold
						)
					}
				}
				Button(
					onClick = { onBulkIgnoreAction?.invoke() },
					enabled = selectedCount > 0 && onBulkIgnoreAction != null,
					shape = CircleShape,
					contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
					modifier = Modifier.padding(end = 6.dp)
				) {
					Icon(
						painter = painterResource(
							if (bulkIgnoreAction == BulkIgnoreAction.IGNORE) R.drawable.ic_visible_off else R.drawable.ic_visible
						),
						contentDescription = null,
						modifier = Modifier.size(16.dp)
					)
					Spacer(Modifier.width(5.dp))
					Text(
						text = stringResource(
							if (bulkIgnoreAction == BulkIgnoreAction.IGNORE) {
								R.string.apps_bulk_ignore_selected
							} else {
								R.string.apps_bulk_unignore_selected
							},
							selectedCount
						),
						style = MaterialTheme.typography.labelMedium,
						fontWeight = FontWeight.Bold,
						maxLines = 1
					)
				}
			},
			windowInsets = WindowInsets(0)
		)
		return
	}

	val configuration = LocalConfiguration.current
	val collapseWatchAction =
		(configuration.screenWidthDp < 420 || configuration.fontScale >= 1.15f) &&
			onAddWatchApp != null &&
			onRefresh != null
	val hasOverflowActions =
		onStartSelectionMode != null || onShareApps != null || collapseWatchAction

	TopAppBar(
		title = {
			Row(
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(8.dp)
			) {
				Text(
					text = stringResource(R.string.tab_apps),
					style = MaterialTheme.typography.headlineMedium,
					fontWeight = FontWeight.Bold,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
					modifier = Modifier
						.weight(1f, fill = false)
						.semantics { heading() }
				)
				if (totalCount != null) {
					Surface(
						shape = CircleShape,
						color = MaterialTheme.colorScheme.primaryContainer
					) {
						Text(
							text = totalCount.toString(),
							modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
							style = MaterialTheme.typography.labelMedium,
							fontWeight = FontWeight.Bold,
							color = MaterialTheme.colorScheme.onPrimaryContainer
						)
					}
				}
			}
		},
		colors = TopAppBarDefaults.topAppBarColors(
			containerColor = MaterialTheme.colorScheme.background,
			scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer
		),
		windowInsets = WindowInsets(0),
		actions = {
			if (!collapseWatchAction && onAddWatchApp != null) {
				IconButton(onClick = onAddWatchApp) {
					com.apkup.ui.component.WatchAddEyeIcon(
						tint = MaterialTheme.colorScheme.onSurfaceVariant,
						accentTint = MaterialTheme.colorScheme.primary,
						watchAddedTick = watchAddedEasterEggTick,
						contentDescription = stringResource(R.string.apps_watch_add_action),
						modifier = Modifier.size(24.dp)
					)
				}
			}
			if (onToggleSearch != null) {
				IconButton(onClick = onToggleSearch) {
					Icon(
						imageVector = if (searchExpanded) Icons.Filled.Clear else Icons.Filled.Search,
						contentDescription = stringResource(
							if (searchExpanded) R.string.a11y_close_search else R.string.apps_search_placeholder
						)
					)
				}
			}
			if (onSortOrderChange != null) {
				var sortMenuExpanded by remember { mutableStateOf(false) }
				Box {
					IconButton(onClick = { sortMenuExpanded = true }) {
						Icon(
							imageVector = Icons.AutoMirrored.Rounded.Sort,
							contentDescription = stringResource(R.string.apps_sort_action),
							tint = if (sortOrder != AppsSortOrder.NAME_ASC) {
								MaterialTheme.colorScheme.primary
							} else {
								MaterialTheme.colorScheme.onSurfaceVariant
							}
						)
					}
					DropdownMenu(
						expanded = sortMenuExpanded,
						onDismissRequest = { sortMenuExpanded = false },
						shape = RoundedCornerShape(18.dp),
						containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
					) {
						listOf(
							AppsSortOrder.NAME_ASC to R.string.apps_sort_name_asc,
							AppsSortOrder.NAME_DESC to R.string.apps_sort_name_desc,
							AppsSortOrder.SOURCE to R.string.apps_sort_source,
							AppsSortOrder.LAST_UPDATED to R.string.apps_sort_recent,
							AppsSortOrder.DISK_SIZE to R.string.apps_sort_disk_size
						).forEach { (option, labelRes) ->
							DropdownMenuItem(
								text = {
									Text(
										text = stringResource(labelRes),
										fontWeight = if (sortOrder == option) FontWeight.SemiBold else FontWeight.Normal,
										color = if (sortOrder == option) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
									)
								},
								trailingIcon = {
									if (sortOrder == option) {
										Icon(
											imageVector = Icons.Filled.Check,
											contentDescription = null,
											tint = MaterialTheme.colorScheme.primary,
											modifier = Modifier.size(18.dp)
										)
									}
								},
								onClick = {
									onSortOrderChange(option)
									sortMenuExpanded = false
								}
							)
						}
					}
				}
			}
			if (onRefresh != null) {
				IconButton(
					onClick = onRefresh,
					modifier = Modifier.minimumInteractiveComponentSize()
				) {
					RefreshIcon(stringResource(R.string.apps_refresh_action))
				}
			}
			if (hasOverflowActions) {
				var overflowExpanded by remember { mutableStateOf(false) }
				Box {
					IconButton(
						onClick = { overflowExpanded = true },
						modifier = Modifier.minimumInteractiveComponentSize()
					) {
						Icon(
							imageVector = Icons.Rounded.MoreVert,
							contentDescription = stringResource(R.string.a11y_options_action),
							tint = MaterialTheme.colorScheme.onSurfaceVariant
						)
					}
					DropdownMenu(
						expanded = overflowExpanded,
						onDismissRequest = { overflowExpanded = false },
						shape = RoundedCornerShape(18.dp),
						containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
					) {
						if (onStartSelectionMode != null) {
							DropdownMenuItem(
								text = { Text(stringResource(R.string.updates_select_action)) },
								leadingIcon = {
									Icon(
										imageVector = Icons.Rounded.CheckCircle,
										contentDescription = null,
										tint = MaterialTheme.colorScheme.onSurfaceVariant
									)
								},
								onClick = {
									overflowExpanded = false
									onStartSelectionMode()
								}
							)
						}
						if (collapseWatchAction && onAddWatchApp != null) {
							DropdownMenuItem(
								text = { Text(stringResource(R.string.apps_watch_add_action)) },
								leadingIcon = {
									com.apkup.ui.component.WatchAddEyeIcon(
										tint = MaterialTheme.colorScheme.onSurfaceVariant,
										accentTint = MaterialTheme.colorScheme.primary,
										watchAddedTick = watchAddedEasterEggTick,
										contentDescription = null,
										modifier = Modifier.size(20.dp)
									)
								},
								onClick = {
									overflowExpanded = false
									onAddWatchApp()
								}
							)
						}
						if (onShareApps != null) {
							DropdownMenuItem(
								text = { Text(stringResource(R.string.apps_share_list_action)) },
								leadingIcon = {
									Icon(
										imageVector = Icons.Filled.Share,
										contentDescription = null,
										tint = MaterialTheme.colorScheme.onSurfaceVariant
									)
								},
								onClick = {
									overflowExpanded = false
									onShareApps()
								}
							)
						}
					}
				}
			}
		},
		navigationIcon = {
			Box(
				modifier = Modifier
					.minimumInteractiveComponentSize()
					.padding(start = 8.dp, end = 4.dp)
					.size(36.dp)
					.clip(RoundedCornerShape(12.dp))
					.background(MaterialTheme.colorScheme.surfaceContainerHigh),
				contentAlignment = Alignment.Center
			) {
				Icon(
					imageVector = Icons.Outlined.Home,
					contentDescription = null,
					tint = MaterialTheme.colorScheme.primary,
					modifier = Modifier.size(18.dp)
				)
			}
		}
	)
}

@Composable
fun AppsScreenError() = AppEmptyState(
	title = stringResource(R.string.something_went_wrong),
	message = stringResource(R.string.apps_error_message),
	icon = Icons.Filled.Info
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WatchAppBottomSheet(
	onDismiss: () -> Unit,
	onConfirmWatch: (packageName: String, appName: String, repoUrl: String) -> AppsViewModel.WatchAppAddResult
) {
	val sheetState = rememberExpandedModalSheetState()
	var packageNameInput by rememberSaveable { mutableStateOf("") }
	var appNameInput by rememberSaveable { mutableStateOf("") }
	var repoUrlInput by rememberSaveable { mutableStateOf("") }
	var showInvalidPkgError by remember { mutableStateOf(false) }
	var showInvalidRepoError by remember { mutableStateOf(false) }

	ApkUpModalBottomSheet(
		onDismissRequest = onDismiss,
		paneTitle = stringResource(R.string.watch_sheet_title),
		sheetState = sheetState,
		containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
		contentColor = MaterialTheme.colorScheme.onSurface,
		dragHandle = {
			Box(
				modifier = Modifier
					.padding(vertical = 12.dp)
					.width(36.dp)
					.height(4.dp)
					.clip(CircleShape)
					.background(MaterialTheme.colorScheme.outlineVariant)
			)
		}
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.verticalScroll(rememberScrollState())
				.navigationBarsPadding()
				.imePadding()
				.padding(horizontal = 24.dp)
				.padding(bottom = 28.dp),
			verticalArrangement = Arrangement.spacedBy(12.dp)
		) {
			ModalSheetHeader(
				title = stringResource(R.string.watch_sheet_title),
				titleStyle = MaterialTheme.typography.titleMedium,
				leadingIcon = {
					Box(
						modifier = Modifier
							.size(40.dp)
							.clip(RoundedCornerShape(12.dp))
							.background(MaterialTheme.colorScheme.surfaceContainerHigh),
						contentAlignment = Alignment.Center
					) {
						com.apkup.ui.component.WatchAddEyeIcon(
							tint = MaterialTheme.colorScheme.primary,
							accentTint = MaterialTheme.colorScheme.primary,
							enablePeriodicBlink = false,
							contentDescription = null,
							modifier = Modifier.size(22.dp)
						)
					}
				}
			)

			Text(
				text = stringResource(R.string.watch_sheet_desc),
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant
			)

			ApkUpValidatedOutlinedTextField(
				value = packageNameInput,
				onValueChange = {
					packageNameInput = it
					showInvalidPkgError = false
				},
				label = stringResource(R.string.watch_sheet_pkg_label),
				placeholder = stringResource(R.string.watch_sheet_pkg_hint),
				errorMessage = if (showInvalidPkgError) {
					stringResource(R.string.watch_sheet_pkg_invalid)
				} else null,
				singleLine = true,
				modifier = Modifier.fillMaxWidth()
			)

			OutlinedTextField(
				value = appNameInput,
				onValueChange = { appNameInput = it },
				label = { Text(stringResource(R.string.watch_sheet_name_label)) },
				placeholder = { Text(stringResource(R.string.watch_sheet_name_hint)) },
				singleLine = true,
				modifier = Modifier.fillMaxWidth()
			)

			ApkUpValidatedOutlinedTextField(
				value = repoUrlInput,
				onValueChange = {
					repoUrlInput = it
					showInvalidRepoError = false
				},
				label = stringResource(R.string.watch_sheet_repo_label),
				placeholder = stringResource(R.string.watch_sheet_repo_hint),
				errorMessage = if (showInvalidRepoError) {
					stringResource(R.string.watch_sheet_repo_invalid)
				} else null,
				singleLine = true,
				modifier = Modifier.fillMaxWidth()
			)

			Row(
				modifier = Modifier.fillMaxWidth(),
				horizontalArrangement = Arrangement.spacedBy(10.dp)
			) {
				FilledTonalButton(
					onClick = onDismiss,
					modifier = Modifier.weight(1f),
					shape = CircleShape
				) {
					Text(stringResource(android.R.string.cancel))
				}
				Button(
					onClick = {
						when (onConfirmWatch(packageNameInput, appNameInput, repoUrlInput)) {
							AppsViewModel.WatchAppAddResult.SUCCESS -> Unit
							AppsViewModel.WatchAppAddResult.INVALID_PACKAGE -> showInvalidPkgError = true
							AppsViewModel.WatchAppAddResult.INVALID_REPO -> showInvalidRepoError = true
						}
					},
					enabled = packageNameInput.isNotBlank(),
					modifier = Modifier.weight(1f),
					shape = CircleShape
				) {
					Text(stringResource(R.string.watch_sheet_btn_add))
				}
			}
		}
	}
}
