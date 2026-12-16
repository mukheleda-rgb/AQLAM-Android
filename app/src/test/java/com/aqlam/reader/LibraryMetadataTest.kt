package com.aqlam.reader

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class LibraryMetadataTest {
    private val old = "/storage/books/A:B.txt"
    private val moved = "/storage/books/Renamed.txt"
    private val other = "/storage/books/Other.txt"
    private val digest = "sha256-v1:" + "1".repeat(64)

    private fun row(path: String, id: String = digest) = BookIdentityRecord(path, 12, 5, id)
    private fun candidate(path: String, size: Long = 12) = BookIdentityCandidate(path, size, 10)

    @Test fun onlyUnambiguousOneToOneMissingIdentityRelinks() {
        fun links(
            prior: List<BookIdentityRecord>, live: List<BookIdentityRecord>,
            candidates: List<BookIdentityCandidate>, protected: Set<String> = emptySet(), absent: Boolean = true,
        ) = BookIdentityPolicy.relinks(prior, live, candidates, protected) { absent }
        assertEquals(mapOf(old to moved), links(listOf(row(old)), listOf(row(moved)), listOf(candidate(moved))))
        assertTrue(links(listOf(row(old)), listOf(row(moved)), listOf(candidate(moved)), absent = false).isEmpty())
        assertTrue(links(listOf(row(old)), listOf(row(moved)), listOf(candidate(moved)), setOf(old)).isEmpty())
        assertTrue(
            links(listOf(row(old)), listOf(row(moved), row(other)),
                listOf(candidate(moved), candidate(other))).isEmpty()
        )
        assertTrue(links(listOf(row(old), row(other)), listOf(row(moved)), listOf(candidate(moved))).isEmpty())
        assertTrue(links(listOf(row(old)), listOf(row(moved)), listOf(candidate(moved), candidate(other))).isEmpty())
        assertEquals(
            mapOf(old to moved),
            links(listOf(row(old)), listOf(row(moved)), listOf(candidate(moved), candidate(other, 55)))
        )
    }

    @Test fun oneImportedMissingSourceCanMatchAnAlreadyFingerprintedLocalDestination() {
        val imported = row(old).copy(imported = true)
        val local = row(moved)
        val active = listOf(candidate(moved))
        assertEquals(
            mapOf(old to moved),
            BookIdentityPolicy.relinks(listOf(local, imported), listOf(local), active) { it == old }
        )
        assertTrue(BookIdentityPolicy.relinks(listOf(local, row(old)), listOf(local), active) { true }.isEmpty())
        assertTrue(
            BookIdentityPolicy.relinks(listOf(local, imported, row(other)), listOf(local), active) { true }.isEmpty()
        )
        assertTrue(
            BookIdentityPolicy.relinks(listOf(local, imported, row(other).copy(imported = true)),
                listOf(local), active) { true }.isEmpty()
        )
        assertTrue(
            BookIdentityPolicy.relinks(listOf(local, imported),
                listOf(local), active + candidate(other)) { true }.isEmpty()
        )
    }

    @Test fun relinkMovesListsAndStyleWithoutChangingUnrelatedSettingsOrOverwritingDestination() {
        val settings = mapOf(
            "favorites" to setOf(old, other),
            "recent" to JSONArray(listOf(old, moved, other)).toString(),
            "bookOrder:mine" to JSONArray(listOf(old, other)).toString(),
            "shelves" to """[{"id":"mine","name":"Books","paths":["$old","$other"],"shape":"stack"}]""",
            "title:$old" to "Source", "title:$moved" to "Destination",
            "readerStyle:$old" to "sepia", "reduceMotion" to true,
        )
        val updated = LibraryMetadata.updateBooks(settings, false, mapOf(old to moved))
        assertEquals(setOf(moved, other), updated["favorites"])
        assertEquals(
            listOf(moved, other),
            JSONArray(updated["recent"] as String).let { List(it.length()) { i -> it.getString(i) } }
        )
        assertEquals("Destination", updated["title:$moved"])
        assertEquals("Source", updated["title:$old"])
        assertEquals("sepia", updated["readerStyle:$moved"])
        assertFalse("readerStyle:$old" in updated)
        assertEquals(true, updated["reduceMotion"])
        assertEquals("stack", JSONArray(updated["shelves"] as String).getJSONObject(0).getString("shape"))
    }

    @Test fun readingMigrationMergesAnnotationsAndPreservesConflictingSourceNotes() {
        val state = mapOf(
            old to 5, "total:$old" to 20, "epubSyncFraction:$old" to .4f,
            "note:$old:4" to "source", "note:$moved:4" to "destination", "textNote:$old:20" to "page",
            "textPageMarks:$old" to """["20:0.0:1"]""", "textPageMarks:$moved" to """["30:0.2:2"]""",
            "passages:$old" to """[{"id":"a"},{"id":"c"}]""", "passages:$moved" to """[{"id":"b"}]""",
            "highlights:$old" to """{"x":1,"y":2}""", "highlights:$moved" to """{"x":3}""",
            "vertical" to true,
        )
        val result = LibraryMetadata.updateBooks(state, true, mapOf(old to moved))
        assertEquals(5, result[moved])
        assertEquals(20, result["total:$moved"])
        assertEquals("source", result["note:$old:4"])
        assertEquals("destination", result["note:$moved:4"])
        assertEquals("page", result["textNote:$moved:20"])
        assertEquals(2, JSONArray(result["textPageMarks:$moved"] as String).length())
        assertEquals(3, JSONArray(result["passages:$moved"] as String).length())
        assertFalse("passages:$old" in result)
        assertTrue("highlights:$old" in result)
        assertEquals(true, result["vertical"])
    }

    @Test fun removingBookAndShelfOnlyCleansTheirKnownMetadata() {
        val book = LibraryMetadata.updateBooks(
            mapOf("textNote:$old:40" to "gone", "textNote:$other:20" to "keep", "readerFont" to 20f),
            true, remove = setOf(old)
        )
        assertEquals(mapOf("textNote:$other:20" to "keep", "readerFont" to 20f), book)
        val shelf = LibraryMetadata.updateShelf(mapOf(
            "sort:mine" to 2, "desc:mine" to true, "bookOrder:mine" to "[]", "manualBookOrder:mine" to true,
            "sort:theirs" to 1, "shelfOrder" to """["mine","theirs"]""", "favoriteShelf" to "mine",
            "shelves" to """[{"id":"mine","name":"One","paths":["$old"]},""" +
                """{"id":"theirs","name":"Two","paths":["$other"]}]""",
            "favorites" to setOf(old),
        ), "mine")
        assertFalse("sort:mine" in shelf)
        assertFalse("manualBookOrder:mine" in shelf)
        assertEquals("", shelf["favoriteShelf"])
        assertEquals("""["theirs"]""", shelf["shelfOrder"])
        assertEquals(setOf(old), shelf["favorites"])
        assertEquals(1, shelf["sort:theirs"])
        assertEquals("theirs", JSONArray(shelf["shelves"] as String).getJSONObject(0).getString("id"))
    }

    @Test fun importedIdentityValidationAndMergePreserveExistingPathAssociation() {
        val base = """[{"path":"$old","size":55,"modified":5,"contentId":"$digest"}]"""
        val otherDigest = "sha256-v1:" + "2".repeat(64)
        val merged = BookIdentityRegistry.mergeImportedEntries(base, mapOf(old to otherDigest, moved to otherDigest))
        BookIdentityRegistry.validatePreferences(mapOf("entries" to merged))
        val arr = JSONArray(merged)
        assertEquals(2, arr.length())
        assertEquals(digest, arr.getJSONObject(0).getString("contentId"))
        assertEquals(55, arr.getJSONObject(0).getInt("size"))
        assertEquals(otherDigest, arr.getJSONObject(1).getString("contentId"))
        assertTrue(arr.getJSONObject(1).getBoolean("imported"))
        assertThrows(RuntimeException::class.java) {
            BookIdentityRegistry.validatePreferences(mapOf("entries" to "[]suffix"))
        }
        assertThrows(RuntimeException::class.java) {
            BookIdentityRegistry.mergeImportedEntries(base, mapOf(moved to "wrong"))
        }
    }
}
