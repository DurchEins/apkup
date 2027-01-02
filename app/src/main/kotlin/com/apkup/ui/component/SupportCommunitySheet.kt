package com.apkup.ui.component

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Coffee
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.MonetizationOn
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.apkup.ui.component.rememberExpandedModalSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.apkup.R
import com.apkup.ui.theme.ApkUpTheme

object SupportLinks {
	const val GITHUB_SPONSORS = "https://github.com/sponsors/DurchEins"
	const val BUY_ME_A_COFFEE = "https://buymeacoffee.com/durcheins"
	const val COINDROP = "https://coindrop.to/durcheins"
	const val GITHUB = "https://github.com/DurchEins/apkup"
	const val GITLAB = "https://gitlab.com/DurchEins1/apkup"
	const val ALTERNATIVETO = "https://alternativeto.net/software/apkup/about/"
	const val KOMI_STORE = "https://komistore.app"
	const val ZAPSTORE = "https://zapstore.dev/apps/com.apkup"
	const val APKPURE = "https://apkpure.com/apkup/com.apkup"
	const val UPTODOWN = "https://apkup.en.uptodown.com/android"
	const val ITCH_IO = "https://durcheins.itch.io/apkup"
	const val APPTEKA = "https://appteka.store/app/f54r350196"
	const val REDDIT = "https://www.reddit.com/r/ApkUp/"
}

private data class CommunityPlatformLink(
	val label: String,
	val url: String,
	@androidx.annotation.DrawableRes val iconRes: Int? = null
)

private val communityPlatforms = listOf(
	CommunityPlatformLink("⭐ GitHub", SupportLinks.GITHUB),
	CommunityPlatformLink("🦊 GitLab", SupportLinks.GITLAB),
	CommunityPlatformLink("Reddit", SupportLinks.REDDIT, iconRes = R.drawable.ic_reddit),
	CommunityPlatformLink("🔵 AlternativeTo", SupportLinks.ALTERNATIVETO),
	CommunityPlatformLink("🛍️ Komi Store", SupportLinks.KOMI_STORE),
	CommunityPlatformLink("⚡ Zapstore", SupportLinks.ZAPSTORE),
	CommunityPlatformLink("▶️ APKPure", SupportLinks.APKPURE),
	CommunityPlatformLink("⬇️ Uptodown", SupportLinks.UPTODOWN),
	CommunityPlatformLink("🎮 itch.io", SupportLinks.ITCH_IO),
	CommunityPlatformLink("💎 Appteka", SupportLinks.APPTEKA)
)

/**
 * Opens [url] in a themed Chrome Custom Tab so the user stays in-app while keeping browser
 * logins, passkeys, and Google Pay available, falling back to a standard VIEW intent if needed.
 */
fun openInCustomTab(
	context: Context,
	url: String,
	toolbarColorArgb: Int
) = com.apkup.util.openInCustomTab(context, url, toolbarColorArgb)

@Composable
fun rememberCustomTabOpener(): (String) -> Unit {
	val context = LocalContext.current
	val toolbarColorArgb = MaterialTheme.colorScheme.surfaceContainerHigh.toArgb()
	return remember(context, toolbarColorArgb) {
		{ url -> openInCustomTab(context, url, toolbarColorArgb) }
	}
}

@Composable
fun rememberCustomTabUriHandler(): androidx.compose.ui.platform.UriHandler {
	val openCustomTab = rememberCustomTabOpener()
	return remember(openCustomTab) {
		object : androidx.compose.ui.platform.UriHandler {
			override fun openUri(uri: String) = openCustomTab(uri)
		}
	}
}

