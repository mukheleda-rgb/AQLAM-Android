package com.aqlam.reader
import java.io.File
import java.io.Reader
import java.nio.charset.CodingErrorAction
import java.nio.charset.Charset
import java.nio.charset.CharacterCodingException
import java.util.zip.ZipFile
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
internal object LargeText{
 private const val LIMIT=4_000_000
 suspend fun bounded(reader:Reader,limit:Int):String{
  val out=StringBuilder();val buf=CharArray(16384)
  while(out.length<limit){coroutineContext.ensureActive();val n=reader.read(buf,0,minOf(buf.size,limit-out.length));if(n<0)break;if(n==0)continue;out.append(buf,0,n)}
  return out.toString()
 }
 suspend fun readTxt(
  file: File,
  warn: (String, Throwable?) -> Unit = { message, cause -> android.util.Log.w("AQLAM", message, cause) }
 ): String {
  try {
   val decoder = Charsets.UTF_8.newDecoder()
    .onMalformedInput(CodingErrorAction.REPORT)
    .onUnmappableCharacter(CodingErrorAction.REPORT)
   val text = java.io.InputStreamReader(file.inputStream(), decoder).use { bounded(it, LIMIT) }
   if ('\uFFFD' !in text) return text.removePrefix("\uFEFF")
   warn("TXT contains replacement characters; trying Windows-1256", null)
  } catch (error: CharacterCodingException) {
   warn("TXT is not valid UTF-8; trying Windows-1256", error)
  }
  return file.bufferedReader(Charset.forName("windows-1256")).use { bounded(it, LIMIT) }
 }
 suspend fun read(file:File):String=when(val ext=file.extension.lowercase()){
  "txt" -> readTxt(file)
  "md","csv","log","tsv","json"->file.bufferedReader().use{bounded(it,LIMIT)}
  "html","htm","xhtml"->android.text.Html.fromHtml(file.bufferedReader().use{bounded(it,LIMIT)},0).toString()
  "epub" -> readEpub(file).text
  else->ExtraBooks.read(file,1_000_000)
 }

 /** Build one stable text/index pass in EPUB spine order. Each source and the book are bounded. */
 suspend fun readEpub(file: File, limit: Int = LIMIT): EpubTextIndex = ZipFile(file).use { zip ->
  require(limit in 1..LIMIT)
  val out = StringBuilder()
  val chapters = mutableListOf<EpubTextChapter>()
  val headings = mutableListOf<EpubTextSpan>()
  var htmlBudget = maxOf(500_000, limit * 4)
  EpubPackage.orderedPaths(zip).forEachIndexed { index, name ->
   coroutineContext.ensureActive()
   if (out.length >= limit || htmlBudget <= 0) return@use EpubTextIndex(out.toString(), chapters, headings)
   val entry = zip.getEntry(name) ?: return@forEachIndexed
   val html = zip.getInputStream(entry).buffered().use { input ->
    input.mark(4)
    val first = input.read()
    val second = input.read()
    input.reset()
    val encoding = when {
     first == 0xFE && second == 0xFF || first == 0xFF && second == 0xFE -> Charsets.UTF_16
     first == 0 && second == '<'.code -> Charsets.UTF_16BE
     first == '<'.code && second == 0 -> Charsets.UTF_16LE
     else -> Charsets.UTF_8
    }
    input.reader(encoding).use { bounded(it, minOf(500_000, htmlBudget)) }.removePrefix("\uFEFF")
   }
   htmlBudget -= html.length
   val separator = if (out.isEmpty()) "" else "\n\n"
   val spanned = android.text.Html.fromHtml(readableEpubHtml(html), android.text.Html.FROM_HTML_MODE_LEGACY)
   val sourceHeadings = spanned.getSpans(0, spanned.length, android.text.style.RelativeSizeSpan::class.java)
    .map { EpubTextSpan(spanned.getSpanStart(it), spanned.getSpanEnd(it)) }
   val readable = normalizeEpubChapter(spanned.toString(), sourceHeadings, limit - out.length - separator.length)
   if (readable.text.isNotEmpty()) {
    out.append(separator)
    val start = out.length
    out.append(readable.text)
    chapters += EpubTextChapter(index, start, out.length)
    readable.headings.forEach { headings += EpubTextSpan(start + it.start, start + it.end) }
   } else {
    chapters += EpubTextChapter(index, out.length, out.length)
   }
  }
  EpubTextIndex(out.toString(), chapters, headings)
 }

}


private val bodyStart = Regex("<body\\b[^>]{0,2048}>", RegexOption.IGNORE_CASE)
private val headStart = Regex("<head\\b[^>]{0,2048}>", RegexOption.IGNORE_CASE)
private val nonReadingOpen = Regex("<(script|style)\\b[^>]{0,2048}>", RegexOption.IGNORE_CASE)
internal fun readableEpubHtml(html: String): String {
 val body = bodyStart.find(html)
 val start = body?.range?.last?.plus(1) ?: headStart.find(html)?.let {
  val end = html.indexOf("</head>", it.range.last + 1, ignoreCase = true)
  if (end >= 0) end + "</head>".length else 0
 } ?: 0
 val end = html.indexOf("</body>", start, ignoreCase = true).takeIf { it >= 0 } ?: html.length
 val selected = html.substring(start, end)
 var cursor = 0
 return buildString {
  while (cursor < selected.length) {
   val open = nonReadingOpen.find(selected, cursor) ?: break
   append(selected, cursor, open.range.first)
   val token = "</" + open.groupValues[1] + ">"
   val close = selected.indexOf(token, open.range.last + 1, ignoreCase = true)
   cursor = if (close >= 0) close + token.length else selected.length
  }
  append(selected, cursor, selected.length)
 }
}
