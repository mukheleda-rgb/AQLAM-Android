package com.aqlam.reader

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.time.LocalDate

internal object BackupPreferenceSchema {
    private val readerFlags = setOf("vertical", "landscape", "continuous", "invertPdf", "spreadExplicit")
    private val readerFloats = setOf(
        "readerFont", "readerMargin", "readerSpacing", "brightness", "warmth", "toolOpacity", "toolSize"
    )
    private val readerOptions = mapOf(
        "effect" to 0..4,
        "markColor" to 0..3,
        "readerPaper" to 0..3,
        "readerFamily" to 0..5
    )
    private val settingsFlags = setOf(
        "arabic", "dark", "grid", "effects", "panoramic", "unified", "descending",
        "autoShelves", "bookFormatDefaults31", "reduceMotion", "tabsAtBottom"
    )
    private val settingsInts = setOf("sort", "autoMode", "theme", "tabEffect", "titleStyle", "fontChoice", "discoverDailyRevision", "discoverFeaturedRevision")
    private val settingsFloats = setOf(
        "bgBlur", "bgDim", "opacity", "cardCorners", "coverSize", "cropHeight", "cropY"
    )
    private val settingsStrings = setOf("activeFontFile", "activeFontLabel", "favoriteShelf")
    private val settingsSets = setOf("favorites", "formats", "hiddenHome", "discoverDailyCategories")

    internal fun document(text: String): JSONObject =
        json(text) as? JSONObject ?: error("Expected JSON object")

