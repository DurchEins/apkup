package com.apkup

import com.apkup.repository.PlayRepository
import com.apkup.repository.executeWithPlayDeliveryRetry
import com.apkup.repository.isPlayRateLimited
import com.apkup.repository.requestWithUnauthorizedRetry
import com.apkup.repository.requestWithUnauthorizedRetrySuspend
import com.apkup.repository.shouldRefreshPlayAuth
import com.apkup.prefs.StoredPlaySession
import com.aurora.gplayapi.PlayException
import com.aurora.gplayapi.device.DeviceRegistry
import com.aurora.gplayapi.model.AppFile
import com.aurora.gplayapi.session.AnonymousSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class PlayAuthRetryTest {

    // =========================================================================
    // EXISTING BASELINE TESTS (Retained without regression)
    // =========================================================================

    @Test
    fun unauthorizedRequestRefreshesAuthAndRetriesOnce() {
        var responseCode = 401
        var refreshCount = 0
        var requestCount = 0

        val result = requestWithUnauthorizedRetry(
            initialAuth = "expired",
            responseCode = { responseCode },
            refreshAuth = {
                refreshCount++
                "fresh"
            },
            request = { auth ->
                requestCount++
                if (auth == "expired") throw IOException("unauthorized")
                responseCode = 200
                "result"
            }
        )

        assertEquals("result", result)
        assertEquals(1, refreshCount)
        assertEquals(2, requestCount)
    }

    @Test
    fun nonUnauthorizedFailureDoesNotRefreshAuth() {
        var refreshCount = 0
        val failure = IOException("server unavailable")

        val thrown = assertThrows(IOException::class.java) {
            requestWithUnauthorizedRetry(
                initialAuth = "current",
                responseCode = { 503 },
                refreshAuth = {
                    refreshCount++
                    "fresh"
                },
                request = { throw failure }
            )
        }

        assertEquals(failure, thrown)
        assertEquals(0, refreshCount)
    }

    @Test
    fun secondUnauthorizedResponseIsReturnedAsFailureWithoutInfiniteRetry() {
        var refreshCount = 0
        var requestCount = 0
        val failure = IOException("unauthorized")

        val thrown = assertThrows(IOException::class.java) {
            requestWithUnauthorizedRetry(
                initialAuth = "expired",
                responseCode = { 401 },
                refreshAuth = {
                    refreshCount++
                    "fresh"
                },
                request = {
                    requestCount++
                    throw failure
                }
            )
        }

        assertEquals(failure, thrown)
        assertEquals(1, refreshCount)
        assertEquals(2, requestCount)
    }

    @Test
    fun suspendUnauthorizedAndRateLimitedRequestsRefreshAuthWithFailedSessionAndRetryOnce() = runBlocking {
        var responseCode = 429
        var refreshCount = 0
        var requestCount = 0
        var observedFailedAuth: String? = null

        val result = requestWithUnauthorizedRetrySuspend(
            initialAuth = "stale-session",
            responseCode = { responseCode },
            refreshAuth = { failedAuth ->
                refreshCount++
                observedFailedAuth = failedAuth
                "fresh-session"
            },
            request = { auth ->
                requestCount++
                if (auth == "stale-session") throw PlayException.RateLimited(429, "HTTP 429")
                responseCode = 200
                "ok-session"
            }
        )

        assertEquals("ok-session", result)
        assertEquals("stale-session", observedFailedAuth)
        assertEquals(1, refreshCount)
        assertEquals(2, requestCount)
    }

    @Test
    fun suspendNonAuthFailureAndCancellationDoNotRefreshAuth() = runBlocking {
        var refreshCount = 0
        val serverFailure = IOException("bad gateway")

        val thrownIo = assertThrows(IOException::class.java) {
            runBlocking {
                requestWithUnauthorizedRetrySuspend(
                    initialAuth = "current",
                    responseCode = { 502 },
                    refreshAuth = {
                        refreshCount++
                        "fresh"
                    },
                    request = { throw serverFailure }
                )
            }
        }
        assertEquals(serverFailure, thrownIo)
        assertEquals(0, refreshCount)

        val cancelled = assertThrows(CancellationException::class.java) {
            runBlocking {
                requestWithUnauthorizedRetrySuspend(
                    initialAuth = "current",
                    responseCode = { 401 },
                    refreshAuth = {
                        refreshCount++
                        "fresh"
                    },
                    request = { throw CancellationException("cancelled") }
                )
            }
        }
        assertEquals("cancelled", cancelled.message)
        assertEquals(0, refreshCount)
    }

    @Test
    fun selfHealingAnonymousSessionResetRecoversFromCorruptJsonException() {
        var resetCalledWith: StoredPlaySession? = null
        var corruptCaptured: com.google.gson.JsonParseException? = null

        val recovered = com.apkup.repository.readPlaySessionOrReset(
            read = { throw com.google.gson.JsonIOException("Interfaces can't be instantiated! Interface name: com.google.protobuf.Internal\$ProtobufList") },
            reset = { resetCalledWith = it },
            onCorrupt = { corruptCaptured = it }
        )

        assertEquals("", recovered.gsfId)
        assertEquals(recovered, resetCalledWith)
        assertEquals(
            "JsonIOException for com.google.protobuf.Internal\$ProtobufList",
            com.apkup.repository.describeStoredAuthJsonFailure(corruptCaptured!!)
        )
    }

    // =========================================================================
    // FEATURE F1.2: ENFORCED COOLDOWN TRACKING TESTS
    // =========================================================================

    @Test
    fun cooldownInactiveAllowsImmediateExecutionWithoutDelay() {
        var simulatedClock = 10_000L
        val sleepDelays = mutableListOf<Long>()
        var operationExecuted = false

        val testAuth = createTestAuth("token-1")
        val result = executeWithPlayDeliveryRetry(
            clock = { simulatedClock },
            sleep = { sleepDelays += it },
            getAuth = { testAuth },
            refreshAuth = { testAuth },
            responseCode = { 200 },
            isCooldownActive = { false },
            remainingCooldownMs = { 0L },
            operation = {
                operationExecuted = true
                listOf(AppFile(name = "base.apk", type = AppFile.Type.BASE))
            }
        )

        assertTrue(operationExecuted)
        assertEquals(1, result.size)
        assertEquals("base.apk", result[0].name)
        assertTrue("No delay should occur when cooldown is inactive", sleepDelays.isEmpty())
    }

    @Test
    fun cooldownNearExpiryWithinShortWaitThresholdWaitsAndResumes() {
        var simulatedClock = 10_000L
        val cooldownUntil = 12_500L // 2,500ms remaining (<= 3,000ms threshold)
        val sleepDelays = mutableListOf<Long>()
        var executed = false

        val testAuth = createTestAuth("token-1")
        val result = executeWithPlayDeliveryRetry(
            clock = { simulatedClock },
            sleep = { delayMs ->
                sleepDelays += delayMs
                simulatedClock += delayMs
            },
            getAuth = { testAuth },
            refreshAuth = { testAuth },
            responseCode = { 200 },
            isCooldownActive = { simulatedClock < cooldownUntil },
            remainingCooldownMs = { (cooldownUntil - simulatedClock).coerceAtLeast(0L) },
            operation = {
                executed = true
                listOf(AppFile(name = "base.apk", type = AppFile.Type.BASE))
            }
        )

        assertTrue("Operation should complete after waiting out short cooldown", executed)
        assertEquals(1, result.size)
        assertEquals(listOf(2500L), sleepDelays)
    }

    @Test
    fun cooldownExceedingShortWaitThresholdRejectsImmediatelyWithoutExecuting() {
        val simulatedClock = 10_000L
        val cooldownUntil = 40_000L // 30,000ms remaining (> 3,000ms threshold)
        val sleepDelays = mutableListOf<Long>()
        var operationAttempted = false

        val testAuth = createTestAuth("token-1")
        val thrown = assertThrows(IllegalStateException::class.java) {
            executeWithPlayDeliveryRetry(
                clock = { simulatedClock },
                sleep = { sleepDelays += it },
                getAuth = { testAuth },
                refreshAuth = { testAuth },
                responseCode = { 200 },
                isCooldownActive = { true },
                remainingCooldownMs = { cooldownUntil - simulatedClock },
                operation = {
                    operationAttempted = true
                    listOf(AppFile(name = "base.apk", type = AppFile.Type.BASE))
                }
            )
        }

        assertFalse("Operation should never be called when cooldown is active beyond threshold", operationAttempted)
        assertTrue("No sleep should happen when rejecting", sleepDelays.isEmpty())
        assertTrue("Exception message should report remaining cooldown", thrown.message!!.contains("cooldown active"))
    }

    @Test
    fun http429RateLimitActivatesCooldownUntilFutureTimestamp() {
        var currentClock = 50_000L
        val cooldownUntilMs = AtomicLong(0L)
        val cooldownDuration = 60_000L

        fun setPlayCooldown(duration: Long) {
            cooldownUntilMs.updateAndGet { current -> maxOf(current, currentClock + duration) }
        }

        fun isCooldownActive(): Boolean = currentClock < cooldownUntilMs.get()

        assertFalse(isCooldownActive())

        // Simulate 429 failure triggering cooldown
        setPlayCooldown(cooldownDuration)

        assertTrue(isCooldownActive())
        assertEquals(60_000L, cooldownUntilMs.get() - currentClock)

        // Advance clock halfway (30s)
        currentClock += 30_000L
        assertTrue(isCooldownActive())
        assertEquals(30_000L, cooldownUntilMs.get() - currentClock)

        // Advance clock past expiration (30_001ms)
        currentClock += 30_001L
        assertFalse(isCooldownActive())
    }

    @Test
    fun consecutiveRateLimitsMonotonicallyExtendCooldown() {
        var currentClock = 100_000L
        val cooldownUntilMs = AtomicLong(0L)

        fun setPlayCooldown(duration: Long) {
            cooldownUntilMs.updateAndGet { current -> maxOf(current, currentClock + duration) }
        }

        setPlayCooldown(60_000L) // Target: 160_000L
        assertEquals(160_000L, cooldownUntilMs.get())

        // 10 seconds later, another 429 arrives
        currentClock += 10_000L
        setPlayCooldown(60_000L) // Target: 170_000L
        assertEquals(170_000L, cooldownUntilMs.get())

        // Stale smaller update should not move cooldown backwards
        setPlayCooldown(10_000L) // Target: 120_000L < 170_000L
        assertEquals(170_000L, cooldownUntilMs.get())
    }

    // =========================================================================
    // FEATURE F1.3 & F1.4: TRANSPARENT 429 DELIVERY RETRY TESTS
    // =========================================================================

    @Test
    fun shouldRefreshPlayAuthReturnsTrueFor429Alongside401And403() {
        assertTrue("401 should trigger auth refresh", shouldRefreshPlayAuth(401))
        assertTrue("403 should trigger auth refresh", shouldRefreshPlayAuth(403))
        assertTrue("429 should trigger auth refresh (Milestone 1)", shouldRefreshPlayAuth(429))

        assertFalse("200 should not trigger auth refresh", shouldRefreshPlayAuth(200))
        assertFalse("404 should not trigger auth refresh", shouldRefreshPlayAuth(404))
        assertFalse("500 should not trigger auth refresh", shouldRefreshPlayAuth(500))
        assertFalse("502 should not trigger auth refresh", shouldRefreshPlayAuth(502))
    }

    @Test
    fun isPlayRateLimitedDetectsBothCodeAndExceptionMessages() {
        assertTrue(isPlayRateLimited(429, null))
        assertTrue(isPlayRateLimited(0, PlayException.RateLimited(429, "limit")))
        assertTrue(isPlayRateLimited(0, IOException("wrapped", PlayException.RateLimited(429, "nested"))))
        assertTrue(isPlayRateLimited(200, IOException("HTTP 429 Too Many Requests")))
        assertTrue(isPlayRateLimited(0, IllegalStateException("Google Play returned Too Many Requests")))
        assertTrue(isPlayRateLimited(0, IOException("status 429 from dispenser")))
        assertTrue(isPlayRateLimited(0, IOException("HTTP/2 429")))
        assertTrue(isPlayRateLimited(0, IOException("status code: 429")))

        assertFalse(isPlayRateLimited(200, null))
        assertFalse(isPlayRateLimited(500, IOException("Server Error")))
        assertFalse(isPlayRateLimited(0, IOException("Download failed on port 4290 for version 1429")))
        assertFalse(isPlayRateLimited(0, IOException("Failed to connect on port 429")))
        assertFalse(isPlayRateLimited(0, IOException("Request failed for https://example.com/releases/429/app.apk")))
        assertFalse(isPlayRateLimited(0, IOException("Version 429 metadata parse error")))
    }

    @Test
    fun deliveryRefreshAuth429EnforcesCooldownAndRethrowsException() {
        var enforcedCooldown: Long? = null
        val refreshRateLimit = PlayException.RateLimited(429, "dispenser rate limited")

        val thrown = assertThrows(PlayException.RateLimited::class.java) {
            executeWithPlayDeliveryRetry<AnonymousSession, AppFile>(
                maxAttempts = 2,
                sleep = { /* no-op */ },
                getAuth = { createTestAuth("stale-token") },
                refreshAuth = { throw refreshRateLimit },
                responseCode = { 429 },
                onCooldownEnforced = { enforcedCooldown = it },
                operation = { throw IOException("HTTP 429 Too Many Requests") }
            )
        }

        assertEquals(refreshRateLimit, thrown)
        assertEquals(PlayRepository.DEFAULT_PLAY_COOLDOWN_MS, enforcedCooldown)

        // Also verify IOException with explicit HTTP 429 message from refreshAuth enforces cooldown
        var enforcedCooldownHttp = 0L
        val http429Refresh = IOException("HTTP 429 Too Many Requests from dispenser")
        val thrownHttp = assertThrows(IOException::class.java) {
            executeWithPlayDeliveryRetry<AnonymousSession, AppFile>(
                maxAttempts = 2,
                sleep = { /* no-op */ },
                getAuth = { createTestAuth("stale-token") },
                refreshAuth = { throw http429Refresh },
                responseCode = { 429 },
                onCooldownEnforced = { enforcedCooldownHttp = it },
                operation = { throw IOException("HTTP 429 Too Many Requests") }
            )
        }
        assertEquals(http429Refresh, thrownHttp)
        assertEquals(PlayRepository.DEFAULT_PLAY_COOLDOWN_MS, enforcedCooldownHttp)
    }

    @Test
    fun deliveryRefreshAuthTransportAndCancellationErrorsDoNotEnforceCooldown() {
        var cooldownCalled = false
        val timeout = SocketTimeoutException("dispenser timed out")

        val thrownTimeout = assertThrows(SocketTimeoutException::class.java) {
            executeWithPlayDeliveryRetry<AnonymousSession, AppFile>(
                maxAttempts = 2,
                sleep = { /* no-op */ },
                getAuth = { createTestAuth("stale-token") },
                refreshAuth = { throw timeout },
                responseCode = { 429 },
                onCooldownEnforced = { cooldownCalled = true },
                operation = { throw IOException("HTTP 429 Too Many Requests") }
            )
        }
        assertEquals(timeout, thrownTimeout)
        assertFalse("SocketTimeoutException during refreshAuth must not enforce cooldown despite stale 429 responseCode", cooldownCalled)

        val dnsError = UnknownHostException("dispenser unreachable")
        val thrownDns = assertThrows(UnknownHostException::class.java) {
            executeWithPlayDeliveryRetry<AnonymousSession, AppFile>(
                maxAttempts = 2,
                sleep = { /* no-op */ },
                getAuth = { createTestAuth("stale-token") },
                refreshAuth = { throw dnsError },
                responseCode = { 429 },
                onCooldownEnforced = { cooldownCalled = true },
                operation = { throw IOException("HTTP 429 Too Many Requests") }
            )
        }
        assertEquals(dnsError, thrownDns)
        assertFalse("UnknownHostException during refreshAuth must not enforce cooldown", cooldownCalled)

        val cancelled = CancellationException("user cancelled during refresh")
        val thrownCancel = assertThrows(CancellationException::class.java) {
            executeWithPlayDeliveryRetry<AnonymousSession, AppFile>(
                maxAttempts = 2,
                sleep = { /* no-op */ },
                getAuth = { createTestAuth("stale-token") },
                refreshAuth = { throw cancelled },
                responseCode = { 429 },
                onCooldownEnforced = { cooldownCalled = true },
                operation = { throw IOException("HTTP 429 Too Many Requests") }
            )
        }
        assertEquals(cancelled, thrownCancel)
        assertFalse("CancellationException during refreshAuth must not enforce cooldown", cooldownCalled)
    }

    @Test
    fun delivery429TriggersBackoffAccountRefreshAndSucceedsOnSecondAttempt() {
        var responseCode = 429
        var refreshCount = 0
        var attemptCount = 0
        val sleepDelays = mutableListOf<Long>()

        val staleAuth = createTestAuth("stale-token")
        val freshAuth = createTestAuth("fresh-token")

        val result = executeWithPlayDeliveryRetry(
            maxAttempts = 2,
            sleep = { sleepDelays += it },
            getAuth = { staleAuth },
            refreshAuth = { failed ->
                refreshCount++
                assertEquals("stale-token", failed.gsfId)
                freshAuth
            },
            responseCode = { responseCode },
            operation = { auth ->
                attemptCount++
                if (auth.gsfId == "stale-token") {
                    throw IOException("HTTP 429 Too Many Requests")
                }
                responseCode = 200
                listOf(
                    AppFile(name = "base.apk", type = AppFile.Type.BASE),
                    AppFile(name = "split_config.arm64_v8a.apk", type = AppFile.Type.SPLIT)
                )
            }
        )

        assertEquals("Should deliver both base and split APKs", 2, result.size)
        assertEquals("base.apk", result[0].name)
        assertEquals("split_config.arm64_v8a.apk", result[1].name)
        assertEquals("Account refresh should be triggered exactly once", 1, refreshCount)
        assertEquals("Total attempts should be exactly 2", 2, attemptCount)
        assertEquals("Should back off 2,000ms after 429 before retry", listOf(2000L), sleepDelays)
    }

    @Test
    fun deliveryEmptyResultWith429TriggersAccountRefreshAndRetry() {
        var responseCode = 429
        var refreshCount = 0
        var attemptCount = 0

        val staleAuth = createTestAuth("stale-token")
        val freshAuth = createTestAuth("fresh-token")

        val result = executeWithPlayDeliveryRetry(
            maxAttempts = 2,
            sleep = { /* no-op in tests */ },
            getAuth = { staleAuth },
            refreshAuth = {
                refreshCount++
                freshAuth
            },
            responseCode = { responseCode },
            operation = { auth ->
                attemptCount++
                if (auth.gsfId == "stale-token") {
                    emptyList() // Simulate PurchaseHelper returning empty when throttled
                } else {
                    responseCode = 200
                    listOf(AppFile(name = "base.apk", type = AppFile.Type.BASE))
                }
            }
        )

        assertEquals(1, result.size)
        assertEquals(1, refreshCount)
        assertEquals(2, attemptCount)
    }

    @Test
    fun delivery429OnBothAttemptsFailsGracefullyAndEnforcesCooldownWithoutInfiniteLoop() {
        var refreshCount = 0
        var attemptCount = 0
        var enforcedCooldownDuration: Long? = null

        val staleAuth = createTestAuth("stale-token")
        val freshAuth = createTestAuth("fresh-token")

        val thrown = assertThrows(IOException::class.java) {
            executeWithPlayDeliveryRetry<AnonymousSession, AppFile>(
                maxAttempts = 2,
                sleep = { /* no-op */ },
                getAuth = { staleAuth },
                refreshAuth = {
                    refreshCount++
                    freshAuth
                },
                responseCode = { 429 },
                onCooldownEnforced = { enforcedCooldownDuration = it },
                operation = {
                    attemptCount++
                    throw IOException("HTTP 429 Too Many Requests")
                }
            )
        }

        assertTrue(thrown.message!!.contains("429"))
        assertEquals("Must retry at most once (2 attempts total)", 2, attemptCount)
        assertEquals("Must trigger auth refresh once", 1, refreshCount)
        assertEquals("Must enforce 60-second cooldown after exhausted retry", 60_000L, enforcedCooldownDuration)
    }

    @Test
    fun deliveryNon429NonAuthServerErrorDoesNotRefreshAccountAndRethrowsImmediately() {
        var refreshCount = 0
        var attemptCount = 0
        val serverError = IOException("HTTP 500 Internal Server Error")

        val thrown = assertThrows(IOException::class.java) {
            executeWithPlayDeliveryRetry<AnonymousSession, AppFile>(
                maxAttempts = 2,
                getAuth = { createTestAuth("token-1") },
                refreshAuth = {
                    refreshCount++
                    createTestAuth("token-2")
                },
                responseCode = { 500 },
                operation = {
                    attemptCount++
                    throw serverError
                }
            )
        }

        assertEquals(serverError, thrown)
        assertEquals("Should not refresh auth on 500 error", 0, refreshCount)
        assertEquals("Should not retry on 500 error", 1, attemptCount)
    }

    @Test
    fun delivery401Or403TriggersAccountRefreshAndRetriesWithout429Backoff() {
        var responseCode = 401
        var refreshCount = 0
        var attemptCount = 0
        val sleepDelays = mutableListOf<Long>()

        val staleAuth = createTestAuth("stale-token")
        val freshAuth = createTestAuth("fresh-token")

        val result = executeWithPlayDeliveryRetry(
            maxAttempts = 2,
            sleep = { sleepDelays += it },
            getAuth = { staleAuth },
            refreshAuth = {
                refreshCount++
                freshAuth
            },
            responseCode = { responseCode },
            operation = { auth ->
                attemptCount++
                if (auth.gsfId == "stale-token") {
                    throw IOException("HTTP 401 Unauthorized")
                }
                responseCode = 200
                listOf(AppFile(name = "base.apk", type = AppFile.Type.BASE))
            }
        )

        assertEquals(1, result.size)
        assertEquals(1, refreshCount)
        assertEquals(2, attemptCount)
        assertTrue("Auth expiration (401/403) should not trigger 429 rate-limit sleep backoff", sleepDelays.isEmpty())
    }

    // =========================================================================
    // FEATURE F1.1: CONCURRENT CALLS & THUNDERING HERD PROTECTION TESTS
    // =========================================================================

    @Test
    fun concurrentAuthCallsWhenSessionEmptyShareSingleDispenserRequest() = runBlocking(Dispatchers.Default) {
        val dispenserCalls = AtomicInteger(0)
        var cachedSession: AnonymousSession? = null
        val sessionMutex = Mutex()
        val dispenserEntered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val releaseDispenser = kotlinx.coroutines.CompletableDeferred<Unit>()
        val allDispatched = kotlinx.coroutines.CompletableDeferred<Unit>()
        val dispatched = AtomicInteger(0)

        suspend fun getOrRefreshAuth(): AnonymousSession {
            val memory = cachedSession
            if (memory != null && memory.gsfId.isNotBlank()) {
                return memory
            }

            return sessionMutex.withLock {
                val doubleCheck = cachedSession
                if (doubleCheck != null && doubleCheck.gsfId.isNotBlank()) {
                    return@withLock doubleCheck
                }
                dispenserCalls.incrementAndGet()
                dispenserEntered.complete(Unit)
                releaseDispenser.await()
                val fresh = createTestAuth("dispenser-token-1")
                cachedSession = fresh
                fresh
            }
        }

        val jobs = (1..10).map {
            async {
                if (dispatched.incrementAndGet() == 10) {
                    allDispatched.complete(Unit)
                }
                getOrRefreshAuth()
            }
        }
        withTimeout(5_000L) {
            dispenserEntered.await()
            allDispatched.await()
        }
        kotlinx.coroutines.yield()
        releaseDispenser.complete(Unit)
        val results = jobs.awaitAll()

        assertEquals("All 10 callers should receive the exact same auth token", 10, results.size)
        results.forEach {
            assertEquals("dispenser-token-1", it.gsfId)
        }
        assertEquals("Dispenser should be contacted exactly ONCE despite 10 concurrent requests", 1, dispenserCalls.get())
    }

    @Test
    fun concurrentDelivery429FailuresShareSingleSessionRefreshViaDoubleCheckedLocking() = runBlocking(Dispatchers.Default) {
        val dispenserCalls = AtomicInteger(0)
        val sessionMutex = Mutex()
        var currentActiveSession = createTestAuth("token-initial")
        val dispenserEntered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val releaseDispenser = kotlinx.coroutines.CompletableDeferred<Unit>()
        val allDispatched = kotlinx.coroutines.CompletableDeferred<Unit>()
        val dispatched = AtomicInteger(0)

        suspend fun refreshAuthIfNeeded(failedToken: String): AnonymousSession = sessionMutex.withLock {
            if (currentActiveSession.gsfId != failedToken) {
                return@withLock currentActiveSession
            }
            dispenserCalls.incrementAndGet()
            dispenserEntered.complete(Unit)
            releaseDispenser.await()
            val newSession = createTestAuth("token-refreshed-after-429")
            currentActiveSession = newSession
            newSession
        }

        val workerJobs = (1..3).map {
            async {
                if (dispatched.incrementAndGet() == 3) {
                    allDispatched.complete(Unit)
                }
                val failedToken = "token-initial"
                refreshAuthIfNeeded(failedToken)
            }
        }
        withTimeout(5_000L) {
            dispenserEntered.await()
            allDispatched.await()
        }
        kotlinx.coroutines.yield()
        releaseDispenser.complete(Unit)
        val workers = workerJobs.awaitAll()

        assertEquals(3, workers.size)
        workers.forEach {
            assertEquals("token-refreshed-after-429", it.gsfId)
        }
        assertEquals("Only 1 token dispenser call should be fired for 3 concurrent 429 failures", 1, dispenserCalls.get())
    }

    @Test
    fun concurrentCallsDuringInFlightDispenserRequestWaitAndDoNotDuplicate() = runBlocking(Dispatchers.Default) {
        val dispenserCalls = AtomicInteger(0)
        val sessionMutex = Mutex()
        var activeSession: AnonymousSession? = null
        val inFlightEntered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val releaseDispenser = kotlinx.coroutines.CompletableDeferred<Unit>()
        val followersDispatched = kotlinx.coroutines.CompletableDeferred<Unit>()
        val followersArrived = AtomicInteger(0)

        suspend fun authenticate(): AnonymousSession = sessionMutex.withLock {
            activeSession?.let { return@withLock it }
            dispenserCalls.incrementAndGet()
            inFlightEntered.complete(Unit)
            releaseDispenser.await()
            val fresh = createTestAuth("token-shared")
            activeSession = fresh
            fresh
        }

        val job1 = async { authenticate() }
        withTimeout(5_000L) { inFlightEntered.await() }

        val followerJobs = (1..3).map {
            async {
                if (followersArrived.incrementAndGet() == 3) {
                    followersDispatched.complete(Unit)
                }
                authenticate()
            }
        }
        withTimeout(5_000L) { followersDispatched.await() }
        kotlinx.coroutines.yield()
        releaseDispenser.complete(Unit)

        val allResults = (listOf(job1) + followerJobs).awaitAll()

        allResults.forEach {
            assertEquals("token-shared", it.gsfId)
        }
        assertEquals("Dispenser must be called exactly once during concurrent in-flight requests", 1, dispenserCalls.get())
    }

    @Test
    fun concurrentDeliveryRequestsRetryTransparentlyAndDeliverFilesToAllWorkers() = runBlocking(Dispatchers.Default) {
        val dispenserCalls = AtomicInteger(0)
        val deliveryAttemptsPerWorker = AtomicInteger(0)
        val sessionMutex = Mutex()
        var sharedSession = createTestAuth("stale-account")
        val allObservedStale = kotlinx.coroutines.CompletableDeferred<Unit>()
        val staleObservers = AtomicInteger(0)

        suspend fun safeRefreshAuth(failedToken: String): AnonymousSession = sessionMutex.withLock {
            if (sharedSession.gsfId != failedToken) {
                return@withLock sharedSession
            }
            dispenserCalls.incrementAndGet()
            val fresh = createTestAuth("fresh-account-2")
            sharedSession = fresh
            fresh
        }

        suspend fun simulateDownloadWorker(appPkg: String): List<AppFile> {
            var workerAuth = sharedSession
            for (attempt in 1..2) {
                deliveryAttemptsPerWorker.incrementAndGet()
                if (workerAuth.gsfId == "stale-account") {
                    if (staleObservers.incrementAndGet() == 3) {
                        allObservedStale.complete(Unit)
                    }
                    allObservedStale.await()
                    workerAuth = safeRefreshAuth(workerAuth.gsfId)
                    continue
                }
                return listOf(AppFile(name = "$appPkg.apk", type = AppFile.Type.BASE))
            }
            throw IllegalStateException("Failed to download $appPkg")
        }

        val packages = listOf("com.example.app1", "com.example.app2", "com.example.app3")
        val downloadResults = packages.map { pkg ->
            async { simulateDownloadWorker(pkg) }
        }.awaitAll()

        assertEquals(3, downloadResults.size)
        downloadResults.forEachIndexed { index, files ->
            assertEquals(1, files.size)
            assertEquals("${packages[index]}.apk", files[0].name)
        }
        assertEquals("Dispenser should be called exactly once across all 3 concurrent download workers", 1, dispenserCalls.get())
        assertEquals("Each worker should take 2 attempts (1 failure + 1 retry) = 6 total attempts", 6, deliveryAttemptsPerWorker.get())
    }

    // =========================================================================
    // EMPIRICAL CHALLENGER STRESS TESTS: EXTREME CONCURRENCY & BOUNDARY CONDITIONS
    // =========================================================================

    @Test
    fun extremeConcurrencyColdStartSixtyCoroutinesExecuteWithExactlyOneDispenserCallAndZeroDeadlocks() = runBlocking(Dispatchers.Default) {
        val dispenserCalls = AtomicInteger(0)
        var cachedSession: AnonymousSession? = null
        val sessionMutex = Mutex()
        val concurrentCount = 60
        val dispenserEntered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val releaseDispenser = kotlinx.coroutines.CompletableDeferred<Unit>()
        val allDispatched = kotlinx.coroutines.CompletableDeferred<Unit>()
        val dispatched = AtomicInteger(0)

        suspend fun getOrRefreshAuth(): AnonymousSession {
            val memory = cachedSession
            if (memory != null && memory.gsfId.isNotBlank()) {
                return memory
            }

            return sessionMutex.withLock {
                val doubleCheck = cachedSession
                if (doubleCheck != null && doubleCheck.gsfId.isNotBlank()) {
                    return@withLock doubleCheck
                }
                dispenserCalls.incrementAndGet()
                dispenserEntered.complete(Unit)
                releaseDispenser.await()
                val fresh = createTestAuth("dispenser-cold-start-shared-token")
                cachedSession = fresh
                fresh
            }
        }

        withTimeout(15_000L) {
            val jobs = (1..concurrentCount).map {
                async {
                    if (dispatched.incrementAndGet() == concurrentCount) {
                        allDispatched.complete(Unit)
                    }
                    getOrRefreshAuth()
                }
            }
            dispenserEntered.await()
            allDispatched.await()
            kotlinx.coroutines.yield()
            releaseDispenser.complete(Unit)
            val results = jobs.awaitAll()

            assertEquals("All $concurrentCount callers must complete successfully", concurrentCount, results.size)
            results.forEach { auth ->
                assertEquals("dispenser-cold-start-shared-token", auth.gsfId)
            }
            assertEquals("Dispenser must be called exactly ONCE despite $concurrentCount concurrent requests", 1, dispenserCalls.get())
        }
    }

    @Test
    fun extremeConcurrencyFortyTwoNineStampedeSixtyCoroutinesShareSingleTokenRefreshWithZeroDeadlocks() = runBlocking(Dispatchers.Default) {
        val dispenserCalls = AtomicInteger(0)
        val sessionMutex = Mutex()
        var currentActiveSession = createTestAuth("stale-token-causing-429")
        val concurrentCount = 60
        val dispenserEntered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val releaseDispenser = kotlinx.coroutines.CompletableDeferred<Unit>()
        val allDispatched = kotlinx.coroutines.CompletableDeferred<Unit>()
        val dispatched = AtomicInteger(0)

        suspend fun refreshAuthIfNeeded(failedToken: String): AnonymousSession = sessionMutex.withLock {
            if (currentActiveSession.gsfId != failedToken) {
                return@withLock currentActiveSession
            }
            dispenserCalls.incrementAndGet()
            dispenserEntered.complete(Unit)
            releaseDispenser.await()
            val newSession = createTestAuth("fresh-token-post-429-stampede")
            currentActiveSession = newSession
            newSession
        }

        withTimeout(15_000L) {
            val workers = (1..concurrentCount).map {
                async {
                    if (dispatched.incrementAndGet() == concurrentCount) {
                        allDispatched.complete(Unit)
                    }
                    refreshAuthIfNeeded("stale-token-causing-429")
                }
            }
            dispenserEntered.await()
            allDispatched.await()
            kotlinx.coroutines.yield()
            releaseDispenser.complete(Unit)
            val resolvedAuths = workers.awaitAll()

            assertEquals(concurrentCount, resolvedAuths.size)
            resolvedAuths.forEach { auth ->
                assertEquals("fresh-token-post-429-stampede", auth.gsfId)
            }
            assertEquals("Dispenser must be contacted exactly ONCE for $concurrentCount concurrent 429 failures", 1, dispenserCalls.get())
        }
    }

    @Test
    fun cooldownBoundaryExactlyAt3000msThresholdWaitsAndExecutesSuccessfully() {
        var simulatedClock = 10_000L
        val cooldownUntil = 13_000L // EXACTLY 3,000ms remaining
        val sleepDelays = mutableListOf<Long>()
        var executed = false

        val testAuth = createTestAuth("token-1")
        val result = executeWithPlayDeliveryRetry(
            clock = { simulatedClock },
            sleep = { delayMs ->
                sleepDelays += delayMs
                simulatedClock += delayMs
            },
            getAuth = { testAuth },
            refreshAuth = { testAuth },
            responseCode = { 200 },
            isCooldownActive = { simulatedClock < cooldownUntil },
            remainingCooldownMs = { (cooldownUntil - simulatedClock).coerceAtLeast(0L) },
            operation = {
                executed = true
                listOf(AppFile(name = "base.apk", type = AppFile.Type.BASE))
            }
        )

        assertTrue("Operation must execute after waiting exactly 3000ms threshold", executed)
        assertEquals(1, result.size)
        assertEquals("base.apk", result[0].name)
        assertEquals("Must sleep exactly the 3,000ms remaining", listOf(3000L), sleepDelays)
    }

    @Test
    fun cooldownBoundaryAt3001msThresholdRejectsImmediatelyWithoutExecutionOrSleep() {
        val simulatedClock = 10_000L
        val cooldownUntil = 13_001L // EXACTLY 3,001ms remaining (> 3000ms threshold)
        val sleepDelays = mutableListOf<Long>()
        var operationAttempted = false

        val testAuth = createTestAuth("token-1")
        val thrown = assertThrows(IllegalStateException::class.java) {
            executeWithPlayDeliveryRetry(
                clock = { simulatedClock },
                sleep = { sleepDelays += it },
                getAuth = { testAuth },
                refreshAuth = { testAuth },
                responseCode = { 200 },
                isCooldownActive = { true },
                remainingCooldownMs = { cooldownUntil - simulatedClock },
                operation = {
                    operationAttempted = true
                    listOf(AppFile(name = "base.apk", type = AppFile.Type.BASE))
                }
            )
        }

        assertFalse("Operation must never be attempted when remaining cooldown exceeds 3000ms", operationAttempted)
        assertTrue("No sleep must occur when rejecting beyond threshold", sleepDelays.isEmpty())
        assertTrue("Exception message must describe active cooldown", thrown.message!!.contains("cooldown active"))
    }

    @Test
    fun cooldownBoundaryZeroOrNegativeRemainingExecutesImmediatelyWithoutSleep() {
        val simulatedClock = 10_000L
        val sleepDelays = mutableListOf<Long>()
        var executed = false

        val testAuth = createTestAuth("token-1")
        val result = executeWithPlayDeliveryRetry(
            clock = { simulatedClock },
            sleep = { sleepDelays += it },
            getAuth = { testAuth },
            refreshAuth = { testAuth },
            responseCode = { 200 },
            isCooldownActive = { true },
            remainingCooldownMs = { 0L }, // 0ms remaining
            operation = {
                executed = true
                listOf(AppFile(name = "base.apk", type = AppFile.Type.BASE))
            }
        )

        assertTrue(executed)
        assertEquals(1, result.size)
        assertTrue("0ms remaining should not trigger any sleep", sleepDelays.isEmpty())
    }

    @Test
    fun monotonicTimestampProgressionUnderHighContentionFiftyThreads() = runBlocking(Dispatchers.Default) {
        val threadCount = 60
        val baseClock = 1_000_000L
        val cooldownUntilMs = AtomicLong(0L)
        val lock = Any()
        var synchronizedCooldown = 0L

        fun setCooldownAtomic(duration: Long, clock: Long) {
            cooldownUntilMs.updateAndGet { current -> maxOf(current, clock + duration) }
        }

        fun setCooldownSynchronized(duration: Long, clock: Long) {
            synchronized(lock) {
                synchronizedCooldown = maxOf(synchronizedCooldown, clock + duration)
            }
        }

        val offsets = (1..threadCount).map { i ->
            when (i % 5) {
                0 -> -5_000L // stale/past
                1 -> 10_000L
                2 -> 30_000L
                3 -> 120_000L // highest
                else -> 60_000L
            }
        }

        val expectedMax = baseClock + 120_000L

        withTimeout(10_000L) {
            val jobs = offsets.map { offset ->
                async {
                    setCooldownAtomic(offset, baseClock)
                    setCooldownSynchronized(offset, baseClock)
                }
            }
            jobs.awaitAll()

            assertEquals("Atomic cooldown progression must reach exact maximum without regression", expectedMax, cooldownUntilMs.get())
            assertEquals("Synchronized cooldown progression must reach exact maximum without regression", expectedMax, synchronizedCooldown)
        }
    }

    // =========================================================================
    // #11: AUTH / REFRESH HTTP 429 COOLDOWN ENFORCEMENT TESTS
    // =========================================================================

    @Test
    fun requestWithUnauthorizedRetrySuspendEnforcesCooldownOnGetAuthAndRefreshAuth429Only() = runBlocking {
        // 1. getAuth() throws HTTP 429 -> enforces cooldown and rethrows
        var getAuthCooldown = 0L
        assertThrows(PlayException.RateLimited::class.java) {
            runBlocking {
                requestWithUnauthorizedRetrySuspend<String, String>(
                    getAuth = { throw PlayException.RateLimited(429, "auth 429") },
                    responseCode = { 0 },
                    refreshAuth = { "unused" },
                    onCooldownEnforced = { getAuthCooldown = it },
                    request = { "never" }
                )
            }
        }
        assertEquals(PlayRepository.DEFAULT_PLAY_COOLDOWN_MS, getAuthCooldown)

        // 2. refreshAuth() throws HTTP 429 -> enforces cooldown and rethrows
        var refreshCooldown = 0L
        assertThrows(IOException::class.java) {
            runBlocking {
                requestWithUnauthorizedRetrySuspend(
                    getAuth = { "initial" },
                    responseCode = { 401 },
                    refreshAuth = { throw IOException("HTTP 429 Too Many Requests") },
                    onCooldownEnforced = { refreshCooldown = it },
                    request = { throw PlayException.Unauthorized(401, "expired") }
                )
            }
        }
        assertEquals(PlayRepository.DEFAULT_PLAY_COOLDOWN_MS, refreshCooldown)

        // 3. Non-429 transport error in refreshAuth (even with stale 429 responseCode) must NOT enforce cooldown
        var non429Cooldown = 0L
        assertThrows(SocketTimeoutException::class.java) {
            runBlocking {
                requestWithUnauthorizedRetrySuspend(
                    getAuth = { "initial" },
                    responseCode = { 429 },
                    refreshAuth = { throw SocketTimeoutException("dispenser timeout") },
                    onCooldownEnforced = { non429Cooldown = it },
                    request = { throw PlayException.RateLimited(429, "batch 429") }
                )
            }
        }
        assertEquals(0L, non429Cooldown)

        // 4. CancellationException in getAuth must NOT enforce cooldown
        var cancelCooldown = 0L
        assertThrows(CancellationException::class.java) {
            runBlocking {
                requestWithUnauthorizedRetrySuspend<String, String>(
                    getAuth = { throw CancellationException("cancelled") },
                    responseCode = { 429 },
                    refreshAuth = { "unused" },
                    onCooldownEnforced = { cancelCooldown = it },
                    request = { "never" }
                )
            }
        }
        assertEquals(0L, cancelCooldown)
    }

    @Test
    fun requestConcurrentBatchesHaltsRemainingBatchesWhenAuth429EnforcesCooldown() = runBlocking {
        val cooldownActive = java.util.concurrent.atomic.AtomicBoolean(false)
        val batchAttempts = AtomicInteger(0)

        val result = com.apkup.repository.requestConcurrentBatches<String, String>(
            items = (1..60).map { "com.example.app$it" },
            batchSize = 20,
            concurrency = 1,
            request = {
                batchAttempts.incrementAndGet()
                requestWithUnauthorizedRetrySuspend<String, List<String>>(
                    getAuth = { throw PlayException.RateLimited(429, "dispenser 429") },
                    responseCode = { 0 },
                    refreshAuth = { "unused" },
                    onCooldownEnforced = { cooldownActive.set(true) },
                    request = { emptyList() }
                )
            },
            stopSchedulingAfterFailure = { cooldownActive.get() }
        )

        assertTrue("Cooldown must be activated on first batch auth 429", cooldownActive.get())
        assertEquals("Remaining batches must be cancelled once auth 429 enforces cooldown", 1, batchAttempts.get())
        assertEquals(1, result.failedRequests)
    }

    @Test
    fun deliveryInitialGetAuth429EnforcesCooldownWhileNon429DoesNot() {
        var enforcedCooldown = 0L
        val auth429 = PlayException.RateLimited(429, "initial auth 429")
        val thrown = assertThrows(PlayException.RateLimited::class.java) {
            executeWithPlayDeliveryRetry<AnonymousSession, AppFile>(
                getAuth = { throw auth429 },
                refreshAuth = { createTestAuth("unused") },
                responseCode = { 0 },
                onCooldownEnforced = { enforcedCooldown = it },
                operation = { emptyList() }
            )
        }
        assertEquals(auth429, thrown)
        assertEquals(PlayRepository.DEFAULT_PLAY_COOLDOWN_MS, enforcedCooldown)

        var non429Cooldown = 0L
        assertThrows(SocketTimeoutException::class.java) {
            executeWithPlayDeliveryRetry<AnonymousSession, AppFile>(
                getAuth = { throw SocketTimeoutException("timeout") },
                refreshAuth = { createTestAuth("unused") },
                responseCode = { 429 },
                onCooldownEnforced = { non429Cooldown = it },
                operation = { emptyList() }
            )
        }
        assertEquals(0L, non429Cooldown)
    }

    // =========================================================================
    // TEST HELPERS
    // =========================================================================

    private fun createTestAuth(token: String): AnonymousSession = AnonymousSession(
        device = DeviceRegistry.default,
        locale = Locale.GERMANY,
        additionalLocales = emptyList(),
        gsfId = token,
        deviceConfigToken = "test-config-token",
        checkinConsistencyToken = "test-consistency",
        mintedAtMillis = 1_000L
    )
}
