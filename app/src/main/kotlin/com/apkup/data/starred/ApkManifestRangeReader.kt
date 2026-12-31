package com.apkup.data.starred

import com.apkup.BuildConfig
import com.apkup.repository.RepoHostValidator
import com.apkup.util.ApkIntegrityVerifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.Inflater

data class RemoteApkMetadata(
    val packageName: String? = null,
    val minSdkVersion: Int = 0,
    val targetSdkVersion: Int = 0,
    val bundledAbis: Set<String> = emptySet()
)

/**
 * Bounded, zero-token HTTP-Range ZIP + AXML reader that extracts the `manifest@package`,
 * `uses-sdk` bounds, and native ABI list directly from a remote `.apk` release asset
 * without downloading the entire file.
 */
object ApkManifestRangeReader {
    private const val MAX_TAIL_BYTES = 65_557L
    private const val MAX_CD_BYTES = 524_288L
    private const val MAX_MANIFEST_COMPRESSED_BYTES = 262_144L
    private const val MAX_MANIFEST_UNCOMPRESSED_BYTES = 524_288
    private const val MAX_LFH_PREFETCH_OVERHEAD = 286L // 30B header + initial prefetch for name/extra
    private const val MAX_LFH_NAME_LEN = 1024
    private const val MAX_LFH_EXTRA_LEN = 65_535
    private const val MAX_STRING_POOL_COUNT = 65_536
    private const val MAX_POOL_STRING_CHARS = 1024
    private const val MAX_REDIRECTS = 5

    private const val SIG_EOCD = 0x06054b50L
    private const val SIG_CEN = 0x02014b50L
    private const val SIG_LOC = 0x04034b50L
    private const val CHUNK_RES_XML_TYPE = 0x0003
    private const val CHUNK_RES_STRING_POOL_TYPE = 0x0001
    private const val CHUNK_RES_XML_RESOURCE_MAP_TYPE = 0x0180
    private const val CHUNK_RES_XML_START_ELEMENT_TYPE = 0x0102
    private const val TYPE_STRING = 0x03
    private const val TYPE_INT_DEC = 0x10
    private const val TYPE_INT_HEX = 0x11
    private const val ATTR_RES_MIN_SDK_VERSION = 0x0101020c
    private const val ATTR_RES_TARGET_SDK_VERSION = 0x01010270

