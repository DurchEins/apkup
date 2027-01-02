package com.apkup

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.drawable.Drawable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.apkup.appfunctions.AgentServiceComponentController
import com.apkup.data.snack.TextSnack
import com.apkup.data.ui.AutomationPreset
import com.apkup.data.ui.BackgroundCheckInterval
import com.apkup.data.ui.FULL_AUTO_WINDOW_END_MINUTES
import com.apkup.data.ui.FULL_AUTO_WINDOW_START_MINUTES
import com.apkup.data.ui.SourcePriorityKeys
import com.apkup.data.ui.UpdateWindowMode
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.testutil.SyncGate
import com.apkup.util.InstallLog
import com.apkup.util.InstallPart
import com.apkup.util.RootCommandOutput
import com.apkup.util.RootInstaller
import com.apkup.util.RootShellExecutor
import com.apkup.util.SessionInstaller
import com.apkup.util.ShizukuBridge
import com.apkup.util.SnackBar
import com.apkup.util.Stringer
import com.apkup.viewmodel.SettingsImportPreview
import com.apkup.viewmodel.SettingsViewModel
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    private val viewModelsToClear = mutableListOf<ViewModel>()
    private val installersToClose = mutableListOf<SessionInstaller>()
    private lateinit var originalComponentNameFactory: (Context, String) -> ComponentName

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        originalComponentNameFactory = AgentServiceComponentController.componentNameFactory
    }

    @After
    fun tearDown() {
        AgentServiceComponentController.componentNameFactory = originalComponentNameFactory
        viewModelsToClear.forEach { it.viewModelScope.cancel() }
        viewModelsToClear.clear()
        installersToClose.forEach { it.close() }
        installersToClose.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun `classifyAndPreviewImportJson handles oversized malformed primitive AppWatcher Obtainium ApkUpBackup and RawFallback inputs`() = runTest {
        val prefs = Prefs(InMemoryPrefsBackend())
        val vm = SettingsViewModel(prefs = prefs).also { viewModelsToClear += it }
        val installed = setOf("com.installed.existing")

        // 1. Oversized (> MAX_BACKUP_JSON_CHARS) -> RawFallback without parsing OOM
        val oversized = "x".repeat(SettingsViewModel.MAX_BACKUP_JSON_CHARS + 1)
        val oversizedRes = vm.classifyAndPreviewImportJson(oversized, installed)
        assertTrue(oversizedRes is SettingsImportPreview.RawFallback)

        // 2. Malformed JSON & primitive JSON values -> RawFallback
        assertTrue(vm.classifyAndPreviewImportJson("{broken json", installed) is SettingsImportPreview.RawFallback)
        assertTrue(vm.classifyAndPreviewImportJson("\"primitive-string\"", installed) is SettingsImportPreview.RawFallback)
        assertTrue(vm.classifyAndPreviewImportJson("42", installed) is SettingsImportPreview.RawFallback)
        assertTrue(vm.classifyAndPreviewImportJson("[1, 2, 3]", installed) is SettingsImportPreview.RawFallback)

        // 3. AppWatcher valid array, valid object, and invalid entries (AppWatcherInvalid)
        val validAppWatcherArray = """
            [
              {"packageName": "org.mozilla.firefox", "title": "Firefox", "versionCode": "120"},
              {"packageName": "com.installed.existing", "title": "Already Installed"}
            ]
        """.trimIndent()
        val awArrayPreview = vm.classifyAndPreviewImportJson(validAppWatcherArray, installed)
        assertTrue(awArrayPreview is SettingsImportPreview.AppWatcher)
        val awSummary1 = (awArrayPreview as SettingsImportPreview.AppWatcher).summary
        assertEquals(1, awSummary1.addedEntries.size)
        assertEquals("org.mozilla.firefox", awSummary1.addedEntries.single().packageName)
        assertEquals(1, awSummary1.skippedInstalledCount)

        val validAppWatcherObj = """
            {"apps": [{"id": "com.machiav3lli.fdroid", "title": "Neo Store", "status": "0"}]}
        """.trimIndent()
        assertTrue(vm.classifyAndPreviewImportJson(validAppWatcherObj, installed) is SettingsImportPreview.AppWatcher)

        // AppWatcher JSON where all entries are deleted (status == "2") or have invalid package names -> AppWatcherInvalid
        val invalidAppWatcherArray = """
            [{"packageName": "not a valid package!", "title": "Bad"}, {"packageName": "org.example.deleted", "status": "2"}]
        """.trimIndent()
        assertEquals(
            SettingsImportPreview.AppWatcherInvalid,
            vm.classifyAndPreviewImportJson(invalidAppWatcherArray, installed)
        )
        val invalidAppWatcherObj = """
            {"apps": [{"packageName": "org.example.deleted", "title": "Deleted", "status": "2"}]}
        """.trimIndent()
        assertEquals(
            SettingsImportPreview.AppWatcherInvalid,
            vm.classifyAndPreviewImportJson(invalidAppWatcherObj, installed)
        )

        // 4. Obtainium object with valid and invalid entries
        val validObtainium = """
            {
              "apps": [
                {"id": "org.thoughtcrime.securesms", "url": "https://github.com/signalapp/Signal-Android", "name": "Signal"},
                {"id": "bad pkg!", "url": "http://insecure.local/repo"}
              ]
            }
        """.trimIndent()
        val obtainiumPreview = vm.classifyAndPreviewImportJson(validObtainium, setOf("org.thoughtcrime.securesms"))
        assertTrue(obtainiumPreview is SettingsImportPreview.Obtainium)
        val ob = (obtainiumPreview as SettingsImportPreview.Obtainium).preview
        assertTrue(ob.matchedInstalledBindings.containsKey("org.thoughtcrime.securesms"))
        assertEquals(1, ob.skippedEntries.size)

        // 5. Valid ApkUp backup vs unsupported schemaVersion / unrelated object -> RawFallback
        val validApkUpBackup = """
            {
              "schemaVersion": 2,
              "useGitHub": true,
              "ignoredApps": ["com.example.ignored"]
            }
        """.trimIndent()
        val backupPreview = vm.classifyAndPreviewImportJson(validApkUpBackup, installed)
        assertTrue(backupPreview is SettingsImportPreview.ApkUpBackup)

        val unsupportedSchemaBackup = """
            {"schemaVersion": 999, "useGitHub": true}
        """.trimIndent()
        assertTrue(vm.classifyAndPreviewImportJson(unsupportedSchemaBackup, installed) is SettingsImportPreview.RawFallback)
        assertTrue(vm.classifyAndPreviewImportJson("""{"unrelatedKey": true}""", installed) is SettingsImportPreview.RawFallback)
    }

    @Test
    fun `runImportAsync guards against concurrent double-starts resets isImportRunningFlow on exception and invokes onFinished`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val vm = SettingsViewModel(prefs = prefs).also { viewModelsToClear += it }

        val importGate = SyncGate()
        val finishedLatch = CountDownLatch(1)
        val blockExecutions = AtomicInteger(0)
        val secondAttemptRan = AtomicBoolean(false)

        vm.runImportAsync(
            onFinished = { finishedLatch.countDown() }
        ) {
            blockExecutions.incrementAndGet()
            importGate.enterAndAwaitRelease(5_000L)
        }

        assertTrue("First import must enter background block", importGate.awaitEntered(5_000L))
        assertTrue(vm.isImportRunningFlow.value)

        // Concurrent second call while isImportRunningFlow == true must be ignored
        vm.runImportAsync(
            onFinished = { secondAttemptRan.set(true) }
        ) {
            secondAttemptRan.set(true)
        }
        assertFalse(secondAttemptRan.get())

        importGate.release()
        assertTrue("onFinished must run after block completes", finishedLatch.await(5, TimeUnit.SECONDS))
        assertFalse(vm.isImportRunningFlow.value)
        assertEquals(1, blockExecutions.get())
        assertFalse(secondAttemptRan.get())

        // Exception inside block still resets isImportRunningFlow to false and calls onFinished in finally
        // Install temporary thread uncaught handler on IO thread via runCatching? Note viewModelScope has no handler,
        // so test finally-reset via controlled CancellationException (which CoroutineScope handles cleanly without crashing JVM uncaught handler!)
        val cancelFinishedLatch = CountDownLatch(1)
        vm.runImportAsync(
            onFinished = { cancelFinishedLatch.countDown() }
        ) {
            throw kotlinx.coroutines.CancellationException("User cancelled import")
        }
        assertTrue(cancelFinishedLatch.await(5, TimeUnit.SECONDS))
        assertFalse("isImportRunningFlow must reset to false even when block throws", vm.isImportRunningFlow.value)
    }

    @Test
    fun `applyAutomationPreset covers CUSTOM MANUAL checking-root guard BALANCED and FULL_AUTO across Shizuku Root async probe and Standard fallback`() = runTest {
        var shizukuReady = false
        var rootGranted = false
        val rootProbeGate = AtomicReference<SyncGate?>(null)

        val bridge = object : ShizukuBridge {
            override fun isPackageInstalled(): Boolean = shizukuReady
            override fun pingBinder(): Boolean = shizukuReady
            override fun isPermissionGranted(): Boolean = shizukuReady
            override fun requestPermission(requestCode: Int) = Unit
            override fun observeEvents(onPermissionResult: (Boolean) -> Unit, onBinderChanged: () -> Unit): () -> Unit = {}
            override suspend fun awaitPermissionResult(timeoutMs: Long): Boolean = shizukuReady
            override fun executeShizukuInstall(id: Int, packageName: String, parts: List<InstallPart>, allowDowngrade: Boolean): Boolean = true
        }
        val rootExecutor = object : RootShellExecutor {
            override fun runCommand(command: String): RootCommandOutput = RootCommandOutput(1, "denied")
            override fun pipeToCommand(command: String, input: InputStream): RootCommandOutput = RootCommandOutput(1, "denied")
            override fun runProbeCommand(command: String, timeoutSeconds: Long): RootCommandOutput {
                rootProbeGate.get()?.enterAndAwaitRelease(5_000L)
                return if (rootGranted) RootCommandOutput(0, "uid=0(root)") else RootCommandOutput(1, "denied")
            }
        }

        val prefs = Prefs(InMemoryPrefsBackend())
        val snackBar = SnackBar()
        val fakeContext = createFakeResourceContext()
        val installer = SessionInstaller(
            context = null,
            installLog = InstallLog(),
            prefs = prefs,
            shizukuBridgeOverride = bridge,
            rootInstallerOverride = RootInstaller(shellExecutor = rootExecutor, rootCacheTtlMs = 0L)
        ).also { installersToClose += it }

        val vm = SettingsViewModel(
            prefs = prefs,
            sessionInstaller = installer,
            snackBar = snackBar,
            stringer = Stringer(fakeContext)
        ).also { viewModelsToClear += it }

        // 1. CUSTOM is a strict no-op
        var appliedCount = 0
        prefs.enableBackgroundChecks.put(false)
        vm.applyAutomationPreset(AutomationPreset.CUSTOM) { appliedCount++ }
        assertEquals(0, appliedCount)
        assertFalse(prefs.enableBackgroundChecks.get())

        // 2. Shizuku ready + BALANCED -> 24h Wi-Fi-only checks, Shizuku enabled, autoInstallUpdates = true
        shizukuReady = true
        vm.applyAutomationPreset(AutomationPreset.BALANCED) { appliedCount++ }
        assertEquals(1, appliedCount)
        assertTrue(prefs.enableBackgroundChecks.get())
        assertEquals(BackgroundCheckInterval.HOURS_24.hours, prefs.backgroundCheckIntervalHours.get())
        assertFalse(prefs.autoUpdateWindowEnabled.get())
        assertTrue(prefs.downloadWifiOnly.get())
        assertTrue(prefs.backgroundCheckWifiOnly.get())
        assertTrue(prefs.autoInstallWifiOnly.get())
        assertTrue(prefs.useShizukuInstaller.get())
        assertFalse(prefs.useRootInstaller.get())
        assertTrue(prefs.autoInstallUpdates.get())

        // 3. MANUAL resets background checks, window, Wi-Fi flags, and silent installer back to STANDARD
        vm.applyAutomationPreset(AutomationPreset.MANUAL) { appliedCount++ }
        assertEquals(2, appliedCount)
        assertFalse(prefs.enableBackgroundChecks.get())
        assertFalse(prefs.autoUpdateWindowEnabled.get())
        assertFalse(prefs.downloadWifiOnly.get())
        assertFalse(prefs.useShizukuInstaller.get())
        assertFalse(prefs.useRootInstaller.get())
        assertFalse(prefs.autoInstallUpdates.get())

        // 4. Async Root probe + isCheckingRootFlow guard + FULL_AUTO with Root granted
        shizukuReady = false
        rootGranted = true
        val gate = SyncGate()
        rootProbeGate.set(gate)
        val probeAppliedLatch = CountDownLatch(1)
        var ignoredWhileChecking = false

        vm.applyAutomationPreset(AutomationPreset.FULL_AUTO) { probeAppliedLatch.countDown() }
        assertTrue("Root probe must start on IO", gate.awaitEntered(5_000L))
        assertTrue(vm.isCheckingRoot().value)

        // Concurrent applyAutomationPreset while isCheckingRoot == true is ignored
        vm.applyAutomationPreset(AutomationPreset.BALANCED) { ignoredWhileChecking = true }
        assertFalse(ignoredWhileChecking)

        gate.release()
        rootProbeGate.set(null)
        assertTrue(probeAppliedLatch.await(5, TimeUnit.SECONDS))
        withTimeout(5_000L) { vm.isCheckingRoot().first { !it } }

        assertEquals(BackgroundCheckInterval.HOURS_12.hours, prefs.backgroundCheckIntervalHours.get())
        assertTrue(prefs.autoUpdateWindowEnabled.get())
        assertEquals(UpdateWindowMode.ALLOW_ONLY, prefs.autoUpdateWindowMode.get())
        assertEquals(FULL_AUTO_WINDOW_START_MINUTES, prefs.autoUpdateWindowStartMinutes.get())
        assertEquals(FULL_AUTO_WINDOW_END_MINUTES, prefs.autoUpdateWindowEndMinutes.get())
        assertFalse(prefs.downloadWifiOnly.get())
        assertFalse(prefs.backgroundCheckWifiOnly.get())
        assertFalse(prefs.autoInstallWifiOnly.get())
        assertTrue(prefs.useRootInstaller.get())
        assertTrue(prefs.autoInstallUpdates.get())

        // 5. Neither Shizuku nor Root available -> falls back to STANDARD, autoInstallUpdates=false, and emits warning snack
        val vmFallback = SettingsViewModel(
            prefs = prefs,
            sessionInstaller = installer,
            snackBar = snackBar,
            stringer = Stringer(fakeContext)
        ).also { viewModelsToClear += it }
        shizukuReady = false
        rootGranted = false

        val snackDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5_000L) {
                snackBar.flow().filterIsInstance<TextSnack>().first()
            }
        }
        val fallbackLatch = CountDownLatch(1)
        vmFallback.applyAutomationPreset(AutomationPreset.BALANCED) { fallbackLatch.countDown() }
        assertTrue(fallbackLatch.await(5, TimeUnit.SECONDS))
        val warningSnack = snackDeferred.await()
        assertEquals("res:${R.string.automation_preset_fallback_standard}", warningSnack.message)
        assertFalse(prefs.useShizukuInstaller.get())
        assertFalse(prefs.useRootInstaller.get())
        assertFalse(prefs.autoInstallUpdates.get())
    }

    @Test
    fun `moveSourcePriority resetSourcePriorityOrder and all five agent or broadcast policy toggles update Prefs Flows and PackageManager`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val vm = SettingsViewModel(prefs = prefs).also { viewModelsToClear += it }

        // 1. Source priority ordering & out-of-bounds guards
        val initialOrder = vm.getSourcePriorityOrder()
        assertEquals(SourcePriorityKeys.DEFAULT_ORDER, initialOrder)

        // Out-of-bounds moves are no-ops
        vm.moveSourcePriority(index = -1, delta = 1)
        vm.moveSourcePriority(index = 0, delta = -1)
        vm.moveSourcePriority(index = initialOrder.lastIndex, delta = 1)
        vm.moveSourcePriority(index = 999, delta = -1)
        assertEquals(initialOrder, vm.getSourcePriorityOrder())

        // Valid move swaps element 0 to index 1
        vm.moveSourcePriority(index = 0, delta = 1)
        val movedOrder = vm.getSourcePriorityOrder()
        assertNotEquals(initialOrder, movedOrder)
        assertEquals(initialOrder[0], movedOrder[1])
        assertEquals(initialOrder[1], movedOrder[0])
        assertEquals(movedOrder, vm.sourcePriorityOrderFlow.value)

        // Reset restores DEFAULT_ORDER
        vm.resetSourcePriorityOrder()
        assertEquals(SourcePriorityKeys.DEFAULT_ORDER, vm.getSourcePriorityOrder())
        assertEquals(SourcePriorityKeys.DEFAULT_ORDER, vm.sourcePriorityOrderFlow.value)

        // 2. Five automation toggles update Prefs, StateFlows, and PackageManager component states
        val internedComponents = mutableMapOf<Pair<String, String>, ComponentName>()
        AgentServiceComponentController.componentNameFactory = { ctx, className ->
            internedComponents.getOrPut(ctx.packageName to className) {
                ComponentName(ctx, className)
            }
        }
        val recordingPm = RecordingPackageManager()
        val appContext = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getPackageName(): String = "com.apkup"
            override fun getPackageManager(): PackageManager = recordingPm
        }

        vm.setAgentAutomationMasterEnabled(appContext, true)
        assertTrue(prefs.agentAutomationMasterEnabled.get())
        assertTrue(vm.agentAutomationMasterEnabledFlow.value)
        val serviceComp = AgentServiceComponentController.componentName(appContext)
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, recordingPm.componentStates[serviceComp])

        vm.setAgentAutomationMasterEnabled(appContext, false)
        assertFalse(prefs.agentAutomationMasterEnabled.get())
        assertFalse(vm.agentAutomationMasterEnabledFlow.value)
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, recordingPm.componentStates[serviceComp])

        vm.setBroadcastAutomationEnabled(appContext, true)
        assertTrue(prefs.agentAutomationMasterEnabled.get().not())
        assertTrue(prefs.broadcastAutomationEnabled.get())
        assertTrue(vm.broadcastAutomationEnabledFlow.value)
        val receiverComp = AgentServiceComponentController.automationReceiverComponentName(appContext)
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, recordingPm.componentStates[receiverComp])

        vm.setBroadcastAutomationEnabled(appContext, false)
        assertFalse(prefs.broadcastAutomationEnabled.get())
        assertFalse(vm.broadcastAutomationEnabledFlow.value)
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, recordingPm.componentStates[receiverComp])

        vm.setAgentAutomationReadCheckEnabled(true)
        assertTrue(prefs.agentAutomationReadCheckEnabled.get())
        assertTrue(vm.agentAutomationReadCheckEnabledFlow.value)
        vm.setAgentAutomationReadCheckEnabled(false)
        assertFalse(vm.agentAutomationReadCheckEnabledFlow.value)

        vm.setAgentAutomationInteractiveAskEnabled(true)
        assertTrue(prefs.agentAutomationInteractiveAskEnabled.get())
        assertTrue(vm.agentAutomationInteractiveAskEnabledFlow.value)
        vm.setAgentAutomationInteractiveAskEnabled(false)
        assertFalse(vm.agentAutomationInteractiveAskEnabledFlow.value)

        vm.setAgentAutomationInstallOnCommandEnabled(true)
        assertTrue(prefs.agentAutomationInstallOnCommandEnabled.get())
        assertTrue(vm.agentAutomationInstallOnCommandEnabledFlow.value)
        vm.setAgentAutomationInstallOnCommandEnabled(false)
        assertFalse(vm.agentAutomationInstallOnCommandEnabledFlow.value)
    }

    private fun createFakeResourceContext(): Context {
        @Suppress("DEPRECATION")
        val res = object : Resources(null, null, null) {
            override fun getString(id: Int): String = "res:$id"
            override fun getString(id: Int, vararg formatArgs: Any?): String = "res:$id"
        }
        return object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getResources(): Resources = res
        }
    }

    @Suppress("DEPRECATION")
    private class RecordingPackageManager : PackageManager() {
        val componentStates = mutableMapOf<ComponentName, Int>()

        override fun getComponentEnabledSetting(componentName: ComponentName): Int =
            componentStates[componentName] ?: COMPONENT_ENABLED_STATE_DEFAULT

        override fun setComponentEnabledSetting(componentName: ComponentName, newState: Int, flags: Int) {
            componentStates[componentName] = newState
        }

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
        override fun isSafeMode() = false
        override fun setApplicationCategoryHint(packageName: String, categoryHint: Int) = Unit
        override fun getPackageInstaller() = throw UnsupportedOperationException()
        override fun canRequestPackageInstalls() = false
    }
}
