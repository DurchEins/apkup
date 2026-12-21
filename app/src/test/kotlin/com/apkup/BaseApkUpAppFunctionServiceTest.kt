package com.apkup

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import android.os.Bundle
import android.os.CancellationSignal
import androidx.appfunctions.AppFunctionAppUnknownException
import androidx.appfunctions.AppFunctionDeniedException
import androidx.appfunctions.AppFunctionElementNotFoundException
import androidx.appfunctions.AppFunctionException
import androidx.appfunctions.AppFunctionInvalidArgumentException
import androidx.appfunctions.ExecuteAppFunctionRequest
import androidx.appfunctions.ExecuteAppFunctionResponse
import androidx.appfunctions.metadata.AppFunctionMetadata
import java.util.function.Consumer
import com.apkup.appfunctions.AgentAutomationPolicy
import com.apkup.appfunctions.ApkUpAppFunctionExecutor
import com.apkup.appfunctions.BaseApkUpAppFunctionService
import com.apkup.automation.AutomationInstallPreflight
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.CachedUpdateSnapshot
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.Link
import com.apkup.data.ui.UpdateCheckResult
import com.apkup.data.ui.toCachedDto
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
import com.apkup.util.AppJournal
import com.apkup.util.DownloadNotificationManager
import com.apkup.util.Downloader
import com.apkup.util.InstallLog
import com.apkup.util.SessionInstaller
import com.apkup.util.SnackBar
import com.apkup.util.Stringer
import com.apkup.util.play.PlayHttpClient
import com.apkup.worker.DownloadCoordinator
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.Cache
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.File

class BaseApkUpAppFunctionServiceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private inner class TestApkUpAppFunctionService(
        private val executorOverride: (() -> ApkUpAppFunctionExecutor)? = null
    ) : BaseApkUpAppFunctionService() {
        override fun resolveExecutor(): ApkUpAppFunctionExecutor =
            executorOverride?.invoke() ?: super.resolveExecutor()

        override fun createDeniedException(message: String): AppFunctionDeniedException =
            newAppFunctionException(AppFunctionDeniedException::class.java, message)

        override fun createInvalidArgumentException(message: String): AppFunctionInvalidArgumentException =
            newAppFunctionException(AppFunctionInvalidArgumentException::class.java, message)

        override fun createElementNotFoundException(message: String): AppFunctionElementNotFoundException =
            newAppFunctionException(AppFunctionElementNotFoundException::class.java, message)

        override fun createAppUnknownException(message: String): AppFunctionAppUnknownException =
            newAppFunctionException(AppFunctionAppUnknownException::class.java, message)

        override fun onExecuteFunction(
            request: ExecuteAppFunctionRequest,
            metadata: AppFunctionMetadata,
            cancellationSignal: CancellationSignal,
            callback: Consumer<ExecuteAppFunctionResponse>
        ) {
            throw UnsupportedOperationException("Not used in direct unit tests")
        }
    }

    private fun <T : AppFunctionException> newAppFunctionException(clazz: Class<T>, message: String): T {
        val ctor = clazz.getConstructor(String::class.java, Bundle::class.java)
        return ctor.newInstance(message, Bundle())
    }

    private lateinit var service: TestApkUpAppFunctionService

    @Before
    fun setUp() {
        stopKoin()
        service = TestApkUpAppFunctionService()
    }

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun `missing Koin container throws AppFunctionAppUnknownException`() = runBlocking {
        try {
            service.getPendingUpdates()
            fail("Expected AppFunctionAppUnknownException when Koin is not started")
        } catch (e: AppFunctionAppUnknownException) {
            assertEquals("ApkUp service container is not initialized.", e.errorMessage)
        }
    }

    @Test
    fun `started Koin container without executor binding throws AppFunctionAppUnknownException`() = runBlocking {
        startKoin {
            modules(module { })
        }

        try {
            service.checkForUpdates()
            fail("Expected AppFunctionAppUnknownException when executor is not registered in Koin")
        } catch (e: AppFunctionAppUnknownException) {
            assertEquals("ApkUp service container is not initialized.", e.errorMessage)
        }
    }

    @Test
    fun `all six AppFunction declarations delegate to executor and forward parameters`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            agentAutomationMasterEnabled.put(true)
            agentAutomationReadCheckEnabled.put(true)
            agentAutomationInteractiveAskEnabled.put(true)
            agentAutomationInstallOnCommandEnabled.put(true)
        }
        val installed = listOf(
            AppInstalled(
                name = "Alpha App",
                packageName = "com.example.alpha",
                version = "1.0.0",
                versionCode = 10L,
                isSystemApp = false
            ),
            AppInstalled(
                name = "Firefox",
                packageName = "org.mozilla.firefox",
                version = "132.0",
                versionCode = 100L,
                isSystemApp = false
            ),
            AppInstalled(
                name = "System Firefox Helper",
                packageName = "com.android.firefox.helper",
                version = "16.0",
                versionCode = 36L,
                isSystemApp = true
            )
        )
        val alphaUpdate = AppUpdate(
            name = "Alpha App",
            packageName = "com.example.alpha",
            version = "2.0.0",
            oldVersion = "1.0.0",
            versionCode = 20L,
            oldVersionCode = 10L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/alpha/releases/download/2.0.0/app.apk", size = 1024L)
        )
        val firefoxUpdate = AppUpdate(
            name = "Firefox",
            packageName = "org.mozilla.firefox",
            version = "133.0",
            oldVersion = "132.0",
            versionCode = 101L,
            oldVersionCode = 100L,
            source = GitHubSource,
            link = Link.Url("https://github.com/mozilla/firefox/releases/download/133.0/app.apk", size = 2048L)
        )
        prefs.writeCachedSnapshot(
            CachedUpdateSnapshot(
                timestampMillis = 987654321L,
                updates = listOf(alphaUpdate.toCachedDto(), firefoxUpdate.toCachedDto())
            )
        )
        val journal = AppJournal(journalFile = tempFolder.newFile("service_journal.log"), persistDebounceMs = 5_000L).apply {
            log("GitHub", "Download failed for alpha")
            log("Play", "Request timeout for firefox")
        }

        var scheduledCount = 0
        val navCalls = mutableListOf<Pair<String, String?>>()
        bindExecutor(
            createExecutor(
                prefs = prefs,
                journal = journal,
                installedApps = installed,
                updateFlowItems = listOf(
                    UpdateCheckResult(
                        updates = listOf(alphaUpdate, firefoxUpdate),
                        successfulRequests = 3,
                        failedRequests = 1,
                        isChecking = false
                    )
                ),
                onWorkScheduled = { scheduledCount++ },
                onNavigationIntent = { dest, pkg -> navCalls += dest to pkg }
            )
        )

        val pending = service.getPendingUpdates(limit = 1)
        assertEquals(2, pending.totalPendingCount)
        assertEquals(987654321L, pending.checkedAtEpochMillis)
        assertEquals(1, pending.updates.size)
        assertEquals("com.example.alpha", pending.updates.single().packageName)

        val checked = service.checkForUpdates(limit = 1)
        assertEquals(2, checked.totalPendingCount)
        assertEquals(3, checked.successfulSources)
        assertEquals(1, checked.failedSources)
        assertEquals(1, checked.updates.size)

        val appsStatus = service.getInstalledAppsStatus(
            query = "firefox",
            includeSystemApps = true,
            limit = 1
        )
        assertEquals(2, appsStatus.totalMatchedCount)
        assertEquals(1, appsStatus.apps.size)
        assertEquals("org.mozilla.firefox", appsStatus.apps.single().packageName)

        val appsNoSystem = service.getInstalledAppsStatus(
            query = "firefox",
            includeSystemApps = false,
            limit = 10
        )
        assertEquals(1, appsNoSystem.totalMatchedCount)
        assertEquals("org.mozilla.firefox", appsNoSystem.apps.single().packageName)

        val failures = service.getLastUpdateFailures(limit = 1)
        assertEquals(2, failures.totalFailureCount)
        assertEquals(1, failures.failures.size)

        val installRes = service.requestUpdateInstall("org.mozilla.firefox")
        assertEquals("QUEUED", installRes.status)
        assertEquals("org.mozilla.firefox", installRes.packageName)
        assertEquals(1, scheduledCount)

        val navRes = service.openAppScreen(destination = "watchlist", packageName = "org.mozilla.firefox")
        assertEquals("watchlist", navRes.destination)
        assertEquals(listOf("watchlist" to "org.mozilla.firefox"), navCalls)
    }

    @Test
    fun `runGuarded maps ApkUpAgentException Denied to AppFunctionDeniedException`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()) // master disabled -> Denied
        bindExecutor(createExecutor(prefs = prefs))

        try {
            service.getPendingUpdates()
            fail("Expected AppFunctionDeniedException")
        } catch (e: AppFunctionDeniedException) {
            assertEquals("External agent integration is disabled in ApkUp settings.", e.errorMessage)
        }
    }

    @Test
    fun `runGuarded maps ApkUpAgentException InvalidArgument to AppFunctionInvalidArgumentException`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            agentAutomationMasterEnabled.put(true)
            agentAutomationInstallOnCommandEnabled.put(true)
        }
        bindExecutor(createExecutor(prefs = prefs))

        try {
            service.requestUpdateInstall("not a valid package!")
            fail("Expected AppFunctionInvalidArgumentException")
        } catch (e: AppFunctionInvalidArgumentException) {
            assertTrue(e.errorMessage.orEmpty().contains("Invalid Android package name"))
        }
    }

    @Test
    fun `runGuarded maps ApkUpAgentException NotFound to AppFunctionElementNotFoundException`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            agentAutomationMasterEnabled.put(true)
            agentAutomationInstallOnCommandEnabled.put(true)
        }
        bindExecutor(createExecutor(prefs = prefs))

        try {
            service.requestUpdateInstall("com.example.missing")
            fail("Expected AppFunctionElementNotFoundException")
        } catch (e: AppFunctionElementNotFoundException) {
            assertTrue(e.errorMessage.orEmpty().contains("No cached update check results found"))
        }
    }

    @Test
    fun `runGuarded maps ApkUpAgentException ExecutionFailed to AppFunctionAppUnknownException`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            agentAutomationMasterEnabled.put(true)
            agentAutomationReadCheckEnabled.put(true)
        }
        bindExecutor(
            createExecutor(
                prefs = prefs,
                updateFlowItems = emptyList() // triggers ExecutionFailed("Update check finished without a final result.")
            )
        )

        try {
            service.checkForUpdates()
            fail("Expected AppFunctionAppUnknownException")
        } catch (e: AppFunctionAppUnknownException) {
            assertEquals("Update check finished without a final result.", e.errorMessage)
        }
    }

    @Test
    fun `runGuarded rethrows CancellationException unchanged`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            agentAutomationMasterEnabled.put(true)
            agentAutomationReadCheckEnabled.put(true)
        }
        val expectedCancellation = CancellationException("caller cancelled coroutine")
        bindExecutor(
            createExecutor(
                prefs = prefs,
                installedAppsProvider = { throw expectedCancellation }
            )
        )

        try {
            service.getPendingUpdates()
            fail("Expected CancellationException to propagate unchanged")
        } catch (e: CancellationException) {
            assertEquals("caller cancelled coroutine", e.message)
        }
    }

    @Test
    fun `runGuarded rethrows AppFunctionException unchanged`() = runBlocking {
        val expectedAppFnException: AppFunctionException =
            newAppFunctionException(AppFunctionDeniedException::class.java, "upstream appfunction error")
        val throwingService = TestApkUpAppFunctionService(
            executorOverride = { throw expectedAppFnException }
        )

        try {
            throwingService.getPendingUpdates()
            fail("Expected AppFunctionException to propagate unchanged")
        } catch (e: AppFunctionException) {
            assertSame(expectedAppFnException, e)
        }
    }

    @Test
    fun `runGuarded maps generic Throwable to AppFunctionAppUnknownException without leaking internal message`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            agentAutomationMasterEnabled.put(true)
            agentAutomationReadCheckEnabled.put(true)
        }
        val secretDetail = "secret-internal-stack-token-98765"
        bindExecutor(
            createExecutor(
                prefs = prefs,
                installedAppsProvider = { throw IllegalStateException(secretDetail) }
            )
        )

        try {
            service.getPendingUpdates()
            fail("Expected AppFunctionAppUnknownException")
        } catch (e: AppFunctionAppUnknownException) {
            assertEquals("ApkUp could not complete the requested operation.", e.errorMessage)
            assertFalse(
                "Internal exception details must not leak to callers",
                e.errorMessage.orEmpty().contains(secretDetail)
            )
            assertFalse(
                "Internal exception details must not leak in message",
                e.message.orEmpty().contains(secretDetail)
            )
        }
    }

    private fun bindExecutor(executor: ApkUpAppFunctionExecutor) {
        stopKoin()
        startKoin {
            modules(module { single { executor } })
        }
    }

    private fun createExecutor(
        prefs: Prefs,
        journal: AppJournal? = null,
        installedApps: List<AppInstalled> = emptyList(),
        installedAppsProvider: (suspend () -> Result<List<AppInstalled>>)? = null,
        updateFlowItems: List<UpdateCheckResult<AppUpdate>> = emptyList(),
        onWorkScheduled: () -> Unit = {},
        onNavigationIntent: (String, String?) -> Unit = { _, _ -> }
    ): ApkUpAppFunctionExecutor {
        val baseDir = tempFolder.newFolder("svc_base_${System.nanoTime()}")
        val cacheDir = tempFolder.newFolder("svc_cache_${System.nanoTime()}")
        val fakeContext = createFakeContext(baseDir, cacheDir)
        val httpClient = OkHttpClient.Builder().build()
        val gson = Gson()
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
            notificationManager = DownloadNotificationManager(fakeContext),
            workSchedulerOverride = { _, _ -> onWorkScheduled() }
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
                PlayHttpClient(Cache(tempFolder.newFolder("svc_play_${System.nanoTime()}"), 1024L * 1024L)),
                gson,
                prefs
            ),
            izzyOnDroidRepository = IzzyOnDroidRepository(fakeContext, httpClient, gson, prefs, mappingManager),
            gitHubRepository = GitHubRepository(fakeContext, httpClient, gson, prefs, mappingManager),
            gitLabRepository = GitLabRepository(fakeContext, httpClient, gson, prefs, mappingManager),
            prefs = prefs,
            repoMappingManager = mappingManager
        )
        return ApkUpAppFunctionExecutor(
            prefs = prefs,
            policy = AgentAutomationPolicy(prefs),
            updatesRepository = updatesRepo,
            appsRepository = appsRepo,
            downloadCoordinator = coordinator,
            installPreflight = AutomationInstallPreflight(
                canRequestPackageInstallsProvider = { true },
                isSilentInstallerConfiguredProvider = { false },
                isSilentInstallerReadyProvider = { false }
            ),
            appJournal = journal,
            pendingIntentFactory = { dest, pkg ->
                onNavigationIntent(dest, pkg)
                null
            },
            installedAppsOverride = installedAppsProvider ?: { Result.success(installedApps) },
            updateCheckFlowOverride = { flowOf(*updateFlowItems.toTypedArray()) }
        )
    }

    private fun createFakeContext(baseDir: File, cacheDir: File): Context {
        @Suppress("DEPRECATION")
        val stubResources = object : Resources(null, null, null) {
            override fun getString(id: Int): String = "stub"
            override fun getString(id: Int, vararg formatArgs: Any?): String = "stub"
        }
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
}
