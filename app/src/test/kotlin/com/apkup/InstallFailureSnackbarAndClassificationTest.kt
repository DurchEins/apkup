package com.apkup

import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.res.Resources
import androidx.compose.material3.SnackbarDuration
import com.apkup.data.snack.SnackVisualType
import com.apkup.data.snack.TextSnack
import com.apkup.data.ui.AppInstallStatus
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.Link
import com.apkup.data.ui.OpenFailureDetailsRequest
import com.apkup.data.ui.UpdateCheckResult
import com.apkup.data.ui.UpdateFailure
import com.apkup.data.ui.applyInstallStatusToFailures
import com.apkup.data.ui.resolveInstallFailureReason
import com.apkup.data.ui.resolveWikiUrlForInstallFailure
import com.apkup.data.ui.shouldShowReportIssueButton
import com.apkup.ui.component.buildFailureDiagnosticText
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
import com.apkup.util.Badger
import com.apkup.util.Downloader
import com.apkup.util.InstallLog
import com.apkup.util.InstallPart
import com.apkup.util.SessionInstaller
import com.apkup.util.SnackBar
import com.apkup.util.Stringer
import com.apkup.util.play.PlayHttpClient
import com.apkup.viewmodel.UpdatesViewModel
import com.apkup.viewmodel.resolveInstallFailureSnackMessageRes
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
class InstallFailureSnackbarAndClassificationTest {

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

    @Test
    fun `resolveInstallFailureReason maps every PackageInstaller status code without unexpected GENERIC fallback`() {
        assertEquals(
            InstallFailureReason.PACKAGE_CONFLICT,
            resolveInstallFailureReason(PackageInstaller.STATUS_FAILURE_CONFLICT, null)
        )
        assertEquals(
            InstallFailureReason.VERSION_DOWNGRADE,
            resolveInstallFailureReason(PackageInstaller.STATUS_FAILURE_CONFLICT, "INSTALL_FAILED_VERSION_DOWNGRADE")
        )
        assertEquals(
            InstallFailureReason.PACKAGE_CONFLICT,
            resolveInstallFailureReason(PackageInstaller.STATUS_FAILURE_CONFLICT, "INSTALL_FAILED_CONFLICTING_PROVIDER")
        )
        assertEquals(
            InstallFailureReason.PACKAGE_CONFLICT,
            resolveInstallFailureReason(PackageInstaller.STATUS_FAILURE_CONFLICT, "INSTALL_FAILED_DUPLICATE_PERMISSION")
        )
        assertEquals(
            InstallFailureReason.PACKAGE_CONFLICT,
            resolveInstallFailureReason(PackageInstaller.STATUS_FAILURE_CONFLICT, "INSTALL_FAILED_DUPLICATE_PACKAGE")
        )
        assertEquals(
            InstallFailureReason.PACKAGE_CONFLICT,
            resolveInstallFailureReason(PackageInstaller.STATUS_FAILURE_CONFLICT, "INSTALL_FAILED_ALREADY_EXISTS")
        )
        assertEquals(
            InstallFailureReason.SIGNATURE_MISMATCH,
            resolveInstallFailureReason(PackageInstaller.STATUS_FAILURE_CONFLICT, "INSTALL_FAILED_UPDATE_INCOMPATIBLE")
        )
        assertEquals(
            InstallFailureReason.SIGNATURE_MISMATCH,
            resolveInstallFailureReason(PackageInstaller.STATUS_FAILURE_CONFLICT, "INSTALL_FAILED_SHARED_USER_INCOMPATIBLE")
        )
        assertEquals(
            InstallFailureReason.SIGNATURE_MISMATCH,
            resolveInstallFailureReason(
                PackageInstaller.STATUS_FAILURE_CONFLICT,
                "Package signatures do not match previously installed version"
            )
        )
        assertEquals(
            InstallFailureReason.INSTALL_BLOCKED,
            resolveInstallFailureReason(PackageInstaller.STATUS_FAILURE_BLOCKED, null)
        )
        assertEquals(
            InstallFailureReason.INVALID_PACKAGE,
            resolveInstallFailureReason(PackageInstaller.STATUS_FAILURE_INVALID, null)
        )
        assertEquals(
            InstallFailureReason.COMPATIBILITY_ERROR,
            resolveInstallFailureReason(PackageInstaller.STATUS_FAILURE_INCOMPATIBLE, null)
        )
        assertEquals(
            InstallFailureReason.ABORTED,
            resolveInstallFailureReason(PackageInstaller.STATUS_FAILURE_ABORTED, null)
        )
        assertEquals(
            InstallFailureReason.STORAGE_FULL,
            resolveInstallFailureReason(PackageInstaller.STATUS_FAILURE_STORAGE, null)
        )
        assertEquals(
            InstallFailureReason.INSTALL_TIMEOUT,
            resolveInstallFailureReason(PackageInstaller.STATUS_FAILURE_TIMEOUT, null)
        )
        // More specific message still wins over coarse status code
        assertEquals(
            InstallFailureReason.VERSION_DOWNGRADE,
            resolveInstallFailureReason(PackageInstaller.STATUS_FAILURE_INVALID, "INSTALL_FAILED_VERSION_DOWNGRADE")
        )
        // Unknown status without matching message falls back to GENERIC
        assertEquals(
            InstallFailureReason.GENERIC,
            resolveInstallFailureReason(PackageInstaller.STATUS_FAILURE, "unknown error")
        )
    }

