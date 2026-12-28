package com.apkup.repository

import android.content.Context
import android.content.ContextWrapper
import com.apkup.data.ui.ApkMirrorSource
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.CodebergSource
import com.apkup.data.ui.CustomFDroidSource
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.GitLabSource
import com.apkup.data.ui.IzzyOnDroidSource
import com.apkup.data.ui.Link
import com.apkup.data.ui.PlaySource
import com.apkup.data.ui.Source
import com.apkup.data.ui.SourcePriorityKeys
import com.apkup.data.ui.SourceUpdateResult
import com.apkup.data.ui.UpdateCheckResult
import com.apkup.data.ui.UpdatesUiState
import com.apkup.data.ui.combineSourceResults
import com.apkup.data.ui.isMeaningfulVersionUpgrade
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.service.ApkMirrorService
import com.apkup.util.Badger
import com.apkup.util.Downloader
import com.apkup.util.InstallLog
import com.apkup.util.SessionInstaller
import com.apkup.util.SnackBar
import com.apkup.util.Stringer
import com.apkup.util.play.PlayHttpClient
import com.apkup.viewmodel.UpdatesViewModel
import com.google.gson.Gson
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.Cache
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class UpdatesRepositorySnapshotFastPathTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = UnconfinedTestDispatcher()
    private val viewModelsToClear = mutableListOf<ViewModel>()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        runBlocking {
            viewModelsToClear.forEach { it.viewModelScope.coroutineContext[Job]?.cancelAndJoin() }
        }
        viewModelsToClear.clear()
        Dispatchers.resetMain()
    }

    private fun createTestRepository(prefs: Prefs): UpdatesRepository {
        val baseDir = tempFolder.newFolder("repo_base_${System.nanoTime()}")
        val fakeContext = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = baseDir
            override fun getNoBackupFilesDir(): File = baseDir
            override fun getCacheDir(): File = baseDir
        }
        val httpClient = OkHttpClient.Builder().build()
        val gson = Gson()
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
                PlayHttpClient(Cache(File(baseDir, "play_cache").apply { mkdirs() }, 1024L * 1024L)),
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

    private fun buildBenchmarkDataset(appCount: Int = 200): Pair<List<AppInstalled>, List<Triple<String, Source, List<AppUpdate>>>> {
        val installedApps = (0 until appCount).map { idx ->
            val pkg = "com.bench.app.%03d".format(idx)
            val installerPkg = when (idx % 4) {
                0 -> "com.android.vending"
                1 -> "org.fdroid.fdroid"
                2 -> "com.apkup"
                else -> "com.apkmirror.helper.prod"
            }
            AppInstalled(
                name = "Bench App %03d".format(idx),
                packageName = pkg,
                version = "1.0.$idx",
                versionCode = 100L + idx,
                signatureSha256 = "%064x".format(idx + 1),
                installerPackageName = installerPkg
            )
        }

        val sourceSpecs = listOf(
            "APKMirror" to ApkMirrorSource,
            "Google Play" to PlaySource,
            "F-Droid / IzzyOnDroid" to IzzyOnDroidSource,
            "Custom F-Droid" to CustomFDroidSource,
            "GitHub" to GitHubSource,
            "GitLab" to GitLabSource,
            "Codeberg" to CodebergSource
        )

        val perSourceUpdates = sourceSpecs.mapIndexed { sourceIdx, (sourceName, source) ->
            val candidates = installedApps.mapIndexedNotNull { appIdx, app ->
                // Realistic overlap across multiple sources so deduplication & alternatives run on ~60% of apps.
                if ((appIdx + sourceIdx) % 3 != 0) return@mapIndexedNotNull null
                val newCode = app.versionCode + 10L + (sourceIdx % 3)
                AppUpdate(
                    id = sourceIdx * 10_000 + appIdx,
                    name = app.name,
                    packageName = app.packageName,
                    version = "2.${sourceIdx}.$appIdx",
                    oldVersion = app.version,
                    versionCode = newCode,
                    oldVersionCode = app.versionCode,
                    source = source,
                    link = Link.Url("https://example.org/${source.name.lowercase()}/${app.packageName}/$newCode.apk"),
                    installOrigin = app.installOrigin
                )
            }
            Triple(sourceName, source, candidates)
        }

        return installedApps to perSourceUpdates
    }

    @Test
    fun `batch callbacks reuse cached source snapshot and bound recomputations to at most N plus 1`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val repo = createTestRepository(prefs)
        val (apps, sourceData) = buildBenchmarkDataset(appCount = 200)
        val packageBatches = apps.map { it.packageName }.chunked(25) // 8 batches per source * 7 sources = 56 callbacks

        val recomputations = AtomicInteger(0)
        val emissions = CopyOnWriteArrayList<UpdateCheckResult<AppUpdate>>()

        val sourceChecks: List<Pair<String, suspend (suspend (List<String>) -> Unit) -> SourceUpdateResult<AppUpdate>>> =
            sourceData.map { (sourceName, _, updates) ->
                sourceName to { onBatchSuccess ->
                    packageBatches.forEach { batch ->
                        onBatchSuccess(batch)
                    }
                    SourceUpdateResult(
                        updates = updates,
                        successfulRequests = packageBatches.size,
                        failedRequests = 0,
                        sourceName = sourceName
                    )
                }
            }

        repo.runSourceChecks(
            appsToCheck = apps,
            sourceChecks = sourceChecks,
            emit = { emissions.add(it) },
            onSnapshotRecomputed = { recomputations.incrementAndGet() }
        )

        // N = 7 sources, B = 56 batch callbacks -> at most N + 1 = 8 recomputations instead of 64.
        assertEquals(sourceData.size + 1, recomputations.get())
        assertTrue(emissions.isNotEmpty())
        assertFalse(emissions.last().isChecking)
        assertEquals(200, emissions.last().checkedApps)
        assertEquals(200, emissions.last().totalApps)
        assertTrue(emissions.last().updates.isNotEmpty())
    }

    @Test
    fun `redundant batch callbacks without visible progress or active source change are suppressed`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val repo = createTestRepository(prefs)
        val apps = (1..20).map { idx ->
            AppInstalled(
                name = "App $idx",
                packageName = "com.example.app$idx",
                version = "1.0",
                versionCode = 1L,
                signatureSha256 = "aa".repeat(32)
            )
        }
        val firstSourceFinishedBatches = CompletableDeferred<Unit>()
        val releaseSecondSource = CompletableDeferred<Unit>()
        val emissions = CopyOnWriteArrayList<UpdateCheckResult<AppUpdate>>()

        val sourceChecks: List<Pair<String, suspend (suspend (List<String>) -> Unit) -> SourceUpdateResult<AppUpdate>>> = listOf(
            "APKMirror" to { onBatchSuccess ->
                // Source 1 completes 4 batches while Source 2 has 0 batches -> visibleCheckedApps stays 0
                // and activeSourceName stays "APKMirror" (already emitted initially).
                apps.map { it.packageName }.chunked(5).forEach { batch ->
                    onBatchSuccess(batch)
                }
                firstSourceFinishedBatches.complete(Unit)
                releaseSecondSource.await()
                SourceUpdateResult(emptyList(), successfulRequests = 4, failedRequests = 0, sourceName = "APKMirror")
            },
            "Google Play" to { onBatchSuccess ->
                firstSourceFinishedBatches.await()
                // Before Source 2 reports anything, only the initial emission should exist.
                assertEquals(1, emissions.size)
                // Now Source 2 reports first 5 apps -> activeSourceName changes to "Google Play" and visibleCheckedApps becomes 5.
                onBatchSuccess(apps.take(5).map { it.packageName })
                // Repeating the exact same batch must not emit a duplicate progress event.
                onBatchSuccess(apps.take(5).map { it.packageName })
                val countAfterDuplicate = emissions.size
                assertEquals(2, countAfterDuplicate)
                releaseSecondSource.complete(Unit)
                SourceUpdateResult(emptyList(), successfulRequests = 2, failedRequests = 0, sourceName = "Google Play")
            }
        )

        repo.runSourceChecks(
            appsToCheck = apps,
            sourceChecks = sourceChecks,
            emit = { emissions.add(it) }
        )

        // Initial (1) + Source 2 first batch (1) + 2 source completions (2) = 4 total emissions.
        assertEquals(4, emissions.size)
    }

    @Test
    fun `delayed batch callback after source completion never overwrites newer updates list`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val repo = createTestRepository(prefs)
        val apps = listOf(
            AppInstalled(name = "Alpha", packageName = "com.example.alpha", version = "1.0", versionCode = 1L),
            AppInstalled(name = "Beta", packageName = "com.example.beta", version = "1.0", versionCode = 1L)
        )
        val alphaUpdate = AppUpdate(
            id = 101,
            name = "Alpha",
            packageName = "com.example.alpha",
            version = "2.0",
            oldVersion = "1.0",
            versionCode = 2L,
            oldVersionCode = 1L,
            source = PlaySource,
            link = Link.Url("https://example.org/alpha.apk")
        )
        val sourceAEmitted = CompletableDeferred<Unit>()
        val emissions = CopyOnWriteArrayList<UpdateCheckResult<AppUpdate>>()

        val sourceChecks: List<Pair<String, suspend (suspend (List<String>) -> Unit) -> SourceUpdateResult<AppUpdate>>> = listOf(
            "Google Play" to { onBatchSuccess ->
                onBatchSuccess(listOf("com.example.alpha"))
                SourceUpdateResult(
                    updates = listOf(alphaUpdate),
                    successfulRequests = 1,
                    failedRequests = 0,
                    sourceName = "Google Play"
                )
            },
            "GitHub" to { onBatchSuccess ->
                // Wait until Google Play's completed snapshot with alphaUpdate has been emitted.
                sourceAEmitted.await()
                // Fire a delayed batch callback from GitHub.
                onBatchSuccess(listOf("com.example.alpha"))
                onBatchSuccess(listOf("com.example.beta"))
                SourceUpdateResult(
                    updates = emptyList(),
                    successfulRequests = 2,
                    failedRequests = 0,
                    sourceName = "GitHub"
                )
            }
        )

        repo.runSourceChecks(
            appsToCheck = apps,
            sourceChecks = sourceChecks,
            emit = { emission ->
                emissions.add(emission)
                if (emission.updates.any { it.packageName == "com.example.alpha" }) {
                    sourceAEmitted.complete(Unit)
                }
            }
        )

        val firstAlphaIdx = emissions.indexOfFirst { it.updates.any { u -> u.packageName == "com.example.alpha" } }
        assertTrue("Expected Google Play snapshot with alphaUpdate to be emitted", firstAlphaIdx >= 0)

        val alphaSnapshotUpdatesRef = emissions[firstAlphaIdx].updates
        val emissionsAfterAlpha = emissions.subList(firstAlphaIdx + 1, emissions.size)
        assertTrue("Expected at least one progress emission plus final emission after Source A", emissionsAfterAlpha.size >= 2)

        // No emission after Source A completed may ever drop alphaUpdate.
        emissionsAfterAlpha.forEach { later ->
            assertTrue(
                "Delayed batch callback must not reset updates list",
                later.updates.any { it.packageName == "com.example.alpha" }
            )
        }
        // Pure progress emissions after Source A (while still checking) must reuse the exact updates reference.
        val progressAfterAlpha = emissionsAfterAlpha.filter { it.isChecking }
        assertTrue(progressAfterAlpha.isNotEmpty())
        progressAfterAlpha.forEach { progressEmission ->
            assertSame(alphaSnapshotUpdatesRef, progressEmission.updates)
        }
    }

    @Test
    fun `UpdatesViewModel setSuccess takes progress fast-path and skips heavy filtering and badge updates`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val repo = createTestRepository(prefs)
        val baseDir = tempFolder.newFolder("vm_fast_path")
        val fakeContext = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = baseDir
            override fun getNoBackupFilesDir(): File = baseDir
            override fun getCacheDir(): File = baseDir
        }
        val httpClient = OkHttpClient.Builder().build()
        val installLog = InstallLog()
        val badger = Badger()
        val vm = UpdatesViewModel(
            updatesRepository = repo,
            installer = SessionInstaller(context = null, installLog = installLog, prefs = prefs),
            prefs = prefs,
            badger = badger,
            downloader = Downloader(httpClient, httpClient),
            snackBar = SnackBar(),
            stringer = Stringer(fakeContext),
            installLog = installLog,
            context = fakeContext
        ).also { viewModelsToClear += it }

        val sampleUpdate = AppUpdate(
            id = 42,
            name = "Sample",
            packageName = "com.example.sample",
            version = "2.0",
            oldVersion = "1.0",
            versionCode = 20L,
            oldVersionCode = 10L,
            source = PlaySource,
            link = Link.Url("https://example.org/sample.apk")
        )

        // 1. Initial emission (isChecking = true, emptyList) -> full path
        val initial = UpdateCheckResult<AppUpdate>(
            updates = emptyList(),
            successfulRequests = 0,
            failedRequests = 0,
            isChecking = true,
            checkedApps = 0,
            totalApps = 200,
            activeSourceName = "APKMirror"
        )
        vm.setSuccess(initial)
        assertEquals(1, vm.fullCheckResultProcessingCountForTest)
        assertEquals(0, vm.progressFastPathCountForTest)

        // 2. 10 pure progress emissions sharing the exact updates list & sourceErrors -> fast-path
        for (i in 1..10) {
            vm.setSuccess(
                initial.copy(
                    checkedApps = i * 10,
                    activeSourceName = if (i % 2 == 0) "Google Play" else "APKMirror"
                )
            )
        }
        assertEquals(1, vm.fullCheckResultProcessingCountForTest)
        assertEquals(10, vm.progressFastPathCountForTest)
        val midState = vm.state().value as UpdatesUiState.Success
        assertEquals(100, midState.checkedApps)
        assertEquals(200, midState.totalApps)
        assertEquals("Google Play", midState.activeSourceName)
        assertTrue(midState.isChecking)

        // 3. Source completes with a new updates list reference -> full path
        val sourceCompleted = UpdateCheckResult(
            updates = listOf(sampleUpdate),
            successfulRequests = 8,
            failedRequests = 0,
            isChecking = true,
            checkedApps = 120,
            totalApps = 200,
            activeSourceName = "GitHub"
        )
        vm.setSuccess(sourceCompleted)
        assertEquals(2, vm.fullCheckResultProcessingCountForTest)
        assertEquals(10, vm.progressFastPathCountForTest)
        assertEquals("1", badger.flow().value[com.apkup.data.ui.Screen.Updates.route])

        // 4. 5 more pure progress emissions sharing sourceCompleted.updates reference -> fast-path
        for (i in 1..5) {
            vm.setSuccess(sourceCompleted.copy(checkedApps = 120 + i * 10, activeSourceName = "GitLab"))
        }
        assertEquals(2, vm.fullCheckResultProcessingCountForTest)
        assertEquals(15, vm.progressFastPathCountForTest)
        assertEquals(170, (vm.state().value as UpdatesUiState.Success).checkedApps)

        // 5. Source error changes even with same updates reference -> must NOT take fast-path
        val withError = sourceCompleted.copy(
            failedRequests = 1,
            sourceErrors = mapOf("Codeberg" to "timeout"),
            checkedApps = 180
        )
        vm.setSuccess(withError)
        assertEquals(3, vm.fullCheckResultProcessingCountForTest)
        assertTrue((vm.state().value as UpdatesUiState.Success).hasSourceErrors)
        assertEquals(mapOf("Codeberg" to "timeout"), (vm.state().value as UpdatesUiState.Success).sourceErrors)

        // 6. Final emission (isChecking = false) -> full path
        val finalResult = withError.copy(
            isChecking = false,
            checkedApps = 200,
            activeSourceName = null
        )
        vm.setSuccess(finalResult)
        assertEquals(4, vm.fullCheckResultProcessingCountForTest)
        assertFalse((vm.state().value as UpdatesUiState.Success).isChecking)
        assertEquals(200, (vm.state().value as UpdatesUiState.Success).checkedApps)
    }

    @Test
    fun `benchmark 200 apps across 7 sources shows clear recomputation and latency reduction with identical output`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val repo = createTestRepository(prefs)
        val (apps, sourceData) = buildBenchmarkDataset(appCount = 200)
        val packageBatches = apps.map { it.packageName }.chunked(25) // 8 batches per source * 7 sources = 56 callbacks

        // Baseline: replicates the pre-optimization behavior where every batch callback and source
        // completion recomputed filtering, combineSourceResults, shortHashesByPackage, and enrichWithSourceAlternatives.
        fun runBaselineScan(): Pair<UpdateCheckResult<AppUpdate>, Int> {
            val sourceResults = mutableListOf<SourceUpdateResult<AppUpdate>>()
            val pinnedSources = prefs.readPinnedAppSourcesSafe()
            val priorityOrder = prefs.readSourcePriorityOrderSafe()
            val prioritySelector: (AppUpdate) -> Int = { candidate ->
                computeUpdateSourcePriority(candidate, null, pinnedSources, priorityOrder)
            }
            var recomputeCount = 0
            fun legacyCurrentResult(isChecking: Boolean): UpdateCheckResult<AppUpdate> {
                recomputeCount++
                val watchedByPkg = prefs.readWatchedAppsSafe().associateBy { it.packageName }
                val filteredResults = sourceResults.map { sr ->
                    sr.copy(
                        updates = sr.updates.filter { candidate ->
                            if (!candidate.isMeaningfulVersionUpgrade()) return@filter false
                            if (!prefs.isPreReleaseCandidateAllowed(candidate.packageName, candidate.version)) return@filter false
                            if (candidate.oldVersionCode < 0L) {
                                val watchedEntry = watchedByPkg[candidate.packageName]
                                if (watchedEntry != null && !watchedEntry.isCandidateUnseen(candidate.version, candidate.versionCode)) {
                                    return@filter false
                                }
                            }
                            true
                        }
                    )
                }
                val combined = combineSourceResults(
                    filteredResults,
                    packageName = AppUpdate::packageName,
                    versionCode = AppUpdate::versionCode,
                    sourcePriority = prioritySelector
                )
                val shortHashesByPackage = apps.associate { it.packageName to it.shortSha256 }
                val enrichedUpdates = enrichWithSourceAlternatives(
                    primaryUpdates = combined.updates,
                    allCandidates = filteredResults.flatMap { it.updates },
                    sourcePriority = prioritySelector
                ).map { update ->
                    val shortHash = shortHashesByPackage[update.packageName].orEmpty()
                    if (shortHash.isNotEmpty() && update.installedShortSha256.isEmpty()) {
                        update.copy(installedShortSha256 = shortHash)
                    } else {
                        update
                    }
                }
                return combined.copy(updates = enrichedUpdates, isChecking = isChecking)
            }

            // Initial emission
            var latest = legacyCurrentResult(isChecking = true)
            // Simulate sources completing while batches arrive across all 7 sources
            sourceData.forEachIndexed { idx, (sourceName, _, updates) ->
                packageBatches.forEach { _ ->
                    latest = legacyCurrentResult(isChecking = true)
                }
                sourceResults += SourceUpdateResult(
                    updates = updates,
                    successfulRequests = packageBatches.size,
                    failedRequests = 0,
                    sourceName = sourceName
                )
                latest = legacyCurrentResult(isChecking = idx < sourceData.lastIndex)
            }
            return latest to recomputeCount
        }

        suspend fun runOptimizedScan(): Pair<UpdateCheckResult<AppUpdate>, Int> {
            val recomputeCount = AtomicInteger(0)
            var latest: UpdateCheckResult<AppUpdate>? = null
            val sourceChecks: List<Pair<String, suspend (suspend (List<String>) -> Unit) -> SourceUpdateResult<AppUpdate>>> =
                sourceData.map { (sourceName, _, updates) ->
                    sourceName to { onBatchSuccess ->
                        packageBatches.forEach { batch ->
                            onBatchSuccess(batch)
                        }
                        SourceUpdateResult(
                            updates = updates,
                            successfulRequests = packageBatches.size,
                            failedRequests = 0,
                            sourceName = sourceName
                        )
                    }
                }
            repo.runSourceChecks(
                appsToCheck = apps,
                sourceChecks = sourceChecks,
                emit = { latest = it },
                onSnapshotRecomputed = { recomputeCount.incrementAndGet() }
            )
            return latest!! to recomputeCount.get()
        }

        // Warmup JIT
        repeat(3) {
            runBaselineScan()
            runOptimizedScan()
        }

        val iterations = 15
        val baselineStartNs = System.nanoTime()
        var baselineResult: UpdateCheckResult<AppUpdate>? = null
        var baselineRecomputations = 0
        repeat(iterations) {
            val (res, count) = runBaselineScan()
            baselineResult = res
            baselineRecomputations = count
        }
        val baselineTotalMs = (System.nanoTime() - baselineStartNs) / 1_000_000.0

        val optimizedStartNs = System.nanoTime()
        var optimizedResult: UpdateCheckResult<AppUpdate>? = null
        var optimizedRecomputations = 0
        repeat(iterations) {
            val (res, count) = runOptimizedScan()
            optimizedResult = res
            optimizedRecomputations = count
        }
        val optimizedTotalMs = (System.nanoTime() - optimizedStartNs) / 1_000_000.0

        println(
            "BENCHMARK (200 apps, 7 sources, 56 batches, $iterations iterations): " +
                "baseline=${"%.2f".format(baselineTotalMs)}ms ($baselineRecomputations recomputations/scan) vs " +
                "optimized=${"%.2f".format(optimizedTotalMs)}ms ($optimizedRecomputations recomputations/scan)"
        )

        // Verify identical final results (order-independent by packageName)
        val finalBaseline = requireNotNull(baselineResult)
        val finalOptimized = requireNotNull(optimizedResult)
        val expectedByPkg = finalBaseline.updates.associateBy { it.packageName }
        val actualByPkg = finalOptimized.updates.associateBy { it.packageName }
        assertEquals(expectedByPkg.keys, actualByPkg.keys)
        expectedByPkg.forEach { (pkg, expected) ->
            assertEquals("Update mismatch for $pkg", expected, actualByPkg[pkg])
        }
        assertEquals(finalBaseline.successfulRequests, finalOptimized.successfulRequests)
        assertEquals(finalBaseline.failedRequests, finalOptimized.failedRequests)
        assertEquals(finalBaseline.sourceErrors, finalOptimized.sourceErrors)

        // Verify recomputation reduction: 64 -> 8 (N + 1)
        assertEquals(64, baselineRecomputations)
        assertEquals(8, optimizedRecomputations)
        assertTrue(
            "Expected optimized scan (${"%.2f".format(optimizedTotalMs)}ms) to be faster than baseline (${"%.2f".format(baselineTotalMs)}ms)",
            optimizedTotalMs < baselineTotalMs
        )
    }

    @Test
    fun `empty filtered-out and failed sources skip snapshot recomputation and preserve updates reference`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val repo = createTestRepository(prefs)
        val apps = listOf(
            AppInstalled(name = "Alpha", packageName = "com.example.alpha", version = "1.0", versionCode = 10L),
            AppInstalled(name = "Beta", packageName = "com.example.beta", version = "1.0", versionCode = 10L)
        )
        val validAlphaUpdate = AppUpdate(
            id = 201,
            name = "Alpha",
            packageName = "com.example.alpha",
            version = "2.0",
            oldVersion = "1.0",
            versionCode = 20L,
            oldVersionCode = 10L,
            source = PlaySource,
            link = Link.Url("https://example.org/alpha-2.0.apk")
        )
        // Same version & versionCode -> filtered out by isMeaningfulVersionUpgrade()
        val nonUpgradeBetaCandidate = AppUpdate(
            id = 202,
            name = "Beta",
            packageName = "com.example.beta",
            version = "1.0",
            oldVersion = "1.0",
            versionCode = 10L,
            oldVersionCode = 10L,
            source = GitLabSource,
            link = Link.Url("https://example.org/beta-1.0.apk")
        )

        val stage1Done = CompletableDeferred<Unit>()
        val stage2Done = CompletableDeferred<Unit>()
        val stage3Done = CompletableDeferred<Unit>()
        val stage4Done = CompletableDeferred<Unit>()

        val recomputations = AtomicInteger(0)
        val emissions = CopyOnWriteArrayList<UpdateCheckResult<AppUpdate>>()

        val sourceChecks: List<Pair<String, suspend (suspend (List<String>) -> Unit) -> SourceUpdateResult<AppUpdate>>> = listOf(
            "Google Play" to {
                SourceUpdateResult(
                    updates = listOf(validAlphaUpdate),
                    successfulRequests = 2,
                    failedRequests = 0,
                    sourceName = "Google Play"
                )
            },
            "GitHub" to {
                stage1Done.await()
                SourceUpdateResult(
                    updates = emptyList(),
                    successfulRequests = 2,
                    failedRequests = 0,
                    sourceName = "GitHub"
                )
            },
            "GitLab" to {
                stage2Done.await()
                SourceUpdateResult(
                    updates = listOf(nonUpgradeBetaCandidate),
                    successfulRequests = 1,
                    failedRequests = 0,
                    sourceName = "GitLab"
                )
            },
            "Codeberg" to {
                stage3Done.await()
                SourceUpdateResult(
                    updates = emptyList(),
                    successfulRequests = 0,
                    failedRequests = 1,
                    failureSummary = "timeout",
                    sourceName = "Codeberg"
                )
            },
            "APKMirror" to {
                stage4Done.await()
                SourceUpdateResult(
                    updates = emptyList(),
                    successfulRequests = 2,
                    failedRequests = 0,
                    sourceName = "APKMirror"
                )
            }
        )

        repo.runSourceChecks(
            appsToCheck = apps,
            sourceChecks = sourceChecks,
            emit = { emission ->
                emissions.add(emission)
                when (emissions.size) {
                    2 -> stage1Done.complete(Unit) // After Google Play
                    3 -> stage2Done.complete(Unit) // After GitHub (empty)
                    4 -> stage3Done.complete(Unit) // After GitLab (all filtered out)
                    5 -> stage4Done.complete(Unit) // After Codeberg (failed)
                }
            },
            onSnapshotRecomputed = { recomputations.incrementAndGet() }
        )

        // Only initial snapshot (1) + Google Play (1) = 2 recomputations; 0 additional recomputations for empty/filtered/failed sources.
        assertEquals(2, recomputations.get())
        // Initial + 5 source completions = 6 emissions.
        assertEquals(6, emissions.size)

        val afterPlayRef = emissions[1].updates
        assertEquals(1, afterPlayRef.size)
        assertEquals("com.example.alpha", afterPlayRef.single().packageName)

        // All subsequent emissions (empty, filtered-out, failed, final empty) must preserve the exact list reference.
        for (idx in 2 until emissions.size) {
            assertSame("Expected emission $idx to reuse lastCombinedUpdates reference", afterPlayRef, emissions[idx].updates)
        }

        // Verify sourceErrors and counters propagated accurately.
        assertEquals(emptyMap<String, String>(), emissions[2].sourceErrors)
        assertEquals(4, emissions[2].successfulRequests)
        assertEquals(0, emissions[2].failedRequests)

        assertEquals(emptyMap<String, String>(), emissions[3].sourceErrors)
        assertEquals(5, emissions[3].successfulRequests)

        assertEquals(mapOf("Codeberg" to "timeout"), emissions[4].sourceErrors)
        assertTrue(emissions[4].hasFailures)
        assertEquals(1, emissions[4].failedRequests)

        val finalEmission = emissions.last()
        assertFalse(finalEmission.isChecking)
        assertEquals(7, finalEmission.successfulRequests)
        assertEquals(1, finalEmission.failedRequests)
        assertEquals(mapOf("Codeberg" to "timeout"), finalEmission.sourceErrors)
        assertTrue(finalEmission.hasFailures)
        assertFalse(finalEmission.isCompleteFailure)

        // Final snapshot must still be persisted to cache even when the last source was empty.
        val cached = prefs.readCachedSnapshotSafe()
        assertTrue(cached.timestampMillis > 0L)
        val cachedUpdates = cached.updates.orEmpty()
        assertEquals(1, cachedUpdates.size)
        assertEquals("com.example.alpha", cachedUpdates.single().packageName)
        assertEquals(mapOf("Codeberg" to "timeout"), cached.sourceErrors)
    }

    @Test
    fun `empty source completions hit UpdatesViewModel setSuccess fast-path while failed source updates errors`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val repo = createTestRepository(prefs)
        val baseDir = tempFolder.newFolder("vm_empty_source_fast_path")
        val fakeContext = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = baseDir
            override fun getNoBackupFilesDir(): File = baseDir
            override fun getCacheDir(): File = baseDir
        }
        val httpClient = OkHttpClient.Builder().build()
        val installLog = InstallLog()
        val badger = Badger()
        val vm = UpdatesViewModel(
            updatesRepository = repo,
            installer = SessionInstaller(context = null, installLog = installLog, prefs = prefs),
            prefs = prefs,
            badger = badger,
            downloader = Downloader(httpClient, httpClient),
            snackBar = SnackBar(),
            stringer = Stringer(fakeContext),
            installLog = installLog,
            context = fakeContext
        ).also { viewModelsToClear += it }

        val apps = listOf(
            AppInstalled(name = "Alpha", packageName = "com.example.alpha", version = "1.0", versionCode = 10L)
        )
        val alphaUpdate = AppUpdate(
            id = 301,
            name = "Alpha",
            packageName = "com.example.alpha",
            version = "2.0",
            oldVersion = "1.0",
            versionCode = 20L,
            oldVersionCode = 10L,
            source = PlaySource,
            link = Link.Url("https://example.org/alpha-2.0.apk")
        )

        val stage1Done = CompletableDeferred<Unit>()
        val stage2Done = CompletableDeferred<Unit>()
        val stage3Done = CompletableDeferred<Unit>()
        val stage4Done = CompletableDeferred<Unit>()
        val stage5Done = CompletableDeferred<Unit>()

        val recomputations = AtomicInteger(0)
        var emissionCount = 0

        val sourceChecks: List<Pair<String, suspend (suspend (List<String>) -> Unit) -> SourceUpdateResult<AppUpdate>>> = listOf(
            "Google Play" to {
                SourceUpdateResult(listOf(alphaUpdate), successfulRequests = 1, failedRequests = 0, sourceName = "Google Play")
            },
            "GitHub" to {
                stage1Done.await()
                SourceUpdateResult(emptyList(), successfulRequests = 1, failedRequests = 0, sourceName = "GitHub")
            },
            "GitLab" to {
                stage2Done.await()
                SourceUpdateResult(emptyList(), successfulRequests = 1, failedRequests = 0, sourceName = "GitLab")
            },
            "Codeberg" to {
                stage3Done.await()
                SourceUpdateResult(
                    updates = emptyList(),
                    successfulRequests = 0,
                    failedRequests = 1,
                    failureSummary = "HTTP 503",
                    sourceName = "Codeberg"
                )
            },
            "APKMirror" to {
                stage4Done.await()
                SourceUpdateResult(emptyList(), successfulRequests = 1, failedRequests = 0, sourceName = "APKMirror")
            },
            "Custom F-Droid" to {
                stage5Done.await()
                SourceUpdateResult(emptyList(), successfulRequests = 1, failedRequests = 0, sourceName = "Custom F-Droid")
            }
        )

        repo.runSourceChecks(
            appsToCheck = apps,
            sourceChecks = sourceChecks,
            emit = { emission ->
                vm.setSuccess(emission)
                emissionCount++
                when (emissionCount) {
                    2 -> stage1Done.complete(Unit) // After Google Play (full)
                    3 -> stage2Done.complete(Unit) // After GitHub empty (fast-path #1)
                    4 -> stage3Done.complete(Unit) // After GitLab empty (fast-path #2)
                    5 -> stage4Done.complete(Unit) // After Codeberg error (full)
                    6 -> stage5Done.complete(Unit) // After APKMirror empty (fast-path #3)
                }
            },
            onSnapshotRecomputed = { recomputations.incrementAndGet() }
        )

        // Repository: initial (1) + Google Play (1) = 2 recomputations.
        assertEquals(2, recomputations.get())
        // ViewModel:
        // - Full processing: initial (1) + Google Play (1) + Codeberg error (1) + Custom F-Droid final (1) = 4
        // - Fast-path hits: GitHub empty (1) + GitLab empty (1) + APKMirror empty (1) = 3
        assertEquals(4, vm.fullCheckResultProcessingCountForTest)
        assertEquals(3, vm.progressFastPathCountForTest)

        val finalState = vm.state().value as UpdatesUiState.Success
        assertFalse(finalState.isChecking)
        assertTrue(finalState.hasSourceErrors)
        assertEquals(mapOf("Codeberg" to "HTTP 503"), finalState.sourceErrors)
        assertEquals(1, finalState.updates.size)
        assertEquals("com.example.alpha", finalState.updates.single().packageName)
    }

    @Test
    fun `benchmark 200 apps with mixed empty sources skips redundant recomputations`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val repo = createTestRepository(prefs)
        val (apps, fullSourceData) = buildBenchmarkDataset(appCount = 200)
        // Only 2 of 7 sources return updates; the remaining 5 return empty/failed results (common real-world scan).
        val mixedSourceData = fullSourceData.mapIndexed { idx, (sourceName, source, updates) ->
            if (idx < 2) {
                Triple(sourceName, source, updates)
            } else {
                Triple(sourceName, source, emptyList())
            }
        }
        val packageBatches = apps.map { it.packageName }.chunked(25)

        // Baseline: recomputes snapshot unconditionally after every completed source (N + 1 = 8).
        fun runUnconditionalPerSourceBaseline(): Pair<UpdateCheckResult<AppUpdate>, Int> {
            val sourceResults = mutableListOf<SourceUpdateResult<AppUpdate>>()
            val pinnedSources = prefs.readPinnedAppSourcesSafe()
            val normalizedPriorityOrder = SourcePriorityKeys.normalizeOrder(prefs.readSourcePriorityOrderSafe())
            val normalizedPriorityScores = buildSourcePriorityScoreMap(normalizedPriorityOrder)
            val appsByPackage = apps.associateBy { it.packageName }
            val prioritySelector: (AppUpdate) -> Int = { candidate ->
                computeUpdateSourcePriority(
                    update = candidate,
                    repoMappingManager = null,
                    pinnedSources = pinnedSources,
                    sourcePriorityOrder = normalizedPriorityOrder,
                    preNormalizedPriorityScores = normalizedPriorityScores
                )
            }
            var recomputeCount = 0
            fun computeBaselineSnapshot(isChecking: Boolean): UpdateCheckResult<AppUpdate> {
                recomputeCount++
                val watchedByPkg = prefs.readWatchedAppsSafe().associateBy { it.packageName }
                val filteredResults = sourceResults.map { sr ->
                    sr.copy(
                        updates = sr.updates.filter { candidate ->
                            if (!candidate.isMeaningfulVersionUpgrade()) return@filter false
                            if (!prefs.isPreReleaseCandidateAllowed(candidate.packageName, candidate.version)) return@filter false
                            if (candidate.oldVersionCode < 0L) {
                                val watchedEntry = watchedByPkg[candidate.packageName]
                                if (watchedEntry != null && !watchedEntry.isCandidateUnseen(candidate.version, candidate.versionCode)) {
                                    return@filter false
                                }
                            }
                            true
                        }
                    )
                }
                val combined = combineSourceResults(
                    filteredResults,
                    packageName = AppUpdate::packageName,
                    versionCode = AppUpdate::versionCode,
                    sourcePriority = prioritySelector
                )
                val enrichedUpdates = enrichWithSourceAlternatives(
                    primaryUpdates = combined.updates,
                    allCandidates = filteredResults.flatMap { it.updates },
                    sourcePriority = prioritySelector
                ).map { update ->
                    val shortHash = appsByPackage[update.packageName]?.shortSha256.orEmpty()
                    if (shortHash.isNotEmpty() && update.installedShortSha256.isEmpty()) {
                        update.copy(installedShortSha256 = shortHash)
                    } else {
                        update
                    }
                }
                return combined.copy(updates = enrichedUpdates, isChecking = isChecking)
            }

            var latest = computeBaselineSnapshot(isChecking = true)
            mixedSourceData.forEachIndexed { idx, (sourceName, _, updates) ->
                sourceResults += SourceUpdateResult(
                    updates = updates,
                    successfulRequests = if (idx == 6) 0 else packageBatches.size,
                    failedRequests = if (idx == 6) 1 else 0,
                    failureSummary = if (idx == 6) "timeout" else null,
                    sourceName = sourceName
                )
                latest = computeBaselineSnapshot(isChecking = idx < mixedSourceData.lastIndex)
            }
            return latest to recomputeCount
        }

        suspend fun runOptimizedMixedScan(): Pair<UpdateCheckResult<AppUpdate>, Int> {
            val recomputeCount = AtomicInteger(0)
            var latest: UpdateCheckResult<AppUpdate>? = null
            val sourceChecks: List<Pair<String, suspend (suspend (List<String>) -> Unit) -> SourceUpdateResult<AppUpdate>>> =
                mixedSourceData.mapIndexed { idx, (sourceName, _, updates) ->
                    sourceName to { onBatchSuccess ->
                        if (idx < 6) {
                            packageBatches.forEach { batch -> onBatchSuccess(batch) }
                        }
                        SourceUpdateResult(
                            updates = updates,
                            successfulRequests = if (idx == 6) 0 else packageBatches.size,
                            failedRequests = if (idx == 6) 1 else 0,
                            failureSummary = if (idx == 6) "timeout" else null,
                            sourceName = sourceName
                        )
                    }
                }
            repo.runSourceChecks(
                appsToCheck = apps,
                sourceChecks = sourceChecks,
                emit = { latest = it },
                onSnapshotRecomputed = { recomputeCount.incrementAndGet() }
            )
            return latest!! to recomputeCount.get()
        }

        // Warmup JIT
        repeat(3) {
            runUnconditionalPerSourceBaseline()
            runOptimizedMixedScan()
        }

        val iterations = 25
        val baselineStartNs = System.nanoTime()
        var baselineResult: UpdateCheckResult<AppUpdate>? = null
        var baselineRecomputations = 0
        repeat(iterations) {
            val (res, count) = runUnconditionalPerSourceBaseline()
            baselineResult = res
            baselineRecomputations = count
        }
        val baselineTotalMs = (System.nanoTime() - baselineStartNs) / 1_000_000.0

        val optimizedStartNs = System.nanoTime()
        var optimizedResult: UpdateCheckResult<AppUpdate>? = null
        var optimizedRecomputations = 0
        repeat(iterations) {
            val (res, count) = runOptimizedMixedScan()
            optimizedResult = res
            optimizedRecomputations = count
        }
        val optimizedTotalMs = (System.nanoTime() - optimizedStartNs) / 1_000_000.0

        println(
            "BENCHMARK MIXED EMPTY SOURCES (200 apps, 2 populated + 4 empty + 1 failed, $iterations iterations): " +
                "baseline=${"%.2f".format(baselineTotalMs)}ms ($baselineRecomputations recomputations/scan) vs " +
                "optimized=${"%.2f".format(optimizedTotalMs)}ms ($optimizedRecomputations recomputations/scan)"
        )

        val finalBaseline = requireNotNull(baselineResult)
        val finalOptimized = requireNotNull(optimizedResult)
        val expectedByPkg = finalBaseline.updates.associateBy { it.packageName }
        val actualByPkg = finalOptimized.updates.associateBy { it.packageName }
        assertEquals(expectedByPkg.keys, actualByPkg.keys)
        expectedByPkg.forEach { (pkg, expected) ->
            assertEquals("Update mismatch for $pkg", expected, actualByPkg[pkg])
        }
        assertEquals(finalBaseline.successfulRequests, finalOptimized.successfulRequests)
        assertEquals(finalBaseline.failedRequests, finalOptimized.failedRequests)
        assertEquals(finalBaseline.sourceErrors, finalOptimized.sourceErrors)

        // 8 -> 3 recomputations (initial + 2 populated sources; 5 empty/failed sources skipped).
        assertEquals(8, baselineRecomputations)
        assertEquals(3, optimizedRecomputations)
    }
}
