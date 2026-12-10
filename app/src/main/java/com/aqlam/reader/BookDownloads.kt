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
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile
internal class BookDownloads(private val context:Context,private val library:File){
 private val prefs=context.getSharedPreferences("downloads",Context.MODE_PRIVATE)
 private val manager=context.getSystemService(DownloadManager::class.java)
 data class RowData(val id:Long,val title:String,val url:String,val status:Int,val progress:Float,val imported:Boolean)
 fun enqueue(title:String,url:String):Long{
  require(Uri.parse(url).scheme=="https")
  val file=UUID.randomUUID().toString()+".epub"
  val id=manager.enqueue(DownloadManager.Request(Uri.parse(url)).setTitle(title).setMimeType("application/epub+zip").setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED).setDestinationInExternalFilesDir(context,Environment.DIRECTORY_DOWNLOADS,file))
  prefs.edit().putString(id.toString(),JSONObject().put("title",title).put("url",url).put("file",file).toString()).apply();return id
 }
 private fun record(id:Long)=JSONObject(prefs.getString(id.toString(),"{}")?:"{}")
 fun rows():List<RowData> = prefs.all.keys.mapNotNull{it.toLongOrNull()}.sortedDescending().mapNotNull{id->try{
  val o=record(id);var state=DownloadManager.STATUS_FAILED;var progress=-1f
  manager.query(DownloadManager.Query().setFilterById(id)).use{c->if(c.moveToFirst()){state=c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));val total=c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES));val got=c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));if(total>0)progress=(got.toFloat()/total).coerceIn(0f,1f)}}
  RowData(id,o.optString("title"),o.optString("url"),state,progress,o.optBoolean("imported"))
 }catch(e:Exception){null}}
 fun cancel(id:Long){manager.remove(id);prefs.edit().remove(id.toString()).apply()}
 fun collect():Boolean{
  var changed=false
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
@Composable internal fun DownloadPanel(downloads:BookDownloads,arabic:Boolean){
 var open by remember{mutableStateOf(false)}
 var rows by remember{mutableStateOf(emptyList<BookDownloads.RowData>())}
 OutlinedButton(onClick={open=true}){Text(if(arabic)"مدير التنزيلات" else "Download manager")}
 LaunchedEffect(open){while(open){rows=withContext(Dispatchers.IO){downloads.rows()};delay(1000)}}
 if(open)AlertDialog(onDismissRequest={open=false},title={Text(if(arabic)"التنزيلات" else "Downloads")},text={androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max=400.dp)){
  items(rows.size){i->val row=rows[i];Column(Modifier.fillMaxWidth().padding(5.dp)){
   Text(row.title,maxLines=2)
   Text(when{row.imported->if(arabic)"في المكتبة" else "In library";row.status==DownloadManager.STATUS_SUCCESSFUL->if(arabic)"بانتظار الاستيراد" else "Waiting for import";row.status==DownloadManager.STATUS_FAILED->if(arabic)"فشل" else "Failed";row.status==DownloadManager.STATUS_PAUSED->if(arabic)"انتظار الشبكة" else "Waiting for network";else->if(arabic)"جارٍ التنزيل" else "Downloading"})
   if(row.progress>=0f)LinearProgressIndicator(progress={row.progress},modifier=Modifier.fillMaxWidth())else if(row.status==DownloadManager.STATUS_RUNNING)LinearProgressIndicator()
   Row{TextButton(onClick={downloads.cancel(row.id);rows=rows.filterNot{it.id==row.id}}){Text(if(arabic)"إزالة" else "Remove")};if(row.status==DownloadManager.STATUS_FAILED)TextButton(onClick={try{downloads.enqueue(row.title,row.url);downloads.cancel(row.id)}catch(e:Exception){}}){Text(if(arabic)"إعادة المحاولة" else "Retry")}}
   HorizontalDivider()
  }}
 }},confirmButton={TextButton(onClick={open=false}){Text(if(arabic)"إغلاق" else "Close")}})
}
