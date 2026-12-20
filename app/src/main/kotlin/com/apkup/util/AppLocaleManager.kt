package com.apkup.util

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.annotation.RequiresApi
import com.apkup.prefs.Prefs
import java.util.Locale

data class AppLocaleOption(
	val tag: String,
	val nativeName: String
)

/**
 * Manages the in-app language without requiring AppCompatActivity or leaving Theme.DeviceDefault.NoActionBar.
 *
 * - On Android 13+ (API 33+, including HyperOS 3), reads/writes via [android.app.LocaleManager].
 * - On Android 10–12 (API 29–32), persists the BCP-47 tag in [Prefs.appLanguageTag] (plus a fast
 *   SharedPreferences mirror for `attachBaseContext` before Koin starts) and wraps contexts via
 *   [wrapContext], triggering [Activity.recreate] on changes.
 */
object AppLocaleManager {
	const val SYSTEM_DEFAULT_TAG = ""
	internal const val LEGACY_LOCALE_PREFS_NAME = "apkup_locale_prefs"
	internal const val LEGACY_LOCALE_PREF_KEY = "appLanguageTag"

	val SUPPORTED_LOCALES: List<AppLocaleOption> = listOf(
		AppLocaleOption("en", "English"),
		AppLocaleOption("de", "Deutsch"),
		AppLocaleOption("bg", "Български"),
		AppLocaleOption("ca", "Català"),
		AppLocaleOption("cs", "Čeština"),
		AppLocaleOption("da", "Dansk"),
		AppLocaleOption("el", "Ελληνικά"),
		AppLocaleOption("es", "Español"),
		AppLocaleOption("et", "Eesti"),
		AppLocaleOption("fi", "Suomi"),
		AppLocaleOption("fr", "Français"),
		AppLocaleOption("ga", "Gaeilge"),
		AppLocaleOption("hr", "Hrvatski"),
		AppLocaleOption("hu", "Magyar"),
		AppLocaleOption("is", "Íslenska"),
		AppLocaleOption("it", "Italiano"),
		AppLocaleOption("ja", "日本語"),
		AppLocaleOption("lt", "Lietuvių"),
		AppLocaleOption("lv", "Latviešu"),
		AppLocaleOption("mt", "Malti"),
		AppLocaleOption("nb", "Norsk bokmål"),
		AppLocaleOption("nl", "Nederlands"),
		AppLocaleOption("pl", "Polski"),
		AppLocaleOption("pt", "Português"),
		AppLocaleOption("ro", "Română"),
		AppLocaleOption("ru", "Русский"),
		AppLocaleOption("sk", "Slovenčina"),
		AppLocaleOption("sl", "Slovenščina"),
		AppLocaleOption("sq", "Shqip"),
		AppLocaleOption("sr", "Српски"),
		AppLocaleOption("sv", "Svenska"),
		AppLocaleOption("tr", "Türkçe"),
		AppLocaleOption("uk", "Українська"),
		AppLocaleOption("zh-Hans", "简体中文")
	)

	private val SUPPORTED_BY_TAG: Map<String, AppLocaleOption> =
		SUPPORTED_LOCALES.associateBy { it.tag }

	private val SIMPLE_LANGUAGE_CODES: Set<String> = setOf(
		"en", "de", "bg", "ca", "cs", "da", "el", "es", "et", "fi",
		"fr", "ga", "hr", "hu", "is", "it", "ja", "lt", "lv", "mt",
		"nb", "nl", "pl", "pt", "ro", "ru", "sk", "sl", "sq", "sr",
		"sv", "tr", "uk"
	)

	interface SystemLocaleStore {
		fun getApplicationLocaleTags(): String
		fun setApplicationLocaleTags(tags: String)
	}

