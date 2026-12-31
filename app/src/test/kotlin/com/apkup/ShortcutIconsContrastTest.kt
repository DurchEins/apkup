package com.apkup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.pow

class ShortcutIconsContrastTest {

	private fun locateAppDir(): File {
		val candidates = listOf(File("app"), File("."))
		return candidates.firstOrNull { File(it, "src/main/res/xml/shortcuts.xml").isFile }
			?: error("Could not locate app/ directory from ${File(".").absolutePath}")
	}

	private fun parseShortcutIcons(xmlFile: File): Map<String, String> {
		val content = xmlFile.readText(Charsets.UTF_8)
		val shortcutRegex = Regex("""<shortcut\b[^>]*>""", setOf(RegexOption.DOT_MATCHES_ALL))
		val idRegex = Regex("""android:shortcutId="([^"]+)"""")
		val iconRegex = Regex("""android:icon="@drawable/([^"]+)"""")
		val result = linkedMapOf<String, String>()
		for (match in shortcutRegex.findAll(content)) {
			val block = match.value
			val id = idRegex.find(block)?.groupValues?.get(1)
			val icon = iconRegex.find(block)?.groupValues?.get(1)
			if (id != null && icon != null) {
				result[id] = icon
			}
		}
		return result
	}

	private fun parseColors(colorsXml: File): Map<String, Int> {
		val content = colorsXml.readText(Charsets.UTF_8)
		val regex = Regex("""<color\s+name="([^"]+)">\s*#([0-9A-Fa-f]{6,8})\s*</color>""")
		return regex.findAll(content).associate { m ->
			val hex = m.groupValues[2]
			val argb = if (hex.length == 6) {
				(0xFF000000L or hex.toLong(16)).toInt()
			} else {
				hex.toLong(16).toInt()
			}
			m.groupValues[1] to argb
		}
	}

	private fun relativeLuminance(argb: Int): Double {
		fun channel(c: Int): Double {
			val s = (c and 0xFF) / 255.0
			return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
		}
		val r = channel(argb ushr 16)
		val g = channel(argb ushr 8)
		val b = channel(argb)
		return 0.2126 * r + 0.7152 * g + 0.0722 * b
	}

	private fun contrastRatio(fgArgb: Int, bgArgb: Int): Double {
		val l1 = relativeLuminance(fgArgb)
		val l2 = relativeLuminance(bgArgb)
		val lighter = maxOf(l1, l2)
		val darker = minOf(l1, l2)
		return (lighter + 0.05) / (darker + 0.05)
	}

	@Test
	fun `main and debug shortcuts reference identical adaptive icons with 25 percent inset foregrounds`() {
		val appDir = locateAppDir()
		val mainIcons = parseShortcutIcons(File(appDir, "src/main/res/xml/shortcuts.xml"))
		val debugIcons = parseShortcutIcons(File(appDir, "src/debug/res/xml/shortcuts.xml"))

		assertEquals("main and debug shortcuts must declare the same 4 icons", mainIcons, debugIcons)
		assertEquals(4, mainIcons.size)

		val drawableDir = File(appDir, "src/main/res/drawable")
		val fgRefRegex = Regex("""android:drawable="@drawable/([^"]+)"""")
		mainIcons.forEach { (shortcutId, drawableName) ->
			val adaptiveFile = File(drawableDir, "$drawableName.xml")
			assertTrue("Shortcut '$shortcutId' drawable ${adaptiveFile.name} must exist", adaptiveFile.isFile)
			val xml = adaptiveFile.readText(Charsets.UTF_8)
			assertTrue("Shortcut '$shortcutId' must use <adaptive-icon>", xml.contains("<adaptive-icon"))
			assertTrue(
				"Shortcut '$shortcutId' background must reference @color/shortcut_icon_background",
				xml.contains("""android:drawable="@color/shortcut_icon_background"""")
			)
			assertTrue(
				"Shortcut '$shortcutId' foreground must apply 25% inset for adaptive safe zone",
				xml.contains("""android:inset="25%"""")
			)
			val fgName = fgRefRegex.find(xml)?.groupValues?.get(1)
			assertNotNull("Shortcut '$shortcutId' must reference a foreground vector drawable", fgName)
			val fgFile = File(drawableDir, "$fgName.xml")
			assertTrue("Foreground drawable ${fgFile.name} must exist", fgFile.isFile)
			val fgXml = fgFile.readText(Charsets.UTF_8)
			assertTrue(
				"Foreground ${fgFile.name} must use @color/shortcut_icon_foreground",
				fgXml.contains("@color/shortcut_icon_foreground")
			)
			assertTrue(
				"Foreground ${fgFile.name} must not hardcode pure black or white",
				!fgXml.contains("#FF000000", ignoreCase = true) &&
					!fgXml.contains("#000000") &&
					!fgXml.contains("#FFFFFFFF", ignoreCase = true)
			)
		}
	}

	@Test
	fun `shortcut adaptive icon day and night color pairs exceed WCAG 2_2 SC 1_4_11 contrast`() {
		val appDir = locateAppDir()
		val lightColors = parseColors(File(appDir, "src/main/res/values/colors.xml"))
		val nightColors = parseColors(File(appDir, "src/main/res/values-night/colors.xml"))

		val lightBg = requireNotNull(lightColors["shortcut_icon_background"]) { "Missing light shortcut_icon_background" }
		val lightFg = requireNotNull(lightColors["shortcut_icon_foreground"]) { "Missing light shortcut_icon_foreground" }
		val lightRatio = contrastRatio(lightFg, lightBg)
		assertTrue("Light shortcut icon contrast ($lightRatio) must be >= 4.5:1 (SC 1.4.11 >= 3.0:1)", lightRatio >= 4.5)

		val nightBg = requireNotNull(nightColors["shortcut_icon_background"]) { "Missing night shortcut_icon_background" }
		val nightFg = requireNotNull(nightColors["shortcut_icon_foreground"]) { "Missing night shortcut_icon_foreground" }
		val nightRatio = contrastRatio(nightFg, nightBg)
		assertTrue("Night shortcut icon contrast ($nightRatio) must be >= 4.5:1 (SC 1.4.11 >= 3.0:1)", nightRatio >= 4.5)
	}
}
