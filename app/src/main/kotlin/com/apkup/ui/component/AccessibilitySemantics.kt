package com.apkup.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import com.apkup.R

/**
 * Marks a collapsible header or trigger as a [Role.Button] and announces its localized
 * expanded/collapsed state (with optional warning state when collapsed).
 */
@Composable
fun Modifier.expandableTriggerSemantics(
    expanded: Boolean,
    hasWarningWhenCollapsed: Boolean = false,
    mergeDescendants: Boolean = true,
    onClickLabel: String? = null,
    onClick: () -> Unit
): Modifier {
    val stateLabel = stringResource(
        when {
            expanded -> R.string.a11y_state_expanded
            hasWarningWhenCollapsed -> R.string.a11y_state_collapsed_with_warning
            else -> R.string.a11y_state_collapsed
        }
    )
    return this
        .clickable(
            role = Role.Button,
            onClickLabel = onClickLabel,
            onClick = onClick
        )
        .semantics(mergeDescendants = mergeDescendants) {
            stateDescription = stateLabel
        }
}

/**
 * Attaches localized expanded/collapsed [stateDescription] without registering a click handler
 * (for composables that already handle clicks via `Surface(onClick)` or `IconButton`).
 */
@Composable
fun Modifier.expandableStateSemantics(
    expanded: Boolean,
    hasWarningWhenCollapsed: Boolean = false,
    mergeDescendants: Boolean = false
): Modifier {
    val stateLabel = stringResource(
        when {
            expanded -> R.string.a11y_state_expanded
            hasWarningWhenCollapsed -> R.string.a11y_state_collapsed_with_warning
            else -> R.string.a11y_state_collapsed
        }
    )
    return semantics(mergeDescendants = mergeDescendants) {
        stateDescription = stateLabel
    }
}

/**
 * Applies tri-state checkbox semantics ([Role.Checkbox] + [ToggleableState]) for grouped
 * filter rows such as multi-source filter headers.
 */
fun Modifier.triStateFilterGroup(
    state: ToggleableState,
    enabled: Boolean = true,
    onClick: () -> Unit
): Modifier = triStateToggleable(
    state = state,
    enabled = enabled,
    role = Role.Checkbox,
    onClick = onClick
)

/**
 * Exposes selection state for dropdown or popup menu items.
 */
fun Modifier.selectableMenuItemSemantics(isSelected: Boolean): Modifier =
    semantics { selected = isSelected }

/**
 * Consumes pointer taps without adding an unlabelled clickable node to the accessibility tree
 * (used for wide-screen dialog scrim/content tap isolation).
 */
fun Modifier.consumeTapsWithoutSemantics(onTap: () -> Unit = {}): Modifier =
    pointerInput(onTap) {
        detectTapGestures(onTap = { onTap() })
    }
