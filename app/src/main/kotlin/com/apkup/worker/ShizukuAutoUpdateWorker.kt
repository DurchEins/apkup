package com.apkup.worker

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.apkup.appfunctions.AgentAutomationPolicy
import com.apkup.data.ui.ApkMirrorSource
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.AutoUpdateDeferMode
import com.apkup.data.ui.CodebergSource
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.GitLabSource
import com.apkup.data.ui.Link
import com.apkup.data.ui.UpdateCheckResult
import com.apkup.data.ui.UpdateInstallMode
import com.apkup.data.ui.isWatchedApp
import com.apkup.data.ui.selectNonApkMirrorDirectAlternative
import com.apkup.prefs.Prefs
import com.apkup.repository.ApkMirrorResolutionResult
import com.apkup.repository.ApkMirrorResolver
import com.apkup.repository.RepoMappingManager
import com.apkup.repository.UpdatesRepository
import com.apkup.util.ApkIntegrityException
import com.apkup.util.ApkIntegrityVerifier
import com.apkup.util.ApkSignatureCheckResult
import com.apkup.util.ApkSignatureVerifier
import com.apkup.util.ApkmExtractor
import com.apkup.util.AppJournal
import com.apkup.util.AutoUpdateAbortReason
import com.apkup.util.AutoUpdateNotifier
import com.apkup.util.DownloadStorageManager
import com.apkup.util.Downloader
import kotlinx.coroutines.withTimeoutOrNull
import com.apkup.util.InstallPart
import com.apkup.util.SessionInstaller
import com.apkup.util.UpdatesNotification
import com.apkup.util.buildUpdateHistoryEntry
import com.aurora.gplayapi.model.AppFile
import kotlinx.coroutines.CancellationException
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.File
import java.io.IOException

internal data class AutoUpdateExecutionSummary(
    val updatedPackages: List<String>,
    val manualRequiredPackages: List<String>,
    val shizukuWasReady: Boolean,
    val deferredPackages: List<String> = emptyList(),
    val remainingPackagesForContinuation: List<String> = emptyList(),
    val pairipSkippedPackages: List<String> = emptyList()
)

