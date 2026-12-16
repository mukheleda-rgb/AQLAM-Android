package com.aqlam.reader

import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

class ReaderSpeechTest {
    @Test fun detectsDominantArabicLatinAndFallsBackForNumbers() {
        assertEquals("ar", readerSpeechLocale("مرحبا بالعالم 123 hi", false).language)
        assertEquals("en", readerSpeechLocale("Read an English page", true).language)
        assertEquals("ar", readerSpeechLocale("123 🙂", true).language)
    }

    @Test fun offsetsMatchVisibleSentences() {
        val text = "  First sentence. Second sentence!"
        val ranges = readerSpeechSegments(text, Locale.ENGLISH)
        assertEquals(listOf("First sentence.", "Second sentence!"), ranges.map(text::substring))
        assertEquals(2, ranges.first().first)
        assertTrue(readerSpeechSegments("   ", Locale.ENGLISH).isEmpty())
    }

    @Test fun splitsLongTextWithoutSplittingSurrogatePairs() {
        val text = "a".repeat(11) + "🎵" + "b".repeat(10)
        val parts = readerSpeechSegments(text, Locale.ENGLISH, 12).map(text::substring)
        assertTrue(parts.all { it.length <= 12 })
        assertEquals(text, parts.joinToString(""))
        assertTrue(parts.all { !it.first().isLowSurrogate() && !it.last().isHighSurrogate() })
    }
}
