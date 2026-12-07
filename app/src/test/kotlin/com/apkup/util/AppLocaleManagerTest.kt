package com.apkup.util

import android.content.Context
import android.content.ContextWrapper
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLocaleManagerTest {

    private class FakeContext : ContextWrapper(null)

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
    fun `supported locales include all 10 languages with exact native display names`() {
        val expected = mapOf(
            "en" to "English",
            "de" to "Deutsch",
            "es" to "Español",
            "fr" to "Français",
            "hu" to "Magyar",
            "it" to "Italiano",
            "ja" to "日本語",
            "pt" to "Português",
            "ru" to "Русский",
            "zh-Hans" to "简体中文"
        )
        assertEquals(10, AppLocaleManager.SUPPORTED_LOCALES.size)
        assertEquals(expected, AppLocaleManager.SUPPORTED_LOCALES.associate { it.tag to it.nativeName })
    }

    @Test
    fun `normalizeLanguageTag handles region variants, zh-Hans aliases, system default, and unknown tags`() {
        assertEquals("", AppLocaleManager.normalizeLanguageTag(null))
        assertEquals("", AppLocaleManager.normalizeLanguageTag(""))
        assertEquals("", AppLocaleManager.normalizeLanguageTag("   "))
        assertEquals("", AppLocaleManager.normalizeLanguageTag("system"))
        assertEquals("", AppLocaleManager.normalizeLanguageTag("default"))
        assertEquals("hu", AppLocaleManager.normalizeLanguageTag("hu"))
        assertEquals("hu", AppLocaleManager.normalizeLanguageTag("hu_HU"))
        assertEquals("de", AppLocaleManager.normalizeLanguageTag("de-AT,en-US"))
        assertEquals("zh-Hans", AppLocaleManager.normalizeLanguageTag("zh-Hans"))
        assertEquals("zh-Hans", AppLocaleManager.normalizeLanguageTag("zh_CN"))
        assertEquals("zh-Hans", AppLocaleManager.normalizeLanguageTag("zh-SG"))
        assertEquals("zh-Hans", AppLocaleManager.normalizeLanguageTag("zh-Hans-CN"))
        assertEquals("zh-Hans", AppLocaleManager.normalizeLanguageTag("zh"))
        assertEquals("", AppLocaleManager.normalizeLanguageTag("xx-YY"))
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
    fun `locales_config xml declares all 10 supported locales including hu`() {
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
}
