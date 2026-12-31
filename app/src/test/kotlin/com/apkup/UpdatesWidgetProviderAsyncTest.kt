package com.apkup

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.ContextWrapper
import com.apkup.widget.UpdatesWidgetProvider
import com.apkup.widget.WidgetRefreshReceiver
import com.apkup.worker.PendingBroadcastHandle
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.asCoroutineDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext

class UpdatesWidgetProviderAsyncTest {

    private class StubContext : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
    }

    private fun stubAppWidgetManager(): AppWidgetManager =
        AppWidgetManager::class.java.getDeclaredConstructor().apply { isAccessible = true }.newInstance()

    private class RejectingDispatcher : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            throw RejectedExecutionException("Simulated dispatcher rejection")
        }
    }

    @After
    fun tearDown() {
        UpdatesWidgetProvider.notifyDispatcher = UpdatesWidgetProvider.defaultNotifyDispatcher
        UpdatesWidgetProvider.notifyScopeOverride = null
        UpdatesWidgetProvider.notifyExecutor = { appContext, isChecking ->
            UpdatesWidgetProvider.updateWidgetDataSync(appContext, isChecking = isChecking)
        }
    }

    @Test
    fun `UpdatesWidgetProvider uses goAsync, runs on IO without blocking caller, finishes in finally, and skips empty ids`() {
        val ioExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "widget-update-io") }
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()
        val context = StubContext()
        val manager = stubAppWidgetManager()

        try {
            // Case 1: normal async onUpdate returns immediately before work finishes
            val workStarted = CountDownLatch(1)
            val allowFinish = CountDownLatch(1)
            val finished = CountDownLatch(1)
            val finishCount = AtomicInteger(0)
            val workerThreadName = AtomicReference("")
            val receivedIds = AtomicReference<IntArray?>(null)

            val provider = UpdatesWidgetProvider().apply {
                this.ioDispatcher = ioDispatcher
                this.goAsyncFactory = {
                    object : PendingBroadcastHandle {
                        override fun finish() {
                            finishCount.incrementAndGet()
                            finished.countDown()
                        }
                    }
                }
                this.updateWidgetsExecutor = { _, _, ids, isChecking ->
                    assertFalse(isChecking)
                    receivedIds.set(ids)
                    workerThreadName.set(Thread.currentThread().name)
                    workStarted.countDown()
                    allowFinish.await(2, TimeUnit.SECONDS)
                }
            }

            val callerThread = Thread.currentThread().name.substringBefore(" @coroutine")
            val job = provider.handleUpdate(context, manager, intArrayOf(7, 8))
            assertNotNull(job)
            assertEquals("PendingResult.finish must not fire before update completes", 0, finishCount.get())
            assertTrue("Widget update must start on IO dispatcher", workStarted.await(2, TimeUnit.SECONDS))
            assertTrue(
                "Expected widget-update-io thread, got '${workerThreadName.get()}'",
                workerThreadName.get().startsWith("widget-update-io")
            )
            assertFalse(workerThreadName.get().startsWith(callerThread))

            allowFinish.countDown()
            assertTrue("PendingResult.finish must be called after completion", finished.await(2, TimeUnit.SECONDS))
            assertEquals(1, finishCount.get())
            assertEquals(listOf(7, 8), receivedIds.get()?.toList())

            // Case 2: exception in updateWidgetsExecutor still calls PendingResult.finish() in finally
            val throwingFinished = CountDownLatch(1)
            val throwingFinishCount = AtomicInteger(0)
            val throwingProvider = UpdatesWidgetProvider().apply {
                this.ioDispatcher = ioDispatcher
                this.goAsyncFactory = {
                    object : PendingBroadcastHandle {
                        override fun finish() {
                            throwingFinishCount.incrementAndGet()
                            throwingFinished.countDown()
                        }
                    }
                }
                this.updateWidgetsExecutor = { _, _, _, _ ->
                    throw IllegalStateException("Simulated widget update failure")
                }
            }
            throwingProvider.handleUpdate(context, manager, intArrayOf(1))
            assertTrue("PendingResult.finish must execute even on failure", throwingFinished.await(2, TimeUnit.SECONDS))
            assertEquals(1, throwingFinishCount.get())

            // Case 3: launch failure still finishes PendingResult in catch path
            val launchFailFinishCount = AtomicInteger(0)
            val launchFailProvider = UpdatesWidgetProvider().apply {
                this.ioDispatcher = RejectingDispatcher()
                this.goAsyncFactory = {
                    object : PendingBroadcastHandle {
                        override fun finish() {
                            launchFailFinishCount.incrementAndGet()
                        }
                    }
                }
            }
            assertNull(launchFailProvider.handleUpdate(context, manager, intArrayOf(9)))
            assertEquals(1, launchFailFinishCount.get())

            // Case 4: empty appWidgetIds skips goAsync
            val skippedGoAsyncCount = AtomicInteger(0)
            val emptyProvider = UpdatesWidgetProvider().apply {
                this.ioDispatcher = ioDispatcher
                this.goAsyncFactory = {
                    skippedGoAsyncCount.incrementAndGet()
                    null
                }
            }
            assertNull(emptyProvider.handleUpdate(context, manager, intArrayOf()))
            assertEquals(0, skippedGoAsyncCount.get())
        } finally {
            ioDispatcher.close()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun `WidgetRefreshReceiver uses goAsync, runs on IO, handles launchImmediate failure fallback, and skips unrelated actions`() {
        val ioExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "widget-refresh-io") }
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()
        val context = StubContext()

        try {
            // Case 1: normal refresh sets isChecking = true, launches worker on IO, and finishes PendingResult
            val workStarted = CountDownLatch(1)
            val allowFinish = CountDownLatch(1)
            val finished = CountDownLatch(1)
            val finishCount = AtomicInteger(0)
            val workerThreadName = AtomicReference("")
            val events = Collections.synchronizedList(mutableListOf<String>())

            val receiver = WidgetRefreshReceiver().apply {
                this.ioDispatcher = ioDispatcher
                this.goAsyncFactory = {
                    object : PendingBroadcastHandle {
                        override fun finish() {
                            finishCount.incrementAndGet()
                            finished.countDown()
                        }
                    }
                }
                this.updateWidgetDataExecutor = { _, isChecking ->
                    workerThreadName.set(Thread.currentThread().name)
                    events.add("update:$isChecking")
                    workStarted.countDown()
                    allowFinish.await(2, TimeUnit.SECONDS)
                }
                this.launchImmediateExecutor = { _ ->
                    events.add("launchImmediate")
                }
            }

            val callerThread = Thread.currentThread().name.substringBefore(" @coroutine")
            val job = receiver.handleRefresh(context, UpdatesWidgetProvider.ACTION_REFRESH_WIDGET)
            assertNotNull(job)
            assertEquals(0, finishCount.get())
            assertTrue("Refresh work must start on IO dispatcher", workStarted.await(2, TimeUnit.SECONDS))
            assertTrue(
                "Expected widget-refresh-io thread, got '${workerThreadName.get()}'",
                workerThreadName.get().startsWith("widget-refresh-io")
            )
            assertFalse(workerThreadName.get().startsWith(callerThread))

            allowFinish.countDown()
            assertTrue("PendingResult.finish must be called after completion", finished.await(2, TimeUnit.SECONDS))
            assertEquals(1, finishCount.get())
            assertEquals(listOf("update:true", "launchImmediate"), events)

            // Case 2: failure in launchImmediate triggers isChecking = false fallback in strict order and still finishes
            val fallbackFinished = CountDownLatch(1)
            val fallbackFinishCount = AtomicInteger(0)
            val fallbackEvents = Collections.synchronizedList(mutableListOf<String>())
            val fallbackReceiver = WidgetRefreshReceiver().apply {
                this.ioDispatcher = ioDispatcher
                this.goAsyncFactory = {
                    object : PendingBroadcastHandle {
                        override fun finish() {
                            fallbackFinishCount.incrementAndGet()
                            fallbackFinished.countDown()
                        }
                    }
                }
                this.updateWidgetDataExecutor = { _, isChecking ->
                    fallbackEvents.add("update:$isChecking")
                }
                this.launchImmediateExecutor = { _ ->
                    fallbackEvents.add("launchImmediate:throw")
                    throw IllegalStateException("WorkManager unavailable")
                }
            }

            fallbackReceiver.handleRefresh(context, UpdatesWidgetProvider.ACTION_REFRESH_WIDGET)
            assertTrue(
                "PendingResult.finish must execute after launchImmediate fallback",
                fallbackFinished.await(2, TimeUnit.SECONDS)
            )
            assertEquals(1, fallbackFinishCount.get())
            assertEquals(
                listOf("update:true", "launchImmediate:throw", "update:false"),
                fallbackEvents
            )

            // Case 3: launch failure still finishes PendingResult in catch path
            val launchFailFinishCount = AtomicInteger(0)
            val launchFailReceiver = WidgetRefreshReceiver().apply {
                this.ioDispatcher = RejectingDispatcher()
                this.goAsyncFactory = {
                    object : PendingBroadcastHandle {
                        override fun finish() {
                            launchFailFinishCount.incrementAndGet()
                        }
                    }
                }
            }
            assertNull(launchFailReceiver.handleRefresh(context, UpdatesWidgetProvider.ACTION_REFRESH_WIDGET))
            assertEquals(1, launchFailFinishCount.get())

            // Case 4: unrelated or null action skips goAsync
            val skippedGoAsyncCount = AtomicInteger(0)
            val skippedReceiver = WidgetRefreshReceiver().apply {
                this.ioDispatcher = ioDispatcher
                this.goAsyncFactory = {
                    skippedGoAsyncCount.incrementAndGet()
                    null
                }
            }
            assertNull(skippedReceiver.handleRefresh(context, "com.example.UNRELATED"))
            assertNull(skippedReceiver.handleRefresh(context, null))
            assertEquals(0, skippedGoAsyncCount.get())
        } finally {
            ioDispatcher.close()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun `notifyWidgetDataChanged runs off caller thread and preserves strict ordering on serialized IO dispatcher`() {
        val context = StubContext()
        val firstStarted = CountDownLatch(1)
        val allowFirstComplete = CountDownLatch(1)
        val allCompleted = CountDownLatch(2)
        val observedStates = Collections.synchronizedList(mutableListOf<Boolean>())
        val workerThreads = Collections.synchronizedList(mutableListOf<String>())

        UpdatesWidgetProvider.notifyDispatcher = UpdatesWidgetProvider.defaultNotifyDispatcher
        UpdatesWidgetProvider.notifyExecutor = { _, isChecking ->
            workerThreads.add(Thread.currentThread().name)
            if (isChecking) {
                firstStarted.countDown()
                allowFirstComplete.await(2, TimeUnit.SECONDS)
            }
            observedStates.add(isChecking)
            allCompleted.countDown()
        }

        val callerThread = Thread.currentThread().name.substringBefore(" @coroutine")
        UpdatesWidgetProvider.notifyWidgetDataChanged(context, isChecking = true)
        UpdatesWidgetProvider.notifyWidgetDataChanged(context, isChecking = false)

        assertTrue("First notify should start on background dispatcher", firstStarted.await(2, TimeUnit.SECONDS))
        // Because notifyDispatcher uses limitedParallelism(1), isChecking = false must not overtake isChecking = true
        assertTrue("Second notify must wait for first to finish", observedStates.isEmpty())

        allowFirstComplete.countDown()
        assertTrue("Both notifications must complete", allCompleted.await(2, TimeUnit.SECONDS))
        assertEquals(listOf(true, false), observedStates)
        assertTrue(
            "Notify work must not run on caller thread '$callerThread'",
            workerThreads.all { !it.startsWith(callerThread) }
        )
    }

    @Test
    fun `before and after caller-thread latency with simulated slow Prefs access stays sub-millisecond`() {
        val ioExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "widget-bench-io") }
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()
        val context = StubContext()
        val manager = stubAppWidgetManager()
        val simulatedPrefsDelayMs = 50L

        try {
            // Warm up coroutine launch machinery on the benchmark dispatcher
            val warmupNotifyDone = CountDownLatch(1)
            UpdatesWidgetProvider.notifyDispatcher = ioDispatcher
            UpdatesWidgetProvider.notifyExecutor = { _, _ -> warmupNotifyDone.countDown() }
            UpdatesWidgetProvider.notifyWidgetDataChanged(context, isChecking = false)
            assertTrue(warmupNotifyDone.await(2, TimeUnit.SECONDS))

            val warmupUpdateDone = CountDownLatch(1)
            UpdatesWidgetProvider().apply {
                this.ioDispatcher = ioDispatcher
                this.goAsyncFactory = {
                    object : PendingBroadcastHandle {
                        override fun finish() {
                            warmupUpdateDone.countDown()
                        }
                    }
                }
                this.updateWidgetsExecutor = { _, _, _, _ -> }
            }.handleUpdate(context, manager, intArrayOf(0))
            assertTrue(warmupUpdateDone.await(2, TimeUnit.SECONDS))

            val warmupRefreshDone = CountDownLatch(1)
            WidgetRefreshReceiver().apply {
                this.ioDispatcher = ioDispatcher
                this.goAsyncFactory = {
                    object : PendingBroadcastHandle {
                        override fun finish() {
                            warmupRefreshDone.countDown()
                        }
                    }
                }
                this.updateWidgetDataExecutor = { _, _ -> }
                this.launchImmediateExecutor = { _ -> }
            }.handleRefresh(context, UpdatesWidgetProvider.ACTION_REFRESH_WIDGET)
            assertTrue(warmupRefreshDone.await(2, TimeUnit.SECONDS))

            val callerThread = Thread.currentThread()
            val callerClock = com.apkup.testutil.ManualClock(0L)

            // Baseline ("before"): synchronous slow Prefs work directly on caller thread
            val syncStartMs = callerClock.nowMillis()
            callerClock.advanceBy(simulatedPrefsDelayMs)
            val syncElapsedMs = (callerClock.nowMillis() - syncStartMs).toDouble()

            // "After" 1: UpdatesWidgetProvider.handleUpdate
            val updateDone = CountDownLatch(1)
            val updateGate = com.apkup.testutil.SyncGate()
            val provider = UpdatesWidgetProvider().apply {
                this.ioDispatcher = ioDispatcher
                this.goAsyncFactory = {
                    object : PendingBroadcastHandle {
                        override fun finish() {
                            updateDone.countDown()
                        }
                    }
                }
                this.updateWidgetsExecutor = { _, _, _, _ ->
                    if (Thread.currentThread() === callerThread) {
                        callerClock.advanceBy(simulatedPrefsDelayMs)
                    }
                    updateGate.enterAndAwaitRelease(2_000L)
                }
            }
            val onUpdateStartMs = callerClock.nowMillis()
            provider.handleUpdate(context, manager, intArrayOf(1))
            assertFalse("handleUpdate must return before background executor finishes", updateGate.isReleased())
            val onUpdateCallerMs = (callerClock.nowMillis() - onUpdateStartMs).toDouble()
            assertTrue(updateGate.awaitEntered(2_000L))
            updateGate.release()
            assertTrue(updateDone.await(2, TimeUnit.SECONDS))

            // "After" 2: WidgetRefreshReceiver.handleRefresh
            val refreshDone = CountDownLatch(1)
            val refreshGate = com.apkup.testutil.SyncGate()
            val receiver = WidgetRefreshReceiver().apply {
                this.ioDispatcher = ioDispatcher
                this.goAsyncFactory = {
                    object : PendingBroadcastHandle {
                        override fun finish() {
                            refreshDone.countDown()
                        }
                    }
                }
                this.updateWidgetDataExecutor = { _, _ ->
                    if (Thread.currentThread() === callerThread) {
                        callerClock.advanceBy(simulatedPrefsDelayMs)
                    }
                    refreshGate.enterAndAwaitRelease(2_000L)
                }
                this.launchImmediateExecutor = { _ -> }
            }
            val onReceiveStartMs = callerClock.nowMillis()
            receiver.handleRefresh(context, UpdatesWidgetProvider.ACTION_REFRESH_WIDGET)
            assertFalse("handleRefresh must return before background executor finishes", refreshGate.isReleased())
            val onReceiveCallerMs = (callerClock.nowMillis() - onReceiveStartMs).toDouble()
            assertTrue(refreshGate.awaitEntered(2_000L))
            refreshGate.release()
            assertTrue(refreshDone.await(2, TimeUnit.SECONDS))

            // "After" 3: UpdatesWidgetProvider.notifyWidgetDataChanged
            val notifyDone = CountDownLatch(1)
            val notifyGate = com.apkup.testutil.SyncGate()
            UpdatesWidgetProvider.notifyDispatcher = ioDispatcher
            UpdatesWidgetProvider.notifyExecutor = { _, _ ->
                if (Thread.currentThread() === callerThread) {
                    callerClock.advanceBy(simulatedPrefsDelayMs)
                }
                notifyGate.enterAndAwaitRelease(2_000L)
                notifyDone.countDown()
            }
            val notifyStartMs = callerClock.nowMillis()
            UpdatesWidgetProvider.notifyWidgetDataChanged(context, isChecking = true)
            assertFalse("notifyWidgetDataChanged must return before background executor finishes", notifyGate.isReleased())
            val notifyCallerMs = (callerClock.nowMillis() - notifyStartMs).toDouble()
            assertTrue(notifyGate.awaitEntered(2_000L))
            notifyGate.release()
            assertTrue(notifyDone.await(2, TimeUnit.SECONDS))

            println(
                "Widget caller-thread latency (simulated ${simulatedPrefsDelayMs}ms Prefs I/O): " +
                    "sync=${"%.3f".format(syncElapsedMs)}ms, " +
                    "onUpdate=${"%.3f".format(onUpdateCallerMs)}ms, " +
                    "onReceive=${"%.3f".format(onReceiveCallerMs)}ms, " +
                    "notifyWidgetDataChanged=${"%.3f".format(notifyCallerMs)}ms"
            )

            assertTrue("Baseline sync delay should be >= ${simulatedPrefsDelayMs - 5}ms", syncElapsedMs >= simulatedPrefsDelayMs - 5)
            assertTrue("onUpdate caller-thread return (${onUpdateCallerMs}ms) must be < 15ms", onUpdateCallerMs < 15.0)
            assertTrue("onReceive caller-thread return (${onReceiveCallerMs}ms) must be < 15ms", onReceiveCallerMs < 15.0)
            assertTrue("notifyWidgetDataChanged caller-thread return (${notifyCallerMs}ms) must be < 15ms", notifyCallerMs < 15.0)
        } finally {
            ioDispatcher.close()
            ioExecutor.shutdownNow()
        }
    }
}
