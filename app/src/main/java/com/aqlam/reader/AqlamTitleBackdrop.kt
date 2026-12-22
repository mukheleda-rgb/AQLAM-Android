package com.aqlam.reader

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.sin

/** Same full-width waves and moving particles as the MMplayer brand header. */
@Composable
internal fun AqlamBrandTitle(accent: Color, secondary: Color, animate: Boolean, compact: Boolean) {
    val glow = if (animate) {
        val transition = rememberInfiniteTransition(label = "brandGlow")
        transition.animateFloat(.35f, 1f,
            infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Reverse),
            label = "brandGlowAlpha").value
    } else .66f
    Box(Modifier.fillMaxWidth().height(if (compact) 88.dp else 184.dp),
        contentAlignment = Alignment.Center) {
        AqlamTitleBackdrop(accent, secondary, animate, Modifier.matchParentSize(), glow)
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text("AQLAM",
                style = TextStyle(
                    brush = Brush.linearGradient(listOf(accent, secondary, accent)),
                    shadow = Shadow(color = accent.copy(alpha = glow * .85f), blurRadius = 22f),
                    fontSize = if (compact) 32.sp else 56.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = .25.sp,
                ))
            Text("by MOKHALAD",
                style = TextStyle(
                    brush = Brush.linearGradient(listOf(secondary, accent)),
                    shadow = Shadow(color = secondary.copy(alpha = glow * .55f), blurRadius = 10f),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Light,
                    letterSpacing = 1.7.sp,
                ))
        }
    }
}

@Composable
internal fun AqlamTitleBackdrop(
    accent: Color, secondary: Color, animate: Boolean, modifier: Modifier = Modifier, glow: Float = .66f,
) {
    val phaseState = if (animate) {
        val transition = rememberInfiniteTransition(label = "mira-backdrop")
        transition.animateFloat(0f, 6.28318f,
            infiniteRepeatable(tween(5200, easing = LinearEasing), RepeatMode.Restart),
            label = "mira-phase")
    } else null
    Canvas(modifier) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val phase = phaseState?.value ?: 0f
        for (wave in 0..3) {
            val path = Path()
            for (x in 0..size.width.toInt() step 5) {
                val y = size.height * (.48f + wave * .05f) +
                    sin(x / (28f + wave * 7f) + phase + wave * .8f) * size.height * .06f
                if (x == 0) path.moveTo(x.toFloat(), y) else path.lineTo(x.toFloat(), y)
            }
            drawPath(path, accent.copy(alpha = (.16f + (3 - wave) * .025f) * glow),
                style = Stroke(width = 1.5.dp.toPx()))
        }
        for (i in 0..26) {
            val x = (i * 43f + phase * 18f) % size.width
            val y = size.height * (.22f + ((i * 17) % 58) / 100f) + sin(phase + i * .7f) * 5f
            val alpha = (.16f + .15f * (.5f + .5f * sin(phase + i))) * glow
            drawCircle(secondary.copy(alpha = alpha), (1.2f + (i % 3) * .7f).dp.toPx(), Offset(x, y))
        }
    }
}
