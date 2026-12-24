package com.apkup.transform

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.InstallPackageSource
import com.apkup.repository.isSystemAppFlags
import com.apkup.util.computeShortApkSha256
import com.apkup.util.getSignatureSha1
import com.apkup.util.getSignatureSha256
import com.apkup.util.name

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
		persistedOriginalOrigin = persistedOriginalOrigin,
		packageSource = sourcePackages.packageSource
	)
}

internal data class InstallSourcePackages(
	val installingPackageName: String = "",
	val initiatingPackageName: String = "",
	val originatingPackageName: String = "",
	val updateOwnerPackageName: String = "",
	val packageSource: InstallPackageSource = InstallPackageSource.UNSPECIFIED
)

internal fun InstallSourcePackages.resolvePreferredInstallerPackageName(): String =
	installingPackageName
		.ifBlank { updateOwnerPackageName }
		.ifBlank { initiatingPackageName }
		.ifBlank { originatingPackageName }

internal fun mapPlatformPackageSource(
	rawPackageSource: Int,
	sdkInt: Int = Build.VERSION.SDK_INT
): InstallPackageSource =
	if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
		when (rawPackageSource) {
			PackageInstaller.PACKAGE_SOURCE_STORE -> InstallPackageSource.STORE
			PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE -> InstallPackageSource.LOCAL_FILE
			PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE -> InstallPackageSource.DOWNLOADED_FILE
			PackageInstaller.PACKAGE_SOURCE_OTHER -> InstallPackageSource.OTHER
			else -> InstallPackageSource.UNSPECIFIED
		}
	} else {
		InstallPackageSource.UNSPECIFIED
	}

// Guarded by explicit sdkInt >= R / TIRAMISU / UPSIDE_DOWN_CAKE checks; sdkInt defaults to
// Build.VERSION.SDK_INT and is parameterized for deterministic JVM unit tests.
@SuppressLint("NewApi")
internal fun Context.resolveInstallSourcePackages(
	packageName: String,
	sdkInt: Int = Build.VERSION.SDK_INT
): InstallSourcePackages = runCatching {
	if (sdkInt >= Build.VERSION_CODES.R) {
		val info = packageManager.getInstallSourceInfo(packageName)
		InstallSourcePackages(
			installingPackageName = info.installingPackageName.orEmpty(),
			initiatingPackageName = info.initiatingPackageName.orEmpty(),
			originatingPackageName = info.originatingPackageName.orEmpty(),
			updateOwnerPackageName = if (sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
				info.updateOwnerPackageName.orEmpty()
			} else {
				""
			},
			packageSource = if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
				mapPlatformPackageSource(info.packageSource, sdkInt)
			} else {
				InstallPackageSource.UNSPECIFIED
			}
		)
	} else {
		@Suppress("DEPRECATION")
		InstallSourcePackages(
			installingPackageName = packageManager.getInstallerPackageName(packageName).orEmpty()
		)
	}
}.getOrDefault(InstallSourcePackages())

internal fun Context.resolveInstallerPackageName(
	packageName: String,
	sdkInt: Int = Build.VERSION.SDK_INT
): String = resolveInstallSourcePackages(packageName, sdkInt).resolvePreferredInstallerPackageName()


