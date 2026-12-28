package com.apkup

import com.apkup.data.fdroid.FDroidRepoConfig
import com.apkup.data.repomapping.ReleaseAssetFilter
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.starred.ApkManifestRangeReader
import com.apkup.data.starred.StarredForge
import com.apkup.data.starred.StarredImportCandidate
import com.apkup.data.starred.StarredMatchKind
import com.apkup.data.starred.StarredRepoItem
import com.apkup.data.starred.StarredReposManager
import com.apkup.data.ui.CodebergSource
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.GitLabSource
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.ui.screen.detectSuggestedProjectRepos
import com.apkup.util.AppWatcherImporter
import com.apkup.util.SourceHealthTracker
import com.apkup.viewmodel.SettingsViewModel
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class StarredReposImportTest {

    @Before
    fun setUp() {
        SourceHealthTracker.clear()
    }

    @After
    fun tearDown() {
        SourceHealthTracker.clear()
    }

    @Test
    fun `isValidUsername rejects path traversal and invalid characters`() {
        assertTrue(StarredReposManager.isValidUsername("DurchEins"))
        assertTrue(StarredReposManager.isValidUsername("user_name-01.dev"))
        assertFalse(StarredReposManager.isValidUsername(""))
        assertFalse(StarredReposManager.isValidUsername(".."))
        assertFalse(StarredReposManager.isValidUsername("../admin"))
        assertFalse(StarredReposManager.isValidUsername("user/repo"))
        assertFalse(StarredReposManager.isValidUsername("user?page=2"))
    }

    @Test
    fun `fetchStarredRepos supports GitHub PAT, records rate limits and matches installed plus watchlist`() = runBlocking {
        var capturedAuth: String? = null
        var capturedPath: String? = null

        val ghJson = """
            [
              {
                "full_name": "TeamNewPipe/NewPipe",
                "name": "NewPipe",
                "description": "Streaming app for Android",
                "html_url": "https://github.com/TeamNewPipe/NewPipe",
                "language": "Java",
                "topics": ["android", "apk"],
                "stargazers_count": 33000,
                "archived": false
              },
              {
                "full_name": "Revanced/revanced-manager",
                "name": "revanced-manager",
                "description": "Manage ReVanced patches on Android",
                "html_url": "https://github.com/Revanced/revanced-manager",
                "language": "Dart",
                "topics": ["revanced"],
                "stargazers_count": 15000,
                "archived": false
              },
              {
                "full_name": "random/linux-dotfiles",
                "name": "linux-dotfiles",
                "description": "Shell configs",
                "html_url": "https://github.com/random/linux-dotfiles",
                "language": "Shell",
                "topics": ["zsh"],
                "stargazers_count": 500,
                "archived": false
              }
            ]
        """.trimIndent()

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                capturedAuth = req.header("Authorization")
                capturedPath = req.url.encodedPath
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("x-ratelimit-remaining", "4990")
                    .header("x-ratelimit-limit", "5000")
                    .body(ghJson.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val result = StarredReposManager.fetchStarredReposForTest(
            okHttpClient = client,
            forge = StarredForge.GITHUB,
            username = "",
            rawToken = "sample-auth-value-1",
            knownBindings = mapOf(
                "org.schabi.newpipe" to RepoBinding("github", "TeamNewPipe/NewPipe"),
                "app.revanced.manager.flutter" to RepoBinding("github", "Revanced/revanced-manager")
            ),
            installedAppsByPkg = mapOf("org.schabi.newpipe" to "NewPipe"),
            baseApiUrlOverride = "http://localhost:8080"
        )

        assertNull(result.errorMessage)
        assertEquals("Bearer sample-auth-value-1", capturedAuth)
        assertEquals("/user/starred", capturedPath)
        assertEquals(3, result.totalFetched)
        assertEquals(StarredMatchKind.MATCHED_INSTALLED, result.candidates[0].matchKind)
        assertEquals("org.schabi.newpipe", result.candidates[0].matchedPackageName)
        assertEquals(StarredMatchKind.MATCHED_WATCHLIST, result.candidates[1].matchKind)
        assertEquals("app.revanced.manager.flutter", result.candidates[1].matchedPackageName)
        assertEquals(StarredMatchKind.UNMAPPED_OTHER, result.candidates[2].matchKind)

        val ghHealth = SourceHealthTracker.entriesFlow.value[GitHubSource.name]
        assertEquals(4990, ghHealth?.rateLimitRemaining)
    }

    @Test
    fun `fetchStarredRepos supports GitLab subgroups and Codeberg token scheme plus HTTP 401`() = runBlocking {
        val capturedHeaders = mutableListOf<String?>()
        val capturedPaths = mutableListOf<String>()

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                capturedHeaders.add(req.header("Authorization"))
                capturedPaths.add(path)
                val (code, body) = when {
                    path.contains("/api/v4/users/alice/starred_projects") -> 200 to """
                        [
                          {
                            "path_with_namespace": "fdroid/fdroidclient/app",
                            "name": "F-Droid",
                            "description": "Android FOSS client",
                            "web_url": "https://gitlab.com/fdroid/fdroidclient/app",
                            "tag_list": ["android"],
                            "star_count": 2000,
                            "archived": false
                          }
                        ]
                    """.trimIndent()
                    path.contains("/api/v1/user/starred") -> 401 to "{}"
                    else -> 404 to "{}"
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("Resp")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val glRes = StarredReposManager.fetchStarredReposForTest(
            okHttpClient = client,
            forge = StarredForge.GITLAB,
            username = "alice",
            rawToken = "",
            baseApiUrlOverride = "http://localhost:8080"
        )
        assertNull(glRes.errorMessage)
        assertEquals(1, glRes.candidates.size)
        assertEquals("fdroid/fdroidclient/app", glRes.candidates.first().item.fullSlug)
        assertEquals(StarredMatchKind.UNMAPPED_ANDROID_HINT, glRes.candidates.first().matchKind)

        val cbRes = StarredReposManager.fetchStarredReposForTest(
            okHttpClient = client,
            forge = StarredForge.CODEBERG,
            username = "",
            rawToken = "sample-auth-value-2",
            baseApiUrlOverride = "http://localhost:8080"
        )
        assertEquals(401, cbRes.httpErrorCode)
        assertEquals("token sample-auth-value-2", capturedHeaders[1])
    }

    @Test
    fun `SettingsViewModel applyStarredReposImport links installed apps, populates watchlist and enables forges`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        prefs.useGitHub.put(false)
        prefs.useCodeberg.put(false)
        val vm = SettingsViewModel(prefs = prefs)

        val installedTarget = StarredImportCandidate(
            item = StarredRepoItem(StarredForge.GITHUB, "owner/app", "App"),
            binding = RepoBinding(type = "github", repo = "owner/app"),
            matchedPackageName = "com.example.installed",
            matchedAppName = "Installed App",
            matchKind = StarredMatchKind.MATCHED_INSTALLED
        )
        val watchTarget = StarredImportCandidate(
            item = StarredRepoItem(StarredForge.CODEBERG, "org/watch", "Watched App"),
            binding = RepoBinding(type = "codeberg", repo = "org/watch"),
            matchKind = StarredMatchKind.UNMAPPED_ANDROID_HINT
        )
        val invalidTarget = StarredImportCandidate(
            item = StarredRepoItem(StarredForge.GITLAB, "bad/pkg", "Bad"),
            binding = RepoBinding(type = "gitlab", repo = "bad/pkg")
        )

        val (linked, watched) = vm.applyStarredReposImport(
            selectedTargets = listOf(
                "com.example.installed" to installedTarget,
                "com.example.watched" to watchTarget,
                "com.example.watched" to watchTarget,
                "not a valid pkg" to invalidTarget
            ),
            installedPackages = setOf("com.example.installed")
        )

        assertEquals(1, linked)
        assertEquals(1, watched)
        val savedBindings = prefs.readCustomRepoBindingsSafe()
        assertNotNull(savedBindings["com.example.installed"])
        assertNotNull(savedBindings["com.example.watched"])
        assertNull(savedBindings["not a valid pkg"])
        assertTrue(prefs.useGitHub.get())
        assertTrue(prefs.useCodeberg.get())
        assertEquals(listOf("com.example.watched"), prefs.readWatchedAppsSafe().map { it.packageName })
    }

    @Test
    fun `multi-package match uses installed flavor assetFilter and rejects untrusted override host`() = runBlocking {
        val candidates = StarredReposManager.matchStarredRepos(
            repos = listOf(
                StarredRepoItem(StarredForge.GITHUB, "TeamNewPipe/NewPipe", "NewPipe")
            ),
            knownBindings = linkedMapOf(
                "org.schabi.newpipe.uninstalled" to RepoBinding("github", "TeamNewPipe/NewPipe", assetFilter = "fdroid"),
                "org.schabi.newpipe" to RepoBinding("github", "TeamNewPipe/NewPipe", assetFilter = "universal")
            ),
            customBindings = emptyMap<String, RepoBinding>(),
            installedAppsByPkg = mapOf("org.schabi.newpipe" to "NewPipe")
        )
        assertEquals(1, candidates.size)
        assertEquals("org.schabi.newpipe", candidates.first().matchedPackageName)
        assertEquals("universal", candidates.first().binding.assetFilter)

        val rejected = StarredReposManager.fetchStarredReposForTest(
            okHttpClient = OkHttpClient(),
            forge = StarredForge.GITHUB,
            username = "DurchEins",
            rawToken = "sample-auth-value-3",
            baseApiUrlOverride = "http://127.0.0.1.evil.example"
        )
        assertEquals("Untrusted API host.", rejected.errorMessage)
    }

    @Test
    fun `extractPackageId and probeApkRelease detect APK releases and Gradle applicationId`() = runBlocking {
        val gradleKts = """
            android {
                namespace = "com.swordfish.lemuroid.app"
                defaultConfig {
                    applicationId = "com.swordfish.lemuroid"
                }
            }
        """.trimIndent()
        assertEquals("com.swordfish.lemuroid", StarredReposManager.extractPackageIdFromSourceText(gradleKts))
        assertEquals(
            "com.swordfish.lemuroid",
            StarredReposManager.extractPackageIdFromApkFilename("com.swordfish.lemuroid-1.16.0-arm64.apk")
        )

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                val (code, body) = when {
                    path == "/repos/Swordfish90/Lemuroid/releases/latest" -> 200 to """
                        {"tag_name":"1.16.0","assets":[{"name":"lemuroid-1.16.0-universal.apk"}]}
                    """.trimIndent()
                    path == "/repos/Swordfish90/Lemuroid/contents/app/build.gradle.kts" -> 200 to gradleKts
                    path == "/repos/awesome-android-root/awesome-android-root/releases/latest" -> 404 to "{}"
                    path == "/repos/awesome-android-root/awesome-android-root/releases" -> 200 to "[]"
                    else -> 404 to "{}"
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val lemuroidProbe = StarredReposManager.probeApkReleaseAndPackageIdForTest(
            okHttpClient = client,
            forge = StarredForge.GITHUB,
            fullSlug = "Swordfish90/Lemuroid",
            detectPackageId = true,
            baseApiUrlOverride = "http://localhost:8080"
        )
        assertTrue(lemuroidProbe.hasApkRelease)
        assertEquals("1.16.0", lemuroidProbe.latestTag)
        assertEquals("com.swordfish.lemuroid", lemuroidProbe.detectedPackageId)

        val linkListProbe = StarredReposManager.probeApkReleaseAndPackageIdForTest(
            okHttpClient = client,
            forge = StarredForge.GITHUB,
            fullSlug = "awesome-android-root/awesome-android-root",
            detectPackageId = true,
            baseApiUrlOverride = "http://localhost:8080"
        )
        assertFalse(linkListProbe.hasApkRelease)
        assertNull(linkListProbe.detectedPackageId)
    }

    @Test
    fun `three-stage auto-detect resolves Lemuroid via F-Droid cache, settings gradle modules, and HTTP range APK manifest`() = runBlocking {
        // Stage 1: Offline F-Droid index-v2.json cache lookup
        val cacheDir = Files.createTempDirectory("fdroid_cache_test").toFile()
        try {
            val izzyDir = File(cacheDir, "izzyondroid").apply { mkdirs() }
            File(izzyDir, "index-v2.json").writeText(
                """
                {
                  "packages": {
                    "com.swordfish.lemuroid": {
                      "metadata": {
                        "sourceCode": "https://github.com/Swordfish90/Lemuroid"
                      }
                    }
                  }
                }
                """.trimIndent()
            )
            assertEquals(
                "com.swordfish.lemuroid",
                StarredReposManager.lookupPackageIdInFDroidCache(
                    forge = StarredForge.GITHUB,
                    fullSlug = "Swordfish90/Lemuroid",
                    fdroidCacheDir = cacheDir
                )
            )
        } finally {
            cacheDir.deleteRecursively()
        }

        // Stage 2: Dynamic settings.gradle.kts module discovery (e.g. lemuroid-app instead of app)
        val settingsKts = """
            include(":retrograde-util", ":lemuroid-app")
        """.trimIndent()
        val modules = StarredReposManager.extractGradleModulePaths(settingsKts)
        assertEquals("lemuroid-app", modules.first())

        val lemuroidGradle = """
            android {
                defaultConfig {
                    applicationId = "com.swordfish.lemuroid"
                }
            }
        """.trimIndent()
        val stage2Client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val (code, body) = when (req.url.encodedPath) {
                    "/repos/Swordfish90/Lemuroid/releases/latest" -> 200 to """{"tag_name":"1.16.0","assets":[{"name":"lemuroid-1.16.0.apk"}]}"""
                    "/repos/Swordfish90/Lemuroid/contents/settings.gradle.kts" -> 200 to settingsKts
                    "/repos/Swordfish90/Lemuroid/contents/lemuroid-app/build.gradle.kts" -> 200 to lemuroidGradle
                    else -> 404 to "{}"
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()
        val stage2Result = StarredReposManager.probeApkReleaseAndPackageIdForTest(
            okHttpClient = stage2Client,
            forge = StarredForge.GITHUB,
            fullSlug = "Swordfish90/Lemuroid",
            detectPackageId = true,
            baseApiUrlOverride = "http://localhost:8080"
        )
        assertTrue(stage2Result.hasApkRelease)
        assertEquals("com.swordfish.lemuroid", stage2Result.detectedPackageId)

        // Stage 3: Bounded zero-token HTTP-Range ZIP + binary AXML AndroidManifest.xml extraction
        val axmlBytes = buildMinimalBinaryManifest("com.swordfish.lemuroid")
        val apkZipBytes = ByteArrayOutputStream().also { baos ->
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("classes.dex"))
                zos.write(ByteArray(70_000) { 0x42 })
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write(axmlBytes)
                zos.closeEntry()
            }
        }.toByteArray()

        var sawAuthOnApkDownload = false
        val rangeClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                if (path == "/dl/lemuroid.apk") {
                    if (!req.header("Authorization").isNullOrBlank()) {
                        sawAuthOnApkDownload = true
                    }
                    val range = req.header("Range").orEmpty()
                    val (start, end) = parseTestByteRange(range, apkZipBytes.size)
                    val slice = apkZipBytes.copyOfRange(start, end + 1)
                    return@Interceptor Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(206)
                        .message("Partial Content")
                        .header("Content-Range", "bytes $start-$end/${apkZipBytes.size}")
                        .body(slice.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                        .build()
                }
                val (code, body) = when (path) {
                    "/repos/NoGradle/BinaryOnly/releases/latest" -> 200 to """
                        {"tag_name":"2.0","assets":[{"name":"app-release.apk","browser_download_url":"http://localhost:8080/dl/lemuroid.apk"}]}
                    """.trimIndent()
                    else -> 404 to "{}"
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        assertEquals(
            "com.swordfish.lemuroid",
            ApkManifestRangeReader.readPackageIdFromRemoteApk(
                okHttpClient = rangeClient,
                apkUrl = "http://localhost:8080/dl/lemuroid.apk",
                allowLoopbackForTest = true
            )
        )
        val stage3Result = StarredReposManager.probeApkReleaseAndPackageIdForTest(
            okHttpClient = rangeClient,
            forge = StarredForge.GITHUB,
            fullSlug = "NoGradle/BinaryOnly",
            rawToken = "sample-auth-value-4",
            detectPackageId = true,
            baseApiUrlOverride = "http://localhost:8080"
        )
        assertTrue(stage3Result.hasApkRelease)
        assertEquals("com.swordfish.lemuroid", stage3Result.detectedPackageId)
        assertFalse(sawAuthOnApkDownload)
    }

    private fun parseTestByteRange(rangeHeader: String, totalSize: Int): Pair<Int, Int> {
        val raw = rangeHeader.removePrefix("bytes=").trim()
        return if (raw.startsWith("-")) {
            val tailLen = raw.removePrefix("-").toInt()
            val start = (totalSize - tailLen).coerceAtLeast(0)
            start to (totalSize - 1)
        } else {
            val parts = raw.split("-")
            val start = parts[0].toInt().coerceIn(0, totalSize - 1)
            val end = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(start, totalSize - 1) ?: (totalSize - 1)
            start to end
        }
    }

    private fun buildMinimalBinaryManifest(packageName: String): ByteArray {
        val s0 = encodeUtf8PoolEntry("manifest")
        val s1 = encodeUtf8PoolEntry("package")
        val s2 = encodeUtf8PoolEntry(packageName)
        val rawPoolData = s0 + s1 + s2
        val pad = (4 - (rawPoolData.size % 4)) % 4
        val poolData = rawPoolData + ByteArray(pad)
        val poolChunkSize = 28 + 3 * 4 + poolData.size
        val elemChunkSize = 16 + 20 + 20
        val totalSize = 8 + poolChunkSize + elemChunkSize

        val buf = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
        // RES_XML_TYPE
        buf.putShort(0x0003.toShort())
        buf.putShort(8.toShort())
        buf.putInt(totalSize)
        // RES_STRING_POOL_TYPE (UTF-8)
        buf.putShort(0x0001.toShort())
        buf.putShort(28.toShort())
        buf.putInt(poolChunkSize)
        buf.putInt(3)
        buf.putInt(0)
        buf.putInt(0x0100)
        buf.putInt(28 + 12)
        buf.putInt(0)
        buf.putInt(0)
        buf.putInt(s0.size)
        buf.putInt(s0.size + s1.size)
        buf.put(poolData)
        // RES_XML_START_ELEMENT_TYPE (`manifest` with `package`)
        buf.putShort(0x0102.toShort())
        buf.putShort(16.toShort())
        buf.putInt(elemChunkSize)
        buf.putInt(1)
        buf.putInt(-1)
        buf.putInt(-1) // ns
        buf.putInt(0)  // name ("manifest")
        buf.putShort(20.toShort()) // attributeStart
        buf.putShort(20.toShort()) // attributeSize
        buf.putShort(1.toShort())  // attributeCount
        buf.putShort(0.toShort())  // idIndex
        buf.putShort(0.toShort())  // classIndex
        buf.putShort(0.toShort())  // styleIndex
        // attribute: package
        buf.putInt(-1) // ns
        buf.putInt(1)  // name ("package")
        buf.putInt(2)  // rawValue
        buf.putShort(8.toShort())
        buf.put(0.toByte())
        buf.put(0x03.toByte()) // TYPE_STRING
        buf.putInt(2)  // data
        return buf.array()
    }

    private fun encodeUtf8PoolEntry(text: String): ByteArray {
        val utf8 = text.toByteArray(Charsets.UTF_8)
        return byteArrayOf(text.length.toByte(), utf8.size.toByte()) + utf8 + byteArrayOf(0)
    }

    @Test
    fun `fetchStarredRepos matches cached F-Droid and IzzyOnDroid repos immediately without known_repos entry`() = runBlocking {
        val cacheDir = Files.createTempDirectory("fdroid_preload_test").toFile()
        try {
            val izzyDir = File(cacheDir, "izzyondroid").apply { mkdirs() }
            File(izzyDir, "index-v2.json").writeText(
                """
                {
                  "packages": {
                    "com.swordfish.lemuroid": {
                      "metadata": {
                        "sourceCode": "https://github.com/Swordfish90/Lemuroid"
                      }
                    }
                  }
                }
                """.trimIndent()
            )
            val client = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    val req = chain.request()
                    val body = """
                        [
                          {"full_name":"Swordfish90/Lemuroid","name":"Lemuroid","description":"All in one emulator","html_url":"https://github.com/Swordfish90/Lemuroid","language":"Kotlin","topics":["android"],"stargazers_count":4500,"archived":false}
                        ]
                    """.trimIndent()
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                })
                .build()

            val notInstalled = StarredReposManager.fetchStarredReposForTest(
                okHttpClient = client,
                forge = StarredForge.GITHUB,
                username = "DurchEins",
                knownBindings = emptyMap(),
                customBindings = emptyMap(),
                installedAppsByPkg = emptyMap(),
                fdroidCacheDir = cacheDir,
                baseApiUrlOverride = "http://localhost:8080"
            )
            assertEquals(1, notInstalled.candidates.size)
            assertEquals("com.swordfish.lemuroid", notInstalled.candidates.first().matchedPackageName)
            assertEquals(StarredMatchKind.MATCHED_WATCHLIST, notInstalled.candidates.first().matchKind)

            val installed = StarredReposManager.fetchStarredReposForTest(
                okHttpClient = client,
                forge = StarredForge.GITHUB,
                username = "DurchEins",
                knownBindings = emptyMap(),
                customBindings = emptyMap(),
                installedAppsByPkg = mapOf("com.swordfish.lemuroid" to "Lemuroid"),
                fdroidCacheDir = cacheDir,
                baseApiUrlOverride = "http://localhost:8080"
            )
            assertEquals(StarredMatchKind.MATCHED_INSTALLED, installed.candidates.first().matchKind)
            assertEquals("Lemuroid", installed.candidates.first().matchedAppName)
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun `axml reader resists string pool OOM bomb, negative stringsStart, UTF16 charLen overflow and SSRF redirects`() = runBlocking {
        // 1. Negative / unsigned-overflow stringsStart (0xFFFFFF00) must safely return null
        val corruptBuf = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN)
        corruptBuf.putShort(0x0003.toShort())
        corruptBuf.putShort(8.toShort())
        corruptBuf.putInt(64)
        corruptBuf.putShort(0x0001.toShort())
        corruptBuf.putShort(28.toShort())
        corruptBuf.putInt(56)
        corruptBuf.putInt(1)
        corruptBuf.putInt(0)
        corruptBuf.putInt(0x0100)
        corruptBuf.putInt(0xFFFFFF00.toInt()) // negative signed Int
        corruptBuf.putInt(0)
        corruptBuf.putInt(0)
        assertNull(ApkManifestRangeReader.extractPackageIdFromBinaryManifest(corruptBuf.array()))

        // 2. StringPool OOM bomb: 32,768 offsets pointing to a single valid string must resolve fast without allocating huge lists
        val stringCount = 32_768
        val entryBytes = encodeUtf8PoolEntry("com.example.safe")
        val pad = (4 - (entryBytes.size % 4)) % 4
        val poolChunkSize = 28 + stringCount * 4 + entryBytes.size + pad
        val bombBuf = ByteBuffer.allocate(8 + poolChunkSize).order(ByteOrder.LITTLE_ENDIAN)
        bombBuf.putShort(0x0003.toShort())
        bombBuf.putShort(8.toShort())
        bombBuf.putInt(8 + poolChunkSize)
        bombBuf.putShort(0x0001.toShort())
        bombBuf.putShort(28.toShort())
        bombBuf.putInt(poolChunkSize)
        bombBuf.putInt(stringCount)
        bombBuf.putInt(0)
        bombBuf.putInt(0x0100)
        bombBuf.putInt(28 + stringCount * 4)
        bombBuf.putInt(0)
        repeat(stringCount) { bombBuf.putInt(0) }
        bombBuf.put(entryBytes)
        bombBuf.put(ByteArray(pad))
        assertNull(ApkManifestRangeReader.extractPackageIdFromBinaryManifest(bombBuf.array()))

        // 3. UTF-16 large charLen overflow (high bit set -> 0x40000001 -> charLen*2 overflow) safely returns null
        val utf16Overflow = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN)
        utf16Overflow.putShort(0x0003.toShort())
        utf16Overflow.putShort(8.toShort())
        utf16Overflow.putInt(64)
        utf16Overflow.putShort(0x0001.toShort())
        utf16Overflow.putShort(28.toShort())
        utf16Overflow.putInt(56)
        utf16Overflow.putInt(1)
        utf16Overflow.putInt(0)
        utf16Overflow.putInt(0) // UTF-16
        utf16Overflow.putInt(32)
        utf16Overflow.putInt(0)
        utf16Overflow.putInt(0)
        utf16Overflow.putShort(0xC000.toShort()) // high bit + large length
        utf16Overflow.putShort(0x0001.toShort())
        assertNull(ApkManifestRangeReader.extractPackageIdFromBinaryManifest(utf16Overflow.array()))

        // 4. SSRF & Redirect guards
        assertNull(
            ApkManifestRangeReader.readPackageIdFromRemoteApk(
                okHttpClient = OkHttpClient(),
                apkUrl = "https://192.168.1.10/app.apk",
                allowLoopbackForTest = false
            )
        )
        assertNull(
            ApkManifestRangeReader.readPackageIdFromRemoteApk(
                okHttpClient = OkHttpClient(),
                apkUrl = "https://user:pass@github.com/org/repo/releases/download/v1/app.apk",
                allowLoopbackForTest = false
            )
        )
        var contactedEvilHost = false
        val redirectClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                if (req.url.host == "127.0.0.1") {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(302)
                        .message("Found")
                        .header("Location", "http://169.254.169.254/latest/meta-data/")
                        .body("".toResponseBody("text/plain".toMediaType()))
                        .build()
                } else {
                    contactedEvilHost = true
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("secret".toResponseBody("text/plain".toMediaType()))
                        .build()
                }
            })
            .build()
        assertNull(
            ApkManifestRangeReader.readPackageIdFromRemoteApk(
                okHttpClient = redirectClient,
                apkUrl = "http://127.0.0.1/redirect.apk",
                allowLoopbackForTest = true
            )
        )
        assertFalse(contactedEvilHost)
    }

    @Test
    fun `release asset filter blocks ReDoS alternation and backreferences while keeping Obtainium invert filters`() {
        assertFalse(ReleaseAssetFilter.isValidRegex("(a|aa)+b"))
        assertFalse(ReleaseAssetFilter.isValidRegex("(a+)\\1+"))
        assertFalse(ReleaseAssetFilter.isValidRegex(".*a.*a.*a.*a.*b"))
        assertTrue(ReleaseAssetFilter.isValidRegex("^(?!.*(?:arm32|x86)).*$"))
        assertTrue(ReleaseAssetFilter.isValidRegex("arm64.*\\.apk$"))
    }

    @Test
    fun `appWatcherImporter validates package names and rejects oversized payloads`() {
        val rawJson = """
            {
              "apps": [
                {"packageName": "../etc/passwd", "title": "Evil"},
                {"packageName": "com.bad pkg", "title": "BadSpace"},
                {"packageName": "org.example.good", "title": "Good App", "versionName": "1.2.3", "versionCode": "123"}
              ]
            }
        """.trimIndent()
        val parsed = AppWatcherImporter.parseExportJson(
            rawJson = rawJson,
            installedPackages = emptySet(),
            existingWatched = emptyList()
        )
        assertNotNull(parsed)
        assertEquals(listOf("org.example.good"), parsed!!.addedEntries.map { it.packageName })

        val oversized = "{\"apps\":[]}" + " ".repeat(AppWatcherImporter.MAX_EXPORT_JSON_CHARS + 16)
        assertFalse(AppWatcherImporter.isAppWatcherJson(oversized))
        assertNull(AppWatcherImporter.parseExportJson(oversized, emptySet(), emptyList()))
    }

    @Test
    fun `detectSuggestedProjectRepos suggests only disabled built-in project repos matching installed apps`() {
        val presets = FDroidRepoConfig.defaultPresets()
        val suggestions = detectSuggestedProjectRepos(
            repos = presets,
            installedPackages = setOf("org.schabi.newpipe", "com.example.other")
        )
        assertEquals(listOf(FDroidRepoConfig.ID_NEWPIPE to "NewPipe"), suggestions.map { it.first.id to it.second })

        val whenEnabled = detectSuggestedProjectRepos(
            repos = presets.map { if (it.id == FDroidRepoConfig.ID_NEWPIPE) it.copy(enabled = true) else it },
            installedPackages = setOf("org.schabi.newpipe")
        )
        assertTrue(whenEnabled.isEmpty())
    }

    @Test
    fun `ApkManifestRangeReader resolves GitHub CDN via HEAD and explicit Range to avoid HTTP 501`() = runBlocking {
        val axmlBytes = buildMinimalBinaryManifest("dev.bikram.obtainx")
        val apkZipBytes = ByteArrayOutputStream().also { baos ->
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("classes.dex"))
                zos.write(ByteArray(70_000) { 0x11 })
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write(axmlBytes)
                zos.closeEntry()
            }
        }.toByteArray()

        var sawSuffixRange = false
        var sawHeadRequest = false
        val cdnClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                if (path == "/release/app.apk") {
                    if (req.method == "HEAD") {
                        sawHeadRequest = true
                        return@Interceptor Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(302)
                            .message("Found")
                            .header("Location", "http://127.0.0.1/cdn/app.apk")
                            .body("".toResponseBody(null))
                            .build()
                    }
                    return@Interceptor Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(302)
                        .message("Found")
                        .header("Location", "http://127.0.0.1/cdn/app.apk")
                        .body("".toResponseBody(null))
                        .build()
                }
                if (path == "/cdn/app.apk") {
                    if (req.method == "HEAD") {
                        sawHeadRequest = true
                        return@Interceptor Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .header("Content-Length", apkZipBytes.size.toString())
                            .body("".toResponseBody(null))
                            .build()
                    }
                    val range = req.header("Range").orEmpty()
                    if (range.startsWith("bytes=-")) {
                        sawSuffixRange = true
                        return@Interceptor Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(501)
                            .message("Unsupported client range")
                            .body("".toResponseBody(null))
                            .build()
                    }
                    val (start, end) = parseTestByteRange(range, apkZipBytes.size)
                    val slice = apkZipBytes.copyOfRange(start, end + 1)
                    return@Interceptor Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(206)
                        .message("Partial Content")
                        .header("Content-Range", "bytes $start-$end/${apkZipBytes.size}")
                        .body(slice.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                        .build()
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(404)
                    .message("Not Found")
                    .body("".toResponseBody(null))
                    .build()
            })
            .build()

        val pkg = ApkManifestRangeReader.readPackageIdFromRemoteApk(
            okHttpClient = cdnClient,
            apkUrl = "http://127.0.0.1/release/app.apk",
            allowLoopbackForTest = true
        )
        assertEquals("dev.bikram.obtainx", pkg)
        assertTrue(sawHeadRequest)
        assertFalse(sawSuffixRange)
    }

    @Test
    fun `StarredReposManager Stage 2 probes Flutter and KMP modules and matches local ObtainX unambiguously`() = runBlocking {
        val flutterClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val (code, body) = when (req.url.encodedPath) {
                    "/repos/bikram-agarwal/ObtainX/releases/latest" ->
                        200 to """{"tag_name":"v2.1.0","assets":[{"name":"app-arm64.apk"}]}"""
                    "/repos/bikram-agarwal/ObtainX/contents/android/settings.gradle.kts" ->
                        200 to """include(":app")"""
                    "/repos/bikram-agarwal/ObtainX/contents/android/app/build.gradle.kts" ->
                        200 to """android { defaultConfig { applicationId = "dev.bikram.obtainx" } }"""
                    else -> 404 to "{}"
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val probe = StarredReposManager.probeApkReleaseAndPackageIdForTest(
            okHttpClient = flutterClient,
            forge = StarredForge.GITHUB,
            fullSlug = "bikram-agarwal/ObtainX",
            detectPackageId = true,
            baseApiUrlOverride = "http://localhost:8080"
        )
        assertTrue(probe.hasApkRelease)
        assertEquals("dev.bikram.obtainx", probe.detectedPackageId)

        // Unambiguous local matching against installedAppsByPkg
        val candidates = StarredReposManager.matchStarredRepos(
            repos = listOf(
                StarredRepoItem(
                    forge = StarredForge.GITHUB,
                    fullSlug = "bikram-agarwal/ObtainX",
                    name = "ObtainX",
                    language = ""
                ),
                StarredRepoItem(
                    forge = StarredForge.GITHUB,
                    fullSlug = "other/ambiguous",
                    name = "Ambiguous",
                    language = "Kotlin"
                )
            ),
            knownBindings = emptyMap(),
            customBindings = emptyMap(),
            installedAppsByPkg = mapOf(
                "dev.bikram.obtainx" to "ObtainX",
                "com.example.one.ambiguous" to "Ambiguous",
                "com.example.two.ambiguous" to "Ambiguous"
            )
        )
        val obtainXMatch = candidates.first { it.item.fullSlug == "bikram-agarwal/ObtainX" }
        assertEquals("dev.bikram.obtainx", obtainXMatch.matchedPackageName)
        assertEquals(StarredMatchKind.MATCHED_INSTALLED, obtainXMatch.matchKind)

        val ambiguousMatch = candidates.first { it.item.fullSlug == "other/ambiguous" }
        assertNull(ambiguousMatch.matchedPackageName)
    }

    @Test
    fun `extractPackageIdFromApkFilename rejects false positives and preserves v-segments without ReDoS`() {
        // False positives must return null
        assertNull(StarredReposManager.extractPackageIdFromApkFilename("MyApp.v1.2.apk"))
        assertNull(StarredReposManager.extractPackageIdFromApkFilename("Lemuroid.universal.apk"))
        assertNull(StarredReposManager.extractPackageIdFromApkFilename("App.release.apk"))
        assertNull(StarredReposManager.extractPackageIdFromApkFilename("com.example.v1.2.apk"))
        assertNull(StarredReposManager.extractPackageIdFromApkFilename("foo.bar.apk"))

        // Valid reverse-DNS package IDs with version/ABI suffixes and v-segments
        assertEquals(
            "com.example.v2ray",
            StarredReposManager.extractPackageIdFromApkFilename("com.example.v2ray-1.0.apk")
        )
        assertEquals(
            "com.swordfish.lemuroid",
            StarredReposManager.extractPackageIdFromApkFilename("com.swordfish.lemuroid-1.16.0-arm64.apk")
        )
        assertEquals(
            "com.example.v2ray",
            StarredReposManager.extractPackageIdFromApkFilename("com.example.v2ray_v2.apk")
        )
        assertEquals(
            "com.example.client",
            StarredReposManager.extractPackageIdFromApkFilename("com.example.client.universal.apk")
        )
        assertEquals(
            "com.example.client",
            StarredReposManager.extractPackageIdFromApkFilename("com.example.client.arm64.apk")
        )
        assertEquals(
            "com.example.my_app",
            StarredReposManager.extractPackageIdFromApkFilename("com.example.my_app-2.3.4-universal.apk")
        )
    }

    @Test
    fun `extractGradleModulePaths prioritizes app modules over core-android and library modules`() {
        val settingsKts = """
            include(":core:android", ":lib:android", ":common:app", ":shared:android", ":test:android", ":sample:app", ":mobile", ":app-foss")
        """.trimIndent()
        val modules = StarredReposManager.extractGradleModulePaths(settingsKts)
        val mobileIdx = modules.indexOf("mobile")
        val appFossIdx = modules.indexOf("app-foss")
        val coreAndroidIdx = modules.indexOf("core/android")
        val libAndroidIdx = modules.indexOf("lib/android")
        val sampleAppIdx = modules.indexOf("sample/app")

        assertTrue("mobile must be present", mobileIdx >= 0)
        assertTrue("app-foss must be present", appFossIdx >= 0)
        assertTrue("core/android must be present", coreAndroidIdx >= 0)
        assertTrue("mobile must rank before core/android", mobileIdx < coreAndroidIdx)
        assertTrue("app-foss must rank before core/android", appFossIdx < coreAndroidIdx)
        assertTrue("app-foss must rank before lib/android", appFossIdx < libAndroidIdx)
        assertTrue("app-foss must rank before sample/app", appFossIdx < sampleAppIdx)
    }

    @Test
    fun `probeApkReleaseAndPackageId ignores android library namespace and prefers applicationId over namespace`() = runBlocking {
        val libraryGradle = """
            plugins {
                id("com.android.library")
            }
            android {
                namespace = "com.example.core.android"
            }
        """.trimIndent()
        assertNull(StarredReposManager.extractPackageIdFromSourceText(libraryGradle))

        val namespaceOnlyGradle = """
            android {
                namespace = "com.example.shared.ns"
            }
        """.trimIndent()
        val appGradle = """
            plugins {
                id("com.android.application")
            }
            android {
                namespace = "com.example.mobile.ns"
                defaultConfig {
                    applicationId = "com.example.realmobile"
                }
            }
        """.trimIndent()

        // 1. Multi-module repo: :core:android is a library, :app has only namespace, :mobile has applicationId
        val multiModuleClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val (code, body) = when (req.url.encodedPath) {
                    "/repos/Org/MultiApp/releases/latest" ->
                        200 to """{"tag_name":"v1.0","assets":[{"name":"MyApp.v1.2.apk"}]}"""
                    "/repos/Org/MultiApp/contents/app/build.gradle.kts" ->
                        200 to namespaceOnlyGradle
                    "/repos/Org/MultiApp/contents/settings.gradle.kts" ->
                        200 to """include(":core:android", ":mobile")"""
                    "/repos/Org/MultiApp/contents/core/android/build.gradle.kts" ->
                        200 to libraryGradle
                    "/repos/Org/MultiApp/contents/mobile/build.gradle.kts" ->
                        200 to appGradle
                    else -> 404 to "{}"
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val multiResult = StarredReposManager.probeApkReleaseAndPackageIdForTest(
            okHttpClient = multiModuleClient,
            forge = StarredForge.GITHUB,
            fullSlug = "Org/MultiApp",
            detectPackageId = true,
            baseApiUrlOverride = "http://localhost:8080"
        )
        assertTrue(multiResult.hasApkRelease)
        assertEquals("com.example.realmobile", multiResult.detectedPackageId)

        // 2. Repo with ONLY a com.android.library module must NOT return its namespace, falling through to Stage 3
        val axmlBytes = buildMinimalBinaryManifest("com.example.stage3app")
        val apkZipBytes = ByteArrayOutputStream().also { baos ->
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write(axmlBytes)
                zos.closeEntry()
            }
        }.toByteArray()

        val libraryOnlyClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                if (path == "/dl/Lemuroid.universal.apk") {
                    if (req.method == "HEAD") {
                        return@Interceptor Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .header("Content-Length", apkZipBytes.size.toString())
                            .body("".toResponseBody(null))
                            .build()
                    }
                    val (start, end) = parseTestByteRange(req.header("Range").orEmpty(), apkZipBytes.size)
                    val slice = apkZipBytes.copyOfRange(start, end + 1)
                    return@Interceptor Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(206)
                        .message("Partial Content")
                        .header("Content-Range", "bytes $start-$end/${apkZipBytes.size}")
                        .body(slice.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                        .build()
                }
                val (code, body) = when (path) {
                    "/repos/Org/LibOnly/releases/latest" ->
                        200 to """{"tag_name":"v1.0","assets":[{"name":"Lemuroid.universal.apk","browser_download_url":"http://localhost:8080/dl/Lemuroid.universal.apk"}]}"""
                    "/repos/Org/LibOnly/contents/settings.gradle.kts" ->
                        200 to """include(":core:android")"""
                    "/repos/Org/LibOnly/contents/core/android/build.gradle.kts" ->
                        200 to libraryGradle
                    "/repos/Org/LibOnly/contents/core/android/src/main/AndroidManifest.xml" ->
                        200 to """<manifest package="com.example.core.android"/>"""
                    else -> 404 to "{}"
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val libOnlyResult = StarredReposManager.probeApkReleaseAndPackageIdForTest(
            okHttpClient = libraryOnlyClient,
            forge = StarredForge.GITHUB,
            fullSlug = "Org/LibOnly",
            detectPackageId = true,
            baseApiUrlOverride = "http://localhost:8080"
        )
        assertTrue(libOnlyResult.hasApkRelease)
        assertEquals("com.example.stage3app", libOnlyResult.detectedPackageId)
    }

    @Test
    fun `local F-Droid cache takes precedence over APK filename heuristic in single and batch probes`() = runBlocking {
        val cacheDir = Files.createTempDirectory("fdroid_priority_test").toFile()
        try {
            val fdroidDir = File(cacheDir, "fdroid").apply { mkdirs() }
            File(fdroidDir, "index-v2.json").writeText(
                """
                {
                  "packages": {
                    "org.official.realpkg": {
                      "metadata": {
                        "sourceCode": "https://github.com/Org/MyApp"
                      }
                    }
                  }
                }
                """.trimIndent()
            )

            val client = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    val req = chain.request()
                    val (code, body) = when (req.url.encodedPath) {
                        "/repos/Org/MyApp/releases/latest" ->
                            200 to """{"tag_name":"v1.5","assets":[{"name":"com.misleading.filename-1.5.apk"}]}"""
                        else -> 404 to "{}"
                    }
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(code)
                        .message("OK")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                })
                .build()

            val singleProbe = StarredReposManager.probeApkReleaseAndPackageIdForTest(
                okHttpClient = client,
                forge = StarredForge.GITHUB,
                fullSlug = "Org/MyApp",
                detectPackageId = true,
                fdroidCacheDir = cacheDir,
                baseApiUrlOverride = "http://localhost:8080"
            )
            assertTrue(singleProbe.hasApkRelease)
            assertEquals("org.official.realpkg", singleProbe.detectedPackageId)

            val batchCandidate = StarredImportCandidate(
                item = StarredRepoItem(StarredForge.GITHUB, "Org/MyApp", "MyApp"),
                binding = RepoBinding(type = "github", repo = "Org/MyApp"),
                matchedPackageName = null,
                matchedAppName = null,
                alreadyCustomLinked = false,
                matchKind = StarredMatchKind.UNMAPPED_ANDROID_HINT
            )
            val batchResults = StarredReposManager.probeCandidatesBatchInternal(
                okHttpClient = client,
                forge = StarredForge.GITHUB,
                candidates = listOf(batchCandidate),
                fdroidCacheDir = cacheDir,
                baseApiUrlOverride = "http://localhost:8080"
            )
            val batchProbe = batchResults["Org/MyApp"]
            assertNotNull(batchProbe)
            assertEquals("org.official.realpkg", batchProbe!!.detectedPackageId)
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun `fetchStarredRepos reports error on broken JSON, HTML, non-array object, and empty body while accepting empty array`() = runBlocking {
        val payloads = listOf(
            "{broken-json",
            "<html><body>502 Bad Gateway</body></html>",
            """{"message":"unexpected object"}""",
            "   "
        )
        for (payload in payloads) {
            val client = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    val req = chain.request()
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(payload.toResponseBody("application/json".toMediaType()))
                        .build()
                })
                .build()

            val result = StarredReposManager.fetchStarredReposForTest(
                okHttpClient = client,
                forge = StarredForge.GITHUB,
                username = "DurchEins",
                baseApiUrlOverride = "http://localhost:8080"
            )
            assertNotNull("Expected errorMessage for payload: $payload", result.errorMessage)
            assertTrue("Expected non-blank errorMessage for payload: $payload", result.errorMessage!!.isNotBlank())
            assertTrue(result.candidates.isEmpty())
            assertEquals(0, result.totalFetched)
        }

        // Valid empty JSON array [] must succeed cleanly without errorMessage
        val emptyArrayClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("[]".toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val emptyResult = StarredReposManager.fetchStarredReposForTest(
            okHttpClient = emptyArrayClient,
            forge = StarredForge.GITHUB,
            username = "DurchEins",
            baseApiUrlOverride = "http://localhost:8080"
        )
        assertNull(emptyResult.errorMessage)
        assertEquals(0, emptyResult.totalFetched)
        assertTrue(emptyResult.candidates.isEmpty())
    }

    @Test
    fun `fetchStarredRepos paginates using raw array length even when invalid entries are filtered out`() = runBlocking {
        val requestedPages = mutableListOf<String?>()
        // Codeberg uses perPage = 50. Page 1 has 49 valid repos + 1 invalid entry (rawCount = 50, parsed.size = 49).
        val page1Entries = buildList {
            for (i in 1..49) {
                add(
                    """{"full_name":"org/app-$i","name":"app-$i","description":"Android app $i","html_url":"https://codeberg.org/org/app-$i","language":"Kotlin","topics":["android"],"stars_count":$i,"archived":false}"""
                )
            }
            add("""{"full_name":"invalid-no-slash","name":"broken"}""")
        }
        val page1Json = "[${page1Entries.joinToString(",")}]"
        val page2Json = """
            [
              {"full_name":"org/page2-app","name":"page2-app","description":"Android app on page 2","html_url":"https://codeberg.org/org/page2-app","language":"Kotlin","topics":["android"],"stars_count":99,"archived":false}
            ]
        """.trimIndent()

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val page = req.url.queryParameter("page")
                requestedPages.add(page)
                val body = when (page) {
                    "1" -> page1Json
                    "2" -> page2Json
                    else -> "[]"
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

        val result = StarredReposManager.fetchStarredReposForTest(
            okHttpClient = client,
            forge = StarredForge.CODEBERG,
            username = "alice",
            maxPages = 3,
            baseApiUrlOverride = "http://localhost:8080"
        )
        assertNull(result.errorMessage)
        assertEquals(listOf("1", "2"), requestedPages)
        assertEquals(50, result.totalFetched)
        assertTrue(result.candidates.any { it.item.fullSlug == "org/page2-app" })
    }

    @Test
    fun `fetchStarredRepos does not trigger SourceHealthTracker cooldown on non-rate-limit HTTP 403`() = runBlocking {
        // 1. HTTP 403 without any rate-limit headers
        val plain403Client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(403)
                    .message("Forbidden")
                    .body("""{"message":"Resource not accessible by integration"}""".toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val plain403 = StarredReposManager.fetchStarredReposForTest(
            okHttpClient = plain403Client,
            forge = StarredForge.GITHUB,
            username = "alice",
            baseApiUrlOverride = "http://localhost:8080"
        )
        assertEquals(403, plain403.httpErrorCode)
        assertEquals("HTTP 403", plain403.errorMessage)
        val plain403Health = SourceHealthTracker.entriesFlow.value[GitHubSource.name]
        assertFalse(plain403Health?.isCooldownActive() == true)
        assertTrue(plain403Health?.lastErrorMessage.isNullOrEmpty())

        // 2. HTTP 403 with remaining > 0 (permission error, not quota exhaustion)
        SourceHealthTracker.clear()
        val nonZeroRemainingClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(403)
                    .message("Forbidden")
                    .header("x-ratelimit-remaining", "4200")
                    .header("x-ratelimit-limit", "5000")
                    .body("""{"message":"Forbidden"}""".toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val perm403 = StarredReposManager.fetchStarredReposForTest(
            okHttpClient = nonZeroRemainingClient,
            forge = StarredForge.GITHUB,
            username = "alice",
            baseApiUrlOverride = "http://localhost:8080"
        )
        assertEquals(403, perm403.httpErrorCode)
        val perm403Health = SourceHealthTracker.entriesFlow.value[GitHubSource.name]
        assertFalse(perm403Health?.isCooldownActive() == true)
        assertTrue(perm403Health?.lastErrorMessage.isNullOrEmpty())
        assertEquals(4200, perm403Health?.rateLimitRemaining)
    }

    @Test
    fun `fetchStarredRepos triggers SourceHealthTracker cooldown on HTTP 429 and rate-limited HTTP 403`() = runBlocking {
        // 1. HTTP 429 on GitLab
        val client429 = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(429)
                    .message("Too Many Requests")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()
        val gl429 = StarredReposManager.fetchStarredReposForTest(
            okHttpClient = client429,
            forge = StarredForge.GITLAB,
            username = "alice",
            baseApiUrlOverride = "http://localhost:8080"
        )
        assertEquals(429, gl429.httpErrorCode)
        val glHealth = SourceHealthTracker.entriesFlow.value[GitLabSource.name]
        assertTrue(glHealth?.isCooldownActive() == true)
        assertTrue(glHealth?.lastErrorMessage?.isNotBlank() == true)

        // 2. HTTP 403 with remaining = 0 on GitHub
        SourceHealthTracker.clear()
        val client403Zero = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(403)
                    .message("Forbidden")
                    .header("x-ratelimit-remaining", "0")
                    .header("x-ratelimit-limit", "60")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()
        val gh403 = StarredReposManager.fetchStarredReposForTest(
            okHttpClient = client403Zero,
            forge = StarredForge.GITHUB,
            username = "alice",
            baseApiUrlOverride = "http://localhost:8080"
        )
        assertEquals(403, gh403.httpErrorCode)
        val ghHealth = SourceHealthTracker.entriesFlow.value[GitHubSource.name]
        assertTrue(ghHealth?.isCooldownActive() == true)
        assertTrue(ghHealth?.lastErrorMessage?.isNotBlank() == true)

        // 3. HTTP 403 with Retry-After on Codeberg
        SourceHealthTracker.clear()
        val client403RetryAfter = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(403)
                    .message("Forbidden")
                    .header("Retry-After", "120")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()
        val cb403 = StarredReposManager.fetchStarredReposForTest(
            okHttpClient = client403RetryAfter,
            forge = StarredForge.CODEBERG,
            username = "alice",
            baseApiUrlOverride = "http://localhost:8080"
        )
        assertEquals(403, cb403.httpErrorCode)
        val cbHealth = SourceHealthTracker.entriesFlow.value[CodebergSource.name]
        assertTrue(cbHealth?.isCooldownActive() == true)
        assertTrue(cbHealth?.lastErrorMessage?.isNotBlank() == true)
    }

    @Test
    fun `probeApkRelease skips drafts, source-only tags, and debug APKs on GitLab and Codeberg and prefers stable over prerelease`() = runBlocking {
        var capturedGitLabPerPage: String? = null
        var capturedCodebergLimit: String? = null
        var capturedGitHubFallbackPerPage: String? = null

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                val (code, body) = when {
                    path == "/api/v4/projects/group%2Fapp/releases" -> {
                        capturedGitLabPerPage = req.url.queryParameter("per_page")
                        200 to """
                            [
                              {"tag_name":"v3.0-draft","draft":true,"assets":{"links":[{"name":"com.example.draft-3.0.apk","direct_asset_url":"http://localhost:8080/draft.apk"}]}},
                              {"tag_name":"v2.9-src","assets":{"links":[]},"description":"Source-only tag with app-debug.apk"},
                              {"tag_name":"v2.8-debug","assets":{"links":[{"name":"app-debug.apk","direct_asset_url":"http://localhost:8080/app-debug.apk"},{"name":"app-unaligned.apk","direct_asset_url":"http://localhost:8080/app-unaligned.apk"}]}},
                              {"tag_name":"v2.7-beta1","upcoming_release":true,"assets":{"links":[{"name":"com.example.beta-2.7.apk","direct_asset_url":"http://localhost:8080/beta.apk"}]}},
                              {"tag_name":"v2.6.0","assets":{"links":[{"name":"com.example.gitlabapp-2.6.0-universal.apk","direct_asset_url":"http://localhost:8080/stable.apk"}]}}
                            ]
                        """.trimIndent()
                    }
                    path == "/api/v1/repos/org/codeberg-stable/releases" -> {
                        capturedCodebergLimit = req.url.queryParameter("limit")
                        200 to """
                            [
                              {"tag_name":"v2.0-draft","draft":true,"prerelease":false,"assets":[{"name":"com.example.draft-2.0.apk","browser_download_url":"http://localhost:8080/draft.apk"}]},
                              {"tag_name":"v1.9-rc1","draft":false,"prerelease":true,"assets":[{"name":"com.example.rc-1.9.apk","browser_download_url":"http://localhost:8080/rc.apk"}]},
                              {"tag_name":"v1.8-debug","draft":false,"prerelease":false,"assets":[{"name":"app_debug.apk","browser_download_url":"http://localhost:8080/app_debug.apk"},{"name":"app-sources.apk","browser_download_url":"http://localhost:8080/app-sources.apk"}]},
                              {"tag_name":"v1.7.0","draft":false,"prerelease":false,"assets":[{"name":"com.example.cbapp-1.7.0-arm64.apk","browser_download_url":"http://localhost:8080/cb.apk"}]}
                            ]
                        """.trimIndent()
                    }
                    path == "/api/v1/repos/org/codeberg-preonly/releases" -> {
                        200 to """
                            [
                              {"tag_name":"v3.0-draft","draft":true,"prerelease":false,"assets":[{"name":"com.example.draft-3.0.apk","browser_download_url":"http://localhost:8080/draft.apk"}]},
                              {"tag_name":"v2.0-beta1","draft":false,"prerelease":true,"assets":[{"name":"com.example.preonly-2.0.apk","browser_download_url":"http://localhost:8080/pre.apk"}]},
                              {"tag_name":"v1.0-src","draft":false,"prerelease":false,"assets":[]}
                            ]
                        """.trimIndent()
                    }
                    path == "/repos/org/gh-fallback/releases/latest" -> 404 to "{}"
                    path == "/repos/org/gh-fallback/releases" -> {
                        capturedGitHubFallbackPerPage = req.url.queryParameter("per_page")
                        200 to """
                            [
                              {"tag_name":"v1.3-debug","draft":false,"prerelease":false,"assets":[{"name":"app-debug-universal.apk","browser_download_url":"http://localhost:8080/d.apk"}]},
                              {"tag_name":"v1.2-beta","draft":false,"prerelease":true,"assets":[{"name":"com.example.ghapp-1.2.apk","browser_download_url":"http://localhost:8080/gh.apk"}]}
                            ]
                        """.trimIndent()
                    }
                    else -> 404 to "{}"
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val glProbe = StarredReposManager.probeApkReleaseAndPackageIdForTest(
            okHttpClient = client,
            forge = StarredForge.GITLAB,
            fullSlug = "group/app",
            detectPackageId = true,
            baseApiUrlOverride = "http://localhost:8080"
        )
        assertEquals("5", capturedGitLabPerPage)
        assertTrue(glProbe.hasApkRelease)
        assertEquals("v2.6.0", glProbe.latestTag)
        assertEquals("com.example.gitlabapp", glProbe.detectedPackageId)

        val cbStableProbe = StarredReposManager.probeApkReleaseAndPackageIdForTest(
            okHttpClient = client,
            forge = StarredForge.CODEBERG,
            fullSlug = "org/codeberg-stable",
            detectPackageId = true,
            baseApiUrlOverride = "http://localhost:8080"
        )
        assertEquals("5", capturedCodebergLimit)
        assertTrue(cbStableProbe.hasApkRelease)
        assertEquals("v1.7.0", cbStableProbe.latestTag)
        assertEquals("com.example.cbapp", cbStableProbe.detectedPackageId)

        val cbPreOnlyProbe = StarredReposManager.probeApkReleaseAndPackageIdForTest(
            okHttpClient = client,
            forge = StarredForge.CODEBERG,
            fullSlug = "org/codeberg-preonly",
            detectPackageId = true,
            baseApiUrlOverride = "http://localhost:8080"
        )
        assertTrue(cbPreOnlyProbe.hasApkRelease)
        assertEquals("v2.0-beta1", cbPreOnlyProbe.latestTag)
        assertEquals("com.example.preonly", cbPreOnlyProbe.detectedPackageId)

        val ghFallbackProbe = StarredReposManager.probeApkReleaseAndPackageIdForTest(
            okHttpClient = client,
            forge = StarredForge.GITHUB,
            fullSlug = "org/gh-fallback",
            detectPackageId = true,
            baseApiUrlOverride = "http://localhost:8080"
        )
        assertEquals("5", capturedGitHubFallbackPerPage)
        assertTrue(ghFallbackProbe.hasApkRelease)
        assertEquals("v1.2-beta", ghFallbackProbe.latestTag)
        assertEquals("com.example.ghapp", ghFallbackProbe.detectedPackageId)
    }

    @Test
    fun `extractPackageIdFromApkFilename and probeApkReleaseAndPackageId support app-prefix packages`() = runBlocking {
        assertEquals(
            "app.revanced.manager",
            StarredReposManager.extractPackageIdFromApkFilename("app.revanced.manager-1.0.apk")
        )
        assertNull(StarredReposManager.extractPackageIdFromApkFilename("app.universal-release.apk"))
        assertNull(StarredReposManager.extractPackageIdFromApkFilename("app.release.apk"))
        assertNull(StarredReposManager.extractPackageIdFromApkFilename("App.release.apk"))

        val mihonGradle = """
            plugins {
                id("com.android.application")
            }
            android {
                test_applicationId = "com.example.ignored"
                namespace = "app.mihon"
                defaultConfig {
                    applicationId = "app.mihon"
                }
            }
        """.trimIndent()

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                val (code, body) = when {
                    path == "/repos/mihonapp/mihon/releases/latest" -> 200 to """
                        {
                          "tag_name": "v0.16.5",
                          "assets": [
                            { "name": "mihon-v0.16.5.apk" }
                          ]
                        }
                    """.trimIndent()
                    path == "/repos/mihonapp/mihon/contents/app/build.gradle.kts" -> 200 to mihonGradle
                    path == "/repos/GrapheneOS/Camera/releases/latest" -> 200 to """
                        {
                          "tag_name": "79",
                          "assets": [
                            { "name": "app.grapheneos.camera-v79.apk" }
                          ]
                        }
                    """.trimIndent()
                    else -> 404 to "{}"
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val mihonProbe = StarredReposManager.probeApkReleaseAndPackageIdForTest(
            okHttpClient = client,
            forge = StarredForge.GITHUB,
            fullSlug = "mihonapp/mihon",
            detectPackageId = true,
            baseApiUrlOverride = "http://localhost:8080"
        )
        assertTrue(mihonProbe.hasApkRelease)
        assertEquals("app.mihon", mihonProbe.detectedPackageId)

        val cameraProbe = StarredReposManager.probeApkReleaseAndPackageIdForTest(
            okHttpClient = client,
            forge = StarredForge.GITHUB,
            fullSlug = "GrapheneOS/Camera",
            detectPackageId = true,
            baseApiUrlOverride = "http://localhost:8080"
        )
        assertTrue(cameraProbe.hasApkRelease)
        assertEquals("app.grapheneos.camera", cameraProbe.detectedPackageId)
    }
}
