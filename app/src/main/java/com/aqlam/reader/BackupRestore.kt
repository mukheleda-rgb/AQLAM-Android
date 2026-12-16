package com.aqlam.reader

import android.content.SharedPreferences
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream

internal object BackupRestore {
    const val IDENTITY_PREFS = "book_identity_v1"
    private const val FORMAT = "aqlam-local-backup"
    const val CURRENT_VERSION = 2
    private val groups = listOf("mira", "reading", "reading_stats")

    data class Payload(
        val reading: Map<String, Any>,
        val statistics: Map<String, Any>,
        val settings: Map<String, Any>,
        val identities: Map<String, Any> = emptyMap(),
    )

    fun read(input: InputStream): Payload =
        parse(StageOneLogic.strictUtf8(StageOneLogic.readBytes(input, StageOneLogic.BACKUP_LIMIT)))

    private fun preferenceText(value: String): String {
        // SharedPreferences commits to XML; reject characters it cannot round-trip.
        var i = 0
        while (i < value.length) {
            val cp = value.codePointAt(i)
            require(cp == 9 || cp == 10 || cp == 13 || cp in 0x20..0xD7FF ||
                cp in 0xE000..0xFFFD || cp in 0x10000..0x10FFFF) { "Invalid preference text" }
            i += Character.charCount(cp)
        }
        return value
    }

    private fun preferences(obj: JSONObject?): Map<String, Any> {
        if (obj == null) return emptyMap()
        require(obj.length() < 100_000)
        return obj.keys().asSequence().associateWith { key ->
            require(key.isNotBlank() && key.length <= 8192 && key.none { it == '\u0000' })
            preferenceText(key)
            val raw = obj.get(key)
            if (raw is JSONObject) {
                val value = raw.get("value")
                when (raw.get("type")) {
                    "s" -> preferenceText(value as? String ?: error("Expected string"))
                    "b" -> value as? Boolean ?: error("Expected boolean")
                    "i" -> value as? Int ?: error("Expected int")
                    "l" -> when (value) {
                        is Int -> value.toLong()
                        is Long -> value
                        else -> error("Expected long")
                    }
                    "f" -> (value as? Number)?.toFloat()?.also { require(it.isFinite()) }
                        ?: error("Expected float")
                    "set" -> BackupPreferenceSchema.strings(value as? JSONArray ?: error("Expected array"))
                        .map(::preferenceText).toSet()
                    else -> error("Unknown preference type")
                }
            } else {
                when (raw) {
                    is String -> preferenceText(raw)
                    is Boolean, is Int, is Long -> raw
                    is Number -> raw.toFloat().also { require(it.isFinite()) }
                    is JSONArray -> BackupPreferenceSchema.strings(raw).map(::preferenceText).toSet()
                    else -> error("Unsupported preference")
                }
            }
        }
    }

    /** Standalone JSON from AQLAM 1.x. */
    fun parse(text: String): Payload {
        val root = BackupPreferenceSchema.document(text)
        require(root.get("version") == 1)
        val shelves = root.getJSONArray("shelves")
        BackupPreferenceSchema.shelves(shelves)
        val favorites = BackupPreferenceSchema.strings(root.getJSONArray("favorites")).map(::preferenceText).toSet()
        val recent = BackupPreferenceSchema.strings(root.getJSONArray("recent"))
        val pin = if (root.has("favoriteShelf")) {
            preferenceText(root.get("favoriteShelf") as? String ?: error("Expected shelf ID"))
        } else ""
        fun section(name: String) = if (root.has(name)) root.getJSONObject(name) else null
        val reading = BackupPreferenceSchema.reading(preferences(section("reading")))
        val statistics = preferences(section("statistics"))
        BackupPreferenceSchema.statistics(statistics)
        val settings = BackupPreferenceSchema.settings(preferences(section("settings"))) + mapOf(
            "shelves" to shelves.toString(), "favorites" to favorites, "recent" to JSONArray(recent).toString(),
            "favoriteShelf" to pin,
        )
        return Payload(reading, statistics, settings)
    }

    private fun validateIdentity(identities: Map<String, Any>) {
        identities["entries"]?.let(BackupPreferenceSchema::checkIdentityEntries)
        BookIdentityRegistry.validatePreferences(identities)
    }

