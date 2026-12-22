package com.aqlam.reader

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.AbsoluteAlignment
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

@Composable internal fun MainActivity.ReaderScreen(book:BookEntry,arabic:Boolean,close:()->Unit) {
 val readerLabels = aqlamResources(arabic)
 val stats = repositories.statistics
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
    ReadingWidget.refresh(this@ReaderScreen)
   }
  }
 }
 val prefs = repositories.reading
 var page by remember(book.path){mutableIntStateOf(prefs.getInt(book.path,0).coerceAtLeast(0))}
 val rarComic=book.name.endsWith(".cbr",true)
 val comic=book.name.endsWith(".cbz",true)||rarComic
 val pdf=book.name.endsWith(".pdf",true)||comic
 fun render(index:Int,width:Int):Pair<Bitmap?,Int>{val key=book.path+":"+book.modified+":"+index+":"+width;val cached=readerPages.get(key);if(cached!=null)return cached.bitmap to cached.count;val result=if(rarComic)RarComic.page(book.path,index,width)else if(comic)ReaderExtras.comicPage(book.path,index,width)else pdfPage(book.path,index,width);result.first?.let{readerPages.put(key,MainActivity.CachedPage(it,result.second))};return result}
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
 val epub = formatOf(book) == "epub"
 val formattedSupported = FormattedBook.supports(formatOf(book))
 val modeKey = "richLayout:" + book.path
 val fractionKey = "richScroll:" + book.path
 var richLayout by rememberSaveable(book.path) {
  mutableStateOf(formattedSupported && (prefs.all[modeKey] as? Boolean ?: false))
 }
 val richEpub = epub && richLayout
 var externalLayout by remember { mutableStateOf(false) }
 fun chooseLayout(formatted: Boolean) {
  richLayout = formatted && formattedSupported
  prefs.edit().putBoolean(modeKey, richLayout).apply()
 }
 val formattedLabel = if (arabic) "العرض المنسّق والفهرس" else "Formatted layout and contents"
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
 val speaker = remember(book.path) { if (pdf) null else ReaderSpeech(this@ReaderScreen) }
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
 LaunchedEffect(richLayout) { if (richLayout) speaker?.stop() }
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
 var readerFamily by remember{mutableIntStateOf(aqlamFontChoice(prefs.all["readerFamily"] as? Int))}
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
      readerFamily = aqlamFontChoice(prefs.all["readerFamily"] as? Int)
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
    chooseLayout(false)
   },
   onInteraction = { recordInteraction() },
   startLocation = epubLocation ?: fallback,
   onLocation = ::setEpubLocation,
   close = close
  )
 }
 if (richLayout && !epub) {
  FormattedDocumentDialog(
   file = File(book.path),
   arabic = arabic,
   initialFraction = (prefs.all[fractionKey] as? Float ?: 0f).coerceIn(0f, 1f),
   onPosition = { fraction -> prefs.edit().putFloat(fractionKey, fraction).apply() },
   onTextMode = { chooseLayout(false) },
   onInteraction = { recordInteraction() },
   external = { ExternalBookButton(book, arabic) },
   close = close,
  )
 }
 if (externalLayout) AlertDialog(
  onDismissRequest = { externalLayout = false },
  title = { Text(if (arabic) "العرض الأصلي" else "Original layout") },
  text = {
   Column {
    Text(if (arabic) "التنسيق الأصلي لهذه الصيغة يحتاج إلى قارئ متوافق."
    else "The original layout for this format requires a compatible viewer.")
    ExternalBookButton(book, arabic)
   }
  },
  confirmButton = {
   TextButton(onClick = { externalLayout = false }) { Text(if (arabic) "إغلاق" else "Close") }
  },
 )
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
    if (formattedSupported) TextButton(onClick = { chooseLayout(true) }) {
     Text(if (epub) readerLabels.getString(R.string.reader_epub_contents) else formattedLabel)
    }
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
     if (readerModel.book.value?.path == book.path) readerModel.setAnchor(anchor)
    } else {
     if (readerModel.book.value?.path == book.path) readerModel.setAnchor(index)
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
    if (richLayout || epubJump != null) return@LaunchedEffect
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
   var zoom by remember(state.currentPage, vertical, useContinuous, useSpread) { mutableFloatStateOf(1f) }
   var invertPdf by remember { mutableStateOf(prefs.getBoolean("invertPdf", false)) }
   var pan by remember(state.currentPage, vertical, useContinuous, useSpread) { mutableStateOf(Offset.Zero) }
   var zoomOwner by remember(state.currentPage, vertical, useContinuous, useSpread) { mutableIntStateOf(-1) }
   var transformJob by remember(state.currentPage, vertical, useContinuous, useSpread) { mutableStateOf<Job?>(null) }
   DisposableEffect(state.currentPage, vertical, useContinuous, useSpread) {
    onDispose { transformJob?.cancel() }
   }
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
   val edgeVertical = vertical || useContinuous
   val rtlPages = LocalLayoutDirection.current == LayoutDirection.Rtl
   fun animateTransform(index: Int, targetZoom: Float, targetPan: Offset, duration: Int) {
    transformJob?.cancel()
    val startZoom = if (zoomOwner == index) zoom else 1f
    val startPan = if (zoomOwner == index) pan else Offset.Zero
    zoomOwner = index
    zoom = startZoom
    pan = startPan
    transformJob = readerScope.launch {
     animate(0f, 1f, animationSpec = tween(duration, easing = LinearOutSlowInEasing)) { t, _ ->
      zoom = startZoom + (targetZoom - startZoom) * t
      pan = startPan + (targetPan - startPan) * t
     }
     zoom = targetZoom
     pan = targetPan
     if (targetZoom <= 1f) zoomOwner = -1
    }
   }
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
    TextButton(onClick={val clip=getSystemService(android.content.ClipboardManager::class.java).primaryClip;highlight=clip?.getItemAt(0)?.coerceToText(this@ReaderScreen)?.toString().orEmpty().take(500)}){Text(readerLabels.getString(R.string.local_reader_use_copied_text))}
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
   val searchResults by produceState<Pair<String, List<Int>>?>(
    null, query, searchOpen, book.path, layout, text
   ) {
    value = null
    if (!searchOpen || query.isBlank()) return@produceState
    val term = query
    kotlinx.coroutines.delay(350)
    val matches = withContext(Dispatchers.Default) {
     if (pdf) {
      if (!comic && Build.VERSION.SDK_INT >= 35) {
       withContext(Dispatchers.IO) { ReaderExtras.pdfMatches(book.path, term) }
      } else emptyList()
     } else {
      val searchContext = coroutineContext
      layout?.matchingPages(text, term, checkActive = { searchContext.ensureActive() }).orEmpty()
     }
    }
    value = term to matches
   }

   if(searchOpen)AlertDialog(onDismissRequest={searchOpen=false},title={Text(readerLabels.getString(R.string.local_reader_search_book))},text={Column{
    OutlinedTextField(query,{query=it},singleLine=true,label={Text(readerLabels.getString(R.string.local_reader_search_term))})
    val readyResults = searchResults?.takeIf { it.first == query }
    val matches = readyResults?.second.orEmpty()
    if (pdf && Build.VERSION.SDK_INT < 35) {
     Text(readerLabels.getString(R.string.local_reader_pdf_search_requires_android_15))
    } else if (query.isNotBlank() && readyResults == null) {
     LinearProgressIndicator(Modifier.fillMaxWidth())
    } else if (query.isNotBlank() && matches.isEmpty()) {
     Text(readerLabels.getString(R.string.local_reader_no_matches))
    }
    LazyColumn(Modifier.heightIn(max = 280.dp)) {
     items(matches) { index ->
      TextButton(onClick = {
       searchOpen = false
       readerScope.launch { jump(index) }
      }) { Text("${index + 1}: " + if (pdf) "" else chunks.getOrNull(index).orEmpty().take(100)) }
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
    var edgePull by remember(index) { mutableFloatStateOf(0f) }
    val threshold = with(viewportDensity) { 96.dp.toPx() }
    val pageZoom = if (zoomOwner == index) zoom else 1f
    val marginPx = with(viewportDensity) { margin.dp.roundToPx() }
    val taps = Modifier.pointerInput(index, state.currentPage, markMode, selectionMode, marginPx, useSpread) {
     if (!selectionMode) detectTapGestures(
      onTap = { tap ->
       if (markMode) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val scale = if (zoomOwner == index) zoom else 1f
        val translation = if (zoomOwner == index) pan else Offset.Zero
        val local = center + (tap - center - translation) / scale
        val hit = textMetrics?.let {
         it.getLineStart(it.getLineForVerticalPosition((local.y - marginPx).coerceAtLeast(0f)))
        }
        saveMark(index, local.y / size.height.coerceAtLeast(1), hit)
        controls = true
       } else controls = !controls
      },
      onDoubleTap = { tap ->
       if (!markMode) {
        if (zoomOwner == index && zoom > 1.01f) {
         animateTransform(index, 1f, Offset.Zero, 240)
        } else {
         val desired = (Offset(size.width / 2f, size.height / 2f) - tap) * 1.5f
         val target = Offset(
          ReaderGesturePolicy.clamp(desired.x, size.width.toFloat(), 2.5f),
          ReaderGesturePolicy.clamp(desired.y, size.height.toFloat(), 2.5f),
         )
         animateTransform(index, 2.5f, target, 240)
        }
        controls = false
       }
      }
     )
    }
    Box(Modifier.fillMaxSize().clipToBounds().then(taps)
     .pointerInput(
      index, state.currentPage, selectionMode, markMode, edgeVertical, rtlPages, total, useSpread,
     ) {
      if (!selectionMode && !markMode) awaitEachGesture {
       val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
       transformJob?.cancel()
       val tracker = VelocityTracker()
       tracker.addPosition(down.uptimeMillis, down.position)
       var dragging = false
       var accumulated = Offset.Zero
       var singlePan = false
       var previousFingers = 1
       edgePull = 0f
       try {
        do {
         val event = awaitPointerEvent(PointerEventPass.Initial)
         val fingers = event.changes.count { it.pressed }
         val delta = event.calculatePan()
         accumulated += delta
         if (fingers >= 2) dragging = true
         else if (zoomOwner == index && zoom > 1.01f &&
          accumulated.getDistance() > viewConfiguration.touchSlop) dragging = true
         if (dragging && fingers > 0) {
          val width = size.width.toFloat()
          val height = size.height.toFloat()
          if (zoomOwner != index) {
           zoomOwner = index
           zoom = 1f
           pan = Offset.Zero
          }
          if (fingers >= 2) {
           val centroid = event.calculateCentroid(useCurrent = false)
           val center = if (centroid == Offset.Unspecified) Offset.Zero
           else centroid - Offset(width / 2f, height / 2f)
           val nextZoom = (zoom * event.calculateZoom()).coerceIn(1f, 5f)
           pan = Offset(
            ReaderGesturePolicy.zoomAxis(pan.x, center.x, delta.x, zoom, nextZoom, width),
            ReaderGesturePolicy.zoomAxis(pan.y, center.y, delta.y, zoom, nextZoom, height),
           )
           zoom = nextZoom
           edgePull = 0f
           singlePan = false
           tracker.resetTracking()
          } else if (zoom > 1.01f) {
           val x = ReaderGesturePolicy.pan(pan.x, delta.x, width, zoom)
           val y = ReaderGesturePolicy.pan(pan.y, delta.y, height, zoom)
           pan = Offset(x.position, y.position)
           if (previousFingers == 1) {
            val excess = if (edgeVertical) y.excess else x.excess
            val axial = if (edgeVertical) delta.y else delta.x
            val cross = if (edgeVertical) delta.x else delta.y
            edgePull = ReaderGesturePolicy.pull(edgePull, excess, axial, cross)
             .coerceIn(-threshold * 1.5f, threshold * 1.5f)
            if (ReaderGesturePolicy.targetPage(index, total, edgePull, edgeVertical, rtlPages) == null) {
             edgePull = 0f
            }
            event.changes.firstOrNull { it.pressed }?.let {
             tracker.addPosition(it.uptimeMillis, it.position)
            }
            singlePan = singlePan || delta != Offset.Zero
           } else {
            tracker.resetTracking()
            event.changes.firstOrNull { it.pressed }?.let {
             tracker.addPosition(it.uptimeMillis, it.position)
            }
           }
          }
          event.changes.filter { it.pressed && it.previousPressed }.forEach { it.consume() }
         }
         if (fingers == 0 && singlePan) {
          event.changes.firstOrNull { it.previousPressed }?.let {
           tracker.addPosition(it.uptimeMillis, it.position)
          }
         }
         previousFingers = fingers
        } while (event.changes.any { it.pressed })
        if (dragging && zoomOwner == index && zoom <= 1.01f) {
         zoom = 1f
         pan = Offset.Zero
         zoomOwner = -1
        }
        val target = ReaderGesturePolicy.targetPage(index, total, edgePull, edgeVertical, rtlPages)
        if (target != null && abs(edgePull) >= threshold && zoomOwner == index) {
         zoom = 1f
         pan = Offset.Zero
         zoomOwner = -1
         readerScope.launch {
          if (useContinuous) continuousList.animateScrollToItem(target)
          else state.animateScrollToPage(target)
          jump(target)
         }
        } else if (dragging && singlePan && zoomOwner == index && zoom > 1.01f && edgePull == 0f) {
         val velocity = tracker.calculateVelocity()
         val targetPan = Offset(
          ReaderGesturePolicy.coast(pan.x, velocity.x, size.width.toFloat(), zoom),
          ReaderGesturePolicy.coast(pan.y, velocity.y, size.height.toFloat(), zoom),
         )
         if ((targetPan - pan).getDistance() > 2f) animateTransform(index, zoom, targetPan, 320)
        }
       } finally {
        edgePull = 0f
       }
      }
     }.graphicsLayer { if(effect==1) alpha=1f-.65f*offset;if(effect==2){scaleX=1f-.15f*offset;scaleY=scaleX};if(effect==3 && offset>.001f){cameraDistance=16f*density;rotationY=(state.currentPage-index+state.currentPageOffsetFraction).coerceIn(-1f,1f)*-65f;alpha=1f-offset*.25f;shadowElevation=offset*24f;transformOrigin=androidx.compose.ui.graphics.TransformOrigin(if(state.currentPage-index+state.currentPageOffsetFraction>0)0f else 1f,.5f)} },contentAlignment=Alignment.Center) {
     Box(Modifier.fillMaxSize().background(paperColor).graphicsLayer {
      scaleX = pageZoom
      scaleY = pageZoom
      val translation = if (zoomOwner == index) pan else Offset.Zero
      translationX = translation.x
      translationY = translation.y
     }) {
     if(pdf) {
      val quality=if(pageZoom>1.5f)2200 else 1200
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
     val edgeTarget = ReaderGesturePolicy.targetPage(index, total, edgePull, edgeVertical, rtlPages)
     if (pageZoom > 1.01f && edgeTarget != null && abs(edgePull) > 0f) {
      val positiveSide = edgePull < 0f
      val alignment = if (edgeVertical) {
       if (positiveSide) Alignment.BottomCenter else Alignment.TopCenter
      } else {
       if (positiveSide) AbsoluteAlignment.CenterRight else AbsoluteAlignment.CenterLeft
      }
      val description = if (edgeTarget > index) {
       if (arabic) "الصفحة التالية" else "Next page"
      } else {
       if (arabic) "الصفحة السابقة" else "Previous page"
      }
      ReaderEdgeIndicator(
       progress = abs(edgePull) / threshold,
       positiveSide = positiveSide,
       vertical = edgeVertical,
       description = description,
       modifier = Modifier.align(alignment).padding(8.dp),
      )
     }
    }
   }
   val pageDrag = zoom <= 1.01f && !markMode && !selectionMode
   when {
    useContinuous -> LazyColumn(
     Modifier.fillMaxSize(), state = continuousList, userScrollEnabled = pageDrag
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
      if (formattedSupported) add(ReaderToolbarAction(
       if (epub) readerLabels.getString(R.string.reader_epub_contents) else formattedLabel,
       onClick = { chooseLayout(true) },
      ))
      if (formatOf(book) in setOf("doc", "docx", "rtf", "azw3", "mobi", "azw")) {
       add(ReaderToolbarAction(
        if (arabic) "العرض الأصلي بتطبيق خارجي" else "Original layout in another app",
        onClick = { externalLayout = true },
       ))
      }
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
internal fun MainActivity.ReaderPreferencesPanel(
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
    selected = aqlamFontChoice(values["readerFamily"] as? Int) == index,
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

@Composable private fun MainActivity.BookTools(arabic:Boolean,title:String,excerpt:String,close:()->Unit){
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
