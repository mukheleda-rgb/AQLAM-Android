package com.aqlam.reader

import org.junit.Assert.*
import org.junit.Test

class AqlamVisualPolicyTest {
    @Test fun coverKeyUsesAllFreshnessInputs() {
        val key = aqlamCoverKey("/example/a.epub", 100, 4000, 200, 300)
        assertEquals(64, key.length)
        assertEquals(key, aqlamCoverKey("/example/a.epub", 100, 4000, 200, 300))
        for (changed in listOf(
            aqlamCoverKey("/example/b.epub", 100, 4000, 200, 300),
            aqlamCoverKey("/example/a.epub", 101, 4000, 200, 300),
            aqlamCoverKey("/example/a.epub", 100, 4001, 200, 300),
            aqlamCoverKey("/example/a.epub", 100, 4000, 201, 300),
            aqlamCoverKey("/example/a.epub", 100, 4000, 200, 301),
        )) assertNotEquals(key, changed)
    }

    @Test fun backgroundSampleUsesScreenAndHardPixelBudget() {
        assertEquals(1, aqlamImageSample(100, 100, 1080, 1920, 4_500_000))
        assertEquals(2, aqlamImageSample(3000, 4000, 1080, 1920, 4_500_000))
        assertEquals(4, aqlamImageSample(12_000, 3200, 1080, 1920, 4_500_000))
        assertEquals(1, aqlamImageSample(-1, 2000, 1080, 1920, 4_500_000))
    }

    @Test fun decorativeMotionRequiresAllPolicyInputs() {
        assertTrue(aqlamMotionAllowed(true, false, false, false))
        assertFalse(aqlamMotionAllowed(false, false, false, false))
        assertFalse(aqlamMotionAllowed(true, true, false, false))
        assertFalse(aqlamMotionAllowed(true, false, true, false))
        assertFalse(aqlamMotionAllowed(true, false, false, true))
    }
}
