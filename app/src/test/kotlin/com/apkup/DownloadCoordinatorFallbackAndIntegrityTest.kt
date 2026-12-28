package com.apkup

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.content.res.Resources
import com.apkup.data.snack.SnackVisualType
import com.apkup.data.snack.TextSnack
import com.apkup.data.ui.ApkMirrorSource
import com.apkup.data.ui.AppInstallStatus
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.Link
import com.apkup.data.ui.PlaySource
import com.apkup.data.ui.Source
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.ApkMirrorResolver
import com.apkup.repository.RepoMappingManager
import com.apkup.util.ApkCompatibilityResult
import com.apkup.util.ApkIntegrityException
import com.apkup.util.ApkSignatureCheckResult
import com.apkup.util.DownloadNotificationManager
import com.apkup.util.DownloadStorageManager
import com.apkup.util.Downloader
import com.apkup.util.ExternalUpdateTracker
import com.apkup.util.InstallLog
import com.apkup.util.SessionInstaller
import com.apkup.util.SnackBar
import com.apkup.util.Stringer
import com.apkup.worker.DownloadCoordinator
import com.aurora.gplayapi.model.AppFile
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadCoordinatorFallbackAndIntegrityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val coordinatorsToClose = mutableListOf<DownloadCoordinator>()
    private val installersToClose = mutableListOf<SessionInstaller>()

    @Before
    fun setUp() {
        DownloadStorageManager.legacyDownloadsDirOverrideForTest = null
        ExternalUpdateTracker.clear()
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        DownloadStorageManager.legacyDownloadsDirOverrideForTest = null
        ExternalUpdateTracker.clear()
        coordinatorsToClose.forEach { it.close() }
        coordinatorsToClose.clear()
        installersToClose.forEach { it.close() }
        installersToClose.clear()
        Dispatchers.resetMain()
    }

    @Suppress("DEPRECATION")
    private fun createStubResources(): Resources = object : Resources(null, null, null) {
        private fun labelFor(id: Int): String = when (id) {
            R.string.install_error_integrity_failed -> "MSG_INTEGRITY_FAILED"
            R.string.install_error_hash_mismatch -> "MSG_HASH_MISMATCH"
            R.string.install_error_downgrade_blocked -> "MSG_DOWNGRADE_BLOCKED"
            R.string.install_failure_signature_mismatch -> "MSG_SIGNATURE_MISMATCH"
            R.string.apk_save_error -> "MSG_SAVE_ERROR"
            R.string.apk_save_success -> "MSG_SAVE_SUCCESS"
            R.string.apkmirror_fallback_alternative_source -> "MSG_FALLBACK_ALT"
            R.string.apkmirror_challenge_fallback_named -> "MSG_CF_FALLBACK_NAMED"
            R.string.apkmirror_challenge_fallback -> "MSG_CF_FALLBACK"
            R.string.apkmirror_resolution_failed_fallback -> "MSG_RESOLUTION_FALLBACK"
            R.string.install_failure_apkmirror_cloudflare_detail -> "MSG_CF_DETAIL"
            R.string.source_github -> "GitHub"
            R.string.source_play -> "Play"
            R.string.source_apkmirror -> "APKMirror"
            else -> "res_$id"
        }

        override fun getString(id: Int): String = labelFor(id)
        override fun getString(id: Int, vararg formatArgs: Any?): String =
            "${labelFor(id)}:${formatArgs.joinToString("|")}"
    }

    private fun createFakeContext(
        baseDir: File,
        cacheDir: File,
        onPackageManagerQueried: (() -> Unit)? = null
    ): Context {
        val stubResources = createStubResources()
        return object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = baseDir
            override fun getCacheDir(): File = cacheDir
            override fun getExternalFilesDir(type: String?): File = File(baseDir, type ?: "ext").apply { mkdirs() }
            override fun getSystemService(name: String): Any? = null
            override fun getPackageManager(): PackageManager? {
                onPackageManagerQueried?.invoke()
                return null
            }
            override fun getResources(): Resources = stubResources
        }
    }

    private fun minimalApkBytes(extraContent: String = "manifest-bytes"): ByteArray =
        ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write(extraContent.toByteArray())
                zos.closeEntry()
            }
        }.toByteArray()

    private fun httpResponse(
        request: Request,
        code: Int = 200,
        body: ByteArray = ByteArray(0),
        contentType: String = "application/octet-stream",
        headers: Map<String, String> = emptyMap()
    ): Response {
        val builder = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code == 200) "OK" else "Status $code")
            .body(body.toResponseBody(contentType.toMediaType()))
        headers.forEach { (k, v) -> builder.header(k, v) }
        return builder.build()
    }

    private fun cloudflareChallengeResponse(request: Request): Response {
        val html = """
            <html>
              <head><title>Just a moment...</title></head>
              <body><div id="challenge-running">Checking your browser</div></body>
            </html>
        """.trimIndent()
        return httpResponse(
            request = request,
            code = 403,
            body = html.toByteArray(),
            contentType = "text/html"
        )
    }

    private fun sampleUpdate(
        id: Int,
        pkg: String,
        name: String = "Sample App",
        version: String = "2.0.0",
        versionCode: Long = 20L,
        source: Source = GitHubSource,
        link: Link = Link.Url("https://github.com/example/$pkg/releases/download/v2.0/app.apk"),
        alternatives: List<AppUpdate> = emptyList()
    ) = AppUpdate(
        id = id,
        name = name,
        packageName = pkg,
        version = version,
        oldVersion = "1.0.0",
        versionCode = versionCode,
        oldVersionCode = 10L,
        source = source,
        link = link,
        alternativeUpdates = alternatives
    )

    private data class TestHarness(
        val context: Context,
        val prefs: Prefs,
        val installLog: InstallLog,
        val snackBar: SnackBar,
        val repoMappingManager: RepoMappingManager,
        val coordinator: DownloadCoordinator,
        val packageManagerQueried: AtomicBoolean
    )

    private fun createHarness(
        folderPrefix: String,
        interceptor: Interceptor,
        prefs: Prefs = Prefs(InMemoryPrefsBackend()),
        compatibilityCheckerOverride: ((File) -> ApkCompatibilityResult)? = { ApkCompatibilityResult(isCompatible = true) },
        integrityVerifierOverride: ((String, List<Pair<File, String?>>, Boolean) -> Unit)? = null,
        signatureVerifierOverride: ((String, List<File>) -> ApkSignatureCheckResult)? = null,
        isAppInForegroundOverride: (() -> Boolean)? = null
    ): TestHarness {
        val baseDir = tempFolder.newFolder("${folderPrefix}_base")
        val cacheDir = tempFolder.newFolder("${folderPrefix}_cache")
        val pmQueried = AtomicBoolean(false)
        val fakeContext = createFakeContext(
            baseDir = baseDir,
            cacheDir = cacheDir,
            onPackageManagerQueried = { pmQueried.set(true) }
        )
        val httpClient = OkHttpClient.Builder()
            .addInterceptor(interceptor)
            .build()
        val installLog = InstallLog()
        val snackBar = SnackBar()
        val repoMappingManager = RepoMappingManager(context = null, prefs = prefs, gson = Gson())
        val installer = SessionInstaller(context = null, installLog = installLog, prefs = prefs).also {
            installersToClose += it
        }
        val coordinator = DownloadCoordinator(
            context = fakeContext,
            downloader = Downloader(httpClient, httpClient),
            installer = installer,
            installLog = installLog,
            snackBar = snackBar,
            stringer = Stringer(fakeContext),
            prefs = prefs,
            apkMirrorResolver = ApkMirrorResolver(client = httpClient, minDelayMs = 0L),
            repoMappingManager = repoMappingManager,
            notificationManager = DownloadNotificationManager(fakeContext),
            workSchedulerOverride = { _, _ -> },
            isNetworkAvailableOverride = { true },
            compatibilityCheckerOverride = compatibilityCheckerOverride,
            integrityVerifierOverride = integrityVerifierOverride,
            signatureVerifierOverride = signatureVerifierOverride,
            isAppInForegroundOverride = isAppInForegroundOverride
        ).also { coordinatorsToClose += it }

        return TestHarness(
            context = fakeContext,
            prefs = prefs,
            installLog = installLog,
            snackBar = snackBar,
            repoMappingManager = repoMappingManager,
            coordinator = coordinator,
            packageManagerQueried = pmQueried
        )
    }

    // -------------------------------------------------------------------------
    // 1. APKMirror alternative-source fallback (DownloadCoordinator L1018-L1063)
    // -------------------------------------------------------------------------

    @Test
    fun `APKMirror Cloudflare challenge falls back to compatible GitHubSource alternative`() = runBlocking {
        val apkMirrorUrl = "https://www.apkmirror.com/apk/acme/demo/demo-2-0-0-release/demo-2-0-0-android-apk-download/"
        val githubUrl = "https://github.com/acme/demo/releases/download/v2.0.0/demo.apk"
        val validApk = minimalApkBytes()
        val requestedUrls = CopyOnWriteArrayList<String>()
        var staleMarkerExistedDuringGithubDownload: Boolean? = null
        var stagingDirRef: File? = null

        val exportDir = tempFolder.newFolder("fallback_github_export")
        DownloadStorageManager.legacyDownloadsDirOverrideForTest = exportDir

        val harness = createHarness(
            folderPrefix = "apkmirror_cf_github_fallback",
            interceptor = Interceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                requestedUrls += url
                when (url) {
                    apkMirrorUrl -> {
                        // Drop a stale file in stagingDir right before Cloudflare triggers fallback
                        stagingDirRef?.let { File(it, "stale_from_apkmirror.tmp").writeText("stale") }
                        cloudflareChallengeResponse(req)
                    }
                    githubUrl -> {
                        staleMarkerExistedDuringGithubDownload =
                            stagingDirRef?.let { File(it, "stale_from_apkmirror.tmp").exists() }
                        httpResponse(req, code = 200, body = validApk)
                    }
                    else -> httpResponse(req, code = 404)
                }
            },
            integrityVerifierOverride = { _, _, _ -> }
        )

        val updateId = 701
        stagingDirRef = DownloadStorageManager.getStagingDir(harness.context, updateId)

        val snacks = CopyOnWriteArrayList<TextSnack>()
        val statuses = CopyOnWriteArrayList<AppInstallStatus>()
        val snackJob = launch(Dispatchers.Unconfined) {
            harness.snackBar.flow().collect { if (it is TextSnack) snacks += it }
        }
        val statusJob = launch(Dispatchers.Unconfined) {
            harness.installLog.status().collect { statuses += it }
        }

        val githubAlt = sampleUpdate(
            id = 702,
            pkg = "com.acme.demo",
            name = "Acme Demo",
            version = "2.0.0",
            versionCode = 200L,
            source = GitHubSource,
            link = Link.Url(githubUrl)
        )
        val primaryUpdate = sampleUpdate(
            id = updateId,
            pkg = "com.acme.demo",
            name = "Acme Demo",
            version = "2.0.0",
            versionCode = 200L,
            source = ApkMirrorSource,
            link = Link.Url(apkMirrorUrl),
            alternatives = listOf(githubAlt)
        )

        harness.coordinator.enqueue(primaryUpdate, saveOnly = true)
        harness.coordinator.executeDownloadAndInstall(primaryUpdate)

        snackJob.cancel()
        statusJob.cancel()

        assertEquals(listOf(apkMirrorUrl, githubUrl), requestedUrls.toList())
        assertEquals(
            "Fallback must clear stagingDir before retrying on alternative source",
            false,
            staleMarkerExistedDuringGithubDownload
        )
        assertTrue(
            "INFO snackbar must be emitted on automatic alternative-source fallback",
            snacks.any { it.visualType == SnackVisualType.INFO && it.message.contains("MSG_FALLBACK_ALT") }
        )
        val successStatus = statuses.lastOrNull { it.id == updateId }
        assertNotNull("Expected final AppInstallStatus for fallback download", successStatus)
        assertTrue("Fallback download should succeed", successStatus!!.success)
        assertEquals(
            "effectiveUpdate must switch source to GitHubSource",
            GitHubSource.name,
            successStatus.sourceName
        )
        assertTrue(
            "No failure should remain recorded after successful fallback",
            harness.coordinator.failedUpdatesFlow.value.isEmpty()
        )
    }

    @Test
    fun `APKMirror resolution failure skips incompatible alternative and falls back to PlaySource`() = runBlocking {
        val apkMirrorUrl = "https://www.apkmirror.com/apk/acme/playapp/playapp-3-0-0-release/playapp-3-0-0-android-apk-download/"
        val playBaseUrl = "https://play-cdn.example.test/playapp/base.apk"
        val validApk = minimalApkBytes()
        val requestedUrls = CopyOnWriteArrayList<String>()
        var staleMarkerExistedDuringPlayDownload: Boolean? = null
        var stagingDirRef: File? = null

        val exportDir = tempFolder.newFolder("fallback_play_export")
        DownloadStorageManager.legacyDownloadsDirOverrideForTest = exportDir

        val prefs = Prefs(InMemoryPrefsBackend())
        prefs.markVersionIncompatible("com.acme.playapp", 301L)

        val harness = createHarness(
            folderPrefix = "apkmirror_res_play_fallback",
            prefs = prefs,
            interceptor = Interceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                requestedUrls += url
                when (url) {
                    apkMirrorUrl -> {
                        stagingDirRef?.let { File(it, "stale_before_play.tmp").writeText("stale") }
                        // HTTP 500 causes ApkMirrorResolver to return ApkMirrorResolutionResult.Failed
                        httpResponse(req, code = 500, body = "Server Error".toByteArray(), contentType = "text/plain")
                    }
                    playBaseUrl -> {
                        staleMarkerExistedDuringPlayDownload =
                            stagingDirRef?.let { File(it, "stale_before_play.tmp").exists() }
                        httpResponse(req, code = 200, body = validApk)
                    }
                    else -> httpResponse(req, code = 404)
                }
            },
            integrityVerifierOverride = { _, _, _ -> }
        )

        val updateId = 711
        stagingDirRef = DownloadStorageManager.getStagingDir(harness.context, updateId)

        val snacks = CopyOnWriteArrayList<TextSnack>()
        val statuses = CopyOnWriteArrayList<AppInstallStatus>()
        val snackJob = launch(Dispatchers.Unconfined) {
            harness.snackBar.flow().collect { if (it is TextSnack) snacks += it }
        }
        val statusJob = launch(Dispatchers.Unconfined) {
            harness.installLog.status().collect { statuses += it }
        }

        val incompatibleGitHubAlt = sampleUpdate(
            id = 712,
            pkg = "com.acme.playapp",
            name = "Play App",
            version = "3.0.1",
            versionCode = 301L,
            source = GitHubSource,
            link = Link.Url("https://github.com/acme/playapp/releases/download/v3.0.1/bad.apk")
        )
        val compatiblePlayAlt = sampleUpdate(
            id = 713,
            pkg = "com.acme.playapp",
            name = "Play App",
            version = "3.0.0",
            versionCode = 300L,
            source = PlaySource,
            link = Link.Play {
                listOf(
                    AppFile(
                        name = "base.apk",
                        url = playBaseUrl,
                        size = validApk.size.toLong(),
                        type = AppFile.Type.BASE
                    )
                )
            }
        )
        val primaryUpdate = sampleUpdate(
            id = updateId,
            pkg = "com.acme.playapp",
            name = "Play App",
            version = "3.0.0",
            versionCode = 300L,
            source = ApkMirrorSource,
            link = Link.Url(apkMirrorUrl),
            alternatives = listOf(incompatibleGitHubAlt, compatiblePlayAlt)
        )

        harness.coordinator.enqueue(primaryUpdate, saveOnly = true)
        harness.coordinator.executeDownloadAndInstall(primaryUpdate)

        snackJob.cancel()
        statusJob.cancel()

        assertEquals(listOf(apkMirrorUrl, playBaseUrl), requestedUrls.toList())
        assertEquals(
            "Fallback must clear stagingDir before retrying on PlaySource",
            false,
            staleMarkerExistedDuringPlayDownload
        )
        assertTrue(
            "INFO snackbar must announce fallback to PlaySource",
            snacks.any { it.visualType == SnackVisualType.INFO && it.message.contains("MSG_FALLBACK_ALT") }
        )
        val successStatus = statuses.lastOrNull { it.id == updateId }
        assertNotNull("Expected final AppInstallStatus for PlaySource fallback", successStatus)
        assertTrue("PlaySource fallback should succeed", successStatus!!.success)
        assertEquals(PlaySource.name, successStatus.sourceName)
    }

    // -------------------------------------------------------------------------
    // 2. Sole-source Cloudflare & resolution error paths (L1306-L1361)
    // -------------------------------------------------------------------------

    @Test
    fun `sole-source Cloudflare challenge in foreground single download marks external tracker and emits warning snackbar`() = runBlocking {
        val apkMirrorUrl = "https://www.apkmirror.com/apk/acme/solo/solo-1-2-release/solo-1-2-android-apk-download/"
        val harness = createHarness(
            folderPrefix = "cf_foreground_single",
            interceptor = Interceptor { chain -> cloudflareChallengeResponse(chain.request()) },
            isAppInForegroundOverride = { true }
        )

        val snacks = CopyOnWriteArrayList<TextSnack>()
        val statuses = CopyOnWriteArrayList<AppInstallStatus>()
        val snackJob = launch(Dispatchers.Unconfined) {
            harness.snackBar.flow().collect { if (it is TextSnack) snacks += it }
        }
        val statusJob = launch(Dispatchers.Unconfined) {
            harness.installLog.status().collect { statuses += it }
        }

        val update = sampleUpdate(
            id = 721,
            pkg = "com.acme.solo.fg",
            name = "Solo FG App",
            source = ApkMirrorSource,
            link = Link.Url(apkMirrorUrl)
        )
        harness.coordinator.enqueue(update)
        harness.coordinator.executeDownloadAndInstall(update)

        snackJob.cancel()
        statusJob.cancel()

        val tracked = harness.coordinator.failedUpdatesFlow.value["com.acme.solo.fg"]
        assertNotNull("Cloudflare failure must be stored in failedUpdatesFlow", tracked)
        assertEquals(InstallFailureReason.APKMIRROR_CLOUDFLARE_BLOCKED, tracked!!.failure.reason)
        assertEquals(apkMirrorUrl, tracked.failure.fallbackUrl)
        assertFalse(tracked.failure.isSaveOnly)

        val pending = ExternalUpdateTracker.snapshot()["com.acme.solo.fg"]
        assertNotNull("Foreground single download must call ExternalUpdateTracker.markOpened", pending)
        assertEquals(ApkMirrorSource.name, pending!!.sourceName)

        assertTrue(
            "Foreground single download must emit WARNING snackbar",
            snacks.any { it.visualType == SnackVisualType.WARNING && it.message.contains("MSG_CF_FALLBACK_NAMED") }
        )
        val emitted = statuses.lastOrNull { it.id == 721 }
        assertNotNull(emitted)
        assertFalse("Foreground single download handles snackbar directly so status.snack must be false", emitted!!.snack)
    }

    @Test
    fun `sole-source Cloudflare challenge in background save-only stores fallbackUrl and wasSaveOnly without external tracker`() = runBlocking {
        val apkMirrorUrl = "https://www.apkmirror.com/apk/acme/solobg/solobg-1-2-release/solobg-1-2-android-apk-download/"
        val harness = createHarness(
            folderPrefix = "cf_background_saveonly",
            interceptor = Interceptor { chain -> cloudflareChallengeResponse(chain.request()) },
            isAppInForegroundOverride = { false }
        )

        val snacks = CopyOnWriteArrayList<TextSnack>()
        val statuses = CopyOnWriteArrayList<AppInstallStatus>()
        val snackJob = launch(Dispatchers.Unconfined) {
            harness.snackBar.flow().collect { if (it is TextSnack) snacks += it }
        }
        val statusJob = launch(Dispatchers.Unconfined) {
            harness.installLog.status().collect { statuses += it }
        }

        val update = sampleUpdate(
            id = 722,
            pkg = "com.acme.solo.bg",
            name = "Solo BG App",
            source = ApkMirrorSource,
            link = Link.Url(apkMirrorUrl)
        )
        harness.coordinator.enqueue(update, saveOnly = true)
        harness.coordinator.executeDownloadAndInstall(update)

        snackJob.cancel()
        statusJob.cancel()

        val tracked = harness.coordinator.failedUpdatesFlow.value["com.acme.solo.bg"]
        assertNotNull("Background Cloudflare failure must be stored in failedUpdatesFlow", tracked)
        assertEquals(InstallFailureReason.APKMIRROR_CLOUDFLARE_BLOCKED, tracked!!.failure.reason)
        assertEquals(apkMirrorUrl, tracked.failure.fallbackUrl)
        assertTrue("wasSaveOnly must be preserved on tracked Cloudflare failure", tracked.failure.isSaveOnly)

        assertNull("Background mode must NOT mark ExternalUpdateTracker", ExternalUpdateTracker.snapshot()["com.acme.solo.bg"])
        assertTrue("Background mode must NOT emit foreground warning snackbar", snacks.isEmpty())

        val emitted = statuses.lastOrNull { it.id == 722 }
        assertNotNull(emitted)
        assertTrue("Background mode must set status.snack = true", emitted!!.snack)
        assertTrue("Background save-only status must keep isSaveOnly = true", emitted.isSaveOnly)
    }

    @Test
    fun `sole-source Cloudflare challenge in foreground batch mode suppresses browser fallback`() = runBlocking {
        val apkMirrorUrl = "https://www.apkmirror.com/apk/acme/batch1/batch1-1-0-release/batch1-1-0-android-apk-download/"
        val harness = createHarness(
            folderPrefix = "cf_foreground_batch",
            interceptor = Interceptor { chain -> cloudflareChallengeResponse(chain.request()) },
            isAppInForegroundOverride = { true }
        )

        val snacks = CopyOnWriteArrayList<TextSnack>()
        val statuses = CopyOnWriteArrayList<AppInstallStatus>()
        val snackJob = launch(Dispatchers.Unconfined) {
            harness.snackBar.flow().collect { if (it is TextSnack) snacks += it }
        }
        val statusJob = launch(Dispatchers.Unconfined) {
            harness.installLog.status().collect { statuses += it }
        }

        val first = sampleUpdate(
            id = 723,
            pkg = "com.acme.batch.one",
            name = "Batch One",
            source = ApkMirrorSource,
            link = Link.Url(apkMirrorUrl)
        )
        val second = sampleUpdate(
            id = 724,
            pkg = "com.acme.batch.two",
            name = "Batch Two",
            source = GitHubSource
        )
        harness.coordinator.enqueueBatch(listOf(first, second))
        harness.coordinator.executeDownloadAndInstall(first)

        snackJob.cancel()
        statusJob.cancel()

        val tracked = harness.coordinator.failedUpdatesFlow.value["com.acme.batch.one"]
        assertNotNull(tracked)
        assertEquals(InstallFailureReason.APKMIRROR_CLOUDFLARE_BLOCKED, tracked!!.failure.reason)
        assertEquals(apkMirrorUrl, tracked.failure.fallbackUrl)
        assertNull("Batch mode (activeTasks.size > 1) must NOT call ExternalUpdateTracker.markOpened", ExternalUpdateTracker.snapshot()["com.acme.batch.one"])
        assertTrue("Batch mode must NOT emit foreground warning snackbar", snacks.isEmpty())
        assertTrue("Batch mode must set status.snack = true", statuses.last { it.id == 723 }.snack)
    }

    @Test
    fun `sole-source ApkMirrorDirectResolutionException in foreground emits warning snackbar, marks tracker, and emits failed status`() = runBlocking {
        val apkMirrorUrl = "https://www.apkmirror.com/apk/acme/resfg/resfg-1-0-release/resfg-1-0-android-apk-download/"
        val harness = createHarness(
            folderPrefix = "res_fg",
            interceptor = Interceptor { chain ->
                httpResponse(chain.request(), code = 500, body = "Upstream Error".toByteArray(), contentType = "text/plain")
            },
            isAppInForegroundOverride = { true }
        )

        val snacks = CopyOnWriteArrayList<TextSnack>()
        val statuses = CopyOnWriteArrayList<AppInstallStatus>()
        val snackJob = launch(Dispatchers.Unconfined) {
            harness.snackBar.flow().collect { if (it is TextSnack) snacks += it }
        }
        val statusJob = launch(Dispatchers.Unconfined) {
            harness.installLog.status().collect { statuses += it }
        }

        val update = sampleUpdate(
            id = 725,
            pkg = "com.acme.res.fg",
            name = "Res FG App",
            source = ApkMirrorSource,
            link = Link.Url(apkMirrorUrl)
        )
        harness.coordinator.enqueue(update)
        harness.coordinator.executeDownloadAndInstall(update)

        snackJob.cancel()
        statusJob.cancel()

        assertNotNull("Foreground resolution failure must call ExternalUpdateTracker.markOpened", ExternalUpdateTracker.snapshot()["com.acme.res.fg"])
        assertTrue(
            "Foreground resolution failure must emit WARNING snackbar",
            snacks.any { it.visualType == SnackVisualType.WARNING && it.message == "MSG_RESOLUTION_FALLBACK" }
        )
        val emitted = statuses.lastOrNull { it.id == 725 }
        assertNotNull(emitted)
        assertFalse(emitted!!.success)
        assertFalse(emitted.snack)
        // Documents current behavior: ApkMirrorDirectResolutionException does not record into failedUpdatesFlow.
        assertNull(harness.coordinator.failedUpdatesFlow.value["com.acme.res.fg"])
    }

    @Test
    fun `sole-source ApkMirrorDirectResolutionException in background skips tracker and warning snackbar while emitting failed status`() = runBlocking {
        val apkMirrorUrl = "https://www.apkmirror.com/apk/acme/resbg/resbg-1-0-release/resbg-1-0-android-apk-download/"
        val harness = createHarness(
            folderPrefix = "res_bg",
            interceptor = Interceptor { chain ->
                httpResponse(chain.request(), code = 500, body = "Upstream Error".toByteArray(), contentType = "text/plain")
            },
            isAppInForegroundOverride = { false }
        )

        val snacks = CopyOnWriteArrayList<TextSnack>()
        val statuses = CopyOnWriteArrayList<AppInstallStatus>()
        val snackJob = launch(Dispatchers.Unconfined) {
            harness.snackBar.flow().collect { if (it is TextSnack) snacks += it }
        }
        val statusJob = launch(Dispatchers.Unconfined) {
            harness.installLog.status().collect { statuses += it }
        }

        val update = sampleUpdate(
            id = 726,
            pkg = "com.acme.res.bg",
            name = "Res BG App",
            source = ApkMirrorSource,
            link = Link.Url(apkMirrorUrl)
        )
        harness.coordinator.enqueue(update)
        harness.coordinator.executeDownloadAndInstall(update)

        snackJob.cancel()
        statusJob.cancel()

        assertNull("Background resolution failure must NOT mark ExternalUpdateTracker", ExternalUpdateTracker.snapshot()["com.acme.res.bg"])
        assertTrue("Background resolution failure must NOT emit warning snackbar", snacks.isEmpty())
        val emitted = statuses.lastOrNull { it.id == 726 }
        assertNotNull(emitted)
        assertFalse(emitted!!.success)
        assertFalse(emitted.snack)
        assertNull(harness.coordinator.failedUpdatesFlow.value["com.acme.res.bg"])
    }

    // -------------------------------------------------------------------------
    // 3. Integrity exception mapping & guards (L1362-L1423)
    // -------------------------------------------------------------------------

    private suspend fun runIntegrityReasonScenario(
        folderPrefix: String,
        updateId: Int,
        pkg: String,
        exception: ApkIntegrityException,
        saveOnly: Boolean = false
    ): Triple<TestHarness, List<TextSnack>, List<AppInstallStatus>> {
        val validApk = minimalApkBytes()
        val harness = createHarness(
            folderPrefix = folderPrefix,
            interceptor = Interceptor { chain -> httpResponse(chain.request(), code = 200, body = validApk) },
            integrityVerifierOverride = { _, _, _ -> throw exception }
        )

        val snacks = CopyOnWriteArrayList<TextSnack>()
        val statuses = CopyOnWriteArrayList<AppInstallStatus>()
        val snackJob = kotlinx.coroutines.coroutineScope {
            val sJob = launch(Dispatchers.Unconfined) {
                harness.snackBar.flow().collect { if (it is TextSnack) snacks += it }
            }
            val stJob = launch(Dispatchers.Unconfined) {
                harness.installLog.status().collect { statuses += it }
            }
            val update = sampleUpdate(id = updateId, pkg = pkg, name = "Integrity App", source = GitHubSource)
            harness.coordinator.enqueue(update, saveOnly = saveOnly)
            harness.coordinator.executeDownloadAndInstall(update)
            sJob.cancel()
            stJob.cancel()
        }
        @Suppress("UNUSED_EXPRESSION")
        snackJob
        return Triple(harness, snacks.toList(), statuses.toList())
    }

    @Test
    fun `ApkIntegrityException INVALID_ARCHIVE maps to INTEGRITY_INVALID_ARCHIVE and deletes stagingDir`() = runBlocking {
        val (harness, _, statuses) = runIntegrityReasonScenario(
            folderPrefix = "int_invalid_archive",
            updateId = 731,
            pkg = "com.acme.int.invalid",
            exception = ApkIntegrityException("Corrupt ZIP", ApkIntegrityException.Reason.INVALID_ARCHIVE)
        )
        val tracked = harness.coordinator.failedUpdatesFlow.value["com.acme.int.invalid"]
        assertNotNull(tracked)
        assertEquals(InstallFailureReason.INTEGRITY_INVALID_ARCHIVE, tracked!!.failure.reason)
        assertEquals("MSG_INTEGRITY_FAILED", tracked.failure.userMessage)
        assertTrue(statuses.last { it.id == 731 }.snack)
        assertFalse(
            "stagingDir must be deleted on INVALID_ARCHIVE",
            File(DownloadStorageManager.getDownloadDir(harness.context), "download_staging_731").exists()
        )
    }

    @Test
    fun `ApkIntegrityException HASH_MISMATCH maps to INTEGRITY_HASH_MISMATCH and deletes stagingDir`() = runBlocking {
        val (harness, _, statuses) = runIntegrityReasonScenario(
            folderPrefix = "int_hash_mismatch",
            updateId = 732,
            pkg = "com.acme.int.hash",
            exception = ApkIntegrityException("SHA-256 mismatch", ApkIntegrityException.Reason.HASH_MISMATCH)
        )
        val tracked = harness.coordinator.failedUpdatesFlow.value["com.acme.int.hash"]
        assertNotNull(tracked)
        assertEquals(InstallFailureReason.INTEGRITY_HASH_MISMATCH, tracked!!.failure.reason)
        assertEquals("MSG_HASH_MISMATCH", tracked.failure.userMessage)
        assertTrue(statuses.last { it.id == 732 }.snack)
        assertFalse(
            "stagingDir must be deleted on HASH_MISMATCH",
            File(DownloadStorageManager.getDownloadDir(harness.context), "download_staging_732").exists()
        )
    }

    @Test
    fun `ApkIntegrityException PACKAGE_MISMATCH maps to INTEGRITY_PACKAGE_MISMATCH and deletes stagingDir`() = runBlocking {
        val (harness, _, statuses) = runIntegrityReasonScenario(
            folderPrefix = "int_pkg_mismatch",
            updateId = 733,
            pkg = "com.acme.int.pkg",
            exception = ApkIntegrityException("Wrong packageName", ApkIntegrityException.Reason.PACKAGE_MISMATCH)
        )
        val tracked = harness.coordinator.failedUpdatesFlow.value["com.acme.int.pkg"]
        assertNotNull(tracked)
        assertEquals(InstallFailureReason.INTEGRITY_PACKAGE_MISMATCH, tracked!!.failure.reason)
        assertEquals("MSG_INTEGRITY_FAILED", tracked.failure.userMessage)
        assertTrue(statuses.last { it.id == 733 }.snack)
        assertFalse(
            "stagingDir must be deleted on PACKAGE_MISMATCH",
            File(DownloadStorageManager.getDownloadDir(harness.context), "download_staging_733").exists()
        )
    }

    @Test
    fun `ApkIntegrityException VERSION_DOWNGRADE maps to INTEGRITY_DOWNGRADE and deletes stagingDir`() = runBlocking {
        val (harness, _, statuses) = runIntegrityReasonScenario(
            folderPrefix = "int_downgrade",
            updateId = 734,
            pkg = "com.acme.int.downgrade",
            exception = ApkIntegrityException("Downgrade blocked", ApkIntegrityException.Reason.VERSION_DOWNGRADE)
        )
        val tracked = harness.coordinator.failedUpdatesFlow.value["com.acme.int.downgrade"]
        assertNotNull(tracked)
        assertEquals(InstallFailureReason.INTEGRITY_DOWNGRADE, tracked!!.failure.reason)
        assertEquals("MSG_DOWNGRADE_BLOCKED", tracked.failure.userMessage)
        assertTrue(statuses.last { it.id == 734 }.snack)
        assertFalse(
            "stagingDir must be deleted on VERSION_DOWNGRADE",
            File(DownloadStorageManager.getDownloadDir(harness.context), "download_staging_734").exists()
        )
    }

    @Test
    fun `ApkIntegrityException SIGNATURE_MISMATCH maps to SIGNATURE_MISMATCH and attempts repo incompatibility lookup`() = runBlocking {
        val (harness, _, statuses) = runIntegrityReasonScenario(
            folderPrefix = "int_sig_mismatch",
            updateId = 735,
            pkg = "com.acme.int.sig",
            exception = ApkIntegrityException(
                message = "Signer mismatch",
                reason = ApkIntegrityException.Reason.SIGNATURE_MISMATCH,
                isInternalVerifierError = false
            )
        )
        val tracked = harness.coordinator.failedUpdatesFlow.value["com.acme.int.sig"]
        assertNotNull(tracked)
        assertEquals(InstallFailureReason.SIGNATURE_MISMATCH, tracked!!.failure.reason)
        assertTrue(tracked.failure.userMessage?.startsWith("MSG_SIGNATURE_MISMATCH") == true)
        val emitted = statuses.last { it.id == 735 }
        assertTrue(emitted.snack)
        assertFalse(emitted.isInternalVerifierError)
        assertTrue(
            "Normal SIGNATURE_MISMATCH must query installed signer for repo incompatibility tracking",
            harness.packageManagerQueried.get()
        )
        assertFalse(
            "stagingDir must be deleted on SIGNATURE_MISMATCH",
            File(DownloadStorageManager.getDownloadDir(harness.context), "download_staging_735").exists()
        )
    }

    @Test
    fun `ApkIntegrityException SIGNATURE_MISMATCH with isInternalVerifierError does not blacklist repo`() = runBlocking {
        val (harness, _, statuses) = runIntegrityReasonScenario(
            folderPrefix = "int_sig_internal",
            updateId = 736,
            pkg = "com.acme.int.sig.internal",
            exception = ApkIntegrityException(
                message = "apksig internal error",
                reason = ApkIntegrityException.Reason.SIGNATURE_MISMATCH,
                isInternalVerifierError = true
            )
        )
        val tracked = harness.coordinator.failedUpdatesFlow.value["com.acme.int.sig.internal"]
        assertNotNull(tracked)
        assertEquals(InstallFailureReason.SIGNATURE_MISMATCH, tracked!!.failure.reason)
        assertEquals(
            "Internal verifier error must use generic integrity error message",
            "MSG_INTEGRITY_FAILED",
            tracked.failure.userMessage
        )
        val emitted = statuses.last { it.id == 736 }
        assertTrue(emitted.isInternalVerifierError)
        assertFalse(
            "Internal verifier error must NOT query installed signer or blacklist repo",
            harness.packageManagerQueried.get()
        )
        assertTrue(harness.prefs.readIncompatibleRepoSignaturesSafe().isEmpty())
    }

    @Test
    fun `ApkIntegrityException SIGNATURE_MISMATCH in save-only mode emits save error snackbar and does not blacklist repo`() = runBlocking {
        val (harness, snacks, statuses) = runIntegrityReasonScenario(
            folderPrefix = "int_sig_saveonly",
            updateId = 737,
            pkg = "com.acme.int.sig.saveonly",
            exception = ApkIntegrityException(
                message = "Signer mismatch",
                reason = ApkIntegrityException.Reason.SIGNATURE_MISMATCH,
                isInternalVerifierError = false
            ),
            saveOnly = true
        )
        val tracked = harness.coordinator.failedUpdatesFlow.value["com.acme.int.sig.saveonly"]
        assertNotNull(tracked)
        assertEquals(InstallFailureReason.SIGNATURE_MISMATCH, tracked!!.failure.reason)
        assertTrue(tracked.failure.isSaveOnly)
        assertEquals("MSG_INTEGRITY_FAILED", tracked.failure.userMessage)
        assertTrue(
            "Save-APK integrity failure must emit ERROR snackbar with combined save + cause message",
            snacks.any {
                it.visualType == SnackVisualType.ERROR &&
                    it.message == "MSG_SAVE_ERROR — MSG_INTEGRITY_FAILED"
            }
        )
        val emitted = statuses.last { it.id == 737 }
        assertFalse("Save-APK integrity failure handles snackbar directly so status.snack must be false", emitted.snack)
        assertTrue(emitted.isSaveOnly)
        assertFalse(
            "Save-APK mode must NOT query installed signer or blacklist repo",
            harness.packageManagerQueried.get()
        )
        assertTrue(harness.prefs.readIncompatibleRepoSignaturesSafe().isEmpty())
    }

    // -------------------------------------------------------------------------
    // 4. Signature mismatch (L1228-L1260) & Save-APK export failure (L1143-L1160)
    // -------------------------------------------------------------------------

    @Test
    fun `ApkSignatureCheckResult Mismatch deletes stagingDir, logs SIGNATURE_MISMATCH, and records incompatible repo`() = runBlocking {
        val validApk = minimalApkBytes()
        val installedSha = "a".repeat(64)
        val archiveSha = "b".repeat(64)
        val harness = createHarness(
            folderPrefix = "sig_check_mismatch",
            interceptor = Interceptor { chain -> httpResponse(chain.request(), code = 200, body = validApk) },
            integrityVerifierOverride = { _, _, _ -> },
            signatureVerifierOverride = { _, _ ->
                ApkSignatureCheckResult.Mismatch(
                    installedSignersSha256 = setOf(installedSha),
                    archiveSignersSha256 = setOf(archiveSha)
                )
            }
        )

        val statuses = CopyOnWriteArrayList<AppInstallStatus>()
        val statusJob = launch(Dispatchers.Unconfined) {
            harness.installLog.status().collect { statuses += it }
        }

        val repoUrl = "https://github.com/acme/signedapp/releases/download/v2.0/app.apk"
        val update = sampleUpdate(
            id = 741,
            pkg = "com.acme.signedapp",
            name = "Signed App",
            source = GitHubSource,
            link = Link.Url(repoUrl)
        )
        harness.coordinator.enqueue(update)
        harness.coordinator.executeDownloadAndInstall(update)
        statusJob.cancel()

        assertFalse(
            "stagingDir must be deleted on ApkSignatureCheckResult.Mismatch",
            File(DownloadStorageManager.getDownloadDir(harness.context), "download_staging_741").exists()
        )
        val tracked = harness.coordinator.failedUpdatesFlow.value["com.acme.signedapp"]
        assertNotNull(tracked)
        assertEquals(InstallFailureReason.SIGNATURE_MISMATCH, tracked!!.failure.reason)
        assertTrue(tracked.failure.technicalDetail?.contains(installedSha) == true)
        assertTrue(tracked.failure.technicalDetail?.contains(archiveSha) == true)

        val emitted = statuses.last { it.id == 741 }
        assertFalse(emitted.success)
        assertTrue(emitted.snack)
        assertEquals(InstallFailureReason.SIGNATURE_MISMATCH, emitted.failureReason)

        val binding = harness.repoMappingManager.parseRepoUrl(repoUrl)
        assertNotNull(binding)
        assertTrue(
            "Incompatible GitHub repo must be persisted in RepoMappingManager",
            harness.repoMappingManager.isSignatureIncompatible("com.acme.signedapp", binding!!, installedSha)
        )
    }

    @Test
    fun `Save-APK export failure records SAVE_APK_FAILED and emits error snackbar`() = runBlocking {
        val validApk = minimalApkBytes()
        // Point legacy downloads root to a regular file so File(regularFile, "ApkUp") cannot be created/written.
        val blockingFile = tempFolder.newFile("not_a_directory_downloads_root")
        DownloadStorageManager.legacyDownloadsDirOverrideForTest = blockingFile

        val harness = createHarness(
            folderPrefix = "save_apk_export_fail",
            interceptor = Interceptor { chain -> httpResponse(chain.request(), code = 200, body = validApk) },
            integrityVerifierOverride = { _, _, _ -> }
        )

        val snacks = CopyOnWriteArrayList<TextSnack>()
        val statuses = CopyOnWriteArrayList<AppInstallStatus>()
        val snackJob = launch(Dispatchers.Unconfined) {
            harness.snackBar.flow().collect { if (it is TextSnack) snacks += it }
        }
        val statusJob = launch(Dispatchers.Unconfined) {
            harness.installLog.status().collect { statuses += it }
        }

        val update = sampleUpdate(
            id = 742,
            pkg = "com.acme.exportfail",
            name = "Export Fail App",
            source = GitHubSource
        )
        harness.coordinator.enqueue(update, saveOnly = true)
        harness.coordinator.executeDownloadAndInstall(update)

        snackJob.cancel()
        statusJob.cancel()

        assertTrue(
            "Export failure must emit ERROR snackbar",
            snacks.any { it.visualType == SnackVisualType.ERROR && it.message == "MSG_SAVE_ERROR" }
        )
        val tracked = harness.coordinator.failedUpdatesFlow.value["com.acme.exportfail"]
        assertNotNull("Export failure must be recorded in failedUpdatesFlow", tracked)
        assertEquals(InstallFailureReason.SAVE_APK_FAILED, tracked!!.failure.reason)
        assertTrue(tracked.failure.isSaveOnly)
        assertTrue(
            "Technical detail should contain formatted export failure info",
            tracked.failure.technicalDetail?.startsWith("Export failed (") == true
        )
        val emitted = statuses.last { it.id == 742 }
        assertFalse(emitted.success)
        assertFalse(emitted.snack)
        assertTrue(emitted.isSaveOnly)
        assertEquals(InstallFailureReason.SAVE_APK_FAILED, emitted.failureReason)
    }

    // -------------------------------------------------------------------------
    // 5. downloadUpdateFiles input & APKMirror bundle SHA-256 guards (L1591-L1690)
    // -------------------------------------------------------------------------

    @Test
    fun `downloadUpdateFiles rejects Link Empty`() = runBlocking {
        val harness = createHarness(
            folderPrefix = "guard_link_empty",
            interceptor = Interceptor { chain -> httpResponse(chain.request(), code = 200) }
        )
        val update = sampleUpdate(
            id = 751,
            pkg = "com.acme.guard.empty",
            link = Link.Empty
        )
        harness.coordinator.executeDownloadAndInstall(update)

        val tracked = harness.coordinator.failedUpdatesFlow.value["com.acme.guard.empty"]
        assertNotNull(tracked)
        assertTrue(
            "Technical detail should indicate empty download link",
            tracked!!.failure.technicalDetail?.contains("Empty download link") == true
        )
    }

    @Test
    fun `downloadUpdateFiles rejects empty Link Play file list`() = runBlocking {
        val harness = createHarness(
            folderPrefix = "guard_link_play_empty",
            interceptor = Interceptor { chain -> httpResponse(chain.request(), code = 200) }
        )
        val update = sampleUpdate(
            id = 752,
            pkg = "com.acme.guard.playempty",
            source = PlaySource,
            link = Link.Play { emptyList() }
        )
        harness.coordinator.executeDownloadAndInstall(update)

        val tracked = harness.coordinator.failedUpdatesFlow.value["com.acme.guard.playempty"]
        assertNotNull(tracked)
        assertTrue(
            "Technical detail should indicate empty Play Store APK list",
            tracked!!.failure.technicalDetail?.contains("No Play Store APK files returned") == true
        )
    }

    @Test
    fun `downloadUpdateFiles rejects blank Link Url`() = runBlocking {
        val harness = createHarness(
            folderPrefix = "guard_link_blank_url",
            interceptor = Interceptor { chain -> httpResponse(chain.request(), code = 200) }
        )
        val update = sampleUpdate(
            id = 753,
            pkg = "com.acme.guard.blankurl",
            link = Link.Url("   ")
        )
        harness.coordinator.executeDownloadAndInstall(update)

        val tracked = harness.coordinator.failedUpdatesFlow.value["com.acme.guard.blankurl"]
        assertNotNull(tracked)
        assertTrue(
            "Technical detail should indicate blank download URL",
            tracked!!.failure.technicalDetail?.contains("Blank download URL") == true
        )
    }

    @Test
    fun `downloadUpdateFiles verifies APKMirror bundle SHA-256 and deletes tempPayload on mismatch`() = runBlocking {
        val variantUrl = "https://www.apkmirror.com/apk/acme/bundle/bundle-2-0-apk/bundle-2-0-bundle-download/"
        val cdnUrl = "https://download.apkmirror.com/secure/2026/bundle-2.0.apkm?token=sha123"
        val variantHtml = """
            <html><body>
                <span class="badge badge-bundle">BUNDLE</span>
                <a class="accent_bg btn btn-flat downloadButton" href="/apk/acme/bundle/bundle-2-0-apk/bundle-2-0-bundle-download/download/?key=bundlekey123">Download APK Bundle</a>
            </body></html>
        """.trimIndent()
        val intermediateHtml = """
            <html><body>
                <p>If not, <a rel="nofollow" href="/wp-content/themes/APKMirror/download.php?id=12345&amp;key=bundlekey123">click here</a>.</p>
            </body></html>
        """.trimIndent()
        val payloadBytes = minimalApkBytes("wrong-hash-payload")

        val harness = createHarness(
            folderPrefix = "guard_apkmirror_sha256",
            interceptor = Interceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                when {
                    url == variantUrl -> httpResponse(req, code = 200, body = variantHtml.toByteArray(), contentType = "text/html")
                    url.contains("/download/?key=") -> httpResponse(req, code = 200, body = intermediateHtml.toByteArray(), contentType = "text/html")
                    url.contains("download.php") -> httpResponse(
                        req,
                        code = 302,
                        body = ByteArray(0),
                        contentType = "text/plain",
                        headers = mapOf("Location" to cdnUrl)
                    )
                    else -> httpResponse(
                        req,
                        code = 200,
                        body = payloadBytes,
                        headers = mapOf("Content-Disposition" to "attachment; filename=\"bundle.apkm\"")
                    )
                }
            }
        )

        val wrongExpectedSha256 = "0".repeat(64)
        val update = sampleUpdate(
            id = 754,
            pkg = "com.acme.guard.bundlesha",
            name = "Bundle SHA App",
            source = ApkMirrorSource,
            link = Link.Url(variantUrl, expectedSha256 = wrongExpectedSha256)
        )
        harness.coordinator.executeDownloadAndInstall(update)

        val tracked = harness.coordinator.failedUpdatesFlow.value["com.acme.guard.bundlesha"]
        assertNotNull("APKMirror bundle SHA-256 mismatch must be recorded", tracked)
        assertEquals(InstallFailureReason.INTEGRITY_HASH_MISMATCH, tracked!!.failure.reason)

        val stagingDir = File(DownloadStorageManager.getDownloadDir(harness.context), "download_staging_754")
        assertFalse("tempPayload bundle.apkm must be deleted on SHA-256 mismatch", File(stagingDir, "bundle.apkm").exists())
        assertFalse("stagingDir must be deleted on SHA-256 mismatch", stagingDir.exists())
    }
}