    @Test
    fun `wiki URL and report issue button handle all new InstallFailureReason values consistently`() {
        fun failure(
            reason: InstallFailureReason,
            source: String = "GitHub",
            detail: String? = null,
            retryCount: Int = 2
        ) = UpdateFailure(
            updateId = 1,
            packageName = "org.example.app",
            appName = "Example",
            sourceName = source,
            reason = reason,
            userMessage = null,
            technicalDetail = detail,
            retryCount = retryCount
        )

        // INSTALL_BLOCKED: OS/policy block -> wiki available, report issue hidden
        assertTrue(
            resolveWikiUrlForInstallFailure(failure(InstallFailureReason.INSTALL_BLOCKED, detail = "Play Protect blocked"))!!
                .contains("Google-24h-Lock")
        )
        assertFalse(shouldShowReportIssueButton(failure(InstallFailureReason.INSTALL_BLOCKED)))

        // INVALID_PACKAGE: APKMirror anchor for APKMirror source, diagnostic checklist otherwise; reportable after 2 retries
        assertTrue(
            resolveWikiUrlForInstallFailure(failure(InstallFailureReason.INVALID_PACKAGE, source = "APKMirror"))!!
                .contains("#23-direct-apkmirror-resolution")
        )
        assertTrue(
            resolveWikiUrlForInstallFailure(failure(InstallFailureReason.INVALID_PACKAGE, source = "GitHub"))!!
                .contains("#diagnostic-checklist")
        )
        assertTrue(shouldShowReportIssueButton(failure(InstallFailureReason.INVALID_PACKAGE)))

        // INSTALL_TIMEOUT & CONFIRMATION_FAILED: wiki available and reportable after 2 retries
        assertNotNull(resolveWikiUrlForInstallFailure(failure(InstallFailureReason.INSTALL_TIMEOUT)))
        assertTrue(shouldShowReportIssueButton(failure(InstallFailureReason.INSTALL_TIMEOUT)))
        assertTrue(
            resolveWikiUrlForInstallFailure(
                failure(InstallFailureReason.CONFIRMATION_FAILED, detail = "REQUEST_INSTALL_PACKAGES denied")
            )!!.contains("Installing-Unknown-Apps")
        )
        assertTrue(shouldShowReportIssueButton(failure(InstallFailureReason.CONFIRMATION_FAILED)))

        // PACKAGE_CONFLICT: not a permanent security error, not retryable in batch, wiki available, report issue hidden
        val conflictFailure = failure(InstallFailureReason.PACKAGE_CONFLICT, detail = "INSTALL_FAILED_CONFLICTING_PROVIDER")
            .copy(conflictingPackageName = "com.other.app")
        assertFalse(conflictFailure.isPermanentSecurityError)
        assertFalse(conflictFailure.isRetryableInBatch)
        assertTrue(
            resolveWikiUrlForInstallFailure(conflictFailure)!!
                .contains("#diagnostic-checklist")
        )
        assertFalse(shouldShowReportIssueButton(conflictFailure))
        assertTrue(buildFailureDiagnosticText(conflictFailure).contains("Conflicting package: com.other.app"))
        assertFalse(
            buildFailureDiagnosticText(conflictFailure.copy(conflictingPackageName = null))
                .contains("Conflicting package:")
        )

        // applyInstallStatusToFailures preserves optional conflictingPackageName cleanly
        val mapped = applyInstallStatusToFailures(
            current = emptyMap(),
            status = AppInstallStatus(
                success = false,
                id = 77,
                failureReason = InstallFailureReason.PACKAGE_CONFLICT,
                packageName = "org.example.app",
                conflictingPackageName = "  com.conflict.partner  "
            ),
            updates = emptyList()
        )
        assertEquals("com.conflict.partner", mapped["org.example.app"]?.conflictingPackageName)
    }

