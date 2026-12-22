package com.aqlam.reader

import java.io.File
import java.net.URI
import java.util.zip.ZipFile
import org.apache.poi.hwpf.HWPFDocument
import org.apache.poi.hwpf.usermodel.Paragraph
import org.apache.poi.hwpf.usermodel.Range
import org.w3c.dom.Element

internal object WordFormatted {
    fun readDocx(file: File): FormattedDocument = ZipFile(file).use { zip ->
        val main = xml(zip, "word/document.xml") ?: error("Missing Word document")
        val styles = xml(zip, "word/styles.xml")?.children().orEmpty()
            .filter { it.localName == "style" }.associateBy { it.attr("styleId") }
        val relationships = xml(zip, "word/_rels/document.xml.rels")?.children().orEmpty()
            .filter { it.localName == "Relationship" && !it.attr("TargetMode").equals("External", true) }
            .associate { it.attr("Id") to it.attr("Target") }
        val builder = FormattedBuilder()
        val body = main.child("body") ?: error("Missing Word body")
        fun image(id: String): String {
            val path = relationshipPath(relationships[id].orEmpty()) ?: return ""
            val entry = zip.getEntry(path) ?: return ""
            if (entry.size !in 1..FormattedBook.MAX_IMAGE.toLong()) return ""
            return builder.image(
                zip.getInputStream(entry).use { it.readBounded(FormattedBook.MAX_IMAGE) },
                path.substringAfterLast('.'),
            )
        }
        fun inline(element: Element, depth: Int = 0): String {
            require(depth < 48)
            return when (element.localName) {
                "r" -> {
                    val props = element.child("rPr")
                    val css = runStyle(props)
                    val content = element.children().filterNot { it.localName == "rPr" }
                        .joinToString("") { inline(it, depth + 1) }
                    if (css.isEmpty()) content else "<span style=\"$css\">$content</span>"
                }
                "t" -> escapeHtml(element.textContent.orEmpty())
                "tab" -> "&#9;"
                "br", "cr" -> "<br>"
                "drawing", "pict" -> {
                    val ids = element.descendants("blip").map { it.attr("embed") } +
                        element.descendants("imagedata").map { it.attr("id") }
                    ids.filter { it.isNotEmpty() }.joinToString("") { image(it) }
                }
                "hyperlink", "smartTag", "sdt", "sdtContent", "ins", "fldSimple" ->
                    element.children().joinToString("") { inline(it, depth + 1) }
                else -> ""
            }
        }

        fun blocks(container: Element, depth: Int = 0) {
            require(depth < 32)
            for (element in container.children()) {
                when (element.localName) {
                    "p" -> {
                        val props = element.child("pPr")
                        val styleId = props?.child("pStyle")?.attr("val").orEmpty()
                        val style = styles[styleId]
                        val inherited = style?.child("pPr")
                        val level = outlineLevel(props) ?: outlineLevel(inherited) ?: headingLevel(styleId)
                            ?: headingLevel(style?.child("name")?.attr("val").orEmpty())
                        val text = element.descendants("t").joinToString("") { it.textContent.orEmpty() }
                        val html = element.children().joinToString("") { inline(it) }
                        val css = paragraphStyle(props, inherited)
                        if (level != null) builder.heading(level, text, html, css)
                        else builder.paragraph(html, css)
                    }
                    "tbl" -> {
                        builder.append("<table>")
                        element.children().filter { it.localName == "tr" }.forEach { row ->
                            builder.append("<tr>")
                            row.children().filter { it.localName == "tc" }.forEach { cell ->
                                val span = cell.child("tcPr")?.child("gridSpan")?.attr("val")
                                    ?.toIntOrNull()?.coerceIn(1, 50) ?: 1
                                builder.append("<td colspan=\"$span\">")
                                blocks(cell, depth + 1)
                                builder.append("</td>")
                            }
                            builder.append("</tr>")
                        }
                        builder.append("</table>")
                    }
                    "sdt", "sdtContent" -> blocks(element, depth + 1)
                }
            }
        }
        blocks(body)
        builder.finish()
    }

    private fun xml(zip: ZipFile, path: String): Element? {
        val entry = zip.getEntry(path) ?: return null
        require(entry.size in 1..FormattedBook.MAX_XML.toLong())
        return parseFormattedXml(zip.getInputStream(entry).use { it.readBounded(FormattedBook.MAX_XML) })
    }

    internal fun relationshipPath(target: String): String? {
        if (target.isBlank() || target.contains('\\') || target.contains('%')) return null
        return try {
            val resolved = URI("/word/document.xml").resolve(URI(target)).normalize()
            val path = resolved.path ?: return null
            if (resolved.isAbsolute || resolved.rawAuthority != null || resolved.rawQuery != null ||
                !path.startsWith("/word/media/") || path.split('/').any { it == ".." }) null
            else path.removePrefix("/")
        } catch (error: java.net.URISyntaxException) {
            runCatching { android.util.Log.w("AQLAM", "Invalid document relationship", error) }
            null
        }
    }

