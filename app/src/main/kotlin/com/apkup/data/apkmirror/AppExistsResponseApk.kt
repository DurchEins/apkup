package com.apkup.data.apkmirror

import com.apkup.data.ui.ApkMirrorSource
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.Link
import com.apkup.util.WebKitCookieJar
import com.google.gson.annotations.SerializedName
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

data class AppExistsResponseApk(
	@SerializedName("version_code") val versionCode: Long? = 0,
	val link: String? = null,
	@SerializedName("publish_date") val publishDate: String? = null,
	val arches: List<String?>? = emptyList(),
	val dpis: List<String?>? = null,
	val minapi: String? = "0",
	val description: String? = null,
	val capabilities: List<String?>? = null,
	@SerializedName("signatures-sha1")
	val signaturesSha1: List<String?>? = emptyList(),
	@SerializedName("signatures-sha256")
	val signaturesSha256: List<String?>? = emptyList()
)

internal fun resolveTrustedApkMirrorLink(rawLink: String?): String? {
	val trimmed = rawLink?.trim()?.takeIf { it.isNotEmpty() } ?: return null
	val candidate = when {
		trimmed.startsWith("https://", ignoreCase = true) -> trimmed
		trimmed.startsWith("http://", ignoreCase = true) -> return null
		trimmed.startsWith("//") -> return null
		trimmed.startsWith("/") -> "https://www.apkmirror.com$trimmed"
		else -> "https://www.apkmirror.com/$trimmed"
	}
	val parsed = candidate.toHttpUrlOrNull() ?: return null
	return if (WebKitCookieJar.isTrustedApkMirrorHttpUrl(parsed)) parsed.toString() else null
}

fun AppExistsResponseApk.toAppUpdate(app: AppInstalled, release: AppExistsResponseRelease?): AppUpdate? {
	val safeVersion = release?.version?.trim()?.takeIf { it.isNotEmpty() } ?: return null
	val safeUrl = resolveTrustedApkMirrorLink(link) ?: return null
	val safeVersionCode = versionCode ?: return null
	return AppUpdate(
		name = app.name,
		packageName = app.packageName,
		version = safeVersion,
		oldVersion = app.version,
		versionCode = safeVersionCode,
		oldVersionCode = app.versionCode,
		source = ApkMirrorSource,
		link = Link.Url(safeUrl),
		whatsNew = com.apkup.data.ui.cleanChangelogText(
			release.whatsNew?.takeIf { it.isNotBlank() } ?: description
		),
		updatedOn = publishDate?.takeIf { it.isNotBlank() } ?: release.publishDate.orEmpty(),
		installOrigin = app.installOrigin,
		installerPackageName = app.installerPackageName
	)
}
