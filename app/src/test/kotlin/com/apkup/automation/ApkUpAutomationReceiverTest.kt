package com.apkup.automation

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import com.apkup.appfunctions.AgentAutomationPolicy
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.CachedUpdateSnapshot
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.IgnoredVersionEntry
import com.apkup.data.ui.Link
import com.apkup.data.ui.WatchedAppEntry
import com.apkup.data.ui.toCachedDto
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
import com.apkup.util.play.PlayHttpClient
import com.google.gson.Gson
import com.google.gson.JsonParser
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okhttp3.Cache
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class ApkUpAutomationReceiverTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class RecordingPendingHandle : ApkUpAutomationReceiver.Companion.PendingBroadcastHandle {
        val finishCount = AtomicInteger(0)
        val setResultCount = AtomicInteger(0)
        var lastCode: Int? = null
        var lastData: String? = null
        var lastExtras: Map<String, Any>? = null

        override fun setResult(code: Int, data: String, extras: Map<String, Any>) {
            setResultCount.incrementAndGet()
            lastCode = code
            lastData = data
            lastExtras = extras
        }

        override fun finish() {
            finishCount.incrementAndGet()
        }
    }

    @Test
    fun `null intent returns immediately without invoking dependencies or finishing handle`() = runTest {
        var policyLookups = 0
        val handle = RecordingPendingHandle()
        val prefs = Prefs(InMemoryPrefsBackend())
        val repo = createUpdatesRepository(prefs)

        val job = ApkUpAutomationReceiver.executeBroadcastReceive(
            hasIntent = false,
            action = ApkUpAutomationContract.ACTION_CHECK_UPDATES,
            packageName = null,
            ordered = true,
            pendingHandle = handle,
            deps = ApkUpAutomationReceiver.Companion.ReceiverDependencies(
                policyProvider = {
                    policyLookups++
                    AgentAutomationPolicy(prefs)
                },
                updatesRepositoryProvider = { repo },
                prefsProvider = { prefs },
                preflightProvider = { null },
                onScheduleCheckUpdates = {},
                onScheduleInstallPackage = {},
                onScheduleInstallAll = {}
            ),
            scope = this
        )

        assertNull(job)
        assertEquals(0, policyLookups)
        assertEquals(0, handle.finishCount.get())
        assertEquals(0, handle.setResultCount.get())
    }

    @Test
    fun `synchronous fallback when goAsync returns null sets ordered result payload and skips unordered setResult`() {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            broadcastAutomationEnabled.put(true)
            agentAutomationReadCheckEnabled.put(true)
        }
        val repo = createUpdatesRepository(prefs)
        var checkScheduled = 0
        var syncCode: Int? = null
        var syncJson: String? = null
        var syncExtras: Map<String, Any>? = null

        val deps = ApkUpAutomationReceiver.Companion.ReceiverDependencies(
            policyProvider = { AgentAutomationPolicy(prefs) },
            updatesRepositoryProvider = { repo },
            prefsProvider = { prefs },
            preflightProvider = { null },
            onScheduleCheckUpdates = { checkScheduled++ },
            onScheduleInstallPackage = {},
            onScheduleInstallAll = {}
        )

        ApkUpAutomationReceiver.executeBroadcastReceive(
            hasIntent = true,
            action = ApkUpAutomationContract.ACTION_CHECK_UPDATES,
            packageName = null,
            ordered = true,
            pendingHandle = null,
            onSyncSetResult = { code, data, extras ->
                syncCode = code
                syncJson = data
                syncExtras = extras
            },
            deps = deps
        )

        assertEquals(1, checkScheduled)
        assertEquals(ApkUpAutomationContract.RESULT_OK, syncCode)
        assertEquals("ACCEPTED", syncExtras?.get(ApkUpAutomationContract.EXTRA_RESULT_STATUS))
        val parsed = JsonParser.parseString(syncJson).asJsonObject
        assertEquals("ACCEPTED", parsed.get(ApkUpAutomationContract.EXTRA_RESULT_STATUS).asString)

        // Unordered broadcast still schedules work without calling setResult
        syncCode = null
        ApkUpAutomationReceiver.executeBroadcastReceive(
            hasIntent = true,
            action = ApkUpAutomationContract.ACTION_CHECK_UPDATES,
            packageName = null,
            ordered = false,
            pendingHandle = null,
            onSyncSetResult = { code, _, _ -> syncCode = code },
            deps = deps
        )
        assertEquals(2, checkScheduled)
        assertNull(syncCode)
    }

    @Test
    fun `preflight gating skips installer probes when policy denies invalid package or batch silent installer disabled`() = runTest {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            broadcastAutomationEnabled.put(true)
            agentAutomationInstallOnCommandEnabled.put(false)
            useShizukuInstaller.put(false)
            useRootInstaller.put(false)
        }
        val repo = createUpdatesRepository(prefs)
        val preflightCalls = AtomicInteger(0)
        val preflight = AutomationInstallPreflight(
            canRequestPackageInstallsProvider = {
                preflightCalls.incrementAndGet()
                true
            },
            isSilentInstallerConfiguredProvider = {
                preflightCalls.incrementAndGet()
                false
            },
            isSilentInstallerReadyProvider = {
                preflightCalls.incrementAndGet()
                false
            }
        )
        val deps = ApkUpAutomationReceiver.Companion.ReceiverDependencies(
            policyProvider = { AgentAutomationPolicy(prefs) },
            updatesRepositoryProvider = { repo },
            prefsProvider = { prefs },
            preflightProvider = { preflight },
            onScheduleCheckUpdates = {},
            onScheduleInstallPackage = {},
            onScheduleInstallAll = {}
        )

        // 1. Policy denies install -> preflight must NOT run
        val h1 = RecordingPendingHandle()
        ApkUpAutomationReceiver.executeBroadcastReceive(
            hasIntent = true,
            action = ApkUpAutomationContract.ACTION_INSTALL_UPDATE,
            packageName = "org.mozilla.firefox",
            ordered = true,
            pendingHandle = h1,
            deps = deps,
            scope = this
        )?.join()
        assertEquals(0, preflightCalls.get())
        assertEquals(ApkUpAutomationContract.RESULT_DENIED, h1.lastCode)
        assertEquals(1, h1.finishCount.get())

        // 2. Policy allows install, but package_name is invalid -> preflight must NOT run
        prefs.agentAutomationInstallOnCommandEnabled.put(true)
        val h2 = RecordingPendingHandle()
        ApkUpAutomationReceiver.executeBroadcastReceive(
            hasIntent = true,
            action = ApkUpAutomationContract.ACTION_INSTALL_UPDATE,
            packageName = "invalid package!",
            ordered = true,
            pendingHandle = h2,
            deps = deps,
            scope = this
        )?.join()
        assertEquals(0, preflightCalls.get())
        assertEquals(ApkUpAutomationContract.RESULT_INVALID_ARGUMENT, h2.lastCode)
        assertEquals(1, h2.finishCount.get())

        // 3. Batch install without silent installer configured -> preflight must NOT run
        val h3 = RecordingPendingHandle()
        ApkUpAutomationReceiver.executeBroadcastReceive(
            hasIntent = true,
            action = ApkUpAutomationContract.ACTION_INSTALL_ALL_UPDATES,
            packageName = null,
            ordered = true,
            pendingHandle = h3,
            deps = deps,
            scope = this
        )?.join()
        assertEquals(0, preflightCalls.get())
        assertEquals(ApkUpAutomationContract.RESULT_DENIED, h3.lastCode)
        assertEquals(1, h3.finishCount.get())
    }

    @Test
    fun `preflight timeout and broadcast finish timeout fail closed and invoke finishOnce at most once`() = runTest {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            broadcastAutomationEnabled.put(true)
            agentAutomationInstallOnCommandEnabled.put(true)
            useRootInstaller.put(true)
        }
        val repo = createUpdatesRepository(prefs)

        // Part A: runInstallPreflight hits 5s preflightTimeoutMs while 8s broadcast timeout has not fired yet
        val hungPreflight = AutomationInstallPreflight(
            canRequestPackageInstallsProvider = { false },
            isSilentInstallerConfiguredProvider = { true },
            isSilentInstallerReadyProvider = {
                awaitCancellation()
            }
        )
        val handlePreflightTimeout = RecordingPendingHandle()
        val jobA = ApkUpAutomationReceiver.executeBroadcastReceive(
            hasIntent = true,
            action = ApkUpAutomationContract.ACTION_INSTALL_ALL_UPDATES,
            packageName = null,
            ordered = true,
            pendingHandle = handlePreflightTimeout,
            deps = ApkUpAutomationReceiver.Companion.ReceiverDependencies(
                policyProvider = { AgentAutomationPolicy(prefs) },
                updatesRepositoryProvider = { repo },
                prefsProvider = { prefs },
                preflightProvider = { hungPreflight },
                onScheduleCheckUpdates = {},
                onScheduleInstallPackage = {},
                onScheduleInstallAll = {}
            ),
            scope = this,
            preflightTimeoutMs = 5_000L,
            silentCheckTimeoutMs = 10_000L,
            broadcastFinishTimeoutMs = 8_000L
        )
        advanceTimeBy(5_001L)
        advanceUntilIdle()
        jobA?.join()

        assertEquals(ApkUpAutomationContract.RESULT_INSTALLER_NOT_READY, handlePreflightTimeout.lastCode)
        assertEquals(
            ApkUpAutomationContract.STATUS_INSTALLER_NOT_READY,
            handlePreflightTimeout.lastExtras?.get(ApkUpAutomationContract.EXTRA_RESULT_STATUS)
        )
        assertEquals("finish() must be called exactly once", 1, handlePreflightTimeout.finishCount.get())

        // Part B: broadcastFinishTimeoutMs fires first while async status loader is slow, then late completion cannot double-finish
        prefs.agentAutomationReadCheckEnabled.put(true)
        val handleBroadcastTimeout = RecordingPendingHandle()
        val jobB = ApkUpAutomationReceiver.executeBroadcastReceive(
            hasIntent = true,
            action = ApkUpAutomationContract.ACTION_GET_STATUS,
            packageName = null,
            ordered = true,
            pendingHandle = handleBroadcastTimeout,
            deps = ApkUpAutomationReceiver.Companion.ReceiverDependencies(
                policyProvider = { AgentAutomationPolicy(prefs) },
                updatesRepositoryProvider = { repo },
                prefsProvider = { prefs },
                preflightProvider = { null },
                installedAppsLoader = {
                    delay(12_000L)
                    emptyList()
                },
                onScheduleCheckUpdates = {},
                onScheduleInstallPackage = {},
                onScheduleInstallAll = {}
            ),
            scope = this,
            broadcastFinishTimeoutMs = 8_000L
        )
        advanceTimeBy(8_001L)
        assertEquals(1, handleBroadcastTimeout.finishCount.get())
        assertEquals(ApkUpAutomationContract.RESULT_INSTALLER_NOT_READY, handleBroadcastTimeout.lastCode)

        // Let the slow coroutine finish at t=12s and verify finish() & setResult() were NOT called a second time
        advanceTimeBy(5_000L)
        advanceUntilIdle()
        jobB?.join()
        assertEquals("finishOnce must prevent duplicate PendingResult.finish()", 1, handleBroadcastTimeout.finishCount.get())
        assertEquals("Late worker must not overwrite timed-out result", 1, handleBroadcastTimeout.setResultCount.get())
    }

    @Test
    fun `async exception fails closed with RESULT_INSTALLER_NOT_READY and GET_STATUS returns filtered payload fields`() = runTest {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            broadcastAutomationEnabled.put(true)
            agentAutomationReadCheckEnabled.put(true)
            agentAutomationInstallOnCommandEnabled.put(true)
            ignoredApps.put(listOf("com.example.ignored"))
            ignoredVersionEntries.put(
                listOf(IgnoredVersionEntry(packageName = "com.example.skipped", versionCode = 30L, version = "3.0"))
            )
            writeWatchedApps(listOf(WatchedAppEntry(packageName = "com.example.watched", appName = "Watched")))
        }
        val repo = createUpdatesRepository(prefs)

        val validUpdate = AppUpdate(
            id = 1,
            name = "Valid App",
            packageName = "com.example.valid",
            version = "2.0",
            oldVersion = "1.0",
            versionCode = 20L,
            oldVersionCode = 10L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/valid/releases/download/2.0/app.apk")
        )
        val ignoredAppUpdate = validUpdate.copy(id = 2, packageName = "com.example.ignored")
        val skippedVersionUpdate = validUpdate.copy(id = 3, packageName = "com.example.skipped", version = "3.0", versionCode = 30L)
        val watchedUpdate = validUpdate.copy(id = 4, packageName = "com.example.watched", oldVersion = "", oldVersionCode = -1L)

        prefs.writeCachedSnapshot(
            CachedUpdateSnapshot(
                timestampMillis = 1_760_000_000_000L,
                updates = listOf(validUpdate, ignoredAppUpdate, skippedVersionUpdate, watchedUpdate).map { it.toCachedDto() }
            )
        )

        // 1. GET_STATUS returns filtered installable count (excluding ignored apps, ignored versions, and watchlist apps)
        val statusHandle = RecordingPendingHandle()
        ApkUpAutomationReceiver.executeBroadcastReceive(
            hasIntent = true,
            action = ApkUpAutomationContract.ACTION_GET_STATUS,
            packageName = null,
            ordered = true,
            pendingHandle = statusHandle,
            deps = ApkUpAutomationReceiver.Companion.ReceiverDependencies(
                policyProvider = { AgentAutomationPolicy(prefs) },
                updatesRepositoryProvider = { repo },
                prefsProvider = { prefs },
                preflightProvider = { null },
                installedAppsLoader = {
                    listOf(
                        AppInstalled("Valid App", "com.example.valid", "1.0", 10L),
                        AppInstalled("Ignored App", "com.example.ignored", "1.0", 10L),
                        AppInstalled("Skipped App", "com.example.skipped", "1.0", 10L)
                    )
                },
                onScheduleCheckUpdates = {},
                onScheduleInstallPackage = {},
                onScheduleInstallAll = {}
            ),
            scope = this
        )?.join()

        assertEquals(ApkUpAutomationContract.RESULT_OK, statusHandle.lastCode)
        assertEquals("OK", statusHandle.lastExtras?.get(ApkUpAutomationContract.EXTRA_RESULT_STATUS))
        assertEquals(1, statusHandle.lastExtras?.get(ApkUpAutomationContract.EXTRA_PENDING_UPDATES_COUNT))
        assertEquals(1_760_000_000_000L, statusHandle.lastExtras?.get(ApkUpAutomationContract.EXTRA_LAST_CHECK_EPOCH_MILLIS))
        val json = JsonParser.parseString(statusHandle.lastData).asJsonObject
        assertEquals(1, json.get(ApkUpAutomationContract.EXTRA_PENDING_UPDATES_COUNT).asInt)
        assertEquals(1_760_000_000_000L, json.get(ApkUpAutomationContract.EXTRA_LAST_CHECK_EPOCH_MILLIS).asLong)
        assertEquals(1, statusHandle.finishCount.get())

        // 2. Unexpected exception during dispatch fails closed with RESULT_INSTALLER_NOT_READY and still finishes once
        val crashHandle = RecordingPendingHandle()
        ApkUpAutomationReceiver.executeBroadcastReceive(
            hasIntent = true,
            action = ApkUpAutomationContract.ACTION_INSTALL_UPDATE,
            packageName = "com.example.valid",
            ordered = true,
            pendingHandle = crashHandle,
            deps = ApkUpAutomationReceiver.Companion.ReceiverDependencies(
                policyProvider = { AgentAutomationPolicy(prefs) },
                updatesRepositoryProvider = { repo },
                prefsProvider = { prefs },
                preflightProvider = {
                    AutomationInstallPreflight(
                        canRequestPackageInstallsProvider = { true },
                        isSilentInstallerConfiguredProvider = { false },
                        isSilentInstallerReadyProvider = { false }
                    )
                },
                onScheduleCheckUpdates = {},
                onScheduleInstallPackage = { throw IllegalStateException("WorkManager unavailable") },
                onScheduleInstallAll = {}
            ),
            scope = this
        )?.join()

        assertEquals(ApkUpAutomationContract.RESULT_INSTALLER_NOT_READY, crashHandle.lastCode)
        assertEquals(
            ApkUpAutomationContract.STATUS_INSTALLER_NOT_READY,
            crashHandle.lastExtras?.get(ApkUpAutomationContract.EXTRA_RESULT_STATUS)
        )
        assertEquals(1, crashHandle.finishCount.get())
    }

    private fun createUpdatesRepository(prefs: Prefs): UpdatesRepository {
        val baseDir = tempFolder.newFolder("ar_base_${System.nanoTime()}")
        val cacheDir = tempFolder.newFolder("ar_cache_${System.nanoTime()}")
        @Suppress("DEPRECATION")
        val stubResources = object : Resources(null, null, null) {
            override fun getString(id: Int): String = "stub"
            override fun getString(id: Int, vararg formatArgs: Any?): String = "stub"
        }
        val fakeContext = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getPackageName(): String = "com.apkup"
            override fun getFilesDir(): File = baseDir
            override fun getNoBackupFilesDir(): File = baseDir
            override fun getCacheDir(): File = cacheDir
            override fun getSystemService(name: String): Any? = null
            override fun getResources(): Resources = stubResources
        }
        val httpClient = OkHttpClient.Builder().build()
        val gson = Gson()
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        val apkMirrorService = Retrofit.Builder()
            .client(httpClient)
            .baseUrl("https://www.apkmirror.com")
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
            .create(ApkMirrorService::class.java)
        return UpdatesRepository(
            appsRepository = AppsRepository(context = fakeContext, prefs = prefs),
            apkMirrorRepository = ApkMirrorRepository(apkMirrorService, fakeContext.packageManager, httpClient),
            playRepository = PlayRepository(
                fakeContext,
                PlayHttpClient(Cache(tempFolder.newFolder("ar_play_${System.nanoTime()}"), 1024L * 1024L)),
                gson,
                prefs
            ),
            izzyOnDroidRepository = IzzyOnDroidRepository(fakeContext, httpClient, gson, prefs, mappingManager),
            gitHubRepository = GitHubRepository(fakeContext, httpClient, gson, prefs, mappingManager),
            gitLabRepository = GitLabRepository(fakeContext, httpClient, gson, prefs, mappingManager),
            prefs = prefs,
            repoMappingManager = mappingManager
        )
    }
}
