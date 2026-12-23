package com.aqlam.reader

import android.os.Bundle
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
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
import android.os.SystemClock
import android.content.SharedPreferences
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.MutableStateFlow

internal data class BookEntry(
    val path: String,
    val name: String,
    val size: Long,
    val modified: Long,
    val addedAt: Long = modified,
)

open class MainActivity : ComponentActivity() {
 internal val repositories by lazy { AqlamRepositories(this) }
 internal val libraryModel by lazy { ViewModelProvider(this)[LibraryViewModel::class.java] }
 internal val shelvesModel by lazy { ViewModelProvider(this)[ShelvesViewModel::class.java] }
 internal val homeModel by lazy { ViewModelProvider(this)[HomeViewModel::class.java] }
 internal val settingsModel by lazy { ViewModelProvider(this)[SettingsViewModel::class.java] }
 internal val discoverModel by lazy { ViewModelProvider(this)[DiscoverViewModel::class.java] }
 internal val readerModel by lazy { ViewModelProvider(this)[ReaderViewModel::class.java] }
 internal var customFamily by mutableStateOf<androidx.compose.ui.text.font.FontFamily?>(null)
 internal fun loadCustomFont():androidx.compose.ui.text.font.FontFamily?=try{
  val f=File(filesDir,"custom-font.otf")
  if(f.isFile)androidx.compose.ui.text.font.FontFamily(android.graphics.Typeface.createFromFile(f))else null
 }catch(e:Exception){null}
 internal fun importCustomFont(uri:Uri):androidx.compose.ui.text.font.FontFamily?{
  val temp=File(filesDir,"custom-font.part")
  return try{
   val input=contentResolver.openInputStream(uri) ?: return null
   input.use{src->temp.outputStream().use{dst->val buffer=ByteArray(8192);var total=0;while(true){val n=src.read(buffer);if(n<0)break;total+=n;require(total<=10000000);dst.write(buffer,0,n)}}}
   val typeface=android.graphics.Typeface.createFromFile(temp)
   val folder=File(filesDir,"fonts").apply{mkdirs()};val stored=File(folder,UUID.randomUUID().toString()+".otf");temp.copyTo(stored);require(temp.renameTo(File(filesDir,"custom-font.otf")))
   val name=try{contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{c->if(c.moveToFirst())c.getString(0)else null}}catch(e:Exception){null}
   val label=name?.substringBeforeLast('.')?.take(100)?.takeIf{it.isNotBlank()}?:"Imported font"
   repositories.settings.edit().putString("fontLabel:"+stored.name,label).putString("activeFontFile",stored.name).putString("activeFontLabel",label).apply()
   androidx.compose.ui.text.font.FontFamily(typeface)
  }catch(e:Exception){null}finally{temp.delete()}
 }
 internal val libraryIndex by lazy{LibraryIndex.open(this)}
 internal val localErrors by lazy { AqlamErrorLog(applicationContext) }
 internal data class ReaderRequest(val serial: Long, val path: String)
 private var readerRequestSerial = 0L
 internal val readerRequests = MutableStateFlow<ReaderRequest?>(null)


 internal val inboundBook = MutableStateFlow<BookEntry?>(null)
 internal var receivingExternalBook by mutableStateOf(false)
 private var inboundJob: kotlinx.coroutines.Job? = null
 private fun acceptReaderIntent(intent: Intent?) {
  if (this is ExternalReadingActivity) {
   inboundJob?.cancel()
   inboundBook.value = null
   receivingExternalBook = true
   inboundJob = lifecycleScope.launch {
    val result = withContext(Dispatchers.IO) { IncomingBook.copy(this@MainActivity, intent) }
    receivingExternalBook = false
    if (result == null) {
     val arabic = repositories.settings.getBoolean("arabic", true)
     val configuration = android.content.res.Configuration(resources.configuration).apply {
      setLocale(if (arabic) java.util.Locale.forLanguageTag("ar") else java.util.Locale.ENGLISH)
     }
     showReaderMessage(createConfigurationContext(configuration).getString(R.string.open_with_failed))
     if (readerModel.book.value == null) finish()
    } else {
     inboundBook.value = result
    }
   }
   return
  }
  val path = ReaderLaunchPolicy.requestedPath(intent) ?: return
  readerRequests.value = ReaderRequest(++readerRequestSerial, path)
 }

