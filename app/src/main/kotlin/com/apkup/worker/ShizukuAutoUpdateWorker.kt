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
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.Link
import com.apkup.data.ui.UpdateCheckResult
import com.apkup.data.ui.UpdateInstallMode
import com.apkup.data.ui.classifyThrowableFailureReason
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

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
        if (staged.isEmpty()) {
            context != null && com.apkup.util.PlayIntegrityProtectionDetector.isInstalledAppPairipProtected(context, pkg)
        } else {
            com.apkup.util.PlayIntegrityProtectionDetector.hasPairipProtection(staged)
        }
    },
    private val compatibilityCheckerOverride: ((File) -> com.apkup.util.ApkCompatibilityResult)? = null,
    private val rollbackBackupManager: com.apkup.util.RollbackBackupManager? = null,
    private val failureStore: UpdateFailureStore? = null,
    private val maxPrefetchAhead: Int = DEFAULT_MAX_PREFETCH_AHEAD,
    private val preDownloadRangeProbeOverride: (suspend (String) -> com.apkup.data.starred.RemoteApkMetadata?)? = null,
    private val deviceSdkIntProvider: () -> Int = { android.os.Build.VERSION.SDK_INT },
    private val deviceSupportedAbisProvider: () -> List<String> = { android.os.Build.SUPPORTED_ABIS?.toList().orEmpty() }
) {
    companion object {
        private const val TAG = "ShizukuAutoUpdateRunner"
        internal const val DEFAULT_MAX_CHUNK_DURATION_MS = 7L * 60_000L
        internal const val DEFAULT_MAX_PREFETCH_AHEAD = 2
        private val executionMutex = Mutex()
    }

    private class ForegroundStagingLeaseConflictException : Exception()

    private sealed class PreparedAutoUpdate {
        abstract val index: Int

        data class Ready(
            override val index: Int,
            val originalUpdate: AppUpdate,
            val effectiveUpdate: AppUpdate,
            val appLabel: String,
            val stagingDir: File,
            val readyFiles: List<File>,
            val expectedSha256: String?,
            val verifiedBundle: com.apkup.util.VerifiedApkBundle? = null
        ) : PreparedAutoUpdate() {
            private val leaseReleased = AtomicBoolean(false)

            fun releaseLeaseOnce() {
                if (leaseReleased.compareAndSet(false, true)) {
                    DownloadStorageManager.releaseStagingLease(effectiveUpdate.id)
                }
            }
        }

        data class PairipSkipped(
            override val index: Int,
            val update: AppUpdate,
            val appLabel: String
        ) : PreparedAutoUpdate()

        data class ManualRequired(
            override val index: Int,
            val update: AppUpdate,
            val appLabel: String,
            val isCloudflareBlocked: Boolean = false
        ) : PreparedAutoUpdate()

        data class Skipped(
            override val index: Int
        ) : PreparedAutoUpdate()
    }

    private suspend fun probePreDownloadCompatibility(
        update: AppUpdate
    ): com.apkup.util.ApkCompatibilityResult? {
        if (update.source != GitHubSource && update.source != GitLabSource && update.source != CodebergSource) {
            return null
        }
        val deviceSdk = deviceSdkIntProvider()
        val deviceAbis = deviceSupportedAbisProvider()
        if (deviceSdk <= 0 && deviceAbis.isEmpty()) {
            return null
        }
        val url = (update.link as? Link.Url)?.link?.trim().orEmpty()
        if (url.isEmpty() || !url.substringBefore('?').substringBefore('#').endsWith(".apk", ignoreCase = true)) {
            return null
        }
        val metadata = runCatching {
            preDownloadRangeProbeOverride?.invoke(url) ?: downloader.probeRemoteApkMetadata(url)
        }.getOrNull() ?: return null
        if (metadata.minSdkVersion <= 0 && metadata.bundledAbis.isEmpty()) {
            return null
        }
        val effectiveMinSdk = if (deviceSdk > 0 && metadata.minSdkVersion > 0) metadata.minSdkVersion else 1
        val effectiveTargetSdk = if (metadata.targetSdkVersion > 0) {
            metadata.targetSdkVersion
        } else {
            deviceSdk.coerceAtLeast(1)
        }
        return com.apkup.util.ApkCompatibilityChecker.evaluate(
            minSdkVersion = effectiveMinSdk,
            targetSdkVersion = effectiveTargetSdk,
            bundledAbis = metadata.bundledAbis,
            deviceSdkInt = if (deviceSdk > 0) deviceSdk else Int.MAX_VALUE,
            deviceSupportedAbis = deviceAbis
        )
    }

    suspend fun execute(
        updates: List<AppUpdate>,
        forceImmediate: Boolean = false,
        fromAutomation: Boolean = false
    ): AutoUpdateExecutionSummary = executionMutex.withLock {
        val installableUpdates = updates.filterNot {
            it.isWatchedApp() || prefs.isVersionMarkedIncompatible(it.packageName, it.versionCode, it.version)
        }
        if (installableUpdates.isEmpty()) {
            return@withLock AutoUpdateExecutionSummary(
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
            return@withLock AutoUpdateExecutionSummary(
                updatedPackages = emptyList(),
                manualRequiredPackages = installableUpdates.map { it.packageName },
                shizukuWasReady = false
            )
        }

        downloader.cleanupOrphanStagingFiles(
            cacheDir = storageBaseDir,
            unreadyMinAgeMs = DownloadStorageManager.ABANDONED_TEMP_MAX_AGE_MS
        )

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

        val channel = Channel<PreparedAutoUpdate>(
            capacity = maxPrefetchAhead.coerceAtLeast(0),
            onUndeliveredElement = { undelivered ->
                if (undelivered is PreparedAutoUpdate.Ready) {
                    undelivered.releaseLeaseOnce()
                }
            }
        )
        val stopProducing = AtomicBoolean(false)

        coroutineScope {
            val producerJob = launch(Dispatchers.IO) {
                try {
                    for ((index, update) in installableUpdates.withIndex()) {
                        if (stopProducing.get()) break
                        currentCoroutineContext().ensureActive()
                        val prepared = prepareSingleAutoUpdate(index, update)
                        if (stopProducing.get()) {
                            if (prepared is PreparedAutoUpdate.Ready) {
                                prepared.releaseLeaseOnce()
                            }
                            break
                        }
                        channel.send(prepared)
                    }
                } finally {
                    channel.close()
                }
            }

            try {
                for (item in channel) {
                    try {
                        if (processedCount > 0 && maxChunkDurationMs > 0L && (clockMs() - startedAtMs) >= maxChunkDurationMs) {
                            stopProducing.set(true)
                            producerJob.cancel()
                            remainingPackagesForContinuation += installableUpdates.drop(item.index).map { it.packageName }
                            AppJournal.record(
                                "AutoUpdate",
                                "Batch chunk time budget reached after ${updatedPackages.size} installed (${remainingPackagesForContinuation.size} remaining); scheduling continuation."
                            )
                            break
                        }
                        processedCount++

                        when (item) {
                            is PreparedAutoUpdate.PairipSkipped -> {
                                pairipSkippedAppNames += item.appLabel
                                pairipSkippedPackages += item.update.packageName
                            }
                            is PreparedAutoUpdate.ManualRequired -> {
                                if (item.isCloudflareBlocked) {
                                    cloudflareBlockedAppNames += item.appLabel
                                }
                                manualRequiredAppNames += item.appLabel
                                manualRequiredPackages += item.update.packageName
                            }
                            is PreparedAutoUpdate.Skipped -> Unit
                            is PreparedAutoUpdate.Ready -> {
                                val update = item.originalUpdate
                                val effectiveUpdate = item.effectiveUpdate
                                val appLabel = item.appLabel
                                val stagingDir = item.stagingDir
                                val readyFiles = item.readyFiles
                                val expectedSha256 = item.expectedSha256
                                try {
                                    val parts = readyFiles.map { file ->
                                        val pinned = item.verifiedBundle?.findArtifactFor(file)
                                        InstallPart(
                                            name = file.name,
                                            sizeBytes = pinned?.sizeBytes ?: file.length(),
                                            expectedSha256 = pinned?.sha256 ?: expectedSha256,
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
                                    } else {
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
                                        val silentResult = installer.installPartsSilentlyDetailed(
                                            id = effectiveUpdate.id,
                                            packageName = effectiveUpdate.packageName,
                                            parts = parts,
                                            verifiedBundle = item.verifiedBundle
                                        )
                                        if (silentResult.success) {
                                            runCatching { stagingDir.deleteRecursively() }
                                            failureStore?.clearFailureForPackage(effectiveUpdate.packageName, effectiveUpdate.id)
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
                                            failureStore?.recordBackgroundFailure(
                                                update = effectiveUpdate,
                                                reason = silentResult.failureReason ?: InstallFailureReason.SESSION_ERROR,
                                                technicalDetail = silentResult.technicalDetail
                                            )
                                            manualRequiredAppNames += appLabel
                                            manualRequiredPackages += update.packageName
                                        }
                                    }
                                } catch (cancellation: CancellationException) {
                                    if (!downloader.hasReadyCachedApk(storageBaseDir, update.id, update.versionCode)) {
                                        runCatching { stagingDir.deleteRecursively() }
                                    }
                                    throw cancellation
                                } catch (error: Throwable) {
                                    runCatching {
                                        Log.w(TAG, "Background auto-update install failed for ${update.packageName}: ${error.message}")
                                    }
                                    if (!downloader.hasReadyCachedApk(storageBaseDir, update.id, update.versionCode)) {
                                        runCatching { stagingDir.deleteRecursively() }
                                    }
                                    failureStore?.recordBackgroundFailure(
                                        update = effectiveUpdate,
                                        reason = classifyThrowableFailureReason(error, isInstallPhase = true),
                                        technicalDetail = "${error.javaClass.simpleName}: ${error.message.orEmpty()}"
                                    )
                                    manualRequiredAppNames += appLabel
                                    manualRequiredPackages += update.packageName
                                }
                            }
                        }

                        if (item.index + 1 < installableUpdates.size &&
                            maxChunkDurationMs > 0L &&
                            (clockMs() - startedAtMs) >= maxChunkDurationMs
                        ) {
                            stopProducing.set(true)
                            producerJob.cancel()
                            remainingPackagesForContinuation += installableUpdates.drop(item.index + 1).map { it.packageName }
                            AppJournal.record(
                                "AutoUpdate",
                                "Batch chunk time budget reached after ${updatedPackages.size} installed (${remainingPackagesForContinuation.size} remaining); scheduling continuation."
                            )
                            break
                        }
                    } finally {
                        if (item is PreparedAutoUpdate.Ready) {
                            item.releaseLeaseOnce()
                        }
                    }
                }
            } finally {
                stopProducing.set(true)
                producerJob.cancel()
                channel.cancel()
                producerJob.join()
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

        AutoUpdateExecutionSummary(
            updatedPackages = updatedPackages.toList(),
            manualRequiredPackages = manualRequiredPackages,
            shizukuWasReady = true,
            deferredPackages = deferredPackages.toList(),
            remainingPackagesForContinuation = remainingPackagesForContinuation.toList(),
            pairipSkippedPackages = pairipSkippedPackages.toList()
        )
    }

    private suspend fun prepareSingleAutoUpdate(
        index: Int,
        update: AppUpdate
    ): PreparedAutoUpdate {
        val appLabel = update.name.ifBlank { update.packageName }

        if (pairipProtectedChecker(update.packageName, emptyList())) {
            AppJournal.record(
                "Security",
                "Skipped background auto-update for ${update.packageName}: protected by Google Play Automatic Integrity Protection (Pairip). Update via Google Play Store."
            )
            return PreparedAutoUpdate.PairipSkipped(index, update, appLabel)
        }

        var effectiveUpdate = update
        if (!DownloadStorageManager.tryAcquireStagingLeaseIfUnleased(effectiveUpdate.id)) {
            AppJournal.record(
                "AutoUpdate",
                "Skipped background auto-update for ${effectiveUpdate.packageName}: staging directory is currently leased by foreground task"
            )
            return PreparedAutoUpdate.Skipped(index)
        }
        var leasedUpdateId: Int? = effectiveUpdate.id
        var leaseTransferred = false

        try {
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
                    if (preFallback.id != effectiveUpdate.id) {
                        if (!DownloadStorageManager.tryAcquireStagingLeaseIfUnleased(preFallback.id)) {
                            if (!downloader.hasReadyCachedApk(storageBaseDir, effectiveUpdate.id, effectiveUpdate.versionCode)) {
                                runCatching { stagingDir.deleteRecursively() }
                            }
                            AppJournal.record(
                                "AutoUpdate",
                                "Skipped background auto-update for ${preFallback.packageName}: fallback staging directory is currently leased by foreground task"
                            )
                            return PreparedAutoUpdate.Skipped(index)
                        }
                    }
                    AppJournal.record(
                        "AutoUpdate",
                        "APKMirror unavailable/cooldown for ${effectiveUpdate.packageName}; switching silent auto-update to ${preFallback.source.name} v${preFallback.version}"
                    )
                    if (!downloader.hasReadyCachedApk(storageBaseDir, effectiveUpdate.id, effectiveUpdate.versionCode)) {
                        runCatching { stagingDir.deleteRecursively() }
                    }
                    if (preFallback.id != effectiveUpdate.id) {
                        leasedUpdateId?.let { DownloadStorageManager.releaseStagingLease(it) }
                        leasedUpdateId = preFallback.id
                    }
                    effectiveUpdate = preFallback
                    stagingDir = File(storageBaseDir, "download_staging_${effectiveUpdate.id}").apply { mkdirs() }
                } else {
                    if (!downloader.hasReadyCachedApk(storageBaseDir, effectiveUpdate.id, effectiveUpdate.versionCode)) {
                        runCatching { stagingDir.deleteRecursively() }
                    }
                    val cfBlocked = inCooldown && !directDisabled
                    if (cfBlocked) {
                        failureStore?.recordBackgroundFailure(
                            update = effectiveUpdate,
                            reason = InstallFailureReason.APKMIRROR_CLOUDFLARE_BLOCKED,
                            technicalDetail = "APKMirror Cloudflare cooldown active during background auto-update",
                            fallbackUrl = (effectiveUpdate.link as? Link.Url)?.link
                        )
                    }
                    return PreparedAutoUpdate.ManualRequired(
                        index = index,
                        update = effectiveUpdate,
                        appLabel = appLabel,
                        isCloudflareBlocked = cfBlocked
                    )
                }
            }
        }

        try {
            val cachedFiles = downloader.getReadyStagingFiles(storageBaseDir, effectiveUpdate.id, effectiveUpdate.versionCode)
                ?.takeIf { it.isNotEmpty() }
            val wasCached = cachedFiles != null
            if (!wasCached) {
                val preCompat = probePreDownloadCompatibility(effectiveUpdate)
                if (preCompat != null && !preCompat.isCompatible && preCompat.isPermanentDeviceIncompatibility) {
                    prefs.markVersionIncompatible(
                        effectiveUpdate.packageName,
                        effectiveUpdate.versionCode,
                        effectiveUpdate.version
                    )
                    AppJournal.record(
                        "Compatibility",
                        "Auto-update pre-download range probe blocked incompatible APK for ${effectiveUpdate.packageName} v${effectiveUpdate.version}: ${preCompat.failureReason}"
                    )
                    failureStore?.recordBackgroundFailure(
                        update = effectiveUpdate,
                        reason = InstallFailureReason.COMPATIBILITY_ERROR,
                        technicalDetail = "PreDownloadCompatibility=${preCompat.failureReason}, minSdk=${preCompat.requiredMinSdk}"
                    )
                    runCatching { stagingDir.deleteRecursively() }
                    return PreparedAutoUpdate.Skipped(index)
                }
            }

            val precomputedSha256ByFile = java.util.concurrent.ConcurrentHashMap<File, String>()
            val readyFiles = cachedFiles ?: run {
                val downloaded = try {
                    downloadUpdateSilently(effectiveUpdate, stagingDir, precomputedSha256ByFile)
                } catch (apkMirrorBlocked: ApkMirrorSilentBlockedException) {
                    val runtimeFallback = if (effectiveUpdate.source == ApkMirrorSource) {
                        effectiveUpdate.selectNonApkMirrorDirectAlternative { pkg, vc ->
                            prefs.isVersionMarkedIncompatible(pkg, vc)
                        }
                    } else null
                    if (runtimeFallback != null) {
                        if (runtimeFallback.id != effectiveUpdate.id) {
                            if (!DownloadStorageManager.tryAcquireStagingLeaseIfUnleased(runtimeFallback.id)) {
                                runCatching { stagingDir.deleteRecursively() }
                                AppJournal.record(
                                    "AutoUpdate",
                                    "Skipped background auto-update for ${runtimeFallback.packageName}: runtime fallback staging directory is currently leased by foreground task"
                                )
                                throw ForegroundStagingLeaseConflictException()
                            }
                        }
                        AppJournal.record(
                            "AutoUpdate",
                            "APKMirror blocked during silent download for ${effectiveUpdate.packageName}; retrying via ${runtimeFallback.source.name} v${runtimeFallback.version}"
                        )
                        runCatching { stagingDir.deleteRecursively() }
                        if (runtimeFallback.id != effectiveUpdate.id) {
                            leasedUpdateId?.let { DownloadStorageManager.releaseStagingLease(it) }
                            leasedUpdateId = runtimeFallback.id
                        }
                        effectiveUpdate = runtimeFallback
                        stagingDir = File(storageBaseDir, "download_staging_${effectiveUpdate.id}").apply { mkdirs() }
                        precomputedSha256ByFile.clear()
                        downloadUpdateSilently(effectiveUpdate, stagingDir, precomputedSha256ByFile)
                    } else {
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
            val verifiedBundle = ApkIntegrityVerifier.verifyAndInspectStagedBundle(
                context = context,
                expectedPackageName = effectiveUpdate.packageName,
                stagedFiles = readyFiles.map { it to expectedSha256 },
                precomputedSha256ByFile = precomputedSha256ByFile
            )
            if (!wasCached) {
                val precomputedByName = buildMap<String, String> {
                    precomputedSha256ByFile.forEach { (f, sha) -> put(f.name, sha) }
                    verifiedBundle?.allArtifacts?.forEach { artifact -> put(artifact.file.name, artifact.sha256) }
                }
                downloader.markStagingReady(stagingDir, effectiveUpdate.versionCode, precomputedByName)
            }

            if (pairipProtectedChecker(update.packageName, readyFiles)) {
                AppJournal.record(
                    "Security",
                    "Skipped background auto-update for ${update.packageName}: downloaded APK contains Google Play Automatic Integrity Protection (Pairip). Update via Google Play Store."
                )
                runCatching { stagingDir.deleteRecursively() }
                return PreparedAutoUpdate.PairipSkipped(index, update, appLabel)
            }

            val compatTarget = if (readyFiles.size == 1) readyFiles.first() else stagingDir
            val compat = compatibilityCheckerOverride?.invoke(compatTarget)
                ?: verifiedBundle?.compatibility
                ?: context?.let {
                    com.apkup.util.ApkCompatibilityChecker.checkStagedTarget(
                        context = it,
                        target = compatTarget
                    )
                }
            if (compat != null && !compat.isCompatible) {
                if (compat.isPermanentDeviceIncompatibility) {
                    prefs.markVersionIncompatible(
                        effectiveUpdate.packageName,
                        effectiveUpdate.versionCode,
                        effectiveUpdate.version
                    )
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
                failureStore?.recordBackgroundFailure(
                    update = effectiveUpdate,
                    reason = if (isUnreadableArchive) {
                        InstallFailureReason.INTEGRITY_INVALID_ARCHIVE
                    } else {
                        InstallFailureReason.COMPATIBILITY_ERROR
                    },
                    technicalDetail = "Compatibility=${compat.failureReason}, minSdk=${compat.requiredMinSdk}"
                )
                runCatching { stagingDir.deleteRecursively() }
                return PreparedAutoUpdate.Skipped(index)
            }

            if (context != null && verifiedBundle == null) {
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
                    failureStore?.recordBackgroundFailure(
                        update = effectiveUpdate,
                        reason = InstallFailureReason.SIGNATURE_MISMATCH,
                        technicalDetail = "Signature mismatch: installed=${sigCheck.installedSignersSha256.joinToString()}, archive=${sigCheck.archiveSignersSha256.joinToString()}"
                    )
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
                    return PreparedAutoUpdate.Skipped(index)
                }
            }

            val ready = PreparedAutoUpdate.Ready(
                index = index,
                originalUpdate = update,
                effectiveUpdate = effectiveUpdate,
                appLabel = appLabel,
                stagingDir = stagingDir,
                readyFiles = readyFiles,
                expectedSha256 = expectedSha256,
                verifiedBundle = verifiedBundle
            )
            leaseTransferred = true
            return ready
        } catch (_: ForegroundStagingLeaseConflictException) {
            return PreparedAutoUpdate.Skipped(index)
        } catch (cancellation: CancellationException) {
            if (!downloader.hasReadyCachedApk(storageBaseDir, effectiveUpdate.id, effectiveUpdate.versionCode)) {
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
            val mappedIntegrityReason = when (integrityErr.reason) {
                ApkIntegrityException.Reason.SIGNATURE_MISMATCH -> InstallFailureReason.SIGNATURE_MISMATCH
                ApkIntegrityException.Reason.HASH_MISMATCH -> InstallFailureReason.INTEGRITY_HASH_MISMATCH
                ApkIntegrityException.Reason.PACKAGE_MISMATCH -> InstallFailureReason.INTEGRITY_PACKAGE_MISMATCH
                ApkIntegrityException.Reason.VERSION_DOWNGRADE -> InstallFailureReason.INTEGRITY_DOWNGRADE
                ApkIntegrityException.Reason.INVALID_ARCHIVE -> InstallFailureReason.INTEGRITY_INVALID_ARCHIVE
            }
            failureStore?.recordBackgroundFailure(
                update = effectiveUpdate,
                reason = mappedIntegrityReason,
                technicalDetail = "${integrityErr.reason}: ${integrityErr.message.orEmpty()}"
            )
            if (integrityErr.reason == ApkIntegrityException.Reason.SIGNATURE_MISMATCH) {
                val installedSha = integrityErr.installedSignersSha256.firstOrNull()
                    ?: context?.let { ApkSignatureVerifier.getInstalledPrimarySha256(it, update.packageName) }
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
            return PreparedAutoUpdate.Skipped(index)
        } catch (error: Throwable) {
            runCatching {
                Log.w(TAG, "Background auto-update failed for ${update.packageName}: ${error.message}")
            }
            if (!downloader.hasReadyCachedApk(storageBaseDir, effectiveUpdate.id, effectiveUpdate.versionCode)) {
                runCatching { stagingDir.deleteRecursively() }
            }
            val isCf = error is ApkMirrorSilentBlockedException && error.isCloudflare
            val failureReason = if (isCf) {
                InstallFailureReason.APKMIRROR_CLOUDFLARE_BLOCKED
            } else {
                classifyThrowableFailureReason(error, isInstallPhase = false)
            }
            failureStore?.recordBackgroundFailure(
                update = effectiveUpdate,
                reason = failureReason,
                technicalDetail = "${error.javaClass.simpleName}: ${error.message.orEmpty()}",
                fallbackUrl = if (isCf) (effectiveUpdate.link as? Link.Url)?.link else null
            )
            return PreparedAutoUpdate.ManualRequired(
                index = index,
                update = update,
                appLabel = appLabel,
                isCloudflareBlocked = isCf
            )
        }
        } finally {
            if (!leaseTransferred) {
                leasedUpdateId?.let { DownloadStorageManager.releaseStagingLease(it) }
            }
        }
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
        stagingDir: File,
        precomputedSha256ByFile: MutableMap<File, String> = java.util.concurrent.ConcurrentHashMap()
    ): List<File> {
        val callTag = "auto_update_${update.id}"
        return when (val link = update.link) {
            Link.Empty -> throw IOException("Empty download link for ${update.packageName}")
            is Link.Play -> {
                val playFiles = link.getInstallFiles()
                if (playFiles.isEmpty()) {
                    throw IOException("No Play Store APK files returned for ${update.packageName}")
                }
                downloader.downloadPlaySplitsParallel(
                    playFiles = playFiles,
                    stagingDir = stagingDir,
                    callTag = callTag,
                    maxConcurrency = 4,
                    onFileSha256Computed = { file, sha -> precomputedSha256ByFile[file] = sha }
                )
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
                            var payloadSha256: String? = null
                            val ok = downloader.downloadToFile(
                                url = resolution.directUrl,
                                targetFile = tempPayload,
                                callTag = callTag,
                                onSha256Computed = { sha -> payloadSha256 = sha }
                            )
                            if (!ok || tempPayload.length() <= 0L) {
                                throw IOException("Failed downloading APKMirror payload for ${update.packageName}")
                            }
                            (update.link as? Link.Url)?.expectedSha256?.takeIf { it.isNotBlank() }?.let { expectedBundleSha ->
                                try {
                                    val computed = payloadSha256
                                    if (computed != null) {
                                        ApkIntegrityVerifier.verifySha256Digest(computed, expectedBundleSha, tempPayload.name)
                                    } else {
                                        ApkIntegrityVerifier.verifyFileSha256(tempPayload, expectedBundleSha)
                                    }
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
                                payloadSha256?.let { precomputedSha256ByFile[baseApk] = it }
                                listOf(baseApk)
                            }
                        }
                    }
                } else {
                    val targetFile = File(stagingDir, "base.apk")
                    var computedSha: String? = null
                    val ok = downloader.downloadToFile(
                        url = link.link,
                        targetFile = targetFile,
                        callTag = callTag,
                        onSha256Computed = { sha -> computedSha = sha }
                    )
                    if (!ok || targetFile.length() <= 0L) {
                        throw IOException("Failed downloading APK URL for ${update.packageName}")
                    }
                    computedSha?.let { precomputedSha256ByFile[targetFile] = it }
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
        internal const val LEGACY_NOTIFICATION_INSTALL_ALL_WORK_NAME = "NotificationInstallAll"
        internal const val LEGACY_AUTOMATION_INSTALL_ALL_WORK_NAME = "AutomationInstallAll"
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

        internal fun enqueue(
            wifiOnly: Boolean,
            chargingOnly: Boolean,
            initialDelayMinutes: Int = 0,
            enqueueUnique: (String, ExistingWorkPolicy, OneTimeWorkRequest) -> Unit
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
            enqueueUnique(WORK_NAME, ExistingWorkPolicy.REPLACE, builder.build())
        }

        fun enqueue(
            workManager: WorkManager,
            wifiOnly: Boolean,
            chargingOnly: Boolean,
            initialDelayMinutes: Int = 0
        ) {
            enqueue(
                wifiOnly = wifiOnly,
                chargingOnly = chargingOnly,
                initialDelayMinutes = initialDelayMinutes
            ) { name, policy, request ->
                workManager.enqueueUniqueWork(name, policy, request)
            }
        }

        internal fun buildImmediateAutoUpdateRequest(
            fromAutomation: Boolean = false
        ): OneTimeWorkRequest = OneTimeWorkRequestBuilder<ShizukuAutoUpdateWorker>()
            .setInputData(
                androidx.work.workDataOf(
                    KEY_FORCE_IMMEDIATE to true,
                    KEY_FROM_AUTOMATION to fromAutomation
                )
            )
            .build()

        internal fun enqueueImmediate(
            fromAutomation: Boolean = false,
            enqueueUnique: (String, ExistingWorkPolicy, OneTimeWorkRequest) -> Unit
        ) {
            enqueueUnique(
                WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                buildImmediateAutoUpdateRequest(fromAutomation = fromAutomation)
            )
        }

        fun enqueueImmediate(
            workManager: WorkManager,
            fromAutomation: Boolean = false
        ) {
            enqueueImmediate(fromAutomation = fromAutomation) { name, policy, request ->
                workManager.enqueueUniqueWork(name, policy, request)
            }
        }

        internal fun cancel(cancelUnique: (String) -> Unit) {
            cancelUnique(WORK_NAME)
            cancelUnique(LEGACY_NOTIFICATION_INSTALL_ALL_WORK_NAME)
            cancelUnique(LEGACY_AUTOMATION_INSTALL_ALL_WORK_NAME)
        }

        fun cancel(workManager: WorkManager) {
            cancel { name -> workManager.cancelUniqueWork(name) }
        }

        internal suspend fun executeAutoUpdateWork(
            forceImmediate: Boolean,
            fromAutomation: Boolean,
            continuationChunk: Int,
            deferredRetryAttempt: Int,
            skipPackages: Set<String>,
            hadPriorDeferred: Boolean,
            runAttemptCount: Int,
            prefs: Prefs,
            isInstallOnCommandAllowed: () -> Boolean,
            nowMinuteOfDayProvider: (() -> Int)? = null,
            checkTimeoutMs: Long = 90_000L,
            cachedResultProvider: suspend () -> Pair<kotlin.Result<List<com.apkup.data.ui.AppInstalled>>, UpdateCheckResult<AppUpdate>?>,
            freshUpdatesFlowProvider: (kotlin.Result<List<com.apkup.data.ui.AppInstalled>>?) -> kotlinx.coroutines.flow.Flow<UpdateCheckResult<AppUpdate>>,
            onScheduleWindowReEnqueue: (wifiOnly: Boolean, chargingOnly: Boolean, initialDelayMinutes: Int) -> Unit,
            safetyStatusProvider: (List<AppUpdate>) -> com.apkup.util.BatchSafetyStatus,
            onShowAbortedNotification: (AutoUpdateAbortReason) -> Unit,
            onShowUpdateNotification: (Int) -> Unit,
            onRunExecutor: suspend (updates: List<AppUpdate>, forceImmediate: Boolean, fromAutomation: Boolean) -> AutoUpdateExecutionSummary,
            onNotifyWidgetChanged: () -> Unit,
            onEnqueueFollowUp: (
                summary: AutoUpdateExecutionSummary,
                wifiOnly: Boolean,
                chargingOnly: Boolean,
                continuationChunk: Int,
                deferredRetryAttempt: Int,
                forceImmediate: Boolean,
                fromAutomation: Boolean,
                skipPackages: Set<String>,
                hadPriorDeferred: Boolean
            ) -> Unit
        ): Result {
            when (
                evaluateBatchInstallPreflight(
                    fromAutomation = fromAutomation,
                    isInstallOnCommandAllowed = if (fromAutomation) isInstallOnCommandAllowed() else true,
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
            val windowAllowed = if (nowMinuteOfDayProvider != null) {
                prefs.isUpdateWindowAllowedNow(nowMinuteOfDayProvider())
            } else {
                prefs.isUpdateWindowAllowedNow()
            }
            if (!forceImmediate && !windowAllowed) {
                val delayMins = if (nowMinuteOfDayProvider != null) {
                    prefs.minutesUntilNextUpdateWindow(nowMinuteOfDayProvider())
                } else {
                    prefs.minutesUntilNextUpdateWindow()
                }
                if (delayMins > 0) {
                    onScheduleWindowReEnqueue(
                        prefs.autoInstallWifiOnly.get(),
                        prefs.autoInstallChargingOnly.get(),
                        delayMins
                    )
                }
                return Result.success()
            }

            val (installedAppsResult, cachedCheckResult) = cachedResultProvider()
            val resolvedResult: UpdateCheckResult<AppUpdate> = if (cachedCheckResult != null && cachedCheckResult.updates.isNotEmpty()) {
                cachedCheckResult
            } else {
                var freshResult: UpdateCheckResult<AppUpdate>? = null
                withTimeoutOrNull(checkTimeoutMs) {
                    freshUpdatesFlowProvider(installedAppsResult.takeIf { it.isSuccess }).collect { emission ->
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
                    onEnqueueFollowUp(
                        AutoUpdateExecutionSummary(
                            updatedPackages = emptyList(),
                            manualRequiredPackages = emptyList(),
                            shizukuWasReady = true
                        ),
                        prefs.autoInstallWifiOnly.get(),
                        prefs.autoInstallChargingOnly.get(),
                        0,
                        deferredRetryAttempt,
                        forceImmediate,
                        fromAutomation,
                        emptySet(),
                        true
                    )
                }
                return Result.success()
            }

            val safetyStatus = safetyStatusProvider(notifiableUpdates)
            if (safetyStatus.hasAnyWarning) {
                Log.i(
                    "ShizukuAutoUpdateWorker",
                    "Pausing background auto-update due to safety guard (battery=${safetyStatus.batteryPercent}%, charging=${safetyStatus.isCharging}, freeBytes=${safetyStatus.freeStorageBytes}, requiredBytes=${safetyStatus.requiredStorageBytes})"
                )
                if (forceImmediate) {
                    val reason = if (safetyStatus.isLowBattery && !safetyStatus.isCharging) {
                        AutoUpdateAbortReason.LOW_BATTERY
                    } else {
                        AutoUpdateAbortReason.LOW_STORAGE
                    }
                    onShowAbortedNotification(reason)
                    return Result.failure()
                }
                return if (runAttemptCount < 3) {
                    Result.retry()
                } else {
                    onShowUpdateNotification(notifiableUpdates.size)
                    Result.failure()
                }
            }

            val summary = onRunExecutor(notifiableUpdates, forceImmediate, fromAutomation)
            onNotifyWidgetChanged()
            onEnqueueFollowUp(
                summary,
                prefs.autoInstallWifiOnly.get(),
                prefs.autoInstallChargingOnly.get(),
                continuationChunk,
                deferredRetryAttempt,
                forceImmediate,
                fromAutomation,
                skipPackages,
                hadPriorDeferred
            )
            return Result.success()
        }

        internal fun buildWorkConstraints(
            wifiOnly: Boolean,
            chargingOnly: Boolean
        ): Constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresCharging(chargingOnly)
            .setRequiresBatteryNotLow(!chargingOnly)
            .setRequiresStorageNotLow(true)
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
    private val failureStore: UpdateFailureStore by inject()

    override suspend fun doWork(): Result = executeAutoUpdateWork(
        forceImmediate = inputData.getBoolean(KEY_FORCE_IMMEDIATE, false),
        fromAutomation = inputData.getBoolean(KEY_FROM_AUTOMATION, false),
        continuationChunk = inputData.getInt(KEY_CONTINUATION_CHUNK, 0).coerceAtLeast(0),
        deferredRetryAttempt = inputData.getInt(KEY_DEFERRED_RETRY_ATTEMPT, 0).coerceAtLeast(0),
        skipPackages = inputData.getStringArray(KEY_SKIP_PACKAGES)?.toSet().orEmpty(),
        hadPriorDeferred = inputData.getBoolean(KEY_HAD_DEFERRED, false),
        runAttemptCount = runAttemptCount,
        prefs = prefs,
        isInstallOnCommandAllowed = { agentAutomationPolicy.isBroadcastInstallOnCommandAllowed() },
        cachedResultProvider = {
            val installedAppsResult = updatesRepository.getInstalledApps()
            val cached = updatesRepository.restoreCachedResult(installedAppsResult.getOrNull())?.second
            installedAppsResult to cached
        },
        freshUpdatesFlowProvider = { installedResult ->
            updatesRepository.updates(installedResult)
        },
        onScheduleWindowReEnqueue = { wifiOnly, chargingOnly, delayMins ->
            enqueue(
                workManager = WorkManager.getInstance(applicationContext),
                wifiOnly = wifiOnly,
                chargingOnly = chargingOnly,
                initialDelayMinutes = delayMins
            )
        },
        safetyStatusProvider = { notifiableUpdates ->
            val storageDir = DownloadStorageManager.getDownloadDir(applicationContext)
            com.apkup.util.checkUpdateSafetyStatus(
                context = applicationContext,
                storageDir = storageDir,
                updates = notifiableUpdates,
                isCachedReady = { candidate ->
                    downloader.hasReadyCachedApkMetadata(storageDir, candidate.id, candidate.versionCode)
                }
            )
        },
        onShowAbortedNotification = { reason -> notification.showAutoUpdateAbortedNotification(reason) },
        onShowUpdateNotification = { count -> notification.showUpdateNotification(count) },
        onRunExecutor = { notifiableUpdates, force, fromAuto ->
            val storageDir = DownloadStorageManager.getDownloadDir(applicationContext)
            val runner = ShizukuAutoUpdateRunner(
                storageBaseDir = storageDir,
                prefs = prefs,
                downloader = downloader,
                apkMirrorResolver = apkMirrorResolver,
                installer = installer,
                notification = notification,
                repoMappingManager = repoMappingManager,
                context = applicationContext,
                rollbackBackupManager = rollbackBackupManager,
                failureStore = failureStore
            )
            runner.execute(
                updates = notifiableUpdates,
                forceImmediate = force,
                fromAutomation = fromAuto
            )
        },
        onNotifyWidgetChanged = {
            com.apkup.widget.UpdatesWidgetProvider.notifyWidgetDataChanged(applicationContext, isChecking = false)
        },
        onEnqueueFollowUp = { summary, wifiOnly, chargingOnly, chunk, retryAttempt, force, fromAuto, skip, hadDeferred ->
            enqueueFollowUp(
                workManager = WorkManager.getInstance(applicationContext),
                summary = summary,
                wifiOnly = wifiOnly,
                chargingOnly = chargingOnly,
                continuationChunk = chunk,
                deferredRetryAttempt = retryAttempt,
                forceImmediate = force,
                fromAutomation = fromAuto,
                skipPackages = skip,
                hadPriorDeferred = hadDeferred
            )
        }
    )
}

internal data class NetworkTransportProbe(
    val hasActiveNetwork: Boolean,
    val hasWifi: Boolean = false,
    val hasEthernet: Boolean = false,
    val isNotMetered: Boolean = false,
    val hasInternet: Boolean = false
)

internal fun evaluateUnmeteredWifiOrEthernet(probe: NetworkTransportProbe?): Boolean =
    probe != null && probe.hasActiveNetwork && (probe.hasWifi || probe.hasEthernet || probe.isNotMetered)

internal fun evaluateAnyNetworkConnected(probe: NetworkTransportProbe?): Boolean =
    probe != null && probe.hasActiveNetwork && probe.hasInternet

internal fun evaluateDeviceCharging(
    batteryManagerCharging: Boolean?,
    stickyStatus: Int,
    stickyPlugged: Int
): Boolean {
    if (batteryManagerCharging == true) return true
    return stickyStatus == BatteryManager.BATTERY_STATUS_CHARGING ||
        stickyStatus == BatteryManager.BATTERY_STATUS_FULL ||
        stickyPlugged != 0
}

internal fun evaluateBatteryNotLow(
    hasStickyBroadcast: Boolean,
    level: Int,
    scale: Int
): Boolean {
    if (!hasStickyBroadcast) return true
    return if (level >= 0 && scale > 0) {
        (level * 100) / scale > 15
    } else {
        true
    }
}

internal fun evaluateAutoInstallConstraints(
    wifiOnly: Boolean,
    chargingOnly: Boolean,
    unmeteredWifiOrEthernet: Boolean,
    anyNetworkConnected: Boolean,
    deviceCharging: Boolean,
    batteryNotLow: Boolean
): Boolean {
    if (wifiOnly) {
        if (!unmeteredWifiOrEthernet) return false
    } else {
        if (!anyNetworkConnected) return false
    }
    if (chargingOnly) {
        if (!deviceCharging) return false
    } else {
        if (!batteryNotLow) return false
    }
    return true
}

internal fun isUnmeteredWifiOrEthernet(context: Context): Boolean = runCatching {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
    val network = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(network) ?: return false
    evaluateUnmeteredWifiOrEthernet(
        NetworkTransportProbe(
            hasActiveNetwork = true,
            hasWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
            hasEthernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
            isNotMetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
            hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        )
    )
}.getOrDefault(false)

internal fun isAnyNetworkConnected(context: Context): Boolean = runCatching {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
    val network = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(network) ?: return false
    evaluateAnyNetworkConnected(
        NetworkTransportProbe(
            hasActiveNetwork = true,
            hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        )
    )
}.getOrDefault(false)

internal fun isDeviceCharging(context: Context): Boolean = runCatching {
    val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
    if (bm != null && bm.isCharging) return true
    val batteryStatus = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val status = batteryStatus?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
    val plugged = batteryStatus?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
    evaluateDeviceCharging(
        batteryManagerCharging = bm?.isCharging,
        stickyStatus = status,
        stickyPlugged = plugged
    )
}.getOrDefault(false)

internal fun isBatteryNotLow(context: Context): Boolean = runCatching {
    val batteryStatus = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        ?: return evaluateBatteryNotLow(hasStickyBroadcast = false, level = -1, scale = -1)
    val level = batteryStatus.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = batteryStatus.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    evaluateBatteryNotLow(hasStickyBroadcast = true, level = level, scale = scale)
}.getOrDefault(true)

internal fun areAutoInstallConstraintsMet(
    context: Context,
    wifiOnly: Boolean,
    chargingOnly: Boolean
): Boolean = evaluateAutoInstallConstraints(
    wifiOnly = wifiOnly,
    chargingOnly = chargingOnly,
    unmeteredWifiOrEthernet = isUnmeteredWifiOrEthernet(context),
    anyNetworkConnected = isAnyNetworkConnected(context),
    deviceCharging = isDeviceCharging(context),
    batteryNotLow = isBatteryNotLow(context)
)
