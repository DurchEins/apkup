package com.apkup

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class TranslationQualityGuardTest {

    private fun resolveResDir(): File =
        File("src/main/res").takeIf { it.isDirectory } ?: File("app/src/main/res")

    private fun resolveWebsiteI18nDir(): File =
        File("../website/src/i18n").takeIf { it.isDirectory } ?: File("website/src/i18n")

    private fun parseStringsXml(file: File): Map<String, Pair<Boolean, String>> {
        val dbf = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val doc = dbf.newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        val map = linkedMapOf<String, Pair<Boolean, String>>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            val name = el.getAttribute("name").trim()
            if (name.isEmpty()) continue
            val formatted = el.getAttribute("formatted") != "false"
            val translatable = el.getAttribute("translatable") != "false"
            if (translatable) {
                map[name] = formatted to el.textContent.orEmpty()
            }
        }
        return map
    }

    private fun extractFormatSpecifiers(value: String): List<String> {
        val regex = Regex("""%(?:\d+\$)?[sdfcx]""")
        return regex.findAll(value.replace("%%", ""))
            .map { it.value }
            .sorted()
            .toList()
    }

    @Test
    fun `all Android string locales preserve format specifiers against English source`() {
        val resDir = resolveResDir()
        val enFile = File(resDir, "values/strings.xml")
        assertTrue("English strings.xml must exist", enFile.isFile)
        val enMap = parseStringsXml(enFile)

        val localeDirs = resDir.listFiles { f -> f.isDirectory && f.name.startsWith("values-") }?.toList().orEmpty()
        assertTrue("Expected localized values-* folders", localeDirs.isNotEmpty())

        for (dir in localeDirs) {
            val file = File(dir, "strings.xml")
            if (!file.isFile) continue
            val locMap = parseStringsXml(file)
            for ((key, enPair) in enMap) {
                val (enFormatted, enValue) = enPair
                if (!enFormatted) continue
                val locPair = locMap[key] ?: continue
                val (locFormatted, locValue) = locPair
                if (!locFormatted) continue
                assertEquals(
                    "Placeholder mismatch in ${dir.name}/strings.xml for key '$key'",
                    extractFormatSpecifiers(enValue),
                    extractFormatSpecifiers(locValue)
                )
            }
        }
    }

    @Test
    fun `German Android strings define every translatable English key`() {
        val resDir = resolveResDir()
        val enFile = File(resDir, "values/strings.xml")
        val deFile = File(resDir, "values-de/strings.xml")
        assertTrue("English strings.xml must exist", enFile.isFile)
        assertTrue("German strings.xml must exist", deFile.isFile)

        val enMap = parseStringsXml(enFile)
        val deMap = parseStringsXml(deFile)

        val missingInDe = enMap.keys.filter { key -> deMap[key]?.second.isNullOrBlank() }
        assertTrue(
            "Missing or blank German translations in values-de/strings.xml: $missingInDe",
            missingInDe.isEmpty()
        )
    }

    @Test
    fun `Spanish Android strings preserve brands and block Weblate machine-translation regressions`() {
        val resDir = resolveResDir()
        val esFile = File(resDir, "values-es/strings.xml")
        assertTrue("Spanish strings.xml must exist", esFile.isFile)
        val esMap = parseStringsXml(esFile)

        assertEquals("Apps", esMap["tab_apps"]?.second)
        assertEquals("APKMirror", esMap["origin_apkmirror"]?.second)
        assertEquals("Buy Me a Coffee", esMap["support_bmac_title"]?.second)
        assertEquals("Coindrop", esMap["support_coindrop_title"]?.second)
        assertTrue(esMap["about_copyright"]?.second?.contains("DurchEins") == true)

        val forbiddenWordRegex = Regex("""\b(Apls|apls|bichos|Pinchado|Enfriarse|vale|vales|lastas)\b""", RegexOption.IGNORE_CASE)
        for ((key, pair) in esMap) {
            val text = pair.second
            assertFalse(
                "Forbidden Spanish regression in key '$key': $text",
                forbiddenWordRegex.containsMatchIn(text)
            )
            assertFalse("Forbidden 'Espejo APK' in '$key'", text.contains("Espejo APK"))
            assertFalse("Forbidden 'Lanzamiento monetario' in '$key'", text.contains("Lanzamiento monetario"))
            assertFalse("Forbidden 'Última actualizado' in '$key'", text.contains("Última actualizado"))
        }

        val lowBatteryText = esMap["notification_auto_update_abort_low_battery"]?.second.orEmpty()
        assertTrue(
            "Spanish low-battery abort text must refer to battery: $lowBatteryText",
            lowBatteryText.contains("batería", ignoreCase = true)
        )
        assertFalse(
            "Spanish low-battery abort text must not refer to root access: $lowBatteryText",
            lowBatteryText.contains("root", ignoreCase = true) || lowBatteryText.contains("(su)", ignoreCase = true)
        )

        val dbf = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val esDoc = dbf.newDocumentBuilder().parse(esFile)
        val pluralNodes = esDoc.getElementsByTagName("plurals")
        for (i in 0 until pluralNodes.length) {
            val pluralEl = pluralNodes.item(i) as? Element ?: continue
            val pluralName = pluralEl.getAttribute("name").trim()
            val items = pluralEl.getElementsByTagName("item")
            for (j in 0 until items.length) {
                val itemEl = items.item(j) as? Element ?: continue
                val quantity = itemEl.getAttribute("quantity").trim()
                val text = itemEl.textContent.orEmpty()
                assertFalse(
                    "Forbidden Spanish regression in plural '$pluralName' ($quantity): $text",
                    forbiddenWordRegex.containsMatchIn(text)
                )
                if (quantity == "many") {
                    assertFalse(
                        "Spanish 'many' plural '$pluralName' must not alter meaning with 'más de' / 'o más': $text",
                        Regex("""\b(más de|o más)\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)
                    )
                }
            }
        }
    }

    @Test
    fun `website Spanish i18n JSON is valid, matches English key structure, and avoids known defects`() {
        val i18nDir = resolveWebsiteI18nDir()
        val enFile = File(i18nDir, "en.json")
        val esFile = File(i18nDir, "es.json")
        assertTrue("website en.json must exist", enFile.isFile)
        assertTrue("website es.json must exist", esFile.isFile)

        val enJson = JsonParser.parseString(enFile.readText(Charsets.UTF_8))
        val esJson = JsonParser.parseString(esFile.readText(Charsets.UTF_8))
        assertEquals(collectJsonKeys(enJson, ""), collectJsonKeys(esJson, ""))

        val esText = esFile.readText(Charsets.UTF_8)
        assertFalse("Website es.json must not contain 'apls'", Regex("""\bapls\b""", RegexOption.IGNORE_CASE).containsMatchIn(esText))
        assertFalse("Website es.json must not contain 'Comprobatorio'", esText.contains("Comprobatorio"))
        assertFalse("Website es.json must not contain 'vales para Acceso Personal'", esText.contains("vales para Acceso Personal"))
        assertFalse("Website es.json must not invert Google account statement", esText.contains("es utilizada una cuenta de Google no personal"))
        assertFalse("Website es.json must keep Keep Android Open untranslated", esText.contains("Mantener Android Abierto"))
    }

    private fun collectJsonKeys(el: JsonElement, prefix: String): Set<String> {
        val keys = linkedSetOf<String>()
        when {
            el.isJsonObject -> {
                for ((k, v) in el.asJsonObject.entrySet()) {
                    val path = if (prefix.isEmpty()) k else "$prefix.$k"
                    keys += path
                    keys += collectJsonKeys(v, path)
                }
            }
            el.isJsonArray -> {
                keys += "$prefix[#${el.asJsonArray.size()}]"
                el.asJsonArray.forEachIndexed { idx, child ->
                    keys += collectJsonKeys(child, "$prefix[$idx]")
                }
            }
        }
        return keys
    }
}
