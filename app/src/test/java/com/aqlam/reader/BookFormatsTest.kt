package com.aqlam.reader
import org.junit.Assert.*
import org.junit.Test
class BookFormatsTest{
 @Test fun defaultBooks(){assertEquals(setOf("epub","pdf","mobi","azw","azw3","fb2","txt","djvu","docx","doc"),BookFormats.defaults);assertTrue(BookFormats.secondary.none{it in BookFormats.defaults})}
 @Test fun aliases(){assertEquals("djvu",BookFormats.normalize("DJV"));assertEquals("html",BookFormats.normalize("HTM"));assertEquals("docx",BookFormats.normalize("DOCX"))}
 @Test fun unimplementedReaders(){assertTrue(BookFormats.pending.all{it in BookFormats.defaults})}
}
