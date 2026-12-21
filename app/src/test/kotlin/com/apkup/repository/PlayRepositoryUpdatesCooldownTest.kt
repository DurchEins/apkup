package com.apkup.repository

import android.content.ContextWrapper
import com.apkup.data.ui.AppInstalled
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.util.play.PlayHttpClient
import com.aurora.gplayapi.device.DeviceRegistry
import com.aurora.gplayapi.session.AnonymousSession
import com.aurora.gplayapi.session.PlaySession
import com.aurora.gplayapi.session.PlaySessions
import com.google.gson.Gson
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Cache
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
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class PlayRepositoryUpdatesCooldownTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val gson = Gson()
    private val fakeContext = ContextWrapper(null)

    private fun testApps(count: Int, prefix: String = "com.example.play"): List<AppInstalled> =
        (0 until count).map { idx ->
            AppInstalled(
                name = "App $idx",
                packageName = "$prefix.app${idx.toString().padStart(2, '0')}",
                version = "1.0.0",
                versionCode = 1L
            )
        }

    private fun createSession(id: String): AnonymousSession = AnonymousSession(
        device = DeviceRegistry.default,
        locale = Locale.US,
        additionalLocales = emptyList(),
        gsfId = id,
        deviceConfigToken = "device-token-$id",
        checkinConsistencyToken = "consistency-$id",
        mintedAtMillis = System.currentTimeMillis()
    )

    private fun createPlayRepo(
        interceptor: Interceptor,
        mintCalls: AtomicInteger
    ): PlayRepository {
        val okHttp = OkHttpClient.Builder()
            .addInterceptor(interceptor)
            .build()
        val playHttpClient = PlayHttpClient(
            cache = Cache(tempFolder.newFolder("play_cache_${System.nanoTime()}"), 512L * 1024L),
            okHttpClientOverride = okHttp
        )
        val prefs = Prefs(InMemoryPrefsBackend())
        return PlayRepository(
            context = fakeContext,
            playHttpClient = playHttpClient,
            gson = gson,
            prefs = prefs,
            playSessionsOverride = object : PlaySessions {
                override suspend fun session(): PlaySession {
                    val n = mintCalls.incrementAndGet()
                    return createSession("3c9c9a9b9f00000$n")
                }
            },
            activeLocaleProvider = { Locale.US },
            deviceProfileOverride = DeviceRegistry.default
        )
    }

    @Test
    fun shortPreAuthCooldownWaitsBrieflyThenAuthenticatesAndSucceeds() = runBlocking {
        val mintCalls = AtomicInteger(0)
        val httpCalls = AtomicInteger(0)
        val repo = createPlayRepo(
            interceptor = Interceptor { chain ->
                httpCalls.incrementAndGet()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(ByteArray(0).toResponseBody("application/x-protobuf".toMediaType()))
                    .build()
            },
            mintCalls = mintCalls
        )
        repo.playCooldownUntilMs = 25L

        val result = repo.updates(testApps(1, "com.example.short")).first()

        assertEquals(1, mintCalls.get())
        assertEquals(1, httpCalls.get())
        assertEquals(1, result.successfulRequests)
        assertEquals(0, result.failedRequests)
        assertNull(result.failureSummary)
    }

    @Test
    fun longPreAuthCooldownFailsImmediatelyWithoutCallingAuth() = runBlocking {
        val mintCalls = AtomicInteger(0)
        val httpCalls = AtomicInteger(0)
        val repo = createPlayRepo(
            interceptor = Interceptor { chain ->
                httpCalls.incrementAndGet()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(ByteArray(0).toResponseBody("application/x-protobuf".toMediaType()))
                    .build()
            },
            mintCalls = mintCalls
        )
        repo.playCooldownUntilMs = 10_000L

        val result = repo.updates(testApps(1, "com.example.long")).first()

        assertEquals(0, mintCalls.get())
        assertEquals(0, httpCalls.get())
        assertEquals(0, result.successfulRequests)
        assertEquals(1, result.failedRequests)
        assertNotNull(result.failureSummary)
        assertTrue(
            "Expected cooldown message, got: ${result.failureSummary}",
            result.failureSummary!!.contains("cooldown", ignoreCase = true)
        )
    }

    @Test
    fun consecutive429ResponsesActivateCooldownAndStopSchedulingRemainingBatches() = runBlocking {
        val mintCalls = AtomicInteger(0)
        val httpCalls = AtomicInteger(0)
        val repo = createPlayRepo(
            interceptor = Interceptor { chain ->
                httpCalls.incrementAndGet()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(429)
                    .message("Too Many Requests")
                    .body(ByteArray(0).toResponseBody("application/x-protobuf".toMediaType()))
                    .build()
            },
            mintCalls = mintCalls
        )

        // 60 apps -> 3 batches of PLAY_DETAILS_BATCH_SIZE (20) with concurrency = 2
        val result = repo.updates(testApps(60, "com.example.escalate")).first()

        assertTrue("Expected Play cooldown to be active after >=2 consecutive 429s", repo.isPlayCooldownActive())
        assertTrue(
            "Expected cooldown duration >= DEFAULT_PLAY_COOLDOWN_MS",
            repo.getRemainingPlayCooldownMs() >= PlayRepository.DEFAULT_PLAY_COOLDOWN_MS
        )
        assertEquals(0, result.successfulRequests)
        assertTrue(
            "Expected stopSchedulingAfterFailure to halt remaining batches (< 3 failed), got ${result.failedRequests}",
            result.failedRequests in 1..2
        )
        assertTrue("Expected at least 2 HTTP 429 calls, got ${httpCalls.get()}", httpCalls.get() >= 2)
        assertNotNull(result.failureSummary)
    }

    @Test
    fun successfulBatchResetsConsecutive429CountSoFollowingSingle429DoesNotActivateCooldown() = runBlocking {
        val mintCalls = AtomicInteger(0)
        val batch1Attempts = AtomicInteger(0)
        val batch2Attempts = AtomicInteger(0)
        val total429Responses = AtomicInteger(0)
        val firstBatchSucceeded = CountDownLatch(1)

        val repo = createPlayRepo(
            interceptor = Interceptor { chain ->
                val req = chain.request()
                val bodyLength = req.body?.contentLength() ?: 0L
                // Batch 1 contains 20 packages (> 150 bytes); Batch 2 contains 1 package (< 100 bytes)
                val isFirstBatch = bodyLength > 150L
                val attempt = if (isFirstBatch) {
                    batch1Attempts.incrementAndGet()
                } else {
                    assertTrue(
                        "Timed out waiting for first batch to succeed and reset consecutive429Count",
                        firstBatchSucceeded.await(15, TimeUnit.SECONDS)
                    )
                    batch2Attempts.incrementAndGet()
                }
                if (attempt == 1) {
                    total429Responses.incrementAndGet()
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(429)
                        .message("Too Many Requests")
                        .body(ByteArray(0).toResponseBody("application/x-protobuf".toMediaType()))
                        .build()
                } else {
                    // Minimal valid empty ResponseWrapper protobuf fixture for bulkDetails
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(ByteArray(0).toResponseBody("application/x-protobuf".toMediaType()))
                        .build()
                }
            },
            mintCalls = mintCalls
        )

        // 21 apps -> Batch 1 (20 apps), Batch 2 (1 app)
        val result = repo.updates(
            apps = testApps(21, "com.example.reset"),
            onBatchSuccess = { completedBatch ->
                if (completedBatch.size == PLAY_DETAILS_BATCH_SIZE) {
                    firstBatchSucceeded.countDown()
                }
            }
        ).first()

        assertEquals(2, total429Responses.get())
        assertEquals(2, result.successfulRequests)
        assertEquals(0, result.failedRequests)
        assertNull(result.failureSummary)
        assertFalse(
            "Cooldown must NOT activate when consecutive429Count was reset between 429 responses",
            repo.isPlayCooldownActive()
        )
    }
}
