package com.apkup.ui.component

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp
import com.apkup.ui.theme.ApkUpTheme
import kotlin.math.PI
import kotlin.math.sin

private const val SIDE_NOTE_CYCLE_MS = 4_800
private val BUG_LEG_Y_FACTORS = floatArrayOf(-0.55f, 0f, 0.55f)

private class ChangelogDoorIconDrawCache(
    val strokeW: Float,
    val baseStroke: Stroke,
    val smileStroke: Stroke,
    val cupStroke: Stroke,
    val handleStroke: Stroke,
    val steamStroke: Stroke,
    val smilePath: Path,
    val handlePath: Path,
    val steamPath: Path
)

/**
 * Compact 20dp transparent DE-1 side-note icon shown beside the changelog's closing "Kleine Randnotiz" entry:
 * - Front (`0.00..0.44`): a small bug hops out through a door.
 * - Flip (`0.38..0.52` & `0.90..1.00`): 180-degree horizontal flip.
 * - Back (`0.44..0.96`): a friendly winking smiley greets the user with strictly 1 coffee cup.
 *
 * Renders directly without a background box so the note stays subtle and compact.
 */
@Composable
fun ChangelogCoffeeDoorFlipIcon(
    modifier: Modifier = Modifier,
    previewPhase: Float? = null
) {
    val isReducedMotion = ApkUpTheme.isReducedMotion || ApkUpTheme.isAccessibleUi
    val animatedPhaseState: State<Float>? = if (previewPhase == null && !isReducedMotion) {
        val transition = rememberInfiniteTransition(label = "ChangelogCoffeeDoorFlip")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = SIDE_NOTE_CYCLE_MS, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "SideNoteCyclePhase"
        )
    } else {
        null
    }

    val accentColor = MaterialTheme.colorScheme.primary
    val bugColor = MaterialTheme.colorScheme.error
    val cupFill = MaterialTheme.colorScheme.surfaceContainerLow

    Box(
        modifier = modifier
            .size(20.dp)
            .drawWithCache {
                val w = size.width
                val h = size.height
                val strokeW = (w * 0.055f).coerceAtLeast(1.1f)
                val faceCx = w * 0.34f
                val faceCy = h * 0.52f
                val faceR = w * 0.26f
                val cupLeft = w * 0.67f
                val cupTop = h * 0.44f
                val cupW = w * 0.22f
                val cupH = h * 0.28f

                val drawCache = ChangelogDoorIconDrawCache(
                    strokeW = strokeW,
                    baseStroke = Stroke(width = strokeW),
                    smileStroke = Stroke(width = strokeW * 0.9f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    cupStroke = Stroke(width = strokeW * 0.95f),
                    handleStroke = Stroke(width = strokeW * 0.85f, cap = StrokeCap.Round),
                    steamStroke = Stroke(width = strokeW * 0.75f, cap = StrokeCap.Round),
                    smilePath = Path().apply {
                        moveTo(faceCx - faceR * 0.38f, faceCy + faceR * 0.24f)
                        quadraticTo(
                            faceCx,
                            faceCy + faceR * 0.58f,
                            faceCx + faceR * 0.38f,
                            faceCy + faceR * 0.24f
                        )
                    },
                    handlePath = Path().apply {
                        moveTo(cupLeft + cupW, cupTop + cupH * 0.24f)
                        cubicTo(
                            cupLeft + cupW + w * 0.09f,
                            cupTop + cupH * 0.24f,
                            cupLeft + cupW + w * 0.09f,
                            cupTop + cupH * 0.72f,
                            cupLeft + cupW,
                            cupTop + cupH * 0.72f
                        )
                    },
                    steamPath = Path().apply {
                        val sx = cupLeft + cupW * 0.5f
                        moveTo(sx, cupTop - h * 0.06f)
                        quadraticTo(sx + w * 0.045f, cupTop - h * 0.13f, sx, cupTop - h * 0.20f)
                    }
                )

                onDrawBehind {
                    val phase = when {
                        previewPhase != null -> previewPhase.coerceIn(0f, 1f)
                        isReducedMotion -> 0.78f
                        else -> animatedPhaseState?.value ?: 0.78f
                    }
                    val showFront = phase < 0.44f || phase >= 0.96f
                    val flipScaleX = when {
                        phase in 0.38f..0.44f -> ((0.44f - phase) / 0.06f).coerceIn(0.02f, 1f)
                        phase in 0.44f..0.52f -> ((phase - 0.44f) / 0.08f).coerceIn(0.02f, 1f)
                        phase in 0.90f..0.96f -> ((0.96f - phase) / 0.06f).coerceIn(0.02f, 1f)
                        phase >= 0.96f -> ((phase - 0.96f) / 0.04f).coerceIn(0.02f, 1f)
                        else -> 1f
                    }

                    withTransform({
                        scale(scaleX = flipScaleX, scaleY = 1f, pivot = center)
                    }) {
                        if (showFront) {
                            drawBugExitingDoorFrame(
                                phase = if (phase >= 0.96f) 0f else phase,
                                doorAccent = accentColor,
                                bugColor = bugColor,
                                cache = drawCache
                            )
                        } else {
                            drawWinkingSmileyWithOneCupFrame(
                                phase = phase,
                                accent = accentColor,
                                cupFill = cupFill,
                                cache = drawCache
                            )
                        }
                    }
                }
            }
    )
}

