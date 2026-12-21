package com.apkup.ui

import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.apkup.ui.screen.NewlyUpdatedPulseDot
import com.apkup.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NewlyUpdatedPulseDotTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun animatedPulseDot_doesNotRecomposeAcrossAnimationFrames() {
        composeTestRule.mainClock.autoAdvance = false
        var compositionCount = 0
        val recentUpdateTime = System.currentTimeMillis() - 60_000L

        composeTestRule.setContent {
            NewlyUpdatedPulseDot(
                lastUpdateTime = recentUpdateTime,
                modifier = Modifier
                    .testTag(PULSE_DOT_TAG)
                    .composed {
                        SideEffect { compositionCount++ }
                        this
                    }
            )
        }

        // Frame at 0 ms (initial composition)
        composeTestRule.mainClock.advanceTimeByFrame()
        composeTestRule.waitForIdle()
        val initialCompositions = compositionCount
        assertEquals(1, initialCompositions)
        composeTestRule.onNodeWithTag(PULSE_DOT_TAG).assertIsDisplayed()

        // Advance through 300 ms, 600 ms, and 1200 ms of the infinite pulse animation
        listOf(300L, 300L, 600L).forEach { stepMillis ->
            composeTestRule.mainClock.advanceTimeBy(stepMillis)
            composeTestRule.waitForIdle()
            assertEquals(
                "Expected 0 recompositions after initial frame",
                0,
                compositionCount - initialCompositions
            )
        }

        composeTestRule.onNodeWithTag(PULSE_DOT_TAG).assertIsDisplayed()
    }

    @Test
    fun reducedMotion_rendersStaticDotWithoutRecompositions() {
        composeTestRule.mainClock.autoAdvance = false
        var compositionCount = 0
        val recentUpdateTime = System.currentTimeMillis() - 60_000L

        composeTestRule.setContent {
            AppTheme(darkTheme = false, accessibleUi = true) {
                NewlyUpdatedPulseDot(
                    lastUpdateTime = recentUpdateTime,
                    modifier = Modifier
                        .testTag(PULSE_DOT_TAG)
                        .composed {
                            SideEffect { compositionCount++ }
                            this
                        }
                )
            }
        }

        composeTestRule.mainClock.advanceTimeByFrame()
        composeTestRule.waitForIdle()
        val initialCompositions = compositionCount
        assertEquals(1, initialCompositions)
        composeTestRule.onNodeWithTag(PULSE_DOT_TAG).assertIsDisplayed()

        listOf(300L, 300L, 600L).forEach { stepMillis ->
            composeTestRule.mainClock.advanceTimeBy(stepMillis)
            composeTestRule.waitForIdle()
            assertEquals(
                "Expected 0 recompositions in reduced-motion static path",
                0,
                compositionCount - initialCompositions
            )
        }
    }

    @Test
    fun olderThan24Hours_hidesPulseDot() {
        val staleUpdateTime = System.currentTimeMillis() - (25L * 60L * 60L * 1000L)

        composeTestRule.setContent {
            NewlyUpdatedPulseDot(
                lastUpdateTime = staleUpdateTime,
                modifier = Modifier.testTag(PULSE_DOT_TAG)
            )
        }

        composeTestRule.onNodeWithTag(PULSE_DOT_TAG).assertDoesNotExist()
    }

    @Test
    fun nonPositiveLastUpdateTime_hidesPulseDot() {
        composeTestRule.setContent {
            NewlyUpdatedPulseDot(
                lastUpdateTime = 0L,
                modifier = Modifier.testTag(PULSE_DOT_TAG)
            )
        }

        composeTestRule.onNodeWithTag(PULSE_DOT_TAG).assertDoesNotExist()
    }

    private companion object {
        const val PULSE_DOT_TAG = "newly_updated_pulse_dot"
    }
}
