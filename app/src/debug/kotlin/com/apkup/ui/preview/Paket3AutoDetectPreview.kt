package com.apkup.ui.preview

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.starred.AutoDetectCandidate
import com.apkup.data.starred.AutoDetectForgeWarning
import com.apkup.data.starred.AutoDetectForgeWarningKind
import com.apkup.data.starred.AutoDetectResult
import com.apkup.data.starred.DiscoveryEvidenceTier
import com.apkup.data.starred.StarredForge
import com.apkup.ui.component.LinkRepoSheetContent
import com.apkup.ui.component.LinkRepoTestResult
import com.apkup.ui.theme.AppTheme

private val sampleAutoDetectResult = AutoDetectResult(
    candidates = listOf(
        AutoDetectCandidate(
            forge = StarredForge.GITHUB,
            binding = RepoBinding(type = "github", repo = "signalapp/Signal-Android"),
            starsCount = 26_800,
            isFork = false,
            isArchived = false,
            hasApkRelease = true,
            latestReleaseTag = "v7.62.2",
            evidenceTier = DiscoveryEvidenceTier.FDROID_INDEX_CACHE,
            isFDroidMatch = true
        ),
        AutoDetectCandidate(
            forge = StarredForge.GITHUB,
            binding = RepoBinding(type = "github", repo = "randomuser/signal-android-fork"),
            starsCount = 14,
            isFork = true,
            isArchived = false,
            hasApkRelease = false,
            latestReleaseTag = null,
            evidenceTier = DiscoveryEvidenceTier.NAME_SIMILARITY_SUGGESTION_ONLY,
            isFDroidMatch = false
        )
    ),
    warnings = listOf(
        AutoDetectForgeWarning(
            forge = StarredForge.CODEBERG,
            kind = AutoDetectForgeWarningKind.RATE_LIMITED,
            detail = "HTTP 429"
        )
    ),
    fromCache = false
)

@Composable
private fun LinkRepoAutoDetectPreviewSheet(
    darkTheme: Boolean,
    showResults: Boolean,
    selectedType: String,
    repoInput: String,
    showPrefilledBanner: Boolean,
    testResult: LinkRepoTestResult? = null
) {
    AppTheme(
        darkTheme = darkTheme,
        highContrast = false,
        accessibleUi = false
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth()
        ) {
            LinkRepoSheetContent(
                packageName = "org.thoughtcrime.securesms",
                appName = "Signal Messenger",
                selectedType = selectedType,
                repoInput = repoInput,
                hostInput = "",
                assetFilterInput = "",
                displayLabelInput = "",
                isRegexValid = true,
                isTesting = false,
                testResult = testResult,
                isCustomOrExisting = false,
                isAutoDetecting = false,
                autoDetectResult = if (showResults) sampleAutoDetectResult else null,
                prefilledFromAutoDetect = showPrefilledBanner,
                onSelectType = {},
                onRepoInputChange = {},
                onHostInputChange = {},
                onAssetFilterInputChange = {},
                onDisplayLabelInputChange = {},
                onAutoDetect = {},
                onCancelAutoDetect = {},
                onApplyCandidate = {},
                onSaveNowCandidate = {},
                onOpenPreviewUrl = {},
                onTestConnection = {},
                onDismiss = {},
                onSave = {},
                onUnlink = {},
                showDragHandle = true,
                scrollable = false
            )
        }
    }
}

@Preview(
    name = "10A Auto-Detect Results Light",
    showBackground = true,
    widthDp = 390,
    locale = "de"
)
@Composable
fun Paket3AutoDetectResultsLightPreview() {
    LinkRepoAutoDetectPreviewSheet(
        darkTheme = false,
        showResults = true,
        selectedType = "github",
        repoInput = "",
        showPrefilledBanner = false
    )
}

@Preview(
    name = "10A Pre-filled Confirmation Dark",
    showBackground = true,
    widthDp = 390,
    locale = "de"
)
@Composable
fun Paket3AutoDetectPrefilledDarkPreview() {
    LinkRepoAutoDetectPreviewSheet(
        darkTheme = true,
        showResults = false,
        selectedType = "github",
        repoInput = "signalapp/Signal-Android",
        showPrefilledBanner = true,
        testResult = LinkRepoTestResult.Success("Release v7.62.2 gefunden: Signal-Android-7.62.2.apk (98,5 MB)")
    )
}

@Preview(
    name = "10A Auto-Detect Large Font Light",
    showBackground = true,
    widthDp = 390,
    fontScale = 1.75f,
    locale = "de"
)
@Composable
fun Paket3AutoDetectLargeFontLightPreview() {
    LinkRepoAutoDetectPreviewSheet(
        darkTheme = false,
        showResults = true,
        selectedType = "github",
        repoInput = "",
        showPrefilledBanner = false
    )
}
