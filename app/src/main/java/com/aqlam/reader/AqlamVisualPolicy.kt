package com.aqlam.reader

import java.security.MessageDigest

internal fun aqlamCoverKey(path: String, modified: Long, size: Long, customModified: Long, customSize: Long): String =
    MessageDigest.getInstance("SHA-256").digest(
        "$path\u0000$modified:$size:$customModified:$customSize:thumb-v1".toByteArray(Charsets.UTF_8)
    ).joinToString("") { "%02x".format(it) }

internal fun aqlamImageSample(
    sourceWidth: Int, sourceHeight: Int, wantedWidth: Int, wantedHeight: Int, maxPixels: Long,
): Int {
    if (sourceWidth <= 0 || sourceHeight <= 0) return 1
    val w = wantedWidth.coerceAtLeast(1)
    val h = wantedHeight.coerceAtLeast(1)
    var sample = 1
    while (sample < (1 shl 29)) {
        val currentWidth = (sourceWidth.toLong() + sample - 1L) / sample
        val currentHeight = (sourceHeight.toLong() + sample - 1L) / sample
        val nextSample = sample * 2L
        val targetSatisfied = sourceWidth / nextSample >= w && sourceHeight / nextSample >= h
        if (currentWidth * currentHeight <= maxPixels.coerceAtLeast(1L) && !targetSatisfied) break
        sample *= 2
    }
    return sample
}

internal fun aqlamMotionAllowed(visible: Boolean, paused: Boolean, reduceMotion: Boolean, powerSave: Boolean): Boolean =
    visible && !paused && !reduceMotion && !powerSave
