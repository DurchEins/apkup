package com.apkup.util

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.zip.ZipFile

class ApkIntegrityException(
    message: String,
    val reason: Reason,
    cause: Throwable? = null,
    val isInternalVerifierError: Boolean = false,
    val installedSignersSha256: Set<String> = emptySet(),
    val archiveSignersSha256: Set<String> = emptySet()
) : SecurityException(message, cause) {

    enum class Reason {
        INVALID_ARCHIVE,
        HASH_MISMATCH,
        PACKAGE_MISMATCH,
        VERSION_DOWNGRADE,
        SIGNATURE_MISMATCH
    }
}

internal data class VerifiedInstalledAppInfo(
    val longVersionCode: Long,
    val activeSignersSha256: Set<String>,
    val hasMultipleSigners: Boolean
)

data class VerifiedApkArtifact(
    val file: File,
    val manifest: ParsedApkManifest,
    val signers: VerifiedApkSigners,
    val sha256: String,
    val sizeBytes: Long
) {
    internal val canonicalPath: String by lazy {
        runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
    }
}

/**
 * Immutable result of a single-pass, fail-closed verification of a staged base + split APK bundle.
 *
 * Carries per-file pinned SHA-256 digests and byte lengths so privileged (`Shizuku`, `Root`) and
 * standard (`PackageInstaller`) streams can enforce cryptographic TOCTOU verification inline via
 * [StreamingSha256InputStream] right before committing the session — without repeating full
 * `apksig` or `ZipFile` passes.
 */
data class VerifiedApkBundle(
    val expectedPackageName: String,
    val base: VerifiedApkArtifact,
    val splits: List<VerifiedApkArtifact>,
    val compatibility: ApkCompatibilityResult? = null,
    val allowDowngrade: Boolean = false,
    val verifyAgainstInstalled: Boolean = true
) {
    val allArtifacts: List<VerifiedApkArtifact>
        get() = listOf(base) + splits

    val bundledAbis: Set<String>
        get() = allArtifacts.flatMapTo(LinkedHashSet()) { it.manifest.bundledAbis }

    private val artifactsByCanonicalPath: Map<String, VerifiedApkArtifact> by lazy {
        allArtifacts.associateBy { it.canonicalPath }
    }

    fun findArtifactFor(file: File): VerifiedApkArtifact? {
        val key = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
        return artifactsByCanonicalPath[key]
    }

    /**
     * Strictly verifies that [parts] match this verified bundle 1:1 (same package, same downgrade
     * policy, installed-app check satisfied, exact file count, and every part backed by a unique
     * verified artifact file).
     */
    fun matchesParts(
        packageName: String,
        parts: List<InstallPart>,
        allowDowngrade: Boolean = false,
        requireInstalledVerification: Boolean = true
    ): Boolean {
        if (expectedPackageName != packageName) return false
        if (allowDowngrade && !this.allowDowngrade) return false
        if (!allowDowngrade && this.allowDowngrade) return false
        if (requireInstalledVerification && !verifyAgainstInstalled) return false
        if (parts.size != allArtifacts.size) return false

        val matchedPaths = HashSet<String>(parts.size)
        for (part in parts) {
            val backing = part.backingFile ?: return false
            if (!backing.isFile || backing.length() <= 0L) return false
            val artifact = findArtifactFor(backing) ?: return false
            if (!matchedPaths.add(artifact.canonicalPath)) return false
            val expectedPartHash = ApkIntegrityVerifier.normalizeSha256Hex(part.expectedSha256)
            if (expectedPartHash != null && !expectedPartHash.equals(artifact.sha256, ignoreCase = true)) {
                return false
            }
        }
        return matchedPaths.size == allArtifacts.size
    }
}

internal typealias VerifiedStagedBundle = VerifiedApkBundle

/**
 * Streaming SHA-256 + exact-byte-count wrapper used during `pm install-write` (Shizuku / Root)
 * and `PackageInstaller.Session.openWrite` to eliminate TOCTOU tampering windows between
 * single-pass verification and session commit.
 */
