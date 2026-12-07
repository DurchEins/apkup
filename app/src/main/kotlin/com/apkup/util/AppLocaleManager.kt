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
		AppLocaleOption("es", "Español"),
		AppLocaleOption("fr", "Français"),
		AppLocaleOption("hu", "Magyar"),
		AppLocaleOption("it", "Italiano"),
		AppLocaleOption("ja", "日本語"),
		AppLocaleOption("pt", "Português"),
		AppLocaleOption("ru", "Русский"),
		AppLocaleOption("zh-Hans", "简体中文")
	)

	private val SUPPORTED_BY_TAG: Map<String, AppLocaleOption> =
		SUPPORTED_LOCALES.associateBy { it.tag }

	private val SIMPLE_LANGUAGE_CODES: Set<String> = setOf(
		"en", "de", "es", "fr", "hu", "it", "ja", "pt", "ru"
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
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
		runCatching {
			val fastPrefs = context.getSharedPreferences(LEGACY_LOCALE_PREFS_NAME, Context.MODE_PRIVATE)
			if (!fastPrefs.contains(LEGACY_LOCALE_PREF_KEY)) {
				val fromPrefs = normalizeLanguageTag(prefs.appLanguageTag.get())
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
