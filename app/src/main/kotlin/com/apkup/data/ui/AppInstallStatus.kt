package com.apkup.data.ui

import android.content.pm.PackageInstaller
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

enum class InstallFailureReason {
	SIGNATURE_MISMATCH,
	INTEGRITY_INVALID_ARCHIVE,
	INTEGRITY_HASH_MISMATCH,
	INTEGRITY_PACKAGE_MISMATCH,
	INTEGRITY_DOWNGRADE,
	VERSION_DOWNGRADE,
	PACKAGE_CONFLICT,
	COMPATIBILITY_ERROR,
	LOW_TARGET_SDK_BLOCKED,
	PLAY_INTEGRITY_PROTECTED,
	INSTALL_PERMISSION_REQUIRED,
	SAVE_APK_FAILED,
	ABORTED,
	STORAGE_FULL,
	INSTALL_BLOCKED,
	INVALID_PACKAGE,
	INSTALL_TIMEOUT,
	CONFIRMATION_FAILED,
	GENERIC
}

data class OpenFailureDetailsRequest(
	val packageName: String = "",
	val updateId: Int = 0
)

data class AppInstallStatus(
	val success: Boolean,
	val id: Int,
	val snack: Boolean = true,
	val failureReason: InstallFailureReason? = null,
	val packageName: String = "",
	val appName: String = "",
	val sourceName: String = "",
	val userMessage: String? = null,
	val technicalDetail: String? = null,
	val conflictingPackageName: String? = null,
	val isSaveOnly: Boolean = false,
	val timestampMs: Long = System.currentTimeMillis(),
	val isSelfUpdate: Boolean = false,
	val isInternalVerifierError: Boolean = false
)

data class UpdateFailure(
	val updateId: Int,
	val packageName: String,
	val appName: String,
	val sourceName: String,
	val reason: InstallFailureReason,
	val userMessage: String?,
	val technicalDetail: String?,
	val conflictingPackageName: String? = null,
	val isSaveOnly: Boolean = false,
	val timestampMs: Long = System.currentTimeMillis(),
	val retryCount: Int = 0
) {
	val stableKey: String
		get() = packageName.trim().ifBlank { "id:$updateId" }

	val isPermanentSecurityError: Boolean
		get() = when (reason) {
			InstallFailureReason.SIGNATURE_MISMATCH,
			InstallFailureReason.INTEGRITY_INVALID_ARCHIVE,
			InstallFailureReason.INTEGRITY_HASH_MISMATCH,
			InstallFailureReason.INTEGRITY_PACKAGE_MISMATCH,
			InstallFailureReason.INTEGRITY_DOWNGRADE -> true
			else -> false
		}

	val isRetryableInBatch: Boolean
		get() = !isPermanentSecurityError && when (reason) {
			InstallFailureReason.COMPATIBILITY_ERROR,
			InstallFailureReason.ABORTED,
			InstallFailureReason.VERSION_DOWNGRADE,
			InstallFailureReason.PACKAGE_CONFLICT,
			InstallFailureReason.LOW_TARGET_SDK_BLOCKED,
			InstallFailureReason.PLAY_INTEGRITY_PROTECTED -> false
			else -> true
		}
}

data class TrackedUpdateFailure(
	val failure: UpdateFailure,
	val update: AppUpdate? = null,
	val retryableInBatch: Boolean = failure.isRetryableInBatch
)

sealed class JumpToErrorAction {
	data object None : JumpToErrorAction()
	data class ScrollAndOpenSingle(
		val index: Int,
		val failure: UpdateFailure,
		val update: AppUpdate
	) : JumpToErrorAction()
	data class OpenFailureSheet(val failures: List<UpdateFailure>) : JumpToErrorAction()
}