    private val CONTENT_RANGE_REGEX = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)

    suspend fun readPackageIdFromRemoteApk(
        okHttpClient: OkHttpClient,
        apkUrl: String,
        allowLoopbackForTest: Boolean = false
    ): String? = readRemoteApkMetadata(
        okHttpClient = okHttpClient,
        apkUrl = apkUrl,
        allowLoopbackForTest = allowLoopbackForTest,
        requirePartialContent = false
    )?.packageName

    suspend fun readRemoteApkMetadata(
        okHttpClient: OkHttpClient,
        apkUrl: String,
        allowLoopbackForTest: Boolean = false,
        requirePartialContent: Boolean = false
    ): RemoteApkMetadata? = withContext(Dispatchers.IO) {
        val parsed = apkUrl.trim().toHttpUrlOrNull() ?: return@withContext null
        if (!isAllowedApkUrl(parsed, allowLoopbackForTest)) return@withContext null

        val headProbe = probeApkHead(
            okHttpClient = okHttpClient,
            url = parsed,
            allowLoopbackForTest = allowLoopbackForTest
        )
        var targetUrl = headProbe?.finalUrl ?: parsed
        val tailResult = if (headProbe?.contentLength != null && headProbe.contentLength > 0L) {
            val total = headProbe.contentLength
            val start = maxOf(0L, total - MAX_TAIL_BYTES)
            val end = total - 1L
            fetchRangeAttempt(
                okHttpClient = okHttpClient,
                url = targetUrl,
                rangeHeader = "bytes=$start-$end",
                maxBytes = MAX_TAIL_BYTES,
                allowLoopbackForTest = allowLoopbackForTest,
                requirePartialContent = requirePartialContent
            ).result
        } else {
            val suffixAttempt = fetchRangeAttempt(
                okHttpClient = okHttpClient,
                url = targetUrl,
                rangeHeader = "bytes=-$MAX_TAIL_BYTES",
                maxBytes = MAX_TAIL_BYTES,
                allowLoopbackForTest = allowLoopbackForTest,
                requirePartialContent = requirePartialContent
            )
            if (suffixAttempt.result != null) {
                suffixAttempt.result
            } else if (suffixAttempt.statusCode == 501 || suffixAttempt.statusCode == 416) {
                val retryHead = probeApkHead(
                    okHttpClient = okHttpClient,
                    url = suffixAttempt.finalUrl ?: targetUrl,
                    allowLoopbackForTest = allowLoopbackForTest
                )
                val retryTotal = retryHead?.contentLength
                if (retryHead != null && retryTotal != null && retryTotal > 0L) {
                    targetUrl = retryHead.finalUrl
                    val start = maxOf(0L, retryTotal - MAX_TAIL_BYTES)
                    val end = retryTotal - 1L
                    fetchRangeAttempt(
                        okHttpClient = okHttpClient,
                        url = targetUrl,
                        rangeHeader = "bytes=$start-$end",
                        maxBytes = MAX_TAIL_BYTES,
                        allowLoopbackForTest = allowLoopbackForTest,
                        requirePartialContent = requirePartialContent
                    ).result
                } else {
                    null
                }
            } else {
                null
            }
        } ?: return@withContext null
        targetUrl = tailResult.finalUrl

        val tail = tailResult.bytes
        val eocdIndex = findEocdOffset(tail) ?: return@withContext null
        if (eocdIndex + 22 > tail.size) return@withContext null

        val cdSize = uint32LE(tail, eocdIndex + 12)
        val cdOffset = uint32LE(tail, eocdIndex + 16)
        if (cdSize < 46L || cdSize > MAX_CD_BYTES || cdOffset == 0xFFFF_FFFFL || cdSize == 0xFFFF_FFFFL) {
            return@withContext null
        }

        val tailEnd = tailResult.startOffset + tail.size
        val cdBytes = if (cdOffset >= tailResult.startOffset && cdOffset + cdSize <= tailEnd) {
            val relStart = (cdOffset - tailResult.startOffset).toInt()
            tail.copyOfRange(relStart, relStart + cdSize.toInt())
        } else {
            val cdRangeEnd = cdOffset + cdSize - 1L
            fetchRange(
                okHttpClient = okHttpClient,
                url = targetUrl,
                rangeHeader = "bytes=$cdOffset-$cdRangeEnd",
                maxBytes = MAX_CD_BYTES,
                allowLoopbackForTest = allowLoopbackForTest,
                requirePartialContent = requirePartialContent
            )?.bytes ?: return@withContext null
        }

        val cdSummary = scanCentralDirectory(cdBytes)
        val manifestEntry = cdSummary.manifestEntry ?: return@withContext null
        val compSize = manifestEntry.compressedSize
        val uncompSize = manifestEntry.uncompressedSize
        if (compSize <= 0L || compSize > MAX_MANIFEST_COMPRESSED_BYTES || uncompSize > MAX_MANIFEST_UNCOMPRESSED_BYTES) {
            return@withContext null
        }
        if (manifestEntry.compressionMethod != 0 && manifestEntry.compressionMethod != 8) {
            return@withContext null
        }

        val lfhOffset = manifestEntry.localHeaderOffset
        val lfhRequestMaxBytes = MAX_LFH_PREFETCH_OVERHEAD + compSize
        val lfhBuffer = if (lfhOffset >= tailResult.startOffset && lfhOffset + 30L <= tailEnd) {
            val relStart = (lfhOffset - tailResult.startOffset).toInt()
            tail.copyOfRange(relStart, tail.size)
        } else {
            val rawEnd = lfhOffset + lfhRequestMaxBytes - 1L
            val clampedEnd = tailResult.totalSize?.let { minOf(it - 1L, rawEnd) } ?: rawEnd
            if (clampedEnd < lfhOffset) return@withContext null
            val lfhResult = fetchRange(
                okHttpClient = okHttpClient,
                url = targetUrl,
                rangeHeader = "bytes=$lfhOffset-$clampedEnd",
                maxBytes = lfhRequestMaxBytes + 4096L,
                allowLoopbackForTest = allowLoopbackForTest,
                requirePartialContent = requirePartialContent
            ) ?: return@withContext null
            val rel = lfhOffset - lfhResult.startOffset
            if (rel < 0L || rel > lfhResult.bytes.size.toLong()) return@withContext null
            if (rel == 0L) {
                lfhResult.bytes
            } else {
                lfhResult.bytes.copyOfRange(rel.toInt(), lfhResult.bytes.size)
            }
        }

        if (lfhBuffer.size < 30 || uint32LE(lfhBuffer, 0) != SIG_LOC) return@withContext null
        val lfhNameLen = uint16LE(lfhBuffer, 26)
        val lfhExtraLen = uint16LE(lfhBuffer, 28)
        if (lfhNameLen > MAX_LFH_NAME_LEN || lfhExtraLen > MAX_LFH_EXTRA_LEN) return@withContext null
        val payloadStart = 30L + lfhNameLen.toLong() + lfhExtraLen.toLong()
        val payloadEnd = payloadStart + compSize
        if (payloadStart < 30L) return@withContext null

        val compressedPayload = if (payloadEnd <= lfhBuffer.size.toLong()) {
            lfhBuffer.copyOfRange(payloadStart.toInt(), payloadEnd.toInt())
        } else {
            val absPayloadStart = lfhOffset + payloadStart
            val absPayloadEndExclusive = lfhOffset + payloadEnd
            if (absPayloadStart < lfhOffset || absPayloadEndExclusive <= absPayloadStart) {
                return@withContext null
            }
            val totalSize = tailResult.totalSize
            if (totalSize != null && absPayloadEndExclusive > totalSize) {
                return@withContext null
            }
            val payloadRangeEnd = absPayloadEndExclusive - 1L
            val payloadMaxBytes = minOf(MAX_MANIFEST_COMPRESSED_BYTES, compSize + 4096L)
            val payloadResult = fetchRange(
                okHttpClient = okHttpClient,
                url = targetUrl,
                rangeHeader = "bytes=$absPayloadStart-$payloadRangeEnd",
                maxBytes = payloadMaxBytes,
                allowLoopbackForTest = allowLoopbackForTest,
                requirePartialContent = requirePartialContent
            ) ?: return@withContext null
            val relPayloadStart = absPayloadStart - payloadResult.startOffset
            val relPayloadEnd = relPayloadStart + compSize
            if (relPayloadStart < 0L || relPayloadEnd > payloadResult.bytes.size.toLong()) {
                return@withContext null
            }
            payloadResult.bytes.copyOfRange(relPayloadStart.toInt(), relPayloadEnd.toInt())
        }
        val manifestBytes = when (manifestEntry.compressionMethod) {
            0 -> compressedPayload
            8 -> inflateBounded(compressedPayload, MAX_MANIFEST_UNCOMPRESSED_BYTES)
            else -> null
        } ?: return@withContext null

        val parsedManifest = extractMetadataFromBinaryManifest(manifestBytes) ?: return@withContext null
        parsedManifest.copy(bundledAbis = cdSummary.bundledAbis)
    }

    private class LazyStringPool(
        private val axml: ByteArray,
        private val offsetsBase: Int,
        private val dataBase: Int,
        private val chunkEnd: Int,
        private val stringCount: Int,
        private val isUtf8: Boolean
    ) {
        fun getOrNull(index: Int): String? {
            if (index !in 0 until stringCount) return null
            val offsetSlot = offsetsBase.toLong() + index.toLong() * 4L
            if (offsetSlot + 4L > dataBase.toLong() || offsetSlot + 4L > chunkEnd.toLong()) return null
            val relOffset = uint32LE(axml, offsetSlot.toInt())
            val strOffsetLong = dataBase.toLong() + relOffset
            if (strOffsetLong < dataBase.toLong() || strOffsetLong >= chunkEnd.toLong()) return null
            val strOffset = strOffsetLong.toInt()
            return if (isUtf8) {
                decodeUtf8PoolString(axml, strOffset, chunkEnd)
            } else {
                decodeUtf16PoolString(axml, strOffset, chunkEnd)
            }
        }
    }

    internal fun extractPackageIdFromBinaryManifest(axml: ByteArray): String? =
        extractMetadataFromBinaryManifest(axml)?.packageName

    internal fun extractMetadataFromBinaryManifest(axml: ByteArray): RemoteApkMetadata? = runCatching {
        if (axml.size < 8) return null
        if (uint16LE(axml, 0) != CHUNK_RES_XML_TYPE) return null
        val rootHeaderSize = uint16LE(axml, 2)
        if (rootHeaderSize < 8 || rootHeaderSize > axml.size) return null

        var strings: LazyStringPool? = null
        var resourceIds: IntArray = IntArray(0)
        var packageName: String? = null
        var minSdkVersion = 0
        var targetSdkVersion = 0
        var pos = rootHeaderSize
        while (pos + 8 <= axml.size) {
            val chunkType = uint16LE(axml, pos)
            val chunkHeaderSize = uint16LE(axml, pos + 2)
            val chunkSizeLong = uint32LE(axml, pos + 4)
            if (chunkSizeLong < 8L || chunkSizeLong > (axml.size - pos).toLong()) break
            val chunkSize = chunkSizeLong.toInt()

            if (chunkType == CHUNK_RES_STRING_POOL_TYPE && chunkHeaderSize >= 28 && chunkHeaderSize <= chunkSize) {
                strings = parseStringPool(axml, pos, chunkHeaderSize, chunkSize)
            } else if (chunkType == CHUNK_RES_XML_RESOURCE_MAP_TYPE && chunkHeaderSize in 8..chunkSize) {
                val count = ((chunkSize - chunkHeaderSize) / 4).coerceAtMost(MAX_STRING_POOL_COUNT)
                val ids = IntArray(count)
                val base = pos + chunkHeaderSize
                for (i in 0 until count) {
                    ids[i] = int32LE(axml, base + i * 4)
                }
                resourceIds = ids
            } else if (chunkType == CHUNK_RES_XML_START_ELEMENT_TYPE && chunkHeaderSize in 16..chunkSize) {
                val extOffset = pos + chunkHeaderSize
                val chunkEnd = pos + chunkSize
                if (extOffset + 20 <= chunkEnd) {
                    val elemNameIdx = uint32LE(axml, extOffset + 4).toInt()
                    val elemName = strings?.getOrNull(elemNameIdx)
                    val attrStart = uint16LE(axml, extOffset + 8)
                    val attrSize = uint16LE(axml, extOffset + 10)
                    val attrCount = uint16LE(axml, extOffset + 12)
                    if (attrSize >= 20 && attrCount in 1..256) {
                        if (elemName == "manifest" && packageName == null) {
                            var attrPosLong = extOffset.toLong() + attrStart.toLong()
                            for (i in 0 until attrCount) {
                                if (attrPosLong < extOffset.toLong() || attrPosLong + 20L > chunkEnd.toLong()) break
                                val attrPos = attrPosLong.toInt()
                                val attrNameIdx = uint32LE(axml, attrPos + 4).toInt()
                                val attrName = strings?.getOrNull(attrNameIdx)
                                if (attrName == "package") {
                                    val rawValIdx = int32LE(axml, attrPos + 8)
                                    val dataType = axml[attrPos + 15].toInt() and 0xFF
                                    val typedData = int32LE(axml, attrPos + 16)
                                    val valueIdx = when {
                                        rawValIdx >= 0 -> rawValIdx
                                        dataType == TYPE_STRING && typedData >= 0 -> typedData
                                        else -> -1
                                    }
                                    val pkg = strings?.getOrNull(valueIdx)?.trim()
                                    if (pkg != null && ApkIntegrityVerifier.isValidPackageName(pkg)) {
                                        packageName = pkg
                                    }
                                }
                                attrPosLong += attrSize.toLong()
                            }
                        } else if (elemName == "uses-sdk") {
                            var attrPosLong = extOffset.toLong() + attrStart.toLong()
                            for (i in 0 until attrCount) {
                                if (attrPosLong < extOffset.toLong() || attrPosLong + 20L > chunkEnd.toLong()) break
                                val attrPos = attrPosLong.toInt()
                                val attrNameIdx = uint32LE(axml, attrPos + 4).toInt()
                                val resId = resourceIds.getOrNull(attrNameIdx) ?: 0
                                val attrName = strings?.getOrNull(attrNameIdx)
                                val isMinSdk = resId == ATTR_RES_MIN_SDK_VERSION ||
                                    (resId == 0 && attrName == "minSdkVersion")
                                val isTargetSdk = resId == ATTR_RES_TARGET_SDK_VERSION ||
                                    (resId == 0 && attrName == "targetSdkVersion")
                                if (isMinSdk || isTargetSdk) {
                                    val rawValIdx = int32LE(axml, attrPos + 8)
                                    val dataType = axml[attrPos + 15].toInt() and 0xFF
                                    val typedData = int32LE(axml, attrPos + 16)
                                    val parsedInt = when (dataType) {
                                        TYPE_INT_DEC, TYPE_INT_HEX -> typedData
                                        TYPE_STRING -> strings?.getOrNull(typedData)?.trim()?.toIntOrNull()
                                        else -> if (rawValIdx >= 0) strings?.getOrNull(rawValIdx)?.trim()?.toIntOrNull() else null
                                    }
                                    if (parsedInt != null && parsedInt > 0) {
                                        if (isMinSdk && minSdkVersion == 0) {
                                            minSdkVersion = parsedInt
                                        } else if (isTargetSdk && targetSdkVersion == 0) {
                                            targetSdkVersion = parsedInt
                                        }
                                    }
                                }
                                attrPosLong += attrSize.toLong()
                            }
                        }
                    }
                }
            }
            pos += chunkSize
        }
        if (packageName == null && minSdkVersion == 0 && targetSdkVersion == 0) {
            null
        } else {
            RemoteApkMetadata(
                packageName = packageName,
                minSdkVersion = minSdkVersion,
                targetSdkVersion = targetSdkVersion
            )
        }
    }.getOrNull()

    private fun parseStringPool(axml: ByteArray, pos: Int, chunkHeaderSize: Int, chunkSize: Int): LazyStringPool? {
        if (chunkHeaderSize < 28 || chunkHeaderSize > chunkSize) return null
        val stringCountLong = uint32LE(axml, pos + 8)
        if (stringCountLong <= 0L || stringCountLong > MAX_STRING_POOL_COUNT.toLong()) return null
        val flags = uint32LE(axml, pos + 16).toInt()
        val isUtf8 = (flags and 0x100) != 0
        val stringsStartLong = uint32LE(axml, pos + 20)
        val chunkEndLong = pos.toLong() + chunkSize.toLong()
        val offsetsBaseLong = pos.toLong() + chunkHeaderSize.toLong()
        val offsetsEndLong = offsetsBaseLong + stringCountLong * 4L
        val dataBaseLong = pos.toLong() + stringsStartLong
        if (offsetsEndLong > chunkEndLong ||
            stringsStartLong < chunkHeaderSize.toLong() ||
            dataBaseLong !in offsetsEndLong..chunkEndLong
        ) {
            return null
        }
        return LazyStringPool(
            axml = axml,
            offsetsBase = offsetsBaseLong.toInt(),
            dataBase = dataBaseLong.toInt(),
            chunkEnd = chunkEndLong.toInt(),
            stringCount = stringCountLong.toInt(),
            isUtf8 = isUtf8
        )
    }

    private fun decodeUtf8PoolString(buf: ByteArray, start: Int, limit: Int): String {
        var cursor = start
        if (cursor >= limit) return ""
        val firstCharLen = buf[cursor++].toInt() and 0xFF
        if ((firstCharLen and 0x80) != 0) {
            if (cursor >= limit) return ""
            cursor++
        }
        if (cursor >= limit) return ""
        var byteLen = buf[cursor++].toInt() and 0xFF
        if ((byteLen and 0x80) != 0) {
            if (cursor >= limit) return ""
            byteLen = ((byteLen and 0x7F) shl 8) or (buf[cursor++].toInt() and 0xFF)
        }
        if (byteLen <= 0 || byteLen > MAX_POOL_STRING_CHARS * 4) return ""
        if (cursor.toLong() + byteLen.toLong() > limit.toLong()) return ""
        return String(buf, cursor, byteLen, Charsets.UTF_8)
    }

    private fun decodeUtf16PoolString(buf: ByteArray, start: Int, limit: Int): String {
        if (start.toLong() + 2L > limit.toLong()) return ""
        var cursor = start
        var charLenLong = uint16LE(buf, cursor).toLong()
        cursor += 2
        if ((charLenLong and 0x8000L) != 0L) {
            if (cursor.toLong() + 2L > limit.toLong()) return ""
            charLenLong = ((charLenLong and 0x7FFFL) shl 16) or uint16LE(buf, cursor).toLong()
            cursor += 2
        }
        if (charLenLong <= 0L || charLenLong > MAX_POOL_STRING_CHARS.toLong()) return ""
        val byteLen = (charLenLong * 2L).toInt()
        if (cursor.toLong() + byteLen.toLong() > limit.toLong()) return ""
        return String(buf, cursor, byteLen, Charsets.UTF_16LE)
    }

    private data class ZipManifestEntry(
        val compressionMethod: Int,
        val compressedSize: Long,
        val uncompressedSize: Long,
        val localHeaderOffset: Long
    )

    private data class CentralDirectorySummary(
        val manifestEntry: ZipManifestEntry?,
        val bundledAbis: Set<String>
    )

    private fun scanCentralDirectory(cdBytes: ByteArray): CentralDirectorySummary {
        var manifestEntry: ZipManifestEntry? = null
        val bundledAbis = LinkedHashSet<String>()
        var cursor = 0
        while (cursor + 46 <= cdBytes.size) {
            if (uint32LE(cdBytes, cursor) != SIG_CEN) break
            val compMethod = uint16LE(cdBytes, cursor + 10)
            val compSize = uint32LE(cdBytes, cursor + 20)
            val uncompSize = uint32LE(cdBytes, cursor + 24)
            val nameLen = uint16LE(cdBytes, cursor + 28)
            val extraLen = uint16LE(cdBytes, cursor + 30)
            val commentLen = uint16LE(cdBytes, cursor + 32)
            val localOffset = uint32LE(cdBytes, cursor + 42)
            if (cursor + 46 + nameLen > cdBytes.size) break
            val entryName = String(cdBytes, cursor + 46, nameLen, Charsets.UTF_8)
            if (manifestEntry == null && entryName == "AndroidManifest.xml") {
                manifestEntry = ZipManifestEntry(
                    compressionMethod = compMethod,
                    compressedSize = compSize,
                    uncompressedSize = uncompSize,
                    localHeaderOffset = localOffset
                )
            } else if (entryName.startsWith("lib/") && entryName.endsWith(".so", ignoreCase = true)) {
                val firstSlash = 3
                val secondSlash = entryName.indexOf('/', firstSlash + 1)
                if (secondSlash > firstSlash + 1) {
                    val abi = entryName.substring(firstSlash + 1, secondSlash).trim()
                    if (abi.isNotEmpty()) {
                        bundledAbis.add(abi)
                    }
                }
            }
            val next = cursor + 46 + nameLen + extraLen + commentLen
            if (next <= cursor) break
            cursor = next
        }
        return CentralDirectorySummary(manifestEntry = manifestEntry, bundledAbis = bundledAbis)
    }

    private fun findEocdOffset(tail: ByteArray): Int? {
        for (i in (tail.size - 22) downTo 0) {
            if (uint32LE(tail, i) == SIG_EOCD) {
                val commentLen = uint16LE(tail, i + 20)
                if (i + 22 + commentLen == tail.size) return i
            }
        }
        return null
    }

    private data class HeadProbeResult(
        val finalUrl: HttpUrl,
        val contentLength: Long?
    )

    private data class RangeFetchResult(
        val bytes: ByteArray,
        val startOffset: Long,
        val totalSize: Long?,
        val finalUrl: HttpUrl
    )

    private data class RangeFetchAttempt(
        val result: RangeFetchResult? = null,
        val statusCode: Int = 0,
        val finalUrl: HttpUrl? = null
    )

    private fun probeApkHead(
        okHttpClient: OkHttpClient,
        url: HttpUrl,
        allowLoopbackForTest: Boolean
    ): HeadProbeResult? {
        val noRedirectClient = okHttpClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        return runCatching {
            var currentUrl = url
            var redirects = 0
            while (true) {
                if (!isAllowedApkUrl(currentUrl, allowLoopbackForTest)) return@runCatching null
                val req = Request.Builder()
                    .url(currentUrl)
                    .head()
                    .cacheControl(CacheControl.FORCE_NETWORK)
                    .header("User-Agent", "ApkUp/${BuildConfig.VERSION_NAME}")
                    .build()
                val probe = noRedirectClient.newCall(req).execute().use { resp ->
                    when (resp.code) {
                        301, 302, 303, 307, 308 -> {
                            val location = resp.header("Location")?.trim()
                            if (location.isNullOrEmpty() || redirects >= MAX_REDIRECTS) {
                                return@runCatching null
                            }
                            val nextUrl = currentUrl.resolve(location) ?: return@runCatching null
                            if (!isAllowedApkUrl(nextUrl, allowLoopbackForTest)) {
                                return@runCatching null
                            }
                            currentUrl = nextUrl
                            redirects++
                            null
                        }
                        200 -> {
                            val headerLen = resp.header("Content-Length")?.trim()?.toLongOrNull()
                            val bodyLen = resp.body.contentLength().takeIf { it > 0L }
                            val len = (headerLen ?: bodyLen)?.takeIf { it > 0L }
                            HeadProbeResult(finalUrl = currentUrl, contentLength = len)
                        }
                        else -> return@runCatching null
                    }
                }
                if (probe != null) return@runCatching probe
            }
            @Suppress("UNREACHABLE_CODE")
            null
        }.getOrNull()
    }

    private fun fetchRange(
        okHttpClient: OkHttpClient,
        url: HttpUrl,
        rangeHeader: String,
        maxBytes: Long,
        allowLoopbackForTest: Boolean,
        requirePartialContent: Boolean = false
    ): RangeFetchResult? = fetchRangeAttempt(
        okHttpClient = okHttpClient,
        url = url,
        rangeHeader = rangeHeader,
        maxBytes = maxBytes,
        allowLoopbackForTest = allowLoopbackForTest,
        requirePartialContent = requirePartialContent
    ).result

    private fun fetchRangeAttempt(
        okHttpClient: OkHttpClient,
        url: HttpUrl,
        rangeHeader: String,
        maxBytes: Long,
        allowLoopbackForTest: Boolean,
        requirePartialContent: Boolean = false
    ): RangeFetchAttempt {
        val noRedirectClient = okHttpClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        return runCatching {
            var currentUrl = url
            var redirects = 0
            while (true) {
                if (!isAllowedApkUrl(currentUrl, allowLoopbackForTest)) return@runCatching RangeFetchAttempt()
                val req = Request.Builder()
                    .url(currentUrl)
                    .cacheControl(CacheControl.FORCE_NETWORK)
                    .header("User-Agent", "ApkUp/${BuildConfig.VERSION_NAME}")
                    .header("Range", rangeHeader)
                    .build()
                noRedirectClient.newCall(req).execute().use { resp ->
                    when (resp.code) {
                        301, 302, 303, 307, 308 -> {
                            val location = resp.header("Location")?.trim()
                            if (location.isNullOrEmpty() || redirects >= MAX_REDIRECTS) {
                                return@runCatching RangeFetchAttempt(statusCode = resp.code, finalUrl = currentUrl)
                            }
                            val nextUrl = currentUrl.resolve(location)
                                ?: return@runCatching RangeFetchAttempt(statusCode = resp.code, finalUrl = currentUrl)
                            if (!isAllowedApkUrl(nextUrl, allowLoopbackForTest)) {
                                return@runCatching RangeFetchAttempt(statusCode = resp.code, finalUrl = currentUrl)
                            }
                            currentUrl = nextUrl
                            redirects++
                        }
                        206 -> {
                            val contentRange = resp.header("Content-Range").orEmpty()
                            val match = CONTENT_RANGE_REGEX.find(contentRange)
                                ?: return@runCatching RangeFetchAttempt(statusCode = 206, finalUrl = currentUrl)
                            val start = match.groupValues[1].toLongOrNull()
                                ?: return@runCatching RangeFetchAttempt(statusCode = 206, finalUrl = currentUrl)
                            val total = match.groupValues[3].toLongOrNull()
                            val bytes = resp.body.byteStream().use { readBytesCapped(it, maxBytes) }
                                ?: return@runCatching RangeFetchAttempt(statusCode = 206, finalUrl = currentUrl)
                            return@runCatching RangeFetchAttempt(
                                result = RangeFetchResult(bytes = bytes, startOffset = start, totalSize = total, finalUrl = currentUrl),
                                statusCode = 206,
                                finalUrl = currentUrl
                            )
                        }
                        200 -> {
                            if (requirePartialContent) {
                                return@runCatching RangeFetchAttempt(statusCode = 200, finalUrl = currentUrl)
                            }
                            val bytes = resp.body.byteStream().use { readBytesCapped(it, maxBytes) }
                                ?: return@runCatching RangeFetchAttempt(statusCode = 200, finalUrl = currentUrl)
                            return@runCatching RangeFetchAttempt(
                                result = RangeFetchResult(bytes = bytes, startOffset = 0L, totalSize = bytes.size.toLong(), finalUrl = currentUrl),
                                statusCode = 200,
                                finalUrl = currentUrl
                            )
                        }
                        else -> return@runCatching RangeFetchAttempt(statusCode = resp.code, finalUrl = currentUrl)
                    }
                }
            }
            @Suppress("UNREACHABLE_CODE")
            RangeFetchAttempt()
        }.getOrElse { RangeFetchAttempt() }
    }

    private fun readBytesCapped(input: InputStream, maxBytes: Long): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0L
        while (true) {
            val read = input.read(buf)
            if (read == -1) break
            total += read
            if (total > maxBytes) return null
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private fun inflateBounded(compressed: ByteArray, maxOutputBytes: Int): ByteArray? {
        val inflater = Inflater(true)
        return try {
            inflater.setInput(compressed)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (!inflater.finished()) {
                val count = inflater.inflate(buf)
                if (count == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                } else {
                    if (out.size() + count > maxOutputBytes) return null
                    out.write(buf, 0, count)
                }
            }
            out.toByteArray()
        } catch (_: Throwable) {
            null
        } finally {
            inflater.end()
        }
    }

    internal fun isAllowedApkUrl(url: HttpUrl, allowLoopbackForTest: Boolean): Boolean {
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) return false
        if (allowLoopbackForTest && url.scheme == "http" && (url.host == "localhost" || url.host == "127.0.0.1")) {
            return true
        }
        return url.scheme == "https" && RepoHostValidator.isAllowedRepoHost(url.host, allowLanHosts = false)
    }

    private fun uint16LE(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun uint32LE(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xFFL) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFFL) shl 24)

    private fun int32LE(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)
}
