package com.apkup.transform

import android.content.Context
import android.content.pm.PackageInfo
import android.os.Build
import com.apkup.data.ui.AppInstalled
import com.apkup.repository.isSystemAppFlags
import com.apkup.util.computeShortApkSha256
import com.apkup.util.getSignatureSha1
import com.apkup.util.getSignatureSha256
import com.apkup.util.name


import android.content.pm.PackageManager

fun PackageInfo.toAppInstalled(
	context: Context,
	ignored: List<String>,
	persistedOriginalOrigin: String = ""
): AppInstalled {
	val appInfo = applicationInfo ?: runCatching {
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
			context.packageManager.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
		} else {
			@Suppress("DEPRECATION")
			context.packageManager.getApplicationInfo(packageName, 0)
		}
	}.getOrNull()
	val flags = appInfo?.flags ?: 0
	val sourceDir = appInfo?.sourceDir.orEmpty()
	val isSystem = flags.isSystemAppFlags() ||
		sourceDir.startsWith("/system/") ||
		sourceDir.startsWith("/system_ext/") ||
		sourceDir.startsWith("/vendor/") ||
		sourceDir.startsWith("/product/") ||
		sourceDir.startsWith("/apex/")
	val sourcePackages = context.resolveInstallSourcePackages(packageName)
	return AppInstalled(
		name = name(context),
		packageName = packageName,
		version = versionName.orEmpty(),
		versionCode = longVersionCode,
		ignored = ignored.contains(packageName),
		signature = getSignatureSha1(),
		signatureSha256 = getSignatureSha256(),
		enabled = appInfo?.enabled != false,
		isSystemApp = isSystem,
		lastUpdateTime = lastUpdateTime,
		installerPackageName = sourcePackages.installingPackageName,
		shortSha256 = computeShortApkSha256(sourceDir, lastUpdateTime),
		initiatingPackageName = sourcePackages.initiatingPackageName,
		originatingPackageName = sourcePackages.originatingPackageName,
		updateOwnerPackageName = sourcePackages.updateOwnerPackageName,
		persistedOriginalOrigin = persistedOriginalOrigin
	)
}

internal data class InstallSourcePackages(
	val installingPackageName: String = "",
	val initiatingPackageName: String = "",
	val originatingPackageName: String = "",
	val updateOwnerPackageName: String = ""
)

internal fun Context.resolveInstallSourcePackages(packageName: String): InstallSourcePackages = runCatching {
	if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
		val info = packageManager.getInstallSourceInfo(packageName)
		InstallSourcePackages(
			installingPackageName = info.installingPackageName.orEmpty(),
			initiatingPackageName = info.initiatingPackageName.orEmpty(),
			originatingPackageName = info.originatingPackageName.orEmpty(),
			updateOwnerPackageName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
				info.updateOwnerPackageName.orEmpty()
			} else {
				""
			}
		)
	} else {
		@Suppress("DEPRECATION")
		InstallSourcePackages(
			installingPackageName = packageManager.getInstallerPackageName(packageName).orEmpty()
		)
	}
}.getOrDefault(InstallSourcePackages())

internal fun Context.resolveInstallerPackageName(packageName: String): String =
	resolveInstallSourcePackages(packageName).let {
		it.installingPackageName
			.ifBlank { it.updateOwnerPackageName }
			.ifBlank { it.initiatingPackageName }
			.ifBlank { it.originatingPackageName }
	}


