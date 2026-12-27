package com.apkup

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import com.apkup.appfunctions.AgentAutomationPolicy
import com.apkup.appfunctions.AgentServiceComponentController
import com.apkup.appfunctions.ApkUpAgentException
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.prefs.PrefsBackend
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.IdentityHashMap

class AgentAutomationPolicyAndControllerTest {

    private val internedComponents = mutableMapOf<Pair<String, String>, ComponentName>()
    private val createdComponentArgs = mutableListOf<Pair<Context, String>>()
    private lateinit var originalComponentNameFactory: (Context, String) -> ComponentName

    @Before
    fun setUp() {
        internedComponents.clear()
        createdComponentArgs.clear()
        originalComponentNameFactory = AgentServiceComponentController.componentNameFactory
        AgentServiceComponentController.componentNameFactory = { ctx, className ->
            createdComponentArgs += ctx to className
            internedComponents.getOrPut(ctx.packageName to className) {
                ComponentName(ctx, className)
            }
        }
    }

    @After
    fun tearDown() {
        AgentServiceComponentController.componentNameFactory = originalComponentNameFactory
    }

    // ---- AgentServiceComponentController tests ----

    @Test
    fun `componentName and automationReceiverComponentName resolve expected classes using applicationContext`() {
        val pm = RecordingPackageManager()
        val appContext = createFakeAppContext(pm, pkg = "com.apkup.debug")
        val activityLikeContext = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = appContext
            override fun getPackageName(): String = "wrong.outer.package"
            override fun getPackageManager(): PackageManager = throw AssertionError("Should use applicationContext.packageManager")
        }

        val serviceComponent = AgentServiceComponentController.componentName(activityLikeContext)
        val receiverComponent = AgentServiceComponentController.automationReceiverComponentName(activityLikeContext)

        assertEquals(2, createdComponentArgs.size)
        assertSame(appContext, createdComponentArgs[0].first)
        assertEquals("com.apkup.debug", createdComponentArgs[0].first.packageName)
        assertEquals("com.apkup.appfunctions.ApkUpAppFunctionService", createdComponentArgs[0].second)

        assertSame(appContext, createdComponentArgs[1].first)
        assertEquals("com.apkup.debug", createdComponentArgs[1].first.packageName)
        assertEquals("com.apkup.automation.ApkUpAutomationReceiver", createdComponentArgs[1].second)

