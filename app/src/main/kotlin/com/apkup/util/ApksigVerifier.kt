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
            throw buildUnverifiedSignatureException(
                apkFileName = apkFile.name,
                errorStrings = result.allErrors.map { it.toString() }
            )
        }

        return extractVerifiedApkSigners(
            apkFileName = apkFile.name,
            clampedSdk = clampedSdk,
            isV31 = result.isVerifiedUsingV31Scheme,
            v31Signers = result.v31SchemeSigners.map {
                RawSchemeSigner(it.minSdkVersion, it.maxSdkVersion, it.certificate, it.signingCertificateLineage)
            },
            isV3 = result.isVerifiedUsingV3Scheme,
            v3Signers = result.v3SchemeSigners.map {
                RawSchemeSigner(it.minSdkVersion, it.maxSdkVersion, it.certificate, it.signingCertificateLineage)
            },
            isV2 = result.isVerifiedUsingV2Scheme,
            v2Certs = result.v2SchemeSigners.mapNotNull { it.certificate },
            isV1 = result.isVerifiedUsingV1Scheme,
            v1Certs = result.v1SchemeSigners.mapNotNull { it.certificate },
            fallbackSignerCerts = result.signerCertificates,
            fallbackLineage = result.signingCertificateLineage
        )
    }

    internal data class RawSchemeSigner(
        val minSdkVersion: Int,
        val maxSdkVersion: Int,
        val certificate: X509Certificate?,
        val signingCertificateLineage: SigningCertificateLineage?
    )

    internal fun buildUnverifiedSignatureException(
        apkFileName: String,
        errorStrings: List<String>
    ): ApkIntegrityException {
        val errorSummary = errorStrings
            .take(3)
            .joinToString("; ")
            .ifBlank { "APK signature verification failed" }
        return ApkIntegrityException(
            "Signature verification failed for '$apkFileName': $errorSummary",
            ApkIntegrityException.Reason.SIGNATURE_MISMATCH
        )
    }

    internal fun extractVerifiedApkSigners(
        apkFileName: String,
        clampedSdk: Int,
        isV31: Boolean,
        v31Signers: List<RawSchemeSigner>,
        isV3: Boolean,
        v3Signers: List<RawSchemeSigner>,
        isV2: Boolean,
        v2Certs: List<X509Certificate>,
        isV1: Boolean,
        v1Certs: List<X509Certificate>,
        fallbackSignerCerts: List<X509Certificate>?,
        fallbackLineage: SigningCertificateLineage?
    ): VerifiedApkSigners {
        val activeCerts: List<X509Certificate>
        val lineage: SigningCertificateLineage?
        val schemeUsed: String

        when {
            isV31 && v31Signers.isNotEmpty() -> {
                schemeUsed = "v3.1"
                val matchingSigners = v31Signers.filter {
                    clampedSdk in it.minSdkVersion..it.maxSdkVersion
                }
                val matchingCerts = matchingSigners.mapNotNull { it.certificate }
                activeCerts = matchingCerts.ifEmpty {
                    fallbackSignerCerts?.takeIf { it.isNotEmpty() }
                        ?: v31Signers.mapNotNull { it.certificate }
                }
                lineage = matchingSigners.firstNotNullOfOrNull { it.signingCertificateLineage }
                    ?: v31Signers.firstNotNullOfOrNull { it.signingCertificateLineage }
                    ?: fallbackLineage
            }
            isV3 && v3Signers.isNotEmpty() -> {
                schemeUsed = "v3"
                val matchingSigners = v3Signers.filter {
                    clampedSdk in it.minSdkVersion..it.maxSdkVersion
                }
                val matchingCerts = matchingSigners.mapNotNull { it.certificate }
                activeCerts = matchingCerts.ifEmpty {
                    fallbackSignerCerts?.takeIf { it.isNotEmpty() }
                        ?: v3Signers.mapNotNull { it.certificate }
                }
                lineage = matchingSigners.firstNotNullOfOrNull { it.signingCertificateLineage }
                    ?: v3Signers.firstNotNullOfOrNull { it.signingCertificateLineage }
                    ?: fallbackLineage
            }
            isV2 && v2Certs.isNotEmpty() -> {
                schemeUsed = "v2"
                activeCerts = v2Certs
                lineage = null
            }
            isV1 && v1Certs.isNotEmpty() -> {
                schemeUsed = "v1"
                activeCerts = v1Certs
                lineage = null
            }
            else -> {
                schemeUsed = "unknown"
                activeCerts = fallbackSignerCerts.orEmpty()
                lineage = fallbackLineage
            }
        }

        val activeSha256 = activeCerts
            .map { it.encoded.toSha256().lowercase(Locale.ROOT) }
            .filter { it.isNotBlank() && it != ApkSignatureVerifier.EMPTY_SHA256 }
            .toSet()

        if (activeSha256.isEmpty()) {
            throw ApkIntegrityException(
                "APK '$apkFileName' has no verified X.509 signing certificates",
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
