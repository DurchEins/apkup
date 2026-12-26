package com.apkup

import com.apkup.data.ui.InstallFailureReason
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.util.ApkIntegrityException
import com.apkup.util.InstallLog
import com.apkup.util.InstallPart
import com.apkup.util.PrivilegedProcessHandle
import com.apkup.util.PrivilegedProcessRunner
import com.apkup.util.ProcessRootShellExecutor
import com.apkup.util.RootCommandOutput
import com.apkup.util.RootInstaller
import com.apkup.util.RootShellExecutor
import com.apkup.util.SessionInstaller
import com.apkup.util.ShizukuBridge
import com.apkup.util.ShizukuPmFailureException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class PrivilegedProcessRunnerTest {

    @Test
    fun `ProcessRootShellExecutor executeProcess aborts blocking stdin on timeout and releases rootInstallLock`() {
        val destroyed = AtomicBoolean(false)
        val commands = mutableListOf<String>()
        val writeAttempt = AtomicInteger(0)

        val executor = object : RootShellExecutor {
            override fun runCommand(command: String): RootCommandOutput {
                commands += command
                return when {
                    command.startsWith("pm install-create") -> {
                        val sid = if (writeAttempt.get() == 0) 101 else 102
                        RootCommandOutput(0, "Success: created install session [$sid]")
                    }
                    command.startsWith("pm install-commit") -> RootCommandOutput(0, "Success")
                    command.startsWith("pm install-abandon") -> RootCommandOutput(0, "Success")
                    else -> RootCommandOutput(1, "Unexpected: $command")
                }
            }

            override fun pipeToCommand(command: String, input: InputStream): RootCommandOutput {
                commands += command
                if (writeAttempt.getAndIncrement() == 0) {
                    // Blocking stdin pipe: child never reads from childStdinSink and never exits until destroyed.
                    val parentStdinSource = PipedOutputStream()
                    @Suppress("UNUSED_VARIABLE")
                    val childStdinSink = PipedInputStream(parentStdinSource, 512)
                    val exitLatch = CountDownLatch(1)
                    val hangingProcess = object : Process() {
                        override fun getOutputStream(): OutputStream = parentStdinSource
                        override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
                        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
                        override fun waitFor(): Int {
                            exitLatch.await(10, TimeUnit.SECONDS)
                            return -1
                        }
                        override fun exitValue(): Int = -1
                        override fun destroy() {
                            destroyed.set(true)
                            exitLatch.countDown()
                        }
                    }
                    return ProcessRootShellExecutor.executeProcess(
                        process = hangingProcess,
                        input = input,
                        timeoutSeconds = 1L,
                        timeoutMessage = "Timed out streaming APK to su pm install-write",
                        timeoutMs = 300L
                    )
                }
                input.readBytes()
                return RootCommandOutput(0, "Success")
            }
        }

        val installer = RootInstaller(shellExecutor = executor)
        // Payload larger than the 512-byte pipe buffer so synchronous write would block forever.
        val largePayload = ByteArray(16 * 1024) { 0x41 }

        val startedNanos = System.nanoTime()
        val firstResult = installer.executeRootInstall(
            packageName = "com.example.hang",
            parts = listOf(InstallPart("base.apk", largePayload.size.toLong()) { ByteArrayInputStream(largePayload) })
        )
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos)

        assertFalse("Timed out root install must fail", firstResult.success)
        assertTrue("Timeout message should be surfaced", firstResult.details.contains("Timed out"))
        assertTrue("Hanging child process must be forcibly destroyed", destroyed.get())
        assertTrue("Timed out install must abandon active pm session", commands.contains("pm install-abandon 101"))
        assertTrue("Timeout should complete promptly (was ${elapsedMs}ms)", elapsedMs < 5_000L)

        // Verify rootInstallLock was released by executing a second install immediately.
        val secondResult = installer.executeRootInstall(
            packageName = "com.example.next",
            parts = listOf(InstallPart("base.apk", 4L) { ByteArrayInputStream("NEXT".toByteArray()) })
        )
        assertTrue("Subsequent root install must acquire rootInstallLock and succeed", secondResult.success)
    }

    @Test
    fun `Shizuku streaming path aborts blocking stdin on timeout, abandons session, and releases installMutex`() = runBlocking {
        val tempDir = Files.createTempDirectory("shizuku_timeout_test").toFile()
        try {
            val payloadFile = File(tempDir, "base.apk").apply {
                writeBytes(ByteArray(16 * 1024) { 0x42 })
            }
            val destroyed = AtomicBoolean(false)
            val recordedCommands = mutableListOf<String>()
            val shizukuCalls = AtomicInteger(0)

            val bridge = object : ShizukuBridge {
                override fun isPackageInstalled() = true
                override fun pingBinder() = true
                override fun isPermissionGranted() = true
                override fun requestPermission(requestCode: Int) = Unit
                override fun observeEvents(onPermissionResult: (Boolean) -> Unit, onBinderChanged: () -> Unit): () -> Unit = {}
                override suspend fun awaitPermissionResult(timeoutMs: Long) = true
                override fun executeShizukuInstall(
                    id: Int,
                    packageName: String,
                    parts: List<InstallPart>,
                    allowDowngrade: Boolean
                ): Boolean {
                    if (shizukuCalls.getAndIncrement() == 0) {
                        return SessionInstaller.executeShizukuPmSession(
                            stagedFiles = listOf("base.apk" to payloadFile),
                            createArgs = arrayOf("pm", "install-create", "-r", "--pkg", packageName),
                            timeoutMs = 300L,
                            processStarter = { cmd ->
                                val cmdStr = cmd.joinToString(" ")
                                recordedCommands += cmdStr
                                when {
                                    cmd.getOrNull(1) == "install-create" -> simpleHandle(
                                        exitCode = 0,
                                        stdout = "Success: created install session [505]\n"
                                    )
                                    cmd.getOrNull(1) == "install-write" -> {
                                        val parentStdinSource = PipedOutputStream()
                                        @Suppress("UNUSED_VARIABLE")
                                        val childStdinSink = PipedInputStream(parentStdinSource, 512)
                                        val exitLatch = CountDownLatch(1)
                                        object : PrivilegedProcessHandle {
                                            override val stdin: OutputStream = parentStdinSource
                                            override val stdout: InputStream = ByteArrayInputStream(ByteArray(0))
                                            override val stderr: InputStream = ByteArrayInputStream(ByteArray(0))
                                            override fun waitForExit(): Int {
                                                exitLatch.await(10, TimeUnit.SECONDS)
                                                return -1
                                            }
                                            override fun destroyForcibly() {
                                                destroyed.set(true)
                                                exitLatch.countDown()
                                            }
                                        }
                                    }
                                    cmd.getOrNull(1) == "install-abandon" -> simpleHandle(
                                        exitCode = 0,
                                        stdout = "Success\n"
                                    )
                                    else -> simpleHandle(exitCode = 1, stderr = "Unexpected: $cmdStr")
                                }
                            }
                        )
                    }
                    return true
                }
            }

            val prefs = Prefs(InMemoryPrefsBackend()).apply { useShizukuInstaller.put(true) }
            val fallbackNotices = mutableListOf<Int>()
            val installer = SessionInstaller(
                context = null,
                installLog = InstallLog(),
                prefs = prefs,
                shizukuBridgeOverride = bridge,
                packageInstallerFallbackOverride = { _, _, _ -> false },
                onFallbackNotice = { fallbackNotices += it }
            )

            val startedNanos = System.nanoTime()
            val firstOutcome = installer.installParts(
                id = 1,
                packageName = "com.example.shizuku.hang",
                parts = listOf(InstallPart("base.apk", payloadFile.length()) { payloadFile.inputStream() })
            )
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos)

            assertFalse("Timed out Shizuku install with failing fallback returns false", firstOutcome)
            assertTrue("Hanging Shizuku write process must be destroyed", destroyed.get())
            assertTrue(
                "Timed out Shizuku session must run pm install-abandon",
                recordedCommands.any { it == "pm install-abandon 505" }
            )
            assertTrue("Timeout should complete promptly (was ${elapsedMs}ms)", elapsedMs < 5_000L)

            // Verify installMutex was released by running a second install immediately.
            val secondOutcome = installer.installParts(
                id = 2,
                packageName = "com.example.shizuku.next",
                parts = listOf(InstallPart("base.apk", 4L) { ByteArrayInputStream("NEXT".toByteArray()) })
            )
            assertTrue("Subsequent installParts must acquire installMutex and succeed", secondOutcome)
            assertEquals(2, shizukuCalls.get())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `Shizuku early Broken pipe with INSTALL_FAILED_INSUFFICIENT_STORAGE throws ShizukuPmFailureException instead of fallback`() = runBlocking {
        val tempDir = Files.createTempDirectory("shizuku_broken_pipe_test").toFile()
        try {
            val payloadFile = File(tempDir, "base.apk").apply {
                writeBytes(ByteArray(64 * 1024) { 0x55 })
            }
            val recordedCommands = mutableListOf<String>()

            fun runBrokenPipeSession(): Boolean = SessionInstaller.executeShizukuPmSession(
                stagedFiles = listOf("base.apk" to payloadFile),
                createArgs = arrayOf("pm", "install-create", "-r", "--pkg", "com.example.fullstorage"),
                timeoutMs = 5_000L,
                processStarter = { cmd ->
                    val cmdStr = cmd.joinToString(" ")
                    recordedCommands += cmdStr
                    when (cmd.getOrNull(1)) {
                        "install-create" -> simpleHandle(
                            exitCode = 0,
                            stdout = "Success: created install session [808]\n"
                        )
                        "install-write" -> {
                            // Simulate pm install-write aborting immediately with Broken pipe on stdin
                            // and INSTALL_FAILED_INSUFFICIENT_STORAGE on stderr.
                            val brokenStdin = object : OutputStream() {
                                private var written = 0
                                override fun write(b: Int) {
                                    written++
                                    if (written > 1024) throw IOException("Broken pipe")
                                }
                                override fun write(b: ByteArray, off: Int, len: Int) {
                                    written += len
                                    if (written > 1024) throw IOException("Broken pipe")
                                }
                            }
                            object : PrivilegedProcessHandle {
                                override val stdin: OutputStream = brokenStdin
                                override val stdout: InputStream = ByteArrayInputStream(ByteArray(0))
                                override val stderr: InputStream = ByteArrayInputStream(
                                    "Failure [INSTALL_FAILED_INSUFFICIENT_STORAGE]\n".toByteArray()
                                )
                                override fun waitForExit(): Int = 1
                                override fun destroyForcibly() = Unit
                            }
                        }
                        "install-abandon" -> simpleHandle(exitCode = 0, stdout = "Success\n")
                        else -> simpleHandle(exitCode = 1, stderr = "Unexpected: $cmdStr")
                    }
                }
            )

            // 1. Direct verification: executeShizukuPmSession throws ShizukuPmFailureException(STORAGE_FULL)
            try {
                runBrokenPipeSession()
                fail("Expected ShizukuPmFailureException for INSTALL_FAILED_INSUFFICIENT_STORAGE")
            } catch (ex: ShizukuPmFailureException) {
                assertEquals(InstallFailureReason.STORAGE_FULL, ex.reason)
                assertEquals("INSTALL_FAILED_INSUFFICIENT_STORAGE", ex.errorCode)
            }
            assertTrue("Active session must be abandoned after pm install-write failure", recordedCommands.contains("pm install-abandon 808"))

            // 2. End-to-end verification through SessionInstaller.installParts:
            // Must emit STORAGE_FULL and NEVER report R.string.shizuku_fallback_not_running or fall back.
            val prefs = Prefs(InMemoryPrefsBackend()).apply { useShizukuInstaller.put(true) }
            val installLog = InstallLog()
            var fallbackInvoked = false
            val fallbackNotices = mutableListOf<Int>()
            val bridge = object : ShizukuBridge {
                override fun isPackageInstalled() = true
                override fun pingBinder() = true
                override fun isPermissionGranted() = true
                override fun requestPermission(requestCode: Int) = Unit
                override fun observeEvents(onPermissionResult: (Boolean) -> Unit, onBinderChanged: () -> Unit): () -> Unit = {}
                override suspend fun awaitPermissionResult(timeoutMs: Long) = true
                override fun executeShizukuInstall(
                    id: Int,
                    packageName: String,
                    parts: List<InstallPart>,
                    allowDowngrade: Boolean
                ): Boolean = runBrokenPipeSession()
            }

            val emittedStatus = async(start = CoroutineStart.UNDISPATCHED) {
                installLog.status().first()
            }
            val installer = SessionInstaller(
                context = null,
                installLog = installLog,
                prefs = prefs,
                shizukuBridgeOverride = bridge,
                packageInstallerFallbackOverride = { _, _, _ ->
                    fallbackInvoked = true
                    true
                },
                onFallbackNotice = { fallbackNotices += it }
            )

            val ok = installer.installParts(
                id = 77,
                packageName = "com.example.fullstorage",
                parts = listOf(InstallPart("base.apk", payloadFile.length()) { payloadFile.inputStream() })
            )
            assertFalse(ok)
            assertFalse("Must not fall back to PackageInstaller on parsed pm error", fallbackInvoked)
            assertFalse(
                "Must not emit R.string.shizuku_fallback_not_running on parsed pm error",
                fallbackNotices.contains(R.string.shizuku_fallback_not_running)
            )
            assertTrue(fallbackNotices.isEmpty())

            val status = emittedStatus.await()
            assertFalse(status.success)
            assertEquals(InstallFailureReason.STORAGE_FULL, status.failureReason)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `integrity verification, SHA-256 checks, and downgrade blocks reject unsafe APKs before pm install-create`() = runBlocking {
        // 1. RootInstaller: SHA-256 mismatch rejects before any su / pm install-create command
        val rootCommands = mutableListOf<String>()
        val rootExecutor = object : RootShellExecutor {
            override fun runCommand(command: String): RootCommandOutput {
                rootCommands += command
                return RootCommandOutput(0, "Success: created install session [1]")
            }
            override fun pipeToCommand(command: String, input: InputStream): RootCommandOutput {
                rootCommands += command
                return RootCommandOutput(0, "Success")
            }
        }
        val shaRootInstaller = RootInstaller(shellExecutor = rootExecutor)
        val rootShaFail = shaRootInstaller.executeRootInstall(
            packageName = "com.example.sha",
            parts = listOf(
                InstallPart(
                    name = "base.apk",
                    sizeBytes = 4L,
                    expectedSha256 = "f".repeat(64),
                    openStream = { ByteArrayInputStream("DATA".toByteArray()) }
                )
            )
        )
        assertFalse(rootShaFail.success)
        assertEquals(InstallFailureReason.INTEGRITY_HASH_MISMATCH, rootShaFail.failureReason)
        assertTrue("No pm command may run after SHA-256 failure", rootCommands.isEmpty())

        // 2. RootInstaller: Downgrade block rejects before pm install-create
        val downgradeRootInstaller = RootInstaller(
            shellExecutor = rootExecutor,
            integrityVerifier = { _, _ ->
                throw ApkIntegrityException("Downgrade blocked", ApkIntegrityException.Reason.VERSION_DOWNGRADE)
            }
        )
        val rootDowngradeFail = downgradeRootInstaller.executeRootInstall(
            packageName = "com.example.downgrade",
            parts = listOf(InstallPart("base.apk", 4L) { ByteArrayInputStream("DATA".toByteArray()) })
        )
        assertFalse(rootDowngradeFail.success)
        assertEquals(InstallFailureReason.INTEGRITY_DOWNGRADE, rootDowngradeFail.failureReason)
        assertTrue("No pm command may run after downgrade block", rootCommands.isEmpty())

        // 3. SessionInstaller (Shizuku): SHA-256 mismatch rejects in prepareAndVerifyParts BEFORE Shizuku or fallback
        var shizukuCalled = false
        var fallbackCalled = false
        val prefs = Prefs(InMemoryPrefsBackend()).apply { useShizukuInstaller.put(true) }
        val installLog = InstallLog()
        val emittedShaStatus = async(start = CoroutineStart.UNDISPATCHED) {
            installLog.status().first()
        }
        val shizukuBridge = object : ShizukuBridge {
            override fun isPackageInstalled() = true
            override fun pingBinder() = true
            override fun isPermissionGranted() = true
            override fun requestPermission(requestCode: Int) = Unit
            override fun observeEvents(onPermissionResult: (Boolean) -> Unit, onBinderChanged: () -> Unit): () -> Unit = {}
            override suspend fun awaitPermissionResult(timeoutMs: Long) = true
            override fun executeShizukuInstall(id: Int, packageName: String, parts: List<InstallPart>, allowDowngrade: Boolean): Boolean {
                shizukuCalled = true
                return true
            }
        }
        val sessionInstaller = SessionInstaller(
            context = null,
            installLog = installLog,
            prefs = prefs,
            shizukuBridgeOverride = shizukuBridge,
            packageInstallerFallbackOverride = { _, _, _ ->
                fallbackCalled = true
                true
            }
        )
        val sessionShaOk = sessionInstaller.installParts(
            id = 901,
            packageName = "com.example.sha.shizuku",
            parts = listOf(
                InstallPart(
                    name = "base.apk",
                    sizeBytes = 4L,
                    expectedSha256 = "0".repeat(64),
                    openStream = { ByteArrayInputStream("DATA".toByteArray()) }
                )
            )
        )
        assertFalse(sessionShaOk)
        assertFalse("Shizuku must not be invoked after SHA-256 mismatch", shizukuCalled)
        assertFalse("Fallback installer must not be invoked after SHA-256 mismatch", fallbackCalled)
        assertEquals(InstallFailureReason.INTEGRITY_HASH_MISMATCH, emittedShaStatus.await().failureReason)
    }

    @Test
    fun `Shizuku session streams multi-part split APKs and bounds process output buffers`() {
        val tempDir = Files.createTempDirectory("shizuku_splits_test").toFile()
        try {
            val baseFile = File(tempDir, "base.apk").apply { writeBytes("BASE-APK-BYTES".toByteArray()) }
            val splitFile = File(tempDir, "split_arm64.apk").apply { writeBytes("SPLIT-ARM64-BYTES".toByteArray()) }
            val receivedPayloads = linkedMapOf<String, ByteArray>()
            val commands = mutableListOf<String>()

            val ok = SessionInstaller.executeShizukuPmSession(
                stagedFiles = listOf("base.apk" to baseFile, "split_arm64.apk" to splitFile),
                createArgs = arrayOf("pm", "install-create", "-r", "--pkg", "com.example.splits"),
                timeoutMs = 5_000L,
                processStarter = { cmd ->
                    commands += cmd.joinToString(" ")
                    when (cmd.getOrNull(1)) {
                        "install-create" -> simpleHandle(0, stdout = "Success: created install session [999]\n")
                        "install-write" -> {
                            val partName = cmd[5]
                            val sink = ByteArrayOutputStream()
                            val writtenLatch = CountDownLatch(1)
                            val trackingOut = object : OutputStream() {
                                override fun write(b: Int) = sink.write(b)
                                override fun write(b: ByteArray, off: Int, len: Int) = sink.write(b, off, len)
                                override fun close() {
                                    receivedPayloads[partName] = sink.toByteArray()
                                    writtenLatch.countDown()
                                }
                            }
                            object : PrivilegedProcessHandle {
                                override val stdin: OutputStream = trackingOut
                                override val stdout: InputStream = ByteArrayInputStream("Success: streamed\n".toByteArray())
                                override val stderr: InputStream = ByteArrayInputStream(ByteArray(0))
                                override fun waitForExit(): Int {
                                    writtenLatch.await(5, TimeUnit.SECONDS)
                                    return 0
                                }
                                override fun destroyForcibly() {
                                    writtenLatch.countDown()
                                }
                            }
                        }
                        "install-commit" -> simpleHandle(0, stdout = "Success\n")
                        else -> simpleHandle(1, stderr = "Unexpected: ${cmd.joinToString(" ")}")
                    }
                }
            )

            assertTrue(ok)
            assertEquals("BASE-APK-BYTES", String(receivedPayloads["base.apk"]!!))
            assertEquals("SPLIT-ARM64-BYTES", String(receivedPayloads["split_arm64.apk"]!!))
            assertFalse("Committed session must not be abandoned", commands.any { it.contains("install-abandon") })

            // Verify output capping in PrivilegedProcessRunner
            val hugeOut = "A".repeat(10_000)
            val hugeErr = "E".repeat(10_000)
            val boundedResult = PrivilegedProcessRunner.run(
                handle = simpleHandle(0, stdout = hugeOut, stderr = hugeErr),
                input = null,
                timeoutMs = 5_000L,
                maxStdoutChars = 128,
                maxStderrChars = 64
            )
            assertFalse(boundedResult.timedOut)
            assertEquals(0, boundedResult.exitCode)
            assertEquals(128, boundedResult.stdout.length)
            assertEquals(64, boundedResult.stderr.length)
            assertNotNull(boundedResult.stdout)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun simpleHandle(
        exitCode: Int,
        stdout: String = "",
        stderr: String = ""
    ): PrivilegedProcessHandle = object : PrivilegedProcessHandle {
        override val stdin: OutputStream = ByteArrayOutputStream()
        override val stdout: InputStream = ByteArrayInputStream(stdout.toByteArray())
        override val stderr: InputStream = ByteArrayInputStream(stderr.toByteArray())
        override fun waitForExit(): Int = exitCode
        override fun destroyForcibly() = Unit
    }
}
