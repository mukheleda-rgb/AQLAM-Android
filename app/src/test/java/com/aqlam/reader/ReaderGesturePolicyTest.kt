package com.aqlam.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderGesturePolicyTest {
    @Test
    fun pinchKeepsContentUnderFingerAndClampsAtPageBounds() {
        assertEquals(-50f, ReaderGesturePolicy.zoomAxis(0f, 50f, 0f, 1f, 2f, 400f), .001f)
        assertEquals(-20f, ReaderGesturePolicy.zoomAxis(-50f, 50f, 30f, 2f, 2f, 400f), .001f)
        assertEquals(0f, ReaderGesturePolicy.zoomAxis(50f, 20f, 0f, 2f, 1f, 400f), .001f)
    }

    @Test
    fun edgePullAccumulatesOnlyAfterPageReachesItsBoundary() {
        val inside = ReaderGesturePolicy.pan(0f, -150f, 400f, 2f)
        assertEquals(-150f, inside.position, .001f)
        assertEquals(0f, inside.excess, .001f)
        val edge = ReaderGesturePolicy.pan(inside.position, -100f, 400f, 2f)
        assertEquals(-200f, edge.position, .001f)
        assertEquals(-50f, edge.excess, .001f)
        assertEquals(-90f, ReaderGesturePolicy.pull(-50f, -40f, -40f, 0f), .001f)
        assertEquals(0f, ReaderGesturePolicy.pull(-50f, 0f, 10f, 0f), .001f)
        assertEquals(0f, ReaderGesturePolicy.pull(-50f, -20f, -20f, 30f), .001f)
    }

    @Test
    fun pageDirectionRespectsRtlAndVerticalAndStopsAtFirstAndLast() {
        assertEquals(2, ReaderGesturePolicy.targetPage(1, 3, -100f, false, false))
        assertEquals(2, ReaderGesturePolicy.targetPage(1, 3, 100f, false, true))
        assertEquals(0, ReaderGesturePolicy.targetPage(1, 3, -100f, false, true))
        assertEquals(2, ReaderGesturePolicy.targetPage(1, 3, -100f, true, true))
        assertNull(ReaderGesturePolicy.targetPage(2, 3, -100f, true, false))
        assertNull(ReaderGesturePolicy.targetPage(0, 3, 100f, false, false))
    }

    @Test
    fun fastFlickCoastsFartherButStaysWithinPage() {
        val slow = ReaderGesturePolicy.coast(0f, 200f, 500f, 3f)
        val fast = ReaderGesturePolicy.coast(0f, 1000f, 500f, 3f)
        assertTrue(fast > slow)
        assertEquals(500f, ReaderGesturePolicy.coast(0f, 10000f, 500f, 3f), .001f)
        assertEquals(-500f, ReaderGesturePolicy.coast(0f, -10000f, 500f, 3f), .001f)
    }
}
