package com.apkup.util

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Collections
import java.util.Locale
import java.util.TreeMap

data class SourceHealthEntry(
    val sourceName: String,
    val lastSuccessMillis: Long = 0L,
    val lastErrorMillis: Long = 0L,
    val lastErrorMessage: String = "",
    val cooldownUntilMillis: Long = 0L,
    val lastDurationMillis: Long = 0L,
    val lastFoundUpdates: Int = 0,
    val rateLimitRemaining: Int? = null,
    val rateLimitTotal: Int? = null,
    val rateLimitResetAtMillis: Long = 0L
) {
    fun isCooldownActive(nowMillis: Long = System.currentTimeMillis()): Boolean =
        cooldownUntilMillis > nowMillis

    fun remainingCooldownSeconds(nowMillis: Long = System.currentTimeMillis()): Long =
        if (cooldownUntilMillis > nowMillis) (cooldownUntilMillis - nowMillis + 999L) / 1_000L else 0L

    fun remainingRateLimitResetSeconds(nowMillis: Long = System.currentTimeMillis()): Long =
        if (rateLimitResetAtMillis > nowMillis) (rateLimitResetAtMillis - nowMillis + 999L) / 1_000L else 0L

    /**
     * Returns the epoch timestamp (in millis) until which an active cooldown or exhausted
     * rate-limit (`rateLimitRemaining == 0`) countdown should tick, or `0L` if no active
     * countdown is needed.
     */
    fun activeCountdownTargetMillis(nowMillis: Long = System.currentTimeMillis()): Long {
        val cooldownTarget = if (cooldownUntilMillis > nowMillis) cooldownUntilMillis else 0L
        val resetTarget = if (rateLimitRemaining == 0 && rateLimitResetAtMillis > nowMillis) {
            rateLimitResetAtMillis
        } else {
            0L
        }
        return maxOf(cooldownTarget, resetTarget)
    }

    val hasRecentError: Boolean
        get() = lastErrorMillis > 0L && lastErrorMillis > lastSuccessMillis
}

object SourceHealthTracker {
    private val lock = Any()
    private val entries = TreeMap<String, SourceHealthEntry>(String.CASE_INSENSITIVE_ORDER)
    private val _entriesFlow = MutableStateFlow<Map<String, SourceHealthEntry>>(
        Collections.unmodifiableMap(TreeMap(String.CASE_INSENSITIVE_ORDER))
    )
    val entriesFlow: StateFlow<Map<String, SourceHealthEntry>> = _entriesFlow.asStateFlow()

    private fun publishSnapshotLocked() {
        val snapshot = TreeMap<String, SourceHealthEntry>(String.CASE_INSENSITIVE_ORDER)
        snapshot.putAll(entries)
        _entriesFlow.value = Collections.unmodifiableMap(snapshot)
    }

    private inline fun updateEntry(
        sourceName: String,
        transform: (key: String, prev: SourceHealthEntry?) -> SourceHealthEntry
    ) {
        val key = sourceName.trim()
        if (key.isEmpty()) return
        synchronized(lock) {
            val prev = entries[key]
            entries[key] = transform(key, prev)
            publishSnapshotLocked()
        }
    }

    fun recordSuccess(
        sourceName: String,
        foundUpdates: Int = 0,
        durationMillis: Long = 0L,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        updateEntry(sourceName) { key, prev ->
            (prev ?: SourceHealthEntry(sourceName = key)).copy(
                lastSuccessMillis = nowMillis,
                lastDurationMillis = durationMillis.coerceAtLeast(0L),
                lastFoundUpdates = foundUpdates.coerceAtLeast(0),
                lastErrorMessage = if ((prev?.cooldownUntilMillis ?: 0L) > nowMillis) prev?.lastErrorMessage.orEmpty() else ""
            )
        }
    }

    fun recordError(
        sourceName: String,
        message: String,
        cooldownDurationMillis: Long = 0L,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        val cooldownUntil = if (cooldownDurationMillis > 0L) nowMillis + cooldownDurationMillis else 0L
        updateEntry(sourceName) { key, prev ->
            (prev ?: SourceHealthEntry(sourceName = key)).copy(
                lastErrorMillis = nowMillis,
                lastErrorMessage = message.trim().take(240),
                cooldownUntilMillis = maxOf(prev?.cooldownUntilMillis ?: 0L, cooldownUntil)
            )
        }
    }

    fun recordCooldown(
        sourceName: String,
        cooldownUntilMillis: Long,
        reason: String = ""
    ) {
        updateEntry(sourceName) { key, prev ->
            val current = prev ?: SourceHealthEntry(sourceName = key)
            current.copy(
                cooldownUntilMillis = maxOf(current.cooldownUntilMillis, cooldownUntilMillis),
                lastErrorMessage = reason.trim().ifEmpty { current.lastErrorMessage }
            )
        }
    }

    fun recordRateLimit(
        sourceName: String,
        remaining: Int?,
        total: Int?,
        resetAtMillis: Long = 0L
    ) {
        if (remaining == null && total == null && resetAtMillis <= 0L) return
        updateEntry(sourceName) { key, prev ->
            val current = prev ?: SourceHealthEntry(sourceName = key)
            current.copy(
                rateLimitRemaining = remaining ?: current.rateLimitRemaining,
                rateLimitTotal = total ?: current.rateLimitTotal,
                rateLimitResetAtMillis = if (resetAtMillis > 0L) resetAtMillis else current.rateLimitResetAtMillis
            )
        }
    }

    /**
     * Parses standard HTTP rate-limit header values (`remaining`, `limit`, epoch-seconds `reset`),
     * updates [SourceHealthTracker], and returns a clamped cooldown duration in milliseconds
     * when reset is in the future (or [defaultCooldownMs] as fallback).
     */
    fun recordRateLimitHeaders(
        sourceName: String,
        remainingRaw: String?,
        totalRaw: String?,
        resetEpochSecondsRaw: String?,
        nowMillis: Long = System.currentTimeMillis(),
        defaultCooldownMs: Long = 10 * 60_000L
    ): Long {
        val remaining = remainingRaw?.trim()?.toIntOrNull()
        val total = totalRaw?.trim()?.toIntOrNull()
        val resetEpochSeconds = resetEpochSecondsRaw?.trim()?.toLongOrNull()
        val resetAtMillis = if (resetEpochSeconds != null && resetEpochSeconds > 0L) {
            resetEpochSeconds * 1_000L
        } else 0L
        recordRateLimit(
            sourceName = sourceName,
            remaining = remaining,
            total = total,
            resetAtMillis = resetAtMillis
        )
        return if (resetAtMillis > nowMillis) {
            (resetAtMillis - nowMillis).coerceIn(60_000L, 60 * 60_000L)
        } else {
            defaultCooldownMs
        }
    }

    fun snapshot(): List<SourceHealthEntry> =
        _entriesFlow.value.values.sortedBy { it.sourceName.lowercase(Locale.ROOT) }

    fun clear() {
        synchronized(lock) {
            entries.clear()
            publishSnapshotLocked()
        }
    }
}
