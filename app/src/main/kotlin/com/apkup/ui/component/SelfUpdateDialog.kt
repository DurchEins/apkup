package com.apkup.ui.component

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.apkup.R
import com.apkup.data.selfupdate.SelfUpdateInfo
import com.apkup.data.selfupdate.SelfUpdateState

/**
 * Extracts clean changelog entries from GitHub release markdown, stripping header HTML/badges
 * and footer boilerplate (`---`, feedback prompts, `<details>` mirror blocks).
 */
internal fun extractCleanReleaseNotes(rawBody: String): List<ChangelogEntry> {
    if (rawBody.isBlank()) return emptyList()
    val boldRegex = Regex("""^(?:(\S+)\s+)?\*\*(.+?)\*\*(?::)?\s*(.*)$""")
    val inlineHtmlTagRegex = Regex("""</?(?:sub|i|em)>""", RegexOption.IGNORE_CASE)
    val entries = mutableListOf<ChangelogEntry>()

    for (rawLine in rawBody.lineSequence()) {
        val trimmed = rawLine.trim()
        if (trimmed == "---" ||
            trimmed.startsWith("<details", ignoreCase = true) ||
            trimmed.startsWith("### \uD83D\uDCAC Feedback", ignoreCase = true) ||
            trimmed.startsWith("## Feedback", ignoreCase = true)
        ) {
            break
        }
        val isStandaloneSub = trimmed.startsWith("<sub", ignoreCase = true)
        if (trimmed.isEmpty() ||
            (trimmed.startsWith("<") && !isStandaloneSub) ||
            trimmed.startsWith("![") ||
            trimmed.startsWith("#") ||
            trimmed.startsWith(">")
        ) {
            continue
        }
        val rawItem = when {
            trimmed.startsWith("- ") || trimmed.startsWith("* ") -> trimmed.substring(2)
            isStandaloneSub -> trimmed
            else -> null
        }
        if (rawItem != null) {
            val itemText = rawItem.trim().replace(inlineHtmlTagRegex, "").trim()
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
                ChangelogEntry(icon = icon, title = title, description = description)
            } else {
                ChangelogEntry(icon = "•", title = "", description = cleanInlineMarkdown(itemText))
            }
            if (entry.title.isNotBlank() || entry.description.isNotBlank()) {
                entries.add(entry)
            }
        }
    }

    if (entries.isNotEmpty()) return entries

    val bodyBeforeFooter = rawBody.lineSequence()
        .takeWhile { line ->
            val t = line.trim()
            t != "---" &&
                !t.startsWith("<details", ignoreCase = true) &&
                !t.startsWith("### \uD83D\uDCAC Feedback", ignoreCase = true) &&
                !t.startsWith("## Feedback", ignoreCase = true)
        }
        .joinToString("\n")
        .trim()
    return parseChangelogMarkdown(bodyBeforeFooter)
        .filter { it.title.isNotBlank() || it.description.isNotBlank() }
}

