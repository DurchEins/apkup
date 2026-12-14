package com.apkup.data.apkmirror

import com.google.gson.annotations.SerializedName

data class AppExistsResponseData(
	val pname: String? = null,
	val exists: Boolean? = null,
	val developer: AppExistsResponseDeveloper? = null,
	@SerializedName("app")
	private val _app: AppExistsResponseApp? = null,
	@SerializedName("release")
	private val _release: AppExistsResponseRelease? = null,
	@SerializedName("apks")
	private val _apks: List<AppExistsResponseApk?>? = emptyList()
) {
	val app: AppExistsResponseApp
		get() = _app ?: AppExistsResponseApp()
	val release: AppExistsResponseRelease
		get() = _release ?: AppExistsResponseRelease()
	val apks: List<AppExistsResponseApk>
		get() = _apks.orEmpty().filterNotNull()

	companion object {
		fun of(
			pname: String? = null,
			exists: Boolean? = null,
			developer: AppExistsResponseDeveloper? = null,
			app: AppExistsResponseApp? = null,
			release: AppExistsResponseRelease? = null,
			apks: List<AppExistsResponseApk?>? = emptyList()
		) = AppExistsResponseData(
			pname = pname,
			exists = exists,
			developer = developer,
			_app = app,
			_release = release,
			_apks = apks
		)
	}
}
