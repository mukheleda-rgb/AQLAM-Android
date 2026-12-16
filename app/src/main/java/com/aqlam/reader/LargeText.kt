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
  "epub"->ZipFile(file).use{zip->
   val ordered=EpubPackage.chapters(file.path).map{it.path}.ifEmpty{zip.entries().asSequence().filter{!it.isDirectory&&it.name.substringAfterLast('.').lowercase() in setOf("html","htm","xhtml")}.map{it.name}.take(1000).toList()}
   val out=StringBuilder()
   for(name in ordered){coroutineContext.ensureActive();if(out.length>=LIMIT)break;val entry=zip.getEntry(name)?:continue;val html=zip.getInputStream(entry).bufferedReader().use{bounded(it,minOf(500000,LIMIT-out.length))};out.append(android.text.Html.fromHtml(html,0).toString().take(LIMIT-out.length));if(out.length<LIMIT)out.append('\n')}
   out.toString()
  }
  else->ExtraBooks.read(file,1_000_000)
 }
}

