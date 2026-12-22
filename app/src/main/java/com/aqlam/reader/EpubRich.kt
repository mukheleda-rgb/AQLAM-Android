package com.aqlam.reader
import android.net.Uri
import android.content.Context
import android.webkit.*
import android.util.Xml
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.net.URI
import java.io.ByteArrayInputStream
import java.util.zip.ZipFile
import org.xmlpull.v1.XmlPullParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt
import kotlinx.coroutines.withContext
internal object EpubPackage{
 data class Chapter(val path:String,val title:String)
 fun resolve(base:String,href:String):String?=try{
  val uri=URI("/"+base).resolve(URI(href)).normalize()
  if(uri.isAbsolute||uri.rawAuthority!=null||uri.path.contains("/../")||uri.path.startsWith("/../"))null else uri.path.trimStart('/').takeIf{it.isNotBlank()}
 }catch(e:Exception){null}
 private suspend fun parse(zip: ZipFile, path: String, each: (XmlPullParser) -> Unit) {
  val e = zip.getEntry(path) ?: return
  require(e.size in 1..8_000_000)
  val text = zip.getInputStream(e).bufferedReader().use { LargeText.bounded(it, 8_000_001) }
  require(text.length <= 8_000_000)
  val p = Xml.newPullParser().apply {
   setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
   setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
   setInput(java.io.StringReader(text))
  }
  var events = 0
  while (p.eventType != XmlPullParser.END_DOCUMENT) {
   if (events++ % 64 == 0) coroutineContext.ensureActive()
   if (p.eventType == XmlPullParser.START_TAG) each(p)
   p.next()
  }
 }

 suspend fun orderedPaths(zip: ZipFile): List<String> {
  val ordered = try {
   var opf = ""
   parse(zip, "META-INF/container.xml") { p ->
    if (p.name == "rootfile" && opf.isBlank()) opf = p.getAttributeValue(null, "full-path").orEmpty()
   }
   val manifest = linkedMapOf<String, String>()
   val spine = mutableListOf<String>()
   parse(zip, opf) { p ->
    when (p.name) {
     "item" -> if (manifest.size < 10_000) {
      val id = p.getAttributeValue(null, "id").orEmpty()
      val href = p.getAttributeValue(null, "href").orEmpty()
      val mime = p.getAttributeValue(null, "media-type").orEmpty()
      if (mime == "application/xhtml+xml" || mime == "text/html") resolve(opf, href)?.let { manifest[id] = it }
     }
     "itemref" -> if (spine.size < 10_000) spine.add(p.getAttributeValue(null, "idref").orEmpty())
    }
   }
   spine.mapNotNull { manifest[it] }.ifEmpty { manifest.values.toList() }
  } catch (e: CancellationException) {
   throw e
  } catch (e: Exception) {
   android.util.Log.w("AQLAM", "Could not load EPUB package order", e)
   emptyList()
  }
  if (ordered.isNotEmpty()) return ordered.filter { zip.getEntry(it)?.isDirectory == false }.take(1000)
  val context = coroutineContext
  return zip.entries().asSequence().filter {
   context.ensureActive()
   !it.isDirectory && it.name.substringAfterLast('.').lowercase() in setOf("html", "htm", "xhtml")
  }.map { it.name }.take(1000).toList()
 }

