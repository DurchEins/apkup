package com.apkup.ui.preview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.apkup.data.fdroid.FDroidRepoConfig
import com.apkup.data.ui.AppSourceSubFilter
import com.apkup.data.ui.AppStatusFilter
import com.apkup.data.ui.AppsFilterState
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.PlaySource
import com.apkup.data.ui.ApkMirrorSource
import com.apkup.data.ui.InstallOrigin
import com.apkup.data.ui.Link
import com.apkup.ui.component.WatchAddEyeIcon
import com.apkup.ui.component.ChangelogCoffeeDoorFlipIcon
import com.apkup.ui.screen.ImportExportBackupSheetContent
import com.apkup.ui.screen.AppSourceBadgeChip
import com.apkup.ui.screen.AppsFilterResetPill
import com.apkup.ui.screen.AppsQuickFilterRow
import com.apkup.ui.screen.FDroidReposSheetContent
import com.apkup.ui.screen.ImportExportBackupSheetContent
import com.apkup.ui.screen.UpdateDetailsSheetContent
import com.apkup.ui.theme.AppTheme

@Composable
private fun DropdownFilterPreviewFrame(
    darkTheme: Boolean,
    accessibleUi: Boolean,
    filterState: AppsFilterState
) {
    val sampleCounts = mapOf(
        AppSourceSubFilter.PLAY_STORE to 89,
        AppSourceSubFilter.APKMIRROR to 0,
        AppSourceSubFilter.FDROID_OFFICIAL to 0,
        AppSourceSubFilter.IZZY_ON_DROID to 0,
        AppSourceSubFilter.FDROID_CUSTOM to 0,
        AppSourceSubFilter.GITHUB to 1,
        AppSourceSubFilter.GITLAB to 0,
        AppSourceSubFilter.CODEBERG to 0,
        AppSourceSubFilter.MANUAL_SIDELOAD to 16,
        AppSourceSubFilter.OEM_STORE to 0
    )
    val statusCounts = mapOf(
        AppStatusFilter.WATCHED to 3,
        AppStatusFilter.RECENTLY_UPDATED to 12,
        AppStatusFilter.IGNORED to 2
    )
    AppTheme(
        darkTheme = darkTheme,
        highContrast = accessibleUi,
        accessibleUi = accessibleUi
    ) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
        ) {
            AppsQuickFilterRow(
                filterState = filterState,
                subFilterCounts = sampleCounts,
                statusCounts = statusCounts,
                onToggleSourceSub = {},
                onToggleSourceGroup = { _, _ -> },
                onToggleStatus = {},
                onClearAll = {}
            )
        }
    }
}

@Preview(name = "Apps Dropdown Pills Dark", showBackground = true, widthDp = 390)
@Composable
fun AppsDropdownFilterBarDarkPreview() {
    DropdownFilterPreviewFrame(
        darkTheme = true,
        accessibleUi = false,
        filterState = AppsFilterState(
            selectedSources = setOf(AppSourceSubFilter.GITHUB),
            selectedFlags = setOf(AppStatusFilter.RECENTLY_UPDATED)
        )
    )
}

@Preview(name = "Apps Dropdown Pills Accessible", showBackground = true, widthDp = 390, fontScale = 1.15f)
@Composable
fun AppsDropdownFilterBarAccessiblePreview() {
    DropdownFilterPreviewFrame(
        darkTheme = false,
        accessibleUi = true,
        filterState = AppsFilterState(
            selectedSources = setOf(AppSourceSubFilter.IZZY_ON_DROID, AppSourceSubFilter.FDROID_CUSTOM),
            selectedFlags = emptySet()
        )
    )
}

@Preview(name = "S1 Import & Backup Sheet Dark", showBackground = true, widthDp = 390)
@Composable
fun ImportExportBackupSheetDarkPreview() {
    AppTheme(darkTheme = true, highContrast = false, accessibleUi = false) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            ImportExportBackupSheetContent(
                isAccessibleUi = false,
                onAutoImportFile = {},
                onOpenStarredImport = {},
                onExportBackup = {},
                onExportObtainium = {}
            )
        }
    }
}

