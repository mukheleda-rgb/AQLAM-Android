package com.aqlam.reader

import android.content.Context
import android.util.Log
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.nio.channels.Channels
import java.util.UUID
import java.util.concurrent.TimeUnit
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters

internal const val BOOK_TRASH_RETENTION_MS = 30L * 24L * 60L * 60L * 1000L
internal data class BookTrashEntry(val id: String, val originalPath: String, val name: String, val size: Long, val trashedAt: Long)
internal data class BookTrashRestore(val entry: BookTrashEntry, val restoredFile: File)

internal class BookTrash private constructor(
    private val root: File, private val library: File, private val now: () -> Long,
    private val report: (Exception) -> Unit,
) {
    constructor(context: Context, library: File) : this(
        File(context.filesDir.canonicalFile, "book-trash"), File(library.parentFile?.canonicalFile, library.name), System::currentTimeMillis,
        { Log.w("AQLAM", "Local book trash operation failed", it) },
    )
    internal constructor(root: File, library: File, now: () -> Long) : this(root, library, now, {})

    fun put(file: File): BookTrashEntry? = synchronized(lock) { attempt {
        if (!plainFile(file) || isInside(root, file) || !ensureDirectory(root)) return@attempt null
        val entry = BookTrashEntry(UUID.randomUUID().toString(), file.absolutePath, file.name, file.length(), now())
        if (!valid(entry)) return@attempt null
        val dir = File(root, entry.id)
        if (!dir.mkdir()) return@attempt null
        val payload = File(dir, PAYLOAD)
        val manifest = File(dir, META)
        val stamp = file.lastModified()
        try {
            copyNew(file, payload, entry.size)
            FileOutputStream(File(dir, "meta.tmp")).use { raw ->
                DataOutputStream(raw).apply {
                    writeUTF(entry.originalPath)
                    writeUTF(entry.name)
                    writeLong(entry.size)
                    writeLong(entry.trashedAt)
                    flush()
                }
                raw.fd.sync()
            }
            if (!File(dir, "meta.tmp").renameTo(manifest)) throw IOException("Cannot commit trash metadata")
            if (!plainFile(file) || file.length() != entry.size || file.lastModified() != stamp || !file.delete()) {
                throw IOException("Original was changed or cannot be removed")
            }
            entry
        } catch (error: Exception) {
            // If storage vanished after staging, keep the complete recovery copy.
            if (file.exists() || !manifest.exists()) erase(dir)
            throw error
        }
    } }

    fun list(): List<BookTrashEntry> = synchronized(lock) {
        attempt {
            if (!plainDirectory(root)) emptyList()
            else root.listFiles().orEmpty().mapNotNull { read(it) }.sortedByDescending { it.trashedAt }
        }.orEmpty()
    }

    fun restore(id: String): BookTrashRestore? = synchronized(lock) { attempt {
        val dir = directory(id) ?: return@attempt null
        val entry = read(dir) ?: return@attempt null
        if (entry.trashedAt <= now() - BOOK_TRASH_RETENTION_MS) return@attempt null
        val payload = File(dir, PAYLOAD)
        val original = File(entry.originalPath)
        val parent = original.parentFile
        val exact = if (parent != null && !isInside(root, original) && plainDirectory(parent)) {
            try {
                copyNew(payload, original, entry.size)
                original
            } catch (e: Exception) {
                report(e)
                null
            }
        } else null
        val restored = exact ?: restoreInLibrary(payload, entry) ?: return@attempt null
        if (!erase(dir)) report(IOException("Restored book but could not clean trash metadata"))
        BookTrashRestore(entry, restored)
    } }

    fun removeExpired(): List<BookTrashEntry> = expireWithMetadata {}

    /** Finish retryable metadata cleanup before erasing its last durable record. */
    internal fun expireWithMetadata(cleanup: (Set<String>) -> Unit): List<BookTrashEntry> = synchronized(lock) {
        val cutoff = now() - BOOK_TRASH_RETENTION_MS
        val snapshot = list()
        val expired = snapshot.filter { it.trashedAt <= cutoff }
        val retainedPaths = snapshot.filter { it.trashedAt > cutoff }.mapTo(HashSet()) { it.originalPath }
        val paths = expired.asSequence().map { it.originalPath }.filter { path ->
            path !in retainedPaths && Files.notExists(File(path).toPath(), LinkOption.NOFOLLOW_LINKS)
        }.toSet()
        if (paths.isNotEmpty()) cleanup(paths)
        expired.mapNotNull { remove(it.id) }
    }

    fun remove(id: String): BookTrashEntry? = synchronized(lock) { attempt {
        val dir = directory(id) ?: return@attempt null
        val entry = read(dir) ?: return@attempt null
        if (erase(dir)) entry else null
    } }

    private fun restoreInLibrary(payload: File, entry: BookTrashEntry): File? {
        if (!ensureDirectory(library) || isInside(root, library)) return null
        val ext = entry.name.substringAfterLast('.', "")
        val base = if (ext.isEmpty()) entry.name else entry.name.dropLast(ext.length + 1)
        for (i in 0..999) {
            val name = if (i == 0) entry.name else base.take(80) + " ($i)" + if (ext.isBlank()) "" else ".${ext.take(60)}"
            val target = File(library, name)
            if (target.exists() || Files.isSymbolicLink(target.toPath())) continue
            try {
                copyNew(payload, target, entry.size)
                return target
            } catch (_: java.nio.file.FileAlreadyExistsException) {
                continue
            }
        }
        return null
    }

    private fun directory(id: String): File? = if (uuid.matches(id) && plainDirectory(root)) File(root, id) else null

    private fun read(dir: File): BookTrashEntry? = attempt {
        val meta = File(dir, META)
        val payload = File(dir, PAYLOAD)
        if (!uuid.matches(dir.name) || !plainDirectory(dir) || dir.parentFile != root ||
            !plainFile(meta) || meta.length() !in 1..MAX_META_BYTES || !plainFile(payload)) return@attempt null
        DataInputStream(meta.inputStream().buffered()).use {
            BookTrashEntry(dir.name, it.readUTF(), it.readUTF(), it.readLong(), it.readLong())
                .takeIf { entry -> valid(entry) && entry.size == payload.length() && it.read() == -1 }
        }
    }

    private fun valid(entry: BookTrashEntry): Boolean {
        val path = File(entry.originalPath)
        return path.isAbsolute && path.absolutePath == path.toPath().normalize().toString() &&
            entry.originalPath.toByteArray().size <= 4_096 && entry.name.toByteArray().size <= 255 &&
            entry.name.isNotBlank() && entry.name != "." && entry.name != ".." && path.name == entry.name &&
            !entry.name.contains('\\') && entry.size >= 0 && entry.trashedAt > 0
    }

    private fun erase(dir: File): Boolean {
        if (!plainDirectory(dir) || dir.parentFile != root) return false
        // Do not recurse, follow links or touch the original path.
        val payload = File(dir, PAYLOAD)
        if (payload.exists() && !payload.delete()) return false
        for (name in listOf(META, "meta.tmp")) {
            val file = File(dir, name)
            if (file.exists()) file.delete()
        }
        dir.delete()
        return true
    }

    private fun copyNew(source: File, target: File, expected: Long) {
        val parent = target.parentFile ?: throw IOException("Invalid destination")
        if (!plainFile(source) || !plainDirectory(parent)) throw IOException("Unsafe trash transfer")
        var created = false
        try {
            java.nio.channels.FileChannel.open(target.toPath(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS).use { out ->
                created = true
                val count = Files.newInputStream(source.toPath(), LinkOption.NOFOLLOW_LINKS).use {
                    it.copyTo(Channels.newOutputStream(out))
                }
                if (count != expected) throw IOException("Book size changed during transfer")
                out.force(true)
            }
        } catch (error: Exception) {
            if (created) runCatching { target.delete() }
            throw error
        }
    }

    private inline fun <T> attempt(block: () -> T): T? = try {
        block()
    } catch (e: Exception) {
        report(e)
        null
    }

    private fun plainFile(file: File) = !Files.isSymbolicLink(file.toPath()) && file.isFile && file.canonicalFile == file.absoluteFile
    private fun plainDirectory(file: File) = !Files.isSymbolicLink(file.toPath()) && file.isDirectory && file.canonicalFile == file.absoluteFile
    private fun ensureDirectory(file: File): Boolean {
        if (file.exists() || Files.isSymbolicLink(file.toPath())) return plainDirectory(file)
        return file.mkdirs() && plainDirectory(file)
    }
    private fun isInside(dir: File, file: File) = file.canonicalFile.toPath().startsWith(dir.canonicalFile.toPath())

    companion object {
        private val lock = Any()
        private val uuid = Regex("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")
        private const val PAYLOAD = "payload"
        private const val META = "entry"
        private const val MAX_META_BYTES = 6_144L
    }
}

class BookTrashCleanupWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val context = applicationContext
        return try {
            val trash = BookTrash(context, File(context.filesDir, "books"))
            trash.expireWithMetadata { paths ->
                LibraryMetadata.removeBooks(
                    context.getSharedPreferences("mira", Context.MODE_PRIVATE),
                    context.getSharedPreferences("reading", Context.MODE_PRIVATE),
                    context.filesDir, paths,
                )
                BookIdentityRegistry(context).forget(paths)
            }
            Result.success()
        } catch (e: Exception) {
            Log.w("AQLAM", "Book trash cleanup could not finish", e)
            Result.retry()
        }
    }

    companion object {
        fun enqueue(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "aqlam-book-trash-cleanup", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<BookTrashCleanupWorker>(1, TimeUnit.DAYS).build(),
            )
        }
    }
}
