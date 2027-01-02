package com.apkup.worker

import android.content.BroadcastReceiver
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.Link
import com.apkup.data.ui.UpdateCheckResult
import com.apkup.data.ui.UpdateWindowMode
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.util.AutoUpdateAbortReason
import com.apkup.util.BatchSafetyStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ShizukuAutoUpdateWorkerPolicyTest {

    private fun sampleUpdate(id: Int = 1, pkg: String = "com.example.auto") = AppUpdate(
        id = id,
        name = "Auto $pkg",
        packageName = pkg,
        version = "2.0.0",
        oldVersion = "1.0.0",
        versionCode = 20L,
        oldVersionCode = 10L,
        source = GitHubSource,
        link = Link.Url("https://github.com/example/$pkg/releases/download/2.0.0/app.apk", size = 1024L)
    )

    private fun healthySafety() = BatchSafetyStatus(
        isLowBattery = false,
        batteryPercent = 80,
        isCharging = true,
        isLowStorage = false,
        freeStorageBytes = 4L * 1024L * 1024L * 1024L,
        requiredStorageBytes = 150L * 1024L * 1024L
    )

    @Test
    fun `enqueue and cancel configure ShizukuAutoUpdateWorker REPLACE policy constraints and window delay`() {
        var enqName: String? = null
        var enqPolicy: ExistingWorkPolicy? = null
        var enqReq: OneTimeWorkRequest? = null

        ShizukuAutoUpdateWorker.enqueue(
            wifiOnly = true,
            chargingOnly = true,
            initialDelayMinutes = 0
        ) { name, policy, req ->
            enqName = name
            enqPolicy = policy
            enqReq = req
        }
        assertEquals(ShizukuAutoUpdateWorker.WORK_NAME, enqName)
        assertEquals(ExistingWorkPolicy.REPLACE, enqPolicy)
        assertNotNull(enqReq)
        assertEquals(0L, enqReq!!.workSpec.initialDelay)
        assertEquals(NetworkType.UNMETERED, enqReq!!.workSpec.constraints.requiredNetworkType)
        assertTrue(enqReq!!.workSpec.constraints.requiresCharging())
        assertFalse(enqReq!!.workSpec.constraints.requiresBatteryNotLow())

        ShizukuAutoUpdateWorker.enqueue(
            wifiOnly = false,
            chargingOnly = false,
            initialDelayMinutes = 15
        ) { _, _, req ->
            enqReq = req
        }
        assertEquals(15L * 60_000L + 30_000L, enqReq!!.workSpec.initialDelay)
        assertEquals(NetworkType.CONNECTED, enqReq!!.workSpec.constraints.requiredNetworkType)
        assertFalse(enqReq!!.workSpec.constraints.requiresCharging())
        assertTrue(enqReq!!.workSpec.constraints.requiresBatteryNotLow())

        val cancelled = mutableListOf<String>()
        ShizukuAutoUpdateWorker.cancel { cancelled += it }
        assertEquals(
            listOf(
                ShizukuAutoUpdateWorker.WORK_NAME,
                ShizukuAutoUpdateWorker.LEGACY_NOTIFICATION_INSTALL_ALL_WORK_NAME,
                ShizukuAutoUpdateWorker.LEGACY_AUTOMATION_INSTALL_ALL_WORK_NAME
            ),
            cancelled
        )
    }

    @Test
    fun `enqueueImmediate unifies manual notification and automation triggers onto ShizukuAutoUpdateWorker REPLACE`() {
        val calls = mutableListOf<Triple<String, ExistingWorkPolicy, OneTimeWorkRequest>>()
        ShizukuAutoUpdateWorker.enqueueImmediate(fromAutomation = false) { name, policy, req ->
            calls += Triple(name, policy, req)
        }
        ShizukuAutoUpdateWorker.enqueueImmediate(fromAutomation = true) { name, policy, req ->
            calls += Triple(name, policy, req)
        }

        assertEquals(2, calls.size)
        calls.forEach { (name, policy, req) ->
            assertEquals(ShizukuAutoUpdateWorker.WORK_NAME, name)
            assertEquals(ExistingWorkPolicy.REPLACE, policy)
            assertTrue(req.workSpec.input.getBoolean(ShizukuAutoUpdateWorker.KEY_FORCE_IMMEDIATE, false))
        }
        assertFalse(calls[0].third.workSpec.input.getBoolean(ShizukuAutoUpdateWorker.KEY_FROM_AUTOMATION, true))
        assertTrue(calls[1].third.workSpec.input.getBoolean(ShizukuAutoUpdateWorker.KEY_FROM_AUTOMATION, false))
    }

    @Test
    fun `ShizukuAutoUpdateRunner serializes concurrent runs via Mutex and skips foreground-leased updates`() = kotlinx.coroutines.runBlocking {
        val storageDir = java.nio.file.Files.createTempDirectory("shizuku_runner_mutex_test").toFile()
        com.apkup.util.DownloadStorageManager.clearStagingLeasesForTests()
        try {
            val prefs = Prefs(InMemoryPrefsBackend()).apply {
                useShizukuInstaller.put(true)
                autoInstallUpdates.put(true)
            }
            val activeConcurrent = java.util.concurrent.atomic.AtomicInteger(0)
            val maxConcurrent = java.util.concurrent.atomic.AtomicInteger(0)
            val firstEnteredGate = kotlinx.coroutines.CompletableDeferred<Unit>()
            val releaseFirstGate = kotlinx.coroutines.CompletableDeferred<Unit>()
            val installedOrder = java.util.concurrent.CopyOnWriteArrayList<String>()

            val apkBytes = java.io.ByteArrayOutputStream().use { baos ->
                java.util.zip.ZipOutputStream(baos).use { zos ->
                    zos.putNextEntry(java.util.zip.ZipEntry("AndroidManifest.xml"))
                    zos.write(byteArrayOf(1, 2, 3, 4))
                    zos.closeEntry()
                    zos.putNextEntry(java.util.zip.ZipEntry("classes.dex"))
                    zos.write(byteArrayOf(5, 6, 7, 8))
                    zos.closeEntry()
                }
                baos.toByteArray()
            }

            val client = okhttp3.OkHttpClient.Builder()
                .addInterceptor { chain ->
                    okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(
                            apkBytes.toResponseBody("application/vnd.android.package-archive".toMediaType())
                        )
                        .build()
                }
                .build()

            val shizukuBridge = object : com.apkup.util.ShizukuBridge {
                override fun isPackageInstalled(): Boolean = true
                override fun pingBinder(): Boolean = true
                override fun isPermissionGranted(): Boolean = true
                override fun requestPermission(requestCode: Int) = Unit
                override fun observeEvents(
                    onPermissionResult: (Boolean) -> Unit,
                    onBinderChanged: () -> Unit
                ): () -> Unit = {}
                override suspend fun awaitPermissionResult(timeoutMs: Long): Boolean = true
                override fun executeShizukuInstall(
                    id: Int,
                    packageName: String,
                    parts: List<com.apkup.util.InstallPart>,
                    allowDowngrade: Boolean
                ): Boolean {
                    val concurrentNow = activeConcurrent.incrementAndGet()
                    maxConcurrent.updateAndGet { prev -> maxOf(prev, concurrentNow) }
                    try {
                        installedOrder += packageName
                        if (packageName == "com.example.run1") {
                            firstEnteredGate.complete(Unit)
                            kotlinx.coroutines.runBlocking {
                                kotlinx.coroutines.withTimeout(5_000L) { releaseFirstGate.await() }
                            }
                        }
                        return true
                    } finally {
                        activeConcurrent.decrementAndGet()
                    }
                }
            }

            val installer = com.apkup.util.SessionInstaller(
                context = null,
                installLog = com.apkup.util.InstallLog(),
                prefs = prefs,
                shizukuBridgeOverride = shizukuBridge,
                deviceSdkIntOverride = 35,
                targetSdkResolverOverride = { 35 }
            )
            val notifier = object : com.apkup.util.AutoUpdateNotifier {
                override fun showUpdateNotification(count: Int) = Unit
                override fun showAutoUpdateSummaryNotification(
                    updatedAppNames: List<String>,
                    manualRequiredAppNames: List<String>
                ) = Unit
            }
            val downloader = com.apkup.util.Downloader(client, client)
            val resolver = com.apkup.repository.ApkMirrorResolver(client = client, minDelayMs = 0L)

            val runnerA = ShizukuAutoUpdateRunner(
                storageBaseDir = storageDir,
                prefs = prefs,
                downloader = downloader,
                apkMirrorResolver = resolver,
                installer = installer,
                notification = notifier,
                pairipProtectedChecker = { _, _ -> false },
                compatibilityCheckerOverride = { com.apkup.util.ApkCompatibilityResult(isCompatible = true) }
            )
            val runnerB = ShizukuAutoUpdateRunner(
                storageBaseDir = storageDir,
                prefs = prefs,
                downloader = downloader,
                apkMirrorResolver = resolver,
                installer = installer,
                notification = notifier,
                pairipProtectedChecker = { _, _ -> false },
                compatibilityCheckerOverride = { com.apkup.util.ApkCompatibilityResult(isCompatible = true) }
            )

            // Hold a foreground lease on update id=77 with an in-progress partial file
            val fgDir = java.io.File(storageDir, "download_staging_77").apply { mkdirs() }
            val fgPart = java.io.File(fgDir, "base.apk.part").apply { writeBytes("ACTIVE_FG".toByteArray()) }
            com.apkup.util.DownloadStorageManager.acquireStagingLease(77)

            try {
                val job1 = async(kotlinx.coroutines.Dispatchers.IO) {
                    runnerA.execute(
                        listOf(
                            sampleUpdate(77, "com.example.leased"),
                            sampleUpdate(101, "com.example.run1")
                        ),
                        forceImmediate = true
                    )
                }
                kotlinx.coroutines.withTimeout(5_000L) { firstEnteredGate.await() }

                val job2 = async(kotlinx.coroutines.Dispatchers.IO) {
                    runnerB.execute(
                        listOf(sampleUpdate(102, "com.example.run2")),
                        forceImmediate = true
                    )
                }

                // While job1 is still inside execute, job2 must be blocked on executionMutex
                assertEquals(1, activeConcurrent.get())
                releaseFirstGate.complete(Unit)

                val summary1 = job1.await()
                val summary2 = job2.await()

                assertEquals(
                    "Concurrent ShizukuAutoUpdateRunner.execute calls must never overlap",
                    1,
                    maxConcurrent.get()
                )
                assertEquals(listOf("com.example.run1"), summary1.updatedPackages)
                assertFalse("Leased foreground update must be skipped, not marked manual", "com.example.leased" in summary1.manualRequiredPackages)
                assertEquals(listOf("com.example.run2"), summary2.updatedPackages)
                assertEquals(listOf("com.example.run1", "com.example.run2"), installedOrder.toList())
                assertTrue("Foreground leased staging dir must never be deleted by background runner", fgPart.exists())
            } finally {
                com.apkup.util.DownloadStorageManager.releaseStagingLease(77)
                installer.close()
            }
        } finally {
            com.apkup.util.DownloadStorageManager.clearStagingLeasesForTests()
            storageDir.deleteRecursively()
        }
    }

    @Test
    fun `executeAutoUpdateWork enforces forceImmediate bypass window re-enqueue cache hit vs 90s fresh scan and hadPriorDeferred follow-up`() = runTest {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(true)
            autoInstallUpdates.put(false)
            autoInstallWifiOnly.put(true)
            autoInstallChargingOnly.put(false)
            autoUpdateWindowEnabled.put(true)
            autoUpdateWindowMode.put(UpdateWindowMode.QUIET_PAUSE)
            autoUpdateWindowStartMinutes.put(22 * 60)
            autoUpdateWindowEndMinutes.put(7 * 60)
        }

        // 1. Background run exits cleanly when autoInstallUpdates=false
        var runnerCalls = 0
        val skippedDisabled = ShizukuAutoUpdateWorker.executeAutoUpdateWork(
            forceImmediate = false,
            fromAutomation = false,
            continuationChunk = 0,
            deferredRetryAttempt = 0,
            skipPackages = emptySet(),
            hadPriorDeferred = false,
            runAttemptCount = 0,
            prefs = prefs,
            isInstallOnCommandAllowed = { true },
            nowMinuteOfDayProvider = { 23 * 60 },
            cachedResultProvider = { kotlin.Result.success(emptyList<AppInstalled>()) to null },
            freshUpdatesFlowProvider = { flowOf() },
            onScheduleWindowReEnqueue = { _, _, _ -> },
            safetyStatusProvider = { healthySafety() },
            onShowAbortedNotification = {},
            onShowUpdateNotification = {},
            onRunExecutor = { _, _, _ ->
                runnerCalls++
                AutoUpdateExecutionSummary(emptyList(), emptyList(), true)
            },
            onNotifyWidgetChanged = {},
            onEnqueueFollowUp = { _, _, _, _, _, _, _, _, _ -> }
        )
        assertEquals(ListenableWorker.Result.success(), skippedDisabled)
        assertEquals(0, runnerCalls)

        // 2. Background run with autoInstallUpdates=true inside quiet window re-enqueues for end of window
        prefs.autoInstallUpdates.put(true)
        var reEnqueuedDelay = -1
        val windowPaused = ShizukuAutoUpdateWorker.executeAutoUpdateWork(
            forceImmediate = false,
            fromAutomation = false,
            continuationChunk = 0,
            deferredRetryAttempt = 0,
            skipPackages = emptySet(),
            hadPriorDeferred = false,
            runAttemptCount = 0,
            prefs = prefs,
            isInstallOnCommandAllowed = { true },
            nowMinuteOfDayProvider = { 23 * 60 }, // 480m until 07:00
            cachedResultProvider = { kotlin.Result.success(emptyList<AppInstalled>()) to null },
            freshUpdatesFlowProvider = { flowOf() },
            onScheduleWindowReEnqueue = { _, _, delayMins -> reEnqueuedDelay = delayMins },
            safetyStatusProvider = { healthySafety() },
            onShowAbortedNotification = {},
            onShowUpdateNotification = {},
            onRunExecutor = { _, _, _ -> AutoUpdateExecutionSummary(emptyList(), emptyList(), true) },
            onNotifyWidgetChanged = {},
            onEnqueueFollowUp = { _, _, _, _, _, _, _, _, _ -> }
        )
        assertEquals(ListenableWorker.Result.success(), windowPaused)
        assertEquals(480, reEnqueuedDelay)

        // 3. forceImmediate=true bypasses BOTH disabled autoInstallUpdates AND quiet window, and uses non-empty cache without fresh scan
        prefs.autoInstallUpdates.put(false)
        var freshScanTriggered = false
        var followUpCalled = false
        val cachedHit = UpdateCheckResult(
            updates = listOf(sampleUpdate(1, "com.example.cached")),
            successfulRequests = 1,
            failedRequests = 0
        )
        val forceImmediateRes = ShizukuAutoUpdateWorker.executeAutoUpdateWork(
            forceImmediate = true,
            fromAutomation = false,
            continuationChunk = 1,
            deferredRetryAttempt = 0,
            skipPackages = emptySet(),
            hadPriorDeferred = false,
            runAttemptCount = 0,
            prefs = prefs,
            isInstallOnCommandAllowed = { true },
            nowMinuteOfDayProvider = { 23 * 60 },
            cachedResultProvider = { Result.success(listOf(AppInstalled("Cached", "com.example.cached", "1.0.0", 10L))) to cachedHit },
            freshUpdatesFlowProvider = { freshScanTriggered = true; flowOf() },
            onScheduleWindowReEnqueue = { _, _, _ -> },
            safetyStatusProvider = { healthySafety() },
            onShowAbortedNotification = {},
            onShowUpdateNotification = {},
            onRunExecutor = { updates, force, _ ->
                runnerCalls++
                assertTrue(force)
                assertEquals(listOf("com.example.cached"), updates.map { it.packageName })
                AutoUpdateExecutionSummary(listOf("com.example.cached"), emptyList(), true)
            },
            onNotifyWidgetChanged = {},
            onEnqueueFollowUp = { _, _, _, _, _, _, _, _, _ -> followUpCalled = true }
        )
        assertEquals(ListenableWorker.Result.success(), forceImmediateRes)
        assertFalse("Non-empty cache hit must skip fresh network scan", freshScanTriggered)
        assertEquals(1, runnerCalls)
        assertTrue(followUpCalled)

        // 4. Cache miss falls back to fresh 90s scan: virtual timeout retries at attempt < 3 and fails at attempt >= 3
        prefs.autoInstallUpdates.put(true)
        prefs.autoUpdateWindowEnabled.put(false)
        val timeoutRetry = ShizukuAutoUpdateWorker.executeAutoUpdateWork(
            forceImmediate = false,
            fromAutomation = false,
            continuationChunk = 0,
            deferredRetryAttempt = 0,
            skipPackages = emptySet(),
            hadPriorDeferred = false,
            runAttemptCount = 2,
            prefs = prefs,
            isInstallOnCommandAllowed = { true },
            cachedResultProvider = { kotlin.Result.success(emptyList<AppInstalled>()) to null },
            freshUpdatesFlowProvider = { flow { awaitCancellation() } },
            onScheduleWindowReEnqueue = { _, _, _ -> },
            safetyStatusProvider = { healthySafety() },
            onShowAbortedNotification = {},
            onShowUpdateNotification = {},
            onRunExecutor = { _, _, _ -> AutoUpdateExecutionSummary(emptyList(), emptyList(), true) },
            onNotifyWidgetChanged = {},
            onEnqueueFollowUp = { _, _, _, _, _, _, _, _, _ -> }
        )
        assertEquals(ListenableWorker.Result.retry(), timeoutRetry)

        val timeoutFail = ShizukuAutoUpdateWorker.executeAutoUpdateWork(
            forceImmediate = false,
            fromAutomation = false,
            continuationChunk = 0,
            deferredRetryAttempt = 0,
            skipPackages = emptySet(),
            hadPriorDeferred = false,
            runAttemptCount = 3,
            prefs = prefs,
            isInstallOnCommandAllowed = { true },
            cachedResultProvider = { kotlin.Result.success(emptyList<AppInstalled>()) to null },
            freshUpdatesFlowProvider = { flow { awaitCancellation() } },
            onScheduleWindowReEnqueue = { _, _, _ -> },
            safetyStatusProvider = { healthySafety() },
            onShowAbortedNotification = {},
            onShowUpdateNotification = {},
            onRunExecutor = { _, _, _ -> AutoUpdateExecutionSummary(emptyList(), emptyList(), true) },
            onNotifyWidgetChanged = {},
            onEnqueueFollowUp = { _, _, _, _, _, _, _, _, _ -> }
        )
        assertEquals(ListenableWorker.Result.failure(), timeoutFail)

        // 5. All updates filtered by skipPackages + hadPriorDeferred=true triggers deferred retry follow-up
        var deferredFollowUpScheduled = false
        val emptyWithPriorDeferred = ShizukuAutoUpdateWorker.executeAutoUpdateWork(
            forceImmediate = false,
            fromAutomation = false,
            continuationChunk = 2,
            deferredRetryAttempt = 1,
            skipPackages = setOf("com.example.cached"),
            hadPriorDeferred = true,
            runAttemptCount = 0,
            prefs = prefs,
            isInstallOnCommandAllowed = { true },
            cachedResultProvider = { kotlin.Result.success(emptyList<AppInstalled>()) to cachedHit },
            freshUpdatesFlowProvider = { flowOf() },
            onScheduleWindowReEnqueue = { _, _, _ -> },
            safetyStatusProvider = { healthySafety() },
            onShowAbortedNotification = {},
            onShowUpdateNotification = {},
            onRunExecutor = { _, _, _ -> AutoUpdateExecutionSummary(emptyList(), emptyList(), true) },
            onNotifyWidgetChanged = {},
            onEnqueueFollowUp = { _, _, _, chunk, retry, _, _, _, hadDef ->
                assertEquals(0, chunk)
                assertEquals(1, retry)
                assertTrue(hadDef)
                deferredFollowUpScheduled = true
            }
        )
        assertEquals(ListenableWorker.Result.success(), emptyWithPriorDeferred)
        assertTrue(deferredFollowUpScheduled)
    }

    @Test
    fun `executeAutoUpdateWork safety guard aborts forceImmediate with specific reason and caps background retries at 3`() = runTest {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useRootInstaller.put(true)
            autoInstallUpdates.put(true)
        }
        val cached = UpdateCheckResult(updates = listOf(sampleUpdate(1), sampleUpdate(2, "com.example.two")), successfulRequests = 1, failedRequests = 0)
        val abortedReasons = mutableListOf<AutoUpdateAbortReason>()
        val fallbackNotifCounts = mutableListOf<Int>()

        val lowBatterySafety = BatchSafetyStatus(
            isLowBattery = true,
            batteryPercent = 10,
            isCharging = false,
            isLowStorage = false,
            freeStorageBytes = 2L * 1024L * 1024L * 1024L
        )
        val lowStorageSafety = BatchSafetyStatus(
            isLowBattery = true,
            batteryPercent = 10,
            isCharging = true, // charging suppresses battery warning, so warning is LOW_STORAGE
            isLowStorage = true,
            freeStorageBytes = 20L * 1024L * 1024L
        )

        // 1. forceImmediate + low battery -> LOW_BATTERY abort notification + Result.failure()
        val f1 = ShizukuAutoUpdateWorker.executeAutoUpdateWork(
            forceImmediate = true,
            fromAutomation = false,
            continuationChunk = 0,
            deferredRetryAttempt = 0,
            skipPackages = emptySet(),
            hadPriorDeferred = false,
            runAttemptCount = 0,
            prefs = prefs,
            isInstallOnCommandAllowed = { true },
            cachedResultProvider = { kotlin.Result.success(emptyList<AppInstalled>()) to cached },
            freshUpdatesFlowProvider = { flowOf() },
            onScheduleWindowReEnqueue = { _, _, _ -> },
            safetyStatusProvider = { lowBatterySafety },
            onShowAbortedNotification = { abortedReasons += it },
            onShowUpdateNotification = { fallbackNotifCounts += it },
            onRunExecutor = { _, _, _ -> AutoUpdateExecutionSummary(emptyList(), emptyList(), true) },
            onNotifyWidgetChanged = {},
            onEnqueueFollowUp = { _, _, _, _, _, _, _, _, _ -> }
        )
        assertEquals(ListenableWorker.Result.failure(), f1)
        assertEquals(listOf(AutoUpdateAbortReason.LOW_BATTERY), abortedReasons)

        // 2. forceImmediate + low storage -> LOW_STORAGE abort notification + Result.failure()
        val f2 = ShizukuAutoUpdateWorker.executeAutoUpdateWork(
            forceImmediate = true,
            fromAutomation = false,
            continuationChunk = 0,
            deferredRetryAttempt = 0,
            skipPackages = emptySet(),
            hadPriorDeferred = false,
            runAttemptCount = 0,
            prefs = prefs,
            isInstallOnCommandAllowed = { true },
            cachedResultProvider = { kotlin.Result.success(emptyList<AppInstalled>()) to cached },
            freshUpdatesFlowProvider = { flowOf() },
            onScheduleWindowReEnqueue = { _, _, _ -> },
            safetyStatusProvider = { lowStorageSafety },
            onShowAbortedNotification = { abortedReasons += it },
            onShowUpdateNotification = { fallbackNotifCounts += it },
            onRunExecutor = { _, _, _ -> AutoUpdateExecutionSummary(emptyList(), emptyList(), true) },
            onNotifyWidgetChanged = {},
            onEnqueueFollowUp = { _, _, _, _, _, _, _, _, _ -> }
        )
        assertEquals(ListenableWorker.Result.failure(), f2)
        assertEquals(listOf(AutoUpdateAbortReason.LOW_BATTERY, AutoUpdateAbortReason.LOW_STORAGE), abortedReasons)

        // 3. Background runAttemptCount < 3 -> Result.retry() without notification
        val bgRetry = ShizukuAutoUpdateWorker.executeAutoUpdateWork(
            forceImmediate = false,
            fromAutomation = false,
            continuationChunk = 0,
            deferredRetryAttempt = 0,
            skipPackages = emptySet(),
            hadPriorDeferred = false,
            runAttemptCount = 2,
            prefs = prefs,
            isInstallOnCommandAllowed = { true },
            cachedResultProvider = { kotlin.Result.success(emptyList<AppInstalled>()) to cached },
            freshUpdatesFlowProvider = { flowOf() },
            onScheduleWindowReEnqueue = { _, _, _ -> },
            safetyStatusProvider = { lowBatterySafety },
            onShowAbortedNotification = { abortedReasons += it },
            onShowUpdateNotification = { fallbackNotifCounts += it },
            onRunExecutor = { _, _, _ -> AutoUpdateExecutionSummary(emptyList(), emptyList(), true) },
            onNotifyWidgetChanged = {},
            onEnqueueFollowUp = { _, _, _, _, _, _, _, _, _ -> }
        )
        assertEquals(ListenableWorker.Result.retry(), bgRetry)
        assertTrue(fallbackNotifCounts.isEmpty())

        // 4. Background runAttemptCount >= 3 -> shows standard update notification + Result.failure()
        val bgCap = ShizukuAutoUpdateWorker.executeAutoUpdateWork(
            forceImmediate = false,
            fromAutomation = false,
            continuationChunk = 0,
            deferredRetryAttempt = 0,
            skipPackages = emptySet(),
            hadPriorDeferred = false,
            runAttemptCount = 3,
            prefs = prefs,
            isInstallOnCommandAllowed = { true },
            cachedResultProvider = { kotlin.Result.success(emptyList<AppInstalled>()) to cached },
            freshUpdatesFlowProvider = { flowOf() },
            onScheduleWindowReEnqueue = { _, _, _ -> },
            safetyStatusProvider = { lowBatterySafety },
            onShowAbortedNotification = { abortedReasons += it },
            onShowUpdateNotification = { fallbackNotifCounts += it },
            onRunExecutor = { _, _, _ -> AutoUpdateExecutionSummary(emptyList(), emptyList(), true) },
            onNotifyWidgetChanged = {},
            onEnqueueFollowUp = { _, _, _, _, _, _, _, _, _ -> }
        )
        assertEquals(ListenableWorker.Result.failure(), bgCap)
        assertEquals(listOf(2), fallbackNotifCounts)
    }

    @Test
    fun `runtime constraint evaluators handle Wi-Fi Ethernet metered internet charging 15-percent battery boundary and Context fallbacks`() {
        // 1. Network evaluators
        assertFalse(evaluateUnmeteredWifiOrEthernet(null))
        assertFalse(evaluateUnmeteredWifiOrEthernet(NetworkTransportProbe(hasActiveNetwork = false, hasWifi = true)))
        assertTrue(evaluateUnmeteredWifiOrEthernet(NetworkTransportProbe(hasActiveNetwork = true, hasWifi = true)))
        assertTrue(evaluateUnmeteredWifiOrEthernet(NetworkTransportProbe(hasActiveNetwork = true, hasEthernet = true)))
        assertTrue(evaluateUnmeteredWifiOrEthernet(NetworkTransportProbe(hasActiveNetwork = true, isNotMetered = true)))
        assertFalse(evaluateUnmeteredWifiOrEthernet(NetworkTransportProbe(hasActiveNetwork = true, hasInternet = true)))

        assertFalse(evaluateAnyNetworkConnected(null))
        assertFalse(evaluateAnyNetworkConnected(NetworkTransportProbe(hasActiveNetwork = true, hasInternet = false)))
        assertTrue(evaluateAnyNetworkConnected(NetworkTransportProbe(hasActiveNetwork = true, hasInternet = true)))

        // 2. Charging & battery threshold evaluators (strictly > 15%)
        assertTrue(evaluateDeviceCharging(batteryManagerCharging = true, stickyStatus = -1, stickyPlugged = 0))
        assertTrue(evaluateDeviceCharging(batteryManagerCharging = false, stickyStatus = BatteryManager.BATTERY_STATUS_CHARGING, stickyPlugged = 0))
        assertTrue(evaluateDeviceCharging(batteryManagerCharging = false, stickyStatus = BatteryManager.BATTERY_STATUS_FULL, stickyPlugged = 0))
        assertTrue(evaluateDeviceCharging(batteryManagerCharging = null, stickyStatus = BatteryManager.BATTERY_STATUS_DISCHARGING, stickyPlugged = BatteryManager.BATTERY_PLUGGED_USB))
        assertFalse(evaluateDeviceCharging(batteryManagerCharging = false, stickyStatus = BatteryManager.BATTERY_STATUS_DISCHARGING, stickyPlugged = 0))

        assertTrue(evaluateBatteryNotLow(hasStickyBroadcast = false, level = -1, scale = -1))
        assertTrue(evaluateBatteryNotLow(hasStickyBroadcast = true, level = -1, scale = 100))
        assertFalse("15% is low battery (must be > 15%)", evaluateBatteryNotLow(hasStickyBroadcast = true, level = 15, scale = 100))
        assertTrue("16% satisfies battery-not-low threshold", evaluateBatteryNotLow(hasStickyBroadcast = true, level = 16, scale = 100))

        // 3. Combined matrix
        assertTrue(
            evaluateAutoInstallConstraints(
                wifiOnly = true,
                chargingOnly = true,
                unmeteredWifiOrEthernet = true,
                anyNetworkConnected = false,
                deviceCharging = true,
                batteryNotLow = false
            )
        )
        assertFalse(
            evaluateAutoInstallConstraints(
                wifiOnly = true,
                chargingOnly = false,
                unmeteredWifiOrEthernet = false,
                anyNetworkConnected = true,
                deviceCharging = true,
                batteryNotLow = true
            )
        )
        assertFalse(
            evaluateAutoInstallConstraints(
                wifiOnly = false,
                chargingOnly = false,
                unmeteredWifiOrEthernet = true,
                anyNetworkConnected = true,
                deviceCharging = false,
                batteryNotLow = false
            )
        )

        // 4. Context-accepting wrappers with custom sticky battery Intent & exception resilience
        fun fakeBatteryContext(extras: Map<String, Int>?): ContextWrapper = object : ContextWrapper(null) {
            override fun getSystemService(name: String): Any? = null
            override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter?): Intent? {
                if (extras == null) return null
                return object : Intent() {
                    override fun getIntExtra(name: String?, defaultValue: Int): Int =
                        extras[name] ?: defaultValue
                }
            }
        }

        val chargingLowCtx = fakeBatteryContext(
            mapOf(
                BatteryManager.EXTRA_STATUS to BatteryManager.BATTERY_STATUS_CHARGING,
                BatteryManager.EXTRA_PLUGGED to BatteryManager.BATTERY_PLUGGED_AC,
                BatteryManager.EXTRA_LEVEL to 12,
                BatteryManager.EXTRA_SCALE to 100
            )
        )
        assertTrue(isDeviceCharging(chargingLowCtx))
        assertFalse(isBatteryNotLow(chargingLowCtx))
        assertFalse(isUnmeteredWifiOrEthernet(chargingLowCtx))
        assertFalse(isAnyNetworkConnected(chargingLowCtx))
        assertFalse(areAutoInstallConstraintsMet(chargingLowCtx, wifiOnly = false, chargingOnly = true))

        val throwingCtx = object : ContextWrapper(null) {
            override fun getSystemService(name: String): Any? = throw SecurityException("Service denied")
            override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter?): Intent? =
                throw SecurityException("Receiver denied")
        }
        assertFalse(isUnmeteredWifiOrEthernet(throwingCtx))
        assertFalse(isAnyNetworkConnected(throwingCtx))
        assertFalse(isDeviceCharging(throwingCtx))
        assertTrue("isBatteryNotLow fails open to true if sticky broadcast cannot be read", isBatteryNotLow(throwingCtx))
    }
}
