package com.apkup

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.content.res.Resources
import androidx.compose.ui.platform.UriHandler
import com.apkup.data.snack.SnackVisualType
import com.apkup.data.snack.TextSnack
import com.apkup.data.ui.ApkMirrorSource
import com.apkup.data.ui.AppInstallProgress
import com.apkup.data.ui.AppInstallStatus
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.Link
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.util.Downloader
import com.apkup.util.ExternalUpdateTracker
import com.apkup.util.InstallLog
import com.apkup.util.SessionInstaller
import com.apkup.util.SnackBar
import com.apkup.util.Stringer
import com.apkup.util.openSafeHttpsUri
import com.apkup.viewmodel.InstallViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class InstallViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private val activeJobs = mutableListOf<Job>()
    private val viewModelsToClear = mutableListOf<ViewModel>()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        ExternalUpdateTracker.clear()
    }

    @After
    fun tearDown() {
        activeJobs.forEach { it.cancel() }
        activeJobs.clear()
        runBlocking {
            viewModelsToClear.forEach { it.viewModelScope.coroutineContext[Job]?.cancelAndJoin() }
        }
        viewModelsToClear.clear()
        ExternalUpdateTracker.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun `install dispatches non-APKMirror update directly to downloadAndInstall`() = runTest(testDispatcher) {
        val prefs = Prefs(InMemoryPrefsBackend())
        val snackBar = SnackBar()
        val installLog = InstallLog()
        val vm = createViewModel(prefs = prefs, snackBar = snackBar, installLog = installLog)
        val uriHandler = FakeUriHandler()
        val snacks = mutableListOf<TextSnack>()
        val snackJob = backgroundScope.launch(testDispatcher) {
            snackBar.flow().collect { if (it is TextSnack) snacks += it }
        }

        val update = sampleUpdate(
            id = 101,
            name = "Signal",
            packageName = "org.thoughtcrime.securesms",
            source = GitHubSource,
            link = Link.Url("https://github.com/signalapp/Signal-Android/releases/download/v7.0.0/signal.apk")
        )

        vm.install(update, uriHandler)

        assertEquals(listOf(update), vm.downloadedUpdates)
        assertTrue(uriHandler.openedUris.isEmpty())
        assertTrue(snacks.isEmpty())
        assertTrue(ExternalUpdateTracker.snapshot().isEmpty())
        snackJob.cancel()
    }

    @Test
    fun `install dispatches APKMirror update to downloadAndInstall when direct download enabled and not blocked`() =
        runTest(testDispatcher) {
            val prefs = Prefs(InMemoryPrefsBackend()).apply {
                directApkMirrorDownloads.put(true)
            }
            val snackBar = SnackBar()
            val installLog = InstallLog()
            val vm = createViewModel(
                prefs = prefs,
                snackBar = snackBar,
                installLog = installLog,
                apkMirrorBlocked = false
            )
            val uriHandler = FakeUriHandler()
            val snacks = mutableListOf<TextSnack>()
            val snackJob = backgroundScope.launch(testDispatcher) {
                snackBar.flow().collect { if (it is TextSnack) snacks += it }
            }

            val update = sampleUpdate(
                id = 102,
                name = "Firefox",
                packageName = "org.mozilla.firefox",
                source = ApkMirrorSource,
                link = Link.Url("https://www.apkmirror.com/apk/mozilla/firefox/firefox-130-release/")
            )

            vm.install(update, uriHandler)

            assertEquals(listOf(update), vm.downloadedUpdates)
            assertTrue(uriHandler.openedUris.isEmpty())
            assertTrue(snacks.isEmpty())
            assertTrue(ExternalUpdateTracker.snapshot().isEmpty())
            snackJob.cancel()
        }

    @Test
    fun `install falls back to browser with WARNING snackbar and ExternalUpdateTracker when APKMirror is in cooldown`() =
        runTest(testDispatcher) {
            val prefs = Prefs(InMemoryPrefsBackend()).apply {
                directApkMirrorDownloads.put(true)
            }
            val snackBar = SnackBar()
            val installLog = InstallLog()
            val vm = createViewModel(
                prefs = prefs,
                snackBar = snackBar,
                installLog = installLog,
                apkMirrorBlocked = true
            )
            val uriHandler = FakeUriHandler()
            val snacks = mutableListOf<TextSnack>()
            val snackJob = backgroundScope.launch(testDispatcher) {
                snackBar.flow().collect { if (it is TextSnack) snacks += it }
            }

            val url = "https://www.apkmirror.com/apk/mozilla/firefox/firefox-130-release/"
            val update = sampleUpdate(
                id = 103,
                name = "Firefox",
                packageName = "org.mozilla.firefox",
                source = ApkMirrorSource,
                link = Link.Url(url)
            )

            vm.install(update, uriHandler)

            assertTrue(vm.downloadedUpdates.isEmpty())
            assertEquals(listOf(url), uriHandler.openedUris)
            assertEquals(1, snacks.size)
            assertEquals(SnackVisualType.WARNING, snacks.single().visualType)
            assertEquals(
                "cooldown:Firefox",
                snacks.single().message
            )
            val tracked = ExternalUpdateTracker.snapshot()["org.mozilla.firefox"]
            assertNotNull(tracked)
            assertEquals("Firefox", tracked!!.appName)
            assertEquals(ApkMirrorSource.name, tracked.sourceName)
            assertTrue(prefs.readPendingExternalUpdatesSafe().containsKey("org.mozilla.firefox"))
            snackJob.cancel()
        }

    @Test
    fun `install opens browser without WARNING snackbar when APKMirror direct download is disabled`() =
        runTest(testDispatcher) {
            val prefs = Prefs(InMemoryPrefsBackend()).apply {
                directApkMirrorDownloads.put(false)
            }
            val snackBar = SnackBar()
            val installLog = InstallLog()
            val vm = createViewModel(
                prefs = prefs,
                snackBar = snackBar,
                installLog = installLog,
                apkMirrorBlocked = true
            )
            val uriHandler = FakeUriHandler()
            val snacks = mutableListOf<TextSnack>()
            val snackJob = backgroundScope.launch(testDispatcher) {
                snackBar.flow().collect { if (it is TextSnack) snacks += it }
            }

            val url = "https://www.apkmirror.com/apk/org/app/release/"
            val update = sampleUpdate(
                id = 104,
                name = "Sample",
                packageName = "com.example.sample",
                source = ApkMirrorSource,
                link = Link.Url(url)
            )

            vm.install(update, uriHandler)

            assertTrue(vm.downloadedUpdates.isEmpty())
            assertEquals(listOf(url), uriHandler.openedUris)
            assertTrue(snacks.isEmpty())
            assertTrue(ExternalUpdateTracker.snapshot().containsKey("com.example.sample"))
            snackJob.cancel()
        }

    @Test
    fun `install with null prefs falls back to browser for APKMirror without crashing`() =
        runTest(testDispatcher) {
            val snackBar = SnackBar()
            val installLog = InstallLog()
            val vm = createViewModel(prefs = null, snackBar = snackBar, installLog = installLog)
            val uriHandler = FakeUriHandler()

            val url = "https://www.apkmirror.com/apk/org/app/release/"
            val update = sampleUpdate(
                id = 105,
                name = "NoPrefsApp",
                packageName = "com.example.noprefs",
                source = ApkMirrorSource,
                link = Link.Url(url)
            )

            vm.install(update, uriHandler)

            assertTrue(vm.downloadedUpdates.isEmpty())
            assertEquals(listOf(url), uriHandler.openedUris)
            assertTrue(ExternalUpdateTracker.snapshot().containsKey("com.example.noprefs"))
        }

    @Test
    fun `install ignores blank or empty APKMirror links without opening browser or marking tracker`() =
        runTest(testDispatcher) {
            val prefs = Prefs(InMemoryPrefsBackend()).apply {
                directApkMirrorDownloads.put(false)
            }
            val vm = createViewModel(prefs = prefs)
            val uriHandler = FakeUriHandler()

            val blankUrlUpdate = sampleUpdate(
                id = 106,
                name = "BlankUrl",
                packageName = "com.example.blank",
                source = ApkMirrorSource,
                link = Link.Url("   ")
            )
            val emptyLinkUpdate = sampleUpdate(
                id = 107,
                name = "EmptyLink",
                packageName = "com.example.empty",
                source = ApkMirrorSource,
                link = Link.Empty
            )

            vm.install(blankUrlUpdate, uriHandler)
            vm.install(emptyLinkUpdate, uriHandler)

            assertTrue(vm.downloadedUpdates.isEmpty())
            assertTrue(uriHandler.openedUris.isEmpty())
            assertTrue(ExternalUpdateTracker.snapshot().isEmpty())
        }

    @Test
    fun `install blocks non-HTTPS APKMirror fallback URLs via openSafeHttpsUri`() =
        runTest(testDispatcher) {
            val prefs = Prefs(InMemoryPrefsBackend()).apply {
                directApkMirrorDownloads.put(false)
            }
            val vm = createViewModel(prefs = prefs)
            val uriHandler = FakeUriHandler()

            val unsafeUrls = listOf(
                "http://www.apkmirror.com/apk/insecure",
                "javascript:alert(1)",
                "intent://evil/#Intent;scheme=https;end",
                "file:///data/local/tmp/payload.apk",
                "https:///missing-host"
            )

            unsafeUrls.forEachIndexed { index, unsafeUrl ->
                val update = sampleUpdate(
                    id = 200 + index,
                    name = "Unsafe$index",
                    packageName = "com.example.unsafe$index",
                    source = ApkMirrorSource,
                    link = Link.Url(unsafeUrl)
                )
                vm.install(update, uriHandler)
                assertFalse("openSafeHttpsUri must reject $unsafeUrl", uriHandler.openSafeHttpsUri(unsafeUrl))
            }

            assertTrue(vm.downloadedUpdates.isEmpty())
            assertTrue("No unsafe URI may be opened", uriHandler.openedUris.isEmpty())
        }

    @Test
    fun `subscribeToInstallProgress forwards emitted progress events`() = runTest(testDispatcher) {
        val installLog = InstallLog()
        val vm = createViewModel(installLog = installLog)
        val received = mutableListOf<AppInstallProgress>()

        activeJobs += vm.startProgressSubscription { received += it }

        val p1 = AppInstallProgress(id = 301, progress = 512L, total = 1024L)
        val p2 = AppInstallProgress(id = 301, progress = 1024L, total = 1024L)
        installLog.emitProgress(p1)
        installLog.emitProgress(p2)

        assertEquals(listOf(p1, p2), received)
    }

    @Test
    fun `subscribeToInstallStatus calls sendInstallSnack and finishInstall on success without resetting progress`() =
        runTest(testDispatcher) {
            val installLog = InstallLog()
            val vm = createViewModel(installLog = installLog)
            val progressEvents = mutableListOf<AppInstallProgress>()

            activeJobs += vm.startProgressSubscription { progressEvents += it }
            activeJobs += vm.startStatusSubscription()

            val successStatus = AppInstallStatus(
                success = true,
                id = 401,
                packageName = "com.example.ok",
                appName = "OkApp"
            )
            installLog.beginInstall(401)
            installLog.emitStatus(successStatus)

            assertEquals(listOf(successStatus), vm.sentSnacks)
            assertEquals(listOf(401), vm.finishedIds)
            assertTrue(vm.cancelledIds.isEmpty())
            assertTrue(progressEvents.isEmpty())
        }

    @Test
    fun `subscribeToInstallStatus resets progress to 0L and routes failure through onInstallFailed to cancelInstall`() =
        runTest(testDispatcher) {
            val installLog = InstallLog()
            val vm = createViewModel(installLog = installLog)
            val progressEvents = mutableListOf<AppInstallProgress>()

            activeJobs += vm.startProgressSubscription { progressEvents += it }
            activeJobs += vm.startStatusSubscription()

            val failureStatus = AppInstallStatus(
                success = false,
                id = 402,
                failureReason = InstallFailureReason.SESSION_ERROR,
                packageName = "com.example.fail",
                appName = "FailApp"
            )
            installLog.beginInstall(402)
            installLog.emitStatus(failureStatus)

            assertEquals(listOf(failureStatus), vm.sentSnacks)
            assertTrue(vm.finishedIds.isEmpty())
            assertEquals(listOf(AppInstallProgress(402, 0L)), progressEvents)
            assertEquals(listOf(402), vm.cancelledIds)
        }

    @Test
    fun `default isApkMirrorBlocked returns false and overload delegates to parameterless method`() {
        val defaultVm = createViewModel(overrideBlocked = false)
        val update = sampleUpdate(
            id = 501,
            name = "DefaultBlockedCheck",
            packageName = "com.example.default",
            source = ApkMirrorSource,
            link = Link.Url("https://www.apkmirror.com/apk/test/")
        )
        assertFalse(defaultVm.isApkMirrorBlocked())
        assertFalse(defaultVm.isApkMirrorBlocked(update))

        val blockedVm = createViewModel(overrideBlocked = true, apkMirrorBlocked = true)
        assertTrue(blockedVm.isApkMirrorBlocked())
        assertTrue(blockedVm.isApkMirrorBlocked(update))
    }

    private fun createViewModel(
        prefs: Prefs? = Prefs(InMemoryPrefsBackend()),
        snackBar: SnackBar = SnackBar(),
        installLog: InstallLog = InstallLog(),
        overrideBlocked: Boolean = true,
        apkMirrorBlocked: Boolean = false
    ): TestInstallViewModel {
        val fakeContext = createFakeContext()
        val okHttp = OkHttpClient.Builder().build()
        return TestInstallViewModel(
            downloader = Downloader(okHttp, okHttp),
            installer = SessionInstaller(
                context = null,
                installLog = installLog,
                prefs = prefs ?: Prefs(InMemoryPrefsBackend())
            ),
            snackBar = snackBar,
            stringer = Stringer(fakeContext),
            installLog = installLog,
            prefs = prefs,
            overrideBlocked = overrideBlocked,
            blockedValue = apkMirrorBlocked
        ).also { viewModelsToClear += it }
    }

    private fun sampleUpdate(
        id: Int,
        name: String,
        packageName: String,
        source: com.apkup.data.ui.Source,
        link: Link
    ) = AppUpdate(
        id = id,
        name = name,
        packageName = packageName,
        version = "2.0.0",
        oldVersion = "1.0.0",
        versionCode = 20L,
        oldVersionCode = 10L,
        source = source,
        link = link
    )

    private fun createFakeContext(): Context {
        @Suppress("DEPRECATION")
        val fakeResources = object : Resources(null, null, null) {
            override fun getString(id: Int): String = "res:$id"
            override fun getString(id: Int, vararg formatArgs: Any?): String = when (id) {
                R.string.apkmirror_cooldown_browser_fallback -> "cooldown:${formatArgs.joinToString(",")}"
                else -> "res:$id:${formatArgs.joinToString(",")}"
            }
        }
        return object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getPackageName(): String = "com.apkup.test"
            override fun getPackageManager(): PackageManager? = null
            override fun getResources(): Resources = fakeResources
        }
    }

    private class FakeUriHandler : UriHandler {
        val openedUris = mutableListOf<String>()
        override fun openUri(uri: String) {
            openedUris += uri
        }
    }

    private class TestInstallViewModel(
        downloader: Downloader,
        installer: SessionInstaller,
        snackBar: SnackBar,
        stringer: Stringer,
        installLog: InstallLog,
        prefs: Prefs?,
        private val overrideBlocked: Boolean,
        private val blockedValue: Boolean
    ) : InstallViewModel(downloader, installer, snackBar, stringer, installLog, prefs) {

        val downloadedUpdates = mutableListOf<AppUpdate>()
        val sentSnacks = mutableListOf<AppInstallStatus>()
        val cancelledIds = mutableListOf<Int>()
        val finishedIds = mutableListOf<Int>()

        override fun isApkMirrorBlocked(): Boolean =
            if (overrideBlocked) blockedValue else super.isApkMirrorBlocked()

        fun startStatusSubscription(): Job = subscribeToInstallStatus()

        fun startProgressSubscription(block: (AppInstallProgress) -> Unit): Job =
            subscribeToInstallProgress(block)

        override fun sendInstallSnack(log: AppInstallStatus) {
            sentSnacks += log
        }

        override fun downloadAndInstall(update: AppUpdate): Job {
            downloadedUpdates += update
            return completedJob()
        }

        override fun cancelInstall(id: Int): Job {
            cancelledIds += id
            return completedJob()
        }

        override fun finishInstall(id: Int): Job {
            finishedIds += id
            return completedJob()
        }

        private fun completedJob(): CompletableJob = Job().apply { complete() }
    }
}