private fun DrawScope.drawBugExitingDoorFrame(
    phase: Float,
    doorAccent: Color,
    bugColor: Color,
    cache: ChangelogDoorIconDrawCache
) {
    val w = size.width
    val h = size.height
    val strokeW = cache.strokeW

    // Small door on the right
    val doorLeft = w * 0.62f
    val doorTop = h * 0.18f
    val doorW = w * 0.28f
    val doorH = h * 0.64f
    drawRoundRect(
        color = doorAccent.copy(alpha = 0.16f),
        topLeft = Offset(doorLeft, doorTop),
        size = Size(doorW, doorH),
        cornerRadius = CornerRadius(w * 0.05f, w * 0.05f)
    )
    drawRoundRect(
        color = doorAccent,
        topLeft = Offset(doorLeft, doorTop),
        size = Size(doorW, doorH),
        cornerRadius = CornerRadius(w * 0.05f, w * 0.05f),
        style = cache.baseStroke
    )
    // Door knob
    drawCircle(
        color = doorAccent,
        radius = w * 0.025f,
        center = Offset(doorLeft + doorW * 0.25f, doorTop + doorH * 0.54f)
    )

    // Bug hopping toward the door between 0.10..0.40
    val hopT = ((phase - 0.08f) / 0.30f).coerceIn(0f, 1f)
    val bugAlpha = if (hopT < 0.72f) 1f else ((1f - hopT) / 0.28f).coerceIn(0f, 1f)
    if (bugAlpha > 0.02f) {
        val bx = w * (0.28f + hopT * 0.38f)
        val by = h * (0.58f - sin(hopT * PI).toFloat() * 0.16f)
        val bugRadiusX = w * 0.11f
        val bugRadiusY = h * 0.14f

        // Bug body + head + legs
        drawOval(
            color = bugColor.copy(alpha = 0.18f * bugAlpha),
            topLeft = Offset(bx - bugRadiusX, by - bugRadiusY),
            size = Size(bugRadiusX * 2f, bugRadiusY * 2f)
        )
        drawOval(
            color = bugColor.copy(alpha = bugAlpha),
            topLeft = Offset(bx - bugRadiusX, by - bugRadiusY),
            size = Size(bugRadiusX * 2f, bugRadiusY * 2f),
            style = cache.baseStroke
        )
        drawCircle(
            color = bugColor.copy(alpha = bugAlpha),
            radius = w * 0.055f,
            center = Offset(bx, by - bugRadiusY - w * 0.03f)
        )
        val legColor = bugColor.copy(alpha = bugAlpha)
        for (yFactor in BUG_LEG_Y_FACTORS) {
            val ly = by + bugRadiusY * yFactor
            drawLine(
                color = legColor,
                start = Offset(bx - bugRadiusX, ly),
                end = Offset(bx - bugRadiusX - w * 0.07f, ly + yFactor * w * 0.04f),
                strokeWidth = strokeW * 0.85f,
                cap = StrokeCap.Round
            )
            drawLine(
                color = legColor,
                start = Offset(bx + bugRadiusX, ly),
                end = Offset(bx + bugRadiusX + w * 0.07f, ly + yFactor * w * 0.04f),
                strokeWidth = strokeW * 0.85f,
                cap = StrokeCap.Round
            )
        }
    }
}

private fun DrawScope.drawWinkingSmileyWithOneCupFrame(
    phase: Float,
    accent: Color,
    cupFill: Color,
    cache: ChangelogDoorIconDrawCache
) {
    val w = size.width
    val h = size.height

    // Left: Friendly smiley
    val faceCx = w * 0.34f
    val faceCy = h * 0.52f
    val faceR = w * 0.26f
    drawCircle(
        color = accent.copy(alpha = 0.15f),
        radius = faceR,
        center = Offset(faceCx, faceCy)
    )
    drawCircle(
        color = accent,
        radius = faceR,
        center = Offset(faceCx, faceCy),
        style = cache.baseStroke
    )
    // Left eye
    val eyeR = w * 0.036f
    drawCircle(
        color = accent,
        radius = eyeR,
        center = Offset(faceCx - faceR * 0.34f, faceCy - faceR * 0.18f)
    )
    // Right eye winks around 0.62..0.74
    val winkProgress = when {
        phase in 0.62f..0.68f -> ((phase - 0.62f) / 0.06f).coerceIn(0f, 1f)
        phase in 0.68f..0.74f -> ((0.74f - phase) / 0.06f).coerceIn(0f, 1f)
        else -> 0f
    }
    val rightEyeScaleY = (1f - 0.86f * winkProgress).coerceIn(0.14f, 1f)
    drawOval(
        color = accent,
        topLeft = Offset(faceCx + faceR * 0.34f - eyeR, faceCy - faceR * 0.18f - eyeR * rightEyeScaleY),
        size = Size(eyeR * 2f, eyeR * 2f * rightEyeScaleY)
    )
    // Warm smile
    drawPath(
        path = cache.smilePath,
        color = accent,
        style = cache.smileStroke
    )

    // Right: Strictly ONE coffee cup + gentle steam
    val cupLeft = w * 0.67f
    val cupTop = h * 0.44f
    val cupW = w * 0.22f
    val cupH = h * 0.28f
    drawRoundRect(
        color = cupFill,
        topLeft = Offset(cupLeft, cupTop),
        size = Size(cupW, cupH),
        cornerRadius = CornerRadius(w * 0.045f, w * 0.045f)
    )
    drawRoundRect(
        color = accent,
        topLeft = Offset(cupLeft, cupTop),
        size = Size(cupW, cupH),
        cornerRadius = CornerRadius(w * 0.045f, w * 0.045f),
        style = cache.cupStroke
    )
    // Cup handle
    drawPath(
        path = cache.handlePath,
        color = accent,
        style = cache.handleStroke
    )
    // Tiny steam line
    val steamAlpha = 0.55f + 0.35f * sin((phase * 2f * PI).toFloat())
    drawPath(
        path = cache.steamPath,
        color = accent.copy(alpha = steamAlpha.coerceIn(0.3f, 0.95f)),
        style = cache.steamStroke
    )
}