    /** ZIP v1 established the preference group names; v2 adds the identity registry and explicit format. */
    fun parseArchive(text: String): Payload {
        val root = BackupPreferenceSchema.document(text)
        val version = root.get("version") as? Int ?: error("Expected version")
        require(version == 1 || version == CURRENT_VERSION)
        if (version == CURRENT_VERSION) require(root.get("format") == FORMAT)
        val decoded = groups.associateWith { preferences(root.getJSONObject(it)) }
        val identities = if (version == CURRENT_VERSION) preferences(root.getJSONObject(IDENTITY_PREFS)) else emptyMap()
        validateIdentity(identities)
        val statistics = decoded.getValue("reading_stats")
        BackupPreferenceSchema.statistics(statistics)
        return Payload(BackupPreferenceSchema.reading(decoded.getValue("reading")), statistics,
            BackupPreferenceSchema.settings(decoded.getValue("mira")), identities)
    }

    fun archiveMetadata(
        reading: SharedPreferences, stats: SharedPreferences, settings: SharedPreferences, identity: SharedPreferences,
    ): JSONObject =
        JSONObject().put("version", CURRENT_VERSION).put("format", FORMAT)
            .put("reading", ReaderExtras.exportPrefs(reading))
            .put("reading_stats", ReaderExtras.exportPrefs(stats))
            .put("mira", ReaderExtras.exportPrefs(settings))
            .put(IDENTITY_PREFS, ReaderExtras.exportPrefs(identity))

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

    internal data class Change(
        val prefs: SharedPreferences,
        val snapshot: Map<String, Any?>,
        val updates: Map<String, Any>,
    )

    /** Validation and reads only; the ZIP caller performs this before touching any asset. */
    fun prepare(
        payload: Payload,
        reading: SharedPreferences,
        stats: SharedPreferences,
        settings: SharedPreferences,
        identity: SharedPreferences? = null,
    ): List<Change> {
        val groups = mutableListOf(
            reading to payload.reading, stats to payload.statistics, settings to payload.settings,
        )
        if (payload.identities.isNotEmpty()) {
            val registry = requireNotNull(identity) { "Identity store unavailable" }
            validateIdentity(payload.identities)
            val current = registry.all
            if (current.containsKey("entries")) {
                validateIdentity(mapOf("entries" to requireNotNull(current["entries"])))
            }
            val merged = BookIdentityRegistry.mergePreferences(current, payload.identities)
                .filterKeys(payload.identities::containsKey)
            groups.add(registry to merged)
        }
        return groups.mapNotNull { (prefs, values) ->
            if (values.isEmpty()) return@mapNotNull null
            val existing = prefs.all
            val snapshot = values.keys.associateWith { key ->
                val old = existing[key]
                if (old is Set<*>) old.toSet() else old
            }
            val valid = values.mapValues { (key, value) ->
                val old = snapshot[key]
                if (old is Float && value is Int) value.toFloat()
                else {
                    require(old == null || old is Set<*> && value is Set<*> || old::class == value::class) {
                        "Incompatible preference type"
                    }
                    value
                }
            }
            Change(prefs, snapshot, valid)
        }
    }

    @Synchronized
    fun commit(changes: List<Change>, logFailure: (String, Throwable) -> Unit = { message, failure ->
        Log.w("AQLAM", message, failure)
    }) {
        val attempted = mutableListOf<Change>()
        try {
            changes.forEach { change ->
                attempted.add(change)
                val editor = change.prefs.edit()
                change.updates.forEach { (key, value) -> put(editor, key, value) }
                check(editor.commit()) { "Preference write failed" }
            }
        } catch (failure: Exception) {
            logFailure("Restore preference write failed; rolling back", failure)
            attempted.asReversed().forEach { change ->
                try {
                    val editor = change.prefs.edit()
                    change.snapshot.forEach { (key, value) -> put(editor, key, value) }
                    check(editor.commit()) { "Preference rollback failed" }
                } catch (rollback: Exception) {
                    logFailure("Restore preference rollback failed", rollback)
                    failure.addSuppressed(rollback)
                }
            }
            throw failure
        }
    }

    @Synchronized
    fun apply(payload: Payload, reading: SharedPreferences, stats: SharedPreferences, settings: SharedPreferences) {
        commit(prepare(payload, reading, stats, settings))
    }
}
