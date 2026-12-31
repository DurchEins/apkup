package com.apkup.ui.screen

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.drawBehind
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PushPin
import com.apkup.data.ui.SourcePriorityKeys
import com.apkup.ui.component.ApkUpExpressiveLoadingIndicator
import com.apkup.ui.component.ApkUpSplitActionButton
import com.apkup.ui.component.ApkUpWavyLinearProgressIndicator
import com.apkup.ui.component.sourcePriorityLabel
import com.apkup.ui.theme.ApkUpTheme
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Update
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.minimumInteractiveComponentSize
import com.apkup.ui.component.rememberExpandedModalSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.apkup.BuildConfig
import com.apkup.R
import com.apkup.ui.component.CollapsibleScrollHeader
import com.apkup.ui.component.rememberCollapsibleHeaderState
import com.apkup.data.snack.SnackVisualType
import com.apkup.data.snack.TextSnack
import com.apkup.data.ui.ApkMirrorSource
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.JumpToErrorAction
import com.apkup.data.ui.UpdateFailure
import com.apkup.data.ui.buildGitHubIssueUrlForInstallFailure
import com.apkup.data.ui.cleanChangelogSpeechText
import com.apkup.data.ui.cleanChangelogText
import com.apkup.data.ui.FDroidSource
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.CodebergSource
import com.apkup.data.ui.CustomFDroidSource
import com.apkup.data.ui.GitLabSource
import com.apkup.data.ui.isUpdateFailed
import com.apkup.data.ui.isWatchedApp
import com.apkup.data.ui.InstallOrigin
import com.apkup.data.ui.IzzyOnDroidSource
import com.apkup.data.ui.Link
import com.apkup.data.ui.PlaySource
import com.apkup.data.ui.Source
import com.apkup.data.ui.hasPotentialSignatureConflict
import com.apkup.data.ui.resolveJumpToErrorAction
import com.apkup.repository.RepoMappingManager
import com.apkup.service.DownloadTaskState
import com.apkup.ui.component.ApkUpActionSurface
import com.apkup.ui.component.ApkUpAlertDialog
import com.apkup.ui.component.ApkUpBasicAlertDialog
import com.apkup.ui.component.ApkUpDialog
import com.apkup.ui.component.ApkUpModalBottomSheet
import com.apkup.ui.component.DialogTitle
import com.apkup.ui.component.ModalSheetHeader
import com.apkup.ui.component.ApkUpSearchField
import com.apkup.ui.component.ApkUpSearchFieldVariant
import com.apkup.ui.component.consumeTapsWithoutSemantics
import com.apkup.ui.component.AppEmptyState
import com.apkup.ui.component.GrandFestivalEmptyState
import com.apkup.ui.component.InstallFailureDetailsSheet
import com.apkup.ui.component.MultiSourceScanTray
import com.apkup.ui.component.ScanSourceStatus
import com.apkup.ui.component.StatusAnnouncementRegion
import com.apkup.ui.component.ThrottledProgressAnnouncementRegion
import com.apkup.ui.component.LoadingImageApp
import com.apkup.ui.component.LinkRepoDialog
import com.apkup.ui.component.NormalUpdateCardLayout
import com.apkup.ui.component.PinAppSourceBottomSheet
import com.apkup.ui.component.RefreshIcon
import com.apkup.ui.component.UpdateHistoryBottomSheet
import com.apkup.ui.component.shimmering
import com.apkup.util.BatchProgressCalculator
import com.apkup.util.BatchProgressSummary
import com.apkup.util.BatchProgressUnits
import com.apkup.ui.component.toUpdateCardContent
import com.apkup.ui.component.updateGridColumnCount
import com.apkup.util.getAppName
import com.apkup.util.InstallLog
import com.apkup.util.SourceHealthTracker
import com.apkup.util.buildUninstallIntent
import com.apkup.util.canUninstallPackage
import com.apkup.util.openAppInPlayStore
import com.apkup.util.openAppOrPlayStore
import com.apkup.util.openAppSystemSettings
import com.apkup.util.openSafeHttpsUri
import com.apkup.util.openUrl
import com.apkup.util.requestAppUninstall
import com.apkup.viewmodel.AppsViewModel
import com.apkup.viewmodel.SettingsViewModel
import com.apkup.viewmodel.UpdatesViewModel
import com.apkup.viewmodel.partitionInstallQueueCandidates
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import java.util.Locale


@Composable
fun UpdatesScreen(
	viewModel: UpdatesViewModel,
	appsViewModel: AppsViewModel = koinViewModel(),
	settingsViewModel: SettingsViewModel = koinViewModel(),
	onOpenSettings: () -> Unit = {}
) {
	var showHistorySheet by rememberSaveable { mutableStateOf(false) }

	viewModel.state().collectAsStateWithLifecycle().value.onLoading {
		UpdatesScreenLoading(
			viewModel = viewModel,
			onOpenHistory = { showHistorySheet = true }
		)
	}.onError {
		UpdatesScreenError(
			viewModel = viewModel,
			onOpenHistory = { showHistorySheet = true }
		)
	}.onSuccess {
		UpdatesScreenSuccess(
			viewModel = viewModel,
			appsViewModel = appsViewModel,
			settingsViewModel = settingsViewModel,
			updates = it.updates,
			hasSourceErrors = it.hasSourceErrors,
			isChecking = it.isChecking,
			checkedApps = it.checkedApps,
			totalApps = it.totalApps,
			activeSourceName = it.activeSourceName,
			sourceErrors = it.sourceErrors,
			lastCheckedAtMillis = it.lastCheckedAtMillis,
			onOpenHistory = { showHistorySheet = true },
			onOpenSettings = onOpenSettings
		)
	}

	if (showHistorySheet) {
		UpdateHistoryBottomSheet(onDismiss = { showHistorySheet = false })
	}
}

enum class UpdatesSortOrder {
	NAME_ASC,
	NAME_DESC,
	SOURCE,
	RELEASE_DATE
}

private val RELEASE_DATE_FORMATTERS = listOf(
	java.time.format.DateTimeFormatter.ISO_LOCAL_DATE,
	java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy", java.util.Locale.ENGLISH),
	java.time.format.DateTimeFormatter.ofPattern("MMMM d, yyyy", java.util.Locale.ENGLISH),
	java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.ENGLISH),
	java.time.format.DateTimeFormatter.ofPattern("d. MMM yyyy", java.util.Locale.GERMAN),
	java.time.format.DateTimeFormatter.ofPattern("d. MMMM yyyy", java.util.Locale.GERMAN),
	java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy", java.util.Locale.GERMAN)
)

private val RELEASE_DATE_TIME_FORMATTERS = listOf(
	java.time.format.DateTimeFormatter.ISO_LOCAL_DATE_TIME,
	java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
)

private data class ReleaseDateSortEntry(
	val update: AppUpdate,
	val releaseDateMillis: Long,
	val sortName: String
)

private fun matchesReleaseDateFormatter(
	formatter: java.time.format.DateTimeFormatter,
	text: String
): Boolean {
	val position = java.text.ParsePosition(0)
	return formatter.parseUnresolved(text, position) != null &&
		position.errorIndex < 0 &&
		position.index == text.length
}

internal fun parseReleaseDateMillis(raw: String): Long {
	val trimmed = raw.trim()
	if (trimmed.isEmpty()) return 0L
	trimmed.toLongOrNull()?.let { numeric ->
		return if (numeric > 1_000_000_000_000L) numeric else numeric * 1_000L
	}
	if (matchesReleaseDateFormatter(java.time.format.DateTimeFormatter.ISO_INSTANT, trimmed)) {
		runCatching { return java.time.Instant.parse(trimmed).toEpochMilli() }
	}
	if (matchesReleaseDateFormatter(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME, trimmed)) {
		runCatching { return java.time.OffsetDateTime.parse(trimmed).toInstant().toEpochMilli() }
	}
	for (formatter in RELEASE_DATE_TIME_FORMATTERS) {
		if (!matchesReleaseDateFormatter(formatter, trimmed)) continue
		runCatching {
			return java.time.LocalDateTime.parse(trimmed, formatter)
				.atZone(java.time.ZoneOffset.UTC)
				.toInstant()
				.toEpochMilli()
		}
	}
	for (formatter in RELEASE_DATE_FORMATTERS) {
		if (!matchesReleaseDateFormatter(formatter, trimmed)) continue
		runCatching {
			return java.time.LocalDate.parse(trimmed, formatter)
				.atStartOfDay(java.time.ZoneOffset.UTC)
				.toInstant()
				.toEpochMilli()
		}
	}
	return 0L
}

internal fun effectiveReleaseDateMillis(update: AppUpdate): Long =
	parseReleaseDateMillis(update.updatedOn).takeIf { it > 0L }
		?: update.alternativeUpdates.maxOfOrNull { parseReleaseDateMillis(it.updatedOn) }
		?: 0L

