package com.apkup.util

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import java.io.File

sealed class ApkSignatureCheckResult {
	data object Compatible : ApkSignatureCheckResult()
	data object Indeterminate : ApkSignatureCheckResult()
	data class Mismatch(
		val installedSignersSha256: Set<String>,
		val archiveSignersSha256: Set<String>
	) : ApkSignatureCheckResult()
}

internal data class ParsedPackageSigningInfo(
	val packageName: String?,
	val currentSigners: Set<String>,
	val historySigners: Set<String>,
	val hasMultipleSigners: Boolean = false
)

internal data class SigningInfoSnapshot(
	val apkContentsSigners: List<Signature>?,
	val signingCertificateHistory: List<Signature>?,
	val hasMultipleSigners: Boolean
)

object ApkSignatureVerifier {

	internal const val EMPTY_SHA256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"

	internal fun normalizeHash(hash: String?): String =
		hash.orEmpty().replace(":", "").replace(" ", "").trim().lowercase()

	internal fun areSignerSetsCompatible(
		installedCurrentSigners: Set<String>,
		installedHistorySigners: Set<String>,
		archiveCurrentSigners: Set<String>,
		archiveHistorySigners: Set<String>,
		installedHasMultipleSigners: Boolean = false,
		archiveHasMultipleSigners: Boolean = false
	): ApkSignatureCheckResult {
		val cleanInstalledCurrent = installedCurrentSigners.map(::normalizeHash)
			.filter { it.isNotEmpty() && it != EMPTY_SHA256 }
			.toSet()
		val cleanInstalledHistory = installedHistorySigners.map(::normalizeHash)
			.filter { it.isNotEmpty() && it != EMPTY_SHA256 }
			.toSet()
		val cleanArchiveCurrent = archiveCurrentSigners.map(::normalizeHash)
			.filter { it.isNotEmpty() && it != EMPTY_SHA256 }
			.toSet()
		val cleanArchiveHistory = archiveHistorySigners.map(::normalizeHash)
			.filter { it.isNotEmpty() && it != EMPTY_SHA256 }
			.toList()

		val allInstalled = cleanInstalledCurrent + cleanInstalledHistory
		val allArchive = cleanArchiveCurrent + cleanArchiveHistory.toSet()

		if (cleanInstalledCurrent.isEmpty() || cleanArchiveCurrent.isEmpty()) {
			return ApkSignatureCheckResult.Indeterminate
		}

		if (installedHasMultipleSigners || archiveHasMultipleSigners) {
			return if (cleanInstalledCurrent == cleanArchiveCurrent) {
				ApkSignatureCheckResult.Compatible
			} else {
				ApkSignatureCheckResult.Mismatch(allInstalled, allArchive)
			}
		}

		if (cleanInstalledCurrent == cleanArchiveCurrent) {
			return ApkSignatureCheckResult.Compatible
		}

		// Delegate directional v3/v3.1 key-rotation check to unified verifier logic.
		if (cleanInstalledCurrent.size == 1 && cleanArchiveCurrent.size == 1) {
			val orderedLineage = if (cleanArchiveHistory.isNotEmpty() && cleanArchiveHistory.last() == cleanArchiveCurrent.single()) {
				cleanArchiveHistory
			} else {
				cleanArchiveHistory + cleanArchiveCurrent.single()
			}
			if (ApkIntegrityVerifier.verifySignerCompatibilityOrdered(
					installedSigners = cleanInstalledCurrent,
					candidateSigners = cleanArchiveCurrent,
					candidateHasMultipleSigners = false,
					orderedCandidateLineage = orderedLineage
				)
			) {
				return ApkSignatureCheckResult.Compatible
			}
		}

		return ApkSignatureCheckResult.Mismatch(allInstalled, allArchive)
	}

