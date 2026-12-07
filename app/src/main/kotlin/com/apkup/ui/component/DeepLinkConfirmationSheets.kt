package com.apkup.ui.component

import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.apkup.R
import com.apkup.data.deeplink.DeepLinkAction
import com.apkup.data.fdroid.FDroidRepoConfig
import com.apkup.data.obtainium.ObtainiumManager
import com.apkup.data.snack.SnackVisualType
import com.apkup.data.snack.TextSnack
import com.apkup.data.ui.AppsUiState
import com.apkup.repository.RepoMappingManager
import com.apkup.ui.theme.ApkUpTheme
import com.apkup.util.ApkIntegrityVerifier
import com.apkup.util.SnackBar
import com.apkup.viewmodel.AppsViewModel
import com.apkup.viewmodel.SettingsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

@Composable
fun DeepLinkActionSheetHost(
    action: DeepLinkAction,
    appsViewModel: AppsViewModel,
    settingsViewModel: SettingsViewModel,
    onDismiss: () -> Unit,
    repoMappingManager: RepoMappingManager = koinInject(),
    snackBar: SnackBar = koinInject()
) {
    when (action) {
        is DeepLinkAction.AddFDroidRepo -> {
            FDroidRepoDeepLinkSheet(
                config = action.config,
                settingsViewModel = settingsViewModel,
                snackBar = snackBar,
                onDismiss = onDismiss
            )
        }
        is DeepLinkAction.ImportObtainium -> {
            ObtainiumDeepLinkImportSheet(
                rawJson = action.rawJson,
                appsViewModel = appsViewModel,
                settingsViewModel = settingsViewModel,
                onDismiss = onDismiss
            )
        }
        is DeepLinkAction.AddAppOrRepo -> {
            AddAppDeepLinkSheet(
                action = action,
                appsViewModel = appsViewModel,
                settingsViewModel = settingsViewModel,
                repoMappingManager = repoMappingManager,
                snackBar = snackBar,
                onDismiss = onDismiss
            )
        }
        is DeepLinkAction.Invalid -> Unit
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FDroidRepoDeepLinkSheet(
    config: FDroidRepoConfig,
    settingsViewModel: SettingsViewModel,
    snackBar: SnackBar,
    onDismiss: () -> Unit
) {
    val sheetState = rememberExpandedModalSheetState()
    val resources = LocalResources.current
    val coroutineScope = rememberCoroutineScope()
    val extendedColors = ApkUpTheme.colors
    var nameInput by remember(config) { mutableStateOf(config.name) }
    val normalizedFp = config.normalizedFingerprint

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { SheetDragHandle() }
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.deeplink_fdroid_sheet_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.deeplink_fdroid_sheet_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            OutlinedTextField(
                value = nameInput,
                onValueChange = { if (it.length <= 120) nameInput = it },
                label = { Text(stringResource(R.string.deeplink_fdroid_name_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = stringResource(R.string.deeplink_fdroid_url_label),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = config.normalizedUrl,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            if (normalizedFp.isNotEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = extendedColors.successContainer,
                    border = BorderStroke(1.dp, extendedColors.success.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = extendedColors.success,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(R.string.deeplink_fdroid_fingerprint_pinned),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = extendedColors.onSuccessContainer
                            )
                        }
                        Text(
                            text = normalizedFp.chunked(4).joinToString(" "),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = extendedColors.onSuccessContainer
                        )
                    }
                }
            } else {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = extendedColors.warningContainer,
                    border = BorderStroke(1.dp, extendedColors.warning.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = extendedColors.warning,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = stringResource(R.string.deeplink_fdroid_fingerprint_tofu_title),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = extendedColors.onWarningContainer
                            )
                            Text(
                                text = stringResource(R.string.deeplink_fdroid_fingerprint_tofu_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = extendedColors.onWarningContainer
                            )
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
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                    shape = CircleShape
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
                Button(
                    onClick = {
                        val finalName = nameInput.trim().ifEmpty { config.name }
                        val result = settingsViewModel.addFDroidRepoConfig(
                            rawUrl = config.url,
                            explicitName = finalName,
                            explicitFingerprint = normalizedFp,
                            allowLanHosts = false
                        )
                        if (result.isSuccess) {
                            snackBar.snackBar(
                                coroutineScope,
                                TextSnack(
                                    resources.getString(R.string.deeplink_fdroid_added_snack, finalName),
                                    visualType = SnackVisualType.SUCCESS
                                )
                            )
                        } else {
                            val isDuplicate = result.exceptionOrNull()?.message
                                ?.contains("already", ignoreCase = true) == true
                            snackBar.snackBar(
                                coroutineScope,
                                TextSnack(
                                    resources.getString(
                                        if (isDuplicate) R.string.deeplink_fdroid_duplicate_snack
                                        else R.string.deeplink_error_generic
                                    ),
                                    visualType = if (isDuplicate) SnackVisualType.INFO else SnackVisualType.ERROR
                                )
                            )
                        }
                        onDismiss()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                    shape = CircleShape
                ) {
                    Text(stringResource(R.string.deeplink_fdroid_confirm))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ObtainiumDeepLinkImportSheet(
    rawJson: String,
    appsViewModel: AppsViewModel,
    settingsViewModel: SettingsViewModel,
    onDismiss: () -> Unit
) {
    val installedPackages = rememberInstalledPackages(appsViewModel)
    val preview = remember(rawJson, installedPackages) {
        ObtainiumManager.buildImportPreview(rawJson, installedPackages)
    }

    val sheetState = rememberExpandedModalSheetState()
    var importMappings by remember(preview) { mutableStateOf(preview.matchedInstalledBindings.isNotEmpty()) }
    var importFDroidRepos by remember(preview) { mutableStateOf(preview.detectedFDroidRepos.isNotEmpty()) }
    val selectedWatched = remember(preview) {
        mutableStateMapOf<String, Boolean>().apply {
            preview.uninstalledCandidateApps.forEach { put(it.packageName, true) }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { SheetDragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.obtainium_import_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = stringResource(R.string.obtainium_import_subtitle, preview.totalEntries),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (!preview.hasAnyImportableData) {
                    item {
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
                        item {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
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
                                            text = stringResource(
                                                R.string.obtainium_import_section_mappings,
                                                preview.matchedInstalledBindings.size
                                            ),
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        val sampleNames = preview.matchedInstalledBindings.keys
                                            .take(4)
                                            .joinToString(", ") { pkg ->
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

                    if (preview.detectedFDroidRepos.isNotEmpty()) {
                        item {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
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
                                            text = stringResource(
                                                R.string.obtainium_import_section_fdroid,
                                                preview.detectedFDroidRepos.size
                                            ),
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
                        item {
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
                                    text = stringResource(
                                        R.string.obtainium_import_official_fdroid_hint,
                                        enabledSourcesLabel
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }
                    }

                    if (preview.uninstalledCandidateApps.isNotEmpty()) {
                        item {
                            Text(
                                text = stringResource(
                                    R.string.obtainium_import_section_watched,
                                    preview.uninstalledCandidateApps.size
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = stringResource(R.string.obtainium_import_watched_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        items(
                            items = preview.uninstalledCandidateApps,
                            key = { it.packageName }
                        ) { candidate ->
                            val checked = selectedWatched[candidate.packageName] == true
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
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
                                    Checkbox(checked = checked, onCheckedChange = null)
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

                if (preview.skippedEntriesCount > 0) {
                    item {
                        Text(
                            text = stringResource(
                                R.string.obtainium_import_skipped_hint,
                                preview.skippedEntriesCount
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            val chosenWatchedSet = selectedWatched.filterValues { it }.keys
            val hasSelection = (importMappings && preview.matchedInstalledBindings.isNotEmpty()) ||
                (importFDroidRepos && preview.detectedFDroidRepos.isNotEmpty()) ||
                preview.enableOfficialFDroid ||
                preview.enableIzzyOnDroid ||
                chosenWatchedSet.isNotEmpty()

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FilledTonalButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                    shape = CircleShape
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
                Button(
                    onClick = {
                        settingsViewModel.applyObtainiumImport(
                            preview = preview,
                            importInstalledMappings = importMappings,
                            importFDroidRepos = importFDroidRepos,
                            selectedWatchedPackages = chosenWatchedSet
                        )
                        appsViewModel.refresh(false)
                        onDismiss()
                    },
                    enabled = hasSelection,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                    shape = CircleShape
                ) {
                    Text(stringResource(R.string.obtainium_import_btn_apply))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddAppDeepLinkSheet(
    action: DeepLinkAction.AddAppOrRepo,
    appsViewModel: AppsViewModel,
    settingsViewModel: SettingsViewModel,
    repoMappingManager: RepoMappingManager,
    snackBar: SnackBar,
    onDismiss: () -> Unit
) {
    val sheetState = rememberExpandedModalSheetState()
    val resources = LocalResources.current
    val coroutineScope = rememberCoroutineScope()
    val extendedColors = ApkUpTheme.colors

    val appsState by appsViewModel.state().collectAsStateWithLifecycle()
    val installedApps = remember(appsState) {
        (appsState as? AppsUiState.Success)?.apps
            ?.filterNot { it.isWatchedOnly }
            ?.sortedBy { it.name.lowercase() }
            .orEmpty()
    }
    val installedPackages = rememberInstalledPackages(appsViewModel)

    var packageInput by remember(action) { mutableStateOf(action.packageName.orEmpty()) }
    var appNameInput by remember(action) { mutableStateOf(action.appName.orEmpty()) }
    var showInstalledPicker by remember(action) { mutableStateOf(false) }
    var pickerQuery by remember(action) { mutableStateOf("") }

    val trimmedPkg = packageInput.trim()
    val isPackageValid = ApkIntegrityVerifier.isValidPackageName(trimmedPkg)
    val isInstalledTarget = trimmedPkg.isNotEmpty() && trimmedPkg in installedPackages
    val showPackageError = trimmedPkg.isNotEmpty() && !isPackageValid

    val forgeLabel = when {
        action.repoBinding.isCodeberg -> stringResource(R.string.source_codeberg)
        action.repoBinding.isGitLab -> stringResource(R.string.source_gitlab)
        else -> stringResource(R.string.source_github)
    }
    val forgeIconRes = when {
        action.repoBinding.isCodeberg -> R.drawable.ic_codeberg
        action.repoBinding.isGitLab -> R.drawable.ic_gitlab
        else -> R.drawable.ic_github
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { SheetDragHandle() }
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(forgeIconRes),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.deeplink_add_app_sheet_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.deeplink_add_app_sheet_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = "$forgeLabel · ${action.repoBinding.resolvedHost}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                    Text(
                        text = action.repoBinding.repo,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = action.rawUrl,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            OutlinedTextField(
                value = packageInput,
                onValueChange = { packageInput = it },
                label = { Text(stringResource(R.string.deeplink_add_app_package_label)) },
                placeholder = { Text(stringResource(R.string.deeplink_add_app_package_hint)) },
                isError = showPackageError,
                supportingText = if (showPackageError) {
                    { Text(stringResource(R.string.deeplink_add_app_package_invalid)) }
                } else null,
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            if (isInstalledTarget) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = extendedColors.successContainer
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = extendedColors.success,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = stringResource(R.string.deeplink_add_app_installed_badge),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = extendedColors.onSuccessContainer
                        )
                    }
                }
            } else {
                OutlinedTextField(
                    value = appNameInput,
                    onValueChange = { if (it.length <= 120) appNameInput = it },
                    label = { Text(stringResource(R.string.deeplink_add_app_name_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (installedApps.isNotEmpty()) {
                TextButton(
                    onClick = { showInstalledPicker = !showInstalledPicker },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(
                        text = stringResource(
                            if (showInstalledPicker) R.string.deeplink_add_app_hide_installed
                            else R.string.deeplink_add_app_pick_installed
                        )
                    )
                }
            }

            if (showInstalledPicker && installedApps.isNotEmpty()) {
                val filteredApps = remember(installedApps, pickerQuery) {
                    val q = pickerQuery.trim().lowercase()
                    if (q.isEmpty()) installedApps.take(25)
                    else installedApps.filter {
                        it.name.lowercase().contains(q) || it.packageName.lowercase().contains(q)
                    }.take(25)
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = pickerQuery,
                            onValueChange = { pickerQuery = it },
                            placeholder = { Text(stringResource(R.string.deeplink_add_app_package_hint)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        filteredApps.forEach { app ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        packageInput = app.packageName
                                        appNameInput = app.name
                                        showInstalledPicker = false
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = app.name,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = app.packageName,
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FilledTonalButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                    shape = CircleShape
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
                Button(
                    onClick = {
                        when {
                            action.repoBinding.isCodeberg && !settingsViewModel.getUseCodeberg() ->
                                settingsViewModel.setUseCodeberg(true)
                            action.repoBinding.isGitLab && !settingsViewModel.getUseGitLab() ->
                                settingsViewModel.setUseGitLab(true)
                            action.repoBinding.isGitHub && !settingsViewModel.getUseGitHub() ->
                                settingsViewModel.setUseGitHub(true)
                        }

                        if (isInstalledTarget) {
                            repoMappingManager.setCustomBinding(trimmedPkg, action.repoBinding)
                            appsViewModel.refresh(false)
                            snackBar.snackBar(
                                coroutineScope,
                                TextSnack(
                                    resources.getString(
                                        R.string.deeplink_add_app_linked_snack,
                                        trimmedPkg,
                                        action.repoBinding.repo
                                    ),
                                    visualType = SnackVisualType.SUCCESS
                                )
                            )
                        } else {
                            val addResult = appsViewModel.addWatchedAppDetailed(
                                packageName = trimmedPkg,
                                appName = appNameInput.trim(),
                                repoUrlOrSlug = action.rawUrl,
                                platformType = action.repoBinding.type
                            )
                            if (addResult == AppsViewModel.WatchAppAddResult.SUCCESS) {
                                snackBar.snackBar(
                                    coroutineScope,
                                    TextSnack(
                                        resources.getString(
                                            R.string.deeplink_add_app_watched_snack,
                                            appNameInput.trim().ifBlank { trimmedPkg }
                                        ),
                                        visualType = SnackVisualType.SUCCESS
                                    )
                                )
                            } else {
                                snackBar.snackBar(
                                    coroutineScope,
                                    TextSnack(
                                        resources.getString(R.string.deeplink_error_generic),
                                        visualType = SnackVisualType.ERROR
                                    )
                                )
                            }
                        }
                        onDismiss()
                    },
                    enabled = isPackageValid,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                    shape = CircleShape
                ) {
                    Text(
                        stringResource(
                            if (isInstalledTarget) R.string.deeplink_add_app_confirm_link
                            else R.string.deeplink_add_app_confirm_watch
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun rememberInstalledPackages(appsViewModel: AppsViewModel): Set<String> {
    val context = LocalContext.current
    val appsState by appsViewModel.state().collectAsStateWithLifecycle()
    val installedFromState = remember(appsState) {
        (appsState as? AppsUiState.Success)?.apps
            ?.filterNot { it.isWatchedOnly }
            ?.mapTo(HashSet()) { it.packageName }
            .orEmpty()
    }
    val installedFromPm by produceState(initialValue = emptySet<String>(), key1 = context) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val pm = context.packageManager
                val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getInstalledPackages(0)
                }
                list.mapTo(HashSet()) { it.packageName }
            }.getOrDefault(emptySet())
        }
    }
    return remember(installedFromState, installedFromPm) {
        installedFromState + installedFromPm
    }
}

@Composable
private fun SheetDragHandle() {
    Box(
        modifier = Modifier
            .padding(vertical = 12.dp)
            .width(36.dp)
            .height(4.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.outlineVariant)
    )
}
