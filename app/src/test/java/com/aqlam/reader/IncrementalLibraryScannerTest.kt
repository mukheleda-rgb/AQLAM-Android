package com.aqlam.reader

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class IncrementalLibraryScannerTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun unchangedParentsSkipRelistingButProbeNestedDirsAndFiles() = runBlocking {
        val base = temp.newFolder("library")
        val level = File(base, "shelf").apply { mkdir() }
        val nested = File(level, "series").apply { mkdir() }
        val first = File(nested, "first.epub").apply { writeText("book") }
        val removed = File(nested, "removed.epub").apply { writeText("old") }
        val clock = System.currentTimeMillis() + 600_000L
        val stable = clock - 60_000L
        for (folder in listOf(base, level, nested)) assertTrue(folder.setLastModified(stable))
        val reads = mutableListOf<String>()
        val scanner = IncrementalLibraryScanner({ clock }, { file ->
            reads += file.name
            file.listFiles()
        })
        suspend fun scan(force: Boolean = false) = scanner.scan(listOf(base), force) { it == "epub" }
        assertEquals(setOf("first.epub", "removed.epub"), scan().map { it.name }.toSet())
        assertEquals(3, reads.size)
        reads.clear()

        first.appendText(" changed in place")
        val changed = scan().first { it.name == first.name }
        assertEquals(first.length(), changed.size)
        assertTrue(reads.isEmpty())

        assertTrue(removed.delete())
        File(nested, "added.epub").writeText("new")
        assertTrue(nested.setLastModified(stable + 2_000L))
        assertEquals(setOf("first.epub", "added.epub"), scan().map { it.name }.toSet())
        assertEquals(listOf("series"), reads)
        assertEquals(stable, base.lastModified())
        assertEquals(stable, level.lastModified())
    }

    @Test fun forceReconcilesUnchangedTimestampsAndReadsOneRootOnce() = runBlocking {
        val base = temp.newFolder("manual")
        val clock = System.currentTimeMillis() + 600_000L
        val stable = clock - 60_000L
        assertTrue(base.setLastModified(stable))
        val scanner = IncrementalLibraryScanner({ clock })
        assertTrue(scanner.scan(listOf(base), false) { it == "epub" }.isEmpty())
        File(base, "manual.epub").writeText("new")
        assertTrue(base.setLastModified(stable))
        val forced = scanner.scan(listOf(base, base), true) { it == "epub" }
        assertEquals(listOf("manual.epub"), forced.map { it.name })
    }

    @Test fun hiddenAndAndroidDataAreExcludedButMediaAndVisibleBooksRemain() = runBlocking {
        val base = temp.newFolder("storage")
        listOf(".thumbnails", ".Trash", "Android/data", "Android/media", "visible").forEach { suffix ->
            val directory = File(base, suffix).apply { mkdirs() }
            File(directory, "book.epub").writeText(suffix)
        }
        File(base, ".hidden.epub").writeText("private")
        File(base, "not-a-book.txt").writeText("plain")
        val books = IncrementalLibraryScanner().scan(listOf(base), true) { it == "epub" }
        assertEquals(setOf(File(base,"visible/book.epub").canonicalPath,File(base,"Android/media/book.epub").canonicalPath),
            books.map { it.path }.toSet())
    }

    @Test fun unstableTimestampsAndTransientDirectoryErrorsAreRetried() = runBlocking {
        val base = temp.newFolder("retry")
        val book = File(base, "first.epub").apply { writeText("first") }
        val clock = System.currentTimeMillis() + 600_000L
        assertTrue(base.setLastModified(clock - 200L))
        var unreadable = false
        var errors = 0
        val scanner = IncrementalLibraryScanner({ clock }, { if (unreadable) null else it.listFiles() }, { _, _ -> errors++ })
        suspend fun scan() = scanner.scan(listOf(base), false) { it == "epub" }.map { it.name }.toSet()
        assertEquals(setOf(book.name), scan())
        File(base, "next.epub").writeText("next")
        assertTrue(base.setLastModified(clock - 200L))
        unreadable = true
        assertEquals(setOf(book.name), scan())
        assertEquals(1, errors)
        unreadable = false
        assertEquals(setOf(book.name, "next.epub"), scan())
    }

    @Test fun automaticScansAreThrottledButFirstAndForcedScansAreNot() {
        assertTrue(shouldStartLibraryScan(null, 0, false))
        assertFalse(shouldStartLibraryScan(1, LIBRARY_SCAN_INTERVAL_MS, false))
        assertTrue(shouldStartLibraryScan(1, LIBRARY_SCAN_INTERVAL_MS + 1, false))
        assertTrue(shouldStartLibraryScan(100, 101, true))
        assertTrue(shouldStartLibraryScan(100, 30, false))
    }
}
