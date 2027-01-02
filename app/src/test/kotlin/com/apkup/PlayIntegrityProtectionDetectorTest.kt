package com.apkup

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import com.apkup.data.ui.InstallOrigin
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.util.PlayIntegrityProtectionDetector
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PlayIntegrityProtectionDetectorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Before
    fun setUp() {
        PlayIntegrityProtectionDetector.apkFilesScannerForTest = null
        PlayIntegrityProtectionDetector.clearCacheForTest()
    }

    @After
    fun tearDown() {
        PlayIntegrityProtectionDetector.apkFilesScannerForTest = null
        PlayIntegrityProtectionDetector.clearCacheForTest()
    }

    @Test
    fun isPairipEntryName_matchesNativeAndAssetMarkersOnly() {
        assertTrue(PlayIntegrityProtectionDetector.isPairipEntryName("lib/arm64-v8a/libpairipcore.so"))
        assertTrue(PlayIntegrityProtectionDetector.isPairipEntryName("lib/armeabi-v7a/libpairipcore.so"))
        assertTrue(PlayIntegrityProtectionDetector.isPairipEntryName("LIB/X86_64/LIBPAIRIPCORE.SO"))
        assertTrue(PlayIntegrityProtectionDetector.isPairipEntryName("assets/pairip/config.bin"))
        assertTrue(PlayIntegrityProtectionDetector.isPairipEntryName("\\assets\\pairip\\lic"))
        assertTrue(PlayIntegrityProtectionDetector.isPairipEntryName("libpairipcore.so"))

        assertFalse(PlayIntegrityProtectionDetector.isPairipEntryName(""))
        assertFalse(PlayIntegrityProtectionDetector.isPairipEntryName("///"))
        assertFalse(PlayIntegrityProtectionDetector.isPairipEntryName("lib/arm64-v8a/libcrypto.so"))
        assertFalse(PlayIntegrityProtectionDetector.isPairipEntryName("classes.dex"))
        assertFalse(PlayIntegrityProtectionDetector.isPairipEntryName("assets/other/file.txt"))
    }

    @Test
    fun hasPairipProtection_detectsPairipInsideApkZipSkipsDirectoriesEmptyFilesAndEnforces8192EntryCap() {
        val protectedApk = tempFolder.newFile("protected.apk")
        ZipOutputStream(FileOutputStream(protectedApk)).use { zos ->
            zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zos.write(byteArrayOf(1, 2, 3))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("lib/arm64-v8a/libpairipcore.so"))
            zos.write(byteArrayOf(0x7F, 0x45, 0x4C, 0x46))
            zos.closeEntry()
        }

        val cleanApk = tempFolder.newFile("clean.apk")
        ZipOutputStream(FileOutputStream(cleanApk)).use { zos ->
            // Directory entry with Pairip prefix must be skipped (!entry.isDirectory)
            zos.putNextEntry(ZipEntry("assets/pairip/"))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("lib/arm64-v8a/libapp.so"))
            zos.write(byteArrayOf(0x7F, 0x45, 0x4C, 0x46))
            zos.closeEntry()
        }

        // Empty 0-byte file and directory are skipped
        val emptyFile = tempFolder.newFile("zero.apk")
        val directory = tempFolder.newFolder("dir_entry")
        val invalidFile = tempFolder.newFile("not_a_zip.apk").apply { writeText("not-a-zip") }

        // MAX_SCAN_ENTRIES = 8_192: a Pairip entry placed at index 8_193 (after 8_192 benign entries) is past the scan cap
        val cappedZip = tempFolder.newFile("beyond_cap.apk")
        ZipOutputStream(FileOutputStream(cappedZip)).use { zos ->
            for (i in 1..8_192) {
                zos.putNextEntry(ZipEntry("res/raw/f_$i.bin"))
                zos.closeEntry()
            }
            zos.putNextEntry(ZipEntry("lib/arm64-v8a/libpairipcore.so"))
            zos.write(byteArrayOf(1))
            zos.closeEntry()
        }

        assertTrue(PlayIntegrityProtectionDetector.hasPairipProtection(listOf(protectedApk)))
        assertTrue(PlayIntegrityProtectionDetector.hasPairipProtection(listOf(emptyFile, directory, cleanApk, protectedApk)))
        assertFalse(PlayIntegrityProtectionDetector.hasPairipProtection(listOf(cleanApk)))
        assertFalse(PlayIntegrityProtectionDetector.hasPairipProtection(listOf(emptyFile, directory, invalidFile)))
        assertFalse("Pairip entry after MAX_SCAN_ENTRIES (8192) must not be scanned", PlayIntegrityProtectionDetector.hasPairipProtection(listOf(cappedZip)))
        assertFalse(PlayIntegrityProtectionDetector.hasPairipProtection(emptyList()))
    }

    @Test
    fun isInstalledAppPairipProtected_validatesInputsScansBaseAndSplitsCachesByMetadataAndEvictsBeyond512Entries() {
        val scannedPaths = mutableListOf<List<String>>()
        val scanCalls = AtomicInteger(0)
        PlayIntegrityProtectionDetector.apkFilesScannerForTest = { files ->
            scanCalls.incrementAndGet()
            scannedPaths += files.map { it.path.replace('\\', '/') }
            files.any { it.name.contains("pairip") }
        }

        var currentPkgInfo: PackageInfo? = null
        var throwFromPm = false
        val pm = object : FakePackageManager() {
            override fun getPackageInfo(packageName: String, flags: Int): PackageInfo {
                if (throwFromPm) throw NameNotFoundException("Not found: $packageName")
                return currentPkgInfo ?: throw NameNotFoundException("Missing $packageName")
            }
        }
        val context = contextWithPackageManager(pm)

        // 1. Invalid package names, PM exception, and null applicationInfo fail open (false) without scanning
        assertFalse(PlayIntegrityProtectionDetector.isInstalledAppPairipProtected(context, "   "))
        assertFalse(PlayIntegrityProtectionDetector.isInstalledAppPairipProtected(context, "bad package!"))
        throwFromPm = true
        assertFalse(PlayIntegrityProtectionDetector.isInstalledAppPairipProtected(context, "com.example.missing"))
        throwFromPm = false
        currentPkgInfo = TestPackageInfo(longCode = 10L).apply { applicationInfo = null }
        assertFalse(PlayIntegrityProtectionDetector.isInstalledAppPairipProtected(context, "com.example.noappinfo"))
        assertEquals(0, scanCalls.get())

        // 2. Trimming + sourceDir + splitSourceDirs forwarding + cache hit on identical metadata
        fun buildPkgInfo(
            longCode: Long = 100L,
            updateTime: Long = 5_000L,
            sourceDir: String = "/data/app/com.example.bank/base.apk",
            splits: Array<String>? = arrayOf("/data/app/com.example.bank/split_pairip.apk")
        ): PackageInfo = TestPackageInfo(longCode = longCode).apply {
            lastUpdateTime = updateTime
            applicationInfo = ApplicationInfo().apply {
                this.sourceDir = sourceDir
                this.splitSourceDirs = splits
            }
        }

        currentPkgInfo = buildPkgInfo()
        assertTrue(PlayIntegrityProtectionDetector.isInstalledAppPairipProtected(context, "  com.example.bank  "))
        assertEquals(1, scanCalls.get())
        assertEquals(
            listOf("/data/app/com.example.bank/base.apk", "/data/app/com.example.bank/split_pairip.apk"),
            scannedPaths.single()
        )

        // Second call with identical key fields hits cache (scanCalls stays 1)
        assertTrue(PlayIntegrityProtectionDetector.isInstalledAppPairipProtected(context, "com.example.bank"))
        assertEquals(1, scanCalls.get())

        // 3. Invalidates cache on EACH field of InstalledPairipCacheKey:
        //    (a) longVersionCode change
        currentPkgInfo = buildPkgInfo(longCode = 101L)
        assertTrue(PlayIntegrityProtectionDetector.isInstalledAppPairipProtected(context, "com.example.bank"))
        assertEquals(2, scanCalls.get())

        //    (b) lastUpdateTime change
        currentPkgInfo = buildPkgInfo(longCode = 101L, updateTime = 6_000L)
        assertTrue(PlayIntegrityProtectionDetector.isInstalledAppPairipProtected(context, "com.example.bank"))
        assertEquals(3, scanCalls.get())

        //    (c) sourceDir change
        currentPkgInfo = buildPkgInfo(longCode = 101L, updateTime = 6_000L, sourceDir = "/data/app/com.example.bank-2/base.apk")
        assertTrue(PlayIntegrityProtectionDetector.isInstalledAppPairipProtected(context, "com.example.bank"))
        assertEquals(4, scanCalls.get())

        //    (d) splitSourceDirs change
        currentPkgInfo = buildPkgInfo(
            longCode = 101L,
            updateTime = 6_000L,
            sourceDir = "/data/app/com.example.bank-2/base.apk",
            splits = arrayOf("/data/app/com.example.bank-2/split_clean.apk")
        )
        assertFalse(PlayIntegrityProtectionDetector.isInstalledAppPairipProtected(context, "com.example.bank"))
        assertEquals(5, scanCalls.get())

        // 4. clearCacheForTest forces re-scan
        PlayIntegrityProtectionDetector.clearCacheForTest()
        assertEquals(0, PlayIntegrityProtectionDetector.cachedPairipEntryCountForTest())
        assertFalse(PlayIntegrityProtectionDetector.isInstalledAppPairipProtected(context, "com.example.bank"))
        assertEquals(6, scanCalls.get())

        // 5. LRU eviction beyond MAX_CACHE_ENTRIES (512)
        PlayIntegrityProtectionDetector.clearCacheForTest()
        scanCalls.set(0)
        for (i in 1..512) {
            currentPkgInfo = buildPkgInfo(longCode = i.toLong(), splits = null)
            PlayIntegrityProtectionDetector.isInstalledAppPairipProtected(context, "com.example.lru$i")
        }
        assertEquals(512, PlayIntegrityProtectionDetector.cachedPairipEntryCountForTest())
        assertEquals(512, scanCalls.get())

        // Touch entry 1 so it becomes MRU and entry 2 becomes eldest LRU
        currentPkgInfo = buildPkgInfo(longCode = 1L, splits = null)
        PlayIntegrityProtectionDetector.isInstalledAppPairipProtected(context, "com.example.lru1")
        assertEquals("Entry 1 must hit LRU cache", 512, scanCalls.get())

        // Insert 513th entry -> evicts entry 2 while retaining entry 1
        currentPkgInfo = buildPkgInfo(longCode = 513L, splits = null)
        PlayIntegrityProtectionDetector.isInstalledAppPairipProtected(context, "com.example.lru513")
        assertEquals(512, PlayIntegrityProtectionDetector.cachedPairipEntryCountForTest())
        assertEquals(513, scanCalls.get())

        // Entry 1 is still cached (no new scan), whereas entry 2 was evicted (triggers re-scan)
        currentPkgInfo = buildPkgInfo(longCode = 1L, splits = null)
        PlayIntegrityProtectionDetector.isInstalledAppPairipProtected(context, "com.example.lru1")
        assertEquals(513, scanCalls.get())

        currentPkgInfo = buildPkgInfo(longCode = 2L, splits = null)
        PlayIntegrityProtectionDetector.isInstalledAppPairipProtected(context, "com.example.lru2")
        assertEquals(514, scanCalls.get())
    }

    @Test
    fun isPlayStoreOriginApp_coversLegacyPre30Api30VsApi34UpdateOwnerAndPrefsFallback() {
        var legacyInstaller: String? = null
        val pm = object : FakePackageManager() {
            @Deprecated("Deprecated in Java")
            override fun getInstallerPackageName(packageName: String): String? {
                if (packageName == "com.example.throw") throw SecurityException("PM failure")
                return legacyInstaller
            }
        }
        val context = contextWithPackageManager(pm)
        val prefs = Prefs(InMemoryPrefsBackend())

        // Invalid package name rejected immediately
        assertFalse(PlayIntegrityProtectionDetector.isPlayStoreOriginApp(context, prefs, "not valid!", sdkInt = 34))

        // 1. Legacy API < 30 uses getInstallerPackageName
        legacyInstaller = "com.android.vending"
        assertTrue(PlayIntegrityProtectionDetector.isPlayStoreOriginApp(context, prefs, " com.example.play ", sdkInt = 29))
        legacyInstaller = "org.fdroid.fdroid"
        assertFalse(PlayIntegrityProtectionDetector.isPlayStoreOriginApp(context, prefs, "com.example.fdroid", sdkInt = 29))

        // 2. API 30..33 checks installing/initiating/originating, NOT updateOwnerPackageName
        val ownerOnlySnapshot = PlayIntegrityProtectionDetector.InstallSourceSnapshot(
            installingPackageName = "com.apkup",
            updateOwnerPackageName = "com.android.vending",
            initiatingPackageName = "com.apkup",
            originatingPackageName = null
        )
        assertFalse(
            "API 30 must not attribute updateOwnerPackageName before API 34",
            PlayIntegrityProtectionDetector.isPlayStoreOriginApp(
                context = context,
                prefs = prefs,
                packageName = "com.example.owner",
                sdkInt = 30,
                installSourceProvider = { ownerOnlySnapshot }
            )
        )
        assertTrue(
            "API 34 must attribute updateOwnerPackageName == com.android.vending",
            PlayIntegrityProtectionDetector.isPlayStoreOriginApp(
                context = context,
                prefs = prefs,
                packageName = "com.example.owner",
                sdkInt = 34,
                installSourceProvider = { ownerOnlySnapshot }
            )
        )

        // API 30 attributes initiatingPackageName / originatingPackageName
        assertTrue(
            PlayIntegrityProtectionDetector.isPlayStoreOriginApp(
                context = context,
                prefs = prefs,
                packageName = "com.example.init",
                sdkInt = 30,
                installSourceProvider = {
                    PlayIntegrityProtectionDetector.InstallSourceSnapshot(initiatingPackageName = "com.android.vending")
                }
            )
        )
        assertTrue(
            PlayIntegrityProtectionDetector.isPlayStoreOriginApp(
                context = context,
                prefs = prefs,
                packageName = "com.example.orig",
                sdkInt = 30,
                installSourceProvider = {
                    PlayIntegrityProtectionDetector.InstallSourceSnapshot(originatingPackageName = "com.android.vending")
                }
            )
        )

        // 3. Prefs fallback when live check is negative or throws
        prefs.recordOriginalInstallOriginIfAbsent("com.example.persisted1", InstallOrigin.PLAY_STORE)
        prefs.originalInstallOrigins.put(
            prefs.readOriginalInstallOriginsSafe() +
                mapOf(
                    "com.example.throw" to "com.android.vending",
                    "com.example.fdroidpersisted" to InstallOrigin.FDROID.name
                )
        )

        assertTrue(
            PlayIntegrityProtectionDetector.isPlayStoreOriginApp(
                context = context,
                prefs = prefs,
                packageName = "com.example.persisted1",
                sdkInt = 34,
                installSourceProvider = { null }
            )
        )
        assertTrue(
            PlayIntegrityProtectionDetector.isPlayStoreOriginApp(
                context = context,
                prefs = prefs,
                packageName = "com.example.throw",
                sdkInt = 29
            )
        )
        assertFalse(
            PlayIntegrityProtectionDetector.isPlayStoreOriginApp(
                context = context,
                prefs = prefs,
                packageName = "com.example.fdroidpersisted",
                sdkInt = 34,
                installSourceProvider = { null }
            )
        )
    }

    private class TestPackageInfo(private val longCode: Long) : PackageInfo() {
        override fun getLongVersionCode(): Long = longCode
    }

    private fun contextWithPackageManager(pm: PackageManager): Context = object : ContextWrapper(null) {
        override fun getPackageManager(): PackageManager = pm
    }

    @Suppress("DEPRECATION")
    private open class FakePackageManager : PackageManager() {
        override fun getPackageInfo(packageName: String, flags: Int): PackageInfo = throw UnsupportedOperationException()
        override fun getPackageInfo(versionedPackage: android.content.pm.VersionedPackage, flags: Int): PackageInfo = throw UnsupportedOperationException()
        override fun currentToCanonicalPackageNames(packageNames: Array<out String>) = emptyArray<String>()
        override fun canonicalToCurrentPackageNames(packageNames: Array<out String>) = emptyArray<String>()
        override fun getLaunchIntentForPackage(packageName: String): Intent? = null
        override fun getLeanbackLaunchIntentForPackage(packageName: String): Intent? = null
        override fun getPackageGids(packageName: String) = IntArray(0)
        override fun getPackageGids(packageName: String, flags: Int) = IntArray(0)
        override fun getPackageUid(packageName: String, flags: Int) = 0
        override fun getPermissionInfo(permName: String, flags: Int) = throw UnsupportedOperationException()
        override fun queryPermissionsByGroup(permissionGroup: String?, flags: Int) = emptyList<android.content.pm.PermissionInfo>()
        override fun getPermissionGroupInfo(groupName: String, flags: Int) = throw UnsupportedOperationException()
        override fun getAllPermissionGroups(flags: Int) = emptyList<android.content.pm.PermissionGroupInfo>()
        override fun getApplicationInfo(packageName: String, flags: Int): ApplicationInfo = throw UnsupportedOperationException()
        override fun getActivityInfo(component: ComponentName, flags: Int) = throw UnsupportedOperationException()
        override fun getReceiverInfo(component: ComponentName, flags: Int) = throw UnsupportedOperationException()
        override fun getServiceInfo(component: ComponentName, flags: Int) = throw UnsupportedOperationException()
        override fun getProviderInfo(component: ComponentName, flags: Int) = throw UnsupportedOperationException()
        override fun getInstalledPackages(flags: Int) = emptyList<PackageInfo>()
        override fun getPackagesHoldingPermissions(permissions: Array<out String>, flags: Int) = emptyList<PackageInfo>()
        override fun checkPermission(permName: String, packageName: String) = PERMISSION_DENIED
        override fun isPermissionRevokedByPolicy(permName: String, packageName: String) = false
        override fun addPermission(info: android.content.pm.PermissionInfo) = false
        override fun addPermissionAsync(info: android.content.pm.PermissionInfo) = false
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
        override fun getSharedLibraries(flags: Int) = emptyList<android.content.pm.SharedLibraryInfo>()
        override fun getChangedPackages(sequenceNumber: Int) = null
        override fun getSystemAvailableFeatures() = emptyArray<android.content.pm.FeatureInfo>()
        override fun hasSystemFeature(featureName: String) = false
        override fun hasSystemFeature(featureName: String, version: Int) = false
        override fun resolveActivity(intent: Intent, flags: Int) = null
        override fun queryIntentActivities(intent: Intent, flags: Int) = emptyList<android.content.pm.ResolveInfo>()
        override fun queryIntentActivityOptions(caller: ComponentName?, specifics: Array<out Intent>?, intent: Intent, flags: Int) = emptyList<android.content.pm.ResolveInfo>()
        override fun queryBroadcastReceivers(intent: Intent, flags: Int) = emptyList<android.content.pm.ResolveInfo>()
        override fun resolveService(intent: Intent, flags: Int) = null
        override fun queryIntentServices(intent: Intent, flags: Int) = emptyList<android.content.pm.ResolveInfo>()
        override fun queryIntentContentProviders(intent: Intent, flags: Int) = emptyList<android.content.pm.ResolveInfo>()
        override fun resolveContentProvider(authority: String, flags: Int) = null
        override fun queryContentProviders(processName: String?, uid: Int, flags: Int) = emptyList<android.content.pm.ProviderInfo>()
        override fun getInstrumentationInfo(className: ComponentName, flags: Int) = throw UnsupportedOperationException()
        override fun queryInstrumentation(targetPackage: String, flags: Int) = emptyList<android.content.pm.InstrumentationInfo>()
        override fun getDrawable(packageName: String, resid: Int, appInfo: ApplicationInfo?) = null
        override fun getActivityIcon(activityName: ComponentName) = throw UnsupportedOperationException()
        override fun getActivityIcon(intent: Intent) = throw UnsupportedOperationException()
        override fun getActivityBanner(activityName: ComponentName) = null
        override fun getActivityBanner(intent: Intent) = null
        override fun getDefaultActivityIcon(): Drawable = throw UnsupportedOperationException()
        override fun getApplicationIcon(info: ApplicationInfo) = throw UnsupportedOperationException()
        override fun getApplicationIcon(packageName: String) = throw UnsupportedOperationException()
        override fun getApplicationBanner(info: ApplicationInfo) = null
        override fun getApplicationBanner(packageName: String) = null
        override fun getActivityLogo(activityName: ComponentName) = null
        override fun getActivityLogo(intent: Intent) = null
        override fun getApplicationLogo(info: ApplicationInfo) = null
        override fun getApplicationLogo(packageName: String) = null
        override fun getUserBadgedIcon(drawable: Drawable, user: android.os.UserHandle) = drawable
        override fun getUserBadgedDrawableForDensity(drawable: Drawable, user: android.os.UserHandle, badgeLocation: android.graphics.Rect?, badgeDensity: Int) = drawable
        override fun getUserBadgedLabel(label: CharSequence, user: android.os.UserHandle) = label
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
        override fun getInstallerPackageName(packageName: String): String? = null
        @Deprecated("Deprecated in Java")
        override fun addPackageToPreferred(packageName: String) = Unit
        @Deprecated("Deprecated in Java")
        override fun removePackageFromPreferred(packageName: String) = Unit
        @Deprecated("Deprecated in Java")
        override fun getPreferredPackages(flags: Int) = emptyList<PackageInfo>()
        @Deprecated("Deprecated in Java")
        override fun addPreferredActivity(filter: IntentFilter, match: Int, set: Array<out ComponentName>?, activity: ComponentName) = Unit
        @Deprecated("Deprecated in Java")
        override fun clearPackagePreferredActivities(packageName: String) = Unit
        @Deprecated("Deprecated in Java")
        override fun getPreferredActivities(outFilters: MutableList<IntentFilter>, outActivities: MutableList<ComponentName>, packageName: String?) = 0
        override fun setApplicationEnabledSetting(packageName: String, newState: Int, flags: Int) = Unit
        override fun getApplicationEnabledSetting(packageName: String) = COMPONENT_ENABLED_STATE_DEFAULT
        override fun setComponentEnabledSetting(componentName: ComponentName, newState: Int, flags: Int) = Unit
        override fun getComponentEnabledSetting(componentName: ComponentName) = COMPONENT_ENABLED_STATE_DEFAULT
        override fun isSafeMode() = false
        override fun setApplicationCategoryHint(packageName: String, categoryHint: Int) = Unit
        override fun getPackageInstaller() = throw UnsupportedOperationException()
        override fun canRequestPackageInstalls() = false
    }
}
