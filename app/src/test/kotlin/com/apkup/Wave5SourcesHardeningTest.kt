package com.apkup

import android.content.Context
import android.content.ContextWrapper
import com.apkup.data.apkmirror.AppExistsResponse
import com.apkup.data.apkmirror.AppExistsResponseApk
import com.apkup.data.apkmirror.AppExistsResponseData
import com.apkup.data.apkmirror.AppExistsResponseRelease
import com.apkup.data.apkmirror.toAppUpdate
import com.apkup.data.fdroid.FDroidIndexEngine
import com.apkup.data.fdroid.FDroidRepoConfig
import com.apkup.data.fdroid.FDroidV2Index
import com.apkup.data.fdroid.getPreferredText
import com.apkup.data.fdroid.toIzzyIndexResponse
import com.apkup.data.izzy.IzzyPackageInfo
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.CustomFDroidRepo
import com.apkup.data.ui.Link
import com.apkup.data.ui.SourceUpdateResult
import com.apkup.data.ui.supportsMinApi
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.prefs.StoredPlaySession
import com.apkup.repository.ApkMirrorRepository
import com.apkup.repository.CustomFDroidReposRepository
import com.apkup.repository.IncompletePlayDeliveryException
import com.apkup.repository.IzzyOnDroidRepository
import com.apkup.repository.PlayRepository
import com.apkup.repository.executeWithPlayDeliveryRetry
import com.apkup.repository.recordSourceHealthOutcome
import com.apkup.repository.requestConcurrentBatches
import com.apkup.repository.requestWithUnauthorizedRetrySuspend
import com.apkup.repository.shouldBisectPlayBatchFailure
import com.apkup.repository.validatePlayDeliveryFiles
import com.apkup.service.ApkMirrorService
import com.apkup.util.ApkIntegrityVerifier
import com.apkup.util.SourceHealthTracker
import com.apkup.util.play.PlayHttpClient
import com.apkup.util.play.PlayStatusContext
import com.aurora.gplayapi.PlayException
import com.aurora.gplayapi.device.DeviceRegistry
import com.aurora.gplayapi.model.AppFile
import com.aurora.gplayapi.net.HttpMethod
import com.aurora.gplayapi.net.PlayRequest
import com.aurora.gplayapi.session.AnonymousSession
import com.aurora.gplayapi.session.PlaySession
import com.aurora.gplayapi.session.PlaySessions
import com.google.gson.Gson
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream

