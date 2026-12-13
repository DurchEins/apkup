package com.apkup.ui.preview

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.apkup.R
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.InstallOrigin
import com.apkup.data.ui.Link
import com.apkup.ui.component.ApkUpSplitActionButton
import com.apkup.ui.screen.UpdateCard
import com.apkup.ui.screen.UpdatesHeroBanner
import com.apkup.ui.theme.AppTheme

private fun paket3SampleUpdate(): AppUpdate = AppUpdate(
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
	whatsNew = "• Verbesserte Nachrichten-Zuverlässigkeit und geringerer Akkuverbrauch im Hintergrund.",
	totalSize = 98_500_000L,
	installOrigin = InstallOrigin.SIDELOAD
)

@Composable
private fun Paket3UpdatesSummaryCardPreview(
	headlineText: String,
	installAllLabel: String,
	hasInstallable: Boolean = true,
	emptySubline: String? = null,
	modifier: Modifier = Modifier
) {
	val cardShape = MaterialTheme.shapes.large

	Surface(
		modifier = modifier
			.fillMaxWidth()
			.padding(horizontal = 12.dp, vertical = 4.dp),
		shape = cardShape,
		color = MaterialTheme.colorScheme.surfaceContainerLow,
		border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)),
		shadowElevation = 0.dp
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = 16.dp, vertical = 14.dp),
			verticalArrangement = Arrangement.spacedBy(12.dp)
		) {
			Row(
				modifier = Modifier.fillMaxWidth(),
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(12.dp)
			) {
				Surface(
					shape = CircleShape,
					color = MaterialTheme.colorScheme.primaryContainer,
					modifier = Modifier.size(42.dp)
				) {
					Box(contentAlignment = Alignment.Center) {
						Icon(
							painter = painterResource(R.drawable.ic_install),
							contentDescription = null,
							tint = MaterialTheme.colorScheme.onPrimaryContainer,
							modifier = Modifier.size(20.dp)
						)
					}
				}
				Column(
					modifier = Modifier.weight(1f),
					verticalArrangement = Arrangement.spacedBy(2.dp)
				) {
					Text(
						text = headlineText,
						style = MaterialTheme.typography.titleMedium,
						fontWeight = FontWeight.Bold,
						color = MaterialTheme.colorScheme.onSurface
					)
					if (!hasInstallable && !emptySubline.isNullOrBlank()) {
						Text(
							text = emptySubline,
							style = MaterialTheme.typography.labelSmall,
							color = MaterialTheme.colorScheme.onSurfaceVariant
						)
					}
				}
			}

			if (hasInstallable) {
				Row(
					modifier = Modifier.fillMaxWidth(),
					horizontalArrangement = Arrangement.End,
					verticalAlignment = Alignment.CenterVertically
				) {
					ApkUpSplitActionButton(
						label = installAllLabel,
						iconRes = R.drawable.ic_install,
						onClick = {},
						menuContentDescription = "Weitere Update-Aktionen",
						menuContent = { dismiss ->
							DropdownMenuItem(
								text = { Text("Update-Verlauf") },
								leadingIcon = {
									Icon(
										imageVector = Icons.Rounded.History,
										contentDescription = null
									)
								},
								onClick = dismiss
							)
							DropdownMenuItem(
								text = { Text("Alle auswählen") },
								leadingIcon = {
									Icon(
										imageVector = Icons.Filled.Check,
										contentDescription = null
									)
								},
								onClick = dismiss
							)
						}
					)
				}
			}
		}
	}
}

