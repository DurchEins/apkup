package com.apkup.ui

import androidx.compose.ui.text.style.Hyphens
import com.apkup.ui.component.SEGMENTED_BUTTON_MIN_FONT_SIZE
import com.apkup.ui.component.SEGMENTED_GRID_FONT_SCALE_THRESHOLD
import com.apkup.ui.component.SEGMENTED_GRID_WIDTH_THRESHOLD_DP
import com.apkup.ui.component.nextAutoResizeFontSizeSp
import com.apkup.ui.component.shouldUseSegmentedGridLayout
import com.apkup.ui.theme.AccessibleTypography
import com.apkup.ui.theme.AppTypography
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for GitHub Issue #215:
 * - Responsive 2x2 grid layout in SegmentedButtonSetting
 * - Adaptive AutoResizeText scaling in AppsTopBar
 * - Language-aware Hyphens.Auto in AppTypography and AccessibleTypography
 */
class ResponsiveTypographyAndLayoutTest {

    private fun locateKotlinRoot(): File {
        val candidates = listOf(
            File("src/main/kotlin"),
            File("app/src/main/kotlin")
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate app/src/main/kotlin from ${File(".").absolutePath}")
    }

    @Test
    fun `shouldUseSegmentedGridLayout switches to 2x2 grid for 4+ options, narrow widths, or large font scales`() {
        // 4 or more options (e.g. System / Dark / Light / Accessibility) always use the 2x2 grid
        assertTrue(shouldUseSegmentedGridLayout(optionCount = 4, screenWidthDp = 411, fontScale = 1.0f))
        assertTrue(shouldUseSegmentedGridLayout(optionCount = 4, screenWidthDp = 600, fontScale = 1.0f))
        assertTrue(shouldUseSegmentedGridLayout(optionCount = 5, screenWidthDp = 840, fontScale = 1.0f))

        // 3 options (e.g. Solar A11y submode) keep a single row on >= 420dp with normal font scale
        assertFalse(
            shouldUseSegmentedGridLayout(
                optionCount = 3,
                screenWidthDp = SEGMENTED_GRID_WIDTH_THRESHOLD_DP,
                fontScale = 1.0f
            )
        )
        assertFalse(
            shouldUseSegmentedGridLayout(
                optionCount = 3,
                screenWidthDp = 450,
                fontScale = 1.14f
            )
        )

        // 3 options switch to 2-row grid when screenWidthDp < 420 or fontScale >= 1.15f
        assertTrue(
            shouldUseSegmentedGridLayout(
                optionCount = 3,
                screenWidthDp = SEGMENTED_GRID_WIDTH_THRESHOLD_DP - 1,
                fontScale = 1.0f
            )
        )
        assertTrue(
            shouldUseSegmentedGridLayout(
                optionCount = 3,
                screenWidthDp = 480,
                fontScale = SEGMENTED_GRID_FONT_SCALE_THRESHOLD
            )
        )
        assertTrue(
            shouldUseSegmentedGridLayout(
                optionCount = 3,
                screenWidthDp = 360,
                fontScale = 1.5f
            )
        )

        // 2 or fewer options already occupy at most 2 columns on a single row
        assertFalse(shouldUseSegmentedGridLayout(optionCount = 2, screenWidthDp = 360, fontScale = 1.5f))
        assertFalse(shouldUseSegmentedGridLayout(optionCount = 1, screenWidthDp = 360, fontScale = 1.5f))
    }

    @Test
    fun `nextAutoResizeFontSizeSp steps down smoothly and clamps at minFontSize`() {
        // AppsTopBar scales from headlineMedium (28.sp) down to 18.sp
        var sizeSp = 28f
        val minAppsTitleSp = 18f
        repeat(15) {
            sizeSp = nextAutoResizeFontSizeSp(sizeSp, minAppsTitleSp)
        }
        assertEquals(minAppsTitleSp, sizeSp, 0.001f)

        // Fractional sizes clamp cleanly without undershooting minFontSize
        assertEquals(11f, nextAutoResizeFontSizeSp(11.5f, 11f), 0.001f)
        assertEquals(11f, nextAutoResizeFontSizeSp(11f, 11f), 0.001f)
        assertEquals(11f, nextAutoResizeFontSizeSp(10f, 11f), 0.001f)

        // Minimum segmented button font size is at least 11.sp (replacing legacy 8.5.sp)
        assertEquals(11f, SEGMENTED_BUTTON_MIN_FONT_SIZE.value, 0.001f)
    }

    @Test
    fun `AppTypography and AccessibleTypography enable Hyphens Auto on multiline title and body styles`() {
        assertEquals(Hyphens.Auto, AppTypography.titleSmall.hyphens)
        assertEquals(Hyphens.Auto, AppTypography.titleMedium.hyphens)
        assertEquals(Hyphens.Auto, AppTypography.bodyMedium.hyphens)
        assertEquals(Hyphens.Auto, AppTypography.bodySmall.hyphens)

        // AccessibleTypography inherits Hyphens.Auto from AppTypography
        assertEquals(Hyphens.Auto, AccessibleTypography.titleSmall.hyphens)
        assertEquals(Hyphens.Auto, AccessibleTypography.titleMedium.hyphens)
        assertEquals(Hyphens.Auto, AccessibleTypography.bodyMedium.hyphens)
        assertEquals(Hyphens.Auto, AccessibleTypography.bodySmall.hyphens)
    }

    @Test
    fun `SegmentedButtonSetting enforces 48dp targets, radio semantics, two-line centered labels, and 11sp floor`() {
        val settingsSource = File(locateKotlinRoot(), "com/apkup/ui/component/Settings.kt").readText()
        val segmentedStart = settingsSource.indexOf("fun SegmentedButtonSetting(")
        assertTrue("SegmentedButtonSetting not found in Settings.kt", segmentedStart >= 0)
        val switchStart = settingsSource.indexOf("fun SwitchSetting(", startIndex = segmentedStart)
        val segmentedBlock = if (switchStart > segmentedStart) {
            settingsSource.substring(segmentedStart, switchStart)
        } else {
            settingsSource.substring(segmentedStart)
        }

        assertTrue("SegmentedButtonSetting must use shouldUseSegmentedGridLayout", segmentedBlock.contains("shouldUseSegmentedGridLayout("))
        assertTrue("SegmentedButtonSetting grid must declare selectableGroup()", segmentedBlock.contains("selectableGroup()"))
        assertTrue("SegmentedButtonSetting grid options must expose Role.RadioButton", segmentedBlock.contains("Role.RadioButton"))
        assertTrue("SegmentedButtonSetting grid options must enforce heightIn(min = 48.dp)", segmentedBlock.contains("heightIn(min = 48.dp)"))
        assertTrue("SegmentedButtonSetting must allow 2-line labels", segmentedBlock.contains("maxLines = 2"))
        assertTrue("SegmentedButtonSetting must enable softWrap = true", segmentedBlock.contains("softWrap = true"))
        assertTrue("SegmentedButtonSetting must center labels", segmentedBlock.contains("TextAlign.Center"))
        assertTrue("SegmentedButtonSetting must ellipsize on overflow", segmentedBlock.contains("TextOverflow.Ellipsis"))
        assertFalse("SegmentedButtonSetting must no longer shrink labels to 8.5.sp", segmentedBlock.contains("8.5.sp"))
    }

    @Test
    fun `AppsTopBar uses standard Text with ellipsis fallback, large-font adaptive selection bar, and preserves collapseSecondaryActions`() {
        val appsSource = File(locateKotlinRoot(), "com/apkup/ui/screen/AppsScreen.kt").readText()
        val topBarStart = appsSource.indexOf("fun AppsTopBar(")
        assertTrue("AppsTopBar not found in AppsScreen.kt", topBarStart >= 0)
        val nextComposable = appsSource.indexOf("\n@Composable", startIndex = topBarStart + 1)
        val topBarBody = if (nextComposable > topBarStart) {
            appsSource.substring(topBarStart, nextComposable)
        } else {
            appsSource.substring(topBarStart)
        }

        assertTrue(
            "AppsTopBar must preserve collapseSecondaryActions threshold",
            topBarBody.contains("configuration.screenWidthDp < 420 || configuration.fontScale >= 1.15f")
        )
        assertFalse("AppsTopBar must not shrink text via AutoResizeText", topBarBody.contains("AutoResizeText("))
        assertTrue("AppsTopBar must adapt selection bar at ApkUpTheme.isLargeFontScale", topBarBody.contains("ApkUpTheme.isLargeFontScale") && topBarBody.contains("FlowRow("))
        assertTrue("AppsTopBar title must start at headlineMedium", topBarBody.contains("MaterialTheme.typography.headlineMedium"))
        assertTrue("AppsTopBar title must remain single-line", topBarBody.contains("maxLines = 1"))
        assertTrue("AppsTopBar title must fall back to TextOverflow.Ellipsis", topBarBody.contains("TextOverflow.Ellipsis"))
        assertTrue("AppsTopBar title must retain heading() semantics", topBarBody.contains("heading()"))
    }
}
