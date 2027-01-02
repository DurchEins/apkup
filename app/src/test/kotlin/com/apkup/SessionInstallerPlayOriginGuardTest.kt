package com.apkup

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import com.apkup.data.ui.AppInstallStatus
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.InstallOrigin
import com.apkup.data.ui.InstallRecoveryAction
import com.apkup.data.ui.Link
import com.apkup.data.ui.UpdateFailure
import com.apkup.data.ui.resolveDirectRecoveryActions
import com.apkup.data.ui.resolveFailureGuidanceRes
import com.apkup.data.ui.resolveWikiUrlForInstallFailure
import com.apkup.data.ui.shouldShowReportIssueButton
import com.apkup.viewmodel.resolveInstallFailureSnackMessageRes
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.ApkMirrorResolver
import com.apkup.repository.RepoMappingManager
import com.apkup.util.ApkCompatibilityResult
import com.apkup.util.DownloadNotificationManager
import com.apkup.util.Downloader
import com.apkup.util.InstallLog
import com.apkup.util.InstallPart
import com.apkup.util.RootCommandOutput
import com.apkup.util.RootInstaller
import com.apkup.util.RootShellExecutor
import com.apkup.util.SessionInstaller
import com.apkup.util.ShizukuBridge
import com.apkup.util.SnackBar
import com.apkup.util.Stringer
import com.apkup.worker.DownloadCoordinator
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
class SessionInstallerPlayOriginGuardTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = UnconfinedTestDispatcher()
    private val installersToClose = mutableListOf<SessionInstaller>()
    private val coordinatorsToClose = mutableListOf<DownloadCoordinator>()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        coordinatorsToClose.forEach { it.close() }
        coordinatorsToClose.clear()
        installersToClose.forEach { it.close() }
        installersToClose.clear()
        Dispatchers.resetMain()
    }

    private class FakeShizukuBridge(
        private val ready: Boolean,
        private val onInstall: (String) -> Boolean = { true }
    ) : ShizukuBridge {
        var executeCalls = 0
        override fun isPackageInstalled(): Boolean = ready
        override fun pingBinder(): Boolean = ready
        override fun isPermissionGranted(): Boolean = ready
        override fun requestPermission(requestCode: Int) = Unit
        override fun observeEvents(
            onPermissionResult: (Boolean) -> Unit,
            onBinderChanged: () -> Unit
        ): () -> Unit = {}
        override suspend fun awaitPermissionResult(timeoutMs: Long): Boolean = ready
        override fun executeShizukuInstall(
            id: Int,
            packageName: String,
            parts: List<InstallPart>,
            allowDowngrade: Boolean
        ): Boolean {
            executeCalls++
            return onInstall(packageName)
        }
    }

    private class FakeRootShellExecutor(
        private val rootAvailable: Boolean,
        private val installSucceeds: Boolean = false
    ) : RootShellExecutor {
        override fun runCommand(command: String): RootCommandOutput {
            if (command == "id") {
                return if (rootAvailable) {
                    RootCommandOutput(0, "uid=0(root) gid=0(root)")
                } else {
                    RootCommandOutput(1, "su not found")
                }
            }
            return if (rootAvailable && installSucceeds) {
                RootCommandOutput(0, "Success")
            } else {
                RootCommandOutput(1, "generic root pm failure")
            }
        }

        override fun pipeToCommand(command: String, input: InputStream): RootCommandOutput {
            val bytesRead = input.readBytes().size
            return if (bytesRead >= 0) runCommand(command) else RootCommandOutput(1, "")
        }
    }

    private fun buildValidApkBytes(): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zos.write(byteArrayOf(1, 2, 3, 4))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("classes.dex"))
            zos.write(byteArrayOf(5, 6, 7, 8))
            zos.closeEntry()
        }
        return baos.toByteArray()
    }

    private fun validApkParts(): List<InstallPart> {
        val bytes = buildValidApkBytes()
        return listOf(
            InstallPart(name = "base.apk", sizeBytes = bytes.size.toLong()) {
                ByteArrayInputStream(bytes)
            }
        )
    }

    private fun writeBackupApk(name: String): File =
        File(tempFolder.newFolder("backup_${System.nanoTime()}"), name).apply {
            writeBytes(buildValidApkBytes())
        }

    @Suppress("DEPRECATION")
    private fun createStubResources(): Resources = object : Resources(null, null, null) {
        override fun getString(id: Int): String = "stub"
        override fun getString(id: Int, vararg formatArgs: Any?): String =
            if (id == R.string.install_failure_play_integrity_protected) {
                "${formatArgs.firstOrNull()} uses Google Play Integrity Protection and was blocked."
            } else {
                "stub"
            }
    }

    private fun createFakeContext(filesDir: File, cacheDir: File): Context {
        val stubResources = createStubResources()
        return object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = filesDir
            override fun getCacheDir(): File = cacheDir
            override fun getPackageName(): String = "com.apkup"
            override fun getResources(): Resources = stubResources
        }
    }

    private fun sampleUpdate(
        id: Int,
        pkg: String,
        name: String,
        origin: InstallOrigin
    ) = AppUpdate(
        name = name,
        packageName = pkg,
        version = "2.0.0",
        oldVersion = "1.0.0",
        versionCode = 200L,
        oldVersionCode = 100L,
        source = GitHubSource,
        link = Link.Url("https://releases.example.org/$pkg.apk"),
        id = id,
        installOrigin = origin
    )

    @Test
    fun `installParts blocks PackageInstaller fallback when Shizuku fails mid-install for Play Store app and suppresses fallback notice`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(true)
            recordOriginalInstallOriginIfAbsent("com.ai.venice", InstallOrigin.PLAY_STORE)
        }
        val installLog = InstallLog()
        val fallbackNotices = mutableListOf<Int>()
        val standardInstallerCalls = AtomicInteger(0)

        var emittedStatus: AppInstallStatus? = null
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            emittedStatus = installLog.status().first()
        }

        val shizuku = FakeShizukuBridge(ready = true) {
            throw RuntimeException("Shizuku binder died mid-install")
        }
        val installer = SessionInstaller(
            context = null,
            installLog = installLog,
            prefs = prefs,
            shizukuBridgeOverride = shizuku,
            packageInstallerFallbackOverride = { _, _, _ ->
                standardInstallerCalls.incrementAndGet()
                true
            },
            onFallbackNotice = { fallbackNotices += it },
            deviceSdkIntOverride = 35,
            targetSdkResolverOverride = { 35 }
        ).also { installersToClose += it }

        val result = installer.installParts(
            id = 101,
            packageName = "com.ai.venice",
            parts = validApkParts()
        )
        collector.join()

        assertFalse("installParts must abort when Shizuku fails for Play Store app", result)
        assertEquals(1, shizuku.executeCalls)
        assertEquals("PackageInstaller must NOT be called", 0, standardInstallerCalls.get())
        assertTrue("Generic Shizuku fallback notice must be suppressed", fallbackNotices.isEmpty())
        assertEquals(InstallFailureReason.PLAY_ORIGIN_FALLBACK_BLOCKED, emittedStatus?.failureReason)
        assertEquals("com.ai.venice", emittedStatus?.packageName)
        assertFalse(emittedStatus?.success ?: true)
        assertFalse(
            "Fallback user message must not misdiagnose as Pairip",
            emittedStatus?.userMessage.orEmpty().contains("Pairip", ignoreCase = true)
        )
    }

    @Test
    fun `installParts blocks PackageInstaller fallback when Root is unavailable or fails generically for Play Store app`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(false)
            useRootInstaller.put(true)
            recordOriginalInstallOriginIfAbsent("ai.x.grok", InstallOrigin.PLAY_STORE)
        }
        val installLog = InstallLog()
        val fallbackNotices = mutableListOf<Int>()
        val standardInstallerCalls = AtomicInteger(0)

        var emittedStatus: AppInstallStatus? = null
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            emittedStatus = installLog.status().first()
        }

        val installer = SessionInstaller(
            context = null,
            installLog = installLog,
            prefs = prefs,
            rootInstallerOverride = RootInstaller(FakeRootShellExecutor(rootAvailable = true, installSucceeds = false)),
            packageInstallerFallbackOverride = { _, _, _ ->
                standardInstallerCalls.incrementAndGet()
                true
            },
            onFallbackNotice = { fallbackNotices += it },
            deviceSdkIntOverride = 35,
            targetSdkResolverOverride = { 35 }
        ).also { installersToClose += it }

        val result = installer.installParts(
            id = 102,
            packageName = "ai.x.grok",
            parts = validApkParts()
        )
        collector.join()

        assertFalse("installParts must abort when Root falls back for Play Store app", result)
        assertEquals("PackageInstaller must NOT be called", 0, standardInstallerCalls.get())
        assertTrue("Generic Root fallback notice must be suppressed", fallbackNotices.isEmpty())
        assertEquals(InstallFailureReason.PLAY_ORIGIN_FALLBACK_BLOCKED, emittedStatus?.failureReason)
        assertEquals("ai.x.grok", emittedStatus?.packageName)
        assertFalse(
            "Fallback user message must not misdiagnose as Pairip",
            emittedStatus?.userMessage.orEmpty().contains("Pairip", ignoreCase = true)
        )
    }

    @Test
    fun `installParts allows PackageInstaller fallback when allowPlayOriginFallback is true`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(true)
            recordOriginalInstallOriginIfAbsent("com.ai.venice", InstallOrigin.PLAY_STORE)
        }
        val installLog = InstallLog()
        val fallbackNotices = mutableListOf<Int>()
        val standardInstallerCalls = AtomicInteger(0)

        var emittedStatus: AppInstallStatus? = null
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            emittedStatus = installLog.status().first()
        }

        val installer = SessionInstaller(
            context = null,
            installLog = installLog,
            prefs = prefs,
            shizukuBridgeOverride = FakeShizukuBridge(ready = false),
            packageInstallerFallbackOverride = { _, _, _ ->
                standardInstallerCalls.incrementAndGet()
                true
            },
            onFallbackNotice = { fallbackNotices += it },
            deviceSdkIntOverride = 35,
            targetSdkResolverOverride = { 35 }
        ).also { installersToClose += it }

        val result = installer.installParts(
            id = 103,
            packageName = "com.ai.venice",
            parts = validApkParts(),
            allowPlayOriginFallback = true
        )
        collector.join()

        assertTrue("Explicit allowPlayOriginFallback=true must allow standard installer", result)
        assertEquals(1, standardInstallerCalls.get())
        assertEquals(listOf(R.string.shizuku_fallback_not_running), fallbackNotices)
        assertTrue(emittedStatus?.success == true)
    }

    @Test
    fun `installParts leaves standard installer unchanged when neither Shizuku nor Root is configured`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(false)
            useRootInstaller.put(false)
            recordOriginalInstallOriginIfAbsent("com.ai.venice", InstallOrigin.PLAY_STORE)
        }
        val installLog = InstallLog()
        val standardInstallerCalls = AtomicInteger(0)

        val installer = SessionInstaller(
            context = null,
            installLog = installLog,
            prefs = prefs,
            packageInstallerFallbackOverride = { _, _, _ ->
                standardInstallerCalls.incrementAndGet()
                true
            },
            deviceSdkIntOverride = 35,
            targetSdkResolverOverride = { 35 }
        ).also { installersToClose += it }

        val result = installer.installParts(
            id = 104,
            packageName = "com.ai.venice",
            parts = validApkParts()
        )

        assertTrue("Standard-only users must not be blocked by Play-Origin fallback guard", result)
        assertEquals(1, standardInstallerCalls.get())
    }

    @Test
    fun `installParts allows PackageInstaller fallback for non-Play-Store app when Shizuku fails`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(true)
            recordOriginalInstallOriginIfAbsent("org.foss.app", InstallOrigin.FDROID)
        }
        val installLog = InstallLog()
        val fallbackNotices = mutableListOf<Int>()
        val standardInstallerCalls = AtomicInteger(0)

        val installer = SessionInstaller(
            context = null,
            installLog = installLog,
            prefs = prefs,
            shizukuBridgeOverride = FakeShizukuBridge(ready = false),
            packageInstallerFallbackOverride = { _, _, _ ->
                standardInstallerCalls.incrementAndGet()
                true
            },
            onFallbackNotice = { fallbackNotices += it },
            deviceSdkIntOverride = 35,
            targetSdkResolverOverride = { 35 }
        ).also { installersToClose += it }

        val result = installer.installParts(
            id = 105,
            packageName = "org.foss.app",
            parts = validApkParts()
        )

        assertTrue("Non-Play-Store apps must still fall back normally", result)
        assertEquals(1, standardInstallerCalls.get())
        assertEquals(listOf(R.string.shizuku_fallback_not_running), fallbackNotices)
    }

    @Test
    fun `executeRollbackInstall blocks PackageInstaller fallback when Shizuku fails for Play Store app`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(true)
            recordOriginalInstallOriginIfAbsent("com.ai.venice", InstallOrigin.PLAY_STORE)
        }
        val standardInstallerCalls = AtomicInteger(0)
        val shizuku = FakeShizukuBridge(ready = true) {
            throw RuntimeException("Shizuku rollback failed")
        }
        val installer = SessionInstaller(
            context = null,
            installLog = InstallLog(),
            prefs = prefs,
            shizukuBridgeOverride = shizuku,
            packageInstallerFallbackOverride = { _, _, _ ->
                standardInstallerCalls.incrementAndGet()
                true
            },
            deviceSdkIntOverride = 35,
            targetSdkResolverOverride = { 35 }
        ).also { installersToClose += it }

        val backupApk = writeBackupApk("base.apk")
        val rollback = installer.executeRollbackInstall(
            packageName = "com.ai.venice",
            backupTarget = backupApk
        )

        assertFalse("Rollback must fail instead of falling back to PackageInstaller", rollback.success)
        assertFalse(rollback.usedRoot)
        assertEquals("PackageInstaller must NOT be called during blocked rollback", 0, standardInstallerCalls.get())
        assertTrue(
            "Rollback details must mention Play Store origin protection: ${rollback.details}",
            rollback.details.contains("com.android.vending") && rollback.details.contains("Shizuku rollback failed")
        )
    }

    @Test
    fun `executeRollbackInstall blocks PackageInstaller fallback when Root is configured but unavailable for Play Store app`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(false)
            useRootInstaller.put(true)
            recordOriginalInstallOriginIfAbsent("ai.x.grok", InstallOrigin.PLAY_STORE)
        }
        val standardInstallerCalls = AtomicInteger(0)
        val installer = SessionInstaller(
            context = null,
            installLog = InstallLog(),
            prefs = prefs,
            rootInstallerOverride = RootInstaller(FakeRootShellExecutor(rootAvailable = false)),
            packageInstallerFallbackOverride = { _, _, _ ->
                standardInstallerCalls.incrementAndGet()
                true
            },
            deviceSdkIntOverride = 35,
            targetSdkResolverOverride = { 35 }
        ).also { installersToClose += it }

        val backupApk = writeBackupApk("base.apk")
        val rollback = installer.executeRollbackInstall(
            packageName = "ai.x.grok",
            backupTarget = backupApk
        )

        assertFalse("Rollback must fail instead of falling back to PackageInstaller", rollback.success)
        assertFalse(rollback.usedRoot)
        assertEquals("PackageInstaller must NOT be called during blocked Root rollback", 0, standardInstallerCalls.get())
        assertTrue(
            "Rollback details must mention Play Store origin protection: ${rollback.details}",
            rollback.details.contains("com.android.vending") && rollback.details.contains("Root")
        )
    }

    @Test
    fun `executeRollbackInstall allows standard installer when Shizuku and Root are disabled`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(false)
            useRootInstaller.put(false)
            recordOriginalInstallOriginIfAbsent("com.ai.venice", InstallOrigin.PLAY_STORE)
        }
        val standardInstallerCalls = AtomicInteger(0)
        val installer = SessionInstaller(
            context = null,
            installLog = InstallLog(),
            prefs = prefs,
            packageInstallerFallbackOverride = { _, _, _ ->
                standardInstallerCalls.incrementAndGet()
                true
            },
            deviceSdkIntOverride = 35,
            targetSdkResolverOverride = { 35 }
        ).also { installersToClose += it }

        val backupApk = writeBackupApk("base.apk")
        val rollback = installer.executeRollbackInstall(
            packageName = "com.ai.venice",
            backupTarget = backupApk
        )

        assertTrue("Standard-only rollback must remain unaffected", rollback.success)
        assertEquals(1, standardInstallerCalls.get())
    }

    @Test
    fun `executeRollbackInstall returns immediately on ShizukuPmFailureException without falling back to PackageInstaller`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(true)
            recordOriginalInstallOriginIfAbsent("org.foss.app", InstallOrigin.FDROID)
        }
        val standardInstallerCalls = AtomicInteger(0)
        val shizuku = FakeShizukuBridge(ready = true) {
            throw com.apkup.util.ShizukuPmFailureException(
                reason = InstallFailureReason.VERSION_DOWNGRADE,
                message = "Failure [INSTALL_FAILED_VERSION_DOWNGRADE]"
            )
        }
        val installer = SessionInstaller(
            context = null,
            installLog = InstallLog(),
            prefs = prefs,
            shizukuBridgeOverride = shizuku,
            packageInstallerFallbackOverride = { _, _, _ ->
                standardInstallerCalls.incrementAndGet()
                true
            },
            deviceSdkIntOverride = 35,
            targetSdkResolverOverride = { 35 }
        ).also { installersToClose += it }

        val backupApk = writeBackupApk("base.apk")
        val rollback = installer.executeRollbackInstall(
            packageName = "org.foss.app",
            backupTarget = backupApk
        )

        assertFalse("Shizuku pm failure must terminate rollback immediately", rollback.success)
        assertFalse(rollback.usedRoot)
        assertEquals(com.apkup.util.RollbackFailureReason.DOWNGRADE_BLOCKED, rollback.failureReason)
        assertTrue(rollback.details.contains("INSTALL_FAILED_VERSION_DOWNGRADE"))
        assertEquals("PackageInstaller must NOT be called after ShizukuPmFailureException", 0, standardInstallerCalls.get())
    }

    @Test
    fun `executeRollbackInstall still falls back to PackageInstaller on non-terminal Shizuku RuntimeException for non-Play app`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(true)
            recordOriginalInstallOriginIfAbsent("org.foss.app", InstallOrigin.FDROID)
        }
        val standardInstallerCalls = AtomicInteger(0)
        val shizuku = FakeShizukuBridge(ready = true) {
            throw RuntimeException("Shizuku binder disconnected")
        }
        val installer = SessionInstaller(
            context = null,
            installLog = InstallLog(),
            prefs = prefs,
            shizukuBridgeOverride = shizuku,
            packageInstallerFallbackOverride = { _, _, _ ->
                standardInstallerCalls.incrementAndGet()
                true
            },
            deviceSdkIntOverride = 35,
            targetSdkResolverOverride = { 35 }
        ).also { installersToClose += it }

        val backupApk = writeBackupApk("base.apk")
        val rollback = installer.executeRollbackInstall(
            packageName = "org.foss.app",
            backupTarget = backupApk
        )

        assertTrue("Non-terminal Shizuku exception should fall back for non-Play app", rollback.success)
        assertEquals(1, standardInstallerCalls.get())
    }

    @Test
    fun `DownloadCoordinator blocks Play Store fallback by default and forwards bypassPairipGuard as allowPlayOriginFallback`() = runBlocking {
        val baseDir = tempFolder.newFolder("coord_play_origin_base")
        val cacheDir = tempFolder.newFolder("coord_play_origin_cache")
        val fakeContext = createFakeContext(baseDir, cacheDir)

        val cleanApkBytes = buildValidApkBytes()
        val httpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(cleanApkBytes.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                    .build()
            }
            .build()

        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(true)
            recordOriginalInstallOriginIfAbsent("com.play.protected", InstallOrigin.PLAY_STORE)
            recordOriginalInstallOriginIfAbsent("com.play.confirmed", InstallOrigin.PLAY_STORE)
        }
        val standardInstallerCalls = mutableListOf<String>()
        val installLog = InstallLog()
        val installer = SessionInstaller(
            context = fakeContext,
            installLog = installLog,
            prefs = prefs,
            stringer = Stringer(fakeContext),
            shizukuBridgeOverride = FakeShizukuBridge(ready = true) {
                throw RuntimeException("Shizuku died after download")
            },
            packageInstallerFallbackOverride = { _, pkg, _ ->
                standardInstallerCalls += pkg
                true
            },
            deviceSdkIntOverride = 35,
            targetSdkResolverOverride = { 35 }
        ).also { installersToClose += it }

        val coordinator = DownloadCoordinator(
            context = fakeContext,
            downloader = Downloader(httpClient, httpClient),
            installer = installer,
            installLog = installLog,
            snackBar = SnackBar(),
            stringer = Stringer(fakeContext),
            prefs = prefs,
            apkMirrorResolver = ApkMirrorResolver(client = httpClient, minDelayMs = 0L),
            repoMappingManager = RepoMappingManager(context = null, prefs = prefs, gson = Gson()),
            notificationManager = DownloadNotificationManager(fakeContext),
            workSchedulerOverride = { _, _ -> },
            isNetworkAvailableOverride = { true },
            compatibilityCheckerOverride = { ApkCompatibilityResult(isCompatible = true) }
        ).also { coordinatorsToClose += it }

        // 1) Default (no bypassPairipGuard): Shizuku fails at install time -> blocked before PackageInstaller
        val blockedUpdate = sampleUpdate(
            id = 901,
            pkg = "com.play.protected",
            name = "Protected Play App",
            origin = InstallOrigin.PLAY_STORE
        )
        coordinator.executeDownloadAndInstall(blockedUpdate, bypassPairipGuard = false)

        assertTrue(
            "Standard installer must NOT be called without explicit bypassPairipGuard",
            standardInstallerCalls.isEmpty()
        )
        val tracked = withTimeout(5_000L) {
            coordinator.failedUpdatesFlow.first { it.containsKey("com.play.protected") }["com.play.protected"]
        }
        assertNotNull("Blocked Play-Origin fallback must be recorded as failure", tracked)
        assertEquals(InstallFailureReason.PLAY_ORIGIN_FALLBACK_BLOCKED, tracked!!.failure.reason)
        assertTrue("PLAY_ORIGIN_FALLBACK_BLOCKED must be retryable in batch", tracked.retryableInBatch)

        // 2) Explicit user confirmation via enqueue(..., bypassPairipGuard = true) -> forwarded to installParts
        val confirmedUpdate = sampleUpdate(
            id = 902,
            pkg = "com.play.confirmed",
            name = "Confirmed Play App",
            origin = InstallOrigin.PLAY_STORE
        )
        coordinator.enqueue(confirmedUpdate, saveOnly = false, bypassPairipGuard = true)
        coordinator.executeDownloadAndInstall(confirmedUpdate)

        assertEquals(listOf("com.play.confirmed"), standardInstallerCalls)
        assertNull(coordinator.failedUpdatesFlow.value["com.play.confirmed"])
    }

    @Test
    fun `PLAY_ORIGIN_FALLBACK_BLOCKED is separated from PLAY_INTEGRITY_PROTECTED with batch retry, Shizuku wiki, and direct recovery actions`() {
        val fallbackFailure = UpdateFailure(
            updateId = 1001,
            packageName = "com.example.playapp",
            appName = "Play App",
            sourceName = "APKMirror",
            reason = InstallFailureReason.PLAY_ORIGIN_FALLBACK_BLOCKED,
            userMessage = "Blocked standard installer fallback",
            technicalDetail = "Shizuku offline",
            retryCount = 3
        )
        val pairipFailure = fallbackFailure.copy(
            updateId = 1002,
            reason = InstallFailureReason.PLAY_INTEGRITY_PROTECTED
        )

        // Batch retryability & permanent security error classification
        assertFalse(fallbackFailure.isPermanentSecurityError)
        assertTrue(
            "PLAY_ORIGIN_FALLBACK_BLOCKED must allow batch retry after Shizuku/Root restart",
            fallbackFailure.isRetryableInBatch
        )
        assertFalse(
            "Real Pairip (PLAY_INTEGRITY_PROTECTED) must remain non-retryable in batch",
            pairipFailure.isRetryableInBatch
        )

        // Wiki URL & report issue suppression
        assertEquals(
            "https://github.com/DurchEins/apkup/wiki/Shizuku-&-Background-Installation",
            resolveWikiUrlForInstallFailure(fallbackFailure)
        )
        assertNull(resolveWikiUrlForInstallFailure(pairipFailure))
        assertFalse(
            "PLAY_ORIGIN_FALLBACK_BLOCKED must not show report issue button",
            shouldShowReportIssueButton(fallbackFailure)
        )
        assertFalse(shouldShowReportIssueButton(pairipFailure))

        // Direct recovery actions
        assertEquals(
            listOf(
                InstallRecoveryAction.OPEN_INSTALLER_SETTINGS,
                InstallRecoveryAction.OPEN_IN_PLAY_STORE
            ),
            resolveDirectRecoveryActions(
                reason = InstallFailureReason.PLAY_ORIGIN_FALLBACK_BLOCKED,
                packageName = "com.example.playapp"
            )
        )
        assertEquals(
            listOf(InstallRecoveryAction.OPEN_INSTALLER_SETTINGS),
            resolveDirectRecoveryActions(
                reason = InstallFailureReason.PLAY_ORIGIN_FALLBACK_BLOCKED,
                packageName = "invalid pkg"
            )
        )
        assertEquals(
            listOf(
                InstallRecoveryAction.OPEN_IN_PLAY_STORE,
                InstallRecoveryAction.IGNORE_APP
            ),
            resolveDirectRecoveryActions(
                reason = InstallFailureReason.PLAY_INTEGRITY_PROTECTED,
                packageName = "com.example.playapp"
            )
        )

        // Dedicated guidance & snackbar resources
        assertEquals(
            R.string.install_failure_guidance_play_origin_fallback,
            resolveFailureGuidanceRes(InstallFailureReason.PLAY_ORIGIN_FALLBACK_BLOCKED)
        )
        assertEquals(
            R.string.install_failure_guidance_play_integrity,
            resolveFailureGuidanceRes(InstallFailureReason.PLAY_INTEGRITY_PROTECTED)
        )
        assertEquals(
            R.string.install_failure_play_origin_fallback_blocked,
            resolveInstallFailureSnackMessageRes(InstallFailureReason.PLAY_ORIGIN_FALLBACK_BLOCKED)
        )
        assertEquals(
            R.string.install_failure_play_integrity_protected,
            resolveInstallFailureSnackMessageRes(InstallFailureReason.PLAY_INTEGRITY_PROTECTED)
        )
    }
}
