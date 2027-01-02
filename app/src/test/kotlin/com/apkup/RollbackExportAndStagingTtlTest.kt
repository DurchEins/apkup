package com.apkup

import android.content.Context
import android.content.ContextWrapper
import com.apkup.util.ApkIntegrityVerifier
import com.apkup.util.Downloader
import com.apkup.util.InstalledPackageBackupSource
import com.apkup.util.RollbackBackupManager
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import okhttp3.OkHttpClient
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipInputStream

class RollbackExportAndStagingTtlTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `RollbackBackupManager exportBackupToStream handles single APK sorted split ZIP and error guards`() {
        val filesDir = tempFolder.newFolder("rb_files")
        val fakeContext = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = filesDir
        }
        val basePayload = "SINGLE_BASE_APK_BYTES".toByteArray()
        val splitZPayload = "SPLIT_Z_BYTES".toByteArray()
        val splitAPayload = "SPLIT_A_BYTES".toByteArray()

        val baseFile = tempFolder.newFile("src_base.apk").apply { writeBytes(basePayload) }
        val splitZ = tempFolder.newFile("split_config.zh.apk").apply { writeBytes(splitZPayload) }
        val splitA = tempFolder.newFile("split_config.arm64_v8a.apk").apply { writeBytes(splitAPayload) }

        val manager = RollbackBackupManager(
            context = fakeContext,
            packageSourceProvider = { pkg ->
                when (pkg) {
                    "com.example.single" -> InstalledPackageBackupSource(
                        baseApk = baseFile,
                        splitApks = emptyList(),
                        versionCode = 10L,
                        versionName = "1.0",
                        appName = "Single"
                    )
                    "com.example.split" -> InstalledPackageBackupSource(
                        baseApk = baseFile,
                        splitApks = listOf(splitZ, splitA),
                        versionCode = 20L,
                        versionName = "2.0",
                        appName = "Split"
                    )
                    else -> null
                }
            }
        )

        assertNotNull(manager.backupInstalledPackageBeforeUpdate("com.example.single"))
        assertNotNull(manager.backupInstalledPackageBeforeUpdate("com.example.split"))

        // 1. Invalid package names & missing backups fail closed without opening stream
        var openerCalled = false
        assertFalse(manager.exportBackupToStream("../escape") { openerCalled = true; ByteArrayOutputStream() })
        assertFalse(manager.exportBackupToStream("   ") { openerCalled = true; ByteArrayOutputStream() })
        assertFalse(manager.exportBackupToStream("com.example.missing") { openerCalled = true; ByteArrayOutputStream() })
        assertFalse("Stream opener must not be called for invalid or missing backup", openerCalled)

        // 2. Null OutputStream returns false cleanly
        assertFalse(manager.exportBackupToStream("com.example.single") { null })

        // 3. Single-APK backup writes raw APK bytes directly
        val singleOut = ByteArrayOutputStream()
        assertTrue(manager.exportBackupToStream("com.example.single") { singleOut })
        assertArrayEquals(basePayload, singleOut.toByteArray())

        // 4. Split-APK backup writes ZIP with deterministically sorted entry names
        val splitOut = ByteArrayOutputStream()
        assertTrue(manager.exportBackupToStream("com.example.split") { splitOut })
        val zipEntries = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(splitOut.toByteArray())).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                zipEntries[entry.name] = zis.readBytes()
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        assertEquals(
            listOf("base.apk", "split_config.arm64_v8a.apk", "split_config.zh.apk"),
            zipEntries.keys.toList()
        )
        assertArrayEquals(basePayload, zipEntries["base.apk"])
        assertArrayEquals(splitAPayload, zipEntries["split_config.arm64_v8a.apk"])
        assertArrayEquals(splitZPayload, zipEntries["split_config.zh.apk"])

        // 5. I/O failure during write returns false without leaking exception
        val failingStream = object : OutputStream() {
            override fun write(b: Int) = throw IOException("Broken pipe")
            override fun write(b: ByteArray, off: Int, len: Int) = throw IOException("Broken pipe")
        }
        assertFalse(manager.exportBackupToStream("com.example.single") { failingStream })
        assertFalse(manager.exportBackupToStream("com.example.split") { failingStream })
    }

    @Test
    fun `Downloader resolveReadyStagingFilesInternal enforces exact 24h TTL persistent downloads fallback base-first order and integrity purges`() {
        val baseDir = tempFolder.newFolder("dl_base")
        val t0 = 1_700_000_000_000L

        // 1. Persistent `downloads/download_staging_<id>` fallback + base.apk-first ordering + exact 24h TTL boundary
        val persistentDir = File(File(baseDir, "downloads"), "download_staging_501").apply { mkdirs() }
        File(persistentDir, "aa_config.en.apk").writeBytes("EN_SPLIT".toByteArray())
        File(persistentDir, "Base.apk").writeBytes("BASE_BYTES".toByteArray())
        File(persistentDir, "zz_config.arm64.apk").writeBytes("ARM_SPLIT".toByteArray())
        Downloader.markStagingReady(persistentDir, versionCode = 55L, nowMillis = t0)

        // Exact 24h boundary (nowMillis - t0 == READY_CACHE_TTL_MS) -> STILL VALID
        val atExactBoundary = Downloader.resolveReadyStagingFilesInternal(
            baseDir = baseDir,
            updateId = 501,
            versionCode = 55L,
            verifySha256 = true,
            nowMillis = t0 + Downloader.READY_CACHE_TTL_MS
        )
        assertNotNull(atExactBoundary)
        assertEquals(
            "base.apk (case-insensitive) must sort first ahead of lexicographically earlier splits",
            listOf("Base.apk", "aa_config.en.apk", "zz_config.arm64.apk"),
            atExactBoundary!!.map { it.name }
        )

        // 1ms past 24h boundary with verifySha256=false -> returns null WITHOUT deleting staging dir
        assertNull(
            Downloader.resolveReadyStagingFilesInternal(
                baseDir = baseDir,
                updateId = 501,
                versionCode = 55L,
                verifySha256 = false,
                nowMillis = t0 + Downloader.READY_CACHE_TTL_MS + 1L
            )
        )
        assertTrue("Metadata-only check must not delete expired staging directory", persistentDir.exists())

        // 1ms past 24h boundary with verifySha256=true -> returns null AND purges expired staging dir
        assertNull(
            Downloader.resolveReadyStagingFilesInternal(
                baseDir = baseDir,
                updateId = 501,
                versionCode = 55L,
                verifySha256 = true,
                nowMillis = t0 + Downloader.READY_CACHE_TTL_MS + 1L
            )
        )
        assertFalse("Verified check must purge expired staging directory", persistentDir.exists())

        // 2. File count mismatch (extra untracked APK added after .ready) purges staging dir
        val countMismatchDir = File(baseDir, "download_staging_502").apply { mkdirs() }
        File(countMismatchDir, "base.apk").writeBytes("CLEAN".toByteArray())
        Downloader.markStagingReady(countMismatchDir, versionCode = 10L, nowMillis = t0)
        File(countMismatchDir, "injected_extra.apk").writeBytes("EXTRA".toByteArray())
        assertNull(
            Downloader.resolveReadyStagingFilesInternal(
                baseDir = baseDir,
                updateId = 502,
                versionCode = 10L,
                verifySha256 = true,
                nowMillis = t0 + 1_000L
            )
        )
        assertFalse(countMismatchDir.exists())

        // 3. File size mismatch purges staging dir
        val sizeMismatchDir = File(baseDir, "download_staging_503").apply { mkdirs() }
        val sizeApk = File(sizeMismatchDir, "base.apk").apply { writeBytes("12345".toByteArray()) }
        Downloader.markStagingReady(sizeMismatchDir, versionCode = 10L, nowMillis = t0)
        sizeApk.writeBytes("1234567".toByteArray())
        assertNull(
            Downloader.resolveReadyStagingFilesInternal(
                baseDir = baseDir,
                updateId = 503,
                versionCode = 10L,
                verifySha256 = true,
                nowMillis = t0 + 1_000L
            )
        )
        assertFalse(sizeMismatchDir.exists())

        // 4. Same-length SHA-256 tamper: metadata fast-path (verifySha256=false) sees metadata match, full check purges!
        val shaTamperDir = File(baseDir, "download_staging_504").apply { mkdirs() }
        val shaApk = File(shaTamperDir, "base.apk").apply { writeBytes("ABCDE".toByteArray()) }
        val originalSha = ApkIntegrityVerifier.computeFileSha256(shaApk)
        Downloader.markStagingReady(shaTamperDir, versionCode = 10L, nowMillis = t0)
        shaApk.writeBytes("ABCDF".toByteArray()) // identical 5-byte length, different SHA-256
        assertFalse(originalSha.equals(ApkIntegrityVerifier.computeFileSha256(shaApk), ignoreCase = true))
        assertNotNull(
            Downloader.resolveReadyStagingFilesInternal(
                baseDir = baseDir,
                updateId = 504,
                versionCode = 10L,
                verifySha256 = false,
                nowMillis = t0 + 1_000L
            )
        )
        assertNull(
            Downloader.resolveReadyStagingFilesInternal(
                baseDir = baseDir,
                updateId = 504,
                versionCode = 10L,
                verifySha256 = true,
                nowMillis = t0 + 1_000L
            )
        )
        assertFalse("Tampered staging directory must be purged on SHA-256 mismatch", shaTamperDir.exists())
    }

    @Test
    fun `Downloader cleanupOrphanStagingFiles preserves fresh ready dirs up to exact 24h boundary and purges expired or transient dirs`() {
        val cacheDir = tempFolder.newFolder("orphan_cleanup_cache")
        val okHttp = OkHttpClient.Builder().build()
        val downloader = Downloader(okHttp, okHttp)
        val t0 = 1_700_000_000_000L

        val freshReady = File(cacheDir, "download_staging_1").apply { mkdirs() }
        File(freshReady, "base.apk").writeBytes("FRESH".toByteArray())
        Downloader.markStagingReady(freshReady, versionCode = 1L, nowMillis = t0)

        val expiredReady = File(cacheDir, "download_staging_2").apply { mkdirs() }
        File(expiredReady, "base.apk").writeBytes("EXPIRED".toByteArray())
        Downloader.markStagingReady(expiredReady, versionCode = 1L, nowMillis = t0 - 1L)

        val unreadyStaging = File(cacheDir, "download_staging_3").apply { mkdirs() }
        File(unreadyStaging, "base.apk.part").writeBytes("PARTIAL".toByteArray())

        val shizukuStaging = File(cacheDir, "shizuku_staging_99").apply { mkdirs() }
        val selfUpdateStaging = File(cacheDir, "self_update_staging").apply { mkdirs() }
        val unrelatedDir = File(cacheDir, "coil_image_cache").apply { mkdirs() }

        // Run at exact t0 + READY_CACHE_TTL_MS: freshReady is at exact 24h boundary (kept), expiredReady is 24h + 1ms (deleted)
        downloader.cleanupOrphanStagingFiles(cacheDir, nowMillis = t0 + Downloader.READY_CACHE_TTL_MS)

        assertTrue("Ready staging at exact 24h TTL boundary must be preserved", freshReady.exists())
        assertFalse("Ready staging 1ms past 24h TTL must be deleted", expiredReady.exists())
        assertFalse("Unready download_staging dir must be deleted", unreadyStaging.exists())
        assertFalse("shizuku_staging_* dir must be deleted", shizukuStaging.exists())
        assertFalse("self_update_staging dir must be deleted", selfUpdateStaging.exists())
        assertTrue("Unrelated cache directory must remain untouched", unrelatedDir.exists())
    }

    @Test
    fun `DownloadStorageManager active staging leases protect foreground downloads from orphan and expired cleanups`() {
        com.apkup.util.DownloadStorageManager.clearStagingLeasesForTests()
        try {
            val filesDir = tempFolder.newFolder("lease_files")
            val cacheDir = tempFolder.newFolder("lease_cache")
            val fakeContext = object : ContextWrapper(null) {
                override fun getApplicationContext(): Context = this
                override fun getFilesDir(): File = filesDir
                override fun getCacheDir(): File = cacheDir
            }
            val downloadsDir = File(filesDir, "downloads").apply { mkdirs() }
            val okHttp = OkHttpClient.Builder().build()
            val downloader = Downloader(okHttp, okHttp)

            val leasedDir = File(downloadsDir, "download_staging_901").apply { mkdirs() }
            val leasedPart = File(leasedDir, "base.apk.part").apply { writeBytes("ACTIVE".toByteArray()) }
            val youngUnreadyDir = File(downloadsDir, "download_staging_902").apply { mkdirs() }
            val oldUnreadyDir = File(downloadsDir, "download_staging_903").apply { mkdirs() }
            val leasedSelfUpdate = File(cacheDir, com.apkup.util.DownloadStorageManager.SELF_UPDATE_STAGING_DIR_NAME).apply { mkdirs() }

            val now = 2_000_000_000_000L
            leasedDir.setLastModified(now - com.apkup.util.DownloadStorageManager.ABANDONED_TEMP_MAX_AGE_MS - 60_000L)
            leasedSelfUpdate.setLastModified(now - com.apkup.util.DownloadStorageManager.ABANDONED_TEMP_MAX_AGE_MS - 60_000L)
            youngUnreadyDir.setLastModified(now - 60_000L)
            oldUnreadyDir.setLastModified(now - com.apkup.util.DownloadStorageManager.ABANDONED_TEMP_MAX_AGE_MS - 60_000L)

            // Refcounting + exclusive tryAcquire semantics
            com.apkup.util.DownloadStorageManager.acquireStagingLease(901)
            com.apkup.util.DownloadStorageManager.acquireStagingLease(901)
            assertFalse(
                "tryAcquireStagingLeaseIfUnleased must fail while foreground holds lease",
                com.apkup.util.DownloadStorageManager.tryAcquireStagingLeaseIfUnleased(901)
            )
            assertTrue(com.apkup.util.DownloadStorageManager.isDirLeased("download_staging_901"))
            assertTrue(901 in com.apkup.util.DownloadStorageManager.activeUpdateIds())

            com.apkup.util.DownloadStorageManager.acquireStagingLease(
                com.apkup.util.DownloadStorageManager.SELF_UPDATE_STAGING_DIR_NAME
            )

            // 1. cleanExpiredDownloads skips leased dirs even when older than 2h threshold
            com.apkup.util.DownloadStorageManager.cleanExpiredDownloads(fakeContext, nowMillis = now)
            assertTrue("Leased download_staging_901 must survive cleanExpiredDownloads", leasedPart.exists())
            assertTrue("Leased self_update_staging must survive cleanExpiredDownloads", leasedSelfUpdate.exists())
            assertTrue("Young unready dir must survive cleanExpiredDownloads", youngUnreadyDir.exists())
            assertFalse("Stale unready dir must be deleted by cleanExpiredDownloads", oldUnreadyDir.exists())

            // 2. cleanupOrphanStagingFiles with unreadyMinAgeMs skips leased AND young unready dirs
            val oldUnreadyDir2 = File(downloadsDir, "download_staging_904").apply {
                mkdirs()
                setLastModified(now - com.apkup.util.DownloadStorageManager.ABANDONED_TEMP_MAX_AGE_MS - 60_000L)
            }
            downloader.cleanupOrphanStagingFiles(
                cacheDir = downloadsDir,
                nowMillis = now,
                unreadyMinAgeMs = com.apkup.util.DownloadStorageManager.ABANDONED_TEMP_MAX_AGE_MS
            )
            assertTrue("Leased dir must survive cleanupOrphanStagingFiles", leasedPart.exists())
            assertTrue("Young unready dir within unreadyMinAgeMs must survive", youngUnreadyDir.exists())
            assertFalse("Old unready dir past unreadyMinAgeMs must be deleted", oldUnreadyDir2.exists())

            // 3. Even with unreadyMinAgeMs = 0L, leased dirs are STILL skipped
            downloader.cleanupOrphanStagingFiles(cacheDir = downloadsDir, nowMillis = now, unreadyMinAgeMs = 0L)
            assertTrue("Leased dir must survive cleanupOrphanStagingFiles even when unreadyMinAgeMs=0", leasedPart.exists())
            assertFalse("Unleased young dir is deleted when unreadyMinAgeMs=0", youngUnreadyDir.exists())

            // 4. Releasing 1 of 2 refcounts keeps lease active; releasing 2nd clears it
            com.apkup.util.DownloadStorageManager.releaseStagingLease(901)
            assertTrue(com.apkup.util.DownloadStorageManager.isDirLeased("download_staging_901"))
            com.apkup.util.DownloadStorageManager.releaseStagingLease(901)
            assertFalse(com.apkup.util.DownloadStorageManager.isDirLeased("download_staging_901"))
            assertTrue(com.apkup.util.DownloadStorageManager.tryAcquireStagingLeaseIfUnleased(901))
            com.apkup.util.DownloadStorageManager.releaseStagingLease(901)
            com.apkup.util.DownloadStorageManager.releaseStagingLease(
                com.apkup.util.DownloadStorageManager.SELF_UPDATE_STAGING_DIR_NAME
            )
        } finally {
            com.apkup.util.DownloadStorageManager.clearStagingLeasesForTests()
        }
    }
}
