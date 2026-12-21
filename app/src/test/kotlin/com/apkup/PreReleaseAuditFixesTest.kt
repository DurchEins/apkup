package com.apkup

import com.apkup.data.fdroid.FDroidIndexEngine
import com.apkup.data.ui.InstallFailureReason
import com.apkup.util.ApkIntegrityException
import com.apkup.util.InstallPart
import com.apkup.util.RootCommandOutput
import com.apkup.util.RootInstaller
import com.apkup.util.RootShellExecutor
import com.apkup.worker.AppInUseGuard
import com.apkup.worker.AutoUpdateExecutionSummary
import com.apkup.worker.ShizukuAutoUpdateWorker
import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files

class PreReleaseAuditFixesTest {

    @Test
    fun appInUseGuard_isRelevantDumpLine_retainsForegroundAndRecentsMarkers() {
        assertTrue(
            AppInUseGuard.isRelevantDumpLine(
                AppInUseGuard.SUBCOMMAND_ACTIVITIES,
                "    topResumedActivity=ActivityRecord{abc u0 com.example.app/.MainActivity t12}"
            )
        )
        assertTrue(
            AppInUseGuard.isRelevantDumpLine(
                AppInUseGuard.SUBCOMMAND_ACTIVITIES,
                "  mFocusedApp=ActivityRecord{def u0 com.example.app/.MainActivity t12}"
            )
        )
        assertFalse(
            AppInUseGuard.isRelevantDumpLine(
                AppInUseGuard.SUBCOMMAND_ACTIVITIES,
                "    Intent { act=android.intent.action.MAIN cat=[android.intent.category.LAUNCHER] }"
            )
        )
        assertTrue(
            AppInUseGuard.isRelevantDumpLine(
                AppInUseGuard.SUBCOMMAND_RECENTS,
                "  * Recent #0: Task{123 #45 type=standard A=10234:com.example.recent}"
            )
        )
        assertTrue(
            AppInUseGuard.isRelevantDumpLine(
                AppInUseGuard.SUBCOMMAND_RECENTS,
                "ACTIVITY MANAGER ACTIVITIES (dumpsys activity activities)"
            )
        )
        assertFalse(
            AppInUseGuard.isRelevantDumpLine(
                AppInUseGuard.SUBCOMMAND_RECENTS,
                "    lastActiveTime=123456789"
            )
        )
    }

    @Test
    fun shizukuAutoUpdateWorker_decideFollowUpSchedule_preservesPriorDeferredAcrossChunks() {
        val emptyFinalChunk = AutoUpdateExecutionSummary(
            updatedPackages = listOf("com.example.ok"),
            manualRequiredPackages = emptyList(),
            shizukuWasReady = true,
            deferredPackages = emptyList(),
            remainingPackagesForContinuation = emptyList()
        )
        val schedule = ShizukuAutoUpdateWorker.decideFollowUpSchedule(
            summary = emptyFinalChunk,
            continuationChunk = 2,
            deferredRetryAttempt = 0,
            hadPriorDeferred = true
        )
        assertTrue(schedule is ShizukuAutoUpdateWorker.FollowUpSchedule.DeferredRetry)
        val retry = schedule as ShizukuAutoUpdateWorker.FollowUpSchedule.DeferredRetry
        assertEquals(1, retry.nextAttempt)
    }

    @Test
    fun rootInstaller_mapsAllApkIntegrityExceptionReasonsToTerminalFailureReasons() {
        val expected = mapOf(
            ApkIntegrityException.Reason.SIGNATURE_MISMATCH to InstallFailureReason.SIGNATURE_MISMATCH,
            ApkIntegrityException.Reason.HASH_MISMATCH to InstallFailureReason.INTEGRITY_HASH_MISMATCH,
            ApkIntegrityException.Reason.PACKAGE_MISMATCH to InstallFailureReason.INTEGRITY_PACKAGE_MISMATCH,
            ApkIntegrityException.Reason.VERSION_DOWNGRADE to InstallFailureReason.INTEGRITY_DOWNGRADE,
            ApkIntegrityException.Reason.INVALID_ARCHIVE to InstallFailureReason.INTEGRITY_INVALID_ARCHIVE
        )
        val dummyExecutor = object : RootShellExecutor {
            override fun runCommand(command: String): RootCommandOutput = RootCommandOutput(0, "ok")
            override fun pipeToCommand(command: String, input: java.io.InputStream): RootCommandOutput =
                RootCommandOutput(0, "ok")
        }
        val tmpApk = Files.createTempFile("audit_root_", ".apk").toFile()
        tmpApk.writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04))
        try {
            for ((reason, expectedFailure) in expected) {
                val installer = RootInstaller(
                    shellExecutor = dummyExecutor,
                    integrityVerifier = { _, _ ->
                        throw ApkIntegrityException("blocked $reason", reason)
                    }
                )
                val res = installer.executeRootInstall(
                    packageName = "com.example.target",
                    parts = listOf(InstallPart(name = "base.apk", openStream = { tmpApk.inputStream() }, backingFile = tmpApk))
                )
                assertFalse(res.success)
                assertEquals(expectedFailure, res.failureReason)
            }
        } finally {
            tmpApk.delete()
        }
    }

    @Test
    fun fdroidIndexEngine_invalidFingerprint_cleansUpTempEntryJar() {
        val tempDir = Files.createTempDirectory("audit_fdroid_").toFile()
        try {
            var threw = false
            try {
                FDroidIndexEngine.verifyAndExtractEntryJson(
                    jarStream = ByteArrayInputStream(byteArrayOf(1, 2, 3)),
                    expectedCertSha256 = "not-a-valid-sha256",
                    gson = Gson(),
                    tempDir = tempDir
                )
            } catch (_: SecurityException) {
                threw = true
            }
            assertTrue(threw)
            val leaked = tempDir.listFiles().orEmpty().filter { it.name.startsWith("fdroid_entry_") }
            assertTrue("Expected no leaked temp jars, found: $leaked", leaked.isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
