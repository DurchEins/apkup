package com.apkup.ui.component

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowDropUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.apkup.ui.component.rememberExpandedModalSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.apkup.BuildConfig
import com.apkup.R
import com.apkup.ui.theme.ApkUpTheme
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.Locale

enum class ChangelogBadgeType {
    MAJOR,
    FEATURE,
    PATCH
}

data class ChangelogBanner(
    val title: String,
    val badgeText: String = ""
)

data class ChangelogEntry(
    val icon: String,
    val title: String,
    val description: String,
    val sectionTitle: String? = null
)

data class ChangelogRelease(
    val date: String,
    val version: String,
    val badgeLabel: String,
    val badgeType: ChangelogBadgeType,
    val banner: ChangelogBanner? = null,
    val entries: List<ChangelogEntry> = emptyList()
)

data class ChangelogMonthSection(
    val monthTitle: String,
    val releases: List<ChangelogRelease> = emptyList()
)

data class ChangelogDocument(
    val patchTitle: String? = null,
    val patchEntries: List<ChangelogEntry> = emptyList(),
    val featureTitle: String? = null,
    val featureEntries: List<ChangelogEntry> = emptyList(),
    val monthSections: List<ChangelogMonthSection> = emptyList()
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChangelogBottomSheet(
    onDismiss: () -> Unit,
    onOpenSupport: (() -> Unit)? = null
) {
    val openCustomTab = rememberCustomTabOpener()
    val handleChangelogLink: (String) -> Unit = { target ->
        when {
            target == "apkup://support" -> {
                onDismiss()
                onOpenSupport?.invoke()
            }
            com.apkup.util.isSafeHttpsUrl(target) -> openCustomTab(target)
        }
    }
    val sheetState = rememberExpandedModalSheetState()
    val context = LocalContext.current
    val fallbackTitle = stringResource(R.string.changelog_title)
    val fallbackSubtitle = stringResource(R.string.changelog_menu_subtitle)
    val loadedDoc by produceState<ChangelogDocument?>(
        initialValue = null,
        context,
        fallbackTitle,
        fallbackSubtitle
    ) {
        value = withContext(Dispatchers.IO) {
            val rawContent = loadChangelogContent(context)
            val parsed = parseChangelogDocument(rawContent)
            if (parsed.monthSections.isEmpty() && parsed.patchEntries.isEmpty() && parsed.featureEntries.isEmpty()) {
                val isGerman = Locale.getDefault().language.lowercase(Locale.ROOT) == "de"
                val defaultType = resolveBadgeType(BuildConfig.VERSION_NAME)
                val fallbackEntry = ChangelogEntry(
                    icon = "•",
                    title = fallbackTitle,
                    description = fallbackSubtitle
                )
                ChangelogDocument(
                    featureEntries = listOf(fallbackEntry),
                    monthSections = listOf(
                        ChangelogMonthSection(
                            monthTitle = if (isGerman) "Aktuell" else "Current",
                            releases = listOf(
                                ChangelogRelease(
                                    date = "",
                                    version = BuildConfig.VERSION_NAME,
                                    badgeLabel = defaultBadgeLabel(defaultType, isGerman),
                                    badgeType = defaultType,
                                    entries = listOf(fallbackEntry)
                                )
                            )
                        )
                    )
                )
            } else {
                parsed
            }
        }
    }
    val changelogDoc = loadedDoc ?: ChangelogDocument()

    val expandedMonths = remember(changelogDoc.monthSections.size) {
        mutableStateMapOf<Int, Boolean>().apply {
            changelogDoc.monthSections.indices.forEach { index ->
                put(index, index == 0)
            }
        }
    }

    val isAccessibleUi = ApkUpTheme.isAccessibleUi
    ApkUpModalBottomSheet(
        onDismissRequest = onDismiss,
        paneTitle = stringResource(R.string.changelog_title),
        sheetState = sheetState,
        dragHandle = if (isAccessibleUi) null else { { androidx.compose.material3.BottomSheetDefaults.DragHandle() } },
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 4.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 24.dp, top = if (isAccessibleUi) 18.dp else 0.dp)
                .navigationBarsPadding()
        ) {
            // Top Header (Google "What's new" style with App Icon, Title & Close X button)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_changelog),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(22.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.changelog_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() }
                    )
                }

                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.changelog_button_dismiss),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            )

            // Scrollable Month Accordion List
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
            ) {
                changelogDoc.monthSections.forEachIndexed { monthIndex, section ->
                    val isExpanded = expandedMonths[monthIndex] ?: (monthIndex == 0)
                    ChangelogMonthAccordion(
                        section = section,
                        isLatestMonth = monthIndex == 0,
                        isExpanded = isExpanded,
                        onToggle = {
                            expandedMonths[monthIndex] = !isExpanded
                        },
                        onLinkClick = handleChangelogLink
                    )
                    if (monthIndex < changelogDoc.monthSections.lastIndex) {
                        HorizontalDivider(
                            thickness = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // Bottom Dismiss Button
            Button(
                onClick = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp),
                shape = CircleShape
            ) {
                Text(
                    text = stringResource(R.string.changelog_button_dismiss),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
private fun ChangelogMonthAccordion(
    section: ChangelogMonthSection,
    isLatestMonth: Boolean,
    isExpanded: Boolean,
    onToggle: () -> Unit,
    onLinkClick: (String) -> Unit
) {
    val isAccessibleUi = ApkUpTheme.isAccessibleUi
    val isReducedMotion = ApkUpTheme.isReducedMotion
    val expandStateLabel = stringResource(
        if (isExpanded) R.string.a11y_state_expanded else R.string.a11y_state_collapsed
    )
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable(role = Role.Button, onClick = onToggle)
                .semantics(mergeDescendants = true) {
                    heading()
                    stateDescription = expandStateLabel
                }
                .padding(vertical = 14.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = section.monthTitle,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (isAccessibleUi) {
                    Text(
                        text = stringResource(if (isExpanded) R.string.a11y_action_collapse else R.string.a11y_action_expand),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Icon(
                    imageVector = if (isExpanded) Icons.Default.ArrowDropUp else Icons.Default.ArrowDropDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
            }
        }

        AnimatedVisibility(
            visible = isExpanded,
            enter = if (isReducedMotion) androidx.compose.animation.EnterTransition.None else expandVertically() + fadeIn(),
            exit = if (isReducedMotion) androidx.compose.animation.ExitTransition.None else shrinkVertically() + fadeOut()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 20.dp)
            ) {
                section.releases.forEachIndexed { releaseIndex, release ->
                    ChangelogReleaseBlock(
                        release = release,
                        isLatest = isLatestMonth && releaseIndex == 0,
                        onLinkClick = onLinkClick
                    )
                    if (releaseIndex < section.releases.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 20.dp),
                            thickness = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ChangelogReleaseBlock(
    release: ChangelogRelease,
    isLatest: Boolean = false,
    onLinkClick: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp)
    ) {
        if (release.date.isNotBlank()) {
            Text(
                text = release.date,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(2.dp))
        }

        Text(
            text = release.version,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Normal,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(Modifier.height(10.dp))

        ChangelogPillBadge(
            label = release.badgeLabel,
            type = release.badgeType,
            isLatest = isLatest
        )

        if (release.banner != null) {
            Spacer(Modifier.height(14.dp))
            ChangelogFeatureBannerCard(banner = release.banner)
        }

        Spacer(Modifier.height(14.dp))

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            var lastSectionTitle: String? = null
            release.entries.forEachIndexed { entryIndex, entry ->
                val section = entry.sectionTitle?.takeIf { it.isNotBlank() }
                if (section != null && section != lastSectionTitle) {
                    if (entryIndex > 0) {
                        Spacer(Modifier.height(4.dp))
                    }
                    Text(
                        text = section,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { heading() }
                    )
                    lastSectionTitle = section
                }
                ChangelogBulletRow(entry = entry, onLinkClick = onLinkClick)
            }
        }
    }
}

@Composable
private fun ChangelogPillBadge(
    label: String,
    type: ChangelogBadgeType,
    isLatest: Boolean = false
) {
    val (containerColor, contentColor) = when (type) {
        ChangelogBadgeType.FEATURE -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        ChangelogBadgeType.PATCH -> ApkUpTheme.colors.infoContainer to ApkUpTheme.colors.onInfoContainer
        ChangelogBadgeType.MAJOR -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
    }
    val isReducedMotion = ApkUpTheme.isReducedMotion
    val isAccessibleBadge = ApkUpTheme.isAccessibleUi
    val animateBadgeSheen = !isReducedMotion && !isAccessibleBadge
    val sheenProgressState = if (animateBadgeSheen) {
        val infiniteTransition = rememberInfiniteTransition(label = "changelog_badge_shimmer")
        infiniteTransition.animateFloat(
            initialValue = -0.6f,
            targetValue = 1.6f,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = 2200,
                    delayMillis = 1200,
                    easing = FastOutSlowInEasing
                ),
                repeatMode = RepeatMode.Restart
            ),
            label = "shimmer_sweep"
        )
    } else {
        null
    }

    val peakAlpha = if (isLatest) 0.42f else 0.26f
    Surface(
        shape = CircleShape,
        color = containerColor,
        border = if (isAccessibleBadge) BorderStroke(1.5.dp, contentColor.copy(alpha = 0.5f)) else null,
        modifier = if (sheenProgressState != null) {
            Modifier
                .clip(CircleShape)
                .drawWithContent {
                    drawContent()
                    val sheenProgress = sheenProgressState.value
                    if (sheenProgress in -0.5f..1.5f) {
                        val startX = size.width * sheenProgress
                        drawRect(
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    Color.White.copy(alpha = peakAlpha),
                                    Color.Transparent
                                ),
                                start = Offset(startX, 0f),
                                end = Offset(startX + size.width * 0.48f, size.height)
                            )
                        )
                    }
                }
        } else {
            Modifier
        }
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 3.dp)
        )
    }
}

private val CHANGELOG_BANNER_BG_BRUSH = Brush.verticalGradient(
    colors = listOf(
        Color(0xFF11131A),
        Color(0xFF151C30),
        Color(0xFF1D2B53)
    )
)

private val CHANGELOG_BANNER_GLOW_BRUSH = Brush.horizontalGradient(
    colors = listOf(
        Color(0xFF3B82F6).copy(alpha = 0.45f),
        Color(0xFF10B981).copy(alpha = 0.65f),
        Color(0xFFF59E0B).copy(alpha = 0.8f),
        Color(0xFFEF4444).copy(alpha = 0.8f),
        Color(0xFFA855F7).copy(alpha = 0.85f)
    )
)

@Composable
private fun ChangelogFeatureBannerCard(banner: ChangelogBanner) {
    if (ApkUpTheme.isAccessibleUi) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (banner.badgeText.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                    ) {
                        Text(
                            text = banner.badgeText,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_changelog),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = banner.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
        return
    }
    val bgBrush = CHANGELOG_BANNER_BG_BRUSH
    val glowBorderBrush = CHANGELOG_BANNER_GLOW_BRUSH

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 110.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(bgBrush)
            .border(
                width = 1.dp,
                color = Color.White.copy(alpha = 0.08f),
                shape = RoundedCornerShape(16.dp)
            )
            .padding(horizontal = 14.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        // Subtle floating background card decoration (like Google's floating file icon)
        if (banner.badgeText.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = Color(0xFFDBEAFE),
                shadowElevation = 4.dp,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = (-4).dp, y = (-2).dp)
            ) {
                Text(
                    text = banner.badgeText,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF1E40AF),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }

        // Center glowing capsule (dynamically resizing for screen sizes)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = if (banner.badgeText.isNotBlank()) 10.dp else 0.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xFF161922).copy(alpha = 0.92f))
                .border(
                    BorderStroke(1.5.dp, glowBorderBrush),
                    shape = RoundedCornerShape(22.dp)
                )
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFA855F7).copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_changelog),
                    contentDescription = null,
                    tint = Color(0xFFD8B4FE),
                    modifier = Modifier.size(16.dp)
                )
            }

            Text(
                text = banner.title,
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.sp),
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFFF8FAFC),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