	fun normalizeLanguageTag(rawTag: String?): String {
		val cleaned = rawTag.orEmpty().trim().replace('_', '-')
		if (cleaned.isEmpty() ||
			cleaned.equals("system", ignoreCase = true) ||
			cleaned.equals("default", ignoreCase = true)
		) {
			return SYSTEM_DEFAULT_TAG
		}
		val primary = cleaned.substringBefore(',').trim()
		if (primary.isEmpty()) return SYSTEM_DEFAULT_TAG

		val lower = primary.lowercase(Locale.ROOT)
		if (lower == "zh" ||
			lower == "zh-cn" ||
			lower == "zh-sg" ||
			lower == "zh-hans" ||
			lower.startsWith("zh-hans-")
		) {
			return "zh-Hans"
		}
		val languageSubtag = lower.substringBefore('-')
		if (languageSubtag == "no") {
			return "nb"
		}
		return if (languageSubtag in SIMPLE_LANGUAGE_CODES) languageSubtag else SYSTEM_DEFAULT_TAG
	}

	fun toJavaLocale(tag: String): Locale? {
		val normalized = normalizeLanguageTag(tag)
		if (normalized.isEmpty()) return null
		return if (normalized == "zh-Hans") {
			Locale.SIMPLIFIED_CHINESE
		} else {
			Locale.forLanguageTag(normalized)
		}
	}

	fun findOption(tag: String?): AppLocaleOption? {
		val normalized = normalizeLanguageTag(tag)
		return if (normalized.isEmpty()) null else SUPPORTED_BY_TAG[normalized]
	}

	fun displayNameForTag(tag: String?, systemDefaultLabel: String): String {
		return findOption(tag)?.nativeName ?: systemDefaultLabel
	}

	/**
	 * Returns [tag]'s language name localized for [displayLocale], or `null` when it matches
	 * the option's native name (to avoid redundant subtitles like "Deutsch" / "Deutsch").
	 */
	fun localizedDisplayName(tag: String, displayLocale: Locale): String? {
		val option = findOption(tag) ?: return null
		val target = toJavaLocale(option.tag) ?: return null
		val raw = if (option.tag == "zh-Hans") {
			target.getDisplayName(displayLocale)
		} else {
			target.getDisplayLanguage(displayLocale)
		}.trim()
		if (raw.isBlank()) return null
		val capitalized = raw.replaceFirstChar { ch ->
			if (ch.isLowerCase()) ch.titlecase(displayLocale) else ch.toString()
		}
		return if (capitalized.equals(option.nativeName, ignoreCase = true)) null else capitalized
	}

	fun readLegacyLanguageTag(context: Context, prefs: Prefs? = null): String {
		val fromFastPrefs = runCatching {
			context.getSharedPreferences(LEGACY_LOCALE_PREFS_NAME, Context.MODE_PRIVATE)
				.getString(LEGACY_LOCALE_PREF_KEY, null)
		}.getOrNull()
		if (fromFastPrefs != null) {
			return normalizeLanguageTag(fromFastPrefs)
		}
		val fromEncryptedPrefs = runCatching { prefs?.appLanguageTag?.get() }.getOrNull()
		return normalizeLanguageTag(fromEncryptedPrefs)
	}

	fun writeLegacyLanguageTag(context: Context, rawTag: String?, prefs: Prefs? = null): String {
		val normalized = normalizeLanguageTag(rawTag)
		runCatching {
			context.getSharedPreferences(LEGACY_LOCALE_PREFS_NAME, Context.MODE_PRIVATE)
				.edit()
				.putString(LEGACY_LOCALE_PREF_KEY, normalized)
				.commit()
		}
		runCatching {
			prefs?.appLanguageTag?.put(normalized)
		}
		return normalized
	}

	fun syncLegacyMirrorFromPrefs(context: Context, prefs: Prefs) {
		syncLegacyMirrorFromPrefs(context) { prefs }
	}

