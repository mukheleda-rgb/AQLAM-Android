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
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
 private var customFamily by mutableStateOf<androidx.compose.ui.text.font.FontFamily?>(null)
 private fun loadCustomFont():androidx.compose.ui.text.font.FontFamily?=try{
  val f=File(filesDir,"custom-font.otf")
  if(f.isFile)androidx.compose.ui.text.font.FontFamily(android.graphics.Typeface.createFromFile(f))else null
 }catch(e:Exception){null}
 private fun importCustomFont(uri:Uri):androidx.compose.ui.text.font.FontFamily?{
  val temp=File(filesDir,"custom-font.part")
  return try{
   val input=contentResolver.openInputStream(uri) ?: return null
   input.use{src->temp.outputStream().use{dst->val buffer=ByteArray(8192);var total=0;while(true){val n=src.read(buffer);if(n<0)break;total+=n;require(total<=10000000);dst.write(buffer,0,n)}}}
   val typeface=android.graphics.Typeface.createFromFile(temp)
   val folder=File(filesDir,"fonts").apply{mkdirs()};val stored=File(folder,UUID.randomUUID().toString()+".otf");temp.copyTo(stored);require(temp.renameTo(File(filesDir,"custom-font.otf")))
   val name=try{contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{c->if(c.moveToFirst())c.getString(0)else null}}catch(e:Exception){null}
   val label=name?.substringBeforeLast('.')?.take(100)?.takeIf{it.isNotBlank()}?:"Imported font"
   getSharedPreferences("mira",MODE_PRIVATE).edit().putString("fontLabel:"+stored.name,label).putString("activeFontFile",stored.name).putString("activeFontLabel",label).apply()
   androidx.compose.ui.text.font.FontFamily(typeface)
  }catch(e:Exception){null}finally{temp.delete()}
 }
 private val libraryIndex by lazy{LibraryIndex.open(this)}
 private val localErrors by lazy { AqlamErrorLog(applicationContext) }
 private data class ReaderRequest(val serial: Long, val path: String)
 private var readerRequestSerial = 0L
 private val readerRequests = MutableStateFlow<ReaderRequest?>(null)

 private fun acceptReaderIntent(intent: Intent?) {
  val path = ReaderLaunchPolicy.requestedPath(intent) ?: return
  readerRequests.value = ReaderRequest(++readerRequestSerial, path)
 }

 override fun onNewIntent(intent: Intent) {
  super.onNewIntent(intent)
  setIntent(intent)
  acceptReaderIntent(intent)
 }
 private var metadataRevision by mutableIntStateOf(0)
 private var bookLabels by mutableStateOf(BookLabels())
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
 private var cardCorners by mutableFloatStateOf(14f)
 private data class CachedPage(val bitmap:Bitmap,val count:Int)
 private val readerPages=object:android.util.LruCache<String,CachedPage>(24*1024*1024){override fun sizeOf(key:String,value:CachedPage)=value.bitmap.allocationByteCount}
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
  val prefs = getSharedPreferences("mira", MODE_PRIVATE)
  metadataPrefs = prefs
  bookLabels = BookLabels.fromPreferences(prefs.all)
  prefs.registerOnSharedPreferenceChangeListener(metadataListener)
  cardCorners=prefs.getFloat("cardCorners",14f).coerceIn(0f,30f)
  val library = File(filesDir, "books").apply { mkdirs() }
  val downloads = BookDownloads(this, library)
  val reading = getSharedPreferences("reading", MODE_PRIVATE)
  val bookIdentity = BookIdentityRegistry(this)
  val trash = BookTrash(this, library)
  val safLibrary = SafLibrary(this, library)
  BookTrashCleanupWorker.enqueue(this)
  setContent {
   var arabic by remember { mutableStateOf(prefs.getBoolean("arabic", true)) }
   var dark by remember { mutableStateOf(prefs.getBoolean("dark", true)) }
   var opacity by remember { mutableFloatStateOf(prefs.getFloat("opacity", .8f)) }
   var theme by remember { mutableIntStateOf(prefs.getInt("theme", 0).coerceIn(0,9)) }
   val colors = aqlamThemeSeeds
   val names = aqlamThemeNames
   val labels = aqlamResources(arabic)
   val tabIds = listOf(R.string.tab_home, R.string.tab_library, R.string.tab_shelves,
    R.string.tab_discover, R.string.tab_settings)
   val tabs = tabIds.map { labels.getString(it) }
   var settingsQuery by rememberSaveable { mutableStateOf("") }
   var readingPreferencesOpen by rememberSaveable { mutableStateOf(false) }
   val pager = rememberPagerState { 5 }
   val scope = rememberCoroutineScope()
   var books by remember { mutableStateOf(emptyList<BookEntry>()) }
   var busy by remember { mutableStateOf(false) }
   // Preserve an existing granted legacy setup, but prefer selected folders on a fresh install.
   var legacyStorage by remember {
    mutableStateOf((prefs.all["legacyStorageEnabled"] as? Boolean) ?: hasFileAccess())
   }
   var allowed by remember { mutableStateOf(legacyStorage && hasFileAccess()) }
   var libraryReady by remember { mutableStateOf(false) }
   var safFolders by remember { mutableStateOf(emptyList<SafFolder>()) }
   var safResult by remember { mutableStateOf<SafSyncResult?>(null) }
   var operationMessage by remember { mutableStateOf("") }
   var sort by remember { mutableIntStateOf(prefs.getInt("sort",0).coerceIn(0,2)) }
   var descending by remember { mutableStateOf(prefs.getBoolean("descending",false)) }
   var shelves by remember { mutableStateOf(loadShelves(prefs.getString("shelves", "[]") ?: "[]")) }
   var favorites by remember { mutableStateOf(prefs.getStringSet("favorites", emptySet()).orEmpty().toSet()) }
   var recent by remember { mutableStateOf(loadPaths(prefs.getString("recent", "[]") ?: "[]")) }
   var favoriteShelf by remember { mutableStateOf(prefs.getString("favoriteShelf", "") ?: "") }
   var selection by remember { mutableStateOf(emptySet<String>()) }
   var shelfRevision by remember { mutableIntStateOf(0) }
   fun reloadLibraryMetadata() {
    shelves = loadShelves(prefs.getString("shelves", "[]") ?: "[]")
    favorites = prefs.getStringSet("favorites", emptySet()).orEmpty().toSet()
    recent = loadPaths(prefs.getString("recent", "[]") ?: "[]")
    favoriteShelf = prefs.getString("favoriteShelf", "") ?: ""
    bookLabels = BookLabels.fromPreferences(prefs.all)
    shelfRevision++
    metadataRevision++
   }
   fun saveShelves(value: List<Shelf>) {
    shelves = value
    val encoded = JSONArray(value.map { shelf ->
     JSONObject().put("id", shelf.id).put("name", shelf.name).put("paths", JSONArray(shelf.paths))
    })
    prefs.edit().putString("shelves", encoded.toString()).apply()
   }
   val scanner = remember {
    IncrementalLibraryScanner { reason, error -> android.util.Log.w("AQLAM", reason, error) }
   }
   var scanJob by remember { mutableStateOf<Job?>(null) }
   var scanGeneration by remember { mutableIntStateOf(0) }
   var lastScanStarted by remember { mutableStateOf<Long?>(null) }
   var foreground by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
   fun scan(force: Boolean = false) {
    val access = legacyStorage && hasFileAccess()
    val permissionChanged = allowed != access
    val requested = force || permissionChanged
    val now = SystemClock.elapsedRealtime()
    if (!requested && scanJob?.isActive == true) return
    if (!shouldStartLibraryScan(lastScanStarted, now, requested)) return
    lastScanStarted = now
    val generation = ++scanGeneration
    scanJob?.cancel()
    allowed = access
    scanJob = scope.launch {
     busy = true
     try {
      val found = withContext(Dispatchers.IO) {
       val linked = try {
        safLibrary.sync(force = requested)
       } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
       } catch (e: Exception) {
        localErrors.record(AqlamErrorEvent.IMPORT, e)
        null
       }
       val entries = scanner.scan(scanRoots(library, access), requested) { extension ->
        BookFormats.normalize(extension) in BookFormats.all
       }.map { BookEntry(it.path, it.name, it.size, it.modified) }
       val links = try {
        val privatePrefix = library.canonicalPath + File.separator
        val olderSharedPaths = if (access) emptySet() else {
         bookIdentity.exportIdentityMap().keys.filterNot { it.startsWith(privatePrefix) }.toSet()
        }
        val protected = trash.list().map(BookTrashEntry::originalPath).toSet() + olderSharedPaths
        bookIdentity.reconcile(
         entries.map { BookIdentityCandidate(it.path, it.size, it.modified) },
         mayRelink = true,
         priorityPaths = LibraryMetadata.referencedPaths(prefs, reading),
         protectedPaths = protected
        ).also { paths ->
         if (paths.isNotEmpty()) {
          LibraryMetadata.relink(prefs, reading, filesDir, paths)
          bookIdentity.acknowledgeRelinks(paths)
         }
        }
       } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
       } catch (e: Exception) {
        android.util.Log.w("AQLAM", "Could not reconcile moved library books", e)
        emptyMap()
       }
       try {
        val pending = libraryIndex.refresh(
         entries.map { IndexedBook(it.path, it.name, it.size, it.modified) },
         pruneMissing = access,
         scannedLibraryRoot = library.canonicalPath
        )
        if (pending) LibraryIndex.enqueue(applicationContext)
       } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
       } catch (e: Exception) {
        android.util.Log.w("AQLAM", "Could not refresh the local search index", e)
        localErrors.record(AqlamErrorEvent.LIBRARY_INDEX, e)
       }
       Triple(entries, links, linked)
      }
      if (generation == scanGeneration) {
       books = found.first
       libraryReady = true
       safResult = found.third
       if (found.second.isNotEmpty()) {
        selection = selection.map { found.second[it] ?: it }.toSet()
        reloadLibraryMetadata()
        ReadingWidget.refresh(this@MainActivity)
       }
      }
     } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
     } catch (e: Exception) {
      android.util.Log.w("AQLAM", "Library scan did not finish", e)
      scope.launch(Dispatchers.IO) { localErrors.record(AqlamErrorEvent.SCAN, e) }
     } finally {
      if (generation == scanGeneration) busy = false
     }
    }
   }
   val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { scan() }
   val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { scan() }
   fun requestAccess() {
    if (!legacyStorage) return
    if (Build.VERSION.SDK_INT >= 30) {
     try {
      settings.launch(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
     } catch (e: Exception) {
      android.util.Log.w("AQLAM", "Using the general storage permission settings", e)
      settings.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
     }
    } else permission.launch(android.Manifest.permission.READ_EXTERNAL_STORAGE)
   }
   suspend fun refreshLinkedFolders() {
    safFolders = withContext(Dispatchers.IO) { safLibrary.folders() }
   }
   val chooseBookFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
    if (uri != null) scope.launch {
     try {
      withContext(Dispatchers.IO) { safLibrary.addTree(uri) }
      refreshLinkedFolders()
      scan(force = true)
     } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
     } catch (e: Exception) {
      scope.launch(Dispatchers.IO) { localErrors.record(AqlamErrorEvent.IMPORT, e) }
      operationMessage = labels.getString(R.string.local_ui_could_not_link_the_selected_folder)
     }
    }
   }
   fun unlinkFolder(folder: SafFolder) {
    scope.launch {
     try {
      scanJob?.cancel()
      withContext(Dispatchers.IO) { safLibrary.unlink(folder.uri) }
      refreshLinkedFolders()
      scan(force = true)
     } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
     } catch (e: Exception) {
      scope.launch(Dispatchers.IO) { localErrors.record(AqlamErrorEvent.IMPORT, e) }
      operationMessage = labels.getString(R.string.local_ui_could_not_unlink_the_folder)
     }
    }
   }
   val exportErrorLog = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
    if (uri != null) scope.launch {
     try {
      withContext(Dispatchers.IO) {
       val output = contentResolver.openOutputStream(uri) ?: error("Log output is unavailable")
       output.use(localErrors::export)
      }
      operationMessage = labels.getString(R.string.local_ui_error_log_exported)
     } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
     } catch (e: Exception) {
      scope.launch(Dispatchers.IO) { localErrors.record(AqlamErrorEvent.SETTINGS, e) }
      operationMessage = labels.getString(R.string.local_ui_could_not_export_the_error_log)
     }
    }
   }
   LaunchedEffect(library) {
    val snapshot = try {
     withContext(Dispatchers.IO) {
      val privateRoot = library.canonicalPath + File.separator
      val access = hasFileAccess()
      libraryIndex.snapshot().filter { access || it.path.startsWith(privateRoot) }
       .map { BookEntry(it.path, it.title, it.size, it.modified) }
     }
    } catch (e: kotlinx.coroutines.CancellationException) {
     throw e
    } catch (e: Exception) {
     android.util.Log.w("AQLAM", "Could not restore the cached library list", e)
     emptyList()
    }
    if (books.isEmpty() && lastScanStarted == null) books = snapshot
    try {
     refreshLinkedFolders()
    } catch (e: kotlinx.coroutines.CancellationException) {
     throw e
    } catch (e: Exception) {
     scope.launch(Dispatchers.IO) { localErrors.record(AqlamErrorEvent.IMPORT, e) }
    }
    scan()
   }
   LaunchedEffect(lifecycle) {
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
     while (true) {
      if (lastScanStarted != null) scan()
      kotlinx.coroutines.delay(3_600_000L)
     }
    }
   }
   DisposableEffect(lifecycle) {
    val observer = LifecycleEventObserver { _, _ ->
     foreground = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
    }
    lifecycle.addObserver(observer)
    onDispose {
     lifecycle.removeObserver(observer)
     scanJob?.cancel()
    }
   }
   val zipImport=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()){uri->if(uri!=null)scope.launch{val n=withContext(Dispatchers.IO){try{contentResolver.openInputStream(uri)?.use{ReaderExtras.importZip(it,library)}?:0}catch(e:Exception){0}};android.widget.Toast.makeText(this@MainActivity,(labels.getString(R.string.local_ui_imported))+n,android.widget.Toast.LENGTH_SHORT).show();scan(force = true)}}
   var grid by remember { mutableStateOf(prefs.getBoolean("grid",true)) }
   var selected by remember { mutableStateOf<BookEntry?>(null) }
   var reader by remember { mutableStateOf<BookEntry?>(null) }
   var readerPath by rememberSaveable { mutableStateOf<String?>(null) }
   var readerOrigin by rememberSaveable { mutableIntStateOf(0) }
   var returning by remember { mutableStateOf(false) }
   fun openReader(book: BookEntry) {
    if (returning) return
    if (reader == null) readerOrigin = pager.currentPage
    reader = book
    readerPath = book.path
   }
   fun closeReader() {
    if (reader == null || returning) return
    val origin = readerOrigin.coerceIn(0, 4)
    readerPath = null
    reader = null
    if (pager.currentPage != origin || pager.isScrollInProgress) {
     returning = true
     scope.launch {
      try {
       pager.scrollToPage(origin)
      } finally {
       returning = false
      }
     }
    }
   }
   var metadataBook by remember { mutableStateOf<BookEntry?>(null) }
   var readingFilter by remember{mutableIntStateOf(0)}
   var autoMode by remember{mutableIntStateOf(prefs.getInt("autoMode",0).coerceIn(0,3))}
   val launchRequest by readerRequests.collectAsState()
   LaunchedEffect(books, launchRequest, readerPath, returning, libraryReady) {
    if (returning) return@LaunchedEffect
    val request = launchRequest
    if (request == null && reader != null) return@LaunchedEffect
    val requested = request?.path ?: readerPath ?: return@LaunchedEffect
    val candidate = books.firstOrNull { it.path == requested }
    val exact = ReaderLaunchPolicy.match(requested, listOfNotNull(candidate?.path))
    if (exact != null && candidate != null) {
     val readable = withContext(Dispatchers.IO) { File(exact).isFile }
     if (readable) {
      if (request != null) {
       if (readerRequests.compareAndSet(request, null)) openReader(candidate)
      } else if (reader == null && readerPath == exact) {
       reader = candidate
      }
      return@LaunchedEffect
     }
    }
    if (libraryReady) {
     if (request != null) readerRequests.compareAndSet(request, null)
     else if (reader == null && readerPath == requested) readerPath = null
    }
   }
   LaunchedEffect(downloads, lifecycle) {
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
     downloads.collectionSignals().collect {
      try {
       if (withContext(Dispatchers.IO) { downloads.collect() }) scan(force = true)
      } catch (e: kotlinx.coroutines.CancellationException) {
       throw e
      } catch (e: Exception) {
       android.util.Log.w("AQLAM", "Could not collect a completed book download", e)
       scope.launch(Dispatchers.IO) { localErrors.record(AqlamErrorEvent.DOWNLOAD, e) }
      }
     }
    }
   }
   LaunchedEffect(reader?.path) { reader?.let { book -> recent=(listOf(book.path)+recent.filterNot { it==book.path }).take(100);prefs.edit().putString("recent",JSONArray(recent).toString()).apply();ReadingWidget.refresh(this@MainActivity) } }
   var pickerShelf by remember { mutableStateOf<Shelf?>(null) }
   var bulkShelf by remember { mutableStateOf(false) }
   var moveShelf by remember { mutableStateOf(false) }
   var deleteBooks by remember { mutableStateOf(false) }
   var confirmPermanent by remember { mutableStateOf(false) }
   var showTrash by remember { mutableStateOf(false) }
   var fileActionBusy by remember { mutableStateOf(false) }
   var trashEntries by remember { mutableStateOf(emptyList<BookTrashEntry>()) }
   var trashDelete by remember { mutableStateOf<BookTrashEntry?>(null) }
   suspend fun loadTrash() {
    val cutoff = System.currentTimeMillis() - BOOK_TRASH_RETENTION_MS
    trashEntries = withContext(Dispatchers.IO) { trash.list().filter { it.trashedAt > cutoff } }
   }
   fun reportFileError(
    message: String,
    error: Exception,
    event: AqlamErrorEvent = AqlamErrorEvent.IMPORT,
   ) {
    android.util.Log.w("AQLAM", message, error)
    scope.launch(Dispatchers.IO) { localErrors.record(event, error) }
    operationMessage = labels.getString(R.string.local_ui_could_not_complete_the_operation)
   }
   fun removeBooks(targets: List<BookEntry>, moveToTrash: Boolean) {
    if (fileActionBusy || targets.isEmpty()) return
    fileActionBusy = true
    deleteBooks = false
    confirmPermanent = false
    scanJob?.cancel()
    scope.launch {
     try {
      val removed = withContext(Dispatchers.IO) {
       val changed = linkedSetOf<String>()
       for (book in targets) {
        try {
         val file = File(book.path)
         if (!file.isFile || file.canonicalPath != book.path ||
          file.length() != book.size || file.lastModified() != book.modified) continue
         val success = if (moveToTrash) trash.put(file) != null else file.delete()
         if (success) changed.add(book.path)
        } catch (e: kotlinx.coroutines.CancellationException) {
         throw e
        } catch (e: Exception) {
         android.util.Log.w("AQLAM", "Book could not be removed", e)
        }
       }
       if (!moveToTrash && changed.isNotEmpty()) {
        val reserved = trash.list().map(BookTrashEntry::originalPath).toSet()
        val purged = changed - reserved
        LibraryMetadata.removeBooks(prefs, reading, filesDir, purged)
        bookIdentity.forget(purged)
       }
       libraryIndex.removePaths(changed)
       changed
      }
      books = books.filterNot { it.path in removed }
      selection = selection - removed
      reloadLibraryMetadata()
      ReadingWidget.refresh(this@MainActivity)
      val failed = targets.size - removed.size
      operationMessage = if (moveToTrash) {
       if (arabic) "نُقل للسلة: ${removed.size} • تعذّر: $failed"
       else "Moved to trash: ${removed.size} • Failed: $failed"
      } else {
       if (arabic) "حُذف نهائياً: ${removed.size} • تعذّر: $failed"
       else "Permanently deleted: ${removed.size} • Failed: $failed"
      }
     } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
     } catch (e: Exception) {
      reportFileError("Book deletion did not finish", e)
     } finally {
      fileActionBusy = false
      scan(force = true)
     }
    }
   }
   fun restoreTrashedBook(item: BookTrashEntry) {
    if (fileActionBusy) return
    if (item.trashedAt <= System.currentTimeMillis() - BOOK_TRASH_RETENTION_MS) {
     trashEntries = trashEntries.filterNot { it.id == item.id }
     operationMessage = labels.getString(R.string.local_ui_this_book_s_restore_period_expired)
     return
    }
    fileActionBusy = true
    scanJob?.cancel()
    scope.launch {
     try {
      val restored = withContext(Dispatchers.IO) {
       trash.restore(item.id)?.also { record ->
        val old = record.entry.originalPath
        val new = record.restoredFile.canonicalPath
        if (old != new && !File(old).exists()) {
         LibraryMetadata.relink(prefs, reading, filesDir, mapOf(old to new))
        }
       }
      }
      loadTrash()
      reloadLibraryMetadata()
      operationMessage = if (restored == null) {
       labels.getString(R.string.local_ui_could_not_restore_the_book)
      } else labels.getString(R.string.local_ui_book_restored_to_the_library)
     } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
     } catch (e: Exception) {
      reportFileError("Trash restore did not finish", e)
     } finally {
      fileActionBusy = false
      scan(force = true)
     }
    }
   }
   fun deleteTrashedBook(item: BookTrashEntry) {
    if (fileActionBusy) return
    fileActionBusy = true
    trashDelete = null
    scope.launch {
     try {
      val removed = withContext(Dispatchers.IO) {
       trash.remove(item.id)?.also { removedEntry ->
        val old = removedEntry.originalPath
        if (!File(old).exists() && trash.list().none { it.originalPath == old }) {
         val paths = setOf(old)
         LibraryMetadata.removeBooks(prefs, reading, filesDir, paths)
         bookIdentity.forget(paths)
         libraryIndex.removePaths(paths)
        }
       }
      }
      loadTrash()
      reloadLibraryMetadata()
      operationMessage = if (removed == null) {
       labels.getString(R.string.local_ui_could_not_permanently_delete_the_book)
      } else labels.getString(R.string.local_ui_book_permanently_deleted)
     } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
     } catch (e: Exception) {
      reportFileError("Trash deletion did not finish", e)
     } finally {
      fileActionBusy = false
     }
    }
   }
   LaunchedEffect(showTrash) {
    if (!showTrash) return@LaunchedEffect
    try {
     loadTrash()
    } catch (e: kotlinx.coroutines.CancellationException) {
     throw e
    } catch (e: Exception) {
     reportFileError("Trash list unavailable", e)
    }
   }
   var autoShelves by remember { mutableStateOf(prefs.getBoolean("autoShelves",false)) }
   val contentCategories by produceState<Map<String, String>>(emptyMap(), arabic, autoShelves, autoMode) {
    value = emptyMap()
    if (autoShelves && autoMode == 0) {
     libraryIndex.observeCategories(arabic).collect { value = it }
    }
   }
   var archiveBusy by remember { mutableStateOf(false) }
   var archiveUri by remember { mutableStateOf<Uri?>(null) }
   val archiveSave = rememberLauncherForActivityResult(
    ActivityResultContracts.CreateDocument("application/zip")
   ) { uri ->
    if (uri != null && !archiveBusy) scope.launch {
     archiveBusy = true
     try {
      val candidates = books.map { BookIdentityCandidate(it.path, it.size, it.modified) }
      withContext(Dispatchers.IO) {
       bookIdentity.identifyForBackup(candidates)
       val output = contentResolver.openOutputStream(uri) ?: error("Backup output is unavailable")
       output.use { FullBackup.write(this@MainActivity, it) }
      }
      operationMessage = labels.getString(R.string.local_ui_backup_saved)
     } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
     } catch (e: Exception) {
      reportFileError("Could not export the library backup", e, AqlamErrorEvent.BACKUP_EXPORT)
     } finally {
      archiveBusy = false
     }
    }
   }
   val archiveOpen = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    archiveUri = uri
   }
   archiveUri?.let { uri ->
    AlertDialog(
     onDismissRequest = { archiveUri = null },
     title = { Text(labels.getString(R.string.local_ui_restore_aqlam_backup)) },
     text = {
      Text(labels.getString(R.string.local_ui_the_included_library_data_and_customizat))
     },
     confirmButton = {
      TextButton(onClick = {
       archiveUri = null
       archiveBusy = true
       scanJob?.cancel()
       scope.launch {
        try {
         withContext(Dispatchers.IO) {
          val input = contentResolver.openInputStream(uri) ?: error("Backup input is unavailable")
          input.use { FullBackup.restore(this@MainActivity, it) }
         }
         try {
          ReadingWidget.refresh(this@MainActivity)
          ReadingReminder.schedule(this@MainActivity)
         } catch (e: Exception) {
          android.util.Log.w("AQLAM", "Could not refresh widgets after restore", e)
         }
         recreate()
        } catch (e: kotlinx.coroutines.CancellationException) {
         throw e
        } catch (e: Exception) {
         reportFileError("Could not restore the library backup", e, AqlamErrorEvent.BACKUP_RESTORE)
        } finally {
         archiveBusy = false
        }
       }
      }) { Text(labels.getString(R.string.local_ui_restore)) }
     },
     dismissButton = {
      TextButton(onClick = { archiveUri = null }) { Text(labels.getString(R.string.local_ui_cancel)) }
     }
    )
   }
   var addToShelf by remember { mutableStateOf<BookEntry?>(null) }
   var editShelf by remember { mutableStateOf<Shelf?>(null) }
   var shelfName by remember { mutableStateOf("") }
   var info by remember { mutableStateOf<BookEntry?>(null) }
   var removeShelf by remember { mutableStateOf<Shelf?>(null) }
   var homeOrder by remember{mutableStateOf(loadPaths(prefs.getString("homeOrder","[]")?:"[]").let{it+listOf("stats","current","recent","favorites","shelf").filterNot{n->n in it}})}
   var hiddenHome by remember{mutableStateOf(prefs.getStringSet("hiddenHome",emptySet())?.toSet()?:emptySet())}
   var homeSettings by remember{mutableStateOf(false)}
   var titleStyle by remember{mutableIntStateOf(prefs.getInt("titleStyle",0).coerceIn(0,6))}
   var fontChoice by remember{mutableIntStateOf(prefs.getInt("fontChoice",4).coerceIn(0,5))}
   var fontImportStatus by remember{mutableStateOf("")}
   var activeFontLabel by remember{mutableStateOf(prefs.getString("activeFontLabel","")?:"")}
   var activeFontFile by remember{mutableStateOf(prefs.getString("activeFontFile","")?:"")}
   var licenseDialog by remember{mutableStateOf(false)}
   var fontFiles by remember{mutableStateOf(File(filesDir,"fonts").listFiles()?.sortedBy{it.lastModified()}?.toList()?:emptyList())}
   val fontPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
    if(uri!=null)scope.launch{
     val loaded=withContext(Dispatchers.IO){importCustomFont(uri)}
     if(loaded!=null){customFamily=loaded;activeFontLabel=prefs.getString("activeFontLabel","")?:"";activeFontFile=prefs.getString("activeFontFile","")?:"";fontFiles=File(filesDir,"fonts").listFiles()?.sortedBy{it.lastModified()}?.toList()?:emptyList();fontChoice=5;prefs.edit().putInt("fontChoice",5).apply();fontImportStatus=labels.getString(R.string.local_ui_font_imported_and_applied)}
     else fontImportStatus=labels.getString(R.string.local_ui_unable_to_load_font)
    }
   }
   var tabEffect by remember{mutableIntStateOf(prefs.getInt("tabEffect",0).coerceIn(0,3))}
   var cropY by remember{mutableFloatStateOf(prefs.getFloat("cropY",.5f))}
   var cropHeight by remember{mutableFloatStateOf(prefs.getFloat("cropHeight",1f))}
   var effects by remember { mutableStateOf(prefs.getBoolean("effects",true)) }
   var unified by remember { mutableStateOf(prefs.getBoolean("unified",false)) }
   var coverSize by remember { mutableFloatStateOf(prefs.getFloat("coverSize",120f)) }
   var panoramic by remember { mutableStateOf(prefs.getBoolean("panoramic",false)) }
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
   var reduceMotion by remember { mutableStateOf(prefs.getBoolean("reduceMotion", false)) }
   DisposableEffect(prefs) {
    val listener = SharedPreferences.OnSharedPreferenceChangeListener { settings, key ->
     if (key == null || key == "reduceMotion") {
      reduceMotion = settings.getBoolean("reduceMotion", false)
     }
    }
    prefs.registerOnSharedPreferenceChangeListener(listener)
    onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
   }
   val motionAllowed = rememberAqlamMotionAllowed(
    visible = reader == null,
    paused = !foreground,
    reduceMotion = reduceMotion
   )
   val titleMotion = effects && motionAllowed
   val phase = if (titleMotion) {
    val pulse = rememberInfiniteTransition(label = "title")
    pulse.animateFloat(
     0f, 1f, infiniteRepeatable(tween(2200), RepeatMode.Reverse), label = "phase"
    )
   } else remember { mutableFloatStateOf(0.5f) }
   var formats by remember {
    mutableStateOf(BookFormats.selection(prefs.getStringSet("formats", null)))
   }
   LaunchedEffect(Unit) {
    if (!prefs.getBoolean("bookFormatDefaults31", false)) {
     prefs.edit().putStringSet("formats", formats).putBoolean("bookFormatDefaults31", true).apply()
    }
   }
   var moreFormats by remember{mutableStateOf(false)}
   var libraryQuery by remember { mutableStateOf("") }
   var searchedQuery by remember { mutableStateOf("") }
   var contentMatches by remember { mutableStateOf<Set<String>?>(null) }
   var contentBusy by remember { mutableStateOf(false) }
   val pendingIndexCount by produceState(0, allowed, library) {
    libraryIndex.observePending(if (allowed) null else library.absolutePath).collect { value = it }
   }
   var duplicatesOnly by remember { mutableStateOf(false) }
   var duplicatePaths by remember { mutableStateOf(emptySet<String>()) }
   var checkingDuplicates by remember { mutableStateOf(false) }
   val visibleBooks=remember(books,formats){books.filter{formatOf(it) in formats}}
   LaunchedEffect(libraryQuery) {
    contentMatches = null
    searchedQuery = ""
    contentBusy = false
    val query = libraryQuery.trim()
    if (query.isNotEmpty()) {
     kotlinx.coroutines.delay(250)
     contentBusy = true
     try {
      libraryIndex.observeSearch(query).collect { matches ->
       contentMatches = matches
       searchedQuery = query
       contentBusy = false
      }
     } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
     } catch (e: Exception) {
      android.util.Log.w("AQLAM", "Could not search the local library index", e)
     } finally {
      contentBusy = false
     }
    }
   }
   val orderedVisible = remember(visibleBooks, sort, descending) {
    val ordered = when (sort) {
     1 -> visibleBooks.sortedWith(compareBy<BookEntry> { it.modified }.thenBy { it.name.lowercase() })
     2 -> visibleBooks.sortedWith(compareBy<BookEntry> { it.size }.thenBy { it.name.lowercase() })
     else -> visibleBooks.sortedBy { it.name.lowercase() }
    }
    if (descending) ordered.asReversed() else ordered
   }
   val labelsForSearch = bookLabels
   val metadataTerms by produceState<Map<String, String>>(emptyMap(), visibleBooks, labelsForSearch) {
    value = withContext(Dispatchers.Default) {
     visibleBooks.associate { book ->
      coroutineContext.ensureActive()
      val title = labelsForSearch.displayTitle(book.path, book.name)
      val fields = listOf(book.name, title, labelsForSearch.author(book.path)).distinct()
      book.path to fields.joinToString(" ") { LibrarySearchTerms.normalized(it, 512) }
     }
    }
   }
   val queryText = libraryQuery.trim()
   val normalizedQuery = remember(queryText) { LibrarySearchTerms.normalized(queryText) }
   val sorted = remember(
    orderedVisible, queryText, normalizedQuery, metadataTerms, duplicatesOnly, duplicatePaths,
    contentMatches, searchedQuery, bookLabels, readingFilter, recent
   ) {
    orderedVisible.filter { book ->
     val metadataHit = normalizedQuery.isNotBlank() &&
      metadataTerms[book.path].orEmpty().contains(normalizedQuery)
     val exactHit = book.name.contains(queryText, true) || displayTitle(book).contains(queryText, true) ||
      bookAuthor(book).contains(queryText, true)
     val contentHit = searchedQuery == queryText && contentMatches?.contains(book.path) == true
     (queryText.isBlank() || metadataHit || exactHit || contentHit) &&
      (!duplicatesOnly || book.path in duplicatePaths) &&
      (readingFilter == 0 || readingStatus(book, recent) == readingFilter)
    }
   }
   val colorScheme = remember(dark, theme) { aqlamColorScheme(dark, colors[theme]) }
   val activeFamily = family(fontChoice)
   val typography = remember(activeFamily) { aqlamTypography(activeFamily) }
   MaterialTheme(colorScheme = colorScheme, typography = typography) {
    CompositionLocalProvider(LocalLayoutDirection provides if(arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
    var exitDialog by remember { mutableStateOf(false) }
    BackHandler {
     when(NavigationPolicy.back(reader!=null,pager.currentPage,returning||pager.isScrollInProgress)){
      BackAction.CLOSE_READER->closeReader()
      BackAction.HOME->{selection=emptySet();returning=true;scope.launch{try{pager.scrollToPage(0)}finally{returning=false}}}
      BackAction.CONFIRM_EXIT->{selection=emptySet();exitDialog=true}
      BackAction.IGNORE->Unit
     }
    }
    if(exitDialog) AlertDialog(onDismissRequest={exitDialog=false},title={Text(labels.getString(R.string.local_ui_exit_aqlam))},text={Text(labels.getString(R.string.local_ui_close_the_app_reading_progress_is_saved))},confirmButton={TextButton(onClick={exitDialog=false;finish()}){Text(labels.getString(R.string.local_ui_exit))}},dismissButton={TextButton(onClick={exitDialog=false}){Text(labels.getString(R.string.local_ui_cancel))}})
    val opened = reader
    if (opened != null) {
     key(opened.path) {
      if (formatOf(opened) in BookFormats.pending) {
       Surface(Modifier.fillMaxSize()) {
        Column(
         Modifier.fillMaxSize().padding(24.dp),
         verticalArrangement = Arrangement.Center,
         horizontalAlignment = Alignment.CenterHorizontally
        ) {
         Text(opened.name, style = MaterialTheme.typography.titleLarge)
         Spacer(Modifier.height(12.dp))
         Text(
          labels.getString(R.string.local_ui_djvu_is_listed_in_the_library_and_shelve)
         )
         ExternalBookButton(opened, arabic)
         TextButton(onClick = { closeReader() }) { Text(labels.getString(R.string.local_ui_back)) }
        }
       }
      } else {
       ReaderScreen(opened, arabic) { closeReader() }
      }
     }
    } else Scaffold { padding ->
     BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
      val screenWidth = maxWidth
      val screenHeight = maxHeight
      val wide = maxWidth >= 840.dp
      val short = maxHeight < 480.dp
      Row(Modifier.fillMaxSize()) {
       if(wide) { NavigationRail { tabs.forEachIndexed { i, title -> NavigationRailItem(selected=pager.currentPage==i,onClick={scope.launch { pager.animateScrollToPage(i) }},icon={TabGlyph(i,title)}) } } }
     Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment=Alignment.CenterHorizontally) {
      Box(contentAlignment=Alignment.Center) {
       val ink=MaterialTheme.colorScheme.primary
       Text("AQLAM",fontSize=if(short) 28.sp else if(wide) 56.sp else 42.sp,fontWeight=FontWeight.Bold,color=ink.copy(alpha=.2f),modifier=Modifier.graphicsLayer{translationY=if(titleMotion) 3f+phase.value*3f else 0f})
       Text("AQLAM",fontSize=if(short) 28.sp else if(wide) 56.sp else 42.sp,fontWeight=FontWeight.Bold,color=ink,modifier=Modifier.graphicsLayer{if(titleMotion){when(titleStyle){1->alpha=.55f+.45f*phase.value;2->{scaleX=1f+.08f*phase.value;scaleY=scaleX};3->translationY=4f*kotlin.math.sin(phase.value*6.28f);4->rotationZ=(phase.value-.5f)*5f;6->alpha=.75f+.25f*phase.value}}})
       if(effects && (titleStyle==5||titleStyle==6))Canvas(Modifier.width(180.dp).height(48.dp)){if(titleStyle==5){for(i in 0..17){val x=size.width*(i+.5f)/18;val y=size.height*(.18f+.64f*((i*7%17)/17f));val a=(.15f+.5f*(1f-abs((i%6)/6f-phase.value))).coerceIn(.1f,.7f);drawCircle(ink.copy(alpha=a),1.5f+phase.value*1.5f,Offset(x,y))}}else{drawOval(Brush.radialGradient(listOf(ink.copy(alpha=.2f*phase.value),Color.Transparent),center=Offset(size.width/2,size.height/2),radius=size.width/2))}}
       if(effects && titleStyle==0) Canvas(Modifier.width(180.dp).height(48.dp)){val y=size.height*.92f;drawLine(ink.copy(alpha=.8f),Offset(size.width*(.5f-.45f*phase.value),y),Offset(size.width*(.5f+.45f*phase.value),y),2f)}
      }
      Text("by MOKHALAD", fontSize=12.sp)
      if(!wide) TabRow(selectedTabIndex=pager.currentPage) {
       tabs.forEachIndexed { i, title -> Tab(selected=pager.currentPage==i,onClick={scope.launch { pager.animateScrollToPage(i) }},icon={TabGlyph(i,title,Modifier.graphicsLayer { if(titleMotion && pager.currentPage==i) { scaleX=1f+.06f*phase.value;scaleY=scaleX } })}) }
      }
      val density = LocalDensity.current
      val viewportWidth = with(density) { screenWidth.roundToPx() }.coerceAtLeast(1)
      val viewportHeight = with(density) { screenHeight.roundToPx() }.coerceAtLeast(1)
      val sharedFile = when {
       panoramic -> File(filesDir, "bg6")
       unified -> File(filesDir, "bg7")
       else -> null
      }
      val sharedBackground by rememberSampledAqlamBackground(
       sharedFile, if (panoramic) viewportWidth * tabs.size else viewportWidth, viewportHeight, bgRevision
      )
      HorizontalPager(state=pager,modifier=Modifier.weight(1f)) { page ->
       BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment=Alignment.TopCenter) {
       val perTabFile = if (sharedFile == null) File(filesDir, "bg" + backgroundSlot(page)) else null
       val tabBitmap by rememberSampledAqlamBackground(
        perTabFile, viewportWidth, viewportHeight, bgRevision
       )
       val bg = if (sharedFile == null) tabBitmap else sharedBackground
       bg?.let{bitmap->
        if(panoramic){
         val aspect=(maxWidth.value/maxHeight.value.coerceAtLeast(1f))*tabs.size
         val slice=remember(bitmap,page,arabic,cropY,cropHeight,aspect){
          val h0=(bitmap.height*cropHeight).toInt().coerceIn(1,bitmap.height)
          val w0=minOf(bitmap.width,(h0*aspect).toInt().coerceAtLeast(1))
          val h=minOf(h0,(w0/aspect.coerceAtLeast(.01f)).toInt().coerceAtLeast(1))
          val x0=(bitmap.width-w0)/2;val y=((bitmap.height-h)*cropY).toInt().coerceIn(0,bitmap.height-h)
          val index=if(arabic)tabs.lastIndex-page else page
          val left=(x0+w0.toLong()*index/tabs.size).toInt().coerceIn(0,bitmap.width-1)
          val right=(x0+w0.toLong()*(index+1)/tabs.size).toInt().coerceIn(left+1,bitmap.width)
          Bitmap.createBitmap(bitmap,left,y,right-left,h)
         }
         Image(slice.asImageBitmap(),null,Modifier.fillMaxSize().then(if (blur > 0f) Modifier.blur(blur.dp) else Modifier),contentScale=ContentScale.FillBounds)
        }else Image(bitmap.asImageBitmap(),null,Modifier.fillMaxSize().then(if (blur > 0f) Modifier.blur(blur.dp) else Modifier),contentScale=ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha=dim)))
       }
       Column(Modifier.widthIn(max=if(wide) 900.dp else 600.dp).fillMaxWidth().fillMaxHeight().graphicsLayer{val d=abs(pager.currentPage-page+pager.currentPageOffsetFraction).coerceIn(0f,1f);when(if (motionAllowed) tabEffect else 0){1->alpha=1f-.65f*d;2->{scaleX=1f-.1f*d;scaleY=scaleX};3->translationY=40f*d}}.then(if(page==1 || page==2) Modifier else Modifier.verticalScroll(rememberScrollState())).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        if(page==3) { Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){DownloadPanel(downloads,arabic,Modifier.weight(1f));ScanPaper(arabic,library,Modifier.weight(1f)){scan(force = true)}}; OnlineBooks(arabic,opacity,library,downloads){scan(force = true)} } else if(page==4) {
         Text(labels.getString(R.string.settings_title), style = MaterialTheme.typography.headlineSmall)
         Text(labels.getString(R.string.settings_subtitle), style = MaterialTheme.typography.bodySmall)
         SettingsSearchField(settingsQuery, { settingsQuery = it }, arabic)
         val visibleSettings = remember(settingsQuery) { SettingsSearch.matches(settingsQuery) }
         if (visibleSettings.isEmpty()) {
          Text(labels.getString(R.string.settings_search_empty), style = MaterialTheme.typography.bodyMedium)
         }
         if (readingPreferencesOpen) {
          AlertDialog(
           onDismissRequest = { readingPreferencesOpen = false },
           title = { Text(labels.getString(R.string.settings_reader_preferences)) },
           text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
             ReaderPreferencesPanel(arabic, reading, showImageControls = true)
            }
           },
           confirmButton = {
            TextButton(onClick = { readingPreferencesOpen = false }) {
             Text(labels.getString(R.string.reader_settings_done))
            }
           }
          )
         }
         if (SettingsSectionKey.APPEARANCE in visibleSettings)
          SettingsSection(labels.getString(R.string.settings_appearance)){
          Row(verticalAlignment=Alignment.CenterVertically) { Text(labels.getString(R.string.local_ui_dark_mode),Modifier.weight(1f)); Switch(dark,{dark=it;prefs.edit().putBoolean("dark",it).apply()}) }
          Row(verticalAlignment = Alignment.CenterVertically) {
           Text(labels.getString(R.string.local_ui_reduce_motion), Modifier.weight(1f))
           Switch(reduceMotion, { enabled ->
            reduceMotion = enabled
            prefs.edit().putBoolean("reduceMotion", enabled).apply()
           })
          }
          Text(labels.getString(R.string.local_ui_theme_color))
          var expanded by remember { mutableStateOf(false) }
         Box { Button(onClick={expanded=true}) { Row(verticalAlignment=Alignment.CenterVertically) { Box(Modifier.size(18.dp).background(colors[theme])); Spacer(Modifier.width(8.dp)); Text(names[theme]) } }; DropdownMenu(expanded=expanded,onDismissRequest={expanded=false}) { names.forEachIndexed { i,n -> DropdownMenuItem(text={Row(verticalAlignment=Alignment.CenterVertically) { Box(Modifier.size(22.dp).background(colors[i])); Spacer(Modifier.width(12.dp)); Text(n) }},onClick={theme=i;expanded=false;prefs.edit().putInt("theme",i).apply()}) } } }
          HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
          Row(verticalAlignment=Alignment.CenterVertically){Text(labels.getString(R.string.local_ui_unified_background),Modifier.weight(1f));Switch(unified,{unified=it;if(it)panoramic=false;prefs.edit().putBoolean("unified",it).putBoolean("panoramic",panoramic).apply()})}
         TextButton(onClick={bgTarget=7;bgPicker.launch(arrayOf("image/*"))}){Text(labels.getString(R.string.local_ui_choose_unified_image))}
          Row(verticalAlignment=Alignment.CenterVertically){Text(labels.getString(R.string.local_ui_panoramic_background),Modifier.weight(1f));Switch(panoramic,{panoramic=it;if(it)unified=false;prefs.edit().putBoolean("panoramic",it).putBoolean("unified",unified).apply()})}
         TextButton(onClick={bgTarget=6;bgPicker.launch(arrayOf("image/*"))}){Text(labels.getString(R.string.local_ui_choose_panoramic_image))}
         tabs.forEachIndexed { i,label -> Row(verticalAlignment=Alignment.CenterVertically) { Text(label,Modifier.weight(1f));TextButton(onClick={bgTarget=backgroundSlot(i);bgPicker.launch(arrayOf("image/*"))}){Text(labels.getString(R.string.local_ui_image))};TextButton(onClick={File(filesDir,"bg"+backgroundSlot(i)).delete();bgRevision++}){Text(labels.getString(R.string.local_ui_remove))} } }
          if(panoramic){
          Text(labels.getString(R.string.local_ui_panorama_crop))
          val preview = sharedBackground
          preview?.let{bmp->val cropped=remember(bmp,cropHeight,cropY){val h=(bmp.height*cropHeight).toInt().coerceIn(1,bmp.height);Bitmap.createBitmap(bmp,0,((bmp.height-h)*cropY).toInt(),bmp.width,h)};Image(cropped.asImageBitmap(),null,Modifier.fillMaxWidth().height(100.dp),contentScale=ContentScale.Fit)}
          Text(labels.getString(R.string.local_ui_crop_height));Slider(cropHeight,{cropHeight=it;prefs.edit().putFloat("cropHeight",it).apply()},valueRange=.15f..1f)
          Text(labels.getString(R.string.local_ui_crop_position));Slider(cropY,{cropY=it;prefs.edit().putFloat("cropY",it).apply()})
         }
          Text(labels.getString(R.string.local_ui_background_dim))
         Slider(dim,{dim=it;prefs.edit().putFloat("bgDim",it).apply()})
         Text(labels.getString(R.string.local_ui_background_blur))
         Slider(blur,{blur=it;prefs.edit().putFloat("bgBlur",it).apply()},valueRange=0f..24f)
         }
         if (SettingsSectionKey.TYPOGRAPHY in visibleSettings)
          SettingsSection(labels.getString(R.string.settings_typography)){
          Text(labels.getString(R.string.local_ui_current_font),style=MaterialTheme.typography.labelLarge)
         Text(if(fontChoice==5&&activeFontLabel.isNotBlank())activeFontLabel else listOf("System","Serif","Sans","Monospace","El Messiri","Imported font")[fontChoice],style=MaterialTheme.typography.titleMedium)
         OutlinedButton(onClick={licenseDialog=true},modifier=Modifier.fillMaxWidth()){Text(labels.getString(R.string.local_ui_import_otf_ttf_and_apply))}
         if(licenseDialog)AlertDialog(onDismissRequest={licenseDialog=false},title={Text(labels.getString(R.string.local_ui_font_license))},text={Text(labels.getString(R.string.local_ui_import_only_a_font_licensed_for_use_in_t))},confirmButton={TextButton(onClick={licenseDialog=false;fontPicker.launch(arrayOf("*/*"))}){Text(labels.getString(R.string.local_ui_licensed_choose_font))}},dismissButton={TextButton(onClick={licenseDialog=false}){Text(labels.getString(R.string.local_ui_cancel))}})
         if(fontImportStatus.isNotBlank())Text(fontImportStatus,style=MaterialTheme.typography.labelSmall)
         (if(arabic)listOf("النظام","نسخي","بسيط","أحادي","El Messiri")else listOf("System","Serif","Sans","Monospace","El Messiri")).forEachIndexed{i,n->Row(verticalAlignment=Alignment.CenterVertically){RadioButton(fontChoice==i,{fontChoice=i;prefs.edit().putInt("fontChoice",i).apply()});Text(n,fontFamily=family(i))}}
         if(customFamily!=null)Row(verticalAlignment=Alignment.CenterVertically){RadioButton(fontChoice==5,{fontChoice=5;prefs.edit().putInt("fontChoice",5).apply()});Text(activeFontLabel.ifBlank{labels.getString(R.string.local_ui_imported_font)},fontFamily=customFamily)}
         if(fontFiles.isNotEmpty())Text(labels.getString(R.string.local_ui_locally_saved_fonts),style=MaterialTheme.typography.labelLarge)
         fontFiles.forEachIndexed{i,f->val label=prefs.getString("fontLabel:"+f.name,null)?:(labels.getString(R.string.local_ui_imported_font_2))+(i+1);TextButton(onClick={scope.launch{val chosen=withContext(Dispatchers.IO){try{f.copyTo(File(filesDir,"custom-font.otf"),overwrite=true);loadCustomFont()}catch(e:Exception){null}};if(chosen!=null){customFamily=chosen;activeFontLabel=label;activeFontFile=f.name;fontChoice=5;prefs.edit().putInt("fontChoice",5).putString("activeFontLabel",label).putString("activeFontFile",f.name).apply()}}},modifier=Modifier.fillMaxWidth()){if (activeFontFile == f.name && fontChoice == 5) {
          Icon(painterResource(R.drawable.ic_aqlam_check), labels.getString(R.string.action_current_font))
          Spacer(Modifier.width(6.dp))
         }
         Text(label)}}
         }
         if (SettingsSectionKey.LIBRARY in visibleSettings)
          SettingsSection(labels.getString(R.string.settings_cards_library)){
          Text(labels.getString(R.string.local_ui_card_corners));Slider(cardCorners,{cardCorners=it;prefs.edit().putFloat("cardCorners",it).apply()},valueRange=0f..30f)
         Text(labels.getString(R.string.local_ui_cover_size))
         Slider(coverSize,{coverSize=it;prefs.edit().putFloat("coverSize",it).apply()},valueRange=90f..200f)
         Text(labels.getString(R.string.local_ui_card_opacity))
         Slider(value=opacity,onValueChange={opacity=it;prefs.edit().putFloat("opacity",it).apply()},valueRange=.15f..1f)
          Row(verticalAlignment=Alignment.CenterVertically){Text(labels.getString(R.string.local_ui_book_grid_view),Modifier.weight(1f));Switch(grid,{grid=it;prefs.edit().putBoolean("grid",it).apply()})}
         }
         if (SettingsSectionKey.HOME in visibleSettings)
          SettingsSection(labels.getString(R.string.settings_home_motion)){
          OutlinedButton(onClick={homeSettings=true}){Text(labels.getString(R.string.local_ui_arrange_home_sections))}
         if(homeSettings)HomeOrderDialog(arabic,homeOrder,hiddenHome,{order,hidden->homeOrder=order;hiddenHome=hidden;prefs.edit().putString("homeOrder",JSONArray(order).toString()).putStringSet("hiddenHome",hidden).apply()},{homeSettings=false})
          Row(verticalAlignment=Alignment.CenterVertically) { Text(labels.getString(R.string.local_ui_title_and_tab_effects),Modifier.weight(1f));Switch(effects,{effects=it;prefs.edit().putBoolean("effects",it).apply()}) }
          Text(labels.getString(R.string.local_ui_tab_transition))
         Row(Modifier.horizontalScroll(rememberScrollState())){(if(arabic)listOf("عادي","تلاشي","تكبير","انزلاق")else listOf("Normal","Fade","Scale","Slide")).forEachIndexed{i,n->FilterChip(tabEffect==i,{tabEffect=i;prefs.edit().putInt("tabEffect",i).apply()},{Text(n)})}}
         Text(labels.getString(R.string.local_ui_title_effect))
         (if(arabic)listOf("خط متحرك","تلاشي","نبض","موجة","ميلان","نقاط مضيئة","وهج")else listOf("Underline","Fade","Pulse","Wave","Tilt","Glowing dots","Glow")).forEachIndexed{i,n->Row(verticalAlignment=Alignment.CenterVertically){RadioButton(titleStyle==i,{titleStyle=i;prefs.edit().putInt("titleStyle",i).apply()});Text(n)}}
         }
         if (SettingsSectionKey.READER in visibleSettings) {
          SettingsSection(labels.getString(R.string.settings_reader_preferences)) {
           OutlinedButton(onClick = { readingPreferencesOpen = true }) {
            Text(labels.getString(R.string.reader_settings_open))
           }
           ReadingReminderSettings(arabic)
          }
         }
         if (SettingsSectionKey.LANGUAGE in visibleSettings)
          SettingsSection(labels.getString(R.string.settings_language)){
          Row(verticalAlignment=Alignment.CenterVertically) { Text("العربية",Modifier.weight(1f)); Switch(arabic,{arabic=it;prefs.edit().putBoolean("arabic",it).apply()}) }
         }
         if (SettingsSectionKey.BOOK_ACCESS in visibleSettings)
          SettingsSection(labels.getString(R.string.settings_book_access)) {
          OutlinedButton(onClick = { chooseBookFolder.launch(null) }) {
           Text(labels.getString(R.string.local_ui_choose_a_book_folder))
          }
          Text(labels.getString(R.string.local_ui_aqlam_imports_copies_from_the_folders_yo))
          safFolders.forEach { folder ->
           Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
             Text(folder.name, maxLines = 2)
             if (!folder.granted) {
              Text(labels.getString(R.string.local_ui_select_the_folder_again_to_restore_acces))
             }
            }
            TextButton(onClick = { unlinkFolder(folder) }) {
             Text(labels.getString(R.string.local_ui_unlink))
            }
           }
          }
          Row(verticalAlignment = Alignment.CenterVertically) {
           Text(labels.getString(R.string.local_ui_full_storage_scan_legacy), Modifier.weight(1f))
           Switch(legacyStorage, onCheckedChange = { enabled ->
            legacyStorage = enabled
            prefs.edit().putBoolean("legacyStorageEnabled", enabled).apply()
            if (enabled && !hasFileAccess()) requestAccess() else scan(force = true)
           })
          }
          if (legacyStorage && !allowed) TextButton(onClick = ::requestAccess) {
           Text(labels.getString(R.string.local_ui_grant_full_scan_access))
          }
         }
         if (SettingsSectionKey.ERROR_LOG in visibleSettings)
          SettingsSection(labels.getString(R.string.settings_error_log)) {
          Text(labels.getString(R.string.local_ui_stored_locally_without_book_names_or_pat))
          OutlinedButton(onClick = { exportErrorLog.launch("AQLAM-errors.txt") }) {
           Text(labels.getString(R.string.local_ui_export_error_log))
          }
         }
         if (SettingsSectionKey.BACKUP in visibleSettings)
          SettingsSection(labels.getString(R.string.settings_backup_restore)){
         Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          OutlinedButton(
           onClick = { archiveSave.launch("AQLAM-backup.zip") },
           enabled = !archiveBusy,
           modifier = Modifier.weight(1f)
          ) { Text(labels.getString(R.string.local_ui_back_up)) }
          OutlinedButton(
           onClick = { archiveOpen.launch(arrayOf("application/zip", "application/json", "text/plain",
            "application/octet-stream")) },
           enabled = !archiveBusy,
           modifier = Modifier.weight(1f)
          ) { Text(labels.getString(R.string.local_ui_restore_2)) }
         }
         if(archiveBusy)LinearProgressIndicator(Modifier.fillMaxWidth())
         }
        } else if(page==2) {
         var shelfOrder by remember(shelfRevision) {
          mutableStateOf(loadPaths(prefs.getString("shelfOrder", "[]") ?: "[]"))
         }
         val automatic=remember(visibleBooks,arabic,autoShelves,contentCategories,autoMode,bookLabels,recent){if(autoShelves)visibleBooks.groupBy{book->when(autoMode){1->formatOf(book).uppercase();2->bookAuthor(book).ifBlank{labels.getString(R.string.local_ui_unknown_author)};3->when(readingStatus(book,recent)){1->labels.getString(R.string.local_ui_unread);2->labels.getString(R.string.local_ui_reading);else->labels.getString(R.string.local_ui_finished)};else->contentCategories[book.path] ?: fallbackBookTopic(book.path, book.name, arabic)}}.map{(name,members)->Shelf("auto:"+autoMode+":"+name,name,members.map{it.path})}.sortedBy{it.name} else emptyList()}
         val allShown=shelves.filter{sh->sh.paths.isEmpty() || visibleBooks.any{it.path in sh.paths} || books.none{it.path in sh.paths}}+automatic
         val shown=allShown.sortedBy{sh->shelfOrder.indexOf(sh.id).let{if(it<0)Int.MAX_VALUE else it}}
         val shelfState=rememberLazyListState()
         LazyColumn(Modifier.weight(1f).clipToBounds(),state=shelfState,verticalArrangement=Arrangement.spacedBy(16.dp)) {
          item(key="shelf-header"){
           Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
            OutlinedButton(onClick={shelfName="";editShelf=Shelf(UUID.randomUUID().toString(),"",emptyList())},modifier=Modifier.weight(1f),contentPadding=PaddingValues(horizontal=8.dp)){Text(labels.getString(R.string.local_ui_new_shelf),maxLines=1)}
            FilterChip(selected=autoShelves,onClick={autoShelves=!autoShelves;prefs.edit().putBoolean("autoShelves",autoShelves).apply()},label={Text(labels.getString(R.string.local_ui_auto_shelves),maxLines=1)})
           }
          }
          if(autoShelves)item(key="shelf-mode"){Row(Modifier.horizontalScroll(rememberScrollState())){(if(arabic)listOf("الموضوع","الصيغة","المؤلف","حالة القراءة")else listOf("Topic","Format","Author","Reading status")).forEachIndexed{i,label->FilterChip(autoMode==i,{autoMode=i;prefs.edit().putInt("autoMode",i).apply()},{Text(label)})}}}
          items(shown,key={it.id}) { shelf ->
           var drag by remember { mutableFloatStateOf(0f) }
           Column(Modifier.zIndex(if(drag!=0f) 1f else 0f).graphicsLayer { translationY=drag }) {
            Row(verticalAlignment=Alignment.CenterVertically) {
             Text(shelf.name,Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
             Icon(
              painterResource(R.drawable.ic_aqlam_drag_handle),
              labels.getString(R.string.action_reorder_shelves),
              Modifier.pointerInput(shelf.id,shown,shelfOrder) { detectDragGesturesAfterLongPress(onDragStart={drag=0f},onDragCancel={drag=0f},onDragEnd={
              val current=shelfState.layoutInfo.visibleItemsInfo.firstOrNull{it.key==shelf.id}
              val center=(current?.let{it.offset+it.size/2} ?: 0)+drag
              val target=shelfState.layoutInfo.visibleItemsInfo.filter{item->shown.any{it.id==item.key}}.minByOrNull{abs(it.offset+it.size/2-center)}?.key
              val ids=shown.map{it.id}.toMutableList()
              val from=ids.indexOf(shelf.id);val to=ids.indexOf(target)
              if(from>=0 && to>=0 && from!=to){
               ids.add(to,ids.removeAt(from))
               shelfOrder=ids+shelfOrder.filterNot{it in ids}
               prefs.edit().putString("shelfOrder",JSONArray(shelfOrder).toString()).apply()
              }
              drag=0f
             }){change,amount->change.consume();drag+=amount.y} }.sizeIn(minWidth=48.dp,minHeight=48.dp).padding(12.dp)
             )
             var options by remember { mutableStateOf(false) }
             if(!shelf.id.startsWith("auto:")) Box { TextButton(onClick={options=true},modifier=Modifier.sizeIn(minWidth=56.dp,minHeight=56.dp)) {
              Icon(painterResource(R.drawable.ic_aqlam_more_vert), labels.getString(R.string.action_shelf_options))
             }; DropdownMenu(options,{options=false}) {
              DropdownMenuItem(text={Text(labels.getString(R.string.local_ui_add_books))},onClick={options=false;pickerShelf=shelf})
              DropdownMenuItem(text={Text(if(favoriteShelf==shelf.id) { labels.getString(R.string.local_ui_unpin_shelf) } else { labels.getString(R.string.local_ui_favorite_shelf) })},onClick={options=false;favoriteShelf=if(favoriteShelf==shelf.id) "" else shelf.id;prefs.edit().putString("favoriteShelf",favoriteShelf).apply()})
              DropdownMenuItem(text={Text(labels.getString(R.string.local_ui_rename))},onClick={options=false;shelfName=shelf.name;editShelf=shelf})
              DropdownMenuItem(text={Text(labels.getString(R.string.local_ui_delete_shelf))},onClick={options=false;removeShelf=shelf})
             } }
            }
            var shelfSort by remember(shelf.id){mutableIntStateOf(prefs.getInt("sort:"+shelf.id,0))}
            var shelfDesc by remember(shelf.id){mutableStateOf(prefs.getBoolean("desc:"+shelf.id,false))}
            Row(verticalAlignment=Alignment.CenterVertically){
             if(!shelf.id.startsWith("auto:")) TextButton(onClick={pickerShelf=shelf}){Text(labels.getString(R.string.local_ui_books))}
             SortChoice(arabic,shelfSort){shelfSort=it;prefs.edit().putInt("sort:"+shelf.id,it).apply()}
             TextButton(onClick={shelfDesc=!shelfDesc;prefs.edit().putBoolean("desc:"+shelf.id,shelfDesc).apply()}){
              val drawable = if (shelfDesc) R.drawable.ic_aqlam_arrow_down else R.drawable.ic_aqlam_arrow_up
              val description = if (shelfDesc) R.string.action_sort_descending else R.string.action_sort_ascending
              Icon(painterResource(drawable), labels.getString(description))
             }
            }
            var customOrder by remember(shelf.id, shelfRevision) {
             mutableStateOf(loadPaths(prefs.getString("bookOrder:" + shelf.id, "[]") ?: "[]"))
            }
            var manual by remember(shelf.id){mutableStateOf(prefs.getBoolean("manualBookOrder:"+shelf.id,false))}
            val members=if(manual)visibleBooks.filter{it.path in shelf.paths}.sortedBy{customOrder.indexOf(it.path).let{n->if(n<0)Int.MAX_VALUE else n}}else orderBooks(visibleBooks.filter { it.path in shelf.paths },shelfSort,shelfDesc)
            if(members.isEmpty()) Text(labels.getString(R.string.local_ui_add_books_from_library))
            val rowState=androidx.compose.foundation.lazy.rememberLazyListState()
            Row(verticalAlignment=Alignment.CenterVertically){FilterChip(manual,{manual=!manual;prefs.edit().putBoolean("manualBookOrder:"+shelf.id,manual).apply()},{Text(labels.getString(R.string.local_ui_manual_order))})}
            LazyRow(state=rowState,horizontalArrangement=Arrangement.spacedBy(10.dp)) { items(members,key={it.path}) { book ->
             var dx by remember{mutableFloatStateOf(0f)}
             Column(Modifier.width(coverSize.dp).zIndex(if(dx!=0f)1f else 0f).graphicsLayer{translationX=dx}){
              if(manual)Icon(
               painterResource(R.drawable.ic_aqlam_drag_handle),
               labels.getString(R.string.action_reorder_books),
               Modifier.fillMaxWidth().heightIn(min = 48.dp).pointerInput(book.path,members){detectDragGesturesAfterLongPress(onDragStart={dx=0f},onDragCancel={dx=0f},onDragEnd={
               val from=members.indexOf(book);val current=rowState.layoutInfo.visibleItemsInfo.firstOrNull{it.key==book.path};val center=(current?.let{it.offset+it.size/2}?:0)+dx*(if(arabic)-1 else 1);val to=rowState.layoutInfo.visibleItemsInfo.minByOrNull{abs(it.offset+it.size/2-center)}?.index?:from
               if(from>=0&&to in members.indices&&from!=to){val ids=members.map{it.path}.toMutableList();ids.add(to,ids.removeAt(from));customOrder=ids+customOrder.filterNot{it in ids};prefs.edit().putString("bookOrder:"+shelf.id,JSONArray(customOrder).toString()).apply()};dx=0f
              }){change,amount->change.consume();dx+=amount.x}}.padding(8.dp))
              BookTile(book,true,opacity,Modifier.fillMaxWidth(),onLong={selected=book}){openReader(book)}
             }
            } }
            HorizontalDivider(Modifier.padding(top=12.dp))
           }
          }
         }
        } else {
         var menu by remember { mutableStateOf(false) }
         val header: @Composable () -> Unit = { Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
         OutlinedTextField(libraryQuery,{libraryQuery=it},modifier=Modifier.fillMaxWidth(),singleLine=true,label={Text(labels.getString(R.string.local_ui_search_names_or_contents))},trailingIcon={if(libraryQuery.isNotEmpty())TextButton(onClick={libraryQuery=""}){
          Icon(painterResource(R.drawable.ic_aqlam_close), labels.getString(R.string.action_clear_search))
         }})
         if (contentBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
         if (libraryQuery.isNotBlank() && pendingIndexCount > 0) {
          Text(
           labels.getString(R.string.local_ui_books_are_being_indexed_in_the_backgroun),
           style = MaterialTheme.typography.labelSmall
          )
         }
         Row(Modifier.horizontalScroll(rememberScrollState())){(if(arabic)listOf("الكل","غير مقروء","قيد القراءة","مقروء")else listOf("All","Unread","Reading","Finished")).forEachIndexed{i,n->FilterChip(readingFilter==i,{readingFilter=i},{Text(n)})}}
         Row(verticalAlignment=Alignment.CenterVertically){
          TextButton(enabled=!checkingDuplicates,onClick={scope.launch{
           checkingDuplicates=true
           try{duplicatePaths=withContext(Dispatchers.IO){findDuplicates(books)};duplicatesOnly=true}finally{checkingDuplicates=false}
          }}){Text(if(checkingDuplicates) (labels.getString(R.string.local_ui_checking)) else (labels.getString(R.string.local_ui_find_duplicates)))}
          if(duplicatesOnly){Text("${duplicatePaths.size}");TextButton(onClick={duplicatesOnly=false}){Text(labels.getString(R.string.local_ui_show_all))}}
         }
         Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedButton(onClick = { chooseBookFolder.launch(null) }, modifier = Modifier.weight(1f)) {
           Text(labels.getString(R.string.local_ui_choose_folder))
          }
          OutlinedButton(enabled = !busy, onClick = { scan(force = true) }, modifier = Modifier.weight(1f)) {
           Text(labels.getString(R.string.local_ui_rescan))
          }
         }
         safResult?.let { result ->
          if (result.imported + result.updated + result.failed > 0) {
           Text(
            if (arabic) "استُورد: ${result.imported} • حُدّث: ${result.updated} • تعذّر: ${result.failed}"
            else "Imported: ${result.imported} • Updated: ${result.updated} • Failed: ${result.failed}",
            style = MaterialTheme.typography.labelSmall,
           )
          }
          if (result.limitReached) {
           Text(labels.getString(R.string.local_ui_the_scan_reached_its_current_batch_limit))
          }
         }
         if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
          Row {
           TextButton(onClick = { zipImport.launch("application/zip") }, modifier = Modifier.weight(1f)) {
            Text(labels.getString(R.string.local_ui_import_books_from_zip))
           }
           TextButton(onClick = { showTrash = true }, modifier = Modifier.weight(1f)) {
            Text(labels.getString(R.string.local_ui_trash))
           }
          }
          Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
           BookFormats.primary.forEach { extension ->
            FilterChip(
             selected = extension in formats,
             onClick = {
              formats = if (extension in formats) formats - extension else formats + extension
              prefs.edit().putStringSet("formats", formats).apply()
             },
             label = { Text(extension.uppercase()) }
            )
           }
          }
          Row(verticalAlignment = Alignment.CenterVertically) {
           TextButton(onClick = { moreFormats = !moreFormats }) {
            Text(
             if (moreFormats) {
              labels.getString(R.string.local_ui_hide_other_formats)
             } else {
              labels.getString(R.string.local_ui_other_formats)
             }
            )
           }
           TextButton(onClick = {
            formats = BookFormats.defaults
            prefs.edit().putStringSet("formats", formats).apply()
           }) { Text(labels.getString(R.string.local_ui_default)) }
          }
          if (moreFormats) {
           Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
           ) {
            BookFormats.secondary.forEach { extension ->
             FilterChip(
              selected = extension in formats,
              onClick = {
               formats = if (extension in formats) formats - extension else formats + extension
               prefs.edit().putStringSet("formats", formats).apply()
              },
              label = {
               val title = extension.uppercase()
               Text(if (extension in BookFormats.pending) "$title *" else title)
              }
             )
            }
           }
          }
          if (moreFormats || formats.any { it in BookFormats.pending }) {
           Text(
            labels.getString(R.string.local_ui_djvu_needs_an_external_reader),
            style = MaterialTheme.typography.labelSmall
           )
          }
          val sortLabels = if(arabic) listOf("الاسم","التاريخ","الحجم") else listOf("Name","Date","Size")
          Row(verticalAlignment=Alignment.CenterVertically) {
           Box {
            OutlinedButton(onClick={menu=true}) { Text(labels.getString(R.string.local_ui_sort) + sortLabels[sort]) }
            DropdownMenu(expanded=menu,onDismissRequest={menu=false}) {
             sortLabels.forEachIndexed { i,label -> DropdownMenuItem(text={Text(label)},onClick={sort=i;menu=false;prefs.edit().putInt("sort",i).apply()}) }
            }
           }
           TextButton(onClick={descending=!descending;prefs.edit().putBoolean("descending",descending).apply()}) { Text(if(descending) { labels.getString(R.string.local_ui_descending) } else { labels.getString(R.string.local_ui_ascending) }) }
          }
          if(books.isEmpty() && !busy) Text(labels.getString(R.string.local_ui_no_books_found))
          TextButton(onClick={grid=!grid;prefs.edit().putBoolean("grid",grid).apply()}) { Text(if(grid) { labels.getString(R.string.local_ui_list_view) } else { labels.getString(R.string.local_ui_grid_view) }) }

         } }
         if(page==0) {
          Text(if(arabic) "مكتبتك • ${visibleBooks.size} كتاب" else "Your library • ${visibleBooks.size} books",style=MaterialTheme.typography.titleLarge)
          if(!allowed) Button(onClick={requestAccess()}){Text(labels.getString(R.string.local_ui_allow_file_scanning))}
          val byPath=remember(visibleBooks){visibleBooks.associateBy{it.path}}
          val current=recent.firstNotNullOfOrNull{byPath[it]}
          val pinned=shelves.firstOrNull{it.id==favoriteShelf}
          homeOrder.filterNot{it in hiddenHome}.forEach{section->key(section){
           when(section){
            "stats" -> ReadingStats(arabic, bg, opacity) {
             settingsQuery = labels.getString(R.string.settings_reader_preferences)
             scope.launch { pager.animateScrollToPage(4) }
            }
            "current"->{Text(labels.getString(R.string.local_ui_continue_reading),style=MaterialTheme.typography.titleLarge);if(current!=null){BookTile(current,false,opacity,Modifier.fillMaxWidth(),onLong={selected=current}){openReader(current)};Text((labels.getString(R.string.local_ui_last_page))+(getSharedPreferences("reading",MODE_PRIVATE).getInt(current.path,0)+1))}else Text(labels.getString(R.string.local_ui_open_a_book_to_begin))}
            "recent"->HomeRow(labels.getString(R.string.local_ui_recently_read),recent.mapNotNull{byPath[it]},opacity,arabic,{openReader(it)},{selected=it})
            "favorites"->HomeRow(labels.getString(R.string.local_ui_favorites),visibleBooks.filter{it.path in favorites},opacity,arabic,{openReader(it)},{selected=it})
            "shelf"->HomeRow((labels.getString(R.string.local_ui_favorite_shelf_2))+(pinned?.let{" • "+it.name}?:""),pinned?.paths?.mapNotNull{byPath[it]}?:emptyList(),opacity,arabic,{openReader(it)},{selected=it})
           };HorizontalDivider()
          }}
         } else {
          if(selection.isNotEmpty()){
           Text((labels.getString(R.string.local_ui_selected))+selection.size)
           Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
            TextButton(onClick={selection=sorted.map{it.path}.toSet()}){Text(labels.getString(R.string.local_ui_all))}
            TextButton(onClick={selection=emptySet()}){Text(labels.getString(R.string.local_ui_cancel))}
            TextButton(onClick={deleteBooks=true}){Text(labels.getString(R.string.local_ui_delete))}
           }
           Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
            TextButton(onClick={favorites=favorites+selection;prefs.edit().putStringSet("favorites",favorites).apply();selection=emptySet()}){Text(labels.getString(R.string.local_ui_favorite))}
            TextButton(onClick={moveShelf=false;bulkShelf=true}){Text(labels.getString(R.string.local_ui_add_to_shelf))}
            TextButton(onClick={moveShelf=true;bulkShelf=true}){Text(labels.getString(R.string.local_ui_move_to_shelf))}
           }
          }
          if(grid) LazyVerticalGrid(columns=GridCells.Adaptive(coverSize.dp),modifier=Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
           item(span={GridItemSpan(maxLineSpan)}) { header() }
           items(sorted,key={it.path}) { book -> Box { BookTile(book,true,opacity,Modifier.fillMaxWidth(),onLong={if(selection.isEmpty())selected=book else selection=selection+book.path}){if(selection.isEmpty())openReader(book) else selection=if(book.path in selection)selection-book.path else selection+book.path};if(selection.isNotEmpty()) Checkbox(checked=book.path in selection,onCheckedChange={selection=if(it)selection+book.path else selection-book.path},modifier=Modifier.align(Alignment.TopEnd)) } }
          } else LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)) {
           item { header() }
           items(sorted,key={it.path}) { book -> Box { BookTile(book,false,opacity,Modifier.fillMaxWidth(),onLong={if(selection.isEmpty())selected=book else selection=selection+book.path}){if(selection.isEmpty())openReader(book) else selection=if(book.path in selection)selection-book.path else selection+book.path};if(selection.isNotEmpty()) Checkbox(checked=book.path in selection,onCheckedChange={selection=if(it)selection+book.path else selection-book.path},modifier=Modifier.align(Alignment.TopEnd)) } }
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
    metadataBook?.let{book->BookMetadataDialog(book,arabic){metadataBook=null}}
    selected?.let { book -> AlertDialog(
     onDismissRequest = { selected = null },
     title = { Text(book.name) },
     text = { Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
     TextButton(onClick={selected=null;selection=setOf(book.path);scope.launch{pager.animateScrollToPage(1)}}){Text(labels.getString(R.string.local_ui_select))}
     TextButton(onClick={selected=null;openReader(book)}) { Text(labels.getString(R.string.local_ui_open_book)) }
     TextButton(onClick={favorites=if(book.path in favorites) favorites-book.path else favorites+book.path;prefs.edit().putStringSet("favorites",favorites).apply();selected=null}) { Text(if(book.path in favorites) { labels.getString(R.string.local_ui_remove_favorite) } else { labels.getString(R.string.local_ui_add_favorite) }) }
     TextButton(onClick={selected=null;addToShelf=book}) { Text(labels.getString(R.string.local_ui_manage_shelves)) }
     TextButton(onClick={selected=null;metadataBook=book}){Text(labels.getString(R.string.local_ui_edit_title_author_and_cover))}
     TextButton(onClick={selected=null;info=book}) { Text(labels.getString(R.string.local_ui_file_information)) }
     TextButton(onClick = {
      selected = null
      selection = setOf(book.path)
      deleteBooks = true
     }) {
      Text(labels.getString(R.string.local_ui_delete_book))
     }
    }},confirmButton={TextButton(onClick={selected=null}) { Text(labels.getString(R.string.local_ui_close)) }}) }
    pickerShelf?.let { shelf ->
     var chosen by remember(shelf.id){mutableStateOf(shelf.paths.toSet())}
     var search by remember {mutableStateOf("")}
     var order by remember {mutableIntStateOf(0)}
     AlertDialog(onDismissRequest={pickerShelf=null},title={Text(labels.getString(R.string.local_ui_choose_shelf_books))},text={Column {
      OutlinedTextField(search,{search=it},singleLine=true,label={Text(labels.getString(R.string.local_ui_search))})
      SortChoice(arabic,order){order=it}
      val candidates=orderBooks(books.filter{it.name.contains(search,true)},order,false)
      TextButton(onClick={chosen=chosen+candidates.map{it.path}}){Text(labels.getString(R.string.local_ui_select_all))}
      LazyColumn(Modifier.heightIn(max=320.dp)){items(candidates,key={it.path}){book->Row(verticalAlignment=Alignment.CenterVertically){Checkbox(book.path in chosen,{chosen=if(it)chosen+book.path else chosen-book.path});Text(book.name,Modifier.weight(1f),maxLines=2)}}}
     }},confirmButton={TextButton(onClick={saveShelves(shelves.map{if(it.id==shelf.id)it.copy(paths=chosen.toList()) else it});pickerShelf=null}){Text(labels.getString(R.string.local_ui_save))}},dismissButton={TextButton(onClick={pickerShelf=null}){Text(labels.getString(R.string.local_ui_cancel))}})
    }
    if(bulkShelf) AlertDialog(onDismissRequest={bulkShelf=false},title={Text(labels.getString(R.string.local_ui_choose_shelf))},text={Column(Modifier.verticalScroll(rememberScrollState())){if(shelves.isEmpty())Text(labels.getString(R.string.local_ui_create_a_shelf_first));shelves.forEach{shelf->TextButton(onClick={saveShelves(shelves.map{if(it.id==shelf.id)it.copy(paths=(it.paths+selection).distinct()) else if(moveShelf)it.copy(paths=it.paths.filterNot{p->p in selection}) else it});selection=emptySet();bulkShelf=false}){Text(shelf.name)}}}},confirmButton={TextButton(onClick={bulkShelf=false}){Text(labels.getString(R.string.local_ui_cancel))}})
    if (deleteBooks) {
     val targets = remember(selection, books) { books.filter { it.path in selection } }
     val total = targets.fold(0L) { bytes, book ->
      if (Long.MAX_VALUE - bytes < book.size) Long.MAX_VALUE else bytes + book.size
     }
     val size = android.text.format.Formatter.formatFileSize(this@MainActivity, total)
     AlertDialog(
      onDismissRequest = {
       deleteBooks = false
       confirmPermanent = false
      },
      title = {
       Text(if (confirmPermanent) {
        labels.getString(R.string.local_ui_delete_permanently)
       } else labels.getString(R.string.local_ui_remove_selected_books))
      },
      text = {
       LazyColumn(Modifier.heightIn(max = 290.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
         val summary = if (arabic) "${targets.size} كتاب • $size" else "${targets.size} books • $size"
         Text(summary, style = MaterialTheme.typography.titleSmall)
        }
        items(targets, key = { it.path }) { book -> Text(displayTitle(book), maxLines = 2) }
        item {
         Text(if (confirmPermanent) {
          labels.getString(R.string.local_ui_permanently_deleted_files_cannot_be_rest)
         } else labels.getString(R.string.local_ui_you_can_recover_books_from_trash_for_30))
        }
        if (!confirmPermanent) item {
         TextButton(onClick = { confirmPermanent = true }) {
          Text(labels.getString(R.string.local_ui_delete_permanently_instead))
         }
        }
       }
      },
      confirmButton = {
       TextButton(enabled = targets.isNotEmpty() && !fileActionBusy, onClick = {
        removeBooks(targets, moveToTrash = !confirmPermanent)
       }) {
        Text(if (confirmPermanent) {
         labels.getString(R.string.local_ui_delete_permanently_2)
        } else labels.getString(R.string.local_ui_move_to_trash))
       }
      },
      dismissButton = {
       TextButton(onClick = {
        if (confirmPermanent) confirmPermanent = false else deleteBooks = false
       }) { Text(labels.getString(R.string.local_ui_cancel)) }
      }
     )
    }
    if (showTrash) {
     AlertDialog(
      onDismissRequest = { if (!fileActionBusy) showTrash = false },
      title = { Text(labels.getString(R.string.local_ui_trash)) },
      text = {
       LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (trashEntries.isEmpty()) item { Text(labels.getString(R.string.local_ui_trash_is_empty)) }
        items(trashEntries, key = { it.id }) { item ->
         Column {
          Text(item.name, style = MaterialTheme.typography.titleSmall, maxLines = 2)
          Text(android.text.format.Formatter.formatFileSize(this@MainActivity, item.size))
          Row {
           TextButton(enabled = !fileActionBusy, onClick = { restoreTrashedBook(item) }) {
            Text(labels.getString(R.string.local_ui_restore))
           }
           TextButton(enabled = !fileActionBusy, onClick = { trashDelete = item }) {
            Text(labels.getString(R.string.local_ui_delete_permanently_2))
           }
          }
          HorizontalDivider()
         }
        }
       }
      },
      confirmButton = {
       TextButton(enabled = !fileActionBusy, onClick = { showTrash = false }) {
        Text(labels.getString(R.string.local_ui_close))
       }
      }
     )
    }
    trashDelete?.let { item ->
     AlertDialog(
      onDismissRequest = { trashDelete = null },
      title = { Text(labels.getString(R.string.local_ui_permanently_delete_this_book)) },
      text = { Text(item.name) },
      confirmButton = {
       TextButton(onClick = { deleteTrashedBook(item) }) {
        Text(labels.getString(R.string.local_ui_delete_permanently_2))
       }
      },
      dismissButton = {
       TextButton(onClick = { trashDelete = null }) { Text(labels.getString(R.string.local_ui_cancel)) }
      }
     )
    }
    if(operationMessage.isNotEmpty()) AlertDialog(onDismissRequest={operationMessage=""},text={Text(operationMessage)},confirmButton={TextButton(onClick={operationMessage=""}){Text("OK")}})
    addToShelf?.let { book -> AlertDialog(onDismissRequest={addToShelf=null},title={Text(labels.getString(R.string.local_ui_choose_shelves))},text={Column(Modifier.verticalScroll(rememberScrollState())) {
     shelves.forEach { shelf -> Row(verticalAlignment=Alignment.CenterVertically) { Checkbox(checked=book.path in shelf.paths,onCheckedChange={ checked -> saveShelves(shelves.map { if(it.id==shelf.id) it.copy(paths=if(checked) (it.paths+book.path).distinct() else it.paths-book.path) else it }) });Text(shelf.name) } }
     if(shelves.isEmpty()) Text(labels.getString(R.string.local_ui_create_a_shelf_first))
    }},confirmButton={TextButton(onClick={addToShelf=null}){Text(labels.getString(R.string.local_ui_done))}}) }
    editShelf?.let { shelf -> AlertDialog(onDismissRequest={editShelf=null},title={Text(labels.getString(R.string.local_ui_shelf_name))},text={OutlinedTextField(shelfName,{shelfName=it},singleLine=true)},confirmButton={TextButton(enabled=shelfName.isNotBlank(),onClick={val updated=shelf.copy(name=shelfName.trim());saveShelves(if(shelves.any { it.id==shelf.id }) shelves.map { if(it.id==shelf.id) updated else it } else shelves+updated);editShelf=null}){Text(labels.getString(R.string.local_ui_save))}}) }
    removeShelf?.let { shelf ->
     AlertDialog(
      onDismissRequest = { removeShelf = null },
      title = { Text(labels.getString(R.string.local_ui_delete_shelf_only)) },
      confirmButton = {
       TextButton(onClick = {
        removeShelf = null
        scope.launch {
         try {
          withContext(Dispatchers.IO) { LibraryMetadata.removeShelf(prefs, shelf.id) }
          reloadLibraryMetadata()
         } catch (e: kotlinx.coroutines.CancellationException) {
          throw e
         } catch (e: Exception) {
          reportFileError("Could not remove shelf data", e)
         }
        }
       }) { Text(labels.getString(R.string.local_ui_delete)) }
      },
      dismissButton = {
       TextButton(onClick = { removeShelf = null }) { Text(labels.getString(R.string.local_ui_cancel)) }
      }
     )
    }
    info?.let { book -> AlertDialog(onDismissRequest={info=null},title={Text(book.name)},text={Text(book.path+"\n"+android.text.format.Formatter.formatFileSize(this@MainActivity,book.size))},confirmButton={TextButton(onClick={info=null}){Text("OK")}}) }
    }
   }
  }
 }
 private fun loadPaths(raw:String):List<String> = try { val a=JSONArray(raw);List(a.length()){a.getString(it)} } catch(e:Exception){emptyList()}
 @Composable private fun HomeRow(title:String,books:List<BookEntry>,opacity:Float,arabic:Boolean,open:(BookEntry)->Unit,options:(BookEntry)->Unit) {
  HorizontalDivider(Modifier.padding(vertical=6.dp))
  Text(title,style=MaterialTheme.typography.titleLarge)
  if(books.isEmpty()) Text(if(arabic) "لا توجد كتب هنا بعد" else "No books yet",style=MaterialTheme.typography.bodySmall)
  else LazyRow(horizontalArrangement=Arrangement.spacedBy(10.dp)) { items(books,key={it.path}) { book -> BookTile(book,true,opacity,Modifier.width(120.dp),onLong={options(book)}){open(book)} } }
 }
 private data class OnlineBook(val title:String,val author:String,val description:String,val url:String,val cover:String,val download:String,val date:String)
 private fun getJson(url:String):JSONObject {
  val connection=java.net.URL(url).openConnection() as java.net.HttpURLConnection
  connection.connectTimeout=12000;connection.readTimeout=15000;connection.setRequestProperty("User-Agent","AQLAM Android/0.6")
  return try { connection.inputStream.bufferedReader().use { JSONObject(it.readText()) } } finally { connection.disconnect() }
 }
 private fun onlineSearch(query:String,latest:Boolean):List<OnlineBook> {
  val q=java.net.URLEncoder.encode(query,"UTF-8")
  val data=getJson("https://www.googleapis.com/books/v1/volumes?q="+q+"&maxResults=12"+(if(latest) "&orderBy=newest" else ""))
  val arr=data.optJSONArray("items") ?: JSONArray()
  return List(arr.length()) { i -> val o=arr.getJSONObject(i);val v=o.optJSONObject("volumeInfo") ?: JSONObject();val authors=v.optJSONArray("authors");OnlineBook(v.optString("title"),authors?.optString(0) ?: "",android.text.Html.fromHtml(v.optString("description"),0).toString(),v.optString("infoLink").replace("http://","https://"),v.optJSONObject("imageLinks")?.optString("thumbnail")?.replace("http://","https://") ?: "","",v.optString("publishedDate")) }
 }
 private fun openLibrary(query:String,latest:Boolean):List<OnlineBook> {
  val q=java.net.URLEncoder.encode(query,"UTF-8")
  val a=getJson("https://openlibrary.org/search.json?q="+q+"&limit=12&fields=key,title,author_name,first_publish_year,cover_i"+(if(latest) "&sort=new" else "")).optJSONArray("docs") ?: JSONArray()
  return List(a.length()){i -> val o=a.getJSONObject(i);val key=o.optString("key");val year=o.optString("first_publish_year");OnlineBook(o.optString("title"),o.optJSONArray("author_name")?.optString(0) ?: "","","https://openlibrary.org"+key,if(o.has("cover_i")) "https://covers.openlibrary.org/b/id/"+o.optInt("cover_i")+"-M.jpg" else "","",year)}
 }
 @Composable
 private fun LibraryBanner(books: List<BookEntry>, arabic: Boolean, opacity: Float, bg: Bitmap?, visible: Boolean) {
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
 private fun freeBooks(query:String):List<OnlineBook> {
  val data=getJson("https://gutendex.com/books/?search="+java.net.URLEncoder.encode(query,"UTF-8"))
  val arr=data.optJSONArray("results") ?: JSONArray()
  return List(minOf(arr.length(),12)) { i -> val o=arr.getJSONObject(i);val f=o.optJSONObject("formats") ?: JSONObject();OnlineBook(o.optString("title"),o.optJSONArray("authors")?.optJSONObject(0)?.optString("name") ?: "",o.optJSONArray("summaries")?.optString(0) ?: "", "https://www.gutenberg.org/ebooks/"+o.optInt("id"),f.optString("image/jpeg"),if(o.optBoolean("copyright",true)) "" else f.optString("application/epub+zip"),"") }
 }
 private fun wikiBooks(query:String,arabic:Boolean):List<OnlineBook>{
  val host=if(arabic)"ar.wikisource.org" else "en.wikisource.org"
  val data=getJson("https://"+host+"/w/api.php?action=query&list=search&format=json&srlimit=15&srnamespace=0&srsearch="+java.net.URLEncoder.encode(query,"UTF-8"))
  val arr=data.optJSONObject("query")?.optJSONArray("search") ?: JSONArray()
  return List(arr.length()){i->val o=arr.getJSONObject(i);OnlineBook(o.optString("title"),"Wikisource",android.text.Html.fromHtml(o.optString("snippet"),0).toString(),"https://"+host+"/?curid="+o.optLong("pageid"),"","","")}
 }
 private fun archiveBooks(query:String):List<OnlineBook>{
  val terms=query.trim().replace(Regex("[^\\p{L}\\p{N} ._-]")," ").take(100)
  val q=java.net.URLEncoder.encode("mediatype:texts AND collection:opensource AND ("+terms+")","UTF-8")
  val arr=getJson("https://archive.org/advancedsearch.php?q="+q+"&fl%5B%5D=identifier&fl%5B%5D=title&fl%5B%5D=creator&fl%5B%5D=year&rows=15&output=json").optJSONObject("response")?.optJSONArray("docs")?:JSONArray()
  return (0 until arr.length()).mapNotNull{i->val o=arr.optJSONObject(i)?:return@mapNotNull null;val id=o.optString("identifier");if(!id.matches(Regex("[a-zA-Z0-9._-]+")))null else OnlineBook(o.optString("title"),o.optString("creator"),"Internet Archive • check access and rights at source","https://archive.org/details/"+id,"https://archive.org/services/img/"+id,"",o.optString("year"))}
 }
 @Composable private fun OnlineBooks(arabic:Boolean,opacity:Float,library:File,downloads:BookDownloads,onDownloaded:()->Unit) {
  var query by remember { mutableStateOf("science") }
  var submitted by remember { mutableStateOf(query) }
  var mode by remember { mutableIntStateOf(0) }
  var revision by remember { mutableIntStateOf(0) }
  var loading by remember { mutableStateOf(false) }
  var error by remember { mutableStateOf(false) }
  var results by remember { mutableStateOf(emptyList<OnlineBook>()) }
  var selected by remember { mutableStateOf<OnlineBook?>(null) }
  var downloading by remember { mutableStateOf(false) }
  var downloadProgress by remember { mutableFloatStateOf(-1f) }
  var status by remember { mutableStateOf("") }
  val scope=rememberCoroutineScope()
  LaunchedEffect(submitted,mode,revision) {
   loading=true;error=false;results=emptyList()
   try { results=withContext(Dispatchers.IO){if(mode==1) freeBooks(submitted) else if(mode==3) wikiBooks(submitted,arabic) else if(mode==4) openLibrary(submitted,false) else if(mode==5) onlineSearch(submitted,false) else if(mode==6) archiveBooks(submitted) else { val primary=try { onlineSearch(submitted,mode==2) } catch(e:Exception){emptyList()};if(primary.isNotEmpty()) primary else openLibrary(submitted,mode==2) }} }
   catch(e:kotlinx.coroutines.CancellationException){throw e} catch(e:Exception){error=true} finally {loading=false}
  }
  Text(if(arabic) "اكتشف كتباً من الإنترنت" else "Discover books online",style=MaterialTheme.typography.titleLarge)
  OutlinedTextField(query,{query=it},modifier=Modifier.fillMaxWidth(),singleLine=true,label={Text(if(arabic) "المجال أو اسم الكتاب" else "Topic or title")})
  Button(onClick={submitted=query.trim().ifEmpty{"science"};revision++}){Text(if(arabic) "بحث" else "Search")}
  Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)) { (if(arabic) listOf("اقتراحات","Gutenberg","الأحدث","ويكي مصدر","Open Library","Google Books","Internet Archive") else listOf("Suggested","Gutenberg","Latest","Wikisource","Open Library","Google Books","Internet Archive")).forEachIndexed { i,label -> FilterChip(selected=mode==i,onClick={mode=i},label={Text(label)}) } }
  if(loading) LinearProgressIndicator(Modifier.fillMaxWidth())
  if(error) TextButton(onClick={revision++}){Text(if(arabic) "تعذر الاتصال • إعادة المحاولة" else "Connection failed • Retry")}
  if(!loading && !error && results.isEmpty()) Text(if(arabic) "لا توجد نتائج" else "No results")
  LazyRow(horizontalArrangement=Arrangement.spacedBy(10.dp)) { items(results) { book ->
   Card(onClick={selected=book;status=""},modifier=Modifier.width(155.dp),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surfaceVariant.copy(alpha=opacity))) {
    Column(Modifier.padding(8.dp)) {
     val cover by produceState<Bitmap?>(null,book.cover) { if(book.cover.startsWith("https://")) value=withContext(Dispatchers.IO){try { val c=java.net.URL(book.cover).openConnection();c.connectTimeout=8000;c.readTimeout=8000;c.getInputStream().use { android.graphics.BitmapFactory.decodeStream(it) } } catch(e:Exception){null}} }
     Box(Modifier.fillMaxWidth().height(150.dp).background(MaterialTheme.colorScheme.primaryContainer),contentAlignment=Alignment.Center){if(cover!=null) Image(cover!!.asImageBitmap(),book.title,Modifier.fillMaxSize(),contentScale=ContentScale.Fit) else Text("BOOK")}
     Text(book.title,maxLines=2);Text(book.author,maxLines=1,style=MaterialTheme.typography.bodySmall);Text(book.date,style=MaterialTheme.typography.bodySmall);Text(book.description,maxLines=3,style=MaterialTheme.typography.bodySmall)
    }
   }
  } }
  selected?.let { book -> AlertDialog(onDismissRequest={if(!downloading)selected=null},title={Text(book.title)},text={Column(Modifier.heightIn(max=360.dp).verticalScroll(rememberScrollState())){Text(book.author);Text(book.date);Text(book.description.ifBlank { if(arabic) "لا يتوفر وصف من المصدر" else "No description available" });Text(status);if(downloading){if(downloadProgress<0f)LinearProgressIndicator()else{LinearProgressIndicator(progress={downloadProgress});Text((downloadProgress*100).toInt().toString()+"%")}}}},confirmButton={Column {
   if(book.download.startsWith("https://")) TextButton(onClick={status=try{downloads.enqueue(book.title,book.download);if(arabic)"أضيف إلى مدير التنزيلات" else "Added to downloads"}catch(e:Exception){if(arabic)"تعذر بدء التنزيل" else "Unable to start download"}}){Text(if(arabic)"تحميل في الخلفية" else "Download in background")}
   TextButton(onClick={query=book.author.ifBlank{book.title};submitted=query;revision++;selected=null}){Text(if(arabic)"كتب مشابهة" else "Similar books")}
   TextButton(onClick={try { if(book.url.startsWith("https://")) startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(book.url))) } catch(e:Exception){} }){Text(if(arabic) "المصدر" else "Source")}
  }},dismissButton={TextButton(enabled=!downloading,onClick={selected=null}){Text(if(arabic) "إغلاق" else "Close")}}) }
 }
 private fun orderBooks(books:List<BookEntry>,sort:Int,desc:Boolean):List<BookEntry>{val ordered=when(sort){1->books.sortedBy{it.modified};2->books.sortedBy{it.size};else->books.sortedBy{it.name.lowercase()}};return if(desc)ordered.asReversed() else ordered}
 @Composable private fun SortChoice(arabic:Boolean,sort:Int,change:(Int)->Unit){var open by remember{mutableStateOf(false)};val labels=if(arabic)listOf("الاسم","التاريخ","الحجم")else listOf("Name","Date","Size");Box{TextButton(onClick={open=true}){Text(labels[sort.coerceIn(0,2)])};DropdownMenu(open,{open=false}){labels.forEachIndexed{i,label->DropdownMenuItem(text={Text(label)},onClick={change(i);open=false})}}}}
 private data class BookEntry(val path:String,val name:String,val size:Long,val modified:Long)
 private data class Shelf(val id:String,val name:String,val paths:List<String>)
 private fun loadShelves(raw:String):List<Shelf> = try { val a=JSONArray(raw); List(a.length()) { i -> val o=a.getJSONObject(i);val p=o.getJSONArray("paths");Shelf(o.getString("id"),o.getString("name"),List(p.length()){p.getString(it)}) } } catch(e:Exception){emptyList()}
 @OptIn(ExperimentalFoundationApi::class)
 @Composable private fun BookTile(book:BookEntry,grid:Boolean,opacity:Float,modifier:Modifier,onLong:()->Unit,onClick:()->Unit) {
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
 private fun pdfPage(path:String,index:Int,width:Int):Pair<Bitmap?,Int> = try {
  ParcelFileDescriptor.open(File(path),ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use { pdf ->
   if(pdf.pageCount==0) null to 0 else if(width<=32) null to pdf.pageCount else pdf.openPage(index.coerceIn(0,pdf.pageCount-1)).use { page ->
    val ratio=page.height.toDouble()/page.width.coerceAtLeast(1);val w=minOf(width,(3600/ratio).toInt().coerceAtLeast(1));val h=(w*ratio).toInt().coerceIn(1,3600)
    val bmp=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);bmp.eraseColor(android.graphics.Color.WHITE);page.render(bmp,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);bmp to pdf.pageCount
   }
  } }
 } catch(e:Exception){null to 0}
 private fun epubCover(path:String):Bitmap? = try { java.util.zip.ZipFile(path).use { zip -> val entry=zip.entries().asSequence().firstOrNull { !it.isDirectory && it.name.contains("cover",true) && it.name.substringAfterLast('.').lowercase() in setOf("jpg","jpeg","png","webp") && it.size in 1..10000000 }; if(entry==null) null else zip.getInputStream(entry).use { android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize=4 }) } } } catch(e:Exception){null}
 @Composable
 private fun ExternalBookButton(book: BookEntry, arabic: Boolean) {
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
      startActivity(ExternalBook.viewIntent(uri, book.name))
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

 private data class ReaderContent(
  val text: String,
  val problem: PalmBook.Problem? = null,
  val epubIndex: EpubTextIndex? = null
 )

 private fun readerProblem(problem: PalmBook.Problem?, arabic: Boolean): String = when (problem) {
  PalmBook.Problem.KF8 ->
   if (arabic) "هذا الكتاب يستخدم AZW3/KF8؛ افتحه بقارئ يدعم هذه الصيغة."
   else "This book uses AZW3/KF8. Open it with a compatible reader."
  PalmBook.Problem.HUFF_CDIC ->
   if (arabic) "الكتاب يستخدم ضغط HUFF/CDIC غير المدعوم داخل أقلام."
   else "This book uses HUFF/CDIC compression, which AQLAM does not support."
  PalmBook.Problem.ENCRYPTED ->
   if (arabic) "الكتاب محمي. افتحه بتطبيق مزوّد الكتاب باستخدام الحساب المخوّل."
   else "The book is protected. Open it in the provider's app with the authorized account."
  PalmBook.Problem.COMPRESSION ->
   if (arabic) "الكتاب يستخدم نوع ضغط غير مدعوم." else "This book uses unsupported compression."
  PalmBook.Problem.MALFORMED ->
   if (arabic) "بنية ملف MOBI غير صالحة أو الملف ناقص." else "The MOBI file is malformed or incomplete."
  PalmBook.Problem.EMPTY ->
   if (arabic) "لم يعثر أقلام على نص قابل للقراءة." else "No readable text was found."
  PalmBook.Problem.IO ->
   if (arabic) "تعذّر الوصول إلى الملف. تحقّق من موقعه وصلاحية الوصول."
   else "The file could not be accessed. Check its location and permissions."
  else ->
   if (arabic) "تعذر قراءة الملف: قد يكون تالفاً أو محمياً أو غير مدعوم."
   else "Cannot read this file: it may be damaged, protected, or unsupported."
 }

 @Composable private fun ReaderScreen(book:BookEntry,arabic:Boolean,close:()->Unit) {
  val readerLabels = aqlamResources(arabic)
  val stats=getSharedPreferences("reading_stats",MODE_PRIVATE)
  var lastInteraction by remember(book.path) { mutableStateOf<Long?>(null) }
  fun recordInteraction() {
   lastInteraction = android.os.SystemClock.elapsedRealtime()
  }
  DisposableEffect(book.path) {
   val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
    if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) lastInteraction = null
   }
   lifecycle.addObserver(observer)
   onDispose { lifecycle.removeObserver(observer) }
  }
  LaunchedEffect(book.path) {
   while (true) {
    kotlinx.coroutines.delay(60000)
    val resumed = lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
    if (resumed && StageOneLogic.recentlyActive(android.os.SystemClock.elapsedRealtime(), lastInteraction)) {
     val day = java.time.LocalDate.now().toString()
     stats.edit().putInt(day, stats.getInt(day, 0) + 1).apply()
     ReadingWidget.refresh(this@MainActivity)
    }
   }
  }
  val prefs=getSharedPreferences("reading",MODE_PRIVATE)
  var page by remember(book.path){mutableIntStateOf(prefs.getInt(book.path,0).coerceAtLeast(0))}
  val rarComic=book.name.endsWith(".cbr",true)
  val comic=book.name.endsWith(".cbz",true)||rarComic
  val pdf=book.name.endsWith(".pdf",true)||comic
  fun render(index:Int,width:Int):Pair<Bitmap?,Int>{val key=book.path+":"+book.modified+":"+index+":"+width;val cached=readerPages.get(key);if(cached!=null)return cached.bitmap to cached.count;val result=if(rarComic)RarComic.page(book.path,index,width)else if(comic)ReaderExtras.comicPage(book.path,index,width)else pdfPage(book.path,index,width);result.first?.let{readerPages.put(key,CachedPage(it,result.second))};return result}
  var vertical by remember { mutableStateOf(prefs.getBoolean("vertical",false)) }
  var effect by remember { mutableIntStateOf(prefs.getInt("effect",1).coerceIn(0,4)) }
  var fontSize by remember { mutableFloatStateOf(prefs.getFloat("readerFont",18f)) }
  var spacing by remember { mutableFloatStateOf(prefs.getFloat("readerSpacing",1.5f)) }
  var margin by remember { mutableFloatStateOf(prefs.getFloat("readerMargin",12f)) }
  var paper by remember { mutableIntStateOf(prefs.getInt("readerPaper",0)) }
  var readerSettings by remember { mutableStateOf(false) }
  var controls by remember(book.path){mutableStateOf(false)}
  var landscape by remember(book.path){mutableStateOf(prefs.getBoolean("landscape",false))}
  var brightness by remember{mutableFloatStateOf(prefs.getFloat("brightness",-1f))}
  var warmth by remember{mutableFloatStateOf(prefs.getFloat("warmth",0f))}
  var toolOpacity by remember{mutableFloatStateOf(prefs.getFloat("toolOpacity",.95f))}
  var toolSize by remember{mutableFloatStateOf(prefs.getFloat("toolSize",10f))}
  var continuous by remember{mutableStateOf(prefs.getBoolean("continuous",false))}
  var selectionMode by remember{mutableStateOf(false)}
  var richEpub by remember{mutableStateOf(false)}
  val epub=book.name.endsWith(".epub",true)
  var epubLocation by remember(book.path) {
   mutableStateOf(if (epub) readEpubLocation(prefs, book.path) else null)
  }
  var epubJump by remember(book.path) { mutableStateOf<Int?>(null) }
  var textAnchor by remember(book.path) { mutableStateOf(readTextOffset(prefs, book.path)) }
  fun setEpubLocation(location: EpubLocation) {
   if (location != epubLocation) {
    epubLocation = location
    writeEpubLocation(prefs, book.path, location)
   }
  }
  val speaker = remember(book.path) { if (pdf) null else ReaderSpeech(this@MainActivity) }
  var speechProblem by remember(book.path) { mutableStateOf<SpeechProblem?>(null) }
  DisposableEffect(speaker) {
   val observer = LifecycleEventObserver { _, event ->
    if (event == Lifecycle.Event.ON_PAUSE) speaker?.stop()
   }
   lifecycle.addObserver(observer)
   onDispose {
    lifecycle.removeObserver(observer)
    speaker?.close()
   }
  }
  LaunchedEffect(richEpub) { if (richEpub) speaker?.stop() }
  if (speechProblem != null) {
   val missingLanguage = speechProblem == SpeechProblem.UNAVAILABLE_LANGUAGE
   val message = when {
    arabic && missingLanguage -> "لغة هذا النص غير مثبتة للقراءة الصوتية. أضف صوتها من إعدادات الهاتف."
    missingLanguage -> "Install a voice for this text’s language in your phone’s text-to-speech settings."
    arabic -> "تعذّر تشغيل القراءة الصوتية. تحقّق من محرك تحويل النص إلى كلام في إعدادات الهاتف."
    else -> "Could not start reading aloud. Check the text-to-speech engine in your phone’s settings."
   }
   AlertDialog(
    onDismissRequest = { speechProblem = null },
    title = { Text(readerLabels.getString(R.string.local_reader_read_aloud)) },
    text = { Text(message) },
    confirmButton = {
     TextButton(onClick = { speechProblem = null }) { Text(readerLabels.getString(R.string.local_reader_ok)) }
    }
   )
  }
  DisposableEffect(Unit){val old=window.attributes.screenBrightness;onDispose{window.attributes=window.attributes.apply{screenBrightness=old}}}
  LaunchedEffect(brightness){window.attributes=window.attributes.apply{screenBrightness=brightness}}
  val controller=remember{WindowCompat.getInsetsController(window,window.decorView)}
  DisposableEffect(book.path){
   val prior=requestedOrientation
   controller.systemBarsBehavior=WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
   controller.hide(WindowInsetsCompat.Type.systemBars())
   onDispose{requestedOrientation=prior;controller.show(WindowInsetsCompat.Type.systemBars())}
  }
  LaunchedEffect(landscape){requestedOrientation=if(landscape)android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED}
  BackHandler { close() }
  var dual by remember{mutableStateOf(prefs.getBoolean("spreadExplicit",false))}
  var readerFamily by remember{mutableIntStateOf(prefs.getInt("readerFamily",4).coerceIn(0,5))}
  val paperColor=when(paper){1->Color(0xFFF5E8CD);2->Color(0xFF16191D);3->Color(0xFFDFE9D9);else->MaterialTheme.colorScheme.surface}
  val preferredInk = when (paper) {
   1, 3 -> Color(0xFF302C24)
   2 -> Color(0xFFD5D0C4)
   else -> MaterialTheme.colorScheme.onSurface
  }
  val inkColor = aqlamReadableColor(preferredInk, paperColor)
  if (readerSettings) {
   AlertDialog(
    onDismissRequest = { readerSettings = false },
    title = { Text(readerLabels.getString(R.string.settings_reader_preferences)) },
    text = {
     Column(Modifier.verticalScroll(rememberScrollState())) {
      ReaderPreferencesPanel(arabic, prefs, showImageControls = pdf) {
       fontSize = prefs.getFloat("readerFont", 18f)
       spacing = prefs.getFloat("readerSpacing", 1.5f)
       margin = prefs.getFloat("readerMargin", 12f)
       brightness = prefs.getFloat("brightness", -1f)
       warmth = prefs.getFloat("warmth", 0f)
       toolOpacity = prefs.getFloat("toolOpacity", .95f)
       toolSize = prefs.getFloat("toolSize", 10f)
       continuous = prefs.getBoolean("continuous", false)
       dual = prefs.getBoolean("spreadExplicit", false)
       vertical = prefs.getBoolean("vertical", false)
       readerFamily = prefs.getInt("readerFamily", 4).coerceIn(0, 5)
       paper = prefs.getInt("readerPaper", 0).coerceIn(0, 3)
      }
     }
    },
    confirmButton = {
     TextButton(onClick = { readerSettings = false }) {
      Text(readerLabels.getString(R.string.reader_settings_done))
     }
    },
   )
  }
  var retry by remember(book.path){mutableIntStateOf(0)}
  val count by produceState(-1,book.path,retry) { value=-1;value=if(pdf)withContext(Dispatchers.IO){render(0,32).second}else 0 }
  val readerContent by produceState<ReaderContent?>(null, book.path, retry) {
   if (!pdf) {
    value = null
    value = withContext(Dispatchers.IO) {
     try {
      val file = File(book.path)
      if (epub) {
       val index = LargeText.readEpub(file)
       ReaderContent(index.text, epubIndex = index)
      } else if (formatOf(book) in BookFormats.palm) {
       when (val result = PalmBook.readResult(file, 1_000_000)) {
        is PalmBook.Result.Text -> ReaderContent(result.text)
        is PalmBook.Result.Failure -> ReaderContent("", result.problem)
       }
      } else {
       ReaderContent(LargeText.read(file))
      }
     } catch (error: kotlinx.coroutines.CancellationException) {
      throw error
     } catch (error: Exception) {
      android.util.Log.w("AQLAM", "Could not read book text", error)
      localErrors.record(AqlamErrorEvent.READER, error)
      ReaderContent("")
     }
    }
   }
  }
  val content = readerContent?.text
  val epubIndex = readerContent?.epubIndex
  if (richEpub) {
   val fallback = if (prefs.contains(book.path) && !prefs.contains("epubChapter:" + book.path)) {
    epubIndex?.locationAt(textAnchor ?: oldTextOffset(page, content.orEmpty().length))
   } else null
   EpubRichDialog(
    book.path,
    arabic,
    onTextMode = {
     epubJump = epubLocation?.let { epubIndex?.absoluteAt(it) }
     richEpub = false
    },
    onInteraction = { recordInteraction() },
    startLocation = epubLocation ?: fallback,
    onLocation = ::setEpubLocation,
    close = close
   )
  }
  BoxWithConstraints(Modifier.fillMaxSize().background(paperColor).pointerInput(book.path) {
   awaitPointerEventScope {
    while (true) {
     val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
     if (event.changes.any { it.pressed }) recordInteraction()
    }
   }
  }) {
   val useSpread = !vertical && dual && (maxWidth > maxHeight || maxWidth >= 720.dp)
   val textStyle = MaterialTheme.typography.bodyLarge.copy(
    fontSize = fontSize.sp,
    lineHeight = (fontSize * spacing).sp,
    fontFamily = family(readerFamily)
   )
   val pageWidth = if (useSpread) (maxWidth - 8.dp) / 2 else maxWidth
   val viewportDensity = LocalDensity.current
   val paddedWidth = with(viewportDensity) {
    (pageWidth.roundToPx() - margin.dp.roundToPx() * 2 - 1).coerceAtLeast(1)
   }
   val paddedHeight = with(viewportDensity) {
    (maxHeight.roundToPx() - margin.dp.roundToPx() * 2 - 1).coerceAtLeast(1)
   }
   val measurer = rememberTextMeasurer(cacheSize = 0)
   var pagination by remember(content, epubIndex, paddedWidth, paddedHeight, textStyle, measurer) {
    mutableStateOf<TextPagination?>(null)
   }
   var paginationError by remember(content, paddedWidth, paddedHeight, textStyle, retry) {
    mutableStateOf(false)
   }
   LaunchedEffect(content, epubIndex, paddedWidth, paddedHeight, textStyle, measurer, retry) {
    if (!pdf && !content.isNullOrBlank()) {
     try {
      pagination = paginateReaderText(content, epubIndex, measurer, textStyle, paddedWidth, paddedHeight)
     } catch (error: kotlinx.coroutines.CancellationException) {
      throw error
     } catch (error: Exception) {
      android.util.Log.w("AQLAM", "Could not lay out reader pages", error)
      paginationError = true
     }
    }
   }
   if((pdf&&count<0)||(!pdf&&content==null))Column(Modifier.align(Alignment.Center),horizontalAlignment=Alignment.CenterHorizontally){CircularProgressIndicator();Text(readerLabels.getString(R.string.local_reader_opening_book));TextButton(onClick=close){Text(readerLabels.getString(R.string.local_reader_back))}}
   else if ((pdf && count == 0) || (!pdf && content.isNullOrBlank())) {
    Column(Modifier.align(Alignment.Center).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
     Text(readerProblem(readerContent?.problem, arabic))
     ExternalBookButton(book, arabic)
     Row {
      TextButton(onClick = { retry++ }) { Text(readerLabels.getString(R.string.local_reader_retry)) }
      TextButton(onClick = close) { Text(readerLabels.getString(R.string.local_reader_back)) }
     }
     if (epub) TextButton(onClick = { richEpub = true }) { Text("EPUB") }
    }
   }
   else if (!pdf && pagination == null) {
    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
     if (paginationError) {
      Text(readerLabels.getString(R.string.local_reader_could_not_lay_out_the_book))
      TextButton(onClick = { retry++ }) { Text(readerLabels.getString(R.string.local_reader_retry)) }
     } else {
      CircularProgressIndicator()
      Text(readerLabels.getString(R.string.local_reader_laying_out_pages))
     }
     TextButton(onClick = close) { Text(readerLabels.getString(R.string.local_reader_back)) }
    }
   }
   else key(pagination) {
    val layout = pagination
    val text = content.orEmpty()
    val chunks = remember(layout, text) {
     layout?.starts?.mapIndexed { index, offset -> text.substring(offset, layout.end(index)) } ?: listOf("")
    }
    val total = if (pdf) count else chunks.size
    val initialOffset = remember {
     textAnchor ?: epubLocation?.let { epubIndex?.absoluteAt(it) } ?: oldTextOffset(page, text.length)
    }
    val initialPage = layout?.pageAt(initialOffset) ?: page
    val state = rememberPagerState(initialPage = initialPage.coerceIn(0, total - 1)) { total }
    val continuousList = rememberLazyListState(initialFirstVisibleItemIndex = page.coerceIn(0, total - 1))
    val useContinuous = pdf && continuous
    LaunchedEffect(useContinuous, total) {
     if (useContinuous) {
      continuousList.scrollToItem(state.currentPage.coerceIn(0, total - 1))
      snapshotFlow { continuousList.firstVisibleItemIndex }.distinctUntilChanged().collect { index ->
       if (state.currentPage != index) state.scrollToPage(index.coerceIn(0, total - 1))
      }
     }
    }
    fun persistPosition(index: Int, absolute: Int? = null) {
     val edit = prefs.edit().putInt(book.path, index).putInt("total:" + book.path, total)
     if (absolute != null) {
      val anchor = absolute.coerceIn(0, (text.length - 1).coerceAtLeast(0))
      textAnchor = anchor
      edit.putInt("textOffset:" + book.path, anchor)
      epubIndex?.locationAt(anchor)?.let(::setEpubLocation)
     }
     page = index
     edit.apply()
    }
    suspend fun jump(index: Int, exactOffset: Int? = null) {
     val target = index.coerceIn(0, total - 1)
     if (useContinuous) continuousList.scrollToItem(target)
     state.scrollToPage(target)
     persistPosition(target, exactOffset ?: layout?.starts?.get(target))
    }
    LaunchedEffect(epubJump, layout) {
     val target = epubJump ?: return@LaunchedEffect
     if (layout != null) jump(layout.pageAt(target), target)
     epubJump = null
    }
    var lastSettled by remember(state) { mutableIntStateOf(-1) }
    LaunchedEffect(state.settledPage, total) {
     val settled = state.settledPage.coerceIn(0, total - 1)
     if (richEpub || epubJump != null) return@LaunchedEffect
     val saved = textAnchor ?: initialOffset
     val offset = layout?.let {
      if (it.pageAt(saved) == settled) saved else it.starts[settled]
     }
     if (lastSettled >= 0 && lastSettled != settled) recordInteraction()
     lastSettled = settled
     persistPosition(settled, offset)
    }
    DisposableEffect(state, total) {
     onDispose {
      if (pdf) {
       val visible = state.settledPage.coerceIn(0, total - 1)
       prefs.edit().putInt(book.path, visible).putInt("total:" + book.path, total).apply()
      }
     }
    }
    var zoom by remember(state.currentPage) { mutableFloatStateOf(1f) }
    var invertPdf by remember { mutableStateOf(prefs.getBoolean("invertPdf", false)) }
    var pan by remember(state.currentPage) { mutableStateOf(Offset.Zero) }
    val markKey = (if (pdf) "marks:" else "textPageMarks:") + book.path
    fun loadMarks(): Set<PageMark> {
     val fallback = prefs.getInt("markColor", 0).coerceIn(0, 3)
     return if (pdf) readReaderMarks(prefs, markKey, fallback)
     else readTextMarks(prefs, book.path, text.length, fallback)
    }
    var markers by remember(book.path, text) { mutableStateOf(emptySet<PageMark>()) }
    fun persistMarks() {
     val edit = prefs.edit()
     writeReaderMarks(edit, markKey, markers)
     edit.apply()
    }
    LaunchedEffect(book.path, text) {
     markers = loadMarks()
     if (pdf) persistMarks()
    }
    fun markedPage(mark: PageMark): Int = layout?.pageAt(mark.page) ?: mark.page
    var markMode by remember { mutableStateOf(false) }
    val readerScope=rememberCoroutineScope()
    var searchOpen by remember { mutableStateOf(false) }
    var toolsOpen by remember{mutableStateOf(false)}
    
    var highlight by remember(book.path){mutableStateOf("")}
    var highlights by remember(book.path){mutableStateOf(ReaderExtras.highlights(prefs,book.path))}
    var passages by remember(book.path){mutableStateOf(PassageStore.load(prefs,book.path))}
    LaunchedEffect(book.path, text) {
     if (!pdf) {
      val migrated = PassageStore.migrateLegacy(text, passages)
      if (migrated != passages) {
       passages = migrated
       PassageStore.save(prefs, book.path, migrated)
      }
     }
    }
    var annotationOpen by remember{mutableStateOf(false)}
    var highlightOpen by remember{mutableStateOf(false)}
    var query by remember { mutableStateOf("") }
    var noteOpen by remember { mutableStateOf(false) }
    val notePrefix = (if (pdf) "note:" else "textNote:") + book.path + ":"
    var notes by remember(book.path, text) { mutableStateOf(emptyMap<Int, String>()) }
    LaunchedEffect(book.path, text) {
     notes = if (pdf) prefs.all.mapNotNull { (key, value) ->
      val index = if (key.startsWith(notePrefix)) key.removePrefix(notePrefix).toIntOrNull() else null
      if (index != null && value is String) index to value else null
     }.toMap() else readTextNotes(prefs, book.path, text.length)
    }
    val speechRange = speaker?.active?.collectAsState()?.value
    var speechPage by remember(state) { mutableIntStateOf(-1) }
    LaunchedEffect(state.currentPage) {
     if (state.currentPage != speechPage) speaker?.stop()
    }
    DisposableEffect(state) { onDispose { speaker?.stop() } }
    var markColor by remember { mutableIntStateOf(prefs.getInt("markColor",0).coerceIn(0,3)) }
    val markColors=listOf(Color(0xFFFFC04D),Color(0xFF70D6B4),Color(0xFFFF8CB4),Color(0xFF70B9FF))
    
    if(toolsOpen) BookTools(arabic,book.name,chunks[state.currentPage.coerceIn(0,chunks.lastIndex)],{toolsOpen=false})
    if(highlightOpen)AlertDialog(onDismissRequest={highlightOpen=false},title={Text(readerLabels.getString(R.string.local_reader_highlight_phrase))},text={Column{
     OutlinedTextField(highlight,{highlight=it})
     TextButton(onClick={val clip=getSystemService(android.content.ClipboardManager::class.java).primaryClip;highlight=clip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString().orEmpty().take(500)}){Text(readerLabels.getString(R.string.local_reader_use_copied_text))}
     Row{markColors.forEachIndexed{i,c->FilterChip(markColor==i,{markColor=i},{Box(Modifier.size(18.dp).background(c,RoundedCornerShape(4.dp)))})}}
    }},confirmButton={TextButton(enabled=highlight.isNotBlank(),onClick={highlights=highlights+(highlight.trim().take(500) to markColor);ReaderExtras.saveHighlights(prefs,book.path,highlights);highlight="";highlightOpen=false}){Text(readerLabels.getString(R.string.local_reader_save))}})
    if(annotationOpen)AlertDialog(onDismissRequest={annotationOpen=false},title={Text(readerLabels.getString(R.string.local_reader_annotations))},text={LazyColumn(Modifier.heightIn(max=380.dp)){
     items(passages) { entry ->
      val absolute = if (pdf) null else PassageStore.verifiedAbsoluteStart(text, entry)
      val target = absolute?.let { layout?.pageAt(it) } ?: entry.page.takeIf { pdf }
      Row(verticalAlignment = Alignment.CenterVertically) {
       TextButton(
        enabled = target != null,
        onClick = {
         annotationOpen = false
         if (target != null) readerScope.launch { jump(target, absolute) }
        },
        modifier = Modifier.weight(1f)
       ) {
        Text(entry.quote, color = markColors[entry.color.coerceIn(0, 3)], maxLines = 3)
       }
       TextButton(onClick = {
        passages = passages.filterNot { it.id == entry.id }
        PassageStore.save(prefs, book.path, passages)
       }) {
        Icon(painterResource(R.drawable.ic_aqlam_close), readerLabels.getString(R.string.action_remove_annotation))
       }
      }
     }
     items(highlights.entries.toList()) { entry ->
      Row(verticalAlignment = Alignment.CenterVertically) {
       Text(entry.key, Modifier.weight(1f), color = markColors[entry.value.coerceIn(0, 3)])
       TextButton(onClick = {
        highlights = highlights - entry.key
        ReaderExtras.saveHighlights(prefs, book.path, highlights)
       }) {
        Icon(painterResource(R.drawable.ic_aqlam_close), readerLabels.getString(R.string.action_remove_annotation))
       }
      }
     }
     items(markers.toList()) { mark ->
      val target = markedPage(mark)
      TextButton(onClick = {
       readerScope.launch { jump(target, mark.page.takeUnless { pdf }) }
       annotationOpen = false
      }) {
       Text((readerLabels.getString(R.string.local_reader_bookmark)) + (target + 1))
      }
     }
     items(notes.entries.toList()) { (offset, value) ->
      val target = layout?.pageAt(offset) ?: offset
      TextButton(onClick = {
       readerScope.launch { jump(target, offset.takeUnless { pdf }) }
       annotationOpen = false
      }) { Text("${target + 1} • $value") }
     }
    }},confirmButton={TextButton(onClick={annotationOpen=false}){Text(readerLabels.getString(R.string.local_reader_close))}})
    val pdfMatches by produceState<List<Int>?>(null,query,searchOpen,book.path){value=null;if(pdf&&!comic&&searchOpen&&query.isNotBlank()&&Build.VERSION.SDK_INT>=35){kotlinx.coroutines.delay(350);value=withContext(Dispatchers.IO){ReaderExtras.pdfMatches(book.path,query)}}else value=emptyList()}

    if(searchOpen)AlertDialog(onDismissRequest={searchOpen=false},title={Text(readerLabels.getString(R.string.local_reader_search_book))},text={Column{
     OutlinedTextField(query,{query=it},singleLine=true,label={Text(readerLabels.getString(R.string.local_reader_search_term))})
     val matches = if (pdf) pdfMatches.orEmpty() else remember(query, layout, text) {
      layout?.matchingPages(text, query).orEmpty()
     }
     if (pdf && Build.VERSION.SDK_INT < 35) {
      Text(readerLabels.getString(R.string.local_reader_pdf_search_requires_android_15))
     }
     if (pdf && pdfMatches == null && query.isNotBlank()) LinearProgressIndicator(Modifier.fillMaxWidth())
     if (query.isNotBlank() && matches.isEmpty() && (!pdf || pdfMatches != null)) {
      Text(readerLabels.getString(R.string.local_reader_no_matches))
     }
     LazyColumn(Modifier.heightIn(max = 280.dp)) {
      items(matches) { index ->
       TextButton(onClick = {
        searchOpen = false
        readerScope.launch { jump(index) }
       }) { Text("${index + 1}: " + if (pdf) "" else chunks[index].take(100)) }
      }
     }
    }},confirmButton={TextButton(onClick={searchOpen=false}){Text(readerLabels.getString(R.string.local_reader_close))}})
    if (noteOpen) {
     val current = state.currentPage
     val offset = remember(current) {
      notes.keys.firstOrNull { (layout?.pageAt(it) ?: it) == current } ?: layout?.starts?.get(current) ?: current
     }
     var note by remember(offset) { mutableStateOf(notes[offset].orEmpty()) }
     AlertDialog(
      onDismissRequest = { noteOpen = false },
      title = { Text(readerLabels.getString(R.string.local_reader_page_note)) },
      text = { OutlinedTextField(note, { note = it }) },
      confirmButton = {
       TextButton(onClick = {
        prefs.edit().putString(notePrefix + offset, note).apply()
        notes = notes + (offset to note)
        noteOpen = false
       }) { Text(readerLabels.getString(R.string.local_reader_save)) }
      }
     )
    }
    fun saveMark(index: Int, y: Float, hit: Int?) {
     val position = y.coerceIn(0f, 1f)
     val anchor = if (layout == null) index else layout.starts[index] + (hit ?: 0)
     markers = markers.filterNot { it.page == anchor && it.position == position }.toSet() +
      PageMark(anchor, position, markColor)
     persistMarks()
     markMode = false
    }
    val body: @Composable (Int)->Unit = { index ->
     val offset = if (useContinuous) 0f
      else if (useSpread && state.layoutInfo.visiblePagesInfo.size >= 2) abs(state.currentPageOffsetFraction)
      else abs(state.currentPage - index + state.currentPageOffsetFraction).coerceIn(0f, 1f)
     var textMetrics by remember(index) { mutableStateOf<TextLayoutResult?>(null) }
     val marginPx = with(viewportDensity) { margin.dp.roundToPx() }
     val taps = Modifier.pointerInput(index, markMode, selectionMode, marginPx) {
      if (!selectionMode) detectTapGestures(
       onTap = { tap ->
        if (markMode) {
         val hit = textMetrics?.let {
          it.getLineStart(it.getLineForVerticalPosition((tap.y - marginPx).coerceAtLeast(0f)))
         }
         saveMark(index, tap.y / size.height.coerceAtLeast(1), hit)
         controls = true
        } else controls = !controls
       },
       onDoubleTap = { tap ->
        if (zoom > 1.01f) {
         zoom = 1f
         pan = Offset.Zero
        } else {
         zoom = 2.5f
         pan = (Offset(size.width / 2f, size.height / 2f) - tap) * 1.5f
        }
        controls = false
       }
      )
     }
     Box(Modifier.fillMaxSize().clipToBounds().then(taps).pointerInput(index, selectionMode) {
      if (!selectionMode) awaitEachGesture {
      awaitFirstDown(requireUnconsumed=false)
      var dragging=false
      var accumulated=Offset.Zero
      do{
       val event=awaitPointerEvent()
       val fingers=event.changes.count{it.pressed}
       val delta=event.calculatePan()
       accumulated+=delta
       if(fingers>=2)dragging=true
       else if(zoom>1.01f && accumulated.getDistance()>viewConfiguration.touchSlop)dragging=true
       if(dragging && fingers>0){
        zoom=(zoom*event.calculateZoom()).coerceIn(1f,5f)
        val next=pan+delta
        val xLimit=size.width*(zoom-1f)/2
        val yLimit=size.height*(zoom-1f)/2
        pan=if(zoom<=1.01f)Offset.Zero else Offset(next.x.coerceIn(-xLimit,xLimit),next.y.coerceIn(-yLimit,yLimit))
        event.changes.filter{it.pressed && it.previousPressed && it.position!=it.previousPosition}.forEach{it.consume()}
       }
      }while(event.changes.any{it.pressed})
     }}.graphicsLayer { if(effect==1) alpha=1f-.65f*offset;if(effect==2){scaleX=1f-.15f*offset;scaleY=scaleX};if(effect==3 && offset>.001f){cameraDistance=16f*density;rotationY=(state.currentPage-index+state.currentPageOffsetFraction).coerceIn(-1f,1f)*-65f;alpha=1f-offset*.25f;shadowElevation=offset*24f;transformOrigin=androidx.compose.ui.graphics.TransformOrigin(if(state.currentPage-index+state.currentPageOffsetFraction>0)0f else 1f,.5f)} },contentAlignment=Alignment.Center) {
      Box(Modifier.fillMaxSize().background(paperColor).graphicsLayer { scaleX=zoom;scaleY=zoom;translationX=pan.x;translationY=pan.y }) {
      if(pdf) {
       val quality=if(zoom>1.5f && index==state.currentPage)2200 else 1200
       var pageRetry by remember(index){mutableIntStateOf(0)}
       var failed by remember(index){mutableStateOf(false)}
       val bmp by produceState<Bitmap?>(null,book.path,index,quality,pageRetry){failed=false;if(quality>1200)kotlinx.coroutines.delay(220);val next=withContext(Dispatchers.IO){render(index,quality).first};if(next!=null)value=next else failed=true}
       if(bmp!=null)Image(bmp!!.asImageBitmap(),book.name,Modifier.fillMaxSize(),contentScale=ContentScale.Fit,colorFilter=if(invertPdf)androidx.compose.ui.graphics.ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix(floatArrayOf(-1f,0f,0f,0f,255f,0f,-1f,0f,0f,255f,0f,0f,-1f,0f,255f,0f,0f,0f,1f,0f)))else null)
       else Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){if(failed)Column(horizontalAlignment=Alignment.CenterHorizontally){Text(readerLabels.getString(R.string.local_reader_unable_to_render_page));TextButton(onClick={pageRetry++}){Text(readerLabels.getString(R.string.local_reader_retry))}}else CircularProgressIndicator()}
      }
      else {
       val charStart = requireNotNull(layout).starts[index]
       val styled = remember(chunks[index], highlights, passages, epubIndex, index, charStart) {
        val base = ReaderExtras.annotate(chunks[index], highlights, markColors)
        val annotated = PassageStore.annotate(base, index, passages, markColors, charStart, text)
        epubIndex?.styleHeadingsAt(annotated, charStart) ?: annotated
       }
       val spoken = speechRange.takeIf { index == speechPage }
       val painted = remember(styled, spoken) {
        if (spoken == null || spoken.first < 0 || spoken.last >= styled.length) styled
        else buildAnnotatedString {
         append(styled)
         addStyle(SpanStyle(background = Color(0xFFEDAB3C).copy(alpha = .42f)), spoken.first, spoken.last + 1)
        }
       }
       val inkStyle = textStyle.copy(color = inkColor)
       if (selectionMode) {
        SelectableReadingPage(
         painted, index, inkStyle, margin, arabic, markColors,
         { entry ->
          passages = passages + entry
          PassageStore.save(prefs, book.path, passages)
         },
         { selectionMode = false; controls = true },
         pageStart = charStart
        )
       } else {
        Text(
         painted, Modifier.fillMaxSize().padding(margin.dp),
         style = inkStyle,
         onTextLayout = { textMetrics = it }
        )
       }
      }
      if(effect==4 && !vertical && !useContinuous && zoom<=1.01f && offset>.001f)PaperFoldOverlay(offset,arabic!=((state.currentPage-index+state.currentPageOffsetFraction)>0),paperColor)
      Canvas(Modifier.fillMaxSize()) {
       markers.filter { markedPage(it) == index }.forEach { mark ->
        val metrics = textMetrics
        val y = if (layout != null && metrics != null && !selectionMode) {
         val local = (mark.page - layout.starts[index]).coerceIn(0, chunks[index].lastIndex.coerceAtLeast(0))
         val line = metrics.getLineForOffset(local)
         (marginPx + metrics.getLineBottom(line)).coerceIn(0f, size.height)
        } else mark.position * size.height
        drawLine(markColors[mark.color].copy(alpha = .65f), Offset(0f, y), Offset(size.width, y), 8f)
       }
      }
      }
     }
    }
    val pageDrag = zoom == 1f && !markMode && !selectionMode
    when {
     useContinuous -> LazyColumn(
      Modifier.fillMaxSize(), state = continuousList, userScrollEnabled = zoom <= 1.01f && !markMode
     ) { items(total) { index -> Box(Modifier.fillMaxWidth().height(maxHeight)) { body(index) } } }
     useSpread -> HorizontalPager(
      state, Modifier.fillMaxSize(),
      pageSize = androidx.compose.foundation.pager.PageSize.Fixed(pageWidth),
      pageSpacing = 8.dp,
      userScrollEnabled = pageDrag
     ) { body(it) }
     vertical -> VerticalPager(state, Modifier.fillMaxSize(), userScrollEnabled = pageDrag) { body(it) }
     else -> HorizontalPager(state, Modifier.fillMaxSize(), userScrollEnabled = pageDrag) { body(it) }
    }
    val seekScope=rememberCoroutineScope()
    var previewPage by remember(book.path){mutableStateOf<Int?>(null)}
    var jumpJob by remember(book.path){mutableStateOf<Job?>(null)}
    val displayed=previewPage ?: state.currentPage
    if(warmth>0f)Box(Modifier.matchParentSize().background(Color(0xFFFFA040).copy(alpha=warmth)))
    val toolbarBase=if(pdf){if(invertPdf)Color(0xFF171717)else Color.White}else paperColor
    val toolbarInk = aqlamPaperInk(toolbarBase)
    if(controls)Card(Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.displayCutout).padding(toolSize.dp).fillMaxWidth(),shape=RoundedCornerShape(16.dp),colors=CardDefaults.cardColors(containerColor=toolbarBase.copy(alpha=toolOpacity.coerceIn(.85f,1f)),contentColor=toolbarInk),elevation=CardDefaults.cardElevation(defaultElevation=6.dp)){
     Column(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=4.dp)){
      Row(verticalAlignment=Alignment.CenterVertically){
       IconButton(onClick = close, modifier = Modifier.size(48.dp)) {
        Icon(painterResource(R.drawable.ic_aqlam_arrow_back), readerLabels.getString(R.string.reader_back), tint = toolbarInk)
       }
       Text(displayTitle(book),Modifier.weight(1f),maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis,color=toolbarInk,style=MaterialTheme.typography.titleSmall)
       IconButton(onClick = { controls = false }, modifier = Modifier.size(48.dp)) {
        Icon(
         painterResource(R.drawable.ic_aqlam_close), readerLabels.getString(R.string.reader_hide_controls), tint = toolbarInk,
        )
       }
      }
      HorizontalDivider(color=toolbarInk.copy(alpha=.16f))
      val navigation = buildList {
       add(ReaderToolbarAction(readerLabels.getString(if (landscape) R.string.reader_auto_rotate
        else R.string.reader_landscape), onClick = {
        landscape = !landscape
        prefs.edit().putBoolean("landscape", landscape).apply()
       }))
       add(ReaderToolbarAction(readerLabels.getString(if (dual) R.string.reader_one_page
        else R.string.reader_two_pages), onClick = {
        dual = !dual
        if (dual) vertical = false
        prefs.edit().putBoolean("spreadExplicit", dual).putBoolean("vertical", vertical).apply()
       }))
       add(ReaderToolbarAction(readerLabels.getString(if (vertical) R.string.reader_horizontal_pages
        else R.string.reader_vertical_pages), onClick = {
        vertical = !vertical
        prefs.edit().putBoolean("vertical", vertical).apply()
       }))
       if (epub) add(ReaderToolbarAction(readerLabels.getString(R.string.reader_epub_contents), onClick = {
        richEpub = true
       }))
      }
      val effectNames = listOf(R.string.reader_effect_none, R.string.reader_effect_fade, R.string.reader_effect_scale,
       R.string.reader_effect_3d, R.string.reader_effect_fold)
      val appearance = buildList {
       add(ReaderToolbarAction(readerLabels.getString(R.string.reader_appearance), onClick = { readerSettings = true }))
       add(ReaderToolbarAction(
        readerLabels.getString(R.string.reader_effect_value, readerLabels.getString(effectNames[effect])),
        onClick = {
         effect = (effect + 1) % effectNames.size
         prefs.edit().putInt("effect", effect).apply()
        },
       ))
       if (pdf) add(ReaderToolbarAction(readerLabels.getString(R.string.reader_invert_colors), onClick = {
        invertPdf = !invertPdf
        prefs.edit().putBoolean("invertPdf", invertPdf).apply()
       }))
      }
      val more = buildList {
       add(ReaderToolbarAction(readerLabels.getString(R.string.reader_annotations), onClick = { annotationOpen = true }))
       if (speaker != null) {
        add(ReaderToolbarAction(readerLabels.getString(if (selectionMode) R.string.reader_end_selection
         else R.string.reader_select_text), onClick = { selectionMode = !selectionMode }))
        add(ReaderToolbarAction(readerLabels.getString(R.string.reader_read_aloud), onClick = {
         speechPage = state.currentPage
         speaker.start(chunks[speechPage], arabic) { speechProblem = it }
        }))
        add(ReaderToolbarAction(readerLabels.getString(R.string.reader_stop_reading), onClick = { speaker.stop() }))
        add(ReaderToolbarAction(readerLabels.getString(R.string.reader_tools), onClick = { toolsOpen = true }))
        add(ReaderToolbarAction(readerLabels.getString(R.string.reader_highlight), onClick = { highlightOpen = true }))
       }
       add(ReaderToolbarAction(readerLabels.getString(R.string.reader_note), onClick = { noteOpen = true }))
       val colorNames = listOf(R.string.reader_mark_amber, R.string.reader_mark_mint,
        R.string.reader_mark_pink, R.string.reader_mark_blue)
       add(ReaderToolbarAction(readerLabels.getString(R.string.reader_mark_current, readerLabels.getString(colorNames[markColor])),
        onClick = {
         markColor = (markColor + 1) % markColors.size
         prefs.edit().putInt("markColor", markColor).apply()
        }))
       add(ReaderToolbarAction(readerLabels.getString(R.string.reader_mark_position), onClick = {
        markMode = true
        controls = false
       }))
       add(ReaderToolbarAction(readerLabels.getString(R.string.reader_clear_mark), onClick = {
        markers = markers.filterNot { markedPage(it) == state.currentPage }.toSet()
        persistMarks()
       }))
      }
      ReaderToolbar(
       tint = toolbarInk,
       navigationLabel = readerLabels.getString(R.string.reader_group_navigation),
       appearanceLabel = readerLabels.getString(R.string.reader_group_appearance),
       searchLabel = readerLabels.getString(R.string.reader_group_search),
       moreLabel = readerLabels.getString(R.string.reader_group_more),
       navigation = navigation,
       appearance = appearance,
       more = more,
       onSearch = { searchOpen = true },
       searchEnabled = !comic && (!pdf || Build.VERSION.SDK_INT >= 35),
       menuContainer = toolbarBase,
      )
      HorizontalDivider(color=toolbarInk.copy(alpha=.16f))
      CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
       Slider(value=displayed.toFloat(),onValueChange={previewPage=it.toInt().coerceIn(0,total-1)},onValueChangeFinished={
        val target=previewPage
        if(target!=null){jumpJob?.cancel();jumpJob=seekScope.launch{try{jump(target)}finally{previewPage=null}}}
       },valueRange=0f..(total-1).coerceAtLeast(1).toFloat(),enabled=total>1,modifier=Modifier.fillMaxWidth().height(36.dp),colors=SliderDefaults.colors(thumbColor=toolbarInk,activeTrackColor=toolbarInk,inactiveTrackColor=toolbarInk.copy(alpha=.25f)))
      }
      Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
       Text(readerLabels.getString(R.string.reader_page_progress, displayed + 1, total),
        style = MaterialTheme.typography.labelLarge)
       Text("${((displayed+1)*100.0/total).toInt()}%",style=MaterialTheme.typography.labelLarge)
      }

     }
    }
    if(controls&&previewPage!=null){
     val thumbnail by produceState<Bitmap?>(null,book.path,displayed){value=null;if(pdf){kotlinx.coroutines.delay(120);value=withContext(Dispatchers.IO){render(displayed,180).first}}}
     Card(Modifier.align(Alignment.Center).width(112.dp).height(160.dp),elevation=CardDefaults.cardElevation(defaultElevation=8.dp)){
      Column(Modifier.fillMaxSize().padding(6.dp),horizontalAlignment=Alignment.CenterHorizontally){
       Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){if(pdf){if(thumbnail!=null)Image(thumbnail!!.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Fit)else CircularProgressIndicator(Modifier.size(22.dp))}else Text(chunks[displayed],fontSize=6.sp,lineHeight=8.sp,maxLines=15)}
       Text((readerLabels.getString(R.string.local_reader_page))+(displayed+1))
      }
     }
    }
    if(markMode) Surface(Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.displayCutout).padding(8.dp),shape=RoundedCornerShape(12.dp),color=MaterialTheme.colorScheme.surface){TextButton(onClick={markMode=false;controls=true}){Text(readerLabels.getString(R.string.local_reader_tap_to_mark_cancel))}}
   }
  }
 }
 @Composable
 private fun ReaderPreferencesPanel(
  arabic: Boolean,
  prefs: SharedPreferences,
  showImageControls: Boolean,
  onChanged: () -> Unit = {},
 ) {
  val labels = aqlamResources(arabic)
  var revision by remember(prefs) { mutableIntStateOf(0) }
  val values = remember(prefs, revision) { prefs.all }
  fun write(block: SharedPreferences.Editor.() -> Unit) {
   prefs.edit().apply(block).apply()
   revision++
   onChanged()
  }
  @Composable
  fun amount(key: String, label: Int, default: Float, range: ClosedFloatingPointRange<Float>) {
   val raw = (values[key] as? Float ?: default).takeIf { it.isFinite() } ?: default
   val value = raw.coerceIn(range.start, range.endInclusive)
   val display = if (key == "readerSpacing") ((value * 10).toInt() / 10f).toString() else value.toInt().toString()
   val title = if (key in setOf("readerFont", "readerSpacing", "readerMargin")) {
    labels.getString(label, display)
   } else labels.getString(label)
   Text(title)
   Slider(
    value, { new -> write { putFloat(key, new) } }, valueRange = range,
    modifier = Modifier.semantics { contentDescription = title },
   )
  }
  amount("readerFont", R.string.reader_font_size_value, 18f, 12f..36f)
  amount("readerSpacing", R.string.reader_spacing_value, 1.5f, 1.1f..2.2f)
  amount("readerMargin", R.string.reader_margins_value, 12f, 4f..32f)
  amount("brightness", R.string.reader_screen_brightness, -1f, .05f..1f)
  TextButton(onClick = { write { putFloat("brightness", -1f) } }) {
   Text(labels.getString(R.string.reader_system_brightness))
  }
  amount("warmth", R.string.reader_screen_warmth, 0f, 0f.. .35f)
  amount("toolOpacity", R.string.reader_controls_opacity, .95f, .45f..1f)
  amount("toolSize", R.string.reader_controls_inset, 10f, 4f..28f)
  if (showImageControls) {
   val label = labels.getString(R.string.reader_continuous_images)
   Row(verticalAlignment = Alignment.CenterVertically) {
    Switch(
     values["continuous"] as? Boolean ?: false,
     onCheckedChange = { checked -> write { putBoolean("continuous", checked) } },
     modifier = Modifier.semantics { contentDescription = label },
    )
    Text(label)
   }
  }
  Text(labels.getString(R.string.reader_landscape_pages))
  val spread = values["spreadExplicit"] as? Boolean ?: false
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
   FilterChip(!spread, { write { putBoolean("spreadExplicit", false) } },
    { Text(labels.getString(R.string.reader_one_page)) })
   FilterChip(spread, { write { putBoolean("spreadExplicit", true).putBoolean("vertical", false) } },
    { Text(labels.getString(R.string.reader_two_pages)) })
  }
  val fonts = listOf(R.string.reader_font_system, R.string.reader_font_serif, R.string.reader_font_sans,
   R.string.reader_font_mono, R.string.reader_font_messiri) +
   if (customFamily != null) listOf(R.string.reader_font_imported) else emptyList()
  fonts.forEachIndexed { index, id ->
   val title = labels.getString(id)
   Row(verticalAlignment = Alignment.CenterVertically) {
    RadioButton(
     selected = ((values["readerFamily"] as? Int) ?: 4) == index,
     onClick = { write { putInt("readerFamily", index) } },
     modifier = Modifier.semantics { contentDescription = title },
    )
    Text(title, fontFamily = family(index))
   }
  }
  Text(labels.getString(R.string.reader_paper_color))
  val papers = listOf(R.string.reader_paper_theme, R.string.reader_paper_warm, R.string.reader_paper_night,
   R.string.reader_paper_green)
  papers.forEachIndexed { index, id ->
   val title = labels.getString(id)
   Row(verticalAlignment = Alignment.CenterVertically) {
    RadioButton(
     selected = ((values["readerPaper"] as? Int) ?: 0) == index,
     onClick = { write { putInt("readerPaper", index) } },
     modifier = Modifier.semantics { contentDescription = title },
    )
    Text(title)
   }
  }
  if (showImageControls) Text(labels.getString(R.string.reader_text_only_styles))
 }

 @Composable private fun ReadingReminderSettings(arabic:Boolean){
  val prefs=getSharedPreferences("reading_stats",MODE_PRIVATE)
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
 @Composable private fun ReadingStats(arabic: Boolean, bg: Bitmap?, opacity: Float, openSettings: () -> Unit) {
  val stats=getSharedPreferences("reading_stats",MODE_PRIVATE)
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
 private fun displayTitle(book: BookEntry): String = bookLabels.displayTitle(book.path, book.name)

 private fun bookAuthor(book: BookEntry): String = bookLabels.author(book.path)
 private fun readingStatus(book:BookEntry,recent:List<String>):Int{val p=getSharedPreferences("reading",MODE_PRIVATE);val total=p.getInt("total:"+book.path,0);return if(total>0&&p.getInt(book.path,0)>=total-1)3 else if(book.path in recent)2 else 1}
 private fun coverFile(book:BookEntry)=File(File(filesDir,"covers"),java.security.MessageDigest.getInstance("SHA-256").digest(book.path.toByteArray()).joinToString(""){b->"%02x".format(b)}+".jpg")
 @Composable private fun BookMetadataDialog(book:BookEntry,arabic:Boolean,close:()->Unit){
  val p=getSharedPreferences("mira",MODE_PRIVATE);val scope=rememberCoroutineScope()
  var title by remember{mutableStateOf(displayTitle(book))};var author by remember{mutableStateOf(bookAuthor(book))};var status by remember{mutableStateOf("")}
  val picker=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()){uri->if(uri!=null)scope.launch{val ok=withContext(Dispatchers.IO){try{val opts=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true};contentResolver.openInputStream(uri)?.use{android.graphics.BitmapFactory.decodeStream(it,null,opts)};var sample=1;while(maxOf(opts.outWidth,opts.outHeight)/sample>1000)sample*=2;val bmp=contentResolver.openInputStream(uri)?.use{android.graphics.BitmapFactory.decodeStream(it,null,android.graphics.BitmapFactory.Options().apply{inSampleSize=sample})} ?: return@withContext false;coverFile(book).also{it.parentFile?.mkdirs()}.outputStream().use{bmp.compress(Bitmap.CompressFormat.JPEG,88,it)}}catch(e:Exception){false}};if(ok)metadataRevision++;status=if(ok){if(arabic)"تم تغيير الغلاف" else "Cover changed"}else "Error"}}
  AlertDialog(onDismissRequest=close,title={Text(if(arabic)"بيانات الكتاب" else "Book details")},text={Column{OutlinedTextField(title,{title=it},label={Text(if(arabic)"العنوان" else "Title")});OutlinedTextField(author,{author=it},label={Text(if(arabic)"المؤلف" else "Author")});TextButton(onClick={picker.launch("image/*")}){Text(if(arabic)"اختيار غلاف" else "Choose cover")};TextButton(onClick={coverFile(book).delete();metadataRevision++}){Text(if(arabic)"الغلاف الأصلي" else "Original cover")};Text(status)}},confirmButton={TextButton(onClick={p.edit().putString("title:"+book.path,title.trim()).putString("author:"+book.path,author.trim()).apply();metadataRevision++;close()}){Text(if(arabic)"حفظ" else "Save")}})
 }
 private fun formatOf(book:BookEntry)=BookFormats.normalize(File(book.path).extension)
 private fun backgroundSlot(page:Int)=when(page){3->4;4->3;else->page}
 @Composable private fun TabGlyph(index:Int,label:String,modifier:Modifier=Modifier){
  Icon(painter=androidx.compose.ui.res.painterResource(listOf(R.drawable.tab_house,R.drawable.tab_book,R.drawable.tab_library,R.drawable.tab_compass,R.drawable.tab_settings)[index]),contentDescription=label,modifier=modifier.size(26.dp))
 }
 private fun highlightText(text:String,phrase:String,color:Color):androidx.compose.ui.text.AnnotatedString=androidx.compose.ui.text.buildAnnotatedString{
  append(text)
  if(phrase.isNotBlank())Regex(Regex.escape(phrase),RegexOption.IGNORE_CASE).findAll(text).forEach{addStyle(androidx.compose.ui.text.SpanStyle(background=color.copy(alpha=.45f)),it.range.first,it.range.last+1)}
 }
 @Composable private fun BookTools(arabic:Boolean,title:String,excerpt:String,close:()->Unit){
  var task by remember{mutableIntStateOf(0)}
  var question by remember{mutableStateOf("")}
  var answer by remember{mutableStateOf("")}
  val labels=if(arabic)listOf("ملخص مقتطف","مصطلحات","ترجمة خارجية","قاموس خارجي","بحث عن إجابة","كلمات مفتاحية")else listOf("Extract summary","Terms","External translation","External dictionary","Find answer","Keywords")
  AlertDialog(onDismissRequest=close,title={Text(title,maxLines=2)},text={Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState())){
   labels.forEachIndexed{i,n->TextButton(onClick={task=i;answer=""}){Text((if(task==i)"● " else "")+n)}}
   OutlinedTextField(question,{question=it},label={Text(if(arabic)"كلمة أو سؤال" else "Word or question")})
   Button(onClick={
    if(task==2||task==3){val q=question.ifBlank{excerpt.take(500)};val url=if(task==2)"https://translate.google.com/?sl=auto&tl="+(if(arabic)"ar" else "en")+"&text="+Uri.encode(q)+"&op=translate" else "https://en.wiktionary.org/wiki/Special:Search?search="+Uri.encode(q);try{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)))}catch(e:Exception){answer="Unable to open"}}
    else{val sentences=excerpt.split(Regex("[.!؟。\\n]+")).map{it.trim()}.filter{it.length>15};val words=Regex("[\\p{L}]{4,}").findAll(excerpt.lowercase()).map{it.value}.groupingBy{it}.eachCount().entries.sortedByDescending{it.value}.take(12);answer=when(task){0->sentences.take(5).joinToString("\n");1,5->words.joinToString("\n"){it.key+" : "+it.value};else->sentences.filter{question.split(" ").any{q->q.length>2&&it.contains(q,true)}}.take(5).joinToString("\n").ifBlank{if(arabic)"لا توجد نتيجة مطابقة في الصفحة" else "No matching passage"}}}
   }){Text(if(arabic)"تنفيذ" else "Run")}
   Text(answer)
  }},confirmButton={TextButton(onClick=close){Text(if(arabic)"إغلاق" else "Close")}})
 }
 private fun family(i:Int)=when(i){1->androidx.compose.ui.text.font.FontFamily.Serif;2->androidx.compose.ui.text.font.FontFamily.SansSerif;3->androidx.compose.ui.text.font.FontFamily.Monospace;4->androidx.compose.ui.text.font.FontFamily(androidx.compose.ui.text.font.Font(R.font.el_messiri,FontWeight.Normal));5->customFamily ?: androidx.compose.ui.text.font.FontFamily.Default;else->androidx.compose.ui.text.font.FontFamily.Default}
 private suspend fun findDuplicates(books:List<BookEntry>):Set<String>{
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
 private fun hasFileAccess(): Boolean = if(Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)==PackageManager.PERMISSION_GRANTED
 private fun scanRoots(library: File, allowed: Boolean): List<File> {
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

