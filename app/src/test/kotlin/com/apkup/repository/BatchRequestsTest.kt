package com.apkup.repository

import com.apkup.data.ui.SourceUpdateResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.UnknownHostException
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class BatchRequestsTest {

    @Before
    fun drainStaleUncaughtCoroutineExceptions() {
        try {
            runTest { }
        } catch (e: IllegalStateException) {
            if (e.javaClass.simpleName != "UncaughtExceptionsBeforeTest") {
                throw e
            }
        }
    }

    @Test
    fun requestConcurrentBatchesRetriesTransientIoExceptionAfter1500msVirtualTime() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val attempts = AtomicInteger(0)
        val attemptTimes = mutableListOf<Long>()
        val succeededBatches = mutableListOf<List<String>>()
        val failures = mutableListOf<Exception>()

        val result = requestConcurrentBatches(
            items = listOf("pkg.a", "pkg.b"),
            batchSize = 2,
            concurrency = 1,
            dispatcher = dispatcher,
            request = { batch ->
                attemptTimes += testScheduler.currentTime
                if (attempts.incrementAndGet() == 1) {
                    throw IOException("transient network glitch")
                }
                batch.map { "ok:$it" }
            },
            onFailure = { failures += it },
            onBatchSuccess = { succeededBatches += it }
        )

        assertEquals(2, attempts.get())
        assertEquals(listOf(0L, 1500L), attemptTimes)
        assertEquals(1500L, testScheduler.currentTime)
        assertEquals(listOf("ok:pkg.a", "ok:pkg.b"), result.responses)
        assertEquals(1, result.successfulRequests)
        assertEquals(0, result.failedRequests)
        assertEquals(listOf(listOf("pkg.a", "pkg.b")), succeededBatches)
        assertTrue(failures.isEmpty())
    }

    @Test
    fun requestConcurrentBatchesBypassesRetryOnUnknownHostStopSchedulingAndBisectableMultiItemBatch() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)

        // 1. UnknownHostException bypasses 1500ms retry
        val unknownHostAttempts = AtomicInteger(0)
        val unknownHostFailures = mutableListOf<Exception>()
        val unknownHostResult = requestConcurrentBatches<String, String>(
            items = listOf("pkg.a"),
            batchSize = 1,
            concurrency = 1,
            dispatcher = dispatcher,
            request = {
                unknownHostAttempts.incrementAndGet()
                throw UnknownHostException("dns failed")
            },
            onFailure = { unknownHostFailures += it }
        )
        assertEquals(1, unknownHostAttempts.get())
        assertEquals(0L, testScheduler.currentTime)
        assertEquals(0, unknownHostResult.successfulRequests)
        assertEquals(1, unknownHostResult.failedRequests)
        assertEquals(1, unknownHostFailures.size)

        // 2. stopSchedulingAfterFailure bypasses retry and halts remaining batches
        val stopAttempts = AtomicInteger(0)
        val stopFailures = mutableListOf<Exception>()
        val stopResult = requestConcurrentBatches<String, String>(
            items = listOf("pkg.a", "pkg.b"),
            batchSize = 1,
            concurrency = 1,
            dispatcher = dispatcher,
            request = {
                stopAttempts.incrementAndGet()
                throw IOException("rate limited")
            },
            stopSchedulingAfterFailure = { it is IOException },
            onFailure = { stopFailures += it }
        )
        assertEquals(1, stopAttempts.get())
        assertEquals(0L, testScheduler.currentTime)
        assertEquals(0, stopResult.successfulRequests)
        assertEquals(1, stopResult.failedRequests)
        assertEquals(1, stopFailures.size)

        // 3. Multi-item batch with shouldBisectFailure bypasses 1500ms retry and bisects immediately
        val requestedBatches = mutableListOf<List<String>>()
        val bisectResult = requestConcurrentBatches(
            items = listOf("pkg.a", "pkg.b"),
            batchSize = 2,
            concurrency = 1,
            dispatcher = dispatcher,
            request = { batch ->
                requestedBatches += batch
                if (batch.size > 1) {
                    throw IOException("batch too problematic")
                }
                batch.map { "ok:$it" }
            },
            shouldBisectFailure = { it is IOException }
        )
        assertEquals(0L, testScheduler.currentTime)
        assertEquals(
            listOf(listOf("pkg.a", "pkg.b"), listOf("pkg.a"), listOf("pkg.b")),
            requestedBatches
        )
        assertEquals(listOf("ok:pkg.a", "ok:pkg.b"), bisectResult.responses)
        assertEquals(2, bisectResult.successfulRequests)
        assertEquals(0, bisectResult.failedRequests)
    }

    @Test
    fun requestConcurrentBatchesStaggersParallelWorkersByWorkerStaggerMs() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val startTimes = Collections.synchronizedList(mutableListOf<Long>())

        val result = requestConcurrentBatches(
            items = listOf("b0", "b1", "b2"),
            batchSize = 1,
            concurrency = 3,
            workerStaggerMs = 200L,
            dispatcher = dispatcher,
            request = { batch ->
                startTimes += testScheduler.currentTime
                delay(500L)
                batch
            }
        )

        assertEquals(3, result.successfulRequests)
        assertEquals(0, result.failedRequests)
        assertEquals(listOf(0L, 200L, 400L), startTimes.sorted())
        assertEquals(900L, testScheduler.currentTime)
    }

    @Test
    fun requestConcurrentBatchesAbortsSecondBisectionHalfWhenStopSchedulingSetDuringFirstHalf() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val requestedBatches = mutableListOf<List<String>>()
        val failures = mutableListOf<Exception>()

        val result = requestConcurrentBatches(
            items = listOf("a", "b", "c", "d"),
            batchSize = 4,
            concurrency = 1,
            dispatcher = dispatcher,
            request = { batch ->
                requestedBatches += batch
                when (batch) {
                    listOf("a", "b", "c", "d") -> throw IllegalStateException("bisect batch")
                    listOf("a", "b") -> throw IOException("cooldown active")
                    else -> batch
                }
            },
            shouldBisectFailure = { it is IllegalStateException },
            stopSchedulingAfterFailure = { it is IOException },
            onFailure = { failures += it }
        )

        assertEquals(listOf(listOf("a", "b", "c", "d"), listOf("a", "b")), requestedBatches)
        assertEquals(0, result.successfulRequests)
        assertEquals(1, result.failedRequests)
        assertEquals(1, failures.size)
        assertTrue(failures.single() is IOException)
        assertEquals(0L, testScheduler.currentTime)
    }

    @Test
    fun cancellationExceptionPropagatesAndCaptureUpdateSourceCheckEncapsulatesRegularErrors() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)

        // 1. requestSequentialBatches rethrows CancellationException unchanged
        var sequentialFailureCalled = false
        try {
            requestSequentialBatches<String, String>(
                items = listOf("a"),
                batchSize = 1,
                request = { throw CancellationException("seq-cancel") },
                onFailure = { sequentialFailureCalled = true }
            )
            fail("Expected CancellationException from requestSequentialBatches")
        } catch (expected: CancellationException) {
            assertEquals("seq-cancel", expected.message)
        }
        assertTrue(!sequentialFailureCalled)

        // 2. requestConcurrentBatches rethrows CancellationException unchanged
        var concurrentFailureCalled = false
        try {
            requestConcurrentBatches<String, String>(
                items = listOf("a"),
                batchSize = 1,
                concurrency = 1,
                dispatcher = dispatcher,
                request = { throw CancellationException("conc-cancel") },
                onFailure = { concurrentFailureCalled = true }
            )
            fail("Expected CancellationException from requestConcurrentBatches")
        } catch (expected: CancellationException) {
            assertEquals("conc-cancel", expected.message)
        }
        assertTrue(!concurrentFailureCalled)

        // 3. captureUpdateSourceCheck rethrows CancellationException unchanged
        var captureCancelFailureCalled = false
        try {
            captureUpdateSourceCheck<String>(
                check = { throw CancellationException("capture-cancel") },
                onFailure = { captureCancelFailureCalled = true }
            )
            fail("Expected CancellationException from captureUpdateSourceCheck")
        } catch (expected: CancellationException) {
            assertEquals("capture-cancel", expected.message)
        }
        assertTrue(!captureCancelFailureCalled)

        // 4. captureUpdateSourceCheck encapsulates non-cancellation exceptions and invokes onFailure
        var capturedException: Exception? = null
        val errorResult = captureUpdateSourceCheck<String>(
            check = { throw IllegalStateException("source failed") },
            onFailure = { capturedException = it }
        )
        assertTrue(capturedException is IllegalStateException)
        assertEquals("source failed", capturedException?.message)
        assertEquals(
            SourceUpdateResult<String>(
                updates = emptyList(),
                successfulRequests = 0,
                failedRequests = 1,
                failureSummary = "IllegalStateException"
            ),
            errorResult
        )
    }
}
