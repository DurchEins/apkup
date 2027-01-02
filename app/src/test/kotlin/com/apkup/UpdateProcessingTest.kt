package com.apkup

import com.apkup.data.ui.SourceUpdateResult
import com.apkup.data.ui.UpdateCheckResult
import com.apkup.data.ui.ApkMirrorSource
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.AppsQuickFilter
import com.apkup.data.ui.InstallOrigin
import com.apkup.data.ui.InstallPackageSource
import com.apkup.data.ui.Link
import com.apkup.data.ui.PlaySource
import com.apkup.data.ui.Source
import com.apkup.data.ui.canonicalizeAbi
import com.apkup.data.ui.cleanChangelogText
import com.apkup.data.ui.combineSourceResults
import com.apkup.data.ui.filterInstalledApps
import com.apkup.data.ui.filterNewerCandidates
import com.apkup.data.ui.hasPotentialSignatureConflict
import com.apkup.data.ui.isCompatibleFormFactor
import com.apkup.data.ui.isSystemWebViewPackage
import com.apkup.data.ui.isVerifiableVersionUpgrade
import com.apkup.data.ui.matchesSignature
import com.apkup.data.ui.parseMinApiLevel
import com.apkup.data.ui.resolveInstallOrigin
import com.apkup.data.ui.supportsArchitecture
import com.apkup.data.ui.supportsMinApi
import com.apkup.data.ui.uniqueUpdatesByPackage
import com.apkup.repository.captureUpdateSourceCheck
import com.apkup.repository.enrichWithSourceAlternatives
import com.apkup.repository.requestSequentialBatches
import com.apkup.repository.requestConcurrentBatches
import com.apkup.repository.APKMIRROR_REQUEST_BATCH_SIZE
import com.apkup.repository.APKMIRROR_REQUEST_CONCURRENCY
import com.apkup.repository.describeApkMirrorFailure
import com.apkup.repository.PLAY_DETAILS_BATCH_SIZE
import com.apkup.repository.PLAY_DETAILS_REQUEST_CONCURRENCY
import com.apkup.repository.awaitNextCompleted
import com.apkup.viewmodel.partitionInstallQueueCandidates
import com.apkup.worker.filterNotifiableUpdates
import com.google.gson.JsonSyntaxException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertSame
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CopyOnWriteArrayList

class UpdateProcessingTest {

    @Test
    fun completedSourceCanBeConsumedBeforeAnUnfinishedSource() = runBlocking {
        val slowGate = CompletableDeferred<String>()
        val slow = async { slowGate.await() }
        val fast = async { "fast" }

        val (completed, result) = awaitNextCompleted(listOf(slow, fast))

        assertSame(fast, completed)
        assertEquals("fast", result)
        slowGate.complete("slow")
        assertEquals("slow", slow.await())
    }

    @Test
    fun emptySuccessfulResponseIsDifferentFromRequestFailure() = runBlocking {
        val result = requestSequentialBatches<String, String>(
            items = listOf("installed.app"),
            batchSize = 100,
            request = { emptyList() }
        )

        assertTrue(result.responses.isEmpty())
        assertEquals(1, result.successfulRequests)
        assertEquals(0, result.failedRequests)
    }

    @Test
    fun emptyConcurrentBatchResponseIsCountedAsSuccessful() = runBlocking {
        val result = requestConcurrentBatches<String, String>(
            items = listOf("installed.app"),
            batchSize = PLAY_DETAILS_BATCH_SIZE,
            concurrency = PLAY_DETAILS_REQUEST_CONCURRENCY,
            request = { emptyList() }
        )

        assertTrue(result.responses.isEmpty())
        assertEquals(1, result.successfulRequests)
        assertEquals(0, result.failedRequests)
    }

    @Test
    fun requestsAreSplitIntoSequentialGroupsAndSuccessfulGroupsSurviveFailure() = runBlocking {
        val starts = mutableListOf<Int>()
        val result = requestSequentialBatches<Int, Int>(
            items = (0 until 205).toList(),
            batchSize = 100,
            request = { batch ->
                starts.add(batch.first())
                if (batch.first() == 0) throw SocketTimeoutException("simulated timeout")
                listOf(batch.first())
            }
        )

        assertEquals(listOf(0, 100, 200), starts)
        assertEquals(listOf(100, 200), result.responses)
        assertEquals(2, result.successfulRequests)
        assertEquals(1, result.failedRequests)
    }

    @Test
    fun apkMirrorUsesTwentyFiveIdBatchesAndKeepsSuccessesAroundATimeout() = runBlocking {
        assertEquals(25, APKMIRROR_REQUEST_BATCH_SIZE)
        val batchSizes = CopyOnWriteArrayList<Int>()
        val result = requestConcurrentBatches<Int, Int>(
            items = (0 until 462).toList(),
            batchSize = APKMIRROR_REQUEST_BATCH_SIZE,
            concurrency = APKMIRROR_REQUEST_CONCURRENCY,
            request = { batch ->
                batchSizes.add(batch.size)
                if (batch.first() == 0) throw SocketTimeoutException("simulated timeout")
                kotlinx.coroutines.yield()
                listOf(batch.first())
            }
        )

        // 19 batches + 1 retry for the timed-out batch
        assertEquals(20, batchSizes.size)
        assertTrue(batchSizes.all { it in 1..APKMIRROR_REQUEST_BATCH_SIZE })
        assertEquals(12, batchSizes.minOrNull())
        assertEquals(18, result.responses.size)
        assertEquals(18, result.successfulRequests)
        assertEquals(1, result.failedRequests)
    }

    @Test
    fun apkMirrorKeepsAtMostSixRequestsAtOnce() = runBlocking {
        assertEquals(25, APKMIRROR_REQUEST_BATCH_SIZE)
        assertEquals(6, APKMIRROR_REQUEST_CONCURRENCY)
        assertEquals(19, (462 + APKMIRROR_REQUEST_BATCH_SIZE - 1) / APKMIRROR_REQUEST_BATCH_SIZE)

        val active = AtomicInteger(0)
        val maximumActive = AtomicInteger(0)
        val sixWayBarrier = com.apkup.testutil.ConcurrencyBarrier(parties = APKMIRROR_REQUEST_CONCURRENCY)
        val result = requestConcurrentBatches<Int, Int>(
            items = (0 until 12).toList(),
            batchSize = 1,
            concurrency = APKMIRROR_REQUEST_CONCURRENCY,
            request = { batch ->
                val nowActive = active.incrementAndGet()
                maximumActive.updateAndGet { previous -> maxOf(previous, nowActive) }
                try {
                    assertTrue(sixWayBarrier.arriveAndOverlap())
                    kotlinx.coroutines.yield()
                    batch
                } finally {
                    active.decrementAndGet()
                }
            }
        )

        assertEquals(12, result.successfulRequests)
        assertEquals(0, result.failedRequests)
        assertEquals(APKMIRROR_REQUEST_CONCURRENCY, maximumActive.get())
    }

    @Test
    fun concurrentBatchProgressReportsOnlySuccessfulBatchesOnce() = runBlocking {
        val completedBatches = CopyOnWriteArrayList<List<Int>>()
        val result = requestConcurrentBatches(
            items = (1..6).toList(),
            batchSize = 2,
            concurrency = 2,
            request = { batch ->
                if (batch.first() == 3) throw IOException("simulated batch failure")
                batch
            },
            onBatchSuccess = { batch -> completedBatches += batch.toList() }
        )

        assertEquals(2, result.successfulRequests)
        assertEquals(1, result.failedRequests)
        assertEquals(listOf(listOf(1, 2), listOf(5, 6)), completedBatches.sortedBy { it.first() })
        assertFalse(completedBatches.flatten().contains(3))
        assertFalse(completedBatches.flatten().contains(4))
    }

