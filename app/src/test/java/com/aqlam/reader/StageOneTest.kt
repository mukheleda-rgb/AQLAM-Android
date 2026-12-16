package com.aqlam.reader

import android.content.SharedPreferences
import java.io.ByteArrayInputStream
import java.lang.reflect.Proxy
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class StageOneTest {
    @Test
    fun readsAllPartialChunks() {
        val data = "نسخة احتياطية كاملة".toByteArray()
        val stream = object : ByteArrayInputStream(data) {
            override fun read(b: ByteArray, off: Int, len: Int): Int =
                super.read(b, off, minOf(2, len))
        }
        assertArrayEquals(data, StageOneLogic.readBytes(stream, data.size))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOversizedInput() {
        StageOneLogic.readBytes(ByteArrayInputStream(ByteArray(11)), 10)
    }

    @Test
    fun checksumAndPhotoSampling() {
        val hash = StageOneLogic.sha256(ByteArrayInputStream("abc".toByteArray()))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", hash)
        assertEquals(1, StageOneLogic.sampleSize(2000, 1500))
        assertEquals(2, StageOneLogic.sampleSize(4000, 3000))
        assertEquals(4, StageOneLogic.sampleSize(9000, 6000))
    }

    @Test
    fun pageMarkKeepsOwnColor() {
        val mark = PageMark.decode("5:0.5", 2)
        assertEquals(PageMark(5, 0.5f, 2), mark)
        assertEquals(mark, PageMark.decode(mark.encode(), 0))
    }

    @Test
    fun idleReadingDoesNotCount() {
        assertFalse(StageOneLogic.recentlyActive(500, null))
        assertTrue(StageOneLogic.recentlyActive(120_100, 100))
        assertFalse(StageOneLogic.recentlyActive(120_101, 100))
        assertFalse(StageOneLogic.recentlyActive(99, 100))
    }

    @Test
    fun readsArabicRtf() {
        val rtf = "{\\rtf1\\ansi\\ansicpg1256 \\'d3\\'e1\\'c7\\'e3\\par \\u1575?\\u1604?}"
        assertEquals("سلام\nال", RtfText.read(rtf.byteInputStream(), 100))
    }

    @Test
    fun skipsRtfDestinations() {
        val rtf = "{\\rtf1{\\fonttbl{\\f0 Arial;}}Hello{\\*\\unknown hidden} world}"
        assertEquals("Hello world", RtfText.read(rtf.byteInputStream(), 100))
    }

    @Test
    fun utf8Validation() {
        val phrase = "كتاب عربي"
        assertEquals(phrase, StageOneLogic.strictUtf8(phrase.toByteArray()))
        try {
            StageOneLogic.strictUtf8(byteArrayOf(0xFF.toByte()))
            fail("Invalid UTF-8 accepted")
        } catch (_: java.nio.charset.CharacterCodingException) {
            // Expected.
        }
    }

    @Test
    fun readsUtf8AndWindows1256Txt() = runBlocking {
        val file = File.createTempFile("aqlam-test-", ".txt")
        try {
            val phrase = "سلام عالم"
            file.writeText(phrase, Charsets.UTF_8)
            assertEquals(phrase, LargeText.readTxt(file) { _, _ -> })
            file.writeText(phrase, java.nio.charset.Charset.forName("windows-1256"))
            assertEquals(phrase, LargeText.readTxt(file) { _, _ -> })
        } finally {
            file.delete()
        }
    }

    @Test
    fun validBackupAndInvalidNestedType() {
        val json = """{"version":1,"shelves":[],"favorites":["/book"],"recent":[],
            "favoriteShelf":"","reading":{"book":{"type":"i","value":5}}}""".trimIndent()
        val payload = BackupRestore.parse(json)
        assertEquals(5, payload.reading["book"])
        assertEquals(setOf("/book"), payload.settings["favorites"])
        try {
            BackupRestore.parse(json.replace("\"value\":5", "\"value\":\"bad\""))
            fail("Invalid backup accepted")
        } catch (_: IllegalStateException) {
            // Expected.
        }
    }

    private fun backup(settings: String = "{}", reading: String = "{}"): String =
        """{"version":1,"shelves":[],"favorites":[],"recent":[],"settings":$settings,"reading":$reading}"""

    @Test
    fun rejectsWrongSettingsTypeEvenOnCleanInstall() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupRestore.parse(backup("""{"theme":{"type":"s","value":"blue"}}"""))
        }
    }

    @Test
    fun rejectsBrokenNestedReadingAndOrder() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupRestore.parse(backup(reading = """{"marks:/book":"[\"5:0.5:9\"]"}"""))
        }
        assertThrows(IllegalStateException::class.java) {
            BackupRestore.parse(backup("""{"homeOrder":"[7]"}"""))
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupRestore.parse(backup(reading = """{"effect":99}"""))
        }
    }

    @Test
    fun acceptsLegacyAndTypedBackupWithoutChangingAnnotationValues() {
        val payload = BackupRestore.parse(
            backup(
                settings = """{"bgDim":1,"fontChoice":{"type":"i","value":5},"shelfOrder":"[\"shelf1\"]"}""",
                reading = """{"/book":3,"marks:/book":"[\"5:0.5\",\"5:0.7:2\"]",
                    "markColor":1,"note:/book:3":"ملاحظة"}""".trimIndent()
            )
        )
        assertEquals(1f, payload.settings["bgDim"])
        assertEquals(5, payload.settings["fontChoice"])
        assertEquals("[\"shelf1\"]", payload.settings["shelfOrder"])
        assertEquals(3, payload.reading["/book"])
        assertEquals("[\"5:0.5\",\"5:0.7:2\"]", payload.reading["marks:/book"])
        assertEquals("ملاحظة", payload.reading["note:/book:3"])
    }

    @Test
    fun validatesAllPreferenceStoresBeforeFirstWrite() {
        var writes = 0
        fun preferences(values: Map<String, Any>): SharedPreferences {
            val type = SharedPreferences::class.java
            return type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ ->
                when (method.name) {
                    "getAll" -> values
                    "edit" -> {
                        writes++
                        error("Unexpected write")
                    }
                    else -> error("Unexpected call: ${method.name}")
                }
            })
        }
        val payload = BackupRestore.parse(backup("""{"legacy":"text"}""", """{"/book":3}"""))
        assertThrows(IllegalArgumentException::class.java) {
            BackupRestore.apply(
                payload,
                preferences(mapOf("/book" to 1)),
                preferences(emptyMap()),
                preferences(mapOf("legacy" to false))
            )
        }
        assertEquals(0, writes)
    }
}
