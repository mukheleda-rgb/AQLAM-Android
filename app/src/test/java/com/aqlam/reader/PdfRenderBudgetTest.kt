package com.aqlam.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfRenderBudgetTest {
    @Test fun ordinaryPreviewPreservesRequestedWidthAndAspect() {
        assertEquals(PdfRenderBudget.Size(1200, 1600), PdfRenderBudget.fit(600, 800, 1200))
    }

    @Test fun zoomFitsCacheBudget() {
        val size = PdfRenderBudget.fit(600, 800, 2200)
        assertTrue(size.width <= 2200)
        assertTrue(size.width.toLong() * size.height <= PdfRenderBudget.MAX_PIXELS)
        assertTrue(kotlin.math.abs(size.height.toDouble() / size.width - 4.0 / 3.0) < .002)
    }

    @Test fun pathologicalPageDimensionsRemainBounded() {
        for ((w, h) in listOf(1 to Int.MAX_VALUE, Int.MAX_VALUE to 1, Int.MAX_VALUE to Int.MAX_VALUE)) {
            val size = PdfRenderBudget.fit(w, h, Int.MAX_VALUE)
            assertTrue(size.width in 1..PdfRenderBudget.MAX_DIMENSION)
            assertTrue(size.height in 1..PdfRenderBudget.MAX_DIMENSION)
            assertTrue(size.width.toLong() * size.height <= PdfRenderBudget.MAX_PIXELS)
        }
    }
}
