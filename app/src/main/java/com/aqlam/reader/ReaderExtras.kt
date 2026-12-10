package com.aqlam.reader
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
internal class ReaderSpeaker(context:Context){
 private var ready=false
 private val engine=TextToSpeech(context.applicationContext){ready=it==TextToSpeech.SUCCESS}
 fun toggle(text:String,arabic:Boolean){if(!ready)return;if(engine.isSpeaking){engine.stop();return};engine.language=if(arabic)java.util.Locale("ar") else java.util.Locale.ENGLISH;engine.speak(text.take(3900),TextToSpeech.QUEUE_FLUSH,null,"aqlam")}
 fun close(){engine.stop();engine.shutdown()}
}
internal object ReaderExtras{
 fun comicPage(path:String,index:Int,width:Int):Pair<Bitmap?,Int> = try{ZipFile(path).use{zip->
  val entries=zip.entries().asSequence().filter{!it.isDirectory&&it.name.substringAfterLast('.').lowercase() in setOf("jpg","jpeg","png","webp")&&it.size in 1..30_000_000}.sortedBy{it.name.lowercase()}.take(3000).toList()
  if(entries.isEmpty())null to 0 else if(width<=32)null to entries.size else{val e=entries[index.coerceIn(0,entries.lastIndex)];val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true};zip.getInputStream(e).use{BitmapFactory.decodeStream(it,null,bounds)};var sample=1;while(maxOf(bounds.outWidth,bounds.outHeight)/sample>maxOf(width,1500)*2)sample*=2;zip.getInputStream(e).use{BitmapFactory.decodeStream(it,null,BitmapFactory.Options().apply{inSampleSize=sample})} to entries.size}
 }}catch(e:Exception){null to 0}
 suspend fun pdfMatches(path:String,query:String,firstOnly:Boolean=false):List<Int>{
  if(Build.VERSION.SDK_INT<35||query.isBlank())return emptyList()
  val hits=mutableListOf<Int>()
  try{ParcelFileDescriptor.open(File(path),ParcelFileDescriptor.MODE_READ_ONLY).use{fd->PdfRenderer(fd).use{pdf->
   for(i in 0 until pdf.pageCount){coroutineContext.ensureActive();pdf.openPage(i).use{p->if(p.textContents.joinToString(" "){it.text}.contains(query,true))hits.add(i)};if(firstOnly&&hits.isNotEmpty())break}
  }}}catch(e:kotlinx.coroutines.CancellationException){throw e}catch(e:Exception){}
  return hits
 }
 fun highlights(p:SharedPreferences,path:String):Map<String,Int>{val map=linkedMapOf<String,Int>();try{val o=JSONObject(p.getString("highlights:"+path,"{}")?:"{}");o.keys().forEach{map[it]=o.optInt(it).coerceIn(0,3)}}catch(e:Exception){};p.getString("highlight:"+path,"")?.takeIf{it.isNotBlank()}?.let{if(map.isEmpty())map[it]=p.getInt("markColor",0).coerceIn(0,3)};return map}
 fun saveHighlights(p:SharedPreferences,path:String,map:Map<String,Int>){val o=JSONObject();map.forEach{(k,v)->o.put(k,v)};p.edit().putString("highlights:"+path,o.toString()).remove("highlight:"+path).apply()}
 fun annotate(text:String,map:Map<String,Int>,colors:List<Color>)=buildAnnotatedString{append(text);map.forEach{(phrase,c)->if(phrase.isNotBlank())Regex(Regex.escape(phrase),RegexOption.IGNORE_CASE).findAll(text).forEach{addStyle(SpanStyle(background=colors[c.coerceIn(0,colors.lastIndex)].copy(alpha=.45f)),it.range.first,it.range.last+1)}}}
 fun exportPrefs(p:SharedPreferences):JSONObject{val out=JSONObject();p.all.forEach{(k,v)->val pair=when(v){is String->"s" to v;is Boolean->"b" to v;is Int->"i" to v;is Long->"l" to v;is Float->"f" to v;is Set<*>->"set" to JSONArray(v.filterIsInstance<String>());else->null};if(pair!=null)out.put(k,JSONObject().put("type",pair.first).put("value",pair.second))};return out}
 fun restorePrefs(p:SharedPreferences,obj:JSONObject){val ed=p.edit();obj.keys().forEach{k->val raw=obj.get(k);if(raw is JSONObject&&raw.has("type")){when(raw.getString("type")){"s"->ed.putString(k,raw.getString("value"));"b"->ed.putBoolean(k,raw.getBoolean("value"));"i"->ed.putInt(k,raw.getInt("value"));"l"->ed.putLong(k,raw.getLong("value"));"f"->ed.putFloat(k,raw.getDouble("value").toFloat());"set"->{val arr=raw.getJSONArray("value");ed.putStringSet(k,(0 until arr.length()).map{arr.getString(it)}.toSet())}}}else when(raw){is String->ed.putString(k,raw);is Boolean->ed.putBoolean(k,raw);is Int->if(p.all[k] is Float)ed.putFloat(k,raw.toFloat())else ed.putInt(k,raw);is Long->ed.putLong(k,raw);is Number->ed.putFloat(k,raw.toFloat());is JSONArray->ed.putStringSet(k,(0 until raw.length()).map{raw.getString(it)}.toSet())}};ed.apply()}
 fun importZip(input:InputStream,library:File):Int{
  var count=0;var total=0L;val allowed=setOf("pdf","epub","txt","html","htm","md","csv","docx","fb2","json","log","tsv","cbz","cbr","rtf","mobi","azw","xhtml")
  ZipInputStream(input).use{zip->val buffer=ByteArray(65536);var entries=0;while(entries++<1000){val entry=zip.nextEntry?:break;val name=entry.name.replace('\\','/').substringAfterLast('/');if(entry.isDirectory||name.substringAfterLast('.').lowercase() !in allowed||name.startsWith(".")||name.length>180)continue
   val target=File(library,name);if(target.exists())continue
   val tmp=File.createTempFile("import-",".part",library)
   try{tmp.outputStream().use{out->while(true){val n=zip.read(buffer);if(n<0)break;total+=n;require(total<=200_000_000);out.write(buffer,0,n)}};if(tmp.renameTo(target))count++}finally{tmp.delete()}
  }};return count
 }
}
@Composable internal fun HomeOrderDialog(arabic:Boolean,initial:List<String>,hidden: Set<String>,save:(List<String>,Set<String>)->Unit,close:()->Unit){
 var order by remember{mutableStateOf(initial)}
 var off by remember{mutableStateOf(hidden)}
 val names=mapOf("stats" to if(arabic)"الإحصائيات" else "Stats","current" to if(arabic)"متابعة القراءة" else "Continue","recent" to if(arabic)"الأخيرة" else "Recent","favorites" to if(arabic)"المفضلة" else "Favorites","shelf" to if(arabic)"الرف المفضل" else "Pinned shelf")
 AlertDialog(onDismissRequest=close,title={Text(if(arabic)"أقسام الرئيسية" else "Home sections")},text={LazyColumn{items(order){id->Row(verticalAlignment=Alignment.CenterVertically){Checkbox(id !in off,{off=if(it)off-id else off+id});Text(names[id]?:id,Modifier.weight(1f));TextButton(onClick={val i=order.indexOf(id);if(i>0)order=order.toMutableList().apply{add(i-1,removeAt(i))}}){Text("↑")};TextButton(onClick={val i=order.indexOf(id);if(i<order.lastIndex)order=order.toMutableList().apply{add(i+1,removeAt(i))}}){Text("↓")}}}}},confirmButton={TextButton(onClick={save(order,off);close()}){Text(if(arabic)"حفظ" else "Save")}})
}
