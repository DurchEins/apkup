package com.apkup.ui.preview

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.apkup.data.ui.ApkMirrorSource
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.UpdateFailure
import com.apkup.ui.component.InstallFailureDetailsSheetContent
import com.apkup.ui.theme.AppTheme

private val sampleDisplayedUpdates = listOf(
    AppUpdate(
        name = "Google Play Services",
        packageName = "com.google.android.gms",
        version = "26.49.32",
        oldVersion = "26.49.31",
        versionCode = 264932000L,
        oldVersionCode = 264931000L,
        source = ApkMirrorSource
    )
)

private val sampleAllUpdates = sampleDisplayedUpdates + AppUpdate(
    name = "NewPipe",
    packageName = "org.schabi.newpipe",
    version = "0.28.0",
    oldVersion = "0.27.6",
    versionCode = 1002L,
    oldVersionCode = 1001L,
    source = GitHubSource
)

private val singleFailure = listOf(
    UpdateFailure(
        updateId = sampleDisplayedUpdates.first().id,
        packageName = "com.google.android.gms",
        appName = "Google Play Services",
        sourceName = "APKMirror",
        reason = InstallFailureReason.INTEGRITY_INVALID_ARCHIVE,
        userMessage = "APK package verification failed (corrupt or mismatched package).",
        technicalDetail = "INVALID_ARCHIVE: Split APK 'split_AdsDynamite_installtime.apk' failed manifest validation.",
        retryCount = 2
    )
)

private val multiFailures = listOf(
    singleFailure.first(),
    UpdateFailure(
        updateId = sampleAllUpdates[1].id,
        packageName = "org.schabi.newpipe",
        appName = "NewPipe",
        sourceName = "GitHub",
        reason = InstallFailureReason.SIGNATURE_MISMATCH,
        userMessage = "NewPipe could not be updated due to a signing key mismatch (installed from a different source).",
        technicalDetail = "SIGNATURE_MISMATCH: Installed signer does not match GitHub release APK."
    )
)

@Composable
private fun FailureSheetPreviewContainer(
    darkTheme: Boolean,
    failures: List<UpdateFailure>,
    displayedUpdates: List<AppUpdate>
) {
    AppTheme(
        darkTheme = darkTheme,
        highContrast = false,
        accessibleUi = false
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp)
        ) {
            InstallFailureDetailsSheetContent(
                failures = failures,
                displayedUpdates = displayedUpdates,
                allUpdates = sampleAllUpdates,
                onCopyDetails = {},
                onDismissFailure = {},
                onDismissAll = {},
                onShowInList = {},
                onRetry = {}
            )
        }
    }
}

@Preview(name = "Single Failure Light", showBackground = true, widthDp = 390)
@Composable
fun InstallFailureSingleLightPreview() {
    FailureSheetPreviewContainer(
        darkTheme = false,
        failures = singleFailure,
        displayedUpdates = sampleDisplayedUpdates
    )
}

@Preview(name = "Single Failure Dark", showBackground = true, widthDp = 390)
@Composable
fun InstallFailureSingleDarkPreview() {
    FailureSheetPreviewContainer(
        darkTheme = true,
        failures = singleFailure,
        displayedUpdates = sampleDisplayedUpdates
    )
}

@Preview(name = "Multiple Failures Light", showBackground = true, widthDp = 390)
@Composable
fun InstallFailureMultiLightPreview() {
    FailureSheetPreviewContainer(
        darkTheme = false,
        failures = multiFailures,
        displayedUpdates = sampleDisplayedUpdates
    )
}

@Preview(name = "Large Font Dark", showBackground = true, widthDp = 390, fontScale = 2.0f)
@Composable
fun InstallFailureLargeFontDarkPreview() {
    FailureSheetPreviewContainer(
        darkTheme = true,
        failures = multiFailures,
        displayedUpdates = sampleDisplayedUpdates
    )
}
