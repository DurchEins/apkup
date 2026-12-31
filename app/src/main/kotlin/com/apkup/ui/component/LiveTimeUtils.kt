package com.apkup.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

/**
 * Pure countdown calculation helper shared by leaf-scoped countdown composables and unit tests.
 */
fun remainingCountdownSeconds(
    targetUntilMillis: Long,
    nowMillis: Long = System.currentTimeMillis()
): Long = if (targetUntilMillis > nowMillis) {
    (targetUntilMillis - nowMillis + 999L) / 1_000L
} else {
    0L
}

/**
 * Lifecycle-aware, self-stopping 1 Hz countdown scoped to a leaf composable.
 * Does not launch any ticker coroutine when [targetUntilMillis] is <= 0 or already elapsed,
 * and stops automatically as soon as the remaining seconds reach 0 or the UI leaves STARTED.
 */
@Composable
fun rememberCountdownRemainingSeconds(targetUntilMillis: Long): Long {
    val lifecycleOwner = LocalLifecycleOwner.current
    var remainingSeconds by remember(targetUntilMillis) {
        mutableLongStateOf(remainingCountdownSeconds(targetUntilMillis))
    }

    LaunchedEffect(lifecycleOwner, targetUntilMillis) {
        if (targetUntilMillis <= 0L) {
            remainingSeconds = 0L
            return@LaunchedEffect
        }
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val now = System.currentTimeMillis()
                val remaining = remainingCountdownSeconds(targetUntilMillis, now)
                remainingSeconds = remaining
                if (remaining <= 0L) break
                val nextTickDelayMs = ((targetUntilMillis - now) % 1_000L).let { rem ->
                    if (rem == 0L) 1_000L else rem
                }.coerceIn(50L, 1_000L)
                delay(nextTickDelayMs)
            }
        }
    }
    return remainingSeconds
}

fun formatLiveCountdown(remainingSeconds: Long): String {
    val clamped = remainingSeconds.coerceAtLeast(0L)
    val minutes = clamped / 60L
    val seconds = clamped % 60L
    return if (minutes > 0L) {
        "${minutes}m ${seconds.toString().padStart(2, '0')}s"
    } else {
        "${seconds}s"
    }
}
