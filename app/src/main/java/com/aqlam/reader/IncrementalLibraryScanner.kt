package com.aqlam.reader

import java.io.File
import java.io.IOException
import java.util.ArrayDeque
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.coroutineContext

internal const val LIBRARY_SCAN_INTERVAL_MS = 60L * 60L * 1000L
private const val FULL_RELIST_INTERVAL_MS = 12L * LIBRARY_SCAN_INTERVAL_MS
private const val DIRECTORY_MTIME_SAFETY_MS = 2_000L

internal fun shouldStartLibraryScan(lastStartedMillis: Long?, nowMillis: Long, forced: Boolean): Boolean =
    forced || lastStartedMillis == null || nowMillis < lastStartedMillis ||
        nowMillis - lastStartedMillis >= LIBRARY_SCAN_INTERVAL_MS

internal data class ScannedLibraryBook(val path: String, val name: String, val size: Long, val modified: Long)

internal object FileScanPolicy {
    fun includeName(name: String): Boolean = name.isNotEmpty() && !name.startsWith(".")

    // The canonical path may contain more segments than the relative root path.
    fun includeSegments(segments: List<String>): Boolean {
        if (segments.any { it.isNotEmpty() && !includeName(it) }) return false
        return segments.zipWithNext().none { (a, b) ->
            a.equals("Android", ignoreCase = true) && b.equals("data", ignoreCase = true)
        }
    }
}

internal class IncrementalLibraryScanner(
    private val clockMillis: () -> Long = System::currentTimeMillis,
    private val readDirectory: (File) -> Array<File>? = File::listFiles,
    private val onError: (String, Exception?) -> Unit = { _, _ -> },
) {
    private data class DirectoryMemo(val modified: Long, val listedAt: Long, val names: List<String>)
    private data class Pending(val file: File, val root: Boolean)
    private val mutex = Mutex()
    private var directories = emptyMap<String, DirectoryMemo>()
    private var books = emptyMap<String, ScannedLibraryBook>()

    suspend fun scan(roots: List<File>, force: Boolean, supports: (String) -> Boolean): List<ScannedLibraryBook> {
        val job = coroutineContext
        return mutex.withLock {
            val now = clockMillis()
            val nextDirectories = HashMap<String, DirectoryMemo>()
            val nextBooks = LinkedHashMap<String, ScannedLibraryBook>()
            val seen = HashSet<String>()
            val queue = ArrayDeque<Pending>()
            roots.forEach { queue.addLast(Pending(it, true)) }
            while (queue.isNotEmpty()) {
                job.ensureActive()
                val pending = queue.removeLast()
                val original = pending.file
                if (!pending.root && !FileScanPolicy.includeName(original.name)) continue
                try {
                    val canonical = original.canonicalFile
                    // Reject link aliases discovered below a root. Roots themselves may be Android aliases.
                    if (!pending.root && original.absolutePath != canonical.path) continue
                    val path = canonical.path
                    if (!FileScanPolicy.includeSegments(path.split(File.separatorChar)) || !seen.add(path)) continue

                    if (canonical.isDirectory) {
                        val stamp = canonical.lastModified()
                        val memo = directories[path]
                        val reusable = !force && memo != null && stamp > 0L && stamp == memo.modified &&
                            memo.listedAt >= stamp && memo.listedAt - stamp > DIRECTORY_MTIME_SAFETY_MS &&
                            now >= memo.listedAt && now - memo.listedAt < FULL_RELIST_INTERVAL_MS
                        val directory = if (reusable) memo else {
                            val names = readDirectory(canonical)?.mapNotNull { child ->
                                job.ensureActive()
                                child.name.takeIf { FileScanPolicy.includeName(it) &&
                                    (supports(child.extension) || child.isDirectory) }
                            }
                            if (names == null) {
                                onError("Library directory could not be listed", null)
                                // Retry next time. Known descendants can still be probed during a transient list error.
                                if (memo != null) nextDirectories[path] = memo.copy(modified = -1L)
                                memo?.copy(modified = -1L)
                            } else DirectoryMemo(stamp, now, names)
                        }
                        if (directory != null) {
                            nextDirectories[path] = directory
                            // Probe known descendants even if this directory's own entry list was unchanged.
                            for (name in directory.names) queue.addLast(Pending(File(canonical, name), false))
                        }
                    } else if (canonical.isFile && supports(canonical.extension)) {
                        val modified = canonical.lastModified()
                        val size = canonical.length()
                        val previous = books[path]
                        nextBooks[path] = if (previous != null && previous.size == size && previous.modified == modified) {
                            previous
                        } else ScannedLibraryBook(path, canonical.name, size, modified)
                    }
                } catch (e: IOException) {
                    onError("Library path could not be resolved", e)
                } catch (e: SecurityException) {
                    onError("Library path is not accessible", e)
                }
            }
            job.ensureActive()
            directories = nextDirectories
            books = nextBooks
            nextBooks.values.toList()
        }
    }
}