@Preview(name = "S1 Import & Backup Sheet Accessible", showBackground = true, widthDp = 390, fontScale = 1.2f)
@Composable
fun ImportExportBackupSheetAccessiblePreview() {
    AppTheme(darkTheme = false, highContrast = true, accessibleUi = true) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            ImportExportBackupSheetContent(
                isAccessibleUi = true,
                onAutoImportFile = {},
                onOpenStarredImport = {},
                onExportBackup = {},
                onExportObtainium = {},
                includeLogcatInDiagnostics = true,
                initialTabIndex = 1
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Preview(name = "Source Badges & Filter Reset Pill", showBackground = true, widthDp = 390)
@Composable
fun AppSourceBadgeAndResetPreview() {
    AppTheme(darkTheme = true, highContrast = false, accessibleUi = false) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "1 App · Name (A–Z)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    AppsFilterResetPill(
                        isAccessibleUi = false,
                        onClick = {}
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AppSourceBadgeChip(AppSourceSubFilter.GITHUB, InstallOrigin.SIDELOAD)
                    AppSourceBadgeChip(AppSourceSubFilter.APKMIRROR, InstallOrigin.SIDELOAD)
                    AppSourceBadgeChip(AppSourceSubFilter.IZZY_ON_DROID, InstallOrigin.FDROID)
                    AppSourceBadgeChip(AppSourceSubFilter.MANUAL_SIDELOAD, InstallOrigin.PLAY_STORE, hasManualOverride = true)
                }
            }
        }
    }
}

@Composable
private fun UpdateDetailsCompactPreviewFrame(
    darkTheme: Boolean,
    accessibleUi: Boolean
) {
    val primaryVariant = AppUpdate(
        id = 101,
        name = "Google One",
        packageName = "com.google.android.apps.subscriptions.red",
        version = "1.337.1029237232",
        oldVersion = "1.336.1024043136",
        versionCode = 1337000,
        oldVersionCode = 1336000,
        source = PlaySource,
        installOrigin = InstallOrigin.PLAY_STORE,
        link = Link.Empty,
        whatsNew = "Bug fixes and performance improvements.",
        totalSize = 20_761_804L,
        updatedOn = "24.11.2026"
    )
    val mirrorVariant = primaryVariant.copy(source = ApkMirrorSource)
    AppTheme(darkTheme = darkTheme, highContrast = accessibleUi, accessibleUi = accessibleUi) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
        ) {
            UpdateDetailsSheetContent(
                appName = "Google One",
                packageName = primaryVariant.packageName,
                installedVersion = "1.336.1024043136",
                availableVersion = "1.337.1029237232",
                isWatchedApp = false,
                hasMissingHash = true,
                showSignatureWarning = false,
                originText = "Google Play Store",
                sourceVariants = listOf(primaryVariant, mirrorVariant),
                selectedSourceIndex = 0,
                onSelectSourceIndex = {},
                pinnedSourceKey = null,
                onTogglePinSource = {},
                activeVariant = primaryVariant,
                whatsNew = primaryVariant.whatsNew,
                isUpdateBusy = false,
                effInstalling = false,
                effQueued = false,
                isSaveOnlyTask = false,
                isResolvingLink = false,
                effProgress = 0L,
                effTotal = 0L,
                isVariantCachedReady = false,
                canUninstall = true,
                isWideScreen = false,
                isAccessibleUi = accessibleUi,
                isHighContrast = accessibleUi,
                onOpenSignatureWiki = {},
                onInstallVariant = {},
                onSaveApkVariant = {},
                onIgnoreVersion = {},
                onIgnoreAppPermanently = {},
                onSnoozeUpdate = { _, _ -> },
                onUninstallApp = {},
                onDismiss = {},
                iconContent = {
                    Text("1", style = MaterialTheme.typography.titleLarge)
                }
            )
        }
    }
}