internal val CHANGELOG_LINK_REGEX = Regex("""\[([^\]]+)\]\(([^)]+)\)""")

internal fun isSideNoteChangelogEntry(title: String): Boolean {
    val normalized = title.trim().lowercase(Locale.ROOT)
    return normalized == "kleine randnotiz" || normalized == "quick side note"
}

@Composable
private fun ChangelogBulletRow(
    entry: ChangelogEntry,
    onLinkClick: (String) -> Unit
) {
    val isAccessibleUi = ApkUpTheme.isAccessibleUi
    val isSideNote = isSideNoteChangelogEntry(entry.title)
    val linkColor = MaterialTheme.colorScheme.primary
    val linkStyle = androidx.compose.ui.text.TextLinkStyles(
        style = SpanStyle(
            color = linkColor,
            fontWeight = FontWeight.SemiBold,
            textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline
        )
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = if (isSideNote) 4.dp else 0.dp),
        horizontalArrangement = Arrangement.spacedBy(if (isSideNote) 8.dp else 10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = "•",
            style = if (isSideNote) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            color = if (isSideNote && !isAccessibleUi) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            if (entry.title.isNotBlank()) {
                if (isSideNote) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = entry.title,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isAccessibleUi) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        ChangelogCoffeeDoorFlipIcon()
                    }
                } else {
                    Text(
                        text = entry.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
            if (entry.description.isNotBlank()) {
                val baseBodyColor = when {
                    isAccessibleUi -> MaterialTheme.colorScheme.onSurface
                    isSideNote -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f)
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                val currentOnLinkClick by rememberUpdatedState(onLinkClick)
                val annotatedDescription = remember(entry.description, baseBodyColor, linkStyle) {
                    buildAnnotatedString {
                        val desc = entry.description
                        var cursor = 0
                        for (match in CHANGELOG_LINK_REGEX.findAll(desc)) {
                            if (match.range.first > cursor) {
                                withStyle(SpanStyle(color = baseBodyColor)) {
                                    append(desc.substring(cursor, match.range.first))
                                }
                            }
                            val label = match.groupValues[1]
                            val target = match.groupValues[2].trim()
                            pushLink(
                                androidx.compose.ui.text.LinkAnnotation.Clickable(
                                    tag = target,
                                    styles = linkStyle
                                ) { currentOnLinkClick(target) }
                            )
                            append(label)
                            pop()
                            cursor = match.range.last + 1
                        }
                        if (cursor < desc.length) {
                            withStyle(SpanStyle(color = baseBodyColor)) {
                                append(desc.substring(cursor))
                            }
                        }
                    }
                }
                Text(
                    text = annotatedDescription,
                    style = if (isSideNote) {
                        MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp, lineHeight = 16.sp)
                    } else {
                        MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp)
                    }
                )
            }
        }
    }
}