    @Test
    fun apkMirrorTimeoutLogDistinguishesConnectAndReadWhenClientReportsThePhase() {
        assertEquals("connect timeout", describeApkMirrorFailure(SocketTimeoutException("connect timed out")))
        assertEquals("read timeout", describeApkMirrorFailure(SocketTimeoutException("read timed out")))
        assertEquals(
            "socket timeout (phase not reported by HTTP client)",
            describeApkMirrorFailure(SocketTimeoutException("timeout"))
        )
    }

    @Test
    fun unknownHostStopsSchedulingMoreBatchesButKeepsInFlightSuccesses() = runBlocking {
        val attempted = AtomicInteger(0)
        val batch1Entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val batch0Failed = kotlinx.coroutines.CompletableDeferred<Unit>()
        val singleExec = java.util.concurrent.Executors.newSingleThreadExecutor()
        val result = try {
            requestConcurrentBatches<Int, Int>(
                items = (0 until 12).toList(),
                batchSize = 1,
                concurrency = 2,
                dispatcher = singleExec.asCoroutineDispatcher(),
                request = { batch ->
                    attempted.incrementAndGet()
                    if (batch.single() == 0) {
                        batch1Entered.await()
                        throw UnknownHostException()
                    }
                    batch1Entered.complete(Unit)
                    batch0Failed.await()
                    batch
                },
                onFailure = { batch0Failed.complete(Unit) },
                stopSchedulingAfterFailure = { it is UnknownHostException }
            )
        } finally {
            singleExec.shutdownNow()
        }

        assertTrue(attempted.get() <= 2)
        assertEquals(1, result.failedRequests)
        assertTrue(result.successfulRequests <= 1)
    }

    @Test
    fun playLookupsUseBoundedBatches() {
        assertEquals(20, PLAY_DETAILS_BATCH_SIZE)
        assertEquals(2, PLAY_DETAILS_REQUEST_CONCURRENCY)
    }

    @Test
    fun timeoutIsReportedAsSourceFailureRatherThanSuccessfulEmptyResult() = runBlocking {
        val request = requestSequentialBatches<String, String>(
            items = listOf("installed.app"),
            batchSize = APKMIRROR_REQUEST_BATCH_SIZE,
            request = { throw SocketTimeoutException("simulated timeout") }
        )
        val result = UpdateCheckResult(
            updates = request.responses,
            successfulRequests = request.successfulRequests,
            failedRequests = request.failedRequests
        )

        assertTrue(result.updates.isEmpty())
        assertTrue(result.hasFailures)
        assertTrue(result.isCompleteFailure)
    }

    @Test
    fun timeoutNetworkHttpAndMalformedResponseFailuresAreCountedWithoutAbortingLaterGroups() = runBlocking {
        val failures: List<Exception> = listOf(
            SocketTimeoutException("timeout"),
            IOException("offline"),
            HttpException(Response.error<Unit>(500, ByteArray(0).toResponseBody(null))),
            JsonSyntaxException("invalid response")
        )
        val attempted = mutableListOf<Int>()
        val result = requestSequentialBatches<Int, String>(
            items = failures.indices.toList(),
            batchSize = 1,
            request = { batch ->
                val item = batch.single()
                attempted.add(item)
                throw failures[item]
            }
        )

        assertEquals(failures.indices.toList(), attempted)
        assertTrue(result.responses.isEmpty())
        assertEquals(0, result.successfulRequests)
        assertEquals(4, result.failedRequests)
    }

    @Test(expected = CancellationException::class)
    fun cancellationIsNotConvertedToAnEmptyResponse() {
        runBlocking {
            requestSequentialBatches<Int, String>(
                items = listOf(1),
                batchSize = 1,
                request = { throw CancellationException("cancelled") }
            )
        }
    }

    @Test
    fun onlyStrictlyHigherVersionCodesAreUpdatesAndUnknownPackagesAreIgnored() {
        val installedVersions = mapOf("new" to 50L, "same" to 50L, "old" to 50L)
        val candidates = listOf(
            VersionCandidate("new", 51),
            VersionCandidate("same", 50),
            VersionCandidate("old", 49),
            VersionCandidate("not-installed", 90)
        )

        val updates = filterNewerCandidates(
            candidates,
            installedVersions,
            VersionCandidate::packageName,
            VersionCandidate::versionCode
        )

        assertEquals(listOf(VersionCandidate("new", 51)), updates)
    }

    @Test
    fun duplicatePackageKeepsHighestVersionAndPrefersPlayForVersionTies() {
        val candidates = listOf(
            VersionCandidate("same", 20, priority = 0),
            VersionCandidate("same", 21, priority = 0),
            VersionCandidate("same", 21, priority = 1)
        )

        val updates = uniqueUpdatesByPackage(
            candidates,
            VersionCandidate::packageName,
            VersionCandidate::versionCode,
            VersionCandidate::priority
        )

        assertEquals(listOf(candidates.last()), updates)
    }

    @Test
    fun partialSourceFailureKeepsSuccessfulSourceResults() = runBlocking {
        val failedSource = captureUpdateSourceCheck<VersionCandidate>(check = {
            throw IOException("simulated source failure")
        })
        val result = combineSourceResults(
            listOf(
                SourceUpdateResult(listOf(VersionCandidate("app", 12)), successfulRequests = 1, failedRequests = 0),
                failedSource
            ),
            VersionCandidate::packageName,
            VersionCandidate::versionCode,
            VersionCandidate::priority
        )

        assertEquals(listOf(VersionCandidate("app", 12)), result.updates)
        assertEquals("IOException", failedSource.failureSummary)
        assertTrue(result.hasFailures)
        assertFalse(result.isCompleteFailure)
        assertEquals(1, result.successfulRequests)
        assertEquals(1, result.failedRequests)
    }

    @Test
    fun allSourceFailuresAreReportedAsCompleteFailure() = runBlocking {
        val failedMirror = captureUpdateSourceCheck<VersionCandidate>(check = {
            throw IOException("simulated APKMirror failure")
        })
        val failedPlay = captureUpdateSourceCheck<VersionCandidate>(check = {
            throw IOException("simulated Play failure")
        })

        val result = combineSourceResults(
            listOf(failedMirror, failedPlay),
            VersionCandidate::packageName,
            VersionCandidate::versionCode,
            VersionCandidate::priority
        )

        assertTrue(result.updates.isEmpty())
        assertEquals(0, result.successfulRequests)
        assertEquals(2, result.failedRequests)
        assertTrue(result.isCompleteFailure)
    }

    @Test
    fun apkMirrorUpdateIsKeptAlongsidePlayUpdateWithItsSource() {
        val apkMirrorUpdate = SourceCandidate("mirror.app", 12, ApkMirrorSource)
        val playUpdate = SourceCandidate("play.app", 18, PlaySource)

        val result = combineSourceResults(
            listOf(
                SourceUpdateResult(listOf(apkMirrorUpdate), successfulRequests = 1, failedRequests = 0),
                SourceUpdateResult(listOf(playUpdate), successfulRequests = 1, failedRequests = 0)
            ),
            SourceCandidate::packageName,
            SourceCandidate::versionCode,
            { if (it.source == PlaySource) 1 else 0 }
        )

        assertEquals(listOf(apkMirrorUpdate, playUpdate), result.updates)
        assertEquals(ApkMirrorSource, result.updates[0].source)
        assertEquals(PlaySource, result.updates[1].source)
        assertFalse(result.hasFailures)
    }