class Wave5SourcesHardeningTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val gson = Gson()
    private val fakeContext: Context = ContextWrapper(null)

    @Before
    fun setUp() {
        SourceHealthTracker.clear()
    }

    @After
    fun tearDown() {
        SourceHealthTracker.clear()
    }

    // =========================================================================
    // 1. PlayRepository.auth() Stored Session Hydration & PlayClient Adapter
    // =========================================================================

    @Test
    fun `PlayRepository auth hydrates valid stored session on cold start without minting`() = runBlocking {
        val now = AtomicLong(10_000_000L)
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            playAuthData.put(
                StoredPlaySession(
                    gsfId = "hydrated-gsf-id",
                    deviceConfigToken = "hydrated-device-token",
                    checkinConsistencyToken = "hydrated-consistency",
                    localeTag = Locale.US.toLanguageTag(),
                    mintedAtMillis = now.get() - 5 * 60_000L // 5 min old (< 1 hour)
                )
            )
        }
        val mintCalls = AtomicInteger(0)
        val fakeMinter = object : PlaySessions {
            override suspend fun session(): PlaySession {
                val n = mintCalls.incrementAndGet()
                return anonymousSession("minted-$n", Locale.US, now.get())
            }
        }
        val playHttpClient = PlayHttpClient(
            cache = Cache(tempFolder.newFolder("play_hydrate_cache"), 512L * 1024L),
            okHttpClientOverride = OkHttpClient()
        )
        val repo = PlayRepository(
            context = fakeContext,
            playHttpClient = playHttpClient,
            gson = gson,
            prefs = prefs,
            playSessionsOverride = fakeMinter,
            clockMillis = { now.get() },
            activeLocaleProvider = { Locale.US },
            deviceProfileOverride = DeviceRegistry.default
        )

        val session = repo.auth()
        assertEquals("hydrated-gsf-id", session.gsfId)
        assertEquals(0, mintCalls.get())

        // Concurrent cold calls on a fresh repo also avoid extra mints under sessionMutex
        val emptyPrefs = Prefs(InMemoryPrefsBackend())
        val coldMintCalls = AtomicInteger(0)
        val coldMintEntered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val releaseColdMint = kotlinx.coroutines.CompletableDeferred<Unit>()
        val allColdDispatched = kotlinx.coroutines.CompletableDeferred<Unit>()
        val coldDispatched = AtomicInteger(0)
        val coldRepo = PlayRepository(
            context = fakeContext,
            playHttpClient = playHttpClient,
            gson = gson,
            prefs = emptyPrefs,
            playSessionsOverride = object : PlaySessions {
                override suspend fun session(): PlaySession {
                    coldMintEntered.complete(Unit)
                    releaseColdMint.await()
                    val n = coldMintCalls.incrementAndGet()
                    return anonymousSession("cold-$n", Locale.US, now.get())
                }
            },
            clockMillis = { now.get() },
            activeLocaleProvider = { Locale.US },
            deviceProfileOverride = DeviceRegistry.default
        )

        val coldJobs = (1..12).map {
            async(Dispatchers.Default) {
                if (coldDispatched.incrementAndGet() == 12) {
                    allColdDispatched.complete(Unit)
                }
                coldRepo.auth()
            }
        }
        kotlinx.coroutines.withTimeout(5_000L) {
            coldMintEntered.await()
            allColdDispatched.await()
        }
        kotlinx.coroutines.yield()
        releaseColdMint.complete(Unit)
        val concurrentSessions = coldJobs.awaitAll()
        assertEquals(1, coldMintCalls.get())
        assertTrue(concurrentSessions.all { it.gsfId == "cold-1" })
        assertEquals("cold-1", emptyPrefs.playAuthData.get().gsfId)
    }

    @Test
    fun `PlayRepository auth remints on expiry, locale mismatch, corrupt JSON, and routes PlayClient via auth`() = runBlocking {
        val now = AtomicLong(100_000_000L)
        var activeLocale = Locale.US
        val mintCalls = AtomicInteger(0)
        val observedAcceptLanguages = mutableListOf<String?>()

        val mockOkHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                observedAcceptLanguages.add(chain.request().header("accept-language"))
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(ByteArray(0).toResponseBody("application/x-protobuf".toMediaType()))
                    .build()
            }
            .build()

        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            playAuthData.put(
                StoredPlaySession(
                    gsfId = "3c9c9a9b9f000000",
                    deviceConfigToken = "token-old",
                    checkinConsistencyToken = "c-old",
                    localeTag = Locale.US.toLanguageTag(),
                    mintedAtMillis = now.get() - PlayRepository.SESSION_CHECK_INTERVAL_MS - 1_000L
                )
            )
        }
        val playHttpClient = PlayHttpClient(
            cache = Cache(tempFolder.newFolder("play_expiry_cache"), 512L * 1024L),
            okHttpClientOverride = mockOkHttp
        )
        val repo = PlayRepository(
            context = fakeContext,
            playHttpClient = playHttpClient,
            gson = gson,
            prefs = prefs,
            playSessionsOverride = object : PlaySessions {
                override suspend fun session(): PlaySession {
                    val n = mintCalls.incrementAndGet()
                    return anonymousSession("3c9c9a9b9f00000$n", activeLocale, now.get())
                }
            },
            clockMillis = { now.get() },
            activeLocaleProvider = { activeLocale },
            deviceProfileOverride = DeviceRegistry.default
        )

        // 1. Expired stored session triggers 1 mint
        val s1 = repo.auth()
        assertEquals("3c9c9a9b9f000001", s1.gsfId)
        assertEquals(1, mintCalls.get())

        // 2. Switching locale invalidates reuse and mints for new locale
        activeLocale = Locale.GERMANY
        val s2 = repo.auth()
        assertEquals("3c9c9a9b9f000002", s2.gsfId)
        assertEquals(2, mintCalls.get())
        assertEquals(Locale.GERMANY.toLanguageTag(), prefs.playAuthData.get().localeTag)

        // 3. PlayClient uses auth() adapter without triggering DefaultPlaySessions checkin
        val result = repo.updates(
            listOf(
                AppInstalled(
                    name = "Test",
                    packageName = "com.example.playtest",
                    version = "1.0",
                    versionCode = 1L
                )
            )
        ).first()
        assertNull(result.failureSummary)
        assertEquals(1, result.successfulRequests)
        assertEquals(0, result.failedRequests)
        assertEquals(listOf("de-DE"), observedAcceptLanguages)
        // Still 2 mints (PlayClient did NOT mint a 3rd time)
        assertEquals(2, mintCalls.get())

        // 4. Refresh after server rejection clears stored session and mints S3
        val refreshed = repo.refreshAuthIfNeeded(s2)
        assertEquals("3c9c9a9b9f000003", refreshed.gsfId)
        assertEquals(3, mintCalls.get())
        assertEquals("3c9c9a9b9f000003", prefs.playAuthData.get().gsfId)

        // 5. Corrupt JSON in playAuthData resets cleanly and mints a fresh session
        val corruptBackend = InMemoryPrefsBackend().apply {
            putString("playAuthData", "{corrupt-json-payload")
        }
        val corruptPrefs = Prefs(corruptBackend)
        val corruptMints = AtomicInteger(0)
        val corruptRepo = PlayRepository(
            context = fakeContext,
            playHttpClient = playHttpClient,
            gson = gson,
            prefs = corruptPrefs,
            playSessionsOverride = object : PlaySessions {
                override suspend fun session(): PlaySession {
                    val n = corruptMints.incrementAndGet()
                    return anonymousSession("recovered-$n", Locale.US, now.get())
                }
            },
            clockMillis = { now.get() },
            activeLocaleProvider = { Locale.US },
            deviceProfileOverride = DeviceRegistry.default
        )
        val recovered = corruptRepo.auth()
        assertEquals("recovered-1", recovered.gsfId)
        assertEquals(1, corruptMints.get())
        assertEquals("recovered-1", corruptPrefs.playAuthData.get().gsfId)
    }

    @Test
    fun `PlayRepository auth expires in-memory session after TTL, invalidates anonymous session, and remints once under concurrency`() = runBlocking {
        val now = AtomicLong(10_000_000L)
        val prefs = Prefs(InMemoryPrefsBackend())
        val mintCalls = AtomicInteger(0)
        val invalidations = AtomicInteger(0)
        val playHttpClient = PlayHttpClient(
            cache = Cache(tempFolder.newFolder("play_ttl_cache"), 512L * 1024L),
            okHttpClientOverride = OkHttpClient()
        )
        val holdNextMint = java.util.concurrent.atomic.AtomicBoolean(false)
        val remintEntered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val releaseRemint = kotlinx.coroutines.CompletableDeferred<Unit>()
        val allRefreshDispatched = kotlinx.coroutines.CompletableDeferred<Unit>()
        val refreshDispatched = AtomicInteger(0)
        val repo = PlayRepository(
            context = fakeContext,
            playHttpClient = playHttpClient,
            gson = gson,
            prefs = prefs,
            playSessionsOverride = object : PlaySessions {
                override suspend fun session(): PlaySession {
                    if (holdNextMint.get()) {
                        remintEntered.complete(Unit)
                        releaseRemint.await()
                    }
                    val n = mintCalls.incrementAndGet()
                    return anonymousSession("ttl-session-$n", Locale.US, now.get())
                }
            },
            invalidateSessionOverride = { invalidations.incrementAndGet() },
            clockMillis = { now.get() },
            activeLocaleProvider = { Locale.US },
            deviceProfileOverride = DeviceRegistry.default
        )

        // Initial mint
        val s1 = repo.auth()
        assertEquals("ttl-session-1", s1.gsfId)
        assertEquals(1, mintCalls.get())
        val invalidationsAfterInit = invalidations.get()

        // Just before TTL expiry (1ms under 1 hour) -> still reuses in-memory session
        now.addAndGet(PlayRepository.SESSION_CHECK_INTERVAL_MS - 1L)
        val s1StillValid = repo.auth()
        assertEquals("ttl-session-1", s1StillValid.gsfId)
        assertEquals(1, mintCalls.get())
        assertEquals(invalidationsAfterInit, invalidations.get())

        // Exactly at TTL expiry (1 hour) -> invalidates and remints once even across concurrent callers
        now.addAndGet(1L)
        holdNextMint.set(true)
        val refreshJobs = (1..8).map {
            async(Dispatchers.Default) {
                if (refreshDispatched.incrementAndGet() == 8) {
                    allRefreshDispatched.complete(Unit)
                }
                repo.auth()
            }
        }
        kotlinx.coroutines.withTimeout(5_000L) {
            remintEntered.await()
            allRefreshDispatched.await()
        }
        kotlinx.coroutines.yield()
        releaseRemint.complete(Unit)
        val concurrentRefreshed = refreshJobs.awaitAll()
        assertEquals(2, mintCalls.get())
        assertEquals(invalidationsAfterInit + 1, invalidations.get())
        assertTrue(concurrentRefreshed.all { it.gsfId == "ttl-session-2" })
        assertEquals("ttl-session-2", prefs.playAuthData.get().gsfId)
    }

    @Test
    fun `PlayRepository auth rejects in-memory session with non-positive mintedAtMillis or clock rollback`() = runBlocking {
        val now = AtomicLong(50_000_000L)
        val prefs = Prefs(InMemoryPrefsBackend())
        val mintCalls = AtomicInteger(0)
        val invalidations = AtomicInteger(0)
        val playHttpClient = PlayHttpClient(
            cache = Cache(tempFolder.newFolder("play_clock_rollback_cache"), 512L * 1024L),
            okHttpClientOverride = OkHttpClient()
        )
        val repo = PlayRepository(
            context = fakeContext,
            playHttpClient = playHttpClient,
            gson = gson,
            prefs = prefs,
            playSessionsOverride = object : PlaySessions {
                override suspend fun session(): PlaySession {
                    val n = mintCalls.incrementAndGet()
                    val mintedAt = if (n == 1) 0L else now.get()
                    return anonymousSession("clock-session-$n", Locale.US, mintedAt)
                }
            },
            invalidateSessionOverride = { invalidations.incrementAndGet() },
            clockMillis = { now.get() },
            activeLocaleProvider = { Locale.US },
            deviceProfileOverride = DeviceRegistry.default
        )

        // First session has mintedAtMillis == 0L -> next call must reject and remint
        val s1 = repo.auth()
        assertEquals("clock-session-1", s1.gsfId)
        assertEquals(1, mintCalls.get())

        val s2 = repo.auth()
        assertEquals("clock-session-2", s2.gsfId)
        assertEquals(2, mintCalls.get())

        // Clock jumps backwards by 5 minutes -> negative age must reject and remint
        now.addAndGet(-5 * 60_000L)
        val invalidationsBeforeRollback = invalidations.get()
        val s3 = repo.auth()
        assertEquals("clock-session-3", s3.gsfId)
        assertEquals(3, mintCalls.get())
        assertEquals(invalidationsBeforeRollback + 1, invalidations.get())
    }

    @Test
    fun `PlayRepository auth updates DeviceProfile and invalidates anonymous session on locale switch`() = runBlocking {
        val now = AtomicLong(20_000_000L)
        var activeLocale: Locale = Locale.US
        val prefs = Prefs(InMemoryPrefsBackend())
        val mintCalls = AtomicInteger(0)
        val invalidations = AtomicInteger(0)
        val playHttpClient = PlayHttpClient(
            cache = Cache(tempFolder.newFolder("play_locale_switch_cache"), 512L * 1024L),
            okHttpClientOverride = OkHttpClient()
        )
        lateinit var repo: PlayRepository
        repo = PlayRepository(
            context = fakeContext,
            playHttpClient = playHttpClient,
            gson = gson,
            prefs = prefs,
            playSessionsOverride = object : PlaySessions {
                override suspend fun session(): PlaySession {
                    val n = mintCalls.incrementAndGet()
                    return AnonymousSession(
                        device = repo.deviceProfileFor(activeLocale),
                        locale = activeLocale,
                        additionalLocales = emptyList(),
                        gsfId = "locale-gsf-$n",
                        deviceConfigToken = "token-$n",
                        checkinConsistencyToken = "consistency-$n",
                        mintedAtMillis = now.get()
                    )
                }
            },
            invalidateSessionOverride = { invalidations.incrementAndGet() },
            clockMillis = { now.get() },
            activeLocaleProvider = { activeLocale },
            deviceProfileOverride = null
        )

        val usSession = repo.auth()
        assertEquals("locale-gsf-1", usSession.gsfId)
        assertEquals("en_US", usSession.device.property("Locales"))
        assertEquals(Locale.US.toLanguageTag(), prefs.playAuthData.get().localeTag)
        val invalidationsAfterUs = invalidations.get()

        // Switch to language-only German locale -> invalidates old session, normalizes DeviceProfile Locales to de_DE,en_US
        activeLocale = Locale.forLanguageTag("de")
        val deSession = repo.auth()
        assertEquals("locale-gsf-2", deSession.gsfId)
        assertEquals(2, mintCalls.get())
        assertEquals(invalidationsAfterUs + 1, invalidations.get())
        assertEquals("de_DE,en_US", deSession.device.property("Locales"))
        assertEquals(Locale.forLanguageTag("de").toLanguageTag(), prefs.playAuthData.get().localeTag)
    }

    // =========================================================================
    // 2. PlayHttpClient PlayStatusContext, Dynamic Refresh, Bisection, Delivery, Health
    // =========================================================================

    @Test
    fun `PlayHttpClient isolates HTTP status codes across concurrent Dispatchers IO coroutines`() = runBlocking {
        val overlapParties = minOf(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(2))
        val overlapBarrier = com.apkup.testutil.ConcurrencyBarrier(parties = overlapParties)
        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val code = chain.request().url.queryParameter("code")?.toInt() ?: 200
                // Deterministically overlap concurrent callers and yield so threads interleave
                overlapBarrier.arriveAndOverlap()
                if (code == 429) Thread.yield()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("HTTP $code")
                    .body(ByteArray(0).toResponseBody("application/octet-stream".toMediaType()))
                    .build()
            }
            .build()
        val playHttpClient = PlayHttpClient(
            cache = Cache(tempFolder.newFolder("play_status_cache"), 512L * 1024L),
            okHttpClientOverride = mockClient
        )

        val expectedCodes = (0 until 24).map { idx ->
            when (idx % 4) {
                0 -> 200
                1 -> 429
                2 -> 401
                else -> 503
            }
        }

        val observedCodes = expectedCodes.map { expected ->
            async(Dispatchers.Default) {
                val ctx = PlayStatusContext()
                withContext(ctx) {
                    val response = playHttpClient.execute(
                        PlayRequest(
                            url = "https://android.clients.google.com/fdfe/getItems",
                            method = HttpMethod.GET,
                            query = mapOf("code" to expected.toString())
                        )
                    )
                    assertEquals(expected, response.code)
                    assertEquals(expected, playHttpClient.currentResponseCode())
                    ctx.responseCode.get()
                }
            }
        }.awaitAll()

        assertEquals(expectedCodes, observedCodes)
    }

    @Test
    fun `requestWithUnauthorizedRetrySuspend reads current auth dynamically across multi-batch refreshes`() = runBlocking {
        var currentSession = "gsf-1"
        val refreshCount = AtomicInteger(0)

        suspend fun refreshIfNeeded(failed: String): String {
            if (currentSession != failed) return currentSession
            val next = refreshCount.incrementAndGet() + 1
            currentSession = "gsf-$next"
            return currentSession
        }

        // Batch 1 starts with gsf-1 -> 401 -> refreshes to gsf-2
        val b1 = requestWithUnauthorizedRetrySuspend(
            getAuth = { currentSession },
            responseCode = { if (currentSession == "gsf-1") 401 else 200 },
            refreshAuth = { failed -> refreshIfNeeded(failed) },
            request = { session ->
                if (session == "gsf-1") throw PlayException.Unauthorized(401, "expired")
                session
            }
        )
        assertEquals("gsf-2", b1)

        // Batch 2 dynamically reads gsf-2 -> later gets 429 -> refreshes to gsf-3!
        val b2 = requestWithUnauthorizedRetrySuspend(
            getAuth = { currentSession },
            responseCode = { if (currentSession == "gsf-2") 429 else 200 },
            refreshAuth = { failed -> refreshIfNeeded(failed) },
            request = { session ->
                if (session == "gsf-2") throw PlayException.RateLimited(429, "rate limited")
                session
            }
        )
        assertEquals("gsf-3", b2)
        assertEquals(2, refreshCount.get())
    }

    @Test
    fun `requestConcurrentBatches bisects 20-package protobuf poison batch but never bisects HTTP 429`() = runBlocking {
        val packages = (1..20).map { "com.example.pkg$it" }
        val poisonPkg = "com.example.pkg13"

        val bisectedResult = requestConcurrentBatches<String, String>(
            items = packages,
            batchSize = 20,
            concurrency = 1,
            shouldBisectFailure = { ex ->
                shouldBisectPlayBatchFailure(ex, responseCode = 200, cooldownActive = false)
            },
            request = { batch ->
                if (poisonPkg in batch) {
                    throw SimulatedInvalidProtocolBufferException("Bad protobuf payload")
                }
                batch
            }
        )
        assertEquals(19, bisectedResult.responses.size)
        assertFalse(poisonPkg in bisectedResult.responses)
        assertEquals(1, bisectedResult.failedRequests)
        assertTrue(bisectedResult.successfulRequests >= 1)

        // HTTP 429 must NEVER bisect
        assertFalse(shouldBisectPlayBatchFailure(PlayException.RateLimited(429, "429"), 429, cooldownActive = false))
        assertFalse(shouldBisectPlayBatchFailure(PlayException.ServerError(500, "500"), 500, cooldownActive = true))
        val attemptedBatchSizes = mutableListOf<Int>()
        val rateLimitedResult = requestConcurrentBatches<String, String>(
            items = packages,
            batchSize = 20,
            concurrency = 1,
            shouldBisectFailure = { ex ->
                shouldBisectPlayBatchFailure(ex, responseCode = 429, cooldownActive = false)
            },
            request = { batch ->
                attemptedBatchSizes += batch.size
                throw PlayException.RateLimited(429, "HTTP 429")
            }
        )
        assertEquals(listOf(20), attemptedBatchSizes)
        assertEquals(0, rateLimitedResult.successfulRequests)
        assertEquals(1, rateLimitedResult.failedRequests)
    }

    @Test
    fun `Play delivery validation rejects missing BASE or insecure URLs and retries once without cooldown`() {
        var attempts = 0
        var cooldownTriggered = false
        val validFiles = listOf(
            AppFile(name = "base.apk", url = "https://play.googleapis.com/download/base.apk", type = AppFile.Type.BASE),
            AppFile(name = "split.apk", url = "https://play.googleapis.com/download/split.apk", type = AppFile.Type.SPLIT)
        )

        // Attempt 1 returns only SPLIT (no BASE) -> retries once -> Attempt 2 succeeds
        val recovered = executeWithPlayDeliveryRetry(
            maxAttempts = 2,
            sleep = {},
            getAuth = { "auth-1" },
            refreshAuth = { "auth-2" },
            responseCode = { 200 },
            onCooldownEnforced = { cooldownTriggered = true },
            operation = {
                attempts++
                val files = if (attempts == 1) {
                    listOf(AppFile(name = "split.apk", url = "https://play.googleapis.com/split.apk", type = AppFile.Type.SPLIT))
                } else {
                    validFiles
                }
                validatePlayDeliveryFiles("com.example.app", files)
                files
            }
        )
        assertEquals(2, attempts)
        assertEquals(2, recovered.size)
        assertFalse(cooldownTriggered)

        // Cleartext HTTP URL fails after 2 attempts without activating Play cooldown
        var insecureAttempts = 0
        assertThrows(IncompletePlayDeliveryException::class.java) {
            executeWithPlayDeliveryRetry(
                maxAttempts = 2,
                sleep = {},
                getAuth = { "auth-1" },
                refreshAuth = { "auth-2" },
                responseCode = { 200 },
                onCooldownEnforced = { cooldownTriggered = true },
                operation = {
                    insecureAttempts++
                    val bad = listOf(
                        AppFile(name = "base.apk", url = "http://insecure.example/base.apk", type = AppFile.Type.BASE)
                    )
                    validatePlayDeliveryFiles("com.example.app", bad)
                    bad
                }
            )
        }
        assertEquals(2, insecureAttempts)
        assertFalse(cooldownTriggered)
    }

    @Test
    fun `UpdatesRepository records error on partial failures even when failureSummary is null`() {
        recordSourceHealthOutcome(
            sourceName = "Google Play",
            result = SourceUpdateResult<Any>(
                updates = emptyList(),
                successfulRequests = 2,
                failedRequests = 1,
                failureSummary = null
            ),
            elapsedMs = 250L,
            nowMillis = 5_000L
        )
        val entry = SourceHealthTracker.entriesFlow.value["Google Play"]
        assertNotNull(entry)
        assertTrue(entry!!.hasRecentError)
        assertTrue(entry.lastErrorMessage.contains("1"))
        assertEquals(0L, entry.lastSuccessMillis)
    }

    // =========================================================================
    // 3. F-Droid V2 Diff Single-Pass Merge & App-Map Reuse
    // =========================================================================

    @Test
    fun `streamApplyV2DiffPatch hashes base with trailing whitespace and matches streamParseV2IndexFile`() {
        val dir = tempFolder.newFolder("v2_diff_single_pass")
        val baseFile = File(dir, "index-v2.json")
        val diffFile = File(dir, "diff-v2.json")
        val outFile = File(dir, "patched.json")

        baseFile.writeText(
            """
            {
              "repo": {
                "timestamp": 1700001000000,
                "version": 20002,
                "name": {"en-US": "Base Repo"},
                "customExtra": "preserved"
              },
              "packages": {
                "com.example.keep": {
                  "metadata": {"name": {"en-US": "Keep App"}, "unknownTag": 42},
                  "versions": {
                    "v1": {
                      "file": {"name": "/keep_1.apk", "sha256": "${"1".repeat(64)}", "size": 100},
                      "manifest": {"versionName": "1.0", "versionCode": 1}
                    }
                  }
                },
                "com.example.update": {
                  "metadata": {"name": {"en-US": "Update App"}, "summary": {"en-US": "Old"}},
                  "versions": {
                    "v1": {
                      "file": {"name": "/up_1.apk", "sha256": "${"2".repeat(64)}", "size": 100},
                      "manifest": {"versionName": "1.0", "versionCode": 1}
                    }
                  }
                },
                "com.example.drop": {
                  "metadata": {"name": {"en-US": "Drop App"}},
                  "versions": {}
                }
              }
            }
            """.trimIndent() + "\n   \n\t ",
            Charsets.UTF_8
        )

        diffFile.writeText(
            """
            {
              "repo": {"timestamp": 1700002000000},
              "packages": {
                "com.example.update": {
                  "metadata": {"summary": {"en-US": "New"}},
                  "versions": {
                    "v1": null,
                    "v2": {
                      "file": {"name": "/up_2.apk", "sha256": "${"3".repeat(64)}", "size": 200},
                      "manifest": {"versionName": "2.0", "versionCode": 2}
                    }
                  }
                },
                "com.example.drop": null,
                "com.example.added": {
                  "metadata": {"name": {"en-US": "Added App"}},
                  "versions": {
                    "v3": {
                      "file": {"name": "/add_3.apk", "sha256": "${"4".repeat(64)}", "size": 300},
                      "manifest": {"versionName": "3.0", "versionCode": 3}
                    }
                  }
                }
              }
            }
            """.trimIndent(),
            Charsets.UTF_8
        )

        val expectedBaseSha = ApkIntegrityVerifier.computeFileSha256(baseFile)
        val filteredPackages = setOf("com.example.keep", "com.example.update", "com.example.added")
        val result = FDroidIndexEngine.streamApplyV2DiffPatch(
            baseIndexFile = baseFile,
            diffFile = diffFile,
            outputFile = outFile,
            gson = gson,
            installedPackages = filteredPackages,
            preferredLocale = Locale.US
        )
        val expectedOutSha = ApkIntegrityVerifier.computeFileSha256(outFile)

        assertEquals(expectedBaseSha, result.baseSha256)
        assertEquals(expectedOutSha, result.outputSha256)

        val fullParsed = FDroidIndexEngine.streamParseV2IndexFile(outFile, filteredPackages, gson, Locale.US)
        assertEquals(fullParsed.repo, result.index.repo)
        assertEquals(fullParsed.apps.toSet(), result.index.apps.toSet())
        assertEquals(fullParsed.packages, result.index.packages)

        // Unknown fields in untouched package preserved in output JSON
        val outTree = JsonParser.parseString(outFile.readText()).asJsonObject
        assertEquals(
            42,
            outTree.getAsJsonObject("packages")
                .getAsJsonObject("com.example.keep")
                .getAsJsonObject("metadata")
                .get("unknownTag").asInt
        )
    }

    @Test
    fun `IzzyOnDroidRepository falls back to full index when local V2 base file hash mismatches during diff`() = runBlocking {
        val workDir = tempFolder.newFolder("v2_diff_fallback")
        val certKp = generateSigningCert("v2diff", workDir)
        val cacheDir = tempFolder.newFolder("v2_diff_cache")
        val prefs = Prefs(InMemoryPrefsBackend())

        val fullV2Json = """
            {
              "repo": {"timestamp": 1700002000000, "version": 20002, "name": {"en-US": "Diff Fallback Repo"}},
              "packages": {
                "com.example.diffapp": {
                  "metadata": {"name": {"en-US": "Diff App"}},
                  "versions": {
                    "v2": {
                      "file": {"name": "/diff_2.apk", "sha256": "${"a".repeat(64)}", "size": 1234},
                      "manifest": {
                        "versionName": "2.0.0",
                        "versionCode": 20,
                        "signer": {"sha256": ["${"b".repeat(64)}"]}
                      }
                    }
                  }
                }
              }
            }
        """.trimIndent()
        val fullV2Sha = sha256Hex(fullV2Json.toByteArray(Charsets.UTF_8))
        val diffJson = """{"repo":{"timestamp":1700002000000}}"""
        val diffSha = sha256Hex(diffJson.toByteArray(Charsets.UTF_8))

        val entryJson = """
            {
              "timestamp": 1700002000000,
              "version": 20002,
              "index": {"name": "/index-v2.json", "sha256": "$fullV2Sha", "size": ${fullV2Json.length}},
              "diffs": {"1700001000000": {"name": "/diff/1700001000000.json", "sha256": "$diffSha", "size": ${diffJson.length}}}
            }
        """.trimIndent()
        val entryJarBytes = buildSignedJar(certKp, "entry.json", entryJson, workDir)

        // Seed corrupted local index-v2.json whose actual hash != expectedLocalSha in index.meta
        File(cacheDir, "index-v2.json").writeText("""{"corrupt":"base"}""")
        File(cacheDir, "index.meta").writeText("etag-1\n\n${"c".repeat(64)}\nv2\n${"c".repeat(64)}\n1700001000000")

        var fullIndexRequested = false
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val path = chain.request().url.encodedPath
                when {
                    path.endsWith("/entry.jar") -> byteResponse(chain.request(), 200, entryJarBytes)
                    path.endsWith("/diff/1700001000000.json") -> textResponse(chain.request(), 200, diffJson)
                    path.endsWith("/index-v2.json") -> {
                        fullIndexRequested = true
                        textResponse(chain.request(), 200, fullV2Json)
                    }
                    else -> textResponse(chain.request(), 404, "")
                }
            }
            .build()

        val repo = IzzyOnDroidRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            cacheDirectory = cacheDir,
            repoBaseUrl = "https://repo.example.org/fdroid/repo",
            repoFingerprint = certKp.fingerprint
        )

        val result = repo.updates(
            listOf(
                AppInstalled(
                    name = "Diff App",
                    packageName = "com.example.diffapp",
                    version = "1.0.0",
                    versionCode = 10L,
                    signatureSha256 = "b".repeat(64)
                )
            )
        ).first()

        assertTrue("Full index-v2.json must be fetched after local base SHA mismatch", fullIndexRequested)
        assertEquals(1, result.updates.size)
        assertEquals(20L, result.updates.single().versionCode)
        assertFalse(File(cacheDir, "index-v2.patched.tmp").exists())
        assertEquals(fullV2Sha, ApkIntegrityVerifier.computeFileSha256(File(cacheDir, "index-v2.json")))
    }

    // =========================================================================
    // 4. Defensive Gson Deserialization & Atomic Cache / HTTP 304 Recovery
    // =========================================================================

    @Test
    fun `streamParseV2IndexFile and streamParseV1IndexFile isolate null and malformed entries`() {
        val dir = tempFolder.newFolder("defensive_fdroid_parse")
        val v2File = File(dir, "index-v2.json")
        v2File.writeText(
            """
            {
              "repo": {"timestamp": 1700000000000, "name": null},
              "packages": {
                "com.example.broken": {
                  "metadata": null,
                  "versions": "invalid-type-instead-of-object"
                },
                "com.example.nullfields": {
                  "metadata": {"name": {"en-US": "Null Fields App"}, "categories": [null, "Tools"]},
                  "versions": {
                    "nullVer": null,
                    "missingFileName": {
                      "file": {"name": null, "sha256": "${"a".repeat(64)}"},
                      "manifest": {"versionName": "1.0", "versionCode": 1}
                    },
                    "missingVersionName": {
                      "file": {"name": "/bad.apk", "sha256": "${"a".repeat(64)}"},
                      "manifest": {"versionName": null, "versionCode": 2}
                    },
                    "validVer": {
                      "file": {"name": "/good_5.apk", "sha256": "${"d".repeat(64)}", "size": 500},
                      "manifest": {
                        "versionName": "5.0",
                        "versionCode": 5,
                        "nativecode": [null, "arm64-v8a"]
                      }
                    }
                  }
                }
              }
            }
            """.trimIndent()
        )

        val v2Parsed = FDroidIndexEngine.streamParseV2IndexFile(
            file = v2File,
            installedPackages = setOf("com.example.broken", "com.example.nullfields"),
            gson = gson,
            preferredLocale = Locale.US
        )
        assertNull(v2Parsed.packages["com.example.broken"])
        val v2Versions = v2Parsed.packages["com.example.nullfields"]
        assertNotNull(v2Versions)
        assertEquals(1, v2Versions!!.size)
        assertEquals("good_5.apk", v2Versions.single().apkName)
        assertEquals(listOf("arm64-v8a"), v2Versions.single().nativecode)

        val v1File = File(dir, "index-v1.json")
        v1File.writeText(
            """
            {
              "repo": {"timestamp": 1700000000000, "name": null},
              "apps": [
                null,
                {"packageName": null, "name": null},
                {"packageName": "com.example.other", "name": "Other"},
                {"packageName": "com.example.v1app", "name": null, "summary": null}
              ],
              "packages": {
                "com.example.v1app": [
                  null,
                  {"versionName": null, "apkName": null, "hash": null, "signer": null, "versionCode": 1},
                  {"versionName": "2.0", "apkName": "v1_2.apk", "hash": "${"e".repeat(64)}", "signer": "${"f".repeat(64)}", "versionCode": 2}
                ]
              }
            }
            """.trimIndent()
        )

        val v1Parsed = FDroidIndexEngine.streamParseV1IndexFile(
            file = v1File,
            installedPackages = setOf("com.example.v1app"),
            gson = gson
        )
        assertEquals("", v1Parsed.repo?.name)
        assertEquals(1, v1Parsed.apps.size)
        assertEquals("", v1Parsed.apps.single().name)
        assertEquals(2, v1Parsed.packages["com.example.v1app"]?.size)
        assertEquals("", v1Parsed.packages["com.example.v1app"]?.first()?.versionName)
    }

    @Test
    fun `streamParseV1IndexFile streams apps with arbitrary field order, malformed types, numeric suggestedVersionCode, and null installedPackages`() {
        val dir = tempFolder.newFolder("v1_apps_streaming_edge_cases")
        val v1File = File(dir, "index-v1.json")
        v1File.writeText(
            """
            {
              "repo": {"timestamp": 1700000000000, "name": "Edge Case Repo"},
              "apps": [
                null,
                "not-an-object",
                12345,
                true,
                ["nested", "array"],
                {"name": "Missing Package Name", "summary": "Should be ignored"},
                {"packageName": "   ", "name": "Blank Package Name"},
                {
                  "packageName": "com.example.uninstalled",
                  "name": "Uninstalled App",
                  "localized": {
                    "en-US": {"description": "${"X".repeat(2048)}", "whatsNew": "Ignored"},
                    "de-DE": {"description": "${"Y".repeat(2048)}"}
                  },
                  "categories": ["Games"]
                },
                {
                  "localized": {
                    "en-US": {"name": "Localized Name", "description": "${"Z".repeat(4096)}", "phoneScreenshots": ["1.png", "2.png"]},
                    "fr-FR": {"description": "Bonjour"}
                  },
                  "name": "Late Package App",
                  "summary": "Summary before packageName",
                  "description": "Full description",
                  "icon": "late.png",
                  "authorName": "Author A",
                  "categories": [null, "Tools", {"bad": true}, "Utilities", 42],
                  "sourceCode": "  https://example.org/late-src  ",
                  "suggestedVersionCode": 20250101,
                  "unknownNested": {"a": [1, 2, {"b": "c"}]},
                  "packageName": "com.example.latepkg"
                },
                {
                  "packageName": "com.example.malformedfields",
                  "name": {"unexpected": "object"},
                  "summary": ["unexpected", "array"],
                  "description": null,
                  "icon": 123,
                  "authorName": true,
                  "categories": "not-an-array",
                  "source": "https://example.org/alt-source",
                  "suggestedVersionCode": "  99  "
                },
                {
                  "packageName": "com.example.nullsuggested",
                  "name": "Null Suggested",
                  "categories": null,
                  "sourceCode": "   ",
                  "suggestedVersionCode": {"bad": 1}
                }
              ],
              "packages": {
                "com.example.latepkg": [
                  {"versionName": "1.0", "apkName": "late.apk", "hash": "${"a".repeat(64)}", "signer": "${"b".repeat(64)}", "versionCode": 20250101}
                ]
              }
            }
            """.trimIndent()
        )

        // Filtered query: should match latepkg (with packageName at the end) and malformedfields
        val filtered = FDroidIndexEngine.streamParseV1IndexFile(
            file = v1File,
            installedPackages = setOf("com.example.latepkg", "com.example.malformedfields", "com.example.nullsuggested"),
            gson = gson
        )
        assertEquals(3, filtered.apps.size)

        val lateApp = filtered.apps.first { it.packageName == "com.example.latepkg" }
        assertEquals("Late Package App", lateApp.name)
        assertEquals("Summary before packageName", lateApp.summary)
        assertEquals("Full description", lateApp.description)
        assertEquals("late.png", lateApp.icon)
        assertEquals("Author A", lateApp.authorName)
        assertEquals(listOf("Tools", "Utilities", "42"), lateApp.categories)
        assertEquals("https://example.org/late-src", lateApp.source)
        assertEquals("20250101", lateApp.suggestedVersionCode)
        assertNull(lateApp.whatsNew)

        val malformedApp = filtered.apps.first { it.packageName == "com.example.malformedfields" }
        assertEquals("", malformedApp.name)
        assertEquals("", malformedApp.summary)
        assertEquals("", malformedApp.description)
        assertEquals("123", malformedApp.icon)
        assertEquals("true", malformedApp.authorName)
        assertEquals(emptyList<String>(), malformedApp.categories)
        assertEquals("https://example.org/alt-source", malformedApp.source)
        assertEquals("99", malformedApp.suggestedVersionCode)
        assertNull(malformedApp.whatsNew)

        val nullSuggestedApp = filtered.apps.first { it.packageName == "com.example.nullsuggested" }
        assertEquals("Null Suggested", nullSuggestedApp.name)
        assertEquals(emptyList<String>(), nullSuggestedApp.categories)
        assertNull(nullSuggestedApp.source)
        assertNull(nullSuggestedApp.suggestedVersionCode)
        assertNull(nullSuggestedApp.whatsNew)

        // Unfiltered query (installedPackages == null): should include all 4 valid apps including com.example.uninstalled
        val unfiltered = FDroidIndexEngine.streamParseV1IndexFile(
            file = v1File,
            installedPackages = null,
            gson = gson,
            preferredLocale = Locale.US
        )
        assertEquals(
            setOf(
                "com.example.uninstalled",
                "com.example.latepkg",
                "com.example.malformedfields",
                "com.example.nullsuggested"
            ),
            unfiltered.apps.map { it.packageName }.toSet()
        )
        val unfilteredApp = unfiltered.apps.first { it.packageName == "com.example.uninstalled" }
        assertEquals("Ignored", unfilteredApp.whatsNew)
    }

    @Test
    fun `HTTP 304 self-heals corrupt V2 cache with one unconditional retry and preserves prior cache on rollback`() = runBlocking {
        val workDir = tempFolder.newFolder("v2_304_heal")
        val certKp = generateSigningCert("v2heal", workDir)
        val cacheDir = tempFolder.newFolder("v2_304_cache")
        val prefs = Prefs(InMemoryPrefsBackend())

        val validV2Json = """
            {
              "repo": {"timestamp": 1700005000000, "version": 20002, "name": {"en-US": "Healthy Repo"}},
              "packages": {
                "com.example.heal": {
                  "metadata": {"name": {"en-US": "Heal App"}},
                  "versions": {
                    "v5": {
                      "file": {"name": "/heal_5.apk", "sha256": "${"a".repeat(64)}", "size": 999},
                      "manifest": {"versionName": "5.0", "versionCode": 50, "signer": {"sha256": ["${"b".repeat(64)}"]}}
                    }
                  }
                }
              }
            }
        """.trimIndent()
        val validSha = sha256Hex(validV2Json.toByteArray(Charsets.UTF_8))
        val entryJson = """
            {
              "timestamp": 1700005000000,
              "version": 20002,
              "index": {"name": "/index-v2.json", "sha256": "$validSha", "size": ${validV2Json.length}}
            }
        """.trimIndent()
        val entryJar = buildSignedJar(certKp, "entry.json", entryJson, workDir)

        // Seed corrupted local cache whose hash mismatches index.meta
        File(cacheDir, "index-v2.json").writeText("CORRUPT_CACHE")
        File(cacheDir, "index.meta").writeText("\"etag-old\"\nMon, 01 Jan 2024 00:00:00 GMT\n$validSha\nv2\n$validSha\n1700004000000")

        val entryCalls = AtomicInteger(0)
        var serveRollback = false
        val rollbackJson = """{"repo":{"timestamp":1700001000000},"packages":{}}"""
        val rollbackSha = sha256Hex(rollbackJson.toByteArray(Charsets.UTF_8))
        val rollbackEntryJar = buildSignedJar(
            certKp,
            "entry.json",
            """{"timestamp":1700006000000,"version":20002,"index":{"name":"/index-v2.json","sha256":"$rollbackSha","size":${rollbackJson.length}}}""",
            workDir
        )

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    path.endsWith("/entry.jar") -> {
                        val callNum = entryCalls.incrementAndGet()
                        if (serveRollback) {
                            byteResponse(req, 200, rollbackEntryJar, "etag-rb")
                        } else if (callNum == 1 && req.header("If-None-Match") == "\"etag-old\"") {
                            textResponse(req, 304, "")
                        } else {
                            assertNull("Retry must strip If-None-Match", req.header("If-None-Match"))
                            assertNull("Retry must strip If-Modified-Since", req.header("If-Modified-Since"))
                            byteResponse(req, 200, entryJar, "\"etag-new\"")
                        }
                    }
                    path.endsWith("/index-v2.json") -> {
                        textResponse(req, 200, if (serveRollback) rollbackJson else validV2Json)
                    }
                    else -> textResponse(req, 404, "")
                }
            }
            .build()

        val repo = IzzyOnDroidRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            cacheDirectory = cacheDir,
            repoBaseUrl = "https://heal.example.org/fdroid/repo",
            repoFingerprint = certKp.fingerprint
        )

        val installed = listOf(
            AppInstalled(
                name = "Heal App",
                packageName = "com.example.heal",
                version = "1.0",
                versionCode = 1L,
                signatureSha256 = "b".repeat(64)
            )
        )

        val healedResult = repo.updates(installed).first()
        assertEquals(2, entryCalls.get())
        assertEquals(1, healedResult.updates.size)
        assertEquals(50L, healedResult.updates.single().versionCode)
        assertEquals(validSha, ApkIntegrityVerifier.computeFileSha256(File(cacheDir, "index-v2.json")))

        // Now force a rollback download (inner index timestamp 1700001000000 < recorded 1700005000000)
        // Must throw SecurityException (via failureSummary) AND preserve valid cached index-v2.json + index.meta!
        repo.invalidateMemoryCache()
        serveRollback = true
        val rbResult = repo.updates(installed).first()
        assertEquals(0, rbResult.updates.size)
        assertTrue(rbResult.failedRequests >= 1)
        assertEquals(validSha, ApkIntegrityVerifier.computeFileSha256(File(cacheDir, "index-v2.json")))
    }

    @Test
    fun `HTTP 304 self-heals corrupt V1 cache with one unconditional retry and preserves prior cache on rollback`() = runBlocking {
        val workDir = tempFolder.newFolder("v1_304_heal")
        val certKp = generateSigningCert("v1heal", workDir)
        val cacheDir = tempFolder.newFolder("v1_304_cache")
        val prefs = Prefs(InMemoryPrefsBackend())

        val validV1Json = """
            {
              "repo": {"timestamp": 1700005000000, "name": "Healthy V1 Repo"},
              "packages": {
                "com.example.healv1": [
                  {
                    "apkName": "healv1_5.apk",
                    "versionName": "5.0",
                    "versionCode": 50,
                    "hash": "${"a".repeat(64)}",
                    "hashType": "sha256",
                    "signer": "${"b".repeat(64)}"
                  }
                ]
              }
            }
        """.trimIndent()
        val validSha = sha256Hex(validV1Json.toByteArray(Charsets.UTF_8))
        val validJar = buildSignedJar(certKp, "index-v1.json", validV1Json, workDir)
        val rollbackJar = buildSignedJar(certKp, "index-v1.json", """{"repo":{"timestamp":1700001000000},"packages":{}}""", workDir)

        File(cacheDir, "index-v1.json").writeText("CORRUPT_V1_CACHE")
        File(cacheDir, "index.meta").writeText("\"v1-etag\"\n\n$validSha\nv1\n$validSha\n1700004000000")

        val jarCalls = AtomicInteger(0)
        var serveRollback = false
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    path.endsWith("/entry.jar") -> textResponse(req, 404, "")
                    path.endsWith("/index-v1.jar") -> {
                        val callNum = jarCalls.incrementAndGet()
                        if (serveRollback) {
                            byteResponse(req, 200, rollbackJar, "\"v1-rb\"")
                        } else if (callNum == 1 && req.header("If-None-Match") == "\"v1-etag\"") {
                            textResponse(req, 304, "")
                        } else {
                            assertNull("V1 retry must strip If-None-Match", req.header("If-None-Match"))
                            byteResponse(req, 200, validJar, "\"v1-new\"")
                        }
                    }
                    else -> textResponse(req, 404, "")
                }
            }
            .build()

        val repo = IzzyOnDroidRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            cacheDirectory = cacheDir,
            repoBaseUrl = "https://v1heal.example.org/fdroid/repo",
            repoFingerprint = certKp.fingerprint
        )

        val installed = listOf(
            AppInstalled(
                name = "Heal V1 App",
                packageName = "com.example.healv1",
                version = "1.0",
                versionCode = 1L,
                signatureSha256 = "b".repeat(64)
            )
        )

        val healedResult = repo.updates(installed).first()
        assertEquals(2, jarCalls.get())
        assertEquals(1, healedResult.updates.size)
        assertEquals(50L, healedResult.updates.single().versionCode)
        assertEquals(validSha, ApkIntegrityVerifier.computeFileSha256(File(cacheDir, "index-v1.json")))

        repo.invalidateMemoryCache()
        serveRollback = true
        val rbResult = repo.updates(installed).first()
        assertEquals(0, rbResult.updates.size)
        assertTrue(rbResult.failedRequests >= 1)
        assertEquals(validSha, ApkIntegrityVerifier.computeFileSha256(File(cacheDir, "index-v1.json")))
    }

    @Test
    fun `V1 HTTP 503 preserves verified disk cache and falls back to cached index`() = runBlocking {
        val workDir = tempFolder.newFolder("v1_503_work")
        val certKp = generateSigningCert("v1503", workDir)
        val cacheDir = tempFolder.newFolder("v1_503_cache")
        val prefs = Prefs(InMemoryPrefsBackend())

        val validV1Json = """
            {
              "repo": {"timestamp": 1700005000000, "name": "Mirror V1 Repo"},
              "packages": {
                "com.example.v1cache": [
                  {
                    "apkName": "v1cache_5.apk",
                    "versionName": "5.0",
                    "versionCode": 50,
                    "hash": "${"a".repeat(64)}",
                    "hashType": "sha256",
                    "signer": "${"b".repeat(64)}"
                  }
                ]
              }
            }
        """.trimIndent()
        val validSha = sha256Hex(validV1Json.toByteArray(Charsets.UTF_8))
        val validJar = buildSignedJar(certKp, "index-v1.json", validV1Json, workDir)

        var serveOutage = false
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    path.endsWith("/entry.jar") -> textResponse(req, 404, "")
                    path.endsWith("/index-v1.jar") -> {
                        if (serveOutage) {
                            textResponse(req, 503, "Service Unavailable")
                        } else {
                            byteResponse(req, 200, validJar, "\"v1-ok\"")
                        }
                    }
                    else -> textResponse(req, 404, "")
                }
            }
            .build()

        val repo = IzzyOnDroidRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            cacheDirectory = cacheDir,
            repoBaseUrl = "https://v1outage.example.org/fdroid/repo",
            repoFingerprint = certKp.fingerprint
        )

        val installed = listOf(
            AppInstalled(
                name = "V1 Cache App",
                packageName = "com.example.v1cache",
                version = "1.0",
                versionCode = 1L,
                signatureSha256 = "b".repeat(64)
            )
        )

        val initialResult = repo.updates(installed).first()
        assertEquals(1, initialResult.updates.size)
        assertEquals(50L, initialResult.updates.single().versionCode)
        assertEquals(validSha, ApkIntegrityVerifier.computeFileSha256(File(cacheDir, "index-v1.json")))

        // Mirror returns HTTP 503: verified index-v1.json must be preserved and served via disk cache fallback
        repo.invalidateMemoryCache()
        serveOutage = true
        val fallbackResult = repo.updates(installed).first()
        assertEquals(0, fallbackResult.failedRequests)
        assertEquals(1, fallbackResult.updates.size)
        assertEquals(50L, fallbackResult.updates.single().versionCode)
        assertTrue(File(cacheDir, "index-v1.json").isFile)
        assertEquals(validSha, ApkIntegrityVerifier.computeFileSha256(File(cacheDir, "index-v1.json")))
    }

    @Test
    fun `V2 download failure defers timestamp persistence and allows slightly older V1 fallback`() = runBlocking {
        val workDir = tempFolder.newFolder("v2_fail_v1_fallback")
        val certKp = generateSigningCert("v2failv1", workDir)
        val cacheDir = tempFolder.newFolder("v2_fail_v1_cache")
        val prefs = Prefs(InMemoryPrefsBackend())

        val v2DummySha = "c".repeat(64)
        val entryJson = """
            {
              "timestamp": 1700005000000,
              "version": 20002,
              "index": {"name": "/index-v2.json", "sha256": "$v2DummySha", "size": 1234}
            }
        """.trimIndent()
        val entryJar = buildSignedJar(certKp, "entry.json", entryJson, workDir)

        val v1Json = """
            {
              "repo": {"timestamp": 1700004000000, "name": "Fallback V1 Repo"},
              "packages": {
                "com.example.v1fallback": [
                  {
                    "apkName": "v1fallback_42.apk",
                    "versionName": "4.2",
                    "versionCode": 42,
                    "hash": "${"a".repeat(64)}",
                    "hashType": "sha256",
                    "signer": "${"b".repeat(64)}"
                  }
                ]
              }
            }
        """.trimIndent()
        val v1Jar = buildSignedJar(certKp, "index-v1.json", v1Json, workDir)

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    path.endsWith("/entry.jar") -> byteResponse(req, 200, entryJar, "\"entry-ok\"")
                    path.endsWith("/index-v2.json") -> textResponse(req, 503, "Mirror temporarily unavailable")
                    path.endsWith("/index-v1.jar") -> byteResponse(req, 200, v1Jar, "\"v1-ok\"")
                    else -> textResponse(req, 404, "")
                }
            }
            .build()

        val repo = IzzyOnDroidRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            cacheDirectory = cacheDir,
            repoBaseUrl = "https://v2fallback.example.org/fdroid/repo",
            repoFingerprint = certKp.fingerprint
        )
        val repoId = repo.resolveActiveRepos().single().id

        val installed = listOf(
            AppInstalled(
                name = "V1 Fallback App",
                packageName = "com.example.v1fallback",
                version = "1.0",
                versionCode = 1L,
                signatureSha256 = "b".repeat(64)
            )
        )

        val result = repo.updates(installed).first()
        assertEquals(0, result.failedRequests)
        assertEquals(1, result.updates.size)
        assertEquals(42L, result.updates.single().versionCode)
        assertEquals(1700004000000L, prefs.getFDroidRepoTimestamp(repoId))
    }

    @Test
    fun `V2 entry jar rollback still fails closed without V1 or disk cache fallback`() = runBlocking {
        val workDir = tempFolder.newFolder("v2_entry_rollback")
        val certKp = generateSigningCert("v2rb", workDir)
        val cacheDir = tempFolder.newFolder("v2_entry_rb_cache")
        val prefs = Prefs(InMemoryPrefsBackend())

        val rollbackEntryJson = """
            {
              "timestamp": 1700003000000,
              "version": 20002,
              "index": {"name": "/index-v2.json", "sha256": "${"c".repeat(64)}", "size": 500}
            }
        """.trimIndent()
        val rollbackEntryJar = buildSignedJar(certKp, "entry.json", rollbackEntryJson, workDir)

        val v1Json = """
            {
              "repo": {"timestamp": 1700006000000, "name": "V1 Should Not Run"},
              "packages": {
                "com.example.rb": [
                  {
                    "apkName": "rb_2.apk",
                    "versionName": "2.0",
                    "versionCode": 20,
                    "hash": "${"a".repeat(64)}",
                    "hashType": "sha256",
                    "signer": "${"b".repeat(64)}"
                  }
                ]
              }
            }
        """.trimIndent()
        val v1Sha = sha256Hex(v1Json.toByteArray(Charsets.UTF_8))
        val v1Jar = buildSignedJar(certKp, "index-v1.json", v1Json, workDir)
        File(cacheDir, "index-v1.json").writeText(v1Json)
        File(cacheDir, "index.meta").writeText("\"v1-cached\"\n\n$v1Sha\nv1\n$v1Sha\n1700005000000")

        val v1Calls = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    path.endsWith("/entry.jar") -> byteResponse(req, 200, rollbackEntryJar, "\"entry-rb\"")
                    path.endsWith("/index-v1.jar") -> {
                        v1Calls.incrementAndGet()
                        byteResponse(req, 200, v1Jar, "\"v1-ok\"")
                    }
                    else -> textResponse(req, 404, "")
                }
            }
            .build()

        val repo = IzzyOnDroidRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            cacheDirectory = cacheDir,
            repoBaseUrl = "https://v2rollback.example.org/fdroid/repo",
            repoFingerprint = certKp.fingerprint
        )
        val repoId = repo.resolveActiveRepos().single().id
        prefs.recordFDroidRepoTimestamp(repoId, 1700005000000L)

        val installed = listOf(
            AppInstalled(
                name = "Rollback App",
                packageName = "com.example.rb",
                version = "1.0",
                versionCode = 1L,
                signatureSha256 = "b".repeat(64)
            )
        )

        val result = repo.updates(installed).first()
        assertEquals(0, result.updates.size)
        assertTrue(result.failedRequests >= 1)
        assertEquals(0, v1Calls.get())
        assertEquals(1700005000000L, prefs.getFDroidRepoTimestamp(repoId))
    }

    @Test
    fun `Successful V2 fetch and local cache reuse persist verified timestamp after index verification`() = runBlocking {
        val workDir = tempFolder.newFolder("v2_ts_persist")
        val certKp = generateSigningCert("v2ts", workDir)
        val cacheDir = tempFolder.newFolder("v2_ts_cache")
        val prefs = Prefs(InMemoryPrefsBackend())

        val validV2Json = """
            {
              "repo": {"timestamp": 1700005000000, "version": 20002, "name": {"en-US": "V2 Persist Repo"}},
              "packages": {
                "com.example.v2persist": {
                  "metadata": {"name": {"en-US": "V2 Persist App"}},
                  "versions": {
                    "v3": {
                      "file": {"name": "/v2persist_3.apk", "sha256": "${"a".repeat(64)}", "size": 999},
                      "manifest": {"versionName": "3.0", "versionCode": 30, "signer": {"sha256": ["${"b".repeat(64)}"]}}
                    }
                  }
                }
              }
            }
        """.trimIndent()
        val validSha = sha256Hex(validV2Json.toByteArray(Charsets.UTF_8))

        val entryJar1 = buildSignedJar(
            certKp,
            "entry.json",
            """{"timestamp":1700005000000,"version":20002,"index":{"name":"/index-v2.json","sha256":"$validSha","size":${validV2Json.length}}}""",
            workDir
        )
        val entryJar2 = buildSignedJar(
            certKp,
            "entry.json",
            """{"timestamp":1700006000000,"version":20002,"index":{"name":"/index-v2.json","sha256":"$validSha","size":${validV2Json.length}}}""",
            workDir
        )

        var serveSecondEntry = false
        val indexV2Calls = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    path.endsWith("/entry.jar") -> {
                        if (serveSecondEntry) {
                            byteResponse(req, 200, entryJar2, "\"etag-2\"")
                        } else {
                            byteResponse(req, 200, entryJar1, "\"etag-1\"")
                        }
                    }
                    path.endsWith("/index-v2.json") -> {
                        indexV2Calls.incrementAndGet()
                        textResponse(req, 200, validV2Json)
                    }
                    else -> textResponse(req, 404, "")
                }
            }
            .build()

        val repo = IzzyOnDroidRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            cacheDirectory = cacheDir,
            repoBaseUrl = "https://v2persist.example.org/fdroid/repo",
            repoFingerprint = certKp.fingerprint
        )
        val repoId = repo.resolveActiveRepos().single().id

        val installed = listOf(
            AppInstalled(
                name = "V2 Persist App",
                packageName = "com.example.v2persist",
                version = "1.0",
                versionCode = 1L,
                signatureSha256 = "b".repeat(64)
            )
        )

        val firstResult = repo.updates(installed).first()
        assertEquals(1, firstResult.updates.size)
        assertEquals(30L, firstResult.updates.single().versionCode)
        assertEquals(1, indexV2Calls.get())
        assertEquals(1700005000000L, prefs.getFDroidRepoTimestamp(repoId))

        // Second fetch: new entry.jar timestamp with matching index-v2.json SHA hits local cache reuse path
        repo.invalidateMemoryCache()
        serveSecondEntry = true
        val secondResult = repo.updates(installed).first()
        assertEquals(1, secondResult.updates.size)
        assertEquals(30L, secondResult.updates.single().versionCode)
        assertEquals(1, indexV2Calls.get())
        assertEquals(1700006000000L, prefs.getFDroidRepoTimestamp(repoId))
    }

    // =========================================================================
    // 5. F-Droid Package Selection, V2 Multi-Signer & Language Delimiters, Custom Repo Dedupe
    // =========================================================================

    @Test
    fun `IzzyOnDroidRepository prioritizes ABI, accepts universal, enforces maxSdk, and matches multi-signers`() {
        val signerA = "a".repeat(64)
        val signerB = "b".repeat(64)
        val signerC = "c".repeat(64)
        val repo = IzzyOnDroidRepository(okHttpClient = OkHttpClient(), gson = gson)

        // Universal tags accepted
        assertTrue(repo.isAbiCompatible(listOf("universal"), arrayOf("arm64-v8a")))
        assertTrue(repo.isAbiCompatible(listOf("noarch"), arrayOf("arm64-v8a")))
        assertTrue(repo.isAbiCompatible(listOf("all"), arrayOf("arm64-v8a")))
        assertTrue(repo.isAbiCompatible(listOf("any"), arrayOf("arm64-v8a")))

        // maxSdkVersion boundaries
        assertTrue(repo.isSdkCompatible(minSdkVersion = 21, currentSdk = 34, maxSdkVersion = 34))
        assertFalse(repo.isSdkCompatible(minSdkVersion = 21, currentSdk = 35, maxSdkVersion = 34))
        assertTrue(repo.isSdkCompatible(minSdkVersion = 21, currentSdk = 36, maxSdkVersion = 0))

        // Symmetric multi-signer matching + EMPTY_SHA256 rejection
        assertTrue(repo.isSignatureMatching("$signerA,$signerB", "$signerB,$signerC"))
        assertFalse(repo.isSignatureMatching("$signerA,${IzzyOnDroidRepository.EMPTY_SHA256}", signerA))
        assertFalse(repo.isSignatureMatching(signerA, "$signerA,${IzzyOnDroidRepository.EMPTY_SHA256}"))

        val app = AppInstalled(
            name = "Multi",
            packageName = "com.example.multi",
            version = "1.0",
            versionCode = 10L,
            signatureSha256 = "$signerA,$signerB"
        )
        val pkgArm32 = IzzyPackageInfo(
            versionName = "2.0",
            versionCode = 20L,
            apkName = "multi_armeabi.apk",
            signer = signerB,
            nativecode = listOf("armeabi-v7a")
        )
        val pkgUniversal = IzzyPackageInfo(
            versionName = "2.0",
            versionCode = 20L,
            apkName = "multi_universal.apk",
            signer = "$signerC,$signerA",
            nativecode = listOf("universal")
        )
        val pkgArm64 = IzzyPackageInfo(
            versionName = "2.0",
            versionCode = 20L,
            apkName = "multi_arm64.apk",
            signer = "$signerC,$signerB",
            nativecode = listOf("arm64-v8a")
        )
        val pkgTooHighMaxSdk = IzzyPackageInfo(
            versionName = "3.0",
            versionCode = 30L,
            apkName = "multi_legacy_only.apk",
            signer = signerA,
            nativecode = listOf("arm64-v8a"),
            maxSdkVersion = 33
        )

        val chosen = repo.findBestPackage(
            app = app,
            packages = listOf(pkgArm32, pkgUniversal, pkgArm64, pkgTooHighMaxSdk),
            supportedAbis = arrayOf("arm64-v8a", "armeabi-v7a"),
            currentSdk = 34
        )
        assertNotNull(chosen)
        assertEquals("multi_arm64.apk", chosen!!.apkName)

        // V2 signer array preservation + language delimiter isolation
        val v2Json = """
            {
              "packages": {
                "com.example.v2": {
                  "metadata": {
                    "name": {"est": "Estonian Name", "es-MX": "Nombre Espanol", "en-US": "English Name"}
                  },
                  "versions": {
                    "v2": {
                      "file": {"name": "/app.apk", "sha256": "${"d".repeat(64)}", "size": 100},
                      "manifest": {
                        "versionName": "2.0",
                        "versionCode": 20,
                        "usesSdk": {"minSdkVersion": 24, "maxSdkVersion": 34},
                        "signer": {"sha256": ["$signerA", "$signerB"]}
                      }
                    }
                  }
                }
              }
            }
        """.trimIndent()
        val v2Obj = gson.fromJson(v2Json, FDroidV2Index::class.java)
        val convertedEs = v2Obj.toIzzyIndexResponse(Locale.forLanguageTag("es"))
        assertEquals("Nombre Espanol", convertedEs.apps.single().name)
        val v2Pkg = convertedEs.packages["com.example.v2"]!!.single()
        assertEquals("$signerA,$signerB", v2Pkg.signer)
        assertEquals(34, v2Pkg.maxSdkVersion)

        // Locale.ROOT must not crash or match arbitrary prefixes, falls back to English
        val rootNames = JsonParser.parseString("""{"est":"Estonian","en-US":"English"}""")
        assertEquals("English", rootNames.getPreferredText(Locale.ROOT))
    }

    @Test
    fun `CustomFDroidReposRepository deduplicates colliding updates across repositories`() = runBlocking {
        val workDir = tempFolder.newFolder("custom_dedupe")
        val certA = generateSigningCert("customA", workDir)
        val certB = generateSigningCert("customB", workDir)
        val signer = "a".repeat(64)
        val apkSha = "b".repeat(64)

        val v1Repo1 = """
            {
              "repo": {"timestamp": 1700000000000},
              "packages": {
                "com.example.shared": [
                  {"apkName": "shared_20.apk", "versionName": "2.0", "versionCode": 20, "hash": "$apkSha", "signer": "$signer"},
                  {"apkName": "tie_15.apk", "versionName": "1.5", "versionCode": 15, "hash": "$apkSha", "signer": "$signer"}
                ],
                "com.example.tie": [
                  {"apkName": "tie_first.apk", "versionName": "1.5", "versionCode": 15, "hash": "$apkSha", "signer": "$signer"}
                ]
              }
            }
        """.trimIndent()
        val v1Repo2 = """
            {
              "repo": {"timestamp": 1700000000000},
              "packages": {
                "com.example.shared": [
                  {"apkName": "shared_25.apk", "versionName": "2.5", "versionCode": 25, "hash": "$apkSha", "signer": "$signer"}
                ],
                "com.example.tie": [
                  {"apkName": "tie_second.apk", "versionName": "1.5", "versionCode": 15, "hash": "$apkSha", "signer": "$signer"}
                ]
              }
            }
        """.trimIndent()

        val jar1 = buildSignedJar(certA, "index-v1.json", v1Repo1, workDir)
        val jar2 = buildSignedJar(certB, "index-v1.json", v1Repo2, workDir)

        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useCustomFDroidRepos.put(true)
            writeCustomFDroidRepos(
                listOf(
                    CustomFDroidRepo(
                        id = "repo_1",
                        name = "FirstRepo",
                        baseUrl = "https://one.example.org/fdroid/repo",
                        fingerprint = certA.fingerprint,
                        enabled = true
                    ),
                    CustomFDroidRepo(
                        id = "repo_2",
                        name = "SecondRepo",
                        baseUrl = "https://two.example.org/fdroid/repo",
                        fingerprint = certB.fingerprint,
                        enabled = true
                    )
                )
            )
        }

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                when {
                    url.startsWith("https://one.example.org") && url.endsWith("/index-v1.jar") -> byteResponse(chain.request(), 200, jar1)
                    url.startsWith("https://two.example.org") && url.endsWith("/index-v1.jar") -> byteResponse(chain.request(), 200, jar2)
                    else -> textResponse(chain.request(), 404, "")
                }
            }
            .build()

        val customRepo = CustomFDroidReposRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            baseCacheDirectory = tempFolder.newFolder("custom_dedupe_cache")
        )

        val apps = listOf(
            AppInstalled(name = "Shared", packageName = "com.example.shared", version = "1.0", versionCode = 10L, signatureSha256 = signer),
            AppInstalled(name = "Tie", packageName = "com.example.tie", version = "1.0", versionCode = 10L, signatureSha256 = signer)
        )
        val result = customRepo.updates(apps).first()
        assertEquals(2, result.updates.size)
        assertEquals(2, result.updates.map { it.id }.distinct().size)

        val sharedUpdate = result.updates.single { it.packageName == "com.example.shared" }
        assertEquals(25L, sharedUpdate.versionCode)
        assertTrue((sharedUpdate.link as Link.Url).link.startsWith("https://two.example.org"))

        val tieUpdate = result.updates.single { it.packageName == "com.example.tie" }
        assertEquals(15L, tieUpdate.versionCode)
        assertTrue((tieUpdate.link as Link.Url).link.startsWith("https://one.example.org"))
    }

    // =========================================================================
    // 6. APKMirror Null-Safe Models, supportsMinApi, ABI+DPI Ranking, URL Guard
    // =========================================================================

    @Test
    fun `APKMirror models tolerate JSON nulls and validate trusted HTTPS URLs`() {
        val payload = """
            {
              "status": 200,
              "data": [
                null,
                {
                  "pname": "com.example.nulls",
                  "exists": true,
                  "app": null,
                  "release": null,
                  "apks": null
                },
                {
                  "pname": "com.example.evil",
                  "exists": true,
                  "release": {"version": "2.0"},
                  "apks": [
                    null,
                    {
                      "version_code": null,
                      "link": "https://evil.example/app.apk",
                      "arches": null,
                      "minapi": null
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val parsed = gson.fromJson(payload, AppExistsResponse::class.java)
        assertEquals(2, parsed.data.size)
        assertEquals("", parsed.data[0].release.version.orEmpty())
        assertTrue(parsed.data[0].apks.isEmpty())

        val app = AppInstalled(name = "Evil", packageName = "com.example.evil", version = "1.0", versionCode = 1L)
        assertNull(
            AppExistsResponseApk(versionCode = 10L, link = "https://evil.example/app.apk")
                .toAppUpdate(app, AppExistsResponseRelease(version = "2.0"))
        )
        assertNull(
            AppExistsResponseApk(versionCode = 10L, link = "http://www.apkmirror.com/apk/test/")
                .toAppUpdate(app, AppExistsResponseRelease(version = "2.0"))
        )
        assertNull(
            AppExistsResponseApk(versionCode = 10L, link = "/apk/test/")
                .toAppUpdate(app, AppExistsResponseRelease(version = ""))
        )
        val valid = AppExistsResponseApk(versionCode = 10L, link = "/apk/test/")
            .toAppUpdate(app, AppExistsResponseRelease(version = "2.0"))
        assertNotNull(valid)
        assertEquals("https://www.apkmirror.com/apk/test/", (valid!!.link as Link.Url).link)
    }

    @Test
    fun `supportsMinApi parses real APKMirror API formats safely`() {
        assertTrue(supportsMinApi(null, 21))
        assertTrue(supportsMinApi("", 21))
        assertTrue(supportsMinApi("29+", 29))
        assertFalse(supportsMinApi("29+", 28))
        assertTrue(supportsMinApi("API 28+", 28))
        assertFalse(supportsMinApi("API 28+", 27))
        assertTrue(supportsMinApi("Android 10+", 29))
        assertFalse(supportsMinApi("Android 10+", 28))
        assertTrue(supportsMinApi("Android 15", 35))
        assertFalse(supportsMinApi("Android 15", 34))
        assertFalse(supportsMinApi("unknown", 36))
    }

    @Test
    fun `ApkMirrorRepository isolates malformed entries and prioritizes ABI over DPI over versionCode`() {
        val dummyService = Retrofit.Builder()
            .baseUrl("https://www.apkmirror.com")
            .client(OkHttpClient())
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
            .create(ApkMirrorService::class.java)

        val repo = ApkMirrorRepository(
            service = dummyService,
            deviceDpi = 480,
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
            arch = "arm64-v8a",
            api = 34
        )

        val installed = listOf(
            AppInstalled(name = "RankApp", packageName = "com.example.rank", version = "1.0", versionCode = 10L, signature = "sig"),
            AppInstalled(name = "GoodSibling", packageName = "com.example.sibling", version = "1.0", versionCode = 10L, signature = "sig")
        )

        val malformedItem = AppExistsResponseData.of(
            pname = null,
            exists = true,
            release = AppExistsResponseRelease(version = null),
            apks = listOf(null)
        )
        val rankingData = AppExistsResponseData.of(
            pname = "com.example.rank",
            exists = true,
            release = AppExistsResponseRelease(version = "2.0"),
            apks = listOf(
                // Higher versionCode (250) but fallback ABI armeabi-v7a
                AppExistsResponseApk(
                    versionCode = 250L,
                    link = "/apk/armeabi-250/",
                    arches = listOf("armeabi-v7a"),
                    dpis = listOf("480dpi"),
                    minapi = "29+",
                    signaturesSha1 = listOf("sig")
                ),
                // Universal, higher versionCode (240) -> loses to preferred arm64-v8a
                AppExistsResponseApk(
                    versionCode = 240L,
                    link = "/apk/universal-240/",
                    arches = listOf("universal"),
                    dpis = listOf("nodpi"),
                    minapi = "Android 10+",
                    signaturesSha1 = listOf("sig")
                ),
                // Preferred arm64-v8a, nodpi -> loses to 320-480dpi & 480dpi
                AppExistsResponseApk(
                    versionCode = 230L,
                    link = "/apk/arm64-nodpi/",
                    arches = listOf("arm64-v8a"),
                    dpis = listOf("nodpi"),
                    minapi = "29+",
                    signaturesSha1 = listOf("sig")
                ),
                // Preferred arm64-v8a, range 320-480dpi -> loses to exact 480dpi
                AppExistsResponseApk(
                    versionCode = 225L,
                    link = "/apk/arm64-range/",
                    arches = listOf("arm64-v8a"),
                    dpis = listOf("320-480dpi"),
                    minapi = "29+",
                    signaturesSha1 = listOf("sig")
                ),
                // Preferred arm64-v8a, exact 480dpi -> WINNER!
                AppExistsResponseApk(
                    versionCode = 220L,
                    link = "/apk/arm64-480dpi/",
                    arches = listOf("arm64-v8a"),
                    dpis = listOf("480dpi"),
                    minapi = "API 29+",
                    signaturesSha1 = listOf("sig")
                ),
                // Untrusted evil host -> ignored without aborting!
                AppExistsResponseApk(
                    versionCode = 999L,
                    link = "https://evil.example/bad.apk",
                    arches = listOf("arm64-v8a"),
                    dpis = listOf("480dpi"),
                    minapi = "21",
                    signaturesSha1 = listOf("sig")
                )
            )
        )
        val siblingData = AppExistsResponseData.of(
            pname = "com.example.sibling",
            exists = true,
            release = AppExistsResponseRelease(version = "3.0"),
            apks = listOf(
                AppExistsResponseApk(
                    versionCode = 30L,
                    link = "/apk/sibling-30/",
                    arches = listOf("arm64-v8a"),
                    minapi = "Android 14",
                    signaturesSha1 = listOf("sig")
                )
            )
        )

        val updates = repo.parseUpdates(listOf(malformedItem, rankingData, siblingData), installed)
        assertEquals(2, updates.size)
        val ranked = updates.single { it.packageName == "com.example.rank" }
        assertEquals(220L, ranked.versionCode)
        assertEquals("https://www.apkmirror.com/apk/arm64-480dpi/", (ranked.link as Link.Url).link)
        val sibling = updates.single { it.packageName == "com.example.sibling" }
        assertEquals(30L, sibling.versionCode)
    }

    // =========================================================================
    // Test Helpers
    // =========================================================================

    private class SimulatedInvalidProtocolBufferException(message: String) : java.io.IOException(message)

    private fun anonymousSession(gsfId: String, locale: Locale, mintedAt: Long): AnonymousSession =
        AnonymousSession(
            device = DeviceRegistry.default,
            locale = locale,
            additionalLocales = emptyList(),
            gsfId = gsfId,
            deviceConfigToken = "cfg-$gsfId",
            checkinConsistencyToken = "chk-$gsfId",
            mintedAtMillis = mintedAt
        )

    private data class SigningKeyPair(val alias: String, val keystore: File, val fingerprint: String)

    private fun generateSigningCert(alias: String, workDir: File): SigningKeyPair {
        val javaHomeBin = File(System.getProperty("java.home"), "bin")
        val isWindows = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT).contains("win")
        val keytool = File(javaHomeBin, if (isWindows) "keytool.exe" else "keytool")
        val ksFile = File(workDir, "$alias.p12")
        if (ksFile.exists()) ksFile.delete()
        val proc = ProcessBuilder(
            keytool.absolutePath,
            "-genkeypair",
            "-alias", alias,
            "-keyalg", "RSA",
            "-keysize", "2048",
            "-validity", "365",
            "-dname", "CN=$alias",
            "-keystore", ksFile.absolutePath,
            "-storepass", "changeit",
            "-keypass", "changeit"
        ).redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader().readText()
        assertEquals("keytool failed: $out", 0, proc.waitFor())
        val ks = KeyStore.getInstance(ksFile, "changeit".toCharArray())
        val fp = MessageDigest.getInstance("SHA-256")
            .digest(ks.getCertificate(alias).encoded)
            .joinToString("") { "%02X".format(it) }
        return SigningKeyPair(alias, ksFile, fp)
    }

    private fun buildSignedJar(kp: SigningKeyPair, entryName: String, content: String, workDir: File): ByteArray {
        val javaHomeBin = File(System.getProperty("java.home"), "bin")
        val isWindows = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT).contains("win")
        val jarsigner = File(javaHomeBin, if (isWindows) "jarsigner.exe" else "jarsigner")
        val jarFile = File.createTempFile("${kp.alias}_", ".jar", workDir)
        JarOutputStream(jarFile.outputStream()).use { jos ->
            jos.putNextEntry(JarEntry(entryName))
            jos.write(content.toByteArray(Charsets.UTF_8))
            jos.closeEntry()
        }
        val proc = ProcessBuilder(
            jarsigner.absolutePath,
            "-keystore", kp.keystore.absolutePath,
            "-storepass", "changeit",
            "-keypass", "changeit",
            jarFile.absolutePath,
            kp.alias
        ).redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader().readText()
        assertEquals("jarsigner failed: $out", 0, proc.waitFor())
        return jarFile.readBytes()
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun textResponse(req: okhttp3.Request, code: Int, body: String, etag: String? = null): Response {
        val builder = Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("HTTP $code")
            .body(body.toResponseBody("application/json".toMediaType()))
        if (etag != null) builder.header("ETag", etag)
        return builder.build()
    }

    private fun byteResponse(req: okhttp3.Request, code: Int, bytes: ByteArray, etag: String? = null): Response {
        val builder = Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("HTTP $code")
            .body(bytes.toResponseBody("application/java-archive".toMediaType()))
        if (etag != null) builder.header("ETag", etag)
        return builder.build()
    }

    @Test
    fun `streamParseV2IndexFile isolates malformed version and metadata fields without dropping whole app`() {
        val dir = tempFolder.newFolder("v2_field_isolation")
        val v2File = File(dir, "index-v2.json")
        v2File.writeText(
            """
            {
              "repo": {"timestamp": 1700000000000, "name": {"en-US": "Isolated Repo"}},
              "packages": {
                "com.example.resilient": {
                  "metadata": {
                    "added": "not-a-timestamp",
                    "lastUpdated": {"bad": 1},
                    "name": {"en-US": "Resilient App"},
                    "summary": {"en-US": "Survives bad metadata fields"},
                    "categories": {"unexpected": "object"},
                    "sourceCode": "https://github.com/org/resilient"
                  },
                  "versions": {
                    "corruptVersionCode": {
                      "added": 1700000000000,
                      "file": {"name": "/bad.apk", "sha256": "${"a".repeat(64)}", "size": 100},
                      "manifest": {"versionName": "9.0", "versionCode": "NaN"}
                    },
                    "nonObjectVersion": "oops",
                    "goodVersion": {
                      "added": 1700000000000,
                      "file": {"name": "/good_10.apk", "sha256": "${"b".repeat(64)}", "size": 2048},
                      "manifest": {"versionName": "1.0.10", "versionCode": 10}
                    }
                  }
                },
                "com.example.unusablemeta": {
                  "metadata": "string-not-object",
                  "versions": {
                    "onlyGood": {
                      "file": {"name": "/meta_fallback.apk", "sha256": "${"c".repeat(64)}", "size": 1024},
                      "manifest": {"versionName": "2.0", "versionCode": 20}
                    }
                  }
                }
              }
            }
            """.trimIndent()
        )

        val parsed = FDroidIndexEngine.streamParseV2IndexFile(
            file = v2File,
            installedPackages = setOf("com.example.resilient", "com.example.unusablemeta"),
            gson = gson,
            preferredLocale = Locale.US
        )

        val appInfo = parsed.apps.firstOrNull { it.packageName == "com.example.resilient" }
        assertNotNull(appInfo)
        assertEquals("Resilient App", appInfo!!.name)
        assertEquals("Survives bad metadata fields", appInfo.summary)
        assertEquals("https://github.com/org/resilient", appInfo.source)

        val resilientVersions = parsed.packages["com.example.resilient"]
        assertNotNull(resilientVersions)
        assertEquals(1, resilientVersions!!.size)
        assertEquals(10L, resilientVersions.single().versionCode)
        assertEquals("good_10.apk", resilientVersions.single().apkName)

        val fallbackVersions = parsed.packages["com.example.unusablemeta"]
        assertNotNull("Valid versions must survive even if metadata is non-object", fallbackVersions)
        assertEquals(20L, fallbackVersions!!.single().versionCode)
    }

    @Test
    fun `scoreApkMirrorDpi handles spaced universal DPIs and comma-separated lists`() {
        assertEquals(2000, ApkMirrorRepository.scoreApkMirrorDpi(listOf("no dpi"), deviceDpi = 480))
        assertEquals(2000, ApkMirrorRepository.scoreApkMirrorDpi(listOf("any dpi"), deviceDpi = 480))
        assertEquals(2000, ApkMirrorRepository.scoreApkMirrorDpi(listOf("  No   DPI  "), deviceDpi = 480))
        assertEquals(2000, ApkMirrorRepository.scoreApkMirrorDpi(listOf("240dpi, no dpi"), deviceDpi = 480))
        assertEquals(4000, ApkMirrorRepository.scoreApkMirrorDpi(listOf("no dpi, 480dpi"), deviceDpi = 480))
        assertEquals(1000, ApkMirrorRepository.scoreApkMirrorDpi(listOf(" , "), deviceDpi = 480))
    }
}
