package com.aqlam.reader

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BookTrashTest {
    @get:Rule val tmp = TemporaryFolder()
    private var clock = 1_700_000_000_000L
    private fun book() = File(tmp.newFolder(), "example.epub").apply { writeText("book bytes") }

    @Test fun roundTripRestoresOriginalLocationAndContent() {
        val original = book()
        val trash = BookTrash(tmp.newFolder(), tmp.newFolder(), { clock })
        val entry = trash.put(original)!!
        assertFalse(original.exists())
        assertEquals(listOf(entry), trash.list())
        assertEquals(original, trash.restore(entry.id)?.restoredFile)
        assertEquals("book bytes", original.readText())
        assertTrue(trash.list().isEmpty())
    }

    @Test fun occupiedOriginalAndFallbackAreNeverOverwritten() {
        val original = book()
        val library = tmp.newFolder()
        val trash = BookTrash(tmp.newFolder(), library, { clock })
        val entry = trash.put(original)!!
        original.writeText("replacement")
        File(library, original.name).writeText("existing internal")
        val result = trash.restore(entry.id)!!
        assertEquals("replacement", original.readText())
        assertEquals("existing internal", File(library, original.name).readText())
        assertEquals("example (1).epub", result.restoredFile.name)
        assertEquals("book bytes", result.restoredFile.readText())
    }

    @Test fun failedStagingAndSymbolsLeaveSourceIntact() {
        val original = book()
        val blocked = tmp.newFile()
        val trash = BookTrash(blocked, tmp.newFolder(), { clock })
        assertNull(trash.put(original))
        assertEquals("book bytes", original.readText())
        val link = File(tmp.newFolder(), "symlink.epub")
        Files.createSymbolicLink(link.toPath(), original.toPath())
        assertNull(BookTrash(tmp.newFolder(), tmp.newFolder(), { clock }).put(link))
        assertTrue(original.exists())
    }

    @Test fun expiryAffectsOnlyPrivatePayloadAndRejectsTraversal() {
        val original = book()
        val trash = BookTrash(tmp.newFolder(), tmp.newFolder(), { clock })
        val entry = trash.put(original)!!
        original.writeText("new content")
        assertNull(trash.remove("../example"))
        clock += BOOK_TRASH_RETENTION_MS - 1
        assertTrue(trash.removeExpired().isEmpty())
        clock++
        assertEquals(listOf(entry), trash.removeExpired())
        assertEquals("new content", original.readText())
        assertTrue(trash.list().isEmpty())
    }

    @Test fun metadataFailureKeepsExpiryRecordAndExpiredCopiesCannotRestore() {
        val original = book()
        val trash = BookTrash(tmp.newFolder(), tmp.newFolder(), { clock })
        val entry = trash.put(original)!!
        clock += BOOK_TRASH_RETENTION_MS
        assertNull(trash.restore(entry.id))
        try {
            trash.expireWithMetadata { throw IllegalStateException("failed metadata commit") }
            fail("Expiry must retry after a failed metadata commit")
        } catch (_: IllegalStateException) { }
        assertEquals(listOf(entry), trash.list())
        assertEquals(listOf(entry), trash.expireWithMetadata { assertEquals(setOf(original.absolutePath), it) })
        assertTrue(trash.list().isEmpty())
    }

    @Test fun newerCopyRetainsPathMetadataDuringOldCopyExpiry() {
        val original = book()
        val trash = BookTrash(tmp.newFolder(), tmp.newFolder(), { clock })
        val old = trash.put(original)!!
        clock++
        original.writeText("new bytes")
        val newer = trash.put(original)!!
        clock += BOOK_TRASH_RETENTION_MS - 1
        assertEquals(listOf(old), trash.expireWithMetadata { fail("Newer trash copy still owns the metadata") })
        assertEquals(listOf(newer), trash.list())
    }
}
