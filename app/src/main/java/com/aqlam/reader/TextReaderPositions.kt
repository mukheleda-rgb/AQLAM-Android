package com.aqlam.reader

import android.content.SharedPreferences
import android.util.Log
import org.json.JSONArray
import kotlin.math.roundToInt

internal fun oldTextOffset(page: Int, length: Int, fraction: Float = 0f): Int {
    val inside = (fraction.coerceIn(0f, 1f) * (EPUB_PAGE_CHARS - 1)).roundToInt()
    val raw = page.coerceAtLeast(0).toLong() * EPUB_PAGE_CHARS + inside
    return raw.coerceAtMost((length - 1).coerceAtLeast(0).toLong()).toInt()
}

internal fun readTextOffset(prefs: SharedPreferences, path: String): Int? =
    (prefs.all["textOffset:$path"] as? Int)?.takeIf { it >= 0 }

internal fun readTextNotes(prefs: SharedPreferences, path: String, length: Int): Map<Int, String> {
    val canonical = "textNote:$path:"
    val legacy = "note:$path:"
    val values = prefs.all
    val notes = linkedMapOf<Int, String>()
    values.forEach { (key, value) ->
        if (key.startsWith(canonical) && value is String) {
            key.removePrefix(canonical).toIntOrNull()?.takeIf { it >= 0 }?.let { notes[it] = value }
        }
    }
    if (values["textNotesMigrated:$path"] != true) {
        val edit = prefs.edit()
        values.entries.sortedBy { it.key }.forEach { (key, value) ->
            if (key.startsWith(legacy) && value is String) {
                val page = key.removePrefix(legacy).toIntOrNull()
                if (page != null && page >= 0) {
                    val offset = oldTextOffset(page, length)
                    // Preserve multiple legacy notes even if the source was shortened.
                    val used = generateSequence(offset) { it + 1 }.first { it !in notes }
                    notes[used] = value
                    edit.putString(canonical + used, value)
                }
            }
        }
        // Retain the legacy note keys in backups for backwards compatibility.
        edit.putBoolean("textNotesMigrated:$path", true).apply()
    }
    return notes.toSortedMap()
}

internal fun readReaderMarks(prefs: SharedPreferences, key: String, legacyColor: Int): Set<PageMark> {
    val raw = prefs.all[key] as? String ?: return emptySet()
    val marks = try {
        JSONArray(raw)
    } catch (error: Exception) {
        Log.w("AQLAM", "Invalid reader marks", error)
        return emptySet()
    }
    return (0 until marks.length()).mapNotNull { index ->
        try {
            PageMark.decode(marks.getString(index), legacyColor)
        } catch (error: Exception) {
            Log.w("AQLAM", "Invalid reader mark entry", error)
            null
        }
    }.toSet()
}

internal fun writeReaderMarks(edit: SharedPreferences.Editor, key: String, marks: Set<PageMark>) {
    edit.putString(key, JSONArray(marks.map(PageMark::encode)).toString())
}

internal fun readTextMarks(prefs: SharedPreferences, path: String, length: Int, color: Int): Set<PageMark> {
    val key = "textPageMarks:$path"
    val canonical = readReaderMarks(prefs, key, color)
    if (prefs.all["textMarksMigrated:$path"] == true) return canonical
    val migrated = canonical + readReaderMarks(prefs, "marks:$path", color).map { legacy ->
        legacy.copy(page = oldTextOffset(legacy.page, length, legacy.position))
    }
    val edit = prefs.edit().putBoolean("textMarksMigrated:$path", true)
    writeReaderMarks(edit, key, migrated)
    edit.apply()
    return migrated
}
