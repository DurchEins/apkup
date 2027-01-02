package com.apkup.ui.component

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.apkup.ui.component.rememberExpandedModalSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.apkup.R
import com.apkup.data.snack.SnackVisualType
import com.apkup.data.snack.TextSnack
import com.apkup.ui.screen.ApkUpSnackbarHost
import com.apkup.ui.theme.ApkUpTheme
import com.apkup.data.ui.ApkMirrorSource
import com.apkup.data.ui.CodebergSource
import com.apkup.data.ui.CustomFDroidSource
import com.apkup.data.ui.FDroidSource
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.GitLabSource
import com.apkup.data.ui.InstallRecoveryAction
import com.apkup.data.ui.IzzyOnDroidSource
import com.apkup.data.ui.PlaySource
import com.apkup.data.ui.UpdateHistoryEntry
import com.apkup.data.ui.UpdateInstallMode
import com.apkup.data.ui.cleanChangelogSpeechText
import com.apkup.repository.RepoMappingManager
import com.apkup.util.ApkIntegrityVerifier
import com.apkup.util.RollbackFailureReason
import com.apkup.util.SessionInstaller
import com.apkup.util.UpdateHistoryFilterMode
import com.apkup.util.effectivePreviousVersionUrl
import com.apkup.util.filterUpdateHistoryEntries
import com.apkup.util.getAppName
import com.apkup.util.openAppInPlayStore
import com.apkup.util.openSafeHttpsUri
import com.apkup.viewmodel.UpdatesViewModel
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import java.text.DateFormat
import java.util.Date

