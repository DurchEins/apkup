package com.apkup.data.ui

enum class InstallOrigin {
	PLAY_STORE,
	FDROID,
	APKMIRROR,
	REVANCED,
	OEM_STORE,
	RESTORED,
	SIDELOAD,
	SYSTEM,
	UNKNOWN
}

fun InstallOrigin.isPersistableStoreOrigin(): Boolean = when (this) {
	InstallOrigin.PLAY_STORE,
	InstallOrigin.FDROID,
	InstallOrigin.APKMIRROR,
	InstallOrigin.REVANCED,
	InstallOrigin.OEM_STORE -> true
	InstallOrigin.RESTORED,
	InstallOrigin.SIDELOAD,
	InstallOrigin.SYSTEM,
	InstallOrigin.UNKNOWN -> false
}

enum class InstallPackageSource {
	UNSPECIFIED,
	OTHER,
	STORE,
	LOCAL_FILE,
	DOWNLOADED_FILE
}

enum class InstallOriginConfidence {
	HIGH,
	MEDIUM,
	LOW
}

data class AppInstalled(
	val name: String,
	val packageName: String,
	val version: String,
	val versionCode: Long,
	val ignored: Boolean = false,
	val signature: String = "",
	val signatureSha256: String = "",
	val enabled: Boolean = true,
	val isSystemApp: Boolean = false,
	val lastUpdateTime: Long = 0L,
	val installerPackageName: String = "",
	val isWatchedOnly: Boolean = false,
	val shortSha256: String = "",
	val initiatingPackageName: String = "",
	val originatingPackageName: String = "",
	val updateOwnerPackageName: String = "",
	val persistedOriginalOrigin: String = "",
	val packageSource: InstallPackageSource = InstallPackageSource.UNSPECIFIED,
	val canUninstall: Boolean = false,
	val hasLauncherIntent: Boolean = false
) {
	val installOrigin: InstallOrigin
		get() = resolveInstallOrigin(
			installerPackageName = installerPackageName,
			isSystemApp = isSystemApp,
			initiatingPackageName = initiatingPackageName,
			originatingPackageName = originatingPackageName,
			updateOwnerPackageName = updateOwnerPackageName,
			persistedOriginalOrigin = persistedOriginalOrigin,
			packageSource = packageSource
		)

	/**
	 * Live install origin derived solely from current PackageManager metadata,
	 * ignoring [persistedOriginalOrigin] so callers can still observe post-update installer state.
	 */
	val liveInstallOrigin: InstallOrigin
		get() = resolveInstallOrigin(
			installerPackageName = installerPackageName,
			isSystemApp = isSystemApp,
			initiatingPackageName = initiatingPackageName,
			originatingPackageName = originatingPackageName,
			updateOwnerPackageName = updateOwnerPackageName,
			persistedOriginalOrigin = null,
			packageSource = packageSource
		)

	val originConfidence: InstallOriginConfidence
		get() = resolveOriginConfidence(
			installerPackageName = installerPackageName,
			isSystemApp = isSystemApp,
			initiatingPackageName = initiatingPackageName,
			originatingPackageName = originatingPackageName,
			updateOwnerPackageName = updateOwnerPackageName,
			persistedOriginalOrigin = persistedOriginalOrigin,
			packageSource = packageSource
		)
}

private val GENERIC_OR_SELF_INSTALLERS = setOf(
	"com.apkup",
	"com.apkup.debug",
	"com.google.android.packageinstaller",
	"com.android.packageinstaller",
	"com.android.shell"
)

internal fun isSelfOrGenericInstallerPackage(packageName: String?): Boolean {
	val pkg = packageName?.trim()?.lowercase().orEmpty()
	return pkg.isNotEmpty() && pkg in GENERIC_OR_SELF_INSTALLERS
}

private fun resolveGenuineStoreOrigin(packageName: String?): InstallOrigin? {
	val pkg = packageName?.trim()?.lowercase().orEmpty()
	if (pkg.isEmpty() || pkg in GENERIC_OR_SELF_INSTALLERS) return null
	return when (pkg) {
		in PLAY_STORE_INSTALLERS -> InstallOrigin.PLAY_STORE
		in FDROID_INSTALLERS -> InstallOrigin.FDROID
		in APKMIRROR_INSTALLERS -> InstallOrigin.APKMIRROR
		in REVANCED_INSTALLERS -> InstallOrigin.REVANCED
		in OEM_INSTALLERS -> InstallOrigin.OEM_STORE
		else -> null
	}
}

private fun resolvePersistedStoreOrigin(persistedOriginalOrigin: String?): InstallOrigin? {
	val persistedRaw = persistedOriginalOrigin?.trim().orEmpty()
	if (persistedRaw.isEmpty()) return null
	val parsedOrigin = InstallOrigin.entries.firstOrNull {
		it.name.equals(persistedRaw, ignoreCase = true)
	}
	if (parsedOrigin != null) {
		return parsedOrigin.takeIf { it.isPersistableStoreOrigin() }
	}
	return resolveGenuineStoreOrigin(persistedRaw)
}

private fun isRestoreAgentPackage(packageName: String?): Boolean {
	val pkg = packageName?.trim()?.lowercase().orEmpty()
	return pkg.isNotEmpty() && pkg in RESTORE_INSTALLERS
}