 suspend fun chapters(path: String): List<Chapter> = try {
  ZipFile(path).use { zip ->
   orderedPaths(zip).mapIndexed { i, name ->
    coroutineContext.ensureActive()
    val title = try {
     val entry = zip.getEntry(name)
     if (entry == null) "" else {
      val sample = zip.getInputStream(entry).bufferedReader().use { LargeText.bounded(it, 8_192) }
      val match = chapterTitle.find(sample)?.groupValues?.get(1).orEmpty()
      android.text.Html.fromHtml(match, 0).toString().replace("\uFFFC", "").trim().take(140)
     }
    } catch (e: CancellationException) {
     throw e
    } catch (e: Exception) {
     android.util.Log.w("AQLAM", "Could not read EPUB chapter title", e)
     ""
    }
    Chapter(name, title.ifBlank { "Chapter " + (i + 1) })
   }
  }
 } catch (e: CancellationException) {
  throw e
 } catch (e: Exception) {
  android.util.Log.w("AQLAM", "Could not read EPUB chapter list", e)
  emptyList()
 }
 private val chapterTitle = Regex("<(?:h[1-6]|title)\\b[^>]{0,2048}>([^<]{0,2000})</(?:h[1-6]|title)>", RegexOption.IGNORE_CASE)
 fun response(file:String,url:Uri):WebResourceResponse{
  fun denied()=WebResourceResponse("text/plain","UTF-8",ByteArrayInputStream(ByteArray(0)))
  if(url.scheme!="https"||url.host!="aqlam.invalid")return denied()
  val path=url.path?.trimStart('/')?:return denied()
  if(path.split('/').any{it==".."})return denied()
  return try{ZipFile(file).use{zip->val e=zip.getEntry(path)?:return denied();if(e.size !in 0..20_000_000)return denied();val type=when(path.substringAfterLast('.').lowercase()){"html","htm","xhtml"->"text/html";"css"->"text/css";"jpg","jpeg"->"image/jpeg";"png"->"image/png";"gif"->"image/gif";"webp"->"image/webp";"svg"->"image/svg+xml";"ttf"->"font/ttf";"otf"->"font/otf";"woff"->"font/woff";"woff2"->"font/woff2";else->return denied()};val bytes=zip.getInputStream(e).use{input->val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192);while(out.size()<=20_000_000){val n=input.read(buffer,0,minOf(buffer.size,20_000_001-out.size()));if(n<0)break;out.write(buffer,0,n);if(out.size()>=20_000_001)break};out.toByteArray()};if(bytes.size>20_000_000)return denied();WebResourceResponse(type,if(type.startsWith("text/")||type=="image/svg+xml")"UTF-8" else null,ByteArrayInputStream(bytes)).apply{responseHeaders=mapOf("Content-Security-Policy" to "default-src 'none'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; font-src 'self'; script-src 'none'; connect-src 'none'; frame-src 'none'; form-action 'none'")}}}catch(e:Exception){denied()}
 }
}

/** Native WebView scroll state; no script bridge or JavaScript is used for positioning. */
internal class EpubPositionWebView(context: Context, private val report: (EpubLocation) -> Unit) : WebView(context) {
 private var chapter = -1
 private var requestedUrl = ""
 private var pending: Float? = null
 private var ready = false
 private var touched = false
 private var navigation = 0L
 private var lastReported: EpubLocation? = null
 private val publish = Runnable { flush() }

 private fun scrollRange() = (computeVerticalScrollRange() - computeVerticalScrollExtent()).coerceAtLeast(0)

 fun showChapter(url: String, index: Int, fraction: Float) {
  if (requestedUrl == url && chapter == index) return
  removeCallbacks(publish)
  requestedUrl = url
  chapter = index
  pending = fraction.coerceIn(0f, 1f)
  ready = false
  touched = false
  navigation++
  stopLoading()
  loadUrl(url)
 }

 fun finished(url: String) {
  if (url != requestedUrl) return
  val token = navigation
  postVisualStateCallback(token, object : WebView.VisualStateCallback() {
   override fun onComplete(requestId: Long) {
    if (requestId != navigation || ready) return
    restoreWhenMeasured(requestId, 3)
   }
  })
 }

 private fun restoreWhenMeasured(token: Long, retries: Int) {
  postDelayed({
   if (token != navigation || ready) return@postDelayed
   val fraction = pending ?: 0f
   val range = scrollRange()
   if (fraction > 0f && range == 0 && retries > 0) restoreWhenMeasured(token, retries - 1)
   else {
    scrollTo(0, (range * fraction).roundToInt())
    ready = true
   }
  }, if (retries == 3) 0L else 70L)
 }

 fun markUserTouch() { if (ready) touched = true }

 fun flush() {
  if (chapter < 0) return
  val range = scrollRange()
  val fraction = if (ready && touched && range > 0) scrollY.toFloat() / range else pending ?: 0f
  val position = EpubLocation(chapter, fraction.coerceIn(0f, 1f))
  if (lastReported != position) {
   lastReported = position
   report(position)
  }
 }

 override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
  super.onScrollChanged(l, t, oldl, oldt)
  if (!ready || !touched || t == oldt) return
  removeCallbacks(publish)
  postDelayed(publish, 220L)
 }

 fun release() {
  navigation++
  removeCallbacks(publish)
  stopLoading()
  destroy()
 }
}

