package com.apkup

import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.Link
import com.apkup.data.ui.PreReleaseOverride
import com.apkup.data.ui.SilentInstallMethod
import com.apkup.data.ui.WatchedAppEntry
import com.apkup.data.ui.resolveConfiguredInstallMethod
import com.apkup.data.ui.resolveCurrentInstallMethod
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.util.ApkmExtractor
import com.apkup.util.AppDiskUsage
import com.apkup.util.AppDiskUsageCalculator
import com.apkup.util.Downloader
import com.apkup.util.InstallLog
import com.apkup.util.InstallPart
import com.apkup.util.RollbackFailureReason
import com.apkup.util.RootInstaller
import com.apkup.util.estimateRequiredStorageBytes
import com.apkup.util.evaluateUpdateSafetyStatus
import com.apkup.util.mapInstallReasonToRollbackReason
import com.apkup.util.writeVerifiedPartsToSession
import com.apkup.worker.ShizukuAutoUpdateWorker
import com.apkup.worker.UpdateFailureStore
import com.aurora.gplayapi.model.AppFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class Track2WelleBRegressionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `#13 UpdateFailureStore persists background failures and clears on success`() {
        val backend = InMemoryPrefsBackend()
        val prefs = Prefs(backend)
        val store = UpdateFailureStore(prefs = prefs, clock = { 1_000_000L })

        val retryableUpdate = AppUpdate(
            id = 42,
            name = "Sample App",
            packageName = "com.example.sample",
            version = "2.0.0",
            oldVersion = "1.0.0",
            versionCode = 200L,
            oldVersionCode = 100L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/sample/releases/download/v2/app.apk")
        )
        store.recordBackgroundFailure(
            update = retryableUpdate,
            reason = InstallFailureReason.SESSION_ERROR,
            technicalDetail = "Shizuku binder disconnected"
        )
        assertTrue(store.failedUpdatesFlow.value.containsKey("com.example.sample"))
        assertTrue(store.failedUpdatesFlow.value["com.example.sample"]!!.retryableInBatch)

        // Cold-start new store from same Prefs sees persisted failure
        val coldStore = UpdateFailureStore(prefs = prefs, clock = { 1_000_500L })
        assertTrue(coldStore.failedUpdatesFlow.value.containsKey("com.example.sample"))
        assertEquals(
            InstallFailureReason.SESSION_ERROR,
            coldStore.failedUpdatesFlow.value["com.example.sample"]!!.failure.reason
        )

        // Permanent security error is never retryable in batch
        store.recordBackgroundFailure(
            update = retryableUpdate,
            reason = InstallFailureReason.SIGNATURE_MISMATCH,
            technicalDetail = "Signing cert mismatch"
        )
        assertFalse(store.failedUpdatesFlow.value["com.example.sample"]!!.retryableInBatch)

        // Success clears tracked failure
        store.clearFailureForPackage("com.example.sample", 42)
        assertFalse(store.failedUpdatesFlow.value.containsKey("com.example.sample"))
    }

    @Test
    fun `#14 ApkmExtractor and writeVerifiedPartsToSession disambiguate colliding split names`() {
        val archive = tempFolder.newFile("collision.apkm")
        ZipOutputStream(archive.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("sub1/split.apk"))
            zos.write("first-split-bytes".toByteArray())
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("sub2/split.apk"))
            zos.write("second-split-bytes".toByteArray())
            zos.closeEntry()

            // Empty colliding entry must NOT delete valid extracted split
            zos.putNextEntry(ZipEntry("sub3/split.apk"))
            zos.closeEntry()
        }

        val destDir = tempFolder.newFolder("apkm_out")
        val extracted = ApkmExtractor.extractApkm(archive, destDir)
        assertEquals("Both non-empty colliding splits must be preserved", 2, extracted.size)
        assertEquals(2, extracted.map { it.name.lowercase() }.toSet().size)
        val contents = extracted.map { it.readText() }.toSet()
        assertEquals(setOf("first-split-bytes", "second-split-bytes"), contents)

        val writtenSessionNames = mutableListOf<String>()
        val parts = listOf(
            InstallPart("split.apk", 3L) { ByteArrayInputStream("aaa".toByteArray()) },
            InstallPart("split.apk", 3L) { ByteArrayInputStream("bbb".toByteArray()) }
        )
        writeVerifiedPartsToSession(
            id = 7,
            packageName = "com.example.split",
            parts = parts,
            installLog = InstallLog(),
            openWrite = { partName, _ ->
                writtenSessionNames += partName
                ByteArrayOutputStream()
            }
        )
        assertEquals(2, writtenSessionNames.size)
        assertEquals(2, writtenSessionNames.map { it.lowercase() }.toSet().size)
    }

    @Test
    fun `#30 Downloader downloadPlaySplitsParallel downloads concurrently and preserves deterministic unique ordering`() = runBlocking {
        val activeCount = AtomicInteger(0)
        val maxObservedConcurrency = AtomicInteger(0)
        val overlapGate = CountDownLatch(3)

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val cur = activeCount.incrementAndGet()
                maxObservedConcurrency.updateAndGet { prev -> maxOf(prev, cur) }
                try {
                    overlapGate.countDown()
                    overlapGate.await(3, TimeUnit.SECONDS)
                    val path = chain.request().url.encodedPath
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("payload:$path".toResponseBody("application/octet-stream".toMediaType()))
                        .build()
                } finally {
                    activeCount.decrementAndGet()
                }
            })
            .build()

        val downloader = Downloader(client = client, auroraClient = client)
        val staging = tempFolder.newFolder("play_parallel")
        val files = listOf(
            AppFile(name = "split.apk", url = "https://play.example.com/s2", size = 10L, type = AppFile.Type.SPLIT),
            AppFile(name = "base.apk", url = "https://play.example.com/base", size = 10L, type = AppFile.Type.BASE),
            AppFile(name = "split.apk", url = "https://play.example.com/s1", size = 10L, type = AppFile.Type.SPLIT)
        )
        val result = downloader.downloadPlaySplitsParallel(
            playFiles = files,
            stagingDir = staging,
            callTag = "play_parallel_test",
            maxConcurrency = 4
        )
        assertEquals(3, result.size)
        assertEquals("base.apk", result[0].name)
        assertEquals("All 3 files must have distinct filenames", 3, result.map { it.name.lowercase() }.toSet().size)
        assertTrue(
            "Expected parallel overlap of >= 3 splits, got ${maxObservedConcurrency.get()}",
            maxObservedConcurrency.get() >= 3
        )
    }

    @Test
    fun `#18 AutomationPreset separates configured install method from runtime readiness`() {
        assertEquals(
            SilentInstallMethod.SHIZUKU,
            resolveConfiguredInstallMethod(useShizuku = true, useRoot = false)
        )
        assertEquals(
            SilentInstallMethod.SHIZUKU,
            resolveCurrentInstallMethod(
                useShizuku = true,
                shizukuReady = false,
                useRoot = false,
                rootAvailable = false
            )
        )
        assertEquals(
            SilentInstallMethod.ROOT,
            resolveCurrentInstallMethod(
                useShizuku = false,
                shizukuReady = false,
                useRoot = true,
                rootAvailable = false
            )
        )
    }

    @Test
    fun `#22 BatchSafetyGuard estimates size-aware storage and ShizukuAutoUpdateWorker sets storage constraint`() {
        val largeUpdate = AppUpdate(
            id = 10,
            name = "Large Game",
            packageName = "com.example.game",
            version = "3.0",
            oldVersion = "2.0",
            versionCode = 30L,
            oldVersionCode = 20L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/game/releases/download/3/game.apk", size = 400L * 1024L * 1024L),
            totalSize = 400L * 1024L * 1024L
        )
        val uncachedRequired = estimateRequiredStorageBytes(listOf(largeUpdate), isCachedReady = { false })
        val cachedRequired = estimateRequiredStorageBytes(listOf(largeUpdate), isCachedReady = { true })
        assertTrue("Uncached estimate must include 2x + headroom (>800MB)", uncachedRequired >= 900L * 1024L * 1024L)
        assertTrue("Cached estimate must be strictly smaller than uncached", cachedRequired < uncachedRequired)

        val statusLow = evaluateUpdateSafetyStatus(
            batteryPercent = 80,
            isCharging = false,
            freeStorageBytes = 500L * 1024L * 1024L,
            requiredStorageBytes = uncachedRequired,
            checkBattery = true
        )
        assertTrue(statusLow.isLowStorage)
        assertTrue(statusLow.hasAnyWarning)
        assertEquals(uncachedRequired, statusLow.requiredStorageBytes)

        val saveOnlyLowBatteryIgnored = evaluateUpdateSafetyStatus(
            batteryPercent = 5,
            isCharging = false,
            freeStorageBytes = 2L * 1024L * 1024L * 1024L,
            requiredStorageBytes = 200L * 1024L * 1024L,
            checkBattery = false
        )
        assertFalse(saveOnlyLowBatteryIgnored.isLowBattery)
        assertFalse(saveOnlyLowBatteryIgnored.hasAnyWarning)

        val constraints = ShizukuAutoUpdateWorker.buildWorkConstraints(wifiOnly = true, chargingOnly = false)
        assertTrue("Worker constraints must require storage not low", constraints.requiresStorageNotLow())
    }

    @Test
    fun `#24 RootInstaller and SessionInstaller classify rollback timeouts and reasons`() {
        assertEquals(
            InstallFailureReason.INSTALL_TIMEOUT,
            RootInstaller.classifyPmFailureReason("Timed out waiting for su command")
        )
        assertEquals(
            RollbackFailureReason.TIMEOUT,
            mapInstallReasonToRollbackReason(InstallFailureReason.INSTALL_TIMEOUT)
        )
        assertEquals(
            RollbackFailureReason.ABORTED,
            mapInstallReasonToRollbackReason(InstallFailureReason.ABORTED)
        )
        assertEquals(
            RollbackFailureReason.DOWNGRADE_BLOCKED,
            mapInstallReasonToRollbackReason(InstallFailureReason.VERSION_DOWNGRADE)
        )
        assertEquals(
            RollbackFailureReason.STORAGE_FULL,
            mapInstallReasonToRollbackReason(InstallFailureReason.STORAGE_FULL)
        )
    }

    @Test
    fun `#25 AppDiskUsageCalculator runs bounded parallel queries and cancels cooperatively`() = runBlocking {
        val inFlight = AtomicInteger(0)
        val maxInFlight = AtomicInteger(0)
        val fourConcurrentReached = CompletableDeferred<Unit>()
        val packages = (1..12).map { "com.example.pkg$it" }
        val result = AppDiskUsageCalculator.queryAllWithConcurrency(
            packageNames = packages,
            maxConcurrency = 4
        ) { _ ->
            val now = inFlight.incrementAndGet()
            maxInFlight.updateAndGet { maxOf(it, now) }
            try {
                if (now >= 4) {
                    fourConcurrentReached.complete(Unit)
                }
                fourConcurrentReached.await()
                kotlinx.coroutines.yield()
                AppDiskUsage(100L, 100L, 0L, 0L, isFullStats = false)
            } finally {
                inFlight.decrementAndGet()
            }
        }
        assertEquals(12, result.size)
        assertEquals("Concurrency must saturate all 4 permits", 4, maxInFlight.get())
        assertTrue("Concurrency must stay bounded to <= 4 (was ${maxInFlight.get()})", maxInFlight.get() <= 4)

        // Cooperative cancellation stops before scanning remaining packages
        val startedCount = AtomicInteger(0)
        val firstStarted = CompletableDeferred<Unit>()
        val neverCompletes = CompletableDeferred<Unit>()
        val job = async {
            AppDiskUsageCalculator.queryAllWithConcurrency(
                packageNames = (1..50).map { "com.example.cancel$it" },
                maxConcurrency = 2
            ) { _ ->
                startedCount.incrementAndGet()
                firstStarted.complete(Unit)
                neverCompletes.await()
                AppDiskUsage(10L, 10L, 0L, 0L, isFullStats = false)
            }
        }
        firstStarted.await()
        job.cancelAndJoin()
        assertTrue("Cancelled scan must stop early (started=${startedCount.get()})", startedCount.get() < 10)
    }

    @Test
    fun `#31 Prefs batch watched apps and pre-release overrides write once instead of per item`() {
        val putCounts = mutableMapOf<String, Int>()
        val backing = InMemoryPrefsBackend()
        val countingBackend = object : com.apkup.prefs.PrefsBackend by backing {
            override fun putString(key: String, value: String?) {
                putCounts[key] = (putCounts[key] ?: 0) + 1
                backing.putString(key, value)
            }
        }
        val prefs = Prefs(countingBackend)

        val entries = (1..50).map { idx ->
            WatchedAppEntry(
                packageName = "com.example.watched$idx",
                appName = "Watched $idx",
                addedAtMillis = 1000L + idx
            )
        }
        val added = prefs.addWatchedAppsBatch(entries)
        assertEquals(50, added)
        assertEquals(50, prefs.readWatchedAppsSafe().size)
        assertEquals("addWatchedAppsBatch must perform exactly 1 persistence write", 1, putCounts["watchedApps"])

        val overrides = (1..50).associate { idx -> "com.example.watched$idx" to PreReleaseOverride.ALLOW }
        prefs.setAppPreReleaseOverridesBatch(overrides)
        assertEquals(50, prefs.readAppPreReleaseOverridesSafe().size)
        assertEquals(
            "setAppPreReleaseOverridesBatch must perform exactly 1 persistence write",
            1,
            putCounts["appPreReleaseOverrides"]
        )
    }
}
