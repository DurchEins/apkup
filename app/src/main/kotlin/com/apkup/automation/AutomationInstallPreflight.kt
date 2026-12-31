package com.apkup.automation

import com.apkup.prefs.Prefs
import com.apkup.util.SessionInstaller
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Typed runtime preflight outcome for external automation and AppFunctions install requests.
 */
sealed class InstallPreflightResult {
    abstract val isReady: Boolean
    abstract val requiresUserConfirmation: Boolean
    abstract val message: String

    data class ReadySilent(
        override val message: String = "Silent installer is ready."
    ) : InstallPreflightResult() {
        override val isReady: Boolean = true
        override val requiresUserConfirmation: Boolean = false
    }

    data class ReadyWithUserConfirmation(
        override val message: String = "Standard package installer is ready; user confirmation will be required.",
        val silentInstallerConfiguredOffline: Boolean = false
    ) : InstallPreflightResult() {
        override val isReady: Boolean = true
        override val requiresUserConfirmation: Boolean = true
    }

    data class PermissionRequired(
        override val message: String = "ApkUp lacks permission to install unknown apps and no silent installer is ready."
    ) : InstallPreflightResult() {
        override val isReady: Boolean = false
        override val requiresUserConfirmation: Boolean = true
    }

    data class SilentInstallerNotReady(
        override val message: String = "No silent installer (Shizuku or Root) is configured and ready."
    ) : InstallPreflightResult() {
        override val isReady: Boolean = false
        override val requiresUserConfirmation: Boolean = true
    }
}

/**
 * Pure-JVM-testable preflight component encapsulating runtime install readiness checks
 * against [SessionInstaller.canRequestPackageInstalls] and [SessionInstaller.isSilentInstallerReadyAsync].
 */
class AutomationInstallPreflight(
    private val canRequestPackageInstallsProvider: () -> Boolean,
    private val isSilentInstallerConfiguredProvider: () -> Boolean,
    private val isSilentInstallerReadyProvider: suspend () -> Boolean
) {
    constructor(
        sessionInstaller: SessionInstaller,
        prefs: Prefs
    ) : this(
        canRequestPackageInstallsProvider = { sessionInstaller.canRequestPackageInstalls() },
        isSilentInstallerConfiguredProvider = {
            runCatching { prefs.useShizukuInstaller.get() || prefs.useRootInstaller.get() }.getOrDefault(false)
        },
        isSilentInstallerReadyProvider = { sessionInstaller.isSilentInstallerReadyAsync() }
    )

    /**
     * Checks readiness for a single-package update installation.
     *
     * Succeeds silently if a configured silent installer is actually ready at runtime;
     * otherwise falls back to standard PackageInstaller if `REQUEST_INSTALL_PACKAGES` is granted.
     */
    suspend fun checkSingleInstall(silentCheckTimeoutMs: Long? = null): InstallPreflightResult {
        val silentConfigured = runCatching { isSilentInstallerConfiguredProvider() }.getOrDefault(false)
        val silentReady = if (silentConfigured) {
            runCatching {
                if (silentCheckTimeoutMs != null) {
                    withTimeoutOrNull(silentCheckTimeoutMs) { isSilentInstallerReadyProvider() } ?: false
                } else {
                    isSilentInstallerReadyProvider()
                }
            }
                .onFailure { if (it is CancellationException) throw it }
                .getOrDefault(false)
        } else {
            false
        }
        if (silentReady) {
            return InstallPreflightResult.ReadySilent()
        }

        val canInstall = runCatching { canRequestPackageInstallsProvider() }.getOrDefault(false)
        return if (canInstall) {
            InstallPreflightResult.ReadyWithUserConfirmation(
                message = if (silentConfigured) {
                    "Configured silent installer is not ready; Android will prompt for user confirmation."
                } else {
                    "Standard package installer is ready; Android will prompt for user confirmation."
                },
                silentInstallerConfiguredOffline = silentConfigured
            )
        } else {
            InstallPreflightResult.PermissionRequired(
                message = if (silentConfigured) {
                    "Configured silent installer is not ready and ApkUp lacks permission to install unknown apps."
                } else {
                    "ApkUp lacks permission to install unknown apps. Enable 'Install unknown apps' in Android settings."
                }
            )
        }
    }

    /**
     * Checks readiness for an unattended batch installation (`ACTION_INSTALL_ALL_UPDATES`),
     * which requires Shizuku or Root to be both configured and ready at runtime.
     */
    suspend fun checkBatchInstall(silentCheckTimeoutMs: Long? = null): InstallPreflightResult {
        val silentConfigured = runCatching { isSilentInstallerConfiguredProvider() }.getOrDefault(false)
        if (!silentConfigured) {
            return InstallPreflightResult.SilentInstallerNotReady(
                message = "Batch installation requires Shizuku or Root installer to be enabled in ApkUp settings."
            )
        }
        val silentReady = runCatching {
            if (silentCheckTimeoutMs != null) {
                withTimeoutOrNull(silentCheckTimeoutMs) { isSilentInstallerReadyProvider() } ?: false
            } else {
                isSilentInstallerReadyProvider()
            }
        }
            .onFailure { if (it is CancellationException) throw it }
            .getOrDefault(false)
        return if (silentReady) {
            InstallPreflightResult.ReadySilent()
        } else {
            InstallPreflightResult.SilentInstallerNotReady(
                message = "Configured silent installer (Shizuku or Root) is currently not ready."
            )
        }
    }
}
