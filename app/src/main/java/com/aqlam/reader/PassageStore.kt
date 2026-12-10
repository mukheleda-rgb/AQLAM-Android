package com.aqlam.reader
import android.content.SharedPreferences
import android.content.Intent
import android.net.Uri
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
import androidx.compose.ui.text.*
import androidx.compose.ui.unit.dp
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
internal data class Passage(val id:String,val page:Int,val start:Int,val end:Int,val quote:String,val color:Int)
internal object PassageStore{
 fun load(p:SharedPreferences,path:String):List<Passage> = try{val a=JSONArray(p.getString("passages:"+path,"[]")?:"[]");(0 until a.length()).mapNotNull{i->try{val o=a.getJSONObject(i);Passage(o.getString("id"),o.getInt("page"),o.getInt("start"),o.getInt("end"),o.getString("quote"),o.getInt("color").coerceIn(0,3))}catch(e:Exception){null}}}catch(e:Exception){emptyList()}
 fun save(p:SharedPreferences,path:String,list:List<Passage>){val arr=JSONArray();list.forEach{arr.put(JSONObject().put("id",it.id).put("page",it.page).put("start",it.start).put("end",it.end).put("quote",it.quote).put("color",it.color))};p.edit().putString("passages:"+path,arr.toString()).apply()}
 fun annotate(text:AnnotatedString,page:Int,entries:List<Passage>,colors:List<Color>)=buildAnnotatedString{
  append(text)
  entries.filter{it.page==page&&it.start>=0&&it.end<=text.length&&it.start<it.end}.forEach{if(text.text.substring(it.start,it.end)==it.quote)addStyle(SpanStyle(background=colors[it.color.coerceIn(0,colors.lastIndex)].copy(alpha=.5f)),it.start,it.end)}
 }
}
@Composable internal fun SelectableReadingPage(text:AnnotatedString,page:Int,style:TextStyle,margin:Float,arabic:Boolean,colors:List<Color>,save:(Passage)->Unit,close:()->Unit){
 val context=LocalContext.current
 var range by remember(page){mutableStateOf(TextRange.Zero)}
 var layout by remember(page){mutableStateOf<TextLayoutResult?>(null)}
 var anchor by remember(page){mutableStateOf(TextRange.Zero)}
 var pos by remember(page){mutableStateOf(Offset.Zero)}
 val from=range.min.coerceIn(0,text.length);val to=range.max.coerceIn(from,text.length)
 val quote=text.text.substring(from,to)
 val visible=remember(text,range){buildAnnotatedString{append(text);if(from<to)addStyle(SpanStyle(background=Color(0xFF80A8FF).copy(alpha=.45f)),from,to)}}
 Column(Modifier.fillMaxSize()){
  Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(margin.dp)){
   Text(visible,modifier=Modifier.fillMaxWidth().pointerInput(page,text.text){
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
     colors.forEachIndexed{i,c->FilledIconButton(enabled=quote.isNotBlank(),onClick={save(Passage(UUID.randomUUID().toString(),page,from,to,quote,i));range=TextRange.Zero},modifier=Modifier.size(32.dp),colors=IconButtonDefaults.filledIconButtonColors(containerColor=c)){Text("✓",color=Color.Black)}}
     Spacer(Modifier.weight(1f));TextButton(onClick=close){Text(if(arabic)"تم" else "Done")}
    }
    Row{TextButton(enabled=quote.isNotBlank(),onClick={val url="https://translate.google.com/?sl=auto&tl="+(if(arabic)"ar" else "en")+"&text="+Uri.encode(quote.take(500));try{context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)))}catch(e:Exception){}}){Text(if(arabic)"ترجمة" else "Translate")}
     TextButton(enabled=quote.isNotBlank(),onClick={try{context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://en.wiktionary.org/wiki/Special:Search?search="+Uri.encode(quote.take(100)))))}catch(e:Exception){}}){Text(if(arabic)"قاموس" else "Dictionary")}
    }
   }
  }
 }
}
