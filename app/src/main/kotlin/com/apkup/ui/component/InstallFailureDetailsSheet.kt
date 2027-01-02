package com.apkup.ui.component

import android.content.ClipData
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.apkup.R
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.InstallRecoveryAction
import com.apkup.data.ui.UpdateFailure
import com.apkup.data.ui.findMatchingUpdate
import com.apkup.data.ui.resolveDirectRecoveryActions
import com.apkup.data.ui.resolveFailureGuidanceRes
import com.apkup.data.ui.resolveWikiUrlForInstallFailure
import com.apkup.data.ui.shouldShowReportIssueButton
import com.apkup.ui.theme.ApkUpTheme
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InstallFailureDetailsSheet(
    failures: List<UpdateFailure>,
    displayedUpdates: List<AppUpdate>,
    allUpdates: List<AppUpdate>,
    onDismiss: () -> Unit,
    onDismissFailure: (UpdateFailure) -> Unit,
    onDismissAll: () -> Unit,
    onShowInList: (AppUpdate) -> Unit,
    onRetry: (AppUpdate) -> Unit,
    onCopiedDetails: () -> Unit,
    onOpenWiki: (String) -> Unit = {},
    onReportIssue: (UpdateFailure) -> Unit = {},
    onRecoveryAction: (InstallRecoveryAction, UpdateFailure) -> Unit = { _, _ -> }
) {
    val sheetState = rememberExpandedModalSheetState()
    val clipboard = LocalClipboard.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()

    ApkUpModalBottomSheet(
        onDismissRequest = onDismiss,
        paneTitle = if (failures.size <= 1) {
            stringResource(R.string.install_failure_sheet_title_single)
        } else {
            stringResource(R.string.install_failure_sheet_title_multi, failures.size)
        },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        InstallFailureDetailsSheetContent(
            failures = failures,
            displayedUpdates = displayedUpdates,
            allUpdates = allUpdates,
            onCloseSheet = onDismiss,
            onCopyDetails = { failure ->
                val resolvedFailure = if (failure.userMessage.isNullOrBlank()) {
                    failure.copy(userMessage = resources.getString(resolveFailureGuidanceRes(failure.reason)))
                } else {
                    failure
                }
                val text = buildFailureDiagnosticText(resolvedFailure)
                scope.launch {
                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("ApkUp error details", text)))
                }
                onCopiedDetails()
            },
            onDismissFailure = onDismissFailure,
            onDismissAll = onDismissAll,
            onShowInList = onShowInList,
            onRetry = onRetry,
            onOpenWiki = onOpenWiki,
            onReportIssue = { failure ->
                val resolvedFailure = if (failure.userMessage.isNullOrBlank()) {
                    failure.copy(userMessage = resources.getString(resolveFailureGuidanceRes(failure.reason)))
                } else {
                    failure
                }
                val text = buildFailureDiagnosticText(resolvedFailure)
                scope.launch {
                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("ApkUp error details", text)))
                }
                onCopiedDetails()
                onReportIssue(resolvedFailure)
            },
            onRecoveryAction = onRecoveryAction
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InstallFailureDetailsSheetContent(
    failures: List<UpdateFailure>,
    displayedUpdates: List<AppUpdate>,
    allUpdates: List<AppUpdate>,
    onCloseSheet: () -> Unit = {},
    onCopyDetails: (UpdateFailure) -> Unit,
    onDismissFailure: (UpdateFailure) -> Unit,
    onDismissAll: () -> Unit,
    onShowInList: (AppUpdate) -> Unit,
    onRetry: (AppUpdate) -> Unit,
    onOpenWiki: (String) -> Unit = {},
    onReportIssue: (UpdateFailure) -> Unit = {},
    onRecoveryAction: (InstallRecoveryAction, UpdateFailure) -> Unit = { _, _ -> }
) {
    val highContrast = ApkUpTheme.isHighContrast

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .navigationBarsPadding()
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Filled.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Text(
                text = if (failures.size <= 1) {
                    stringResource(R.string.install_failure_sheet_title_single)
                } else {
                    stringResource(R.string.install_failure_sheet_title_multi, failures.size)
                },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() }
            )
            if (failures.size > 1) {
                TextButton(
                    onClick = onDismissAll,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(text = stringResource(R.string.install_failure_dismiss_all))
                }
            }
            IconButton(
                onClick = onCloseSheet,
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.a11y_close_action)
                )
            }
        }

        for (failure in failures) {
            val matchingDisplayed = findMatchingUpdate(failure, displayedUpdates)
            val matchingAny = matchingDisplayed ?: findMatchingUpdate(failure, allUpdates)
            val showInListVisible = matchingAny != null && (failures.size > 1 || matchingDisplayed == null)

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = if (highContrast) 0.42f else 0.28f),
                border = BorderStroke(
                    width = if (highContrast) 1.5.dp else 1.dp,
                    color = MaterialTheme.colorScheme.error.copy(alpha = if (highContrast) 0.85f else 0.4f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = failure.appName.ifBlank { failure.packageName.ifBlank { "#${failure.updateId}" } },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (failure.packageName.isNotBlank()) {
                            Text(
                                text = failure.packageName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (failure.sourceName.isNotBlank()) {
                            Text(
                                text = stringResource(R.string.install_failure_source_prefix, failure.sourceName),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.errorContainer
                    ) {
                        Text(
                            text = localizedFailureReasonLabel(failure.reason),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }

                    val displayMessage = failure.userMessage?.takeIf { it.isNotBlank() }
                        ?: stringResource(resolveFailureGuidanceRes(failure.reason))
                    Text(
                        text = displayMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    if (failure.isPermanentSecurityError) {
                        val securityCaution = stringResource(R.string.install_failure_sheet_security_caution)
                        if (displayMessage.trim() != securityCaution.trim()) {
                            Text(
                                text = securityCaution,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }

                    if (failure.reason == InstallFailureReason.PACKAGE_CONFLICT) {
                        failure.conflictingPackageName?.takeIf { it.isNotBlank() }?.let { otherPkg ->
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

                    failure.technicalDetail?.takeIf { it.isNotBlank() }?.let { detail ->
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
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                SelectionContainer {
                                    Text(
                                        text = detail,
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }
                            }
                        }
                    }

                    val recoveryActions = resolveDirectRecoveryActions(
                        reason = failure.reason,
                        conflictingPackageName = failure.conflictingPackageName,
                        fallbackUrl = failure.fallbackUrl,
                        packageName = failure.packageName
                    )

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for (action in recoveryActions) {
                            FilledTonalButton(
                                onClick = { onRecoveryAction(action, failure) },
                                shape = CircleShape,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text(text = localizedRecoveryActionLabel(action))
                            }
                        }

                        OutlinedButton(
                            onClick = { onCopyDetails(failure) },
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

                        if (showInListVisible && matchingAny != null) {
                            FilledTonalButton(
                                onClick = { onShowInList(matchingAny) },
                                shape = CircleShape,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text(text = stringResource(R.string.install_failure_show_card))
                            }
                        }

                        if (matchingAny != null && failure.reason != InstallFailureReason.PLAY_INTEGRITY_PROTECTED) {
                            if (failure.isPermanentSecurityError) {
                                OutlinedButton(
                                    onClick = { onRetry(matchingAny) },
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
                                    Text(text = stringResource(R.string.install_failure_retry_blocked))
                                }
                            } else {
                                Button(
                                    onClick = { onRetry(matchingAny) },
                                    shape = CircleShape,
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(text = stringResource(R.string.install_failure_retry))
                                }
                            }
                        }

                        resolveWikiUrlForInstallFailure(failure)?.let { wikiUrl ->
                            TextButton(
                                onClick = { onOpenWiki(wikiUrl) },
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

                        if (shouldShowReportIssueButton(failure)) {
                            TextButton(
                                onClick = { onReportIssue(failure) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.BugReport,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(text = stringResource(R.string.install_failure_report_issue_action))
                            }
                        }

                        TextButton(
                            onClick = { onDismissFailure(failure) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(text = stringResource(R.string.install_failure_dismiss))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun localizedFailureReasonLabel(reason: InstallFailureReason): String = when (reason) {
    InstallFailureReason.SIGNATURE_MISMATCH -> stringResource(R.string.install_failure_reason_signature)
    InstallFailureReason.INTEGRITY_INVALID_ARCHIVE -> stringResource(R.string.install_failure_reason_archive)
    InstallFailureReason.INTEGRITY_HASH_MISMATCH -> stringResource(R.string.install_failure_reason_hash)
    InstallFailureReason.INTEGRITY_PACKAGE_MISMATCH -> stringResource(R.string.install_failure_reason_package)
    InstallFailureReason.INTEGRITY_DOWNGRADE,
    InstallFailureReason.VERSION_DOWNGRADE -> stringResource(R.string.install_failure_reason_downgrade)
    InstallFailureReason.PACKAGE_CONFLICT -> stringResource(R.string.install_failure_reason_package_conflict)
    InstallFailureReason.COMPATIBILITY_ERROR -> stringResource(R.string.install_failure_reason_compat)
    InstallFailureReason.LOW_TARGET_SDK_BLOCKED -> stringResource(R.string.install_failure_reason_low_target_sdk)
    InstallFailureReason.PLAY_INTEGRITY_PROTECTED -> stringResource(R.string.install_failure_reason_play_integrity)
    InstallFailureReason.PLAY_ORIGIN_FALLBACK_BLOCKED -> stringResource(R.string.install_failure_reason_play_origin_fallback)
    InstallFailureReason.INSTALL_PERMISSION_REQUIRED -> stringResource(R.string.install_failure_reason_permission)
    InstallFailureReason.SAVE_APK_FAILED -> stringResource(R.string.install_failure_reason_save)
    InstallFailureReason.ABORTED -> stringResource(R.string.install_failure_reason_aborted)
    InstallFailureReason.STORAGE_FULL -> stringResource(R.string.install_failure_reason_storage)
    InstallFailureReason.INSTALL_BLOCKED -> stringResource(R.string.install_failure_reason_blocked)
    InstallFailureReason.INVALID_PACKAGE -> stringResource(R.string.install_failure_reason_invalid_package)
    InstallFailureReason.INSTALL_TIMEOUT -> stringResource(R.string.install_failure_reason_timeout)
    InstallFailureReason.CONFIRMATION_FAILED -> stringResource(R.string.install_failure_reason_confirmation_failed)
    InstallFailureReason.NETWORK_OFFLINE -> stringResource(R.string.install_failure_reason_network_offline)
    InstallFailureReason.DOWNLOAD_HTTP_ERROR -> stringResource(R.string.install_failure_reason_http_error)
    InstallFailureReason.DOWNLOAD_TRUNCATED -> stringResource(R.string.install_failure_reason_truncated)
    InstallFailureReason.DOWNLOAD_OVERSIZED -> stringResource(R.string.install_failure_reason_oversized)
    InstallFailureReason.SESSION_ERROR -> stringResource(R.string.install_failure_reason_session_error)
    InstallFailureReason.APKMIRROR_CLOUDFLARE_BLOCKED -> stringResource(R.string.install_failure_reason_apkmirror_cloudflare)
    InstallFailureReason.GENERIC -> stringResource(R.string.install_failure_reason_generic)
}

@Composable
internal fun localizedRecoveryActionLabel(action: InstallRecoveryAction): String = when (action) {
    InstallRecoveryAction.OPEN_INSTALL_SETTINGS -> stringResource(R.string.install_failure_action_install_settings)
    InstallRecoveryAction.OPEN_NOTIFICATION_SETTINGS -> stringResource(R.string.install_failure_action_notification_settings)
    InstallRecoveryAction.OPEN_INSTALLER_SETTINGS -> stringResource(R.string.install_failure_action_installer_settings)
    InstallRecoveryAction.OPEN_APP_INFO -> stringResource(R.string.install_failure_action_app_info)
    InstallRecoveryAction.OPEN_STORAGE_SETTINGS -> stringResource(R.string.install_failure_action_storage_settings)
    InstallRecoveryAction.OPEN_NETWORK_SETTINGS -> stringResource(R.string.install_failure_action_network_settings)
    InstallRecoveryAction.UNINSTALL_CONFLICTING_PACKAGE -> stringResource(R.string.install_failure_action_uninstall_conflict)
    InstallRecoveryAction.OPEN_IN_BROWSER -> stringResource(R.string.install_failure_action_open_browser)
    InstallRecoveryAction.OPEN_IN_PLAY_STORE -> stringResource(R.string.install_failure_action_open_play_store)
    InstallRecoveryAction.IGNORE_APP -> stringResource(R.string.install_failure_action_ignore_app)
}

internal fun buildFailureDiagnosticText(failure: UpdateFailure): String = buildString {
    if (failure.appName.isNotBlank()) appendLine("App: ${failure.appName}")
    if (failure.packageName.isNotBlank()) appendLine("Package: ${failure.packageName}")
    failure.conflictingPackageName?.takeIf { it.isNotBlank() }?.let { appendLine("Conflicting package: $it") }
    if (failure.sourceName.isNotBlank()) appendLine("Source: ${failure.sourceName}")
    appendLine("Reason: ${failure.reason.name}")
    if (failure.retryCount > 0) appendLine("Retries: ${failure.retryCount}")
    failure.userMessage?.takeIf { it.isNotBlank() }?.let { appendLine("Message: $it") }
    failure.technicalDetail?.takeIf { it.isNotBlank() }?.let { appendLine("Detail: $it") }
}.trim()
