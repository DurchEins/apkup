package com.apkup

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.content.res.Resources
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.apkup.appfunctions.AgentAutomationPolicy
import com.apkup.appfunctions.ApkUpAgentException
import com.apkup.appfunctions.ApkUpAppFunctionExecutor
import com.apkup.automation.AutomationInstallPreflight
import com.apkup.automation.AutomationInstallWorker
import com.apkup.data.ui.ApkMirrorSource
import com.apkup.data.ui.AppInstallStatus
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.FailurePersistenceSanitizer
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.Link
import com.apkup.data.ui.OpenFailureDetailsOutcome
import com.apkup.data.ui.OpenFailureDetailsRequest
import com.apkup.data.ui.UpdateCheckResult
import com.apkup.data.ui.UpdateFailure
import com.apkup.data.ui.resolveOpenFailureDetailsOutcome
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
import com.apkup.ui.activity.NotificationActionGate
import com.apkup.util.Badger
import com.apkup.util.DownloadNotificationManager
import com.apkup.util.Downloader
import com.apkup.util.InstallLog
import com.apkup.util.SessionInstaller
import com.apkup.util.SnackBar
import com.apkup.util.Stringer
import com.apkup.util.play.PlayHttpClient
import com.apkup.viewmodel.UpdatesViewModel
import com.apkup.worker.DownloadCoordinator
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.Cache
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class StatefulPersistentFailureDetailsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val coordinatorsToClose = mutableListOf<DownloadCoordinator>()
    private val installersToClose = mutableListOf<SessionInstaller>()
    private val viewModelsToClear = mutableListOf<ViewModel>()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        NotificationActionGate.clearForTests()
    }

    @After
    fun tearDown() {
        NotificationActionGate.clearForTests()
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

    @Suppress("DEPRECATION")
    private fun createFakeContext(name: String): Context {
        val baseDir = tempFolder.newFolder("${name}_files")
        val cacheDir = tempFolder.newFolder("${name}_cache")
        val stubResources = object : Resources(null, null, null) {
            override fun getString(id: Int): String = "stub_$id"
            override fun getString(id: Int, vararg formatArgs: Any?): String = "stub_$id"
        }
        return object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = baseDir
            override fun getCacheDir(): File = cacheDir
            override fun getExternalFilesDir(type: String?): File = File(baseDir, type ?: "ext").apply { mkdirs() }
            override fun getSystemService(name: String): Any? = null
            override fun getPackageManager(): PackageManager? = null
            override fun getResources(): Resources = stubResources
        }
    }

    private fun createCoordinator(
        context: Context,
        prefs: Prefs,
        installLog: InstallLog = InstallLog(),
        clock: () -> Long = System::currentTimeMillis
    ): DownloadCoordinator {
        val okHttp = OkHttpClient.Builder().build()
        val installer = SessionInstaller(context = null, installLog = installLog, prefs = prefs).also {
            installersToClose += it
        }
        return DownloadCoordinator(
            context = context,
            downloader = Downloader(okHttp, okHttp),
            installer = installer,
            installLog = installLog,
            snackBar = SnackBar(),
            stringer = Stringer(context),
            prefs = prefs,
            apkMirrorResolver = ApkMirrorResolver(client = okHttp, minDelayMs = 0L),
            repoMappingManager = RepoMappingManager(context = null, prefs = prefs, gson = Gson()),
            notificationManager = DownloadNotificationManager(context),
            workSchedulerOverride = { _, _ -> },
            clock = clock
        ).also { coordinatorsToClose += it }
    }

    private fun createUpdatesViewModel(
        context: Context,
        prefs: Prefs,
        coordinator: DownloadCoordinator,
        installLog: InstallLog = InstallLog()
    ): Pair<UpdatesViewModel, UpdatesRepository> {
        val okHttp = OkHttpClient.Builder().build()
        val gson = Gson()
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        val installer = SessionInstaller(context = null, installLog = installLog, prefs = prefs).also {
            installersToClose += it
        }
        val appsRepo = AppsRepository(context = context, prefs = prefs)
        val apkMirrorService = Retrofit.Builder()
            .client(okHttp)
            .baseUrl("https://www.apkmirror.com")
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
            .create(ApkMirrorService::class.java)
        val updatesRepo = UpdatesRepository(
            appsRepository = appsRepo,
            apkMirrorRepository = ApkMirrorRepository(apkMirrorService, context.packageManager, okHttp),
            playRepository = PlayRepository(
                context,
                PlayHttpClient(Cache(tempFolder.newFolder("play_cache_${System.nanoTime()}"), 1024L * 1024L)),
                gson,
                prefs
            ),
            izzyOnDroidRepository = IzzyOnDroidRepository(context, okHttp, gson, prefs, mappingManager),
            gitHubRepository = GitHubRepository(context, okHttp, gson, prefs, mappingManager),
            gitLabRepository = GitLabRepository(context, okHttp, gson, prefs, mappingManager),
            prefs = prefs,
            repoMappingManager = mappingManager
        )
        val vm = UpdatesViewModel(
            updatesRepository = updatesRepo,
            installer = installer,
            prefs = prefs,
            badger = Badger(),
            downloader = Downloader(okHttp, okHttp),
            snackBar = SnackBar(),
            stringer = Stringer(context),
            installLog = installLog,
            context = context,
            apkMirrorResolver = ApkMirrorResolver(client = okHttp, minDelayMs = 0L),
            downloadCoordinator = coordinator
        ).also { viewModelsToClear += it }
        return vm to updatesRepo
    }

    private suspend fun awaitCondition(timeoutMs: Long = 3_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            delay(15)
        }
    }

    @Test
    fun `UpdatesViewModel retains pending open failure request without active collector and supports safe consumption`() {
        val ctx = createFakeContext("stateful_vm")
        val prefs = Prefs(InMemoryPrefsBackend())
        val coordinator = createCoordinator(ctx, prefs)
        val (vm, _) = createUpdatesViewModel(ctx, prefs, coordinator)

        assertNull(vm.pendingOpenFailureDetailsRequest.value)

        // Request emitted before UpdatesScreen is composed (cold start or non-Updates tab)
        vm.requestOpenFailureDetails(packageName = "  com.example.signal  ", updateId = 42)
        val first = vm.pendingOpenFailureDetailsRequest.value
        assertNotNull(first)
        assertEquals("com.example.signal", first!!.packageName)
        assertEquals(42, first.updateId)

        // Newer request replaces older request with a distinct requestId
        vm.requestOpenFailureDetails(packageName = "com.example.signal", updateId = 42)
        val second = vm.pendingOpenFailureDetailsRequest.value
        assertNotNull(second)
        assertNotEquals(first.requestId, second!!.requestId)

        // Consuming the stale request must NOT clear the newer request
        vm.consumePendingOpenFailureDetailsRequest(first)
        assertEquals(second, vm.pendingOpenFailureDetailsRequest.value)

        // Consuming the active request clears it
        vm.consumePendingOpenFailureDetailsRequest(second)
        assertNull(vm.pendingOpenFailureDetailsRequest.value)
    }

    @Test
    fun `persisted failures from SessionInstaller and AutomationInstallWorker survive process restart`() = runBlocking {
        val sharedBackend = InMemoryPrefsBackend()
        val nowMs = 1_750_000_000_000L
        val ctx1 = createFakeContext("restart_1")
        val prefs1 = Prefs(sharedBackend)
        val installLog1 = InstallLog()
        val coordinator1 = createCoordinator(ctx1, prefs1, installLog1, clock = { nowMs })
        awaitCondition { installLog1.statusSubscriberCount() > 0 }

        // 1. SessionInstaller permission failure emitted via InstallLog
        installLog1.emitStatus(
            AppInstallStatus(
                success = false,
                id = 701,
                failureReason = InstallFailureReason.INSTALL_PERMISSION_REQUIRED,
                packageName = "com.example.perm",
                appName = "Perm App",
                userMessage = "Install unknown apps permission required",
                technicalDetail = "REQUEST_INSTALL_PACKAGES denied",
                timestampMs = nowMs
            )
        )
        awaitCondition { coordinator1.failedUpdatesFlow.value.containsKey("com.example.perm") }

        // 2. AutomationInstallWorker preflight failure
        AutomationInstallWorker.executeInstall(
            packageName = "com.example.auto",
            isInstallAllowed = { false },
            requestInstall = { error("not called") },
            appJournal = null,
            onNotifyFailure = { _, _, _, _ -> },
            onRecordFailure = { pkg, appName, status, msg ->
                coordinator1.recordAutomationFailure(
                    packageName = pkg,
                    appName = appName,
                    status = status,
                    message = msg,
                    timestampMs = nowMs + 100L
                )
            }
        )
        assertTrue(coordinator1.failedUpdatesFlow.value.containsKey("com.example.auto"))
        coordinator1.close()

        // Simulate process restart with a brand-new Prefs + DownloadCoordinator reading the same backend
        val ctx2 = createFakeContext("restart_2")
        val prefs2 = Prefs(sharedBackend)
        val coordinator2 = createCoordinator(ctx2, prefs2, clock = { nowMs + 5_000L })

        val restored = coordinator2.failedUpdatesFlow.value
        assertEquals(setOf("com.example.perm", "com.example.auto"), restored.keys)
        assertEquals(
            InstallFailureReason.INSTALL_PERMISSION_REQUIRED,
            restored.getValue("com.example.perm").failure.reason
        )
        assertEquals(
            InstallFailureReason.INSTALL_BLOCKED,
            restored.getValue("com.example.auto").failure.reason
        )
        assertEquals(
            "AUTOMATION_STATUS: DENIED",
            restored.getValue("com.example.auto").failure.technicalDetail
        )
    }

    @Test
    fun `ApkUpAppFunctionExecutor records DENIED, INVALID_ARGUMENT, NOT_FOUND, and BROWSER_REQUIRED into DownloadCoordinator`() = runBlocking {
        val ctx = createFakeContext("executor_preflight")
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            agentAutomationMasterEnabled.put(true)
            agentAutomationInstallOnCommandEnabled.put(true)
            broadcastAutomationEnabled.put(true)
            directApkMirrorDownloads.put(false)
        }
        val coordinator = createCoordinator(ctx, prefs)
        val (_, updatesRepo) = createUpdatesViewModel(ctx, prefs, coordinator)
        val appsRepo = AppsRepository(context = ctx, prefs = prefs)

        val browserUpdate = AppUpdate(
            id = 801,
            name = "Browser App",
            packageName = "com.example.browser",
            version = "2.0.0",
            oldVersion = "1.0.0",
            versionCode = 20L,
            oldVersionCode = 10L,
            source = ApkMirrorSource,
            link = Link.Url("https://www.apkmirror.com/apk/example/browser-app/?token=secret123")
        )
        val pairipUpdate = AppUpdate(
            id = 802,
            name = "Pairip App",
            packageName = "com.example.pairip",
            version = "3.0.0",
            oldVersion = "2.0.0",
            versionCode = 30L,
            oldVersionCode = 20L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/pairip/releases/download/v3/app.apk")
        )
        updatesRepo.saveSnapshotToCache(
            UpdateCheckResult(
                updates = listOf(browserUpdate, pairipUpdate),
                successfulRequests = 1,
                failedRequests = 0,
                totalApps = 2
            )
        )
        val installed = listOf(
            AppInstalled("Browser App", "com.example.browser", "1.0.0", 10L),
            AppInstalled("Pairip App", "com.example.pairip", "2.0.0", 20L)
        )

        val executor = ApkUpAppFunctionExecutor(
            prefs = prefs,
            policy = AgentAutomationPolicy(prefs),
            updatesRepository = updatesRepo,
            appsRepository = appsRepo,
            downloadCoordinator = coordinator,
            installPreflight = AutomationInstallPreflight(
                canRequestPackageInstallsProvider = { false },
                isSilentInstallerConfiguredProvider = { false },
                isSilentInstallerReadyProvider = { false }
            ),
            installedAppsOverride = { Result.success(installed) },
            pairipProtectedChecker = { pkg -> pkg == "com.example.pairip" }
        )

        // INVALID_ARGUMENT
        val invalidErr = runCatching { executor.requestUpdateInstall("not a valid pkg") }.exceptionOrNull()
        assertTrue(invalidErr is ApkUpAgentException.InvalidArgument)
        assertEquals(
            InstallFailureReason.INVALID_PACKAGE,
            coordinator.failedUpdatesFlow.value["not a valid pkg"]?.failure?.reason
        )

        // NOT_FOUND
        val notFoundErr = runCatching { executor.requestUpdateInstall("com.example.missing") }.exceptionOrNull()
        assertTrue(notFoundErr is ApkUpAgentException.NotFound)
        assertEquals(
            "AUTOMATION_STATUS: NOT_FOUND",
            coordinator.failedUpdatesFlow.value["com.example.missing"]?.failure?.technicalDetail
        )

        // DENIED (Pairip)
        val pairipErr = runCatching { executor.requestUpdateInstall("com.example.pairip") }.exceptionOrNull()
        assertTrue(pairipErr is ApkUpAgentException.Denied)
        val pairipTracked = coordinator.failedUpdatesFlow.value["com.example.pairip"]
        assertNotNull(pairipTracked)
        assertEquals(InstallFailureReason.PLAY_INTEGRITY_PROTECTED, pairipTracked!!.failure.reason)
        assertFalse(pairipTracked.retryableInBatch)

        // BROWSER_REQUIRED
        val browserResult = executor.requestUpdateInstall("com.example.browser")
        assertEquals("BROWSER_REQUIRED", browserResult.status)
        val browserTracked = coordinator.failedUpdatesFlow.value["com.example.browser"]
        assertNotNull(browserTracked)
        assertEquals("Browser App", browserTracked!!.failure.appName)
        assertEquals("AUTOMATION_STATUS: BROWSER_REQUIRED", browserTracked.failure.technicalDetail)
        assertFalse(browserTracked.retryableInBatch)

        // Verify query token was stripped in persisted storage
        val persistedBrowser = prefs.readPersistedUpdateFailuresSafe().first { it.packageName == "com.example.browser" }
        assertEquals("https://www.apkmirror.com/apk/example/browser-app/", persistedBrowser.fallbackUrl)
    }

    @Test
    fun `persisted failures are automatically cleaned up on install success, uninstall, external update, and sheet dismiss`() = runBlocking {
        val sharedBackend = InMemoryPrefsBackend()
        val nowMs = 1_750_000_000_000L
        val ctx = createFakeContext("cleanup")
        val prefs = Prefs(sharedBackend)
        val installLog = InstallLog()
        val coordinator = createCoordinator(ctx, prefs, installLog, clock = { nowMs })
        val (vm, _) = createUpdatesViewModel(ctx, prefs, coordinator, installLog)
        awaitCondition { installLog.statusSubscriberCount() > 0 }

        listOf("com.example.success", "com.example.uninstalled", "com.example.external", "com.example.dismissed").forEach { pkg ->
            coordinator.recordAutomationFailure(
                packageName = pkg,
                status = "DENIED",
                message = "Denied $pkg",
                timestampMs = nowMs
            )
        }
        assertEquals(4, prefs.readPersistedUpdateFailuresSafe(nowMs).size)

        // 1. In-app install success
        installLog.emitStatus(
            AppInstallStatus(success = true, id = 0, snack = false, packageName = "com.example.success")
        )
        awaitCondition { !coordinator.failedUpdatesFlow.value.containsKey("com.example.success") }
        assertFalse(prefs.readPersistedUpdateFailuresSafe(nowMs).any { it.packageName == "com.example.success" })

        // 2. Package uninstalled
        vm.onPackageUninstalled("com.example.uninstalled").join()
        assertFalse(prefs.readPersistedUpdateFailuresSafe(nowMs).any { it.packageName == "com.example.uninstalled" })

        // 3. Package externally updated
        vm.onPackageExternallyUpdated("com.example.external").join()
        assertFalse(prefs.readPersistedUpdateFailuresSafe(nowMs).any { it.packageName == "com.example.external" })

        // 4. User dismisses failure in sheet
        vm.dismissFailure("com.example.dismissed")
        assertTrue(prefs.readPersistedUpdateFailuresSafe(nowMs).isEmpty())
    }

    @Test
    fun `persistence enforces max count, retention TTL, sanitization, and safe recovery from corrupt JSON`() {
        val backend = InMemoryPrefsBackend()
        val prefs = Prefs(backend)
        val baseMs = 1_750_000_000_000L

        // 1. Sanitization strips raw stacktraces, private paths, and tokens
        val rawFailure = UpdateFailure(
            updateId = 1,
            packageName = "com.example.sanitize",
            appName = "Sanitize App",
            sourceName = "GitHub",
            reason = InstallFailureReason.GENERIC,
            userMessage = "Failed with Authorization: Bearer supersecrettoken12345 at /data/user/0/com.apkup/cache/app.apk",
            technicalDetail = "IOException: token=abc123xyz at /storage/emulated/0/Android/data/com.apkup/files/x.apk\n" +
                "\tat com.apkup.worker.DownloadCoordinator.run(DownloadCoordinator.kt:123)\n" +
                "\t... 12 more",
            fallbackUrl = "https://www.apkmirror.com/apk/test/?token=leaked&key=999",
            timestampMs = baseMs
        )
        val persisted = FailurePersistenceSanitizer.toPersisted(rawFailure)!!
        assertFalse(persisted.userMessage.orEmpty().contains("supersecrettoken12345"))
        assertFalse(persisted.userMessage.orEmpty().contains("/data/user/0/"))
        assertFalse(persisted.technicalDetail.orEmpty().contains("abc123xyz"))
        assertFalse(persisted.technicalDetail.orEmpty().contains("/storage/emulated/0/"))
        assertFalse(persisted.technicalDetail.orEmpty().contains("DownloadCoordinator.kt"))
        assertEquals("https://www.apkmirror.com/apk/test/", persisted.fallbackUrl)

        // 2. Max count bound and TTL pruning
        val manyFailures = (1..35).map { idx ->
            UpdateFailure(
                updateId = idx,
                packageName = "com.example.app$idx",
                appName = "App $idx",
                sourceName = "GitHub",
                reason = InstallFailureReason.GENERIC,
                userMessage = "Error $idx",
                technicalDetail = null,
                timestampMs = baseMs + idx * 1_000L
            )
        } + UpdateFailure(
            updateId = 999,
            packageName = "com.example.expired",
            appName = "Expired App",
            sourceName = "GitHub",
            reason = InstallFailureReason.GENERIC,
            userMessage = "Old error",
            technicalDetail = null,
            timestampMs = baseMs - Prefs.UPDATE_FAILURE_RETENTION_MS - 1_000L
        )
        prefs.writePersistedUpdateFailures(manyFailures, nowMs = baseMs + 40_000L)
        val loaded = prefs.readPersistedUpdateFailuresSafe(nowMs = baseMs + 40_000L)
        assertEquals(Prefs.MAX_PERSISTED_UPDATE_FAILURES, loaded.size)
        assertFalse(loaded.any { it.packageName == "com.example.expired" })
        // Newest entries retained
        assertTrue(loaded.any { it.packageName == "com.example.app35" })
        assertFalse(loaded.any { it.packageName == "com.example.app1" })

        // 3. Corrupt JSON never crashes and is safely discarded
        backend.putString(Prefs.KEY_PERSISTED_UPDATE_FAILURES, "{not valid json!!!")
        assertTrue(prefs.readPersistedUpdateFailuresSafe(nowMs = baseMs).isEmpty())
    }

    @Test
    fun `resolveOpenFailureDetailsOutcome never falls back to another app when requested package is missing`() {
        val otherFailure = UpdateFailure(
            updateId = 10,
            packageName = "com.example.other",
            appName = "Other App",
            sourceName = "GitHub",
            reason = InstallFailureReason.STORAGE_FULL,
            userMessage = "Storage full",
            technicalDetail = null
        )
        val targetFailure = UpdateFailure(
            updateId = 20,
            packageName = "com.example.target",
            appName = "Target App",
            sourceName = "F-Droid",
            reason = InstallFailureReason.INSTALL_PERMISSION_REQUIRED,
            userMessage = "Permission required",
            technicalDetail = null
        )

        // Missing specific package with other failures present -> MissingRequestedFailure (NO fallback!)
        val missingOutcome = resolveOpenFailureDetailsOutcome(
            request = OpenFailureDetailsRequest(packageName = "com.example.resolved", updateId = 0),
            failures = mapOf(otherFailure.stableKey to otherFailure)
        )
        assertEquals(
            OpenFailureDetailsOutcome.MissingRequestedFailure(packageName = "com.example.resolved"),
            missingOutcome
        )

        // Matching specific package -> OpenTarget for exact app
        val hitOutcome = resolveOpenFailureDetailsOutcome(
            request = OpenFailureDetailsRequest(packageName = "com.example.target", updateId = 0),
            failures = mapOf(
                otherFailure.stableKey to otherFailure,
                targetFailure.stableKey to targetFailure
            )
        )
        assertEquals(OpenFailureDetailsOutcome.OpenTarget(targetFailure), hitOutcome)

        // Generic request (no packageName, no updateId) -> OpenAll when failures exist
        val genericOutcome = resolveOpenFailureDetailsOutcome(
            request = OpenFailureDetailsRequest(packageName = "", updateId = 0),
            failures = mapOf(otherFailure.stableKey to otherFailure)
        )
        assertEquals(OpenFailureDetailsOutcome.OpenAll, genericOutcome)

        // Generic request with empty failures -> MissingRequestedFailure
        val emptyOutcome = resolveOpenFailureDetailsOutcome(
            request = OpenFailureDetailsRequest(packageName = "", updateId = 0),
            failures = emptyMap()
        )
        assertEquals(OpenFailureDetailsOutcome.MissingRequestedFailure(packageName = ""), emptyOutcome)
    }

    @Test
    fun `hasCompletedOnboardingFlow transitions from false to true when onboarding completes while pending request stays intact`() {
        val ctx = createFakeContext("onboarding_defer")
        val prefs = Prefs(InMemoryPrefsBackend())
        assertFalse(prefs.hasCompletedOnboarding.get())
        val coordinator = createCoordinator(ctx, prefs)
        val (vm, _) = createUpdatesViewModel(ctx, prefs, coordinator)

        assertFalse(vm.hasCompletedOnboardingFlow.value)
        vm.requestOpenFailureDetails(packageName = "com.example.pending")
        assertNotNull(vm.pendingOpenFailureDetailsRequest.value)

        // Onboarding completes -> flow emits true and pending request is still waiting to be consumed
        prefs.hasCompletedOnboarding.put(true)
        assertTrue(vm.hasCompletedOnboardingFlow.value)
        assertEquals("com.example.pending", vm.pendingOpenFailureDetailsRequest.value?.packageName)
    }

    @Test
    fun `recordAutomationFailure preserves VERSION_DOWNGRADE when worker re-reports INVALID_ARGUMENT`() {
        val ctx = createFakeContext("downgrade_preserve")
        val prefs = Prefs(InMemoryPrefsBackend())
        val coordinator = createCoordinator(ctx, prefs)
        val msg = "Cached candidate for com.example.app is not a valid upgrade."

        coordinator.recordAutomationFailure(
            packageName = "com.example.app",
            appName = "Example App",
            status = "INVALID_ARGUMENT",
            message = msg,
            reason = InstallFailureReason.VERSION_DOWNGRADE
        )

        // Simulate AutomationInstallWorker catching InvalidArgument and re-reporting with reason = null
        coordinator.recordAutomationFailure(
            packageName = "com.example.app",
            appName = null,
            status = "INVALID_ARGUMENT",
            message = msg,
            reason = null
        )

        val recorded = coordinator.failedUpdatesFlow.value["com.example.app"]?.failure
        assertNotNull(recorded)
        assertEquals(InstallFailureReason.VERSION_DOWNGRADE, recorded?.reason)
        assertEquals("Example App", recorded?.appName)
    }
}
