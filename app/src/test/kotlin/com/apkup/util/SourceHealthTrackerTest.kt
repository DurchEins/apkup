package com.apkup.util

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class SourceHealthTrackerTest {

    @Before
    fun setUp() {
        SourceHealthTracker.clear()
    }

    @After
    fun tearDown() {
        SourceHealthTracker.clear()
    }

    @Test
    fun `case-insensitive writes and reads share one entry and preserve first trimmed name`() {
        SourceHealthTracker.recordCooldown(
            sourceName = "  APKMirror  ",
            cooldownUntilMillis = 120_000L,
            reason = "Cloudflare challenge"
        )
        SourceHealthTracker.recordSuccess(
            sourceName = "ApkMirror",
            foundUpdates = 3,
            durationMillis = 450L,
            nowMillis = 50_000L
        )
        SourceHealthTracker.recordRateLimit(
            sourceName = "apkmirror",
            remaining = 5,
            total = 60,
            resetAtMillis = 180_000L
        )

        val map = SourceHealthTracker.entriesFlow.value
        assertEquals(1, map.size)

        val upperLookup = map["APKMirror"]
        val camelLookup = map["ApkMirror"]
        val lowerLookup = map["apkmirror"]

        assertNotNull(upperLookup)
        assertSame(upperLookup, camelLookup)
        assertSame(upperLookup, lowerLookup)
        assertEquals("APKMirror", upperLookup!!.sourceName)
        assertEquals(120_000L, upperLookup.cooldownUntilMillis)
        assertEquals(50_000L, upperLookup.lastSuccessMillis)
        assertEquals(3, upperLookup.lastFoundUpdates)
        assertEquals(450L, upperLookup.lastDurationMillis)
        assertEquals(5, upperLookup.rateLimitRemaining)
        assertEquals(60, upperLookup.rateLimitTotal)
        assertEquals(180_000L, upperLookup.rateLimitResetAtMillis)
        // Active cooldown preserves lastErrorMessage on recordSuccess
        assertEquals("Cloudflare challenge", upperLookup.lastErrorMessage)

        val snapshot = SourceHealthTracker.snapshot()
        assertEquals(1, snapshot.size)
        assertEquals("APKMirror", snapshot.single().sourceName)
    }

    @Test
    fun `hasRecentError is false on identical timestamps and true only when error is strictly newer`() {
        val noError = SourceHealthEntry(sourceName = "GitHub", lastSuccessMillis = 1_000L, lastErrorMillis = 0L)
        assertFalse(noError.hasRecentError)

        val errorWithoutSuccess = SourceHealthEntry(sourceName = "GitHub", lastSuccessMillis = 0L, lastErrorMillis = 1_000L)
        assertTrue(errorWithoutSuccess.hasRecentError)

        val sameTick = SourceHealthEntry(sourceName = "GitHub", lastSuccessMillis = 1_000L, lastErrorMillis = 1_000L)
        assertFalse(sameTick.hasRecentError)

        val errorAfterSuccess = SourceHealthEntry(sourceName = "GitHub", lastSuccessMillis = 1_000L, lastErrorMillis = 1_001L)
        assertTrue(errorAfterSuccess.hasRecentError)

        val successAfterError = SourceHealthEntry(sourceName = "GitHub", lastSuccessMillis = 1_002L, lastErrorMillis = 1_001L)
        assertFalse(successAfterError.hasRecentError)

        // End-to-end via tracker in the same millisecond tick
        SourceHealthTracker.recordError("GitHub", message = "HTTP 500", nowMillis = 2_000L)
        assertTrue(SourceHealthTracker.entriesFlow.value["github"]!!.hasRecentError)

        SourceHealthTracker.recordSuccess("GitHub", foundUpdates = 1, nowMillis = 2_000L)
        assertFalse(SourceHealthTracker.entriesFlow.value["GitHub"]!!.hasRecentError)
        assertEquals("", SourceHealthTracker.entriesFlow.value["GitHub"]!!.lastErrorMessage)
    }

    @Test
    fun `concurrent writes across threads do not lose entries or corrupt snapshots`() {
        val threadCount = 8
        val sourcesPerThread = 25
        val executor = Executors.newFixedThreadPool(threadCount)
        val startLatch = CountDownLatch(1)
        val doneLatch = CountDownLatch(threadCount)
        val failures = java.util.concurrent.CopyOnWriteArrayList<Throwable>()

        for (t in 0 until threadCount) {
            executor.submit {
                try {
                    startLatch.await(5, TimeUnit.SECONDS)
                    for (i in 0 until sourcesPerThread) {
                        val uniqueName = "Source_${t}_$i"
                        SourceHealthTracker.recordSuccess(uniqueName, foundUpdates = i, durationMillis = 10L, nowMillis = 1_000L + i)
                        // Also contend on a shared source with varying casing
                        val sharedVariant = if ((t + i) % 2 == 0) "APKMirror" else "ApkMirror"
                        SourceHealthTracker.recordCooldown(sharedVariant, cooldownUntilMillis = (t * 1_000L) + i + 10_000L)
                        // Interleave snapshot reads to ensure no ConcurrentModificationException
                        SourceHealthTracker.snapshot()
                    }
                } catch (e: Throwable) {
                    failures.add(e)
                } finally {
                    doneLatch.countDown()
                }
            }
        }

        startLatch.countDown()
        assertTrue("Worker threads did not finish in time", doneLatch.await(15, TimeUnit.SECONDS))
        executor.shutdownNow()

        assertTrue("Unexpected concurrent failures: $failures", failures.isEmpty())

        val finalMap = SourceHealthTracker.entriesFlow.value
        val expectedUniqueSources = threadCount * sourcesPerThread
        assertEquals(expectedUniqueSources + 1, finalMap.size)
        for (t in 0 until threadCount) {
            for (i in 0 until sourcesPerThread) {
                assertNotNull("Missing Source_${t}_$i", finalMap["source_${t}_$i"])
            }
        }

        val shared = finalMap["ApkMirror"]
        assertNotNull(shared)
        val expectedMaxCooldown = ((threadCount - 1) * 1_000L) + (sourcesPerThread - 1) + 10_000L
        assertEquals(expectedMaxCooldown, shared!!.cooldownUntilMillis)
        assertEquals(finalMap.size, SourceHealthTracker.snapshot().size)
    }

    @Test
    fun `rate limit headers clamping, fallback, cooldown retention, and blank names remain unchanged`() {
        SourceHealthTracker.recordSuccess("   ", foundUpdates = 1, nowMillis = 1_000L)
        SourceHealthTracker.recordError("", message = "ignored", nowMillis = 1_000L)
        SourceHealthTracker.recordCooldown("\t", cooldownUntilMillis = 99_000L)
        SourceHealthTracker.recordRateLimit("GitHub", remaining = null, total = null, resetAtMillis = 0L)
        assertTrue(SourceHealthTracker.entriesFlow.value.isEmpty())

        val now = 1_700_000_000_000L
        // Below minimum (10s) -> clamped to 60s
        val minClamped = SourceHealthTracker.recordRateLimitHeaders(
            sourceName = "GitHub",
            remainingRaw = "0",
            totalRaw = "60",
            resetEpochSecondsRaw = ((now / 1_000L) + 10L).toString(),
            nowMillis = now
        )
        assertEquals(60_000L, minClamped)

        // Above maximum (2 hours) -> clamped to 60m
        val maxClamped = SourceHealthTracker.recordRateLimitHeaders(
            sourceName = "GitLab",
            remainingRaw = "0",
            totalRaw = "300",
            resetEpochSecondsRaw = ((now / 1_000L) + 7_200L).toString(),
            nowMillis = now
        )
        assertEquals(60 * 60_000L, maxClamped)

        // Past reset -> fallback to defaultCooldownMs
        val fallback = SourceHealthTracker.recordRateLimitHeaders(
            sourceName = "Codeberg",
            remainingRaw = "10",
            totalRaw = "100",
            resetEpochSecondsRaw = ((now / 1_000L) - 30L).toString(),
            nowMillis = now,
            defaultCooldownMs = 123_456L
        )
        assertEquals(123_456L, fallback)

        // Active cooldown is retained even if a shorter cooldown or early success is recorded
        SourceHealthTracker.recordCooldown("APKMirror", cooldownUntilMillis = 50_000L, reason = "Blocked")
        SourceHealthTracker.recordCooldown("apkmirror", cooldownUntilMillis = 20_000L, reason = "")
        SourceHealthTracker.recordSuccess("ApkMirror", foundUpdates = 1, nowMillis = 30_000L)
        val apkMirror = SourceHealthTracker.entriesFlow.value["ApkMirror"]!!
        assertEquals(50_000L, apkMirror.cooldownUntilMillis)
        assertEquals("Blocked", apkMirror.lastErrorMessage)
        assertTrue(apkMirror.isCooldownActive(30_000L))
        assertEquals(20L, apkMirror.remainingCooldownSeconds(30_000L))

        // After cooldown expires, success clears lastErrorMessage
        SourceHealthTracker.recordSuccess("ApkMirror", foundUpdates = 2, nowMillis = 60_000L)
        val afterCooldown = SourceHealthTracker.entriesFlow.value["APKMirror"]!!
        assertEquals("", afterCooldown.lastErrorMessage)
        assertFalse(afterCooldown.isCooldownActive(60_000L))
    }

    @Test
    fun `snapshot sorts consistently with Locale ROOT regardless of default locale`() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            SourceHealthTracker.recordSuccess("IzzyOnDroid", nowMillis = 1_000L)
            SourceHealthTracker.recordSuccess("APKMirror", nowMillis = 1_000L)
            SourceHealthTracker.recordSuccess("GitHub", nowMillis = 1_000L)

            val names = SourceHealthTracker.snapshot().map { it.sourceName }
            assertEquals(listOf("APKMirror", "GitHub", "IzzyOnDroid"), names)
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun `remainingRateLimitResetSeconds handles past, exact equality, sub-second ceiling, and whole seconds`() {
        val now = 1_700_000_000_000L

        val past = SourceHealthEntry(sourceName = "GitHub", rateLimitResetAtMillis = now - 5_000L)
        assertEquals(0L, past.remainingRateLimitResetSeconds(now))

        val exact = SourceHealthEntry(sourceName = "GitHub", rateLimitResetAtMillis = now)
        assertEquals(0L, exact.remainingRateLimitResetSeconds(now))

        val plus1Ms = SourceHealthEntry(sourceName = "GitHub", rateLimitResetAtMillis = now + 1L)
        assertEquals(1L, plus1Ms.remainingRateLimitResetSeconds(now))

        val plus999Ms = SourceHealthEntry(sourceName = "GitHub", rateLimitResetAtMillis = now + 999L)
        assertEquals(1L, plus999Ms.remainingRateLimitResetSeconds(now))

        val plus1000Ms = SourceHealthEntry(sourceName = "GitHub", rateLimitResetAtMillis = now + 1_000L)
        assertEquals(1L, plus1000Ms.remainingRateLimitResetSeconds(now))

        val plus1001Ms = SourceHealthEntry(sourceName = "GitHub", rateLimitResetAtMillis = now + 1_001L)
        assertEquals(2L, plus1001Ms.remainingRateLimitResetSeconds(now))

        val plus5000Ms = SourceHealthEntry(sourceName = "GitHub", rateLimitResetAtMillis = now + 5_000L)
        assertEquals(5L, plus5000Ms.remainingRateLimitResetSeconds(now))
    }

    @Test
    fun `recordError trims whitespace and truncates messages over 240 characters`() {
        val exact240 = "x".repeat(240)
        SourceHealthTracker.recordError(
            sourceName = "GitLab",
            message = "   \t\n$exact240\n\t   ",
            nowMillis = 1_000L
        )
        val exactEntry = SourceHealthTracker.entriesFlow.value["GitLab"]!!
        assertEquals(240, exactEntry.lastErrorMessage.length)
        assertEquals(exact240, exactEntry.lastErrorMessage)

        val over240 = "a".repeat(235) + "1234567890"
        SourceHealthTracker.recordError(
            sourceName = "GitLab",
            message = "  $over240  ",
            nowMillis = 2_000L
        )
        val truncatedEntry = SourceHealthTracker.entriesFlow.value["GitLab"]!!
        assertEquals(240, truncatedEntry.lastErrorMessage.length)
        assertEquals(over240.take(240), truncatedEntry.lastErrorMessage)
    }

    @Test
    fun `recordRateLimitHeaders handles non-numeric, empty, negative, and zero strings with fallback and preservation`() {
        val now = 1_700_000_000_000L
        val validResetSec = (now / 1_000L) + 120L

        // Seed valid rate-limit values first
        val seededCooldown = SourceHealthTracker.recordRateLimitHeaders(
            sourceName = "GitLab",
            remainingRaw = "25",
            totalRaw = "300",
            resetEpochSecondsRaw = validResetSec.toString(),
            nowMillis = now,
            defaultCooldownMs = 99_000L
        )
        assertEquals(120_000L, seededCooldown)

        // Non-numeric and empty/blank headers fall back to defaultCooldownMs and preserve existing values
        val nonNumericCooldown = SourceHealthTracker.recordRateLimitHeaders(
            sourceName = "GitLab",
            remainingRaw = "abc",
            totalRaw = "",
            resetEpochSecondsRaw = "not-a-number",
            nowMillis = now,
            defaultCooldownMs = 77_000L
        )
        assertEquals(77_000L, nonNumericCooldown)
        val afterNonNumeric = SourceHealthTracker.entriesFlow.value["GitLab"]!!
        assertEquals(25, afterNonNumeric.rateLimitRemaining)
        assertEquals(300, afterNonNumeric.rateLimitTotal)
        assertEquals(validResetSec * 1_000L, afterNonNumeric.rateLimitResetAtMillis)

        // Blank strings also fall back and preserve existing values
        val blankCooldown = SourceHealthTracker.recordRateLimitHeaders(
            sourceName = "GitLab",
            remainingRaw = "   ",
            totalRaw = "\t",
            resetEpochSecondsRaw = "   ",
            nowMillis = now,
            defaultCooldownMs = 88_000L
        )
        assertEquals(88_000L, blankCooldown)
        val afterBlank = SourceHealthTracker.entriesFlow.value["GitLab"]!!
        assertEquals(25, afterBlank.rateLimitRemaining)
        assertEquals(300, afterBlank.rateLimitTotal)
        assertEquals(validResetSec * 1_000L, afterBlank.rateLimitResetAtMillis)

        // Negative reset falls back to defaultCooldownMs and preserves prior resetAtMillis
        val negativeResetCooldown = SourceHealthTracker.recordRateLimitHeaders(
            sourceName = "GitLab",
            remainingRaw = "-1",
            totalRaw = "-10",
            resetEpochSecondsRaw = "-500",
            nowMillis = now,
            defaultCooldownMs = 66_000L
        )
        assertEquals(66_000L, negativeResetCooldown)
        val afterNegative = SourceHealthTracker.entriesFlow.value["GitLab"]!!
        assertEquals(-1, afterNegative.rateLimitRemaining)
        assertEquals(-10, afterNegative.rateLimitTotal)
        assertEquals(validResetSec * 1_000L, afterNegative.rateLimitResetAtMillis)

        // Zero reset falls back to defaultCooldownMs and preserves prior resetAtMillis while updating 0 remaining/total
        val zeroCooldown = SourceHealthTracker.recordRateLimitHeaders(
            sourceName = "GitLab",
            remainingRaw = "0",
            totalRaw = "0",
            resetEpochSecondsRaw = "0",
            nowMillis = now,
            defaultCooldownMs = 55_000L
        )
        assertEquals(55_000L, zeroCooldown)
        val afterZero = SourceHealthTracker.entriesFlow.value["GitLab"]!!
        assertEquals(0, afterZero.rateLimitRemaining)
        assertEquals(0, afterZero.rateLimitTotal)
        assertEquals(validResetSec * 1_000L, afterZero.rateLimitResetAtMillis)
    }

    @Test
    fun `activeCountdownTargetMillis ignores non-exhausted rate limit reset and returns max active target`() {
        val now = 100_000L
        // Remaining > 0 with future reset must NOT trigger a countdown
        val healthyQuota = SourceHealthEntry(
            sourceName = "GitHub",
            rateLimitRemaining = 45,
            rateLimitTotal = 60,
            rateLimitResetAtMillis = now + 60_000L
        )
        assertEquals(0L, healthyQuota.activeCountdownTargetMillis(now))

        // Remaining == 0 with future reset triggers countdown until reset
        val exhaustedQuota = healthyQuota.copy(rateLimitRemaining = 0)
        assertEquals(now + 60_000L, exhaustedQuota.activeCountdownTargetMillis(now))

        // Active cooldown + exhausted reset returns the later timestamp
        val both = exhaustedQuota.copy(cooldownUntilMillis = now + 120_000L)
        assertEquals(now + 120_000L, both.activeCountdownTargetMillis(now))

        // Expired timestamps return 0L
        assertEquals(0L, both.activeCountdownTargetMillis(now + 120_000L))
        assertEquals(0L, both.activeCountdownTargetMillis(now + 200_000L))
    }
}