    private fun json(text: String): Any {
        // Limit parser nesting before JsonTokener descends into an untrusted file.
        var depth = 0
        var inString = false
        var escaped = false
        for (ch in text) {
            if (inString) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inString = false
            } else when (ch) {
                '"' -> inString = true
                '[', '{' -> require(++depth <= 32) { "JSON too deeply nested" }
                ']', '}' -> require(--depth >= 0)
                '\'', '/', '#' -> error("Unsupported JSON syntax")
                '\u0000' -> error("NUL outside a JSON string")
            }
        }
        require(!inString && depth == 0)
        val tokener = JSONTokener(text)
        val value = tokener.nextValue()
        require(tokener.nextClean() == 0.toChar()) { "Trailing JSON content" }
        return value
    }

    fun strings(array: JSONArray): List<String> = (0 until array.length()).map { index ->
        (array.get(index) as? String ?: error("Expected string")).also { require(it.isNotBlank()) }
    }

    fun shelves(array: JSONArray) {
        val ids = mutableSetOf<String>()
        for (index in 0 until array.length()) {
            val shelf = array.getJSONObject(index)
            val id = shelf.get("id") as? String ?: error("Expected shelf ID")
            val name = shelf.get("name") as? String ?: error("Expected shelf name")
            require(id.isNotBlank() && name.isNotBlank() && ids.add(id))
            strings(shelf.getJSONArray("paths"))
        }
    }

    private fun array(value: Any): JSONArray = json(value as? String ?: error("Expected JSON text"))
        as? JSONArray ?: error("Expected JSON array")

    internal fun checkIdentityEntries(value: Any) {
        require(value is String && value.length <= 6_000_000)
        array(value)
    }

    private fun obj(value: Any): JSONObject = json(value as? String ?: error("Expected JSON text"))
        as? JSONObject ?: error("Expected JSON object")

    private fun float(value: Any): Float {
        val number = when (value) {
            is Float -> value
            is Int -> value.toFloat()
            else -> error("Expected float")
        }
        require(number.isFinite())
        return number
    }

    fun settings(values: Map<String, Any>): Map<String, Any> = values.mapValues { (key, value) ->
        when {
            key in settingsFlags || key.startsWith("desc:") || key.startsWith("manualBookOrder:") ->
                value.also { require(it is Boolean) }
            key in settingsInts || key.startsWith("sort:") ->
                value.also { require(it is Int && it >= 0) }
            key in settingsFloats -> float(value).also {
                when (key) {
                    "opacity", "cropY", "cropHeight", "bgDim" -> require(it in 0f..1f)
                    "coverSize" -> require(it in 1f..512f)
                    else -> require(it in 0f..100f)
                }
            }
            key == BuiltInBackground.PREFERENCE -> value.also {
                require(it is String && BuiltInBackground.valid(it))
            }
            key == BackgroundFilter.PREFERENCE -> value.also {
                require(it is String && BackgroundFilter.entries.any { filter -> filter.id == it })
            }
            key in settingsSets -> value.also { require(it is Set<*> && it.all { item -> item is String }) }
            key == "shelves" -> value.also { shelves(array(it)) }
            key in setOf("recent", "homeOrder", "shelfOrder") || key.startsWith("bookOrder:") ->
                value.also { strings(array(it)) }
            key == "activeFontFile" -> value.also {
                require(it is String && (it.isBlank() || it.matches(Regex("[A-Za-z0-9_-]{1,100}\\.otf"))))
            }
            key in settingsStrings || listOf("author:", "title:", "fontLabel:").any(key::startsWith) ->
                value.also { require(it is String) }
            else -> value // Preserve well-typed keys written by earlier app versions.
        }
    }

    fun statistics(values: Map<String, Any>) {
        values.forEach { (key, value) ->
            when (key) {
                "reminder" -> require(value is Boolean)
                "goal" -> require(value is Int && value in 5..120)
                "reminderHour" -> require(value is Int && value in 0..23)
                "reminderMinute" -> require(value is Int && value in 0..59)
                else -> {
                    require(value is Int && value >= 0)
                    LocalDate.parse(key)
                }
            }
        }
    }

    fun reading(values: Map<String, Any>): Map<String, Any> = values.mapValues { (key, value) ->
        when {
            key in readerFlags -> value.also { require(it is Boolean) }
            key.startsWith("epubSyncChapter:") -> value.also { require(it is Int && it >= 0) }
            key.startsWith("epubSyncFraction:") || key.startsWith("richScroll:") ->
                float(value).also { require(it in 0f..1f) }
            key.startsWith("richLayout:") -> value.also { require(it is Boolean) }
            key in readerFloats -> float(value).also { validateReaderFloat(key, it) }
            key in readerOptions -> value.also { require(it is Int && it in readerOptions.getValue(key)) }
            key.startsWith("textOffset:") -> value.also { require(it is Int && it >= 0) }
            key.startsWith("textNotesMigrated:") || key.startsWith("textMarksMigrated:") ->
                value.also { require(it is Boolean) }
            key.startsWith("textNote:") -> value.also {
                val remainder = key.removePrefix("textNote:")
                require(remainder.substringBeforeLast(':', "").isNotBlank() &&
                    (remainder.substringAfterLast(':', "").toIntOrNull() ?: -1) >= 0)
                require(it is String)
            }
            key.startsWith("marks:") || key.startsWith("textPageMarks:") -> value.also {
                val fallback = (values["markColor"] as? Int ?: 0).coerceIn(0, 3)
                strings(array(it)).forEach { mark -> PageMark.decode(mark, fallback) }
            }
            key.startsWith("passages:") -> value.also { validatePassages(array(it)) }
            key.startsWith("highlights:") -> value.also {
                val marks = obj(it)
                marks.keys().forEach { phrase ->
                    val color = marks.get(phrase)
                    require(phrase.isNotBlank() && color is Int && color in 0..3)
                }
            }
            key.startsWith("note:") || key.startsWith("highlight:") -> value.also { require(it is String) }
            key.startsWith("total:") || key.startsWith("epubChapter:") || key.startsWith("/") ->
                value.also { require(it is Int && it >= 0) }
            else -> value
        }
    }

    private fun validateReaderFloat(key: String, value: Float) {
        when (key) {
            "readerFont", "readerSpacing" -> require(value > 0)
            "brightness" -> require(value == -1f || value in 0f..1f)
            "warmth", "toolOpacity" -> require(value in 0f..1f)
            else -> require(value >= 0)
        }
    }

    private fun validatePassages(array: JSONArray) {
        val ids = mutableSetOf<String>()
        for (i in 0 until array.length()) {
            val entry = array.getJSONObject(i)
            val id = entry.get("id")
            val page = entry.get("page")
            val start = entry.get("start")
            val end = entry.get("end")
            val color = entry.get("color")
            require(id is String && id.isNotBlank() && ids.add(id))
            require(page is Int && page >= 0)
            require(start is Int && end is Int && start >= 0 && end > start)
            require(color is Int && color in 0..3)
            val quote = entry.get("quote")
            require(quote is String)
            if (entry.has("absoluteStart") || entry.has("absoluteEnd")) {
                val absoluteStart = entry.get("absoluteStart")
                val absoluteEnd = entry.get("absoluteEnd")
                require(absoluteStart is Int && absoluteEnd is Int &&
                    PassageOffsets.isRange(absoluteStart, absoluteEnd, quote))
            }
        }
    }
}
