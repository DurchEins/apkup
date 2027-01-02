package com.apkup

import android.content.ContextWrapper
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.starred.DiscoveryEvidenceTier
import com.apkup.data.starred.StarredForge
import com.apkup.data.starred.StarredImportCandidate
import com.apkup.data.starred.StarredMatchKind
import com.apkup.data.starred.StarredRepoItem
import com.apkup.data.starred.StarredReposManager
import com.apkup.ui.component.runNonRootRollbackWithPreflight
import com.apkup.util.Downloader
import com.apkup.util.RollbackBackupManager
import com.apkup.util.RollbackBackupMeta
import com.apkup.util.RollbackInstallResult
import com.apkup.worker.DownloadCancelReceiver
import com.apkup.worker.PendingBroadcastHandle
import com.google.gson.Gson
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class Wave5MainThreadIoAndProbingTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun fakeContext(filesDir: File): ContextWrapper =
        object : ContextWrapper(null) {
            override fun getFilesDir(): File = filesDir
        }

    private fun buildStubReleaseClient(): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val body = """{"tag_name":"1.0.0","assets":[{"name":"app-release.apk"}]}"""
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

    private fun writeSyntheticIndexV2(cacheDir: File, targetEntries: List<Pair<String, String>>, paddingEntries: Int = 6000): File {
        val izzyDir = File(cacheDir, "izzyondroid").apply { mkdirs() }
        val indexFile = File(izzyDir, "index-v2.json")
        indexFile.bufferedWriter(Charsets.UTF_8).use { writer ->
            writer.write("{\"packages\":{")
            var first = true
            fun writePkg(pkg: String, sourceCode: String) {
                if (!first) writer.write(",")
                first = false
                writer.write("\"$pkg\":{\"metadata\":{\"sourceCode\":\"$sourceCode\",\"summary\":\"Synthetic benchmark metadata payload for $pkg\"}}")
            }
            targetEntries.forEach { (pkg, url) -> writePkg(pkg, url) }
            for (i in 0 until paddingEntries) {
                writePkg("org.synthetic.pad$i", "https://github.com/pad-org-$i/pad-repo-$i")
            }
            writer.write("}}")
        }
        return indexFile
    }

    @Test
    fun `probeCandidatesBatch builds F-Droid index once on Dispatchers IO and preserves hit-miss parity`() = runBlocking {
        val cacheDir = tempFolder.newFolder("fdroid_batch_cache")
        val targetMappings = listOf(
            "com.example.hit0" to "https://github.com/AlphaOrg/HitZero.git",
            "com.example.hit1" to "https://github.com/BetaOrg/HitOne",
            "com.example.hit2" to "https://github.com/GammaOrg/HitTwo",
            "com.example.hit3" to "https://github.com/DeltaOrg/HitThree",
            "com.example.hit3.alt" to "https://github.com/DeltaOrg/HitThree"
        )
        val indexFile = writeSyntheticIndexV2(cacheDir, targetMappings, paddingEntries = 8000)
        assertTrue("Synthetic index-v2.json should be > 1 MB", indexFile.length() > 1_000_000L)

        val candidates = (0 until 25).map { idx ->
            val slug = when (idx) {
                0 -> "AlphaOrg/HitZero"
                1 -> "BetaOrg/HitOne"
                2 -> "GammaOrg/HitTwo"
                3 -> "DeltaOrg/HitThree"
                else -> "MissOrg/MissRepo$idx"
            }
            StarredImportCandidate(
                item = StarredRepoItem(
                    forge = StarredForge.GITHUB,
                    fullSlug = slug,
                    name = slug.substringAfter('/')
                ),
                binding = RepoBinding(type = "github", repo = slug),
                matchedPackageName = null,
                matchKind = StarredMatchKind.UNMAPPED_ANDROID_HINT
            )
        }

        val fakeMainExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "fake-main-thread") }
        val fakeMainDispatcher = fakeMainExecutor.asCoroutineDispatcher()
        val indexBuildCount = AtomicInteger(0)
        val indexBuildThreadName = AtomicReference<String>("")

        try {
            val results = withContext(fakeMainDispatcher) {
                StarredReposManager.probeCandidatesBatchInternal(
                    okHttpClient = buildStubReleaseClient(),
                    forge = StarredForge.GITHUB,
                    candidates = candidates,
                    fdroidCacheDir = cacheDir,
                    maxCount = 25,
                    indexBuilder = { dir ->
                        indexBuildCount.incrementAndGet()
                        indexBuildThreadName.set(Thread.currentThread().name)
                        StarredReposManager.buildFDroidRepoToPackageIndex(dir)
                    }
                )
            }

            assertEquals("F-Droid index must be built exactly once per batch", 1, indexBuildCount.get())
            assertFalse(
                "F-Droid index build must run on Dispatchers.IO, not caller dispatcher",
                indexBuildThreadName.get().startsWith("fake-main-thread")
            )
            assertEquals(25, results.size)

            for (candidate in candidates) {
                val slug = candidate.item.fullSlug
                val batchResult = results.getValue(slug)
                val singleLookup = StarredReposManager.lookupPackageIdInFDroidCache(
                    forge = StarredForge.GITHUB,
                    fullSlug = slug,
                    fdroidCacheDir = cacheDir
                )
                assertEquals("Exact package ID parity for $slug", singleLookup, batchResult.detectedPackageId)
                if (singleLookup != null) {
                    assertEquals(DiscoveryEvidenceTier.FDROID_INDEX_CACHE, batchResult.evidenceTier)
                } else {
                    assertNull(batchResult.evidenceTier)
                }
            }
        } finally {
            fakeMainDispatcher.close()
            fakeMainExecutor.shutdownNow()
        }
    }

    @Test
    fun `probeCandidatesBatch skips F-Droid index scan when all candidates are already mapped`() = runBlocking {
        val cacheDir = tempFolder.newFolder("fdroid_mapped_only")
        writeSyntheticIndexV2(cacheDir, listOf("com.example.hit" to "https://github.com/Org/Repo"), paddingEntries = 100)

        val candidates = (0 until 5).map { idx ->
            StarredImportCandidate(
                item = StarredRepoItem(
                    forge = StarredForge.GITHUB,
                    fullSlug = "Org/Repo$idx",
                    name = "Repo$idx"
                ),
                binding = RepoBinding(type = "github", repo = "Org/Repo$idx"),
                matchedPackageName = "com.already.mapped$idx",
                matchKind = StarredMatchKind.MATCHED_INSTALLED
            )
        }

        val indexBuildCount = AtomicInteger(0)
        val results = StarredReposManager.probeCandidatesBatchInternal(
            okHttpClient = buildStubReleaseClient(),
            forge = StarredForge.GITHUB,
            candidates = candidates,
            fdroidCacheDir = cacheDir,
            indexBuilder = { dir ->
                indexBuildCount.incrementAndGet()
                StarredReposManager.buildFDroidRepoToPackageIndex(dir)
            }
        )

        assertEquals(5, results.size)
        assertEquals("No F-Droid disk scan should run when all targets are already mapped", 0, indexBuildCount.get())
    }

    @Test
    fun `buildFDroidRepoKey normalizes slashes case and git suffix consistently across forges`() {
        assertEquals(
            "github.com/swordfish90/lemuroid",
            StarredReposManager.buildFDroidRepoKey(StarredForge.GITHUB, "/Swordfish90/Lemuroid.git/")
        )
        assertEquals(
            "gitlab.com/group/sub/project",
            StarredReposManager.buildFDroidRepoKey(StarredForge.GITLAB, "Group/Sub/Project.GIT")
        )
        assertEquals(
            "codeberg.org/owner/app",
            StarredReposManager.buildFDroidRepoKey(StarredForge.CODEBERG, "Owner/App")
        )
        assertNull(StarredReposManager.buildFDroidRepoKey(StarredForge.GITHUB, "   /  "))
    }

    @Test
    fun `Downloader fast metadata check validates metadata without SHA-256 while full check catches tampered bytes`() = runBlocking {
        val cacheDir = tempFolder.newFolder("downloader_cache")
        val staging = File(cacheDir, "download_staging_77").apply { mkdirs() }
        val baseApk = File(staging, "base.apk").apply { writeText("A".repeat(64)) }
        val splitApk = File(staging, "split_arm64.apk").apply { writeText("S".repeat(32)) }

        val downloader = Downloader(OkHttpClient(), OkHttpClient())
        downloader.markStagingReady(staging, versionCode = 42L)

        assertTrue(downloader.hasReadyCachedApkMetadata(cacheDir, 77, 42L))
        assertTrue(downloader.hasReadyCachedApk(cacheDir, 77, 42L))
        assertFalse(downloader.hasReadyCachedApkMetadata(cacheDir, 77, 99L))
        assertTrue("Fast metadata check must remain read-only on versionCode mismatch", staging.exists())

        // Mutate byte length -> metadata check fails without deleting
        splitApk.writeText("S".repeat(40))
        assertFalse(downloader.hasReadyCachedApkMetadata(cacheDir, 77, 42L))
        assertTrue(staging.exists())

        // Restore valid manifest, then tamper same byte length -> fast metadata passes, full SHA-256 rejects & purges
        splitApk.writeText("S".repeat(32))
        downloader.markStagingReady(staging, versionCode = 42L)
        baseApk.writeText("B".repeat(64))
        assertTrue(
            "Metadata-only readiness check should avoid hashing unchanged file lengths",
            downloader.hasReadyCachedApkMetadata(cacheDir, 77, 42L)
        )
        assertFalse(
            "Full readiness check must reject same-length tampered APK via SHA-256",
            downloader.hasReadyCachedApk(cacheDir, 77, 42L)
        )
        assertNull(downloader.getReadyStagingFiles(cacheDir, 77, 42L))
        assertFalse("Tampered staging dir must be purged by full verification", staging.exists())
    }

    @Test
    fun `Downloader IO suspend helpers offload orphan cleanup and verification off caller thread`() = runBlocking {
        val cacheDir = tempFolder.newFolder("downloader_io_cache")
        val orphanDir = File(cacheDir, "download_staging_999").apply { mkdirs() }
        File(orphanDir, "partial.apk").writeBytes(ByteArray(32))

        val fakeMainExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "fake-main-dl") }
        val fakeMainDispatcher = fakeMainExecutor.asCoroutineDispatcher()
        try {
            withContext(fakeMainDispatcher) {
                downloaderCleanupAndCheck(cacheDir, orphanDir)
            }
            assertFalse(orphanDir.exists())
        } finally {
            fakeMainDispatcher.close()
            fakeMainExecutor.shutdownNow()
        }
    }

    private suspend fun downloaderCleanupAndCheck(cacheDir: File, orphanDir: File) {
        val downloader = Downloader(OkHttpClient(), OkHttpClient())
        assertTrue(orphanDir.exists())
        downloader.cleanupOrphanStagingFilesOnIo(cacheDir)
        assertFalse(orphanDir.exists())
        assertFalse(downloader.hasReadyCachedApkMetadataOnIo(cacheDir, 999, 1L))
    }

    @Test
    fun `RollbackBackupManager async helpers load backup map off caller thread`() = runBlocking {
        val filesDir = tempFolder.newFolder("rollback_files")
        val ioExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "rollback-io-worker") }
        val mainExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "fake-main-rb") }
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()
        val mainDispatcher = mainExecutor.asCoroutineDispatcher()
        try {
            val manager = RollbackBackupManager(fakeContext(filesDir), ioDispatcher = ioDispatcher)
            val pkgDir = File(manager.rootDir, "com.example.app").apply { mkdirs() }
            File(pkgDir, "base.apk").writeBytes(ByteArray(128) { 7 })
            File(pkgDir, "meta.json").writeText(
                Gson().toJson(
                    RollbackBackupMeta(
                        packageName = "com.example.app",
                        appName = "Example App",
                        versionName = "1.2.3",
                        versionCode = 123L,
                        backedUpAtMillis = 1_700_000_000_000L,
                        totalSizeBytes = 128L,
                        partCount = 1
                    )
                ),
                Charsets.UTF_8
            )

            val map = withContext(mainDispatcher) {
                manager.listAllBackupsByPackage()
            }
            assertEquals(1, map.size)
            assertEquals("1.2.3", map["com.example.app"]?.versionName)

            val meta = withContext(mainDispatcher) { manager.getBackupMetaAsync("com.example.app") }
            assertNotNull(meta)
            val target = withContext(mainDispatcher) { manager.getBackupTargetFileOrDirAsync("com.example.app") }
            assertEquals("base.apk", target?.name)
            assertNull(withContext(mainDispatcher) { manager.getBackupMetaAsync("../escape") })
        } finally {
            ioDispatcher.close()
            mainDispatcher.close()
            ioExecutor.shutdownNow()
            mainExecutor.shutdownNow()
        }
    }

    @Test
    fun `DownloadCancelReceiver uses goAsync, runs on IO without blocking caller, and finishes in finally even on throw`() {
        val ioExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "cancel-io-worker") }
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()
        try {
            // Case 1: normal async cancel returns immediately before work finishes
            val workStarted = CountDownLatch(1)
            val allowFinish = CountDownLatch(1)
            val finished = CountDownLatch(1)
            val finishCount = AtomicInteger(0)
            val workerThreadName = AtomicReference<String>("")

            val receiver = DownloadCancelReceiver().apply {
                this.ioDispatcher = ioDispatcher
                this.goAsyncFactory = {
                    object : PendingBroadcastHandle {
                        override fun finish() {
                            finishCount.incrementAndGet()
                            finished.countDown()
                        }
                    }
                }
                this.cancelExecutor = { action, updateId ->
                    assertEquals(DownloadCancelReceiver.ACTION_CANCEL_DOWNLOAD, action)
                    assertEquals(42, updateId)
                    workerThreadName.set(Thread.currentThread().name)
                    workStarted.countDown()
                    allowFinish.await(2, TimeUnit.SECONDS)
                }
            }

            val callerThread = Thread.currentThread().name.substringBefore(" @coroutine")
            val job = receiver.handleCancelAction(DownloadCancelReceiver.ACTION_CANCEL_DOWNLOAD, 42)
            assertNotNull(job)
            assertEquals("PendingResult.finish must not fire before cancel work completes", 0, finishCount.get())
            assertTrue("Cancel work must start on IO dispatcher", workStarted.await(2, TimeUnit.SECONDS))
            assertTrue(
                "Expected cancel-io-worker thread, got '${workerThreadName.get()}'",
                workerThreadName.get().startsWith("cancel-io-worker")
            )
            assertFalse(workerThreadName.get().startsWith(callerThread))

            allowFinish.countDown()
            assertTrue("PendingResult.finish must be called after completion", finished.await(2, TimeUnit.SECONDS))
            assertEquals(1, finishCount.get())

            // Case 2: exception in cancelExecutor still calls PendingResult.finish() in finally
            // Swallow expected test exception in isolated scope handler so it does not leak to JVM defaultUncaughtExceptionHandler
            val isolatedThrowScope = kotlinx.coroutines.CoroutineScope(
                kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.CoroutineExceptionHandler { _, _ -> }
            )
            val throwingFinished = CountDownLatch(1)
            val throwingFinishCount = AtomicInteger(0)
            val throwingReceiver = DownloadCancelReceiver().apply {
                this.ioDispatcher = ioDispatcher
                this.ioScopeOverride = isolatedThrowScope
                this.goAsyncFactory = {
                    object : PendingBroadcastHandle {
                        override fun finish() {
                            throwingFinishCount.incrementAndGet()
                            throwingFinished.countDown()
                        }
                    }
                }
                this.cancelExecutor = { _, _ ->
                    throw IllegalStateException("Simulated cancel failure")
                }
            }
            throwingReceiver.handleCancelAction(DownloadCancelReceiver.ACTION_CANCEL_ALL)
            assertTrue("PendingResult.finish must execute even on failure", throwingFinished.await(2, TimeUnit.SECONDS))
            assertEquals(1, throwingFinishCount.get())

            // Case 3: unrelated action or missing EXTRA_UPDATE_ID skips goAsync
            val skippedGoAsyncCount = AtomicInteger(0)
            val skippedReceiver = DownloadCancelReceiver().apply {
                this.ioDispatcher = ioDispatcher
                this.goAsyncFactory = {
                    skippedGoAsyncCount.incrementAndGet()
                    null
                }
            }
            assertNull(skippedReceiver.handleCancelAction("com.example.UNRELATED", -1))
            assertNull(skippedReceiver.handleCancelAction(DownloadCancelReceiver.ACTION_CANCEL_DOWNLOAD, -1))
            assertEquals(0, skippedGoAsyncCount.get())
        } finally {
            ioDispatcher.close()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun `runNonRootRollbackWithPreflight triggers install permission prompt instead of rollback_failed_generic when missing permission`() = runBlocking {
        var promptTriggered = false
        var targetResolved = false
        var rollbackExecuted = false
        var failureReported = false

        runNonRootRollbackWithPreflight(
            canProceedWithInstall = { false },
            onMissingInstallPermission = { promptTriggered = true },
            resolveBackupTarget = {
                targetResolved = true
                File("unused.apk")
            },
            executeRollback = {
                rollbackExecuted = true
                RollbackInstallResult(success = false, usedRoot = false)
            },
            onSuccess = {},
            onFailure = { failureReported = true }
        )

        assertTrue("Missing install permission must open InstallPermissionDialog", promptTriggered)
        assertFalse("Backup target should not be resolved when permission is missing", targetResolved)
        assertFalse("executeRollback must not be called without permission", rollbackExecuted)
        assertFalse("Generic rollback error must not be shown when permission is missing", failureReported)
    }

    @Test
    fun `runNonRootRollbackWithPreflight executes rollback and surfaces result when permission is granted`() = runBlocking {
        var promptTriggered = false
        var succeeded = false
        val apkFile = tempFolder.newFile("rollback.apk")

        runNonRootRollbackWithPreflight(
            canProceedWithInstall = { true },
            onMissingInstallPermission = { promptTriggered = true },
            resolveBackupTarget = { apkFile },
            executeRollback = { target ->
                assertEquals(apkFile, target)
                RollbackInstallResult(success = true, usedRoot = false)
            },
            onSuccess = { succeeded = true },
            onFailure = { throw AssertionError("Unexpected failure: $it") }
        )

        assertFalse(promptTriggered)
        assertTrue(succeeded)
    }

    @Test
    fun `resolveRollbackRecoveryActions maps actionable rollback failure reasons and validates package names`() {
        assertEquals(
            listOf(
                com.apkup.data.ui.InstallRecoveryAction.OPEN_INSTALL_SETTINGS,
                com.apkup.data.ui.InstallRecoveryAction.OPEN_APP_INFO
            ),
            com.apkup.ui.component.resolveRollbackRecoveryActions(
                com.apkup.util.RollbackFailureReason.PERMISSION_REQUIRED,
                "com.example.app"
            )
        )
        assertEquals(
            listOf(
                com.apkup.data.ui.InstallRecoveryAction.OPEN_INSTALLER_SETTINGS,
                com.apkup.data.ui.InstallRecoveryAction.OPEN_IN_PLAY_STORE
            ),
            com.apkup.ui.component.resolveRollbackRecoveryActions(
                com.apkup.util.RollbackFailureReason.PLAY_ORIGIN_BLOCKED,
                "com.example.app"
            )
        )
        assertEquals(
            listOf(com.apkup.data.ui.InstallRecoveryAction.OPEN_INSTALLER_SETTINGS),
            com.apkup.ui.component.resolveRollbackRecoveryActions(
                com.apkup.util.RollbackFailureReason.PLAY_ORIGIN_BLOCKED,
                "not valid pkg"
            )
        )
        assertEquals(
            listOf(com.apkup.data.ui.InstallRecoveryAction.OPEN_INSTALLER_SETTINGS),
            com.apkup.ui.component.resolveRollbackRecoveryActions(
                com.apkup.util.RollbackFailureReason.LOW_TARGET_SDK_BLOCKED,
                "com.example.app"
            )
        )
        assertEquals(
            listOf(com.apkup.data.ui.InstallRecoveryAction.OPEN_STORAGE_SETTINGS),
            com.apkup.ui.component.resolveRollbackRecoveryActions(
                com.apkup.util.RollbackFailureReason.STORAGE_FULL,
                "com.example.app"
            )
        )
        assertTrue(
            com.apkup.ui.component.resolveRollbackRecoveryActions(
                com.apkup.util.RollbackFailureReason.DOWNGRADE_BLOCKED,
                "com.example.app"
            ).isEmpty()
        )
    }

    @Test
    fun `runNonRootRollbackWithPreflight forwards failure reason and technical details via onFailureWithDetails`() = runBlocking {
        val apkFile = tempFolder.newFile("rollback_fail.apk")
        var capturedReason: com.apkup.util.RollbackFailureReason? = null
        var capturedDetails: String? = null

        runNonRootRollbackWithPreflight(
            canProceedWithInstall = { true },
            onMissingInstallPermission = { throw AssertionError("Permission should be granted") },
            resolveBackupTarget = { apkFile },
            executeRollback = {
                RollbackInstallResult(
                    success = false,
                    usedRoot = false,
                    details = "Failure [INSTALL_FAILED_INSUFFICIENT_STORAGE]",
                    failureReason = com.apkup.util.RollbackFailureReason.STORAGE_FULL
                )
            },
            onSuccess = { throw AssertionError("Rollback should fail") },
            onFailureWithDetails = { reason, details ->
                capturedReason = reason
                capturedDetails = details
            }
        )

        assertEquals(com.apkup.util.RollbackFailureReason.STORAGE_FULL, capturedReason)
        assertEquals("Failure [INSTALL_FAILED_INSUFFICIENT_STORAGE]", capturedDetails)

        val formatted = com.apkup.ui.component.formatRollbackTechnicalDetails(
            packageName = "com.example.app",
            versionName = "1.2.3",
            reason = capturedReason,
            details = capturedDetails.orEmpty()
        )
        assertTrue(formatted.contains("com.example.app"))
        assertTrue(formatted.contains("1.2.3"))
        assertTrue(formatted.contains("STORAGE_FULL"))
        assertTrue(formatted.contains("INSTALL_FAILED_INSUFFICIENT_STORAGE"))
    }
}
