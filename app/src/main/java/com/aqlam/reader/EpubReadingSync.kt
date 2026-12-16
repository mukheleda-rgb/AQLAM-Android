package com.aqlam.reader

import android.content.SharedPreferences
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import kotlin.math.roundToInt

internal const val EPUB_PAGE_CHARS = 1_600
internal data class EpubLocation(val chapter: Int, val fraction: Float)
internal data class EpubTextSpan(val start: Int, val end: Int)
internal data class EpubTextChapter(val chapter: Int, val start: Int, val end: Int)
internal class EpubTextIndex(
    val text: String,
    val chapters: List<EpubTextChapter>,
    val headings: List<EpubTextSpan>,
) {
    fun locationAt(absolute: Int): EpubLocation? {
        if (text.isEmpty()) return null
        val target = absolute.coerceIn(0, text.lastIndex)
        val range = chapters.lastOrNull { it.start <= target && it.end > it.start }
            ?: chapters.firstOrNull { it.end > it.start } ?: return null
        return EpubLocation(range.chapter, ((target - range.start).toFloat() / (range.end - range.start)).coerceIn(0f, 1f))
    }

    fun absoluteAt(location: EpubLocation): Int? {
        if (text.isEmpty() || !location.fraction.isFinite()) return null
        val range = chapters.firstOrNull { it.chapter == location.chapter } ?: return null
        val span = range.end - range.start
        val offset = (location.fraction.coerceIn(0f, 1f) * span).roundToInt().coerceIn(0, (span - 1).coerceAtLeast(0))
        return (range.start + offset).coerceIn(0, text.lastIndex)
    }

    val ready: Boolean get() = text.isNotBlank()

    fun styleHeadings(page: AnnotatedString, pageIndex: Int): AnnotatedString {
        return styleHeadingsAt(page, pageIndex * EPUB_PAGE_CHARS)
    }

    fun styleHeadingsAt(page: AnnotatedString, start: Int): AnnotatedString {
        return AnnotatedString.Builder(page).apply {
            headings.asSequence().filter { it.start < start + page.length && it.end > start }.forEach { heading ->
                addStyle(SpanStyle(fontWeight = FontWeight.Bold),
                    (heading.start - start).coerceAtLeast(0), (heading.end - start).coerceAtMost(page.length))
            }
        }.toAnnotatedString()
    }
}

internal data class EpubChapterText(val text: String, val headings: List<EpubTextSpan>)

internal fun normalizeEpubChapter(text: String, headings: List<EpubTextSpan>, maxChars: Int): EpubChapterText {
    if (maxChars <= 0 || text.isBlank()) return EpubChapterText("", emptyList())
    // An inserted image placeholder is not prose. Convert it to a separator so adjacent words do not join.
    val out = StringBuilder()
    val offsets = IntArray(text.length + 1)
    var lineBreaks = 0
    var space = false
    text.forEachIndexed { i, raw ->
        val c = if (raw == '\uFFFC' || raw == '\u00A0') ' ' else raw
        if (c == '\n' || c == '\r') { lineBreaks = (lineBreaks + 1).coerceAtMost(2); space = false }
        else if (c.isWhitespace()) space = true
        else {
            if (out.isNotEmpty() && out.length < maxChars) {
                if (lineBreaks > 0) repeat(minOf(lineBreaks, maxChars - out.length)) { out.append('\n') }
                else if (space) out.append(' ')
            }
            offsets[i] = out.length
            if (out.length < maxChars) out.append(c)
            lineBreaks = 0
            space = false
            return@forEachIndexed
        }
        offsets[i] = out.length
    }
    offsets[text.length] = out.length
    if (out.lastOrNull()?.isHighSurrogate() == true) out.setLength(out.length - 1)
    while (out.lastOrNull()?.isWhitespace() == true) out.setLength(out.length - 1)
    val mapped = headings.mapNotNull { span ->
        var a = offsets[span.start.coerceIn(0, text.length)].coerceAtMost(out.length)
        var b = offsets[span.end.coerceIn(0, text.length)].coerceAtMost(out.length)
        while (a < b && out[a].isWhitespace()) a++
        while (b > a && out[b - 1].isWhitespace()) b--
        if (a < b) EpubTextSpan(a, b) else null
    }
    return EpubChapterText(out.toString(), mapped)
}

internal fun readEpubLocation(prefs: SharedPreferences, file: String): EpubLocation? {
    val chapter = prefs.getInt("epubSyncChapter:" + file, -1).takeIf { it >= 0 } ?: return null
    val fraction = prefs.getFloat("epubSyncFraction:" + file, 0f)
    return EpubLocation(chapter, if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f)
}

internal fun writeEpubLocation(prefs: SharedPreferences, file: String, location: EpubLocation) {
    if (location.chapter < 0 || !location.fraction.isFinite()) return
    prefs.edit().putInt("epubSyncChapter:" + file, location.chapter)
        .putFloat("epubSyncFraction:" + file, location.fraction.coerceIn(0f, 1f)).apply()
}