	internal fun isBaseArchiveConsistentWithApksig(
		manifestPackageName: String,
		pmBase: ParsedPackageSigningInfo,
		apksig: VerifiedApkSigners
	): Boolean {
		if (pmBase.packageName != manifestPackageName) {
			return false
		}
		if (pmBase.hasMultipleSigners != apksig.hasMultipleSigners) {
			return false
		}
		val cleanCurrent = pmBase.currentSigners
			.map(::normalizeHash)
			.filter { it.isNotEmpty() && it != EMPTY_SHA256 }
			.toSet()
		val cleanHistory = pmBase.historySigners
			.map(::normalizeHash)
			.filter { it.isNotEmpty() && it != EMPTY_SHA256 }
			.toSet()
		val cleanLineage = if (cleanHistory.isEmpty()) {
			emptySet()
		} else {
			cleanHistory + cleanCurrent
		}
		return ApkIntegrityVerifier.isPlatformAndApksigSignerAgreement(
			pmBaseSigners = cleanCurrent,
			apksigSigners = apksig,
			pmLineageSigners = cleanLineage
		)
	}

	fun verifyApkFilesAgainstInstalled(
		context: Context,
		packageName: String,
		apkFiles: List<File>
	): ApkSignatureCheckResult = runCatching {
		if (apkFiles.isEmpty() || packageName.isBlank()) {
			return ApkSignatureCheckResult.Indeterminate
		}
		val pm = context.packageManager
		val existingFiles = apkFiles.filter { it.exists() && it.isFile }
		if (existingFiles.isEmpty()) {
			return ApkSignatureCheckResult.Indeterminate
		}

		val installedParsed = try {
			getInstalledSigningPackageInfo(pm, packageName)?.toParsedSigningInfo()
		} catch (_: Throwable) {
			return ApkSignatureCheckResult.Indeterminate
		}

		// Parse manifest + cryptographic signature via unified apksig pipeline so split APKs
		// (where PackageManager.getPackageArchiveInfo returns null on Android 14–16) are never skipped.
		val archiveParsed = existingFiles.map { apkFile ->
			val manifest = BinaryAndroidManifestParser.parseFromApkFile(apkFile)
			val apksig = ApksigVerifier.verifyApkSignature(apkFile)
			if (manifest.isBase) {
				val pmBase = getArchiveSigningPackageInfo(pm, apkFile.absolutePath)?.toParsedSigningInfo()
				if (pmBase != null && !isBaseArchiveConsistentWithApksig(manifest.packageName, pmBase, apksig)) {
					return ApkSignatureCheckResult.Mismatch(
						installedSignersSha256 = installedParsed?.currentSigners.orEmpty(),
						archiveSignersSha256 = apksig.activeSignersSha256
					)
				}
			}
			ParsedPackageSigningInfo(
				packageName = manifest.packageName,
				currentSigners = apksig.activeSignersSha256,
				historySigners = apksig.orderedLineageSha256.toSet(),
				hasMultipleSigners = apksig.hasMultipleSigners
			)
		}

		verifyParsedSigningInfos(
			packageName = packageName,
			installed = installedParsed,
			archives = archiveParsed
		)
	}.getOrElse { err ->
		when (err) {
			is ApkIntegrityException -> when (err.reason) {
				ApkIntegrityException.Reason.SIGNATURE_MISMATCH,
				ApkIntegrityException.Reason.PACKAGE_MISMATCH -> ApkSignatureCheckResult.Mismatch(emptySet(), emptySet())
				else -> ApkSignatureCheckResult.Indeterminate
			}
			else -> ApkSignatureCheckResult.Indeterminate
		}
	}