 override fun onNewIntent(intent: Intent) {
  super.onNewIntent(intent)
  setIntent(intent)
  acceptReaderIntent(intent)
 }
 internal var metadataRevision by mutableIntStateOf(0)
 internal var bookLabels by mutableStateOf(BookLabels())
 private lateinit var metadataPrefs: SharedPreferences
 private val metadataListener = SharedPreferences.OnSharedPreferenceChangeListener { settings, key ->
  if (key == null || key.startsWith("title:") || key.startsWith("author:")) {
   bookLabels = BookLabels.fromPreferences(settings.all)
  }
 }

 override fun onDestroy() {
  if (::metadataPrefs.isInitialized) metadataPrefs.unregisterOnSharedPreferenceChangeListener(metadataListener)
  super.onDestroy()
 }
 internal var cardCorners by mutableFloatStateOf(14f)
 internal data class CachedPage(val bitmap:Bitmap,val count:Int)
 internal val readerPages=object:android.util.LruCache<String,CachedPage>(24*1024*1024){override fun sizeOf(key:String,value:CachedPage)=value.bitmap.allocationByteCount}
 override fun onTrimMemory(level: Int) {
  super.onTrimMemory(level)
  if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
   readerPages.evictAll()
   trimAqlamVisualMemory()
  }
 }
 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  enableEdgeToEdge()
  if (savedInstanceState == null) acceptReaderIntent(intent)
  customFamily=loadCustomFont()
  val prefs = repositories.settings
  metadataPrefs = prefs
  bookLabels = BookLabels.fromPreferences(prefs.all)
  prefs.registerOnSharedPreferenceChangeListener(metadataListener)
  cardCorners=prefs.getFloat("cardCorners",14f).coerceIn(0f,30f)
  val library = File(filesDir, "books").apply { mkdirs() }
  val downloads = BookDownloads(this, library)
  val reading = repositories.reading
  val bookIdentity = BookIdentityRegistry(this)
  val trash = BookTrash(this, library)
  val safLibrary = SafLibrary(this, library)
  BookTrashCleanupWorker.enqueue(this)
  shelvesModel.setShelves(repositories.books.loadShelves())
  homeModel.setFavorites(repositories.books.favorites())
  homeModel.setRecent(repositories.books.recent())
  homeModel.setFavoriteShelf(repositories.books.favoriteShelf())
  setContent {
   AqlamApp(prefs, library, downloads, reading, bookIdentity, trash, safLibrary)
  }
 }
 internal fun loadPaths(raw:String):List<String> = try { val a=JSONArray(raw);List(a.length()){a.getString(it)} } catch(e:Exception){emptyList()}
 @Composable
 internal fun LibraryBanner(books: List<BookEntry>, arabic: Boolean, opacity: Float, bg: Bitmap?, visible: Boolean) {
  val base=remember(bg){if(bg!=null) Color(bg.getPixel(bg.width/2,bg.height/2)) else Color(0xFF173C3A)}
  val active = rememberAqlamMotionAllowed(visible = visible && books.isNotEmpty())
  val shift = if (active) {
   val motion = rememberInfiniteTransition(label = "covers")
   motion.animateFloat(
    0f, 1f, infiniteRepeatable(tween(4500, easing = LinearEasing), RepeatMode.Restart), label = "shift"
   )
  } else remember { mutableFloatStateOf(0f) }
  var start by remember { mutableIntStateOf(0) }
  LaunchedEffect(books.size, active) {
   if (active) while (books.isNotEmpty()) {
    kotlinx.coroutines.delay(4000)
    start = (start + 1) % books.size
   }
  }
  Box(Modifier.fillMaxWidth().height(145.dp).clip(RoundedCornerShape(18.dp)).background(Brush.horizontalGradient(listOf(base,MaterialTheme.colorScheme.surfaceVariant))).clipToBounds()) {
   Canvas(Modifier.fillMaxSize()){for(i in 0..9)drawLine(Color.White.copy(alpha=.08f),Offset(0f,i*size.height/8),Offset(size.width,i*size.height/8-50f),2f)}
   Row(Modifier.fillMaxSize(),verticalAlignment=Alignment.CenterVertically){
    Box(Modifier.fillMaxWidth(.3f).fillMaxHeight().clipToBounds(),contentAlignment=Alignment.Center){
     books.take(6).indices.forEach { i ->
      val book = books[(start + i) % books.size]
      val cover by cachedLibraryCover(book)
      Cover(book,cover,Modifier.width(56.dp).height(84.dp).graphicsLayer { rotationZ=30f;translationX=if(i%2==0) -18f else 18f;translationY=((i*65f-shift.value*390f+390f)%390f)-195f })
     }
    }
    Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally){val label=if(arabic)"مكتبة أقلام" else "AQLAM Library";Text(label,fontSize=25.sp,fontWeight=FontWeight.Bold);Text(label,fontSize=25.sp,modifier=Modifier.graphicsLayer{scaleY=-1f;alpha=.19f});Text("${books.size}",style=MaterialTheme.typography.bodySmall)}
   }
  }
 }
 internal fun orderBooks(books:List<BookEntry>,sort:Int,desc:Boolean):List<BookEntry>{val ordered=when(sort){1->books.sortedBy{it.modified};2->books.sortedBy{it.size};else->books.sortedBy{it.name.lowercase()}};return if(desc)ordered.asReversed() else ordered}
 @Composable internal fun SortChoice(arabic:Boolean,sort:Int,change:(Int)->Unit){var open by remember{mutableStateOf(false)};val labels=if(arabic)listOf("الاسم","التاريخ","الحجم")else listOf("Name","Date","Size");Box{TextButton(onClick={open=true}){Text(labels[sort.coerceIn(0,2)])};DropdownMenu(open,{open=false}){labels.forEachIndexed{i,label->DropdownMenuItem(text={Text(label)},onClick={change(i);open=false})}}}}

 @OptIn(ExperimentalFoundationApi::class)
 @Composable internal fun BookTile(book:BookEntry,grid:Boolean,opacity:Float,modifier:Modifier,onLong:()->Unit,onClick:()->Unit) {
  val cover by cachedLibraryCover(book)
  Card(modifier=modifier.combinedClickable(onClick=onClick,onLongClick=onLong),shape=RoundedCornerShape(cardCorners.dp),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surfaceVariant.copy(alpha=opacity))) {
   if(grid) Column(Modifier.padding(8.dp)) { Cover(book,cover,Modifier.fillMaxWidth().aspectRatio(.68f));Text(displayTitle(book),maxLines=2,style=MaterialTheme.typography.bodyMedium);if(bookAuthor(book).isNotBlank())Text(bookAuthor(book),maxLines=1,style=MaterialTheme.typography.labelSmall) }
   else Row(Modifier.padding(8.dp),verticalAlignment=Alignment.CenterVertically) { Cover(book,cover,Modifier.width(52.dp).aspectRatio(.68f));Spacer(Modifier.width(12.dp));Column { Text(displayTitle(book),maxLines=2);if(bookAuthor(book).isNotBlank())Text(bookAuthor(book),maxLines=1,style=MaterialTheme.typography.labelSmall);Text(android.text.format.Formatter.formatFileSize(this@MainActivity,book.size)) } }
  }
 }
 @Composable
 private fun cachedLibraryCover(book: BookEntry): State<Bitmap?> {
  val custom = remember(book.path) { coverFile(book) }
  return rememberCachedAqlamCover(this, book.path, book.modified, book.size, custom, metadataRevision) {
   when (formatOf(book)) {
    "pdf" -> pdfPage(book.path, 0, 220).first
    "epub" -> epubCover(book.path)
    "cbz" -> ReaderExtras.comicPage(book.path, 0, 220).first
    "cbr" -> RarComic.page(book.path, 0, 220).first
    else -> null
   }
  }
 }
 @Composable private fun Cover(book:BookEntry,bitmap:Bitmap?,modifier:Modifier) {
  Box(modifier.background(MaterialTheme.colorScheme.primaryContainer),contentAlignment=Alignment.Center) { if(bitmap!=null) Image(bitmap.asImageBitmap(),book.name,Modifier.fillMaxSize()) else Text(book.name.substringAfterLast('.').uppercase(),color=MaterialTheme.colorScheme.onPrimaryContainer) }
 }
 internal fun pdfPage(path:String,index:Int,width:Int):Pair<Bitmap?,Int> = try {
  ParcelFileDescriptor.open(File(path),ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use { pdf ->
   if(pdf.pageCount==0) null to 0 else if(width<=32) null to pdf.pageCount else pdf.openPage(index.coerceIn(0,pdf.pageCount-1)).use { page ->
    val size = PdfRenderBudget.fit(page.width, page.height, width)
    val bitmap = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
    try {
     bitmap.eraseColor(android.graphics.Color.WHITE)
     page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
     bitmap to pdf.pageCount
    } catch (error: Exception) {
     bitmap.recycle()
     throw error
    }
   }
  } }
 } catch(error: Exception){
  android.util.Log.w("AQLAM", "Could not render PDF page", error)
  null to 0
 }
 private fun epubCover(path:String):Bitmap? = try { java.util.zip.ZipFile(path).use { zip -> val entry=zip.entries().asSequence().firstOrNull { !it.isDirectory && it.name.contains("cover",true) && it.name.substringAfterLast('.').lowercase() in setOf("jpg","jpeg","png","webp") && it.size in 1..10000000 }; if(entry==null) null else zip.getInputStream(entry).use { android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize=4 }) } } } catch(e:Exception){null}
 @Composable
 internal fun ExternalBookButton(book: BookEntry, arabic: Boolean) {
  val scope = rememberCoroutineScope()
  var preparing by remember(book.path) { mutableStateOf(false) }
  TextButton(enabled = !preparing, onClick = {
   preparing = true
   scope.launch {
    try {
     val uri = withContext(Dispatchers.IO) {
      ExternalBook.prepare(this@MainActivity, File(book.path))
     }
     if (uri != null) {
      val reader = ExternalBook.viewIntent(uri, book.name)
       val chooser = Intent.createChooser(reader, null).apply {
        putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(
         android.content.ComponentName(this@MainActivity, ExternalReadingActivity::class.java)
        ))
       }
       startActivity(chooser)
     } else {
      showReaderMessage(if (arabic) "تعذر تجهيز الملف" else "Unable to prepare the file")
     }
    } catch (error: android.content.ActivityNotFoundException) {
     android.util.Log.w("AQLAM", "No external reader for the book", error)
     showReaderMessage(if (arabic) "لا يوجد قارئ متوافق" else "No compatible reader is installed")
    } catch (error: SecurityException) {
     android.util.Log.w("AQLAM", "Cannot share book with external reader", error)
     showReaderMessage(if (arabic) "تعذر فتح الملف خارج أقلام" else "Cannot open the book externally")
    } finally {
     preparing = false
    }
   }
  }) {
   val label = if (arabic) "فتح بتطبيق خارجي" else "Open with another app"
   Text(if (preparing) if (arabic) "جارٍ تجهيز الملف" else "Preparing file" else label)
  }
 }

 private fun showReaderMessage(message: String) {
  android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
 }

 @Composable internal fun ReadingReminderSettings(arabic:Boolean){
  val prefs=repositories.statistics
  var enabled by remember{mutableStateOf(prefs.getBoolean("reminder",false))}
  var hour by remember{mutableIntStateOf(prefs.getInt("reminderHour",20))}
  var minute by remember{mutableIntStateOf(prefs.getInt("reminderMinute",0))}
  val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted->
   enabled=granted;prefs.edit().putBoolean("reminder",granted).apply();ReadingReminder.schedule(this@MainActivity)
  }
  Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
   Text(if(arabic)"تذكير يومي بالقراءة" else "Daily reading reminder")
   Switch(enabled,{on->
    if(on && Build.VERSION.SDK_INT>=33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    else{enabled=on;prefs.edit().putBoolean("reminder",on).apply();ReadingReminder.schedule(this@MainActivity)}
   })
  }
  if(enabled)OutlinedButton(onClick={android.app.TimePickerDialog(this@MainActivity,{_,h,m->hour=h;minute=m;prefs.edit().putInt("reminderHour",h).putInt("reminderMinute",m).apply();ReadingReminder.schedule(this@MainActivity)},hour,minute,true).show()}){Text((if(arabic)"موعد التذكير: " else "Reminder time: ")+String.format(java.util.Locale.ROOT,"%02d:%02d",hour,minute))}
 }
 @Composable internal fun ReadingStats(arabic: Boolean, bg: Bitmap?, opacity: Float, openSettings: () -> Unit) {
  val stats=repositories.statistics
  var values by remember { mutableStateOf(stats.all.toMap()) }
  DisposableEffect(stats) {
   val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
    values = stats.all.toMap()
   }
   stats.registerOnSharedPreferenceChangeListener(listener)
   values = stats.all.toMap()
   onDispose { stats.unregisterOnSharedPreferenceChangeListener(listener) }
  }
  var today by remember { mutableStateOf(java.time.LocalDate.now().toString()) }
  LaunchedEffect(Unit) {
   while (true) {
    kotlinx.coroutines.delay(60000)
    today = java.time.LocalDate.now().toString()
   }
  }
  val goal = (values["goal"] as? Int ?: 30).coerceIn(5, 120)
  var details by remember { mutableStateOf(false) }
  val daily = values[today] as? Int ?: 0
  val month = values.entries.filter { it.key.startsWith(today.take(7)) }.sumOf { it.value as? Int ?: 0 }
  val year = values.entries.filter { it.key.startsWith(today.take(4)) }.sumOf { it.value as? Int ?: 0 }
  val tint=if(bg!=null)remember(bg){Color(bg.getPixel(bg.width/2,bg.height/2))}else MaterialTheme.colorScheme.primaryContainer
  val ink=if(tint.luminance()>.4f)Color.Black else Color.White
  Card(onClick={details=true},modifier=Modifier.fillMaxWidth(),colors=CardDefaults.cardColors(containerColor=tint.copy(alpha=opacity.coerceAtLeast(.78f)),contentColor=ink)){
   Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
    Row(verticalAlignment=Alignment.CenterVertically){Text(if(arabic)"إحصائيات القراءة" else "Reading stats",Modifier.weight(1f),style=MaterialTheme.typography.titleSmall);Text(daily.toString()+"/"+goal+" "+if(arabic)"د" else "min",style=MaterialTheme.typography.labelMedium)}
    LinearProgressIndicator(progress={(daily.toFloat()/goal).coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth().height(4.dp),color=ink,trackColor=ink.copy(alpha=.2f))
    Text((if(arabic)"الشهر: " else "Month: ")+month+"   •   "+(if(arabic)"السنة: " else "Year: ")+year,style=MaterialTheme.typography.labelSmall)
   }
  }
  if(details)AlertDialog(onDismissRequest={details=false},title={Text(if(arabic)"إعدادات القراءة" else "Reading settings")},text={Column{
   Text((if(arabic)"الهدف اليومي بالدقائق: " else "Daily goal in minutes: ")+goal)
   Slider(goal.toFloat(),{stats.edit().putInt("goal",it.toInt()).apply();ReadingWidget.refresh(this@MainActivity)},valueRange=5f..120f,steps=22)
   TextButton(onClick = openSettings) {
    Text(aqlamString(R.string.reader_settings_open, arabic))
   }
   Text(if(arabic)"آخر سبعة أيام" else "Last seven days")
   Row(Modifier.fillMaxWidth().height(96.dp),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.Bottom){val week=(6 downTo 0).map{d->java.time.LocalDate.parse(today).minusDays(d.toLong())}.map{d->d to (values[d.toString()] as? Int ?: 0)};val max=week.maxOf{it.second}.coerceAtLeast(1);week.forEach{(d,n)->Column(horizontalAlignment=Alignment.CenterHorizontally){Text(n.toString(),fontSize=10.sp);Box(Modifier.width(18.dp).height((52f*n/max).coerceAtLeast(2f).dp).background(MaterialTheme.colorScheme.primary,RoundedCornerShape(4.dp)));Text(d.dayOfMonth.toString(),fontSize=10.sp)}}}
  }},confirmButton={TextButton(onClick={details=false}){Text(if(arabic)"تم" else "Done")}})
 }
 internal fun displayTitle(book: BookEntry): String = bookLabels.displayTitle(book.path, book.name)

 internal fun bookAuthor(book: BookEntry): String = bookLabels.author(book.path)
 internal fun readingStatus(book:BookEntry,recent:List<String>):Int{val p=repositories.reading;val total=p.getInt("total:"+book.path,0);return if(total>0&&p.getInt(book.path,0)>=total-1)3 else if(book.path in recent)2 else 1}
 internal fun coverFile(book:BookEntry)=File(File(filesDir,"covers"),java.security.MessageDigest.getInstance("SHA-256").digest(book.path.toByteArray()).joinToString(""){b->"%02x".format(b)}+".jpg")
 @Composable internal fun BookMetadataDialog(book:BookEntry,arabic:Boolean,close:()->Unit){
  val p=repositories.settings;val scope=rememberCoroutineScope()
  var title by remember{mutableStateOf(displayTitle(book))};var author by remember{mutableStateOf(bookAuthor(book))};var status by remember{mutableStateOf("")}
  val picker=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()){uri->if(uri!=null)scope.launch{val ok=withContext(Dispatchers.IO){try{val opts=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true};contentResolver.openInputStream(uri)?.use{android.graphics.BitmapFactory.decodeStream(it,null,opts)};var sample=1;while(maxOf(opts.outWidth,opts.outHeight)/sample>1000)sample*=2;val bmp=contentResolver.openInputStream(uri)?.use{android.graphics.BitmapFactory.decodeStream(it,null,android.graphics.BitmapFactory.Options().apply{inSampleSize=sample})} ?: return@withContext false;coverFile(book).also{it.parentFile?.mkdirs()}.outputStream().use{bmp.compress(Bitmap.CompressFormat.JPEG,88,it)}}catch(e:Exception){false}};if(ok)metadataRevision++;status=if(ok){if(arabic)"تم تغيير الغلاف" else "Cover changed"}else "Error"}}
  AlertDialog(onDismissRequest=close,title={Text(if(arabic)"بيانات الكتاب" else "Book details")},text={Column{OutlinedTextField(title,{title=it},label={Text(if(arabic)"العنوان" else "Title")});OutlinedTextField(author,{author=it},label={Text(if(arabic)"المؤلف" else "Author")});TextButton(onClick={picker.launch("image/*")}){Text(if(arabic)"اختيار غلاف" else "Choose cover")};TextButton(onClick={coverFile(book).delete();metadataRevision++}){Text(if(arabic)"الغلاف الأصلي" else "Original cover")};Text(status)}},confirmButton={TextButton(onClick={p.edit().putString("title:"+book.path,title.trim()).putString("author:"+book.path,author.trim()).apply();metadataRevision++;close()}){Text(if(arabic)"حفظ" else "Save")}})
 }
 internal fun formatOf(book:BookEntry)=BookFormats.normalize(File(book.path).extension)
 internal fun backgroundSlot(page:Int)=when(page){3->4;4->3;else->page}
 @Composable internal fun TabGlyph(index:Int,label:String,modifier:Modifier=Modifier){
  Icon(painter=androidx.compose.ui.res.painterResource(listOf(R.drawable.tab_house,R.drawable.tab_book,R.drawable.tab_library,R.drawable.tab_compass,R.drawable.tab_settings)[index]),contentDescription=label,modifier=modifier.size(26.dp))
 }
 private fun highlightText(text:String,phrase:String,color:Color):androidx.compose.ui.text.AnnotatedString=androidx.compose.ui.text.buildAnnotatedString{
  append(text)
  if(phrase.isNotBlank())Regex(Regex.escape(phrase),RegexOption.IGNORE_CASE).findAll(text).forEach{addStyle(androidx.compose.ui.text.SpanStyle(background=color.copy(alpha=.45f)),it.range.first,it.range.last+1)}
 }
 internal fun family(i:Int)=when(i){1->androidx.compose.ui.text.font.FontFamily.Serif;2->androidx.compose.ui.text.font.FontFamily.SansSerif;3->androidx.compose.ui.text.font.FontFamily.Monospace;4->androidx.compose.ui.text.font.FontFamily(androidx.compose.ui.text.font.Font(R.font.el_messiri,FontWeight.Normal));5->customFamily ?: androidx.compose.ui.text.font.FontFamily.Default;else->androidx.compose.ui.text.font.FontFamily.Default}
 internal suspend fun findDuplicates(books:List<BookEntry>):Set<String>{
  val result=mutableSetOf<String>()
  for(group in books.groupBy{it.size}.values.filter{it.size>1}){
   val hashes=mutableMapOf<String,MutableList<String>>()
   for(book in group){
    coroutineContext.ensureActive()
    val hash=try{val digest=java.security.MessageDigest.getInstance("SHA-256");File(book.path).inputStream().use{input->val buffer=ByteArray(65536);while(true){coroutineContext.ensureActive();val n=input.read(buffer);if(n<0)break;digest.update(buffer,0,n)}};digest.digest().joinToString(""){"%02x".format(it)}}catch(e:java.io.IOException){null}catch(e:SecurityException){null}
    if(hash!=null)hashes.getOrPut(hash){mutableListOf()}.add(book.path)
   }
   hashes.values.filter{it.size>1}.forEach{result.addAll(it)}
  }
  return result
 }
 internal fun hasFileAccess(): Boolean = if(Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)==PackageManager.PERMISSION_GRANTED
 internal fun scanRoots(library: File, allowed: Boolean): List<File> {
  val roots = mutableListOf(library)
  if (allowed) {
   roots += Environment.getExternalStorageDirectory()
   if (Build.VERSION.SDK_INT >= 30) {
    getSystemService(StorageManager::class.java).storageVolumes.mapNotNullTo(roots) { it.directory }
   } else {
    getExternalFilesDirs(null).filterNotNull().mapNotNullTo(roots) { directory ->
     directory.path.substringBefore("/Android/data/").takeIf { it != directory.path }?.let(::File)
    }
   }
  }
  return roots
 }
}