@Composable
private fun Paket3ExpandedAppOverflowMenu(
	isInstalling: Boolean,
	modifier: Modifier = Modifier
) {
	Surface(
		modifier = modifier.widthIn(min = 230.dp, max = 300.dp),
		shape = RoundedCornerShape(16.dp),
		color = MaterialTheme.colorScheme.surfaceContainerHigh,
		shadowElevation = 3.dp,
		border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
	) {
		Column(modifier = Modifier.padding(vertical = 6.dp)) {
			// Group 1: App & source actions
			Paket3MenuRow(
				label = "App öffnen",
				vectorIcon = Icons.AutoMirrored.Rounded.OpenInNew,
				iconTint = MaterialTheme.colorScheme.primary
			)
			Paket3MenuRow(
				label = "App-Info",
				vectorIcon = Icons.Filled.Info,
				iconTint = MaterialTheme.colorScheme.primary
			)
			Paket3MenuRow(
				label = "Auf GitHub ansehen",
				drawableRes = R.drawable.ic_github,
				iconTint = MaterialTheme.colorScheme.primary
			)
			Paket3MenuRow(
				label = "Repository verknüpft",
				vectorIcon = Icons.Rounded.PushPin,
				iconTint = MaterialTheme.colorScheme.onSurfaceVariant
			)

			HorizontalDivider(
				modifier = Modifier.padding(vertical = 4.dp),
				color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
			)

			// Group 2: Update & destructive actions
			Paket3MenuRow(
				label = "Nur diese Version überspringen",
				vectorIcon = Icons.Rounded.Block,
				iconTint = if (isInstalling) {
					MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
				} else {
					MaterialTheme.colorScheme.onSurfaceVariant
				},
				labelTint = if (isInstalling) {
					MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
				} else {
					MaterialTheme.colorScheme.onSurface
				},
				enabled = !isInstalling
			)
			Paket3MenuRow(
				label = "App ignorieren",
				drawableRes = R.drawable.ic_visible_off,
				iconTint = if (isInstalling) {
					MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
				} else {
					MaterialTheme.colorScheme.onSurfaceVariant
				},
				labelTint = if (isInstalling) {
					MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
				} else {
					MaterialTheme.colorScheme.onSurface
				},
				enabled = !isInstalling
			)
			Paket3MenuRow(
				label = "Deinstallieren",
				supportingHint = if (isInstalling) "Während der Installation gesperrt" else null,
				supportingHintIsDisabledState = isInstalling,
				vectorIcon = Icons.Filled.Delete,
				iconTint = if (isInstalling) {
					MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
				} else {
					MaterialTheme.colorScheme.error
				},
				labelTint = if (isInstalling) {
					MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
				} else {
					MaterialTheme.colorScheme.error
				},
				enabled = !isInstalling
			)
		}
	}
}

@Composable
private fun Paket3MenuRow(
	label: String,
	vectorIcon: ImageVector? = null,
	drawableRes: Int? = null,
	iconTint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
	labelTint: Color = MaterialTheme.colorScheme.onSurface,
	supportingHint: String? = null,
	supportingHintIsDisabledState: Boolean = false,
	enabled: Boolean = true
) {
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.heightIn(min = 48.dp)
			.clickable(enabled = enabled, role = Role.Button, onClick = {})
			.padding(horizontal = 14.dp, vertical = 10.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(12.dp)
	) {
		if (vectorIcon != null) {
			Icon(
				imageVector = vectorIcon,
				contentDescription = null,
				tint = iconTint,
				modifier = Modifier.size(20.dp)
			)
		} else if (drawableRes != null) {
			Icon(
				painter = painterResource(drawableRes),
				contentDescription = null,
				tint = iconTint,
				modifier = Modifier.size(20.dp)
			)
		}
		Column(
			modifier = Modifier.weight(1f),
			verticalArrangement = Arrangement.spacedBy(1.dp)
		) {
			Text(
				text = label,
				style = MaterialTheme.typography.bodyMedium,
				fontWeight = FontWeight.Medium,
				color = labelTint
			)
			if (!supportingHint.isNullOrBlank()) {
				Text(
					text = supportingHint,
					style = MaterialTheme.typography.labelSmall,
					color = if (supportingHintIsDisabledState) {
						MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
					} else {
						MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
					}
				)
			}
		}
	}
}

@Composable
private fun Paket3PreviewContainer(
	darkTheme: Boolean,
	content: @Composable () -> Unit
) {
	AppTheme(
		darkTheme = darkTheme,
		highContrast = false,
		accessibleUi = false
	) {
		Surface(
			color = MaterialTheme.colorScheme.background,
			modifier = Modifier.fillMaxWidth()
		) {
			Column(
				modifier = Modifier
					.fillMaxWidth()
					.padding(vertical = 12.dp),
				verticalArrangement = Arrangement.spacedBy(12.dp)
			) {
				content()
			}
		}
	}
}

