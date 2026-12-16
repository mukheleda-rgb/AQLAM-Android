package com.aqlam.reader
import android.net.Uri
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
internal object EpubPackage{
 data class Chapter(val path:String,val title:String)
 fun resolve(base:String,href:String):String?=try{
  val uri=URI("/"+base).resolve(URI(href)).normalize()
  if(uri.isAbsolute||uri.rawAuthority!=null||uri.path.contains("/../")||uri.path.startsWith("/../"))null else uri.path.trimStart('/').takeIf{it.isNotBlank()}
 }catch(e:Exception){null}
 private fun parse(zip:ZipFile,path:String,each:(XmlPullParser)->Unit){
  val e=zip.getEntry(path)?:return;require(e.size in 1..8_000_000)
  zip.getInputStream(e).use{input->val p=Xml.newPullParser();p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES,true);p.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL,false);p.setInput(input,null);while(p.eventType!=XmlPullParser.END_DOCUMENT){if(p.eventType==XmlPullParser.START_TAG)each(p);p.next()}}
 }
 fun chapters(path:String):List<Chapter> = try{ZipFile(path).use{zip->
  var opf="";parse(zip,"META-INF/container.xml"){p->if(p.name=="rootfile"&&opf.isBlank())opf=p.getAttributeValue(null,"full-path").orEmpty()}
  val manifest=linkedMapOf<String,String>();val spine=mutableListOf<String>()
  parse(zip,opf){p->when(p.name){"item"->{val id=p.getAttributeValue(null,"id").orEmpty();val href=p.getAttributeValue(null,"href").orEmpty();val mime=p.getAttributeValue(null,"media-type").orEmpty();if(mime=="application/xhtml+xml"||mime=="text/html")resolve(opf,href)?.let{manifest[id]=it}};"itemref"->spine.add(p.getAttributeValue(null,"idref").orEmpty())}}
  val paths=spine.mapNotNull{manifest[it]}.ifEmpty{manifest.values.toList()}
  paths.take(1000).mapIndexed{i,name->val title=try{val e=zip.getEntry(name);if(e!=null&&e.size in 1..2_000_000){val h=zip.getInputStream(e).bufferedReader().use{r->val buf=CharArray(32000);val n=r.read(buf);if(n>0)String(buf,0,n)else ""};val raw=Regex("<(?:h[1-3]|title)[^>]*>(.*?)</(?:h[1-3]|title)>",setOf(RegexOption.IGNORE_CASE,RegexOption.DOT_MATCHES_ALL)).find(h)?.groupValues?.get(1).orEmpty();android.text.Html.fromHtml(raw,0).toString().trim().take(140)}else ""}catch(e:Exception){""};Chapter(name,title.ifBlank{"Chapter "+(i+1)})}
 }}catch(e:Exception){emptyList()}
 fun response(file:String,url:Uri):WebResourceResponse{
  fun denied()=WebResourceResponse("text/plain","UTF-8",ByteArrayInputStream(ByteArray(0)))
  if(url.scheme!="https"||url.host!="aqlam.invalid")return denied()
  val path=url.path?.trimStart('/')?:return denied()
  if(path.split('/').any{it==".."})return denied()
  return try{ZipFile(file).use{zip->val e=zip.getEntry(path)?:return denied();if(e.size !in 0..20_000_000)return denied();val type=when(path.substringAfterLast('.').lowercase()){"html","htm","xhtml"->"text/html";"css"->"text/css";"jpg","jpeg"->"image/jpeg";"png"->"image/png";"gif"->"image/gif";"webp"->"image/webp";"svg"->"image/svg+xml";"ttf"->"font/ttf";"otf"->"font/otf";"woff"->"font/woff";"woff2"->"font/woff2";else->return denied()};val bytes=zip.getInputStream(e).use{input->val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192);while(out.size()<=20_000_000){val n=input.read(buffer,0,minOf(buffer.size,20_000_001-out.size()));if(n<0)break;out.write(buffer,0,n);if(out.size()>=20_000_001)break};out.toByteArray()};if(bytes.size>20_000_000)return denied();WebResourceResponse(type,if(type.startsWith("text/")||type=="image/svg+xml")"UTF-8" else null,ByteArrayInputStream(bytes)).apply{responseHeaders=mapOf("Content-Security-Policy" to "default-src 'none'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; font-src 'self'; script-src 'none'; connect-src 'none'; frame-src 'none'; form-action 'none'")}}}catch(e:Exception){denied()}
 }
}
@Composable internal fun EpubRichDialog(file:String,arabic:Boolean,onTextMode:()->Unit,onInteraction:()->Unit={},close:()->Unit){
 val ctx=LocalContext.current;val prefs=ctx.getSharedPreferences("reading",0)
 val chapters by produceState<List<EpubPackage.Chapter>?>(null,file){value=withContext(Dispatchers.IO){EpubPackage.chapters(file)}}
 var selected by remember(file){mutableIntStateOf(prefs.getInt("epubChapter:"+file,0).coerceAtLeast(0))}
 var toc by remember{mutableStateOf(false)}
 var web by remember{mutableStateOf<WebView?>(null)}
 DisposableEffect(Unit){onDispose{web?.stopLoading();web?.destroy()}}
 Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false)){
  Surface(Modifier.fillMaxSize()){
   Column(Modifier.fillMaxSize()){
    val list=chapters
    if(list==null)Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){CircularProgressIndicator()}else if(list.isEmpty())Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){Text(if(arabic)"تعذر فتح فهرس EPUB" else "Unable to open EPUB contents")}else{
     val index=selected.coerceIn(0,list.lastIndex)
     val url="https://aqlam.invalid/"+list[index].path.split('/').joinToString("/"){Uri.encode(it)}
     AndroidView(modifier=Modifier.weight(1f).fillMaxWidth(),factory={context->WebView(context).apply{
      settings.javaScriptEnabled=false;settings.allowFileAccess=false;settings.allowContentAccess=false;settings.domStorageEnabled=false;settings.setSupportZoom(true);settings.builtInZoomControls=true;settings.displayZoomControls=false
      webViewClient=object:WebViewClient(){
       override fun shouldInterceptRequest(view:WebView,request:WebResourceRequest)=EpubPackage.response(file,request.url)
       override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest):Boolean=true
      };setOnTouchListener { _, event ->
       if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN ||
        event.actionMasked == android.view.MotionEvent.ACTION_MOVE) onInteraction()
       false
      };web=this
     }},update={if(it.url!=url)it.loadUrl(url)})
     Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
      TextButton(enabled=index>0,onClick={onInteraction();selected=index-1;prefs.edit().putInt("epubChapter:"+file,selected).apply()}){Text(if(arabic)"السابق" else "Previous")}
      Text((index+1).toString()+"/"+list.size)
      TextButton(enabled=index<list.lastIndex,onClick={onInteraction();selected=index+1;prefs.edit().putInt("epubChapter:"+file,selected).apply()}){Text(if(arabic)"التالي" else "Next")}
     }
     if(toc)AlertDialog(onDismissRequest={toc=false},title={Text(if(arabic)"الفصول" else "Chapters")},text={LazyColumn(Modifier.heightIn(max=400.dp)){itemsIndexed(list){i,ch->TextButton(onClick={onInteraction();selected=i;prefs.edit().putInt("epubChapter:"+file,i).apply();toc=false}){Text(ch.title)}}}},confirmButton={TextButton(onClick={toc=false}){Text(if(arabic)"إغلاق" else "Close")}})
    }
    HorizontalDivider()
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){TextButton(onClick=close){Text(if(arabic)"رجوع" else "Back")};TextButton(onClick={toc=true}){Text(if(arabic)"الفهرس" else "Contents")};TextButton(onClick=onTextMode){Text(if(arabic)"نصي" else "Text")};Spacer(Modifier.weight(1f));TextButton(onClick={web?.zoomIn()}){Text("+")};TextButton(onClick={web?.zoomOut()}){Text("−")}}
   }
  }
 }
}

