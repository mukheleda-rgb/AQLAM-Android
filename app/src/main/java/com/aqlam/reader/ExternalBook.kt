package com.aqlam.reader

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import java.io.File
import kotlin.coroutines.coroutineContext

internal object ExternalBook {
    private const val MAX_BYTES = 250_000_000L
    private const val CACHE_MAX_AGE = 86_400_000L

    fun mime(name: String): String = when (val extension = BookFormats.normalize(File(name).extension)) {
        "djvu" -> "image/vnd.djvu"
        "doc" -> "application/msword"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "epub" -> "application/epub+zip"
        "pdf" -> "application/pdf"
        "azw3" -> "application/vnd.amazon.mobi8-ebook"
        "mobi", "azw" -> "application/x-mobipocket-ebook"
        "cbz" -> "application/vnd.comicbook+zip"
        "cbr" -> "application/vnd.comicbook-rar"
        "fb2" -> "application/x-fictionbook+xml"
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
    }

    fun viewIntent(uri: Uri, name: String): Intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mime(name))
        clipData = ClipData.newRawUri(name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    suspend fun prepare(context: Context, file: File): Uri? {
        var target: File? = null
        var prepared = false
        try {
            val source = file.canonicalFile
            require(source.isFile && source.length() > 0)
            val ownLibrary = File(context.filesDir, "books").canonicalFile
            if (source.path.startsWith(ownLibrary.path + File.separator)) {
                return FileProvider.getUriForFile(context, context.packageName + ".books", source)
            }
            require(source.length() <= MAX_BYTES)
            val dir = File(context.cacheDir, "external_books")
            require(dir.isDirectory || dir.mkdirs())
            val cutoff = System.currentTimeMillis() - CACHE_MAX_AGE
            dir.listFiles()?.filter { it.isFile && it.lastModified() < cutoff }?.forEach { it.delete() }
            val safe = file.name.replace(Regex("[^\\p{L}\\p{N}._ -]"), "_").takeLast(140)
            val cached = File(dir, "${java.util.UUID.randomUUID()}-$safe")
            target = cached
            copyBounded(source, cached)
            val uri = FileProvider.getUriForFile(context, context.packageName + ".books", cached)
            prepared = true
            return uri
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w("AQLAM", "Could not prepare book for an external reader", error)
            return null
        } finally {
            if (!prepared) target?.delete()
        }
    }

    private suspend fun copyBounded(file: File, target: File) {
        file.inputStream().use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    coroutineContext.ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    require(total <= MAX_BYTES)
                    output.write(buffer, 0, read)
                }
                require(total > 0)
            }
        }
    }
}