@Composable
fun SelfUpdateDialog(
    state: SelfUpdateState,
    onDismiss: () -> Unit,
    onConfirmUpdate: (SelfUpdateInfo) -> Unit
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current

    when (state) {
        is SelfUpdateState.Available -> {
            val info = state.info
            Dialog(
                onDismissRequest = onDismiss,
                properties = DialogProperties(usePlatformDefaultWidth = false)
            ) {
                Surface(
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 6.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .widthIn(max = 520.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_install),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.self_update_dialog_title),
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                val metaLine = buildString {
                                    append(stringResource(R.string.self_update_dialog_version, info.versionName))
                                    if (info.apkSize > 0L) {
                                        append(" • ")
                                        append(Formatter.formatFileSize(context, info.apkSize))
                                    }
                                }
                                Text(
                                    text = metaLine,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (info.isPreRelease) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.tertiaryContainer
                            ) {
                                Text(
                                    text = stringResource(R.string.self_update_prerelease_badge),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                            Text(
                                text = stringResource(R.string.self_update_prerelease_notice),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        if (info.releaseNotes.isNotBlank()) {
                            val entries = remember(info.releaseNotes) {
                                extractCleanReleaseNotes(info.releaseNotes)
                            }
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 96.dp, max = 380.dp)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .padding(horizontal = 14.dp, vertical = 12.dp)
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    if (entries.isNotEmpty()) {
                                        val linkStyle = TextLinkStyles(
                                            style = SpanStyle(
                                                color = MaterialTheme.colorScheme.primary,
                                                fontWeight = FontWeight.SemiBold,
                                                textDecoration = TextDecoration.Underline
                                            )
                                        )
                                        entries.forEachIndexed { index, entry ->
                                            val isSideNote = isSideNoteChangelogEntry(entry.title)
                                            Column(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalArrangement = Arrangement.spacedBy(3.dp)
                                            ) {
                                                if (entry.title.isNotBlank()) {
                                                    Text(
                                                        text = entry.title,
                                                        style = if (isSideNote) {
                                                            MaterialTheme.typography.labelMedium
                                                        } else {
                                                            MaterialTheme.typography.bodyMedium
                                                        },
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = if (isSideNote) {
                                                            MaterialTheme.colorScheme.onSurfaceVariant
                                                        } else {
                                                            MaterialTheme.colorScheme.onSurface
                                                        }
                                                    )
                                                }
                                                if (entry.description.isNotBlank()) {
                                                    val bodyColor = if (isSideNote) {
                                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f)
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    }
                                                    Text(
                                                        text = buildAnnotatedString {
                                                            val desc = entry.description
                                                            var cursor = 0
                                                            for (match in CHANGELOG_LINK_REGEX.findAll(desc)) {
                                                                if (match.range.first > cursor) {
                                                                    withStyle(SpanStyle(color = bodyColor)) {
                                                                        append(desc.substring(cursor, match.range.first))
                                                                    }
                                                                }
                                                                val label = match.groupValues[1]
                                                                val target = match.groupValues[2].trim()
                                                                if (target.startsWith("https://", ignoreCase = true) ||
                                                                    target.startsWith("http://", ignoreCase = true)
                                                                ) {
                                                                    pushLink(
                                                                        LinkAnnotation.Clickable(
                                                                            tag = target,
                                                                            styles = linkStyle
                                                                        ) { runCatching { uriHandler.openUri(target) } }
                                                                    )
                                                                    append(label)
                                                                    pop()
                                                                } else {
                                                                    withStyle(SpanStyle(color = bodyColor)) {
                                                                        append(label)
                                                                    }
                                                                }
                                                                cursor = match.range.last + 1
                                                            }
                                                            if (cursor < desc.length) {
                                                                withStyle(SpanStyle(color = bodyColor)) {
                                                                    append(desc.substring(cursor))
                                                                }
                                                            }
                                                        },
                                                        style = if (isSideNote) {
                                                            MaterialTheme.typography.bodySmall.copy(
                                                                fontSize = 11.5.sp,
                                                                lineHeight = 16.sp
                                                            )
                                                        } else {
                                                            MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp)
                                                        }
                                                    )
                                                }
                                            }
                                            if (index < entries.lastIndex) {
                                                HorizontalDivider(
                                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                                )
                                            }
                                        }
                                    } else {
                                        Text(
                                            text = info.releaseNotes.trim(),
                                            style = MaterialTheme.typography.bodySmall,
                                            lineHeight = 19.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(2.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(
                                onClick = onDismiss,
                                shape = CircleShape
                            ) {
                                Text(stringResource(R.string.self_update_dialog_button_later))
                            }
                            Spacer(modifier = Modifier.size(8.dp))
                            Button(
                                onClick = { onConfirmUpdate(info) },
                                shape = CircleShape
                            ) {
                                Text(
                                    text = stringResource(R.string.self_update_dialog_button_update),
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }
        is SelfUpdateState.Downloading -> {
            AlertDialog(
                onDismissRequest = {},
                shape = MaterialTheme.shapes.extraLarge,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                title = {
                    Text(
                        text = stringResource(R.string.self_update_dialog_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        ApkUpWavyLinearProgressIndicator(
                            progress = if (state.progressPercent in 1..99) {
                                { state.progressPercent / 100f }
                            } else {
                                null
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = stringResource(R.string.self_update_downloading, state.progressPercent),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                confirmButton = {}
            )
        }
        is SelfUpdateState.Installing -> {
            AlertDialog(
                onDismissRequest = {},
                shape = MaterialTheme.shapes.extraLarge,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                title = {
                    Text(
                        text = stringResource(R.string.self_update_dialog_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        ApkUpExpressiveLoadingIndicator(modifier = Modifier.size(36.dp))
                        Text(
                            text = stringResource(R.string.self_update_installing),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                },
                confirmButton = {}
            )
        }
        else -> {
            // Idle, UpToDate, Error do not show dialog
        }
    }
}
