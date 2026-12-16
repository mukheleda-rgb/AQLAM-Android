package com.aqlam.reader

import java.io.File
import java.security.MessageDigest
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale

internal sealed interface DownloadDecision {
    data class Accept(
        val offset: Long,
        val transferLength: Long?,
        val totalLength: Long?,
        val validator: String?,
        val digest: DownloadIntegrity.Digest?,
        val maxBytes: Long,
    ) : DownloadDecision

    data object Restart : DownloadDecision
    data object Retry : DownloadDecision
    data class Reject(val reason: String) : DownloadDecision
}

/** Pure policy for a single identity-coded HTTP response. Never appends bytes itself. */
internal object DownloadIntegrity {
    data class Digest(val algorithm: String, val hex: String)

    private const val MAX_DIGEST_HEADER = 8192
    private val decimal = Regex("[0-9]{1,19}")
    private val range = Regex("bytes ([0-9]{1,19})-([0-9]{1,19})/([0-9]{1,19})", RegexOption.IGNORE_CASE)
    private val entityTag = Regex("\"[\\x21\\x23-\\x7e\\x80-\\xff]{0,1024}\"")
    private val imfDate = Regex(
        "[A-Z][a-z]{2}, [0-9]{2} [A-Z][a-z]{2} [0-9]{4} [0-9]{2}:[0-9]{2}:[0-9]{2} GMT",
    )
    private val hexDigits = Regex("[0-9a-f]+")
    private val base64Chars = Regex("[A-Za-z0-9+/]+={0,2}")

