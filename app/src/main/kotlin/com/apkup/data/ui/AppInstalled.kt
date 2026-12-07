package com.apkup.data.ui

enum class InstallOrigin {
	PLAY_STORE,
	FDROID,
	APKMIRROR,
	REVANCED,
	OEM_STORE,
	SIDELOAD,
	SYSTEM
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
	val persistedOriginalOrigin: String = ""
) {
	val installOrigin: InstallOrigin
		get() = resolveInstallOrigin(
			installerPackageName = installerPackageName,
			isSystemApp = isSystemApp,
			initiatingPackageName = initiatingPackageName,
			originatingPackageName = originatingPackageName,
			updateOwnerPackageName = updateOwnerPackageName,
			persistedOriginalOrigin = persistedOriginalOrigin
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
	return when {
		pkg == "com.android.vending" || pkg == "com.google.android.feedback" -> InstallOrigin.PLAY_STORE
		pkg in FDROID_INSTALLERS || pkg.contains("fdroid") || pkg.contains("droidify") -> InstallOrigin.FDROID
		pkg == "com.apkmirror.helper.prod" || pkg.contains("apkmirror") -> InstallOrigin.APKMIRROR
		pkg.contains("revanced") || pkg.contains("vanced") -> InstallOrigin.REVANCED
		pkg in OEM_AND_RESTORE_INSTALLERS -> InstallOrigin.OEM_STORE
		else -> null
	}
}

internal fun resolveInstallOrigin(
	installerPackageName: String?,
	isSystemApp: Boolean = false,
	initiatingPackageName: String? = null,
	originatingPackageName: String? = null,
	updateOwnerPackageName: String? = null,
	persistedOriginalOrigin: String? = null
): InstallOrigin {
	val candidates = listOf(
		installerPackageName,
		updateOwnerPackageName,
		initiatingPackageName,
		originatingPackageName
	)
	for (candidate in candidates) {
		resolveGenuineStoreOrigin(candidate)?.let { return it }
	}

	val persistedRaw = persistedOriginalOrigin?.trim().orEmpty()
	if (persistedRaw.isNotEmpty()) {
		val parsedOrigin = InstallOrigin.entries.firstOrNull {
			it.name.equals(persistedRaw, ignoreCase = true)
		}
		if (parsedOrigin != null && parsedOrigin != InstallOrigin.SIDELOAD && parsedOrigin != InstallOrigin.SYSTEM) {
			return parsedOrigin
		}
		resolveGenuineStoreOrigin(persistedRaw)?.let { return it }
	}

	return if (isSystemApp) InstallOrigin.SYSTEM else InstallOrigin.SIDELOAD
}

internal fun hasPotentialSignatureConflict(
	installOrigin: InstallOrigin,
	updateSource: Source
): Boolean = when (installOrigin) {
	InstallOrigin.FDROID, InstallOrigin.REVANCED -> updateSource != IzzyOnDroidSource && updateSource != FDroidSource && updateSource != CustomFDroidSource && updateSource != ApkMirrorSource
	InstallOrigin.PLAY_STORE -> updateSource == GitHubSource || updateSource == GitLabSource || updateSource == CodebergSource
	InstallOrigin.SIDELOAD -> updateSource == PlaySource
	else -> false
}

private val FDROID_INSTALLERS = setOf(
	"org.fdroid.fdroid",
	"org.fdroid.basic",
	"org.fdroid.fdroid.privileged",
	"com.looker.droidify",
	"com.machiav3lli.fdroid",
	"eu.bubu1.fdroidclassic",
	"nya.kitsunyan.foxydroid"
)

private val OEM_AND_RESTORE_INSTALLERS = setOf(
	"com.sec.android.app.samsungapps",
	"com.samsung.android.smartswitchassistant",
	"com.sec.android.easyMover",
	"com.xiaomi.mipicks",
	"com.xiaomi.discover",
	"com.huawei.appmarket",
	"com.oppo.market",
	"com.heytap.market",
	"com.vivo.appstore",
	"com.amazon.venezia",
	"com.google.android.apps.restore",
	"com.android.backupconfirm"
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