        assertSame(serviceComponent, AgentServiceComponentController.componentName(appContext))
        assertSame(receiverComponent, AgentServiceComponentController.automationReceiverComponentName(appContext))
    }

    @Test
    fun `isServiceEnabled and isAutomationReceiverEnabled reflect PackageManager enabled state`() {
        val pm = RecordingPackageManager()
        val context = createFakeAppContext(pm)
        val serviceComp = AgentServiceComponentController.componentName(context)
        val receiverComp = AgentServiceComponentController.automationReceiverComponentName(context)

        // Default state -> false
        assertFalse(AgentServiceComponentController.isServiceEnabled(context))
        assertFalse(AgentServiceComponentController.isAutomationReceiverEnabled(context))

        // Disabled state -> false
        pm.setStateDirectly(serviceComp, PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
        pm.setStateDirectly(receiverComp, PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
        assertFalse(AgentServiceComponentController.isServiceEnabled(context))
        assertFalse(AgentServiceComponentController.isAutomationReceiverEnabled(context))

        // Enabled state -> true independently
        pm.setStateDirectly(serviceComp, PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
        assertTrue(AgentServiceComponentController.isServiceEnabled(context))
        assertFalse(AgentServiceComponentController.isAutomationReceiverEnabled(context))

        pm.setStateDirectly(receiverComp, PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
        assertTrue(AgentServiceComponentController.isAutomationReceiverEnabled(context))
    }

    @Test
    fun `syncServiceEnabled toggles between ENABLED and DISABLED with DONT_KILL_APP and is idempotent`() {
        val pm = RecordingPackageManager()
        val context = createFakeAppContext(pm)
        val serviceComp = AgentServiceComponentController.componentName(context)

        // DEFAULT -> ENABLED (1st call writes)
        AgentServiceComponentController.syncServiceEnabled(context, enabled = true)
        assertTrue(AgentServiceComponentController.isServiceEnabled(context))
        assertEquals(1, pm.setCalls.size)
        assertSame(serviceComp, pm.setCalls[0].component)
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, pm.setCalls[0].newState)
        assertEquals(PackageManager.DONT_KILL_APP, pm.setCalls[0].flags)

        // Already ENABLED -> idempotent no-op
        AgentServiceComponentController.syncServiceEnabled(context, enabled = true)
        assertEquals(1, pm.setCalls.size)

        // ENABLED -> DISABLED (2nd write)
        AgentServiceComponentController.syncServiceEnabled(context, enabled = false)
        assertFalse(AgentServiceComponentController.isServiceEnabled(context))
        assertEquals(2, pm.setCalls.size)
        assertSame(serviceComp, pm.setCalls[1].component)
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, pm.setCalls[1].newState)
        assertEquals(PackageManager.DONT_KILL_APP, pm.setCalls[1].flags)

        // Already DISABLED -> idempotent no-op
        AgentServiceComponentController.syncServiceEnabled(context, enabled = false)
        assertEquals(2, pm.setCalls.size)
        assertFalse(AgentServiceComponentController.isAutomationReceiverEnabled(context))
    }

    @Test
    fun `syncAutomationReceiverEnabled toggles between ENABLED and DISABLED with DONT_KILL_APP and is idempotent`() {
        val pm = RecordingPackageManager()
        val context = createFakeAppContext(pm)
        val receiverComp = AgentServiceComponentController.automationReceiverComponentName(context)

        // DEFAULT -> DISABLED writes once (DEFAULT != DISABLED)
        AgentServiceComponentController.syncAutomationReceiverEnabled(context, enabled = false)
        assertFalse(AgentServiceComponentController.isAutomationReceiverEnabled(context))
        assertEquals(1, pm.setCalls.size)
        assertSame(receiverComp, pm.setCalls[0].component)
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, pm.setCalls[0].newState)
        assertEquals(PackageManager.DONT_KILL_APP, pm.setCalls[0].flags)

        // Already DISABLED -> idempotent no-op
        AgentServiceComponentController.syncAutomationReceiverEnabled(context, enabled = false)
        assertEquals(1, pm.setCalls.size)

        // DISABLED -> ENABLED
        AgentServiceComponentController.syncAutomationReceiverEnabled(context, enabled = true)
        assertTrue(AgentServiceComponentController.isAutomationReceiverEnabled(context))
        assertEquals(2, pm.setCalls.size)
        assertSame(receiverComp, pm.setCalls[1].component)
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, pm.setCalls[1].newState)
        assertEquals(PackageManager.DONT_KILL_APP, pm.setCalls[1].flags)

        // Already ENABLED -> idempotent no-op
        AgentServiceComponentController.syncAutomationReceiverEnabled(context, enabled = true)
        assertEquals(2, pm.setCalls.size)
        assertFalse(AgentServiceComponentController.isServiceEnabled(context))
    }

    // ---- AgentAutomationPolicy tests ----

    @Test
    fun `policy defaults to fail closed across all boolean queries`() {
        val policy = AgentAutomationPolicy(Prefs(InMemoryPrefsBackend()))

        assertFalse(policy.isMasterEnabled())
        assertFalse(policy.isBroadcastAutomationEnabled())
        assertFalse(policy.isReadCheckAllowed())
        assertFalse(policy.isBroadcastReadCheckAllowed())
        assertFalse(policy.isInteractiveAskAllowed())
        assertFalse(policy.isInstallOnCommandAllowed())
        assertFalse(policy.isBroadcastInstallOnCommandAllowed())
        assertFalse(policy.isSilentInstallerConfigured())
    }

    @Test
    fun `AI assistant master switch and broadcast automation switch are independent`() {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            agentAutomationMasterEnabled.put(false)
            broadcastAutomationEnabled.put(true)
            agentAutomationReadCheckEnabled.put(true)
            agentAutomationInteractiveAskEnabled.put(true)
            agentAutomationInstallOnCommandEnabled.put(true)
        }
        val policy = AgentAutomationPolicy(prefs)

        // AI assistant (AppFunctions) stays fail-closed when master is off
        assertFalse(policy.isMasterEnabled())
        assertFalse(policy.isReadCheckAllowed())
        assertFalse(policy.isInteractiveAskAllowed())
        assertFalse(policy.isInstallOnCommandAllowed())

        // Broadcast automation works independently when enabled with matching capabilities
        assertTrue(policy.isBroadcastAutomationEnabled())
        assertTrue(policy.isBroadcastReadCheckAllowed())
        assertTrue(policy.isBroadcastInstallOnCommandAllowed())
    }

    @Test
    fun `broadcast policy checks require broadcast switch plus matching capability flag`() {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            agentAutomationMasterEnabled.put(true)
            broadcastAutomationEnabled.put(false)
            agentAutomationReadCheckEnabled.put(true)
            agentAutomationInstallOnCommandEnabled.put(true)
        }
        val policy = AgentAutomationPolicy(prefs)

        // Direct AppFunction capabilities allowed, broadcast capabilities blocked
        assertTrue(policy.isReadCheckAllowed())
        assertTrue(policy.isInstallOnCommandAllowed())
        assertFalse(policy.isBroadcastAutomationEnabled())
        assertFalse(policy.isBroadcastReadCheckAllowed())
        assertFalse(policy.isBroadcastInstallOnCommandAllowed())

        // Enabling broadcast switch enables broadcast capabilities only when sub-flags are enabled
        prefs.broadcastAutomationEnabled.put(true)
        prefs.agentAutomationReadCheckEnabled.put(false)
        prefs.agentAutomationInstallOnCommandEnabled.put(false)
        assertTrue(policy.isBroadcastAutomationEnabled())
        assertFalse(policy.isBroadcastReadCheckAllowed())
        assertFalse(policy.isBroadcastInstallOnCommandAllowed())

        prefs.agentAutomationReadCheckEnabled.put(true)
        assertTrue(policy.isBroadcastReadCheckAllowed())
        assertFalse(policy.isBroadcastInstallOnCommandAllowed())

        prefs.agentAutomationInstallOnCommandEnabled.put(true)
        assertTrue(policy.isBroadcastInstallOnCommandAllowed())
    }

    @Test
    fun `isSilentInstallerConfigured reflects Shizuku or Root installer preference`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val policy = AgentAutomationPolicy(prefs)

        assertFalse(policy.isSilentInstallerConfigured())

        prefs.useShizukuInstaller.put(true)
        assertTrue(policy.isSilentInstallerConfigured())

        prefs.useShizukuInstaller.put(false)
        prefs.useRootInstaller.put(true)
        assertTrue(policy.isSilentInstallerConfigured())
    }

    @Test
    fun `require guards throw precise Denied messages for master off vs capability off and pass when enabled`() {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            agentAutomationMasterEnabled.put(false)
            agentAutomationReadCheckEnabled.put(true)
            agentAutomationInteractiveAskEnabled.put(true)
            agentAutomationInstallOnCommandEnabled.put(true)
        }
        val policy = AgentAutomationPolicy(prefs)

        // Master off dominates even when all sub-flags are true
        assertDeniedWithMessage("External agent integration is disabled in ApkUp settings.") {
            policy.requireReadCheck()
        }
        assertDeniedWithMessage("External agent integration is disabled in ApkUp settings.") {
            policy.requireInteractiveAsk()
        }
        assertDeniedWithMessage("External agent integration is disabled in ApkUp settings.") {
            policy.requireInstallOnCommand()
        }

        // Master on, sub-flags off -> specific capability denial messages
        prefs.agentAutomationMasterEnabled.put(true)
        prefs.agentAutomationReadCheckEnabled.put(false)
        prefs.agentAutomationInteractiveAskEnabled.put(false)
        prefs.agentAutomationInstallOnCommandEnabled.put(false)

        assertDeniedWithMessage("Read and update-check access for external agents is disabled in ApkUp settings.") {
            policy.requireReadCheck()
        }
        assertDeniedWithMessage("Interactive screen and confirmation actions for external agents are disabled in ApkUp settings.") {
            policy.requireInteractiveAsk()
        }
        assertDeniedWithMessage("Command-triggered update installation for external agents is disabled in ApkUp settings.") {
            policy.requireInstallOnCommand()
        }

        // Master on and each capability on -> all succeed
        prefs.agentAutomationReadCheckEnabled.put(true)
        prefs.agentAutomationInteractiveAskEnabled.put(true)
        prefs.agentAutomationInstallOnCommandEnabled.put(true)

        policy.requireReadCheck()
        policy.requireInteractiveAsk()
        policy.requireInstallOnCommand()
    }

    @Test
    fun `policy fails closed when PrefsBackend throws`() {
        val throwingBackend = ThrowingPrefsBackend()
        val policy = AgentAutomationPolicy(Prefs(throwingBackend))

        assertFalse(policy.isMasterEnabled())
        assertFalse(policy.isBroadcastAutomationEnabled())
        assertFalse(policy.isReadCheckAllowed())
        assertFalse(policy.isBroadcastReadCheckAllowed())
        assertFalse(policy.isInteractiveAskAllowed())
        assertFalse(policy.isInstallOnCommandAllowed())
        assertFalse(policy.isBroadcastInstallOnCommandAllowed())
        assertFalse(policy.isSilentInstallerConfigured())

        assertDeniedWithMessage("External agent integration is disabled in ApkUp settings.") {
            policy.requireReadCheck()
        }
        assertDeniedWithMessage("External agent integration is disabled in ApkUp settings.") {
            policy.requireInteractiveAsk()
        }
        assertDeniedWithMessage("External agent integration is disabled in ApkUp settings.") {
            policy.requireInstallOnCommand()
        }
    }

    @Test
    fun `require guards fail closed with capability message when master is true but sub-flag read throws`() {
        val partialThrowingBackend = ThrowingPrefsBackend(allowMasterTrue = true)
        val policy = AgentAutomationPolicy(Prefs(partialThrowingBackend))

        assertTrue(policy.isMasterEnabled())
        assertFalse(policy.isBroadcastAutomationEnabled())
        assertFalse(policy.isReadCheckAllowed())
        assertFalse(policy.isBroadcastReadCheckAllowed())
        assertFalse(policy.isInteractiveAskAllowed())
        assertFalse(policy.isInstallOnCommandAllowed())
        assertFalse(policy.isBroadcastInstallOnCommandAllowed())

        assertDeniedWithMessage("Read and update-check access for external agents is disabled in ApkUp settings.") {
            policy.requireReadCheck()
        }
        assertDeniedWithMessage("Interactive screen and confirmation actions for external agents are disabled in ApkUp settings.") {
            policy.requireInteractiveAsk()
        }
        assertDeniedWithMessage("Command-triggered update installation for external agents is disabled in ApkUp settings.") {
            policy.requireInstallOnCommand()
        }
    }

    // ---- Test Helpers ----

    private fun assertDeniedWithMessage(expectedMessage: String, block: () -> Unit) {
        try {
            block()
            fail("Expected ApkUpAgentException.Denied with message '$expectedMessage'")
        } catch (e: ApkUpAgentException.Denied) {
            assertEquals(expectedMessage, e.message)
        }
    }

    private fun createFakeAppContext(
        pm: PackageManager,
        pkg: String = "com.apkup"
    ): Context = object : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getPackageName(): String = pkg
        override fun getPackageManager(): PackageManager = pm
    }

    private class ThrowingPrefsBackend(
        private val allowMasterTrue: Boolean = false
    ) : PrefsBackend {
        override fun getString(key: String, defValue: String?): String? =
            throw IllegalStateException("Keystore unavailable")

        override fun putString(key: String, value: String?) =
            throw IllegalStateException("Keystore unavailable")

        override fun getBoolean(key: String, defValue: Boolean): Boolean {
            if (allowMasterTrue && key == "agentAutomationMasterEnabled") return true
            throw IllegalStateException("Keystore unavailable")
        }

        override fun putBoolean(key: String, value: Boolean) =
            throw IllegalStateException("Keystore unavailable")

        override fun getInt(key: String, defValue: Int): Int =
            throw IllegalStateException("Keystore unavailable")

        override fun putInt(key: String, value: Int) =
            throw IllegalStateException("Keystore unavailable")

        override fun getLong(key: String, defValue: Long): Long =
            throw IllegalStateException("Keystore unavailable")

        override fun putLong(key: String, value: Long) =
            throw IllegalStateException("Keystore unavailable")

        override fun contains(key: String): Boolean =
            throw IllegalStateException("Keystore unavailable")

        override fun remove(key: String) =
            throw IllegalStateException("Keystore unavailable")

        override fun clear() =
            throw IllegalStateException("Keystore unavailable")
    }

    private data class SetComponentCall(
        val component: ComponentName,
        val newState: Int,
        val flags: Int
    )

    @Suppress("DEPRECATION")
    private class RecordingPackageManager : PackageManager() {
        private val states = IdentityHashMap<ComponentName, Int>()
        val setCalls = mutableListOf<SetComponentCall>()

        fun setStateDirectly(componentName: ComponentName, state: Int) {
            states[componentName] = state
        }

        override fun getComponentEnabledSetting(componentName: ComponentName): Int =
            states[componentName] ?: COMPONENT_ENABLED_STATE_DEFAULT

        override fun setComponentEnabledSetting(componentName: ComponentName, newState: Int, flags: Int) {
            setCalls += SetComponentCall(componentName, newState, flags)
            states[componentName] = newState
        }

        // Minimal stubs for abstract methods on PackageManager
        override fun getPackageInfo(packageName: String, flags: Int) = throw UnsupportedOperationException()
        override fun getPackageInfo(versionedPackage: android.content.pm.VersionedPackage, flags: Int) = throw UnsupportedOperationException()
        override fun currentToCanonicalPackageNames(packageNames: Array<out String>) = emptyArray<String>()
        override fun canonicalToCurrentPackageNames(packageNames: Array<out String>) = emptyArray<String>()
        override fun getLaunchIntentForPackage(packageName: String) = null
        override fun getLeanbackLaunchIntentForPackage(packageName: String) = null
        override fun getPackageGids(packageName: String) = IntArray(0)
        override fun getPackageGids(packageName: String, flags: Int) = IntArray(0)
        override fun getPackageUid(packageName: String, flags: Int) = 0
        override fun getPermissionInfo(permName: String, flags: Int) = throw UnsupportedOperationException()
        override fun queryPermissionsByGroup(permissionGroup: String?, flags: Int) = emptyList<android.content.pm.PermissionInfo>()
        override fun getPermissionGroupInfo(groupName: String, flags: Int) = throw UnsupportedOperationException()
        override fun getAllPermissionGroups(flags: Int) = emptyList<android.content.pm.PermissionGroupInfo>()
        override fun getApplicationInfo(packageName: String, flags: Int) = throw UnsupportedOperationException()
        override fun getActivityInfo(component: ComponentName, flags: Int) = throw UnsupportedOperationException()
        override fun getReceiverInfo(component: ComponentName, flags: Int) = throw UnsupportedOperationException()
        override fun getServiceInfo(component: ComponentName, flags: Int) = throw UnsupportedOperationException()
        override fun getProviderInfo(component: ComponentName, flags: Int) = throw UnsupportedOperationException()
        override fun getInstalledPackages(flags: Int) = emptyList<android.content.pm.PackageInfo>()
        override fun getPackagesHoldingPermissions(permissions: Array<out String>, flags: Int) = emptyList<android.content.pm.PackageInfo>()
        override fun checkPermission(permName: String, packageName: String) = PERMISSION_DENIED
        override fun isPermissionRevokedByPolicy(permName: String, packageName: String) = false
        override fun addPermission(info: android.content.pm.PermissionInfo) = false
        override fun addPermissionAsync(info: android.content.pm.PermissionInfo) = false
        override fun removePermission(permName: String) = Unit
        override fun checkSignatures(packageName1: String, packageName2: String) = SIGNATURE_NO_MATCH
        override fun checkSignatures(uid1: Int, uid2: Int) = SIGNATURE_NO_MATCH
        override fun getPackagesForUid(uid: Int) = null
        override fun getNameForUid(uid: Int) = null
        override fun getInstalledApplications(flags: Int) = emptyList<android.content.pm.ApplicationInfo>()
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
        override fun getDrawable(packageName: String, resid: Int, appInfo: android.content.pm.ApplicationInfo?) = null
        override fun getActivityIcon(activityName: ComponentName) = throw UnsupportedOperationException()
        override fun getActivityIcon(intent: Intent) = throw UnsupportedOperationException()
        override fun getActivityBanner(activityName: ComponentName) = null
        override fun getActivityBanner(intent: Intent) = null
        override fun getDefaultActivityIcon(): Drawable = throw UnsupportedOperationException()
        override fun getApplicationIcon(info: android.content.pm.ApplicationInfo) = throw UnsupportedOperationException()
        override fun getApplicationIcon(packageName: String) = throw UnsupportedOperationException()
        override fun getApplicationBanner(info: android.content.pm.ApplicationInfo) = null
        override fun getApplicationBanner(packageName: String) = null
        override fun getActivityLogo(activityName: ComponentName) = null
        override fun getActivityLogo(intent: Intent) = null
        override fun getApplicationLogo(info: android.content.pm.ApplicationInfo) = null
        override fun getApplicationLogo(packageName: String) = null
        override fun getUserBadgedIcon(drawable: Drawable, user: android.os.UserHandle) = drawable
        override fun getUserBadgedDrawableForDensity(drawable: Drawable, user: android.os.UserHandle, badgeLocation: android.graphics.Rect?, badgeDensity: Int) = drawable
        override fun getUserBadgedLabel(label: CharSequence, user: android.os.UserHandle) = label
        override fun getText(packageName: String, resid: Int, appInfo: android.content.pm.ApplicationInfo?) = null
        override fun getXml(packageName: String, resid: Int, appInfo: android.content.pm.ApplicationInfo?) = null
        override fun getApplicationLabel(info: android.content.pm.ApplicationInfo) = ""
        override fun getResourcesForActivity(activityName: ComponentName) = throw UnsupportedOperationException()
        override fun getResourcesForApplication(app: android.content.pm.ApplicationInfo) = throw UnsupportedOperationException()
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
        override fun getPreferredPackages(flags: Int) = emptyList<android.content.pm.PackageInfo>()
        @Deprecated("Deprecated in Java")
        override fun addPreferredActivity(filter: android.content.IntentFilter, match: Int, set: Array<out ComponentName>?, activity: ComponentName) = Unit
        @Deprecated("Deprecated in Java")
        override fun clearPackagePreferredActivities(packageName: String) = Unit
        @Deprecated("Deprecated in Java")
        override fun getPreferredActivities(outFilters: MutableList<android.content.IntentFilter>, outActivities: MutableList<ComponentName>, packageName: String?) = 0
        override fun setApplicationEnabledSetting(packageName: String, newState: Int, flags: Int) = Unit
        override fun getApplicationEnabledSetting(packageName: String) = COMPONENT_ENABLED_STATE_DEFAULT
        override fun isSafeMode() = false
        override fun setApplicationCategoryHint(packageName: String, categoryHint: Int) = Unit
        override fun getPackageInstaller() = throw UnsupportedOperationException()
        override fun canRequestPackageInstalls() = false
    }
}