/**
 * Shared Material 3 Expressive bottom sheet presenting voluntary funding links (Buy Me a Coffee & Coindrop)
 * alongside free community support links (GitHub/GitLab stars and store reviews).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SupportCommunityBottomSheet(
	onDismiss: () -> Unit
) {
	val sheetState = rememberExpandedModalSheetState()
	val openUrl = rememberCustomTabOpener()
	val bmacTitle = stringResource(R.string.support_bmac_title)
	val coindropTitle = stringResource(R.string.support_coindrop_title)
	val githubSponsorsTitle = stringResource(R.string.support_github_sponsors_title)
	val isReducedMotion = ApkUpTheme.isReducedMotion
	val heartDrift = remember { Animatable(0f) }
	LaunchedEffect(isReducedMotion) {
		if (!isReducedMotion) {
			heartDrift.snapTo(0f)
			kotlinx.coroutines.delay(220L)
			heartDrift.animateTo(
				targetValue = 1f,
				animationSpec = tween(durationMillis = 1400, easing = FastOutSlowInEasing)
			)
		}
	}

	ApkUpModalBottomSheet(
		onDismissRequest = onDismiss,
		paneTitle = stringResource(R.string.support_sheet_title),
		sheetState = sheetState,
		containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
		shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.verticalScroll(rememberScrollState())
				.padding(horizontal = 20.dp)
				.padding(top = 8.dp, bottom = 24.dp)
				.navigationBarsPadding(),
			verticalArrangement = Arrangement.spacedBy(16.dp)
		) {
			Box(modifier = Modifier.fillMaxWidth()) {
				ModalSheetHeader(
					title = stringResource(R.string.support_sheet_title),
					titleColor = MaterialTheme.colorScheme.onSurface,
					leadingIcon = {
						Box(
							modifier = Modifier
								.size(40.dp)
								.clip(RoundedCornerShape(12.dp))
								.background(MaterialTheme.colorScheme.primaryContainer),
							contentAlignment = Alignment.Center
						) {
							Icon(
								imageVector = Icons.Rounded.Favorite,
								contentDescription = null,
								tint = MaterialTheme.colorScheme.primary,
								modifier = Modifier.size(22.dp)
							)
						}
					},
					trailingAction = {
						IconButton(
							onClick = onDismiss,
							modifier = Modifier.size(48.dp)
						) {
							Icon(
								imageVector = Icons.Rounded.Close,
								contentDescription = stringResource(R.string.a11y_close_action)
							)
						}
					}
				)
				if (!isReducedMotion && heartDrift.value > 0f && heartDrift.value < 1f) {
					val p = heartDrift.value
					val driftAlpha = (if (p < 0.2f) p / 0.2f else 1f - ((p - 0.2f) / 0.8f)).coerceIn(0f, 1f) * 0.9f
					Icon(
						imageVector = Icons.Rounded.Favorite,
						contentDescription = null,
						tint = androidx.compose.ui.graphics.Color(0xFFF59E0B).copy(alpha = driftAlpha),
						modifier = Modifier
							.align(Alignment.TopStart)
							.offset(x = 10.dp, y = (-4).dp)
							.size(26.dp)
							.graphicsLayer {
								translationY = -p * 38.dp.toPx()
								translationX = p * 12.dp.toPx()
								val s = 0.85f + 0.35f * p
								scaleX = s
								scaleY = s
							}
					)
				}
			}

			Text(
				text = stringResource(R.string.support_sheet_description),
				style = MaterialTheme.typography.bodyMedium,
				color = MaterialTheme.colorScheme.onSurfaceVariant
			)

			Text(
				text = stringResource(R.string.support_section_direct),
				style = MaterialTheme.typography.labelLarge,
				fontWeight = FontWeight.SemiBold,
				color = MaterialTheme.colorScheme.primary
			)

			Column(
				modifier = Modifier.fillMaxWidth(),
				verticalArrangement = Arrangement.spacedBy(10.dp)
			) {
				SupportDonationCard(
					title = githubSponsorsTitle,
					icon = Icons.Rounded.Favorite,
					modifier = Modifier.fillMaxWidth(),
					onClick = { openUrl(SupportLinks.GITHUB_SPONSORS) }
				)
				Row(
					modifier = Modifier
						.fillMaxWidth()
						.height(IntrinsicSize.Min),
					horizontalArrangement = Arrangement.spacedBy(10.dp)
				) {
					SupportDonationCard(
						title = bmacTitle,
						icon = Icons.Rounded.Coffee,
						modifier = Modifier
							.weight(1f)
							.fillMaxHeight(),
						onClick = { openUrl(SupportLinks.BUY_ME_A_COFFEE) }
					)
					SupportDonationCard(
						title = coindropTitle,
						icon = Icons.Rounded.MonetizationOn,
						modifier = Modifier
							.weight(1f)
							.fillMaxHeight(),
						onClick = { openUrl(SupportLinks.COINDROP) }
					)
				}
			}

			HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

			Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
				Text(
					text = stringResource(R.string.support_section_free),
					style = MaterialTheme.typography.labelLarge,
					fontWeight = FontWeight.SemiBold,
					color = MaterialTheme.colorScheme.primary
				)
				Text(
					text = stringResource(R.string.support_section_free_desc),
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant
				)
				FlowRow(
					modifier = Modifier.fillMaxWidth(),
					horizontalArrangement = Arrangement.spacedBy(8.dp),
					verticalArrangement = Arrangement.spacedBy(8.dp)
				) {
					communityPlatforms.forEach { platform ->
						ApkUpActionSurface(
							onClick = { openUrl(platform.url) },
							modifier = Modifier.heightIn(min = 48.dp),
							shape = RoundedCornerShape(10.dp),
							color = MaterialTheme.colorScheme.surfaceContainerHigh,
							border = BorderStroke(
								1.dp,
								MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
							)
						) {
							Row(
								modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
								verticalAlignment = Alignment.CenterVertically,
								horizontalArrangement = Arrangement.spacedBy(5.dp)
							) {
								if (platform.iconRes != null) {
									Icon(
										painter = painterResource(platform.iconRes),
										contentDescription = null,
										tint = androidx.compose.ui.graphics.Color.Unspecified,
										modifier = Modifier.size(15.dp)
									)
								}
								Text(
									text = platform.label,
									style = MaterialTheme.typography.labelMedium,
									fontWeight = FontWeight.Medium,
									color = MaterialTheme.colorScheme.onSurface
								)
								Icon(
									painter = painterResource(R.drawable.ic_open_in_new),
									contentDescription = null,
									tint = MaterialTheme.colorScheme.onSurfaceVariant,
									modifier = Modifier.size(12.dp)
								)
							}
						}
					}
				}
			}
		}
	}
}

@Composable
private fun SupportDonationCard(
	title: String,
	icon: ImageVector,
	modifier: Modifier = Modifier,
	onClick: () -> Unit
) {
	ApkUpActionSurface(
		onClick = onClick,
		modifier = modifier.heightIn(min = 48.dp),
		shape = RoundedCornerShape(14.dp),
		color = MaterialTheme.colorScheme.surfaceContainerHigh,
		border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
	) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = 12.dp, vertical = 12.dp),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(8.dp)
		) {
			Box(
				modifier = Modifier
					.size(30.dp)
					.clip(RoundedCornerShape(8.dp))
					.background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f)),
				contentAlignment = Alignment.Center
			) {
				Icon(
					imageVector = icon,
					contentDescription = null,
					tint = MaterialTheme.colorScheme.primary,
					modifier = Modifier.size(17.dp)
				)
			}
			Text(
				text = title,
				style = MaterialTheme.typography.labelLarge,
				fontWeight = FontWeight.SemiBold,
				color = MaterialTheme.colorScheme.onSurface,
				maxLines = 2,
				overflow = TextOverflow.Ellipsis,
				modifier = Modifier.weight(1f)
			)
			Icon(
				painter = painterResource(R.drawable.ic_open_in_new),
				contentDescription = null,
				tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
				modifier = Modifier.size(13.dp)
			)
		}
	}
}

/**
 * Gentle, one-time reminder dialog shown after 5 days of usage or 5 successful updates.
 */
