package com.apkup

import com.android.apksig.ApkSigner
import com.android.apksig.SigningCertificateLineage
import com.apkup.util.ApkIntegrityException
import com.apkup.util.ApksigVerifier
import com.apkup.util.toSha256
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ApksigVerifierTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    data class SignerMaterial(
        val key: PrivateKey,
        val cert: X509Certificate,
        val sha256: String
    )

    companion object {
        private lateinit var keyA: SignerMaterial
        private lateinit var keyB: SignerMaterial

        @JvmStatic
        @BeforeClass
        fun initKeys() {
            val dir = File(
                System.getProperty("java.io.tmpdir"),
                "apkup_apksig_unit_keys_${ProcessHandle.current().pid()}"
            ).apply {
                mkdirs()
                deleteOnExit()
            }
            keyA = createKey(File(dir, "a.p12"), "signer_a", "CN=ApksigVerifier Test A")
            keyB = createKey(File(dir, "b.p12"), "signer_b", "CN=ApksigVerifier Test B")
        }

        private fun createKey(ksFile: File, alias: String, dname: String): SignerMaterial {
            if (ksFile.exists()) ksFile.delete()
            val keytoolBin = File(System.getProperty("java.home"), "bin/keytool").let {
                if (File("${it.absolutePath}.exe").exists()) File("${it.absolutePath}.exe") else it
            }
            val pass = "apksig-test-pass"
            val proc = ProcessBuilder(
                keytoolBin.absolutePath,
                "-genkeypair",
                "-alias", alias,
                "-keyalg", "RSA",
                "-keysize", "2048",
                "-validity", "365",
                "-dname", dname,
                "-storetype", "PKCS12",
                "-keystore", ksFile.absolutePath,
                "-storepass", pass,
                "-keypass", pass
            ).redirectErrorStream(true).start()
            val output = proc.inputStream.bufferedReader().readText()
            check(proc.waitFor() == 0) { "keytool failed: $output" }

            val ks = KeyStore.getInstance("PKCS12")
            ksFile.inputStream().use { ks.load(it, pass.toCharArray()) }
            val priv = ks.getKey(alias, pass.toCharArray()) as PrivateKey
            val cert = ks.getCertificate(alias) as X509Certificate
            return SignerMaterial(priv, cert, cert.encoded.toSha256().lowercase(Locale.ROOT))
        }
    }

    @Test
    fun `file guards, SDK clamping, corrupt archive bytes, and passthrough ApkIntegrityException behave deterministically`() {
        assertTrue(ApksigVerifier.defaultPlatformSdkVersion() >= 29)

        // Missing file, directory, and 0-byte file -> INVALID_ARCHIVE
        val missing = File(tempFolder.root, "missing.apk")
        assertEquals(
            ApkIntegrityException.Reason.INVALID_ARCHIVE,
            assertThrows(ApkIntegrityException::class.java) {
                ApksigVerifier.verifyApkSignature(missing)
            }.reason
        )

        val dir = tempFolder.newFolder("dir.apk")
        assertEquals(
            ApkIntegrityException.Reason.INVALID_ARCHIVE,
            assertThrows(ApkIntegrityException::class.java) {
                ApksigVerifier.verifyApkSignature(dir)
            }.reason
        )

        val empty = tempFolder.newFile("empty.apk")
        assertEquals(
            ApkIntegrityException.Reason.INVALID_ARCHIVE,
            assertThrows(ApkIntegrityException::class.java) {
                ApksigVerifier.verifyApkSignature(empty)
            }.reason
        )

        // Corrupt non-ZIP bytes -> ApkFormatException mapped to INVALID_ARCHIVE
        val corrupt = tempFolder.newFile("corrupt.apk").apply {
            writeBytes("not-a-valid-zip-or-apk-payload".toByteArray())
        }
        val corruptEx = assertThrows(ApkIntegrityException::class.java) {
            ApksigVerifier.verifyApkSignature(corrupt, platformSdkVersion = 34)
        }
        assertEquals(ApkIntegrityException.Reason.INVALID_ARCHIVE, corruptEx.reason)
        assertFalse(corruptEx.isInternalVerifierError)

        // SDK clamping (< 29 coerced to 29) and direct ApkIntegrityException passthrough
        val dummyFile = tempFolder.newFile("passthrough.apk").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        var observedClampedSdk = -1
        val passthrough = ApkIntegrityException("custom passthrough", ApkIntegrityException.Reason.PACKAGE_MISMATCH)
        val rethrown = assertThrows(ApkIntegrityException::class.java) {
            ApksigVerifier.verifyApkSignatureInternal(
                apkFile = dummyFile,
                platformSdkVersion = 21,
                verifyRunner = { _, clampedSdk ->
                    observedClampedSdk = clampedSdk
                    throw passthrough
                }
            )
        }
        assertEquals(29, observedClampedSdk)
        assertEquals(ApkIntegrityException.Reason.PACKAGE_MISMATCH, rethrown.reason)
    }

    @Test
    fun `bit-flipped payload or signature block in signed v1 and v2_v3 APKs fails closed with SIGNATURE_MISMATCH`() {
        val payloadMarker = "PAYLOAD_MARKER_FOR_BITFLIP_DETECTION_1234567890".toByteArray()

        // 1. Tamper payload inside v2/v3 signed APK
        val v3Signed = signApk(
            name = "tamper_v3.apk",
            signers = listOf(keyA),
            v1 = true,
            v2 = true,
            v3 = true,
            minSdk = 29,
            extraPayload = payloadMarker
        )
        val v3TamperedBytes = v3Signed.readBytes()
        val markerIdx = indexOfSubArray(v3TamperedBytes, payloadMarker)
        assertTrue("Expected uncompressed payload marker in signed APK", markerIdx >= 0)
        v3TamperedBytes[markerIdx] = (v3TamperedBytes[markerIdx].toInt() xor 0xFF).toByte()
        val tamperedV3File = tempFolder.newFile("tamper_v3_flipped.apk").apply { writeBytes(v3TamperedBytes) }

        val v3Ex = assertThrows(ApkIntegrityException::class.java) {
            ApksigVerifier.verifyApkSignature(tamperedV3File, platformSdkVersion = 34)
        }
        assertEquals(ApkIntegrityException.Reason.SIGNATURE_MISMATCH, v3Ex.reason)
        assertFalse(v3Ex.isInternalVerifierError)

        // 2. Tamper payload inside v1-only signed APK (verified at platformSdkVersion = 29)
        val v1Signed = signApk(
            name = "tamper_v1.apk",
            signers = listOf(keyA),
            v1 = true,
            v2 = false,
            v3 = false,
            minSdk = 24,
            extraPayload = payloadMarker
        )
        val v1Bytes = v1Signed.readBytes()
        val v1MarkerIdx = indexOfSubArray(v1Bytes, payloadMarker)
        assertTrue(v1MarkerIdx >= 0)
        v1Bytes[v1MarkerIdx + 2] = (v1Bytes[v1MarkerIdx + 2].toInt() xor 0x55).toByte()
        val tamperedV1File = tempFolder.newFile("tamper_v1_flipped.apk").apply { writeBytes(v1Bytes) }

        val v1Ex = assertThrows(ApkIntegrityException::class.java) {
            ApksigVerifier.verifyApkSignature(tamperedV1File, platformSdkVersion = 29)
        }
        assertEquals(ApkIntegrityException.Reason.SIGNATURE_MISMATCH, v1Ex.reason)
        assertFalse(v1Ex.isInternalVerifierError)
    }

    @Test
    fun `verifies scheme precedence across v1-only, v2 single and multi-signer, v3, and SDK-dependent v3_1 rotation`() {
        // 1. v1-only at SDK 29 (clamped from 24 -> 29)
        val v1Only = signApk("v1_only.apk", listOf(keyA), v1 = true, v2 = false, v3 = false, minSdk = 24)
        val resV1 = ApksigVerifier.verifyApkSignature(v1Only, platformSdkVersion = 29)
        assertEquals("v1", resV1.schemeUsed)
        assertEquals(setOf(keyA.sha256), resV1.activeSignersSha256)
        assertTrue(resV1.orderedLineageSha256.isEmpty())
        assertFalse(resV1.hasMultipleSigners)

        // 2. v2-only single-signer and multi-signer
        val v2Single = signApk("v2_single.apk", listOf(keyA), v1 = false, v2 = true, v3 = false, minSdk = 29)
        val resV2Single = ApksigVerifier.verifyApkSignature(v2Single, platformSdkVersion = 34)
        assertEquals("v2", resV2Single.schemeUsed)
        assertEquals(setOf(keyA.sha256), resV2Single.activeSignersSha256)
        assertFalse(resV2Single.hasMultipleSigners)

        val v2Multi = signApk("v2_multi.apk", listOf(keyA, keyB), v1 = true, v2 = true, v3 = false, minSdk = 29)
        val resV2Multi = ApksigVerifier.verifyApkSignature(v2Multi, platformSdkVersion = 34)
        assertEquals("v2", resV2Multi.schemeUsed)
        assertEquals(setOf(keyA.sha256, keyB.sha256), resV2Multi.activeSignersSha256)
        assertTrue(resV2Multi.hasMultipleSigners)

        // 3. v3 unrotated
        val v3Only = signApk("v3_only.apk", listOf(keyA), v1 = false, v2 = true, v3 = true, minSdk = 29)
        val resV3 = ApksigVerifier.verifyApkSignature(v3Only, platformSdkVersion = 34)
        assertEquals("v3", resV3.schemeUsed)
        assertEquals(setOf(keyA.sha256), resV3.activeSignersSha256)

        // 4. v3.1 rotated (target SDK 33): on SDK 31 uses v3 with old keyA; on SDK 34 uses v3.1 with rotated keyB + lineage
        val lineage = SigningCertificateLineage.Builder(
            SigningCertificateLineage.SignerConfig.Builder(keyA.key, keyA.cert).build(),
            SigningCertificateLineage.SignerConfig.Builder(keyB.key, keyB.cert).build()
        ).setMinSdkVersion(29).build()

        val unsignedRot = buildUnsignedApk("unsigned_rot.apk", extraPayload = ByteArray(0))
        val v31Apk = tempFolder.newFile("rotated_v31.apk")
        val oldCfg = ApkSigner.SignerConfig.Builder("old", keyA.key, listOf(keyA.cert)).build()
        val newCfg = ApkSigner.SignerConfig.Builder("new", keyB.key, listOf(keyB.cert))
            .setLineageForMinSdkVersion(lineage, 33)
            .build()
        ApkSigner.Builder(listOf(oldCfg, newCfg))
            .setInputApk(unsignedRot)
            .setOutputApk(v31Apk)
            .setMinSdkVersion(29)
            .setMinSdkVersionForRotation(29)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .setSigningCertificateLineage(lineage)
            .build()
            .sign()

        val onSdk31 = ApksigVerifier.verifyApkSignature(v31Apk, platformSdkVersion = 31)
        assertEquals("v3", onSdk31.schemeUsed)
        assertEquals(setOf(keyA.sha256), onSdk31.activeSignersSha256)

        val onSdk34 = ApksigVerifier.verifyApkSignature(v31Apk, platformSdkVersion = 34)
        assertEquals("v3.1", onSdk34.schemeUsed)
        assertEquals(setOf(keyB.sha256), onSdk34.activeSignersSha256)
        assertEquals(listOf(keyA.sha256, keyB.sha256), onSdk34.orderedLineageSha256)
    }

    @Test
    fun `defensive fallback seams cover unknown scheme, non-matching SDK range fallback, empty allErrors, and empty certificates`() {
        // 1. Empty allErrors fallback message
        val emptyErrEx = ApksigVerifier.buildUnverifiedSignatureException("sample.apk", emptyList())
        assertEquals(ApkIntegrityException.Reason.SIGNATURE_MISMATCH, emptyErrEx.reason)
        assertTrue(emptyErrEx.message.orEmpty().contains("APK signature verification failed"))

        // 2. Unknown scheme with valid fallbackSignerCerts
        val unknownScheme = ApksigVerifier.extractVerifiedApkSigners(
            apkFileName = "unknown.apk",
            clampedSdk = 34,
            isV31 = false,
            v31Signers = emptyList(),
            isV3 = false,
            v3Signers = emptyList(),
            isV2 = false,
            v2Certs = emptyList(),
            isV1 = false,
            v1Certs = emptyList(),
            fallbackSignerCerts = listOf(keyA.cert),
            fallbackLineage = null
        )
        assertEquals("unknown", unknownScheme.schemeUsed)
        assertEquals(setOf(keyA.sha256), unknownScheme.activeSignersSha256)

        // 3. v31 matchingCerts empty when SDK is outside signer min..max -> falls back to fallbackSignerCerts / v31 certs
        val fallbackV31 = ApksigVerifier.extractVerifiedApkSigners(
            apkFileName = "v31_fallback.apk",
            clampedSdk = 34,
            isV31 = true,
            v31Signers = listOf(ApksigVerifier.RawSchemeSigner(35, 37, keyB.cert, null)),
            isV3 = false,
            v3Signers = emptyList(),
            isV2 = false,
            v2Certs = emptyList(),
            isV1 = false,
            v1Certs = emptyList(),
            fallbackSignerCerts = null,
            fallbackLineage = null
        )
        assertEquals("v3.1", fallbackV31.schemeUsed)
        assertEquals(setOf(keyB.sha256), fallbackV31.activeSignersSha256)

        // 4. Empty active certificates -> throws SIGNATURE_MISMATCH
        val noCertsEx = assertThrows(ApkIntegrityException::class.java) {
            ApksigVerifier.extractVerifiedApkSigners(
                apkFileName = "empty_certs.apk",
                clampedSdk = 34,
                isV31 = false,
                v31Signers = emptyList(),
                isV3 = false,
                v3Signers = emptyList(),
                isV2 = false,
                v2Certs = emptyList(),
                isV1 = false,
                v1Certs = emptyList(),
                fallbackSignerCerts = emptyList(),
                fallbackLineage = null
            )
        }
        assertEquals(ApkIntegrityException.Reason.SIGNATURE_MISMATCH, noCertsEx.reason)
    }

    private fun signApk(
        name: String,
        signers: List<SignerMaterial>,
        v1: Boolean,
        v2: Boolean,
        v3: Boolean,
        minSdk: Int,
        extraPayload: ByteArray = ByteArray(0)
    ): File {
        val unsigned = buildUnsignedApk("unsigned_$name", extraPayload)
        val signed = tempFolder.newFile(name)
        val configs = signers.mapIndexed { idx, s ->
            ApkSigner.SignerConfig.Builder("s$idx", s.key, listOf(s.cert)).build()
        }
        ApkSigner.Builder(configs)
            .setInputApk(unsigned)
            .setOutputApk(signed)
            .setMinSdkVersion(minSdk)
            .setV1SigningEnabled(v1)
            .setV2SigningEnabled(v2)
            .setV3SigningEnabled(v3)
            .build()
            .sign()
        return signed
    }

    private fun buildUnsignedApk(name: String, extraPayload: ByteArray): File {
        val file = tempFolder.newFile(name)
        val axml = minimalManifestAxml("com.example.apksig")
        ZipOutputStream(file.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zos.write(axml)
            zos.closeEntry()
            if (extraPayload.isNotEmpty()) {
                val stored = ZipEntry("assets/marker.bin").apply {
                    method = ZipEntry.STORED
                    size = extraPayload.size.toLong()
                    compressedSize = extraPayload.size.toLong()
                    val crc = java.util.zip.CRC32().apply { update(extraPayload) }
                    this.crc = crc.value
                }
                zos.putNextEntry(stored)
                zos.write(extraPayload)
                zos.closeEntry()
            }
        }
        return file
    }

    private fun indexOfSubArray(haystack: ByteArray, needle: ByteArray): Int {
        outer@ for (i in 0..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private fun minimalManifestAxml(packageName: String): ByteArray {
        val strings = listOf("manifest", "package", packageName)
        val encoded = strings.map { s ->
            val utf16 = s.toByteArray(Charsets.UTF_16LE)
            ByteArrayOutputStream().apply {
                write(s.length and 0xFF)
                write((s.length ushr 8) and 0xFF)
                write(utf16)
                write(0)
                write(0)
            }.toByteArray()
        }
        val poolData = ByteArrayOutputStream()
        val offsets = IntArray(encoded.size)
        for (i in encoded.indices) {
            offsets[i] = poolData.size()
            poolData.write(encoded[i])
        }
        while (poolData.size() % 4 != 0) poolData.write(0)
        val poolHeader = 28
        val stringsStart = poolHeader + offsets.size * 4
        val poolSize = stringsStart + poolData.size()
        val pool = ByteBuffer.allocate(poolSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0001).putShort(poolHeader.toShort()).putInt(poolSize)
            putInt(strings.size).putInt(0).putInt(0).putInt(stringsStart).putInt(0)
            offsets.forEach { putInt(it) }
            put(poolData.toByteArray())
        }.array()

        val startSize = 16 + 20 + 20
        val start = ByteBuffer.allocate(startSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0102).putShort(16).putInt(startSize).putInt(1).putInt(-1)
            putInt(-1).putInt(0).putShort(20).putShort(20).putShort(1).putShort(0).putShort(0).putShort(0)
            putInt(-1).putInt(1).putInt(2).putShort(8).put(0).put(0x03).putInt(2)
        }.array()

        val end = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0103).putShort(16).putInt(24).putInt(1).putInt(-1).putInt(-1).putInt(0)
        }.array()

        val total = 8 + pool.size + start.size + end.size
        return ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0003).putShort(8).putInt(total).put(pool).put(start).put(end)
        }.array()
    }
}
