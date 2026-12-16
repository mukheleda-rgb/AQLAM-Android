package com.aqlam.reader

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.coroutineContext
import org.json.JSONArray
import org.json.JSONObject

internal data class BookIdentityCandidate(val path: String, val size: Long, val modified: Long)
internal data class BookIdentityRecord(
    val path: String,
    val size: Long,
    val modified: Long,
    val contentId: String,
    val imported: Boolean = false,
)

internal object BookIdentityPolicy {
    private val digestPattern = Regex("sha256-v1:[a-f0-9]{64}")
    fun validId(id: String): Boolean = digestPattern.matches(id)
    fun validPath(path: String): Boolean = path.startsWith('/') && path.length in 2..8192 && '\u0000' !in path

    /** Only match when a missing source, one newly seen target and no other same-sized unverified candidates exist. */
    fun relinks(
        prior: Collection<BookIdentityRecord>,
        fingerprints: Collection<BookIdentityRecord>,
        candidates: List<BookIdentityCandidate>,
        protectedPaths: Set<String> = emptySet(),
        isKnownMissing: (String) -> Boolean,
    ): Map<String, String> {
        val scannedPaths = candidates.mapTo(HashSet()) { it.path }
        val verifiedPaths = fingerprints.mapTo(HashSet()) { it.path }
        val uncertainSizes = candidates.asSequence().filter { it.path !in verifiedPaths }.map { it.size }.toHashSet()
        val priorPaths = prior.mapTo(HashSet()) { it.path }
        val liveById = fingerprints.groupBy { it.contentId }
        return buildMap {
            prior.groupBy { it.contentId }.forEach { (id, sources) ->
                val current = liveById[id]?.singleOrNull() ?: return@forEach
                // The destination may already be fingerprinted locally before restore.
                // Every other historical path must be this one verified active destination.
                val imported = sources.filter { it.imported }.singleOrNull()
                val source = sources.singleOrNull() ?: imported?.takeIf { entry ->
                    sources.all { it.path == entry.path || (!it.imported && it.path == current.path) }
                } ?: return@forEach
                if (source.path in scannedPaths || source.path in protectedPaths || !isKnownMissing(source.path)) {
                    return@forEach
                }
                if ((!source.imported && current.path in priorPaths) || current.path in protectedPaths ||
                    current.size in uncertainSizes) return@forEach
                if (source.size > 0L && source.size != current.size) return@forEach
                put(source.path, current.path)
            }
        }
    }
}