@Composable
fun SupportReminderDialog(
	onStarOnGitHub: () -> Unit,
	onOpenSupportSheet: () -> Unit,
	onSnooze: () -> Unit,
	onDismissPermanently: () -> Unit
) {
	ApkUpAlertDialog(
		onDismissRequest = onSnooze,
		paneTitle = stringResource(R.string.support_prompt_title),
		icon = {
			Icon(
				imageVector = Icons.Rounded.Star,
				contentDescription = null,
				tint = MaterialTheme.colorScheme.primary,
				modifier = Modifier.size(28.dp)
			)
		},
		title = {
			DialogTitle(
				text = stringResource(R.string.support_prompt_title)
			)
		},
		text = {
			Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
				Text(
					text = stringResource(R.string.support_prompt_message),
					style = MaterialTheme.typography.bodyMedium,
					color = MaterialTheme.colorScheme.onSurfaceVariant
				)
				Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
					Button(
						onClick = onStarOnGitHub,
						modifier = Modifier.fillMaxWidth(),
						shape = RoundedCornerShape(12.dp)
					) {
						Icon(
							imageVector = Icons.Rounded.Star,
							contentDescription = null,
							modifier = Modifier.size(18.dp)
						)
						Spacer(modifier = Modifier.width(8.dp))
						Text(text = stringResource(R.string.support_prompt_cta_github))
					}
					FilledTonalButton(
						onClick = onOpenSupportSheet,
						modifier = Modifier.fillMaxWidth(),
						shape = RoundedCornerShape(12.dp)
					) {
						Icon(
							imageVector = Icons.Rounded.Favorite,
							contentDescription = null,
							modifier = Modifier.size(18.dp)
						)
						Spacer(modifier = Modifier.width(8.dp))
						Text(text = stringResource(R.string.support_prompt_cta_options))
					}
				}
			}
		},
		confirmButton = {
			TextButton(onClick = onDismissPermanently) {
				Text(text = stringResource(R.string.support_prompt_never))
			}
		},
		dismissButton = {
			TextButton(onClick = onSnooze) {
				Text(text = stringResource(R.string.support_prompt_later))
			}
		}
	)
}