internal fun resolveBadgeType(version: String, customLabel: String? = null): ChangelogBadgeType {
    if (!customLabel.isNullOrBlank()) {
        val lower = customLabel.lowercase(Locale.ROOT)
        when {
            lower.contains("major") || lower.contains("hauptversion") -> return ChangelogBadgeType.MAJOR
            lower.contains("patch") || lower.contains("bugfix") || lower.contains("fix") || lower.contains("wartung") -> return ChangelogBadgeType.PATCH
            lower.contains("feature") || lower.contains("meilenstein") || lower.contains("milestone") -> return ChangelogBadgeType.FEATURE
        }
    }

    val semVer = version
        .removePrefix("v")
        .removePrefix("V")
        .substringBefore("+")
        .substringBefore("-")
        .substringBefore("(")
        .trim()
    val parts = semVer.split(".")
    val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
    val patch = parts.getOrNull(2)?.toIntOrNull() ?: 0

    return when {
        parts.size >= 3 && patch > 0 -> ChangelogBadgeType.PATCH
        parts.size >= 2 && minor == 0 && patch == 0 -> ChangelogBadgeType.MAJOR
        else -> ChangelogBadgeType.FEATURE
    }
}

internal fun defaultBadgeLabel(type: ChangelogBadgeType, isGerman: Boolean): String {
    return when (type) {
        ChangelogBadgeType.MAJOR -> if (isGerman) "Major-Update" else "Major Update"
        ChangelogBadgeType.FEATURE -> if (isGerman) "Feature-Update" else "Feature Update"
        ChangelogBadgeType.PATCH -> if (isGerman) "Patch & Bugfix" else "Patch & Fix"
    }
}

