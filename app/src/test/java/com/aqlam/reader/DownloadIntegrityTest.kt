package com.aqlam.reader

import java.io.File
import java.security.MessageDigest
import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class DownloadIntegrityTest {
    private val etag = "\"rev-one\""
    private val limit = 1_000L

    private fun hash(algorithm: String, input: String): ByteArray =
        MessageDigest.getInstance(algorithm).digest(input.toByteArray())

    private fun checksum(algorithm: String, input: String, structured: Boolean = true): String {
        val b64 = Base64.getEncoder().encodeToString(hash(algorithm, input))
        val key = algorithm.lowercase()
        return if (structured) "$key=:$b64:" else "$key=$b64"
    }

    @Test fun strictRangesHaveExactStartEndTotalLengthAndMatchingValidator() {
        val accepted = DownloadIntegrity.inspect(
            206, 25L, limit, "75", "bytes 25-99/100", etag, previousValidator = etag, previousTotal = 100L,
        ) as DownloadDecision.Accept
        assertEquals(25L, accepted.offset)
        assertEquals(75L, accepted.transferLength)
        assertEquals(100L, accepted.totalLength)
        assertTrue(DownloadIntegrity.validTransfer(accepted, 75L, 100L))
        for (range in listOf(
            "bytes 024-99/100", "bytes 25-98/100", "bytes 25-100/100",
            "bytes 25-99/*", "bytes 25-99/100x", "bytes 25-99/100, bytes 25-99/100",
            "bytes 25-9999/10000", "bytes 25-99/9999999999999999999",
        )) assertTrue(DownloadIntegrity.inspect(206, 25L, limit, "75", range, etag,
            previousValidator = etag) is DownloadDecision.Reject)
        assertTrue(DownloadIntegrity.inspect(206, 25L, limit, "74", "bytes 25-99/100", etag,
            previousValidator = etag) is DownloadDecision.Reject)
        assertEquals(DownloadDecision.Restart, DownloadIntegrity.inspect(206, 25L, limit,
            contentRange = "bytes 25-99/100", etag = "\"rev-two\"", previousValidator = etag))
        assertEquals(DownloadDecision.Restart, DownloadIntegrity.inspect(206, 25L, limit,
            contentRange = "bytes 25-99/100", etag = etag, previousValidator = etag, previousTotal = 115L))
        assertTrue(DownloadIntegrity.inspect(206, 0L, limit, "100", "bytes 0-99/100", etag)
            is DownloadDecision.Reject)
    }

    @Test fun fullBodyAfterIgnoredRangeStartsAtZeroAndDoesNotReuseOldChecksum() {
        val old = DownloadIntegrity.inspect(200, 0L, limit, reprDigest = checksum("SHA-256", "old"))
            as DownloadDecision.Accept
        val fresh = DownloadIntegrity.inspect(200, 90L, limit, "100", etag = "\"rev-two\"",
            previousValidator = etag, previousDigest = old.digest) as DownloadDecision.Accept
        assertEquals(0L, fresh.offset)
        assertNull(fresh.digest)
        assertEquals("\"rev-two\"", fresh.validator)
        assertTrue(DownloadIntegrity.validTransfer(fresh, 100L, 100L))
        assertFalse(DownloadIntegrity.validTransfer(fresh, 99L, 99L))
        assertFalse(DownloadIntegrity.validTransfer(fresh, 100L, 190L))
    }

    @Test fun unknownFullLengthAllowsBoundedNonemptyStreamButBadLengthAndEncodingFail() {
        val unknown = DownloadIntegrity.inspect(200, 0L, limit) as DownloadDecision.Accept
        assertNull(unknown.transferLength)
        assertTrue(DownloadIntegrity.validTransfer(unknown, limit, limit))
        assertFalse(DownloadIntegrity.validTransfer(unknown, 0L, 0L))
        assertFalse(DownloadIntegrity.validTransfer(unknown, limit + 1, limit + 1))
        listOf("0", "-1", "1001", "+10", "5x", "5, 5", "9999999999999999999").forEach { len ->
            assertTrue(DownloadIntegrity.inspect(200, 0L, limit, len) is DownloadDecision.Reject)
        }
        assertTrue(DownloadIntegrity.inspect(200, 0L, limit, contentRange = "bytes 0-9/10")
            is DownloadDecision.Reject)
        assertTrue(DownloadIntegrity.inspect(200, 0L, limit, contentEncoding = "gzip") is DownloadDecision.Reject)
    }

    @Test fun transientStatusRetriesAreBoundedAnd416RestartsOnlyAResume() {
        for (status in listOf(408, 429, 500, 502, 503, 599)) {
            assertEquals(DownloadDecision.Retry, DownloadIntegrity.inspect(status, 0L, limit))
        }
        for (status in listOf(204, 301, 400, 401, 403, 404, 410, 422, 451)) {
            assertTrue(DownloadIntegrity.inspect(status, 0L, limit) is DownloadDecision.Reject)
        }
        assertEquals(DownloadDecision.Restart, DownloadIntegrity.inspect(416, 25L, limit))
        assertTrue(DownloadIntegrity.inspect(416, 0L, limit) is DownloadDecision.Reject)
        assertTrue(DownloadIntegrity.canRetry(2))
        assertFalse(DownloadIntegrity.canRetry(3))
        assertFalse(DownloadIntegrity.canRetry(-1))
    }

    @Test fun onlyStrongEntityTagOrProvedHttpDateMayBeStoredAsValidator() {
        val modified = "Sun, 06 Nov 1994 08:49:37 GMT"
        val date = "Sun, 06 Nov 1994 08:50:37 GMT"
        assertEquals(etag, DownloadIntegrity.validatorFor(etag, null))
        assertNull(DownloadIntegrity.validatorFor("W/$etag", modified, date))
        assertNull(DownloadIntegrity.validatorFor("unsafe" + '\r', modified, date))
        assertNull(DownloadIntegrity.validatorFor(null, modified))
        assertNull(DownloadIntegrity.validatorFor(null, modified, "Sun, 06 Nov 1994 08:50:36 GMT"))
        assertEquals(modified, DownloadIntegrity.validatorFor(null, modified, date))
        assertTrue(DownloadIntegrity.canResume(modified))
        assertFalse(DownloadIntegrity.canResume("W/$etag"))
        assertTrue(DownloadIntegrity.inspect(206, 6L, limit, "4", "bytes 6-9/10", lastModified = modified,
            previousValidator = modified) is DownloadDecision.Accept)
    }

    @Test fun partialBodyVerifiesRepresentationButNeverUsesTransferredContentOrLegacyDigest() {
        val whole = checksum("SHA-256", "abcdefghij")
        val segment = checksum("SHA-512", "ghij")
        val accepted = DownloadIntegrity.inspect(206, 6L, limit, "4", "bytes 6-9/10", etag,
            previousValidator = etag, reprDigest = whole, contentDigest = segment, legacyDigest = segment)
            as DownloadDecision.Accept
        assertEquals("SHA-256", accepted.digest!!.algorithm)
        val noWhole = DownloadIntegrity.inspect(206, 6L, limit, "4", "bytes 6-9/10", etag,
            previousValidator = etag, contentDigest = segment, legacyDigest = segment) as DownloadDecision.Accept
        assertNull(noWhole.digest)
        val remembered = DownloadIntegrity.inspect(206, 6L, limit, "4", "bytes 6-9/10", etag,
            previousValidator = etag, previousDigest = accepted.digest) as DownloadDecision.Accept
        assertEquals(accepted.digest, remembered.digest)
        assertTrue(DownloadIntegrity.inspect(206, 6L, limit, "4", "bytes 6-9/10", etag,
            previousValidator = etag, reprDigest = checksum("SHA-256", "changed"),
            previousDigest = accepted.digest) is DownloadDecision.Reject)
    }

    @Test fun fullDigestChecksMultipleFieldsAndKeepsStrongestWithoutDowngradingErrors() {
        val sha256 = checksum("SHA-256", "payload")
        val sha512 = checksum("SHA-512", "payload")
        val both = DownloadIntegrity.inspect(200, 0L, limit,
            reprDigest = sha256 + ";note=\"quoted, comma\"", contentDigest = sha512,
            legacyDigest = checksum("SHA-256", "payload", false)) as DownloadDecision.Accept
        assertEquals("SHA-512", both.digest!!.algorithm)
        assertTrue(DownloadIntegrity.inspect(200, 0L, limit,
            reprDigest = "sha-512=:bad:", contentDigest = sha256) is DownloadDecision.Reject)
        assertTrue(DownloadIntegrity.inspect(200, 0L, limit,
            reprDigest = sha256, contentDigest = checksum("SHA-256", "wrong")) is DownloadDecision.Reject)
        val legacy = DownloadIntegrity.inspect(200, 0L, limit,
            legacyDigest = checksum("SHA-256", "payload", false)) as DownloadDecision.Accept
        assertEquals("SHA-256", legacy.digest!!.algorithm)
        val unknown = DownloadIntegrity.inspect(200, 0L, limit, legacyDigest = "md5=ab") as DownloadDecision.Accept
        assertNull(unknown.digest)
    }

    @Test fun streamingHashChecksWholeFileMismatchAndCancellation() {
        val data = File.createTempFile("aqlam-digest-", ".tmp")
        try {
            data.writeText("payload")
            val expected = (DownloadIntegrity.inspect(200, 0L, limit,
                reprDigest = checksum("SHA-512", "payload")) as DownloadDecision.Accept).digest!!
            assertEquals(expected, DownloadIntegrity.storedDigest(expected.algorithm, expected.hex))
            assertNull(DownloadIntegrity.storedDigest("SHA-512", "bad"))
            assertTrue(DownloadIntegrity.verifyDigest(data, expected))
            assertThrows(java.util.concurrent.CancellationException::class.java) {
                DownloadIntegrity.verifyDigest(data, expected) { throw java.util.concurrent.CancellationException() }
            }
            data.appendText("tampered")
            assertFalse(DownloadIntegrity.verifyDigest(data, expected))
        } finally { data.delete() }
    }
}
