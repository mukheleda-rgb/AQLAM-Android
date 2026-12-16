package com.aqlam.reader

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Names are the on-device contract; this facade performs no migration or eager writes. */
internal class AqlamRepositories internal constructor(open: (String) -> SharedPreferences) {
    constructor(context: Context) : this(openFrom(context.applicationContext))

    val settings: SharedPreferences by lazy { open(SETTINGS) }
    val reading: SharedPreferences by lazy { open(READING) }
    val statistics: SharedPreferences by lazy { open(STATISTICS) }

    private val openPreferences = open
    val books: AqlamBookMetadata by lazy { AqlamBookMetadata(settings, reading) }

    /** Backup restore still uses its validated allowlist; this does not open arbitrary groups. */
    fun backupGroup(name: String): SharedPreferences = when (name) {
        SETTINGS -> settings
        READING -> reading
        STATISTICS -> statistics
        IDENTITY -> openPreferences(IDENTITY)
        else -> throw IllegalArgumentException("Unsupported AQLAM preference group")
    }

    companion object {
        private fun openFrom(app: Context): (String) -> SharedPreferences = { name ->
            app.getSharedPreferences(name, Context.MODE_PRIVATE)
        }

        const val SETTINGS = "mira"
        const val READING = "reading"
        const val STATISTICS = "reading_stats"
        const val IDENTITY = "book_identity_v1"
    }
}

internal data class Shelf(val id: String, val name: String, val paths: List<String>)

internal data class LegacyBookProgress(val page: Int, val total: Int)

internal class AqlamBookMetadata(private val settings: SharedPreferences, private val reading: SharedPreferences) {
    private fun reportFailure(error: Exception) {
        // Stub JVM tests do not provide Android's native logger.
        runCatching { Log.w("AQLAM", "Could not read or save a library preference (${error.javaClass.simpleName})") }
    }

    fun loadShelves(): List<Shelf> = try {
        ShelfPreferencesCodec.decode(settings.getString("shelves", "[]").orEmpty())
    } catch (error: JSONException) {
        reportFailure(error)
        emptyList()
    } catch (error: ClassCastException) {
        reportFailure(error)
        emptyList()
    }

    fun saveShelves(value: List<Shelf>): Boolean {
        val encoded = try {
            ShelfPreferencesCodec.encode(settings.getString("shelves", "[]").orEmpty(), value)
        } catch (error: JSONException) {
        reportFailure(error)
            return false
        } catch (error: ClassCastException) {
        reportFailure(error)
            return false
        }
        settings.edit().putString("shelves", encoded).apply()
        return true
    }

    fun favorites(): Set<String> = settings.getStringSet("favorites", emptySet()).orEmpty().toSet()

    fun saveFavorites(value: Set<String>) = settings.edit().putStringSet("favorites", value.toSet()).apply()

    fun recent(): List<String> = paths("recent")

    fun saveRecent(value: List<String>) = savePaths("recent", value)

    fun shelfOrder(): List<String> = paths("shelfOrder")

    fun saveShelfOrder(value: List<String>) = savePaths("shelfOrder", value)

    fun favoriteShelf(): String = settings.getString("favoriteShelf", "").orEmpty()

    fun saveFavoriteShelf(value: String) = settings.edit().putString("favoriteShelf", value).apply()

    fun progress(path: String) = LegacyBookProgress(reading.getInt(path, 0), reading.getInt("total:$path", 0))

    private fun paths(key: String): List<String> = try {
        ShelfPreferencesCodec.paths(JSONArray(settings.getString(key, "[]").orEmpty()))
    } catch (error: JSONException) {
        reportFailure(error)
        emptyList()
    } catch (error: ClassCastException) {
        reportFailure(error)
        emptyList()
    }

    private fun savePaths(key: String, value: List<String>) {
        settings.edit().putString(key, JSONArray(value).toString()).apply()
    }
}

internal object ShelfPreferencesCodec {
    fun paths(values: JSONArray): List<String> = List(values.length(), values::getString)

    fun decode(raw: String): List<Shelf> = rows(raw).map { obj ->
        Shelf(obj.getString("id"), obj.getString("name"), paths(obj.getJSONArray("paths")))
    }

    fun encode(previous: String, updated: List<Shelf>): String {
        val original = rows(previous).groupBy { obj ->
            // Validate every old row before replacing the preference, even those being removed.
            obj.getString("name")
            paths(obj.getJSONArray("paths"))
            obj.getString("id")
        }.mapValues { (_, values) -> ArrayDeque(values) }
        return JSONArray(updated.map { shelf ->
            // Retain future metadata on each surviving row; preserve user ordering and duplicate IDs.
            val row = original[shelf.id]?.removeFirstOrNull() ?: JSONObject()
            row.put("id", shelf.id).put("name", shelf.name).put("paths", JSONArray(shelf.paths))
        }).toString()
    }

    private fun rows(raw: String): List<JSONObject> {
        val rows = JSONArray(raw)
        return List(rows.length(), rows::getJSONObject)
    }
}
