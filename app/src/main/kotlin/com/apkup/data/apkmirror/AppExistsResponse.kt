package com.apkup.data.apkmirror

import com.google.gson.annotations.SerializedName

data class AppExistsResponse(
	@SerializedName("data")
	private val _data: List<AppExistsResponseData?>? = emptyList(),
	val headers: AppExistsResponseHeaders? = null,
	val status: Int? = null
) {
	val data: List<AppExistsResponseData>
		get() = _data.orEmpty().filterNotNull()
}