@Preview(name = "S1 Update Details Compact Dark", showBackground = true, widthDp = 390)
@Composable
fun UpdateDetailsCompactDarkPreview() {
    UpdateDetailsCompactPreviewFrame(darkTheme = true, accessibleUi = false)
}

@Preview(name = "S1 Update Details Compact Accessible", showBackground = true, widthDp = 390, fontScale = 1.15f)
@Composable
fun UpdateDetailsCompactAccessiblePreview() {
    UpdateDetailsCompactPreviewFrame(darkTheme = false, accessibleUi = true)
}

@Preview(name = "F-Droid Repos Kombi Dark", showBackground = true, widthDp = 390)
@Composable
fun FDroidReposSheetDarkPreview() {
    AppTheme(darkTheme = true, highContrast = false, accessibleUi = false) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp)
        ) {
            FDroidReposSheetContent(
                repos = FDroidRepoConfig.defaultPresets(),
                installedPackages = setOf("org.schabi.newpipe"),
                onToggleRepo = { _, _ -> },
                onRequestAddCustomRepo = {},
                onRenameCustomRepo = {},
                onRemoveCustomRepo = {},
                onDismiss = {}
            )
        }
    }
}

@Preview(name = "F-Droid Repos Kombi Accessible", showBackground = true, widthDp = 390, fontScale = 1.15f)
@Composable
fun FDroidReposSheetAccessiblePreview() {
    val sampleRepos = FDroidRepoConfig.defaultPresets() + FDroidRepoConfig(
        id = "custom_cromite",
        name = "Cromite Repo",
        url = "https://www.cromite.org/fdroid/repo",
        fingerprint = "626C860F384A98B5626C860F384A98B5626C860F384A98B5626C860F384A98B5",
        enabled = true,
        isBuiltIn = false,
        isTofuPinned = true
    )
    AppTheme(darkTheme = false, highContrast = true, accessibleUi = true) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp)
        ) {
            FDroidReposSheetContent(
                repos = sampleRepos,
                installedPackages = setOf("org.microg.gms.droidguard"),
                onToggleRepo = { _, _ -> },
                onRequestAddCustomRepo = {},
                onRenameCustomRepo = {},
                onRemoveCustomRepo = {},
                onDismiss = {},
                initialShowMoreOfficial = true
            )
        }
    }
}

@Preview(name = "Watch Eye+Plus Icon & Focus-Check Morph", showBackground = true, widthDp = 320)
@Composable
fun WatchAddEyeIconStatesPreview() {
    AppTheme(darkTheme = true, highContrast = false, accessibleUi = false) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    WatchAddEyeIcon(
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        accentTint = MaterialTheme.colorScheme.primary,
                        enablePeriodicBlink = false,
                        modifier = Modifier.size(36.dp)
                    )
                    Text(
                        text = "Standard (+)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    WatchAddEyeIcon(
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        accentTint = MaterialTheme.colorScheme.primary,
                        enablePeriodicBlink = false,
                        previewConfirmProgress = 1f,
                        modifier = Modifier.size(36.dp)
                    )
                    Text(
                        text = "Fokus-Puls (✓)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@Preview(name = "DE-1 Coffee Door Flip Icon", showBackground = true, widthDp = 320)
@Composable
fun ChangelogCoffeeDoorFlipIconPreview() {
    AppTheme(darkTheme = true, highContrast = false, accessibleUi = false) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ChangelogCoffeeDoorFlipIcon(previewPhase = 0.24f)
                    Text(
                        text = "Tür + Bug",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ChangelogCoffeeDoorFlipIcon(previewPhase = 0.72f)
                    Text(
                        text = "Smiley + 1 Tasse",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@Preview(name = "3-Tab Hub Sheet Compact", showBackground = true, widthDp = 380)
@Composable
fun SlimBackupHubSheetPreview() {
    AppTheme(darkTheme = true, highContrast = false, accessibleUi = false) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            ImportExportBackupSheetContent(
                isAccessibleUi = false,
                onAutoImportFile = {},
                onOpenStarredImport = {},
                onExportBackup = {},
                onExportObtainium = {}
            )
        }
    }
}