internal fun resolveInstallFailureReason(
	status: Int?,
	message: String?
): InstallFailureReason {
	val msg = message.orEmpty()
	return when {
		// Stage 1: Explicit signature / shared-user incompatibility errors
		msg.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE", ignoreCase = true) ||
			msg.contains("INSTALL_FAILED_SHARED_USER_INCOMPATIBLE", ignoreCase = true) ||
			msg.contains("signatures do not match", ignoreCase = true) -> InstallFailureReason.SIGNATURE_MISMATCH
		// Stage 2: Specific downgrade, package conflict, SDK, and ABI error codes
		msg.contains("INSTALL_FAILED_VERSION_DOWNGRADE", ignoreCase = true) -> InstallFailureReason.VERSION_DOWNGRADE
		msg.contains("INSTALL_FAILED_CONFLICTING_PROVIDER", ignoreCase = true) ||
			msg.contains("INSTALL_FAILED_DUPLICATE_PERMISSION", ignoreCase = true) ||
			msg.contains("INSTALL_FAILED_DUPLICATE_PACKAGE", ignoreCase = true) ||
			msg.contains("INSTALL_FAILED_ALREADY_EXISTS", ignoreCase = true) -> InstallFailureReason.PACKAGE_CONFLICT
		msg.contains("INSTALL_FAILED_DEPRECATED_SDK_VERSION", ignoreCase = true) ||
			msg.contains("deprecated target sdk", ignoreCase = true) -> InstallFailureReason.LOW_TARGET_SDK_BLOCKED
		msg.contains("INSTALL_FAILED_OLDER_SDK", ignoreCase = true) ||
			msg.contains("INSTALL_FAILED_NEWER_SDK", ignoreCase = true) ||
			msg.contains("INSTALL_FAILED_CPU_ABI_INCOMPATIBLE", ignoreCase = true) ||
			msg.contains("INSTALL_FAILED_NO_MATCHING_ABIS", ignoreCase = true) -> InstallFailureReason.COMPATIBILITY_ERROR
		// Stage 3: Coarse PackageInstaller status codes
		status == PackageInstaller.STATUS_FAILURE_CONFLICT -> InstallFailureReason.PACKAGE_CONFLICT
		status == PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> InstallFailureReason.COMPATIBILITY_ERROR
		status == PackageInstaller.STATUS_FAILURE_BLOCKED -> InstallFailureReason.INSTALL_BLOCKED
		status == PackageInstaller.STATUS_FAILURE_INVALID -> InstallFailureReason.INVALID_PACKAGE
		status == PackageInstaller.STATUS_FAILURE_TIMEOUT -> InstallFailureReason.INSTALL_TIMEOUT
		status == PackageInstaller.STATUS_FAILURE_ABORTED -> InstallFailureReason.ABORTED
		status == PackageInstaller.STATUS_FAILURE_STORAGE -> InstallFailureReason.STORAGE_FULL
		else -> InstallFailureReason.GENERIC
	}
}

internal fun applyInstallStatusToFailures(
	current: Map<String, UpdateFailure>,
	status: AppInstallStatus,
	updates: List<AppUpdate>,
	retryingKeys: Set<String> = emptySet()
): Map<String, UpdateFailure> {
	if (status.isSelfUpdate) return current
	if (status.success) {
		if (current.isEmpty()) return current
		val filtered = current.filterValues { failure ->
			val matchesPkg = status.packageName.isNotBlank() && failure.packageName == status.packageName
			val matchesId = status.id != 0 && failure.updateId == status.id
			!matchesPkg && !matchesId
		}
		return if (filtered.size == current.size) current else filtered
	}

	if (status.id == 0 && status.packageName.isBlank()) {
		return current
	}

	val matchedUpdate = updates.firstOrNull { u ->
		(status.packageName.isNotBlank() && u.packageName == status.packageName) ||
			(status.id != 0 && (u.id == status.id || u.alternativeUpdates.any { alt -> alt.id == status.id }))
	}
	val resolvedPackage = status.packageName.ifBlank { matchedUpdate?.packageName.orEmpty() }
	val resolvedName = status.appName.ifBlank { matchedUpdate?.name.orEmpty() }
	val resolvedSource = status.sourceName.ifBlank { matchedUpdate?.source?.name.orEmpty() }
	val resolvedUpdateId = status.id.takeIf { it != 0 } ?: (matchedUpdate?.id ?: 0)
	val candidateKey = resolvedPackage.trim().ifBlank { "id:$resolvedUpdateId" }
	val previousFailure = current[candidateKey]
		?: if (resolvedUpdateId != 0) current["id:$resolvedUpdateId"] else null
	val previousRetryCount = previousFailure?.retryCount ?: 0
	val nextRetryCount = if (candidateKey in retryingKeys || (resolvedUpdateId != 0 && "id:$resolvedUpdateId" in retryingKeys)) {
		previousRetryCount + 1
	} else {
		previousRetryCount
	}
	val failure = UpdateFailure(
		updateId = resolvedUpdateId,
		packageName = resolvedPackage,
		appName = resolvedName,
		sourceName = resolvedSource,
		reason = status.failureReason ?: InstallFailureReason.GENERIC,
		userMessage = status.userMessage?.takeIf { it.isNotBlank() },
		technicalDetail = status.technicalDetail?.takeIf { it.isNotBlank() },
		conflictingPackageName = status.conflictingPackageName?.trim()?.takeIf { it.isNotBlank() },
		isSaveOnly = status.isSaveOnly,
		timestampMs = status.timestampMs,
		retryCount = nextRetryCount
	)
	val next = current.toMutableMap()
	// Remove any legacy id-only entry for the same update if packageName is now known
	if (failure.packageName.isNotBlank() && failure.updateId != 0) {
		next.remove("id:${failure.updateId}")
	}
	next[failure.stableKey] = failure
	return next
}

