package com.aqlam.reader

internal enum class AqlamBackgroundMode { PER_TAB, UNIFIED, PANORAMA }

internal fun aqlamBackgroundMode(panoramic: Boolean, unified: Boolean): AqlamBackgroundMode = when {
    panoramic -> AqlamBackgroundMode.PANORAMA
    unified -> AqlamBackgroundMode.UNIFIED
    else -> AqlamBackgroundMode.PER_TAB
}

// No write on read: existing explicit selections (including System) retain their values.
internal fun aqlamFontChoice(saved: Int?): Int = saved?.coerceIn(0, 5) ?: 0
