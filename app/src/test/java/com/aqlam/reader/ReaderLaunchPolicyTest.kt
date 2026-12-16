package com.aqlam.reader

import org.junit.Assert.*
import org.junit.Test

class ReaderLaunchPolicyTest {
    @Test fun choosesOnlyExactSpellingFromCurrentIndex() {
        val actual = "/storage/emulated/0/Books/كتاب 1.epub"
        val alias = "/sdcard/Books/كتاب 1.epub"
        assertEquals(actual, ReaderLaunchPolicy.match(actual, setOf(actual)))
        assertNull(ReaderLaunchPolicy.match(alias, setOf(actual)))
        assertNull(ReaderLaunchPolicy.match(actual, emptySet()))
        assertNull(ReaderLaunchPolicy.match(null, setOf(actual)))
    }

    @Test fun rejectsNonCanonicalControlOrUriShapedInputsBeforeMatch() {
        val invalid = listOf(
            "", "/", "relative/Book.epub", "content://books/Book.epub", "file:///Book.epub",
            "https://example.invalid/book.epub", "//sdcard/Books/Book.epub", "/Books//Book.epub",
            "/Books/../Book.epub", "/Books/./Book.epub", "/Books/Book.epub/", "/Books\\Book.epub",
            "/Books/Book\u0000.epub", "/Books/Book\n.epub", "/Books/Book\u0085.epub", "/" + "x".repeat(4_096),
        )
        for (path in invalid) {
            assertNull("Invalid path accepted", ReaderLaunchPolicy.match(path, listOf(path)))
        }
    }

    @Test fun doesNotDecodeOrRewriteALiteralFilename() {
        val path = "/Books/Part 1: %20.epub"
        assertEquals(path, ReaderLaunchPolicy.match(path, listOf(path)))
        assertNull(ReaderLaunchPolicy.match("/Books/Part 1:  .epub", listOf(path)))
    }
}