    private fun outlineLevel(props: Element?): Int? =
        props?.child("outlineLvl")?.attr("val")?.toIntOrNull()?.takeIf { it in 0..5 }?.plus(1)

    private fun runStyle(props: Element?): String = buildString {
        if (props == null) return@buildString
        fun enabled(name: String): Boolean {
            val node = props.child(name) ?: return false
            return node.attr("val").lowercase() !in setOf("0", "false", "off", "none")
        }
        if (enabled("b")) append("font-weight:bold;")
        if (enabled("i")) append("font-style:italic;")
        if (enabled("u")) append("text-decoration:underline;")
        if (enabled("strike")) append("text-decoration:line-through;")
        props.child("sz")?.attr("val")?.toIntOrNull()?.takeIf { it in 10..144 }?.let {
            append("font-size:${it / 2f}pt;")
        }
        props.child("color")?.attr("val")?.takeIf { it.matches(Regex("[A-Fa-f0-9]{6}")) }?.let {
            append("color:#$it;")
        }
    }

    private fun paragraphStyle(props: Element?, inherited: Element?): String = buildString {
        fun property(name: String) = props?.child(name) ?: inherited?.child(name)
        val align = property("jc")?.attr("val")
        when (align) {
            "left", "center", "right" -> append("text-align:$align;")
            "both", "distribute" -> append("text-align:justify;")
        }
        if (property("bidi") != null) append("direction:rtl;")
        val indent = property("ind")
        val space = property("spacing")
        fun length(name: String, value: String?) {
            value?.toIntOrNull()?.coerceIn(0, 3200)?.let { append("$name:${it / 20f}pt;") }
        }
        length("margin-left", indent?.attr("left"))
        length("margin-right", indent?.attr("right"))
        length("margin-top", space?.attr("before"))
        length("margin-bottom", space?.attr("after"))
    }

    fun readDoc(file: File): FormattedDocument = file.inputStream().use { input ->
        HWPFDocument(input).use { doc ->
            val builder = FormattedBuilder()
            fun paragraph(p: Paragraph) {
                val content = buildString {
                    for (i in 0 until p.numCharacterRuns()) {
                        val run = p.getCharacterRun(i)
                        if (doc.picturesTable.hasPicture(run)) {
                            val picture = doc.picturesTable.extractPicture(run, true)
                            if (picture != null) append(builder.image(picture.content, picture.suggestFileExtension()))
                            continue
                        }
                        val text = escapeHtml(cleanDocText(run.text())).replace("\u000b", "<br>")
                        val css = buildString {
                            if (run.isBold) append("font-weight:bold;")
                            if (run.isItalic) append("font-style:italic;")
                            if (run.underlineCode != 0) append("text-decoration:underline;")
                            if (run.isStrikeThrough) append("text-decoration:line-through;")
                            if (run.fontSize in 10..144) append("font-size:${run.fontSize / 2f}pt;")
                        }
                        append(if (css.isEmpty()) text else "<span style=\"$css\">$text</span>")
                    }
                }
                val align = when (p.justification) {
                    1 -> "center"
                    2 -> "right"
                    3 -> "justify"
                    else -> "start"
                }
                val css = "text-align:$align;margin-left:${p.indentFromLeft.coerceIn(0, 3200) / 20f}pt;"
                val style = try {
                    doc.styleSheet.getStyleDescription(p.styleIndex.toInt())?.name.orEmpty()
                } catch (error: Exception) {
                    android.util.Log.w("AQLAM", "Could not read Word paragraph style", error)
                    ""
                }
                val title = cleanDocText(p.text()).trim()
                val level = headingLevel(style)
                if (level == null) builder.paragraph(content, css)
                else builder.heading(level, title, content, css)
            }
            fun paragraphs(range: Range) {
                var index = 0
                while (index < range.numParagraphs()) {
                    val p = range.getParagraph(index)
                    if (!p.isInTable) {
                        paragraph(p)
                        index++
                    } else {
                        val table = range.getTable(p)
                        builder.append("<table>")
                        for (r in 0 until table.numRows()) {
                            val row = table.getRow(r)
                            builder.append("<tr>")
                            for (c in 0 until row.numCells()) {
                                val cell = row.getCell(c)
                                builder.append("<td>")
                                for (j in 0 until cell.numParagraphs()) paragraph(cell.getParagraph(j))
                                builder.append("</td>")
                            }
                            builder.append("</tr>")
                        }
                        builder.append("</table>")
                        index++
                        while (index < range.numParagraphs() &&
                            range.getParagraph(index).startOffset < table.endOffset) index++
                    }
                }
            }
            paragraphs(doc.range)
            builder.finish()
        }
    }

    private fun cleanDocText(value: String) =
        value.filter { it >= ' ' || it == '\t' || it == '\u000b' }
}
