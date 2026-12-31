package com.apkup

import com.apkup.util.ApkIntegrityException
import com.apkup.util.BinaryAndroidManifestParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BinaryAndroidManifestParserTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `parses base and split manifests including versionCodeMajor and revisionCode`() {
        val baseAxml = buildTestBinaryManifest(
            packageName = "com.android.vending",
            versionCode = 84421400,
            versionCodeMajor = 1,
            revisionCode = 1
        )
        val base = BinaryAndroidManifestParser.parseManifestBytes(baseAxml, "base.apk")
        assertEquals("com.android.vending", base.packageName)
        assertTrue(base.isBase)
        assertNull(base.splitName)
        assertEquals(84421400, base.versionCode)
        assertEquals(1, base.versionCodeMajor)
        assertEquals((1L shl 32) or 84421400L, base.longVersionCode)
        assertEquals(1, base.revisionCode)

        val splitAxml = buildTestBinaryManifest(
            packageName = "com.android.vending",
            splitName = "config.ar",
            configForSplit = "base",
            versionCode = 84421400,
            versionCodeMajor = 1,
            revisionCode = 42
        )
        val split = BinaryAndroidManifestParser.parseManifestBytes(splitAxml, "split_config.ar.apk")
        assertEquals("com.android.vending", split.packageName)
        assertFalse(split.isBase)
        assertEquals("config.ar", split.splitName)
        assertEquals("base", split.configForSplit)
        assertEquals((1L shl 32) or 84421400L, split.longVersionCode)
        assertEquals(42, split.revisionCode)
    }

    @Test
    fun `rejects missing manifest, duplicate manifest entries, and Zip-Slip paths`() {
        val noManifest = writeZip("no_manifest.apk") { zos ->
            zos.putNextEntry(ZipEntry("classes.dex"))
            zos.write(byteArrayOf(1, 2, 3))
            zos.closeEntry()
        }
        assertEquals(
            ApkIntegrityException.Reason.INVALID_ARCHIVE,
            assertThrows(ApkIntegrityException::class.java) {
                BinaryAndroidManifestParser.parseFromApkFile(noManifest)
            }.reason
        )

        val validAxml = buildTestBinaryManifest(packageName = "com.example.dup", versionCode = 10)
        // ZipOutputStream rejects duplicate names directly, so craft a ZIP with case-variant duplicate ("androidmanifest.xml")
        val dupManifest = writeZip("dup_manifest.apk") { zos ->
            zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zos.write(validAxml)
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("androidmanifest.xml"))
            zos.write(validAxml)
            zos.closeEntry()
        }
        assertEquals(
            ApkIntegrityException.Reason.INVALID_ARCHIVE,
            assertThrows(ApkIntegrityException::class.java) {
                BinaryAndroidManifestParser.parseFromApkFile(dupManifest)
            }.reason
        )

        val zipSlip = writeZip("zipslip.apk") { zos ->
            zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zos.write(validAxml)
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("../evil.so"))
            zos.write(byteArrayOf(9))
            zos.closeEntry()
        }
        assertEquals(
            ApkIntegrityException.Reason.INVALID_ARCHIVE,
            assertThrows(ApkIntegrityException::class.java) {
                BinaryAndroidManifestParser.parseFromApkFile(zipSlip)
            }.reason
        )
    }

    @Test
    fun `parses valid large binary AndroidManifest exceeding 512 KiB`() {
        val largeAxml = buildTestBinaryManifest(
            packageName = "com.google.android.gms",
            versionCode = 264932035,
            versionCodeMajor = 0,
            revisionCode = 2,
            extraStringPoolEntries = 6_000
        )
        assertTrue(
            "Expected test manifest > 512 KiB, was ${largeAxml.size} bytes",
            largeAxml.size > 512 * 1024
        )
        assertTrue(
            "Expected test manifest <= 4 MiB, was ${largeAxml.size} bytes",
            largeAxml.size <= BinaryAndroidManifestParser.MAX_MANIFEST_UNCOMPRESSED_BYTES
        )

        val parsedFromBytes = BinaryAndroidManifestParser.parseManifestBytes(largeAxml, "base.apk")
        assertEquals("com.google.android.gms", parsedFromBytes.packageName)
        assertTrue(parsedFromBytes.isBase)
        assertNull(parsedFromBytes.splitName)
        assertEquals(264932035, parsedFromBytes.versionCode)
        assertEquals(0, parsedFromBytes.versionCodeMajor)
        assertEquals(264932035L, parsedFromBytes.longVersionCode)
        assertEquals(2, parsedFromBytes.revisionCode)

        val largeApk = writeZip("gms_base.apk") { zos ->
            zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zos.write(largeAxml)
            zos.closeEntry()
        }
        val parsedFromApk = BinaryAndroidManifestParser.parseFromApkFile(largeApk)
        assertEquals(parsedFromBytes, parsedFromApk)
    }

    @Test
    fun `rejects oversized AndroidManifest and duplicate package attributes`() {
        val hugeBytes = ByteArray(BinaryAndroidManifestParser.MAX_MANIFEST_UNCOMPRESSED_BYTES + 64)
        val oversizedApk = writeZip("oversized.apk") { zos ->
            zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zos.write(hugeBytes)
            zos.closeEntry()
        }
        assertEquals(
            ApkIntegrityException.Reason.INVALID_ARCHIVE,
            assertThrows(ApkIntegrityException::class.java) {
                BinaryAndroidManifestParser.parseFromApkFile(oversizedApk)
            }.reason
        )
        assertEquals(
            ApkIntegrityException.Reason.INVALID_ARCHIVE,
            assertThrows(ApkIntegrityException::class.java) {
                BinaryAndroidManifestParser.parseManifestBytes(hugeBytes, "oversized.apk")
            }.reason
        )

        val dupPackageAxml = buildTestBinaryManifest(
            packageName = "com.example.good",
            duplicatePackageName = "com.example.evil",
            versionCode = 5
        )
        assertEquals(
            ApkIntegrityException.Reason.INVALID_ARCHIVE,
            assertThrows(ApkIntegrityException::class.java) {
                BinaryAndroidManifestParser.parseManifestBytes(dupPackageAxml)
            }.reason
        )
    }

    @Test
    fun `parses UTF-8 string pools including multibyte characters and 2-byte varint lengths`() {
        val longSplitSuffix = "feature_" + "x".repeat(160) // > 128 bytes triggers 2-byte UTF-8 varint length
        val utf8Axml = buildTestBinaryManifest(
            packageName = "com.example.utf8pool",
            splitName = longSplitSuffix,
            configForSplit = "base_äöü_日本語",
            versionCode = 12345,
            versionCodeMajor = 2,
            revisionCode = 7,
            useUtf8Pool = true
        )
        val parsed = BinaryAndroidManifestParser.parseManifestBytes(utf8Axml, "utf8_base.apk")
        assertEquals("com.example.utf8pool", parsed.packageName)
        assertEquals(longSplitSuffix, parsed.splitName)
        assertEquals("base_äöü_日本語", parsed.configForSplit)
        assertEquals(12345, parsed.versionCode)
        assertEquals(2, parsed.versionCodeMajor)
        assertEquals((2L shl 32) or 12345L, parsed.longVersionCode)
        assertEquals(7, parsed.revisionCode)
    }

    @Test
    fun `parses 2-word UTF-16 string pool lengths and hex or string version attributes without resource map`() {
        val twoWordUtf16Split = "config_" + "a".repeat(40)
        val hexAndStringAxml = buildTestBinaryManifest(
            packageName = "com.example.hexver",
            splitName = twoWordUtf16Split,
            versionCode = 0x1A2B,
            versionDataType = 0x11, // TYPE_INT_HEX
            versionCodeMajorString = "0x0003",
            revisionCodeString = "99",
            includeResourceMap = false,
            forceTwoWordUtf16Length = true
        )
        val parsed = BinaryAndroidManifestParser.parseManifestBytes(hexAndStringAxml, "hexver.apk")
        assertEquals("com.example.hexver", parsed.packageName)
        assertEquals(twoWordUtf16Split, parsed.splitName)
        assertEquals(0x1A2B, parsed.versionCode)
        assertEquals(3, parsed.versionCodeMajor)
        assertEquals((3L shl 32) or 0x1A2BL, parsed.longVersionCode)
        assertEquals(99, parsed.revisionCode)
    }

    @Test
    fun `isSafeZipEntryName and parseFromApkFile reject Zip-Slip variants, missing or empty files, non-ZIP data, and directory manifest`() {
        assertFalse(BinaryAndroidManifestParser.isSafeZipEntryName(null))
        assertFalse(BinaryAndroidManifestParser.isSafeZipEntryName(""))
        assertFalse(BinaryAndroidManifestParser.isSafeZipEntryName("classes\u0000.dex"))
        assertFalse(BinaryAndroidManifestParser.isSafeZipEntryName("/AndroidManifest.xml"))
        assertFalse(BinaryAndroidManifestParser.isSafeZipEntryName("\\AndroidManifest.xml"))
        assertFalse(BinaryAndroidManifestParser.isSafeZipEntryName("res\\layout\\main.xml"))
        assertFalse(BinaryAndroidManifestParser.isSafeZipEntryName("./AndroidManifest.xml"))
        assertFalse(BinaryAndroidManifestParser.isSafeZipEntryName("res/../AndroidManifest.xml"))
        assertFalse(BinaryAndroidManifestParser.isSafeZipEntryName("res//layout.xml"))
        assertTrue(BinaryAndroidManifestParser.isSafeZipEntryName("res/"))
        assertTrue(BinaryAndroidManifestParser.isSafeZipEntryName("res/drawable/icon.png"))

        // Missing file
        val missing = File(tempFolder.root, "does_not_exist.apk")
        assertEquals(
            ApkIntegrityException.Reason.INVALID_ARCHIVE,
            assertThrows(ApkIntegrityException::class.java) {
                BinaryAndroidManifestParser.parseFromApkFile(missing)
            }.reason
        )

        // Empty 0-byte file
        val empty = tempFolder.newFile("empty.apk")
        assertEquals(
            ApkIntegrityException.Reason.INVALID_ARCHIVE,
            assertThrows(ApkIntegrityException::class.java) {
                BinaryAndroidManifestParser.parseFromApkFile(empty)
            }.reason
        )

        // Non-ZIP garbage file
        val nonZip = tempFolder.newFile("garbage.apk").apply { writeBytes("NOT-A-ZIP".toByteArray()) }
        assertEquals(
            ApkIntegrityException.Reason.INVALID_ARCHIVE,
            assertThrows(ApkIntegrityException::class.java) {
                BinaryAndroidManifestParser.parseFromApkFile(nonZip)
            }.reason
        )

        // AndroidManifest.xml/ as directory entry
        val dirManifest = writeZip("dir_manifest.apk") { zos ->
            zos.putNextEntry(ZipEntry("AndroidManifest.xml/"))
            zos.closeEntry()
        }
        assertEquals(
            ApkIntegrityException.Reason.INVALID_ARCHIVE,
            assertThrows(ApkIntegrityException::class.java) {
                BinaryAndroidManifestParser.parseFromApkFile(dirManifest)
            }.reason
        )
    }

    @Test
    fun `rejects malformed AXML chunks, string pools, wrong root elements, duplicate manifest nodes, and duplicate attributes`() {
        // 1. Buffer < 8 bytes & wrong root chunk magic
        assertThrows(ApkIntegrityException::class.java) {
            BinaryAndroidManifestParser.parseManifestBytes(byteArrayOf(1, 2, 3))
        }
        assertThrows(ApkIntegrityException::class.java) {
            BinaryAndroidManifestParser.parseManifestBytes(byteArrayOf(9, 0, 8, 0, 8, 0, 0, 0))
        }

        // 2. Malformed root header bounds (declaredTotalSize > actual size)
        val badRootBounds = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(0x0003).putShort(8).putInt(64).array()
        assertThrows(ApkIntegrityException::class.java) {
            BinaryAndroidManifestParser.parseManifestBytes(badRootBounds)
        }

        // 3. Corrupt child chunk size (< 8)
        val badChildSize = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(0x0003).putShort(8).putInt(16)
            .putShort(0x0001).putShort(8).putInt(4)
            .array()
        assertThrows(ApkIntegrityException::class.java) {
            BinaryAndroidManifestParser.parseManifestBytes(badChildSize)
        }

        // 4. Malformed string pool header (< 28 bytes) & zero string count
        val shortPoolHeader = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(0x0003).putShort(8).putInt(24)
            .putShort(0x0001).putShort(16).putInt(16).putLong(0L)
            .array()
        assertThrows(ApkIntegrityException::class.java) {
            BinaryAndroidManifestParser.parseManifestBytes(shortPoolHeader)
        }

        val zeroStringCount = ByteBuffer.allocate(36).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(0x0003).putShort(8).putInt(36)
            .putShort(0x0001).putShort(28).putInt(28)
            .putInt(0).putInt(0).putInt(0).putInt(28).putInt(0)
            .array()
        assertThrows(ApkIntegrityException::class.java) {
            BinaryAndroidManifestParser.parseManifestBytes(zeroStringCount)
        }

        // 5. Wrong root element (<application> instead of <manifest>), invalid package name, and duplicate <manifest>
        assertThrows(ApkIntegrityException::class.java) {
            BinaryAndroidManifestParser.parseManifestBytes(
                buildTestBinaryManifest(packageName = "com.example.ok", rootElementName = "application")
            )
        }
        assertThrows(ApkIntegrityException::class.java) {
            BinaryAndroidManifestParser.parseManifestBytes(
                buildTestBinaryManifest(packageName = "invalid_single_segment_pkg")
            )
        }
        assertThrows(ApkIntegrityException::class.java) {
            BinaryAndroidManifestParser.parseManifestBytes(
                buildTestBinaryManifest(packageName = "com.example.ok", appendSecondManifestElement = true)
            )
        }

        // 6. Duplicate split, configForSplit, versionCode, versionCodeMajor, and revisionCode attributes
        assertThrows(ApkIntegrityException::class.java) {
            BinaryAndroidManifestParser.parseManifestBytes(
                buildTestBinaryManifest(packageName = "com.example.ok", splitName = "s1", duplicateSplit = true)
            )
        }
        assertThrows(ApkIntegrityException::class.java) {
            BinaryAndroidManifestParser.parseManifestBytes(
                buildTestBinaryManifest(packageName = "com.example.ok", configForSplit = "base", duplicateConfigForSplit = true)
            )
        }
        assertThrows(ApkIntegrityException::class.java) {
            BinaryAndroidManifestParser.parseManifestBytes(
                buildTestBinaryManifest(packageName = "com.example.ok", versionCode = 1, duplicateVersionCode = true)
            )
        }
        assertThrows(ApkIntegrityException::class.java) {
            BinaryAndroidManifestParser.parseManifestBytes(
                buildTestBinaryManifest(packageName = "com.example.ok", versionCodeMajor = 1, duplicateVersionCodeMajor = true)
            )
        }
        assertThrows(ApkIntegrityException::class.java) {
            BinaryAndroidManifestParser.parseManifestBytes(
                buildTestBinaryManifest(packageName = "com.example.ok", revisionCode = 1, duplicateRevisionCode = true)
            )
        }
    }

    private fun writeZip(name: String, block: (ZipOutputStream) -> Unit): File {
        val file = tempFolder.newFile(name)
        ZipOutputStream(file.outputStream()).use(block)
        return file
    }

    private fun encodeUtf8Varint(out: ByteArrayOutputStream, length: Int) {
        if (length >= 0x80) {
            out.write(((length ushr 8) and 0x7F) or 0x80)
            out.write(length and 0xFF)
        } else {
            out.write(length and 0x7F)
        }
    }

    private fun buildTestBinaryManifest(
        packageName: String,
        splitName: String? = null,
        configForSplit: String? = null,
        versionCode: Int? = null,
        versionCodeMajor: Int? = null,
        revisionCode: Int? = null,
        duplicatePackageName: String? = null,
        extraStringPoolEntries: Int = 0,
        useUtf8Pool: Boolean = false,
        forceTwoWordUtf16Length: Boolean = false,
        versionDataType: Int = 0x10,
        versionCodeMajorString: String? = null,
        revisionCodeString: String? = null,
        includeResourceMap: Boolean = true,
        rootElementName: String = "manifest",
        appendSecondManifestElement: Boolean = false,
        duplicateSplit: Boolean = false,
        duplicateConfigForSplit: Boolean = false,
        duplicateVersionCode: Boolean = false,
        duplicateVersionCodeMajor: Boolean = false,
        duplicateRevisionCode: Boolean = false
    ): ByteArray {
        val androidNs = "http://schemas.android.com/apk/res/android"
        // Keep resource-mapped attribute names at indices 0..2 matching resourceMap
        val strings = mutableListOf(
            "versionCode",
            "versionCodeMajor",
            "revisionCode",
            androidNs,
            rootElementName,
            "package",
            "split",
            "configForSplit",
            packageName
        )
        val splitIdx = splitName?.let { strings.add(it); strings.lastIndex } ?: -1
        val cfgIdx = configForSplit?.let { strings.add(it); strings.lastIndex } ?: -1
        val dupPkgIdx = duplicatePackageName?.let { strings.add(it); strings.lastIndex } ?: -1
        val verMajorStrIdx = versionCodeMajorString?.let { strings.add(it); strings.lastIndex } ?: -1
        val revStrIdx = revisionCodeString?.let { strings.add(it); strings.lastIndex } ?: -1
        repeat(extraStringPoolEntries) { idx ->
            strings.add("com.google.android.gms.component.Entry_${idx.toString().padStart(25, '0')}")
        }

        val encodedStrings = strings.map { s ->
            if (useUtf8Pool) {
                val utf8 = s.toByteArray(Charsets.UTF_8)
                ByteArrayOutputStream().apply {
                    encodeUtf8Varint(this, s.length)
                    encodeUtf8Varint(this, utf8.size)
                    write(utf8)
                    write(0)
                }.toByteArray()
            } else {
                val utf16 = s.toByteArray(Charsets.UTF_16LE)
                ByteArrayOutputStream().apply {
                    if (forceTwoWordUtf16Length && s.length >= 32) {
                        val high = ((s.length ushr 16) and 0x7FFF) or 0x8000
                        val low = s.length and 0xFFFF
                        write(high and 0xFF)
                        write((high ushr 8) and 0xFF)
                        write(low and 0xFF)
                        write((low ushr 8) and 0xFF)
                    } else {
                        write(s.length and 0xFF)
                        write((s.length ushr 8) and 0xFF)
                    }
                    write(utf16)
                    write(0)
                    write(0)
                }.toByteArray()
            }
        }
        val poolData = ByteArrayOutputStream()
        val offsets = IntArray(encodedStrings.size)
        for (i in encodedStrings.indices) {
            offsets[i] = poolData.size()
            poolData.write(encodedStrings[i])
        }
        while (poolData.size() % 4 != 0) poolData.write(0)
        val poolHeaderSize = 28
        val stringsStart = poolHeaderSize + offsets.size * 4
        val poolChunkSize = stringsStart + poolData.size()
        val poolBuf = ByteBuffer.allocate(poolChunkSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0001)
            putShort(poolHeaderSize.toShort())
            putInt(poolChunkSize)
            putInt(strings.size)
            putInt(0)
            putInt(if (useUtf8Pool) 0x100 else 0)
            putInt(stringsStart)
            putInt(0)
            offsets.forEach { putInt(it) }
            put(poolData.toByteArray())
        }.array()

        val resBuf = if (includeResourceMap) {
            val resIds = intArrayOf(0x0101021b, 0x01010576, 0x010104d5)
            val resChunkSize = 8 + resIds.size * 4
            ByteBuffer.allocate(resChunkSize).order(ByteOrder.LITTLE_ENDIAN).apply {
                putShort(0x0180)
                putShort(8)
                putInt(resChunkSize)
                resIds.forEach { putInt(it) }
            }.array()
        } else {
            ByteArray(0)
        }

        data class Attr(val nsIdx: Int, val nameIdx: Int, val rawValIdx: Int, val dataType: Int, val data: Int)
        val attrs = mutableListOf<Attr>()
        attrs += Attr(-1, 5, 8, 0x03, 8)
        if (dupPkgIdx >= 0) attrs += Attr(-1, 5, dupPkgIdx, 0x03, dupPkgIdx)
        if (splitIdx >= 0) {
            attrs += Attr(-1, 6, splitIdx, 0x03, splitIdx)
            if (duplicateSplit) attrs += Attr(-1, 6, splitIdx, 0x03, splitIdx)
        }
        if (cfgIdx >= 0) {
            attrs += Attr(-1, 7, cfgIdx, 0x03, cfgIdx)
            if (duplicateConfigForSplit) attrs += Attr(-1, 7, cfgIdx, 0x03, cfgIdx)
        }
        if (versionCode != null) {
            attrs += Attr(3, 0, -1, versionDataType, versionCode)
            if (duplicateVersionCode) attrs += Attr(3, 0, -1, versionDataType, versionCode)
        }
        if (verMajorStrIdx >= 0) {
            attrs += Attr(3, 1, verMajorStrIdx, 0x03, verMajorStrIdx)
        } else if (versionCodeMajor != null) {
            attrs += Attr(3, 1, -1, versionDataType, versionCodeMajor)
            if (duplicateVersionCodeMajor) attrs += Attr(3, 1, -1, versionDataType, versionCodeMajor)
        }
        if (revStrIdx >= 0) {
            attrs += Attr(3, 2, revStrIdx, 0x03, revStrIdx)
        } else if (revisionCode != null) {
            attrs += Attr(3, 2, -1, versionDataType, revisionCode)
            if (duplicateRevisionCode) attrs += Attr(3, 2, -1, versionDataType, revisionCode)
        }

        val startElemChunkSize = 16 + 20 + attrs.size * 20
        val startElemBuf = ByteBuffer.allocate(startElemChunkSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0102)
            putShort(16)
            putInt(startElemChunkSize)
            putInt(1)
            putInt(-1)
            putInt(-1) // elem ns
            putInt(4) // rootElementName
            putShort(20)
            putShort(20)
            putShort(attrs.size.toShort())
            putShort(0)
            putShort(0)
            putShort(0)
            for (a in attrs) {
                putInt(a.nsIdx)
                putInt(a.nameIdx)
                putInt(a.rawValIdx)
                putShort(8)
                put(0)
                put(a.dataType.toByte())
                putInt(a.data)
            }
        }.array()

        val secondManifestBuf = if (appendSecondManifestElement) startElemBuf else ByteArray(0)

        val endElemBuf = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0103)
            putShort(16)
            putInt(24)
            putInt(1)
            putInt(-1)
            putInt(-1)
            putInt(4)
        }.array()

        val totalSize = 8 + poolBuf.size + resBuf.size + startElemBuf.size + secondManifestBuf.size + endElemBuf.size
        return ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0003)
            putShort(8)
            putInt(totalSize)
            put(poolBuf)
            put(resBuf)
            put(startElemBuf)
            put(secondManifestBuf)
            put(endElemBuf)
        }.array()
    }
}
