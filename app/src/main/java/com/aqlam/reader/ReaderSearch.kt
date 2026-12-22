package com.aqlam.reader

/**
 * Search Arabic without optional diacritics, tatweel or common letter variants.
 * The folded text keeps UTF-16 offsets so results point to the original page.
 * Non-Arabic queries retain the reader's original case-insensitive matching.
 */
internal object ReaderSearch {
    private data class Folded(val text: String, val offsets: IntArray)

    private fun isArabic(char: Char): Boolean =
        char in '\u0600'..'\u06FF' || char in '\u0750'..'\u077F' ||
            char in '\u0870'..'\u08FF' || char in '\uFB50'..'\uFDFF' ||
            char in '\uFE70'..'\uFEFF'

    private fun fold(source: String, checkActive: () -> Unit): Folded {
        val text = StringBuilder(source.length)
        val offsets = IntArray(source.length)
        for ((index, char) in source.withIndex()) {
            if (index % 4096 == 0) checkActive()
            val type = Character.getType(char)
            if (char == '\u0640' || (isArabic(char) &&
                    (type == Character.NON_SPACING_MARK.toInt() ||
                        type == Character.ENCLOSING_MARK.toInt() ||
                        type == Character.COMBINING_SPACING_MARK.toInt()))
            ) continue
            val mapped = when (char) {
                'أ', 'إ', 'آ', 'ٱ' -> 'ا'
                'ى', 'ئ', 'ی' -> 'ي'
                'ة', 'ۀ', 'ہ' -> 'ه'
                else -> if (char.isWhitespace()) ' ' else char
            }
            if (mapped == ' ' && (text.isEmpty() || text.last() == ' ')) continue
            offsets[text.length] = index
            text.append(mapped)
        }
        return Folded(text.toString(), offsets)
    }

    fun offsets(
        text: String,
        query: String,
        checkActive: () -> Unit = {}
    ): Sequence<Int> = sequence {
        val term = query.trim()
        if (term.isEmpty()) return@sequence
        val arabic = term.any(::isArabic)
        val folded = if (arabic) fold(text, checkActive) else null
        val needle = if (arabic) fold(term, checkActive).text.trim() else term
        if (needle.isEmpty()) return@sequence
        val haystack = folded?.text ?: text
        var from = 0
        while (from <= haystack.length - needle.length) {
            checkActive()
            val hit = haystack.indexOf(needle, from, ignoreCase = true)
            if (hit < 0) break
            yield(folded?.offsets?.get(hit) ?: hit)
            from = hit + 1
        }
    }

    fun contains(text: String, query: String): Boolean = offsets(text, query).firstOrNull() != null
}