class StreamingSha256InputStream(
    delegate: InputStream
) : FilterInputStream(delegate) {
    private val digest: MessageDigest = MessageDigest.getInstance("SHA-256")
    var bytesRead: Long = 0L
        private set

    override fun read(): Int {
        val b = super.read()
        if (b >= 0) {
            digest.update(b.toByte())
            bytesRead++
        }
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val count = super.read(b, off, len)
        if (count > 0) {
            digest.update(b, off, count)
            bytesRead += count
        }
        return count
    }

    fun finishSha256Hex(): String =
        digest.digest().joinToString("") { "%02x".format(it) }

    fun verifyMatchesOrThrow(
        expectedSha256Raw: String,
        expectedSizeBytes: Long,
        partName: String
    ) {
        if (expectedSizeBytes >= 0L && bytesRead != expectedSizeBytes) {
            throw ApkIntegrityException(
                "TOCTOU size mismatch while streaming '$partName': expected $expectedSizeBytes bytes, streamed $bytesRead bytes",
                ApkIntegrityException.Reason.HASH_MISMATCH
            )
        }
        val actualSha256 = finishSha256Hex()
        ApkIntegrityVerifier.verifySha256Digest(
            actualSha256Raw = actualSha256,
            expectedSha256Raw = expectedSha256Raw,
            fileName = partName
        )
    }
}

/**
 * 100% Fail-Closed APK & Split-APK Integrity Verifier (F-01, F-02, CRIT-01, CRIT-02, Issue #72).
 *
 * Enforced invariants before ANY installation (`PackageInstaller`, `Shizuku`, or `Root`) and export:
 * 1. Sanitizes every split filename against path traversal and CLI flag injection (`-S` etc.).
 * 2. Validates SHA-256 file hash whenever `expectedSha256` is supplied.
 * 3. Parses binary `AndroidManifest.xml` in EVERY staged APK via [BinaryAndroidManifestParser]
 *    (Zip-Slip protection, single-manifest enforcement, size limits, namespace/resource-ID check).
 * 4. Requires manifest-based bundle integrity: exactly 1 base APK (no `split` attribute), unique
 *    split names, identical `packageName == expectedPackageName` across base + all splits, and
 *    matching `longVersionCode` (while allowing per-split `revisionCode`).
 * 5. Cryptographically verifies v1/v2/v3/v3.1 signatures on EVERY file (base + every split) via
 *    Google's official `apksig` (`ApksigVerifier`), ensuring non-empty signers on every split and
 *    exact active-signer equality with base.
 * 6. Cross-checks the base APK via `PackageManager.getPackageArchiveInfo` on Android without falsely
 *    rejecting valid config/feature splits when `getPackageArchiveInfo` returns `null` on Android 14–16.
 * 7. Blocks version-code downgrades and enforces directional X.509 / v3+ key-rotation compatibility
 *    against the installed app (forward rotation only; key rollback blocked).
 */
object ApkIntegrityVerifier {

