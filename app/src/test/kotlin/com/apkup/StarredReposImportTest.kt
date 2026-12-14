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
import com.apkup.data.ui.GitHubSource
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
}
