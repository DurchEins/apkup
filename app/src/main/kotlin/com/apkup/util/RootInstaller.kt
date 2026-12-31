package com.apkup.util

import android.content.Context
import android.util.Log
import com.apkup.BuildConfig
import com.apkup.data.ui.InstallFailureReason
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

internal data class ParsedPmError(
    val reason: InstallFailureReason,
    val errorCode: String? = null
)

/**
 * Compact parser for Android `pm` shell error codes (`INSTALL_FAILED_*`, `INSTALL_PARSE_FAILED_*`)
 * returned by Shizuku or Root (`su`) installations.
 */
internal object PrivilegedPmErrorParser {
    private val BRACKET_CODE_REGEX = Regex("""\[(INSTALL_FAILED_[A-Z0-9_]+|INSTALL_PARSE_FAILED_[A-Z0-9_]+)]""")
    private val BARE_CODE_REGEX = Regex("""\b(INSTALL_FAILED_[A-Z0-9_]+|INSTALL_PARSE_FAILED_[A-Z0-9_]+)\b""")

    fun parse(output: String?): ParsedPmError? {
        val raw = output?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val code = BRACKET_CODE_REGEX.find(raw)?.groupValues?.getOrNull(1)
            ?: BARE_CODE_REGEX.find(raw)?.groupValues?.getOrNull(1)
        val upper = (code ?: raw).uppercase(Locale.ROOT)
        val reason = when {
            upper.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE") ||
                upper.contains("INSTALL_FAILED_SHARED_USER_INCOMPATIBLE") ||
                raw.contains("signatures do not match", ignoreCase = true) ->
                InstallFailureReason.SIGNATURE_MISMATCH
            upper.contains("INSTALL_FAILED_VERSION_DOWNGRADE") ->
                InstallFailureReason.VERSION_DOWNGRADE
            upper.contains("INSTALL_FAILED_CONFLICTING_PROVIDER") ||
                upper.contains("INSTALL_FAILED_DUPLICATE_PERMISSION") ||
                upper.contains("INSTALL_FAILED_DUPLICATE_PACKAGE") ||
                upper.contains("INSTALL_FAILED_ALREADY_EXISTS") ->
                InstallFailureReason.PACKAGE_CONFLICT
            upper.contains("INSTALL_FAILED_INSUFFICIENT_STORAGE") ||
                raw.contains("insufficient storage", ignoreCase = true) ->
                InstallFailureReason.STORAGE_FULL
            upper.contains("INSTALL_FAILED_DEPRECATED_SDK_VERSION") ->
                InstallFailureReason.LOW_TARGET_SDK_BLOCKED
            upper.contains("INSTALL_FAILED_OLDER_SDK") ||
                upper.contains("INSTALL_FAILED_NEWER_SDK") ||
                upper.contains("INSTALL_FAILED_CPU_ABI_INCOMPATIBLE") ||
                upper.contains("INSTALL_FAILED_NO_MATCHING_ABIS") ||
                upper.contains("INSTALL_FAILED_ABIS_MISMATCH") ->
                InstallFailureReason.COMPATIBILITY_ERROR
            upper.contains("INSTALL_PARSE_FAILED") ->
                InstallFailureReason.INTEGRITY_INVALID_ARCHIVE
            upper.contains("INSTALL_FAILED_ABORTED") ||
                upper.contains("INSTALL_FAILED_USER_RESTRICTED") ->
                InstallFailureReason.ABORTED
            code != null || raw.contains("Failure [", ignoreCase = true) ->
                InstallFailureReason.GENERIC
            else -> null
        } ?: return null
        return ParsedPmError(reason = reason, errorCode = code)
    }
}

data class RootCommandOutput(
    val exitCode: Int,
    val output: String
)

data class RootInstallResult(
    val success: Boolean,
    val failureReason: InstallFailureReason? = null,
    val details: String = ""
)

interface RootShellExecutor {
    fun runCommand(command: String): RootCommandOutput
    fun pipeToCommand(command: String, input: InputStream): RootCommandOutput
    fun runProbeCommand(command: String, timeoutSeconds: Long = 4L): RootCommandOutput =
        runCommand(command)
    fun runFilteredProbeCommand(
        command: String,
        timeoutSeconds: Long = 4L,
        lineFilter: (String) -> Boolean
    ): RootCommandOutput = runProbeCommand(command, timeoutSeconds)
}

