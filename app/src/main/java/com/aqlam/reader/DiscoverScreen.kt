package com.aqlam.reader

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.text.Html
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Components keep their existing callbacks and state; only the Discover layout moves here. */
@Composable
internal fun DiscoverScreen(
    download: @Composable (Modifier) -> Unit,
    scan: @Composable (Modifier) -> Unit,
    online: @Composable () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        download(Modifier.weight(1f))
        scan(Modifier.weight(1f))
    }
    online()
}

private data class OnlineBook(
    val title: String,
    val author: String,
    val description: String,
    val url: String,
    val cover: String,
    val download: String,
    val date: String,
)

private fun getJson(url: String): JSONObject {
    val connection = URL(url).openConnection() as HttpURLConnection
    connection.connectTimeout = 12000
    connection.readTimeout = 15000
    connection.setRequestProperty("User-Agent", "AQLAM Android/0.6")
    return try {
        connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
    } finally {
        connection.disconnect()
    }
}

private fun onlineSearch(query: String, latest: Boolean): List<OnlineBook> {
    val q = URLEncoder.encode(query, "UTF-8")
    val sort = if (latest) "&orderBy=newest" else ""
    val data = getJson("https://www.googleapis.com/books/v1/volumes?q=$q&maxResults=12$sort")
    val rows = data.optJSONArray("items") ?: JSONArray()
    return List(rows.length()) { i ->
        val volume = rows.getJSONObject(i).optJSONObject("volumeInfo") ?: JSONObject()
        OnlineBook(
            volume.optString("title"), volume.optJSONArray("authors")?.optString(0).orEmpty(),
            Html.fromHtml(volume.optString("description"), 0).toString(),
            volume.optString("infoLink").replace("http://", "https://"),
            volume.optJSONObject("imageLinks")?.optString("thumbnail")?.replace("http://", "https://").orEmpty(),
            "", volume.optString("publishedDate"),
        )
    }
}

private fun openLibrary(query: String, latest: Boolean): List<OnlineBook> {
    val q = URLEncoder.encode(query, "UTF-8")
    val sort = if (latest) "&sort=new" else ""
    val data = getJson("https://openlibrary.org/search.json?q=$q&limit=12&fields=" +
        "key,title,author_name,first_publish_year,cover_i$sort")
    val rows = data.optJSONArray("docs") ?: JSONArray()
    return List(rows.length()) { i ->
        val row = rows.getJSONObject(i)
        val cover = if (row.has("cover_i")) "https://covers.openlibrary.org/b/id/${row.optInt("cover_i")}-M.jpg" else ""
        OnlineBook(
            row.optString("title"), row.optJSONArray("author_name")?.optString(0).orEmpty(), "",
            "https://openlibrary.org" + row.optString("key"), cover, "", row.optString("first_publish_year"),
        )
    }
}

private fun freeBooks(query: String): List<OnlineBook> {
    val data = getJson("https://gutendex.com/books/?search=" + URLEncoder.encode(query, "UTF-8"))
    val rows = data.optJSONArray("results") ?: JSONArray()
    return List(minOf(rows.length(), 12)) { i ->
        val row = rows.getJSONObject(i)
        val formats = row.optJSONObject("formats") ?: JSONObject()
        OnlineBook(
            row.optString("title"), row.optJSONArray("authors")?.optJSONObject(0)?.optString("name").orEmpty(),
            row.optJSONArray("summaries")?.optString(0).orEmpty(),
            "https://www.gutenberg.org/ebooks/" + row.optInt("id"), formats.optString("image/jpeg"),
            if (row.optBoolean("copyright", true)) "" else formats.optString("application/epub+zip"), "",
        )
    }
}

private fun wikiBooks(query: String, arabic: Boolean): List<OnlineBook> {
    val host = if (arabic) "ar.wikisource.org" else "en.wikisource.org"
    val q = URLEncoder.encode(query, "UTF-8")
    val data = getJson(
        "https://$host/w/api.php?action=query&list=search&format=json&srlimit=15&srnamespace=0&srsearch=$q",
    )
    val rows = data.optJSONObject("query")?.optJSONArray("search") ?: JSONArray()
    return List(rows.length()) { i ->
        val row = rows.getJSONObject(i)
        OnlineBook(
            row.optString("title"), "Wikisource", Html.fromHtml(row.optString("snippet"), 0).toString(),
            "https://$host/?curid=" + row.optLong("pageid"), "", "", "",
        )
    }
}

private fun archiveBooks(query: String): List<OnlineBook> {
    val terms = query.trim().replace(Regex("[^\\p{L}\\p{N} ._-]"), " ").take(100)
    val q = URLEncoder.encode("mediatype:texts AND collection:opensource AND ($terms)", "UTF-8")
    val data = getJson("https://archive.org/advancedsearch.php?q=$q&fl%5B%5D=identifier&fl%5B%5D=title" +
        "&fl%5B%5D=creator&fl%5B%5D=year&rows=15&output=json")
    val rows = data.optJSONObject("response")?.optJSONArray("docs") ?: JSONArray()
    return (0 until rows.length()).mapNotNull { i ->
        val row = rows.optJSONObject(i) ?: return@mapNotNull null
        val id = row.optString("identifier")
        if (!id.matches(Regex("[a-zA-Z0-9._-]+"))) return@mapNotNull null
        OnlineBook(
            row.optString("title"), row.optString("creator"), "Internet Archive • check access and rights at source",
            "https://archive.org/details/$id", "https://archive.org/services/img/$id", "", row.optString("year"),
        )
    }
}

