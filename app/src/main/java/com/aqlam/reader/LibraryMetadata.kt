package com.aqlam.reader

import android.content.SharedPreferences
import android.util.Log
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

internal object LibraryMetadata {
    private val settingBookKeys = listOf("title:", "author:", "bookStyle:", "readerStyle:", "styleOverride:")
    private val readerBookKeys = listOf(
        "total:", "epubChapter:", "epubSyncChapter:", "epubSyncFraction:", "textOffset:",
        "richLayout:", "richScroll:",
        "marks:", "textPageMarks:", "highlights:", "highlight:", "passages:",
        "textNotesMigrated:", "textMarksMigrated:", "bookStyle:", "readerStyle:", "styleOverride:",
    )
    private val notes = listOf("note:", "textNote:")
    private val lock = Any()

    private fun report(message: String, error: Throwable) {
        runCatching { Log.w("AqlamIdentity", "$message (${error.javaClass.simpleName})") }
    }

    private inline fun <T> preserveInvalid(block: () -> T) =
        runCatching(block).onFailure { report("Could not parse library metadata; preserved the original", it) }

    private fun jsonArray(raw: Any?): JSONArray? =
        (raw as? String)?.let { preserveInvalid { JSONArray(it) }.getOrNull() }

    private fun paths(array: JSONArray): List<String> =
        List(array.length()) { index -> array.get(index) as? String ?: error("Expected path") }

    private fun migrateKey(key: String, source: String, target: String, reading: Boolean): String? {
        if (reading && key == source) return target
        val exact = if (reading) readerBookKeys else settingBookKeys
        exact.firstOrNull { key == it + source }?.let { return it + target }
        if (reading) notes.forEach { prefix ->
            val base = prefix + source + ":"
            if (key.startsWith(base) && (key.removePrefix(base).toIntOrNull() ?: -1) >= 0) {
                return prefix + target + ":" + key.removePrefix(base)
            }
        }
        return null
    }

    internal fun pathFromKey(key: String, reading: Boolean): String? {
        if (reading && key.startsWith('/')) return key
        val exact = if (reading) readerBookKeys else settingBookKeys
        exact.firstOrNull(key::startsWith)?.let { return key.removePrefix(it).takeIf(BookIdentityPolicy::validPath) }
        if (reading) notes.firstOrNull(key::startsWith)?.let { prefix ->
            val rest = key.removePrefix(prefix)
            if ((rest.substringAfterLast(':').toIntOrNull() ?: -1) < 0) return null
            return rest.substringBeforeLast(':', "").takeIf(BookIdentityPolicy::validPath)
        }
        return null
    }

    fun referencedPaths(mira: SharedPreferences, reading: SharedPreferences): Set<String> =
        referenced(mira.all, reading.all)

    internal fun referenced(mira: Map<String, *>, reading: Map<String, *>): Set<String> = buildSet {
        (mira["favorites"] as? Set<*>)?.filterIsInstance<String>()?.let(::addAll)
        mira.forEach { (key, value) ->
            pathFromKey(key, false)?.let(::add)
            if (key == "recent" || key.startsWith("bookOrder:")) {
                jsonArray(value)?.let { preserveInvalid { addAll(paths(it)) } }
            }
            if (key == "shelves") jsonArray(value)?.let { shelves ->
                preserveInvalid {
                    for (i in 0 until shelves.length()) addAll(paths(shelves.getJSONObject(i).getJSONArray("paths")))
                }
            }
        }
        reading.keys.forEach { pathFromKey(it, true)?.let(::add) }
    }.filterTo(HashSet(), BookIdentityPolicy::validPath)

    private data class Merge(val value: String, val allRetained: Boolean)

    private fun mergeCollections(key: String, current: Any, source: Any): Merge? {
        if (current !is String || source !is String) return null
        return preserveInvalid {
            when {
                key.startsWith("marks:") || key.startsWith("textPageMarks:") -> {
                    val seen = paths(JSONArray(current)).toMutableSet()
                    seen.addAll(paths(JSONArray(source)))
                    Merge(JSONArray(seen.toList()).toString(), true)
                }
                key.startsWith("passages:") -> {
                    val dst = JSONArray(current)
                    val currentById = (0 until dst.length()).associateBy { dst.getJSONObject(it).getString("id") }
                    val src = JSONArray(source)
                    var allRetained = true
                    for (i in 0 until src.length()) {
                        val old = src.getJSONObject(i)
                        val index = currentById[old.getString("id")]
                        if (index == null) dst.put(old) else {
                            val existing = dst.getJSONObject(index)
                            if (existing.toString() != old.toString()) allRetained = false
                        }
                    }
                    Merge(dst.toString(), allRetained)
                }
                key.startsWith("highlights:") -> {
                    val dst = JSONObject(current)
                    val src = JSONObject(source)
                    var allRetained = true
                    src.keys().forEach { phrase ->
                        val value = src.get(phrase)
                        if (!dst.has(phrase)) dst.put(phrase, value)
                        else if (dst.get(phrase) != value) allRetained = false
                    }
                    Merge(dst.toString(), allRetained)
                }
                else -> null
            }
        }.getOrNull()
    }

