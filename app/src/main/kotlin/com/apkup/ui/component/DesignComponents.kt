package com.apkup.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetDefaults
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.apkup.R
import com.apkup.ui.theme.ApkUpTheme
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun AppEmptyState(
	title: String,
	message: String,
	icon: ImageVector,
	modifier: Modifier = Modifier,
	actionLabel: String? = null,
	onAction: (() -> Unit)? = null
) {
	LazyColumn(
		modifier = modifier.fillMaxSize(),
		contentPadding = PaddingValues(horizontal = 28.dp, vertical = 24.dp),
		verticalArrangement = Arrangement.Center,
		horizontalAlignment = Alignment.CenterHorizontally
	) {
		item(key = "app_empty_state_content") {
			Column(
				modifier = Modifier.fillMaxWidth(),
				horizontalAlignment = Alignment.CenterHorizontally,
				verticalArrangement = Arrangement.Center
			) {
				Surface(
					shape = MaterialTheme.shapes.extraLarge,
					color = MaterialTheme.colorScheme.primaryContainer,
					modifier = Modifier.size(76.dp)
				) {
					Box(contentAlignment = Alignment.Center) {
						Icon(
							imageVector = icon,
							contentDescription = null,
							tint = MaterialTheme.colorScheme.onPrimaryContainer,
							modifier = Modifier.size(32.dp)
						)
					}
				}
				Spacer(Modifier.height(20.dp))
				Text(
					text = title,
					style = MaterialTheme.typography.headlineSmall,
					fontWeight = FontWeight.SemiBold,
					textAlign = TextAlign.Center,
					modifier = Modifier.semantics { heading() }
				)
				Spacer(Modifier.height(8.dp))
				Text(
					text = message,
					style = MaterialTheme.typography.bodyLarge,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
					textAlign = TextAlign.Center
				)
				if (actionLabel != null && onAction != null) {
					Spacer(Modifier.height(20.dp))
					Button(
						onClick = onAction,
						shape = CircleShape,
						modifier = Modifier.heightIn(min = 52.dp)
					) {
						Text(actionLabel)
					}
				}
			}
		}
	}
}