private fun discoverBooks(mode: Int, query: String, arabic: Boolean): List<OnlineBook> = when (mode) {
    1 -> freeBooks(query)
    3 -> wikiBooks(query, arabic)
    4 -> openLibrary(query, false)
    5 -> onlineSearch(query, false)
    6 -> archiveBooks(query)
    else -> {
        val latest = mode == 2
        val primary = try { onlineSearch(query, latest) } catch (_: Exception) { emptyList() }
        primary.ifEmpty { openLibrary(query, latest) }
    }
}

@Composable
internal fun OnlineBooks(arabic: Boolean, opacity: Float, downloads: BookDownloads) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("science") }
    var submitted by remember { mutableStateOf(query) }
    var mode by remember { mutableIntStateOf(0) }
    var revision by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf(emptyList<OnlineBook>()) }
    var selected by remember { mutableStateOf<OnlineBook?>(null) }
    var status by remember { mutableStateOf("") }
    val sourceLabels = if (arabic) {
        listOf("اقتراحات", "Gutenberg", "الأحدث", "ويكي مصدر", "Open Library", "Google Books", "Internet Archive")
    } else {
        listOf("Suggested", "Gutenberg", "Latest", "Wikisource", "Open Library", "Google Books", "Internet Archive")
    }

    LaunchedEffect(submitted, mode, revision) {
        loading = true
        error = false
        results = emptyList()
        try {
            results = withContext(Dispatchers.IO) { discoverBooks(mode, submitted, arabic) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = true
        } finally {
            loading = false
        }
    }

    Text(
        if (arabic) "اكتشف كتباً من الإنترنت" else "Discover books online",
        style = MaterialTheme.typography.titleLarge,
    )
    OutlinedTextField(
        query, { query = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
        label = { Text(if (arabic) "المجال أو اسم الكتاب" else "Topic or title") },
    )
    Button(onClick = { submitted = query.trim().ifEmpty { "science" }; revision++ }) {
        Text(if (arabic) "بحث" else "Search")
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        sourceLabels.forEachIndexed { i, label ->
            FilterChip(selected = mode == i, onClick = { mode = i }, label = { Text(label) })
        }
    }
    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (error) TextButton(onClick = { revision++ }) {
        Text(if (arabic) "تعذر الاتصال • إعادة المحاولة" else "Connection failed • Retry")
    }
    if (!loading && !error && results.isEmpty()) Text(if (arabic) "لا توجد نتائج" else "No results")
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(results) { book ->
            DiscoverBookCard(book, opacity) {
                selected = book
                status = ""
            }
        }
    }
    selected?.let { book ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(book.title) },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    Text(book.author)
                    Text(book.date)
                    Text(book.description.ifBlank {
                        if (arabic) "لا يتوفر وصف من المصدر" else "No description available"
                    })
                    Text(status)
                }
            },
            confirmButton = {
                Column {
                    if (book.download.startsWith("https://")) TextButton(onClick = {
                        status = try {
                            downloads.enqueue(book.title, book.download)
                            if (arabic) "أضيف إلى مدير التنزيلات" else "Added to downloads"
                        } catch (_: Exception) {
                            if (arabic) "تعذر بدء التنزيل" else "Unable to start download"
                        }
                    }) { Text(if (arabic) "تحميل في الخلفية" else "Download in background") }
                    TextButton(onClick = {
                        query = book.author.ifBlank { book.title }
                        submitted = query
                        revision++
                        selected = null
                    }) { Text(if (arabic) "كتب مشابهة" else "Similar books") }
                    TextButton(onClick = {
                        try {
                            if (book.url.startsWith("https://")) {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(book.url)))
                            }
                        } catch (_: Exception) {
                            // Same best-effort link behavior as the existing Discover surface.
                        }
                    }) { Text(if (arabic) "المصدر" else "Source") }
                }
            },
            dismissButton = {
                TextButton(onClick = { selected = null }) { Text(if (arabic) "إغلاق" else "Close") }
            },
        )
    }
}

@Composable
private fun DiscoverBookCard(book: OnlineBook, opacity: Float, open: () -> Unit) {
    Card(
        onClick = open, modifier = Modifier.width(155.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = opacity),
        ),
    ) {
        Column(Modifier.padding(8.dp)) {
            val cover by produceState<Bitmap?>(null, book.cover) {
                if (book.cover.startsWith("https://")) {
                    value = withContext(Dispatchers.IO) {
                        try {
                            val connection = URL(book.cover).openConnection()
                            connection.connectTimeout = 8000
                            connection.readTimeout = 8000
                            connection.getInputStream().use { BitmapFactory.decodeStream(it) }
                        } catch (_: Exception) {
                            null
                        }
                    }
                }
            }
            Box(
                Modifier.fillMaxWidth().height(150.dp).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                val image = cover
                if (image != null) {
                    Image(image.asImageBitmap(), book.title, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                } else Text("BOOK")
            }
            Text(book.title, maxLines = 2)
            Text(book.author, maxLines = 1, style = MaterialTheme.typography.bodySmall)
            Text(book.date, style = MaterialTheme.typography.bodySmall)
            Text(book.description, maxLines = 3, style = MaterialTheme.typography.bodySmall)
        }
    }
}
