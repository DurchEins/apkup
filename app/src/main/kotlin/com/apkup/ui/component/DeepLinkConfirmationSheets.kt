package com.apkup.ui.component

import android.content.pm.PackageManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.apkup.R
import com.apkup.data.deeplink.DeepLinkAction
import com.apkup.data.fdroid.FDroidRepoConfig
import com.apkup.data.fdroid.FDroidRepoError
import com.apkup.data.fdroid.FDroidRepoValidationException
import com.apkup.data.obtainium.ObtainiumManager
import com.apkup.data.snack.SnackVisualType
import com.apkup.data.snack.TextSnack
import com.apkup.data.ui.AppsUiState
import com.apkup.repository.RepoMappingManager
import com.apkup.ui.screen.ObtainiumImportBottomSheet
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
        is DeepLinkAction.Invalid,
        is DeepLinkAction.NavigateScreen,
        DeepLinkAction.OpenApp -> Unit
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

    ApkUpModalBottomSheet(
        onDismissRequest = onDismiss,
        paneTitle = stringResource(R.string.deeplink_fdroid_sheet_title),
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
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.semantics { heading() }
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
                            val validationError = (result.exceptionOrNull() as? FDroidRepoValidationException)?.error
                            val isDuplicate = validationError == FDroidRepoError.ALREADY_CONFIGURED
                            val message = when {
                                isDuplicate -> resources.getString(R.string.deeplink_fdroid_duplicate_snack)
                                validationError != null -> resources.getString(validationError.toStringRes())
                                else -> resources.getString(R.string.deeplink_error_generic)
                            }
                            snackBar.snackBar(
                                coroutineScope,
                                TextSnack(
                                    message,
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

    ObtainiumImportBottomSheet(
        preview = preview,
        onDismiss = onDismiss,
        onConfirmImport = { importMappings, importFDroidRepos, selectedWatchedPackages ->
            settingsViewModel.applyObtainiumImport(
                preview = preview,
                importInstalledMappings = importMappings,
                importFDroidRepos = importFDroidRepos,
                selectedWatchedPackages = selectedWatchedPackages
            )
            appsViewModel.refresh(false)
            onDismiss()
        }
    )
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

    ApkUpModalBottomSheet(
        onDismissRequest = onDismiss,
        paneTitle = stringResource(R.string.deeplink_add_app_sheet_title),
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
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.semantics { heading() }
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
                @Suppress("DEPRECATION")
                val list = pm.getInstalledPackages(PackageManager.MATCH_ALL)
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
