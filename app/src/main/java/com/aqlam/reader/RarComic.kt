package com.aqlam.reader
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.github.junrar.Archive
import com.github.junrar.ArchiveOptions
import java.io.File
import java.io.ByteArrayOutputStream
import java.io.OutputStream
internal object RarComic {
 fun page(path:String,index:Int,width:Int):Pair<Bitmap?,Int> = try {
  Archive(File(path),ArchiveOptions.builder().maxDictionarySize(32L*1024*1024).build()).use{a->
   require(!a.isEncrypted)
   val pages=a.fileHeaders.filter{!it.isDirectory&&!it.isEncrypted&&it.fileName.substringAfterLast('.').lowercase() in setOf("jpg","jpeg","png","webp")&&it.fullUnpackSize in 1L..25_000_000L}.sortedBy{it.fileName.lowercase()}.take(3000)
   if(pages.isEmpty())null to 0 else if(width<=32)null to pages.size else {
    val data=ByteArrayOutputStream()
    val bounded=object:OutputStream(){override fun write(b:Int){require(data.size()<25_000_000);data.write(b)};override fun write(b:ByteArray,off:Int,len:Int){require(data.size().toLong()+len<=25_000_000);data.write(b,off,len)}}
    a.extractFile(pages[index.coerceIn(0,pages.lastIndex)],bounded)
    val bytes=data.toByteArray();val options=BitmapFactory.Options().apply{inJustDecodeBounds=true}
    BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)
    require(options.outWidth>0&&options.outHeight>0)
    var sample=1;while(maxOf(options.outWidth,options.outHeight)/sample>maxOf(width,1000)*2)sample*=2
    BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply{inSampleSize=sample}) to pages.size
   }
  }
 }catch(e:Exception){null to 0}
}
