package com.aqlam.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class BookLabelsTest {
    @Test
    fun keepsTitleAndAuthorByExactPathAndUsesNameWhenMissing() {
        val labels = BookLabels.fromPreferences(
            mapOf(
                "title:/books/file.epub" to "عنوان",
                "author:/books/file.epub" to "المؤلف",
                "title:/books/other.epub" to "",
                "author:/wrong" to 42,
                "theme" to 2
            )
        )
        assertEquals("عنوان", labels.displayTitle("/books/file.epub", "file.epub"))
        assertEquals("المؤلف", labels.author("/books/file.epub"))
        assertEquals("other.epub", labels.displayTitle("/books/other.epub", "other.epub"))
        assertEquals("", labels.author("/wrong"))
        assertEquals("", labels.author("/share/books/file.epub"))
    }
}
