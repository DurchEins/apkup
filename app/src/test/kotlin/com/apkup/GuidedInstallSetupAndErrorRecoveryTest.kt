package com.apkup

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import com.apkup.data.ui.AppInstallStatus
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.InstallRecoveryAction
import com.apkup.data.ui.UpdateFailure
import com.apkup.data.ui.buildGitHubIssueUrlForInstallFailure
import com.apkup.data.ui.classifyThrowableFailureReason
import com.apkup.data.ui.resolveDirectRecoveryActions
import com.apkup.data.ui.resolveFailureGuidanceRes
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
import com.apkup.ui.activity.NotificationActionTrampolineActivity
import com.apkup.ui.component.buildFailureDiagnosticText
import com.apkup.util.ApkExportResult
import com.apkup.util.Badger
import com.apkup.util.DownloadFailureException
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
import com.apkup.util.UpdatesNotification
import com.apkup.util.play.PlayHttpClient
import com.apkup.viewmodel.MainViewModel
import com.apkup.viewmodel.SettingsViewModel
import com.apkup.viewmodel.UpdatesViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.apkup.viewmodel.resolveInstallFailureSnackMessageRes
import com.apkup.worker.DownloadCoordinator
import com.apkup.worker.formatApkExportFailureDetail
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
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
import java.io.ByteArrayInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class GuidedInstallSetupAndErrorRecoveryTest {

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

    private fun createMinimalContext(): Context {
        val filesDir = tempFolder.newFolder("guided_files")
        val cacheDir = tempFolder.newFolder("guided_cache")
        return object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = filesDir
            override fun getCacheDir(): File = cacheDir
            override fun getPackageName(): String = "com.apkup"
        }
    }

    private fun createUpdatesViewModel(
        canProceedProvider: () -> Boolean
    ): UpdatesViewModel {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(true)
        }
        val fakeContext = createMinimalContext()
        val okHttp = OkHttpClient.Builder().build()
        val gson = Gson()
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        val apkMirrorService = Retrofit.Builder()
            .baseUrl("https://www.apkmirror.com")
            .client(okHttp)
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
            .create(ApkMirrorService::class.java)
        val appsRepo = AppsRepository(context = fakeContext, prefs = prefs)
        val updatesRepo = UpdatesRepository(
            appsRepository = appsRepo,
            apkMirrorRepository = ApkMirrorRepository(apkMirrorService, null, okHttp),
            playRepository = PlayRepository(
                fakeContext,
                PlayHttpClient(Cache(tempFolder.newFolder("guided_play_cache"), 1024L * 1024L)),
                gson,
                prefs
            ),
            izzyOnDroidRepository = IzzyOnDroidRepository(fakeContext, okHttp, gson, prefs, mappingManager),
            gitHubRepository = GitHubRepository(fakeContext, okHttp, gson, prefs, mappingManager),
            gitLabRepository = GitLabRepository(fakeContext, okHttp, gson, prefs, mappingManager),
            prefs = prefs,
            repoMappingManager = mappingManager
        )
        val bridge = object : ShizukuBridge {
            override fun isPackageInstalled() = true
            override fun pingBinder() = canProceedProvider()
            override fun isPermissionGranted() = canProceedProvider()
            override fun requestPermission(requestCode: Int) = Unit
            override fun observeEvents(onPermissionResult: (Boolean) -> Unit, onBinderChanged: () -> Unit): () -> Unit = {}
            override suspend fun awaitPermissionResult(timeoutMs: Long) = canProceedProvider()
            override fun executeShizukuInstall(
                id: Int,
                packageName: String,
                parts: List<InstallPart>,
                allowDowngrade: Boolean
            ): Boolean = true
        }
        val sessionInstaller = SessionInstaller(
            context = null,
            installLog = InstallLog(),
            prefs = prefs,
            shizukuBridgeOverride = bridge,
            canRequestPackageInstallsOverride = canProceedProvider
        )
        return UpdatesViewModel(
            updatesRepository = updatesRepo,
            installer = sessionInstaller,
            prefs = prefs,
            badger = Badger(),
            downloader = Downloader(okHttp, okHttp),
            snackBar = SnackBar(),
            stringer = Stringer(fakeContext),
            installLog = InstallLog(),
            context = fakeContext
        ).also { viewModelsToClear += it }
    }

    // -------------------------------------------------------------------------
    // Requirement 1: Interrupted install continuation & Android 13+ two-screen flow
    // -------------------------------------------------------------------------

    @Test
    fun `permission continuation auto-resumes when returning with install permission granted`() = runBlocking {
        var canInstall = false
        val vm = createUpdatesViewModel { canInstall }
        val resumedCount = AtomicInteger(0)

        vm.triggerInstallPermissionPrompt {
            resumedCount.incrementAndGet()
        }
        assertTrue(vm.showInstallPermissionDialog.value)

        // User tapped "Open Settings": hide dialog, keep pending action
        vm.dismissInstallPermissionDialog(clearPendingAction = false, reopenOnReturnIfStillMissing = false)
        assertFalse(vm.showInstallPermissionDialog.value)

        // Returning WITHOUT granting permission discards abandoned action (#20)
        vm.resumePendingInstallAfterPermissionReturn().join()
        assertEquals(0, resumedCount.get())
        assertFalse(vm.showInstallPermissionDialog.value)

        // Later return even after permission is granted must NOT unexpectedly re-trigger abandoned action
        canInstall = true
        vm.resumePendingInstallAfterPermissionReturn().join()
        assertEquals(0, resumedCount.get())

        // Fresh prompt -> user opens settings, grants permission, and returns -> executes once
        canInstall = false
        vm.triggerInstallPermissionPrompt {
            resumedCount.incrementAndGet()
        }
        vm.dismissInstallPermissionDialog(clearPendingAction = false, reopenOnReturnIfStillMissing = false)
        canInstall = true
        vm.resumePendingInstallAfterPermissionReturn().join()
        assertEquals(1, resumedCount.get())

        // Subsequent resumes do not re-trigger the consumed action
        vm.resumePendingInstallAfterPermissionReturn().join()
        assertEquals(1, resumedCount.get())
    }

    @Test
    fun `Android 13+ App Info flow reopens permission dialog when still missing and resumes once granted`() = runBlocking {
        var canInstall = false
        val vm = createUpdatesViewModel { canInstall }
        val resumedCount = AtomicInteger(0)

        vm.triggerInstallPermissionPrompt {
            resumedCount.incrementAndGet()
        }
        // User tapped "Open App Info" to unlock restricted settings
        vm.dismissInstallPermissionDialog(clearPendingAction = false, reopenOnReturnIfStillMissing = true)
        assertFalse(vm.showInstallPermissionDialog.value)

        // User returns from App Info before toggling Install Unknown Apps: dialog reopens, action preserved
        vm.resumePendingInstallAfterPermissionReturn().join()
        assertTrue(vm.showInstallPermissionDialog.value)
        assertEquals(0, resumedCount.get())

        // User now taps "Open Settings" and enables Install Unknown Apps
        vm.dismissInstallPermissionDialog(clearPendingAction = false, reopenOnReturnIfStillMissing = false)
        canInstall = true
        vm.resumePendingInstallAfterPermissionReturn().join()
        assertFalse(vm.showInstallPermissionDialog.value)
        assertEquals(1, resumedCount.get())
    }

    @Test
    fun `explicitly dismissing permission dialog clears pending install continuation`() = runBlocking {
        var canInstall = false
        val vm = createUpdatesViewModel { canInstall }
        val resumedCount = AtomicInteger(0)

        vm.triggerInstallPermissionPrompt {
            resumedCount.incrementAndGet()
        }
        vm.dismissInstallPermissionDialog(clearPendingAction = true)

        canInstall = true
        vm.resumePendingInstallAfterPermissionReturn().join()
        assertEquals(0, resumedCount.get())
    }

    // -------------------------------------------------------------------------
    // Requirement 3: Specific localized failure classification & no raw guidance
    // -------------------------------------------------------------------------

    @Test
    fun `classifyThrowableFailureReason classifies download and session failures accurately`() {
        assertEquals(
            InstallFailureReason.DOWNLOAD_HTTP_ERROR,
            classifyThrowableFailureReason(
                DownloadFailureException(InstallFailureReason.DOWNLOAD_HTTP_ERROR, "HTTP 404 Not Found", httpCode = 404),
                isInstallPhase = false
            )
        )
        assertEquals(
            InstallFailureReason.DOWNLOAD_OVERSIZED,
            classifyThrowableFailureReason(
                DownloadFailureException(InstallFailureReason.DOWNLOAD_OVERSIZED, "Exceeds 2GB limit"),
                isInstallPhase = false
            )
        )
        assertEquals(
            InstallFailureReason.NETWORK_OFFLINE,
            classifyThrowableFailureReason(UnknownHostException("Unable to resolve host"), isInstallPhase = false)
        )
        assertEquals(
            InstallFailureReason.NETWORK_OFFLINE,
            classifyThrowableFailureReason(SocketTimeoutException("Read timed out"), isInstallPhase = false)
        )
        assertEquals(
            InstallFailureReason.STORAGE_FULL,
            classifyThrowableFailureReason(IOException("write failed: ENOSPC (No space left on device)"), isInstallPhase = false)
        )
        assertEquals(
            InstallFailureReason.DOWNLOAD_TRUNCATED,
            classifyThrowableFailureReason(EOFException("Unexpected end of stream"), isInstallPhase = false)
        )
        assertEquals(
            InstallFailureReason.SESSION_ERROR,
            classifyThrowableFailureReason(IllegalStateException("PackageInstaller session abandoned"), isInstallPhase = true)
        )
    }

    @Test
    fun `all new failure reasons map to specific snackbar strings and localized guidance resources`() {
        val newReasons = listOf(
            InstallFailureReason.NETWORK_OFFLINE,
            InstallFailureReason.DOWNLOAD_HTTP_ERROR,
            InstallFailureReason.DOWNLOAD_TRUNCATED,
            InstallFailureReason.DOWNLOAD_OVERSIZED,
            InstallFailureReason.SESSION_ERROR
        )
        for (reason in newReasons) {
            assertNotEquals(
                "Expected specific snackbar message for $reason",
                R.string.install_failure,
                resolveInstallFailureSnackMessageRes(reason)
            )
            assertNotEquals(
                "Expected specific guidance string for $reason",
                R.string.install_failure_guidance_generic,
                resolveFailureGuidanceRes(reason)
            )
        }
        assertEquals(R.string.install_failure_guidance_storage_full, resolveFailureGuidanceRes(InstallFailureReason.STORAGE_FULL))
    }

    // -------------------------------------------------------------------------
    // Requirement 4: Direct recovery actions & notification trampoline
    // -------------------------------------------------------------------------

    @Test
    fun `resolveDirectRecoveryActions returns targeted actions per failure reason`() {
        assertEquals(
            listOf(InstallRecoveryAction.OPEN_INSTALL_SETTINGS, InstallRecoveryAction.OPEN_APP_INFO),
            resolveDirectRecoveryActions(InstallFailureReason.INSTALL_PERMISSION_REQUIRED, isAndroid13Plus = true)
        )
        assertEquals(
            listOf(InstallRecoveryAction.OPEN_INSTALL_SETTINGS),
            resolveDirectRecoveryActions(InstallFailureReason.INSTALL_PERMISSION_REQUIRED, isAndroid13Plus = false)
        )
        assertEquals(
            listOf(InstallRecoveryAction.OPEN_NOTIFICATION_SETTINGS, InstallRecoveryAction.OPEN_APP_INFO),
            resolveDirectRecoveryActions(InstallFailureReason.CONFIRMATION_FAILED)
        )
        assertEquals(
            listOf(InstallRecoveryAction.OPEN_APP_INFO),
            resolveDirectRecoveryActions(InstallFailureReason.INSTALL_BLOCKED)
        )
        assertEquals(
            listOf(InstallRecoveryAction.OPEN_STORAGE_SETTINGS),
            resolveDirectRecoveryActions(InstallFailureReason.STORAGE_FULL)
        )
        assertEquals(
            listOf(InstallRecoveryAction.OPEN_STORAGE_SETTINGS),
            resolveDirectRecoveryActions(InstallFailureReason.SAVE_APK_FAILED)
        )
        assertEquals(
            R.string.install_failure_guidance_save_apk,
            resolveFailureGuidanceRes(InstallFailureReason.SAVE_APK_FAILED)
        )
        assertEquals(
            listOf(InstallRecoveryAction.OPEN_NETWORK_SETTINGS),
            resolveDirectRecoveryActions(InstallFailureReason.NETWORK_OFFLINE)
        )
        assertEquals(
            listOf(InstallRecoveryAction.UNINSTALL_CONFLICTING_PACKAGE, InstallRecoveryAction.OPEN_APP_INFO),
            resolveDirectRecoveryActions(
                InstallFailureReason.PACKAGE_CONFLICT,
                conflictingPackageName = "com.conflict.other"
            )
        )
        assertEquals(
            listOf(InstallRecoveryAction.OPEN_APP_INFO),
            resolveDirectRecoveryActions(InstallFailureReason.PACKAGE_CONFLICT, conflictingPackageName = null)
        )
        assertEquals(
            listOf(InstallRecoveryAction.OPEN_IN_PLAY_STORE, InstallRecoveryAction.IGNORE_APP),
            resolveDirectRecoveryActions(
                InstallFailureReason.PLAY_INTEGRITY_PROTECTED,
                packageName = "com.example.protected"
            )
        )
        assertEquals(
            emptyList<InstallRecoveryAction>(),
            resolveDirectRecoveryActions(
                InstallFailureReason.PLAY_INTEGRITY_PROTECTED,
                packageName = "invalid pkg"
            )
        )
        assertEquals(
            R.string.install_failure_guidance_play_integrity,
            resolveFailureGuidanceRes(InstallFailureReason.PLAY_INTEGRITY_PROTECTED)
        )
        assertEquals(
            listOf(InstallRecoveryAction.OPEN_INSTALLER_SETTINGS, InstallRecoveryAction.OPEN_IN_PLAY_STORE),
            resolveDirectRecoveryActions(
                InstallFailureReason.PLAY_ORIGIN_FALLBACK_BLOCKED,
                packageName = "com.example.playapp"
            )
        )
        assertEquals(
            listOf(InstallRecoveryAction.OPEN_INSTALLER_SETTINGS),
            resolveDirectRecoveryActions(
                InstallFailureReason.PLAY_ORIGIN_FALLBACK_BLOCKED,
                packageName = "invalid pkg"
            )
        )
        assertEquals(
            R.string.install_failure_guidance_play_origin_fallback,
            resolveFailureGuidanceRes(InstallFailureReason.PLAY_ORIGIN_FALLBACK_BLOCKED)
        )
    }

    @Test
    fun `formatApkExportFailureDetail includes error and safError causes and normalizes long multiline messages`() {
        val bothErrors = ApkExportResult(
            success = false,
            fileName = "Sample-v1.0.apk",
            displayLocation = "Download/ApkUp/Sample-v1.0.apk",
            errorMessage = "ENOSPC (No space left on device)",
            usedSafFallback = true,
            safErrorReason = "SecurityException: Permission denial"
        )
        assertEquals(
            "Export failed (destination=Download/ApkUp/Sample-v1.0.apk, error=ENOSPC (No space left on device), safError=SecurityException: Permission denial)",
            formatApkExportFailureDetail(bothErrors)
        )

        val storageOnly = ApkExportResult(
            success = false,
            fileName = "Sample-v1.0.apk",
            displayLocation = "Download/ApkUp/Sample-v1.0.apk",
            errorMessage = "MediaStore failed to allocate Download/ApkUp/Sample-v1.0.apk"
        )
        assertEquals(
            "Export failed (destination=Download/ApkUp/Sample-v1.0.apk, error=MediaStore failed to allocate Download/ApkUp/Sample-v1.0.apk)",
            formatApkExportFailureDetail(storageOnly)
        )

        val missingErrors = ApkExportResult(
            success = false,
            fileName = "Sample-v1.0.apk",
            displayLocation = "Download/ApkUp/Sample-v1.0.apk",
            errorMessage = "   ",
            safErrorReason = null
        )
        assertEquals(
            "Export failed (destination=Download/ApkUp/Sample-v1.0.apk)",
            formatApkExportFailureDetail(missingErrors)
        )

        val longMultiline = ApkExportResult(
            success = false,
            fileName = "Sample-v1.0.apk",
            displayLocation = "Download/ApkUp/Sample-v1.0.apk",
            errorMessage = "Line 1\nLine 2\t" + "e".repeat(250),
            usedSafFallback = true,
            safErrorReason = "SafLine 1\r\nSafLine 2   " + "s".repeat(250)
        )
        val formattedLong = formatApkExportFailureDetail(longMultiline)
        assertFalse("Expected single-line technical detail", formattedLong.contains('\n'))
        assertFalse("Expected no carriage returns in technical detail", formattedLong.contains('\r'))
        assertTrue(
            "Expected formatted detail to stay within GitHub issue 400-char limit (was ${formattedLong.length})",
            formattedLong.length <= 400
        )
        assertTrue(formattedLong.contains("destination=Download/ApkUp/Sample-v1.0.apk"))
        assertTrue(formattedLong.contains("error=Line 1 Line 2 "))
        assertTrue(formattedLong.contains("safError=SafLine 1 SafLine 2 "))

        val failure = UpdateFailure(
            updateId = 42,
            packageName = "com.example.sample",
            appName = "Sample",
            sourceName = "GitHub",
            reason = InstallFailureReason.SAVE_APK_FAILED,
            userMessage = null,
            technicalDetail = formattedLong,
            isSaveOnly = true
        )
        val diagnosticText = buildFailureDiagnosticText(failure)
        assertTrue(diagnosticText.contains("Detail: $formattedLong"))

        val issueUrl = buildGitHubIssueUrlForInstallFailure(
            failure = failure,
            appVersion = "1.0.0",
            androidRelease = "15",
            sdkInt = 35
        )
        val decodedIssueUrl = java.net.URLDecoder.decode(issueUrl, "UTF-8")
        assertTrue(decodedIssueUrl.contains("error=Line 1 Line 2 "))
        assertTrue(decodedIssueUrl.contains("safError=SafLine 1 SafLine 2 "))
    }

    @Test
    fun `OPEN_FAILURE_DETAILS_ACTION is supported and authenticated through NotificationActionGate`() {
        assertTrue(NotificationActionTrampolineActivity.isSupportedAction(UpdatesNotification.OPEN_FAILURE_DETAILS_ACTION))

        val token = NotificationActionGate.mark(
            action = UpdatesNotification.OPEN_FAILURE_DETAILS_ACTION,
            failurePackageName = "org.example.failed"
        )
        val verified = MainViewModel.consumeVerifiedNotificationAction(
            action = UpdatesNotification.OPEN_FAILURE_DETAILS_ACTION,
            token = token,
            isFromHistory = false
        )
        assertNotNull(verified)
        assertEquals("org.example.failed", verified?.failurePackageName)

        // Single-use token cannot be replayed
        assertNull(
            MainViewModel.consumeVerifiedNotificationAction(
                action = UpdatesNotification.OPEN_FAILURE_DETAILS_ACTION,
                token = token,
                isFromHistory = false
            )
        )
    }

    // -------------------------------------------------------------------------
    // Requirement 5: Root interactive timeout, no negative cache, checking state
    // -------------------------------------------------------------------------

    @Test
    fun `RootInstaller uses extended interactive probe timeout and drops negative caching`() {
        val timeouts = mutableListOf<Long>()
        var granted = false
        val executor = object : RootShellExecutor {
            override fun runCommand(command: String): RootCommandOutput = error("unused")
            override fun pipeToCommand(command: String, input: InputStream): RootCommandOutput = error("unused")
            override fun runProbeCommand(command: String, timeoutSeconds: Long): RootCommandOutput {
                timeouts += timeoutSeconds
                return if (granted) RootCommandOutput(0, "uid=0(root)") else RootCommandOutput(1, "denied")
            }
        }
        val rootInstaller = RootInstaller(shellExecutor = executor, rootCacheTtlMs = 30_000L)

        // Interactive probe uses extended ~25s timeout (giving user time to approve superuser prompt)
        assertFalse(rootInstaller.isRootAvailable(interactive = true))
        assertTrue("Interactive timeout should be 20..30s, was ${timeouts.last()}", timeouts.last() in 20L..30L)

        // Immediate retry after denial is NOT blocked by a 30s negative cache
        granted = true
        assertTrue(rootInstaller.isRootAvailable(interactive = false))
        assertEquals(2, timeouts.size)
        assertTrue("Non-interactive timeout should be 1..5s, was ${timeouts.last()}", timeouts.last() in 1L..5L)
    }

    @Test
    fun `SettingsViewModel exposes checking state during interactive root probe`() = runBlocking {
        val probeStarted = CountDownLatch(1)
        val allowProbeFinish = CountDownLatch(1)
        val executor = object : RootShellExecutor {
            override fun runCommand(command: String): RootCommandOutput = RootCommandOutput(1, "denied")
            override fun pipeToCommand(command: String, input: InputStream): RootCommandOutput = RootCommandOutput(1, "denied")
            override fun runProbeCommand(command: String, timeoutSeconds: Long): RootCommandOutput {
                probeStarted.countDown()
                allowProbeFinish.await(5, TimeUnit.SECONDS)
                return RootCommandOutput(0, "uid=0(root)")
            }
        }
        val prefs = Prefs(InMemoryPrefsBackend())
        val rootInstaller = RootInstaller(shellExecutor = executor)
        val sessionInstaller = SessionInstaller(
            context = null,
            installLog = InstallLog(),
            prefs = prefs,
            rootInstallerOverride = rootInstaller
        )
        val vm = SettingsViewModel(prefs = prefs, sessionInstaller = sessionInstaller).also { viewModelsToClear += it }

        vm.refreshRootStatus(interactive = true)
        assertTrue("Probe should start on IO", probeStarted.await(5, TimeUnit.SECONDS))
        assertTrue(vm.isCheckingRoot().value)
        assertNull(vm.rootAvailable().value)

        allowProbeFinish.countDown()
        kotlinx.coroutines.withTimeout(5_000L) {
            vm.isCheckingRoot().first { !it }
        }
        assertFalse(vm.isCheckingRoot().value)
        assertEquals(true, vm.rootAvailable().value)
    }

    // -------------------------------------------------------------------------
    // Requirement 6: Shizuku permission denial & pendingEnableOnReady cleanup
    // -------------------------------------------------------------------------

    @Test
    fun `Shizuku permission denial sets denied state and clears pendingEnableOnReady`() {
        var permissionGranted = false
        var permissionCallback: ((Boolean) -> Unit)? = null
        val bridge = object : ShizukuBridge {
            override fun isPackageInstalled() = true
            override fun pingBinder() = true
            override fun isPermissionGranted() = permissionGranted
            override fun requestPermission(requestCode: Int) = Unit
            override fun observeEvents(onPermissionResult: (Boolean) -> Unit, onBinderChanged: () -> Unit): () -> Unit {
                permissionCallback = onPermissionResult
                return {}
            }
            override suspend fun awaitPermissionResult(timeoutMs: Long) = permissionGranted
            override fun executeShizukuInstall(
                id: Int,
                packageName: String,
                parts: List<InstallPart>,
                allowDowngrade: Boolean
            ): Boolean = true
        }
        val prefs = Prefs(InMemoryPrefsBackend())
        val sessionInstaller = SessionInstaller(
            context = null,
            installLog = InstallLog(),
            prefs = prefs,
            shizukuBridgeOverride = bridge
        )
        val vm = SettingsViewModel(prefs = prefs, sessionInstaller = sessionInstaller).also { viewModelsToClear += it }

        vm.setUseShizukuInstaller(true)
        assertTrue(vm.showShizukuSetupSheet().value)
        assertFalse(vm.shizukuPermissionDenied().value)

        // User denies Shizuku permission
        permissionCallback?.invoke(false)
        assertTrue(vm.shizukuPermissionDenied().value)
        assertFalse(vm.shizukuEnabled().value)

        // Even if Shizuku later becomes ready in the background, cleared pendingEnableOnReady prevents silent auto-enable
        permissionGranted = true
        vm.refreshShizukuStatus()
        assertFalse(vm.shizukuEnabled().value)

        // Dismissing sheet clears denied state and pendingEnableOnReady
        vm.dismissShizukuSetupSheet()
        assertFalse(vm.showShizukuSetupSheet().value)
        assertFalse(vm.shizukuPermissionDenied().value)
    }

    // -------------------------------------------------------------------------
    // Complete failure guidance coverage, central fallback & Shizuku SecurityException
    // -------------------------------------------------------------------------

    @Test
    fun `every non-generic InstallFailureReason maps to a dedicated guidance string resource`() {
        val allReasons = InstallFailureReason.entries
        assertEquals(26, allReasons.size)
        assertEquals(
            R.string.install_failure_guidance_generic,
            resolveFailureGuidanceRes(InstallFailureReason.GENERIC)
        )

        val specificResources = mutableMapOf<Int, InstallFailureReason>()
        for (reason in allReasons) {
            if (reason == InstallFailureReason.GENERIC) continue
            val resId = resolveFailureGuidanceRes(reason)
            assertNotEquals(
                "Expected dedicated guidance string for $reason instead of generic fallback",
                R.string.install_failure_guidance_generic,
                resId
            )
            val previous = specificResources.put(resId, reason)
            assertNull(
                "Expected distinct guidance string for $reason, but collided with $previous",
                previous
            )
        }
        assertEquals(25, specificResources.size)
    }

    @Test
    fun `DownloadCoordinator recordFailure resolves localized guidance fallback when userMessage is missing`() = runBlocking {
        @Suppress("DEPRECATION")
        val stubResources = object : Resources(null, null, null) {
            override fun getString(id: Int): String = "guidance:$id"
            override fun getString(id: Int, vararg formatArgs: Any?): String = "guidance:$id"
        }
        val filesDir = tempFolder.newFolder("dc_fallback_files")
        val cacheDir = tempFolder.newFolder("dc_fallback_cache")
        val fakeContext = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = filesDir
            override fun getCacheDir(): File = cacheDir
            override fun getPackageName(): String = "com.apkup"
            override fun getResources(): Resources = stubResources
            override fun getSystemService(name: String): Any? = null
        }

        val prefs = Prefs(InMemoryPrefsBackend())
        val installLog = InstallLog()
        val okHttp = OkHttpClient.Builder().build()
        val sessionInstaller = SessionInstaller(context = null, installLog = installLog, prefs = prefs)
        val coordinator = DownloadCoordinator(
            context = fakeContext,
            downloader = Downloader(okHttp, okHttp),
            installer = sessionInstaller,
            installLog = installLog,
            snackBar = SnackBar(),
            stringer = Stringer(fakeContext),
            prefs = prefs,
            apkMirrorResolver = ApkMirrorResolver(okHttp),
            repoMappingManager = RepoMappingManager(context = null, prefs = prefs, gson = Gson()),
            notificationManager = DownloadNotificationManager(fakeContext)
        )
        try {
            // 1. Null userMessage (Standard / Shizuku / Root path) falls back to resolveFailureGuidanceRes
            installLog.emitStatus(
                AppInstallStatus(
                    success = false,
                    id = 501,
                    snack = true,
                    failureReason = InstallFailureReason.INSTALL_BLOCKED,
                    packageName = "org.example.blocked",
                    appName = "Blocked App",
                    sourceName = "GitHub",
                    userMessage = null,
                    technicalDetail = "INSTALL_FAILED_BLOCKED"
                )
            )
            // 2. Blank userMessage also triggers fallback
            installLog.emitStatus(
                AppInstallStatus(
                    success = false,
                    id = 502,
                    snack = true,
                    failureReason = InstallFailureReason.SIGNATURE_MISMATCH,
                    packageName = "org.example.sig",
                    appName = "Sig App",
                    sourceName = "F-Droid",
                    userMessage = "   ",
                    technicalDetail = "INSTALL_FAILED_UPDATE_INCOMPATIBLE"
                )
            )
            // 3. Explicit userMessage is preserved as-is
            installLog.emitStatus(
                AppInstallStatus(
                    success = false,
                    id = 503,
                    snack = true,
                    failureReason = InstallFailureReason.VERSION_DOWNGRADE,
                    packageName = "org.example.custom",
                    appName = "Custom App",
                    sourceName = "GitHub",
                    userMessage = "Explicit installer guidance",
                    technicalDetail = "INSTALL_FAILED_VERSION_DOWNGRADE"
                )
            )

            val deadline = System.currentTimeMillis() + 3_000L
            while (coordinator.failedUpdatesFlow.value.size < 3 && System.currentTimeMillis() < deadline) {
                delay(15)
            }

            val blockedFailure = coordinator.failedUpdatesFlow.value["org.example.blocked"]?.failure
            assertNotNull(blockedFailure)
            val expectedBlockedMsg = "guidance:${resolveFailureGuidanceRes(InstallFailureReason.INSTALL_BLOCKED)}"
            assertEquals(expectedBlockedMsg, blockedFailure!!.userMessage)
            val diagnosticText = buildFailureDiagnosticText(blockedFailure)
            assertTrue(
                "Expected non-empty Message line in diagnostic text, got:\n$diagnosticText",
                diagnosticText.contains("Message: $expectedBlockedMsg")
            )

            val sigFailure = coordinator.failedUpdatesFlow.value["org.example.sig"]?.failure
            assertNotNull(sigFailure)
            assertEquals(
                "guidance:${resolveFailureGuidanceRes(InstallFailureReason.SIGNATURE_MISMATCH)}",
                sigFailure!!.userMessage
            )

            val customFailure = coordinator.failedUpdatesFlow.value["org.example.custom"]?.failure
            assertNotNull(customFailure)
            assertEquals("Explicit installer guidance", customFailure!!.userMessage)
        } finally {
            coordinator.close()
            sessionInstaller.close()
        }
    }

    @Test
    fun `Shizuku SecurityException emits INSTALL_BLOCKED and refuses standard installer fallback`() = runBlocking {
        val bridge = object : ShizukuBridge {
            override fun isPackageInstalled() = true
            override fun pingBinder() = true
            override fun isPermissionGranted() = true
            override fun requestPermission(requestCode: Int) = Unit
            override fun observeEvents(onPermissionResult: (Boolean) -> Unit, onBinderChanged: () -> Unit): () -> Unit = {}
            override suspend fun awaitPermissionResult(timeoutMs: Long) = true
            override fun executeShizukuInstall(
                id: Int,
                packageName: String,
                parts: List<InstallPart>,
                allowDowngrade: Boolean
            ): Boolean {
                throw SecurityException("Blocked by device policy")
            }
        }
        var fallbackInvoked = false
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(true)
        }
        val installLog = InstallLog()
        val sessionInstaller = SessionInstaller(
            context = null,
            installLog = installLog,
            prefs = prefs,
            shizukuBridgeOverride = bridge,
            packageInstallerFallbackOverride = { _, _, _ ->
                fallbackInvoked = true
                true
            }
        )
        try {
            val captured = mutableListOf<AppInstallStatus>()
            val collectJob = launch {
                captured += installLog.status().first { it.id == 901 }
            }
            // Give collector a moment to subscribe to SharedFlow
            delay(20)

            val result = sessionInstaller.installStreamProviders(
                id = 901,
                packageName = "org.example.shizuku.blocked",
                streamProviders = listOf { ByteArrayInputStream("apk-bytes".toByteArray()) }
            )
            withTimeout(3_000L) { collectJob.join() }

            assertFalse(result)
            assertFalse("SecurityException in Shizuku must never fall back to standard installer", fallbackInvoked)
            assertEquals(1, captured.size)
            val status = captured.single()
            assertFalse(status.success)
            assertEquals(InstallFailureReason.INSTALL_BLOCKED, status.failureReason)
            assertEquals("org.example.shizuku.blocked", status.packageName)
            assertEquals("Blocked by device policy", status.technicalDetail)
        } finally {
            sessionInstaller.close()
        }
    }
}
