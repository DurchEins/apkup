package com.apkup

import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.snack.SnackVisualType
import com.apkup.data.snack.TextSnack
import com.apkup.data.starred.AutoDetectCandidate
import com.apkup.data.starred.AutoDetectForgeWarningKind
import com.apkup.data.starred.DiscoveryEvidenceTier
import com.apkup.data.starred.SourceAutoDiscoveryManager
import com.apkup.data.starred.StarredForge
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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
                        req.url.host == "gitlab.com" && req.url.encodedPath.endsWith("/releases/permalink/latest") -> {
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
}