internal fun resolveChangelogLanguageSuffix(locale: Locale = Locale.getDefault()): String {
    val lang = locale.language.lowercase(Locale.ROOT)
    return when {
        lang == "zh" -> "zh-rCN"
        lang in setOf("de", "en", "es", "fr", "pt", "it", "ru", "ja") -> lang
        else -> "en"
    }
}

internal fun resolveMilestonePrefix(versionName: String): String {
    val semVer = versionName
        .substringBefore("+")
        .substringBefore("-")
        .substringBefore("(")
        .trim()
    val parts = semVer.split(".")
    return if (parts.size >= 2) "${parts[0]}.${parts[1]}" else semVer.ifEmpty { "1.39" }
}

internal fun loadChangelogContent(context: Context): String {
    val langSuffix = resolveChangelogLanguageSuffix(Locale.getDefault())
    val exactPrefix = BuildConfig.VERSION_NAME
        .substringBefore("+")
        .substringBefore("-")
        .substringBefore("(")
        .trim()
        .ifEmpty { "1.39" }
    val milestonePrefix = resolveMilestonePrefix(BuildConfig.VERSION_NAME)

    val candidateAssets = listOf(
        "changelog/${exactPrefix}_${langSuffix}.md",
        "changelog/${milestonePrefix}_${langSuffix}.md",
        "changelog/${exactPrefix}_en.md",
        "changelog/${milestonePrefix}_en.md"
    ).distinct()

    for (assetPath in candidateAssets) {
        val text = runCatching {
            context.assets.open(assetPath).use { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).readText()
            }
        }.getOrNull()
        if (!text.isNullOrBlank()) {
            return text
        }
    }

    return runCatching {
        val files = context.assets.list("changelog").orEmpty()
        val matchingLang = files.filter { it.endsWith("_$langSuffix.md") }.maxOrNull()
            ?: files.filter { it.endsWith("_en.md") }.maxOrNull()
            ?: "1.39_en.md"
        context.assets.open("changelog/$matchingLang").use { input ->
            BufferedReader(InputStreamReader(input, Charsets.UTF_8)).readText()
        }
    }.getOrDefault("")
}