@Composable internal fun EpubRichDialog(
 file: String,
 arabic: Boolean,
 onTextMode: () -> Unit,
 onInteraction: () -> Unit = {},
 startLocation: EpubLocation? = null,
 onLocation: (EpubLocation) -> Unit = {},
 close: () -> Unit,
) {
 val context = LocalContext.current
 val prefs = remember(context) { context.getSharedPreferences("reading", 0) }
 val latestLocation by rememberUpdatedState(onLocation)
 val latestInteraction by rememberUpdatedState(onInteraction)
 val chapters by produceState<List<EpubPackage.Chapter>?>(null, file) {
  value = withContext(Dispatchers.IO) { EpubPackage.chapters(file) }
 }
 var selection by remember(file) {
  mutableStateOf(startLocation ?: readEpubLocation(prefs, file)
   ?: EpubLocation(prefs.getInt("epubChapter:" + file, 0).coerceAtLeast(0), 0f))
 }
 var toc by remember(file) { mutableStateOf(false) }
 var web by remember(file) { mutableStateOf<EpubPositionWebView?>(null) }
 fun save(position: EpubLocation) {
  val old = prefs.getInt("epubChapter:" + file, -1)
  if (old != position.chapter) prefs.edit().putInt("epubChapter:" + file, position.chapter).apply()
  latestLocation(position)
 }
 fun select(index: Int) {
  if (index == selection.chapter) return
  latestInteraction()
  selection = EpubLocation(index, 0f)
  // A rapid click on Text/Back before AndroidView updates must retain the new chapter.
  web?.let { view ->
   chapters?.getOrNull(index)?.let { view.showChapter(epubChapterUrl(it.path, index), index, 0f) }
  }
  save(selection)
 }
 fun finish(after: () -> Unit) {
  web?.flush() ?: if (chapters?.getOrNull(selection.chapter) != null) save(selection) else Unit
  after()
 }
 DisposableEffect(file) { onDispose { web?.flush(); web?.release() } }

 Dialog(onDismissRequest = { finish(close) }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
  Surface(Modifier.fillMaxSize()) {
   Column(Modifier.fillMaxSize()) {
    val list = chapters
    if (list == null) {
     Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    } else if (list.isEmpty()) {
     Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
      Text(if (arabic) "تعذر فتح فهرس EPUB" else "Unable to open EPUB contents")
     }
    } else {
     val index = selection.chapter.coerceIn(0, list.lastIndex)
     val url = epubChapterUrl(list[index].path, index)
     AndroidView(modifier = Modifier.weight(1f).fillMaxWidth(), factory = { viewContext ->
      EpubPositionWebView(viewContext, ::save).apply {
       settings.javaScriptEnabled = false
       settings.allowFileAccess = false
       settings.allowContentAccess = false
       settings.domStorageEnabled = false
       settings.setSupportZoom(true)
       settings.builtInZoomControls = true
       settings.displayZoomControls = false
       webViewClient = object : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) = EpubPackage.response(file, request.url)
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
        override fun onPageFinished(view: WebView, url: String) { this@apply.finished(url) }
       }
       setOnTouchListener { _, event ->
        if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN ||
            event.actionMasked == android.view.MotionEvent.ACTION_MOVE) { latestInteraction(); markUserTouch() }
        false
       }
       web = this
      }
     }, update = { it.showChapter(url, index, selection.fraction) })
     Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
      TextButton(enabled = index > 0, onClick = { select(index - 1) }) { Text(if (arabic) "السابق" else "Previous") }
      Text((index + 1).toString() + "/" + list.size)
      TextButton(enabled = index < list.lastIndex, onClick = { select(index + 1) }) { Text(if (arabic) "التالي" else "Next") }
     }
     if (toc) AlertDialog(onDismissRequest = { toc = false }, title = { Text(if (arabic) "الفصول" else "Chapters") },
      text = { LazyColumn(Modifier.heightIn(max = 400.dp)) {
       itemsIndexed(list) { i, ch -> TextButton(onClick = { select(i); toc = false }) { Text(ch.title) } }
      } }, confirmButton = { TextButton(onClick = { toc = false }) { Text(if (arabic) "إغلاق" else "Close") } })
    }
    HorizontalDivider()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
     TextButton(onClick = { finish(close) }) { Text(if (arabic) "رجوع" else "Back") }
     TextButton(onClick = { toc = true }, enabled = !chapters.isNullOrEmpty()) { Text(if (arabic) "الفهرس" else "Contents") }
     TextButton(onClick = { finish(onTextMode) }) { Text(if (arabic) "نصي" else "Text") }
     Spacer(Modifier.weight(1f))
     TextButton(onClick = { web?.zoomIn() }) { Text("+") }
     TextButton(onClick = { web?.zoomOut() }) { Text("−") }
    }
   }
  }
 }
}

private fun epubChapterUrl(path: String, index: Int) =
 "https://aqlam.invalid/" + path.split('/').joinToString("/") { Uri.encode(it) } + "?spine=" + index
