package com.apkup

import com.apkup.data.ui.InstallFailureReason
import com.apkup.util.ApkCompatibilityResult
import com.apkup.util.ApkIntegrityException
import com.apkup.util.ApkIntegrityVerifier
import com.apkup.util.BinaryAndroidManifestParser
import com.apkup.util.Downloader
import com.apkup.util.InstallLog
import com.apkup.util.InstallPart
import com.apkup.util.ParsedApkManifest
import com.apkup.util.PrivilegedProcessHandle
import com.apkup.util.RootCommandOutput
import com.apkup.util.RootInstaller
import com.apkup.util.RootShellExecutor
import com.apkup.util.SessionInstaller
import com.apkup.util.VerifiedApkArtifact
import com.apkup.util.VerifiedApkBundle
import com.apkup.util.VerifiedApkSigners
import com.apkup.util.writeVerifiedPartsToSession
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class VerifiedApkBundleSecurityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun buildMinimalAxml(packageName: String, versionCode: Int = 10): ByteArray {
        val strings = listOf("manifest", "package", packageName, "versionCode", "http://schemas.android.com/apk/res/android")
        fun writeU16(out: ByteArrayOutputStream, v: Int) {
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
        }
        fun writeU32(out: ByteArrayOutputStream, v: Int) {
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
            out.write((v ushr 16) and 0xFF)
            out.write((v ushr 24) and 0xFF)
        }

        val strData = ByteArrayOutputStream()
        val offsets = IntArray(strings.size)
        strings.forEachIndexed { idx, s ->
            offsets[idx] = strData.size()
            val utf8 = s.toByteArray(Charsets.UTF_8)
            strData.write(s.length)
            strData.write(utf8.size)
            strData.write(utf8)
            strData.write(0)
        }
        while (strData.size() % 4 != 0) strData.write(0)

        val spHeaderSize = 28
        val stringsStart = spHeaderSize + strings.size * 4
        val spChunkSize = stringsStart + strData.size()
        val sp = ByteArrayOutputStream()
        writeU16(sp, 0x0001)
        writeU16(sp, spHeaderSize)
        writeU32(sp, spChunkSize)
        writeU32(sp, strings.size)
        writeU32(sp, 0)
        writeU32(sp, 0x0100) // UTF-8
        writeU32(sp, stringsStart)
        writeU32(sp, 0)
        offsets.forEach { writeU32(sp, it) }
        sp.write(strData.toByteArray())

        val elem = ByteArrayOutputStream()
        val elemHeaderSize = 16
        val attrCount = 2
        val elemChunkSize = elemHeaderSize + 20 + attrCount * 20
        writeU16(elem, 0x0102)
        writeU16(elem, elemHeaderSize)
        writeU32(elem, elemChunkSize)
        writeU32(elem, 1) // lineNumber
        writeU32(elem, -1) // comment
        writeU32(elem, -1) // ns
        writeU32(elem, 0) // name = "manifest"
        writeU16(elem, 20) // attrStart
        writeU16(elem, 20) // attrSize
        writeU16(elem, attrCount)
        writeU16(elem, 0)
        writeU16(elem, 0)
        writeU16(elem, 0)
        // Attr 0: package
        writeU32(elem, -1)
        writeU32(elem, 1)
        writeU32(elem, 2)
        elem.write(byteArrayOf(0x08, 0x00, 0x00, 0x03))
        writeU32(elem, 2)
        // Attr 1: android:versionCode
        writeU32(elem, 4)
        writeU32(elem, 3)
        writeU32(elem, -1)
        elem.write(byteArrayOf(0x08, 0x00, 0x00, 0x10))
        writeU32(elem, versionCode)

        val totalSize = 8 + sp.size() + elem.size()
        val root = ByteArrayOutputStream()
        writeU16(root, 0x0003)
        writeU16(root, 8)
        writeU32(root, totalSize)
        root.write(sp.toByteArray())
        root.write(elem.toByteArray())
        return root.toByteArray()
    }

    private fun createApkWithAbis(fileName: String, packageName: String, abis: List<String>): File {
        val apk = tempFolder.newFile(fileName)
        ZipOutputStream(apk.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zip.write(buildMinimalAxml(packageName))
            zip.closeEntry()
            for (abi in abis) {
                zip.putNextEntry(ZipEntry("lib/$abi/libnative.so"))
                zip.write("ELF_STUB_$abi".toByteArray())
                zip.closeEntry()
            }
        }
        return apk
    }

    private fun buildSampleBundle(
        packageName: String,
        baseFile: File,
        splitFiles: List<File> = emptyList(),
        allowDowngrade: Boolean = false,
        verifyAgainstInstalled: Boolean = true
    ): VerifiedApkBundle {
        val signers = VerifiedApkSigners(
            activeSignersSha256 = setOf("a".repeat(64)),
            orderedLineageSha256 = emptyList(),
            hasMultipleSigners = false,
            schemeUsed = "v3"
        )
        val baseArtifact = VerifiedApkArtifact(
            file = baseFile,
            manifest = ParsedApkManifest(packageName = packageName, longVersionCode = 10L),
            signers = signers,
            sha256 = ApkIntegrityVerifier.computeFileSha256(baseFile),
            sizeBytes = baseFile.length()
        )
        val splitArtifacts = splitFiles.mapIndexed { idx, f ->
            VerifiedApkArtifact(
                file = f,
                manifest = ParsedApkManifest(packageName = packageName, splitName = "config.split_$idx", longVersionCode = 10L),
                signers = signers,
                sha256 = ApkIntegrityVerifier.computeFileSha256(f),
                sizeBytes = f.length()
            )
        }
        return VerifiedApkBundle(
            expectedPackageName = packageName,
            base = baseArtifact,
            splits = splitArtifacts,
            compatibility = ApkCompatibilityResult(isCompatible = true, requiredMinSdk = 24, targetSdk = 34),
            allowDowngrade = allowDowngrade,
            verifyAgainstInstalled = verifyAgainstInstalled
        )
    }

    @Test
    fun `BinaryAndroidManifestParser collects native ABIs in single ZIP pass`() {
        val apk = createApkWithAbis(
            fileName = "single_pass_abi.apk",
            packageName = "com.example.singlepass",
            abis = listOf("arm64-v8a", "armeabi-v7a")
        )
        val parsed = BinaryAndroidManifestParser.parseFromApkFile(apk)
        assertEquals("com.example.singlepass", parsed.packageName)
        assertEquals(setOf("arm64-v8a", "armeabi-v7a"), parsed.bundledAbis)
    }

    @Test
    fun `Downloader computes inline SHA-256 matching computeFileSha256 and markStagingReady reuses it`() = runTest {
        val payload = "PK\u0003\u0004mock-apk-payload-for-inline-hashing-1234567890".repeat(32).toByteArray()
        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(payload.toResponseBody("application/octet-stream".toMediaType()))
                    .build()
            }
            .build()
        val downloader = Downloader(mockClient, mockClient)
        val stagingRoot = tempFolder.newFolder("staging_root")
        val stagingDir = File(stagingRoot, "download_staging_42").apply { mkdirs() }
        val targetApk = File(stagingDir, "base.apk")

        var inlineSha: String? = null
        downloader.downloadToFileOrThrow(
            url = "https://example.com/app.apk",
            targetFile = targetApk,
            onSha256Computed = { sha -> inlineSha = sha }
        )

        val expectedSha = ApkIntegrityVerifier.computeFileSha256(targetApk)
        assertNotNull(inlineSha)
        assertEquals(expectedSha, inlineSha)

        downloader.markStagingReady(
            stagingDir = stagingDir,
            versionCode = 420L,
            precomputedSha256ByName = mapOf(targetApk.name to inlineSha!!)
        )

        val readyFiles = Downloader.getReadyStagingFiles(stagingRoot, updateId = 42, versionCode = 420L)
        assertNotNull(readyFiles)
        assertEquals(1, readyFiles!!.size)
        assertEquals(targetApk.canonicalPath, readyFiles.single().canonicalPath)
    }

    @Test
    fun `VerifiedApkBundle matchesParts fails closed on package, split count, flag, or hash mismatch`() {
        val base = tempFolder.newFile("base.apk").apply { writeBytes(ByteArray(64) { 1 }) }
        val split = tempFolder.newFile("split_arm64.apk").apply { writeBytes(ByteArray(32) { 2 }) }
        val bundle = buildSampleBundle("com.example.app", base, listOf(split))

        val matchingParts = listOf(
            InstallPart("base.apk", base.length(), bundle.base.sha256, base) { base.inputStream() },
            InstallPart("split_arm64.apk", split.length(), bundle.splits.single().sha256, split) { split.inputStream() }
        )
        assertTrue(bundle.matchesParts("com.example.app", matchingParts))
        assertFalse("Wrong package must fail closed", bundle.matchesParts("com.example.other", matchingParts))
        assertFalse("Missing split must fail closed", bundle.matchesParts("com.example.app", listOf(matchingParts.first())))
        assertFalse("Downgrade policy mismatch must fail closed", bundle.matchesParts("com.example.app", matchingParts, allowDowngrade = true))

        val streamOnlyParts = matchingParts.map { it.copy(backingFile = null) }
        assertFalse("Stream-only parts must fail closed", bundle.matchesParts("com.example.app", streamOnlyParts))

        val wrongHashParts = listOf(
            matchingParts[0].copy(expectedSha256 = "f".repeat(64)),
            matchingParts[1]
        )
        assertFalse("Conflicting expectedSha256 must fail closed", bundle.matchesParts("com.example.app", wrongHashParts))

        val saveOnlyBundle = buildSampleBundle("com.example.app", base, listOf(split), verifyAgainstInstalled = false)
        assertFalse("Unverified-against-installed bundle must fail closed", saveOnlyBundle.matchesParts("com.example.app", matchingParts))
    }

    @Test
    fun `Shizuku executeShizukuPmSession aborts before commit on TOCTOU same-length tamper`() {
        val stagedFile = tempFolder.newFile("shizuku_toctou.apk").apply {
            writeBytes("ORIGINAL_APK_BYTES_0123456789ABCDEF".toByteArray())
        }
        val originalSha = ApkIntegrityVerifier.computeFileSha256(stagedFile)
        val originalSize = stagedFile.length()

        // Mutate 1 byte AFTER verification while keeping identical file length (classic TOCTOU attack)
        val tampered = stagedFile.readBytes().also { it[0] = (it[0].toInt() xor 0xFF).toByte() }
        stagedFile.writeBytes(tampered)
        assertEquals(originalSize, stagedFile.length())

        val commandsExecuted = mutableListOf<String>()
        val starter: (Array<String>) -> PrivilegedProcessHandle = { cmd ->
            val joined = cmd.joinToString(" ")
            commandsExecuted += joined
            val stdoutText = when {
                joined.startsWith("pm install-create") -> "Success: created install session [77]"
                else -> "Success"
            }
            fakeProcessHandle(stdoutText)
        }

        try {
            SessionInstaller.executeShizukuPmSession(
                stagedFiles = listOf("base.apk" to stagedFile),
                createArgs = arrayOf("pm", "install-create", "-r"),
                processStarter = starter,
                expectedDigests = mapOf("base.apk" to (originalSize to originalSha))
            )
            fail("Expected ApkIntegrityException on TOCTOU tamper")
        } catch (ex: ApkIntegrityException) {
            assertEquals(ApkIntegrityException.Reason.HASH_MISMATCH, ex.reason)
        }

        assertFalse("pm install-commit must NEVER run after TOCTOU mismatch", commandsExecuted.any { it.contains("install-commit") })
        assertTrue("pm install-abandon MUST run after TOCTOU mismatch", commandsExecuted.any { it.contains("install-abandon 77") })
    }

    @Test
    fun `RootInstaller reuses VerifiedApkBundle without re-verify and blocks TOCTOU tamper before commit`() {
        val stagedFile = tempFolder.newFile("root_toctou.apk").apply {
            writeBytes("ROOT_APK_PAYLOAD_BYTES_9876543210".toByteArray())
        }
        val bundle = buildSampleBundle("com.example.rootapp", stagedFile)
        val parts = listOf(
            InstallPart("base.apk", stagedFile.length(), bundle.base.sha256, stagedFile) { stagedFile.inputStream() }
        )

        val verifyCalls = AtomicInteger(0)
        val commands = mutableListOf<String>()
        val fakeShell = object : RootShellExecutor {
            override fun runCommand(command: String): RootCommandOutput {
                commands += command
                return when {
                    command.startsWith("pm install-create") -> RootCommandOutput(0, "Success: created install session [88]")
                    else -> RootCommandOutput(0, "Success")
                }
            }

            override fun pipeToCommand(command: String, input: InputStream): RootCommandOutput {
                commands += command
                input.readBytes()
                return RootCommandOutput(0, "Success")
            }
        }

        val installer = RootInstaller(
            shellExecutor = fakeShell,
            integrityVerifier = { _, _ -> verifyCalls.incrementAndGet() },
            userIdProvider = { 0 }
        )

        // 1. Clean unmodified file with matching VerifiedApkBundle -> skips redundant verifier, commits cleanly
        val okResult = installer.executeRootInstall(
            packageName = "com.example.rootapp",
            parts = parts,
            verifiedBundle = bundle
        )
        assertTrue(okResult.success)
        assertEquals("VerifiedApkBundle must skip redundant verifyStagedApkFiles", 0, verifyCalls.get())
        assertTrue(commands.any { it.contains("install-commit 88") })

        // 2. Same-length 1-byte TOCTOU tamper AFTER verification -> aborts & abandons before commit!
        commands.clear()
        val tampered = stagedFile.readBytes().also { it[5] = (it[5].toInt() xor 0x01).toByte() }
        stagedFile.writeBytes(tampered)

        val tamperResult = installer.executeRootInstall(
            packageName = "com.example.rootapp",
            parts = parts,
            verifiedBundle = bundle
        )
        assertFalse(tamperResult.success)
        assertEquals(InstallFailureReason.INTEGRITY_HASH_MISMATCH, tamperResult.failureReason)
        assertFalse("pm install-commit must NEVER run on TOCTOU tamper", commands.any { it.contains("install-commit") })
        assertTrue("pm install-abandon MUST run on TOCTOU tamper", commands.any { it.contains("install-abandon 88") })

        // 3. Mismatched bundle (wrong package) -> must fall back to full integrityVerifier!
        val wrongPkgResult = installer.executeRootInstall(
            packageName = "com.example.different",
            parts = parts,
            verifiedBundle = bundle
        )
        assertEquals(1, verifyCalls.get())
        assertFalse(wrongPkgResult.success) // fails on TOCTOU stream check against part.expectedSha256 too!
    }

    @Test
    fun `writeVerifiedPartsToSession aborts before PackageInstaller commit on TOCTOU tamper`() {
        val stagedFile = tempFolder.newFile("pi_toctou.apk").apply {
            writeBytes("PACKAGE_INSTALLER_PAYLOAD_123456".toByteArray())
        }
        val originalSha = ApkIntegrityVerifier.computeFileSha256(stagedFile)

        // Tamper 1 byte after hash was pinned
        val tampered = stagedFile.readBytes().also { it[2] = (it[2].toInt() xor 0x55).toByte() }
        stagedFile.writeBytes(tampered)

        val part = InstallPart(
            name = "base.apk",
            sizeBytes = stagedFile.length(),
            expectedSha256 = originalSha,
            backingFile = stagedFile,
            openStream = { stagedFile.inputStream() }
        )

        try {
            writeVerifiedPartsToSession(
                id = 99,
                packageName = "com.example.pi",
                parts = listOf(part),
                installLog = InstallLog(),
                openWrite = { _, _ -> ByteArrayOutputStream() }
            )
            fail("Expected ApkIntegrityException on PackageInstaller TOCTOU tamper")
        } catch (ex: ApkIntegrityException) {
            assertEquals(ApkIntegrityException.Reason.HASH_MISMATCH, ex.reason)
        }
    }

    private fun fakeProcessHandle(stdoutText: String): PrivilegedProcessHandle {
        val sink = ByteArrayOutputStream()
        return object : PrivilegedProcessHandle {
            override val stdin: OutputStream = sink
            override val stdout: InputStream = ByteArrayInputStream(stdoutText.toByteArray())
            override val stderr: InputStream = ByteArrayInputStream(ByteArray(0))
            override fun waitForExit(): Int = 0
            override fun destroyForcibly() = Unit
        }
    }
}
