package com.apkup.ui.preview

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.InstallOrigin
import com.apkup.data.ui.Link
import com.apkup.ui.screen.UpdateCard
import com.apkup.ui.theme.AppTheme

private fun sampleUpdateForPreview(): AppUpdate = AppUpdate(
	name = "Signal Messenger",
	packageName = "org.thoughtcrime.securesms",
	version = "7.62.2",
	oldVersion = "7.61.0",
	versionCode = 76202L,
	oldVersionCode = 76100L,
	source = GitHubSource,
	link = Link.Url(
		link = "https://github.com/signalapp/Signal-Android/releases/download/v7.62.2/Signal.apk",
		expectedSha256 = "abcdef1234567890"
	),
	whatsNew = "Improved message delivery reliability and battery usage.",
	totalSize = 98_500_000L,
	installOrigin = InstallOrigin.SIDELOAD
)

@Composable
private fun UpdateCardPreviewFrame(
	darkTheme: Boolean,
	highContrast: Boolean,
	accessibleUi: Boolean
) {
	AppTheme(
		darkTheme = darkTheme,
		highContrast = highContrast,
		accessibleUi = accessibleUi
	) {
		Surface(
			color = MaterialTheme.colorScheme.background,
			modifier = Modifier.fillMaxWidth()
		) {
			Box(modifier = Modifier.padding(16.dp)) {
				UpdateCard(
					update = sampleUpdateForPreview(),
					canUninstall = true,
					onSelect = {},
					onInstall = {},
					onUninstall = {}
				)
			}
		}
	}
}

@Preview(name = "Update Card Uninstall Standard Dark", showBackground = true, widthDp = 380)
@Composable
fun UpdateCardUninstallStandardDarkPreview() {
	UpdateCardPreviewFrame(
		darkTheme = true,
		highContrast = false,
		accessibleUi = false
	)
}

@Preview(name = "Update Card Uninstall Accessible Light", showBackground = true, widthDp = 380, fontScale = 1.15f)
@Composable
fun UpdateCardUninstallAccessibleLightPreview() {
	UpdateCardPreviewFrame(
		darkTheme = false,
		highContrast = true,
		accessibleUi = true
	)
}
