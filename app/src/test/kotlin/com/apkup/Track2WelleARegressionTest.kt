package com.apkup

import com.apkup.automation.ApkUpAutomationContract
import com.apkup.automation.ApkUpAutomationReceiver
import com.apkup.automation.AutomationInstallPreflight
import com.apkup.automation.InstallPreflightResult
import com.apkup.data.starred.DiscoveryEvidenceTier
import com.apkup.data.starred.StarredForge
import com.apkup.data.starred.StarredReposManager
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.InstallRecoveryAction
import com.apkup.data.ui.classifyThrowableFailureReason
import com.apkup.data.ui.resolveAutomationFailureReason
import com.apkup.data.ui.resolveDirectRecoveryActions
import com.apkup.util.Downloader
import com.apkup.util.PlayIntegrityProtectionDetector
import com.apkup.util.ProcessRootShellExecutor
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class Track2WelleARegressionTest {

    @Test
    fun `#15 classifyThrowableFailureReason maps install-phase timeouts to INSTALL_TIMEOUT and skips network heuristics`() {
        assertEquals(
            InstallFailureReason.INSTALL_TIMEOUT,
            classifyThrowableFailureReason(InterruptedIOException("session timed out"), isInstallPhase = true)
        )
        assertEquals(
            InstallFailureReason.INSTALL_TIMEOUT,
            classifyThrowableFailureReason(TimeoutException("install wait timeout"), isInstallPhase = true)
        )
        assertEquals(
            InstallFailureReason.INSTALL_TIMEOUT,
            classifyThrowableFailureReason(
                IOException("wrapper", InterruptedIOException("local ipc")),
                isInstallPhase = true
            )
        )
        assertEquals(
            InstallFailureReason.SESSION_ERROR,
            classifyThrowableFailureReason(IOException("network offline connection refused"), isInstallPhase = true)
        )
        assertEquals(
            InstallFailureReason.NETWORK_OFFLINE,
            classifyThrowableFailureReason(InterruptedIOException("socket timed out"), isInstallPhase = false)
        )
        assertEquals(
            InstallFailureReason.NETWORK_OFFLINE,
            classifyThrowableFailureReason(IOException("network unreachable"), isInstallPhase = false)
        )
    }

    @Test
    fun `#16 resolveAutomationFailureReason distinguishes Play Store origin from Play Integrity and generic DENIED`() {
        assertEquals(
            InstallFailureReason.PLAY_ORIGIN_FALLBACK_BLOCKED,
            resolveAutomationFailureReason(
                status = "DENIED",
                message = "Updating Google Play app com.example.bank via standard installer would overwrite its Play Store origin."
            )
        )
        assertEquals(
            InstallFailureReason.PLAY_INTEGRITY_PROTECTED,
            resolveAutomationFailureReason(
                status = "DENIED",
                message = "Blocked by Play Integrity (Pairip) even with Play Store origin"
            )
        )
        assertEquals(
            InstallFailureReason.INSTALL_BLOCKED,
            resolveAutomationFailureReason(
                status = "DENIED",
                message = "Updates for com.example.app are ignored by user settings."
            )
        )
    }

    @Test
    fun `#17 broadcast preflight budget exceeds root probe timeout and falls back cleanly on single installs`() = runTest {
        val rootProbeMs = ProcessRootShellExecutor.DEFAULT_PROBE_TIMEOUT_SECONDS * 1_000L
        assertTrue(ApkUpAutomationReceiver.SILENT_CHECK_TIMEOUT_MS > rootProbeMs)
        assertTrue(ApkUpAutomationReceiver.PREFLIGHT_TIMEOUT_MS > ApkUpAutomationReceiver.SILENT_CHECK_TIMEOUT_MS)
        assertTrue(ApkUpAutomationReceiver.BROADCAST_FINISH_TIMEOUT_MS > ApkUpAutomationReceiver.PREFLIGHT_TIMEOUT_MS)

        // Delayed 3s root probe succeeds within budget
        val slowReadyPreflight = AutomationInstallPreflight(
            canRequestPackageInstallsProvider = { true },
            isSilentInstallerConfiguredProvider = { true },
            isSilentInstallerReadyProvider = {
                delay(3_000L)
                true
            }
        )
        val singleReady = ApkUpAutomationReceiver.runInstallPreflight(
            action = ApkUpAutomationContract.ACTION_INSTALL_UPDATE,
            preflight = slowReadyPreflight
        )
        assertTrue(singleReady is InstallPreflightResult.ReadySilent)

        // Hanging silent check falls back to standard installer for single update when permitted
        val hangingWithPerm = AutomationInstallPreflight(
            canRequestPackageInstallsProvider = { true },
            isSilentInstallerConfiguredProvider = { true },
            isSilentInstallerReadyProvider = {
                delay(10_000L)
                true
            }
        )
        val singleFallback = ApkUpAutomationReceiver.runInstallPreflight(
            action = ApkUpAutomationContract.ACTION_INSTALL_UPDATE,
            preflight = hangingWithPerm
        )
        assertTrue(singleFallback is InstallPreflightResult.ReadyWithUserConfirmation)
        assertTrue((singleFallback as InstallPreflightResult.ReadyWithUserConfirmation).silentInstallerConfiguredOffline)

        // Hanging silent check returns PermissionRequired for single update without permission
        val hangingNoPerm = AutomationInstallPreflight(
            canRequestPackageInstallsProvider = { false },
            isSilentInstallerConfiguredProvider = { true },
            isSilentInstallerReadyProvider = {
                delay(10_000L)
                true
            }
        )
        val singleDenied = ApkUpAutomationReceiver.runInstallPreflight(
            action = ApkUpAutomationContract.ACTION_INSTALL_UPDATE,
            preflight = hangingNoPerm
        )
        assertTrue(singleDenied is InstallPreflightResult.PermissionRequired)

        // Batch install remains strictly fail-closed
        val batchDenied = ApkUpAutomationReceiver.runInstallPreflight(
            action = ApkUpAutomationContract.ACTION_INSTALL_ALL_UPDATES,
            preflight = hangingWithPerm
        )
        assertTrue(batchDenied is InstallPreflightResult.SilentInstallerNotReady)
    }

    @Test
    fun `#21 resolveDirectRecoveryActions exposes OPEN_INSTALLER_SETTINGS for LOW_TARGET_SDK_BLOCKED`() {
        assertEquals(
            listOf(InstallRecoveryAction.OPEN_INSTALLER_SETTINGS),
            resolveDirectRecoveryActions(InstallFailureReason.LOW_TARGET_SDK_BLOCKED)
        )
    }

    @Test
    fun `#27 allocation-free isPairipEntryName handles slashes backslashes and case`() {
        assertTrue(PlayIntegrityProtectionDetector.isPairipEntryName("lib/arm64-v8a/libpairipcore.so"))
        assertTrue(PlayIntegrityProtectionDetector.isPairipEntryName("/LIB\\ARM64-V8A\\LibPairipCore.SO"))
        assertTrue(PlayIntegrityProtectionDetector.isPairipEntryName("///libpairipcore.so"))
        assertTrue(PlayIntegrityProtectionDetector.isPairipEntryName("assets/pairip/config.bin"))
        assertTrue(PlayIntegrityProtectionDetector.isPairipEntryName("\\ASSETS\\PAIRIP\\x"))
        assertFalse(PlayIntegrityProtectionDetector.isPairipEntryName(""))
        assertFalse(PlayIntegrityProtectionDetector.isPairipEntryName("///"))
        assertFalse(PlayIntegrityProtectionDetector.isPairipEntryName("lib/arm64-v8a/mylibpairipcore.so"))
        assertFalse(PlayIntegrityProtectionDetector.isPairipEntryName("assets/pairip_other/file.txt"))
    }

    @Test
    fun `#28 Downloader downloadRequest enforces CacheControl noStore`() {
        val client = OkHttpClient()
        val downloader = Downloader(client = client, auroraClient = client)
        val req = downloader.downloadRequest("https://example.com/app.apk", tag = "test")
        assertTrue("downloadRequest must set noStore CacheControl", req.cacheControl.noStore)
    }

    @Test
    fun `#29 StarredReposManager runs Stage 3 before Stage 2 and short-circuits Stage 2 on HTTP 429`() = runBlocking {
        // 1. Stage 3 short-circuits Stage 2 completely (0 /contents/ calls)
        val axmlBytes = buildMinimalBinaryManifest("com.example.stage3first")
        val apkZipBytes = ByteArrayOutputStream().also { baos ->
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write(axmlBytes)
                zos.closeEntry()
            }
        }.toByteArray()
        val contentsCalls = AtomicInteger(0)
        val stage3Client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                if (path.contains("/contents/")) {
                    contentsCalls.incrementAndGet()
                }
                if (path == "/dl/app.apk") {
                    val range = req.header("Range").orEmpty()
                    val (start, end) = if (range.startsWith("bytes=-")) {
                        val suffix = range.removePrefix("bytes=-").toInt()
                        (apkZipBytes.size - suffix).coerceAtLeast(0) to (apkZipBytes.size - 1)
                    } else {
                        val parts = range.removePrefix("bytes=").split("-")
                        parts[0].toInt() to parts[1].toInt().coerceAtMost(apkZipBytes.size - 1)
                    }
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
                    "/repos/Org/Stage3First/releases/latest" ->
                        200 to """{"tag_name":"v1.0","assets":[{"name":"release.apk","browser_download_url":"http://localhost:8080/dl/app.apk"}]}"""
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

        val stage3Res = StarredReposManager.probeApkReleaseAndPackageIdForTest(
            okHttpClient = stage3Client,
            forge = StarredForge.GITHUB,
            fullSlug = "Org/Stage3First",
            detectPackageId = true,
            baseApiUrlOverride = "http://localhost:8080"
        )
        assertTrue(stage3Res.hasApkRelease)
        assertEquals("com.example.stage3first", stage3Res.detectedPackageId)
        assertEquals(DiscoveryEvidenceTier.EXACT_PACKAGE_ID, stage3Res.evidenceTier)
        assertEquals("Stage 2 /contents/ must not be queried when Stage 3 succeeds", 0, contentsCalls.get())

        // 2. HTTP 429 on first Stage 2 call immediately stops further Stage 2 requests
        val rateLimitContentsCalls = AtomicInteger(0)
        val rateLimitedClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                if (path == "/repos/Org/RateLimited/releases/latest") {
                    return@Interceptor Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("""{"tag_name":"v1.0","assets":[{"name":"release.apk"}]}""".toResponseBody("application/json".toMediaType()))
                        .build()
                }
                if (path.contains("/contents/")) {
                    rateLimitContentsCalls.incrementAndGet()
                    return@Interceptor Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(429)
                        .message("Too Many Requests")
                        .header("x-ratelimit-remaining", "0")
                        .body("{}".toResponseBody("application/json".toMediaType()))
                        .build()
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(404)
                    .message("Not Found")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val rlRes = StarredReposManager.probeApkReleaseAndPackageIdForTest(
            okHttpClient = rateLimitedClient,
            forge = StarredForge.GITHUB,
            fullSlug = "Org/RateLimited",
            detectPackageId = true,
            baseApiUrlOverride = "http://localhost:8080"
        )
        assertTrue(rlRes.hasApkRelease)
        assertNull(rlRes.detectedPackageId)
        assertEquals("HTTP 429 on first Stage 2 file must short-circuit all subsequent requests", 1, rateLimitContentsCalls.get())
    }

    private fun buildMinimalBinaryManifest(packageName: String): ByteArray {
        val strings = listOf("manifest", "package", packageName)
        val stringData = ByteArrayOutputStream()
        val offsets = IntArray(strings.size)
        for ((idx, s) in strings.withIndex()) {
            offsets[idx] = stringData.size()
            stringData.write(s.length and 0xFF)
            stringData.write((s.length ushr 8) and 0xFF)
            for (ch in s) {
                stringData.write(ch.code and 0xFF)
                stringData.write((ch.code ushr 8) and 0xFF)
            }
            stringData.write(0)
            stringData.write(0)
        }
        while (stringData.size() % 4 != 0) stringData.write(0)

        val spHeaderSize = 28
        val spOffsetsSize = strings.size * 4
        val spStringsStart = spHeaderSize + spOffsetsSize
        val spChunkSize = spStringsStart + stringData.size()
        val spBuf = ByteBuffer.allocate(spChunkSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0001) // RES_STRING_POOL_TYPE
            putShort(spHeaderSize.toShort())
            putInt(spChunkSize)
            putInt(strings.size)
            putInt(0) // styleCount
            putInt(0) // flags (UTF-16)
            putInt(spStringsStart)
            putInt(0) // stylesStart
            for (off in offsets) putInt(off)
            put(stringData.toByteArray())
        }.array()

        val startElemChunkSize = 36 + 20 // header(16) + ext(20) + 1 attr(20)
        val startElemBuf = ByteBuffer.allocate(startElemChunkSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0102) // RES_XML_START_ELEMENT_TYPE
            putShort(16)
            putInt(startElemChunkSize)
            putInt(1) // lineNumber
            putInt(-1) // comment
            putInt(-1) // ns
            putInt(0) // name = "manifest"
            putShort(20) // attributeStart
            putShort(20) // attributeSize
            putShort(1) // attributeCount
            putShort(0); putShort(0); putShort(0)
            // Attr 0: package = packageName
            putInt(-1) // ns
            putInt(1) // name = "package"
            putInt(2) // rawValue = packageName
            putShort(8) // size
            put(0) // res0
            put(0x03) // TYPE_STRING
            putInt(2) // data = string index 2
        }.array()

        val totalSize = 8 + spBuf.size + startElemBuf.size
        return ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0003) // RES_XML_TYPE
            putShort(8)
            putInt(totalSize)
            put(spBuf)
            put(startElemBuf)
        }.array()
    }
}
