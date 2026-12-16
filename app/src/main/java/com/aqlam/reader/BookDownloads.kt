package com.aqlam.reader
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.util.Log
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile
internal class BookDownloads(private val context:Context,private val library:File){
 private val prefs=context.getSharedPreferences("downloads",Context.MODE_PRIVATE)
 // New downloads are WorkManager only. Initialize the old service only if an old row is accessed.
 private val manager by lazy { context.getSystemService(DownloadManager::class.java) }
 private fun legacyIds(): List<Long> = prefs.all.keys.mapNotNull(String::toLongOrNull)
  .filter { it > 0L }.sortedDescending()

 internal val resumable=ResumableDownloads(context)
 data class RowData(val id:Long,val title:String,val url:String,val status:Int,val progress:Float,val imported:Boolean)
 fun enqueue(title:String,url:String):Long=resumable.enqueue(title,url)
 private fun record(id:Long)=JSONObject(prefs.getString(id.toString(),"{}")?:"{}")
 fun rows():List<RowData> = legacyIds().mapNotNull{id->try{
  val o=record(id);var state=DownloadManager.STATUS_FAILED;var progress=-1f
  manager.query(DownloadManager.Query().setFilterById(id)).use{c->if(c.moveToFirst()){state=c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));val total=c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES));val got=c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));if(total>0)progress=(got.toFloat()/total).coerceIn(0f,1f)}}
  RowData(id,o.optString("title"),o.optString("url"),state,progress,o.optBoolean("imported"))
 } catch (e: Exception) {
  Log.w("AqlamDownloads", "Could not read a legacy download row", e)
  null
 }}
 fun cancel(id:Long){manager.remove(id);prefs.edit().remove(id.toString()).apply()}

 private fun legacyCollectionSignals():Flow<Unit> = callbackFlow {
  val receiver=object:BroadcastReceiver(){
   override fun onReceive(ctx:Context,intent:Intent){
    if(intent.action!=DownloadManager.ACTION_DOWNLOAD_COMPLETE)return
    val id=intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID,-1L)
    // A broadcast is only a hint: collect() independently checks DownloadManager status.
    if(id>=0L&&prefs.contains(id.toString()))trySend(Unit)
   }
  }
  val filter=IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
  val registered=try{
   if(Build.VERSION.SDK_INT>=33)context.registerReceiver(receiver,filter,Context.RECEIVER_EXPORTED)
   else {
    @Suppress("UnspecifiedRegisterReceiverFlag","DEPRECATION")
    context.registerReceiver(receiver,filter)
   }
   true
  }catch(e:SecurityException){Log.w("AqlamDownloads","Legacy completion receiver unavailable",e);false}
  // Register before the initial catch-up to avoid losing a completion during startup.
  trySend(Unit)
  awaitClose{if(registered)context.unregisterReceiver(receiver)}
 }

 @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
 fun collectionSignals(): Flow<Unit> {
  val current = resumable.completionSignals()
  if (legacyIds().isEmpty()) return current.conflate()
  // Only upgraded installs with stored DownloadManager jobs need the compatibility receiver.
  return merge(legacyCollectionSignals(), current).conflate()
 }

 // DownloadManager itself does not publish progress updates. Poll only its legacy rows,
 // only while the open panel collects this flow and at least one legacy job is active.
 fun legacyRowsUpdates():Flow<List<RowData>> = flow {
  while(true){
   val snapshot=rows()
   emit(snapshot)
   if(snapshot.none{it.status==DownloadManager.STATUS_PENDING||it.status==DownloadManager.STATUS_RUNNING||it.status==DownloadManager.STATUS_PAUSED})break
   delay(1200L)
  }
 }.distinctUntilChanged().flowOn(Dispatchers.IO)

 fun collect():Boolean{
  resumable.cleanOrphanParts()
  var changed=resumable.consumeCompleted()
  rows().filter{it.status==DownloadManager.STATUS_SUCCESSFUL&&!it.imported}.forEach{row->
   val temp=File.createTempFile("download-",".part",library)
   try{
    val uri=manager.getUriForDownloadedFile(row.id)?:return@forEach
    context.contentResolver.openInputStream(uri)?.use{input->temp.outputStream().use{input.copyTo(it)}}?:return@forEach
    ZipFile(temp).use{require(it.getEntry("META-INF/container.xml")!=null)}
    val name=row.title.replace(Regex("[^\\p{L}\\p{N} ._-]"),"_").take(90).ifBlank{"book"}
    val target=File(library,name+"-"+row.id+".epub")
    if(!target.exists()&&!temp.renameTo(target))return@forEach
    val o=record(row.id).put("imported",true);prefs.edit().putString(row.id.toString(),o.toString()).apply();changed=true
   }catch(e:Exception){Log.w("AqlamDownloads","Legacy import ${row.id} failed (${e.javaClass.simpleName})")}finally{temp.delete()}
  };return changed
 }
}
@Composable internal fun DownloadPanel(downloads:BookDownloads,arabic:Boolean,modifier:Modifier=Modifier){
 var open by remember{mutableStateOf(false)}
 val actions = rememberCoroutineScope()
 var rows by remember{mutableStateOf(emptyList<BookDownloads.RowData>())}
 var tasks by remember{mutableStateOf(emptyList<ResumableDownloads.Task>())}
 var message by remember{mutableStateOf("")}
 val context = LocalContext.current
 fun notificationsGranted() = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(
  context, android.Manifest.permission.POST_NOTIFICATIONS
 ) == PackageManager.PERMISSION_GRANTED
 var mayNotify by remember { mutableStateOf(notificationsGranted()) }
 val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
  mayNotify = notificationsGranted()
 }
 OutlinedButton(onClick={open=true},modifier=modifier,contentPadding=PaddingValues(horizontal=6.dp,vertical=8.dp)){Text(if(arabic)"مدير التحميلات" else "Downloads",maxLines=2,textAlign=androidx.compose.ui.text.style.TextAlign.Center,style=MaterialTheme.typography.labelMedium)}
 LaunchedEffect(open,downloads){if(open)coroutineScope{
  launch{downloads.legacyRowsUpdates().collect{rows=it}}
  downloads.resumable.taskUpdates().collect{tasks=it}
 }}
 if(open)AlertDialog(onDismissRequest={open=false},title={Text(if(arabic)"التنزيلات" else "Downloads")},text={androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max=400.dp)){
  if (Build.VERSION.SDK_INT >= 33 && !mayNotify) item {
   TextButton(onClick = { notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS) }) {
    Text(if (arabic) "تفعيل إشعارات التنزيل" else "Enable download notifications")
   }
  }
  item {
   if (message.isNotBlank()) Text(message)
   if (rows.isEmpty() && tasks.isEmpty()) Text(if (arabic) "لا توجد تحميلات" else "No downloads")
  }
  items(tasks.size){i->val task=tasks[i];Column(Modifier.fillMaxWidth().padding(5.dp)){
   Text(task.title,maxLines=2)
   val status=when(task.state){"paused"->if(arabic)"متوقف مؤقتاً" else "Paused";"done"->if(arabic)"في المكتبة" else "In library";"failed"->if(arabic)"فشل • أعد المحاولة" else "Failed • Retry";"running"->if(arabic)"جارٍ التحميل" else "Downloading";else->if(arabic)"بانتظار الاتصال أو التشغيل" else "Queued"}
   Text(status + " • " + android.text.format.Formatter.formatFileSize(context, task.bytes))
   if (task.state == "failed") {
    val reason = when (task.failure) {
     "integrity", "size" -> if (arabic) "الملف ناقص أو لم يجتز التحقق." else "File incomplete or could not be verified."
     "http" -> if (arabic) "المصدر لم يوفّر تنزيلًا صالحًا." else "The source did not provide a valid download."
     "background" -> if (arabic) "تعذر بدء التنزيل بالخلفية." else "Background download could not start."
     else -> if (arabic) "تحقق من الاتصال ثم أعد المحاولة." else "Check your connection, then try again."
    }
    Text(reason, style = MaterialTheme.typography.bodySmall)
   }
   if(task.total>0){val progress=(task.bytes.toFloat()/task.total).coerceIn(0f,1f);LinearProgressIndicator(progress={progress},modifier=Modifier.fillMaxWidth());Text((progress*100).toInt().toString()+"%")}else if(task.state=="running")LinearProgressIndicator(Modifier.fillMaxWidth())
   Row {
    if (task.state in setOf("queued", "running")) TextButton(onClick = {
     actions.launch { withContext(Dispatchers.IO) { downloads.resumable.pause(task.id) } }
    }) { Text(if (arabic) "إيقاف مؤقت" else "Pause") }
    if (task.state in setOf("paused", "failed")) TextButton(onClick = {
     actions.launch {
      try {
       withContext(Dispatchers.IO) { downloads.resumable.resume(task.id) }
      } catch (e: kotlinx.coroutines.CancellationException) {
       throw e
      } catch (e: Exception) {
       Log.w("AqlamDownloads", "Could not resume download", e)
       message = if (arabic) "تعذر الاستئناف" else "Resume failed"
      }
     }
    }) { Text(if (arabic) "استئناف" else "Resume") }
    TextButton(onClick = {
     actions.launch { withContext(Dispatchers.IO) { downloads.resumable.remove(task.id) } }
    }) {
     Text(if (task.state == "done") {
      if (arabic) "إزالة" else "Remove"
     } else if (arabic) "إلغاء" else "Cancel")
    }
   }
   HorizontalDivider()
  }}
  items(rows.size){i->val row=rows[i];Column(Modifier.fillMaxWidth().padding(5.dp)){
   Text(row.title,maxLines=2)
   Text(when{row.imported->if(arabic)"في المكتبة" else "In library";row.status==DownloadManager.STATUS_SUCCESSFUL->if(arabic)"بانتظار الاستيراد" else "Waiting for import";row.status==DownloadManager.STATUS_FAILED->if(arabic)"فشل" else "Failed";row.status==DownloadManager.STATUS_PAUSED->if(arabic)"انتظار الشبكة" else "Waiting for network";else->if(arabic)"جارٍ التنزيل" else "Downloading"})
   if(row.progress>=0f)LinearProgressIndicator(progress={row.progress},modifier=Modifier.fillMaxWidth())else if(row.status==DownloadManager.STATUS_RUNNING)LinearProgressIndicator()
   Row{TextButton(onClick={downloads.cancel(row.id);rows=rows.filterNot{it.id==row.id}}){Text(if(arabic)"إزالة" else "Remove")};if(row.status==DownloadManager.STATUS_FAILED)TextButton(onClick={try{downloads.enqueue(row.title,row.url);downloads.cancel(row.id);rows=rows.filterNot{it.id==row.id}}catch(e:Exception){Log.w("AqlamDownloads", "Could not retry legacy download", e)}}){Text(if(arabic)"إعادة المحاولة" else "Retry")}}
   HorizontalDivider()
  }}
 }},confirmButton={TextButton(onClick={open=false}){Text(if(arabic)"إغلاق" else "Close")}})
}