    private fun parseDate(raw: String?): Long? {
        val date = raw?.trim() ?: return null
        if (!imfDate.matches(date)) return null
        return runCatching {
            ZonedDateTime.parse(date, DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond()
        }.getOrNull()
    }

    /** If-Range may use a strong ETag, or an established strong Last-Modified date (RFC 9110). */
    fun validatorFor(etag: String?, lastModified: String?, date: String? = null): String? {
        if (etag != null) return etag.trim().takeIf(entityTag::matches)
        val changed = parseDate(lastModified) ?: return null
        val sent = parseDate(date) ?: return null
        return lastModified?.trim()?.takeIf { sent - changed >= 60L }
    }

    // A saved HTTP-date is allowed only if its strength was proved when first persisted.
    fun canResume(previousValidator: String?): Boolean =
        previousValidator != null && (entityTag.matches(previousValidator) || parseDate(previousValidator) != null)

    private fun sameValidator(previous: String, etag: String?, lastModified: String?): Boolean =
        if (entityTag.matches(previous)) etag?.trim() == previous
        else parseDate(previous)?.let { it == parseDate(lastModified) } ?: false

    fun canRetry(runAttemptCount: Int, maxRetries: Int = 3): Boolean = runAttemptCount in 0 until maxRetries

    fun inspect(
        status: Int,
        offset: Long,
        maxBytes: Long,
        contentLength: String? = null,
        contentRange: String? = null,
        etag: String? = null,
        lastModified: String? = null,
        previousValidator: String? = null,
        reprDigest: String? = null,
        contentDigest: String? = null,
        legacyDigest: String? = null,
        date: String? = null,
        contentEncoding: String? = null,
        previousTotal: Long? = null,
        previousDigest: Digest? = null,
    ): DownloadDecision {
        if (maxBytes <= 0 || offset !in 0..maxBytes) return DownloadDecision.Reject("Invalid download size or offset")
        if (status == 408 || status == 429 || status in 500..599) return DownloadDecision.Retry
        if (status == 416 && offset > 0L) return DownloadDecision.Restart
        if (status != 200 && status != 206) return DownloadDecision.Reject("Unexpected HTTP status: " + status)
        if (contentEncoding != null && !contentEncoding.trim().equals("identity", ignoreCase = true)) {
            return DownloadDecision.Reject("Unexpected content encoding")
        }
        val length = if (contentLength == null) null else number(contentLength.trim())
            ?: return DownloadDecision.Reject("Invalid Content-Length")
        if (length != null && length !in 1..maxBytes) return DownloadDecision.Reject("Response exceeds byte limits")

        if (status == 200) {
            if (contentRange != null) return DownloadDecision.Reject("Unexpected Content-Range on a full response")
            val digest = try { chooseDigest(reprDigest, contentDigest, legacyDigest, null) }
            catch (error: IllegalArgumentException) {
                return DownloadDecision.Reject(error.message ?: "Invalid response digest")
            }
            // If-Range did not produce 206: use the full body, never append it to the old partial.
            return DownloadDecision.Accept(0L, length, length, validatorFor(etag, lastModified, date), digest, maxBytes)
        }

        if (offset == 0L) return DownloadDecision.Reject("Unrequested partial response")
        if (previousValidator == null || !sameValidator(previousValidator, etag, lastModified)) {
            return DownloadDecision.Restart
        }
        val matched = contentRange?.trim()?.let(range::matchEntire)
            ?: return DownloadDecision.Reject("Missing or invalid Content-Range")
        val start = number(matched.groupValues[1]) ?: return DownloadDecision.Reject("Invalid range start")
        val end = number(matched.groupValues[2]) ?: return DownloadDecision.Reject("Invalid range end")
        val total = number(matched.groupValues[3]) ?: return DownloadDecision.Reject("Invalid representation length")
        if (start != offset || total !in 1..maxBytes || end != total - 1 || end < start) {
            return DownloadDecision.Reject("Partial body does not cover the requested remaining bytes")
        }
        if (previousTotal != null && previousTotal != total) return DownloadDecision.Restart
        val remaining = total - start
        if (length != null && length != remaining) return DownloadDecision.Reject("Conflicting partial Content-Length")
        val digest = try { chooseDigest(reprDigest, null, null, previousDigest) }
        catch (error: IllegalArgumentException) {
            return DownloadDecision.Reject(error.message ?: "Invalid representation digest")
        }
        return DownloadDecision.Accept(start, remaining, total, previousValidator, digest, maxBytes)
    }

    private fun number(value: String): Long? = value.takeIf(decimal::matches)?.toLongOrNull()

    fun validTransfer(accepted: DownloadDecision.Accept, streamedBytes: Long, finalFileBytes: Long): Boolean {
        if (accepted.offset !in 0 until accepted.maxBytes ||
            streamedBytes !in 1..accepted.maxBytes - accepted.offset) return false
        if (finalFileBytes != accepted.offset + streamedBytes) return false
        if (accepted.transferLength != null && streamedBytes != accepted.transferLength) return false
        return accepted.totalLength == null || accepted.totalLength == finalFileBytes
    }

    private fun digestSize(algorithm: String): Int = when (algorithm) {
        "SHA-256" -> 32
        "SHA-512" -> 64
        else -> 0
    }

    fun storedDigest(algorithm: String?, hex: String?): Digest? {
        if (algorithm == null || hex == null) return null
        val size = digestSize(algorithm)
        return if (size > 0 && hex.length == size * 2 && hexDigits.matches(hex)) Digest(algorithm, hex) else null
    }

    fun verifyDigest(file: File, expected: Digest, checkActive: () -> Unit = {}): Boolean {
        if (storedDigest(expected.algorithm, expected.hex) == null) return false
        val digest = MessageDigest.getInstance(expected.algorithm)
        val buffer = ByteArray(65_536)
        file.inputStream().use { input ->
            while (true) {
                checkActive()
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        checkActive()
        val bytes = ByteArray(expected.hex.length / 2) { i ->
            expected.hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return MessageDigest.isEqual(bytes, digest.digest())
    }

    /**
     * RFC 9530: Repr-Digest is whole-representation even on 206; Content-Digest on 206 is not.
     * Legacy Digest is considered only for a complete 200. Unsupported algorithms are optional.
     * A malformed or contradictory advertised supported checksum cannot silently downgrade.
     */
    private fun chooseDigest(
        repr: String?, content: String?, legacy: String?, remembered: Digest?,
    ): Digest? {
        val known = linkedMapOf<String, Digest>()
        fun add(value: Digest) {
            val before = known.putIfAbsent(value.algorithm, value)
            require(before == null || before == value) { "Conflicting response digests" }
        }
        if (remembered != null) {
            require(storedDigest(remembered.algorithm, remembered.hex) != null) { "Invalid stored digest" }
            add(remembered)
        }
        parseDigests(repr, legacy = false).forEach(::add)
        parseDigests(content, legacy = false).forEach(::add)
        parseDigests(legacy, legacy = true).forEach(::add)
        return known["SHA-512"] ?: known["SHA-256"]
    }

    private fun parseDigests(field: String?, legacy: Boolean): List<Digest> {
        if (field == null) return emptyList()
        require(field.length <= MAX_DIGEST_HEADER &&
            field.none { it == '\r' || it == '\n' || it == '\u0000' }) {
            "Invalid response digest header"
        }
        return digestMembers(field).mapNotNull { member ->
            val key = member.takeWhile { it != '=' && it != ';' }.trim()
            val algorithm = key.uppercase(Locale.ROOT)
            val size = digestSize(algorithm)
            if (size == 0) return@mapNotNull null
            require('=' in member && (legacy || key == key.lowercase(Locale.ROOT))) { "Malformed checksum" }
            val wire = member.substringAfter('=').trim()
            val encoded = if (legacy) wire.removeSurrounding("\"") else {
                require(wire.startsWith(':')) { "Malformed structured checksum" }
                val close = wire.indexOf(':', 1)
                require(close > 1) { "Malformed structured checksum" }
                val extension = wire.substring(close + 1).trim()
                require(extension.isEmpty() || extension.startsWith(';')) { "Malformed checksum parameters" }
                wire.substring(1, close)
            }
            require(base64Chars.matches(encoded) && encoded.length <= 88) { "Malformed checksum bytes" }
            val bytes = try { Base64.getDecoder().decode(encoded) }
            catch (_: IllegalArgumentException) { throw IllegalArgumentException("Malformed checksum bytes") }
            require(bytes.size == size) { "Incorrect checksum length" }
            val normalized = Base64.getEncoder().withoutPadding().encodeToString(bytes)
            require(normalized == encoded.trimEnd('=')) { "Non-canonical checksum bytes" }
            Digest(algorithm, bytes.joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') })
        }
    }

    // Structured Fields parameters may contain quoted commas; do not split those into new members.
    private fun digestMembers(field: String): List<String> {
        val members = mutableListOf<String>()
        var start = 0
        var quoted = false
        var escaped = false
        field.forEachIndexed { index, c ->
            if (quoted) {
                if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') quoted = false
            } else if (c == '"') quoted = true
            else if (c == ',') {
                members.add(field.substring(start, index).trim())
                start = index + 1
            }
        }
        require(!quoted && !escaped) { "Unterminated digest parameter" }
        members.add(field.substring(start).trim())
        return members
    }
}
