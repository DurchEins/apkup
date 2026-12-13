package com.apkup.data.ui

import android.content.pm.PackageInstaller

enum class InstallFailureReason {
	SIGNATURE_MISMATCH,
	INTEGRITY_INVALID_ARCHIVE,
	INTEGRITY_HASH_MISMATCH,
	INTEGRITY_PACKAGE_MISMATCH,
	INTEGRITY_DOWNGRADE,
	COMPATIBILITY_ERROR,
	SAVE_APK_FAILED,
	ABORTED,
	STORAGE_FULL,
	GENERIC
}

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
	val isSaveOnly: Boolean = false,
	val timestampMs: Long = System.currentTimeMillis()
)

data class UpdateFailure(
	val updateId: Int,
	val packageName: String,
	val appName: String,
	val sourceName: String,
	val reason: InstallFailureReason,
	val userMessage: String?,
	val technicalDetail: String?,
	val isSaveOnly: Boolean = false,
	val timestampMs: Long = System.currentTimeMillis()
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
}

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
		msg.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE", ignoreCase = true) ||
			msg.contains("INSTALL_FAILED_SHARED_USER_INCOMPATIBLE", ignoreCase = true) ||
			msg.contains("signatures do not match", ignoreCase = true) ||
			status == PackageInstaller.STATUS_FAILURE_CONFLICT -> InstallFailureReason.SIGNATURE_MISMATCH
		status == PackageInstaller.STATUS_FAILURE_ABORTED -> InstallFailureReason.ABORTED
		status == PackageInstaller.STATUS_FAILURE_STORAGE -> InstallFailureReason.STORAGE_FULL
		else -> InstallFailureReason.GENERIC
	}
}

internal fun applyInstallStatusToFailures(
	current: Map<String, UpdateFailure>,
	status: AppInstallStatus,
	updates: List<AppUpdate>
): Map<String, UpdateFailure> {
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
	val failure = UpdateFailure(
		updateId = status.id.takeIf { it != 0 } ?: (matchedUpdate?.id ?: 0),
		packageName = resolvedPackage,
		appName = resolvedName,
		sourceName = resolvedSource,
		reason = status.failureReason ?: InstallFailureReason.GENERIC,
		userMessage = status.userMessage?.takeIf { it.isNotBlank() },
		technicalDetail = status.technicalDetail?.takeIf { it.isNotBlank() },
		isSaveOnly = status.isSaveOnly,
		timestampMs = status.timestampMs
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
