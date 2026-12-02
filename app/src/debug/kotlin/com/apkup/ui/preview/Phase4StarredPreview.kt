package com.apkup.ui.preview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.starred.StarredForge
import com.apkup.data.starred.StarredImportCandidate
import com.apkup.data.starred.StarredMatchKind
import com.apkup.data.starred.StarredRepoItem
import com.apkup.ui.component.StarredReposCandidateRow
import com.apkup.ui.theme.AppTheme

@Composable
private fun StarredPreviewFrame(
    darkTheme: Boolean,
    accessibleUi: Boolean
) {
    val installedCand = StarredImportCandidate(
        item = StarredRepoItem(
            forge = StarredForge.GITHUB,
            fullSlug = "TeamNewPipe/NewPipe",
            name = "NewPipe",
            description = "A libre lightweight streaming front-end for Android.",
            language = "Java",
            starsCount = 33400
        ),
        binding = RepoBinding(type = "github", repo = "TeamNewPipe/NewPipe"),
        matchedPackageName = "org.schabi.newpipe",
        matchedAppName = "NewPipe",
        matchKind = StarredMatchKind.MATCHED_INSTALLED
    )
    val androidHintCand = StarredImportCandidate(
        item = StarredRepoItem(
            forge = StarredForge.CODEBERG,
            fullSlug = "Freeyourgadget/Gadgetbridge",
            name = "Gadgetbridge",
            description = "Android app for smartwatches, bands and headphones.",
            language = "Java",
            topics = listOf("android", "apk"),
            starsCount = 4120
        ),
        binding = RepoBinding(type = "codeberg", repo = "Freeyourgadget/Gadgetbridge"),
        matchKind = StarredMatchKind.UNMAPPED_ANDROID_HINT,
        hasApkRelease = true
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
                .padding(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                StarredReposCandidateRow(
                    candidate = installedCand,
                    selected = true,
                    manualPackageInput = "",
                    manualEditorOpen = false,
                    isAccessibleUi = accessibleUi,
                    onToggleSelected = {},
                    onToggleManualEditor = {},
                    onManualPackageChanged = {}
                )
                StarredReposCandidateRow(
                    candidate = androidHintCand,
                    selected = false,
                    manualPackageInput = "nodomain.freeyourgadget.gadgetbridge",
                    manualEditorOpen = true,
                    isAccessibleUi = accessibleUi,
                    hasInstalledPicker = true,
                    onToggleSelected = {},
                    onToggleManualEditor = {},
                    onManualPackageChanged = {},
                    onOpenInstalledPicker = {},
                    onAutoDetectPackage = {}
                )
            }
        }
    }
}

@Preview(name = "Starred Candidates Dark", showBackground = true, widthDp = 390)
@Composable
fun StarredCandidatesDarkPreview() {
    StarredPreviewFrame(darkTheme = true, accessibleUi = false)
}

@Preview(name = "Starred Candidates WCAG Accessible", showBackground = true, widthDp = 390, fontScale = 1.15f)
@Composable
fun StarredCandidatesAccessiblePreview() {
    StarredPreviewFrame(darkTheme = false, accessibleUi = true)
}