	internal fun verifyParsedSigningInfos(
		packageName: String,
		installed: ParsedPackageSigningInfo?,
		archives: List<ParsedPackageSigningInfo>
	): ApkSignatureCheckResult {
		if (packageName.isBlank()) {
			return ApkSignatureCheckResult.Indeterminate
		}

		val instAll = installed?.let {
			(it.currentSigners + it.historySigners)
				.map(::normalizeHash)
				.filter { h -> h.isNotEmpty() && h != EMPTY_SHA256 }
				.toSet()
		}.orEmpty()

		var anchorArchiveSigners: Set<String>? = null
		for (archive in archives) {
			if (archive.packageName != packageName) {
				return ApkSignatureCheckResult.Mismatch(instAll, emptySet())
			}
			val cleanArchCurrent = archive.currentSigners
				.map(::normalizeHash)
				.filter { it.isNotEmpty() && it != EMPTY_SHA256 }
				.toSet()
			if (cleanArchCurrent.isEmpty()) {
				return ApkSignatureCheckResult.Indeterminate
			}
			if (anchorArchiveSigners == null) {
				anchorArchiveSigners = cleanArchCurrent
			} else if (cleanArchCurrent != anchorArchiveSigners) {
				return ApkSignatureCheckResult.Mismatch(instAll, cleanArchCurrent)
			}
		}

		if (installed == null) {
			return ApkSignatureCheckResult.Compatible // App not installed yet -> no update signature conflict
		}

		if (archives.isEmpty()) {
			return ApkSignatureCheckResult.Indeterminate
		}

		for (archive in archives) {
			val check = areSignerSetsCompatible(
				installedCurrentSigners = installed.currentSigners,
				installedHistorySigners = installed.historySigners,
				archiveCurrentSigners = archive.currentSigners,
				archiveHistorySigners = archive.historySigners,
				installedHasMultipleSigners = installed.hasMultipleSigners,
				archiveHasMultipleSigners = archive.hasMultipleSigners
			)
			if (check !is ApkSignatureCheckResult.Compatible) {
				return check
			}
		}

		return ApkSignatureCheckResult.Compatible
	}

	private fun PackageInfo.toParsedSigningInfo(): ParsedPackageSigningInfo {
		val (current, history, multi) = extractSignerSets(this)
		return ParsedPackageSigningInfo(
			packageName = packageName,
			currentSigners = current,
			historySigners = history,
			hasMultipleSigners = multi
		)
	}

	fun getInstalledPrimarySha256(context: Context, packageName: String): String? = runCatching {
		val info = getInstalledSigningPackageInfo(context.packageManager, packageName) ?: return null
		info.getSignatureSha256().let(::normalizeHash).takeIf { it.isNotEmpty() && it != EMPTY_SHA256 }
	}.getOrNull()

	@SuppressLint("NewApi")
	internal fun getInstalledSigningPackageInfo(
		pm: PackageManager,
		packageName: String,
		sdkInt: Int = Build.VERSION.SDK_INT
	): PackageInfo? =
		try {
			if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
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
		}

	@SuppressLint("NewApi")
	internal fun getArchiveSigningPackageInfo(
		pm: PackageManager,
		archivePath: String,
		sdkInt: Int = Build.VERSION.SDK_INT
	): PackageInfo? =
		runCatching {
			@Suppress("DEPRECATION")
			val flags = if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
				PackageManager.GET_SIGNING_CERTIFICATES
			} else {
				PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
			}
			if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
				pm.getPackageArchiveInfo(
					archivePath,
					PackageManager.PackageInfoFlags.of(flags.toLong())
				)
			} else {
				@Suppress("DEPRECATION")
				pm.getPackageArchiveInfo(archivePath, flags)
			}
		}.getOrNull()

	internal fun extractSignerSets(
		info: PackageInfo,
		sdkInt: Int = Build.VERSION.SDK_INT,
		signingInfoProvider: (PackageInfo) -> SigningInfoSnapshot? = { pkgInfo ->
			pkgInfo.signingInfo?.let { signing ->
				SigningInfoSnapshot(
					apkContentsSigners = signing.apkContentsSigners?.toList(),
					signingCertificateHistory = signing.signingCertificateHistory?.toList(),
					hasMultipleSigners = signing.hasMultipleSigners()
				)
			}
		}
	): Triple<Set<String>, Set<String>, Boolean> {
		if (sdkInt >= Build.VERSION_CODES.P) {
			val signing = signingInfoProvider(info)
			if (signing != null) {
				val current = signing.apkContentsSigners
					?.map { it.toByteArray().toSha256() }
					?.toSet()
					.orEmpty()
				val history = if (signing.hasMultipleSigners) {
					emptySet()
				} else {
					signing.signingCertificateHistory
						?.map { it.toByteArray().toSha256() }
						?.toSet()
						.orEmpty()
				}
				return Triple(current, history, signing.hasMultipleSigners)
			}
		}
		@Suppress("DEPRECATION")
		val legacy = info.signatures
			?.map { it.toByteArray().toSha256() }
			?.toSet()
			.orEmpty()
		return Triple(legacy, emptySet(), legacy.size > 1)
	}
}
