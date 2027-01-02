package com.apkup.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.apkup.R
import com.apkup.data.starred.ApkProbeResult
import com.apkup.data.starred.StarredFetchResult
import com.apkup.data.starred.StarredForge
import com.apkup.data.starred.StarredImportCandidate
import com.apkup.data.starred.StarredMatchKind
import com.apkup.ui.theme.ApkUpTheme
import com.apkup.util.ApkIntegrityVerifier
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun StarredReposImportSheet(
    hasGitHubToken: Boolean,
    hasGitLabToken: Boolean,
    hasCodebergToken: Boolean,
    installedAppsList: List<Pair<String, String>> = emptyList(),
    onDismiss: () -> Unit,
    onFetch: suspend (StarredForge, String) -> StarredFetchResult,
    onProbeApkReleases: suspend (StarredForge, List<StarredImportCandidate>) -> Map<String, ApkProbeResult> = { _, _ -> emptyMap() },
    onDetectPackageId: suspend (StarredForge, String) -> ApkProbeResult = { _, _ -> ApkProbeResult(false) },
    onConfirmImport: (List<Pair<String, StarredImportCandidate>>) -> Unit
) {
    val sheetState = rememberExpandedModalSheetState()
    val scope = rememberCoroutineScope()
    val isAccessibleUi = ApkUpTheme.isAccessibleUi

    var selectedForge by remember {
        mutableStateOf(
            when {
                hasGitHubToken -> StarredForge.GITHUB
                hasGitLabToken -> StarredForge.GITLAB
                hasCodebergToken -> StarredForge.CODEBERG
                else -> StarredForge.GITHUB
            }
        )
    }
    var usernameInput by remember { mutableStateOf("") }
    var fetchJob by remember { mutableStateOf<Job?>(null) }
    var apkProbeJob by remember { mutableStateOf<Job?>(null) }
    var fetchRequestId by remember { mutableStateOf(0) }
    var isLoading by remember { mutableStateOf(false) }
    var isProbingApk by remember { mutableStateOf(false) }
    var fetchResult by remember { mutableStateOf<StarredFetchResult?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var onlyAndroidOrMatched by remember { mutableStateOf(true) }
    var onlyWithApkRelease by remember { mutableStateOf(false) }

    val selectedSlugs = remember { mutableStateMapOf<String, Boolean>() }
    val customPackageBySlug = remember { mutableStateMapOf<String, String>() }
    val expandedManualSlug = remember { mutableStateMapOf<String, Boolean>() }
    val apkProbeBySlug = remember { mutableStateMapOf<String, ApkProbeResult>() }
    val detectingPkgSlugs = remember { mutableStateMapOf<String, Boolean>() }
    val detectHintBySlug = remember { mutableStateMapOf<String, String?>() }
    var appPickerTargetSlug by remember { mutableStateOf<String?>(null) }

    val hasTokenForSelected = when (selectedForge) {
        StarredForge.GITHUB -> hasGitHubToken
        StarredForge.GITLAB -> hasGitLabToken
        StarredForge.CODEBERG -> hasCodebergToken
    }

    ApkUpModalBottomSheet(
        onDismissRequest = onDismiss,
        paneTitle = stringResource(R.string.starred_import_sheet_title),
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
        val selectedPairs = remember(fetchResult, selectedSlugs.toMap(), customPackageBySlug.toMap()) {
            fetchResult?.candidates.orEmpty().mapNotNull { candidate ->
                val slug = candidate.item.fullSlug
                if (selectedSlugs[slug] != true) return@mapNotNull null
                val pkg = candidate.matchedPackageName ?: customPackageBySlug[slug].orEmpty().trim()
                if (!ApkIntegrityVerifier.isValidPackageName(pkg)) return@mapNotNull null
                pkg to candidate
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(key = "header") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = stringResource(R.string.starred_import_sheet_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.semantics { heading() }
                        )
                        Text(
                            text = stringResource(R.string.starred_import_sheet_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        ApkUpAdaptiveSingleChoiceSelector(
                            options = StarredForge.entries.map { it.displayName },
                            selectedIndex = StarredForge.entries.indexOf(selectedForge).coerceAtLeast(0),
                            onSelect = { index ->
                                val forge = StarredForge.entries[index]
                                if (selectedForge != forge) {
                                    fetchJob?.cancel()
                                    fetchJob = null
                                    apkProbeJob?.cancel()
                                    apkProbeJob = null
                                    fetchRequestId++
                                    isLoading = false
                                    isProbingApk = false
                                    onlyWithApkRelease = false
                                    selectedForge = forge
                                    fetchResult = null
                                    selectedSlugs.clear()
                                    customPackageBySlug.clear()
                                    expandedManualSlug.clear()
                                    apkProbeBySlug.clear()
                                    detectingPkgSlugs.clear()
                                    detectHintBySlug.clear()
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )

                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer
                        ) {
                            Text(
                                text = stringResource(
                                    if (hasTokenForSelected) {
                                        R.string.starred_import_token_active_hint
                                    } else {
                                        R.string.starred_import_public_mode_hint
                                    },
                                    selectedForge.displayName
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                            )
                        }

                        OutlinedTextField(
                            value = usernameInput,
                            onValueChange = { usernameInput = it },
                            label = {
                                Text(
                                    stringResource(
                                        if (hasTokenForSelected) {
                                            R.string.starred_import_username_optional_label
                                        } else {
                                            R.string.starred_import_username_label
                                        }
                                    )
                                )
                            },
                            placeholder = { Text(stringResource(R.string.starred_import_username_placeholder)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        val canFetch = !isLoading && (hasTokenForSelected || usernameInput.trim().isNotEmpty())
                        Button(
                            onClick = {
                                fetchJob?.cancel()
                                apkProbeJob?.cancel()
                                apkProbeJob = null
                                isProbingApk = false
                                onlyWithApkRelease = false
                                val reqId = ++fetchRequestId
                                val targetForge = selectedForge
                                isLoading = true
                                fetchResult = null
                                selectedSlugs.clear()
                                customPackageBySlug.clear()
                                expandedManualSlug.clear()
                                apkProbeBySlug.clear()
                                detectingPkgSlugs.clear()
                                detectHintBySlug.clear()
                                fetchJob = scope.launch {
                                    try {
                                        val res = onFetch(targetForge, usernameInput)
                                        if (reqId == fetchRequestId && selectedForge == targetForge) {
                                            res.candidates.forEach { candidate ->
                                                if (candidate.matchedPackageName != null && !candidate.alreadyCustomLinked) {
                                                    selectedSlugs[candidate.item.fullSlug] = true
                                                }
                                            }
                                            fetchResult = res
                                        }
                                    } finally {
                                        if (reqId == fetchRequestId) {
                                            isLoading = false
                                        }
                                    }
                                }
                            },
                            enabled = canFetch,
                            shape = CircleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (isAccessibleUi) Modifier.heightIn(min = 48.dp) else Modifier)
                        ) {
                            if (isLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.starred_import_loading))
                            } else {
                                Text(stringResource(R.string.starred_import_btn_load))
                            }
                        }
                    }
                }

                val result = fetchResult
                item(key = "a11y_status_announcement") {
                    val statusAnnouncement: Pair<String?, LiveRegionMode> = when {
                        isLoading -> stringResource(R.string.starred_import_loading) to LiveRegionMode.Polite
                        result?.errorMessage != null -> {
                            val errText = when (result.httpErrorCode) {
                                401 -> stringResource(R.string.starred_import_error_auth, result.forge.displayName)
                                403, 429 -> stringResource(R.string.starred_import_error_rate_limit, result.forge.displayName)
                                404 -> stringResource(R.string.starred_import_error_not_found)
                                else -> result.errorMessage
                            }
                            errText to LiveRegionMode.Assertive
                        }
                        result != null && result.candidates.isEmpty() ->
                            stringResource(R.string.starred_import_empty) to LiveRegionMode.Polite
                        result != null -> stringResource(
                            R.string.starred_import_found_summary,
                            result.totalFetched,
                            result.candidates.count { it.matchKind == StarredMatchKind.MATCHED_INSTALLED },
                            result.candidates.count { it.matchKind == StarredMatchKind.MATCHED_WATCHLIST }
                        ) to LiveRegionMode.Polite
                        else -> null to LiveRegionMode.Polite
                    }
                    StatusAnnouncementRegion(
                        announcement = statusAnnouncement.first,
                        mode = statusAnnouncement.second
                    )
                }
                if (result != null) {
                    if (result.errorMessage != null) {
                        item(key = "error") {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.errorContainer
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Warning,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = when (result.httpErrorCode) {
                                            401 -> stringResource(R.string.starred_import_error_auth, result.forge.displayName)
                                            403, 429 -> stringResource(R.string.starred_import_error_rate_limit, result.forge.displayName)
                                            404 -> stringResource(R.string.starred_import_error_not_found)
                                            else -> result.errorMessage
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                            }
                        }
                    } else if (result.candidates.isEmpty()) {
                        item(key = "empty") {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer
                            ) {
                                Text(
                                    text = stringResource(R.string.starred_import_empty),
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(14.dp)
                                )
                            }
                        }
                    } else {
                        val matchedOrAndroidCount = result.candidates.count { it.matchKind != StarredMatchKind.UNMAPPED_OTHER }
                        val probeSnapshot = apkProbeBySlug.toMap()
                        val q = searchQuery.trim()
                        val filteredCandidates = result.candidates.filter { cand ->
                            val passesKind = !onlyAndroidOrMatched ||
                                cand.matchKind != StarredMatchKind.UNMAPPED_OTHER ||
                                matchedOrAndroidCount == 0
                            val probe = probeSnapshot[cand.item.fullSlug]
                            val passesApk = !onlyWithApkRelease ||
                                cand.matchedPackageName != null ||
                                probe == null ||
                                probe.hasApkRelease
                            val passesSearch = q.isEmpty() ||
                                cand.item.fullSlug.contains(q, ignoreCase = true) ||
                                cand.item.description.contains(q, ignoreCase = true) ||
                                (cand.matchedPackageName?.contains(q, ignoreCase = true) == true) ||
                                (cand.matchedAppName?.contains(q, ignoreCase = true) == true)
                            passesKind && passesApk && passesSearch
                        }

                        item(key = "controls") {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    text = stringResource(
                                        R.string.starred_import_found_summary,
                                        result.totalFetched,
                                        result.candidates.count { it.matchKind == StarredMatchKind.MATCHED_INSTALLED },
                                        result.candidates.count { it.matchKind == StarredMatchKind.MATCHED_WATCHLIST }
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = stringResource(R.string.starred_import_review_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                val starredSearchAnnouncement = if (searchQuery.isNotBlank() || onlyWithApkRelease) {
                                    if (filteredCandidates.isEmpty()) {
                                        stringResource(R.string.a11y_search_no_results)
                                    } else {
                                        stringResource(R.string.a11y_search_results_count, filteredCandidates.size)
                                    }
                                } else {
                                    null
                                }
                                ApkUpSearchField(
                                    query = searchQuery,
                                    onQueryChange = { searchQuery = it },
                                    label = stringResource(R.string.starred_import_search_hint),
                                    resultsAnnouncement = starredSearchAnnouncement,
                                    modifier = Modifier.fillMaxWidth()
                                )

                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (matchedOrAndroidCount > 0 && matchedOrAndroidCount < result.candidates.size) {
                                        FilterChip(
                                            selected = onlyAndroidOrMatched,
                                            onClick = { onlyAndroidOrMatched = !onlyAndroidOrMatched },
                                            leadingIcon = if (onlyAndroidOrMatched) {
                                                {
                                                    Icon(
                                                        imageVector = Icons.Filled.Check,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                            } else null,
                                            label = {
                                                Text(
                                                    stringResource(
                                                        R.string.starred_import_filter_relevant,
                                                        matchedOrAndroidCount,
                                                        result.candidates.size
                                                    )
                                                )
                                            },
                                            modifier = if (isAccessibleUi) Modifier.heightIn(min = 48.dp) else Modifier
                                        )
                                    }

                                    FilterChip(
                                        selected = onlyWithApkRelease,
                                        onClick = {
                                            val nextVal = !onlyWithApkRelease
                                            onlyWithApkRelease = nextVal
                                            if (nextVal && !isProbingApk) {
                                                val probeTargets = result.candidates
                                                    .filter { cand ->
                                                        cand.matchKind != StarredMatchKind.UNMAPPED_OTHER &&
                                                            !apkProbeBySlug.containsKey(cand.item.fullSlug)
                                                    }
                                                if (probeTargets.isNotEmpty()) {
                                                    val reqId = fetchRequestId
                                                    val forgeNow = selectedForge
                                                    apkProbeJob?.cancel()
                                                    isProbingApk = true
                                                    apkProbeJob = scope.launch {
                                                        try {
                                                            val probed = onProbeApkReleases(forgeNow, probeTargets)
                                                            if (reqId == fetchRequestId && selectedForge == forgeNow) {
                                                                probed.forEach { (slug, probe) ->
                                                                    apkProbeBySlug[slug] = probe
                                                                    val autoPkg = probe.detectedPackageId
                                                                    if (!autoPkg.isNullOrBlank() && customPackageBySlug[slug].isNullOrBlank()) {
                                                                        customPackageBySlug[slug] = autoPkg
                                                                        selectedSlugs[slug] = true
                                                                    }
                                                                }
                                                            }
                                                        } finally {
                                                            if (reqId == fetchRequestId) {
                                                                isProbingApk = false
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        },
                                        leadingIcon = if (isProbingApk) {
                                            {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(14.dp),
                                                    strokeWidth = 2.dp
                                                )
                                            }
                                        } else if (onlyWithApkRelease) {
                                            {
                                                Icon(
                                                    imageVector = Icons.Filled.Check,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        } else null,
                                        label = { Text(stringResource(R.string.starred_import_filter_apk_only)) },
                                        modifier = if (isAccessibleUi) Modifier.heightIn(min = 48.dp) else Modifier
                                    )
                                }
                            }
                        }

                        items(filteredCandidates, key = { it.item.fullSlug }) { candidate ->
                            val slug = candidate.item.fullSlug
                            val manualPkg = customPackageBySlug[slug].orEmpty()
                            val effectivePkg = candidate.matchedPackageName ?: manualPkg.trim()
                            val hasValidPkg = effectivePkg.isNotEmpty() && ApkIntegrityVerifier.isValidPackageName(effectivePkg)
                            val isSelected = hasValidPkg && (selectedSlugs[slug] == true)
                            val probe = apkProbeBySlug[slug]
                            val displayCandidate = if (probe != null && candidate.hasApkRelease != probe.hasApkRelease) {
                                candidate.copy(hasApkRelease = probe.hasApkRelease)
                            } else candidate

                            StarredReposCandidateRow(
                                candidate = displayCandidate,
                                selected = isSelected,
                                manualPackageInput = manualPkg,
                                manualEditorOpen = expandedManualSlug[slug] == true,
                                isAccessibleUi = isAccessibleUi,
                                hasInstalledPicker = installedAppsList.isNotEmpty(),
                                isDetectingPackage = detectingPkgSlugs[slug] == true,
                                detectHintText = detectHintBySlug[slug],
                                onToggleSelected = { checked ->
                                    if (hasValidPkg) {
                                        selectedSlugs[slug] = checked
                                    }
                                },
                                onToggleManualEditor = {
                                    expandedManualSlug[slug] = !(expandedManualSlug[slug] == true)
                                },
                                onManualPackageChanged = { raw ->
                                    customPackageBySlug[slug] = raw
                                    detectHintBySlug.remove(slug)
                                    val trimmed = raw.trim()
                                    selectedSlugs[slug] = ApkIntegrityVerifier.isValidPackageName(trimmed)
                                },
                                onOpenInstalledPicker = {
                                    appPickerTargetSlug = slug
                                },
                                onAutoDetectPackage = {
                                    if (detectingPkgSlugs[slug] != true) {
                                        val reqId = fetchRequestId
                                        val forgeNow = selectedForge
                                        detectingPkgSlugs[slug] = true
                                        detectHintBySlug.remove(slug)
                                        scope.launch {
                                            try {
                                                val probed = onDetectPackageId(forgeNow, slug)
                                                if (reqId == fetchRequestId && selectedForge == forgeNow) {
                                                    apkProbeBySlug[slug] = probed
                                                    val foundPkg = probed.detectedPackageId
                                                    if (!foundPkg.isNullOrBlank()) {
                                                        customPackageBySlug[slug] = foundPkg
                                                        selectedSlugs[slug] = ApkIntegrityVerifier.isValidPackageName(foundPkg)
                                                    } else {
                                                        detectHintBySlug[slug] = "not_found"
                                                    }
                                                }
                                            } finally {
                                                detectingPkgSlugs[slug] = false
                                            }
                                        }
                                    }
                                }
                            )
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
                    modifier = Modifier
                        .weight(1f)
                        .then(if (isAccessibleUi) Modifier.heightIn(min = 48.dp) else Modifier),
                    shape = CircleShape
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
                Button(
                    onClick = { onConfirmImport(selectedPairs) },
                    enabled = selectedPairs.isNotEmpty(),
                    modifier = Modifier
                        .weight(1f)
                        .then(if (isAccessibleUi) Modifier.heightIn(min = 48.dp) else Modifier),
                    shape = CircleShape
                ) {
                    Text(
                        text = stringResource(R.string.starred_import_btn_apply, selectedPairs.size),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }

    val activePickerSlug = appPickerTargetSlug
    if (activePickerSlug != null) {
        var pickerQuery by remember(activePickerSlug) { mutableStateOf("") }
        val filteredApps = remember(installedAppsList, pickerQuery) {
            val q = pickerQuery.trim()
            if (q.isEmpty()) installedAppsList
            else installedAppsList.filter { (pkg, name) ->
                name.contains(q, ignoreCase = true) || pkg.contains(q, ignoreCase = true)
            }
        }
        ApkUpAlertDialog(
            onDismissRequest = { appPickerTargetSlug = null },
            paneTitle = stringResource(R.string.starred_import_pick_app_title),
            title = { DialogTitle(text = stringResource(R.string.starred_import_pick_app_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val pickerSearchAnnouncement = if (pickerQuery.isNotBlank()) {
                        if (filteredApps.isEmpty()) {
                            stringResource(R.string.a11y_search_no_results)
                        } else {
                            stringResource(R.string.a11y_search_results_count, filteredApps.size)
                        }
                    } else {
                        null
                    }
                    ApkUpSearchField(
                        query = pickerQuery,
                        onQueryChange = { pickerQuery = it },
                        label = stringResource(R.string.apps_search_placeholder),
                        resultsAnnouncement = pickerSearchAnnouncement,
                        modifier = Modifier.fillMaxWidth()
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(filteredApps, key = { it.first }) { (pkg, name) ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        customPackageBySlug[activePickerSlug] = pkg
                                        detectHintBySlug.remove(activePickerSlug)
                                        selectedSlugs[activePickerSlug] = true
                                        appPickerTargetSlug = null
                                    }
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = name.ifBlank { pkg },
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = pkg,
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
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { appPickerTargetSlug = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StarredReposCandidateRow(
    candidate: StarredImportCandidate,
    selected: Boolean,
    manualPackageInput: String,
    manualEditorOpen: Boolean,
    isAccessibleUi: Boolean,
    hasInstalledPicker: Boolean = false,
    isDetectingPackage: Boolean = false,
    detectHintText: String? = null,
    onToggleSelected: (Boolean) -> Unit,
    onToggleManualEditor: () -> Unit,
    onManualPackageChanged: (String) -> Unit,
    onOpenInstalledPicker: () -> Unit = {},
    onAutoDetectPackage: () -> Unit = {}
) {
    val canSelectDirectly = candidate.matchedPackageName != null ||
        (manualPackageInput.trim().isNotEmpty() && ApkIntegrityVerifier.isValidPackageName(manualPackageInput.trim()))
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (canSelectDirectly) {
                            Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .toggleable(
                                    value = selected,
                                    role = Role.Checkbox,
                                    onValueChange = onToggleSelected
                                )
                        } else Modifier
                    )
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (canSelectDirectly) {
                    Checkbox(
                        checked = selected,
                        onCheckedChange = null
                    )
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
                            text = candidate.item.fullSlug,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        val badgeLabel = when {
                            candidate.alreadyCustomLinked -> stringResource(R.string.starred_import_badge_linked)
                            candidate.matchKind == StarredMatchKind.MATCHED_INSTALLED ->
                                stringResource(R.string.starred_import_badge_installed)
                            candidate.matchKind == StarredMatchKind.MATCHED_WATCHLIST ->
                                stringResource(R.string.starred_import_badge_watchlist)
                            candidate.matchKind == StarredMatchKind.UNMAPPED_ANDROID_HINT ->
                                stringResource(R.string.starred_import_badge_android)
                            else -> null
                        }
                        if (badgeLabel != null) {
                            Surface(
                                shape = CircleShape,
                                color = if (candidate.matchKind == StarredMatchKind.MATCHED_INSTALLED) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.secondaryContainer
                                }
                            ) {
                                Text(
                                    text = badgeLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (candidate.matchKind == StarredMatchKind.MATCHED_INSTALLED) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    },
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }

                    val pkgLine = candidate.matchedPackageName?.let { pkg ->
                        val appName = candidate.matchedAppName
                        if (!appName.isNullOrBlank()) "$appName ($pkg)" else pkg
                    }
                    if (pkgLine != null) {
                        Text(
                            text = pkgLine,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (candidate.item.description.isNotBlank()) {
                        Text(
                            text = candidate.item.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Star,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = "${candidate.item.starsCount}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (candidate.item.language.isNotBlank()) {
                            Text(
                                text = "· ${candidate.item.language}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (candidate.hasApkRelease == true) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    text = "APK",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (candidate.matchedPackageName == null) {
                OutlinedButton(
                    onClick = onToggleManualEditor,
                    shape = CircleShape,
                    modifier = if (isAccessibleUi) Modifier.heightIn(min = 48.dp) else Modifier
                ) {
                    Text(stringResource(R.string.starred_import_assign_pkg_btn))
                }
                AnimatedVisibility(visible = manualEditorOpen) {
                    val trimmedPkg = manualPackageInput.trim()
                    val showPkgError = trimmedPkg.isNotEmpty() && !ApkIntegrityVerifier.isValidPackageName(trimmedPkg)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (hasInstalledPicker) {
                                FilledTonalButton(
                                    onClick = onOpenInstalledPicker,
                                    shape = CircleShape,
                                    modifier = if (isAccessibleUi) Modifier.heightIn(min = 48.dp) else Modifier
                                ) {
                                    Text(stringResource(R.string.starred_import_pick_installed_btn))
                                }
                            }
                            OutlinedButton(
                                onClick = onAutoDetectPackage,
                                enabled = !isDetectingPackage,
                                shape = CircleShape,
                                modifier = if (isAccessibleUi) Modifier.heightIn(min = 48.dp) else Modifier
                            ) {
                                if (isDetectingPackage) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp
                                    )
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(stringResource(R.string.starred_import_autodetect_pkg_btn))
                            }
                        }
                        if (detectHintText == "not_found") {
                            Text(
                                text = stringResource(R.string.starred_import_autodetect_not_found),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        ApkUpValidatedOutlinedTextField(
                            value = manualPackageInput,
                            onValueChange = onManualPackageChanged,
                            label = stringResource(R.string.watch_sheet_pkg_label),
                            placeholder = stringResource(R.string.starred_import_pkg_placeholder),
                            errorMessage = if (showPkgError) {
                                stringResource(R.string.watch_sheet_pkg_invalid)
                            } else null,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}
