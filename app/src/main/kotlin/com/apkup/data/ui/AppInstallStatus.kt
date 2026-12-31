package com.apkup.data.ui

import android.content.pm.PackageInstaller
import android.os.Build
import com.apkup.R
import com.apkup.util.ApkIntegrityException
import com.apkup.util.ApkIntegrityVerifier
import com.apkup.util.DownloadFailureException
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeoutException
import javax.net.ssl.SSLException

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
	PLAY_ORIGIN_FALLBACK_BLOCKED,
	INSTALL_PERMISSION_REQUIRED,
	SAVE_APK_FAILED,
	ABORTED,
	STORAGE_FULL,
	INSTALL_BLOCKED,
	INVALID_PACKAGE,
	INSTALL_TIMEOUT,
	CONFIRMATION_FAILED,
	NETWORK_OFFLINE,
	DOWNLOAD_HTTP_ERROR,
	DOWNLOAD_TRUNCATED,
	DOWNLOAD_OVERSIZED,
	SESSION_ERROR,
	APKMIRROR_CLOUDFLARE_BLOCKED,
	GENERIC
}

enum class InstallRecoveryAction {
	OPEN_INSTALL_SETTINGS,
	OPEN_NOTIFICATION_SETTINGS,
	OPEN_INSTALLER_SETTINGS,
	OPEN_APP_INFO,
	OPEN_STORAGE_SETTINGS,
	OPEN_NETWORK_SETTINGS,
	UNINSTALL_CONFLICTING_PACKAGE,
	OPEN_IN_BROWSER,
	OPEN_IN_PLAY_STORE,
	IGNORE_APP
}

data class OpenFailureDetailsRequest(
	val packageName: String = "",
	val updateId: Int = 0,
	val requestId: Long = 0L
)

sealed class OpenFailureDetailsOutcome {
	data class OpenTarget(val failure: UpdateFailure) : OpenFailureDetailsOutcome()
	data object OpenAll : OpenFailureDetailsOutcome()
	data class MissingRequestedFailure(val packageName: String) : OpenFailureDetailsOutcome()
}

data class PersistedUpdateFailure(
	val updateId: Int = 0,
	val packageName: String? = null,
	val appName: String? = null,
	val sourceName: String? = null,
	val reasonName: String? = null,
	val userMessage: String? = null,
	val technicalDetail: String? = null,
	val conflictingPackageName: String? = null,
	val isSaveOnly: Boolean = false,
	val timestampMs: Long = 0L,
	val retryCount: Int = 0,
	val fallbackUrl: String? = null
)

internal object FailurePersistenceSanitizer {
	private const val MAX_USER_MESSAGE_LENGTH = 500
	private const val MAX_TECHNICAL_DETAIL_LENGTH = 400
	private const val MAX_LABEL_LENGTH = 180
	private const val MAX_FALLBACK_URL_LENGTH = 300

	private val STACKTRACE_LINE_REGEX = Regex("""^\s*(?:at\s+[\w.$]+\(.*\)|\.\.\.\s*\d+\s+more)\s*$""")
	private val PRIVATE_PATH_REGEX = Regex(
		"""(?:/data/(?:user/\d+|data)|/storage/emulated/\d+|/sdcard)/[^\s,;)'"]+""",
		RegexOption.IGNORE_CASE
	)
	private val AUTH_BEARER_REGEX = Regex(
		"""(authorization\s*[:=]\s*bearer\s+)\S+""",
		RegexOption.IGNORE_CASE
	)
	private val BEARER_TOKEN_REGEX = Regex(
		"""(\bbearer\s+)[A-Za-z0-9._\-+/=]{8,}""",
		RegexOption.IGNORE_CASE
	)
	private val QUERY_SECRET_REGEX = Regex(
		"""([?&](?:token|key|api_key|apikey|access_token|auth|secret|signature|sig)=)[^&\s]+""",
		RegexOption.IGNORE_CASE
	)
	private val KV_SECRET_REGEX = Regex(
		"""\b(token|api_key|apikey|access_token|secret|password)\s*([:=])\s*\S+""",
		RegexOption.IGNORE_CASE
	)

