package com.aqlam.reader

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.ArrayDeque
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import org.json.JSONObject

internal data class SafFolder(val uri: Uri, val name: String, val granted: Boolean)
internal data class SafSyncResult(
    val imported: Int, val updated: Int, val failed: Int, val limitReached: Boolean = false,
)

internal data class SafDocumentVersion(val length: Long, val modified: Long) {
    fun sameKnownVersion(other: SafDocumentVersion): Boolean =
        modified > 0L && modified == other.modified && length == other.length
}

internal object SafLibraryPolicy {
    const val MAX_FOLDERS = 12
    const val MAX_NODES = 8_000
    const val MAX_DEPTH = 24
    const val MAX_FILE_BYTES = 128L * 1024L * 1024L
    const val MAX_SYNC_BYTES = 384L * 1024L * 1024L
    const val MAX_RECORDS = 12_000
    const val UNKNOWN_REFRESH_MS = 6L * 60L * 60L * 1_000L

    fun safeFileName(name: String): String? {
        if (name.startsWith('.') || name == ".." || name.length > 4_096) return null
        if ('/' in name || '\\' in name || name.any { it.isISOControl() }) return null
        val ext = name.substringAfterLast('.', "")
        if (BookFormats.normalize(ext) !in BookFormats.all) return null
        val normalized = name.substringBeforeLast('.').trim().take(65).trimEnd()
            .let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }
        return "${normalized.ifBlank { "book" }}.$ext"
    }

    fun validDocumentId(id: String): Boolean = id.isNotBlank() && id.length <= 4_096 && id.none { it.isISOControl() }

    fun publish(staged: File, target: File, replace: Boolean) {
        // Publish a fully-written new file atomically; never replace an unrelated new-path collision.
        if (!replace) Files.createLink(target.toPath(), staged.toPath())
        else Files.move(staged.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING)
    }

    fun shouldRead(
        known: SafDocumentVersion?, provider: SafDocumentVersion, localExists: Boolean, checkedAt: Long,
        now: Long, force: Boolean,
    ): Boolean {
        if (provider.length == 0L || provider.length > MAX_FILE_BYTES) return false
        if (known == null) return true
        // A once-published mirror that vanished stays gone, even if the provider later changes it.
        if (!localExists) return false
        if (known.sameKnownVersion(provider)) return false
        val oldEnough = now < checkedAt || now - checkedAt >= UNKNOWN_REFRESH_MS
        return provider.modified > 0L || known.length != provider.length || force || oldEnough
    }
}

/** Imports local private copies from explicitly selected document trees; never writes the source. */
internal class SafLibrary(context: Context, library: File) {
    private val app = context.applicationContext
    private val resolver = app.contentResolver
    private val prefs = app.getSharedPreferences("saf_library", Context.MODE_PRIVATE)
    private val libraryRoot = library
    private val mirror = File(library, "linked-folders")
    private val mutex = Mutex()
    private val registryLock = Any()

    private data class Node(
        val id: String, val name: String, val mime: String, val flags: Int, val version: SafDocumentVersion,
    )

    private data class Receipt(
        val name: String, val version: SafDocumentVersion, val checkedAt: Long, val blobLength: Long,
        val blobModified: Long, val sha: String,
    ) {
        fun encode(): String = JSONObject().put("name", name)
            .put("providerLength", version.length).put("providerModified", version.modified)
            .put("checkedAt", checkedAt).put("blobLength", blobLength).put("blobModified", blobModified)
            .put("sha", sha).toString()
    }

    private data class Pending(val id: String, val depth: Int)
    private data class Copied(val bytes: Long, val sha: String)

    private class Budget {
        var nodes = 0
        var bytes = 0L
        var limited = false

        fun nextNode(): Boolean {
            if (nodes >= SafLibraryPolicy.MAX_NODES) {
                limited = true
                return false
            }
            nodes++
            return true
        }

        fun allowCopy(knownLength: Long): Boolean {
            val remaining = SafLibraryPolicy.MAX_SYNC_BYTES - bytes
            if (remaining <= 0L || knownLength > remaining) {
                limited = true
                return false
            }
            return true
        }

