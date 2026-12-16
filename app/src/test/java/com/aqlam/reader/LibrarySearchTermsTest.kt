package com.aqlam.reader

import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

class LibrarySearchTermsTest {
    @Test fun foldsArabicSpellingDiacriticsTatweelAndDigits() {
        assertEquals("الايمان الهدي كتابه 123045", LibrarySearchTerms.normalized("الإِيْمَـانُ الهُدى كِتابَة ١٢٣۰۴۵"))
        assertEquals("لا علي الهدي", LibrarySearchTerms.normalized("ﻻ عَلِیّ ٱلهُدَى"))
        assertEquals("كتاب ه", LibrarySearchTerms.normalized("كِتاب ہ"))
    }

    @Test fun acceptsBilingualPrefixesWithoutFtsOperatorInjection() {
        assertEquals("\"قران*\" AND \"reader*\"", LibrarySearchTerms.match("قُرآن READER"))
        assertEquals("\"or*\" AND \"select*\" AND \"book*\"", LibrarySearchTerms.match(") OR ( SELECT:book* "))
        assertNull(LibrarySearchTerms.match("()\"*; :"))
    }

    @Test fun queryAndNormalizationAreBounded() {
        val input = (1..100).joinToString(" ") { "word" + it }
        assertEquals(12, LibrarySearchTerms.match(input)!!.split(" AND ").size)
        assertEquals("حروف", LibrarySearchTerms.normalized("حروف النص الطويلة", 4))
    }

    @Test fun topicHasStableBilingualLabelsAndFormatFallback() {
        val result = classifyBookTopic("/AQLAM/a.epub", "Unknown", "دليلُ صيانة معدّات هندسة")
        assertEquals(BookTopic("الهندسة", "Engineering"), result)
        assertEquals("Religion", fallbackBookTopic("/كتب/تفسير مختصر.pdf", "تفسير مختصر", false))
        assertEquals("PDF", fallbackBookTopic("/AQLAM/a.pdf", "Unknown", true))
    }
}