@Composable
fun SettingsSection(
	title: String,
	modifier: Modifier = Modifier,
	expanded: Boolean? = null,
	onExpandedChange: ((Boolean) -> Unit)? = null,
	showCollapsedWarningBadge: Boolean = false,
	content: @Composable ColumnScope.() -> Unit
) {
	val shape = MaterialTheme.shapes.large
	val isCollapsible = expanded != null && onExpandedChange != null
	val isReducedMotion = ApkUpTheme.isReducedMotion
	val motion = ApkUpTheme.motion
	var previousExpanded by remember { mutableStateOf(expanded) }
	val gearRotation = remember { Animatable(0f) }
	val shimmerProgress = remember { Animatable(0f) }
	var isShimmerActive by remember { mutableStateOf(false) }

	LaunchedEffect(expanded, isReducedMotion) {
		if (expanded == true && previousExpanded == false && !isReducedMotion) {
			isShimmerActive = true
			launch {
				gearRotation.snapTo(0f)
				gearRotation.animateTo(
					targetValue = 180f,
					animationSpec = motion.slowSpatialSpec()
				)
			}
			launch {
				shimmerProgress.snapTo(0f)
				shimmerProgress.animateTo(
					targetValue = 1f,
					animationSpec = tween(durationMillis = 550, easing = FastOutSlowInEasing)
				)
				isShimmerActive = false
			}
		} else if (expanded == false || isReducedMotion) {
			isShimmerActive = false
			gearRotation.snapTo(0f)
			shimmerProgress.snapTo(0f)
		}
		previousExpanded = expanded
	}

	val primaryColor = MaterialTheme.colorScheme.primary
	val cardModifier = modifier
		.fillMaxWidth()
		.clip(shape)
		.then(
			if (!isCollapsible) {
				Modifier.animateContentSize(animationSpec = motion.defaultSpatialSpec())
			} else {
				Modifier.drawWithContent {
					drawContent()
					if (isShimmerActive && expanded == true) {
						val progress = shimmerProgress.value
						val bandWidth = size.width * 0.65f
						val startX = -bandWidth + (size.width + bandWidth * 2f) * progress
						val fadeAlpha = (1f - kotlin.math.abs(progress - 0.5f) * 1.6f).coerceIn(0f, 1f)
						val shimmerBrush = Brush.linearGradient(
							colors = listOf(
								Color.Transparent,
								primaryColor.copy(alpha = 0.14f * fadeAlpha),
								Color.Transparent
							),
							start = Offset(startX, 0f),
							end = Offset(startX + bandWidth, size.height)
						)
						drawRect(brush = shimmerBrush)
					}
				}
			}
		)

	val highContrast = ApkUpTheme.isHighContrast
	ElevatedCard(
		modifier = cardModifier.border(
			BorderStroke(
				if (highContrast) 1.5.dp else 1.dp,
				if (highContrast) {
					MaterialTheme.colorScheme.outlineVariant
				} else {
					MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
				}
			),
			shape
		),
		shape = shape,
		colors = CardDefaults.elevatedCardColors(
			containerColor = MaterialTheme.colorScheme.surfaceContainerLow
		),
		elevation = CardDefaults.elevatedCardElevation(defaultElevation = 0.dp)
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.padding(
					horizontal = 18.dp,
					vertical = if (isCollapsible && expanded == false) 14.dp else 18.dp
				),
			verticalArrangement = Arrangement.spacedBy(10.dp)
		) {
			if (isCollapsible) {
				val headerStateLabel = stringResource(
					when {
						expanded == true -> R.string.a11y_state_expanded
						showCollapsedWarningBadge -> R.string.a11y_state_collapsed_with_warning
						else -> R.string.a11y_state_collapsed
					}
				)
				val headerInteractionSource = remember { MutableInteractionSource() }
				val isHeaderFocused by headerInteractionSource.collectIsFocusedAsState()
				Row(
					modifier = Modifier
						.fillMaxWidth()
						.clip(MaterialTheme.shapes.small)
						.then(
							if (isHeaderFocused) {
								Modifier.border(
									width = 2.5.dp,
									color = MaterialTheme.colorScheme.primary,
									shape = MaterialTheme.shapes.small
								)
							} else {
								Modifier
							}
						)
						.clickable(
							interactionSource = headerInteractionSource,
							indication = null,
							role = Role.Button
						) {
							onExpandedChange(expanded != true)
						}
						.semantics(mergeDescendants = true) {
							heading()
							stateDescription = headerStateLabel
						},
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(8.dp)
				) {
					Icon(
						imageVector = Icons.Default.Settings,
						contentDescription = null,
						tint = MaterialTheme.colorScheme.primary,
						modifier = Modifier
							.size(16.dp)
							.graphicsLayer { rotationZ = gearRotation.value }
					)
					Text(
						text = title,
						style = MaterialTheme.typography.titleMedium,
						fontWeight = FontWeight.Bold,
						color = MaterialTheme.colorScheme.primary,
						modifier = Modifier.weight(1f)
					)
					if (expanded == false && showCollapsedWarningBadge) {
						Surface(
							shape = CircleShape,
							color = MaterialTheme.colorScheme.errorContainer
						) {
							Row(
								modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
								verticalAlignment = Alignment.CenterVertically
							) {
								Icon(
									imageVector = Icons.Default.Warning,
									contentDescription = null,
									tint = MaterialTheme.colorScheme.onErrorContainer,
									modifier = Modifier.size(12.dp)
								)
							}
						}
					}
					Icon(
						imageVector = if (expanded == true) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
						contentDescription = null,
						tint = MaterialTheme.colorScheme.onSurfaceVariant,
						modifier = Modifier.size(20.dp)
					)
				}
				AnimatedVisibility(
					visible = expanded == true,
					enter = expandVertically(
						animationSpec = motion.defaultSpatialSpec()
					) + fadeIn(animationSpec = motion.defaultEffectsSpec()),
					exit = shrinkVertically(
						animationSpec = motion.fastSpatialSpec()
					) + fadeOut(animationSpec = motion.fastEffectsSpec())
				) {
					Column(
						modifier = Modifier.fillMaxWidth(),
						verticalArrangement = Arrangement.spacedBy(10.dp)
					) {
						content()
					}
				}
			} else {
				Text(
					text = title,
					style = MaterialTheme.typography.titleMedium,
					fontWeight = FontWeight.Bold,
					color = MaterialTheme.colorScheme.primary,
					modifier = Modifier.semantics { heading() }
				)
				content()
			}
		}
	}
}

