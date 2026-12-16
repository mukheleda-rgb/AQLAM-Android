package com.aqlam.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.net.URL
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MODEL_COMMIT = "87416418657359cb625c412a48b6e1d6d41c29bd"
private const val MODEL_SHA = "e3206d3dc87fd50c24a0fb9f01838615911d25168f4e64415244b67d2bb3e729"

private fun validModel(model: File): Boolean =
    model.isFile && model.inputStream().use { StageOneLogic.sha256(it) == MODEL_SHA }

private fun downloadModel(model: File) {
    val parent = requireNotNull(model.parentFile)
    parent.mkdirs()
    val temp = File.createTempFile("ara-", ".part", parent)
    try {
        val url = "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/$MODEL_COMMIT/ara.traineddata"
        val connection = URL(url).openConnection()
        connection.connectTimeout = 15000
        connection.readTimeout = 30000
        connection.getInputStream().use { source ->
            temp.writeBytes(StageOneLogic.readBytes(source, 20_000_000))
        }
        require(validModel(temp)) { "OCR model checksum mismatch" }
        require(temp.renameTo(model)) { "Cannot install OCR model" }
    } finally {
        temp.delete()
    }
}

private fun decodePhoto(context: Context, uri: Uri): Bitmap {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    val sample = StageOneLogic.sampleSize(bounds.outWidth, bounds.outHeight)
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    var bitmap = requireNotNull(resolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, options)
    })
    val orientation = try {
        resolver.openInputStream(uri)?.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } ?: ExifInterface.ORIENTATION_NORMAL
    } catch (error: Exception) {
        Log.w("AQLAM", "Unable to read photo orientation", error)
        ExifInterface.ORIENTATION_NORMAL
    }
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.setRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.setRotate(-90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
    }
    if (!matrix.isIdentity) {
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) bitmap.recycle()
        bitmap = rotated
    }
    return bitmap
}

