package com.apkup.appfunctions

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.apkup.automation.AutomationInstallPreflight
import com.apkup.automation.InstallPreflightResult
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.UpdateCheckResult
import com.apkup.data.ui.isMeaningfulVersionUpgrade
import com.apkup.data.ui.isWatchedApp
import com.apkup.prefs.Prefs
import com.apkup.repository.AppsRepository
import com.apkup.repository.UpdatesRepository
import com.apkup.ui.activity.MainActivity
import com.apkup.util.ApkIntegrityVerifier
import com.apkup.util.AppJournal
import com.apkup.util.SessionInstaller
import com.apkup.worker.DownloadCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext

/**
 * Executes ApkUp AppFunction operations while enforcing opt-in capabilities, input validation,
 * and existing signature/integrity verification pipelines.
 */
class ApkUpAppFunctionExecutor(
    private val prefs: Prefs,
    private val policy: AgentAutomationPolicy,
    private val updatesRepository: UpdatesRepository,
    private val appsRepository: AppsRepository,
    private val downloadCoordinator: DownloadCoordinator,
    private val installPreflight: AutomationInstallPreflight = AutomationInstallPreflight(
        canRequestPackageInstallsProvider = { true },
        isSilentInstallerConfiguredProvider = {
            runCatching { prefs.useShizukuInstaller.get() || prefs.useRootInstaller.get() }.getOrDefault(false)
        },
        isSilentInstallerReadyProvider = { false }
    ),
    private val appJournal: AppJournal? = null,
    private val pendingIntentFactory: (destination: String, packageName: String?) -> PendingIntent? = { _, _ -> null },
    private val installedAppsOverride: (suspend () -> Result<List<AppInstalled>>)? = null,
    private val updateCheckFlowOverride: (() -> Flow<UpdateCheckResult<AppUpdate>>)? = null,
    private val cachedResultOverride: ((List<AppInstalled>?) -> Pair<Long, UpdateCheckResult<AppUpdate>>?)? = null,
    private val pairipProtectedChecker: (String) -> Boolean = { false },
    private val playStoreOriginChecker: (String) -> Boolean = { false }
) {
    companion object {
        const val EXTRA_DESTINATION = "com.apkup.extra.APPFUNCTION_DESTINATION"
        const val EXTRA_PACKAGE_NAME = "com.apkup.extra.APPFUNCTION_PACKAGE_NAME"
        private const val DEFAULT_UPDATES_LIMIT = 25
        private const val MAX_UPDATES_LIMIT = 100
        private const val DEFAULT_FAILURES_LIMIT = 10
        private const val MAX_FAILURES_LIMIT = 50
        private val ALLOWED_DESTINATIONS = setOf("updates", "apps", "settings", "watchlist")
        private val FAILURE_KEYWORDS = listOf(
            "fail",
            "error",
            "blocked",
            "rejected",
            "incompatible",
            "mismatch",
            "timeout",
            "corrupt"
        )
        private val REDACTION_TOKEN_REGEX = Regex(
            "(?i)(gh[pousr]_[A-Za-z0-9_]+|glpat-[A-Za-z0-9_-]+|bearer\\s+[A-Za-z0-9._-]+)"
        )

        fun buildDefaultPendingIntent(
            context: Context,
            destination: String,
            packageName: String?
        ): PendingIntent = requireNotNull(
            buildDefaultPendingIntent(
                context = context,
                destination = destination,
                packageName = packageName,
                balOptionsProvider = SessionInstaller::buildBackgroundActivityLaunchOptions,
                pendingIntentCreator = { ctx, requestCode, intent, flags, options ->
                    PendingIntent.getActivity(ctx, requestCode, intent, flags, options)
                }
            )
        )

        internal fun buildDefaultPendingIntent(
            context: Context,
            destination: String,
            packageName: String?,
            balOptionsProvider: () -> Bundle?,
            pendingIntentCreator: (Context, Int, Intent, Int, Bundle?) -> PendingIntent?
        ): PendingIntent? {
            val appContext = context.applicationContext
            val launchIntent = Intent(appContext, MainActivity::class.java).apply {
                action = Intent.ACTION_MAIN
                addCategory(Intent.CATEGORY_LAUNCHER)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(EXTRA_DESTINATION, destination)
                if (!packageName.isNullOrBlank()) {
                    putExtra(EXTRA_PACKAGE_NAME, packageName)
                }
            }
            val requestCode = (destination.hashCode() * 31) + (packageName?.hashCode() ?: 0)
            val balOptions = balOptionsProvider()
            return pendingIntentCreator(
                appContext,
                requestCode,
                launchIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                balOptions
            )
        }
    }

    suspend fun getPendingUpdates(limit: Int = 0): PendingUpdatesSummary = withContext(Dispatchers.IO) {
        policy.requireReadCheck()
        val effectiveLimit = normalizeLimit(limit, DEFAULT_UPDATES_LIMIT, MAX_UPDATES_LIMIT)
        val installedApps = (installedAppsOverride?.invoke() ?: appsRepository.getApps()).getOrNull()
        val restored = cachedResultOverride?.invoke(installedApps)
            ?: updatesRepository.restoreCachedResult(installedApps)
        val directApkMirror = runCatching { prefs.directApkMirrorDownloads.get() }.getOrDefault(false)
        val visibleUpdates = restored?.second?.updates
            .orEmpty()
            .filterVisibleUpdates(prefs)
        PendingUpdatesSummary(
            totalPendingCount = visibleUpdates.size,
            checkedAtEpochMillis = restored?.first ?: 0L,
            updates = visibleUpdates.take(effectiveLimit).map { it.toPendingItem(directApkMirror) }
        )
    }

    suspend fun checkForUpdates(limit: Int = 0): UpdateCheckSummary = withContext(Dispatchers.IO) {
        policy.requireReadCheck()
        val effectiveLimit = normalizeLimit(limit, DEFAULT_UPDATES_LIMIT, MAX_UPDATES_LIMIT)
        val flow = updateCheckFlowOverride?.invoke() ?: updatesRepository.updates()
        val result = flow
            .filter { !it.isChecking }
            .firstOrNull()
            ?: throw ApkUpAgentException.ExecutionFailed("Update check finished without a final result.")
        if (result.installedAppsFailed) {
            throw ApkUpAgentException.ExecutionFailed("Unable to inspect installed applications on this device.")
        }
        val directApkMirror = runCatching { prefs.directApkMirrorDownloads.get() }.getOrDefault(false)
        val visibleUpdates = result.updates.filterVisibleUpdates(prefs)
        UpdateCheckSummary(
            totalPendingCount = visibleUpdates.size,
            successfulSources = result.successfulRequests,
            failedSources = result.failedRequests,
            updates = visibleUpdates.take(effectiveLimit).map { it.toPendingItem(directApkMirror) }
        )
    }

    suspend fun getInstalledAppsStatus(
        query: String? = null,
        includeSystemApps: Boolean = false,
        limit: Int = 0
    ): InstalledAppsStatusSummary = withContext(Dispatchers.IO) {
        policy.requireReadCheck()
        val effectiveLimit = normalizeLimit(limit, DEFAULT_UPDATES_LIMIT, MAX_UPDATES_LIMIT)
        val cleanQuery = query?.trim().orEmpty()
        val apps = (installedAppsOverride?.invoke() ?: appsRepository.getApps()).getOrElse {
            throw ApkUpAgentException.ExecutionFailed("Failed to load installed applications.")
        }
        val matched = apps.asSequence()
            .filter { includeSystemApps || !it.isSystemApp }
            .filter {
                cleanQuery.isEmpty() ||
                    it.name.contains(cleanQuery, ignoreCase = true) ||
                    it.packageName.contains(cleanQuery, ignoreCase = true)
            }
            .sortedBy { it.name.lowercase() }
            .toList()
        InstalledAppsStatusSummary(
            totalMatchedCount = matched.size,
            apps = matched.take(effectiveLimit).map { app ->
                InstalledAppStatusItem(
                    packageName = app.packageName,
                    appName = app.name.ifBlank { app.packageName },
                    versionName = app.version,
                    versionCode = app.versionCode,
                    installOrigin = app.installOrigin.name,
                    isSystemApp = app.isSystemApp,
                    isIgnored = app.ignored
                )
            }
        )
    }

    suspend fun getLastUpdateFailures(limit: Int = 0): RecentFailuresSummary = withContext(Dispatchers.IO) {
        policy.requireReadCheck()
        val effectiveLimit = normalizeLimit(limit, DEFAULT_FAILURES_LIMIT, MAX_FAILURES_LIMIT)
        val batchFailures = downloadCoordinator.failedBatchUpdatesFlow.value.map { failed ->
            UpdateFailureEntry(
                timestamp = "recent-batch",
                tag = "InstallBatch",
                summary = "${failed.name.ifBlank { failed.packageName }} (${failed.packageName}) failed for ${failed.version}"
            )
        }
        val journalFailures = appJournal?.entries()
            .orEmpty()
            .asReversed()
            .mapNotNull(::parseJournalFailureEntry)
        val combined = (batchFailures + journalFailures)
        RecentFailuresSummary(
            totalFailureCount = combined.size,
            failures = combined.take(effectiveLimit)
        )
    }

    suspend fun requestUpdateInstall(
        packageName: String,
        fromBroadcast: Boolean = false
    ): InstallRequestResult = withContext(Dispatchers.IO) {
        val cleanPkg = packageName.trim()
        try {
            if (fromBroadcast) {
                policy.requireBroadcastInstallOnCommand()
            } else {
                policy.requireInstallOnCommand()
            }
        } catch (e: ApkUpAgentException.Denied) {
            if (cleanPkg.isNotEmpty()) {
                downloadCoordinator.recordAutomationFailure(
                    packageName = cleanPkg,
                    status = "DENIED",
                    message = e.message,
                    reason = com.apkup.data.ui.InstallFailureReason.INSTALL_BLOCKED
                )
            }
            throw e
        }
        if (!ApkIntegrityVerifier.isValidPackageName(cleanPkg)) {
            val msg = "Invalid Android package name: $cleanPkg"
            if (cleanPkg.isNotEmpty()) {
                downloadCoordinator.recordAutomationFailure(
                    packageName = cleanPkg,
                    status = "INVALID_ARGUMENT",
                    message = msg,
                    reason = com.apkup.data.ui.InstallFailureReason.INVALID_PACKAGE
                )
            }
            throw ApkUpAgentException.InvalidArgument(msg)
        }
        if (cleanPkg in runCatching { prefs.ignoredApps.get() }.getOrDefault(emptyList())) {
            val msg = "Updates for $cleanPkg are currently ignored by user settings."
            downloadCoordinator.recordAutomationFailure(
                packageName = cleanPkg,
                status = "DENIED",
                message = msg,
                reason = com.apkup.data.ui.InstallFailureReason.INSTALL_BLOCKED
            )
            throw ApkUpAgentException.Denied(msg)
        }
        val installedApps = (installedAppsOverride?.invoke() ?: appsRepository.getApps()).getOrNull()
        val restored = cachedResultOverride?.invoke(installedApps)
            ?: updatesRepository.restoreCachedResult(installedApps)
            ?: run {
                val msg = "No cached update check results found. Run checkForUpdates before requesting an install."
                downloadCoordinator.recordAutomationFailure(
                    packageName = cleanPkg,
                    status = "NOT_FOUND",
                    message = msg,
                    reason = com.apkup.data.ui.InstallFailureReason.GENERIC
                )
                throw ApkUpAgentException.NotFound(msg)
            }
        val candidate = restored.second.updates.firstOrNull { it.packageName == cleanPkg }
            ?: run {
                val msg = "No pending update found for $cleanPkg."
                downloadCoordinator.recordAutomationFailure(
                    packageName = cleanPkg,
                    status = "NOT_FOUND",
                    message = msg,
                    reason = com.apkup.data.ui.InstallFailureReason.GENERIC
                )
                throw ApkUpAgentException.NotFound(msg)
            }
        val isCurrentlyInstalled = installedApps?.any {
            it.packageName == cleanPkg && !it.isWatchedOnly && it.versionCode >= 0L
        } == true
        if (candidate.isWatchedApp() || !isCurrentlyInstalled) {
            val msg = "Watchlist or uninstalled apps ($cleanPkg) cannot be installed via automation; open ApkUp to perform the initial installation manually."
            downloadCoordinator.recordAutomationFailure(
                packageName = cleanPkg,
                appName = candidate.name,
                status = "DENIED",
                message = msg,
                reason = com.apkup.data.ui.InstallFailureReason.INSTALL_BLOCKED,
                update = candidate
            )
            throw ApkUpAgentException.Denied(msg)
        }
        if (pairipProtectedChecker(cleanPkg)) {
            val msg = "Updates for $cleanPkg are protected by Google Play Integrity (Pairip) and must be installed via Google Play Store."
            downloadCoordinator.recordAutomationFailure(
                packageName = cleanPkg,
                appName = candidate.name,
                status = "DENIED",
                message = msg,
                reason = com.apkup.data.ui.InstallFailureReason.PLAY_INTEGRITY_PROTECTED,
                update = candidate
            )
            throw ApkUpAgentException.Denied(msg)
        }
        if (!candidate.isMeaningfulVersionUpgrade()) {
            val msg = "Cached candidate for $cleanPkg is not a valid upgrade."
            downloadCoordinator.recordAutomationFailure(
                packageName = cleanPkg,
                appName = candidate.name,
                status = "INVALID_ARGUMENT",
                message = msg,
                reason = com.apkup.data.ui.InstallFailureReason.VERSION_DOWNGRADE,
                update = candidate
            )
            throw ApkUpAgentException.InvalidArgument(msg)
        }
        val ignoredVersionIds = runCatching { prefs.ignoredVersions.get() }.getOrDefault(emptyList())
        val ignoredEntries = runCatching { prefs.readIgnoredVersionEntriesSafe() }.getOrDefault(emptyList())
        if (candidate.id in ignoredVersionIds || ignoredEntries.any {
                it.matchesUpdate(candidate.packageName, candidate.versionCode, candidate.version, candidate.id)
            }
        ) {
            val msg = "This update version for $cleanPkg is skipped by user preferences."
            downloadCoordinator.recordAutomationFailure(
                packageName = cleanPkg,
                appName = candidate.name,
                status = "DENIED",
                message = msg,
                reason = com.apkup.data.ui.InstallFailureReason.INSTALL_BLOCKED,
                update = candidate
            )
            throw ApkUpAgentException.Denied(msg)
        }

        val directApkMirror = runCatching { prefs.directApkMirrorDownloads.get() }.getOrDefault(false)
        if (!candidate.isDirectInstallable(directApkMirror)) {
            val msg = "This update requires interactive browser download; open ApkUp to continue."
            val fallbackUrl = (candidate.link as? com.apkup.data.ui.Link.Url)?.link
            downloadCoordinator.recordAutomationFailure(
                packageName = candidate.packageName,
                appName = candidate.name.ifBlank { candidate.packageName },
                status = "BROWSER_REQUIRED",
                message = msg,
                reason = com.apkup.data.ui.InstallFailureReason.GENERIC,
                update = candidate,
                fallbackUrl = fallbackUrl
            )
            return@withContext InstallRequestResult(
                packageName = candidate.packageName,
                appName = candidate.name.ifBlank { candidate.packageName },
                targetVersion = candidate.version,
                status = "BROWSER_REQUIRED",
                requiresUserConfirmation = true,
                message = msg
            )
        }

        val preflight = installPreflight.checkSingleInstall()
        if (!preflight.isReady) {
            val preflightReason = if (preflight is InstallPreflightResult.PermissionRequired) {
                com.apkup.data.ui.InstallFailureReason.INSTALL_PERMISSION_REQUIRED
            } else {
                com.apkup.data.ui.InstallFailureReason.INSTALL_BLOCKED
            }
            downloadCoordinator.recordAutomationFailure(
                packageName = cleanPkg,
                appName = candidate.name,
                status = "DENIED",
                message = preflight.message,
                reason = preflightReason,
                update = candidate
            )
            throw ApkUpAgentException.Denied(preflight.message)
        }
        val silentConfiguredOffline = preflight is InstallPreflightResult.ReadyWithUserConfirmation &&
            (preflight.silentInstallerConfiguredOffline ||
                runCatching { prefs.useShizukuInstaller.get() || prefs.useRootInstaller.get() }.getOrDefault(false))
        if (silentConfiguredOffline && playStoreOriginChecker(cleanPkg)) {
            val msg = "Configured silent installer (Shizuku or Root) is not ready. Updating Google Play app $cleanPkg via the standard installer would overwrite its Play Store origin."
            downloadCoordinator.recordAutomationFailure(
                packageName = cleanPkg,
                appName = candidate.name,
                status = "DENIED",
                message = msg,
                reason = com.apkup.data.ui.InstallFailureReason.PLAY_ORIGIN_FALLBACK_BLOCKED,
                update = candidate
            )
            throw ApkUpAgentException.Denied(msg)
        }

        downloadCoordinator.enqueue(candidate, saveOnly = false)
        val requiresConfirmation = preflight.requiresUserConfirmation
        InstallRequestResult(
            packageName = candidate.packageName,
            appName = candidate.name.ifBlank { candidate.packageName },
            targetVersion = candidate.version,
            status = "QUEUED",
            requiresUserConfirmation = requiresConfirmation,
            message = if (requiresConfirmation) {
                "Update download and integrity verification queued. Android will prompt for confirmation before installing."
            } else {
                "Update download, integrity verification, and background installation queued."
            }
        )
    }

    suspend fun openAppScreen(
        destination: String,
        packageName: String? = null
    ): ScreenNavigationResult = withContext(Dispatchers.IO) {
        policy.requireInteractiveAsk()
        val normalizedDestination = destination.trim().lowercase()
        if (normalizedDestination !in ALLOWED_DESTINATIONS) {
            throw ApkUpAgentException.InvalidArgument(
                "Destination must be one of: ${ALLOWED_DESTINATIONS.joinToString(", ")}."
            )
        }
        val cleanPackage = packageName?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanPackage != null && !ApkIntegrityVerifier.isValidPackageName(cleanPackage)) {
            throw ApkUpAgentException.InvalidArgument("Invalid Android package name: $cleanPackage")
        }
        val intent = pendingIntentFactory(normalizedDestination, cleanPackage)
        ScreenNavigationResult(
            destination = normalizedDestination,
            message = if (cleanPackage != null) {
                "Prepared link to ApkUp $normalizedDestination screen for $cleanPackage."
            } else {
                "Prepared link to ApkUp $normalizedDestination screen."
            },
            launchIntent = intent
        )
    }

    private fun AppUpdate.toPendingItem(directApkMirrorEnabled: Boolean): PendingUpdateItem = PendingUpdateItem(
        packageName = packageName,
        appName = name.ifBlank { packageName },
        installedVersion = oldVersion,
        availableVersion = version,
        sourceName = source.name,
        isDirectInstallable = isDirectInstallable(directApkMirrorEnabled),
        isWatchedOnly = isWatchedApp()
    )

    internal fun parseJournalFailureEntry(rawLine: String): UpdateFailureEntry? {
        val parts = rawLine.split(" | ", limit = 3)
        if (parts.size < 3) return null
        val timestamp = parts[0].trim()
        val tag = parts[1].trim()
        val message = parts[2].trim()
        val lower = message.lowercase()
        val lowerTag = tag.lowercase()
        val matchesFailure = FAILURE_KEYWORDS.any { it in lower || it in lowerTag }
        if (!matchesFailure) return null
        val sanitized = REDACTION_TOKEN_REGEX.replace(message, "[redacted]").take(280)
        return UpdateFailureEntry(timestamp = timestamp, tag = tag, summary = sanitized)
    }

    private fun normalizeLimit(raw: Int, default: Int, max: Int): Int =
        if (raw <= 0) default else raw.coerceIn(1, max)
}

internal fun List<AppUpdate>.filterVisibleUpdates(prefs: Prefs): List<AppUpdate> {
    val ignoredApps = runCatching { prefs.ignoredApps.get() }.getOrDefault(emptyList()).toHashSet()
    val ignoredVersions = runCatching { prefs.ignoredVersions.get() }.getOrDefault(emptyList()).toHashSet()
    val ignoredEntries = runCatching { prefs.readIgnoredVersionEntriesSafe() }.getOrDefault(emptyList())
    return filter { update ->
        update.packageName !in ignoredApps &&
            update.id !in ignoredVersions &&
            ignoredEntries.none {
                it.matchesUpdate(update.packageName, update.versionCode, update.version, update.id)
            }
    }
}
