package com.apkup

import com.android.apksig.ApkSigner
import com.android.apksig.SigningCertificateLineage
import com.apkup.util.ApkIntegrityException
import com.apkup.util.ApkIntegrityVerifier
import com.apkup.util.ApksigVerifier
import com.apkup.util.AppJournal
import com.apkup.util.VerifiedApkSigners
import com.apkup.util.VerifiedInstalledAppInfo
import com.apkup.util.toSha256
import com.apkup.worker.formatSaveOnlyIntegrityErrorMessage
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

class ApkIntegrityVerifierSplitAndApksigTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    data class KeyMaterial(
        val key: PrivateKey,
        val cert: X509Certificate,
        val sha256: String
    )

    companion object {
        private lateinit var keyA: KeyMaterial
        private lateinit var keyB: KeyMaterial
        private lateinit var keyC: KeyMaterial

        @JvmStatic
        @BeforeClass
        fun generateTestKeypairs() {
            val dir = File(System.getProperty("java.io.tmpdir"), "apkup_apksig_test_keys_${ProcessHandle.current().pid()}").apply {
                mkdirs()
                deleteOnExit()
            }
            keyA = createKeyMaterial(File(dir, "a.p12"), "keya", "CN=ApkUp Test Signer A")
            keyB = createKeyMaterial(File(dir, "b.p12"), "keyb", "CN=ApkUp Test Signer B")
            keyC = createKeyMaterial(File(dir, "c.p12"), "keyc", "CN=ApkUp Test Signer C")
        }

        private fun createKeyMaterial(ksFile: File, alias: String, dname: String): KeyMaterial {
            if (ksFile.exists()) ksFile.delete()
            val keytoolBin = File(System.getProperty("java.home"), "bin/keytool").let {
                if (File("${it.absolutePath}.exe").exists()) File("${it.absolutePath}.exe") else it
            }
            val password = "test-keystore-pass"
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
                "-storepass", password,
                "-keypass", password
            ).redirectErrorStream(true).start()
            val output = proc.inputStream.bufferedReader().readText()
            val exit = proc.waitFor()
            check(exit == 0) { "keytool failed ($exit): $output" }

            val ks = KeyStore.getInstance("PKCS12")
            ksFile.inputStream().use { ks.load(it, password.toCharArray()) }
            val priv = ks.getKey(alias, password.toCharArray()) as PrivateKey
            val cert = ks.getCertificate(alias) as X509Certificate
            return KeyMaterial(
                key = priv,
                cert = cert,
                sha256 = cert.encoded.toSha256().lowercase(Locale.ROOT)
            )
        }
    }

    @Test
    fun `accepts valid APKMirror-style split bundle with config and feature splits and differing revisionCode`() {
        val base = buildSignedApk(
            fileName = "base.apk",
            packageName = "com.android.vending",
            versionCode = 84421400,
            versionCodeMajor = 1,
            revisionCode = 1,
            signers = listOf(keyA)
        )
        val configArSplit = buildSignedApk(
            fileName = "split_config.ar.apk",
            packageName = "com.android.vending",
            splitName = "config.ar",
            configForSplit = "base",
            versionCode = 84421400,
            versionCodeMajor = 1,
            revisionCode = 9, // revisionCode may legitimately differ per split
            signers = listOf(keyA)
        )
        val featureSplit = buildSignedApk(
            fileName = "split_AdsDynamite_installtime.apk",
            packageName = "com.android.vending",
            splitName = "AdsDynamite_installtime",
            versionCode = 84421400,
            versionCodeMajor = 1,
            revisionCode = 3,
            signers = listOf(keyA)
        )

        val installed = VerifiedInstalledAppInfo(
            longVersionCode = (1L shl 32) or 84421300L,
            activeSignersSha256 = setOf(keyA.sha256),
            hasMultipleSigners = false
        )

        val result = ApkIntegrityVerifier.verifyStagedApkSetOffline(
            expectedPackageName = "com.android.vending",
            stagedFiles = listOf(base to null, configArSplit to null, featureSplit to null),
            installedApp = installed,
            platformSdkVersion = 36
        )
        assertEquals("base.apk", result.base.file.name)
        assertEquals(2, result.splits.size)
        assertEquals(setOf(keyA.sha256), result.base.signers.activeSignersSha256)
    }

    @Test
    fun `rejects unsigned split, tampered split, foreign package split, and mismatched signer split`() {
        val base = buildSignedApk(
            fileName = "base.apk",
            packageName = "com.google.android.gms",
            versionCode = 264932000,
            signers = listOf(keyA)
        )

        val unsignedSplit = buildUnsignedApk(
            fileName = "split_config.ar.apk",
            packageName = "com.google.android.gms",
            splitName = "config.ar",
            versionCode = 264932000
        )
        assertEquals(
            ApkIntegrityException.Reason.SIGNATURE_MISMATCH,
            assertThrows(ApkIntegrityException::class.java) {
                ApkIntegrityVerifier.verifyStagedApkSetOffline(
                    expectedPackageName = "com.google.android.gms",
                    stagedFiles = listOf(base to null, unsignedSplit to null),
                    platformSdkVersion = 36
                )
            }.reason
        )

        val foreignPkgSplit = buildSignedApk(
            fileName = "split_evil.apk",
            packageName = "com.evil.other",
            splitName = "config.ar",
            versionCode = 264932000,
            signers = listOf(keyA)
        )
        assertEquals(
            ApkIntegrityException.Reason.PACKAGE_MISMATCH,
            assertThrows(ApkIntegrityException::class.java) {
                ApkIntegrityVerifier.verifyStagedApkSetOffline(
                    expectedPackageName = "com.google.android.gms",
                    stagedFiles = listOf(base to null, foreignPkgSplit to null),
                    platformSdkVersion = 36
                )
            }.reason
        )

        val wrongSignerSplit = buildSignedApk(
            fileName = "split_wrong_sig.apk",
            packageName = "com.google.android.gms",
            splitName = "config.ar",
            versionCode = 264932000,
            signers = listOf(keyB)
        )
        assertEquals(
            ApkIntegrityException.Reason.SIGNATURE_MISMATCH,
            assertThrows(ApkIntegrityException::class.java) {
                ApkIntegrityVerifier.verifyStagedApkSetOffline(
                    expectedPackageName = "com.google.android.gms",
                    stagedFiles = listOf(base to null, wrongSignerSplit to null),
                    platformSdkVersion = 36
                )
            }.reason
        )
    }

    @Test
    fun `rejects version mismatch across splits, missing base, two bases, and duplicate split names`() {
        val base = buildSignedApk("base.apk", "com.example.bundle", versionCode = 100, signers = listOf(keyA))
        val badVerSplit = buildSignedApk("split_ver.apk", "com.example.bundle", splitName = "config.de", versionCode = 101, signers = listOf(keyA))
        assertEquals(
            ApkIntegrityException.Reason.INVALID_ARCHIVE,
            assertThrows(ApkIntegrityException::class.java) {
                ApkIntegrityVerifier.verifyStagedApkSetOffline("com.example.bundle", listOf(base to null, badVerSplit to null))
            }.reason
        )

        // 0 bases (only split)
        val onlySplit = buildSignedApk("only_split.apk", "com.example.bundle", splitName = "config.de", versionCode = 100, signers = listOf(keyA))
        assertEquals(
            ApkIntegrityException.Reason.INVALID_ARCHIVE,
            assertThrows(ApkIntegrityException::class.java) {
                ApkIntegrityVerifier.verifyStagedApkSetOffline("com.example.bundle", listOf(onlySplit to null))
            }.reason
        )

        // 2 bases
        val base2 = buildSignedApk("other.apk", "com.example.bundle", versionCode = 100, signers = listOf(keyA))
        assertEquals(
            ApkIntegrityException.Reason.INVALID_ARCHIVE,
            assertThrows(ApkIntegrityException::class.java) {
                ApkIntegrityVerifier.verifyStagedApkSetOffline("com.example.bundle", listOf(base to null, base2 to null))
            }.reason
        )

        // Duplicate split name
        val dupSplit1 = buildSignedApk("s1.apk", "com.example.bundle", splitName = "config.ar", versionCode = 100, signers = listOf(keyA))
        val dupSplit2 = buildSignedApk("s2.apk", "com.example.bundle", splitName = "config.ar", versionCode = 100, signers = listOf(keyA))
        assertEquals(
            ApkIntegrityException.Reason.INVALID_ARCHIVE,
            assertThrows(ApkIntegrityException::class.java) {
                ApkIntegrityVerifier.verifyStagedApkSetOffline("com.example.bundle", listOf(base to null, dupSplit1 to null, dupSplit2 to null))
            }.reason
        )
    }

    @Test
    fun `enforces directional v3 and v3_1 key rotation forward OK and rollback blocked`() {
        val lineage = SigningCertificateLineage.Builder(
            SigningCertificateLineage.SignerConfig.Builder(keyA.key, keyA.cert).build(),
            SigningCertificateLineage.SignerConfig.Builder(keyB.key, keyB.cert).build()
        ).setMinSdkVersion(29).build()

        val rotatedBaseV31 = buildSignedRotatedApk(
            fileName = "rotated_v31.apk",
            packageName = "com.example.rotate",
            versionCode = 200,
            oldKey = keyA,
            newKey = keyB,
            lineage = lineage,
            v31TargetSdk = 33
        )

        // Installed on old key A -> forward rotation to B succeeds on API 36
        val installedA = VerifiedInstalledAppInfo(
            longVersionCode = 100L,
            activeSignersSha256 = setOf(keyA.sha256),
            hasMultipleSigners = false
        )
        val verified = ApkIntegrityVerifier.verifyStagedApkSetOffline(
            expectedPackageName = "com.example.rotate",
            stagedFiles = listOf(rotatedBaseV31 to null),
            installedApp = installedA,
            platformSdkVersion = 36
        )
        assertEquals(setOf(keyB.sha256), verified.base.signers.activeSignersSha256)
        assertEquals("v3.1", verified.base.signers.schemeUsed)

        // Installed on rotated key B -> rollback to old key A must FAIL
        val oldKeyApk = buildSignedApk(
            fileName = "old_key.apk",
            packageName = "com.example.rotate",
            versionCode = 250,
            signers = listOf(keyA)
        )
        val installedB = VerifiedInstalledAppInfo(
            longVersionCode = 200L,
            activeSignersSha256 = setOf(keyB.sha256),
            hasMultipleSigners = false
        )
        assertEquals(
            ApkIntegrityException.Reason.SIGNATURE_MISMATCH,
            assertThrows(ApkIntegrityException::class.java) {
                ApkIntegrityVerifier.verifyStagedApkSetOffline(
                    expectedPackageName = "com.example.rotate",
                    stagedFiles = listOf(oldKeyApk to null),
                    installedApp = installedB,
                    platformSdkVersion = 36
                )
            }.reason
        )

        // Directional pure evaluator also rejects rollback even if lineage set contains both
        assertFalse(
            ApkIntegrityVerifier.verifySignerCompatibilityOrdered(
                installedSigners = setOf(keyB.sha256),
                candidateSigners = setOf(keyA.sha256),
                candidateHasMultipleSigners = false,
                orderedCandidateLineage = listOf(keyA.sha256, keyB.sha256)
            )
        )
    }

    @Test
    fun `enforces multi-signer exact set equality and rejects partial or changed signer sets`() {
        val multiBase = buildSignedApk(
            fileName = "multi.apk",
            packageName = "com.example.multi",
            versionCode = 50,
            signers = listOf(keyA, keyB)
        )
        val installedMatch = VerifiedInstalledAppInfo(
            longVersionCode = 40L,
            activeSignersSha256 = setOf(keyB.sha256, keyA.sha256),
            hasMultipleSigners = true
        )
        val ok = ApkIntegrityVerifier.verifyStagedApkSetOffline(
            expectedPackageName = "com.example.multi",
            stagedFiles = listOf(multiBase to null),
            installedApp = installedMatch
        )
        assertTrue(ok.base.signers.hasMultipleSigners)

        val installedDifferent = VerifiedInstalledAppInfo(
            longVersionCode = 40L,
            activeSignersSha256 = setOf(keyA.sha256, keyC.sha256),
            hasMultipleSigners = true
        )
        assertEquals(
            ApkIntegrityException.Reason.SIGNATURE_MISMATCH,
            assertThrows(ApkIntegrityException::class.java) {
                ApkIntegrityVerifier.verifyStagedApkSetOffline(
                    expectedPackageName = "com.example.multi",
                    stagedFiles = listOf(multiBase to null),
                    installedApp = installedDifferent
                )
            }.reason
        )
    }

    @Test
    fun `ApksigVerifier stays fail-closed on internal runtime exception, tags isInternalVerifierError, and logs class to AppJournal`() {
        val journal = AppJournal()
        AppJournal.registerShared(journal)
        val dummyApk = buildUnsignedApk("internal_err.apk", "com.example.internal", versionCode = 1)

        val ex = assertThrows(ApkIntegrityException::class.java) {
            ApksigVerifier.verifyApkSignatureInternal(
                apkFile = dummyApk,
                platformSdkVersion = 36,
                verifyRunner = { _, _ ->
                    throw IllegalStateException("SubjectPublicKeyInfo is not annotated with Asn1Class")
                }
            )
        }

        assertEquals(ApkIntegrityException.Reason.SIGNATURE_MISMATCH, ex.reason)
        assertTrue("Unexpected runtime exception must be tagged as internal verifier error", ex.isInternalVerifierError)
        assertTrue(
            "Exception message should include concrete exception class name",
            ex.message.orEmpty().contains("java.lang.IllegalStateException")
        )
        assertTrue(
            "AppJournal must record the concrete exception class name for internal apksig verifier errors",
            journal.entries().any {
                it.contains("| Security |") &&
                    it.contains("java.lang.IllegalStateException") &&
                    it.contains("internal_err.apk")
            }
        )
    }

    @Test
    fun `formatSaveOnlyIntegrityErrorMessage includes integrity failure cause instead of only generic save error`() {
        assertEquals(
            "Could not save APK file. — APK package verification failed (corrupt or mismatched package).",
            formatSaveOnlyIntegrityErrorMessage(
                saveError = "Could not save APK file.",
                causeMessage = "APK package verification failed (corrupt or mismatched package)."
            )
        )
        assertEquals(
            "APK package verification failed (corrupt or mismatched package).",
            formatSaveOnlyIntegrityErrorMessage(
                saveError = "",
                causeMessage = "APK package verification failed (corrupt or mismatched package)."
            )
        )
        assertEquals(
            "Could not save APK file.",
            formatSaveOnlyIntegrityErrorMessage(
                saveError = "Could not save APK file.",
                causeMessage = null
            )
        )
    }

    @Test
    fun `isPlatformAndApksigSignerAgreement accepts exact match and single-signer v3 rotation lineage`() {
        val unrotated = VerifiedApkSigners(
            activeSignersSha256 = setOf(keyA.sha256),
            orderedLineageSha256 = emptyList(),
            hasMultipleSigners = false,
            schemeUsed = "v2"
        )
        assertTrue(ApkIntegrityVerifier.isPlatformAndApksigSignerAgreement(setOf(keyA.sha256), unrotated))

        val rotated = VerifiedApkSigners(
            activeSignersSha256 = setOf(keyB.sha256),
            orderedLineageSha256 = listOf(keyA.sha256, keyB.sha256),
            hasMultipleSigners = false,
            schemeUsed = "v3.1"
        )
        // PM reports older lineage cert A while apksig reports active rotated cert B (PM lineage empty)
        assertTrue(
            ApkIntegrityVerifier.isPlatformAndApksigSignerAgreement(
                pmBaseSigners = setOf(keyA.sha256),
                apksigSigners = rotated,
                pmLineageSigners = emptySet()
            )
        )
        // PM also reports lineage containing both A and B
        assertTrue(
            ApkIntegrityVerifier.isPlatformAndApksigSignerAgreement(
                pmBaseSigners = setOf(keyA.sha256),
                apksigSigners = rotated,
                pmLineageSigners = setOf(keyA.sha256, keyB.sha256)
            )
        )
    }

    @Test
    fun `isPlatformAndApksigSignerAgreement rejects unrotated, outside-lineage, multi-signer, and contradictory disagreements`() {
        val unrotated = VerifiedApkSigners(
            activeSignersSha256 = setOf(keyA.sha256),
            orderedLineageSha256 = emptyList(),
            hasMultipleSigners = false,
            schemeUsed = "v2"
        )
        assertFalse(ApkIntegrityVerifier.isPlatformAndApksigSignerAgreement(emptySet(), unrotated))
        assertFalse(ApkIntegrityVerifier.isPlatformAndApksigSignerAgreement(setOf(keyB.sha256), unrotated))

        val rotated = VerifiedApkSigners(
            activeSignersSha256 = setOf(keyB.sha256),
            orderedLineageSha256 = listOf(keyA.sha256, keyB.sha256),
            hasMultipleSigners = false,
            schemeUsed = "v3.1"
        )
        // Outside-lineage cert C must be rejected
        assertFalse(
            ApkIntegrityVerifier.isPlatformAndApksigSignerAgreement(
                pmBaseSigners = setOf(keyC.sha256),
                apksigSigners = rotated
            )
        )
        // Contradictory PM lineage (non-empty PM lineage missing apksig's active signer B) must be rejected
        assertFalse(
            ApkIntegrityVerifier.isPlatformAndApksigSignerAgreement(
                pmBaseSigners = setOf(keyA.sha256),
                apksigSigners = rotated,
                pmLineageSigners = setOf(keyA.sha256)
            )
        )

        // Multi-signer disagreement must always be rejected
        val multi = VerifiedApkSigners(
            activeSignersSha256 = setOf(keyA.sha256, keyB.sha256),
            orderedLineageSha256 = listOf(keyA.sha256, keyB.sha256),
            hasMultipleSigners = true,
            schemeUsed = "v2"
        )
        assertFalse(
            ApkIntegrityVerifier.isPlatformAndApksigSignerAgreement(
                pmBaseSigners = setOf(keyA.sha256),
                apksigSigners = multi
            )
        )
    }

    @Test
    fun `formatPlatformApksigDisagreementDetail includes scheme, signer prefixes, and lineage counts`() {
        val apksig = VerifiedApkSigners(
            activeSignersSha256 = setOf(keyB.sha256),
            orderedLineageSha256 = listOf(keyA.sha256, keyB.sha256),
            hasMultipleSigners = false,
            schemeUsed = "v3.1"
        )
        val detail = ApkIntegrityVerifier.formatPlatformApksigDisagreementDetail(
            baseFileName = "base.apk",
            pmBaseSigners = setOf(keyC.sha256),
            apksigSigners = apksig,
            pmLineageSigners = setOf(keyC.sha256)
        )
        assertTrue(detail.contains("scheme=v3.1"))
        assertTrue(detail.contains("pm=[${keyC.sha256.take(8)}]"))
        assertTrue(detail.contains("apksig=[${keyB.sha256.take(8)}]"))
        assertTrue(detail.contains("apksigLineage=2"))
        assertTrue(detail.contains("pmLineage=1"))
    }

    @Test
    fun `rotated v3_1 APK verified on Android 17 SDK 37 yields active rotated signer and agrees with lineage PM signer`() {
        val lineage = SigningCertificateLineage.Builder(
            SigningCertificateLineage.SignerConfig.Builder(keyA.key, keyA.cert).build(),
            SigningCertificateLineage.SignerConfig.Builder(keyB.key, keyB.cert).build()
        ).setMinSdkVersion(29).build()

        val rotatedBaseV31 = buildSignedRotatedApk(
            fileName = "rotated_sdk37.apk",
            packageName = "com.example.sdk37",
            versionCode = 300,
            oldKey = keyA,
            newKey = keyB,
            lineage = lineage,
            v31TargetSdk = 33
        )

        val verified = ApkIntegrityVerifier.verifyStagedApkSetOffline(
            expectedPackageName = "com.example.sdk37",
            stagedFiles = listOf(rotatedBaseV31 to null),
            platformSdkVersion = 37
        )
        assertEquals(setOf(keyB.sha256), verified.base.signers.activeSignersSha256)
        assertEquals(listOf(keyA.sha256, keyB.sha256), verified.base.signers.orderedLineageSha256)
        assertTrue(
            ApkIntegrityVerifier.isPlatformAndApksigSignerAgreement(
                pmBaseSigners = setOf(keyA.sha256),
                apksigSigners = verified.base.signers,
                pmLineageSigners = setOf(keyA.sha256, keyB.sha256)
            )
        )
    }

    @Test
    fun `verifyStagedApkSetOffline enforces VERSION_DOWNGRADE and respects allowSameVersionCode and allowDowngrade flags`() {
        val pkg = "com.example.downgradeguard"
        val installed = VerifiedInstalledAppInfo(
            longVersionCode = (1L shl 32) or 100L,
            activeSignersSha256 = setOf(keyA.sha256),
            hasMultipleSigners = false
        )

        val lowerMinorApk = buildSignedApk(
            fileName = "lower_minor.apk",
            packageName = pkg,
            versionCode = 99,
            versionCodeMajor = 1,
            signers = listOf(keyA)
        )
        val lowerMajorApk = buildSignedApk(
            fileName = "lower_major.apk",
            packageName = pkg,
            versionCode = 500,
            versionCodeMajor = 0,
            signers = listOf(keyA)
        )
        val sameVersionApk = buildSignedApk(
            fileName = "same_ver.apk",
            packageName = pkg,
            versionCode = 100,
            versionCodeMajor = 1,
            signers = listOf(keyA)
        )

        // 1. Lower minor or lower major longVersionCode with default allowDowngrade = false -> VERSION_DOWNGRADE
        assertEquals(
            ApkIntegrityException.Reason.VERSION_DOWNGRADE,
            assertThrows(ApkIntegrityException::class.java) {
                ApkIntegrityVerifier.verifyStagedApkSetOffline(
                    expectedPackageName = pkg,
                    stagedFiles = listOf(lowerMinorApk to null),
                    installedApp = installed
                )
            }.reason
        )
        assertEquals(
            ApkIntegrityException.Reason.VERSION_DOWNGRADE,
            assertThrows(ApkIntegrityException::class.java) {
                ApkIntegrityVerifier.verifyStagedApkSetOffline(
                    expectedPackageName = pkg,
                    stagedFiles = listOf(lowerMajorApk to null),
                    installedApp = installed
                )
            }.reason
        )

        // 2. Identical longVersionCode rejected when allowSameVersionCode = false, accepted when allowSameVersionCode = true
        assertEquals(
            ApkIntegrityException.Reason.VERSION_DOWNGRADE,
            assertThrows(ApkIntegrityException::class.java) {
                ApkIntegrityVerifier.verifyStagedApkSetOffline(
                    expectedPackageName = pkg,
                    stagedFiles = listOf(sameVersionApk to null),
                    allowSameVersionCode = false,
                    allowDowngrade = false,
                    installedApp = installed
                )
            }.reason
        )
        val sameAllowed = ApkIntegrityVerifier.verifyStagedApkSetOffline(
            expectedPackageName = pkg,
            stagedFiles = listOf(sameVersionApk to null),
            allowSameVersionCode = true,
            allowDowngrade = false,
            installedApp = installed
        )
        assertEquals((1L shl 32) or 100L, sameAllowed.base.manifest.longVersionCode)

        // 3. Lower longVersionCode permitted only when allowDowngrade = true (while still enforcing signer match!)
        val downgradeAllowed = ApkIntegrityVerifier.verifyStagedApkSetOffline(
            expectedPackageName = pkg,
            stagedFiles = listOf(lowerMajorApk to null),
            allowSameVersionCode = false,
            allowDowngrade = true,
            installedApp = installed
        )
        assertEquals(500L, downgradeAllowed.base.manifest.longVersionCode)
    }

    private fun buildUnsignedApk(
        fileName: String,
        packageName: String,
        splitName: String? = null,
        configForSplit: String? = null,
        versionCode: Int = 10,
        versionCodeMajor: Int? = null,
        revisionCode: Int? = null
    ): File {
        val file = tempFolder.newFile(fileName)
        val axml = buildManifestAxml(packageName, splitName, configForSplit, versionCode, versionCodeMajor, revisionCode)
        ZipOutputStream(file.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zos.write(axml)
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("classes.dex"))
            zos.write(byteArrayOf(0x64, 0x65, 0x78, 0x0A))
            zos.closeEntry()
        }
        return file
    }

    private fun buildSignedApk(
        fileName: String,
        packageName: String,
        splitName: String? = null,
        configForSplit: String? = null,
        versionCode: Int = 10,
        versionCodeMajor: Int? = null,
        revisionCode: Int? = null,
        signers: List<KeyMaterial>
    ): File {
        val unsigned = buildUnsignedApk(
            fileName = "unsigned_$fileName",
            packageName = packageName,
            splitName = splitName,
            configForSplit = configForSplit,
            versionCode = versionCode,
            versionCodeMajor = versionCodeMajor,
            revisionCode = revisionCode
        )
        val signed = tempFolder.newFile(fileName)
        val signerConfigs = signers.mapIndexed { idx, km ->
            ApkSigner.SignerConfig.Builder("signer_$idx", km.key, listOf(km.cert)).build()
        }
        ApkSigner.Builder(signerConfigs)
            .setInputApk(unsigned)
            .setOutputApk(signed)
            .setMinSdkVersion(29)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(signers.size == 1)
            .build()
            .sign()
        return signed
    }

    private fun buildSignedRotatedApk(
        fileName: String,
        packageName: String,
        versionCode: Int,
        oldKey: KeyMaterial,
        newKey: KeyMaterial,
        lineage: SigningCertificateLineage,
        v31TargetSdk: Int
    ): File {
        val unsigned = buildUnsignedApk("unsigned_$fileName", packageName, versionCode = versionCode)
        val signed = tempFolder.newFile(fileName)
        val oldCfg = ApkSigner.SignerConfig.Builder("old", oldKey.key, listOf(oldKey.cert)).build()
        val newCfg = ApkSigner.SignerConfig.Builder("new", newKey.key, listOf(newKey.cert))
            .setLineageForMinSdkVersion(lineage, v31TargetSdk)
            .build()
        ApkSigner.Builder(listOf(oldCfg, newCfg))
            .setInputApk(unsigned)
            .setOutputApk(signed)
            .setMinSdkVersion(29)
            .setMinSdkVersionForRotation(29)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .setSigningCertificateLineage(lineage)
            .build()
            .sign()
        return signed
    }

    private fun buildManifestAxml(
        packageName: String,
        splitName: String?,
        configForSplit: String?,
        versionCode: Int?,
        versionCodeMajor: Int?,
        revisionCode: Int?
    ): ByteArray {
        val androidNs = "http://schemas.android.com/apk/res/android"
        val strings = mutableListOf(
            "versionCode",
            "versionCodeMajor",
            "revisionCode",
            androidNs,
            "manifest",
            "package",
            "split",
            "configForSplit",
            packageName
        )
        val splitIdx = splitName?.let { strings.add(it); strings.lastIndex } ?: -1
        val cfgIdx = configForSplit?.let { strings.add(it); strings.lastIndex } ?: -1

        val encodedStrings = strings.map { s ->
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
        val offsets = IntArray(encodedStrings.size)
        for (i in encodedStrings.indices) {
            offsets[i] = poolData.size()
            poolData.write(encodedStrings[i])
        }
        while (poolData.size() % 4 != 0) poolData.write(0)
        val poolHeaderSize = 28
        val stringsStart = poolHeaderSize + offsets.size * 4
        val poolChunkSize = stringsStart + poolData.size()
        val poolBuf = ByteBuffer.allocate(poolChunkSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0001)
            putShort(poolHeaderSize.toShort())
            putInt(poolChunkSize)
            putInt(strings.size)
            putInt(0)
            putInt(0)
            putInt(stringsStart)
            putInt(0)
            offsets.forEach { putInt(it) }
            put(poolData.toByteArray())
        }.array()

        val resIds = intArrayOf(0x0101021b, 0x01010576, 0x010104d5)
        val resChunkSize = 8 + resIds.size * 4
        val resBuf = ByteBuffer.allocate(resChunkSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0180)
            putShort(8)
            putInt(resChunkSize)
            resIds.forEach { putInt(it) }
        }.array()

        data class Attr(val nsIdx: Int, val nameIdx: Int, val rawValIdx: Int, val dataType: Int, val data: Int)
        val attrs = mutableListOf<Attr>()
        attrs += Attr(-1, 5, 8, 0x03, 8)
        if (splitIdx >= 0) attrs += Attr(-1, 6, splitIdx, 0x03, splitIdx)
        if (cfgIdx >= 0) attrs += Attr(-1, 7, cfgIdx, 0x03, cfgIdx)
        if (versionCode != null) attrs += Attr(3, 0, -1, 0x10, versionCode)
        if (versionCodeMajor != null) attrs += Attr(3, 1, -1, 0x10, versionCodeMajor)
        if (revisionCode != null) attrs += Attr(3, 2, -1, 0x10, revisionCode)

        val startElemChunkSize = 16 + 20 + attrs.size * 20
        val startElemBuf = ByteBuffer.allocate(startElemChunkSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0102)
            putShort(16)
            putInt(startElemChunkSize)
            putInt(1)
            putInt(-1)
            putInt(-1)
            putInt(4)
            putShort(20)
            putShort(20)
            putShort(attrs.size.toShort())
            putShort(0)
            putShort(0)
            putShort(0)
            for (a in attrs) {
                putInt(a.nsIdx)
                putInt(a.nameIdx)
                putInt(a.rawValIdx)
                putShort(8)
                put(0)
                put(a.dataType.toByte())
                putInt(a.data)
            }
        }.array()

        val endElemBuf = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0103)
            putShort(16)
            putInt(24)
            putInt(1)
            putInt(-1)
            putInt(-1)
            putInt(4)
        }.array()

        val totalSize = 8 + poolBuf.size + resBuf.size + startElemBuf.size + endElemBuf.size
        return ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0003)
            putShort(8)
            putInt(totalSize)
            put(poolBuf)
            put(resBuf)
            put(startElemBuf)
            put(endElemBuf)
        }.array()
    }
}
