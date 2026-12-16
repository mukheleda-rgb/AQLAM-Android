package com.aqlam.reader

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AqlamRepositoriesTest {
    @Test fun latestFacadeUsesBackingAndroidGroupsAndKeysWithoutMigration() {
        val settings = MemoryPreferences(mutableMapOf("theme" to 7, "untouched" to true))
        val uri = "content://com.example/document/primary%3Aأقلام.epub"
        val reading = MemoryPreferences(mutableMapOf(uri to 12, "total:$uri" to 55, "notes:$uri" to "keep"))
        val stats = MemoryPreferences(mutableMapOf("goal" to 30))
        val identity = MemoryPreferences(mutableMapOf("entries" to "[]"))
        val stores = mapOf("mira" to settings, "reading" to reading, "reading_stats" to stats)
        val opened = mutableListOf<String>()
        val facade = AqlamRepositories { group ->
            opened += group
            (if (group == "book_identity_v1") identity else stores.getValue(group)).prefs
        }
        assertTrue(opened.isEmpty())
        assertSame(settings.prefs, facade.settings)
        assertSame(reading.prefs, facade.reading)
        assertSame(stats.prefs, facade.statistics)
        assertSame(identity.prefs, facade.backupGroup("book_identity_v1"))
        assertEquals(listOf("mira", "reading", "reading_stats", "book_identity_v1"), opened)
        assertEquals(LegacyBookProgress(12, 55), facade.books.progress(uri))
        assertEquals(LegacyBookProgress(0, 0), facade.books.progress("/missing"))
        facade.books.saveFavorites(linkedSetOf(uri))
        facade.books.saveRecent(listOf(uri, "/legacy/كتاب.epub"))
        facade.books.saveShelfOrder(listOf("s1", "s0"))
        facade.books.saveFavoriteShelf("s1")
        assertEquals(setOf(uri), settings.values["favorites"])
        assertEquals("s1", settings.values["favoriteShelf"])
        assertEquals(listOf("s1", "s0"), facade.books.shelfOrder())
        assertEquals(listOf(uri, "/legacy/كتاب.epub"), facade.books.recent())
        assertEquals("keep", reading.values["notes:$uri"])
        assertEquals(true, settings.values["untouched"])
        assertEquals(7, settings.values["theme"])
    }

    @Test fun shelfRoundTripPreservesUrisOrderingDuplicatesAndUnknownFields() {
        val old = """[{"id":"1","name":"أ","paths":["content://foo/%2F"],"future":{"rank":8}}]"""
        val settings = MemoryPreferences(mutableMapOf("shelves" to old, "futureSetting" to "keep"))
        val books = AqlamBookMetadata(settings.prefs, MemoryPreferences().prefs)
        val original = books.loadShelves().single()
        val edited = listOf(Shelf("new", "New", emptyList()), original.copy(paths = original.paths + original.paths))
        assertTrue(books.saveShelves(edited))
        assertEquals(edited, books.loadShelves())
        val rows = JSONArray(settings.values["shelves"] as String)
        assertEquals(8, rows.getJSONObject(1).getJSONObject("future").getInt("rank"))
        assertEquals("keep", settings.values["futureSetting"])
    }

    @Test fun corruptLegacyShelvesAreNotOverwrittenByAnEmptyUiSnapshot() {
        val settings = MemoryPreferences(mutableMapOf("shelves" to """[{"id":"broken"}]"""))
        val books = AqlamBookMetadata(settings.prefs, MemoryPreferences().prefs)
        assertTrue(books.loadShelves().isEmpty())
        assertFalse(books.saveShelves(emptyList()))
        assertEquals("""[{"id":"broken"}]""", settings.values["shelves"])
    }

    private class MemoryPreferences(val values: MutableMap<String, Any?> = mutableMapOf()) {
        private val editor = proxy(SharedPreferences.Editor::class.java) { self, method, args ->
            when (method) {
                "putString", "putStringSet" -> {
                    values[args[0] as String] = args[1]
                    self
                }
                "apply" -> null
                else -> error("Unexpected editor operation: $method")
            }
        }

        val prefs = proxy(SharedPreferences::class.java) { _, method, args ->
            when (method) {
                "getString", "getStringSet", "getInt" -> values[args[0]] ?: args[1]
                "edit" -> editor
                else -> error("Unexpected preference operation: $method")
            }
        }
    }

    private companion object {
        private fun <T> proxy(type: Class<T>, handler: (Any, String, Array<Any?>) -> Any?): T =
            type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, args ->
                handler(self, method.name, args ?: emptyArray())
            })
    }
}
