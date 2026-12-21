package com.apkup

import com.apkup.util.PlayIntegrityProtectionDetector
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PlayIntegrityProtectionDetectorTest {

    @Test
    fun isPairipEntryName_matchesNativeAndAssetMarkersOnly() {
        assertTrue(PlayIntegrityProtectionDetector.isPairipEntryName("lib/arm64-v8a/libpairipcore.so"))
        assertTrue(PlayIntegrityProtectionDetector.isPairipEntryName("lib/armeabi-v7a/libpairipcore.so"))
        assertTrue(PlayIntegrityProtectionDetector.isPairipEntryName("LIB/X86_64/LIBPAIRIPCORE.SO"))
        assertTrue(PlayIntegrityProtectionDetector.isPairipEntryName("assets/pairip/config.bin"))
        assertTrue(PlayIntegrityProtectionDetector.isPairipEntryName("libpairipcore.so"))

        assertFalse(PlayIntegrityProtectionDetector.isPairipEntryName(""))
        assertFalse(PlayIntegrityProtectionDetector.isPairipEntryName("lib/arm64-v8a/libcrypto.so"))
        assertFalse(PlayIntegrityProtectionDetector.isPairipEntryName("classes.dex"))
        assertFalse(PlayIntegrityProtectionDetector.isPairipEntryName("assets/other/file.txt"))
    }

    @Test
    fun hasPairipProtection_detectsPairipInsideApkZipAndIgnoresNormalApks() {
        val tempDir = Files.createTempDirectory("pairip_test_").toFile()
        try {
            val protectedApk = File(tempDir, "protected.apk")
            ZipOutputStream(FileOutputStream(protectedApk)).use { zos ->
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write(byteArrayOf(1, 2, 3))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("lib/arm64-v8a/libpairipcore.so"))
                zos.write(byteArrayOf(0x7F, 0x45, 0x4C, 0x46))
                zos.closeEntry()
            }

            val cleanApk = File(tempDir, "clean.apk")
            ZipOutputStream(FileOutputStream(cleanApk)).use { zos ->
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write(byteArrayOf(1, 2, 3))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("lib/arm64-v8a/libapp.so"))
                zos.write(byteArrayOf(0x7F, 0x45, 0x4C, 0x46))
                zos.closeEntry()
            }

            val invalidFile = File(tempDir, "not_a_zip.apk").apply {
                writeText("not-a-zip")
            }

            assertTrue(PlayIntegrityProtectionDetector.hasPairipProtection(listOf(protectedApk)))
            assertTrue(PlayIntegrityProtectionDetector.hasPairipProtection(listOf(cleanApk, protectedApk)))
            assertFalse(PlayIntegrityProtectionDetector.hasPairipProtection(listOf(cleanApk)))
            assertFalse(PlayIntegrityProtectionDetector.hasPairipProtection(listOf(invalidFile)))
            assertFalse(PlayIntegrityProtectionDetector.hasPairipProtection(emptyList()))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
