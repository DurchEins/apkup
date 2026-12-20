package com.apkup.util

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLocaleManagerTest {

    private class FakeContext(
        private val sharedPrefs: SharedPreferences? = null
    ) : ContextWrapper(null) {
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
            sharedPrefs ?: super.getSharedPreferences(name, mode)
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private val removals = HashSet<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = this
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun remove(key: String?): SharedPreferences.Editor = apply {
                if (key != null) removals.add(key)
            }

            override fun clear(): SharedPreferences.Editor = apply { clearAll = true }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearAll) data.clear()
                removals.forEach { data.remove(it) }
                pending.forEach { (k, v) ->
                    if (v == null) data.remove(k) else data[k] = v
                }
            }
        }
    }

    private class FakeSystemLocaleStore(initial: String = "") : AppLocaleManager.SystemLocaleStore {
        var tags: String = initial
        var setCalls: Int = 0

        override fun getApplicationLocaleTags(): String = tags

        override fun setApplicationLocaleTags(tags: String) {
            this.tags = tags
            setCalls++
        }
    }

    @Test
    fun `supported locales include all 34 languages with exact native display names`() {
        val expected = mapOf(
            "en" to "English",
            "de" to "Deutsch",
            "bg" to "Български",
            "ca" to "Català",
            "cs" to "Čeština",
            "da" to "Dansk",
            "el" to "Ελληνικά",
            "es" to "Español",
            "et" to "Eesti",
            "fi" to "Suomi",
            "fr" to "Français",
            "ga" to "Gaeilge",
            "hr" to "Hrvatski",
            "hu" to "Magyar",
            "is" to "Íslenska",
            "it" to "Italiano",
            "ja" to "日本語",
            "lt" to "Lietuvių",
            "lv" to "Latviešu",
            "mt" to "Malti",
            "nb" to "Norsk bokmål",
            "nl" to "Nederlands",
            "pl" to "Polski",
            "pt" to "Português",
            "ro" to "Română",
            "ru" to "Русский",
            "sk" to "Slovenčina",
            "sl" to "Slovenščina",
            "sq" to "Shqip",
            "sr" to "Српски",
            "sv" to "Svenska",
            "tr" to "Türkçe",
            "uk" to "Українська",
            "zh-Hans" to "简体中文"
        )
        assertEquals(34, AppLocaleManager.SUPPORTED_LOCALES.size)
        assertEquals(expected, AppLocaleManager.SUPPORTED_LOCALES.associate { it.tag to it.nativeName })
    }

    @Test
    fun `normalizeLanguageTag handles region variants, no alias, zh-Hans aliases, system default, and unknown tags`() {
        assertEquals("", AppLocaleManager.normalizeLanguageTag(null))
        assertEquals("", AppLocaleManager.normalizeLanguageTag(""))
        assertEquals("", AppLocaleManager.normalizeLanguageTag("   "))
        assertEquals("", AppLocaleManager.normalizeLanguageTag("system"))
        assertEquals("", AppLocaleManager.normalizeLanguageTag("default"))
        assertEquals("hu", AppLocaleManager.normalizeLanguageTag("hu"))
        assertEquals("hu", AppLocaleManager.normalizeLanguageTag("hu_HU"))
        assertEquals("de", AppLocaleManager.normalizeLanguageTag("de-AT,en-US"))
        assertEquals("nb", AppLocaleManager.normalizeLanguageTag("nb"))
        assertEquals("nb", AppLocaleManager.normalizeLanguageTag("no"))
        assertEquals("nb", AppLocaleManager.normalizeLanguageTag("no-NO"))
        assertEquals("nb", AppLocaleManager.normalizeLanguageTag("no_NO"))
        assertEquals("pl", AppLocaleManager.normalizeLanguageTag("pl-PL"))
        assertEquals("zh-Hans", AppLocaleManager.normalizeLanguageTag("zh-Hans"))
        assertEquals("zh-Hans", AppLocaleManager.normalizeLanguageTag("zh_CN"))
        assertEquals("zh-Hans", AppLocaleManager.normalizeLanguageTag("zh-SG"))
        assertEquals("zh-Hans", AppLocaleManager.normalizeLanguageTag("zh-Hans-CN"))
        assertEquals("zh-Hans", AppLocaleManager.normalizeLanguageTag("zh"))
        assertEquals("", AppLocaleManager.normalizeLanguageTag("xx-YY"))
    }

    @Test
    fun `localizedDisplayName returns localized subtitle when different from nativeName and null when identical`() {
        assertEquals("Ungarisch", AppLocaleManager.localizedDisplayName("hu", Locale.GERMAN))
        assertEquals("Polnisch", AppLocaleManager.localizedDisplayName("pl", Locale.GERMAN))
        assertNull(AppLocaleManager.localizedDisplayName("de", Locale.GERMAN))
        assertNull(AppLocaleManager.localizedDisplayName("en", Locale.ENGLISH))
        assertNull(AppLocaleManager.localizedDisplayName("unknown", Locale.GERMAN))
    }

    @Test
    fun `toJavaLocale and displayNameForTag resolve expected values`() {
        assertNull(AppLocaleManager.toJavaLocale(""))
        assertNull(AppLocaleManager.toJavaLocale("unknown"))
        assertEquals(Locale.SIMPLIFIED_CHINESE, AppLocaleManager.toJavaLocale("zh-Hans"))
        assertEquals("hu", AppLocaleManager.toJavaLocale("hu")?.language)

        assertEquals("System default", AppLocaleManager.displayNameForTag("", "System default"))
        assertEquals("Magyar", AppLocaleManager.displayNameForTag("hu", "System default"))
        assertEquals("简体中文", AppLocaleManager.displayNameForTag("zh-CN", "System default"))
    }

    @Test
    fun `API 33+ delegates read and write to SystemLocaleStore`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val context: Context = FakeContext()
        val store = FakeSystemLocaleStore()

        assertEquals("", AppLocaleManager.getActiveLanguageTag(context, prefs, sdkInt = 33, systemStore = store))

        val applied = AppLocaleManager.applyLanguageTag(
            context = context,
            rawTag = "hu",
            prefs = prefs,
            sdkInt = 33,
            systemStore = store
        )
        assertEquals("hu", applied)
        assertEquals("hu", store.tags)
        assertEquals(1, store.setCalls)
        assertEquals("hu", AppLocaleManager.getActiveLanguageTag(context, prefs, sdkInt = 33, systemStore = store))

        // Selecting same tag again is a no-op on system store
        AppLocaleManager.applyLanguageTag(context, "hu", prefs, sdkInt = 33, systemStore = store)
        assertEquals(1, store.setCalls)

        // Switching back to System default clears applicationLocales
        val reset = AppLocaleManager.applyLanguageTag(context, "", prefs, sdkInt = 33, systemStore = store)
        assertEquals("", reset)
        assertEquals("", store.tags)
        assertEquals(2, store.setCalls)
    }

    @Test
    fun `API 29-32 persists in Prefs and triggers recreate only on actual change`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val context: Context = FakeContext()
        var recreateCount = 0

        val applied = AppLocaleManager.applyLanguageTag(
            context = context,
            rawTag = "hu",
            prefs = prefs,
            sdkInt = 31,
            onLegacyRecreate = { recreateCount++ }
        )
        assertEquals("hu", applied)
        assertEquals("hu", prefs.appLanguageTag.get())
        assertEquals("hu", AppLocaleManager.getActiveLanguageTag(context, prefs, sdkInt = 31))
        assertEquals(1, recreateCount)

        // Selecting same tag does not recreate again
        AppLocaleManager.applyLanguageTag(
            context = context,
            rawTag = "hu",
            prefs = prefs,
            sdkInt = 31,
            onLegacyRecreate = { recreateCount++ }
        )
        assertEquals(1, recreateCount)

        // Switching back to system default clears pref and recreates
        val reset = AppLocaleManager.applyLanguageTag(
            context = context,
            rawTag = "",
            prefs = prefs,
            sdkInt = 31,
            onLegacyRecreate = { recreateCount++ }
        )
        assertEquals("", reset)
        assertEquals("", prefs.appLanguageTag.get())
        assertEquals(2, recreateCount)
    }

    @Test
    fun `wrapContext returns original context on API 33+ or when tag is system default`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val context: Context = FakeContext()

        assertSame(context, AppLocaleManager.wrapContext(context, prefs, sdkInt = 33))
        assertSame(context, AppLocaleManager.wrapContext(context, prefs, sdkInt = 31))
        assertFalse(prefs.appLanguageTag.get().isNotEmpty())
    }

    @Test
    fun `locales_config xml declares all 34 supported locales including hu and new EU locales`() {
        val xmlFile = sequenceOf(
            File("src/main/res/xml/locales_config.xml"),
            File("app/src/main/res/xml/locales_config.xml")
        ).firstOrNull { it.isFile } ?: error("Could not locate locales_config.xml")

        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xmlFile)
        val nodes = doc.getElementsByTagName("locale")
        val declared = (0 until nodes.length).mapNotNull { i ->
            nodes.item(i).attributes?.getNamedItem("android:name")?.nodeValue
        }.toSet()

        val expected = AppLocaleManager.SUPPORTED_LOCALES.map { it.tag }.toSet()
        assertTrue("Expected locales_config.xml to include hu, found: $declared", "hu" in declared)
        assertEquals(expected, declared)
    }

    @Test
    fun `syncLegacyMirrorFromPrefs skips prefsProvider on API 33+ and when mirror key already exists`() {
        val sharedPrefs = InMemorySharedPreferences()
        val context: Context = FakeContext(sharedPrefs)
        val providerCalls = AtomicInteger(0)
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            appLanguageTag.put("de")
        }

        // API 33+: must not resolve prefsProvider at all
        AppLocaleManager.syncLegacyMirrorFromPrefs(context, sdkInt = 33) {
            providerCalls.incrementAndGet()
            prefs
        }
        assertEquals(0, providerCalls.get())
        assertFalse(sharedPrefs.contains(AppLocaleManager.LEGACY_LOCALE_PREF_KEY))

        // API < 33 with mirror already populated: must not resolve prefsProvider
        sharedPrefs.edit().putString(AppLocaleManager.LEGACY_LOCALE_PREF_KEY, "fr").commit()
        AppLocaleManager.syncLegacyMirrorFromPrefs(context, sdkInt = 31) {
            providerCalls.incrementAndGet()
            prefs
        }
        assertEquals(0, providerCalls.get())
        assertEquals("fr", sharedPrefs.getString(AppLocaleManager.LEGACY_LOCALE_PREF_KEY, null))

        // API < 33 with missing mirror: resolves prefsProvider once and populates mirror
        sharedPrefs.edit().clear().commit()
        AppLocaleManager.syncLegacyMirrorFromPrefs(context, sdkInt = 31) {
            providerCalls.incrementAndGet()
            prefs
        }
        assertEquals(1, providerCalls.get())
        assertEquals("de", sharedPrefs.getString(AppLocaleManager.LEGACY_LOCALE_PREF_KEY, null))
    }
}
