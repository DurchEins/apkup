package com.apkup

import android.app.Activity
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Resources
import android.provider.Settings
import com.apkup.data.snack.SnackVisualType
import com.apkup.data.snack.TextSnack
import com.apkup.data.ui.AppInstallStatus
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.Link
import com.apkup.data.ui.UpdateCheckResult
import com.apkup.service.ApkMirrorService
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
import com.apkup.util.AppLifecycleTracker
import com.apkup.util.Badger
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
import com.apkup.util.play.PlayHttpClient
import com.apkup.viewmodel.UpdatesViewModel
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream

@OptIn(ExperimentalCoroutinesApi::class)
class SessionInstallerBalTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val viewModelsToClear = mutableListOf<ViewModel>()

    @Before
    fun setUpMainDispatcher() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDownMainDispatcher() {
        runBlocking {
            viewModelsToClear.forEach { it.viewModelScope.coroutineContext[Job]?.cancelAndJoin() }
        }
        viewModelsToClear.clear()
        Dispatchers.resetMain()
    }

    private class StubActivity : Activity()

    private class FailingShizukuBridge : ShizukuBridge {
        var executeCalls = 0
        override fun isPackageInstalled(): Boolean = true
        override fun pingBinder(): Boolean = true
        override fun isPermissionGranted(): Boolean = true
        override fun requestPermission(requestCode: Int) {}
        override fun observeEvents(
            onPermissionResult: (Boolean) -> Unit,
            onBinderChanged: () -> Unit
        ): () -> Unit = {}
        override suspend fun awaitPermissionResult(timeoutMs: Long): Boolean = true
        override fun executeShizukuInstall(
            id: Int,
            packageName: String,
            parts: List<InstallPart>,
            allowDowngrade: Boolean
        ): Boolean {
            executeCalls++
            throw RuntimeException("Shizuku binder died mid-install")
        }
    }

    private class FailingRootShellExecutor : RootShellExecutor {
        override fun runCommand(command: String): RootCommandOutput {
            return when {
                command == "id" -> RootCommandOutput(0, "uid=0(root) gid=0(root)")
                else -> RootCommandOutput(1, "generic root pm failure")
            }
        }

        override fun pipeToCommand(command: String, input: InputStream): RootCommandOutput {
            val unused = input.readBytes()
            return if (unused.size >= 0) RootCommandOutput(1, "generic pipe failure") else RootCommandOutput(1, "")
        }
    }

    private fun dummyParts(): List<InstallPart> = listOf(
        InstallPart(name = "base.apk", sizeBytes = 4L) { ByteArrayInputStream(byteArrayOf(1, 2, 3, 4)) }
    )

    private fun resetLifecycleToBackground() {
        val activity = StubActivity()
        while (AppLifecycleTracker.isAppInForeground) {
            AppLifecycleTracker.onActivityStopped(activity)
        }
    }

    private fun createStubContext(baseDir: File, cacheDir: File): Context {
        @Suppress("DEPRECATION")
        val stubResources = object : Resources(null, null, null) {
            override fun getString(id: Int): String = when (id) {
                R.string.permission_install_unknown_apps_title -> "Permission Required"
                R.string.install_failure_permission_required -> "%1\$s needs Install unknown apps permission."
                else -> "stub"
            }

            override fun getString(id: Int, vararg formatArgs: Any?): String = when (id) {
                R.string.install_failure_permission_required ->
                    "${formatArgs.firstOrNull()} needs Install unknown apps permission."
                else -> "stub"
            }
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

    @Test
    fun `AppLifecycleTracker accurately tracks foreground transitions across activities`() {
        val activity1 = StubActivity()
        val activity2 = StubActivity()

        // Starting state should be false if no activities have started or after stopping
        while (AppLifecycleTracker.isAppInForeground) {
            AppLifecycleTracker.onActivityStopped(activity1)
        }
        assertFalse(AppLifecycleTracker.isAppInForeground)

        // First activity starts -> app enters foreground
        AppLifecycleTracker.onActivityStarted(activity1)
        assertTrue("App must be in foreground when activity 1 is started", AppLifecycleTracker.isAppInForeground)

        // Second activity starts (e.g. SettingsActivity opened over MainActivity)
        AppLifecycleTracker.onActivityStarted(activity2)
        assertTrue("App must remain in foreground when activity 2 is started", AppLifecycleTracker.isAppInForeground)

        // Activity 1 stopped (covered) -> still in foreground because Activity 2 is visible
        AppLifecycleTracker.onActivityStopped(activity1)
        assertTrue("App must remain in foreground as long as at least 1 activity is started", AppLifecycleTracker.isAppInForeground)

        // Activity 2 stopped -> app placed in background
        AppLifecycleTracker.onActivityStopped(activity2)
        assertFalse("App must be in background when all activities are stopped", AppLifecycleTracker.isAppInForeground)
    }

    @Test
    fun `SessionInstaller declares required BAL and notification constants`() {
        assertEquals("com.apkup.action.PACKAGE_INSTALL_STATUS", SessionInstaller.INSTALL_ACTION)
        assertEquals("com.apkup.action.PACKAGE_INSTALL_CANCEL", SessionInstaller.INSTALL_CANCEL_ACTION)
        assertEquals(8000, SessionInstaller.NOTIFICATION_ID_CONFIRM_BASE)
        assertEquals(7999, SessionInstaller.NOTIFICATION_ID_INSTALL_PERMISSION)
        assertEquals("apkup_install_confirm_channel", SessionInstaller.CONFIRM_NOTIFICATION_CHANNEL_ID)
    }

    @Test
    fun `strings xml contains all required notification channel and BAL prompt resources`() {
        val stringsFile = File("src/main/res/values/strings.xml").takeIf { it.exists() }
            ?: File("app/src/main/res/values/strings.xml")

        assertTrue("strings.xml must exist", stringsFile.exists())
        val content = stringsFile.readText()

        assertTrue(content.contains("name=\"notification_channel_downloads\""))
        assertTrue(content.contains("name=\"notification_channel_downloads_desc\""))
        assertTrue(content.contains("name=\"action_cancel\""))
        assertTrue(content.contains("name=\"notification_download_starting\""))
        assertTrue(content.contains("name=\"notification_download_progress\""))
        assertTrue(content.contains("name=\"notification_install_channel_name\""))
        assertTrue(content.contains("name=\"notification_install_channel_desc\""))
        assertTrue(content.contains("name=\"notification_install_confirm_title\""))
        assertTrue(content.contains("name=\"notification_install_confirm_text\""))
        assertTrue(content.contains("name=\"notification_install_permission_title\""))
        assertTrue(content.contains("name=\"notification_install_permission_text\""))
        assertTrue(content.contains("name=\"install_failure_reason_permission\""))
        assertTrue(content.contains("name=\"install_failure_permission_required\""))
    }

    @Test
    fun `resolveInstallPermissionSettingsAction prefers unknown app sources and falls back to app details`() {
        val fakeCtx = createStubContext(tempFolder.newFolder("perm_files"), tempFolder.newFolder("perm_cache"))

        val (primaryAction, primaryPkg) = SessionInstaller.resolveInstallPermissionSettingsAction(
            context = fakeCtx,
            canResolveAction = { _, action, _ -> action == Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES }
        )
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, primaryAction)
        assertEquals("com.apkup", primaryPkg)

        val (fallbackAction, fallbackPkg) = SessionInstaller.resolveInstallPermissionSettingsAction(
            context = fakeCtx,
            canResolveAction = { _, _, _ -> false }
        )
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, fallbackAction)
        assertEquals("com.apkup", fallbackPkg)
    }

    @Test
    fun `postInstallPermissionNotification fails fast when notifications are disabled`() {
        val fakeCtx = createStubContext(tempFolder.newFolder("notif_files"), tempFolder.newFolder("notif_cache"))
        val installer = SessionInstaller(
            context = fakeCtx,
            installLog = InstallLog(),
            prefs = Prefs(InMemoryPrefsBackend())
        )
        val posted = installer.postInstallPermissionNotification(
            context = fakeCtx,
            id = 42,
            packageName = "org.example.app",
            notificationsEnabledOverride = { false }
        )
        assertFalse("Disabled notifications must fail fast without throwing or blocking", posted)
    }

    @Test
    fun `postConfirmationNotification fails fast when confirm channel has IMPORTANCE_NONE`() {
        val fakeCtx = createStubContext(tempFolder.newFolder("confirm_chan_files"), tempFolder.newFolder("confirm_chan_cache"))
        val installer = SessionInstaller(
            context = fakeCtx,
            installLog = InstallLog(),
            prefs = Prefs(InMemoryPrefsBackend())
        )
        val posted = installer.postConfirmationNotification(
            context = fakeCtx,
            id = 43,
            packageName = "org.example.app",
            confirmIntent = Intent("android.content.pm.action.CONFIRM_INSTALL"),
            sessionToken = "tok-muted",
            notificationsEnabledOverride = { true },
            channelImportanceOverride = { NotificationManager.IMPORTANCE_NONE }
        )
        assertFalse("Muted confirmation channel (IMPORTANCE_NONE) must fail fast instead of hanging until timeout", posted)
    }

    @Test
    fun `postInstallPermissionNotification fails fast when confirm channel has IMPORTANCE_NONE`() {
        val fakeCtx = createStubContext(tempFolder.newFolder("perm_chan_files"), tempFolder.newFolder("perm_chan_cache"))
        val installer = SessionInstaller(
            context = fakeCtx,
            installLog = InstallLog(),
            prefs = Prefs(InMemoryPrefsBackend())
        )
        val posted = installer.postInstallPermissionNotification(
            context = fakeCtx,
            id = 44,
            packageName = "org.example.app",
            notificationsEnabledOverride = { true },
            channelImportanceOverride = { NotificationManager.IMPORTANCE_NONE }
        )
        assertFalse("Muted confirmation channel (IMPORTANCE_NONE) must fail fast for install permission notification", posted)
    }

    @Test
    fun `openNotificationSettingsWithStarter prefers channel settings when only channel is blocked and falls back gracefully`() {
        val fakeCtx = createStubContext(tempFolder.newFolder("notif_settings_files"), tempFolder.newFolder("notif_settings_cache"))

        // 1. Channel blocked -> opens ACTION_CHANNEL_NOTIFICATION_SETTINGS directly
        val channelCalls = mutableListOf<Triple<String, String, String?>>()
        assertTrue(
            SessionInstaller.openNotificationSettingsWithStarter(
                context = fakeCtx,
                channelBlockStateOverride = { SessionInstaller.NotificationBlockState.CONFIRM_CHANNEL_BLOCKED }
            ) { _, action, pkg, channelId ->
                channelCalls += Triple(action, pkg, channelId)
            }
        )
        assertEquals(
            listOf(
                Triple(
                    Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS,
                    "com.apkup",
                    SessionInstaller.CONFIRM_NOTIFICATION_CHANNEL_ID
                )
            ),
            channelCalls
        )

        // 2. Channel blocked but channel settings activity unavailable -> falls back to app notification settings
        val fallbackAppCalls = mutableListOf<Triple<String, String, String?>>()
        assertTrue(
            SessionInstaller.openNotificationSettingsWithStarter(
                context = fakeCtx,
                channelBlockStateOverride = { SessionInstaller.NotificationBlockState.CONFIRM_CHANNEL_BLOCKED }
            ) { _, action, pkg, channelId ->
                fallbackAppCalls += Triple(action, pkg, channelId)
                if (action == Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS) {
                    throw ActivityNotFoundException("Channel settings unsupported")
                }
            }
        )
        assertEquals(
            listOf(
                Triple(
                    Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS,
                    "com.apkup",
                    SessionInstaller.CONFIRM_NOTIFICATION_CHANNEL_ID
                ),
                Triple(Settings.ACTION_APP_NOTIFICATION_SETTINGS, "com.apkup", null)
            ),
            fallbackAppCalls
        )

        // 3. Both notification settings activities unavailable -> falls back to App Info
        val fallbackAppInfoCalls = mutableListOf<String>()
        assertTrue(
            SessionInstaller.openNotificationSettingsWithStarter(
                context = fakeCtx,
                channelBlockStateOverride = { SessionInstaller.NotificationBlockState.APP_NOTIFICATIONS_DISABLED }
            ) { _, action, _, _ ->
                fallbackAppInfoCalls += action
                if (action != Settings.ACTION_APPLICATION_DETAILS_SETTINGS) {
                    throw ActivityNotFoundException("Unsupported: $action")
                }
            }
        )
        assertEquals(
            listOf(
                Settings.ACTION_APP_NOTIFICATION_SETTINGS,
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS
            ),
            fallbackAppInfoCalls
        )

        // 4. Explicit preferredChannelId opens channel settings when app notifications are allowed
        val explicitChannelCalls = mutableListOf<Triple<String, String, String?>>()
        assertTrue(
            SessionInstaller.openNotificationSettingsWithStarter(
                context = fakeCtx,
                channelBlockStateOverride = { SessionInstaller.NotificationBlockState.ALLOWED },
                preferredChannelId = SessionInstaller.CONFIRM_NOTIFICATION_CHANNEL_ID
            ) { _, action, pkg, channelId ->
                explicitChannelCalls += Triple(action, pkg, channelId)
            }
        )
        assertEquals(
            listOf(
                Triple(
                    Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS,
                    "com.apkup",
                    SessionInstaller.CONFIRM_NOTIFICATION_CHANNEL_ID
                )
            ),
            explicitChannelCalls
        )

        // 5. Explicit preferredChannelId skips channel settings when app notifications are globally disabled
        val appDisabledExplicitCalls = mutableListOf<Triple<String, String, String?>>()
        assertTrue(
            SessionInstaller.openNotificationSettingsWithStarter(
                context = fakeCtx,
                channelBlockStateOverride = { SessionInstaller.NotificationBlockState.APP_NOTIFICATIONS_DISABLED },
                preferredChannelId = SessionInstaller.CONFIRM_NOTIFICATION_CHANNEL_ID
            ) { _, action, pkg, channelId ->
                appDisabledExplicitCalls += Triple(action, pkg, channelId)
            }
        )
        assertEquals(
            listOf(
                Triple(Settings.ACTION_APP_NOTIFICATION_SETTINGS, "com.apkup", null)
            ),
            appDisabledExplicitCalls
        )
    }

    @Test
    fun `silent installer fallback emits INSTALL_PERMISSION_REQUIRED with snack=true in foreground and posts notification in background`() = runBlocking {
        // 1. Foreground: Shizuku + Root enabled (silent installer ready & cached), both fall back to PackageInstaller
        //    with REQUEST_INSTALL_PACKAGES denied -> emits INSTALL_PERMISSION_REQUIRED, snack=true, NO background notification.
        resetLifecycleToBackground()
        val fgActivity = StubActivity()
        AppLifecycleTracker.onActivityStarted(fgActivity)
        try {
            val prefs = Prefs(InMemoryPrefsBackend()).apply {
                useShizukuInstaller.put(true)
                useRootInstaller.put(true)
            }
            val installLog = InstallLog()
            val shizuku = FailingShizukuBridge()
            val rootInstaller = RootInstaller(FailingRootShellExecutor())
            // Prime RootInstaller 30s availability cache so isSilentInstallerReady() returns true
            assertTrue(rootInstaller.isRootAvailable())

            var bgNotificationCount = 0
            var emittedStatus: AppInstallStatus? = null
            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                emittedStatus = installLog.status().first()
            }

            val installer = SessionInstaller(
                context = null,
                installLog = installLog,
                prefs = prefs,
                shizukuBridgeOverride = shizuku,
                rootInstallerOverride = rootInstaller,
                deviceSdkIntOverride = 35,
                targetSdkResolverOverride = { 35 },
                canRequestPackageInstallsOverride = { false },
                permissionNotificationPosterOverride = { _, _ ->
                    bgNotificationCount++
                    true
                }
            )
            assertTrue("Silent installer should still appear ready via cached state", installer.isSilentInstallerReady())
            assertFalse(installer.installParts(101, "org.example.fg", dummyParts()))
            collector.join()

            assertEquals(1, shizuku.executeCalls)
            assertEquals(0, bgNotificationCount)
            assertEquals(InstallFailureReason.INSTALL_PERMISSION_REQUIRED, emittedStatus?.failureReason)
            assertTrue("Fallback permission failure must emit snack = true", emittedStatus?.snack == true)
            assertFalse(emittedStatus?.success ?: true)
            assertEquals("org.example.fg", emittedStatus?.packageName)
        } finally {
            resetLifecycleToBackground()
        }

        // 2. Background: same fallback -> emits INSTALL_PERMISSION_REQUIRED, snack=true, AND posts BAL-safe notification.
        run {
            resetLifecycleToBackground()
            val prefs = Prefs(InMemoryPrefsBackend()).apply {
                useRootInstaller.put(true)
            }
            val installLog = InstallLog()
            val rootInstaller = RootInstaller(FailingRootShellExecutor())
            assertTrue(rootInstaller.isRootAvailable())

            val postedPackages = mutableListOf<String>()
            var emittedStatus: AppInstallStatus? = null
            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                emittedStatus = installLog.status().first()
            }

            val installer = SessionInstaller(
                context = null,
                installLog = installLog,
                prefs = prefs,
                rootInstallerOverride = rootInstaller,
                deviceSdkIntOverride = 35,
                targetSdkResolverOverride = { 35 },
                canRequestPackageInstallsOverride = { false },
                permissionNotificationPosterOverride = { _, pkg ->
                    postedPackages += pkg
                    true
                }
            )
            assertFalse(installer.installParts(102, "org.example.bg", dummyParts()))
            collector.join()

            assertEquals(listOf("org.example.bg"), postedPackages)
            assertEquals(InstallFailureReason.INSTALL_PERMISSION_REQUIRED, emittedStatus?.failureReason)
            assertTrue(emittedStatus?.snack == true)
        }
    }

    @Test
    fun `UpdatesViewModel triggers InstallPermissionDialog only in foreground and emits clear error snackbar`() = runBlocking {
        val baseDir = tempFolder.newFolder("vm_files")
        val cacheDir = tempFolder.newFolder("vm_cache")
        val fakeContext = createStubContext(baseDir, cacheDir)
        val prefs = Prefs(InMemoryPrefsBackend())
        val installLog = InstallLog()
        val snackBar = SnackBar()
        val stringer = Stringer(fakeContext)
        val gson = Gson()
        val httpClient = OkHttpClient.Builder().build()
        val downloader = Downloader(httpClient, httpClient)
        val installer = SessionInstaller(
            context = fakeContext,
            installLog = installLog,
            prefs = prefs,
            snackBar = snackBar,
            stringer = stringer,
            canRequestPackageInstallsOverride = { false }
        )
        val appsRepo = AppsRepository(fakeContext, prefs)
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        val apkMirrorService = Retrofit.Builder()
            .baseUrl("https://www.apkmirror.com")
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
            .create(ApkMirrorService::class.java)
        val updatesRepo = UpdatesRepository(
            appsRepository = appsRepo,
            apkMirrorRepository = ApkMirrorRepository(apkMirrorService, fakeContext.packageManager, httpClient),
            playRepository = PlayRepository(
                fakeContext,
                PlayHttpClient(Cache(tempFolder.newFolder("vm_play_cache"), 1024L * 1024L)),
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
            context = fakeContext
        ).also { viewModelsToClear += it }

        val update = AppUpdate(
            id = 501,
            name = "Demo App",
            packageName = "org.example.demo",
            version = "2.0.0",
            oldVersion = "1.0.0",
            versionCode = 20L,
            oldVersionCode = 10L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/demo/releases/download/v2.0.0/app.apk")
        )
        updatesRepo.saveSnapshotToCache(
            UpdateCheckResult(
                updates = listOf(update),
                successfulRequests = 1,
                failedRequests = 0,
                totalApps = 1
            )
        )
        assertTrue(vm.restoreCacheImmediately())
        val restoredUpdate = vm.state().value.updates().single()

        // 1. Background: INSTALL_PERMISSION_REQUIRED must NOT open the foreground dialog
        vm.setAppInForeground(false)
        assertFalse(vm.showInstallPermissionDialog.value)
        val bgSnackDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5_000L) {
                snackBar.flow()
                    .filterIsInstance<TextSnack>()
                    .first()
            }
        }
        installLog.beginInstall(restoredUpdate.id)
        assertTrue(
            installLog.emitStatus(
                AppInstallStatus(
                    success = false,
                    id = restoredUpdate.id,
                    snack = true,
                    failureReason = InstallFailureReason.INSTALL_PERMISSION_REQUIRED,
                    packageName = restoredUpdate.packageName
                )
            )
        )
        bgSnackDeferred.await()
        assertFalse("Background failure must not trigger foreground dialog", vm.showInstallPermissionDialog.value)

        // 2. Foreground: INSTALL_PERMISSION_REQUIRED opens InstallPermissionDialog and emits error snackbar
        vm.setAppInForeground(true)
        val snackDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5_000L) {
                snackBar.flow()
                    .filterIsInstance<TextSnack>()
                    .first()
            }
        }
        val dialogDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5_000L) {
                vm.showInstallPermissionDialog.first { it }
            }
        }
        installLog.beginInstall(restoredUpdate.id)
        assertTrue(
            installLog.emitStatus(
                AppInstallStatus(
                    success = false,
                    id = restoredUpdate.id,
                    snack = true,
                    failureReason = InstallFailureReason.INSTALL_PERMISSION_REQUIRED,
                    packageName = restoredUpdate.packageName
                )
            )
        )

        val snack = snackDeferred.await()
        assertEquals(SnackVisualType.ERROR, snack.visualType)
        assertTrue("Expected app name in snack: ${snack.message}", snack.message.contains("Demo App"))
        assertTrue("Expected permission hint in snack: ${snack.message}", snack.message.contains("Install unknown apps"))
        assertTrue("Foreground failure must trigger InstallPermissionDialog", dialogDeferred.await())
    }
}