internal class ShizukuAutoUpdateRunner(
    private val storageBaseDir: File,
    private val prefs: Prefs,
    private val downloader: Downloader,
    private val apkMirrorResolver: ApkMirrorResolver,
    private val installer: SessionInstaller,
    private val notification: AutoUpdateNotifier,
    private val repoMappingManager: RepoMappingManager? = null,
    private val context: Context? = null,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val maxChunkDurationMs: Long = DEFAULT_MAX_CHUNK_DURATION_MS,
    private val activityDumpProvider: (String) -> String? = { sub -> installer.queryActivityDumpForDeferGuard(sub) },
    private val pairipProtectedChecker: (String, List<File>) -> Boolean = { pkg, staged ->
        (context != null && com.apkup.util.PlayIntegrityProtectionDetector.isInstalledAppPairipProtected(context, pkg)) ||
            com.apkup.util.PlayIntegrityProtectionDetector.hasPairipProtection(staged)
    },
    private val compatibilityCheckerOverride: ((File) -> com.apkup.util.ApkCompatibilityResult)? = null,
    private val rollbackBackupManager: com.apkup.util.RollbackBackupManager? = null
) {
    companion object {
        private const val TAG = "ShizukuAutoUpdateRunner"
        internal const val DEFAULT_MAX_CHUNK_DURATION_MS = 7L * 60_000L
    }

    suspend fun execute(
        updates: List<AppUpdate>,
        forceImmediate: Boolean = false,
        fromAutomation: Boolean = false
    ): AutoUpdateExecutionSummary {
        val installableUpdates = updates.filterNot {
            it.isWatchedApp() || prefs.isVersionMarkedIncompatible(it.packageName, it.versionCode)
        }
        if (installableUpdates.isEmpty()) {
            return AutoUpdateExecutionSummary(
                updatedPackages = emptyList(),
                manualRequiredPackages = emptyList(),
                shizukuWasReady = installer.isSilentInstallerReady()
            )
        }

        val installerConfigured = prefs.useShizukuInstaller.get() || prefs.useRootInstaller.get()
        val autoInstallAllowed = forceImmediate || prefs.autoInstallUpdates.get()
        val silentReady = installer.isSilentInstallerReady()
        if (!installerConfigured || !autoInstallAllowed || !silentReady) {
            runCatching {
                Log.i(
                    TAG,
                    "Silent auto-update skipped (configured=$installerConfigured, allowed=$autoInstallAllowed, forceImmediate=$forceImmediate, silentInstallerReady=$silentReady)"
                )
            }
            if (forceImmediate && (!installerConfigured || !silentReady)) {
                val abortReason = resolveInstallerAbortReason()
                notification.showAutoUpdateAbortedNotification(abortReason)
            } else {
                notification.showUpdateNotification(installableUpdates.size)
            }
            return AutoUpdateExecutionSummary(
                updatedPackages = emptyList(),
                manualRequiredPackages = installableUpdates.map { it.packageName },
                shizukuWasReady = false
            )
        }

        downloader.cleanupOrphanStagingFiles(storageBaseDir)

        val updatedAppNames = mutableListOf<String>()
        val manualRequiredAppNames = mutableListOf<String>()
        val pairipSkippedAppNames = mutableListOf<String>()
        val cloudflareBlockedAppNames = mutableListOf<String>()
        val updatedPackages = mutableSetOf<String>()
        val manualRequiredPackages = mutableListOf<String>()
        val pairipSkippedPackages = mutableListOf<String>()
        val deferredPackages = mutableListOf<String>()
        val remainingPackagesForContinuation = mutableListOf<String>()

        val startedAtMs = clockMs()
        var processedCount = 0
        val deferMode = if (!forceImmediate || fromAutomation) {
            prefs.readAutoUpdateDeferModeSafe()
        } else {
            AutoUpdateDeferMode.OFF
        }
        val appInUseSession = AppInUseGuard.SnapshotSession(
            queryDump = activityDumpProvider,
            clockMs = clockMs
        )

        for ((index, update) in installableUpdates.withIndex()) {
            if (processedCount > 0 && maxChunkDurationMs > 0L && (clockMs() - startedAtMs) >= maxChunkDurationMs) {
                remainingPackagesForContinuation += installableUpdates.drop(index).map { it.packageName }
                AppJournal.record(
                    "AutoUpdate",
                    "Batch chunk time budget reached after ${updatedPackages.size} installed (${remainingPackagesForContinuation.size} remaining); scheduling continuation."
                )
                break
            }
            processedCount++
            val appLabel = update.name.ifBlank { update.packageName }

            if (pairipProtectedChecker(update.packageName, emptyList())) {
                AppJournal.record(
                    "Security",
                    "Skipped background auto-update for ${update.packageName}: protected by Google Play Automatic Integrity Protection (Pairip). Update via Google Play Store."
                )
                pairipSkippedAppNames += appLabel
                pairipSkippedPackages += update.packageName
                continue
            }

            var effectiveUpdate = update
            var stagingDir = File(storageBaseDir, "download_staging_${effectiveUpdate.id}").apply { mkdirs() }

            if (effectiveUpdate.source == ApkMirrorSource) {
                val directDisabled = !prefs.directApkMirrorDownloads.get()
                val inCooldown = apkMirrorResolver.isAppInCooldown(
                    variantUrl = (effectiveUpdate.link as? Link.Url)?.link,
                    packageName = effectiveUpdate.packageName
                )
                if (directDisabled || inCooldown) {
                    val preFallback = effectiveUpdate.selectNonApkMirrorDirectAlternative { pkg, vc ->
                        prefs.isVersionMarkedIncompatible(pkg, vc)
                    }
                    if (preFallback != null) {
                        AppJournal.record(
                            "AutoUpdate",
                            "APKMirror unavailable/cooldown for ${effectiveUpdate.packageName}; switching silent auto-update to ${preFallback.source.name} v${preFallback.version}"
                        )
                        if (!downloader.hasReadyCachedApk(storageBaseDir, effectiveUpdate.id, effectiveUpdate.versionCode)) {
                            runCatching { stagingDir.deleteRecursively() }
                        }
                        effectiveUpdate = preFallback
                        stagingDir = File(storageBaseDir, "download_staging_${effectiveUpdate.id}").apply { mkdirs() }
                    } else {
                        if (!downloader.hasReadyCachedApk(storageBaseDir, effectiveUpdate.id, effectiveUpdate.versionCode)) {
                            runCatching { stagingDir.deleteRecursively() }
                        }
                        if (inCooldown && !directDisabled) {
                            cloudflareBlockedAppNames += appLabel
                        }
                        manualRequiredAppNames += appLabel
                        manualRequiredPackages += effectiveUpdate.packageName
                        continue
                    }
                }
            }

            try {
                val cachedFiles = downloader.getReadyStagingFiles(storageBaseDir, effectiveUpdate.id, effectiveUpdate.versionCode)
                    ?.takeIf { it.isNotEmpty() }
                val wasCached = cachedFiles != null
                val readyFiles = cachedFiles ?: run {
                    val downloaded = try {
                        downloadUpdateSilently(effectiveUpdate, stagingDir)
                    } catch (apkMirrorBlocked: ApkMirrorSilentBlockedException) {
                        val runtimeFallback = if (effectiveUpdate.source == ApkMirrorSource) {
                            effectiveUpdate.selectNonApkMirrorDirectAlternative { pkg, vc ->
                                prefs.isVersionMarkedIncompatible(pkg, vc)
                            }
                        } else null
                        if (runtimeFallback != null) {
                            AppJournal.record(
                                "AutoUpdate",
                                "APKMirror blocked during silent download for ${effectiveUpdate.packageName}; retrying via ${runtimeFallback.source.name} v${runtimeFallback.version}"
                            )
                            runCatching { stagingDir.deleteRecursively() }
                            effectiveUpdate = runtimeFallback
                            stagingDir = File(storageBaseDir, "download_staging_${effectiveUpdate.id}").apply { mkdirs() }
                            downloadUpdateSilently(effectiveUpdate, stagingDir)
                        } else {
                            if (apkMirrorBlocked.isCloudflare) {
                                cloudflareBlockedAppNames += appLabel
                            }
                            throw apkMirrorBlocked
                        }
                    }
                    if (downloaded.isEmpty()) {
                        throw IOException("No APK files downloaded for ${effectiveUpdate.packageName}")
                    }
                    downloaded
                }

                val expectedSha256 = if (readyFiles.size == 1) {
                    (effectiveUpdate.link as? Link.Url)?.expectedSha256
                } else {
                    null
                }
                ApkIntegrityVerifier.verifyStagedApkFiles(
                    context = context,
                    expectedPackageName = effectiveUpdate.packageName,
                    stagedFiles = readyFiles.map { it to expectedSha256 }
                )
                if (!wasCached) {
                    downloader.markStagingReady(stagingDir, effectiveUpdate.versionCode)
                }

                if (pairipProtectedChecker(update.packageName, readyFiles)) {
                    AppJournal.record(
                        "Security",
                        "Skipped background auto-update for ${update.packageName}: downloaded APK contains Google Play Automatic Integrity Protection (Pairip). Update via Google Play Store."
                    )
                    runCatching { stagingDir.deleteRecursively() }
                    pairipSkippedAppNames += appLabel
                    pairipSkippedPackages += update.packageName
                    continue
                }

                val compatTarget = if (readyFiles.size == 1) readyFiles.first() else stagingDir
                val compat = compatibilityCheckerOverride?.invoke(compatTarget)
                    ?: context?.let {
                        com.apkup.util.ApkCompatibilityChecker.checkStagedTarget(
                            context = it,
                            target = compatTarget
                        )
                    }
                if (compat != null && !compat.isCompatible) {
                    if (compat.isPermanentDeviceIncompatibility) {
                        prefs.markVersionIncompatible(update.packageName, update.versionCode)
                    }
                    val isUnreadableArchive =
                        compat.failureReason == com.apkup.util.ApkCompatibilityResult.FailureReason.UNREADABLE_ARCHIVE
                    AppJournal.record(
                        if (isUnreadableArchive) "Security" else "Compatibility",
                        if (isUnreadableArchive) {
                            "Auto-update skipped unreadable APK archive for ${update.packageName} v${update.version}: ${compat.failureReason}"
                        } else {
                            "Auto-update blocked incompatible APK for ${update.packageName} v${update.version}: ${compat.failureReason}"
                        }
                    )
                    runCatching { stagingDir.deleteRecursively() }
                    continue
                }

                if (context != null) {
                    val sigCheck = ApkSignatureVerifier.verifyApkFilesAgainstInstalled(
                        context = context,
                        packageName = update.packageName,
                        apkFiles = readyFiles
                    )
                    if (sigCheck is ApkSignatureCheckResult.Mismatch) {
                        runCatching {
                            Log.w(TAG, "Skipping auto-update for ${update.packageName}: APK signature mismatch")
                        }
                        runCatching { stagingDir.deleteRecursively() }
                        if (update.source == GitHubSource || update.source == GitLabSource || update.source == CodebergSource) {
                            val binding = repoMappingManager?.getBinding(update.packageName)
                                ?: (update.link as? Link.Url)?.link?.let { repoMappingManager?.parseRepoUrl(it) }
                            if (binding != null) {
                                repoMappingManager?.markSignatureIncompatible(
                                    update.packageName,
                                    binding,
                                    sigCheck.installedSignersSha256.firstOrNull()
                                )
                            }
                        }
                        continue
                    }
                }

                val parts = readyFiles.map { file ->
                    InstallPart(
                        name = file.name,
                        sizeBytes = file.length(),
                        expectedSha256 = expectedSha256,
                        backingFile = file,
                        openStream = { file.inputStream() }
                    )
                }
                if (deferMode != AutoUpdateDeferMode.OFF &&
                    appInUseSession.isPackageInUse(update.packageName, deferMode)
                ) {
                    // Keep verified .ready APK in persistent 24h storage so deferred retry installs immediately once closed
                    deferredPackages += update.packageName
                    AppJournal.record(
                        "AutoUpdate",
                        "Deferred ${update.packageName} v${update.version}: app is currently in use (mode=$deferMode)"
                    )
                    continue
                }
                val activeRollbackManager = rollbackBackupManager ?: context?.let { com.apkup.util.RollbackBackupManager(it) }
                if (activeRollbackManager != null && prefs.enableRollbackBackups.get()) {
                    val maxBudgetBytes = com.apkup.util.RollbackBackupManager.budgetMbToBytes(
                        prefs.rollbackMaxBudgetMb.get()
                    )
                    val maxAgeDays = com.apkup.util.RollbackBackupManager.normalizeMaxAgeDays(
                        prefs.rollbackMaxAgeDays.get()
                    )
                    activeRollbackManager
                        .backupInstalledPackageBeforeUpdate(
                            packageName = update.packageName,
                            maxTotalBytes = maxBudgetBytes,
                            maxAgeDays = maxAgeDays
                        )
                }
                prefs.recordOriginalInstallOriginIfAbsent(effectiveUpdate.packageName, effectiveUpdate.installOrigin)
                val installed = installer.installPartsSilently(effectiveUpdate.id, effectiveUpdate.packageName, parts)
                if (installed) {
                    runCatching { stagingDir.deleteRecursively() }
                    val repoBinding = repoMappingManager?.getBinding(effectiveUpdate.packageName)
                        ?: prefs.readCustomRepoBindingsSafe()[effectiveUpdate.packageName]
                    val installMode = if (installer.isShizukuReady()) {
                        UpdateInstallMode.AUTO_SHIZUKU
                    } else {
                        UpdateInstallMode.AUTO_ROOT
                    }
                    prefs.recordUpdateHistory(
                        buildUpdateHistoryEntry(
                            update = effectiveUpdate,
                            installMode = installMode,
                            repoBinding = repoBinding
                        )
                    )
                    updatedAppNames += appLabel
                    updatedPackages += effectiveUpdate.packageName
                    pruneUpdatedAppsFromSnapshot(setOf(effectiveUpdate.packageName))
                } else {
                    // Preserve downloaded .ready APK files in persistent 24h storage for instant manual retry
                    manualRequiredAppNames += appLabel
                    manualRequiredPackages += update.packageName
                }
            } catch (cancellation: CancellationException) {
                if (!downloader.hasReadyCachedApk(storageBaseDir, update.id, update.versionCode)) {
                    runCatching { stagingDir.deleteRecursively() }
                }
                throw cancellation
            } catch (integrityErr: ApkIntegrityException) {
                runCatching {
                    Log.w(TAG, "Skipping auto-update for ${update.packageName}: APK integrity failed (${integrityErr.reason}): ${integrityErr.message}")
                }
                AppJournal.record(
                    "Security",
                    "Auto-update APK integrity failed for ${update.packageName} v${update.version} (${update.source.name}, reason=${integrityErr.reason}): ${integrityErr.message.orEmpty()}"
                )
                runCatching { stagingDir.deleteRecursively() }
                if (integrityErr.reason == ApkIntegrityException.Reason.SIGNATURE_MISMATCH) {
                    val installedSha = context?.let { ApkSignatureVerifier.getInstalledPrimarySha256(it, update.packageName) }
                    if (update.source == GitHubSource || update.source == GitLabSource || update.source == CodebergSource) {
                        val binding = repoMappingManager?.getBinding(update.packageName)
                            ?: (update.link as? Link.Url)?.link?.let { repoMappingManager?.parseRepoUrl(it) }
                        if (binding != null) {
                            repoMappingManager?.markSignatureIncompatible(
                                update.packageName,
                                binding,
                                installedSha
                            )
                        }
                    }
                }
                continue
            } catch (error: Throwable) {
                runCatching {
                    Log.w(TAG, "Background auto-update failed for ${update.packageName}: ${error.message}")
                }
                if (!downloader.hasReadyCachedApk(storageBaseDir, update.id, update.versionCode)) {
                    runCatching { stagingDir.deleteRecursively() }
                }
                manualRequiredAppNames += appLabel
                manualRequiredPackages += update.packageName
            }
        }

        if (updatedPackages.isNotEmpty() || manualRequiredAppNames.isNotEmpty() || pairipSkippedAppNames.isNotEmpty() || cloudflareBlockedAppNames.isNotEmpty()) {
            notification.showAutoUpdateSummaryNotification(
                updatedAppNames = updatedAppNames,
                manualRequiredAppNames = manualRequiredAppNames,
                manualRequiredPackageNames = manualRequiredPackages,
                pairipSkippedAppNames = pairipSkippedAppNames,
                cloudflareBlockedAppNames = cloudflareBlockedAppNames
            )
        }

        return AutoUpdateExecutionSummary(
            updatedPackages = updatedPackages.toList(),
            manualRequiredPackages = manualRequiredPackages,
            shizukuWasReady = true,
            deferredPackages = deferredPackages.toList(),
            remainingPackagesForContinuation = remainingPackagesForContinuation.toList(),
            pairipSkippedPackages = pairipSkippedPackages.toList()
        )
    }

    private fun resolveInstallerAbortReason(): AutoUpdateAbortReason {
        if (prefs.useShizukuInstaller.get()) {
            val status = installer.getShizukuSetupStatus()
            return if (!status.isBinderRunning) {
                AutoUpdateAbortReason.SHIZUKU_NOT_RUNNING
            } else if (!status.isPermissionGranted) {
                AutoUpdateAbortReason.SHIZUKU_PERMISSION_MISSING
            } else if (prefs.useRootInstaller.get()) {
                AutoUpdateAbortReason.ROOT_UNAVAILABLE
            } else {
                AutoUpdateAbortReason.SHIZUKU_NOT_RUNNING
            }
        }
        if (prefs.useRootInstaller.get()) {
            return AutoUpdateAbortReason.ROOT_UNAVAILABLE
        }
        return AutoUpdateAbortReason.SHIZUKU_NOT_RUNNING
    }

    private fun pruneUpdatedAppsFromSnapshot(updatedPackages: Set<String>) {
        prefs.pruneCachedSnapshotPackages(updatedPackages)
    }

    private suspend fun downloadUpdateSilently(
        update: AppUpdate,
        stagingDir: File
    ): List<File> {
        val callTag = "auto_update_${update.id}"
        return when (val link = update.link) {
            Link.Empty -> throw IOException("Empty download link for ${update.packageName}")
            is Link.Play -> {
                val playFiles = link.getInstallFiles()
                if (playFiles.isEmpty()) {
                    throw IOException("No Play Store APK files returned for ${update.packageName}")
                }
                val sortedFiles = playFiles.sortedWith(
                    compareByDescending<AppFile> { it.type == AppFile.Type.BASE }
                        .thenBy { it.name }
                )
                sortedFiles.mapIndexed { index, playFile ->
                    val partName = if (playFile.type == AppFile.Type.BASE) {
                        "base.apk"
                    } else {
                        ApkIntegrityVerifier.sanitizePartFileName(playFile.name, index.coerceAtLeast(1))
                    }
                    val targetFile = File(stagingDir, partName)
                    val ok = downloader.downloadToFile(playFile.url, targetFile, callTag)
                    if (!ok || targetFile.length() <= 0L) {
                        throw IOException("Failed downloading Play split ${playFile.name} for ${update.packageName}")
                    }
                    targetFile
                }
            }
            is Link.Url -> {
                if (link.link.isBlank()) {
                    throw IOException("Blank download URL for ${update.packageName}")
                }
                if (update.source == ApkMirrorSource) {
                    when (val resolution = apkMirrorResolver.resolveDirectDownload(link.link, callTag, update.packageName)) {
                        is ApkMirrorResolutionResult.CloudflareBlocked -> {
                            throw ApkMirrorSilentBlockedException(
                                isCloudflare = true,
                                message = "APKMirror Cloudflare challenge blocked silent download for ${update.packageName}"
                            )
                        }
                        is ApkMirrorResolutionResult.Failed -> {
                            throw ApkMirrorSilentBlockedException(
                                isCloudflare = false,
                                message = "APKMirror resolution failed for ${update.packageName}: ${resolution.error}"
                            )
                        }
                        is ApkMirrorResolutionResult.Success -> {
                            val isApkmHint = resolution.isApkm || resolution.filename.endsWith(".apkm", ignoreCase = true)
                            val tempPayload = File(stagingDir, if (isApkmHint) "bundle.apkm" else "download.bin")
                            val ok = downloader.downloadToFile(
                                url = resolution.directUrl,
                                targetFile = tempPayload,
                                callTag = callTag
                            )
                            if (!ok || tempPayload.length() <= 0L) {
                                throw IOException("Failed downloading APKMirror payload for ${update.packageName}")
                            }
                            (update.link as? Link.Url)?.expectedSha256?.takeIf { it.isNotBlank() }?.let { expectedBundleSha ->
                                try {
                                    ApkIntegrityVerifier.verifyFileSha256(tempPayload, expectedBundleSha)
                                } catch (t: Throwable) {
                                    tempPayload.delete()
                                    throw t
                                }
                            }
                            if (ApkmExtractor.isApkmArchive(tempPayload)) {
                                val extractedFiles = ApkmExtractor.extractApkm(tempPayload, stagingDir)
                                tempPayload.delete()
                                extractedFiles
                            } else {
                                val baseApk = File(stagingDir, "base.apk")
                                if (tempPayload != baseApk) {
                                    if (baseApk.exists()) baseApk.delete()
                                    tempPayload.renameTo(baseApk)
                                }
                                listOf(baseApk)
                            }
                        }
                    }
                } else {
                    val targetFile = File(stagingDir, "base.apk")
                    val ok = downloader.downloadToFile(
                        url = link.link,
                        targetFile = targetFile,
                        callTag = callTag
                    )
                    if (!ok || targetFile.length() <= 0L) {
                        throw IOException("Failed downloading APK URL for ${update.packageName}")
                    }
                    listOf(targetFile)
                }
            }
        }
    }

    private class ApkMirrorSilentBlockedException(
        val isCloudflare: Boolean,
        message: String
    ) : IOException(message)
}

