package com.apkup.util

import android.content.Context
import com.google.gson.JsonParser

data class ThirdPartyLibraryNotice(
	val coordinate: String,
	val name: String,
	val version: String,
	val licenseName: String,
	val licenseUrl: String,
	val projectUrl: String,
	val notice: String
)

internal fun parseThirdPartyNoticesJson(rawJson: String): List<ThirdPartyLibraryNotice> {
	if (rawJson.isBlank()) return emptyList()
	return runCatching {
		val array = JsonParser.parseString(rawJson).asJsonArray
		array.mapNotNull { element ->
			if (!element.isJsonObject) return@mapNotNull null
			val obj = element.asJsonObject
			fun str(key: String): String =
				obj.get(key)?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()

			val coord = str("coordinate")
			val name = str("name").ifBlank { coord }
			if (name.isBlank() && coord.isBlank()) return@mapNotNull null
			ThirdPartyLibraryNotice(
				coordinate = coord,
				name = name,
				version = str("version"),
				licenseName = str("licenseName"),
				licenseUrl = str("licenseUrl"),
				projectUrl = str("projectUrl"),
				notice = str("notice")
			)
		}
	}.getOrDefault(emptyList())
}

internal fun filterThirdPartyNotices(
	entries: List<ThirdPartyLibraryNotice>,
	query: String
): List<ThirdPartyLibraryNotice> {
	val clean = query.trim()
	if (clean.isEmpty()) return entries
	return entries.filter { item ->
		item.name.contains(clean, ignoreCase = true) ||
			item.coordinate.contains(clean, ignoreCase = true) ||
			item.licenseName.contains(clean, ignoreCase = true)
	}
}

object OpenSourceLicensesLoader {
	fun loadThirdPartyNotices(context: Context): List<ThirdPartyLibraryNotice> = runCatching {
		val raw = context.assets.open("licenses/third_party_notices.json")
			.bufferedReader(Charsets.UTF_8)
			.use { it.readText() }
		parseThirdPartyNoticesJson(raw)
	}.getOrDefault(emptyList())

	fun loadProjectGplText(context: Context): String = runCatching {
		context.assets.open("licenses/gpl-3.0.txt")
			.bufferedReader(Charsets.UTF_8)
			.use { it.readText() }
	}.getOrDefault("")
}
