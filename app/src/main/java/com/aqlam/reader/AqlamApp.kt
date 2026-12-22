package com.aqlam.reader

import android.os.Bundle
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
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
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.MutableStateFlow

/** Coordinates screen state and Android launchers; Activity only owns platform lifetime and reader resources. */
@Composable
internal fun MainActivity.AqlamApp(
    prefs: SharedPreferences,
    library: File,
    downloads: BookDownloads,
    reading: SharedPreferences,
    bookIdentity: BookIdentityRegistry,
    trash: BookTrash,
    safLibrary: SafLibrary,
) {
    val activity = this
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
   var tabsAtBottom by remember { mutableStateOf((prefs.all["tabsAtBottom"] as? Boolean) ?: true) }
   val settingsQuery by settingsModel.query.collectAsState()
   var readingPreferencesOpen by rememberSaveable { mutableStateOf(false) }
   val pager = rememberPagerState { 5 }
   val tabStateHolder = rememberSaveableStateHolder()
   var headerCollapse by rememberSaveable { mutableFloatStateOf(0f) }
   val scope = rememberCoroutineScope()
   val books by libraryModel.books.collectAsState()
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
   val shelves by shelvesModel.shelves.collectAsState()
   val favorites by homeModel.favorites.collectAsState()
   val recent by homeModel.recent.collectAsState()
   val favoriteShelf by homeModel.favoriteShelf.collectAsState()
   val selection by libraryModel.selection.collectAsState()
   var shelfRevision by remember { mutableIntStateOf(0) }
   fun reloadLibraryMetadata() {
    shelvesModel.setShelves(repositories.books.loadShelves())
    homeModel.setFavorites(repositories.books.favorites())
    homeModel.setRecent(repositories.books.recent())
    homeModel.setFavoriteShelf(repositories.books.favoriteShelf())
    bookLabels = BookLabels.fromPreferences(prefs.all)
    shelfRevision++
    metadataRevision++
   }
   fun saveShelves(value: List<Shelf>) {
    if (repositories.books.saveShelves(value)) {
     shelvesModel.setShelves(value)
    } else {
     scope.launch(Dispatchers.IO) { localErrors.record(AqlamErrorEvent.SETTINGS) }
     operationMessage = labels.getString(R.string.local_ui_could_not_complete_the_operation)
    }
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
       var datedEntries = entries
       try {
        val pending = libraryIndex.refresh(
         entries.map { IndexedBook(it.path, it.name, it.size, it.modified) },
         pruneMissing = access,
         scannedLibraryRoot = library.canonicalPath,
         relinkedPaths = links,
        )
        val addedTimes = libraryIndex.snapshot().associate { it.path to it.addedAt }
        datedEntries = entries.map { it.copy(addedAt = addedTimes[it.path] ?: it.modified) }
        if (pending) LibraryIndex.enqueue(applicationContext)
       } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
       } catch (e: Exception) {
        android.util.Log.w("AQLAM", "Could not refresh the local search index", e)
        localErrors.record(AqlamErrorEvent.LIBRARY_INDEX, e)
       }
       Triple(datedEntries, links, linked)
      }
      if (generation == scanGeneration) {
       libraryModel.setBooks(found.first)
       libraryReady = true
       safResult = found.third
       if (found.second.isNotEmpty()) {
        libraryModel.setSelection(selection.map { found.second[it] ?: it }.toSet())
        reloadLibraryMetadata()
        ReadingWidget.refresh(activity)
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
   var confirmDeviceScan by remember { mutableStateOf(false) }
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
   fun scanWholeDevice() {
    if (!legacyStorage) {
     confirmDeviceScan = true
    } else if (!hasFileAccess()) {
     requestAccess()
    } else {
     scan(force = true)
    }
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
       .map { BookEntry(it.path, it.title, it.size, it.modified, it.addedAt) }
     }
    } catch (e: kotlinx.coroutines.CancellationException) {
     throw e
    } catch (e: Exception) {
     android.util.Log.w("AQLAM", "Could not restore the cached library list", e)
     emptyList()
    }
    if (books.isEmpty() && lastScanStarted == null) libraryModel.setBooks(snapshot)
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
   val zipImport=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()){uri->if(uri!=null)scope.launch{val n=withContext(Dispatchers.IO){try{contentResolver.openInputStream(uri)?.use{ReaderExtras.importZip(it,library)}?:0}catch(e:Exception){0}};android.widget.Toast.makeText(activity,(labels.getString(R.string.local_ui_imported))+n,android.widget.Toast.LENGTH_SHORT).show();scan(force = true)}}
   var grid by remember { mutableStateOf(prefs.getBoolean("grid",true)) }
   var selected by remember { mutableStateOf<BookEntry?>(null) }
   val reader by readerModel.book.collectAsState()
   var readerPath by rememberSaveable { mutableStateOf<String?>(null) }
   var readerOrigin by rememberSaveable { mutableIntStateOf(0) }
   var returning by remember { mutableStateOf(false) }
   fun openReader(book: BookEntry) {
    if (returning) return
    if (reader == null) readerOrigin = pager.currentPage
    readerModel.openBook(book, readerOrigin)
    readerPath = book.path
   }
   fun closeReader() {
    if (activity is ExternalReadingActivity) {
     activity.finish()
     return
    }
    if (reader == null || returning) return
    val origin = readerOrigin.coerceIn(0, 4)
    readerPath = null
    readerModel.closeBook()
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
   val incoming by inboundBook.collectAsState()
   LaunchedEffect(incoming) {
    val opened = incoming ?: return@LaunchedEffect
    if (inboundBook.compareAndSet(opened, null)) {
     openReader(opened)
     scan(force = true)
    }
   }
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
       readerModel.openBook(candidate, readerOrigin)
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
   LaunchedEffect(reader?.path) {
    reader?.let { book ->
     repositories.books.saveRecent(homeModel.recordOpened(book.path))
     ReadingWidget.refresh(activity)
    }
   }
   val imports by discoverModel.importEpoch.collectAsState()
   var handledImports by rememberSaveable { mutableLongStateOf(0L) }
   LaunchedEffect(imports) {
    if (imports != handledImports) {
     handledImports = imports
     scan(force = true)
    }
   }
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
      libraryModel.removeBooks(removed)
      libraryModel.setSelection(selection - removed)
      reloadLibraryMetadata()
      ReadingWidget.refresh(activity)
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
       output.use { FullBackup.write(activity, it) }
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
          input.use { FullBackup.restore(activity, it) }
         }
         try {
          ReadingWidget.refresh(activity)
          ReadingReminder.schedule(activity)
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
   var homeOrder by remember{mutableStateOf(loadPaths(prefs.getString("homeOrder","[]")?:"[]").let{it+listOf("stats","current","recent","favorites","shelf","added").filterNot{n->n in it}})}
   var hiddenHome by remember{mutableStateOf(prefs.getStringSet("hiddenHome",emptySet())?.toSet()?:emptySet())}
   var homeSettings by remember{mutableStateOf(false)}
   var fontChoice by remember{mutableIntStateOf(aqlamFontChoice(prefs.all["fontChoice"] as? Int))}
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
   var unified by remember { mutableStateOf(prefs.getBoolean("unified",false)) }
   var coverSize by remember { mutableFloatStateOf(prefs.getFloat("coverSize",120f)) }
   var panoramic by remember { mutableStateOf(prefs.getBoolean("panoramic",false)) }
   var bgTarget by remember { mutableIntStateOf(0) }
   var bgRevision by remember { mutableIntStateOf(0) }
   var builtInChoice by remember {
    mutableStateOf(prefs.all[BuiltInBackground.PREFERENCE] as? String)
   }
   var builtInFilter by remember {
    mutableStateOf(BackgroundFilter.resolve(prefs.all[BackgroundFilter.PREFERENCE] as? String))
   }
   val legacyBackgroundChoice = remember(bgRevision, unified, panoramic, builtInChoice) {
    prefs.contains("unified") || prefs.contains("panoramic") ||
     (0..7).any { File(filesDir, "bg$it").isFile }
   }
   val bundledBackground = BuiltInBackground.resolve(builtInChoice, legacyBackgroundChoice)
   fun chooseBackground(choice: BuiltInBackground?) {
    val saved = choice?.id ?: BuiltInBackground.CUSTOM
    prefs.edit().putString(BuiltInBackground.PREFERENCE, saved).apply()
    builtInChoice = saved
   }
   var dim by remember { mutableFloatStateOf(prefs.getFloat("bgDim",.45f)) }
   var blur by remember { mutableFloatStateOf(prefs.getFloat("bgBlur",0f)) }
   val bgPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if(uri!=null) { val target=bgTarget; scope.launch {
     val ok=withContext(Dispatchers.IO) { try { contentResolver.openInputStream(uri)?.use { input -> File(filesDir,"bg"+target).outputStream().use { input.copyTo(it) } } != null } catch(e:Exception){false} }
     if (ok) {
      chooseBackground(null)
      unified = target == 7
      panoramic = target == 6
      prefs.edit().putBoolean("unified", unified).putBoolean("panoramic", panoramic).apply()
      bgRevision++
     }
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
   var formats by remember {
    mutableStateOf(BookFormats.selection(prefs.getStringSet("formats", null)))
   }
   LaunchedEffect(Unit) {
    if (!prefs.getBoolean("bookFormatDefaults31", false)) {
     prefs.edit().putStringSet("formats", formats).putBoolean("bookFormatDefaults31", true).apply()
    }
   }
   var moreFormats by remember{mutableStateOf(false)}
   val libraryQuery by libraryModel.query.collectAsState()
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
    if (receivingExternalBook) {
     AlertDialog(
      onDismissRequest = { activity.finish() },
      title = { Text(labels.getString(R.string.open_with_loading)) },
      text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
      confirmButton = {},
     )
    }
    BackHandler {
     if (activity is ExternalReadingActivity) {
      activity.finish()
      return@BackHandler
     }
     when(NavigationPolicy.back(reader!=null,pager.currentPage,returning||pager.isScrollInProgress)){
      BackAction.CLOSE_READER->closeReader()
      BackAction.HOME->{libraryModel.setSelection(emptySet());returning=true;scope.launch{try{pager.scrollToPage(0)}finally{returning=false}}}
      BackAction.CONFIRM_EXIT->{libraryModel.setSelection(emptySet());exitDialog=true}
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
    } else tabStateHolder.SaveableStateProvider("library-tabs") {
     Scaffold { padding ->
     BoxWithConstraints(Modifier.fillMaxSize()) {
      val backgroundMode = aqlamBackgroundMode(panoramic, unified)
      val density = LocalDensity.current
      val fixedWidth = with(density) { maxWidth.roundToPx() }.coerceAtLeast(1)
      val fixedHeight = with(density) { maxHeight.roundToPx() }.coerceAtLeast(1)
      val fixedFile = if (bundledBackground == null && backgroundMode == AqlamBackgroundMode.UNIFIED) {
       File(filesDir, "bg7")
      } else null
      val fixedBackground by rememberSampledAqlamBackground(fixedFile, fixedWidth, fixedHeight, bgRevision)
      val fixedChrome = fixedBackground != null || bundledBackground != null
      bundledBackground?.let { background ->
       key(background) {
        AqlamBuiltInBackdrop(
         background,
         builtInFilter,
         Modifier.matchParentSize().then(if (blur > 0f) Modifier.blur(blur.dp) else Modifier),
        )
       }
       val scrim = if (dark) Color.Black.copy(alpha = dim.coerceAtLeast(.28f)) else {
        MaterialTheme.colorScheme.surface.copy(alpha = .82f + .18f * dim.coerceIn(0f, 1f))
       }
       Box(Modifier.matchParentSize().background(scrim))
      }
      fixedBackground?.let { bitmap ->
       Image(
        bitmap.asImageBitmap(), null,
        Modifier.matchParentSize().then(if (blur > 0f) Modifier.blur(blur.dp) else Modifier),
        contentScale = ContentScale.Crop,
       )
       Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = dim)))
      }
      BoxWithConstraints(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
      val screenWidth = maxWidth
      val screenHeight = maxHeight
      val wide = maxWidth >= 840.dp
      val headerHeight = HeaderCollapse.expandedHeight(screenHeight.value)
      val headerScroll = remember(density, headerHeight) {
       object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
         if (source != NestedScrollSource.UserInput) return Offset.Zero
         val heightPx = with(density) { headerHeight.dp.toPx() }
         val change = HeaderCollapse.scroll(headerCollapse, available.x, available.y, heightPx)
         headerCollapse = change.fraction
         return Offset(0f, change.consumed)
        }
       }
      }
      Row(Modifier.fillMaxSize()) {
       if(wide) { NavigationRail(
        containerColor = if (fixedChrome) Color.Transparent else NavigationRailDefaults.ContainerColor,
        contentColor = MaterialTheme.colorScheme.onSurface
       ) { tabs.forEachIndexed { i, title -> NavigationRailItem(selected=pager.currentPage==i,onClick={scope.launch { pager.animateScrollToPage(i) }},icon={TabGlyph(i,title)}) } } }
     Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment=Alignment.CenterHorizontally) {
      AqlamBrandTitle(
       accent = MaterialTheme.colorScheme.primary,
       secondary = MaterialTheme.colorScheme.secondary,
       animate = motionAllowed,
       expandedHeight = headerHeight.dp,
       collapseFraction = headerCollapse,
      )
      if (!wide && !tabsAtBottom) AqlamTabBar(
       tabs, pager.currentPage, fixedChrome, arabic, false
      ) { index -> scope.launch { pager.animateScrollToPage(index) } }
      val viewportWidth = with(density) { screenWidth.roundToPx() }.coerceAtLeast(1)
      val viewportHeight = with(density) { screenHeight.roundToPx() }.coerceAtLeast(1)
      val panoramaFile = if (bundledBackground == null && backgroundMode == AqlamBackgroundMode.PANORAMA) {
       File(filesDir, "bg6")
      } else null
      val panoramaBackground by rememberSampledAqlamBackground(
       panoramaFile, viewportWidth * tabs.size, viewportHeight, bgRevision
      )
      HorizontalPager(
       state = pager,
       modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds().nestedScroll(headerScroll),
      ) { page ->
       BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment=Alignment.TopCenter) {
       val perTabFile = if (bundledBackground == null && backgroundMode == AqlamBackgroundMode.PER_TAB) {
        File(filesDir, "bg" + backgroundSlot(page))
       } else null
       val tabBitmap by rememberSampledAqlamBackground(
        perTabFile, viewportWidth, viewportHeight, bgRevision
       )
       val pageBackground = if (backgroundMode == AqlamBackgroundMode.PANORAMA) panoramaBackground else tabBitmap
       val bg = fixedBackground ?: pageBackground
       pageBackground?.let{bitmap->
        if(backgroundMode == AqlamBackgroundMode.PANORAMA){
         val aspect=(maxWidth.value/screenHeight.value.coerceAtLeast(1f))*tabs.size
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
        if (page == 3) {
         DiscoverScreen(
          download = { modifier -> DownloadPanel(downloads, arabic, modifier) },
          scan = { modifier -> ScanPaper(arabic, library, modifier) { discoverModel.onBooksImported() } },
          online = { OnlineBooks(arabic, opacity, downloads, prefs) },
         )
        } else if (page == 4) {
         SettingsScreen(settingsQuery, settingsModel::setQuery, arabic) { visibleSettings ->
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
          AqlamBuiltInBackgroundSettings(
           labels = labels,
           selection = bundledBackground,
           filter = builtInFilter,
           onSelect = ::chooseBackground,
           onFilter = {
            builtInFilter = it
            prefs.edit().putString(BackgroundFilter.PREFERENCE, it.id).apply()
           },
          )
          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
          Row(verticalAlignment = Alignment.CenterVertically) {
           Text(labels.getString(R.string.local_ui_unified_background), Modifier.weight(1f))
           Switch(unified && bundledBackground == null, { enabled ->
            chooseBackground(null)
            unified = enabled
            if (enabled) panoramic = false
            prefs.edit().putBoolean("unified", unified).putBoolean("panoramic", panoramic).apply()
           })
          }
         TextButton(onClick={bgTarget=7;bgPicker.launch(arrayOf("image/*"))}){Text(labels.getString(R.string.local_ui_choose_unified_image))}
          Row(verticalAlignment = Alignment.CenterVertically) {
           Text(labels.getString(R.string.local_ui_panoramic_background), Modifier.weight(1f))
           Switch(panoramic && bundledBackground == null, { enabled ->
            chooseBackground(null)
            panoramic = enabled
            if (enabled) unified = false
            prefs.edit().putBoolean("panoramic", panoramic).putBoolean("unified", unified).apply()
           })
          }
         TextButton(onClick={bgTarget=6;bgPicker.launch(arrayOf("image/*"))}){Text(labels.getString(R.string.local_ui_choose_panoramic_image))}
         tabs.forEachIndexed { i,label -> Row(verticalAlignment=Alignment.CenterVertically) { Text(label,Modifier.weight(1f));TextButton(onClick={bgTarget=backgroundSlot(i);bgPicker.launch(arrayOf("image/*"))}){Text(labels.getString(R.string.local_ui_image))};TextButton(onClick={File(filesDir,"bg"+backgroundSlot(i)).delete();bgRevision++}){Text(labels.getString(R.string.local_ui_remove))} } }
          if (panoramic && bundledBackground == null) {
          Text(labels.getString(R.string.local_ui_panorama_crop))
          val preview = panoramaBackground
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
          Text(if (arabic) "موضع شريط التبويبات" else "Tab bar position",
          style = MaterialTheme.typography.titleSmall)
         Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(selected = !tabsAtBottom, onClick = {
           tabsAtBottom = false
           prefs.edit().putBoolean("tabsAtBottom", false).apply()
          }, label = { Text(if (arabic) "أعلى الشاشة" else "Top") })
          FilterChip(selected = tabsAtBottom, onClick = {
           tabsAtBottom = true
           prefs.edit().putBoolean("tabsAtBottom", true).apply()
          }, label = { Text(if (arabic) "أسفل الشاشة" else "Bottom") })
         }
         Text(labels.getString(R.string.local_ui_tab_transition))
         Row(Modifier.horizontalScroll(rememberScrollState())){(if(arabic)listOf("عادي","تلاشي","تكبير","انزلاق")else listOf("Normal","Fade","Scale","Slide")).forEachIndexed{i,n->FilterChip(tabEffect==i,{tabEffect=i;prefs.edit().putInt("tabEffect",i).apply()},{Text(n)})}}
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
         }
        } else if(page==2) {
         val automatic=remember(visibleBooks,arabic,autoShelves,contentCategories,autoMode,bookLabels,recent){if(autoShelves)visibleBooks.groupBy{book->when(autoMode){1->formatOf(book).uppercase();2->bookAuthor(book).ifBlank{labels.getString(R.string.local_ui_unknown_author)};3->when(readingStatus(book,recent)){1->labels.getString(R.string.local_ui_unread);2->labels.getString(R.string.local_ui_reading);else->labels.getString(R.string.local_ui_finished)};else->contentCategories[book.path] ?: fallbackBookTopic(book.path, book.name, arabic)}}.map{(name,members)->Shelf("auto:"+autoMode+":"+name,name,members.map{it.path})}.sortedBy{it.name} else emptyList()}
         ShelvesScreen(
          model = shelvesModel, arabic = arabic, visibleBooks = visibleBooks, indexedBooks = books,
          automaticShelves = automatic, autoShelves = autoShelves, autoMode = autoMode,
          favoriteShelf = favoriteShelf, shelfRevision = shelfRevision, coverSize = coverSize, opacity = opacity,
          onNewShelf = { shelfName = ""; editShelf = Shelf(UUID.randomUUID().toString(), "", emptyList()) },
          onAutoShelves = { enabled -> autoShelves = enabled; prefs.edit().putBoolean("autoShelves", enabled).apply() },
          onAutoMode = { value -> autoMode = value; prefs.edit().putInt("autoMode", value).apply() },
          onChooseBooks = { pickerShelf = it },
          onFavoriteShelf = { value -> homeModel.setFavoriteShelf(value); repositories.books.saveFavoriteShelf(value) },
          onRenameShelf = { shelf -> shelfName = shelf.name; editShelf = shelf },
          onRemoveShelf = { removeShelf = it },
          onOpenBook = ::openReader,
          onBookOptions = { selected = it },
          modifier = Modifier.weight(1f),
         )
        } else {
         var menu by remember { mutableStateOf(false) }
         val header: @Composable () -> Unit = { Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
         OutlinedTextField(libraryQuery,libraryModel::setQuery,modifier=Modifier.fillMaxWidth(),singleLine=true,label={Text(labels.getString(R.string.local_ui_search_names_or_contents))},trailingIcon={if(libraryQuery.isNotEmpty())TextButton(onClick={libraryModel.setQuery("")}){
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
         Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
          val compactPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)
          OutlinedButton(onClick = { chooseBookFolder.launch(null) }, modifier = Modifier.weight(1f),
           contentPadding = compactPadding) {
           Text(labels.getString(R.string.local_ui_choose_folder), textAlign = TextAlign.Center)
          }
          OutlinedButton(enabled = !busy, onClick = { scan(force = true) }, modifier = Modifier.weight(1f),
           contentPadding = compactPadding) {
           Text(labels.getString(R.string.local_ui_rescan), textAlign = TextAlign.Center)
          }
          OutlinedButton(enabled = !busy, onClick = ::scanWholeDevice, modifier = Modifier.weight(1f),
           contentPadding = compactPadding) {
           Text(labels.getString(R.string.library_scan_device), textAlign = TextAlign.Center)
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
          if (!allowed) Button(onClick = {
           if (legacyStorage) requestAccess() else chooseBookFolder.launch(null)
          }) {
           val title = if (legacyStorage) R.string.local_ui_allow_file_scanning else R.string.local_ui_choose_folder
           Text(labels.getString(title))
          }
          HomeScreen(
           model = homeModel, arabic = arabic, books = visibleBooks, shelves = shelves,
           sections = homeOrder, hiddenSections = hiddenHome, opacity = opacity,
           onOpen = ::openReader, onOptions = { selected = it },
          ) {
           ReadingStats(arabic, bg, opacity) {
            settingsModel.setQuery(labels.getString(R.string.settings_reader_preferences))
            scope.launch { pager.animateScrollToPage(4) }
           }
          }
         } else {
          LibraryScreen(
           model = libraryModel, books = sorted, arabic = arabic, grid = grid, coverSize = coverSize, opacity = opacity,
           onOpen = ::openReader, onOptions = { selected = it },
           onFavorite = { selectedPaths ->
            val updated = favorites + selectedPaths
            homeModel.setFavorites(updated)
            repositories.books.saveFavorites(updated)
           },
           onShelf = { moving -> moveShelf = moving; bulkShelf = true },
           onDelete = { deleteBooks = true },
           modifier = Modifier.weight(1f),
           header = header,
          )
         }
        }
       }
       }
      } // End pager; the navigation bar must be outside its pages.
      if (!wide && tabsAtBottom) AqlamTabBar(
       tabs, pager.currentPage, fixedChrome, arabic, true
      ) { index -> scope.launch { pager.animateScrollToPage(index) } }
     }
      }
     }
    }
     }
     } // Preserve scrollable state while the reader owns the screen.
    if (confirmDeviceScan) AlertDialog(
     onDismissRequest = { confirmDeviceScan = false },
     title = { Text(labels.getString(R.string.library_scan_device)) },
     text = { Text(labels.getString(R.string.library_scan_device_explanation)) },
     confirmButton = {
      TextButton(onClick = {
       confirmDeviceScan = false
       legacyStorage = true
       prefs.edit().putBoolean("legacyStorageEnabled", true).apply()
       if (hasFileAccess()) scan(force = true) else requestAccess()
      }) { Text(labels.getString(R.string.library_scan_device_enable)) }
     },
     dismissButton = {
      TextButton(onClick = { confirmDeviceScan = false }) {
       Text(labels.getString(R.string.local_ui_cancel))
      }
     }
    )
    metadataBook?.let{book->BookMetadataDialog(book,arabic){metadataBook=null}}
    selected?.let { book -> AlertDialog(
     onDismissRequest = { selected = null },
     title = { Text(book.name) },
     text = { Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
     TextButton(onClick={selected=null;libraryModel.setSelection(setOf(book.path));scope.launch{pager.animateScrollToPage(1)}}){Text(labels.getString(R.string.local_ui_select))}
     TextButton(onClick={selected=null;openReader(book)}) { Text(labels.getString(R.string.local_ui_open_book)) }
     TextButton(onClick={val next = if (book.path in favorites) favorites - book.path else favorites + book.path
      homeModel.setFavorites(next)
      repositories.books.saveFavorites(next)
      selected = null}) { Text(if(book.path in favorites) { labels.getString(R.string.local_ui_remove_favorite) } else { labels.getString(R.string.local_ui_add_favorite) }) }
     TextButton(onClick={selected=null;addToShelf=book}) { Text(labels.getString(R.string.local_ui_manage_shelves)) }
     TextButton(onClick={selected=null;metadataBook=book}){Text(labels.getString(R.string.local_ui_edit_title_author_and_cover))}
     TextButton(onClick={selected=null;info=book}) { Text(labels.getString(R.string.local_ui_file_information)) }
     TextButton(onClick = {
      selected = null
      libraryModel.setSelection(setOf(book.path))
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
    if(bulkShelf) AlertDialog(onDismissRequest={bulkShelf=false},title={Text(labels.getString(R.string.local_ui_choose_shelf))},text={Column(Modifier.verticalScroll(rememberScrollState())){if(shelves.isEmpty())Text(labels.getString(R.string.local_ui_create_a_shelf_first));shelves.forEach{shelf->TextButton(onClick={saveShelves(shelves.map{if(it.id==shelf.id)it.copy(paths=(it.paths+selection).distinct()) else if(moveShelf)it.copy(paths=it.paths.filterNot{p->p in selection}) else it});libraryModel.setSelection(emptySet());bulkShelf=false}){Text(shelf.name)}}}},confirmButton={TextButton(onClick={bulkShelf=false}){Text(labels.getString(R.string.local_ui_cancel))}})
    if (deleteBooks) {
     val targets = remember(selection, books) { books.filter { it.path in selection } }
     val total = targets.fold(0L) { bytes, book ->
      if (Long.MAX_VALUE - bytes < book.size) Long.MAX_VALUE else bytes + book.size
     }
     val size = android.text.format.Formatter.formatFileSize(activity, total)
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
          Text(android.text.format.Formatter.formatFileSize(activity, item.size))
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
    info?.let { book -> AlertDialog(onDismissRequest={info=null},title={Text(book.name)},text={Text(book.path+"\n"+android.text.format.Formatter.formatFileSize(activity,book.size))},confirmButton={TextButton(onClick={info=null}){Text("OK")}}) }
    }
   }
}
