package com.aqlam.reader

import android.text.Html
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.util.concurrent.CancellationException

internal object PalmBook {
    enum class Problem {
        KF8, HUFF_CDIC, ENCRYPTED, COMPRESSION, MALFORMED, EMPTY, IO, UNEXPECTED
    }

    sealed interface Result {
        data class Text(val text: String) : Result
        data class Failure(val problem: Problem) : Result
    }

    private const val MAX_RECORDS = 30_000
    private const val MAX_RECORD_BYTES = 1_000_000
    private const val MAX_INPUT_BYTES = 32_000_000L
    private const val MAX_TEXT_BYTES = 4_000_000
    private const val HUFF_CDIC_COMPRESSION = 0x4448

    internal fun decompress(data: ByteArray, limit: Int): ByteArray {
        val out = ByteArray(minOf(limit.coerceAtLeast(0), MAX_RECORD_BYTES))
        var i = 0
        var n = 0
        while (i < data.size && n < out.size) {
            val c = data[i++].toInt() and 255
            when {
                c == 0 || c in 9..127 -> out[n++] = c.toByte()
                c in 1..8 -> {
                    require(i + c <= data.size)
                    repeat(c) {
                        if (n < out.size) out[n++] = data[i]
                        i++
                    }
                }
                c in 128..191 -> {
                    require(i < data.size)
                    val pair = (c shl 8) or (data[i++].toInt() and 255)
                    val distance = (pair shr 3) and 0x7ff
                    val count = (pair and 7) + 3
                    require(distance in 1..n)
                    repeat(count) {
                        if (n < out.size) {
                            out[n] = out[n - distance]
                            n++
                        }
                    }
                }
                else -> {
                    out[n++] = 32
                    if (n < out.size) out[n++] = (c xor 0x80).toByte()
                }
            }
        }
        return out.copyOf(n)
    }

    internal fun stripTrailing(data: ByteArray, flags: Int): ByteArray {
        var end = data.size
        var bits = flags ushr 1
        while (bits != 0) {
            if (bits and 1 != 0) {
                var length = 0
                var shift = 0
                var pos = end - 1
                var complete = false
                while (pos >= 0 && shift < 28) {
                    val v = data[pos--].toInt() and 255
                    length = length or ((v and 127) shl shift)
                    shift += 7
                    if (v and 128 != 0) {
                        complete = true
                        break
                    }
                }
                require(complete && length > 0 && length <= end)
                end -= length
            }
            bits = bits ushr 1
        }
        if (flags and 1 != 0) {
            require(end > 0)
            val count = (data[end - 1].toInt() and 3) + 1
            require(count <= end)
            end -= count
        }
        return data.copyOf(end)
    }

    fun read(file: File, limit: Int): String =
        (readResult(file, limit) as? Result.Text)?.text.orEmpty()

    fun readResult(file: File, limit: Int): Result = readResult(
        file, limit,
        render = { Html.fromHtml(it, 0).toString() },
        reportUnexpected = { Log.e("AqlamPalmBook", "Unexpected Palm book reader failure", it) },
    )

    internal fun readResult(
        file: File,
        limit: Int,
        render: (String) -> String,
        reportUnexpected: (Exception) -> Unit = {},
    ): Result {
        if (limit <= 0) return Result.Failure(Problem.EMPTY)
        val decoded = try {
            readMarkup(file, limit)
        } catch (e: CancellationException) {
            throw e
        } catch (_: EOFException) {
            return Result.Failure(Problem.MALFORMED)
        } catch (_: IllegalArgumentException) {
            return Result.Failure(Problem.MALFORMED)
        } catch (_: IOException) {
            return Result.Failure(Problem.IO)
        } catch (e: Exception) {
            reportUnexpected(e)
            return Result.Failure(Problem.UNEXPECTED)
        }
        if (decoded !is Result.Text) return decoded
        return try {
            val text = render(decoded.text).take(limit)
            if (text.isBlank()) Result.Failure(Problem.EMPTY) else Result.Text(text)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            reportUnexpected(e)
            Result.Failure(Problem.UNEXPECTED)
        }
    }

    private fun readMarkup(file: File, limit: Int): Result = RandomAccessFile(file, "r").use { f ->
        val fileBytes = f.length()
        require(fileBytes >= 78L)
        f.seek(76)
        val count = f.readUnsignedShort()
        require(count in 2..MAX_RECORDS && 78L + count * 8L < fileBytes)
        val offsets = LongArray(count + 1)
        repeat(count) { i ->
            offsets[i] = f.readInt().toLong() and 0xffffffffL
            f.readInt() // attributes and record ID
        }
        offsets[count] = fileBytes
        require(offsets[0] >= 78L + count * 8L && (0 until count).all { offsets[it] < offsets[it + 1] })

        f.seek(offsets[0])
        val header = ByteArray(minOf(4096L, offsets[1] - offsets[0]).toInt())
        f.readFully(header)
        require(header.size >= 40 && String(header, 16, 4, Charsets.US_ASCII) == "MOBI")
        val b = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN)
        val compression = b.getShort(0).toInt() and 0xffff
        val textSize = b.getInt(4)
        val records = b.getShort(8).toInt() and 0xffff
        val encryption = b.getShort(12).toInt() and 0xffff
        val headerLength = b.getInt(20)
        val encoding = b.getInt(28)
        val version = b.getInt(36)
        require(headerLength >= 24 && headerLength.toLong() + 16L <= offsets[1] - offsets[0])

        // Encrypted text is never read. A combined MOBI/KF8 book may still have a
        // valid legacy first header, so use its own records rather than rejecting
        // on filename or on the presence of a secondary KF8 section.
        if (encryption != 0) return@use Result.Failure(Problem.ENCRYPTED)
        if (version == 8) return@use Result.Failure(Problem.KF8)
        if (compression == HUFF_CDIC_COMPRESSION) return@use Result.Failure(Problem.HUFF_CDIC)
        if (compression !in 1..2) return@use Result.Failure(Problem.COMPRESSION)
        require(version in 1..7 && textSize >= 0 && records in 1 until count)
        if (textSize == 0) return@use Result.Failure(Problem.EMPTY)

        val flags = if (headerLength >= 228 && header.size >= 244) b.getShort(242).toInt() and 0xffff else 0
        val max = minOf(textSize.toLong(), limit.toLong() * 4L, MAX_TEXT_BYTES.toLong()).toInt()
        val out = ByteArrayOutputStream(minOf(max, 65_536))
        var consumed = 0L
        for (i in 1..records) {
            if (out.size() >= max) break
            val size = offsets[i + 1] - offsets[i]
            require(size in 1..MAX_RECORD_BYTES && consumed + size <= MAX_INPUT_BYTES)
            consumed += size
            f.seek(offsets[i])
            val data = ByteArray(size.toInt())
            f.readFully(data)
            val clean = stripTrailing(data, flags)
            val raw = if (compression == 2) decompress(clean, minOf(65_536, max - out.size())) else clean
            out.write(raw, 0, minOf(raw.size, max - out.size()))
        }

        val charset = if (encoding == 65001) Charsets.UTF_8 else Charset.forName("windows-1252")
        if (out.size() == 0) Result.Failure(Problem.EMPTY) else Result.Text(out.toByteArray().toString(charset))
    }
}
