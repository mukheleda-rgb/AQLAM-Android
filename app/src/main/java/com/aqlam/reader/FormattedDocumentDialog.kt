package com.aqlam.reader

import android.net.Uri
import android.util.Log
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.ByteArrayInputStream
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val DOCUMENT_HOST = "document.aqlam.invalid"
private const val DOCUMENT_URL = "https://$DOCUMENT_HOST/document"

private fun deniedDocumentResource() =
    WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))

private fun documentResponse(file: File, document: FormattedDocument, uri: Uri): WebResourceResponse {
    if (uri.scheme != "https" || uri.host != DOCUMENT_HOST) return deniedDocumentResource()
    val path = uri.path ?: return deniedDocumentResource()
    if (path == "/document") {
        return WebResourceResponse(
            "text/html", "UTF-8", ByteArrayInputStream(document.html.toByteArray(Charsets.UTF_8)),
        ).apply { responseHeaders = mapOf("Content-Security-Policy" to DOCUMENT_CSP) }
    }
    // Only standalone HTML may reference companion images/styles/fonts in its own directory.
    if (BookFormats.normalize(file.extension) !in setOf("html", "xhtml")) return deniedDocumentResource()
    if (path.split('/').any { it == ".." } || path.contains('\\')) return deniedDocumentResource()
    return try {
        val root = file.parentFile?.canonicalFile ?: return deniedDocumentResource()
        val asset = File(root, path.trimStart('/')).canonicalFile
        if (!asset.path.startsWith(root.path + File.separator) || !asset.isFile ||
            asset.length() !in 1..FormattedBook.MAX_IMAGE.toLong()) return deniedDocumentResource()
        val mime = when (asset.extension.lowercase()) {
            "css" -> "text/css"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "bmp" -> "image/bmp"
            "woff" -> "font/woff"
            "woff2" -> "font/woff2"
            "ttf" -> "font/ttf"
            "otf" -> "font/otf"
            else -> return deniedDocumentResource()
        }
        val bytes = asset.inputStream().use { it.readBounded(FormattedBook.MAX_IMAGE) }
        WebResourceResponse(mime, if (mime == "text/css") "UTF-8" else null, ByteArrayInputStream(bytes))
    } catch (error: Exception) {
        Log.w("AQLAM", "Could not read document asset", error)
        deniedDocumentResource()
    }
}

@Composable
internal fun FormattedDocumentDialog(
    file: File,
    arabic: Boolean,
    initialFraction: Float,
    onPosition: (Float) -> Unit,
    onTextMode: () -> Unit,
    onInteraction: () -> Unit,
    external: @Composable () -> Unit,
    close: () -> Unit,
) {
    var failure by remember(file) { mutableStateOf(false) }
    val document by produceState<FormattedDocument?>(null, file) {
        value = withContext(Dispatchers.IO) {
            try {
                FormattedBook.read(file)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w("AQLAM", "Could not render formatted document", error)
                null
            } catch (error: LinkageError) {
                Log.w("AQLAM", "Formatted reader unavailable on this Android runtime", error)
                null
            }
        }
        failure = value == null
    }
    val latestPosition by rememberUpdatedState(onPosition)
    val latestInteraction by rememberUpdatedState(onInteraction)
    var web by remember(file) { mutableStateOf<EpubPositionWebView?>(null) }
    var toc by remember(file) { mutableStateOf(false) }
    fun finish(action: () -> Unit) {
        web?.flush()
        action()
    }
    DisposableEffect(file) {
        onDispose {
            web?.flush()
            web?.release()
        }
    }
    Dialog(onDismissRequest = { finish(close) }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (arabic) "عرض منسّق" else "Formatted view", Modifier.weight(1f))
                    external()
                }
                val content = document
                if (content == null) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        if (!failure) CircularProgressIndicator()
                        else Column(
                            Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(if (arabic) "تعذر عرض التنسيق. جرّب العرض النصي أو تطبيقاً خارجياً."
                            else "Formatting could not be displayed. Try text mode or an external viewer.")
                        }
                    }
                } else {
                    AndroidView(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        factory = { context ->
                            EpubPositionWebView(context) { latestPosition(it.fraction) }.apply {
                                settings.javaScriptEnabled = false
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                settings.domStorageEnabled = false
                                settings.setSupportZoom(true)
                                settings.builtInZoomControls = true
                                settings.displayZoomControls = false
                                webViewClient = object : WebViewClient() {
                                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                                        documentResponse(file, content, request.url)

                                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                        val uri = request.url
                                        return uri.scheme != "https" || uri.host != DOCUMENT_HOST ||
                                            uri.path != "/document" || uri.fragment == null
                                    }

                                    override fun onPageFinished(view: WebView, url: String) {
                                        this@apply.finished(url)
                                    }
                                }
                                setOnTouchListener { _, event ->
                                    if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN ||
                                        event.actionMasked == android.view.MotionEvent.ACTION_MOVE) {
                                        latestInteraction()
                                        markUserTouch()
                                    }
                                    false
                                }
                                web = this
                                showChapter(DOCUMENT_URL, 0, initialFraction)
                            }
                        },
                    )
                    if (toc) AlertDialog(
                        onDismissRequest = { toc = false },
                        title = { Text(if (arabic) "فهرس المستند" else "Document contents") },
                        text = {
                            LazyColumn(Modifier.heightIn(max = 440.dp)) {
                                items(content.headings, key = { it.id }) { heading ->
                                    TextButton(
                                        modifier = Modifier.padding(start = ((heading.level - 1) * 8).dp),
                                        onClick = {
                                            latestInteraction()
                                            web?.markUserTouch()
                                            web?.loadUrl("$DOCUMENT_URL#${heading.id}")
                                            toc = false
                                        },
                                    ) { Text(heading.title) }
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { toc = false }) { Text(if (arabic) "إغلاق" else "Close") }
                        },
                    )
                }
                HorizontalDivider()
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { finish(close) }) { Text(if (arabic) "رجوع" else "Back") }
                    TextButton(enabled = !content?.headings.isNullOrEmpty(), onClick = { toc = true }) {
                        Text(if (arabic) "الفهرس" else "Contents")
                    }
                    TextButton(onClick = { finish(onTextMode) }) { Text(if (arabic) "نصي" else "Text") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { web?.zoomOut() }) { Text("−") }
                    TextButton(onClick = { web?.zoomIn() }) { Text("+") }
                }
            }
        }
    }
}
