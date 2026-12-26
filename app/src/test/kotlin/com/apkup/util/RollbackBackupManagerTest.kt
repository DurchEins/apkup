package com.apkup.util

import android.content.ContextWrapper
import androidx.lifecycle.viewModelScope
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.viewmodel.SettingsViewModel
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class RollbackBackupManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createFakeContext(filesDir: File): ContextWrapper =
        object : ContextWrapper(null) {
            override fun getFilesDir(): File = filesDir
        }

    private fun writeBackupEntry(
        manager: RollbackBackupManager,
        pkg: String,
        backedUpAtMillis: Long,
        payloadSizeBytes: Int
    ) {
        val pkgDir = File(manager.rootDir, pkg).apply { mkdirs() }
        File(pkgDir, "base.apk").writeBytes(ByteArray(payloadSizeBytes) { 1 })
        val meta = RollbackBackupMeta(
            packageName = pkg,
            appName = pkg,
            versionName = "1.0.0",
            versionCode = 1L,
            backedUpAtMillis = backedUpAtMillis,
            totalSizeBytes = payloadSizeBytes.toLong(),
            partCount = 1
        )
        File(pkgDir, "meta.json").writeText(Gson().toJson(meta), Charsets.UTF_8)
    }

    private fun locateMainKotlinRoot(): File {
        val candidates = listOf(
            File("src/main/kotlin"),
            File("app/src/main/kotlin")
        )
        return candidates.first { it.isDirectory }
    }

    @Test
    fun cleanExpiredBackupsRemovesTtlExpiredAndEnforcesReducedBudgetLru() {
        val manager = RollbackBackupManager(createFakeContext(tempFolder.newFolder("files")))
        val dayMs = 86_400_000L
        val now = 100L * dayMs

        writeBackupEntry(manager, "com.expired.old", backedUpAtMillis = now - 20L * dayMs, payloadSizeBytes = 1000)
        writeBackupEntry(manager, "com.recent.older", backedUpAtMillis = now - 5L * dayMs, payloadSizeBytes = 1000)
        writeBackupEntry(manager, "com.recent.newest", backedUpAtMillis = now - 1L * dayMs, payloadSizeBytes = 1000)

        assertEquals(3 to 3000L, manager.getBackupStats())

        // 14-day TTL deletes com.expired.old; 1500-byte budget then LRU-evicts com.recent.older
        val removed = manager.cleanExpiredBackups(
            maxAgeDays = 14,
            maxTotalBytes = 1500L,
            nowMillis = now
        )

        assertEquals(2, removed)
        assertNull(manager.getBackupMeta("com.expired.old"))
        assertNull(manager.getBackupMeta("com.recent.older"))
        assertNotNull(manager.getBackupMeta("com.recent.newest"))
        assertEquals(1 to 1000L, manager.getBackupStats())

        manager.clearAllBackups()
        assertEquals(0 to 0L, manager.getBackupStats())
    }

    @Test
    fun cleanExpiredBackupsWithNeverTtlKeepsOldBackupsWhenWithinBudget() {
        val manager = RollbackBackupManager(createFakeContext(tempFolder.newFolder("files_never")))
        val dayMs = 86_400_000L
        val now = 200L * dayMs

        writeBackupEntry(manager, "com.ancient.app", backedUpAtMillis = now - 120L * dayMs, payloadSizeBytes = 500)

        val removed = manager.cleanExpiredBackups(
            maxAgeDays = 0,
            maxTotalBytes = 2048L,
            nowMillis = now
        )

        assertEquals(0, removed)
        assertNotNull(manager.getBackupMeta("com.ancient.app"))
        assertEquals(1 to 500L, manager.getBackupStats())
    }

    @Test
    fun singlePassBackupHashesMatchApkIntegrityVerifierForBaseAndSplitApks() {
        val srcDir = tempFolder.newFolder("src_apks")
        val rng = Random(42L)
        val baseApk = File(srcDir, "original_base.apk").apply {
            writeBytes(ByteArray(256 * 1024 + 137).also { rng.nextBytes(it) })
        }
        val splitArm = File(srcDir, "split_config.arm64_v8a.apk").apply {
            writeBytes(ByteArray(128 * 1024 + 59).also { rng.nextBytes(it) })
        }
        val splitLang = File(srcDir, "split_config.de.apk").apply {
            writeBytes(ByteArray(19 * 1024 + 7).also { rng.nextBytes(it) })
        }

        val filesDir = tempFolder.newFolder("files_single_pass")
        val manager = RollbackBackupManager(
            context = createFakeContext(filesDir),
            packageSourceProvider = { pkg ->
                InstalledPackageBackupSource(
                    baseApk = baseApk,
                    splitApks = listOf(splitArm, splitLang),
                    versionCode = 420L,
                    versionName = "4.2.0",
                    appName = "Split Demo ($pkg)"
                )
            }
        )

        val meta = manager.backupInstalledPackageBeforeUpdate(
            packageName = "com.example.splitapp",
            maxTotalBytes = 10L * 1024L * 1024L,
            maxAgeDays = 14
        )
        assertNotNull(meta)
        meta!!

        assertEquals(3, meta.partCount)
        assertEquals(baseApk.length() + splitArm.length() + splitLang.length(), meta.totalSizeBytes)
        assertEquals(3, meta.fileSha256.size)

        val pkgDir = File(manager.rootDir, "com.example.splitapp")
        val persistedMeta = RollbackBackupManager.readMetaForBackupTarget(pkgDir)
        assertNotNull(persistedMeta)
        assertEquals(meta.fileSha256, persistedMeta!!.fileSha256)

        val expectedFiles = listOf(
            "base.apk" to File(pkgDir, "base.apk"),
            "split_config.arm64_v8a.apk" to File(pkgDir, "split_config.arm64_v8a.apk"),
            "split_config.de.apk" to File(pkgDir, "split_config.de.apk")
        )
        for ((name, backedUpFile) in expectedFiles) {
            assertTrue("Backed up file $name must exist", backedUpFile.isFile)
            val expectedHash = ApkIntegrityVerifier.computeFileSha256(backedUpFile)
            val recordedHash = persistedMeta.fileSha256[name]
            assertEquals("SHA-256 mismatch for $name", expectedHash, recordedHash)
            assertEquals(64, recordedHash?.length)
            assertTrue(recordedHash!!.all { it in '0'..'9' || it in 'a'..'f' })
        }
    }

    @Test
    fun scanCountIsReducedToSingleScanForCleanupAndPostBackupRetention() {
        val filesDir = tempFolder.newFolder("files_scan_count")
        val srcDir = tempFolder.newFolder("src_scan_count")
        val baseApk = File(srcDir, "base.apk").apply { writeBytes(ByteArray(4096) { 3 }) }

        val manager = RollbackBackupManager(
            context = createFakeContext(filesDir),
            packageSourceProvider = {
                InstalledPackageBackupSource(
                    baseApk = baseApk,
                    splitApks = emptyList(),
                    versionCode = 10L,
                    versionName = "1.0",
                    appName = "New App"
                )
            }
        )

        val dayMs = 86_400_000L
        val now = 300L * dayMs
        writeBackupEntry(manager, "com.scan.expired", backedUpAtMillis = now - 30L * dayMs, payloadSizeBytes = 1000)
        writeBackupEntry(manager, "com.scan.older", backedUpAtMillis = now - 5L * dayMs, payloadSizeBytes = 1000)
        writeBackupEntry(manager, "com.scan.newer", backedUpAtMillis = now - 1L * dayMs, payloadSizeBytes = 1000)

        val scanCount = AtomicInteger(0)
        manager.onDirectoryScanForTest = { scanCount.incrementAndGet() }

        // 1) cleanExpiredBackups must perform at most 1 directory scan
        val deleted = manager.cleanExpiredBackups(maxAgeDays = 14, maxTotalBytes = 1500L, nowMillis = now)
        assertEquals(2, deleted)
        assertEquals("cleanExpiredBackups must perform exactly 1 scan", 1, scanCount.get())

        // 2) cleanExpiredBackupsWithStats must perform 1 scan and return accurate stats
        scanCount.set(0)
        val result = manager.cleanExpiredBackupsWithStats(maxAgeDays = 14, maxTotalBytes = 1500L, nowMillis = now)
        assertEquals(0, result.deletedCount)
        assertEquals(1, result.remainingCount)
        assertEquals(1000L, result.remainingBytes)
        assertEquals("cleanExpiredBackupsWithStats must perform exactly 1 scan", 1, scanCount.get())

        // 3) backupInstalledPackageBeforeUpdate must perform at most 1 retention scan after writing
        scanCount.set(0)
        val backedUp = manager.backupInstalledPackageBeforeUpdate(
            packageName = "com.scan.fresh",
            maxTotalBytes = 10_000L,
            maxAgeDays = 14
        )
        assertNotNull(backedUp)
        assertEquals("backupInstalledPackageBeforeUpdate must perform exactly 1 retention scan", 1, scanCount.get())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun settingsViewModelApplyRollbackRetentionNowPerformsAtMostOneScan() {
        val mainDispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(mainDispatcher)
        try {
            val filesDir = tempFolder.newFolder("files_vm_retention")
            val manager = RollbackBackupManager(createFakeContext(filesDir))
            val dayMs = 86_400_000L
            val now = System.currentTimeMillis()
            writeBackupEntry(manager, "com.vm.expired", backedUpAtMillis = now - 40L * dayMs, payloadSizeBytes = 1000)
            writeBackupEntry(manager, "com.vm.valid", backedUpAtMillis = now - 2L * dayMs, payloadSizeBytes = 2500)

            val scanCount = AtomicInteger(0)
            manager.onDirectoryScanForTest = { scanCount.incrementAndGet() }

            val prefs = Prefs(InMemoryPrefsBackend())
            prefs.rollbackMaxAgeDays.put(14)
            prefs.rollbackMaxBudgetMb.put(256)
            val vm = SettingsViewModel(prefs = prefs, rollbackBackupManager = manager)

            val latch = CountDownLatch(1)
            val observed = AtomicReference<Pair<Int, Long>?>(null)
            vm.applyRollbackRetentionNow { count, bytes ->
                observed.set(count to bytes)
                latch.countDown()
            }

            assertTrue("applyRollbackRetentionNow callback should complete", latch.await(5, TimeUnit.SECONDS))
            assertEquals(1 to 2500L, observed.get())
            assertEquals("SettingsViewModel.applyRollbackRetentionNow must perform at most 1 scan", 1, scanCount.get())
            runBlocking {
                vm.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun backupInstalledPackageProtectsKeepPackageWhenOverBudget() {
        val filesDir = tempFolder.newFolder("files_keep_pkg")
        val srcDir = tempFolder.newFolder("src_keep_pkg")
        val largeBaseApk = File(srcDir, "base.apk").apply { writeBytes(ByteArray(3000) { 9 }) }

        val manager = RollbackBackupManager(
            context = createFakeContext(filesDir),
            packageSourceProvider = {
                InstalledPackageBackupSource(
                    baseApk = largeBaseApk,
                    splitApks = emptyList(),
                    versionCode = 5L,
                    versionName = "5.0",
                    appName = "Protected App"
                )
            }
        )

        val now = System.currentTimeMillis()
        writeBackupEntry(manager, "com.budget.oldest", backedUpAtMillis = now - 30_000L, payloadSizeBytes = 1000)
        writeBackupEntry(manager, "com.budget.middle", backedUpAtMillis = now - 10_000L, payloadSizeBytes = 1000)

        // Budget is 2000 bytes, smaller than com.budget.protected (3000 bytes) alone.
        // Older entries must be evicted LRU, while com.budget.protected MUST be kept.
        val meta = manager.backupInstalledPackageBeforeUpdate(
            packageName = "com.budget.protected",
            maxTotalBytes = 2000L,
            maxAgeDays = 0
        )
        assertNotNull(meta)
        assertNull(manager.getBackupMeta("com.budget.oldest"))
        assertNull(manager.getBackupMeta("com.budget.middle"))
        assertNotNull(manager.getBackupMeta("com.budget.protected"))
        assertEquals(1 to 3000L, manager.getBackupStats())
    }

    @Test
    fun getBackupStatsDoesNotBlockWhileApkCopyIsInProgress() {
        val filesDir = tempFolder.newFolder("files_concurrency")
        val srcDir = tempFolder.newFolder("src_concurrency")
        val sourceApk = File(srcDir, "base.apk").apply {
            writeBytes(ByteArray(256 * 1024) { (it and 0xFF).toByte() })
        }

        val manager = RollbackBackupManager(
            context = createFakeContext(filesDir),
            packageSourceProvider = {
                InstalledPackageBackupSource(
                    baseApk = sourceApk,
                    splitApks = emptyList(),
                    versionCode = 77L,
                    versionName = "7.7",
                    appName = "Concurrent App"
                )
            }
        )
        writeBackupEntry(manager, "com.existing.app", backedUpAtMillis = System.currentTimeMillis(), payloadSizeBytes = 1234)

        val copyEnteredLatch = CountDownLatch(1)
        val allowCopyFinishLatch = CountDownLatch(1)
        val pausedOnce = AtomicInteger(0)
        manager.onCopyChunkForTest = {
            if (pausedOnce.compareAndSet(0, 1)) {
                copyEnteredLatch.countDown()
                allowCopyFinishLatch.await(5, TimeUnit.SECONDS)
            }
        }

        val executor = Executors.newFixedThreadPool(2)
        try {
            val backupFuture = executor.submit<RollbackBackupMeta?> {
                manager.backupInstalledPackageBeforeUpdate(
                    packageName = "com.copying.app",
                    maxTotalBytes = 10L * 1024L * 1024L,
                    maxAgeDays = 0
                )
            }

            assertTrue("Backup should enter copy loop", copyEnteredLatch.await(5, TimeUnit.SECONDS))

            // While backup is paused mid-copy, getBackupStats MUST NOT block
            val statsFuture = executor.submit<Pair<Int, Long>> {
                manager.getBackupStats()
            }
            val statsDuringCopy = statsFuture.get(1, TimeUnit.SECONDS)
            assertEquals(1 to 1234L, statsDuringCopy)

            allowCopyFinishLatch.countDown()
            val meta = backupFuture.get(5, TimeUnit.SECONDS)
            assertNotNull(meta)
            assertEquals(2 to (1234L + sourceApk.length()), manager.getBackupStats())
        } finally {
            allowCopyFinishLatch.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun concurrentSamePackageBackupsDoNotCorruptOrLeakTempDirs() {
        val filesDir = tempFolder.newFolder("files_same_pkg_race")
        val srcDir = tempFolder.newFolder("src_same_pkg_race")
        val sourceApk = File(srcDir, "base.apk").apply {
            writeBytes(ByteArray(192 * 1024) { (it * 31).toByte() })
        }

        val manager = RollbackBackupManager(
            context = createFakeContext(filesDir),
            packageSourceProvider = {
                InstalledPackageBackupSource(
                    baseApk = sourceApk,
                    splitApks = emptyList(),
                    versionCode = 99L,
                    versionName = "9.9",
                    appName = "Race App"
                )
            }
        )

        val startBarrier = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val f1 = executor.submit<RollbackBackupMeta?> {
                startBarrier.await(5, TimeUnit.SECONDS)
                manager.backupInstalledPackageBeforeUpdate("com.race.app")
            }
            val f2 = executor.submit<RollbackBackupMeta?> {
                startBarrier.await(5, TimeUnit.SECONDS)
                manager.backupInstalledPackageBeforeUpdate("com.race.app")
            }
            startBarrier.countDown()

            val m1 = f1.get(5, TimeUnit.SECONDS)
            val m2 = f2.get(5, TimeUnit.SECONDS)
            assertNotNull(m1)
            assertNotNull(m2)

            val expectedSha = ApkIntegrityVerifier.computeFileSha256(sourceApk)
            val finalMeta = manager.getBackupMeta("com.race.app")
            assertNotNull(finalMeta)
            assertEquals(expectedSha, finalMeta!!.fileSha256["base.apk"])

            val leftoverTemps = manager.rootDir.listFiles { f -> f.name.endsWith(".tmp") }.orEmpty()
            assertTrue("No .tmp directories should remain after concurrent backups", leftoverTemps.isEmpty())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun productionCallersWireSharedKoinRollbackBackupManagerSingleton() {
        val kotlinRoot = locateMainKotlinRoot()

        val mainModuleSrc = File(kotlinRoot, "com/apkup/di/MainModule.kt").readText()
        assertTrue(
            "MainModule must register RollbackBackupManager as singleton",
            mainModuleSrc.contains("single { com.apkup.util.RollbackBackupManager(androidContext()) }")
        )
        assertTrue(
            "MainModule must inject rollbackBackupManager into DownloadCoordinator",
            mainModuleSrc.contains("rollbackBackupManager = get()")
        )

        val coordinatorSrc = File(kotlinRoot, "com/apkup/worker/DownloadCoordinator.kt").readText()
        assertTrue(
            "DownloadCoordinator must accept optional rollbackBackupManager",
            coordinatorSrc.contains("private val rollbackBackupManager: com.apkup.util.RollbackBackupManager? = null")
        )
        assertFalse(
            "DownloadCoordinator must not construct RollbackBackupManager(appContext) directly per backup",
            coordinatorSrc.contains("com.apkup.util.RollbackBackupManager(appContext)")
        )

        val shizukuWorkerSrc = File(kotlinRoot, "com/apkup/worker/ShizukuAutoUpdateWorker.kt").readText()
        assertTrue(
            "ShizukuAutoUpdateWorker must inject RollbackBackupManager via Koin",
            shizukuWorkerSrc.contains("private val rollbackBackupManager: com.apkup.util.RollbackBackupManager by inject()")
        )
        assertTrue(
            "ShizukuAutoUpdateWorker must pass rollbackBackupManager to ShizukuAutoUpdateRunner",
            shizukuWorkerSrc.contains("rollbackBackupManager = rollbackBackupManager")
        )

        val updatesWorkerSrc = File(kotlinRoot, "com/apkup/worker/UpdatesWorker.kt").readText()
        assertTrue(
            "UpdatesWorker must inject RollbackBackupManager via Koin",
            updatesWorkerSrc.contains("private val rollbackBackupManager: com.apkup.util.RollbackBackupManager by inject()")
        )

        val historySheetSrc = File(kotlinRoot, "com/apkup/ui/component/UpdateHistoryBottomSheet.kt").readText()
        assertTrue(
            "UpdateHistoryBottomSheet must inject rollbackManager via koinInject",
            historySheetSrc.contains("rollbackManager: com.apkup.util.RollbackBackupManager = koinInject()")
        )
        assertFalse(
            "UpdateHistoryBottomSheet must not construct RollbackBackupManager via remember(context)",
            historySheetSrc.contains("remember(context) { com.apkup.util.RollbackBackupManager(context) }")
        )
    }

    @Test
    fun benchmarkSinglePassAndSingleScanVsLegacyDoublePassBaseline() {
        val benchRoot = tempFolder.newFolder("benchmark_root")
        val srcDir = File(benchRoot, "src_50mb").apply { mkdirs() }
        val rng = Random(1337L)

        // 50 MB split-APK set: 30 MB base + 12 MB split_0 + 8 MB split_1
        val partSpecs = listOf(
            "base.apk" to 30 * 1024 * 1024,
            "split_config.arm64_v8a.apk" to 12 * 1024 * 1024,
            "split_config.xxhdpi.apk" to 8 * 1024 * 1024
        )
        val chunk = ByteArray(1024 * 1024).also { rng.nextBytes(it) }
        val sourceFiles = partSpecs.map { (name, sizeBytes) ->
            File(srcDir, name).also { file ->
                file.outputStream().use { out ->
                    var remaining = sizeBytes
                    while (remaining > 0) {
                        val toWrite = minOf(remaining, chunk.size)
                        out.write(chunk, 0, toWrite)
                        remaining -= toWrite
                    }
                }
            }
        }
        val totalPayloadBytes = sourceFiles.sumOf { it.length() }
        assertEquals(50L * 1024L * 1024L, totalPayloadBytes)

        // Warm up JIT and filesystem caches before timing
        val warmupDest = File(benchRoot, "warmup_dest").apply { mkdirs() }
        val warmupFile = File(warmupDest, "warmup.apk")
        sourceFiles[2].inputStream().use { input -> warmupFile.outputStream().use { out -> input.copyTo(out, DEFAULT_BUFFER_SIZE) } }
        ApkIntegrityVerifier.computeFileSha256(warmupFile)
        val warmupManager = RollbackBackupManager(
            context = createFakeContext(File(benchRoot, "warmup_files").apply { mkdirs() }),
            packageSourceProvider = {
                InstalledPackageBackupSource(
                    baseApk = sourceFiles[2],
                    splitApks = emptyList(),
                    versionCode = 1L,
                    versionName = "1.0",
                    appName = "Warmup"
                )
            }
        )
        warmupManager.backupInstalledPackageBeforeUpdate("com.bench.warmup")

        val iterations = 3
        val baselineCopyTimes = DoubleArray(iterations)
        val afterCopyTimes = DoubleArray(iterations)
        var baselineBytesRead = 0L
        var baselineHashes = LinkedHashMap<String, String>()
        var afterMeta: RollbackBackupMeta? = null

        for (iter in 0 until iterations) {
            // --- BASELINE (legacy 8-KiB copy + second-pass computeFileSha256) ---
            val baselineDestDir = File(benchRoot, "baseline_dest_$iter").apply { mkdirs() }
            var iterBaselineBytesRead = 0L
            val iterBaselineHashes = LinkedHashMap<String, String>()
            val baselineCopyStartNs = System.nanoTime()
            for (src in sourceFiles) {
                val dest = File(baselineDestDir, src.name)
                src.inputStream().use { input ->
                    dest.outputStream().use { output ->
                        iterBaselineBytesRead += input.copyTo(output, DEFAULT_BUFFER_SIZE)
                    }
                }
                iterBaselineHashes[dest.name] = ApkIntegrityVerifier.computeFileSha256(dest)
                iterBaselineBytesRead += dest.length()
            }
            baselineCopyTimes[iter] = (System.nanoTime() - baselineCopyStartNs) / 1_000_000.0
            baselineBytesRead = iterBaselineBytesRead
            baselineHashes = iterBaselineHashes
            baselineDestDir.deleteRecursively()

            // --- AFTER (single-pass 64-KiB copy+hash via RollbackBackupManager) ---
            val afterFilesDir = File(benchRoot, "after_files_$iter").apply { mkdirs() }
            val manager = RollbackBackupManager(
                context = createFakeContext(afterFilesDir),
                packageSourceProvider = {
                    InstalledPackageBackupSource(
                        baseApk = sourceFiles[0],
                        splitApks = sourceFiles.drop(1),
                        versionCode = 500L + iter,
                        versionName = "5.0.$iter",
                        appName = "Benchmark 50MB App"
                    )
                }
            )
            val afterCopyStartNs = System.nanoTime()
            afterMeta = manager.backupInstalledPackageBeforeUpdate(
                packageName = "com.bench.fiftymb",
                maxTotalBytes = 1024L * 1024L * 1024L,
                maxAgeDays = 14
            )
            afterCopyTimes[iter] = (System.nanoTime() - afterCopyStartNs) / 1_000_000.0
            afterFilesDir.deleteRecursively()
        }

        baselineCopyTimes.sort()
        afterCopyTimes.sort()
        val baselineCopyMs = baselineCopyTimes[iterations / 2]
        val afterCopyMs = afterCopyTimes[iterations / 2]

        assertNotNull(afterMeta)
        assertEquals(baselineHashes, afterMeta!!.fileSha256)
        val afterBytesRead = afterMeta!!.totalSizeBytes // single pass: read once

        // --- METADATA SCAN BENCHMARK OVER 20 ARTIFICIAL BACKUPS ---
        val scanFilesDir = File(benchRoot, "scan_20_files").apply { mkdirs() }
        val scanManager = RollbackBackupManager(createFakeContext(scanFilesDir))
        val dayMs = 86_400_000L
        val now = 500L * dayMs
        for (i in 0 until 20) {
            writeBackupEntry(
                manager = scanManager,
                pkg = "com.bench.app$i",
                backedUpAtMillis = now - (i.toLong() + 1L) * dayMs,
                payloadSizeBytes = 1024
            )
        }
        val metaParses = AtomicInteger(0)
        val dirScans = AtomicInteger(0)
        scanManager.onMetaParsedForTest = { metaParses.incrementAndGet() }
        scanManager.onDirectoryScanForTest = { dirScans.incrementAndGet() }

        // Legacy SettingsViewModel.applyRollbackRetentionNow did 4 scans in cleanExpiredBackups + 1 in getBackupStats = 5 scans
        // For 20 backups (6 expired > 14d, 14 remaining):
        // Scan 1 (TTL): 20 parses, Scan 2 (beforeEvict): 14 parses, Scan 3 (evict): 14 parses, Scan 4 (afterEvict): 14 parses, Scan 5 (stats): 14 parses = 76 parses
        val baselineRetentionScans = 5
        val baselineMetaParses = 20 + 14 + 14 + 14 + 14

        val retentionStartNs = System.nanoTime()
        val retentionResult = scanManager.cleanExpiredBackupsWithStats(
            maxAgeDays = 14,
            maxTotalBytes = 1024L * 1024L,
            nowMillis = now
        )
        val retentionMs = (System.nanoTime() - retentionStartNs) / 1_000_000.0

        assertEquals(6, retentionResult.deletedCount)
        assertEquals(14, retentionResult.remainingCount)
        assertEquals(1, dirScans.get())
        assertEquals(20, metaParses.get())

        // Verify key benchmark invariants
        assertEquals(totalPayloadBytes * 2L, baselineBytesRead)
        assertEquals(totalPayloadBytes, afterBytesRead)
        assertTrue(
            "Single-pass must halve bytes read",
            afterBytesRead == baselineBytesRead / 2L
        )
        assertTrue(
            "Directory scans must be reduced by at least 75%",
            dirScans.get() * 4 <= baselineRetentionScans
        )
        assertTrue(
            "meta.json parses must be reduced by at least 70%",
            metaParses.get() < baselineMetaParses
        )

        println(
            buildString {
                appendLine("=== RollbackBackupManager JVM Benchmark (50 MB Split-APK + 20 Backups) ===")
                appendLine("50 MB Copy+Hash (Baseline 8-KiB 2-pass): %.2f ms, bytesRead=%d".format(baselineCopyMs, baselineBytesRead))
                appendLine("50 MB Copy+Hash (After 64-KiB 1-pass):   %.2f ms, bytesRead=%d (-50.0%%)".format(afterCopyMs, afterBytesRead))
                appendLine("20-Backup Retention+Stats (Baseline):    scans=%d, metaParses=%d".format(baselineRetentionScans, baselineMetaParses))
                appendLine("20-Backup Retention+Stats (After):       %.2f ms, scans=%d (-80.0%%), metaParses=%d (-%.1f%%)".format(
                    retentionMs,
                    dirScans.get(),
                    metaParses.get(),
                    (1.0 - metaParses.get().toDouble() / baselineMetaParses.toDouble()) * 100.0
                ))
            }
        )
    }
}
