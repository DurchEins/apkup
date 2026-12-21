package com.apkup.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.apkup.R
import com.apkup.ui.theme.ApkUpTheme
import com.apkup.util.OpenSourceLicensesLoader
import com.apkup.util.ThirdPartyLibraryNotice
import com.apkup.util.filterThirdPartyNotices
import com.apkup.util.openUrl

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpenSourceLicensesBottomSheet(
	onDismiss: () -> Unit
) {
	val context = LocalContext.current
	val sheetState = rememberExpandedModalSheetState()
	val libraries = remember(context) { OpenSourceLicensesLoader.loadThirdPartyNotices(context) }
	val gplText = remember(context) { OpenSourceLicensesLoader.loadProjectGplText(context) }
	var query by rememberSaveable { mutableStateOf("") }
	var showFullGpl by rememberSaveable { mutableStateOf(false) }
	var expandedCoord by rememberSaveable { mutableStateOf<String?>(null) }

	val filteredLibraries = remember(libraries, query) {
		filterThirdPartyNotices(libraries, query)
	}

	val isAccessibleUi = ApkUpTheme.isAccessibleUi
	ApkUpModalBottomSheet(
		onDismissRequest = onDismiss,
		paneTitle = stringResource(R.string.about_oss_licenses_title),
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
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.navigationBarsPadding()
				.padding(horizontal = 18.dp)
				.padding(top = if (isAccessibleUi) 16.dp else 0.dp, bottom = 18.dp),
			verticalArrangement = Arrangement.spacedBy(10.dp)
		) {
			Row(
				modifier = Modifier.fillMaxWidth(),
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(10.dp)
			) {
				Box(
					modifier = Modifier
						.size(38.dp)
						.clip(RoundedCornerShape(12.dp))
						.background(MaterialTheme.colorScheme.primaryContainer),
					contentAlignment = Alignment.Center
				) {
					Icon(
						imageVector = Icons.Rounded.Gavel,
						contentDescription = null,
						tint = MaterialTheme.colorScheme.onPrimaryContainer,
						modifier = Modifier.size(20.dp)
					)
				}
				Column(modifier = Modifier.weight(1f)) {
					Text(
						text = stringResource(R.string.about_oss_licenses_title),
						style = MaterialTheme.typography.titleLarge,
						fontWeight = FontWeight.Bold,
						modifier = Modifier.semantics { heading() }
					)
					Text(
						text = stringResource(R.string.about_oss_licenses_count, libraries.size),
						style = MaterialTheme.typography.labelMedium,
						color = MaterialTheme.colorScheme.onSurfaceVariant
					)
				}
			}

			OutlinedTextField(
				value = query,
				onValueChange = { query = it },
				singleLine = true,
				shape = CircleShape,
				placeholder = { Text(stringResource(R.string.about_oss_search_hint)) },
				leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
				trailingIcon = {
					if (query.isNotEmpty()) {
						IconButton(onClick = { query = "" }) {
							Icon(
								imageVector = Icons.Filled.Clear,
								contentDescription = stringResource(R.string.action_cancel)
							)
						}
					}
				},
				modifier = Modifier.fillMaxWidth()
			)

			LazyColumn(
				modifier = Modifier
					.fillMaxWidth()
					.weight(1f, fill = false)
					.heightIn(max = 520.dp),
				contentPadding = PaddingValues(bottom = 8.dp),
				verticalArrangement = Arrangement.spacedBy(8.dp)
			) {
				item(key = "apkup_project_license") {
					Surface(
						shape = RoundedCornerShape(16.dp),
						color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
						border = BorderStroke(
							width = if (ApkUpTheme.isHighContrast) 1.5.dp else 1.dp,
							color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
						),
						modifier = Modifier.fillMaxWidth()
					) {
						Column(
							modifier = Modifier.padding(14.dp),
							verticalArrangement = Arrangement.spacedBy(6.dp)
						) {
							Row(
								modifier = Modifier.fillMaxWidth(),
								horizontalArrangement = Arrangement.SpaceBetween,
								verticalAlignment = Alignment.CenterVertically
							) {
								Text(
									text = stringResource(R.string.about_oss_project_title),
									style = MaterialTheme.typography.titleSmall,
									fontWeight = FontWeight.Bold,
									color = MaterialTheme.colorScheme.onSurface
								)
								Surface(
									shape = CircleShape,
									color = MaterialTheme.colorScheme.primary
								) {
									Text(
										text = "GPL-3.0-or-later",
										style = MaterialTheme.typography.labelSmall,
										fontWeight = FontWeight.Bold,
										color = MaterialTheme.colorScheme.onPrimary,
										modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
									)
								}
							}
							Text(
								text = stringResource(R.string.about_oss_project_desc),
								style = MaterialTheme.typography.bodySmall,
								color = MaterialTheme.colorScheme.onSurfaceVariant
							)
							Row(
								modifier = Modifier.fillMaxWidth(),
								horizontalArrangement = Arrangement.SpaceBetween,
								verticalAlignment = Alignment.CenterVertically
							) {
								if (gplText.isNotBlank()) {
									TextButton(
										onClick = { showFullGpl = !showFullGpl },
										contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
									) {
										Text(
											text = stringResource(
												if (showFullGpl) R.string.about_oss_hide_gpl else R.string.about_oss_show_gpl
											),
											style = MaterialTheme.typography.labelMedium,
											fontWeight = FontWeight.SemiBold
										)
										Spacer(Modifier.width(4.dp))
										Icon(
											imageVector = if (showFullGpl) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
											contentDescription = null,
											modifier = Modifier.size(16.dp)
										)
									}
								}
								TextButton(
									onClick = { context.openUrl("https://github.com/rumboalla/apkupdater") },
									contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
								) {
									Text(
										text = stringResource(R.string.about_oss_original_link),
										style = MaterialTheme.typography.labelMedium
									)
									Spacer(Modifier.width(4.dp))
									Icon(
										imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
										contentDescription = null,
										modifier = Modifier.size(13.dp)
									)
								}
							}
							if (gplText.isNotBlank()) {
								AnimatedVisibility(visible = showFullGpl) {
									Surface(
										shape = RoundedCornerShape(12.dp),
										color = MaterialTheme.colorScheme.surfaceContainerLowest,
										modifier = Modifier.fillMaxWidth()
									) {
										Text(
											text = gplText,
											style = MaterialTheme.typography.bodySmall.copy(
												fontFamily = FontFamily.Monospace,
												fontSize = 10.5.sp,
												lineHeight = 14.sp
											),
											color = MaterialTheme.colorScheme.onSurfaceVariant,
											modifier = Modifier.padding(10.dp)
										)
									}
								}
							}
						}
					}
				}

				items(
					items = filteredLibraries,
					key = { "${it.coordinate}:${it.version}" }
				) { lib ->
					LibraryLicenseCard(
						library = lib,
						expanded = expandedCoord == lib.coordinate,
						onToggleExpand = {
							expandedCoord = if (expandedCoord == lib.coordinate) null else lib.coordinate
						},
						onOpenUrl = { url -> context.openUrl(url) }
					)
				}
			}

			if (isAccessibleUi) {
				OutlinedButton(
					onClick = onDismiss,
					shape = CircleShape,
					modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
				) {
					Text(stringResource(R.string.a11y_close_action))
				}
			}
		}
	}
}

