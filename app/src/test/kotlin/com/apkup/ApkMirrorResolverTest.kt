package com.apkup

import com.apkup.data.ui.ApkMirrorSource
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.Link
import com.apkup.data.ui.PlaySource
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.ApkMirrorCloudflareBypass
import com.apkup.repository.ApkMirrorResolutionResult
import com.apkup.repository.ApkMirrorResolver
import com.apkup.util.ApkmExtractor
import com.apkup.viewmodel.SettingsViewModel
import com.apkup.viewmodel.partitionInstallQueueCandidates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ApkMirrorResolverTest {

    // =========================================================================
    // 1. SUCCESSFUL 2-STEP RESOLUTION TESTS
    // =========================================================================

    @Test
    fun testTwoStepVariantResolutionSuccessWithStandardApk() = runBlocking {
        val variantUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/"
        val expectedIntermediateUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/download/?key=abc123xyz987"
        val expectedDownloadPhpUrl = "https://www.apkmirror.com/wp-content/themes/APKMirror/download.php?id=987654&key=fedcba0987654321&forcebaseapk=true"
        val expectedCdnUrl = "https://download.apkmirror.com/secure/2026/spotify-8.9.12.apk?token=valid123"

        val recordedRequests = mutableListOf<String>()
        val fakeInterceptor = object : Interceptor {
            override fun intercept(chain: Interceptor.Chain): Response {
                val req = chain.request()
                val url = req.url.toString()
                recordedRequests.add(url)

                return when {
                    url == variantUrl -> {
                        createHtmlResponse(req, 200, ApkMirrorTestFixtures.VARIANT_PAGE_HTML)
                    }
                    url == expectedIntermediateUrl -> {
                        assertEquals("Referer must be set to variantUrl", variantUrl, req.header("Referer"))
                        createHtmlResponse(req, 200, ApkMirrorTestFixtures.INTERMEDIATE_PAGE_HTML)
                    }
                    url.contains("download.php") -> {
                        assertEquals("Referer must be set to intermediateUrl", expectedIntermediateUrl, req.header("Referer"))
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(302)
                            .message("Found")
                            .header("Location", expectedCdnUrl)
                            .header("Content-Disposition", "attachment; filename=\"spotify-8.9.12.apk\"")
                            .body("".toResponseBody("text/plain".toMediaType()))
                            .build()
                    }
                    else -> error("Unexpected request to $url")
                }
            }
        }

        val testClient = OkHttpClient.Builder().addInterceptor(fakeInterceptor).build()
        val delays = mutableListOf<Long>()
        val resolver = ApkMirrorResolver(
            client = testClient,
            minDelayMs = 1500L,
            clock = { 10_000L },
            delayFn = { delays.add(it) }
        )

        val result = resolver.resolveDirectDownload(variantUrl)

        assertTrue("Expected Success result but got $result", result is ApkMirrorResolutionResult.Success)
        val success = result as ApkMirrorResolutionResult.Success
        assertEquals(expectedCdnUrl, success.directUrl)
        assertFalse("Should be recognized as standalone APK", success.isApkm)
        assertEquals("spotify-8.9.12.apk", success.filename)
        assertEquals(3, recordedRequests.size)
    }

    @Test
    fun testTwoStepVariantResolutionSuccessWithApkmBundle() = runBlocking {
        val variantUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-bundle-download/"
        val expectedIntermediateUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-bundle-download/download/?key=bundle123456789"
        val expectedCdnUrl = "https://download.apkmirror.com/secure/2026/spotify-8.9.12.apkm?token=valid456"

        val fakeInterceptor = object : Interceptor {
            override fun intercept(chain: Interceptor.Chain): Response {
                val req = chain.request()
                val url = req.url.toString()
                return when {
                    url == variantUrl -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.VARIANT_PAGE_APKM_HTML)
                    url == expectedIntermediateUrl -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.INTERMEDIATE_PAGE_APKM_HTML)
                    url.contains("download.php") -> {
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(302)
                            .message("Found")
                            .header("Location", expectedCdnUrl)
                            .header("Content-Disposition", "attachment; filename=\"spotify-8.9.12.apkm\"")
                            .body("".toResponseBody("text/plain".toMediaType()))
                            .build()
                    }
                    else -> error("Unexpected request to $url")
                }
            }
        }

        val testClient = OkHttpClient.Builder().addInterceptor(fakeInterceptor).build()
        val resolver = ApkMirrorResolver(
            client = testClient,
            minDelayMs = 1500L,
            delayFn = { /* no-op in test */ }
        )

        val result = resolver.resolveDirectDownload(variantUrl)

        assertTrue(result is ApkMirrorResolutionResult.Success)
        val success = result as ApkMirrorResolutionResult.Success
        assertEquals(expectedCdnUrl, success.directUrl)
        assertTrue("Bundle download must be flagged as isApkm = true", success.isApkm)
        assertEquals("spotify-8.9.12.apkm", success.filename)
    }

    // =========================================================================
    // 2. APKM VS STANDALONE APK IDENTIFICATION TESTS
    // =========================================================================

    @Test
    fun testIdentifyApkmByExtensionAndContentDisposition() {
        // Filename ending in .apkm
        val apkmDisposition = "attachment; filename=\"com.spotify.music_8.9.12.apkm\""
        val apkDisposition = "attachment; filename=\"com.spotify.music_8.9.12.apk\""

        val apkmFilename = ApkMirrorResolver.extractFilenameFromHeader(apkmDisposition, "https://cdn.example.com/file?k=1")
        val apkFilename = ApkMirrorResolver.extractFilenameFromHeader(apkDisposition, "https://cdn.example.com/file?k=2")

        assertEquals("com.spotify.music_8.9.12.apkm", apkmFilename)
        assertEquals("com.spotify.music_8.9.12.apk", apkFilename)

        assertTrue(ApkMirrorResolver.isApkmFile(apkmFilename, "https://cdn.example.com/file?k=1"))
        assertFalse(ApkMirrorResolver.isApkmFile(apkFilename, "https://cdn.example.com/file?k=2"))

        // Magic byte verification
        val rawApkmBytes = createMockApkmBytes()
        val zipMagicHeader = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
        assertTrue(ApkmExtractor.isZipHeader(zipMagicHeader))
        assertTrue(ApkmExtractor.isZipHeader(rawApkmBytes.copyOfRange(0, 4)))

        val nonZipHeader = byteArrayOf(0x1F, 0x8B.toByte(), 0x08, 0x00) // GZIP header
        assertFalse(ApkmExtractor.isZipHeader(nonZipHeader))
    }

    // =========================================================================
    // 3. CLOUDFLARE CHALLENGE DETECTION & FALLBACK TESTS
    // =========================================================================

    @Test
    fun testCloudflare403ChallengeEmitsCloudflareBlocked() = runBlocking {
        val variantUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/"

        val fakeInterceptor = object : Interceptor {
            override fun intercept(chain: Interceptor.Chain): Response {
                val req = chain.request()
                return Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(403)
                    .message("Forbidden")
                    .header("Server", "cloudflare")
                    .header("cf-mitigated", "challenge")
                    .header("cf-ray", "8df123456789abcd-FRA")
                    .body(ApkMirrorTestFixtures.CLOUDFLARE_403_HTML.toResponseBody("text/html; charset=utf-8".toMediaType()))
                    .build()
            }
        }

        val testClient = OkHttpClient.Builder().addInterceptor(fakeInterceptor).build()
        val resolver = ApkMirrorResolver(client = testClient)

        val result = resolver.resolveDirectDownload(variantUrl)

        assertTrue("Expected CloudflareBlocked but got $result", result is ApkMirrorResolutionResult.CloudflareBlocked)
        val blocked = result as ApkMirrorResolutionResult.CloudflareBlocked
        assertEquals(variantUrl, blocked.fallbackUrl)
    }

    @Test
    fun testCloudflare503JustAMomentChallengeEmitsCloudflareBlocked() = runBlocking {
        val variantUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/"

        val fakeInterceptor = object : Interceptor {
            override fun intercept(chain: Interceptor.Chain): Response {
                val req = chain.request()
                return Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(503)
                    .message("Service Unavailable")
                    .header("Server", "cloudflare")
                    .body(ApkMirrorTestFixtures.CLOUDFLARE_JUST_A_MOMENT_HTML.toResponseBody("text/html; charset=utf-8".toMediaType()))
                    .build()
            }
        }

        val testClient = OkHttpClient.Builder().addInterceptor(fakeInterceptor).build()
        val resolver = ApkMirrorResolver(client = testClient)

        val result = resolver.resolveDirectDownload(variantUrl)

        assertTrue(result is ApkMirrorResolutionResult.CloudflareBlocked)
        val blocked = result as ApkMirrorResolutionResult.CloudflareBlocked
        assertEquals(variantUrl, blocked.fallbackUrl)
    }

    @Test
    fun testNonCloudflareHttpErrorEmitsFailedResult() = runBlocking {
        val variantUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/"

        val fakeInterceptor = object : Interceptor {
            override fun intercept(chain: Interceptor.Chain): Response {
                val req = chain.request()
                return Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(500)
                    .message("Internal Server Error")
                    .body("Internal server crashed".toResponseBody("text/plain".toMediaType()))
                    .build()
            }
        }

        val testClient = OkHttpClient.Builder().addInterceptor(fakeInterceptor).build()
        val resolver = ApkMirrorResolver(client = testClient)

        val result = resolver.resolveDirectDownload(variantUrl)

        assertTrue("Server 500 error must emit Failed, not CloudflareBlocked", result is ApkMirrorResolutionResult.Failed)
        val failed = result as ApkMirrorResolutionResult.Failed
        assertEquals(variantUrl, failed.fallbackUrl)
        assertTrue(failed.error.message!!.contains("500"))
    }

    // =========================================================================
    // 4. POLITE RATE-LIMITING TESTS
    // =========================================================================

    @Test
    fun testPoliteRateLimitingEnforcesDelayBetweenStep1AndStep2() = runBlocking {
        val variantUrl = "https://www.apkmirror.com/apk/test/app/download/"
        val recordedDelays = mutableListOf<Long>()
        var simulatedClock = 10_000L

        val fakeInterceptor = object : Interceptor {
            override fun intercept(chain: Interceptor.Chain): Response {
                val req = chain.request()
                return when {
                    req.url.toString() == variantUrl -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.VARIANT_PAGE_HTML)
                    req.url.toString().contains("/download/?key=") -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.INTERMEDIATE_PAGE_HTML)
                    else -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(302)
                        .message("Found")
                        .header("Location", "https://download.apkmirror.com/app.apk")
                        .body("".toResponseBody("text/plain".toMediaType()))
                        .build()
                }
            }
        }

        val testClient = OkHttpClient.Builder().addInterceptor(fakeInterceptor).build()
        val resolver = ApkMirrorResolver(
            client = testClient,
            minDelayMs = 1500L,
            clock = { simulatedClock },
            delayFn = { delayMs ->
                recordedDelays.add(delayMs)
                simulatedClock += delayMs
            }
        )

        val result = resolver.resolveDirectDownload(variantUrl)

        assertTrue(result is ApkMirrorResolutionResult.Success)
        assertEquals("Must enforce exactly 1500ms delay between Step 1 and Step 2", listOf(1500L), recordedDelays)
    }

    @Test
    fun testConsecutiveResolutionsAreSerializedUnderMutexWithDelay() = runBlocking(Dispatchers.Default) {
        val variantUrl1 = "https://www.apkmirror.com/apk/test/app1/download/"
        val variantUrl2 = "https://www.apkmirror.com/apk/test/app2/download/"
        val recordedDelays = mutableListOf<Long>()
        val simulatedClock = AtomicLong(50_000L)

        val fakeInterceptor = object : Interceptor {
            override fun intercept(chain: Interceptor.Chain): Response {
                val req = chain.request()
                val url = req.url.toString()
                return when {
                    url.endsWith("/download/") -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.VARIANT_PAGE_HTML)
                    url.contains("/download/?key=") -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.INTERMEDIATE_PAGE_HTML)
                    else -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(302)
                        .message("Found")
                        .header("Location", "https://download.apkmirror.com/app.apk")
                        .body("".toResponseBody("text/plain".toMediaType()))
                        .build()
                }
            }
        }

        val testClient = OkHttpClient.Builder().addInterceptor(fakeInterceptor).build()
        val resolver = ApkMirrorResolver(
            client = testClient,
            minDelayMs = 1500L,
            clock = { simulatedClock.get() },
            delayFn = { delayMs ->
                synchronized(recordedDelays) {
                    recordedDelays.add(delayMs)
                }
                simulatedClock.addAndGet(delayMs)
            }
        )

        // Launch two concurrent resolutions
        val job1 = async { resolver.resolveDirectDownload(variantUrl1) }
        val job2 = async { resolver.resolveDirectDownload(variantUrl2) }

        val results = listOf(job1, job2).awaitAll()

        assertEquals(2, results.size)
        assertTrue(results.all { it is ApkMirrorResolutionResult.Success })
        // Delays must include inter-step delays (1500ms each) plus inter-call rate-limiting
        assertTrue("Delays must be recorded for rate-limiting", recordedDelays.isNotEmpty())
        assertTrue("All enforced delays must be at least 1500ms", recordedDelays.all { it >= 1500L })
    }

    // =========================================================================
    // 5. SPLIT-APK (.APKM) UNPACKING TESTS
    // =========================================================================

    @Test
    fun testUnpackApkmZipExtractsBaseAndSplitApksIgnoringMetadata() {
        val baseApkContent = "DUMMY_BASE_APK_DEX_AND_MANIFEST".toByteArray()
        val splitArm64Content = "DUMMY_SPLIT_ARM64_SO_LIBS".toByteArray()
        val splitXxhdpiContent = "DUMMY_SPLIT_XXHDPI_DRAWABLES".toByteArray()

        val rawApkmBytes = createMockApkmBytes(
            baseApkBytes = baseApkContent,
            splits = mapOf(
                "split_config.arm64_v8a.apk" to splitArm64Content,
                "split_config.xxhdpi.apk" to splitXxhdpiContent
            ),
            includeMetadata = true // includes info.json and icon.png
        )

        val tempDir = File.createTempFile("apk_staging_test", "").apply {
            delete()
            mkdirs()
        }

        try {
            val extractedFiles = ApkmExtractor.unpackApkmStream(
                inputStream = ByteArrayInputStream(rawApkmBytes),
                targetDir = tempDir
            )

            // Should extract base.apk, split_config.arm64_v8a.apk, split_config.xxhdpi.apk (3 files)
            // info.json and icon.png must NOT be in the returned list
            assertEquals(3, extractedFiles.size)

            // Base APK must be sorted first for SessionInstaller
            assertEquals("base.apk", extractedFiles[0].name)
            assertEquals("split_config.arm64_v8a.apk", extractedFiles[1].name)
            assertEquals("split_config.xxhdpi.apk", extractedFiles[2].name)

            // Validate byte integrity of extracted files
            assertEquals(baseApkContent.size.toLong(), extractedFiles[0].length())
            assertEquals(splitArm64Content.size.toLong(), extractedFiles[1].length())
            assertEquals(splitXxhdpiContent.size.toLong(), extractedFiles[2].length())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    // =========================================================================
    // 6. QUEUE PARTITIONING TESTS
    // =========================================================================

    @Test
    fun testQueuePartitioningWithDirectDownloadsEnabledIncludesApkMirrorInDirectQueue() {
        val playUpdate = AppUpdate(
            name = "PlayApp",
            packageName = "com.example.play",
            version = "2.0",
            oldVersion = "1.0",
            versionCode = 20L,
            oldVersionCode = 10L,
            source = PlaySource,
            link = Link.Play { emptyList() }
        )
        val gitHubUpdate = AppUpdate(
            name = "GitHubApp",
            packageName = "com.example.git",
            version = "3.0",
            oldVersion = "2.0",
            versionCode = 30L,
            oldVersionCode = 20L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/release.apk")
        )
        val apkMirrorUpdate = AppUpdate(
            name = "MirrorApp",
            packageName = "com.example.mirror",
            version = "4.0",
            oldVersion = "3.0",
            versionCode = 40L,
            oldVersionCode = 30L,
            source = ApkMirrorSource,
            link = Link.Url("https://www.apkmirror.com/apk/example/download/")
        )

        val updates = listOf(playUpdate, gitHubUpdate, apkMirrorUpdate)

        // When toggle is ENABLED:
        val (directQueue, browserSkipped) = partitionInstallQueueCandidates(
            updates = updates,
            directApkMirrorEnabled = true
        )

        assertEquals("All 3 updates must be in the direct queue when toggle is enabled", 3, directQueue.size)
        assertTrue(directQueue.contains(playUpdate))
        assertTrue(directQueue.contains(gitHubUpdate))
        assertTrue("APKMirror update must be included in direct queue", directQueue.contains(apkMirrorUpdate))
        assertTrue("Browser-skipped list must be empty", browserSkipped.isEmpty())
    }

    @Test
    fun testQueuePartitioningWithDirectDownloadsDisabledSortsApkMirrorToBrowserOnly() {
        val playUpdate = AppUpdate(
            name = "PlayApp",
            packageName = "com.example.play",
            version = "2.0",
            oldVersion = "1.0",
            versionCode = 20L,
            oldVersionCode = 10L,
            source = PlaySource,
            link = Link.Play { emptyList() }
        )
        val apkMirrorUpdate = AppUpdate(
            name = "MirrorApp",
            packageName = "com.example.mirror",
            version = "4.0",
            oldVersion = "3.0",
            versionCode = 40L,
            oldVersionCode = 30L,
            source = ApkMirrorSource,
            link = Link.Url("https://www.apkmirror.com/apk/example/download/")
        )

        val updates = listOf(playUpdate, apkMirrorUpdate)

        // When toggle is DISABLED:
        val (directQueue, browserSkipped) = partitionInstallQueueCandidates(
            updates = updates,
            directApkMirrorEnabled = false
        )

        assertEquals(listOf(playUpdate), directQueue)
        assertEquals("APKMirror update must be routed to browserSkipped when toggle is disabled", listOf(apkMirrorUpdate), browserSkipped)
    }

    @Test
    fun testQueuePartitioningPromotesDirectAlternativeWhenPrimaryIsBrowserOnly() {
        val playAlt = AppUpdate(
            name = "PlayApp",
            packageName = "com.example.hybrid",
            version = "2.0",
            oldVersion = "1.0",
            versionCode = 20L,
            oldVersionCode = 10L,
            source = PlaySource,
            link = Link.Play { emptyList() }
        )
        val apkMirrorPrimary = AppUpdate(
            name = "MirrorApp",
            packageName = "com.example.hybrid",
            version = "2.0",
            oldVersion = "1.0",
            versionCode = 20L,
            oldVersionCode = 10L,
            source = ApkMirrorSource,
            link = Link.Url("https://www.apkmirror.com/apk/example/download/"),
            alternativeUpdates = listOf(playAlt)
        )

        val (directQueue, browserSkipped) = partitionInstallQueueCandidates(
            updates = listOf(apkMirrorPrimary),
            directApkMirrorEnabled = false
        )

        assertEquals(listOf(playAlt), directQueue)
        assertTrue(browserSkipped.isEmpty())
    }

    @Test
    fun testAppUpdateDirectInstallablePropertyRespondsToToggle() {
        val apkMirrorUpdate = AppUpdate(
            name = "MirrorApp",
            packageName = "com.example.mirror",
            version = "4.0",
            oldVersion = "3.0",
            versionCode = 40L,
            oldVersionCode = 30L,
            source = ApkMirrorSource,
            link = Link.Url("https://www.apkmirror.com/apk/example/download/")
        )

        // Default legacy properties
        assertFalse(apkMirrorUpdate.isDirectInstallable)
        assertTrue(apkMirrorUpdate.isBrowserOnlyUpdate)

        // Parameterized dynamic checks
        assertTrue(apkMirrorUpdate.isDirectInstallable(directApkMirrorEnabled = true))
        assertFalse(apkMirrorUpdate.isBrowserOnlyUpdate(directApkMirrorEnabled = true))

        assertFalse(apkMirrorUpdate.isDirectInstallable(directApkMirrorEnabled = false))
        assertTrue(apkMirrorUpdate.isBrowserOnlyUpdate(directApkMirrorEnabled = false))
    }

    // =========================================================================
    // 7. SETTINGS & PREFERENCES INTEGRATION TESTS
    // =========================================================================

    @Test
    fun testDirectApkMirrorDownloadsPreferenceDefaultsToTrueAndPersists() {
        val storage = InMemoryPrefsBackend()
        val firstRunPrefs = Prefs(storage)

        // Must default to true (R2)
        assertTrue("Direct APKMirror downloads must default to true", firstRunPrefs.directApkMirrorDownloads.get())

        // Toggle to false
        firstRunPrefs.directApkMirrorDownloads.put(false)
        assertFalse(firstRunPrefs.directApkMirrorDownloads.get())

        // Reopen prefs
        val reopenedPrefs = Prefs(storage)
        assertFalse("Toggled setting must persist across sessions", reopenedPrefs.directApkMirrorDownloads.get())
    }

    @Test
    fun testSettingsViewModelExposesPreferenceGetterAndSetter() {
        val storage = InMemoryPrefsBackend()
        val prefs = Prefs(storage)
        val viewModel = SettingsViewModel(prefs = prefs)

        assertTrue(viewModel.getDirectApkMirrorDownloads())

        viewModel.setDirectApkMirrorDownloads(false)
        assertFalse(viewModel.getDirectApkMirrorDownloads())
        assertFalse(prefs.directApkMirrorDownloads.get())

        viewModel.setDirectApkMirrorDownloads(true)
        assertTrue(viewModel.getDirectApkMirrorDownloads())
        assertTrue(prefs.directApkMirrorDownloads.get())
    }

    // =========================================================================
    // TEST HELPERS & IN-MEMORY FIXTURES
    // =========================================================================

    private fun createHtmlResponse(request: Request, code: Int, html: String): Response {
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code == 200) "OK" else "Error")
            .header("Content-Type", "text/html; charset=utf-8")
            .body(html.toResponseBody("text/html; charset=utf-8".toMediaType()))
            .build()
    }

    private fun createMockApkmBytes(
        baseApkBytes: ByteArray = "MOCK_BASE_APK_BYTES".toByteArray(),
        splits: Map<String, ByteArray> = mapOf(
            "split_config.arm64_v8a.apk" to "MOCK_SPLIT_ARM64".toByteArray(),
            "split_config.xxhdpi.apk" to "MOCK_SPLIT_XXHDPI".toByteArray(),
            "split_config.en.apk" to "MOCK_SPLIT_LANG_EN".toByteArray()
        ),
        includeMetadata: Boolean = true
    ): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            if (includeMetadata) {
                zos.putNextEntry(ZipEntry("info.json"))
                zos.write("""{"pname":"com.spotify.music","version":80912443,"minapi":23}""".toByteArray())
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("icon.png"))
                zos.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)) // PNG magic bytes
                zos.closeEntry()
            }

            zos.putNextEntry(ZipEntry("base.apk"))
            zos.write(baseApkBytes)
            zos.closeEntry()

            splits.forEach { (name, content) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(content)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    private object ApkMirrorTestFixtures {

        const val VARIANT_PAGE_HTML = """
            <!DOCTYPE html>
            <html lang="en">
            <head>
                <title>Spotify: Music and Podcasts 8.9.12.443 APK Download by Spotify AB - APKMirror</title>
            </head>
            <body>
                <div id="primary" class="site-main">
                    <div class="row">
                        <div class="header">
                            <h1>Download Spotify 8.9.12.443</h1>
                        </div>
                        <div class="table-row">
                            <span class="infoSlide-name">File size: 75.4 MB</span>
                        </div>
                        <div class="downloadCard">
                            <a class="accent_bg btn btn-flat downloadButton" 
                               href="/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/download/?key=abc123xyz987">
                                Download APK
                            </a>
                        </div>
                    </div>
                </div>
            </body>
            </html>
        """

        const val VARIANT_PAGE_APKM_HTML = """
            <!DOCTYPE html>
            <html lang="en">
            <head>
                <title>Spotify: Music and Podcasts 8.9.12.443 (Bundle) APK Download by Spotify AB - APKMirror</title>
            </head>
            <body>
                <div id="primary" class="site-main">
                    <div class="row">
                        <div class="badges">
                            <span class="badge badge-bundle">BUNDLE</span>
                        </div>
                        <div class="downloadCard">
                            <a class="accent_bg btn btn-flat downloadButton" 
                               href="/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-bundle-download/download/?key=bundle123456789">
                                Download APK Bundle
                            </a>
                        </div>
                    </div>
                </div>
            </body>
            </html>
        """

        const val INTERMEDIATE_PAGE_HTML = """
            <!DOCTYPE html>
            <html lang="en">
            <head>
                <title>Downloading Spotify APK - APKMirror</title>
            </head>
            <body>
                <div class="wrap">
                    <div class="inner-wrap">
                        <p class="notes">Your download will start immediately. If not, please 
                            <a rel="nofollow" data-google-vignette="false" 
                               href="/wp-content/themes/APKMirror/download.php?id=987654&key=fedcba0987654321&forcebaseapk=true">click here</a>.
                        </p>
                    </div>
                </div>
            </body>
            </html>
        """

        const val INTERMEDIATE_PAGE_APKM_HTML = """
            <!DOCTYPE html>
            <html lang="en">
            <head>
                <title>Downloading Spotify APKM - APKMirror</title>
            </head>
            <body>
                <div class="wrap">
                    <div class="inner-wrap">
                        <p class="notes">Your download will start immediately. If not, please 
                            <a rel="nofollow" 
                               href="/wp-content/themes/APKMirror/download.php?id=987655&key=bundleToken987">click here</a>.
                        </p>
                    </div>
                </div>
            </body>
            </html>
        """

        const val CLOUDFLARE_403_HTML = """
            <!DOCTYPE html>
            <html>
            <head>
                <title>Access denied | www.apkmirror.com used Cloudflare to restrict access</title>
            </head>
            <body>
                <div id="cf-wrapper">
                    <div id="cf-error-details" class="cf-error-details-wrapper">
                        <h1>Error 1020: Access Denied</h1>
                        <p>This website is using a security service to protect itself from online attacks.</p>
                        <div class="cf-browser-verification">Please complete the security check to proceed.</div>
                    </div>
                </div>
            </body>
            </html>
        """

        const val CLOUDFLARE_JUST_A_MOMENT_HTML = """
            <!DOCTYPE html>
            <html lang="en-US">
            <head>
                <title>Just a moment...</title>
                <meta http-equiv="Content-Type" content="text/html; charset=UTF-8">
            </head>
            <body>
                <div class="main-wrapper" role="main">
                    <div class="main-content">
                        <h1 class="zone-name-title h1">www.apkmirror.com</h1>
                        <h2 class="h2" id="challenge-running">Verifying that you are not a robot...</h2>
                        <div id="challenge-platform">
                            <div id="turnstile-wrapper"></div>
                        </div>
                    </div>
                </div>
            </body>
            </html>
        """
    }

    @Test
    fun testApkMirrorBatchConcurrencyCappedAtSix() {
        assertEquals(6, com.apkup.repository.APKMIRROR_REQUEST_CONCURRENCY)
    }

    @Test
    fun testPerAppCloudflareCooldownIsIsolatedAndExpiresAfterTenMinutes() = runBlocking {
        var now = 1_000_000L
        val variantA = "https://www.apkmirror.com/apk/vendor-a/app-a/variant-a/"
        val variantB = "https://www.apkmirror.com/apk/vendor-b/app-b/variant-b/"
        val resolver = ApkMirrorResolver(
            client = OkHttpClient.Builder().build(),
            minDelayMs = 0L,
            clock = { now },
            delayFn = { },
            cloudflareCooldownMs = ApkMirrorResolver.DEFAULT_CLOUDFLARE_COOLDOWN_MS
        )

        resolver.recordCloudflareBlocked(variantUrl = variantA, packageName = "com.example.appa")

        // App A is blocked, App B stays unaffected
        assertTrue(resolver.isAppInCooldown(variantUrl = variantA, packageName = "com.example.appa"))
        assertFalse(resolver.isAppInCooldown(variantUrl = variantB, packageName = "com.example.appb"))

        // Advance time by 9m 59s -> still active
        now += ApkMirrorResolver.DEFAULT_CLOUDFLARE_COOLDOWN_MS - 1_000L
        assertTrue(resolver.isAppInCooldown(variantUrl = variantA, packageName = "com.example.appa"))

        // Advance past 10 minutes -> cooldown expires automatically
        now += 1_000L
        assertFalse(resolver.isAppInCooldown(variantUrl = variantA, packageName = "com.example.appa"))
    }

    // =========================================================================
    // 8. HARDENED CONTENT-TYPE, CLOUDFLARE HTTP-200, ENTITY & VARIANT TESTS
    // =========================================================================

    @Test
    fun testStep3RejectsHttp200HtmlErrorPageWithoutSettingCloudflareCooldown() = runBlocking {
        val variantUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/"
        val expectedIntermediateUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/download/?key=abc123xyz987"

        val fakeInterceptor = Interceptor { chain ->
            val req = chain.request()
            val url = req.url.toString()
            when {
                url == variantUrl -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.VARIANT_PAGE_HTML)
                url == expectedIntermediateUrl -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.INTERMEDIATE_PAGE_HTML)
                url.contains("download.php") -> createHtmlResponse(
                    req,
                    200,
                    "<html><head><title>Expired</title></head><body><h1>Download link expired</h1></body></html>"
                )
                else -> error("Unexpected request to $url")
            }
        }

        val resolver = ApkMirrorResolver(
            client = OkHttpClient.Builder().addInterceptor(fakeInterceptor).build(),
            minDelayMs = 0L,
            delayFn = {}
        )

        val result = resolver.resolveDirectDownload(variantUrl, packageName = "com.spotify.music")

        assertTrue("Expected Failed for HTTP 200 HTML from download.php, got $result", result is ApkMirrorResolutionResult.Failed)
        assertFalse("HTML error page must not trigger Cloudflare cooldown", resolver.isAppInCooldown(variantUrl, "com.spotify.music"))
    }

    @Test
    fun testStep3DetectsHttp200CloudflareInterstitialAndRejectsTextOrJson() = runBlocking {
        val variantUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/"
        val expectedIntermediateUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/download/?key=abc123xyz987"

        var step3ResponseFactory: (Request) -> Response = { req ->
            createHtmlResponse(req, 200, ApkMirrorTestFixtures.CLOUDFLARE_JUST_A_MOMENT_HTML)
        }
        val fakeInterceptor = Interceptor { chain ->
            val req = chain.request()
            val url = req.url.toString()
            when {
                url == variantUrl -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.VARIANT_PAGE_HTML)
                url == expectedIntermediateUrl -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.INTERMEDIATE_PAGE_HTML)
                url.contains("download.php") -> step3ResponseFactory(req)
                else -> error("Unexpected request to $url")
            }
        }
        val resolver = ApkMirrorResolver(
            client = OkHttpClient.Builder().addInterceptor(fakeInterceptor).build(),
            minDelayMs = 0L,
            delayFn = {}
        )

        val cfResult = resolver.resolveDirectDownload(variantUrl, packageName = "com.spotify.music")
        assertTrue("Expected CloudflareBlocked for HTTP 200 challenge body, got $cfResult", cfResult is ApkMirrorResolutionResult.CloudflareBlocked)
        assertTrue(resolver.isAppInCooldown(variantUrl, "com.spotify.music"))

        resolver.resetBlockedStatus()
        step3ResponseFactory = { req ->
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Type", "application/json")
                .body("""{"error":"expired"}""".toResponseBody("application/json".toMediaType()))
                .build()
        }
        val jsonResult = resolver.resolveDirectDownload(variantUrl, packageName = "com.spotify.music")
        assertTrue("Expected Failed for HTTP 200 JSON from download.php, got $jsonResult", jsonResult is ApkMirrorResolutionResult.Failed)

        // Missing Content-Type without APK Content-Disposition -> Failed
        step3ResponseFactory = { req ->
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body("not an apk".toResponseBody(null))
                .build()
        }
        val noHeaderResult = resolver.resolveDirectDownload(variantUrl, packageName = "com.spotify.music")
        assertTrue("Expected Failed for HTTP 200 without Content-Type or APK disposition, got $noHeaderResult", noHeaderResult is ApkMirrorResolutionResult.Failed)

        // Missing Content-Type WITH explicit .apk Content-Disposition -> Success
        step3ResponseFactory = { req ->
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Disposition", "attachment; filename=\"spotify-8.9.12.apk\"")
                .body("PK\u0003\u0004".toResponseBody(null))
                .build()
        }
        val apkDispResult = resolver.resolveDirectDownload(variantUrl, packageName = "com.spotify.music")
        assertTrue("Expected Success when missing Content-Type has .apk Content-Disposition, got $apkDispResult", apkDispResult is ApkMirrorResolutionResult.Success)
    }

    @Test
    fun testBenignHttp200PageContainingTurnstileDoesNotTriggerCloudflareBlock() = runBlocking {
        val variantUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/"
        val expectedIntermediateUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/download/?key=abc123xyz987"
        val expectedCdnUrl = "https://download.apkmirror.com/secure/2026/spotify-8.9.12.apk?token=ok"

        val benignVariantHtmlWithTurnstile = ApkMirrorTestFixtures.VARIANT_PAGE_HTML.replace(
            "</body>",
            """<script>window.cfConfig = { widget: "turnstile", form: "challenge-form" };</script></body>"""
        )
        val benignIntermediateHtmlWithTurnstile = ApkMirrorTestFixtures.INTERMEDIATE_PAGE_HTML.replace(
            "</body>",
            """<p class="footer-note">Protected by Cloudflare turnstile on login pages.</p></body>"""
        )

        val fakeInterceptor = Interceptor { chain ->
            val req = chain.request()
            val url = req.url.toString()
            when {
                url == variantUrl -> createHtmlResponse(req, 200, benignVariantHtmlWithTurnstile)
                url == expectedIntermediateUrl -> createHtmlResponse(req, 200, benignIntermediateHtmlWithTurnstile)
                url.contains("download.php") -> Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(302)
                    .message("Found")
                    .header("Location", expectedCdnUrl)
                    .header("Content-Disposition", "attachment; filename=\"spotify-8.9.12.apk\"")
                    .body("".toResponseBody("text/plain".toMediaType()))
                    .build()
                else -> error("Unexpected request to $url")
            }
        }

        val resolver = ApkMirrorResolver(
            client = OkHttpClient.Builder().addInterceptor(fakeInterceptor).build(),
            minDelayMs = 0L,
            delayFn = {}
        )

        val result = resolver.resolveDirectDownload(variantUrl, packageName = "com.spotify.music")

        assertTrue("Expected Success for benign HTTP 200 page mentioning turnstile, got $result", result is ApkMirrorResolutionResult.Success)
        assertFalse("Benign page must not trigger Cloudflare cooldown", resolver.isAppInCooldown(variantUrl, "com.spotify.music"))
    }

    @Test
    fun testStep3Rejects302HtmlWebPageRedirectsWithoutSettingCloudflareCooldown() = runBlocking {
        val variantUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/"
        val expectedIntermediateUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/download/?key=abc123xyz987"

        var redirectTarget = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/"
        val fakeInterceptor = Interceptor { chain ->
            val req = chain.request()
            val url = req.url.toString()
            when {
                url == variantUrl -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.VARIANT_PAGE_HTML)
                url == expectedIntermediateUrl -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.INTERMEDIATE_PAGE_HTML)
                url.contains("download.php") -> Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(302)
                    .message("Found")
                    .header("Location", redirectTarget)
                    .body("".toResponseBody("text/plain".toMediaType()))
                    .build()
                else -> error("Unexpected request to $url")
            }
        }

        val resolver = ApkMirrorResolver(
            client = OkHttpClient.Builder().addInterceptor(fakeInterceptor).build(),
            minDelayMs = 0L,
            delayFn = {}
        )

        val apkPageResult = resolver.resolveDirectDownload(variantUrl, packageName = "com.spotify.music")
        assertTrue("Expected Failed for 302 to /apk/ page, got $apkPageResult", apkPageResult is ApkMirrorResolutionResult.Failed)
        assertTrue("Expected IOException for HTML page redirect", (apkPageResult as ApkMirrorResolutionResult.Failed).error is java.io.IOException)
        assertFalse("HTML page redirect must not trigger Cloudflare cooldown", resolver.isAppInCooldown(variantUrl, "com.spotify.music"))

        redirectTarget = "https://www.apkmirror.com/"
        val rootPageResult = resolver.resolveDirectDownload(variantUrl, packageName = "com.spotify.music")
        assertTrue("Expected Failed for 302 to root page, got $rootPageResult", rootPageResult is ApkMirrorResolutionResult.Failed)
        assertTrue("Expected IOException for root HTML redirect", (rootPageResult as ApkMirrorResolutionResult.Failed).error is java.io.IOException)
        assertFalse("Root HTML redirect must not trigger Cloudflare cooldown", resolver.isAppInCooldown(variantUrl, "com.spotify.music"))
    }

    @Test
    fun testStep3Detects302CloudflareChallengeRedirectAndSetsCooldown() = runBlocking {
        val variantUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/"
        val expectedIntermediateUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/download/?key=abc123xyz987"
        val challengeRedirect = "https://www.apkmirror.com/cdn-cgi/challenge-platform/h/b/orchestrate/chl_page/v1?ray=abc123"

        val fakeInterceptor = Interceptor { chain ->
            val req = chain.request()
            val url = req.url.toString()
            when {
                url == variantUrl -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.VARIANT_PAGE_HTML)
                url == expectedIntermediateUrl -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.INTERMEDIATE_PAGE_HTML)
                url.contains("download.php") -> Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(302)
                    .message("Found")
                    .header("Location", challengeRedirect)
                    .body("".toResponseBody("text/plain".toMediaType()))
                    .build()
                else -> error("Unexpected request to $url")
            }
        }

        val resolver = ApkMirrorResolver(
            client = OkHttpClient.Builder().addInterceptor(fakeInterceptor).build(),
            minDelayMs = 0L,
            delayFn = {}
        )

        val result = resolver.resolveDirectDownload(variantUrl, packageName = "com.spotify.music")

        assertTrue("Expected CloudflareBlocked for /cdn-cgi/ redirect, got $result", result is ApkMirrorResolutionResult.CloudflareBlocked)
        assertTrue("Cloudflare challenge redirect must set cooldown", resolver.isAppInCooldown(variantUrl, "com.spotify.music"))
    }

    @Test
    fun testStep3Rejects302InsecureHttpRedirectBeforeCanonicalization() = runBlocking {
        val variantUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/"
        val expectedIntermediateUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/download/?key=abc123xyz987"
        val insecureHttpRedirect = "http://download.apkmirror.com/secure/2026/spotify-8.9.12.apk?token=insecure"

        val fakeInterceptor = Interceptor { chain ->
            val req = chain.request()
            val url = req.url.toString()
            when {
                url == variantUrl -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.VARIANT_PAGE_HTML)
                url == expectedIntermediateUrl -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.INTERMEDIATE_PAGE_HTML)
                url.contains("download.php") -> Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(302)
                    .message("Found")
                    .header("Location", insecureHttpRedirect)
                    .body("".toResponseBody("text/plain".toMediaType()))
                    .build()
                else -> error("Unexpected request to $url")
            }
        }

        val resolver = ApkMirrorResolver(
            client = OkHttpClient.Builder().addInterceptor(fakeInterceptor).build(),
            minDelayMs = 0L,
            delayFn = {}
        )

        val result = resolver.resolveDirectDownload(variantUrl, packageName = "com.spotify.music")

        assertTrue("Expected Failed for insecure http:// redirect, got $result", result is ApkMirrorResolutionResult.Failed)
        assertTrue("Expected SecurityException for http:// redirect", (result as ApkMirrorResolutionResult.Failed).error is SecurityException)
        assertFalse("Insecure http:// redirect must not trigger Cloudflare cooldown", resolver.isAppInCooldown(variantUrl, "com.spotify.music"))
    }

    @Test
    fun testStep3Accepts302HttpsCdnAndRelativeDownloadPhpRedirects() = runBlocking {
        val variantUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/"
        val expectedIntermediateUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/download/?key=abc123xyz987"
        val validCdnUrl = "https://download.apkmirror.com/secure/2026/spotify-8.9.12.apk?token=valid"

        var redirectTarget = validCdnUrl
        val fakeInterceptor = Interceptor { chain ->
            val req = chain.request()
            val url = req.url.toString()
            when {
                url == variantUrl -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.VARIANT_PAGE_HTML)
                url == expectedIntermediateUrl -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.INTERMEDIATE_PAGE_HTML)
                url.contains("download.php") -> Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(302)
                    .message("Found")
                    .header("Location", redirectTarget)
                    .header("Content-Disposition", "attachment; filename=\"spotify-8.9.12.apk\"")
                    .body("".toResponseBody("text/plain".toMediaType()))
                    .build()
                else -> error("Unexpected request to $url")
            }
        }

        val resolver = ApkMirrorResolver(
            client = OkHttpClient.Builder().addInterceptor(fakeInterceptor).build(),
            minDelayMs = 0L,
            delayFn = {}
        )

        val cdnResult = resolver.resolveDirectDownload(variantUrl, packageName = "com.spotify.music")
        assertTrue("Expected Success for valid HTTPS CDN redirect, got $cdnResult", cdnResult is ApkMirrorResolutionResult.Success)
        assertEquals(validCdnUrl, (cdnResult as ApkMirrorResolutionResult.Success).directUrl)

        redirectTarget = "/wp-content/themes/APKMirror/download.php?id=987654&key=refreshed"
        val relativePhpResult = resolver.resolveDirectDownload(variantUrl, packageName = "com.spotify.music")
        assertTrue("Expected Success for relative download.php redirect, got $relativePhpResult", relativePhpResult is ApkMirrorResolutionResult.Success)
        assertEquals(
            "https://www.apkmirror.com/wp-content/themes/APKMirror/download.php?id=987654&key=refreshed",
            (relativePhpResult as ApkMirrorResolutionResult.Success).directUrl
        )
    }

    @Test
    fun testHtmlEntityDecodingHandlesWordPressNumericEntities() = runBlocking {
        val buttonHtml = """
            <a class="btn downloadButton"
               href="/apk/signal-foundation/signal/signal-7-21-2-release/signal-7-21-2-android-apk-download/download/?key=abc&#038;forcebaseapk=true&#x26;lang=en">
               Download APK
            </a>
        """.trimIndent()
        assertEquals(
            "/apk/signal-foundation/signal/signal-7-21-2-release/signal-7-21-2-android-apk-download/download/?key=abc&forcebaseapk=true&lang=en",
            ApkMirrorResolver.extractDownloadButtonHref(buttonHtml)
        )

        val phpHtml = """
            <a rel="nofollow" href="/wp-content/themes/APKMirror/download.php?id=987654&#038;key=fedcba&#x26;forcebaseapk=true">click here</a>
        """.trimIndent()
        assertEquals(
            "/wp-content/themes/APKMirror/download.php?id=987654&key=fedcba&forcebaseapk=true",
            ApkMirrorResolver.extractDownloadPhpHref(phpHtml)
        )
    }

    @Test
    fun testExtractVariantPageHrefFiltersByAbiMinSdkAndWebViewBitness() = runBlocking {
        val releasePageHtml = """
            <div class="table topmargin variants-table">
              <div class="table-row headerFont">
                <div class="table-cell rowheight">Variant</div>
                <div class="table-cell rowheight">Architecture</div>
                <div class="table-cell rowheight">Minimum Version</div>
                <div class="table-cell rowheight">Screen DPI</div>
              </div>
              <div class="table-row headerFont">
                <div class="table-cell rowheight">
                  <a class="accent_color" href="/apk/vendor/app/app-1-0-release/app-1-0-x86-android-apk-download/">1001</a>
                </div>
                <div class="table-cell rowheight">x86_64</div>
                <div class="table-cell rowheight">Android 10+</div>
                <div class="table-cell rowheight">nodpi</div>
              </div>
              <div class="table-row headerFont">
                <div class="table-cell rowheight">
                  <a class="accent_color" href="/apk/vendor/app/app-1-0-release/app-1-0-arm64-api34-android-apk-download/">1002</a>
                </div>
                <div class="table-cell rowheight">arm64-v8a</div>
                <div class="table-cell rowheight">Android 14+</div>
                <div class="table-cell rowheight">nodpi</div>
              </div>
              <div class="table-row headerFont">
                <div class="table-cell rowheight">
                  <a class="accent_color" href="/apk/vendor/app/app-1-0-release/app-1-0-arm64-bundle-download/">1003</a>
                </div>
                <div class="table-cell rowheight">arm64-v8a</div>
                <div class="table-cell rowheight">Android 10+</div>
                <div class="table-cell rowheight">nodpi</div>
              </div>
              <div class="table-row headerFont">
                <div class="table-cell rowheight">
                  <a class="accent_color" href="/apk/vendor/app/app-1-0-release/app-1-0-arm64-api29-android-apk-download/">1004</a>
                </div>
                <div class="table-cell rowheight">arm64-v8a</div>
                <div class="table-cell rowheight">Android 10+</div>
                <div class="table-cell rowheight">nodpi</div>
              </div>
            </div>
        """.trimIndent()

        // On arm64-v8a API 33 (Android 13): skips x86_64 and Android 14+, prefers standalone APK over bundle
        val selected = ApkMirrorResolver.extractVariantPageHref(
            html = releasePageHtml,
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
            deviceArchitecture = "arm64-v8a",
            deviceApi = 33
        )
        assertEquals("/apk/vendor/app/app-1-0-release/app-1-0-arm64-api29-android-apk-download/", selected)

        // When no variant fits (API 28 / Android 9), returns null instead of picking incompatible APK
        val noneForOldApi = ApkMirrorResolver.extractVariantPageHref(
            html = releasePageHtml,
            supportedAbis = listOf("arm64-v8a"),
            deviceArchitecture = "arm64-v8a",
            deviceApi = 28
        )
        assertNull(noneForOldApi)

        // WebView on dual-ABI device rejects 32-bit-only variant and selects arm64+armeabi universal
        val webViewReleaseHtml = """
            <div class="variants-table">
              <div class="table-row">
                <div class="table-cell"><a href="/apk/google-inc/android-system-webview/wv-1-android-apk-download/">v1</a></div>
                <div class="table-cell">armeabi-v7a</div>
                <div class="table-cell">Android 10+</div>
              </div>
              <div class="table-row">
                <div class="table-cell"><a href="/apk/google-inc/android-system-webview/wv-dual-android-apk-download/">v2</a></div>
                <div class="table-cell">arm64-v8a + armeabi-v7a</div>
                <div class="table-cell">Android 10+</div>
              </div>
            </div>
        """.trimIndent()
        val webViewSelected = ApkMirrorResolver.extractVariantPageHref(
            html = webViewReleaseHtml,
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
            deviceArchitecture = "arm64-v8a",
            deviceApi = 34,
            packageName = "com.google.android.webview"
        )
        assertEquals("/apk/google-inc/android-system-webview/wv-dual-android-apk-download/", webViewSelected)

        // Minimal HTML without structured metadata falls back to regex (preferring standalone APK over bundle)
        val minimalHtml = """
            <html><body>
              <a href="/apk/vendor/app/app-1-0-release/app-1-0-bundle-download/">Bundle</a>
              <a href="/apk/vendor/app/app-1-0-release/app-1-0-android-apk-download/">APK</a>
            </body></html>
        """.trimIndent()
        assertEquals(
            "/apk/vendor/app/app-1-0-release/app-1-0-android-apk-download/",
            ApkMirrorResolver.extractVariantPageHref(minimalHtml, supportedAbis = listOf("arm64-v8a"), deviceApi = 34)
        )

        // End-to-end executeStep1 fails cleanly when structured release page has no compatible variant
        val releaseUrl = "https://www.apkmirror.com/apk/vendor/app/app-1-0-release/"
        val resolver = ApkMirrorResolver(
            client = OkHttpClient.Builder().addInterceptor { chain ->
                createHtmlResponse(chain.request(), 200, releasePageHtml)
            }.build(),
            minDelayMs = 0L,
            delayFn = {},
            supportedAbis = listOf("armeabi-v7a"),
            deviceArchitecture = "armeabi-v7a",
            deviceApi = 33
        )
        val failedHop = resolver.resolveDirectDownload(releaseUrl, packageName = "com.vendor.app")
        assertTrue("Expected Failed when no release variant matches device ABI, got $failedHop", failedHop is ApkMirrorResolutionResult.Failed)
    }

    @Test
    fun testExtractVariantPageHrefIgnoresNonAbiColumnOneAndRecognizesRareAbis() {
        // Non-ABI values in cellIdx == 1 (date, badge, counter) without minApiText fall back to regex
        // and still prefer standalone APK over bundle.
        val dateBadgeCounterWithoutMinApiHtml = """
            <div class="table topmargin variants-table">
              <div class="table-row">
                <div class="table-cell"><a href="/apk/vendor/app/app-2-0-release/app-2-0-bundle-download/">2001</a></div>
                <div class="table-cell">May 12, 2026</div>
                <div class="table-cell">nodpi</div>
              </div>
              <div class="table-row">
                <div class="table-cell"><a href="/apk/vendor/app/app-2-0-release/app-2-0-apk-badge-android-apk-download/">2002</a></div>
                <div class="table-cell">APK</div>
                <div class="table-cell">nodpi</div>
              </div>
              <div class="table-row">
                <div class="table-cell"><a href="/apk/vendor/app/app-2-0-release/app-2-0-counter-android-apk-download/">2003</a></div>
                <div class="table-cell">12,345</div>
                <div class="table-cell">nodpi</div>
              </div>
            </div>
        """.trimIndent()
        assertEquals(
            "/apk/vendor/app/app-2-0-release/app-2-0-apk-badge-android-apk-download/",
            ApkMirrorResolver.extractVariantPageHref(
                html = dateBadgeCounterWithoutMinApiHtml,
                supportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
                deviceArchitecture = "arm64-v8a",
                deviceApi = 34
            )
        )

        // Non-ABI values in cellIdx == 1 with minApiText leave archText null while keeping minSdk filtering active.
        val dateBadgeCounterWithMinApiHtml = """
            <div class="table topmargin variants-table">
              <div class="table-row">
                <div class="table-cell"><a href="/apk/vendor/app/app-2-0-release/app-2-0-api35-android-apk-download/">3001</a></div>
                <div class="table-cell">May 12, 2026</div>
                <div class="table-cell">Android 15+</div>
                <div class="table-cell">nodpi</div>
              </div>
              <div class="table-row">
                <div class="table-cell"><a href="/apk/vendor/app/app-2-0-release/app-2-0-api29-bundle-download/">3002</a></div>
                <div class="table-cell">BUNDLE</div>
                <div class="table-cell">Android 10+</div>
                <div class="table-cell">nodpi</div>
              </div>
              <div class="table-row">
                <div class="table-cell"><a href="/apk/vendor/app/app-2-0-release/app-2-0-api29-android-apk-download/">3003</a></div>
                <div class="table-cell">9,876</div>
                <div class="table-cell">Android 10+</div>
                <div class="table-cell">nodpi</div>
              </div>
            </div>
        """.trimIndent()
        assertEquals(
            "/apk/vendor/app/app-2-0-release/app-2-0-api29-android-apk-download/",
            ApkMirrorResolver.extractVariantPageHref(
                html = dateBadgeCounterWithMinApiHtml,
                supportedAbis = listOf("arm64-v8a"),
                deviceArchitecture = "arm64-v8a",
                deviceApi = 33
            )
        )
        assertNull(
            ApkMirrorResolver.extractVariantPageHref(
                html = dateBadgeCounterWithMinApiHtml,
                supportedAbis = listOf("arm64-v8a"),
                deviceArchitecture = "arm64-v8a",
                deviceApi = 28
            )
        )

        // Rare Android ABIs (mips, mips64, riscv64) are still recognized and rejected on incompatible devices.
        val rareAbiHtml = """
            <div class="table topmargin variants-table">
              <div class="table-row">
                <div class="table-cell"><a href="/apk/vendor/app/app-2-0-release/app-2-0-mips-android-apk-download/">4001</a></div>
                <div class="table-cell">mips</div>
                <div class="table-cell">Android 10+</div>
                <div class="table-cell">nodpi</div>
              </div>
              <div class="table-row">
                <div class="table-cell"><a href="/apk/vendor/app/app-2-0-release/app-2-0-mips64-android-apk-download/">4002</a></div>
                <div class="table-cell">mips64</div>
                <div class="table-cell">Android 10+</div>
                <div class="table-cell">nodpi</div>
              </div>
              <div class="table-row">
                <div class="table-cell"><a href="/apk/vendor/app/app-2-0-release/app-2-0-riscv64-android-apk-download/">4003</a></div>
                <div class="table-cell">riscv64</div>
                <div class="table-cell">Android 10+</div>
                <div class="table-cell">nodpi</div>
              </div>
            </div>
        """.trimIndent()
        assertNull(
            ApkMirrorResolver.extractVariantPageHref(
                html = rareAbiHtml,
                supportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
                deviceArchitecture = "arm64-v8a",
                deviceApi = 34
            )
        )
        assertEquals(
            "/apk/vendor/app/app-2-0-release/app-2-0-mips-android-apk-download/",
            ApkMirrorResolver.extractVariantPageHref(
                html = rareAbiHtml,
                supportedAbis = listOf("mips"),
                deviceArchitecture = "mips",
                deviceApi = 34
            )
        )
        assertEquals(
            "/apk/vendor/app/app-2-0-release/app-2-0-riscv64-android-apk-download/",
            ApkMirrorResolver.extractVariantPageHref(
                html = rareAbiHtml,
                supportedAbis = listOf("riscv64"),
                deviceArchitecture = "riscv64",
                deviceApi = 34
            )
        )
    }

    // =========================================================================
    // 9. TRUSTED URL, USER-AGENT & CLOUDFLARE BYPASS INTEGRATION TESTS
    // =========================================================================

    private class FakeCloudflareBypass(
        private val userAgent: String = "CustomWebViewUA/1.0",
        private val solveHandler: (String) -> Boolean = { true },
        private val htmlByUrl: MutableMap<String, String> = mutableMapOf(),
        var interceptedUrl: String? = null
    ) : ApkMirrorCloudflareBypass {
        val solvedUrls = mutableListOf<String>()

        override suspend fun solve(url: String, timeoutMs: Long): Boolean {
            solvedUrls.add(url)
            return solveHandler(url)
        }

        override fun getResolvedHtml(url: String): String? = htmlByUrl.remove(url)

        override fun getInterceptedDownloadUrl(): String? = interceptedUrl

        override fun getUserAgent(): String = userAgent
    }

    private fun createCloudflare403Response(request: Request): Response {
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(403)
            .message("Forbidden")
            .header("Server", "cloudflare")
            .header("cf-mitigated", "challenge")
            .body(ApkMirrorTestFixtures.CLOUDFLARE_403_HTML.toResponseBody("text/html; charset=utf-8".toMediaType()))
            .build()
    }

    @Test
    fun testIsTrustedApkMirrorUrlValidatesSchemeHostAndWhitespace() {
        assertTrue(ApkMirrorResolver.isTrustedApkMirrorUrl("https://www.apkmirror.com/apk/test/"))
        assertTrue(ApkMirrorResolver.isTrustedApkMirrorUrl("  https://download.apkmirror.com/file.apk  "))
        assertTrue(ApkMirrorResolver.isTrustedApkMirrorUrl("https://cdn.apkmirror.net/file.apk"))
        assertTrue(ApkMirrorResolver.isTrustedApkMirrorUrl("https://APKMIRROR.COM/apk/test/"))

        assertFalse(ApkMirrorResolver.isTrustedApkMirrorUrl("http://www.apkmirror.com/apk/test/"))
        assertFalse(ApkMirrorResolver.isTrustedApkMirrorUrl("https://evil.example/apk/test/"))
        assertFalse(ApkMirrorResolver.isTrustedApkMirrorUrl("https://evilapkmirror.com/apk/test/"))
        assertFalse(ApkMirrorResolver.isTrustedApkMirrorUrl("https://apkmirror.com.evil.example/apk/test/"))
        assertFalse(ApkMirrorResolver.isTrustedApkMirrorUrl(""))
        assertFalse(ApkMirrorResolver.isTrustedApkMirrorUrl("   "))
        assertFalse(ApkMirrorResolver.isTrustedApkMirrorUrl("javascript:alert(1)"))
    }

    @Test
    fun testCurrentBrowserUserAgentUsesBypassOrFallsBackToDefault() = runBlocking {
        val defaultClient = OkHttpClient.Builder().build()

        // Null bypass -> default BROWSER_USER_AGENT
        val noBypassResolver = ApkMirrorResolver(client = defaultClient, cloudflareBypass = null)
        assertEquals(ApkMirrorResolver.BROWSER_USER_AGENT, noBypassResolver.currentBrowserUserAgent)

        // Blank bypass UA -> falls back to BROWSER_USER_AGENT
        val blankUaResolver = ApkMirrorResolver(
            client = defaultClient,
            cloudflareBypass = FakeCloudflareBypass(userAgent = "   ")
        )
        assertEquals(ApkMirrorResolver.BROWSER_USER_AGENT, blankUaResolver.currentBrowserUserAgent)

        // Custom bypass UA -> returned and sent on outgoing requests
        val customUa = "Mozilla/5.0 (Linux; Android 15; Pixel 9) WebViewTest/1.0"
        val observedUserAgents = mutableListOf<String?>()
        val variantUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/"
        val expectedIntermediateUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/download/?key=abc123xyz987"
        val expectedCdnUrl = "https://download.apkmirror.com/secure/2026/spotify-8.9.12.apk"

        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            observedUserAgents.add(req.header("User-Agent"))
            val url = req.url.toString()
            when {
                url == variantUrl -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.VARIANT_PAGE_HTML)
                url == expectedIntermediateUrl -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.INTERMEDIATE_PAGE_HTML)
                url.contains("download.php") -> Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(302)
                    .message("Found")
                    .header("Location", expectedCdnUrl)
                    .body("".toResponseBody("text/plain".toMediaType()))
                    .build()
                else -> error("Unexpected request: $url")
            }
        }.build()

        val customUaResolver = ApkMirrorResolver(
            client = client,
            minDelayMs = 0L,
            clock = { 10_000L },
            delayFn = {},
            cloudflareBypass = FakeCloudflareBypass(userAgent = customUa)
        )
        assertEquals(customUa, customUaResolver.currentBrowserUserAgent)

        val result = customUaResolver.resolveDirectDownload(variantUrl)
        assertTrue(result is ApkMirrorResolutionResult.Success)
        assertEquals(3, observedUserAgents.size)
        assertTrue(observedUserAgents.all { it == customUa })
    }

    @Test
    fun testResolveDirectDownloadRejectsUntrustedEntryUrlWithoutCallingBypassOrNetwork() = runBlocking {
        var networkCalls = 0
        val client = OkHttpClient.Builder().addInterceptor {
            networkCalls++
            error("Network must not be called for untrusted URL")
        }.build()
        val bypass = FakeCloudflareBypass()
        val resolver = ApkMirrorResolver(
            client = client,
            minDelayMs = 0L,
            clock = { 10_000L },
            delayFn = {},
            cloudflareBypass = bypass
        )

        val result = resolver.resolveDirectDownload("https://evil.example/apk/test/")
        assertTrue(result is ApkMirrorResolutionResult.Failed)
        assertTrue((result as ApkMirrorResolutionResult.Failed).error is SecurityException)
        assertEquals(0, networkCalls)
        assertTrue(bypass.solvedUrls.isEmpty())
    }

    @Test
    fun testStep1CloudflareBypassUsesCapturedHtmlIncludingApkmDetection() = runBlocking {
        val variantUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-bundle-download/"
        val expectedIntermediateUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-bundle-download/download/?key=bundle123456789"
        val expectedCdnUrl = "https://download.apkmirror.com/secure/2026/spotify-8.9.12.apkm?token=ok"

        var step1HttpAttempts = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val url = req.url.toString()
            when {
                url == variantUrl -> {
                    step1HttpAttempts++
                    createCloudflare403Response(req)
                }
                url == expectedIntermediateUrl -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.INTERMEDIATE_PAGE_APKM_HTML)
                url.contains("download.php") -> Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(302)
                    .message("Found")
                    .header("Location", expectedCdnUrl)
                    .header("Content-Disposition", "attachment; filename=\"spotify-8.9.12.apkm\"")
                    .body("".toResponseBody("text/plain".toMediaType()))
                    .build()
                else -> error("Unexpected request: $url")
            }
        }.build()

        val bypass = FakeCloudflareBypass(
            htmlByUrl = mutableMapOf(variantUrl to ApkMirrorTestFixtures.VARIANT_PAGE_APKM_HTML)
        )
        val resolver = ApkMirrorResolver(
            client = client,
            minDelayMs = 0L,
            clock = { 10_000L },
            delayFn = {},
            cloudflareBypass = bypass
        )

        val result = resolver.resolveDirectDownload(variantUrl, packageName = "com.spotify.music")

        assertTrue("Expected Success via Step 1 bypass HTML, got $result", result is ApkMirrorResolutionResult.Success)
        val success = result as ApkMirrorResolutionResult.Success
        assertEquals(expectedCdnUrl, success.directUrl)
        assertTrue(success.isApkm)
        assertEquals(1, step1HttpAttempts)
        assertEquals(listOf(variantUrl), bypass.solvedUrls)
        assertFalse(resolver.isAppInCooldown(variantUrl, "com.spotify.music"))
    }

    @Test
    fun testStep1CloudflareBypassFallsBackToHttpRetryWhenCapturedHtmlMissingOrUntrustedHost() = runBlocking {
        val variantUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/"
        val expectedIntermediateUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/download/?key=abc123xyz987"
        val expectedCdnUrl = "https://download.apkmirror.com/secure/2026/spotify-8.9.12.apk"

        // Case A: captured HTML is null -> retries Step 1 over OkHttp and succeeds
        var step1Attempts = 0
        val retryClient = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val url = req.url.toString()
            when {
                url == variantUrl -> {
                    step1Attempts++
                    if (step1Attempts == 1) createCloudflare403Response(req)
                    else createHtmlResponse(req, 200, ApkMirrorTestFixtures.VARIANT_PAGE_HTML)
                }
                url == expectedIntermediateUrl -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.INTERMEDIATE_PAGE_HTML)
                url.contains("download.php") -> Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(302)
                    .message("Found")
                    .header("Location", expectedCdnUrl)
                    .body("".toResponseBody("text/plain".toMediaType()))
                    .build()
                else -> error("Unexpected request: $url")
            }
        }.build()

        val resolverA = ApkMirrorResolver(
            client = retryClient,
            minDelayMs = 0L,
            clock = { 10_000L },
            delayFn = {},
            cloudflareBypass = FakeCloudflareBypass(htmlByUrl = mutableMapOf())
        )
        val resultA = resolverA.resolveDirectDownload(variantUrl)
        assertTrue("Expected Success after Step 1 retry, got $resultA", resultA is ApkMirrorResolutionResult.Success)
        assertEquals(2, step1Attempts)

        // Case B: captured HTML points to untrusted foreign host -> rejected, falls back to retry
        step1Attempts = 0
        val untrustedHtml = """<a class="downloadButton" href="https://evil.example/download/?key=bad">Download</a>"""
        val resolverB = ApkMirrorResolver(
            client = retryClient,
            minDelayMs = 0L,
            clock = { 10_000L },
            delayFn = {},
            cloudflareBypass = FakeCloudflareBypass(htmlByUrl = mutableMapOf(variantUrl to untrustedHtml))
        )
        val resultB = resolverB.resolveDirectDownload(variantUrl)
        assertTrue("Expected Success via fallback retry after rejecting untrusted host, got $resultB", resultB is ApkMirrorResolutionResult.Success)
        assertEquals(2, step1Attempts)
    }

    @Test
    fun testStep1CloudflareBypassFailureReturnsCloudflareBlockedAndSetsCooldown() = runBlocking {
        val variantUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/"
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            createCloudflare403Response(chain.request())
        }.build()
        val bypass = FakeCloudflareBypass(solveHandler = { false })
        val resolver = ApkMirrorResolver(
            client = client,
            minDelayMs = 0L,
            clock = { 20_000L },
            delayFn = {},
            cloudflareBypass = bypass
        )

        val result = resolver.resolveDirectDownload(variantUrl, packageName = "com.spotify.music")

        assertTrue(result is ApkMirrorResolutionResult.CloudflareBlocked)
        assertEquals(variantUrl, (result as ApkMirrorResolutionResult.CloudflareBlocked).fallbackUrl)
        assertEquals(listOf(variantUrl), bypass.solvedUrls)
        assertTrue(resolver.isCloudflareBlocked())
        assertTrue(resolver.isAppInCooldown(variantUrl, "com.spotify.music"))
    }

    @Test
    fun testStep2CloudflareBypassCapturedHtmlRetryHostRejectionAndCooldown() = runBlocking {
        val variantUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/"
        val expectedIntermediateUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/download/?key=abc123xyz987"
        val expectedCdnUrl = "https://download.apkmirror.com/secure/2026/spotify-8.9.12.apk"

        // Case A: Step 2 Cloudflare solved with captured HTML -> skips Step 2 HTTP retry
        var step2Attempts = 0
        val step2CfClient = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val url = req.url.toString()
            when {
                url == variantUrl -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.VARIANT_PAGE_HTML)
                url == expectedIntermediateUrl -> {
                    step2Attempts++
                    createCloudflare403Response(req)
                }
                url.contains("download.php") -> Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(302)
                    .message("Found")
                    .header("Location", expectedCdnUrl)
                    .body("".toResponseBody("text/plain".toMediaType()))
                    .build()
                else -> error("Unexpected request: $url")
            }
        }.build()

        val bypassA = FakeCloudflareBypass(
            htmlByUrl = mutableMapOf(expectedIntermediateUrl to ApkMirrorTestFixtures.INTERMEDIATE_PAGE_HTML)
        )
        val resolverA = ApkMirrorResolver(
            client = step2CfClient,
            minDelayMs = 0L,
            clock = { 10_000L },
            delayFn = {},
            cloudflareBypass = bypassA
        )
        val resultA = resolverA.resolveDirectDownload(variantUrl)
        assertTrue("Expected Success via Step 2 bypass HTML, got $resultA", resultA is ApkMirrorResolutionResult.Success)
        assertEquals(1, step2Attempts)
        assertEquals(listOf(expectedIntermediateUrl), bypassA.solvedUrls)

        // Case B: Step 2 captured HTML has untrusted download.php host -> rejected, falls back to Step 2 HTTP retry
        var step2RetryAttempts = 0
        val step2RetryClient = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val url = req.url.toString()
            when {
                url == variantUrl -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.VARIANT_PAGE_HTML)
                url == expectedIntermediateUrl -> {
                    step2RetryAttempts++
                    if (step2RetryAttempts == 1) createCloudflare403Response(req)
                    else createHtmlResponse(req, 200, ApkMirrorTestFixtures.INTERMEDIATE_PAGE_HTML)
                }
                url.contains("download.php") -> Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(302)
                    .message("Found")
                    .header("Location", expectedCdnUrl)
                    .body("".toResponseBody("text/plain".toMediaType()))
                    .build()
                else -> error("Unexpected request: $url")
            }
        }.build()

        val untrustedPhpHtml = """<a href="https://evil.example/download.php?id=1">click here</a>"""
        val resolverB = ApkMirrorResolver(
            client = step2RetryClient,
            minDelayMs = 0L,
            clock = { 10_000L },
            delayFn = {},
            cloudflareBypass = FakeCloudflareBypass(htmlByUrl = mutableMapOf(expectedIntermediateUrl to untrustedPhpHtml))
        )
        val resultB = resolverB.resolveDirectDownload(variantUrl)
        assertTrue("Expected Success after Step 2 fallback retry, got $resultB", resultB is ApkMirrorResolutionResult.Success)
        assertEquals(2, step2RetryAttempts)

        // Case C: Step 2 bypass solve() returns false -> CloudflareBlocked + cooldown
        val resolverC = ApkMirrorResolver(
            client = step2CfClient,
            minDelayMs = 0L,
            clock = { 30_000L },
            delayFn = {},
            cloudflareBypass = FakeCloudflareBypass(solveHandler = { false })
        )
        val resultC = resolverC.resolveDirectDownload(variantUrl, packageName = "com.spotify.music")
        assertTrue(resultC is ApkMirrorResolutionResult.CloudflareBlocked)
        assertTrue(resolverC.isAppInCooldown(variantUrl, "com.spotify.music"))
    }

    @Test
    fun testStep3CloudflareBypassInterceptedUrlRetryHostRejectionAndCooldown() = runBlocking {
        val variantUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/"
        val expectedIntermediateUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/download/?key=abc123xyz987"
        val expectedDownloadPhpUrl = "https://www.apkmirror.com/wp-content/themes/APKMirror/download.php?id=987654&key=fedcba0987654321&forcebaseapk=true"
        val interceptedApkmUrl = "https://download.apkmirror.com/secure/2026/spotify-8.9.12.apkm?token=intercepted"
        val retryCdnUrl = "https://download.apkmirror.com/secure/2026/spotify-8.9.12.apk?token=retried"

        // Case A: Step 3 Cloudflare solved with trusted intercepted download URL -> returns Success directly and clears prior cooldown
        var step3Attempts = 0
        val step3CfClient = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val url = req.url.toString()
            when {
                url == variantUrl -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.VARIANT_PAGE_HTML)
                url == expectedIntermediateUrl -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.INTERMEDIATE_PAGE_HTML)
                url.contains("download.php") -> {
                    step3Attempts++
                    createCloudflare403Response(req)
                }
                else -> error("Unexpected request: $url")
            }
        }.build()

        val bypassA = FakeCloudflareBypass(interceptedUrl = interceptedApkmUrl)
        val resolverA = ApkMirrorResolver(
            client = step3CfClient,
            minDelayMs = 0L,
            clock = { 10_000L },
            delayFn = {},
            cloudflareBypass = bypassA
        )
        resolverA.recordCloudflareBlocked(variantUrl, "com.spotify.music")
        assertTrue(resolverA.isAppInCooldown(variantUrl, "com.spotify.music"))

        val resultA = resolverA.resolveDirectDownload(variantUrl, packageName = "com.spotify.music")
        assertTrue("Expected Success via Step 3 intercepted URL, got $resultA", resultA is ApkMirrorResolutionResult.Success)
        val successA = resultA as ApkMirrorResolutionResult.Success
        assertEquals(interceptedApkmUrl, successA.directUrl)
        assertEquals("spotify-8.9.12.apkm", successA.filename)
        assertTrue(successA.isApkm)
        assertEquals(1, step3Attempts)
        assertEquals(listOf(expectedDownloadPhpUrl), bypassA.solvedUrls)
        assertFalse("Successful resolution must clear cooldown", resolverA.isAppInCooldown(variantUrl, "com.spotify.music"))

        // Case B: Step 3 intercepted URL is untrusted host (or HTTP) -> rejected, falls back to Step 3 HTTP retry
        var step3RetryAttempts = 0
        val step3RetryClient = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val url = req.url.toString()
            when {
                url == variantUrl -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.VARIANT_PAGE_HTML)
                url == expectedIntermediateUrl -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.INTERMEDIATE_PAGE_HTML)
                url.contains("download.php") -> {
                    step3RetryAttempts++
                    if (step3RetryAttempts == 1) createCloudflare403Response(req)
                    else Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(302)
                        .message("Found")
                        .header("Location", retryCdnUrl)
                        .body("".toResponseBody("text/plain".toMediaType()))
                        .build()
                }
                else -> error("Unexpected request: $url")
            }
        }.build()

        val resolverB = ApkMirrorResolver(
            client = step3RetryClient,
            minDelayMs = 0L,
            clock = { 10_000L },
            delayFn = {},
            cloudflareBypass = FakeCloudflareBypass(interceptedUrl = "https://evil.example/malware.apk")
        )
        val resultB = resolverB.resolveDirectDownload(variantUrl)
        assertTrue("Expected Success via Step 3 retry after rejecting untrusted intercepted URL, got $resultB", resultB is ApkMirrorResolutionResult.Success)
        assertEquals(retryCdnUrl, (resultB as ApkMirrorResolutionResult.Success).directUrl)
        assertEquals(2, step3RetryAttempts)

        // Case C: Step 3 intercepted URL is null -> falls back to Step 3 HTTP retry
        step3RetryAttempts = 0
        val resolverC = ApkMirrorResolver(
            client = step3RetryClient,
            minDelayMs = 0L,
            clock = { 10_000L },
            delayFn = {},
            cloudflareBypass = FakeCloudflareBypass(interceptedUrl = null)
        )
        val resultC = resolverC.resolveDirectDownload(variantUrl)
        assertTrue("Expected Success via Step 3 retry when intercepted URL is null, got $resultC", resultC is ApkMirrorResolutionResult.Success)
        assertEquals(2, step3RetryAttempts)

        // Case D: Step 3 bypass solve() returns false -> CloudflareBlocked + cooldown
        val resolverD = ApkMirrorResolver(
            client = step3CfClient,
            minDelayMs = 0L,
            clock = { 40_000L },
            delayFn = {},
            cloudflareBypass = FakeCloudflareBypass(solveHandler = { false })
        )
        val resultD = resolverD.resolveDirectDownload(variantUrl, packageName = "com.spotify.music")
        assertTrue(resultD is ApkMirrorResolutionResult.CloudflareBlocked)
        assertTrue(resolverD.isAppInCooldown(variantUrl, "com.spotify.music"))
    }

    @Test
    fun testStep3RejectsUnverifiedHtmlInterceptedUrlAndValidatesViaExecuteStep3() = runBlocking {
        val variantUrl = "https://www.apkmirror.com/apk/discord-inc/discord-chat-for-gamers/discord-android-apk-download/"
        val expectedIntermediateUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/spotify-music-8-9-12-apk/spotify-music-8-9-12-android-apk-download/download/?key=abc123xyz987"
        val retryCdnUrl = "https://download.apkmirror.com/secure/2026/discord.apkm?token=ok"

        var step3Attempts = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val url = req.url.toString()
            when {
                url == variantUrl -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.VARIANT_PAGE_HTML)
                url == expectedIntermediateUrl -> createHtmlResponse(req, 200, ApkMirrorTestFixtures.INTERMEDIATE_PAGE_HTML)
                url.contains("download.php") -> {
                    step3Attempts++
                    if (step3Attempts == 1) createCloudflare403Response(req)
                    else Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(302)
                        .message("Found")
                        .header("Location", retryCdnUrl)
                        .body("".toResponseBody("text/plain".toMediaType()))
                        .build()
                }
                else -> error("Unexpected request: $url")
            }
        }.build()

        // Intercepted URL is a www.apkmirror.com HTML page (NOT a binary payload) -> must NOT be returned blindly
        val resolver = ApkMirrorResolver(
            client = client,
            minDelayMs = 0L,
            clock = { 10_000L },
            delayFn = {},
            cloudflareBypass = FakeCloudflareBypass(interceptedUrl = variantUrl)
        )
        val result = resolver.resolveDirectDownload(variantUrl, packageName = "com.discord")
        assertTrue("Expected Success via Step 3 HTTP retry, got $result", result is ApkMirrorResolutionResult.Success)
        assertEquals(retryCdnUrl, (result as ApkMirrorResolutionResult.Success).directUrl)
        assertEquals(2, step3Attempts)
    }

    @Test
    fun testEscalatingPerAppCooldownAndGlobalSourceHealthThreshold() {
        com.apkup.util.SourceHealthTracker.clear()
        var now = 1_000_000L
        val baseCooldown = ApkMirrorResolver.DEFAULT_CLOUDFLARE_COOLDOWN_MS // 10m
        val resolver = ApkMirrorResolver(
            client = OkHttpClient(),
            minDelayMs = 0L,
            clock = { now },
            delayFn = {},
            cloudflareCooldownMs = baseCooldown
        )

        // Strike 1 for App A -> 10m, global SourceHealthTracker must NOT activate yet (only 1 app)
        resolver.recordCloudflareBlocked("https://www.apkmirror.com/apk/a/", "com.discord")
        assertEquals(baseCooldown, resolver.getRemainingCooldownMs(packageName = "com.discord"))
        assertFalse(
            "Single blocked app must not trigger global APKMirror cooldown banner",
            com.apkup.util.SourceHealthTracker.entriesFlow.value["APKMirror"]?.isCooldownActive(now) == true
        )

        // Strike 2 for App A -> 30m (3x)
        now += baseCooldown + 1_000L
        resolver.recordCloudflareBlocked("https://www.apkmirror.com/apk/a/", "com.discord")
        assertEquals(baseCooldown * 3L, resolver.getRemainingCooldownMs(packageName = "com.discord"))

        // Strike 3 for App A -> 120m (12x = 2h)
        now += baseCooldown * 3L + 1_000L
        resolver.recordCloudflareBlocked("https://www.apkmirror.com/apk/a/", "com.discord")
        assertEquals(baseCooldown * 12L, resolver.getRemainingCooldownMs(packageName = "com.discord"))

        // Clear cooldown resets strike counter back to 10m on next block
        resolver.clearCooldown("https://www.apkmirror.com/apk/a/", "com.discord")
        assertFalse(resolver.isAppInCooldown(packageName = "com.discord"))
        resolver.recordCloudflareBlocked("https://www.apkmirror.com/apk/a/", "com.discord")
        assertEquals(baseCooldown, resolver.getRemainingCooldownMs(packageName = "com.discord"))

        // 2nd distinct app -> still below threshold (3), no global cooldown
        resolver.recordCloudflareBlocked("https://www.apkmirror.com/apk/b/", "com.ubercab")
        assertFalse(
            "Two blocked apps must not trigger global APKMirror cooldown banner",
            com.apkup.util.SourceHealthTracker.entriesFlow.value["APKMirror"]?.isCooldownActive(now) == true
        )

        // 3rd distinct app -> threshold reached, global SourceHealthTracker cooldown activates!
        resolver.recordCloudflareBlocked("https://www.apkmirror.com/apk/c/", "com.spotify.music")
        assertTrue(
            "Three simultaneously blocked apps must activate global APKMirror SourceHealthTracker cooldown",
            com.apkup.util.SourceHealthTracker.entriesFlow.value["APKMirror"]?.isCooldownActive(now) == true
        )
        com.apkup.util.SourceHealthTracker.clear()
    }

    // =========================================================================
    // 10. CLUSTER A REGRESSION TESTS (#3, #7, #12)
    // =========================================================================

    @Test
    fun testStep1CloudflareBypassReleasePageHopsToVariantAndSetsStep2Referer() = runBlocking {
        val releaseUrl = "https://www.apkmirror.com/apk/vendor/app/app-1-0-release/"
        val variantPath = "/apk/vendor/app/app-1-0-release/app-1-0-arm64-android-apk-download/"
        val variantUrl = "https://www.apkmirror.com$variantPath"
        val intermediatePath = "${variantPath}download/?key=hop123"
        val intermediateUrl = "https://www.apkmirror.com$intermediatePath"
        val expectedCdnUrl = "https://download.apkmirror.com/secure/2026/app-1.0.apk"

        val releaseHtml = """
            <div class="variants-table">
              <div class="table-row">
                <div class="table-cell"><a href="$variantPath">1001</a></div>
                <div class="table-cell">arm64-v8a</div>
                <div class="table-cell">Android 10.0+</div>
                <div class="table-cell">nodpi</div>
              </div>
            </div>
        """.trimIndent()
        val variantHtml = """
            <a class="btn downloadButton" href="$intermediatePath">Download APK</a>
        """.trimIndent()

        var observedStep2Referer: String? = null
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val url = req.url.toString()
            when {
                url == releaseUrl -> createCloudflare403Response(req)
                url == variantUrl -> createHtmlResponse(req, 200, variantHtml)
                url == intermediateUrl -> {
                    observedStep2Referer = req.header("Referer")
                    createHtmlResponse(req, 200, ApkMirrorTestFixtures.INTERMEDIATE_PAGE_HTML)
                }
                url.contains("download.php") -> Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(302)
                    .message("Found")
                    .header("Location", expectedCdnUrl)
                    .body("".toResponseBody("text/plain".toMediaType()))
                    .build()
                else -> error("Unexpected request: $url")
            }
        }.build()

        val bypass = FakeCloudflareBypass(htmlByUrl = mutableMapOf(releaseUrl to releaseHtml))
        val resolver = ApkMirrorResolver(
            client = client,
            minDelayMs = 0L,
            clock = { 10_000L },
            delayFn = {},
            cloudflareBypass = bypass,
            supportedAbis = listOf("arm64-v8a"),
            deviceArchitecture = "arm64-v8a",
            deviceApi = 34
        )

        val result = resolver.resolveDirectDownload(releaseUrl, packageName = "com.vendor.app")
        assertTrue("Expected Success after release-page CF bypass hop, got $result", result is ApkMirrorResolutionResult.Success)
        assertEquals(expectedCdnUrl, (result as ApkMirrorResolutionResult.Success).directUrl)
        assertEquals(listOf(releaseUrl), bypass.solvedUrls)
        assertEquals("Step 2 Referer must be the hopped variant URL", variantUrl, observedStep2Referer)
    }

    @Test
    fun testStep1CloudflareOnHoppedVariantTargetsBlockedVariantUrlForBypassAndRetry() = runBlocking {
        val releaseUrl = "https://www.apkmirror.com/apk/vendor/app/app-2-0-release/"
        val variantPath = "/apk/vendor/app/app-2-0-release/app-2-0-arm64-android-apk-download/"
        val variantUrl = "https://www.apkmirror.com$variantPath"
        val intermediatePath = "${variantPath}download/?key=hop456"
        val intermediateUrl = "https://www.apkmirror.com$intermediatePath"
        val expectedCdnUrl = "https://download.apkmirror.com/secure/2026/app-2.0.apk"

        val releaseHtml = """
            <div class="variants-table">
              <div class="table-row">
                <div class="table-cell"><a href="$variantPath">2001</a></div>
                <div class="table-cell">arm64-v8a</div>
                <div class="table-cell">Android 10+</div>
                <div class="table-cell">nodpi</div>
              </div>
            </div>
        """.trimIndent()
        val variantHtml = """
            <a class="btn downloadButton" href="$intermediatePath">Download APK</a>
        """.trimIndent()

        var releaseRequests = 0
        var variantRequests = 0
        var observedStep2Referer: String? = null
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val url = req.url.toString()
            when {
                url == releaseUrl -> {
                    releaseRequests++
                    createHtmlResponse(req, 200, releaseHtml)
                }
                url == variantUrl -> {
                    variantRequests++
                    if (variantRequests == 1) createCloudflare403Response(req)
                    else createHtmlResponse(req, 200, variantHtml)
                }
                url == intermediateUrl -> {
                    observedStep2Referer = req.header("Referer")
                    createHtmlResponse(req, 200, ApkMirrorTestFixtures.INTERMEDIATE_PAGE_HTML)
                }
                url.contains("download.php") -> Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(302)
                    .message("Found")
                    .header("Location", expectedCdnUrl)
                    .body("".toResponseBody("text/plain".toMediaType()))
                    .build()
                else -> error("Unexpected request: $url")
            }
        }.build()

        // Empty htmlByUrl forces OkHttp retry after solve() -> retry MUST target variantUrl, not releaseUrl!
        val bypass = FakeCloudflareBypass(htmlByUrl = mutableMapOf())
        val resolver = ApkMirrorResolver(
            client = client,
            minDelayMs = 0L,
            clock = { 10_000L },
            delayFn = {},
            cloudflareBypass = bypass,
            supportedAbis = listOf("arm64-v8a"),
            deviceArchitecture = "arm64-v8a",
            deviceApi = 34
        )

        val result = resolver.resolveDirectDownload(releaseUrl, packageName = "com.vendor.app")
        assertTrue("Expected Success after hopped variant CF bypass + retry, got $result", result is ApkMirrorResolutionResult.Success)
        assertEquals("Bypass must target hopped variantUrl, not original releaseUrl", listOf(variantUrl), bypass.solvedUrls)
        assertEquals("Release page must only be requested once", 1, releaseRequests)
        assertEquals("Hopped variant page must be retried over OkHttp", 2, variantRequests)
        assertEquals("Step 2 Referer must be the hopped variant URL", variantUrl, observedStep2Referer)
    }

    @Test
    fun testExtractVariantPageHrefPrioritizesNativeAbiOverStandaloneAndScoresDpi() {
        // Native arm64-v8a bundle must beat 32-bit armeabi-v7a standalone APK on arm64-v8a device
        val abiVsStandaloneHtml = """
            <div class="variants-table">
              <div class="table-row">
                <div class="table-cell"><a href="/apk/vendor/app/app-1-0-release/app-1-0-armeabi-android-apk-download/">101</a></div>
                <div class="table-cell">armeabi-v7a</div>
                <div class="table-cell">Android 10+</div>
                <div class="table-cell">nodpi</div>
              </div>
              <div class="table-row">
                <div class="table-cell"><a href="/apk/vendor/app/app-1-0-release/app-1-0-arm64-bundle-download/">102</a></div>
                <div class="table-cell">arm64-v8a</div>
                <div class="table-cell">Android 10+</div>
                <div class="table-cell">nodpi</div>
              </div>
            </div>
        """.trimIndent()
        assertEquals(
            "/apk/vendor/app/app-1-0-release/app-1-0-arm64-bundle-download/",
            ApkMirrorResolver.extractVariantPageHref(
                html = abiVsStandaloneHtml,
                supportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
                deviceArchitecture = "arm64-v8a",
                deviceApi = 34,
                deviceDpi = 480
            )
        )

        // Exact DPI match (480dpi) beats nodpi and mismatched 240dpi for identical ABI
        val dpiHtml = """
            <div class="variants-table">
              <div class="table-row">
                <div class="table-cell"><a href="/apk/vendor/app/app-1-0-release/app-1-0-240dpi-android-apk-download/">201</a></div>
                <div class="table-cell">arm64-v8a</div>
                <div class="table-cell">Android 10+</div>
                <div class="table-cell">240dpi</div>
              </div>
              <div class="table-row">
                <div class="table-cell"><a href="/apk/vendor/app/app-1-0-release/app-1-0-nodpi-android-apk-download/">202</a></div>
                <div class="table-cell">arm64-v8a</div>
                <div class="table-cell">Android 10+</div>
                <div class="table-cell">nodpi</div>
              </div>
              <div class="table-row">
                <div class="table-cell"><a href="/apk/vendor/app/app-1-0-release/app-1-0-480dpi-android-apk-download/">203</a></div>
                <div class="table-cell">arm64-v8a</div>
                <div class="table-cell">Android 10+</div>
                <div class="table-cell">480dpi</div>
              </div>
            </div>
        """.trimIndent()
        assertEquals(
            "/apk/vendor/app/app-1-0-release/app-1-0-480dpi-android-apk-download/",
            ApkMirrorResolver.extractVariantPageHref(
                html = dpiHtml,
                supportedAbis = listOf("arm64-v8a"),
                deviceArchitecture = "arm64-v8a",
                deviceApi = 34,
                deviceDpi = 480
            )
        )
    }

    @Test
    fun testExtractVariantPageHrefFiltersWearTvAutomotiveButNeverAndroidAuto() {
        val mixedPlatformHtml = """
            <div class="variants-table">
              <div class="table-row">
                <div class="table-cell"><a href="/apk/vendor/app/app-1-0-release/app-1-0-wear-os-android-apk-download/">301 Wear OS</a></div>
                <div class="table-cell">arm64-v8a</div>
                <div class="table-cell">Android 10+</div>
              </div>
              <div class="table-row">
                <div class="table-cell"><a href="/apk/vendor/app/app-1-0-release/app-1-0-tv-android-apk-download/">302 Android TV</a></div>
                <div class="table-cell">arm64-v8a</div>
                <div class="table-cell">Android 10+</div>
              </div>
              <div class="table-row">
                <div class="table-cell"><a href="/apk/vendor/app/app-1-0-release/app-1-0-automotive-android-apk-download/">303 Android Automotive</a></div>
                <div class="table-cell">arm64-v8a</div>
                <div class="table-cell">Android 10+</div>
              </div>
              <div class="table-row">
                <div class="table-cell"><a href="/apk/vendor/app/app-1-0-release/app-1-0-phone-android-apk-download/">304</a></div>
                <div class="table-cell">arm64-v8a</div>
                <div class="table-cell">Android 10+</div>
              </div>
            </div>
        """.trimIndent()
        assertEquals(
            "/apk/vendor/app/app-1-0-release/app-1-0-phone-android-apk-download/",
            ApkMirrorResolver.extractVariantPageHref(
                html = mixedPlatformHtml,
                supportedAbis = listOf("arm64-v8a"),
                deviceArchitecture = "arm64-v8a",
                deviceApi = 34
            )
        )

        // Android Auto phone app (com.google.android.projection.gearhead) MUST NOT be filtered out!
        val androidAutoHtml = """
            <div class="variants-table">
              <div class="table-row">
                <div class="table-cell"><a href="/apk/google-inc/android-auto/android-auto-13-0-release/android-auto-13-0-android-apk-download/">Android Auto 13.0</a></div>
                <div class="table-cell">Android Auto</div>
                <div class="table-cell">arm64-v8a</div>
                <div class="table-cell">Android 10.0+ (Q, API 29)</div>
                <div class="table-cell">nodpi</div>
              </div>
            </div>
        """.trimIndent()
        assertEquals(
            "/apk/google-inc/android-auto/android-auto-13-0-release/android-auto-13-0-android-apk-download/",
            ApkMirrorResolver.extractVariantPageHref(
                html = androidAutoHtml,
                supportedAbis = listOf("arm64-v8a"),
                deviceArchitecture = "arm64-v8a",
                deviceApi = 34,
                packageName = "com.google.android.projection.gearhead"
            )
        )
    }

    @Test
    fun testExtractVariantPageHrefFailsClosedOnUnparseableMinApiCellAndParsesModernLabels() {
        // Modern Android 10.0+ and parenthesized API 34 labels are parsed accurately
        val modernApiHtml = """
            <div class="variants-table">
              <div class="table-row">
                <div class="table-cell"><a href="/apk/vendor/app/app-1-0-release/app-1-0-api35-android-apk-download/">401</a></div>
                <div class="table-cell">arm64-v8a</div>
                <div class="table-cell">Android 15+ (API 35)</div>
              </div>
              <div class="table-row">
                <div class="table-cell"><a href="/apk/vendor/app/app-1-0-release/app-1-0-unparseable-android-apk-download/">402</a></div>
                <div class="table-cell">arm64-v8a</div>
                <div class="table-cell">Android 14.1+</div>
              </div>
              <div class="table-row">
                <div class="table-cell"><a href="/apk/vendor/app/app-1-0-release/app-1-0-api29-android-apk-download/">403</a></div>
                <div class="table-cell">arm64-v8a</div>
                <div class="table-cell">Android 10.0+</div>
              </div>
            </div>
        """.trimIndent()
        assertEquals(
            "/apk/vendor/app/app-1-0-release/app-1-0-api29-android-apk-download/",
            ApkMirrorResolver.extractVariantPageHref(
                html = modernApiHtml,
                supportedAbis = listOf("arm64-v8a"),
                deviceArchitecture = "arm64-v8a",
                deviceApi = 34
            )
        )

        // When only an unparseable minApi cell exists, must fail closed (return null)
        val onlyUnparseableHtml = """
            <div class="variants-table">
              <div class="table-row">
                <div class="table-cell"><a href="/apk/vendor/app/app-1-0-release/app-1-0-bad-android-apk-download/">404</a></div>
                <div class="table-cell">arm64-v8a</div>
                <div class="table-cell">Android 14.1+</div>
              </div>
            </div>
        """.trimIndent()
        assertNull(
            "Unparseable Android X.Y+ minApi cell must fail closed",
            ApkMirrorResolver.extractVariantPageHref(
                html = onlyUnparseableHtml,
                supportedAbis = listOf("arm64-v8a"),
                deviceArchitecture = "arm64-v8a",
                deviceApi = 36
            )
        )
    }

    @Test
    fun testExtractVariantPageHrefScoresSpacedUniversalDpiOverMismatchedDpi() {
        val spacedDpiHtml = """
            <div class="variants-table">
              <div class="table-row">
                <div class="table-cell"><a href="/apk/vendor/app/app-1-0-release/app-1-0-240dpi-android-apk-download/">501</a></div>
                <div class="table-cell">arm64-v8a</div>
                <div class="table-cell">Android 10+</div>
                <div class="table-cell">240dpi</div>
              </div>
              <div class="table-row">
                <div class="table-cell"><a href="/apk/vendor/app/app-1-0-release/app-1-0-spaced-nodpi-android-apk-download/">502</a></div>
                <div class="table-cell">arm64-v8a</div>
                <div class="table-cell">Android 10+</div>
                <div class="table-cell">no dpi</div>
              </div>
            </div>
        """.trimIndent()

        assertEquals(
            "/apk/vendor/app/app-1-0-release/app-1-0-spaced-nodpi-android-apk-download/",
            ApkMirrorResolver.extractVariantPageHref(
                html = spacedDpiHtml,
                supportedAbis = listOf("arm64-v8a"),
                deviceArchitecture = "arm64-v8a",
                deviceApi = 34,
                deviceDpi = 480
            )
        )
    }
}