class ProcessRootShellExecutor(
    private val timeoutSeconds: Long = 120L,
    private val probeTimeoutSeconds: Long = DEFAULT_PROBE_TIMEOUT_SECONDS
) : RootShellExecutor {
    companion object {
        const val DEFAULT_PROBE_TIMEOUT_SECONDS = 4L
        const val DEFAULT_INTERACTIVE_PROBE_TIMEOUT_SECONDS = 25L
        private const val MAX_PROBE_TIMEOUT_SECONDS = 30L
        private const val MAX_OUTPUT_CHARS = 65_536

        internal fun executeProcess(
            process: Process,
            input: InputStream? = null,
            timeoutSeconds: Long = 120L,
            timeoutMessage: String = "Timed out waiting for su command",
            lineFilter: ((String) -> Boolean)? = null,
            timeoutMs: Long = TimeUnit.SECONDS.toMillis(timeoutSeconds)
        ): RootCommandOutput {
            val handle = PrivilegedProcessHandle.fromProcess(process, includeStderr = false)
            val result = PrivilegedProcessRunner.run(
                handle = handle,
                input = input,
                timeoutMs = timeoutMs,
                maxStdoutChars = MAX_OUTPUT_CHARS,
                maxStderrChars = 0,
                stdoutLineFilter = lineFilter,
                threadPrefix = "root-shell"
            )
            if (result.timedOut) {
                return RootCommandOutput(-1, timeoutMessage)
            }
            val exit = result.exitCode ?: -1
            val trimmedOutput = result.stdout.trim()
            val streamError = result.pipeError ?: result.waitError
            if (streamError == null) {
                return RootCommandOutput(exit, trimmedOutput)
            }
            val combined = buildString {
                append(trimmedOutput)
                if (isNotEmpty()) append(" | ")
                append(streamError.message ?: streamError.javaClass.simpleName)
            }
            return RootCommandOutput(if (exit == 0) -1 else exit, combined)
        }
    }

    override fun runCommand(command: String): RootCommandOutput {
        val process = ProcessBuilder("su", "-c", command)
            .redirectErrorStream(true)
            .start()
        return executeProcess(
            process = process,
            input = null,
            timeoutSeconds = timeoutSeconds,
            timeoutMessage = "Timed out waiting for su command"
        )
    }

    override fun runProbeCommand(command: String, timeoutSeconds: Long): RootCommandOutput {
        val boundedTimeout = timeoutSeconds.coerceIn(1L, MAX_PROBE_TIMEOUT_SECONDS)
        val process = ProcessBuilder("su", "-c", command)
            .redirectErrorStream(true)
            .start()
        return executeProcess(
            process = process,
            input = null,
            timeoutSeconds = boundedTimeout,
            timeoutMessage = "Timed out probing su availability (${boundedTimeout}s)"
        )
    }

    override fun runFilteredProbeCommand(
        command: String,
        timeoutSeconds: Long,
        lineFilter: (String) -> Boolean
    ): RootCommandOutput {
        val boundedTimeout = timeoutSeconds.coerceIn(1L, MAX_PROBE_TIMEOUT_SECONDS)
        val process = ProcessBuilder("su", "-c", command)
            .redirectErrorStream(true)
            .start()
        return executeProcess(
            process = process,
            input = null,
            timeoutSeconds = boundedTimeout,
            timeoutMessage = "Timed out probing su availability (${boundedTimeout}s)",
            lineFilter = lineFilter
        )
    }

    override fun pipeToCommand(command: String, input: InputStream): RootCommandOutput {
        val process = ProcessBuilder("su", "-c", command)
            .redirectErrorStream(true)
            .start()
        return executeProcess(
            process = process,
            input = input,
            timeoutSeconds = timeoutSeconds,
            timeoutMessage = "Timed out streaming APK to su pm install-write"
        )
    }
}

/**
 * Executes silent multi-part APK installations via `su` using `pm install-create`,
 * `pm install-write`, and `pm install-commit`.
 */