class ShizukuAutoUpdateWorker(
    context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams), KoinComponent {

    internal enum class BatchInstallPreflight {
        PROCEED,
        SKIP_SUCCESS,
        FAIL_POLICY_DISABLED,
        FAIL_NO_SILENT_INSTALLER
    }

    internal sealed class FollowUpSchedule {
        data object None : FollowUpSchedule()
        data class Continuation(val nextChunk: Int) : FollowUpSchedule()
        data class DeferredRetry(val nextAttempt: Int, val delayMinutes: Int) : FollowUpSchedule()
    }

    companion object {
        const val WORK_NAME = "ShizukuAutoUpdateWorker"
        const val KEY_FORCE_IMMEDIATE = "force_immediate"
        const val KEY_FROM_AUTOMATION = "from_automation"
        const val KEY_CONTINUATION_CHUNK = "continuation_chunk"
        const val KEY_DEFERRED_RETRY_ATTEMPT = "deferred_retry_attempt"
        const val KEY_SKIP_PACKAGES = "skip_packages"
        const val KEY_HAD_DEFERRED = "had_deferred"
        internal const val MAX_CONTINUATION_CHUNKS = 8
        internal const val MAX_DEFERRED_RETRIES = 6
        internal const val CONTINUATION_DELAY_SECONDS = 15L
        internal const val DEFERRED_RETRY_DELAY_MINUTES = 10

        internal fun decideFollowUpSchedule(
            summary: AutoUpdateExecutionSummary,
            continuationChunk: Int,
            deferredRetryAttempt: Int,
            hadPriorDeferred: Boolean = false
        ): FollowUpSchedule {
            if (!summary.shizukuWasReady) {
                return FollowUpSchedule.None
            }
            if (summary.remainingPackagesForContinuation.isNotEmpty() && continuationChunk < MAX_CONTINUATION_CHUNKS) {
                return FollowUpSchedule.Continuation(nextChunk = continuationChunk + 1)
            }
            if ((summary.deferredPackages.isNotEmpty() || hadPriorDeferred) && deferredRetryAttempt < MAX_DEFERRED_RETRIES) {
                return FollowUpSchedule.DeferredRetry(
                    nextAttempt = deferredRetryAttempt + 1,
                    delayMinutes = DEFERRED_RETRY_DELAY_MINUTES
                )
            }
            return FollowUpSchedule.None
        }

        internal fun buildFollowUpWorkRequest(
            followUp: FollowUpSchedule,
            summary: AutoUpdateExecutionSummary,
            wifiOnly: Boolean,
            chargingOnly: Boolean,
            forceImmediate: Boolean = false,
            fromAutomation: Boolean = false,
            deferredRetryAttempt: Int = 0,
            skipPackages: Set<String> = emptySet(),
            hadPriorDeferred: Boolean = false
        ): OneTimeWorkRequest? = when (followUp) {
            is FollowUpSchedule.Continuation -> {
                val nextSkipPackages = (
                    skipPackages +
                        summary.manualRequiredPackages +
                        summary.deferredPackages +
                        summary.pairipSkippedPackages
                    ).toTypedArray()
                val nextHadDeferred = hadPriorDeferred || summary.deferredPackages.isNotEmpty()
                val nextInput = androidx.work.workDataOf(
                    KEY_FORCE_IMMEDIATE to forceImmediate,
                    KEY_FROM_AUTOMATION to fromAutomation,
                    KEY_CONTINUATION_CHUNK to followUp.nextChunk,
                    KEY_DEFERRED_RETRY_ATTEMPT to deferredRetryAttempt,
                    KEY_SKIP_PACKAGES to nextSkipPackages,
                    KEY_HAD_DEFERRED to nextHadDeferred
                )
                OneTimeWorkRequestBuilder<ShizukuAutoUpdateWorker>()
                    .setInputData(nextInput)
                    .setInitialDelay(CONTINUATION_DELAY_SECONDS, java.util.concurrent.TimeUnit.SECONDS)
                    .apply {
                        if (!forceImmediate) {
                            setConstraints(
                                buildWorkConstraints(
                                    wifiOnly = wifiOnly,
                                    chargingOnly = chargingOnly
                                )
                            )
                        }
                    }
                    .build()
            }
            is FollowUpSchedule.DeferredRetry -> {
                val nextInput = androidx.work.workDataOf(
                    KEY_FORCE_IMMEDIATE to forceImmediate,
                    KEY_FROM_AUTOMATION to fromAutomation,
                    KEY_CONTINUATION_CHUNK to 0,
                    KEY_DEFERRED_RETRY_ATTEMPT to followUp.nextAttempt
                )
                OneTimeWorkRequestBuilder<ShizukuAutoUpdateWorker>()
                    .setInputData(nextInput)
                    .setConstraints(
                        buildWorkConstraints(
                            wifiOnly = wifiOnly,
                            chargingOnly = chargingOnly
                        )
                    )
                    .setInitialDelay(followUp.delayMinutes.toLong(), java.util.concurrent.TimeUnit.MINUTES)
                    .build()
            }
            FollowUpSchedule.None -> null
        }

        internal fun enqueueFollowUp(
            workManager: WorkManager,
            summary: AutoUpdateExecutionSummary,
            wifiOnly: Boolean,
            chargingOnly: Boolean,
            continuationChunk: Int = 0,
            deferredRetryAttempt: Int = 0,
            forceImmediate: Boolean = false,
            fromAutomation: Boolean = false,
            skipPackages: Set<String> = emptySet(),
            hadPriorDeferred: Boolean = false
        ): FollowUpSchedule = enqueueFollowUp(
            summary = summary,
            wifiOnly = wifiOnly,
            chargingOnly = chargingOnly,
            continuationChunk = continuationChunk,
            deferredRetryAttempt = deferredRetryAttempt,
            forceImmediate = forceImmediate,
            fromAutomation = fromAutomation,
            skipPackages = skipPackages,
            hadPriorDeferred = hadPriorDeferred,
            enqueueWork = { workName, policy, request ->
                workManager.enqueueUniqueWork(workName, policy, request)
            }
        )

        internal fun enqueueFollowUp(
            summary: AutoUpdateExecutionSummary,
            wifiOnly: Boolean,
            chargingOnly: Boolean,
            continuationChunk: Int = 0,
            deferredRetryAttempt: Int = 0,
            forceImmediate: Boolean = false,
            fromAutomation: Boolean = false,
            skipPackages: Set<String> = emptySet(),
            hadPriorDeferred: Boolean = false,
            enqueueWork: (workName: String, policy: ExistingWorkPolicy, request: OneTimeWorkRequest) -> Unit
        ): FollowUpSchedule {
            val followUp = decideFollowUpSchedule(
                summary = summary,
                continuationChunk = continuationChunk,
                deferredRetryAttempt = deferredRetryAttempt,
                hadPriorDeferred = hadPriorDeferred
            )
            val request = buildFollowUpWorkRequest(
                followUp = followUp,
                summary = summary,
                wifiOnly = wifiOnly,
                chargingOnly = chargingOnly,
                forceImmediate = forceImmediate,
                fromAutomation = fromAutomation,
                deferredRetryAttempt = deferredRetryAttempt,
                skipPackages = skipPackages,
                hadPriorDeferred = hadPriorDeferred
            ) ?: return FollowUpSchedule.None

            enqueueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request)

            when (followUp) {
                is FollowUpSchedule.Continuation -> AppJournal.record(
                    "AutoUpdate",
                    "Scheduled continuation chunk #${followUp.nextChunk} in ${CONTINUATION_DELAY_SECONDS}s for ${summary.remainingPackagesForContinuation.size} remaining app(s)."
                )
                is FollowUpSchedule.DeferredRetry -> {
                    val deferredDetail = if (summary.deferredPackages.isNotEmpty()) {
                        "${summary.deferredPackages.size} deferred app(s)"
                    } else {
                        "previously deferred app(s)"
                    }
                    AppJournal.record(
                        "AutoUpdate",
                        "Scheduled deferred retry #${followUp.nextAttempt} in ${followUp.delayMinutes}m for $deferredDetail."
                    )
                }
                FollowUpSchedule.None -> Unit
            }
            return followUp
        }

        internal fun evaluateBatchInstallPreflight(
            fromAutomation: Boolean,
            isInstallOnCommandAllowed: Boolean,
            isSilentInstallerConfigured: Boolean
        ): BatchInstallPreflight {
            if (fromAutomation && !isInstallOnCommandAllowed) {
                return BatchInstallPreflight.FAIL_POLICY_DISABLED
            }
            if (!isSilentInstallerConfigured) {
                return if (fromAutomation) {
                    BatchInstallPreflight.FAIL_NO_SILENT_INSTALLER
                } else {
                    BatchInstallPreflight.SKIP_SUCCESS
                }
            }
            return BatchInstallPreflight.PROCEED
        }

        fun enqueue(
            workManager: WorkManager,
            wifiOnly: Boolean,
            chargingOnly: Boolean,
            initialDelayMinutes: Int = 0
        ) {
            val constraints = buildWorkConstraints(wifiOnly = wifiOnly, chargingOnly = chargingOnly)
            val builder = OneTimeWorkRequestBuilder<ShizukuAutoUpdateWorker>()
                .setConstraints(constraints)
            if (initialDelayMinutes > 0) {
                builder.setInitialDelay(
                    initialDelayMinutes * 60_000L + 30_000L,
                    java.util.concurrent.TimeUnit.MILLISECONDS
                )
            }
            workManager.enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, builder.build())
        }

        fun cancel(workManager: WorkManager) {
            workManager.cancelUniqueWork(WORK_NAME)
        }

        internal fun buildWorkConstraints(
            wifiOnly: Boolean,
            chargingOnly: Boolean
        ): Constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresCharging(chargingOnly)
            .setRequiresBatteryNotLow(!chargingOnly)
            .build()
    }

    private val prefs: Prefs by inject()
    private val agentAutomationPolicy: AgentAutomationPolicy by inject()
    private val updatesRepository: UpdatesRepository by inject()
    private val downloader: Downloader by inject()
    private val apkMirrorResolver: ApkMirrorResolver by inject()
    private val installer: SessionInstaller by inject()
    private val notification: UpdatesNotification by inject()
    private val repoMappingManager: RepoMappingManager by inject()
    private val rollbackBackupManager: com.apkup.util.RollbackBackupManager by inject()

    override suspend fun doWork(): Result {
        val forceImmediate = inputData.getBoolean(KEY_FORCE_IMMEDIATE, false)
        val fromAutomation = inputData.getBoolean(KEY_FROM_AUTOMATION, false)
        val continuationChunk = inputData.getInt(KEY_CONTINUATION_CHUNK, 0).coerceAtLeast(0)
        val deferredRetryAttempt = inputData.getInt(KEY_DEFERRED_RETRY_ATTEMPT, 0).coerceAtLeast(0)
        val skipPackages = inputData.getStringArray(KEY_SKIP_PACKAGES)?.toSet().orEmpty()
        val hadPriorDeferred = inputData.getBoolean(KEY_HAD_DEFERRED, false)
        when (
            evaluateBatchInstallPreflight(
                fromAutomation = fromAutomation,
                isInstallOnCommandAllowed = if (fromAutomation) agentAutomationPolicy.isBroadcastInstallOnCommandAllowed() else true,
                isSilentInstallerConfigured = prefs.useShizukuInstaller.get() || prefs.useRootInstaller.get()
            )
        ) {
            BatchInstallPreflight.FAIL_POLICY_DISABLED -> {
                Log.i("ShizukuAutoUpdateWorker", "Skipped automation batch install: policy disabled.")
                return Result.failure()
            }
            BatchInstallPreflight.FAIL_NO_SILENT_INSTALLER -> {
                Log.i("ShizukuAutoUpdateWorker", "Skipped automation batch install: no silent installer enabled.")
                return Result.failure()
            }
            BatchInstallPreflight.SKIP_SUCCESS -> return Result.success()
            BatchInstallPreflight.PROCEED -> Unit
        }
        if (!forceImmediate && !prefs.autoInstallUpdates.get()) {
            return Result.success()
        }
        if (!forceImmediate && !prefs.isUpdateWindowAllowedNow()) {
            val delayMins = prefs.minutesUntilNextUpdateWindow()
            if (delayMins > 0) {
                enqueue(
                    workManager = WorkManager.getInstance(applicationContext),
                    wifiOnly = prefs.autoInstallWifiOnly.get(),
                    chargingOnly = prefs.autoInstallChargingOnly.get(),
                    initialDelayMinutes = delayMins
                )
            }
            return Result.success()
        }

        val installedAppsResult = updatesRepository.getInstalledApps()
        val installedApps = installedAppsResult.getOrNull()
        val cachedCheckResult = updatesRepository.restoreCachedResult(installedApps)?.second

        val resolvedResult: UpdateCheckResult<AppUpdate> = if (cachedCheckResult != null && cachedCheckResult.updates.isNotEmpty()) {
            cachedCheckResult
        } else {
            var freshResult: UpdateCheckResult<AppUpdate>? = null
            withTimeoutOrNull(90_000L) {
                updatesRepository.updates(installedAppsResult.takeIf { it.isSuccess }).collect { emission ->
                    if (!emission.isChecking) {
                        freshResult = emission
                    }
                }
            }
            freshResult ?: return if (runAttemptCount < 3) Result.retry() else Result.failure()
        }

        val versionsFilterActive = prefs.ignoreVersionsFilterActive.get()
        val notifiableUpdates = filterNotifiableUpdates(
            result = resolvedResult,
            ignoredVersionIds = if (versionsFilterActive) prefs.ignoredVersions.get() else emptyList(),
            ignoredPackages = if (prefs.ignoreAppsFilterActive.get()) prefs.ignoredApps.get() else emptyList(),
            ignoredVersionEntries = if (versionsFilterActive) prefs.readIgnoredVersionEntriesSafe() else emptyList()
        ).filterNot {
            it.packageName in skipPackages || prefs.isUpdateSnoozed(it.packageName, it.versionCode, it.version)
        }
        if (notifiableUpdates.isEmpty()) {
            if (hadPriorDeferred) {
                enqueueFollowUp(
                    workManager = WorkManager.getInstance(applicationContext),
                    summary = AutoUpdateExecutionSummary(
                        updatedPackages = emptyList(),
                        manualRequiredPackages = emptyList(),
                        shizukuWasReady = true
                    ),
                    wifiOnly = prefs.autoInstallWifiOnly.get(),
                    chargingOnly = prefs.autoInstallChargingOnly.get(),
                    continuationChunk = 0,
                    deferredRetryAttempt = deferredRetryAttempt,
                    forceImmediate = forceImmediate,
                    fromAutomation = fromAutomation,
                    hadPriorDeferred = true
                )
            }
            return Result.success()
        }

        val storageDir = DownloadStorageManager.getDownloadDir(applicationContext)
        val safetyStatus = com.apkup.util.checkBatchSafetyStatus(applicationContext, storageDir)
        if (safetyStatus.hasAnyWarning) {
            Log.i(
                "ShizukuAutoUpdateWorker",
                "Pausing background auto-update due to safety guard (battery=${safetyStatus.batteryPercent}%, charging=${safetyStatus.isCharging}, freeBytes=${safetyStatus.freeStorageBytes})"
            )
            if (forceImmediate) {
                val reason = if (safetyStatus.isLowBattery && !safetyStatus.isCharging) {
                    AutoUpdateAbortReason.LOW_BATTERY
                } else {
                    AutoUpdateAbortReason.LOW_STORAGE
                }
                notification.showAutoUpdateAbortedNotification(reason)
                return Result.failure()
            }
            return Result.retry()
        }

        val runner = ShizukuAutoUpdateRunner(
            storageBaseDir = storageDir,
            prefs = prefs,
            downloader = downloader,
            apkMirrorResolver = apkMirrorResolver,
            installer = installer,
            notification = notification,
            repoMappingManager = repoMappingManager,
            context = applicationContext,
            rollbackBackupManager = rollbackBackupManager
        )
        val summary = runner.execute(
            updates = notifiableUpdates,
            forceImmediate = forceImmediate,
            fromAutomation = fromAutomation
        )
        com.apkup.widget.UpdatesWidgetProvider.notifyWidgetDataChanged(applicationContext, isChecking = false)

        enqueueFollowUp(
            workManager = WorkManager.getInstance(applicationContext),
            summary = summary,
            wifiOnly = prefs.autoInstallWifiOnly.get(),
            chargingOnly = prefs.autoInstallChargingOnly.get(),
            continuationChunk = continuationChunk,
            deferredRetryAttempt = deferredRetryAttempt,
            forceImmediate = forceImmediate,
            fromAutomation = fromAutomation,
            skipPackages = skipPackages,
            hadPriorDeferred = hadPriorDeferred
        )

        return Result.success()
    }
}