internal fun resolveInstallOrigin(
	installerPackageName: String?,
	isSystemApp: Boolean = false,
	initiatingPackageName: String? = null,
	originatingPackageName: String? = null,
	updateOwnerPackageName: String? = null,
	persistedOriginalOrigin: String? = null,
	packageSource: InstallPackageSource = InstallPackageSource.UNSPECIFIED
): InstallOrigin {
	// 1. Persisted genuine store origin takes priority over live installer metadata
	// so updating a Play/F-Droid/APKMirror app via ApkUp preserves its original store identity.
	resolvePersistedStoreOrigin(persistedOriginalOrigin)?.let { return it }

	// 2. Live store package attribution
	val candidates = listOf(
		installerPackageName,
		updateOwnerPackageName,
		initiatingPackageName,
		originatingPackageName
	)
	for (candidate in candidates) {
		resolveGenuineStoreOrigin(candidate)?.let { return it }
	}

	// 3. Dedicated restore-agent handling (kept separate from OEM stores)
	if (candidates.any { isRestoreAgentPackage(it) }) {
		return InstallOrigin.RESTORED
	}

	// 4. Stock/system apps without store or restore attribution
	if (isSystemApp) {
		return InstallOrigin.SYSTEM
	}

	// 5. Explicit local/downloaded file evidence from Android 13+ InstallSourceInfo.packageSource
	if (packageSource == InstallPackageSource.LOCAL_FILE ||
		packageSource == InstallPackageSource.DOWNLOADED_FILE
	) {
		return InstallOrigin.SIDELOAD
	}

	// 6. Honest unknown when installer is null, self, generic, or unrecognized without file evidence
	return InstallOrigin.UNKNOWN
}

internal fun resolveOriginConfidence(
	installerPackageName: String?,
	isSystemApp: Boolean = false,
	initiatingPackageName: String? = null,
	originatingPackageName: String? = null,
	updateOwnerPackageName: String? = null,
	persistedOriginalOrigin: String? = null,
	packageSource: InstallPackageSource = InstallPackageSource.UNSPECIFIED
): InstallOriginConfidence {
	if (resolvePersistedStoreOrigin(persistedOriginalOrigin) != null) {
		return InstallOriginConfidence.HIGH
	}
	val directStore = resolveGenuineStoreOrigin(installerPackageName) != null ||
		resolveGenuineStoreOrigin(updateOwnerPackageName) != null
	if (directStore) {
		return InstallOriginConfidence.HIGH
	}
	val indirectStore = resolveGenuineStoreOrigin(initiatingPackageName) != null ||
		resolveGenuineStoreOrigin(originatingPackageName) != null
	if (indirectStore) {
		return if (packageSource == InstallPackageSource.STORE) {
			InstallOriginConfidence.HIGH
		} else {
			InstallOriginConfidence.MEDIUM
		}
	}
	val candidates = listOf(installerPackageName, updateOwnerPackageName, initiatingPackageName, originatingPackageName)
	if (candidates.any { isRestoreAgentPackage(it) } || isSystemApp) {
		return InstallOriginConfidence.HIGH
	}
	if (packageSource == InstallPackageSource.LOCAL_FILE ||
		packageSource == InstallPackageSource.DOWNLOADED_FILE
	) {
		return InstallOriginConfidence.HIGH
	}
	if (packageSource == InstallPackageSource.STORE) {
		return InstallOriginConfidence.MEDIUM
	}
	return InstallOriginConfidence.LOW
}

internal fun hasPotentialSignatureConflict(
	installOrigin: InstallOrigin,
	updateSource: Source
): Boolean = when (installOrigin) {
	InstallOrigin.FDROID, InstallOrigin.REVANCED -> updateSource != IzzyOnDroidSource && updateSource != FDroidSource && updateSource != CustomFDroidSource && updateSource != ApkMirrorSource
	InstallOrigin.PLAY_STORE -> updateSource == GitHubSource || updateSource == GitLabSource || updateSource == CodebergSource
	InstallOrigin.SIDELOAD -> updateSource == PlaySource
	InstallOrigin.APKMIRROR,
	InstallOrigin.OEM_STORE,
	InstallOrigin.RESTORED,
	InstallOrigin.SYSTEM,
	InstallOrigin.UNKNOWN -> false
}

private val PLAY_STORE_INSTALLERS = setOf(
	"com.android.vending",
	// Legacy Google Play Store / Android Market feedback installer on older Android builds.
	"com.google.android.feedback"
)

private val FDROID_INSTALLERS = setOf(
	"org.fdroid.fdroid",
	"org.fdroid.basic",
	"org.fdroid.fdroid.privileged",
	"com.looker.droidify",
	"com.machiav3lli.fdroid",
	"eu.bubu1.fdroidclassic",
	"nya.kitsunyan.foxydroid"
)

private val APKMIRROR_INSTALLERS = setOf(
	"com.apkmirror.helper.prod"
)

private val REVANCED_INSTALLERS = setOf(
	"app.revanced.manager.flutter",
	"app.revanced.manager",
	"com.vanced.manager",
	"app.rvx.android.manager"
)

private val OEM_INSTALLERS = setOf(
	"com.sec.android.app.samsungapps",
	"com.xiaomi.mipicks",
	"com.xiaomi.discover",
	"com.huawei.appmarket",
	"com.oppo.market",
	"com.heytap.market",
	"com.vivo.appstore",
	"com.amazon.venezia"
)

// Lowercased package IDs (Samsung Smart Switch uses mixed-case com.sec.android.easyMover on device).
private val RESTORE_INSTALLERS = setOf(
	"com.google.android.apps.restore",
	"com.android.backupconfirm",
	"com.samsung.android.smartswitchassistant",
	"com.sec.android.easymover"
)

fun List<AppInstalled>.getApp(packageName: String) = find { packageName == it.packageName }

fun List<AppInstalled>.getSignature(packageName: String) = getApp(packageName)
	?.signature
	.orEmpty()

fun List<AppInstalled>.getPackageNames() = asSequence()
	.filterNot { it.ignored }
	.map { it.packageName }
	.filter { it.isNotBlank() }
	.distinct()
	.toList()
