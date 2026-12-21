package com.apkup.repository

import com.apkup.data.repomapping.GitHubAssetDto
import com.apkup.data.repomapping.GitHubReleaseDto
import com.apkup.data.repomapping.GitLabAssetsDto
import com.apkup.data.repomapping.GitLabLinkDto
import com.apkup.data.repomapping.GitLabReleaseDto
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.ui.AppInstalled
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class PersistentForgeReleaseCacheTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun atomicSaveLoadAndCorruptJsonRecovery() = runBlocking {
        val cacheDir = tempFolder.newFolder("atomic-cache")
        val cacheFile = File(cacheDir, "test_cache.json")
        val gson = Gson()
        val release = GitHubReleaseDto(
            tag_name = "v1.2.3",
            name = "1.2.3",
            body = "Release notes",
            published_at = "2026-12-01T00:00:00Z",
            assets = listOf(
                GitHubAssetDto(
                    name = "app-1.2.3.apk",
                    size = 4096L,
                    browser_download_url = "https://codeberg.org/owner/repo/releases/download/v1.2.3/app-1.2.3.apk"
                )
            )
        )

        val cache1 = PersistentForgeReleaseCache<GitHubReleaseDto>(
            cacheFileProvider = { cacheFile },
            gson = gson,
            valueType = GitHubReleaseDto::class.java
        )
        assertTrue(cache1.put("codeberg.org/owner/repo", "\"etag-1\"", release))
        assertTrue(cache1.isDirty())
        cache1.persistIfDirty()
        assertFalse(cache1.isDirty())
        assertTrue(cacheFile.isFile)
        assertFalse("Temporary .tmp file must not remain after atomic move", File(cacheDir, "${cacheFile.name}.tmp").exists())

        // Reload in a fresh instance
        val cache2 = PersistentForgeReleaseCache<GitHubReleaseDto>(
            cacheFileProvider = { cacheFile },
            gson = gson,
            valueType = GitHubReleaseDto::class.java
        )
        cache2.ensureLoaded()
        assertFalse(cache2.isDirty())
        val loaded = cache2.get("codeberg.org/owner/repo")
        assertNotNull(loaded)
        assertEquals("\"etag-1\"", loaded!!.etag)
        assertEquals(release, loaded.value)

        // Corrupt JSON must be recovered gracefully without crashing
        cacheFile.writeText("{corrupt truncated json...", Charsets.UTF_8)
        val cache3 = PersistentForgeReleaseCache<GitHubReleaseDto>(
            cacheFileProvider = { cacheFile },
            gson = gson,
            valueType = GitHubReleaseDto::class.java
        )
        cache3.ensureLoaded()
        assertNull(cache3.get("codeberg.org/owner/repo"))
        assertFalse(cache3.isDirty())
    }

    @Test
    fun dirtyFlagOnlySetOnNewOrChangedEntries() = runBlocking {
        val cacheDir = tempFolder.newFolder("dirty-flag")
        val cacheFile = File(cacheDir, "dirty_cache.json")
        val now = AtomicLong(1_000L)
        val gson = Gson()
        val releaseV1 = GitHubReleaseDto(tag_name = "v1.0.0", name = "1.0.0")
        val releaseV2 = GitHubReleaseDto(tag_name = "v2.0.0", name = "2.0.0")

        val cache = PersistentForgeReleaseCache<GitHubReleaseDto>(
            cacheFileProvider = { cacheFile },
            gson = gson,
            valueType = GitHubReleaseDto::class.java,
            clock = { now.getAndAdd(100L) }
        )

        assertTrue(cache.put("k", "\"e1\"", releaseV1))
        assertTrue(cache.isDirty())
        cache.persistIfDirty()
        assertFalse(cache.isDirty())

        val fixedMtime = 1_700_000_000_000L
        assertTrue(cacheFile.setLastModified(fixedMtime))

        // Identical etag + value must NOT mark dirty or rewrite disk
        assertFalse(cache.put("k", "\"e1\"", releaseV1))
        assertFalse(cache.isDirty())
        cache.persistIfDirty()
        assertEquals(fixedMtime, cacheFile.lastModified())

        // Changed etag MUST mark dirty
        assertTrue(cache.put("k", "\"e2\"", releaseV1))
        assertTrue(cache.isDirty())
        cache.persistIfDirty()
        assertFalse(cache.isDirty())

        // Changed value MUST mark dirty
        assertTrue(cache.put("k", "\"e2\"", releaseV2))
        assertTrue(cache.isDirty())
        cache.persistIfDirty()
        assertFalse(cache.isDirty())
    }

    @Test
    fun maxEntriesCapKeepsOnlyNewest200Entries() = runBlocking {
        val cacheDir = tempFolder.newFolder("cap-200")
        val cacheFile = File(cacheDir, "cap_cache.json")
        val now = AtomicLong(1L)
        val gson = Gson()

        val writerCache = PersistentForgeReleaseCache<GitHubReleaseDto>(
            cacheFileProvider = { cacheFile },
            gson = gson,
            valueType = GitHubReleaseDto::class.java,
            clock = { now.getAndIncrement() }
        )

        for (i in 1..250) {
            writerCache.put("repo/$i", "\"etag-$i\"", GitHubReleaseDto(tag_name = "v$i"))
        }
        writerCache.persistIfDirty()

        val readerCache = PersistentForgeReleaseCache<GitHubReleaseDto>(
            cacheFileProvider = { cacheFile },
            gson = gson,
            valueType = GitHubReleaseDto::class.java
        )
        readerCache.ensureLoaded()

        var presentCount = 0
        for (i in 1..50) {
            assertNull("Oldest entry repo/$i should be evicted", readerCache.get("repo/$i"))
        }
        for (i in 51..250) {
            val entry = readerCache.get("repo/$i")
            assertNotNull("Newest entry repo/$i should be retained", entry)
            assertEquals("\"etag-$i\"", entry!!.etag)
            presentCount++
        }
        assertEquals(200, presentCount)
    }

    @Test
    fun gitLabColdStartSendsIfNoneMatchHandles304WithoutDiskWriteAndNeverPersistsToken() = runBlocking {
        val cacheDir = tempFolder.newFolder("gitlab-304")
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            gitlabToken.put("glpat_super_secret_token")
        }
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = Gson()).apply {
            setCustomBinding(
                "org.example.glapp",
                RepoBinding(type = "gitlab", repo = "group/glapp", host = "gitlab.com")
            )
        }
        val app = AppInstalled(
            name = "GL App",
            packageName = "org.example.glapp",
            version = "1.0.0",
            versionCode = 10L
        )
        val etag = "\"gl-etag-200\""
        val capturedIfNoneMatch = mutableListOf<String?>()
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val inm = req.header("If-None-Match")
                capturedIfNoneMatch.add(inm)
                if (inm == etag) {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(304)
                        .message("Not Modified")
                        .body("".toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("ETag", etag)
                        .body(gitLabReleaseJson("v2.0.0", "group/glapp").toResponseBody("application/json".toMediaType()))
                        .build()
                }
            })
            .build()

        // Process 1: cold cache -> HTTP 200 -> persists gitlab_etag_cache.json
        val repo1 = GitLabRepository(
            okHttpClient = client,
            gson = Gson(),
            prefs = prefs,
            repoMappingManager = manager,
            cacheDirectory = cacheDir
        )
        val result1 = repo1.updates(listOf(app)).first()
        assertEquals(1, result1.updates.size)
        assertEquals("2.0.0", result1.updates.single().version)
        assertNull(capturedIfNoneMatch.first())

        val cacheFile = File(cacheDir, "gitlab_etag_cache.json")
        assertTrue("gitlab_etag_cache.json must exist after HTTP 200", cacheFile.isFile)
        val rawCacheJson = cacheFile.readText(Charsets.UTF_8)
        assertFalse("Auth token must never be persisted to cache file", rawCacheJson.contains("glpat_super_secret_token"))

        // Pin mtime to an older timestamp to verify zero disk writes on HTTP 304
        val fixedMtime = 1_700_000_000_000L
        assertTrue(cacheFile.setLastModified(fixedMtime))

        // Process 2 (cold start): fresh instance with same cacheDirectory -> sends If-None-Match -> HTTP 304
        val repo2 = GitLabRepository(
            okHttpClient = client,
            gson = Gson(),
            prefs = prefs,
            repoMappingManager = manager,
            cacheDirectory = cacheDir
        )
        val result2 = repo2.updates(listOf(app)).first()
        assertEquals(1, result2.updates.size)
        assertEquals("2.0.0", result2.updates.single().version)
        assertEquals(etag, capturedIfNoneMatch[1])
        assertEquals("HTTP 304 must not rewrite gitlab_etag_cache.json", fixedMtime, cacheFile.lastModified())
    }

    @Test
    fun gitLabColdStartRateLimit403And429FallBackToPersistedReleases() = runBlocking {
        val cacheDir = tempFolder.newFolder("gitlab-ratelimit")
        val prefs = Prefs(InMemoryPrefsBackend())
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = Gson()).apply {
            setCustomBinding(
                "org.example.glrl",
                RepoBinding(type = "gitlab", repo = "team/glrl", host = "gitlab.com")
            )
        }
        val app = AppInstalled("GL RL", "org.example.glrl", "1.0.0", 10L)

        val okClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("ETag", "\"gl-rl-1\"")
                    .body(gitLabReleaseJson("v2.1.0", "team/glrl").toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        // Warm persistent cache in process 1
        val repo1 = GitLabRepository(
            okHttpClient = okClient,
            gson = Gson(),
            prefs = prefs,
            repoMappingManager = manager,
            cacheDirectory = cacheDir
        )
        val result1 = repo1.updates(listOf(app)).first()
        assertEquals(1, result1.updates.size)
        assertEquals("2.1.0", result1.updates.single().version)

        // Fresh cold-start instances encountering HTTP 429 and HTTP 403 must serve persisted releases
        for (rateLimitCode in listOf(429, 403)) {
            val rateLimitedClient = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(rateLimitCode)
                        .message("Rate Limited")
                        .body("{}".toResponseBody("application/json".toMediaType()))
                        .build()
                })
                .build()

            val coldRepo = GitLabRepository(
                okHttpClient = rateLimitedClient,
                gson = Gson(),
                prefs = prefs,
                repoMappingManager = manager,
                cacheDirectory = cacheDir
            )
            val fallbackResult = coldRepo.updates(listOf(app)).first()
            assertEquals("Expected 0 failures for HTTP $rateLimitCode fallback", 0, fallbackResult.failedRequests)
            assertEquals(1, fallbackResult.updates.size)
            assertEquals("2.1.0", fallbackResult.updates.single().version)
        }
    }

    @Test
    fun codebergColdStartSendsIfNoneMatchHandles304WithoutDiskWriteAndNeverPersistsToken() = runBlocking {
        val cacheDir = tempFolder.newFolder("codeberg-304")
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            codebergToken.put("cb_super_secret_token")
        }
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = Gson()).apply {
            setCustomBinding(
                "org.example.cbapp",
                RepoBinding(type = "codeberg", repo = "owner/cbapp", host = "codeberg.org")
            )
        }
        val app = AppInstalled("CB App", "org.example.cbapp", "1.0.0", 10L)
        val etag = "\"cb-etag-200\""
        val capturedIfNoneMatch = mutableListOf<String?>()

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val inm = req.header("If-None-Match")
                capturedIfNoneMatch.add(inm)
                if (inm == etag) {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(304)
                        .message("Not Modified")
                        .body("".toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("ETag", etag)
                        .body(codebergReleaseJson("v2.5.0", "owner/cbapp").toResponseBody("application/json".toMediaType()))
                        .build()
                }
            })
            .build()

        // Process 1: cold cache -> HTTP 200 -> persists codeberg_etag_cache.json
        val repo1 = CodebergRepository(
            okHttpClient = client,
            gson = Gson(),
            prefs = prefs,
            repoMappingManager = manager,
            cacheDirectory = cacheDir
        )
        val result1 = repo1.updates(listOf(app)).first()
        assertEquals(1, result1.updates.size)
        assertEquals("2.5.0", result1.updates.single().version)
        assertNull(capturedIfNoneMatch.first())

        val cacheFile = File(cacheDir, "codeberg_etag_cache.json")
        assertTrue("codeberg_etag_cache.json must exist after HTTP 200", cacheFile.isFile)
        val rawCacheJson = cacheFile.readText(Charsets.UTF_8)
        assertFalse("Auth token must never be persisted to cache file", rawCacheJson.contains("cb_super_secret_token"))

        val fixedMtime = 1_700_000_000_000L
        assertTrue(cacheFile.setLastModified(fixedMtime))

        // Process 2 (cold start): fresh instance with same cacheDirectory -> sends If-None-Match -> HTTP 304
        val repo2 = CodebergRepository(
            okHttpClient = client,
            gson = Gson(),
            prefs = prefs,
            repoMappingManager = manager,
            cacheDirectory = cacheDir
        )
        val result2 = repo2.updates(listOf(app)).first()
        assertEquals(1, result2.updates.size)
        assertEquals("2.5.0", result2.updates.single().version)
        assertEquals(etag, capturedIfNoneMatch[1])
        assertEquals("HTTP 304 must not rewrite codeberg_etag_cache.json", fixedMtime, cacheFile.lastModified())
    }

    @Test
    fun directFetchLatestReleaseLazilyLoadsPersistentCacheOnColdStart() = runBlocking {
        val cacheDir = tempFolder.newFolder("direct-fetch")
        val prefs = Prefs(InMemoryPrefsBackend())
        val glBinding = RepoBinding(type = "gitlab", repo = "org/directgl", host = "gitlab.com")
        val cbBinding = RepoBinding(type = "codeberg", repo = "org/directcb", host = "codeberg.org")
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = Gson()).apply {
            setCustomBinding("org.example.directgl", glBinding)
            setCustomBinding("org.example.directcb", cbBinding)
        }

        val glHeaders = mutableListOf<String?>()
        val glClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val inm = req.header("If-None-Match")
                glHeaders.add(inm)
                if (inm == "\"gl-direct\"") {
                    Response.Builder()
                        .request(req).protocol(Protocol.HTTP_1_1).code(304).message("Not Modified")
                        .body("".toResponseBody("application/json".toMediaType())).build()
                } else {
                    Response.Builder()
                        .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .header("ETag", "\"gl-direct\"")
                        .body(gitLabReleaseJson("v3.0.0", "org/directgl").toResponseBody("application/json".toMediaType())).build()
                }
            }).build()

        val cbHeaders = mutableListOf<String?>()
        val cbClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val inm = req.header("If-None-Match")
                cbHeaders.add(inm)
                if (inm == "\"cb-direct\"") {
                    Response.Builder()
                        .request(req).protocol(Protocol.HTTP_1_1).code(304).message("Not Modified")
                        .body("".toResponseBody("application/json".toMediaType())).build()
                } else {
                    Response.Builder()
                        .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .header("ETag", "\"cb-direct\"")
                        .body(codebergReleaseJson("v4.0.0", "org/directcb").toResponseBody("application/json".toMediaType())).build()
                }
            }).build()

        // Populate disk cache via updates()
        GitLabRepository(okHttpClient = glClient, gson = Gson(), prefs = prefs, repoMappingManager = manager, cacheDirectory = cacheDir)
            .updates(listOf(AppInstalled("GL", "org.example.directgl", "1.0.0", 1L))).first()
        CodebergRepository(okHttpClient = cbClient, gson = Gson(), prefs = prefs, repoMappingManager = manager, cacheDirectory = cacheDir)
            .updates(listOf(AppInstalled("CB", "org.example.directcb", "1.0.0", 1L))).first()

        // Cold-start direct fetchLatestRelease() calls (simulating LinkRepoDialog / SourceAutoDiscoveryManager)
        val glCold = GitLabRepository(okHttpClient = glClient, gson = Gson(), prefs = prefs, repoMappingManager = manager, cacheDirectory = cacheDir)
        val glRelease = glCold.fetchLatestRelease(glBinding)
        assertNotNull(glRelease)
        assertEquals("v3.0.0", glRelease!!.tag_name)
        assertEquals("\"gl-direct\"", glHeaders.last())

        val cbCold = CodebergRepository(okHttpClient = cbClient, gson = Gson(), prefs = prefs, repoMappingManager = manager, cacheDirectory = cacheDir)
        val cbRelease = cbCold.fetchLatestRelease(cbBinding)
        assertNotNull(cbRelease)
        assertEquals("v4.0.0", cbRelease!!.tag_name)
        assertEquals("\"cb-direct\"", cbHeaders.last())
    }

    @Test
    fun partialFailureStillPersistsSuccessfulEtagsInFinally() = runBlocking {
        val cacheDir = tempFolder.newFolder("partial-failure")
        val prefs = Prefs(InMemoryPrefsBackend())
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = Gson()).apply {
            setCustomBinding("org.example.glok", RepoBinding(type = "gitlab", repo = "team/ok", host = "gitlab.com"))
            setCustomBinding("org.example.glfail", RepoBinding(type = "gitlab", repo = "team/fail", host = "gitlab.com"))
            setCustomBinding("org.example.cbok", RepoBinding(type = "codeberg", repo = "team/ok", host = "codeberg.org"))
            setCustomBinding("org.example.cbfail", RepoBinding(type = "codeberg", repo = "team/fail", host = "codeberg.org"))
        }

        val glClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                if (req.url.toString().contains("fail")) {
                    Response.Builder()
                        .request(req).protocol(Protocol.HTTP_1_1).code(500).message("Server Error")
                        .body("".toResponseBody("application/json".toMediaType())).build()
                } else if (req.header("If-None-Match") == "\"gl-ok\"") {
                    Response.Builder()
                        .request(req).protocol(Protocol.HTTP_1_1).code(304).message("Not Modified")
                        .body("".toResponseBody("application/json".toMediaType())).build()
                } else {
                    Response.Builder()
                        .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .header("ETag", "\"gl-ok\"")
                        .body(gitLabReleaseJson("v2.0.0", "team/ok").toResponseBody("application/json".toMediaType())).build()
                }
            }).build()

        val cbClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                if (req.url.toString().contains("fail")) {
                    Response.Builder()
                        .request(req).protocol(Protocol.HTTP_1_1).code(500).message("Server Error")
                        .body("".toResponseBody("application/json".toMediaType())).build()
                } else if (req.header("If-None-Match") == "\"cb-ok\"") {
                    Response.Builder()
                        .request(req).protocol(Protocol.HTTP_1_1).code(304).message("Not Modified")
                        .body("".toResponseBody("application/json".toMediaType())).build()
                } else {
                    Response.Builder()
                        .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .header("ETag", "\"cb-ok\"")
                        .body(codebergReleaseJson("v2.0.0", "team/ok").toResponseBody("application/json".toMediaType())).build()
                }
            }).build()

        val glApps = listOf(
            AppInstalled("GL OK", "org.example.glok", "1.0.0", 1L),
            AppInstalled("GL Fail", "org.example.glfail", "1.0.0", 1L)
        )
        val glRes = GitLabRepository(okHttpClient = glClient, gson = Gson(), prefs = prefs, repoMappingManager = manager, cacheDirectory = cacheDir)
            .updates(glApps).first()
        assertEquals(1, glRes.successfulRequests)
        assertEquals(1, glRes.failedRequests)
        assertTrue(File(cacheDir, "gitlab_etag_cache.json").isFile)

        val cbApps = listOf(
            AppInstalled("CB OK", "org.example.cbok", "1.0.0", 1L),
            AppInstalled("CB Fail", "org.example.cbfail", "1.0.0", 1L)
        )
        val cbRes = CodebergRepository(okHttpClient = cbClient, gson = Gson(), prefs = prefs, repoMappingManager = manager, cacheDirectory = cacheDir)
            .updates(cbApps).first()
        assertEquals(1, cbRes.successfulRequests)
        assertEquals(1, cbRes.failedRequests)
        assertTrue(File(cacheDir, "codeberg_etag_cache.json").isFile)
    }

    @Test
    fun corruptCacheFilesDoNotBreakGitLabOrCodebergUpdates() = runBlocking {
        val cacheDir = tempFolder.newFolder("corrupt-repos")
        File(cacheDir, "gitlab_etag_cache.json").writeText("{not valid json", Charsets.UTF_8)
        File(cacheDir, "codeberg_etag_cache.json").writeText("[[[corrupt", Charsets.UTF_8)

        val prefs = Prefs(InMemoryPrefsBackend())
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = Gson()).apply {
            setCustomBinding("org.example.glc", RepoBinding(type = "gitlab", repo = "team/glc", host = "gitlab.com"))
            setCustomBinding("org.example.cbc", RepoBinding(type = "codeberg", repo = "team/cbc", host = "codeberg.org"))
        }

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val body = if (req.url.host == "gitlab.com") {
                    gitLabReleaseJson("v2.0.0", "team/glc")
                } else {
                    codebergReleaseJson("v2.0.0", "team/cbc")
                }
                Response.Builder()
                    .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .header("ETag", "\"recovered\"")
                    .body(body.toResponseBody("application/json".toMediaType())).build()
            }).build()

        val glRes = GitLabRepository(okHttpClient = client, gson = Gson(), prefs = prefs, repoMappingManager = manager, cacheDirectory = cacheDir)
            .updates(listOf(AppInstalled("GL", "org.example.glc", "1.0.0", 1L))).first()
        assertEquals(1, glRes.updates.size)
        assertEquals(0, glRes.failedRequests)

        val cbRes = CodebergRepository(okHttpClient = client, gson = Gson(), prefs = prefs, repoMappingManager = manager, cacheDirectory = cacheDir)
            .updates(listOf(AppInstalled("CB", "org.example.cbc", "1.0.0", 1L))).first()
        assertEquals(1, cbRes.updates.size)
        assertEquals(0, cbRes.failedRequests)
    }

    @Test
    fun beforeAfterColdStartComparisonReducesHttp200AndJsonDeserializationsToZero() = runBlocking {
        val repoCount = 5
        val prefs = Prefs(InMemoryPrefsBackend())
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = Gson())
        val glApps = (1..repoCount).map { i ->
            manager.setCustomBinding("org.example.gl$i", RepoBinding(type = "gitlab", repo = "team/gl$i", host = "gitlab.com"))
            AppInstalled("GL $i", "org.example.gl$i", "1.0.0", 1L)
        }
        val cbApps = (1..repoCount).map { i ->
            manager.setCustomBinding("org.example.cb$i", RepoBinding(type = "codeberg", repo = "team/cb$i", host = "codeberg.org"))
            AppInstalled("CB $i", "org.example.cb$i", "1.0.0", 1L)
        }

        fun createCountingClient(http200Count: AtomicInteger, http304Count: AtomicInteger): OkHttpClient =
            OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    val req = chain.request()
                    val expectedEtag = "\"etag-${req.url.encodedPath}\""
                    if (req.header("If-None-Match") == expectedEtag) {
                        http304Count.incrementAndGet()
                        Response.Builder()
                            .request(req).protocol(Protocol.HTTP_1_1).code(304).message("Not Modified")
                            .body("".toResponseBody("application/json".toMediaType())).build()
                    } else {
                        http200Count.incrementAndGet()
                        val body = if (req.url.host == "gitlab.com") {
                            gitLabReleaseJson("v2.0.0", "team/gl")
                        } else {
                            codebergReleaseJson("v2.0.0", "team/cb")
                        }
                        Response.Builder()
                            .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                            .header("ETag", expectedEtag)
                            .body(body.toResponseBody("application/json".toMediaType())).build()
                    }
                }).build()

        // BEFORE (ephemeral / no cacheDirectory): cold start #2 still fetches N HTTP 200 payloads and parses N JSON responses
        val before200 = AtomicInteger(0)
        val before304 = AtomicInteger(0)
        val beforeClient = createCountingClient(before200, before304)
        GitLabRepository(okHttpClient = beforeClient, gson = Gson(), prefs = prefs, repoMappingManager = manager, cacheDirectory = null)
            .updates(glApps).first()
        CodebergRepository(okHttpClient = beforeClient, gson = Gson(), prefs = prefs, repoMappingManager = manager, cacheDirectory = null)
            .updates(cbApps).first()

        // Reset counters for cold start #2 without persistent cache
        before200.set(0)
        before304.set(0)
        val beforeGlDeserializations = AtomicInteger(0)
        val beforeCbDeserializations = AtomicInteger(0)
        GitLabRepository(
            okHttpClient = beforeClient,
            gson = countingGson(GitLabReleaseDto::class.java, beforeGlDeserializations),
            prefs = prefs,
            repoMappingManager = manager,
            cacheDirectory = null
        ).updates(glApps).first()
        CodebergRepository(
            okHttpClient = beforeClient,
            gson = countingGson(GitHubReleaseDto::class.java, beforeCbDeserializations),
            prefs = prefs,
            repoMappingManager = manager,
            cacheDirectory = null
        ).updates(cbApps).first()

        assertEquals(repoCount * 2, before200.get())
        assertEquals(0, before304.get())
        assertEquals(repoCount, beforeGlDeserializations.get())
        assertEquals(repoCount, beforeCbDeserializations.get())

        // AFTER (persistent cacheDirectory): cold start #2 sends If-None-Match -> 0 HTTP 200 payloads and 0 network JSON deserializations
        val cacheDir = tempFolder.newFolder("before-after")
        val after200 = AtomicInteger(0)
        val after304 = AtomicInteger(0)
        val afterClient = createCountingClient(after200, after304)
        GitLabRepository(okHttpClient = afterClient, gson = Gson(), prefs = prefs, repoMappingManager = manager, cacheDirectory = cacheDir)
            .updates(glApps).first()
        CodebergRepository(okHttpClient = afterClient, gson = Gson(), prefs = prefs, repoMappingManager = manager, cacheDirectory = cacheDir)
            .updates(cbApps).first()

        // Reset counters for cold start #2 with persistent cache
        after200.set(0)
        after304.set(0)
        val afterGlCold = GitLabRepository(
            okHttpClient = afterClient,
            gson = Gson(),
            prefs = prefs,
            repoMappingManager = manager,
            cacheDirectory = cacheDir
        )
        val afterCbCold = CodebergRepository(
            okHttpClient = afterClient,
            gson = Gson(),
            prefs = prefs,
            repoMappingManager = manager,
            cacheDirectory = cacheDir
        )
        val glColdResult = afterGlCold.updates(glApps).first()
        val cbColdResult = afterCbCold.updates(cbApps).first()

        assertEquals("Persistent cache must reduce cold-start HTTP 200 responses to 0", 0, after200.get())
        assertEquals("Persistent cache must serve all N*2 repos via HTTP 304", repoCount * 2, after304.get())
        assertEquals(repoCount, glColdResult.updates.size)
        assertEquals(repoCount, cbColdResult.updates.size)
    }

    private fun <T> countingGson(targetClass: Class<T>, readCounter: AtomicInteger): Gson =
        GsonBuilder()
            .registerTypeAdapterFactory(object : TypeAdapterFactory {
                override fun <R : Any?> create(gson: Gson, type: TypeToken<R>): TypeAdapter<R>? {
                    if (type.rawType != targetClass) return null
                    val delegate = gson.getDelegateAdapter(this, type)
                    return object : TypeAdapter<R>() {
                        override fun write(out: JsonWriter, value: R) = delegate.write(out, value)
                        override fun read(reader: JsonReader): R {
                            readCounter.incrementAndGet()
                            return delegate.read(reader)
                        }
                    }
                }
            })
            .create()

    private fun gitLabReleaseJson(tag: String, repoPath: String): String = """
        [
          {
            "tag_name": "$tag",
            "name": "$tag",
            "description": "Release $tag",
            "released_at": "2026-12-01T00:00:00Z",
            "upcoming_release": false,
            "assets": {
              "count": 1,
              "links": [
                {
                  "id": 1,
                  "name": "app-$tag.apk",
                  "url": "https://gitlab.com/$repoPath/uploads/app-$tag.apk",
                  "direct_asset_url": "https://gitlab.com/$repoPath/uploads/app-$tag.apk"
                }
              ]
            }
          }
        ]
    """.trimIndent()

    private fun codebergReleaseJson(tag: String, repoPath: String): String = """
        [
          {
            "tag_name": "$tag",
            "name": "$tag",
            "body": "Release $tag",
            "published_at": "2026-12-01T00:00:00Z",
            "draft": false,
            "prerelease": false,
            "assets": [
              {
                "name": "app-$tag.apk",
                "size": 2048,
                "browser_download_url": "https://codeberg.org/$repoPath/releases/download/$tag/app-$tag.apk",
                "content_type": "application/vnd.android.package-archive"
              }
            ]
          }
        ]
    """.trimIndent()
}
