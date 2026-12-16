package com.aqlam.reader

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

/** Decorative layers only; the title itself keeps a stable layout and text appearance. */
@Composable
internal fun AqlamTitleBackdrop(accent: Color, secondary: Color, animate: Boolean, modifier: Modifier = Modifier) {
    val cycle = (2 * PI).toFloat()
    val phase = if (animate) {
        val transition = rememberInfiniteTransition(label = "aqlam-brand-backdrop")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = cycle,
            animationSpec = infiniteRepeatable(tween(5_200, easing = LinearEasing), RepeatMode.Restart),
            label = "waves-and-dots",
        )
    } else null
    val paths = remember { Array(3) { Path() } }
    Canvas(modifier) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val angle = phase?.value ?: 0.55f
        val intensity = if (animate) 1f else .72f
        for ((lane, path) in paths.withIndex()) {
            path.reset()
            for (i in 0..36) {
                val fraction = i / 36f
                val y = size.height * (.49f + lane * .07f) +
                    sin(fraction * (8f + lane * .8f) + angle + lane * .85f) * size.height * .075f
                val x = fraction * size.width
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, accent.copy(alpha = (.26f - lane * .045f) * intensity), style = Stroke(1.4.dp.toPx()))
        }
        for (i in 0..17) {
            val pulse = .5f + .5f * sin(angle + i * 1.43f)
            val seedX = .07f + ((i * 37) % 100) / 116f
            val seedY = .15f + ((i * 17) % 58) / 100f
            val x = size.width * (seedX + .045f * sin(angle + i * .77f))
            val y = size.height * (seedY + .065f * sin(angle + i * 1.13f))
            drawCircle(
                secondary.copy(alpha = (.07f + .21f * pulse) * intensity),
                (1.25f + (i % 3) * .42f).dp.toPx(), Offset(x, y),
            )
        }
    }
}
