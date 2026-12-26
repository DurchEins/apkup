package com.apkup

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.InstallOrigin
import com.apkup.data.ui.Link
import com.apkup.data.ui.UpdateFailure
import com.apkup.data.ui.shouldShowReportIssueButton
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
import com.apkup.util.ApkCompatibilityResult
import com.apkup.util.AppJournal
import com.apkup.util.AutoUpdateAbortReason
import com.apkup.util.AutoUpdateNotifier
import com.apkup.util.Badger
import com.apkup.util.DownloadNotificationManager
import com.apkup.util.DownloadStorageManager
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
import com.apkup.util.formatAutoUpdateSummary
import com.apkup.util.play.PlayHttpClient
import com.apkup.viewmodel.UpdatesViewModel
import com.apkup.viewmodel.resolveInstallFailureSnackMessageRes
import com.apkup.worker.DownloadCoordinator
import com.apkup.worker.ShizukuAutoUpdateRunner
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
class PlayIntegrityEndToEndTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = UnconfinedTestDispatcher()
    private val coordinatorsToClose = mutableListOf<DownloadCoordinator>()
    private val installersToClose = mutableListOf<SessionInstaller>()
    private val viewModelsToClear = mutableListOf<ViewModel>()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        runBlocking {
            viewModelsToClear.forEach { it.viewModelScope.coroutineContext[Job]?.cancelAndJoin() }
        }
        viewModelsToClear.clear()
        coordinatorsToClose.forEach { it.close() }
        coordinatorsToClose.clear()
        installersToClose.forEach { it.close() }
        installersToClose.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun `evaluatePlayIntegrityGuard detects Root-offline, Shizuku-offline, and Both-offline for Play Store apps`() = runBlocking {
        val baseDir = tempFolder.newFolder("vm_base")
        val cacheDir = tempFolder.newFolder("vm_cache")
        val fakeContext = createFakeContext(baseDir, cacheDir)

        val playApp = sampleUpdate(id = 101, pkg = "com.play.bank", name = "Play Bank", origin = InstallOrigin.PLAY_STORE)
        val fossApp = sampleUpdate(id = 102, pkg = "org.foss.reader", name = "FOSS Reader", origin = InstallOrigin.FDROID)

        // 1) Root-only enabled, Root offline -> ROOT prompt for Play Store app only
        val rootOnlyPrefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(false)
            useRootInstaller.put(true)
            recordOriginalInstallOriginIfAbsent(playApp.packageName, InstallOrigin.PLAY_STORE)
            recordOriginalInstallOriginIfAbsent(fossApp.packageName, InstallOrigin.FDROID)
        }
        val rootOfflineVm = createUpdatesViewModel(
            context = fakeContext,
            prefs = rootOnlyPrefs,
            shizukuReady = false,
            rootAvailable = false
        )
        val rootPrompt = rootOfflineVm.evaluatePlayIntegrityGuard(listOf(playApp, fossApp))
        assertNotNull("Root-offline must trigger PlayIntegrityGuardPrompt for Play Store apps", rootPrompt)
        assertEquals(UpdatesViewModel.OfflineSilentInstallerType.ROOT, rootPrompt!!.offlineInstallerType)
        assertTrue(rootPrompt.hasRootOffline)
        assertFalse(rootPrompt.hasShizukuOffline)
        assertTrue(rootPrompt.hasOfflineSilentInstaller)
        assertEquals(listOf(playApp.packageName), rootPrompt.offlineSilentPlayApps.map { it.packageName })
        assertTrue(rootPrompt.hasSafeRemaining)

        // Non-Play-Store app alone should not trigger Root-offline prompt
        assertNull(rootOfflineVm.evaluatePlayIntegrityGuard(listOf(fossApp)))

        // 2) Root-only enabled, Root ready -> no prompt
        val rootReadyVm = createUpdatesViewModel(
            context = fakeContext,
            prefs = rootOnlyPrefs,
            shizukuReady = false,
            rootAvailable = true
        )
        assertNull(
            "Ready Root installer must not show offline warning",
            rootReadyVm.evaluatePlayIntegrityGuard(listOf(playApp))
        )

        // 3) Shizuku-only enabled, Shizuku offline -> SHIZUKU prompt
        val shizukuOnlyPrefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(true)
            useRootInstaller.put(false)
            recordOriginalInstallOriginIfAbsent(playApp.packageName, InstallOrigin.PLAY_STORE)
        }
        val shizukuOfflineVm = createUpdatesViewModel(
            context = fakeContext,
            prefs = shizukuOnlyPrefs,
            shizukuReady = false,
            rootAvailable = false
        )
        val shizukuPrompt = shizukuOfflineVm.evaluatePlayIntegrityGuard(listOf(playApp))
        assertNotNull(shizukuPrompt)
        assertEquals(UpdatesViewModel.OfflineSilentInstallerType.SHIZUKU, shizukuPrompt!!.offlineInstallerType)
        assertTrue(shizukuPrompt.hasShizukuOffline)
        assertFalse(shizukuPrompt.hasRootOffline)

        // 4) Both enabled, both offline -> BOTH prompt
        val bothPrefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(true)
            useRootInstaller.put(true)
            recordOriginalInstallOriginIfAbsent(playApp.packageName, InstallOrigin.PLAY_STORE)
        }
        val bothOfflineVm = createUpdatesViewModel(
            context = fakeContext,
            prefs = bothPrefs,
            shizukuReady = false,
            rootAvailable = false
        )
        val bothPrompt = bothOfflineVm.evaluatePlayIntegrityGuard(listOf(playApp))
        assertNotNull(bothPrompt)
        assertEquals(UpdatesViewModel.OfflineSilentInstallerType.BOTH, bothPrompt!!.offlineInstallerType)
        assertTrue(bothPrompt.hasShizukuOffline)
        assertTrue(bothPrompt.hasRootOffline)
    }

    @Test
    fun `DownloadCoordinator blocks staged Pairip APK, cleans stagingDir, logs journal, and reports PLAY_INTEGRITY_PROTECTED`() = runBlocking {
        val baseDir = tempFolder.newFolder("coord_pairip_base")
        val cacheDir = tempFolder.newFolder("coord_pairip_cache")
        val fakeContext = createFakeContext(baseDir, cacheDir)
        val journal = AppJournal.registerShared(AppJournal(tempFolder.newFolder("journal_pairip")))

        val pairipApkBytes = buildApkBytes(
            "AndroidManifest.xml" to byteArrayOf(1, 2, 3),
            "lib/arm64-v8a/libpairipcore.so" to byteArrayOf(0x7F, 0x45, 0x4C, 0x46)
        )
        val pairipAssetsApkBytes = buildApkBytes(
            "AndroidManifest.xml" to byteArrayOf(1, 2, 3),
            "assets/pairip/config.bin" to byteArrayOf(4, 5, 6)
        )

        val httpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val payload = if (chain.request().url.encodedPath.contains("assets")) {
                    pairipAssetsApkBytes
                } else {
                    pairipApkBytes
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(payload.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                    .build()
            }
            .build()

        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(true)
        }
        val installInvocations = AtomicInteger(0)
        val installLog = InstallLog()
        val installer = SessionInstaller(
            context = null,
            installLog = installLog,
            prefs = prefs,
            shizukuBridgeOverride = FakeShizukuBridge(ready = true) {
                installInvocations.incrementAndGet()
                true
            }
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

        val libPairipUpdate = sampleUpdate(
            id = 701,
            pkg = "com.example.pairiplib",
            name = "Pairip Lib App",
            url = "https://releases.example.org/pairip-lib.apk"
        )
        val assetsPairipUpdate = sampleUpdate(
            id = 702,
            pkg = "com.example.pairipassets",
            name = "Pairip Assets App",
            url = "https://releases.example.org/pairip-assets.apk"
        )

        coordinator.executeDownloadAndInstall(libPairipUpdate)
        coordinator.executeDownloadAndInstall(assetsPairipUpdate)

        assertEquals("SessionInstaller must never be invoked for blocked Pairip APKs", 0, installInvocations.get())

        for (u in listOf(libPairipUpdate, assetsPairipUpdate)) {
            val stagingDir = File(DownloadStorageManager.getDownloadDir(fakeContext), "download_staging_${u.id}")
            assertFalse("Staging dir for ${u.packageName} must be deleted", stagingDir.exists())
            val tracked = coordinator.failedUpdatesFlow.value[u.packageName]
            assertNotNull("Tracked failure must be recorded for ${u.packageName}", tracked)
            assertEquals(InstallFailureReason.PLAY_INTEGRITY_PROTECTED, tracked!!.failure.reason)
            assertFalse("PLAY_INTEGRITY_PROTECTED must not be retryable in batch", tracked.retryableInBatch)
        }
        assertTrue(
            "failedBatchUpdatesFlow must exclude PLAY_INTEGRITY_PROTECTED failures",
            coordinator.failedBatchUpdatesFlow.value.isEmpty()
        )
        assertTrue(
            "AppJournal must log Security entry for Pairip block",
            journal.entries().any { it.contains("Security") && it.contains("com.example.pairiplib") && it.contains("Pairip") }
        )
    }

    @Test
    fun `DownloadCoordinator honors explicit user override bypassPairipGuard without skipping integrity checks`() = runBlocking {
        val baseDir = tempFolder.newFolder("coord_override_base")
        val cacheDir = tempFolder.newFolder("coord_override_cache")
        val fakeContext = createFakeContext(baseDir, cacheDir)

        val pairipApkBytes = buildApkBytes(
            "AndroidManifest.xml" to byteArrayOf(1, 2, 3),
            "lib/arm64-v8a/libpairipcore.so" to byteArrayOf(0x7F, 0x45, 0x4C, 0x46)
        )
        val invalidApkBytes = buildApkBytes(
            "lib/arm64-v8a/libpairipcore.so" to byteArrayOf(0x7F, 0x45, 0x4C, 0x46)
            // Missing AndroidManifest.xml -> must still fail ApkIntegrityVerifier even with override!
        )

        val httpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val payload = if (chain.request().url.encodedPath.contains("invalid")) {
                    invalidApkBytes
                } else {
                    pairipApkBytes
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(payload.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                    .build()
            }
            .build()

        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(true)
        }
        val installedPackages = mutableListOf<String>()
        val installLog = InstallLog()
        val installer = SessionInstaller(
            context = null,
            installLog = installLog,
            prefs = prefs,
            shizukuBridgeOverride = FakeShizukuBridge(ready = true) { pkg ->
                installedPackages += pkg
                true
            }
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

        val validOverrideUpdate = sampleUpdate(
            id = 801,
            pkg = "com.example.overrideok",
            name = "Override OK",
            url = "https://releases.example.org/valid-pairip.apk"
        )
        coordinator.enqueue(validOverrideUpdate, saveOnly = false, bypassPairipGuard = true)
        coordinator.executeDownloadAndInstall(validOverrideUpdate)

        assertEquals(listOf("com.example.overrideok"), installedPackages)
        assertNull(coordinator.failedUpdatesFlow.value["com.example.overrideok"])

        // Even with bypassPairipGuard = true, invalid archive integrity check must still block
        val invalidOverrideUpdate = sampleUpdate(
            id = 802,
            pkg = "com.example.overridebad",
            name = "Override Bad",
            url = "https://releases.example.org/invalid-pairip.apk"
        )
        coordinator.executeDownloadAndInstall(invalidOverrideUpdate, bypassPairipGuard = true)
        val badTracked = coordinator.failedUpdatesFlow.value["com.example.overridebad"]
        assertNotNull(badTracked)
        assertEquals(InstallFailureReason.INTEGRITY_INVALID_ARCHIVE, badTracked!!.failure.reason)
        assertEquals(listOf("com.example.overrideok"), installedPackages)
    }

    @Test
    fun `ShizukuAutoUpdateRunner separates pre-download and post-download Pairip skips from manual failures`() = runBlocking {
        val tempDir = tempFolder.newFolder("auto_pairip_runner")
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(true)
            autoInstallUpdates.put(true)
        }
        val cleanApkBytes = buildApkBytes(
            "AndroidManifest.xml" to byteArrayOf(1, 2, 3),
            "classes.dex" to byteArrayOf(9, 9, 9)
        )
        val pairipApkBytes = buildApkBytes(
            "AndroidManifest.xml" to byteArrayOf(1, 2, 3),
            "lib/arm64-v8a/libpairipcore.so" to byteArrayOf(0x7F, 0x45, 0x4C, 0x46)
        )
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val payload = if (chain.request().url.encodedPath.contains("post-pairip")) {
                    pairipApkBytes
                } else {
                    cleanApkBytes
                }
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
        val installed = mutableListOf<String>()
        val installer = SessionInstaller(
            context = null,
            installLog = InstallLog(),
            prefs = prefs,
            shizukuBridgeOverride = FakeShizukuBridge(ready = true) { pkg ->
                installed += pkg
                pkg == "org.clean.ok"
            }
        ).also { installersToClose += it }
        val notifier = CapturingAutoUpdateNotifier()
        val runner = ShizukuAutoUpdateRunner(
            storageBaseDir = tempDir,
            prefs = prefs,
            downloader = downloader,
            apkMirrorResolver = ApkMirrorResolver(client = okHttp, minDelayMs = 0L),
            installer = installer,
            notification = notifier,
            pairipProtectedChecker = { pkg, staged ->
                pkg == "com.pre.pairip" ||
                    com.apkup.util.PlayIntegrityProtectionDetector.hasPairipProtection(staged)
            }
        )

        val updates = listOf(
            sampleUpdate(id = 901, pkg = "org.clean.ok", name = "Clean OK", url = "https://releases.example.org/clean-ok.apk"),
            sampleUpdate(id = 902, pkg = "org.clean.fail", name = "Clean Fail", url = "https://releases.example.org/clean-fail.apk"),
            sampleUpdate(id = 903, pkg = "com.pre.pairip", name = "Pre Pairip", url = "https://releases.example.org/pre-pairip.apk"),
            sampleUpdate(id = 904, pkg = "com.post.pairip", name = "Post Pairip", url = "https://releases.example.org/post-pairip.apk")
        )

        val summary = runner.execute(updates)

        assertEquals(listOf("org.clean.ok"), summary.updatedPackages)
        assertEquals(listOf("org.clean.fail"), summary.manualRequiredPackages)
        assertEquals(listOf("com.pre.pairip", "com.post.pairip"), summary.pairipSkippedPackages)
        assertFalse(
            "Post-download Pairip staging dir must be deleted",
            File(tempDir, "download_staging_904").exists()
        )
        assertEquals(listOf("org.clean.ok", "org.clean.fail"), installed)

        assertEquals(listOf("Clean OK"), notifier.lastUpdated)
        assertEquals(listOf("Clean Fail"), notifier.lastManual)
        assertEquals(listOf("org.clean.fail"), notifier.lastManualPackages)
        assertEquals(listOf("Pre Pairip", "Post Pairip"), notifier.lastPairipSkipped)
    }

    @Test
    fun `formatAutoUpdateSummary formats pure Pairip skips and mixed results on a separate Play Integrity line`() {
        // Pure Pairip skips (no updated apps, no manual failures)
        val purePairip = formatAutoUpdateSummary(
            updatedAppNames = emptyList(),
            manualRequiredAppNames = emptyList(),
            completeTitle = "Complete",
            partialTitle = "Partial",
            completeDescProvider = { "$it updated" },
            partialDescProvider = { u, m -> "$u updated • $m manual" },
            updatedListProvider = { "Updated: $it" },
            manualReadyListProvider = { "Ready: $it" },
            pairipSkippedAppNames = listOf("Venice AI", "Grok"),
            pairipOnlyTitle = "Google Play update required",
            pairipOnlyDescProvider = { "$it app(s) skipped due to Play Integrity" },
            pairipSkippedListProvider = { "Skipped (Play Integrity — Google Play): $it" }
        )
        assertNotNull(purePairip)
        assertEquals("Google Play update required", purePairip!!.title)
        assertEquals("2 app(s) skipped due to Play Integrity", purePairip.contentText)
        assertTrue(purePairip.bigText.contains("Skipped (Play Integrity — Google Play): Venice AI, Grok"))
        assertFalse(purePairip.bigText.contains("Ready:"))

        // Updated + Pairip only (no manual failures)
        val updatedPlusPairip = formatAutoUpdateSummary(
            updatedAppNames = listOf("NewPipe"),
            manualRequiredAppNames = emptyList(),
            completeTitle = "Complete",
            partialTitle = "Background updates completed",
            completeDescProvider = { "$it updated" },
            partialDescProvider = { u, m -> "$u updated • $m manual" },
            updatedListProvider = { "Updated: $it" },
            manualReadyListProvider = { "Ready: $it" },
            pairipSkippedAppNames = listOf("Venice AI"),
            partialPairipDescProvider = { u, p -> "$u updated • $p require Google Play" },
            pairipSkippedListProvider = { "Skipped (Play Integrity — Google Play): $it" }
        )
        assertNotNull(updatedPlusPairip)
        assertEquals("Background updates completed", updatedPlusPairip!!.title)
        assertEquals("1 updated • 1 require Google Play", updatedPlusPairip.contentText)
        assertTrue(updatedPlusPairip.bigText.contains("Updated: NewPipe"))
        assertTrue(updatedPlusPairip.bigText.contains("Skipped (Play Integrity — Google Play): Venice AI"))
        assertFalse(updatedPlusPairip.bigText.contains("Ready:"))

        // Updated + Manual + Pairip
        val mixed = formatAutoUpdateSummary(
            updatedAppNames = listOf("NewPipe"),
            manualRequiredAppNames = listOf("Signal"),
            completeTitle = "Complete",
            partialTitle = "Background updates completed",
            completeDescProvider = { "$it updated" },
            partialDescProvider = { u, m -> "$u updated • $m manual" },
            updatedListProvider = { "Updated: $it" },
            manualReadyListProvider = { "Ready: $it" },
            pairipSkippedAppNames = listOf("Venice AI"),
            pairipSkippedListProvider = { "Skipped (Play Integrity — Google Play): $it" }
        )
        assertNotNull(mixed)
        assertTrue(mixed!!.bigText.contains("Updated: NewPipe"))
        assertTrue(mixed.bigText.contains("Ready: Signal"))
        assertTrue(mixed.bigText.contains("Skipped (Play Integrity — Google Play): Venice AI"))
    }

    @Test
    fun `PLAY_INTEGRITY_PROTECTED failure is non-retryable, suppresses report-issue, and maps snackbar string`() {
        val failure = UpdateFailure(
            updateId = 42,
            packageName = "com.ai.venice",
            appName = "Venice AI",
            sourceName = "Play",
            reason = InstallFailureReason.PLAY_INTEGRITY_PROTECTED,
            userMessage = "Blocked",
            technicalDetail = "Pairip detected",
            retryCount = 3
        )
        assertFalse(failure.isRetryableInBatch)
        assertFalse(shouldShowReportIssueButton(failure))
        assertEquals(
            R.string.install_failure_play_integrity_protected,
            resolveInstallFailureSnackMessageRes(InstallFailureReason.PLAY_INTEGRITY_PROTECTED)
        )
    }

    private fun createUpdatesViewModel(
        context: Context,
        prefs: Prefs,
        shizukuReady: Boolean,
        rootAvailable: Boolean
    ): UpdatesViewModel {
        val okHttp = OkHttpClient.Builder().build()
        val gson = Gson()
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        val apkMirrorService = Retrofit.Builder()
            .baseUrl("https://www.apkmirror.com")
            .client(okHttp)
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
            .create(ApkMirrorService::class.java)
        val appsRepository = AppsRepository(context = context, prefs = prefs)
        val apkMirrorRepo = ApkMirrorRepository(apkMirrorService, context.packageManager, okHttp)
        val playRepo = PlayRepository(
            context,
            PlayHttpClient(Cache(tempFolder.newFolder("play_cache_${System.nanoTime()}"), 1024L * 1024L)),
            gson,
            prefs
        )
        val githubRepo = GitHubRepository(context, okHttp, gson, prefs, mappingManager)
        val gitlabRepo = GitLabRepository(context, okHttp, gson, prefs, mappingManager)
        val izzyRepo = IzzyOnDroidRepository(context, okHttp, gson, prefs, mappingManager)
        val updatesRepository = UpdatesRepository(
            appsRepository = appsRepository,
            apkMirrorRepository = apkMirrorRepo,
            playRepository = playRepo,
            gitHubRepository = githubRepo,
            gitLabRepository = gitlabRepo,
            izzyOnDroidRepository = izzyRepo,
            prefs = prefs,
            repoMappingManager = mappingManager
        )
        val installLog = InstallLog()
        val rootShellExecutor = object : RootShellExecutor {
            override fun runCommand(command: String): RootCommandOutput = if (rootAvailable) {
                RootCommandOutput(exitCode = 0, output = "uid=0(root)")
            } else {
                RootCommandOutput(exitCode = 1, output = "su not found")
            }

            override fun pipeToCommand(command: String, input: java.io.InputStream): RootCommandOutput =
                runCommand(command)
        }
        val installer = SessionInstaller(
            context = null,
            installLog = installLog,
            prefs = prefs,
            shizukuBridgeOverride = FakeShizukuBridge(ready = shizukuReady),
            rootInstallerOverride = RootInstaller(shellExecutor = rootShellExecutor)
        ).also { installersToClose += it }
        return UpdatesViewModel(
            updatesRepository = updatesRepository,
            downloader = Downloader(okHttp, okHttp),
            installer = installer,
            prefs = prefs,
            snackBar = SnackBar(),
            stringer = Stringer(context),
            badger = Badger(),
            installLog = installLog,
            context = context
        ).also { viewModelsToClear += it }
    }

    private fun sampleUpdate(
        id: Int,
        pkg: String,
        name: String,
        url: String = "https://releases.example.org/$pkg.apk",
        origin: InstallOrigin = InstallOrigin.UNKNOWN
    ) = AppUpdate(
        name = name,
        packageName = pkg,
        version = "2.0.0",
        oldVersion = "1.0.0",
        versionCode = 200L,
        oldVersionCode = 100L,
        source = GitHubSource,
        link = Link.Url(url),
        id = id,
        installOrigin = origin
    )

    private fun buildApkBytes(vararg entries: Pair<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((name, bytes) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    @Suppress("DEPRECATION")
    private fun createStubResources(): Resources = object : Resources(null, null, null) {
        override fun getString(id: Int): String = "stub"
        override fun getString(id: Int, vararg formatArgs: Any?): String = "stub"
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

    private class FakeShizukuBridge(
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
            parts.forEach { part -> part.openStream()?.use { stream -> stream.readBytes() } }
            return installHandler(packageName)
        }
    }

    private class CapturingAutoUpdateNotifier : AutoUpdateNotifier {
        var lastStandardCount: Int? = null
        var lastUpdated: List<String>? = null
        var lastManual: List<String>? = null
        var lastManualPackages: List<String>? = null
        var lastPairipSkipped: List<String>? = null

        override fun showUpdateNotification(num: Int) {
            lastStandardCount = num
        }

        override fun showAutoUpdateSummaryNotification(
            updatedAppNames: List<String>,
            manualRequiredAppNames: List<String>
        ) {
            lastUpdated = updatedAppNames
            lastManual = manualRequiredAppNames
        }

        override fun showAutoUpdateSummaryNotification(
            updatedAppNames: List<String>,
            manualRequiredAppNames: List<String>,
            manualRequiredPackageNames: List<String>
        ) {
            lastUpdated = updatedAppNames
            lastManual = manualRequiredAppNames
            lastManualPackages = manualRequiredPackageNames
        }

        override fun showAutoUpdateSummaryNotification(
            updatedAppNames: List<String>,
            manualRequiredAppNames: List<String>,
            manualRequiredPackageNames: List<String>,
            pairipSkippedAppNames: List<String>
        ) {
            lastUpdated = updatedAppNames
            lastManual = manualRequiredAppNames
            lastManualPackages = manualRequiredPackageNames
            lastPairipSkipped = pairipSkippedAppNames
        }

        override fun showAutoUpdateAbortedNotification(reason: AutoUpdateAbortReason) = Unit
    }
}
