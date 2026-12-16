package com.aqlam.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class AqlamViewportPolicyTest {
    @Test fun existingBackgroundModesKeepTheirPrecedence() {
        assertEquals(AqlamBackgroundMode.PER_TAB, aqlamBackgroundMode(false, false))
        assertEquals(AqlamBackgroundMode.UNIFIED, aqlamBackgroundMode(false, true))
        assertEquals(AqlamBackgroundMode.PANORAMA, aqlamBackgroundMode(true, false))
        assertEquals(AqlamBackgroundMode.PANORAMA, aqlamBackgroundMode(true, true))
    }

    @Test fun onlyMissingFontChoiceUsesSystemDefaultWithoutMigration() {
        assertEquals(0, aqlamFontChoice(null))
        for (explicit in 0..5) assertEquals(explicit, aqlamFontChoice(explicit))
    }
}
