package com.apkup.worker

import com.apkup.data.ui.AppInstallStatus
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.TrackedUpdateFailure
import com.apkup.data.ui.UpdateFailure
import com.apkup.data.ui.resolveAutomationFailureReason
import com.apkup.data.ui.resolveFailureGuidanceRes
import com.apkup.prefs.Prefs
import com.apkup.util.Stringer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Lightweight application-scoped store for failed update attempts shared between
 * interactive [DownloadCoordinator] runs and background [ShizukuAutoUpdateRunner] jobs.
 *
 * Avoids instantiating the heavy [DownloadCoordinator] (and its OkHttp/resolver/scope graph)
 * in background WorkManager runs while keeping failure persistence, retry counts, and
 * [failedUpdatesFlow] completely unified across warm and cold starts.
 */
class UpdateFailureStore(
    private val prefs: Prefs,
    private val stringer: Stringer? = null,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val trackedFailures = ConcurrentHashMap<String, TrackedUpdateFailure>()
    private val retryingPreviousCounts = ConcurrentHashMap<String, Int>()

    private val _failedUpdatesFlow = MutableStateFlow<Map<String, TrackedUpdateFailure>>(emptyMap())
    val failedUpdatesFlow: StateFlow<Map<String, TrackedUpdateFailure>> = _failedUpdatesFlow.asStateFlow()

    private val _failedBatchUpdatesFlow = MutableStateFlow<List<AppUpdate>>(emptyList())
    val failedBatchUpdatesFlow: StateFlow<List<AppUpdate>> = _failedBatchUpdatesFlow.asStateFlow()

    init {
        restorePersistedFailures()
    }

    private fun restorePersistedFailures() {
        val restored = runCatching { prefs.readPersistedUpdateFailuresSafe(clock()) }.getOrDefault(emptyList())
        if (restored.isEmpty()) return
        synchronized(trackedFailures) {
            for (failure in restored) {
                trackedFailures[failure.stableKey] = TrackedUpdateFailure(
                    failure = failure,
                    update = null,
                    retryableInBatch = failure.isRetryableInBatch
                )
            }
            val snapshot = trackedFailures.toMap()
            _failedUpdatesFlow.value = snapshot
            _failedBatchUpdatesFlow.value = snapshot.values
                .filter { it.retryableInBatch }
                .mapNotNull { it.update }
        }
    }

    fun clearFailedUpdates() {
        trackedFailures.clear()
        retryingPreviousCounts.clear()
        publishFailedUpdates()
    }

    fun dismissFailure(stableKey: String) {
        val normalizedKey = stableKey.trim()
        if (normalizedKey.isEmpty()) return
        val keysToRemove = trackedFailures.entries.mapNotNull { (key, entry) ->
            if (key == normalizedKey ||
                entry.failure.packageName == normalizedKey ||
                entry.failure.stableKey == normalizedKey
            ) {
                key to entry
            } else {
                null
            }
        }
        if (keysToRemove.isNotEmpty()) {
            for ((key, removed) in keysToRemove) {
                trackedFailures.remove(key)
                retryingPreviousCounts.remove(key)
                retryingPreviousCounts.remove(removed.failure.stableKey)
                if (removed.failure.updateId != 0) {
                    retryingPreviousCounts.remove("id:${removed.failure.updateId}")
                }
            }
            publishFailedUpdates()
        }
    }

    fun recordAutomationFailure(
        packageName: String,
        appName: String? = null,
        status: String,
        message: String?,
        reason: InstallFailureReason? = null,
        update: AppUpdate? = null,
        fallbackUrl: String? = null,
        timestampMs: Long = clock()
    ) {
        val resolvedPackage = packageName.trim().ifBlank { update?.packageName?.trim().orEmpty() }
        val resolvedUpdateId = update?.id ?: 0
        if (resolvedPackage.isBlank() && resolvedUpdateId == 0) return

        val candidateKey = resolvedPackage.ifBlank { "id:$resolvedUpdateId" }
        val existing = trackedFailures[candidateKey]
            ?: if (resolvedUpdateId != 0) trackedFailures["id:$resolvedUpdateId"] else null

        val normalizedStatus = status.trim().uppercase(Locale.ROOT).ifBlank { "FAILED" }
        val normalizedMessage = message?.trim()?.takeIf { it.isNotEmpty() }
        val technicalDetail = "AUTOMATION_STATUS: $normalizedStatus"
        val resolvedReason = reason ?: run {
            val derived = resolveAutomationFailureReason(normalizedStatus, normalizedMessage)
            val preserveExisting = existing != null &&
                existing.failure.technicalDetail == technicalDetail &&
                existing.failure.reason != InstallFailureReason.GENERIC &&
                (derived == InstallFailureReason.GENERIC || existing.failure.userMessage == normalizedMessage)
            if (preserveExisting) {
                existing.failure.reason
            } else {
                derived
            }
        }
        val resolvedName = appName?.trim()?.takeIf { it.isNotEmpty() }
            ?: update?.name?.trim()?.takeIf { it.isNotEmpty() }
            ?: existing?.failure?.appName.orEmpty()
        val resolvedSource = update?.source?.name?.trim()?.takeIf { it.isNotEmpty() }
            ?: existing?.failure?.sourceName.orEmpty()
        val resolvedUserMessage = normalizedMessage
            ?: runCatching { stringer?.get(resolveFailureGuidanceRes(resolvedReason)) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
        val resolvedFallbackUrl = fallbackUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: existing?.failure?.fallbackUrl
        val finalUpdateId = resolvedUpdateId.takeIf { it != 0 } ?: (existing?.failure?.updateId ?: 0)

        val failure = UpdateFailure(
            updateId = finalUpdateId,
            packageName = resolvedPackage,
            appName = resolvedName,
            sourceName = resolvedSource,
            reason = resolvedReason,
            userMessage = resolvedUserMessage,
            technicalDetail = technicalDetail,
            conflictingPackageName = null,
            isSaveOnly = false,
            timestampMs = timestampMs,
            retryCount = existing?.failure?.retryCount ?: 0,
            fallbackUrl = resolvedFallbackUrl
        )
        if (failure.packageName.isNotBlank() && failure.updateId != 0) {
            trackedFailures.remove("id:${failure.updateId}")
        }
        trackedFailures[failure.stableKey] = TrackedUpdateFailure(
            failure = failure,
            update = update ?: existing?.update,
            retryableInBatch = false
        )
        publishFailedUpdates()
    }

    fun recordBackgroundFailure(
        update: AppUpdate,
        reason: InstallFailureReason,
        userMessage: String? = null,
        technicalDetail: String? = null,
        fallbackUrl: String? = null,
        timestampMs: Long = clock()
    ) {
        val status = AppInstallStatus(
            success = false,
            id = update.id,
            snack = false,
            failureReason = reason,
            packageName = update.packageName,
            appName = update.name,
            sourceName = update.source.name,
            userMessage = userMessage,
            technicalDetail = technicalDetail,
            isSaveOnly = false,
            timestampMs = timestampMs,
            fallbackUrl = fallbackUrl
        )
        recordFailure(status = status, update = update)
    }

    fun prepareRetryForKeys(keys: Collection<String>) {
        if (keys.isEmpty()) return
        var modified = false
        for (key in keys) {
            val existing = trackedFailures.remove(key) ?: continue
            retryingPreviousCounts[existing.failure.stableKey] = existing.failure.retryCount
            if (existing.failure.updateId != 0) {
                retryingPreviousCounts["id:${existing.failure.updateId}"] = existing.failure.retryCount
            }
            modified = true
        }
        if (modified) {
            publishFailedUpdates()
        }
    }

    fun prepareRetryForUpdate(update: AppUpdate): Boolean {
        val keysToRemove = trackedFailures.entries.mapNotNull { (key, entry) ->
            val matchesPkg = update.packageName.isNotBlank() &&
                (entry.failure.packageName == update.packageName || key == update.packageName)
            val matchesId = update.id != 0 && (
                entry.failure.updateId == update.id ||
                    entry.update?.id == update.id ||
                    update.alternativeUpdates.any { it.id == entry.failure.updateId }
                )
            if (matchesPkg || matchesId) key to entry else null
        }
        if (keysToRemove.isEmpty()) return false
        for ((key, entry) in keysToRemove) {
            trackedFailures.remove(key)
            retryingPreviousCounts[entry.failure.stableKey] = entry.failure.retryCount
            if (entry.failure.updateId != 0) {
                retryingPreviousCounts["id:${entry.failure.updateId}"] = entry.failure.retryCount
            }
            if (update.id != 0) {
                retryingPreviousCounts["id:${update.id}"] = entry.failure.retryCount
            }
        }
        return true
    }

    fun isAlreadyRecorded(status: AppInstallStatus): Boolean {
        val pkgKey = status.packageName.trim()
        val existing = when {
            pkgKey.isNotEmpty() -> trackedFailures[pkgKey]
            status.id != 0 -> trackedFailures["id:${status.id}"]
            else -> null
        } ?: return false
        return existing.failure.updateId == status.id &&
            existing.failure.timestampMs == status.timestampMs &&
            existing.failure.reason == (status.failureReason ?: InstallFailureReason.GENERIC)
    }

    fun recordFailure(status: AppInstallStatus, update: AppUpdate? = null) {
        if (status.isSelfUpdate) return
        val resolvedPackage = status.packageName.ifBlank { update?.packageName.orEmpty() }
        val resolvedName = status.appName.ifBlank { update?.name.orEmpty() }
        val resolvedSource = status.sourceName.ifBlank { update?.source?.name.orEmpty() }
        val resolvedUpdateId = status.id.takeIf { it != 0 } ?: (update?.id ?: 0)
        if (resolvedUpdateId == 0 && resolvedPackage.isBlank()) return

        val candidateKey = resolvedPackage.trim().ifBlank { "id:$resolvedUpdateId" }
        val existing = trackedFailures[candidateKey]
            ?: if (resolvedUpdateId != 0) trackedFailures["id:$resolvedUpdateId"] else null

        val prevFromRetry = retryingPreviousCounts.remove(candidateKey)
            ?: if (resolvedUpdateId != 0) retryingPreviousCounts.remove("id:$resolvedUpdateId") else null
        if (resolvedUpdateId != 0) {
            retryingPreviousCounts.remove("id:$resolvedUpdateId")
        }

        val nextRetryCount = if (prevFromRetry != null) {
            prevFromRetry + 1
        } else {
            existing?.failure?.retryCount ?: 0
        }

        val reason = status.failureReason ?: InstallFailureReason.GENERIC
        val resolvedUserMessage = status.userMessage?.takeIf { it.isNotBlank() }
            ?: runCatching { stringer?.get(resolveFailureGuidanceRes(reason)) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }

        val failure = UpdateFailure(
            updateId = resolvedUpdateId,
            packageName = resolvedPackage,
            appName = resolvedName,
            sourceName = resolvedSource,
            reason = reason,
            userMessage = resolvedUserMessage,
            technicalDetail = status.technicalDetail?.takeIf { it.isNotBlank() },
            conflictingPackageName = status.conflictingPackageName?.trim()?.takeIf { it.isNotBlank() },
            isSaveOnly = status.isSaveOnly,
            timestampMs = status.timestampMs,
            retryCount = nextRetryCount,
            fallbackUrl = status.fallbackUrl?.trim()?.takeIf { it.isNotBlank() }
        )
        if (failure.packageName.isNotBlank() && failure.updateId != 0) {
            trackedFailures.remove("id:${failure.updateId}")
        }
        trackedFailures[failure.stableKey] = TrackedUpdateFailure(
            failure = failure,
            update = update ?: existing?.update,
            retryableInBatch = failure.isRetryableInBatch
        )
        publishFailedUpdates()
    }

    fun clearFailureForSuccess(status: AppInstallStatus, resolvedPackageName: String) {
        clearFailureForPackage(packageName = resolvedPackageName, updateId = status.id)
    }

    fun clearFailureForPackage(packageName: String, updateId: Int = 0) {
        val pkg = packageName.trim()
        if (pkg.isNotEmpty()) {
            retryingPreviousCounts.remove(pkg)
        }
        if (updateId != 0) {
            retryingPreviousCounts.remove("id:$updateId")
        }
        if (trackedFailures.isEmpty()) return
        val keysToRemove = trackedFailures.entries.mapNotNull { (key, entry) ->
            val matchesPkg = pkg.isNotEmpty() && (entry.failure.packageName == pkg || key == pkg)
            val matchesId = updateId != 0 && (
                entry.failure.updateId == updateId ||
                    entry.update?.id == updateId ||
                    entry.update?.alternativeUpdates?.any { it.id == updateId } == true
                )
            if (matchesPkg || matchesId) key else null
        }
        if (keysToRemove.isNotEmpty()) {
            keysToRemove.forEach { trackedFailures.remove(it) }
            publishFailedUpdates()
        }
    }

    fun publishFailedUpdates() {
        val nowMs = clock()
        val snapshot = synchronized(trackedFailures) {
            val expiredKeys = trackedFailures.entries.mapNotNull { (key, entry) ->
                if (nowMs - entry.failure.timestampMs > Prefs.UPDATE_FAILURE_RETENTION_MS) key else null
            }
            expiredKeys.forEach { trackedFailures.remove(it) }
            if (trackedFailures.size > Prefs.MAX_PERSISTED_UPDATE_FAILURES) {
                val keysToDrop = trackedFailures.entries
                    .sortedByDescending { it.value.failure.timestampMs }
                    .drop(Prefs.MAX_PERSISTED_UPDATE_FAILURES)
                    .map { it.key }
                keysToDrop.forEach { trackedFailures.remove(it) }
            }
            val current = trackedFailures.toMap()
            _failedUpdatesFlow.value = current
            _failedBatchUpdatesFlow.value = current.values
                .filter { it.retryableInBatch }
                .mapNotNull { it.update }
            current
        }
        runCatching {
            prefs.writePersistedUpdateFailures(
                failures = snapshot.values.map { it.failure },
                nowMs = nowMs
            )
        }
    }
}
