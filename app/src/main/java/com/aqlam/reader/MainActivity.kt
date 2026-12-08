package com.aqlam.reader

import android.os.Bundle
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
   var books by remember { mutableStateOf(library.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") }?.sortedBy { it.name } ?: emptyList()) }
   var busy by remember { mutableStateOf(false) }
   var imported by remember { mutableIntStateOf(0) }
   var failed by remember { mutableIntStateOf(0) }
   var showResult by remember { mutableStateOf(false) }
   val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
    if (uris.isNotEmpty() && !busy) {
     busy = true
     showResult = false
     scope.launch {
      try {
       val count = withContext(Dispatchers.IO) {
        uris.count { uri -> importBook(uri, library) }
       }
       imported = count
       failed = uris.size - count
       books = withContext(Dispatchers.IO) { library.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") }?.sortedBy { it.name } ?: emptyList() }
       showResult = true
       pager.animateScrollToPage(1)
      } finally { busy = false }
     }
    }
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
       Column(Modifier.widthIn(max=if(wide) 900.dp else 600.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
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
         Button(enabled=!busy,onClick={picker.launch(arrayOf("application/pdf","application/epub+zip","text/plain","application/octet-stream","application/zip"))},modifier=Modifier.fillMaxWidth()) {
          Text(if(arabic) "استيراد الكتب" else "Import books")
         }
         if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
         if(showResult) Text(if(arabic) "تم الاستيراد: $imported، تعذر: $failed" else "Imported: $imported, failed: $failed")
         if(page==1) {
          if(books.isEmpty()) Text(if(arabic) "مكتبتك فارغة" else "Your library is empty")
          books.forEach { book ->
           Card(modifier=Modifier.fillMaxWidth(),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surfaceVariant.copy(alpha=opacity))) {
            Column(Modifier.padding(16.dp)) {
             Text(book.name,style=MaterialTheme.typography.titleMedium)
             Text(book.extension.uppercase() + " • " + (book.length()/1024) + " KB")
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
 private fun importBook(uri: Uri, library: File): Boolean {
  var temp: File? = null
  return try {
   val raw = contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use { if(it.moveToFirst()) it.getString(0) else null } ?: return false
   val name = raw.substringAfterLast('/').substringAfterLast('\\').filter { it.code >= 32 }.takeLast(180)
   val ext = name.substringAfterLast('.', "").lowercase()
   if(ext !in setOf("pdf","epub","txt")) return false
   var target = File(library,name)
   var index = 1
   while(target.exists()) { target = File(library, name.substringBeforeLast('.') + " (" + index++ + ")." + ext) }
   val pending = File(library, UUID.randomUUID().toString() + ".part")
   temp = pending
   val input = contentResolver.openInputStream(uri) ?: return false
   input.use { source -> pending.outputStream().use { source.copyTo(it) } }
   pending.renameTo(target)
  } catch(e: Exception) { false } finally { temp?.delete() }
 }
}
