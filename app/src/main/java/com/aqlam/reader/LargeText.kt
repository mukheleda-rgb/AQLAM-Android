package com.aqlam.reader
import java.io.File
import java.io.Reader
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
 suspend fun read(file:File):String=when(val ext=file.extension.lowercase()){
  "txt","md","csv","log","tsv","json"->file.bufferedReader().use{bounded(it,LIMIT)}
  "html","htm","xhtml"->android.text.Html.fromHtml(file.bufferedReader().use{bounded(it,LIMIT)},0).toString()
  "epub"->ZipFile(file).use{zip->
   val ordered=EpubPackage.chapters(file.path).map{it.path}.ifEmpty{zip.entries().asSequence().filter{!it.isDirectory&&it.name.substringAfterLast('.').lowercase() in setOf("html","htm","xhtml")}.map{it.name}.take(1000).toList()}
   val out=StringBuilder()
   for(name in ordered){coroutineContext.ensureActive();if(out.length>=LIMIT)break;val entry=zip.getEntry(name)?:continue;val html=zip.getInputStream(entry).bufferedReader().use{bounded(it,minOf(500000,LIMIT-out.length))};out.append(android.text.Html.fromHtml(html,0).toString().take(LIMIT-out.length));if(out.length<LIMIT)out.append('\n')}
   out.toString()
  }
  else->ExtraBooks.read(file,1_000_000)
 }
}
