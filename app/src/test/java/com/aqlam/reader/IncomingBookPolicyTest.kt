package com.aqlam.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IncomingBookPolicyTest {
    @Test fun scopesDeclaredTypesAndCanonicalizesFilenames() {
        assertEquals("كتاب.pdf", IncomingBookPolicy.safeName("application/pdf", "../../كتاب.PDF"))
        assertEquals("Book.pdf", IncomingBookPolicy.safeName("application/pdf", null))
        assertEquals("مخطط.epub", IncomingBookPolicy.safeName("application/epub+zip", "مخطط"))
        assertEquals("Story.txt", IncomingBookPolicy.safeName("text/plain; charset=utf-8", "Story"))
        assertNull(IncomingBookPolicy.safeName("application/pdf", "unrelated.apk"))
        assertNull(IncomingBookPolicy.safeName("application/octet-stream", "real.pdf"))
        assertNull(IncomingBookPolicy.safeName("image/png", "real.pdf"))
    }

    @Test fun rejectsFakeBookHeaders() {
        assertTrue(IncomingBookPolicy.validHeader("Book.pdf", "%PDF-1.7".toByteArray()))
        assertFalse(IncomingBookPolicy.validHeader("Book.pdf", "not a PDF".toByteArray()))
        assertTrue(IncomingBookPolicy.validHeader("Book.epub", "PK\u0003\u0004".toByteArray()))
        assertFalse(IncomingBookPolicy.validHeader("Book.docx", byteArrayOf()))
    }
}
