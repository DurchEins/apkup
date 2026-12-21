package com.apkup.viewmodel

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import androidx.lifecycle.viewModelScope
import com.apkup.R
import com.apkup.data.snack.TextSnack
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.Link
import com.apkup.data.ui.Screen
import com.apkup.data.ui.UpdateCheckResult
import com.apkup.data.ui.UpdatesUiState
import com.apkup.data.ui.WatchedAppEntry
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.ApkMirrorRepository
import com.apkup.repository.AppsRepository
import com.apkup.repository.GitHubRepository
import com.apkup.repository.GitLabRepository
import com.apkup.repository.IzzyOnDroidRepository
import com.apkup.repository.PlayRepository
import com.apkup.repository.RepoMappingManager
import com.apkup.repository.UpdatesRepository
import com.apkup.service.ApkMirrorService
import com.apkup.util.Badger
import com.apkup.util.BatchSafetyStatus
import com.apkup.util.Downloader
import com.apkup.util.InstallLog
import com.apkup.util.SessionInstaller
import com.apkup.util.SnackBar
import com.apkup.util.Stringer
import com.apkup.util.play.PlayHttpClient
import com.apkup.widget.UpdatesWidgetProvider
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.Cache
import okhttp3.OkHttpClient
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
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class UpdatesViewModelGuardsAndActionsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val mainDispatcher = UnconfinedTestDispatcher()
    private val createdViewModels = mutableListOf<UpdatesViewModel>()

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        UpdatesWidgetProvider.notifyExecutor = { _, _ -> }
    }

    @After
    fun tearDown() {
        runBlocking {
            createdViewModels.forEach { it.viewModelScope.coroutineContext[Job]?.cancelAndJoin() }
        }
        createdViewModels.clear()
        UpdatesWidgetProvider.notifyExecutor = { appContext, isChecking ->
            UpdatesWidgetProvider.updateWidgetDataSync(appContext, isChecking = isChecking)
        }
        Dispatchers.resetMain()
    }

    private data class Harness(
        val vm: UpdatesViewModel,
        val prefs: Prefs,
        val badger: Badger,
        val snackBar: SnackBar,
        val updatesRepo: UpdatesRepository
    )

    private fun createHarness(
        isWifiConnected: () -> Boolean = { true },
        isCharging: () -> Boolean = { true },
        batchSafetyChecker: ((Context, File) -> BatchSafetyStatus)? = null
    ): Harness {
        val baseDir = tempFolder.newFolder()
        val cacheDir = tempFolder.newFolder()
        val playCacheDir = tempFolder.newFolder()

        @Suppress("DEPRECATION")
        val stubResources = object : Resources(null, null, null) {
            override fun getString(id: Int): String = "stub"
            override fun getString(id: Int, vararg formatArgs: Any?): String = when (id) {
                R.string.watched_mark_seen_snack -> "Marked v${formatArgs.firstOrNull()} as seen"
                R.string.update_snoozed_snack -> "Snoozed ${formatArgs.firstOrNull()}"
                else -> "stub"
            }
        }
        val fakeContext = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = baseDir
            override fun getNoBackupFilesDir(): File = baseDir
            override fun getCacheDir(): File = cacheDir
            override fun getSystemService(name: String): Any? = null
            override fun getResources(): Resources = stubResources
        }

        val httpClient = OkHttpClient.Builder().build()
        val gson = Gson()
        val prefs = Prefs(InMemoryPrefsBackend())
        val downloader = Downloader(httpClient, httpClient)
        val installLog = InstallLog()
        val badger = Badger()
        val snackBar = SnackBar()
        val stringer = Stringer(fakeContext)
        val installer = SessionInstaller(context = null, installLog = installLog, prefs = prefs)
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        val appsRepo = AppsRepository(
            context = fakeContext,
            prefs = prefs,
            installedPackagesProvider = { emptyList() },
            launchablePackagesProvider = { emptySet() }
        )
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
                PlayHttpClient(Cache(playCacheDir, 1024L * 1024L)),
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
            badger = badger,
            downloader = downloader,
            snackBar = snackBar,
            stringer = stringer,
            installLog = installLog,
            context = fakeContext,
            isUnmeteredWifiConnectedOverride = isWifiConnected,
            isDeviceChargingOverride = isCharging,
            batchSafetyCheckerOverride = batchSafetyChecker
        ).also { createdViewModels.add(it) }
        return Harness(vm, prefs, badger, snackBar, updatesRepo)
    }

    private fun sampleUpdate(
        id: Int,
        name: String,
        packageName: String,
        version: String = "2.0.0",
        versionCode: Long = 20L,
        oldVersionCode: Long = 10L
    ) = AppUpdate(
        id = id,
        name = name,
        packageName = packageName,
        version = version,
        oldVersion = if (oldVersionCode < 0L) "" else "1.0.0",
        versionCode = versionCode,
        oldVersionCode = oldVersionCode,
        source = GitHubSource,
        link = Link.Url("https://github.com/example/$packageName/releases/download/v$version/app.apk")
    )

    @Test
    fun `runWithDownloadGuards prompts mobile data before battery and proceeds only after both confirmations`() {
        val harness = createHarness(isWifiConnected = { false }, isCharging = { false })
        harness.prefs.downloadWifiOnly.put(true)
        harness.prefs.downloadChargingOnly.put(true)

        var proceeded = 0
        harness.vm.runWithDownloadGuards(isCachedReady = false) { proceeded++ }

        // Mobile data prompt appears first, battery prompt not yet shown
        assertTrue(harness.vm.showMobileDataDialog.value)
        assertFalse(harness.vm.showBatteryPromptDialog.value)
        assertEquals(0, proceeded)

        // Confirming mobile data advances to battery prompt
        harness.vm.confirmMobileDataDownload()
        assertFalse(harness.vm.showMobileDataDialog.value)
        assertTrue(harness.vm.showBatteryPromptDialog.value)
        assertEquals(0, proceeded)

        // Confirming battery executes the proceed callback
        harness.vm.confirmBatteryDownload()
        assertFalse(harness.vm.showBatteryPromptDialog.value)
        assertEquals(1, proceeded)
    }

    @Test
    fun `dismissMobileDataDialog and dismissBatteryPromptDialog cancel pending actions`() {
        val harness = createHarness(isWifiConnected = { false }, isCharging = { false })
        harness.prefs.downloadWifiOnly.put(true)
        harness.prefs.downloadChargingOnly.put(true)

        var proceeded = 0
        harness.vm.runWithDownloadGuards(isCachedReady = false) { proceeded++ }
        assertTrue(harness.vm.showMobileDataDialog.value)

        harness.vm.dismissMobileDataDialog()
        assertFalse(harness.vm.showMobileDataDialog.value)
        assertFalse(harness.vm.showBatteryPromptDialog.value)
        // Subsequent confirm is a no-op because pending action was cleared
        harness.vm.confirmMobileDataDownload()
        assertEquals(0, proceeded)

        // Direct battery guard dismissal
        harness.vm.checkBatteryGuardOrProceed(isCachedReady = false) { proceeded++ }
        assertTrue(harness.vm.showBatteryPromptDialog.value)
        harness.vm.dismissBatteryPromptDialog()
        assertFalse(harness.vm.showBatteryPromptDialog.value)
        harness.vm.confirmBatteryDownload()
        assertEquals(0, proceeded)
    }

    @Test
    fun `runWithDownloadGuards bypasses both mobile data and battery prompts when isCachedReady is true`() {
        val harness = createHarness(isWifiConnected = { false }, isCharging = { false })
        harness.prefs.downloadWifiOnly.put(true)
        harness.prefs.downloadChargingOnly.put(true)

        var proceeded = 0
        harness.vm.runWithDownloadGuards(isCachedReady = true) { proceeded++ }

        assertFalse(harness.vm.showMobileDataDialog.value)
        assertFalse(harness.vm.showBatteryPromptDialog.value)
        assertEquals(1, proceeded)
    }

    @Test
    fun `batch safety warning supports dismiss and confirm into download guards`() = runBlocking {
        val lowBatteryWarning = BatchSafetyStatus(
            isLowBattery = true,
            batteryPercent = 8,
            isCharging = false,
            isLowStorage = false,
            freeStorageBytes = 4L * 1024L * 1024L * 1024L
        )
        val harness = createHarness(
            isWifiConnected = { false },
            isCharging = { false },
            batchSafetyChecker = { _, _ -> lowBatteryWarning }
        )
        harness.prefs.downloadWifiOnly.put(true)

        val candidates = listOf(
            sampleUpdate(1, "App One", "com.example.one"),
            sampleUpdate(2, "App Two", "com.example.two")
        )

        // Trigger batch safety warning, then dismiss
        harness.vm.installSelected(candidates).join()
        assertEquals(lowBatteryWarning, harness.vm.batchSafetyWarning.value)
        assertFalse(harness.vm.showMobileDataDialog.value)

        harness.vm.dismissBatchSafetyDialog()
        assertNull(harness.vm.batchSafetyWarning.value)
        assertFalse(harness.vm.showMobileDataDialog.value)

        // Trigger again, then confirm -> should advance into mobile data guard
        harness.vm.installSelected(candidates).join()
        assertNotNull(harness.vm.batchSafetyWarning.value)

        harness.vm.confirmBatchSafetyProceed()
        assertNull(harness.vm.batchSafetyWarning.value)
        assertTrue(harness.vm.showMobileDataDialog.value)
        harness.vm.dismissMobileDataDialog()
    }

    @Test
    fun `markWatchedAppSeen updates prefs, removes item from state and cache, and emits success snackbar`() = runBlocking {
        val harness = createHarness()
        val watchedUpdate = sampleUpdate(
            id = 101,
            name = "Watched App",
            packageName = "com.example.watched",
            version = "3.4.0",
            versionCode = 34L,
            oldVersionCode = -1L
        )
        val remainingUpdate = sampleUpdate(
            id = 102,
            name = "Other App",
            packageName = "com.example.other",
            version = "1.2.0",
            versionCode = 12L,
            oldVersionCode = 10L
        )
        harness.prefs.addWatchedApp(
            WatchedAppEntry(
                packageName = watchedUpdate.packageName,
                appName = watchedUpdate.name,
                addedAtMillis = 1_700_000_000_000L
            )
        )
        harness.updatesRepo.saveSnapshotToCache(
            result = UpdateCheckResult(
                updates = listOf(watchedUpdate, remainingUpdate),
                successfulRequests = 1,
                failedRequests = 0,
                totalApps = 2
            ),
            timestampMillis = 1_700_000_000_000L
        )
        assertTrue(harness.vm.restoreCacheImmediately())
        assertEquals(2, harness.vm.state().value.updates().size)

        val snackDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5_000L) {
                harness.snackBar.flow()
                    .filterIsInstance<TextSnack>()
                    .first { it.message.contains("3.4.0") }
            }
        }

        harness.vm.markWatchedAppSeen(watchedUpdate).join()

        val snack = snackDeferred.await()
        assertEquals("Marked v3.4.0 as seen", snack.message)

        val watchedEntry = harness.prefs.readWatchedAppsSafe().first { it.packageName == watchedUpdate.packageName }
        assertEquals("3.4.0", watchedEntry.seenVersion)
        assertEquals(34L, watchedEntry.seenVersionCode)

        val stateUpdates = harness.vm.state().value.updates()
        assertEquals(listOf(remainingUpdate.packageName), stateUpdates.map { it.packageName })

        val cached = harness.prefs.readCachedSnapshotSafe()
        assertNotNull(cached)
        assertEquals(listOf(remainingUpdate.packageName), cached?.updates?.map { it.packageName })
    }

    @Test
    fun `snoozeUpdate persists snooze, updates state and badge count, and emits snackbar`() = runBlocking {
        val harness = createHarness()
        val first = sampleUpdate(201, "Alpha App", "com.example.alpha", version = "2.1.0", versionCode = 21L)
        val second = sampleUpdate(202, "Beta App", "com.example.beta", version = "4.0.0", versionCode = 40L)

        harness.updatesRepo.saveSnapshotToCache(
            result = UpdateCheckResult(
                updates = listOf(first, second),
                successfulRequests = 1,
                failedRequests = 0,
                totalApps = 2
            ),
            timestampMillis = 1_700_000_000_000L
        )
        assertTrue(harness.vm.restoreCacheImmediately())
        assertTrue(harness.vm.state().value is UpdatesUiState.Success)

        val firstSnackDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5_000L) {
                harness.snackBar.flow()
                    .filterIsInstance<TextSnack>()
                    .first { it.message == "Snoozed Alpha App" }
            }
        }

        harness.vm.snoozeUpdate(first, 60_000L).join()

        assertEquals("Snoozed Alpha App", firstSnackDeferred.await().message)
        assertTrue(harness.prefs.isUpdateSnoozed(first.packageName, first.versionCode, first.version))
        assertEquals(listOf(second.packageName), harness.vm.state().value.updates().map { it.packageName })
        assertEquals("1", harness.badger.flow().value[Screen.Updates.route])

        val secondSnackDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5_000L) {
                harness.snackBar.flow()
                    .filterIsInstance<TextSnack>()
                    .first { it.message == "Snoozed Beta App" }
            }
        }

        harness.vm.snoozeUpdate(second, 60_000L).join()

        assertEquals("Snoozed Beta App", secondSnackDeferred.await().message)
        assertTrue(harness.vm.state().value.updates().isEmpty())
        assertEquals("", harness.badger.flow().value[Screen.Updates.route])
    }
}
