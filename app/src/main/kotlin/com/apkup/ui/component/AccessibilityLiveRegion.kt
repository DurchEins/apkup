package com.apkup.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.delay
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * Pure Kotlin helper that throttles rapid progress updates (0..100%) to fixed milestones
 * (default: 0%, 25%, 50%, 75%, 100%) or discrete phase changes so TalkBack's speech queue
 * is never flooded with per-percent or per-byte announcements.
 */
class ProgressAnnouncementThrottler(
    milestones: List<Int> = DEFAULT_MILESTONES
) {
    private val sortedMilestones: List<Int> = milestones
        .map { it.coerceIn(0, 100) }
        .distinct()
        .sorted()
        .ifEmpty { DEFAULT_MILESTONES }

    var lastAnnouncedMilestone: Int? = null
        private set

    var lastAnnouncedPhase: String? = null
        private set

    var lastAnnouncedMessage: String? = null
        private set

    /**
     * Maps any progress percentage into the highest configured milestone `<= clampedPercent`.
     */
    fun resolveMilestone(percent: Int): Int {
        val clamped = percent.coerceIn(0, 100)
        return sortedMilestones.lastOrNull { it <= clamped } ?: sortedMilestones.first()
    }

    /**
     * Returns `true` when [percent] reaches a new higher milestone in the current [phase],
     * or whenever [phase] transitions to a new discrete phase.
     */
    fun shouldAnnounceProgress(percent: Int, phase: String? = null): Boolean {
        val milestone = resolveMilestone(percent)
        val normalizedPhase = phase?.trim()?.takeIf { it.isNotEmpty() }
        val phaseChanged = normalizedPhase != lastAnnouncedPhase

        if (phaseChanged) {
            lastAnnouncedPhase = normalizedPhase
            lastAnnouncedMilestone = milestone
            return true
        }

        val previousMilestone = lastAnnouncedMilestone
        if (previousMilestone == null || milestone > previousMilestone) {
            lastAnnouncedMilestone = milestone
            return true
        }

        return false
    }

    /**
     * Formats and returns an announcement string only when [shouldAnnounceProgress] allows it
     * and the resulting message differs from [lastAnnouncedMessage].
     */
    fun announceProgress(
        percent: Int,
        phase: String? = null,
        format: (milestonePercent: Int) -> String
    ): String? {
        if (!shouldAnnounceProgress(percent, phase)) return null
        val milestone = resolveMilestone(percent)
        val candidate = format(milestone).trim()
        if (candidate.isEmpty() || candidate == lastAnnouncedMessage) return null
        lastAnnouncedMessage = candidate
        return candidate
    }

    /**
     * Deduplicates discrete status, counter, or error announcements so identical consecutive
     * messages are not re-spoken by TalkBack.
     */
    fun announceStatus(message: String?): String? {
        val normalized = message?.trim().orEmpty()
        if (normalized.isEmpty() || normalized == lastAnnouncedMessage) return null
        lastAnnouncedMessage = normalized
        return normalized
    }

    fun reset() {
        lastAnnouncedMilestone = null
        lastAnnouncedPhase = null
        lastAnnouncedMessage = null
    }

    companion object {
        val DEFAULT_MILESTONES: List<Int> = listOf(0, 25, 50, 75, 100)
    }
}

/**
 * Formats a concise, speech-friendly summary of multi-source scan progress for TalkBack.
 */
