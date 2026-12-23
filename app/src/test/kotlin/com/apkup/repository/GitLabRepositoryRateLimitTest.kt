package com.apkup.repository

import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.ui.GitLabSource
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.util.SourceHealthTracker
import com.google.gson.Gson
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class GitLabRepositoryRateLimitTest {

    private val gson = Gson()

    @Before
    fun setUp() {
        SourceHealthTracker.clear()
    }

    @After
    fun tearDown() {
        SourceHealthTracker.clear()
    }

    private fun sampleReleaseJson(tag: String = "v1.2.3"): String = """
        [
          {
            "name": "$tag",
            "tag_name": "$tag",
            "description": "Release $tag",
            "released_at": "2026-12-01T12:00:00Z",
            "assets": {
              "count": 1,
              "links": [
                {
                  "id": 1,
                  "name": "app-$tag.apk",
                  "url": "https://gitlab.com/org/app/uploads/app-$tag.apk",
                  "direct_asset_url": "https://gitlab.com/org/app/uploads/app-$tag.apk"
                }
              ]
            }
          }
        ]
    """.trimIndent()

    private fun createRepo(client: OkHttpClient): GitLabRepository {
        val prefs = Prefs(InMemoryPrefsBackend())
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        return GitLabRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            repoMappingManager = manager
        )
    }

    @Test
    fun recordsRateLimitHeadersForGitLabComAndIgnoresThirdPartyHosts() = runBlocking {
        val futureResetEpochSeconds = (System.currentTimeMillis() / 1_000L) + 300L
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("RateLimit-Remaining", "42")
                    .header("RateLimit-Limit", "300")
                    .header("RateLimit-Reset", futureResetEpochSeconds.toString())
                    .body(sampleReleaseJson("v2.0.0").toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val repo = createRepo(client)

        // Third-party GitLab host must NOT write to SourceHealthTracker
        val thirdPartyReleases = repo.fetchReleases(
            RepoBinding(type = "gitlab", repo = "network/neochat", host = "invent.kde.org")
        )
        assertEquals(1, thirdPartyReleases.size)
        assertNull(SourceHealthTracker.entriesFlow.value[GitLabSource.name])
        assertTrue(SourceHealthTracker.entriesFlow.value.isEmpty())

        // Official gitlab.com host records all three RateLimit-* headers
        val officialReleases = repo.fetchReleases(
            RepoBinding(type = "gitlab", repo = "org/app", host = "gitlab.com")
        )
        assertEquals(1, officialReleases.size)
        val entry = SourceHealthTracker.entriesFlow.value[GitLabSource.name]
        assertNotNull(entry)
        assertEquals(42, entry!!.rateLimitRemaining)
        assertEquals(300, entry.rateLimitTotal)
        assertEquals(futureResetEpochSeconds * 1_000L, entry.rateLimitResetAtMillis)
    }

    @Test
    fun sendsIfNoneMatchAndReturnsCachedReleasesOnHttp304() = runBlocking {
        val callCount = AtomicInteger(0)
        val capturedIfNoneMatch = mutableListOf<String?>()
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                capturedIfNoneMatch += req.header("If-None-Match")
                if (callCount.incrementAndGet() == 1) {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("ETag", "\"gl-etag-1\"")
                        .body(sampleReleaseJson("v3.1.0").toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(304)
                        .message("Not Modified")
                        .body("".toResponseBody("application/json".toMediaType()))
                        .build()
                }
            })
            .build()

        val repo = createRepo(client)
        val binding = RepoBinding(type = "gitlab", repo = "org/app", host = "gitlab.com")

        val first = repo.fetchReleases(binding)
        val second = repo.fetchReleases(binding)

        assertEquals(listOf(null, "\"gl-etag-1\""), capturedIfNoneMatch)
        assertEquals(1, first.size)
        assertEquals("v3.1.0", first.single().safeTagName)
        assertEquals(1, second.size)
        assertEquals("v3.1.0", second.single().safeTagName)
    }

    @Test
    fun http401ThrowsIoExceptionWithoutCacheFallback() = runBlocking {
        val callCount = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                if (callCount.incrementAndGet() == 1) {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("ETag", "\"gl-etag-auth\"")
                        .body(sampleReleaseJson("v4.0.0").toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(401)
                        .message("Unauthorized")
                        .body("""{"message":"401 Unauthorized"}""".toResponseBody("application/json".toMediaType()))
                        .build()
                }
            })
            .build()

        val repo = createRepo(client)
        val binding = RepoBinding(type = "gitlab", repo = "org/private-app", host = "gitlab.com")

        // Populate cache first
        val cachedSeed = repo.fetchReleases(binding)
        assertEquals("v4.0.0", cachedSeed.single().safeTagName)

        // Follow-up HTTP 401 must throw IOException rather than falling back to cached releases
        try {
            repo.fetchReleases(binding)
            fail("Expected IOException on HTTP 401")
        } catch (expected: IOException) {
            assertTrue(
                "Expected HTTP 401 message, got: ${expected.message}",
                expected.message?.contains("401") == true
            )
        }
    }

    @Test
    fun http403And429RecordHealthErrorAndThrowOnEmptyCacheOrFallbackWhenCached() = runBlocking {
        val futureResetEpochSeconds = (System.currentTimeMillis() / 1_000L) + 180L
        val binding = RepoBinding(type = "gitlab", repo = "org/rate-app", host = "gitlab.com")

        for (statusCode in listOf(403, 429)) {
            SourceHealthTracker.clear()

            // 1. Empty cache -> records error in SourceHealthTracker and throws IOException
            val emptyCacheClient = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(statusCode)
                        .message("Rate Limited")
                        .header("RateLimit-Remaining", "0")
                        .header("RateLimit-Limit", "300")
                        .header("RateLimit-Reset", futureResetEpochSeconds.toString())
                        .body("""{"message":"rate limit"}""".toResponseBody("application/json".toMediaType()))
                        .build()
                })
                .build()
            val emptyCacheRepo = createRepo(emptyCacheClient)

            try {
                emptyCacheRepo.fetchReleases(binding)
                fail("Expected IOException on HTTP $statusCode with empty cache")
            } catch (expected: IOException) {
                assertTrue(
                    "Expected HTTP $statusCode in message, got: ${expected.message}",
                    expected.message?.contains("HTTP $statusCode") == true
                )
            }

            val emptyCacheHealth = SourceHealthTracker.entriesFlow.value[GitLabSource.name]
            assertNotNull("Expected SourceHealthTracker error for HTTP $statusCode", emptyCacheHealth)
            assertEquals("HTTP $statusCode (GitLab API rate limit)", emptyCacheHealth!!.lastErrorMessage)
            assertTrue("Expected active cooldown for HTTP $statusCode", emptyCacheHealth.isCooldownActive())
            assertEquals(0, emptyCacheHealth.rateLimitRemaining)
            assertEquals(300, emptyCacheHealth.rateLimitTotal)

            // 2. Populated cache -> records error in SourceHealthTracker and returns cached releases
            SourceHealthTracker.clear()
            val callCount = AtomicInteger(0)
            val cachedFallbackClient = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    val req = chain.request()
                    if (callCount.incrementAndGet() == 1) {
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .header("ETag", "\"gl-etag-$statusCode\"")
                            .body(sampleReleaseJson("v5.0.0").toResponseBody("application/json".toMediaType()))
                            .build()
                    } else {
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(statusCode)
                            .message("Rate Limited")
                            .header("RateLimit-Remaining", "0")
                            .header("RateLimit-Limit", "300")
                            .header("RateLimit-Reset", futureResetEpochSeconds.toString())
                            .body("""{"message":"rate limit"}""".toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                })
                .build()
            val cachedRepo = createRepo(cachedFallbackClient)

            val seeded = cachedRepo.fetchReleases(binding)
            assertEquals("v5.0.0", seeded.single().safeTagName)

            val fallback = cachedRepo.fetchReleases(binding)
            assertEquals(1, fallback.size)
            assertEquals("v5.0.0", fallback.single().safeTagName)

            val fallbackHealth = SourceHealthTracker.entriesFlow.value[GitLabSource.name]
            assertNotNull("Expected SourceHealthTracker error for cached HTTP $statusCode", fallbackHealth)
            assertEquals("HTTP $statusCode (GitLab API rate limit)", fallbackHealth!!.lastErrorMessage)
            assertTrue("Expected active cooldown for cached HTTP $statusCode", fallbackHealth.isCooldownActive())
        }
    }
}
