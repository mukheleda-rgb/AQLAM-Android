package com.aqlam.reader

import android.os.Bundle
import android.os.Build
import android.os.Environment
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.os.storage.StorageManager
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  enableEdgeToEdge()
  val prefs = getSharedPreferences("mira", MODE_PRIVATE)
  val library = File(filesDir, "books").apply { mkdirs() }
  setContent {
   var arabic by remember { mutableStateOf(prefs.getBoolean("arabic", true)) }
   var dark by remember { mutableStateOf(prefs.getBoolean("dark", true)) }
   var opacity by remember { mutableFloatStateOf(prefs.getFloat("opacity", .8f)) }
   var theme by remember { mutableIntStateOf(prefs.getInt("theme", 0).coerceIn(0,9)) }
   val colors = listOf(0xFF70D6B4,0xFF70B9FF,0xFFB89AFF,0xFFFF9966,0xFF50C878,0xFFFF8FA3,0xFFAAAAAA,0xFFFFC04D,0xFF9EE7FF,0xFFD4FF55).map { Color(it) }
   val names = listOf("Midnight Mint","Ocean Blue","Royal Purple","Sunset","Emerald","Rose","Graphite","Amber","Arctic","Neon")
   val tabs = if(arabic) listOf("الرئيسية","المكتبة","الإعدادات") else listOf("Home","Library","Settings")
   val pager = rememberPagerState { 3 }
   val scope = rememberCoroutineScope()
   var books by remember { mutableStateOf(emptyList<BookEntry>()) }
   var busy by remember { mutableStateOf(false) }
   var allowed by remember { mutableStateOf(hasFileAccess()) }
   var sort by remember { mutableIntStateOf(prefs.getInt("sort",0).coerceIn(0,2)) }
   var descending by remember { mutableStateOf(prefs.getBoolean("descending",false)) }
   var scanJob by remember { mutableStateOf<Job?>(null) }
   fun scan() {
    scanJob?.cancel()
    allowed = hasFileAccess()
    scanJob = scope.launch {
     busy = true
     try { books = withContext(Dispatchers.IO) { scanBooks(library, allowed) } }
     finally { busy = false }
    }
   }
   val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { scan() }
   val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { scan() }
   fun requestAccess() {
    if(Build.VERSION.SDK_INT >= 30) {
     try { settings.launch(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + packageName))) }
     catch(e: Exception) { settings.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
    } else permission.launch(android.Manifest.permission.READ_EXTERNAL_STORAGE)
   }
   LaunchedEffect(Unit) { scan() }
   DisposableEffect(Unit) {
    val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
     if(event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) scan()
    }
    lifecycle.addObserver(observer)
    onDispose { lifecycle.removeObserver(observer); scanJob?.cancel() }
   }
   val sorted = remember(books,sort,descending) {
    val list = when(sort) {
     1 -> books.sortedWith(compareBy<BookEntry> { it.modified }.thenBy { it.name.lowercase() })
     2 -> books.sortedWith(compareBy<BookEntry> { it.size }.thenBy { it.name.lowercase() })
     else -> books.sortedBy { it.name.lowercase() }
    }
    if(descending) list.asReversed() else list
   }
   MaterialTheme(colorScheme = if(dark) darkColorScheme(primary=colors[theme]) else lightColorScheme(primary=colors[theme])) {
    CompositionLocalProvider(LocalLayoutDirection provides if(arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
    Scaffold { padding ->
     BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
      val wide = maxWidth >= 840.dp
      val short = maxHeight < 480.dp
      Row(Modifier.fillMaxSize()) {
       if(wide) { NavigationRail { tabs.forEachIndexed { i, title -> NavigationRailItem(selected=pager.currentPage==i,onClick={scope.launch { pager.animateScrollToPage(i) }},icon={Text(listOf("⌂","▤","⚙")[i])},label={Text(title)}) } } }
     Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment=Alignment.CenterHorizontally) {
      Text("AQLAM", fontSize=if(short) 28.sp else if(wide) 56.sp else 42.sp, fontWeight=FontWeight.Bold, color=MaterialTheme.colorScheme.primary)
      Text("by MOKHALAD", fontSize=12.sp)
      if(!wide) TabRow(selectedTabIndex=pager.currentPage) {
       tabs.forEachIndexed { i, title -> Tab(selected=pager.currentPage==i,onClick={scope.launch { pager.animateScrollToPage(i) }},text={Text(title)}) }
      }
      HorizontalPager(state=pager,modifier=Modifier.weight(1f)) { page ->
       Box(Modifier.fillMaxSize(), contentAlignment=Alignment.TopCenter) {
       Column(Modifier.widthIn(max=if(wide) 900.dp else 600.dp).fillMaxWidth().fillMaxHeight().then(if(page==1) Modifier else Modifier.verticalScroll(rememberScrollState())).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        if(page==2) {
         Text(if(arabic) "تخصيص MIRA" else "MIRA customization",style=MaterialTheme.typography.headlineSmall)
         Row(verticalAlignment=Alignment.CenterVertically) { Text("العربية",Modifier.weight(1f)); Switch(arabic,{arabic=it;prefs.edit().putBoolean("arabic",it).apply()}) }
         Row(verticalAlignment=Alignment.CenterVertically) { Text(if(arabic) "الوضع الليلي" else "Dark mode",Modifier.weight(1f)); Switch(dark,{dark=it;prefs.edit().putBoolean("dark",it).apply()}) }
         Text(if(arabic) "شفافية البطاقات" else "Card opacity")
         Slider(value=opacity,onValueChange={opacity=it;prefs.edit().putFloat("opacity",it).apply()},valueRange=.15f..1f)
         var expanded by remember { mutableStateOf(false) }
         Box { Button(onClick={expanded=true}) { Text(names[theme]) }; DropdownMenu(expanded=expanded,onDismissRequest={expanded=false}) { names.forEachIndexed { i,n -> DropdownMenuItem(text={Text(n)},onClick={theme=i;expanded=false;prefs.edit().putInt("theme",i).apply()}) } } }
        } else {
         Card(colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surfaceVariant.copy(alpha=opacity)),modifier=Modifier.fillMaxWidth()) {
          Column(Modifier.padding(24.dp)) {
           Text(if(page==0) { if(arabic) "مرحباً بك في أقلام" else "Welcome to AQLAM" } else { if(arabic) "مكتبة أقلام" else "AQLAM Library" },style=MaterialTheme.typography.headlineSmall)
           Text(if(arabic) "الكتب: ${books.size}" else "Books: ${books.size}")
          }
         }
         if(!allowed) Button(onClick={requestAccess()},modifier=Modifier.fillMaxWidth()) { Text(if(arabic) "السماح بفحص جميع الملفات" else "Allow file scanning") }
         else OutlinedButton(enabled=!busy,onClick={scan()},modifier=Modifier.fillMaxWidth()) { Text(if(arabic) "إعادة فحص الذاكرة" else "Rescan storage") }
         if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
         if(page==1) {
          var menu by remember { mutableStateOf(false) }
          val labels = if(arabic) listOf("الاسم","التاريخ","الحجم") else listOf("Name","Date","Size")
          Row(verticalAlignment=Alignment.CenterVertically) {
           Box {
            OutlinedButton(onClick={menu=true}) { Text((if(arabic) "فرز: " else "Sort: ") + labels[sort]) }
            DropdownMenu(expanded=menu,onDismissRequest={menu=false}) {
             labels.forEachIndexed { i,label -> DropdownMenuItem(text={Text(label)},onClick={sort=i;menu=false;prefs.edit().putInt("sort",i).apply()}) }
            }
           }
           TextButton(onClick={descending=!descending;prefs.edit().putBoolean("descending",descending).apply()}) { Text(if(descending) { if(arabic) "تنازلي ↓" else "Descending ↓" } else { if(arabic) "تصاعدي ↑" else "Ascending ↑" }) }
          }
          if(books.isEmpty() && !busy) Text(if(arabic) "لم يتم العثور على كتب" else "No books found")
          LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)) {
           items(sorted,key={it.path}) { book ->
            Card(modifier=Modifier.fillMaxWidth(),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surfaceVariant.copy(alpha=opacity))) {
             Column(Modifier.padding(16.dp)) {
              Text(book.name,style=MaterialTheme.typography.titleMedium)
              Text(book.name.substringAfterLast('.').uppercase() + " • " + android.text.format.Formatter.formatFileSize(this@MainActivity,book.size))
              Text(java.text.DateFormat.getDateInstance().format(java.util.Date(book.modified)),style=MaterialTheme.typography.bodySmall)
             }
            }
           }
          }
         }
        }
       }
       }
      }
     }
      }
     }
    }
    }
   }
  }
 }
 private data class BookEntry(val path:String,val name:String,val size:Long,val modified:Long)
 private fun hasFileAccess(): Boolean = if(Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)==PackageManager.PERMISSION_GRANTED
 private suspend fun scanBooks(library:File, allowed:Boolean):List<BookEntry> {
  val roots = mutableListOf(library)
  if(allowed) {
   roots.add(Environment.getExternalStorageDirectory())
   if(Build.VERSION.SDK_INT >= 30) getSystemService(StorageManager::class.java).storageVolumes.mapNotNullTo(roots) { it.directory }
   else getExternalFilesDirs(null).filterNotNull().mapNotNullTo(roots) { f -> f.path.substringBefore("/Android/data/").takeIf { it != f.path }?.let { File(it) } }
  }
  val seen = HashSet<String>()
  val result = ArrayList<BookEntry>()
  val queue = java.util.ArrayDeque<File>()
  roots.forEach { queue.add(it) }
  while(queue.isNotEmpty()) {
   coroutineContext.ensureActive()
   val file = queue.removeLast()
   val canonical = try { file.canonicalPath } catch(e:Exception) { continue }
   if(!seen.add(canonical)) continue
   if(file.isDirectory) {
    if(file.name == "Android" && file != library) continue
    try { file.listFiles()?.forEach { queue.add(it) } } catch(e:SecurityException) { }
   } else if(file.isFile && file.extension.lowercase() in setOf("pdf","epub","txt")) {
    result.add(BookEntry(canonical,file.name,file.length(),file.lastModified()))
   }
  }
  return result
 }
}
