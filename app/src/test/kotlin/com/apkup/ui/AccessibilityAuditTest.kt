package com.apkup.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import com.apkup.data.snack.TextSnack
import com.apkup.data.ui.cleanChangelogSpeechText
import com.apkup.data.ui.cleanChangelogText
import com.apkup.ui.component.ProgressAnnouncementThrottler
import com.apkup.ui.component.ScanSourceStatus
import com.apkup.ui.component.formatProgressMilestoneText
import com.apkup.ui.component.formatScanTrayAnnouncement
import com.apkup.ui.theme.A11yDarkColors
import com.apkup.ui.theme.A11yDarkExtendedColors
import com.apkup.ui.theme.A11yLightColors
import com.apkup.ui.theme.A11yLightExtendedColors
import com.apkup.ui.theme.ApkUpExtendedColors
import com.apkup.ui.theme.DarkColors
import com.apkup.ui.theme.DarkExtendedColors
import com.apkup.ui.theme.LightColors
import com.apkup.ui.theme.LightExtendedColors
import com.apkup.util.SolarScheduleCalculator
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.util.TimeZone
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Automated WCAG 2.2 AA contrast & 34-locale accessibility string resource verification.
 */
class AccessibilityAuditTest {

    private fun linearChannel(component: Float): Double {
        val c = component.toDouble()
        return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    private fun relativeLuminance(color: Color): Double =
        0.2126 * linearChannel(color.red) +
            0.7152 * linearChannel(color.green) +
            0.0722 * linearChannel(color.blue)

    private fun contrastRatio(fg: Color, bg: Color): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }

    private fun assertContrast(label: String, fg: Color, bg: Color, minRatio: Double = 4.5) {
        val ratio = contrastRatio(fg, bg)
        assertTrue(
            "$label contrast ${"%.2f".format(ratio)}:1 is below WCAG AA $minRatio:1",
            ratio >= minRatio
        )
    }

    private fun verifyColorSchemeContrast(
        name: String,
        scheme: ColorScheme,
        ext: ApkUpExtendedColors,
        minTextRatio: Double = 4.5
    ) {
        val surfaces = listOf(
            "background" to scheme.background,
            "surface" to scheme.surface,
            "surfaceContainerLowest" to scheme.surfaceContainerLowest,
            "surfaceContainerLow" to scheme.surfaceContainerLow,
            "surfaceContainer" to scheme.surfaceContainer,
            "surfaceContainerHigh" to scheme.surfaceContainerHigh,
            "surfaceContainerHighest" to scheme.surfaceContainerHighest
        )
        for ((surfaceName, surfaceColor) in surfaces) {
            assertContrast("$name onSurface/$surfaceName", scheme.onSurface, surfaceColor, minTextRatio)
            assertContrast("$name onSurfaceVariant/$surfaceName", scheme.onSurfaceVariant, surfaceColor, minTextRatio)
            assertContrast("$name primary/$surfaceName", scheme.primary, surfaceColor, minTextRatio)
            assertContrast("$name secondary/$surfaceName", scheme.secondary, surfaceColor, minTextRatio)
            assertContrast("$name tertiary/$surfaceName", scheme.tertiary, surfaceColor, minTextRatio)
            assertContrast("$name error/$surfaceName", scheme.error, surfaceColor, minTextRatio)
            assertContrast("$name success/$surfaceName", ext.success, surfaceColor, minTextRatio)
            assertContrast("$name warning/$surfaceName", ext.warning, surfaceColor, minTextRatio)
            assertContrast("$name info/$surfaceName", ext.info, surfaceColor, minTextRatio)
            assertContrast("$name outline/$surfaceName", scheme.outline, surfaceColor, 3.0)
            assertContrast("$name outlineVariant/$surfaceName", scheme.outlineVariant, surfaceColor, 3.0)
        }
        assertContrast("$name onBackground/background", scheme.onBackground, scheme.background, minTextRatio)
        assertContrast("$name onPrimary/primary", scheme.onPrimary, scheme.primary, minTextRatio)
        assertContrast("$name onPrimaryContainer/primaryContainer", scheme.onPrimaryContainer, scheme.primaryContainer, minTextRatio)
        assertContrast("$name onSecondary/secondary", scheme.onSecondary, scheme.secondary, minTextRatio)
        assertContrast("$name onSecondaryContainer/secondaryContainer", scheme.onSecondaryContainer, scheme.secondaryContainer, minTextRatio)
        assertContrast("$name onTertiary/tertiary", scheme.onTertiary, scheme.tertiary, minTextRatio)
        assertContrast("$name onTertiaryContainer/tertiaryContainer", scheme.onTertiaryContainer, scheme.tertiaryContainer, minTextRatio)
        assertContrast("$name onError/error", scheme.onError, scheme.error, minTextRatio)
        assertContrast("$name onErrorContainer/errorContainer", scheme.onErrorContainer, scheme.errorContainer, minTextRatio)

        assertContrast("$name onWarning/warning", ext.onWarning, ext.warning, minTextRatio)
        assertContrast("$name onWarningContainer/warningContainer", ext.onWarningContainer, ext.warningContainer, minTextRatio)
        assertContrast("$name onSuccess/success", ext.onSuccess, ext.success, minTextRatio)
        assertContrast("$name onSuccessContainer/successContainer", ext.onSuccessContainer, ext.successContainer, minTextRatio)
        assertContrast("$name onInfo/info", ext.onInfo, ext.info, minTextRatio)
        assertContrast("$name onInfoContainer/infoContainer", ext.onInfoContainer, ext.infoContainer, minTextRatio)
    }

    @Test
    fun `harmonizeExtendedColors guarantees WCAG 2_2 AA contrast on dynamic surfaces`() {
        val brightDynamicLight = LightColors.copy(surfaceContainerHighest = Color(0xFFD5D2CC))
        val harmonizedLight = com.apkup.ui.theme.harmonizeExtendedColors(LightExtendedColors, brightDynamicLight, darkTheme = false)
        assertContrast("DynamicLight success", harmonizedLight.success, brightDynamicLight.surfaceContainerHighest, 4.5)
        assertContrast("DynamicLight warning", harmonizedLight.warning, brightDynamicLight.surfaceContainerHighest, 4.5)
        assertContrast("DynamicLight info", harmonizedLight.info, brightDynamicLight.surfaceContainerHighest, 4.5)

        val brightDynamicDark = DarkColors.copy(surfaceContainerHighest = Color(0xFF424754))
        val harmonizedDark = com.apkup.ui.theme.harmonizeExtendedColors(DarkExtendedColors, brightDynamicDark, darkTheme = true)
        assertContrast("DynamicDark success", harmonizedDark.success, brightDynamicDark.surfaceContainerHighest, 4.5)
        assertContrast("DynamicDark warning", harmonizedDark.warning, brightDynamicDark.surfaceContainerHighest, 4.5)
        assertContrast("DynamicDark info", harmonizedDark.info, brightDynamicDark.surfaceContainerHighest, 4.5)
    }

    @Test
    fun `Light and Dark Material 3 color schemes meet WCAG 2_2 AA text contrast`() {
        verifyColorSchemeContrast("Light", LightColors, LightExtendedColors, 4.5)
        verifyColorSchemeContrast("Dark", DarkColors, DarkExtendedColors, 4.5)
    }

    @Test
    fun `Accessibility Light and Dark schemes meet strict WCAG 2_2 AAA 7_0 text contrast and crisp UI borders`() {
        verifyColorSchemeContrast("A11yLight", A11yLightColors, A11yLightExtendedColors, 7.0)
        verifyColorSchemeContrast("A11yDark", A11yDarkColors, A11yDarkExtendedColors, 7.0)
        assertContrast("A11yLight outlineVariant/surfaceContainerLow", A11yLightColors.outlineVariant, A11yLightColors.surfaceContainerLow, 3.0)
        assertContrast("A11yDark outlineVariant/surfaceContainerLow", A11yDarkColors.outlineVariant, A11yDarkColors.surfaceContainerLow, 3.0)
    }

    @Test
    fun `SolarScheduleCalculator switches day and night offline without location permission`() {
        val berlin = TimeZone.getTimeZone("Europe/Berlin")
        val winterWindow = SolarScheduleCalculator.calculateSolarWindow(
            date = LocalDate.of(2026, 11, 24),
            timeZone = berlin,
            epochMillis = Instant.parse("2026-11-24T12:00:00Z").toEpochMilli()
        )
        assertTrue("Expected Berlin winter sunrise 07:00-08:30, was ${winterWindow.sunriseMinutes}", winterWindow.sunriseMinutes in (7 * 60)..(8 * 60 + 30))
        assertTrue("Expected Berlin winter sunset 15:30-17:00, was ${winterWindow.sunsetMinutes}", winterWindow.sunsetMinutes in (15 * 60 + 30)..(17 * 60))

        // 11:00 UTC = 12:00 CET (daytime -> Light AAA), 19:00 UTC = 20:00 CET (night -> Dark AAA)
        val noonBerlin = Instant.parse("2026-11-24T11:00:00Z").toEpochMilli()
        val nightBerlin = Instant.parse("2026-11-24T19:00:00Z").toEpochMilli()
        assertFalse(SolarScheduleCalculator.isDarkAt(SolarScheduleCalculator.SUBMODE_AUTO_SUN, timeZone = berlin, epochMillis = noonBerlin))
        assertTrue(SolarScheduleCalculator.isDarkAt(SolarScheduleCalculator.SUBMODE_AUTO_SUN, timeZone = berlin, epochMillis = nightBerlin))

        // Manual AAA submodes ignore time of day
        assertFalse(SolarScheduleCalculator.isDarkAt(SolarScheduleCalculator.SUBMODE_LIGHT_AAA, timeZone = berlin, epochMillis = nightBerlin))
        assertTrue(SolarScheduleCalculator.isDarkAt(SolarScheduleCalculator.SUBMODE_DARK_AAA, timeZone = berlin, epochMillis = noonBerlin))

        // Custom sunrise/sunset override works cleanly
        assertTrue(
            SolarScheduleCalculator.isDarkAt(
                subMode = SolarScheduleCalculator.SUBMODE_AUTO_SUN,
                customSunriseMinutes = 13 * 60,
                customSunsetMinutes = 20 * 60,
                timeZone = berlin,
                epochMillis = noonBerlin
            )
        )
        assertEquals("07:45", SolarScheduleCalculator.formatMinutesHHmm(7 * 60 + 45))
        assertTrue(SolarScheduleCalculator.millisUntilNextTransition(timeZone = berlin, epochMillis = noonBerlin) > 1_000L)
    }

    @Test
    fun `Changelog cleaners strip HTML, Markdown syntax, long URLs, and raw hex hashes for visual and speech output`() {
        val raw = """
            <!-- hidden release note comment -->
            ## Highlights in [v2.0](https://github.com/example/app/releases/tag/v2.0)
            - **Faster startup** and `clean` UI
            SHA256: 0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef
            Full details at https://example.com/very/long/release/notes/url
        """.trimIndent()

        val visual = cleanChangelogText(raw)
        assertFalse(visual.contains("<!--"))
        assertFalse(visual.contains("##"))
        assertFalse(visual.contains("**"))
        assertFalse(visual.contains("`"))
        assertFalse(visual.contains("]("))
        assertTrue(visual.contains("Highlights in v2.0"))
        assertTrue(visual.contains("• Faster startup and clean UI"))

        val speech = cleanChangelogSpeechText(raw)
        assertFalse(speech.contains("https://"))
        assertFalse(speech.contains("0123456789abcdef0123456789abcdef"))
        assertTrue(speech.contains("Highlights in v2.0"))
    }