/**
 * Material 3 Expressive-inspired wavy linear progress indicator.
 * Falls back to a standard [LinearProgressIndicator] when reduced motion is enabled.
 * Exposes consistent [ProgressBarRangeInfo] and [contentDescription] semantics in both modes.
 */
@Composable
fun ApkUpWavyLinearProgressIndicator(
	progress: (() -> Float)? = null,
	modifier: Modifier = Modifier,
	color: Color = MaterialTheme.colorScheme.primary,
	trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
	contentDescription: String? = null
) {
	val resolvedContentDescription = if (progress == null) {
		contentDescription ?: stringResource(R.string.a11y_progress_loading)
	} else {
		contentDescription
	}
	val semanticsModifier = Modifier.clearAndSetSemantics {
		progressBarRangeInfo = if (progress != null) {
			ProgressBarRangeInfo(progress().coerceIn(0f, 1f), 0f..1f)
		} else {
			ProgressBarRangeInfo.Indeterminate
		}
		if (!resolvedContentDescription.isNullOrBlank()) {
			this.contentDescription = resolvedContentDescription
		}
	}

	if (ApkUpTheme.isReducedMotion) {
		if (progress != null) {
			LinearProgressIndicator(
				progress = { progress().coerceIn(0f, 1f) },
				modifier = modifier
					.then(semanticsModifier)
					.height(5.dp)
					.clip(CircleShape),
				color = color,
				trackColor = trackColor
			)
		} else {
			LinearProgressIndicator(
				modifier = modifier
					.then(semanticsModifier)
					.height(5.dp)
					.clip(CircleShape),
				color = color,
				trackColor = trackColor
			)
		}
		return
	}

	val infiniteTransition = rememberInfiniteTransition(label = "WavyProgress")
	val phaseState = infiniteTransition.animateFloat(
		initialValue = 0f,
		targetValue = (2f * PI).toFloat(),
		animationSpec = infiniteRepeatable(
			animation = tween(durationMillis = 900, easing = LinearEasing),
			repeatMode = RepeatMode.Restart
		),
		label = "WavyPhase"
	)
	val indeterminateOffsetState = if (progress == null) {
		infiniteTransition.animateFloat(
			initialValue = -0.35f,
			targetValue = 1.0f,
			animationSpec = infiniteRepeatable(
				animation = tween(durationMillis = 1400, easing = FastOutSlowInEasing),
				repeatMode = RepeatMode.Restart
			),
			label = "WavyIndeterminate"
		)
	} else {
		null
	}

	Spacer(
		modifier = modifier
			.then(semanticsModifier)
			.fillMaxWidth()
			.height(10.dp)
			.drawWithCache {
				val strokePx = 3.5.dp.toPx()
				val centerY = size.height / 2f
				val amplitudePx = ((size.height - strokePx) / 2f).coerceAtMost(2.5.dp.toPx())
				val wavelengthPx = 22.dp.toPx()
				val halfStroke = strokePx / 2f
				val usableWidth = (size.width - strokePx).coerceAtLeast(1f)
				val trackStart = Offset(halfStroke, centerY)
				val trackEnd = Offset(size.width - halfStroke, centerY)
				val waveStroke = Stroke(width = strokePx, cap = StrokeCap.Round)
				val wavePath = Path()
				val twoPiOverWavelength = (2f * PI.toFloat()) / wavelengthPx

				onDrawBehind {
					// Track
					drawLine(
						color = trackColor,
						start = trackStart,
						end = trackEnd,
						strokeWidth = strokePx,
						cap = StrokeCap.Round
					)

					val startX: Float
					val endX: Float
					if (progress != null) {
						val fraction = progress().coerceIn(0f, 1f)
						if (fraction <= 0.005f) return@onDrawBehind
						startX = halfStroke
						endX = halfStroke + usableWidth * fraction
					} else {
						val indeterminateOffset = indeterminateOffsetState?.value ?: 0f
						val segStart = indeterminateOffset.coerceIn(0f, 1f)
						val segEnd = (indeterminateOffset + 0.35f).coerceIn(0f, 1f)
						if (segEnd <= segStart) return@onDrawBehind
						startX = halfStroke + usableWidth * segStart
						endX = halfStroke + usableWidth * segEnd
					}

					val phase = phaseState.value
					wavePath.reset()
					val stepPx = 3f
					var x = startX
					var first = true
					while (x <= endX) {
						val angle = (x * twoPiOverWavelength) - phase
						val y = centerY + sin(angle) * amplitudePx
						if (first) {
							wavePath.moveTo(x, y)
							first = false
						} else {
							wavePath.lineTo(x, y)
						}
						x += stepPx
					}
					if (!first) {
						val endAngle = (endX * twoPiOverWavelength) - phase
						wavePath.lineTo(endX, centerY + sin(endAngle) * amplitudePx)
						drawPath(
							path = wavePath,
							color = color,
							style = waveStroke
						)
					}
				}
			}
	)
}

