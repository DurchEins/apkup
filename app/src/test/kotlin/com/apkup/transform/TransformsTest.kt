package com.apkup.transform

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.FeatureInfo
import android.content.pm.InstallSourceInfo
import android.content.pm.InstrumentationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.PermissionGroupInfo
import android.content.pm.PermissionInfo
import android.content.pm.ProviderInfo
import android.content.pm.ResolveInfo
import android.content.pm.SharedLibraryInfo
import android.content.pm.VersionedPackage
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.UserHandle
import com.apkup.data.ui.InstallPackageSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TransformsTest {

    @Suppress("DEPRECATION")
    private open class StubPackageManager(
        private val legacyInstallerProvider: (String) -> String? = { null },
        private val installSourceInfoProvider: (String) -> InstallSourceInfo = {
            throw PackageManager.NameNotFoundException("Not found")
        },
        private val appInfoProvider: (String) -> ApplicationInfo = {
            throw PackageManager.NameNotFoundException("Not found")
        },
        private val labelProvider: (ApplicationInfo) -> CharSequence = { "" }
    ) : PackageManager() {
        var legacyCalls: Int = 0
            private set
        var installSourceInfoCalls: Int = 0
            private set

        @Deprecated("Deprecated in Java")
        override fun getInstallerPackageName(packageName: String): String? {
            legacyCalls++
            return legacyInstallerProvider(packageName)
        }

        override fun getInstallSourceInfo(packageName: String): InstallSourceInfo {
            installSourceInfoCalls++
            return installSourceInfoProvider(packageName)
        }

        override fun getApplicationInfo(packageName: String, flags: Int): ApplicationInfo =
            appInfoProvider(packageName)

        override fun getApplicationInfo(packageName: String, flags: ApplicationInfoFlags): ApplicationInfo =
            appInfoProvider(packageName)

        override fun getApplicationLabel(info: ApplicationInfo): CharSequence = labelProvider(info)

        // Minimal stubs for abstract methods on PackageManager
        override fun getPackageInfo(packageName: String, flags: Int) = throw UnsupportedOperationException()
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
        override fun queryIntentActivityOptions(caller: ComponentName?, specifics: Array<out Intent>?, intent: Intent, flags: Int) = emptyList<ResolveInfo>()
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
        override fun getUserBadgedDrawableForDensity(drawable: Drawable, user: UserHandle, badgeLocation: Rect?, badgeDensity: Int) = drawable
        override fun getUserBadgedLabel(label: CharSequence, user: UserHandle) = label
        override fun getText(packageName: String, resid: Int, appInfo: ApplicationInfo?) = null
        override fun getXml(packageName: String, resid: Int, appInfo: ApplicationInfo?) = null
        override fun getResourcesForActivity(activityName: ComponentName) = throw UnsupportedOperationException()
        override fun getResourcesForApplication(app: ApplicationInfo) = throw UnsupportedOperationException()
        override fun getResourcesForApplication(packageName: String) = throw UnsupportedOperationException()
        override fun verifyPendingInstall(id: Int, verificationCode: Int) = Unit
        override fun extendVerificationTimeout(id: Int, verificationCodeAtTimeout: Int, millisecondsToDelay: Long) = Unit
        override fun setInstallerPackageName(targetPackage: String, installerPackageName: String?) = Unit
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
        override fun setComponentEnabledSetting(componentName: ComponentName, newState: Int, flags: Int) = Unit
        override fun getComponentEnabledSetting(componentName: ComponentName) = COMPONENT_ENABLED_STATE_DEFAULT
        override fun setApplicationEnabledSetting(packageName: String, newState: Int, flags: Int) = Unit
        override fun getApplicationEnabledSetting(packageName: String) = COMPONENT_ENABLED_STATE_DEFAULT
        override fun isSafeMode() = false
        override fun setApplicationCategoryHint(packageName: String, categoryHint: Int) = Unit
        override fun getPackageInstaller() = throw UnsupportedOperationException()
        override fun canRequestPackageInstalls() = false
    }

    private fun stubContext(pm: PackageManager): Context = object : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getPackageManager(): PackageManager = pm
    }

    @Test
    fun `mapPlatformPackageSource returns UNSPECIFIED below API 33 and maps all constants on API 33+`() {
        val api32 = Build.VERSION_CODES.S_V2
        assertEquals(InstallPackageSource.UNSPECIFIED, mapPlatformPackageSource(PackageInstaller.PACKAGE_SOURCE_STORE, sdkInt = api32))
        assertEquals(InstallPackageSource.UNSPECIFIED, mapPlatformPackageSource(PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE, sdkInt = api32))
        assertEquals(InstallPackageSource.UNSPECIFIED, mapPlatformPackageSource(PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE, sdkInt = api32))
        assertEquals(InstallPackageSource.UNSPECIFIED, mapPlatformPackageSource(PackageInstaller.PACKAGE_SOURCE_OTHER, sdkInt = api32))
        assertEquals(InstallPackageSource.UNSPECIFIED, mapPlatformPackageSource(PackageInstaller.PACKAGE_SOURCE_UNSPECIFIED, sdkInt = api32))

        val api33 = Build.VERSION_CODES.TIRAMISU
        assertEquals(InstallPackageSource.STORE, mapPlatformPackageSource(PackageInstaller.PACKAGE_SOURCE_STORE, sdkInt = api33))
        assertEquals(InstallPackageSource.LOCAL_FILE, mapPlatformPackageSource(PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE, sdkInt = api33))
        assertEquals(InstallPackageSource.DOWNLOADED_FILE, mapPlatformPackageSource(PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE, sdkInt = api33))
        assertEquals(InstallPackageSource.OTHER, mapPlatformPackageSource(PackageInstaller.PACKAGE_SOURCE_OTHER, sdkInt = api33))
        assertEquals(InstallPackageSource.UNSPECIFIED, mapPlatformPackageSource(PackageInstaller.PACKAGE_SOURCE_UNSPECIFIED, sdkInt = api33))
        assertEquals(InstallPackageSource.UNSPECIFIED, mapPlatformPackageSource(999, sdkInt = api33))
        assertEquals(InstallPackageSource.UNSPECIFIED, mapPlatformPackageSource(-1, sdkInt = api33))
    }

    @Test
    fun `InstallSourcePackages resolvePreferredInstallerPackageName follows 4-stage fallback priority`() {
        val allPresent = InstallSourcePackages(
            installingPackageName = "com.installer",
            updateOwnerPackageName = "com.owner",
            initiatingPackageName = "com.initiator",
            originatingPackageName = "com.originator"
        )
        assertEquals("com.installer", allPresent.resolvePreferredInstallerPackageName())

        val fallbackToOwner = allPresent.copy(installingPackageName = "  ")
        assertEquals("com.owner", fallbackToOwner.resolvePreferredInstallerPackageName())

        val fallbackToInitiator = fallbackToOwner.copy(updateOwnerPackageName = "")
        assertEquals("com.initiator", fallbackToInitiator.resolvePreferredInstallerPackageName())

        val fallbackToOriginator = fallbackToInitiator.copy(initiatingPackageName = "")
        assertEquals("com.originator", fallbackToOriginator.resolvePreferredInstallerPackageName())

        val allBlank = InstallSourcePackages(
            installingPackageName = "",
            updateOwnerPackageName = " ",
            initiatingPackageName = "",
            originatingPackageName = ""
        )
        assertEquals("", allBlank.resolvePreferredInstallerPackageName())
    }

    @Test
    fun `resolveInstallSourcePackages and resolveInstallerPackageName handle API levels and exception fallbacks`() {
        val pm = StubPackageManager(
            legacyInstallerProvider = { pkg ->
                when (pkg) {
                    "com.example.play" -> "com.android.vending"
                    "com.example.boom" -> throw SecurityException("Denied")
                    else -> null
                }
            },
            installSourceInfoProvider = { pkg ->
                if (pkg == "com.example.boom") {
                    throw PackageManager.NameNotFoundException(pkg)
                }
                throw IllegalStateException("Simulated API 30+ PM failure")
            }
        )
        val context = stubContext(pm)

        // API 29 uses legacy getInstallerPackageName
        val legacyResult = context.resolveInstallSourcePackages("com.example.play", sdkInt = Build.VERSION_CODES.Q)
        assertEquals("com.android.vending", legacyResult.installingPackageName)
        assertEquals(InstallPackageSource.UNSPECIFIED, legacyResult.packageSource)
        assertEquals("com.android.vending", context.resolveInstallerPackageName("com.example.play", sdkInt = Build.VERSION_CODES.Q))
        assertEquals(2, pm.legacyCalls)
        assertEquals(0, pm.installSourceInfoCalls)

        // Legacy null returns empty InstallSourcePackages
        assertEquals(
            InstallSourcePackages(),
            context.resolveInstallSourcePackages("com.example.unknown", sdkInt = Build.VERSION_CODES.Q)
        )

        // Legacy exception falls back to empty InstallSourcePackages
        assertEquals(
            InstallSourcePackages(),
            context.resolveInstallSourcePackages("com.example.boom", sdkInt = Build.VERSION_CODES.Q)
        )
        assertEquals("", context.resolveInstallerPackageName("com.example.boom", sdkInt = Build.VERSION_CODES.Q))

        // API 30+ routes to getInstallSourceInfo and falls back cleanly on exceptions
        val api30Fallback = context.resolveInstallSourcePackages("com.example.boom", sdkInt = Build.VERSION_CODES.R)
        assertEquals(InstallSourcePackages(), api30Fallback)
        val api34Fallback = context.resolveInstallSourcePackages("com.example.play", sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        assertEquals(InstallSourcePackages(), api34Fallback)
        assertEquals(2, pm.installSourceInfoCalls)
    }

    @Test
    fun `toAppInstalled detects system apps via all system paths and ApplicationInfo flags`() {
        val pm = StubPackageManager(
            legacyInstallerProvider = { "org.fdroid.fdroid" },
            labelProvider = { "Test App" }
        )
        val context = stubContext(pm)

        fun buildPkgInfo(
            packageName: String,
            sourceDir: String,
            flags: Int = 0,
            enabled: Boolean = true
        ): PackageInfo {
            val appInfo = object : ApplicationInfo() {
                override fun loadLabel(pm: PackageManager): CharSequence = "App $packageName"
            }.apply {
                this.flags = flags
                this.sourceDir = sourceDir
                this.enabled = enabled
            }
            return object : PackageInfo() {
                override fun getLongVersionCode(): Long = 42L
            }.apply {
                this.packageName = packageName
                this.versionName = "4.2.0"
                this.lastUpdateTime = 1_700_000_000_000L
                this.applicationInfo = appInfo
            }
        }

        // All 5 system partition prefixes -> isSystemApp = true
        val systemPaths = listOf(
            "/system/priv-app/Foo/Foo.apk",
            "/system_ext/app/Bar/Bar.apk",
            "/vendor/app/Baz/Baz.apk",
            "/product/app/Qux/Qux.apk",
            "/apex/com.android.art/app/Art.apk"
        )
        for (path in systemPaths) {
            val installed = buildPkgInfo("com.sys.path", sourceDir = path, flags = 0)
                .toAppInstalled(context, ignored = emptyList())
            assertTrue("Expected isSystemApp=true for path $path", installed.isSystemApp)
        }

        // FLAG_SYSTEM and FLAG_UPDATED_SYSTEM_APP -> isSystemApp = true even under /data/app/
        val flagSystem = buildPkgInfo(
            "com.sys.flag",
            sourceDir = "/data/app/com.sys.flag/base.apk",
            flags = ApplicationInfo.FLAG_SYSTEM
        ).toAppInstalled(context, ignored = emptyList())
        assertTrue(flagSystem.isSystemApp)

        val flagUpdatedSystem = buildPkgInfo(
            "com.sys.updated",
            sourceDir = "/data/app/com.sys.updated/base.apk",
            flags = ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
        ).toAppInstalled(context, ignored = emptyList())
        assertTrue(flagUpdatedSystem.isSystemApp)

        // Regular user app: /data/app/ and flags = 0 -> isSystemApp = false; verifies other mapped fields
        val userApp = buildPkgInfo(
            "com.example.user",
            sourceDir = "/data/app/com.example.user/base.apk",
            flags = 0,
            enabled = false
        ).toAppInstalled(
            context = context,
            ignored = listOf("com.example.user"),
            persistedOriginalOrigin = "FDROID"
        )
        assertFalse(userApp.isSystemApp)
        assertEquals("App com.example.user", userApp.name)
        assertEquals("com.example.user", userApp.packageName)
        assertEquals("4.2.0", userApp.version)
        assertEquals(42L, userApp.versionCode)
        assertTrue(userApp.ignored)
        assertFalse(userApp.enabled)
        assertEquals(1_700_000_000_000L, userApp.lastUpdateTime)
        assertEquals("FDROID", userApp.persistedOriginalOrigin)
    }
}