    @Test
    fun apkMirrorFailureDoesNotDiscardPlayUpdate() = runBlocking {
        val playUpdate = SourceCandidate("play.app", 18, PlaySource)
        val failedApkMirror = captureUpdateSourceCheck<SourceCandidate>(check = {
            throw IOException("simulated APKMirror failure")
        })

        val result = combineSourceResults(
            listOf(
                failedApkMirror,
                SourceUpdateResult(listOf(playUpdate), successfulRequests = 1, failedRequests = 0)
            ),
            SourceCandidate::packageName,
            SourceCandidate::versionCode,
            { if (it.source == PlaySource) 1 else 0 }
        )

        assertEquals(listOf(playUpdate), result.updates)
        assertEquals(PlaySource, result.updates.single().source)
        assertTrue(result.hasFailures)
        assertFalse(result.isCompleteFailure)
    }

    @Test
    fun playFailureDoesNotDiscardApkMirrorUpdate() = runBlocking {
        val apkMirrorUpdate = SourceCandidate("mirror.app", 12, ApkMirrorSource)
        val failedPlay = captureUpdateSourceCheck<SourceCandidate>(check = {
            throw IOException("simulated Google Play failure")
        })

        val result = combineSourceResults(
            listOf(
                SourceUpdateResult(listOf(apkMirrorUpdate), successfulRequests = 1, failedRequests = 0),
                failedPlay
            ),
            SourceCandidate::packageName,
            SourceCandidate::versionCode,
            { if (it.source == PlaySource) 1 else 0 }
        )

        assertEquals(listOf(apkMirrorUpdate), result.updates)
        assertEquals(ApkMirrorSource, result.updates.single().source)
        assertTrue(result.hasFailures)
        assertFalse(result.isCompleteFailure)
    }

    @Test
    fun minimumApiFilterRejectsUnsupportedAndMalformedValues() {
        assertTrue(supportsMinApi("23", 36))
        assertFalse(supportsMinApi("37", 36))
        assertFalse(supportsMinApi("unknown", 36))
    }

    @Test
    fun architectureFilterAllowsUniversalAndMatchingAbiButRejectsIncompatibleBuilds() {
        val deviceAbis = listOf("arm64-v8a", "armeabi-v7a")
        assertTrue(supportsArchitecture(emptyList(), deviceAbis, "arm"))
        assertTrue(supportsArchitecture(listOf("universal"), deviceAbis, "arm"))
        assertTrue(supportsArchitecture(listOf("arm64-v8a"), deviceAbis, "arm"))
        assertTrue(supportsArchitecture(listOf("arm"), deviceAbis, "arm"))
        assertFalse(supportsArchitecture(listOf("x86_64"), deviceAbis, "arm"))
    }

    @Test
    fun canonicalizeAbiAndSupportsArchitectureRecognizeArmv8Armv8aAndV8a() {
        assertEquals("arm64-v8a", canonicalizeAbi("armv8"))
        assertEquals("arm64-v8a", canonicalizeAbi("armv8a"))
        assertEquals("arm64-v8a", canonicalizeAbi("v8a"))
        assertEquals("arm64-v8a", canonicalizeAbi("  ARMV8A  "))

        val only64Abis = listOf("arm64-v8a")
        val dualAbis = listOf("arm64-v8a", "armeabi-v7a")
        val only32Abis = listOf("armeabi-v7a")
        val x8664Abis = listOf("x86_64")

        for (alias in listOf("armv8", "armv8a", "v8a")) {
            assertTrue(supportsArchitecture(listOf(alias), only64Abis, "arm64-v8a"))
            assertTrue(supportsArchitecture(listOf(alias), dualAbis, "arm64-v8a"))
            assertFalse(supportsArchitecture(listOf(alias), only32Abis, "armeabi-v7a"))
            assertFalse(supportsArchitecture(listOf(alias), x8664Abis, "x86_64"))
        }

        // WebView bitness checks also recognize armv8/armv8a/v8a as 64-bit
        assertFalse(supportsArchitecture(listOf("armv8"), dualAbis, "arm64-v8a", requireAllBitnessForWebView = true))
        assertTrue(supportsArchitecture(listOf("armv8a", "armv7"), dualAbis, "arm64-v8a", requireAllBitnessForWebView = true))
        assertTrue(supportsArchitecture(listOf("v8a"), only64Abis, "arm64-v8a", requireAllBitnessForWebView = true))
    }

    @Test
    fun signatureAndDeviceFormFactorFiltersKeepTheirExistingRules() {
        assertTrue(matchesSignature(emptyList(), "installed-signature"))
        assertTrue(matchesSignature(listOf("installed-signature"), "installed-signature"))
        assertFalse(matchesSignature(listOf("different-signature"), "installed-signature"))

        assertTrue(isCompatibleFormFactor(null, isAndroidTv = false))
        assertFalse(isCompatibleFormFactor(listOf("leanback_standalone"), isAndroidTv = false))
        assertTrue(isCompatibleFormFactor(listOf("leanback"), isAndroidTv = true))
        assertFalse(isCompatibleFormFactor(emptyList(), isAndroidTv = true))
        assertFalse(isCompatibleFormFactor(listOf("wear_standalone"), isAndroidTv = false))
    }

    @Test
    fun falsePositiveSameVersionIsRejectedWithoutHigherVersionCode() {
        // 17 -> 17 must be rejected even if versionCode is 0, equal, or higher when version strings are identical
        assertFalse(
            isVerifiableVersionUpgrade(
                installedVersion = "17",
                availableVersion = "17",
                installedVersionCode = 36L,
                availableVersionCode = 0L
            )
        )
        assertFalse(
            isVerifiableVersionUpgrade(
                installedVersion = "17",
                availableVersion = "v17",
                installedVersionCode = 36L,
                availableVersionCode = 36L
            )
        )
        assertFalse(
            isVerifiableVersionUpgrade(
                installedVersion = "17",
                availableVersion = "17",
                installedVersionCode = 36L,
                availableVersionCode = 37L
            )
        )
        // Distinct version string with strictly higher versionCode is allowed
        assertTrue(
            isVerifiableVersionUpgrade(
                installedVersion = "1.0.0",
                availableVersion = "1.1.0",
                installedVersionCode = 100L,
                availableVersionCode = 110L
            )
        )
    }

    @Test
    fun workerNotificationFilterExcludesIgnoredVersionsAndIgnoredApps() {
        val updateKeep = AppUpdate(
            name = "Keep",
            packageName = "com.example.keep",
            version = "2.0",
            oldVersion = "1.0",
            versionCode = 20L,
            oldVersionCode = 10L,
            source = PlaySource
        )
        val updateIgnoredVersion = AppUpdate(
            name = "SkipVersion",
            packageName = "com.example.skipver",
            version = "3.0",
            oldVersion = "2.0",
            versionCode = 30L,
            oldVersionCode = 20L,
            source = PlaySource
        )
        val updateIgnoredApp = AppUpdate(
            name = "IgnoredApp",
            packageName = "com.example.ignored",
            version = "4.0",
            oldVersion = "3.0",
            versionCode = 40L,
            oldVersionCode = 30L,
            source = ApkMirrorSource
        )

        val filtered = filterNotifiableUpdates(
            result = UpdateCheckResult(
                updates = listOf(updateKeep, updateIgnoredVersion, updateIgnoredApp),
                successfulRequests = 1,
                failedRequests = 0,
                isChecking = false
            ),
            ignoredVersionIds = listOf(updateIgnoredVersion.id),
            ignoredPackages = listOf("com.example.ignored")
        )

        assertEquals(listOf(updateKeep), filtered)
    }

