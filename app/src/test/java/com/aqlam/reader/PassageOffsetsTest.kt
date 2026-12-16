package com.aqlam.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class PassageOffsetsTest {
    private val legacy = Passage("legacy", 1, 4, 9, "كتاب!", 2)

    @Test fun old1600CharacterPageMigratesOnlyWhenQuoteMatchesAtOldLocation() {
        val canonical = " ".repeat(1604) + "كتاب!"
        val migrated = PassageOffsets.migrate(canonical, listOf(legacy)).single()
        assertEquals(1604, migrated.absoluteStart)
        assertEquals(1609, migrated.absoluteEnd)
        assertEquals(legacy, migrated.copy(absoluteStart = null, absoluteEnd = null))
        assertEquals(1604, PassageOffsets.verify(canonical, migrated))
    }

    @Test fun duplicateAtADifferentOffsetNeverRelocatesUnmatchedLegacyPassage() {
        val otherCopy = "كتاب!" + " ".repeat(1620)
        assertEquals(legacy, PassageOffsets.migrate(otherCopy, listOf(legacy)).single())
        assertNull(PassageOffsets.verify(otherCopy, legacy))
        assertEquals(
            listOf(legacy.copy(page = Int.MAX_VALUE)),
            PassageOffsets.migrate(otherCopy, listOf(legacy.copy(page = Int.MAX_VALUE))),
        )
    }

    @Test fun clipUnderRepaginationRetainsBothHalvesAndRejectsChangedCanonicalQuote() {
        val canonical = "zero Hello world!"
        val span = Passage("new", 0, 5, 16, "Hello world", 0, 5, 16)
        assertEquals(5 until 9, PassageOffsets.clip(canonical, canonical.substring(0, 9), 0, span))
        assertEquals(0 until 7, PassageOffsets.clip(canonical, canonical.substring(9), 9, span))
        assertNull(PassageOffsets.clip("zero Hello Word!", canonical.substring(0, 9), 0, span))
        assertNull(PassageOffsets.clip(canonical, "HeXXo world!", 5, span))
    }

    @Test fun selectionExpandsToCompleteUtf16SurrogatePair() {
        val text = "A🙂B"
        assertEquals(1 until 3, PassageOffsets.selection(text, 2, 3))
        assertEquals(1 until 3, PassageOffsets.selection(text, 1, 2))
        assertEquals(2 until 2, PassageOffsets.selection(text, 2, 2))
    }

    @Test fun backupAcceptsLegacyAndAnchoredEntriesButRejectsBadPairs() {
        val legacyJson = """[{"id":"p","page":1,"start":0,"end":4,"quote":"book","color":2}]"""
        val anchored = legacyJson.replace("\"color\":2", "\"color\":2,\"absoluteStart\":1600,\"absoluteEnd\":1604")
        val key = "passages:/books/a.txt"
        assertEquals(legacyJson, BackupPreferenceSchema.reading(mapOf(key to legacyJson))[key])
        assertEquals(anchored, BackupPreferenceSchema.reading(mapOf(key to anchored))[key])
        listOf(
            anchored.replace(",\"absoluteEnd\":1604", ""),
            anchored.replace("1604", "1605"),
            anchored.replace("1600", "-1"),
            anchored.replace("1600", "1600.5"),
        ).forEach { bad ->
            assertThrows(RuntimeException::class.java) { BackupPreferenceSchema.reading(mapOf(key to bad)) }
        }
    }

    @Test fun backupChecksTypeAndPositionForTextReaderState() {
        val path = "/books/A:B.txt"
        val good = mapOf(
            "textOffset:$path" to 12,
            "textNote:$path:12" to "note",
            "textNotesMigrated:$path" to true,
            "textPageMarks:$path" to """["12:0.4:2"]""",
            "textMarksMigrated:$path" to false,
        )
        assertEquals(good, BackupPreferenceSchema.reading(good))
        listOf(
            "textOffset:$path" to -1,
            "textNote:$path:unknown" to "note",
            "textNote:$path:12" to true,
            "textNotesMigrated:$path" to "true",
            "textPageMarks:$path" to """["-1:0.4:2"]""",
            "textMarksMigrated:$path" to 0,
        ).forEach { bad ->
            assertThrows(RuntimeException::class.java) { BackupPreferenceSchema.reading(mapOf(bad)) }
        }
    }
}
