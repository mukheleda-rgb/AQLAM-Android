package com.aqlam.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HeaderCollapseTest {
    @Test
    fun upwardScrollCollapsesAndPassesExcessToContent() {
        val partial = HeaderCollapse.scroll(0f, 0f, -40f, 100f)
        assertEquals(.4f, partial.fraction, .001f)
        assertEquals(-40f, partial.consumed, .001f)
        val complete = HeaderCollapse.scroll(partial.fraction, 0f, -100f, 100f)
        assertEquals(1f, complete.fraction, .001f)
        assertEquals(-60f, complete.consumed, .001f)
        assertEquals(0f, HeaderCollapse.scroll(1f, 0f, -20f, 100f).consumed, .001f)
    }

    @Test
    fun downwardScrollRevealsHeader() {
        val partial = HeaderCollapse.scroll(1f, 0f, 30f, 100f)
        assertEquals(.7f, partial.fraction, .001f)
        val expanded = HeaderCollapse.scroll(partial.fraction, 0f, 100f, 100f)
        assertEquals(0f, expanded.fraction, .001f)
        assertEquals(70f, expanded.consumed, .001f)
    }

    @Test
    fun horizontalSwipesAndUnavailableHeightDoNotCollapse() {
        assertEquals(HeaderCollapse.Scroll(.3f, 0f), HeaderCollapse.scroll(.3f, 50f, -20f, 100f))
        assertEquals(HeaderCollapse.Scroll(.3f, 0f), HeaderCollapse.scroll(.3f, 0f, -20f, 0f))
    }

    @Test
    fun effectsDisappearBeforeTitleAndFullyCollapsedHeaderTakesNoSpace() {
        val full = HeaderCollapse.frame(0f, 128f)
        val compact = HeaderCollapse.frame(.5f, 128f)
        val hidden = HeaderCollapse.frame(1f, 128f)
        assertEquals(128f, full.height, .001f)
        assertEquals(1f, full.effectsAlpha, .001f)
        assertEquals(0f, compact.effectsAlpha, .001f)
        assertEquals(1f, compact.titleAlpha, .001f)
        assertTrue(compact.titleSize < full.titleSize)
        assertEquals(0f, hidden.height, .001f)
        assertEquals(0f, hidden.titleAlpha, .001f)
    }

    @Test
    fun expandedHeightLeavesMostOfShortViewportsForContent() {
        assertEquals(128f, HeaderCollapse.expandedHeight(800f), .001f)
        assertEquals(72f, HeaderCollapse.expandedHeight(300f), .001f)
    }
}