    @Test
    fun installQueuePartitionsDirectInstallableFromBrowserOnlyUpdates() {
        val playUpdate = AppUpdate(
            name = "PlayApp",
            packageName = "com.example.play",
            version = "2.0",
            oldVersion = "1.0",
            versionCode = 20L,
            oldVersionCode = 10L,
            source = PlaySource,
            link = Link.Play { emptyList() }
        )
        val mirrorWebUpdate = AppUpdate(
            name = "MirrorWeb",
            packageName = "com.example.mirror",
            version = "2.0",
            oldVersion = "1.0",
            versionCode = 20L,
            oldVersionCode = 10L,
            source = ApkMirrorSource,
            link = Link.Url("https://www.apkmirror.com/apk/example")
        )

        val (directQueue, browserSkipped) = partitionInstallQueueCandidates(
            listOf(playUpdate, mirrorWebUpdate)
        )

        assertEquals(listOf(playUpdate), directQueue)
        assertEquals(listOf(mirrorWebUpdate), browserSkipped)
    }

    @Test
    fun appsFilterSupportsSearchAndQuickFilterChips() {
        val now = 1_700_000_000_000L
        val apps = listOf(
            AppInstalled(
                name = "Signal",
                packageName = "org.thoughtcrime.securesms",
                version = "7.0",
                versionCode = 700L,
                ignored = false,
                isSystemApp = false,
                lastUpdateTime = now - 1_000L
            ),
            AppInstalled(
                name = "System UI",
                packageName = "com.android.systemui",
                version = "16",
                versionCode = 36L,
                ignored = true,
                isSystemApp = true,
                lastUpdateTime = now - 2_000_000_000L
            )
        )

        assertEquals(1, filterInstalledApps(apps, "securesms", AppsQuickFilter.ALL, now).size)
        assertEquals(1, filterInstalledApps(apps, "", AppsQuickFilter.USER_ONLY, now).size)
        assertEquals("Signal", filterInstalledApps(apps, "", AppsQuickFilter.USER_ONLY, now).first().name)
        assertEquals(1, filterInstalledApps(apps, "", AppsQuickFilter.SYSTEM_ONLY, now).size)
        assertEquals("System UI", filterInstalledApps(apps, "", AppsQuickFilter.SYSTEM_ONLY, now).first().name)
        assertEquals(1, filterInstalledApps(apps, "", AppsQuickFilter.IGNORED_ONLY, now).size)
        assertEquals(1, filterInstalledApps(apps, "", AppsQuickFilter.RECENTLY_UPDATED, now).size)
    }

    @Test
    fun installOriginAndSignatureConflictDetectionIdentifiesSideloadAndFDroid() {
        assertEquals(InstallOrigin.PLAY_STORE, resolveInstallOrigin("com.android.vending", isSystemApp = false))
        assertEquals(InstallOrigin.FDROID, resolveInstallOrigin("org.fdroid.fdroid", isSystemApp = false))
        assertEquals(InstallOrigin.UNKNOWN, resolveInstallOrigin("com.google.android.packageinstaller", isSystemApp = false))
        assertEquals(
            InstallOrigin.SIDELOAD,
            resolveInstallOrigin(
                "com.google.android.packageinstaller",
                isSystemApp = false,
                packageSource = InstallPackageSource.LOCAL_FILE
            )
        )
        assertEquals(InstallOrigin.SYSTEM, resolveInstallOrigin(null, isSystemApp = true))

        assertTrue(hasPotentialSignatureConflict(InstallOrigin.FDROID, PlaySource))
        assertTrue(hasPotentialSignatureConflict(InstallOrigin.SIDELOAD, PlaySource))
        assertFalse(hasPotentialSignatureConflict(InstallOrigin.PLAY_STORE, PlaySource))
    }

    @Test
    fun multiSourceEnrichmentAttachesAlternativeSourceEntries() {
        val playCandidate = AppUpdate(
            name = "App",
            packageName = "com.example.multi",
            version = "2.1.0",
            oldVersion = "2.0.0",
            versionCode = 210L,
            oldVersionCode = 200L,
            source = PlaySource,
            whatsNew = "<ul><li>Bug fixes</li></ul>",
            link = Link.Play { emptyList() }
        )
        val mirrorCandidate = AppUpdate(
            name = "App",
            packageName = "com.example.multi",
            version = "2.1.0",
            oldVersion = "2.0.0",
            versionCode = 210L,
            oldVersionCode = 200L,
            source = ApkMirrorSource,
            link = Link.Url("https://www.apkmirror.com/apk/example")
        )

        val enriched = enrichWithSourceAlternatives(
            primaryUpdates = listOf(playCandidate),
            allCandidates = listOf(playCandidate, mirrorCandidate)
        )

        assertEquals(1, enriched.size)
        assertEquals(2, enriched.single().alternativeUpdates.size)
        assertEquals("• Bug fixes", cleanChangelogText(playCandidate.whatsNew))
    }

    @Test
    fun installedAppsGridColumnCountUsesTwoInPortraitAndResponsiveCountOnWideScreens() {
        assertEquals(3, com.apkup.ui.component.installedAppsGridColumnCount(360f))
        assertEquals(3, com.apkup.ui.component.installedAppsGridColumnCount(411f))
        assertEquals(3, com.apkup.ui.component.installedAppsGridColumnCount(599f))
        assertEquals(4, com.apkup.ui.component.installedAppsGridColumnCount(600f))
        assertEquals(5, com.apkup.ui.component.installedAppsGridColumnCount(650f))
        assertEquals(6, com.apkup.ui.component.installedAppsGridColumnCount(840f))
    }

    @Test
    fun installLogDeduplicatesTerminalStatusEmissionsUntilNextBeginInstall() = runBlocking {
        val log = com.apkup.util.InstallLog()
        val emitted = CopyOnWriteArrayList<com.apkup.data.ui.AppInstallStatus>()
        val job = async(kotlinx.coroutines.Dispatchers.Unconfined) {
            log.status().collect {
                emitted += it
            }
        }
        log.beginInstall(42)
        log.emitStatus(com.apkup.data.ui.AppInstallStatus(success = false, id = 42, snack = true))
        log.emitStatus(com.apkup.data.ui.AppInstallStatus(success = false, id = 42, snack = true))
        assertEquals(1, emitted.size)

        // Starting a fresh attempt for the same id allows emitting again
        log.beginInstall(42)
        log.emitStatus(com.apkup.data.ui.AppInstallStatus(success = true, id = 42, snack = true))
        job.cancel()
        assertEquals(2, emitted.size)
        assertFalse(emitted[0].success)
        assertTrue(emitted[1].success)
    }

    @Test
    fun shizukuSetupStatusRequiresInstalledBinderAndPermission() {
        assertFalse(com.apkup.data.ui.ShizukuSetupStatus(false, false, false).isReady)
        assertFalse(com.apkup.data.ui.ShizukuSetupStatus(true, false, false).isReady)
        assertFalse(com.apkup.data.ui.ShizukuSetupStatus(true, true, false).isReady)
        assertTrue(com.apkup.data.ui.ShizukuSetupStatus(true, true, true).isReady)
    }

