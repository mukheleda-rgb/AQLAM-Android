package com.aqlam.reader

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import androidx.work.*
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import java.util.UUID
import java.util.zip.ZipFile
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal class ResumableDownloads(val context:Context){
 private val app=context.applicationContext
 private val prefs=app.getSharedPreferences("resumable_downloads",Context.MODE_PRIVATE)
 private val work=WorkManager.getInstance(app)
 internal val folder=File(app.filesDir,"download_parts").apply{mkdirs()}
 internal val books=File(app.filesDir,"books").apply{mkdirs()}
 data class Task(val id:Long,val title:String,val url:String,val state:String,val bytes:Long,val total:Long)
 companion object{
  internal val lock=Any()
  internal const val MAX=250_000_000L
  private const val DOWNLOAD_WORK_TAG="aqlam-resumable-download"
  internal const val COMPLETED_OUTPUT_KEY="aqlam-download-completed"
 }
 private fun key(id:Long,s:String)="$id:$s"
 internal fun record(id:Long):JSONObject?=try{prefs.getString(key(id,"record"),null)?.let{JSONObject(it)}}catch(e:Exception){null}
 internal fun state(id:Long)=prefs.getString(key(id,"state"),"removed")?:"removed"
 internal fun active(id:Long)=state(id) in setOf("queued","running")
 internal fun partial(id:Long)=File(folder,"$id.part")
 internal fun target(id:Long,title:String):File{val safe=title.replace(Regex("[^\\p{L}\\p{N} ._-]"),"_").trim().take(90).ifBlank{"book"};return File(books,safe+"-"+id+".epub")}
 internal fun total(id:Long)=prefs.getLong(key(id,"total"),-1)
 internal fun validator(id:Long)=prefs.getString(key(id,"validator"),"").orEmpty()
 internal fun metadata(id:Long,total:Long,validator:String){synchronized(lock){if(active(id))prefs.edit().putLong(key(id,"total"),total).putString(key(id,"validator"),validator).commit()}}
 internal fun transition(id:Long,next:String):Boolean=synchronized(lock){if(!active(id))false else prefs.edit().putString(key(id,"state"),next).commit()}
 private fun schedule(id:Long){val request=OneTimeWorkRequestBuilder<BookTransferWorker>().setInputData(workDataOf("id" to id)).addTag(DOWNLOAD_WORK_TAG).setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).setBackoffCriteria(BackoffPolicy.EXPONENTIAL,15,TimeUnit.SECONDS).build();work.enqueueUniqueWork("aqlam-download-$id",ExistingWorkPolicy.APPEND_OR_REPLACE,request)}
 fun enqueue(title:String,url:String):Long{
  require(URL(url).protocol=="https")
  val id=synchronized(lock){var value=UUID.randomUUID().mostSignificantBits and Long.MAX_VALUE;while(record(value)!=null||value==0L)value=UUID.randomUUID().mostSignificantBits and Long.MAX_VALUE
   require(prefs.edit().putString(key(value,"record"),JSONObject().put("title",title).put("url",url).toString()).putString(key(value,"state"),"queued").commit());value}
  schedule(id);return id
 }
 fun pause(id:Long){synchronized(lock){if(active(id))prefs.edit().putString(key(id,"state"),"paused").commit()}}
 fun resume(id:Long){val restart=synchronized(lock){if(state(id) in setOf("paused","failed")&&record(id)!=null)prefs.edit().putString(key(id,"state"),"queued").commit() else false};if(restart)schedule(id)}
 fun remove(id:Long){synchronized(lock){prefs.edit().putString(key(id,"state"),"removed").remove(key(id,"record")).remove(key(id,"total")).remove(key(id,"validator")).commit();partial(id).delete()}}
 fun tasks():List<Task> = prefs.all.keys.filter{it.endsWith(":record")}.mapNotNull{it.substringBefore(':').toLongOrNull()}.sortedDescending().mapNotNull{id->val o=record(id)?:return@mapNotNull null;val state=state(id);val title=o.optString("title");Task(id,title,o.optString("url"),state,if(state=="done")target(id,title).length()else partial(id).length(),total(id))}
 private fun preferenceSignals(match:(String?)->Boolean):Flow<Unit> = callbackFlow {
  val listener=SharedPreferences.OnSharedPreferenceChangeListener{_,key->if(match(key))trySend(Unit)}
  prefs.registerOnSharedPreferenceChangeListener(listener)
  awaitClose{prefs.unregisterOnSharedPreferenceChangeListener(listener)}
 }

 // Unified updates for the active panel: persistent state, plus durable WorkManager progress.
 @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
 fun taskUpdates():Flow<List<Task>> = merge(
  work.getWorkInfosByTagFlow(DOWNLOAD_WORK_TAG).map{Unit},
  preferenceSignals{key->key==null||key.endsWith(":record")||key.endsWith(":state")||key.endsWith(":total")}
 ).onStart{emit(Unit)}.conflate().map{tasks()}.distinctUntilChanged().flowOn(Dispatchers.IO)

 // Worker Result.success is also used when paused or removed; require an actual imported file.
 @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
 fun completionSignals():Flow<Unit> = merge(
  work.getWorkInfosByTagFlow(DOWNLOAD_WORK_TAG)
   .map{infos->infos.asSequence().filter{it.state==WorkInfo.State.SUCCEEDED&&it.outputData.getBoolean(COMPLETED_OUTPUT_KEY,false)}.map{it.id}.toSet()}
   .distinctUntilChanged().filter{it.isNotEmpty()}.map{Unit},
  // Existing untagged downloads from earlier app versions still notify via durable prefs.
  preferenceSignals{key->key=="completed"}.filter{prefs.getBoolean("completed",false)}
 ).conflate()
 fun consumeCompleted():Boolean=synchronized(lock){val changed=prefs.getBoolean("completed",false);if(changed)prefs.edit().putBoolean("completed",false).commit();changed}
 internal fun finish(id:Long,title:String):Boolean=synchronized(lock){
  if(!active(id))return@synchronized false
  val part=partial(id);val target=target(id,title)
  if(!target.exists()){ZipFile(part).use{require(it.getEntry("META-INF/container.xml")!=null)};require(part.renameTo(target))}
  prefs.edit().putString(key(id,"state"),"done").putLong(key(id,"total"),target.length()).putBoolean("completed",true).commit()
 }
}

