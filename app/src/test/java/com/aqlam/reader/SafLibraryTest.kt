package com.aqlam.reader

import java.nio.file.FileAlreadyExistsException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SafLibraryTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun onlySafeRecognizedFilesCanBecomePrivateBooks() {
        assertEquals("Arabic رواية.EPUB", SafLibraryPolicy.safeFileName("Arabic رواية.EPUB"))
        assertEquals("Guide.djv", SafLibraryPolicy.safeFileName("Guide.djv"))
        assertNull(SafLibraryPolicy.safeFileName(".private.epub"))
        assertNull(SafLibraryPolicy.safeFileName("../outside.epub"))
        assertNull(SafLibraryPolicy.safeFileName("directory\\file.epub"))
        assertNull(SafLibraryPolicy.safeFileName("control\u0000.epub"))
        assertNull(SafLibraryPolicy.safeFileName("macro.apk"))
        assertNull(SafLibraryPolicy.safeFileName("a".repeat(4_097) + ".epub"))
        val shortened = SafLibraryPolicy.safeFileName("a".repeat(64) + "🙂.epub")
        assertEquals("a".repeat(64) + ".epub", shortened)
    }

    @Test fun unchangedAndDeletedCopiesAreNotImportedAgain() {
        val original = SafDocumentVersion(64L, 100L)
        val updated = SafDocumentVersion(64L, 150L)
        assertFalse(SafLibraryPolicy.shouldRead(original, original, true, 0, 1_000_000, false))
        assertTrue(SafLibraryPolicy.shouldRead(original, updated, true, 0, 1_000_000, false))
        assertFalse(SafLibraryPolicy.shouldRead(original, updated, false, 0, 1_000_000, true))
        assertTrue(SafLibraryPolicy.shouldRead(null, updated, false, 0, 1_000_000, false))
    }

    @Test fun unknownProviderVersionsAreReconciledWithinARefreshWindow() {
        val unknown = SafDocumentVersion(-1L, 0)
        val period = SafLibraryPolicy.UNKNOWN_REFRESH_MS
        assertFalse(SafLibraryPolicy.shouldRead(unknown, unknown, true, 500, period, false))
        assertTrue(SafLibraryPolicy.shouldRead(unknown, unknown, true, 500, period + 500, false))
        assertTrue(SafLibraryPolicy.shouldRead(unknown, unknown, true, 500, 700, true))
        assertFalse(SafLibraryPolicy.shouldRead(null, SafDocumentVersion(0, 0), false, 0, 700, true))
        val tooLarge = SafDocumentVersion(SafLibraryPolicy.MAX_FILE_BYTES + 1, 0)
        assertFalse(SafLibraryPolicy.shouldRead(null, tooLarge, false, 0, 700, true))
    }

    @Test fun firstPublicationDoesNotOverwriteAnExistingLocalCopy() {
        val staged = folder.newFile("copy.part").apply { writeText("fresh") }
        val existing = folder.newFile("copy.epub").apply { writeText("older") }
        assertThrows(FileAlreadyExistsException::class.java) {
            SafLibraryPolicy.publish(staged, existing, replace = false)
        }
        assertEquals("older", existing.readText())
        assertEquals("fresh", staged.readText())
        SafLibraryPolicy.publish(staged, existing, replace = true)
        assertEquals("fresh", existing.readText())
        assertFalse(staged.exists())
    }

    @Test fun privateBookCanBePublishedAndStageUnlinkedWithoutLosingBytes() {
        val staged = folder.newFile("book.part").apply { writeText("content") }
        val destination = java.io.File(folder.root, "book.epub")
        SafLibraryPolicy.publish(staged, destination, replace = false)
        assertTrue(staged.delete())
        assertEquals("content", destination.readText())
    }
}
