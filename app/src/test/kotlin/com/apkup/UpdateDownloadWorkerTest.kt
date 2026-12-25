package com.apkup

import android.app.Notification
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Resources
import android.os.Build
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.ForegroundUpdater
import androidx.work.ListenableWorker
import androidx.work.ProgressUpdater
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.impl.utils.taskexecutor.SerialExecutor
import androidx.work.impl.utils.taskexecutor.TaskExecutor
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.ApkMirrorResolver
import com.apkup.repository.RepoMappingManager
import com.apkup.util.AppJournal
import com.apkup.util.DownloadNotificationManager
import com.apkup.util.Downloader
import com.apkup.util.InstallLog
import com.apkup.util.SessionInstaller
import com.apkup.util.SnackBar
import com.apkup.util.Stringer
import com.apkup.worker.DownloadCoordinator
import com.apkup.worker.DownloadWorkerIssueType
import com.apkup.worker.UpdateDownloadWorker
import com.google.common.util.concurrent.ListenableFuture
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

class UpdateDownloadWorkerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var journal: AppJournal

    @Before
    fun setUp() {
        journal = AppJournal(journalFile = null)
        AppJournal.registerShared(journal)
    }

    @Test
    fun `doWork returns success immediately when queue has no active tasks`() = runTest {
        val adapter = FakeCoordinatorAdapter(activeQueueSequence = ArrayDeque(listOf(false)))
        var foregroundPromotions = 0
        var asyncUpdates = 0

        val worker = createWorker(
            adapter = adapter,
            setForegroundOverride = { foregroundPromotions++ },
            setForegroundAsyncOverride = {
                asyncUpdates++
                ImmediateListenableFuture.success()
            }
        )

        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        assertEquals(0, foregroundPromotions)
        assertEquals(0, asyncUpdates)
        assertEquals(0, adapter.drainCount)
        assertEquals(0, adapter.cancelledCount)
        assertTrue(adapter.reportedIssues.isEmpty())
    }

    @Test
    fun `doWork drains multiple iterations until queue empties and forwards foreground updates`() = runTest {
        val initialNotification = Notification()
        val progressNotification1 = Notification()
        val progressNotification2 = Notification()

        val adapter = FakeCoordinatorAdapter(
            activeQueueSequence = ArrayDeque(listOf(true, true, false)),
            initialNotification = initialNotification,
            drainAction = { iteration, onNotification ->
                when (iteration) {
                    1 -> onNotification(progressNotification1)
                    2 -> onNotification(progressNotification2)
                }
            }
        )
        val promotedInfos = mutableListOf<ForegroundInfo>()
        val updatedInfos = mutableListOf<ForegroundInfo>()

        val worker = createWorker(
            adapter = adapter,
            setForegroundOverride = { promotedInfos += it },
            setForegroundAsyncOverride = { info ->
                updatedInfos += info
                ImmediateListenableFuture.success()
            }
        )

        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        assertEquals(2, adapter.drainCount)
        assertEquals(1, promotedInfos.size)
        assertEquals(DownloadNotificationManager.NOTIFICATION_ID, promotedInfos.single().notificationId)
        assertSame(initialNotification, promotedInfos.single().notification)
        assertEquals(2, updatedInfos.size)
        assertSame(progressNotification1, updatedInfos[0].notification)
        assertSame(progressNotification2, updatedInfos[1].notification)
        assertEquals(0, adapter.cancelledCount)
        assertTrue(adapter.reportedIssues.isEmpty())
    }

    @Test
    fun `getForegroundInfo and wrapForegroundInfo handle pre-Q and Q-plus service types`() = runTest {
        val initialNotification = Notification()
        val adapter = FakeCoordinatorAdapter(
            activeQueueSequence = ArrayDeque(listOf(false)),
            initialNotification = initialNotification
        )
        val worker = createWorker(adapter = adapter)

        val info = worker.getForegroundInfo()
        assertEquals(DownloadNotificationManager.NOTIFICATION_ID, info.notificationId)
        assertSame(initialNotification, info.notification)

        val preQ = worker.wrapForegroundInfo(initialNotification, sdkInt = Build.VERSION_CODES.P)
        assertEquals(DownloadNotificationManager.NOTIFICATION_ID, preQ.notificationId)
        assertSame(initialNotification, preQ.notification)
        assertEquals(0, preQ.foregroundServiceType)

        val apiQ = worker.wrapForegroundInfo(initialNotification, sdkInt = Build.VERSION_CODES.Q)
        assertEquals(DownloadNotificationManager.NOTIFICATION_ID, apiQ.notificationId)
        assertSame(initialNotification, apiQ.notification)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, apiQ.foregroundServiceType)

        val api35 = worker.wrapForegroundInfo(initialNotification, sdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM)
        assertEquals(DownloadNotificationManager.NOTIFICATION_ID, api35.notificationId)
        assertSame(initialNotification, api35.notification)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, api35.foregroundServiceType)
    }

    @Test
    fun `doWork invokes onWorkerCancelled and rethrows CancellationException during drain`() = runTest {
        val cancellation = CancellationException("work cancelled mid-drain")
        val adapter = FakeCoordinatorAdapter(
            activeQueueSequence = ArrayDeque(listOf(true)),
            drainAction = { _, _ -> throw cancellation }
        )
        val worker = createWorker(
            adapter = adapter,
            setForegroundOverride = {}
        )

        try {
            worker.doWork()
            fail("Expected CancellationException to be rethrown")
        } catch (thrown: CancellationException) {
            assertSame(cancellation, thrown)
        }

        assertEquals(1, adapter.drainCount)
        assertEquals(1, adapter.cancelledCount)
        assertTrue(adapter.reportedIssues.isEmpty())
    }

    @Test
    fun `promoteToForegroundOrReport rethrows CancellationException without reporting issue or draining`() = runTest {
        val cancellation = CancellationException("cancelled before foreground promotion")
        val adapter = FakeCoordinatorAdapter(activeQueueSequence = ArrayDeque(listOf(true)))
        val worker = createWorker(
            adapter = adapter,
            setForegroundOverride = { throw cancellation }
        )

        try {
            worker.doWork()
            fail("Expected CancellationException to be rethrown")
        } catch (thrown: CancellationException) {
            assertSame(cancellation, thrown)
        }

        assertEquals(0, adapter.drainCount)
        assertEquals(0, adapter.cancelledCount)
        assertTrue(adapter.reportedIssues.isEmpty())
    }

    @Test
    fun `promoteToForegroundOrReport reports expected and unexpected errors as foreground blocked and continues draining`() =
        runTest {
            val errors = listOf(
                SecurityException("FGS permission denied"),
                IllegalStateException("Background start restricted"),
                RuntimeException("Unexpected notification failure")
            )

            errors.forEach { failure ->
                val adapter = FakeCoordinatorAdapter(activeQueueSequence = ArrayDeque(listOf(true, false)))
                val worker = createWorker(
                    adapter = adapter,
                    setForegroundOverride = { throw failure }
                )

                val result = worker.doWork()

                assertEquals(ListenableWorker.Result.success(), result)
                assertEquals(1, adapter.drainCount)
                assertEquals(1, adapter.reportedIssues.size)
                val reported = adapter.reportedIssues.single()
                assertEquals("DownloadWorker", reported.tag)
                assertSame(failure, reported.error)
                assertTrue("Initial start errors must always set isForegroundBlocked=true", reported.isForegroundBlocked)
            }
        }

    @Test
    fun `updateForegroundNotificationOrReport classifies synchronous and asynchronous failures accurately`() = runTest {
        val syncSecurity = SecurityException("sync security rejection")
        val syncUnexpected = RuntimeException("sync binder error")
        val asyncIllegalState = IllegalStateException("async state restriction")
        val asyncIoCause = IOException("async IPC IO error")
        val asyncNullCauseExec = ExecutionException("null-cause execution failure", null)
        val asyncDirectSecurity = SecurityException("direct get security")
        val asyncDirectRuntime = RuntimeException("direct get runtime")

        val outcomes: ArrayDeque<() -> ListenableFuture<Void>> = ArrayDeque(
            listOf(
                { throw syncSecurity },
                { throw syncUnexpected },
                { ImmediateListenableFuture.failingWith { throw ExecutionException(asyncIllegalState) } },
                { ImmediateListenableFuture.failingWith { throw ExecutionException(asyncIoCause) } },
                { ImmediateListenableFuture.failingWith { throw asyncNullCauseExec } },
                { ImmediateListenableFuture.failingWith { throw CancellationException("ignored async cancel") } },
                { ImmediateListenableFuture.failingWith { throw asyncDirectSecurity } },
                { ImmediateListenableFuture.failingWith { throw asyncDirectRuntime } }
            )
        )

        val adapter = FakeCoordinatorAdapter(
            activeQueueSequence = ArrayDeque(listOf(true, false)),
            drainAction = { _, onNotification ->
                repeat(outcomes.size) {
                    onNotification(Notification())
                }
            }
        )
        val worker = createWorker(
            adapter = adapter,
            setForegroundOverride = {},
            setForegroundAsyncOverride = { outcomes.removeFirst().invoke() }
        )

        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        assertEquals(7, adapter.reportedIssues.size)

        assertReportedIssue(adapter.reportedIssues[0], syncSecurity, isForegroundBlocked = true)
        assertReportedIssue(adapter.reportedIssues[1], syncUnexpected, isForegroundBlocked = false)
        assertReportedIssue(adapter.reportedIssues[2], asyncIllegalState, isForegroundBlocked = true)
        assertReportedIssue(adapter.reportedIssues[3], asyncIoCause, isForegroundBlocked = false)
        assertReportedIssue(adapter.reportedIssues[4], asyncNullCauseExec, isForegroundBlocked = false)
        assertReportedIssue(adapter.reportedIssues[5], asyncDirectSecurity, isForegroundBlocked = true)
        assertReportedIssue(adapter.reportedIssues[6], asyncDirectRuntime, isForegroundBlocked = false)
    }

    @Test
    fun `DownloadCoordinator reportWorkerExecutionIssue logs to AppJournal and emits FOREGROUND_START_BLOCKED and FOREGROUND_UPDATE_FAILED`() =
        runTest {
            val baseDir = tempFolder.newFolder("worker_issue_base")
            val cacheDir = tempFolder.newFolder("worker_issue_cache")
            val fakeContext = createFakeContext(baseDir, cacheDir)
            val okHttp = OkHttpClient.Builder().build()
            val prefs = Prefs(InMemoryPrefsBackend())
            val installLog = InstallLog()

            val installer = SessionInstaller(context = null, installLog = installLog, prefs = prefs)
            val coordinator = DownloadCoordinator(
                context = fakeContext,
                downloader = Downloader(okHttp, okHttp),
                installer = installer,
                installLog = installLog,
                snackBar = SnackBar(),
                stringer = Stringer(fakeContext),
                prefs = prefs,
                apkMirrorResolver = ApkMirrorResolver(client = okHttp, minDelayMs = 0L),
                repoMappingManager = RepoMappingManager(context = null, prefs = prefs, gson = Gson()),
                notificationManager = DownloadNotificationManager(fakeContext),
                workSchedulerOverride = { _, _ -> }
            )
            try {
                val blockedDeferred = async(start = CoroutineStart.UNDISPATCHED) {
                    coordinator.workerIssueEvents.first()
                }
                coordinator.reportWorkerExecutionIssue(
                    tag = "DownloadWorker",
                    error = SecurityException("FGS start denied"),
                    isForegroundBlocked = true
                )
                val blockedIssue = blockedDeferred.await()

                assertEquals(DownloadWorkerIssueType.FOREGROUND_START_BLOCKED, blockedIssue.type)
                assertEquals("SecurityException: FGS start denied", blockedIssue.detail)
                assertTrue(
                    journal.entries().any { it.contains("DownloadWorker") && it.contains("SecurityException: FGS start denied") }
                )

                val updateFailedDeferred = async(start = CoroutineStart.UNDISPATCHED) {
                    coordinator.workerIssueEvents.first()
                }
                coordinator.reportWorkerExecutionIssue(
                    tag = "DownloadWorker",
                    error = RuntimeException("Notification update failed"),
                    isForegroundBlocked = false
                )
                val updateFailedIssue = updateFailedDeferred.await()

                assertEquals(DownloadWorkerIssueType.FOREGROUND_UPDATE_FAILED, updateFailedIssue.type)
                assertEquals("RuntimeException: Notification update failed", updateFailedIssue.detail)
                assertTrue(
                    journal.entries().any {
                        it.contains("DownloadWorker") && it.contains("RuntimeException: Notification update failed")
                    }
                )
            } finally {
                coordinator.close()
                installer.close()
            }
        }

    private fun assertReportedIssue(
        actual: ReportedIssue,
        expectedError: Throwable,
        isForegroundBlocked: Boolean
    ) {
        assertEquals("DownloadWorker", actual.tag)
        assertSame(expectedError, actual.error)
        assertEquals(isForegroundBlocked, actual.isForegroundBlocked)
    }

    @Suppress("RestrictedApi")
    private fun createWorker(
        adapter: UpdateDownloadWorker.CoordinatorAdapter,
        setForegroundOverride: (suspend (ForegroundInfo) -> Unit)? = null,
        setForegroundAsyncOverride: ((ForegroundInfo) -> ListenableFuture<Void>)? = null
    ): UpdateDownloadWorker {
        val baseDir = tempFolder.newFolder("worker_${UUID.randomUUID()}")
        val cacheDir = tempFolder.newFolder("worker_cache_${UUID.randomUUID()}")
        val context = createFakeContext(baseDir, cacheDir)
        val directExecutor = Executor { it.run() }
        val serialExecutor = object : SerialExecutor {
            override fun execute(command: Runnable) = command.run()
            override fun hasPendingTasks(): Boolean = false
        }
        val taskExecutor = object : TaskExecutor {
            private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            override fun getMainThreadExecutor(): Executor = directExecutor
            override fun getSerialTaskExecutor(): SerialExecutor = serialExecutor
            override fun getCoroutineScope(): CoroutineScope = scope
        }
        val workerFactory = object : WorkerFactory() {
            override fun createWorker(
                appContext: Context,
                workerClassName: String,
                workerParameters: WorkerParameters
            ): ListenableWorker? = null
        }
        val params = WorkerParameters(
            UUID.randomUUID(),
            Data.EMPTY,
            emptyList(),
            WorkerParameters.RuntimeExtras(),
            1,
            0,
            directExecutor,
            Dispatchers.Unconfined,
            taskExecutor,
            workerFactory,
            ProgressUpdater { _, _, _ -> ImmediateListenableFuture.success() },
            ForegroundUpdater { _, _, _ -> ImmediateListenableFuture.success() }
        )
        return UpdateDownloadWorker(context, params).apply {
            coordinatorAdapterOverride = adapter
            this.setForegroundOverride = setForegroundOverride
            this.setForegroundAsyncOverride = setForegroundAsyncOverride
        }
    }

    private fun createFakeContext(baseDir: File, cacheDir: File): Context {
        @Suppress("DEPRECATION")
        val fakeResources = object : Resources(null, null, null) {
            override fun getString(id: Int): String = "res:$id"
            override fun getString(id: Int, vararg formatArgs: Any?): String =
                "res:$id:${formatArgs.joinToString(",")}"
        }
        return object : ContextWrapper(null) {
            override fun getFilesDir(): File = baseDir
            override fun getCacheDir(): File = cacheDir
            override fun getApplicationContext(): Context = this
            override fun getPackageName(): String = "com.apkup.test"
            override fun getPackageManager(): PackageManager? = null
            override fun getResources(): Resources = fakeResources
        }
    }

    private data class ReportedIssue(
        val tag: String,
        val error: Throwable,
        val isForegroundBlocked: Boolean
    )

    private class FakeCoordinatorAdapter(
        private val activeQueueSequence: ArrayDeque<Boolean>,
        private val initialNotification: Notification = Notification(),
        private val drainAction: suspend (iteration: Int, onForegroundNotification: (Notification) -> Unit) -> Unit = { _, _ -> }
    ) : UpdateDownloadWorker.CoordinatorAdapter {

        var drainCount = 0
        var cancelledCount = 0
        val reportedIssues = mutableListOf<ReportedIssue>()

        override fun hasActiveTasks(): Boolean =
            if (activeQueueSequence.isNotEmpty()) activeQueueSequence.removeFirst() else false

        override fun buildInitialForegroundNotification(): Notification = initialNotification

        override suspend fun drainActiveQueue(onForegroundNotification: (Notification) -> Unit) {
            drainCount++
            drainAction(drainCount, onForegroundNotification)
        }

        override fun onWorkerCancelled() {
            cancelledCount++
        }

        override fun reportWorkerExecutionIssue(
            tag: String,
            error: Throwable,
            isForegroundBlocked: Boolean
        ) {
            reportedIssues += ReportedIssue(tag, error, isForegroundBlocked)
        }
    }

    private class ImmediateListenableFuture<T>(
        private val resolver: () -> T?
    ) : ListenableFuture<T> {

        companion object {
            fun success(): ImmediateListenableFuture<Void> = ImmediateListenableFuture { null }
            fun failingWith(block: () -> Nothing): ImmediateListenableFuture<Void> =
                ImmediateListenableFuture { block() }
        }

        override fun addListener(listener: Runnable, executor: Executor) {
            executor.execute(listener)
        }

        override fun cancel(mayInterruptIfRunning: Boolean): Boolean = false
        override fun isCancelled(): Boolean = false
        override fun isDone(): Boolean = true

        @Suppress("UNCHECKED_CAST")
        override fun get(): T = resolver() as T

        override fun get(timeout: Long, unit: TimeUnit): T = get()
    }
}