    @Test
    fun `All 34 Android locale string files parse cleanly and define every accessibility label`() {
        val localeDirs = listOf(
            "values",
            "values-de",
            "values-bg",
            "values-ca",
            "values-cs",
            "values-da",
            "values-el",
            "values-es",
            "values-et",
            "values-fi",
            "values-fr",
            "values-ga",
            "values-hr",
            "values-hu",
            "values-is",
            "values-it",
            "values-ja",
            "values-lt",
            "values-lv",
            "values-mt",
            "values-nb",
            "values-nl",
            "values-pl",
            "values-pt",
            "values-ro",
            "values-ru",
            "values-sk",
            "values-sl",
            "values-sq",
            "values-sr",
            "values-sv",
            "values-tr",
            "values-uk",
            "values-zh-rCN"
        )
        val requiredKeys = listOf(
            "updates_more_actions_cd",
            "a11y_state_expanded",
            "a11y_state_collapsed",
            "a11y_clear_search",
            "a11y_close_search",
            "a11y_select_item",
            "a11y_deselect_item",
            "theme_a11y",
            "a11y_theme_mode_title",
            "a11y_submode_auto_sun",
            "a11y_submode_light",
            "a11y_submode_dark",
            "a11y_sun_schedule_info",
            "a11y_sun_custom_info",
            "a11y_sun_customize_btn",
            "a11y_sun_reset_btn",
            "dynamic_color_paused_a11y",
            "a11y_nav_badge_attention",
            "a11y_nav_badge_count",
            "onboarding_mode_title",
            "onboarding_mode_standard_title",
            "onboarding_mode_standard_desc",
            "onboarding_mode_a11y_title",
            "onboarding_mode_a11y_desc",
            "theme_mode_section_title",
            "a11y_accessible_ui_title",
            "a11y_accessible_ui_subtitle",
            "a11y_sun_sunrise_label",
            "a11y_sun_sunset_label",
            "a11y_lists_active_note",
            "a11y_action_expand",
            "a11y_action_collapse",
            "a11y_move_up",
            "a11y_move_down",
            "a11y_apps_list_active_hint",
            "a11y_apps_section_header",
            "a11y_options_action",
            "a11y_close_action",
            "a11y_updates_status_summary",
            "a11y_updates_more_actions",
            "a11y_updates_sources_more_singular",
            "a11y_updates_sources_more_plural",
            "a11y_updates_verified",
            "a11y_version_to",
            "updates_select_action",
            "a11y_selected_label",
            "a11y_error_banner_previous",
            "a11y_error_banner_next",
            "apps_refresh_action",
            "apps_newly_updated_badge",
            "settings_language_title",
            "settings_language_system",
            "settings_language_system_desc",
            "settings_language_sheet_title",
            "settings_language_sheet_desc",
            "source_badge_open_a11y",
            "multi_source_badge_open_a11y",
            "widget_updates_description",
            "widget_updates_checking",
            "widget_updates_never_checked",
            "widget_updates_up_to_date",
            "widget_updates_last_checked",
            "widget_updates_tap_to_check",
            "widget_updates_preview_badge"
        )
        val requiredWidgetEnDeKeys = listOf(
            "widget_updates_refresh_cd",
            "widget_updates_root_cd"
        )
        val resRoot = locateResRoot()

        val factory = DocumentBuilderFactory.newInstance()
        for (dirName in localeDirs) {
            val stringsFile = File(resRoot, "$dirName/strings.xml")
            assertTrue("Missing $dirName/strings.xml", stringsFile.isFile)
            val doc = factory.newDocumentBuilder().parse(stringsFile)
            val nodes = doc.getElementsByTagName("string")
            val valuesByName = mutableMapOf<String, String>()
            for (i in 0 until nodes.length) {
                val el = nodes.item(i)
                val key = el.attributes?.getNamedItem("name")?.nodeValue ?: continue
                valuesByName[key] = el.textContent.orEmpty().trim()
            }
            for (key in requiredKeys) {
                val value = valuesByName[key]
                assertTrue("Missing key '$key' in $dirName/strings.xml", !value.isNullOrBlank())
                assertFalse(
                    "Key '$key' in $dirName/strings.xml still contains generic placeholder",
                    value.equals("Icon", ignoreCase = true) || value.equals("TODO", ignoreCase = true)
                )
            }

            val pluralsNodes = doc.getElementsByTagName("plurals")
            var hasWidgetUpdatesAvailable = false
            for (i in 0 until pluralsNodes.length) {
                val el = pluralsNodes.item(i)
                val key = el.attributes?.getNamedItem("name")?.nodeValue
                if (key == "widget_updates_available") {
                    val items = el.childNodes
                    var nonBlankItemCount = 0
                    for (j in 0 until items.length) {
                        val item = items.item(j)
                        if (item.nodeName == "item" && !item.textContent.isNullOrBlank()) {
                            nonBlankItemCount++
                        }
                    }
                    hasWidgetUpdatesAvailable = nonBlankItemCount > 0
                    break
                }
            }
            assertTrue("Missing or empty plurals 'widget_updates_available' in $dirName/strings.xml", hasWidgetUpdatesAvailable)

            if (dirName == "values" || dirName == "values-de") {
                for (key in requiredWidgetEnDeKeys) {
                    val value = valuesByName[key]
                    assertTrue("Missing key '$key' in $dirName/strings.xml", !value.isNullOrBlank())
                    assertFalse(
                        "Key '$key' in $dirName/strings.xml still contains generic placeholder",
                        value.equals("Icon", ignoreCase = true) || value.equals("TODO", ignoreCase = true)
                    )
                }
                val rootCd = valuesByName["widget_updates_root_cd"].orEmpty()
                assertTrue(
                    "widget_updates_root_cd in $dirName/strings.xml must format status and time placeholders",
                    rootCd.contains("%1\$s") && rootCd.contains("%2\$s")
                )
            }

            if (dirName == "values-de") {
                assertEquals("Vorschau", valuesByName["widget_updates_preview_badge"])
                val desc = valuesByName["widget_updates_description"].orEmpty()
                assertTrue("Expected German widget_updates_description to contain 'Vorschau'", desc.contains("Vorschau"))
                assertFalse("German widget_updates_description should not contain untranslated 'Preview'", desc.contains("Preview"))
            }
        }
    }

    private fun locateResRoot(): File =
        sequenceOf(File("src/main/res"), File("app/src/main/res"))
            .firstOrNull { it.isDirectory }
            ?: error("Could not locate Android res directory")

    private fun locateKotlinRoot(): File =
        sequenceOf(File("src/main/kotlin"), File("app/src/main/kotlin"))
            .firstOrNull { it.isDirectory }
            ?: error("Could not locate Android kotlin source directory")