    private const val MAX_PARALLEL_VERIFICATIONS = 4
    private val SAFE_PART_NAME_REGEX = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,120}\\.apk$")
    private val ANDROID_PACKAGE_NAME_REGEX =
        Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

    fun isValidPackageName(packageName: String?): Boolean =
        !packageName.isNullOrBlank() && ANDROID_PACKAGE_NAME_REGEX.matches(packageName)

    fun sanitizePartFileName(rawName: String, fallbackIndex: Int = 0): String {
        val simple = File(rawName).name.trim()
        val withExt = if (simple.endsWith(".apk", ignoreCase = true)) simple else "$simple.apk"
        val cleaned = withExt
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trimStart('-', '.')
        if (cleaned.isBlank() || cleaned.equals(".apk", ignoreCase = true) || !SAFE_PART_NAME_REGEX.matches(cleaned)) {
            return if (fallbackIndex == 0) "base.apk" else "split_$fallbackIndex.apk"
        }
        return cleaned
    }

    fun uniqueSafePartFileName(
        rawName: String,
        fallbackIndex: Int = 0,
        usedNamesLower: MutableSet<String>
    ): String {
        val candidate = sanitizePartFileName(rawName, fallbackIndex)
        if (usedNamesLower.add(candidate.lowercase(Locale.ROOT))) return candidate
        val stemNoExt = if (candidate.endsWith(".apk", ignoreCase = true)) {
            candidate.dropLast(4)
        } else {
            candidate
        }
        val baseStem = stemNoExt.take(100).ifBlank {
            if (fallbackIndex == 0) "base" else "split_$fallbackIndex"
        }
        var suffix = fallbackIndex.coerceAtLeast(1)
        while (true) {
            val disambiguated = "${baseStem}_$suffix.apk"
            if (usedNamesLower.add(disambiguated.lowercase(Locale.ROOT))) return disambiguated
            suffix++
        }
    }

    fun normalizeSha256Hex(raw: String?): String? {
        val cleaned = raw?.trim()
            ?.removePrefix("sha256:")
            ?.removePrefix("SHA256:")
            ?.replace(":", "")
            ?.replace(" ", "")
            ?.lowercase(Locale.ROOT)
            ?.takeIf { it.isNotEmpty() }
            ?: return null
        return if (cleaned.length == 64 && cleaned.all { it in '0'..'9' || it in 'a'..'f' }) {
            cleaned
        } else {
            null
        }
    }

    fun computeFileSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var read = input.read(buffer)
            while (read >= 0) {
                if (read > 0) digest.update(buffer, 0, read)
                read = input.read(buffer)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun verifySha256Digest(actualSha256Raw: String, expectedSha256Raw: String, fileName: String) {
        val normalizedExpected = normalizeSha256Hex(expectedSha256Raw)
            ?: throw ApkIntegrityException(
                "Malformed expected SHA-256 digest '$expectedSha256Raw' for $fileName",
                ApkIntegrityException.Reason.HASH_MISMATCH
            )
        val normalizedActual = normalizeSha256Hex(actualSha256Raw)
            ?: throw ApkIntegrityException(
                "Malformed actual SHA-256 digest '$actualSha256Raw' for $fileName",
                ApkIntegrityException.Reason.HASH_MISMATCH
            )
        if (!MessageDigest.isEqual(
                normalizedActual.toByteArray(Charsets.US_ASCII),
                normalizedExpected.toByteArray(Charsets.US_ASCII)
            )
        ) {
            throw ApkIntegrityException(
                "SHA-256 mismatch for $fileName: expected $normalizedExpected, got $normalizedActual",
                ApkIntegrityException.Reason.HASH_MISMATCH
            )
        }
    }

    fun verifyFileSha256(file: File, expectedSha256Raw: String) {
        val normalizedExpected = normalizeSha256Hex(expectedSha256Raw)
            ?: throw ApkIntegrityException(
                "Malformed expected SHA-256 digest '$expectedSha256Raw' for ${file.name}",
                ApkIntegrityException.Reason.HASH_MISMATCH
            )
        val actual = computeFileSha256(file)
        verifySha256Digest(actual, normalizedExpected, file.name)
    }

    /**
     * Pure certificate-match evaluator (also directly unit-testable without Android framework).
     */
    internal fun verifySignerCompatibility(
        installedSigners: Set<String>,
        candidateSigners: Set<String>,
        candidateHasMultipleSigners: Boolean,
        candidateRotationLineage: Set<String>
    ): Boolean = verifySignerCompatibilityOrdered(
        installedSigners = installedSigners,
        candidateSigners = candidateSigners,
        candidateHasMultipleSigners = candidateHasMultipleSigners,
        orderedCandidateLineage = candidateRotationLineage.toList()
    )

    /**
     * Strictly directional certificate-match evaluator using ordered rotation lineage (oldest -> newest).
     */
    internal fun verifySignerCompatibilityOrdered(
        installedSigners: Set<String>,
        candidateSigners: Set<String>,
        candidateHasMultipleSigners: Boolean,
        orderedCandidateLineage: List<String>
    ): Boolean {
        val normInstalled = installedSigners
            .map { it.lowercase(Locale.ROOT) }
            .filter { it.isNotBlank() && it != ApkSignatureVerifier.EMPTY_SHA256 }
            .toSet()
        val normCandidate = candidateSigners
            .map { it.lowercase(Locale.ROOT) }
            .filter { it.isNotBlank() && it != ApkSignatureVerifier.EMPTY_SHA256 }
            .toSet()
        if (normInstalled.isEmpty() || normCandidate.isEmpty()) {
            return false
        }
        if (normInstalled == normCandidate) {
            return true
        }
        // Directional APK Signature Scheme v3/v3.1 key rotation:
        // Only allow forward rotation where installedCert strictly precedes candidateCert in the verified lineage.
        if (!candidateHasMultipleSigners && normInstalled.size == 1 && normCandidate.size == 1) {
            val normLineage = orderedCandidateLineage
                .map { it.lowercase(Locale.ROOT) }
                .filter { it.isNotBlank() && it != ApkSignatureVerifier.EMPTY_SHA256 }
            val installedCert = normInstalled.single()
            val candidateCert = normCandidate.single()
            val installedIndex = normLineage.indexOf(installedCert)
            val candidateIndex = normLineage.indexOf(candidateCert)
            if (installedIndex >= 0 && candidateIndex > installedIndex) {
                return true
            }
        }
        return false
    }

    /**
     * Performs full fail-closed verification on staged APK files before handing them to Shizuku,
     * Root, PackageInstaller, or SAF export.
     */
    fun verifyStagedApkFiles(
        context: Context?,
        expectedPackageName: String,
        stagedFiles: List<Pair<File, String?>>,
        allowSameVersionCode: Boolean = true,
        allowDowngrade: Boolean = false,
        verifyAgainstInstalled: Boolean = true
    ) {
        verifyAndInspectStagedBundle(
            context = context,
            expectedPackageName = expectedPackageName,
            stagedFiles = stagedFiles,
            allowSameVersionCode = allowSameVersionCode,
            allowDowngrade = allowDowngrade,
            verifyAgainstInstalled = verifyAgainstInstalled
        )
    }

    /**
     * Single-pass fail-closed verification + compatibility inspection of staged APK files.
     *
     * Returns an immutable [VerifiedApkBundle] carrying pinned per-file SHA-256 digests, byte
     * sizes, parsed manifests, `apksig` signers, and [ApkCompatibilityResult] (reusing the single
     * `PackageManager.getPackageArchiveInfo` call on the base APK and the native ABIs collected
     * during manifest ZIP scanning). Returns `null` only in pure-JVM unit tests without an
     * Android `PackageManager`.
     */
    fun verifyAndInspectStagedBundle(
        context: Context?,
        expectedPackageName: String,
        stagedFiles: List<Pair<File, String?>>,
        precomputedSha256ByFile: Map<File, String> = emptyMap(),
        allowSameVersionCode: Boolean = true,
        allowDowngrade: Boolean = false,
        verifyAgainstInstalled: Boolean = true,
        deviceSdkInt: Int = Build.VERSION.SDK_INT,
        deviceSupportedAbis: List<String> = Build.SUPPORTED_ABIS?.toList().orEmpty()
    ): VerifiedApkBundle? {
        val resolvedHashes = validateBasicStagedInputs(
            expectedPackageName = expectedPackageName,
            stagedFiles = stagedFiles,
            precomputedSha256ByFile = precomputedSha256ByFile
        )

        val isAndroidRuntime = Build.FINGERPRINT != null
        val ctx = context ?: if (isAndroidRuntime) {
            throw ApkIntegrityException(
                "Missing Android Context for APK integrity verification",
                ApkIntegrityException.Reason.INVALID_ARCHIVE
            )
        } else {
            return null
        }

        val pm: PackageManager? = runCatching { ctx.packageManager }.getOrNull()
        if (pm == null) {
            if (isAndroidRuntime) {
                throw ApkIntegrityException(
                    "Android PackageManager unavailable for APK integrity verification",
                    ApkIntegrityException.Reason.INVALID_ARCHIVE
                )
            }
            // Pure JVM unit-test fallback with dummy ContextWrapper(null)
            for ((file, _) in stagedFiles) {
                val hasManifest = runCatching {
                    ZipFile(file).use { zip -> zip.getEntry("AndroidManifest.xml") != null }
                }.getOrDefault(false)
                if (!hasManifest) {
                    throw ApkIntegrityException(
                        "Staged file '${file.name}' is not a valid Android APK (missing AndroidManifest.xml)",
                        ApkIntegrityException.Reason.INVALID_ARCHIVE
                    )
                }
            }
            return null
        }

        val installedInfo = if (verifyAgainstInstalled) {
            getInstalledPackageInfoStrict(pm, expectedPackageName)
        } else {
            null
        }
        val installedSummary = installedInfo?.let { info ->
            val signers = extractActiveSignersSha256(info)
            if (signers.isEmpty()) {
                throw ApkIntegrityException(
                    "Installed package '$expectedPackageName' returned empty signing certificates",
                    ApkIntegrityException.Reason.SIGNATURE_MISMATCH
                )
            }
            VerifiedInstalledAppInfo(
                longVersionCode = info.longVersionCode,
                activeSignersSha256 = signers,
                hasMultipleSigners = info.signingInfo?.hasMultipleSigners() == true
            )
        }

        val verifiedBundle = verifyStagedApkSetOffline(
            expectedPackageName = expectedPackageName,
            stagedFiles = stagedFiles,
            precomputedSha256ByFile = resolvedHashes,
            allowSameVersionCode = allowSameVersionCode,
            allowDowngrade = allowDowngrade,
            installedApp = installedSummary,
            verifyAgainstInstalled = verifyAgainstInstalled,
            platformSdkVersion = ApksigVerifier.defaultPlatformSdkVersion()
        )

        // Hybrid 1A platform cross-check on the manifest-identified base APK.
        // Splits are already cryptographically + structurally verified by apksig + BinaryAndroidManifestParser;
        // Android 14–16 PackageManager.getPackageArchiveInfo legitimately returns null for config/feature splits.
        val baseFile = verifiedBundle.base.file
        val baseArchiveInfo = getArchivePackageInfoCompat(pm, baseFile)
            ?: throw ApkIntegrityException(
                "Android PackageManager rejected archive '${baseFile.name}' (corrupt APK or invalid signature)",
                ApkIntegrityException.Reason.INVALID_ARCHIVE
            )

        if (baseArchiveInfo.packageName != expectedPackageName) {
            throw ApkIntegrityException(
                "APK package mismatch: expected '$expectedPackageName', got '${baseArchiveInfo.packageName}'",
                ApkIntegrityException.Reason.PACKAGE_MISMATCH
            )
        }

        val pmBaseSigners = extractActiveSignersSha256(baseArchiveInfo)
        if (pmBaseSigners.isEmpty()) {
            throw ApkIntegrityException(
                "Downloaded APK '${baseFile.name}' has no valid X.509 signing certificates",
                ApkIntegrityException.Reason.SIGNATURE_MISMATCH,
                installedSignersSha256 = installedSummary?.activeSignersSha256.orEmpty()
            )
        }
        val pmLineageSigners = extractLineageSignersSha256(baseArchiveInfo)
        if (!isPlatformAndApksigSignerAgreement(pmBaseSigners, verifiedBundle.base.signers, pmLineageSigners)) {
            throw ApkIntegrityException(
                formatPlatformApksigDisagreementDetail(
                    baseFileName = baseFile.name,
                    pmBaseSigners = pmBaseSigners,
                    apksigSigners = verifiedBundle.base.signers,
                    pmLineageSigners = pmLineageSigners
                ),
                ApkIntegrityException.Reason.SIGNATURE_MISMATCH,
                installedSignersSha256 = installedSummary?.activeSignersSha256.orEmpty(),
                archiveSignersSha256 = verifiedBundle.base.signers.activeSignersSha256
            )
        }

        if (installedInfo != null && verifiedBundle.base.manifest.longVersionCode == null && !allowDowngrade) {
            val installedVersionCode = installedInfo.longVersionCode
            val candidateVersionCode = baseArchiveInfo.longVersionCode
            val isDowngrade = if (allowSameVersionCode) {
                candidateVersionCode < installedVersionCode
            } else {
                candidateVersionCode <= installedVersionCode
            }
            if (isDowngrade) {
                throw ApkIntegrityException(
                    "Blocked version downgrade for $expectedPackageName: candidate=$candidateVersionCode < installed=$installedVersionCode",
                    ApkIntegrityException.Reason.VERSION_DOWNGRADE
                )
            }
        }

        val compatibility = baseArchiveInfo.applicationInfo?.let { appInfo ->
            ApkCompatibilityChecker.evaluate(
                minSdkVersion = appInfo.minSdkVersion,
                targetSdkVersion = appInfo.targetSdkVersion,
                bundledAbis = verifiedBundle.bundledAbis,
                deviceSdkInt = deviceSdkInt,
                deviceSupportedAbis = deviceSupportedAbis
            )
        } ?: ApkCompatibilityResult(
            isCompatible = false,
            failureReason = ApkCompatibilityResult.FailureReason.UNREADABLE_ARCHIVE,
            deviceAbis = deviceSupportedAbis
        )

        return verifiedBundle.copy(compatibility = compatibility)
    }

    /**
     * Full JVM-testable fail-closed verification pipeline (Manifest + ZIP + apksig + Split + Installed checks)
     * without requiring Android framework `PackageManager`.
     */
    internal fun verifyStagedApkSetOffline(
        expectedPackageName: String,
        stagedFiles: List<Pair<File, String?>>,
        precomputedSha256ByFile: Map<File, String> = emptyMap(),
        allowSameVersionCode: Boolean = true,
        allowDowngrade: Boolean = false,
        installedApp: VerifiedInstalledAppInfo? = null,
        verifyAgainstInstalled: Boolean = installedApp != null,
        platformSdkVersion: Int = ApksigVerifier.defaultPlatformSdkVersion()
    ): VerifiedStagedBundle {
        val resolvedHashes = validateBasicStagedInputs(
            expectedPackageName = expectedPackageName,
            stagedFiles = stagedFiles,
            precomputedSha256ByFile = precomputedSha256ByFile
        )

        val filesOnly = stagedFiles.map { it.first }
        val artifacts = verifyEachArtifact(filesOnly, resolvedHashes, platformSdkVersion)

        for (artifact in artifacts) {
            if (artifact.manifest.packageName != expectedPackageName) {
                throw ApkIntegrityException(
                    "APK '${artifact.file.name}' package '${artifact.manifest.packageName}' != '$expectedPackageName'",
                    ApkIntegrityException.Reason.PACKAGE_MISMATCH
                )
            }
        }

        val baseArtifacts = artifacts.filter { it.manifest.isBase }
        if (baseArtifacts.size != 1) {
            throw ApkIntegrityException(
                "Expected exactly 1 base APK (without split attribute) for $expectedPackageName, found ${baseArtifacts.size}",
                ApkIntegrityException.Reason.INVALID_ARCHIVE
            )
        }
        val base = baseArtifacts.single()
        val splits = artifacts.filterNot { it.manifest.isBase }

        val seenSplitNames = HashSet<String>(splits.size)
        for (split in splits) {
            val splitName = split.manifest.splitName
                ?: throw ApkIntegrityException(
                    "Split APK '${split.file.name}' is missing split name",
                    ApkIntegrityException.Reason.INVALID_ARCHIVE
                )
            if (!seenSplitNames.add(splitName)) {
                throw ApkIntegrityException(
                    "Duplicate split name '$splitName' in staged bundle for $expectedPackageName",
                    ApkIntegrityException.Reason.INVALID_ARCHIVE
                )
            }
            val baseVersion = base.manifest.longVersionCode
            val splitVersion = split.manifest.longVersionCode
            if (baseVersion != null && splitVersion != null && splitVersion != baseVersion) {
                throw ApkIntegrityException(
                    "Split APK '${split.file.name}' versionCode ($splitVersion) does not match base ($baseVersion)",
                    ApkIntegrityException.Reason.INVALID_ARCHIVE
                )
            }
            // Strictly reject empty split signers or mismatch vs base (fixes fail-open on empty signers)
            if (split.signers.activeSignersSha256.isEmpty() ||
                split.signers.activeSignersSha256 != base.signers.activeSignersSha256
            ) {
                throw ApkIntegrityException(
                    "Split APK '${split.file.name}' signing certificate does not match ${base.file.name}",
                    ApkIntegrityException.Reason.SIGNATURE_MISMATCH,
                    installedSignersSha256 = installedApp?.activeSignersSha256.orEmpty(),
                    archiveSignersSha256 = split.signers.activeSignersSha256
                )
            }
        }

        if (installedApp != null) {
            val candidateVersion = base.manifest.longVersionCode
            if (!allowDowngrade && candidateVersion != null) {
                val isDowngrade = if (allowSameVersionCode) {
                    candidateVersion < installedApp.longVersionCode
                } else {
                    candidateVersion <= installedApp.longVersionCode
                }
                if (isDowngrade) {
                    throw ApkIntegrityException(
                        "Blocked version downgrade for $expectedPackageName: candidate=$candidateVersion < installed=${installedApp.longVersionCode}",
                        ApkIntegrityException.Reason.VERSION_DOWNGRADE
                    )
                }
            }

            val compatible = verifySignerCompatibilityOrdered(
                installedSigners = installedApp.activeSignersSha256,
                candidateSigners = base.signers.activeSignersSha256,
                candidateHasMultipleSigners = base.signers.hasMultipleSigners,
                orderedCandidateLineage = base.signers.orderedLineageSha256
            )
            if (!compatible) {
                throw ApkIntegrityException(
                    "Signing certificate mismatch for $expectedPackageName! Installed signer(s) do not match downloaded APK.",
                    ApkIntegrityException.Reason.SIGNATURE_MISMATCH,
                    installedSignersSha256 = installedApp.activeSignersSha256,
                    archiveSignersSha256 = base.signers.activeSignersSha256
                )
            }
        }

        return VerifiedApkBundle(
            expectedPackageName = expectedPackageName,
            base = base,
            splits = splits,
            compatibility = null,
            allowDowngrade = allowDowngrade,
            verifyAgainstInstalled = verifyAgainstInstalled
        )
    }

    private fun validateBasicStagedInputs(
        expectedPackageName: String,
        stagedFiles: List<Pair<File, String?>>,
        precomputedSha256ByFile: Map<File, String> = emptyMap()
    ): Map<File, String> {
        if (!isValidPackageName(expectedPackageName)) {
            throw ApkIntegrityException(
                "Invalid target package name: '$expectedPackageName'",
                ApkIntegrityException.Reason.PACKAGE_MISMATCH
            )
        }
        if (stagedFiles.isEmpty()) {
            throw ApkIntegrityException(
                "No staged APK files to verify for $expectedPackageName",
                ApkIntegrityException.Reason.INVALID_ARCHIVE
            )
        }
        val resolvedHashes = LinkedHashMap<File, String>(stagedFiles.size)
        for ((file, expectedHash) in stagedFiles) {
            if (!file.isFile || file.length() <= 0L) {
                throw ApkIntegrityException(
                    "Staged APK file is missing or empty: ${file.name}",
                    ApkIntegrityException.Reason.INVALID_ARCHIVE
                )
            }
            val precomputed = normalizeSha256Hex(precomputedSha256ByFile[file])
            if (!expectedHash.isNullOrBlank()) {
                val actual = precomputed ?: computeFileSha256(file)
                verifySha256Digest(actual, expectedHash, file.name)
                resolvedHashes[file] = actual
            } else if (precomputed != null) {
                resolvedHashes[file] = precomputed
            }
        }
        return resolvedHashes
    }

    private fun verifyEachArtifact(
        files: List<File>,
        resolvedHashes: Map<File, String>,
        platformSdkVersion: Int
    ): List<VerifiedApkArtifact> {
        if (files.size <= 1) {
            return files.map { file -> verifySingleArtifact(file, resolvedHashes[file], platformSdkVersion) }
        }
        val poolSize = minOf(MAX_PARALLEL_VERIFICATIONS, files.size)
        val semaphore = Semaphore(poolSize)
        val executor = Executors.newFixedThreadPool(poolSize)
        try {
            val futures = files.map { file ->
                executor.submit(Callable {
                    semaphore.acquire()
                    try {
                        verifySingleArtifact(file, resolvedHashes[file], platformSdkVersion)
                    } finally {
                        semaphore.release()
                    }
                })
            }
            return futures.map { future ->
                try {
                    future.get()
                } catch (execEx: java.util.concurrent.ExecutionException) {
                    val cause = execEx.cause
                    if (cause is ApkIntegrityException) throw cause
                    throw ApkIntegrityException(
                        "APK verification failed: ${cause?.message ?: execEx.message}",
                        ApkIntegrityException.Reason.INVALID_ARCHIVE,
                        cause ?: execEx
                    )
                }
            }
        } finally {
            executor.shutdownNow()
        }
    }

    private fun verifySingleArtifact(
        file: File,
        precomputedSha256: String?,
        platformSdkVersion: Int
    ): VerifiedApkArtifact {
        val manifest = BinaryAndroidManifestParser.parseFromApkFile(file)
        val signers = ApksigVerifier.verifyApkSignature(file, platformSdkVersion)
        val sha256 = precomputedSha256 ?: computeFileSha256(file)
        return VerifiedApkArtifact(
            file = file,
            manifest = manifest,
            signers = signers,
            sha256 = sha256,
            sizeBytes = file.length()
        )
    }

    fun extractActiveSignersSha256(info: PackageInfo): Set<String> {
        val signing = info.signingInfo ?: return emptySet()
        val rawSigners = if (signing.hasMultipleSigners()) {
            signing.apkContentsSigners
        } else {
            signing.apkContentsSigners?.takeIf { it.isNotEmpty() }
                ?: signing.signingCertificateHistory?.lastOrNull()?.let { arrayOf(it) }
        }
        return rawSigners
            ?.map { it.toByteArray().toSha256().lowercase(Locale.ROOT) }
            ?.filter { it.isNotBlank() && it != ApkSignatureVerifier.EMPTY_SHA256 }
            ?.toSet()
            .orEmpty()
    }

    fun extractLineageSignersSha256(info: PackageInfo): Set<String> {
        val signing = info.signingInfo ?: return emptySet()
        if (signing.hasMultipleSigners()) return emptySet()
        val history = signing.signingCertificateHistory
            ?.map { it.toByteArray().toSha256().lowercase(Locale.ROOT) }
            ?.filter { it.isNotBlank() && it != ApkSignatureVerifier.EMPTY_SHA256 }
            ?.toSet()
            .orEmpty()
        return history + extractActiveSignersSha256(info)
    }

    /**
     * Cross-checks the active signer(s) reported by Android's `PackageManager.getPackageArchiveInfo`
     * against the cryptographically verified `apksig` result.
     *
     * Exact set equality always passes. For single-signer v3/v3.1 key rotation, some Android/OEM
     * builds (e.g. Android 17 / HyperOS 4) may surface a different member of the same rotation
     * lineage than `apksig` selects for the platform SDK; we allow that ONLY when both single
     * signers belong to the exact same cryptographically verified `apksig` rotation lineage (and
     * any non-empty PM lineage also contains `apksig`'s active signer).
     */
    internal fun isPlatformAndApksigSignerAgreement(
        pmBaseSigners: Set<String>,
        apksigSigners: VerifiedApkSigners,
        pmLineageSigners: Set<String> = emptySet()
    ): Boolean {
        if (pmBaseSigners.isEmpty() || apksigSigners.activeSignersSha256.isEmpty()) return false
        if (pmBaseSigners == apksigSigners.activeSignersSha256) return true
        if (apksigSigners.hasMultipleSigners ||
            pmBaseSigners.size != 1 ||
            apksigSigners.activeSignersSha256.size != 1
        ) {
            return false
        }
        val verifiedLineage = apksigSigners.orderedLineageSha256.toSet()
        if (verifiedLineage.size < 2) return false
        val bothInVerifiedLineage =
            pmBaseSigners.all { it in verifiedLineage } &&
                apksigSigners.activeSignersSha256.all { it in verifiedLineage }
        if (!bothInVerifiedLineage) return false
        return pmLineageSigners.isEmpty() ||
            apksigSigners.activeSignersSha256.all { it in pmLineageSigners }
    }

    internal fun formatPlatformApksigDisagreementDetail(
        baseFileName: String,
        pmBaseSigners: Set<String>,
        apksigSigners: VerifiedApkSigners,
        pmLineageSigners: Set<String>
    ): String {
        val pmSummary = pmBaseSigners.sorted().joinToString(",") { it.take(8) }
        val apksigSummary = apksigSigners.activeSignersSha256.sorted().joinToString(",") { it.take(8) }
        return "Base APK '$baseFileName' signature disagreement between PackageManager and apksig " +
            "(scheme=${apksigSigners.schemeUsed}, pm=[$pmSummary], apksig=[$apksigSummary], " +
            "apksigLineage=${apksigSigners.orderedLineageSha256.size}, pmLineage=${pmLineageSigners.size})"
    }

    private fun getArchivePackageInfoCompat(pm: PackageManager, apkFile: File): PackageInfo? = runCatching {
        @Suppress("DEPRECATION")
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(
                apkFile.absolutePath,
                PackageManager.PackageInfoFlags.of(flags.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
        }
    }.getOrNull()

    private fun getInstalledPackageInfoStrict(pm: PackageManager, packageName: String): PackageInfo? =
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            }
        } catch (_: PackageManager.NameNotFoundException) {
            null
        } catch (t: Throwable) {
            throw ApkIntegrityException(
                "Unable to inspect installed package '$packageName': ${t.message ?: t.javaClass.simpleName}",
                ApkIntegrityException.Reason.INVALID_ARCHIVE,
                t
            )
        }
}
