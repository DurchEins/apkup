package com.apkup

import com.apkup.data.ui.AppInstallStatus
import com.apkup.data.ui.InstallFailureReason
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.util.ApkIntegrityException
import com.apkup.util.ApkIntegrityVerifier
import com.apkup.util.InstallLog
import com.apkup.util.InstallPart
import com.apkup.util.ParsedApkManifest
import com.apkup.util.RootCommandOutput
import com.apkup.util.RootInstaller
import com.apkup.util.RootShellExecutor
import com.apkup.util.SessionInstaller
import com.apkup.util.ShizukuBridge
import com.apkup.util.ShizukuPmFailureException
import com.apkup.util.VerifiedApkArtifact
import com.apkup.util.VerifiedApkBundle
import com.apkup.util.VerifiedApkSigners
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
class SessionInstallerSilentDetailedTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val installersToClose = mutableListOf<SessionInstaller>()

    @After
    fun tearDown() {
        installersToClose.forEach { it.close() }
        installersToClose.clear()
    }

    private class ConfigurableShizukuBridge(
        var installed: Boolean = true,
        var binderAlive: Boolean = true,
        var permissionGranted: Boolean = true,
        var onExecute: (
            id: Int,
            packageName: String,
            parts: List<InstallPart>,
            allowDowngrade: Boolean,
            verifiedBundle: VerifiedApkBundle?
        ) -> Boolean = { _, _, _, _, _ -> true }
    ) : ShizukuBridge {
        val executeCalls = AtomicInteger(0)
        var lastVerifiedBundle: VerifiedApkBundle? = null
        var lastParts: List<InstallPart> = emptyList()

        override fun isPackageInstalled(): Boolean = installed
        override fun pingBinder(): Boolean = binderAlive
        override fun isPermissionGranted(): Boolean = permissionGranted
        override fun requestPermission(requestCode: Int) = Unit
        override fun observeEvents(onPermissionResult: (Boolean) -> Unit, onBinderChanged: () -> Unit): () -> Unit = {}
        override suspend fun awaitPermissionResult(timeoutMs: Long): Boolean = permissionGranted

        override fun executeShizukuInstall(
            id: Int,
            packageName: String,
            parts: List<InstallPart>,
            allowDowngrade: Boolean
        ): Boolean = executeShizukuInstall(id, packageName, parts, allowDowngrade, null)

        override fun executeShizukuInstall(
            id: Int,
            packageName: String,
            parts: List<InstallPart>,
            allowDowngrade: Boolean,
            verifiedBundle: VerifiedApkBundle?
        ): Boolean {
            executeCalls.incrementAndGet()
            lastParts = parts
            lastVerifiedBundle = verifiedBundle
            return onExecute(id, packageName, parts, allowDowngrade, verifiedBundle)
        }
    }

    private class ConfigurableRootExecutor(
        var probeOutputs: ArrayDeque<RootCommandOutput> = ArrayDeque(),
        var defaultProbe: RootCommandOutput = RootCommandOutput(0, "uid=0(root)"),
        var commitOutput: RootCommandOutput = RootCommandOutput(0, "Success")
    ) : RootShellExecutor {
        val installCommandCalls = AtomicInteger(0)
        val probeCalls = AtomicInteger(0)

        override fun runProbeCommand(command: String, timeoutSeconds: Long): RootCommandOutput {
            probeCalls.incrementAndGet()
            return if (probeOutputs.isNotEmpty()) probeOutputs.removeFirst() else defaultProbe
        }

        override fun runCommand(command: String): RootCommandOutput {
            installCommandCalls.incrementAndGet()
            return when {
                command.startsWith("pm install-create") ->
                    RootCommandOutput(0, "Success: created install session [777]")
                command.startsWith("pm install-commit") ->
                    commitOutput
                else ->
                    RootCommandOutput(0, "Success")
            }
        }

        override fun pipeToCommand(command: String, input: InputStream): RootCommandOutput {
            input.readBytes()
            return RootCommandOutput(0, "Success")
        }
    }

    private fun buildValidApkZipBytes(payloadTag: String): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zos.write("<manifest package=\"com.example.stub\"/>$payloadTag".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("classes.dex"))
            zos.write("dex\n035\u0000$payloadTag".toByteArray())
            zos.closeEntry()
        }
        return baos.toByteArray()
    }

    private fun createBackingPart(name: String = "base.apk", content: String = "APK_BYTES", expectedSha256: String? = null): InstallPart {
        val apkBytes = buildValidApkZipBytes(content)
        val file = tempFolder.newFile("${System.nanoTime()}_$name").apply { writeBytes(apkBytes) }
        return InstallPart(
            name = name,
            sizeBytes = file.length(),
            expectedSha256 = expectedSha256,
            backingFile = file,
            openStream = { file.inputStream() }
        )
    }

    @Test
    fun `empty parts unconfigured silent installers and unready Shizuku or Root fail closed before InstallLog emission`() = runTest {
        val log = InstallLog()
        val emitted = CopyOnWriteArrayList<AppInstallStatus>()
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
            log.status().collect { emitted += it }
        }

        val prefs = Prefs(InMemoryPrefsBackend())
        val bridge = ConfigurableShizukuBridge(binderAlive = false, permissionGranted = false)
        val rootExec = ConfigurableRootExecutor(defaultProbe = RootCommandOutput(1, "denied"))
        val installer = SessionInstaller(
            context = null,
            installLog = log,
            prefs = prefs,
            shizukuBridgeOverride = bridge,
            rootInstallerOverride = RootInstaller(shellExecutor = rootExec, rootCacheTtlMs = 0L)
        ).also { installersToClose += it }

        // 1. Empty parts -> INVALID_PACKAGE, boolean wrapper false, 0 InstallLog emissions
        val emptyRes = installer.installPartsSilentlyDetailed(1, "com.example.empty", emptyList())
        assertFalse(emptyRes.success)
        assertEquals(InstallFailureReason.INVALID_PACKAGE, emptyRes.failureReason)
        assertFalse(installer.installPartsSilently(1, "com.example.empty", emptyList()))
        assertTrue(emitted.isEmpty())

        // 2. Neither Shizuku nor Root configured -> INSTALL_BLOCKED
        val part = listOf(createBackingPart())
        val unconfiguredRes = installer.installPartsSilentlyDetailed(2, "com.example.none", part)
        assertFalse(unconfiguredRes.success)
        assertEquals(InstallFailureReason.INSTALL_BLOCKED, unconfiguredRes.failureReason)
        assertTrue(emitted.isEmpty())

        // 3. Shizuku enabled (binder dead) & Root enabled (su denied) -> INSTALL_BLOCKED
        prefs.useShizukuInstaller.put(true)
        prefs.useRootInstaller.put(true)
        val notReadyRes = installer.installPartsSilentlyDetailed(3, "com.example.unready", part)
        assertFalse(notReadyRes.success)
        assertEquals(InstallFailureReason.INSTALL_BLOCKED, notReadyRes.failureReason)
        assertEquals(0, bridge.executeCalls.get())
        assertEquals(0, rootExec.installCommandCalls.get())
        assertTrue(emitted.isEmpty())

        collector.cancel()
    }

    @Test
    fun `prepareAndVerifyParts aborts on SHA-256 mismatch or stream IOException without invoking Shizuku or Root`() = runTest {
        val log = InstallLog()
        val emitted = CopyOnWriteArrayList<AppInstallStatus>()
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
            log.status().collect { emitted += it }
        }

        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(true)
            useRootInstaller.put(true)
        }
        val bridge = ConfigurableShizukuBridge()
        val rootExec = ConfigurableRootExecutor()
        val installer = SessionInstaller(
            context = null,
            installLog = log,
            prefs = prefs,
            shizukuBridgeOverride = bridge,
            rootInstallerOverride = RootInstaller(shellExecutor = rootExec, rootCacheTtlMs = 0L)
        ).also { installersToClose += it }

        // 1. Wrong expectedSha256 -> INTEGRITY_HASH_MISMATCH, emits snack=false status, 0 installer calls
        val badHashPart = createBackingPart(expectedSha256 = "f".repeat(64))
        val hashRes = installer.installPartsSilentlyDetailed(11, "com.example.badhash", listOf(badHashPart))
        assertFalse(hashRes.success)
        assertEquals(InstallFailureReason.INTEGRITY_HASH_MISMATCH, hashRes.failureReason)
        assertEquals(0, bridge.executeCalls.get())
        assertEquals(0, rootExec.installCommandCalls.get())
        assertEquals(1, emitted.size)
        assertFalse(emitted.last().success)
        assertFalse(emitted.last().snack)
        assertEquals(InstallFailureReason.INTEGRITY_HASH_MISMATCH, emitted.last().failureReason)

        // 2. Stream IOException during staging -> aborts before Shizuku/Root and emits snack=false status
        val ioFailingPart = InstallPart(
            name = "base.apk",
            sizeBytes = 100L,
            expectedSha256 = "a".repeat(64),
            backingFile = null,
            openStream = { throw IOException("Simulated stream read error") }
        )
        val ioRes = installer.installPartsSilentlyDetailed(12, "com.example.ioerr", listOf(ioFailingPart))
        assertFalse(ioRes.success)
        assertNotNull(ioRes.failureReason)
        assertEquals(0, bridge.executeCalls.get())
        assertEquals(0, rootExec.installCommandCalls.get())
        assertEquals(2, emitted.size)
        assertFalse(emitted.last().success)
        assertFalse(emitted.last().snack)

        collector.cancel()
    }

    @Test
    fun `Shizuku success and terminal aborts across all 5 ApkIntegrityException reasons SecurityException and ShizukuPmFailureException never fall back to Root`() = runTest {
        val log = InstallLog()
        val emitted = CopyOnWriteArrayList<AppInstallStatus>()
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
            log.status().collect { emitted += it }
        }

        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(true)
            useRootInstaller.put(true)
        }
        val bridge = ConfigurableShizukuBridge()
        val rootExec = ConfigurableRootExecutor()
        val installer = SessionInstaller(
            context = null,
            installLog = log,
            prefs = prefs,
            shizukuBridgeOverride = bridge,
            rootInstallerOverride = RootInstaller(shellExecutor = rootExec, rootCacheTtlMs = 0L)
        ).also { installersToClose += it }

        // 1. Shizuku success + boolean wrapper parity -> Root never invoked
        val okRes = installer.installPartsSilentlyDetailed(20, "com.example.shizukuok", listOf(createBackingPart()))
        assertTrue(okRes.success)
        assertNull(okRes.failureReason)
        assertTrue(installer.installPartsSilently(21, "com.example.shizukuok2", listOf(createBackingPart())))
        assertEquals(0, rootExec.installCommandCalls.get())
        assertTrue(emitted.all { it.success && !it.snack })

        // 2. All 5 ApkIntegrityException.Reason mappings -> 0 Root fallback calls
        val expectedReasonMap = mapOf(
            ApkIntegrityException.Reason.SIGNATURE_MISMATCH to InstallFailureReason.SIGNATURE_MISMATCH,
            ApkIntegrityException.Reason.HASH_MISMATCH to InstallFailureReason.INTEGRITY_HASH_MISMATCH,
            ApkIntegrityException.Reason.PACKAGE_MISMATCH to InstallFailureReason.INTEGRITY_PACKAGE_MISMATCH,
            ApkIntegrityException.Reason.VERSION_DOWNGRADE to InstallFailureReason.INTEGRITY_DOWNGRADE,
            ApkIntegrityException.Reason.INVALID_ARCHIVE to InstallFailureReason.INTEGRITY_INVALID_ARCHIVE
        )
        assertEquals(ApkIntegrityException.Reason.entries.size, expectedReasonMap.size)

        var nextId = 30
        for ((integrityReason, expectedInstallReason) in expectedReasonMap) {
            emitted.clear()
            bridge.onExecute = { _, _, _, _, _ ->
                throw ApkIntegrityException("Integrity failed: $integrityReason", integrityReason)
            }
            val id = nextId++
            val res = installer.installPartsSilentlyDetailed(id, "com.example.integrity.$id", listOf(createBackingPart()))
            assertFalse(res.success)
            assertEquals(expectedInstallReason, res.failureReason)
            assertEquals("Terminal integrity error must never fall back to Root", 0, rootExec.installCommandCalls.get())
            assertEquals(1, emitted.size)
            assertFalse(emitted.single().snack)
        }

        // 3. SecurityException -> INSTALL_BLOCKED, 0 Root fallback
        emitted.clear()
        bridge.onExecute = { _, _, _, _, _ -> throw SecurityException("UID not permitted") }
        val secRes = installer.installPartsSilentlyDetailed(40, "com.example.sec", listOf(createBackingPart()))
        assertFalse(secRes.success)
        assertEquals(InstallFailureReason.INSTALL_BLOCKED, secRes.failureReason)
        assertEquals(0, rootExec.installCommandCalls.get())
        assertEquals(1, emitted.size)
        assertEquals(InstallFailureReason.INSTALL_BLOCKED, emitted.single().failureReason)
        assertFalse(emitted.single().snack)

        // 4. ShizukuPmFailureException (VERSION_DOWNGRADE & STORAGE_FULL) -> exact reason & detail, 0 Root fallback
        for ((idx, pmErr) in listOf(
            InstallFailureReason.VERSION_DOWNGRADE to "Failure [INSTALL_FAILED_VERSION_DOWNGRADE]",
            InstallFailureReason.STORAGE_FULL to "Failure [INSTALL_FAILED_INSUFFICIENT_STORAGE]"
        ).withIndex()) {
            emitted.clear()
            bridge.onExecute = { _, _, _, _, _ ->
                throw ShizukuPmFailureException(reason = pmErr.first, message = pmErr.second)
            }
            val pmRes = installer.installPartsSilentlyDetailed(50 + idx, "com.example.pm.$idx", listOf(createBackingPart()))
            assertFalse(pmRes.success)
            assertEquals(pmErr.first, pmRes.failureReason)
            assertEquals(pmErr.second, pmRes.technicalDetail)
            assertEquals(0, rootExec.installCommandCalls.get())
            assertEquals(1, emitted.size)
            assertEquals(pmErr.first, emitted.single().failureReason)
            assertFalse(emitted.single().snack)
        }

        collector.cancel()
    }

    @Test
    fun `non-terminal Shizuku failure Root fallback scenarios direct Root-only path and verifiedBundle pass-through`() = runTest {
        val log = InstallLog()
        val emitted = CopyOnWriteArrayList<AppInstallStatus>()
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
            log.status().collect { emitted += it }
        }

        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(true)
            useRootInstaller.put(false)
        }
        val bridge = ConfigurableShizukuBridge(onExecute = { _, _, _, _, _ -> false })
        val rootExec = ConfigurableRootExecutor()
        val installer = SessionInstaller(
            context = null,
            installLog = log,
            prefs = prefs,
            shizukuBridgeOverride = bridge,
            rootInstallerOverride = RootInstaller(shellExecutor = rootExec, rootCacheTtlMs = 0L)
        ).also { installersToClose += it }

        // 1. Shizuku returns false with Root disabled -> SESSION_ERROR, single snack=false emission
        val noRootRes = installer.installPartsSilentlyDetailed(60, "com.example.noroot", listOf(createBackingPart()))
        assertFalse(noRootRes.success)
        assertEquals(InstallFailureReason.SESSION_ERROR, noRootRes.failureReason)
        assertEquals(1, emitted.size)
        assertFalse(emitted.single().snack)

        // 2. Shizuku throws generic IOException & enabled Root fallback succeeds -> success = true
        emitted.clear()
        prefs.useRootInstaller.put(true)
        bridge.onExecute = { _, _, _, _, _ -> throw IOException("Shizuku binder transaction died") }
        rootExec.commitOutput = RootCommandOutput(0, "Success")
        val fallbackOk = installer.installPartsSilentlyDetailed(61, "com.example.rootfallbackok", listOf(createBackingPart()))
        assertTrue(fallbackOk.success)
        assertTrue(rootExec.installCommandCalls.get() > 0)
        assertEquals(1, emitted.size)
        assertTrue(emitted.single().success)
        assertFalse(emitted.single().snack)

        // 3. Root fallback returns terminal pm error (INSTALL_FAILED_UPDATE_INCOMPATIBLE -> SIGNATURE_MISMATCH) -> 1 status, no duplicate
        emitted.clear()
        rootExec.commitOutput = RootCommandOutput(1, "Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: Package signatures do not match]")
        val rootTerminalFail = installer.installPartsSilentlyDetailed(62, "com.example.rootsig", listOf(createBackingPart()))
        assertFalse(rootTerminalFail.success)
        assertEquals(InstallFailureReason.SIGNATURE_MISMATCH, rootTerminalFail.failureReason)
        assertEquals("Terminal root failure must emit InstallLog status exactly once", 1, emitted.size)
        assertEquals(InstallFailureReason.SIGNATURE_MISMATCH, emitted.single().failureReason)

        // 4a. Root fallback returns GENERIC pm failure (Failure [INSTALL_FAILED_INTERNAL_ERROR]) -> installPartsSilentlyDetailed emits snack=false GENERIC status
        emitted.clear()
        rootExec.commitOutput = RootCommandOutput(1, "Failure [INSTALL_FAILED_INTERNAL_ERROR]")
        val rootGenericFail = installer.installPartsSilentlyDetailed(63, "com.example.rootgeneric", listOf(createBackingPart()))
        assertFalse(rootGenericFail.success)
        assertEquals(InstallFailureReason.GENERIC, rootGenericFail.failureReason)
        assertEquals(1, emitted.size)
        assertEquals(InstallFailureReason.GENERIC, emitted.single().failureReason)
        assertFalse(emitted.single().snack)

        // 4b. Root fallback returns unclassified non-pm shell failure ("Unknown error" -> null reason) -> maps to SESSION_ERROR
        emitted.clear()
        rootExec.commitOutput = RootCommandOutput(1, "Unknown error")
        val rootUnclassifiedFail = installer.installPartsSilentlyDetailed(630, "com.example.rootunclassified", listOf(createBackingPart()))
        assertFalse(rootUnclassifiedFail.success)
        assertEquals(InstallFailureReason.SESSION_ERROR, rootUnclassifiedFail.failureReason)

        // 5. Root loses su availability between initial preflight (probe #1 OK) and tryRootInstallDetailed (probe #2 denied)
        //    -> falls back to Shizuku's lastFailureReason & lastFailureDetail!
        emitted.clear()
        bridge.onExecute = { _, _, _, _, _ -> false }
        rootExec.probeOutputs = ArrayDeque(
            listOf(
                RootCommandOutput(0, "uid=0(root)"),
                RootCommandOutput(1, "su lost mid-session")
            )
        )
        val lostSuRes = installer.installPartsSilentlyDetailed(64, "com.example.lostsu", listOf(createBackingPart()))
        assertFalse(lostSuRes.success)
        assertEquals(InstallFailureReason.SESSION_ERROR, lostSuRes.failureReason)
        assertEquals("Shizuku installation returned false", lostSuRes.technicalDetail)
        assertEquals(1, emitted.size)

        // 6. Direct Root-only path (useShizukuInstaller = false, useRootInstaller = true) for success & failure
        emitted.clear()
        prefs.useShizukuInstaller.put(false)
        prefs.useRootInstaller.put(true)
        rootExec.probeOutputs.clear()
        rootExec.defaultProbe = RootCommandOutput(0, "uid=0(root)")
        rootExec.commitOutput = RootCommandOutput(0, "Success")
        val shizukuCallsBeforeRootOnly = bridge.executeCalls.get()

        val rootOnlyOk = installer.installPartsSilentlyDetailed(65, "com.example.rootonly.ok", listOf(createBackingPart()))
        assertTrue(rootOnlyOk.success)
        assertEquals(shizukuCallsBeforeRootOnly, bridge.executeCalls.get())
        assertEquals(1, emitted.size)
        assertTrue(emitted.single().success)

        emitted.clear()
        rootExec.commitOutput = RootCommandOutput(1, "Failure [INSTALL_FAILED_INSUFFICIENT_STORAGE]")
        val rootOnlyFail = installer.installPartsSilentlyDetailed(66, "com.example.rootonly.fail", listOf(createBackingPart()))
        assertFalse(rootOnlyFail.success)
        assertEquals(InstallFailureReason.STORAGE_FULL, rootOnlyFail.failureReason)
        assertEquals(1, emitted.size)

        // 7. verifiedBundle pass-through pins artifact SHA-256 & forwards exact bundle to ShizukuBridge
        emitted.clear()
        prefs.useShizukuInstaller.put(true)
        prefs.useRootInstaller.put(false)
        val verifiedPart = createBackingPart(name = "base.apk", content = "VERIFIED_BUNDLE_PAYLOAD")
        val backingFile = verifiedPart.backingFile!!
        val actualSha = ApkIntegrityVerifier.computeFileSha256(backingFile)
        val bundle = VerifiedApkBundle(
            expectedPackageName = "com.example.verifiedbundle",
            base = VerifiedApkArtifact(
                file = backingFile,
                manifest = ParsedApkManifest(packageName = "com.example.verifiedbundle", longVersionCode = 50L),
                signers = VerifiedApkSigners(
                    activeSignersSha256 = setOf("a".repeat(64)),
                    orderedLineageSha256 = emptyList(),
                    hasMultipleSigners = false,
                    schemeUsed = "v3"
                ),
                sha256 = actualSha,
                sizeBytes = backingFile.length()
            ),
            splits = emptyList(),
            allowDowngrade = false,
            verifyAgainstInstalled = true
        )
        bridge.onExecute = { _, _, _, _, _ -> true }

        val bundleRes = installer.installPartsSilentlyDetailed(
            id = 67,
            packageName = "com.example.verifiedbundle",
            parts = listOf(verifiedPart),
            verifiedBundle = bundle
        )
        assertTrue(bundleRes.success)
        assertSame("Exact VerifiedApkBundle instance must be forwarded to ShizukuBridge", bundle, bridge.lastVerifiedBundle)
        assertEquals(actualSha, bridge.lastParts.single().expectedSha256)
        assertEquals(backingFile.length(), bridge.lastParts.single().sizeBytes)

        collector.cancel()
    }
}
