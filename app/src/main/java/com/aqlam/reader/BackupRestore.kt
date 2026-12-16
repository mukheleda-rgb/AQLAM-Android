package com.aqlam.reader

import android.content.SharedPreferences
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.InputStream

internal object BackupRestore {
    data class Payload(
        val reading: Map<String, Any>,
        val statistics: Map<String, Any>,
        val settings: Map<String, Any>
    )

    fun read(input: InputStream): Payload =
        parse(StageOneLogic.strictUtf8(StageOneLogic.readBytes(input, StageOneLogic.BACKUP_LIMIT)))

    private fun strings(array: JSONArray): List<String> =
        (0 until array.length()).map { index ->
            (array.get(index) as? String ?: error("Expected string")).also { require(it.isNotBlank()) }
        }

    private fun preferences(obj: JSONObject?): Map<String, Any> {
        if (obj == null) return emptyMap()
        return obj.keys().asSequence().associateWith { key ->
            require(key.isNotBlank())
            val raw = obj.get(key)
            if (raw is JSONObject) {
                val value = raw.get("value")
                when (raw.get("type")) {
                    "s" -> value as? String ?: error("Expected string")
                    "b" -> value as? Boolean ?: error("Expected boolean")
                    "i" -> value as? Int ?: error("Expected int")
                    "l" -> when (value) {
                        is Int -> value.toLong()
                        is Long -> value
                        else -> error("Expected long")
                    }
                    "f" -> (value as? Number)?.toFloat()?.also { require(it.isFinite()) }
                        ?: error("Expected float")
                    "set" -> strings(value as? JSONArray ?: error("Expected array")).toSet()
                    else -> error("Unknown preference type")
                }
            } else {
                when (raw) {
                    is String, is Boolean, is Int, is Long -> raw
                    is Number -> raw.toFloat().also { require(it.isFinite()) }
                    is JSONArray -> strings(raw).toSet()
                    else -> error("Unsupported preference")
                }
            }
        }
    }

    fun parse(text: String): Payload {
        val tokener = JSONTokener(text)
        val root = tokener.nextValue() as? JSONObject ?: error("Expected JSON object")
        require(tokener.nextClean() == 0.toChar())
        require(root.get("version") == 1)
        val shelves = root.getJSONArray("shelves")
        val ids = mutableSetOf<String>()
        for (index in 0 until shelves.length()) {
            val shelf = shelves.getJSONObject(index)
            val id = shelf.get("id") as? String ?: error("Expected shelf ID")
            val name = shelf.get("name") as? String ?: error("Expected shelf name")
            require(id.isNotBlank() && name.isNotBlank() && ids.add(id))
            strings(shelf.getJSONArray("paths"))
        }
        val favorites = strings(root.getJSONArray("favorites")).toSet()
        val recent = strings(root.getJSONArray("recent"))
        val pin = if (root.has("favoriteShelf")) {
            root.get("favoriteShelf") as? String ?: error("Expected shelf ID")
        } else ""
        fun section(key: String) = if (root.has(key)) root.getJSONObject(key) else null
        val reading = preferences(section("reading"))
        val statistics = preferences(section("statistics"))
        val settings = preferences(section("settings")) + mapOf(
            "shelves" to shelves.toString(),
            "favorites" to favorites,
            "recent" to JSONArray(recent).toString(),
            "favoriteShelf" to pin
        )
        statistics.forEach { (key, value) ->
            when (key) {
                "reminder" -> require(value is Boolean)
                "goal" -> require(value is Int && value in 5..120)
                "reminderHour" -> require(value is Int && value in 0..23)
                "reminderMinute" -> require(value is Int && value in 0..59)
                else -> require(value is Int && value >= 0)
            }
        }
        return Payload(reading, statistics, settings)
    }

    private fun put(editor: SharedPreferences.Editor, key: String, value: Any?) {
        when (value) {
            null -> editor.remove(key)
            is String -> editor.putString(key, value)
            is Boolean -> editor.putBoolean(key, value)
            is Int -> editor.putInt(key, value)
            is Long -> editor.putLong(key, value)
            is Float -> editor.putFloat(key, value)
            is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
            else -> error("Unsupported preference")
        }
    }

    fun apply(
        payload: Payload,
        reading: SharedPreferences,
        stats: SharedPreferences,
        settings: SharedPreferences
    ) {
        val groups = listOf(reading to payload.reading, stats to payload.statistics, settings to payload.settings)
        val snapshots = groups.map { (prefs, values) ->
            val old = prefs.all
            values.keys.associateWith { old[it] }
        }
        // Validate existing types before the first write; legacy integer-as-float is supported.
        val normalized = groups.mapIndexed { index, (_, values) ->
            values.mapValues { (key, value) ->
                val old = snapshots[index][key]
                if (old is Float && value is Int) value.toFloat()
                else {
                    require(old == null || old is Set<*> && value is Set<*> || old::class == value::class) {
                        "Incompatible preference type"
                    }
                    value
                }
            }
        }
        val attempted = mutableListOf<Int>()
        try {
            groups.forEachIndexed { index, (prefs, _) ->
                attempted.add(index)
                val editor = prefs.edit()
                normalized[index].forEach { (key, value) -> put(editor, key, value) }
                check(editor.commit()) { "Preference write failed" }
            }
        } catch (failure: Exception) {
            Log.w("AQLAM", "Restore failed; rolling back", failure)
            attempted.asReversed().forEach { index ->
                try {
                    val editor = groups[index].first.edit()
                    snapshots[index].forEach { (key, value) -> put(editor, key, value) }
                    check(editor.commit())
                } catch (rollback: Exception) {
                    Log.w("AQLAM", "Restore rollback failed", rollback)
                    failure.addSuppressed(rollback)
                }
            }
            throw failure
        }
    }
}
