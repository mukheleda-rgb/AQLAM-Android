package com.aqlam.reader

import java.io.File
import java.text.Normalizer
import java.util.Locale

internal object LibrarySearchTerms {
    private const val MAX_QUERY_CHARS = 240
    private const val MAX_QUERY_WORDS = 12
    private const val MAX_WORD_CHARS = 48

    // Match Arabic with or without optional decoration. Keep words from other languages and digit scripts.
    fun normalized(text: String, limit: Int = 2_000_000): String {
        if (limit <= 0) return ""
        val source = Normalizer.normalize(text.take(limit), Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        val out = StringBuilder(minOf(source.length, limit))
        var i = 0
        var separate = false
        while (i < source.length && out.length < limit) {
            val cp = source.codePointAt(i)
            i += Character.charCount(cp)
            val type = Character.getType(cp)
            if (cp == 0x0640 || type == Character.NON_SPACING_MARK.toInt() ||
                type == Character.ENCLOSING_MARK.toInt() || cp in 0x06D6..0x06ED ||
                cp in 0x0610..0x061A || cp in 0x08D3..0x08FF) continue
            val folded = when (cp) {
                0x0622, 0x0623, 0x0625, 0x0671, 0x0672, 0x0673, 0x0675 -> 0x0627 // ا
                0x0649, 0x0626, 0x06CC, 0x06D2, 0x06D3 -> 0x064A // ي
                0x0629, 0x06C0, 0x06C1, 0x06C2, 0x06C3, 0x06BE -> 0x0647 // ه
                else -> if (type == Character.DECIMAL_DIGIT_NUMBER.toInt()) {
                    val digit = Character.digit(cp, 10)
                    if (digit >= 0) '0'.code + digit else cp
                } else cp
            }
            if (Character.isLetterOrDigit(folded)) {
                val required = Character.charCount(folded) + if (separate && out.isNotEmpty()) 1 else 0
                if (out.length + required > limit) break
                if (separate && out.isNotEmpty()) out.append(' ')
                out.appendCodePoint(folded)
                separate = false
            } else separate = true
        }
        return out.toString()
    }

    fun match(rawQuery: String): String? {
        val terms = normalized(rawQuery, MAX_QUERY_CHARS).splitToSequence(' ').filter { it.isNotEmpty() }
            .map { it.take(MAX_WORD_CHARS).trimEnd { c -> c.isHighSurrogate() } }.filter { it.isNotEmpty() }.distinct()
            .take(MAX_QUERY_WORDS).toList()
        // All operators/quotes come from here, not from the input. The SQL layer binds one parameter.
        return terms.takeIf { it.isNotEmpty() }?.joinToString(" AND ") { "\"$it*\"" }
    }
}

internal data class BookTopic(val ar: String, val en: String)
private data class TopicRule(val topic: BookTopic, val words: List<String>)
private val topicRules = listOf(
    TopicRule(BookTopic("الهندسة", "Engineering"), listOf("هندسة", "engineering", "mechanical", "نفط", "petroleum")),
    TopicRule(BookTopic("الدين", "Religion"), listOf("قرآن", "تفسير", "حديث", "islam", "quran")),
    TopicRule(BookTopic("الروايات", "Fiction"), listOf("رواية", "روايات", "novel", "fiction")),
    TopicRule(BookTopic("التاريخ", "History"), listOf("تاريخ", "history")),
    TopicRule(BookTopic("العلوم", "Science"), listOf("علوم", "فيزياء", "كيمياء", "science", "physics", "chemistry")),
    TopicRule(BookTopic("التقنية", "Technology"), listOf("برمجة", "programming", "computer", "kotlin", "python")),
).map { rule -> rule.copy(words = rule.words.map { LibrarySearchTerms.normalized(it, 64) }.distinct()) }

internal fun classifyBookTopic(path: String, title: String, sample: String): BookTopic {
    val heading = LibrarySearchTerms.normalized(title + " " + File(path).parentFile?.name.orEmpty(), 512)
    val excerpt = LibrarySearchTerms.normalized(sample, 60_000)
    fun score(rule: TopicRule) = rule.words.sumOf { word ->
        var count = 0
        var start = 0
        while (count < 30) {
            val index = excerpt.indexOf(word, start)
            if (index < 0) break
            count++
            start = index + word.length
        }
        count + if (word in heading) 3 else 0
    }
    val matched = topicRules.map { it to score(it) }.maxByOrNull { it.second }
    return matched?.takeIf { it.second > 0 }?.first?.topic ?: run {
        val suffix = path.substringAfterLast('.', "").uppercase(Locale.ROOT)
        BookTopic(suffix.ifBlank { "كتب" }, suffix.ifBlank { "Books" })
    }
}

internal fun fallbackBookTopic(path: String, title: String, arabic: Boolean): String {
    val result = classifyBookTopic(path, title, "")
    return if (arabic) result.ar else result.en
}