/**
 * Material 3 Expressive-inspired contained loading indicator with morphing petal geometry.
 * Falls back to a calm [CircularProgressIndicator] when reduced motion is enabled.
 *
 * Pass [contentDescription] = `null` when a surrounding container or adjacent label already
 * describes the loading state to avoid duplicate TalkBack announcements.
 */
@Composable
fun ApkUpExpressiveLoadingIndicator(
	modifier: Modifier = Modifier.size(36.dp),
	containerColor: Color = MaterialTheme.colorScheme.primaryContainer,
	indicatorColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
	contentDescription: String? = stringResource(R.string.a11y_progress_loading)
) {
	val semanticsModifier = if (contentDescription != null) {
		Modifier.clearAndSetSemantics {
			progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
			if (contentDescription.isNotBlank()) {
				this.contentDescription = contentDescription
			}
		}
	} else {
		Modifier.clearAndSetSemantics {}
	}
	Surface(
		shape = CircleShape,
		color = containerColor,
		modifier = modifier.then(semanticsModifier)
	) {
		Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
			if (ApkUpTheme.isReducedMotion) {
				CircularProgressIndicator(
					modifier = Modifier.size(18.dp),
					strokeWidth = 2.dp,
					color = indicatorColor
				)
			} else {
				val infiniteTransition = rememberInfiniteTransition(label = "ExpressiveLoader")
				val rotationState = infiniteTransition.animateFloat(
					initialValue = 0f,
					targetValue = 360f,
					animationSpec = infiniteRepeatable(
						animation = tween(durationMillis = 2200, easing = LinearEasing),
						repeatMode = RepeatMode.Restart
					),
					label = "ExpressiveLoaderRotation"
				)
				val morphPulseState = infiniteTransition.animateFloat(
					initialValue = 0.88f,
					targetValue = 1.0f,
					animationSpec = infiniteRepeatable(
						animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
						repeatMode = RepeatMode.Reverse
					),
					label = "ExpressiveLoaderPulse"
				)
				Spacer(
					modifier = Modifier
						.fillMaxSize(0.55f)
						.drawWithCache {
							val baseRadius = size.minDimension / 2f
							val center = Offset(size.width / 2f, size.height / 2f)
							val petalPath = Path().apply {
								val points = 36
								for (i in 0..points) {
									val theta = (i.toFloat() / points) * (2f * PI.toFloat())
									val r = baseRadius * (0.82f + 0.18f * cos(4f * theta))
									val px = center.x + r * cos(theta)
									val py = center.y + r * sin(theta)
									if (i == 0) moveTo(px, py) else lineTo(px, py)
								}
								close()
							}
							onDrawBehind {
								val pulse = morphPulseState.value
								withTransform({
									scale(scaleX = pulse, scaleY = pulse, pivot = center)
									rotate(degrees = rotationState.value, pivot = center)
								}) {
									drawPath(path = petalPath, color = indicatorColor)
								}
							}
						}
				)
			}
		}
	}
}

