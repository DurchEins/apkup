package com.apkup

import com.apkup.data.ui.SilentInstallMethod
import com.apkup.data.ui.UpdateHistoryEntry
import com.apkup.data.ui.UpdateInstallMode
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.util.InstallLog
import com.apkup.util.InstallPart
import com.apkup.util.RootCommandOutput
import com.apkup.util.RootInstaller
import com.apkup.util.RootShellExecutor
import com.apkup.util.SessionInstaller
import com.apkup.util.ShizukuBridge
import com.apkup.viewmodel.SettingsViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InputStream

class BackupRestoreTest {

    private class FakeShizukuBridge(
        var installed: Boolean = true,
        var binderAlive: Boolean = true,
        var permissionGranted: Boolean = true
    ) : ShizukuBridge {
        var permissionCallback: ((Boolean) -> Unit)? = null
        var binderChangedCallback: (() -> Unit)? = null

        override fun isPackageInstalled(): Boolean = installed
        override fun pingBinder(): Boolean = binderAlive
        override fun isPermissionGranted(): Boolean = permissionGranted
        override fun requestPermission(requestCode: Int) = Unit
        override fun observeEvents(
            onPermissionResult: (Boolean) -> Unit,
            onBinderChanged: () -> Unit
        ): () -> Unit {
            permissionCallback = onPermissionResult
            binderChangedCallback = onBinderChanged
            return {
                permissionCallback = null
                binderChangedCallback = null
            }
        }

        override suspend fun awaitPermissionResult(timeoutMs: Long): Boolean = permissionGranted
        override fun executeShizukuInstall(
            id: Int,
            packageName: String,
            parts: List<InstallPart>,
            allowDowngrade: Boolean
        ): Boolean = true
    }

    private fun createSessionInstaller(
        prefs: Prefs,
        shizukuBridge: ShizukuBridge? = null,
        rootGrantedProvider: () -> Boolean = { false }
    ): SessionInstaller {
        val rootExecutor = object : RootShellExecutor {
            override fun runCommand(command: String): RootCommandOutput = RootCommandOutput(1, "denied")
            override fun pipeToCommand(command: String, input: InputStream): RootCommandOutput =
                RootCommandOutput(1, "denied")

            override fun runProbeCommand(command: String, timeoutSeconds: Long): RootCommandOutput =
                if (rootGrantedProvider()) RootCommandOutput(0, "uid=0(root)") else RootCommandOutput(1, "denied")
        }
        val rootInstaller = RootInstaller(
            shellExecutor = rootExecutor,
            rootCacheTtlMs = 0L
        )
        return SessionInstaller(
            context = null,
            installLog = InstallLog(),
            prefs = prefs,
            shizukuBridgeOverride = shizukuBridge,
            rootInstallerOverride = rootInstaller
        )
    }

