package com.aqlam.reader

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AqlamErrorLogTest {
    @get:Rule val folder = TemporaryFolder()
    private val now = Instant.parse("2026-12-10T20:30:40.001Z")

    @Test fun exportsUtcTimestampAndFixedCategoryWithoutThrowableDetails() {
        val log = AqlamErrorLog(folder.root, { now })
        val cause = FileNotFoundException("private/source.epub https://example.invalid/book")
        cause.initCause(IllegalStateException("Personal book text"))
        cause.stackTrace = arrayOf(StackTraceElement("PrivateClass", "privateMethod", "secret.kt", 12))
        assertTrue(log.record(AqlamErrorEvent.READER, cause))
        assertEquals(
            "AQLAM diagnostics v1 (UTC)\n2026-12-10T20:30:40.001Z\tREADER\tNOT_FOUND\n",
            exported(log),
        )
    }

    @Test fun rotatesChronologicallyAndBoundsBothSegments() {
        var stamp = now
        val limit = 120
        val log = AqlamErrorLog(folder.root, { stamp }, limit)
        repeat(8) {
            assertTrue(log.record(AqlamErrorEvent.IMPORT))
            stamp = stamp.plusSeconds(1)
        }
        val files = folder.root.listFiles()!!.toList()
        assertEquals(2, files.size)
        assertTrue(files.all { it.length() <= limit })
        val rows = exported(log).lineSequence().filter { '\t' in it }.toList()
        assertEquals((3L..7L).map { "${now.plusSeconds(it)}\tIMPORT\tNONE" }, rows)
    }

    @Test fun concurrentAppendsAcrossInstancesProduceCompleteRecords() {
        val executor = Executors.newFixedThreadPool(8)
        try {
            val tasks = (0 until 96).map { ix ->
                Callable {
                    AqlamErrorLog(folder.root, { now.plusSeconds(ix.toLong()) }).record(AqlamErrorEvent.DOWNLOAD)
                }
            }
            assertTrue(executor.invokeAll(tasks).all { it.get() })
            val rows = exported(AqlamErrorLog(folder.root)).lineSequence().filter { '\t' in it }.toList()
            assertEquals(96, rows.size)
            assertEquals(96, rows.toSet().size)
            assertTrue(rows.all { it.endsWith("\tDOWNLOAD\tNONE") })
        } finally {
            executor.shutdownNow()
        }
    }

    @Test fun partialOrMalformedRowsDoNotLeakOrPreventLaterRecords() {
        val log = AqlamErrorLog(folder.root, { now })
        val active = File(folder.root, "errors-current.log")
        active.writeText("private note\n2026-12-10T20:30:40.001Z\tREADER\tNOT_FO")
        val initial = exported(log)
        assertFalse(initial.contains("private note"))
        assertFalse(initial.contains("NOT_FOUND"))
        assertTrue(log.record(AqlamErrorEvent.SETTINGS, IllegalArgumentException("not logged")))
        val rows = exported(log).lineSequence().filter { '\t' in it }.toList()
        assertEquals(1, rows.size)
        assertEquals("2026-12-10T20:30:40.001Z\tSETTINGS\tINVALID_ARGUMENT", rows.last())
    }

    @Test fun storageFailureIsBestEffortWhileExportFailuresReachCaller() {
        val badDirectory = folder.newFile("not-a-directory")
        assertFalse(AqlamErrorLog(badDirectory).record(AqlamErrorEvent.SCAN))
        val log = AqlamErrorLog(folder.root)
        try {
            log.export(object : java.io.OutputStream() {
                override fun write(b: Int) { throw IOException("export destination failed") }
            })
            fail("Expected export failure")
        } catch (expected: IOException) {
            assertEquals("export destination failed", expected.message)
        }
    }

    private fun exported(log: AqlamErrorLog): String = ByteArrayOutputStream().also(log::export).toString("UTF-8")
}
