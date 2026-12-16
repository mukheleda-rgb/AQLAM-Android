package com.aqlam.reader

import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/** Offsets are UTF-16 positions in the extracted book; every character belongs to exactly one page. */
internal class TextPagination(val starts: List<Int>, val length: Int) {
    val size: Int get() = starts.size

    fun pageAt(offset: Int): Int {
        val index = starts.binarySearch(offset.coerceIn(0, (length - 1).coerceAtLeast(0)))
        return if (index >= 0) index else (-index - 2).coerceAtLeast(0)
    }

    fun end(page: Int): Int = starts.getOrElse(page + 1) { length }

    fun matchingPages(text: String, query: String, maxPages: Int = 500): List<Int> {
        if (query.isBlank() || maxPages <= 0) return emptyList()
        val pages = linkedSetOf<Int>()
        var from = 0
        while (pages.size < maxPages) {
            val hit = text.indexOf(query, from, ignoreCase = true)
            if (hit < 0) break
            val page = pageAt(hit)
            pages.add(page)
            from = end(page)
        }
        return pages.toList()
    }
}

internal fun safePageEnd(text: String, start: Int, proposed: Int): Int {
    if (start >= text.length) return text.length
    var end = proposed.coerceIn(start + 1, text.length)
    if (end < text.length && text[end].isLowSurrogate() && text[end - 1].isHighSurrogate()) {
        end = if (end - 1 > start) end - 1 else end + 1
    }
    if (end < text.length && text[end] == '\n' && text[end - 1] == '\r' && end - 1 > start) end--
    return end
}

internal fun preferTextBoundary(text: String, start: Int, candidate: Int): Int {
    if (candidate >= text.length || text[candidate - 1].isWhitespace() || text[candidate].isWhitespace()) {
        return candidate
    }
    val floor = maxOf(start + 1, candidate - 48)
    for (offset in candidate - 1 downTo floor) {
        if (text[offset - 1].isWhitespace()) return offset
    }
    return candidate
}

internal suspend fun paginateReaderText(
    text: String,
    epub: EpubTextIndex?,
    measurer: TextMeasurer,
    style: TextStyle,
    width: Int,
    height: Int,
): TextPagination {
    val starts = mutableListOf(0)
    var start = 0
    var previousLength = 800
    var frameStart = System.nanoTime()
    val constraints = Constraints(maxWidth = width.coerceAtLeast(1))
    while (start < text.length) {
        coroutineContext.ensureActive()
        val windowEnd = safePageEnd(text, start, start + (previousLength * 2).coerceIn(400, 8_192))
        val window = AnnotatedString(text.substring(start, windowEnd))
        val styled = epub?.styleHeadingsAt(window, start) ?: window
        val layout = measurer.measure(styled, style, constraints = constraints, skipCache = true)
        var line = layout.getLineForVerticalPosition((height - 1).toFloat().coerceAtLeast(0f))
        if (line > 0 && layout.getLineBottom(line) > height) line--
        var cut = safePageEnd(text, start, start + layout.getLineEnd(line))
        if (cut == windowEnd && cut < text.length) cut = preferTextBoundary(text, start, cut)
        previousLength = cut - start
        start = cut
        if (start < text.length) starts.add(start)
        if (System.nanoTime() - frameStart >= 7_000_000L) {
            withFrameNanos { }
            frameStart = System.nanoTime()
        }
    }
    return TextPagination(starts, text.length)
}