internal fun filterAndSortUpdates(
	updates: List<AppUpdate>,
	selectedSourceFilter: String?,
	searchQuery: String,
	sortOrder: UpdatesSortOrder
): List<AppUpdate> {
	val bySource = if (selectedSourceFilter == null) {
		updates
	} else {
		updates.mapNotNull { update ->
			if (update.source.name == selectedSourceFilter) {
				update
			} else {
				val alt = update.alternativeUpdates.firstOrNull { it.source.name == selectedSourceFilter }
				alt?.copy(alternativeUpdates = update.alternativeUpdates)
			}
		}
	}

	val cleanQuery = searchQuery.trim()
	val byQuery = if (cleanQuery.isEmpty()) {
		bySource
	} else {
		bySource.filter {
			it.name.contains(cleanQuery, ignoreCase = true) ||
				it.packageName.contains(cleanQuery, ignoreCase = true)
		}
	}

	fun sortName(update: AppUpdate): String =
		update.name.trim().ifEmpty { update.packageName }.lowercase()

	return when (sortOrder) {
		UpdatesSortOrder.NAME_ASC -> byQuery.sortedWith(
			compareBy<AppUpdate> { sortName(it) }
				.thenBy { it.packageName.lowercase() }
		)
		UpdatesSortOrder.NAME_DESC -> byQuery.sortedWith(
			compareByDescending<AppUpdate> { sortName(it) }
				.thenByDescending { it.packageName.lowercase() }
		)
		UpdatesSortOrder.SOURCE -> byQuery.sortedWith(
			compareBy<AppUpdate> { it.source.name.lowercase() }
				.thenBy { sortName(it) }
		)
		UpdatesSortOrder.RELEASE_DATE -> byQuery
			.map { update ->
				ReleaseDateSortEntry(
					update = update,
					releaseDateMillis = effectiveReleaseDateMillis(update),
					sortName = sortName(update)
				)
			}
			.sortedWith(
				compareByDescending<ReleaseDateSortEntry> { it.releaseDateMillis }
					.thenBy { it.sortName }
			)
			.map { it.update }
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdatesTopBar(
	viewModel: UpdatesViewModel,
	updatesCount: Int? = null,
	hasInstallableUpdates: Boolean = false,
	onOpenHistory: (() -> Unit)? = null,
	selectedCount: Int = 0,
	allSelectableSelected: Boolean = false,
	onClearSelection: (() -> Unit)? = null,
	onToggleSelectAll: (() -> Unit)? = null,
	onInstallSelected: (() -> Unit)? = null,
	uninstallableSelectedCount: Int = 0,
	onUninstallSelected: (() -> Unit)? = null,
	searchExpanded: Boolean = false,
	onToggleSearch: (() -> Unit)? = null,
	sortOrder: UpdatesSortOrder = UpdatesSortOrder.NAME_ASC,
	onSortOrderChange: ((UpdatesSortOrder) -> Unit)? = null
) {
	if (selectedCount > 0) {
		val selectionBarFocusRequester = remember { FocusRequester() }
		LaunchedEffect(selectedCount > 0) {
			runCatching { selectionBarFocusRequester.requestFocus() }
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
				IconButton(onClick = { onClearSelection?.invoke() }) {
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
				if (onUninstallSelected != null && uninstallableSelectedCount > 0) {
					val uninstallSelectedDesc = stringResource(R.string.updates_uninstall_selected, uninstallableSelectedCount)
					TooltipBox(
						positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
						tooltip = { PlainTooltip { Text(uninstallSelectedDesc) } },
						state = rememberTooltipState()
					) {
						IconButton(
							onClick = onUninstallSelected,
							modifier = Modifier.minimumInteractiveComponentSize()
						) {
							Icon(
								imageVector = Icons.Filled.Delete,
								contentDescription = uninstallSelectedDesc,
								tint = MaterialTheme.colorScheme.error
							)
						}
					}
				}
				if (onInstallSelected != null) {
					Button(
						onClick = onInstallSelected,
						shape = CircleShape,
						contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
						modifier = Modifier.padding(end = 6.dp)
					) {
						Icon(
							painter = painterResource(R.drawable.ic_install),
							contentDescription = null,
							modifier = Modifier.size(16.dp)
						)
						Spacer(Modifier.width(5.dp))
						Text(
							text = stringResource(R.string.updates_install_selected, selectedCount),
							style = MaterialTheme.typography.labelMedium,
							fontWeight = FontWeight.Bold,
							maxLines = 1
						)
					}
				}
			},
			windowInsets = WindowInsets(0)
		)
		return
	}

	TopAppBar(
		title = {
			Row(
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(8.dp)
			) {
				Text(
					text = stringResource(R.string.tab_updates),
					style = MaterialTheme.typography.headlineMedium,
					fontWeight = FontWeight.Bold,
					maxLines = 1,
					softWrap = false,
					overflow = TextOverflow.Ellipsis,
					modifier = Modifier
						.weight(1f, fill = false)
						.semantics { heading() }
				)
				if (updatesCount != null && updatesCount > 0) {
					Surface(
						shape = CircleShape,
						color = MaterialTheme.colorScheme.primaryContainer
					) {
						Text(
							text = updatesCount.toString(),
							modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
							style = MaterialTheme.typography.labelMedium,
							fontWeight = FontWeight.SemiBold,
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
		actions = {
			if (onToggleSearch != null) {
				IconButton(onClick = onToggleSearch) {
					Icon(
						imageVector = if (searchExpanded) Icons.Filled.Clear else Icons.Filled.Search,
						contentDescription = stringResource(
							if (searchExpanded) R.string.a11y_close_search else R.string.updates_search_placeholder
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
							contentDescription = stringResource(R.string.updates_sort_action),
							tint = if (sortOrder != UpdatesSortOrder.NAME_ASC) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
						)
					}
					DropdownMenu(
						expanded = sortMenuExpanded,
						onDismissRequest = { sortMenuExpanded = false },
						shape = RoundedCornerShape(18.dp),
						containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
					) {
						listOf(
							UpdatesSortOrder.NAME_ASC to R.string.updates_sort_name,
							UpdatesSortOrder.NAME_DESC to R.string.updates_sort_name_desc,
							UpdatesSortOrder.SOURCE to R.string.updates_sort_source,
							UpdatesSortOrder.RELEASE_DATE to R.string.updates_sort_release_date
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
			IconButton(onClick = { viewModel.refresh() }) {
				RefreshIcon(stringResource(R.string.refresh_updates))
			}
		},
		windowInsets = WindowInsets(0),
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
					imageVector = Icons.Rounded.Update,
					contentDescription = null,
					tint = MaterialTheme.colorScheme.primary,
					modifier = Modifier.size(20.dp)
				)
			}
		}
	)
}

@Composable
fun UpdatesScreenLoading(
	viewModel: UpdatesViewModel,
	onOpenHistory: (() -> Unit)? = null
) = Column(Modifier.fillMaxSize()) {
	val view = LocalView.current
	val initialSource = when {
		viewModel.isUseApkMirrorEnabled() -> stringResource(R.string.source_apkmirror)
		viewModel.isUsePlayEnabled() -> stringResource(R.string.source_play)
		else -> null
	}
	DisposableEffect(Unit) {
		view.keepScreenOn = true
		onDispose { view.keepScreenOn = false }
	}
	UpdatesTopBar(viewModel = viewModel, onOpenHistory = onOpenHistory)
	UpdateCheckProgressBar(activeSourceName = initialSource)
	UpdatesLoadingList(Modifier.weight(1f))
}

@Composable
fun UpdatesScreenError(
	viewModel: UpdatesViewModel,
	onOpenHistory: (() -> Unit)? = null
) = Column(Modifier.fillMaxSize()) {
	val handler = com.apkup.ui.component.rememberCustomTabUriHandler()
	val errorTitle = stringResource(R.string.updates_error_title)
	val errorMessage = stringResource(R.string.updates_error_message)
	StatusAnnouncementRegion(
		announcement = "$errorTitle. $errorMessage",
		mode = LiveRegionMode.Assertive
	)
	UpdatesTopBar(viewModel = viewModel, onOpenHistory = onOpenHistory)
	UpdatesMessage(
		title = errorTitle,
		message = errorMessage,
		icon = Icons.Filled.Info,
		actionLabel = stringResource(R.string.error_banner_wiki_help),
		onAction = { handler.openSafeHttpsUri(resolveWikiUrlForSourceError(null)) },
		modifier = Modifier.weight(1f)
	)
}

@Composable
fun UpdatesScreenSuccess(
	viewModel: UpdatesViewModel,
	appsViewModel: AppsViewModel = koinViewModel(),
	settingsViewModel: SettingsViewModel = koinViewModel(),
	updates: List<AppUpdate>,
	hasSourceErrors: Boolean = false,
	isChecking: Boolean = false,
	checkedApps: Int? = null,
	totalApps: Int? = null,
	activeSourceName: String? = null,
	sourceErrors: Map<String, String> = emptyMap(),
	lastCheckedAtMillis: Long? = null,
	onOpenHistory: (() -> Unit)? = null,
	onOpenSettings: () -> Unit = {}
) {
	val snackBar: com.apkup.util.SnackBar = koinInject()
	val snackScope = rememberCoroutineScope()
	val copiedDetailsMsg = stringResource(R.string.install_failure_copied_snack)
	val openSettingsFailedMsg = stringResource(R.string.permission_open_settings_failed)
	val notifBlockedSnackMsg = stringResource(R.string.notification_permission_blocked_updates_snack)
	val openSettingsActionLabel = stringResource(R.string.notification_permission_open_settings)
	val trackedFailures by viewModel.failedUpdatesFlow.collectAsStateWithLifecycle()
	val failedUpdates = remember(trackedFailures) { trackedFailures.mapValues { it.value.failure } }
	val currentFailedUpdates by androidx.compose.runtime.rememberUpdatedState(failedUpdates)
	val hasRetryableFailures = remember(trackedFailures) { trackedFailures.values.any { it.retryableInBatch } }
	var jumpToErrorTick by remember { mutableIntStateOf(0) }
	var jumpTargetPackage by remember { mutableStateOf<String?>(null) }
	var highlightedFailurePackage by remember { mutableStateOf<String?>(null) }
	var showFailureSheet by remember { mutableStateOf(false) }
	var focusedFailureKey by remember { mutableStateOf<String?>(null) }
	val pendingOpenFailureDetails by viewModel.pendingOpenFailureDetailsRequest.collectAsStateWithLifecycle()
	val hasCompletedOnboarding by viewModel.hasCompletedOnboardingFlow.collectAsStateWithLifecycle()
	val unavailableDetailsMsg = stringResource(R.string.install_failure_details_unavailable)
	val resources = androidx.compose.ui.platform.LocalResources.current
	LaunchedEffect(trackedFailures.isEmpty()) {
		if (trackedFailures.isEmpty()) {
			showFailureSheet = false
			focusedFailureKey = null
		}
	}
	LaunchedEffect(pendingOpenFailureDetails, hasCompletedOnboarding) {
		val request = pendingOpenFailureDetails ?: return@LaunchedEffect
		if (!hasCompletedOnboarding) return@LaunchedEffect
		when (val outcome = com.apkup.data.ui.resolveOpenFailureDetailsOutcome(request, currentFailedUpdates)) {
			is com.apkup.data.ui.OpenFailureDetailsOutcome.OpenTarget -> {
				focusedFailureKey = outcome.failure.stableKey
				if (outcome.failure.packageName.isNotBlank()) {
					jumpTargetPackage = outcome.failure.packageName
					highlightedFailurePackage = outcome.failure.packageName
					jumpToErrorTick++
				}
				showFailureSheet = true
			}
			com.apkup.data.ui.OpenFailureDetailsOutcome.OpenAll -> {
				focusedFailureKey = null
				showFailureSheet = true
			}
			is com.apkup.data.ui.OpenFailureDetailsOutcome.MissingRequestedFailure -> {
				val message = if (outcome.packageName.isNotBlank()) {
					resources.getString(
						R.string.install_failure_details_unavailable_for_package,
						outcome.packageName
					)
				} else {
					unavailableDetailsMsg
				}
				snackScope.launch {
					snackBar.emit(
						com.apkup.data.snack.TextSnack(
							message = message,
							visualType = com.apkup.data.snack.SnackVisualType.INFO
						)
					)
				}
			}
		}
		viewModel.consumePendingOpenFailureDetailsRequest(request)
	}
	var previousIsChecking by remember { mutableStateOf(isChecking) }
	LaunchedEffect(isChecking) {
		val startedChecking = !previousIsChecking && isChecking
		previousIsChecking = isChecking
		if (startedChecking && pendingOpenFailureDetails == null) {
			highlightedFailurePackage = null
			focusedFailureKey = null
			showFailureSheet = false
		}
	}
	val isReducedMotionHighlight = ApkUpTheme.isReducedMotion
	LaunchedEffect(highlightedFailurePackage, jumpToErrorTick) {
		if (highlightedFailurePackage != null) {
			delay(if (isReducedMotionHighlight) 1200L else 1800L)
			highlightedFailurePackage = null
		}
	}

	val context = LocalContext.current
	val handler = com.apkup.ui.component.rememberCustomTabUriHandler()
	val isAccessibleUi = ApkUpTheme.isAccessibleUi
	val view = LocalView.current
	DisposableEffect(isChecking) {
		view.keepScreenOn = isChecking
		onDispose { view.keepScreenOn = false }
	}

	val notificationCoordinator = com.apkup.ui.component.rememberNotificationPermissionCoordinator(
		onPermanentlyDenied = { openSettings ->
			if (com.apkup.ui.component.NotificationPermissionSessionState.tryConsumeUpdatesBlockedSnack()) {
				snackScope.launch {
					snackBar.emit(
						TextSnack(
							message = notifBlockedSnackMsg,
							actionLabel = openSettingsActionLabel,
							duration = androidx.compose.material3.SnackbarDuration.Long,
							visualType = SnackVisualType.WARNING,
							onAction = { openSettings() }
						)
					)
				}
			}
		},
		onSettingsLaunchFailed = {
			snackScope.launch {
				snackBar.emit(TextSnack(openSettingsFailedMsg, visualType = SnackVisualType.ERROR))
			}
		}
	)
	val requestNotificationPermissionIfNeeded: () -> Unit = remember(notificationCoordinator) {
		{ notificationCoordinator.requestPermission() }
	}

	val activeTasksMap by viewModel.activeTasksFlow.collectAsStateWithLifecycle()
	val completedTasks by viewModel.completedTasksFlow.collectAsStateWithLifecycle()
	val batchProgress by viewModel.batchProgressFlow.collectAsStateWithLifecycle()
	val readyUpdateIds by viewModel.readyUpdateIds.collectAsStateWithLifecycle()
	val activeTasks = remember(activeTasksMap) { activeTasksMap.values.toList() }
	var showQueueSheet by rememberSaveable { mutableStateOf(false) }
	val showMobileDataDialog by viewModel.showMobileDataDialog.collectAsStateWithLifecycle()
	val showBatteryPromptDialog by viewModel.showBatteryPromptDialog.collectAsStateWithLifecycle()
	val batchSafetyWarning by viewModel.batchSafetyWarning.collectAsStateWithLifecycle()
	val playIntegrityGuardPrompt by viewModel.playIntegrityGuardPrompt.collectAsStateWithLifecycle()

	var selectedSourceFilter by rememberSaveable { mutableStateOf<String?>(null) }
	var searchExpanded by rememberSaveable { mutableStateOf(false) }
	var searchQuery by rememberSaveable { mutableStateOf("") }
	var sortOrder by rememberSaveable {
		mutableStateOf(
			runCatching { UpdatesSortOrder.valueOf(viewModel.getUpdatesSortOrder()) }
				.getOrDefault(UpdatesSortOrder.NAME_ASC)
		)
	}

	val sourceCounts = remember(updates) {
		val map = linkedMapOf<Source, Int>()
		for (update in updates) {
			val allSources = (listOf(update.source) + update.alternativeUpdates.map { it.source }).distinctBy { it.name }
			for (src in allSources) {
				map[src] = (map[src] ?: 0) + 1
			}
		}
		map
	}

	LaunchedEffect(updates) {
		if (selectedSourceFilter != null && sourceCounts.none { it.key.name == selectedSourceFilter }) {
			selectedSourceFilter = null
		}
	}

	val displayedUpdates = remember(updates, selectedSourceFilter, searchQuery, sortOrder) {
		filterAndSortUpdates(
			updates = updates,
			selectedSourceFilter = selectedSourceFilter,
			searchQuery = searchQuery,
			sortOrder = sortOrder
		)
	}

	val activeSources = viewModel.getActiveSourceNames()
	val fdroidRepoNames = viewModel.getEnabledFDroidRepoNames().toSet()
	val localeLanguage = LocalConfiguration.current.locales[0]?.language.orEmpty()
	val isGerman = localeLanguage.startsWith("de", ignoreCase = true)
	val directMirror = viewModel.isDirectApkMirrorEnabled()
	val hasInstallable = displayedUpdates.any {
		it.isDirectInstallable(directMirror) || it.alternativeUpdates.any { alt -> alt.isDirectInstallable(directMirror) }
	}

	val historyEntries by viewModel.updateHistoryFlow.collectAsStateWithLifecycle()
	var pendingWatchedApkMirrorConfirm by remember {
		mutableStateOf<Pair<List<AppUpdate>, () -> Unit>?>(null)
	}

	val customTabHandler = com.apkup.ui.component.rememberCustomTabUriHandler()

	val requestInstallSingle: (AppUpdate) -> Unit = { target ->
		val execute = {
			requestNotificationPermissionIfNeeded()
			viewModel.install(target, customTabHandler)
		}
		if (target.isWatchedApp() && target.source == ApkMirrorSource) {
			pendingWatchedApkMirrorConfirm = listOf(target) to execute
		} else {
			execute()
		}
	}

	val requestSaveApkSingle: (AppUpdate) -> Unit = { target ->
		val execute = {
			viewModel.saveApk(target, customTabHandler)
		}
		if (target.isWatchedApp() && target.source == ApkMirrorSource) {
			pendingWatchedApkMirrorConfirm = listOf(target) to execute
		} else {
			execute()
		}
	}

	var selectedUpdateIds by rememberSaveable(
		stateSaver = listSaver(
			save = { it.toList() },
			restore = { it.toSet() }
		)
	) { mutableStateOf(emptySet<Int>()) }

	val selectableUpdates = remember(displayedUpdates, activeTasksMap) {
		displayedUpdates.filter { update ->
			val liveTask = activeTasksMap[update.id]
				?: activeTasksMap.values.firstOrNull { it.packageName == update.packageName }
			val effInstalling = liveTask?.let { it.isInstalling || !it.isQueued } ?: update.isInstalling
			val effQueued = liveTask?.isQueued ?: update.isQueued
			!effInstalling && !effQueued
		}
	}
	val selectableIds = remember(selectableUpdates) { selectableUpdates.map { it.id }.toSet() }

	LaunchedEffect(selectableIds) {
		if (selectedUpdateIds.isNotEmpty()) {
			val filtered = selectedUpdateIds.intersect(selectableIds)
			if (filtered != selectedUpdateIds) {
				selectedUpdateIds = filtered
			}
		}
	}

	val isSelectionMode = selectedUpdateIds.isNotEmpty()
	val allSelectableSelected = selectableIds.isNotEmpty() && selectableIds.all { it in selectedUpdateIds }
	val selectedUpdates = remember(displayedUpdates, selectedUpdateIds) {
		displayedUpdates.filter { it.id in selectedUpdateIds }
	}

	BackHandler(enabled = isSelectionMode) {
		selectedUpdateIds = emptySet()
	}

	BackHandler(enabled = !isSelectionMode && (searchExpanded || searchQuery.isNotBlank())) {
		searchQuery = ""
		searchExpanded = false
	}

	val toggleSelection: (Int) -> Unit = { updateId ->
		if (updateId in selectableIds) {
			selectedUpdateIds = if (updateId in selectedUpdateIds) {
				selectedUpdateIds - updateId
			} else {
				selectedUpdateIds + updateId
			}
		}
	}

	val collapsibleHeaderState = rememberCollapsibleHeaderState(
		pinned = isAccessibleUi ||
			isSelectionMode ||
			searchExpanded ||
			searchQuery.isNotBlank() ||
			activeTasks.isNotEmpty() ||
			isChecking ||
			displayedUpdates.isEmpty()
	)

	Box(
		modifier = Modifier
			.fillMaxSize()
			.background(MaterialTheme.colorScheme.background)
	) {
	Column(modifier = Modifier.fillMaxSize()) {
	val installSelectedAction: () -> Unit = {
		val toInstall = selectedUpdates
		val (directQueue, _) = partitionInstallQueueCandidates(toInstall, directMirror)
		val riskyWatched = directQueue.filter { it.isWatchedApp() && it.source == ApkMirrorSource }
		val execute: () -> Unit = {
			requestNotificationPermissionIfNeeded()
			selectedUpdateIds = emptySet()
			viewModel.installSelected(toInstall)
		}
		if (riskyWatched.isNotEmpty()) {
			pendingWatchedApkMirrorConfirm = riskyWatched to execute
		} else {
			execute()
		}
	}

	var pendingUninstallQueue by remember { mutableStateOf<List<String>>(emptyList()) }
	lateinit var launchNextUninstall: (List<String>) -> Unit
	val batchUninstallLauncher = rememberLauncherForActivityResult(
		contract = ActivityResultContracts.StartActivityForResult()
	) {
		val remaining = pendingUninstallQueue
		if (remaining.isNotEmpty()) {
			launchNextUninstall(remaining)
		}
	}
	launchNextUninstall = { queue ->
		var launched = false
		var rest = queue
		while (rest.isNotEmpty() && !launched) {
			val nextPkg = rest.first()
			rest = rest.drop(1)
			val intent = if (context.canUninstallPackage(nextPkg)) {
				buildUninstallIntent(nextPkg, newTask = false)
			} else null
			if (intent != null) {
				pendingUninstallQueue = rest
				launched = runCatching {
					batchUninstallLauncher.launch(intent)
					true
				}.getOrDefault(false)
			}
		}
		if (!launched) {
			pendingUninstallQueue = emptyList()
		}
	}

	val uninstallableSelectedPackages = remember(selectedUpdates) {
		selectedUpdates
			.asSequence()
			.filter { !it.isWatchedApp() && it.installOrigin != InstallOrigin.SYSTEM && it.canUninstall }
			.map { it.packageName }
			.distinct()
			.toList()
	}

	val uninstallSelectedAction: () -> Unit = {
		val queue = uninstallableSelectedPackages
		selectedUpdateIds = emptySet()
		if (queue.isNotEmpty()) {
			launchNextUninstall(queue)
		}
	}

	UpdatesTopBar(
		viewModel = viewModel,
		updatesCount = displayedUpdates.size,
		hasInstallableUpdates = hasInstallable,
		onOpenHistory = onOpenHistory,
		selectedCount = selectedUpdateIds.size,
		allSelectableSelected = allSelectableSelected,
		onClearSelection = { selectedUpdateIds = emptySet() },
		onToggleSelectAll = {
			selectedUpdateIds = if (allSelectableSelected) emptySet() else selectableIds
		},
		onInstallSelected = if (isSelectionMode) installSelectedAction else null,
		uninstallableSelectedCount = uninstallableSelectedPackages.size,
		onUninstallSelected = if (isSelectionMode && uninstallableSelectedPackages.isNotEmpty()) uninstallSelectedAction else null,
		searchExpanded = searchExpanded,
		onToggleSearch = if (updates.isNotEmpty()) {
			{
				if (searchExpanded) {
					searchQuery = ""
					searchExpanded = false
				} else {
					searchExpanded = true
				}
			}
		} else null,
		sortOrder = sortOrder,
		onSortOrderChange = if (updates.isNotEmpty()) {
			{ newOrder ->
				sortOrder = newOrder
				viewModel.setUpdatesSortOrder(newOrder.name)
			}
		} else null
	)

	AnimatedVisibility(
		visible = !isSelectionMode && (searchExpanded || searchQuery.isNotBlank()),
		enter = if (ApkUpTheme.isReducedMotion) androidx.compose.animation.EnterTransition.None else expandVertically() + fadeIn(),
		exit = if (ApkUpTheme.isReducedMotion) androidx.compose.animation.ExitTransition.None else shrinkVertically() + fadeOut()
	) {
		DockedUpdatesSearchBar(
			query = searchQuery,
			onQueryChange = { searchQuery = it },
			onClear = {
				if (searchQuery.isNotBlank()) {
					searchQuery = ""
				} else {
					searchExpanded = false
				}
			}
		)
	}

	CollapsibleScrollHeader(state = collapsibleHeaderState) {
		Column(modifier = Modifier.fillMaxWidth()) {
			val updatesStatusSummary = stringResource(
				R.string.a11y_updates_status_summary,
				displayedUpdates.size,
				sourceCounts.size
			)
			val selectionStatusSummary = if (isSelectionMode) {
				stringResource(R.string.updates_selected_count, selectedUpdateIds.size)
			} else {
				null
			}
			StatusAnnouncementRegion(
				announcement = when {
					selectionStatusSummary != null -> selectionStatusSummary
					!isChecking -> updatesStatusSummary
					else -> null
				},
				mode = LiveRegionMode.Polite
			)
			if (isAccessibleUi && !isSelectionMode) {
				Surface(
					modifier = Modifier
						.fillMaxWidth()
						.padding(horizontal = 12.dp, vertical = 4.dp),
					shape = RoundedCornerShape(14.dp),
					color = MaterialTheme.colorScheme.surfaceContainer,
					border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outlineVariant)
				) {
					Text(
						text = updatesStatusSummary,
						style = MaterialTheme.typography.bodyMedium,
						fontWeight = FontWeight.SemiBold,
						color = MaterialTheme.colorScheme.onSurface,
						modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
					)
				}
			}
			if ((updates.isNotEmpty() && !isChecking && !isSelectionMode) || activeTasks.isNotEmpty()) {
				UpdatesHeroBanner(
					updatesCount = displayedUpdates.size,
					hasInstallable = hasInstallable,
					activeTasks = activeTasks,
					completedCount = completedTasks.size,
					batchProgress = batchProgress,
					selectedCount = selectedUpdateIds.size,
					onInstallAll = {
						val (directQueue, _) = partitionInstallQueueCandidates(displayedUpdates, directMirror)
						val riskyWatched = directQueue.filter { it.isWatchedApp() && it.source == ApkMirrorSource }
						val execute: () -> Unit = {
							requestNotificationPermissionIfNeeded()
							viewModel.installAll(displayedUpdates)
						}
						if (riskyWatched.isNotEmpty()) {
							pendingWatchedApkMirrorConfirm = riskyWatched to execute
						} else {
							execute()
						}
					},
					onInstallSelected = installSelectedAction,
					onOpenQueue = { showQueueSheet = true },
					onOpenHistory = onOpenHistory,
					onSelectAll = {
						selectedUpdateIds = displayedUpdates
							.filter { it.name.isNotBlank() || it.packageName.isNotBlank() }
							.map { it.id }
							.toSet()
					}
				)
			}

			AnimatedVisibility(
				visible = trackedFailures.isNotEmpty() && activeTasks.isEmpty(),
				enter = if (ApkUpTheme.isReducedMotion) androidx.compose.animation.EnterTransition.None else fadeIn() + expandVertically(),
				exit = if (ApkUpTheme.isReducedMotion) androidx.compose.animation.ExitTransition.None else fadeOut() + shrinkVertically()
			) {
				val failedHighContrast = ApkUpTheme.isHighContrast
				ApkUpActionSurface(
					onClick = { showFailureSheet = true },
					modifier = Modifier
						.fillMaxWidth()
						.padding(horizontal = 16.dp, vertical = 6.dp)
						.semantics { liveRegion = LiveRegionMode.Polite },
					shape = RoundedCornerShape(20.dp),
					color = MaterialTheme.colorScheme.errorContainer,
					border = BorderStroke(
						if (failedHighContrast) 1.5.dp else 1.dp,
						if (failedHighContrast) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.error.copy(alpha = 0.25f)
					)
				) {
					Row(
						modifier = Modifier
							.fillMaxWidth()
							.padding(horizontal = 14.dp, vertical = 10.dp),
						verticalAlignment = Alignment.CenterVertically,
						horizontalArrangement = Arrangement.spacedBy(10.dp)
					) {
						Icon(
							imageVector = Icons.Filled.Warning,
							contentDescription = null,
							tint = MaterialTheme.colorScheme.onErrorContainer,
							modifier = Modifier.size(20.dp)
						)
						Column(
							modifier = Modifier.weight(1f),
							verticalArrangement = Arrangement.spacedBy(2.dp)
						) {
							Text(
								text = stringResource(R.string.batch_retry_failed_banner, trackedFailures.size),
								style = MaterialTheme.typography.bodyMedium,
								fontWeight = FontWeight.SemiBold,
								color = MaterialTheme.colorScheme.onErrorContainer
							)
							if (!hasRetryableFailures) {
								Text(
									text = stringResource(R.string.batch_failed_permanent_only_hint),
									style = MaterialTheme.typography.bodySmall,
									color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f)
								)
							}
						}
						if (hasRetryableFailures) {
							FilledTonalButton(
								onClick = { viewModel.retryFailedBatchUpdates() },
								shape = CircleShape,
								contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
								modifier = Modifier.heightIn(min = 48.dp)
							) {
								Text(
									text = stringResource(R.string.batch_retry_failed_short),
									style = MaterialTheme.typography.labelLarge,
									fontWeight = FontWeight.SemiBold
								)
							}
						} else {
							FilledTonalButton(
								onClick = { showFailureSheet = true },
								shape = CircleShape,
								contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
								modifier = Modifier.heightIn(min = 48.dp)
							) {
								Text(
									text = stringResource(R.string.batch_failed_details_action),
									style = MaterialTheme.typography.labelLarge,
									fontWeight = FontWeight.SemiBold
								)
							}
						}
						IconButton(
							onClick = { viewModel.dismissAllFailures() },
							modifier = Modifier.size(48.dp)
						) {
							Icon(
								imageVector = Icons.Filled.Close,
								contentDescription = stringResource(R.string.action_cancel),
								tint = MaterialTheme.colorScheme.onErrorContainer,
								modifier = Modifier.size(18.dp)
							)
						}
					}
				}
			}

			if (updates.isNotEmpty() && sourceCounts.isNotEmpty()) {
				UpdatesSourceFilterRow(
					totalCount = updates.size,
					sourceCounts = sourceCounts,
					selectedSource = selectedSourceFilter,
					onSelectSource = { selectedSourceFilter = it }
				)
			}

			if (isChecking) {
				UpdateCheckProgressBar(checkedApps, totalApps, activeSourceName, activeSources, sourceCounts, sourceErrors)
			} else if (updates.isEmpty() && ((lastCheckedAtMillis != null && lastCheckedAtMillis > 0L) || historyEntries.isNotEmpty())) {
				LastCheckedStatusBanner(
					lastCheckedAtMillis = lastCheckedAtMillis,
					historyCount = historyEntries.size,
					onOpenHistory = onOpenHistory
				)
			}

			val sourceErrorAnnouncement = if (hasSourceErrors && updates.isNotEmpty()) {
				formatSourceErrorBanner(
					sourceErrors = sourceErrors,
					activeSources = activeSources,
					isGerman = isGerman,
					fdroidRepoNames = fdroidRepoNames
				)
			} else {
				null
			}
			StatusAnnouncementRegion(
				announcement = sourceErrorAnnouncement,
				mode = LiveRegionMode.Polite
			)

			if (hasSourceErrors && updates.isNotEmpty()) {
		val errorEntries = remember(sourceErrors) { sourceErrors.entries.toList() }
		if (errorEntries.size <= 1) {
			val singleEntry = errorEntries.firstOrNull()
			val wikiUrl = resolveWikiUrlForSourceError(singleEntry?.key, singleEntry?.value)
			val bannerText = formatSourceErrorBanner(
				sourceErrors = sourceErrors,
				activeSources = activeSources,
				isGerman = isGerman,
				fdroidRepoNames = fdroidRepoNames
			)
			ApkUpActionSurface(
				onClick = { handler.openSafeHttpsUri(wikiUrl) },
				color = MaterialTheme.colorScheme.errorContainer,
				shape = RoundedCornerShape(24.dp),
				modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
			) {
				Row(
					modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(10.dp)
				) {
					Icon(
						imageVector = Icons.Filled.Info,
						contentDescription = null,
						tint = MaterialTheme.colorScheme.onErrorContainer,
						modifier = Modifier.size(20.dp)
					)
					Text(
						text = bannerText,
						color = MaterialTheme.colorScheme.onErrorContainer,
						style = MaterialTheme.typography.labelMedium,
						modifier = Modifier.weight(1f)
					)
					Surface(
						shape = CircleShape,
						color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.14f)
					) {
						Text(
							text = stringResource(R.string.error_banner_wiki_help),
							style = MaterialTheme.typography.labelSmall,
							fontWeight = FontWeight.SemiBold,
							color = MaterialTheme.colorScheme.onErrorContainer,
							modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
						)
					}
				}
			}
		} else {
			val pagerState = rememberPagerState(pageCount = { errorEntries.size })
			val errorPagerScope = rememberCoroutineScope()
			val isReducedMotion = ApkUpTheme.isReducedMotion
			val prevErrorLabel = stringResource(R.string.a11y_error_banner_previous)
			val nextErrorLabel = stringResource(R.string.a11y_error_banner_next)
			val navigateErrorPage: (Int) -> Unit = { delta ->
				resolveErrorBannerTargetPage(
					currentPage = pagerState.currentPage,
					delta = delta,
					pageCount = errorEntries.size
				)?.let { targetPage ->
					errorPagerScope.launch {
						if (isReducedMotion) {
							pagerState.scrollToPage(targetPage)
						} else {
							pagerState.animateScrollToPage(targetPage)
						}
					}
				}
			}
			HorizontalPager(
				state = pagerState,
				modifier = Modifier
					.fillMaxWidth()
					.semantics {
						val actions = buildList {
							if (pagerState.currentPage > 0) {
								add(
									CustomAccessibilityAction(prevErrorLabel) {
										navigateErrorPage(-1)
										true
									}
								)
							}
							if (pagerState.currentPage < errorEntries.lastIndex) {
								add(
									CustomAccessibilityAction(nextErrorLabel) {
										navigateErrorPage(1)
										true
									}
								)
							}
						}
						if (actions.isNotEmpty()) {
							customActions = actions
						}
					}
			) { page ->
				val entry = errorEntries[page]
				val wikiUrl = resolveWikiUrlForSourceError(entry.key, entry.value)
				val singleBannerText = formatSourceErrorBanner(
					sourceErrors = mapOf(entry.key to entry.value),
					activeSources = activeSources,
					isGerman = isGerman,
					fdroidRepoNames = fdroidRepoNames
				)
				val canGoPrevious = page > 0
				val canGoNext = page < errorEntries.lastIndex
				ApkUpActionSurface(
					onClick = { handler.openSafeHttpsUri(wikiUrl) },
					color = MaterialTheme.colorScheme.errorContainer,
					shape = RoundedCornerShape(24.dp),
					modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
				) {
					Column(
						modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
						verticalArrangement = Arrangement.spacedBy(6.dp)
					) {
						Row(
							modifier = Modifier.fillMaxWidth(),
							verticalAlignment = Alignment.CenterVertically,
							horizontalArrangement = Arrangement.spacedBy(10.dp)
						) {
							Icon(
								imageVector = Icons.Filled.Info,
								contentDescription = null,
								tint = MaterialTheme.colorScheme.onErrorContainer,
								modifier = Modifier.size(20.dp)
							)
							Text(
								text = singleBannerText,
								color = MaterialTheme.colorScheme.onErrorContainer,
								style = MaterialTheme.typography.labelMedium,
								modifier = Modifier.weight(1f)
							)
						}
						Row(
							modifier = Modifier.fillMaxWidth(),
							verticalAlignment = Alignment.CenterVertically,
							horizontalArrangement = Arrangement.SpaceBetween
						) {
							Row(
								verticalAlignment = Alignment.CenterVertically,
								horizontalArrangement = Arrangement.spacedBy(2.dp)
							) {
								IconButton(
									onClick = { navigateErrorPage(-1) },
									enabled = canGoPrevious,
									modifier = Modifier.minimumInteractiveComponentSize()
								) {
									Icon(
										imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
										contentDescription = prevErrorLabel,
										tint = if (canGoPrevious) {
											MaterialTheme.colorScheme.onErrorContainer
										} else {
											MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.38f)
										}
									)
								}
								Surface(
									shape = CircleShape,
									color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.14f)
								) {
									Text(
										text = "${page + 1}/${errorEntries.size}",
										style = MaterialTheme.typography.labelSmall,
										fontWeight = FontWeight.SemiBold,
										color = MaterialTheme.colorScheme.onErrorContainer,
										modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
									)
								}
								IconButton(
									onClick = { navigateErrorPage(1) },
									enabled = canGoNext,
									modifier = Modifier.minimumInteractiveComponentSize()
								) {
									Icon(
										imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
										contentDescription = nextErrorLabel,
										tint = if (canGoNext) {
											MaterialTheme.colorScheme.onErrorContainer
										} else {
											MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.38f)
										}
									)
								}
							}
							Surface(
								shape = CircleShape,
								color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.14f)
							) {
								Text(
									text = stringResource(R.string.error_banner_wiki_help),
									style = MaterialTheme.typography.labelSmall,
									fontWeight = FontWeight.SemiBold,
									color = MaterialTheme.colorScheme.onErrorContainer,
									modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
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

	when {
		isChecking && updates.isEmpty() -> UpdatesLoadingList(Modifier.weight(1f))
		hasSourceErrors && updates.isEmpty() -> {
			val partialEmptyTitle = stringResource(R.string.updates_partial_empty_title)
			val partialEmptyMessage = formatPartialEmptyMessage(
				sourceErrors = sourceErrors,
				activeSources = activeSources,
				isGerman = isGerman,
				fdroidRepoNames = fdroidRepoNames
			)
			StatusAnnouncementRegion(
				announcement = "$partialEmptyTitle. $partialEmptyMessage",
				mode = LiveRegionMode.Assertive
			)
			UpdatesMessage(
				title = partialEmptyTitle,
				message = partialEmptyMessage,
				icon = Icons.Filled.Info,
				actionLabel = stringResource(R.string.error_banner_wiki_help),
				onAction = {
					val firstEntry = sourceErrors.entries.firstOrNull()
					handler.openSafeHttpsUri(resolveWikiUrlForSourceError(firstEntry?.key, firstEntry?.value))
				},
				modifier = Modifier.weight(1f)
			)
		}
		updates.isEmpty() -> GrandFestivalEmptyState(
			title = stringResource(R.string.updates_empty_title),
			message = stringResource(R.string.updates_empty_message),
			onRefresh = { viewModel.refresh() },
			modifier = Modifier.weight(1f)
		)
		displayedUpdates.isEmpty() -> {
			val hasFilterOrSearch = selectedSourceFilter != null || searchQuery.isNotBlank()
			UpdatesMessage(
				title = stringResource(
					if (searchQuery.isNotBlank()) R.string.updates_search_empty_title else R.string.updates_empty_title
				),
				message = stringResource(
					if (searchQuery.isNotBlank()) R.string.updates_search_empty_message else R.string.updates_empty_source_filter_message
				),
				actionLabel = if (hasFilterOrSearch) stringResource(R.string.apps_filter_reset_action) else null,
				onAction = if (hasFilterOrSearch) {
					{
						searchQuery = ""
						searchExpanded = false
						selectedSourceFilter = null
					}
				} else null,
				modifier = Modifier.weight(1f)
			)
		}
		else -> {
			UpdatesPullToRefreshBox(
				isChecking = isChecking,
				onRefresh = { viewModel.refresh() },
				modifier = Modifier.weight(1f)
			) {
				UpdatesList(
					viewModel = viewModel,
					appsViewModel = appsViewModel,
					settingsViewModel = settingsViewModel,
					updates = displayedUpdates,
					scrollResetKey = Triple(sortOrder, selectedSourceFilter, searchQuery.trim()),
					activeTasksMap = activeTasksMap,
					readyUpdateIds = readyUpdateIds,
					failedUpdates = failedUpdates,
					highlightedFailurePackage = highlightedFailurePackage,
					jumpTargetPackage = jumpTargetPackage,
					jumpToErrorTick = jumpToErrorTick,
					extraBottomPadding = 0.dp,
					handler = handler,
					modifier = Modifier
						.fillMaxSize()
						.nestedScroll(collapsibleHeaderState.nestedScrollConnection),
					onRequestInstall = requestInstallSingle,
					onRequestSaveApk = requestSaveApkSingle,
					isSelectionMode = isSelectionMode,
					selectedUpdateIds = selectedUpdateIds,
					onToggleSelection = toggleSelection
				)
			}
		}
	}
	}

	val hasAnyFailedItem = failedUpdates.isNotEmpty()
	val isReducedMotionDock = ApkUpTheme.isReducedMotion
	val floatingErrorPillText = if (hasAnyFailedItem && !isSelectionMode) {
		if (failedUpdates.size <= 1) {
			stringResource(R.string.updates_jump_to_error)
		} else {
			stringResource(R.string.updates_jump_to_error_count, failedUpdates.size)
		}
	} else {
		null
	}
	StatusAnnouncementRegion(
		announcement = floatingErrorPillText,
		mode = LiveRegionMode.Polite
	)

	AnimatedVisibility(
		visible = hasAnyFailedItem && !isSelectionMode,
		enter = if (isReducedMotionDock) fadeIn(tween(80)) else slideInVertically { it } + fadeIn(),
		exit = if (isReducedMotionDock) fadeOut(tween(80)) else slideOutVertically { it } + fadeOut(),
		modifier = Modifier
			.align(Alignment.BottomCenter)
			.navigationBarsPadding()
			.padding(bottom = 96.dp)
	) {
		ApkUpActionSurface(
			onClick = {
				when (val action = resolveJumpToErrorAction(failedUpdates, displayedUpdates)) {
					is JumpToErrorAction.ScrollAndOpenSingle -> {
						jumpTargetPackage = action.update.packageName
						highlightedFailurePackage = action.update.packageName
						jumpToErrorTick++
						showFailureSheet = true
					}
					is JumpToErrorAction.OpenFailureSheet -> {
						showFailureSheet = true
					}
					JumpToErrorAction.None -> Unit
				}
			},
			shape = CircleShape,
			color = MaterialTheme.colorScheme.errorContainer,
			contentColor = MaterialTheme.colorScheme.onErrorContainer,
			tonalElevation = 4.dp,
			shadowElevation = 6.dp,
			border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
			modifier = Modifier.heightIn(min = 48.dp)
		) {
			Row(
				modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(6.dp)
			) {
				Icon(
					imageVector = Icons.Filled.Warning,
					contentDescription = null,
					modifier = Modifier.size(16.dp)
				)
				Text(
					text = if (failedUpdates.size <= 1) {
						stringResource(R.string.updates_jump_to_error)
					} else {
						stringResource(R.string.updates_jump_to_error_count, failedUpdates.size)
					},
					style = MaterialTheme.typography.labelLarge,
					fontWeight = FontWeight.SemiBold
				)
			}
		}
	}
	}

	if (showFailureSheet && failedUpdates.isNotEmpty()) {
		val orderedFailures = remember(failedUpdates, focusedFailureKey) {
			failedUpdates.values.sortedWith(
				compareByDescending<UpdateFailure> { it.stableKey == focusedFailureKey }
					.thenByDescending { it.timestampMs }
			)
		}
		InstallFailureDetailsSheet(
			failures = orderedFailures,
			displayedUpdates = displayedUpdates,
			allUpdates = updates,
			onDismiss = {
				showFailureSheet = false
				focusedFailureKey = null
			},
			onDismissFailure = { failure ->
				viewModel.dismissFailure(failure.stableKey)
				if (focusedFailureKey == failure.stableKey) focusedFailureKey = null
				if (trackedFailures.size <= 1) showFailureSheet = false
			},
			onDismissAll = {
				viewModel.dismissAllFailures()
				highlightedFailurePackage = null
				focusedFailureKey = null
				showFailureSheet = false
			},
			onShowInList = { targetUpdate ->
				if (displayedUpdates.none { it.packageName == targetUpdate.packageName }) {
					searchQuery = ""
					searchExpanded = false
					selectedSourceFilter = null
				}
				jumpTargetPackage = targetUpdate.packageName
				highlightedFailurePackage = targetUpdate.packageName
				jumpToErrorTick++
				showFailureSheet = false
			},
			onRetry = { targetUpdate ->
				val failureForTarget = failedUpdates[targetUpdate.packageName]
					?: orderedFailures.firstOrNull { it.updateId == targetUpdate.id }
				showFailureSheet = false
				if (failureForTarget?.isSaveOnly == true) {
					requestSaveApkSingle(targetUpdate)
				} else {
					requestInstallSingle(targetUpdate)
				}
			},
			onCopiedDetails = {
				snackScope.launch {
					snackBar.emit(TextSnack(copiedDetailsMsg, visualType = SnackVisualType.INFO))
				}
			},
			onOpenWiki = { wikiUrl ->
				handler.openSafeHttpsUri(wikiUrl)
			},
			onReportIssue = { failure ->
				val issueUrl = buildGitHubIssueUrlForInstallFailure(
					failure = failure,
					appVersion = BuildConfig.VERSION_NAME,
					androidRelease = Build.VERSION.RELEASE.orEmpty(),
					sdkInt = Build.VERSION.SDK_INT
				)
				handler.openSafeHttpsUri(issueUrl)
			},
			onRecoveryAction = { action, failure ->
				val launched = when (action) {
					com.apkup.data.ui.InstallRecoveryAction.OPEN_INSTALL_SETTINGS ->
						com.apkup.util.SessionInstaller.openInstallPermissionSettings(context)
					com.apkup.data.ui.InstallRecoveryAction.OPEN_NOTIFICATION_SETTINGS ->
						com.apkup.util.SessionInstaller.openNotificationSettings(context)
					com.apkup.data.ui.InstallRecoveryAction.OPEN_INSTALLER_SETTINGS -> {
						showFailureSheet = false
						onOpenSettings()
						true
					}
					com.apkup.data.ui.InstallRecoveryAction.OPEN_APP_INFO ->
						com.apkup.util.SessionInstaller.openAppInfoSettings(context)
					com.apkup.data.ui.InstallRecoveryAction.OPEN_STORAGE_SETTINGS ->
						com.apkup.util.SessionInstaller.openStorageSettings(context)
					com.apkup.data.ui.InstallRecoveryAction.OPEN_NETWORK_SETTINGS ->
						com.apkup.util.SessionInstaller.openNetworkSettings(context)
					com.apkup.data.ui.InstallRecoveryAction.UNINSTALL_CONFLICTING_PACKAGE -> {
						val conflictPkg = failure.conflictingPackageName?.trim().orEmpty()
						if (conflictPkg.isNotEmpty()) {
							com.apkup.util.SessionInstaller.openUninstallPackage(context, conflictPkg)
						} else {
							false
						}
					}
					com.apkup.data.ui.InstallRecoveryAction.OPEN_IN_BROWSER -> {
						val url = failure.fallbackUrl?.trim().orEmpty()
						if (url.isNotEmpty() && com.apkup.repository.ApkMirrorResolver.isTrustedApkMirrorUrl(url)) {
							com.apkup.data.ui.findMatchingUpdate(failure, updates)?.let { matched ->
								viewModel.markExternalBrowserFallbackOpened(matched)
							}
							handler.openSafeHttpsUri(url)
							showFailureSheet = false
							true
						} else {
							false
						}
					}
					com.apkup.data.ui.InstallRecoveryAction.OPEN_IN_PLAY_STORE -> {
						val pkg = failure.packageName.trim()
						if (pkg.isNotEmpty() && com.apkup.util.ApkIntegrityVerifier.isValidPackageName(pkg)) {
							context.openAppInPlayStore(pkg)
							showFailureSheet = false
							true
						} else {
							false
						}
					}
					com.apkup.data.ui.InstallRecoveryAction.IGNORE_APP -> {
						val pkg = failure.packageName.trim()
						if (pkg.isNotEmpty() && com.apkup.util.ApkIntegrityVerifier.isValidPackageName(pkg)) {
							viewModel.ignoreAppPermanently(pkg)
							viewModel.dismissFailure(failure.stableKey)
							if (failedUpdates.size <= 1) {
								showFailureSheet = false
							}
							true
						} else {
							false
						}
					}
				}
				if (!launched) {
					snackScope.launch {
						snackBar.emit(TextSnack(openSettingsFailedMsg, visualType = SnackVisualType.ERROR))
					}
				}
			}
		)
	}

	if (showQueueSheet) {
		ActiveQueueBottomSheet(
			activeTasks = activeTasks,
			completedTasks = completedTasks,
			batchProgress = batchProgress,
			onCancelTask = { id -> viewModel.cancelInstall(id) },
			onCancelAll = {
				viewModel.cancelAllInstalls()
				showQueueSheet = false
			},
			onDismiss = { showQueueSheet = false }
		)
	}

	playIntegrityGuardPrompt?.let { prompt ->
		val singlePairipApp = if (!prompt.isBatch && prompt.pairipApps.size == 1) prompt.pairipApps.first() else null
		val singleOfflineApp = if (!prompt.isBatch && prompt.offlineSilentPlayApps.size == 1) prompt.offlineSilentPlayApps.first() else null
		val singleShizukuApp = if (prompt.hasShizukuOffline) singleOfflineApp else null
		val singleRootApp = if (prompt.hasRootOffline && !prompt.hasShizukuOffline) singleOfflineApp else null
		val singleProtectedApp = singlePairipApp ?: singleShizukuApp ?: singleRootApp
		val titleText = when {
			prompt.hasPairip -> stringResource(R.string.dialog_play_integrity_title)
			prompt.offlineInstallerType == UpdatesViewModel.OfflineSilentInstallerType.ROOT ->
				stringResource(R.string.dialog_root_offline_origin_title)
			prompt.offlineInstallerType == UpdatesViewModel.OfflineSilentInstallerType.BOTH ->
				stringResource(R.string.dialog_silent_installer_offline_origin_title)
			else -> stringResource(R.string.dialog_shizuku_offline_origin_title)
		}
		val bodyParts = buildList {
			if (prompt.hasPairip) {
				if (singlePairipApp != null) {
					add(
						stringResource(
							R.string.dialog_play_integrity_single_message,
							singlePairipApp.name.ifBlank { singlePairipApp.packageName }
						)
					)
				} else {
					val previewNames = prompt.pairipApps.take(4).joinToString(", ") { it.name.ifBlank { it.packageName } } +
						if (prompt.pairipApps.size > 4) " +${prompt.pairipApps.size - 4}" else ""
					add(
						stringResource(
							R.string.dialog_play_integrity_batch_message,
							prompt.pairipApps.size,
							previewNames
						)
					)
				}
			}
			if (prompt.hasOfflineSilentInstaller) {
				if (singleOfflineApp != null) {
					val singleMsgRes = when (prompt.offlineInstallerType) {
						UpdatesViewModel.OfflineSilentInstallerType.ROOT -> R.string.dialog_root_offline_single_message
						UpdatesViewModel.OfflineSilentInstallerType.BOTH -> R.string.dialog_silent_installer_offline_single_message
						else -> R.string.dialog_shizuku_offline_single_message
					}
					add(
						stringResource(
							singleMsgRes,
							singleOfflineApp.name.ifBlank { singleOfflineApp.packageName }
						)
					)
				} else {
					val previewNames = prompt.offlineSilentPlayApps.take(4).joinToString(", ") { it.name.ifBlank { it.packageName } } +
						if (prompt.offlineSilentPlayApps.size > 4) " +${prompt.offlineSilentPlayApps.size - 4}" else ""
					val batchMsgRes = when (prompt.offlineInstallerType) {
						UpdatesViewModel.OfflineSilentInstallerType.ROOT -> R.string.dialog_root_offline_batch_message
						UpdatesViewModel.OfflineSilentInstallerType.BOTH -> R.string.dialog_silent_installer_offline_batch_message
						else -> R.string.dialog_shizuku_offline_batch_message
					}
					add(
						stringResource(
							batchMsgRes,
							prompt.offlineSilentPlayApps.size,
							previewNames
						)
					)
				}
			}
		}.joinToString("\n\n")

		ApkUpBasicAlertDialog(
			onDismissRequest = { viewModel.dismissPlayIntegrityGuard() },
			paneTitle = titleText
		) {
			Surface(
				shape = MaterialTheme.shapes.extraLarge,
				tonalElevation = 6.dp,
				color = MaterialTheme.colorScheme.surfaceContainerHigh,
				contentColor = MaterialTheme.colorScheme.onSurface
			) {
				Column(
					modifier = Modifier
						.fillMaxWidth()
						.verticalScroll(rememberScrollState())
						.padding(24.dp),
					verticalArrangement = Arrangement.spacedBy(12.dp)
				) {
					Text(
						text = titleText,
						style = MaterialTheme.typography.titleLarge,
						fontWeight = FontWeight.Bold,
						modifier = Modifier.semantics { heading() }
					)
					Text(
						text = bodyParts,
						style = MaterialTheme.typography.bodyMedium,
						color = MaterialTheme.colorScheme.onSurfaceVariant
					)
					Spacer(modifier = Modifier.height(4.dp))
					Column(
						modifier = Modifier.fillMaxWidth(),
						verticalArrangement = Arrangement.spacedBy(8.dp)
					) {
						val hasPrimaryOfflineAction = prompt.hasShizukuOffline || prompt.hasRootOffline
						if (prompt.hasShizukuOffline) {
							Button(
								onClick = {
									viewModel.dismissPlayIntegrityGuard()
									context.openAppOrPlayStore(com.apkup.util.SessionInstaller.SHIZUKU_PACKAGE_NAME)
								},
								modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
							) {
								Text(text = stringResource(R.string.dialog_shizuku_offline_open_shizuku))
							}
						} else if (prompt.hasRootOffline) {
							Button(
								onClick = {
									viewModel.dismissPlayIntegrityGuard()
									onOpenSettings()
								},
								modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
							) {
								Text(text = stringResource(R.string.dialog_root_offline_open_settings))
							}
						}
						if (singleProtectedApp != null) {
							val onOpenPlay = {
								val pkg = singleProtectedApp.packageName
								viewModel.dismissPlayIntegrityGuard()
								context.openAppInPlayStore(pkg)
							}
							if (hasPrimaryOfflineAction) {
								OutlinedButton(
									onClick = onOpenPlay,
									modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
								) {
									Text(text = stringResource(R.string.dialog_play_integrity_open_play))
								}
							} else {
								Button(
									onClick = onOpenPlay,
									modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
								) {
									Text(text = stringResource(R.string.dialog_play_integrity_open_play))
								}
							}
							OutlinedButton(
								onClick = {
									val pkg = singleProtectedApp.packageName
									viewModel.dismissPlayIntegrityGuard()
									viewModel.ignoreAppPermanently(pkg)
								},
								modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
							) {
								Text(text = stringResource(R.string.dialog_play_integrity_ignore_app))
							}
						} else if (prompt.isBatch && prompt.hasSafeRemaining) {
							if (hasPrimaryOfflineAction) {
								OutlinedButton(
									onClick = { viewModel.confirmPlayIntegritySkipProtected() },
									modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
								) {
									Text(text = stringResource(R.string.dialog_play_integrity_skip_protected))
								}
							} else {
								Button(
									onClick = { viewModel.confirmPlayIntegritySkipProtected() },
									modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
								) {
									Text(text = stringResource(R.string.dialog_play_integrity_skip_protected))
								}
							}
						}
						OutlinedButton(
							onClick = { viewModel.confirmPlayIntegrityProceedAll() },
							modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
						) {
							Text(text = stringResource(R.string.dialog_play_integrity_install_anyway))
						}
						TextButton(
							onClick = { viewModel.dismissPlayIntegrityGuard() },
							modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
						) {
							Text(text = stringResource(R.string.action_cancel))
						}
					}
				}
			}
		}
	}

	if (showMobileDataDialog) {
		ApkUpAlertDialog(
			onDismissRequest = { viewModel.dismissMobileDataDialog() },
			paneTitle = stringResource(R.string.dialog_mobile_data_title),
			title = {
				DialogTitle(
					text = stringResource(R.string.dialog_mobile_data_title)
				)
			},
			text = {
				Text(
					text = stringResource(R.string.dialog_mobile_data_message),
					style = MaterialTheme.typography.bodyMedium
				)
			},
			confirmButton = {
				if (isAccessibleUi) {
					Column(
						modifier = Modifier.fillMaxWidth(),
						verticalArrangement = Arrangement.spacedBy(8.dp)
					) {
						Button(
							onClick = { viewModel.confirmMobileDataDownload() },
							modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
						) {
							Text(text = stringResource(R.string.dialog_mobile_data_confirm))
						}
						OutlinedButton(
							onClick = { viewModel.dismissMobileDataDialog() },
							modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
						) {
							Text(text = stringResource(R.string.action_cancel))
						}
					}
				} else {
					Button(onClick = { viewModel.confirmMobileDataDownload() }) {
						Text(text = stringResource(R.string.dialog_mobile_data_confirm))
					}
				}
			},
			dismissButton = if (isAccessibleUi) null else {
				{
					TextButton(onClick = { viewModel.dismissMobileDataDialog() }) {
						Text(text = stringResource(R.string.action_cancel))
					}
				}
			}
		)
	}

	if (showBatteryPromptDialog) {
		ApkUpAlertDialog(
			onDismissRequest = { viewModel.dismissBatteryPromptDialog() },
			paneTitle = stringResource(R.string.dialog_battery_title),
			title = {
				DialogTitle(
					text = stringResource(R.string.dialog_battery_title)
				)
			},
			text = {
				Text(
					text = stringResource(R.string.dialog_battery_message),
					style = MaterialTheme.typography.bodyMedium
				)
			},
			confirmButton = {
				if (isAccessibleUi) {
					Column(
						modifier = Modifier.fillMaxWidth(),
						verticalArrangement = Arrangement.spacedBy(8.dp)
					) {
						Button(
							onClick = { viewModel.confirmBatteryDownload() },
							modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
						) {
							Text(text = stringResource(R.string.dialog_battery_confirm))
						}
						OutlinedButton(
							onClick = { viewModel.dismissBatteryPromptDialog() },
							modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
						) {
							Text(text = stringResource(R.string.action_cancel))
						}
					}
				} else {
					Button(onClick = { viewModel.confirmBatteryDownload() }) {
						Text(text = stringResource(R.string.dialog_battery_confirm))
					}
				}
			},
			dismissButton = if (isAccessibleUi) null else {
				{
					TextButton(onClick = { viewModel.dismissBatteryPromptDialog() }) {
						Text(text = stringResource(R.string.action_cancel))
					}
				}
			}
		)
	}

	batchSafetyWarning?.let { safety ->
		val reasons = buildList {
			if (safety.isLowBattery && !safety.isCharging && safety.batteryPercent != null) {
				add(stringResource(R.string.batch_safety_low_battery, safety.batteryPercent))
			}
			if (safety.isLowStorage && safety.freeStorageBytes != null) {
				val freeMb = (safety.freeStorageBytes / (1024L * 1024L)).toInt()
				val reqBytes = safety.requiredStorageBytes
				if (reqBytes != null) {
					val reqMb = (reqBytes / (1024L * 1024L)).toInt()
					add(stringResource(R.string.batch_safety_storage_required_detail, reqMb, freeMb))
				} else {
					add(stringResource(R.string.batch_safety_low_storage, freeMb))
				}
			}
		}
		ApkUpAlertDialog(
			onDismissRequest = { viewModel.dismissBatchSafetyDialog() },
			paneTitle = stringResource(R.string.batch_safety_title),
			title = {
				Text(
					text = stringResource(R.string.batch_safety_title),
					style = MaterialTheme.typography.titleLarge,
					fontWeight = FontWeight.Bold,
					modifier = Modifier.semantics { heading() }
				)
			},
			text = {
				Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
					Text(
						text = reasons.joinToString("\n\n"),
						style = MaterialTheme.typography.bodyMedium
					)
					if (safety.isLowStorage) {
						OutlinedButton(
							onClick = { com.apkup.util.SessionInstaller.openStorageSettings(context) },
							modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
						) {
							Text(text = stringResource(R.string.batch_safety_open_storage_settings))
						}
					}
				}
			},
			confirmButton = {
				if (isAccessibleUi) {
					Column(
						modifier = Modifier.fillMaxWidth(),
						verticalArrangement = Arrangement.spacedBy(8.dp)
					) {
						Button(
							onClick = { viewModel.confirmBatchSafetyProceed() },
							modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
						) {
							Text(text = stringResource(R.string.batch_safety_continue))
						}
						OutlinedButton(
							onClick = { viewModel.dismissBatchSafetyDialog() },
							modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
						) {
							Text(text = stringResource(R.string.action_cancel))
						}
					}
				} else {
					Button(
						onClick = { viewModel.confirmBatchSafetyProceed() },
						modifier = Modifier.heightIn(min = 48.dp)
					) {
						Text(text = stringResource(R.string.batch_safety_continue))
					}
				}
			},
			dismissButton = if (isAccessibleUi) null else {
				{
					TextButton(
						onClick = { viewModel.dismissBatchSafetyDialog() },
						modifier = Modifier.heightIn(min = 48.dp)
					) {
						Text(text = stringResource(R.string.action_cancel))
					}
				}
			}
		)
	}

	pendingWatchedApkMirrorConfirm?.let { (riskyUpdates, confirmAction) ->
		val appNames = riskyUpdates.joinToString(", ") { candidate ->
			candidate.name.ifBlank { candidate.packageName }
		}
		ApkUpAlertDialog(
			onDismissRequest = { pendingWatchedApkMirrorConfirm = null },
			paneTitle = stringResource(R.string.apkmirror_watched_first_install_title),
			icon = {
				Icon(
					imageVector = Icons.Filled.Warning,
					contentDescription = null,
					tint = MaterialTheme.colorScheme.error
				)
			},
			title = {
				DialogTitle(
					text = stringResource(R.string.apkmirror_watched_first_install_title)
				)
			},
			text = {
				Text(
					text = stringResource(R.string.apkmirror_watched_first_install_message, appNames),
					style = MaterialTheme.typography.bodyMedium
				)
			},
			confirmButton = {
				if (isAccessibleUi) {
					Column(
						modifier = Modifier.fillMaxWidth(),
						verticalArrangement = Arrangement.spacedBy(8.dp)
					) {
						Button(
							onClick = {
								pendingWatchedApkMirrorConfirm = null
								confirmAction()
							},
							modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
						) {
							Text(text = stringResource(R.string.apkmirror_watched_first_install_confirm))
						}
						OutlinedButton(
							onClick = { pendingWatchedApkMirrorConfirm = null },
							modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
						) {
							Text(text = stringResource(R.string.action_cancel))
						}
					}
				} else {
					Button(
						onClick = {
							pendingWatchedApkMirrorConfirm = null
							confirmAction()
						}
					) {
						Text(text = stringResource(R.string.apkmirror_watched_first_install_confirm))
					}
				}
			},
			dismissButton = if (isAccessibleUi) null else {
				{
					TextButton(onClick = { pendingWatchedApkMirrorConfirm = null }) {
						Text(text = stringResource(R.string.action_cancel))
					}
				}
			}
		)
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UpdatesPullToRefreshBox(
	isChecking: Boolean,
	onRefresh: () -> Unit,
	modifier: Modifier = Modifier,
	content: @Composable () -> Unit
) {
	val pullToRefreshState = androidx.compose.material3.pulltorefresh.rememberPullToRefreshState()
	val pullHaptics = LocalHapticFeedback.current
	var pullThresholdCrossed by remember { mutableStateOf(false) }
	LaunchedEffect(pullToRefreshState.distanceFraction, isChecking) {
		if (!isChecking && pullToRefreshState.distanceFraction >= 1f && !pullThresholdCrossed) {
			pullThresholdCrossed = true
			pullHaptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
		} else if (pullToRefreshState.distanceFraction < 0.75f) {
			pullThresholdCrossed = false
		}
	}
	androidx.compose.material3.pulltorefresh.PullToRefreshBox(
		isRefreshing = isChecking,
		onRefresh = onRefresh,
		state = pullToRefreshState,
		modifier = modifier,
		indicator = {
			if (!isChecking && pullToRefreshState.distanceFraction > 0.05f) {
				androidx.compose.material3.pulltorefresh.PullToRefreshDefaults.Indicator(
					state = pullToRefreshState,
					isRefreshing = false,
					modifier = Modifier.align(Alignment.TopCenter)
				)
			}
		}
	) {
		content()
	}
}

@Composable
private fun DockedUpdatesSearchBar(
	query: String,
	onQueryChange: (String) -> Unit,
	onClear: () -> Unit
) {
	val searchFocusRequester = remember { FocusRequester() }
	LaunchedEffect(Unit) {
		runCatching { searchFocusRequester.requestFocus() }
	}
	ApkUpSearchField(
		query = query,
		onQueryChange = onQueryChange,
		label = stringResource(R.string.updates_search_placeholder),
		onClear = onClear,
		variant = ApkUpSearchFieldVariant.DockedPill,
		modifier = Modifier
			.fillMaxWidth()
			.padding(horizontal = 14.dp, vertical = 4.dp)
			.focusRequester(searchFocusRequester)
	)
}

internal fun shouldShowUpdatesHeroSubline(hasInstallable: Boolean): Boolean = !hasInstallable

@Composable
internal fun UpdatesHeroBanner(
	updatesCount: Int,
	hasInstallable: Boolean,
	activeTasks: List<DownloadTaskState> = emptyList(),
	completedCount: Int = 0,
	batchProgress: BatchProgressSummary? = null,
	selectedCount: Int = 0,
	onInstallAll: () -> Unit,
	onInstallSelected: () -> Unit = {},
	onOpenQueue: () -> Unit = {},
	onOpenHistory: (() -> Unit)? = null,
	onSelectAll: () -> Unit = {}
) {
	val context = LocalContext.current
	val resources = LocalResources.current
	val shape = MaterialTheme.shapes.large
	if (selectedCount > 0) {
		Surface(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = 12.dp, vertical = 4.dp),
			shape = shape,
			color = MaterialTheme.colorScheme.secondaryContainer,
			shadowElevation = 0.dp
		) {
			Row(
				modifier = Modifier
					.fillMaxWidth()
					.padding(horizontal = 16.dp, vertical = 12.dp),
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.SpaceBetween
			) {
				Row(
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(12.dp),
					modifier = Modifier.weight(1f, fill = false)
				) {
					Surface(
						shape = CircleShape,
						color = MaterialTheme.colorScheme.primary,
						modifier = Modifier.size(40.dp)
					) {
						Box(contentAlignment = Alignment.Center) {
							Icon(
								imageVector = Icons.Filled.Check,
								contentDescription = null,
								tint = MaterialTheme.colorScheme.onPrimary,
								modifier = Modifier.size(20.dp)
							)
						}
					}
					Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
						Text(
							text = stringResource(R.string.updates_selected_count, selectedCount),
							style = MaterialTheme.typography.titleMedium,
							fontWeight = FontWeight.Bold,
							color = MaterialTheme.colorScheme.onSecondaryContainer,
							maxLines = 1,
							overflow = TextOverflow.Ellipsis
						)
						Text(
							text = stringResource(R.string.updates_install_selected_subtitle),
							style = MaterialTheme.typography.labelSmall,
							color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.78f),
							maxLines = 1,
							overflow = TextOverflow.Ellipsis
						)
					}
				}
				Spacer(Modifier.width(8.dp))
				Button(
					onClick = onInstallSelected,
					shape = CircleShape,
					colors = ButtonDefaults.buttonColors(
						containerColor = MaterialTheme.colorScheme.primary,
						contentColor = MaterialTheme.colorScheme.onPrimary
					),
					contentPadding = PaddingValues(start = 14.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)
				) {
					Icon(
						painter = painterResource(R.drawable.ic_install),
						contentDescription = null,
						modifier = Modifier.size(16.dp)
					)
					Spacer(Modifier.width(6.dp))
					Text(
						text = stringResource(R.string.updates_install_selected, selectedCount),
						style = MaterialTheme.typography.labelMedium,
						fontWeight = FontWeight.Bold
					)
				}
			}
		}
		return
	}
	if (activeTasks.isNotEmpty()) {
		val currentTask = activeTasks.firstOrNull { it.isInstalling }
			?: activeTasks.firstOrNull { !it.isQueued && !it.isWaitingForInstall }
			?: activeTasks.firstOrNull { it.isWaitingForInstall }
			?: activeTasks.first()
		val currentAppName = currentTask.appName.ifBlank {
			context.getAppName(currentTask.packageName).ifBlank { currentTask.packageName }
		}
		val totalInRun = (batchProgress?.totalCount ?: (completedCount + activeTasks.size)).coerceAtLeast(1)
		val currentStep = (batchProgress?.currentStep ?: (completedCount + 1)).coerceAtMost(totalInRun)
		val liveSubtitle = when {
			currentTask.isInstalling && currentTask.isSaveOnly -> "$currentAppName • ${stringResource(R.string.queue_status_saving)}"
			currentTask.isInstalling -> "$currentAppName • ${stringResource(R.string.queue_status_installing)}"
			currentTask.isWaitingForInstall -> "$currentAppName • ${stringResource(R.string.queue_status_waiting_install)}"
			currentTask.isResolvingLink && currentTask.progress == 0L ->
				"$currentAppName • ${stringResource(R.string.queue_status_resolving_apkmirror)}"
			currentTask.total > 0L && currentTask.progress > 0L -> {
				val pct = ((currentTask.progress * 100) / currentTask.total).toInt().coerceIn(0, 100)
				"$currentAppName • $pct% (${formatSizeMegabytes(currentTask.progress)} / ${formatSizeMegabytes(currentTask.total)})"
			}
			currentTask.progress > 0L -> {
				"$currentAppName • ${formatSizeMegabytes(currentTask.progress)}"
			}
			else -> stringResource(R.string.queue_banner_subtitle_tap, currentAppName)
		}
		val batchMetaLine = remember(resources, batchProgress, totalInRun) {
			if (batchProgress == null) {
				null
			} else {
				val parts = mutableListOf<String>()
				batchProgress.overallPercent?.let { pct ->
					if (totalInRun > 1) {
						parts += resources.getString(R.string.queue_overall_percent, pct)
					}
				}
				if (batchProgress.totalKnownBytes > 0L && totalInRun > 1) {
					parts += "${formatSizeMegabytes(batchProgress.transferredBytes)} / ${formatSizeMegabytes(batchProgress.totalKnownBytes)}"
				}
				val progressUnits = BatchProgressUnits(
					secondsShort = resources.getString(R.string.unit_seconds_short),
					minutesShort = resources.getString(R.string.unit_minutes_short),
					hoursShort = resources.getString(R.string.unit_hours_short),
					bytesPerSec = resources.getString(R.string.unit_bytes_per_sec),
					kilobytesPerSec = resources.getString(R.string.unit_kb_per_sec),
					megabytesPerSec = resources.getString(R.string.unit_mb_per_sec)
				)
				if (batchProgress.speedBytesPerSec > 0L) {
					parts += BatchProgressCalculator.formatSpeed(batchProgress.speedBytesPerSec, progressUnits)
				}
				batchProgress.etaSeconds?.let { eta ->
					parts += BatchProgressCalculator.formatEta(eta, progressUnits)
				}
				parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
			}
		}
		ApkUpActionSurface(
			onClick = onOpenQueue,
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = 12.dp, vertical = 4.dp),
			shape = shape,
			color = MaterialTheme.colorScheme.surfaceContainerLow,
			border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)),
			shadowElevation = 0.dp
		) {
			Column(
				modifier = Modifier
					.fillMaxWidth()
					.padding(horizontal = 16.dp, vertical = 12.dp),
				verticalArrangement = Arrangement.spacedBy(8.dp)
			) {
				Row(
					modifier = Modifier.fillMaxWidth(),
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.SpaceBetween
				) {
					Row(
						verticalAlignment = Alignment.CenterVertically,
						horizontalArrangement = Arrangement.spacedBy(12.dp),
						modifier = Modifier.weight(1f, fill = false)
					) {
						ApkUpExpressiveLoadingIndicator(
							modifier = Modifier.size(40.dp),
							containerColor = MaterialTheme.colorScheme.primaryContainer,
							indicatorColor = MaterialTheme.colorScheme.onPrimaryContainer,
							contentDescription = null
						)
						Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
							val allSaveOnly = activeTasks.isNotEmpty() && activeTasks.all { it.isSaveOnly }
							Text(
								text = stringResource(
									if (allSaveOnly) R.string.queue_banner_title_saving else R.string.queue_banner_title,
									currentStep,
									totalInRun
								),
								style = MaterialTheme.typography.titleSmall,
								fontWeight = FontWeight.Bold,
								color = MaterialTheme.colorScheme.onSurface,
								maxLines = 1,
								overflow = TextOverflow.Ellipsis,
								modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
							)
							Text(
								text = liveSubtitle,
								style = MaterialTheme.typography.labelSmall,
								color = MaterialTheme.colorScheme.onSurfaceVariant,
								maxLines = 1,
								overflow = TextOverflow.Ellipsis
							)
							if (batchMetaLine != null) {
								Text(
									text = batchMetaLine,
									style = MaterialTheme.typography.labelSmall,
									fontWeight = FontWeight.Medium,
									color = MaterialTheme.colorScheme.primary,
									maxLines = 1,
									overflow = TextOverflow.Ellipsis
								)
							}
						}
					}
					Spacer(Modifier.width(8.dp))
					Surface(
						shape = CircleShape,
						color = MaterialTheme.colorScheme.primary
					) {
						Row(
							modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
							verticalAlignment = Alignment.CenterVertically,
							horizontalArrangement = Arrangement.spacedBy(6.dp)
						) {
							Text(
								text = stringResource(R.string.queue_banner_action_details),
								style = MaterialTheme.typography.labelMedium,
								fontWeight = FontWeight.Bold,
								color = MaterialTheme.colorScheme.onPrimary
							)
							Surface(
								shape = CircleShape,
								color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.22f)
							) {
								Text(
									text = activeTasks.size.toString(),
									style = MaterialTheme.typography.labelSmall,
									fontWeight = FontWeight.Bold,
									color = MaterialTheme.colorScheme.onPrimary,
									modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
								)
							}
						}
					}
				}
				val bannerFraction = when {
					totalInRun > 1 && batchProgress?.overallPercent != null ->
						(batchProgress.overallPercent / 100f).coerceIn(0f, 1f)
					!currentTask.isInstalling && currentTask.total > 0L && currentTask.progress > 0L ->
						(currentTask.progress.toFloat() / currentTask.total).coerceIn(0f, 1f)
					else -> null
				}
				val bannerPercent = bannerFraction?.let { (it * 100f).toInt().coerceIn(0, 100) }
				val bannerPhase = if (currentTask.isInstalling) "batch_install_$currentStep" else "batch_download_$currentStep"
				val bannerPhaseMessage = when {
					currentTask.isInstalling && currentTask.isSaveOnly -> "$currentAppName • ${stringResource(R.string.queue_status_saving)}"
					currentTask.isInstalling -> "$currentAppName • ${stringResource(R.string.queue_status_installing)}"
					currentTask.isWaitingForInstall -> "$currentAppName • ${stringResource(R.string.queue_status_waiting_install)}"
					currentTask.isResolvingLink && currentTask.progress == 0L ->
						"$currentAppName • ${stringResource(R.string.queue_status_resolving_apkmirror)}"
					else -> "$currentAppName • ${stringResource(R.string.queue_status_downloading)}"
				}
				ThrottledProgressAnnouncementRegion(
					progressPercent = bannerPercent,
					phase = bannerPhase,
					formatProgress = { milestone ->
						resources.getString(R.string.a11y_batch_progress_milestone, currentStep, totalInRun, milestone)
					},
					indeterminateMessage = bannerPhaseMessage,
					resetKey = totalInRun,
					mode = LiveRegionMode.Polite
				)
				if (bannerFraction != null) {
					ApkUpWavyLinearProgressIndicator(
						progress = { bannerFraction },
						modifier = Modifier.fillMaxWidth(),
						color = MaterialTheme.colorScheme.primary,
						trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
						contentDescription = liveSubtitle
					)
				} else {
					ApkUpWavyLinearProgressIndicator(
						progress = null,
						modifier = Modifier.fillMaxWidth(),
						color = MaterialTheme.colorScheme.primary,
						trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
						contentDescription = liveSubtitle
					)
				}
			}
		}
		return
	}

	val bannerHaptics = LocalHapticFeedback.current
	var hadActiveTasks by remember { mutableStateOf(false) }
	var showBatchCompletePop by remember { mutableStateOf(false) }
	LaunchedEffect(activeTasks.isNotEmpty()) {
		if (activeTasks.isNotEmpty()) {
			hadActiveTasks = true
			showBatchCompletePop = false
		} else if (hadActiveTasks) {
			hadActiveTasks = false
			showBatchCompletePop = true
			bannerHaptics.performHapticFeedback(HapticFeedbackType.LongPress)
			kotlinx.coroutines.delay(1500L)
			showBatchCompletePop = false
		}
	}

	Surface(
		modifier = Modifier
			.fillMaxWidth()
			.padding(horizontal = 12.dp, vertical = 4.dp)
			.animateContentSize(animationSpec = ApkUpTheme.motion.defaultSpatialSpec()),
		shape = shape,
		color = MaterialTheme.colorScheme.surfaceContainerLow,
		border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)),
		shadowElevation = 0.dp
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = 16.dp, vertical = 14.dp),
			verticalArrangement = Arrangement.spacedBy(12.dp)
		) {
			Row(
				modifier = Modifier.fillMaxWidth(),
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(12.dp)
			) {
				Surface(
					shape = CircleShape,
					color = MaterialTheme.colorScheme.primaryContainer,
					modifier = Modifier.size(42.dp)
				) {
					Box(contentAlignment = Alignment.Center) {
						Icon(
							painter = painterResource(R.drawable.ic_install),
							contentDescription = null,
							tint = MaterialTheme.colorScheme.onPrimaryContainer,
							modifier = Modifier.size(20.dp)
						)
					}
				}
				Column(
					modifier = Modifier.weight(1f),
					verticalArrangement = Arrangement.spacedBy(2.dp)
				) {
					Text(
						text = pluralStringResource(R.plurals.updates_banner_title_count, updatesCount, updatesCount),
						style = MaterialTheme.typography.titleMedium,
						fontWeight = FontWeight.Bold,
						color = MaterialTheme.colorScheme.onSurface
					)
					if (shouldShowUpdatesHeroSubline(hasInstallable)) {
						Text(
							text = stringResource(R.string.updates_empty_source_filter_message),
							style = MaterialTheme.typography.labelSmall,
							color = MaterialTheme.colorScheme.onSurfaceVariant
						)
					}
				}
			}
			if (hasInstallable) {
				Row(
					modifier = Modifier.fillMaxWidth(),
					horizontalArrangement = Arrangement.End,
					verticalAlignment = Alignment.CenterVertically
				) {
					androidx.compose.animation.AnimatedContent(
						targetState = showBatchCompletePop,
						label = "UpdateAllMorph"
					) { completed ->
						if (completed) {
							Surface(
								shape = CircleShape,
								color = MaterialTheme.colorScheme.primaryContainer,
								border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
							) {
								Row(
									modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
									verticalAlignment = Alignment.CenterVertically,
									horizontalArrangement = Arrangement.spacedBy(6.dp)
								) {
									Icon(
										imageVector = Icons.Rounded.CheckCircle,
										contentDescription = null,
										tint = MaterialTheme.colorScheme.primary,
										modifier = Modifier.size(18.dp)
									)
								}
							}
						} else if (ApkUpTheme.isAccessibleUi) {
							var showAccessibleMoreMenu by remember { mutableStateOf(false) }
							Column(
								verticalArrangement = Arrangement.spacedBy(8.dp),
								horizontalAlignment = Alignment.End
							) {
								Button(
									onClick = onInstallAll,
									modifier = Modifier.heightIn(min = 48.dp)
								) {
									Icon(
										painter = painterResource(R.drawable.ic_install),
										contentDescription = null,
										modifier = Modifier.size(18.dp)
									)
									Spacer(Modifier.width(6.dp))
									Text(
										text = stringResource(R.string.install_all),
										maxLines = 2,
										overflow = TextOverflow.Ellipsis
									)
								}
								Box {
									OutlinedButton(
										onClick = { showAccessibleMoreMenu = true },
										modifier = Modifier.heightIn(min = 48.dp)
									) {
										Text(
											text = stringResource(R.string.a11y_updates_more_actions),
											maxLines = 2,
											overflow = TextOverflow.Ellipsis
										)
									}
									DropdownMenu(
										expanded = showAccessibleMoreMenu,
										onDismissRequest = { showAccessibleMoreMenu = false }
									) {
										if (onOpenHistory != null) {
											DropdownMenuItem(
												text = { Text(stringResource(R.string.update_history_title)) },
												leadingIcon = {
													Icon(
														imageVector = Icons.Rounded.History,
														contentDescription = null
													)
												},
												onClick = {
													showAccessibleMoreMenu = false
													onOpenHistory()
												}
											)
										}
										DropdownMenuItem(
											text = { Text(stringResource(R.string.updates_select_all)) },
											leadingIcon = {
												Icon(
													imageVector = Icons.Filled.Check,
													contentDescription = null
												)
											},
											onClick = {
												showAccessibleMoreMenu = false
												onSelectAll()
											}
										)
									}
								}
							}
						} else {
							ApkUpSplitActionButton(
								label = stringResource(R.string.install_all),
								iconRes = R.drawable.ic_install,
								onClick = onInstallAll,
								menuContentDescription = stringResource(R.string.updates_more_actions_cd),
								menuContent = { dismiss ->
									if (onOpenHistory != null) {
										DropdownMenuItem(
											text = { Text(stringResource(R.string.update_history_title)) },
											leadingIcon = {
												Icon(
													imageVector = Icons.Rounded.History,
													contentDescription = null
												)
											},
											onClick = {
												dismiss()
												onOpenHistory()
											}
										)
									}
									DropdownMenuItem(
										text = { Text(stringResource(R.string.updates_select_all)) },
										leadingIcon = {
											Icon(
												imageVector = Icons.Filled.Check,
												contentDescription = null
											)
										},
										onClick = {
											dismiss()
											onSelectAll()
										}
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ActiveQueueBottomSheet(
	activeTasks: List<DownloadTaskState>,
	completedTasks: List<DownloadTaskState>,
	batchProgress: BatchProgressSummary? = null,
	onCancelTask: (Int) -> Unit,
	onCancelAll: () -> Unit,
	onDismiss: () -> Unit
) {
	val context = LocalContext.current
	val sheetState = rememberExpandedModalSheetState()
	val currentActiveTasks = activeTasks
	val currentCompletedTasks = completedTasks

	LaunchedEffect(currentActiveTasks.size, currentCompletedTasks.size) {
		if (currentActiveTasks.isEmpty() && currentCompletedTasks.isEmpty()) {
			onDismiss()
		}
	}

	ApkUpModalBottomSheet(
		onDismissRequest = onDismiss,
		paneTitle = stringResource(R.string.queue_sheet_title),
		sheetState = sheetState,
		shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
		containerColor = MaterialTheme.colorScheme.surfaceContainerLow
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
			verticalArrangement = Arrangement.spacedBy(12.dp)
		) {
			ModalSheetHeader(
				title = stringResource(R.string.queue_sheet_title),
				titleBadge = if (currentActiveTasks.isNotEmpty()) {
					{
						Surface(
							shape = CircleShape,
							color = MaterialTheme.colorScheme.primaryContainer
						) {
							Text(
								text = currentActiveTasks.size.toString(),
								style = MaterialTheme.typography.labelMedium,
								fontWeight = FontWeight.Bold,
								color = MaterialTheme.colorScheme.onPrimaryContainer,
								modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
							)
						}
					}
				} else null,
				trailingAction = if (currentActiveTasks.isNotEmpty()) {
					{
						TextButton(onClick = onCancelAll) {
							Icon(
								imageVector = Icons.Filled.Close,
								contentDescription = null,
								tint = MaterialTheme.colorScheme.error,
								modifier = Modifier.size(16.dp)
							)
							Spacer(Modifier.width(4.dp))
							Text(
								text = stringResource(R.string.queue_cancel_all),
								color = MaterialTheme.colorScheme.error,
								style = MaterialTheme.typography.labelLarge,
								fontWeight = FontWeight.SemiBold
							)
						}
					}
				} else null
			)

			batchProgress?.let { summary ->
				Surface(
					modifier = Modifier.fillMaxWidth(),
					shape = RoundedCornerShape(16.dp),
					color = MaterialTheme.colorScheme.surfaceContainerHigh,
					border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
				) {
					Column(
						modifier = Modifier
							.fillMaxWidth()
							.padding(horizontal = 14.dp, vertical = 10.dp),
						verticalArrangement = Arrangement.spacedBy(6.dp)
					) {
						Row(
							modifier = Modifier.fillMaxWidth(),
							horizontalArrangement = Arrangement.SpaceBetween,
							verticalAlignment = Alignment.CenterVertically
						) {
							val allSaveOnly = currentActiveTasks.isNotEmpty() && currentActiveTasks.all { it.isSaveOnly }
							Text(
								text = stringResource(
									if (allSaveOnly) R.string.queue_banner_title_saving else R.string.queue_banner_title,
									summary.currentStep,
									summary.totalCount
								),
								style = MaterialTheme.typography.labelLarge,
								fontWeight = FontWeight.Bold,
								color = MaterialTheme.colorScheme.onSurface
							)
							summary.overallPercent?.let { pct ->
								Text(
									text = "$pct%",
									style = MaterialTheme.typography.labelLarge,
									fontWeight = FontWeight.Bold,
									color = MaterialTheme.colorScheme.primary
								)
							}
						}
						val progressUnits = BatchProgressUnits(
							secondsShort = stringResource(R.string.unit_seconds_short),
							minutesShort = stringResource(R.string.unit_minutes_short),
							hoursShort = stringResource(R.string.unit_hours_short),
							bytesPerSec = stringResource(R.string.unit_bytes_per_sec),
							kilobytesPerSec = stringResource(R.string.unit_kb_per_sec),
							megabytesPerSec = stringResource(R.string.unit_mb_per_sec)
						)
						val metaParts = buildList {
							if (summary.totalKnownBytes > 0L) {
								add("${formatSizeMegabytes(summary.transferredBytes)} / ${formatSizeMegabytes(summary.totalKnownBytes)}")
							}
							if (summary.speedBytesPerSec > 0L) {
								add(BatchProgressCalculator.formatSpeed(summary.speedBytesPerSec, progressUnits))
							}
							summary.etaSeconds?.let { eta ->
								add(BatchProgressCalculator.formatEta(eta, progressUnits))
							}
						}
						if (metaParts.isNotEmpty()) {
							Text(
								text = metaParts.joinToString(" · "),
								style = MaterialTheme.typography.labelSmall,
								color = MaterialTheme.colorScheme.onSurfaceVariant,
								maxLines = 1,
								overflow = TextOverflow.Ellipsis
							)
						}
						if (summary.overallPercent != null) {
							LinearProgressIndicator(
								progress = { (summary.overallPercent / 100f).coerceIn(0f, 1f) },
								modifier = Modifier
									.fillMaxWidth()
									.height(5.dp)
									.clip(RoundedCornerShape(3.dp)),
								color = MaterialTheme.colorScheme.primary,
								trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
							)
						} else {
							LinearProgressIndicator(
								modifier = Modifier
									.fillMaxWidth()
									.height(5.dp)
									.clip(RoundedCornerShape(3.dp)),
								color = MaterialTheme.colorScheme.primary,
								trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
							)
						}
						DownloadSpeedSparkline(speedBytesPerSec = summary.speedBytesPerSec)
					}
				}
			}

			LazyColumn(
				modifier = Modifier
					.fillMaxWidth()
					.heightIn(max = 460.dp),
				verticalArrangement = Arrangement.spacedBy(8.dp)
			) {
				items(items = currentActiveTasks, key = { "active_${it.id}" }) { task ->
					val appName = task.appName.ifBlank {
						context.getAppName(task.packageName).ifBlank { task.packageName }
					}
					val statusLabel = when {
						task.isInstalling && task.isSaveOnly -> stringResource(R.string.queue_status_saving)
						task.isInstalling -> stringResource(R.string.queue_status_installing)
						task.isWaitingForInstall -> stringResource(R.string.queue_status_waiting_install)
						task.isResolvingLink && task.progress == 0L -> stringResource(R.string.queue_status_resolving_apkmirror)
						task.isQueued && task.progress == 0L -> stringResource(R.string.queue_status_waiting)
						task.total > 0L && task.progress > 0L -> {
							val pct = ((task.progress * 100) / task.total).toInt().coerceIn(0, 100)
							"${stringResource(R.string.downloading_update_percent, pct)} (${formatSizeMegabytes(task.progress)} / ${formatSizeMegabytes(task.total)})"
						}
						task.progress > 0L -> "${stringResource(R.string.queue_status_downloading)} (${formatSizeMegabytes(task.progress)})"
						else -> stringResource(R.string.queue_status_downloading)
					}
					Surface(
						modifier = Modifier.fillMaxWidth(),
						shape = RoundedCornerShape(18.dp),
						color = MaterialTheme.colorScheme.surfaceContainerHigh,
						border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
					) {
						Column(
							modifier = Modifier
								.fillMaxWidth()
								.padding(horizontal = 12.dp, vertical = 10.dp),
							verticalArrangement = Arrangement.spacedBy(8.dp)
						) {
							Row(
								modifier = Modifier.fillMaxWidth(),
								verticalAlignment = Alignment.CenterVertically,
								horizontalArrangement = Arrangement.spacedBy(10.dp)
							) {
								Box(
									modifier = Modifier
										.size(40.dp)
										.clip(RoundedCornerShape(10.dp))
										.background(MaterialTheme.colorScheme.surfaceContainerHighest),
									contentAlignment = Alignment.Center
								) {
									LoadingImageApp(task.packageName, Modifier.requiredSize(50.dp))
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
											text = appName,
											style = MaterialTheme.typography.bodyMedium,
											fontWeight = FontWeight.SemiBold,
											color = MaterialTheme.colorScheme.onSurface,
											maxLines = 1,
											overflow = TextOverflow.Ellipsis,
											modifier = Modifier.weight(1f, fill = false)
										)
										Icon(
											painter = painterResource(task.source.resourceId),
											contentDescription = null,
											tint = MaterialTheme.colorScheme.onSurfaceVariant,
											modifier = Modifier.size(13.dp)
										)
										if (task.version.isNotBlank()) {
											Text(
												text = task.version,
												style = MaterialTheme.typography.labelSmall,
												color = MaterialTheme.colorScheme.onSurfaceVariant,
												maxLines = 1
											)
										}
									}
									Text(
										text = statusLabel,
										style = MaterialTheme.typography.labelSmall,
										fontWeight = FontWeight.Medium,
										color = if (task.isQueued && task.progress == 0L && !task.isInstalling) {
											MaterialTheme.colorScheme.onSurfaceVariant
										} else {
											MaterialTheme.colorScheme.primary
										},
										maxLines = 1,
										overflow = TextOverflow.Ellipsis
									)
								}
								IconButton(
									onClick = { onCancelTask(task.id) },
									modifier = Modifier.minimumInteractiveComponentSize()
								) {
									Icon(
										imageVector = Icons.Filled.Close,
										contentDescription = "${stringResource(R.string.action_cancel)} $appName",
										tint = MaterialTheme.colorScheme.onSurfaceVariant,
										modifier = Modifier.size(18.dp)
									)
								}
							}
							if (!task.isQueued || task.isInstalling || task.progress > 0L) {
								if (!task.isInstalling && !task.isResolvingLink && task.total > 0L && task.progress > 0L) {
									LinearProgressIndicator(
										progress = { (task.progress.toFloat() / task.total).coerceIn(0f, 1f) },
										modifier = Modifier
											.fillMaxWidth()
											.height(5.dp)
											.clip(RoundedCornerShape(3.dp)),
										color = MaterialTheme.colorScheme.primary,
										trackColor = MaterialTheme.colorScheme.secondaryContainer
									)
								} else {
									LinearProgressIndicator(
										modifier = Modifier
											.fillMaxWidth()
											.height(5.dp)
											.clip(RoundedCornerShape(3.dp)),
										color = MaterialTheme.colorScheme.primary,
										trackColor = MaterialTheme.colorScheme.secondaryContainer
									)
								}
							}
						}
					}
				}

				if (currentCompletedTasks.isNotEmpty()) {
					item(key = "completed_header") {
						Text(
							text = "${stringResource(R.string.queue_section_completed)} (${currentCompletedTasks.size})",
							style = MaterialTheme.typography.labelLarge,
							fontWeight = FontWeight.SemiBold,
							color = MaterialTheme.colorScheme.onSurfaceVariant,
							modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
						)
					}
					items(items = currentCompletedTasks, key = { "done_${it.id}" }) { done ->
						val appName = done.appName.ifBlank {
							context.getAppName(done.packageName).ifBlank { done.packageName }
						}
						Surface(
							modifier = Modifier.fillMaxWidth(),
							shape = RoundedCornerShape(14.dp),
							color = MaterialTheme.colorScheme.surfaceContainer
						) {
							Row(
								modifier = Modifier
									.fillMaxWidth()
									.padding(horizontal = 12.dp, vertical = 8.dp),
								verticalAlignment = Alignment.CenterVertically,
								horizontalArrangement = Arrangement.spacedBy(10.dp)
							) {
								Box(
									modifier = Modifier
										.size(32.dp)
										.clip(RoundedCornerShape(8.dp))
										.background(MaterialTheme.colorScheme.surfaceContainerHigh),
									contentAlignment = Alignment.Center
								) {
									LoadingImageApp(done.packageName, Modifier.requiredSize(40.dp))
								}
								Column(modifier = Modifier.weight(1f)) {
									Text(
										text = appName,
										style = MaterialTheme.typography.bodySmall,
										fontWeight = FontWeight.SemiBold,
										color = MaterialTheme.colorScheme.onSurface,
										maxLines = 1,
										overflow = TextOverflow.Ellipsis
									)
									if (done.version.isNotBlank()) {
										Text(
											text = done.version,
											style = MaterialTheme.typography.labelSmall,
											color = MaterialTheme.colorScheme.onSurfaceVariant,
											maxLines = 1
										)
									}
								}
								Surface(
									shape = CircleShape,
									color = ApkUpTheme.colors.successContainer
								) {
									Row(
										modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
										verticalAlignment = Alignment.CenterVertically,
										horizontalArrangement = Arrangement.spacedBy(4.dp)
									) {
										Icon(
											imageVector = Icons.Filled.Check,
											contentDescription = null,
											tint = ApkUpTheme.colors.onSuccessContainer,
											modifier = Modifier.size(12.dp)
										)
										Text(
											text = stringResource(R.string.queue_item_completed),
											style = MaterialTheme.typography.labelSmall,
											fontWeight = FontWeight.SemiBold,
											color = ApkUpTheme.colors.onSuccessContainer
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
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun UpdatesSourceFilterRow(
	totalCount: Int,
	sourceCounts: Map<Source, Int>,
	selectedSource: String?,
	onSelectSource: (String?) -> Unit
) {
	val isAccessibleUi = ApkUpTheme.isAccessibleUi
	val isLargeText = isAccessibleUi || ApkUpTheme.isLargeFontScale
	val chipsContent: @Composable () -> Unit = {
		val allSelected = selectedSource == null
		FilterChip(
			selected = allSelected,
			onClick = { onSelectSource(null) },
			modifier = if (isLargeText) Modifier.heightIn(min = 48.dp) else Modifier,
			label = {
				Row(
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(6.dp)
				) {
					Text(
						text = stringResource(R.string.apps_filter_all),
						style = if (isAccessibleUi) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelSmall,
						fontWeight = if (allSelected) FontWeight.Bold else FontWeight.Medium
					)
					Surface(
						shape = CircleShape,
						color = if (allSelected) MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.16f)
						else MaterialTheme.colorScheme.surfaceContainerHighest
					) {
						Text(
							text = totalCount.toString(),
							style = MaterialTheme.typography.labelSmall.copy(fontSize = if (isAccessibleUi) 12.sp else 10.sp),
							fontWeight = FontWeight.Bold,
							color = if (allSelected) MaterialTheme.colorScheme.onSecondaryContainer
							else MaterialTheme.colorScheme.onSurfaceVariant,
							modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
						)
					}
				}
			},
			leadingIcon = if (allSelected) {
				{
					Icon(
						imageVector = Icons.Filled.Check,
						contentDescription = null,
						modifier = Modifier.size(13.dp)
					)
				}
			} else null,
			shape = CircleShape,
			border = if (isAccessibleUi) {
				FilterChipDefaults.filterChipBorder(
					enabled = true,
					selected = allSelected,
					borderColor = MaterialTheme.colorScheme.outline,
					selectedBorderColor = MaterialTheme.colorScheme.primary,
					borderWidth = 1.5.dp,
					selectedBorderWidth = 1.5.dp
				)
			} else null,
			colors = FilterChipDefaults.filterChipColors(
				selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
				selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer,
				selectedLeadingIconColor = MaterialTheme.colorScheme.onSecondaryContainer,
				containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
				labelColor = MaterialTheme.colorScheme.onSurfaceVariant
			)
		)

		sourceCounts.forEach { (source, count) ->
			if (count > 0) {
				val isSelected = selectedSource == source.name
				FilterChip(
					selected = isSelected,
					onClick = { onSelectSource(if (isSelected) null else source.name) },
					modifier = if (isLargeText) Modifier.heightIn(min = 48.dp) else Modifier,
					label = {
						Row(
							verticalAlignment = Alignment.CenterVertically,
							horizontalArrangement = Arrangement.spacedBy(6.dp)
						) {
							Text(
								text = sourceName(source),
								style = if (isAccessibleUi) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelSmall,
								fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
							)
							Surface(
								shape = CircleShape,
								color = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.16f)
								else MaterialTheme.colorScheme.surfaceContainerHighest
							) {
								Text(
									text = count.toString(),
									style = MaterialTheme.typography.labelSmall.copy(fontSize = if (isAccessibleUi) 12.sp else 10.sp),
									fontWeight = FontWeight.Bold,
									color = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer
									else MaterialTheme.colorScheme.onSurfaceVariant,
									modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
								)
							}
						}
					},
					leadingIcon = if (isSelected) {
						{
							Icon(
								imageVector = Icons.Filled.Check,
								contentDescription = null,
								modifier = Modifier.size(13.dp)
							)
						}
					} else {
						{
							Icon(
								painter = painterResource(source.resourceId),
								contentDescription = null,
								modifier = Modifier.size(13.dp),
								tint = MaterialTheme.colorScheme.onSurfaceVariant
							)
						}
					},
					shape = CircleShape,
					border = if (isAccessibleUi) {
						FilterChipDefaults.filterChipBorder(
							enabled = true,
							selected = isSelected,
							borderColor = MaterialTheme.colorScheme.outline,
							selectedBorderColor = MaterialTheme.colorScheme.primary,
							borderWidth = 1.5.dp,
							selectedBorderWidth = 1.5.dp
						)
					} else null,
					colors = FilterChipDefaults.filterChipColors(
						selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
						selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer,
						selectedLeadingIconColor = MaterialTheme.colorScheme.onSecondaryContainer,
						containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
						labelColor = MaterialTheme.colorScheme.onSurfaceVariant
					)
				)
			}
		}
	}
	if (isAccessibleUi) {
		androidx.compose.foundation.layout.FlowRow(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = 12.dp, vertical = 4.dp),
			horizontalArrangement = Arrangement.spacedBy(8.dp),
			verticalArrangement = Arrangement.spacedBy(8.dp)
		) {
			chipsContent()
		}
	} else {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.horizontalScroll(rememberScrollState())
				.padding(horizontal = 12.dp, vertical = 4.dp),
			horizontalArrangement = Arrangement.spacedBy(6.dp),
			verticalAlignment = Alignment.CenterVertically
		) {
			chipsContent()
		}
	}
}

@Composable
private fun LastCheckedStatusBanner(
	lastCheckedAtMillis: Long?,
	historyCount: Int = 0,
	onOpenHistory: (() -> Unit)? = null
) {
	val hasLastChecked = lastCheckedAtMillis != null && lastCheckedAtMillis > 0L
	val statusText = if (hasLastChecked) {
		val now = System.currentTimeMillis()
		val elapsedMinutes = ((now - lastCheckedAtMillis).coerceAtLeast(0L)) / 60_000L
		when {
			elapsedMinutes < 1L -> stringResource(R.string.updates_last_checked_just_now)
			elapsedMinutes < 60L -> stringResource(R.string.updates_last_checked_minutes, elapsedMinutes.toInt())
			elapsedMinutes < 1440L -> stringResource(R.string.updates_last_checked_hours, (elapsedMinutes / 60L).toInt())
			else -> stringResource(R.string.updates_last_checked_days, (elapsedMinutes / 1440L).toInt())
		}
	} else null

	Row(
		modifier = Modifier
			.fillMaxWidth()
			.horizontalScroll(rememberScrollState())
			.padding(horizontal = 14.dp, vertical = 2.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(8.dp)
	) {
		if (statusText != null) {
			Surface(
				shape = CircleShape,
				color = MaterialTheme.colorScheme.surfaceContainerHigh
			) {
				Text(
					text = statusText,
					modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
					style = MaterialTheme.typography.labelSmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
					maxLines = 1
				)
			}
		}
		if (historyCount > 0 && onOpenHistory != null) {
			ApkUpActionSurface(
				onClick = onOpenHistory,
				modifier = Modifier.minimumInteractiveComponentSize(),
				shape = CircleShape,
				color = MaterialTheme.colorScheme.secondaryContainer
			) {
				Row(
					modifier = Modifier.padding(horizontal = 11.dp, vertical = 4.dp),
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(5.dp)
				) {
					Icon(
						imageVector = Icons.Rounded.History,
						contentDescription = null,
						tint = MaterialTheme.colorScheme.onSecondaryContainer,
						modifier = Modifier.size(13.dp)
					)
					Text(
						text = stringResource(R.string.updates_recent_history_pill, historyCount),
						style = MaterialTheme.typography.labelSmall,
						fontWeight = FontWeight.SemiBold,
						color = MaterialTheme.colorScheme.onSecondaryContainer,
						maxLines = 1
					)
					Icon(
						imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
						contentDescription = null,
						tint = MaterialTheme.colorScheme.onSecondaryContainer,
						modifier = Modifier.size(12.dp)
					)
				}
			}
		}
	}
}

@Composable
private fun UpdateCheckProgressBar(
	checkedApps: Int? = null,
	totalApps: Int? = null,
	activeSourceName: String? = null,
	activeSources: List<String> = emptyList(),
	sourceCounts: Map<Source, Int> = emptyMap(),
	sourceErrors: Map<String, String> = emptyMap()
) {
	val resources = LocalResources.current
	val resolvedActiveSource = when {
		activeSourceName.isNullOrBlank() -> null
		activeSourceName.equals("Google Play", ignoreCase = true) ||
			activeSourceName.equals("Play", ignoreCase = true) -> stringResource(R.string.source_play)
		activeSourceName.equals("APKMirror", ignoreCase = true) -> stringResource(R.string.source_apkmirror)
		else -> activeSourceName
	}
	val checkProgressPercent = if (checkedApps != null && totalApps != null && totalApps > 0) {
		val completed = checkedApps.coerceIn(0, totalApps)
		((completed * 100) / totalApps).coerceIn(0, 100)
	} else {
		null
	}
	val indeterminateCheckText = if (!resolvedActiveSource.isNullOrBlank()) {
		stringResource(R.string.updates_checking_source, resolvedActiveSource)
	} else {
		stringResource(R.string.updates_checking)
	}
	Surface(
		color = MaterialTheme.colorScheme.surfaceContainerLow,
		shape = MaterialTheme.shapes.large,
		border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
		modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
	) {
		Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
			ThrottledProgressAnnouncementRegion(
				progressPercent = checkProgressPercent,
				phase = resolvedActiveSource ?: "update_check",
				formatProgress = { milestone ->
					if (!resolvedActiveSource.isNullOrBlank()) {
						resources.getString(R.string.a11y_update_check_progress_source, resolvedActiveSource, milestone)
					} else {
						resources.getString(R.string.a11y_update_check_progress, milestone)
					}
				},
				indeterminateMessage = indeterminateCheckText,
				mode = LiveRegionMode.Polite
			)
			if (checkedApps != null && totalApps != null && totalApps > 0) {
				val completed = checkedApps.coerceIn(0, totalApps - 1)
				val progressLabel = stringResource(R.string.updates_checking_apps, completed, totalApps)
				Row(
					modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
					horizontalArrangement = Arrangement.spacedBy(10.dp),
					verticalAlignment = Alignment.CenterVertically
				) {
					ApkUpExpressiveLoadingIndicator(
						modifier = Modifier.size(28.dp),
						contentDescription = null
					)
					Text(
						text = progressLabel,
						style = MaterialTheme.typography.labelMedium,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
						modifier = Modifier.weight(1f)
					)
					if (!resolvedActiveSource.isNullOrBlank()) {
						Text(
							text = stringResource(R.string.updates_checking_source, resolvedActiveSource),
							style = MaterialTheme.typography.labelSmall,
							fontWeight = FontWeight.SemiBold,
							color = MaterialTheme.colorScheme.primary,
							maxLines = 1
						)
					}
				}
				ApkUpWavyLinearProgressIndicator(
					progress = if (completed > 0) ({ completed.toFloat() / totalApps }) else null,
					modifier = Modifier.fillMaxWidth(),
					color = MaterialTheme.colorScheme.primary,
					trackColor = MaterialTheme.colorScheme.secondaryContainer,
					contentDescription = progressLabel
				)
			} else {
				val checkingLabel = stringResource(R.string.updates_checking)
				Row(
					modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
					horizontalArrangement = Arrangement.spacedBy(10.dp),
					verticalAlignment = Alignment.CenterVertically
				) {
					ApkUpExpressiveLoadingIndicator(
						modifier = Modifier.size(28.dp),
						contentDescription = null
					)
					Text(
						text = checkingLabel,
						style = MaterialTheme.typography.labelMedium,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
						modifier = Modifier.weight(1f)
					)
					if (!resolvedActiveSource.isNullOrBlank()) {
						Text(
							text = stringResource(R.string.updates_checking_source, resolvedActiveSource),
							style = MaterialTheme.typography.labelSmall,
							fontWeight = FontWeight.SemiBold,
							color = MaterialTheme.colorScheme.primary,
							maxLines = 1
						)
					}
				}
				ApkUpWavyLinearProgressIndicator(
					progress = null,
					modifier = Modifier.fillMaxWidth(),
					color = MaterialTheme.colorScheme.primary,
					trackColor = MaterialTheme.colorScheme.secondaryContainer,
					contentDescription = indeterminateCheckText
				)
			}

			val effectiveSources = if (activeSources.isNotEmpty()) activeSources else listOfNotNull(resolvedActiveSource)
			if (effectiveSources.isNotEmpty()) {
				val scanStatuses = effectiveSources.map { source ->
					val isScanning = activeSourceName?.contains(source, ignoreCase = true) == true || activeSourceName == source
					val count = sourceCounts.entries.firstOrNull { it.key.toString().contains(source, ignoreCase = true) }?.value ?: 0
					val isError = sourceErrors.keys.any { errKey ->
						errKey.equals(source, ignoreCase = true) ||
							errKey.contains(source, ignoreCase = true) ||
							source.contains(errKey, ignoreCase = true)
					}
					ScanSourceStatus(name = source, isScanning = isScanning, updateCount = count, isError = isError)
				}
				Spacer(Modifier.height(8.dp))
				MultiSourceScanTray(statuses = scanStatuses)
			}
		}
	}
}

@Composable
private fun DownloadSpeedSparkline(
	speedBytesPerSec: Long,
	modifier: Modifier = Modifier
) {
	val samples = remember { androidx.compose.runtime.mutableStateListOf<Float>() }
	LaunchedEffect(speedBytesPerSec) {
		if (speedBytesPerSec > 0L) {
			samples.add(speedBytesPerSec.toFloat())
			if (samples.size > 24) {
				samples.removeAt(0)
			}
		}
	}
	if (samples.size < 2) return
	val lineColor = MaterialTheme.colorScheme.primary
	val fillColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
	val linePath = remember { Path() }
	val fillPath = remember { Path() }
	Canvas(
		modifier = modifier
			.fillMaxWidth()
			.height(20.dp)
	) {
		val maxVal = (samples.maxOrNull() ?: 1f).coerceAtLeast(1f)
		val stepX = if (samples.size > 1) size.width / (samples.size - 1).toFloat() else size.width
		linePath.rewind()
		fillPath.rewind()
		samples.forEachIndexed { idx, value ->
			val x = idx * stepX
			val norm = (value / maxVal).coerceIn(0f, 1f)
			val y = size.height - (norm * (size.height - 4.dp.toPx()) + 2.dp.toPx())
			if (idx == 0) {
				linePath.moveTo(x, y)
				fillPath.moveTo(x, size.height)
				fillPath.lineTo(x, y)
			} else {
				linePath.lineTo(x, y)
				fillPath.lineTo(x, y)
			}
		}
		fillPath.lineTo(size.width, size.height)
		fillPath.close()
		drawPath(path = fillPath, color = fillColor)
		drawPath(
			path = linePath,
			color = lineColor,
			style = Stroke(width = 1.75.dp.toPx(), cap = StrokeCap.Round)
		)
	}
}

@Composable
private fun StaggeredCascadeItem(
	index: Int,
	modifier: Modifier = Modifier,
	content: @Composable () -> Unit
) {
	val isReducedMotion = ApkUpTheme.isReducedMotion
	val shouldAnimate = !isReducedMotion && index < 12
	val progress = remember { Animatable(if (shouldAnimate) 0f else 1f) }
	LaunchedEffect(isReducedMotion) {
		if (isReducedMotion) {
			progress.snapTo(1f)
		} else if (progress.value < 1f) {
			kotlinx.coroutines.delay(index * 25L)
			progress.animateTo(
				targetValue = 1f,
				animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
			)
		}
	}
	Box(
		modifier = modifier.graphicsLayer {
			val p = progress.value
			alpha = p
			translationY = (1f - p) * 16.dp.toPx()
		}
	) {
		content()
	}
}

@Composable
private fun LiveInstallStepperPill(
	liveTask: DownloadTaskState?,
	isCachedReady: Boolean,
	isInstalling: Boolean,
	isQueued: Boolean,
	modifier: Modifier = Modifier
) {
	val activeStage = when {
		liveTask?.isInstalling == true -> 3
		liveTask?.isWaitingForInstall == true || isCachedReady || (liveTask != null && liveTask.total > 0L && liveTask.progress >= liveTask.total) -> 2
		liveTask != null && !liveTask.isQueued && !liveTask.isResolvingLink -> 1
		isInstalling && liveTask == null -> 3
		isQueued -> 0
		else -> 0
	}
	val steps = listOf(
		stringResource(R.string.updates_step_check),
		stringResource(R.string.updates_step_download),
		"${stringResource(R.string.updates_step_verify)} ✓",
		stringResource(R.string.updates_step_install)
	)
	Surface(
		shape = CircleShape,
		color = MaterialTheme.colorScheme.surfaceContainerHigh,
		modifier = modifier.fillMaxWidth()
	) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = 8.dp, vertical = 4.dp),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.SpaceBetween
		) {
			steps.forEachIndexed { idx, label ->
				val isCompleted = idx < activeStage
				val isCurrent = idx == activeStage
				val textColor = when {
					isCompleted -> ApkUpTheme.colors.success
					isCurrent -> MaterialTheme.colorScheme.primary
					else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
				}
				Text(
					text = label,
					style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
					fontWeight = if (isCurrent || isCompleted) FontWeight.Bold else FontWeight.Normal,
					color = textColor,
					maxLines = 1,
					softWrap = false,
					overflow = TextOverflow.Ellipsis,
					modifier = Modifier.weight(1f, fill = false)
				)
				if (idx < steps.lastIndex) {
					Text(
						text = "→",
						style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
						color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
					)
				}
			}
		}
	}
}

@Composable
private fun TrustShieldBadge(
	isVerified: Boolean,
	contentDescription: String? = null,
	modifier: Modifier = Modifier
) {
	val isReducedMotion = ApkUpTheme.isReducedMotion
	val flipAngle = remember { Animatable(if (isVerified) 180f else 0f) }
	LaunchedEffect(isVerified, isReducedMotion) {
		val target = if (isVerified) 180f else 0f
		if (isReducedMotion) {
			flipAngle.snapTo(target)
		} else {
			flipAngle.animateTo(
				targetValue = target,
				animationSpec = spring(dampingRatio = 0.65f, stiffness = 360f)
			)
		}
	}
	val showVerified by remember { androidx.compose.runtime.derivedStateOf { flipAngle.value >= 90f } }
	val tint by animateColorAsState(
		targetValue = if (showVerified) ApkUpTheme.colors.success else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
		animationSpec = tween(if (isReducedMotion) 60 else 200),
		label = "TrustShieldTint"
	)
	Icon(
		imageVector = if (showVerified) Icons.Rounded.VerifiedUser else Icons.Outlined.Shield,
		contentDescription = contentDescription,
		tint = tint,
		modifier = modifier
			.size(14.dp)
			.graphicsLayer {
				rotationY = if (showVerified) flipAngle.value - 180f else flipAngle.value
			}
	)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MissingPreDownloadHashBadge(
	modifier: Modifier = Modifier
) {
	val hint = stringResource(R.string.updates_missing_prehash_hint)
	val tooltipState = rememberTooltipState(isPersistent = false)
	val scope = rememberCoroutineScope()
	TooltipBox(
		positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
		tooltip = {
			PlainTooltip {
				Text(text = hint)
			}
		},
		state = tooltipState,
		modifier = modifier
	) {
		Box(
			modifier = Modifier
				.then(if (ApkUpTheme.isAccessibleUi) Modifier.minimumInteractiveComponentSize() else Modifier.defaultMinSize(minWidth = 24.dp, minHeight = 24.dp))
				.clip(CircleShape)
				.clickable(role = Role.Button, onClickLabel = hint) {
					scope.launch { tooltipState.show() }
				}
				.padding(2.dp),
			contentAlignment = Alignment.Center
		) {
			Icon(
				imageVector = Icons.Outlined.Shield,
				contentDescription = hint,
				tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
				modifier = Modifier.size(14.dp)
			)
		}
	}
}

private fun sourceTrackerKey(source: Source): String? = when (source) {
	ApkMirrorSource -> "ApkMirror"
	GitHubSource -> GitHubSource.name
	GitLabSource -> GitLabSource.name
	CodebergSource -> CodebergSource.name
	else -> null
}

private fun computeSourceCooldownTargetMillis(
	source: Source,
	healthEntries: Map<String, com.apkup.util.SourceHealthEntry>
): Long {
	val trackerKey = sourceTrackerKey(source) ?: return 0L
	val trackedEntry = healthEntries[trackerKey] ?: return 0L
	return trackedEntry.activeCountdownTargetMillis()
}

@Composable
private fun SourceIconWithCooldown(
	source: Source,
	cooldownTargetMillis: Long = 0L,
	modifier: Modifier = Modifier
) {
	val remainingSeconds = com.apkup.ui.component.rememberCountdownRemainingSeconds(cooldownTargetMillis).toInt()
	val maxWindowSeconds = if (source == ApkMirrorSource) 600f else 3600f
	val ringColor = MaterialTheme.colorScheme.primary
	val ringModifier = if (remainingSeconds > 0) {
		val fraction = (remainingSeconds / maxWindowSeconds).coerceIn(0.05f, 1f)
		modifier
			.size(15.dp)
			.then(
				Modifier.drawBehind {
					drawArc(
						color = ringColor.copy(alpha = 0.2f),
						startAngle = 0f,
						sweepAngle = 360f,
						useCenter = false,
						style = Stroke(width = 1.4.dp.toPx())
					)
					drawArc(
						color = ringColor,
						startAngle = -90f,
						sweepAngle = 360f * fraction,
						useCenter = false,
						style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round)
					)
				}
			)
	} else {
		modifier.size(11.dp)
	}
	Box(
		modifier = ringModifier,
		contentAlignment = Alignment.Center
	) {
		Icon(
			painter = painterResource(source.resourceId),
			contentDescription = null,
			tint = MaterialTheme.colorScheme.onSurfaceVariant,
			modifier = Modifier.size(11.dp)
		)
	}
}

@Composable
private fun UpdatesList(
	viewModel: UpdatesViewModel,
	appsViewModel: AppsViewModel = koinViewModel(),
	settingsViewModel: SettingsViewModel = koinViewModel(),
	repoMappingManager: RepoMappingManager = koinInject(),
	updates: List<AppUpdate>,
	scrollResetKey: Any = Unit,
	activeTasksMap: Map<Int, DownloadTaskState> = emptyMap(),
	readyUpdateIds: Set<Int> = emptySet(),
	failedUpdates: Map<String, UpdateFailure> = emptyMap(),
	highlightedFailurePackage: String? = null,
	jumpTargetPackage: String? = null,
	jumpToErrorTick: Int = 0,
	extraBottomPadding: androidx.compose.ui.unit.Dp = 0.dp,
	handler: UriHandler,
	modifier: Modifier,
	onRequestInstall: (AppUpdate) -> Unit,
	onRequestSaveApk: (AppUpdate) -> Unit,
	isSelectionMode: Boolean = false,
	selectedUpdateIds: Set<Int> = emptySet(),
	onToggleSelection: (Int) -> Unit = {}
) {
	var selectedPackageName by remember { mutableStateOf<String?>(null) }
	val selectedUpdate = updates.find { it.packageName == selectedPackageName }
	var linkRepoTarget by remember { mutableStateOf<AppUpdate?>(null) }
	var showFDroidReposSheet by rememberSaveable { mutableStateOf(false) }
	var showApkMirrorSheet by rememberSaveable { mutableStateOf(false) }
	var pinSourceTarget by remember { mutableStateOf<AppUpdate?>(null) }
	val haptic = LocalHapticFeedback.current
	val gridState = rememberLazyGridState()
	var lastScrollResetKey by remember { mutableStateOf(scrollResetKey) }
	LaunchedEffect(scrollResetKey) {
		if (lastScrollResetKey != scrollResetKey) {
			lastScrollResetKey = scrollResetKey
			gridState.scrollToItem(0)
		}
	}
	LaunchedEffect(jumpToErrorTick, jumpTargetPackage) {
		if (jumpToErrorTick > 0) {
			val targetPkg = jumpTargetPackage
			val idx = if (!targetPkg.isNullOrBlank()) {
				updates.indexOfFirst { it.packageName == targetPkg }
			} else {
				updates.indexOfFirst { isUpdateFailed(it, failedUpdates) }
			}
			if (idx >= 0) {
				gridState.animateScrollToItem(idx)
			}
		}
	}

	BoxWithConstraints(modifier) {
		val isAccessibleList = ApkUpTheme.isAccessibleUi
		val columns = updateGridColumnCount(
			availableWidthDp = maxWidth.value,
			compact = false,
			forceAccessibleSingleColumn = isAccessibleList
		)
		val healthEntries by SourceHealthTracker.entriesFlow.collectAsStateWithLifecycle()
		val listContext = LocalContext.current
		LazyVerticalGrid(
			columns = GridCells.Fixed(columns),
			state = gridState,
			modifier = Modifier.fillMaxSize(),
			contentPadding = PaddingValues(
				start = NormalUpdateCardLayout.gridHorizontalPaddingDp.dp,
				top = NormalUpdateCardLayout.gridTopPaddingDp.dp,
				end = NormalUpdateCardLayout.gridHorizontalPaddingDp.dp,
				bottom = if (isAccessibleList) 24.dp else (NormalUpdateCardLayout.gridBottomPaddingDp.dp + extraBottomPadding)
			),
			verticalArrangement = Arrangement.spacedBy(if (isAccessibleList) 12.dp else NormalUpdateCardLayout.gridSpacingDp.dp),
			horizontalArrangement = Arrangement.spacedBy(NormalUpdateCardLayout.gridSpacingDp.dp)
		) {
			gridItemsIndexed(
				items = updates,
				key = { _, u -> u.id },
				contentType = { _, _ -> "update_card" }
			) { index, update ->
				val context = listContext
				val cooldownTargetMillis = computeSourceCooldownTargetMillis(update.source, healthEntries)
				val liveTask = activeTasksMap[update.id]
					?: activeTasksMap.values.firstOrNull { it.packageName == update.packageName }
				val isCachedReady = update.id in readyUpdateIds || update.alternativeUpdates.any { it.id in readyUpdateIds }
				val isFailed = isUpdateFailed(update, failedUpdates)
				val isFailureHighlighted = highlightedFailurePackage == update.packageName
				val effInstalling = liveTask?.let { it.isInstalling || !it.isQueued } ?: update.isInstalling
				val effQueued = liveTask?.isQueued ?: update.isQueued
				val isSelectable = !effInstalling && !effQueued
				val isSelected = update.id in selectedUpdateIds
				val canUninstall = !update.isWatchedApp() &&
					update.installOrigin != InstallOrigin.SYSTEM &&
					update.canUninstall
				val hasLauncherIntent = !update.isWatchedApp() && update.hasLauncherIntent
				val repoBinding = remember(update.packageName, linkRepoTarget) {
					repoMappingManager.getBinding(update.packageName)
				}
				val externalSourceLabel: String?
				val externalSourceIconRes: Int?
				val onOpenExternalSource: (() -> Unit)?
				when {
					repoBinding != null -> {
						externalSourceLabel = stringResource(
							when {
								repoBinding.isCodeberg -> R.string.repo_view_on_codeberg
								repoBinding.isGitLab -> R.string.repo_view_on_gitlab
								else -> R.string.repo_view_on_github
							}
						)
						externalSourceIconRes = when {
							repoBinding.isCodeberg -> R.drawable.ic_codeberg
							repoBinding.isGitLab -> R.drawable.ic_gitlab
							else -> R.drawable.ic_github
						}
						onOpenExternalSource = { context.openUrl(repoBinding.webUrl) }
					}
					!update.isWatchedApp() && update.installOrigin == InstallOrigin.PLAY_STORE -> {
						externalSourceLabel = stringResource(R.string.apps_context_store)
						externalSourceIconRes = R.drawable.ic_play
						onOpenExternalSource = { context.openAppInPlayStore(update.packageName) }
					}
					else -> {
						externalSourceLabel = null
						externalSourceIconRes = null
						onOpenExternalSource = null
					}
				}
				StaggeredCascadeItem(
					index = index,
					modifier = Modifier.animateItem()
				) {
					UpdateCard(
						update = update,
						liveTask = liveTask,
						cooldownTargetMillis = cooldownTargetMillis,
						isCachedReady = isCachedReady,
						isFailed = isFailed,
						isFailureHighlighted = isFailureHighlighted,
						isSelectionMode = isSelectionMode,
						isSelected = isSelected,
						isSelectable = isSelectable,
						canUninstall = canUninstall,
						hasLauncherIntent = hasLauncherIntent,
						externalSourceLabel = externalSourceLabel,
						externalSourceIconRes = externalSourceIconRes,
						onSelect = {
							if (isSelectionMode) {
								if (isSelectable) onToggleSelection(update.id)
							} else {
								selectedPackageName = update.packageName
							}
						},
						onLongPress = {
							if (isSelectable) {
								haptic.performHapticFeedback(HapticFeedbackType.LongPress)
								onToggleSelection(update.id)
							}
						},
						onInstall = {
							onRequestInstall(update)
						},
						onUninstall = {
							context.requestAppUninstall(update.packageName)
						},
						onOpenApp = {
							val launchIntent = context.packageManager.getLaunchIntentForPackage(update.packageName)
							if (launchIntent != null) {
								launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
								runCatching { context.startActivity(launchIntent) }
									.onFailure { context.openAppSystemSettings(update.packageName) }
							} else {
								context.openAppSystemSettings(update.packageName)
							}
						},
						onOpenAppInfo = {
							context.openAppSystemSettings(update.packageName)
						},
						onOpenExternalSource = onOpenExternalSource,
						onOpenLinkRepo = {
							linkRepoTarget = update
						},
						onIgnoreVersion = {
							if (update.isWatchedApp()) {
								viewModel.markWatchedAppSeen(update)
							} else {
								viewModel.ignoreVersion(update.id)
							}
						},
						onIgnoreApp = {
							viewModel.ignoreAppPermanently(update.packageName)
							appsViewModel.refresh(false)
						},
						onSourceBadgeClick = {
							when (update.source) {
								GitHubSource, GitLabSource, CodebergSource -> linkRepoTarget = update
								FDroidSource, IzzyOnDroidSource, CustomFDroidSource -> showFDroidReposSheet = true
								ApkMirrorSource -> showApkMirrorSheet = true
								PlaySource -> pinSourceTarget = update
								else -> pinSourceTarget = update
							}
						},
						onMultiSourceBadgeClick = {
							selectedPackageName = update.packageName
						}
					)
				}
			}
		}
	}

	selectedUpdate?.let { update ->
		val detailContext = LocalContext.current
		val pinnedAppSources by viewModel.pinnedAppSourcesFlow.collectAsStateWithLifecycle()
		val detailCanUninstall = !update.isWatchedApp() &&
			update.installOrigin != InstallOrigin.SYSTEM &&
			update.canUninstall
		UpdateDetailsSheet(
			update = update,
			activeTasksMap = activeTasksMap,
			isCachedReady = update.id in readyUpdateIds || update.alternativeUpdates.any { it.id in readyUpdateIds },
			readyUpdateIds = readyUpdateIds,
			pinnedSourceKey = pinnedAppSources[update.packageName],
			canUninstall = detailCanUninstall,
			onTogglePinSource = { key -> viewModel.pinAppSource(update.packageName, key) },
			onDismiss = { selectedPackageName = null },
			onInstallVariant = { chosen ->
				onRequestInstall(chosen)
				if (chosen.isBrowserOnlyUpdate) {
					selectedPackageName = null
				}
			},
			onSaveApkVariant = { chosen ->
				onRequestSaveApk(chosen)
			},
			onIgnoreVersion = { versionId ->
				if (update.isWatchedApp()) {
					viewModel.markWatchedAppSeen(update)
				} else {
					viewModel.ignoreVersion(versionId)
				}
				selectedPackageName = null
			},
			onIgnoreAppPermanently = { packageName ->
				viewModel.ignoreAppPermanently(packageName)
				appsViewModel.refresh(false)
				selectedPackageName = null
			},
			onSnoozeUpdate = { chosen, durationMillis ->
				viewModel.snoozeUpdate(chosen, durationMillis)
				selectedPackageName = null
			},
			onUninstallApp = { packageName ->
				selectedPackageName = null
				detailContext.requestAppUninstall(packageName)
			}
		)
	}

	linkRepoTarget?.let { target ->
		LinkRepoDialog(
			packageName = target.packageName,
			appName = target.name.ifBlank { target.packageName },
			onDismiss = { linkRepoTarget = null }
		)
	}

	if (showFDroidReposSheet) {
		val installedApps by appsViewModel.state().collectAsStateWithLifecycle()
		val installedPackages = remember(installedApps) {
			installedApps.apps().mapTo(HashSet()) { it.packageName }
		}
		val fdroidRepos by settingsViewModel.fdroidReposFlow.collectAsStateWithLifecycle()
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

	pinSourceTarget?.let { target ->
		val pinnedAppSources by viewModel.pinnedAppSourcesFlow.collectAsStateWithLifecycle()
		PinAppSourceBottomSheet(
			appName = target.name.ifBlank { target.packageName },
			currentPinnedKey = pinnedAppSources[target.packageName],
			onSelectSourceKey = { selectedKey ->
				viewModel.pinAppSource(target.packageName, selectedKey)
			},
			onDismiss = { pinSourceTarget = null },
			currentPreReleaseOverride = appsViewModel.getAppPreReleaseOverride(target.packageName),
			onSelectPreReleaseOverride = { mode ->
				appsViewModel.setAppPreReleaseOverride(target.packageName, mode)
			}
		)
	}
}

internal fun resolveErrorBannerTargetPage(
	currentPage: Int,
	delta: Int,
	pageCount: Int
): Int? {
	if (pageCount <= 1) return null
	val target = (currentPage + delta).coerceIn(0, pageCount - 1)
	return target.takeIf { it != currentPage }
}

internal enum class UpdateCardMenuActionType {
	SELECT,
	OPEN_APP,
	APP_INFO,
	OPEN_EXTERNAL_SOURCE,
	LINK_REPO,
	IGNORE_VERSION,
	IGNORE_APP,
	UNINSTALL
}

internal data class UpdateCardMenuActionSpec(
	val type: UpdateCardMenuActionType,
	val enabled: Boolean,
	val isDestructive: Boolean = false
)

internal fun buildUpdateCardMenuActions(
	isWatchedApp: Boolean,
	hasLauncherIntent: Boolean,
	hasExternalSourceLink: Boolean,
	canUninstall: Boolean,
	isBusy: Boolean,
	isSelectable: Boolean = !isBusy,
	isSelectionMode: Boolean = false
): List<UpdateCardMenuActionSpec> = buildList {
	if (isSelectable && !isSelectionMode) {
		add(UpdateCardMenuActionSpec(UpdateCardMenuActionType.SELECT, enabled = true))
	}
	if (!isWatchedApp && hasLauncherIntent) {
		add(UpdateCardMenuActionSpec(UpdateCardMenuActionType.OPEN_APP, enabled = true))
	}
	if (!isWatchedApp) {
		add(UpdateCardMenuActionSpec(UpdateCardMenuActionType.APP_INFO, enabled = true))
	}
	if (hasExternalSourceLink) {
		add(UpdateCardMenuActionSpec(UpdateCardMenuActionType.OPEN_EXTERNAL_SOURCE, enabled = true))
	}
	add(UpdateCardMenuActionSpec(UpdateCardMenuActionType.LINK_REPO, enabled = true))
	add(UpdateCardMenuActionSpec(UpdateCardMenuActionType.IGNORE_VERSION, enabled = !isBusy))
	if (!isWatchedApp) {
		add(UpdateCardMenuActionSpec(UpdateCardMenuActionType.IGNORE_APP, enabled = !isBusy))
	}
	if (canUninstall && !isWatchedApp) {
		add(
			UpdateCardMenuActionSpec(
				type = UpdateCardMenuActionType.UNINSTALL,
				enabled = !isBusy,
				isDestructive = true
			)
		)
	}
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun UpdateCard(
	update: AppUpdate,
	liveTask: DownloadTaskState? = null,
	cooldownTargetMillis: Long = 0L,
	isCachedReady: Boolean = false,
	isFailed: Boolean = false,
	isFailureHighlighted: Boolean = false,
	isSelectionMode: Boolean = false,
	isSelected: Boolean = false,
	isSelectable: Boolean = true,
	canUninstall: Boolean = false,
	hasLauncherIntent: Boolean = false,
	externalSourceLabel: String? = null,
	externalSourceIconRes: Int? = null,
	modifier: Modifier = Modifier,
	onSelect: () -> Unit,
	onLongPress: () -> Unit = {},
	onInstall: () -> Unit,
	onUninstall: () -> Unit = {},
	onOpenApp: () -> Unit = {},
	onOpenAppInfo: () -> Unit = {},
	onOpenExternalSource: (() -> Unit)? = null,
	onOpenLinkRepo: () -> Unit = {},
	onIgnoreVersion: () -> Unit = {},
	onIgnoreApp: () -> Unit = {},
	onSourceBadgeClick: (() -> Unit)? = null,
	onMultiSourceBadgeClick: (() -> Unit)? = null
) {
	val context = LocalContext.current
	val appName = update.name.ifBlank {
		context.getAppName(update.packageName).ifBlank { update.packageName }
	}
	val card = update.toUpdateCardContent(appName)
	val sourceName = sourceName(card.source)
	val effInstalling = liveTask?.let { it.isInstalling || !it.isQueued } ?: card.isInstalling
	val effQueued = liveTask?.isQueued ?: update.isQueued
	val effProgress = liveTask?.progress ?: update.progress
	val effTotal = liveTask?.total?.takeIf { it > 0L } ?: update.total

	val selectActionLabel = stringResource(
		if (isSelected) R.string.a11y_deselect_item else R.string.a11y_select_item,
		card.appName
	)
	val uninstallActionLabel = stringResource(R.string.a11y_uninstall_app, card.appName)
	val cardShape = MaterialTheme.shapes.large
	val highContrast = ApkUpTheme.isHighContrast
	val isAccessibleUi = ApkUpTheme.isAccessibleUi
	val isLargeFont = LocalConfiguration.current.fontScale >= 1.3f
	Surface(
		modifier = modifier
			.fillMaxWidth()
			.clip(cardShape)
			.combinedClickable(
				onClick = onSelect,
				onLongClick = onLongPress,
				onLongClickLabel = selectActionLabel
			)
			.semantics {
				val actions = buildList {
					if (isSelectable) {
						add(
							CustomAccessibilityAction(selectActionLabel) {
								onLongPress()
								true
							}
						)
					}
					if (canUninstall && !effQueued && !effInstalling) {
						add(
							CustomAccessibilityAction(uninstallActionLabel) {
								onUninstall()
								true
							}
						)
					}
				}
				if (actions.isNotEmpty()) {
					customActions = actions
				}
				if (isSelectionMode && isSelectable) {
					selected = isSelected
				}
			}
			.animateContentSize(animationSpec = ApkUpTheme.motion.defaultSpatialSpec()),
		shape = cardShape,
		color = when {
			isSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
			isFailureHighlighted -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.48f)
			isFailed -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.28f)
			else -> MaterialTheme.colorScheme.surfaceContainerLow
		},
		border = BorderStroke(
			width = when {
				isFailureHighlighted -> 2.5.dp
				isSelected || isFailed || highContrast -> 1.5.dp
				else -> 1.dp
			},
			color = when {
				isSelected -> MaterialTheme.colorScheme.primary
				isFailureHighlighted || isFailed -> MaterialTheme.colorScheme.error
				highContrast -> MaterialTheme.colorScheme.outlineVariant
				else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
			}
		)
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.padding(if (isAccessibleUi) 18.dp else 16.dp),
			verticalArrangement = Arrangement.spacedBy(10.dp)
		) {
			// Top Row: App Icon (46dp) + App Name & Size + Versions
			Row(
				verticalAlignment = Alignment.Top,
				horizontalArrangement = Arrangement.spacedBy(12.dp),
				modifier = Modifier.fillMaxWidth()
			) {
				Box(modifier = Modifier.size(52.dp)) {
					Box(
						modifier = Modifier
							.fillMaxSize()
							.clip(RoundedCornerShape(14.dp))
							.background(MaterialTheme.colorScheme.surfaceContainer),
						contentAlignment = Alignment.Center
					) {
						LoadingImageApp(
							card.packageName,
							Modifier.fillMaxSize()
						)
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
				Column(
					modifier = Modifier.weight(1f),
					verticalArrangement = Arrangement.spacedBy(2.dp)
				) {
					Row(
						modifier = Modifier.fillMaxWidth(),
						horizontalArrangement = Arrangement.SpaceBetween,
						verticalAlignment = Alignment.CenterVertically
					) {
						Text(
							text = card.appName,
							style = MaterialTheme.typography.titleMedium,
							fontWeight = FontWeight.Bold,
							color = MaterialTheme.colorScheme.onSurface,
							maxLines = if (isAccessibleUi) 3 else 1,
							overflow = TextOverflow.Ellipsis,
							modifier = Modifier.weight(1f, fill = false)
						)
						if (update.totalSize > 0L) {
							Text(
								text = formatSizeMegabytes(update.totalSize),
								style = MaterialTheme.typography.labelSmall,
								color = MaterialTheme.colorScheme.onSurfaceVariant
							)
						}
					}
					// Row 1: Versions (or "Beobachtet · Neu" for uninstalled watched apps)
					if (update.isWatchedApp()) {
						Row(
							verticalAlignment = Alignment.CenterVertically,
							horizontalArrangement = Arrangement.spacedBy(6.dp)
						) {
							Surface(
								shape = RoundedCornerShape(6.dp),
								color = MaterialTheme.colorScheme.secondaryContainer
							) {
								Text(
									text = stringResource(R.string.updates_watched_new_badge),
									style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
									color = MaterialTheme.colorScheme.onSecondaryContainer,
									modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
									maxLines = 1
								)
							}
							Text(
								text = card.availableVersion.ifBlank { "—" },
								style = MaterialTheme.typography.labelSmall,
								fontWeight = FontWeight.Bold,
								color = MaterialTheme.colorScheme.primary,
								maxLines = if (isAccessibleUi) 2 else 1,
								overflow = TextOverflow.Ellipsis
							)
							if ((update.link as? Link.Url)?.expectedSha256.isNullOrBlank()) {
								MissingPreDownloadHashBadge()
							}
						}
					} else {
						Row(
							verticalAlignment = Alignment.CenterVertically,
							horizontalArrangement = Arrangement.spacedBy(6.dp)
						) {
							Text(
								text = card.installedVersion.ifBlank { "—" },
								style = MaterialTheme.typography.labelSmall,
								color = MaterialTheme.colorScheme.onSurfaceVariant,
								maxLines = if (isAccessibleUi) 2 else 1,
								overflow = TextOverflow.Ellipsis
							)
							Icon(
								imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
								contentDescription = stringResource(R.string.a11y_version_to),
								tint = MaterialTheme.colorScheme.primary,
								modifier = Modifier.size(12.dp)
							)
							Text(
								text = card.availableVersion.ifBlank { "—" },
								style = MaterialTheme.typography.labelSmall,
								fontWeight = FontWeight.Bold,
								color = MaterialTheme.colorScheme.primary,
								maxLines = if (isAccessibleUi) 2 else 1,
								overflow = TextOverflow.Ellipsis
							)
							if ((update.link as? Link.Url)?.expectedSha256.isNullOrBlank()) {
								MissingPreDownloadHashBadge()
							}
						}
					}
					// Row 2: Source Badge & Multi-Source Indicator Badge
					Row(
						verticalAlignment = Alignment.CenterVertically,
						horizontalArrangement = Arrangement.spacedBy(6.dp),
						modifier = Modifier.padding(top = 2.dp)
					) {
						val sourceBadgeShape = RoundedCornerShape(4.dp)
						val sourceBadgeA11y = stringResource(R.string.source_badge_open_a11y, sourceName)
						val sourceBadgeModifier = if (!isSelectionMode && onSourceBadgeClick != null) {
							Modifier
								.clip(sourceBadgeShape)
								.then(if (isAccessibleUi) Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp) else Modifier.defaultMinSize(minWidth = 24.dp, minHeight = 24.dp))
								.clickable(role = Role.Button, onClick = onSourceBadgeClick)
								.semantics { contentDescription = sourceBadgeA11y }
						} else {
							Modifier
						}
						Surface(
							shape = sourceBadgeShape,
							color = MaterialTheme.colorScheme.surfaceContainer,
							modifier = sourceBadgeModifier
						) {
							Box(contentAlignment = Alignment.Center) {
								Row(
									modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
									verticalAlignment = Alignment.CenterVertically,
									horizontalArrangement = Arrangement.spacedBy(4.dp)
								) {
									SourceIconWithCooldown(source = card.source, cooldownTargetMillis = cooldownTargetMillis)
									Text(
										text = sourceName,
										style = if (isAccessibleUi) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
										color = MaterialTheme.colorScheme.onSurfaceVariant
									)
									val isVerifiedReady = isCachedReady || (liveTask != null && liveTask.total > 0L && liveTask.progress >= liveTask.total)
									TrustShieldBadge(
										isVerified = isVerifiedReady,
										contentDescription = if (!isAccessibleUi && isVerifiedReady) {
											stringResource(R.string.a11y_updates_verified)
										} else {
											null
										}
									)
									if (isAccessibleUi && isVerifiedReady) {
										Text(
											text = stringResource(R.string.a11y_updates_verified),
											style = MaterialTheme.typography.labelSmall,
											color = ApkUpTheme.colors.success
										)
									}
								}
							}
						}
						if (card.additionalSourcesCount > 0) {
							val sourcesPlural = if (isAccessibleUi) {
								if (card.additionalSourcesCount == 1) {
									stringResource(R.string.a11y_updates_sources_more_singular, card.additionalSourcesCount)
								} else {
									stringResource(R.string.a11y_updates_sources_more_plural, card.additionalSourcesCount)
								}
							} else {
								if (card.additionalSourcesCount == 1) {
									stringResource(R.string.update_sources_multiple_count_singular, card.additionalSourcesCount)
								} else {
									stringResource(R.string.update_sources_multiple_count_plural, card.additionalSourcesCount)
								}
							}
							val multiBadgeShape = RoundedCornerShape(4.dp)
							val multiBadgeA11y = stringResource(R.string.multi_source_badge_open_a11y, sourcesPlural)
							val multiBadgeModifier = if (!isSelectionMode && onMultiSourceBadgeClick != null) {
								Modifier
									.clip(multiBadgeShape)
									.then(if (isAccessibleUi) Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp) else Modifier.defaultMinSize(minWidth = 24.dp, minHeight = 24.dp))
									.clickable(role = Role.Button, onClick = onMultiSourceBadgeClick)
									.semantics { contentDescription = multiBadgeA11y }
							} else {
								Modifier
							}
							Surface(
								shape = multiBadgeShape,
								color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f),
								modifier = multiBadgeModifier
							) {
								Box(contentAlignment = Alignment.Center) {
									Row(
										modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
										verticalAlignment = Alignment.CenterVertically,
										horizontalArrangement = Arrangement.spacedBy(3.dp)
									) {
										Icon(
											imageVector = Icons.Default.Layers,
											contentDescription = null,
											tint = MaterialTheme.colorScheme.onPrimaryContainer,
											modifier = Modifier.size(11.dp)
										)
										Text(
											text = sourcesPlural,
											style = MaterialTheme.typography.labelSmall.copy(
												fontSize = 10.sp,
												fontWeight = FontWeight.Bold
											),
											color = MaterialTheme.colorScheme.onPrimaryContainer
										)
									}
								}
							}
						}
					}				}
			}

			// Changelog snippet if available
			val cleanChangelog = remember(update.whatsNew) { cleanChangelogText(update.whatsNew) }
			val cleanChangelogSpeech = remember(update.whatsNew) { cleanChangelogSpeechText(update.whatsNew) }
			if (cleanChangelog.isNotBlank()) {
				Surface(
					shape = RoundedCornerShape(10.dp),
					color = MaterialTheme.colorScheme.surfaceContainer,
					modifier = Modifier
						.fillMaxWidth()
						.semantics(mergeDescendants = true) {
							if (cleanChangelogSpeech.isNotBlank()) {
								contentDescription = cleanChangelogSpeech
							}
						}
				) {
					Row(
						modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
						horizontalArrangement = Arrangement.spacedBy(8.dp),
						verticalAlignment = Alignment.Top
					) {
						Icon(
							imageVector = Icons.Default.Info,
							contentDescription = null,
							tint = MaterialTheme.colorScheme.primary,
							modifier = Modifier.size(14.dp).padding(top = 1.dp)
						)
						Text(
							text = cleanChangelog,
							style = MaterialTheme.typography.bodySmall.copy(
								fontSize = if (isAccessibleUi) 13.sp else 12.sp,
								lineHeight = if (isAccessibleUi) 18.sp else 16.sp
							),
							color = MaterialTheme.colorScheme.onSurfaceVariant,
							maxLines = if (isAccessibleUi) 4 else 2,
							overflow = TextOverflow.Ellipsis
						)
					}
				}
			}

			// Progress bar if downloading/installing/saving
			if (effInstalling || effQueued) {
				val isSaveOnlyTask = liveTask?.isSaveOnly == true
				val cardProgressLabel = when {
					liveTask?.isInstalling == true && isSaveOnlyTask -> stringResource(R.string.queue_status_saving)
					liveTask?.isInstalling == true -> stringResource(R.string.queue_status_installing)
					liveTask?.isWaitingForInstall == true -> stringResource(R.string.queue_status_waiting_install)
					liveTask?.isResolvingLink == true && effProgress == 0L -> stringResource(R.string.queue_status_resolving_apkmirror)
					effQueued && !effInstalling -> stringResource(R.string.queued_update)
					effTotal > 0L && effProgress > 0L -> {
						val pct = ((effProgress * 100) / effTotal).toInt().coerceIn(0, 100)
						"${stringResource(R.string.downloading_update_percent, pct)} (${formatSizeMegabytes(effProgress)} / ${formatSizeMegabytes(effTotal)})"
					}
					effProgress > 0L -> "${stringResource(R.string.queue_status_downloading)} (${formatSizeMegabytes(effProgress)})"
					isSaveOnlyTask -> stringResource(R.string.queue_status_saving)
					else -> stringResource(R.string.installing_update)
				}
				val cardDownloadPercent = if (effTotal > 0L && effProgress > 0L) {
					((effProgress * 100) / effTotal).toInt().coerceIn(0, 100)
				} else {
					null
				}
				val cardPhase = when {
					effQueued && !effInstalling -> "queued"
					effTotal > 0L && effProgress > 0L -> "downloading"
					effProgress > 0L -> "downloading_indeterminate"
					isSaveOnlyTask -> "saving"
					else -> "installing"
				}
				val cardPhaseMessage = when {
					effQueued && !effInstalling -> stringResource(R.string.queued_update)
					effProgress > 0L -> stringResource(R.string.queue_status_downloading)
					isSaveOnlyTask -> stringResource(R.string.queue_status_saving)
					else -> stringResource(R.string.installing_update)
				}
				val cardResources = LocalResources.current
				val cardAppName = update.name.ifBlank { update.packageName }
				Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
					ThrottledProgressAnnouncementRegion(
						progressPercent = cardDownloadPercent,
						phase = cardPhase,
						formatProgress = { milestone ->
							cardResources.getString(R.string.a11y_download_progress_milestone, cardAppName, milestone)
						},
						indeterminateMessage = "$cardAppName: $cardPhaseMessage",
						resetKey = update.id,
						mode = LiveRegionMode.Polite
					)
					LiveInstallStepperPill(
						liveTask = liveTask,
						isCachedReady = isCachedReady,
						isInstalling = effInstalling,
						isQueued = effQueued
					)
					Text(
						text = cardProgressLabel,
						style = if (isAccessibleUi) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelSmall,
						color = MaterialTheme.colorScheme.primary,
						maxLines = if (isAccessibleUi) 2 else 1,
						overflow = TextOverflow.Ellipsis
					)
					ApkUpWavyLinearProgressIndicator(
						progress = if (effTotal > 0L && effProgress > 0L) {
							{ (effProgress.toFloat() / effTotal).coerceIn(0f, 1f) }
						} else {
							null
						},
						modifier = Modifier.fillMaxWidth(),
						color = MaterialTheme.colorScheme.primary,
						trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
						contentDescription = cardProgressLabel
					)
				}
			}

			// Accessible 1-tap selection toggle without requiring long-press
			if (isAccessibleUi && isSelectable) {
				OutlinedButton(
					onClick = onLongPress,
					shape = RoundedCornerShape(10.dp),
					modifier = Modifier
						.fillMaxWidth()
						.heightIn(min = 48.dp)
						.semantics { contentDescription = selectActionLabel }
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
						style = MaterialTheme.typography.labelLarge
					)
				}
			}

			// Bottom Actions: Overflow App Menu (9A) & Install Button (hidden in selection mode)
			if (!isSelectionMode) {
				val installActionText = stringResource(
					when {
						isCachedReady -> R.string.install_cached_action
						update.isWatchedApp() -> R.string.install_action
						else -> R.string.update_action
					}
				)
				val isBusy = effQueued || effInstalling
				val hasExternalSourceLink = onOpenExternalSource != null && !externalSourceLabel.isNullOrBlank()
				val isWatched = update.isWatchedApp()
				val menuActions = remember(
					isWatched,
					hasLauncherIntent,
					hasExternalSourceLink,
					canUninstall,
					isBusy,
					isSelectable,
					isSelectionMode
				) {
					buildUpdateCardMenuActions(
						isWatchedApp = isWatched,
						hasLauncherIntent = hasLauncherIntent,
						hasExternalSourceLink = hasExternalSourceLink,
						canUninstall = canUninstall,
						isBusy = isBusy,
						isSelectable = isSelectable,
						isSelectionMode = isSelectionMode
					)
				}
				val group1 = menuActions.filter {
					it.type == UpdateCardMenuActionType.SELECT ||
						it.type == UpdateCardMenuActionType.OPEN_APP ||
						it.type == UpdateCardMenuActionType.APP_INFO ||
						it.type == UpdateCardMenuActionType.OPEN_EXTERNAL_SOURCE ||
						it.type == UpdateCardMenuActionType.LINK_REPO
				}
				val group2 = menuActions.filter {
					it.type == UpdateCardMenuActionType.IGNORE_VERSION ||
						it.type == UpdateCardMenuActionType.IGNORE_APP ||
						it.type == UpdateCardMenuActionType.UNINSTALL
				}
				val moreActionsCd = stringResource(R.string.updates_card_more_actions_cd, card.appName)
				var menuExpanded by remember { mutableStateOf(false) }

				Row(
					modifier = Modifier.fillMaxWidth(),
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.SpaceBetween
				) {
					Box {
						IconButton(
							onClick = { menuExpanded = true },
							modifier = Modifier
								.minimumInteractiveComponentSize()
								.semantics {
									contentDescription = moreActionsCd
								}
						) {
							Icon(
								imageVector = Icons.Rounded.MoreVert,
								contentDescription = null,
								tint = MaterialTheme.colorScheme.onSurfaceVariant
							)
						}
						DropdownMenu(
							expanded = menuExpanded,
							onDismissRequest = { menuExpanded = false },
							shape = RoundedCornerShape(16.dp),
							containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
						) {
							val renderItem: @Composable (UpdateCardMenuActionSpec) -> Unit = { spec ->
								val disabledTint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
								when (spec.type) {
									UpdateCardMenuActionType.SELECT -> {
										DropdownMenuItem(
											text = { Text(stringResource(R.string.updates_select_action)) },
											leadingIcon = {
												Icon(
													imageVector = Icons.Rounded.CheckCircle,
													contentDescription = null,
													tint = MaterialTheme.colorScheme.primary
												)
											},
											enabled = spec.enabled,
											onClick = {
												menuExpanded = false
												onLongPress()
											}
										)
									}
									UpdateCardMenuActionType.OPEN_APP -> {
										DropdownMenuItem(
											text = { Text(stringResource(R.string.apps_launch_action)) },
											leadingIcon = {
												Icon(
													imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
													contentDescription = null,
													tint = MaterialTheme.colorScheme.primary
												)
											},
											enabled = spec.enabled,
											onClick = {
												menuExpanded = false
												onOpenApp()
											}
										)
									}
									UpdateCardMenuActionType.APP_INFO -> {
										DropdownMenuItem(
											text = { Text(stringResource(R.string.apps_context_details)) },
											leadingIcon = {
												Icon(
													imageVector = Icons.Filled.Info,
													contentDescription = null,
													tint = MaterialTheme.colorScheme.primary
												)
											},
											enabled = spec.enabled,
											onClick = {
												menuExpanded = false
												onOpenAppInfo()
											}
										)
									}
									UpdateCardMenuActionType.OPEN_EXTERNAL_SOURCE -> {
										DropdownMenuItem(
											text = { Text(externalSourceLabel.orEmpty()) },
											leadingIcon = {
												if (externalSourceIconRes != null) {
													Icon(
														painter = painterResource(externalSourceIconRes),
														contentDescription = null,
														tint = MaterialTheme.colorScheme.primary,
														modifier = Modifier.size(20.dp)
													)
												} else {
													Icon(
														imageVector = Icons.Outlined.PlayArrow,
														contentDescription = null,
														tint = MaterialTheme.colorScheme.primary
													)
												}
											},
											enabled = spec.enabled,
											onClick = {
												menuExpanded = false
												onOpenExternalSource?.invoke()
											}
										)
									}
									UpdateCardMenuActionType.LINK_REPO -> {
										val isLinkedRepo = hasExternalSourceLink && (
											externalSourceIconRes == R.drawable.ic_github ||
												externalSourceIconRes == R.drawable.ic_gitlab ||
												externalSourceIconRes == R.drawable.ic_codeberg
											)
										DropdownMenuItem(
											text = {
												Text(
													stringResource(
														if (isLinkedRepo) R.string.repo_menu_linked else R.string.repo_menu_link
													)
												)
											},
											leadingIcon = {
												Icon(
													imageVector = Icons.Rounded.PushPin,
													contentDescription = null,
													tint = MaterialTheme.colorScheme.onSurfaceVariant
												)
											},
											enabled = spec.enabled,
											onClick = {
												menuExpanded = false
												onOpenLinkRepo()
											}
										)
									}
									UpdateCardMenuActionType.IGNORE_VERSION -> {
										DropdownMenuItem(
											text = {
												Text(
													stringResource(
														if (isWatched) R.string.watched_mark_seen_short
														else R.string.skip_this_version
													)
												)
											},
											leadingIcon = {
												Icon(
													imageVector = Icons.Rounded.Block,
													contentDescription = null,
													tint = if (spec.enabled) MaterialTheme.colorScheme.onSurfaceVariant else disabledTint
												)
											},
											enabled = spec.enabled,
											onClick = {
												menuExpanded = false
												onIgnoreVersion()
											}
										)
									}
									UpdateCardMenuActionType.IGNORE_APP -> {
										DropdownMenuItem(
											text = { Text(stringResource(R.string.apps_context_ignore)) },
											leadingIcon = {
												Icon(
													painter = painterResource(R.drawable.ic_visible_off),
													contentDescription = null,
													tint = if (spec.enabled) MaterialTheme.colorScheme.onSurfaceVariant else disabledTint,
													modifier = Modifier.size(20.dp)
												)
											},
											enabled = spec.enabled,
											onClick = {
												menuExpanded = false
												onIgnoreApp()
											}
										)
									}
									UpdateCardMenuActionType.UNINSTALL -> {
										val uninstallTint = if (spec.enabled) MaterialTheme.colorScheme.error else disabledTint
										DropdownMenuItem(
											text = {
												Column {
													Text(
														text = stringResource(R.string.action_uninstall_app),
														color = uninstallTint
													)
													if (!spec.enabled) {
														Text(
															text = stringResource(R.string.updates_card_uninstall_busy_hint),
															style = MaterialTheme.typography.labelSmall,
															color = disabledTint
														)
													}
												}
											},
											leadingIcon = {
												Icon(
													imageVector = Icons.Filled.Delete,
													contentDescription = null,
													tint = uninstallTint
												)
											},
											enabled = spec.enabled,
											onClick = {
												menuExpanded = false
												onUninstall()
											}
										)
									}
								}
							}

							group1.forEach { renderItem(it) }
							if (group1.isNotEmpty() && group2.isNotEmpty()) {
								HorizontalDivider(
									modifier = Modifier.padding(vertical = 4.dp),
									color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
								)
							}
							group2.forEach { renderItem(it) }
						}
					}
					if (card.canInstall && !effQueued && !effInstalling) {
						Spacer(Modifier.width(8.dp))
						Button(
							onClick = onInstall,
							shape = RoundedCornerShape(10.dp),
							contentPadding = PaddingValues(horizontal = 14.dp, vertical = if (isAccessibleUi || isLargeFont) 10.dp else 6.dp),
							colors = ButtonDefaults.buttonColors(
								containerColor = MaterialTheme.colorScheme.primary,
								contentColor = MaterialTheme.colorScheme.onPrimary
							),
							modifier = Modifier
								.weight(1f, fill = false)
								.then(if (isAccessibleUi || isLargeFont) Modifier.heightIn(min = 48.dp) else Modifier)
								.semantics {
									contentDescription = "$installActionText ${card.appName}"
								}
						) {
							Icon(
								painter = painterResource(R.drawable.ic_install),
								contentDescription = null,
								modifier = Modifier.size(15.dp)
							)
							Spacer(Modifier.width(6.dp))
							Text(
								text = installActionText,
								style = MaterialTheme.typography.labelMedium,
								fontWeight = FontWeight.Bold,
								maxLines = if (isLargeFont) 2 else 1,
								overflow = TextOverflow.Ellipsis
							)
						}
					}
				}
			}
		}
	}
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun UpdateDetailsSheetContent(
	appName: String,
	packageName: String,
	installedVersion: String,
	availableVersion: String,
	isWatchedApp: Boolean,
	hasMissingHash: Boolean,
	showSignatureWarning: Boolean,
	originText: String,
	sourceVariants: List<AppUpdate>,
	selectedSourceIndex: Int,
	onSelectSourceIndex: (Int) -> Unit,
	pinnedSourceKey: String?,
	onTogglePinSource: (String?) -> Unit,
	activeVariant: AppUpdate,
	whatsNew: String,
	isUpdateBusy: Boolean,
	effInstalling: Boolean,
	effQueued: Boolean,
	isSaveOnlyTask: Boolean,
	isResolvingLink: Boolean,
	effProgress: Long,
	effTotal: Long,
	isVariantCachedReady: Boolean,
	canUninstall: Boolean,
	isWideScreen: Boolean,
	isAccessibleUi: Boolean,
	isHighContrast: Boolean,
	onOpenSignatureWiki: () -> Unit,
	onInstallVariant: (AppUpdate) -> Unit,
	onSaveApkVariant: (AppUpdate) -> Unit,
	onIgnoreVersion: (Int) -> Unit,
	onIgnoreAppPermanently: (String) -> Unit,
	onSnoozeUpdate: (AppUpdate, Long) -> Unit,
	onUninstallApp: (String) -> Unit,
	onDismiss: () -> Unit,
	iconContent: @Composable () -> Unit
) {
	val sourceRowMinHeight = if (isAccessibleUi) 48.dp else 40.dp
	val compactButtonMinHeight = if (isAccessibleUi) 48.dp else 38.dp
	val compactButtonPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
	val activeSourceKey = SourcePriorityKeys.fromSource(activeVariant.source)
	val isPinnedToActive = pinnedSourceKey == activeSourceKey

	Column(
		modifier = Modifier
			.fillMaxWidth()
			.verticalScroll(rememberScrollState())
			.padding(
				start = 20.dp,
				end = 20.dp,
				top = if (isWideScreen || isAccessibleUi) 16.dp else 0.dp,
				bottom = 20.dp
			),
		verticalArrangement = Arrangement.spacedBy(10.dp)
	) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			Box(
				modifier = Modifier
					.size(52.dp)
					.clip(RoundedCornerShape(14.dp))
					.background(MaterialTheme.colorScheme.surfaceContainerHigh),
				contentAlignment = Alignment.Center
			) {
				iconContent()
			}
			Column(
				modifier = Modifier.weight(1f).padding(start = 12.dp),
				verticalArrangement = Arrangement.spacedBy(2.dp)
			) {
				Text(
					text = appName,
					style = if (isAccessibleUi) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
					fontWeight = FontWeight.Bold,
					maxLines = 2,
					overflow = TextOverflow.Ellipsis,
					modifier = Modifier.semantics { heading() }
				)
				Text(
					text = packageName,
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis
				)
				Row(
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(6.dp)
				) {
					Surface(
						shape = CircleShape,
						color = MaterialTheme.colorScheme.primaryContainer
					) {
						Text(
							text = if (isWatchedApp) {
								"${stringResource(R.string.updates_watched_new_badge)} · ${availableVersion.ifBlank { "—" }}"
							} else {
								"${installedVersion.ifBlank { "—" }} → ${availableVersion.ifBlank { "—" }}"
							},
							modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
							style = MaterialTheme.typography.labelMedium,
							fontWeight = FontWeight.SemiBold,
							color = MaterialTheme.colorScheme.onPrimaryContainer
						)
					}
					if (hasMissingHash) {
						MissingPreDownloadHashBadge()
					}
				}
			}
		}

		// Compact 1-row source switcher / pill + Pin icon button
		Row(
			modifier = Modifier.fillMaxWidth(),
			horizontalArrangement = Arrangement.spacedBy(8.dp),
			verticalAlignment = Alignment.CenterVertically
		) {
			if (sourceVariants.size > 1) {
				SingleChoiceSegmentedButtonRow(
					modifier = Modifier
						.weight(1f)
						.heightIn(min = sourceRowMinHeight)
				) {
					sourceVariants.forEachIndexed { index, variant ->
						val isSelected = index == selectedSourceIndex
						SegmentedButton(
							selected = isSelected,
							onClick = { if (!isUpdateBusy) onSelectSourceIndex(index) },
							enabled = !isUpdateBusy,
							shape = SegmentedButtonDefaults.itemShape(
								index = index,
								count = sourceVariants.size
							),
							icon = {
								Icon(
									painter = painterResource(variant.source.resourceId),
									contentDescription = null,
									modifier = Modifier.size(15.dp)
								)
							},
							label = {
								Text(
									text = sourceName(variant.source),
									style = MaterialTheme.typography.labelMedium,
									maxLines = 1,
									overflow = TextOverflow.Ellipsis
								)
							}
						)
					}
				}
			} else {
				Surface(
					shape = CircleShape,
					color = MaterialTheme.colorScheme.surfaceContainerHigh,
					modifier = Modifier
						.weight(1f)
						.heightIn(min = sourceRowMinHeight)
				) {
					Row(
						modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
						verticalAlignment = Alignment.CenterVertically,
						horizontalArrangement = Arrangement.spacedBy(8.dp)
					) {
						Icon(
							painter = painterResource(activeVariant.source.resourceId),
							contentDescription = null,
							tint = MaterialTheme.colorScheme.primary,
							modifier = Modifier.size(15.dp)
						)
						Text(
							text = sourceName(activeVariant.source),
							style = MaterialTheme.typography.labelLarge,
							fontWeight = FontWeight.Medium,
							maxLines = 1,
							overflow = TextOverflow.Ellipsis
						)
					}
				}
			}
			val pinDesc = if (isPinnedToActive) {
				stringResource(R.string.pin_source_menu_pinned, sourcePriorityLabel(activeSourceKey))
			} else {
				stringResource(R.string.pin_source_menu_action)
			}
			TooltipBox(
				positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
				tooltip = { PlainTooltip { Text(pinDesc) } },
				state = rememberTooltipState()
			) {
				Surface(
					shape = CircleShape,
					color = if (isPinnedToActive) {
						MaterialTheme.colorScheme.secondaryContainer
					} else {
						MaterialTheme.colorScheme.surfaceContainerHigh
					},
					border = if (isPinnedToActive) {
						BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
					} else null,
					modifier = Modifier
						.minimumInteractiveComponentSize()
						.sizeIn(minWidth = sourceRowMinHeight, minHeight = sourceRowMinHeight)
						.clip(CircleShape)
						.toggleable(
							value = isPinnedToActive,
							role = Role.Switch,
							onValueChange = { onTogglePinSource(if (isPinnedToActive) null else activeSourceKey) }
						)
						.semantics {
							contentDescription = pinDesc
						}
				) {
					Box(contentAlignment = Alignment.Center) {
						Icon(
							imageVector = Icons.Rounded.PushPin,
							contentDescription = null,
							tint = if (isPinnedToActive) {
								MaterialTheme.colorScheme.primary
							} else {
								MaterialTheme.colorScheme.onSurfaceVariant
							},
							modifier = Modifier.size(18.dp)
						)
					}
				}
			}
		}

		// Compact single info strip: Size · Date (plus Installed via only when already installed)
		val metaParts = buildList {
			if (activeVariant.totalSize > 0L) add(formatSizeMegabytes(activeVariant.totalSize))
			if (activeVariant.updatedOn.isNotBlank()) add(activeVariant.updatedOn)
			if (!isWatchedApp) add(stringResource(R.string.origin_label, originText))
		}
		if (metaParts.isNotEmpty()) {
			Surface(
				shape = RoundedCornerShape(12.dp),
				color = MaterialTheme.colorScheme.surfaceContainer,
				modifier = Modifier.fillMaxWidth()
			) {
				Text(
					text = metaParts.joinToString(" · "),
					modifier = Modifier
						.fillMaxWidth()
						.padding(horizontal = 12.dp, vertical = 7.dp),
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant
				)
			}
		}

		if (showSignatureWarning) {
			ApkUpActionSurface(
				onClick = onOpenSignatureWiki,
				modifier = Modifier.heightIn(min = 48.dp),
				shape = RoundedCornerShape(14.dp),
				color = MaterialTheme.colorScheme.tertiaryContainer
			) {
				Row(
					modifier = Modifier.fillMaxWidth().padding(10.dp),
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(8.dp)
				) {
					Icon(
						imageVector = Icons.Filled.Warning,
						contentDescription = null,
						tint = MaterialTheme.colorScheme.onTertiaryContainer,
						modifier = Modifier.size(18.dp)
					)
					Text(
						text = stringResource(
							R.string.signature_conflict_warning,
							originText,
							sourceName(activeVariant.source)
						),
						style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.onTertiaryContainer,
						modifier = Modifier.weight(1f)
					)
					Surface(
						shape = CircleShape,
						color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.14f)
					) {
						Text(
							text = stringResource(R.string.error_banner_wiki_help),
							style = MaterialTheme.typography.labelSmall,
							fontWeight = FontWeight.SemiBold,
							color = MaterialTheme.colorScheme.onTertiaryContainer,
							modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
						)
					}
				}
			}
		}

		val cleanDetailsChangelog = remember(whatsNew) { cleanChangelogText(whatsNew) }
		val cleanDetailsSpeech = remember(whatsNew) { cleanChangelogSpeechText(whatsNew) }
		Surface(
			shape = RoundedCornerShape(16.dp),
			border = BorderStroke(
				if (isHighContrast) 1.5.dp else 1.dp,
				if (isHighContrast) MaterialTheme.colorScheme.outlineVariant else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
			),
			color = MaterialTheme.colorScheme.surfaceContainer,
			modifier = Modifier.fillMaxWidth()
		) {
			Column(
				modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
				verticalArrangement = Arrangement.spacedBy(4.dp)
			) {
				Text(
					text = stringResource(R.string.whats_new_title),
					style = MaterialTheme.typography.titleSmall,
					fontWeight = FontWeight.SemiBold,
					color = MaterialTheme.colorScheme.primary,
					modifier = Modifier.semantics { heading() }
				)
				Text(
					text = cleanDetailsChangelog.ifBlank { stringResource(R.string.whats_new_empty) },
					style = MaterialTheme.typography.bodySmall,
					color = if (cleanDetailsChangelog.isNotBlank()) {
						MaterialTheme.colorScheme.onSurface
					} else {
						MaterialTheme.colorScheme.onSurfaceVariant
					},
					modifier = Modifier.semantics {
						if (cleanDetailsSpeech.isNotBlank()) {
							contentDescription = cleanDetailsSpeech
						}
					}
				)
			}
		}

		if (isUpdateBusy) {
			val detailStatusText = when {
				effInstalling && isSaveOnlyTask -> stringResource(R.string.queue_status_saving)
				effInstalling -> stringResource(R.string.queue_status_installing)
				isResolvingLink && effProgress == 0L -> stringResource(R.string.queue_status_resolving_apkmirror)
				effQueued && !effInstalling -> stringResource(R.string.queued_update)
				effProgress > 0L -> stringResource(R.string.queue_status_downloading)
				isSaveOnlyTask -> stringResource(R.string.queue_status_saving)
				else -> stringResource(R.string.installing_update)
			}
			Surface(
				shape = RoundedCornerShape(16.dp),
				border = BorderStroke(
					if (isHighContrast) 1.5.dp else 1.dp,
					if (isHighContrast) MaterialTheme.colorScheme.outlineVariant else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
				),
				color = MaterialTheme.colorScheme.surfaceContainerHigh,
				modifier = Modifier.fillMaxWidth()
			) {
				Column(
					modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
					verticalArrangement = Arrangement.spacedBy(6.dp)
				) {
					Row(
						modifier = Modifier.fillMaxWidth(),
						horizontalArrangement = Arrangement.SpaceBetween,
						verticalAlignment = Alignment.CenterVertically
					) {
						Text(
							text = detailStatusText,
							style = MaterialTheme.typography.labelLarge,
							fontWeight = FontWeight.SemiBold,
							color = MaterialTheme.colorScheme.primary
						)
						if (!effInstalling && effTotal > 0L && effProgress > 0L) {
							val fraction = (effProgress.toFloat() / effTotal).coerceIn(0f, 1f)
							val pct = (fraction * 100).toInt()
							Text(
								text = "$pct% (${formatSizeMegabytes(effProgress)} / ${formatSizeMegabytes(effTotal)})",
								style = MaterialTheme.typography.labelMedium,
								color = MaterialTheme.colorScheme.onSurfaceVariant
							)
						}
					}
					if (!effInstalling && effTotal > 0L && effProgress > 0L) {
						LinearProgressIndicator(
							progress = { (effProgress.toFloat() / effTotal).coerceIn(0f, 1f) },
							modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
							color = MaterialTheme.colorScheme.primary,
							trackColor = MaterialTheme.colorScheme.secondaryContainer
						)
					} else {
						LinearProgressIndicator(
							modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
							color = MaterialTheme.colorScheme.primary,
							trackColor = MaterialTheme.colorScheme.secondaryContainer
						)
					}
				}
			}
		}

		// Row 1: Primary full-width action
		Button(
			onClick = { onInstallVariant(activeVariant) },
			enabled = !isUpdateBusy,
			shape = CircleShape,
			modifier = Modifier.fillMaxWidth().heightIn(min = if (isAccessibleUi) 48.dp else 44.dp)
		) {
			Icon(painterResource(R.drawable.ic_install), contentDescription = null)
			Spacer(Modifier.width(8.dp))
			Text(
				text = when {
					!isSaveOnlyTask && effQueued && !effInstalling -> stringResource(R.string.queued_update)
					!isSaveOnlyTask && effInstalling -> stringResource(R.string.installing_update)
					isVariantCachedReady -> stringResource(R.string.install_cached_action)
					activeVariant.isWatchedApp() -> stringResource(R.string.install_action)
					else -> stringResource(R.string.update_action)
				}
			)
		}

		// Row 2: Skip | 24h | 3 days
		Row(
			modifier = Modifier.fillMaxWidth(),
			horizontalArrangement = Arrangement.spacedBy(8.dp),
			verticalAlignment = Alignment.CenterVertically
		) {
			OutlinedButton(
				onClick = { onIgnoreVersion(activeVariant.id) },
				enabled = !isUpdateBusy,
				shape = CircleShape,
				contentPadding = compactButtonPadding,
				modifier = Modifier.weight(1f).heightIn(min = compactButtonMinHeight)
			) {
				Text(
					text = if (activeVariant.isWatchedApp()) {
						stringResource(R.string.watched_mark_seen_short)
					} else {
						stringResource(R.string.skip_this_version_short)
					},
					style = MaterialTheme.typography.labelMedium,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis
				)
			}
			if (!activeVariant.isWatchedApp()) {
				OutlinedButton(
					onClick = { onSnoozeUpdate(activeVariant, 24L * 60L * 60L * 1000L) },
					enabled = !isUpdateBusy,
					shape = CircleShape,
					contentPadding = compactButtonPadding,
					modifier = Modifier.weight(1f).heightIn(min = compactButtonMinHeight)
				) {
					Text(
						text = stringResource(R.string.update_snooze_24h_short),
						style = MaterialTheme.typography.labelMedium,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis
					)
				}
				OutlinedButton(
					onClick = { onSnoozeUpdate(activeVariant, 3L * 24L * 60L * 60L * 1000L) },
					enabled = !isUpdateBusy,
					shape = CircleShape,
					contentPadding = compactButtonPadding,
					modifier = Modifier.weight(1f).heightIn(min = compactButtonMinHeight)
				) {
					Text(
						text = stringResource(R.string.update_snooze_3d),
						style = MaterialTheme.typography.labelMedium,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis
					)
				}
			}
		}

		// Row 3: Save APK | Uninstall | Ignore
		Row(
			modifier = Modifier.fillMaxWidth(),
			horizontalArrangement = Arrangement.spacedBy(8.dp),
			verticalAlignment = Alignment.CenterVertically
		) {
			if (activeVariant.link !is Link.Empty) {
				FilledTonalButton(
					onClick = { onSaveApkVariant(activeVariant) },
					enabled = !isUpdateBusy,
					shape = CircleShape,
					contentPadding = compactButtonPadding,
					modifier = Modifier.weight(1f).heightIn(min = compactButtonMinHeight)
				) {
					Icon(
						painter = painterResource(R.drawable.ic_download),
						contentDescription = null,
						modifier = Modifier.size(15.dp)
					)
					Spacer(Modifier.width(4.dp))
					Text(
						text = when {
							isSaveOnlyTask && effQueued && !effInstalling -> stringResource(R.string.queued_update)
							isSaveOnlyTask && effInstalling -> stringResource(R.string.queue_status_saving)
							else -> stringResource(R.string.action_save_apk_short)
						},
						style = MaterialTheme.typography.labelMedium,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis
					)
				}
			}
			if (canUninstall && !activeVariant.isWatchedApp()) {
				OutlinedButton(
					onClick = { onUninstallApp(activeVariant.packageName) },
					enabled = !isUpdateBusy,
					shape = CircleShape,
					border = BorderStroke(
						width = if (isHighContrast) 1.5.dp else 1.dp,
						color = MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
					),
					contentPadding = compactButtonPadding,
					modifier = Modifier.weight(1f).heightIn(min = compactButtonMinHeight)
				) {
					Icon(
						imageVector = Icons.Filled.Delete,
						contentDescription = null,
						tint = MaterialTheme.colorScheme.error,
						modifier = Modifier.size(15.dp)
					)
					Spacer(Modifier.width(4.dp))
					Text(
						text = stringResource(R.string.action_uninstall_app),
						style = MaterialTheme.typography.labelMedium,
						color = MaterialTheme.colorScheme.error,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis
					)
				}
			}
			OutlinedButton(
				onClick = { onIgnoreAppPermanently(activeVariant.packageName) },
				enabled = !isUpdateBusy,
				shape = CircleShape,
				border = BorderStroke(
					width = if (isHighContrast) 1.5.dp else 1.dp,
					color = MaterialTheme.colorScheme.outlineVariant
				),
				contentPadding = compactButtonPadding,
				modifier = Modifier.weight(1f).heightIn(min = compactButtonMinHeight)
			) {
				Text(
					text = stringResource(R.string.ignore_app_short),
					style = MaterialTheme.typography.labelMedium,
					color = MaterialTheme.colorScheme.error,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis
				)
			}
		}
		if (isAccessibleUi) {
			OutlinedButton(
				onClick = onDismiss,
				shape = CircleShape,
				modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
			) {
				Text(text = stringResource(R.string.a11y_close_action))
			}
		}
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UpdateDetailsSheet(
	update: AppUpdate,
	activeTasksMap: Map<Int, DownloadTaskState> = emptyMap(),
	isCachedReady: Boolean = false,
	readyUpdateIds: Set<Int> = emptySet(),
	pinnedSourceKey: String? = null,
	canUninstall: Boolean = false,
	onTogglePinSource: (String?) -> Unit = {},
	onDismiss: () -> Unit,
	onInstallVariant: (AppUpdate) -> Unit,
	onSaveApkVariant: (AppUpdate) -> Unit = {},
	onIgnoreVersion: (Int) -> Unit,
	onIgnoreAppPermanently: (String) -> Unit,
	onSnoozeUpdate: (AppUpdate, Long) -> Unit = { _, _ -> },
	onUninstallApp: (String) -> Unit = {}
) {
	val context = LocalContext.current
	val sheetState = rememberExpandedModalSheetState()
	val liveTask = activeTasksMap[update.id]
		?: activeTasksMap.values.firstOrNull { it.packageName == update.packageName }

	val sourceVariants = remember(update.packageName, update.alternativeUpdates.size) {
		update.alternativeUpdates.takeIf { it.size > 1 } ?: listOf(update)
	}
	var selectedSourceIndex by remember(update.packageName) {
		val idx = sourceVariants.indexOfFirst { it.source == update.source }.coerceAtLeast(0)
		mutableIntStateOf(idx)
	}
	val rawActiveVariant = sourceVariants.getOrElse(selectedSourceIndex) { update }
	val effInstalling = liveTask?.let { it.isInstalling || !it.isQueued } ?: update.isInstalling
	val effQueued = liveTask?.isQueued ?: update.isQueued
	val effProgress = liveTask?.progress ?: update.progress
	val effTotal = liveTask?.total?.takeIf { it > 0L } ?: update.total

	val activeVariant = rawActiveVariant.copy(
		isInstalling = effInstalling,
		isQueued = effQueued,
		progress = effProgress,
		total = effTotal
	)

	val appName = activeVariant.name.ifBlank {
		context.getAppName(activeVariant.packageName).ifBlank { activeVariant.packageName }
	}
	val card = activeVariant.toUpdateCardContent(appName)
	val originText = installOriginLabel(activeVariant.installOrigin)
	val showSignatureWarning = !activeVariant.isWatchedApp() && hasPotentialSignatureConflict(activeVariant.installOrigin, activeVariant.source)
	val isUpdateBusy = effInstalling || effQueued
	val openCustomTab = com.apkup.ui.component.rememberCustomTabOpener()
	val isWideScreen = LocalConfiguration.current.screenWidthDp >= 840
	val sheetBody: @Composable () -> Unit = {
		UpdateDetailsSheetContent(
			appName = appName,
			packageName = activeVariant.packageName,
			installedVersion = card.installedVersion,
			availableVersion = card.availableVersion,
			isWatchedApp = activeVariant.isWatchedApp(),
			hasMissingHash = (activeVariant.link as? Link.Url)?.expectedSha256.isNullOrBlank(),
			showSignatureWarning = showSignatureWarning,
			originText = originText,
			sourceVariants = sourceVariants,
			selectedSourceIndex = selectedSourceIndex,
			onSelectSourceIndex = { selectedSourceIndex = it },
			pinnedSourceKey = pinnedSourceKey,
			onTogglePinSource = onTogglePinSource,
			activeVariant = activeVariant,
			whatsNew = activeVariant.whatsNew,
			isUpdateBusy = isUpdateBusy,
			effInstalling = liveTask?.isInstalling == true,
			effQueued = effQueued,
			isSaveOnlyTask = liveTask?.isSaveOnly == true,
			isResolvingLink = liveTask?.isResolvingLink == true,
			effProgress = effProgress,
			effTotal = effTotal,
			isVariantCachedReady = activeVariant.id in readyUpdateIds || (activeVariant.id == update.id && isCachedReady),
			canUninstall = canUninstall,
			isWideScreen = isWideScreen,
			isAccessibleUi = ApkUpTheme.isAccessibleUi,
			isHighContrast = ApkUpTheme.isHighContrast,
			onOpenSignatureWiki = { openCustomTab(resolveWikiUrlForSourceError("signature")) },
			onInstallVariant = onInstallVariant,
			onSaveApkVariant = onSaveApkVariant,
			onIgnoreVersion = onIgnoreVersion,
			onIgnoreAppPermanently = onIgnoreAppPermanently,
			onSnoozeUpdate = onSnoozeUpdate,
			onUninstallApp = onUninstallApp,
			onDismiss = onDismiss,
			iconContent = {
				LoadingImageApp(activeVariant.packageName, Modifier.requiredSize(66.dp))
			}
		)
	}
	if (isWideScreen) {
		val isReducedMotion = ApkUpTheme.isReducedMotion
		ApkUpDialog(
			onDismissRequest = onDismiss,
			paneTitle = appName.ifBlank { stringResource(R.string.tab_updates) },
			properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
		) {
			Box(
				modifier = Modifier
					.fillMaxSize()
					.consumeTapsWithoutSemantics(onTap = onDismiss)
					.padding(16.dp),
				contentAlignment = Alignment.CenterEnd
			) {
				var paneVisible by remember { mutableStateOf(false) }
				LaunchedEffect(Unit) { paneVisible = true }
				AnimatedVisibility(
					visible = paneVisible,
					enter = if (isReducedMotion) fadeIn(tween(80)) else slideInHorizontally(spring(dampingRatio = 0.84f, stiffness = 380f)) { it } + fadeIn(),
					exit = if (isReducedMotion) fadeOut(tween(80)) else slideOutHorizontally(spring(dampingRatio = 0.84f, stiffness = 380f)) { it } + fadeOut()
				) {
					Surface(
						shape = RoundedCornerShape(28.dp),
						color = MaterialTheme.colorScheme.surfaceContainerLow,
						tonalElevation = 6.dp,
						shadowElevation = 12.dp,
						modifier = Modifier
							.width(420.dp)
							.consumeTapsWithoutSemantics()
					) {
						sheetBody()
					}
				}
			}
		}
	} else {
		ApkUpModalBottomSheet(
			onDismissRequest = onDismiss,
			paneTitle = appName.ifBlank { stringResource(R.string.tab_updates) },
			sheetState = sheetState,
			dragHandle = if (ApkUpTheme.isAccessibleUi) null else {
				{ androidx.compose.material3.BottomSheetDefaults.DragHandle() }
			},
			shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
			containerColor = MaterialTheme.colorScheme.surfaceContainerLow
		) {
			sheetBody()
		}
	}
}

@Composable
private fun installOriginLabel(origin: InstallOrigin): String = when (origin) {
	InstallOrigin.PLAY_STORE -> stringResource(R.string.origin_play)
	InstallOrigin.FDROID -> stringResource(R.string.origin_fdroid)
	InstallOrigin.APKMIRROR -> stringResource(R.string.origin_apkmirror)
	InstallOrigin.REVANCED -> stringResource(R.string.origin_revanced)
	InstallOrigin.OEM_STORE -> stringResource(R.string.origin_oem_store)
	InstallOrigin.RESTORED -> stringResource(R.string.origin_restored)
	InstallOrigin.SIDELOAD -> stringResource(R.string.origin_sideload)
	InstallOrigin.SYSTEM -> stringResource(R.string.origin_system)
	InstallOrigin.UNKNOWN -> stringResource(R.string.origin_unknown)
}

internal fun formatSizeMegabytes(bytes: Long): String {
	if (bytes <= 0L) return ""
	val mb = bytes.toDouble() / (1024.0 * 1024.0)
	return String.format(Locale.US, "%.1f MB", mb)
}

@Composable
private fun UpdatesMessage(
	title: String,
	message: String,
	modifier: Modifier = Modifier,
	icon: androidx.compose.ui.graphics.vector.ImageVector = Icons.Rounded.Update,
	actionLabel: String? = null,
	onAction: (() -> Unit)? = null
) = AppEmptyState(title, message, icon, modifier, actionLabel, onAction)

@Composable
private fun UpdatesLoadingList(modifier: Modifier = Modifier) = LazyColumn(
	modifier = modifier.fillMaxSize(),
	contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
	verticalArrangement = Arrangement.spacedBy(12.dp)
) {
	items(3) {
		ElevatedCard(
			modifier = Modifier.fillMaxWidth(),
			shape = RoundedCornerShape(24.dp),
			colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
		) {
			Column(
				modifier = Modifier.fillMaxWidth().padding(16.dp),
				verticalArrangement = Arrangement.spacedBy(14.dp)
			) {
				Row(verticalAlignment = Alignment.CenterVertically) {
					SkeletonBlock(Modifier.size(68.dp), RoundedCornerShape(18.dp))
					Column(
						modifier = Modifier.weight(1f).padding(start = 16.dp),
						verticalArrangement = Arrangement.spacedBy(8.dp)
					) {
						SkeletonBlock(Modifier.fillMaxWidth(0.72f).height(18.dp), RoundedCornerShape(8.dp))
						SkeletonBlock(Modifier.fillMaxWidth(0.9f).height(14.dp), RoundedCornerShape(8.dp))
					}
				}
				Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
					SkeletonBlock(Modifier.weight(1f).height(64.dp), RoundedCornerShape(16.dp))
					SkeletonBlock(Modifier.weight(1f).height(64.dp), RoundedCornerShape(16.dp))
				}
				SkeletonBlock(Modifier.fillMaxWidth().height(52.dp), RoundedCornerShape(28.dp))
			}
		}
	}
}

@Composable
private fun SkeletonBlock(modifier: Modifier, shape: Shape) = Box(
	modifier.clip(shape).shimmering(true)
)

@Composable
private fun sourceName(source: Source): String = when (source) {
	ApkMirrorSource -> stringResource(R.string.source_apkmirror)
	PlaySource -> stringResource(R.string.source_play)
	IzzyOnDroidSource -> stringResource(R.string.source_izzyondroid)
	FDroidSource -> stringResource(R.string.source_fdroid)
	GitHubSource -> stringResource(R.string.source_github)
	GitLabSource -> stringResource(R.string.source_gitlab)
	CodebergSource -> stringResource(R.string.source_codeberg)
	CustomFDroidSource -> stringResource(R.string.source_custom_fdroid)
	else -> source.name
}

internal fun resolveWikiUrlForSourceError(sourceName: String?, reason: String? = null): String {
	val base = "https://github.com/DurchEins/apkup/wiki/Troubleshooting-Source-Errors"
	val lowerSource = sourceName?.lowercase().orEmpty()
	val lowerReason = reason?.lowercase().orEmpty()

	if (lowerReason.isNotBlank()) {
		when {
			lowerReason.contains("dns") || lowerReason.contains("unknownhost") ->
				return "$base#dns-resolution-failed"
			lowerReason.contains("timeout") || lowerReason.contains("zeitüberschreitung") ->
				return "$base#connection-timeout"
			lowerReason.contains("401") || lowerReason.contains("403") || lowerReason.contains("429") || lowerReason.contains("auth") || lowerReason.contains("rate") -> {
				return when {
					lowerSource.contains("play") -> "$base#play-store-rate-limit"
					lowerSource.contains("github") && (lowerReason.contains("403") || lowerReason.contains("rate")) -> "$base#github-rate-limit"
					lowerSource.contains("gitlab") || lowerSource.contains("codeberg") || lowerSource.contains("forgejo") -> "$base#gitlab-auth-error"
					else -> "$base#auth-and-rate-limits"
				}
			}
			lowerReason.contains("404") || lowerReason.contains("500") || lowerReason.contains("502") || lowerReason.contains("503") || lowerReason.contains("504") -> {
				return if (lowerSource.contains("apkmirror") && lowerReason.contains("404")) {
					"$base#apkmirror-404"
				} else {
					"$base#server-errors"
				}
			}
			lowerReason.contains("cloudflare") || lowerReason.contains("captcha") || lowerReason.contains("browser") ->
				return "$base#apkmirror-cloudflare"
			lowerReason.contains("signature") || lowerReason.contains("incompatible") || lowerReason.contains("konflikt") ->
				return "$base#signature-conflicts"
			lowerReason.contains("asset") || lowerReason.contains("repo") ->
				return "$base#custom-repo-linking"
		}
	}

	return when {
		lowerSource.contains("signature") ->
			"$base#signature-conflicts"
		lowerSource.contains("apkmirror") ->
			"https://github.com/DurchEins/apkup/wiki/Update-Sources,-Repository-Linking-&-Signature-Protection#23-direct-apkmirror-resolution--hardened-apkm-split-extraction"
		lowerSource.contains("play") ->
			"$base#play-store-rate-limit"
		lowerSource.contains("github") ->
			"$base#github-rate-limit"
		lowerSource.contains("gitlab") ->
			"https://github.com/DurchEins/apkup/wiki/Update-Sources,-Repository-Linking-&-Signature-Protection#25-three-tier-repository-resolution-for-github-gitlab--codeberg"
		lowerSource.contains("codeberg") || lowerSource.contains("forgejo") ->
			"https://github.com/DurchEins/apkup/wiki/Configuring-GitHub-&-GitLab-Tokens"
		lowerSource.contains("fdroid") || lowerSource.contains("f-droid") || lowerSource.contains("izzy") ->
			"https://github.com/DurchEins/apkup/wiki/F-Droid-&-Index-V2-Repositories"
		else ->
			"$base#diagnostic-checklist"
	}
}

internal fun localizeFailureReason(rawReason: String, isGerman: Boolean): String {
	val lower = rawReason.lowercase()
	val isAuth = lower.contains("auth")
	val httpCode = Regex("HTTP \\d{3}", RegexOption.IGNORE_CASE).find(rawReason)?.value?.uppercase()
	val isTimeout = lower.contains("timeout")
	val isDns = lower.contains("dns") || lower.contains("unknownhost")

	return when {
		isAuth && httpCode != null -> if (isGerman) "Auth-Fehler / $httpCode" else "Auth error / $httpCode"
		isAuth && isTimeout -> if (isGerman) "Netzwerk-Timeout / Auth-Fehler" else "Network timeout / Auth error"
		isAuth -> if (isGerman) "Auth-Fehler" else "Auth error"
		httpCode != null -> httpCode
		isTimeout -> if (isGerman) "Netzwerk-Timeout" else "Network timeout"
		isDns -> if (isGerman) "DNS-Fehler" else "DNS lookup failed"
		else -> if (isGerman) "Netzwerk-/Verarbeitungsfehler" else "Network/processing error"
	}
}

internal fun filterSurvivingSources(
	activeSources: List<String>,
	errorKeys: Set<String>,
	fdroidRepoNames: Set<String> = emptySet()
): List<String> {
	val hasFDroidError = errorKeys.any { it.equals("F-Droid / IzzyOnDroid", ignoreCase = true) }
	val hasCustomFDroidError = errorKeys.any { it.equals("Custom F-Droid", ignoreCase = true) }
	val builtInFDroidNames = com.apkup.data.fdroid.FDroidRepoConfig.defaultPresets().map { it.name }
	return activeSources.filter { sourceName ->
		if (errorKeys.any { it.equals(sourceName, ignoreCase = true) }) return@filter false
		if (hasFDroidError && (
			sourceName.equals("IzzyOnDroid", ignoreCase = true) ||
				sourceName.equals("F-Droid", ignoreCase = true) ||
				sourceName.equals("F-Droid / IzzyOnDroid", ignoreCase = true) ||
				builtInFDroidNames.any { it.equals(sourceName, ignoreCase = true) } ||
				fdroidRepoNames.any { it.equals(sourceName, ignoreCase = true) }
			)
		) {
			return@filter false
		}
		if (hasCustomFDroidError && sourceName.equals("Custom F-Droid", ignoreCase = true)) {
			return@filter false
		}
		true
	}
}

internal fun formatSourceErrorBanner(
	sourceErrors: Map<String, String>,
	activeSources: List<String> = listOf("APKMirror", "Google Play"),
	isGerman: Boolean = true,
	fdroidRepoNames: Set<String> = emptySet()
): String {
	if (sourceErrors.isEmpty()) {
		return if (isGerman) {
			"Google Play-Prüfung fehlgeschlagen (Netzwerk-Timeout / Auth-Fehler). APKMirror-Ergebnisse werden angezeigt."
		} else {
			"Google Play check failed (Network timeout / Auth error). Showing APKMirror results."
		}
	}
	val failedEntries = sourceErrors.entries.toList()
	val failedDescription = failedEntries.joinToString(separator = "; ") { (source, rawReason) ->
		val reason = localizeFailureReason(rawReason, isGerman)
		if (isGerman) "$source-Prüfung fehlgeschlagen ($reason)" else "$source check failed ($reason)"
	}
	val survivingSources = filterSurvivingSources(activeSources, sourceErrors.keys, fdroidRepoNames)
	val survivingText = when {
		survivingSources.isNotEmpty() -> {
			val names = survivingSources.joinToString(" & ")
			if (isGerman) "$names-Ergebnisse werden angezeigt." else "Showing $names results."
		}
		else -> {
			val names = failedEntries.joinToString(" & ") { it.key }
			if (isGerman) "Teilweise $names-Ergebnisse werden angezeigt." else "Showing partial $names results."
		}
	}
	return "$failedDescription. $survivingText"
}

internal fun formatPartialEmptyMessage(
	sourceErrors: Map<String, String>,
	activeSources: List<String> = listOf("APKMirror", "Google Play"),
	isGerman: Boolean = true,
	fdroidRepoNames: Set<String> = emptySet()
): String {
	if (sourceErrors.isEmpty()) {
		return if (isGerman) {
			"Google Play-Prüfung fehlgeschlagen (Netzwerk-Timeout / Auth-Fehler). APKMirror hat keine Updates gemeldet."
		} else {
			"Google Play check failed (Network timeout / Auth error). APKMirror reported no updates."
		}
	}
	val failedEntries = sourceErrors.entries.toList()
	val failedDescription = failedEntries.joinToString(separator = "; ") { (source, rawReason) ->
		val reason = localizeFailureReason(rawReason, isGerman)
		if (isGerman) "$source-Prüfung fehlgeschlagen ($reason)" else "$source check failed ($reason)"
	}
	val survivingSources = filterSurvivingSources(activeSources, sourceErrors.keys, fdroidRepoNames)
	val survivingText = if (survivingSources.isNotEmpty()) {
		val names = survivingSources.joinToString(" & ")
		if (isGerman) "$names hat keine Updates gemeldet." else "$names reported no updates."
	} else {
		if (isGerman) "Keine erreichbare Quelle hat Updates gemeldet." else "No reachable source reported updates."
	}
	return "$failedDescription. $survivingText"
}
