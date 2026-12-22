package com.aqlam.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class RecentBooksPolicyTest {
    @Test
    fun additionDateSurvivesEditsAndMoves() {
        assertEquals(100L, RecentBooksPolicy.addedTime(100L, 200L, 300L))
        assertEquals(200L, RecentBooksPolicy.addedTime(null, 200L, 300L))
        assertEquals(300L, RecentBooksPolicy.addedTime(null, null, 300L))
    }

    @Test
    fun newerDiscoveriesBeatOldFilesEvenIfTheirModificationDateIsOlder() {
        val earlier = BookEntry("/old", "Old", 1, 200, 300)
        val later = BookEntry("/new", "New", 1, 10, 400)
        assertEquals(listOf(later, earlier), RecentBooksPolicy.latest(listOf(earlier, later)))
        assertEquals(listOf(later), RecentBooksPolicy.latest(listOf(earlier, later), 1))
        assertEquals(emptyList<BookEntry>(), RecentBooksPolicy.latest(listOf(later), 0))
    }

    @Test
    fun initialScanTiesUseFileDateAndStablePath() {
        val a = BookEntry("/a", "A", 1, 100, 200)
        val b = BookEntry("/b", "B", 1, 100, 200)
        val c = BookEntry("/c", "C", 1, 150, 200)
        assertEquals(listOf(c, a, b), RecentBooksPolicy.latest(listOf(b, a, c)))
    }
}