private enum class ChangelogSectionType {
    PATCH,
    FEATURES
}

private val INLINE_HTML_TAG_REGEX = Regex("""</?(?:sub|i|em)>""", RegexOption.IGNORE_CASE)

internal fun cleanInlineMarkdown(text: String): String {
    return text
        .replace(INLINE_HTML_TAG_REGEX, "")
        .replace("`", "")
        .replace("**", "")
        .replace(Regex("""(?<!\*)\*([^\*\n]+)\*(?!\*)"""), "$1")
        .replace(Regex("""\s+"""), " ")
        .trim()
}

internal fun parseChangelogDocument(
    content: String,
    defaultVersionName: String = BuildConfig.VERSION_NAME
): ChangelogDocument {
    val hasReleaseSubheadings = content.lineSequence().any { it.trim().startsWith("### ") }
    if (hasReleaseSubheadings) {
        return parseMonthlyChangelogDocument(content, defaultVersionName)
    }
    return parseLegacyChangelogDocument(content, defaultVersionName)
}

private fun parseMonthlyChangelogDocument(
    content: String,
    defaultVersionName: String
): ChangelogDocument {
    val boldRegex = Regex("""^(?:(\S+)\s+)?\*\*(.+?)\*\*(?::)?\s*(.*)$""")
    val isGermanDoc = content.contains("Was ist neu", ignoreCase = true) ||
        content.contains("Oktober", ignoreCase = true) ||
        content.contains("Verbesserungen", ignoreCase = true)

    val monthSections = mutableListOf<ChangelogMonthSection>()
    var currentMonthTitle: String? = null
    var currentReleases = mutableListOf<ChangelogRelease>()

    var currentReleaseDate: String? = null
    var currentReleaseVersion: String = defaultVersionName
    var currentReleaseBadgeLabel: String = ""
    var currentReleaseBadgeType: ChangelogBadgeType = resolveBadgeType(defaultVersionName)
    var currentReleaseBanner: ChangelogBanner? = null
    var currentSectionTitle: String? = null
    var currentReleaseEntries = mutableListOf<ChangelogEntry>()

    fun flushCurrentRelease() {
        val date = currentReleaseDate
        if (date != null || currentReleaseEntries.isNotEmpty()) {
            val resolvedType = resolveBadgeType(currentReleaseVersion, currentReleaseBadgeLabel)
            val resolvedLabel = currentReleaseBadgeLabel.ifBlank {
                defaultBadgeLabel(resolvedType, isGermanDoc)
            }
            currentReleases.add(
                ChangelogRelease(
                    date = date.orEmpty(),
                    version = currentReleaseVersion,
                    badgeLabel = resolvedLabel,
                    badgeType = resolvedType,
                    banner = currentReleaseBanner,
                    entries = currentReleaseEntries.toList()
                )
            )
        }
        currentReleaseDate = null
        currentReleaseBanner = null
        currentSectionTitle = null
        currentReleaseEntries = mutableListOf()
    }

    fun flushCurrentMonth() {
        flushCurrentRelease()
        val month = currentMonthTitle
        if (!month.isNullOrBlank() && currentReleases.isNotEmpty()) {
            monthSections.add(
                ChangelogMonthSection(
                    monthTitle = month,
                    releases = currentReleases.toList()
                )
            )
        }
        currentReleases = mutableListOf()
    }

    for (line in content.lines()) {
        val trimmed = line.trim()
        when {
            trimmed.startsWith("## ") -> {
                flushCurrentMonth()
                currentMonthTitle = cleanInlineMarkdown(trimmed.removePrefix("##").trim())
            }
            trimmed.startsWith("### ") -> {
                flushCurrentRelease()
                val rawRelease = trimmed.removePrefix("###").trim()
                val segments = rawRelease.split("|").map { it.trim() }
                currentReleaseDate = cleanInlineMarkdown(segments.getOrNull(0).orEmpty())
                currentReleaseVersion = cleanInlineMarkdown(
                    segments.getOrNull(1)?.takeIf { it.isNotBlank() } ?: defaultVersionName
                )
                val explicitBadge = cleanInlineMarkdown(segments.getOrNull(2).orEmpty())
                currentReleaseBadgeType = resolveBadgeType(currentReleaseVersion, explicitBadge)
                currentReleaseBadgeLabel = explicitBadge.ifBlank {
                    defaultBadgeLabel(currentReleaseBadgeType, isGermanDoc)
                }
            }
            trimmed.startsWith("> [Banner]", ignoreCase = true) ||
                trimmed.startsWith("> [Banner:", ignoreCase = true) -> {
                val rawBanner = trimmed
                    .removePrefix(">")
                    .trim()
                    .removePrefix("[Banner]")
                    .removePrefix("[banner]")
                    .removePrefix("[Banner:")
                    .removePrefix("[banner:")
                    .removeSuffix("]")
                    .trim()
                val parts = rawBanner.split("|").map { cleanInlineMarkdown(it) }
                val bannerTitle = parts.getOrNull(0).orEmpty()
                val bannerBadge = parts.getOrNull(1).orEmpty()
                if (bannerTitle.isNotBlank()) {
                    currentReleaseBanner = ChangelogBanner(
                        title = bannerTitle,
                        badgeText = bannerBadge
                    )
                }
            }
            trimmed.startsWith("> [Section]", ignoreCase = true) -> {
                val rawSection = trimmed
                    .removePrefix(">")
                    .trim()
                    .removePrefix("[Section]")
                    .removePrefix("[section]")
                    .trim()
                currentSectionTitle = cleanInlineMarkdown(rawSection).takeIf { it.isNotBlank() }
            }
            trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                val itemText = trimmed.substring(2).trim()
                val match = boldRegex.find(itemText)
                val entry = if (match != null) {
                    val icon = match.groupValues[1].ifBlank { "•" }
                    val title = cleanInlineMarkdown(match.groupValues[2])
                        .removeSuffix(":")
                        .trim()
                    val description = cleanInlineMarkdown(match.groupValues[3])
                        .removePrefix(":")
                        .removePrefix("—")
                        .removePrefix("–")
                        .removePrefix("-")
                        .trim()
                    ChangelogEntry(
                        icon = icon,
                        title = title,
                        description = description,
                        sectionTitle = currentSectionTitle
                    )
                } else {
                    ChangelogEntry(
                        icon = "•",
                        title = "",
                        description = cleanInlineMarkdown(itemText),
                        sectionTitle = currentSectionTitle
                    )
                }
                currentReleaseEntries.add(entry)
            }
        }
    }

    flushCurrentMonth()

    val allReleases = monthSections.flatMap { it.releases }
    val firstRelease = allReleases.firstOrNull()
    val patchEntries = if (firstRelease?.badgeType == ChangelogBadgeType.PATCH) {
        firstRelease.entries
    } else {
        emptyList()
    }
    val featureEntries = if (firstRelease?.badgeType == ChangelogBadgeType.PATCH) {
        allReleases.drop(1).flatMap { it.entries }
    } else {
        allReleases.flatMap { it.entries }
    }

    return ChangelogDocument(
        patchTitle = firstRelease?.takeIf { it.badgeType == ChangelogBadgeType.PATCH }?.let { "${it.date} (${it.version})" },
        patchEntries = patchEntries,
        featureTitle = monthSections.firstOrNull()?.monthTitle,
        featureEntries = featureEntries,
        monthSections = monthSections
    )
}

