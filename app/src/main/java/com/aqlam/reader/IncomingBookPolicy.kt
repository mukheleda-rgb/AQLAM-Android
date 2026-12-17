package com.aqlam.reader

import java.util.Locale

/** Deliberately narrower than every file format handled when browsing the library. */
internal object IncomingBookPolicy {
    private val types = mapOf(
        "application/pdf" to listOf("pdf"),
        "application/x-pdf" to listOf("pdf"),
        "application/epub+zip" to listOf("epub"),
        "application/msword" to listOf("doc"),
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to listOf("docx"),
        "text/plain" to listOf("txt", "md", "log"),
        "text/markdown" to listOf("md"),
        "text/x-markdown" to listOf("md"),
        "text/csv" to listOf("csv"),
        "text/tab-separated-values" to listOf("tsv"),
        "application/rtf" to listOf("rtf"),
        "application/x-rtf" to listOf("rtf"),
        "text/rtf" to listOf("rtf"),
        "application/x-mobipocket-ebook" to listOf("mobi", "azw", "azw3"),
        "application/vnd.amazon.ebook" to listOf("azw", "azw3", "mobi"),
        "application/vnd.amazon.mobi8-ebook" to listOf("azw3", "azw"),
        "application/x-fictionbook+xml" to listOf("fb2"),
        "application/vnd.comicbook+zip" to listOf("cbz"),
        "application/x-cbz" to listOf("cbz"),
        "application/vnd.comicbook-rar" to listOf("cbr"),
        "application/x-cbr" to listOf("cbr"),
    )

    val advertisedTypes: Set<String> get() = types.keys

    fun safeName(type: String?, displayName: String?): String? {
        val choices = types[type?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)] ?: return null
        val leaf = displayName.orEmpty().substringAfterLast('/').substringAfterLast('\\')
        val extension = BookFormats.normalize(leaf.substringAfterLast('.', ""))
        // A provider sometimes omits the extension. If it supplies one, it must match the MIME.
        if (extension.isNotEmpty() && extension !in choices) return null
        val clean = leaf.substringBeforeLast('.', leaf).map { c ->
            if (c.isLetterOrDigit() || c in " ._-()") c else '_'
        }.joinToString("").trim(' ', '.').take(52).trimEnd(' ', '.')
        return "${clean.ifBlank { "Book" }}.${extension.ifEmpty { choices.first() }}"
    }

    fun validHeader(name: String, header: ByteArray): Boolean {
        if (header.isEmpty()) return false
        val latin = header.toString(Charsets.ISO_8859_1)
        return when (name.substringAfterLast('.')) {
            "pdf" -> "%PDF-" in latin
            "epub", "docx", "cbz" -> latin.startsWith("PK\u0003\u0004")
            "cbr" -> latin.startsWith("Rar!\u001a\u0007")
            "doc" -> header.take(8).map { it.toInt() and 255 } ==
                listOf(0xd0, 0xcf, 0x11, 0xe0, 0xa1, 0xb1, 0x1a, 0xe1)
            // This reader accepts plain text in several encodings, including UTF-16.
            else -> true
        }
    }
}
