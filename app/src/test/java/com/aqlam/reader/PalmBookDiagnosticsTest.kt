package com.aqlam.reader

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PalmBookDiagnosticsTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private fun book(
        name: String,
        version: Int = 6,
        compression: Int = 1,
        encryption: Int = 0,
        record: ByteArray = "Legacy text".toByteArray(),
        declaredLength: Int = record.size,
        extras: List<ByteArray> = emptyList(),
    ): File {
        val header = ByteBuffer.allocate(40).order(ByteOrder.BIG_ENDIAN).apply {
            putShort(0, compression.toShort())
            putInt(4, declaredLength)
            putShort(8, 1)
            putShort(12, encryption.toShort())
            position(16)
            put("MOBI".toByteArray(Charsets.US_ASCII))
            putInt(20, 24)
            putInt(28, 65001)
            putInt(36, version)
        }.array()
        val records = listOf(header, record) + extras
        val first = 78 + records.size * 8
        val contents = ByteBuffer.allocate(first + records.sumOf { it.size }).order(ByteOrder.BIG_ENDIAN)
        contents.position(60)
        contents.put("BOOKMOBI".toByteArray(Charsets.US_ASCII))
        contents.putShort(76, records.size.toShort())
        contents.position(78)
        var offset = first
        records.forEach { bytes ->
            contents.putInt(offset).putInt(0)
            offset += bytes.size
        }
        records.forEach { contents.put(it) }
        return temporary.newFile(name).apply { writeBytes(contents.array()) }
    }

    private fun read(file: File, limit: Int = 1_000): PalmBook.Result =
        PalmBook.readResult(file, limit, render = { it })

    @Test fun readsLegacyMobiAndUnencryptedLegacyAzwDespiteFileSuffix() {
        assertEquals(PalmBook.Result.Text("Legacy text"), read(book("legacy.mobi")))
        assertEquals(PalmBook.Result.Text("Legacy text"), read(book("legacy.azw", version = 7)))
        assertEquals(PalmBook.Result.Text("Legacy text"), read(book("legacy.azw3", version = 7)))
    }

    @Test fun hybridKeepsFirstLegacyTextRecordsNotKf8Payload() {
        val secondHeader = ByteBuffer.allocate(40).apply { putInt(36, 8) }.array().also {
            "MOBI".toByteArray().copyInto(it, 16)
        }
        assertEquals(
            PalmBook.Result.Text("Legacy text"),
            read(book("hybrid.mobi", extras = listOf("BOUNDARY".toByteArray(), secondHeader, "KF8 text".toByteArray()))),
        )
    }

    @Test fun palmDocCompressionStillDecodes() {
        val compressed = byteArrayOf(5, 72, 101, 108, 108, 111, 0xd7.toByte())
        assertEquals(
            PalmBook.Result.Text("Hello W"),
            read(book("palmdoc.mobi", compression = 2, record = compressed, declaredLength = 7)),
        )
    }

    @Test fun identifiesUnsupportedContentByHeaderNotExtension() {
        assertEquals(PalmBook.Result.Failure(PalmBook.Problem.KF8), read(book("modern.mobi", version = 8)))
        assertEquals(PalmBook.Result.Failure(PalmBook.Problem.HUFF_CDIC), read(book("huff.azw", compression = 0x4448)))
        assertEquals(PalmBook.Result.Failure(PalmBook.Problem.ENCRYPTED), read(book("locked.azw", encryption = 2)))
        assertEquals(PalmBook.Result.Failure(PalmBook.Problem.ENCRYPTED), read(book("locked-modern.azw3", version = 8, encryption = 1)))
        assertEquals(PalmBook.Result.Failure(PalmBook.Problem.COMPRESSION), read(book("unknown.mobi", compression = 3)))
    }

    @Test fun malformedEmptyAndUnavailableFilesGetSeparateDiagnosticsWithoutCrashing() {
        val broken = temporary.newFile("bad.mobi").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val malformedCompressed = book("bad-compressed.mobi", compression = 2, record = byteArrayOf(0x80.toByte()))
        val empty = book("empty.mobi", record = "   ".toByteArray())
        assertEquals(PalmBook.Result.Failure(PalmBook.Problem.MALFORMED), read(broken))
        assertEquals(PalmBook.Result.Failure(PalmBook.Problem.MALFORMED), read(malformedCompressed))
        assertEquals(PalmBook.Result.Failure(PalmBook.Problem.EMPTY), read(empty))
        assertEquals(PalmBook.Result.Failure(PalmBook.Problem.IO), read(File(temporary.root, "absent.azw")))
    }

    @Test fun boundsTextAndReportsUnexpectedRenderingFailures() {
        val valid = book("bounded.mobi")
        assertEquals(PalmBook.Result.Text("Lega"), read(valid, 4))
        assertEquals(PalmBook.Result.Text("Legacy text"), read(valid, Int.MAX_VALUE))
        val unexpected = IllegalStateException("renderer unavailable")
        var reported: Exception? = null
        val result = PalmBook.readResult(valid, 10, render = { throw unexpected }, reportUnexpected = { reported = it })
        assertEquals(PalmBook.Result.Failure(PalmBook.Problem.UNEXPECTED), result)
        assertSame(unexpected, reported)
    }
}
