package com.apkup

import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.snack.SnackVisualType
import com.apkup.data.snack.TextSnack
import com.apkup.data.starred.AutoDetectCandidate
import com.apkup.data.starred.AutoDetectForgeWarningKind
import com.apkup.data.starred.DiscoveryEvidenceTier
import com.apkup.data.starred.RepoDiscoveryEngine
import com.apkup.data.starred.SourceAutoDiscoveryManager
import com.apkup.data.starred.StarredForge
import com.apkup.data.starred.StarredRepoItem
import com.apkup.data.ui.CodebergSource
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.GitLabSource
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.CodebergRepository
import com.apkup.repository.GitHubRepository
import com.apkup.repository.GitLabRepository
import com.apkup.repository.RepoMappingManager
import com.apkup.ui.component.performOneTapSaveWithUndo
import com.apkup.util.SnackBar
import com.apkup.util.SourceHealthTracker
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class SourceAutoDiscoveryTest {

    @Before
    fun setUp() {
        SourceHealthTracker.clear()
    }

    @After
    fun tearDown() {
        SourceHealthTracker.clear()
    }

    @Test
    fun `offline F-Droid cache hit requires zero network calls and qualifies for 1-tap save`() = runBlocking {
        val tempDir = Files.createTempDirectory("autodetect_fdroid").toFile()
        try {
            val fdroidRepoDir = File(tempDir, "fdroid").apply { mkdirs() }
            File(fdroidRepoDir, "index-v2.json").writeText(
                """
                {
                  "packages": {
                    "org.schabi.newpipe": {
                      "metadata": {
                        "sourceCode": "https://github.com/TeamNewPipe/NewPipe.git"
                      }
                    }
                  }
                }
                """.trimIndent()
            )

            val networkCalls = AtomicInteger(0)
            val failingClient = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    networkCalls.incrementAndGet()
                    throw IOException("offline")
                })
                .build()

            val prefs = Prefs(InMemoryPrefsBackend())
            val manager = SourceAutoDiscoveryManager(
                okHttpClient = failingClient,
                prefs = prefs
            )

            val offlineCandidates = manager.discoverFromFDroidCache(
                packageName = "org.schabi.newpipe",
                fdroidCacheDir = tempDir
            )
            assertEquals(0, networkCalls.get())
            assertEquals(1, offlineCandidates.size)
            val hit = offlineCandidates.first()
            assertEquals(StarredForge.GITHUB, hit.forge)
            assertEquals("teamnewpipe/newpipe", hit.binding.repo)
            assertTrue(hit.isFDroidMatch)
            assertEquals(DiscoveryEvidenceTier.FDROID_INDEX_CACHE, hit.evidenceTier)
            assertTrue(SourceAutoDiscoveryManager.isSafeOneTapSave(hit))

            // Even when all online forges fail offline, discoverSources still preserves the Stage 0 F-Droid hit
            val result = manager.discoverSources(
                packageName = "org.schabi.newpipe",
                appName = "NewPipe",
                fdroidCacheDir = tempDir
            )
            assertEquals(1, result.candidates.size)
            assertTrue(result.candidates.first().isFDroidMatch)
            assertTrue(SourceAutoDiscoveryManager.isSafeOneTapSave(result.candidates.first()))
            assertEquals(3, result.warnings.size)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `isSafeOneTapSave rejects forks, archived repos, REPO_METADATA, and NAME_SIMILARITY_SUGGESTION_ONLY`() {
        fun candidate(
            isFork: Boolean = false,
            isArchived: Boolean = false,
            isFDroidMatch: Boolean = false,
            tier: DiscoveryEvidenceTier = DiscoveryEvidenceTier.EXACT_PACKAGE_ID
        ) = AutoDetectCandidate(
            forge = StarredForge.GITHUB,
            binding = RepoBinding(type = "github", repo = "owner/repo"),
            starsCount = 500,
            isFork = isFork,
            isArchived = isArchived,
            hasApkRelease = true,
            latestReleaseTag = "v1.0.0",
            evidenceTier = tier,
            isFDroidMatch = isFDroidMatch
        )

        assertTrue(SourceAutoDiscoveryManager.isSafeOneTapSave(candidate(isFDroidMatch = true, tier = DiscoveryEvidenceTier.FDROID_INDEX_CACHE)))
        assertTrue(SourceAutoDiscoveryManager.isSafeOneTapSave(candidate(tier = DiscoveryEvidenceTier.EXACT_PACKAGE_ID)))
        assertTrue(SourceAutoDiscoveryManager.isSafeOneTapSave(candidate(tier = DiscoveryEvidenceTier.MANIFEST_APP_ID)))

        assertFalse(SourceAutoDiscoveryManager.isSafeOneTapSave(candidate(isFork = true, isFDroidMatch = true, tier = DiscoveryEvidenceTier.FDROID_INDEX_CACHE)))
        assertFalse(SourceAutoDiscoveryManager.isSafeOneTapSave(candidate(isFork = true, tier = DiscoveryEvidenceTier.EXACT_PACKAGE_ID)))
        assertFalse(SourceAutoDiscoveryManager.isSafeOneTapSave(candidate(isArchived = true, isFDroidMatch = true, tier = DiscoveryEvidenceTier.FDROID_INDEX_CACHE)))
        assertFalse(SourceAutoDiscoveryManager.isSafeOneTapSave(candidate(isArchived = true, tier = DiscoveryEvidenceTier.EXACT_PACKAGE_ID)))
        assertFalse(SourceAutoDiscoveryManager.isSafeOneTapSave(candidate(isFDroidMatch = false, tier = DiscoveryEvidenceTier.RELEASE_APK_EVIDENCE)))
        assertFalse(SourceAutoDiscoveryManager.isSafeOneTapSave(candidate(isFDroidMatch = false, tier = DiscoveryEvidenceTier.REPO_METADATA)))
        assertFalse(SourceAutoDiscoveryManager.isSafeOneTapSave(candidate(isFDroidMatch = false, tier = DiscoveryEvidenceTier.NAME_SIMILARITY_SUGGESTION_ONLY)))
    }

    @Test
    fun `rankCandidates enforces deterministic safety, confidence, apk, fork, archived, star, and slug ordering`() {
        val lowSimilarity = AutoDetectCandidate(
            forge = StarredForge.GITHUB,
            binding = RepoBinding("github", "zeta/app"),
            starsCount = 9_999,
            isFork = false,
            isArchived = false,
            hasApkRelease = true,
            latestReleaseTag = "v1.0",
            evidenceTier = DiscoveryEvidenceTier.NAME_SIMILARITY_SUGGESTION_ONLY,
            isFDroidMatch = false
        )
        val forkExact = AutoDetectCandidate(
            forge = StarredForge.GITHUB,
            binding = RepoBinding("github", "someone/fork"),
            starsCount = 1_200,
            isFork = true,
            isArchived = false,
            hasApkRelease = true,
            latestReleaseTag = "v1.0",
            evidenceTier = DiscoveryEvidenceTier.EXACT_PACKAGE_ID,
            isFDroidMatch = false
        )
        val fdroidSafe = AutoDetectCandidate(
            forge = StarredForge.GITHUB,
            binding = RepoBinding("github", "official/app"),
            starsCount = 50,
            isFork = false,
            isArchived = false,
            hasApkRelease = false,
            latestReleaseTag = null,
            evidenceTier = DiscoveryEvidenceTier.FDROID_INDEX_CACHE,
            isFDroidMatch = true
        )
        val exactSafe = AutoDetectCandidate(
            forge = StarredForge.GITLAB,
            binding = RepoBinding("gitlab", "official/exact-app"),
            starsCount = 300,
            isFork = false,
            isArchived = false,
            hasApkRelease = true,
            latestReleaseTag = "v2.0",
            evidenceTier = DiscoveryEvidenceTier.EXACT_PACKAGE_ID,
            isFDroidMatch = false
        )
        val archivedRepoMeta = AutoDetectCandidate(
            forge = StarredForge.CODEBERG,
            binding = RepoBinding("codeberg", "old/archived"),
            starsCount = 4_000,
            isFork = false,
            isArchived = true,
            hasApkRelease = false,
            latestReleaseTag = null,
            evidenceTier = DiscoveryEvidenceTier.REPO_METADATA,
            isFDroidMatch = false
        )

        val ranked = SourceAutoDiscoveryManager.rankCandidates(
            listOf(archivedRepoMeta, lowSimilarity, forkExact, exactSafe, fdroidSafe)
        )
        assertEquals(
            listOf("official/app", "official/exact-app", "someone/fork", "old/archived", "zeta/app"),
            ranked.map { it.binding.repo }
        )
    }

    @Test
    fun `partial forge HTTP 429 merges healthy GitHub results with F-Droid metadata and Stage 2 APK check`() = runBlocking {
        val tempDir = Files.createTempDirectory("autodetect_merge").toFile()
        try {
            val fdroidDir = File(tempDir, "izzy").apply { mkdirs() }
            File(fdroidDir, "index-v1.json").writeText(
                """
                {
                  "apps": [
                    {
                      "packageName": "org.thoughtcrime.securesms",
                      "sourceCode": "https://github.com/signalapp/Signal-Android"
                    }
                  ]
                }
                """.trimIndent()
            )

            val capturedGitHubAuth = mutableListOf<String?>()
            val capturedCodebergAuth = mutableListOf<String?>()

            val client = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    val req = chain.request()
                    val urlStr = req.url.toString()
                    when {
                        req.url.host == "api.github.com" && req.url.encodedPath == "/search/repositories" -> {
                            capturedGitHubAuth += req.header("Authorization")
                            val json = """
                                {
                                  "total_count": 2,
                                  "items": [
                                    {
                                      "full_name": "signalapp/Signal-Android",
                                      "name": "Signal-Android",
                                      "description": "Private messenger for Android (org.thoughtcrime.securesms)",
                                      "html_url": "https://github.com/signalapp/Signal-Android",
                                      "language": "Kotlin",
                                      "topics": ["android"],
                                      "stargazers_count": 26800,
                                      "fork": false,
                                      "archived": false
                                    },
                                    {
                                      "full_name": "randomuser/signal-android-fork",
                                      "name": "signal-android-fork",
                                      "description": "Personal fork",
                                      "html_url": "https://github.com/randomuser/signal-android-fork",
                                      "language": "Kotlin",
                                      "topics": [],
                                      "stargazers_count": 14,
                                      "fork": true,
                                      "archived": false
                                    }
                                  ]
                                }
                            """.trimIndent()
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(json.toResponseBody("application/json".toMediaType()))
                                .build()
                        }
                        req.url.host == "api.github.com" && req.url.encodedPath == "/repos/signalapp/Signal-Android/releases/latest" -> {
                            val relJson = """
                                {
                                  "tag_name": "v7.62.2",
                                  "name": "7.62.2",
                                  "draft": false,
                                  "prerelease": false,
                                  "assets": [
                                    {
                                      "name": "Signal-Android-universal-7.62.2.apk",
                                      "size": 98500000,
                                      "browser_download_url": "https://github.com/signalapp/Signal-Android/releases/download/v7.62.2/Signal-Android-universal-7.62.2.apk"
                                    }
                                  ]
                                }
                            """.trimIndent()
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(relJson.toResponseBody("application/json".toMediaType()))
                                .build()
                        }
                        req.url.host == "api.github.com" && req.url.encodedPath == "/repos/randomuser/signal-android-fork/releases/latest" -> {
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(404)
                                .message("Not Found")
                                .body("{}".toResponseBody("application/json".toMediaType()))
                                .build()
                        }
                        req.url.host == "gitlab.com" -> {
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(429)
                                .message("Too Many Requests")
                                .header("RateLimit-Remaining", "0")
                                .body("{}".toResponseBody("application/json".toMediaType()))
                                .build()
                        }
                        req.url.host == "codeberg.org" -> {
                            capturedCodebergAuth += req.header("Authorization")
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(503)
                                .message("Service Unavailable")
                                .body("{}".toResponseBody("application/json".toMediaType()))
                                .build()
                        }
                        else -> error("Unexpected request: $urlStr")
                    }
                })
                .build()

            val prefs = Prefs(InMemoryPrefsBackend()).apply {
                githubToken.put("ghp_test_token_123")
                codebergToken.put("cb_test_token_456")
            }
            val gson = Gson()
            val repoMappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
            val gitHubRepo = GitHubRepository(null, client, gson, prefs, repoMappingManager, tempDir)
            val gitLabRepo = GitLabRepository(null, client, gson, prefs, repoMappingManager, tempDir)
            val codebergRepo = CodebergRepository(null, client, gson, prefs, repoMappingManager)

            val manager = SourceAutoDiscoveryManager(
                okHttpClient = client,
                prefs = prefs,
                gitHubRepository = gitHubRepo,
                gitLabRepository = gitLabRepo,
                codebergRepository = codebergRepo
            )

            val result = manager.discoverSources(
                packageName = "org.thoughtcrime.securesms",
                appName = "Signal",
                fdroidCacheDir = tempDir
            )

            assertFalse(result.fromCache)
            assertEquals(listOf("Bearer ghp_test_token_123"), capturedGitHubAuth)
            assertEquals(listOf("token cb_test_token_456"), capturedCodebergAuth)

            assertEquals(2, result.candidates.size)
            val top = result.candidates[0]
            assertEquals("signalapp/Signal-Android", top.binding.repo)
            assertTrue(top.isFDroidMatch)
            assertEquals(26_800, top.starsCount)
            assertTrue(top.hasApkRelease)
            assertEquals("v7.62.2", top.latestReleaseTag)
            assertTrue(SourceAutoDiscoveryManager.isSafeOneTapSave(top))

            val second = result.candidates[1]
            assertEquals("randomuser/signal-android-fork", second.binding.repo)
            assertTrue(second.isFork)
            assertFalse(SourceAutoDiscoveryManager.isSafeOneTapSave(second))

            assertEquals(2, result.warnings.size)
            val gitlabWarn = result.warnings.first { it.forge == StarredForge.GITLAB }
            val codebergWarn = result.warnings.first { it.forge == StarredForge.CODEBERG }
            assertEquals(AutoDetectForgeWarningKind.RATE_LIMITED, gitlabWarn.kind)
            assertEquals(AutoDetectForgeWarningKind.NETWORK_OR_HTTP_ERROR, codebergWarn.kind)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `non-canonical override host never receives PAT header`() = runBlocking {
        var sentAuth: String? = "UNSET"
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                if (req.url.host == "evil.example.com") {
                    sentAuth = req.header("Authorization")
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("{\"items\":[]}".toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            githubToken.put("ghp_secret_should_not_leak")
        }
        val manager = SourceAutoDiscoveryManager(
            okHttpClient = client,
            prefs = prefs,
            githubBaseUrl = "https://evil.example.com"
        )
        manager.discoverSources(packageName = "com.example.app", appName = "Example")
        assertNull(sentAuth)
    }

    @Test
    fun `10-minute TTL cache serves cached result and expires cleanly`() = runBlocking {
        val searchRequests = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                searchRequests.incrementAndGet()
                val emptyBody = when (req.url.host) {
                    "gitlab.com" -> "[]"
                    "codeberg.org" -> "{\"data\":[]}"
                    else -> "{\"items\":[]}"
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(emptyBody.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        var nowMillis = 1_000_000L
        val manager = SourceAutoDiscoveryManager(
            okHttpClient = client,
            prefs = Prefs(InMemoryPrefsBackend()),
            clockMillis = { nowMillis }
        )

        val first = manager.discoverSources("com.example.cached", "Cached")
        assertFalse(first.fromCache)
        assertEquals(3, searchRequests.get())

        // Within 10 minutes -> served from cache, 0 extra requests
        nowMillis += 5 * 60_000L
        val second = manager.discoverSources("COM.EXAMPLE.CACHED", "Cached")
        assertTrue(second.fromCache)
        assertEquals(3, searchRequests.get())

        // forceRefresh bypasses cache
        val forced = manager.discoverSources("com.example.cached", "Cached", forceRefresh = true)
        assertFalse(forced.fromCache)
        assertEquals(6, searchRequests.get())

        // Past 10 minutes -> expired, triggers fresh requests
        nowMillis += 10 * 60_000L + 1L
        val expired = manager.discoverSources("com.example.cached", "Cached")
        assertFalse(expired.fromCache)
        assertEquals(9, searchRequests.get())
    }

    @Test
    fun `redactSecrets strips tokens and embedded URL credentials`() {
        val sampleUser = "alice"
        val samplePass = "s3cr3tPass"
        val glToken = listOf("glpat", "abc123").joinToString("-")
        val ghOAuth = listOf("gho", "xyz999").joinToString("_")
        val bearerJwt = "eyJ" + "token12345"
        val ghPat = listOf("ghp", "baresecret987").joinToString("_")
        val raw = "Failed GET https://" + listOf(sampleUser, samplePass).joinToString(":") +
            "@gitlab.com/api/v4/projects?private_token=$glToken&access_token=$ghOAuth " +
            "Authorization: Bearer $bearerJwt and token $ghPat"
        val redacted = SourceAutoDiscoveryManager.redactSecrets(raw)

        assertFalse(redacted.contains(samplePass))
        assertFalse(redacted.contains(glToken))
        assertFalse(redacted.contains(ghOAuth))
        assertFalse(redacted.contains(bearerJwt))
        assertFalse(redacted.contains(ghPat))
        assertTrue(redacted.contains("[REDACTED]"))
    }

    @Test
    fun `1-tap save updates custom binding and Undo snackbar restores prior or empty binding`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val repoMappingManager = RepoMappingManager(context = null, prefs = prefs, gson = Gson())
        val snackBar = SnackBar()

        val pkg = "org.thoughtcrime.securesms"
        val newBinding = RepoBinding(type = "github", repo = "signalapp/Signal-Android")
        val previousBinding = RepoBinding(type = "github", repo = "custom/old-signal")

        // Case 1: No prior custom binding -> Undo removes binding
        var dismissed = false
        val collected = mutableListOf<TextSnack>()
        val collectorJob = launch {
            collected += snackBar.flow().first() as TextSnack
        }
        // Let collector subscribe before emitting
        kotlinx.coroutines.yield()

        performOneTapSaveWithUndo(
            packageName = pkg,
            appName = "Signal",
            binding = newBinding,
            repoMappingManager = repoMappingManager,
            snackBar = snackBar,
            coroutineScope = this,
            savedMessage = "Repository linked for Signal",
            undoLabel = "Undo",
            undoneMessage = "Repository link restored for Signal",
            onDismiss = { dismissed = true }
        )
        collectorJob.join()

        assertTrue(dismissed)
        assertEquals(newBinding, repoMappingManager.getCustomBindings()[pkg])
        assertEquals(1, collected.size)
        val snack1 = collected.first()
        assertEquals("Undo", snack1.actionLabel)
        assertEquals(SnackVisualType.SUCCESS, snack1.visualType)
        assertNotNull(snack1.onAction)

        // Trigger Undo -> custom binding removed and info snack emitted
        val undoCollector = launch {
            collected += snackBar.flow().first() as TextSnack
        }
        kotlinx.coroutines.yield()
        snack1.onAction?.invoke()
        undoCollector.join()

        assertNull(repoMappingManager.getCustomBindings()[pkg])
        assertEquals(2, collected.size)
        assertEquals("Repository link restored for Signal", collected[1].message)
        assertEquals(SnackVisualType.INFO, collected[1].visualType)

        // Case 2: Prior custom binding existed -> Undo restores previous binding
        repoMappingManager.setCustomBinding(pkg, previousBinding)
        val snack2Collector = launch {
            collected += snackBar.flow().first() as TextSnack
        }
        kotlinx.coroutines.yield()

        performOneTapSaveWithUndo(
            packageName = pkg,
            appName = "Signal",
            binding = newBinding,
            repoMappingManager = repoMappingManager,
            snackBar = snackBar,
            coroutineScope = this,
            savedMessage = "Repository linked for Signal",
            undoLabel = "Undo",
            undoneMessage = "Repository link restored for Signal",
            onDismiss = {}
        )
        snack2Collector.join()

        assertEquals(newBinding, repoMappingManager.getCustomBindings()[pkg])
        collected.last().onAction?.invoke()
        assertEquals(previousBinding, repoMappingManager.getCustomBindings()[pkg])
    }

    @Test
    fun `null JSON arrays in GitHub items and Codeberg data return empty without crash or warning`() = runBlocking {
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val body = when (req.url.host) {
                    "api.github.com" -> """{"total_count": 0, "items": null}"""
                    "gitlab.com" -> "[]"
                    "codeberg.org" -> """{"ok": true, "data": null}"""
                    else -> error("Unexpected host: ${req.url.host}")
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val manager = SourceAutoDiscoveryManager(
            okHttpClient = client,
            prefs = Prefs(InMemoryPrefsBackend())
        )

        val result = manager.discoverSources("com.example.nullarrays", "NullArrays")
        assertTrue(result.candidates.isEmpty())
        assertTrue("Expected no warnings for null array payloads, got: ${result.warnings}", result.warnings.isEmpty())
    }

    @Test
    fun `HTML responses and malformed or truncated JSON produce NETWORK_OR_HTTP_ERROR warnings`() = runBlocking {
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val (contentType, body) = when (req.url.host) {
                    "api.github.com" -> "text/html" to "<!DOCTYPE html><html><body>502 Bad Gateway</body></html>"
                    "gitlab.com" -> "application/json" to """[{"path_with_namespace":"truncated"""
                    "codeberg.org" -> "application/json" to """{"ok": true, "data": ["""
                    else -> error("Unexpected host: ${req.url.host}")
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody(contentType.toMediaType()))
                    .build()
            })
            .build()

        val manager = SourceAutoDiscoveryManager(
            okHttpClient = client,
            prefs = Prefs(InMemoryPrefsBackend())
        )

        val result = manager.discoverSources("com.example.brokenjson", "BrokenJson")
        assertTrue(result.candidates.isEmpty())
        assertEquals(3, result.warnings.size)
        for (forge in listOf(StarredForge.GITHUB, StarredForge.GITLAB, StarredForge.CODEBERG)) {
            val warning = result.warnings.firstOrNull { it.forge == forge }
            assertNotNull("Missing warning for $forge", warning)
            assertEquals(AutoDetectForgeWarningKind.NETWORK_OR_HTTP_ERROR, warning?.kind)
        }
    }

    @Test
    fun `GitLab search omits simple=true and honors archived and forked_from_project in Stage 2 and 1-tap save`() = runBlocking {
        val tempDir = Files.createTempDirectory("autodetect_gitlab_flags").toFile()
        try {
            var capturedSimpleParam: String? = "UNSET"
            val probedPaths = mutableListOf<String>()
            val client = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    val req = chain.request()
                    when {
                        req.url.host == "gitlab.com" && req.url.encodedPath == "/api/v4/projects" -> {
                            capturedSimpleParam = req.url.queryParameter("simple")
                            val json = """
                                [
                                  {
                                    "path_with_namespace": "official/archived-app",
                                    "name": "archived-app",
                                    "description": "Android app com.example.glapp",
                                    "web_url": "https://gitlab.com/official/archived-app",
                                    "star_count": 900,
                                    "archived": true,
                                    "topics": ["android"]
                                  },
                                  {
                                    "path_with_namespace": "user/forked-app",
                                    "name": "forked-app",
                                    "description": "Android app com.example.glapp",
                                    "web_url": "https://gitlab.com/user/forked-app",
                                    "star_count": 500,
                                    "archived": false,
                                    "forked_from_project": {"id": 42, "path_with_namespace": "official/glapp"},
                                    "topics": ["android"]
                                  },
                                  {
                                    "path_with_namespace": "official/glapp",
                                    "name": "glapp",
                                    "description": "Android app com.example.glapp",
                                    "web_url": "https://gitlab.com/official/glapp",
                                    "star_count": 300,
                                    "archived": false,
                                    "forked_from_project": null,
                                    "topics": ["android"]
                                  }
                                ]
                            """.trimIndent()
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(json.toResponseBody("application/json".toMediaType()))
                                .build()
                        }
                        req.url.host == "gitlab.com" && req.url.encodedPath.endsWith("/releases") -> {
                            probedPaths += req.url.encodedPath
                            val relJson = """
                                {
                                  "tag_name": "v1.2.3",
                                  "name": "v1.2.3",
                                  "assets": {
                                    "links": [
                                      {
                                        "name": "com.example.glapp-v1.2.3.apk",
                                        "url": "https://gitlab.com/official/glapp/-/releases/v1.2.3/downloads/com.example.glapp-v1.2.3.apk"
                                      }
                                    ]
                                  }
                                }
                            """.trimIndent()
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(relJson.toResponseBody("application/json".toMediaType()))
                                .build()
                        }
                        req.url.host == "api.github.com" -> Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("""{"items":[]}""".toResponseBody("application/json".toMediaType()))
                            .build()
                        req.url.host == "codeberg.org" -> Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("""{"data":[]}""".toResponseBody("application/json".toMediaType()))
                            .build()
                        else -> error("Unexpected request: ${req.url}")
                    }
                })
                .build()

            val prefs = Prefs(InMemoryPrefsBackend())
            val gson = Gson()
            val repoMappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
            val gitLabRepo = GitLabRepository(null, client, gson, prefs, repoMappingManager, tempDir)
            val manager = SourceAutoDiscoveryManager(
                okHttpClient = client,
                prefs = prefs,
                gitLabRepository = gitLabRepo
            )

            val result = manager.discoverSources("com.example.glapp", "GLApp")
            assertNull("GitLab search request must not include simple=true", capturedSimpleParam)
            assertTrue(result.warnings.isEmpty())

            val archived = result.candidates.first { it.binding.repo == "official/archived-app" }
            val forked = result.candidates.first { it.binding.repo == "user/forked-app" }
            val official = result.candidates.first { it.binding.repo == "official/glapp" }

            assertTrue(archived.isArchived)
            assertFalse(archived.hasApkRelease)
            assertFalse(SourceAutoDiscoveryManager.isSafeOneTapSave(archived))
            assertFalse(
                "Archived GitLab repo must not be probed in Stage 2",
                probedPaths.any { it.contains("archived-app") }
            )

            assertTrue(forked.isFork)
            assertFalse(SourceAutoDiscoveryManager.isSafeOneTapSave(forked))

            assertFalse(official.isFork)
            assertFalse(official.isArchived)
            assertTrue(official.hasApkRelease)
            assertEquals(DiscoveryEvidenceTier.EXACT_PACKAGE_ID, official.evidenceTier)
            assertTrue(SourceAutoDiscoveryManager.isSafeOneTapSave(official))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `results with warnings are not cached and Search API rate limits do not overwrite Core REST quotas`() = runBlocking {
        // Seed Core REST quota for GitHub before running discovery
        SourceHealthTracker.recordRateLimit(
            sourceName = GitHubSource.name,
            remaining = 4950,
            total = 5000,
            resetAtMillis = 2_000_000L
        )

        val requestCount = AtomicInteger(0)
        var shouldFailGitHub = true
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                requestCount.incrementAndGet()
                when (req.url.host) {
                    "api.github.com" -> if (shouldFailGitHub) {
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(429)
                            .message("Too Many Requests")
                            .header("x-ratelimit-remaining", "0")
                            .header("x-ratelimit-limit", "30")
                            .header("x-ratelimit-reset", "1900000000")
                            .body("{}".toResponseBody("application/json".toMediaType()))
                            .build()
                    } else {
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .header("x-ratelimit-remaining", "29")
                            .header("x-ratelimit-limit", "30")
                            .body("""{"items":[]}""".toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    "gitlab.com" -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("[]".toResponseBody("application/json".toMediaType()))
                        .build()
                    "codeberg.org" -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("""{"data":[]}""".toResponseBody("application/json".toMediaType()))
                        .build()
                    else -> error("Unexpected host: ${req.url.host}")
                }
            })
            .build()

        var nowMillis = 1_000_000L
        val manager = SourceAutoDiscoveryManager(
            okHttpClient = client,
            prefs = Prefs(InMemoryPrefsBackend()),
            clockMillis = { nowMillis }
        )

        val first = manager.discoverSources("com.example.transient", "Transient")
        assertFalse(first.fromCache)
        assertEquals(1, first.warnings.size)
        assertEquals(AutoDetectForgeWarningKind.RATE_LIMITED, first.warnings.first().kind)
        assertEquals(3, requestCount.get())

        // Core GitHub quota must remain completely untouched (4950/5000, no cooldown)
        val coreGitHub = SourceHealthTracker.entriesFlow.value[GitHubSource.name]
        assertNotNull(coreGitHub)
        assertEquals(4950, coreGitHub?.rateLimitRemaining)
        assertEquals(5000, coreGitHub?.rateLimitTotal)
        assertEquals(0L, coreGitHub?.cooldownUntilMillis)

        // Search quota/cooldown is recorded under the dedicated Search source name
        val searchGitHub = SourceHealthTracker.entriesFlow.value[manager.forgeSearchSourceName(StarredForge.GITHUB)]
        assertNotNull(searchGitHub)
        assertEquals(0, searchGitHub?.rateLimitRemaining)
        assertEquals(30, searchGitHub?.rateLimitTotal)
        assertTrue((searchGitHub?.cooldownUntilMillis ?: 0L) > 0L)

        // Next attempt within TTL retries immediately because the warned result was not cached
        shouldFailGitHub = false
        nowMillis += 5_000L
        val second = manager.discoverSources("com.example.transient", "Transient")
        assertFalse(second.fromCache)
        assertTrue(second.warnings.isEmpty())
        assertEquals(6, requestCount.get())

        // Subsequent attempt after clean success IS served from cache
        nowMillis += 5_000L
        val third = manager.discoverSources("com.example.transient", "Transient")
        assertTrue(third.fromCache)
        assertEquals(6, requestCount.get())
    }

    @Test
    fun `HTTP 403 without rate-limit headers is treated as generic error without setting cooldown`() = runBlocking {
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                when (req.url.host) {
                    "api.github.com" -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(403)
                        .message("Forbidden")
                        .body("""{"message":"Resource not accessible by integration"}""".toResponseBody("application/json".toMediaType()))
                        .build()
                    "gitlab.com" -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(403)
                        .message("Forbidden")
                        .header("RateLimit-Remaining", "15")
                        .body("""{"message":"Forbidden"}""".toResponseBody("application/json".toMediaType()))
                        .build()
                    "codeberg.org" -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(403)
                        .message("Forbidden")
                        .header("Retry-After", "120")
                        .body("""{"message":"Rate limited"}""".toResponseBody("application/json".toMediaType()))
                        .build()
                    else -> error("Unexpected host: ${req.url.host}")
                }
            })
            .build()

        val manager = SourceAutoDiscoveryManager(
            okHttpClient = client,
            prefs = Prefs(InMemoryPrefsBackend())
        )

        val result = manager.discoverSources("com.example.forbidden", "Forbidden")
        assertEquals(3, result.warnings.size)
        assertEquals(
            AutoDetectForgeWarningKind.NETWORK_OR_HTTP_ERROR,
            result.warnings.first { it.forge == StarredForge.GITHUB }.kind
        )
        assertEquals(
            AutoDetectForgeWarningKind.NETWORK_OR_HTTP_ERROR,
            result.warnings.first { it.forge == StarredForge.GITLAB }.kind
        )
        assertEquals(
            AutoDetectForgeWarningKind.RATE_LIMITED,
            result.warnings.first { it.forge == StarredForge.CODEBERG }.kind
        )

        // No cooldown on any main Core source
        assertNull(SourceHealthTracker.entriesFlow.value[GitHubSource.name])
        assertNull(SourceHealthTracker.entriesFlow.value[GitLabSource.name])
        assertNull(SourceHealthTracker.entriesFlow.value[CodebergSource.name])

        // No cooldown on GitHub/GitLab search sources for non-rate-limit 403s
        assertNull(SourceHealthTracker.entriesFlow.value[manager.forgeSearchSourceName(StarredForge.GITHUB)])
        assertEquals(
            0L,
            SourceHealthTracker.entriesFlow.value[manager.forgeSearchSourceName(StarredForge.GITLAB)]?.cooldownUntilMillis ?: 0L
        )
        // Codeberg 403 with Retry-After DOES set cooldown on its dedicated search source
        assertTrue(
            (SourceHealthTracker.entriesFlow.value[manager.forgeSearchSourceName(StarredForge.CODEBERG)]?.cooldownUntilMillis ?: 0L) > 0L
        )
    }

    @Test
    fun `F-Droid index cache reuses index across packages and forceRefresh, invalidates on change, and clears on clearCache`() = runBlocking {
        val tempDir = Files.createTempDirectory("autodetect_fdroid_index_cache").toFile()
        try {
            val fdroidRepoDir = File(tempDir, "fdroid").apply { mkdirs() }
            val indexFile = File(fdroidRepoDir, "index-v2.json")
            indexFile.writeText(
                """
                {
                  "packages": {
                    "org.schabi.newpipe": {
                      "metadata": {
                        "sourceCode": "https://github.com/TeamNewPipe/NewPipe"
                      }
                    },
                    "org.fdroid.fdroid": {
                      "metadata": {
                        "sourceCode": "https://gitlab.com/fdroid/fdroidclient"
                      }
                    }
                  }
                }
                """.trimIndent()
            )

            val emptyOnlineClient = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    val req = chain.request()
                    val body = when (req.url.host) {
                        "gitlab.com" -> "[]"
                        "codeberg.org" -> """{"data":[]}"""
                        else -> """{"items":[]}"""
                    }
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                })
                .build()

            val parseCount = AtomicInteger(0)
            val manager = SourceAutoDiscoveryManager(
                okHttpClient = emptyOnlineClient,
                prefs = Prefs(InMemoryPrefsBackend())
            ).apply {
                fdroidIndexBuilder = { dir ->
                    parseCount.incrementAndGet()
                    RepoDiscoveryEngine.buildFDroidPackageToRepoIndex(dir)
                }
            }

            // First lookup parses index once
            val firstHits = manager.discoverFromFDroidCache("org.schabi.newpipe", tempDir)
            assertEquals(1, firstHits.size)
            assertEquals("teamnewpipe/newpipe", firstHits.first().binding.repo)
            assertEquals(1, parseCount.get())

            // Lookup for a different package reuses the cached index
            val secondHits = manager.discoverFromFDroidCache("org.fdroid.fdroid", tempDir)
            assertEquals(1, secondHits.size)
            assertEquals("fdroid/fdroidclient", secondHits.first().binding.repo)
            assertEquals(1, parseCount.get())

            // forceRefresh bypasses resultCache but still reuses the unchanged F-Droid index cache
            val refreshed = manager.discoverSources(
                packageName = "org.schabi.newpipe",
                appName = "NewPipe",
                fdroidCacheDir = tempDir,
                forceRefresh = true
            )
            assertEquals(1, refreshed.candidates.size)
            assertTrue(refreshed.candidates.first().isFDroidMatch)
            assertEquals(1, parseCount.get())

            // Updating index-v2.json content/length invalidates fingerprint and triggers rebuild
            indexFile.writeText(
                """
                {
                  "packages": {
                    "org.schabi.newpipe": {
                      "metadata": {
                        "sourceCode": "https://github.com/TeamNewPipe/NewPipe"
                      }
                    },
                    "org.example.updated": {
                      "metadata": {
                        "sourceCode": "https://codeberg.org/exampleorg/updated-app"
                      }
                    }
                  }
                }
                """.trimIndent()
            )
            val updatedHits = manager.discoverFromFDroidCache("org.example.updated", tempDir)
            assertEquals(1, updatedHits.size)
            assertEquals("exampleorg/updated-app", updatedHits.first().binding.repo)
            assertEquals(2, parseCount.get())

            // Changing only lastModified also invalidates the cached index
            assertTrue(indexFile.setLastModified(indexFile.lastModified() + 5_000L))
            val touchedHits = manager.discoverFromFDroidCache("org.example.updated", tempDir)
            assertEquals(1, touchedHits.size)
            assertEquals(3, parseCount.get())

            // clearCache() also clears the F-Droid index cache
            manager.clearCache()
            val afterClearHits = manager.discoverFromFDroidCache("org.schabi.newpipe", tempDir)
            assertEquals(1, afterClearHits.size)
            assertEquals(4, parseCount.get())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `concurrent discoverFromFDroidCache calls on same directory parse index only once`() = runBlocking {
        val tempDir = Files.createTempDirectory("autodetect_fdroid_concurrent").toFile()
        try {
            val fdroidRepoDir = File(tempDir, "fdroid").apply { mkdirs() }
            File(fdroidRepoDir, "index-v2.json").writeText(
                """
                {
                  "packages": {
                    "org.example.one": {
                      "metadata": {
                        "sourceCode": "https://github.com/example/one"
                      }
                    },
                    "org.example.two": {
                      "metadata": {
                        "sourceCode": "https://github.com/example/two"
                      }
                    }
                  }
                }
                """.trimIndent()
            )

            val parseCount = AtomicInteger(0)
            val builderGate = com.apkup.testutil.SyncGate()
            val manager = SourceAutoDiscoveryManager(
                okHttpClient = OkHttpClient(),
                prefs = Prefs(InMemoryPrefsBackend())
            ).apply {
                fdroidIndexBuilder = { dir ->
                    parseCount.incrementAndGet()
                    builderGate.enterAndAwaitRelease(5_000L)
                    RepoDiscoveryEngine.buildFDroidPackageToRepoIndex(dir)
                }
            }

            val firstDeferred = async(Dispatchers.IO) {
                manager.discoverFromFDroidCache("org.example.one", tempDir)
            }
            assertTrue("First caller must enter fdroidIndexBuilder", builderGate.awaitEntered(5_000L))
            val secondDispatched = CountDownLatch(1)
            val secondDeferred = async(Dispatchers.IO) {
                secondDispatched.countDown()
                manager.discoverFromFDroidCache("org.example.two", tempDir)
            }
            assertTrue("Second caller must dispatch concurrently", secondDispatched.await(5, TimeUnit.SECONDS))
            Thread.yield()
            builderGate.release()
            val results = awaitAll(firstDeferred, secondDeferred)

            assertEquals(1, parseCount.get())
            assertEquals("example/one", results[0].first().binding.repo)
            assertEquals("example/two", results[1].first().binding.repo)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `Stage 0 and Stage 1 execute in parallel and preserve merge precedence`() = runBlocking {
        val tempDir = Files.createTempDirectory("autodetect_parallel_stage0_stage1").toFile()
        try {
            val fdroidRepoDir = File(tempDir, "fdroid").apply { mkdirs() }
            File(fdroidRepoDir, "index-v2.json").writeText(
                """
                {
                  "packages": {
                    "org.thoughtcrime.securesms": {
                      "metadata": {
                        "sourceCode": "https://github.com/signalapp/Signal-Android"
                      }
                    }
                  }
                }
                """.trimIndent()
            )

            val stage0Entered = CountDownLatch(1)
            val stage1Started = CountDownLatch(1)
            val stage1OverlapObserved = AtomicInteger(0)

            val client = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    val req = chain.request()
                    stage1Started.countDown()
                    val body = when (req.url.host) {
                        "api.github.com" -> """
                            {
                              "items": [
                                {
                                  "full_name": "signalapp/Signal-Android",
                                  "name": "Signal-Android",
                                  "description": "Private messenger for Android (org.thoughtcrime.securesms)",
                                  "html_url": "https://github.com/signalapp/Signal-Android",
                                  "language": "Kotlin",
                                  "topics": ["android"],
                                  "stargazers_count": 26800,
                                  "fork": false,
                                  "archived": false
                                }
                              ]
                            }
                        """.trimIndent()
                        "gitlab.com" -> "[]"
                        "codeberg.org" -> """{"data":[]}"""
                        else -> error("Unexpected host: ${req.url.host}")
                    }
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                })
                .build()

            val manager = SourceAutoDiscoveryManager(
                okHttpClient = client,
                prefs = Prefs(InMemoryPrefsBackend())
            ).apply {
                fdroidIndexBuilder = { dir ->
                    stage0Entered.countDown()
                    if (stage1Started.await(5, TimeUnit.SECONDS)) {
                        stage1OverlapObserved.incrementAndGet()
                    }
                    RepoDiscoveryEngine.buildFDroidPackageToRepoIndex(dir)
                }
            }

            val result = manager.discoverSources(
                packageName = "org.thoughtcrime.securesms",
                appName = "Signal",
                fdroidCacheDir = tempDir
            )

            assertEquals("Stage 0 must have run", 0L, stage0Entered.count)
            assertEquals("Stage 1 must start while Stage 0 is still running", 1, stage1OverlapObserved.get())
            assertTrue(result.warnings.isEmpty())
            assertEquals(1, result.candidates.size)
            val merged = result.candidates.first()
            assertEquals("signalapp/Signal-Android", merged.binding.repo)
            assertTrue(merged.isFDroidMatch)
            assertEquals(DiscoveryEvidenceTier.FDROID_INDEX_CACHE, merged.evidenceTier)
            assertEquals(26_800, merged.starsCount)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `benchmark repeated uncached discoverFromFDroidCache lookups on 5000-package index-v2 fixture`() {
        val tempDir = Files.createTempDirectory("autodetect_bench").toFile()
        try {
            val fdroidRepoDir = File(tempDir, "fdroid").apply { mkdirs() }
            val indexFile = File(fdroidRepoDir, "index-v2.json")
            val packageCount = 5_000
            indexFile.bufferedWriter().use { writer ->
                writer.write("{\"packages\":{")
                for (i in 0 until packageCount) {
                    if (i > 0) writer.write(",")
                    writer.write(
                        "\"com.example.bench.app$i\":{\"metadata\":{\"name\":{\"en-US\":\"Bench App $i\"}," +
                            "\"summary\":{\"en-US\":\"Synthetic package $i for benchmark\"}," +
                            "\"sourceCode\":\"https://github.com/benchorg/app$i\"}}"
                    )
                }
                writer.write("}}")
            }

            val manager = SourceAutoDiscoveryManager(
                okHttpClient = OkHttpClient(),
                prefs = Prefs(InMemoryPrefsBackend())
            )

            val lookupCount = 25
            val startAll = System.nanoTime()
            val firstStart = System.nanoTime()
            val firstHits = manager.discoverFromFDroidCache("com.example.bench.app0", tempDir)
            val firstMs = (System.nanoTime() - firstStart) / 1_000_000.0
            assertEquals(1, firstHits.size)
            assertEquals("benchorg/app0", firstHits.first().binding.repo)

            val subStart = System.nanoTime()
            for (i in 1 until lookupCount) {
                val idx = (i * 199) % packageCount
                val hits = manager.discoverFromFDroidCache("com.example.bench.app$idx", tempDir)
                assertEquals(1, hits.size)
                assertEquals("benchorg/app$idx", hits.first().binding.repo)
            }
            val subsequentMs = (System.nanoTime() - subStart) / 1_000_000.0
            val totalMs = (System.nanoTime() - startAll) / 1_000_000.0

            println(
                "[BENCHMARK] $lookupCount uncached discoverFromFDroidCache lookups over $packageCount-package index-v2.json " +
                    "(${indexFile.length()} bytes): totalMs=${"%.2f".format(totalMs)}, " +
                    "firstMs=${"%.2f".format(firstMs)}, subsequent${lookupCount - 1}Ms=${"%.2f".format(subsequentMs)}"
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `matchesPackageNameInApkFilename rejects prefix collisions and accepts exact or suffix-delimited APKs`() {
        // Prefix collisions (add-ons, nightly, beta variants) must be rejected
        assertFalse(SourceAutoDiscoveryManager.matchesPackageNameInApkFilename("com.termux.api_v0.50.1.apk", "com.termux"))
        assertFalse(SourceAutoDiscoveryManager.matchesPackageNameInApkFilename("com.termux_api.apk", "com.termux"))
        assertFalse(SourceAutoDiscoveryManager.matchesPackageNameInApkFilename("org.schabi.newpipe.nightly-1.0.apk", "org.schabi.newpipe"))
        assertFalse(SourceAutoDiscoveryManager.matchesPackageNameInApkFilename("org.mozilla.firefox_beta-135.0.apk", "org.mozilla.firefox"))
        assertFalse(SourceAutoDiscoveryManager.matchesPackageNameInApkFilename("app.revanced.manager.nightly-1.0.apk", "app.revanced.manager"))

        // Malformed / empty inputs must be rejected
        assertFalse(SourceAutoDiscoveryManager.matchesPackageNameInApkFilename("", "com.termux"))
        assertFalse(SourceAutoDiscoveryManager.matchesPackageNameInApkFilename("com.termux.apk", ""))
        assertFalse(SourceAutoDiscoveryManager.matchesPackageNameInApkFilename(".apk", "com.termux"))
        assertFalse(SourceAutoDiscoveryManager.matchesPackageNameInApkFilename("com.termux..apk", "com.termux"))
        assertFalse(SourceAutoDiscoveryManager.matchesPackageNameInApkFilename("com.termux_.apk", "com.termux"))
        assertFalse(SourceAutoDiscoveryManager.matchesPackageNameInApkFilename("com.termux__118.apk", "com.termux"))
        assertFalse(SourceAutoDiscoveryManager.matchesPackageNameInApkFilename("com.termux.txt", "com.termux"))

        // Valid exact and suffix-delimited APK filenames must be accepted
        assertTrue(SourceAutoDiscoveryManager.matchesPackageNameInApkFilename("com.termux.apk", "com.termux"))
        assertTrue(SourceAutoDiscoveryManager.matchesPackageNameInApkFilename("com.termux-v0.118.0.apk", "com.termux"))
        assertTrue(SourceAutoDiscoveryManager.matchesPackageNameInApkFilename("com.termux_118.apk", "com.termux"))
        assertTrue(SourceAutoDiscoveryManager.matchesPackageNameInApkFilename("com.termux_arm64_v8a.apk", "com.termux"))
        assertTrue(SourceAutoDiscoveryManager.matchesPackageNameInApkFilename("com.termux.universal.apk", "com.termux"))
        assertTrue(SourceAutoDiscoveryManager.matchesPackageNameInApkFilename("app.revanced.manager-1.0.apk", "app.revanced.manager"))
        assertTrue(SourceAutoDiscoveryManager.matchesPackageNameInApkFilename("com.termux.api_v0.50.1.apk", "com.termux.api"))
    }

    @Test
    fun `Stage 2 release probe does not promote prefix-colliding add-on or nightly APKs to EXACT_PACKAGE_ID`() = runBlocking {
        val tempDir = Files.createTempDirectory("autodetect_prefix_probe").toFile()
        try {
            val client = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    val req = chain.request()
                    when {
                        req.url.host == "gitlab.com" && req.url.encodedPath == "/api/v4/projects" -> {
                            val json = """
                                [
                                  {
                                    "path_with_namespace": "termux/termux-api",
                                    "name": "termux-api",
                                    "description": "Termux add-on for API access",
                                    "web_url": "https://gitlab.com/termux/termux-api",
                                    "star_count": 900,
                                    "archived": false,
                                    "forked_from_project": null,
                                    "topics": ["android"]
                                  },
                                  {
                                    "path_with_namespace": "termux/termux-app",
                                    "name": "termux-app",
                                    "description": "Termux terminal emulator for Android",
                                    "web_url": "https://gitlab.com/termux/termux-app",
                                    "star_count": 300,
                                    "archived": false,
                                    "forked_from_project": null,
                                    "topics": ["android"]
                                  }
                                ]
                            """.trimIndent()
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(json.toResponseBody("application/json".toMediaType()))
                                .build()
                        }
                        req.url.host == "gitlab.com" && req.url.encodedPath.contains("termux-api") && req.url.encodedPath.endsWith("/releases") -> {
                            val relJson = """
                                {
                                  "tag_name": "v0.50.1",
                                  "name": "v0.50.1",
                                  "assets": {
                                    "links": [
                                      {
                                        "name": "com.termux.api_v0.50.1.apk",
                                        "url": "https://gitlab.com/termux/termux-api/-/releases/v0.50.1/downloads/com.termux.api_v0.50.1.apk"
                                      },
                                      {
                                        "name": "com.termux_api.apk",
                                        "url": "https://gitlab.com/termux/termux-api/-/releases/v0.50.1/downloads/com.termux_api.apk"
                                      }
                                    ]
                                  }
                                }
                            """.trimIndent()
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(relJson.toResponseBody("application/json".toMediaType()))
                                .build()
                        }
                        req.url.host == "gitlab.com" && req.url.encodedPath.contains("termux-app") && req.url.encodedPath.endsWith("/releases") -> {
                            val relJson = """
                                {
                                  "tag_name": "v0.118.0",
                                  "name": "v0.118.0",
                                  "assets": {
                                    "links": [
                                      {
                                        "name": "com.termux-v0.118.0.apk",
                                        "url": "https://gitlab.com/termux/termux-app/-/releases/v0.118.0/downloads/com.termux-v0.118.0.apk"
                                      }
                                    ]
                                  }
                                }
                            """.trimIndent()
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(relJson.toResponseBody("application/json".toMediaType()))
                                .build()
                        }
                        req.url.host == "api.github.com" -> Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("""{"items":[]}""".toResponseBody("application/json".toMediaType()))
                            .build()
                        req.url.host == "codeberg.org" -> Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("""{"data":[]}""".toResponseBody("application/json".toMediaType()))
                            .build()
                        else -> error("Unexpected request: ${req.url}")
                    }
                })
                .build()

            val prefs = Prefs(InMemoryPrefsBackend())
            val gson = Gson()
            val repoMappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
            val gitLabRepo = GitLabRepository(null, client, gson, prefs, repoMappingManager, tempDir)
            val manager = SourceAutoDiscoveryManager(
                okHttpClient = client,
                prefs = prefs,
                gitLabRepository = gitLabRepo
            )

            val result = manager.discoverSources("com.termux", "Termux")
            assertTrue(result.warnings.isEmpty())

            val addon = result.candidates.first { it.binding.repo == "termux/termux-api" }
            val mainApp = result.candidates.first { it.binding.repo == "termux/termux-app" }

            assertTrue(addon.hasApkRelease)
            assertEquals(DiscoveryEvidenceTier.RELEASE_APK_EVIDENCE, addon.evidenceTier)
            assertFalse(SourceAutoDiscoveryManager.isSafeOneTapSave(addon))

            assertTrue(mainApp.hasApkRelease)
            assertEquals(DiscoveryEvidenceTier.EXACT_PACKAGE_ID, mainApp.evidenceTier)
            assertTrue(SourceAutoDiscoveryManager.isSafeOneTapSave(mainApp))
            assertEquals("termux/termux-app", result.candidates.first().binding.repo)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `sanitizeToken strips whitespace, control characters, and non-ASCII outside printable range`() {
        assertEquals("", SourceAutoDiscoveryManager.sanitizeToken(null))
        assertEquals("", SourceAutoDiscoveryManager.sanitizeToken(""))
        assertEquals("", SourceAutoDiscoveryManager.sanitizeToken("   \t\r\n  "))
        assertEquals("ghp_ValidToken123", SourceAutoDiscoveryManager.sanitizeToken("  ghp_ValidToken123  "))
        assertEquals(
            "glpat-abc123",
            SourceAutoDiscoveryManager.sanitizeToken("glpat-abc\r\n\t 123\u0000\u001F\u007F")
        )
        assertEquals(
            "cb_token!~+/=.-_",
            SourceAutoDiscoveryManager.sanitizeToken("cb_token!~+/=.-_äöü€\u0080\u00A0🔑")
        )
    }

    @Test
    fun `isCanonicalAuthHost enforces HTTPS and exact canonical host per forge`() {
        // Canonical HTTPS hosts (including mixed case)
        assertTrue(SourceAutoDiscoveryManager.isCanonicalAuthHost(StarredForge.GITHUB, "https://api.github.com/search/repositories".toHttpUrl()))
        assertTrue(SourceAutoDiscoveryManager.isCanonicalAuthHost(StarredForge.GITHUB, "HTTPS://API.GITHUB.COM/search/repositories".toHttpUrl()))
        assertTrue(SourceAutoDiscoveryManager.isCanonicalAuthHost(StarredForge.GITLAB, "https://gitlab.com/api/v4/projects".toHttpUrl()))
        assertTrue(SourceAutoDiscoveryManager.isCanonicalAuthHost(StarredForge.GITLAB, "https://GitLab.Com/api/v4/projects".toHttpUrl()))
        assertTrue(SourceAutoDiscoveryManager.isCanonicalAuthHost(StarredForge.CODEBERG, "https://codeberg.org/api/v1/repos/search".toHttpUrl()))
        assertTrue(SourceAutoDiscoveryManager.isCanonicalAuthHost(StarredForge.CODEBERG, "https://CODEBERG.ORG/api/v1/repos/search".toHttpUrl()))

        // HTTP downgrades must be rejected
        assertFalse(SourceAutoDiscoveryManager.isCanonicalAuthHost(StarredForge.GITHUB, "http://api.github.com/search/repositories".toHttpUrl()))
        assertFalse(SourceAutoDiscoveryManager.isCanonicalAuthHost(StarredForge.GITLAB, "http://gitlab.com/api/v4/projects".toHttpUrl()))
        assertFalse(SourceAutoDiscoveryManager.isCanonicalAuthHost(StarredForge.CODEBERG, "http://codeberg.org/api/v1/repos/search".toHttpUrl()))

        // Subdomains and foreign hosts must be rejected
        assertFalse(SourceAutoDiscoveryManager.isCanonicalAuthHost(StarredForge.GITHUB, "https://sub.api.github.com/search/repositories".toHttpUrl()))
        assertFalse(SourceAutoDiscoveryManager.isCanonicalAuthHost(StarredForge.GITHUB, "https://github.com/search/repositories".toHttpUrl()))
        assertFalse(SourceAutoDiscoveryManager.isCanonicalAuthHost(StarredForge.GITLAB, "https://sub.gitlab.com/api/v4/projects".toHttpUrl()))
        assertFalse(SourceAutoDiscoveryManager.isCanonicalAuthHost(StarredForge.CODEBERG, "https://sub.codeberg.org/api/v1/repos/search".toHttpUrl()))
        assertFalse(SourceAutoDiscoveryManager.isCanonicalAuthHost(StarredForge.GITHUB, "https://api.github.com.evil.example/search".toHttpUrl()))
        assertFalse(SourceAutoDiscoveryManager.isCanonicalAuthHost(StarredForge.GITLAB, "https://evil.example.com/api/v4/projects".toHttpUrl()))
        assertFalse(SourceAutoDiscoveryManager.isCanonicalAuthHost(StarredForge.CODEBERG, "https://evil.example.com/api/v1/repos/search".toHttpUrl()))

        // Cross-forge host combinations must be rejected
        assertFalse(SourceAutoDiscoveryManager.isCanonicalAuthHost(StarredForge.GITHUB, "https://gitlab.com/api/v4/projects".toHttpUrl()))
        assertFalse(SourceAutoDiscoveryManager.isCanonicalAuthHost(StarredForge.GITHUB, "https://codeberg.org/api/v1/repos/search".toHttpUrl()))
        assertFalse(SourceAutoDiscoveryManager.isCanonicalAuthHost(StarredForge.GITLAB, "https://api.github.com/search/repositories".toHttpUrl()))
        assertFalse(SourceAutoDiscoveryManager.isCanonicalAuthHost(StarredForge.GITLAB, "https://codeberg.org/api/v1/repos/search".toHttpUrl()))
        assertFalse(SourceAutoDiscoveryManager.isCanonicalAuthHost(StarredForge.CODEBERG, "https://api.github.com/search/repositories".toHttpUrl()))
        assertFalse(SourceAutoDiscoveryManager.isCanonicalAuthHost(StarredForge.CODEBERG, "https://gitlab.com/api/v4/projects".toHttpUrl()))
    }

    @Test
    fun `searchForge attaches Bearer for GitHub and GitLab and token for Codeberg only on canonical HTTPS hosts`() = runBlocking {
        val canonicalHeaders = java.util.concurrent.ConcurrentHashMap<String, String>()
        val canonicalClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                canonicalHeaders[req.url.host] = req.header("Authorization") ?: "MISSING"
                val emptyBody = when (req.url.host) {
                    "gitlab.com" -> "[]"
                    "codeberg.org" -> """{"data":[]}"""
                    else -> """{"items":[]}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(emptyBody.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            githubToken.put("  ghp_canonical\r\n123  ")
            gitlabToken.put("glpat_canonical\t456€")
            codebergToken.put(" cb_canonical\n789 ")
        }
        val canonicalManager = SourceAutoDiscoveryManager(
            okHttpClient = canonicalClient,
            prefs = prefs
        )
        canonicalManager.discoverSources(packageName = "com.example.authcheck", appName = "AuthCheck")

        assertEquals("Bearer ghp_canonical123", canonicalHeaders["api.github.com"])
        assertEquals("Bearer glpat_canonical456", canonicalHeaders["gitlab.com"])
        assertEquals("token cb_canonical789", canonicalHeaders["codeberg.org"])

        // HTTP downgrades must never receive Authorization headers for any forge
        val downgradeHeaders = java.util.concurrent.ConcurrentHashMap<String, String>()
        val downgradeClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                downgradeHeaders["${req.url.scheme}://${req.url.host}"] = req.header("Authorization") ?: "NONE"
                val emptyBody = when (req.url.host) {
                    "gitlab.com" -> "[]"
                    "codeberg.org" -> """{"data":[]}"""
                    else -> """{"items":[]}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(emptyBody.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val downgradeManager = SourceAutoDiscoveryManager(
            okHttpClient = downgradeClient,
            prefs = prefs,
            githubBaseUrl = "http://api.github.com",
            gitlabBaseUrl = "http://gitlab.com",
            codebergBaseUrl = "http://codeberg.org"
        )
        downgradeManager.discoverSources(packageName = "com.example.downgrade", appName = "Downgrade")

        assertEquals("NONE", downgradeHeaders["http://api.github.com"])
        assertEquals("NONE", downgradeHeaders["http://gitlab.com"])
        assertEquals("NONE", downgradeHeaders["http://codeberg.org"])

        // Non-canonical HTTPS hosts for GitLab and Codeberg must never receive Authorization headers
        val nonCanonicalHeaders = java.util.concurrent.ConcurrentHashMap<String, String>()
        val nonCanonicalClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                nonCanonicalHeaders[req.url.host] = req.header("Authorization") ?: "NONE"
                val emptyBody = when {
                    req.url.encodedPath.startsWith("/api/v4") -> "[]"
                    req.url.encodedPath.startsWith("/api/v1") -> """{"data":[]}"""
                    else -> """{"items":[]}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(emptyBody.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val nonCanonicalManager = SourceAutoDiscoveryManager(
            okHttpClient = nonCanonicalClient,
            prefs = prefs,
            githubBaseUrl = "https://mirror.github.example",
            gitlabBaseUrl = "https://gitlab.selfhosted.example",
            codebergBaseUrl = "https://sub.codeberg.org"
        )
        nonCanonicalManager.discoverSources(packageName = "com.example.override", appName = "Override")

        assertEquals("NONE", nonCanonicalHeaders["mirror.github.example"])
        assertEquals("NONE", nonCanonicalHeaders["gitlab.selfhosted.example"])
        assertEquals("NONE", nonCanonicalHeaders["sub.codeberg.org"])
    }

    @Test
    fun `isInstallableApkName accepts valid APKs and rejects non-APK, unaligned, sources, and debug builds`() {
        // Valid installable APKs (including path prefixes, whitespace, and uppercase)
        assertTrue(SourceAutoDiscoveryManager.isInstallableApkName("app-release.apk"))
        assertTrue(SourceAutoDiscoveryManager.isInstallableApkName("com.example.app-v1.2.3-arm64.apk"))
        assertTrue(SourceAutoDiscoveryManager.isInstallableApkName("releases/v1.0/MyApp-Universal.APK"))
        assertTrue(SourceAutoDiscoveryManager.isInstallableApkName("  dist/APP_SIGNED.APK  "))

        // Non-APK filenames
        assertFalse(SourceAutoDiscoveryManager.isInstallableApkName(""))
        assertFalse(SourceAutoDiscoveryManager.isInstallableApkName("app-release.apk.sha256"))
        assertFalse(SourceAutoDiscoveryManager.isInstallableApkName("app-release.aab"))
        assertFalse(SourceAutoDiscoveryManager.isInstallableApkName("app-release.zip"))
        assertFalse(SourceAutoDiscoveryManager.isInstallableApkName("README.md"))

        // Excluded build variants
        assertFalse(SourceAutoDiscoveryManager.isInstallableApkName("app-release-unaligned.apk"))
        assertFalse(SourceAutoDiscoveryManager.isInstallableApkName("path/to/APP-UNALIGNED.APK"))
        assertFalse(SourceAutoDiscoveryManager.isInstallableApkName("app-sources.apk"))
        assertFalse(SourceAutoDiscoveryManager.isInstallableApkName("App-Sources.APK"))
        assertFalse(SourceAutoDiscoveryManager.isInstallableApkName("app-debug.apk"))
        assertFalse(SourceAutoDiscoveryManager.isInstallableApkName("dir/APP-DEBUG.APK"))
        assertFalse(SourceAutoDiscoveryManager.isInstallableApkName("app_debug.apk"))
        assertFalse(SourceAutoDiscoveryManager.isInstallableApkName("dir/app_DEBUG.apk"))
        assertFalse(SourceAutoDiscoveryManager.isInstallableApkName("app-debug-arm64.apk"))
        assertFalse(SourceAutoDiscoveryManager.isInstallableApkName("dir/app-DEBUG-universal.APK"))
    }

    @Test
    fun `classifySearchEvidenceTier classifies package ID mentions, Android hints, name similarity, and fallback`() {
        val manager = SourceAutoDiscoveryManager(
            okHttpClient = OkHttpClient(),
            prefs = Prefs(InMemoryPrefsBackend())
        )
        val baseItem = StarredRepoItem(
            forge = StarredForge.GITHUB,
            fullSlug = "exampleorg/unrelated",
            name = "unrelated",
            description = "Plain utility",
            language = "Rust",
            topics = emptyList()
        )

        // Package ID in description (case-insensitive) -> REPO_METADATA
        assertEquals(
            DiscoveryEvidenceTier.REPO_METADATA,
            manager.classifySearchEvidenceTier(
                item = baseItem.copy(description = "Official repo for COM.EXAMPLE.MYAPP"),
                packageName = "com.example.myapp",
                appName = "MyApp"
            )
        )

        // Package ID in topics (case-insensitive) -> REPO_METADATA
        assertEquals(
            DiscoveryEvidenceTier.REPO_METADATA,
            manager.classifySearchEvidenceTier(
                item = baseItem.copy(topics = listOf("utility", "Com.Example.MyApp")),
                packageName = "com.example.myapp",
                appName = "MyApp"
            )
        )

        // Package ID as repo name (case-insensitive) -> REPO_METADATA
        assertEquals(
            DiscoveryEvidenceTier.REPO_METADATA,
            manager.classifySearchEvidenceTier(
                item = baseItem.copy(name = "COM.EXAMPLE.MYAPP"),
                packageName = "com.example.myapp",
                appName = "MyApp"
            )
        )

        // Android hint via language / topic / description -> REPO_METADATA
        assertEquals(
            DiscoveryEvidenceTier.REPO_METADATA,
            manager.classifySearchEvidenceTier(
                item = baseItem.copy(language = "Kotlin"),
                packageName = "com.example.myapp",
                appName = "MyApp"
            )
        )
        assertEquals(
            DiscoveryEvidenceTier.REPO_METADATA,
            manager.classifySearchEvidenceTier(
                item = baseItem.copy(topics = listOf("android")),
                packageName = "com.example.myapp",
                appName = "MyApp"
            )
        )

        // Name similarity match (appName or pkgTail >= 4) without package ID or Android hint -> NAME_SIMILARITY_SUGGESTION_ONLY
        assertEquals(
            DiscoveryEvidenceTier.NAME_SIMILARITY_SUGGESTION_ONLY,
            manager.classifySearchEvidenceTier(
                item = baseItem.copy(name = "My-App"),
                packageName = "com.example.other",
                appName = "MyApp"
            )
        )
        assertEquals(
            DiscoveryEvidenceTier.NAME_SIMILARITY_SUGGESTION_ONLY,
            manager.classifySearchEvidenceTier(
                item = baseItem.copy(name = "myapp"),
                packageName = "com.example.myapp",
                appName = "Different Title"
            )
        )

        // Fallback when nothing matches -> NAME_SIMILARITY_SUGGESTION_ONLY
        assertEquals(
            DiscoveryEvidenceTier.NAME_SIMILARITY_SUGGESTION_ONLY,
            manager.classifySearchEvidenceTier(
                item = baseItem,
                packageName = "com.example.app",
                appName = "Different Title"
            )
        )
    }

    @Test
    fun `applyReleaseProbeOutcome promotes exact package match and release APK evidence without downgrading higher tiers`() {
        val manager = SourceAutoDiscoveryManager(
            okHttpClient = OkHttpClient(),
            prefs = Prefs(InMemoryPrefsBackend())
        )
        val baseCandidate = AutoDetectCandidate(
            forge = StarredForge.CODEBERG,
            binding = RepoBinding(type = "codeberg", repo = "exampleorg/cbapp"),
            starsCount = 42,
            isFork = false,
            isArchived = false,
            hasApkRelease = false,
            latestReleaseTag = null,
            evidenceTier = DiscoveryEvidenceTier.REPO_METADATA,
            isFDroidMatch = false
        )

        val exactPromoted = manager.applyReleaseProbeOutcome(
            candidate = baseCandidate,
            packageName = "org.example.cbapp",
            tag = "v2.0.0",
            apkFilenames = listOf("org.example.cbapp-v2.0.0.apk")
        )
        assertTrue(exactPromoted.hasApkRelease)
        assertEquals("v2.0.0", exactPromoted.latestReleaseTag)
        assertEquals(DiscoveryEvidenceTier.EXACT_PACKAGE_ID, exactPromoted.evidenceTier)

        val releaseApkPromoted = manager.applyReleaseProbeOutcome(
            candidate = baseCandidate,
            packageName = "org.example.cbapp",
            tag = "v1.5.0",
            apkFilenames = listOf("cbapp-universal-release.apk")
        )
        assertTrue(releaseApkPromoted.hasApkRelease)
        assertEquals("v1.5.0", releaseApkPromoted.latestReleaseTag)
        assertEquals(DiscoveryEvidenceTier.RELEASE_APK_EVIDENCE, releaseApkPromoted.evidenceTier)

        // Already at MANIFEST_APP_ID (higher than RELEASE_APK_EVIDENCE) must not downgrade
        val highTierCandidate = baseCandidate.copy(
            evidenceTier = DiscoveryEvidenceTier.MANIFEST_APP_ID,
            latestReleaseTag = "v1.0.0"
        )
        val preserved = manager.applyReleaseProbeOutcome(
            candidate = highTierCandidate,
            packageName = "org.example.cbapp",
            tag = null,
            apkFilenames = listOf("cbapp-universal-release.apk")
        )
        assertTrue(preserved.hasApkRelease)
        assertEquals("v1.0.0", preserved.latestReleaseTag)
        assertEquals(DiscoveryEvidenceTier.MANIFEST_APP_ID, preserved.evidenceTier)

        // Empty APK list preserves tier and hasApkRelease=false
        val noApk = manager.applyReleaseProbeOutcome(
            candidate = baseCandidate,
            packageName = "org.example.cbapp",
            tag = "v1.1.0",
            apkFilenames = emptyList()
        )
        assertFalse(noApk.hasApkRelease)
        assertEquals("v1.1.0", noApk.latestReleaseTag)
        assertEquals(DiscoveryEvidenceTier.REPO_METADATA, noApk.evidenceTier)
    }

    @Test
    fun `Codeberg Stage 2 release probe promotes EXACT_PACKAGE_ID and RELEASE_APK_EVIDENCE and filters debug or unaligned APKs`() = runBlocking {
        val tempDir = Files.createTempDirectory("autodetect_codeberg_probe").toFile()
        try {
            val client = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    val req = chain.request()
                    val body = when {
                        req.url.host == "codeberg.org" && req.url.encodedPath == "/api/v1/repos/cborg/exact-app/releases" -> """
                            [
                              {
                                "tag_name": "v2.3.0",
                                "name": "v2.3.0",
                                "draft": false,
                                "prerelease": false,
                                "assets": [
                                  {
                                    "name": "org.example.cbapp-v2.3.0-arm64.apk",
                                    "browser_download_url": "https://codeberg.org/cborg/exact-app/releases/download/v2.3.0/org.example.cbapp-v2.3.0-arm64.apk",
                                    "size": 1024
                                  }
                                ]
                              }
                            ]
                        """.trimIndent()
                        req.url.host == "codeberg.org" && req.url.encodedPath == "/api/v1/repos/cborg/generic-apk/releases" -> """
                            [
                              {
                                "tag_name": "v1.4.0",
                                "name": "v1.4.0",
                                "draft": false,
                                "prerelease": false,
                                "assets": [
                                  {
                                    "name": "mytool-universal-release.apk",
                                    "browser_download_url": "https://codeberg.org/cborg/generic-apk/releases/download/v1.4.0/mytool-universal-release.apk",
                                    "size": 2048
                                  }
                                ]
                              }
                            ]
                        """.trimIndent()
                        req.url.host == "codeberg.org" && req.url.encodedPath == "/api/v1/repos/cborg/debug-only/releases" -> """
                            [
                              {
                                "tag_name": "v0.9.0",
                                "name": "v0.9.0",
                                "draft": false,
                                "prerelease": false,
                                "assets": [
                                  {
                                    "name": "org.example.cbapp-debug.apk",
                                    "browser_download_url": "https://codeberg.org/cborg/debug-only/releases/download/v0.9.0/org.example.cbapp-debug.apk",
                                    "size": 512
                                  },
                                  {
                                    "name": "org.example.cbapp-unaligned.apk",
                                    "browser_download_url": "https://codeberg.org/cborg/debug-only/releases/download/v0.9.0/org.example.cbapp-unaligned.apk",
                                    "size": 512
                                  },
                                  {
                                    "name": "org.example.cbapp_debug.apk",
                                    "browser_download_url": "https://codeberg.org/cborg/debug-only/releases/download/v0.9.0/org.example.cbapp_debug.apk",
                                    "size": 512
                                  },
                                  {
                                    "name": "org.example.cbapp-debug-arm64.apk",
                                    "browser_download_url": "https://codeberg.org/cborg/debug-only/releases/download/v0.9.0/org.example.cbapp-debug-arm64.apk",
                                    "size": 512
                                  },
                                  {
                                    "name": "org.example.cbapp-sources.apk",
                                    "browser_download_url": "https://codeberg.org/cborg/debug-only/releases/download/v0.9.0/org.example.cbapp-sources.apk",
                                    "size": 512
                                  }
                                ]
                              }
                            ]
                        """.trimIndent()
                        else -> error("Unexpected request: ${req.url}")
                    }
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                })
                .build()

            val prefs = Prefs(InMemoryPrefsBackend())
            val gson = Gson()
            val repoMappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
            val codebergRepo = CodebergRepository(null, client, gson, prefs, repoMappingManager, tempDir)
            val manager = SourceAutoDiscoveryManager(
                okHttpClient = client,
                prefs = prefs,
                codebergRepository = codebergRepo
            )

            fun candidate(repo: String) = AutoDetectCandidate(
                forge = StarredForge.CODEBERG,
                binding = RepoBinding(type = "codeberg", repo = repo),
                starsCount = 25,
                isFork = false,
                isArchived = false,
                hasApkRelease = false,
                latestReleaseTag = null,
                evidenceTier = DiscoveryEvidenceTier.REPO_METADATA,
                isFDroidMatch = false
            )

            val exactResult = manager.probeCandidateReleaseApk(candidate("cborg/exact-app"), "org.example.cbapp")
            assertTrue(exactResult.hasApkRelease)
            assertEquals("v2.3.0", exactResult.latestReleaseTag)
            assertEquals(DiscoveryEvidenceTier.EXACT_PACKAGE_ID, exactResult.evidenceTier)
            assertTrue(SourceAutoDiscoveryManager.isSafeOneTapSave(exactResult))

            val releaseEvidenceResult = manager.probeCandidateReleaseApk(candidate("cborg/generic-apk"), "org.example.cbapp")
            assertTrue(releaseEvidenceResult.hasApkRelease)
            assertEquals("v1.4.0", releaseEvidenceResult.latestReleaseTag)
            assertEquals(DiscoveryEvidenceTier.RELEASE_APK_EVIDENCE, releaseEvidenceResult.evidenceTier)
            assertFalse(SourceAutoDiscoveryManager.isSafeOneTapSave(releaseEvidenceResult))

            val debugOnlyResult = manager.probeCandidateReleaseApk(candidate("cborg/debug-only"), "org.example.cbapp")
            assertFalse(debugOnlyResult.hasApkRelease)
            assertEquals("v0.9.0", debugOnlyResult.latestReleaseTag)
            assertEquals(DiscoveryEvidenceTier.REPO_METADATA, debugOnlyResult.evidenceTier)
            assertFalse(SourceAutoDiscoveryManager.isSafeOneTapSave(debugOnlyResult))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `probeCandidateReleaseApk rethrows CancellationException and falls back to unchanged candidate on other Throwables`() = runBlocking {
        val tempDir = Files.createTempDirectory("autodetect_probe_cancel").toFile()
        try {
            val prefs = Prefs(InMemoryPrefsBackend())
            val gson = Gson()
            val repoMappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)

            val candidate = AutoDetectCandidate(
                forge = StarredForge.CODEBERG,
                binding = RepoBinding(type = "codeberg", repo = "cborg/cancel-test"),
                starsCount = 15,
                isFork = false,
                isArchived = false,
                hasApkRelease = false,
                latestReleaseTag = null,
                evidenceTier = DiscoveryEvidenceTier.REPO_METADATA,
                isFDroidMatch = false
            )

            // 1. CancellationException must be rethrown, never swallowed
            val cancellingClient = OkHttpClient.Builder()
                .addInterceptor(Interceptor {
                    throw CancellationException("probe cancelled")
                })
                .build()
            val cancellingRepo = CodebergRepository(null, cancellingClient, gson, prefs, repoMappingManager, tempDir)
            val cancellingManager = SourceAutoDiscoveryManager(
                okHttpClient = cancellingClient,
                prefs = prefs,
                codebergRepository = cancellingRepo
            )

            var caughtCancellation: CancellationException? = null
            try {
                cancellingManager.probeCandidateReleaseApk(candidate, "org.example.cbapp")
            } catch (ce: CancellationException) {
                caughtCancellation = ce
            }
            assertNotNull("probeCandidateReleaseApk must rethrow CancellationException", caughtCancellation)

            // 2. Non-cancellation Throwables must safely return the unchanged candidate
            val failingClient = OkHttpClient.Builder()
                .addInterceptor(Interceptor {
                    throw IllegalStateException("unexpected runtime failure")
                })
                .build()
            val failingRepo = CodebergRepository(null, failingClient, gson, prefs, repoMappingManager, tempDir)
            val failingManager = SourceAutoDiscoveryManager(
                okHttpClient = failingClient,
                prefs = prefs,
                codebergRepository = failingRepo
            )

            val fallbackResult = failingManager.probeCandidateReleaseApk(candidate, "org.example.cbapp")
            assertEquals(candidate, fallbackResult)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `matchesPackageNameInApkFilename accepts suffix-named packages and rejects prefix collisions`() {
        // Suffix-named package IDs (e.g. ending in .release) must match exact and suffix-delimited APKs
        assertTrue(
            SourceAutoDiscoveryManager.matchesPackageNameInApkFilename(
                "de.mm20.launcher2.release-1.35.0.apk",
                "de.mm20.launcher2.release"
            )
        )
        assertTrue(
            SourceAutoDiscoveryManager.matchesPackageNameInApkFilename(
                "de.mm20.launcher2.release.apk",
                "de.mm20.launcher2.release"
            )
        )
        assertTrue(
            SourceAutoDiscoveryManager.matchesPackageNameInApkFilename(
                "de.mm20.launcher2.release_arm64.apk",
                "de.mm20.launcher2.release"
            )
        )
        assertTrue(
            SourceAutoDiscoveryManager.matchesPackageNameInApkFilename(
                "app.mihon-0.16.5.apk",
                "app.mihon"
            )
        )
        assertTrue(
            SourceAutoDiscoveryManager.matchesPackageNameInApkFilename(
                "app.revanced.manager.flutter-1.25.0.apk",
                "app.revanced.manager.flutter"
            )
        )

        // Prefix collisions against suffix-named and app-prefix packages must still be rejected
        assertFalse(
            SourceAutoDiscoveryManager.matchesPackageNameInApkFilename(
                "de.mm20.launcher2.release.nightly-1.0.apk",
                "de.mm20.launcher2.release"
            )
        )
        assertFalse(
            SourceAutoDiscoveryManager.matchesPackageNameInApkFilename(
                "de.mm20.launcher2.release_beta.apk",
                "de.mm20.launcher2.release"
            )
        )
        assertFalse(
            SourceAutoDiscoveryManager.matchesPackageNameInApkFilename(
                "app.revanced.manager.nightly-1.0.apk",
                "app.revanced.manager"
            )
        )
        assertFalse(
            SourceAutoDiscoveryManager.matchesPackageNameInApkFilename(
                "com.termux.api_v0.50.1.apk",
                "com.termux"
            )
        )
    }

    @Test
    fun `Stage 2 release probe promotes suffix-named package to EXACT_PACKAGE_ID and safe one-tap save`() = runBlocking {
        val tempDir = Files.createTempDirectory("autodetect_suffix_probe").toFile()
        try {
            val client = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    val req = chain.request()
                    when {
                        req.url.host == "gitlab.com" && req.url.encodedPath == "/api/v4/projects" -> {
                            val json = """
                                [
                                  {
                                    "path_with_namespace": "mm20/kvaesitso",
                                    "name": "Kvaesitso",
                                    "description": "A search-focused Android launcher",
                                    "web_url": "https://gitlab.com/mm20/kvaesitso",
                                    "star_count": 1500,
                                    "archived": false,
                                    "forked_from_project": null,
                                    "topics": ["android"]
                                  }
                                ]
                            """.trimIndent()
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(json.toResponseBody("application/json".toMediaType()))
                                .build()
                        }
                        req.url.host == "gitlab.com" && req.url.encodedPath.contains("kvaesitso") && req.url.encodedPath.endsWith("/releases") -> {
                            val relJson = """
                                {
                                  "tag_name": "v1.35.0",
                                  "name": "v1.35.0",
                                  "assets": {
                                    "links": [
                                      {
                                        "name": "de.mm20.launcher2.release-1.35.0.apk",
                                        "url": "https://gitlab.com/mm20/kvaesitso/-/releases/v1.35.0/downloads/de.mm20.launcher2.release-1.35.0.apk"
                                      }
                                    ]
                                  }
                                }
                            """.trimIndent()
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(relJson.toResponseBody("application/json".toMediaType()))
                                .build()
                        }
                        req.url.host == "api.github.com" -> Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("""{"items":[]}""".toResponseBody("application/json".toMediaType()))
                            .build()
                        req.url.host == "codeberg.org" -> Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("""{"data":[]}""".toResponseBody("application/json".toMediaType()))
                            .build()
                        else -> error("Unexpected request: ${req.url}")
                    }
                })
                .build()

            val prefs = Prefs(InMemoryPrefsBackend())
            val gson = Gson()
            val repoMappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
            val gitLabRepo = GitLabRepository(null, client, gson, prefs, repoMappingManager, tempDir)
            val manager = SourceAutoDiscoveryManager(
                okHttpClient = client,
                prefs = prefs,
                gitLabRepository = gitLabRepo
            )

            val result = manager.discoverSources("de.mm20.launcher2.release", "Kvaesitso")
            assertTrue(result.warnings.isEmpty())

            val candidate = result.candidates.first { it.binding.repo == "mm20/kvaesitso" }
            assertTrue(candidate.hasApkRelease)
            assertEquals(DiscoveryEvidenceTier.EXACT_PACKAGE_ID, candidate.evidenceTier)
            assertTrue(SourceAutoDiscoveryManager.isSafeOneTapSave(candidate))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