	fun sanitizeText(raw: String?, maxLength: Int): String? {
		if (raw.isNullOrBlank()) return null
		val filteredLines = raw
			.lineSequence()
			.map { it.trimEnd() }
			.filter { line -> line.isNotBlank() && !STACKTRACE_LINE_REGEX.matches(line) }
			.toList()
		if (filteredLines.isEmpty()) return null
		val joined = filteredLines.joinToString("\n")
		val redacted = joined
			.replace(PRIVATE_PATH_REGEX, "<private-path>")
			.replace(AUTH_BEARER_REGEX, "$1<redacted>")
			.replace(BEARER_TOKEN_REGEX, "$1<redacted>")
			.replace(QUERY_SECRET_REGEX, "$1<redacted>")
			.replace(KV_SECRET_REGEX, "$1$2<redacted>")
			.trim()
		return redacted.takeIf { it.isNotEmpty() }?.take(maxLength)
	}

	fun sanitizeFallbackUrl(raw: String?): String? {
		val trimmed = raw?.trim().orEmpty()
		if (trimmed.isEmpty() || !trimmed.startsWith("https://", ignoreCase = true)) return null
		val withoutQuery = trimmed.substringBefore('?').substringBefore('#').trim()
		return withoutQuery.takeIf { it.length > "https://".length }?.take(MAX_FALLBACK_URL_LENGTH)
	}

	fun sanitizeConflictingPackageName(raw: String?): String? {
		val trimmed = raw?.trim().orEmpty()
		return trimmed.takeIf { it.isNotEmpty() && ApkIntegrityVerifier.isValidPackageName(it) }
	}

	fun toPersisted(failure: UpdateFailure): PersistedUpdateFailure? {
		val cleanPkg = failure.packageName.trim().take(MAX_LABEL_LENGTH)
		if (cleanPkg.isEmpty() && failure.updateId == 0) return null
		if (failure.timestampMs <= 0L) return null
		return PersistedUpdateFailure(
			updateId = failure.updateId,
			packageName = cleanPkg,
			appName = failure.appName.trim().take(MAX_LABEL_LENGTH),
			sourceName = failure.sourceName.trim().take(MAX_LABEL_LENGTH),
			reasonName = failure.reason.name,
			userMessage = sanitizeText(failure.userMessage, MAX_USER_MESSAGE_LENGTH),
			technicalDetail = sanitizeText(failure.technicalDetail, MAX_TECHNICAL_DETAIL_LENGTH),
			conflictingPackageName = sanitizeConflictingPackageName(failure.conflictingPackageName),
			isSaveOnly = failure.isSaveOnly,
			timestampMs = failure.timestampMs,
			retryCount = failure.retryCount.coerceAtLeast(0),
			fallbackUrl = sanitizeFallbackUrl(failure.fallbackUrl)
		)
	}

