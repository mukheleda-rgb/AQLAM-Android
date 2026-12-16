package com.aqlam.reader

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.text.Html
import android.util.Log
import android.util.Xml
import androidx.annotation.RequiresApi
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import org.xmlpull.v1.XmlPullParser

private const val MAX_TEXT = 2_000_000
private const val MAX_XML = 16_000_000L
private const val TAG = "AQLAM-Index"
internal fun sharedBookAccess(context: Context): Boolean {
    val setting = context.getSharedPreferences("mira", Context.MODE_PRIVATE).all["legacyStorageEnabled"]
    if (setting == false) return false
    return if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
    else context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
}

internal class LibraryIndexWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val database = LibraryIndex.open(applicationContext)
        val prefix = File(applicationContext.filesDir, "books").canonicalPath.trimEnd(File.separatorChar) + File.separator
        val started = SystemClock.elapsedRealtime()
        fun timeLeft() = SystemClock.elapsedRealtime() - started < 6 * 60_000L
        fun root() = if (sharedBookAccess(applicationContext)) null else prefix
        var count = 0
        try {
            while (count < 64 && timeLeft()) {
                coroutineContext.ensureActive()
                val books = database.dao().pending(LIBRARY_INDEX_VERSION, root(), minOf(8, 64 - count))
                if (books.isEmpty()) return@withContext Result.success()
                for (book in books) {
                    coroutineContext.ensureActive()
                    if (!timeLeft()) break
                    count++
                    if (!book.path.startsWith(prefix) && !sharedBookAccess(applicationContext)) continue
                    val file = try { File(book.path).canonicalFile } catch (e: Exception) {
                        Log.w(TAG, "Could not resolve indexed book safely", e)
                        database.complete(book, null, shouldRetryAfterScan = true)
                        continue
                    }
                    if (file.path != book.path || (!file.path.startsWith(prefix) && !sharedBookAccess(applicationContext)) ||
                        !file.isFile || !file.canRead()) {
                        // Never follow a new symlink or bypass a revoked permission.
                        database.complete(book, null, shouldRetryAfterScan = true)
                        continue
                    }
                    val size = file.length()
                    val modified = file.lastModified()
                    if (size != book.size || modified != book.modified) {
                        database.updateVersion(book, size, modified)
                        continue
                    }
                    val text = try { indexBookText(file) } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "Could not index book contents (" + file.extension + ")", e)
                        AqlamErrorLog(applicationContext).record(AqlamErrorEvent.LIBRARY_INDEX, e)
                        null
                    }
                    coroutineContext.ensureActive()
                    val newSize = file.length()
                    val newModified = file.lastModified()
                    if (newSize == size && newModified == modified) {
                        database.complete(book, text, shouldRetryAfterScan = text == null)
                    } else database.updateVersion(book, newSize, newModified)
                }
            }
            if (database.dao().hasPending(LIBRARY_INDEX_VERSION, root())) Result.retry() else Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Library indexing stopped unexpectedly", e)
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}

private suspend fun indexBookText(file: File): String = when (BookFormats.normalize(file.extension)) {
    "epub" -> LargeText.readEpub(file, MAX_TEXT).text
    "pdf" -> if (Build.VERSION.SDK_INT >= 35 && file.length() <= 300_000_000L) indexPdf(file) else ""
    "cbz", "cbr", "djvu" -> "" // Title only, without OCR.
    "txt" -> indexPlainText(file)
    "html", "xhtml" -> {
        val html = file.bufferedReader().use { LargeText.bounded(it, MAX_TEXT) }
        coroutineContext.ensureActive()
        Html.fromHtml(readableEpubHtml(html), Html.FROM_HTML_MODE_LEGACY).toString()
    }
    "docx" -> ZipFile(file).use { zip ->
        val entry = zip.getEntry("word/document.xml") ?: return@use ""
        require(entry.size in 1L..MAX_XML)
        zip.getInputStream(entry).use { indexXml(it, word = true) }
    }
    "fb2" -> file.inputStream().use { indexXml(it, word = false) }
    in BookFormats.palm, "rtf", "doc" ->
        if (file.length() > 32_000_000L) "" else ExtraBooks.read(file, MAX_TEXT)
    else -> file.bufferedReader().use { LargeText.bounded(it, MAX_TEXT) }
}

private suspend fun indexPlainText(file: File): String {
    val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
    val content = try {
        InputStreamReader(file.inputStream(), decoder).use { LargeText.bounded(it, MAX_TEXT) }
    } catch (_: CharacterCodingException) { null }
    if (content != null && '\uFFFD' !in content) return content.removePrefix("\uFEFF")
    return file.bufferedReader(Charset.forName("windows-1256")).use { LargeText.bounded(it, MAX_TEXT) }
}

/** Guard actual XML input, also when a ZIP declares an inaccurate expansion size. */
private class BoundedXml(input: InputStream) : FilterInputStream(input) {
    private var count = 0L
    private fun account(bytes: Int): Int {
        if (bytes > 0) count += bytes
        require(count <= MAX_XML) { "XML exceeds the library indexing limit" }
        return bytes
    }
    override fun read(): Int = super.read().also { if (it >= 0) account(1) }
    override fun read(b: ByteArray, off: Int, len: Int): Int = account(super.read(b, off, len))
}

private val paragraphTags = setOf("p", "title", "subtitle", "section")
private suspend fun indexXml(input: InputStream, word: Boolean): String {
    val parser = Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        setInput(BoundedXml(input), null)
    }
    val result = StringBuilder()
    var events = 0
    var ignoredDepth = -1
    var textDepth = -1
    while (parser.eventType != XmlPullParser.END_DOCUMENT && result.length < MAX_TEXT) {
        if (events++ % 64 == 0) coroutineContext.ensureActive()
        when (parser.eventType) {
            XmlPullParser.START_TAG -> when {
                !word && parser.name == "binary" && ignoredDepth == -1 -> ignoredDepth = parser.depth
                word && parser.name == "t" -> textDepth = parser.depth
            }
            XmlPullParser.END_TAG -> when {
                parser.depth == ignoredDepth -> ignoredDepth = -1
                parser.depth == textDepth -> textDepth = -1
                ignoredDepth == -1 && parser.name in paragraphTags -> result.append('\n')
            }
            XmlPullParser.TEXT -> if (ignoredDepth == -1 && (!word || textDepth > 0)) {
                val text = parser.text.orEmpty()
                result.append(text, 0, minOf(text.length, MAX_TEXT - result.length))
            }
        }
        parser.next()
    }
    return result.toString()
}

@RequiresApi(35)
private suspend fun indexPdf(file: File): String {
    val output = StringBuilder()
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
        PdfRenderer(fd).use { renderer ->
            for (i in 0 until minOf(renderer.pageCount, 1000)) {
                coroutineContext.ensureActive()
                renderer.openPage(i).use { page ->
                    for (item in page.textContents) {
                        coroutineContext.ensureActive()
                        val remaining = MAX_TEXT - output.length
                        if (remaining <= 0) break
                        val text = item.text
                        output.append(text, 0, minOf(text.length, remaining))
                        if (output.length < MAX_TEXT) output.append(' ')
                    }
                }
                if (output.length >= MAX_TEXT) break
            }
        }
    }
    return output.toString()
}