    @Test
    fun installQueuePromotesDirectInstallableAlternativeWhenPrimaryIsBrowserOnly() {
        val playAlt = AppUpdate(
            name = "PlayApp",
            packageName = "com.example.hybrid",
            version = "2.0",
            oldVersion = "1.0",
            versionCode = 20L,
            oldVersionCode = 10L,
            source = PlaySource,
            link = Link.Play { emptyList() }
        )
        val mirrorPrimary = AppUpdate(
            name = "MirrorApp",
            packageName = "com.example.hybrid",
            version = "2.0",
            oldVersion = "1.0",
            versionCode = 20L,
            oldVersionCode = 10L,
            source = ApkMirrorSource,
            link = Link.Url("https://www.apkmirror.com/apk/example"),
            alternativeUpdates = listOf(playAlt)
        )

        val (directQueue, browserSkipped) = partitionInstallQueueCandidates(
            updates = listOf(mirrorPrimary),
            directApkMirrorEnabled = false
        )

        assertEquals(listOf(playAlt), directQueue)
        assertTrue(browserSkipped.isEmpty())
    }

    @Test
    fun systemWebViewRejects32BitOnlyApkOn64BitAndDualAbiDevices() {
        assertTrue(isSystemWebViewPackage("com.google.android.webview"))
        assertTrue(isSystemWebViewPackage("com.google.android.webview.beta"))
        assertTrue(isSystemWebViewPackage("com.android.webview"))
        assertFalse(isSystemWebViewPackage("com.whatsapp"))

        val dualAbis = listOf("arm64-v8a", "armeabi-v7a")
        val only64Abis = listOf("arm64-v8a")
        val only32Abis = listOf("armeabi-v7a")

        // Dual-ABI device rejects 32-bit-only and 64-bit-only WebView, accepts dual-ABI & universal
        assertFalse(supportsArchitecture(listOf("armeabi-v7a"), dualAbis, "arm64-v8a", requireAllBitnessForWebView = true))
        assertFalse(supportsArchitecture(listOf("arm64-v8a"), dualAbis, "arm64-v8a", requireAllBitnessForWebView = true))
        assertTrue(supportsArchitecture(listOf("arm64-v8a", "armeabi-v7a"), dualAbis, "arm64-v8a", requireAllBitnessForWebView = true))
        assertTrue(supportsArchitecture(listOf("universal"), dualAbis, "arm64-v8a", requireAllBitnessForWebView = true))

        // 64-bit-only device rejects 32-bit-only WebView, accepts 64-bit WebView
        assertFalse(supportsArchitecture(listOf("armeabi-v7a"), only64Abis, "arm64-v8a", requireAllBitnessForWebView = true))
        assertTrue(supportsArchitecture(listOf("arm64-v8a"), only64Abis, "arm64-v8a", requireAllBitnessForWebView = true))

        // 32-bit-only device still accepts 32-bit WebView; non-WebView apps remain permissive
        assertTrue(supportsArchitecture(listOf("armeabi-v7a"), only32Abis, "armeabi-v7a", requireAllBitnessForWebView = true))
        assertTrue(supportsArchitecture(listOf("armeabi-v7a"), dualAbis, "arm64-v8a", requireAllBitnessForWebView = false))
    }

