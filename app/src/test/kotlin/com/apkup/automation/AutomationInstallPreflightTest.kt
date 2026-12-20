package com.apkup.automation

import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.util.InstallLog
import com.apkup.util.InstallPart
import com.apkup.util.RootCommandOutput
import com.apkup.util.RootInstaller
import com.apkup.util.RootShellExecutor
import com.apkup.util.SessionInstaller
import com.apkup.util.ShizukuBridge
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InputStream

class AutomationInstallPreflightTest {

    private class FakeShizukuBridge(
        private val installed: Boolean,
        private val binderRunning: Boolean,
        private val permissionGranted: Boolean
    ) : ShizukuBridge {
        override fun isPackageInstalled(): Boolean = installed
        override fun pingBinder(): Boolean = binderRunning
        override fun isPermissionGranted(): Boolean = permissionGranted
        override fun requestPermission(requestCode: Int) {}
        override fun observeEvents(
            onPermissionResult: (Boolean) -> Unit,
            onBinderChanged: () -> Unit
        ): () -> Unit = {}
        override suspend fun awaitPermissionResult(timeoutMs: Long): Boolean = permissionGranted
        override fun executeShizukuInstall(
            id: Int,
            packageName: String,
            parts: List<InstallPart>,
            allowDowngrade: Boolean
        ): Boolean = true
    }

    private class FakeRootShellExecutor(private val rootAvailable: Boolean) : RootShellExecutor {
        override fun runCommand(command: String): RootCommandOutput =
            if (rootAvailable && command == "id") {
                RootCommandOutput(0, "uid=0(root) gid=0(root)")
            } else {
                RootCommandOutput(1, "permission denied")
            }

        override fun pipeToCommand(command: String, input: InputStream): RootCommandOutput =
            RootCommandOutput(if (rootAvailable) 0 else 1, "")
    }

