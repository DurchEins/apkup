package com.apkup

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Resources
import android.provider.Settings
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import com.apkup.data.selfupdate.SelfUpdateInfo
import com.apkup.data.selfupdate.SelfUpdateState
import com.apkup.data.snack.SnackVisualType
import com.apkup.data.snack.TextSnack
import com.apkup.data.ui.AppInstallStatus
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.Link
import com.apkup.data.ui.resolveInstallFailureReason
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.ApkMirrorRepository
import com.apkup.repository.ApkMirrorResolver
import com.apkup.repository.AppsRepository
import com.apkup.repository.GitHubRepository
import com.apkup.repository.GitLabRepository
import com.apkup.repository.IzzyOnDroidRepository
import com.apkup.repository.PlayRepository
import com.apkup.repository.RepoMappingManager
import com.apkup.repository.UpdatesRepository
import com.apkup.service.ApkMirrorService
import com.apkup.util.ApkIntegrityVerifier
import com.apkup.util.AppJournal
import com.apkup.util.AutoUpdateAbortReason
import com.apkup.util.AutoUpdateNotifier
import com.apkup.util.Badger
import com.apkup.util.DownloadNotificationManager
import com.apkup.util.DownloadStorageManager
import com.apkup.util.Downloader
import com.apkup.util.InstallLog
import com.apkup.util.InstallPart
import com.apkup.util.PrivilegedPmErrorParser
import com.apkup.util.RootCommandOutput
import com.apkup.util.RootInstaller
import com.apkup.util.RootShellExecutor
import com.apkup.util.SessionInstaller
import com.apkup.util.ShizukuBridge
import com.apkup.util.ShizukuPmFailureException
import com.apkup.util.SnackBar
import com.apkup.util.Stringer
import com.apkup.util.play.PlayHttpClient
import com.apkup.viewmodel.MainViewModel
import com.apkup.viewmodel.SettingsViewModel
import com.apkup.viewmodel.UpdatesViewModel
import com.apkup.worker.DownloadCoordinator
import com.apkup.worker.DownloadWorkerIssue
import com.apkup.worker.DownloadWorkerIssueType
import com.apkup.worker.ShizukuAutoUpdateRunner
import com.google.gson.Gson
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.Cache
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
class Wave5InstallerHardeningTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val viewModelsToClear = mutableListOf<ViewModel>()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        runBlocking {
            viewModelsToClear.forEach { it.viewModelScope.coroutineContext[Job]?.cancelAndJoin() }
        }
        viewModelsToClear.clear()
        Dispatchers.resetMain()
    }

    // -------------------------------------------------------------------------
    // 1. RootInstaller probe timeout, TTL cache, and SettingsViewModel invalidation
    // -------------------------------------------------------------------------

    @Test
    fun `RootInstaller caches positive probe within TTL, never caches negative results, and invalidates explicitly`() {
        var nowMs = 1_000L
        var probeCount = 0
        var lastProbeTimeout = -1L
        var rootGranted = false

        val executor = object : RootShellExecutor {
            override fun runCommand(command: String): RootCommandOutput =
                error("isRootAvailable must use runProbeCommand with bounded timeout")

            override fun pipeToCommand(command: String, input: InputStream): RootCommandOutput =
                RootCommandOutput(0, "Success")

            override fun runProbeCommand(command: String, timeoutSeconds: Long): RootCommandOutput {
                probeCount++
                lastProbeTimeout = timeoutSeconds
                return if (rootGranted) RootCommandOutput(0, "uid=0(root)") else RootCommandOutput(1, "denied")
            }
        }

        val rootInstaller = RootInstaller(
            shellExecutor = executor,
            rootCacheTtlMs = 10_000L,
            probeTimeoutSeconds = 4L,
            clockMs = { nowMs }
        )

        // Negative result is not cached: subsequent probe re-runs immediately
        assertFalse(rootInstaller.isRootAvailable())
        assertEquals(1, probeCount)
        assertTrue(lastProbeTimeout in 1L..5L)

        rootGranted = true
        nowMs += 1_000L
        assertTrue(rootInstaller.isRootAvailable())
        assertEquals(2, probeCount)

        // Positive result IS cached within TTL
        rootGranted = false
        nowMs += 5_000L
        assertTrue(rootInstaller.isRootAvailable())
        assertEquals(2, probeCount)

        // Explicit invalidation forces a fresh probe
        rootInstaller.invalidateRootAvailabilityCache()
        assertFalse(rootInstaller.isRootAvailable())
        assertEquals(3, probeCount)

        // Positive cache expires after TTL
        rootGranted = true
        assertTrue(rootInstaller.isRootAvailable())
        assertEquals(4, probeCount)
        rootGranted = false
        nowMs += 15_000L
        assertFalse(rootInstaller.isRootAvailable())
        assertEquals(5, probeCount)
    }

    @Test
    fun `SettingsViewModel refreshRootStatus invalidates RootInstaller cache and updates state`() = runBlocking {
        var nowMs = 10_000L
        var suGranted = false
        val executor = object : RootShellExecutor {
            override fun runCommand(command: String): RootCommandOutput = RootCommandOutput(1, "denied")
            override fun pipeToCommand(command: String, input: InputStream): RootCommandOutput = RootCommandOutput(1, "denied")
            override fun runProbeCommand(command: String, timeoutSeconds: Long): RootCommandOutput =
                if (suGranted) RootCommandOutput(0, "uid=0(root)") else RootCommandOutput(1, "denied")
        }
        val prefs = Prefs(InMemoryPrefsBackend())
        val rootInstaller = RootInstaller(
            shellExecutor = executor,
            rootCacheTtlMs = 60_000L,
            clockMs = { nowMs }
        )
        val sessionInstaller = SessionInstaller(
            context = null,
            installLog = InstallLog(),
            prefs = prefs,
            rootInstallerOverride = rootInstaller
        )
        val vm = SettingsViewModel(prefs = prefs, sessionInstaller = sessionInstaller).also { viewModelsToClear += it }

        // Populate cache with false
        assertFalse(sessionInstaller.testRootAvailability())

        // User grants root in Magisk and taps re-check within TTL
        suGranted = true
        vm.refreshRootStatus()
        withTimeout(3_000L) {
            vm.rootAvailable().first { it == true }
        }
        assertEquals(true, vm.rootAvailable().value)
    }

    @Test
    fun `SettingsViewModel init and refreshShizukuStatus preserve useShizukuInstaller when Shizuku is not ready`() {
        var binderRunning = false
        var permissionGranted = false
        val bridge = object : ShizukuBridge {
            override fun isPackageInstalled() = true
            override fun pingBinder() = binderRunning
            override fun isPermissionGranted() = permissionGranted
            override fun requestPermission(requestCode: Int) = Unit
            override fun observeEvents(onPermissionResult: (Boolean) -> Unit, onBinderChanged: () -> Unit): () -> Unit = {}
            override suspend fun awaitPermissionResult(timeoutMs: Long) = permissionGranted
            override fun executeShizukuInstall(
                id: Int,
                packageName: String,
                parts: List<InstallPart>,
                allowDowngrade: Boolean
            ): Boolean = true
        }
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(true)
        }
        val sessionInstaller = SessionInstaller(
            context = null,
            installLog = InstallLog(),
            prefs = prefs,
            shizukuBridgeOverride = bridge
        )

        // App start (init) after reboot while Shizuku binder is stopped
        val vm = SettingsViewModel(prefs = prefs, sessionInstaller = sessionInstaller).also { viewModelsToClear += it }
        assertTrue(prefs.useShizukuInstaller.get())
        assertTrue(vm.shizukuEnabled().value)
        assertFalse(vm.shizukuSetupStatus().value.isReady)

        // Shizuku starts, then stops again; refreshShizukuStatus must keep preference enabled
        binderRunning = true
        permissionGranted = true
        vm.refreshShizukuStatus()
        assertTrue(vm.shizukuSetupStatus().value.isReady)
        assertTrue(prefs.useShizukuInstaller.get())
        assertTrue(vm.shizukuEnabled().value)

        binderRunning = false
        vm.refreshShizukuStatus()
        assertFalse(vm.shizukuSetupStatus().value.isReady)
        assertFalse(vm.shizukuSetupStatus().value.isBinderRunning)
        assertTrue(prefs.useShizukuInstaller.get())
        assertTrue(vm.shizukuEnabled().value)
    }

    @Test
    fun `SettingsViewModel refreshRootStatus preserves useRootInstaller when root probe returns false`() = runBlocking {
        val executor = object : RootShellExecutor {
            override fun runCommand(command: String): RootCommandOutput = RootCommandOutput(1, "denied")
            override fun pipeToCommand(command: String, input: InputStream): RootCommandOutput = RootCommandOutput(1, "denied")
            override fun runProbeCommand(command: String, timeoutSeconds: Long): RootCommandOutput = RootCommandOutput(1, "timeout")
        }
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useRootInstaller.put(true)
        }
        val rootInstaller = RootInstaller(shellExecutor = executor)
        val sessionInstaller = SessionInstaller(
            context = null,
            installLog = InstallLog(),
            prefs = prefs,
            rootInstallerOverride = rootInstaller
        )
        val vm = SettingsViewModel(prefs = prefs, sessionInstaller = sessionInstaller).also { viewModelsToClear += it }

        vm.refreshRootStatus()
        withTimeout(3_000L) {
            vm.rootAvailable().first { it == false }
        }

        assertEquals(false, vm.rootAvailable().value)
        assertTrue(prefs.useRootInstaller.get())
        assertTrue(vm.rootEnabled().value)
    }

    @Test
    fun `SettingsViewModel setUseShizukuInstaller false disables preference when Shizuku is stopped without opening setup sheet`() {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(true)
        }
        val sessionInstaller = SessionInstaller(
            context = null,
            installLog = InstallLog(),
            prefs = prefs,
            shizukuBridgeOverride = FakeShizukuBridge(binderRunning = false, permissionGranted = false)
        )
        val vm = SettingsViewModel(prefs = prefs, sessionInstaller = sessionInstaller).also { viewModelsToClear += it }
        assertTrue(prefs.useShizukuInstaller.get())
        assertTrue(vm.shizukuEnabled().value)

        vm.setUseShizukuInstaller(false)

        assertFalse(prefs.useShizukuInstaller.get())
        assertFalse(vm.shizukuEnabled().value)
        assertFalse(vm.showShizukuSetupSheet().value)
    }

    // -------------------------------------------------------------------------
    // 2. PrivilegedPmErrorParser, ShizukuPmFailureException, and Root fallback
    // -------------------------------------------------------------------------

    @Test
    fun `PrivilegedPmErrorParser classifies downgrade, storage, compat, signature, and ignores binder noise`() {
        assertEquals(
            InstallFailureReason.VERSION_DOWNGRADE,
            PrivilegedPmErrorParser.parse("Failure [INSTALL_FAILED_VERSION_DOWNGRADE]")?.reason
        )
        assertEquals(
            InstallFailureReason.STORAGE_FULL,
            PrivilegedPmErrorParser.parse("Failure [INSTALL_FAILED_INSUFFICIENT_STORAGE]")?.reason
        )
        assertEquals(
            InstallFailureReason.COMPATIBILITY_ERROR,
            PrivilegedPmErrorParser.parse("Failure [INSTALL_FAILED_NO_MATCHING_ABIS: Failed to extract native libraries]")?.reason
        )
        assertEquals(
            InstallFailureReason.COMPATIBILITY_ERROR,
            PrivilegedPmErrorParser.parse("Failure [INSTALL_FAILED_OLDER_SDK]")?.reason
        )
        assertEquals(
            InstallFailureReason.SIGNATURE_MISMATCH,
            PrivilegedPmErrorParser.parse("Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE]")?.reason
        )
        assertEquals(
            InstallFailureReason.LOW_TARGET_SDK_BLOCKED,
            PrivilegedPmErrorParser.parse("Failure [INSTALL_FAILED_DEPRECATED_SDK_VERSION]")?.reason
        )
        assertEquals(
            InstallFailureReason.INTEGRITY_INVALID_ARCHIVE,
            PrivilegedPmErrorParser.parse("Failure [INSTALL_PARSE_FAILED_NO_CERTIFICATES]")?.reason
        )
        assertEquals(
            InstallFailureReason.PACKAGE_CONFLICT,
            PrivilegedPmErrorParser.parse("Failure [INSTALL_FAILED_CONFLICTING_PROVIDER: Provider already exists in com.other.app]")?.reason
        )
        assertEquals(
            InstallFailureReason.PACKAGE_CONFLICT,
            PrivilegedPmErrorParser.parse("Failure [INSTALL_FAILED_DUPLICATE_PERMISSION: Permission already owned by com.other.app]")?.reason
        )
        assertEquals(
            InstallFailureReason.PACKAGE_CONFLICT,
            PrivilegedPmErrorParser.parse("Failure [INSTALL_FAILED_DUPLICATE_PACKAGE]")?.reason
        )
        assertEquals(
            InstallFailureReason.PACKAGE_CONFLICT,
            PrivilegedPmErrorParser.parse("Failure [INSTALL_FAILED_ALREADY_EXISTS]")?.reason
        )
        assertNull(PrivilegedPmErrorParser.parse("Simulated binder death during pm install-write"))

        assertEquals(
            InstallFailureReason.VERSION_DOWNGRADE,
            resolveInstallFailureReason(status = null, message = "INSTALL_FAILED_VERSION_DOWNGRADE")
        )
        assertEquals(
            InstallFailureReason.COMPATIBILITY_ERROR,
            resolveInstallFailureReason(status = null, message = "INSTALL_FAILED_NO_MATCHING_ABIS")
        )
    }

    @Test
    fun `RootInstaller classifies INSTALL_FAILED_VERSION_DOWNGRADE as VERSION_DOWNGRADE not SIGNATURE_MISMATCH`() {
        assertFalse(RootInstaller.isSignatureMismatchMessage("Failure [INSTALL_FAILED_VERSION_DOWNGRADE]"))
        val executor = object : RootShellExecutor {
            override fun runCommand(command: String): RootCommandOutput = when {
                command.startsWith("pm install-create") -> RootCommandOutput(0, "Success: created install session [91]")
                command == "pm install-commit 91" -> RootCommandOutput(1, "Failure [INSTALL_FAILED_VERSION_DOWNGRADE]")
                command == "pm install-abandon 91" -> RootCommandOutput(0, "Success")
                else -> RootCommandOutput(1, "Unexpected")
            }

            override fun pipeToCommand(command: String, input: InputStream): RootCommandOutput =
                RootCommandOutput(0, "Success")
        }
        val installer = RootInstaller(executor)
        val result = installer.executeRootInstall(
            packageName = "com.example.downgrade",
            parts = listOf(InstallPart("base.apk", 4L) { ByteArrayInputStream("BASE".toByteArray()) })
        )
        assertFalse(result.success)
        assertEquals(InstallFailureReason.VERSION_DOWNGRADE, result.failureReason)
    }

    @Test
    fun `SessionInstaller does not fall back to PackageInstaller on ShizukuPmFailureException and emits root fallback snack`() = runBlocking {
        // Case A: ShizukuPmFailureException (terminal pm error) -> NO fallback
        run {
            val prefs = Prefs(InMemoryPrefsBackend()).apply { useShizukuInstaller.put(true) }
            val installLog = InstallLog()
            var fallbackCalled = false
            val notices = mutableListOf<Int>()
            val bridge = object : ShizukuBridge {
                override fun isPackageInstalled() = true
                override fun pingBinder() = true
                override fun isPermissionGranted() = true
                override fun requestPermission(requestCode: Int) = Unit
                override fun observeEvents(onPermissionResult: (Boolean) -> Unit, onBinderChanged: () -> Unit): () -> Unit = {}
                override suspend fun awaitPermissionResult(timeoutMs: Long) = true
                override fun executeShizukuInstall(id: Int, packageName: String, parts: List<InstallPart>, allowDowngrade: Boolean): Boolean {
                    throw ShizukuPmFailureException(
                        reason = InstallFailureReason.VERSION_DOWNGRADE,
                        message = "Failure [INSTALL_FAILED_VERSION_DOWNGRADE]"
                    )
                }
            }
            val emitted = async(start = CoroutineStart.UNDISPATCHED) {
                installLog.status().first()
            }
            val installer = SessionInstaller(
                context = null,
                installLog = installLog,
                prefs = prefs,
                shizukuBridgeOverride = bridge,
                packageInstallerFallbackOverride = { _, _, _ -> fallbackCalled = true; true },
                onFallbackNotice = { notices += it }
            )

            val ok = installer.installParts(11, "com.example.pmfail", listOf(InstallPart("base.apk", 3L) { ByteArrayInputStream("APK".toByteArray()) }))
            assertFalse(ok)
            assertFalse(fallbackCalled)
            assertTrue(notices.isEmpty())
            val status = emitted.await()
            assertEquals(InstallFailureReason.VERSION_DOWNGRADE, status.failureReason)
        }

        // Case B: Shizuku generic IOException -> DOES fall back to PackageInstaller
        run {
            val prefs = Prefs(InMemoryPrefsBackend()).apply { useShizukuInstaller.put(true) }
            val notices = mutableListOf<Int>()
            var fallbackCalled = false
            val bridge = object : ShizukuBridge {
                override fun isPackageInstalled() = true
                override fun pingBinder() = true
                override fun isPermissionGranted() = true
                override fun requestPermission(requestCode: Int) = Unit
                override fun observeEvents(onPermissionResult: (Boolean) -> Unit, onBinderChanged: () -> Unit): () -> Unit = {}
                override suspend fun awaitPermissionResult(timeoutMs: Long) = true
                override fun executeShizukuInstall(id: Int, packageName: String, parts: List<InstallPart>, allowDowngrade: Boolean): Boolean {
                    throw IOException("Shizuku binder disconnected")
                }
            }
            val installer = SessionInstaller(
                context = null,
                installLog = InstallLog(),
                prefs = prefs,
                shizukuBridgeOverride = bridge,
                packageInstallerFallbackOverride = { _, _, _ -> fallbackCalled = true; true },
                onFallbackNotice = { notices += it }
            )
            assertTrue(installer.installParts(12, "com.example.binder", listOf(InstallPart("base.apk", 3L) { ByteArrayInputStream("APK".toByteArray()) })))
            assertTrue(fallbackCalled)
            assertEquals(listOf(R.string.shizuku_fallback_not_running), notices)
        }

        // Case C: Root enabled but su unavailable -> emits root fallback notice before PackageInstaller fallback
        run {
            val prefs = Prefs(InMemoryPrefsBackend()).apply { useRootInstaller.put(true) }
            val notices = mutableListOf<Int>()
            var fallbackCalled = false
            val deniedRoot = RootInstaller(object : RootShellExecutor {
                override fun runCommand(command: String) = RootCommandOutput(1, "su denied")
                override fun pipeToCommand(command: String, input: InputStream) = RootCommandOutput(1, "su denied")
                override fun runProbeCommand(command: String, timeoutSeconds: Long) = RootCommandOutput(1, "su denied")
            })
            val installer = SessionInstaller(
                context = null,
                installLog = InstallLog(),
                prefs = prefs,
                packageInstallerFallbackOverride = { _, _, _ -> fallbackCalled = true; true },
                onFallbackNotice = { notices += it },
                rootInstallerOverride = deniedRoot
            )
            assertTrue(installer.installParts(13, "com.example.noroot", listOf(InstallPart("base.apk", 3L) { ByteArrayInputStream("APK".toByteArray()) })))
            assertTrue(fallbackCalled)
            assertEquals(listOf(R.string.root_fallback_unavailable), notices)
        }
    }

    // -------------------------------------------------------------------------
    // 3. DownloadCoordinator worker errors, cancellation, drainActiveQueue, Manifest
    // -------------------------------------------------------------------------

    @Test
    fun `DownloadCoordinator logs enqueue failure to AppJournal, emits workerIssueEvents, and moves tasks on cancellation`() = runBlocking {
        val journal = AppJournal(journalFile = null)
        AppJournal.registerShared(journal)

        val baseDir = tempFolder.newFolder("w5_coord_base")
        val cacheDir = tempFolder.newFolder("w5_coord_cache")
        val fakeContext = createFakeContext(baseDir, cacheDir)
        val okHttp = OkHttpClient.Builder().build()
        val prefs = Prefs(InMemoryPrefsBackend())
        val installLog = InstallLog()

        // 1. Enqueue failure surfaces via AppJournal + workerIssueEvents + failedBatchUpdatesFlow
        val failingCoord = DownloadCoordinator(
            context = fakeContext,
            downloader = Downloader(okHttp, okHttp),
            installer = SessionInstaller(context = null, installLog = installLog, prefs = prefs),
            installLog = installLog,
            snackBar = SnackBar(),
            stringer = Stringer(fakeContext),
            prefs = prefs,
            apkMirrorResolver = ApkMirrorResolver(client = okHttp, minDelayMs = 0L),
            repoMappingManager = RepoMappingManager(context = null, prefs = prefs, gson = Gson()),
            notificationManager = DownloadNotificationManager(fakeContext),
            workSchedulerOverride = { _, _ -> throw IllegalStateException("Simulated WorkManager failure") }
        )

        val issueDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(3_000L) { failingCoord.workerIssueEvents.first() }
        }
        val sampleUpdate = AppUpdate(
            id = 401,
            name = "Worker Test App",
            packageName = "com.example.workertest",
            version = "2.0.0",
            oldVersion = "1.0.0",
            versionCode = 20L,
            oldVersionCode = 10L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/app/releases/download/v2.0.0/app.apk")
        )
        failingCoord.enqueue(sampleUpdate)

        val issue: DownloadWorkerIssue = issueDeferred.await()
        assertEquals(DownloadWorkerIssueType.WORKER_ENQUEUE_FAILED, issue.type)
        assertTrue(journal.entries().any { it.contains("DownloadWorker") && it.contains("Simulated WorkManager failure") })
        assertEquals(listOf("com.example.workertest"), failingCoord.failedBatchUpdatesFlow.value.map { it.packageName })
        assertTrue(failingCoord.activeTasksFlow.value.isEmpty())

        // 2. Worker cancellation moves incomplete tasks to failedBatchUpdatesFlow and preserves .ready cache
        val staging402 = DownloadStorageManager.getStagingDir(fakeContext, 402).apply { mkdirs() }
        File(staging402, "base.apk").writeBytes("cached-apk".toByteArray())
        Downloader.markStagingReady(staging402, 30L)
        val unready403 = DownloadStorageManager.getStagingDir(fakeContext, 403).apply { mkdirs() }
        File(unready403, "base.apk.part").writeBytes("partial".toByteArray())

        val cancelCoord = DownloadCoordinator(
            context = fakeContext,
            downloader = Downloader(okHttp, okHttp),
            installer = SessionInstaller(context = null, installLog = installLog, prefs = prefs),
            installLog = installLog,
            snackBar = SnackBar(),
            stringer = Stringer(fakeContext),
            prefs = prefs,
            apkMirrorResolver = ApkMirrorResolver(client = okHttp, minDelayMs = 0L),
            repoMappingManager = RepoMappingManager(context = null, prefs = prefs, gson = Gson()),
            notificationManager = DownloadNotificationManager(fakeContext),
            workSchedulerOverride = { _, _ -> /* Worker does not auto-drain yet */ }
        )
        cancelCoord.enqueueBatch(
            listOf(
                sampleUpdate.copy(id = 402, packageName = "com.example.cached", versionCode = 30L),
                sampleUpdate.copy(id = 403, packageName = "com.example.partial", versionCode = 40L)
            )
        )
        assertEquals(2, cancelCoord.activeTasksFlow.value.size)

        val cancelIssueDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(3_000L) { cancelCoord.workerIssueEvents.first() }
        }
        cancelCoord.onWorkerCancelled()
        val cancelIssue = cancelIssueDeferred.await()
        assertEquals(DownloadWorkerIssueType.WORKER_INTERRUPTED, cancelIssue.type)
        assertEquals(
            setOf("com.example.cached", "com.example.partial"),
            cancelCoord.failedBatchUpdatesFlow.value.map { it.packageName }.toSet()
        )
        assertTrue(cancelCoord.activeTasksFlow.value.isEmpty())
        com.apkup.testutil.awaitCondition(3_000L) { !unready403.exists() }
        assertTrue("Verified .ready staging dir must be kept on worker cancel", staging402.exists())
        assertFalse("Unready partial staging dir must be cleaned up", unready403.exists())
    }

    @Test
    fun `DownloadCoordinator ensureWorkerScheduled configures APPEND_OR_REPLACE and NetworkType NOT_REQUIRED`() {
        val baseDir = tempFolder.newFolder("w5_sched_base")
        val cacheDir = tempFolder.newFolder("w5_sched_cache")
        val fakeContext = createFakeContext(baseDir, cacheDir)
        val okHttp = OkHttpClient.Builder().build()
        val prefs = Prefs(InMemoryPrefsBackend())
        val installLog = InstallLog()

        val scheduledCalls = mutableListOf<Pair<ExistingWorkPolicy, OneTimeWorkRequest>>()
        val coordinator = DownloadCoordinator(
            context = fakeContext,
            downloader = Downloader(okHttp, okHttp),
            installer = SessionInstaller(context = null, installLog = installLog, prefs = prefs),
            installLog = installLog,
            snackBar = SnackBar(),
            stringer = Stringer(fakeContext),
            prefs = prefs,
            apkMirrorResolver = ApkMirrorResolver(client = okHttp, minDelayMs = 0L),
            repoMappingManager = RepoMappingManager(context = null, prefs = prefs, gson = Gson()),
            notificationManager = DownloadNotificationManager(fakeContext),
            workSchedulerOverride = { policy, request ->
                scheduledCalls += policy to request
            }
        )

        val update = AppUpdate(
            id = 410,
            name = "Policy Test App",
            packageName = "com.example.policy",
            version = "2.0.0",
            oldVersion = "1.0.0",
            versionCode = 20L,
            oldVersionCode = 10L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/policy/releases/download/v2.0.0/app.apk")
        )
        coordinator.enqueue(update)

        assertEquals(1, scheduledCalls.size)
        val (policy, request) = scheduledCalls.single()
        assertEquals(ExistingWorkPolicy.APPEND_OR_REPLACE, policy)
        assertEquals(NetworkType.NOT_REQUIRED, request.workSpec.constraints.requiredNetworkType)

        coordinator.ensureWorkerScheduled(replaceExisting = true)
        assertEquals(2, scheduledCalls.size)
        assertEquals(ExistingWorkPolicy.REPLACE, scheduledCalls[1].first)
        assertEquals(NetworkType.NOT_REQUIRED, scheduledCalls[1].second.workSpec.constraints.requiredNetworkType)
    }

    @Test
    fun `DownloadCoordinator atomic drainActiveQueue handoff never leaves concurrently enqueued follow-up update stuck`() = runBlocking {
        val baseDir = tempFolder.newFolder("w5_race_base")
        val cacheDir = tempFolder.newFolder("w5_race_cache")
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
        val prefs = Prefs(InMemoryPrefsBackend())
        val installLog = InstallLog()
        val installedIds = CopyOnWriteArrayList<Int>()
        val installer = SessionInstaller(
            context = null,
            installLog = installLog,
            prefs = prefs,
            packageInstallerFallbackOverride = { id, _, _ ->
                installedIds += id
                installLog.emitStatus(AppInstallStatus(success = true, id = id, snack = false))
                true
            }
        )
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
            isNetworkAvailableOverride = { true },
            compatibilityCheckerOverride = { target ->
                com.apkup.util.ApkCompatibilityChecker.checkStagedTarget(
                    target = target,
                    deviceSdkInt = 35,
                    deviceSupportedAbis = listOf("arm64-v8a"),
                    readSdkMetadata = { com.apkup.util.ApkSdkMetadata(minSdkVersion = 24, targetSdkVersion = 35) }
                )
            }
        )

        assertTrue(
            "DownloadCoordinator must subscribe to InstallLog synchronously before enqueue",
            installLog.statusSubscriberCount() > 0
        )

        val iterations = 15
        val expectedIds = mutableSetOf<Int>()
        for (i in 0 until iterations) {
            val firstId = 4200 + i * 2
            val followUpId = firstId + 1
            expectedIds += firstId
            expectedIds += followUpId

            val firstUpdate = AppUpdate(
                id = firstId,
                name = "First $i",
                packageName = "com.example.race.first$i",
                version = "2.0.0",
                oldVersion = "1.0.0",
                versionCode = 20L,
                oldVersionCode = 10L,
                source = GitHubSource,
                link = Link.Url("https://github.com/example/race/releases/download/v2.0.0/first_$i.apk")
            )
            val followUpUpdate = firstUpdate.copy(
                id = followUpId,
                name = "FollowUp $i",
                packageName = "com.example.race.followup$i",
                link = Link.Url("https://github.com/example/race/releases/download/v2.0.0/followup_$i.apk")
            )

            // Pre-stage both so first completes rapidly right as followUp is enqueued concurrently.
            listOf(firstUpdate, followUpUpdate).forEach { upd ->
                val staging = DownloadStorageManager.getStagingDir(fakeContext, upd.id).apply { mkdirs() }
                File(staging, "base.apk").writeBytes(validApkBytes)
                Downloader.markStagingReady(staging, upd.versionCode)
            }

            coordinator.enqueue(firstUpdate)
            // Enqueue followUp concurrently right around drainActiveQueue exit window.
            val enqueuer = launch(Dispatchers.Default) {
                while (!installedIds.contains(firstId)) {
                    delay(1)
                }
                coordinator.enqueue(followUpUpdate)
            }
            enqueuer.join()

            try {
                withTimeout(15_000L) {
                    while (!installedIds.contains(followUpId) || coordinator.activeTasksFlow.value.isNotEmpty()) {
                        delay(10)
                    }
                }
            } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
                throw AssertionError(
                    "Timed out on iter=$i (firstId=$firstId, followUpId=$followUpId): " +
                        "installedHasFirst=${installedIds.contains(firstId)}, " +
                        "installedHasFollowUp=${installedIds.contains(followUpId)}, " +
                        "activeTasks=${coordinator.activeTasksFlow.value.keys}, " +
                        "failedUpdates=${coordinator.failedUpdatesFlow.value.keys}, " +
                        "hasActiveTasks=${coordinator.hasActiveTasks()}",
                    timeout
                )
            }
        }

        assertEquals(expectedIds, installedIds.toSet())
        assertTrue("activeTasksFlow must be empty after draining all follow-up updates", coordinator.activeTasksFlow.value.isEmpty())
        assertFalse(coordinator.hasActiveTasks())
    }

    @Test
    fun `DownloadCoordinator installs verified cached APK offline with intact SHA-256 and zero network calls`() = runBlocking {
        val baseDir = tempFolder.newFolder("w5_offline_cached_base")
        val cacheDir = tempFolder.newFolder("w5_offline_cached_cache")
        val fakeContext = createFakeContext(baseDir, cacheDir)
        val networkCalls = AtomicInteger(0)
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { _ ->
                networkCalls.incrementAndGet()
                throw AssertionError("Network must not be accessed for verified cached APK offline")
            }
            .build()
        val prefs = Prefs(InMemoryPrefsBackend())
        val installLog = InstallLog()
        val installedPackages = CopyOnWriteArrayList<String>()
        val installer = SessionInstaller(
            context = null,
            installLog = installLog,
            prefs = prefs,
            packageInstallerFallbackOverride = { id, pkg, parts ->
                assertEquals(1, parts.size)
                installedPackages += pkg
                installLog.emitStatus(AppInstallStatus(success = true, id = id, snack = false))
                true
            }
        )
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
            isNetworkAvailableOverride = { false },
            compatibilityCheckerOverride = { target ->
                com.apkup.util.ApkCompatibilityChecker.checkStagedTarget(
                    target = target,
                    deviceSdkInt = 35,
                    deviceSupportedAbis = listOf("arm64-v8a"),
                    readSdkMetadata = { com.apkup.util.ApkSdkMetadata(minSdkVersion = 24, targetSdkVersion = 35) }
                )
            }
        )

        val updateId = 430
        val versionCode = 55L
        val stagingDir = DownloadStorageManager.getStagingDir(fakeContext, updateId).apply { mkdirs() }
        val apkFile = File(stagingDir, "base.apk").apply { writeBytes(createMinimalValidApkZipBytes()) }
        val expectedSha256 = ApkIntegrityVerifier.computeFileSha256(apkFile)
        Downloader.markStagingReady(stagingDir, versionCode)
        assertTrue(File(stagingDir, Downloader.READY_MARKER_FILE).exists())

        val cachedUpdate = AppUpdate(
            id = updateId,
            name = "Offline Cached App",
            packageName = "com.example.offline.cached",
            version = "3.0.0",
            oldVersion = "2.0.0",
            versionCode = versionCode,
            oldVersionCode = 50L,
            source = GitHubSource,
            link = Link.Url(
                link = "https://github.com/example/offline/releases/download/v3.0.0/app.apk",
                expectedSha256 = expectedSha256
            )
        )

        coordinator.enqueue(cachedUpdate)
        withTimeout(5_000L) {
            while (coordinator.activeTasksFlow.value.isNotEmpty() || installedPackages.isEmpty()) {
                delay(15)
            }
        }

        assertEquals(0, networkCalls.get())
        assertEquals(listOf("com.example.offline.cached"), installedPackages.toList())
        assertTrue(coordinator.failedBatchUpdatesFlow.value.isEmpty())
        assertTrue(coordinator.activeTasksFlow.value.isEmpty())
    }

    @Test
    fun `DownloadCoordinator moves uncached offline update to failedBatchUpdatesFlow and empties activeTasksFlow`() = runBlocking {
        val baseDir = tempFolder.newFolder("w5_offline_uncached_base")
        val cacheDir = tempFolder.newFolder("w5_offline_uncached_cache")
        val fakeContext = createFakeContext(baseDir, cacheDir)
        val networkCalls = AtomicInteger(0)
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { _ ->
                networkCalls.incrementAndGet()
                throw AssertionError("Network must not be accessed when offline")
            }
            .build()
        val prefs = Prefs(InMemoryPrefsBackend())
        val installLog = InstallLog()
        val coordinator = DownloadCoordinator(
            context = fakeContext,
            downloader = Downloader(okHttp, okHttp),
            installer = SessionInstaller(context = null, installLog = installLog, prefs = prefs),
            installLog = installLog,
            snackBar = SnackBar(),
            stringer = Stringer(fakeContext),
            prefs = prefs,
            apkMirrorResolver = ApkMirrorResolver(client = okHttp, minDelayMs = 0L),
            repoMappingManager = RepoMappingManager(context = null, prefs = prefs, gson = Gson()),
            notificationManager = DownloadNotificationManager(fakeContext),
            isNetworkAvailableOverride = { false },
            compatibilityCheckerOverride = { target ->
                com.apkup.util.ApkCompatibilityChecker.checkStagedTarget(
                    target = target,
                    deviceSdkInt = 35,
                    deviceSupportedAbis = listOf("arm64-v8a"),
                    readSdkMetadata = { com.apkup.util.ApkSdkMetadata(minSdkVersion = 24, targetSdkVersion = 35) }
                )
            }
        )

        val statusDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5_000L) { installLog.status().first { it.id == 431 } }
        }
        val uncachedUpdate = AppUpdate(
            id = 431,
            name = "Offline Uncached App",
            packageName = "com.example.offline.uncached",
            version = "2.0.0",
            oldVersion = "1.0.0",
            versionCode = 20L,
            oldVersionCode = 10L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/uncached/releases/download/v2.0.0/app.apk")
        )

        coordinator.enqueue(uncachedUpdate)
        val status = statusDeferred.await()
        withTimeout(5_000L) {
            while (coordinator.activeTasksFlow.value.isNotEmpty()) {
                delay(15)
            }
        }

        assertEquals(0, networkCalls.get())
        assertFalse(status.success)
        assertTrue(!status.userMessage.isNullOrBlank())
        assertEquals(
            listOf("com.example.offline.uncached"),
            coordinator.failedBatchUpdatesFlow.value.map { it.packageName }
        )
        assertTrue(coordinator.activeTasksFlow.value.isEmpty())
    }

    @Test
    fun `UpdatesViewModel sets isInstalling only after executeDownloadAndInstall starts the task`() = runBlocking {
        val baseDir = tempFolder.newFolder("w5_vm_queued_base")
        val cacheDir = tempFolder.newFolder("w5_vm_queued_cache")
        val fakeContext = createFakeContext(baseDir, cacheDir)
        val httpClient = OkHttpClient.Builder().build()
        val gson = Gson()
        val prefs = Prefs(InMemoryPrefsBackend())
        val downloader = Downloader(httpClient, httpClient)
        val installLog = InstallLog()
        val snackBar = SnackBar()
        val stringer = Stringer(fakeContext)
        val installStarted = CompletableDeferred<Unit>()
        val releaseInstall = CompletableDeferred<Unit>()
        val installer = SessionInstaller(
            context = null,
            installLog = installLog,
            prefs = prefs,
            packageInstallerFallbackOverride = { id, _, _ ->
                installStarted.complete(Unit)
                runBlocking { releaseInstall.await() }
                installLog.emitStatus(AppInstallStatus(success = true, id = id, snack = false))
                true
            }
        )
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        val resolver = ApkMirrorResolver(client = httpClient, minDelayMs = 0L)
        val coordinator = DownloadCoordinator(
            context = fakeContext,
            downloader = downloader,
            installer = installer,
            installLog = installLog,
            snackBar = snackBar,
            stringer = stringer,
            prefs = prefs,
            apkMirrorResolver = resolver,
            repoMappingManager = mappingManager,
            notificationManager = DownloadNotificationManager(fakeContext),
            workSchedulerOverride = { _, _ -> /* Keep task queued until executeDownloadAndInstall is invoked */ },
            isNetworkAvailableOverride = { false },
            compatibilityCheckerOverride = { target ->
                com.apkup.util.ApkCompatibilityChecker.checkStagedTarget(
                    target = target,
                    deviceSdkInt = 35,
                    deviceSupportedAbis = listOf("arm64-v8a"),
                    readSdkMetadata = { com.apkup.util.ApkSdkMetadata(minSdkVersion = 24, targetSdkVersion = 35) }
                )
            }
        )
        val appsRepo = AppsRepository(context = fakeContext, prefs = prefs)
        val apkMirrorService = Retrofit.Builder()
            .client(httpClient)
            .baseUrl("https://www.apkmirror.com")
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
            .create(ApkMirrorService::class.java)
        val updatesRepo = UpdatesRepository(
            appsRepository = appsRepo,
            apkMirrorRepository = ApkMirrorRepository(apkMirrorService, fakeContext.packageManager, httpClient),
            playRepository = PlayRepository(
                fakeContext,
                PlayHttpClient(Cache(tempFolder.newFolder("w5_vm_queued_play_cache"), 1024L * 1024L)),
                gson,
                prefs
            ),
            izzyOnDroidRepository = IzzyOnDroidRepository(fakeContext, httpClient, gson, prefs, mappingManager),
            gitHubRepository = GitHubRepository(fakeContext, httpClient, gson, prefs, mappingManager),
            gitLabRepository = GitLabRepository(fakeContext, httpClient, gson, prefs, mappingManager),
            prefs = prefs,
            repoMappingManager = mappingManager
        )
        val vm = UpdatesViewModel(
            updatesRepository = updatesRepo,
            installer = installer,
            prefs = prefs,
            badger = Badger(),
            downloader = downloader,
            snackBar = snackBar,
            stringer = stringer,
            installLog = installLog,
            context = fakeContext,
            apkMirrorResolver = resolver,
            downloadCoordinator = coordinator
        ).also { viewModelsToClear += it }

        val rawUpdate = AppUpdate(
            id = 432,
            name = "Queued Cached App",
            packageName = "com.example.queued.cached",
            version = "4.0.0",
            oldVersion = "3.0.0",
            versionCode = 70L,
            oldVersionCode = 60L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/queued/releases/download/v4.0.0/app.apk")
        )
        updatesRepo.saveSnapshotToCache(
            com.apkup.data.ui.UpdateCheckResult(
                updates = listOf(rawUpdate),
                successfulRequests = 1,
                failedRequests = 0,
                totalApps = 1
            )
        )
        assertTrue(vm.restoreCacheImmediately())
        val cachedUpdate = vm.state().value.updates().first { it.packageName == "com.example.queued.cached" }
        val stagingDir = DownloadStorageManager.getStagingDir(fakeContext, cachedUpdate.id).apply { mkdirs() }
        File(stagingDir, "base.apk").writeBytes(createMinimalValidApkZipBytes())
        Downloader.markStagingReady(stagingDir, cachedUpdate.versionCode)

        // Enqueue while worker is held: even with a valid .ready cache, isQueued must stay true and isInstalling false.
        coordinator.enqueue(cachedUpdate)
        withTimeout(3_000L) {
            while (!vm.state().value.updates().first { it.packageName == cachedUpdate.packageName }.isQueued) {
                delay(10)
            }
        }
        delay(100)
        val queuedUiItem = vm.state().value.updates().first { it.packageName == cachedUpdate.packageName }
        assertTrue("Task must remain queued until executeDownloadAndInstall starts", queuedUiItem.isQueued)
        assertFalse("UpdatesViewModel must not show isInstalling = true while task is still queued", queuedUiItem.isInstalling)

        // Start executeDownloadAndInstall: now UpdatesViewModel must transition to isInstalling = true, isQueued = false.
        val execJob = launch(Dispatchers.IO) {
            coordinator.executeDownloadAndInstall(cachedUpdate)
        }
        withTimeout(5_000L) { installStarted.await() }
        withTimeout(3_000L) {
            while (!vm.state().value.updates().first { it.packageName == cachedUpdate.packageName }.isInstalling) {
                delay(10)
            }
        }
        val activeUiItem = vm.state().value.updates().first { it.packageName == cachedUpdate.packageName }
        assertTrue("UpdatesViewModel must set isInstalling = true once executeDownloadAndInstall starts", activeUiItem.isInstalling)
        assertFalse(activeUiItem.isQueued)

        releaseInstall.complete(Unit)
        execJob.join()
    }

    @Test
    fun `AndroidManifest removes unused RUN_USER_INITIATED_JOBS permission`() {
        val manifest = File("src/main/AndroidManifest.xml").takeIf { it.exists() }
            ?: File("app/src/main/AndroidManifest.xml")
        assertTrue(manifest.exists())
        val text = manifest.readText()
        assertFalse(text.contains("RUN_USER_INITIATED_JOBS"))
        assertTrue(text.contains("FOREGROUND_SERVICE_DATA_SYNC"))
    }

    // -------------------------------------------------------------------------
    // 4. forceImmediate, typed abort notifications, and retryPackagesByName
    // -------------------------------------------------------------------------

    @Test
    fun `ShizukuAutoUpdateRunner honors forceImmediate when autoInstallUpdates is false and aborts with typed reason`() = runBlocking {
        val tempDir = tempFolder.newFolder("w5_autoupdate")
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("apk-bytes".toResponseBody("application/vnd.android.package-archive".toMediaType()))
                    .build()
            }
            .build()
        val downloader = Downloader(okHttp, okHttp)
        val apkMirrorResolver = ApkMirrorResolver(client = okHttp, minDelayMs = 0L)

        val update = AppUpdate(
            name = "Force App",
            packageName = "org.example.force",
            version = "2.0.0",
            oldVersion = "1.0.0",
            versionCode = 20L,
            oldVersionCode = 10L,
            source = GitHubSource,
            link = Link.Url("https://releases.example.org/force.apk"),
            id = 555
        )

        // 1. forceImmediate = true installs even when autoInstallUpdates = false
        run {
            val prefs = Prefs(InMemoryPrefsBackend()).apply {
                useShizukuInstaller.put(true)
                autoInstallUpdates.put(false)
            }
            val bridge = FakeShizukuBridge(binderRunning = true, permissionGranted = true)
            val notifier = RecordingNotifier()
            val installer = SessionInstaller(context = null, installLog = InstallLog(), prefs = prefs, shizukuBridgeOverride = bridge)
            val runner = ShizukuAutoUpdateRunner(tempDir, prefs, downloader, apkMirrorResolver, installer, notifier)

            val summary = runner.execute(listOf(update), forceImmediate = true)
            assertEquals(listOf("org.example.force"), summary.updatedPackages)
            assertNull(notifier.abortedReason)
        }

        // 2. forceImmediate = true with missing Shizuku permission sends SHIZUKU_PERMISSION_MISSING abort (no Install All loop)
        run {
            val prefs = Prefs(InMemoryPrefsBackend()).apply {
                useShizukuInstaller.put(true)
                autoInstallUpdates.put(false)
            }
            val bridge = FakeShizukuBridge(binderRunning = true, permissionGranted = false)
            val notifier = RecordingNotifier()
            val installer = SessionInstaller(context = null, installLog = InstallLog(), prefs = prefs, shizukuBridgeOverride = bridge)
            val runner = ShizukuAutoUpdateRunner(tempDir, prefs, downloader, apkMirrorResolver, installer, notifier)

            val summary = runner.execute(listOf(update), forceImmediate = true)
            assertTrue(summary.updatedPackages.isEmpty())
            assertEquals(AutoUpdateAbortReason.SHIZUKU_PERMISSION_MISSING, notifier.abortedReason)
            assertNull(notifier.standardCount)
        }

        // 3. forceImmediate = true with Root enabled but su missing sends ROOT_UNAVAILABLE
        run {
            val prefs = Prefs(InMemoryPrefsBackend()).apply {
                useRootInstaller.put(true)
                autoInstallUpdates.put(false)
            }
            val deniedRoot = RootInstaller(object : RootShellExecutor {
                override fun runCommand(command: String) = RootCommandOutput(1, "denied")
                override fun pipeToCommand(command: String, input: InputStream) = RootCommandOutput(1, "denied")
                override fun runProbeCommand(command: String, timeoutSeconds: Long) = RootCommandOutput(1, "denied")
            })
            val notifier = RecordingNotifier()
            val installer = SessionInstaller(context = null, installLog = InstallLog(), prefs = prefs, rootInstallerOverride = deniedRoot)
            val runner = ShizukuAutoUpdateRunner(tempDir, prefs, downloader, apkMirrorResolver, installer, notifier)

            val summary = runner.execute(listOf(update), forceImmediate = true)
            assertTrue(summary.updatedPackages.isEmpty())
            assertEquals(AutoUpdateAbortReason.ROOT_UNAVAILABLE, notifier.abortedReason)
            assertNull(notifier.standardCount)
        }
    }

    // -------------------------------------------------------------------------
    // 5. Safe settings launcher & Self-Update permission preflight
    // -------------------------------------------------------------------------

    @Test
    fun `SessionInstaller openInstallPermissionSettings falls back to App Details and returns false when all intents fail`() {
        val launchedActions = mutableListOf<String>()
        val fallbackContext = object : ContextWrapper(null) {
            override fun getPackageName(): String = "com.apkup"
        }
        val opened = SessionInstaller.openInstallPermissionSettingsWithStarter(fallbackContext) { _, action, pkg ->
            assertEquals("com.apkup", pkg)
            launchedActions += action
            if (action == Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES) {
                throw ActivityNotFoundException("No unknown apps handler")
            }
        }
        assertTrue(opened)
        assertEquals(
            listOf(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Settings.ACTION_APPLICATION_DETAILS_SETTINGS),
            launchedActions
        )

        val brokenContext = object : ContextWrapper(null) {
            override fun getPackageName(): String = "com.apkup"
            override fun startActivity(intent: Intent?) {
                throw ActivityNotFoundException("Settings disabled")
            }
        }
        assertFalse(SessionInstaller.openInstallPermissionSettings(brokenContext))
        assertFalse(SessionInstaller.openAppInfoSettings(brokenContext))
    }

    @Test
    fun `MainViewModel startSelfUpdate aborts before download when install permission is missing`() = runBlocking {
        val baseDir = tempFolder.newFolder("w5_self_base")
        val cacheDir = tempFolder.newFolder("w5_self_cache")
        val downloadCalls = AtomicInteger(0)
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                downloadCalls.incrementAndGet()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("apk".toResponseBody("application/vnd.android.package-archive".toMediaType()))
                    .build()
            }
            .build()
        val prefs = Prefs(InMemoryPrefsBackend())
        val fakeCtx = createFakeContext(baseDir, cacheDir)
        val installer = SessionInstaller(
            context = fakeCtx,
            installLog = InstallLog(),
            prefs = prefs,
            canRequestPackageInstallsOverride = { false }
        )
        val mainVm = MainViewModel(
            prefs = prefs,
            downloader = Downloader(okHttp, okHttp),
            sessionInstaller = installer,
            snackBar = SnackBar(),
            stringer = Stringer(fakeCtx)
        )
        val permissionPromptCount = AtomicInteger(0)
        val info = SelfUpdateInfo(
            versionName = "1.48.0",
            tagName = "v1.48.0",
            releaseNotes = "",
            downloadUrl = "https://github.com/DurchEins/apkup/releases/download/v1.48.0/ApkUp.apk",
            apkSize = 1024L
        )

        mainVm.startSelfUpdate(info, fakeCtx) {
            permissionPromptCount.incrementAndGet()
        }.join()

        assertEquals(1, permissionPromptCount.get())
        assertEquals(0, downloadCalls.get())
    }

    @Test
    fun `MainViewModel startSelfUpdate transitions to InstallFailed for SIGNATURE_MISMATCH, STORAGE_FULL, ABORTED, and download failure`() = runBlocking {
        val sampleInfo = SelfUpdateInfo(
            versionName = "1.52.0",
            tagName = "v1.52.0",
            releaseNotes = "",
            downloadUrl = "https://github.com/DurchEins/apkup/releases/download/v1.52.0/ApkUp.apk",
            apkSize = 16L
        )

        fun okDownloadClient(succeed: Boolean = true): OkHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                if (!succeed) {
                    throw IOException("Simulated network timeout")
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("apk-payload-data".toResponseBody("application/vnd.android.package-archive".toMediaType()))
                    .build()
            }
            .build()

        // 1. SIGNATURE_MISMATCH via ShizukuPmFailureException
        run {
            val fakeCtx = createFakeContext(tempFolder.newFolder("su_sig_b"), tempFolder.newFolder("su_sig_c"))
            val prefs = Prefs(InMemoryPrefsBackend()).apply { useShizukuInstaller.put(true) }
            val installLog = InstallLog()
            val emittedStatus = async(start = CoroutineStart.UNDISPATCHED) { installLog.status().first() }
            val shizukuBridge = object : ShizukuBridge {
                override fun isPackageInstalled() = true
                override fun pingBinder() = true
                override fun isPermissionGranted() = true
                override fun requestPermission(requestCode: Int) = Unit
                override fun observeEvents(onPermissionResult: (Boolean) -> Unit, onBinderChanged: () -> Unit): () -> Unit = {}
                override suspend fun awaitPermissionResult(timeoutMs: Long) = true
                override fun executeShizukuInstall(id: Int, packageName: String, parts: List<InstallPart>, allowDowngrade: Boolean): Boolean {
                    throw ShizukuPmFailureException(
                        reason = InstallFailureReason.SIGNATURE_MISMATCH,
                        message = "Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE]"
                    )
                }
            }
            val installer = SessionInstaller(
                context = null,
                installLog = installLog,
                prefs = prefs,
                shizukuBridgeOverride = shizukuBridge,
                canRequestPackageInstallsOverride = { true }
            )
            val okHttp = okDownloadClient(true)
            val mainVm = MainViewModel(
                prefs = prefs,
                downloader = Downloader(okHttp, okHttp),
                sessionInstaller = installer,
                snackBar = SnackBar(),
                stringer = Stringer(fakeCtx),
                installLog = installLog
            )

            mainVm.startSelfUpdate(sampleInfo, fakeCtx).join()

            val state = mainVm.selfUpdateState.value
            assertTrue("Expected InstallFailed, got $state", state is SelfUpdateState.InstallFailed)
            state as SelfUpdateState.InstallFailed
            assertEquals(InstallFailureReason.SIGNATURE_MISMATCH, state.reason)
            assertFalse(state.isDownloadFailure)
            assertEquals("Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE]", state.technicalDetail)
            assertTrue(emittedStatus.await().isSelfUpdate)

            // Support prompt must be blocked while InstallFailed dialog is visible
            prefs.hasCompletedOnboarding.put(true)
            prefs.successfulUpdatesCount.put(10)
            mainVm.checkSupportPrompt(nowMillis = System.currentTimeMillis() + 30L * 24 * 60 * 60 * 1000)
            assertFalse(mainVm.showSupportPrompt.value)
        }

        // 2. STORAGE_FULL via ShizukuPmFailureException
        run {
            val fakeCtx = createFakeContext(tempFolder.newFolder("su_sto_b"), tempFolder.newFolder("su_sto_c"))
            val prefs = Prefs(InMemoryPrefsBackend()).apply { useShizukuInstaller.put(true) }
            val installLog = InstallLog()
            val shizukuBridge = object : ShizukuBridge {
                override fun isPackageInstalled() = true
                override fun pingBinder() = true
                override fun isPermissionGranted() = true
                override fun requestPermission(requestCode: Int) = Unit
                override fun observeEvents(onPermissionResult: (Boolean) -> Unit, onBinderChanged: () -> Unit): () -> Unit = {}
                override suspend fun awaitPermissionResult(timeoutMs: Long) = true
                override fun executeShizukuInstall(id: Int, packageName: String, parts: List<InstallPart>, allowDowngrade: Boolean): Boolean {
                    throw ShizukuPmFailureException(
                        reason = InstallFailureReason.STORAGE_FULL,
                        message = "Failure [INSTALL_FAILED_INSUFFICIENT_STORAGE]"
                    )
                }
            }
            val installer = SessionInstaller(
                context = null,
                installLog = installLog,
                prefs = prefs,
                shizukuBridgeOverride = shizukuBridge,
                canRequestPackageInstallsOverride = { true }
            )
            val okHttp = okDownloadClient(true)
            val mainVm = MainViewModel(
                prefs = prefs,
                downloader = Downloader(okHttp, okHttp),
                sessionInstaller = installer,
                snackBar = SnackBar(),
                stringer = Stringer(fakeCtx),
                installLog = installLog
            )

            mainVm.startSelfUpdate(sampleInfo, fakeCtx).join()

            val state = mainVm.selfUpdateState.value
            assertTrue("Expected InstallFailed, got $state", state is SelfUpdateState.InstallFailed)
            state as SelfUpdateState.InstallFailed
            assertEquals(InstallFailureReason.STORAGE_FULL, state.reason)
            assertFalse(state.isDownloadFailure)
            assertEquals("Failure [INSTALL_FAILED_INSUFFICIENT_STORAGE]", state.technicalDetail)
        }

        // 3. ABORTED emitted via InstallLog during PackageInstaller fallback
        run {
            val fakeCtx = createFakeContext(tempFolder.newFolder("su_ab_b"), tempFolder.newFolder("su_ab_c"))
            val prefs = Prefs(InMemoryPrefsBackend())
            val installLog = InstallLog()
            val installer = SessionInstaller(
                context = null,
                installLog = installLog,
                prefs = prefs,
                canRequestPackageInstallsOverride = { true },
                packageInstallerFallbackOverride = { id, pkg, _ ->
                    installLog.emitStatus(
                        AppInstallStatus(
                            success = false,
                            id = id,
                            snack = true,
                            failureReason = InstallFailureReason.ABORTED,
                            packageName = pkg,
                            technicalDetail = "User cancelled self-update",
                            isSelfUpdate = true
                        )
                    )
                    false
                }
            )
            val okHttp = okDownloadClient(true)
            val mainVm = MainViewModel(
                prefs = prefs,
                downloader = Downloader(okHttp, okHttp),
                sessionInstaller = installer,
                snackBar = SnackBar(),
                stringer = Stringer(fakeCtx),
                installLog = installLog
            )

            mainVm.startSelfUpdate(sampleInfo, fakeCtx).join()

            val state = mainVm.selfUpdateState.value
            assertTrue("Expected InstallFailed, got $state", state is SelfUpdateState.InstallFailed)
            state as SelfUpdateState.InstallFailed
            assertEquals(InstallFailureReason.ABORTED, state.reason)
            assertFalse(state.isDownloadFailure)
            assertEquals("User cancelled self-update", state.technicalDetail)
        }

        // 4. Download failure (network IOException before install phase)
        run {
            val fakeCtx = createFakeContext(tempFolder.newFolder("su_dl_b"), tempFolder.newFolder("su_dl_c"))
            val prefs = Prefs(InMemoryPrefsBackend())
            val installLog = InstallLog()
            val installer = SessionInstaller(
                context = null,
                installLog = installLog,
                prefs = prefs,
                canRequestPackageInstallsOverride = { true }
            )
            val okHttp = okDownloadClient(false)
            val mainVm = MainViewModel(
                prefs = prefs,
                downloader = Downloader(okHttp, okHttp),
                sessionInstaller = installer,
                snackBar = SnackBar(),
                stringer = Stringer(fakeCtx),
                installLog = installLog
            )

            mainVm.startSelfUpdate(sampleInfo, fakeCtx).join()

            val state = mainVm.selfUpdateState.value
            assertTrue("Expected InstallFailed, got $state", state is SelfUpdateState.InstallFailed)
            state as SelfUpdateState.InstallFailed
            assertEquals(InstallFailureReason.NETWORK_OFFLINE, state.reason)
            assertTrue(state.isDownloadFailure)
            assertNotNull(state.technicalDetail)
        }
    }

    @Test
    fun `UpdatesViewModel retryPackagesByName handles empty or non-matching packages cleanly`() = runBlocking {
        val baseDir = tempFolder.newFolder("w5_vm_base")
        val cacheDir = tempFolder.newFolder("w5_vm_cache")
        val fakeContext = createFakeContext(baseDir, cacheDir)
        val httpClient = OkHttpClient.Builder().build()
        val gson = Gson()
        val prefs = Prefs(InMemoryPrefsBackend())
        val downloader = Downloader(httpClient, httpClient)
        val installLog = InstallLog()
        val snackBar = SnackBar()
        val stringer = Stringer(fakeContext)
        val installer = SessionInstaller(context = null, installLog = installLog, prefs = prefs)
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        val resolver = ApkMirrorResolver(client = httpClient, minDelayMs = 0L)
        val coordinator = DownloadCoordinator(
            context = fakeContext,
            downloader = downloader,
            installer = installer,
            installLog = installLog,
            snackBar = snackBar,
            stringer = stringer,
            prefs = prefs,
            apkMirrorResolver = resolver,
            repoMappingManager = mappingManager,
            notificationManager = DownloadNotificationManager(fakeContext)
        )
        val appsRepo = AppsRepository(context = fakeContext, prefs = prefs)
        val apkMirrorService = Retrofit.Builder()
            .client(httpClient)
            .baseUrl("https://www.apkmirror.com")
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
            .create(ApkMirrorService::class.java)
        val updatesRepo = UpdatesRepository(
            appsRepository = appsRepo,
            apkMirrorRepository = ApkMirrorRepository(apkMirrorService, fakeContext.packageManager, httpClient),
            playRepository = PlayRepository(
                fakeContext,
                PlayHttpClient(Cache(tempFolder.newFolder("w5_play_cache"), 1024L * 1024L)),
                gson,
                prefs
            ),
            izzyOnDroidRepository = IzzyOnDroidRepository(fakeContext, httpClient, gson, prefs, mappingManager),
            gitHubRepository = GitHubRepository(fakeContext, httpClient, gson, prefs, mappingManager),
            gitLabRepository = GitLabRepository(fakeContext, httpClient, gson, prefs, mappingManager),
            prefs = prefs,
            repoMappingManager = mappingManager
        )
        val vm = UpdatesViewModel(
            updatesRepository = updatesRepo,
            installer = installer,
            prefs = prefs,
            badger = Badger(),
            downloader = downloader,
            snackBar = snackBar,
            stringer = stringer,
            installLog = installLog,
            context = fakeContext,
            apkMirrorResolver = resolver,
            downloadCoordinator = coordinator
        ).also { viewModelsToClear += it }

        // Seed cached snapshot so restoreCacheImmediately returns non-empty updates without network
        val cachedUpdate = AppUpdate(
            id = 777,
            name = "Other App",
            packageName = "com.example.other",
            version = "2.0.0",
            oldVersion = "1.0.0",
            versionCode = 20L,
            oldVersionCode = 10L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/other/releases/download/v2.0.0/app.apk")
        )
        updatesRepo.saveSnapshotToCache(
            com.apkup.data.ui.UpdateCheckResult(
                updates = listOf(cachedUpdate),
                successfulRequests = 1,
                failedRequests = 0,
                totalApps = 1
            )
        )
        assertTrue(vm.restoreCacheImmediately())

        vm.retryPackagesByNameAsync(listOf("com.example.missing")).join()
        assertTrue(coordinator.activeTasksFlow.value.isEmpty())
    }

    private fun createMinimalValidApkZipBytes(): ByteArray =
        ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write("manifest-placeholder".toByteArray())
                zos.closeEntry()
            }
        }.toByteArray()

    // -------------------------------------------------------------------------
    // 6. Decoupled parallel download & strictly serial installation pipeline
    // -------------------------------------------------------------------------

    private fun buildMinimalValidApkBytes(): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zos.write("manifest-stub".toByteArray())
            zos.closeEntry()
        }
        return baos.toByteArray()
    }

    @Test
    fun `DownloadCoordinator runs up to 3 parallel downloads with serial taskOrder installs and saveOnly bypass`() = runBlocking {
        val baseDir = tempFolder.newFolder("w5_batch_base")
        val cacheDir = tempFolder.newFolder("w5_batch_cache")
        val fakeContext = createFakeContext(baseDir, cacheDir)
        val apkBytes = buildMinimalValidApkBytes()

        val activeDownloads = AtomicInteger(0)
        val maxConcurrentDownloads = AtomicInteger(0)
        val downloadBarrier = com.apkup.testutil.ConcurrencyBarrier(parties = 3)
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val cur = activeDownloads.incrementAndGet()
                maxConcurrentDownloads.accumulateAndGet(cur, ::maxOf)
                try {
                    downloadBarrier.arriveAndOverlap()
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

        val prefs = Prefs(InMemoryPrefsBackend())
        val installLog = InstallLog()
        val activeInstalls = AtomicInteger(0)
        val maxConcurrentInstalls = AtomicInteger(0)
        val installedOrder = CopyOnWriteArrayList<Int>()
        val firstInstallStarted = CompletableDeferred<Unit>()
        val releaseFirstInstall = CompletableDeferred<Unit>()
        val sawWaitingState = AtomicBoolean(false)
        val maxConcurrentInstallingStates = AtomicInteger(0)

        lateinit var coordinator: DownloadCoordinator
        val installer = SessionInstaller(
            context = null,
            installLog = installLog,
            prefs = prefs,
            packageInstallerFallbackOverride = { id, _, _ ->
                val cur = activeInstalls.incrementAndGet()
                maxConcurrentInstalls.accumulateAndGet(cur, ::maxOf)
                try {
                    installedOrder += id
                    val tasksSnapshot = coordinator.activeTasksFlow.value.values
                    val installingCount = tasksSnapshot.count { it.isInstalling && !it.isSaveOnly }
                    maxConcurrentInstallingStates.accumulateAndGet(installingCount, ::maxOf)
                    if (installedOrder.size == 1) {
                        firstInstallStarted.complete(Unit)
                        releaseFirstInstall.await()
                    }
                    if (coordinator.activeTasksFlow.value.values.any { it.isWaitingForInstall }) {
                        sawWaitingState.set(true)
                    }
                    delay(20)
                    true
                } finally {
                    activeInstalls.decrementAndGet()
                }
            }
        )

        coordinator = DownloadCoordinator(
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
            compatibilityCheckerOverride = { target ->
                com.apkup.util.ApkCompatibilityChecker.checkStagedTarget(
                    target = target,
                    deviceSdkInt = 35,
                    deviceSupportedAbis = listOf("arm64-v8a"),
                    readSdkMetadata = { com.apkup.util.ApkSdkMetadata(minSdkVersion = 24, targetSdkVersion = 35) }
                )
            }
        )

        val batch = (801..805).map { id ->
            AppUpdate(
                id = id,
                name = "Batch App $id",
                packageName = "com.example.batch.app$id",
                version = "2.0.$id",
                oldVersion = "1.0.0",
                versionCode = 200L + id,
                oldVersionCode = 100L,
                source = GitHubSource,
                link = Link.Url("https://github.com/example/app$id/releases/download/v2/app.apk")
            )
        }

        coordinator.enqueueBatch(batch)

        // Wait until first installation starts, then wait until remaining downloads finish and enter waiting state
        withTimeout(5_000L) { firstInstallStarted.await() }
        val waitDeadline = System.currentTimeMillis() + 5_000L
        while (coordinator.activeTasksFlow.value.values.count { it.isWaitingForInstall } < 4 &&
            System.currentTimeMillis() < waitDeadline
        ) {
            delay(20)
        }
        assertEquals(
            "Exactly 1 app should be actively installing while remaining 4 wait",
            1,
            coordinator.activeTasksFlow.value.values.count { it.isInstalling }
        )
        assertEquals(
            "Remaining 4 finished downloads should be in isWaitingForInstall state",
            4,
            coordinator.activeTasksFlow.value.values.count { it.isWaitingForInstall }
        )

        // Enqueue a saveOnly export while install #1 is still blocked: it must bypass the install lock!
        val saveOnlyUpdate = AppUpdate(
            id = 899,
            name = "Save Only App",
            packageName = "com.example.saveonly",
            version = "1.0.0",
            oldVersion = "0.9.0",
            versionCode = 10L,
            oldVersionCode = 9L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/saveonly/releases/download/v1/app.apk")
        )
        val saveOnlyFinished = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5_000L) {
                installLog.status().first { it.id == 899 }
            }
        }
        coordinator.enqueue(saveOnlyUpdate, saveOnly = true)
        val saveStatus = saveOnlyFinished.await()
        assertEquals(899, saveStatus.id)
        assertTrue("saveOnly status should be tagged isSaveOnly", saveStatus.isSaveOnly)
        assertFalse("saveOnly task must not enter installer.installParts", installedOrder.contains(899))

        // Release install #1 and wait for the rest of the batch to finish in taskOrder
        releaseFirstInstall.complete(Unit)
        val doneDeadline = System.currentTimeMillis() + 5_000L
        while (coordinator.activeTasksFlow.value.isNotEmpty() && System.currentTimeMillis() < doneDeadline) {
            delay(20)
        }

        assertTrue("All batch tasks should complete cleanly", coordinator.activeTasksFlow.value.isEmpty())
        assertTrue("Parallel downloads should exceed 1 and never exceed 3 (actual=${maxConcurrentDownloads.get()})", maxConcurrentDownloads.get() in 2..3)
        assertEquals("Never more than 1 concurrent installation", 1, maxConcurrentInstalls.get())
        assertEquals("Never more than 1 task marked isInstalling simultaneously", 1, maxConcurrentInstallingStates.get())
        assertTrue("Waiting-for-install state should have been observed", sawWaitingState.get())
        assertEquals(5, installedOrder.size)
        val remainingOrder = installedOrder.drop(1)
        assertEquals("Waiting tasks must install strictly in taskOrder", remainingOrder.sorted(), remainingOrder)
    }

    @Test
    fun `SessionInstaller starts timeout only after acquiring installMutex`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val installLog = InstallLog()
        val firstAcquired = CompletableDeferred<Unit>()
        val installer = SessionInstaller(
            context = null,
            installLog = installLog,
            prefs = prefs,
            packageInstallerTimeoutMs = 220L,
            packageInstallerFallbackOverride = { id, _, _ ->
                when (id) {
                    1 -> {
                        firstAcquired.complete(Unit)
                        delay(160L)
                        true
                    }
                    2 -> {
                        // Waited ~160ms for lock, then runs 140ms (total > 220ms, own session < 220ms)
                        delay(140L)
                        true
                    }
                    else -> {
                        // Exceeds own 220ms timeout after acquiring lock
                        delay(360L)
                        true
                    }
                }
            }
        )

        val part = { listOf(InstallPart("base.apk", 3L) { ByteArrayInputStream("APK".toByteArray()) }) }
        val job1 = async(Dispatchers.IO) { installer.installParts(1, "com.example.one", part()) }
        withTimeout(2_000L) { firstAcquired.await() }
        val job2 = async(Dispatchers.IO) { installer.installParts(2, "com.example.two", part()) }

        assertTrue("First install should succeed within timeout", job1.await())
        assertTrue("Queued second install must not burn timeout while waiting for installMutex", job2.await())

        val timedOut = installer.installParts(3, "com.example.slow", part())
        assertFalse("Install exceeding timeout after acquiring lock must fail", timedOut)
    }

    @Test
    fun `SessionInstaller serializes installParts and installPartsSilently with single Shizuku permission prompt`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply { useShizukuInstaller.put(true) }
        val installLog = InstallLog()
        val granted = AtomicBoolean(false)
        val permissionPrompts = AtomicInteger(0)
        val activeShizuku = AtomicInteger(0)
        val maxConcurrentShizuku = AtomicInteger(0)
        val firstStarted = CompletableDeferred<Unit>()
        val allowPermissionGrant = CompletableDeferred<Unit>()
        val waitersDispatched = CountDownLatch(2)

        val bridge = object : ShizukuBridge {
            override fun isPackageInstalled() = true
            override fun pingBinder() = true
            override fun isPermissionGranted() = granted.get()
            override fun requestPermission(requestCode: Int) = Unit
            override fun observeEvents(onPermissionResult: (Boolean) -> Unit, onBinderChanged: () -> Unit): () -> Unit = {}
            override suspend fun awaitPermissionResult(timeoutMs: Long): Boolean {
                permissionPrompts.incrementAndGet()
                firstStarted.complete(Unit)
                allowPermissionGrant.await()
                granted.set(true)
                return true
            }
            override fun executeShizukuInstall(id: Int, packageName: String, parts: List<InstallPart>, allowDowngrade: Boolean): Boolean {
                val cur = activeShizuku.incrementAndGet()
                maxConcurrentShizuku.accumulateAndGet(cur, ::maxOf)
                try {
                    Thread.yield()
                    return true
                } finally {
                    activeShizuku.decrementAndGet()
                }
            }
        }

        val installer = SessionInstaller(
            context = null,
            installLog = installLog,
            prefs = prefs,
            shizukuBridgeOverride = bridge
        )
        val part = { listOf(InstallPart("base.apk", 3L) { ByteArrayInputStream("APK".toByteArray()) }) }

        val first = async(Dispatchers.IO) { installer.installParts(701, "com.example.s1", part()) }
        withTimeout(2_000L) { firstStarted.await() }
        val second = async(Dispatchers.IO) {
            waitersDispatched.countDown()
            installer.installParts(702, "com.example.s2", part())
        }
        val silent = async(Dispatchers.IO) {
            waitersDispatched.countDown()
            installer.installPartsSilently(703, "com.example.s3", part())
        }
        assertTrue(waitersDispatched.await(2, TimeUnit.SECONDS))
        Thread.yield()
        allowPermissionGrant.complete(Unit)

        val results = awaitAll(first, second, silent)
        assertEquals(listOf(true, true, true), results)
        assertEquals("Shizuku permission must be requested at most once", 1, permissionPrompts.get())
        assertEquals("Shizuku pm installs must never overlap across callers", 1, maxConcurrentShizuku.get())
    }

    @Test
    fun `RootInstaller serializes executeRootInstall with rootInstallLock without blocking probes and unlocks on error`() {
        val activeSuInstalls = AtomicInteger(0)
        val maxConcurrentSuInstalls = AtomicInteger(0)
        val firstInstallEntered = CountDownLatch(1)
        val allowFirstInstallFinish = CountDownLatch(1)
        val t2AndT3Dispatched = CountDownLatch(2)
        val probeCompletedWhileLocked = AtomicBoolean(false)

        val executor = object : RootShellExecutor {
            override fun runProbeCommand(command: String, timeoutSeconds: Long): RootCommandOutput =
                RootCommandOutput(0, "uid=0(root)")

            override fun runCommand(command: String): RootCommandOutput {
                if (command.startsWith("pm install-create")) {
                    val cur = activeSuInstalls.incrementAndGet()
                    maxConcurrentSuInstalls.accumulateAndGet(cur, ::maxOf)
                    if (command.contains("-S 11")) {
                        firstInstallEntered.countDown()
                        allowFirstInstallFinish.await(3, TimeUnit.SECONDS)
                        return RootCommandOutput(0, "Success: created install session [101]")
                    }
                    if (command.contains("-S 13")) {
                        activeSuInstalls.decrementAndGet()
                        throw IllegalStateException("Simulated su crash")
                    }
                    return RootCommandOutput(0, "Success: created install session [102]")
                }
                if (command.startsWith("pm install-commit")) {
                    Thread.yield()
                    activeSuInstalls.decrementAndGet()
                    return RootCommandOutput(0, "Success")
                }
                return RootCommandOutput(0, "Success")
            }

            override fun pipeToCommand(command: String, input: InputStream): RootCommandOutput {
                val _ = input.readBytes()
                return RootCommandOutput(0, "Success")
            }
        }

        val rootInstaller = RootInstaller(shellExecutor = executor)
        val results = CopyOnWriteArrayList<Pair<String, Boolean>>()

        val t1 = Thread {
            val file = tempFolder.newFile("root_11.apk").apply { writeBytes(ByteArray(11) { 1 }) }
            val res = rootInstaller.executeRootInstall(
                packageName = "com.example.root.one",
                parts = listOf(InstallPart("base.apk", file.length(), backingFile = file) { file.inputStream() })
            )
            results += "one" to res.success
        }
        val t2 = Thread {
            val file = tempFolder.newFile("root_13.apk").apply { writeBytes(ByteArray(13) { 2 }) }
            t2AndT3Dispatched.countDown()
            val res = rootInstaller.executeRootInstall(
                packageName = "com.example.root.fail",
                parts = listOf(InstallPart("base.apk", file.length(), backingFile = file) { file.inputStream() })
            )
            results += "fail" to res.success
        }
        val t3 = Thread {
            val file = tempFolder.newFile("root_15.apk").apply { writeBytes(ByteArray(15) { 3 }) }
            t2AndT3Dispatched.countDown()
            val res = rootInstaller.executeRootInstall(
                packageName = "com.example.root.three",
                parts = listOf(InstallPart("base.apk", file.length(), backingFile = file) { file.inputStream() })
            )
            results += "three" to res.success
        }

        t1.start()
        assertTrue("First root install should enter shell executor", firstInstallEntered.await(3, TimeUnit.SECONDS))

        // While rootInstallLock is held, isRootAvailable (rootProbeLock) must NOT block
        val probeThread = Thread {
            if (rootInstaller.isRootAvailable(forceRefresh = true)) {
                probeCompletedWhileLocked.set(true)
            }
        }
        probeThread.start()
        probeThread.join(1_500L)
        assertTrue("isRootAvailable must not block on rootInstallLock", probeCompletedWhileLocked.get())

        t2.start()
        t3.start()
        assertTrue(t2AndT3Dispatched.await(3, TimeUnit.SECONDS))
        Thread.yield()
        allowFirstInstallFinish.countDown()

        t1.join(5_000L)
        t2.join(5_000L)
        t3.join(5_000L)

        assertEquals("su install commands must run strictly sequentially", 1, maxConcurrentSuInstalls.get())
        val map = results.toMap()
        assertEquals(true, map["one"])
        assertEquals(false, map["fail"])
        assertEquals(true, map["three"])
    }

    @Test
    fun `InstallLog cancelCurrentInstall and DownloadCoordinator cancelTask isolate cancellation to target app`() = runBlocking {
        // Part A: InstallLog targeted cancellation & resetAttempt isolation
        val log = InstallLog()
        val logStatuses = CopyOnWriteArrayList<AppInstallStatus>()
        val collector = launch(Dispatchers.Unconfined) {
            log.status().collect { logStatuses += it }
        }
        log.beginInstall(901)
        log.resetAttempt(902)
        assertEquals("resetAttempt during parallel download must not clobber currentInstallId", 901, log.currentInstallId)

        assertTrue(log.cancelInstall(902, snack = false))
        assertEquals("Cancelling non-active task 902 must leave currentInstallId at 901", 901, log.currentInstallId)

        log.cancelCurrentInstall()
        assertEquals("cancelCurrentInstall must clear currentInstallId", 0, log.currentInstallId)
        assertTrue(log.emitStatus(AppInstallStatus(success = true, id = 903, snack = true)))
        collector.cancel()
        assertEquals(listOf(902 to false, 901 to false, 903 to true), logStatuses.map { it.id to it.success })

        // Part B: DownloadCoordinator.cancelTask(id) removes only the cancelled waiting task
        val baseDir = tempFolder.newFolder("w5_cancel_base")
        val cacheDir = tempFolder.newFolder("w5_cancel_cache")
        val fakeContext = createFakeContext(baseDir, cacheDir)
        val apkBytes = buildMinimalValidApkBytes()
        // Pre-stage 911 in cache so it starts installing immediately while 912 and 913 download and queue behind it
        val staging911 = DownloadStorageManager.getStagingDir(fakeContext, 911).apply { mkdirs() }
        File(staging911, "base.apk").writeBytes(apkBytes)
        Downloader.markStagingReady(staging911, 200L + 911)

        val firstInstallStartedLatch = CountDownLatch(1)
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                // Deterministically wait until pre-staged 911 holds the install lock so 912/913
                // always queue behind 911 without relying on wall-clock sleeps.
                firstInstallStartedLatch.await(5, TimeUnit.SECONDS)
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(apkBytes.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                    .build()
            }
            .build()
        val prefs = Prefs(InMemoryPrefsBackend())
        val coordLog = InstallLog()
        val firstInstallEntered = CompletableDeferred<Unit>()
        val releaseFirstInstall = CompletableDeferred<Unit>()
        val installedIds = CopyOnWriteArrayList<Int>()

        val installer = SessionInstaller(
            context = null,
            installLog = coordLog,
            prefs = prefs,
            packageInstallerFallbackOverride = { id, _, _ ->
                installedIds += id
                if (id == 911) {
                    firstInstallStartedLatch.countDown()
                    firstInstallEntered.complete(Unit)
                    releaseFirstInstall.await()
                }
                true
            }
        )
        val coordinator = DownloadCoordinator(
            context = fakeContext,
            downloader = Downloader(okHttp, okHttp),
            installer = installer,
            installLog = coordLog,
            snackBar = SnackBar(),
            stringer = Stringer(fakeContext),
            prefs = prefs,
            apkMirrorResolver = ApkMirrorResolver(client = okHttp, minDelayMs = 0L),
            repoMappingManager = RepoMappingManager(context = null, prefs = prefs, gson = Gson()),
            notificationManager = DownloadNotificationManager(fakeContext),
            preDownloadRangeProbeOverride = { com.apkup.data.starred.RemoteApkMetadata() },
            compatibilityCheckerOverride = { target ->
                com.apkup.util.ApkCompatibilityChecker.checkStagedTarget(
                    target = target,
                    deviceSdkInt = 35,
                    deviceSupportedAbis = listOf("arm64-v8a"),
                    readSdkMetadata = { com.apkup.util.ApkSdkMetadata(minSdkVersion = 24, targetSdkVersion = 35) }
                )
            }
        )

        val batch = listOf(911, 912, 913).map { id ->
            AppUpdate(
                id = id,
                name = "Cancel App $id",
                packageName = "com.example.cancel.app$id",
                version = "2.0.0",
                oldVersion = "1.0.0",
                versionCode = 200L + id,
                oldVersionCode = 100L,
                source = GitHubSource,
                link = Link.Url("https://github.com/example/cancel$id/releases/download/v2/app.apk")
            )
        }
        coordinator.enqueueBatch(batch)

        withTimeout(5_000L) { firstInstallEntered.await() }
        val waitDeadline = System.currentTimeMillis() + 3_000L
        while (coordinator.activeTasksFlow.value.values.count { it.isWaitingForInstall } < 2 &&
            System.currentTimeMillis() < waitDeadline
        ) {
            delay(20)
        }

        // Cancel waiting task 912 while 911 is actively installing
        coordinator.cancelTask(912)
        assertFalse("Cancelled task 912 must be removed immediately", coordinator.activeTasksFlow.value.containsKey(912))
        assertTrue("Active install 911 must remain intact", coordinator.activeTasksFlow.value[911]?.isInstalling == true)
        assertTrue("Waiting task 913 must remain intact", coordinator.activeTasksFlow.value[913]?.isWaitingForInstall == true)

        releaseFirstInstall.complete(Unit)
        val finishDeadline = System.currentTimeMillis() + 5_000L
        while (coordinator.activeTasksFlow.value.isNotEmpty() && System.currentTimeMillis() < finishDeadline) {
            delay(20)
        }

        assertTrue(coordinator.activeTasksFlow.value.isEmpty())
        assertEquals("Only 911 and 913 must be installed; cancelled 912 must be skipped", listOf(911, 913), installedIds.toList())
    }

    private fun createStubResources(): Resources {
        @Suppress("DEPRECATION")
        return object : Resources(null, null, null) {
            override fun getString(id: Int): String = "stub"
            override fun getString(id: Int, vararg formatArgs: Any?): String = "stub"
        }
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
            override fun getResources(): Resources = stubResources
        }
    }

    private class RecordingNotifier : AutoUpdateNotifier {
        var standardCount: Int? = null
        var abortedReason: AutoUpdateAbortReason? = null
        var summaryManualPackages: List<String>? = null

        override fun showUpdateNotification(num: Int) {
            standardCount = num
        }

        override fun showAutoUpdateSummaryNotification(
            updatedAppNames: List<String>,
            manualRequiredAppNames: List<String>
        ) = Unit

        override fun showAutoUpdateSummaryNotification(
            updatedAppNames: List<String>,
            manualRequiredAppNames: List<String>,
            manualRequiredPackageNames: List<String>
        ) {
            summaryManualPackages = manualRequiredPackageNames
        }

        override fun showAutoUpdateAbortedNotification(reason: AutoUpdateAbortReason) {
            abortedReason = reason
        }
    }

    private class FakeShizukuBridge(
        private val binderRunning: Boolean,
        private val permissionGranted: Boolean
    ) : ShizukuBridge {
        override fun isPackageInstalled() = true
        override fun pingBinder() = binderRunning
        override fun isPermissionGranted() = permissionGranted
        override fun requestPermission(requestCode: Int) = Unit
        override fun observeEvents(onPermissionResult: (Boolean) -> Unit, onBinderChanged: () -> Unit): () -> Unit = {}
        override suspend fun awaitPermissionResult(timeoutMs: Long) = permissionGranted
        override fun executeShizukuInstall(
            id: Int,
            packageName: String,
            parts: List<InstallPart>,
            allowDowngrade: Boolean
        ): Boolean {
            parts.forEach { it.openStream()?.use { stream -> stream.readBytes() } }
            return true
        }
    }
}