internal fun findMatchingUpdate(failure: UpdateFailure, updates: List<AppUpdate>): AppUpdate? =
	updates.firstOrNull { u ->
		(failure.packageName.isNotBlank() && u.packageName == failure.packageName) ||
			(failure.updateId != 0 && (u.id == failure.updateId || u.alternativeUpdates.any { it.id == failure.updateId }))
	}

internal fun isUpdateFailed(update: AppUpdate, failures: Map<String, UpdateFailure>): Boolean {
	if (failures.isEmpty()) return false
	if (update.packageName.isNotBlank() && update.packageName in failures) return true
	return failures.values.any { failure ->
		failure.updateId != 0 &&
			(failure.updateId == update.id || update.alternativeUpdates.any { it.id == failure.updateId })
	}
}

internal fun resolveJumpToErrorAction(
	failures: Map<String, UpdateFailure>,
	displayedUpdates: List<AppUpdate>
): JumpToErrorAction {
	if (failures.isEmpty()) return JumpToErrorAction.None
	val ordered = failures.values.sortedByDescending { it.timestampMs }
	if (ordered.size == 1) {
		val single = ordered.single()
		val idx = displayedUpdates.indexOfFirst { u ->
			(single.packageName.isNotBlank() && u.packageName == single.packageName) ||
				(single.updateId != 0 && (u.id == single.updateId || u.alternativeUpdates.any { it.id == single.updateId }))
		}
		if (idx >= 0) {
			return JumpToErrorAction.ScrollAndOpenSingle(
				index = idx,
				failure = single,
				update = displayedUpdates[idx]
			)
		}
	}
	return JumpToErrorAction.OpenFailureSheet(ordered)
}

internal fun resolveWikiUrlForInstallFailure(failure: UpdateFailure): String? {
	return when (failure.reason) {
		InstallFailureReason.ABORTED,
		InstallFailureReason.STORAGE_FULL,
		InstallFailureReason.VERSION_DOWNGRADE,
		InstallFailureReason.PLAY_INTEGRITY_PROTECTED -> null
		InstallFailureReason.LOW_TARGET_SDK_BLOCKED ->
			"https://github.com/DurchEins/apkup/wiki/Shizuku-&-Background-Installation"
		InstallFailureReason.INSTALL_PERMISSION_REQUIRED ->
			"https://github.com/DurchEins/apkup/wiki/Installing-Unknown-Apps"
		InstallFailureReason.SIGNATURE_MISMATCH ->
			"https://github.com/DurchEins/apkup/wiki/Troubleshooting-Source-Errors#signature-conflicts"
		InstallFailureReason.PACKAGE_CONFLICT ->
			"https://github.com/DurchEins/apkup/wiki/Troubleshooting-Source-Errors#diagnostic-checklist"
		InstallFailureReason.INTEGRITY_INVALID_ARCHIVE,
		InstallFailureReason.INTEGRITY_HASH_MISMATCH,
		InstallFailureReason.INTEGRITY_PACKAGE_MISMATCH,
		InstallFailureReason.INTEGRITY_DOWNGRADE,
		InstallFailureReason.INVALID_PACKAGE -> {
			if (failure.sourceName.contains("apkmirror", ignoreCase = true)) {
				"https://github.com/DurchEins/apkup/wiki/Update-Sources,-Repository-Linking-&-Signature-Protection#23-direct-apkmirror-resolution--hardened-apkm-split-extraction"
			} else {
				"https://github.com/DurchEins/apkup/wiki/Troubleshooting-Source-Errors#diagnostic-checklist"
			}
		}
		InstallFailureReason.COMPATIBILITY_ERROR,
		InstallFailureReason.SAVE_APK_FAILED,
		InstallFailureReason.INSTALL_BLOCKED,
		InstallFailureReason.INSTALL_TIMEOUT,
		InstallFailureReason.CONFIRMATION_FAILED,
		InstallFailureReason.GENERIC -> {
			val combined = "${failure.userMessage.orEmpty()} ${failure.technicalDetail.orEmpty()}".lowercase()
			when {
				combined.contains("shizuku") ->
					"https://github.com/DurchEins/apkup/wiki/Shizuku-&-Background-Installation"
				combined.contains("play protect") ||
					combined.contains("24h") ||
					combined.contains("verification_failure") ->
					"https://github.com/DurchEins/apkup/wiki/Google-24h-Lock-&-Keep-Android-Open"
				combined.contains("unknown apps") ||
					combined.contains("unbekannte apps") ||
					combined.contains("request_install_packages") ->
					"https://github.com/DurchEins/apkup/wiki/Installing-Unknown-Apps"
				else ->
					"https://github.com/DurchEins/apkup/wiki/Troubleshooting-Source-Errors#diagnostic-checklist"
			}
		}
	}
}

