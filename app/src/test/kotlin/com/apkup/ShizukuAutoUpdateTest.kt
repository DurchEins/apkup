package com.apkup

import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.CachedAppUpdateDto
import com.apkup.data.ui.CachedUpdateSnapshot
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.Link
import com.apkup.data.ui.UpdateInstallMode
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.ApkMirrorResolver
import com.apkup.util.AppJournal
import com.apkup.util.AutoUpdateAbortReason
import com.apkup.util.AutoUpdateNotifier
import com.apkup.util.Downloader
import com.apkup.util.InstallLog
import com.apkup.util.InstallPart
import com.apkup.util.SessionInstaller
import com.apkup.util.ShizukuBridge
import com.apkup.util.formatAutoUpdateSummary
import com.apkup.worker.AutoUpdateExecutionSummary
import com.apkup.worker.ShizukuAutoUpdateRunner
import com.apkup.worker.ShizukuAutoUpdateWorker
import com.apkup.worker.UpdatesWorker
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class ShizukuAutoUpdateTest {

    @Test
    fun `formatAutoUpdateSummary handles full success, partial success, and zero silent updates`() {
        assertNull(
            formatAutoUpdateSummary(
                updatedAppNames = emptyList(),
                manualRequiredAppNames = listOf("Signal"),
                completeTitle = "Complete",
                partialTitle = "Partial",
                completeDescProvider = { "$it updated" },
                partialDescProvider = { u, m -> "$u updated, $m manual" },
                updatedListProvider = { "Updated: $it" },
                manualReadyListProvider = { "Ready: $it" }
            )
        )

        val full = formatAutoUpdateSummary(
            updatedAppNames = listOf("NewPipe", "Bitwarden"),
            manualRequiredAppNames = emptyList(),
            completeTitle = "Updates installed automatically",
            partialTitle = "Background updates completed",
            completeDescProvider = { "$it apps updated silently" },
            partialDescProvider = { u, m -> "$u updated • $m ready" },
            updatedListProvider = { "Updated: $it" },
            manualReadyListProvider = { "Ready to install: $it" }
        )
        assertNotNull(full)
        assertEquals("Updates installed automatically", full!!.title)
        assertEquals("2 apps updated silently", full.contentText)
        assertTrue(full.bigText.contains("Updated: NewPipe, Bitwarden"))

        val partial = formatAutoUpdateSummary(
            updatedAppNames = listOf("NewPipe"),
            manualRequiredAppNames = listOf("Signal"),
            completeTitle = "Updates installed automatically",
            partialTitle = "Background updates completed",
            completeDescProvider = { "$it apps updated silently" },
            partialDescProvider = { u, m -> "$u updated • $m ready" },
            updatedListProvider = { "Updated: $it" },
            manualReadyListProvider = { "Ready to install: $it" }
        )
        assertNotNull(partial)
        assertEquals("Background updates completed", partial!!.title)
        assertEquals("1 updated • 1 ready", partial.contentText)
        assertTrue(partial.bigText.contains("Updated: NewPipe"))
        assertTrue(partial.bigText.contains("Ready to install: Signal"))
    }

    @Test
    fun `buildWorkConstraints maps Wi-Fi and charging guards accurately`() {
        val guarded = ShizukuAutoUpdateWorker.buildWorkConstraints(wifiOnly = true, chargingOnly = true)
        assertEquals(NetworkType.UNMETERED, guarded.requiredNetworkType)
        assertTrue(guarded.requiresCharging())
        assertFalse(guarded.requiresBatteryNotLow())

        val unguarded = ShizukuAutoUpdateWorker.buildWorkConstraints(wifiOnly = false, chargingOnly = false)
        assertEquals(NetworkType.CONNECTED, unguarded.requiredNetworkType)
        assertFalse(unguarded.requiresCharging())
        assertTrue(unguarded.requiresBatteryNotLow())
    }

    @Test
    fun `evaluateBatchInstallPreflight enforces automation policy and silent installer without blocking manual runs`() {
        // Automation trigger fails closed when install-on-command policy was disabled after enqueue
        assertEquals(
            ShizukuAutoUpdateWorker.BatchInstallPreflight.FAIL_POLICY_DISABLED,
            ShizukuAutoUpdateWorker.evaluateBatchInstallPreflight(
                fromAutomation = true,
                isInstallOnCommandAllowed = false,
                isSilentInstallerConfigured = true
            )
        )

        // Automation trigger fails cleanly when neither Shizuku nor Root is configured
        assertEquals(
            ShizukuAutoUpdateWorker.BatchInstallPreflight.FAIL_NO_SILENT_INSTALLER,
            ShizukuAutoUpdateWorker.evaluateBatchInstallPreflight(
                fromAutomation = true,
                isInstallOnCommandAllowed = true,
                isSilentInstallerConfigured = false
            )
        )

        // Automation trigger proceeds when both policy and silent installer are enabled
        assertEquals(
            ShizukuAutoUpdateWorker.BatchInstallPreflight.PROCEED,
            ShizukuAutoUpdateWorker.evaluateBatchInstallPreflight(
                fromAutomation = true,
                isInstallOnCommandAllowed = true,
                isSilentInstallerConfigured = true
            )
        )

        // Manual notification trigger (NotificationInstallAllReceiver) is not blocked by automation policy
        assertEquals(
            ShizukuAutoUpdateWorker.BatchInstallPreflight.PROCEED,
            ShizukuAutoUpdateWorker.evaluateBatchInstallPreflight(
                fromAutomation = false,
                isInstallOnCommandAllowed = false,
                isSilentInstallerConfigured = true
            )
        )

        // Non-automation trigger without silent installer preserves existing silent-skip behavior
        assertEquals(
            ShizukuAutoUpdateWorker.BatchInstallPreflight.SKIP_SUCCESS,
            ShizukuAutoUpdateWorker.evaluateBatchInstallPreflight(
                fromAutomation = false,
                isInstallOnCommandAllowed = false,
                isSilentInstallerConfigured = false
            )
        )
    }

    @Test
    fun `runner deletes staging on silent success, preserves 24h ready cache on failure, and prunes snapshot`() = runBlocking {
        val tempDir = Files.createTempDirectory("apkup_auto_update_test").toFile()
        try {
            val prefs = Prefs(InMemoryPrefsBackend()).apply {
                useShizukuInstaller.put(true)
                autoInstallUpdates.put(true)
                cachedUpdateSnapshot.put(
                    CachedUpdateSnapshot(
                        timestampMillis = 123_456L,
                        updates = listOf(
                            CachedAppUpdateDto(name = "App One", packageName = "org.one", versionCode = 20L),
                            CachedAppUpdateDto(name = "App Two", packageName = "org.two", versionCode = 30L)
                        )
                    )
                )
            }

            val okHttp = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val payload = "fake-apk-binary-${chain.request().url.encodedPath}"
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(payload.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                        .build()
                }
                .build()
            val downloader = Downloader(okHttp, okHttp)
            val apkMirrorResolver = ApkMirrorResolver(client = okHttp, minDelayMs = 0L)
            val bridge = TestShizukuBridge(
                ready = true,
                installHandler = { pkg -> pkg == "org.one" } // org.one succeeds, org.two fails silently
            )
            val installer = SessionInstaller(
                context = null,
                installLog = InstallLog(),
                prefs = prefs,
                shizukuBridgeOverride = bridge
            )
            val notification = RecordingAutoUpdateNotifier()

            val runner = ShizukuAutoUpdateRunner(
                storageBaseDir = tempDir,
                prefs = prefs,
                downloader = downloader,
                apkMirrorResolver = apkMirrorResolver,
                installer = installer,
                notification = notification
            )

            val updates = listOf(
                AppUpdate(
                    name = "App One",
                    packageName = "org.one",
                    version = "2.0.0",
                    oldVersion = "1.0.0",
                    versionCode = 20L,
                    oldVersionCode = 10L,
                    source = GitHubSource,
                    link = Link.Url("https://releases.example.org/app-one.apk"),
                    id = 101
                ),
                AppUpdate(
                    name = "App Two",
                    packageName = "org.two",
                    version = "3.0.0",
                    oldVersion = "2.0.0",
                    versionCode = 30L,
                    oldVersionCode = 20L,
                    source = GitHubSource,
                    link = Link.Url("https://releases.example.org/app-two.apk"),
                    id = 102
                )
            )

            val summary = runner.execute(updates)
            assertTrue(summary.shizukuWasReady)
            assertEquals(listOf("org.one"), summary.updatedPackages)
            assertEquals(listOf("org.two"), summary.manualRequiredPackages)

            // App One staging directory was deleted after silent install
            assertFalse(downloader.hasReadyCachedApk(tempDir, 101, 20L))
            // App Two staging directory is preserved with .ready marker for 24h instant manual retry
            assertTrue(downloader.hasReadyCachedApk(tempDir, 102, 30L))

            // Snapshot pruned org.one while keeping org.two
            val remainingPackages = prefs.readCachedSnapshotSafe().updates.orEmpty().map { it.packageName }
            assertEquals(listOf("org.two"), remainingPackages)

            // Summary notification recorded partial outcome
            assertEquals(listOf("App One"), notification.lastSummaryUpdated)
            assertEquals(listOf("App Two"), notification.lastSummaryManual)
            assertNull(notification.lastStandardUpdateCount)

            // Update history recorded only the silently installed app (App One) with AUTO_SHIZUKU mode
            val recordedHistory = prefs.readUpdateHistorySafe()
            assertEquals(1, recordedHistory.size)
            assertEquals("org.one", recordedHistory.first().packageName)
            assertEquals(UpdateInstallMode.AUTO_SHIZUKU, recordedHistory.first().installMode)
            assertTrue(recordedHistory.first().previousVersionUrl.isNotBlank())
        } finally {
            runCatching { tempDir.deleteRecursively() }
        }
    }

    @Test
    fun `runner falls back to standard notification without downloading when Shizuku is unavailable`() = runBlocking {
        val tempDir = Files.createTempDirectory("apkup_auto_skip_test").toFile()
        try {
            val prefs = Prefs(InMemoryPrefsBackend()).apply {
                useShizukuInstaller.put(true)
                autoInstallUpdates.put(true)
            }
            val okHttp = OkHttpClient.Builder().build()
            val downloader = Downloader(okHttp, okHttp)
            val apkMirrorResolver = ApkMirrorResolver(client = okHttp, minDelayMs = 0L)
            val bridge = TestShizukuBridge(ready = false)
            val installer = SessionInstaller(
                context = null,
                installLog = InstallLog(),
                prefs = prefs,
                shizukuBridgeOverride = bridge
            )
            val notification = RecordingAutoUpdateNotifier()

            val runner = ShizukuAutoUpdateRunner(
                storageBaseDir = tempDir,
                prefs = prefs,
                downloader = downloader,
                apkMirrorResolver = apkMirrorResolver,
                installer = installer,
                notification = notification
            )

            val updates = listOf(
                AppUpdate(
                    name = "Signal",
                    packageName = "org.thoughtcrime.securesms",
                    version = "7.0",
                    oldVersion = "6.9",
                    versionCode = 700L,
                    oldVersionCode = 690L,
                    source = GitHubSource,
                    link = Link.Url("https://invalid.local/signal.apk"),
                    id = 301
                )
            )

            val summary = runner.execute(updates)
            assertFalse(summary.shizukuWasReady)
            assertTrue(summary.updatedPackages.isEmpty())
            assertEquals(1, notification.lastStandardUpdateCount)
            assertNull(notification.lastSummaryUpdated)
        } finally {
            runCatching { tempDir.deleteRecursively() }
        }
    }

    @Test
    fun `runner pauses after chunk time budget, prunes installed apps immediately, and reports remaining for continuation`() = runBlocking {
        val tempDir = Files.createTempDirectory("apkup_auto_update_chunk_test").toFile()
        try {
            val prefs = Prefs(InMemoryPrefsBackend()).apply {
                useShizukuInstaller.put(true)
                autoInstallUpdates.put(true)
                cachedUpdateSnapshot.put(
                    CachedUpdateSnapshot(
                        timestampMillis = 999_000L,
                        updates = listOf(
                            CachedAppUpdateDto(name = "App 1", packageName = "org.chunk.one", versionCode = 11L),
                            CachedAppUpdateDto(name = "App 2", packageName = "org.chunk.two", versionCode = 22L),
                            CachedAppUpdateDto(name = "App 3", packageName = "org.chunk.three", versionCode = 33L),
                            CachedAppUpdateDto(name = "App 4", packageName = "org.chunk.four", versionCode = 44L)
                        )
                    )
                )
            }

            val okHttp = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("fake-apk".toResponseBody("application/vnd.android.package-archive".toMediaType()))
                        .build()
                }
                .build()
            val downloader = Downloader(okHttp, okHttp)
            val apkMirrorResolver = ApkMirrorResolver(client = okHttp, minDelayMs = 0L)
            var nowMs = 1_000L
            val bridge = TestShizukuBridge(
                ready = true,
                installHandler = {
                    // Simulate 4 minutes elapsed per installed app so chunk budget (7m) triggers after 2 apps
                    nowMs += 4L * 60_000L
                    true
                }
            )
            val installer = SessionInstaller(
                context = null,
                installLog = InstallLog(),
                prefs = prefs,
                shizukuBridgeOverride = bridge
            )
            val notification = RecordingAutoUpdateNotifier()

            val runner = ShizukuAutoUpdateRunner(
                storageBaseDir = tempDir,
                prefs = prefs,
                downloader = downloader,
                apkMirrorResolver = apkMirrorResolver,
                installer = installer,
                notification = notification,
                clockMs = { nowMs },
                maxChunkDurationMs = 7L * 60_000L
            )

            val updates = listOf(
                AppUpdate("App 1", "org.chunk.one", "2.0", "1.0", 11L, 10L, GitHubSource, Link.Url("https://releases.example.org/1.apk"), id = 401),
                AppUpdate("App 2", "org.chunk.two", "2.0", "1.0", 22L, 20L, GitHubSource, Link.Url("https://releases.example.org/2.apk"), id = 402),
                AppUpdate("App 3", "org.chunk.three", "2.0", "1.0", 33L, 30L, GitHubSource, Link.Url("https://releases.example.org/3.apk"), id = 403),
                AppUpdate("App 4", "org.chunk.four", "2.0", "1.0", 44L, 40L, GitHubSource, Link.Url("https://releases.example.org/4.apk"), id = 404)
            )

            val summary = runner.execute(updates)
            assertEquals(listOf("org.chunk.one", "org.chunk.two"), summary.updatedPackages)
            assertEquals(listOf("org.chunk.three", "org.chunk.four"), summary.remainingPackagesForContinuation)
            assertTrue(summary.deferredPackages.isEmpty())

            // Installed apps were pruned immediately from snapshot while remaining apps stay pending
            val remainingInSnapshot = prefs.readCachedSnapshotSafe().updates.orEmpty().map { it.packageName }
            assertEquals(listOf("org.chunk.three", "org.chunk.four"), remainingInSnapshot)

            val followUp = ShizukuAutoUpdateWorker.decideFollowUpSchedule(
                summary = summary,
                continuationChunk = 0,
                deferredRetryAttempt = 0
            )
            assertEquals(ShizukuAutoUpdateWorker.FollowUpSchedule.Continuation(nextChunk = 1), followUp)

            // Cap prevents infinite continuation loops
            val capped = ShizukuAutoUpdateWorker.decideFollowUpSchedule(
                summary = summary,
                continuationChunk = ShizukuAutoUpdateWorker.MAX_CONTINUATION_CHUNKS,
                deferredRetryAttempt = 0
            )
            assertEquals(ShizukuAutoUpdateWorker.FollowUpSchedule.None, capped)
        } finally {
            runCatching { tempDir.deleteRecursively() }
        }
    }

    @Test
    fun `runner defers open or recent app while keeping ready cache and installs closed app immediately`() = runBlocking {
        val tempDir = Files.createTempDirectory("apkup_auto_update_defer_test").toFile()
        try {
            val prefs = Prefs(InMemoryPrefsBackend()).apply {
                useShizukuInstaller.put(true)
                autoInstallUpdates.put(true)
                autoUpdateDeferMode.put(com.apkup.data.ui.AutoUpdateDeferMode.FOREGROUND_AND_RECENTS)
                cachedUpdateSnapshot.put(
                    CachedUpdateSnapshot(
                        timestampMillis = 999_000L,
                        updates = listOf(
                            CachedAppUpdateDto(name = "Busy App", packageName = "org.busy.app", versionCode = 50L),
                            CachedAppUpdateDto(name = "Closed App", packageName = "org.closed.app", versionCode = 60L)
                        )
                    )
                )
            }

            val okHttp = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("fake-apk".toResponseBody("application/vnd.android.package-archive".toMediaType()))
                        .build()
                }
                .build()
            val downloader = Downloader(okHttp, okHttp)
            val apkMirrorResolver = ApkMirrorResolver(client = okHttp, minDelayMs = 0L)
            val installedOrder = mutableListOf<String>()
            val bridge = TestShizukuBridge(
                ready = true,
                installHandler = { pkg ->
                    installedOrder += pkg
                    true
                }
            )
            val installer = SessionInstaller(
                context = null,
                installLog = InstallLog(),
                prefs = prefs,
                shizukuBridgeOverride = bridge
            )
            val notification = RecordingAutoUpdateNotifier()

            val runner = ShizukuAutoUpdateRunner(
                storageBaseDir = tempDir,
                prefs = prefs,
                downloader = downloader,
                apkMirrorResolver = apkMirrorResolver,
                installer = installer,
                notification = notification,
                activityDumpProvider = { sub ->
                    when (sub) {
                        com.apkup.worker.AppInUseGuard.SUBCOMMAND_ACTIVITIES -> ""
                        com.apkup.worker.AppInUseGuard.SUBCOMMAND_RECENTS ->
                            "* Recent #0: Task{1 #1 type=standard A=10200:org.busy.app}\n  realActivity=org.busy.app/.MainActivity"
                        else -> null
                    }
                }
            )

            val updates = listOf(
                AppUpdate("Busy App", "org.busy.app", "5.0", "4.0", 50L, 40L, GitHubSource, Link.Url("https://releases.example.org/busy.apk"), id = 501),
                AppUpdate("Closed App", "org.closed.app", "6.0", "5.0", 60L, 50L, GitHubSource, Link.Url("https://releases.example.org/closed.apk"), id = 502)
            )

            val summary = runner.execute(updates)
            assertEquals(listOf("org.closed.app"), summary.updatedPackages)
            assertEquals(listOf("org.busy.app"), summary.deferredPackages)
            assertTrue(summary.manualRequiredPackages.isEmpty())
            assertEquals(listOf("org.closed.app"), installedOrder)

            // Deferred app keeps its pre-downloaded .ready APK for instant install once dismissed
            assertTrue(downloader.hasReadyCachedApk(tempDir, 501, 50L))
            // Installed app staging dir was cleaned up and pruned from snapshot
            assertFalse(downloader.hasReadyCachedApk(tempDir, 502, 60L))
            assertEquals(listOf("org.busy.app"), prefs.readCachedSnapshotSafe().updates.orEmpty().map { it.packageName })

            val followUp = ShizukuAutoUpdateWorker.decideFollowUpSchedule(
                summary = summary,
                continuationChunk = 0,
                deferredRetryAttempt = 0
            )
            assertEquals(
                ShizukuAutoUpdateWorker.FollowUpSchedule.DeferredRetry(
                    nextAttempt = 1,
                    delayMinutes = ShizukuAutoUpdateWorker.DEFERRED_RETRY_DELAY_MINUTES
                ),
                followUp
            )
        } finally {
            runCatching { tempDir.deleteRecursively() }
        }
    }

    @Test
    fun `runner reuses AppInUseGuard TTL snapshot across fast batch and refreshes after TTL expires`() = runBlocking {
        val tempDir = Files.createTempDirectory("apkup_auto_update_ttl_cache_test").toFile()
        try {
            val prefs = Prefs(InMemoryPrefsBackend()).apply {
                useShizukuInstaller.put(true)
                autoInstallUpdates.put(true)
                autoUpdateDeferMode.put(com.apkup.data.ui.AutoUpdateDeferMode.FOREGROUND_AND_RECENTS)
            }

            val okHttp = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("fake-apk".toResponseBody("application/vnd.android.package-archive".toMediaType()))
                        .build()
                }
                .build()
            val downloader = Downloader(okHttp, okHttp)
            val apkMirrorResolver = ApkMirrorResolver(client = okHttp, minDelayMs = 0L)

            // Part 1: Fast batch of 5 apps within a single 5s TTL window -> at most 2 dumpsys calls (instead of 2*5=10)
            var nowMs = 1_000L
            val queriedSubcommands = mutableListOf<String>()
            var activitiesDump = ""
            val recentsDump = "* Recent #0: Task{1 #1 type=standard A=10200:org.batch.busy}\n  realActivity=org.batch.busy/.MainActivity"

            val bridge = TestShizukuBridge(
                ready = true,
                installHandler = { pkg ->
                    // First 3 installs are fast (500ms each); 4th install takes 6s so TTL expires before the 5th app
                    if (pkg == "org.batch.slow") {
                        nowMs += com.apkup.worker.AppInUseGuard.DEFAULT_SNAPSHOT_TTL_MS + 1_000L
                        // User opens org.batch.newlyopened while org.batch.slow is installing
                        activitiesDump = "topResumedActivity=ActivityRecord{9 u0 org.batch.newlyopened/.MainActivity t9}"
                    } else {
                        nowMs += 500L
                    }
                    true
                }
            )
            val installer = SessionInstaller(
                context = null,
                installLog = InstallLog(),
                prefs = prefs,
                shizukuBridgeOverride = bridge
            )
            val notification = RecordingAutoUpdateNotifier()

            val runner = ShizukuAutoUpdateRunner(
                storageBaseDir = tempDir,
                prefs = prefs,
                downloader = downloader,
                apkMirrorResolver = apkMirrorResolver,
                installer = installer,
                notification = notification,
                clockMs = { nowMs },
                activityDumpProvider = { sub ->
                    queriedSubcommands += sub
                    when (sub) {
                        com.apkup.worker.AppInUseGuard.SUBCOMMAND_ACTIVITIES -> activitiesDump
                        com.apkup.worker.AppInUseGuard.SUBCOMMAND_RECENTS -> recentsDump
                        else -> null
                    }
                }
            )

            val updates = listOf(
                AppUpdate("Closed 1", "org.batch.one", "2.0", "1.0", 10L, 9L, GitHubSource, Link.Url("https://releases.example.org/b1.apk"), id = 701),
                AppUpdate("Busy Recent", "org.batch.busy", "2.0", "1.0", 20L, 19L, GitHubSource, Link.Url("https://releases.example.org/b2.apk"), id = 702),
                AppUpdate("Closed 2", "org.batch.two", "2.0", "1.0", 30L, 29L, GitHubSource, Link.Url("https://releases.example.org/b3.apk"), id = 703),
                AppUpdate("Slow Install", "org.batch.slow", "2.0", "1.0", 40L, 39L, GitHubSource, Link.Url("https://releases.example.org/b4.apk"), id = 704),
                AppUpdate("Newly Opened", "org.batch.newlyopened", "2.0", "1.0", 50L, 49L, GitHubSource, Link.Url("https://releases.example.org/b5.apk"), id = 705)
            )

            val summary = runner.execute(updates)
            assertEquals(listOf("org.batch.one", "org.batch.two", "org.batch.slow"), summary.updatedPackages)
            assertEquals(listOf("org.batch.busy", "org.batch.newlyopened"), summary.deferredPackages)
            assertTrue(summary.manualRequiredPackages.isEmpty())

            // Apps 1-4 shared 1 activities + 1 recents query within the first TTL window;
            // App 5 ran after the 6s install expired the TTL and refreshed activities (matching foreground, so recents was skipped).
            assertEquals(
                listOf(
                    com.apkup.worker.AppInUseGuard.SUBCOMMAND_ACTIVITIES,
                    com.apkup.worker.AppInUseGuard.SUBCOMMAND_RECENTS,
                    com.apkup.worker.AppInUseGuard.SUBCOMMAND_ACTIVITIES
                ),
                queriedSubcommands
            )
        } finally {
            runCatching { tempDir.deleteRecursively() }
        }
    }

    @Test
    fun `enqueueFollowUp builds continuation request with 15s delay, constraints, skip packages, and journal entry`() {
        val journal = AppJournal.registerShared(AppJournal())
        val summary = AutoUpdateExecutionSummary(
            updatedPackages = listOf("org.done"),
            manualRequiredPackages = listOf("org.manual"),
            shizukuWasReady = true,
            deferredPackages = listOf("org.deferred"),
            remainingPackagesForContinuation = listOf("org.next.one", "org.next.two")
        )
        val enqueued = mutableListOf<Triple<String, ExistingWorkPolicy, OneTimeWorkRequest>>()

        val schedule = ShizukuAutoUpdateWorker.enqueueFollowUp(
            summary = summary,
            wifiOnly = true,
            chargingOnly = true,
            continuationChunk = 1,
            deferredRetryAttempt = 2,
            forceImmediate = false,
            fromAutomation = true,
            skipPackages = setOf("org.prior.skip"),
            hadPriorDeferred = false,
            enqueueWork = { workName, policy, request ->
                enqueued += Triple(workName, policy, request)
            }
        )

        assertEquals(ShizukuAutoUpdateWorker.FollowUpSchedule.Continuation(nextChunk = 2), schedule)
        assertEquals(1, enqueued.size)
        val (workName, policy, request) = enqueued.single()
        assertEquals(ShizukuAutoUpdateWorker.WORK_NAME, workName)
        assertEquals(ExistingWorkPolicy.REPLACE, policy)
        assertEquals(
            ShizukuAutoUpdateWorker.CONTINUATION_DELAY_SECONDS * 1_000L,
            request.workSpec.initialDelay
        )
        assertEquals(NetworkType.UNMETERED, request.workSpec.constraints.requiredNetworkType)
        assertTrue(request.workSpec.constraints.requiresCharging())
        assertFalse(request.workSpec.constraints.requiresBatteryNotLow())

        val input = request.workSpec.input
        assertEquals(2, input.getInt(ShizukuAutoUpdateWorker.KEY_CONTINUATION_CHUNK, -1))
        assertEquals(2, input.getInt(ShizukuAutoUpdateWorker.KEY_DEFERRED_RETRY_ATTEMPT, -1))
        assertFalse(input.getBoolean(ShizukuAutoUpdateWorker.KEY_FORCE_IMMEDIATE, true))
        assertTrue(input.getBoolean(ShizukuAutoUpdateWorker.KEY_FROM_AUTOMATION, false))
        assertTrue(input.getBoolean(ShizukuAutoUpdateWorker.KEY_HAD_DEFERRED, false))
        assertEquals(
            setOf("org.prior.skip", "org.manual", "org.deferred"),
            input.getNullableStringArray(ShizukuAutoUpdateWorker.KEY_SKIP_PACKAGES)?.filterNotNull()?.toSet()
        )

        val entries = journal.entries()
        assertEquals(1, entries.size)
        assertTrue(entries.single().contains("| AutoUpdate |"))
        assertTrue(entries.single().contains("continuation chunk #2"))
        assertTrue(entries.single().contains("15s"))
        assertTrue(entries.single().contains("2 remaining"))

        // forceImmediate continuation omits background constraints
        val immediateRequest = ShizukuAutoUpdateWorker.buildFollowUpWorkRequest(
            followUp = ShizukuAutoUpdateWorker.FollowUpSchedule.Continuation(nextChunk = 1),
            summary = summary,
            wifiOnly = true,
            chargingOnly = true,
            forceImmediate = true
        )
        assertNotNull(immediateRequest)
        assertEquals(NetworkType.NOT_REQUIRED, immediateRequest!!.workSpec.constraints.requiredNetworkType)
        assertFalse(immediateRequest.workSpec.constraints.requiresCharging())
    }

    @Test
    fun `buildFollowUpWorkRequest includes pairipSkippedPackages in KEY_SKIP_PACKAGES for Continuation`() {
        val summary = AutoUpdateExecutionSummary(
            updatedPackages = listOf("org.done"),
            manualRequiredPackages = listOf("org.manual"),
            shizukuWasReady = true,
            deferredPackages = listOf("org.deferred"),
            remainingPackagesForContinuation = listOf("org.next.one"),
            pairipSkippedPackages = listOf("com.play.pairip.one", "com.play.pairip.two")
        )

        val request = ShizukuAutoUpdateWorker.buildFollowUpWorkRequest(
            followUp = ShizukuAutoUpdateWorker.FollowUpSchedule.Continuation(nextChunk = 2),
            summary = summary,
            wifiOnly = true,
            chargingOnly = false,
            skipPackages = setOf("org.prior.skip")
        )

        assertNotNull(request)
        assertEquals(
            setOf(
                "org.prior.skip",
                "org.manual",
                "org.deferred",
                "com.play.pairip.one",
                "com.play.pairip.two"
            ),
            request!!.workSpec.input
                .getNullableStringArray(ShizukuAutoUpdateWorker.KEY_SKIP_PACKAGES)
                ?.filterNotNull()
                ?.toSet()
        )
    }

    @Test
    fun `enqueueFollowUp builds deferred retry request with 10m delay, constraints, and journal entry`() {
        val journal = AppJournal.registerShared(AppJournal())
        val summary = AutoUpdateExecutionSummary(
            updatedPackages = listOf("org.done"),
            manualRequiredPackages = emptyList(),
            shizukuWasReady = true,
            deferredPackages = listOf("org.busy.one", "org.busy.two"),
            remainingPackagesForContinuation = emptyList()
        )
        val enqueued = mutableListOf<Triple<String, ExistingWorkPolicy, OneTimeWorkRequest>>()

        val schedule = ShizukuAutoUpdateWorker.enqueueFollowUp(
            summary = summary,
            wifiOnly = false,
            chargingOnly = false,
            continuationChunk = 2,
            deferredRetryAttempt = 0,
            enqueueWork = { workName, policy, request ->
                enqueued += Triple(workName, policy, request)
            }
        )

        assertEquals(
            ShizukuAutoUpdateWorker.FollowUpSchedule.DeferredRetry(
                nextAttempt = 1,
                delayMinutes = ShizukuAutoUpdateWorker.DEFERRED_RETRY_DELAY_MINUTES
            ),
            schedule
        )
        assertEquals(1, enqueued.size)
        val (workName, policy, request) = enqueued.single()
        assertEquals(ShizukuAutoUpdateWorker.WORK_NAME, workName)
        assertEquals(ExistingWorkPolicy.REPLACE, policy)
        assertEquals(
            ShizukuAutoUpdateWorker.DEFERRED_RETRY_DELAY_MINUTES * 60_000L,
            request.workSpec.initialDelay
        )
        assertEquals(NetworkType.CONNECTED, request.workSpec.constraints.requiredNetworkType)
        assertFalse(request.workSpec.constraints.requiresCharging())
        assertTrue(request.workSpec.constraints.requiresBatteryNotLow())

        val input = request.workSpec.input
        assertEquals(0, input.getInt(ShizukuAutoUpdateWorker.KEY_CONTINUATION_CHUNK, -1))
        assertEquals(1, input.getInt(ShizukuAutoUpdateWorker.KEY_DEFERRED_RETRY_ATTEMPT, -1))
        assertFalse(input.getBoolean(ShizukuAutoUpdateWorker.KEY_FORCE_IMMEDIATE, true))
        assertFalse(input.getBoolean(ShizukuAutoUpdateWorker.KEY_FROM_AUTOMATION, true))

        val entries = journal.entries()
        assertEquals(1, entries.size)
        assertTrue(entries.single().contains("| AutoUpdate |"))
        assertTrue(entries.single().contains("deferred retry #1"))
        assertTrue(entries.single().contains("10m"))
        assertTrue(entries.single().contains("2 deferred"))
    }

    @Test
    fun `enqueueFollowUp skips scheduling and journal logging for None and shizukuWasReady false`() {
        val journal = AppJournal.registerShared(AppJournal())
        val enqueued = mutableListOf<Triple<String, ExistingWorkPolicy, OneTimeWorkRequest>>()

        val noneSummary = AutoUpdateExecutionSummary(
            updatedPackages = listOf("org.done"),
            manualRequiredPackages = emptyList(),
            shizukuWasReady = true
        )
        assertNull(
            ShizukuAutoUpdateWorker.buildFollowUpWorkRequest(
                followUp = ShizukuAutoUpdateWorker.FollowUpSchedule.None,
                summary = noneSummary,
                wifiOnly = true,
                chargingOnly = false
            )
        )
        val noneSchedule = ShizukuAutoUpdateWorker.enqueueFollowUp(
            summary = noneSummary,
            wifiOnly = true,
            chargingOnly = false,
            enqueueWork = { workName, policy, request ->
                enqueued += Triple(workName, policy, request)
            }
        )
        assertEquals(ShizukuAutoUpdateWorker.FollowUpSchedule.None, noneSchedule)

        val notReadySummary = AutoUpdateExecutionSummary(
            updatedPackages = emptyList(),
            manualRequiredPackages = listOf("org.one"),
            shizukuWasReady = false,
            deferredPackages = listOf("org.deferred"),
            remainingPackagesForContinuation = listOf("org.remaining")
        )
        val notReadySchedule = ShizukuAutoUpdateWorker.enqueueFollowUp(
            summary = notReadySummary,
            wifiOnly = false,
            chargingOnly = false,
            enqueueWork = { workName, policy, request ->
                enqueued += Triple(workName, policy, request)
            }
        )
        assertEquals(ShizukuAutoUpdateWorker.FollowUpSchedule.None, notReadySchedule)
        assertTrue(enqueued.isEmpty())
        assertTrue(journal.entries().isEmpty())
    }

    @Test
    fun `UpdatesWorker scheduleAutoUpdateFollowUp delegates Continuation, DeferredRetry, None, and shizukuWasReady false`() {
        val journal = AppJournal.registerShared(AppJournal())
        val enqueued = mutableListOf<Triple<String, ExistingWorkPolicy, OneTimeWorkRequest>>()
        val recorder: (String, ExistingWorkPolicy, OneTimeWorkRequest) -> Unit = { name, policy, req ->
            enqueued += Triple(name, policy, req)
        }

        // 1. Continuation (15s) takes priority when both remaining and deferred are present
        val continuationSchedule = UpdatesWorker.scheduleAutoUpdateFollowUp(
            summary = AutoUpdateExecutionSummary(
                updatedPackages = listOf("org.one"),
                manualRequiredPackages = emptyList(),
                shizukuWasReady = true,
                deferredPackages = listOf("org.busy"),
                remainingPackagesForContinuation = listOf("org.rest")
            ),
            wifiOnly = true,
            chargingOnly = false,
            enqueueWork = recorder
        )
        assertEquals(ShizukuAutoUpdateWorker.FollowUpSchedule.Continuation(nextChunk = 1), continuationSchedule)
        assertEquals(1, enqueued.size)
        val contReq = enqueued[0].third
        assertEquals(ShizukuAutoUpdateWorker.WORK_NAME, enqueued[0].first)
        assertEquals(ExistingWorkPolicy.REPLACE, enqueued[0].second)
        assertEquals(15_000L, contReq.workSpec.initialDelay)
        assertEquals(1, contReq.workSpec.input.getInt(ShizukuAutoUpdateWorker.KEY_CONTINUATION_CHUNK, -1))
        assertEquals(0, contReq.workSpec.input.getInt(ShizukuAutoUpdateWorker.KEY_DEFERRED_RETRY_ATTEMPT, -1))
        assertTrue(contReq.workSpec.input.getBoolean(ShizukuAutoUpdateWorker.KEY_HAD_DEFERRED, false))
        assertEquals(NetworkType.UNMETERED, contReq.workSpec.constraints.requiredNetworkType)

        // 2. DeferredRetry (10m) when only deferredPackages are present
        val deferredSchedule = UpdatesWorker.scheduleAutoUpdateFollowUp(
            summary = AutoUpdateExecutionSummary(
                updatedPackages = emptyList(),
                manualRequiredPackages = emptyList(),
                shizukuWasReady = true,
                deferredPackages = listOf("org.busy")
            ),
            wifiOnly = false,
            chargingOnly = true,
            enqueueWork = recorder
        )
        assertEquals(
            ShizukuAutoUpdateWorker.FollowUpSchedule.DeferredRetry(
                nextAttempt = 1,
                delayMinutes = ShizukuAutoUpdateWorker.DEFERRED_RETRY_DELAY_MINUTES
            ),
            deferredSchedule
        )
        assertEquals(2, enqueued.size)
        val retryReq = enqueued[1].third
        assertEquals(ShizukuAutoUpdateWorker.WORK_NAME, enqueued[1].first)
        assertEquals(ExistingWorkPolicy.REPLACE, enqueued[1].second)
        assertEquals(10L * 60_000L, retryReq.workSpec.initialDelay)
        assertEquals(0, retryReq.workSpec.input.getInt(ShizukuAutoUpdateWorker.KEY_CONTINUATION_CHUNK, -1))
        assertEquals(1, retryReq.workSpec.input.getInt(ShizukuAutoUpdateWorker.KEY_DEFERRED_RETRY_ATTEMPT, -1))
        assertEquals(NetworkType.CONNECTED, retryReq.workSpec.constraints.requiredNetworkType)
        assertTrue(retryReq.workSpec.constraints.requiresCharging())

        // 3. None when nothing left to follow up
        val noneSchedule = UpdatesWorker.scheduleAutoUpdateFollowUp(
            summary = AutoUpdateExecutionSummary(
                updatedPackages = listOf("org.done"),
                manualRequiredPackages = emptyList(),
                shizukuWasReady = true
            ),
            wifiOnly = false,
            chargingOnly = false,
            enqueueWork = recorder
        )
        assertEquals(ShizukuAutoUpdateWorker.FollowUpSchedule.None, noneSchedule)
        assertEquals(2, enqueued.size)

        // 4. shizukuWasReady == false schedules nothing
        val notReadySchedule = UpdatesWorker.scheduleAutoUpdateFollowUp(
            summary = AutoUpdateExecutionSummary(
                updatedPackages = emptyList(),
                manualRequiredPackages = listOf("org.one"),
                shizukuWasReady = false
            ),
            wifiOnly = false,
            chargingOnly = false,
            enqueueWork = recorder
        )
        assertEquals(ShizukuAutoUpdateWorker.FollowUpSchedule.None, notReadySchedule)
        assertEquals(2, enqueued.size)
        assertEquals(2, journal.entries().size)
    }

    @Test
    fun `runner skips UNREADABLE_ARCHIVE without permanent lock while permanently locking MIN_SDK_TOO_HIGH and NO_MATCHING_ABI`() = runBlocking {
        val tempDir = Files.createTempDirectory("apkup_auto_update_compat_test").toFile()
        try {
            val prefs = Prefs(InMemoryPrefsBackend()).apply {
                useShizukuInstaller.put(true)
                autoInstallUpdates.put(true)
            }
            val okHttp = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("fake-apk".toResponseBody("application/vnd.android.package-archive".toMediaType()))
                        .build()
                }
                .build()
            val downloader = Downloader(okHttp, okHttp)
            val apkMirrorResolver = ApkMirrorResolver(client = okHttp, minDelayMs = 0L)
            val installedPackages = mutableListOf<String>()
            val bridge = TestShizukuBridge(
                ready = true,
                installHandler = { pkg ->
                    installedPackages += pkg
                    true
                }
            )
            val installer = SessionInstaller(
                context = null,
                installLog = InstallLog(),
                prefs = prefs,
                shizukuBridgeOverride = bridge
            )
            val notification = RecordingAutoUpdateNotifier()

            val unreadableUpdate = AppUpdate(
                "Unreadable App", "org.compat.unreadable", "2.0", "1.0", 20L, 10L,
                GitHubSource, Link.Url("https://releases.example.org/unreadable.apk"), id = 601
            )
            val minSdkUpdate = AppUpdate(
                "MinSdk App", "org.compat.minsdk", "2.0", "1.0", 21L, 10L,
                GitHubSource, Link.Url("https://releases.example.org/minsdk.apk"), id = 602
            )
            val abiUpdate = AppUpdate(
                "Abi App", "org.compat.abi", "2.0", "1.0", 22L, 10L,
                GitHubSource, Link.Url("https://releases.example.org/abi.apk"), id = 603
            )

            var unreadableShouldPass = false
            val runner = ShizukuAutoUpdateRunner(
                storageBaseDir = tempDir,
                prefs = prefs,
                downloader = downloader,
                apkMirrorResolver = apkMirrorResolver,
                installer = installer,
                notification = notification,
                compatibilityCheckerOverride = { target ->
                    val path = target.absolutePath
                    when {
                        path.contains("download_staging_601") -> if (unreadableShouldPass) {
                            com.apkup.util.ApkCompatibilityResult(isCompatible = true)
                        } else {
                            com.apkup.util.ApkCompatibilityResult(
                                isCompatible = false,
                                failureReason = com.apkup.util.ApkCompatibilityResult.FailureReason.UNREADABLE_ARCHIVE
                            )
                        }
                        path.contains("download_staging_602") -> com.apkup.util.ApkCompatibilityResult(
                            isCompatible = false,
                            failureReason = com.apkup.util.ApkCompatibilityResult.FailureReason.MIN_SDK_TOO_HIGH,
                            requiredMinSdk = 36
                        )
                        else -> com.apkup.util.ApkCompatibilityResult(
                            isCompatible = false,
                            failureReason = com.apkup.util.ApkCompatibilityResult.FailureReason.NO_MATCHING_ABI,
                            apkAbis = setOf("x86_64")
                        )
                    }
                }
            )

            val firstSummary = runner.execute(listOf(unreadableUpdate, minSdkUpdate, abiUpdate))
            assertTrue(firstSummary.updatedPackages.isEmpty())
            assertTrue(firstSummary.manualRequiredPackages.isEmpty())
            assertTrue(installedPackages.isEmpty())

            // Staging directories were deleted for all failed compatibility checks
            assertFalse(downloader.hasReadyCachedApk(tempDir, 601, 20L))
            assertFalse(downloader.hasReadyCachedApk(tempDir, 602, 21L))
            assertFalse(downloader.hasReadyCachedApk(tempDir, 603, 22L))

            // Only MIN_SDK_TOO_HIGH and NO_MATCHING_ABI are permanently locked; UNREADABLE_ARCHIVE is not
            assertFalse(prefs.isVersionMarkedIncompatible("org.compat.unreadable", 20L))
            assertTrue(prefs.isVersionMarkedIncompatible("org.compat.minsdk", 21L))
            assertTrue(prefs.isVersionMarkedIncompatible("org.compat.abi", 22L))

            // On a subsequent run, UNREADABLE_ARCHIVE is retried and succeeds once the archive is readable,
            // while permanently locked versions remain skipped
            unreadableShouldPass = true
            val secondSummary = runner.execute(listOf(unreadableUpdate, minSdkUpdate, abiUpdate))
            assertEquals(listOf("org.compat.unreadable"), secondSummary.updatedPackages)
            assertEquals(listOf("org.compat.unreadable"), installedPackages)
        } finally {
            runCatching { tempDir.deleteRecursively() }
        }
    }

    private class RecordingAutoUpdateNotifier : AutoUpdateNotifier {
        var lastStandardUpdateCount: Int? = null
        var lastSummaryUpdated: List<String>? = null
        var lastSummaryManual: List<String>? = null
        var lastSummaryManualPackages: List<String>? = null
        var lastAbortedReason: AutoUpdateAbortReason? = null

        override fun showUpdateNotification(num: Int) {
            lastStandardUpdateCount = num
        }

        override fun showAutoUpdateSummaryNotification(
            updatedAppNames: List<String>,
            manualRequiredAppNames: List<String>
        ) {
            lastSummaryUpdated = updatedAppNames
            lastSummaryManual = manualRequiredAppNames
        }

        override fun showAutoUpdateSummaryNotification(
            updatedAppNames: List<String>,
            manualRequiredAppNames: List<String>,
            manualRequiredPackageNames: List<String>
        ) {
            lastSummaryUpdated = updatedAppNames
            lastSummaryManual = manualRequiredAppNames
            lastSummaryManualPackages = manualRequiredPackageNames
        }

        override fun showAutoUpdateAbortedNotification(reason: AutoUpdateAbortReason) {
            lastAbortedReason = reason
        }
    }

    private class TestShizukuBridge(
        private val ready: Boolean,
        private val installHandler: (String) -> Boolean = { true }
    ) : ShizukuBridge {
        override fun isPackageInstalled(): Boolean = ready
        override fun pingBinder(): Boolean = ready
        override fun isPermissionGranted(): Boolean = ready
        override fun requestPermission(requestCode: Int) = Unit
        override fun observeEvents(onPermissionResult: (Boolean) -> Unit, onBinderChanged: () -> Unit): () -> Unit = {}
        override suspend fun awaitPermissionResult(timeoutMs: Long): Boolean = ready
        override fun executeShizukuInstall(
            id: Int,
            packageName: String,
            parts: List<InstallPart>,
            allowDowngrade: Boolean
        ): Boolean {
            parts.forEach { part -> part.openStream()?.use { it.readBytes() } }
            return installHandler(packageName)
        }
    }
}