private data class RollbackDialogFailureState(
    val message: String,
    val reason: RollbackFailureReason? = null,
    val technicalDetails: String = ""
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun UpdateHistoryBottomSheet(
    onDismiss: () -> Unit,
    initialPackageName: String? = null,
    initialAppName: String? = null,
    onOpenSettings: (() -> Unit)? = null,
    updatesViewModel: UpdatesViewModel = koinViewModel(),
    repoMappingManager: RepoMappingManager = koinInject(),
    rollbackManager: com.apkup.util.RollbackBackupManager = koinInject()
) {
    val entries by updatesViewModel.updateHistoryFlow.collectAsStateWithLifecycle()
    val sheetState = rememberExpandedModalSheetState()
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val sheetSnackbarHostState = remember { SnackbarHostState() }
    val showSheetSnack: (String, SnackVisualType) -> Unit = { message, visualType ->
        scope.launch {
            sheetSnackbarHostState.currentSnackbarData?.dismiss()
            sheetSnackbarHostState.showSnackbar(
                TextSnack(
                    message = message,
                    visualType = visualType,
                    withDismissAction = true
                )
            )
        }
    }
    var selectedRollbackPair by remember { mutableStateOf<Pair<String, com.apkup.util.RollbackBackupMeta>?>(null) }
    var rollbackFailureState by remember { mutableStateOf<RollbackDialogFailureState?>(null) }
    var rollbackInlineNotice by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var isRollbackRunning by remember { mutableStateOf(false) }
    var pendingExportPkg by remember { mutableStateOf<String?>(null) }
    var showExportMenu by remember { mutableStateOf(false) }

    var activePackageFilter by remember(initialPackageName) {
        mutableStateOf(initialPackageName?.trim()?.takeIf { it.isNotEmpty() })
    }
    var searchQuery by remember { mutableStateOf("") }
    var filterMode by remember { mutableStateOf(UpdateHistoryFilterMode.ALL) }
    var selectedSourceName by remember { mutableStateOf<String?>(null) }

    val scopedEntries = remember(entries, activePackageFilter) {
        val pkg = activePackageFilter
        if (pkg == null) entries else entries.filter { it.packageName.equals(pkg, ignoreCase = true) }
    }
    val resolvedFilterAppName = remember(activePackageFilter, initialAppName, scopedEntries) {
        val pkg = activePackageFilter ?: return@remember ""
        initialAppName?.takeIf { it.isNotBlank() }
            ?: scopedEntries.firstOrNull()?.appName?.takeIf { it.isNotBlank() }
            ?: context.getAppName(pkg).ifBlank { pkg }
    }

    val csvExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { destUri ->
        if (destUri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(destUri)?.use { out ->
                            out.write(com.apkup.util.formatUpdateHistoryCsv(scopedEntries).toByteArray(Charsets.UTF_8))
                        } ?: error("Output stream unavailable")
                    }.isSuccess
                }
                val snackMessage = if (ok) {
                    resources.getString(R.string.apk_save_success, destUri.lastPathSegment ?: "CSV")
                } else {
                    resources.getString(R.string.apk_save_error)
                }
                showSheetSnack(
                    snackMessage,
                    if (ok) SnackVisualType.SUCCESS else SnackVisualType.ERROR
                )
            }
        }
    }

    val mdExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/markdown")
    ) { destUri ->
        if (destUri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(destUri)?.use { out ->
                            out.write(com.apkup.util.formatUpdateHistoryMarkdown(scopedEntries).toByteArray(Charsets.UTF_8))
                        } ?: error("Output stream unavailable")
                    }.isSuccess
                }
                val snackMessage = if (ok) {
                    resources.getString(R.string.apk_save_success, destUri.lastPathSegment ?: "Markdown")
                } else {
                    resources.getString(R.string.apk_save_error)
                }
                showSheetSnack(
                    snackMessage,
                    if (ok) SnackVisualType.SUCCESS else SnackVisualType.ERROR
                )
            }
        }
    }

    var backupMetaByPackage by remember {
        mutableStateOf<Map<String, com.apkup.util.RollbackBackupMeta>>(emptyMap())
    }
    LaunchedEffect(rollbackManager, entries) {
        backupMetaByPackage = rollbackManager.listAllBackupsByPackage()
    }

    val availableSources = remember(scopedEntries) {
        scopedEntries.map { it.sourceName }.filter { it.isNotBlank() }.distinct()
    }
    val filteredEntries = remember(entries, activePackageFilter, searchQuery, filterMode, selectedSourceName, backupMetaByPackage) {
        filterUpdateHistoryEntries(
            entries = entries,
            query = searchQuery,
            filterMode = filterMode,
            selectedSourceName = selectedSourceName,
            hasBackup = { pkg -> backupMetaByPackage.containsKey(pkg) },
            resolveAppName = { entry ->
                entry.appName.ifBlank { context.getAppName(entry.packageName).ifBlank { entry.packageName } }
            },
            packageNameFilter = activePackageFilter
        )
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")
    ) { destUri ->
        val pkg = pendingExportPkg
        pendingExportPkg = null
        if (destUri != null && pkg != null) {
            scope.launch {
                val ok = rollbackManager.exportBackupToUriAsync(pkg, destUri)
                val snackMessage = if (ok) {
                    resources.getString(R.string.apk_save_success, destUri.lastPathSegment ?: "APK")
                } else {
                    resources.getString(R.string.apk_save_error)
                }
                showSheetSnack(
                    snackMessage,
                    if (ok) SnackVisualType.SUCCESS else SnackVisualType.ERROR
                )
            }
        }
    }

    val openCustomTab = rememberCustomTabOpener()

    ApkUpModalBottomSheet(
        onDismissRequest = onDismiss,
        paneTitle = stringResource(R.string.update_history_title),
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
            ModalSheetHeader(
                title = if (activePackageFilter != null) {
                    resolvedFilterAppName
                } else {
                    stringResource(R.string.update_history_title)
                },
                subtitle = if (activePackageFilter != null) {
                    stringResource(R.string.update_history_app_subtitle)
                } else {
                    stringResource(R.string.update_history_subtitle)
                },
                subtitleStyle = MaterialTheme.typography.labelMedium,
                leadingIcon = {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        val pkgFilter = activePackageFilter
                        if (pkgFilter != null) {
                            LoadingImageApp(pkgFilter, Modifier.requiredSize(48.dp))
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.History,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                },
                titleBadge = if (scopedEntries.isNotEmpty()) {
                    {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Text(
                                text = scopedEntries.size.toString(),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                } else null,
                trailingAction = if (scopedEntries.isNotEmpty()) {
                    {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box {
                                TextButton(
                                    onClick = { showExportMenu = true },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.history_export_action),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                androidx.compose.material3.DropdownMenu(
                                    expanded = showExportMenu,
                                    onDismissRequest = { showExportMenu = false }
                                ) {
                                    androidx.compose.material3.DropdownMenuItem(
                                        text = { Text(stringResource(R.string.history_export_csv)) },
                                        onClick = {
                                            showExportMenu = false
                                            val suffix = activePackageFilter?.let { "-$it" }.orEmpty()
                                            csvExportLauncher.launch("apkup-history$suffix.csv")
                                        }
                                    )
                                    androidx.compose.material3.DropdownMenuItem(
                                        text = { Text(stringResource(R.string.history_export_markdown)) },
                                        onClick = {
                                            showExportMenu = false
                                            val suffix = activePackageFilter?.let { "-$it" }.orEmpty()
                                            mdExportLauncher.launch("apkup-history$suffix.md")
                                        }
                                    )
                                }
                            }
                            if (activePackageFilter == null) {
                                TextButton(
                                    onClick = { updatesViewModel.clearUpdateHistory() },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteSweep,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = stringResource(R.string.update_history_clear),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                } else null
            )

            if (entries.isEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.History,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Text(
                            text = stringResource(R.string.update_history_empty_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = stringResource(R.string.update_history_empty_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                val historySearchAnnouncement = if (searchQuery.isNotBlank()) {
                    if (filteredEntries.isEmpty()) {
                        stringResource(R.string.a11y_search_no_results)
                    } else {
                        stringResource(R.string.a11y_search_results_count, filteredEntries.size)
                    }
                } else {
                    null
                }
                ApkUpSearchField(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    label = stringResource(R.string.update_history_search_hint),
                    shape = RoundedCornerShape(16.dp),
                    resultsAnnouncement = historySearchAnnouncement,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (activePackageFilter != null) {
                        FilterChip(
                            selected = true,
                            onClick = {
                                activePackageFilter = null
                                selectedSourceName = null
                            },
                            label = { Text(stringResource(R.string.update_history_show_all_apps)) },
                            trailingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        )
                    }
                    FilterChip(
                        selected = filterMode == UpdateHistoryFilterMode.ALL && selectedSourceName == null,
                        onClick = {
                            filterMode = UpdateHistoryFilterMode.ALL
                            selectedSourceName = null
                        },
                        label = { Text(stringResource(R.string.update_history_filter_all)) }
                    )
                    FilterChip(
                        selected = filterMode == UpdateHistoryFilterMode.WITH_BACKUP,
                        onClick = {
                            filterMode = if (filterMode == UpdateHistoryFilterMode.WITH_BACKUP) {
                                UpdateHistoryFilterMode.ALL
                            } else {
                                UpdateHistoryFilterMode.WITH_BACKUP
                            }
                        },
                        label = { Text(stringResource(R.string.update_history_filter_backup)) }
                    )
                    availableSources.forEach { sourceName ->
                        val (sourceLabel, _) = resolveHistorySourceDisplay(sourceName)
                        FilterChip(
                            selected = selectedSourceName.equals(sourceName, ignoreCase = true),
                            onClick = {
                                selectedSourceName = if (selectedSourceName.equals(sourceName, ignoreCase = true)) {
                                    null
                                } else {
                                    sourceName
                                }
                            },
                            label = { Text(sourceLabel) }
                        )
                    }
                }

                if (filteredEntries.isEmpty()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.update_history_filter_empty_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = stringResource(R.string.update_history_filter_empty_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            TextButton(
                                onClick = {
                                    searchQuery = ""
                                    filterMode = UpdateHistoryFilterMode.ALL
                                    selectedSourceName = null
                                    if (scopedEntries.isEmpty()) {
                                        activePackageFilter = null
                                    }
                                }
                            ) {
                                Text(stringResource(R.string.update_history_filter_reset))
                            }
                        }
                    }
                } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 480.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    itemsIndexed(
                        items = filteredEntries,
                        key = { index, item -> "${item.packageName}_${item.installedAtMillis}_$index" }
                    ) { index, entry ->
                        val displayAppName = remember(entry.appName, entry.packageName) {
                            entry.appName.ifBlank {
                                context.getAppName(entry.packageName).ifBlank { entry.packageName }
                            }
                        }
                        val prevUrl = remember(entry) {
                            val binding = repoMappingManager.getBinding(entry.packageName)
                                ?: updatesViewModel.getCustomRepoBinding(entry.packageName)
                            entry.effectivePreviousVersionUrl(binding)
                        }
                        val backupMeta = backupMetaByPackage[entry.packageName]
                        UpdateHistoryCard(
                            entry = entry,
                            displayAppName = displayAppName,
                            previousVersionUrl = prevUrl,
                            onOpenPreviousVersion = { url ->
                                openCustomTab(url)
                            },
                            backupMeta = backupMeta,
                            onRequestRollback = if (backupMeta != null) {
                                {
                                    rollbackFailureState = null
                                    rollbackInlineNotice = null
                                    isRollbackRunning = false
                                    selectedRollbackPair = displayAppName to backupMeta
                                }
                            } else null,
                            onExportBackup = if (backupMeta != null) {
                                {
                                    pendingExportPkg = entry.packageName
                                    val ext = if (backupMeta.partCount > 1) "apks" else "apk"
                                    exportBackupLauncher.launch("${entry.packageName}-v${backupMeta.versionName}.$ext")
                                }
                            } else null,
                            defaultExpandChangelog = activePackageFilter != null && index == 0
                        )
                    }
                }
                }
            }
            if (ApkUpTheme.isAccessibleUi) {
                androidx.compose.material3.OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.a11y_close_action))
                }
            }
            }
            ApkUpSnackbarHost(
                hostState = sheetSnackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .widthIn(max = 460.dp)
            )
        }
    }

    selectedRollbackPair?.let { (appLabel, meta) ->
        var isRootActive by remember(meta.packageName) { mutableStateOf(false) }
        LaunchedEffect(meta.packageName) {
            isRootActive = withContext(Dispatchers.IO) {
                updatesViewModel.isRootReady()
            }
        }
        val currentVersionLabel = remember(entries, meta.packageName) {
            entries.firstOrNull { it.packageName == meta.packageName }?.newVersion.orEmpty()
        }
        val isReducedMotion = ApkUpTheme.isReducedMotion
        val timeTravelProgress = remember(meta.packageName) { Animatable(if (isReducedMotion) 1f else 0f) }
        LaunchedEffect(meta.packageName, isReducedMotion) {
            if (!isReducedMotion) {
                timeTravelProgress.snapTo(0f)
                timeTravelProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing)
                )
            }
        }
        ApkUpAlertDialog(
            onDismissRequest = {
                if (!isRollbackRunning) {
                    selectedRollbackPair = null
                    rollbackFailureState = null
                    rollbackInlineNotice = null
                }
            },
            paneTitle = stringResource(R.string.rollback_dialog_title, appLabel, meta.versionName),
            title = {
                DialogTitle(
                    text = stringResource(R.string.rollback_dialog_title, appLabel, meta.versionName),
                    style = MaterialTheme.typography.titleMedium
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            if (currentVersionLabel.isNotBlank()) {
                                Text(
                                    text = "v$currentVersionLabel",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.7f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .size(16.dp)
                                    .graphicsLayer {
                                        val p = timeTravelProgress.value
                                        rotationZ = if (isReducedMotion) 0f else (1f - p) * 180f
                                        translationX = if (isReducedMotion) 0f else (1f - p) * 10.dp.toPx()
                                    }
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "v${meta.versionName}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .graphicsLayer {
                                        val p = timeTravelProgress.value
                                        alpha = if (isReducedMotion) 1f else 0.4f + 0.6f * p
                                    }
                            )
                        }
                    }
                    Text(
                        text = if (isRootActive) {
                            stringResource(R.string.rollback_dialog_root_desc)
                        } else {
                            stringResource(R.string.rollback_dialog_non_root_desc, meta.versionName)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (isRollbackRunning) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    rollbackFailureState?.let { failure ->
                        val recoveryActions = remember(failure.reason, meta.packageName, onOpenSettings) {
                            resolveRollbackRecoveryActions(failure.reason, meta.packageName)
                                .filter { action ->
                                    action != InstallRecoveryAction.OPEN_INSTALLER_SETTINGS || onOpenSettings != null
                                }
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = failure.message,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (recoveryActions.isNotEmpty() || failure.technicalDetails.isNotBlank()) {
                                    FlowRow(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        recoveryActions.forEach { action ->
                                            val actionLabel = when (action) {
                                                InstallRecoveryAction.OPEN_INSTALL_SETTINGS ->
                                                    stringResource(R.string.install_failure_action_install_settings)
                                                InstallRecoveryAction.OPEN_APP_INFO ->
                                                    stringResource(R.string.install_failure_action_app_info)
                                                InstallRecoveryAction.OPEN_STORAGE_SETTINGS ->
                                                    stringResource(R.string.install_failure_action_storage_settings)
                                                InstallRecoveryAction.OPEN_IN_PLAY_STORE ->
                                                    stringResource(R.string.install_failure_action_open_play_store)
                                                InstallRecoveryAction.OPEN_INSTALLER_SETTINGS ->
                                                    stringResource(R.string.install_failure_action_installer_settings)
                                                else -> null
                                            }
                                            if (actionLabel != null) {
                                                OutlinedButton(
                                                    onClick = {
                                                        rollbackInlineNotice = null
                                                        when (action) {
                                                            InstallRecoveryAction.OPEN_INSTALL_SETTINGS -> {
                                                                if (!SessionInstaller.openInstallPermissionSettings(context)) {
                                                                    rollbackInlineNotice = resources.getString(R.string.permission_open_settings_failed) to true
                                                                }
                                                            }
                                                            InstallRecoveryAction.OPEN_APP_INFO -> {
                                                                if (!SessionInstaller.openAppInfoSettings(context)) {
                                                                    rollbackInlineNotice = resources.getString(R.string.permission_open_settings_failed) to true
                                                                }
                                                            }
                                                            InstallRecoveryAction.OPEN_STORAGE_SETTINGS -> {
                                                                if (!SessionInstaller.openStorageSettings(context)) {
                                                                    rollbackInlineNotice = resources.getString(R.string.permission_open_settings_failed) to true
                                                                }
                                                            }
                                                            InstallRecoveryAction.OPEN_IN_PLAY_STORE -> {
                                                                context.openAppInPlayStore(meta.packageName)
                                                            }
                                                            InstallRecoveryAction.OPEN_INSTALLER_SETTINGS -> {
                                                                selectedRollbackPair = null
                                                                rollbackFailureState = null
                                                                rollbackInlineNotice = null
                                                                onDismiss()
                                                                onOpenSettings?.invoke()
                                                            }
                                                            else -> Unit
                                                        }
                                                    },
                                                    enabled = !isRollbackRunning,
                                                    modifier = Modifier.heightIn(min = 48.dp)
                                                ) {
                                                    Text(actionLabel)
                                                }
                                            }
                                        }
                                        if (failure.technicalDetails.isNotBlank()) {
                                            OutlinedButton(
                                                onClick = {
                                                    val detailsText = formatRollbackTechnicalDetails(
                                                        packageName = meta.packageName,
                                                        versionName = meta.versionName,
                                                        reason = failure.reason,
                                                        details = failure.technicalDetails
                                                    )
                                                    val copied = runCatching {
                                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                        cm?.setPrimaryClip(ClipData.newPlainText("ApkUp Rollback Details", detailsText))
                                                        cm != null
                                                    }.getOrDefault(false)
                                                    rollbackInlineNotice = if (copied) {
                                                        resources.getString(R.string.install_failure_copied_snack) to false
                                                    } else {
                                                        resources.getString(R.string.permission_open_settings_failed) to true
                                                    }
                                                },
                                                enabled = !isRollbackRunning,
                                                modifier = Modifier.heightIn(min = 48.dp)
                                            ) {
                                                Text(stringResource(R.string.install_failure_copy_action))
                                            }
                                        }
                                    }
                                }
                                rollbackInlineNotice?.let { (notice, isError) ->
                                    Text(
                                        text = notice,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isError) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.onErrorContainer
                                        },
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                    if (isRootActive) {
                        Button(
                            onClick = {
                                if (isRollbackRunning) return@Button
                                isRollbackRunning = true
                                rollbackFailureState = null
                                rollbackInlineNotice = null
                                scope.launch {
                                    try {
                                        val target = rollbackManager.getBackupTargetFileOrDirAsync(meta.packageName)
                                        if (target == null) {
                                            rollbackFailureState = RollbackDialogFailureState(
                                                message = resources.getString(R.string.rollback_error_missing_backup),
                                                reason = RollbackFailureReason.MISSING_BACKUP
                                            )
                                            return@launch
                                        }
                                        val res = updatesViewModel.executeRollback(meta.packageName, target, cleanReinstallWithRoot = false)
                                        if (res.success) {
                                            selectedRollbackPair = null
                                            rollbackFailureState = null
                                            rollbackInlineNotice = null
                                            showSheetSnack(
                                                resources.getString(R.string.rollback_success_snack, appLabel, meta.versionName),
                                                SnackVisualType.SUCCESS
                                            )
                                        } else {
                                            rollbackFailureState = RollbackDialogFailureState(
                                                message = resources.getString(
                                                    resolveRollbackFailureMessageRes(
                                                        res.failureReason,
                                                        fallbackRes = R.string.rollback_failed_root_hint
                                                    )
                                                ),
                                                reason = res.failureReason,
                                                technicalDetails = res.details
                                            )
                                        }
                                    } finally {
                                        isRollbackRunning = false
                                    }
                                }
                            },
                            enabled = !isRollbackRunning,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) {
                            Text(stringResource(R.string.rollback_btn_root_inplace))
                        }
                        OutlinedButton(
                            onClick = {
                                if (isRollbackRunning) return@OutlinedButton
                                isRollbackRunning = true
                                rollbackFailureState = null
                                rollbackInlineNotice = null
                                scope.launch {
                                    try {
                                        val target = rollbackManager.getBackupTargetFileOrDirAsync(meta.packageName)
                                        if (target == null) {
                                            rollbackFailureState = RollbackDialogFailureState(
                                                message = resources.getString(R.string.rollback_error_missing_backup),
                                                reason = RollbackFailureReason.MISSING_BACKUP
                                            )
                                            return@launch
                                        }
                                        val res = updatesViewModel.executeRollback(meta.packageName, target, cleanReinstallWithRoot = true)
                                        if (res.success) {
                                            selectedRollbackPair = null
                                            rollbackFailureState = null
                                            rollbackInlineNotice = null
                                            showSheetSnack(
                                                resources.getString(R.string.rollback_success_snack, appLabel, meta.versionName),
                                                SnackVisualType.SUCCESS
                                            )
                                        } else {
                                            rollbackFailureState = RollbackDialogFailureState(
                                                message = resources.getString(
                                                    resolveRollbackFailureMessageRes(res.failureReason)
                                                ),
                                                reason = res.failureReason,
                                                technicalDetails = res.details
                                            )
                                        }
                                    } finally {
                                        isRollbackRunning = false
                                    }
                                }
                            },
                            enabled = !isRollbackRunning,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) {
                            Text(stringResource(R.string.rollback_btn_root_clean))
                        }
                    } else {
                        val lifecycleOwner = LocalLifecycleOwner.current
                        var isUninstalled by remember(meta.packageName) { mutableStateOf(false) }
                        suspend fun checkUninstalled(): Boolean = withContext(Dispatchers.IO) {
                            try {
                                context.packageManager.getPackageInfo(meta.packageName, 0)
                                false
                            } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
                                true
                            } catch (_: Throwable) {
                                false
                            }
                        }
                        LaunchedEffect(meta.packageName) {
                            isUninstalled = checkUninstalled()
                        }
                        DisposableEffect(lifecycleOwner, meta.packageName) {
                            val observer = LifecycleEventObserver { _, event ->
                                if (event == Lifecycle.Event.ON_RESUME) {
                                    scope.launch {
                                        isUninstalled = checkUninstalled()
                                    }
                                }
                            }
                            lifecycleOwner.lifecycle.addObserver(observer)
                            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                        }
                        FilledTonalButton(
                            onClick = {
                                val uninstallIntent = Intent(Intent.ACTION_DELETE, "package:${meta.packageName}".toUri()).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                runCatching { context.startActivity(uninstallIntent) }
                            },
                            enabled = !isUninstalled && !isRollbackRunning,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) {
                            Text(
                                stringResource(
                                    if (isUninstalled) R.string.rollback_step1_uninstalled_done
                                    else R.string.rollback_btn_step1_uninstall
                                )
                            )
                        }
                        Button(
                            onClick = {
                                fun startNonRootRollback() {
                                    if (isRollbackRunning) return
                                    isRollbackRunning = true
                                    rollbackFailureState = null
                                    rollbackInlineNotice = null
                                    scope.launch {
                                        try {
                                            runNonRootRollbackWithPreflight(
                                                canProceedWithInstall = {
                                                    withContext(Dispatchers.IO) {
                                                        updatesViewModel.canProceedWithInstall()
                                                    }
                                                },
                                                onMissingInstallPermission = {
                                                    updatesViewModel.triggerInstallPermissionPrompt {
                                                        startNonRootRollback()
                                                    }
                                                },
                                                resolveBackupTarget = {
                                                    rollbackManager.getBackupTargetFileOrDirAsync(meta.packageName)
                                                },
                                                executeRollback = { target ->
                                                    updatesViewModel.executeRollback(
                                                        meta.packageName,
                                                        target,
                                                        cleanReinstallWithRoot = false
                                                    )
                                                },
                                                onSuccess = {
                                                    selectedRollbackPair = null
                                                    rollbackFailureState = null
                                                    rollbackInlineNotice = null
                                                    showSheetSnack(
                                                        resources.getString(R.string.rollback_success_snack, appLabel, meta.versionName),
                                                        SnackVisualType.SUCCESS
                                                    )
                                                },
                                                onFailureWithDetails = { reason, details ->
                                                    rollbackFailureState = RollbackDialogFailureState(
                                                        message = resources.getString(
                                                            resolveRollbackFailureMessageRes(reason)
                                                        ),
                                                        reason = reason,
                                                        technicalDetails = details
                                                    )
                                                }
                                            )
                                        } finally {
                                            isRollbackRunning = false
                                        }
                                    }
                                }
                                startNonRootRollback()
                            },
                            enabled = isUninstalled && !isRollbackRunning,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) {
                            Text(stringResource(R.string.rollback_btn_step2_install, meta.versionName))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        selectedRollbackPair = null
                        rollbackFailureState = null
                        rollbackInlineNotice = null
                    },
                    enabled = !isRollbackRunning
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UpdateHistoryCard(
    entry: UpdateHistoryEntry,
    displayAppName: String,
    previousVersionUrl: String,
    onOpenPreviousVersion: (String) -> Unit,
    backupMeta: com.apkup.util.RollbackBackupMeta? = null,
    onRequestRollback: (() -> Unit)? = null,
    onExportBackup: (() -> Unit)? = null,
    defaultExpandChangelog: Boolean = false
) {
    val formattedTimestamp = remember(entry.installedAtMillis) {
        if (entry.installedAtMillis > 0L) {
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(Date(entry.installedAtMillis))
        } else {
            ""
        }
    }

    val (modeLabel, modeBgColor, modeTextColor) = when (entry.installMode) {
        UpdateInstallMode.AUTO_SHIZUKU -> Triple(
            stringResource(R.string.update_history_mode_auto_shizuku),
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer
        )
        UpdateInstallMode.MANUAL_SHIZUKU -> Triple(
            stringResource(R.string.update_history_mode_manual_shizuku),
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer
        )
        UpdateInstallMode.AUTO_ROOT -> Triple(
            stringResource(R.string.update_history_mode_auto_root),
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer
        )
        UpdateInstallMode.MANUAL_ROOT -> Triple(
            stringResource(R.string.update_history_mode_manual_root),
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer
        )
        UpdateInstallMode.MANUAL -> Triple(
            stringResource(R.string.update_history_mode_manual),
            MaterialTheme.colorScheme.surfaceContainerHighest,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    val (sourceLabel, sourceIconRes) = resolveHistorySourceDisplay(entry.sourceName)

    val versionTransition = remember(entry.oldVersion, entry.newVersion, entry.oldVersionCode, entry.newVersionCode) {
        val fromVer = entry.oldVersion.ifBlank {
            entry.oldVersionCode.takeIf { it > 0L }?.toString().orEmpty()
        }
        val toVer = entry.newVersion.ifBlank {
            entry.newVersionCode.takeIf { it > 0L }?.toString().orEmpty()
        }
        when {
            fromVer.isNotBlank() && toVer.isNotBlank() -> "$fromVer → $toVer"
            toVer.isNotBlank() -> toVer
            else -> ""
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
                    LoadingImageApp(entry.packageName, Modifier.requiredSize(48.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayAppName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (formattedTimestamp.isNotBlank()) {
                        Text(
                            text = formattedTimestamp,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = modeBgColor
                ) {
                    Text(
                        text = modeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = modeTextColor,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (versionTransition.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Text(
                            text = versionTransition,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
                if (sourceLabel.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            if (sourceIconRes != null) {
                                Icon(
                                    painter = painterResource(sourceIconRes),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                            Text(
                                text = sourceLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            val savedChangelog = remember(entry.safeWhatsNew) { entry.safeWhatsNew.trim() }
            if (savedChangelog.isNotBlank()) {
                val changelogSpeech = remember(savedChangelog) { cleanChangelogSpeechText(savedChangelog) }
                var changelogExpanded by remember(entry.packageName, entry.installedAtMillis, defaultExpandChangelog) {
                    mutableStateOf(defaultExpandChangelog)
                }
                val toggleDescription = stringResource(
                    if (changelogExpanded) {
                        R.string.update_history_whats_new_collapse
                    } else {
                        R.string.update_history_whats_new_expand
                    }
                )
                val isReducedMotion = ApkUpTheme.isReducedMotion
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (isReducedMotion) Modifier else Modifier.animateContentSize())
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Surface(
                            onClick = { changelogExpanded = !changelogExpanded },
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .semantics {
                                    role = Role.Button
                                    stateDescription = toggleDescription
                                }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.NewReleases,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.whats_new_title),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Icon(
                                    imageVector = if (changelogExpanded) {
                                        Icons.Rounded.ExpandLess
                                    } else {
                                        Icons.Rounded.ExpandMore
                                    },
                                    contentDescription = toggleDescription,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        if (isReducedMotion) {
                            if (changelogExpanded) {
                                Text(
                                    text = savedChangelog,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                                        .semantics {
                                            if (changelogSpeech.isNotBlank()) {
                                                contentDescription = changelogSpeech
                                            }
                                        }
                                )
                            }
                        } else {
                            AnimatedVisibility(
                                visible = changelogExpanded,
                                enter = expandVertically() + fadeIn(),
                                exit = shrinkVertically() + fadeOut()
                            ) {
                                Text(
                                    text = savedChangelog,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                                        .semantics {
                                            if (changelogSpeech.isNotBlank()) {
                                                contentDescription = changelogSpeech
                                            }
                                        }
                                )
                            }
                        }
                    }
                }
            }

            if (backupMeta != null && onRequestRollback != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ApkUpActionSurface(
                        onClick = onRequestRollback,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Restore,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = stringResource(R.string.rollback_action_button, backupMeta.versionName),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (onExportBackup != null) {
                        ApkUpActionSurface(
                            onClick = onExportBackup,
                            modifier = Modifier.heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Text(
                                text = stringResource(R.string.rollback_export_button),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            }

            if (backupMeta == null && previousVersionUrl.isNotBlank()) {
                val actionLabel = if (entry.oldVersion.isNotBlank()) {
                    stringResource(R.string.update_history_previous_version_action, entry.oldVersion)
                } else {
                    stringResource(R.string.update_history_older_versions_action)
                }
                ApkUpActionSurface(
                    onClick = { onOpenPreviousVersion(previousVersionUrl) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Restore,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = actionLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun resolveHistorySourceDisplay(sourceName: String): Pair<String, Int?> = when {
    sourceName.equals(ApkMirrorSource.name, ignoreCase = true) ->
        stringResource(R.string.source_apkmirror) to R.drawable.ic_apkmirror
    sourceName.equals(PlaySource.name, ignoreCase = true) ->
        stringResource(R.string.source_play) to R.drawable.ic_play
    sourceName.equals(IzzyOnDroidSource.name, ignoreCase = true) ->
        stringResource(R.string.source_izzyondroid) to R.drawable.ic_izzy
    sourceName.equals(FDroidSource.name, ignoreCase = true) ->
        stringResource(R.string.source_fdroid) to R.drawable.ic_izzy
    sourceName.equals(GitHubSource.name, ignoreCase = true) ->
        stringResource(R.string.source_github) to R.drawable.ic_github
    sourceName.equals(GitLabSource.name, ignoreCase = true) ->
        stringResource(R.string.source_gitlab) to R.drawable.ic_gitlab
    sourceName.equals(CodebergSource.name, ignoreCase = true) ->
        stringResource(R.string.source_codeberg) to R.drawable.ic_codeberg
    sourceName.equals(CustomFDroidSource.name, ignoreCase = true) ->
        stringResource(R.string.source_custom_fdroid) to R.drawable.ic_izzy
    else -> sourceName to null
}

internal fun resolveRollbackFailureMessageRes(
    reason: RollbackFailureReason?,
    fallbackRes: Int = R.string.rollback_failed_generic
): Int = when (reason) {
    RollbackFailureReason.MISSING_BACKUP -> R.string.rollback_error_missing_backup
    RollbackFailureReason.INTEGRITY_FAILED -> R.string.rollback_error_integrity_failed
    RollbackFailureReason.SIGNATURE_MISMATCH -> R.string.rollback_error_signature_mismatch
    RollbackFailureReason.DOWNGRADE_BLOCKED -> R.string.rollback_error_downgrade_blocked
    RollbackFailureReason.UNINSTALL_FAILED -> R.string.rollback_error_uninstall_failed
    RollbackFailureReason.PLAY_ORIGIN_BLOCKED -> R.string.rollback_error_play_origin_blocked
    RollbackFailureReason.LOW_TARGET_SDK_BLOCKED -> R.string.rollback_error_low_target_sdk_blocked
    RollbackFailureReason.PERMISSION_REQUIRED -> R.string.rollback_error_permission_required
    RollbackFailureReason.STORAGE_FULL -> R.string.rollback_error_storage_full
    RollbackFailureReason.ABORTED -> R.string.rollback_error_aborted
    RollbackFailureReason.TIMEOUT -> R.string.rollback_error_timeout
    RollbackFailureReason.INSTALLER_ERROR -> R.string.rollback_error_installer_error
    null -> fallbackRes
}

internal fun resolveRollbackRecoveryActions(
    reason: RollbackFailureReason?,
    packageName: String
): List<InstallRecoveryAction> = when (reason) {
    RollbackFailureReason.PERMISSION_REQUIRED -> listOf(
        InstallRecoveryAction.OPEN_INSTALL_SETTINGS,
        InstallRecoveryAction.OPEN_APP_INFO
    )
    RollbackFailureReason.PLAY_ORIGIN_BLOCKED -> buildList {
        add(InstallRecoveryAction.OPEN_INSTALLER_SETTINGS)
        if (ApkIntegrityVerifier.isValidPackageName(packageName.trim())) {
            add(InstallRecoveryAction.OPEN_IN_PLAY_STORE)
        }
    }
    RollbackFailureReason.LOW_TARGET_SDK_BLOCKED -> listOf(
        InstallRecoveryAction.OPEN_INSTALLER_SETTINGS
    )
    RollbackFailureReason.STORAGE_FULL -> listOf(
        InstallRecoveryAction.OPEN_STORAGE_SETTINGS
    )
    else -> emptyList()
}

internal fun formatRollbackTechnicalDetails(
    packageName: String,
    versionName: String,
    reason: RollbackFailureReason?,
    details: String
): String = buildString {
    append("Package: ").append(packageName)
    if (versionName.isNotBlank()) {
        append("\nTarget version: ").append(versionName)
    }
    if (reason != null) {
        append("\nReason: ").append(reason.name)
    }
    val trimmed = details.trim()
    if (trimmed.isNotBlank()) {
        append("\nDetails: ").append(trimmed)
    }
}

internal suspend fun runNonRootRollbackWithPreflight(
    canProceedWithInstall: suspend () -> Boolean,
    onMissingInstallPermission: () -> Unit,
    resolveBackupTarget: suspend () -> java.io.File?,
    executeRollback: suspend (java.io.File) -> com.apkup.util.RollbackInstallResult,
    onSuccess: () -> Unit,
    onFailure: (RollbackFailureReason?) -> Unit = {},
    onFailureWithDetails: ((RollbackFailureReason?, String) -> Unit)? = null
) {
    if (!canProceedWithInstall()) {
        onMissingInstallPermission()
        return
    }
    val target = resolveBackupTarget()
    if (target == null) {
        onFailureWithDetails?.invoke(RollbackFailureReason.MISSING_BACKUP, "")
        onFailure(RollbackFailureReason.MISSING_BACKUP)
        return
    }
    val res = executeRollback(target)
    if (res.success) {
        onSuccess()
    } else {
        onFailureWithDetails?.invoke(res.failureReason, res.details)
        onFailure(res.failureReason)
    }
}