internal fun shouldShowReportIssueButton(failure: UpdateFailure): Boolean =
	failure.retryCount >= 2 &&
		failure.reason != InstallFailureReason.ABORTED &&
		failure.reason != InstallFailureReason.STORAGE_FULL &&
		failure.reason != InstallFailureReason.SIGNATURE_MISMATCH &&
		failure.reason != InstallFailureReason.PACKAGE_CONFLICT &&
		failure.reason != InstallFailureReason.VERSION_DOWNGRADE &&
		failure.reason != InstallFailureReason.LOW_TARGET_SDK_BLOCKED &&
		failure.reason != InstallFailureReason.PLAY_INTEGRITY_PROTECTED &&
		failure.reason != InstallFailureReason.INSTALL_PERMISSION_REQUIRED &&
		failure.reason != InstallFailureReason.INSTALL_BLOCKED

internal fun buildGitHubIssueUrlForInstallFailure(
	failure: UpdateFailure,
	appVersion: String,
	androidRelease: String,
	sdkInt: Int
): String {
	val appLabel = failure.appName.ifBlank { failure.packageName.ifBlank { "Update #${failure.updateId}" } }
	val title = "[Bug] Install failure (${failure.reason.name}) for $appLabel"
	val safeDetail = failure.technicalDetail.orEmpty().trim().take(400)
	val safeMsg = failure.userMessage.orEmpty().trim().take(250)
	val body = buildString {
		appendLine("### Failure Summary")
		appendLine("- **App:** $appLabel")
		if (failure.packageName.isNotBlank()) appendLine("- **Package:** ${failure.packageName}")
		failure.conflictingPackageName?.takeIf { it.isNotBlank() }?.let {
			appendLine("- **Conflicting Package:** $it")
		}
		if (failure.sourceName.isNotBlank()) appendLine("- **Source:** ${failure.sourceName}")
		appendLine("- **Reason:** ${failure.reason.name}")
		appendLine("- **Retries:** ${failure.retryCount}")
		if (appVersion.isNotBlank()) appendLine("- **ApkUp Version:** $appVersion")
		if (androidRelease.isNotBlank() || sdkInt > 0) {
			appendLine("- **Android:** $androidRelease (API $sdkInt)")
		}
		if (safeMsg.isNotEmpty()) {
			appendLine()
			appendLine("### Message")
			appendLine(safeMsg)
		}
		if (safeDetail.isNotEmpty()) {
			appendLine()
			appendLine("### Technical Detail")
			appendLine("```")
			appendLine(safeDetail)
			appendLine("```")
		}
	}.trim()

	fun encodeParam(value: String): String =
		URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")

	return "https://github.com/DurchEins/apkup/issues/new" +
		"?template=bug_report.yml" +
		"&labels=bug" +
		"&title=${encodeParam(title)}" +
		"&body=${encodeParam(body)}"
}
