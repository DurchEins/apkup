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
import okhttp3.Cache
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.File

class ApkUpAutomationDispatcherTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun buildPrefs(
        master: Boolean = false,
        broadcastAutomation: Boolean = false,
        readCheck: Boolean = false,
        interactiveAsk: Boolean = false,
        installOnCommand: Boolean = false,
        useShizukuInstaller: Boolean = false,
        useRootInstaller: Boolean = false
    ): Prefs = Prefs(InMemoryPrefsBackend()).apply {
        agentAutomationMasterEnabled.put(master)
        broadcastAutomationEnabled.put(broadcastAutomation)
        agentAutomationReadCheckEnabled.put(readCheck)
        agentAutomationInteractiveAskEnabled.put(interactiveAsk)
        agentAutomationInstallOnCommandEnabled.put(installOnCommand)
        this.useShizukuInstaller.put(useShizukuInstaller)
        this.useRootInstaller.put(useRootInstaller)
    }

    @Test
    fun `all actions fail closed when master switch is disabled`() {
        val prefs = buildPrefs(master = false, broadcastAutomation = true, readCheck = true, interactiveAsk = true, installOnCommand = true)
        var checkCalls = 0
        var installPkgCalls = 0
        var installAllCalls = 0
        val dispatcher = ApkUpAutomationDispatcher(
            policy = AgentAutomationPolicy(prefs),
            onScheduleCheckUpdates = { checkCalls++ },
            onScheduleInstallPackage = { installPkgCalls++ },
            onScheduleInstallAll = { installAllCalls++ },
            onReadCachedStatus = { CachedStatusSnapshot(5, 1_700_000_000_000L) }
        )

        val checkRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_CHECK_UPDATES)
        val statusRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_GET_STATUS)
        val installPkgRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_INSTALL_UPDATE, "com.example.app")
        val installAllRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_INSTALL_ALL_UPDATES)

        assertEquals(ApkUpAutomationContract.RESULT_DENIED, checkRes.resultCode)
        assertEquals(ApkUpAutomationContract.RESULT_DENIED, statusRes.resultCode)
        assertEquals(ApkUpAutomationContract.RESULT_DENIED, installPkgRes.resultCode)
        assertEquals(ApkUpAutomationContract.RESULT_DENIED, installAllRes.resultCode)
        assertEquals(0, checkCalls)
        assertEquals(0, installPkgCalls)
        assertEquals(0, installAllCalls)
    }

    @Test
    fun `all actions fail closed when broadcast automation switch is disabled even if master is enabled`() {
        val prefs = buildPrefs(master = true, broadcastAutomation = false, readCheck = true, interactiveAsk = true, installOnCommand = true)
        var checkCalls = 0
        var installPkgCalls = 0
        var installAllCalls = 0
        val dispatcher = ApkUpAutomationDispatcher(
            policy = AgentAutomationPolicy(prefs),
            onScheduleCheckUpdates = { checkCalls++ },
            onScheduleInstallPackage = { installPkgCalls++ },
            onScheduleInstallAll = { installAllCalls++ },
            onReadCachedStatus = { CachedStatusSnapshot(5, 1_700_000_000_000L) }
        )

        val checkRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_CHECK_UPDATES)
        val statusRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_GET_STATUS)
        val installPkgRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_INSTALL_UPDATE, "com.example.app")
        val installAllRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_INSTALL_ALL_UPDATES)

        assertEquals(ApkUpAutomationContract.RESULT_DENIED, checkRes.resultCode)
        assertEquals(ApkUpAutomationContract.RESULT_DENIED, statusRes.resultCode)
        assertEquals(ApkUpAutomationContract.RESULT_DENIED, installPkgRes.resultCode)
        assertEquals(ApkUpAutomationContract.RESULT_DENIED, installAllRes.resultCode)
        assertEquals(0, checkCalls)
        assertEquals(0, installPkgCalls)
        assertEquals(0, installAllCalls)
    }

    @Test
    fun `check updates and get status require read capability and return expected data`() {
        val prefs = buildPrefs(master = true, broadcastAutomation = true, readCheck = true, installOnCommand = false)
        var checkCalls = 0
        val dispatcher = ApkUpAutomationDispatcher(
            policy = AgentAutomationPolicy(prefs),
            onScheduleCheckUpdates = { checkCalls++ },
            onScheduleInstallPackage = {},
            onScheduleInstallAll = {},
            onReadCachedStatus = { CachedStatusSnapshot(3, 123_456L) }
        )

        val checkRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_CHECK_UPDATES)
        val statusRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_GET_STATUS)
        val installRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_INSTALL_UPDATE, "com.example.app")

        assertEquals(ApkUpAutomationContract.RESULT_OK, checkRes.resultCode)
        assertEquals("ACCEPTED", checkRes.status)
        assertEquals(1, checkCalls)

        assertEquals(ApkUpAutomationContract.RESULT_OK, statusRes.resultCode)
        assertEquals("OK", statusRes.status)
        assertEquals(3, statusRes.pendingUpdatesCount)
        assertEquals(123_456L, statusRes.lastCheckEpochMillis)

        assertEquals(ApkUpAutomationContract.RESULT_DENIED, installRes.resultCode)
        assertNull(installRes.pendingUpdatesCount)
    }

    @Test
    fun `install update validates package name and queues clean package`() {
        val prefs = buildPrefs(
            master = true,
            broadcastAutomation = true,
            readCheck = true,
            installOnCommand = true,
            useShizukuInstaller = true
        )
        val queuedPackages = mutableListOf<String>()
        var installAllCalls = 0
        val dispatcher = ApkUpAutomationDispatcher(
            policy = AgentAutomationPolicy(prefs),
            onScheduleCheckUpdates = {},
            onScheduleInstallPackage = { queuedPackages += it },
            onScheduleInstallAll = { installAllCalls++ },
            onReadCachedStatus = { CachedStatusSnapshot(0, 0L) }
        )

        val missingPkg = dispatcher.dispatch(ApkUpAutomationContract.ACTION_INSTALL_UPDATE, null)
        val blankPkg = dispatcher.dispatch(ApkUpAutomationContract.ACTION_INSTALL_UPDATE, "   ")
        val traversalPkg = dispatcher.dispatch(ApkUpAutomationContract.ACTION_INSTALL_UPDATE, "../com.evil")
        val validPkg = dispatcher.dispatch(ApkUpAutomationContract.ACTION_INSTALL_UPDATE, "  org.mozilla.firefox ")
        val installAll = dispatcher.dispatch(ApkUpAutomationContract.ACTION_INSTALL_ALL_UPDATES)

        assertEquals(ApkUpAutomationContract.RESULT_INVALID_ARGUMENT, missingPkg.resultCode)
        assertEquals(ApkUpAutomationContract.RESULT_INVALID_ARGUMENT, blankPkg.resultCode)
        assertEquals(ApkUpAutomationContract.RESULT_INVALID_ARGUMENT, traversalPkg.resultCode)

        assertEquals(ApkUpAutomationContract.RESULT_OK, validPkg.resultCode)
        assertEquals("QUEUED", validPkg.status)
        assertEquals(listOf("org.mozilla.firefox"), queuedPackages)

        assertEquals(ApkUpAutomationContract.RESULT_OK, installAll.resultCode)
        assertEquals(1, installAllCalls)
    }

    @Test
    fun `unknown or null action returns unsupported`() {
        val prefs = buildPrefs(master = true, broadcastAutomation = true, readCheck = true, installOnCommand = true)
        val dispatcher = ApkUpAutomationDispatcher(
            policy = AgentAutomationPolicy(prefs),
            onScheduleCheckUpdates = {},
            onScheduleInstallPackage = {},
            onScheduleInstallAll = {},
            onReadCachedStatus = { CachedStatusSnapshot(0, 0L) }
        )

        val nullRes = dispatcher.dispatch(null)
        val unknownRes = dispatcher.dispatch("com.apkup.action.UNKNOWN")

        assertEquals(ApkUpAutomationContract.RESULT_UNSUPPORTED_ACTION, nullRes.resultCode)
        assertEquals(ApkUpAutomationContract.RESULT_UNSUPPORTED_ACTION, unknownRes.resultCode)
        assertEquals("UNSUPPORTED_ACTION", unknownRes.status)
    }

    @Test
    fun `install update returns RESULT_PERMISSION_REQUIRED without scheduling worker when preflight reports missing permission`() {
        val prefs = buildPrefs(
            master = true,
            broadcastAutomation = true,
            readCheck = true,
            installOnCommand = true,
            useShizukuInstaller = true
        )
        var checkCalls = 0
        var installPkgCalls = 0
        var installAllCalls = 0
        val dispatcher = ApkUpAutomationDispatcher(
            policy = AgentAutomationPolicy(prefs),
            onScheduleCheckUpdates = { checkCalls++ },
            onScheduleInstallPackage = { installPkgCalls++ },
            onScheduleInstallAll = { installAllCalls++ },
            onReadCachedStatus = { CachedStatusSnapshot(2, 555L) },
            onSingleInstallPreflight = {
                InstallPreflightResult.PermissionRequired("Install unknown apps permission missing.")
            },
            onBatchInstallPreflight = {
                InstallPreflightResult.SilentInstallerNotReady("Shizuku is disconnected.")
            }
        )

        val singleRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_INSTALL_UPDATE, "org.mozilla.firefox")
        val batchRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_INSTALL_ALL_UPDATES)
        val checkRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_CHECK_UPDATES)
        val statusRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_GET_STATUS)

        assertEquals(ApkUpAutomationContract.RESULT_PERMISSION_REQUIRED, singleRes.resultCode)
        assertEquals(ApkUpAutomationContract.STATUS_PERMISSION_REQUIRED, singleRes.status)
        assertEquals(0, installPkgCalls)

        assertEquals(ApkUpAutomationContract.RESULT_INSTALLER_NOT_READY, batchRes.resultCode)
        assertEquals(ApkUpAutomationContract.STATUS_INSTALLER_NOT_READY, batchRes.status)
        assertEquals(0, installAllCalls)

        // Read/check actions must remain unaffected by install preflight status
        assertEquals(ApkUpAutomationContract.RESULT_OK, checkRes.resultCode)
        assertEquals("ACCEPTED", checkRes.status)
        assertEquals(1, checkCalls)

        assertEquals(ApkUpAutomationContract.RESULT_OK, statusRes.resultCode)
        assertEquals("OK", statusRes.status)
        assertEquals(2, statusRes.pendingUpdatesCount)
        assertEquals(555L, statusRes.lastCheckEpochMillis)
    }

    @Test
    fun `install all updates is denied when neither Shizuku nor Root silent installer is enabled`() {
        val prefs = buildPrefs(
            master = true,
            broadcastAutomation = true,
            readCheck = true,
            installOnCommand = true,
            useShizukuInstaller = false,
            useRootInstaller = false
        )
        var installAllCalls = 0
        val queuedPackages = mutableListOf<String>()
        val dispatcher = ApkUpAutomationDispatcher(
            policy = AgentAutomationPolicy(prefs),
            onScheduleCheckUpdates = {},
            onScheduleInstallPackage = { queuedPackages += it },
            onScheduleInstallAll = { installAllCalls++ },
            onReadCachedStatus = { CachedStatusSnapshot(0, 0L) }
        )

        val installAllRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_INSTALL_ALL_UPDATES)
        val singleInstallRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_INSTALL_UPDATE, "org.mozilla.firefox")

        assertEquals(ApkUpAutomationContract.RESULT_DENIED, installAllRes.resultCode)
        assertEquals("DENIED", installAllRes.status)
        assertTrue(installAllRes.message.contains("Shizuku", ignoreCase = true))
        assertTrue(installAllRes.message.contains("Root", ignoreCase = true))
        assertEquals(0, installAllCalls)

        // Single-package install can still fall back to Android's interactive installer
        assertEquals(ApkUpAutomationContract.RESULT_OK, singleInstallRes.resultCode)
        assertEquals(listOf("org.mozilla.firefox"), queuedPackages)
    }

    @Test
    fun `install all updates queues when Root silent installer is enabled`() {
        val prefs = buildPrefs(
            master = true,
            broadcastAutomation = true,
            readCheck = true,
            installOnCommand = true,
            useShizukuInstaller = false,
            useRootInstaller = true
        )
        var installAllCalls = 0
        val dispatcher = ApkUpAutomationDispatcher(
            policy = AgentAutomationPolicy(prefs),
            onScheduleCheckUpdates = {},
            onScheduleInstallPackage = {},
            onScheduleInstallAll = { installAllCalls++ },
            onReadCachedStatus = { CachedStatusSnapshot(0, 0L) }
        )

        val installAllRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_INSTALL_ALL_UPDATES)

        assertEquals(ApkUpAutomationContract.RESULT_OK, installAllRes.resultCode)
        assertEquals("QUEUED", installAllRes.status)
        assertEquals(1, installAllCalls)
    }

    @Test
    fun `readFilteredCachedStatusSnapshot filters ignored apps, ignored versions, ignored entries, and watched apps`() {
        val prefs = buildPrefs(master = true, broadcastAutomation = true, readCheck = true)
        val updatesRepo = createUpdatesRepository(prefs)

        // Empty cache returns 0 pending updates and 0L timestamp
        val emptySnapshot = readFilteredCachedStatusSnapshot(updatesRepo, prefs, emptyList())
        assertEquals(0, emptySnapshot.pendingUpdatesCount)
        assertEquals(0L, emptySnapshot.lastCheckEpochMillis)

        val visibleUpdate = AppUpdate(
            name = "Firefox",
            packageName = "org.mozilla.firefox",
            version = "133.0",
            oldVersion = "132.0",
            versionCode = 101L,
            oldVersionCode = 100L,
            source = GitHubSource,
            link = Link.Url("https://github.com/mozilla/firefox/releases/download/133.0/app.apk")
        )
        val ignoredAppUpdate = AppUpdate(
            name = "Ignored App",
            packageName = "com.example.ignored",
            version = "2.0.0",
            oldVersion = "1.0.0",
            versionCode = 20L,
            oldVersionCode = 10L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/ignored/releases/download/2.0.0/app.apk")
        )
        val ignoredVersionIdUpdate = AppUpdate(
            name = "Skipped Id App",
            packageName = "com.example.skippedid",
            version = "3.0.0",
            oldVersion = "2.0.0",
            versionCode = 30L,
            oldVersionCode = 20L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/skippedid/releases/download/3.0.0/app.apk")
        )
        val ignoredVersionEntryUpdate = AppUpdate(
            name = "Skipped Entry App",
            packageName = "com.example.skippedentry",
            version = "4.0.0",
            oldVersion = "3.0.0",
            versionCode = 40L,
            oldVersionCode = 30L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/skippedentry/releases/download/4.0.0/app.apk")
        )
        val watchedOnlyUpdate = AppUpdate(
            name = "Watched App",
            packageName = "com.example.watched",
            version = "5.0.0",
            oldVersion = "",
            versionCode = 50L,
            oldVersionCode = -1L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/watched/releases/download/5.0.0/app.apk")
        )
        val uninstalledUpdate = AppUpdate(
            name = "Removed App",
            packageName = "com.example.removed",
            version = "6.0.0",
            oldVersion = "5.0.0",
            versionCode = 60L,
            oldVersionCode = 50L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/removed/releases/download/6.0.0/app.apk")
        )

        prefs.ignoredApps.put(listOf("com.example.ignored"))
        prefs.ignoredVersions.put(listOf(ignoredVersionIdUpdate.id))
        prefs.addIgnoredVersionEntry(
            IgnoredVersionEntry(
                id = ignoredVersionEntryUpdate.id,
                packageName = "com.example.skippedentry",
                appName = "Skipped Entry App",
                version = "4.0.0",
                versionCode = 40L
            )
        )
        prefs.writeCachedSnapshot(
            CachedUpdateSnapshot(
                timestampMillis = 1_750_000_000_000L,
                updates = listOf(
                    visibleUpdate.toCachedDto(),
                    ignoredAppUpdate.toCachedDto(),
                    ignoredVersionIdUpdate.toCachedDto(),
                    ignoredVersionEntryUpdate.toCachedDto(),
                    watchedOnlyUpdate.toCachedDto(),
                    uninstalledUpdate.toCachedDto()
                )
            )
        )

        val installedApps = listOf(
            AppInstalled(name = "Firefox", packageName = "org.mozilla.firefox", version = "132.0", versionCode = 100L),
            AppInstalled(name = "Ignored App", packageName = "com.example.ignored", version = "1.0.0", versionCode = 10L),
            AppInstalled(name = "Skipped Id App", packageName = "com.example.skippedid", version = "2.0.0", versionCode = 20L),
            AppInstalled(name = "Skipped Entry App", packageName = "com.example.skippedentry", version = "3.0.0", versionCode = 30L)
        )

        val filtered = readFilteredCachedStatusSnapshot(updatesRepo, prefs, installedApps)
        assertEquals(1, filtered.pendingUpdatesCount)
        assertEquals(1_750_000_000_000L, filtered.lastCheckEpochMillis)

        // Even if installedApps is null, ignoredApps / ignoredVersions / ignoredVersionEntries / watched apps are still filtered
        val filteredWithoutInstalled = readFilteredCachedStatusSnapshot(updatesRepo, prefs, null)
        assertEquals(2, filteredWithoutInstalled.pendingUpdatesCount) // Firefox + Removed App (not in ignored lists)
        assertEquals(1_750_000_000_000L, filteredWithoutInstalled.lastCheckEpochMillis)
    }

    private fun createUpdatesRepository(prefs: Prefs): UpdatesRepository {
        val baseDir = tempFolder.newFolder("auto_base_${System.nanoTime()}")
        val cacheDir = tempFolder.newFolder("auto_cache_${System.nanoTime()}")
        @Suppress("DEPRECATION")
        val stubResources = object : Resources(null, null, null) {
            override fun getString(id: Int): String = "stub"
            override fun getString(id: Int, vararg formatArgs: Any?): String = "stub"
        }
        val fakeContext: Context = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getPackageName(): String = "com.apkup"
            override fun getFilesDir(): File = baseDir
            override fun getNoBackupFilesDir(): File = baseDir
            override fun getCacheDir(): File = cacheDir
            override fun getSystemService(name: String): Any? = null
            override fun getResources(): Resources = stubResources
        }
        val gson = Gson()
        val httpClient = OkHttpClient.Builder().build()
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        val appsRepo = AppsRepository(context = fakeContext, prefs = prefs)
        val apkMirrorService = Retrofit.Builder()
            .client(httpClient)
            .baseUrl("https://www.apkmirror.com")
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
            .create(ApkMirrorService::class.java)
        return UpdatesRepository(
            appsRepository = appsRepo,
            apkMirrorRepository = ApkMirrorRepository(apkMirrorService, fakeContext.packageManager, httpClient),
            playRepository = PlayRepository(
                fakeContext,
                PlayHttpClient(Cache(tempFolder.newFolder("auto_play_${System.nanoTime()}"), 1024L * 1024L)),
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
