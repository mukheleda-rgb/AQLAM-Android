package com.aqlam.reader
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
internal object ExtraBooks{
 val extensions=setOf("docx","fb2","json","log","tsv","rtf","mobi","azw","azw3","doc","xhtml")
 private fun bounded(input:InputStream,limit:Int):String=input.reader().use{r->val out=StringBuilder();val b=CharArray(8192);while(out.length<limit){val n=r.read(b,0,minOf(b.size,limit-out.length));if(n<0)break;out.append(b,0,n)};out.toString()}
 private fun xml(input:InputStream,limit:Int):String{
  val parser=Xml.newPullParser();parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL,false);parser.setInput(input,null)
  val out=StringBuilder()
  while(parser.eventType!=XmlPullParser.END_DOCUMENT&&out.length<limit){
   if(parser.eventType==XmlPullParser.TEXT)out.append(parser.text)
   if(parser.eventType==XmlPullParser.END_TAG&&parser.name in setOf("p","w:p","title","subtitle","section"))out.append('\n')
   parser.next()
  };return out.take(limit).toString()
 }
 fun read(file:File,limit:Int):String=if(file.extension.lowercase() in setOf("mobi","azw","azw3"))PalmBook.read(file,limit) else if(file.extension.equals("doc",true))LegacyWord.read(file,limit) else try{file.inputStream().use{readStream(it,file.extension.lowercase(),limit)}}catch(e:Exception){""}
 fun readStream(input:InputStream,ext:String,limit:Int):String=when(ext){
  "docx"->ZipInputStream(input).use{z->var result="";while(true){val e=z.nextEntry?:break;if(e.name=="word/document.xml"){result=xml(z,limit);break}};result}
  "fb2"->xml(input,limit)
  "xhtml"->android.text.Html.fromHtml(bounded(input,limit*2),0).toString().take(limit)
  "rtf"->bounded(input,limit*2).replace(Regex("\\\\par\\b"),"\n").replace(Regex("\\\\[a-zA-Z]+-?\\d* ?"),"").replace(Regex("[{}]"),"").take(limit)
  else->bounded(input,limit)
 }
}