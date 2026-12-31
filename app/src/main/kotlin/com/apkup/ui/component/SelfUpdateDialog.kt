package com.apkup.ui.component

import android.content.ClipData
import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.apkup.R
import com.apkup.data.selfupdate.SelfUpdateInfo
import com.apkup.data.selfupdate.SelfUpdateState
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.InstallRecoveryAction
import com.apkup.data.ui.UpdateFailure
import com.apkup.data.ui.resolveDirectRecoveryActions
import com.apkup.data.ui.resolveFailureGuidanceRes
import com.apkup.data.ui.resolveWikiUrlForInstallFailure
import com.apkup.util.SessionInstaller
import kotlinx.coroutines.launch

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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SelfUpdateDialog(
    state: SelfUpdateState,
    onDismiss: () -> Unit,
    onConfirmUpdate: (SelfUpdateInfo) -> Unit,
    onCopiedDetails: () -> Unit = {},
    onRecoveryActionFailed: () -> Unit = {},
    onOpenInstallerSettings: () -> Unit = {}
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()

    when (state) {
        is SelfUpdateState.Available -> {
            val info = state.info
            ApkUpDialog(
                onDismissRequest = onDismiss,
                paneTitle = stringResource(R.string.self_update_dialog_title),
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
                                DialogTitle(
                                    text = stringResource(R.string.self_update_dialog_title),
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
            ApkUpAlertDialog(
                onDismissRequest = {},
                paneTitle = stringResource(R.string.self_update_dialog_title),
                shape = MaterialTheme.shapes.extraLarge,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                title = {
                    DialogTitle(
                        text = stringResource(R.string.self_update_dialog_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                },
                text = {
                    val downloadLabel = stringResource(R.string.self_update_downloading, state.progressPercent)
                    val milestoneTemplate = stringResource(R.string.a11y_self_update_download_milestone, 0)
                    val resources = context.resources
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        ThrottledProgressAnnouncementRegion(
                            progressPercent = if (state.progressPercent in 1..100) state.progressPercent else null,
                            phase = "self_update_download",
                            formatProgress = { milestone ->
                                resources.getString(R.string.a11y_self_update_download_milestone, milestone)
                            },
                            indeterminateMessage = milestoneTemplate,
                            mode = LiveRegionMode.Polite
                        )
                        ApkUpWavyLinearProgressIndicator(
                            progress = if (state.progressPercent in 1..99) {
                                { state.progressPercent / 100f }
                            } else {
                                null
                            },
                            contentDescription = downloadLabel,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = downloadLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                confirmButton = {}
            )
        }
        is SelfUpdateState.Installing -> {
            ApkUpAlertDialog(
                onDismissRequest = {},
                paneTitle = stringResource(R.string.self_update_dialog_title),
                shape = MaterialTheme.shapes.extraLarge,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                title = {
                    DialogTitle(
                        text = stringResource(R.string.self_update_dialog_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                },
                text = {
                    val installingText = stringResource(R.string.self_update_installing)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        StatusAnnouncementRegion(
                            announcement = installingText,
                            mode = LiveRegionMode.Polite
                        )
                        ApkUpExpressiveLoadingIndicator(
                            modifier = Modifier.size(36.dp),
                            contentDescription = null
                        )
                        Text(
                            text = installingText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                },
                confirmButton = {}
            )
        }
        is SelfUpdateState.InstallFailed -> {
            val isSecurityError = when (state.reason) {
                InstallFailureReason.SIGNATURE_MISMATCH,
                InstallFailureReason.INTEGRITY_INVALID_ARCHIVE,
                InstallFailureReason.INTEGRITY_HASH_MISMATCH,
                InstallFailureReason.INTEGRITY_PACKAGE_MISMATCH,
                InstallFailureReason.INTEGRITY_DOWNGRADE -> true
                else -> false
            }
            val displayMessage = state.userMessage?.takeIf { it.isNotBlank() }
                ?: stringResource(resolveFailureGuidanceRes(state.reason))
            val failureRecord = remember(state, context.packageName, displayMessage) {
                UpdateFailure(
                    updateId = 0,
                    packageName = context.packageName,
                    appName = "ApkUp",
                    sourceName = "GitHub",
                    reason = state.reason,
                    userMessage = displayMessage,
                    technicalDetail = state.technicalDetail,
                    conflictingPackageName = state.conflictingPackageName
                )
            }
            val wikiUrl = remember(failureRecord) {
                resolveWikiUrlForInstallFailure(failureRecord)
            }

            ApkUpDialog(
                onDismissRequest = onDismiss,
                paneTitle = stringResource(R.string.install_failure_sheet_title_single),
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
                        modifier = Modifier
                            .padding(horizontal = 20.dp, vertical = 20.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        StatusAnnouncementRegion(
                            announcement = stringResource(
                                R.string.a11y_self_update_failed,
                                localizedFailureReasonLabel(state.reason),
                                displayMessage
                            ),
                            mode = LiveRegionMode.Assertive
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.errorContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                DialogTitle(
                                    text = stringResource(R.string.install_failure_sheet_title_single),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "ApkUp ${state.info.versionName}",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.errorContainer
                        ) {
                            Text(
                                text = localizedFailureReasonLabel(state.reason),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }

                        Text(
                            text = displayMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        if (isSecurityError) {
                            val securityCaution = stringResource(R.string.install_failure_sheet_security_caution)
                            if (displayMessage.trim() != securityCaution.trim()) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = securityCaution,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }
                        } else if (state.reason == InstallFailureReason.PACKAGE_CONFLICT) {
                            state.conflictingPackageName?.takeIf { it.isNotBlank() }?.let { otherPkg ->
                                Text(
                                    text = stringResource(R.string.install_failure_conflicting_package, otherPkg),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            val packageConflictHint = stringResource(R.string.install_failure_sheet_package_conflict_hint)
                            if (displayMessage.trim() != packageConflictHint.trim()) {
                                Text(
                                    text = packageConflictHint,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        state.technicalDetail?.takeIf { it.isNotBlank() }?.let { detail ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = stringResource(R.string.install_failure_technical_label),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 160.dp)
                                ) {
                                    SelectionContainer {
                                        Text(
                                            text = detail,
                                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier
                                                .verticalScroll(rememberScrollState())
                                                .padding(10.dp)
                                        )
                                    }
                                }
                            }
                        }

                        val recoveryActions = remember(state.reason, state.conflictingPackageName) {
                            resolveDirectRecoveryActions(
                                reason = state.reason,
                                conflictingPackageName = state.conflictingPackageName
                            )
                        }

                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            for (action in recoveryActions) {
                                FilledTonalButton(
                                    onClick = {
                                        val launched = when (action) {
                                            InstallRecoveryAction.OPEN_INSTALL_SETTINGS ->
                                                SessionInstaller.openInstallPermissionSettings(context)
                                            InstallRecoveryAction.OPEN_NOTIFICATION_SETTINGS ->
                                                SessionInstaller.openNotificationSettings(context)
                                            InstallRecoveryAction.OPEN_APP_INFO ->
                                                SessionInstaller.openAppInfoSettings(context)
                                            InstallRecoveryAction.OPEN_STORAGE_SETTINGS ->
                                                SessionInstaller.openStorageSettings(context)
                                            InstallRecoveryAction.OPEN_NETWORK_SETTINGS ->
                                                SessionInstaller.openNetworkSettings(context)
                                            InstallRecoveryAction.UNINSTALL_CONFLICTING_PACKAGE -> {
                                                val conflictPkg = state.conflictingPackageName?.trim().orEmpty()
                                                if (conflictPkg.isNotEmpty()) {
                                                    SessionInstaller.openUninstallPackage(context, conflictPkg)
                                                } else {
                                                    false
                                                }
                                            }
                                            InstallRecoveryAction.OPEN_INSTALLER_SETTINGS -> {
                                                onDismiss()
                                                onOpenInstallerSettings()
                                                true
                                            }
                                            InstallRecoveryAction.OPEN_IN_BROWSER,
                                            InstallRecoveryAction.OPEN_IN_PLAY_STORE,
                                            InstallRecoveryAction.IGNORE_APP -> false
                                        }
                                        if (!launched) {
                                            onRecoveryActionFailed()
                                        }
                                    },
                                    shape = CircleShape,
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text(text = localizedRecoveryActionLabel(action))
                                }
                            }

                            OutlinedButton(
                                onClick = {
                                    val text = buildFailureDiagnosticText(failureRecord)
                                    scope.launch {
                                        clipboard.setClipEntry(
                                            ClipEntry(ClipData.newPlainText("ApkUp error details", text))
                                        )
                                    }
                                    onCopiedDetails()
                                },
                                shape = CircleShape,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.ContentCopy,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(text = stringResource(R.string.install_failure_copy_action))
                            }

                            if (wikiUrl != null) {
                                TextButton(
                                    onClick = { runCatching { uriHandler.openUri(wikiUrl) } },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(text = stringResource(R.string.install_failure_wiki_action))
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(
                                onClick = onDismiss,
                                shape = CircleShape,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text(stringResource(R.string.a11y_close_action))
                            }
                            Spacer(modifier = Modifier.size(8.dp))
                            if (isSecurityError) {
                                OutlinedButton(
                                    onClick = { onConfirmUpdate(state.info) },
                                    shape = CircleShape,
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = MaterialTheme.colorScheme.error
                                    ),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = stringResource(R.string.install_failure_retry),
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            } else {
                                Button(
                                    onClick = { onConfirmUpdate(state.info) },
                                    shape = CircleShape,
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = stringResource(R.string.install_failure_retry),
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        else -> {
            // Idle, UpToDate, Error do not show dialog
        }
    }
}