    @Test
    fun `SessionInstaller emits INSTALL_TIMEOUT with technicalDetail when PackageInstaller times out`() = runBlocking {
        val installLog = InstallLog()
        val prefs = Prefs(InMemoryPrefsBackend())
        val neverCompletes = kotlinx.coroutines.CompletableDeferred<Boolean>()
        val installer = SessionInstaller(
            context = null,
            installLog = installLog,
            prefs = prefs,
            packageInstallerTimeoutMs = 40L,
            packageInstallerRunnerOverride = { _, _, _ ->
                neverCompletes.await()
            }
        )

        val statusDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            installLog.status().first()
        }

        val apkBytes = buildMinimalZipApkBytes()
        val part = InstallPart(name = "base.apk", sizeBytes = apkBytes.size.toLong()) {
            ByteArrayInputStream(apkBytes)
        }
        val result = installer.installParts(id = 42, packageName = "com.example.timeout", parts = listOf(part))
        assertFalse(result)

        val emitted = withTimeout(2_000L) { statusDeferred.await() }
        assertFalse(emitted.success)
        assertEquals(42, emitted.id)
        assertTrue(emitted.snack)
        assertEquals(InstallFailureReason.INSTALL_TIMEOUT, emitted.failureReason)
        assertEquals("com.example.timeout", emitted.packageName)
        assertTrue(emitted.technicalDetail.orEmpty().contains("timed out", ignoreCase = true))
    }

    @Test
    fun `SessionInstaller handlePendingUserAction emits CONFIRMATION_FAILED and enforces MATCH_SYSTEM_ONLY`() = runBlocking {
        val installLog = InstallLog()
        val prefs = Prefs(InMemoryPrefsBackend())
        val installer = SessionInstaller(
            context = null,
            installLog = installLog,
            prefs = prefs
        )
        val fakeContext = createFakeContext(tempFolder.newFolder("confirm_files"), tempFolder.newFolder("confirm_cache"))

        // 1. Null confirmIntent -> CONFIRMATION_FAILED
        var nullReason: InstallFailureReason? = null
        var nullDetail: String? = null
        installer.handlePendingUserAction(
            context = fakeContext,
            id = 10,
            packageName = "com.example.app",
            confirmIntent = null,
            sessionToken = "tok-1",
            onFailure = { reason, detail ->
                nullReason = reason
                nullDetail = detail
            }
        )
        assertEquals(InstallFailureReason.CONFIRMATION_FAILED, nullReason)
        assertTrue(nullDetail.orEmpty().contains("EXTRA_INTENT"))

        // 2. Non-system confirmIntent blocked by MATCH_SYSTEM_ONLY -> CONFIRMATION_FAILED and launch never called
        var nonSystemReason: InstallFailureReason? = null
        var nonSystemDetail: String? = null
        var launchAttempted = false
        installer.handlePendingUserAction(
            context = fakeContext,
            id = 11,
            packageName = "com.example.app",
            confirmIntent = Intent("com.evil.HIJACK"),
            sessionToken = "tok-2",
            isAppInForeground = true,
            resolveSystemActivity = { false },
            launchForegroundActivity = { launchAttempted = true },
            postNotification = { true },
            onFailure = { reason, detail ->
                nonSystemReason = reason
                nonSystemDetail = detail
            }
        )
        assertFalse("Non-system intent must never be launched", launchAttempted)
        assertEquals(InstallFailureReason.CONFIRMATION_FAILED, nonSystemReason)
        assertTrue(nonSystemDetail.orEmpty().contains("MATCH_SYSTEM_ONLY"))

        // 3. Foreground launch fails and fallback notification fails -> CONFIRMATION_FAILED
        var fgFailReason: InstallFailureReason? = null
        var fgFailDetail: String? = null
        installer.handlePendingUserAction(
            context = fakeContext,
            id = 12,
            packageName = "com.example.app",
            confirmIntent = Intent("android.content.pm.action.CONFIRM_INSTALL"),
            sessionToken = "tok-3",
            isAppInForeground = true,
            resolveSystemActivity = { true },
            launchForegroundActivity = { throw SecurityException("BAL blocked") },
            postNotification = { false },
            onFailure = { reason, detail ->
                fgFailReason = reason
                fgFailDetail = detail
            }
        )
        assertEquals(InstallFailureReason.CONFIRMATION_FAILED, fgFailReason)
        assertTrue(fgFailDetail.orEmpty().contains("SecurityException"))

        // 4. Background notification fails -> CONFIRMATION_FAILED
        var bgFailReason: InstallFailureReason? = null
        var bgFailDetail: String? = null
        installer.handlePendingUserAction(
            context = fakeContext,
            id = 13,
            packageName = "com.example.app",
            confirmIntent = Intent("android.content.pm.action.CONFIRM_INSTALL"),
            sessionToken = "tok-4",
            isAppInForeground = false,
            resolveSystemActivity = { true },
            postNotification = { false },
            onFailure = { reason, detail ->
                bgFailReason = reason
                bgFailDetail = detail
            }
        )
        assertEquals(InstallFailureReason.CONFIRMATION_FAILED, bgFailReason)
        assertTrue(bgFailDetail.orEmpty().contains("notification", ignoreCase = true))

        // 5. Background confirmation with muted channel (IMPORTANCE_NONE) -> fails fast with CONFIRMATION_FAILED (no timeout)
        var mutedChannelReason: InstallFailureReason? = null
        var mutedChannelDetail: String? = null
        installer.handlePendingUserAction(
            context = fakeContext,
            id = 14,
            packageName = "com.example.app",
            confirmIntent = Intent("android.content.pm.action.CONFIRM_INSTALL"),
            sessionToken = "tok-5",
            isAppInForeground = false,
            resolveSystemActivity = { true },
            postNotification = { intent ->
                installer.postConfirmationNotification(
                    context = fakeContext,
                    id = 14,
                    packageName = "com.example.app",
                    confirmIntent = intent,
                    sessionToken = "tok-5",
                    notificationsEnabledOverride = { true },
                    channelImportanceOverride = { NotificationManager.IMPORTANCE_NONE }
                )
            },
            notificationBlockStateResolver = {
                SessionInstaller.resolveConfirmNotificationBlockState(
                    context = fakeContext,
                    notificationsEnabledOverride = { true },
                    channelImportanceOverride = { NotificationManager.IMPORTANCE_NONE }
                )
            },
            onFailure = { reason, detail ->
                mutedChannelReason = reason
                mutedChannelDetail = detail
            }
        )
        assertEquals(InstallFailureReason.CONFIRMATION_FAILED, mutedChannelReason)
        assertTrue(
            "Muted channel technicalDetail must mention confirmation channel ID",
            mutedChannelDetail.orEmpty().contains(SessionInstaller.CONFIRM_NOTIFICATION_CHANNEL_ID)
        )
        assertTrue(
            "Muted channel technicalDetail must mention IMPORTANCE_NONE",
            mutedChannelDetail.orEmpty().contains("IMPORTANCE_NONE")
        )
    }

    @Test
    fun `resolveInstallFailureSnackMessageRes maps every non-GENERIC InstallFailureReason to a specific string`() {
        for (reason in InstallFailureReason.entries) {
            val resId = resolveInstallFailureSnackMessageRes(reason)
            if (reason == InstallFailureReason.GENERIC) {
                assertEquals(R.string.install_failure, resId)
            } else {
                assertNotEquals(
                    "InstallFailureReason.$reason must map to a specific snackbar string, not R.string.install_failure",
                    R.string.install_failure,
                    resId
                )
            }
        }
        assertEquals(R.string.install_failure, resolveInstallFailureSnackMessageRes(null))
    }

    @Test
    fun `UpdatesViewModel sendInstallSnack attaches Details action and sets pendingOpenFailureDetailsRequest on click`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val installLog = InstallLog()
        val snackBar = SnackBar()
        val fakeContext = createFakeContext(tempFolder.newFolder("vm_files"), tempFolder.newFolder("vm_cache"))
        val stringer = Stringer(fakeContext)
        val httpClient = OkHttpClient.Builder().build()
        val gson = Gson()
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        val resolver = ApkMirrorResolver(client = httpClient, minDelayMs = 0L)
        val installer = SessionInstaller(context = fakeContext, installLog = installLog, prefs = prefs)
        val downloader = Downloader(httpClient, httpClient)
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
            context = fakeContext,
            apkMirrorResolver = resolver
        ).also { viewModelsToClear += it }

        val update = AppUpdate(
            id = 505,
            name = "Signal",
            packageName = "org.thoughtcrime.securesms",
            version = "7.0.0",
            oldVersion = "6.9.0",
            versionCode = 700L,
            oldVersionCode = 690L,
            source = GitHubSource,
            link = Link.Url("https://github.com/signalapp/Signal-Android/releases/download/v7.0.0/signal.apk")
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
        val updateId = restoredUpdate.id

        // 1. Failure status -> Long ERROR TextSnack with Details action that sets pendingOpenFailureDetailsRequest
        val failSnackDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            snackBar.flow().first() as TextSnack
        }

        installLog.beginInstall(updateId)
        installLog.emitStatus(
            AppInstallStatus(
                success = false,
                id = updateId,
                snack = true,
                failureReason = InstallFailureReason.INSTALL_TIMEOUT,
                packageName = "org.thoughtcrime.securesms"
            )
        )

        val failSnack = withTimeout(2_000L) { failSnackDeferred.await() }
        assertEquals(SnackVisualType.ERROR, failSnack.visualType)
        assertEquals(SnackbarDuration.Long, failSnack.duration)
        assertEquals("Details", failSnack.actionLabel)
        assertTrue(failSnack.message.contains("Signal"))
        assertTrue(failSnack.message.contains(R.string.install_failure_timeout.toString()))
        assertNotNull(failSnack.onAction)

        assertNull(vm.pendingOpenFailureDetailsRequest.value)
        failSnack.onAction!!.invoke()
        val openRequest = vm.pendingOpenFailureDetailsRequest.value
        assertNotNull(openRequest)
        assertEquals("org.thoughtcrime.securesms", openRequest!!.packageName)
        assertEquals(updateId, openRequest.updateId)
        vm.consumePendingOpenFailureDetailsRequest(openRequest)
        assertNull(vm.pendingOpenFailureDetailsRequest.value)

        // 2. When snack = false (e.g., SessionInstaller already posted snackbar), no duplicate snack is emitted
        val noDuplicate = withTimeoutOrNull(150L) {
            val pending = async(start = CoroutineStart.UNDISPATCHED) { snackBar.flow().first() }
            installLog.beginInstall(updateId)
            installLog.emitStatus(
                AppInstallStatus(
                    success = false,
                    id = updateId,
                    snack = false,
                    failureReason = InstallFailureReason.INTEGRITY_HASH_MISMATCH,
                    packageName = "org.thoughtcrime.securesms"
                )
            )
            pending.await()
        }
        assertNull("Must not emit duplicate snackbar when AppInstallStatus.snack is false", noDuplicate)

        // 3. PACKAGE_CONFLICT with conflictingPackageName -> includes conflicting package and does NOT prune candidate
        val conflictWithPkgSnackDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            snackBar.flow().first() as TextSnack
        }
        installLog.beginInstall(updateId)
        installLog.emitStatus(
            AppInstallStatus(
                success = false,
                id = updateId,
                snack = true,
                failureReason = InstallFailureReason.PACKAGE_CONFLICT,
                packageName = "org.thoughtcrime.securesms",
                conflictingPackageName = "com.conflict.provider"
            )
        )
        val conflictWithPkgSnack = withTimeout(2_000L) { conflictWithPkgSnackDeferred.await() }
        assertEquals(SnackVisualType.ERROR, conflictWithPkgSnack.visualType)
        assertTrue(conflictWithPkgSnack.message.contains(R.string.install_failure_package_conflict_with_package.toString()))
        assertTrue(conflictWithPkgSnack.message.contains("Signal"))
        assertTrue(conflictWithPkgSnack.message.contains("com.conflict.provider"))
        assertEquals(
            "PACKAGE_CONFLICT must NOT prune the update candidate",
            1,
            vm.state().value.updates().size
        )

        // 4. PACKAGE_CONFLICT without conflictingPackageName -> uses generic conflict string without null/empty parens
        val conflictNoPkgSnackDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            snackBar.flow().first() as TextSnack
        }
        installLog.beginInstall(updateId)
        installLog.emitStatus(
            AppInstallStatus(
                success = false,
                id = updateId,
                snack = true,
                failureReason = InstallFailureReason.PACKAGE_CONFLICT,
                packageName = "org.thoughtcrime.securesms",
                conflictingPackageName = null
            )
        )
        val conflictNoPkgSnack = withTimeout(2_000L) { conflictNoPkgSnackDeferred.await() }
        assertEquals(SnackVisualType.ERROR, conflictNoPkgSnack.visualType)
        assertTrue(conflictNoPkgSnack.message.contains(R.string.install_failure_package_conflict.toString()))
        assertFalse(conflictNoPkgSnack.message.contains("null"))
        assertEquals(1, vm.state().value.updates().size)

        // 5. VERSION_DOWNGRADE -> does NOT prune candidate
        val downgradeSnackDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            snackBar.flow().first() as TextSnack
        }
        installLog.beginInstall(updateId)
        installLog.emitStatus(
            AppInstallStatus(
                success = false,
                id = updateId,
                snack = true,
                failureReason = InstallFailureReason.VERSION_DOWNGRADE,
                packageName = "org.thoughtcrime.securesms"
            )
        )
        val downgradeSnack = withTimeout(2_000L) { downgradeSnackDeferred.await() }
        assertTrue(downgradeSnack.message.contains(R.string.install_failure_version_downgrade.toString()))
        assertEquals(
            "VERSION_DOWNGRADE must NOT prune the update candidate",
            1,
            vm.state().value.updates().size
        )

        // 6. Success status -> Short SUCCESS TextSnack with no action
        val successSnackDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            snackBar.flow().first() as TextSnack
        }
        installLog.beginInstall(updateId)
        installLog.emitStatus(
            AppInstallStatus(
                success = true,
                id = updateId,
                snack = true,
                packageName = "org.thoughtcrime.securesms"
            )
        )
        val successSnack = withTimeout(2_000L) { successSnackDeferred.await() }
        assertEquals(SnackVisualType.SUCCESS, successSnack.visualType)
        assertEquals(SnackbarDuration.Short, successSnack.duration)
        assertNull(successSnack.actionLabel)
        assertNull(successSnack.onAction)
    }

    @Test
    fun `all new install failure strings exist in both English and German strings xml`() {
        val resDir = File("src/main/res").takeIf { it.isDirectory } ?: File("app/src/main/res")
        val enContent = File(resDir, "values/strings.xml").readText()
        val deContent = File(resDir, "values-de/strings.xml").readText()

        val requiredKeys = listOf(
            "install_failure_reason_blocked",
            "install_failure_reason_invalid_package",
            "install_failure_reason_timeout",
            "install_failure_reason_confirmation_failed",
            "install_failure_reason_package_conflict",
            "install_failure_package_conflict",
            "install_failure_package_conflict_with_package",
            "install_failure_conflicting_package",
            "install_failure_sheet_package_conflict_hint",
            "install_failure_invalid_archive",
            "install_failure_hash_mismatch",
            "install_failure_package_mismatch",
            "install_failure_integrity_downgrade",
            "install_failure_save_apk",
            "install_failure_aborted",
            "install_failure_blocked",
            "install_failure_invalid_package",
            "install_failure_timeout",
            "install_failure_confirmation_failed",
            "install_failure_guidance_confirmation_failed",
            "install_failure_action_notification_settings",
            "install_failure_snack_details_action"
        )
        for (key in requiredKeys) {
            assertTrue("Missing '$key' in values/strings.xml", enContent.contains("name=\"$key\""))
            assertTrue("Missing '$key' in values-de/strings.xml", deContent.contains("name=\"$key\""))
        }

        val enSnackLine = enContent.lines().first { it.contains("name=\"install_failure_confirmation_failed\"") }
        val deSnackLine = deContent.lines().first { it.contains("name=\"install_failure_confirmation_failed\"") }
        assertTrue("English confirmation_failed snackbar must mention notifications", enSnackLine.contains("notification", ignoreCase = true))
        assertTrue("German confirmation_failed snackbar must mention Benachrichtigungen", deSnackLine.contains("Benachrichtigungen", ignoreCase = true))

        val enGuidanceLine = enContent.lines().first { it.contains("name=\"install_failure_guidance_confirmation_failed\"") }
        val deGuidanceLine = deContent.lines().first { it.contains("name=\"install_failure_guidance_confirmation_failed\"") }
        assertTrue("English confirmation_failed guidance must mention Notification settings", enGuidanceLine.contains("Notification settings", ignoreCase = true))
        assertTrue("German confirmation_failed guidance must mention Benachrichtigungseinstellungen", deGuidanceLine.contains("Benachrichtigungseinstellungen", ignoreCase = true))
    }

    private fun buildMinimalZipApkBytes(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zos.write(byteArrayOf(0x03, 0x00, 0x08, 0x00))
            zos.closeEntry()
        }
        return out.toByteArray()
    }

    private fun createLabeledResources(): Resources {
        @Suppress("DEPRECATION")
        return object : Resources(null, null, null) {
            override fun getString(id: Int): String = when (id) {
                R.string.install_failure_snack_details_action -> "Details"
                else -> "res:$id"
            }

            override fun getString(id: Int, vararg formatArgs: Any?): String =
                "res:$id:${formatArgs.joinToString(",")}"
        }
    }

    private fun createFakeContext(baseDir: File, cacheDir: File): Context {
        val labeledResources = createLabeledResources()
        return object : ContextWrapper(null) {
            override fun getFilesDir(): File = baseDir
            override fun getCacheDir(): File = cacheDir
            override fun getApplicationContext(): Context = this
            override fun getPackageName(): String = "com.apkup.test"
            override fun getPackageManager(): PackageManager? = null
            override fun getResources(): Resources = labeledResources
        }
    }
}
