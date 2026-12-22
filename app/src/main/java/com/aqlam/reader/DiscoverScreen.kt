package com.aqlam.reader

import android.content.Intent
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import android.util.LruCache
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.delay
import java.time.LocalDate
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
import androidx.compose.foundation.lazy.LazyColumn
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
        connection.inputStream.use { JSONObject(StageOneLogic.strictUtf8(StageOneLogic.readBytes(it, 2_000_000))) }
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

private fun freeBooks(query: String, topic: Boolean = false): List<OnlineBook> {
    val parameter = if (topic) "topic" else "search"
    val data = getJson("https://gutendex.com/books/?$parameter=" + URLEncoder.encode(query, "UTF-8"))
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
        val primary = try {
            onlineSearch(query, latest)
        } catch (error: Exception) {
            Log.w("AQLAM", "Google Books search failed; trying Open Library", error)
            emptyList()
        }
        primary.ifEmpty { openLibrary(query, latest) }
    }
}

private data class DiscoverShelf(val picks: List<OnlineBook>, val newest: List<OnlineBook>)

private fun OnlineBook.key(): String = url.ifBlank { "$title|$author" }

private fun List<OnlineBook>.clean(): List<OnlineBook> =
    filter { it.title.isNotBlank() && it.url.startsWith("https://") }.distinctBy { it.key() }

private fun cachedBooks(value: JSONArray): List<OnlineBook> =
    (0 until minOf(value.length(), 20)).mapNotNull { index ->
        val row = value.optJSONObject(index) ?: return@mapNotNull null
        OnlineBook(row.optString("title"), row.optString("author"), row.optString("description"),
            row.optString("url"), row.optString("cover"), row.optString("download"), row.optString("date"))
    }.clean()

private fun bookJson(books: List<OnlineBook>): JSONArray = JSONArray(books.map { book ->
    JSONObject().put("title", book.title.take(400)).put("author", book.author.take(300))
        .put("description", book.description.take(1800)).put("url", book.url)
        .put("cover", book.cover).put("download", book.download).put("date", book.date)
})

private fun readShelf(cache: SharedPreferences, key: String): DiscoverShelf? = try {
    cache.getString(key, null)?.let { raw ->
        val json = JSONObject(raw)
        DiscoverShelf(cachedBooks(json.getJSONArray("picks")), cachedBooks(json.getJSONArray("newest")))
    }
} catch (error: Exception) {
    Log.w("AQLAM", "Could not read discovery cache", error)
    null
}

private fun saveShelf(cache: SharedPreferences, key: String, shelf: DiscoverShelf, day: Long) {
    val data = JSONObject().put("picks", bookJson(shelf.picks)).put("newest", bookJson(shelf.newest))
    cache.edit().putString(key, data.toString()).putLong("day:$key", day).apply()
}

private fun fetchShelf(category: DiscoverCategory, arabic: Boolean, previous: DiscoverShelf?): DiscoverShelf {
    fun attempt(load: () -> List<OnlineBook>): List<OnlineBook>? = try {
        load().clean()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.w("AQLAM", "Book shelf source unavailable", error)
        null
    }
    if (category.id == "free") {
        val books = attempt { freeBooks(category.subject, topic = true) }
            ?: previous?.picks ?: emptyList()
        return DiscoverShelf(books, emptyList())
    }
    val query = "subject:" + category.subject
    val local = if (arabic) attempt { onlineSearch(category.ar, false) }.orEmpty() else emptyList()
    val primary = attempt { discoverBooks(0, query, arabic) }.orEmpty()
    val picks = (local.take(4) + primary).clean().take(12).ifEmpty { previous?.picks.orEmpty() }
    val newest = attempt { discoverBooks(2, query, arabic) }
        ?.filter { it.date.isNotBlank() }?.take(6)?.ifEmpty { previous?.newest.orEmpty() }
        ?: previous?.newest.orEmpty()
    return DiscoverShelf(picks, newest)
}

private val coverPermits = Semaphore(4)
private val coverCache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
}

