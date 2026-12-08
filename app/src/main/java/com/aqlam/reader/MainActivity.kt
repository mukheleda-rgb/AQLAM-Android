package com.aqlam.reader

import android.os.Bundle
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.animation.core.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.blur
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.PagerState
import kotlin.math.abs
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.ui.graphics.asImageBitmap
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import org.json.JSONArray
import org.json.JSONObject
import androidx.activity.compose.BackHandler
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
   val tabs = if(arabic) listOf("الرئيسية","المكتبة","الرفوف","الإعدادات") else listOf("Home","Library","Shelves","Settings")
   val pager = rememberPagerState { 4 }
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
   var grid by remember { mutableStateOf(prefs.getBoolean("grid",true)) }
   var shelves by remember { mutableStateOf(loadShelves(prefs.getString("shelves","[]") ?: "[]")) }
   fun saveShelves(value:List<Shelf>) { shelves=value; prefs.edit().putString("shelves",JSONArray().apply { value.forEach { shelf -> put(JSONObject().put("id",shelf.id).put("name",shelf.name).put("paths",JSONArray(shelf.paths))) } }.toString()).apply() }
   var selected by remember { mutableStateOf<BookEntry?>(null) }
   var reader by remember { mutableStateOf<BookEntry?>(null) }
   var addToShelf by remember { mutableStateOf<BookEntry?>(null) }
   var editShelf by remember { mutableStateOf<Shelf?>(null) }
   var shelfName by remember { mutableStateOf("") }
   var info by remember { mutableStateOf<BookEntry?>(null) }
   var removeShelf by remember { mutableStateOf<Shelf?>(null) }
   var effects by remember { mutableStateOf(prefs.getBoolean("effects",true)) }
   var bgTarget by remember { mutableIntStateOf(0) }
   var bgRevision by remember { mutableIntStateOf(0) }
   var dim by remember { mutableFloatStateOf(prefs.getFloat("bgDim",.45f)) }
   var blur by remember { mutableFloatStateOf(prefs.getFloat("bgBlur",0f)) }
   val bgPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if(uri!=null) { val target=bgTarget; scope.launch {
     val ok=withContext(Dispatchers.IO) { try { contentResolver.openInputStream(uri)?.use { input -> File(filesDir,"bg"+target).outputStream().use { input.copyTo(it) } } != null } catch(e:Exception){false} }
     if(ok) bgRevision++
    } }
   }
   val pulse=rememberInfiniteTransition(label="title")
   val phase by pulse.animateFloat(0f,1f,infiniteRepeatable(tween(2200),RepeatMode.Reverse),label="phase")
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
    BackHandler(reader!=null) { reader=null }
    if(reader!=null) { ReaderScreen(reader!!,arabic){reader=null} } else Scaffold { padding ->
     BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
      val wide = maxWidth >= 840.dp
      val short = maxHeight < 480.dp
      Row(Modifier.fillMaxSize()) {
       if(wide) { NavigationRail { tabs.forEachIndexed { i, title -> NavigationRailItem(selected=pager.currentPage==i,onClick={scope.launch { pager.animateScrollToPage(i) }},icon={Text(listOf("⌂","▤","▥","⚙")[i])},label={Text(title)}) } } }
     Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment=Alignment.CenterHorizontally) {
      Text("AQLAM", fontSize=if(short) 28.sp else if(wide) 56.sp else 42.sp, fontWeight=FontWeight.Bold, color=MaterialTheme.colorScheme.primary.copy(alpha=if(effects) .7f+.3f*phase else 1f),modifier=Modifier.graphicsLayer { if(effects) { scaleX=1f+.035f*phase;scaleY=scaleX } })
      Text("by MOKHALAD", fontSize=12.sp)
      if(!wide) TabRow(selectedTabIndex=pager.currentPage) {
       tabs.forEachIndexed { i, title -> Tab(selected=pager.currentPage==i,onClick={scope.launch { pager.animateScrollToPage(i) }},text={Text(title,modifier=Modifier.graphicsLayer { if(effects && pager.currentPage==i) { scaleX=1f+.06f*phase;scaleY=scaleX } })}) }
      }
      HorizontalPager(state=pager,modifier=Modifier.weight(1f)) { page ->
       Box(Modifier.fillMaxSize(), contentAlignment=Alignment.TopCenter) {
       val bg by produceState<Bitmap?>(null,page,bgRevision) { value=withContext(Dispatchers.IO) { try { android.graphics.BitmapFactory.decodeFile(File(filesDir,"bg"+page).path,android.graphics.BitmapFactory.Options().apply { inSampleSize=2 }) } catch(e:Exception){null} } }
       bg?.let { Image(it.asImageBitmap(),null,Modifier.fillMaxSize().blur(blur.dp),contentScale=ContentScale.Crop);Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha=dim))) }
       Column(Modifier.widthIn(max=if(wide) 900.dp else 600.dp).fillMaxWidth().fillMaxHeight().then(if(page==1 || page==2) Modifier else Modifier.verticalScroll(rememberScrollState())).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        if(page==3) {
         Text(if(arabic) "تخصيص MIRA" else "MIRA customization",style=MaterialTheme.typography.headlineSmall)
         Row(verticalAlignment=Alignment.CenterVertically) { Text("العربية",Modifier.weight(1f)); Switch(arabic,{arabic=it;prefs.edit().putBoolean("arabic",it).apply()}) }
         Row(verticalAlignment=Alignment.CenterVertically) { Text(if(arabic) "الوضع الليلي" else "Dark mode",Modifier.weight(1f)); Switch(dark,{dark=it;prefs.edit().putBoolean("dark",it).apply()}) }
         Text(if(arabic) "شفافية البطاقات" else "Card opacity")
         Slider(value=opacity,onValueChange={opacity=it;prefs.edit().putFloat("opacity",it).apply()},valueRange=.15f..1f)
         Row(verticalAlignment=Alignment.CenterVertically) { Text(if(arabic) "تأثيرات العنوان والتبويبات" else "Title and tab effects",Modifier.weight(1f));Switch(effects,{effects=it;prefs.edit().putBoolean("effects",it).apply()}) }
         tabs.forEachIndexed { i,label -> Row(verticalAlignment=Alignment.CenterVertically) { Text(label,Modifier.weight(1f));TextButton(onClick={bgTarget=i;bgPicker.launch(arrayOf("image/*"))}){Text(if(arabic) "صورة" else "Image")};TextButton(onClick={File(filesDir,"bg"+i).delete();bgRevision++}){Text(if(arabic) "إزالة" else "Remove")} } }
         Text(if(arabic) "تعتيم الخلفية" else "Background dim")
         Slider(dim,{dim=it;prefs.edit().putFloat("bgDim",it).apply()})
         Text(if(arabic) "تمويه الخلفية" else "Background blur")
         Slider(blur,{blur=it;prefs.edit().putFloat("bgBlur",it).apply()},valueRange=0f..24f)
         var expanded by remember { mutableStateOf(false) }
         Box { Button(onClick={expanded=true}) { Row(verticalAlignment=Alignment.CenterVertically) { Box(Modifier.size(18.dp).background(colors[theme])); Spacer(Modifier.width(8.dp)); Text(names[theme]) } }; DropdownMenu(expanded=expanded,onDismissRequest={expanded=false}) { names.forEachIndexed { i,n -> DropdownMenuItem(text={Row(verticalAlignment=Alignment.CenterVertically) { Box(Modifier.size(22.dp).background(colors[i])); Spacer(Modifier.width(12.dp)); Text(n) }},onClick={theme=i;expanded=false;prefs.edit().putInt("theme",i).apply()}) } } }
        } else if(page==2) {
         Button(onClick={shelfName="";editShelf=Shelf(UUID.randomUUID().toString(),"",emptyList())}) { Text(if(arabic) "إنشاء رف جديد" else "Create shelf") }
         val shelfState=rememberLazyListState()
         LazyColumn(Modifier.weight(1f),state=shelfState,verticalArrangement=Arrangement.spacedBy(16.dp)) {
          items(shelves,key={it.id}) { shelf ->
           var drag by remember { mutableFloatStateOf(0f) }
           Column(Modifier.zIndex(if(drag!=0f) 1f else 0f).graphicsLayer { translationY=drag }) {
            Row(verticalAlignment=Alignment.CenterVertically) {
             Text(shelf.name,Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
             Text("↕",Modifier.pointerInput(shelf.id,shelves) { detectDragGesturesAfterLongPress(onDragStart={drag=0f},onDragCancel={drag=0f},onDragEnd={
              val from=shelves.indexOfFirst { it.id==shelf.id }
              val current=shelfState.layoutInfo.visibleItemsInfo.firstOrNull { it.key==shelf.id }
              val center=(current?.let { it.offset+it.size/2 } ?: 0)+drag
              val to=shelfState.layoutInfo.visibleItemsInfo.minByOrNull { abs(it.offset+it.size/2-center) }?.index ?: from
              if(from>=0 && from!=to) saveShelves(shelves.toMutableList().apply { add(to,removeAt(from)) })
              drag=0f
             }) { change,amount -> change.consume();drag+=amount.y } }.sizeIn(minWidth=56.dp,minHeight=56.dp).padding(16.dp),fontSize=26.sp)
             var options by remember { mutableStateOf(false) }
             Box { TextButton(onClick={options=true},modifier=Modifier.sizeIn(minWidth=56.dp,minHeight=56.dp)) { Text("⋮",fontSize=28.sp) }; DropdownMenu(options,{options=false}) {
              DropdownMenuItem(text={Text(if(arabic) "إعادة تسمية" else "Rename")},onClick={options=false;shelfName=shelf.name;editShelf=shelf})
              DropdownMenuItem(text={Text(if(arabic) "حذف الرف" else "Delete shelf")},onClick={options=false;removeShelf=shelf})
             } }
            }
            val members=books.filter { it.path in shelf.paths }
            if(members.isEmpty()) Text(if(arabic) "أضف كتباً من المكتبة" else "Add books from library")
            LazyRow(horizontalArrangement=Arrangement.spacedBy(10.dp)) { items(members,key={it.path}) { book -> BookTile(book, true, opacity, Modifier.width(120.dp),onLong={selected=book}){reader=book} } }
           }
          }
         }
        } else {
         var menu by remember { mutableStateOf(false) }
         val header: @Composable () -> Unit = { Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
         Card(colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surfaceVariant.copy(alpha=opacity)),modifier=Modifier.fillMaxWidth()) {
          Column(Modifier.padding(24.dp)) {
           Text(if(page==0) { if(arabic) "مرحباً بك في أقلام" else "Welcome to AQLAM" } else { if(arabic) "مكتبة أقلام" else "AQLAM Library" },style=MaterialTheme.typography.headlineSmall)
           Text(if(arabic) "الكتب: ${books.size}" else "Books: ${books.size}")
          }
         }
         if(!allowed) Button(onClick={requestAccess()},modifier=Modifier.fillMaxWidth()) { Text(if(arabic) "السماح بفحص جميع الملفات" else "Allow file scanning") }
         else OutlinedButton(enabled=!busy,onClick={scan()},modifier=Modifier.fillMaxWidth()) { Text(if(arabic) "إعادة فحص الذاكرة" else "Rescan storage") }
         if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())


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
          TextButton(onClick={grid=!grid;prefs.edit().putBoolean("grid",grid).apply()}) { Text(if(grid) { if(arabic) "عرض قائمة" else "List view" } else { if(arabic) "عرض بطاقات" else "Grid view" }) }

         } }
         if(page==0) { header() } else {
          if(grid) LazyVerticalGrid(columns=GridCells.Adaptive(120.dp),modifier=Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
           item(span={GridItemSpan(maxLineSpan)}) { header() }
           items(sorted,key={it.path}) { book -> BookTile(book,true,opacity,Modifier.fillMaxWidth(),onLong={selected=book}){reader=book} }
          } else LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)) {
           item { header() }
           items(sorted,key={it.path}) { book -> BookTile(book,false,opacity,Modifier.fillMaxWidth(),onLong={selected=book}){reader=book} }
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
    selected?.let { book -> AlertDialog(onDismissRequest={selected=null},title={Text(book.name)},text={Column {
     TextButton(onClick={selected=null;reader=book}) { Text(if(arabic) "فتح الكتاب" else "Open book") }
     TextButton(onClick={selected=null;addToShelf=book}) { Text(if(arabic) "إضافة أو إزالة من رف" else "Manage shelves") }
     TextButton(onClick={selected=null;info=book}) { Text(if(arabic) "معلومات الملف" else "File information") }
    }},confirmButton={TextButton(onClick={selected=null}) { Text(if(arabic) "إغلاق" else "Close") }}) }
    addToShelf?.let { book -> AlertDialog(onDismissRequest={addToShelf=null},title={Text(if(arabic) "اختيار الرفوف" else "Choose shelves")},text={Column(Modifier.verticalScroll(rememberScrollState())) {
     shelves.forEach { shelf -> Row(verticalAlignment=Alignment.CenterVertically) { Checkbox(checked=book.path in shelf.paths,onCheckedChange={ checked -> saveShelves(shelves.map { if(it.id==shelf.id) it.copy(paths=if(checked) (it.paths+book.path).distinct() else it.paths-book.path) else it }) });Text(shelf.name) } }
     if(shelves.isEmpty()) Text(if(arabic) "أنشئ رفاً أولاً" else "Create a shelf first")
    }},confirmButton={TextButton(onClick={addToShelf=null}){Text(if(arabic) "تم" else "Done")}}) }
    editShelf?.let { shelf -> AlertDialog(onDismissRequest={editShelf=null},title={Text(if(arabic) "اسم الرف" else "Shelf name")},text={OutlinedTextField(shelfName,{shelfName=it},singleLine=true)},confirmButton={TextButton(enabled=shelfName.isNotBlank(),onClick={val updated=shelf.copy(name=shelfName.trim());saveShelves(if(shelves.any { it.id==shelf.id }) shelves.map { if(it.id==shelf.id) updated else it } else shelves+updated);editShelf=null}){Text(if(arabic) "حفظ" else "Save")}}) }
    removeShelf?.let { shelf -> AlertDialog(onDismissRequest={removeShelf=null},title={Text(if(arabic) "حذف الرف فقط؟" else "Delete shelf only?")},confirmButton={TextButton(onClick={saveShelves(shelves.filterNot { it.id==shelf.id });removeShelf=null}){Text(if(arabic) "حذف" else "Delete")}},dismissButton={TextButton(onClick={removeShelf=null}){Text(if(arabic) "إلغاء" else "Cancel")}}) }
    info?.let { book -> AlertDialog(onDismissRequest={info=null},title={Text(book.name)},text={Text(book.path+"\\n"+android.text.format.Formatter.formatFileSize(this@MainActivity,book.size))},confirmButton={TextButton(onClick={info=null}){Text("OK")}}) }
    }
   }
  }
 }
 private data class BookEntry(val path:String,val name:String,val size:Long,val modified:Long)
 private data class Shelf(val id:String,val name:String,val paths:List<String>)
 private fun loadShelves(raw:String):List<Shelf> = try { val a=JSONArray(raw); List(a.length()) { i -> val o=a.getJSONObject(i);val p=o.getJSONArray("paths");Shelf(o.getString("id"),o.getString("name"),List(p.length()){p.getString(it)}) } } catch(e:Exception){emptyList()}
 @OptIn(ExperimentalFoundationApi::class)
 @Composable private fun BookTile(book:BookEntry,grid:Boolean,opacity:Float,modifier:Modifier,onLong:()->Unit,onClick:()->Unit) {
  val cover by produceState<Bitmap?>(null,book.path,book.modified) { value=withContext(Dispatchers.IO) { if(book.name.endsWith(".pdf",true)) pdfPage(book.path,0,220).first else if(book.name.endsWith(".epub",true)) epubCover(book.path) else null } }
  Card(modifier=modifier.combinedClickable(onClick=onClick,onLongClick=onLong),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surfaceVariant.copy(alpha=opacity))) {
   if(grid) Column(Modifier.padding(8.dp)) { Cover(book,cover,Modifier.fillMaxWidth().aspectRatio(.68f));Text(book.name,maxLines=2,style=MaterialTheme.typography.bodyMedium) }
   else Row(Modifier.padding(8.dp),verticalAlignment=Alignment.CenterVertically) { Cover(book,cover,Modifier.width(52.dp).aspectRatio(.68f));Spacer(Modifier.width(12.dp));Column { Text(book.name,maxLines=2);Text(android.text.format.Formatter.formatFileSize(this@MainActivity,book.size)) } }
  }
 }
 @Composable private fun Cover(book:BookEntry,bitmap:Bitmap?,modifier:Modifier) {
  Box(modifier.background(MaterialTheme.colorScheme.primaryContainer),contentAlignment=Alignment.Center) { if(bitmap!=null) Image(bitmap.asImageBitmap(),book.name,Modifier.fillMaxSize()) else Text(book.name.substringAfterLast('.').uppercase(),color=MaterialTheme.colorScheme.onPrimaryContainer) }
 }
 private fun pdfPage(path:String,index:Int,width:Int):Pair<Bitmap?,Int> = try {
  ParcelFileDescriptor.open(File(path),ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use { pdf ->
   if(pdf.pageCount==0) null to 0 else pdf.openPage(index.coerceIn(0,pdf.pageCount-1)).use { page ->
    val h=(width.toLong()*page.height/page.width).toInt().coerceIn(1,2400)
    val bmp=Bitmap.createBitmap(width,h,Bitmap.Config.ARGB_8888);bmp.eraseColor(android.graphics.Color.WHITE);page.render(bmp,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);bmp to pdf.pageCount
   }
  } }
 } catch(e:Exception){null to 0}
 private fun epubCover(path:String):Bitmap? = try { java.util.zip.ZipFile(path).use { zip -> val entry=zip.entries().asSequence().firstOrNull { !it.isDirectory && it.name.contains("cover",true) && it.name.substringAfterLast('.').lowercase() in setOf("jpg","jpeg","png","webp") && it.size in 1..10000000 }; if(entry==null) null else zip.getInputStream(entry).use { android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize=4 }) } } } catch(e:Exception){null}
 @Composable private fun ReaderScreen(book:BookEntry,arabic:Boolean,close:()->Unit) {
  val prefs=getSharedPreferences("reading",MODE_PRIVATE)
  var page by remember(book.path){mutableIntStateOf(prefs.getInt(book.path,0).coerceAtLeast(0))}
  val pdf=book.name.endsWith(".pdf",true)
  var vertical by remember { mutableStateOf(prefs.getBoolean("vertical",false)) }
  var effect by remember { mutableIntStateOf(prefs.getInt("effect",1)) }
  val count by produceState(0,book.path) { if(pdf) value=withContext(Dispatchers.IO){pdfPage(book.path,0,32).second} }
  val content by produceState<String?>(null,book.path) { if(!pdf) value=withContext(Dispatchers.IO){try { if(book.name.endsWith(".txt",true)) File(book.path).bufferedReader().use { it.readText().take(1000000) } else java.util.zip.ZipFile(book.path).use { zip -> zip.entries().asSequence().filter { !it.isDirectory && it.name.substringAfterLast('.').lowercase() in setOf("html","xhtml","htm") }.take(100).joinToString("\\n\\n") { e -> zip.getInputStream(e).bufferedReader().use { r -> val buf=CharArray(50000);val n=r.read(buf);if(n>0) android.text.Html.fromHtml(String(buf,0,n),0).toString() else "" } }.take(1000000) } } catch(e:Exception){""}} }
  Scaffold { padding -> Column(Modifier.fillMaxSize().padding(padding).padding(12.dp)) {
   Row(verticalAlignment=Alignment.CenterVertically){TextButton(onClick=close){Text(if(arabic) "رجوع" else "Back")};Text(book.name,Modifier.weight(1f),maxLines=2)}
   Row { TextButton(onClick={vertical=!vertical;prefs.edit().putBoolean("vertical",vertical).apply()}){Text(if(vertical) { if(arabic) "عمودي" else "Vertical" } else { if(arabic) "أفقي" else "Horizontal" })};TextButton(onClick={effect=(effect+1)%3;prefs.edit().putInt("effect",effect).apply()}){Text((if(arabic) "تأثير: " else "Effect: ")+ (if(arabic) listOf("بدون","تلاشي","تكبير") else listOf("None","Fade","Scale"))[effect])} }
   if(pdf && count==0) Text(if(arabic) "جارٍ فتح PDF أو تعذر فتحه" else "Opening PDF or unable to open")
   else if(!pdf && content==null) CircularProgressIndicator()
   else {
    val chunks=remember(content){content.orEmpty().chunked(1600).ifEmpty { listOf("") }}
    val total=if(pdf) count else chunks.size
    val state=rememberPagerState(initialPage=page.coerceIn(0,total-1)){total}
    LaunchedEffect(state.currentPage){page=state.currentPage;prefs.edit().putInt(book.path,page).apply()}
    val body: @Composable (Int)->Unit = { index ->
     val offset=abs(state.currentPage-index+state.currentPageOffsetFraction).coerceIn(0f,1f)
     Box(Modifier.fillMaxSize().graphicsLayer { if(effect==1) alpha=1f-.65f*offset;if(effect==2){scaleX=1f-.15f*offset;scaleY=scaleX} },contentAlignment=Alignment.Center) {
      if(pdf) { val bmp by produceState<Bitmap?>(null,book.path,index){value=withContext(Dispatchers.IO){pdfPage(book.path,index,1200).first}};if(bmp!=null) Image(bmp!!.asImageBitmap(),book.name,Modifier.fillMaxSize(),contentScale=ContentScale.Fit) else CircularProgressIndicator() }
      else Text(chunks[index],Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),style=MaterialTheme.typography.bodyLarge)
     }
    }
    if(vertical) VerticalPager(state,Modifier.weight(1f)){body(it)} else HorizontalPager(state,Modifier.weight(1f)){body(it)}
    Text("${state.currentPage+1} / $total")
   }
  } }
 }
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