fun formatScanTrayAnnouncement(
    statuses: List<ScanSourceStatus>,
    activeLabel: (sources: String) -> String,
    completedLabel: (completedCount: Int, totalCount: Int, updatesFound: Int) -> String,
    failedLabel: (failedSources: String) -> String
): String? {
    if (statuses.isEmpty()) return null
    val activeNames = statuses.filter { it.isScanning }.map { it.name.trim() }.filter { it.isNotEmpty() }
    val failedNames = statuses.filter { !it.isScanning && it.isError }.map { it.name.trim() }.filter { it.isNotEmpty() }
    val completedSources = statuses.filter { !it.isScanning && !it.isError }
    val totalUpdatesFound = statuses.sumOf { it.updateCount.coerceAtLeast(0) }

    val parts = buildList {
        if (activeNames.isNotEmpty()) {
            add(activeLabel(activeNames.joinToString(", ")))
        }
        if (failedNames.isNotEmpty()) {
            add(failedLabel(failedNames.joinToString(", ")))
        }
        if (completedSources.isNotEmpty()) {
            add(completedLabel(completedSources.size, statuses.size, totalUpdatesFound))
        }
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(". ")
}

/**
 * Formats a progress milestone announcement cleanly with optional phase or source context.
 */
fun formatProgressMilestoneText(
    milestonePercent: Int,
    baseText: String,
    detail: String? = null
): String {
    val clamped = milestonePercent.coerceIn(0, 100)
    val cleanBase = baseText.trim()
    val cleanDetail = detail?.trim().orEmpty()
    return buildString {
        append(cleanBase)
        if (!cleanBase.contains("$clamped%")) {
            if (isNotEmpty()) append(", ")
            append("$clamped%")
        }
        if (cleanDetail.isNotEmpty()) {
            if (isNotEmpty()) append(", ")
            append(cleanDetail)
        }
    }
}

/**
 * Layout-neutral semantic live region that announces dynamic status updates to TalkBack
 * without altering visual layout in Standard or Accessible UI mode.
 *
 * Use [LiveRegionMode.Polite] for ongoing progress, counts, and non-blocking updates, and
 * [LiveRegionMode.Assertive] only for critical, blocking error states.
 */
@Composable
fun StatusAnnouncementRegion(
    announcement: String?,
    modifier: Modifier = Modifier,
    mode: LiveRegionMode = LiveRegionMode.Polite
) {
    val normalized = announcement?.trim().orEmpty()
    Box(
        modifier = modifier
            .size(0.dp)
            .semantics {
                liveRegion = mode
                if (normalized.isNotEmpty()) {
                    contentDescription = normalized
                }
            }
    )
}

/**
 * Convenience Composable that throttles continuous progress updates (0..100%) to milestone
 * intervals (0%, 25%, 50%, 75%, 100%) and phase transitions before emitting to
 * [StatusAnnouncementRegion].
 */
@Composable
fun ThrottledProgressAnnouncementRegion(
    progressPercent: Int?,
    phase: String?,
    formatProgress: (milestonePercent: Int) -> String,
    indeterminateMessage: String? = null,
    resetKey: Any? = Unit,
    modifier: Modifier = Modifier,
    mode: LiveRegionMode = LiveRegionMode.Polite
) {
    val throttler = remember(resetKey) { ProgressAnnouncementThrottler() }
    var currentAnnouncement by remember(resetKey) { mutableStateOf<String?>(null) }

    LaunchedEffect(progressPercent, phase, indeterminateMessage, resetKey) {
        val next = if (progressPercent != null) {
            throttler.announceProgress(
                percent = progressPercent,
                phase = phase,
                format = formatProgress
            )
        } else {
            throttler.announceStatus(indeterminateMessage)
        }
        if (next != null) {
            currentAnnouncement = next
        }
    }

    StatusAnnouncementRegion(
        announcement = currentAnnouncement,
        modifier = modifier,
        mode = mode
    )
}

/**
 * Debounced live region for incremental search/filter result announcements so TalkBack is
 * not spammed on every keystroke, while still reporting the settled result count politely.
 */
@Composable
fun DebouncedStatusAnnouncementRegion(
    announcement: String?,
    debounceMillis: Long = 350L,
    modifier: Modifier = Modifier,
    mode: LiveRegionMode = LiveRegionMode.Polite
) {
    var settledAnnouncement by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(announcement, debounceMillis) {
        val normalized = announcement?.trim().orEmpty()
        if (normalized.isEmpty()) {
            settledAnnouncement = null
            return@LaunchedEffect
        }
        if (debounceMillis > 0L) {
            delay(debounceMillis)
        }
        settledAnnouncement = normalized
    }

    StatusAnnouncementRegion(
        announcement = settledAnnouncement,
        modifier = modifier,
        mode = mode
    )
}
