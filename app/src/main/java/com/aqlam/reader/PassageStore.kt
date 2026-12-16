package com.aqlam.reader
import android.content.SharedPreferences
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.*
import androidx.compose.ui.unit.dp
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
internal data class Passage(
    val id: String,
    val page: Int,
    val start: Int,
    val end: Int,
    val quote: String,
    val color: Int,
    val absoluteStart: Int? = null,
    val absoluteEnd: Int? = null,
)

internal object PassageOffsets {
    private const val LEGACY_PAGE_CHARS = 1_600

    fun isRange(start: Int, end: Int, quote: String): Boolean =
        start >= 0 && end > start && end - start == quote.length

    fun matches(text: String, start: Int, end: Int, quote: String): Boolean =
        isRange(start, end, quote) && end <= text.length &&
            text.regionMatches(start, quote, 0, quote.length)

    fun verify(text: String, entry: Passage): Int? {
        val start = entry.absoluteStart ?: return null
        val end = entry.absoluteEnd ?: return null
        return start.takeIf { matches(text, start, end, entry.quote) }
    }

    fun migrate(canonical: String, entries: List<Passage>): List<Passage> = entries.map { entry ->
        if (entry.absoluteStart != null || entry.absoluteEnd != null ||
            entry.page < 0 || entry.end > LEGACY_PAGE_CHARS || !isRange(entry.start, entry.end, entry.quote)) {
            return@map entry
        }
        val base = entry.page.toLong() * LEGACY_PAGE_CHARS
        val start = base + entry.start
        val end = base + entry.end
        if (end > canonical.length || !matches(canonical, start.toInt(), end.toInt(), entry.quote)) {
            entry // Keep it listed/exportable; never search for an ambiguous duplicate quote.
        } else {
            entry.copy(absoluteStart = start.toInt(), absoluteEnd = end.toInt())
        }
    }

    fun clip(canonical: String?, pageText: String, pageStart: Int, entry: Passage): IntRange? {
        val start = entry.absoluteStart ?: return null
        val end = entry.absoluteEnd ?: return null
        if (!isRange(start, end, entry.quote) || pageStart < 0) return null
        val overlapStart = maxOf(start, pageStart)
        val overlapEnd = minOf(end.toLong(), pageStart.toLong() + pageText.length).toInt()
        if (overlapStart >= overlapEnd) return null
        if (canonical != null && verify(canonical, entry) == null) return null
        val localStart = overlapStart - pageStart
        val localEnd = overlapEnd - pageStart
        if (!pageText.regionMatches(localStart, entry.quote, overlapStart - start, localEnd - localStart)) return null
        return localStart until localEnd
    }

    fun selection(text: String, start: Int, end: Int): IntRange {
        var from = start.coerceIn(0, text.length)
        var to = end.coerceIn(from, text.length)
        if (from == to) return from until to
        fun splitsPair(at: Int) = at > 0 && at < text.length &&
            text[at - 1].isHighSurrogate() && text[at].isLowSurrogate()
        if (splitsPair(from)) from--
        if (splitsPair(to)) to++
        return from until to
    }
}

internal object PassageStore {
    private fun key(path: String) = "passages:" + path

    fun load(prefs: SharedPreferences, path: String): List<Passage> = try {
        val array = JSONArray(prefs.getString(key(path), "[]") ?: "[]")
        (0 until array.length()).mapNotNull { index ->
            try {
                val row = array.getJSONObject(index)
                val quote = row.getString("quote")
                val candidateStart = row.opt("absoluteStart") as? Int
                val candidateEnd = row.opt("absoluteEnd") as? Int
                val valid = candidateStart != null && candidateEnd != null &&
                    PassageOffsets.isRange(candidateStart, candidateEnd, quote)
                Passage(row.getString("id"), row.getInt("page"), row.getInt("start"), row.getInt("end"),
                    quote, row.getInt("color").coerceIn(0, 3),
                    candidateStart.takeIf { valid }, candidateEnd.takeIf { valid })
            } catch (error: Exception) {
                Log.w("AQLAM", "Invalid stored passage", error)
                null
            }
        }
    } catch (error: Exception) {
        Log.w("AQLAM", "Could not load stored passages", error)
        emptyList()
    }

    fun save(prefs: SharedPreferences, path: String, entries: List<Passage>) {
        val array = JSONArray()
        entries.forEach { entry ->
            val row = JSONObject().put("id", entry.id).put("page", entry.page).put("start", entry.start)
                .put("end", entry.end).put("quote", entry.quote).put("color", entry.color)
            val a = entry.absoluteStart
            val b = entry.absoluteEnd
            if (a != null && b != null && PassageOffsets.isRange(a, b, entry.quote)) {
                row.put("absoluteStart", a).put("absoluteEnd", b)
            }
            array.put(row)
        }
        prefs.edit().putString(key(path), array.toString()).apply()
    }

    fun migrateLegacy(canonicalText: String, entries: List<Passage>): List<Passage> =
        PassageOffsets.migrate(canonicalText, entries)

