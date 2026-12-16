package com.aqlam.reader

import java.io.InputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest

internal object StageOneLogic {
    const val BACKUP_LIMIT = 5 * 1024 * 1024
    const val OCR_EDGE = 2500
    const val ACTIVE_WINDOW_MS = 120_000L

    fun readBytes(input: InputStream, limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(count <= limit - output.size()) { "Input exceeds limit" }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    fun sha256(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun sampleSize(width: Int, height: Int): Int {
        require(width > 0 && height > 0)
        var sample = 1
        while (maxOf(width, height) / sample > OCR_EDGE) sample *= 2
        return sample
    }

    fun recentlyActive(now: Long, lastInteraction: Long?): Boolean =
        lastInteraction != null && now >= lastInteraction && now - lastInteraction <= ACTIVE_WINDOW_MS

    fun strictUtf8(bytes: ByteArray): String =
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
}

internal data class PageMark(val page: Int, val position: Float, val color: Int) {
    fun encode(): String = "$page:$position:$color"

    companion object {
        fun decode(raw: String, legacyColor: Int): PageMark {
            val parts = raw.split(':')
            require(parts.size in 2..3)
            val page = parts[0].toInt()
            val position = parts[1].toFloat()
            val color = if (parts.size == 3) parts[2].toInt() else legacyColor
            require(page >= 0 && position.isFinite() && position in 0f..1f && color in 0..3)
            return PageMark(page, position, color)
        }
    }
}
