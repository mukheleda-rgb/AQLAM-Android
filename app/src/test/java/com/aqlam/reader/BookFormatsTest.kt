package com.aqlam.reader

import org.junit.Assert.*
import org.junit.Test

class BookFormatsTest {
    @Test
    fun defaultsExcludeDjvuButStillScanItWhenSelected() {
        assertEquals(setOf("epub", "pdf", "mobi", "azw", "azw3", "fb2", "txt", "docx", "doc"), BookFormats.defaults)
        assertTrue(BookFormats.secondary.none { it in BookFormats.defaults })
        assertTrue("djvu" in BookFormats.secondary)
        assertTrue("djvu" in BookFormats.all)
        assertTrue("djvu" in BookFormats.pending)
    }

    @Test
    fun aliases() {
        assertEquals("djvu", BookFormats.normalize("DJV"))
        assertEquals("html", BookFormats.normalize("HTM"))
        assertEquals("docx", BookFormats.normalize("DOCX"))
    }

    @Test
    fun savedSelectionIsNotReset() {
        assertEquals(BookFormats.defaults, BookFormats.selection(null))
        assertEquals(emptySet<String>(), BookFormats.selection(emptySet()))
        assertEquals(setOf("pdf", "djvu", "cbz"), BookFormats.selection(setOf("pdf", "DJV", "cbz")))
    }

    @Test
    fun externalReaderMimeTypes() {
        assertEquals("image/vnd.djvu", ExternalBook.mime("arabic.DJV"))
        assertEquals("application/msword", ExternalBook.mime("book.doc"))
        assertEquals("application/x-mobipocket-ebook", ExternalBook.mime("book.mobi"))
    }
}
