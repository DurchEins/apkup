package com.apkup

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import com.apkup.data.ui.AppInstallStatus
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.Link
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.ApkMirrorResolver
import com.apkup.repository.RepoMappingManager
import com.apkup.util.DownloadNotificationManager
import com.apkup.util.DownloadStorageManager
import com.apkup.util.Downloader
import com.apkup.util.InstallLog
import com.apkup.util.SessionInstaller
import com.apkup.util.SnackBar
import com.apkup.util.Stringer
import com.apkup.worker.DownloadCoordinator
import com.apkup.worker.DownloadWorkerIssueType
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadCoordinatorEventDrivenDispatcherTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val coordinatorsToClose = mutableListOf<DownloadCoordinator>()
    private val installersToClose = mutableListOf<SessionInstaller>()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        coordinatorsToClose.forEach { it.close() }
        coordinatorsToClose.clear()
        installersToClose.forEach { it.close() }
        installersToClose.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun `follow-up update enqueued during slow download starts immediately in parallel and finishes before slow download`() = runBlocking {
        val baseDir = tempFolder.newFolder("ed_parallel_base")
        val cacheDir = tempFolder.newFolder("ed_parallel_cache")
        val fakeContext = createFakeContext(baseDir, cacheDir)
        val apkBytes = createMinimalValidApkZipBytes()

        val slowStarted = CountDownLatch(1)
        val releaseSlow = CountDownLatch(1)
        val slowDownloadCompleted = AtomicInteger(0)
        val activeDownloads = AtomicInteger(0)
        val maxConcurrentDownloads = AtomicInteger(0)
        val secondAndThirdStarted = CountDownLatch(2)
        val holdSecondAndThirdBriefly = CountDownLatch(1)

        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                val current = activeDownloads.incrementAndGet()
                maxConcurrentDownloads.accumulateAndGet(current, ::maxOf)
                try {
                    when {
                        url.contains("slow_1.apk") -> {
                            slowStarted.countDown()
                            releaseSlow.await(5, TimeUnit.SECONDS)
                            slowDownloadCompleted.incrementAndGet()
                        }
                        url.contains("fast_2.apk") || url.contains("fast_3.apk") -> {
                            secondAndThirdStarted.countDown()
                            holdSecondAndThirdBriefly.await(2, TimeUnit.SECONDS)
                        }
                    }
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(apkBytes.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                        .build()
                } finally {
                    activeDownloads.decrementAndGet()
                }
            }
            .build()

        val installLog = InstallLog()
        val installedIds = CopyOnWriteArrayList<Int>()
        val coordinator = createCoordinator(
            fakeContext = fakeContext,
            okHttp = okHttp,
            installLog = installLog,
            installedIds = installedIds
        )

        val slowUpdate = createUpdate(id = 9101, name = "Slow App", fileName = "slow_1.apk")
        val fastUpdate2 = createUpdate(id = 9102, name = "Fast App 2", fileName = "fast_2.apk")
        val fastUpdate3 = createUpdate(id = 9103, name = "Fast App 3", fileName = "fast_3.apk")
        val saveOnlyUpdate = createUpdate(id = 9104, name = "SaveOnly App 4", fileName = "save_4.apk")

        coordinator.enqueue(slowUpdate)
        assertTrue("Slow download should start promptly", slowStarted.await(5, TimeUnit.SECONDS))

        // Enqueue follow-up updates while slowUpdate is still downloading.
        val fast2Finished = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(15_000L) { installLog.status().first { it.id == fastUpdate2.id } }
        }
        val fast3Finished = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(15_000L) { installLog.status().first { it.id == fastUpdate3.id } }
        }
        coordinator.enqueue(fastUpdate2)
        coordinator.enqueue(fastUpdate3)

        assertTrue(
            "Both follow-up downloads must start immediately in parallel with slow download",
            secondAndThirdStarted.await(3, TimeUnit.SECONDS)
        )
        assertEquals(
            "Pipeline should reach full MAX_CONCURRENT_DOWNLOADS = 3 concurrency",
            3,
            maxConcurrentDownloads.get()
        )
        holdSecondAndThirdBriefly.countDown()

        val status2 = fast2Finished.await()
        val status3 = fast3Finished.await()
        assertTrue("Fast follow-up #2 should succeed before slow download finishes", status2.success)
        assertTrue("Fast follow-up #3 should succeed before slow download finishes", status3.success)
        assertEquals(
            "Slow download must still be in-flight when follow-up updates finish",
            0,
            slowDownloadCompleted.get()
        )

        // Also verify a saveOnly follow-up completes while slowUpdate is still running.
        val saveOnlyFinished = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(15_000L) { installLog.status().first { it.id == saveOnlyUpdate.id } }
        }
        coordinator.enqueue(saveOnlyUpdate, saveOnly = true)
        val saveStatus = saveOnlyFinished.await()
        assertTrue("saveOnly follow-up should complete while slow download is still active", saveStatus.isSaveOnly)
        assertEquals(0, slowDownloadCompleted.get())

        // Release slow download and confirm everything drains cleanly.
        releaseSlow.countDown()
        withTimeout(15_000L) {
            while (!installedIds.contains(slowUpdate.id) || coordinator.activeTasksFlow.value.isNotEmpty()) {
                delay(15)
            }
        }
        assertTrue(installedIds.containsAll(listOf(slowUpdate.id, fastUpdate2.id, fastUpdate3.id)))
        assertFalse(installedIds.contains(saveOnlyUpdate.id))
    }

    @Test
    fun `staggered queue benchmark achieves 3x download concurrency without wave barrier`() = runBlocking {
        val baseDir = tempFolder.newFolder("ed_bench_base")
        val cacheDir = tempFolder.newFolder("ed_bench_cache")
        val fakeContext = createFakeContext(baseDir, cacheDir)
        val apkBytes = createMinimalValidApkZipBytes()

        val perDownloadDelayMs = 500L
        val firstStarted = CountDownLatch(1)
        val activeDownloads = AtomicInteger(0)
        val maxConcurrentDownloads = AtomicInteger(0)

        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                val cur = activeDownloads.incrementAndGet()
                maxConcurrentDownloads.accumulateAndGet(cur, ::maxOf)
                try {
                    if (url.contains("bench_1.apk")) {
                        firstStarted.countDown()
                    }
                    Thread.sleep(perDownloadDelayMs)
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(apkBytes.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                        .build()
                } finally {
                    activeDownloads.decrementAndGet()
                }
            }
            .build()

        val installLog = InstallLog()
        val installedIds = CopyOnWriteArrayList<Int>()
        val coordinator = createCoordinator(
            fakeContext = fakeContext,
            okHttp = okHttp,
            installLog = installLog,
            installedIds = installedIds
        )

        val app1 = createUpdate(id = 9201, name = "Bench App 1", fileName = "bench_1.apk")
        val app2 = createUpdate(id = 9202, name = "Bench App 2", fileName = "bench_2.apk")
        val app3 = createUpdate(id = 9203, name = "Bench App 3", fileName = "bench_3.apk")

        coordinator.enqueue(app1)
        assertTrue("First download must start promptly", firstStarted.await(5, TimeUnit.SECONDS))
        // Start wall-clock measurement once the first download actually enters OkHttp so one-time
        // JVM/WorkManager/OkHttp initialization overhead does not skew the wave-barrier comparison.
        val startedAtNs = System.nanoTime()
        delay(25)
        coordinator.enqueue(app2)
        delay(25)
        coordinator.enqueue(app3)

        withTimeout(5_000L) {
            while (installedIds.size < 3 || coordinator.activeTasksFlow.value.isNotEmpty()) {
                delay(10)
            }
        }
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAtNs)
        println("Staggered 3-app queue benchmark elapsedMs=$elapsedMs maxConcurrentDownloads=${maxConcurrentDownloads.get()}")

        // With wave-blocking, app2 & app3 wait for app1 (~500ms) before starting (~500ms) => >= 1000ms
        // and maxConcurrentDownloads <= 2. Event-driven dispatch overlaps all 3 downloads well under 950ms.
        assertEquals(
            "Staggered 3-app queue must reach full concurrency of 3 without wave blocking",
            3,
            maxConcurrentDownloads.get()
        )
        assertTrue(
            "Expected staggered 3-app queue to complete well below wave-barrier time (elapsedMs=$elapsedMs, threshold=950ms)",
            elapsedMs < 950L
        )
    }

    @Test
    fun `atomic drainActiveQueue exit handoff never leaves concurrently enqueued follow-up update stuck across worker cycles`() = runBlocking {
        val baseDir = tempFolder.newFolder("ed_race_base")
        val cacheDir = tempFolder.newFolder("ed_race_cache")
        val fakeContext = createFakeContext(baseDir, cacheDir)
        val validApkBytes = createMinimalValidApkZipBytes()
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(validApkBytes.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                    .build()
            }
            .build()

        val installLog = InstallLog()
        val installedIds = CopyOnWriteArrayList<Int>()
        val scheduledWorkerRuns = AtomicInteger(0)
        val coordinator = createCoordinator(
            fakeContext = fakeContext,
            okHttp = okHttp,
            installLog = installLog,
            installedIds = installedIds,
            workSchedulerOverride = { _, _ -> scheduledWorkerRuns.incrementAndGet() }
        )

        val iterations = 15
        for (i in 0 until iterations) {
            val firstId = 9300 + i * 2
            val followUpId = firstId + 1
            val firstUpdate = createUpdate(id = firstId, name = "Cycle First $i", fileName = "cycle_first_$i.apk")
            val followUpUpdate = createUpdate(id = followUpId, name = "Cycle FollowUp $i", fileName = "cycle_followup_$i.apk")

            listOf(firstUpdate, followUpUpdate).forEach { upd ->
                val staging = DownloadStorageManager.getStagingDir(fakeContext, upd.id).apply { mkdirs() }
                File(staging, "base.apk").writeBytes(validApkBytes)
                Downloader.markStagingReady(staging, upd.versionCode)
            }

            coordinator.enqueue(firstUpdate)
            val workerJob = launch(Dispatchers.IO) {
                do {
                    coordinator.drainActiveQueue {}
                } while (coordinator.hasActiveTasks())
            }

            val enqueuer = launch(Dispatchers.Default) {
                while (!installedIds.contains(firstId)) {
                    delay(1)
                }
                coordinator.enqueue(followUpUpdate)
            }
            enqueuer.join()

            // If drainActiveQueue exited right before followUp was enqueued, WorkManager's
            // APPEND_OR_REPLACE runs a second worker cycle; simulate that if workerJob already ended.
            workerJob.join()
            if (coordinator.hasActiveTasks()) {
                coordinator.drainActiveQueue {}
            }

            withTimeout(15_000L) {
                while (!installedIds.contains(followUpId) || coordinator.activeTasksFlow.value.isNotEmpty()) {
                    delay(10)
                }
            }
            assertTrue("firstId=$firstId must be installed on iter=$i", installedIds.contains(firstId))
            assertTrue("followUpId=$followUpId must be installed on iter=$i", installedIds.contains(followUpId))
        }
        assertTrue("Expected WorkManager scheduling calls across cycles", scheduledWorkerRuns.get() >= iterations * 2)
    }

    @Test
    fun `cancelTask and cancelAll terminate active downloads cleanly without hanging drainActiveQueue`() = runBlocking {
        val baseDir = tempFolder.newFolder("ed_cancel_base")
        val cacheDir = tempFolder.newFolder("ed_cancel_cache")
        val fakeContext = createFakeContext(baseDir, cacheDir)
        val apkBytes = createMinimalValidApkZipBytes()

        val cancelTargetStarted = CountDownLatch(1)
        val cancelAllStarted = CountDownLatch(2)

        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                when {
                    url.contains("cancel_single.apk") -> {
                        cancelTargetStarted.countDown()
                        awaitCancellationOrTimeout(chain, 5_000L)
                    }
                    url.contains("cancel_all_") -> {
                        cancelAllStarted.countDown()
                        awaitCancellationOrTimeout(chain, 5_000L)
                    }
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(apkBytes.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                    .build()
            }
            .build()

        val installLog = InstallLog()
        val installedIds = CopyOnWriteArrayList<Int>()
        val coordinator = createCoordinator(
            fakeContext = fakeContext,
            okHttp = okHttp,
            installLog = installLog,
            installedIds = installedIds,
            workSchedulerOverride = { _, _ -> }
        )

        // Part 1: cancelTask cancels one slow download while another completes, and drainActiveQueue exits.
        val slowToCancel = createUpdate(id = 9401, name = "Cancel Single", fileName = "cancel_single.apk")
        val fastSurvivor = createUpdate(id = 9402, name = "Survivor", fileName = "survivor.apk")
        coordinator.enqueueBatch(listOf(slowToCancel, fastSurvivor))
        val drain1 = launch(Dispatchers.IO) { coordinator.drainActiveQueue {} }

        assertTrue("Slow task should start", cancelTargetStarted.await(5, TimeUnit.SECONDS))
        coordinator.cancelTask(slowToCancel.id)

        withTimeout(5_000L) { drain1.join() }
        assertTrue("Surviving task must complete after cancelTask", installedIds.contains(fastSurvivor.id))
        assertFalse("Cancelled task must not be installed", installedIds.contains(slowToCancel.id))
        assertTrue("Active tasks must be empty after drain1", coordinator.activeTasksFlow.value.isEmpty())

        // Part 2: cancelAll aborts all active downloads and drainActiveQueue exits without hanging.
        val all1 = createUpdate(id = 9403, name = "Cancel All 1", fileName = "cancel_all_1.apk")
        val all2 = createUpdate(id = 9404, name = "Cancel All 2", fileName = "cancel_all_2.apk")
        coordinator.enqueueBatch(listOf(all1, all2))
        val drain2 = launch(Dispatchers.IO) { coordinator.drainActiveQueue {} }

        assertTrue("Both tasks should start", cancelAllStarted.await(5, TimeUnit.SECONDS))
        coordinator.cancelAll()

        withTimeout(5_000L) { drain2.join() }
        assertTrue("Active tasks must be empty after cancelAll", coordinator.activeTasksFlow.value.isEmpty())
    }

    @Test
    fun `onWorkerCancelled aborts drainActiveQueue without hanging and moves open updates to failedBatchUpdatesFlow`() = runBlocking {
        val baseDir = tempFolder.newFolder("ed_worker_cancel_base")
        val cacheDir = tempFolder.newFolder("ed_worker_cancel_cache")
        val fakeContext = createFakeContext(baseDir, cacheDir)
        val apkBytes = createMinimalValidApkZipBytes()

        val downloadsStarted = CountDownLatch(3)
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                downloadsStarted.countDown()
                awaitCancellationOrTimeout(chain, 5_000L)
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(apkBytes.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                    .build()
            }
            .build()

        val installLog = InstallLog()
        val installedIds = CopyOnWriteArrayList<Int>()
        val coordinator = createCoordinator(
            fakeContext = fakeContext,
            okHttp = okHttp,
            installLog = installLog,
            installedIds = installedIds,
            workSchedulerOverride = { _, _ -> }
        )

        val issueDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5_000L) {
                coordinator.workerIssueEvents.first { it.type == DownloadWorkerIssueType.WORKER_INTERRUPTED }
            }
        }

        val regular1 = createUpdate(id = 9501, name = "Regular 1", fileName = "worker_reg_1.apk")
        val regular2 = createUpdate(id = 9502, name = "Regular 2", fileName = "worker_reg_2.apk")
        val saveOnly = createUpdate(id = 9503, name = "SaveOnly 3", fileName = "worker_save_3.apk")
        coordinator.enqueueBatch(listOf(regular1, regular2), saveOnly = false)
        coordinator.enqueue(saveOnly, saveOnly = true)

        val workerJob = launch(Dispatchers.IO) {
            try {
                coordinator.drainActiveQueue {}
            } finally {
                // Mirror UpdateDownloadWorker.doWork() cancellation hook
            }
        }

        assertTrue("All 3 downloads should start", downloadsStarted.await(5, TimeUnit.SECONDS))
        workerJob.cancel()
        coordinator.onWorkerCancelled()
        withTimeout(5_000L) { workerJob.join() }

        val issue = issueDeferred.await()
        assertEquals(DownloadWorkerIssueType.WORKER_INTERRUPTED, issue.type)
        assertTrue("Active tasks must be cleared after onWorkerCancelled", coordinator.activeTasksFlow.value.isEmpty())
        val failedBatchIds = coordinator.failedBatchUpdatesFlow.value.map { it.id }.toSet()
        assertEquals(setOf(regular1.id, regular2.id), failedBatchIds)
    }

    private fun awaitCancellationOrTimeout(chain: okhttp3.Interceptor.Chain, timeoutMs: Long) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (chain.call().isCanceled()) {
                throw IOException("Canceled")
            }
            try {
                Thread.sleep(10L)
            } catch (_: InterruptedException) {
                throw IOException("Interrupted")
            }
        }
    }

    private fun createCoordinator(
        fakeContext: Context,
        okHttp: OkHttpClient,
        installLog: InstallLog,
        installedIds: CopyOnWriteArrayList<Int>,
        workSchedulerOverride: ((androidx.work.ExistingWorkPolicy, androidx.work.OneTimeWorkRequest) -> Unit)? = null
    ): DownloadCoordinator {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            enableRollbackBackups.put(false)
        }
        val installer = SessionInstaller(
            context = null,
            installLog = installLog,
            prefs = prefs,
            packageInstallerFallbackOverride = { id, _, _ ->
                installedIds += id
                installLog.emitStatus(AppInstallStatus(success = true, id = id, snack = false))
                true
            }
        ).also { installersToClose += it }
        return DownloadCoordinator(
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
            workSchedulerOverride = workSchedulerOverride,
            isNetworkAvailableOverride = { true },
            compatibilityCheckerOverride = { target ->
                com.apkup.util.ApkCompatibilityChecker.checkStagedTarget(
                    target = target,
                    deviceSdkInt = 35,
                    deviceSupportedAbis = listOf("arm64-v8a"),
                    readSdkMetadata = { com.apkup.util.ApkSdkMetadata(minSdkVersion = 24, targetSdkVersion = 35) }
                )
            }
        ).also { coordinatorsToClose += it }
    }

    private fun createUpdate(id: Int, name: String, fileName: String): AppUpdate = AppUpdate(
        id = id,
        name = name,
        packageName = "com.example.dispatcher.app$id",
        version = "2.0.$id",
        oldVersion = "1.0.0",
        versionCode = 200L + id,
        oldVersionCode = 100L,
        source = GitHubSource,
        link = Link.Url("https://github.com/example/dispatcher/releases/download/v2/$fileName")
    )

    private fun createMinimalValidApkZipBytes(): ByteArray =
        ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write("manifest-placeholder".toByteArray())
                zos.closeEntry()
            }
        }.toByteArray()

    @Suppress("DEPRECATION")
    private fun createStubResources(): Resources = object : Resources(null, null, null) {
        override fun getString(id: Int): String = "stub"
        override fun getString(id: Int, vararg formatArgs: Any?): String = "stub"
    }

    private fun createFakeContext(baseDir: File, cacheDir: File): Context {
        val stubResources = createStubResources()
        return object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getPackageName(): String = "com.apkup"
            override fun getFilesDir(): File = baseDir
            override fun getNoBackupFilesDir(): File = baseDir
            override fun getCacheDir(): File = cacheDir
            override fun getSystemService(name: String): Any? = null
            override fun getPackageManager(): android.content.pm.PackageManager? = null
            override fun getResources(): Resources = stubResources
        }
    }
}
