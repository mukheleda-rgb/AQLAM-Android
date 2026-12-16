package com.aqlam.reader

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.format.DateTimeFormatterBuilder

internal enum class AqlamErrorEvent {
    IMPORT, SCAN, LIBRARY_INDEX, READER, DOWNLOAD, BACKUP_EXPORT, BACKUP_RESTORE, SETTINGS, ASSET, APP_CRASH,
}

/** Stores diagnostics outside app backup, and never uses user data to construct entries. */
internal class AqlamErrorLog internal constructor(
    private val directory: File,
    private val clock: () -> Instant = { Instant.now() },
    private val segmentLimit: Int = 64 * 1024,
) {
    constructor(context: Context) : this(File(context.noBackupFilesDir, "diagnostics"))

    /** Best-effort: any log failure must not replace the error that the caller is handling. */
    fun record(event: AqlamErrorEvent, throwable: Throwable? = null): Boolean = try {
        val bytes = "\n${utc.format(clock())}\t${event.name}\t${Failure.from(throwable).name}\n"
            .toByteArray(Charsets.US_ASCII)
        synchronized(lock) {
            check(segmentLimit >= bytes.size)
            if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
                throw IOException("Cannot create diagnostics directory")
            }
            val active = File(directory, ACTIVE)
            if (active.length() > segmentLimit - bytes.size) {
                Files.move(
                    active.toPath(), File(directory, PREVIOUS).toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE,
                )
            }
            FileOutputStream(active, true).use {
                it.write(bytes)
                it.fd.sync()
            }
        }
        true
    } catch (_: Exception) {
        false
    }

    /** Takes a bounded snapshot before writing so a slow document provider never blocks recording. */
    fun export(output: OutputStream) {
        val lines = synchronized(lock) {
            listOf(PREVIOUS, ACTIVE).flatMap { name ->
                val file = File(directory, name)
                if (!file.isFile) emptyList()
                else file.inputStream().use { input ->
                    // Only complete, known-format rows are exported; discard invalid or torn records.
                    input.readNBytesCompat(segmentLimit).toString(Charsets.US_ASCII)
                        .substringBeforeLast('\n', "").lineSequence().filter { row.matches(it) }.toList()
                }
            }
        }
        output.write("AQLAM diagnostics v1 (UTC)\n".toByteArray(Charsets.US_ASCII))
        lines.forEach { output.write((it + "\n").toByteArray(Charsets.US_ASCII)) }
        output.flush()
    }

    private enum class Failure {
        NONE, NOT_FOUND, TIMEOUT, IO, SECURITY, INVALID_STATE, INVALID_ARGUMENT, OUT_OF_MEMORY, OTHER;

        companion object {
            fun from(error: Throwable?): Failure = when (error) {
                null -> NONE
                is java.io.FileNotFoundException -> NOT_FOUND
                is java.net.SocketTimeoutException, is java.util.concurrent.TimeoutException -> TIMEOUT
                is IOException -> IO
                is SecurityException -> SECURITY
                is IllegalStateException -> INVALID_STATE
                is IllegalArgumentException -> INVALID_ARGUMENT
                is OutOfMemoryError -> OUT_OF_MEMORY
                else -> OTHER
            }
        }
    }

    private companion object {
        // All writers live in the default app process; hold one lock across instances and rotation.
        val lock = Any()
        const val ACTIVE = "errors-current.log"
        const val PREVIOUS = "errors-previous.log"
        val utc = DateTimeFormatterBuilder().appendInstant(3).toFormatter()
        val row = Regex(
            "[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}\\.[0-9]{3}Z\\t" +
                AqlamErrorEvent.entries.joinToString("|", "(", ")") + "\\t" +
                Failure.entries.joinToString("|", "(", ")"),
        )
    }
}

// InputStream.readNBytes is not part of the Android 26 API.
private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
    val data = ByteArray(limit)
    var offset = 0
    while (offset < limit) {
        val count = read(data, offset, limit - offset)
        if (count <= 0) break
        offset += count
    }
    return if (offset == limit) data else data.copyOf(offset)
}
