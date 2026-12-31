package com.apkup.ui.component

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CollapsibleScrollHeaderTest {

	@Test
	fun `isFullyCollapsed and isPartiallyCollapsed reflect scroll state accurately`() {
		val state = CollapsibleHeaderState(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
		state.maxHeightPx = 200f

		state.collapsedPx = 0f
		assertFalse(state.isFullyCollapsed)
		assertFalse(state.isPartiallyCollapsed)

		state.collapsedPx = 100f
		assertFalse(state.isFullyCollapsed)
		assertTrue(state.isPartiallyCollapsed)

		state.collapsedPx = 199.6f
		assertTrue(state.isFullyCollapsed)
		assertFalse(state.isPartiallyCollapsed)
	}

	@Test
	fun `expand with reducedMotion resets collapsedPx immediately`() {
		val state = CollapsibleHeaderState(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
		state.maxHeightPx = 200f
		state.collapsedPx = 120f
		assertTrue(state.isPartiallyCollapsed)

		state.expand(reducedMotion = true)
		assertEquals(0f, state.collapsedPx, 0.001f)
		assertFalse(state.isPartiallyCollapsed)
		assertFalse(state.isFullyCollapsed)
	}

	@Test
	fun `computeCollapsibleSnapTarget snaps to 0, 50 percent, or 100 percent`() {
		assertEquals(0f, computeCollapsibleSnapTarget(40f, 100f), 0.01f)
		assertEquals(50f, computeCollapsibleSnapTarget(50f, 100f), 0.01f)
		assertEquals(100f, computeCollapsibleSnapTarget(60f, 100f), 0.01f)
	}
}
