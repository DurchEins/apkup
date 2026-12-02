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
 * Lifecycle-aware live clock that ticks every 1 second while an active countdown
 * ([highFrequency] = true) is visible, and drops to every 30 seconds otherwise.
 * Stops automatically when the UI is not in [Lifecycle.State.STARTED].
 */
@Composable
fun rememberLiveClockMillis(highFrequency: Boolean): Long {
    val lifecycleOwner = LocalLifecycleOwner.current
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(lifecycleOwner, highFrequency) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val intervalMs = if (highFrequency) 1_000L else 30_000L
            while (true) {
                nowMillis = System.currentTimeMillis()
                delay(intervalMs)
            }
        }
    }
    return nowMillis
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
