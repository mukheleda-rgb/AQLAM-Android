package com.aqlam.reader

import java.io.File

internal data class DocumentHeading(val id: String, val title: String, val level: Int)
internal data class FormattedDocument(val html: String, val headings: List<DocumentHeading>)

internal object FormattedBook {
    val supported = setOf("epub", "doc", "docx", "fb2", "html", "xhtml", "md", "mobi", "azw")
    const val MAX_XML = 8_000_000
    const val MAX_IMAGE = 4_000_000
    private const val MAX_DOCUMENT = 20_000_000L

    fun supports(extension: String) = BookFormats.normalize(extension) in supported

    fun read(file: File): FormattedDocument {
        require(file.length() in 1L..MAX_DOCUMENT)
        return when (BookFormats.normalize(file.extension)) {
            "doc" -> WordFormatted.readDoc(file)
            "docx" -> WordFormatted.readDocx(file)
            "fb2" -> Fb2Formatted.read(file)
            "html", "xhtml" -> markup(file.inputStream().use { decodeXml(it.readBounded(MAX_XML)) })
            "md" -> markdown(file.inputStream().use { decodeXml(it.readBounded(MAX_XML)) })
            "mobi", "azw" -> {
                val result = PalmBook.readResult(file, 4_000_000, render = { it })
                require(result is PalmBook.Result.Text) { "Unsupported Palm document" }
                markup(result.text)
            }
            else -> error("No formatted renderer")
        }
    }

    private val heading = Regex(
        "<h([1-6])\\b([^>]*)>([\\s\\S]*?)</h\\1\\s*>", RegexOption.IGNORE_CASE,
    )
    private val tags = Regex("<[^>]*>")
    private val oldId = Regex("""\s+id\s*=\s*(?:"[^"]*"|'[^']*'|[^\s>]+)""", RegexOption.IGNORE_CASE)

    fun markup(source: String): FormattedDocument {
        val headings = mutableListOf<DocumentHeading>()
        val body = heading.replace(source) { match ->
            val level = match.groupValues[1].toInt()
            val title = match.groupValues[3].replace(tags, "").trim().take(160)
            if (title.isEmpty() || headings.size >= 1000) match.value else {
                val id = "aqlam-heading-${headings.size}"
                headings += DocumentHeading(id, title, level)
                // Keep author-defined links to the heading intact.
                val attributes = match.groupValues[2]
                if (oldId.containsMatchIn(attributes)) {
                    "<span id=\"$id\"></span>" + match.value
                } else "<h$level$attributes id=\"$id\">${match.groupValues[3]}</h$level>"
            }
        }
        return FormattedDocument(documentHtml(body), headings)
    }

    fun markdown(source: String): FormattedDocument {
        val builder = FormattedBuilder()
        var code = false
        source.lineSequence().take(100_000).forEach { line ->
            if (line.startsWith("```")) {
                code = !code
                builder.append(if (code) "<pre><code>" else "</code></pre>")
            } else if (code) {
                builder.append(escapeHtml(line) + "\n")
            } else {
                val level = line.takeWhile { it == '#' }.length
                if (level in 1..6 && line.getOrNull(level) == ' ') {
                    builder.heading(level, line.drop(level).trim(), escapeHtml(line.drop(level).trim()))
                } else if (line.isNotBlank()) {
                    builder.paragraph(escapeHtml(line))
                }
            }
        }
        if (code) builder.append("</code></pre>")
        return builder.finish()
    }
}

internal class FormattedBuilder {
    private val body = StringBuilder()
    private val headings = mutableListOf<DocumentHeading>()
    private var imageBudget = 12_000_000

    fun append(value: String) {
        require(body.length + value.length <= 24_000_000) { "Formatted document exceeds limit" }
        body.append(value)
    }

    fun paragraph(content: String, style: String = "") {
        append("<p style=\"$style\">${content.ifEmpty { "&nbsp;" }}</p>")
    }

    fun heading(level: Int, title: String, content: String, style: String = "") {
        val h = level.coerceIn(1, 6)
        val id = "aqlam-heading-${headings.size}"
        if (title.isNotBlank() && headings.size < 1000) {
            headings += DocumentHeading(id, title.trim().take(160), h)
            append("<h$h id=\"$id\" style=\"$style\">$content</h$h>")
        } else paragraph(content, style)
    }

    fun image(bytes: ByteArray, extension: String): String {
        val mime = when (extension.lowercase().removePrefix("image/")) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "bmp" -> "image/bmp"
            else -> return ""
        }
        if (bytes.isEmpty() || bytes.size > FormattedBook.MAX_IMAGE || bytes.size > imageBudget) return ""
        imageBudget -= bytes.size
        return "<img alt=\"\" src=\"data:$mime;base64,${java.util.Base64.getEncoder().encodeToString(bytes)}\">"
    }

    fun finish() = FormattedDocument(documentHtml(body.toString()), headings.toList())
}

internal fun escapeHtml(value: String): String = buildString {
    value.forEach { character ->
        append(when (character) {
            '&' -> "&amp;"
            '<' -> "&lt;"
            '>' -> "&gt;"
            '"' -> "&quot;"
            '\'' -> "&#39;"
            else -> character.toString()
        })
    }
}

internal const val DOCUMENT_CSP =
    "default-src 'none'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; font-src 'self' data:; " +
        "script-src 'none'; connect-src 'none'; frame-src 'none'; form-action 'none'; base-uri 'none'"

internal fun documentHtml(body: String): String = """
<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="$DOCUMENT_CSP">
<style>
body{padding:16px;margin:0;background:#fff;color:#202020;font:16px/1.65 serif;overflow-wrap:anywhere}
p{margin:.65em 0;white-space:pre-wrap} img{max-width:100%;height:auto;object-fit:contain}
table{border-collapse:collapse;max-width:100%;margin:.6em 0}td,th{border:1px solid #aaa;padding:.4em;vertical-align:top}
h1,h2,h3,h4,h5,h6{line-height:1.3;break-after:avoid}pre{white-space:pre-wrap}blockquote{margin:1em}
</style></head><body dir="auto">$body</body></html>
""".trimIndent()

internal fun java.io.InputStream.readBounded(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val n = read(buffer)
        if (n < 0) break
        require(out.size() + n <= limit) { "Document resource exceeds limit" }
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}

internal fun decodeXml(bytes: ByteArray): String {
    val charset = when {
        bytes.size >= 2 && bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte() -> Charsets.UTF_16LE
        bytes.size >= 2 && bytes[0] == 0xfe.toByte() && bytes[1] == 0xff.toByte() -> Charsets.UTF_16BE
        bytes.size >= 2 && bytes[0] == 0.toByte() && bytes[1] == '<'.code.toByte() -> Charsets.UTF_16BE
        bytes.size >= 2 && bytes[1] == 0.toByte() && bytes[0] == '<'.code.toByte() -> Charsets.UTF_16LE
        else -> Charsets.UTF_8
    }
    return bytes.toString(charset).removePrefix("\uFEFF")
}
