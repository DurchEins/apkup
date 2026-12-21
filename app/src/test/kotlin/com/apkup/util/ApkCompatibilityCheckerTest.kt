package com.apkup.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ApkCompatibilityCheckerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun writeValidZip(file: File, entries: Map<String, ByteArray>): File {
        ZipOutputStream(FileOutputStream(file)).use { zos ->
            for ((name, content) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content)
                zos.closeEntry()
            }
        }
        return file
    }

    @Test
    fun `evaluate fails closed when minSdkVersion is zero or negative`() {
        for (invalidMinSdk in listOf(0, -1)) {
            val result = ApkCompatibilityChecker.evaluate(
                minSdkVersion = invalidMinSdk,
                targetSdkVersion = 34,
                bundledAbis = setOf("arm64-v8a"),
                deviceSdkInt = 35,
                deviceSupportedAbis = listOf("arm64-v8a")
            )
            assertFalse(result.isCompatible)
            assertEquals(ApkCompatibilityResult.FailureReason.UNREADABLE_ARCHIVE, result.failureReason)
            assertFalse(result.needsLowTargetSdkBypass)
        }
    }

    @Test
    fun `evaluate fails closed when targetSdkVersion is zero or negative`() {
        for (invalidTargetSdk in listOf(0, -5)) {
            val result = ApkCompatibilityChecker.evaluate(
                minSdkVersion = 24,
                targetSdkVersion = invalidTargetSdk,
                bundledAbis = emptySet(),
                deviceSdkInt = 35,
                deviceSupportedAbis = listOf("arm64-v8a")
            )
            assertFalse(result.isCompatible)
            assertEquals(ApkCompatibilityResult.FailureReason.UNREADABLE_ARCHIVE, result.failureReason)
            assertFalse(result.needsLowTargetSdkBypass)
        }
    }

    @Test
    fun `evaluate accepts valid universal APK with empty ABIs`() {
        val result = ApkCompatibilityChecker.evaluate(
            minSdkVersion = 24,
            targetSdkVersion = 35,
            bundledAbis = emptySet(),
            deviceSdkInt = 35,
            deviceSupportedAbis = listOf("arm64-v8a")
        )
        assertTrue(result.isCompatible)
        assertNull(result.failureReason)
        assertTrue(result.apkAbis.isEmpty())
        assertFalse(result.needsLowTargetSdkBypass)
    }

    @Test
    fun `extractBundledAbis returns empty set for valid universal APK without lib entries`() {
        val apk = writeValidZip(
            File(tempFolder.root, "universal.apk"),
            mapOf(
                "AndroidManifest.xml" to byteArrayOf(1, 2, 3),
                "classes.dex" to byteArrayOf(4, 5, 6)
            )
        )

        val abis = ApkCompatibilityChecker.extractBundledAbis(listOf(apk))
        assertEquals(emptySet<String>(), abis)
    }

    @Test
    fun `extractBundledAbis extracts ABIs across base and split APKs`() {
        val base = writeValidZip(
            File(tempFolder.root, "base.apk"),
            mapOf("AndroidManifest.xml" to byteArrayOf(1))
        )
        val split = writeValidZip(
            File(tempFolder.root, "config.arm64_v8a.apk"),
            mapOf("lib/arm64-v8a/libnative.so" to byteArrayOf(1, 2, 3))
        )

        val abis = ApkCompatibilityChecker.extractBundledAbis(listOf(base, split))
        assertEquals(setOf("arm64-v8a"), abis)
    }

    @Test
    fun `extractBundledAbis returns null for corrupt, truncated, or missing APK`() {
        val corrupt = File(tempFolder.root, "corrupt.apk").apply {
            writeText("not a zip archive")
        }
        assertNull(ApkCompatibilityChecker.extractBundledAbis(listOf(corrupt)))

        val valid = writeValidZip(
            File(tempFolder.root, "valid.apk"),
            mapOf("classes.dex" to ByteArray(256) { it.toByte() })
        )
        val fullBytes = valid.readBytes()
        val truncated = File(tempFolder.root, "truncated.apk").apply {
            writeBytes(fullBytes.copyOf(fullBytes.size / 2))
        }
        assertNull(ApkCompatibilityChecker.extractBundledAbis(listOf(truncated)))

        val missing = File(tempFolder.root, "does-not-exist.apk")
        assertNull(ApkCompatibilityChecker.extractBundledAbis(listOf(missing)))
    }

    @Test
    fun `extractBundledAbis returns null when a single split in bundle is corrupt`() {
        val base = writeValidZip(
            File(tempFolder.root, "base.apk"),
            mapOf("AndroidManifest.xml" to byteArrayOf(1))
        )
        val brokenSplit = File(tempFolder.root, "config.arm64_v8a.apk").apply {
            writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00))
        }

        assertNull(ApkCompatibilityChecker.extractBundledAbis(listOf(base, brokenSplit)))
    }

    @Test
    fun `extractBundledAbis returns null when ZIP entry limit is exceeded`() {
        val apk = writeValidZip(
            File(tempFolder.root, "many-entries.apk"),
            mapOf(
                "entry1.txt" to byteArrayOf(1),
                "entry2.txt" to byteArrayOf(2),
                "entry3.txt" to byteArrayOf(3)
            )
        )

        assertNull(ApkCompatibilityChecker.extractBundledAbis(listOf(apk), maxEntriesPerApk = 2))
        assertEquals(
            emptySet<String>(),
            ApkCompatibilityChecker.extractBundledAbis(listOf(apk), maxEntriesPerApk = 3)
        )
    }

    @Test
    fun `checkStagedTarget fails closed with UNREADABLE_ARCHIVE for empty directory or non-APK files`() {
        val emptyDir = tempFolder.newFolder("empty-stage")
        val emptyResult = ApkCompatibilityChecker.checkStagedTarget(
            target = emptyDir,
            deviceSdkInt = 35,
            deviceSupportedAbis = listOf("arm64-v8a"),
            readSdkMetadata = { ApkSdkMetadata(24, 35) }
        )
        assertFalse(emptyResult.isCompatible)
        assertEquals(ApkCompatibilityResult.FailureReason.UNREADABLE_ARCHIVE, emptyResult.failureReason)
        assertFalse(emptyResult.needsLowTargetSdkBypass)

        val nonApkDir = tempFolder.newFolder("non-apk-stage")
        File(nonApkDir, "readme.txt").writeText("hello")
        val nonApkResult = ApkCompatibilityChecker.checkStagedTarget(
            target = nonApkDir,
            deviceSdkInt = 35,
            deviceSupportedAbis = listOf("arm64-v8a"),
            readSdkMetadata = { ApkSdkMetadata(24, 35) }
        )
        assertFalse(nonApkResult.isCompatible)
        assertEquals(ApkCompatibilityResult.FailureReason.UNREADABLE_ARCHIVE, nonApkResult.failureReason)
    }

    @Test
    fun `checkStagedTarget fails closed when SDK metadata cannot be parsed or has non-positive values`() {
        val apk = writeValidZip(
            File(tempFolder.root, "valid-universal.apk"),
            mapOf("AndroidManifest.xml" to byteArrayOf(1))
        )

        val nullMetadataResult = ApkCompatibilityChecker.checkStagedTarget(
            target = apk,
            deviceSdkInt = 35,
            deviceSupportedAbis = listOf("arm64-v8a"),
            readSdkMetadata = { null }
        )
        assertFalse(nullMetadataResult.isCompatible)
        assertEquals(ApkCompatibilityResult.FailureReason.UNREADABLE_ARCHIVE, nullMetadataResult.failureReason)
        assertFalse(nullMetadataResult.needsLowTargetSdkBypass)

        val zeroMinSdkResult = ApkCompatibilityChecker.checkStagedTarget(
            target = apk,
            deviceSdkInt = 35,
            deviceSupportedAbis = listOf("arm64-v8a"),
            readSdkMetadata = { ApkSdkMetadata(minSdkVersion = 0, targetSdkVersion = 34) }
        )
        assertFalse(zeroMinSdkResult.isCompatible)
        assertEquals(ApkCompatibilityResult.FailureReason.UNREADABLE_ARCHIVE, zeroMinSdkResult.failureReason)
        assertFalse(zeroMinSdkResult.needsLowTargetSdkBypass)

        val zeroTargetSdkResult = ApkCompatibilityChecker.checkStagedTarget(
            target = apk,
            deviceSdkInt = 35,
            deviceSupportedAbis = listOf("arm64-v8a"),
            readSdkMetadata = { ApkSdkMetadata(minSdkVersion = 24, targetSdkVersion = 0) }
        )
        assertFalse(zeroTargetSdkResult.isCompatible)
        assertEquals(ApkCompatibilityResult.FailureReason.UNREADABLE_ARCHIVE, zeroTargetSdkResult.failureReason)
        assertFalse(zeroTargetSdkResult.needsLowTargetSdkBypass)
    }

    @Test
    fun `checkStagedTarget fails closed for corrupt single APK and corrupt split bundle`() {
        val corruptApk = File(tempFolder.root, "corrupt-single.apk").apply {
            writeText("corrupted payload")
        }
        val singleResult = ApkCompatibilityChecker.checkStagedTarget(
            target = corruptApk,
            deviceSdkInt = 35,
            deviceSupportedAbis = listOf("arm64-v8a"),
            readSdkMetadata = { ApkSdkMetadata(minSdkVersion = 24, targetSdkVersion = 35) }
        )
        assertFalse(singleResult.isCompatible)
        assertEquals(ApkCompatibilityResult.FailureReason.UNREADABLE_ARCHIVE, singleResult.failureReason)
        assertFalse(singleResult.needsLowTargetSdkBypass)

        val splitDir = tempFolder.newFolder("corrupt-split-stage")
        writeValidZip(
            File(splitDir, "base.apk"),
            mapOf("AndroidManifest.xml" to byteArrayOf(1))
        )
        File(splitDir, "config.arm64_v8a.apk").writeText("broken split")

        val splitResult = ApkCompatibilityChecker.checkStagedTarget(
            target = splitDir,
            deviceSdkInt = 35,
            deviceSupportedAbis = listOf("arm64-v8a"),
            readSdkMetadata = { ApkSdkMetadata(minSdkVersion = 24, targetSdkVersion = 35) }
        )
        assertFalse(splitResult.isCompatible)
        assertEquals(ApkCompatibilityResult.FailureReason.UNREADABLE_ARCHIVE, splitResult.failureReason)
        assertFalse(splitResult.needsLowTargetSdkBypass)
    }

    @Test
    fun `checkStagedTarget allows valid universal APK and valid matching split bundle`() {
        val universalApk = writeValidZip(
            File(tempFolder.root, "pure-kotlin.apk"),
            mapOf(
                "AndroidManifest.xml" to byteArrayOf(1),
                "classes.dex" to byteArrayOf(2)
            )
        )
        val universalResult = ApkCompatibilityChecker.checkStagedTarget(
            target = universalApk,
            deviceSdkInt = 35,
            deviceSupportedAbis = listOf("arm64-v8a"),
            readSdkMetadata = { ApkSdkMetadata(minSdkVersion = 24, targetSdkVersion = 35) }
        )
        assertTrue(universalResult.isCompatible)
        assertNull(universalResult.failureReason)
        assertTrue(universalResult.apkAbis.isEmpty())

        val splitDir = tempFolder.newFolder("valid-split-stage")
        writeValidZip(
            File(splitDir, "base.apk"),
            mapOf("AndroidManifest.xml" to byteArrayOf(1))
        )
        writeValidZip(
            File(splitDir, "config.arm64_v8a.apk"),
            mapOf("lib/arm64-v8a/libapp.so" to byteArrayOf(1, 2))
        )

        val splitResult = ApkCompatibilityChecker.checkStagedTarget(
            target = splitDir,
            deviceSdkInt = 35,
            deviceSupportedAbis = listOf("arm64-v8a"),
            readSdkMetadata = { ApkSdkMetadata(minSdkVersion = 24, targetSdkVersion = 35) }
        )
        assertTrue(splitResult.isCompatible)
        assertNull(splitResult.failureReason)
        assertEquals(setOf("arm64-v8a"), splitResult.apkAbis)
    }

    @Test
    fun `isPermanentDeviceIncompatibility is true only for deterministic device incompatibilities`() {
        val minSdkResult = ApkCompatibilityChecker.evaluate(
            minSdkVersion = 36,
            targetSdkVersion = 36,
            bundledAbis = setOf("arm64-v8a"),
            deviceSdkInt = 35,
            deviceSupportedAbis = listOf("arm64-v8a")
        )
        assertFalse(minSdkResult.isCompatible)
        assertEquals(ApkCompatibilityResult.FailureReason.MIN_SDK_TOO_HIGH, minSdkResult.failureReason)
        assertTrue(minSdkResult.isPermanentDeviceIncompatibility)

        val abiMismatchResult = ApkCompatibilityChecker.evaluate(
            minSdkVersion = 24,
            targetSdkVersion = 35,
            bundledAbis = setOf("x86_64"),
            deviceSdkInt = 35,
            deviceSupportedAbis = listOf("arm64-v8a")
        )
        assertFalse(abiMismatchResult.isCompatible)
        assertEquals(ApkCompatibilityResult.FailureReason.NO_MATCHING_ABI, abiMismatchResult.failureReason)
        assertTrue(abiMismatchResult.isPermanentDeviceIncompatibility)

        val unreadableResult = ApkCompatibilityChecker.evaluate(
            minSdkVersion = 0,
            targetSdkVersion = 35,
            bundledAbis = setOf("arm64-v8a"),
            deviceSdkInt = 35,
            deviceSupportedAbis = listOf("arm64-v8a")
        )
        assertFalse(unreadableResult.isCompatible)
        assertEquals(ApkCompatibilityResult.FailureReason.UNREADABLE_ARCHIVE, unreadableResult.failureReason)
        assertFalse(unreadableResult.isPermanentDeviceIncompatibility)

        val compatibleResult = ApkCompatibilityChecker.evaluate(
            minSdkVersion = 24,
            targetSdkVersion = 35,
            bundledAbis = setOf("arm64-v8a"),
            deviceSdkInt = 35,
            deviceSupportedAbis = listOf("arm64-v8a")
        )
        assertTrue(compatibleResult.isCompatible)
        assertFalse(compatibleResult.isPermanentDeviceIncompatibility)

        val nullReasonFailClosed = ApkCompatibilityResult(isCompatible = false, failureReason = null)
        assertFalse(nullReasonFailClosed.isPermanentDeviceIncompatibility)
    }
}
