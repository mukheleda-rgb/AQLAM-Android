package com.aqlam.reader

import java.io.ByteArrayInputStream
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.xml.sax.InputSource

/** Package XML never uses a DTD or external entities. Reject before handing it to the parser. */
internal fun parseFormattedXml(bytes: ByteArray): Element {
    val text = decodeXml(bytes)
    require(!text.contains("<!DOCTYPE", true) && !text.contains("<!ENTITY", true))
    val parser = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        isExpandEntityReferences = false
    }.newDocumentBuilder()
    parser.setEntityResolver { _, _ -> InputSource(ByteArrayInputStream(ByteArray(0))) }
    return parser.parse(InputSource(StringReader(text))).documentElement
}

internal fun Element.children(): List<Element> = buildList {
    val nodes = childNodes
    for (i in 0 until nodes.length) (nodes.item(i) as? Element)?.let(::add)
}

internal fun Element.child(name: String): Element? = children().firstOrNull { it.localName == name }

internal fun Element.attr(name: String): String {
    val attrs = attributes
    for (i in 0 until attrs.length) {
        val attr = attrs.item(i)
        if (attr.localName == name || attr.nodeName == name) return attr.nodeValue.orEmpty()
    }
    return ""
}

internal fun Element.descendants(name: String): List<Element> {
    val nodes = getElementsByTagNameNS("*", name)
    return List(minOf(nodes.length, 100_000)) { nodes.item(it) as Element }
}

internal fun headingLevel(name: String): Int? {
    val normalized = name.lowercase().replace(" ", "").replace("_", "")
    if (normalized in setOf("title", "عنوان")) return 1
    val match = Regex("(?:heading|عنوان)([1-6])").find(normalized)
    return match?.groupValues?.get(1)?.toIntOrNull()
}
