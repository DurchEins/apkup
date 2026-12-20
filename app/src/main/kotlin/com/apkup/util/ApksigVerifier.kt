package com.apkup.util

import android.os.Build
import com.android.apksig.ApkVerifier
import com.android.apksig.SigningCertificateLineage
import com.android.apksig.apk.ApkFormatException
import java.io.File
import java.security.cert.X509Certificate
import java.util.Locale

/**
 * Result of cryptographic APK verification via Google's official `apksig` (`ApkVerifier`).
 *
 * @property activeSignersSha256 Active signing certificate SHA-256 hex fingerprints (lowercase).
 * @property orderedLineageSha256 Ordered v3/v3.1 rotation lineage oldest -> newest (empty if unrotated).
 * @property hasMultipleSigners True if signed simultaneously by multiple certificates (v1/v2 multi-signer).
 * @property schemeUsed Highest verified APK Signature Scheme ("v3.1", "v3", "v2", "v1").
 */
data class VerifiedApkSigners(
    val activeSignersSha256: Set<String>,
    val orderedLineageSha256: List<String>,
    val hasMultipleSigners: Boolean,
    val schemeUsed: String
)

/**
 * Cryptographic APK signature verifier powered by `com.android.tools.build:apksig`.
 *
 * Used for both base and split APKs so non-base splits (which Android's
 * `PackageManager.getPackageArchiveInfo` legitimately fails to parse on Android 14–16)
 * still undergo full v1/v2/v3/v3.1 signature, digest, and key-rotation verification.
 */
object ApksigVerifier {

    internal const val DEFAULT_JVM_TEST_PLATFORM_SDK = 34

    internal fun defaultPlatformSdkVersion(): Int {
        val sdk = Build.VERSION.SDK_INT
        return if (sdk >= 29) sdk else DEFAULT_JVM_TEST_PLATFORM_SDK
    }

    fun verifyApkSignature(
        apkFile: File,
        platformSdkVersion: Int = defaultPlatformSdkVersion()
    ): VerifiedApkSigners = verifyApkSignatureInternal(
        apkFile = apkFile,
        platformSdkVersion = platformSdkVersion,
        verifyRunner = { file, sdk ->
            ApkVerifier.Builder(file)
                .setMinCheckedPlatformVersion(sdk)
                .setMaxCheckedPlatformVersion(sdk)
                .build()
                .verify()
        }
    )

    internal fun verifyApkSignatureInternal(
        apkFile: File,
        platformSdkVersion: Int = defaultPlatformSdkVersion(),
        verifyRunner: (File, Int) -> ApkVerifier.Result
    ): VerifiedApkSigners {
        if (!apkFile.isFile || apkFile.length() <= 0L) {
            throw ApkIntegrityException(
                "APK file '${apkFile.name}' is missing or empty",
                ApkIntegrityException.Reason.INVALID_ARCHIVE
            )
        }

        val clampedSdk = platformSdkVersion.coerceAtLeast(29)
        val result = try {
            verifyRunner(apkFile, clampedSdk)
        } catch (formatErr: ApkFormatException) {
            throw ApkIntegrityException(
                "Malformed APK format in '${apkFile.name}': ${formatErr.message ?: "corrupt archive"}",
                ApkIntegrityException.Reason.INVALID_ARCHIVE,
                formatErr
            )
        } catch (integrity: ApkIntegrityException) {
            throw integrity
        } catch (t: Throwable) {
            val exceptionClass = t.javaClass.name
            val detail = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
            AppJournal.record(
                "Security",
                "Internal apksig verifier error for '${apkFile.name}' ($exceptionClass): $detail"
            )
            throw ApkIntegrityException(
                "Internal verifier error for '${apkFile.name}' ($exceptionClass): $detail",
                ApkIntegrityException.Reason.SIGNATURE_MISMATCH,
                t,
                isInternalVerifierError = true
            )
        }

        if (!result.isVerified) {
            val errorSummary = result.allErrors
                .take(3)
                .joinToString("; ") { it.toString() }
                .ifBlank { "APK signature verification failed" }
            throw ApkIntegrityException(
                "Signature verification failed for '${apkFile.name}': $errorSummary",
                ApkIntegrityException.Reason.SIGNATURE_MISMATCH
            )
        }

        val activeCerts: List<X509Certificate>
        val lineage: SigningCertificateLineage?
        val schemeUsed: String

        when {
            result.isVerifiedUsingV31Scheme && result.v31SchemeSigners.isNotEmpty() -> {
                schemeUsed = "v3.1"
                val matchingSigners = result.v31SchemeSigners.filter {
                    clampedSdk in it.minSdkVersion..it.maxSdkVersion
                }
                val matchingCerts = matchingSigners.mapNotNull { it.certificate }
                activeCerts = matchingCerts.ifEmpty {
                    result.signerCertificates?.takeIf { it.isNotEmpty() }
                        ?: result.v31SchemeSigners.mapNotNull { it.certificate }
                }
                lineage = matchingSigners.firstNotNullOfOrNull { it.signingCertificateLineage }
                    ?: result.v31SchemeSigners.firstNotNullOfOrNull { it.signingCertificateLineage }
                    ?: result.signingCertificateLineage
            }
            result.isVerifiedUsingV3Scheme && result.v3SchemeSigners.isNotEmpty() -> {
                schemeUsed = "v3"
                val matchingSigners = result.v3SchemeSigners.filter {
                    clampedSdk in it.minSdkVersion..it.maxSdkVersion
                }
                val matchingCerts = matchingSigners.mapNotNull { it.certificate }
                activeCerts = matchingCerts.ifEmpty {
                    result.signerCertificates?.takeIf { it.isNotEmpty() }
                        ?: result.v3SchemeSigners.mapNotNull { it.certificate }
                }
                lineage = matchingSigners.firstNotNullOfOrNull { it.signingCertificateLineage }
                    ?: result.v3SchemeSigners.firstNotNullOfOrNull { it.signingCertificateLineage }
                    ?: result.signingCertificateLineage
            }
            result.isVerifiedUsingV2Scheme && result.v2SchemeSigners.isNotEmpty() -> {
                schemeUsed = "v2"
                activeCerts = result.v2SchemeSigners.mapNotNull { it.certificate }
                lineage = null
            }
            result.isVerifiedUsingV1Scheme && result.v1SchemeSigners.isNotEmpty() -> {
                schemeUsed = "v1"
                activeCerts = result.v1SchemeSigners.mapNotNull { it.certificate }
                lineage = null
            }
            else -> {
                schemeUsed = "unknown"
                activeCerts = result.signerCertificates.orEmpty()
                lineage = result.signingCertificateLineage
            }
        }

        val activeSha256 = activeCerts
            .map { it.encoded.toSha256().lowercase(Locale.ROOT) }
            .filter { it.isNotBlank() && it != ApkSignatureVerifier.EMPTY_SHA256 }
            .toSet()

        if (activeSha256.isEmpty()) {
            throw ApkIntegrityException(
                "APK '${apkFile.name}' has no verified X.509 signing certificates",
                ApkIntegrityException.Reason.SIGNATURE_MISMATCH
            )
        }

        val orderedLineage = lineage?.certificatesInLineage
            ?.map { it.encoded.toSha256().lowercase(Locale.ROOT) }
            ?.filter { it.isNotBlank() && it != ApkSignatureVerifier.EMPTY_SHA256 }
            .orEmpty()

        return VerifiedApkSigners(
            activeSignersSha256 = activeSha256,
            orderedLineageSha256 = orderedLineage,
            hasMultipleSigners = activeSha256.size > 1,
            schemeUsed = schemeUsed
        )
    }
}