class BookTransferWorker(context:Context,params:WorkerParameters):Worker(context,params){
 override fun doWork():Result{
  val manager=ResumableDownloads(applicationContext);val id=inputData.getLong("id",0)
  val record=manager.record(id)?:return Result.success()
  if(!manager.active(id))return Result.success()
  val title=record.optString("title");val part=manager.partial(id)
  if(manager.target(id,title).exists())return completed(manager.finish(id,title))
  manager.transition(id,"running")
  var connection:HttpsURLConnection?=null
  try{
   var offset=part.length()
   val previous=manager.validator(id)
   if(offset>0&&previous.isBlank()){part.delete();offset=0}
   var address=URL(record.getString("url"));var redirects=0
   val c:HttpsURLConnection
   while(true){
    require(address.protocol=="https"&&address.userInfo==null)
    val next=address.openConnection() as HttpsURLConnection;connection=next
    next.instanceFollowRedirects=false;next.connectTimeout=15000;next.readTimeout=15000;next.setRequestProperty("Accept-Encoding","identity")
    if(offset>0){next.setRequestProperty("Range","bytes=$offset-");next.setRequestProperty("If-Range",previous)}
    if(next.responseCode in setOf(301,302,303,307,308)){val location=next.getHeaderField("Location")?:throw IOException("Missing redirect");require(++redirects<=5);address=URL(address,location);next.disconnect();continue}
    c=next;break
   }
   val code=c.responseCode
   val range=c.getHeaderField("Content-Range").orEmpty()
   val validator=c.getHeaderField("ETag")?.takeUnless{it.startsWith("W/")}?:c.getHeaderField("Last-Modified").orEmpty()
   if(code==416&&offset>0){part.delete();manager.metadata(id,-1,"");manager.transition(id,"queued");return Result.retry()}
   if(code!=200&&code!=206)throw IOException("HTTP $code")
   val append=offset>0&&code==206&&range.startsWith("bytes $offset-")&&validator==previous
   if(code==206&&!append){part.delete();manager.metadata(id,-1,"");manager.transition(id,"queued");return Result.retry()}
   if(!append){offset=0;part.delete()}
   val total=if(append)range.substringAfterLast('/').toLongOrNull()?:-1 else c.contentLengthLong
   require(total<=ResumableDownloads.MAX)
   manager.metadata(id,total,validator)
   val started=android.os.SystemClock.elapsedRealtime()
   var lastProgressAt=started
   RandomAccessFile(part,"rw").use{out->
    out.setLength(offset);out.seek(offset)
    c.inputStream.use{input->
     val buffer=ByteArray(65536);var count=offset
     while(true){
      if(isStopped||!manager.active(id))return Result.success()
      if(android.os.SystemClock.elapsedRealtime()-started>420_000){manager.transition(id,"queued");return Result.retry()}
      val n=input.read(buffer);if(n<0)break
      if(!manager.active(id))return Result.success()
      count+=n;require(count<=ResumableDownloads.MAX);out.write(buffer,0,n)
      val now=android.os.SystemClock.elapsedRealtime()
      if(now-lastProgressAt>=500L){
       lastProgressAt=now
       setProgressAsync(workDataOf("bytes" to count,"total" to total))
      }
     }
     if(total>=0&&count!=total)throw IOException("Incomplete transfer")
    }
   }
   if(!manager.active(id))return Result.success()
   return completed(manager.finish(id,title))
  }catch(e:Exception){
   if(!manager.active(id))return Result.success()
   Log.w("AqlamDownloads","Transfer $id interrupted (${e.javaClass.simpleName})")
   if(runAttemptCount>=3||e is IllegalArgumentException||e is java.util.zip.ZipException){manager.transition(id,"failed");return Result.success()}
   manager.transition(id,"queued");return Result.retry()
  }finally{connection?.disconnect();if(manager.state(id)=="removed")part.delete()}
 }

 private fun completed(saved:Boolean):Result = if(saved) {
  Result.success(workDataOf(ResumableDownloads.COMPLETED_OUTPUT_KEY to true))
 } else Result.success()
}
