package com.apkup.util

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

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

    val hasRecentError: Boolean
        get() = lastErrorMillis > 0L && lastErrorMillis >= lastSuccessMillis
}

object SourceHealthTracker {
    private val entries = ConcurrentHashMap<String, SourceHealthEntry>()
    private val _entriesFlow = MutableStateFlow<Map<String, SourceHealthEntry>>(emptyMap())
    val entriesFlow: StateFlow<Map<String, SourceHealthEntry>> = _entriesFlow.asStateFlow()

    private fun publishSnapshot() {
        _entriesFlow.value = entries.toMap()
    }

    fun recordSuccess(
        sourceName: String,
        foundUpdates: Int = 0,
        durationMillis: Long = 0L,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        val key = sourceName.trim()
        if (key.isEmpty()) return
        entries.compute(key) { _, prev ->
            (prev ?: SourceHealthEntry(sourceName = key)).copy(
                lastSuccessMillis = nowMillis,
                lastDurationMillis = durationMillis.coerceAtLeast(0L),
                lastFoundUpdates = foundUpdates.coerceAtLeast(0),
                lastErrorMessage = if ((prev?.cooldownUntilMillis ?: 0L) > nowMillis) prev?.lastErrorMessage.orEmpty() else ""
            )
        }
        publishSnapshot()
    }

    fun recordError(
        sourceName: String,
        message: String,
        cooldownDurationMillis: Long = 0L,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        val key = sourceName.trim()
        if (key.isEmpty()) return
        val cooldownUntil = if (cooldownDurationMillis > 0L) nowMillis + cooldownDurationMillis else 0L
        entries.compute(key) { _, prev ->
            (prev ?: SourceHealthEntry(sourceName = key)).copy(
                lastErrorMillis = nowMillis,
                lastErrorMessage = message.trim().take(240),
                cooldownUntilMillis = maxOf(prev?.cooldownUntilMillis ?: 0L, cooldownUntil)
            )
        }
        publishSnapshot()
    }

    fun recordCooldown(
        sourceName: String,
        cooldownUntilMillis: Long,
        reason: String = ""
    ) {
        val key = sourceName.trim()
        if (key.isEmpty()) return
        entries.compute(key) { _, prev ->
            val current = prev ?: SourceHealthEntry(sourceName = key)
            current.copy(
                cooldownUntilMillis = maxOf(current.cooldownUntilMillis, cooldownUntilMillis),
                lastErrorMessage = reason.trim().ifEmpty { current.lastErrorMessage }
            )
        }
        publishSnapshot()
    }

    fun recordRateLimit(
        sourceName: String,
        remaining: Int?,
        total: Int?,
        resetAtMillis: Long = 0L
    ) {
        val key = sourceName.trim()
        if (key.isEmpty()) return
        if (remaining == null && total == null && resetAtMillis <= 0L) return
        entries.compute(key) { _, prev ->
            val current = prev ?: SourceHealthEntry(sourceName = key)
            current.copy(
                rateLimitRemaining = remaining ?: current.rateLimitRemaining,
                rateLimitTotal = total ?: current.rateLimitTotal,
                rateLimitResetAtMillis = if (resetAtMillis > 0L) resetAtMillis else current.rateLimitResetAtMillis
            )
        }
        publishSnapshot()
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
        entries.values.sortedBy { it.sourceName.lowercase() }

    fun clear() {
        entries.clear()
        publishSnapshot()
    }
}