    fun verifiedAbsoluteStart(canonicalText: String, passage: Passage): Int? =
        PassageOffsets.verify(canonicalText, passage)

    fun annotate(
        text: AnnotatedString,
        page: Int,
        entries: List<Passage>,
        colors: List<Color>,
        pageStart: Int? = null,
        canonicalText: String? = null,
    ): AnnotatedString = buildAnnotatedString {
        append(text)
        if (colors.isEmpty()) return@buildAnnotatedString
        entries.forEach { entry ->
            val span = if (pageStart != null) PassageOffsets.clip(canonicalText, text.text, pageStart, entry)
            else if (entry.page == page && PassageOffsets.matches(text.text, entry.start, entry.end, entry.quote)) {
                entry.start until entry.end
            } else null
            if (span != null) {
                addStyle(SpanStyle(background = colors[entry.color.coerceIn(0, colors.lastIndex)].copy(alpha = .5f)),
                    span.first, span.last + 1)
            }
        }
    }
}

@Composable internal fun SelectableReadingPage(text:AnnotatedString,page:Int,style:TextStyle,margin:Float,arabic:Boolean,colors:List<Color>,save:(Passage)->Unit,close:()->Unit,pageStart:Int?=null){
 val context=LocalContext.current
 var range by remember(page,pageStart,text.text){mutableStateOf(TextRange.Zero)}
 var layout by remember(page,pageStart,text.text){mutableStateOf<TextLayoutResult?>(null)}
 var anchor by remember(page,pageStart,text.text){mutableStateOf(TextRange.Zero)}
 var pos by remember(page,pageStart,text.text){mutableStateOf(Offset.Zero)}
 val normalized=PassageOffsets.selection(text.text,range.min,range.max)
 val from=normalized.first;val to=normalized.last+1
 val quote=text.text.substring(from,to)
 val visible=remember(text,range){buildAnnotatedString{append(text);if(from<to)addStyle(SpanStyle(background=Color(0xFF80A8FF).copy(alpha=.45f)),from,to)}}
 Column(Modifier.fillMaxSize()){
  Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(margin.dp)){
   Text(visible,modifier=Modifier.fillMaxWidth().pointerInput(page,pageStart,text.text){
    detectDragGesturesAfterLongPress(onDragStart={p->
     val l=layout
     if(l!=null&&text.length>0){pos=p;val offset=l.getOffsetForPosition(p).coerceIn(0,text.length-1);val word=l.getWordBoundary(offset);anchor=word;range=word}
    },onDragEnd={},onDragCancel={}){change,amount->
     val l=layout
     if(l!=null&&text.length>0){change.consume();pos+=amount;val at=l.getOffsetForPosition(pos).coerceIn(0,text.length-1);val word=l.getWordBoundary(at);range=TextRange(minOf(anchor.start,word.start),maxOf(anchor.end,word.end))}
    }
   },style=style,onTextLayout={layout=it})
  }
  Surface(color=MaterialTheme.colorScheme.surface,tonalElevation=5.dp){
   Column(Modifier.fillMaxWidth().padding(6.dp)){
    Text(if(quote.isBlank()){if(arabic)"اضغط مطولاً على كلمة واسحب لتحديد النص" else "Long press a word and drag to select"}else quote,maxLines=2,style=MaterialTheme.typography.labelMedium)
    Row(horizontalArrangement=Arrangement.spacedBy(5.dp),verticalAlignment=Alignment.CenterVertically){
     colors.forEachIndexed{i,c->FilledIconButton(enabled=quote.isNotBlank(),onClick={val absolute=pageStart?.takeIf{it>=0&&it<=Int.MAX_VALUE-to}
      save(Passage(UUID.randomUUID().toString(),page,from,to,quote,i,absolute?.plus(from),absolute?.plus(to)));range=TextRange.Zero},modifier=Modifier.size(32.dp),colors=IconButtonDefaults.filledIconButtonColors(containerColor=c)){
      Icon(
       painterResource(R.drawable.ic_aqlam_check), aqlamString(R.string.action_confirm_highlight, arabic),
       tint = aqlamPaperInk(c)
      )
     }}
     Spacer(Modifier.weight(1f));TextButton(onClick=close){Text(if(arabic)"تم" else "Done")}
    }
    Row{TextButton(enabled=quote.isNotBlank(),onClick={val url="https://translate.google.com/?sl=auto&tl="+(if(arabic)"ar" else "en")+"&text="+Uri.encode(quote.take(500));try{context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)))}catch(e:Exception){Log.w("AQLAM", "Could not open selection tool", e)}}){Text(if(arabic)"ترجمة" else "Translate")}
     TextButton(enabled=quote.isNotBlank(),onClick={try{context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://en.wiktionary.org/wiki/Special:Search?search="+Uri.encode(quote.take(100)))))}catch(e:Exception){Log.w("AQLAM", "Could not open selection tool", e)}}){Text(if(arabic)"قاموس" else "Dictionary")}
    }
   }
  }
 }
}
