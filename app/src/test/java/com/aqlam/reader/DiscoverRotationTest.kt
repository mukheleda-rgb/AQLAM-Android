package com.aqlam.reader

import org.junit.Assert.*
import org.junit.Test

class DiscoverRotationTest {
    @Test fun dayAndManualRefreshRotate() {
        val list = listOf("A", "B", "C")
        assertEquals(list, DiscoverRotation.rotate(list, 0, 0))
        assertEquals(listOf("B", "C", "A"), DiscoverRotation.rotate(list, 1, 0))
        assertEquals(listOf("C", "A", "B"), DiscoverRotation.rotate(list, 1, 1))
        assertEquals(0, DiscoverRotation.nextRevision(Int.MAX_VALUE))
    }

    @Test fun dailyMixesCategoriesWithoutDuplicates() {
        val result = DiscoverRotation.daily(
            listOf(listOf("A", "B"), listOf("A", "C"), listOf("D")), 0, 0, { it }
        )
        assertEquals(listOf("A", "D", "B", "C"), result)
        assertEquals(listOf("A", "D"), DiscoverRotation.daily(
            listOf(listOf("A", "B"), listOf("A", "C"), listOf("D")), 0, 0, { it }, 2
        ))
    }

    @Test fun preservesValidCategoryChoices() {
        assertEquals(setOf("history"), DiscoverRotation.validSelection(setOf("history", "unknown")))
        assertEquals(DiscoverRotation.defaults, DiscoverRotation.validSelection(emptySet()))
        assertTrue(DiscoverRotation.rotate(emptyList<String>(), 42, 1).isEmpty())
    }
}
