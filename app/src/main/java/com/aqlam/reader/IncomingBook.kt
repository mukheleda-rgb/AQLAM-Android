package com.aqlam.reader

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Process
import android.provider.OpenableColumns
import android.util.Log
import java.io.File
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/** Entry from Android Files; never resolves a sender-supplied local path. */
class ExternalReadingActivity : MainActivity()

internal object IncomingBook {
    private const val MAX_BYTES = 250_000_000L
    private const val READ = Intent.FLAG_GRANT_READ_URI_PERMISSION

    suspend fun copy(context: Context, intent: Intent?): BookEntry? {
        var staging: File? = null
        try {
            if (intent?.action != Intent.ACTION_VIEW) return null
            val uri = intent.data ?: return null
            if (uri.scheme != "content" || uri.authority.isNullOrBlank() ||
                uri.authority == "${context.packageName}.books" || intent.flags and READ == 0
            ) return null
            if (context.checkUriPermission(uri, Process.myPid(), Process.myUid(), READ) !=
                PackageManager.PERMISSION_GRANTED
            ) return null
            val resolver = context.contentResolver
            val provider = resolver.getType(uri)
            val (displayName, size) = resolver.query(
                uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null, null, null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE)
                val name = if (nameColumn >= 0) cursor.getString(nameColumn) else null
                val size = if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) cursor.getLong(sizeColumn) else null
                name to size
            } ?: (null to null)
            val name = IncomingBookPolicy.safeName(intent.type ?: provider, displayName) ?: return null
            if (provider != null && provider.lowercase() in IncomingBookPolicy.advertisedTypes &&
                IncomingBookPolicy.safeName(provider, name) == null
            ) return null
            if (size != null && size > MAX_BYTES) return null

            val temp = File.createTempFile("incoming-book-", ".part", context.cacheDir)
            staging = temp
            val digest = MessageDigest.getInstance("SHA-256")
            val input = resolver.openInputStream(uri) ?: return null
            input.buffered().use { source ->
                temp.outputStream().buffered().use { output ->
                    val sample = ByteArray(1024)
                    var sampled = 0
                    while (sampled < sample.size) {
                        coroutineContext.ensureActive()
                        val read = source.read(sample, sampled, sample.size - sampled)
                        if (read <= 0) break
                        sampled += read
                    }
                    val header = sample.copyOf(sampled)
                    if (!IncomingBookPolicy.validHeader(name, header)) return null
                    var count = header.size.toLong()
                    output.write(header)
                    digest.update(header)
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = source.read(buffer)
                        if (read < 0) break
                        count += read
                        if (count > MAX_BYTES) return null
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                    }
                }
            }
            coroutineContext.ensureActive()
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            val library = File(context.filesDir, "books")
            val folder = File(library, "opened/$hash")
            require(folder.isDirectory || folder.mkdirs() || folder.isDirectory)
            // A repeat open of the same bytes/name reuses the existing copy and reading position.
            val target = File(folder, name)
            try {
                Files.move(temp.toPath(), target.toPath())
            } catch (_: FileAlreadyExistsException) {
                if (!target.isFile || target.length() != temp.length()) return null
            }
            return BookEntry(target.absolutePath, target.name, target.length(), target.lastModified())
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w("AQLAM", "Could not read a file opened from another app", error)
            return null
        } finally {
            staging?.delete()
        }
    }
}
