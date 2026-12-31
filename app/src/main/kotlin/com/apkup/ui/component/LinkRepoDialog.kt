package com.apkup.ui.component

import android.content.Context
import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.apkup.R
import com.apkup.data.repomapping.ReleaseAssetFilter
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.snack.SnackVisualType
import com.apkup.data.snack.TextSnack
import com.apkup.data.starred.AutoDetectCandidate
import com.apkup.data.starred.AutoDetectForgeWarningKind
import com.apkup.data.starred.AutoDetectResult
import com.apkup.data.starred.DiscoveryEvidenceTier
import com.apkup.data.starred.SourceAutoDiscoveryManager
import com.apkup.data.starred.StarredForge
import com.apkup.repository.CodebergRepository
import com.apkup.repository.GitHubRepository
import com.apkup.repository.GitLabRepository
import com.apkup.repository.RepoHostValidator
import com.apkup.di.createScopedLanTestClient
import com.apkup.repository.RepoMappingManager
import com.apkup.ui.theme.ApkUpTheme
import com.apkup.util.SnackBar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.koin.compose.koinInject
import java.io.File
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LinkRepoDialog(
    packageName: String,
    appName: String,
    onDismiss: () -> Unit,
    repoMappingManager: RepoMappingManager = koinInject(),
    gitHubRepository: GitHubRepository = koinInject(),
    gitLabRepository: GitLabRepository = koinInject(),
    codebergRepository: CodebergRepository = koinInject(),
    sourceAutoDiscoveryManager: SourceAutoDiscoveryManager = koinInject(),
    snackBar: SnackBar = koinInject(),
    okHttpClient: OkHttpClient = koinInject()
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val openInCustomTab = rememberCustomTabOpener()
    val coroutineScope = rememberCoroutineScope()
    val existingBinding = remember(packageName) { repoMappingManager.getBinding(packageName) }
    val isCustom = remember(packageName) { repoMappingManager.getCustomBindings().containsKey(packageName) }
    val fdroidCacheDir = remember(context) { File(context.cacheDir, "fdroid_cache") }

    val sheetState = rememberExpandedModalSheetState()
    var selectedType by remember { mutableStateOf(existingBinding?.type ?: "github") }
    var repoInput by remember { mutableStateOf(existingBinding?.repo.orEmpty()) }
    var hostInput by remember { mutableStateOf(existingBinding?.host.orEmpty()) }
    var assetFilterInput by remember { mutableStateOf(existingBinding?.assetFilterRegex.orEmpty()) }
    var displayLabelInput by remember { mutableStateOf(existingBinding?.displayLabel.orEmpty()) }
    val isRegexValid = remember(assetFilterInput) { ReleaseAssetFilter.isValidRegex(assetFilterInput) }

    var isTesting by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<LinkRepoTestResult?>(null) }
    var testJob by remember { mutableStateOf<Job?>(null) }

    var isAutoDetecting by remember { mutableStateOf(false) }
    var autoDetectResult by remember { mutableStateOf<AutoDetectResult?>(null) }
    var autoDetectJob by remember { mutableStateOf<Job?>(null) }
    var prefilledFromAutoDetect by remember { mutableStateOf(false) }

    DisposableEffect(packageName) {
        onDispose {
            autoDetectJob?.cancel()
            testJob?.cancel()
        }
    }

    fun launchBindingTest(binding: RepoBinding) {
        testJob?.cancel()
        isTesting = true
        testResult = null
        testJob = coroutineScope.launch {
            try {
                val res = runTest(context, binding, gitHubRepository, gitLabRepository, codebergRepository, okHttpClient)
                testResult = res
            } finally {
                isTesting = false
            }
        }
    }

    ApkUpModalBottomSheet(
        onDismissRequest = onDismiss,
        paneTitle = stringResource(R.string.link_repo_dialog_title),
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
        LinkRepoSheetContent(
            packageName = packageName,
            appName = appName,
            selectedType = selectedType,
            repoInput = repoInput,
            hostInput = hostInput,
            assetFilterInput = assetFilterInput,
            displayLabelInput = displayLabelInput,
            isRegexValid = isRegexValid,
            isTesting = isTesting,
            testResult = testResult,
            isCustomOrExisting = isCustom || existingBinding != null,
            isAutoDetecting = isAutoDetecting,
            autoDetectResult = autoDetectResult,
            prefilledFromAutoDetect = prefilledFromAutoDetect,
            onSelectType = { newType ->
                selectedType = newType
                testResult = null
                prefilledFromAutoDetect = false
            },
            onRepoInputChange = { newInput ->
                repoInput = newInput
                testResult = null
                prefilledFromAutoDetect = false
                val pastedUrl = normalizePastedRepoUrlOrNull(newInput)
                if (pastedUrl != null) {
                    val parsed = repoMappingManager.parseRepoUrl(
                        pastedUrl,
                        allowLanHosts = true,
                        hintSource = selectedType
                    )
                    if (parsed != null) {
                        selectedType = parsed.type
                        repoInput = parsed.repo
                        if (!parsed.host.isNullOrBlank()) {
                            hostInput = parsed.host
                        }
                    }
                }
            },
            onHostInputChange = { newHost ->
                hostInput = newHost
                testResult = null
            },
            onAssetFilterInputChange = { newFilter ->
                assetFilterInput = newFilter
                testResult = null
            },
            onDisplayLabelInputChange = { newLabel ->
                displayLabelInput = newLabel
            },
            onAutoDetect = {
                autoDetectJob?.cancel()
                isAutoDetecting = true
                val shouldForceRefresh = autoDetectResult != null
                autoDetectJob = coroutineScope.launch {
                    try {
                        autoDetectResult = sourceAutoDiscoveryManager.discoverSources(
                            packageName = packageName,
                            appName = appName,
                            fdroidCacheDir = fdroidCacheDir,
                            forceRefresh = shouldForceRefresh
                        )
                    } finally {
                        isAutoDetecting = false
                    }
                }
            },
            onCancelAutoDetect = {
                autoDetectJob?.cancel()
                autoDetectJob = null
                isAutoDetecting = false
            },
            onApplyCandidate = { candidate ->
                selectedType = candidate.binding.type
                repoInput = candidate.binding.repo
                hostInput = candidate.binding.host.orEmpty()
                prefilledFromAutoDetect = true
                val effectiveBinding = buildBinding(
                    manager = repoMappingManager,
                    type = candidate.binding.type,
                    repoInput = candidate.binding.repo,
                    hostInput = candidate.binding.host.orEmpty(),
                    assetFilterInput = assetFilterInput,
                    displayLabelInput = displayLabelInput
                ) ?: candidate.binding
                launchBindingTest(effectiveBinding)
            },
            onSaveNowCandidate = { candidate ->
                performOneTapSaveWithUndo(
                    packageName = packageName,
                    appName = appName,
                    binding = candidate.binding,
                    repoMappingManager = repoMappingManager,
                    snackBar = snackBar,
                    coroutineScope = coroutineScope,
                    savedMessage = resources.getString(R.string.link_repo_saved_snack, appName),
                    undoLabel = resources.getString(R.string.link_repo_auto_detect_undo),
                    undoneMessage = resources.getString(R.string.link_repo_auto_detect_undone_snack, appName),
                    onDismiss = onDismiss
                )
            },
            onOpenPreviewUrl = { url -> openInCustomTab(url) },
            onTestConnection = {
                val binding = buildBinding(
                    manager = repoMappingManager,
                    type = selectedType,
                    repoInput = repoInput,
                    hostInput = hostInput,
                    assetFilterInput = assetFilterInput,
                    displayLabelInput = displayLabelInput
                )
                if (binding == null) {
                    testResult = LinkRepoTestResult.Error(resources.getString(R.string.link_repo_invalid_format))
                } else {
                    launchBindingTest(binding)
                }
            },
            onDismiss = onDismiss,
            onSave = {
                val binding = buildBinding(
                    manager = repoMappingManager,
                    type = selectedType,
                    repoInput = repoInput,
                    hostInput = hostInput,
                    assetFilterInput = assetFilterInput,
                    displayLabelInput = displayLabelInput
                )
                if (binding != null) {
                    repoMappingManager.setCustomBinding(packageName, binding)
                    snackBar.snackBar(
                        coroutineScope,
                        TextSnack(
                            message = resources.getString(R.string.link_repo_saved_snack, appName),
                            visualType = SnackVisualType.SUCCESS
                        )
                    )
                    onDismiss()
                } else {
                    testResult = LinkRepoTestResult.Error(resources.getString(R.string.link_repo_invalid_format))
                }
            },
            onUnlink = {
                repoMappingManager.setCustomBinding(packageName, null)
                snackBar.snackBar(
                    coroutineScope,
                    TextSnack(
                        message = resources.getString(R.string.link_repo_unlinked_snack, appName),
                        visualType = SnackVisualType.SUCCESS
                    )
                )
                onDismiss()
            },
            showDragHandle = false,
            scrollable = true
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LinkRepoSheetContent(
    packageName: String,
    appName: String,
    selectedType: String,
    repoInput: String,
    hostInput: String,
    assetFilterInput: String,
    displayLabelInput: String,
    isRegexValid: Boolean,
    isTesting: Boolean,
    testResult: LinkRepoTestResult?,
    isCustomOrExisting: Boolean,
    isAutoDetecting: Boolean,
    autoDetectResult: AutoDetectResult?,
    prefilledFromAutoDetect: Boolean,
    onSelectType: (String) -> Unit,
    onRepoInputChange: (String) -> Unit,
    onHostInputChange: (String) -> Unit,
    onAssetFilterInputChange: (String) -> Unit,
    onDisplayLabelInputChange: (String) -> Unit,
    onAutoDetect: () -> Unit,
    onCancelAutoDetect: () -> Unit,
    onApplyCandidate: (AutoDetectCandidate) -> Unit,
    onSaveNowCandidate: (AutoDetectCandidate) -> Unit,
    onOpenPreviewUrl: (String) -> Unit,
    onTestConnection: () -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    onUnlink: () -> Unit,
    modifier: Modifier = Modifier,
    showDragHandle: Boolean = false,
    scrollable: Boolean = true
) {
    val isLargeFont = LocalDensity.current.fontScale >= 1.5f
    val isReducedMotion = ApkUpTheme.isReducedMotion

    val columnModifier = if (scrollable) {
        modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 24.dp)
            .padding(bottom = 28.dp)
    } else {
        modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .padding(bottom = 28.dp)
    }

    Column(
        modifier = columnModifier,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (showDragHandle) {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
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

        // Header
        ModalSheetHeader(
            title = stringResource(R.string.link_repo_dialog_title),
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
                        painter = painterResource(forgeIconRes(selectedType)),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            },
            subtitleContent = {
                Text(
                    text = appName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (packageName.isNotBlank()) {
                    Text(
                        text = packageName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (isLargeFont) 2 else 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        )

        Text(
            text = stringResource(R.string.link_repo_dialog_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // 10A (#67) Auto-detect section
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val autoDetectAnnouncement = when {
                isAutoDetecting -> stringResource(R.string.link_repo_auto_detect_searching)
                autoDetectResult != null -> {
                    val warningMessages = autoDetectResult.warnings.map { warning ->
                        when (warning.kind) {
                            AutoDetectForgeWarningKind.RATE_LIMITED ->
                                stringResource(R.string.link_repo_auto_detect_rate_limited, warning.forge.displayName)
                            AutoDetectForgeWarningKind.NETWORK_OR_HTTP_ERROR ->
                                stringResource(R.string.link_repo_auto_detect_forge_error, warning.forge.displayName)
                        }
                    }
                    val resultSummary = if (autoDetectResult.candidates.isEmpty()) {
                        stringResource(R.string.link_repo_auto_detect_empty)
                    } else {
                        stringResource(R.string.a11y_link_repo_auto_detect_found, autoDetectResult.candidates.size)
                    }
                    (warningMessages + resultSummary).joinToString(". ")
                }
                else -> null
            }
            StatusAnnouncementRegion(
                announcement = autoDetectAnnouncement,
                mode = LiveRegionMode.Polite
            )
            if (isAutoDetecting) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Text(
                            text = stringResource(R.string.link_repo_auto_detect_searching),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                OutlinedButton(
                    onClick = onCancelAutoDetect,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.link_repo_auto_detect_cancel),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            } else {
                FilledTonalButton(
                    onClick = onAutoDetect,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.link_repo_auto_detect_btn),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Text(
                text = stringResource(R.string.link_repo_auto_detect_privacy_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (autoDetectResult != null) {
            autoDetectResult.warnings.forEach { warning ->
                val warningText = when (warning.kind) {
                    AutoDetectForgeWarningKind.RATE_LIMITED ->
                        stringResource(R.string.link_repo_auto_detect_rate_limited, warning.forge.displayName)
                    AutoDetectForgeWarningKind.NETWORK_OR_HTTP_ERROR ->
                        stringResource(R.string.link_repo_auto_detect_forge_error, warning.forge.displayName)
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = ApkUpTheme.colors.warningContainer
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = null,
                            tint = ApkUpTheme.colors.onWarningContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = warningText,
                            style = MaterialTheme.typography.bodySmall,
                            color = ApkUpTheme.colors.onWarningContainer
                        )
                    }
                }
            }

            if (autoDetectResult.candidates.isEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Text(
                        text = stringResource(R.string.link_repo_auto_detect_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    autoDetectResult.candidates.forEach { candidate ->
                        AutoDetectCandidateCard(
                            candidate = candidate,
                            isLargeFont = isLargeFont,
                            onApply = { onApplyCandidate(candidate) },
                            onSaveNow = { onSaveNowCandidate(candidate) }
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                HorizontalDivider(modifier = Modifier.weight(1f))
                Text(
                    text = stringResource(R.string.link_repo_auto_detect_manual_divider),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                HorizontalDivider(modifier = Modifier.weight(1f))
            }
        }

        // Manual repository configuration card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainer
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(R.string.link_repo_platform),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                LinkRepoPlatformSelector(
                    selectedType = selectedType,
                    isLargeFont = isLargeFont,
                    onSelectType = onSelectType
                )

                OutlinedTextField(
                    value = repoInput,
                    onValueChange = onRepoInputChange,
                    label = { Text(stringResource(R.string.link_repo_input_label)) },
                    placeholder = { Text(stringResource(R.string.link_repo_input_hint)) },
                    singleLine = !isLargeFont,
                    modifier = Modifier.fillMaxWidth()
                )

                val previewBinding = remember(repoInput, selectedType, hostInput) {
                    buildBinding(
                        manager = null,
                        type = selectedType,
                        repoInput = repoInput,
                        hostInput = hostInput,
                        assetFilterInput = "",
                        displayLabelInput = ""
                    )
                }
                AnimatedVisibility(
                    visible = previewBinding != null,
                    enter = if (isReducedMotion) fadeIn() else fadeIn() + expandVertically(),
                    exit = if (isReducedMotion) fadeOut() else fadeOut() + shrinkVertically()
                ) {
                    previewBinding?.let { parsed ->
                        ApkUpActionSurface(
                            onClick = { onOpenPreviewUrl(parsed.webUrl) },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .heightIn(min = 48.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    painter = painterResource(forgeIconRes(parsed.type)),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "${stringResource(R.string.link_repo_preview_label)}: ${forgeDisplayName(parsed.type)} · ${parsed.repo}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    maxLines = if (isLargeFont) 2 else 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Icon(
                                    painter = painterResource(R.drawable.ic_open_in_new),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                    }
                }

                if (prefilledFromAutoDetect) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = ApkUpTheme.colors.infoContainer
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Info,
                                contentDescription = null,
                                tint = ApkUpTheme.colors.onInfoContainer,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(R.string.link_repo_auto_detect_prefilled_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = ApkUpTheme.colors.onInfoContainer
                            )
                        }
                    }
                }

                if (selectedType == "gitlab" || selectedType == "codeberg") {
                    OutlinedTextField(
                        value = hostInput,
                        onValueChange = onHostInputChange,
                        label = { Text(stringResource(R.string.link_repo_host_label)) },
                        placeholder = {
                            Text(
                                stringResource(
                                    if (selectedType == "codeberg") R.string.link_repo_host_hint_codeberg
                                    else R.string.link_repo_host_hint
                                )
                            )
                        },
                        singleLine = !isLargeFont,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                ApkUpValidatedOutlinedTextField(
                    value = assetFilterInput,
                    onValueChange = onAssetFilterInputChange,
                    label = stringResource(R.string.link_repo_regex_label),
                    placeholder = stringResource(R.string.link_repo_regex_hint),
                    errorMessage = if (!isRegexValid) {
                        stringResource(R.string.link_repo_regex_invalid)
                    } else null,
                    singleLine = !isLargeFont,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = displayLabelInput,
                    onValueChange = onDisplayLabelInputChange,
                    label = { Text(stringResource(R.string.repo_link_custom_label)) },
                    singleLine = !isLargeFont,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedButton(
                    onClick = onTestConnection,
                    enabled = !isTesting && repoInput.isNotBlank() && isRegexValid,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    if (isTesting) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.link_repo_testing))
                    } else {
                        Text(stringResource(R.string.link_repo_btn_test))
                    }
                }

                testResult?.let { result ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = when (result) {
                            is LinkRepoTestResult.Success -> MaterialTheme.colorScheme.primaryContainer
                            is LinkRepoTestResult.Warning -> MaterialTheme.colorScheme.tertiaryContainer
                            is LinkRepoTestResult.Error -> MaterialTheme.colorScheme.errorContainer
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = when (result) {
                                    is LinkRepoTestResult.Success -> Icons.Filled.CheckCircle
                                    is LinkRepoTestResult.Warning -> Icons.Filled.Warning
                                    is LinkRepoTestResult.Error -> Icons.Filled.Warning
                                },
                                contentDescription = null,
                                tint = when (result) {
                                    is LinkRepoTestResult.Success -> MaterialTheme.colorScheme.onPrimaryContainer
                                    is LinkRepoTestResult.Warning -> MaterialTheme.colorScheme.onTertiaryContainer
                                    is LinkRepoTestResult.Error -> MaterialTheme.colorScheme.onErrorContainer
                                },
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = result.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = when (result) {
                                    is LinkRepoTestResult.Success -> MaterialTheme.colorScheme.onPrimaryContainer
                                    is LinkRepoTestResult.Warning -> MaterialTheme.colorScheme.onTertiaryContainer
                                    is LinkRepoTestResult.Error -> MaterialTheme.colorScheme.onErrorContainer
                                }
                            )
                        }
                    }
                }
            }
        }

        // Bottom actions
        if (isLargeFont) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onSave,
                    enabled = repoInput.isNotBlank() && isRegexValid,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(stringResource(R.string.link_repo_btn_save))
                }
                FilledTonalButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FilledTonalButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
                Button(
                    onClick = onSave,
                    enabled = repoInput.isNotBlank() && isRegexValid,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(stringResource(R.string.link_repo_btn_save))
                }
            }
        }

        if (isCustomOrExisting) {
            TextButton(
                onClick = onUnlink,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
            ) {
                Text(
                    text = stringResource(R.string.link_repo_btn_unlink),
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LinkRepoPlatformSelector(
    selectedType: String,
    isLargeFont: Boolean,
    onSelectType: (String) -> Unit
) {
    val platforms = listOf(
        Triple("github", "GitHub", R.drawable.ic_github),
        Triple("gitlab", "GitLab", R.drawable.ic_gitlab),
        Triple("codeberg", "Codeberg", R.drawable.ic_codeberg)
    )

    if (isLargeFont) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            platforms.forEach { (id, label, iconRes) ->
                FilterChip(
                    selected = selectedType == id,
                    onClick = { onSelectType(id) },
                    modifier = Modifier.heightIn(min = 48.dp),
                    leadingIcon = {
                        Icon(
                            painter = painterResource(iconRes),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = { Text(label) }
                )
            }
        }
    } else {
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            platforms.forEachIndexed { index, (id, label, iconRes) ->
                SegmentedButton(
                    selected = selectedType == id,
                    onClick = { onSelectType(id) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = platforms.size),
                    icon = {
                        Icon(
                            painter = painterResource(iconRes),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                ) {
                    Text(label, maxLines = 1)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AutoDetectCandidateCard(
    candidate: AutoDetectCandidate,
    isLargeFont: Boolean,
    onApply: () -> Unit,
    onSaveNow: () -> Unit
) {
    val canOneTapSave = SourceAutoDiscoveryManager.isSafeOneTapSave(candidate)
    val isHighConfidence = candidate.evidenceTier.isHighConfidence && !candidate.isFork && !candidate.isArchived
    val borderColor = if (isHighConfidence) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    painter = painterResource(forgeIconRes(candidate.forge.typeKey)),
                    contentDescription = null,
                    tint = if (candidate.isFork || candidate.isArchived) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.size(18.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = candidate.binding.repo,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = if (isLargeFont) 3 else 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!candidate.binding.host.isNullOrBlank()) {
                        Text(
                            text = candidate.binding.host,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (candidate.isFDroidMatch) {
                    CandidateBadgePill(
                        label = stringResource(R.string.link_repo_auto_detect_badge_fdroid),
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                } else if (candidate.evidenceTier == DiscoveryEvidenceTier.EXACT_PACKAGE_ID ||
                    candidate.evidenceTier == DiscoveryEvidenceTier.MANIFEST_APP_ID
                ) {
                    CandidateBadgePill(
                        label = stringResource(R.string.link_repo_auto_detect_badge_exact),
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }

                if (candidate.hasApkRelease) {
                    CandidateBadgePill(
                        label = stringResource(R.string.link_repo_auto_detect_badge_apk),
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }

                if (candidate.isFork) {
                    CandidateBadgePill(
                        label = stringResource(R.string.link_repo_auto_detect_badge_fork),
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    )
                }

                if (candidate.isArchived) {
                    CandidateBadgePill(
                        label = stringResource(R.string.link_repo_auto_detect_badge_archived),
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    )
                }

                if (!candidate.isFDroidMatch &&
                    (candidate.evidenceTier == DiscoveryEvidenceTier.NAME_SIMILARITY_SUGGESTION_ONLY ||
                        candidate.evidenceTier == DiscoveryEvidenceTier.REPO_METADATA)
                ) {
                    CandidateBadgePill(
                        label = stringResource(R.string.link_repo_auto_detect_badge_similarity),
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Star,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = formatStarCount(candidate.starsCount),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (isLargeFont) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (canOneTapSave) {
                        Button(
                            onClick = onSaveNow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.link_repo_auto_detect_save_now),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        OutlinedButton(
                            onClick = onApply,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.link_repo_auto_detect_apply),
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    } else if (isHighConfidence) {
                        FilledTonalButton(
                            onClick = onApply,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.link_repo_auto_detect_apply),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    } else {
                        OutlinedButton(
                            onClick = onApply,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.link_repo_auto_detect_apply),
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                }
            } else {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (canOneTapSave) {
                        Button(
                            onClick = onSaveNow,
                            modifier = Modifier.heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.link_repo_auto_detect_save_now),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                        OutlinedButton(
                            onClick = onApply,
                            modifier = Modifier.heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.link_repo_auto_detect_apply),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1
                            )
                        }
                    } else if (isHighConfidence) {
                        FilledTonalButton(
                            onClick = onApply,
                            modifier = Modifier.heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.link_repo_auto_detect_apply),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    } else {
                        OutlinedButton(
                            onClick = onApply,
                            modifier = Modifier.heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.link_repo_auto_detect_apply),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CandidateBadgePill(
    label: String,
    containerColor: Color,
    contentColor: Color
) {
    Surface(
        shape = CircleShape,
        color = containerColor
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

private fun formatStarCount(count: Int): String = when {
    count >= 10_000 -> String.format(Locale.getDefault(), "%.1fk", count / 1000.0)
    count >= 1_000 -> String.format(Locale.getDefault(), "%.1fk", count / 1000.0)
    else -> count.coerceAtLeast(0).toString()
}

private fun forgeIconRes(forgeType: String): Int = when (forgeType.lowercase(Locale.ROOT)) {
    "gitlab" -> R.drawable.ic_gitlab
    "codeberg", "forgejo", "gitea" -> R.drawable.ic_codeberg
    else -> R.drawable.ic_github
}

private fun forgeDisplayName(forgeType: String): String = when (forgeType.lowercase(Locale.ROOT)) {
    "gitlab" -> "GitLab"
    "codeberg", "forgejo", "gitea" -> "Codeberg"
    else -> "GitHub"
}

internal fun performOneTapSaveWithUndo(
    packageName: String,
    @Suppress("UNUSED_PARAMETER") appName: String,
    binding: RepoBinding,
    repoMappingManager: RepoMappingManager,
    snackBar: SnackBar,
    coroutineScope: CoroutineScope?,
    savedMessage: String,
    undoLabel: String,
    undoneMessage: String,
    onDismiss: () -> Unit
) {
    val previousCustomBinding = repoMappingManager.getCustomBindings()[packageName]
    repoMappingManager.setCustomBinding(packageName, binding)
    snackBar.snackBar(
        coroutineScope,
        TextSnack(
            message = savedMessage,
            actionLabel = undoLabel,
            duration = SnackbarDuration.Long,
            visualType = SnackVisualType.SUCCESS,
            onAction = {
                repoMappingManager.setCustomBinding(packageName, previousCustomBinding)
                snackBar.emit(
                    TextSnack(
                        message = undoneMessage,
                        visualType = SnackVisualType.INFO
                    )
                )
            }
        )
    )
    onDismiss()
}

internal sealed class LinkRepoTestResult(val message: String) {
    class Success(message: String) : LinkRepoTestResult(message)
    class Warning(message: String) : LinkRepoTestResult(message)
    class Error(message: String) : LinkRepoTestResult(message)
}

internal fun normalizePastedRepoUrlOrNull(rawInput: String): String? {
    val trimmed = rawInput.trim()
    return when {
        trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
        trimmed.startsWith("github.com/", ignoreCase = true) ||
            trimmed.startsWith("www.github.com/", ignoreCase = true) ||
            trimmed.startsWith("gitlab.com/", ignoreCase = true) ||
            trimmed.startsWith("www.gitlab.com/", ignoreCase = true) ||
            trimmed.startsWith("codeberg.org/", ignoreCase = true) ||
            trimmed.startsWith("www.codeberg.org/", ignoreCase = true) -> "https://$trimmed"
        else -> null
    }
}

internal fun buildBinding(
    manager: RepoMappingManager?,
    type: String,
    repoInput: String,
    hostInput: String,
    assetFilterInput: String = "",
    displayLabelInput: String = ""
): RepoBinding? {
    val cleanRegex = assetFilterInput.trim().takeIf { it.isNotEmpty() }
    val cleanDisplayLabel = displayLabelInput.trim().takeIf { it.isNotEmpty() }
    if (cleanRegex != null && !ReleaseAssetFilter.isValidRegex(cleanRegex)) {
        return null
    }
    val supportsCustomHost = type == "gitlab" || type == "codeberg"
    val normalizedInput = normalizePastedRepoUrlOrNull(repoInput) ?: repoInput
    val parsed = manager?.parseRepoUrl(normalizedInput, allowLanHosts = true, hintSource = type)
        ?: RepoMappingManager.parseRepoUrlStatic(normalizedInput, allowLanHosts = true, hintSource = type)
    if (parsed != null) {
        val parsedParts = parsed.repo.split("/").filter { it.isNotBlank() }
        val validTargetArity = if (type == "gitlab") parsedParts.size >= 2 else parsedParts.size == 2
        if (!validTargetArity || !RepoHostValidator.isValidRepoSlugSegments(parsedParts)) {
            return null
        }
        val candidate = if (supportsCustomHost && hostInput.isNotBlank()) {
            parsed.copy(type = type, host = hostInput.trim(), assetFilterRegex = cleanRegex, displayLabel = cleanDisplayLabel)
        } else {
            parsed.copy(
                type = type,
                host = if (supportsCustomHost) parsed.host else null,
                assetFilterRegex = cleanRegex,
                displayLabel = cleanDisplayLabel
            )
        }
        return candidate.takeIf { RepoHostValidator.isAllowedRepoHost(it.resolvedHost, allowLanHosts = true) }
    }
    val trimmed = repoInput.trim()
    if (trimmed.any { it.isWhitespace() || it in "?#@:" }) return null
    val parts = trimmed.split("/").filter { it.isNotBlank() }
    val validArity = if (type == "gitlab") parts.size >= 2 else parts.size == 2
    if (validArity) {
        val cleanedParts = parts.mapIndexed { idx, seg ->
            if (idx == parts.lastIndex) seg.removeSuffix(".git") else seg
        }
        if (!RepoHostValidator.isValidRepoSlugSegments(cleanedParts)) return null
        val candidate = RepoBinding(
            type = type,
            repo = cleanedParts.joinToString("/"),
            host = if (supportsCustomHost && hostInput.isNotBlank()) hostInput.trim() else null,
            assetFilterRegex = cleanRegex,
            displayLabel = cleanDisplayLabel
        )
        return candidate.takeIf { RepoHostValidator.isAllowedRepoHost(it.resolvedHost, allowLanHosts = true) }
    }
    return null
}

internal suspend fun runTest(
    context: Context,
    binding: RepoBinding,
    gitHubRepository: GitHubRepository,
    gitLabRepository: GitLabRepository,
    codebergRepository: CodebergRepository,
    baseOkHttpClient: OkHttpClient
): LinkRepoTestResult = withContext(Dispatchers.IO) {
    try {
        if (binding.isGitLab) {
            val testClient = createScopedLanTestClient(baseOkHttpClient, binding.resolvedHost)
            val isLanTarget = RepoHostValidator.isLanHostOrLocalDomain(binding.resolvedHost)
            val release = gitLabRepository.fetchLatestRelease(
                binding = binding,
                allowLanHost = isLanTarget,
                clientOverride = testClient
            )
                ?: return@withContext LinkRepoTestResult.Error(
                    context.getString(R.string.link_repo_test_failed, "HTTP 404 / Release not found")
                )
            val tag = release.safeTagName.ifBlank { release.safeName }
            val apk = gitLabRepository.extractBestApkLink(
                release = release,
                expectedHost = binding.resolvedHost,
                assetFilterRegex = binding.assetFilterRegex,
                repoPath = binding.repo,
                expectedPort = binding.resolvedPort,
                allowLanHost = isLanTarget
            )
            if (apk != null) {
                LinkRepoTestResult.Success(context.getString(R.string.link_repo_test_success, tag, apk.safeName))
            } else {
                LinkRepoTestResult.Warning(context.getString(R.string.link_repo_test_no_apk, tag))
            }
        } else {
            val release = if (binding.isCodeberg) {
                val testClient = createScopedLanTestClient(baseOkHttpClient, binding.resolvedHost)
                val isLanTarget = RepoHostValidator.isLanHostOrLocalDomain(binding.resolvedHost)
                codebergRepository.fetchLatestRelease(
                    binding = binding,
                    allowLanHost = isLanTarget,
                    clientOverride = testClient
                )
            } else {
                gitHubRepository.fetchLatestRelease(binding.repo)
            } ?: return@withContext LinkRepoTestResult.Error(
                context.getString(R.string.link_repo_test_failed, "HTTP 404 or Rate Limit")
            )
            val tag = release.safeTagName.ifBlank { release.safeName }
            val apk = ReleaseAssetFilter.findBestApk(
                assets = release.safeAssets,
                getFilename = { it.safeName },
                assetFilterRegex = binding.assetFilterRegex.orEmpty()
            )
            if (apk != null) {
                val sizeStr = Formatter.formatFileSize(context, apk.size)
                LinkRepoTestResult.Success(
                    context.getString(R.string.link_repo_test_success, tag, "${apk.safeName} ($sizeStr)")
                )
            } else {
                LinkRepoTestResult.Warning(context.getString(R.string.link_repo_test_no_apk, tag))
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        LinkRepoTestResult.Error(
            context.getString(R.string.link_repo_test_failed, e.message ?: e.javaClass.simpleName)
        )
    }
}
