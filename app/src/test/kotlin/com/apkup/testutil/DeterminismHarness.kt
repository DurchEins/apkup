package com.apkup.testutil

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Deterministic synchronization gate for proving non-blocking caller behavior and controlled
 * concurrency overlap without wall-clock `Thread.sleep` delays.
 */
class SyncGate(parties: Int = 1) {
    private val enteredLatch = CountDownLatch(parties.coerceAtLeast(1))
    private val releaseLatch = CountDownLatch(1)

    fun signalEntered() {
        enteredLatch.countDown()
    }

    fun awaitEntered(timeoutMs: Long = 5_000L): Boolean =
        enteredLatch.await(timeoutMs, TimeUnit.MILLISECONDS)

    fun enterAndAwaitRelease(timeoutMs: Long = 5_000L): Boolean {
        enteredLatch.countDown()
        return releaseLatch.await(timeoutMs, TimeUnit.MILLISECONDS)
    }

    fun release() {
        releaseLatch.countDown()
    }

    fun awaitRelease(timeoutMs: Long = 5_000L): Boolean =
        releaseLatch.await(timeoutMs, TimeUnit.MILLISECONDS)

    fun isReleased(): Boolean = releaseLatch.count == 0L
}

/**
 * Deterministic N-party overlap barrier: blocks the first `parties - 1` arrivals until the Nth
 * concurrent participant arrives (or [timeoutMs] expires), proving real concurrency in < 1 ms.
 */
class ConcurrencyBarrier(parties: Int, private val timeoutMs: Long = 3_000L) {
    private val latch = CountDownLatch(parties.coerceAtLeast(1))

    fun arriveAndOverlap(): Boolean {
        latch.countDown()
        return latch.await(timeoutMs, TimeUnit.MILLISECONDS)
    }
}

/**
 * Thread-safe controllable clock for deterministic TTL, throttling, and virtual latency tests.
 */
class ManualClock(initialMillis: Long = 1_000_000L) {
    private val current = AtomicLong(initialMillis)

    fun nowMillis(): Long = current.get()

    fun set(millis: Long) {
        current.set(millis)
    }

    fun advanceBy(deltaMillis: Long): Long = current.addAndGet(deltaMillis)
}

/**
 * Coroutine-based condition waiter using `yield()` + `delay()` (never blocking OS threads with `Thread.sleep`).
 */
suspend fun awaitCondition(
    timeoutMs: Long = 5_000L,
    stepDelayMs: Long = 5L,
    predicate: () -> Boolean
) {
    if (predicate()) return
    withTimeout(timeoutMs) {
        while (!predicate()) {
            yield()
            delay(stepDelayMs)
        }
    }
}