@Preview(
	name = "Paket 3 - Updates Header & Card Light",
	showBackground = true,
	widthDp = 390
)
@Composable
fun Paket3UpdatesHeaderAndCardLightPreview() {
	Paket3PreviewContainer(darkTheme = false) {
		UpdatesHeroBanner(
			updatesCount = 5,
			hasInstallable = true,
			onInstallAll = {},
			onOpenHistory = {},
			onSelectAll = {}
		)
		UpdateCard(
			update = paket3SampleUpdate(),
			isCachedReady = true,
			canUninstall = true,
			hasLauncherIntent = true,
			externalSourceLabel = "Auf GitHub ansehen",
			externalSourceIconRes = R.drawable.ic_github,
			modifier = Modifier.padding(horizontal = 12.dp),
			onSelect = {},
			onInstall = {},
			onUninstall = {},
			onOpenApp = {},
			onOpenAppInfo = {},
			onOpenExternalSource = {},
			onOpenLinkRepo = {},
			onIgnoreVersion = {},
			onIgnoreApp = {}
		)
	}
}

@Preview(
	name = "Paket 3 - Updates Header Long Locales Dark",
	showBackground = true,
	widthDp = 360
)
@Composable
fun Paket3UpdatesHeaderLongLocaleDarkPreview() {
	Paket3PreviewContainer(darkTheme = true) {
		Paket3UpdatesSummaryCardPreview(
			headlineText = "12 frissítés érhető el",
			installAllLabel = "Mind telepítése",
			hasInstallable = true
		)
		Paket3UpdatesSummaryCardPreview(
			headlineText = "12 actualizaciones disponibles",
			installAllLabel = "Instalar todo",
			hasInstallable = true
		)
	}
}

@Preview(
	name = "Paket 3 - Updates Header & Card Large Font Light",
	showBackground = true,
	widthDp = 390,
	fontScale = 2.0f
)
@Composable
fun Paket3UpdatesHeaderLargeFontLightPreview() {
	Paket3PreviewContainer(darkTheme = false) {
		UpdatesHeroBanner(
			updatesCount = 5,
			hasInstallable = true,
			onInstallAll = {},
			onOpenHistory = {},
			onSelectAll = {}
		)
		UpdateCard(
			update = paket3SampleUpdate(),
			isCachedReady = true,
			canUninstall = true,
			hasLauncherIntent = true,
			externalSourceLabel = "Auf GitHub ansehen",
			externalSourceIconRes = R.drawable.ic_github,
			modifier = Modifier.padding(horizontal = 12.dp),
			onSelect = {},
			onInstall = {},
			onUninstall = {},
			onOpenApp = {},
			onOpenAppInfo = {},
			onOpenExternalSource = {},
			onOpenLinkRepo = {},
			onIgnoreVersion = {},
			onIgnoreApp = {}
		)
	}
}

@Preview(
	name = "Paket 3 - Update Card App Menu Expanded Dark",
	showBackground = true,
	widthDp = 390
)
@Composable
fun Paket3UpdateCardAppMenuExpandedDarkPreview() {
	Paket3PreviewContainer(darkTheme = true) {
		UpdateCard(
			update = paket3SampleUpdate(),
			isCachedReady = true,
			canUninstall = true,
			hasLauncherIntent = true,
			externalSourceLabel = "Auf GitHub ansehen",
			externalSourceIconRes = R.drawable.ic_github,
			modifier = Modifier.padding(horizontal = 12.dp),
			onSelect = {},
			onInstall = {},
			onUninstall = {},
			onOpenApp = {},
			onOpenAppInfo = {},
			onOpenExternalSource = {},
			onOpenLinkRepo = {},
			onIgnoreVersion = {},
			onIgnoreApp = {}
		)
		Paket3ExpandedAppOverflowMenu(
			isInstalling = false,
			modifier = Modifier.padding(horizontal = 12.dp)
		)
	}
}
