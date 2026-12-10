package com.aqlam.reader
import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
internal object ExternalBook{
 fun mime(name:String)=when(BookFormats.normalize(File(name).extension)){"djvu"->"image/vnd.djvu";"doc"->"application/msword";"azw3"->"application/vnd.amazon.mobi8-ebook";else->"application/octet-stream"}
 fun prepare(context:Context,file:File):Uri?=try{require(file.isFile&&file.length() in 1L..250_000_000L);val dir=File(context.cacheDir,"external_books").apply{mkdirs()};dir.listFiles()?.filter{System.currentTimeMillis()-it.lastModified()>86400000L}?.forEach{it.delete()};val safe=file.name.replace(Regex("[^\\p{L}\\p{N}._ -]"),"_").takeLast(140);val target=File(dir,java.util.UUID.randomUUID().toString()+"-"+safe);file.copyTo(target);FileProvider.getUriForFile(context,context.packageName+".books",target)}catch(e:Exception){null}
}
