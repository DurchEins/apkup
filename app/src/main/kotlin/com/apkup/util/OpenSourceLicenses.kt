package com.apkup.util

import android.content.Context
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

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
	private val noticesMutex = Mutex()
	private val gplMutex = Mutex()

	@Volatile
	private var cachedNotices: List<ThirdPartyLibraryNotice>? = null

	@Volatile
	private var cachedGplText: String? = null

	fun cachedThirdPartyNoticesOrNull(): List<ThirdPartyLibraryNotice>? = cachedNotices

	fun cachedProjectGplTextOrNull(): String? = cachedGplText

	internal fun clearCacheForTest() {
		cachedNotices = null
		cachedGplText = null
	}

	internal suspend fun loadThirdPartyNoticesWithLoader(
		loader: () -> List<ThirdPartyLibraryNotice>
	): List<ThirdPartyLibraryNotice> {
		cachedNotices?.let { return it }
		return noticesMutex.withLock {
			cachedNotices?.let { return it }
			val loaded = withContext(Dispatchers.IO) {
				runCatching(loader).getOrDefault(emptyList())
			}
			// Never cache empty/error results so transient failures can recover on reopen.
			if (loaded.isNotEmpty()) {
				cachedNotices = loaded
			}
			loaded
		}
	}

	internal suspend fun loadProjectGplTextWithLoader(
		loader: () -> String
	): String {
		cachedGplText?.let { return it }
		return gplMutex.withLock {
			cachedGplText?.let { return it }
			val loaded = withContext(Dispatchers.IO) {
				runCatching(loader).getOrDefault("")
			}
			if (loaded.isNotBlank()) {
				cachedGplText = loaded
			}
			loaded
		}
	}

	suspend fun loadThirdPartyNoticesAsync(context: Context): List<ThirdPartyLibraryNotice> {
		val appContext = context.applicationContext ?: context
		return loadThirdPartyNoticesWithLoader {
			loadThirdPartyNoticesUncached(appContext)
		}
	}

	suspend fun loadProjectGplTextAsync(context: Context): String {
		val appContext = context.applicationContext ?: context
		return loadProjectGplTextWithLoader {
			loadProjectGplTextUncached(appContext)
		}
	}

	private fun loadThirdPartyNoticesUncached(context: Context): List<ThirdPartyLibraryNotice> = runCatching {
		val raw = context.assets.open("licenses/third_party_notices.json")
			.bufferedReader(Charsets.UTF_8)
			.use { it.readText() }
		parseThirdPartyNoticesJson(raw)
	}.getOrDefault(emptyList())

	private fun loadProjectGplTextUncached(context: Context): String = runCatching {
		context.assets.open("licenses/gpl-3.0.txt")
			.bufferedReader(Charsets.UTF_8)
			.use { it.readText() }
	}.getOrDefault("")

	fun loadThirdPartyNotices(context: Context): List<ThirdPartyLibraryNotice> {
		cachedNotices?.let { return it }
		val loaded = loadThirdPartyNoticesUncached(context.applicationContext ?: context)
		if (loaded.isNotEmpty()) {
			cachedNotices = loaded
		}
		return loaded
	}

	fun loadProjectGplText(context: Context): String {
		cachedGplText?.let { return it }
		val loaded = loadProjectGplTextUncached(context.applicationContext ?: context)
		if (loaded.isNotBlank()) {
			cachedGplText = loaded
		}
		return loaded
	}
}
