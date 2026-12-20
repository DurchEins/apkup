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

    private fun writeZip(name: String, block: (ZipOutputStream) -> Unit): File {
        val file = tempFolder.newFile(name)
        ZipOutputStream(file.outputStream()).use(block)
        return file
    }

    private fun buildTestBinaryManifest(
        packageName: String,
        splitName: String? = null,
        configForSplit: String? = null,
        versionCode: Int? = null,
        versionCodeMajor: Int? = null,
        revisionCode: Int? = null,
        duplicatePackageName: String? = null,
        extraStringPoolEntries: Int = 0
    ): ByteArray {
        val androidNs = "http://schemas.android.com/apk/res/android"
        // Keep resource-mapped attribute names at indices 0..2 matching resourceMap
        val strings = mutableListOf(
            "versionCode",
            "versionCodeMajor",
            "revisionCode",
            androidNs,
            "manifest",
            "package",
            "split",
            "configForSplit",
            packageName
        )
        val splitIdx = splitName?.let { strings.add(it); strings.lastIndex } ?: -1
        val cfgIdx = configForSplit?.let { strings.add(it); strings.lastIndex } ?: -1
        val dupPkgIdx = duplicatePackageName?.let { strings.add(it); strings.lastIndex } ?: -1
        repeat(extraStringPoolEntries) { idx ->
            strings.add("com.google.android.gms.component.Entry_${idx.toString().padStart(25, '0')}")
        }

        val encodedStrings = strings.map { s ->
            val utf16 = s.toByteArray(Charsets.UTF_16LE)
            ByteArrayOutputStream().apply {
                write(s.length and 0xFF)
                write((s.length ushr 8) and 0xFF)
                write(utf16)
                write(0)
                write(0)
            }.toByteArray()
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
            putInt(0) // UTF-16
            putInt(stringsStart)
            putInt(0)
            offsets.forEach { putInt(it) }
            put(poolData.toByteArray())
        }.array()

        val resIds = intArrayOf(0x0101021b, 0x01010576, 0x010104d5)
        val resChunkSize = 8 + resIds.size * 4
        val resBuf = ByteBuffer.allocate(resChunkSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0180)
            putShort(8)
            putInt(resChunkSize)
            resIds.forEach { putInt(it) }
        }.array()

        data class Attr(val nsIdx: Int, val nameIdx: Int, val rawValIdx: Int, val dataType: Int, val data: Int)
        val attrs = mutableListOf<Attr>()
        attrs += Attr(-1, 5, 8, 0x03, 8)
        if (dupPkgIdx >= 0) attrs += Attr(-1, 5, dupPkgIdx, 0x03, dupPkgIdx)
        if (splitIdx >= 0) attrs += Attr(-1, 6, splitIdx, 0x03, splitIdx)
        if (cfgIdx >= 0) attrs += Attr(-1, 7, cfgIdx, 0x03, cfgIdx)
        if (versionCode != null) attrs += Attr(3, 0, -1, 0x10, versionCode)
        if (versionCodeMajor != null) attrs += Attr(3, 1, -1, 0x10, versionCodeMajor)
        if (revisionCode != null) attrs += Attr(3, 2, -1, 0x10, revisionCode)

        val startElemChunkSize = 16 + 20 + attrs.size * 20
        val startElemBuf = ByteBuffer.allocate(startElemChunkSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0102)
            putShort(16)
            putInt(startElemChunkSize)
            putInt(1)
            putInt(-1)
            putInt(-1) // elem ns
            putInt(4) // "manifest"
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

        val endElemBuf = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0103)
            putShort(16)
            putInt(24)
            putInt(1)
            putInt(-1)
            putInt(-1)
            putInt(4)
        }.array()

        val totalSize = 8 + poolBuf.size + resBuf.size + startElemBuf.size + endElemBuf.size
        return ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0003)
            putShort(8)
            putInt(totalSize)
            put(poolBuf)
            put(resBuf)
            put(startElemBuf)
            put(endElemBuf)
        }.array()
    }
}
