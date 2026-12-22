package com.aqlam.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderSearchTest {
    @Test
    fun arabicVariantsMatchAndKeepOffsets() {
        val source = "أَقْلَامٌ وأقــلام"
        assertEquals(listOf(0, source.lastIndexOf('أ')), ReaderSearch.offsets(source, "اقلام").toList())
        assertTrue(ReaderSearch.contains("مَدرَسَة", "مدرسه"))
        assertTrue(ReaderSearch.contains("إلى", "الي"))
    }

    @Test
    fun arabicPhraseAcrossLineAndPageBreak() {
        val source = "قبل كتابٌ\nعَربي بعد"
        val start = source.indexOf("كتاب")
        val pagination = TextPagination(listOf(0, start + 3, source.length - 3), source.length)
        assertEquals(listOf(0), pagination.matchingPages(source, "كتاب عربي"))
    }

    @Test
    fun exactLatinAndPunctuationStaySupported() {
        assertEquals(listOf(0, 6), ReaderSearch.offsets("Hello HELLO", "hello").toList())
        assertTrue(ReaderSearch.contains("C++", "C++"))
        assertFalse(ReaderSearch.contains("CAT", "dog"))
        assertFalse(ReaderSearch.contains("عربي", "ـــ"))
    }

    @Test
    fun pageResultsDeduplicateAndRespectLimit() {
        val source = "أقلام أقلام أقلام"
        val pagination = TextPagination(listOf(0, 12), source.length)
        assertEquals(listOf(0, 1), pagination.matchingPages(source, "اقلام"))
        assertEquals(listOf(0), pagination.matchingPages(source, "اقلام", 1))
    }

    @Test(expected = IllegalStateException::class)
    fun cancellationCheckpointRunsBeforeLongSearch() {
        ReaderSearch.offsets("أ".repeat(10000), "اقلام") {
            error("cancel")
        }.toList()
    }
}