class RootInstaller(
    private val shellExecutor: RootShellExecutor = ProcessRootShellExecutor(),
    private val context: Context? = null,
    private val integrityVerifier: (String, List<Pair<File, String?>>) -> Unit = { pkg, staged ->
        ApkIntegrityVerifier.verifyStagedApkFiles(
            context = context,
            expectedPackageName = pkg,
            stagedFiles = staged
        )
    },
    private val rootCacheTtlMs: Long = DEFAULT_ROOT_CACHE_TTL_MS,
    private val probeTimeoutSeconds: Long = ProcessRootShellExecutor.DEFAULT_PROBE_TIMEOUT_SECONDS,
    private val interactiveProbeTimeoutSeconds: Long = ProcessRootShellExecutor.DEFAULT_INTERACTIVE_PROBE_TIMEOUT_SECONDS,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val userIdProvider: () -> Int = PrivilegedPmCommandBuilder::currentProcessUserId,
    private val maxStreamStagingBytes: Long = Downloader.MAX_APK_DOWNLOAD_BYTES
) {
    companion object {
        private const val TAG = "RootInstaller"
        const val DEFAULT_ROOT_CACHE_TTL_MS = 30_000L
        private val SESSION_ID_REGEX = Regex("""\[(\d+)]""")

        internal fun parseSessionId(output: String): Int? =
            SESSION_ID_REGEX.find(output)?.groupValues?.getOrNull(1)?.toIntOrNull()

        internal fun isSignatureMismatchMessage(output: String): Boolean =
            output.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE", ignoreCase = true) ||
                output.contains("INSTALL_FAILED_SHARED_USER_INCOMPATIBLE", ignoreCase = true) ||
                output.contains("signatures do not match", ignoreCase = true)

        internal fun classifyPmFailureReason(output: String): InstallFailureReason? =
            PrivilegedPmErrorParser.parse(output)?.reason
                ?: when {
                    isSignatureMismatchMessage(output) -> InstallFailureReason.SIGNATURE_MISMATCH
                    output.contains("timed out", ignoreCase = true) ||
                        output.contains("timeout", ignoreCase = true) -> InstallFailureReason.INSTALL_TIMEOUT
                    else -> null
                }

        internal fun sanitizePartName(raw: String, index: Int): String =
            ApkIntegrityVerifier.sanitizePartFileName(raw, index)

        internal fun copyStreamBounded(
            input: InputStream,
            out: OutputStream,
            alreadyStagedBytes: Long,
            maxTotalBytes: Long = Downloader.MAX_APK_DOWNLOAD_BYTES,
            bufferSize: Int = DEFAULT_BUFFER_SIZE
        ): Long {
            require(maxTotalBytes >= 0L) { "maxTotalBytes must be non-negative" }
            val safeAlreadyStaged = alreadyStagedBytes.coerceAtLeast(0L)
            if (safeAlreadyStaged > maxTotalBytes) {
                throw IOException("Root staged APK payload exceeds maximum allowed size ($maxTotalBytes bytes)")
            }
            var copied = 0L
            val buffer = ByteArray(bufferSize)
            var read = input.read(buffer)
            while (read >= 0) {
                if (read > 0) {
                    val nextCopied = copied + read
                    if (nextCopied > maxTotalBytes - safeAlreadyStaged) {
                        throw IOException("Root staged APK payload exceeds maximum allowed size ($maxTotalBytes bytes)")
                    }
                    out.write(buffer, 0, read)
                    copied = nextCopied
                }
                read = input.read(buffer)
            }
            out.flush()
            return copied
        }
    }

    private val rootProbeLock = Any()
    private val rootInstallLock = ReentrantLock()

    @Volatile
    private var cachedRootAvailable: Boolean? = null

    @Volatile
    private var cachedRootCheckedAtMs: Long = 0L

    fun invalidateRootAvailabilityCache() {
        synchronized(rootProbeLock) {
            cachedRootAvailable = null
            cachedRootCheckedAtMs = 0L
        }
    }

    @JvmOverloads
    fun isRootAvailable(forceRefresh: Boolean = false, interactive: Boolean = false): Boolean {
        val boundedTimeout = (if (interactive) interactiveProbeTimeoutSeconds else probeTimeoutSeconds).coerceIn(1L, 30L)
        if (!forceRefresh && rootCacheTtlMs > 0L) {
            val cached = cachedRootAvailable
            val age = clockMs() - cachedRootCheckedAtMs
            if (cached == true && age in 0L until rootCacheTtlMs) {
                return true
            }
        }
        return synchronized(rootProbeLock) {
            if (!forceRefresh && rootCacheTtlMs > 0L) {
                val cached = cachedRootAvailable
                val age = clockMs() - cachedRootCheckedAtMs
                if (cached == true && age in 0L until rootCacheTtlMs) {
                    return@synchronized true
                }
            }
            val result = runCatching {
                val res = shellExecutor.runProbeCommand("id", boundedTimeout)
                res.exitCode == 0 && res.output.contains("uid=0")
            }.getOrDefault(false)
            if (result) {
                cachedRootAvailable = true
                cachedRootCheckedAtMs = clockMs()
            } else {
                // Never negative-cache failed/denied/timed-out root probes so approval takes effect immediately.
                cachedRootAvailable = null
                cachedRootCheckedAtMs = 0L
            }
            result
        }
    }

    fun executeRootInstall(
        packageName: String,
        parts: List<InstallPart>,
        installerPackageName: String = BuildConfig.APPLICATION_ID,
        allowDowngrade: Boolean = false,
        bypassLowTargetSdkBlock: Boolean = false,
        verifiedBundle: VerifiedApkBundle? = null
    ): RootInstallResult {
        if (!ApkIntegrityVerifier.isValidPackageName(packageName)) {
            return RootInstallResult(false, details = "Invalid target package name: '$packageName'")
        }
        if (parts.isEmpty()) {
            return RootInstallResult(false, details = "No APK parts supplied for $packageName")
        }
        val userId = userIdProvider()
        if (userId < 0) {
            return RootInstallResult(false, details = "Invalid Android userId: $userId")
        }

        rootInstallLock.lock()
        var tempVerifyDir: File? = null
        try {
            val resolvedParts = mutableListOf<Triple<String, File, String?>>()
            val usedNames = HashSet<String>(parts.size)
            val maxBytes = maxStreamStagingBytes.coerceAtLeast(0L)
            var totalStagedBytes = 0L
            parts.forEachIndexed { index, part ->
                val safeName = ApkIntegrityVerifier.uniqueSafePartFileName(part.name, index, usedNames)
                val backing = part.backingFile
                if (backing != null && backing.isFile && backing.length() > 0L) {
                    val fileSize = backing.length()
                    if (fileSize > maxBytes - totalStagedBytes) {
                        tempVerifyDir?.let { runCatching { it.deleteRecursively() } }
                        tempVerifyDir = null
                        return RootInstallResult(
                            success = false,
                            details = "Root staged APK payload exceeds maximum allowed size ($maxBytes bytes)"
                        )
                    }
                    totalStagedBytes += fileSize
                    resolvedParts += Triple(safeName, backing, part.expectedSha256)
                } else {
                    val verifyDir = tempVerifyDir ?: run {
                        val baseCache = runCatching { context?.cacheDir }.getOrNull()
                            ?: File(System.getProperty("java.io.tmpdir") ?: ".", "apkup_root_verify")
                        File(baseCache, "root_install_verify_${UUID.randomUUID()}").apply { mkdirs() }.also {
                            tempVerifyDir = it
                        }
                    }
                    val stagedFile = File(verifyDir, safeName)
                    val raw = part.openStream()
                        ?: return RootInstallResult(false, details = "Null stream for $packageName ($safeName)")
                    val copied = try {
                        raw.use { input ->
                            stagedFile.outputStream().use { out ->
                                copyStreamBounded(
                                    input = input,
                                    out = out,
                                    alreadyStagedBytes = totalStagedBytes,
                                    maxTotalBytes = maxBytes
                                )
                            }
                        }
                    } catch (e: IOException) {
                        tempVerifyDir?.let { runCatching { it.deleteRecursively() } }
                        tempVerifyDir = null
                        return RootInstallResult(
                            success = false,
                            details = e.message ?: "Stream staging failed for $packageName ($safeName)"
                        )
                    }
                    totalStagedBytes += copied
                    if (!stagedFile.isFile || stagedFile.length() <= 0L) {
                        return RootInstallResult(false, details = "Empty stream for $packageName ($safeName)")
                    }
                    resolvedParts += Triple(safeName, stagedFile, part.expectedSha256)
                }
            }

            val canReuseVerifiedBundle = verifiedBundle != null &&
                verifiedBundle.matchesParts(
                    packageName = packageName,
                    parts = parts,
                    allowDowngrade = allowDowngrade,
                    requireInstalledVerification = true
                )

            // Defense-in-depth fail-closed APK integrity & signature verification before invoking su.
            // When a valid VerifiedApkBundle is supplied, skip redundant apksig/ZIP re-scanning and
            // instead enforce cryptographic TOCTOU verification inline while streaming to pm install-write.
            if (!canReuseVerifiedBundle) {
                try {
                    if (allowDowngrade) {
                        ApkIntegrityVerifier.verifyStagedApkFiles(
                            context = context,
                            expectedPackageName = packageName,
                            stagedFiles = resolvedParts.map { (_, file, sha256) -> file to sha256 },
                            allowDowngrade = true
                        )
                    } else {
                        integrityVerifier(
                            packageName,
                            resolvedParts.map { (_, file, sha256) -> file to sha256 }
                        )
                    }
                } catch (sec: ApkIntegrityException) {
                    runCatching { Log.e(TAG, "Blocked unsafe root install for $packageName (${sec.reason}): ${sec.message}") }
                    return RootInstallResult(
                        success = false,
                        failureReason = mapIntegrityReason(sec.reason),
                        details = sec.message ?: "APK integrity verification failed (${sec.reason})"
                    )
                }
            }

            val totalSize = resolvedParts.sumOf { (_, file, _) ->
                if (canReuseVerifiedBundle) {
                    verifiedBundle!!.findArtifactFor(file)?.sizeBytes ?: file.length()
                } else {
                    file.length()
                }
            }
            val createCmd = PrivilegedPmCommandBuilder.buildInstallCreateCommand(
                userId = userId,
                totalSizeBytes = totalSize,
                installerPackageName = installerPackageName,
                allowDowngrade = allowDowngrade,
                bypassLowTargetSdkBlock = bypassLowTargetSdkBlock
            )
            val createOut = runCatching { shellExecutor.runCommand(createCmd) }
                .getOrElse { err ->
                    return RootInstallResult(false, details = err.message ?: "su install-create failed")
                }

            val sessionId = if (createOut.exitCode == 0) parseSessionId(createOut.output) else null
            if (sessionId == null) {
                val reason = classifyPmFailureReason(createOut.output)
                return RootInstallResult(
                    success = false,
                    failureReason = reason,
                    details = "pm install-create failed: ${createOut.output}"
                )
            }

            var committed = false
            try {
                resolvedParts.forEach { (partName, file, partExpectedSha256) ->
                    val pinnedArtifact = if (canReuseVerifiedBundle) verifiedBundle!!.findArtifactFor(file) else null
                    val expectedSha256 = pinnedArtifact?.sha256
                        ?: ApkIntegrityVerifier.normalizeSha256Hex(partExpectedSha256)
                    val expectedSizeBytes = pinnedArtifact?.sizeBytes ?: file.length()
                    val writeCmd = "pm install-write -S $expectedSizeBytes $sessionId $partName -"
                    val writeOut = file.inputStream().use { rawInput ->
                        if (expectedSha256 != null) {
                            val verifyingInput = StreamingSha256InputStream(rawInput)
                            val out = shellExecutor.pipeToCommand(writeCmd, verifyingInput)
                            // Enforce TOCTOU cryptographic check BEFORE pm install-commit
                            verifyingInput.verifyMatchesOrThrow(
                                expectedSha256Raw = expectedSha256,
                                expectedSizeBytes = expectedSizeBytes,
                                partName = partName
                            )
                            out
                        } else {
                            shellExecutor.pipeToCommand(writeCmd, rawInput)
                        }
                    }
                    if (writeOut.exitCode != 0 && !writeOut.output.contains("Success", ignoreCase = true)) {
                        val reason = classifyPmFailureReason(writeOut.output)
                        return RootInstallResult(
                            success = false,
                            failureReason = reason,
                            details = "pm install-write ($partName) failed: ${writeOut.output}"
                        )
                    }
                }

                val commitOut = shellExecutor.runCommand("pm install-commit $sessionId")
                val succeeded = commitOut.exitCode == 0 && commitOut.output.contains("Success", ignoreCase = true)
                if (succeeded) {
                    committed = true
                    return RootInstallResult(success = true, details = commitOut.output)
                }
                val reason = classifyPmFailureReason(commitOut.output)
                return RootInstallResult(
                    success = false,
                    failureReason = reason,
                    details = "pm install-commit failed: ${commitOut.output}"
                )
            } catch (sec: ApkIntegrityException) {
                runCatching { Log.e(TAG, "TOCTOU integrity abort during root stream for $packageName (${sec.reason}): ${sec.message}") }
                return RootInstallResult(
                    success = false,
                    failureReason = mapIntegrityReason(sec.reason),
                    details = sec.message ?: "APK integrity verification failed while streaming (${sec.reason})"
                )
            } catch (t: Throwable) {
                runCatching { Log.w(TAG, "Root install threw for $packageName", t) }
                return RootInstallResult(false, details = t.message ?: t.javaClass.simpleName)
            } finally {
                if (!committed) {
                    runCatching { shellExecutor.runCommand("pm install-abandon $sessionId") }
                }
            }
        } finally {
            tempVerifyDir?.let { runCatching { it.deleteRecursively() } }
            rootInstallLock.unlock()
        }
    }

    /**
     * Clean Root rollback fallback: stages and verifies all backup parts first (fail-closed, even
     * for stream-only parts), then uninstalls the newer package and installs the backup via `su`.
     */
    fun executeCleanRootRollback(
        packageName: String,
        parts: List<InstallPart>,
        installerPackageName: String = BuildConfig.APPLICATION_ID,
        bypassLowTargetSdkBlock: Boolean = false
    ): RootInstallResult {
        if (!ApkIntegrityVerifier.isValidPackageName(packageName)) {
            return RootInstallResult(false, details = "Invalid target package name: '$packageName'")
        }
        if (parts.isEmpty()) {
            return RootInstallResult(false, details = "No APK parts supplied for $packageName")
        }
        val userId = userIdProvider()
        if (userId < 0) {
            return RootInstallResult(false, details = "Invalid Android userId: $userId")
        }

        rootInstallLock.lock()
        var tempVerifyDir: File? = null
        try {
            val verifiedParts = mutableListOf<InstallPart>()
            val stagedFiles = mutableListOf<Pair<File, String?>>()
            val usedNames = HashSet<String>(parts.size)
            val maxBytes = maxStreamStagingBytes.coerceAtLeast(0L)
            var totalStagedBytes = 0L
            parts.forEachIndexed { index, part ->
                val safeName = ApkIntegrityVerifier.uniqueSafePartFileName(part.name, index, usedNames)
                val backing = part.backingFile
                val stagedFile = if (backing != null && backing.isFile && backing.length() > 0L) {
                    val fileSize = backing.length()
                    if (fileSize > maxBytes - totalStagedBytes) {
                        tempVerifyDir?.let { runCatching { it.deleteRecursively() } }
                        tempVerifyDir = null
                        return RootInstallResult(
                            success = false,
                            details = "Root staged APK payload exceeds maximum allowed size ($maxBytes bytes)"
                        )
                    }
                    totalStagedBytes += fileSize
                    backing
                } else {
                    val verifyDir = tempVerifyDir ?: run {
                        val baseCache = runCatching { context?.cacheDir }.getOrNull()
                            ?: File(System.getProperty("java.io.tmpdir") ?: ".", "apkup_root_verify")
                        File(baseCache, "root_rollback_verify_${UUID.randomUUID()}").apply { mkdirs() }.also {
                            tempVerifyDir = it
                        }
                    }
                    val target = File(verifyDir, safeName)
                    val raw = part.openStream()
                        ?: return RootInstallResult(false, details = "Null stream for $packageName ($safeName)")
                    val copied = try {
                        raw.use { input ->
                            target.outputStream().use { out ->
                                copyStreamBounded(
                                    input = input,
                                    out = out,
                                    alreadyStagedBytes = totalStagedBytes,
                                    maxTotalBytes = maxBytes
                                )
                            }
                        }
                    } catch (e: IOException) {
                        tempVerifyDir?.let { runCatching { it.deleteRecursively() } }
                        tempVerifyDir = null
                        return RootInstallResult(
                            success = false,
                            details = e.message ?: "Stream staging failed for $packageName ($safeName)"
                        )
                    }
                    totalStagedBytes += copied
                    if (!target.isFile || target.length() <= 0L) {
                        return RootInstallResult(false, details = "Empty stream for $packageName ($safeName)")
                    }
                    target
                }
                stagedFiles += stagedFile to part.expectedSha256
                verifiedParts += InstallPart(
                    name = safeName,
                    sizeBytes = stagedFile.length(),
                    expectedSha256 = part.expectedSha256,
                    backingFile = stagedFile,
                    openStream = { stagedFile.inputStream() }
                )
            }

            try {
                ApkIntegrityVerifier.verifyStagedApkFiles(
                    context = context,
                    expectedPackageName = packageName,
                    stagedFiles = stagedFiles,
                    allowDowngrade = true
                )
            } catch (sec: ApkIntegrityException) {
                return RootInstallResult(
                    success = false,
                    failureReason = mapIntegrityReason(sec.reason),
                    details = sec.message ?: "Backup verification failed"
                )
            }

            val uninstallCmd = PrivilegedPmCommandBuilder.buildUninstallCommand(
                packageName = packageName,
                userId = userId
            )
            val uninstallOut = runCatching { shellExecutor.runCommand(uninstallCmd) }
                .getOrElse { err ->
                    return RootInstallResult(false, details = err.message ?: "su uninstall failed")
                }
            val alreadyAbsent = uninstallOut.output.contains("Unknown package", ignoreCase = true) ||
                uninstallOut.output.contains("not installed for", ignoreCase = true)
            val uninstallSucceeded = alreadyAbsent ||
                (uninstallOut.exitCode == 0 && !uninstallOut.output.contains("Failure", ignoreCase = true))
            if (!uninstallSucceeded) {
                val reason = classifyPmFailureReason(uninstallOut.output)
                    ?: InstallFailureReason.INSTALL_BLOCKED
                return RootInstallResult(
                    success = false,
                    failureReason = reason,
                    details = "pm uninstall failed: ${uninstallOut.output}"
                )
            }
            return executeRootInstall(
                packageName = packageName,
                parts = verifiedParts,
                installerPackageName = installerPackageName,
                allowDowngrade = true,
                bypassLowTargetSdkBlock = bypassLowTargetSdkBlock
            )
        } finally {
            tempVerifyDir?.let { runCatching { it.deleteRecursively() } }
            rootInstallLock.unlock()
        }
    }

    private fun mapIntegrityReason(reason: ApkIntegrityException.Reason): InstallFailureReason = when (reason) {
        ApkIntegrityException.Reason.SIGNATURE_MISMATCH -> InstallFailureReason.SIGNATURE_MISMATCH
        ApkIntegrityException.Reason.HASH_MISMATCH -> InstallFailureReason.INTEGRITY_HASH_MISMATCH
        ApkIntegrityException.Reason.PACKAGE_MISMATCH -> InstallFailureReason.INTEGRITY_PACKAGE_MISMATCH
        ApkIntegrityException.Reason.VERSION_DOWNGRADE -> InstallFailureReason.INTEGRITY_DOWNGRADE
        ApkIntegrityException.Reason.INVALID_ARCHIVE -> InstallFailureReason.INTEGRITY_INVALID_ARCHIVE
    }

    /**
     * Runs a strictly whitelisted, read-only `dumpsys activity <subcommand>` probe via Root
     * with a short timeout for the Smart Auto-Updates in-use guard.
     */
    internal fun runReadOnlyActivityDump(subcommand: String): String? {
        val safeSub = when (subcommand) {
            "activities", "recents" -> subcommand
            else -> return null
        }
        val res = runCatching {
            shellExecutor.runFilteredProbeCommand(
                command = "dumpsys activity $safeSub",
                timeoutSeconds = 3L,
                lineFilter = { line -> com.apkup.worker.AppInUseGuard.isRelevantDumpLine(safeSub, line) }
            )
        }.getOrNull() ?: return null
        return res.output.takeIf { res.exitCode == 0 && it.isNotBlank() }
    }
}