    private fun buildPreflightWithSessionInstaller(
        useShizuku: Boolean,
        useRoot: Boolean,
        canRequestPackageInstalls: Boolean,
        shizukuReady: Boolean = false,
        rootReady: Boolean = false
    ): AutomationInstallPreflight {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(useShizuku)
            useRootInstaller.put(useRoot)
        }
        val shizukuBridge = FakeShizukuBridge(
            installed = shizukuReady,
            binderRunning = shizukuReady,
            permissionGranted = shizukuReady
        )
        val rootInstaller = RootInstaller(FakeRootShellExecutor(rootReady))
        val sessionInstaller = SessionInstaller(
            context = null,
            installLog = InstallLog(),
            prefs = prefs,
            shizukuBridgeOverride = shizukuBridge,
            rootInstallerOverride = rootInstaller,
            canRequestPackageInstallsOverride = { canRequestPackageInstalls }
        )
        return AutomationInstallPreflight(sessionInstaller = sessionInstaller, prefs = prefs)
    }

    @Test
    fun `single install returns ReadySilent when Shizuku is configured and ready even without unknown-apps permission`() = runBlocking {
        val preflight = buildPreflightWithSessionInstaller(
            useShizuku = true,
            useRoot = false,
            canRequestPackageInstalls = false,
            shizukuReady = true
        )

        val result = preflight.checkSingleInstall()
        assertTrue(result is InstallPreflightResult.ReadySilent)
        assertTrue(result.isReady)
        assertFalse(result.requiresUserConfirmation)
    }

    @Test
    fun `single install returns ReadySilent when Root is configured and ready even without unknown-apps permission`() = runBlocking {
        val preflight = buildPreflightWithSessionInstaller(
            useShizuku = false,
            useRoot = true,
            canRequestPackageInstalls = false,
            rootReady = true
        )

        val result = preflight.checkSingleInstall()
        assertTrue(result is InstallPreflightResult.ReadySilent)
        assertTrue(result.isReady)
        assertFalse(result.requiresUserConfirmation)
    }

    @Test
    fun `single install returns ReadyWithUserConfirmation when Shizuku is enabled in prefs but disconnected and permission is granted`() = runBlocking {
        val preflight = buildPreflightWithSessionInstaller(
            useShizuku = true,
            useRoot = false,
            canRequestPackageInstalls = true,
            shizukuReady = false
        )

        val result = preflight.checkSingleInstall()
        assertTrue(result is InstallPreflightResult.ReadyWithUserConfirmation)
        assertTrue(result.isReady)
        assertTrue(result.requiresUserConfirmation)
    }

    @Test
    fun `single install returns PermissionRequired when Shizuku is disconnected and unknown-apps permission is missing`() = runBlocking {
        val preflight = buildPreflightWithSessionInstaller(
            useShizuku = true,
            useRoot = false,
            canRequestPackageInstalls = false,
            shizukuReady = false
        )

        val result = preflight.checkSingleInstall()
        assertTrue(result is InstallPreflightResult.PermissionRequired)
        assertFalse(result.isReady)
        assertTrue(result.requiresUserConfirmation)
    }

    @Test
    fun `single install returns ReadyWithUserConfirmation when neither silent installer is configured and permission is granted`() = runBlocking {
        val preflight = buildPreflightWithSessionInstaller(
            useShizuku = false,
            useRoot = false,
            canRequestPackageInstalls = true
        )

        val result = preflight.checkSingleInstall()
        assertTrue(result is InstallPreflightResult.ReadyWithUserConfirmation)
        assertTrue(result.isReady)
        assertTrue(result.requiresUserConfirmation)
    }

    @Test
    fun `single install returns PermissionRequired when neither silent installer is configured and permission is missing`() = runBlocking {
        val preflight = buildPreflightWithSessionInstaller(
            useShizuku = false,
            useRoot = false,
            canRequestPackageInstalls = false
        )

        val result = preflight.checkSingleInstall()
        assertTrue(result is InstallPreflightResult.PermissionRequired)
        assertFalse(result.isReady)
        assertTrue(result.requiresUserConfirmation)
    }

    @Test
    fun `single install falls back to Root when Shizuku is configured and down while Root is configured and ready`() = runBlocking {
        val preflight = buildPreflightWithSessionInstaller(
            useShizuku = true,
            useRoot = true,
            canRequestPackageInstalls = false,
            shizukuReady = false,
            rootReady = true
        )

        val result = preflight.checkSingleInstall()
        assertTrue(result is InstallPreflightResult.ReadySilent)
        assertTrue(result.isReady)
        assertFalse(result.requiresUserConfirmation)
    }

    @Test
    fun `batch install requires configured and ready silent installer`() = runBlocking {
        val unconfigured = buildPreflightWithSessionInstaller(
            useShizuku = false,
            useRoot = false,
            canRequestPackageInstalls = true
        ).checkBatchInstall()
        assertTrue(unconfigured is InstallPreflightResult.SilentInstallerNotReady)
        assertFalse(unconfigured.isReady)

        val shizukuDisconnected = buildPreflightWithSessionInstaller(
            useShizuku = true,
            useRoot = false,
            canRequestPackageInstalls = true,
            shizukuReady = false
        ).checkBatchInstall()
        assertTrue(shizukuDisconnected is InstallPreflightResult.SilentInstallerNotReady)
        assertFalse(shizukuDisconnected.isReady)

        val rootUnavailable = buildPreflightWithSessionInstaller(
            useShizuku = false,
            useRoot = true,
            canRequestPackageInstalls = true,
            rootReady = false
        ).checkBatchInstall()
        assertTrue(rootUnavailable is InstallPreflightResult.SilentInstallerNotReady)
        assertFalse(rootUnavailable.isReady)

        val shizukuReady = buildPreflightWithSessionInstaller(
            useShizuku = true,
            useRoot = false,
            canRequestPackageInstalls = false,
            shizukuReady = true
        ).checkBatchInstall()
        assertTrue(shizukuReady is InstallPreflightResult.ReadySilent)
        assertTrue(shizukuReady.isReady)
        assertFalse(shizukuReady.requiresUserConfirmation)

        val rootReady = buildPreflightWithSessionInstaller(
            useShizuku = false,
            useRoot = true,
            canRequestPackageInstalls = false,
            rootReady = true
        ).checkBatchInstall()
        assertTrue(rootReady is InstallPreflightResult.ReadySilent)
        assertTrue(rootReady.isReady)
        assertFalse(rootReady.requiresUserConfirmation)
    }
}
