package com.aqlam.reader

import android.content.res.Resources
import android.graphics.BitmapFactory
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.sin

private val BuiltInBackground.drawable: Int
    get() = when (this) {
        BuiltInBackground.BLUE -> R.drawable.bundled_blue
        BuiltInBackground.WAVES -> R.drawable.bundled_waves
        BuiltInBackground.ARCS -> R.drawable.bundled_arcs
    }

private val BuiltInBackground.label: Int
    get() = when (this) {
        BuiltInBackground.BLUE -> R.string.wallpaper_blue
        BuiltInBackground.WAVES -> R.string.wallpaper_waves
        BuiltInBackground.ARCS -> R.string.wallpaper_arcs
    }

private val BackgroundFilter.label: Int
    get() = when (this) {
        BackgroundFilter.ORIGINAL -> R.string.wallpaper_original
        BackgroundFilter.TEAL -> R.string.wallpaper_teal
        BackgroundFilter.VIOLET -> R.string.wallpaper_violet
        BackgroundFilter.WARM -> R.string.wallpaper_warm
        BackgroundFilter.MONO -> R.string.wallpaper_mono
    }

@Composable
internal fun AqlamBuiltInBackdrop(
    background: BuiltInBackground,
    filter: BackgroundFilter,
    modifier: Modifier = Modifier,
    preview: Boolean = false,
) {
    val resources = LocalContext.current.resources
    val bitmap by produceState<ImageBitmap?>(null, resources, background, preview) {
        value = null
        value = withContext(Dispatchers.IO) {
            val options = BitmapFactory.Options().apply { inSampleSize = if (preview) 8 else 1 }
            try {
                BitmapFactory.decodeResource(resources, background.drawable, options)?.asImageBitmap().also {
                    if (it == null) Log.w("AQLAM", "Could not decode bundled wallpaper: ${background.id}")
                }
            } catch (failure: Resources.NotFoundException) {
                Log.w("AQLAM", "Could not load bundled wallpaper: ${background.id}", failure)
                null
            }
        }
    }
    val colorFilter = remember(filter) { wallpaperColorFilter(filter) }
    bitmap?.let {
        Image(it, null, modifier, contentScale = ContentScale.Crop, colorFilter = colorFilter)
    }
}

private fun wallpaperColorFilter(filter: BackgroundFilter): ColorFilter? {
    if (filter == BackgroundFilter.ORIGINAL) return null
    if (filter == BackgroundFilter.MONO) {
        return ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
    }
    val angle = Math.toRadians(filter.degrees.toDouble())
    val c = cos(angle).toFloat()
    val s = sin(angle).toFloat()
    // Luma-weighted hue rotation keeps black/white pixels neutral.
    return ColorFilter.colorMatrix(
        ColorMatrix(
            floatArrayOf(
                .213f + .787f * c - .213f * s, .715f - .715f * c - .715f * s,
                .072f - .072f * c + .928f * s, 0f, 0f,
                .213f - .213f * c + .143f * s, .715f + .285f * c + .140f * s,
                .072f - .072f * c - .283f * s, 0f, 0f,
                .213f - .213f * c - .787f * s, .715f - .715f * c + .715f * s,
                .072f + .928f * c + .072f * s, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            ),
        ),
    )
}

@Composable
internal fun AqlamBuiltInBackgroundSettings(
    labels: Resources,
    selection: BuiltInBackground?,
    filter: BackgroundFilter,
    onSelect: (BuiltInBackground?) -> Unit,
    onFilter: (BackgroundFilter) -> Unit,
) {
    Text(labels.getString(R.string.wallpaper_built_in), style = MaterialTheme.typography.titleMedium)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BuiltInBackground.entries.forEach { background ->
            Column {
                AqlamBuiltInBackdrop(
                    background,
                    filter,
                    Modifier.width(84.dp).height(86.dp).clip(RoundedCornerShape(12.dp)),
                    preview = true,
                )
                FilterChip(
                    selected = selection == background,
                    onClick = { onSelect(background) },
                    label = { Text(labels.getString(background.label)) },
                )
            }
        }
    }
    var filtersOpen by remember { mutableStateOf(false) }
    Column {
        Column {
            val name = labels.getString(filter.label)
            OutlinedButton(onClick = { filtersOpen = true }, enabled = selection != null) {
                Text(labels.getString(R.string.wallpaper_filter_format, name))
            }
            DropdownMenu(expanded = filtersOpen, onDismissRequest = { filtersOpen = false }) {
                BackgroundFilter.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(labels.getString(option.label)) },
                        onClick = {
                            onFilter(option)
                            filtersOpen = false
                        },
                    )
                }
            }
        }
        TextButton(onClick = { onSelect(null) }, enabled = selection != null) {
            Text(labels.getString(R.string.wallpaper_custom))
        }
    }
}
