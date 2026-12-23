package com.aqlam.reader

import kotlin.math.floor
import kotlin.math.sqrt

/** Bound the native allocation below the 24 MiB reader cache, including zoomed pages. */
internal object PdfRenderBudget {
    const val MAX_DIMENSION = 3600
    const val MAX_PIXELS = 5_000_000L

    data class Size(val width: Int, val height: Int)

    fun fit(sourceWidth: Int, sourceHeight: Int, requestedWidth: Int): Size {
        require(sourceWidth > 0 && sourceHeight > 0 && requestedWidth > 0)
        val width = sourceWidth.toDouble()
        val height = sourceHeight.toDouble()
        val scale = minOf(
            requestedWidth / width,
            MAX_DIMENSION / width,
            MAX_DIMENSION / height,
            sqrt(MAX_PIXELS / (width * height)),
        )
        val scaledWidth = floor(width * scale).toInt().coerceIn(1, MAX_DIMENSION)
        val scaledHeight = floor(height * scale).toInt().coerceIn(1, MAX_DIMENSION)
        return Size(scaledWidth, scaledHeight)
    }
}