	fun syncLegacyMirrorFromPrefs(
		context: Context,
		sdkInt: Int = Build.VERSION.SDK_INT,
		prefsProvider: () -> Prefs
	) {
		if (sdkInt >= Build.VERSION_CODES.TIRAMISU) return
		runCatching {
			val fastPrefs = context.getSharedPreferences(LEGACY_LOCALE_PREFS_NAME, Context.MODE_PRIVATE)
			if (!fastPrefs.contains(LEGACY_LOCALE_PREF_KEY)) {
				val fromPrefs = normalizeLanguageTag(prefsProvider().appLanguageTag.get())
				if (fromPrefs.isNotEmpty()) {
					fastPrefs.edit().putString(LEGACY_LOCALE_PREF_KEY, fromPrefs).commit()
				}
			}
		}
	}

	fun getActiveLanguageTag(
		context: Context,
		prefs: Prefs? = null,
		sdkInt: Int = Build.VERSION.SDK_INT,
		systemStore: SystemLocaleStore? = null
	): String {
		if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
			val store = systemStore ?: createSystemStoreIfSupported(context)
			if (store != null) {
				val fromSystem = runCatching { normalizeLanguageTag(store.getApplicationLocaleTags()) }.getOrNull()
				if (fromSystem != null) return fromSystem
			}
		}
		return readLegacyLanguageTag(context, prefs)
	}

	fun applyLanguageTag(
		context: Context,
		rawTag: String?,
		prefs: Prefs? = null,
		sdkInt: Int = Build.VERSION.SDK_INT,
		systemStore: SystemLocaleStore? = null,
		onLegacyRecreate: (() -> Unit)? = null
	): String {
		val normalized = normalizeLanguageTag(rawTag)
		val current = getActiveLanguageTag(context, prefs, sdkInt, systemStore)
		if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
			val store = systemStore ?: createSystemStoreIfSupported(context)
			if (store != null && current != normalized) {
				runCatching { store.setApplicationLocaleTags(normalized) }
			}
			writeLegacyLanguageTag(context, normalized, prefs)
			return normalized
		}

		writeLegacyLanguageTag(context, normalized, prefs)
		if (current != normalized) {
			if (onLegacyRecreate != null) {
				onLegacyRecreate()
			} else {
				findActivity(context)?.recreate()
			}
		}
		return normalized
	}

	fun wrapContext(
		context: Context,
		prefs: Prefs? = null,
		sdkInt: Int = Build.VERSION.SDK_INT
	): Context {
		if (sdkInt >= Build.VERSION_CODES.TIRAMISU) return context
		return runCatching {
			val tag = readLegacyLanguageTag(context, prefs)
			val locale = toJavaLocale(tag) ?: return context
			val currentConfig = context.resources?.configuration ?: return context
			val currentPrimary = if (currentConfig.locales.isEmpty) null else currentConfig.locales[0]
			if (currentPrimary == locale) return context

			val config = Configuration(currentConfig)
			config.setLocale(locale)
			config.setLocales(LocaleList(locale))
			context.createConfigurationContext(config)
		}.getOrDefault(context)
	}

	private fun createSystemStoreIfSupported(context: Context): SystemLocaleStore? {
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
		return AndroidSystemLocaleStore(context)
	}

	@RequiresApi(Build.VERSION_CODES.TIRAMISU)
	private class AndroidSystemLocaleStore(private val context: Context) : SystemLocaleStore {
		override fun getApplicationLocaleTags(): String {
			val localeManager = context.getSystemService(LocaleManager::class.java) ?: return SYSTEM_DEFAULT_TAG
			val locales = localeManager.applicationLocales
			return if (locales.isEmpty) SYSTEM_DEFAULT_TAG else locales.toLanguageTags()
		}

		override fun setApplicationLocaleTags(tags: String) {
			val localeManager = context.getSystemService(LocaleManager::class.java) ?: return
			localeManager.applicationLocales = if (tags.isEmpty()) {
				LocaleList.getEmptyLocaleList()
			} else {
				LocaleList.forLanguageTags(tags)
			}
		}
	}

	private tailrec fun findActivity(context: Context): Activity? = when (context) {
		is Activity -> context
		is ContextWrapper -> findActivity(context.baseContext)
		else -> null
	}
}
