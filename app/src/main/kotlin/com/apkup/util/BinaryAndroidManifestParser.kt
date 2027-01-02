package com.apkup.util

import java.io.File
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipFile

/**
 * Parsed manifest metadata extracted from an APK's binary `AndroidManifest.xml`.
 */
data class ParsedApkManifest(
    val packageName: String,
    val splitName: String? = null,
    val configForSplit: String? = null,
    val versionCode: Int? = null,
    val versionCodeMajor: Int? = null,
    val longVersionCode: Long? = null,
    val revisionCode: Int? = null,
    val bundledAbis: Set<String> = emptySet()
) {
    val isBase: Boolean
        get() = splitName.isNullOrBlank()
}

/**
 * Hardened, bounded binary AXML parser for `AndroidManifest.xml` inside local APK files.
 *
 * Security invariants enforced:
 * - Rejects Zip-Slip / unsafe ZIP entry names (`..`, leading `/`, `\`, NUL bytes).
 * - Requires **exactly one** `AndroidManifest.xml` entry (rejects missing or duplicate entries).
 * - Enforces hard uncompressed byte ceiling (`MAX_MANIFEST_UNCOMPRESSED_BYTES`) while streaming.
 * - Validates AXML chunk bounds, string pool offsets, Android namespace URIs, and resource IDs
 *   (`versionCode` `0x0101021b`, `versionCodeMajor` `0x01010576`, `revisionCode` `0x010104d5`).
 * - Rejects duplicate `<manifest>` attributes and multiple `<manifest>` root elements to prevent
 *   parser-differential attacks.
 */
object BinaryAndroidManifestParser {

    internal const val MAX_MANIFEST_UNCOMPRESSED_BYTES = 4 * 1024 * 1024 // 4 MiB
    private const val MAX_ZIP_ENTRIES = 65_536
    // 65,536 strings remains ample for 4 MiB manifests (entries are decoded lazily via LazyStringPool).
    private const val MAX_STRING_POOL_COUNT = 65_536
    private const val MAX_POOL_STRING_CHARS = 2048

    private const val CHUNK_RES_XML_TYPE = 0x0003
    private const val CHUNK_RES_STRING_POOL_TYPE = 0x0001
    private const val CHUNK_RES_XML_RESOURCE_MAP_TYPE = 0x0180
    private const val CHUNK_RES_XML_START_ELEMENT_TYPE = 0x0102

    private const val TYPE_STRING = 0x03
    private const val TYPE_INT_DEC = 0x10
    private const val TYPE_INT_HEX = 0x11

    private const val ANDROID_NAMESPACE_URI = "http://schemas.android.com/apk/res/android"
    private const val ATTR_RES_VERSION_CODE = 0x0101021b
    private const val ATTR_RES_REVISION_CODE = 0x010104d5
    private const val ATTR_RES_VERSION_CODE_MAJOR = 0x01010576