    internal fun updateBooks(
        values: Map<String, *>, reading: Boolean,
        links: Map<String, String> = emptyMap(), remove: Set<String> = emptySet(),
    ): Map<String, Any> {
        val output = nonnull(values).toMutableMap()
        for ((key, value) in nonnull(values)) {
            val source = pathFromKey(key, reading) ?: continue
            if (source in remove) {
                output.remove(key)
                continue
            }
            val target = links[source] ?: continue
            if (source == target) continue
            val newKey = migrateKey(key, source, target, reading) ?: continue
            val existing = output[newKey]
            if (existing == null || existing == value) {
                output[newKey] = value
                output.remove(key)
            } else if (reading) {
                mergeCollections(key, existing, value)?.let { merge ->
                    output[newKey] = merge.value
                    if (merge.allRetained) output.remove(key)
                }
            }
            // On a conflicting scalar or duplicate annotation preserve both source and destination.
        }
        if (reading) return output
        fun rewrite(list: List<String>) =
            list.asSequence().filterNot { it in remove }.map { links[it] ?: it }.distinct().toList()
        (values["favorites"] as? Set<*>)?.let { set ->
            if (set.all { it is String }) {
                val original = set.filterIsInstance<String>()
                val changed = rewrite(original).toSet()
                if (changed != set) output["favorites"] = changed
            }
        }
        values.forEach { (key, value) ->
            if (key == "recent" || key.startsWith("bookOrder:")) jsonArray(value)?.let { arr ->
                preserveInvalid {
                    val old = paths(arr)
                    val changed = rewrite(old)
                    if (changed != old) output[key] = JSONArray(changed).toString()
                }
            }
        }
        jsonArray(values["shelves"])?.let { array ->
            preserveInvalid {
                var changed = false
                for (i in 0 until array.length()) {
                    val row = array.getJSONObject(i)
                    val old = paths(row.getJSONArray("paths"))
                    val updated = rewrite(old)
                    if (old != updated) {
                        changed = true
                        row.put("paths", JSONArray(updated))
                    }
                }
                if (changed) output["shelves"] = array.toString()
            }
        }
        return output
    }

    internal fun updateShelf(values: Map<String, *>, shelfId: String): Map<String, Any> {
        val output = nonnull(values).toMutableMap()
        for (prefix in listOf("sort:", "desc:", "bookOrder:", "manualBookOrder:")) output.remove(prefix + shelfId)
        if (values["favoriteShelf"] == shelfId) output["favoriteShelf"] = ""
        jsonArray(values["shelfOrder"])?.let { arr ->
            preserveInvalid {
                val old = paths(arr)
                if (shelfId in old) output["shelfOrder"] = JSONArray(old.filterNot { it == shelfId }).toString()
            }
        }
        jsonArray(values["shelves"])?.let { arr ->
            preserveInvalid {
                val rows = (0 until arr.length()).map { arr.getJSONObject(it) }
                val keep = rows.filterNot { it.getString("id") == shelfId }
                if (keep.size != rows.size) output["shelves"] = JSONArray(keep).toString()
            }
        }
        return output
    }

    private fun nonnull(values: Map<String, *>): Map<String, Any> =
        values.filterValues { it != null }.mapValues { requireNotNull(it.value) }

    @Suppress("UNCHECKED_CAST")
    private fun persist(prefs: SharedPreferences, before: Map<String, *>, after: Map<String, Any>) {
        if (before == after) return
        val edit = prefs.edit()
        before.keys.filterNot(after::containsKey).forEach(edit::remove)
        for ((key, value) in after) {
            if (before[key] == value) continue
            when (value) {
                is String -> edit.putString(key, value)
                is Int -> edit.putInt(key, value)
                is Long -> edit.putLong(key, value)
                is Float -> edit.putFloat(key, value)
                is Boolean -> edit.putBoolean(key, value)
                is Set<*> -> if (value.all { it is String }) edit.putStringSet(key, value as Set<String>)
            }
        }
        check(edit.commit()) { "Unable to persist library metadata" }
    }

    private fun cover(filesDir: File, path: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(path.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return File(File(filesDir, "covers"), "$hash.jpg")
    }

    fun relink(mira: SharedPreferences, reading: SharedPreferences, filesDir: File, links: Map<String, String>) {
        if (links.isEmpty()) return
        synchronized(lock) {
            require(links.keys.all(BookIdentityPolicy::validPath) && links.values.all(BookIdentityPolicy::validPath))
            val settings = mira.all
            val state = reading.all
            persist(mira, settings, updateBooks(settings, false, links))
            persist(reading, state, updateBooks(state, true, links))
            links.forEach { (source, target) ->
                if (source == target) return@forEach
                val from = cover(filesDir, source)
                val to = cover(filesDir, target)
                if (from.isFile && !to.exists()) {
                    try { Files.move(from.toPath(), to.toPath()) }
                    catch (e: IOException) { report("Could not move custom book cover; preserved the original", e) }
                    catch (e: SecurityException) { report("Custom book cover was not accessible", e) }
                }
            }
        }
    }

    fun removeBooks(mira: SharedPreferences, reading: SharedPreferences, filesDir: File, paths: Set<String>) {
        if (paths.isEmpty()) return
        synchronized(lock) {
            val settings = mira.all
            val state = reading.all
            persist(mira, settings, updateBooks(settings, false, remove = paths))
            persist(reading, state, updateBooks(state, true, remove = paths))
            paths.forEach { path ->
                val old = cover(filesDir, path)
                if (old.isFile && !old.delete()) Log.w("AqlamIdentity", "Could not remove cached custom cover")
            }
        }
    }

    fun removeShelf(mira: SharedPreferences, shelfId: String) = synchronized(lock) {
        if (shelfId.isBlank()) return@synchronized
        val settings = mira.all
        persist(mira, settings, updateShelf(settings, shelfId))
    }
}
