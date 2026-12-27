package com.apkup.automation

import com.apkup.appfunctions.AgentAutomationPolicy
import com.apkup.util.ApkIntegrityVerifier

/**
 * Pure-JVM dispatcher enforcing [AgentAutomationPolicy] and package-name validation
 * before scheduling background update checks or update installations.
 */
class ApkUpAutomationDispatcher(
    private val policy: AgentAutomationPolicy,
    private val onScheduleCheckUpdates: () -> Unit,
    private val onScheduleInstallPackage: (String) -> Unit,
    private val onScheduleInstallAll: () -> Unit,
    private val onReadCachedStatus: () -> CachedStatusSnapshot,
    private val onSingleInstallPreflight: () -> InstallPreflightResult = {
        InstallPreflightResult.ReadyWithUserConfirmation()
    },
    private val onBatchInstallPreflight: () -> InstallPreflightResult = {
        InstallPreflightResult.ReadySilent()
    },
    private val isSilentInstallerEnabled: () -> Boolean = { policy.isSilentInstallerConfigured() }
) {
    fun dispatch(action: String?, packageName: String? = null): AutomationDispatchResult = when (action) {
        ApkUpAutomationContract.ACTION_CHECK_UPDATES -> handleCheckUpdates()
        ApkUpAutomationContract.ACTION_GET_STATUS -> handleGetStatus()
        ApkUpAutomationContract.ACTION_INSTALL_UPDATE -> handleInstallPackage(packageName)
        ApkUpAutomationContract.ACTION_INSTALL_ALL_UPDATES -> handleInstallAll()
        else -> AutomationDispatchResult(
            resultCode = ApkUpAutomationContract.RESULT_UNSUPPORTED_ACTION,
            status = "UNSUPPORTED_ACTION",
            message = "Unsupported automation action."
        )
    }

    private fun handleCheckUpdates(): AutomationDispatchResult {
        if (!policy.isBroadcastAutomationEnabled()) {
            return denied("External broadcast automation is disabled in ApkUp settings.")
        }
        if (!policy.isBroadcastReadCheckAllowed()) {
            return denied("Read and update-check automation is disabled in ApkUp settings.")
        }
        onScheduleCheckUpdates()
        return AutomationDispatchResult(
            resultCode = ApkUpAutomationContract.RESULT_OK,
            status = "ACCEPTED",
            message = "Background update check scheduled."
        )
    }

    private fun handleGetStatus(): AutomationDispatchResult {
        if (!policy.isBroadcastAutomationEnabled()) {
            return denied("External broadcast automation is disabled in ApkUp settings.")
        }
        if (!policy.isBroadcastReadCheckAllowed()) {
            return denied("Read and update-check automation is disabled in ApkUp settings.")
        }
        val snapshot = onReadCachedStatus()
        return AutomationDispatchResult(
            resultCode = ApkUpAutomationContract.RESULT_OK,
            status = "OK",
            message = "Cached update status returned.",
            pendingUpdatesCount = snapshot.pendingUpdatesCount,
            lastCheckEpochMillis = snapshot.lastCheckEpochMillis
        )
    }

    private fun handleInstallPackage(packageName: String?): AutomationDispatchResult {
        if (!policy.isBroadcastAutomationEnabled()) {
            return denied("External broadcast automation is disabled in ApkUp settings.")
        }
        if (!policy.isBroadcastInstallOnCommandAllowed()) {
            return denied("Command-triggered update installation is disabled in ApkUp settings.")
        }
        val cleanPackage = packageName?.trim().orEmpty()
        if (!ApkIntegrityVerifier.isValidPackageName(cleanPackage)) {
            return AutomationDispatchResult(
                resultCode = ApkUpAutomationContract.RESULT_INVALID_ARGUMENT,
                status = "INVALID_ARGUMENT",
                message = "Missing or invalid Android package_name extra."
            )
        }
        when (val preflight = onSingleInstallPreflight()) {
            is InstallPreflightResult.PermissionRequired -> return AutomationDispatchResult(
                resultCode = ApkUpAutomationContract.RESULT_PERMISSION_REQUIRED,
                status = ApkUpAutomationContract.STATUS_PERMISSION_REQUIRED,
                message = preflight.message
            )
            is InstallPreflightResult.SilentInstallerNotReady -> return AutomationDispatchResult(
                resultCode = ApkUpAutomationContract.RESULT_INSTALLER_NOT_READY,
                status = ApkUpAutomationContract.STATUS_INSTALLER_NOT_READY,
                message = preflight.message
            )
            is InstallPreflightResult.ReadySilent,
            is InstallPreflightResult.ReadyWithUserConfirmation -> Unit
        }
        onScheduleInstallPackage(cleanPackage)
        return AutomationDispatchResult(
            resultCode = ApkUpAutomationContract.RESULT_OK,
            status = "QUEUED",
            message = "Verified update installation queued for $cleanPackage."
        )
    }

    private fun handleInstallAll(): AutomationDispatchResult {
        if (!policy.isBroadcastAutomationEnabled()) {
            return denied("External broadcast automation is disabled in ApkUp settings.")
        }
        if (!policy.isBroadcastInstallOnCommandAllowed()) {
            return denied("Command-triggered update installation is disabled in ApkUp settings.")
        }
        if (!isSilentInstallerEnabled()) {
            return denied("Batch update installation requires Shizuku or Root silent installer to be enabled in ApkUp settings.")
        }
        when (val preflight = onBatchInstallPreflight()) {
            is InstallPreflightResult.PermissionRequired -> return AutomationDispatchResult(
                resultCode = ApkUpAutomationContract.RESULT_PERMISSION_REQUIRED,
                status = ApkUpAutomationContract.STATUS_PERMISSION_REQUIRED,
                message = preflight.message
            )
            is InstallPreflightResult.SilentInstallerNotReady -> return AutomationDispatchResult(
                resultCode = ApkUpAutomationContract.RESULT_INSTALLER_NOT_READY,
                status = ApkUpAutomationContract.STATUS_INSTALLER_NOT_READY,
                message = preflight.message
            )
            is InstallPreflightResult.ReadySilent,
            is InstallPreflightResult.ReadyWithUserConfirmation -> Unit
        }
        onScheduleInstallAll()
        return AutomationDispatchResult(
            resultCode = ApkUpAutomationContract.RESULT_OK,
            status = "QUEUED",
            message = "Batch update installation scheduled."
        )
    }

    private fun denied(message: String): AutomationDispatchResult = AutomationDispatchResult(
        resultCode = ApkUpAutomationContract.RESULT_DENIED,
        status = "DENIED",
        message = message
    )
}