    fun parseFromApkFile(apkFile: File): ParsedApkManifest {
        if (!apkFile.isFile || apkFile.length() <= 0L) {
            throw ApkIntegrityException(
                "APK file '${apkFile.name}' is missing or empty",
                ApkIntegrityException.Reason.INVALID_ARCHIVE
            )
        }

        return try {
            ZipFile(apkFile).use { zip ->
                var manifestBytes: ByteArray? = null
                var exactManifestCount = 0
                var caseInsensitiveManifestCount = 0
                var entryCount = 0
                val bundledAbis = LinkedHashSet<String>()

                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    entryCount++
                    if (entryCount > MAX_ZIP_ENTRIES) {
                        throw ApkIntegrityException(
                            "APK '${apkFile.name}' exceeds maximum ZIP entry count",
                            ApkIntegrityException.Reason.INVALID_ARCHIVE
                        )
                    }
                    val entry = entries.nextElement()
                    val name = entry.name
                    if (!isSafeZipEntryName(name)) {
                        throw ApkIntegrityException(
                            "Unsafe ZIP entry path '$name' in '${apkFile.name}'",
                            ApkIntegrityException.Reason.INVALID_ARCHIVE
                        )
                    }
                    if (!entry.isDirectory && name.startsWith("lib/") && name.endsWith(".so", ignoreCase = true)) {
                        val parts = name.split('/')
                        if (parts.size >= 3 && parts[1].isNotBlank()) {
                            bundledAbis.add(parts[1])
                        }
                    }
                    if (name.equals("AndroidManifest.xml", ignoreCase = true)) {
                        caseInsensitiveManifestCount++
                        if (name == "AndroidManifest.xml") {
                            exactManifestCount++
                            if (exactManifestCount > 1) {
                                throw ApkIntegrityException(
                                    "Duplicate AndroidManifest.xml entries in '${apkFile.name}'",
                                    ApkIntegrityException.Reason.INVALID_ARCHIVE
                                )
                            }
                            if (entry.isDirectory) {
                                throw ApkIntegrityException(
                                    "AndroidManifest.xml is a directory in '${apkFile.name}'",
                                    ApkIntegrityException.Reason.INVALID_ARCHIVE
                                )
                            }
                            manifestBytes = zip.getInputStream(entry).use { input ->
                                readBoundedBytes(input, MAX_MANIFEST_UNCOMPRESSED_BYTES, apkFile.name)
                            }
                        }
                    }
                }

                if (caseInsensitiveManifestCount > 1) {
                    throw ApkIntegrityException(
                        "Ambiguous duplicate AndroidManifest.xml entries in '${apkFile.name}'",
                        ApkIntegrityException.Reason.INVALID_ARCHIVE
                    )
                }
                val bytes = manifestBytes ?: throw ApkIntegrityException(
                    "Staged file '${apkFile.name}' is not a valid Android APK (missing AndroidManifest.xml)",
                    ApkIntegrityException.Reason.INVALID_ARCHIVE
                )
                parseManifestBytes(bytes, apkFile.name).copy(bundledAbis = bundledAbis.toSet())
            }
        } catch (integrity: ApkIntegrityException) {
            throw integrity
        } catch (t: Throwable) {
            throw ApkIntegrityException(
                "Could not read APK archive '${apkFile.name}': ${t.message ?: t.javaClass.simpleName}",
                ApkIntegrityException.Reason.INVALID_ARCHIVE,
                t
            )
        }
    }

    internal fun isSafeZipEntryName(entryName: String?): Boolean {
        if (entryName.isNullOrEmpty()) return false
        if (entryName.indexOf('\u0000') >= 0) return false
        if (entryName.startsWith("/") || entryName.startsWith("\\")) return false
        if (entryName.contains('\\')) return false
        val segments = entryName.split('/')
        for (i in segments.indices) {
            val seg = segments[i]
            if (seg == ".." || seg == ".") return false
            // Allow trailing empty segment only for directory entries ("res/")
            if (seg.isEmpty() && i < segments.lastIndex) return false
        }
        return true
    }

    private fun readBoundedBytes(input: InputStream, maxBytes: Int, sourceName: String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        var read = input.read(buf)
        while (read >= 0) {
            if (read > 0) {
                total += read
                if (total > maxBytes) {
                    throw ApkIntegrityException(
                        "AndroidManifest.xml in '$sourceName' exceeds max size ($maxBytes bytes)",
                        ApkIntegrityException.Reason.INVALID_ARCHIVE
                    )
                }
                out.write(buf, 0, read)
            }
            read = input.read(buf)
        }
        return out.toByteArray()
    }

    fun parseManifestBytes(axml: ByteArray, sourceName: String = "AndroidManifest.xml"): ParsedApkManifest {
        if (axml.size < 8 || axml.size > MAX_MANIFEST_UNCOMPRESSED_BYTES) {
            throw ApkIntegrityException(
                "Invalid binary AndroidManifest.xml size (${axml.size} bytes) in '$sourceName'",
                ApkIntegrityException.Reason.INVALID_ARCHIVE
            )
        }
        if (uint16LE(axml, 0) != CHUNK_RES_XML_TYPE) {
            throw ApkIntegrityException(
                "Invalid AXML header in '$sourceName'",
                ApkIntegrityException.Reason.INVALID_ARCHIVE
            )
        }
        val rootHeaderSize = uint16LE(axml, 2)
        val declaredTotalSize = uint32LE(axml, 4)
        if (rootHeaderSize < 8 || rootHeaderSize > axml.size || declaredTotalSize < rootHeaderSize || declaredTotalSize > axml.size.toLong()) {
            throw ApkIntegrityException(
                "Malformed AXML root chunk bounds in '$sourceName'",
                ApkIntegrityException.Reason.INVALID_ARCHIVE
            )
        }

        var strings: LazyStringPool? = null
        var resourceIds: IntArray? = null
        var parsedManifest: ParsedApkManifest? = null
        var sawFirstStartElement = false

        var pos = rootHeaderSize
        val totalLimit = declaredTotalSize.toInt()
        while (pos + 8 <= totalLimit) {
            val chunkType = uint16LE(axml, pos)
            val chunkHeaderSize = uint16LE(axml, pos + 2)
            val chunkSizeLong = uint32LE(axml, pos + 4)
            if (chunkSizeLong < 8L || chunkSizeLong > (totalLimit - pos).toLong()) {
                throw ApkIntegrityException(
                    "Corrupt AXML chunk size in '$sourceName'",
                    ApkIntegrityException.Reason.INVALID_ARCHIVE
                )
            }
            val chunkSize = chunkSizeLong.toInt()
            if (chunkHeaderSize > chunkSize) {
                throw ApkIntegrityException(
                    "Corrupt AXML chunk header in '$sourceName'",
                    ApkIntegrityException.Reason.INVALID_ARCHIVE
                )
            }

            when (chunkType) {
                CHUNK_RES_STRING_POOL_TYPE -> {
                    if (strings != null) {
                        throw ApkIntegrityException(
                            "Duplicate AXML string pool in '$sourceName'",
                            ApkIntegrityException.Reason.INVALID_ARCHIVE
                        )
                    }
                    strings = parseStringPool(axml, pos, chunkHeaderSize, chunkSize, sourceName)
                }

                CHUNK_RES_XML_RESOURCE_MAP_TYPE -> {
                    val mapBytes = chunkSize - chunkHeaderSize
                    if (mapBytes < 0 || mapBytes % 4 != 0) {
                        throw ApkIntegrityException(
                            "Malformed AXML resource map in '$sourceName'",
                            ApkIntegrityException.Reason.INVALID_ARCHIVE
                        )
                    }
                    val count = mapBytes / 4
                    val map = IntArray(count)
                    var offset = pos + chunkHeaderSize
                    for (i in 0 until count) {
                        map[i] = int32LE(axml, offset)
                        offset += 4
                    }
                    resourceIds = map
                }

                CHUNK_RES_XML_START_ELEMENT_TYPE -> {
                    if (chunkHeaderSize < 16) {
                        throw ApkIntegrityException(
                            "Truncated AXML start element header in '$sourceName'",
                            ApkIntegrityException.Reason.INVALID_ARCHIVE
                        )
                    }
                    val extOffset = pos + chunkHeaderSize
                    val chunkEnd = pos + chunkSize
                    if (extOffset + 20 > chunkEnd) {
                        throw ApkIntegrityException(
                            "Truncated AXML start element body in '$sourceName'",
                            ApkIntegrityException.Reason.INVALID_ARCHIVE
                        )
                    }
                    val elemNsIdx = int32LE(axml, extOffset)
                    val elemNameIdx = int32LE(axml, extOffset + 4)
                    val elemNs = if (elemNsIdx >= 0) strings?.getOrNull(elemNsIdx) else null
                    val elemName = strings?.getOrNull(elemNameIdx)

                    if (!sawFirstStartElement) {
                        sawFirstStartElement = true
                        if (elemName != "manifest" || !elemNs.isNullOrEmpty()) {
                            throw ApkIntegrityException(
                                "Root element is not <manifest> in '$sourceName'",
                                ApkIntegrityException.Reason.INVALID_ARCHIVE
                            )
                        }
                        parsedManifest = parseManifestAttributes(
                            axml = axml,
                            extOffset = extOffset,
                            chunkEnd = chunkEnd,
                            strings = strings,
                            resourceIds = resourceIds,
                            sourceName = sourceName
                        )
                    } else if (elemName == "manifest" && elemNs.isNullOrEmpty()) {
                        throw ApkIntegrityException(
                            "Duplicate <manifest> element in '$sourceName'",
                            ApkIntegrityException.Reason.INVALID_ARCHIVE
                        )
                    }
                }
            }
            pos += chunkSize
        }

        return parsedManifest ?: throw ApkIntegrityException(
            "No <manifest> element found in '$sourceName'",
            ApkIntegrityException.Reason.INVALID_ARCHIVE
        )
    }

    private fun parseManifestAttributes(
        axml: ByteArray,
        extOffset: Int,
        chunkEnd: Int,
        strings: LazyStringPool?,
        resourceIds: IntArray?,
        sourceName: String
    ): ParsedApkManifest {
        val attrStart = uint16LE(axml, extOffset + 8)
        val attrSize = uint16LE(axml, extOffset + 10)
        val attrCount = uint16LE(axml, extOffset + 12)
        if (attrCount > 256 || (attrCount > 0 && attrSize < 20)) {
            throw ApkIntegrityException(
                "Invalid <manifest> attribute table in '$sourceName'",
                ApkIntegrityException.Reason.INVALID_ARCHIVE
            )
        }

        var packageName: String? = null
        var splitName: String? = null
        var configForSplit: String? = null
        var versionCode: Int? = null
        var versionCodeMajor: Int? = null
        var revisionCode: Int? = null

        var sawPackage = false
        var sawSplit = false
        var sawConfigForSplit = false
        var sawVersionCode = false
        var sawVersionCodeMajor = false
        var sawRevisionCode = false

        var attrPosLong = extOffset.toLong() + attrStart.toLong()
        for (i in 0 until attrCount) {
            if (attrPosLong < extOffset.toLong() || attrPosLong + 20L > chunkEnd.toLong()) {
                throw ApkIntegrityException(
                    "Out-of-bounds <manifest> attribute in '$sourceName'",
                    ApkIntegrityException.Reason.INVALID_ARCHIVE
                )
            }
            val attrPos = attrPosLong.toInt()
            val nsIdx = int32LE(axml, attrPos)
            val attrNameIdx = int32LE(axml, attrPos + 4)
            val rawValIdx = int32LE(axml, attrPos + 8)
            val dataType = axml[attrPos + 15].toInt() and 0xFF
            val typedData = int32LE(axml, attrPos + 16)

            val nsUri = if (nsIdx >= 0) strings?.getOrNull(nsIdx) else null
            val attrName = if (attrNameIdx >= 0) strings?.getOrNull(attrNameIdx) else null
            val resId = if (resourceIds != null && attrNameIdx in resourceIds.indices) {
                resourceIds[attrNameIdx]
            } else {
                0
            }

            val isNoNamespace = nsUri.isNullOrEmpty()
            val isAndroidNamespace = nsUri == ANDROID_NAMESPACE_URI

            when {
                isNoNamespace && attrName == "package" -> {
                    if (sawPackage) {
                        throw ApkIntegrityException(
                            "Duplicate 'package' attribute in '$sourceName'",
                            ApkIntegrityException.Reason.INVALID_ARCHIVE
                        )
                    }
                    sawPackage = true
                    packageName = extractStringAttrValue(strings, rawValIdx, dataType, typedData)?.trim()
                }

                isNoNamespace && attrName == "split" -> {
                    if (sawSplit) {
                        throw ApkIntegrityException(
                            "Duplicate 'split' attribute in '$sourceName'",
                            ApkIntegrityException.Reason.INVALID_ARCHIVE
                        )
                    }
                    sawSplit = true
                    splitName = extractStringAttrValue(strings, rawValIdx, dataType, typedData)?.trim()
                }

                isNoNamespace && attrName == "configForSplit" -> {
                    if (sawConfigForSplit) {
                        throw ApkIntegrityException(
                            "Duplicate 'configForSplit' attribute in '$sourceName'",
                            ApkIntegrityException.Reason.INVALID_ARCHIVE
                        )
                    }
                    sawConfigForSplit = true
                    configForSplit = extractStringAttrValue(strings, rawValIdx, dataType, typedData)?.trim()
                }

                resId == ATTR_RES_VERSION_CODE || (isAndroidNamespace && attrName == "versionCode") -> {
                    if (sawVersionCode) {
                        throw ApkIntegrityException(
                            "Duplicate 'android:versionCode' attribute in '$sourceName'",
                            ApkIntegrityException.Reason.INVALID_ARCHIVE
                        )
                    }
                    sawVersionCode = true
                    versionCode = extractIntAttrValue(strings, rawValIdx, dataType, typedData)
                }

                resId == ATTR_RES_VERSION_CODE_MAJOR || (isAndroidNamespace && attrName == "versionCodeMajor") -> {
                    if (sawVersionCodeMajor) {
                        throw ApkIntegrityException(
                            "Duplicate 'android:versionCodeMajor' attribute in '$sourceName'",
                            ApkIntegrityException.Reason.INVALID_ARCHIVE
                        )
                    }
                    sawVersionCodeMajor = true
                    versionCodeMajor = extractIntAttrValue(strings, rawValIdx, dataType, typedData)
                }

                resId == ATTR_RES_REVISION_CODE || (isAndroidNamespace && attrName == "revisionCode") -> {
                    if (sawRevisionCode) {
                        throw ApkIntegrityException(
                            "Duplicate 'android:revisionCode' attribute in '$sourceName'",
                            ApkIntegrityException.Reason.INVALID_ARCHIVE
                        )
                    }
                    sawRevisionCode = true
                    revisionCode = extractIntAttrValue(strings, rawValIdx, dataType, typedData)
                }
            }
            attrPosLong += attrSize.toLong()
        }

        val resolvedPackage = packageName?.takeIf { ApkIntegrityVerifier.isValidPackageName(it) }
            ?: throw ApkIntegrityException(
                "Missing or invalid manifest package name in '$sourceName'",
                ApkIntegrityException.Reason.INVALID_ARCHIVE
            )

        val resolvedLongVersion = versionCode?.let { low ->
            val high = (versionCodeMajor ?: 0).toLong()
            (high shl 32) or (low.toLong() and 0xFFFF_FFFFL)
        }

        return ParsedApkManifest(
            packageName = resolvedPackage,
            splitName = splitName?.takeIf { it.isNotEmpty() },
            configForSplit = configForSplit?.takeIf { it.isNotEmpty() },
            versionCode = versionCode,
            versionCodeMajor = versionCodeMajor,
            longVersionCode = resolvedLongVersion,
            revisionCode = revisionCode
        )
    }

    private fun extractStringAttrValue(
        strings: LazyStringPool?,
        rawValIdx: Int,
        dataType: Int,
        typedData: Int
    ): String? {
        val idx = when {
            rawValIdx >= 0 -> rawValIdx
            dataType == TYPE_STRING && typedData >= 0 -> typedData
            else -> -1
        }
        return if (idx >= 0) strings?.getOrNull(idx) else null
    }

    private fun extractIntAttrValue(
        strings: LazyStringPool?,
        rawValIdx: Int,
        dataType: Int,
        typedData: Int
    ): Int? = when {
        dataType == TYPE_INT_DEC || dataType == TYPE_INT_HEX -> typedData
        dataType == TYPE_STRING -> extractStringAttrValue(strings, rawValIdx, dataType, typedData)?.trim()?.let { raw ->
            if (raw.startsWith("0x", ignoreCase = true)) {
                raw.substring(2).toLongOrNull(16)?.toInt()
            } else {
                raw.toIntOrNull()
            }
        }
        else -> null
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

    private fun parseStringPool(
        axml: ByteArray,
        pos: Int,
        chunkHeaderSize: Int,
        chunkSize: Int,
        sourceName: String
    ): LazyStringPool {
        if (chunkHeaderSize < 28 || chunkHeaderSize > chunkSize) {
            throw ApkIntegrityException(
                "Malformed AXML string pool header in '$sourceName'",
                ApkIntegrityException.Reason.INVALID_ARCHIVE
            )
        }
        val stringCountLong = uint32LE(axml, pos + 8)
        if (stringCountLong <= 0L || stringCountLong > MAX_STRING_POOL_COUNT.toLong()) {
            throw ApkIntegrityException(
                "Invalid AXML string pool count ($stringCountLong) in '$sourceName'",
                ApkIntegrityException.Reason.INVALID_ARCHIVE
            )
        }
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
            throw ApkIntegrityException(
                "Out-of-bounds AXML string pool offsets in '$sourceName'",
                ApkIntegrityException.Reason.INVALID_ARCHIVE
            )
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
            val low = buf[cursor++].toInt() and 0xFF
            byteLen = ((byteLen and 0x7F) shl 8) or low
        }
        val safeLen = minOf(byteLen, minOf(MAX_POOL_STRING_CHARS * 4, limit - cursor))
        if (safeLen <= 0) return ""
        return String(buf, cursor, safeLen, Charsets.UTF_8)
    }

    private fun decodeUtf16PoolString(buf: ByteArray, start: Int, limit: Int): String {
        var cursor = start
        if (cursor + 2 > limit) return ""
        var charLen = uint16LE(buf, cursor)
        cursor += 2
        if ((charLen and 0x8000) != 0) {
            if (cursor + 2 > limit) return ""
            val low = uint16LE(buf, cursor)
            cursor += 2
            charLen = ((charLen and 0x7FFF) shl 16) or low
        }
        val maxChars = minOf(charLen, minOf(MAX_POOL_STRING_CHARS, (limit - cursor) / 2))
        if (maxChars <= 0) return ""
        return String(buf, cursor, maxChars * 2, Charsets.UTF_16LE)
    }

    private fun uint16LE(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8)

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
