package com.aqlam.reader

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.PowerManager
import android.util.LruCache
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

private const val THUMB_EDGE = 440
private const val COVER_BYTES = 24L * 1024 * 1024
private const val COVER_FILES = 350
private const val BACKGROUND_PIXELS = 4_500_000L
private const val MAX_CACHE_COVER_BYTES = 2L * 1024 * 1024

private class BitmapCache(bytes: Int) : LruCache<String, Bitmap>(bytes) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
}

private object AqlamImages {
    private val covers = BitmapCache(10 * 1024 * 1024)
    private val backgrounds = BitmapCache(36 * 1024 * 1024)
    private val stripes = Array(32) { Mutex() }
    private val decodes = Semaphore(2)
    private val trimLock = Any()

    fun trimMemory() {
        covers.evictAll()
        backgrounds.evictAll()
    }

    private suspend fun coalesce(key: String, load: () -> Bitmap?): Bitmap? =
        stripes[(key.hashCode() and Int.MAX_VALUE) % stripes.size].withLock {
            decodes.withPermit { load() }
        }

    suspend fun cover(
        context: Context, path: String, modified: Long, size: Long, customFile: File, decode: () -> Bitmap?,
    ): Bitmap? = withContext(Dispatchers.IO) {
        val stamp = if (customFile.isFile) customFile.lastModified() else -1L
        val length = if (stamp != -1L) customFile.length() else -1L
        val key = aqlamCoverKey(path, modified, size, stamp, length)
        covers.get(key) ?: coalesce(key) {
            covers.get(key) ?: run {
                val folder = File(context.cacheDir, "covers")
                val file = File(folder, "$key.jpg")
                val cached = if (file.length() in 1..MAX_CACHE_COVER_BYTES) file.decodeBitmap(THUMB_EDGE, THUMB_EDGE, THUMB_EDGE.toLong() * THUMB_EDGE) else null
                if (cached != null) {
                    file.setLastModified(System.currentTimeMillis())
                    covers.put(key, cached)
                    cached
                } else {
                    if (file.exists()) file.delete()
                    val raw = (if (stamp != -1L) customFile.decodeBitmap(THUMB_EDGE, THUMB_EDGE, 500_000L) else null)
                        ?: safeBitmap(decode)
                    val result = raw?.fitCover()
                    if (result != null) {
                        covers.put(key, result)
                        writeCover(folder, file, result)
                    }
                    result
                }
            }
        }
    }

    suspend fun background(file: File, width: Int, height: Int, revision: Int): Bitmap? = withContext(Dispatchers.IO) {
        if (!file.isFile) return@withContext null
        val boundW = width.coerceIn(1, 3072)
        val boundH = height.coerceIn(1, 3072)
        val key = "${file.absolutePath}|${file.lastModified()}|${file.length()}|$boundW|$boundH|$revision"
        backgrounds.get(key) ?: coalesce(key) {
            backgrounds.get(key) ?: file.decodeBitmap(boundW, boundH, BACKGROUND_PIXELS)?.also {
                backgrounds.put(key, it)
            }
        }
    }

    private fun writeCover(folder: File, target: File, bitmap: Bitmap) {
        synchronized(trimLock) {
            var temporary: File? = null
            try {
                if (!folder.isDirectory && !folder.mkdirs()) return
                val output = File.createTempFile("cover-", ".tmp", folder)
                temporary = output
                val ok = FileOutputStream(output).use { stream ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 86, stream)
                }
                if (ok && output.length() in 1..MAX_CACHE_COVER_BYTES && output.renameTo(target)) {
                    trim(folder)
                }
            } catch (e: Exception) {
                android.util.Log.w("AQLAM", "Could not cache cover on disk", e)
            } finally {
                temporary?.delete()
            }
        }
    }

    private fun trim(folder: File) {
        val entries = folder.listFiles().orEmpty().filter { it.name.endsWith(".jpg") }
            .sortedByDescending { it.lastModified() }
        var bytes = 0L
        entries.forEachIndexed { index, file ->
            bytes += file.length()
            if (index >= COVER_FILES || bytes > COVER_BYTES) file.delete()
        }
    }
}

private inline fun safeBitmap(load: () -> Bitmap?): Bitmap? = try {
    load()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    android.util.Log.w("AQLAM", "Could not decode a library image", e)
    null
} catch (e: OutOfMemoryError) {
    android.util.Log.w("AQLAM", "Insufficient memory to decode a library image", e)
    null
}

private fun File.decodeBitmap(w: Int, h: Int, maxPixels: Long): Bitmap? = safeBitmap {
    if (!isFile) return@safeBitmap null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@safeBitmap null
    val sample = aqlamImageSample(bounds.outWidth, bounds.outHeight, w, h, maxPixels)
    BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
}

private fun Bitmap.fitCover(): Bitmap? = safeBitmap {
    val largest = maxOf(width, height)
    if (largest <= THUMB_EDGE) this
    else {
        val w = (width.toLong() * THUMB_EDGE / largest).toInt().coerceAtLeast(1)
        val h = (height.toLong() * THUMB_EDGE / largest).toInt().coerceAtLeast(1)
        Bitmap.createScaledBitmap(this, w, h, true)
    }
}

@Composable
internal fun rememberCachedAqlamCover(
    context: Context, path: String, modified: Long, size: Long, customFile: File, revision: Int = 0,
    decode: () -> Bitmap?,
): State<Bitmap?> {
    val latest by rememberUpdatedState(decode)
    return key(path, modified, size, customFile, revision) {
        produceState<Bitmap?>(null) {
            value = AqlamImages.cover(context.applicationContext, path, modified, size, customFile, latest)
        }
    }
}

@Composable
internal fun rememberSampledAqlamBackground(
    file: File?, viewportWidthPx: Int, viewportHeightPx: Int, revision: Int,
): State<Bitmap?> = key(file, viewportWidthPx, viewportHeightPx, revision) {
    produceState<Bitmap?>(null) {
        if (file != null) value = AqlamImages.background(file, viewportWidthPx, viewportHeightPx, revision)
    }
}

/** Use once near the pager; each tab can also gate effects by its settled page identity. */
@Composable
internal fun rememberAqlamMotionAllowed(
    visible: Boolean, paused: Boolean = false, reduceMotion: Boolean = false,
): Boolean {
    val context = LocalContext.current
    val power = remember(context) { context.getSystemService(PowerManager::class.java) }
    var powerSave by remember(power) { mutableStateOf(power?.isPowerSaveMode == true) }
    DisposableEffect(context, power) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                powerSave = power?.isPowerSaveMode == true
            }
        }
        val registered = runCatching {
            ContextCompat.registerReceiver(context, receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED)
        }.isSuccess
        onDispose { if (registered) runCatching { context.unregisterReceiver(receiver) } }
    }
    val owner = context as? LifecycleOwner
    var resumed by remember(owner) {
        mutableStateOf(owner?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) ?: true)
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { source, _ ->
            resumed = source.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose { owner?.lifecycle?.removeObserver(observer) }
    }
    return aqlamMotionAllowed(visible, paused || !resumed, reduceMotion, powerSave)
}

internal fun trimAqlamVisualMemory() = AqlamImages.trimMemory()
