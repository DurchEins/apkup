package com.apkup.worker

import android.content.Context
import android.content.ContextWrapper
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.PeriodicWorkRequest
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.util.Downloader
import com.apkup.util.InstalledPackageBackupSource
import com.apkup.util.RollbackBackupManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

class DownloadCleanupWorkerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `schedule enqueues 24-hour PeriodicWorkRequest with KEEP policy`() {
        var capturedName: String? = null
        var capturedPolicy: ExistingPeriodicWorkPolicy? = null
        var capturedRequest: PeriodicWorkRequest? = null

        DownloadCleanupWorker.schedule { name, policy, request ->
            capturedName = name
            capturedPolicy = policy
            capturedRequest = request
        }

        assertEquals(DownloadCleanupWorker.UNIQUE_WORK_NAME, capturedName)
        assertEquals(ExistingPeriodicWorkPolicy.KEEP, capturedPolicy)
        assertNotNull(capturedRequest)
        assertEquals(TimeUnit.HOURS.toMillis(24), capturedRequest!!.workSpec.intervalDuration)
    }

    @Test
    fun `executeCleanup purges expired downloads normalizes invalid Prefs retention values and isolates rollback errors`() {
        val filesDir = tempFolder.newFolder("cleanup_files")
        val cacheDir = tempFolder.newFolder("cleanup_cache")
        val fakeContext = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = filesDir
            override fun getCacheDir(): File = cacheDir
        }

        // 1. Seed an expired .ready download staging directory and a fresh .ready directory
        val downloadsDir = File(filesDir, "downloads").apply { mkdirs() }
        val expiredTs = System.currentTimeMillis() - Downloader.READY_CACHE_TTL_MS - 60_000L
        val expiredStaging = File(downloadsDir, "download_staging_101").apply { mkdirs() }
        File(expiredStaging, "base.apk").writeBytes("OLD_APK".toByteArray())
        Downloader.markStagingReady(expiredStaging, versionCode = 10L, nowMillis = expiredTs)

        val freshStaging = File(downloadsDir, "download_staging_102").apply { mkdirs() }
        File(freshStaging, "base.apk").writeBytes("FRESH_APK".toByteArray())
        Downloader.markStagingReady(freshStaging, versionCode = 20L)

        // 2. Seed a rollback backup older than DEFAULT_MAX_AGE_DAYS (14d), and put invalid raw values in Prefs
        //    so normalizeMaxAgeDays (999 -> 14d) and budgetMbToBytes (-50 -> 1024MB) are exercised!
        val srcApk = tempFolder.newFile("installed_base.apk").apply { writeBytes("BACKUP_APK".toByteArray()) }
        val rollbackManager = RollbackBackupManager(
            context = fakeContext,
            packageSourceProvider = { pkg ->
                InstalledPackageBackupSource(
                    baseApk = srcApk,
                    splitApks = emptyList(),
                    versionCode = 1L,
                    versionName = "1.0",
                    appName = pkg
                )
            }
        )
        assertNotNull(rollbackManager.backupInstalledPackageBeforeUpdate("com.example.oldbackup"))
        // Age the stored meta.json timestamp to 20 days ago (> normalized 14 days)
        val metaFile = File(File(File(filesDir, "rollback_backups"), "com.example.oldbackup"), "meta.json")
        val agedJson = metaFile.readText().replace(
            Regex(""""backedUpAtMillis"\s*:\s*\d+"""),
            """"backedUpAtMillis":${System.currentTimeMillis() - TimeUnit.DAYS.toMillis(20)}"""
        )
        metaFile.writeText(agedJson)

        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            rollbackMaxBudgetMb.put(-50) // invalid -> normalizes to 1024 MB
            rollbackMaxAgeDays.put(999)  // invalid -> normalizes to 14 days
        }

        val result = DownloadCleanupWorker.executeCleanup(
            appContext = fakeContext,
            prefsProvider = { prefs },
            managerProvider = { rollbackManager }
        )

        assertEquals(ListenableWorker.Result.success(), result)
        assertFalse("Expired download staging directory must be deleted", expiredStaging.exists())
        assertTrue("Fresh download staging directory must be preserved", freshStaging.exists())
        assertTrue("20-day-old backup must be evicted under normalized 14-day retention", rollbackManager.listAllBackups().isEmpty())

        // 3. Error isolation: throwing inside prefsProvider or managerProvider still returns Result.success()
        val isolatedResult = DownloadCleanupWorker.executeCleanup(
            appContext = fakeContext,
            prefsProvider = { throw IllegalStateException("Keystore unavailable") },
            managerProvider = { throw IllegalStateException("Disk I/O error") }
        )
        assertEquals(ListenableWorker.Result.success(), isolatedResult)
    }
}
