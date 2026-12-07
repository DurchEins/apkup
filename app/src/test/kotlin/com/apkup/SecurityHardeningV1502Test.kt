package com.apkup

import com.apkup.util.Downloader
import com.apkup.util.RollbackBackupManager
import com.apkup.util.RollbackBackupMeta
import com.apkup.util.computeShortApkSha256
import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SecurityHardeningV1502Test {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `getReadyStagingFiles rejects header-only ready marker without file hashes`() {
        val baseDir = tempFolder.newFolder("cache")
        val staging = File(baseDir, "download_staging_42").apply { mkdirs() }
        File(staging, "base.apk").writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04))
        File(staging, Downloader.READY_MARKER_FILE).writeText("100:${System.currentTimeMillis()}\n")

        val result = Downloader.getReadyStagingFiles(baseDir, updateId = 42, versionCode = 100L)
        assertNull("Header-only .ready marker without hashes must be rejected", result)
        assertFalse("Staging dir with invalid .ready marker should be purged", staging.exists())
    }

    @Test
    fun `computeShortApkSha256 computes deterministic 8-char hash across repeated calls`() {
        val apkFile = tempFolder.newFile("sample.apk").apply {
            writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x01, 0x02))
        }
        val first = computeShortApkSha256(apkFile.absolutePath, lastUpdateTime = 123L)
        val second = computeShortApkSha256(apkFile.absolutePath, lastUpdateTime = 123L)
        assertEquals(8, first.length)
        assertEquals(first, second)
    }

    @Test
    fun `readMetaForBackupTarget reads recorded per-file sha256 hashes`() {
        val backupDir = tempFolder.newFolder("com.example.app")
        val meta = RollbackBackupMeta(
            packageName = "com.example.app",
            versionCode = 12L,
            fileSha256 = mapOf("base.apk" to "abcd1234")
        )
        File(backupDir, "meta.json").writeText(Gson().toJson(meta))

        val loaded = RollbackBackupManager.readMetaForBackupTarget(backupDir)
        assertNotNull(loaded)
        assertEquals("abcd1234", loaded?.fileSha256?.get("base.apk"))
        assertTrue(loaded?.fileSha256?.containsKey("base.apk") == true)
    }
}
