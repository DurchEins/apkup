package com.apkup.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.apkup.ui.theme.ApkUpTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val WATCH_EYE_BLINK_INTERVAL_MS = 120_000L

/**
 * Custom Variante-1 Watch icon (`eye + plus`) with two subtle opt-out micro-interactions:
 * 1) Periodic Combo 3+4 blink every 2 minutes: pupil glances briefly toward `+` and the eye contour performs a soft bouncy blink.
 * 2) Triggered on [watchAddedTick] increments: camera-focus iris pulse + `+` -> `✓` -> `+` confirmation morph.
 *
 * Automatically disables animations when [ApkUpTheme.isReducedMotion] or [ApkUpTheme.isAccessibleUi] is active.
 */
@Composable
fun WatchAddEyeIcon(
    tint: Color,
    accentTint: Color,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    enablePeriodicBlink: Boolean = true,
    watchAddedTick: Int = 0,
    previewConfirmProgress: Float? = null
) {
    val isReducedMotion = ApkUpTheme.isReducedMotion || ApkUpTheme.isAccessibleUi

    val eyeScaleY = remember { Animatable(1f) }
    val pupilPeekProgress = remember { Animatable(0f) }
    val irisScale = remember { Animatable(1f) }
    val focusHaloAlpha = remember { Animatable(0f) }
    val plusScale = remember { Animatable(1f) }
    val checkProgress = remember { Animatable(0f) }

    if (previewConfirmProgress == null) {
        LaunchedEffect(enablePeriodicBlink, isReducedMotion) {
            if (!enablePeriodicBlink || isReducedMotion) {
                eyeScaleY.snapTo(1f)
                pupilPeekProgress.snapTo(0f)
                return@LaunchedEffect
            }
            while (isActive) {
                delay(WATCH_EYE_BLINK_INTERVAL_MS)
                // Variante 3: subtle glance down-right toward the '+'
                pupilPeekProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing)
                )
                // Variante 4: bouncy M3 expressive squash-blink
                eyeScaleY.animateTo(
                    targetValue = 0.12f,
                    animationSpec = tween(durationMillis = 115, easing = FastOutSlowInEasing)
                )
                delay(40L)
                launch {
                    pupilPeekProgress.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
                    )
                }
                eyeScaleY.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
            }
        }

        LaunchedEffect(watchAddedTick, isReducedMotion) {
            if (watchAddedTick <= 0 || isReducedMotion) {
                irisScale.snapTo(1f)
                focusHaloAlpha.snapTo(0f)
                plusScale.snapTo(1f)
                checkProgress.snapTo(0f)
                return@LaunchedEffect
            }
            delay(220L)
            launch {
                focusHaloAlpha.animateTo(0.45f, animationSpec = tween(durationMillis = 160))
                focusHaloAlpha.animateTo(0f, animationSpec = tween(durationMillis = 360))
            }
            launch {
                irisScale.animateTo(1.38f, animationSpec = tween(durationMillis = 175, easing = FastOutSlowInEasing))
                irisScale.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMedium
                    )
                )
            }
            plusScale.animateTo(0f, animationSpec = tween(durationMillis = 100, easing = FastOutSlowInEasing))
            checkProgress.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            )
            delay(580L)
            checkProgress.animateTo(0f, animationSpec = tween(durationMillis = 130, easing = FastOutSlowInEasing))
            plusScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            )
        }
    }

    val effEyeScaleY = if (previewConfirmProgress != null) 1f else eyeScaleY.value
    val effPeek = if (previewConfirmProgress != null) 0f else pupilPeekProgress.value
    val effIrisScale = previewConfirmProgress?.let { 1f + 0.36f * it } ?: irisScale.value
    val effHaloAlpha = previewConfirmProgress?.let { 0.42f * it } ?: focusHaloAlpha.value
    val effPlusScale = if (previewConfirmProgress != null) 0f else plusScale.value
    val effCheckProgress = previewConfirmProgress?.coerceIn(0f, 1f) ?: checkProgress.value

    val eyePath = remember {
        Path().apply {
            moveTo(2f, 12f)
            cubicTo(4.2f, 7.8f, 7.8f, 5.5f, 12f, 5.5f)
            cubicTo(16.2f, 5.5f, 19.8f, 7.8f, 22f, 12f)
            cubicTo(20.9f, 14.1f, 19.3f, 15.8f, 17.4f, 16.9f)
            moveTo(2f, 12f)
            cubicTo(3.8f, 15.4f, 6.7f, 17.6f, 10.2f, 18.3f)
        }
    }
    val checkPath = remember { Path() }

    val semModifier = if (contentDescription != null) {
        modifier.semantics { this.contentDescription = contentDescription }
    } else {
        modifier
    }

    Canvas(modifier = semModifier) {
        val sx = size.width / 24f
        val sy = size.height / 24f
        scale(scaleX = sx, scaleY = sy, pivot = Offset.Zero) {
            val irisColor = lerp(tint, accentTint, (effIrisScale - 1f).coerceIn(0f, 0.38f) / 0.38f)
            val eyeStroke = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round)

            // Eye contour + iris squash vertically around (12, 12) when blinking
            scale(scaleX = 1f, scaleY = effEyeScaleY, pivot = Offset(12f, 12f)) {
                drawPath(
                    path = eyePath,
                    color = tint,
                    style = eyeStroke
                )
                val pupilCenter = Offset(12f + 1.2f * effPeek, 12f + 0.9f * effPeek)
                if (effHaloAlpha > 0.01f) {
                    drawCircle(
                        color = accentTint.copy(alpha = effHaloAlpha * 0.45f),
                        radius = 4.6f * effIrisScale,
                        center = pupilCenter
                    )
                }
                drawCircle(
                    color = irisColor,
                    radius = 3f * effIrisScale,
                    center = pupilCenter,
                    style = Stroke(width = 2f)
                )
            }

            // Bottom-right '+' (stays completely steady during periodic blink; morphs to '✓' on add)
            if (effPlusScale > 0.02f) {
                scale(scaleX = effPlusScale, scaleY = effPlusScale, pivot = Offset(18f, 18f)) {
                    drawLine(
                        color = tint,
                        start = Offset(18f, 14.5f),
                        end = Offset(18f, 21.5f),
                        strokeWidth = 2.2f,
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = tint,
                        start = Offset(14.5f, 18f),
                        end = Offset(21.5f, 18f),
                        strokeWidth = 2.2f,
                        cap = StrokeCap.Round
                    )
                }
            }

            if (effCheckProgress > 0.02f) {
                scale(scaleX = effCheckProgress, scaleY = effCheckProgress, pivot = Offset(18f, 18f)) {
                    checkPath.reset()
                    checkPath.moveTo(15.0f, 18.2f)
                    checkPath.lineTo(17.1f, 20.4f)
                    checkPath.lineTo(21.4f, 15.6f)
                    drawPath(
                        path = checkPath,
                        color = accentTint,
                        style = Stroke(width = 2.3f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }
            }
        }
    }
}