    private fun waitUntil(timeoutMs: Long = 3_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            Thread.sleep(15)
        }
    }

    @Test
    fun backupExportAndImportIncludesIzzyOnDroidSetting() {
        val storage = InMemoryPrefsBackend()
        val prefs = Prefs(storage)
        val viewModel = SettingsViewModel(prefs = prefs)

        // Set useIzzyOnDroid, useGitHub, useGitLab to false and verify export
        viewModel.setUseIzzyOnDroid(false)
        viewModel.setUseGitHub(false)
        viewModel.setUseGitLab(false)
        assertFalse(viewModel.getUseIzzyOnDroid())
        assertFalse(viewModel.getUseGitHub())
        assertFalse(viewModel.getUseGitLab())

        val exportedJson = viewModel.exportBackupJson()
        assertTrue(exportedJson.contains("\"useIzzyOnDroid\": false"))
        assertTrue(exportedJson.contains("\"useGitHub\": false"))
        assertTrue(exportedJson.contains("\"useGitLab\": false"))

        // Reset to true
        viewModel.setUseIzzyOnDroid(true)
        viewModel.setUseGitHub(true)
        viewModel.setUseGitLab(true)
        assertTrue(viewModel.getUseIzzyOnDroid())
        assertTrue(viewModel.getUseGitHub())
        assertTrue(viewModel.getUseGitLab())

        // Re-import and verify restored to false
        val success = viewModel.importBackupJson(exportedJson)
        assertTrue(success)
        assertFalse(viewModel.getUseIzzyOnDroid())
        assertFalse(viewModel.getUseGitHub())
        assertFalse(viewModel.getUseGitLab())
    }

    @Test
    fun backupExportAndImportPreservesAutoInstallSettingsAndLegacyDefaults() {
        val storage = InMemoryPrefsBackend()
        val prefs = Prefs(storage)
        val shizukuBridge = FakeShizukuBridge(installed = true, binderAlive = true, permissionGranted = true)
        val sessionInstaller = createSessionInstaller(prefs = prefs, shizukuBridge = shizukuBridge)
        val viewModel = SettingsViewModel(prefs = prefs, sessionInstaller = sessionInstaller)

        viewModel.selectInstallMethod(SilentInstallMethod.SHIZUKU)
        assertTrue(viewModel.getUseShizukuInstaller())
        viewModel.setAutoInstallUpdates(true)
        viewModel.setAutoInstallWifiOnly(false)
        viewModel.setAutoInstallChargingOnly(false)
        assertTrue(viewModel.getAutoInstallUpdates())

        val exportedJson = viewModel.exportBackupJson()
        assertTrue(exportedJson.contains("\"useShizukuInstaller\": true"))
        assertTrue(exportedJson.contains("\"autoInstallUpdates\": true"))
        assertTrue(exportedJson.contains("\"autoInstallWifiOnly\": false"))
        assertTrue(exportedJson.contains("\"autoInstallChargingOnly\": false"))

        // Reset and restore
        viewModel.setAutoInstallUpdates(false)
        viewModel.setAutoInstallWifiOnly(true)
        viewModel.setAutoInstallChargingOnly(true)
        assertTrue(viewModel.importBackupJson(exportedJson))
        assertTrue(viewModel.getUseShizukuInstaller())
        assertTrue(viewModel.getAutoInstallUpdates())
        assertFalse(viewModel.getAutoInstallWifiOnly())
        assertFalse(viewModel.getAutoInstallChargingOnly())

        // Legacy v1.40 backup JSON without autoInstall* keys must default guards safely to true
        val legacyJson = """
            {
              "schemaVersion": 1,
              "useIzzyOnDroid": true,
              "useGitHub": true,
              "useGitLab": true
            }
        """.trimIndent()
        assertTrue(viewModel.importBackupJson(legacyJson))
        assertFalse(viewModel.getAutoInstallUpdates())
        assertTrue(viewModel.getAutoInstallWifiOnly())
        assertTrue(viewModel.getAutoInstallChargingOnly())

        // Verify updateHistory round-trip in JSON backup
        prefs.recordUpdateHistory(
            UpdateHistoryEntry(
                packageName = "org.schabi.newpipe",
                appName = "NewPipe",
                oldVersion = "0.27.2",
                newVersion = "0.27.3",
                oldVersionCode = 999L,
                newVersionCode = 1000L,
                sourceName = "GitHub",
                installedAtMillis = 1_700_000_000_000L,
                installModeName = UpdateInstallMode.AUTO_SHIZUKU.name,
                previousVersionUrl = "https://github.com/TeamNewPipe/NewPipe/releases?q=0.27.2"
            )
        )
        val historyBackup = viewModel.exportBackupJson()
        prefs.clearUpdateHistory()
        assertTrue(prefs.readUpdateHistorySafe().isEmpty())

        assertTrue(viewModel.importBackupJson(historyBackup))
        val restoredHistory = prefs.readUpdateHistorySafe()
        assertEquals(1, restoredHistory.size)
        assertEquals("org.schabi.newpipe", restoredHistory.first().packageName)
        assertEquals("https://github.com/TeamNewPipe/NewPipe/releases?q=0.27.2", restoredHistory.first().previousVersionUrl)
    }

    @Test
    fun autoInstallUpdatesIsBlockedWithoutSilentInstallerAndClearedOnOrphanedBackupImport() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val shizukuBridge = FakeShizukuBridge(installed = true, binderAlive = false, permissionGranted = false)
        val sessionInstaller = createSessionInstaller(prefs = prefs, shizukuBridge = shizukuBridge)
        val viewModel = SettingsViewModel(prefs = prefs, sessionInstaller = sessionInstaller)

        // Without Shizuku or Root active, setAutoInstallUpdates(true) must remain false
        viewModel.setAutoInstallUpdates(true)
        assertFalse(viewModel.getAutoInstallUpdates())
        assertFalse(prefs.autoInstallUpdates.get())

        // Importing backup with autoInstallUpdates=true but no active silent installer must reset it to false
        val orphanedAutoInstallBackup = """
            {
              "schemaVersion": 2,
              "useShizukuInstaller": false,
              "useRootInstaller": false,
              "autoInstallUpdates": true
            }
        """.trimIndent()
        assertTrue(viewModel.importBackupJson(orphanedAutoInstallBackup))
        assertFalse(viewModel.getAutoInstallUpdates())
        assertFalse(prefs.autoInstallUpdates.get())

        // Importing backup with useRootInstaller=true (security-reset) and autoInstallUpdates=true must also clear autoInstallUpdates
        val rootAutoInstallBackup = """
            {
              "schemaVersion": 2,
              "useShizukuInstaller": false,
              "useRootInstaller": true,
              "autoInstallUpdates": true
            }
        """.trimIndent()
        val importResult = viewModel.importBackupJsonDetailed(rootAutoInstallBackup)
        assertTrue(importResult.success)
        assertTrue(importResult.rootResetForSecurity)
        assertFalse(prefs.useRootInstaller.get())
        assertFalse(viewModel.getAutoInstallUpdates())
        assertFalse(prefs.autoInstallUpdates.get())
    }

    @Test
    fun switchingBetweenShizukuRootAndStandardEnforcesExclusivityAndClearsAutoInstall() {
        var rootGranted = true
        val prefs = Prefs(InMemoryPrefsBackend())
        val shizukuBridge = FakeShizukuBridge(installed = true, binderAlive = true, permissionGranted = true)
        val sessionInstaller = createSessionInstaller(
            prefs = prefs,
            shizukuBridge = shizukuBridge,
            rootGrantedProvider = { rootGranted }
        )
        val viewModel = SettingsViewModel(prefs = prefs, sessionInstaller = sessionInstaller)

        // Enable Shizuku + auto-install
        viewModel.setUseShizukuInstaller(true)
        viewModel.setAutoInstallUpdates(true)
        assertTrue(viewModel.getUseShizukuInstaller())
        assertTrue(prefs.useShizukuInstaller.get())
        assertFalse(viewModel.getUseRootInstaller())
        assertFalse(prefs.useRootInstaller.get())
        assertTrue(viewModel.getAutoInstallUpdates())

        // Switch to Root via setUseRootInstaller(true): must disable Shizuku
        viewModel.setUseRootInstaller(true)
        waitUntil { viewModel.getUseRootInstaller() }
        assertTrue(viewModel.getUseRootInstaller())
        assertTrue(prefs.useRootInstaller.get())
        assertFalse(viewModel.getUseShizukuInstaller())
        assertFalse(prefs.useShizukuInstaller.get())
        assertTrue(viewModel.getAutoInstallUpdates())

        // Switch back to Shizuku via setUseShizukuInstaller(true): must disable Root
        viewModel.setUseShizukuInstaller(true)
        assertTrue(viewModel.getUseShizukuInstaller())
        assertTrue(prefs.useShizukuInstaller.get())
        assertFalse(viewModel.getUseRootInstaller())
        assertFalse(prefs.useRootInstaller.get())
        assertTrue(viewModel.getAutoInstallUpdates())

        // Switch to STANDARD via setUseShizukuInstaller(false): must reset autoInstallUpdates
        viewModel.setUseShizukuInstaller(false)
        assertFalse(viewModel.getUseShizukuInstaller())
        assertFalse(prefs.useShizukuInstaller.get())
        assertFalse(viewModel.getUseRootInstaller())
        assertFalse(prefs.useRootInstaller.get())
        assertFalse(viewModel.getAutoInstallUpdates())
        assertFalse(prefs.autoInstallUpdates.get())

        // Re-enable Root and verify failed Root check from Shizuku preserves Shizuku
        viewModel.selectInstallMethod(SilentInstallMethod.SHIZUKU)
        viewModel.setAutoInstallUpdates(true)
        rootGranted = false
        viewModel.selectInstallMethod(SilentInstallMethod.ROOT)
        waitUntil { viewModel.rootAvailable().value == false }
        assertFalse(viewModel.getUseRootInstaller())
        assertFalse(prefs.useRootInstaller.get())
        assertTrue(viewModel.getUseShizukuInstaller())
        assertTrue(prefs.useShizukuInstaller.get())
        assertTrue(viewModel.getAutoInstallUpdates())
    }

    @Test
    fun delayedShizukuPermissionGrantClearsActiveRootInstaller() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val shizukuBridge = FakeShizukuBridge(installed = true, binderAlive = true, permissionGranted = false)
        val sessionInstaller = createSessionInstaller(
            prefs = prefs,
            shizukuBridge = shizukuBridge,
            rootGrantedProvider = { true }
        )
        val viewModel = SettingsViewModel(prefs = prefs, sessionInstaller = sessionInstaller)

        // Start with Root active
        viewModel.selectInstallMethod(SilentInstallMethod.ROOT)
        waitUntil { viewModel.getUseRootInstaller() }
        assertTrue(viewModel.getUseRootInstaller())
        assertFalse(viewModel.getUseShizukuInstaller())

        // User taps Shizuku while permission is not yet granted -> setup sheet opens, Root stays active
        viewModel.selectInstallMethod(SilentInstallMethod.SHIZUKU)
        assertTrue(viewModel.showShizukuSetupSheet().value)
        assertTrue(viewModel.getUseRootInstaller())
        assertFalse(viewModel.getUseShizukuInstaller())

        // Delayed Shizuku permission result arrives -> Shizuku becomes active, Root is cleared
        shizukuBridge.permissionGranted = true
        shizukuBridge.permissionCallback?.invoke(true)
        assertTrue(viewModel.getUseShizukuInstaller())
        assertTrue(prefs.useShizukuInstaller.get())
        assertFalse(viewModel.getUseRootInstaller())
        assertFalse(prefs.useRootInstaller.get())
        assertFalse(viewModel.showShizukuSetupSheet().value)
    }

    @Test
    fun refreshRootStatusFailurePreservesRootAndAutoInstallUpdates() {
        var rootGranted = true
        val prefs = Prefs(InMemoryPrefsBackend())
        val shizukuBridge = FakeShizukuBridge(installed = false, binderAlive = false, permissionGranted = false)
        val sessionInstaller = createSessionInstaller(
            prefs = prefs,
            shizukuBridge = shizukuBridge,
            rootGrantedProvider = { rootGranted }
        )
        val viewModel = SettingsViewModel(prefs = prefs, sessionInstaller = sessionInstaller)

        viewModel.selectInstallMethod(SilentInstallMethod.ROOT)
        waitUntil { viewModel.getUseRootInstaller() }
        viewModel.setAutoInstallUpdates(true)
        assertTrue(viewModel.getUseRootInstaller())
        assertTrue(viewModel.getAutoInstallUpdates())

        // Root probe temporarily fails -> refreshRootStatus updates rootAvailable=false while preserving preferences
        rootGranted = false
        viewModel.refreshRootStatus()
        waitUntil { viewModel.rootAvailable().value == false }
        assertTrue(viewModel.getUseRootInstaller())
        assertTrue(prefs.useRootInstaller.get())
        assertTrue(viewModel.getAutoInstallUpdates())
        assertTrue(prefs.autoInstallUpdates.get())
    }

    @Test
    fun initNormalizesDualInstallerFlagsAndOrphanedAutoInstallUpdates() {
        // Case 1: Both flags set and Shizuku is ready -> keep Shizuku, disable Root, keep autoInstallUpdates
        val prefsDualReady = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(true)
            useRootInstaller.put(true)
            autoInstallUpdates.put(true)
        }
        val readyBridge = FakeShizukuBridge(installed = true, binderAlive = true, permissionGranted = true)
        val vmDualReady = SettingsViewModel(
            prefs = prefsDualReady,
            sessionInstaller = createSessionInstaller(prefs = prefsDualReady, shizukuBridge = readyBridge)
        )
        assertTrue(vmDualReady.getUseShizukuInstaller())
        assertTrue(prefsDualReady.useShizukuInstaller.get())
        assertFalse(vmDualReady.getUseRootInstaller())
        assertFalse(prefsDualReady.useRootInstaller.get())
        assertTrue(vmDualReady.getAutoInstallUpdates())

        // Case 2: Both flags set and Shizuku is NOT ready -> preserve Shizuku preference, clear duplicate Root flag, keep autoInstallUpdates
        val prefsDualShizukuDown = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(true)
            useRootInstaller.put(true)
            autoInstallUpdates.put(true)
        }
        val notReadyBridge = FakeShizukuBridge(installed = true, binderAlive = false, permissionGranted = false)
        val vmDualShizukuDown = SettingsViewModel(
            prefs = prefsDualShizukuDown,
            sessionInstaller = createSessionInstaller(prefs = prefsDualShizukuDown, shizukuBridge = notReadyBridge)
        )
        assertTrue(vmDualShizukuDown.getUseShizukuInstaller())
        assertTrue(prefsDualShizukuDown.useShizukuInstaller.get())
        assertFalse(vmDualShizukuDown.getUseRootInstaller())
        assertFalse(prefsDualShizukuDown.useRootInstaller.get())
        assertTrue(vmDualShizukuDown.getAutoInstallUpdates())

        // Case 3: Orphaned autoInstallUpdates=true with no active silent installer -> reset to false
        val prefsOrphaned = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(false)
            useRootInstaller.put(false)
            autoInstallUpdates.put(true)
        }
        val vmOrphaned = SettingsViewModel(
            prefs = prefsOrphaned,
            sessionInstaller = createSessionInstaller(prefs = prefsOrphaned, shizukuBridge = notReadyBridge)
        )
        assertFalse(vmOrphaned.getUseShizukuInstaller())
        assertFalse(vmOrphaned.getUseRootInstaller())
        assertFalse(vmOrphaned.getAutoInstallUpdates())
        assertFalse(prefsOrphaned.autoInstallUpdates.get())
    }

    @Test
    fun backupExportAndImportPreservesSelfUpdatePreReleaseOptInAndLegacyDefault() {
        val storage = InMemoryPrefsBackend()
        val prefs = Prefs(storage)
        val viewModel = SettingsViewModel(prefs = prefs)

        // Default must be false
        assertFalse(viewModel.getIncludeSelfUpdatePreReleases())

        viewModel.setIncludeSelfUpdatePreReleases(true)
        assertTrue(viewModel.getIncludeSelfUpdatePreReleases())

        val exportedJson = viewModel.exportBackupJson()
        assertTrue(exportedJson.contains("\"includeSelfUpdatePreReleases\": true"))

        viewModel.setIncludeSelfUpdatePreReleases(false)
        assertFalse(viewModel.getIncludeSelfUpdatePreReleases())

        assertTrue(viewModel.importBackupJson(exportedJson))
        assertTrue(viewModel.getIncludeSelfUpdatePreReleases())

        // Legacy backup without includeSelfUpdatePreReleases must safely default back to false
        val legacyJson = """
            {
              "schemaVersion": 2,
              "usePlay": true
            }
        """.trimIndent()
        assertTrue(viewModel.importBackupJson(legacyJson))
        assertFalse(viewModel.getIncludeSelfUpdatePreReleases())
    }

    @Test
    fun backupExportAndImportPreservesRollbackRetentionConfigAndNormalizesInvalidValues() {
        val storage = InMemoryPrefsBackend()
        val prefs = Prefs(storage)
        val viewModel = SettingsViewModel(prefs = prefs)

        // Defaults must match RollbackBackupManager defaults (1024 MB / 14 days)
        assertEquals(1024, viewModel.getRollbackMaxBudgetMb())
        assertEquals(14, viewModel.getRollbackMaxAgeDays())

        viewModel.setRollbackMaxBudgetMb(512)
        viewModel.setRollbackMaxAgeDays(30)
        assertEquals(512, viewModel.getRollbackMaxBudgetMb())
        assertEquals(30, viewModel.getRollbackMaxAgeDays())

        val exportedJson = viewModel.exportBackupJson()
        assertTrue(exportedJson.contains("\"rollbackMaxBudgetMb\": 512"))
        assertTrue(exportedJson.contains("\"rollbackMaxAgeDays\": 30"))

        viewModel.setRollbackMaxBudgetMb(256)
        viewModel.setRollbackMaxAgeDays(0)
        assertTrue(viewModel.importBackupJson(exportedJson))
        assertEquals(512, viewModel.getRollbackMaxBudgetMb())
        assertEquals(30, viewModel.getRollbackMaxAgeDays())

        val invalidJson = """
            {
              "schemaVersion": 2,
              "rollbackMaxBudgetMb": 9999,
              "rollbackMaxAgeDays": -5
            }
        """.trimIndent()
        assertTrue(viewModel.importBackupJson(invalidJson))
        assertEquals(1024, viewModel.getRollbackMaxBudgetMb())
        assertEquals(14, viewModel.getRollbackMaxAgeDays())
    }

    @Test
    fun backupExportAndImportPreservesThreeHourBackgroundInterval() {
        val storage = InMemoryPrefsBackend()
        val prefs = Prefs(storage)
        val viewModel = SettingsViewModel(prefs = prefs)

        viewModel.setBackgroundCheckIntervalHours(3)
        assertEquals(3, viewModel.getBackgroundCheckIntervalHours())

        val exportedJson = viewModel.exportBackupJson()
        assertTrue(exportedJson.contains("\"backgroundCheckIntervalHours\": 3"))

        viewModel.setBackgroundCheckIntervalHours(24)
        assertEquals(24, viewModel.getBackgroundCheckIntervalHours())

        assertTrue(viewModel.importBackupJson(exportedJson))
        assertEquals(3, viewModel.getBackgroundCheckIntervalHours())
    }
}
