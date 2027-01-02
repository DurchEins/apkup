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
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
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
	val librariesState by produceState<List<ThirdPartyLibraryNotice>?>(
		initialValue = OpenSourceLicensesLoader.cachedThirdPartyNoticesOrNull(),
		key1 = context
	) {
		if (value == null) {
			value = OpenSourceLicensesLoader.loadThirdPartyNoticesAsync(context)
		}
	}
	val libraries = librariesState.orEmpty()
	val isLoadingLibraries = librariesState == null
	var query by rememberSaveable { mutableStateOf("") }
	var showFullGpl by rememberSaveable { mutableStateOf(false) }
	val gplTextState by produceState<String?>(
		initialValue = OpenSourceLicensesLoader.cachedProjectGplTextOrNull(),
		key1 = context,
		key2 = showFullGpl
	) {
		if (showFullGpl && value == null) {
			value = OpenSourceLicensesLoader.loadProjectGplTextAsync(context)
		}
	}
	val gplText = gplTextState.orEmpty()
	var expandedCoord by rememberSaveable { mutableStateOf<String?>(null) }

	val filteredLibraries = remember(libraries, query) {
		filterThirdPartyNotices(libraries, query)
	}
	val searchAnnouncement = if (!isLoadingLibraries && query.isNotBlank()) {
		if (filteredLibraries.isEmpty()) {
			stringResource(R.string.a11y_search_no_results)
		} else {
			stringResource(R.string.a11y_search_results_count, filteredLibraries.size)
		}
	} else {
		null
	}
	val loadingLibrariesCd = stringResource(R.string.a11y_oss_loading_libraries)
	val librariesLoadedAnnouncement = stringResource(R.string.a11y_oss_libraries_loaded, libraries.size)
	val loadingGplCd = stringResource(R.string.a11y_oss_loading_gpl)
	val gplLoadedAnnouncement = stringResource(R.string.a11y_oss_gpl_loaded)
	var wasLoadingLibraries by remember { mutableStateOf(isLoadingLibraries) }
	var wasLoadingGpl by remember { mutableStateOf(false) }
	var ossStatusAnnouncement by remember { mutableStateOf<String?>(null) }

	LaunchedEffect(isLoadingLibraries, libraries.size) {
		if (isLoadingLibraries) {
			ossStatusAnnouncement = loadingLibrariesCd
			wasLoadingLibraries = true
		} else if (wasLoadingLibraries) {
			ossStatusAnnouncement = librariesLoadedAnnouncement
			wasLoadingLibraries = false
		}
	}
	LaunchedEffect(showFullGpl, gplTextState) {
		val loadingGplNow = showFullGpl && gplTextState == null
		if (loadingGplNow) {
			ossStatusAnnouncement = loadingGplCd
			wasLoadingGpl = true
		} else if (wasLoadingGpl && showFullGpl && gplTextState != null) {
			ossStatusAnnouncement = gplLoadedAnnouncement
			wasLoadingGpl = false
		}
	}

	val isAccessibleUi = ApkUpTheme.isAccessibleUi
	ApkUpModalBottomSheet(
		onDismissRequest = onDismiss,
		paneTitle = stringResource(R.string.about_oss_licenses_title),
		sheetState = sheetState,
		containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
		contentColor = MaterialTheme.colorScheme.onSurface
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.navigationBarsPadding()
				.padding(horizontal = 18.dp)
				.padding(top = if (isAccessibleUi) 16.dp else 0.dp, bottom = 18.dp),
			verticalArrangement = Arrangement.spacedBy(10.dp)
		) {
			StatusAnnouncementRegion(
				announcement = ossStatusAnnouncement,
				mode = LiveRegionMode.Polite
			)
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

			ApkUpSearchField(
				query = query,
				onQueryChange = { query = it },
				label = stringResource(R.string.about_oss_search_hint),
				shape = RoundedCornerShape(28.dp),
				resultsAnnouncement = searchAnnouncement,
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
							AnimatedVisibility(visible = showFullGpl) {
								Surface(
									shape = RoundedCornerShape(12.dp),
									color = MaterialTheme.colorScheme.surfaceContainerLowest,
									modifier = Modifier.fillMaxWidth()
								) {
									if (gplTextState == null) {
										Box(
											modifier = Modifier
												.fillMaxWidth()
												.padding(16.dp),
											contentAlignment = Alignment.Center
										) {
											CircularProgressIndicator(
												modifier = Modifier
													.size(20.dp)
													.semantics {
														contentDescription = loadingGplCd
														progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
													},
												strokeWidth = 2.dp
											)
										}
									} else if (gplText.isNotBlank()) {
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

				if (isLoadingLibraries) {
					item(key = "loading_libraries") {
						Box(
							modifier = Modifier
								.fillMaxWidth()
								.padding(vertical = 24.dp),
							contentAlignment = Alignment.Center
						) {
							CircularProgressIndicator(
								modifier = Modifier
									.size(28.dp)
									.semantics {
										contentDescription = loadingLibrariesCd
										progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
									}
							)
						}
					}
				} else if (filteredLibraries.isEmpty() && query.isNotBlank()) {
					item(key = "empty_libraries_search") {
						Surface(
							shape = RoundedCornerShape(14.dp),
							color = MaterialTheme.colorScheme.surfaceContainerHigh,
							modifier = Modifier.fillMaxWidth()
						) {
							Text(
								text = stringResource(R.string.about_oss_search_empty),
								style = MaterialTheme.typography.bodyMedium,
								color = MaterialTheme.colorScheme.onSurfaceVariant,
								modifier = Modifier.padding(16.dp)
							)
						}
					}
				} else {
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
		modifier = Modifier.fillMaxWidth()
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.padding(12.dp),
			verticalArrangement = Arrangement.spacedBy(6.dp)
		) {
			Row(
				modifier = Modifier
					.fillMaxWidth()
					.heightIn(min = 48.dp)
					.clip(RoundedCornerShape(10.dp))
					.expandableTriggerSemantics(
						expanded = expanded,
						onClick = onToggleExpand
					),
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
