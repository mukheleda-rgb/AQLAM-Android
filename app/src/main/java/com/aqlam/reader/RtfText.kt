package com.aqlam.reader

import java.io.InputStream
import java.io.PushbackInputStream
import java.nio.charset.Charset

internal object RtfText {
    private data class State(
        var codePage: Int = 1252,
        var unicodeSkip: Int = 1,
        var hidden: Boolean = false
    )

    private val destinations = setOf(
        "fonttbl", "colortbl", "stylesheet", "info", "pict", "object",
        "header", "footer", "generator", "filetbl", "listtable", "listoverridetable", "fldinst"
    )

    fun read(source: InputStream, limit: Int): String {
        val input = PushbackInputStream(source)
        val stack = ArrayDeque<State>()
        var state = State()
        val result = StringBuilder()
        val bytes = java.io.ByteArrayOutputStream()
        var skip = 0

        fun flush() {
            if (bytes.size() == 0) return
            val charset = Charset.forName("windows-${state.codePage}")
            result.append(bytes.toByteArray().toString(charset).take((limit - result.length).coerceAtLeast(0)))
            bytes.reset()
        }

        fun appendByte(value: Int) {
            if (skip > 0) skip--
            else if (!state.hidden) bytes.write(value)
            if (bytes.size() >= 8192) flush()
        }

        fun appendChar(value: Char) {
            flush()
            if (!state.hidden && result.length < limit) result.append(value)
        }

        while (result.length < limit) {
            val ch = input.read()
            if (ch < 0) break
            when (ch.toChar()) {
                '{' -> {
                    flush()
                    stack.addLast(state.copy())
                }
                '}' -> {
                    flush()
                    if (stack.isNotEmpty()) state = stack.removeLast()
                }
                '\r', '\n' -> Unit
                '\\' -> {
                    val next = input.read()
                    if (next < 0) break
                    when (next.toChar()) {
                        '\'' -> {
                            val a = input.read()
                            val b = input.read()
                            require(a >= 0 && b >= 0)
                            appendByte(("${a.toChar()}${b.toChar()}").toInt(16))
                        }
                        '\\', '{', '}' -> appendByte(next)
                        '*' -> {
                            flush()
                            state.hidden = true
                        }
                        '~' -> if (skip > 0) skip-- else appendChar('\u00a0')
                        '-' -> if (skip > 0) skip-- else appendChar('\u00ad')
                        else -> {
                            if (!next.toChar().isLetter()) continue
                            val word = StringBuilder().append(next.toChar())
                            var value = input.read()
                            while (value >= 0 && value.toChar().isLetter()) {
                                if (word.length < 64) word.append(value.toChar())
                                value = input.read()
                            }
                            val number = StringBuilder()
                            if (value == '-'.code) {
                                number.append('-')
                                value = input.read()
                            }
                            while (value >= 0 && value.toChar().isDigit()) {
                                if (number.length < 12) number.append(value.toChar())
                                value = input.read()
                            }
                            if (value >= 0 && value != ' '.code) input.unread(value)
                            val n = number.toString().toIntOrNull()
                            when (word.toString()) {
                                in destinations -> {
                                    flush()
                                    state.hidden = true
                                }
                                "ansicpg", "cpg" -> {
                                    flush()
                                    if (n != null) {
                                        require(Charset.isSupported("windows-$n"))
                                        state.codePage = n
                                    }
                                }
                                "uc" -> state.unicodeSkip = (n ?: 1).coerceIn(0, 16)
                                "u" -> {
                                    if (n != null) appendChar((n and 0xffff).toChar())
                                    skip = state.unicodeSkip
                                }
                                "par", "line" -> appendChar('\n')
                                "tab" -> appendChar('\t')
                                "bin" -> {
                                    flush()
                                    repeat((n ?: 0).coerceAtLeast(0)) {
                                        if (input.read() < 0) return result.toString()
                                    }
                                }
                            }
                        }
                    }
                }
                else -> appendByte(ch)
            }
        }
        flush()
        return result.toString().take(limit)
    }
}