@Composable
private fun LibraryLicenseCard(
	library: ThirdPartyLibraryNotice,
	expanded: Boolean,
	onToggleExpand: () -> Unit,
	onOpenUrl: (String) -> Unit
) {
	Surface(
		shape = RoundedCornerShape(14.dp),
		color = MaterialTheme.colorScheme.surfaceContainerHigh,
		border = BorderStroke(
			width = if (ApkUpTheme.isHighContrast) 1.5.dp else 1.dp,
			color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
		),
		modifier = Modifier
			.fillMaxWidth()
			.clip(RoundedCornerShape(14.dp))
			.clickable(onClick = onToggleExpand)
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.padding(12.dp),
			verticalArrangement = Arrangement.spacedBy(6.dp)
		) {
			Row(
				modifier = Modifier.fillMaxWidth(),
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(8.dp)
			) {
				Column(modifier = Modifier.weight(1f)) {
					Text(
						text = library.name,
						style = MaterialTheme.typography.bodyMedium,
						fontWeight = FontWeight.SemiBold,
						color = MaterialTheme.colorScheme.onSurface,
						maxLines = 2,
						overflow = TextOverflow.Ellipsis
					)
					Text(
						text = if (library.version.isNotBlank()) "${library.coordinate} · v${library.version}" else library.coordinate,
						style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis
					)
				}
				if (library.licenseName.isNotBlank()) {
					Surface(
						shape = RoundedCornerShape(8.dp),
						color = MaterialTheme.colorScheme.secondaryContainer
					) {
						Text(
							text = library.licenseName,
							style = MaterialTheme.typography.labelSmall,
							fontWeight = FontWeight.Medium,
							color = MaterialTheme.colorScheme.onSecondaryContainer,
							maxLines = 1,
							overflow = TextOverflow.Ellipsis,
							modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
						)
					}
				}
				Icon(
					imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
					contentDescription = null,
					tint = MaterialTheme.colorScheme.onSurfaceVariant,
					modifier = Modifier.size(18.dp)
				)
			}

			AnimatedVisibility(visible = expanded) {
				Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
					HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
					if (library.projectUrl.startsWith("https://") || library.licenseUrl.startsWith("https://")) {
						Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
							if (library.projectUrl.startsWith("https://")) {
								TextButton(
									onClick = { onOpenUrl(library.projectUrl) },
									contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
								) {
									Text(
										text = stringResource(R.string.about_oss_project_link),
										style = MaterialTheme.typography.labelSmall
									)
									Spacer(Modifier.width(4.dp))
									Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(13.dp))
								}
							}
							if (library.licenseUrl.startsWith("https://")) {
								TextButton(
									onClick = { onOpenUrl(library.licenseUrl) },
									contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
								) {
									Text(
										text = stringResource(R.string.about_oss_license_link),
										style = MaterialTheme.typography.labelSmall
									)
									Spacer(Modifier.width(4.dp))
									Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(13.dp))
								}
							}
						}
					}
					if (library.notice.isNotBlank()) {
						Surface(
							shape = RoundedCornerShape(10.dp),
							color = MaterialTheme.colorScheme.surfaceContainerLowest,
							modifier = Modifier.fillMaxWidth()
						) {
							Text(
								text = library.notice,
								style = MaterialTheme.typography.bodySmall.copy(
									fontFamily = FontFamily.Monospace,
									fontSize = 10.sp,
									lineHeight = 13.5.sp
								),
								color = MaterialTheme.colorScheme.onSurfaceVariant,
								modifier = Modifier.padding(8.dp)
							)
						}
					}
				}
			}
		}
	}
}