internal fun isUnmeteredWifiOrEthernet(context: Context): Boolean = runCatching {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
    val network = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(network) ?: return false
    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
}.getOrDefault(false)

internal fun isAnyNetworkConnected(context: Context): Boolean = runCatching {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
    val network = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(network) ?: return false
    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}.getOrDefault(false)

internal fun isDeviceCharging(context: Context): Boolean = runCatching {
    val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
    if (bm != null && bm.isCharging) return true
    val batteryStatus = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val status = batteryStatus?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
    val plugged = batteryStatus?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
    status == BatteryManager.BATTERY_STATUS_CHARGING ||
        status == BatteryManager.BATTERY_STATUS_FULL ||
        plugged != 0
}.getOrDefault(false)

internal fun isBatteryNotLow(context: Context): Boolean = runCatching {
    val batteryStatus = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return true
    val level = batteryStatus.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = batteryStatus.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    if (level >= 0 && scale > 0) {
        (level * 100) / scale > 15
    } else {
        true
    }
}.getOrDefault(true)

internal fun areAutoInstallConstraintsMet(
    context: Context,
    wifiOnly: Boolean,
    chargingOnly: Boolean
): Boolean {
    if (wifiOnly) {
        if (!isUnmeteredWifiOrEthernet(context)) return false
    } else {
        if (!isAnyNetworkConnected(context)) return false
    }
    if (chargingOnly) {
        if (!isDeviceCharging(context)) return false
    } else {
        if (!isBatteryNotLow(context)) return false
    }
    return true
}
