package com.aqlam.reader

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class FormattedBookTest {
    @Test
    fun headingsAndOriginalAnchorAreRetainedInHtml() {
        val doc = FormattedBook.markup("<h1 id='old'>First</h1><p>Body</p><h3>Part two</h3>")
        assertEquals(listOf("First", "Part two"), doc.headings.map { it.title })
        assertEquals(listOf(1, 3), doc.headings.map { it.level })
        assertTrue(doc.html.contains("id='old'"))
        assertTrue(doc.html.contains("id=\"aqlam-heading-0\""))
        assertTrue(doc.html.contains("script-src 'none'"))
    }

    @Test
    fun wordRelationshipsCannotEscapeEmbeddedMediaDirectory() {
        assertEquals("word/media/picture.png", WordFormatted.relationshipPath("media/picture.png"))
        assertNull(WordFormatted.relationshipPath("../secret.png"))
        assertNull(WordFormatted.relationshipPath("https://example.org/picture.png"))
        assertNull(WordFormatted.relationshipPath("media/%2e%2e/document.xml"))
    }

    @Test
    fun docxPreservesParagraphsTableHeadingAndEmbeddedImageInOrder() {
        val file = File.createTempFile("aqlam-test", ".docx")
        try {
            ZipOutputStream(file.outputStream()).use { zip ->
                fun put(name: String, content: ByteArray) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(content)
                    zip.closeEntry()
                }
                val xml = """
                    <w:document xmlns:w="urn:w" xmlns:r="urn:r" xmlns:a="urn:a"><w:body>
                    <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Chapter one</w:t></w:r></w:p>
                    <w:p><w:r><w:rPr><w:b/></w:rPr><w:t>Arabic نص</w:t></w:r></w:p>
                    <w:tbl><w:tr><w:tc><w:p><w:r><w:t>Cell value</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
                    <w:p><w:r><w:drawing><a:blip r:embed="rId1"/></w:drawing></w:r></w:p>
                    </w:body></w:document>
                """.trimIndent()
                put("word/document.xml", xml.toByteArray())
                put("word/_rels/document.xml.rels",
                    "<Relationships><Relationship Id=\"rId1\" Target=\"media/cover.png\"/></Relationships>".toByteArray())
                put("word/media/cover.png", byteArrayOf(1, 2, 3))
            }
            val document = WordFormatted.readDocx(file)
            assertEquals("Chapter one", document.headings.single().title)
            assertTrue(document.html.contains("font-weight:bold;"))
            assertTrue(document.html.contains("Arabic نص"))
            assertTrue(document.html.contains("<table><tr><td"))
            assertTrue(document.html.contains("data:image/png;base64,AQID"))
            assertTrue(document.html.indexOf("Arabic نص") < document.html.indexOf("Cell value"))
        } finally {
            file.delete()
        }
    }

    @Test
    fun rejectsExternalEntitiesAndOversizedResources() {
        assertThrows(IllegalArgumentException::class.java) {
            parseFormattedXml("<!DOCTYPE x [<!ENTITY secret SYSTEM 'file:///x'>]><x/>".toByteArray())
        }
        assertThrows(IllegalArgumentException::class.java) {
            byteArrayOf(1, 2, 3).inputStream().readBounded(2)
        }
    }

    @Test
    fun fb2KeepsNestedSectionContentsAndEmbeddedPictures() {
        val file = File.createTempFile("aqlam-test", ".fb2")
        try {
            file.writeText("""
                <FictionBook xmlns="urn:fb" xmlns:l="urn:link">
                <body><section><title><p>First</p></title><p>Hello <strong>world</strong></p>
                <section><title><p>Second</p></title><image l:href="#i"/></section></section></body>
                <binary id="i" content-type="image/png">AQID</binary></FictionBook>
            """.trimIndent())
            val result = Fb2Formatted.read(file)
            assertEquals(listOf("First", "Second"), result.headings.map { it.title })
            assertEquals(listOf(1, 2), result.headings.map { it.level })
            assertTrue(result.html.contains("<strong>world</strong>"))
            assertTrue(result.html.contains("data:image/png;base64,AQID"))
        } finally {
            file.delete()
        }
    }
}
