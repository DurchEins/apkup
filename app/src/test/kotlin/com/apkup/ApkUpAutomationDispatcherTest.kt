package com.apkup.automation

import com.apkup.appfunctions.AgentAutomationPolicy
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ApkUpAutomationDispatcherTest {

    private fun buildPrefs(
        master: Boolean = false,
        broadcastAutomation: Boolean = false,
        readCheck: Boolean = false,
        interactiveAsk: Boolean = false,
        installOnCommand: Boolean = false
    ): Prefs = Prefs(InMemoryPrefsBackend()).apply {
        agentAutomationMasterEnabled.put(master)
        broadcastAutomationEnabled.put(broadcastAutomation)
        agentAutomationReadCheckEnabled.put(readCheck)
        agentAutomationInteractiveAskEnabled.put(interactiveAsk)
        agentAutomationInstallOnCommandEnabled.put(installOnCommand)
    }

    @Test
    fun `all actions fail closed when master switch is disabled`() {
        val prefs = buildPrefs(master = false, broadcastAutomation = true, readCheck = true, interactiveAsk = true, installOnCommand = true)
        var checkCalls = 0
        var installPkgCalls = 0
        var installAllCalls = 0
        val dispatcher = ApkUpAutomationDispatcher(
            policy = AgentAutomationPolicy(prefs),
            onScheduleCheckUpdates = { checkCalls++ },
            onScheduleInstallPackage = { installPkgCalls++ },
            onScheduleInstallAll = { installAllCalls++ },
            onReadCachedStatus = { CachedStatusSnapshot(5, 1_700_000_000_000L) }
        )

        val checkRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_CHECK_UPDATES)
        val statusRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_GET_STATUS)
        val installPkgRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_INSTALL_UPDATE, "com.example.app")
        val installAllRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_INSTALL_ALL_UPDATES)

        assertEquals(ApkUpAutomationContract.RESULT_DENIED, checkRes.resultCode)
        assertEquals(ApkUpAutomationContract.RESULT_DENIED, statusRes.resultCode)
        assertEquals(ApkUpAutomationContract.RESULT_DENIED, installPkgRes.resultCode)
        assertEquals(ApkUpAutomationContract.RESULT_DENIED, installAllRes.resultCode)
        assertEquals(0, checkCalls)
        assertEquals(0, installPkgCalls)
        assertEquals(0, installAllCalls)
    }

    @Test
    fun `all actions fail closed when broadcast automation switch is disabled even if master is enabled`() {
        val prefs = buildPrefs(master = true, broadcastAutomation = false, readCheck = true, interactiveAsk = true, installOnCommand = true)
        var checkCalls = 0
        var installPkgCalls = 0
        var installAllCalls = 0
        val dispatcher = ApkUpAutomationDispatcher(
            policy = AgentAutomationPolicy(prefs),
            onScheduleCheckUpdates = { checkCalls++ },
            onScheduleInstallPackage = { installPkgCalls++ },
            onScheduleInstallAll = { installAllCalls++ },
            onReadCachedStatus = { CachedStatusSnapshot(5, 1_700_000_000_000L) }
        )

        val checkRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_CHECK_UPDATES)
        val statusRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_GET_STATUS)
        val installPkgRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_INSTALL_UPDATE, "com.example.app")
        val installAllRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_INSTALL_ALL_UPDATES)

        assertEquals(ApkUpAutomationContract.RESULT_DENIED, checkRes.resultCode)
        assertEquals(ApkUpAutomationContract.RESULT_DENIED, statusRes.resultCode)
        assertEquals(ApkUpAutomationContract.RESULT_DENIED, installPkgRes.resultCode)
        assertEquals(ApkUpAutomationContract.RESULT_DENIED, installAllRes.resultCode)
        assertEquals(0, checkCalls)
        assertEquals(0, installPkgCalls)
        assertEquals(0, installAllCalls)
    }

    @Test
    fun `check updates and get status require read capability and return expected data`() {
        val prefs = buildPrefs(master = true, broadcastAutomation = true, readCheck = true, installOnCommand = false)
        var checkCalls = 0
        val dispatcher = ApkUpAutomationDispatcher(
            policy = AgentAutomationPolicy(prefs),
            onScheduleCheckUpdates = { checkCalls++ },
            onScheduleInstallPackage = {},
            onScheduleInstallAll = {},
            onReadCachedStatus = { CachedStatusSnapshot(3, 123_456L) }
        )

        val checkRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_CHECK_UPDATES)
        val statusRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_GET_STATUS)
        val installRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_INSTALL_UPDATE, "com.example.app")

        assertEquals(ApkUpAutomationContract.RESULT_OK, checkRes.resultCode)
        assertEquals("ACCEPTED", checkRes.status)
        assertEquals(1, checkCalls)

        assertEquals(ApkUpAutomationContract.RESULT_OK, statusRes.resultCode)
        assertEquals("OK", statusRes.status)
        assertEquals(3, statusRes.pendingUpdatesCount)
        assertEquals(123_456L, statusRes.lastCheckEpochMillis)

        assertEquals(ApkUpAutomationContract.RESULT_DENIED, installRes.resultCode)
        assertNull(installRes.pendingUpdatesCount)
    }

    @Test
    fun `install update validates package name and queues clean package`() {
        val prefs = buildPrefs(master = true, broadcastAutomation = true, readCheck = true, installOnCommand = true)
        val queuedPackages = mutableListOf<String>()
        var installAllCalls = 0
        val dispatcher = ApkUpAutomationDispatcher(
            policy = AgentAutomationPolicy(prefs),
            onScheduleCheckUpdates = {},
            onScheduleInstallPackage = { queuedPackages += it },
            onScheduleInstallAll = { installAllCalls++ },
            onReadCachedStatus = { CachedStatusSnapshot(0, 0L) }
        )

        val missingPkg = dispatcher.dispatch(ApkUpAutomationContract.ACTION_INSTALL_UPDATE, null)
        val blankPkg = dispatcher.dispatch(ApkUpAutomationContract.ACTION_INSTALL_UPDATE, "   ")
        val traversalPkg = dispatcher.dispatch(ApkUpAutomationContract.ACTION_INSTALL_UPDATE, "../com.evil")
        val validPkg = dispatcher.dispatch(ApkUpAutomationContract.ACTION_INSTALL_UPDATE, "  org.mozilla.firefox ")
        val installAll = dispatcher.dispatch(ApkUpAutomationContract.ACTION_INSTALL_ALL_UPDATES)

        assertEquals(ApkUpAutomationContract.RESULT_INVALID_ARGUMENT, missingPkg.resultCode)
        assertEquals(ApkUpAutomationContract.RESULT_INVALID_ARGUMENT, blankPkg.resultCode)
        assertEquals(ApkUpAutomationContract.RESULT_INVALID_ARGUMENT, traversalPkg.resultCode)

        assertEquals(ApkUpAutomationContract.RESULT_OK, validPkg.resultCode)
        assertEquals("QUEUED", validPkg.status)
        assertEquals(listOf("org.mozilla.firefox"), queuedPackages)

        assertEquals(ApkUpAutomationContract.RESULT_OK, installAll.resultCode)
        assertEquals(1, installAllCalls)
    }

    @Test
    fun `unknown or null action returns unsupported`() {
        val prefs = buildPrefs(master = true, broadcastAutomation = true, readCheck = true, installOnCommand = true)
        val dispatcher = ApkUpAutomationDispatcher(
            policy = AgentAutomationPolicy(prefs),
            onScheduleCheckUpdates = {},
            onScheduleInstallPackage = {},
            onScheduleInstallAll = {},
            onReadCachedStatus = { CachedStatusSnapshot(0, 0L) }
        )

        val nullRes = dispatcher.dispatch(null)
        val unknownRes = dispatcher.dispatch("com.apkup.action.UNKNOWN")

        assertEquals(ApkUpAutomationContract.RESULT_UNSUPPORTED_ACTION, nullRes.resultCode)
        assertEquals(ApkUpAutomationContract.RESULT_UNSUPPORTED_ACTION, unknownRes.resultCode)
        assertEquals("UNSUPPORTED_ACTION", unknownRes.status)
    }

    @Test
    fun `install update returns RESULT_PERMISSION_REQUIRED without scheduling worker when preflight reports missing permission`() {
        val prefs = buildPrefs(master = true, broadcastAutomation = true, readCheck = true, installOnCommand = true)
        var checkCalls = 0
        var installPkgCalls = 0
        var installAllCalls = 0
        val dispatcher = ApkUpAutomationDispatcher(
            policy = AgentAutomationPolicy(prefs),
            onScheduleCheckUpdates = { checkCalls++ },
            onScheduleInstallPackage = { installPkgCalls++ },
            onScheduleInstallAll = { installAllCalls++ },
            onReadCachedStatus = { CachedStatusSnapshot(2, 555L) },
            onSingleInstallPreflight = {
                InstallPreflightResult.PermissionRequired("Install unknown apps permission missing.")
            },
            onBatchInstallPreflight = {
                InstallPreflightResult.SilentInstallerNotReady("Shizuku is disconnected.")
            }
        )

        val singleRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_INSTALL_UPDATE, "org.mozilla.firefox")
        val batchRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_INSTALL_ALL_UPDATES)
        val checkRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_CHECK_UPDATES)
        val statusRes = dispatcher.dispatch(ApkUpAutomationContract.ACTION_GET_STATUS)

        assertEquals(ApkUpAutomationContract.RESULT_PERMISSION_REQUIRED, singleRes.resultCode)
        assertEquals(ApkUpAutomationContract.STATUS_PERMISSION_REQUIRED, singleRes.status)
        assertEquals(0, installPkgCalls)

        assertEquals(ApkUpAutomationContract.RESULT_INSTALLER_NOT_READY, batchRes.resultCode)
        assertEquals(ApkUpAutomationContract.STATUS_INSTALLER_NOT_READY, batchRes.status)
        assertEquals(0, installAllCalls)

        // Read/check actions must remain unaffected by install preflight status
        assertEquals(ApkUpAutomationContract.RESULT_OK, checkRes.resultCode)
        assertEquals("ACCEPTED", checkRes.status)
        assertEquals(1, checkCalls)

        assertEquals(ApkUpAutomationContract.RESULT_OK, statusRes.resultCode)
        assertEquals("OK", statusRes.status)
        assertEquals(2, statusRes.pendingUpdatesCount)
        assertEquals(555L, statusRes.lastCheckEpochMillis)
    }
}
