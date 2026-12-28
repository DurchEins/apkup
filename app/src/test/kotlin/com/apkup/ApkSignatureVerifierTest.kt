package com.apkup

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.FeatureInfo
import android.content.pm.InstrumentationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionGroupInfo
import android.content.pm.PermissionInfo
import android.content.pm.ProviderInfo
import android.content.pm.ResolveInfo
import android.content.pm.SharedLibraryInfo
import android.content.pm.Signature
import android.content.pm.VersionedPackage
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.UserHandle
import com.android.apksig.ApkSigner
import com.android.apksig.SigningCertificateLineage
import com.apkup.util.ApkIntegrityException
import com.apkup.util.ApkSignatureCheckResult
import com.apkup.util.ApkSignatureVerifier
import com.apkup.util.ParsedPackageSigningInfo
import com.apkup.util.SigningInfoSnapshot
import com.apkup.util.toSha256
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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

class ApkSignatureVerifierTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    data class KeyMaterial(
        val key: PrivateKey,
        val cert: X509Certificate,
        val sha256: String
    ) {
        val certBytes: ByteArray get() = cert.encoded
    }

    companion object {
        private lateinit var keyA: KeyMaterial
        private lateinit var keyB: KeyMaterial
        private lateinit var keyC: KeyMaterial

        @JvmStatic
        @BeforeClass
        fun generateTestKeypairs() {
            val dir = File(
                System.getProperty("java.io.tmpdir"),
                "apkup_sig_verifier_test_keys_${ProcessHandle.current().pid()}"
            ).apply {
                mkdirs()
                deleteOnExit()
            }
            keyA = createKeyMaterial(File(dir, "a.p12"), "keya", "CN=ApkUp Verifier Signer A")
            keyB = createKeyMaterial(File(dir, "b.p12"), "keyb", "CN=ApkUp Verifier Signer B")
            keyC = createKeyMaterial(File(dir, "c.p12"), "keyc", "CN=ApkUp Verifier Signer C")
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

    private class FakeSignature(private val rawBytes: ByteArray) : Signature(rawBytes) {
        override fun toByteArray(): ByteArray = rawBytes.copyOf()
    }

    private class FakeContext(
        private val pmProvider: () -> PackageManager
    ) : ContextWrapper(null) {
        constructor(pm: PackageManager) : this({ pm })

        override fun getPackageManager(): PackageManager = pmProvider()
    }

    @Suppress("DEPRECATION")
    private class FakePackageManager(
        private val onGetPackageInfoLegacy: (String, Int) -> PackageInfo = { pkg, _ ->
            throw PackageManager.NameNotFoundException(pkg)
        },
        private val onGetPackageInfoApi33: ((String, PackageInfoFlags?) -> PackageInfo)? = null,
        private val onGetPackageArchiveInfoLegacy: (String, Int) -> PackageInfo? = { _, _ -> null },
        private val onGetPackageArchiveInfoApi33: ((String, PackageInfoFlags?) -> PackageInfo?)? = null
    ) : NullableFlagsPackageManager() {
        val legacyPackageInfoCalls = mutableListOf<Pair<String, Int>>()
        val api33PackageInfoCalls = mutableListOf<String>()
        val legacyArchiveInfoCalls = mutableListOf<Pair<String, Int>>()
        val api33ArchiveInfoCalls = mutableListOf<String>()

        override fun getPackageInfo(packageName: String, flags: Int): PackageInfo {
            legacyPackageInfoCalls += packageName to flags
            return onGetPackageInfoLegacy(packageName, flags)
        }

        override fun onGetPackageInfoWithFlags(
            packageName: String,
            flags: PackageInfoFlags?
        ): PackageInfo {
            api33PackageInfoCalls += packageName
            return onGetPackageInfoApi33?.invoke(packageName, flags)
                ?: onGetPackageInfoLegacy(packageName, GET_SIGNING_CERTIFICATES)
        }

        override fun getPackageArchiveInfo(archiveFilePath: String, flags: Int): PackageInfo? {
            legacyArchiveInfoCalls += archiveFilePath to flags
            return onGetPackageArchiveInfoLegacy(archiveFilePath, flags)
        }

        override fun onGetPackageArchiveInfoWithFlags(
            archiveFilePath: String,
            flags: PackageInfoFlags?
        ): PackageInfo? {
            api33ArchiveInfoCalls += archiveFilePath
            return onGetPackageArchiveInfoApi33?.invoke(archiveFilePath, flags)
                ?: onGetPackageArchiveInfoLegacy(archiveFilePath, GET_SIGNING_CERTIFICATES)
        }

        // Minimal stubs for abstract methods on PackageManager
        override fun getPackageInfo(versionedPackage: VersionedPackage, flags: Int) = throw UnsupportedOperationException()
        override fun currentToCanonicalPackageNames(packageNames: Array<out String>) = emptyArray<String>()
        override fun canonicalToCurrentPackageNames(packageNames: Array<out String>) = emptyArray<String>()
        override fun getLaunchIntentForPackage(packageName: String) = null
        override fun getLeanbackLaunchIntentForPackage(packageName: String) = null
        override fun getPackageGids(packageName: String) = IntArray(0)
        override fun getPackageGids(packageName: String, flags: Int) = IntArray(0)
        override fun getPackageUid(packageName: String, flags: Int) = 0
        override fun getPermissionInfo(permName: String, flags: Int) = throw UnsupportedOperationException()
        override fun queryPermissionsByGroup(permissionGroup: String?, flags: Int) = emptyList<PermissionInfo>()
        override fun getPermissionGroupInfo(groupName: String, flags: Int) = throw UnsupportedOperationException()
        override fun getAllPermissionGroups(flags: Int) = emptyList<PermissionGroupInfo>()
        override fun getApplicationInfo(packageName: String, flags: Int) = throw UnsupportedOperationException()
        override fun getActivityInfo(component: ComponentName, flags: Int) = throw UnsupportedOperationException()
        override fun getReceiverInfo(component: ComponentName, flags: Int) = throw UnsupportedOperationException()
        override fun getServiceInfo(component: ComponentName, flags: Int) = throw UnsupportedOperationException()
        override fun getProviderInfo(component: ComponentName, flags: Int) = throw UnsupportedOperationException()
        override fun getInstalledPackages(flags: Int) = emptyList<PackageInfo>()
        override fun getPackagesHoldingPermissions(permissions: Array<out String>, flags: Int) = emptyList<PackageInfo>()
        override fun checkPermission(permName: String, packageName: String) = PERMISSION_DENIED
        override fun isPermissionRevokedByPolicy(permName: String, packageName: String) = false
        override fun addPermission(info: PermissionInfo) = false
        override fun addPermissionAsync(info: PermissionInfo) = false
        override fun removePermission(permName: String) = Unit
        override fun checkSignatures(packageName1: String, packageName2: String) = SIGNATURE_NO_MATCH
        override fun checkSignatures(uid1: Int, uid2: Int) = SIGNATURE_NO_MATCH
        override fun getPackagesForUid(uid: Int) = null
        override fun getNameForUid(uid: Int) = null
        override fun getInstalledApplications(flags: Int) = emptyList<ApplicationInfo>()
        override fun isInstantApp() = false
        override fun isInstantApp(packageName: String) = false
        override fun getInstantAppCookieMaxBytes() = 0
        override fun getInstantAppCookie() = ByteArray(0)
        override fun clearInstantAppCookie() = Unit
        override fun updateInstantAppCookie(cookie: ByteArray?) = Unit
        override fun getSystemSharedLibraryNames() = null
        override fun getSharedLibraries(flags: Int) = emptyList<SharedLibraryInfo>()
        override fun getChangedPackages(sequenceNumber: Int) = null
        override fun getSystemAvailableFeatures() = emptyArray<FeatureInfo>()
        override fun hasSystemFeature(featureName: String) = false
        override fun hasSystemFeature(featureName: String, version: Int) = false
        override fun resolveActivity(intent: Intent, flags: Int) = null
        override fun queryIntentActivities(intent: Intent, flags: Int) = emptyList<ResolveInfo>()
        override fun queryIntentActivityOptions(
            caller: ComponentName?,
            specifics: Array<out Intent>?,
            intent: Intent,
            flags: Int
        ) = emptyList<ResolveInfo>()
        override fun queryBroadcastReceivers(intent: Intent, flags: Int) = emptyList<ResolveInfo>()
        override fun resolveService(intent: Intent, flags: Int) = null
        override fun queryIntentServices(intent: Intent, flags: Int) = emptyList<ResolveInfo>()
        override fun queryIntentContentProviders(intent: Intent, flags: Int) = emptyList<ResolveInfo>()
        override fun resolveContentProvider(authority: String, flags: Int) = null
        override fun queryContentProviders(processName: String?, uid: Int, flags: Int) = emptyList<ProviderInfo>()
        override fun getInstrumentationInfo(className: ComponentName, flags: Int) = throw UnsupportedOperationException()
        override fun queryInstrumentation(targetPackage: String, flags: Int) = emptyList<InstrumentationInfo>()
        override fun getDrawable(packageName: String, resid: Int, appInfo: ApplicationInfo?) = null
        override fun getActivityIcon(activityName: ComponentName) = throw UnsupportedOperationException()
        override fun getActivityIcon(intent: Intent) = throw UnsupportedOperationException()
        override fun getActivityBanner(activityName: ComponentName) = null
        override fun getActivityBanner(intent: Intent) = null
        override fun getDefaultActivityIcon() = throw UnsupportedOperationException()
        override fun getApplicationIcon(info: ApplicationInfo) = throw UnsupportedOperationException()
        override fun getApplicationIcon(packageName: String) = throw UnsupportedOperationException()
        override fun getApplicationBanner(info: ApplicationInfo) = null
        override fun getApplicationBanner(packageName: String) = null
        override fun getActivityLogo(activityName: ComponentName) = null
        override fun getActivityLogo(intent: Intent) = null
        override fun getApplicationLogo(info: ApplicationInfo) = null
        override fun getApplicationLogo(packageName: String) = null
        override fun getUserBadgedIcon(drawable: Drawable, user: UserHandle) = drawable
        override fun getUserBadgedDrawableForDensity(
            drawable: Drawable,
            user: UserHandle,
            badgeLocation: Rect?,
            badgeDensity: Int
        ) = drawable
        override fun getUserBadgedLabel(label: CharSequence, user: UserHandle) = label
        override fun getText(packageName: String, resid: Int, appInfo: ApplicationInfo?) = null
        override fun getXml(packageName: String, resid: Int, appInfo: ApplicationInfo?) = null
        override fun getApplicationLabel(info: ApplicationInfo) = ""
        override fun getResourcesForActivity(activityName: ComponentName) = throw UnsupportedOperationException()
        override fun getResourcesForApplication(app: ApplicationInfo) = throw UnsupportedOperationException()
        override fun getResourcesForApplication(packageName: String) = throw UnsupportedOperationException()
        override fun verifyPendingInstall(id: Int, verificationCode: Int) = Unit
        override fun extendVerificationTimeout(id: Int, verificationCodeAtTimeout: Int, millisecondsToDelay: Long) = Unit
        override fun setInstallerPackageName(targetPackage: String, installerPackageName: String?) = Unit
        @Deprecated("Deprecated in Java")
        override fun getInstallerPackageName(packageName: String) = null
        @Deprecated("Deprecated in Java")
        override fun addPackageToPreferred(packageName: String) = Unit
        @Deprecated("Deprecated in Java")
        override fun removePackageFromPreferred(packageName: String) = Unit
        @Deprecated("Deprecated in Java")
        override fun getPreferredPackages(flags: Int) = emptyList<PackageInfo>()
        @Deprecated("Deprecated in Java")
        override fun addPreferredActivity(
            filter: IntentFilter,
            match: Int,
            set: Array<out ComponentName>?,
            activity: ComponentName
        ) = Unit
        @Deprecated("Deprecated in Java")
        override fun clearPackagePreferredActivities(packageName: String) = Unit
        @Deprecated("Deprecated in Java")
        override fun getPreferredActivities(
            outFilters: MutableList<IntentFilter>,
            outActivities: MutableList<ComponentName>,
            packageName: String?
        ) = 0
        override fun setComponentEnabledSetting(componentName: ComponentName, newState: Int, flags: Int) = Unit
        override fun getComponentEnabledSetting(componentName: ComponentName) = COMPONENT_ENABLED_STATE_DEFAULT
        override fun setApplicationEnabledSetting(packageName: String, newState: Int, flags: Int) = Unit
        override fun getApplicationEnabledSetting(packageName: String) = COMPONENT_ENABLED_STATE_DEFAULT
        override fun isSafeMode() = false
        override fun setApplicationCategoryHint(packageName: String, categoryHint: Int) = Unit
        override fun getPackageInstaller() = throw UnsupportedOperationException()
        override fun canRequestPackageInstalls() = false
    }

    @Suppress("DEPRECATION")
    private fun legacyPackageInfo(
        packageName: String,
        vararg sigs: ByteArray
    ): PackageInfo = PackageInfo().apply {
        this.packageName = packageName
        this.signatures = sigs.map { FakeSignature(it) }.toTypedArray()
    }

    // -------------------------------------------------------------------------
    // 1. verifyApkFilesAgainstInstalled: input guards, fresh install, PM errors
    // -------------------------------------------------------------------------

    @Test
    fun verifyApkFilesAgainstInstalledReturnsIndeterminateForInvalidInputs() {
        val pm = FakePackageManager()
        val context = FakeContext(pm)
        val validApk = buildSignedApk("valid.apk", "com.example.app", signers = listOf(keyA))
        val missingFile = File(tempFolder.root, "does_not_exist.apk")
        val directory = tempFolder.newFolder("apk_dir")

        assertEquals(
            ApkSignatureCheckResult.Indeterminate,
            ApkSignatureVerifier.verifyApkFilesAgainstInstalled(context, "com.example.app", emptyList())
        )
        assertEquals(
            ApkSignatureCheckResult.Indeterminate,
            ApkSignatureVerifier.verifyApkFilesAgainstInstalled(context, "   ", listOf(validApk))
        )
        assertEquals(
            ApkSignatureCheckResult.Indeterminate,
            ApkSignatureVerifier.verifyApkFilesAgainstInstalled(context, "com.example.app", listOf(missingFile))
        )
        assertEquals(
            ApkSignatureCheckResult.Indeterminate,
            ApkSignatureVerifier.verifyApkFilesAgainstInstalled(context, "com.example.app", listOf(directory))
        )
        assertTrue(pm.legacyPackageInfoCalls.isEmpty())
    }

    @Test
    fun verifyApkFilesAgainstInstalledHandlesFreshInstallAndUnexpectedPmError() {
        val pkg = "com.example.fresh"
        val signedApk = buildSignedApk("fresh.apk", pkg, signers = listOf(keyA))

        // Fresh install: PackageManager throws NameNotFoundException -> Compatible
        val notInstalledPm = FakePackageManager(
            onGetPackageInfoLegacy = { name, _ -> throw PackageManager.NameNotFoundException(name) }
        )
        assertEquals(
            ApkSignatureCheckResult.Compatible,
            ApkSignatureVerifier.verifyApkFilesAgainstInstalled(
                FakeContext(notInstalledPm),
                pkg,
                listOf(signedApk)
            )
        )

        // Unexpected PackageManager failure while reading installed package -> Indeterminate
        val crashingPm = FakePackageManager(
            onGetPackageInfoLegacy = { _, _ -> throw SecurityException("binder failure") }
        )
        assertEquals(
            ApkSignatureCheckResult.Indeterminate,
            ApkSignatureVerifier.verifyApkFilesAgainstInstalled(
                FakeContext(crashingPm),
                pkg,
                listOf(signedApk)
            )
        )
    }

    @Test
    fun verifyApkFilesAgainstInstalledDetectsMatchingAndMismatchedSignersAndRotation() {
        val pkg = "com.example.update"
        val baseKeyA = buildSignedApk("base_a.apk", pkg, signers = listOf(keyA))
        val baseKeyB = buildSignedApk("base_b.apk", pkg, signers = listOf(keyB))

        val installedKeyAPm = FakePackageManager(
            onGetPackageInfoLegacy = { _, _ -> legacyPackageInfo(pkg, keyA.certBytes) }
        )

        // Matching signer -> Compatible
        assertEquals(
            ApkSignatureCheckResult.Compatible,
            ApkSignatureVerifier.verifyApkFilesAgainstInstalled(
                FakeContext(installedKeyAPm),
                pkg,
                listOf(baseKeyA)
            )
        )

        // Mismatched signer -> Mismatch with installed and archive hashes
        val mismatch = ApkSignatureVerifier.verifyApkFilesAgainstInstalled(
            FakeContext(installedKeyAPm),
            pkg,
            listOf(baseKeyB)
        )
        assertTrue("Expected Mismatch, got $mismatch", mismatch is ApkSignatureCheckResult.Mismatch)
        val details = mismatch as ApkSignatureCheckResult.Mismatch
        assertEquals(setOf(keyA.sha256), details.installedSignersSha256)
        assertEquals(setOf(keyB.sha256), details.archiveSignersSha256)

        // Valid v3/v3.1 key rotation (keyA -> keyB) -> Compatible
        val lineage = SigningCertificateLineage.Builder(
            SigningCertificateLineage.SignerConfig.Builder(keyA.key, keyA.cert).build(),
            SigningCertificateLineage.SignerConfig.Builder(keyB.key, keyB.cert).build()
        ).setMinSdkVersion(29).build()
        val rotatedApk = buildSignedRotatedApk(
            fileName = "rotated_ab.apk",
            packageName = pkg,
            versionCode = 20,
            oldKey = keyA,
            newKey = keyB,
            lineage = lineage,
            v31TargetSdk = 33
        )
        assertEquals(
            ApkSignatureCheckResult.Compatible,
            ApkSignatureVerifier.verifyApkFilesAgainstInstalled(
                FakeContext(installedKeyAPm),
                pkg,
                listOf(rotatedApk)
            )
        )
    }

    // -------------------------------------------------------------------------
    // 2. Base APK cross-check wiring with PackageManager + split APK behavior
    // -------------------------------------------------------------------------

    @Test
    fun verifyApkFilesAgainstInstalledWiresBaseArchiveCrossCheckAndSkipsPmForSplits() {
        val pkg = "com.example.crosscheck"
        val baseApk = buildSignedApk("base_cc.apk", pkg, signers = listOf(keyA))
        val splitApk = buildSignedApk(
            fileName = "split_config_en.apk",
            packageName = pkg,
            splitName = "config.en",
            configForSplit = "base",
            signers = listOf(keyA)
        )

        // 1. Matching pmBase -> Compatible (getPackageArchiveInfo called for base)
        val matchingPm = FakePackageManager(
            onGetPackageInfoLegacy = { _, _ -> legacyPackageInfo(pkg, keyA.certBytes) },
            onGetPackageArchiveInfoLegacy = { _, _ -> legacyPackageInfo(pkg, keyA.certBytes) }
        )
        assertEquals(
            ApkSignatureCheckResult.Compatible,
            ApkSignatureVerifier.verifyApkFilesAgainstInstalled(
                FakeContext(matchingPm),
                pkg,
                listOf(baseApk)
            )
        )
        assertEquals(1, matchingPm.legacyArchiveInfoCalls.size)
        assertEquals(baseApk.absolutePath, matchingPm.legacyArchiveInfoCalls.single().first)

        // 2. Disagreeing pmBase -> Mismatch carrying installed & apksig signers
        val disagreeingPm = FakePackageManager(
            onGetPackageInfoLegacy = { _, _ -> legacyPackageInfo(pkg, keyA.certBytes) },
            onGetPackageArchiveInfoLegacy = { _, _ -> legacyPackageInfo(pkg, keyC.certBytes) }
        )
        val crossCheckMismatch = ApkSignatureVerifier.verifyApkFilesAgainstInstalled(
            FakeContext(disagreeingPm),
            pkg,
            listOf(baseApk)
        )
        assertTrue(
            "Expected Mismatch when pmBase disagrees with apksig, got $crossCheckMismatch",
            crossCheckMismatch is ApkSignatureCheckResult.Mismatch
        )
        val mismatchDetails = crossCheckMismatch as ApkSignatureCheckResult.Mismatch
        assertEquals(setOf(keyA.sha256), mismatchDetails.installedSignersSha256)
        assertEquals(setOf(keyA.sha256), mismatchDetails.archiveSignersSha256)

        // 3. pmBase == null -> falls back to apksig and succeeds
        val nullPmBase = FakePackageManager(
            onGetPackageInfoLegacy = { _, _ -> legacyPackageInfo(pkg, keyA.certBytes) },
            onGetPackageArchiveInfoLegacy = { _, _ -> null }
        )
        assertEquals(
            ApkSignatureCheckResult.Compatible,
            ApkSignatureVerifier.verifyApkFilesAgainstInstalled(
                FakeContext(nullPmBase),
                pkg,
                listOf(baseApk)
            )
        )
        assertEquals(1, nullPmBase.legacyArchiveInfoCalls.size)

        // 4. Split APK only -> getPackageArchiveInfo is NOT called, verified via apksig
        val splitOnlyPm = FakePackageManager(
            onGetPackageInfoLegacy = { _, _ -> legacyPackageInfo(pkg, keyA.certBytes) },
            onGetPackageArchiveInfoLegacy = { _, _ ->
                throw AssertionError("getPackageArchiveInfo must not be invoked for non-base splits")
            }
        )
        assertEquals(
            ApkSignatureCheckResult.Compatible,
            ApkSignatureVerifier.verifyApkFilesAgainstInstalled(
                FakeContext(splitOnlyPm),
                pkg,
                listOf(splitApk)
            )
        )
        assertTrue(splitOnlyPm.legacyArchiveInfoCalls.isEmpty())

        // 5. Base + split bundle -> getPackageArchiveInfo called only once (for base)
        val bundlePm = FakePackageManager(
            onGetPackageInfoLegacy = { _, _ -> legacyPackageInfo(pkg, keyA.certBytes) },
            onGetPackageArchiveInfoLegacy = { _, _ -> legacyPackageInfo(pkg, keyA.certBytes) }
        )
        assertEquals(
            ApkSignatureCheckResult.Compatible,
            ApkSignatureVerifier.verifyApkFilesAgainstInstalled(
                FakeContext(bundlePm),
                pkg,
                listOf(baseApk, splitApk)
            )
        )
        assertEquals(listOf(baseApk.absolutePath), bundlePm.legacyArchiveInfoCalls.map { it.first })
    }

    // -------------------------------------------------------------------------
    // 3. ApkIntegrityException & unexpected Throwable mapping
    // -------------------------------------------------------------------------

    @Test
    fun verifyApkFilesAgainstInstalledMapsIntegrityExceptionsAndUnexpectedErrors() {
        val pkg = "com.example.errors"
        val pm = FakePackageManager(
            onGetPackageInfoLegacy = { _, _ -> legacyPackageInfo(pkg, keyA.certBytes) }
        )
        val context = FakeContext(pm)

        // 1. SIGNATURE_MISMATCH (unsigned APK fails ApksigVerifier) -> Mismatch(emptySet, emptySet)
        val unsignedApk = buildUnsignedApk("unsigned.apk", pkg)
        assertEquals(
            ApkSignatureCheckResult.Mismatch(emptySet(), emptySet()),
            ApkSignatureVerifier.verifyApkFilesAgainstInstalled(context, pkg, listOf(unsignedApk))
        )

        // 2. INVALID_ARCHIVE (corrupt non-ZIP file fails BinaryAndroidManifestParser) -> Indeterminate
        val corruptApk = tempFolder.newFile("corrupt.apk").apply {
            writeBytes(byteArrayOf(0x00, 0x01, 0x02, 0x03, 0x04))
        }
        assertEquals(
            ApkSignatureCheckResult.Indeterminate,
            ApkSignatureVerifier.verifyApkFilesAgainstInstalled(context, pkg, listOf(corruptApk))
        )

        // 3. PACKAGE_MISMATCH thrown inside runCatching -> Mismatch(emptySet, emptySet)
        val validApk = buildSignedApk("valid_err.apk", pkg, signers = listOf(keyA))
        val packageMismatchContext = FakeContext {
            throw ApkIntegrityException("wrong package", ApkIntegrityException.Reason.PACKAGE_MISMATCH)
        }
        assertEquals(
            ApkSignatureCheckResult.Mismatch(emptySet(), emptySet()),
            ApkSignatureVerifier.verifyApkFilesAgainstInstalled(packageMismatchContext, pkg, listOf(validApk))
        )

        // 4. Other ApkIntegrityException reason (e.g. HASH_MISMATCH / VERSION_DOWNGRADE) -> Indeterminate
        val otherReasonContext = FakeContext {
            throw ApkIntegrityException("hash mismatch", ApkIntegrityException.Reason.HASH_MISMATCH)
        }
        assertEquals(
            ApkSignatureCheckResult.Indeterminate,
            ApkSignatureVerifier.verifyApkFilesAgainstInstalled(otherReasonContext, pkg, listOf(validApk))
        )

        // 5. Generic non-ApkIntegrityException throwable -> Indeterminate
        val genericErrorContext = FakeContext {
            throw IllegalStateException("unexpected context failure")
        }
        assertEquals(
            ApkSignatureCheckResult.Indeterminate,
            ApkSignatureVerifier.verifyApkFilesAgainstInstalled(genericErrorContext, pkg, listOf(validApk))
        )
    }

    // -------------------------------------------------------------------------
    // 4. Missing edge cases in verifyParsedSigningInfos
    // -------------------------------------------------------------------------

    @Test
    fun verifyParsedSigningInfosHandlesBlankPackageEmptyArchiveSignersAndEmptyArchiveList() {
        val pkg = "com.example.parsed"
        val installed = ParsedPackageSigningInfo(
            packageName = pkg,
            currentSigners = setOf(keyA.sha256),
            historySigners = emptySet(),
            hasMultipleSigners = false
        )
        val validArchive = ParsedPackageSigningInfo(
            packageName = pkg,
            currentSigners = setOf(keyA.sha256),
            historySigners = emptySet(),
            hasMultipleSigners = false
        )

        // 1. Blank package name -> Indeterminate
        assertEquals(
            ApkSignatureCheckResult.Indeterminate,
            ApkSignatureVerifier.verifyParsedSigningInfos(
                packageName = "   ",
                installed = installed,
                archives = listOf(validArchive)
            )
        )

        // 2. Archive with empty currentSigners -> Indeterminate
        assertEquals(
            ApkSignatureCheckResult.Indeterminate,
            ApkSignatureVerifier.verifyParsedSigningInfos(
                packageName = pkg,
                installed = installed,
                archives = listOf(
                    ParsedPackageSigningInfo(
                        packageName = pkg,
                        currentSigners = emptySet(),
                        historySigners = emptySet()
                    )
                )
            )
        )

        // 3. Archive containing only EMPTY_SHA256 (even formatted/uppercase) -> Indeterminate
        val formattedEmptySha = ApkSignatureVerifier.EMPTY_SHA256.chunked(2).joinToString(":").uppercase()
        assertEquals(
            ApkSignatureCheckResult.Indeterminate,
            ApkSignatureVerifier.verifyParsedSigningInfos(
                packageName = pkg,
                installed = installed,
                archives = listOf(
                    ParsedPackageSigningInfo(
                        packageName = pkg,
                        currentSigners = setOf(formattedEmptySha, "  "),
                        historySigners = emptySet()
                    )
                )
            )
        )

        // 4. Empty archives list when app is installed -> Indeterminate
        assertEquals(
            ApkSignatureCheckResult.Indeterminate,
            ApkSignatureVerifier.verifyParsedSigningInfos(
                packageName = pkg,
                installed = installed,
                archives = emptyList()
            )
        )

        // 5. Empty archives list when app is NOT installed -> Compatible
        assertEquals(
            ApkSignatureCheckResult.Compatible,
            ApkSignatureVerifier.verifyParsedSigningInfos(
                packageName = pkg,
                installed = null,
                archives = emptyList()
            )
        )
    }

    // -------------------------------------------------------------------------
    // 5. getInstalledPrimarySha256
    // -------------------------------------------------------------------------

    @Test
    fun getInstalledPrimarySha256HandlesNormalizationNotFoundEmptyAndExceptions() {
        val pkg = "com.example.primary"

        // 1. Installed package with valid signature -> lowercase normalized SHA-256
        val validPm = FakePackageManager(
            onGetPackageInfoLegacy = { _, _ -> legacyPackageInfo(pkg, keyA.certBytes) }
        )
        assertEquals(
            keyA.sha256,
            ApkSignatureVerifier.getInstalledPrimarySha256(FakeContext(validPm), pkg)
        )

        // 2. Package not installed (NameNotFoundException) -> null
        val missingPm = FakePackageManager(
            onGetPackageInfoLegacy = { name, _ -> throw PackageManager.NameNotFoundException(name) }
        )
        assertNull(ApkSignatureVerifier.getInstalledPrimarySha256(FakeContext(missingPm), pkg))

        // 3. Empty signatures array or empty signature byte array (EMPTY_SHA256 guard) -> null
        val emptySigsPm = FakePackageManager(
            onGetPackageInfoLegacy = { _, _ ->
                PackageInfo().apply {
                    packageName = pkg
                    @Suppress("DEPRECATION")
                    signatures = emptyArray()
                }
            }
        )
        assertNull(ApkSignatureVerifier.getInstalledPrimarySha256(FakeContext(emptySigsPm), pkg))

        val emptyBytesSigPm = FakePackageManager(
            onGetPackageInfoLegacy = { _, _ -> legacyPackageInfo(pkg, ByteArray(0)) }
        )
        assertNull(ApkSignatureVerifier.getInstalledPrimarySha256(FakeContext(emptyBytesSigPm), pkg))

        // 4. Unexpected exception from PackageManager -> null
        val throwingPm = FakePackageManager(
            onGetPackageInfoLegacy = { _, _ -> throw RuntimeException("pm IPC crash") }
        )
        assertNull(ApkSignatureVerifier.getInstalledPrimarySha256(FakeContext(throwingPm), pkg))

        // 5. normalizeHash strips colons/whitespace and lowercases
        val formattedHash = " ${keyA.sha256.chunked(2).joinToString(":").uppercase()} "
        assertEquals(keyA.sha256, ApkSignatureVerifier.normalizeHash(formattedHash))
        assertEquals("", ApkSignatureVerifier.normalizeHash(null))
    }

    // -------------------------------------------------------------------------
    // 6. Android API-level seams: API 33+ PackageInfoFlags, API 28+ signingInfo, legacy
    // -------------------------------------------------------------------------

    @Test
    fun getInstalledSigningPackageInfoDispatchesApi33AndLegacyAndHandlesNotFound() {
        val pkg = "com.example.sdk"
        val expectedInfo = legacyPackageInfo(pkg, keyA.certBytes)

        // API 33+ uses PackageInfoFlags overload
        val pmApi33 = FakePackageManager(
            onGetPackageInfoApi33 = { _, _ -> expectedInfo }
        )
        val result33 = ApkSignatureVerifier.getInstalledSigningPackageInfo(
            pm = pmApi33,
            packageName = pkg,
            sdkInt = Build.VERSION_CODES.TIRAMISU
        )
        assertSame(expectedInfo, result33)
        assertEquals(listOf(pkg), pmApi33.api33PackageInfoCalls)
        assertTrue(pmApi33.legacyPackageInfoCalls.isEmpty())

        // Pre-API 33 uses Int flags overload with GET_SIGNING_CERTIFICATES
        val pmApi32 = FakePackageManager(
            onGetPackageInfoLegacy = { _, _ -> expectedInfo }
        )
        val result32 = ApkSignatureVerifier.getInstalledSigningPackageInfo(
            pm = pmApi32,
            packageName = pkg,
            sdkInt = Build.VERSION_CODES.TIRAMISU - 1
        )
        assertSame(expectedInfo, result32)
        assertEquals(
            listOf(pkg to PackageManager.GET_SIGNING_CERTIFICATES),
            pmApi32.legacyPackageInfoCalls
        )
        assertTrue(pmApi32.api33PackageInfoCalls.isEmpty())

        // NameNotFoundException returns null on both API levels
        val notFoundPm = FakePackageManager(
            onGetPackageInfoLegacy = { name, _ -> throw PackageManager.NameNotFoundException(name) },
            onGetPackageInfoApi33 = { name, _ -> throw PackageManager.NameNotFoundException(name) }
        )
        assertNull(
            ApkSignatureVerifier.getInstalledSigningPackageInfo(notFoundPm, pkg, Build.VERSION_CODES.TIRAMISU)
        )
        assertNull(
            ApkSignatureVerifier.getInstalledSigningPackageInfo(notFoundPm, pkg, Build.VERSION_CODES.TIRAMISU - 1)
        )
    }

    @Test
    fun getArchiveSigningPackageInfoDispatchesApi33AndLegacyAndSwallowsExceptions() {
        val path = "/tmp/sample.apk"
        val expectedInfo = legacyPackageInfo("com.example.archive", keyA.certBytes)

        // API 33+ uses PackageInfoFlags overload
        val pmApi33 = FakePackageManager(
            onGetPackageArchiveInfoApi33 = { _, _ -> expectedInfo }
        )
        val result33 = ApkSignatureVerifier.getArchiveSigningPackageInfo(
            pm = pmApi33,
            archivePath = path,
            sdkInt = Build.VERSION_CODES.TIRAMISU
        )
        assertSame(expectedInfo, result33)
        assertEquals(listOf(path), pmApi33.api33ArchiveInfoCalls)
        assertTrue(pmApi33.legacyArchiveInfoCalls.isEmpty())

        // Pre-API 33 uses Int flags overload with GET_SIGNING_CERTIFICATES | GET_SIGNATURES
        val pmApi32 = FakePackageManager(
            onGetPackageArchiveInfoLegacy = { _, _ -> expectedInfo }
        )
        val result32 = ApkSignatureVerifier.getArchiveSigningPackageInfo(
            pm = pmApi32,
            archivePath = path,
            sdkInt = Build.VERSION_CODES.TIRAMISU - 1
        )
        assertSame(expectedInfo, result32)
        @Suppress("DEPRECATION")
        val expectedLegacyFlags = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        assertEquals(listOf(path to expectedLegacyFlags), pmApi32.legacyArchiveInfoCalls)
        assertTrue(pmApi32.api33ArchiveInfoCalls.isEmpty())

        // Exceptions are caught and return null
        val crashingPm = FakePackageManager(
            onGetPackageArchiveInfoLegacy = { _, _ -> throw RuntimeException("archive parse failed") },
            onGetPackageArchiveInfoApi33 = { _, _ -> throw RuntimeException("archive parse failed") }
        )
        assertNull(
            ApkSignatureVerifier.getArchiveSigningPackageInfo(crashingPm, path, Build.VERSION_CODES.TIRAMISU)
        )
        assertNull(
            ApkSignatureVerifier.getArchiveSigningPackageInfo(crashingPm, path, Build.VERSION_CODES.TIRAMISU - 1)
        )
    }

    @Test
    fun extractSignerSetsHandlesApi28SigningInfoRotationMultiSignerAndLegacyFallback() {
        val pkg = "com.example.extract"
        val infoWithLegacySingle = legacyPackageInfo(pkg, keyC.certBytes)
        val infoWithLegacyMulti = legacyPackageInfo(pkg, keyA.certBytes, keyB.certBytes)

        // 1. API 28+ single-signer with rotation history
        val (rotCurrent, rotHistory, rotMulti) = ApkSignatureVerifier.extractSignerSets(
            info = infoWithLegacySingle,
            sdkInt = Build.VERSION_CODES.P,
            signingInfoProvider = {
                SigningInfoSnapshot(
                    apkContentsSigners = listOf(FakeSignature(keyB.certBytes)),
                    signingCertificateHistory = listOf(
                        FakeSignature(keyA.certBytes),
                        FakeSignature(keyB.certBytes)
                    ),
                    hasMultipleSigners = false
                )
            }
        )
        assertEquals(setOf(keyB.sha256), rotCurrent)
        assertEquals(setOf(keyA.sha256, keyB.sha256), rotHistory)
        assertFalse(rotMulti)

        // 2. API 28+ multi-signer MUST always return empty history even if snapshot has history entries
        val (multiCurrent, multiHistory, isMulti) = ApkSignatureVerifier.extractSignerSets(
            info = infoWithLegacySingle,
            sdkInt = Build.VERSION_CODES.P,
            signingInfoProvider = {
                SigningInfoSnapshot(
                    apkContentsSigners = listOf(
                        FakeSignature(keyA.certBytes),
                        FakeSignature(keyB.certBytes)
                    ),
                    signingCertificateHistory = listOf(FakeSignature(keyC.certBytes)),
                    hasMultipleSigners = true
                )
            }
        )
        assertEquals(setOf(keyA.sha256, keyB.sha256), multiCurrent)
        assertTrue("Multi-signer must always return empty history", multiHistory.isEmpty())
        assertTrue(isMulti)

        // 3. API 28+ with signingInfo == null falls back cleanly to legacy info.signatures
        val (fallbackCurrent, fallbackHistory, fallbackMulti) = ApkSignatureVerifier.extractSignerSets(
            info = infoWithLegacySingle,
            sdkInt = Build.VERSION_CODES.P,
            signingInfoProvider = { null }
        )
        assertEquals(setOf(keyC.sha256), fallbackCurrent)
        assertTrue(fallbackHistory.isEmpty())
        assertFalse(fallbackMulti)

        // 4. Pre-API 28 skips signingInfoProvider and uses legacy info.signatures (including multi-signer)
        var providerCalled = false
        val (legacyCurrent, legacyHistory, legacyMulti) = ApkSignatureVerifier.extractSignerSets(
            info = infoWithLegacyMulti,
            sdkInt = Build.VERSION_CODES.P - 1,
            signingInfoProvider = {
                providerCalled = true
                null
            }
        )
        assertFalse("signingInfoProvider must not be called below API 28", providerCalled)
        assertEquals(setOf(keyA.sha256, keyB.sha256), legacyCurrent)
        assertTrue(legacyHistory.isEmpty())
        assertTrue(legacyMulti)

        // 5. Legacy info with null signatures -> empty set, hasMultipleSigners = false
        val emptyInfo = PackageInfo().apply {
            packageName = pkg
            @Suppress("DEPRECATION")
            signatures = null
        }
        val (emptyCurrent, emptyHistory, emptyMulti) = ApkSignatureVerifier.extractSignerSets(
            info = emptyInfo,
            sdkInt = Build.VERSION_CODES.P - 1
        )
        assertTrue(emptyCurrent.isEmpty())
        assertTrue(emptyHistory.isEmpty())
        assertFalse(emptyMulti)
    }

    // -------------------------------------------------------------------------
    // Offline APK / AXML fixture builders (matching ApkIntegrityVerifierSplitAndApksigTest)
    // -------------------------------------------------------------------------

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