/**
 * Material 3 Expressive split action button: primary pill action + connected dropdown trigger.
 */
@Composable
fun ApkUpSplitActionButton(
	label: String,
	iconRes: Int,
	onClick: () -> Unit,
	menuContent: @Composable ColumnScope.(dismiss: () -> Unit) -> Unit,
	modifier: Modifier = Modifier,
	enabled: Boolean = true,
	menuContentDescription: String? = null
) {
	var expanded by remember { mutableStateOf(false) }
	val isLargeFont = LocalConfiguration.current.fontScale >= 1.3f
	val minButtonHeight = if (isLargeFont || ApkUpTheme.isAccessibleUi) 48.dp else 40.dp
	val leadingShape = RoundedCornerShape(
		topStart = 24.dp,
		bottomStart = 24.dp,
		topEnd = 6.dp,
		bottomEnd = 6.dp
	)
	val trailingShape = RoundedCornerShape(
		topStart = 6.dp,
		bottomStart = 6.dp,
		topEnd = 24.dp,
		bottomEnd = 24.dp
	)

	Box(modifier = modifier) {
		Row(
			horizontalArrangement = Arrangement.spacedBy(2.dp),
			verticalAlignment = Alignment.CenterVertically
		) {
			Button(
				onClick = onClick,
				enabled = enabled,
				shape = leadingShape,
				colors = ButtonDefaults.buttonColors(
					containerColor = MaterialTheme.colorScheme.primary,
					contentColor = MaterialTheme.colorScheme.onPrimary
				),
				contentPadding = PaddingValues(start = 14.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
				modifier = Modifier
					.weight(1f, fill = false)
					.heightIn(min = minButtonHeight)
			) {
				Icon(
					painter = painterResource(iconRes),
					contentDescription = null,
					modifier = Modifier.size(16.dp)
				)
				Spacer(Modifier.width(6.dp))
				Text(
					text = label,
					style = MaterialTheme.typography.labelMedium,
					fontWeight = FontWeight.Bold,
					maxLines = if (isLargeFont) 2 else 1,
					overflow = TextOverflow.Ellipsis
				)
			}

			Button(
				onClick = { expanded = true },
				enabled = enabled,
				shape = trailingShape,
				colors = ButtonDefaults.buttonColors(
					containerColor = MaterialTheme.colorScheme.primary,
					contentColor = MaterialTheme.colorScheme.onPrimary
				),
				contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
				modifier = Modifier
					.minimumInteractiveComponentSize()
					.heightIn(min = minButtonHeight)
					.then(
						if (menuContentDescription != null) {
							Modifier.semantics { contentDescription = menuContentDescription }
						} else {
							Modifier
						}
					)
			) {
				Icon(
					imageVector = Icons.Default.KeyboardArrowDown,
					contentDescription = null,
					modifier = Modifier.size(18.dp)
				)
			}
		}

		DropdownMenu(
			expanded = expanded,
			onDismissRequest = { expanded = false }
		) {
			menuContent { expanded = false }
		}
	}
}

/**
 * Shared Material 3 sheet state helper matching skip-partially-expanded modal sheet behavior
 * without relying on deprecated [androidx.compose.material3.rememberModalBottomSheetState].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberExpandedModalSheetState(
	confirmValueChange: (SheetValue) -> Boolean = { true }
): SheetState =
	rememberBottomSheetState(
		initialValue = SheetValue.Hidden,
		enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
		confirmValueChange = confirmValueChange
	)

/**
 * Accessibility-enforced wrapper around Material 3 [ModalBottomSheet] that requires a non-blank
 * localized [paneTitle] and applies [Modifier.apkUpPaneTitle] to the modal sheet root container
 * so TalkBack announces the sheet title immediately on open (WCAG 2.4.2).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApkUpModalBottomSheet(
	onDismissRequest: () -> Unit,
	paneTitle: String,
	modifier: Modifier = Modifier,
	sheetState: SheetState = rememberExpandedModalSheetState(),
	sheetMaxWidth: Dp = BottomSheetDefaults.SheetMaxWidth,
	shape: Shape = BottomSheetDefaults.ExpandedShape,
	containerColor: Color = BottomSheetDefaults.ContainerColor,
	contentColor: Color = contentColorFor(containerColor),
	tonalElevation: Dp = 0.dp,
	scrimColor: Color = BottomSheetDefaults.ScrimColor,
	dragHandle: @Composable (() -> Unit)? = if (ApkUpTheme.isAccessibleUi) null else {
		{ BottomSheetDefaults.DragHandle() }
	},
	contentWindowInsets: @Composable () -> WindowInsets = { BottomSheetDefaults.modalWindowInsets },
	properties: ModalBottomSheetProperties = ModalBottomSheetDefaults.properties,
	content: @Composable ColumnScope.() -> Unit
) {
	ModalBottomSheet(
		onDismissRequest = onDismissRequest,
		modifier = modifier.apkUpPaneTitle(paneTitle),
		sheetState = sheetState,
		sheetMaxWidth = sheetMaxWidth,
		shape = shape,
		containerColor = containerColor,
		contentColor = contentColor,
		tonalElevation = tonalElevation,
		scrimColor = scrimColor,
		dragHandle = dragHandle,
		contentWindowInsets = contentWindowInsets,
		properties = properties,
		content = content
	)
}

/**
 * Adaptive single-choice selector that renders a Material 3 [SingleChoiceSegmentedButtonRow]
 * at normal font scales and switches to a wrapping [FlowRow] of 48dp [FilterChip]s at
 * [ApkUpTheme.isLargeFontScale] (>= 1.5x) so labels never clip or truncate at 200% font scale
 * (WCAG 1.4.4).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ApkUpAdaptiveSingleChoiceSelector(
	options: List<String>,
	selectedIndex: Int,
	onSelect: (Int) -> Unit,
	modifier: Modifier = Modifier,
	enabled: Boolean = true
) {
	if (ApkUpTheme.isLargeFontScale) {
		FlowRow(
			modifier = modifier.selectableGroup(),
			horizontalArrangement = Arrangement.spacedBy(8.dp),
			verticalArrangement = Arrangement.spacedBy(6.dp)
		) {
			options.forEachIndexed { index, label ->
				val isSelected = index == selectedIndex
				FilterChip(
					selected = isSelected,
					onClick = { onSelect(index) },
					enabled = enabled,
					label = {
						Text(
							text = label,
							style = MaterialTheme.typography.labelLarge,
							maxLines = 2,
							overflow = TextOverflow.Ellipsis
						)
					},
					modifier = Modifier
						.heightIn(min = 48.dp)
						.semantics { role = Role.RadioButton }
				)
			}
		}
	} else {
		SingleChoiceSegmentedButtonRow(modifier = modifier) {
			options.forEachIndexed { index, label ->
				SegmentedButton(
					shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
					onClick = { onSelect(index) },
					selected = index == selectedIndex,
					enabled = enabled
				) {
					Text(
						text = label,
						maxLines = 2,
						overflow = TextOverflow.Ellipsis,
						textAlign = TextAlign.Center
					)
				}
			}
		}
	}
}

/**
 * Interactive Material 3 [Surface] wrapper that guarantees [Role.Button] semantics for
 * TalkBack and Switch Access (WCAG 2.2 SC 4.1.2).
 */
@Composable
fun ApkUpActionSurface(
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
	enabled: Boolean = true,
	shape: Shape = RoundedCornerShape(12.dp),
	color: Color = MaterialTheme.colorScheme.surface,
	contentColor: Color = contentColorFor(color),
	tonalElevation: Dp = 0.dp,
	shadowElevation: Dp = 0.dp,
	border: BorderStroke? = null,
	interactionSource: MutableInteractionSource? = null,
	content: @Composable () -> Unit
) {
	Surface(
		onClick = onClick,
		modifier = modifier.semantics { role = Role.Button },
		enabled = enabled,
		shape = shape,
		color = color,
		contentColor = contentColor,
		tonalElevation = tonalElevation,
		shadowElevation = shadowElevation,
		border = border,
		interactionSource = interactionSource,
		content = content
	)
}

/**
 * Accessibility-enforced wrapper around Material 3 [AlertDialog] that requires a non-blank
 * localized [paneTitle] and applies [Modifier.apkUpPaneTitle] to the dialog root container
 * so TalkBack announces the dialog title immediately on open (WCAG 2.4.2).
 * When [scrollableText] is true (default), wraps [text] in a vertical scroll container so
 * dialog body content never pushes action buttons off-screen at 200% font scale (WCAG 1.4.4).
 */
@Composable
fun ApkUpAlertDialog(
	onDismissRequest: () -> Unit,
	paneTitle: String,
	confirmButton: @Composable () -> Unit,
	modifier: Modifier = Modifier,
	dismissButton: @Composable (() -> Unit)? = null,
	icon: @Composable (() -> Unit)? = null,
	title: @Composable (() -> Unit)? = null,
	text: @Composable (() -> Unit)? = null,
	scrollableText: Boolean = true,
	shape: Shape = AlertDialogDefaults.shape,
	containerColor: Color = AlertDialogDefaults.containerColor,
	iconContentColor: Color = AlertDialogDefaults.iconContentColor,
	titleContentColor: Color = AlertDialogDefaults.titleContentColor,
	textContentColor: Color = AlertDialogDefaults.textContentColor,
	tonalElevation: Dp = AlertDialogDefaults.TonalElevation,
	properties: DialogProperties = DialogProperties()
) {
	val resolvedText: (@Composable () -> Unit)? = if (text != null && scrollableText) {
		{
			Column(
				modifier = Modifier.verticalScroll(rememberScrollState())
			) {
				text()
			}
		}
	} else {
		text
	}
	AlertDialog(
		onDismissRequest = onDismissRequest,
		confirmButton = confirmButton,
		modifier = modifier.apkUpPaneTitle(paneTitle),
		dismissButton = dismissButton,
		icon = icon,
		title = title,
		text = resolvedText,
		shape = shape,
		containerColor = containerColor,
		iconContentColor = iconContentColor,
		titleContentColor = titleContentColor,
		textContentColor = textContentColor,
		tonalElevation = tonalElevation,
		properties = properties
	)
}

/**
 * Accessibility-enforced wrapper around Material 3 [BasicAlertDialog] that requires a non-blank
 * localized [paneTitle] and applies [Modifier.apkUpPaneTitle] to the dialog root container
 * so TalkBack announces the dialog title immediately on open (WCAG 2.4.2).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApkUpBasicAlertDialog(
	onDismissRequest: () -> Unit,
	paneTitle: String,
	modifier: Modifier = Modifier,
	properties: DialogProperties = DialogProperties(),
	content: @Composable () -> Unit
) {
	BasicAlertDialog(
		onDismissRequest = onDismissRequest,
		modifier = modifier.apkUpPaneTitle(paneTitle),
		properties = properties,
		content = content
	)
}

/**
 * Accessibility-enforced wrapper around Compose [Dialog] that requires a non-blank localized
 * [paneTitle] and attaches [Modifier.apkUpPaneTitle] to the dialog root container so TalkBack
 * announces custom dialogs immediately on open (WCAG 2.4.2).
 */
@Composable
fun ApkUpDialog(
	onDismissRequest: () -> Unit,
	paneTitle: String,
	properties: DialogProperties = DialogProperties(),
	content: @Composable () -> Unit
) {
	Dialog(
		onDismissRequest = onDismissRequest,
		properties = properties
	) {
		Box(modifier = Modifier.apkUpPaneTitle(paneTitle)) {
			content()
		}
	}
}

/**
 * Reusable Material 3 Expressive modal bottom sheet header with built-in TalkBack heading
 * semantics ([Modifier.semantics] `heading()`). Supports optional leading icon, title badge,
 * subtitle (plain string or custom slot), and trailing action (e.g. reset or close).
 * Avoids rigid single-line truncation so multilingual labels remain readable at 200% font scale.
 */
@Composable
fun ModalSheetHeader(
	title: String,
	modifier: Modifier = Modifier,
	subtitle: String? = null,
	leadingIcon: (@Composable () -> Unit)? = null,
	trailingAction: (@Composable () -> Unit)? = null,
	titleStyle: TextStyle = MaterialTheme.typography.titleLarge,
	titleFontWeight: FontWeight = FontWeight.Bold,
	titleColor: Color = Color.Unspecified,
	subtitleStyle: TextStyle = MaterialTheme.typography.bodySmall,
	subtitleColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
	horizontalSpacing: Dp = 12.dp,
	verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
	titleBadge: (@Composable () -> Unit)? = null,
	subtitleContent: (@Composable () -> Unit)? = null
) {
	Row(
		modifier = modifier.fillMaxWidth(),
		verticalAlignment = verticalAlignment,
		horizontalArrangement = Arrangement.spacedBy(horizontalSpacing)
	) {
		if (leadingIcon != null) {
			leadingIcon()
		}
		Column(
			modifier = Modifier.weight(1f),
			verticalArrangement = Arrangement.spacedBy(2.dp)
		) {
			if (titleBadge != null) {
				Row(
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(8.dp)
				) {
					Text(
						text = title,
						style = titleStyle,
						fontWeight = titleFontWeight,
						color = titleColor,
						modifier = Modifier
							.weight(1f, fill = false)
							.semantics { heading() }
					)
					titleBadge()
				}
			} else {
				Text(
					text = title,
					style = titleStyle,
					fontWeight = titleFontWeight,
					color = titleColor,
					modifier = Modifier.semantics { heading() }
				)
			}
			if (subtitleContent != null) {
				subtitleContent()
			} else if (!subtitle.isNullOrBlank()) {
				Text(
					text = subtitle,
					style = subtitleStyle,
					color = subtitleColor
				)
			}
		}
		if (trailingAction != null) {
			trailingAction()
		}
	}
}

/**
 * Reusable Material 3 Expressive dialog title with built-in TalkBack heading semantics
 * ([Modifier.semantics] `heading()`) and an optional [stepIndicator] slot (e.g. onboarding wizards).
 */
@Composable
fun DialogTitle(
	text: String,
	modifier: Modifier = Modifier,
	style: TextStyle = MaterialTheme.typography.titleLarge,
	fontWeight: FontWeight = FontWeight.Bold,
	color: Color = Color.Unspecified,
	textAlign: TextAlign? = null,
	stepIndicator: (@Composable () -> Unit)? = null
) {
	if (stepIndicator != null) {
		Column(
			modifier = modifier.fillMaxWidth(),
			verticalArrangement = Arrangement.spacedBy(8.dp)
		) {
			stepIndicator()
			Text(
				text = text,
				style = style,
				fontWeight = fontWeight,
				color = color,
				textAlign = textAlign,
				modifier = Modifier.semantics { heading() }
			)
		}
	} else {
		Text(
			text = text,
			style = style,
			fontWeight = fontWeight,
			color = color,
			textAlign = textAlign,
			modifier = modifier.semantics { heading() }
		)
	}
}
