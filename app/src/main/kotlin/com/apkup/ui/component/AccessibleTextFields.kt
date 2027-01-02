package com.apkup.ui.component

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.apkup.R
import com.apkup.ui.theme.ApkUpTheme

enum class ApkUpSearchFieldVariant {
    Outlined,
    DockedPill
}

@Composable
fun ApkUpValidatedOutlinedTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    errorMessage: String? = null,
    placeholder: String? = null,
    supportingText: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    singleLine: Boolean = true,
    enabled: Boolean = true,
    shape: Shape = OutlinedTextFieldDefaults.shape,
    colors: TextFieldColors = OutlinedTextFieldDefaults.colors(),
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default
) {
    val hasError = !errorMessage.isNullOrBlank()
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .heightIn(min = 56.dp)
            .semanticsError(errorMessage),
        enabled = enabled,
        label = { Text(text = label) },
        placeholder = placeholder?.let { hint -> { Text(text = hint) } },
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        isError = hasError,
        supportingText = if (hasError) {
            {
                Text(
                    text = errorMessage,
                    modifier = Modifier.semantics {
                        liveRegion = LiveRegionMode.Polite
                    }
                )
            }
        } else {
            supportingText
        },
        singleLine = singleLine,
        shape = shape,
        colors = colors,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions
    )
}

@Composable
fun ApkUpSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    onClear: () -> Unit = { onQueryChange("") },
    variant: ApkUpSearchFieldVariant = ApkUpSearchFieldVariant.Outlined,
    placeholder: String? = null,
    shape: Shape? = null,
    containerColor: Color? = null,
    clearFocusOnClear: Boolean = variant == ApkUpSearchFieldVariant.DockedPill,
    onSearch: (() -> Unit)? = null,
    resultsAnnouncement: String? = null
) {
    val focusManager = LocalFocusManager.current
    val resolvedOnSearch = {
        if (onSearch != null) {
            onSearch()
        } else {
            focusManager.clearFocus()
        }
    }
    val trailingClearIcon: (@Composable () -> Unit)? = if (query.isNotEmpty()) {
        {
            IconButton(
                onClick = {
                    onClear()
                    if (clearFocusOnClear) {
                        focusManager.clearFocus()
                    }
                },
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Clear,
                    contentDescription = stringResource(R.string.a11y_clear_search),
                    tint = if (variant == ApkUpSearchFieldVariant.DockedPill) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        LocalContentColor.current
                    }
                )
            }
        }
    } else {
        null
    }

    val renderSearchInput: @Composable (Modifier) -> Unit = { fieldModifier ->
        when (variant) {
            ApkUpSearchFieldVariant.Outlined -> {
                val resolvedShape = shape ?: MaterialTheme.shapes.medium
                val colors = if (containerColor != null) {
                    OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = containerColor,
                        unfocusedContainerColor = containerColor
                    )
                } else {
                    OutlinedTextFieldDefaults.colors()
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    modifier = fieldModifier.heightIn(min = 56.dp),
                    label = {
                        Text(
                            text = label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    placeholder = placeholder?.let { hint ->
                        {
                            Text(
                                text = hint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = null
                        )
                    },
                    trailingIcon = trailingClearIcon,
                    singleLine = true,
                    shape = resolvedShape,
                    colors = colors,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { resolvedOnSearch() })
                )
            }

            ApkUpSearchFieldVariant.DockedPill -> {
                val pillShape = shape ?: RoundedCornerShape(28.dp)
                val resolvedContainerColor = containerColor ?: MaterialTheme.colorScheme.surfaceContainerLow
                val accessibleBorder = if (ApkUpTheme.isAccessibleUi || ApkUpTheme.isHighContrast) {
                    Modifier.border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outline,
                        shape = pillShape
                    )
                } else {
                    Modifier
                }
                TextField(
                    value = query,
                    onValueChange = onQueryChange,
                    modifier = fieldModifier
                        .heightIn(min = 56.dp)
                        .clip(pillShape)
                        .then(accessibleBorder),
                    label = {
                        Text(
                            text = label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    placeholder = placeholder?.let { hint ->
                        {
                            Text(
                                text = hint,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    },
                    trailingIcon = trailingClearIcon,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { resolvedOnSearch() }),
                    shape = pillShape,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = resolvedContainerColor,
                        unfocusedContainerColor = resolvedContainerColor,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent
                    )
                )
            }
        }
    }

    if (resultsAnnouncement != null) {
        Box(modifier = modifier) {
            renderSearchInput(Modifier.fillMaxWidth())
            DebouncedStatusAnnouncementRegion(announcement = resultsAnnouncement)
        }
    } else {
        renderSearchInput(modifier)
    }
}
