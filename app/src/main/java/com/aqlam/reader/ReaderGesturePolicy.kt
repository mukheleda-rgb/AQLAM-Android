package com.aqlam.reader

import kotlin.math.abs

/** Pixel-space gesture math, independent of Compose and Android. */
internal object ReaderGesturePolicy {
    data class AxisMotion(val position: Float, val excess: Float)

    fun clamp(position: Float, extent: Float, zoom: Float): Float {
        val limit = (extent * (zoom - 1f) / 2f).coerceAtLeast(0f)
        return position.coerceIn(-limit, limit)
    }

    fun zoomAxis(
        position: Float, anchor: Float, movement: Float,
        oldZoom: Float, newZoom: Float, extent: Float,
    ): Float {
        val ratio = newZoom / oldZoom.coerceAtLeast(1f)
        return clamp(anchor + (position - anchor) * ratio + movement, extent, newZoom)
    }

    fun pan(position: Float, movement: Float, extent: Float, zoom: Float): AxisMotion {
        val requested = position + movement
        val bounded = clamp(requested, extent, zoom)
        return AxisMotion(bounded, requested - bounded)
    }

    fun pull(previous: Float, excess: Float, axisDelta: Float, crossDelta: Float): Float {
        if (axisDelta == 0f && crossDelta == 0f) return previous
        if (abs(axisDelta) <= abs(crossDelta) || excess == 0f) return 0f
        return if (previous * excess > 0f) previous + excess else excess
    }

    fun targetPage(index: Int, count: Int, pull: Float, vertical: Boolean, rtl: Boolean): Int? {
        if (pull == 0f) return null
        val next = if (vertical || !rtl) pull < 0f else pull > 0f
        return (index + if (next) 1 else -1).takeIf { it in 0 until count }
    }

    fun coast(position: Float, velocity: Float, extent: Float, zoom: Float): Float {
        return clamp(position + velocity.coerceIn(-6500f, 6500f) * .17f, extent, zoom)
    }
}
