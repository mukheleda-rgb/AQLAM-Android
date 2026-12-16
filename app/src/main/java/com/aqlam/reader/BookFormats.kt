package com.aqlam.reader

import java.util.Locale

internal object BookFormats {
    val primary = listOf("epub", "pdf", "mobi", "azw", "azw3", "fb2", "txt", "docx", "doc")
    val defaults = primary.toSet()
    val secondary = listOf("djvu", "html", "md", "csv", "json", "log", "tsv", "cbz", "cbr", "rtf", "xhtml")
    val all = defaults + secondary
    val pending = setOf("djvu")
    val palm = setOf("mobi", "azw", "azw3")

    fun selection(saved: Set<String>?): Set<String> =
        saved?.map(::normalize)?.toSet() ?: defaults

    fun normalize(extension: String): String = when (val value = extension.lowercase(Locale.ROOT)) {
        "htm" -> "html"
        "djv" -> "djvu"
        else -> value
    }
}
