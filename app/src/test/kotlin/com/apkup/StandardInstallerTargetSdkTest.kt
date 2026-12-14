package com.apkup

import com.apkup.data.ui.AppInstallStatus
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.UpdateFailure
import com.apkup.data.ui.resolveInstallFailureReason
import com.apkup.data.ui.resolveWikiUrlForInstallFailure
import com.apkup.data.ui.shouldShowReportIssueButton
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.util.ApkCompatibilityChecker
import com.apkup.util.InstallLog
import com.apkup.util.InstallPart
import com.apkup.util.RootCommandOutput
import com.apkup.util.RootInstaller
import com.apkup.util.RootShellExecutor
import com.apkup.util.SessionInstaller
import com.apkup.util.ShizukuBridge
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

class StandardInstallerTargetSdkTest {

    private class FakeShizukuBridge(
        private val binderRunning: Boolean = false,
        private val permissionGranted: Boolean = false,
        private val installOutcome: Boolean = true
    ) : ShizukuBridge {
        var executeCalls = 0

        override fun isPackageInstalled(): Boolean = binderRunning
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
        ): Boolean {
            executeCalls++
            return installOutcome
        }
    }

    private class FakeRootShellExecutor(
        private val isRoot: Boolean = true
    ) : RootShellExecutor {
        val commands = mutableListOf<String>()

        override fun runCommand(command: String): RootCommandOutput {
            commands += command
            return when {
                command == "id" -> if (isRoot) {
                    RootCommandOutput(0, "uid=0(root) gid=0(root)")
                } else {
                    RootCommandOutput(1, "Permission denied")
                }
                command.startsWith("pm install-create") -> RootCommandOutput(0, "Success: created install session [777]")
                command == "pm install-commit 777" -> RootCommandOutput(0, "Success")
                else -> RootCommandOutput(0, "Success")
            }
        }

        override fun pipeToCommand(command: String, input: InputStream): RootCommandOutput {
            commands += command
            input.readBytes()
            return RootCommandOutput(0, "Success")
        }
    }

    private fun dummyParts(): List<InstallPart> = listOf(
        InstallPart(name = "base.apk", sizeBytes = 4L) { ByteArrayInputStream(byteArrayOf(1, 2, 3, 4)) }
    )

    @Test
    fun `evaluateStandardInstallerTargetSdkBlock enforces Android 14 and 15+ matrix accurately`() {
        // API 33 + targetSdk 22 -> allowed
        assertNull(
            ApkCompatibilityChecker.evaluateStandardInstallerTargetSdkBlock(
                targetSdk = 22,
                deviceSdkInt = 33,
                usingPrivilegedBypassInstaller = false
            )
        )

        // API 34 (Android 14) + targetSdk 22 Standard -> blocked with LOW_TARGET_SDK_BLOCKED
        val api34Blocked = ApkCompatibilityChecker.evaluateStandardInstallerTargetSdkBlock(
            targetSdk = 22,
            deviceSdkInt = 34,
            usingPrivilegedBypassInstaller = false
        )
        assertNotNull(api34Blocked)
        assertEquals(22, api34Blocked!!.targetSdk)
        assertEquals(23, api34Blocked.minimumTargetSdk)
        assertEquals(34, api34Blocked.deviceSdkInt)
        assertEquals(InstallFailureReason.LOW_TARGET_SDK_BLOCKED, api34Blocked.failureReason)

        // API 34 + targetSdk 23 Standard -> allowed
        assertNull(
            ApkCompatibilityChecker.evaluateStandardInstallerTargetSdkBlock(
                targetSdk = 23,
                deviceSdkInt = 34,
                usingPrivilegedBypassInstaller = false
            )
        )

        // API 35 (Android 15) + targetSdk 23 Standard -> blocked with LOW_TARGET_SDK_BLOCKED
        val api35Blocked = ApkCompatibilityChecker.evaluateStandardInstallerTargetSdkBlock(
            targetSdk = 23,
            deviceSdkInt = 35,
            usingPrivilegedBypassInstaller = false
        )
        assertNotNull(api35Blocked)
        assertEquals(23, api35Blocked!!.targetSdk)
        assertEquals(24, api35Blocked.minimumTargetSdk)
        assertEquals(35, api35Blocked.deviceSdkInt)
        assertEquals(InstallFailureReason.LOW_TARGET_SDK_BLOCKED, api35Blocked.failureReason)

        // API 35 + targetSdk 24 Standard -> allowed
        assertNull(
            ApkCompatibilityChecker.evaluateStandardInstallerTargetSdkBlock(
                targetSdk = 24,
                deviceSdkInt = 35,
                usingPrivilegedBypassInstaller = false
            )
        )

        // API 34/35 + privileged bypass installer (Shizuku/Root) -> allowed
        assertNull(
            ApkCompatibilityChecker.evaluateStandardInstallerTargetSdkBlock(
                targetSdk = 22,
                deviceSdkInt = 34,
                usingPrivilegedBypassInstaller = true
            )
        )
        assertNull(
            ApkCompatibilityChecker.evaluateStandardInstallerTargetSdkBlock(
                targetSdk = 23,
                deviceSdkInt = 35,
                usingPrivilegedBypassInstaller = true
            )
        )
    }

    @Test
    fun `ApkCompatibilityChecker preserves needsLowTargetSdkBypass for privileged installers`() {
        val compat34 = ApkCompatibilityChecker.evaluate(
            minSdkVersion = 21,
            targetSdkVersion = 22,
            bundledAbis = emptySet(),
            deviceSdkInt = 34,
            deviceSupportedAbis = listOf("arm64-v8a")
        )
        assertTrue(compat34.isCompatible)
        assertNull(compat34.failureReason)
        assertTrue(compat34.needsLowTargetSdkBypass)

        val compat35 = ApkCompatibilityChecker.evaluate(
            minSdkVersion = 21,
            targetSdkVersion = 23,
            bundledAbis = emptySet(),
            deviceSdkInt = 35,
            deviceSupportedAbis = listOf("arm64-v8a")
        )
        assertTrue(compat35.isCompatible)
        assertNull(compat35.failureReason)
        assertTrue(compat35.needsLowTargetSdkBypass)

        val compat33 = ApkCompatibilityChecker.evaluate(
            minSdkVersion = 21,
            targetSdkVersion = 22,
            bundledAbis = emptySet(),
            deviceSdkInt = 33,
            deviceSupportedAbis = listOf("arm64-v8a")
        )
        assertTrue(compat33.isCompatible)
        assertFalse(compat33.needsLowTargetSdkBypass)
    }

    @Test
    fun `LOW_TARGET_SDK_BLOCKED resolves to Shizuku wiki guide and hides bug report button`() {
        val failure = UpdateFailure(
            updateId = 42,
            packageName = "com.legacy.app",
            appName = "Legacy App",
            sourceName = "GitHub",
            reason = InstallFailureReason.LOW_TARGET_SDK_BLOCKED,
            userMessage = "Android blocks standard installation for apps targeting API 22.",
            technicalDetail = "INSTALL_FAILED_DEPRECATED_SDK_VERSION",
            retryCount = 5
        )

        val wikiUrl = resolveWikiUrlForInstallFailure(failure)
        assertEquals("https://github.com/DurchEins/apkup/wiki/Shizuku-&-Background-Installation", wikiUrl)
        assertFalse(shouldShowReportIssueButton(failure))

        assertEquals(
            InstallFailureReason.LOW_TARGET_SDK_BLOCKED,
            resolveInstallFailureReason(
                status = null,
                message = "INSTALL_FAILED_DEPRECATED_SDK_VERSION: App package must target at least SDK version 24"
            )
        )
    }

    @Test
    fun `SessionInstaller blocks doomed standard installs pre-session and allows compliant or bypassed installs`() = runBlocking {
        // 1. API 33 + targetSdk 22 Standard -> allowed
        run {
            val prefs = Prefs(InMemoryPrefsBackend())
            var fallbackCalls = 0
            val installer = SessionInstaller(
                context = null,
                installLog = InstallLog(),
                prefs = prefs,
                packageInstallerFallbackOverride = { _, _, _ -> fallbackCalls++; true },
                deviceSdkIntOverride = 33,
                targetSdkResolverOverride = { 22 }
            )
            assertTrue(installer.installParts(1, "com.legacy.api22", dummyParts()))
            assertEquals(1, fallbackCalls)
        }

        // 2. API 34 + targetSdk 22 Standard -> blocked before PackageInstaller session
        run {
            val prefs = Prefs(InMemoryPrefsBackend())
            val installLog = InstallLog()
            var fallbackCalls = 0
            var emittedStatus: AppInstallStatus? = null
            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                emittedStatus = installLog.status().first()
            }
            val installer = SessionInstaller(
                context = null,
                installLog = installLog,
                prefs = prefs,
                packageInstallerFallbackOverride = { _, _, _ -> fallbackCalls++; true },
                deviceSdkIntOverride = 34,
                targetSdkResolverOverride = { 22 }
            )
            assertFalse(installer.installParts(2, "com.legacy.api22", dummyParts()))
            assertEquals(0, fallbackCalls)
            collector.join()
            assertEquals(InstallFailureReason.LOW_TARGET_SDK_BLOCKED, emittedStatus?.failureReason)
            assertFalse(emittedStatus?.success ?: true)
            assertTrue(emittedStatus?.technicalDetail?.contains("targetSdk=22") == true)
        }

        // 3. API 34 + targetSdk 23 Standard -> allowed
        run {
            val prefs = Prefs(InMemoryPrefsBackend())
            var fallbackCalls = 0
            val installer = SessionInstaller(
                context = null,
                installLog = InstallLog(),
                prefs = prefs,
                packageInstallerFallbackOverride = { _, _, _ -> fallbackCalls++; true },
                deviceSdkIntOverride = 34,
                targetSdkResolverOverride = { 23 }
            )
            assertTrue(installer.installParts(3, "com.legacy.api23", dummyParts()))
            assertEquals(1, fallbackCalls)
        }

        // 4. API 35 + targetSdk 23 Standard -> blocked before PackageInstaller session
        run {
            val prefs = Prefs(InMemoryPrefsBackend())
            val installLog = InstallLog()
            var fallbackCalls = 0
            var emittedStatus: AppInstallStatus? = null
            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                emittedStatus = installLog.status().first()
            }
            val installer = SessionInstaller(
                context = null,
                installLog = installLog,
                prefs = prefs,
                packageInstallerFallbackOverride = { _, _, _ -> fallbackCalls++; true },
                deviceSdkIntOverride = 35,
                targetSdkResolverOverride = { 23 }
            )
            assertFalse(installer.installParts(4, "com.legacy.api23", dummyParts()))
            assertEquals(0, fallbackCalls)
            collector.join()
            assertEquals(InstallFailureReason.LOW_TARGET_SDK_BLOCKED, emittedStatus?.failureReason)
        }

        // 5. API 35 + targetSdk 24 Standard -> allowed
        run {
            val prefs = Prefs(InMemoryPrefsBackend())
            var fallbackCalls = 0
            val installer = SessionInstaller(
                context = null,
                installLog = InstallLog(),
                prefs = prefs,
                packageInstallerFallbackOverride = { _, _, _ -> fallbackCalls++; true },
                deviceSdkIntOverride = 35,
                targetSdkResolverOverride = { 24 }
            )
            assertTrue(installer.installParts(5, "com.modern.api24", dummyParts()))
            assertEquals(1, fallbackCalls)
        }

        // 6. API 34 & 35 + Shizuku active -> allowed without hitting standard guard
        for (sdk in listOf(34, 35)) {
            val prefs = Prefs(InMemoryPrefsBackend()).apply {
                useShizukuInstaller.put(true)
            }
            val shizuku = FakeShizukuBridge(binderRunning = true, permissionGranted = true, installOutcome = true)
            var fallbackCalls = 0
            val installer = SessionInstaller(
                context = null,
                installLog = InstallLog(),
                prefs = prefs,
                shizukuBridgeOverride = shizuku,
                packageInstallerFallbackOverride = { _, _, _ -> fallbackCalls++; true },
                deviceSdkIntOverride = sdk,
                targetSdkResolverOverride = { 22 }
            )
            assertTrue(installer.installParts(10 + sdk, "com.legacy.shizuku", dummyParts()))
            assertEquals(1, shizuku.executeCalls)
            assertEquals(0, fallbackCalls)
        }

        // 7. API 34 & 35 + Root active -> allowed without hitting standard guard
        for (sdk in listOf(34, 35)) {
            val prefs = Prefs(InMemoryPrefsBackend()).apply {
                useRootInstaller.put(true)
            }
            val rootExec = FakeRootShellExecutor(isRoot = true)
            var fallbackCalls = 0
            val installer = SessionInstaller(
                context = null,
                installLog = InstallLog(),
                prefs = prefs,
                packageInstallerFallbackOverride = { _, _, _ -> fallbackCalls++; true },
                rootInstallerOverride = RootInstaller(rootExec),
                deviceSdkIntOverride = sdk,
                targetSdkResolverOverride = { 22 }
            )
            assertTrue(installer.installParts(20 + sdk, "com.legacy.root", dummyParts()))
            assertEquals(0, fallbackCalls)
            assertTrue(rootExec.commands.any { it.startsWith("pm install-commit") })
        }
    }
}