    private fun parseColorResources(file: File): Map<String, String> {
        assertTrue("Missing color resource file ${file.path}", file.isFile)
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("color")
        val colors = mutableMapOf<String, String>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i)
            val name = el.attributes?.getNamedItem("name")?.nodeValue ?: continue
            colors[name] = el.textContent.orEmpty().trim()
        }
        return colors
    }

    private fun parseHexColor(hex: String): Color {
        val clean = hex.removePrefix("#")
        val argb = when (clean.length) {
            6 -> (0xFF000000L or clean.toLong(16)).toInt()
            8 -> clean.toLong(16).toInt()
            else -> error("Unsupported hex color format: '$hex'")
        }
        return Color(argb)
    }

    private fun parseDimenValue(raw: String?, expectedUnit: String): Float {
        assertTrue("Expected dimension ending with '$expectedUnit', got '$raw'", raw != null && raw.endsWith(expectedUnit))
        return raw!!.removeSuffix(expectedUnit).toFloat()
    }

    @Test
    fun `Widget light and night colors meet WCAG 2_2 AA contrast and API 31+ palettes define widget_outline and widget_focus_ring`() {
        val resRoot = locateResRoot()
        val requiredTokens = listOf(
            "widget_surface",
            "widget_on_surface",
            "widget_on_surface_variant",
            "widget_primary_container",
            "widget_on_primary_container",
            "widget_outline",
            "widget_ripple",
            "widget_focus_ring"
        )

        for (qualifiers in listOf("values", "values-night")) {
            val colors = parseColorResources(File(resRoot, "$qualifiers/colors.xml"))
            for (token in requiredTokens) {
                assertTrue("Missing '$token' in $qualifiers/colors.xml", !colors[token].isNullOrBlank())
            }
            val surface = parseHexColor(colors.getValue("widget_surface"))
            val onSurface = parseHexColor(colors.getValue("widget_on_surface"))
            val onSurfaceVariant = parseHexColor(colors.getValue("widget_on_surface_variant"))
            val primaryContainer = parseHexColor(colors.getValue("widget_primary_container"))
            val onPrimaryContainer = parseHexColor(colors.getValue("widget_on_primary_container"))
            val outline = parseHexColor(colors.getValue("widget_outline"))
            val focusRing = parseHexColor(colors.getValue("widget_focus_ring"))

            assertContrast("$qualifiers widget_on_surface/widget_surface", onSurface, surface, 4.5)
            assertContrast("$qualifiers widget_on_surface_variant/widget_surface", onSurfaceVariant, surface, 4.5)
            assertContrast("$qualifiers widget_on_primary_container/widget_primary_container", onPrimaryContainer, primaryContainer, 4.5)
            assertContrast("$qualifiers widget_outline/widget_surface", outline, surface, 3.0)
            assertContrast("$qualifiers widget_focus_ring/widget_surface", focusRing, surface, 3.0)
            assertContrast("$qualifiers widget_focus_ring/widget_primary_container", focusRing, primaryContainer, 3.0)
        }

        for (qualifiers in listOf("values-v31", "values-night-v31")) {
            val colors = parseColorResources(File(resRoot, "$qualifiers/colors.xml"))
            for (token in requiredTokens) {
                assertTrue("Missing '$token' in $qualifiers/colors.xml", !colors[token].isNullOrBlank())
            }
        }
    }

    private fun isDescendantOf(node: org.w3c.dom.Node, ancestor: org.w3c.dom.Node): Boolean {
        var current = node.parentNode
        while (current != null) {
            if (current === ancestor) return true
            current = current.parentNode
        }
        return false
    }

    private fun assertFocusRingSelector(drawableFile: File) {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(drawableFile)
        val selectors = doc.getElementsByTagName("selector")
        assertTrue("${drawableFile.name} must define a <selector> for focus state", selectors.length >= 1)

        val items = doc.getElementsByTagName("item")
        var foundFocusedStroke = false
        for (i in 0 until items.length) {
            val item = items.item(i) as? org.w3c.dom.Element ?: continue
            if (item.getAttribute("android:state_focused") == "true") {
                val strokes = item.getElementsByTagName("stroke")
                assertTrue("${drawableFile.name} focused state must define a <stroke>", strokes.length >= 1)
                val strokeAttrs = strokes.item(0).attributes
                val strokeWidthDp = parseDimenValue(strokeAttrs?.getNamedItem("android:width")?.nodeValue, "dp")
                assertTrue(
                    "${drawableFile.name} focus ring stroke must be 2dp..3dp, was ${strokeWidthDp}dp",
                    strokeWidthDp in 2f..3f
                )
                assertEquals(
                    "@color/widget_focus_ring",
                    strokeAttrs?.getNamedItem("android:color")?.nodeValue
                )
                foundFocusedStroke = true
            }
        }
        assertTrue("${drawableFile.name} must define an <item android:state_focused=\"true\"> with focus ring", foundFocusedStroke)
    }

    @Test
    fun `Homescreen widget XML enforces scaling, touch target, TalkBack semantics, focus ring, and clean drawables`() {
        val resRoot = locateResRoot()
        val factory = DocumentBuilderFactory.newInstance()

        // 1. Metadata: minimum dimensions >= 180dp x 140dp and 3x2 target cells for 200% text scaling
        val infoDoc = factory.newDocumentBuilder().parse(File(resRoot, "xml/updates_widget_info.xml"))
        val providerEl = infoDoc.documentElement
        val minWidth = parseDimenValue(providerEl.attributes?.getNamedItem("android:minWidth")?.nodeValue, "dp")
        val minResizeWidth = parseDimenValue(providerEl.attributes?.getNamedItem("android:minResizeWidth")?.nodeValue, "dp")
        val minHeight = parseDimenValue(providerEl.attributes?.getNamedItem("android:minHeight")?.nodeValue, "dp")
        val minResizeHeight = parseDimenValue(providerEl.attributes?.getNamedItem("android:minResizeHeight")?.nodeValue, "dp")
        val targetCellWidth = providerEl.attributes?.getNamedItem("android:targetCellWidth")?.nodeValue?.toIntOrNull() ?: 0
        val targetCellHeight = providerEl.attributes?.getNamedItem("android:targetCellHeight")?.nodeValue?.toIntOrNull() ?: 0

        assertTrue("Expected minWidth >= 180dp, was ${minWidth}dp", minWidth >= 180f)
        assertTrue("Expected minResizeWidth >= 180dp, was ${minResizeWidth}dp", minResizeWidth >= 180f)
        assertTrue("Expected minHeight >= 140dp, was ${minHeight}dp", minHeight >= 140f)
        assertTrue("Expected minResizeHeight >= 140dp, was ${minResizeHeight}dp", minResizeHeight >= 140f)
        assertTrue("Expected targetCellWidth >= 3, was $targetCellWidth", targetCellWidth >= 3)
        assertTrue("Expected targetCellHeight >= 2, was $targetCellHeight", targetCellHeight >= 2)

        // 2. Layout: sibling open area + refresh container, free text scaling, 48dp target, TalkBack semantics
        val layoutDoc = factory.newDocumentBuilder().parse(File(resRoot, "layout/widget_updates.xml"))
        val linearLayouts = layoutDoc.getElementsByTagName("LinearLayout")
        var openAreaNode: org.w3c.dom.Element? = null
        for (i in 0 until linearLayouts.length) {
            val el = linearLayouts.item(i) as? org.w3c.dom.Element ?: continue
            if (el.getAttribute("android:id") == "@+id/widget_open_area") {
                openAreaNode = el
                break
            }
        }
        assertTrue("widget_open_area sibling container not found in widget_updates.xml", openAreaNode != null)
        val openArea = openAreaNode!!
        val paddingVertical = parseDimenValue(openArea.getAttribute("android:paddingVertical").ifEmpty { null }, "dp")
        assertTrue("Expected widget_open_area paddingVertical <= 10dp, was ${paddingVertical}dp", paddingVertical <= 10f)
        assertEquals("@drawable/widget_updates_bg", openArea.getAttribute("android:background"))
        assertEquals("true", openArea.getAttribute("android:clickable"))
        assertEquals("true", openArea.getAttribute("android:focusable"))

        val textViews = layoutDoc.getElementsByTagName("TextView")
        var foundPreviewBadge = false
        var foundStatusTitle = false
        var foundLastChecked = false
        var openAreaTextViewCount = 0
        for (i in 0 until textViews.length) {
            val el = textViews.item(i) as? org.w3c.dom.Element ?: continue
            val attrs = el.attributes ?: continue
            val id = attrs.getNamedItem("android:id")?.nodeValue
            val text = attrs.getNamedItem("android:text")?.nodeValue
            if (isDescendantOf(el, openArea)) {
                openAreaTextViewCount++
                assertEquals(
                    "All decorative TextView children inside widget_open_area must set importantForAccessibility=\"no\"",
                    "no",
                    attrs.getNamedItem("android:importantForAccessibility")?.nodeValue
                )
            }
            if (text == "@string/widget_updates_preview_badge") {
                foundPreviewBadge = true
                val sizeSp = parseDimenValue(attrs.getNamedItem("android:textSize")?.nodeValue, "sp")
                assertTrue("Preview badge textSize must be >= 12sp, was ${sizeSp}sp", sizeSp >= 12f)
                assertEquals("1", attrs.getNamedItem("android:maxLines")?.nodeValue)
                assertEquals("end", attrs.getNamedItem("android:ellipsize")?.nodeValue)
                assertEquals(
                    "@drawable/widget_updates_badge_bg",
                    attrs.getNamedItem("android:background")?.nodeValue
                )
            }
            if (id == "@+id/widget_status_title") {
                foundStatusTitle = true
                val marginTopDp = parseDimenValue(attrs.getNamedItem("android:layout_marginTop")?.nodeValue, "dp")
                assertTrue("Expected widget_status_title layout_marginTop <= 4dp, was ${marginTopDp}dp", marginTopDp <= 4f)
                assertEquals(
                    "widget_status_title must not duplicate accessibilityLiveRegion (kept solely on widget_open_area per 4c758abe)",
                    null,
                    attrs.getNamedItem("android:accessibilityLiveRegion")?.nodeValue
                )
                assertEquals(null, attrs.getNamedItem("android:autoSizeTextType"))
                assertEquals(null, attrs.getNamedItem("android:autoSizeMinTextSize"))
                assertEquals(null, attrs.getNamedItem("android:autoSizeMaxTextSize"))
                assertEquals(null, attrs.getNamedItem("android:autoSizeStepGranularity"))
                val maxLines = attrs.getNamedItem("android:maxLines")?.nodeValue?.toIntOrNull() ?: 0
                assertTrue("widget_status_title must allow >= 2 lines, was $maxLines", maxLines >= 2)
            }
            if (id == "@+id/widget_last_checked") {
                foundLastChecked = true
                val maxLines = attrs.getNamedItem("android:maxLines")?.nodeValue?.toIntOrNull() ?: 0
                assertEquals("widget_last_checked must clamp to 1 line per 4c758abe", 1, maxLines)
            }
        }
        assertEquals("Expected 4 TextView children inside widget_open_area", 4, openAreaTextViewCount)
        assertTrue("Preview badge TextView not found in widget_updates.xml", foundPreviewBadge)
        assertTrue("widget_status_title TextView not found in widget_updates.xml", foundStatusTitle)
        assertTrue("widget_last_checked TextView not found in widget_updates.xml", foundLastChecked)

        val frameLayouts = layoutDoc.getElementsByTagName("FrameLayout")
        assertTrue("Expected refresh FrameLayout container in widget_updates.xml", frameLayouts.length >= 1)
        val refreshContainer = frameLayouts.item(0)
        val refreshContainerAttrs = refreshContainer.attributes
        val touchWidthDp = parseDimenValue(refreshContainerAttrs?.getNamedItem("android:layout_width")?.nodeValue, "dp")
        val touchHeightDp = parseDimenValue(refreshContainerAttrs?.getNamedItem("android:layout_height")?.nodeValue, "dp")
        assertTrue("Refresh touch target width must be >= 48dp, was ${touchWidthDp}dp", touchWidthDp >= 48f)
        assertTrue("Refresh touch target height must be >= 48dp, was ${touchHeightDp}dp", touchHeightDp >= 48f)
        assertEquals(
            "Refresh FrameLayout must not duplicate android:background",
            null,
            refreshContainerAttrs?.getNamedItem("android:background")
        )
        assertFalse(
            "Refresh container must be a sibling of widget_open_area, not nested inside it",
            isDescendantOf(refreshContainer, openArea)
        )

        val imageButtons = layoutDoc.getElementsByTagName("ImageButton")
        var foundRefreshButton = false
        for (i in 0 until imageButtons.length) {
            val btnNode = imageButtons.item(i)
            val attrs = btnNode.attributes ?: continue
            if (attrs.getNamedItem("android:id")?.nodeValue == "@+id/widget_refresh_button") {
                foundRefreshButton = true
                assertEquals(
                    "@string/widget_updates_refresh_cd",
                    attrs.getNamedItem("android:contentDescription")?.nodeValue
                )
                assertEquals(
                    "@drawable/widget_updates_pill_bg",
                    attrs.getNamedItem("android:background")?.nodeValue
                )
                assertFalse(
                    "widget_refresh_button must not be nested inside widget_open_area",
                    isDescendantOf(btnNode, openArea)
                )
            }
        }
        assertTrue("widget_refresh_button not found in widget_updates.xml", foundRefreshButton)

        val progressBars = layoutDoc.getElementsByTagName("ProgressBar")
        var foundProgressBar = false
        for (i in 0 until progressBars.length) {
            val attrs = progressBars.item(i).attributes ?: continue
            if (attrs.getNamedItem("android:id")?.nodeValue == "@+id/widget_refresh_progress") {
                foundProgressBar = true
                assertEquals("no", attrs.getNamedItem("android:importantForAccessibility")?.nodeValue)
            }
        }
        assertTrue("widget_refresh_progress not found in widget_updates.xml", foundProgressBar)

        // 3. Drawables: focus ring selectors on interactive backgrounds + static badge background without ripple
        assertFocusRingSelector(File(resRoot, "drawable/widget_updates_bg.xml"))
        assertFocusRingSelector(File(resRoot, "drawable/widget_updates_pill_bg.xml"))

        val pillDoc = factory.newDocumentBuilder().parse(File(resRoot, "drawable/widget_updates_pill_bg.xml"))
        val pillItems = pillDoc.getElementsByTagName("item")
        var foundDefaultPillOutline = false
        for (i in 0 until pillItems.length) {
            val item = pillItems.item(i) as? org.w3c.dom.Element ?: continue
            if (item.getAttribute("android:state_focused").isEmpty() && item.parentNode?.nodeName == "selector") {
                val strokes = item.getElementsByTagName("stroke")
                if (strokes.length >= 1) {
                    val strokeAttrs = strokes.item(0).attributes
                    assertEquals("1dp", strokeAttrs?.getNamedItem("android:width")?.nodeValue)
                    assertEquals("@color/widget_outline", strokeAttrs?.getNamedItem("android:color")?.nodeValue)
                    foundDefaultPillOutline = true
                }
            }
        }
        assertTrue("widget_updates_pill_bg.xml default state must preserve 1dp @color/widget_outline stroke", foundDefaultPillOutline)

        val badgeFile = File(resRoot, "drawable/widget_updates_badge_bg.xml")
        assertTrue("Missing static drawable widget_updates_badge_bg.xml", badgeFile.isFile)
        val badgeDoc = factory.newDocumentBuilder().parse(badgeFile)
        assertEquals("Preview badge drawable must not use <ripple>", 0, badgeDoc.getElementsByTagName("ripple").length)
        val badgeStrokes = badgeDoc.getElementsByTagName("stroke")
        assertTrue("widget_updates_badge_bg.xml must define a 1dp outline stroke", badgeStrokes.length >= 1)
        assertEquals("1dp", badgeStrokes.item(0).attributes?.getNamedItem("android:width")?.nodeValue)
        assertEquals("@color/widget_outline", badgeStrokes.item(0).attributes?.getNamedItem("android:color")?.nodeValue)

        // 4. Provider: click handler and contentDescription bound to widget_open_area, not widget_root
        val providerSource = File(locateKotlinRoot(), "com/apkup/widget/UpdatesWidgetProvider.kt").readText()
        assertFalse(
            "UpdatesWidgetProvider must not bind setOnClickPendingIntent to widget_root",
            providerSource.contains("setOnClickPendingIntent(R.id.widget_root")
        )
        assertFalse(
            "UpdatesWidgetProvider must not bind setContentDescription to widget_root",
            providerSource.contains("setContentDescription(R.id.widget_root")
        )
        assertTrue(
            "UpdatesWidgetProvider must bind openPendingIntent to widget_open_area",
            providerSource.contains("setOnClickPendingIntent(R.id.widget_open_area, openPendingIntent)")
        )
        assertTrue(
            "UpdatesWidgetProvider must bind rootContentDescription to widget_open_area",
            providerSource.contains("setContentDescription(R.id.widget_open_area, rootContentDescription)")
        )
        assertTrue(
            "UpdatesWidgetProvider must bind refreshPendingIntent to widget_refresh_button",
            providerSource.contains("setOnClickPendingIntent(R.id.widget_refresh_button, refreshPendingIntent)")
        )
    }

    @Test
    fun accessibleTypographyEnforcesMinimumReadableSizes() {
        assertTrue(com.apkup.ui.theme.AccessibleTypography.bodySmall.fontSize.value >= 13f)
        assertTrue(com.apkup.ui.theme.AccessibleTypography.labelSmall.fontSize.value >= 13f)
        assertTrue(com.apkup.ui.theme.AccessibleTypography.labelMedium.fontSize.value >= 13f)
    }

    @Test
    fun `ApkUpSnackbarHost enforces dismiss action, polite live region, 48dp target, and unbounded wrapping`() {
        assertTrue(
            "TextSnack must default withDismissAction = true so snackbars expose a dismiss control",
            TextSnack(message = "Test").withDismissAction
        )

        val mainScreenSource = File(locateKotlinRoot(), "com/apkup/ui/screen/MainScreen.kt").readText()
        val hostStart = mainScreenSource.indexOf("fun ApkUpSnackbarHost(")
        assertTrue("ApkUpSnackbarHost not found in MainScreen.kt", hostStart >= 0)
        val nextComposable = mainScreenSource.indexOf("\n@Composable", startIndex = hostStart + 1)
        val hostBody = if (nextComposable > hostStart) {
            mainScreenSource.substring(hostStart, nextComposable)
        } else {
            mainScreenSource.substring(hostStart)
        }

        assertTrue(
            "ApkUpSnackbarHost must inspect snackbarData.visuals.withDismissAction",
            hostBody.contains("snackbarData.visuals.withDismissAction")
        )
        assertTrue(
            "ApkUpSnackbarHost must invoke snackbarData.dismiss() from the dismiss button",
            hostBody.contains("snackbarData.dismiss()")
        )
        assertTrue(
            "ApkUpSnackbarHost must use localized R.string.a11y_close_action contentDescription",
            hostBody.contains("R.string.a11y_close_action")
        )
        assertTrue(
            "ApkUpSnackbarHost dismiss control must enforce >= 48dp minimumInteractiveComponentSize()",
            hostBody.contains("minimumInteractiveComponentSize()")
        )
        assertTrue(
            "ApkUpSnackbarHost must declare LiveRegionMode.Polite for TalkBack announcements",
            hostBody.contains("LiveRegionMode.Polite")
        )
        assertFalse(
            "ApkUpSnackbarHost must not hard-cap message lines with maxLines = 3",
            hostBody.contains("maxLines = 3")
        )
        assertFalse(
            "ApkUpSnackbarHost must not truncate message text with TextOverflow.Ellipsis",
            hostBody.contains("TextOverflow.Ellipsis")
        )
    }

    @Test
    fun `UpdateHistoryBottomSheet replaces all Toast calls with local ApkUpSnackbarHost and TextSnack`() {
        val sheetSource = File(locateKotlinRoot(), "com/apkup/ui/component/UpdateHistoryBottomSheet.kt").readText()

        assertFalse(
            "UpdateHistoryBottomSheet.kt must not contain Toast.makeText calls",
            sheetSource.contains("Toast.makeText")
        )
        assertFalse(
            "UpdateHistoryBottomSheet.kt must not import android.widget.Toast",
            sheetSource.contains("import android.widget.Toast")
        )
        assertTrue(
            "UpdateHistoryBottomSheet.kt must host a local SnackbarHostState inside ModalBottomSheet",
            sheetSource.contains("SnackbarHostState()")
        )
        assertTrue(
            "UpdateHistoryBottomSheet.kt must render ApkUpSnackbarHost",
            sheetSource.contains("ApkUpSnackbarHost(")
        )
        assertTrue(
            "UpdateHistoryBottomSheet.kt must emit TextSnack messages",
            sheetSource.contains("TextSnack(")
        )
        assertTrue(
            "UpdateHistoryBottomSheet.kt must use SnackVisualType.SUCCESS and SnackVisualType.ERROR",
            sheetSource.contains("SnackVisualType.SUCCESS") && sheetSource.contains("SnackVisualType.ERROR")
        )
    }

    @Test
    fun `resolveReducedMotion honors ANIMATOR_DURATION_SCALE and accessibleUi override`() {
        assertTrue(
            "ANIMATOR_DURATION_SCALE == 0f must enable reduced motion",
            com.apkup.ui.theme.resolveReducedMotion(animatorDurationScale = 0f, accessibleUi = false)
        )
        assertFalse(
            "ANIMATOR_DURATION_SCALE == 1f without accessibleUi must allow motion",
            com.apkup.ui.theme.resolveReducedMotion(animatorDurationScale = 1f, accessibleUi = false)
        )
        assertFalse(
            "ANIMATOR_DURATION_SCALE == 0.5f without accessibleUi must allow motion",
            com.apkup.ui.theme.resolveReducedMotion(animatorDurationScale = 0.5f, accessibleUi = false)
        )
        assertTrue(
            "accessibleUi == true must force reduced motion even when ANIMATOR_DURATION_SCALE == 1f",
            com.apkup.ui.theme.resolveReducedMotion(animatorDurationScale = 1f, accessibleUi = true)
        )
        assertTrue(
            "accessibleUi == true with ANIMATOR_DURATION_SCALE == 0f must remain reduced motion",
            com.apkup.ui.theme.resolveReducedMotion(animatorDurationScale = 0f, accessibleUi = true)
        )
    }

    private fun locateKotlinMainRoot(): File =
        sequenceOf(File("src/main/kotlin"), File("app/src/main/kotlin"))
            .firstOrNull { it.isDirectory }
            ?: error("Could not locate Android Kotlin main source directory")

    @Test
    fun `All rememberInfiniteTransition call sites are guarded by isReducedMotion and Theme observes ANIMATOR_DURATION_SCALE reactively`() {
        val kotlinRoot = locateKotlinMainRoot()
        val unguardedSites = mutableListOf<String>()
        var totalCallSites = 0

        kotlinRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val lines = file.readLines()
                lines.forEachIndexed { index, line ->
                    val trimmed = line.trim()
                    if (
                        !trimmed.startsWith("import ") &&
                        !trimmed.startsWith("//") &&
                        !trimmed.startsWith("*") &&
                        trimmed.contains("rememberInfiniteTransition(")
                    ) {
                        totalCallSites++
                        val windowStart = max(0, index - 25)
                        val precedingContext = lines.subList(windowStart, index).joinToString("\n")
                        if (!precedingContext.contains("isReducedMotion")) {
                            val relativePath = file.relativeTo(kotlinRoot).path
                            unguardedSites.add("$relativePath:${index + 1}: $trimmed")
                        }
                    }
                }
            }

        assertTrue("Expected at least one rememberInfiniteTransition call site to audit", totalCallSites > 0)
        assertTrue(
            "Found rememberInfiniteTransition call site(s) without preceding isReducedMotion guard:\n${unguardedSites.joinToString("\n")}",
            unguardedSites.isEmpty()
        )

        val themeSource = File(kotlinRoot, "com/apkup/ui/theme/Theme.kt").readText()
        assertTrue(
            "Theme.kt must observe Settings.Global.ANIMATOR_DURATION_SCALE via ContentObserver",
            themeSource.contains("ContentObserver") && themeSource.contains("ANIMATOR_DURATION_SCALE")
        )
        assertTrue(
            "Theme.kt must register and unregister the ContentObserver inside DisposableEffect",
            themeSource.contains("DisposableEffect") &&
                themeSource.contains("registerContentObserver") &&
                themeSource.contains("unregisterContentObserver")
        )
        assertTrue(
            "Theme.kt must skip ContentObserver registration in preview edit mode",
            themeSource.contains("isInEditMode")
        )
    }

    private data class TextFieldCallSite(
        val relativePath: String,
        val lineNumber: Int,
        val functionName: String,
        val argumentBlock: String
    )

    private fun extractTextFieldCalls(
        kotlinRoot: File,
        file: File,
        targetNames: Set<String>
    ): List<TextFieldCallSite> {
        val text = file.readText()
        val results = mutableListOf<TextFieldCallSite>()
        val relativePath = file.relativeTo(kotlinRoot).path
        val callPattern = Regex("""\b(${targetNames.joinToString("|")})\s*\(""")

        for (match in callPattern.findAll(text)) {
            val startIndex = match.range.first
            val lineStart = text.lastIndexOf('\n', startIndex).let { if (it == -1) 0 else it + 1 }
            val linePrefix = text.substring(lineStart, startIndex).trimStart()
            if (
                linePrefix.startsWith("import ") ||
                linePrefix.startsWith("//") ||
                linePrefix.startsWith("*") ||
                linePrefix.startsWith("fun ")
            ) {
                continue
            }

            val openParenIndex = match.range.last
            var depth = 0
            var endIndex = openParenIndex
            var inString = false
            var escaped = false
            while (endIndex < text.length) {
                val ch = text[endIndex]
                if (inString) {
                    if (escaped) {
                        escaped = false
                    } else if (ch == '\\') {
                        escaped = true
                    } else if (ch == '"') {
                        inString = false
                    }
                } else {
                    when (ch) {
                        '"' -> inString = true
                        '(' -> depth++
                        ')' -> {
                            depth--
                            if (depth == 0) {
                                break
                            }
                        }
                    }
                }
                endIndex++
            }

            val lineNumber = text.substring(0, startIndex).count { it == '\n' } + 1
            val block = text.substring(openParenIndex, min(endIndex + 1, text.length))
            results.add(
                TextFieldCallSite(
                    relativePath = relativePath,
                    lineNumber = lineNumber,
                    functionName = match.groupValues[1],
                    argumentBlock = block
                )
            )
        }
        return results
    }

    @Test
    fun `Shared accessible text field components enforce semanticsError, live regions, persistent labels, and 56dp minimum height`() {
        val kotlinRoot = locateKotlinMainRoot()
        val modifierSource = File(kotlinRoot, "com/apkup/ui/component/Modifier.kt").readText()
        assertTrue(
            "Modifier.kt must define Modifier.semanticsError(errorMessage: String?)",
            modifierSource.contains("fun Modifier.semanticsError(") &&
                modifierSource.contains("semantics") &&
                modifierSource.contains("error(")
        )

        val accessibleFieldsFile = File(kotlinRoot, "com/apkup/ui/component/AccessibleTextFields.kt")
        assertTrue("AccessibleTextFields.kt must exist", accessibleFieldsFile.isFile)
        val fieldsSource = accessibleFieldsFile.readText()
        assertTrue(
            "AccessibleTextFields.kt must define ApkUpValidatedOutlinedTextField with semanticsError, Polite liveRegion, and heightIn(min = 56.dp)",
            fieldsSource.contains("fun ApkUpValidatedOutlinedTextField(") &&
                fieldsSource.contains(".semanticsError(") &&
                fieldsSource.contains("LiveRegionMode.Polite") &&
                fieldsSource.contains("heightIn(min = 56.dp)")
        )
        assertTrue(
            "AccessibleTextFields.kt must define ApkUpSearchField with mandatory label: String, Outlined & DockedPill variants, a11y_clear_search, 48.dp target, and ImeAction.Search",
            fieldsSource.contains("fun ApkUpSearchField(") &&
                fieldsSource.contains("label: String,") &&
                fieldsSource.contains("Outlined") &&
                fieldsSource.contains("DockedPill") &&
                fieldsSource.contains("R.string.a11y_clear_search") &&
                fieldsSource.contains("48.dp") &&
                fieldsSource.contains("ImeAction.Search")
        )
    }

    @Test
    fun `All validated input fields under ui package use ApkUpValidatedOutlinedTextField or semanticsError`() {
        val kotlinRoot = locateKotlinMainRoot()
        val uiRoot = File(kotlinRoot, "com/apkup/ui")
        val rawFieldNames = setOf("OutlinedTextField", "TextField", "OutlinedSecureTextField")
        val violations = mutableListOf<String>()
        var validatedWrapperCount = 0
        var rawValidatedWithSemanticsCount = 0

        uiRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.name != "AccessibleTextFields.kt" }
            .forEach { file ->
                validatedWrapperCount += extractTextFieldCalls(
                    kotlinRoot,
                    file,
                    setOf("ApkUpValidatedOutlinedTextField")
                ).size

                val rawCalls = extractTextFieldCalls(kotlinRoot, file, rawFieldNames)
                for (call in rawCalls) {
                    if (Regex("""\bisError\s*=""").containsMatchIn(call.argumentBlock)) {
                        if (call.argumentBlock.contains("semanticsError(")) {
                            rawValidatedWithSemanticsCount++
                        } else {
                            violations.add(
                                "${call.relativePath}:${call.lineNumber} (${call.functionName}) sets isError without semanticsError(...)"
                            )
                        }
                    }
                }
            }

        assertTrue(
            "Expected at least 7 ApkUpValidatedOutlinedTextField usages across UI, found $validatedWrapperCount",
            validatedWrapperCount >= 7
        )
        assertTrue(
            "Expected at least 1 raw validated field using semanticsError (OutlinedSecureTextField), found $rawValidatedWithSemanticsCount",
            rawValidatedWithSemanticsCount >= 1
        )
        assertTrue(
            "Found validated input field(s) missing semanticsError:\n${violations.joinToString("\n")}",
            violations.isEmpty()
        )
    }

    @Test
    fun `No text or search field under ui package sets placeholder without a persistent label`() {
        val kotlinRoot = locateKotlinMainRoot()
        val uiRoot = File(kotlinRoot, "com/apkup/ui")
        val rawFieldNames = setOf("OutlinedTextField", "TextField", "OutlinedSecureTextField")
        val violations = mutableListOf<String>()
        var searchFieldCallCount = 0

        uiRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                if (file.name != "AccessibleTextFields.kt") {
                    searchFieldCallCount += extractTextFieldCalls(
                        kotlinRoot,
                        file,
                        setOf("ApkUpSearchField")
                    ).size
                }

                val rawCalls = extractTextFieldCalls(kotlinRoot, file, rawFieldNames)
                for (call in rawCalls) {
                    val hasPlaceholder = Regex("""\bplaceholder\s*=""").containsMatchIn(call.argumentBlock)
                    val hasLabel = Regex("""\blabel\s*=""").containsMatchIn(call.argumentBlock)
                    if (hasPlaceholder && !hasLabel) {
                        violations.add(
                            "${call.relativePath}:${call.lineNumber} (${call.functionName}) sets placeholder without persistent label"
                        )
                    }
                }
            }

        assertTrue(
            "Expected at least 9 ApkUpSearchField usages across UI, found $searchFieldCallCount",
            searchFieldCallCount >= 9
        )
        assertTrue(
            "Found input/search field(s) with placeholder but no persistent label:\n${violations.joinToString("\n")}",
            violations.isEmpty()
        )
    }

    private val rawModalCallRegex = Regex(
        """(?<![A-Za-z0-9_])(?:(?:androidx\.compose\.material3\.)?(?:ModalBottomSheet|AlertDialog|BasicAlertDialog)|(?:androidx\.compose\.ui\.window\.)?Dialog)\s*\("""
    )

    private fun stripKotlinCommentsPreservingNewlines(source: String): String {
        val sb = StringBuilder(source.length)
        var i = 0
        val n = source.length
        while (i < n) {
            when {
                i + 2 < n && source[i] == '"' && source[i + 1] == '"' && source[i + 2] == '"' -> {
                    sb.append("\"\"\"")
                    i += 3
                    while (i < n) {
                        if (i + 2 < n && source[i] == '"' && source[i + 1] == '"' && source[i + 2] == '"') {
                            sb.append("\"\"\"")
                            i += 3
                            break
                        }
                        sb.append(source[i])
                        i++
                    }
                }
                source[i] == '"' -> {
                    sb.append('"')
                    i++
                    while (i < n) {
                        val c = source[i]
                        sb.append(c)
                        i++
                        if (c == '\\' && i < n) {
                            sb.append(source[i])
                            i++
                        } else if (c == '"') {
                            break
                        }
                    }
                }
                source[i] == '\'' -> {
                    sb.append('\'')
                    i++
                    while (i < n) {
                        val c = source[i]
                        sb.append(c)
                        i++
                        if (c == '\\' && i < n) {
                            sb.append(source[i])
                            i++
                        } else if (c == '\'') {
                            break
                        }
                    }
                }
                i + 1 < n && source[i] == '/' && source[i + 1] == '/' -> {
                    while (i < n && source[i] != '\n') {
                        i++
                    }
                }
                i + 1 < n && source[i] == '/' && source[i + 1] == '*' -> {
                    i += 2
                    while (i + 1 < n && !(source[i] == '*' && source[i + 1] == '/')) {
                        if (source[i] == '\n') sb.append('\n')
                        i++
                    }
                    i += 2
                }
                else -> {
                    sb.append(source[i])
                    i++
                }
            }
        }
        return sb.toString()
    }

    private fun findUnguardedModalInvocations(source: String, relativePath: String): List<String> {
        val cleaned = stripKotlinCommentsPreservingNewlines(source)
        val lines = source.lines()
        val findings = mutableListOf<String>()
        for (match in rawModalCallRegex.findAll(cleaned)) {
            val lineIndex = cleaned.substring(0, match.range.first).count { it == '\n' }
            val lineText = lines.getOrElse(lineIndex) { "" }.trim()
            if (lineText.startsWith("import ") || lineText.startsWith("fun ")) continue
            findings.add("$relativePath:${lineIndex + 1}: $lineText")
        }
        return findings
    }

    @Test
    fun `All UI modals use paneTitle wrappers and all NavHost destinations declare apkUpPaneTitle`() {
        val kotlinRoot = locateKotlinMainRoot()
        val uiRoot = File(kotlinRoot, "com/apkup/ui")
        assertTrue("Expected UI source directory at ${uiRoot.path}", uiRoot.isDirectory)

        val unguardedModals = mutableListOf<String>()
        var wrappedModalCount = 0
        val wrappedModalRegex = Regex("""(?<![A-Za-z0-9_])ApkUp(?:ModalBottomSheet|AlertDialog|BasicAlertDialog|Dialog)\s*\(""")

        uiRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val relativePath = file.relativeTo(kotlinRoot).path.replace(File.separatorChar, '/')
                if (relativePath == "com/apkup/ui/component/DesignComponents.kt") return@forEach

                val source = file.readText()
                unguardedModals.addAll(findUnguardedModalInvocations(source, relativePath))
                wrappedModalCount += wrappedModalRegex.findAll(stripKotlinCommentsPreservingNewlines(source)).count()
            }

        assertTrue(
            "Found raw ModalBottomSheet/AlertDialog/Dialog call(s) without ApkUp paneTitle wrapper:\n${unguardedModals.joinToString("\n")}",
            unguardedModals.isEmpty()
        )
        assertTrue(
            "Expected at least 50 wrapped modal call sites across com/apkup/ui, found $wrappedModalCount",
            wrappedModalCount >= 50
        )

        val modifierSource = File(kotlinRoot, "com/apkup/ui/component/Modifier.kt").readText()
        assertTrue(
            "Modifier.kt must define Modifier.apkUpPaneTitle",
            modifierSource.contains("fun Modifier.apkUpPaneTitle(") && modifierSource.contains("paneTitle =")
        )

        val designSource = File(kotlinRoot, "com/apkup/ui/component/DesignComponents.kt").readText()
        for (wrapperName in listOf("ApkUpModalBottomSheet", "ApkUpAlertDialog", "ApkUpBasicAlertDialog", "ApkUpDialog")) {
            assertTrue(
                "DesignComponents.kt must define $wrapperName",
                designSource.contains("fun $wrapperName(")
            )
        }
        assertTrue(
            "DesignComponents.kt wrappers must apply apkUpPaneTitle(paneTitle)",
            Regex("""apkUpPaneTitle\s*\(\s*paneTitle\s*\)""").findAll(designSource).count() >= 4
        )

        val mainScreenSource = File(kotlinRoot, "com/apkup/ui/screen/MainScreen.kt").readText()
        val navHostIndex = mainScreenSource.lastIndexOf("NavHost(")
        assertTrue("Could not locate NavHost in MainScreen.kt", navHostIndex >= 0)
        val navHostBlock = mainScreenSource.substring(navHostIndex)

        val expectedDestinations = listOf(
            "Screen.Apps.route" to "R.string.tab_apps",
            "Screen.Updates.route" to "R.string.tab_updates",
            "Screen.Settings.route" to "R.string.tab_settings"
        )
        for ((routeExpr, titleRes) in expectedDestinations) {
            val routeStart = navHostBlock.indexOf("composable($routeExpr)")
            assertTrue("Missing NavHost composable($routeExpr) in MainScreen.kt", routeStart >= 0)
            val nextRouteStart = navHostBlock.indexOf("composable(", routeStart + 1)
            val routeSlice = if (nextRouteStart > routeStart) {
                navHostBlock.substring(routeStart, nextRouteStart)
            } else {
                navHostBlock.substring(routeStart)
            }
            assertTrue(
                "NavHost destination $routeExpr must set apkUpPaneTitle(stringResource($titleRes))",
                routeSlice.contains(".apkUpPaneTitle(stringResource($titleRes))")
            )
        }
    }

    @Test
    fun `PaneTitle static guard rejects raw ModalBottomSheet, AlertDialog, and Dialog invocations`() {
        val rawSnippet = """
            @Composable
            fun UnsafeExamples() {
                ModalBottomSheet(onDismissRequest = {}) {}
                AlertDialog(onDismissRequest = {}, confirmButton = {})
                androidx.compose.material3.AlertDialog(onDismissRequest = {}, confirmButton = {})
                BasicAlertDialog(onDismissRequest = {}) {}
                androidx.compose.material3.BasicAlertDialog(onDismissRequest = {}) {}
                Dialog(onDismissRequest = {}) {}
                androidx.compose.ui.window.Dialog(onDismissRequest = {}) {}
            }
        """.trimIndent()

        val findings = findUnguardedModalInvocations(rawSnippet, "Example.kt")
        assertEquals("Expected all 7 raw modal invocations to be flagged: $findings", 7, findings.size)

        val safeSnippet = """
            @Composable
            fun SafeExamples() {
                // ModalBottomSheet(onDismissRequest = {}) {}
                /* AlertDialog(onDismissRequest = {}, confirmButton = {}) */
                ApkUpModalBottomSheet(onDismissRequest = {}, paneTitle = "Title") {}
                ApkUpAlertDialog(onDismissRequest = {}, paneTitle = "Title", confirmButton = {})
                ApkUpBasicAlertDialog(onDismissRequest = {}, paneTitle = "Title") {}
                ApkUpDialog(onDismissRequest = {}, paneTitle = "Title") {}
                android.app.TimePickerDialog(context, { _, _, _ -> }, 0, 0, true).show()
            }
        """.trimIndent()

        val safeFindings = findUnguardedModalInvocations(safeSnippet, "SafeExample.kt")
        assertTrue("Expected wrapped modals and comments not to be flagged, got: $safeFindings", safeFindings.isEmpty())
    }

    private val anyModalCallRegex = Regex(
        """(?<![A-Za-z0-9_])(?:(?:androidx\.compose\.material3\.)?(?:ApkUpModalBottomSheet|ModalBottomSheet|ApkUpAlertDialog|AlertDialog|ApkUpBasicAlertDialog|BasicAlertDialog)|(?:androidx\.compose\.ui\.window\.)?(?:ApkUpDialog|Dialog))\s*\("""
    )

    private val headingSatisfactionRegex = Regex(
        """(?<![A-Za-z0-9_])(?:ModalSheetHeader|DialogTitle|heading)\s*\("""
    )

    private fun extractBalancedDelimitedBlock(text: String, startIndex: Int, openChar: Char, closeChar: Char): Int {
        var i = startIndex
        var depth = 0
        var inString = false
        var inChar = false
        var escaped = false
        while (i < text.length) {
            val c = text[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '"') {
                    inString = false
                }
            } else if (inChar) {
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '\'') {
                    inChar = false
                }
            } else {
                when (c) {
                    '"' -> inString = true
                    '\'' -> inChar = true
                    openChar -> depth++
                    closeChar -> {
                        depth--
                        if (depth == 0) {
                            return i + 1
                        }
                    }
                }
            }
            i++
        }
        return text.length
    }

    private fun extractModalCallBlock(cleaned: String, match: MatchResult): String {
        val openParenIndex = match.range.last
        val afterParens = extractBalancedDelimitedBlock(cleaned, openParenIndex, '(', ')')
        var j = afterParens
        while (j < cleaned.length && cleaned[j].isWhitespace()) {
            j++
        }
        val endIndex = if (j < cleaned.length && cleaned[j] == '{') {
            extractBalancedDelimitedBlock(cleaned, j, '{', '}')
        } else {
            afterParens
        }
        return cleaned.substring(match.range.first, min(endIndex, cleaned.length))
    }

    private fun blockOrSameFileHelperHasHeading(
        block: String,
        cleanedFile: String,
        depth: Int = 0,
        visited: MutableSet<String> = mutableSetOf()
    ): Boolean {
        if (headingSatisfactionRegex.containsMatchIn(block)) {
            return true
        }
        if (depth >= 2) return false

        val invokedNames = Regex("""(?<![A-Za-z0-9_.])([A-Za-z_][A-Za-z0-9_]*)\s*\(""")
            .findAll(block)
            .map { it.groupValues[1] }
            .filter { it !in visited }
            .toSet()

        for (name in invokedNames) {
            val funMatch = Regex("""\bfun\s+${Regex.escape(name)}\s*\(""").find(cleanedFile)
            if (funMatch != null) {
                visited.add(name)
                val afterParams = extractBalancedDelimitedBlock(cleanedFile, funMatch.range.last, '(', ')')
                val braceIdx = cleanedFile.indexOf('{', startIndex = afterParams)
                if (braceIdx >= 0) {
                    val bodyEnd = extractBalancedDelimitedBlock(cleanedFile, braceIdx, '{', '}')
                    val helperBody = cleanedFile.substring(braceIdx, bodyEnd)
                    if (blockOrSameFileHelperHasHeading(helperBody, cleanedFile, depth + 1, visited)) {
                        return true
                    }
                }
            }

            val valLambdaMatch = Regex("""\bval\s+${Regex.escape(name)}\b[^=\n]*=\s*\{""").find(cleanedFile)
            if (valLambdaMatch != null) {
                visited.add(name)
                val braceIdx = valLambdaMatch.range.last
                val bodyEnd = extractBalancedDelimitedBlock(cleanedFile, braceIdx, '{', '}')
                val helperBody = cleanedFile.substring(braceIdx, bodyEnd)
                if (blockOrSameFileHelperHasHeading(helperBody, cleanedFile, depth + 1, visited)) {
                    return true
                }
            }
        }
        return false
    }

    private fun findModalsMissingHeadingSemantics(source: String, relativePath: String): Pair<Int, List<String>> {
        val cleaned = stripKotlinCommentsPreservingNewlines(source)
        val lines = source.lines()
        val violations = mutableListOf<String>()
        var count = 0

        for (match in anyModalCallRegex.findAll(cleaned)) {
            val lineIndex = cleaned.substring(0, match.range.first).count { it == '\n' }
            val lineText = lines.getOrElse(lineIndex) { "" }.trim()
            if (lineText.startsWith("import ") || lineText.startsWith("fun ")) continue

            count++
            val block = extractModalCallBlock(cleaned, match)
            if (!blockOrSameFileHelperHasHeading(block, cleaned)) {
                violations.add("$relativePath:${lineIndex + 1}: $lineText")
            }
        }
        return count to violations
    }

    @Test
    fun `All ModalBottomSheet and Dialog call sites expose heading semantics via ModalSheetHeader, DialogTitle, or heading()`() {
        val kotlinRoot = locateKotlinMainRoot()
        val uiRoot = File(kotlinRoot, "com/apkup/ui")
        assertTrue("Expected UI source directory at ${uiRoot.path}", uiRoot.isDirectory)

        val designSource = File(kotlinRoot, "com/apkup/ui/component/DesignComponents.kt").readText()
        assertTrue(
            "DesignComponents.kt must define ModalSheetHeader with heading() semantics",
            designSource.contains("fun ModalSheetHeader(") && designSource.contains("heading()")
        )
        assertTrue(
            "DesignComponents.kt must define DialogTitle with heading() semantics",
            designSource.contains("fun DialogTitle(")
        )

        var totalModals = 0
        val violations = mutableListOf<String>()

        uiRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val relativePath = file.relativeTo(kotlinRoot).path.replace(File.separatorChar, '/')
                if (relativePath == "com/apkup/ui/component/DesignComponents.kt") return@forEach

                val (count, fileViolations) = findModalsMissingHeadingSemantics(file.readText(), relativePath)
                totalModals += count
                violations.addAll(fileViolations)
            }

        assertTrue(
            "Expected at least 50 modal sheet/dialog call sites across com/apkup/ui, found $totalModals",
            totalModals >= 50
        )
        assertTrue(
            "Found modal sheet(s) or dialog(s) missing ModalSheetHeader, DialogTitle, or heading():\n${violations.joinToString("\n")}",
            violations.isEmpty()
        )
    }

    @Test
    fun `Modal heading static guard rejects sheets and dialogs missing ModalSheetHeader, DialogTitle, or heading()`() {
        val unsafeSnippet = """
            @Composable
            fun UnsafeModals() {
                ModalBottomSheet(onDismissRequest = {}) { Text("Sheet") }
                ApkUpModalBottomSheet(onDismissRequest = {}, paneTitle = "Sheet") { Text("Sheet") }
                AlertDialog(onDismissRequest = {}, title = { Text("Dialog") }, confirmButton = {})
                ApkUpAlertDialog(onDismissRequest = {}, paneTitle = "Dialog", title = { Text("Dialog") }, confirmButton = {})
                BasicAlertDialog(onDismissRequest = {}) { Text("Basic") }
                Dialog(onDismissRequest = {}) { Text("Custom") }
                ApkUpDialog(onDismissRequest = {}, paneTitle = "Custom") { Text("Custom") }
            }
        """.trimIndent()

        val (unsafeCount, unsafeFindings) = findModalsMissingHeadingSemantics(unsafeSnippet, "Unsafe.kt")
        assertEquals(7, unsafeCount)
        assertEquals(
            "Expected all 7 modals without heading semantics to be flagged: $unsafeFindings",
            7,
            unsafeFindings.size
        )

        val safeSnippet = """
            @Composable
            fun SafeModals() {
                ApkUpModalBottomSheet(onDismissRequest = {}, paneTitle = "Sheet 1") {
                    ModalSheetHeader(title = "Sheet 1")
                }
                ApkUpAlertDialog(
                    onDismissRequest = {},
                    paneTitle = "Dialog 1",
                    title = { DialogTitle(text = "Dialog 1") },
                    confirmButton = {}
                )
                ApkUpDialog(onDismissRequest = {}, paneTitle = "Dialog 2") {
                    Text("Custom", modifier = Modifier.semantics { heading() })
                }
                ApkUpModalBottomSheet(onDismissRequest = {}, paneTitle = "Delegated") {
                    DelegatedSheetContent()
                }
            }

            @Composable
            private fun DelegatedSheetContent() {
                ModalSheetHeader(title = "Delegated")
            }
        """.trimIndent()

        val (safeCount, safeFindings) = findModalsMissingHeadingSemantics(safeSnippet, "Safe.kt")
        assertEquals(4, safeCount)
        assertTrue("Expected compliant modals not to be flagged, got: $safeFindings", safeFindings.isEmpty())
    }

    @Test
    fun `OnboardingThemeChoiceGroup enforces selectableGroup, Role_RadioButton, selectable, and 48dp minimum height`() {
        val mainScreenSource = File(locateKotlinMainRoot(), "com/apkup/ui/screen/MainScreen.kt").readText()
        val groupStart = mainScreenSource.indexOf("fun <T> OnboardingThemeChoiceGroup(")
        assertTrue("OnboardingThemeChoiceGroup not found in MainScreen.kt", groupStart >= 0)
        val nextComposable = mainScreenSource.indexOf("\n@Composable", startIndex = groupStart + 1)
        val groupBody = if (nextComposable > groupStart) {
            mainScreenSource.substring(groupStart, nextComposable)
        } else {
            mainScreenSource.substring(groupStart)
        }

        assertTrue(
            "OnboardingThemeChoiceGroup must apply Modifier.selectableGroup()",
            groupBody.contains("selectableGroup()")
        )
        assertTrue(
            "OnboardingThemeChoiceGroup must apply Modifier.selectable(...) with Role.RadioButton",
            groupBody.contains(".selectable(") && groupBody.contains("Role.RadioButton")
        )
        assertTrue(
            "OnboardingThemeChoiceGroup must enforce at least 48.dp touch target height",
            groupBody.contains("heightIn(min = 48.dp)")
        )
        assertFalse(
            "OnboardingThemeChoiceGroup must not use Surface(onClick = ...) instead of Modifier.selectable",
            groupBody.contains("onClick =") && groupBody.contains("Surface(\n") && groupBody.indexOf("onClick =") < groupBody.indexOf(".selectable(")
        )
        assertFalse(
            "OnboardingThemeChoiceGroup must not truncate multilingual labels with maxLines = 1",
            groupBody.contains("maxLines = 1")
        )

        val invocations = Regex("""\bOnboardingThemeChoiceGroup\s*\(""").findAll(mainScreenSource).count()
        assertTrue(
            "Expected OnboardingSourceConsentDialog to use OnboardingThemeChoiceGroup for both theme groups, found $invocations",
            invocations >= 2
        )
    }

    @Test
    fun `ProgressAnnouncementThrottler throttles continuous progress streams to 0 25 50 75 100 milestones and phase changes`() {
        val throttler = ProgressAnnouncementThrottler()
        val emitted = mutableListOf<String>()

        for (pct in 0..100) {
            throttler.announceProgress(percent = pct, phase = "download") { milestone ->
                "Downloading $milestone%"
            }?.let(emitted::add)
        }

        assertEquals(
            listOf(
                "Downloading 0%",
                "Downloading 25%",
                "Downloading 50%",
                "Downloading 75%",
                "Downloading 100%"
            ),
            emitted
        )

        // Duplicate 100% or backwards jitter within the same phase must not re-fire
        assertEquals(null, throttler.announceProgress(100, "download") { "Downloading $it%" })
        assertEquals(null, throttler.announceProgress(98, "download") { "Downloading $it%" })

        // Discrete phase transition fires immediately and allows milestone progression again
        assertEquals(
            "Installing 0%",
            throttler.announceProgress(10, "install") { "Installing $it%" }
        )
        assertEquals(
            "Installing 50%",
            throttler.announceProgress(62, "install") { "Installing $it%" }
        )

        // Out-of-range percentages clamp cleanly
        throttler.reset()
        assertEquals(0, throttler.resolveMilestone(-15))
        assertEquals(100, throttler.resolveMilestone(145))

        // announceStatus deduplicates consecutive identical messages and ignores blanks
        assertEquals(null, throttler.announceStatus("   "))
        assertEquals("3 updates found", throttler.announceStatus("3 updates found"))
        assertEquals(null, throttler.announceStatus("3 updates found"))
        assertEquals("4 updates found", throttler.announceStatus("4 updates found"))
    }

    @Test
    fun `Status text formatting helpers produce concise speech output for scan tray and progress milestones`() {
        val statuses = listOf(
            ScanSourceStatus(name = "GitHub", isScanning = true, updateCount = 0, isError = false),
            ScanSourceStatus(name = "F-Droid", isScanning = false, updateCount = 2, isError = false),
            ScanSourceStatus(name = "APKMirror", isScanning = false, updateCount = 0, isError = true)
        )

        val summary = formatScanTrayAnnouncement(
            statuses = statuses,
            activeLabel = { "Checking $it" },
            completedLabel = { completed, total, updates -> "$completed of $total sources completed, $updates updates found" },
            failedLabel = { "Source error: $it" }
        )

        assertEquals(
            "Checking GitHub. Source error: APKMirror. 1 of 3 sources completed, 2 updates found",
            summary
        )
        assertEquals(
            null,
            formatScanTrayAnnouncement(
                statuses = emptyList(),
                activeLabel = { it },
                completedLabel = { _, _, _ -> "" },
                failedLabel = { it }
            )
        )

        assertEquals(
            "Checking updates, 50%, GitHub",
            formatProgressMilestoneText(50, "Checking updates", "GitHub")
        )
        assertEquals(
            "Downloading 75%",
            formatProgressMilestoneText(75, "Downloading 75%")
        )
    }

    @Test
    fun `All new live region and progress EN and DE string keys exist with matching format placeholders`() {
        val requiredEnDeKeys = mapOf(
            "a11y_progress_loading" to emptyList(),
            "a11y_progress_percent" to listOf("%1\$d"),
            "a11y_nav_checking_updates" to emptyList(),
            "a11y_scan_source_scanning" to emptyList(),
            "a11y_scan_source_completed" to emptyList(),
            "a11y_scan_source_updates_found" to listOf("%1\$d"),
            "a11y_scan_source_error" to emptyList(),
            "a11y_scan_source_updates_and_error" to listOf("%1\$d"),
            "a11y_scan_tray_active" to listOf("%1\$s"),
            "a11y_scan_tray_completed" to listOf("%1\$d", "%2\$d", "%3\$d"),
            "a11y_scan_tray_failed" to listOf("%1\$s"),
            "a11y_update_check_progress" to listOf("%1\$d"),
            "a11y_update_check_progress_source" to listOf("%1\$s", "%2\$d"),
            "a11y_download_progress_milestone" to listOf("%1\$s", "%2\$d"),
            "a11y_batch_progress_milestone" to listOf("%1\$d", "%2\$d", "%3\$d"),
            "a11y_self_update_download_milestone" to listOf("%1\$d"),
            "a11y_self_update_failed" to listOf("%1\$s", "%2\$s"),
            "a11y_apps_filter_results" to listOf("%1\$d", "%2\$s"),
            "a11y_link_repo_auto_detect_found" to listOf("%1\$d"),
            "a11y_shizuku_status_summary" to listOf("%1\$s", "%2\$s", "%3\$s"),
            "a11y_root_status_summary" to listOf("%1\$s", "%2\$s")
        )

        val resRoot = locateResRoot()
        val factory = DocumentBuilderFactory.newInstance()

        for (dirName in listOf("values", "values-de")) {
            val stringsFile = File(resRoot, "$dirName/strings.xml")
            assertTrue("Missing $dirName/strings.xml", stringsFile.isFile)
            val doc = factory.newDocumentBuilder().parse(stringsFile)
            val nodes = doc.getElementsByTagName("string")
            val valuesByName = mutableMapOf<String, String>()
            for (i in 0 until nodes.length) {
                val el = nodes.item(i)
                val key = el.attributes?.getNamedItem("name")?.nodeValue ?: continue
                valuesByName[key] = el.textContent.orEmpty().trim()
            }

            for ((key, placeholders) in requiredEnDeKeys) {
                val value = valuesByName[key]
                assertTrue("Missing key '$key' in $dirName/strings.xml", !value.isNullOrBlank())
                for (placeholder in placeholders) {
                    assertTrue(
                        "Key '$key' in $dirName/strings.xml must contain placeholder '$placeholder', got: '$value'",
                        value!!.contains(placeholder)
                    )
                }
            }
        }
    }

    @Test
    fun `NewlyUpdatedPulseDot uses theme warning tokens, accessible text badge, and localized semantics across all 34 locales`() {
        val appsScreenSource = File(locateKotlinMainRoot(), "com/apkup/ui/screen/AppsScreen.kt").readText()
        val fnStart = appsScreenSource.indexOf("fun NewlyUpdatedPulseDot(")
        assertTrue("NewlyUpdatedPulseDot not found in AppsScreen.kt", fnStart >= 0)
        val braceIdx = appsScreenSource.indexOf('{', startIndex = fnStart)
        assertTrue("Could not find body of NewlyUpdatedPulseDot", braceIdx >= 0)
        val fnEnd = extractBalancedDelimitedBlock(appsScreenSource, braceIdx, '{', '}')
        val fnBody = appsScreenSource.substring(fnStart, fnEnd)

        assertFalse(
            "NewlyUpdatedPulseDot must not hardcode Color(0xFFF59E0B)",
            fnBody.contains("0xFFF59E0B", ignoreCase = true)
        )
        assertTrue(
            "NewlyUpdatedPulseDot must bind R.string.apps_newly_updated_badge",
            fnBody.contains("R.string.apps_newly_updated_badge")
        )
        assertTrue(
            "NewlyUpdatedPulseDot must use ApkUpTheme.colors.warning for dot indicator",
            fnBody.contains("ApkUpTheme.colors.warning")
        )
        assertTrue(
            "NewlyUpdatedPulseDot must render an accessible badge with warningContainer/onWarningContainer when ApkUpTheme.isAccessibleUi is true",
            fnBody.contains("ApkUpTheme.isAccessibleUi") &&
                fnBody.contains("ApkUpTheme.colors.warningContainer") &&
                fnBody.contains("ApkUpTheme.colors.onWarningContainer")
        )
        val contentDescCount = Regex("""\bcontentDescription\s*=""").findAll(fnBody).count()
        assertTrue(
            "NewlyUpdatedPulseDot must declare contentDescription semantics on both reduced-motion and animated dot branches, found $contentDescCount",
            contentDescCount >= 2
        )

        val resRoot = locateResRoot()
        val localeDirs = resRoot.listFiles()
            ?.filter { it.isDirectory && (it.name == "values" || it.name.startsWith("values-")) && File(it, "strings.xml").isFile }
            ?.sortedBy { it.name }
            .orEmpty()
        assertEquals("Expected 34 Android locale string directories", 34, localeDirs.size)

        val factory = DocumentBuilderFactory.newInstance()
        for (dir in localeDirs) {
            val doc = factory.newDocumentBuilder().parse(File(dir, "strings.xml"))
            val nodes = doc.getElementsByTagName("string")
            var badgeText: String? = null
            for (i in 0 until nodes.length) {
                val el = nodes.item(i)
                if (el.attributes?.getNamedItem("name")?.nodeValue == "apps_newly_updated_badge") {
                    badgeText = el.textContent.orEmpty().trim()
                    break
                }
            }
            assertTrue(
                "Missing or blank apps_newly_updated_badge in ${dir.name}/strings.xml",
                !badgeText.isNullOrBlank()
            )
        }
    }

    @Test
    fun `Custom progress indicators and MultiSourceScanTray expose progressBarRangeInfo, stateDescription, and liveRegion`() {
        val designComponents = File(locateKotlinRoot(), "com/apkup/ui/component/DesignComponents.kt").readText()
        assertTrue(
            "ApkUpWavyLinearProgressIndicator must set progressBarRangeInfo",
            designComponents.contains("progressBarRangeInfo = if (progress != null)")
        )
        assertTrue(
            "ApkUpExpressiveLoadingIndicator must set ProgressBarRangeInfo.Indeterminate",
            designComponents.contains("progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate")
        )

        val scanTray = File(locateKotlinRoot(), "com/apkup/ui/component/MultiSourceScanTray.kt").readText()
        assertTrue(
            "MultiSourceScanTray must set stateDescription for source states",
            scanTray.contains("stateDescription = itemStateDesc")
        )
        assertTrue(
            "MultiSourceScanTray must emit StatusAnnouncementRegion for summarized scan updates",
            scanTray.contains("StatusAnnouncementRegion(")
        )
    }

    @Test
    fun `Targeted control semantics fixes preserve localized action strings and Compose accessibility contracts`() {
        val resDir = locateResRoot()
        val enXml = File(resDir, "values/strings.xml").readText()
        val deXml = File(resDir, "values-de/strings.xml").readText()

        for (key in listOf("settings_agent_automation_permission_copy_action", "apps_fingerprint_copy_action")) {
            assertTrue("Missing $key in values/strings.xml", enXml.contains("""name="$key""""))
            assertTrue("Missing $key in values-de/strings.xml", deXml.contains("""name="$key""""))
        }
        assertTrue(
            "settings_agent_automation_permission_label must remain intact in values/strings.xml",
            enXml.contains("""name="settings_agent_automation_permission_label">Automation runtime permission (dangerous)</string>""")
        )
        assertTrue(
            "settings_agent_automation_permission_label must remain intact in values-de/strings.xml",
            deXml.contains("""name="settings_agent_automation_permission_label">Automatisierungs-Laufzeitberechtigung (dangerous)</string>""")
        )

        val kotlinRoot = locateKotlinMainRoot()

        // 1. Update window switch contentDescription in SettingsScreen.kt
        val settingsSource = File(kotlinRoot, "com/apkup/ui/screen/SettingsScreen.kt").readText()
        val updateWindowStart = settingsSource.indexOf("val updateWindowTitle = stringResource(R.string.settings_update_window_title)")
        assertTrue("Expected updateWindowTitle binding in SettingsScreen.kt", updateWindowStart >= 0)
        val updateWindowBlock = settingsSource.substring(updateWindowStart, (updateWindowStart + 1800).coerceAtMost(settingsSource.length))
        assertTrue(
            "Update window Switch must set contentDescription = updateWindowTitle",
            updateWindowBlock.contains("contentDescription = updateWindowTitle")
        )
        assertTrue(
            "Update window left config row must keep clickable(role = Role.Button, onClick = onOpenWindowConfig)",
            updateWindowBlock.contains(".clickable(role = Role.Button, onClick = onOpenWindowConfig)")
        )

        // 2. Agent automation permission copy surface in SettingsScreen.kt
        val agentStart = settingsSource.indexOf("val copyPermissionActionLabel = stringResource(R.string.settings_agent_automation_permission_copy_action)")
        assertTrue("Expected settings_agent_automation_permission_copy_action in SettingsAgentAutomationContent", agentStart >= 0)
        val agentBlock = settingsSource.substring(agentStart, (agentStart + 1000).coerceAtMost(settingsSource.length))
        assertTrue("Permission copy surface must expose role = Role.Button", agentBlock.contains("role = Role.Button"))
        assertTrue("Permission copy surface must pass copyPermissionActionLabel to onClick", agentBlock.contains("onClick(label = copyPermissionActionLabel, action = null)"))
        assertTrue("Permission copy surface must set stateDescription = copiedPermissionStateDesc", agentBlock.contains("stateDescription = copiedPermissionStateDesc"))
        assertTrue("Permission copy surface must set liveRegion = LiveRegionMode.Polite", agentBlock.contains("liveRegion = LiveRegionMode.Polite"))

        // 3. Pin source Surface in UpdatesScreen.kt
        val updatesSource = File(kotlinRoot, "com/apkup/ui/screen/UpdatesScreen.kt").readText()
        val pinStart = updatesSource.indexOf("val pinDesc = if (isPinnedToActive)")
        assertTrue("Expected pinDesc block in UpdatesScreen.kt", pinStart >= 0)
        val pinBlock = updatesSource.substring(pinStart, (pinStart + 1400).coerceAtMost(updatesSource.length))
        assertTrue("Pin source Surface must use Modifier.toggleable with Role.Switch", pinBlock.contains(".toggleable(") && pinBlock.contains("role = Role.Switch"))
        assertTrue("Pin source Surface must keep contentDescription = pinDesc", pinBlock.contains("contentDescription = pinDesc"))
        assertFalse("Pin source Surface must not set selected = isPinnedToActive", pinBlock.contains("selected = isPinnedToActive"))

        // 4. CopyableFingerprintPill in AppsScreen.kt
        val appsSource = File(kotlinRoot, "com/apkup/ui/screen/AppsScreen.kt").readText()
        val fpStart = appsSource.indexOf("internal fun CopyableFingerprintPill(")
        assertTrue("Expected CopyableFingerprintPill in AppsScreen.kt", fpStart >= 0)
        val fpEnd = appsSource.indexOf("\n@VisibleForTesting", startIndex = fpStart + 1).takeIf { it > fpStart } ?: (fpStart + 2500).coerceAtMost(appsSource.length)
        val fpBlock = appsSource.substring(fpStart, fpEnd)
        assertTrue("CopyableFingerprintPill must use R.string.apps_fingerprint_copy_action", fpBlock.contains("R.string.apps_fingerprint_copy_action"))
        assertTrue("CopyableFingerprintPill must expose role = Role.Button", fpBlock.contains("role = Role.Button"))
        assertTrue("CopyableFingerprintPill must set onClick action label", fpBlock.contains("onClick(label = copyActionLabel, action = null)"))
        assertTrue("CopyableFingerprintPill must enforce minimumInteractiveComponentSize()", fpBlock.contains("minimumInteractiveComponentSize()"))
        assertTrue("CopyableFingerprintPill must set stateDescription = copiedStateDesc", fpBlock.contains("stateDescription = copiedStateDesc"))
        assertTrue("CopyableFingerprintPill must set liveRegion = LiveRegionMode.Polite", fpBlock.contains("liveRegion = LiveRegionMode.Polite"))
    }

    @Test
    fun `SettingsSection header and About app icon render visible focus indicators and Role_Button`() {
        val kotlinRoot = locateKotlinMainRoot()
        val designSource = File(kotlinRoot, "com/apkup/ui/component/DesignComponents.kt").readText()
        val sectionStart = designSource.indexOf("if (isCollapsible) {")
        assertTrue("Expected collapsible branch in SettingsSection", sectionStart >= 0)
        val sectionBlock = designSource.substring(sectionStart, (sectionStart + 1400).coerceAtMost(designSource.length))
        assertTrue("SettingsSection header must observe collectIsFocusedAsState()", sectionBlock.contains("collectIsFocusedAsState()"))
        assertTrue("SettingsSection header must draw 2.5.dp focus border", sectionBlock.contains("2.5.dp") && sectionBlock.contains("MaterialTheme.colorScheme.primary"))
        assertTrue("SettingsSection header must announce collapsed warning badge state", sectionBlock.contains("R.string.a11y_state_collapsed_with_warning"))

        val settingsSource = File(kotlinRoot, "com/apkup/ui/screen/SettingsScreen.kt").readText()
        val iconStart = settingsSource.indexOf("val iconInteractionSource = remember { MutableInteractionSource() }")
        assertTrue("Expected About app icon interactionSource in SettingsScreen.kt", iconStart >= 0)
        val iconBlock = settingsSource.substring(iconStart, (iconStart + 900).coerceAtMost(settingsSource.length))
        assertTrue("About app icon must observe collectIsFocusedAsState()", iconBlock.contains("collectIsFocusedAsState()"))
        assertTrue("About app icon must draw 2.5.dp focus border", iconBlock.contains("2.5.dp") && iconBlock.contains("MaterialTheme.colorScheme.primary"))
        assertTrue("About app icon must declare role = Role.Button", iconBlock.contains("role = Role.Button"))
    }

    @Test
    fun `Track 3 accessibility guardrails hold across heading, action surface, contrast, touch target, focus order, and 200 percent scaling`() {
        val kotlinRoot = locateKotlinMainRoot()
        val uiRoot = File(kotlinRoot, "com/apkup/ui")

        // #37 Heading & selectableGroup semantics
        val mainSource = File(kotlinRoot, "com/apkup/ui/screen/MainScreen.kt").readText()
        val dockStart = mainSource.indexOf("fun FloatingCapsuleDock(")
        assertTrue("FloatingCapsuleDock must use selectableGroup()", mainSource.substring(dockStart, dockStart + 1200).contains(".selectableGroup()"))

        val sourcePrioritySource = File(kotlinRoot, "com/apkup/ui/component/SourcePriorityComponents.kt").readText()
        assertTrue("PinAppSourceBottomSheet must group PinSourceOptionRow with selectableGroup()", sourcePrioritySource.contains(".selectableGroup()"))

        val appsSource = File(kotlinRoot, "com/apkup/ui/screen/AppsScreen.kt").readText()
        val stickyStart = appsSource.indexOf("stickyHeader(key = \"header_\$initial\")")
        assertTrue("AppsScreen stickyHeader must mergeDescendants = true with heading()", appsSource.substring(stickyStart, stickyStart + 600).contains("semantics(mergeDescendants = true)"))

        // #39 ApkUpActionSurface + clickableButton
        val designSource = File(kotlinRoot, "com/apkup/ui/component/DesignComponents.kt").readText()
        assertTrue("DesignComponents.kt must define ApkUpActionSurface with Role.Button", designSource.contains("fun ApkUpActionSurface(") && designSource.contains("role = Role.Button"))
        val modifierSource = File(kotlinRoot, "com/apkup/ui/component/Modifier.kt").readText()
        assertTrue("Modifier.kt must define clickableButton", modifierSource.contains("fun Modifier.clickableButton("))
        val actionSurfaceCount = uiRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.name != "DesignComponents.kt" }
            .sumOf { Regex("""(?<![A-Za-z0-9_])ApkUpActionSurface\s*\(""").findAll(it.readText()).count() }
        assertTrue("Expected at least 20 ApkUpActionSurface usages across com/apkup/ui, found $actionSurfaceCount", actionSurfaceCount >= 20)

        // #40 AccessibilitySemantics helpers
        val a11ySemFile = File(kotlinRoot, "com/apkup/ui/component/AccessibilitySemantics.kt")
        assertTrue("AccessibilitySemantics.kt must exist", a11ySemFile.isFile)
        val a11ySemSource = a11ySemFile.readText()
        assertTrue("AccessibilitySemantics.kt must expose expandableTriggerSemantics", a11ySemSource.contains("fun Modifier.expandableTriggerSemantics("))
        assertTrue("AccessibilitySemantics.kt must expose triStateFilterGroup", a11ySemSource.contains("fun Modifier.triStateFilterGroup("))
        assertTrue("AccessibilitySemantics.kt must expose consumeTapsWithoutSemantics", a11ySemSource.contains("fun Modifier.consumeTapsWithoutSemantics("))
        assertTrue("AppsScreen must use triStateFilterGroup on expandable source filter groups", appsSource.contains(".triStateFilterGroup("))

        // #41 No hardcoded Color(0x...) in main interactive UI screens/trays
        for (relPath in listOf(
            "com/apkup/ui/screen/SettingsScreen.kt",
            "com/apkup/ui/screen/UpdatesScreen.kt",
            "com/apkup/ui/screen/AppsScreen.kt",
            "com/apkup/ui/component/SourcePriorityComponents.kt",
            "com/apkup/ui/component/MultiSourceScanTray.kt"
        )) {
            val content = stripKotlinCommentsPreservingNewlines(File(kotlinRoot, relPath).readText())
            assertFalse("$relPath must not contain hardcoded Color(0x...) literals", content.contains("Color(0x"))
        }

        // #42 Touch targets >= 48dp
        val updatesSource = File(kotlinRoot, "com/apkup/ui/screen/UpdatesScreen.kt").readText()
        assertFalse("UpdatesScreen FilterChip must not clamp height to 32.dp", updatesSource.contains("Modifier.height(32.dp)"))
        val installPermSource = File(kotlinRoot, "com/apkup/ui/component/InstallPermissionDialog.kt").readText()
        assertFalse("InstallPermissionDialog must not clamp button height to 44.dp", installPermSource.contains(".height(44.dp)") || installPermSource.contains("min = 44.dp"))

        // #43 CollapsibleScrollHeader focus/a11y exclusion + MainScreen traversal groups
        val headerSource = File(kotlinRoot, "com/apkup/ui/component/CollapsibleScrollHeader.kt").readText()
        assertTrue("CollapsibleScrollHeader must exclude fully collapsed header from focus", headerSource.contains("canFocus = false") && headerSource.contains("cancelFocusChange()"))
        assertTrue("CollapsibleScrollHeader must hide fully collapsed header from accessibility", headerSource.contains("hideFromAccessibility()"))
        assertTrue("MainScreen must declare isTraversalGroup and traversalIndex", mainSource.contains("isTraversalGroup = true") && mainSource.contains("traversalIndex ="))

        // #44 200% font scale: isLargeFontScale, scrollable ApkUpAlertDialog, no AutoResizeText in Changelog/Settings/Apps
        val themeSource = File(kotlinRoot, "com/apkup/ui/theme/Theme.kt").readText()
        assertTrue("Theme.kt must expose ApkUpTheme.isLargeFontScale", themeSource.contains("val isLargeFontScale: Boolean"))
        assertTrue("ApkUpAlertDialog must default scrollableText = true", designSource.contains("scrollableText: Boolean = true"))
        for (relPath in listOf(
            "com/apkup/ui/component/ChangelogBottomSheet.kt",
            "com/apkup/ui/component/Settings.kt",
            "com/apkup/ui/screen/AppsScreen.kt"
        )) {
            val content = stripKotlinCommentsPreservingNewlines(File(kotlinRoot, relPath).readText())
            assertFalse("$relPath must not shrink text with AutoResizeText(", content.contains("AutoResizeText("))
        }
    }

    @Test
    fun `Wave 2 accessibility guardrails hold for modal close actions, adaptive single-choice selectors, and live search announcements`() {
        val kotlinRoot = locateKotlinMainRoot()
        val resDir = locateResRoot()

        // 4a1024c7: ApkUpModalBottomSheet accessible dragHandle default + persistent close actions
        val designSource = File(kotlinRoot, "com/apkup/ui/component/DesignComponents.kt").readText()
        assertTrue(
            "ApkUpModalBottomSheet must default dragHandle based on ApkUpTheme.isAccessibleUi",
            designSource.contains("dragHandle: @Composable (() -> Unit)? = if (ApkUpTheme.isAccessibleUi) null else")
        )
        val settingsSource = File(kotlinRoot, "com/apkup/ui/screen/SettingsScreen.kt").readText()
        val installFailureSource = File(kotlinRoot, "com/apkup/ui/component/InstallFailureDetailsSheet.kt").readText()
        val supportSource = File(kotlinRoot, "com/apkup/ui/component/SupportCommunitySheet.kt").readText()
        val sourcePrioritySource = File(kotlinRoot, "com/apkup/ui/component/SourcePriorityComponents.kt").readText()

        assertFalse("SettingsScreen.kt must not contain unguarded dragHandle = { blocks", Regex("""(?m)^\s*dragHandle\s*=\s*\{""").containsMatchIn(settingsSource))
        assertFalse("InstallFailureDetailsSheet.kt must not hardcode dragHandle", installFailureSource.contains("dragHandle ="))
        assertTrue("InstallFailureDetailsSheet must expose non-destructive Close button", installFailureSource.contains("R.string.a11y_close_action"))
        assertTrue("SupportCommunitySheet must expose Close button", supportSource.contains("R.string.a11y_close_action"))
        assertTrue(
            "SourcePriorityComponents must expose Close button on all 5 sheets",
            Regex("""R\.string\.a11y_close_action""").findAll(sourcePrioritySource).count() >= 5
        )
        assertTrue(
            "SettingsScreen AppLanguage & PlayStore sheets must expose Close button",
            Regex("""R\.string\.a11y_close_action""").findAll(settingsSource).count() >= 3
        )

        // 9f268909: ApkUpAdaptiveSingleChoiceSelector + scrollable PreRelease/UpdateWindow + 2-line nav labels
        assertTrue("DesignComponents must define ApkUpAdaptiveSingleChoiceSelector", designSource.contains("fun ApkUpAdaptiveSingleChoiceSelector("))
        val updatesSource = File(kotlinRoot, "com/apkup/ui/screen/UpdatesScreen.kt").readText()
        val starredSource = File(kotlinRoot, "com/apkup/ui/component/StarredReposImportSheet.kt").readText()
        assertTrue("SettingsScreen must use ApkUpAdaptiveSingleChoiceSelector", Regex("""ApkUpAdaptiveSingleChoiceSelector\s*\(""").findAll(settingsSource).count() >= 7)
        assertTrue("SourcePriorityComponents must use ApkUpAdaptiveSingleChoiceSelector", sourcePrioritySource.contains("ApkUpAdaptiveSingleChoiceSelector("))
        assertTrue("UpdatesScreen must use ApkUpAdaptiveSingleChoiceSelector", updatesSource.contains("ApkUpAdaptiveSingleChoiceSelector("))
        assertTrue("StarredReposImportSheet must use ApkUpAdaptiveSingleChoiceSelector", starredSource.contains("ApkUpAdaptiveSingleChoiceSelector("))

        val preReleaseStart = sourcePrioritySource.indexOf("fun PreReleaseBottomSheet(")
        val updateWindowStart = sourcePrioritySource.indexOf("fun UpdateWindowBottomSheet(")
        assertTrue("PreReleaseBottomSheet must be vertically scrollable", sourcePrioritySource.substring(preReleaseStart, updateWindowStart).contains("verticalScroll(rememberScrollState())"))
        val rollbackStart = sourcePrioritySource.indexOf("fun RollbackSettingsBottomSheet(")
        assertTrue("UpdateWindowBottomSheet must be vertically scrollable", sourcePrioritySource.substring(updateWindowStart, rollbackStart).contains("verticalScroll(rememberScrollState())"))

        val mainSource = File(kotlinRoot, "com/apkup/ui/screen/MainScreen.kt").readText()
        val accessibleBarStart = mainSource.indexOf("fun AccessibleDockedBottomBar(")
        val capsuleStart = mainSource.indexOf("fun FloatingCapsuleDock(")
        assertTrue("AccessibleDockedBottomBar labels must allow maxLines = 2", mainSource.substring(accessibleBarStart, capsuleStart).contains("maxLines = 2"))
        val railStart = mainSource.indexOf("fun ApkUpNavigationRail(")
        val badgeBoxStart = mainSource.indexOf("private fun NavigationBadgeBox(")
        assertTrue("ApkUpNavigationRail labels must allow maxLines = 2", mainSource.substring(railStart, badgeBoxStart).contains("maxLines = 2"))

        // 7c64590e: DebouncedStatusAnnouncementRegion + ApkUpSearchField resultsAnnouncement + OSS progress semantics + EN/DE strings
        val liveRegionSource = File(kotlinRoot, "com/apkup/ui/component/AccessibilityLiveRegion.kt").readText()
        assertTrue("AccessibilityLiveRegion must define DebouncedStatusAnnouncementRegion", liveRegionSource.contains("fun DebouncedStatusAnnouncementRegion("))
        val textFieldsSource = File(kotlinRoot, "com/apkup/ui/component/AccessibleTextFields.kt").readText()
        assertTrue("ApkUpSearchField must accept resultsAnnouncement and wrap conditionally", textFieldsSource.contains("resultsAnnouncement: String? = null") && textFieldsSource.contains("if (resultsAnnouncement != null)"))

        val ossSource = File(kotlinRoot, "com/apkup/ui/component/OpenSourceLicensesBottomSheet.kt").readText()
        val historySource = File(kotlinRoot, "com/apkup/ui/component/UpdateHistoryBottomSheet.kt").readText()
        val deepLinkSource = File(kotlinRoot, "com/apkup/ui/component/DeepLinkConfirmationSheets.kt").readText()
        assertTrue("OpenSourceLicensesBottomSheet must announce search & loading states", ossSource.contains("resultsAnnouncement =") && ossSource.contains("ProgressBarRangeInfo.Indeterminate") && ossSource.contains("R.string.about_oss_search_empty"))
        assertTrue("UpdateHistoryBottomSheet must announce search results", historySource.contains("resultsAnnouncement ="))
        assertTrue("StarredReposImportSheet must announce both search fields", Regex("""resultsAnnouncement\s*=""").findAll(starredSource).count() >= 2)
        assertTrue("DeepLinkConfirmationSheets must announce search results", deepLinkSource.contains("resultsAnnouncement ="))
        assertTrue("SettingsScreen must announce all 3 sheet search fields", Regex("""resultsAnnouncement\s*=""").findAll(settingsSource).count() >= 3)

        val enXml = File(resDir, "values/strings.xml").readText()
        val deXml = File(resDir, "values-de/strings.xml").readText()
        for (key in listOf(
            "a11y_search_results_count",
            "a11y_search_no_results",
            "a11y_oss_loading_libraries",
            "a11y_oss_libraries_loaded",
            "a11y_oss_loading_gpl",
            "a11y_oss_gpl_loaded",
            "about_oss_search_empty",
            "settings_language_search_empty",
            "settings_play_region_search_empty",
            "settings_notifications_confirm_channel_blocked",
            "warning_notifications_channel_title",
            "warning_notifications_channel_subtitle",
            "notification_channel_blocked_title",
            "notification_channel_blocked_automation_desc"
        )) {
            assertTrue("Missing $key in values/strings.xml", enXml.contains("""name="$key""""))
            assertTrue("Missing $key in values-de/strings.xml", deXml.contains("""name="$key""""))
        }
    }
}
