package com.aqlam.reader

import kotlin.math.abs

/** Pure scroll and visual policy shared by the navigation shell and its tests. */
internal object HeaderCollapse {
    data class Scroll(val fraction: Float, val consumed: Float)
    data class Frame(val height: Float, val titleSize: Float, val titleAlpha: Float, val effectsAlpha: Float)

    fun expandedHeight(viewportHeight: Float): Float {
        return (viewportHeight * .24f).coerceIn(0f, 128f)
    }

    fun scroll(fraction: Float, dx: Float, dy: Float, heightPx: Float): Scroll {
        val current = fraction.coerceIn(0f, 1f)
        if (heightPx <= 0f || dy == 0f || abs(dx) >= abs(dy)) {
            return Scroll(current, 0f)
        }
        val next = (current - dy / heightPx).coerceIn(0f, 1f)
        return Scroll(next, (current - next) * heightPx)
    }

    fun frame(fraction: Float, expandedHeight: Float): Frame {
        val progress = fraction.coerceIn(0f, 1f)
        val shrink = (progress / .5f).coerceIn(0f, 1f)
        val expandedSize = (expandedHeight * .39f).coerceIn(20f, 48f)
        return Frame(
            height = expandedHeight * (1f - progress),
            titleSize = expandedSize + (26f - expandedSize) * shrink,
            titleAlpha = (1f - ((progress - .5f) / .5f)).coerceIn(0f, 1f),
            effectsAlpha = (1f - progress / .4f).coerceIn(0f, 1f),
        )
    }
}
