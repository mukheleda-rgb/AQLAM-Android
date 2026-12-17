package com.aqlam.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BackgroundChoiceTest {
    @Test
    fun usesBlueOnlyWhenNoSavedChoiceExists() {
        assertEquals(BuiltInBackground.BLUE, BuiltInBackground.resolve(null, false))
        assertNull(BuiltInBackground.resolve(null, true))
        assertNull(BuiltInBackground.resolve(BuiltInBackground.CUSTOM, false))
    }

    @Test
    fun explicitBundledSelectionWinsWithoutErasingLegacyChoice() {
        assertEquals(BuiltInBackground.WAVES, BuiltInBackground.resolve("waves", true))
        assertEquals(BuiltInBackground.ARCS, BuiltInBackground.resolve("arcs", false))
        assertNull(BuiltInBackground.resolve("invalid", true))
    }

    @Test
    fun selectedFilterAndValidBackupValuesRoundTrip() {
        assertEquals(BackgroundFilter.ORIGINAL, BackgroundFilter.resolve(null))
        assertEquals(BackgroundFilter.ORIGINAL, BackgroundFilter.resolve("invalid"))
        val selected = mapOf(BuiltInBackground.PREFERENCE to "arcs", BackgroundFilter.PREFERENCE to "teal")
        assertEquals(selected, BackupPreferenceSchema.settings(selected))
        assertEquals(BackgroundFilter.TEAL, BackgroundFilter.resolve("teal"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsAnUnknownBackupFilter() {
        BackupPreferenceSchema.settings(mapOf(BackgroundFilter.PREFERENCE to "invalid"))
    }
}