@Composable
internal fun ScanPaper(
    arabic: Boolean,
    library: File,
    modifier: Modifier = Modifier,
    onSaved: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by rememberSaveable { mutableStateOf(false) }
    var arabicMode by rememberSaveable { mutableStateOf(arabic) }
    val tessDir = File(context.filesDir, "tesseract")
    val model = File(File(tessDir, "tessdata"), "ara.traineddata")
    var modelReady by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var content by rememberSaveable { mutableStateOf("") }
    var title by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var pendingPhoto by rememberSaveable { mutableStateOf<String?>(null) }
    val recognizer = remember { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    DisposableEffect(recognizer) {
        onDispose { recognizer.close() }
    }
    LaunchedEffect(model) {
        modelReady = withContext(Dispatchers.IO) {
            try {
                validModel(model)
            } catch (e: Exception) {
                Log.w("AQLAM", "Cannot verify OCR model", e)
                false
            }
        }
    }

    fun recognize(uri: Uri, photo: File? = null) {
        busy = true
        error = ""
        val useArabic = arabicMode
        scope.launch {
            var bitmap: Bitmap? = null
            var latinOwnsBitmap = false
            try {
                val image = withContext(Dispatchers.IO) { decodePhoto(context, uri) }
                bitmap = image
                if (useArabic) {
                    val text = withContext(Dispatchers.Default) {
                        require(validModel(model))
                        val tess = com.googlecode.tesseract.android.TessBaseAPI()
                        try {
                            require(tess.init(tessDir.absolutePath, "ara"))
                            tess.setImage(image)
                            tess.getUTF8Text().orEmpty()
                        } finally {
                            tess.recycle()
                        }
                    }
                    content = (content + "\n" + text).trim()
                    if (text.isBlank()) error = if (arabic) "لا يوجد نص" else "No text"
                } else {
                    recognizer.process(InputImage.fromBitmap(image, 0))
                        .addOnSuccessListener { result ->
                            content = (content + "\n" + result.text).trim()
                            if (result.text.isBlank()) {
                                error = if (arabic) "لم يتم العثور على نص" else "No text found"
                            }
                        }
                        .addOnFailureListener { failure ->
                            Log.w("AQLAM", "Latin OCR failed", failure)
                            error = if (arabic) "تعذر استخراج النص" else "Recognition failed"
                        }
                        .addOnCompleteListener {
                            image.recycle()
                            busy = false
                        }
                    latinOwnsBitmap = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AQLAM", "OCR failed", e)
                error = if (arabic) "تعذر فتح الصورة أو استخراج النص" else "OCR failed"
            } catch (e: LinkageError) {
                Log.w("AQLAM", "OCR engine unavailable", e)
                error = "OCR engine unavailable"
            } finally {
                photo?.delete()
                if (!latinOwnsBitmap) {
                    bitmap?.recycle()
                    busy = false
                }
            }
        }
    }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val photo = pendingPhoto?.let(::File)
        pendingPhoto = null
        if (success && photo != null) {
            val uri = FileProvider.getUriForFile(context, context.packageName + ".books", photo)
            recognize(uri, photo)
        } else {
            photo?.delete()
        }
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) recognize(uri)
    }

    OutlinedButton(
        onClick = { open = true },
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
    ) {
        Text(
            if (arabic) "إنشاء بالكاميرا" else "Scan by camera",
            maxLines = 2,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            style = MaterialTheme.typography.labelMedium
        )
    }
    if (open) AlertDialog(
        onDismissRequest = { if (!busy) open = false },
        title = { Text(if (arabic) "مسح النصوص" else "Scan text") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row {
                    FilterChip(arabicMode, { arabicMode = true }, { Text("العربية") })
                    FilterChip(!arabicMode, { arabicMode = false }, { Text("Latin") })
                }
                if (arabicMode && !modelReady) {
                    Text(
                        if (arabic) "حمّل ملف اللغة مرة واحدة؛ المعالجة تتم على الجهاز."
                        else "Download the language once; recognition stays on device."
                    )
                    TextButton(enabled = !busy, onClick = {
                        busy = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { downloadModel(model) }
                                modelReady = true
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Log.w("AQLAM", "OCR model download failed", e)
                                error = if (arabic) "تعذر تحميل اللغة" else "Model download failed"
                            } finally {
                                busy = false
                            }
                        }
                    }) { Text(if (arabic) "تحميل العربية" else "Download Arabic") }
                }
                Row {
                    TextButton(enabled = !busy && (!arabicMode || modelReady), onClick = {
                        try {
                            val folder = File(context.cacheDir, "ocr_photos").apply { mkdirs() }
                            val photo = File.createTempFile("scan-", ".jpg", folder)
                            pendingPhoto = photo.absolutePath
                            val uri = FileProvider.getUriForFile(context, context.packageName + ".books", photo)
                            camera.launch(uri)
                        } catch (e: Exception) {
                            Log.w("AQLAM", "Camera launch failed", e)
                            pendingPhoto?.let { File(it).delete() }
                            pendingPhoto = null
                            error = if (arabic) "الكاميرا غير متاحة" else "Camera unavailable"
                        }
                    }) { Text(if (arabic) "الكاميرا" else "Camera") }
                    TextButton(enabled = !busy && (!arabicMode || modelReady), onClick = {
                        gallery.launch("image/*")
                    }) { Text(if (arabic) "صورة" else "Image") }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(error)
                OutlinedTextField(
                    title, { title = it },
                    label = { Text(if (arabic) "اسم الكتاب" else "Book title") },
                    singleLine = true
                )
                OutlinedTextField(
                    content, { content = it },
                    modifier = Modifier.heightIn(min = 100.dp, max = 220.dp),
                    label = { Text(if (arabic) "النص المستخرج" else "Extracted text") }
                )
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && content.isNotBlank(), onClick = {
                busy = true
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        try {
                            val safe = title.replace(Regex("[^\\p{L}\\p{N} _.-]"), "_")
                                .take(80).ifBlank { "Scan" }
                            File(library, safe + "-" + UUID.randomUUID().toString().take(8) + ".txt")
                                .writeText(content)
                            true
                        } catch (e: Exception) {
                            Log.w("AQLAM", "Scanned book save failed", e)
                            false
                        }
                    }
                    busy = false
                    if (ok) {
                        open = false
                        content = ""
                        title = ""
                        onSaved()
                    } else error = "Save failed"
                }
            }) { Text(if (arabic) "حفظ في المكتبة" else "Save to library") }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = { open = false }) {
                Text(if (arabic) "إغلاق" else "Close")
            }
        }
    )
}