internal class BookIdentityRegistry(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val scanMutex = Mutex()
    private val pending = HashMap<String, BookIdentityRecord>()

    companion object {
        private fun report(message: String, error: Throwable) {
            runCatching { Log.w("AqlamIdentity", "$message (${error.javaClass.simpleName})") }
        }

        const val PREFERENCES = "book_identity_v1"
        private const val ENTRIES = "entries"
        private const val MAX_ENTRIES = 25_000
        private const val MAX_JSON_CHARS = 6_000_000
        private const val MAX_FILE_BYTES = 256L * 1024 * 1024
        private const val SCAN_BYTES = 160L * 1024 * 1024
        private const val BACKUP_BYTES = 512L * 1024 * 1024
        private val storeLock = Any()

        private fun decode(raw: String?): Map<String, BookIdentityRecord> {
            if (raw == null) return emptyMap()
            require(raw.length <= MAX_JSON_CHARS)
            val reader = org.json.JSONTokener(raw)
            val rows = reader.nextValue() as? JSONArray ?: error("Expected identity entries array")
            require(reader.nextClean() == 0.toChar() && rows.length() <= MAX_ENTRIES)
            return buildMap {
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    val path = row.get("path") as? String ?: error("Expected identity path")
                    val id = row.get("contentId") as? String ?: error("Expected content ID")
                    fun number(name: String): Long = when (val value = row.get(name)) {
                        is Int -> value.toLong()
                        is Long -> value
                        else -> error("Expected identity integer")
                    }.also { require(it >= 0L) }
                    require(BookIdentityPolicy.validPath(path) && BookIdentityPolicy.validId(id) && path !in this)
                    val imported = if (!row.has("imported")) false
                    else row.get("imported") as? Boolean ?: error("Invalid imported identity")
                    put(path, BookIdentityRecord(path, number("size"), number("modified"), id, imported))
                }
            }
        }

        private fun encode(records: Collection<BookIdentityRecord>): String = JSONArray().apply {
            records.forEach { row ->
                put(JSONObject().put("path", row.path).put("size", row.size).put("modified", row.modified)
                    .put("contentId", row.contentId).apply { if (row.imported) put("imported", true) })
            }
        }.toString()

        fun validatePreferences(values: Map<String, Any>) {
            require(values.keys.all { it == ENTRIES })
            if (ENTRIES in values) decode(values[ENTRIES] as? String ?: error("Expected identity entries"))
        }

        private fun mergeEntries(
            local: Collection<BookIdentityRecord>, incoming: Collection<BookIdentityRecord>,
        ): String {
            val all = LinkedHashMap<String, BookIdentityRecord>()
            local.forEach { all[it.path] = it }
            incoming.forEach { if (all.size < MAX_ENTRIES && it.path !in all) all[it.path] = it }
            val result = encode(all.values)
            return if (result.length <= MAX_JSON_CHARS) result else encode(local)
        }

        fun mergePreferences(existing: Map<String, *>, incoming: Map<String, Any>): Map<String, Any> {
            validatePreferences(incoming)
            val local = runCatching { decode(existing[ENTRIES] as? String) }
                .onFailure { report("Unreadable local identity during merge", it) }.getOrDefault(emptyMap())
            val next = decode(incoming[ENTRIES] as? String)
            val updated = mergeEntries(local.values, next.values.map { it.copy(imported = true) })
            return existing.filterValues { it != null }.mapValues { requireNotNull(it.value) } + (ENTRIES to updated)
        }

        fun mergeImportedEntries(current: String?, incoming: Map<String, String>): String {
            require(incoming.size <= MAX_ENTRIES)
            val local = runCatching { decode(current) }
                .onFailure { report("Unreadable local identity during import", it) }.getOrDefault(emptyMap())
            val rows = incoming.map { (path, id) ->
                require(BookIdentityPolicy.validPath(path) && BookIdentityPolicy.validId(id))
                BookIdentityRecord(path, 0L, 0L, id, imported = true)
            }
            return mergeEntries(local.values, rows)
        }

        private fun knownMissing(path: String): Boolean = runCatching {
            // notExists is false, not true, if Java cannot determine whether the path exists.
            Files.notExists(File(path).toPath())
        }.onFailure { report("Could not verify historical book absence", it) }.getOrDefault(false)
    }

    private fun records(): Map<String, BookIdentityRecord> = try {
        decode(prefs.getString(ENTRIES, null))
    } catch (e: Exception) {
        report("Unreadable identity registry; keeping it unchanged", e)
        emptyMap()
    }

    fun exportIdentityMap(): Map<String, String> = synchronized(storeLock) {
        records().mapValues { it.value.contentId }
    }

    fun forget(paths: Set<String>): Unit = synchronized(storeLock) {
        if (paths.isEmpty()) return@synchronized
        val latest = records()
        val current = latest.values.filterNot { it.path in paths }
        paths.forEach(pending::remove)
        if (current.size != latest.size) prefs.edit().putString(ENTRIES, encode(current)).commit()
    }

    suspend fun identifyForBackup(candidates: List<BookIdentityCandidate>): Map<String, String> = scanMutex.withLock {
        val existing = synchronized(storeLock) { records() }
        val found = collect(candidates, existing, emptySet(), BACKUP_BYTES, 140)
        persistFingerprints(found, emptySet())
        exportIdentityMap()
    }

    suspend fun reconcile(
        candidates: List<BookIdentityCandidate>,
        mayRelink: Boolean,
        priorityPaths: Set<String> = emptySet(),
        protectedPaths: Set<String> = emptySet(),
    ): Map<String, String> = scanMutex.withLock {
        val prior = synchronized(storeLock) { records() }
        val active = candidates.mapTo(HashSet()) { it.path }
        val missing = if (mayRelink) prior.values.filter { it.path !in active && it.path !in protectedPaths }
        else emptyList()
        val missingSizes = missing.mapTo(HashSet()) { it.size }
        val restoreNeedsUnknownSizes = missing.any { it.imported && it.size == 0L }
        val urgent = priorityPaths + candidates.filter { candidate ->
            val known = prior[candidate.path]
            val needsHash = known == null || known.imported ||
                known.size != candidate.size || known.modified != candidate.modified
            candidate.size in missingSizes || (restoreNeedsUnknownSizes && needsHash)
        }.map { it.path }
        val found = collect(candidates, prior, urgent, SCAN_BYTES, 32)
        val links = if (mayRelink) {
            BookIdentityPolicy.relinks(prior.values, found, candidates, protectedPaths, ::knownMissing)
        } else emptyMap()
        synchronized(storeLock) {
            pending.clear()
            val live = found.associateBy { it.path }
            links.forEach { (from, to) -> live[to]?.let { pending[from] = it } }
        }
        val verifiedPaths = found.mapTo(HashSet()) { it.path }
        val unresolvedSizes = candidates.filter { it.path !in verifiedPaths }.mapTo(HashSet()) { it.size }
        // Do not turn an as-yet-unconfirmed destination into a historical duplicate merely
        // because this pass hit a hashing budget or no longer has storage permission.
        val oldById = prior.values.groupBy { it.contentId }
        val candidatesById = found.groupBy { it.contentId }
        val withheld = found.filter { current ->
            val old = oldById[current.contentId]?.singleOrNull()
            old != null && old.path !in active && current.path !in prior &&
                old.path !in protectedPaths && candidatesById[current.contentId]?.size == 1 &&
                (!mayRelink || current.size in unresolvedSizes || !knownMissing(old.path))
        }.mapTo(HashSet()) { it.path }
        persistFingerprints(found, links.values.toSet() + withheld)
        links
    }

    fun acknowledgeRelinks(links: Map<String, String>): Unit = synchronized(storeLock) {
        if (links.isEmpty()) return@synchronized
        val next = LinkedHashMap(records())
        links.forEach { (from, to) ->
            val fingerprint = pending[from] ?: return@forEach
            val destinationId = next[to]?.contentId
            if (fingerprint.path != to || (destinationId != null && destinationId != fingerprint.contentId)) {
                return@forEach
            }
            if (next[from]?.contentId != fingerprint.contentId) return@forEach
            next.remove(from)
            pending.remove(from)
            next[to] = fingerprint
        }
        if (next.isNotEmpty()) prefs.edit().putString(ENTRIES, encode(next.values)).commit()
    }

    suspend fun matchImported(
        sourceIds: Map<String, String>, candidates: List<BookIdentityCandidate>, mayRelink: Boolean,
    ): Map<String, String> = scanMutex.withLock {
        if (!mayRelink || sourceIds.isEmpty()) return@withLock emptyMap()
        val local = synchronized(storeLock) { records() }
        val found = collect(candidates, local, emptySet(), BACKUP_BYTES, 140)
        val history = sourceIds.mapNotNull { (path, id) ->
            if (BookIdentityPolicy.validPath(path) && BookIdentityPolicy.validId(id)) {
                BookIdentityRecord(path, 0, 0, id, imported = true)
            } else null
        }
        BookIdentityPolicy.relinks(history, found, candidates, isKnownMissing = ::knownMissing)
    }

    private fun persistFingerprints(
        found: List<BookIdentityRecord>, withhold: Set<String>,
    ): Unit = synchronized(storeLock) {
        if (found.isEmpty()) return@synchronized
        val validBefore = runCatching { decode(prefs.getString(ENTRIES, null)) }
            .onFailure { report("Unreadable local identity before refresh", it) }.getOrNull() ?: return@synchronized
        val next = LinkedHashMap(validBefore)
        found.forEach { if (it.path !in withhold && (it.path in next || next.size < MAX_ENTRIES)) next[it.path] = it }
        if (next != validBefore) {
            val encoded = encode(next.values)
            if (encoded.length <= MAX_JSON_CHARS) prefs.edit().putString(ENTRIES, encoded).commit()
        }
    }

    private suspend fun collect(
        candidates: List<BookIdentityCandidate>, existing: Map<String, BookIdentityRecord>,
        priorityPaths: Set<String>, budget: Long, fileBudget: Int,
    ): List<BookIdentityRecord> {
        val found = ArrayList<BookIdentityRecord>()
        var spent = 0L
        var reads = 0
        val ordered = candidates.distinctBy { it.path }.sortedBy { it.path !in priorityPaths }
        val job = coroutineContext
        for (candidate in ordered) {
            job.ensureActive()
            if (!BookIdentityPolicy.validPath(candidate.path) || candidate.size <= 0L || candidate.modified < 0L) {
                continue
            }
            val cached = existing[candidate.path]
            if (cached != null && !cached.imported &&
                cached.size == candidate.size && cached.modified == candidate.modified) {
                found += cached
                continue
            }
            if (reads >= fileBudget || candidate.size > MAX_FILE_BYTES ||
                candidate.size > (if (reads == 0) maxOf(budget, MAX_FILE_BYTES) else budget - spent)) continue
            spent += candidate.size
            reads++
            fun stillMatches(file: File) =
                file.isFile && file.length() == candidate.size && file.lastModified() == candidate.modified
            val file = File(candidate.path)
            try {
                if (!stillMatches(file)) continue
                val hash = MessageDigest.getInstance("SHA-256")
                var count = 0L
                file.inputStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        job.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        count += n
                        if (count > candidate.size) break
                        hash.update(buffer, 0, n)
                    }
                }
                if (count != candidate.size || !stillMatches(file)) continue
                val id = "sha256-v1:" + hash.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
                found += BookIdentityRecord(candidate.path, candidate.size, candidate.modified, id)
            } catch (e: IOException) {
                report("A library file could not be fingerprinted", e)
            } catch (e: SecurityException) {
                report("A library file was not accessible for fingerprinting", e)
            }
        }
        return found
    }
}