@Composable
private fun DiscoverCover(book: OnlineBook, modifier: Modifier = Modifier) {
    val cover by produceState<Bitmap?>(null, book.cover) {
        value = null
        if (!book.cover.startsWith("https://")) return@produceState
        value = withContext(Dispatchers.IO) {
            coverCache.get(book.cover) ?: coverPermits.withPermit {
                coverCache.get(book.cover) ?: try {
                    val connection = URL(book.cover).openConnection() as HttpURLConnection
                    connection.connectTimeout = 8000
                    connection.readTimeout = 8000
                    try {
                        val bytes = connection.inputStream.use { StageOneLogic.readBytes(it, 3_000_000) }
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                        var sample = 1
                        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 500) sample *= 2
                        val options = BitmapFactory.Options().apply { inSampleSize = sample }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.also {
                            coverCache.put(book.cover, it)
                        }
                    } finally {
                        connection.disconnect()
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w("AQLAM", "Could not load discovery cover", error)
                    null
                }
            }
        }
    }
    Box(modifier.background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center) {
        val image = cover
        if (image != null) {
            Image(image.asImageBitmap(), book.title, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        } else Text(book.title.take(64), Modifier.padding(8.dp),
            color = MaterialTheme.colorScheme.onPrimaryContainer, maxLines = 4)
    }
}

@Composable
private fun DiscoverBookCard(book: OnlineBook, opacity: Float, open: () -> Unit) {
    Card(onClick = open, modifier = Modifier.width(126.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = opacity.coerceIn(.35f, 1f))
        )) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            DiscoverCover(book, Modifier.fillMaxWidth().height(156.dp))
            Text(book.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall)
            Text(book.author, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall)
            if (book.date.isNotBlank()) Text(book.date, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun DiscoverBookRow(books: List<OnlineBook>, opacity: Float, open: (OnlineBook) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(books, key = { it.key() }) { book -> DiscoverBookCard(book, opacity) { open(book) } }
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun FeaturedBook(
    book: OnlineBook, arabic: Boolean, opacity: Float, rotate: () -> Unit, open: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().combinedClickable(onClick = open,
            onLongClickLabel = if (arabic) "كتاب آخر" else "Another book",
            onLongClick = rotate, onDoubleClick = open),
        shape = RoundedCornerShape(36.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = opacity.coerceIn(.45f, .95f))
        ),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = .45f))
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (arabic) "كتاب تحت الضوء" else "Book spotlight",
                    Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = rotate) { Text(if (arabic) "تغيير" else "Refresh") }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DiscoverCover(book, Modifier.width(92.dp).height(130.dp))
                Column(Modifier.weight(1f)) {
                    Text(book.title, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                    if (book.author.isNotBlank()) Text(book.author, style = MaterialTheme.typography.labelMedium)
                    Text(book.description.ifBlank {
                        if (arabic) "النبذة غير متوفرة من المصدر. اضغط لعرض تفاصيل الكتاب."
                        else "No synopsis from the source. Tap for book details."
                    }, maxLines = 4, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
internal fun OnlineBooks(arabic: Boolean, opacity: Float, downloads: BookDownloads, prefs: SharedPreferences) {
    val context = LocalContext.current
    val cache = remember(context) { context.getSharedPreferences("discover_catalog_v1", Context.MODE_PRIVATE) }
    var query by rememberSaveable { mutableStateOf("") }
    var submitted by rememberSaveable { mutableStateOf("") }
    var mode by rememberSaveable { mutableIntStateOf(0) }
    var revision by rememberSaveable { mutableIntStateOf(0) }
    var catalogRevision by rememberSaveable { mutableIntStateOf(0) }
    var day by remember { mutableStateOf(LocalDate.now().toEpochDay()) }
    var categoryChoices by remember {
        val saved = (prefs.all["discoverDailyCategories"] as? Set<*>)?.filterIsInstance<String>()?.toSet()
        mutableStateOf(DiscoverRotation.validSelection(saved ?: DiscoverRotation.defaults))
    }
    var dailyRevision by remember { mutableIntStateOf((prefs.all["discoverDailyRevision"] as? Int) ?: 0) }
    var featuredRevision by remember { mutableIntStateOf((prefs.all["discoverFeaturedRevision"] as? Int) ?: 0) }
    var choicesOpen by remember { mutableStateOf(false) }
    var expandedCategory by remember { mutableStateOf<DiscoverCategory?>(null) }
    var showSources by remember { mutableStateOf(false) }
    val shelves = remember(arabic) { mutableStateMapOf<String, DiscoverShelf>() }
    var pending by remember { mutableStateOf(emptySet<String>()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf(emptyList<OnlineBook>()) }
    var selected by remember { mutableStateOf<OnlineBook?>(null) }
    var status by remember { mutableStateOf("") }
    val sourceLabels = if (arabic) {
        listOf("اقتراحات", "Gutenberg", "الأحدث", "ويكي مصدر", "Open Library", "Google Books", "Internet Archive")
    } else listOf("Suggested", "Gutenberg", "Latest", "Wikisource", "Open Library", "Google Books", "Internet Archive")

    LaunchedEffect(Unit) {
        while (true) {
            day = LocalDate.now().toEpochDay()
            delay(60_000)
        }
    }
    LaunchedEffect(arabic, day, catalogRevision) {
        val prefix = if (arabic) "ar:" else "en:"
        pending = DiscoverRotation.categories.map { it.id }.toSet()
        val permits = Semaphore(3)
        coroutineScope {
            DiscoverRotation.categories.forEach { category ->
                launch {
                    val key = prefix + category.id
                    val previous = withContext(Dispatchers.IO) { readShelf(cache, key) }
                    if (previous != null) shelves[category.id] = previous
                    val fresh = cache.getLong("day:$key", Long.MIN_VALUE) == day
                    if (!fresh || previous == null || catalogRevision > 0) {
                        val shelf = permits.withPermit {
                            withContext(Dispatchers.IO) {
                                fetchShelf(category, arabic, previous).also {
                                    if (it.picks.isNotEmpty() || it.newest.isNotEmpty()) {
                                        saveShelf(cache, key, it, day)
                                    }
                                }
                            }
                        }
                        shelves[category.id] = shelf
                    }
                    pending = pending - category.id
                }
            }
        }
    }
    LaunchedEffect(submitted, mode, revision, arabic) {
        results = emptyList()
        error = false
        loading = false
        if (submitted.isBlank()) return@LaunchedEffect
        loading = true
        try {
            results = withContext(Dispatchers.IO) { discoverBooks(mode, submitted, arabic).clean() }
        } catch (errorValue: CancellationException) {
            throw errorValue
        } catch (errorValue: Exception) {
            Log.w("AQLAM", "Discovery search failed", errorValue)
            error = true
        } finally {
            loading = false
        }
    }
    fun open(book: OnlineBook) {
        selected = book
        status = ""
    }
    fun rotateDaily() {
        dailyRevision = DiscoverRotation.nextRevision(dailyRevision)
        prefs.edit().putInt("discoverDailyRevision", dailyRevision).apply()
    }
    fun rotateFeatured() {
        featuredRevision = DiscoverRotation.nextRevision(featuredRevision)
        prefs.edit().putInt("discoverFeaturedRevision", featuredRevision).apply()
    }

    OutlinedTextField(query, {
        query = it.take(160)
        if (query.isBlank()) submitted = ""
    }, modifier = Modifier.fillMaxWidth(), singleLine = true,
        shape = RoundedCornerShape(24.dp),
        label = { Text(if (arabic) "ابحث عن كتاب أو مؤلف" else "Search for a book or author") },
        trailingIcon = {
            TextButton(onClick = { showSources = !showSources }) {
                Text(if (arabic) "المصادر" else "Sources")
            }
        })
    Row(verticalAlignment = Alignment.CenterVertically) {
        Button(enabled = query.isNotBlank(), onClick = {
            submitted = query.trim()
            revision++
        }) { Text(if (arabic) "بحث" else "Search") }
        if (submitted.isNotBlank()) TextButton(onClick = {
            submitted = ""
            query = ""
        }) { Text(if (arabic) "مسح" else "Clear") }
    }
    if (showSources) Row(Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        sourceLabels.forEachIndexed { index, label ->
            FilterChip(selected = mode == index, onClick = { mode = index }, label = { Text(label) })
        }
    }
    if (submitted.isNotBlank()) {
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (error) TextButton(onClick = { revision++ }) {
            Text(if (arabic) "تعذر الاتصال • إعادة المحاولة" else "Connection failed • Retry")
        }
        if (!loading && !error && results.isEmpty()) Text(if (arabic) "لا توجد نتائج" else "No results")
        DiscoverBookRow(results, opacity, ::open)
    }

    val pools = DiscoverRotation.categories.filter { it.id in categoryChoices }.map { category ->
        shelves[category.id]?.let { (it.picks + it.newest).clean() }.orEmpty()
    }
    val daily = DiscoverRotation.daily(pools, day, dailyRevision, OnlineBook::key)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (arabic) "كتب اليوم" else "Today's books", Modifier.weight(1f),
            style = MaterialTheme.typography.titleLarge)
        TextButton(onClick = ::rotateDaily, enabled = daily.size > 1) { Text(if (arabic) "تغيير" else "Refresh") }
        TextButton(onClick = { choicesOpen = true }) { Text(if (arabic) "الأصناف" else "Topics") }
    }
    if (daily.isEmpty()) Text(
        if (pending.isNotEmpty()) {
            if (arabic) "جارٍ جلب كتب اليوم..." else "Loading today's books..."
        } else if (arabic) "لم تتوفر اقتراحات، تحقق من الاتصال." else "No recommendations. Check connection."
    ) else DiscoverBookRow(daily, opacity, ::open)
    val candidates = pools.flatten().distinctBy { it.key() }
    val featured = DiscoverRotation.rotate(candidates, day, featuredRevision).firstOrNull()
    if (featured != null) FeaturedBook(featured, arabic, opacity, ::rotateFeatured) { open(featured) }

    if (choicesOpen) {
        var draft by remember { mutableStateOf(categoryChoices) }
        AlertDialog(onDismissRequest = { choicesOpen = false },
            title = { Text(if (arabic) "اختر أصناف كتب اليوم" else "Choose daily book topics") },
            text = {
                Column(Modifier.heightIn(max = 370.dp).verticalScroll(rememberScrollState())) {
                    DiscoverRotation.categories.forEach { category ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = category.id in draft, onCheckedChange = { checked ->
                                draft = if (checked) draft + category.id else draft - category.id
                            })
                            Text(if (arabic) category.ar else category.en)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = draft.isNotEmpty(), onClick = {
                    categoryChoices = DiscoverRotation.validSelection(draft)
                    prefs.edit().putStringSet("discoverDailyCategories", categoryChoices).apply()
                    choicesOpen = false
                }) { Text(if (arabic) "حفظ" else "Save") }
            },
            dismissButton = { TextButton(onClick = { choicesOpen = false }) {
                Text(if (arabic) "إلغاء" else "Cancel")
            } })
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (arabic) "رفوف الاستكشاف" else "Explore shelves", Modifier.weight(1f),
            style = MaterialTheme.typography.titleLarge)
        TextButton(enabled = pending.isEmpty(), onClick = { catalogRevision++ }) {
            Text(if (arabic) "تحديث الرفوف" else "Refresh shelves")
        }
    }
    if (pending.isNotEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
    DiscoverRotation.categories.forEach { category ->
        val shelf = shelves[category.id]
        Text(if (arabic) category.ar else category.en, style = MaterialTheme.typography.titleMedium)
        if (shelf == null || (shelf.picks.isEmpty() && shelf.newest.isEmpty())) {
            Text(if (category.id in pending) {
                if (arabic) "جارٍ التحميل..." else "Loading..."
            } else if (arabic) "لا تتوفر كتب من المصدر" else "No books available",
                style = MaterialTheme.typography.bodySmall)
        } else {
            val recent = shelf.newest.clean()
            val suggestions = shelf.picks.filterNot { book -> recent.any { it.key() == book.key() } }
            if (recent.isNotEmpty()) {
                Text(if (arabic) "الأحدث حسب المصدر" else "Newest from source",
                    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                DiscoverBookRow(recent.take(4), opacity, ::open)
            }
            if (suggestions.isNotEmpty()) {
                Text(if (arabic) "مختارات" else "Selected books", style = MaterialTheme.typography.labelMedium)
                DiscoverBookRow(suggestions.take(8), opacity, ::open)
            }
            TextButton(onClick = { expandedCategory = category }) {
                Text(if (arabic) "عرض الكل" else "View all")
            }
        }
    }

    expandedCategory?.let { category ->
        val shelf = shelves[category.id]
        val books = (shelf?.newest.orEmpty() + shelf?.picks.orEmpty()).clean()
        AlertDialog(onDismissRequest = { expandedCategory = null },
            title = { Text(if (arabic) category.ar else category.en) },
            text = {
                LazyColumn(Modifier.heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(books, key = { it.key() }) { book ->
                        TextButton(onClick = { expandedCategory = null; open(book) }) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                DiscoverCover(book, Modifier.width(52.dp).height(76.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(book.title, maxLines = 2)
                                    Text(book.author, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                                    if (book.date.isNotBlank()) Text(book.date, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }, confirmButton = { TextButton(onClick = { expandedCategory = null }) {
                Text(if (arabic) "إغلاق" else "Close")
            } })
    }
    selected?.let { book ->
        AlertDialog(onDismissRequest = { selected = null }, title = { Text(book.title) },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DiscoverCover(book, Modifier.width(112.dp).height(150.dp))
                    Text(book.author)
                    if (book.date.isNotBlank()) Text(book.date)
                    Text(book.description.ifBlank {
                        if (arabic) "لا يتوفر وصف من المصدر" else "No description available"
                    })
                    if (!book.download.startsWith("https://")) Text(
                        if (arabic) "التنزيل المباشر غير متاح؛ تحقق من خيارات القراءة في المصدر."
                        else "Direct download unavailable; check reading options at the source.",
                        style = MaterialTheme.typography.labelSmall)
                    Text(status)
                }
            },
            confirmButton = {
                Column {
                    if (book.download.startsWith("https://")) TextButton(onClick = {
                        status = try {
                            downloads.enqueue(book.title, book.download)
                            if (arabic) "أضيف إلى مدير التنزيلات" else "Added to downloads"
                        } catch (errorValue: Exception) {
                            Log.w("AQLAM", "Could not enqueue book", errorValue)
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
                        } catch (errorValue: Exception) {
                            Log.w("AQLAM", "Could not open online book", errorValue)
                            status = if (arabic) "تعذر فتح المصدر" else "Cannot open source"
                        }
                    }) { Text(if (arabic) "فتح الكتاب في المصدر" else "Open book at source") }
                }
            },
            dismissButton = { TextButton(onClick = { selected = null }) {
                Text(if (arabic) "إغلاق" else "Close")
            } })
    }
}