private fun parseLegacyChangelogDocument(
    content: String,
    defaultVersionName: String
): ChangelogDocument {
    var patchTitle: String? = null
    val patchEntries = mutableListOf<ChangelogEntry>()
    var featureTitle: String? = null
    val featureEntries = mutableListOf<ChangelogEntry>()
    var currentSection = ChangelogSectionType.FEATURES

    val boldRegex = Regex("""^(?:(\S+)\s+)?\*\*(.+?)\*\*(?::)?\s*(.*)$""")

    for (line in content.lines()) {
        val trimmed = line.trim()
        if (trimmed.startsWith("## ")) {
            val rawHeading = trimmed.removePrefix("##").trim()
            val isPatchHeading = rawHeading.startsWith("[Patch]", ignoreCase = true) ||
                rawHeading.startsWith("Patch:", ignoreCase = true) ||
                rawHeading.contains("Patch", ignoreCase = true) ||
                rawHeading.startsWith("🛠️")
            if (isPatchHeading) {
                currentSection = ChangelogSectionType.PATCH
                patchTitle = cleanInlineMarkdown(
                    rawHeading
                        .removePrefix("[Patch]")
                        .removePrefix("[patch]")
                        .removePrefix("Patch:")
                )
            } else {
                currentSection = ChangelogSectionType.FEATURES
                featureTitle = cleanInlineMarkdown(
                    rawHeading
                        .removePrefix("[Features]")
                        .removePrefix("[features]")
                        .removePrefix("Features:")
                )
            }
        } else if (trimmed.startsWith("- ") || trimmed.startsWith("* ")) {
            val itemText = trimmed.substring(2).trim()
            val match = boldRegex.find(itemText)
            val entry = if (match != null) {
                val icon = match.groupValues[1].ifBlank { "✨" }
                val title = cleanInlineMarkdown(match.groupValues[2])
                    .removeSuffix(":")
                    .trim()
                val description = cleanInlineMarkdown(match.groupValues[3])
                    .removePrefix(":")
                    .removePrefix("—")
                    .removePrefix("–")
                    .removePrefix("-")
                    .trim()
                ChangelogEntry(icon = icon, title = title, description = description)
            } else {
                ChangelogEntry(icon = "•", title = "", description = cleanInlineMarkdown(itemText))
            }
            if (currentSection == ChangelogSectionType.PATCH) {
                patchEntries.add(entry)
            } else {
                featureEntries.add(entry)
            }
        }
    }

    val isGermanDoc = (patchTitle.orEmpty() + featureTitle.orEmpty()).let {
        it.contains("aktuellen", ignoreCase = true) || it.contains(" aus ", ignoreCase = true)
    }
    val synthesizedReleases = buildList {
        if (patchEntries.isNotEmpty()) {
            add(
                ChangelogRelease(
                    date = patchTitle.orEmpty(),
                    version = defaultVersionName,
                    badgeLabel = defaultBadgeLabel(ChangelogBadgeType.PATCH, isGermanDoc),
                    badgeType = ChangelogBadgeType.PATCH,
                    entries = patchEntries
                )
            )
        }
        if (featureEntries.isNotEmpty()) {
            add(
                ChangelogRelease(
                    date = featureTitle.orEmpty(),
                    version = resolveMilestonePrefix(defaultVersionName) + ".0-Beta",
                    badgeLabel = defaultBadgeLabel(ChangelogBadgeType.FEATURE, isGermanDoc),
                    badgeType = ChangelogBadgeType.FEATURE,
                    entries = featureEntries
                )
            )
        }
    }
    val synthesizedMonths = if (synthesizedReleases.isNotEmpty()) {
        listOf(
            ChangelogMonthSection(
                monthTitle = featureTitle ?: patchTitle ?: "Changelog",
                releases = synthesizedReleases
            )
        )
    } else {
        emptyList()
    }

    return ChangelogDocument(
        patchTitle = patchTitle,
        patchEntries = patchEntries,
        featureTitle = featureTitle,
        featureEntries = featureEntries,
        monthSections = synthesizedMonths
    )
}

internal fun parseChangelogMarkdown(content: String): List<ChangelogEntry> {
    val doc = parseChangelogDocument(content)
    return doc.patchEntries + doc.featureEntries
}
