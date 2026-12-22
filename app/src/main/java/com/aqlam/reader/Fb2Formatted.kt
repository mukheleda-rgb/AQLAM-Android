package com.aqlam.reader

import java.io.File
import org.w3c.dom.Element

internal object Fb2Formatted {
    fun read(file: File): FormattedDocument {
        val root = parseFormattedXml(file.inputStream().use { it.readBounded(FormattedBook.MAX_XML) })
        val builder = FormattedBuilder()
        val binaries = root.children().filter { it.localName == "binary" }.associateBy { it.attr("id") }
        fun image(element: Element): String {
            val id = element.attr("href").takeIf { it.startsWith('#') }?.drop(1) ?: return ""
            val binary = binaries[id] ?: return ""
            val encoded = binary.textContent.orEmpty()
            if (encoded.length > FormattedBook.MAX_IMAGE * 2) return ""
            val bytes = java.util.Base64.getMimeDecoder().decode(encoded)
            return builder.image(bytes, binary.attr("content-type"))
        }
        fun inline(element: Element, depth: Int = 0): String {
            require(depth < 48)
            if (element.localName == "image") return image(element)
            val content = buildString {
                val nodes = element.childNodes
                for (i in 0 until nodes.length) {
                    val node = nodes.item(i)
                    if (node is Element) append(inline(node, depth + 1))
                    else if (node.nodeType == org.w3c.dom.Node.TEXT_NODE ||
                        node.nodeType == org.w3c.dom.Node.CDATA_SECTION_NODE) {
                        append(escapeHtml(node.nodeValue.orEmpty()))
                    }
                }
            }
            val tag = when (element.localName) {
                "strong" -> "strong"
                "emphasis" -> "em"
                "strikethrough" -> "s"
                "sub", "sup", "code", "table", "tr", "td", "th" -> element.localName
                else -> return content
            }
            return "<$tag>$content</$tag>"
        }
        fun blocks(element: Element, level: Int = 1) {
            require(level < 48)
            for (child in element.children()) {
                when (child.localName) {
                    "section" -> blocks(child, level + 1)
                    "title" -> {
                        val title = child.textContent.orEmpty().trim()
                        builder.heading(level.coerceIn(1, 6), title, inline(child))
                    }
                    "subtitle" -> builder.heading((level + 1).coerceIn(1, 6), child.textContent, inline(child))
                    "p", "v", "text-author" -> builder.paragraph(inline(child))
                    "image" -> builder.append(image(child))
                    "empty-line" -> builder.append("<br>")
                    "table" -> builder.append(inline(child))
                    "poem", "stanza", "epigraph", "cite", "annotation" -> blocks(child, level + 1)
                }
            }
        }
        root.children().filter { it.localName == "body" }.forEach { blocks(it, 0) }
        return builder.finish()
    }
}
