package com.apkup.appfunctions

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.apkup.prefs.Prefs

/**
 * Pure-JVM domain exceptions mapped to [androidx.appfunctions.AppFunctionException] at the service boundary.
 */
sealed class ApkUpAgentException(message: String) : Exception(message) {
    class Denied(message: String) : ApkUpAgentException(message)
    class InvalidArgument(message: String) : ApkUpAgentException(message)
    class NotFound(message: String) : ApkUpAgentException(message)
    class ExecutionFailed(message: String) : ApkUpAgentException(message)
}

/**
 * Enforces ApkUp's opt-in capability gates for external broadcast automation and AI assistants (AppFunctions).
 *
 * Broadcast automation ([Prefs.broadcastAutomationEnabled]) and AI assistants
 * ([Prefs.agentAutomationMasterEnabled]) are controlled independently; both fail closed until
 * explicitly enabled by the user along with the matching capability toggle.
 */
class AgentAutomationPolicy(
    private val prefs: Prefs
) {
    fun isMasterEnabled(): Boolean =
        runCatching { prefs.agentAutomationMasterEnabled.get() }.getOrDefault(false)

    fun isBroadcastAutomationEnabled(): Boolean =
        runCatching { prefs.broadcastAutomationEnabled.get() }.getOrDefault(false)

    fun isReadCheckAllowed(): Boolean =
        isMasterEnabled() && runCatching { prefs.agentAutomationReadCheckEnabled.get() }.getOrDefault(false)

    fun isBroadcastReadCheckAllowed(): Boolean =
        isBroadcastAutomationEnabled() && runCatching { prefs.agentAutomationReadCheckEnabled.get() }.getOrDefault(false)

    fun isInteractiveAskAllowed(): Boolean =
        isMasterEnabled() && runCatching { prefs.agentAutomationInteractiveAskEnabled.get() }.getOrDefault(false)

    fun isInstallOnCommandAllowed(): Boolean =
        isMasterEnabled() && runCatching { prefs.agentAutomationInstallOnCommandEnabled.get() }.getOrDefault(false)

    fun isBroadcastInstallOnCommandAllowed(): Boolean =
        isBroadcastAutomationEnabled() && runCatching { prefs.agentAutomationInstallOnCommandEnabled.get() }.getOrDefault(false)

    fun isSilentInstallerConfigured(): Boolean =
        runCatching { prefs.useShizukuInstaller.get() || prefs.useRootInstaller.get() }.getOrDefault(false)

    fun requireReadCheck() {
        if (!isMasterEnabled()) {
            throw ApkUpAgentException.Denied(
                "External agent integration is disabled in ApkUp settings."
            )
        }
        if (!runCatching { prefs.agentAutomationReadCheckEnabled.get() }.getOrDefault(false)) {
            throw ApkUpAgentException.Denied(
                "Read and update-check access for external agents is disabled in ApkUp settings."
            )
        }
    }

    fun requireInteractiveAsk() {
        if (!isMasterEnabled()) {
            throw ApkUpAgentException.Denied(
                "External agent integration is disabled in ApkUp settings."
            )
        }
        if (!runCatching { prefs.agentAutomationInteractiveAskEnabled.get() }.getOrDefault(false)) {
            throw ApkUpAgentException.Denied(
                "Interactive screen and confirmation actions for external agents are disabled in ApkUp settings."
            )
        }
    }

    fun requireInstallOnCommand() {
        if (!isMasterEnabled()) {
            throw ApkUpAgentException.Denied(
                "External agent integration is disabled in ApkUp settings."
            )
        }
        if (!runCatching { prefs.agentAutomationInstallOnCommandEnabled.get() }.getOrDefault(false)) {
            throw ApkUpAgentException.Denied(
                "Command-triggered update installation for external agents is disabled in ApkUp settings."
            )
        }
    }

    fun requireBroadcastInstallOnCommand() {
        if (!isBroadcastAutomationEnabled()) {
            throw ApkUpAgentException.Denied(
                "External broadcast automation is disabled in ApkUp settings."
            )
        }
        if (!runCatching { prefs.agentAutomationInstallOnCommandEnabled.get() }.getOrDefault(false)) {
            throw ApkUpAgentException.Denied(
                "Command-triggered update installation is disabled in ApkUp settings."
            )
        }
    }
}

/**
 * Controls runtime enablement of [com.apkup.appfunctions.ApkUpAppFunctionService] and
 * [com.apkup.automation.ApkUpAutomationReceiver] so external entry points stay inactive
 * on devices until the user explicitly opts in.
 */
object AgentServiceComponentController {
    private const val GENERATED_SERVICE_CLASS = "com.apkup.appfunctions.ApkUpAppFunctionService"
    private const val AUTOMATION_RECEIVER_CLASS = "com.apkup.automation.ApkUpAutomationReceiver"

    internal var componentNameFactory: (Context, String) -> ComponentName = { context, className ->
        ComponentName(context, className)
    }

    fun componentName(context: Context): ComponentName =
        componentNameFactory(context.applicationContext, GENERATED_SERVICE_CLASS)

    fun automationReceiverComponentName(context: Context): ComponentName =
        componentNameFactory(context.applicationContext, AUTOMATION_RECEIVER_CLASS)

    fun isServiceEnabled(context: Context): Boolean {
        val state = context.applicationContext.packageManager.getComponentEnabledSetting(componentName(context))
        return state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    }

    fun isAutomationReceiverEnabled(context: Context): Boolean {
        val state = context.applicationContext.packageManager.getComponentEnabledSetting(automationReceiverComponentName(context))
        return state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    }

    fun syncServiceEnabled(context: Context, enabled: Boolean) {
        val appContext = context.applicationContext
        syncComponentEnabled(appContext, componentName(appContext), enabled)
    }

    fun syncAutomationReceiverEnabled(context: Context, enabled: Boolean) {
        val appContext = context.applicationContext
        syncComponentEnabled(appContext, automationReceiverComponentName(appContext), enabled)
    }

    private fun syncComponentEnabled(context: Context, target: ComponentName, enabled: Boolean) {
        val desiredState = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        if (context.packageManager.getComponentEnabledSetting(target) != desiredState) {
            context.packageManager.setComponentEnabledSetting(
                target,
                desiredState,
                PackageManager.DONT_KILL_APP
            )
        }
    }
}