	fun fromPersisted(dto: PersistedUpdateFailure?): UpdateFailure? {
		if (dto == null) return null
		val cleanPkg = dto.packageName?.trim().orEmpty().take(MAX_LABEL_LENGTH)
		val updateId = dto.updateId
		if (cleanPkg.isEmpty() && updateId == 0) return null
		if (dto.timestampMs <= 0L) return null
		val reason = dto.reasonName?.trim()?.let { name ->
			InstallFailureReason.entries.firstOrNull { it.name == name }
		} ?: InstallFailureReason.GENERIC
		return UpdateFailure(
			updateId = updateId,
			packageName = cleanPkg,
			appName = dto.appName?.trim().orEmpty().take(MAX_LABEL_LENGTH),
			sourceName = dto.sourceName?.trim().orEmpty().take(MAX_LABEL_LENGTH),
			reason = reason,
			userMessage = sanitizeText(dto.userMessage, MAX_USER_MESSAGE_LENGTH),
			technicalDetail = sanitizeText(dto.technicalDetail, MAX_TECHNICAL_DETAIL_LENGTH),
			conflictingPackageName = sanitizeConflictingPackageName(dto.conflictingPackageName),
			isSaveOnly = dto.isSaveOnly,
			timestampMs = dto.timestampMs,
			retryCount = dto.retryCount.coerceAtLeast(0),
			fallbackUrl = sanitizeFallbackUrl(dto.fallbackUrl)
		)
	}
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
	val conflictingPackageName: String? = null,
	val isSaveOnly: Boolean = false,
	val timestampMs: Long = System.currentTimeMillis(),
	val isSelfUpdate: Boolean = false,
	val isInternalVerifierError: Boolean = false,
	val fallbackUrl: String? = null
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
	val retryCount: Int = 0,
	val fallbackUrl: String? = null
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
			InstallFailureReason.PLAY_INTEGRITY_PROTECTED,
			InstallFailureReason.DOWNLOAD_OVERSIZED,
			InstallFailureReason.APKMIRROR_CLOUDFLARE_BLOCKED -> false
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
		retryCount = nextRetryCount,
		fallbackUrl = status.fallbackUrl?.trim()?.takeIf { it.isNotBlank() }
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

internal fun resolveOpenFailureDetailsOutcome(
	request: OpenFailureDetailsRequest,
	failures: Map<String, UpdateFailure>
): OpenFailureDetailsOutcome {
	val requestedPackage = request.packageName.trim()
	val hasSpecificTarget = requestedPackage.isNotEmpty() || request.updateId != 0
	if (hasSpecificTarget) {
		val targetFailure = failures.values.firstOrNull { failure ->
			(requestedPackage.isNotEmpty() && failure.packageName == requestedPackage) ||
				(request.updateId != 0 && failure.updateId == request.updateId)
		}
		return if (targetFailure != null) {
			OpenFailureDetailsOutcome.OpenTarget(targetFailure)
		} else {
			OpenFailureDetailsOutcome.MissingRequestedFailure(packageName = requestedPackage)
		}
	}
	return if (failures.isNotEmpty()) {
		OpenFailureDetailsOutcome.OpenAll
	} else {
		OpenFailureDetailsOutcome.MissingRequestedFailure(packageName = "")
	}
}

internal fun resolveAutomationFailureReason(
	status: String,
	message: String?
): InstallFailureReason {
	val normalizedStatus = status.trim().uppercase(java.util.Locale.ROOT)
	val msg = message.orEmpty()
	return when {
		msg.contains("Play Integrity", ignoreCase = true) ||
			msg.contains("Pairip", ignoreCase = true) -> InstallFailureReason.PLAY_INTEGRITY_PROTECTED
		msg.contains("Play Store origin", ignoreCase = true) -> InstallFailureReason.PLAY_ORIGIN_FALLBACK_BLOCKED
		msg.contains("install unknown apps", ignoreCase = true) ||
			msg.contains("REQUEST_INSTALL_PACKAGES", ignoreCase = true) ||
			msg.contains("lacks permission", ignoreCase = true) -> InstallFailureReason.INSTALL_PERMISSION_REQUIRED
		msg.contains("not a valid upgrade", ignoreCase = true) ||
			msg.contains("downgrade", ignoreCase = true) -> InstallFailureReason.VERSION_DOWNGRADE
		normalizedStatus == "INVALID_ARGUMENT" -> InstallFailureReason.INVALID_PACKAGE
		normalizedStatus == "DENIED" -> InstallFailureReason.INSTALL_BLOCKED
		normalizedStatus == "NOT_FOUND" -> InstallFailureReason.GENERIC
		normalizedStatus == "BROWSER_REQUIRED" -> InstallFailureReason.GENERIC
		else -> InstallFailureReason.GENERIC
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
		InstallFailureReason.PLAY_INTEGRITY_PROTECTED,
		InstallFailureReason.NETWORK_OFFLINE,
		InstallFailureReason.DOWNLOAD_OVERSIZED -> null
		InstallFailureReason.LOW_TARGET_SDK_BLOCKED,
		InstallFailureReason.PLAY_ORIGIN_FALLBACK_BLOCKED ->
			"https://github.com/DurchEins/apkup/wiki/Shizuku-&-Background-Installation"
		InstallFailureReason.INSTALL_PERMISSION_REQUIRED ->
			"https://github.com/DurchEins/apkup/wiki/Installing-Unknown-Apps"
		InstallFailureReason.SIGNATURE_MISMATCH ->
			"https://github.com/DurchEins/apkup/wiki/Troubleshooting-Source-Errors#signature-conflicts"
		InstallFailureReason.APKMIRROR_CLOUDFLARE_BLOCKED ->
			"https://github.com/DurchEins/apkup/wiki/Troubleshooting-Source-Errors#apkmirror-cloudflare"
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
		InstallFailureReason.DOWNLOAD_HTTP_ERROR,
		InstallFailureReason.DOWNLOAD_TRUNCATED,
		InstallFailureReason.SESSION_ERROR,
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
		failure.reason != InstallFailureReason.PLAY_ORIGIN_FALLBACK_BLOCKED &&
		failure.reason != InstallFailureReason.INSTALL_PERMISSION_REQUIRED &&
		failure.reason != InstallFailureReason.INSTALL_BLOCKED &&
		failure.reason != InstallFailureReason.NETWORK_OFFLINE &&
		failure.reason != InstallFailureReason.DOWNLOAD_OVERSIZED &&
		failure.reason != InstallFailureReason.APKMIRROR_CLOUDFLARE_BLOCKED

internal fun classifyThrowableFailureReason(
	error: Throwable,
	isInstallPhase: Boolean = false
): InstallFailureReason {
	var current: Throwable? = error
	val visited = HashSet<Throwable>()
	while (current != null && visited.add(current)) {
		when (current) {
			is DownloadFailureException -> return current.reason
			is ApkIntegrityException -> return when (current.reason) {
				ApkIntegrityException.Reason.SIGNATURE_MISMATCH -> InstallFailureReason.SIGNATURE_MISMATCH
				ApkIntegrityException.Reason.HASH_MISMATCH -> InstallFailureReason.INTEGRITY_HASH_MISMATCH
				ApkIntegrityException.Reason.PACKAGE_MISMATCH -> InstallFailureReason.INTEGRITY_PACKAGE_MISMATCH
				ApkIntegrityException.Reason.VERSION_DOWNGRADE -> InstallFailureReason.INTEGRITY_DOWNGRADE
				ApkIntegrityException.Reason.INVALID_ARCHIVE -> InstallFailureReason.INTEGRITY_INVALID_ARCHIVE
			}
			is UnknownHostException,
			is ConnectException,
			is NoRouteToHostException,
			is SocketTimeoutException,
			is SocketException,
			is SSLException -> return InstallFailureReason.NETWORK_OFFLINE
			is EOFException -> return InstallFailureReason.DOWNLOAD_TRUNCATED
		}
		val msg = current.message.orEmpty()
		if (msg.contains("ENOSPC", ignoreCase = true) ||
			msg.contains("no space left", ignoreCase = true) ||
			msg.contains("insufficient storage", ignoreCase = true) ||
			msg.contains("INSTALL_FAILED_INSUFFICIENT_STORAGE", ignoreCase = true)
		) {
			return InstallFailureReason.STORAGE_FULL
		}
		if (msg.contains("oversized", ignoreCase = true) ||
			msg.contains("maximum allowed size", ignoreCase = true) ||
			msg.contains("exceeded maximum", ignoreCase = true)
		) {
			return InstallFailureReason.DOWNLOAD_OVERSIZED
		}
		if (msg.contains("truncated", ignoreCase = true) ||
			msg.contains("unexpected end of stream", ignoreCase = true) ||
			msg.contains("empty file", ignoreCase = true)
		) {
			return InstallFailureReason.DOWNLOAD_TRUNCATED
		}
		if (Regex("""\bHTTP\s+[45]\d{2}\b""", RegexOption.IGNORE_CASE).containsMatchIn(msg)) {
			return InstallFailureReason.DOWNLOAD_HTTP_ERROR
		}
		val isTimeoutSignal = current is InterruptedIOException ||
			current is TimeoutException ||
			msg.contains("timeout", ignoreCase = true) ||
			msg.contains("timed out", ignoreCase = true)
		if (isTimeoutSignal) {
			return if (isInstallPhase) {
				InstallFailureReason.INSTALL_TIMEOUT
			} else {
				InstallFailureReason.NETWORK_OFFLINE
			}
		}
		if (!isInstallPhase && (
			msg.contains("network", ignoreCase = true) ||
				msg.contains("offline", ignoreCase = true) ||
				msg.contains("unreachable", ignoreCase = true) ||
				msg.contains("connection reset", ignoreCase = true) ||
				msg.contains("connection refused", ignoreCase = true) ||
				msg.contains("unable to resolve host", ignoreCase = true)
			)
		) {
			return InstallFailureReason.NETWORK_OFFLINE
		}
		current = current.cause
	}
	if (isInstallPhase) {
		return InstallFailureReason.SESSION_ERROR
	}
	return if (error is IOException) InstallFailureReason.NETWORK_OFFLINE else InstallFailureReason.GENERIC
}

internal fun resolveFailureGuidanceRes(reason: InstallFailureReason): Int = when (reason) {
	InstallFailureReason.SIGNATURE_MISMATCH -> R.string.install_failure_guidance_signature_mismatch
	InstallFailureReason.INTEGRITY_INVALID_ARCHIVE -> R.string.install_failure_guidance_invalid_archive
	InstallFailureReason.INTEGRITY_HASH_MISMATCH -> R.string.install_failure_guidance_hash_mismatch
	InstallFailureReason.INTEGRITY_PACKAGE_MISMATCH -> R.string.install_failure_guidance_package_mismatch
	InstallFailureReason.INTEGRITY_DOWNGRADE -> R.string.install_failure_guidance_integrity_downgrade
	InstallFailureReason.VERSION_DOWNGRADE -> R.string.install_failure_guidance_version_downgrade
	InstallFailureReason.PACKAGE_CONFLICT -> R.string.install_failure_sheet_package_conflict_hint
	InstallFailureReason.COMPATIBILITY_ERROR -> R.string.install_failure_guidance_compatibility
	InstallFailureReason.LOW_TARGET_SDK_BLOCKED -> R.string.install_failure_guidance_low_target_sdk
	InstallFailureReason.PLAY_INTEGRITY_PROTECTED -> R.string.install_failure_guidance_play_integrity
	InstallFailureReason.PLAY_ORIGIN_FALLBACK_BLOCKED -> R.string.install_failure_guidance_play_origin_fallback
	InstallFailureReason.INSTALL_PERMISSION_REQUIRED -> R.string.permission_install_unknown_apps_message
	InstallFailureReason.SAVE_APK_FAILED -> R.string.install_failure_guidance_save_apk
	InstallFailureReason.ABORTED -> R.string.install_failure_guidance_aborted
	InstallFailureReason.STORAGE_FULL -> R.string.install_failure_guidance_storage_full
	InstallFailureReason.INSTALL_BLOCKED -> R.string.install_failure_guidance_install_blocked
	InstallFailureReason.INVALID_PACKAGE -> R.string.install_failure_guidance_invalid_package
	InstallFailureReason.INSTALL_TIMEOUT -> R.string.install_failure_guidance_install_timeout
	InstallFailureReason.CONFIRMATION_FAILED -> R.string.install_failure_guidance_confirmation_failed
	InstallFailureReason.NETWORK_OFFLINE -> R.string.install_failure_guidance_network_offline
	InstallFailureReason.DOWNLOAD_HTTP_ERROR -> R.string.install_failure_guidance_http_error
	InstallFailureReason.DOWNLOAD_TRUNCATED -> R.string.install_failure_guidance_truncated
	InstallFailureReason.DOWNLOAD_OVERSIZED -> R.string.install_failure_guidance_oversized
	InstallFailureReason.SESSION_ERROR -> R.string.install_failure_guidance_session_error
	InstallFailureReason.APKMIRROR_CLOUDFLARE_BLOCKED -> R.string.install_failure_guidance_apkmirror_cloudflare
	InstallFailureReason.GENERIC -> R.string.install_failure_guidance_generic
}

internal fun resolveDirectRecoveryActions(
	reason: InstallFailureReason,
	conflictingPackageName: String? = null,
	isAndroid13Plus: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
	fallbackUrl: String? = null,
	packageName: String? = null
): List<InstallRecoveryAction> = when (reason) {
	InstallFailureReason.INSTALL_PERMISSION_REQUIRED -> buildList {
		add(InstallRecoveryAction.OPEN_INSTALL_SETTINGS)
		if (isAndroid13Plus) {
			add(InstallRecoveryAction.OPEN_APP_INFO)
		}
	}
	InstallFailureReason.INSTALL_BLOCKED -> listOf(InstallRecoveryAction.OPEN_APP_INFO)
	InstallFailureReason.CONFIRMATION_FAILED -> listOf(
		InstallRecoveryAction.OPEN_NOTIFICATION_SETTINGS,
		InstallRecoveryAction.OPEN_APP_INFO
	)
	InstallFailureReason.STORAGE_FULL,
	InstallFailureReason.SAVE_APK_FAILED -> listOf(InstallRecoveryAction.OPEN_STORAGE_SETTINGS)
	InstallFailureReason.NETWORK_OFFLINE -> listOf(InstallRecoveryAction.OPEN_NETWORK_SETTINGS)
	InstallFailureReason.PACKAGE_CONFLICT -> buildList {
		val pkg = conflictingPackageName?.trim().orEmpty()
		if (pkg.isNotEmpty() && ApkIntegrityVerifier.isValidPackageName(pkg)) {
			add(InstallRecoveryAction.UNINSTALL_CONFLICTING_PACKAGE)
		}
		add(InstallRecoveryAction.OPEN_APP_INFO)
	}
	InstallFailureReason.APKMIRROR_CLOUDFLARE_BLOCKED -> buildList {
		val url = fallbackUrl?.trim().orEmpty()
		if (url.isNotEmpty() && com.apkup.repository.ApkMirrorResolver.isTrustedApkMirrorUrl(url)) {
			add(InstallRecoveryAction.OPEN_IN_BROWSER)
		}
	}
	InstallFailureReason.PLAY_INTEGRITY_PROTECTED -> buildList {
		val pkg = packageName?.trim().orEmpty()
		if (pkg.isNotEmpty() && ApkIntegrityVerifier.isValidPackageName(pkg)) {
			add(InstallRecoveryAction.OPEN_IN_PLAY_STORE)
			add(InstallRecoveryAction.IGNORE_APP)
		}
	}
	InstallFailureReason.LOW_TARGET_SDK_BLOCKED -> listOf(InstallRecoveryAction.OPEN_INSTALLER_SETTINGS)
	InstallFailureReason.PLAY_ORIGIN_FALLBACK_BLOCKED -> buildList {
		add(InstallRecoveryAction.OPEN_INSTALLER_SETTINGS)
		val pkg = packageName?.trim().orEmpty()
		if (pkg.isNotEmpty() && ApkIntegrityVerifier.isValidPackageName(pkg)) {
			add(InstallRecoveryAction.OPEN_IN_PLAY_STORE)
		}
	}
	else -> emptyList()
}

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