        fun addBytes(n: Int) {
            bytes += n
            if (bytes > SafLibraryPolicy.MAX_SYNC_BYTES) {
                limited = true
                throw IOException("Linked-folder byte limit exceeded")
            }
        }
    }

    private val columns = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_FLAGS,
        DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED,
    )

    private fun report(message: String, error: Throwable) {
        runCatching { Log.w("AqlamSaf", "$message (${error.javaClass.simpleName})") }
    }

    private fun validatedTree(uri: Uri): String {
        require(uri.scheme == "content" && !uri.authority.isNullOrBlank() && uri.toString().length <= 8_192)
        require(DocumentsContract.isTreeUri(uri) && uri.pathSegments.size == 2 &&
            uri.query == null && uri.fragment == null)
        val id = DocumentsContract.getTreeDocumentId(uri)
        require(SafLibraryPolicy.validDocumentId(id))
        return id
    }

    private fun readGrants(): Set<Uri> = try {
        resolver.persistedUriPermissions.filter { it.isReadPermission }.mapTo(HashSet()) { it.uri }
    } catch (e: SecurityException) {
        report("Could not inspect linked-folder grants", e)
        emptySet()
    }

    private fun treeKey(uri: Uri) = "tree:$uri"
    private fun treeKeys() = prefs.all.keys.filter { it.startsWith("tree:") }
    private fun treeLabel(uri: Uri): String? = resolver.query(
        DocumentsContract.buildDocumentUriUsingTree(uri, validatedTree(uri)),
        arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null,
    )?.use { c -> if (c.moveToFirst()) c.getString(0)?.take(100)?.trim() else null }

    fun addTree(uri: Uri): SafFolder = synchronized(registryLock) {
        validatedTree(uri)
        val key = treeKey(uri)
        val existing = prefs.getString(key, null)
        require(existing != null || treeKeys().size < SafLibraryPolicy.MAX_FOLDERS)
        val alreadyRead = uri in readGrants()
        try {
            if (!alreadyRead) resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (uri !in readGrants()) throw SecurityException("The provider did not persist read access")
            val fallback = uri.authority.orEmpty().take(100).ifBlank { "Folder" }
            val label = try { treeLabel(uri)?.ifBlank { fallback } ?: fallback }
                catch (e: Exception) { report("Could not read linked-folder name", e); fallback }
            if (!prefs.edit().putString(key, label).commit()) throw IOException("Could not save linked folder")
            SafFolder(uri, label, true)
        } catch (e: Exception) {
            if (!alreadyRead && uri in readGrants()) releaseRead(uri)
            report("Could not retain linked-folder access", e)
            throw e
        }
    }

    fun folders(): List<SafFolder> = synchronized(registryLock) {
        val grants = readGrants()
        treeKeys().mapNotNull { key ->
            try {
                val uri = Uri.parse(key.removePrefix("tree:"))
                validatedTree(uri)
                SafFolder(uri, prefs.getString(key, "Folder") ?: "Folder", uri in grants)
            } catch (e: Exception) {
                report("Invalid saved linked folder", e)
                null
            }
        }.sortedBy { it.name }
    }

    private fun releaseRead(uri: Uri): Boolean = try {
        resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        true
    } catch (e: SecurityException) {
        report("Linked-folder grant could not be released", e)
        uri !in readGrants()
    }

    fun unlink(uri: Uri) {
        validatedTree(uri)
        synchronized(registryLock) {
            val key = treeKey(uri)
            if (!prefs.contains(key)) return
            if (uri in readGrants() && !releaseRead(uri)) {
                throw SecurityException("Could not revoke linked-folder grant")
            }
            if (!prefs.edit().remove(key).commit()) throw IOException("Could not remove linked folder")
            // Keep all private copies and durable import receipts.
        }
    }

    suspend fun sync(force: Boolean = false): SafSyncResult = mutex.withLock {
        val job = coroutineContext
        val budget = Budget()
        var imported = 0
        var updated = 0
        var failed = 0
        var recordCount = prefs.all.keys.count { it.startsWith("doc:") }
        val seenBooks = HashSet<String>()
        val linked = folders()
        for (folder in linked) {
            job.ensureActive()
            if (!folder.granted) {
                failed++
                continue
            }
            val queue = ArrayDeque<Pending>()
            val visited = HashSet<String>()
            queue.add(Pending(validatedTree(folder.uri), 0))
            while (queue.isNotEmpty() && !budget.limited) {
                job.ensureActive()
                val container = queue.removeFirst()
                if (!visited.add(container.id)) continue
                val children = try { queryChildren(folder.uri, container.id, budget, job) }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { report("Could not query a linked folder", e); failed++; continue }
                for (document in children) {
                    job.ensureActive()
                    if (document.name.startsWith('.')) continue
                    if (document.mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (container.depth < SafLibraryPolicy.MAX_DEPTH) {
                            queue.add(Pending(document.id, container.depth + 1))
                        }
                        continue
                    }
                    val safe = SafLibraryPolicy.safeFileName(document.name) ?: continue
                    if (document.flags and DocumentsContract.Document.FLAG_VIRTUAL_DOCUMENT != 0) continue
                    val id = digest((folder.uri.authority + "\u0000" + document.id).toByteArray(Charsets.UTF_8))
                    if (!seenBooks.add(id)) continue
                    try {
                        val receipt = receipt(id)
                        if (receipt == null && recordCount >= SafLibraryPolicy.MAX_RECORDS) {
                            budget.limited = true
                            break
                        }
                        val changed = syncDocument(folder.uri, document, id, safe, receipt, budget, job, force)
                        if (changed && receipt == null) { imported++; recordCount++ }
                        else if (changed) updated++
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) {
                        seenBooks.remove(id)
                        report("Could not copy a linked book", e)
                        failed++
                    }
                }
            }
            if (budget.limited) break
        }
        SafSyncResult(imported, updated, failed, budget.limited)
    }

    private fun queryChildren(tree: Uri, id: String, budget: Budget, job: CoroutineContext): List<Node> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
        val cursor = resolver.query(uri, columns, null, null, null) ?: throw IOException("Missing provider cursor")
        return cursor.use { c ->
            buildList {
                val indexes = columns.map(c::getColumnIndex)
                check(indexes[0] >= 0)
                fun text(column: Int): String = indexes[column].let { if (it < 0) "" else c.getString(it).orEmpty() }
                fun long(column: Int, fallback: Long): Long = indexes[column].let {
                    if (it < 0 || c.isNull(it)) fallback else c.getLong(it)
                }
                while (c.moveToNext()) {
                    job.ensureActive()
                    if (!budget.nextNode()) break
                    val child = text(0)
                    if (!SafLibraryPolicy.validDocumentId(child)) continue
                    val version = SafDocumentVersion(long(4, -1L), long(5, 0L))
                    add(Node(child, text(1), text(2), long(3, 0L).toInt(), version))
                }
            }
        }
    }

    private fun receipt(id: String): Receipt? {
        val raw = prefs.getString("doc:$id", null) ?: return null
        val row = JSONObject(raw)
        val name = row.getString("name")
        check(SafLibraryPolicy.safeFileName(name) == name)
        return Receipt(
            name, SafDocumentVersion(row.getLong("providerLength"), row.getLong("providerModified")),
            row.getLong("checkedAt"), row.getLong("blobLength"), row.getLong("blobModified"), row.getString("sha"),
        )
    }

    private fun safeTarget(id: String, name: String): File {
        val root = File(libraryRoot.canonicalFile, mirror.name)
        val localFolder = File(root, id)
        val target = File(localFolder, name)
        if (mirror.canonicalFile != root || localFolder.canonicalFile != localFolder ||
            target.canonicalFile != target) {
            throw SecurityException("Unsafe private library path")
        }
        return target
    }

    private fun syncDocument(
        tree: Uri, node: Node, id: String, name: String, old: Receipt?, budget: Budget, job: CoroutineContext,
        force: Boolean,
    ): Boolean {
        val local = safeTarget(id, old?.name ?: name)
        val now = System.currentTimeMillis()
        if (!SafLibraryPolicy.shouldRead(old?.version, node.version, local.isFile, old?.checkedAt ?: 0L, now, force)) {
            return false
        }
        if (old == null && local.exists()) throw IOException("Private book already exists")
        if (old != null && !matches(local, old)) throw IOException("Private book was changed locally")
        if (!budget.allowCopy(node.version.length)) return false

        val staging = safeTarget(".incoming", "temp.part").parentFile ?: error("Missing private staging folder")
        check(staging.isDirectory || staging.mkdirs())
        val partial = File.createTempFile("scan-", ".part", staging)
        try {
            val copied = copy(tree, node, partial, budget, job)
            return synchronized(registryLock) {
                job.ensureActive()
                if (!prefs.contains(treeKey(tree))) return@synchronized false
                if (old != null && !matches(local, old)) return@synchronized false
                if (old == null && local.exists()) return@synchronized false
                if (old != null && old.sha == copied.sha) {
                    val refreshed = old.copy(version = node.version, checkedAt = now)
                    if (!prefs.edit().putString("doc:$id", refreshed.encode()).commit()) {
                        throw IOException("Could not record linked scan")
                    }
                    return@synchronized false
                }
                check(local.parentFile?.isDirectory == true || local.parentFile?.mkdirs() == true)
                val next = Receipt(local.name, node.version, now, copied.bytes, partial.lastModified(), copied.sha)
                val key = "doc:$id"
                // Reserve a durable receipt before publication so a missing mirror never silently reappears.
                if (!prefs.edit().putString(key, next.encode()).commit()) {
                    throw IOException("Could not reserve linked copy")
                }
                try {
                    SafLibraryPolicy.publish(partial, local, replace = old != null)
                } catch (e: Exception) {
                    val restoreReceipt = prefs.edit()
                    if (old != null) restoreReceipt.putString(key, old.encode()) else restoreReceipt.remove(key)
                    if (!restoreReceipt.commit()) report("Could not restore linked-copy receipt", e)
                    throw e
                }
                // Some filesystems round rename timestamps, use the actual published metadata.
                if (next.blobModified != local.lastModified()) {
                    val actual = next.copy(blobModified = local.lastModified())
                    if (!prefs.edit().putString(key, actual.encode()).commit()) {
                        throw IOException("Could not verify linked-copy receipt")
                    }
                }
                true
            }
        } finally {
            if (partial.exists() && !partial.delete()) Log.w("AqlamSaf", "Could not clean temporary linked copy")
        }
    }

    private fun matches(local: File, receipt: Receipt) = local.isFile && local.length() == receipt.blobLength &&
        local.lastModified() == receipt.blobModified

    private fun copy(tree: Uri, node: Node, partial: File, budget: Budget, job: CoroutineContext): Copied {
        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, node.id)
        val hash = MessageDigest.getInstance("SHA-256")
        var bytes = 0L
        val input = resolver.openInputStream(uri) ?: throw IOException("Missing provider stream")
        input.use { stream ->
            partial.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    job.ensureActive()
                    val n = stream.read(buffer)
                    if (n < 0) break
                    if (n == 0) throw IOException("Provider stream did not advance")
                    budget.addBytes(n)
                    bytes += n
                    if (bytes > SafLibraryPolicy.MAX_FILE_BYTES) throw IOException("Linked file size limit exceeded")
                    hash.update(buffer, 0, n)
                    out.write(buffer, 0, n)
                }
                out.fd.sync()
            }
        }
        if (bytes == 0L || (node.version.length >= 0L && bytes != node.version.length)) {
            throw IOException("Incomplete provider stream")
        }
        return Copied(bytes, hex(hash.digest()))
    }

    private fun digest(bytes: ByteArray) = hex(MessageDigest.getInstance("SHA-256").digest(bytes))
    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