    @Test
    fun computeShortApkSha256HashesFileAndFormatsVersionLabel() {
        val tempFile = java.io.File.createTempFile("apkup-hash-test", ".apk")
        try {
            tempFile.writeText("apkup-test-payload")
            val hash1 = com.apkup.util.computeShortApkSha256(tempFile.absolutePath, 12345L)
            val hash2 = com.apkup.util.computeShortApkSha256(tempFile.absolutePath, 12345L)
            assertEquals(8, hash1.length)
            assertEquals(hash1, hash2)
            assertEquals("", com.apkup.util.computeShortApkSha256("${tempFile.absolutePath}.missing", 1L))

            assertEquals(
                "v1.2.3 (100) [$hash1]",
                com.apkup.util.formatVersionWithShortHash("v1.2.3", 100L, hash1)
            )
            assertEquals(
                "v1.2.3 (100)",
                com.apkup.util.formatVersionWithShortHash("v1.2.3", 100L, "")
            )
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun restoreCachedResultPromotesHighestPriorityStableAlternativeAndFiltersBlockedPreReleases() {
        val prefs = com.apkup.prefs.Prefs(com.apkup.prefs.InMemoryPrefsBackend())
        prefs.includePreReleasesGlobal.put(true)
        val gson = com.google.gson.Gson()
        val httpClient = okhttp3.OkHttpClient()
        val tempCacheDir = java.nio.file.Files.createTempDirectory("apkup_cache_restore_test").toFile()
        try {
            val fakeContext = android.content.ContextWrapper(null)
            val mappingManager = com.apkup.repository.RepoMappingManager(context = null, prefs = prefs, gson = gson)
            val apkMirrorService = object : com.apkup.service.ApkMirrorService {
                override suspend fun appExists(
                    request: com.apkup.data.apkmirror.AppExistsRequest
                ): com.apkup.data.apkmirror.AppExistsResponse =
                    com.apkup.data.apkmirror.AppExistsResponse(_data = emptyList(), status = 200)
            }
            val updatesRepo = com.apkup.repository.UpdatesRepository(
                appsRepository = com.apkup.repository.AppsRepository(context = fakeContext, prefs = prefs),
                apkMirrorRepository = com.apkup.repository.ApkMirrorRepository(apkMirrorService, null, httpClient, prefs),
                playRepository = com.apkup.repository.PlayRepository(
                    fakeContext,
                    com.apkup.util.play.PlayHttpClient(okhttp3.Cache(tempCacheDir, 1024L * 1024L)),
                    gson,
                    prefs
                ),
                izzyOnDroidRepository = com.apkup.repository.IzzyOnDroidRepository(null, httpClient, gson, prefs, mappingManager),
                gitHubRepository = com.apkup.repository.GitHubRepository(null, httpClient, gson, prefs, mappingManager),
                gitLabRepository = com.apkup.repository.GitLabRepository(null, httpClient, gson, prefs, mappingManager),
                prefs = prefs,
                repoMappingManager = mappingManager
            )

            val installed = AppInstalled(
                name = "Fallback App",
                packageName = "com.example.fallback",
                version = "2.0.0",
                versionCode = 200L,
                installerPackageName = "org.fdroid.fdroid"
            )

            val preReleaseAlt = AppUpdate(
                name = "Fallback App",
                packageName = "com.example.fallback",
                version = "2.1.0-rc1",
                oldVersion = "2.0.0",
                versionCode = 211L,
                oldVersionCode = 200L,
                source = ApkMirrorSource,
                link = Link.Url("https://www.apkmirror.com/apk/example/2-1-0-rc1/"),
                installOrigin = InstallOrigin.FDROID
            )
            val stableLowerPriorityAlt = AppUpdate(
                name = "Fallback App",
                packageName = "com.example.fallback",
                version = "2.0.4",
                oldVersion = "2.0.0",
                versionCode = 204L,
                oldVersionCode = 200L,
                source = ApkMirrorSource,
                link = Link.Url("https://www.apkmirror.com/apk/example/2-0-4/"),
                installOrigin = InstallOrigin.FDROID
            )
            val stableHigherPriorityAlt = AppUpdate(
                name = "Fallback App",
                packageName = "com.example.fallback",
                version = "2.0.5",
                oldVersion = "2.0.0",
                versionCode = 205L,
                oldVersionCode = 200L,
                source = com.apkup.data.ui.FDroidSource,
                link = Link.Url("https://f-droid.org/repo/com.example.fallback_205.apk"),
                installOrigin = InstallOrigin.FDROID
            )
            val preReleasePrimary = AppUpdate(
                name = "Fallback App",
                packageName = "com.example.fallback",
                version = "2.1.0-beta.1",
                oldVersion = "2.0.0",
                versionCode = 210L,
                oldVersionCode = 200L,
                source = com.apkup.data.ui.GitHubSource,
                link = Link.Url("https://github.com/org/fallback/releases/download/v2.1.0-beta.1/app.apk"),
                installOrigin = InstallOrigin.FDROID,
                alternativeUpdates = listOf(preReleaseAlt, stableLowerPriorityAlt, stableHigherPriorityAlt)
            )

            updatesRepo.saveSnapshotToCache(
                result = UpdateCheckResult(
                    updates = listOf(preReleasePrimary),
                    successfulRequests = 1,
                    failedRequests = 0,
                    isChecking = false,
                    checkedApps = 1,
                    totalApps = 1
                ),
                timestampMillis = 1_730_761_200_000L
            )

            // User disables pre-releases after snapshot was saved
            prefs.includePreReleasesGlobal.put(false)

            val restoredWithInstalled = updatesRepo.restoreCachedResult(listOf(installed))
            org.junit.Assert.assertNotNull(restoredWithInstalled)
            val promoted = restoredWithInstalled!!.second.updates.single()
            assertEquals("2.0.5", promoted.version)
            assertEquals(com.apkup.data.ui.FDroidSource, promoted.source)
            assertEquals(2, promoted.alternativeUpdates.size)
            assertTrue(promoted.alternativeUpdates.none { it.version.contains("beta") || it.version.contains("rc") })
            assertEquals(listOf("2.0.5", "2.0.4"), promoted.alternativeUpdates.map { it.version })

            // Also verify null-installedApps restore path promotes the stable alternative and drops pre-releases
            val restoredWithoutInstalled = updatesRepo.restoreCachedResult(installedApps = null)
            org.junit.Assert.assertNotNull(restoredWithoutInstalled)
            val promotedNoInstalled = restoredWithoutInstalled!!.second.updates.single()
            assertEquals("2.0.5", promotedNoInstalled.version)
            assertTrue(promotedNoInstalled.alternativeUpdates.none { it.version.contains("beta") || it.version.contains("rc") })
        } finally {
            tempCacheDir.deleteRecursively()
        }
    }

    @Test
    fun runSourceChecksHandlesFlatMultiRepoFDroidPinningAlternativesPreReleasesAndUniqueHealthCount() = runBlocking {
        val prefs = com.apkup.prefs.Prefs(com.apkup.prefs.InMemoryPrefsBackend())
        prefs.includePreReleasesGlobal.put(false)
        val gson = com.google.gson.Gson()
        val httpClient = okhttp3.OkHttpClient()
        val tempCacheDir = java.nio.file.Files.createTempDirectory("apkup_multirepo_pipeline_test").toFile()
        try {
            val fakeContext = android.content.ContextWrapper(null)
            val mappingManager = com.apkup.repository.RepoMappingManager(context = null, prefs = prefs, gson = gson)
            val apkMirrorService = object : com.apkup.service.ApkMirrorService {
                override suspend fun appExists(
                    request: com.apkup.data.apkmirror.AppExistsRequest
                ): com.apkup.data.apkmirror.AppExistsResponse =
                    com.apkup.data.apkmirror.AppExistsResponse(_data = emptyList(), status = 200)
            }
            val updatesRepo = com.apkup.repository.UpdatesRepository(
                appsRepository = com.apkup.repository.AppsRepository(context = fakeContext, prefs = prefs),
                apkMirrorRepository = com.apkup.repository.ApkMirrorRepository(apkMirrorService, null, httpClient, prefs),
                playRepository = com.apkup.repository.PlayRepository(
                    fakeContext,
                    com.apkup.util.play.PlayHttpClient(okhttp3.Cache(tempCacheDir, 1024L * 1024L)),
                    gson,
                    prefs
                ),
                izzyOnDroidRepository = com.apkup.repository.IzzyOnDroidRepository(null, httpClient, gson, prefs, mappingManager),
                gitHubRepository = com.apkup.repository.GitHubRepository(null, httpClient, gson, prefs, mappingManager),
                gitLabRepository = com.apkup.repository.GitLabRepository(null, httpClient, gson, prefs, mappingManager),
                prefs = prefs,
                repoMappingManager = mappingManager
            )

            val newPipeSource = Source("NewPipe Repo", R.drawable.ic_izzy)
            val pinnedPkg = "org.example.pinned"
            val preReleasePkg = "org.example.prerelease"
            prefs.pinnedAppSources.put(mapOf(pinnedPkg to com.apkup.data.ui.SourcePriorityKeys.FDROID))

            val appsToCheck = listOf(
                AppInstalled(
                    name = "Pinned App",
                    packageName = pinnedPkg,
                    version = "1.0.0",
                    versionCode = 100L,
                    installerPackageName = "org.fdroid.fdroid"
                ),
                AppInstalled(
                    name = "PreRelease App",
                    packageName = preReleasePkg,
                    version = "1.0.0",
                    versionCode = 100L,
                    installerPackageName = "org.fdroid.fdroid"
                )
            )

            val fdroidPinnedCandidate = AppUpdate(
                name = "Pinned App",
                packageName = pinnedPkg,
                version = "2.0.0",
                oldVersion = "1.0.0",
                versionCode = 200L,
                oldVersionCode = 100L,
                source = com.apkup.data.ui.FDroidSource,
                link = Link.Url("https://f-droid.org/repo/pinned_200.apk"),
                installOrigin = InstallOrigin.FDROID
            )
            val newPipeHigherCandidate = AppUpdate(
                name = "Pinned App",
                packageName = pinnedPkg,
                version = "2.1.0",
                oldVersion = "1.0.0",
                versionCode = 210L,
                oldVersionCode = 100L,
                source = newPipeSource,
                link = Link.Url("https://archive.newpipe.net/fdroid/repo/pinned_210.apk"),
                installOrigin = InstallOrigin.FDROID
            )
            val githubCandidate = AppUpdate(
                name = "Pinned App",
                packageName = pinnedPkg,
                version = "2.2.0",
                oldVersion = "1.0.0",
                versionCode = 220L,
                oldVersionCode = 100L,
                source = com.apkup.data.ui.GitHubSource,
                link = Link.Url("https://github.com/example/pinned/releases/download/v2.2.0/app.apk"),
                installOrigin = InstallOrigin.FDROID
            )

            val blockedPreReleaseCandidate = AppUpdate(
                name = "PreRelease App",
                packageName = preReleasePkg,
                version = "3.0.0-beta.1",
                oldVersion = "1.0.0",
                versionCode = 300L,
                oldVersionCode = 100L,
                source = newPipeSource,
                link = Link.Url("https://archive.newpipe.net/fdroid/repo/pre_300.apk"),
                installOrigin = InstallOrigin.FDROID
            )
            val stableFDroidCandidate = AppUpdate(
                name = "PreRelease App",
                packageName = preReleasePkg,
                version = "2.0.0",
                oldVersion = "1.0.0",
                versionCode = 200L,
                oldVersionCode = 100L,
                source = com.apkup.data.ui.FDroidSource,
                link = Link.Url("https://f-droid.org/repo/pre_200.apk"),
                installOrigin = InstallOrigin.FDROID
            )

            val fdroidMultiRepoResult = SourceUpdateResult(
                updates = listOf(
                    fdroidPinnedCandidate,
                    newPipeHigherCandidate,
                    blockedPreReleaseCandidate,
                    stableFDroidCandidate
                ),
                successfulRequests = 2,
                failedRequests = 0
            )
            val githubResult = SourceUpdateResult(
                updates = listOf(githubCandidate),
                successfulRequests = 1,
                failedRequests = 0
            )

            val healthSourceName = "F-Droid / IzzyOnDroid (test-unique)"
            val emissions = mutableListOf<UpdateCheckResult<AppUpdate>>()
            updatesRepo.runSourceChecks(
                appsToCheck = appsToCheck,
                sourceChecks = listOf(
                    healthSourceName to { fdroidMultiRepoResult },
                    "GitHub" to { githubResult }
                ),
                emit = { emissions += it }
            )

            val finalUpdates = emissions.last().updates.associateBy { it.packageName }
            assertEquals(2, finalUpdates.size)

            // 1. Pinned FDROID wins over higher versionCode from NewPipe Repo and GitHub,
            //    and all 3 distinct sources remain in alternativeUpdates in deterministic priority order.
            val pinnedWinner = finalUpdates.getValue(pinnedPkg)
            assertEquals(com.apkup.data.ui.FDroidSource, pinnedWinner.source)
            assertEquals(200L, pinnedWinner.versionCode)
            assertEquals(
                listOf(com.apkup.data.ui.FDroidSource, newPipeSource, com.apkup.data.ui.GitHubSource),
                pinnedWinner.alternativeUpdates.map { it.source }
            )

            // 2. Blocked pre-release from one F-Droid repo is filtered out while stable F-Droid candidate survives.
            val stableWinner = finalUpdates.getValue(preReleasePkg)
            assertEquals(com.apkup.data.ui.FDroidSource, stableWinner.source)
            assertEquals("2.0.0", stableWinner.version)
            assertEquals(200L, stableWinner.versionCode)
            assertTrue(stableWinner.alternativeUpdates.isEmpty())

            // 3. Health outcome reports unique package count (2), not raw multi-repo candidate count (4).
            val healthEntry = com.apkup.util.SourceHealthTracker.entriesFlow.value[healthSourceName]
            org.junit.Assert.assertNotNull(healthEntry)
            assertEquals(2, healthEntry!!.lastFoundUpdates)
        } finally {
            tempCacheDir.deleteRecursively()
        }
    }

    @Test
    fun inactiveSourcesDoNotMaskCompleteFailureAndRecordSourceHealthIgnoresZeroZero() {
        com.apkup.util.SourceHealthTracker.clear()

        // Active source fails while inactive sources report 0/0 -> isCompleteFailure MUST be true
        val completeFailure = combineSourceResults(
            results = listOf(
                SourceUpdateResult<AppUpdate>(emptyList(), successfulRequests = 0, failedRequests = 1, failureSummary = "offline", sourceName = "Play"),
                SourceUpdateResult(emptyList(), successfulRequests = 0, failedRequests = 0, sourceName = "GitHub"),
                SourceUpdateResult(emptyList(), successfulRequests = 0, failedRequests = 0, sourceName = "Codeberg"),
                SourceUpdateResult(emptyList(), successfulRequests = 0, failedRequests = 0, sourceName = "Custom F-Droid")
            ),
            packageName = { it.packageName },
            versionCode = { it.versionCode },
            sourcePriority = { 0 }
        )
        assertTrue(completeFailure.hasFailures)
        assertTrue("Inactive 0/0 sources must not mask total failure", completeFailure.isCompleteFailure)

        // All sources inactive 0/0 without errors -> isCompleteFailure MUST be false
        val allInactive = combineSourceResults(
            results = listOf(
                SourceUpdateResult<AppUpdate>(emptyList(), successfulRequests = 0, failedRequests = 0, sourceName = "GitHub"),
                SourceUpdateResult(emptyList(), successfulRequests = 0, failedRequests = 0, sourceName = "GitLab")
            ),
            packageName = { it.packageName },
            versionCode = { it.versionCode },
            sourcePriority = { 0 }
        )
        assertFalse(allInactive.hasFailures)
        assertFalse(allInactive.isCompleteFailure)

        // recordSourceHealthOutcome ignores 0/0 no-op without recording success or clearing prior error
        val testSource = "GitHub (inactive-guard-test)"
        com.apkup.repository.recordSourceHealthOutcome(
            sourceName = testSource,
            result = SourceUpdateResult<AppUpdate>(emptyList(), successfulRequests = 0, failedRequests = 0),
            elapsedMs = 12L
        )
        assertFalse(
            "0/0 no-op must not register a synthetic health entry",
            com.apkup.util.SourceHealthTracker.entriesFlow.value.containsKey(testSource)
        )

        com.apkup.repository.recordSourceHealthOutcome(
            sourceName = testSource,
            result = SourceUpdateResult<AppUpdate>(emptyList(), successfulRequests = 0, failedRequests = 1, failureSummary = "timeout"),
            elapsedMs = 50L
        )
        assertTrue(com.apkup.util.SourceHealthTracker.entriesFlow.value[testSource]?.hasRecentError == true)

        com.apkup.repository.recordSourceHealthOutcome(
            sourceName = testSource,
            result = SourceUpdateResult<AppUpdate>(emptyList(), successfulRequests = 0, failedRequests = 0),
            elapsedMs = 5L
        )
        assertTrue(
            "Subsequent 0/0 no-op must not clear previous health error",
            com.apkup.util.SourceHealthTracker.entriesFlow.value[testSource]?.hasRecentError == true
        )
        com.apkup.util.SourceHealthTracker.clear()
    }

    @Test
    fun restoreCachedResultFiltersSystemAppsRemovedWatchlistAndMatchesLiveScanPrimaryComparator() {
        val prefs = com.apkup.prefs.Prefs(com.apkup.prefs.InMemoryPrefsBackend())
        prefs.showSystemApps.put(false)
        val gson = com.google.gson.Gson()
        val httpClient = okhttp3.OkHttpClient()
        val tempCacheDir = java.nio.file.Files.createTempDirectory("apkup_cache_restore_9").toFile()
        try {
            val fakeContext = android.content.ContextWrapper(null)
            val mappingManager = com.apkup.repository.RepoMappingManager(context = null, prefs = prefs, gson = gson)
            val apkMirrorService = object : com.apkup.service.ApkMirrorService {
                override suspend fun appExists(
                    request: com.apkup.data.apkmirror.AppExistsRequest
                ): com.apkup.data.apkmirror.AppExistsResponse =
                    com.apkup.data.apkmirror.AppExistsResponse(_data = emptyList(), status = 200)
            }
            val updatesRepo = com.apkup.repository.UpdatesRepository(
                appsRepository = com.apkup.repository.AppsRepository(context = fakeContext, prefs = prefs),
                apkMirrorRepository = com.apkup.repository.ApkMirrorRepository(apkMirrorService, null, httpClient, prefs),
                playRepository = com.apkup.repository.PlayRepository(
                    fakeContext,
                    com.apkup.util.play.PlayHttpClient(okhttp3.Cache(tempCacheDir, 1024L * 1024L)),
                    gson,
                    prefs
                ),
                izzyOnDroidRepository = com.apkup.repository.IzzyOnDroidRepository(null, httpClient, gson, prefs, mappingManager),
                gitHubRepository = com.apkup.repository.GitHubRepository(null, httpClient, gson, prefs, mappingManager),
                gitLabRepository = com.apkup.repository.GitLabRepository(null, httpClient, gson, prefs, mappingManager),
                prefs = prefs,
                repoMappingManager = mappingManager
            )

            val systemApp = AppInstalled(
                name = "System Tool",
                packageName = "com.android.sysapp",
                version = "1.0.0",
                versionCode = 10L,
                isSystemApp = true
            )
            val userApp = AppInstalled(
                name = "User App",
                packageName = "com.example.userapp",
                version = "1.0.0",
                versionCode = 100L,
                installerPackageName = "com.android.vending"
            )

            val sysUpdate = AppUpdate(
                name = "System Tool",
                packageName = "com.android.sysapp",
                version = "2.0.0",
                oldVersion = "1.0.0",
                versionCode = 20L,
                oldVersionCode = 10L,
                source = PlaySource,
                link = Link.Url("https://example.com/sys.apk")
            )
            val removedWatchedUpdate = AppUpdate(
                name = "Removed Watch",
                packageName = "com.example.removedwatch",
                version = "3.0.0",
                oldVersion = "",
                versionCode = 300L,
                oldVersionCode = -1L,
                source = com.apkup.data.ui.GitHubSource,
                link = Link.Url("https://github.com/org/watch/releases/download/v3.0.0/app.apk")
            )
            val playAltLowerVersion = AppUpdate(
                name = "User App",
                packageName = "com.example.userapp",
                version = "2.0.0",
                oldVersion = "1.0.0",
                versionCode = 200L,
                oldVersionCode = 100L,
                source = PlaySource,
                link = Link.Url("https://play.google.com/store/apps/details?id=com.example.userapp"),
                installOrigin = InstallOrigin.PLAY_STORE
            )
            val githubPrimaryHigherVersion = AppUpdate(
                name = "User App",
                packageName = "com.example.userapp",
                version = "2.1.0",
                oldVersion = "1.0.0",
                versionCode = 210L,
                oldVersionCode = 100L,
                source = com.apkup.data.ui.GitHubSource,
                link = Link.Url("https://github.com/org/userapp/releases/download/v2.1.0/app.apk"),
                installOrigin = InstallOrigin.PLAY_STORE,
                alternativeUpdates = listOf(playAltLowerVersion, )
            )

            updatesRepo.saveSnapshotToCache(
                result = UpdateCheckResult(
                    updates = listOf(sysUpdate, removedWatchedUpdate, githubPrimaryHigherVersion),
                    successfulRequests = 1,
                    failedRequests = 0,
                    totalApps = 3
                ),
                timestampMillis = 1_730_761_200_000L
            )

            // 1. With installedApps == null: removed watched app must be filtered out;
            //    unpinned GitHub (vCode 210) MUST stay primary over unpinned Play (vCode 200) matching live scan!
            val restoredNoInstalled = updatesRepo.restoreCachedResult(installedApps = null)!!.second.updates
            assertFalse(
                "Removed watched app must not survive restoreCachedResult(null)",
                restoredNoInstalled.any { it.packageName == "com.example.removedwatch" }
            )
            val userNoInstalled = restoredNoInstalled.single { it.packageName == "com.example.userapp" }
            assertEquals("Higher versionCode unpinned primary must match live scan", com.apkup.data.ui.GitHubSource, userNoInstalled.source)
            assertEquals(210L, userNoInstalled.versionCode)
            assertEquals(listOf(PlaySource, com.apkup.data.ui.GitHubSource), userNoInstalled.alternativeUpdates.map { it.source })

            // 2. With installedApps & showSystemApps=false: system app is filtered out
            val restoredWithInstalled = updatesRepo.restoreCachedResult(listOf(systemApp, userApp))!!.second.updates
            assertEquals(listOf("com.example.userapp"), restoredWithInstalled.map { it.packageName })
            assertEquals(com.apkup.data.ui.GitHubSource, restoredWithInstalled.single().source)

            // 3. When user pins PlaySource later, PlaySource IS promoted even though versionCode is lower (200 < 210)
            prefs.pinnedAppSources.put(mapOf("com.example.userapp" to com.apkup.data.ui.SourcePriorityKeys.PLAY))
            val restoredPinned = updatesRepo.restoreCachedResult(listOf(systemApp, userApp))!!.second.updates
            val pinnedWinner = restoredPinned.single { it.packageName == "com.example.userapp" }
            assertEquals("Pinned alternative source must be promoted to primary", PlaySource, pinnedWinner.source)
            assertEquals(200L, pinnedWinner.versionCode)

            // 4. With showSystemApps=true, system app is restored
            prefs.showSystemApps.put(true)
            val restoredWithSystem = updatesRepo.restoreCachedResult(listOf(systemApp, userApp))!!.second.updates
            assertTrue(restoredWithSystem.any { it.packageName == "com.android.sysapp" })
        } finally {
            tempCacheDir.deleteRecursively()
        }
    }

    @Test
    fun parseMinApiLevelHandlesModernFormatsAndRejectsInvalidMinorAndNegativeValues() {
        assertEquals(29, parseMinApiLevel("Android 10.0+"))
        assertEquals(30, parseMinApiLevel("Android 11.0+"))
        assertEquals(34, parseMinApiLevel("Android 14.0+"))
        assertEquals(35, parseMinApiLevel("Android 15.0+"))
        assertEquals(36, parseMinApiLevel("Android 16.0+"))
        assertEquals(37, parseMinApiLevel("Android 17.0+"))
        assertEquals(34, parseMinApiLevel("Android 14+ (API 34)"))
        assertEquals(29, parseMinApiLevel("Android 10+ (Q, API 29)"))
        assertEquals(34, parseMinApiLevel("API 34"))
        assertEquals(34, parseMinApiLevel("API: 34+"))
        assertEquals(32, parseMinApiLevel("Android 12.1+"))
        assertEquals(32, parseMinApiLevel("Android 12L+"))

        // Must NOT strip .1 or .2 on modern Android versions
        org.junit.Assert.assertNull(parseMinApiLevel("Android 14.1+"))
        org.junit.Assert.assertNull(parseMinApiLevel("Android 10.2+"))

        // Must reject negative numbers
        org.junit.Assert.assertNull(parseMinApiLevel("-1"))
        org.junit.Assert.assertNull(parseMinApiLevel("API -5"))
        org.junit.Assert.assertNull(parseMinApiLevel("Android -1"))
        org.junit.Assert.assertNull(parseMinApiLevel("Android 14 (API -34)"))
        org.junit.Assert.assertNull(parseMinApiLevel("Android Auto"))
    }

    @Test
    fun isCompatibleFormFactorRejectsAutomotiveStandaloneOnPhoneAndTv() {
        assertFalse(isCompatibleFormFactor(listOf("automotive_standalone"), isAndroidTv = false))
        assertFalse(isCompatibleFormFactor(listOf("automotive_standalone"), isAndroidTv = true))
        assertFalse(isCompatibleFormFactor(listOf("automotive_standalone", "leanback"), isAndroidTv = true))
        assertTrue(isCompatibleFormFactor(emptyList(), isAndroidTv = false))
    }

    private data class VersionCandidate(
        val packageName: String,
        val versionCode: Long,
        val priority: Int = 0
    )

    private data class SourceCandidate(
        val packageName: String,
        val versionCode: Long,
        val source: Source
    )
}


