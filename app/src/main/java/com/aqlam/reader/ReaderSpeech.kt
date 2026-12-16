package com.aqlam.reader

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.text.BreakIterator
import java.util.Locale

internal enum class SpeechProblem { UNAVAILABLE_LANGUAGE, ENGINE_FAILURE }

internal fun readerSpeechLocale(text: String, arabicFallback: Boolean): Locale {
    var arabic = 0
    var latin = 0
    val points = text.codePoints().iterator()
    while (points.hasNext()) {
        val point = points.nextInt()
        if (!Character.isLetter(point)) continue
        when (Character.UnicodeScript.of(point)) {
            Character.UnicodeScript.ARABIC -> arabic++
            Character.UnicodeScript.LATIN -> latin++
            else -> Unit
        }
    }
    return if (arabic > latin || (arabic == latin && arabicFallback)) Locale("ar") else Locale.ENGLISH
}

/** Absolute UTF-16 offsets keep the highlight aligned with the reader's displayed page text. */
internal fun readerSpeechSegments(text: String, locale: Locale, maxChars: Int = 3500): List<IntRange> {
    require(maxChars >= 2)
    val sentences = BreakIterator.getSentenceInstance(locale).apply { setText(text) }
    return buildList {
        var start = sentences.first()
        var end = sentences.next()
        while (end != BreakIterator.DONE) {
            var cursor = start
            while (cursor < end) {
                while (cursor < end && text[cursor].isWhitespace()) cursor++
                if (cursor == end) break
                var stop = cursor + minOf(maxChars, end - cursor)
                if (stop < end) {
                    if (Character.isHighSurrogate(text[stop - 1]) && Character.isLowSurrogate(text[stop])) stop--
                    val breakAt = (stop - 1 downTo cursor + 1).firstOrNull { text[it].isWhitespace() }
                    if (breakAt != null) stop = breakAt
                }
                var trimmedEnd = stop
                while (trimmedEnd > cursor && text[trimmedEnd - 1].isWhitespace()) trimmedEnd--
                if (trimmedEnd > cursor) add(cursor until trimmedEnd)
                cursor = stop
            }
            start = end
            end = sentences.next()
        }
    }
}

/** Create and call from the main thread; engine events are posted back to that thread. */
internal class ReaderSpeech(context: Context) {
    private data class Run(val id: Long, val text: String, val locale: Locale,
        val segments: List<IntRange>, val onError: (SpeechProblem) -> Unit)
    private val handler = Handler(Looper.getMainLooper())
    private val highlight = MutableStateFlow<IntRange?>(null)
    val active: StateFlow<IntRange?> get() = highlight
    private var ready: Boolean? = null
    private var current: Run? = null
    private var serial = 0L
    private var index = 0
    private var closed = false

    private val engine = TextToSpeech(context.applicationContext) { status ->
        handler.post {
            if (!closed) {
                ready = status == TextToSpeech.SUCCESS
                current?.let(::begin)
            }
        }
    }

    init {
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) { handler.post {
                current?.takeIf { utteranceId == token(it) }?.let { highlight.value = it.segments[index] }
            } }
            override fun onDone(utteranceId: String?) { handler.post {
                current?.takeIf { utteranceId == token(it) }?.let {
                    index++
                    if (index >= it.segments.size) stop() else speak(it)
                }
            } }
            @Deprecated("platform callback")
            override fun onError(utteranceId: String?) { onError(utteranceId, TextToSpeech.ERROR) }
            override fun onError(utteranceId: String?, errorCode: Int) { handler.post {
                current?.takeIf { utteranceId == token(it) }?.let { fail(it, SpeechProblem.ENGINE_FAILURE) }
            } }
        })
    }

    fun start(text: String, arabicFallback: Boolean, onError: (SpeechProblem) -> Unit) {
        if (closed) return
        stop()
        val locale = readerSpeechLocale(text, arabicFallback)
        val segments = readerSpeechSegments(text, locale, TextToSpeech.getMaxSpeechInputLength().coerceAtLeast(2))
        if (segments.isEmpty()) return
        val run = Run(++serial, text, locale, segments, onError)
        current = run
        if (ready != null) begin(run)
    }

    private fun begin(run: Run) {
        if (ready != true) { fail(run, SpeechProblem.ENGINE_FAILURE); return }
        try {
            // Keep playback local when the engine exposes voice capabilities.
            val voices = engine.voices.orEmpty().filter { it.locale.language == run.locale.language }
            val local = voices.filterNot { it.isNetworkConnectionRequired || "notInstalled" in it.features.orEmpty() }
                .maxByOrNull { it.quality }
            if ((voices.isNotEmpty() && local == null) ||
                engine.setLanguage(run.locale) < TextToSpeech.LANG_AVAILABLE ||
                (local != null && engine.setVoice(local) != TextToSpeech.SUCCESS)) {
                fail(run, SpeechProblem.UNAVAILABLE_LANGUAGE)
                return
            }
            speak(run)
        } catch (error: Exception) {
            Log.w("AQLAM", "Could not initialize reader speech", error)
            fail(run, SpeechProblem.ENGINE_FAILURE)
        }
    }

    private fun token(run: Run) = "aqlam-page-${run.id}-$index"

    private fun speak(run: Run) {
        val result = runCatching {
            engine.speak(run.text.substring(run.segments[index]), TextToSpeech.QUEUE_FLUSH, null, token(run))
        }.getOrElse { error ->
            Log.w("AQLAM", "Could not speak reader text", error)
            TextToSpeech.ERROR
        }
        if (result != TextToSpeech.SUCCESS) fail(run, SpeechProblem.ENGINE_FAILURE)
    }

    private fun fail(run: Run, reason: SpeechProblem) {
        if (current !== run) return
        stop()
        run.onError(reason)
    }

    fun stop() {
        current = null
        index = 0
        highlight.value = null
        if (!closed) runCatching { engine.stop() }.onFailure { Log.w("AQLAM", "Could not stop speech", it) }
    }

    fun close() {
        if (closed) return
        stop()
        closed = true
        runCatching { engine.shutdown() }.onFailure { Log.w("AQLAM", "Could not close speech engine", it) }
    }
}
