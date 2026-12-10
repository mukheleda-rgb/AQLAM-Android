package com.aqlam.reader
import android.content.Context
import java.io.*
import java.util.zip.*
import org.json.JSONObject
internal object FullBackup{
 private const val MAX_TOTAL=300_000_000L
 private const val MAX_FILE=35_000_000L
 private val groups=listOf("mira","reading","reading_stats")
 internal fun allowed(name:String):Boolean=name.matches(Regex("bg[0-7]"))||name=="custom-font.otf"||name.matches(Regex("fonts/[a-zA-Z0-9_-]{1,100}\\.otf"))||name.matches(Regex("covers/[a-f0-9]{64}\\.jpg"))
 fun write(ctx:Context,output:OutputStream){
  ZipOutputStream(output).use{zip->
   val meta=JSONObject().put("version",1)
   groups.forEach{meta.put(it,ReaderExtras.exportPrefs(ctx.getSharedPreferences(it,Context.MODE_PRIVATE)))}
   val metadata=meta.toString().toByteArray(Charsets.UTF_8);require(metadata.size<=MAX_FILE)
   zip.putNextEntry(ZipEntry("metadata.json"));zip.write(metadata);zip.closeEntry()
   val files=(ctx.filesDir.listFiles()?.filter{it.isFile}?:emptyList())+listOf("fonts","covers").flatMap{File(ctx.filesDir,it).listFiles()?.filter{f->f.isFile}?:emptyList()}
   var total=metadata.size.toLong()
   files.forEach{f->val rel=f.relativeTo(ctx.filesDir).invariantSeparatorsPath;if(allowed(rel)){require(f.length()<=MAX_FILE);total+=f.length();require(total<=MAX_TOTAL);zip.putNextEntry(ZipEntry("assets/"+rel));f.inputStream().use{it.copyTo(zip)};zip.closeEntry()}}
  }
 }
 fun restore(ctx:Context,input:InputStream){
  val stage=File(ctx.cacheDir,"restore-"+java.util.UUID.randomUUID()).apply{mkdirs()}
  val originals=File(stage,"originals").apply{mkdirs()}
  val staged=File(stage,"new").apply{mkdirs()}
  val applied=mutableListOf<String>()
  val prior=groups.associateWith{ReaderExtras.exportPrefs(ctx.getSharedPreferences(it,Context.MODE_PRIVATE))}
  try{
   var total=0L;val names=mutableSetOf<String>();var count=0
   ZipInputStream(input).use{zip->val buffer=ByteArray(65536);while(true){val entry=zip.nextEntry?:break;require(++count<=5000)
    val name=entry.name
    require(!entry.isDirectory&&names.add(name))
    val rel=if(name=="metadata.json")name else {require(name.startsWith("assets/"));name.removePrefix("assets/").also{require(allowed(it))}}
    val dest=File(staged,rel);dest.parentFile?.mkdirs();var size=0L
    dest.outputStream().use{out->while(true){val n=zip.read(buffer);if(n<0)break;size+=n;total+=n;require(size<=MAX_FILE&&total<=MAX_TOTAL);out.write(buffer,0,n)}}
   }}
   val meta=JSONObject(File(staged,"metadata.json").readText());require(meta.getInt("version")==1);groups.forEach{require(meta.getJSONObject(it).length()<100000)}
   val files=staged.walkTopDown().filter{it.isFile&&it.name!="metadata.json"}.toList()
   files.forEach{src->val rel=src.relativeTo(staged).invariantSeparatorsPath;require(allowed(rel));val dest=File(ctx.filesDir,rel);dest.parentFile?.mkdirs();if(dest.exists()){val original=File(originals,rel);original.parentFile?.mkdirs();dest.copyTo(original,true)};applied.add(rel);src.copyTo(dest,true)}
   groups.forEach{ReaderExtras.restorePrefs(ctx.getSharedPreferences(it,Context.MODE_PRIVATE),meta.getJSONObject(it))}
  }catch(e:Exception){
   applied.asReversed().forEach{rel->try{val old=File(originals,rel);val dest=File(ctx.filesDir,rel);if(old.exists())old.copyTo(dest,true)else dest.delete()}catch(_:Exception){}}
   prior.forEach{(name,data)->try{val prefs=ctx.getSharedPreferences(name,Context.MODE_PRIVATE);prefs.edit().clear().commit();ReaderExtras.restorePrefs(prefs,data)}catch(_:Exception){}}
   throw e
  }finally{stage.deleteRecursively()}
 }
}
