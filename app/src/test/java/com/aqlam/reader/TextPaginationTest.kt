package com.aqlam.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class TextPaginationTest {
    @Test fun canonicalOffsetsMapToDifferentPageSizesWithoutLosingPosition() {
        val portrait = TextPagination(listOf(0, 70, 140, 210), 248)
        val landscape = TextPagination(listOf(0, 130), 248)
        assertEquals(2, portrait.pageAt(188))
        assertEquals(1, landscape.pageAt(188))
        assertEquals(1, portrait.pageAt(70))
        assertEquals(3, portrait.pageAt(Int.MAX_VALUE))
    }

    @Test fun searchFindsAQueryThatCrossesAPageBreak() {
        val book = "hello أقلام goodbye أقلام"
        val pagination = TextPagination(listOf(0, 8, 16), book.length)
        assertEquals(listOf(0, 2), pagination.matchingPages(book, "أقلام"))
        assertEquals(emptyList<Int>(), pagination.matchingPages(book, "  "))
    }

    @Test fun pageBreakCannotSplitSupplementaryCharacterAndPrefersWordBoundary() {
        assertEquals(1, safePageEnd("A😀ب", 0, 2))
        assertEquals(3, safePageEnd("A😀ب", 1, 2))
        assertEquals(4, preferTextBoundary("one two three", 0, 6))
    }

    @Test fun legacyPageMultiplicationCannotOverflow() {
        assertEquals(1600, oldTextOffset(1, 5000))
        assertEquals(2400, oldTextOffset(1, 5000, 0.5f))
        assertEquals(4999, oldTextOffset(Int.MAX_VALUE, 5000))
    }
}
