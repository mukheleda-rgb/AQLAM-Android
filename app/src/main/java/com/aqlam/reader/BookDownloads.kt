package com.aqlam.reader
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile
internal class BookDownloads(private val context:Context,private val library:File){
 private val prefs=context.getSharedPreferences("downloads",Context.MODE_PRIVATE)
 private val manager=context.getSystemService(DownloadManager::class.java)
 internal val resumable=ResumableDownloads(context)
 data class RowData(val id:Long,val title:String,val url:String,val status:Int,val progress:Float,val imported:Boolean)
 fun enqueue(title:String,url:String):Long=resumable.enqueue(title,url)
 private fun record(id:Long)=JSONObject(prefs.getString(id.toString(),"{}")?:"{}")
 fun rows():List<RowData> = prefs.all.keys.mapNotNull{it.toLongOrNull()}.sortedDescending().mapNotNull{id->try{
  val o=record(id);var state=DownloadManager.STATUS_FAILED;var progress=-1f
  manager.query(DownloadManager.Query().setFilterById(id)).use{c->if(c.moveToFirst()){state=c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));val total=c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES));val got=c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));if(total>0)progress=(got.toFloat()/total).coerceIn(0f,1f)}}
  RowData(id,o.optString("title"),o.optString("url"),state,progress,o.optBoolean("imported"))
 }catch(e:Exception){null}}
 fun cancel(id:Long){manager.remove(id);prefs.edit().remove(id.toString()).apply()}
 fun collect():Boolean{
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
   }catch(e:Exception){}finally{temp.delete()}
  };return changed
 }
}
@Composable internal fun DownloadPanel(downloads:BookDownloads,arabic:Boolean,modifier:Modifier=Modifier){
 var open by remember{mutableStateOf(false)}
 var rows by remember{mutableStateOf(emptyList<BookDownloads.RowData>())}
 var tasks by remember{mutableStateOf(emptyList<ResumableDownloads.Task>())}
 val scope=rememberCoroutineScope()
 var message by remember{mutableStateOf("")}
 OutlinedButton(onClick={open=true},modifier=modifier,contentPadding=PaddingValues(horizontal=6.dp,vertical=8.dp)){Text(if(arabic)"مدير التحميلات" else "Downloads",maxLines=2,textAlign=androidx.compose.ui.text.style.TextAlign.Center,style=MaterialTheme.typography.labelMedium)}
 LaunchedEffect(open){while(open){val data=withContext(Dispatchers.IO){downloads.rows() to downloads.resumable.tasks()};rows=data.first;tasks=data.second;delay(600)}}
 if(open)AlertDialog(onDismissRequest={open=false},title={Text(if(arabic)"التنزيلات" else "Downloads")},text={androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max=400.dp)){
  item{if(message.isNotBlank())Text(message);if(rows.isEmpty()&&tasks.isEmpty())Text(if(arabic)"لا توجد تحميلات" else "No downloads")}
  items(tasks.size){i->val task=tasks[i];Column(Modifier.fillMaxWidth().padding(5.dp)){
   Text(task.title,maxLines=2)
   val status=when(task.state){"paused"->if(arabic)"متوقف مؤقتاً" else "Paused";"done"->if(arabic)"في المكتبة" else "In library";"failed"->if(arabic)"فشل • أعد المحاولة" else "Failed • Retry";"running"->if(arabic)"جارٍ التحميل" else "Downloading";else->if(arabic)"بانتظار الاتصال أو التشغيل" else "Queued"}
   Text(status+" • "+android.text.format.Formatter.formatFileSize(downloads.resumable.context,task.bytes))
   if(task.total>0){val progress=(task.bytes.toFloat()/task.total).coerceIn(0f,1f);LinearProgressIndicator(progress={progress},modifier=Modifier.fillMaxWidth());Text((progress*100).toInt().toString()+"%")}else if(task.state=="running")LinearProgressIndicator(Modifier.fillMaxWidth())
   Row{if(task.state in setOf("queued","running"))TextButton(onClick={downloads.resumable.pause(task.id);tasks=downloads.resumable.tasks()}){Text(if(arabic)"إيقاف مؤقت" else "Pause")};if(task.state in setOf("paused","failed"))TextButton(onClick={try{downloads.resumable.resume(task.id);tasks=downloads.resumable.tasks()}catch(e:Exception){message=if(arabic)"تعذر الاستئناف" else "Resume failed"}}){Text(if(arabic)"استئناف" else "Resume")};TextButton(onClick={downloads.resumable.remove(task.id);tasks=tasks.filterNot{it.id==task.id}}){Text(if(arabic)"إزالة" else "Remove")}}
   HorizontalDivider()
  }}
  items(rows.size){i->val row=rows[i];Column(Modifier.fillMaxWidth().padding(5.dp)){
   Text(row.title,maxLines=2)
   Text(when{row.imported->if(arabic)"في المكتبة" else "In library";row.status==DownloadManager.STATUS_SUCCESSFUL->if(arabic)"بانتظار الاستيراد" else "Waiting for import";row.status==DownloadManager.STATUS_FAILED->if(arabic)"فشل" else "Failed";row.status==DownloadManager.STATUS_PAUSED->if(arabic)"انتظار الشبكة" else "Waiting for network";else->if(arabic)"جارٍ التنزيل" else "Downloading"})
   if(row.progress>=0f)LinearProgressIndicator(progress={row.progress},modifier=Modifier.fillMaxWidth())else if(row.status==DownloadManager.STATUS_RUNNING)LinearProgressIndicator()
   Row{TextButton(onClick={downloads.cancel(row.id);rows=rows.filterNot{it.id==row.id}}){Text(if(arabic)"إزالة" else "Remove")};if(row.status==DownloadManager.STATUS_FAILED)TextButton(onClick={try{downloads.enqueue(row.title,row.url);downloads.cancel(row.id)}catch(e:Exception){}}){Text(if(arabic)"إعادة المحاولة" else "Retry")}}
   HorizontalDivider()
  }}
 }},confirmButton={TextButton(onClick={open=false}){Text(if(arabic)"إغلاق" else "Close")}})
}
