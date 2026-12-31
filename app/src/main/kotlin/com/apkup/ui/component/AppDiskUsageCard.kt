package com.apkup.ui.component

import android.text.format.Formatter
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.apkup.R
import com.apkup.ui.theme.ApkUpTheme
import com.apkup.util.AppDiskUsage

@Composable
fun DiskUsageSizePill(
    diskUsage: AppDiskUsage?,
    isLoading: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isReducedMotion = ApkUpTheme.isReducedMotion
    val formattedSize = remember(diskUsage) {
        diskUsage?.let { Formatter.formatFileSize(context, it.totalBytes) }
    }
    val label = when {
        diskUsage == null && isLoading -> "…"
        diskUsage == null -> return
        diskUsage.isFullStats -> formattedSize.orEmpty()
        else -> stringResource(R.string.apps_disk_size_apk_prefix, formattedSize.orEmpty())
    }
    val containerColor = if (diskUsage?.isFullStats == true) {
        MaterialTheme.colorScheme.tertiaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val contentColor = if (diskUsage?.isFullStats == true) {
        MaterialTheme.colorScheme.onTertiaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        shape = RoundedCornerShape(6.dp),
        color = containerColor,
        modifier = modifier
    ) {
        AnimatedContent(
            targetState = label,
            transitionSpec = {
                if (isReducedMotion) {
                    EnterTransition.None togetherWith ExitTransition.None
                } else {
                    fadeIn(spring(stiffness = Spring.StiffnessMediumLow)) togetherWith fadeOut()
                }
            },
            label = "DiskUsageSizePillText"
        ) { targetLabel ->
            Text(
                text = targetLabel,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum"
                ),
                color = contentColor,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun DiskUsageInlineBanner(
    showRestrictedSettingsHelp: Boolean,
    onGrantUsageAccess: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isReducedMotion = ApkUpTheme.isReducedMotion
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.fillMaxWidth()
    ) {
        AnimatedContent(
            targetState = showRestrictedSettingsHelp,
            transitionSpec = {
                if (isReducedMotion) {
                    EnterTransition.None togetherWith ExitTransition.None
                } else {
                    fadeIn(spring(stiffness = Spring.StiffnessMediumLow)) togetherWith fadeOut()
                }
            },
            label = "DiskUsageInlineBannerMode"
        ) { restrictedMode ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, top = 10.dp, end = 6.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = if (restrictedMode) Icons.Rounded.Info else Icons.Rounded.Storage,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(top = 4.dp)
                            .size(20.dp)
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = stringResource(
                                if (restrictedMode) R.string.apps_disk_usage_restricted_title
                                else R.string.apps_disk_usage_banner_title
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(
                                if (restrictedMode) R.string.apps_disk_usage_restricted_body
                                else R.string.apps_disk_usage_banner_body
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.action_dismiss),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(end = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (restrictedMode) {
                        FilledTonalButton(
                            onClick = onOpenAppInfo,
                            shape = CircleShape,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.apps_disk_usage_open_app_info),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        TextButton(
                            onClick = onGrantUsageAccess,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.apps_disk_usage_banner_action),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else {
                        FilledTonalButton(
                            onClick = onGrantUsageAccess,
                            shape = CircleShape,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.apps_disk_usage_banner_action),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun RestrictedSettingsHelperCard(
    onOpenAppInfo: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .size(18.dp)
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.apps_disk_usage_restricted_title),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.apps_disk_usage_restricted_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            FilledTonalButton(
                onClick = onOpenAppInfo,
                shape = CircleShape,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(
                    text = stringResource(R.string.apps_disk_usage_open_app_info),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun AppDiskUsageCard(
    diskUsage: AppDiskUsage?,
    isLoading: Boolean,
    showRestrictedSettingsHelp: Boolean,
    onGrantUsageAccess: () -> Unit,
    onOpenAppInfo: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isReducedMotion = ApkUpTheme.isReducedMotion

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Storage,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = stringResource(R.string.apps_disk_usage_card_title),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                val totalLabel = when {
                    diskUsage != null && diskUsage.isFullStats ->
                        Formatter.formatFileSize(context, diskUsage.totalBytes)
                    diskUsage != null ->
                        stringResource(
                            R.string.apps_disk_size_apk_prefix,
                            Formatter.formatFileSize(context, diskUsage.totalBytes)
                        )
                    isLoading -> "…"
                    else -> "—"
                }
                Text(
                    text = totalLabel,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            if (diskUsage != null && diskUsage.isFullStats) {
                val total = diskUsage.totalBytes.coerceAtLeast(1L).toFloat()
                val targetAppFrac = (diskUsage.appBytes / total).coerceIn(0f, 1f)
                val targetDataFrac = (diskUsage.userDataBytes / total).coerceIn(0f, 1f)
                val targetCacheFrac = (diskUsage.cacheBytes / total).coerceIn(0f, 1f)

                val segmentSpec = if (isReducedMotion) {
                    snap<Float>()
                } else {
                    spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                }
                val appFrac by animateFloatAsState(
                    targetValue = targetAppFrac,
                    animationSpec = segmentSpec,
                    label = "DiskUsageAppSegment"
                )
                val dataFrac by animateFloatAsState(
                    targetValue = targetDataFrac,
                    animationSpec = segmentSpec,
                    label = "DiskUsageDataSegment"
                )
                val cacheFrac by animateFloatAsState(
                    targetValue = targetCacheFrac,
                    animationSpec = segmentSpec,
                    label = "DiskUsageCacheSegment"
                )

                val totalStr = Formatter.formatFileSize(context, diskUsage.totalBytes)
                val appStr = Formatter.formatFileSize(context, diskUsage.appBytes)
                val dataStr = Formatter.formatFileSize(context, diskUsage.userDataBytes)
                val cacheStr = Formatter.formatFileSize(context, diskUsage.cacheBytes)
                val barA11ySummary = stringResource(
                    R.string.apps_disk_usage_a11y_summary,
                    totalStr,
                    appStr,
                    dataStr,
                    cacheStr
                )

                val appColor = MaterialTheme.colorScheme.primary
                val dataColor = MaterialTheme.colorScheme.tertiary
                val cacheColor = MaterialTheme.colorScheme.secondary

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .semantics { contentDescription = barA11ySummary },
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    if (appFrac > 0.005f) {
                        Box(
                            modifier = Modifier
                                .weight(appFrac)
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .background(appColor)
                        )
                    }
                    if (dataFrac > 0.005f) {
                        Box(
                            modifier = Modifier
                                .weight(dataFrac)
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .background(dataColor)
                        )
                    }
                    if (cacheFrac > 0.005f) {
                        Box(
                            modifier = Modifier
                                .weight(cacheFrac)
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .background(cacheColor)
                        )
                    }
                }

                if (ApkUpTheme.isLargeFontScale || ApkUpTheme.isAccessibleUi) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DiskUsageLegendItem(
                            color = appColor,
                            label = stringResource(R.string.apps_disk_usage_segment_app),
                            value = appStr,
                            modifier = Modifier.fillMaxWidth()
                        )
                        DiskUsageLegendItem(
                            color = dataColor,
                            label = stringResource(R.string.apps_disk_usage_segment_data),
                            value = dataStr,
                            modifier = Modifier.fillMaxWidth()
                        )
                        DiskUsageLegendItem(
                            color = cacheColor,
                            label = stringResource(R.string.apps_disk_usage_segment_cache),
                            value = cacheStr,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DiskUsageLegendItem(
                            color = appColor,
                            label = stringResource(R.string.apps_disk_usage_segment_app),
                            value = appStr,
                            modifier = Modifier.weight(1f)
                        )
                        DiskUsageLegendItem(
                            color = dataColor,
                            label = stringResource(R.string.apps_disk_usage_segment_data),
                            value = dataStr,
                            modifier = Modifier.weight(1f)
                        )
                        DiskUsageLegendItem(
                            color = cacheColor,
                            label = stringResource(R.string.apps_disk_usage_segment_cache),
                            value = cacheStr,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            } else if (diskUsage != null) {
                Text(
                    text = stringResource(R.string.apps_disk_usage_card_fallback_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FilledTonalButton(
                    onClick = onGrantUsageAccess,
                    shape = CircleShape,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(
                        text = stringResource(R.string.apps_disk_usage_banner_action),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                AnimatedVisibility(
                    visible = showRestrictedSettingsHelp,
                    enter = if (isReducedMotion) EnterTransition.None else expandVertically(spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
                    exit = if (isReducedMotion) ExitTransition.None else shrinkVertically(spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
                ) {
                    RestrictedSettingsHelperCard(onOpenAppInfo = onOpenAppInfo)
                }
            }
        }
    }
}

@Composable
private fun DiskUsageLegendItem(
    color: Color,
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum"
            ),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
