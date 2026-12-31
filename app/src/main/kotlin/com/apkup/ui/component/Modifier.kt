package com.apkup.ui.component

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Indication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import com.apkup.ui.theme.ApkUpTheme
import com.apkup.ui.theme.statusBarColor

/**
 * Attaches an accessibility [paneTitle] to this composable so TalkBack and other
 * accessibility services automatically announce screen, dialog, or bottom-sheet
 * transitions (WCAG 2.4.2).
 */
fun Modifier.apkUpPaneTitle(title: String): Modifier {
    val normalized = title.trim()
    require(normalized.isNotEmpty()) { "apkUpPaneTitle requires a non-blank title" }
    return semantics { paneTitle = normalized }
}

fun Modifier.semanticsError(errorMessage: String?): Modifier =
    if (errorMessage.isNullOrBlank()) {
        this
    } else {
        semantics { error(errorMessage) }
    }

/**
 * Convenience wrapper around [Modifier.clickable] that always exposes [Role.Button] to
 * TalkBack and Switch Access (WCAG 2.2 SC 4.1.2).
 */
fun Modifier.clickableButton(
    enabled: Boolean = true,
    onClickLabel: String? = null,
    onClick: () -> Unit
): Modifier = clickable(
    enabled = enabled,
    onClickLabel = onClickLabel,
    role = Role.Button,
    onClick = onClick
)

fun Modifier.clickableButton(
    interactionSource: MutableInteractionSource?,
    indication: Indication?,
    enabled: Boolean = true,
    onClickLabel: String? = null,
    onClick: () -> Unit
): Modifier = clickable(
    interactionSource = interactionSource,
    indication = indication,
    enabled = enabled,
    onClickLabel = onClickLabel,
    role = Role.Button,
    onClick = onClick
)


fun Modifier.shimmering(enabled: Boolean): Modifier = composed {
    if (!enabled) return@composed Modifier
    val color = MaterialTheme.colorScheme.statusBarColor()
    if (ApkUpTheme.isReducedMotion) {
        return@composed drawBehind {
            drawRect(color = color.copy(alpha = 0.65f))
        }
    }
    val transition = rememberInfiniteTransition("shimmering")
    val progressState = transition.animateFloat(
        label = "shimmering",
        initialValue = -2f,
        targetValue = 2f,
        animationSpec = infiniteRepeatable(animation = tween(1000))
    )
    val shimmerColors = listOf(
        color.copy(alpha = 0.9f),
        color.copy(alpha = 0.3f),
        color.copy(alpha = 0.9f)
    )
    drawBehind {
        val startOffsetX = progressState.value * size.width
        drawRect(
            brush = Brush.linearGradient(
                colors = shimmerColors,
                start = Offset(startOffsetX, 0f),
                end = Offset(startOffsetX + size.width, size.height)
            )
        )
    }
}
