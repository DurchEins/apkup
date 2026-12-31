package com.apkup.data.starred

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ApkManifestRangeReaderTest {

    @Test
    fun `readPackageIdFromRemoteApk performs separate Range requests for Central Directory and Local File Header on large STORED APK`() = runBlocking {
        val apkBytes = buildLargeApk(
            packageName = "org.example.multirange",
            manifestStored = false,
            storedPayloadBytes = 80_000,
            extraDummyEntries = 20,
            eocdCommentLength = 65_000
        )
        assertTrue("APK must exceed 64 KiB tail window", apkBytes.size > 65_536)

        val recordedRanges = mutableListOf<String>()
        val client = buildRangeClient(apkBytes) { method, range ->
            if (method == "GET" && range != null) {
                recordedRanges.add(range)
            }
        }

        val packageId = ApkManifestRangeReader.readPackageIdFromRemoteApk(
            okHttpClient = client,
            apkUrl = "http://localhost:8080/dl/multi-range.apk",
            allowLoopbackForTest = true
        )

        assertEquals("org.example.multirange", packageId)
        assertEquals(
            "Expected 3 GET Range requests: tail, Central Directory, and Local File Header (got $recordedRanges)",
            3,
            recordedRanges.size
        )
        // 1st range: tail (last 65_557 bytes = 22B EOCD + 65_535B max ZIP comment)
        val expectedTailStart = apkBytes.size - 65_557
        assertEquals("bytes=$expectedTailStart-${apkBytes.size - 1}", recordedRanges[0])
        // 2nd range: Central Directory (starts before tailStart)
        val cdStart = recordedRanges[1].removePrefix("bytes=").substringBefore("-").toInt()
        assertTrue("CD range should start before tail window", cdStart < expectedTailStart)
        // 3rd range: Local File Header for AndroidManifest.xml (at offset 0)
        assertTrue("LFH range should start at offset 0, got ${recordedRanges[2]}", recordedRanges[2].startsWith("bytes=0-"))
    }

    @Test
    fun `readPackageIdFromRemoteApk reads uncompressed STORED AndroidManifest in large APK`() = runBlocking {
        val apkBytes = buildLargeApk(
            packageName = "org.example.stored.manifest",
            manifestStored = true,
            storedPayloadBytes = 80_000
        )
        assertTrue("APK must exceed 64 KiB tail window", apkBytes.size > 65_536)

        val recordedRanges = mutableListOf<String>()
        val client = buildRangeClient(apkBytes) { method, range ->
            if (method == "GET" && range != null) {
                recordedRanges.add(range)
            }
        }

        val packageId = ApkManifestRangeReader.readPackageIdFromRemoteApk(
            okHttpClient = client,
            apkUrl = "http://localhost:8080/dl/stored-manifest.apk",
            allowLoopbackForTest = true
        )

        assertEquals("org.example.stored.manifest", packageId)
        assertTrue("Expected tail + separate LFH range request, got $recordedRanges", recordedRanges.size >= 2)
        assertTrue(recordedRanges.last().startsWith("bytes=0-"))
    }

    @Test
    fun `readPackageIdFromRemoteApk retries with HEAD and explicit range after HTTP 501 on suffix range`() = runBlocking {
        verifySuffixRetryFlow(suffixFailureCode = 501, expectedPackage = "org.example.retry501")
    }

    @Test
    fun `readPackageIdFromRemoteApk retries with HEAD and explicit range after HTTP 416 on suffix range`() = runBlocking {
        verifySuffixRetryFlow(suffixFailureCode = 416, expectedPackage = "org.example.retry416")
    }

    @Test
    fun `readPackageIdFromRemoteApk returns null when 501 retry HEAD also fails`() = runBlocking {
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val code = if (req.method == "HEAD") 405 else 501
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("Unsupported")
                    .body(ByteArray(0).toResponseBody("application/octet-stream".toMediaType()))
                    .build()
            })
            .build()

        val result = ApkManifestRangeReader.readPackageIdFromRemoteApk(
            okHttpClient = client,
            apkUrl = "http://localhost:8080/dl/retry-fail.apk",
            allowLoopbackForTest = true
        )
        assertNull(result)
    }

    @Test
    fun `readPackageIdFromRemoteApk handles HTTP 200 fallback within cap and rejects oversized HTTP 200 response`() = runBlocking {
        // Case A: Small APK (<= 65_536 bytes) returned with HTTP 200 instead of 206
        val smallApk = buildLargeApk(
            packageName = "org.example.http200.small",
            manifestStored = false,
            storedPayloadBytes = 4_096
        )
        assertTrue(smallApk.size <= 65_536)

        val smallClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                if (req.method == "HEAD") {
                    return@Interceptor Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(405)
                        .message("Method Not Allowed")
                        .body(ByteArray(0).toResponseBody("application/octet-stream".toMediaType()))
                        .build()
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(smallApk.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                    .build()
            })
            .build()

        assertEquals(
            "org.example.http200.small",
            ApkManifestRangeReader.readPackageIdFromRemoteApk(
                okHttpClient = smallClient,
                apkUrl = "http://localhost:8080/dl/small-200.apk",
                allowLoopbackForTest = true
            )
        )

        // Case B: Oversized APK (> 65_536 bytes) returned with HTTP 200 triggers readBytesCapped cap -> null
        val oversizedApk = buildLargeApk(
            packageName = "org.example.http200.large",
            manifestStored = false,
            storedPayloadBytes = 80_000
        )
        assertTrue(oversizedApk.size > 65_536)

        val oversizedClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                if (req.method == "HEAD") {
                    return@Interceptor Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(405)
                        .message("Method Not Allowed")
                        .body(ByteArray(0).toResponseBody("application/octet-stream".toMediaType()))
                        .build()
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(oversizedApk.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                    .build()
            })
            .build()

        assertNull(
            ApkManifestRangeReader.readPackageIdFromRemoteApk(
                okHttpClient = oversizedClient,
                apkUrl = "http://localhost:8080/dl/large-200.apk",
                allowLoopbackForTest = true
            )
        )
    }

    @Test
    fun `readPackageIdFromRemoteApk rejects zip-bomb manifest via inflateBounded when CD uncompressedSize is spoofed`() = runBlocking {
        // 600_000 zero bytes compress to ~600 bytes with DEFLATE, exceeding MAX_MANIFEST_UNCOMPRESSED_BYTES (524_288)
        val bombManifest = ByteArray(600_000)
        val rawApk = ByteArrayOutputStream().also { baos ->
            ZipOutputStream(baos).use { zos ->
                zos.setLevel(9)
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write(bombManifest)
                zos.closeEntry()
            }
        }.toByteArray()

        // Patch Central Directory uncompressedSize for AndroidManifest.xml to 128 so pre-check passes
        // and inflateBounded's output cap is exercised directly.
        val patchedApk = patchCentralDirectoryUncompressedSize(
            zipBytes = rawApk,
            targetEntryName = "AndroidManifest.xml",
            spoofedUncompressedSize = 128
        )

        val client = buildRangeClient(patchedApk)
        val result = ApkManifestRangeReader.readPackageIdFromRemoteApk(
            okHttpClient = client,
            apkUrl = "http://localhost:8080/dl/zip-bomb.apk",
            allowLoopbackForTest = true
        )
        assertNull("Zip-bomb manifest exceeding 524_288 inflated bytes must be rejected", result)
    }

    private suspend fun verifySuffixRetryFlow(suffixFailureCode: Int, expectedPackage: String) {
        val apkBytes = buildLargeApk(
            packageName = expectedPackage,
            manifestStored = false,
            storedPayloadBytes = 80_000
        )
        var headCalls = 0
        val requestLog = mutableListOf<String>()

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val range = req.header("Range")
                requestLog.add("${req.method}:${range.orEmpty()}")

                if (req.method == "HEAD") {
                    headCalls++
                    return@Interceptor if (headCalls == 1) {
                        // First HEAD omits Content-Length -> forces suffix range probe bytes=-65536
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(405)
                            .message("Method Not Allowed")
                            .body(ByteArray(0).toResponseBody("application/octet-stream".toMediaType()))
                            .build()
                    } else {
                        // Retry HEAD succeeds with Content-Length
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .header("Content-Length", apkBytes.size.toString())
                            .body(ByteArray(0).toResponseBody("application/octet-stream".toMediaType()))
                            .build()
                    }
                }

                if (range != null && range.startsWith("bytes=-")) {
                    return@Interceptor Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(suffixFailureCode)
                        .message("Suffix Range Rejected")
                        .body(ByteArray(0).toResponseBody("application/octet-stream".toMediaType()))
                        .build()
                }

                val (start, end) = parseByteRange(range.orEmpty(), apkBytes.size)
                val slice = apkBytes.copyOfRange(start, end + 1)
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(206)
                    .message("Partial Content")
                    .header("Content-Range", "bytes $start-$end/${apkBytes.size}")
                    .body(slice.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                    .build()
            })
            .build()

        val result = ApkManifestRangeReader.readPackageIdFromRemoteApk(
            okHttpClient = client,
            apkUrl = "http://localhost:8080/dl/retry-$suffixFailureCode.apk",
            allowLoopbackForTest = true
        )

        assertEquals(expectedPackage, result)
        assertEquals(2, headCalls)
        assertEquals("HEAD:", requestLog[0])
        assertEquals("GET:bytes=-65557", requestLog[1])
        assertEquals("HEAD:", requestLog[2])
        assertTrue(
            "Expected explicit tail range after retry HEAD, got ${requestLog[3]}",
            requestLog[3].startsWith("GET:bytes=${apkBytes.size - 65_557}-${apkBytes.size - 1}")
        )
    }

    private fun buildRangeClient(
        apkBytes: ByteArray,
        onRequest: (method: String, rangeHeader: String?) -> Unit = { _, _ -> }
    ): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(Interceptor { chain ->
            val req = chain.request()
            val range = req.header("Range")
            onRequest(req.method, range)

            if (req.method == "HEAD") {
                return@Interceptor Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Length", apkBytes.size.toString())
                    .body(ByteArray(0).toResponseBody("application/octet-stream".toMediaType()))
                    .build()
            }

            val (start, end) = parseByteRange(range.orEmpty(), apkBytes.size)
            val slice = apkBytes.copyOfRange(start, end + 1)
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(206)
                .message("Partial Content")
                .header("Content-Range", "bytes $start-$end/${apkBytes.size}")
                .body(slice.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                .build()
        })
        .build()

    private fun parseByteRange(rangeHeader: String, totalSize: Int): Pair<Int, Int> {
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

    @Test
    fun `readPackageIdFromRemoteApk fetches manifest payload via follow-up range for 16 KiB zipalign extra field`() = runBlocking {
        val extraLen = 16_384
        val apkBytes = buildLargeApk(
            packageName = "org.example.zipalign16k",
            manifestStored = false,
            storedPayloadBytes = 80_000,
            manifestExtraFieldLength = extraLen
        )
        assertTrue("APK must exceed 65_557 tail window", apkBytes.size > 65_557)

        val recordedRanges = mutableListOf<String>()
        val client = buildRangeClient(apkBytes) { method, range ->
            if (method == "GET" && range != null) {
                recordedRanges.add(range)
            }
        }

        val packageId = ApkManifestRangeReader.readPackageIdFromRemoteApk(
            okHttpClient = client,
            apkUrl = "http://localhost:8080/dl/zipalign-16k.apk",
            allowLoopbackForTest = true
        )

        assertEquals("org.example.zipalign16k", packageId)
        val expectedPayloadStart = 30 + "AndroidManifest.xml".length + extraLen
        assertTrue(
            "Expected follow-up range starting at $expectedPayloadStart, got $recordedRanges",
            recordedRanges.any { it.startsWith("bytes=$expectedPayloadStart-") }
        )
    }

    @Test
    fun `readPackageIdFromRemoteApk uses full tail buffer without truncating when large extra field fits inside tail`() = runBlocking {
        val extraLen = 4_096
        val apkBytes = buildLargeApk(
            packageName = "org.example.tail.largeextra",
            manifestStored = false,
            storedPayloadBytes = 2_048,
            manifestExtraFieldLength = extraLen
        )
        assertTrue("APK must fit within 65_557 tail window", apkBytes.size <= 65_557)

        val recordedRanges = mutableListOf<String>()
        val client = buildRangeClient(apkBytes) { method, range ->
            if (method == "GET" && range != null) {
                recordedRanges.add(range)
            }
        }

        val packageId = ApkManifestRangeReader.readPackageIdFromRemoteApk(
            okHttpClient = client,
            apkUrl = "http://localhost:8080/dl/tail-large-extra.apk",
            allowLoopbackForTest = true
        )

        assertEquals("org.example.tail.largeextra", packageId)
        assertEquals(
            "Expected only 1 tail GET request when full entry with large extra field is already in tail, got $recordedRanges",
            1,
            recordedRanges.size
        )
    }

    @Test
    fun `readPackageIdFromRemoteApk locates EOCD with maximum 65535-byte ZIP comment`() = runBlocking {
        val apkBytes = buildLargeApk(
            packageName = "org.example.maxcomment",
            manifestStored = false,
            storedPayloadBytes = 4_096,
            eocdCommentLength = 65_535
        )
        assertTrue("APK must exceed 65_557 bytes", apkBytes.size > 65_557)

        val client = buildRangeClient(apkBytes)
        val packageId = ApkManifestRangeReader.readPackageIdFromRemoteApk(
            okHttpClient = client,
            apkUrl = "http://localhost:8080/dl/max-comment.apk",
            allowLoopbackForTest = true
        )

        assertEquals("org.example.maxcomment", packageId)
    }

    private fun buildLargeApk(
        packageName: String,
        manifestStored: Boolean,
        storedPayloadBytes: Int,
        extraDummyEntries: Int = 0,
        eocdCommentLength: Int = 0,
        manifestExtraFieldLength: Int = 0
    ): ByteArray {
        val manifestBytes = buildMinimalBinaryManifest(packageName)
        val payload = ByteArray(storedPayloadBytes) { i -> ((i * 31 + 17) and 0xFF).toByte() }
        val manifestExtra = if (manifestExtraFieldLength >= 4) {
            ByteArray(manifestExtraFieldLength).also { arr ->
                val dataLen = manifestExtraFieldLength - 4
                arr[0] = 0xFE.toByte()
                arr[1] = 0xCA.toByte()
                arr[2] = (dataLen and 0xFF).toByte()
                arr[3] = ((dataLen ushr 8) and 0xFF).toByte()
            }
        } else {
            null
        }
        return ByteArrayOutputStream().also { baos ->
            ZipOutputStream(baos).use { zos ->
                if (eocdCommentLength > 0) {
                    zos.setComment("c".repeat(eocdCommentLength))
                }
                if (manifestStored) {
                    putStoredEntry(zos, "AndroidManifest.xml", manifestBytes, manifestExtra)
                } else {
                    val entry = ZipEntry("AndroidManifest.xml").apply {
                        if (manifestExtra != null) extra = manifestExtra
                    }
                    zos.putNextEntry(entry)
                    zos.write(manifestBytes)
                    zos.closeEntry()
                }
                putStoredEntry(zos, "classes.dex", payload)
                for (i in 0 until extraDummyEntries) {
                    val data = "entry-$i".toByteArray(Charsets.UTF_8)
                    putStoredEntry(zos, "res/raw/dummy_resource_padding_$i.bin", data)
                }
            }
        }.toByteArray()
    }

    private fun putStoredEntry(zos: ZipOutputStream, name: String, data: ByteArray, extraField: ByteArray? = null) {
        val crc = CRC32().apply { update(data) }.value
        val entry = ZipEntry(name).apply {
            method = ZipEntry.STORED
            size = data.size.toLong()
            compressedSize = data.size.toLong()
            this.crc = crc
            if (extraField != null) extra = extraField
        }
        zos.putNextEntry(entry)
        zos.write(data)
        zos.closeEntry()
    }

    private fun patchCentralDirectoryUncompressedSize(
        zipBytes: ByteArray,
        targetEntryName: String,
        spoofedUncompressedSize: Int
    ): ByteArray {
        val copy = zipBytes.copyOf()
        val buf = ByteBuffer.wrap(copy).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0..(copy.size - 46)) {
            if (buf.getInt(i) == 0x02014b50) {
                val nameLen = buf.getShort(i + 28).toInt() and 0xFFFF
                if (i + 46 + nameLen <= copy.size) {
                    val name = String(copy, i + 46, nameLen, Charsets.UTF_8)
                    if (name == targetEntryName) {
                        buf.putInt(i + 24, spoofedUncompressedSize)
                        return copy
                    }
                }
            }
        }
        error("Central directory entry '$targetEntryName' not found")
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
        buf.putShort(0x0003.toShort())
        buf.putShort(8.toShort())
        buf.putInt(totalSize)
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
        buf.putShort(0x0102.toShort())
        buf.putShort(16.toShort())
        buf.putInt(elemChunkSize)
        buf.putInt(1)
        buf.putInt(-1)
        buf.putInt(-1)
        buf.putInt(0)
        buf.putShort(20.toShort())
        buf.putShort(20.toShort())
        buf.putShort(1.toShort())
        buf.putShort(0.toShort())
        buf.putShort(0.toShort())
        buf.putShort(0.toShort())
        buf.putInt(-1)
        buf.putInt(1)
        buf.putInt(2)
        buf.putShort(8.toShort())
        buf.put(0.toByte())
        buf.put(0x03.toByte())
        buf.putInt(2)
        return buf.array()
    }

    private fun encodeUtf8PoolEntry(text: String): ByteArray {
        val utf8 = text.toByteArray(Charsets.UTF_8)
        return byteArrayOf(text.length.toByte(), utf8.size.toByte()) + utf8 + byteArrayOf(0)
    }
}
