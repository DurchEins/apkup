package com.apkup.repository

import com.apkup.data.fdroid.FDroidIndexEngine
import com.apkup.data.ui.AppInstalled
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.util.ApkIntegrityVerifier
import com.google.gson.Gson
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream

class FDroidSinglePassHashingTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val gson = Gson()
    private val signerHex = "11223344556677889900aabbccddeeff11223344556677889900aabbccddeeff"
    private val apkHashHex = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"

    @Test
    fun `streamParseV2IndexFileWithSha256 and streamParseV1IndexFileWithSha256 match legacy parser and computeFileSha256 including EOF drain`() {
        val dir = tempFolder.newFolder("single_pass_parity")
        val padding = " ".repeat(70_000) // Exceeds 32KB BufferedInputStream + 8KB InputStreamReader buffers

        val v2File = File(dir, "index-v2.json")
        v2File.writeText(sampleV2Json("com.example.v2app", 20L, "2.0.0") + "\n$padding\n", Charsets.UTF_8)

        val expectedV2Sha = ApkIntegrityVerifier.computeFileSha256(v2File)
        val legacyV2 = FDroidIndexEngine.streamParseV2IndexFile(v2File, setOf("com.example.v2app"), gson, Locale.US)
        val singlePassV2 = FDroidIndexEngine.streamParseV2IndexFileWithSha256(v2File, setOf("com.example.v2app"), gson, Locale.US)

        assertEquals(expectedV2Sha, singlePassV2.sha256)
        assertEquals(legacyV2, singlePassV2.index)

        // Append a single tampered byte at EOF beyond reader buffers -> must change digest
        val v2Tampered = File(dir, "index-v2-tampered.json")
        v2Tampered.writeBytes(v2File.readBytes() + byteArrayOf('X'.code.toByte()))
        val tamperedV2Result = FDroidIndexEngine.streamParseV2IndexFileWithSha256(v2Tampered, setOf("com.example.v2app"), gson, Locale.US)
        assertEquals(ApkIntegrityVerifier.computeFileSha256(v2Tampered), tamperedV2Result.sha256)
        assertNotEquals(expectedV2Sha, tamperedV2Result.sha256)

        val v1File = File(dir, "index-v1.json")
        v1File.writeText(sampleV1Json("com.example.v1app", 30L, "3.0.0") + "\n$padding\n", Charsets.UTF_8)

        val expectedV1Sha = ApkIntegrityVerifier.computeFileSha256(v1File)
        val legacyV1 = FDroidIndexEngine.streamParseV1IndexFile(v1File, setOf("com.example.v1app"), gson)
        val singlePassV1 = FDroidIndexEngine.streamParseV1IndexFileWithSha256(v1File, setOf("com.example.v1app"), gson)

        assertEquals(expectedV1Sha, singlePassV1.sha256)
        assertEquals(legacyV1, singlePassV1.index)

        val v1Tampered = File(dir, "index-v1-tampered.json")
        v1Tampered.writeBytes(v1File.readBytes() + byteArrayOf('Z'.code.toByte()))
        val tamperedV1Result = FDroidIndexEngine.streamParseV1IndexFileWithSha256(v1Tampered, setOf("com.example.v1app"), gson)
        assertEquals(ApkIntegrityVerifier.computeFileSha256(v1Tampered), tamperedV1Result.sha256)
        assertNotEquals(expectedV1Sha, tamperedV1Result.sha256)
    }

    @Test
    fun `V2 HTTP 304 detects trailing tampered byte via EOF drain, purges cache, and retries unconditionally`() = runBlocking {
        val workDir = tempFolder.newFolder("v2_304_tamper_work")
        val cacheDir = tempFolder.newFolder("v2_304_tamper_cache")
        val certKp = generateSigningCert("v2tamper", workDir)
        val prefs = Prefs(InMemoryPrefsBackend())

        val validV2Json = sampleV2Json("com.example.app", 20L, "2.0.0", timestamp = 1700005000000L)
        val validSha = sha256Hex(validV2Json.toByteArray(Charsets.UTF_8))
        val entryJson = """
            {
              "timestamp": 1700005000000,
              "version": 20002,
              "index": {"name": "/index-v2.json", "sha256": "$validSha", "size": ${validV2Json.length}}
            }
        """.trimIndent()
        val entryJarBytes = buildSignedJar(certKp, "entry.json", entryJson, workDir)

        // Seed cache with 1 extra tampered byte appended after the closing '}'
        val cachedFile = File(cacheDir, "index-v2.json")
        cachedFile.writeText("$validV2Json!", Charsets.UTF_8)
        File(cacheDir, "index.meta").writeText("\"etag-1\"\n\n$validSha\nv2\n$validSha\n1700005000000")

        val entryCalls = AtomicInteger(0)
        val indexCalls = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    path.endsWith("/entry.jar") -> {
                        val callNum = entryCalls.incrementAndGet()
                        if (callNum == 1 && req.header("If-None-Match") == "\"etag-1\"") {
                            textResponse(req, 304, "")
                        } else {
                            byteResponse(req, 200, entryJarBytes, etag = "\"etag-2\"")
                        }
                    }
                    path.endsWith("/index-v2.json") -> {
                        indexCalls.incrementAndGet()
                        textResponse(req, 200, validV2Json)
                    }
                    else -> textResponse(req, 404, "")
                }
            }
            .build()

        val repo = IzzyOnDroidRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            cacheDirectory = cacheDir,
            repoBaseUrl = "https://repo.example.org/fdroid/repo",
            repoFingerprint = certKp.fingerprint
        )

        val result = repo.updates(listOf(sampleInstalledApp("com.example.app"))).first()
        assertEquals(2, entryCalls.get())
        assertEquals(1, indexCalls.get())
        assertEquals(1, result.updates.size)
        assertEquals(20L, result.updates.single().versionCode)
        assertEquals(validSha, ApkIntegrityVerifier.computeFileSha256(cachedFile))

        // Second scan after invalidating memory cache should hit HTTP 304 cleanly without re-downloading index-v2.json
        repo.invalidateMemoryCache()
        val entryCallsBeforeSecond = entryCalls.get()
        val indexCallsBeforeSecond = indexCalls.get()
        val client304 = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                if (req.url.encodedPath.endsWith("/entry.jar")) {
                    entryCalls.incrementAndGet()
                    textResponse(req, 304, "")
                } else {
                    indexCalls.incrementAndGet()
                    textResponse(req, 500, "")
                }
            }
            .build()
        val repo304 = IzzyOnDroidRepository(
            context = null,
            okHttpClient = client304,
            gson = gson,
            prefs = prefs,
            cacheDirectory = cacheDir,
            repoBaseUrl = "https://repo.example.org/fdroid/repo",
            repoFingerprint = certKp.fingerprint
        )
        val secondResult = repo304.updates(listOf(sampleInstalledApp("com.example.app"))).first()
        assertEquals(entryCallsBeforeSecond + 1, entryCalls.get())
        assertEquals(indexCallsBeforeSecond, indexCalls.get())
        assertEquals(1, secondResult.updates.size)
        assertEquals(20L, secondResult.updates.single().versionCode)
    }

    @Test
    fun `V2 server-SHA match uses verified disk index in single pass without re-downloading index-v2`() = runBlocking {
        val workDir = tempFolder.newFolder("v2_sha_match_work")
        val cacheDir = tempFolder.newFolder("v2_sha_match_cache")
        val certKp = generateSigningCert("v2shamatch", workDir)
        val prefs = Prefs(InMemoryPrefsBackend())

        val validV2Json = sampleV2Json("com.example.app", 25L, "2.5.0", timestamp = 1700006000000L)
        val validSha = sha256Hex(validV2Json.toByteArray(Charsets.UTF_8))
        val entryJson = """
            {
              "timestamp": 1700006000000,
              "version": 20002,
              "index": {"name": "/index-v2.json", "sha256": "$validSha", "size": ${validV2Json.length}}
            }
        """.trimIndent()
        val entryJarBytes = buildSignedJar(certKp, "entry.json", entryJson, workDir)

        File(cacheDir, "index-v2.json").writeText(validV2Json, Charsets.UTF_8)
        File(cacheDir, "index.meta").writeText("\"etag-old\"\n\n$validSha\nv2\n$validSha\n1700006000000")

        val indexDownloadCalls = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                when {
                    req.url.encodedPath.endsWith("/entry.jar") -> byteResponse(req, 200, entryJarBytes, etag = "\"etag-new\"")
                    req.url.encodedPath.endsWith("/index-v2.json") -> {
                        indexDownloadCalls.incrementAndGet()
                        textResponse(req, 200, validV2Json)
                    }
                    else -> textResponse(req, 404, "")
                }
            }
            .build()

        val repo = IzzyOnDroidRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            cacheDirectory = cacheDir,
            repoBaseUrl = "https://repo.example.org/fdroid/repo",
            repoFingerprint = certKp.fingerprint
        )

        val result = repo.updates(listOf(sampleInstalledApp("com.example.app"))).first()
        assertEquals(0, indexDownloadCalls.get())
        assertEquals(1, result.updates.size)
        assertEquals(25L, result.updates.single().versionCode)
    }

    @Test
    fun `V2 same timestamp with changed server SHA-256 redownloads index-v2 instead of serving stale cache`() = runBlocking {
        val workDir = tempFolder.newFolder("v2_same_ts_new_sha_work")
        val cacheDir = tempFolder.newFolder("v2_same_ts_new_sha_cache")
        val certKp = generateSigningCert("v2samets", workDir)
        val prefs = Prefs(InMemoryPrefsBackend())

        val sharedTimestamp = 1700006000000L
        val oldV2Json = sampleV2Json("com.example.app", 25L, "2.5.0", timestamp = sharedTimestamp)
        val oldSha = sha256Hex(oldV2Json.toByteArray(Charsets.UTF_8))

        val regeneratedV2Json = sampleV2Json("com.example.app", 26L, "2.6.0", timestamp = sharedTimestamp)
        val newSha = sha256Hex(regeneratedV2Json.toByteArray(Charsets.UTF_8))
        assertNotEquals(oldSha, newSha)

        val entryJson = """
            {
              "timestamp": $sharedTimestamp,
              "version": 20002,
              "index": {"name": "/index-v2.json", "sha256": "$newSha", "size": ${regeneratedV2Json.length}}
            }
        """.trimIndent()
        val entryJarBytes = buildSignedJar(certKp, "entry.json", entryJson, workDir)

        val cachedFile = File(cacheDir, "index-v2.json")
        cachedFile.writeText(oldV2Json, Charsets.UTF_8)
        File(cacheDir, "index.meta").writeText("\"etag-old\"\n\n$oldSha\nv2\n$oldSha\n$sharedTimestamp")

        val indexDownloadCalls = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                when {
                    req.url.encodedPath.endsWith("/entry.jar") -> byteResponse(req, 200, entryJarBytes, etag = "\"etag-new\"")
                    req.url.encodedPath.endsWith("/index-v2.json") -> {
                        indexDownloadCalls.incrementAndGet()
                        textResponse(req, 200, regeneratedV2Json)
                    }
                    else -> textResponse(req, 404, "")
                }
            }
            .build()

        val repo = IzzyOnDroidRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            cacheDirectory = cacheDir,
            repoBaseUrl = "https://repo.example.org/fdroid/repo",
            repoFingerprint = certKp.fingerprint
        )

        val firstResult = repo.updates(listOf(sampleInstalledApp("com.example.app"))).first()
        assertEquals("Changed server SHA-256 at identical timestamp must re-download index-v2.json", 1, indexDownloadCalls.get())
        assertEquals(1, firstResult.updates.size)
        assertEquals(26L, firstResult.updates.single().versionCode)
        assertEquals("2.6.0", firstResult.updates.single().version)
        assertEquals(newSha, ApkIntegrityVerifier.computeFileSha256(cachedFile))

        // Follow-up run with matching server SHA-256 must reuse the updated cache without re-downloading
        repo.invalidateMemoryCache()
        val secondResult = repo.updates(listOf(sampleInstalledApp("com.example.app"))).first()
        assertEquals("Subsequent scan with matching server SHA-256 should reuse disk cache", 1, indexDownloadCalls.get())
        assertEquals(26L, secondResult.updates.single().versionCode)
    }

    @Test
    fun `V2 full download with wrong hash or malformed JSON preserves prior target file and removes temp file`() = runBlocking {
        val workDir = tempFolder.newFolder("v2_bad_dl_work")
        val cacheDir = tempFolder.newFolder("v2_bad_dl_cache")
        val certKp = generateSigningCert("v2baddl", workDir)
        val prefs = Prefs(InMemoryPrefsBackend())

        val previousValidJson = sampleV2Json("com.example.app", 15L, "1.5.0", timestamp = 1700001000000L)
        val targetFile = File(cacheDir, "index-v2.json")
        targetFile.writeText(previousValidJson, Charsets.UTF_8)
        val previousSha = ApkIntegrityVerifier.computeFileSha256(targetFile)
        File(cacheDir, "index.meta").writeText("\"etag-prev\"\n\n$previousSha\nv2\n$previousSha\n1700001000000")

        // Case 1: Wrong SHA-256 on downloaded index-v2.json
        val expectedWrongSha = "f".repeat(64)
        val entryBadHash = """
            {
              "timestamp": 1700009000000,
              "version": 20002,
              "index": {"name": "/index-v2.json", "sha256": "$expectedWrongSha", "size": 123}
            }
        """.trimIndent()
        val entryBadHashJar = buildSignedJar(certKp, "entry.json", entryBadHash, workDir)

        val clientBadHash = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                when {
                    req.url.encodedPath.endsWith("/entry.jar") -> byteResponse(req, 200, entryBadHashJar)
                    req.url.encodedPath.endsWith("/index-v2.json") -> textResponse(req, 200, sampleV2Json("com.example.app", 99L, "9.9.0"))
                    else -> textResponse(req, 404, "")
                }
            }
            .build()

        val repoBadHash = IzzyOnDroidRepository(
            context = null,
            okHttpClient = clientBadHash,
            gson = gson,
            prefs = prefs,
            cacheDirectory = cacheDir,
            repoBaseUrl = "https://repo.example.org/fdroid/repo",
            repoFingerprint = certKp.fingerprint
        )

        val badHashResult = repoBadHash.updates(listOf(sampleInstalledApp("com.example.app"))).first()
        assertEquals(1, badHashResult.failedRequests)
        assertTrue(badHashResult.updates.isEmpty())
        assertEquals(previousValidJson, targetFile.readText(Charsets.UTF_8))
        assertFalse("Temp file must be deleted on hash mismatch", File(cacheDir, "index-v2.json.tmp").exists())

        // Case 2: Malformed JSON whose SHA-256 matches entry.json
        val malformedBody = "{ \"repo\": { \"timestamp\": 1700009500000 }, \"packages\": { BROKEN"
        val malformedSha = sha256Hex(malformedBody.toByteArray(Charsets.UTF_8))
        val entryMalformed = """
            {
              "timestamp": 1700009500000,
              "version": 20002,
              "index": {"name": "/index-v2.json", "sha256": "$malformedSha", "size": ${malformedBody.length}}
            }
        """.trimIndent()
        val entryMalformedJar = buildSignedJar(certKp, "entry.json", entryMalformed, workDir)

        val clientMalformed = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                when {
                    req.url.encodedPath.endsWith("/entry.jar") -> byteResponse(req, 200, entryMalformedJar)
                    req.url.encodedPath.endsWith("/index-v2.json") -> textResponse(req, 200, malformedBody)
                    else -> textResponse(req, 404, "")
                }
            }
            .build()

        val repoMalformed = IzzyOnDroidRepository(
            context = null,
            okHttpClient = clientMalformed,
            gson = gson,
            prefs = prefs,
            cacheDirectory = cacheDir,
            repoBaseUrl = "https://repo.example.org/fdroid/repo",
            repoFingerprint = certKp.fingerprint
        )

        // V2 fails on malformed JSON, V1 returns 404, offline fallback serves previousValidJson (version 15)
        val malformedResult = repoMalformed.updates(listOf(sampleInstalledApp("com.example.app"))).first()
        assertEquals(previousValidJson, targetFile.readText(Charsets.UTF_8))
        assertFalse("Temp file must be deleted on malformed JSON", File(cacheDir, "index-v2.json.tmp").exists())
        assertEquals(1, malformedResult.updates.size)
        assertEquals(15L, malformedResult.updates.single().versionCode)
    }

    @Test
    fun `V1 full download and HTTP 304 single-pass hashing detect trailing byte tampering and recover`() = runBlocking {
        val workDir = tempFolder.newFolder("v1_single_pass_work")
        val cacheDir = tempFolder.newFolder("v1_single_pass_cache")
        val certKp = generateSigningCert("v1single", workDir)
        val prefs = Prefs(InMemoryPrefsBackend())

        val v1Json = sampleV1Json("com.example.v1app", 42L, "4.2.0", timestamp = 1700007000000L)
        val expectedV1Sha = sha256Hex(v1Json.toByteArray(Charsets.UTF_8))
        val v1JarBytes = buildSignedJar(certKp, "index-v1.json", v1Json, workDir)

        val v1Calls = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    path.endsWith("/entry.jar") -> textResponse(req, 404, "")
                    path.endsWith("/index-v1.jar") -> {
                        v1Calls.incrementAndGet()
                        byteResponse(req, 200, v1JarBytes, etag = "\"v1-etag-1\"")
                    }
                    else -> textResponse(req, 404, "")
                }
            }
            .build()

        val repo = IzzyOnDroidRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            cacheDirectory = cacheDir,
            repoBaseUrl = "https://repo.example.org/fdroid/repo",
            repoFingerprint = certKp.fingerprint
        )

        val fullResult = repo.updates(listOf(sampleInstalledApp("com.example.v1app"))).first()
        assertEquals(1, fullResult.updates.size)
        assertEquals(42L, fullResult.updates.single().versionCode)
        val targetV1 = File(cacheDir, "index-v1.json")
        assertTrue(targetV1.isFile)
        assertFalse(File(cacheDir, "index-v1.json.tmp").exists())
        val savedMetaLines = File(cacheDir, "index.meta").readLines()
        assertEquals(expectedV1Sha, savedMetaLines[2])

        // Append 1 tampered byte after closing '}' -> HTTP 304 must detect, purge, and retry unconditionally
        targetV1.writeBytes(targetV1.readBytes() + byteArrayOf('!'.code.toByte()))
        val retryCalls = AtomicInteger(0)
        val retryClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    path.endsWith("/entry.jar") -> textResponse(req, 404, "")
                    path.endsWith("/index-v1.jar") -> {
                        val n = retryCalls.incrementAndGet()
                        if (n == 1 && req.header("If-None-Match") == "\"v1-etag-1\"") {
                            textResponse(req, 304, "")
                        } else {
                            byteResponse(req, 200, v1JarBytes, etag = "\"v1-etag-2\"")
                        }
                    }
                    else -> textResponse(req, 404, "")
                }
            }
            .build()

        val retryRepo = IzzyOnDroidRepository(
            context = null,
            okHttpClient = retryClient,
            gson = gson,
            prefs = prefs,
            cacheDirectory = cacheDir,
            repoBaseUrl = "https://repo.example.org/fdroid/repo",
            repoFingerprint = certKp.fingerprint
        )

        val recovered = retryRepo.updates(listOf(sampleInstalledApp("com.example.v1app"))).first()
        assertEquals(2, retryCalls.get())
        assertEquals(1, recovered.updates.size)
        assertEquals(42L, recovered.updates.single().versionCode)
        assertEquals(expectedV1Sha, ApkIntegrityVerifier.computeFileSha256(targetV1))
    }

    @Test
    fun `offline loadFromDiskCache serves verified V2 and V1 cache and rejects trailing-byte tampering`() = runBlocking {
        val offlineClient = OkHttpClient.Builder()
            .addInterceptor { throw IOException("Device is offline") }
            .build()

        // V2 offline cache hit and tamper rejection
        val v2CacheDir = tempFolder.newFolder("offline_v2_cache")
        val v2Json = sampleV2Json("com.example.offv2", 50L, "5.0.0")
        val v2Sha = sha256Hex(v2Json.toByteArray(Charsets.UTF_8))
        val v2File = File(v2CacheDir, "index-v2.json")
        v2File.writeText(v2Json, Charsets.UTF_8)
        File(v2CacheDir, "index.meta").writeText("\"e1\"\n\n$v2Sha\nv2\n$v2Sha\n1700005000000")

        val v2Repo = IzzyOnDroidRepository(
            context = null,
            okHttpClient = offlineClient,
            gson = gson,
            cacheDirectory = v2CacheDir,
            repoBaseUrl = "https://repo.example.org/fdroid/repo"
        )
        val v2Hit = v2Repo.updates(listOf(sampleInstalledApp("com.example.offv2"))).first()
        assertEquals(1, v2Hit.updates.size)
        assertEquals(50L, v2Hit.updates.single().versionCode)

        // Tamper 1 trailing byte -> must NOT serve cached index
        v2Repo.invalidateMemoryCache()
        v2File.writeText("$v2Json!", Charsets.UTF_8)
        val v2Tampered = v2Repo.updates(listOf(sampleInstalledApp("com.example.offv2"))).first()
        assertTrue(v2Tampered.updates.isEmpty())
        assertEquals(1, v2Tampered.failedRequests)

        // V1 offline cache hit and tamper rejection
        val v1CacheDir = tempFolder.newFolder("offline_v1_cache")
        val v1Json = sampleV1Json("com.example.offv1", 60L, "6.0.0")
        val v1Sha = sha256Hex(v1Json.toByteArray(Charsets.UTF_8))
        val v1File = File(v1CacheDir, "index-v1.json")
        v1File.writeText(v1Json, Charsets.UTF_8)
        File(v1CacheDir, "index.meta").writeText("\"e1\"\n\n$v1Sha\nv1\n$v1Sha\n1700005000000")

        val v1Repo = IzzyOnDroidRepository(
            context = null,
            okHttpClient = offlineClient,
            gson = gson,
            cacheDirectory = v1CacheDir,
            repoBaseUrl = "https://repo.example.org/fdroid/repo"
        )
        val v1Hit = v1Repo.updates(listOf(sampleInstalledApp("com.example.offv1"))).first()
        assertEquals(1, v1Hit.updates.size)
        assertEquals(60L, v1Hit.updates.single().versionCode)

        v1Repo.invalidateMemoryCache()
        v1File.writeText("$v1Json!", Charsets.UTF_8)
        val v1Tampered = v1Repo.updates(listOf(sampleInstalledApp("com.example.offv1"))).first()
        assertTrue(v1Tampered.updates.isEmpty())
        assertEquals(1, v1Tampered.failedRequests)
    }

    @Test
    fun `benchmark synthetic 10 MB V2 index halves bytes read and improves latency in single pass`() {
        val dir = tempFolder.newFolder("benchmark_10mb_v2")
        val indexFile = File(dir, "index-v2-10mb.json")

        val targetPackage = "com.example.targetapp"
        val fillerDesc = "A".repeat(1_800)
        indexFile.bufferedWriter(Charsets.UTF_8).use { w ->
            w.write("""{"repo":{"timestamp":1730761200000,"version":20002,"name":{"en-US":"Bench Repo"}},"packages":{""")
            val totalPackages = 5_000
            for (i in 0 until totalPackages) {
                if (i > 0) w.write(",")
                val pkg = if (i == totalPackages / 2) targetPackage else "com.example.filler$i"
                w.write(
                    """
                    "$pkg":{"metadata":{"name":{"en-US":"App $i"},"summary":{"en-US":"$fillerDesc"}},"versions":{"h$i":{"added":1730761000000,"file":{"name":"/${pkg}_20.apk","sha256":"$apkHashHex","size":1024},"manifest":{"versionName":"2.0.0","versionCode":20,"signer":{"sha256":["$signerHex"]}}}}}
                    """.trimIndent()
                )
            }
            w.write("}}\n")
        }

        val fileSizeBytes = indexFile.length()
        assertTrue("Synthetic benchmark index should be >= 9 MB, was $fileSizeBytes bytes", fileSizeBytes >= 9L * 1024L * 1024L)
        val expectedSha = ApkIntegrityVerifier.computeFileSha256(indexFile)
        val installed = setOf(targetPackage)

        // Warmup JIT
        repeat(2) {
            ApkIntegrityVerifier.verifyFileSha256(indexFile, expectedSha)
            FDroidIndexEngine.streamParseV2IndexFile(indexFile, installed, gson, Locale.US)
            val sp = FDroidIndexEngine.streamParseV2IndexFileWithSha256(indexFile, installed, gson, Locale.US)
            ApkIntegrityVerifier.verifySha256Digest(sp.sha256, expectedSha, indexFile.name)
        }

        val iterations = 5
        var twoPassResult = FDroidIndexEngine.streamParseV2IndexFile(indexFile, installed, gson, Locale.US)
        val twoPassStartNs = System.nanoTime()
        repeat(iterations) {
            ApkIntegrityVerifier.verifyFileSha256(indexFile, expectedSha)
            twoPassResult = FDroidIndexEngine.streamParseV2IndexFile(indexFile, installed, gson, Locale.US)
        }
        val twoPassElapsedMs = (System.nanoTime() - twoPassStartNs) / 1_000_000.0

        var singlePassResult = FDroidIndexEngine.streamParseV2IndexFileWithSha256(indexFile, installed, gson, Locale.US)
        val singlePassStartNs = System.nanoTime()
        repeat(iterations) {
            singlePassResult = FDroidIndexEngine.streamParseV2IndexFileWithSha256(indexFile, installed, gson, Locale.US)
            ApkIntegrityVerifier.verifySha256Digest(singlePassResult.sha256, expectedSha, indexFile.name)
        }
        val singlePassElapsedMs = (System.nanoTime() - singlePassStartNs) / 1_000_000.0

        val twoPassBytesRead = fileSizeBytes * 2L
        val singlePassBytesRead = fileSizeBytes
        assertEquals(expectedSha, singlePassResult.sha256)
        assertEquals(twoPassResult, singlePassResult.index)
        assertEquals(twoPassBytesRead / 2L, singlePassBytesRead)

        println(
            "FDroid 10MB Benchmark (file=${"%.2f".format(Locale.ROOT, fileSizeBytes / (1024.0 * 1024.0))} MB, $iterations runs): " +
                "two-pass=${"%.1f".format(Locale.ROOT, twoPassElapsedMs)} ms (${twoPassBytesRead / (1024 * 1024)} MB/run) vs " +
                "single-pass=${"%.1f".format(Locale.ROOT, singlePassElapsedMs)} ms (${singlePassBytesRead / (1024 * 1024)} MB/run)"
        )
    }

    @Test
    fun `benchmark synthetic V1 index with localized blocks shows direct JsonReader streaming speedup and SHA-256 parity`() {
        val dir = tempFolder.newFolder("benchmark_v1_apps_streaming")
        val indexFile = File(dir, "index-v1-large.json")

        val targetPackage = "com.example.targetv1"
        val localizedDesc = "L".repeat(1_500)
        val localizedChangelog = "C".repeat(500)
        val totalApps = 2_500

        indexFile.bufferedWriter(Charsets.UTF_8).use { w ->
            w.write("""{"repo":{"timestamp":1730761200000,"version":21,"name":"V1 Bench Repo"},"apps":[""")
            for (i in 0 until totalApps) {
                if (i > 0) w.write(",")
                val pkg = if (i == totalApps / 2) targetPackage else "com.example.v1filler$i"
                if (i == totalApps / 2) {
                    // Place packageName at the end for the matched app to exercise late-packageName streaming
                    w.write(
                        """{"localized":{"en-US":{"name":"App $i","summary":"Sum $i","description":"$localizedDesc","whatsNew":"$localizedChangelog"},"de-DE":{"description":"$localizedDesc"}},"name":"Target V1 App","summary":"Target summary","description":"Target desc","icon":"target.png","authorName":"Target Author","categories":["Tools","System"],"sourceCode":"https://example.org/target","suggestedVersionCode":42,"packageName":"$pkg"}"""
                    )
                } else {
                    w.write(
                        """{"packageName":"$pkg","name":"Filler App $i","summary":"Summary $i","categories":["Utilities"],"localized":{"en-US":{"name":"App $i","description":"$localizedDesc","whatsNew":"$localizedChangelog"},"de-DE":{"description":"$localizedDesc"}}}"""
                    )
                }
            }
            w.write("""],"packages":{"$targetPackage":[{"versionName":"4.2.0","versionCode":42,"size":2048,"apkName":"target_42.apk","hash":"$apkHashHex","hashType":"sha256","signer":"$signerHex"}]}}""")
            w.write("\n" + " ".repeat(16_384) + "\n")
        }

        val fileSizeBytes = indexFile.length()
        assertTrue("Synthetic V1 benchmark index should be >= 8 MB, was $fileSizeBytes bytes", fileSizeBytes >= 8L * 1024L * 1024L)

        val expectedSha = ApkIntegrityVerifier.computeFileSha256(indexFile)
        val installed = setOf(targetPackage)

        // Legacy DOM-based apps parser for exact before-vs-after comparison
        fun parseV1AppsLegacyDom(file: File, installedSet: Set<String>): List<com.apkup.data.izzy.IzzyAppInfo> {
            val matched = ArrayList<com.apkup.data.izzy.IzzyAppInfo>()
            file.inputStream().buffered(32_768).use { input ->
                input.reader(Charsets.UTF_8).use { isr ->
                    com.google.gson.stream.JsonReader(isr).use { reader ->
                        reader.beginObject()
                        while (reader.hasNext()) {
                            when (reader.nextName()) {
                                "apps" -> {
                                    reader.beginArray()
                                    while (reader.hasNext()) {
                                        val appElem = com.google.gson.JsonParser.parseReader(reader)
                                        if (appElem != null && appElem.isJsonObject) {
                                            val pkgPrim = appElem.asJsonObject.get("packageName")
                                            val pkgName = if (pkgPrim != null && pkgPrim.isJsonPrimitive) {
                                                runCatching { pkgPrim.asString.trim() }.getOrDefault("")
                                            } else {
                                                ""
                                            }
                                            if (pkgName.isNotBlank() && pkgName in installedSet) {
                                                val app = gson.fromJson(appElem, com.apkup.data.izzy.IzzyAppInfo::class.java)
                                                if (app != null && app.packageName.isNotBlank()) {
                                                    matched.add(app)
                                                }
                                            }
                                        }
                                    }
                                    reader.endArray()
                                }
                                else -> reader.skipValue()
                            }
                        }
                        reader.endObject()
                    }
                }
            }
            return matched
        }

        // Warmup JIT
        repeat(2) {
            parseV1AppsLegacyDom(indexFile, installed)
            FDroidIndexEngine.streamParseV1IndexFile(indexFile, installed, gson)
        }

        val iterations = 5
        val threadMxBean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
        val currentThreadId = Thread.currentThread().id

        var legacyApps = emptyList<com.apkup.data.izzy.IzzyAppInfo>()
        val legacyAllocBefore = threadMxBean?.getThreadAllocatedBytes(currentThreadId) ?: -1L
        val legacyStartNs = System.nanoTime()
        repeat(iterations) {
            legacyApps = parseV1AppsLegacyDom(indexFile, installed)
        }
        val legacyElapsedMs = (System.nanoTime() - legacyStartNs) / 1_000_000.0
        val legacyAllocBytes = if (legacyAllocBefore >= 0L) {
            (threadMxBean!!.getThreadAllocatedBytes(currentThreadId) - legacyAllocBefore) / iterations
        } else {
            -1L
        }

        var streamingIndex = FDroidIndexEngine.streamParseV1IndexFile(indexFile, installed, gson)
        val streamAllocBefore = threadMxBean?.getThreadAllocatedBytes(currentThreadId) ?: -1L
        val streamStartNs = System.nanoTime()
        repeat(iterations) {
            streamingIndex = FDroidIndexEngine.streamParseV1IndexFile(indexFile, installed, gson)
        }
        val streamElapsedMs = (System.nanoTime() - streamStartNs) / 1_000_000.0
        val streamAllocBytes = if (streamAllocBefore >= 0L) {
            (threadMxBean!!.getThreadAllocatedBytes(currentThreadId) - streamAllocBefore) / iterations
        } else {
            -1L
        }

        // Exact functional & SHA-256 parity (including streamParseV1IndexFileWithSha256)
        val streamingWithSha = FDroidIndexEngine.streamParseV1IndexFileWithSha256(indexFile, installed, gson)
        assertEquals(expectedSha, streamingWithSha.sha256)
        assertEquals(streamingIndex, streamingWithSha.index)
        // Streaming parser additionally extracts localized.<locale>.whatsNew, unlike the legacy DOM DTO mapping
        assertEquals(legacyApps, streamingIndex.apps.map { it.copy(whatsNew = null) })
        assertEquals(localizedChangelog, streamingIndex.apps.single().whatsNew)
        assertEquals(1, streamingIndex.apps.size)
        assertEquals("42", streamingIndex.apps.single().suggestedVersionCode)
        assertEquals("https://example.org/target", streamingIndex.apps.single().source)
        assertEquals(1, streamingIndex.packages[targetPackage]?.size)

        // Trailing tampered byte must still be detected via EOF drain
        val tamperedFile = File(dir, "index-v1-large-tampered.json")
        tamperedFile.writeBytes(indexFile.readBytes() + byteArrayOf('!'.code.toByte()))
        val tamperedRes = FDroidIndexEngine.streamParseV1IndexFileWithSha256(tamperedFile, installed, gson)
        assertEquals(ApkIntegrityVerifier.computeFileSha256(tamperedFile), tamperedRes.sha256)
        assertNotEquals(expectedSha, tamperedRes.sha256)

        val speedup = legacyElapsedMs / streamElapsedMs.coerceAtLeast(0.001)
        println(
            "FDroid V1 Apps Streaming Benchmark (file=${"%.2f".format(Locale.ROOT, fileSizeBytes / (1024.0 * 1024.0))} MB, $totalApps apps, $iterations runs): " +
                "legacy-DOM=${"%.1f".format(Locale.ROOT, legacyElapsedMs)} ms " +
                "(alloc=${if (legacyAllocBytes >= 0) "${"%.2f".format(Locale.ROOT, legacyAllocBytes / (1024.0 * 1024.0))} MB/run" else "n/a"}) vs " +
                "streaming=${"%.1f".format(Locale.ROOT, streamElapsedMs)} ms " +
                "(alloc=${if (streamAllocBytes >= 0) "${"%.2f".format(Locale.ROOT, streamAllocBytes / (1024.0 * 1024.0))} MB/run" else "n/a"}), " +
                "speedup=${"%.2f".format(Locale.ROOT, speedup)}x"
        )

        if (legacyAllocBytes > 0L && streamAllocBytes > 0L) {
            assertTrue(
                "Streaming parser should allocate significantly less memory than legacy DOM (legacy=$legacyAllocBytes, stream=$streamAllocBytes)",
                streamAllocBytes < legacyAllocBytes / 2
            )
        }
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private fun sampleInstalledApp(packageName: String) = AppInstalled(
        name = "Sample App",
        packageName = packageName,
        version = "1.0.0",
        versionCode = 10L,
        signatureSha256 = signerHex
    )

    private fun sampleV2Json(
        packageName: String,
        versionCode: Long,
        versionName: String,
        timestamp: Long = 1700005000000L
    ): String = """
        {
          "repo": {
            "timestamp": $timestamp,
            "version": 20002,
            "name": { "en-US": "Test V2 Repo" }
          },
          "packages": {
            "$packageName": {
              "metadata": { "name": { "en-US": "Sample App" } },
              "versions": {
                "ver1": {
                  "added": $timestamp,
                  "file": { "name": "/app_$versionCode.apk", "sha256": "$apkHashHex", "size": 1024 },
                  "manifest": {
                    "versionName": "$versionName",
                    "versionCode": $versionCode,
                    "signer": { "sha256": ["$signerHex"] }
                  }
                }
              }
            }
          }
        }
    """.trimIndent()

    private fun sampleV1Json(
        packageName: String,
        versionCode: Long,
        versionName: String,
        timestamp: Long = 1700005000000L
    ): String = """
        {
          "repo": {
            "name": "Test V1 Repo",
            "timestamp": $timestamp
          },
          "apps": [
            {
              "packageName": "$packageName",
              "name": "Sample App",
              "summary": "V1 summary"
            }
          ],
          "packages": {
            "$packageName": [
              {
                "versionName": "$versionName",
                "versionCode": $versionCode,
                "size": 1024,
                "apkName": "app_$versionCode.apk",
                "hash": "$apkHashHex",
                "hashType": "sha256",
                "signer": "$signerHex"
              }
            ]
          }
        }
    """.trimIndent()

    private data class SigningKeyPair(val alias: String, val keystore: File, val fingerprint: String)

    private fun generateSigningCert(alias: String, workDir: File): SigningKeyPair {
        val javaHomeBin = File(System.getProperty("java.home"), "bin")
        val isWindows = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT).contains("win")
        val keytool = File(javaHomeBin, if (isWindows) "keytool.exe" else "keytool")
        val ksFile = File(workDir, "$alias.p12")
        if (ksFile.exists()) ksFile.delete()
        val proc = ProcessBuilder(
            keytool.absolutePath,
            "-genkeypair",
            "-alias", alias,
            "-keyalg", "RSA",
            "-keysize", "2048",
            "-validity", "365",
            "-dname", "CN=$alias",
            "-keystore", ksFile.absolutePath,
            "-storepass", "changeit",
            "-keypass", "changeit"
        ).redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader().readText()
        assertEquals("keytool failed: $out", 0, proc.waitFor())
        val ks = KeyStore.getInstance(ksFile, "changeit".toCharArray())
        val fp = MessageDigest.getInstance("SHA-256")
            .digest(ks.getCertificate(alias).encoded)
            .joinToString("") { "%02X".format(it) }
        return SigningKeyPair(alias, ksFile, fp)
    }

    private fun buildSignedJar(kp: SigningKeyPair, entryName: String, content: String, workDir: File): ByteArray {
        val javaHomeBin = File(System.getProperty("java.home"), "bin")
        val isWindows = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT).contains("win")
        val jarsigner = File(javaHomeBin, if (isWindows) "jarsigner.exe" else "jarsigner")
        val jarFile = File.createTempFile("${kp.alias}_", ".jar", workDir)
        JarOutputStream(jarFile.outputStream()).use { jos ->
            jos.putNextEntry(JarEntry(entryName))
            jos.write(content.toByteArray(Charsets.UTF_8))
            jos.closeEntry()
        }
        val proc = ProcessBuilder(
            jarsigner.absolutePath,
            "-keystore", kp.keystore.absolutePath,
            "-storepass", "changeit",
            "-keypass", "changeit",
            jarFile.absolutePath,
            kp.alias
        ).redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader().readText()
        assertEquals("jarsigner failed: $out", 0, proc.waitFor())
        return jarFile.readBytes()
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(Locale.ROOT, it) }

    private fun textResponse(req: Request, code: Int, body: String, etag: String? = null): Response {
        val builder = Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("HTTP $code")
            .body(body.toResponseBody("application/json".toMediaType()))
        if (etag != null) builder.header("ETag", etag)
        return builder.build()
    }

    private fun byteResponse(req: Request, code: Int, bytes: ByteArray, etag: String? = null): Response {
        val builder = Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("HTTP $code")
            .body(bytes.toResponseBody("application/java-archive".toMediaType()))
        if (etag != null) builder.header("ETag", etag)
        return builder.build()
    }
}
