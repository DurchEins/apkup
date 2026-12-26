package com.apkup

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.content.res.Resources
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.apkup.data.ui.ApkMirrorSource
import com.apkup.data.ui.AppInstallStatus
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.Link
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
import com.apkup.util.DownloadNotificationManager
import com.apkup.util.Downloader
import com.apkup.util.InstallLog
import com.apkup.util.play.PlayHttpClient
import com.apkup.util.SessionInstaller
import com.apkup.util.SnackBar
import com.apkup.util.Stringer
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
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.Cache
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadCoordinatorFailureStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val coordinatorsToClose = mutableListOf<DownloadCoordinator>()
    private val installersToClose = mutableListOf<SessionInstaller>()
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
        coordinatorsToClose.forEach { it.close() }
        coordinatorsToClose.clear()
        installersToClose.forEach { it.close() }
        installersToClose.clear()
        Dispatchers.resetMain()
    }

    @Suppress("DEPRECATION")
    private fun createStubResources(): Resources = object : Resources(null, null, null) {
        override fun getString(id: Int): String = "stub"
        override fun getString(id: Int, vararg formatArgs: Any?): String = "stub"
    }

    private fun createFakeContext(baseDir: File, cacheDir: File): Context {
        val stubResources = createStubResources()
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

    private fun sampleUpdate(
        id: Int,
        pkg: String,
        name: String,
        source: com.apkup.data.ui.Source = GitHubSource,
        url: String = "https://github.com/example/$pkg/releases/download/v2.0/app.apk"
    ) = AppUpdate(
        id = id,
        name = name,
        packageName = pkg,
        version = "2.0.0",
        oldVersion = "1.0.0",
        versionCode = 20L,
        oldVersionCode = 10L,
        source = source,
        link = Link.Url(url)
    )

    private suspend fun awaitCondition(timeoutMs: Long = 3_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            delay(15)
        }
    }

    @Test
    fun `ApkmExtractionException is mapped to INTEGRITY_INVALID_ARCHIVE and marked non-retryable in batch`() = runBlocking {
        val baseDir = tempFolder.newFolder("apkm_fail_base")
        val cacheDir = tempFolder.newFolder("apkm_fail_cache")
        val fakeContext = createFakeContext(baseDir, cacheDir)

        // Build an APKM ZIP containing > MAX_APK_SPLIT_ENTRIES (129) dummy .apk entries so
        // isApkmArchive() returns true and extractApkm() throws ApkmExtractionException(SPLIT_LIMIT_EXCEEDED).
        val excessiveSplitsZip = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                for (i in 1..129) {
                    zos.putNextEntry(ZipEntry("split_$i.apk"))
                    zos.write("x".toByteArray())
                    zos.closeEntry()
                }
            }
        }.toByteArray()

        val variantUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-bundle-download/"
        val cdnUrl = "https://download.apkmirror.com/secure/2026/spotify-8.9.12.apkm?token=test123"
        val variantHtml = """
            <html><body>
                <span class="badge badge-bundle">BUNDLE</span>
                <a class="accent_bg btn btn-flat downloadButton" href="/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-bundle-download/download/?key=bundle123456789">Download APK Bundle</a>
            </body></html>
        """.trimIndent()
        val intermediateHtml = """
            <html><body>
                <p>Your download will start immediately. If not, <a rel="nofollow" href="/wp-content/themes/APKMirror/download.php?id=987654&amp;key=bundlekey">click here</a>.</p>
            </body></html>
        """.trimIndent()

        val httpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                when {
                    url == variantUrl -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(variantHtml.toResponseBody("text/html".toMediaType()))
                        .build()
                    url.contains("/download/?key=") -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(intermediateHtml.toResponseBody("text/html".toMediaType()))
                        .build()
                    url.contains("download.php") -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(302)
                        .message("Found")
                        .header("Location", cdnUrl)
                        .body("".toResponseBody("text/plain".toMediaType()))
                        .build()
                    else -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("Content-Disposition", "attachment; filename=\"bundle.apkm\"")
                        .body(excessiveSplitsZip.toResponseBody("application/octet-stream".toMediaType()))
                        .build()
                }
            }
            .build()

        val prefs = Prefs(InMemoryPrefsBackend())
        val installLog = InstallLog()
        val installer = SessionInstaller(context = null, installLog = installLog, prefs = prefs).also {
            installersToClose += it
        }
        val coordinator = DownloadCoordinator(
            context = fakeContext,
            downloader = Downloader(httpClient, httpClient),
            installer = installer,
            installLog = installLog,
            snackBar = SnackBar(),
            stringer = Stringer(fakeContext),
            prefs = prefs,
            apkMirrorResolver = ApkMirrorResolver(client = httpClient, minDelayMs = 0L),
            repoMappingManager = RepoMappingManager(context = null, prefs = prefs, gson = Gson()),
            notificationManager = DownloadNotificationManager(fakeContext),
            workSchedulerOverride = { _, _ -> }
        ).also { coordinatorsToClose += it }

        val update = sampleUpdate(
            id = 501,
            pkg = "com.example.corruptapkm",
            name = "Corrupt APKM App",
            source = ApkMirrorSource,
            url = variantUrl
        )
        coordinator.executeDownloadAndInstall(update)

        val tracked = coordinator.failedUpdatesFlow.value["com.example.corruptapkm"]
        assertNotNull("Extraction failure must be stored in unified failedUpdatesFlow", tracked)
        assertEquals(InstallFailureReason.INTEGRITY_INVALID_ARCHIVE, tracked!!.failure.reason)
        assertFalse("APKM extraction failure must NOT be retryable in batch", tracked.retryableInBatch)
        assertTrue(
            "Technical detail should contain typed extraction reason",
            tracked.failure.technicalDetail?.contains("SPLIT_LIMIT_EXCEEDED") == true
        )
        assertTrue(
            "failedBatchUpdatesFlow must exclude non-retryable APKM extraction failures",
            coordinator.failedBatchUpdatesFlow.value.isEmpty()
        )
    }

    @Test
    fun `observeInstallEvents captures async PackageInstaller failures and clears entries on success`() = runBlocking {
        val baseDir = tempFolder.newFolder("async_fail_base")
        val cacheDir = tempFolder.newFolder("async_fail_cache")
        val fakeContext = createFakeContext(baseDir, cacheDir)
        val okHttp = OkHttpClient.Builder().build()
        val prefs = Prefs(InMemoryPrefsBackend())
        val installLog = InstallLog()

        val installer = SessionInstaller(context = null, installLog = installLog, prefs = prefs).also {
            installersToClose += it
        }
        val coordinator = DownloadCoordinator(
            context = fakeContext,
            downloader = Downloader(okHttp, okHttp),
            installer = installer,
            installLog = installLog,
            snackBar = SnackBar(),
            stringer = Stringer(fakeContext),
            prefs = prefs,
            apkMirrorResolver = ApkMirrorResolver(client = okHttp, minDelayMs = 0L),
            repoMappingManager = RepoMappingManager(context = null, prefs = prefs, gson = Gson()),
            notificationManager = DownloadNotificationManager(fakeContext),
            workSchedulerOverride = { _, _ -> /* Keep tasks in knownUpdatesById without draining */ }
        ).also { coordinatorsToClose += it }
        awaitCondition { installLog.statusSubscriberCount() > 0 }
        assertTrue(installLog.statusSubscriberCount() > 0)

        val storageUpdate = sampleUpdate(601, "com.example.storage", "Storage App")
        val sigUpdate = sampleUpdate(602, "com.example.sig", "Sig App")
        val abortUpdate = sampleUpdate(603, "com.example.abort", "Abort App")
        coordinator.enqueueBatch(listOf(storageUpdate, sigUpdate, abortUpdate))

        // Emit async PackageInstaller failures as SessionInstaller does
        installLog.emitStatus(
            AppInstallStatus(
                success = false,
                id = 601,
                failureReason = InstallFailureReason.STORAGE_FULL,
                packageName = storageUpdate.packageName,
                appName = storageUpdate.name,
                sourceName = storageUpdate.source.name,
                userMessage = "Not enough storage",
                technicalDetail = "INSTALL_FAILED_INSUFFICIENT_STORAGE"
            )
        )
        installLog.emitStatus(
            AppInstallStatus(
                success = false,
                id = 602,
                failureReason = InstallFailureReason.SIGNATURE_MISMATCH,
                packageName = sigUpdate.packageName,
                appName = sigUpdate.name,
                sourceName = sigUpdate.source.name,
                userMessage = "Signature conflict",
                technicalDetail = "INSTALL_FAILED_UPDATE_INCOMPATIBLE"
            )
        )
        installLog.emitStatus(
            AppInstallStatus(
                success = false,
                id = 603,
                failureReason = InstallFailureReason.ABORTED,
                packageName = abortUpdate.packageName,
                appName = abortUpdate.name,
                sourceName = abortUpdate.source.name,
                userMessage = "Cancelled by user",
                technicalDetail = "STATUS_FAILURE_ABORTED"
            )
        )

        awaitCondition { coordinator.failedUpdatesFlow.value.size == 3 }

        val store = coordinator.failedUpdatesFlow.value
        assertEquals(3, store.size)

        val storageEntry = store.getValue("com.example.storage")
        assertEquals(InstallFailureReason.STORAGE_FULL, storageEntry.failure.reason)
        assertTrue(storageEntry.retryableInBatch)
        assertEquals(storageUpdate, storageEntry.update)

        val sigEntry = store.getValue("com.example.sig")
        assertEquals(InstallFailureReason.SIGNATURE_MISMATCH, sigEntry.failure.reason)
        assertFalse(sigEntry.retryableInBatch)

        val abortEntry = store.getValue("com.example.abort")
        assertEquals(InstallFailureReason.ABORTED, abortEntry.failure.reason)
        assertFalse(abortEntry.retryableInBatch)

        // Only STORAGE_FULL is retryable in batch
        assertEquals(listOf("com.example.storage"), coordinator.failedBatchUpdatesFlow.value.map { it.packageName })

        // Async install success for com.example.storage (even with different id) clears it by stableKey
        installLog.emitStatus(
            AppInstallStatus(
                success = true,
                id = 9999,
                snack = false,
                packageName = "com.example.storage"
            )
        )
        awaitCondition { !coordinator.failedUpdatesFlow.value.containsKey("com.example.storage") }
        assertFalse(coordinator.failedUpdatesFlow.value.containsKey("com.example.storage"))
        assertEquals(2, coordinator.failedUpdatesFlow.value.size)

        // Single dismiss removes only the dismissed key
        coordinator.dismissFailure("com.example.abort")
        assertEquals(setOf("com.example.sig"), coordinator.failedUpdatesFlow.value.keys)

        // Clear all removes everything
        coordinator.clearFailedUpdates()
        assertTrue(coordinator.failedUpdatesFlow.value.isEmpty())
    }

    @Test
    fun `UpdatesViewModel retryFailedBatchUpdates only retries retryable errors and preserves permanent errors`() = runBlocking {
        val baseDir = tempFolder.newFolder("vm_retry_base")
        val cacheDir = tempFolder.newFolder("vm_retry_cache")
        val fakeContext = createFakeContext(baseDir, cacheDir)
        val okHttp = OkHttpClient.Builder().build()
        val gson = Gson()
        val prefs = Prefs(InMemoryPrefsBackend())
        val installLog = InstallLog()
        val snackBar = SnackBar()
        val stringer = Stringer(fakeContext)
        val downloader = Downloader(okHttp, okHttp)
        val installer = SessionInstaller(context = null, installLog = installLog, prefs = prefs).also {
            installersToClose += it
        }
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        val resolver = ApkMirrorResolver(client = okHttp, minDelayMs = 0L)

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
            workSchedulerOverride = { _, _ -> /* Prevent automatic draining so we can inspect activeTasksFlow */ }
        ).also { coordinatorsToClose += it }
        awaitCondition { installLog.statusSubscriberCount() > 0 }
        assertTrue(installLog.statusSubscriberCount() > 0)

        val appsRepo = AppsRepository(context = fakeContext, prefs = prefs)
        val apkMirrorService = Retrofit.Builder()
            .client(okHttp)
            .baseUrl("https://www.apkmirror.com")
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
            .create(ApkMirrorService::class.java)
        val updatesRepo = UpdatesRepository(
            appsRepository = appsRepo,
            apkMirrorRepository = ApkMirrorRepository(apkMirrorService, fakeContext.packageManager, okHttp),
            playRepository = PlayRepository(
                fakeContext,
                PlayHttpClient(Cache(tempFolder.newFolder("vm_play_cache"), 1024L * 1024L)),
                gson,
                prefs
            ),
            izzyOnDroidRepository = IzzyOnDroidRepository(fakeContext, okHttp, gson, prefs, mappingManager),
            gitHubRepository = GitHubRepository(fakeContext, okHttp, gson, prefs, mappingManager),
            gitLabRepository = GitLabRepository(fakeContext, okHttp, gson, prefs, mappingManager),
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
            context = null,
            apkMirrorResolver = resolver,
            downloadCoordinator = coordinator
        ).also { viewModelsToClear += it }

        val networkUpdate = sampleUpdate(701, "com.example.net", "Network App")
        val storageUpdate = sampleUpdate(702, "com.example.disk", "Disk App")
        val corruptUpdate = sampleUpdate(703, "com.example.corrupt", "Corrupt App")
        val sigUpdate = sampleUpdate(704, "com.example.sig", "Sig App")

        updatesRepo.saveSnapshotToCache(
            result = com.apkup.data.ui.UpdateCheckResult(
                updates = listOf(networkUpdate, storageUpdate, corruptUpdate, sigUpdate),
                successfulRequests = 1,
                failedRequests = 0,
                totalApps = 4
            ),
            timestampMillis = System.currentTimeMillis()
        )
        assertTrue(vm.restoreCacheImmediately())

        coordinator.enqueueBatch(listOf(networkUpdate, storageUpdate, corruptUpdate, sigUpdate))

        installLog.emitStatus(
            AppInstallStatus(
                success = false,
                id = 701,
                failureReason = InstallFailureReason.GENERIC,
                packageName = networkUpdate.packageName,
                appName = networkUpdate.name,
                sourceName = networkUpdate.source.name,
                technicalDetail = "SocketTimeoutException"
            )
        )
        installLog.emitStatus(
            AppInstallStatus(
                success = false,
                id = 702,
                failureReason = InstallFailureReason.STORAGE_FULL,
                packageName = storageUpdate.packageName,
                appName = storageUpdate.name,
                sourceName = storageUpdate.source.name,
                technicalDetail = "INSTALL_FAILED_INSUFFICIENT_STORAGE"
            )
        )
        installLog.emitStatus(
            AppInstallStatus(
                success = false,
                id = 703,
                failureReason = InstallFailureReason.INTEGRITY_INVALID_ARCHIVE,
                packageName = corruptUpdate.packageName,
                appName = corruptUpdate.name,
                sourceName = corruptUpdate.source.name,
                technicalDetail = "CORRUPT_ARCHIVE: truncated"
            )
        )
        installLog.emitStatus(
            AppInstallStatus(
                success = false,
                id = 704,
                failureReason = InstallFailureReason.SIGNATURE_MISMATCH,
                packageName = sigUpdate.packageName,
                appName = sigUpdate.name,
                sourceName = sigUpdate.source.name,
                technicalDetail = "INSTALL_FAILED_UPDATE_INCOMPATIBLE"
            )
        )

        awaitCondition { vm.failedUpdatesFlow.value.size == 4 }
        assertEquals(4, vm.failedUpdatesFlow.value.size)

        // Trigger filtered batch retry
        vm.retryFailedBatchUpdates()

        awaitCondition { coordinator.activeTasksFlow.value.size == 2 }

        // Only the 2 retryable apps are re-enqueued
        assertEquals(
            setOf("com.example.net", "com.example.disk"),
            coordinator.activeTasksFlow.value.values.map { it.packageName }.toSet()
        )

        // Permanent errors remain visible in failedUpdatesFlow until dismissed
        assertEquals(
            setOf("com.example.corrupt", "com.example.sig"),
            vm.failedUpdatesFlow.value.keys
        )

        // If the retried network update fails again, retryCount increments to 1
        installLog.beginInstall(701)
        installLog.emitStatus(
            AppInstallStatus(
                success = false,
                id = 701,
                failureReason = InstallFailureReason.GENERIC,
                packageName = networkUpdate.packageName,
                appName = networkUpdate.name,
                sourceName = networkUpdate.source.name,
                technicalDetail = "SocketTimeoutException again"
            )
        )
        awaitCondition { vm.failedUpdatesFlow.value["com.example.net"]?.failure?.retryCount == 1 }
        assertEquals(1, vm.failedUpdatesFlow.value.getValue("com.example.net").failure.retryCount)
    }

    @Test
    fun `observeInstallEvents ignores self-update status events`() = runBlocking {
        val baseDir = tempFolder.newFolder("self_update_base")
        val cacheDir = tempFolder.newFolder("self_update_cache")
        val fakeContext = createFakeContext(baseDir, cacheDir)
        val okHttp = OkHttpClient.Builder().build()
        val gson = Gson()
        val prefs = Prefs(InMemoryPrefsBackend())
        val installLog = InstallLog()
        val snackBar = SnackBar()
        val stringer = Stringer(fakeContext)
        val downloader = Downloader(okHttp, okHttp)
        val installer = SessionInstaller(context = null, installLog = installLog, prefs = prefs).also {
            installersToClose += it
        }
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        val resolver = ApkMirrorResolver(client = okHttp, minDelayMs = 0L)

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
            workSchedulerOverride = { _, _ -> }
        ).also { coordinatorsToClose += it }
        awaitCondition { installLog.statusSubscriberCount() > 0 }
        assertTrue(installLog.statusSubscriberCount() > 0)

        val regularUpdate = sampleUpdate(801, "com.example.regular", "Regular App")
        coordinator.enqueueBatch(listOf(regularUpdate))

        // Emit a self-update failure — must NOT appear in DownloadCoordinator.failedUpdatesFlow
        installLog.emitStatus(
            AppInstallStatus(
                success = false,
                id = "com.apkup.selfupdate".hashCode(),
                failureReason = InstallFailureReason.SIGNATURE_MISMATCH,
                packageName = "com.apkup",
                appName = "ApkUp",
                technicalDetail = "INSTALL_FAILED_UPDATE_INCOMPATIBLE",
                isSelfUpdate = true
            )
        )

        // Emit a regular failure so we have a deterministic synchronization barrier
        installLog.emitStatus(
            AppInstallStatus(
                success = false,
                id = 801,
                failureReason = InstallFailureReason.STORAGE_FULL,
                packageName = regularUpdate.packageName,
                appName = regularUpdate.name,
                sourceName = regularUpdate.source.name,
                technicalDetail = "STATUS_FAILURE_STORAGE"
            )
        )
        awaitCondition { coordinator.failedUpdatesFlow.value.containsKey("com.example.regular") }
        assertEquals(setOf("com.example.regular"), coordinator.failedUpdatesFlow.value.keys)

        // Emit a self-update success with colliding id/packageName — must NOT clear regular failure
        installLog.resetAttempt(801)
        assertTrue(
            installLog.emitStatus(
                AppInstallStatus(
                    success = true,
                    id = 801,
                    packageName = regularUpdate.packageName,
                    isSelfUpdate = true
                )
            )
        )
        // Emit another regular failure to ensure the collector processed the self-update event
        val sentinelUpdate = sampleUpdate(802, "com.example.sentinel", "Sentinel App")
        coordinator.enqueueBatch(listOf(sentinelUpdate))
        installLog.emitStatus(
            AppInstallStatus(
                success = false,
                id = 802,
                failureReason = InstallFailureReason.GENERIC,
                packageName = sentinelUpdate.packageName,
                appName = sentinelUpdate.name,
                sourceName = sentinelUpdate.source.name
            )
        )
        awaitCondition { coordinator.failedUpdatesFlow.value.containsKey("com.example.sentinel") }
        assertEquals(
            setOf("com.example.regular", "com.example.sentinel"),
            coordinator.failedUpdatesFlow.value.keys
        )
    }

    @Test
    fun `observeInstallEvents protects linked repositories on PACKAGE_CONFLICT and VERSION_DOWNGRADE and marks only SIGNATURE_MISMATCH`() = runBlocking {
        val baseDir = tempFolder.newFolder("conflict_protect_base")
        val cacheDir = tempFolder.newFolder("conflict_protect_cache")
        val fakeContext = createFakeContext(baseDir, cacheDir)
        val okHttp = OkHttpClient.Builder().build()
        val gson = Gson()
        val prefs = Prefs(InMemoryPrefsBackend())
        val installLog = InstallLog()
        val snackBar = SnackBar()
        val stringer = Stringer(fakeContext)
        val downloader = Downloader(okHttp, okHttp)
        val installer = SessionInstaller(context = null, installLog = installLog, prefs = prefs).also {
            installersToClose += it
        }
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        val resolver = ApkMirrorResolver(client = okHttp, minDelayMs = 0L)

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
            workSchedulerOverride = { _, _ -> }
        ).also { coordinatorsToClose += it }
        awaitCondition { installLog.statusSubscriberCount() > 0 }

        val conflictUpdate = AppUpdate(
            id = 901,
            name = "ConflictApp",
            packageName = "com.example.conflict",
            version = "2.0.0",
            oldVersion = "1.0.0",
            versionCode = 200L,
            oldVersionCode = 100L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example-org/conflict-app/releases/download/v2.0.0/app.apk")
        )
        val downgradeUpdate = AppUpdate(
            id = 902,
            name = "DowngradeApp",
            packageName = "com.example.downgrade",
            version = "1.0.0",
            oldVersion = "2.0.0",
            versionCode = 100L,
            oldVersionCode = 200L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example-org/downgrade-app/releases/download/v1.0.0/app.apk")
        )
        val sigUpdate = AppUpdate(
            id = 903,
            name = "SigApp",
            packageName = "com.example.sigmismatch",
            version = "2.0.0",
            oldVersion = "1.0.0",
            versionCode = 200L,
            oldVersionCode = 100L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example-org/sig-app/releases/download/v2.0.0/app.apk")
        )

        val conflictBinding = mappingManager.parseRepoUrl("https://github.com/example-org/conflict-app")!!
        val downgradeBinding = mappingManager.parseRepoUrl("https://github.com/example-org/downgrade-app")!!
        val sigBinding = mappingManager.parseRepoUrl("https://github.com/example-org/sig-app")!!

        val conflictStaging = com.apkup.util.DownloadStorageManager.getStagingDir(fakeContext, 901).apply { mkdirs() }
        val downgradeStaging = com.apkup.util.DownloadStorageManager.getStagingDir(fakeContext, 902).apply { mkdirs() }
        val sigStaging = com.apkup.util.DownloadStorageManager.getStagingDir(fakeContext, 903).apply { mkdirs() }

        coordinator.enqueueBatch(listOf(conflictUpdate, downgradeUpdate, sigUpdate))

        installLog.emitStatus(
            AppInstallStatus(
                success = false,
                id = 901,
                failureReason = InstallFailureReason.PACKAGE_CONFLICT,
                packageName = conflictUpdate.packageName,
                appName = conflictUpdate.name,
                sourceName = conflictUpdate.source.name,
                technicalDetail = "INSTALL_FAILED_CONFLICTING_PROVIDER",
                conflictingPackageName = "com.other.provider"
            )
        )
        installLog.emitStatus(
            AppInstallStatus(
                success = false,
                id = 902,
                failureReason = InstallFailureReason.VERSION_DOWNGRADE,
                packageName = downgradeUpdate.packageName,
                appName = downgradeUpdate.name,
                sourceName = downgradeUpdate.source.name,
                technicalDetail = "INSTALL_FAILED_VERSION_DOWNGRADE"
            )
        )
        installLog.emitStatus(
            AppInstallStatus(
                success = false,
                id = 903,
                failureReason = InstallFailureReason.SIGNATURE_MISMATCH,
                packageName = sigUpdate.packageName,
                appName = sigUpdate.name,
                sourceName = sigUpdate.source.name,
                technicalDetail = "INSTALL_FAILED_UPDATE_INCOMPATIBLE"
            )
        )

        awaitCondition { coordinator.failedUpdatesFlow.value.size == 3 }

        val conflictFailure = coordinator.failedUpdatesFlow.value.getValue("com.example.conflict").failure
        assertEquals(InstallFailureReason.PACKAGE_CONFLICT, conflictFailure.reason)
        assertEquals("com.other.provider", conflictFailure.conflictingPackageName)
        assertFalse(conflictFailure.isPermanentSecurityError)
        assertFalse(conflictFailure.isRetryableInBatch)

        assertTrue("PACKAGE_CONFLICT must NOT enter SIGNATURE_MISMATCH cleanup branch", conflictStaging.exists())
        assertTrue("VERSION_DOWNGRADE must NOT enter SIGNATURE_MISMATCH cleanup branch", downgradeStaging.exists())
        assertFalse("SIGNATURE_MISMATCH must clean up staging directory", sigStaging.exists())
        assertFalse(
            "PACKAGE_CONFLICT must NOT mark linked repository as signature-incompatible",
            mappingManager.isSignatureIncompatible(conflictUpdate.packageName, conflictBinding, "a".repeat(64))
        )
        assertFalse(
            "VERSION_DOWNGRADE must NOT mark linked repository as signature-incompatible",
            mappingManager.isSignatureIncompatible(downgradeUpdate.packageName, downgradeBinding, "a".repeat(64))
        )
        assertTrue(prefs.readIncompatibleRepoSignaturesSafe().isEmpty())
    }

    @Test
    fun `compatibility check does not lock UNREADABLE_ARCHIVE, emits INTEGRITY_INVALID_ARCHIVE, locks permanent incompatibilities, and clears stale lock on success`() = runBlocking {
        val baseDir = tempFolder.newFolder("compat_sep_base")
        val cacheDir = tempFolder.newFolder("compat_sep_cache")
        val fakeContext = createFakeContext(baseDir, cacheDir)

        val validZipBytes = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write("manifest".toByteArray())
                zos.closeEntry()
            }
        }.toByteArray()

        val httpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(validZipBytes.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                    .build()
            }
            .build()

        val prefs = Prefs(InMemoryPrefsBackend())
        val installLog = InstallLog()
        val installer = SessionInstaller(
            context = null,
            installLog = installLog,
            prefs = prefs,
            packageInstallerFallbackOverride = { id, _, _ ->
                installLog.emitStatus(AppInstallStatus(success = true, id = id, snack = false))
                true
            }
        ).also { installersToClose += it }
        var nextCompatResult = com.apkup.util.ApkCompatibilityResult(
            isCompatible = false,
            failureReason = com.apkup.util.ApkCompatibilityResult.FailureReason.UNREADABLE_ARCHIVE
        )

        val coordinator = DownloadCoordinator(
            context = fakeContext,
            downloader = Downloader(httpClient, httpClient),
            installer = installer,
            installLog = installLog,
            snackBar = SnackBar(),
            stringer = Stringer(fakeContext),
            prefs = prefs,
            apkMirrorResolver = ApkMirrorResolver(client = httpClient, minDelayMs = 0L),
            repoMappingManager = RepoMappingManager(context = null, prefs = prefs, gson = Gson()),
            notificationManager = DownloadNotificationManager(fakeContext),
            workSchedulerOverride = { _, _ -> },
            isNetworkAvailableOverride = { true },
            compatibilityCheckerOverride = { nextCompatResult }
        ).also { coordinatorsToClose += it }

        // 1. UNREADABLE_ARCHIVE emits INTEGRITY_INVALID_ARCHIVE and does NOT lock version
        val unreadableUpdate = sampleUpdate(1001, "com.example.unreadable", "Unreadable App")
        coordinator.executeDownloadAndInstall(unreadableUpdate)

        val unreadableTracked = coordinator.failedUpdatesFlow.value["com.example.unreadable"]
        assertNotNull(unreadableTracked)
        assertEquals(InstallFailureReason.INTEGRITY_INVALID_ARCHIVE, unreadableTracked!!.failure.reason)
        assertFalse(
            "UNREADABLE_ARCHIVE must NOT permanently mark version incompatible",
            prefs.isVersionMarkedIncompatible(unreadableUpdate.packageName, unreadableUpdate.versionCode)
        )

        // 2. MIN_SDK_TOO_HIGH emits COMPATIBILITY_ERROR and permanently marks version incompatible
        nextCompatResult = com.apkup.util.ApkCompatibilityResult(
            isCompatible = false,
            failureReason = com.apkup.util.ApkCompatibilityResult.FailureReason.MIN_SDK_TOO_HIGH,
            requiredMinSdk = 36
        )
        val minSdkUpdate = sampleUpdate(1002, "com.example.minsdk", "MinSdk App")
        coordinator.executeDownloadAndInstall(minSdkUpdate)

        val minSdkTracked = coordinator.failedUpdatesFlow.value["com.example.minsdk"]
        assertNotNull(minSdkTracked)
        assertEquals(InstallFailureReason.COMPATIBILITY_ERROR, minSdkTracked!!.failure.reason)
        assertTrue(
            "MIN_SDK_TOO_HIGH must permanently mark version incompatible",
            prefs.isVersionMarkedIncompatible(minSdkUpdate.packageName, minSdkUpdate.versionCode)
        )

        // 3. NO_MATCHING_ABI emits COMPATIBILITY_ERROR and permanently marks version incompatible
        nextCompatResult = com.apkup.util.ApkCompatibilityResult(
            isCompatible = false,
            failureReason = com.apkup.util.ApkCompatibilityResult.FailureReason.NO_MATCHING_ABI,
            apkAbis = setOf("x86_64")
        )
        val abiUpdate = sampleUpdate(1003, "com.example.abi", "Abi App")
        coordinator.executeDownloadAndInstall(abiUpdate)

        val abiTracked = coordinator.failedUpdatesFlow.value["com.example.abi"]
        assertNotNull(abiTracked)
        assertEquals(InstallFailureReason.COMPATIBILITY_ERROR, abiTracked!!.failure.reason)
        assertTrue(
            "NO_MATCHING_ABI must permanently mark version incompatible",
            prefs.isVersionMarkedIncompatible(abiUpdate.packageName, abiUpdate.versionCode)
        )

        // 4. Compatible manual attempt self-heals a previously stored stale lock
        val healedUpdate = sampleUpdate(1004, "com.example.healed", "Healed App")
        prefs.markVersionIncompatible(healedUpdate.packageName, healedUpdate.versionCode)
        assertTrue(prefs.isVersionMarkedIncompatible(healedUpdate.packageName, healedUpdate.versionCode))

        nextCompatResult = com.apkup.util.ApkCompatibilityResult(isCompatible = true)
        coordinator.executeDownloadAndInstall(healedUpdate)

        assertFalse(
            "Passing compatibility check must clear stale incompatible version lock",
            prefs.isVersionMarkedIncompatible(healedUpdate.packageName, healedUpdate.versionCode)
        )
    }

    @Test
    fun `closing DownloadCoordinator leaves subsequent runTest free of UncaughtExceptionsBeforeTest`() = runTest {
        val baseDir = tempFolder.newFolder("leak_check_base")
        val cacheDir = tempFolder.newFolder("leak_check_cache")
        val fakeContext = createFakeContext(baseDir, cacheDir)
        val okHttp = OkHttpClient.Builder().build()
        val prefs = Prefs(InMemoryPrefsBackend())
        val installLog = InstallLog()
        val installer = SessionInstaller(context = null, installLog = installLog, prefs = prefs)
        val coordinator = DownloadCoordinator(
            context = fakeContext,
            downloader = Downloader(okHttp, okHttp),
            installer = installer,
            installLog = installLog,
            snackBar = SnackBar(),
            stringer = Stringer(fakeContext),
            prefs = prefs,
            apkMirrorResolver = ApkMirrorResolver(client = okHttp, minDelayMs = 0L),
            repoMappingManager = RepoMappingManager(context = null, prefs = prefs, gson = Gson()),
            notificationManager = DownloadNotificationManager(fakeContext),
            workSchedulerOverride = { _, _ -> }
        )
        installLog.emitStatus(
            AppInstallStatus(
                success = false,
                id = 1234,
                failureReason = InstallFailureReason.GENERIC,
                packageName = "com.example.leakcheck",
                appName = "LeakCheck",
                sourceName = GitHubSource.name
            )
        )
        coordinator.close()
        installer.close()
        assertTrue(true)
    }
}
