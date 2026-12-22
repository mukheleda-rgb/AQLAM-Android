package com.aqlam.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
internal fun ReaderEdgeIndicator(
    progress: Float,
    positiveSide: Boolean,
    vertical: Boolean,
    description: String,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Canvas(modifier.size(44.dp).semantics { contentDescription = description }) {
        val radius = size.minDimension / 2f - 2.dp.toPx()
        val stroke = 2.5.dp.toPx()
        drawCircle(colors.surface.copy(alpha = .96f), radius)
        drawCircle(colors.primary.copy(alpha = .18f), radius, style = Stroke(stroke))
        drawArc(
            color = colors.primary,
            startAngle = -90f,
            sweepAngle = progress.coerceIn(0f, 1f) * 360f,
            useCenter = false,
            topLeft = center - Offset(radius, radius),
            size = Size(radius * 2f, radius * 2f),
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
        val direction = if (positiveSide) 1f else -1f
        val axis = if (vertical) Offset(0f, direction) else Offset(direction, 0f)
        val cross = Offset(-axis.y, axis.x)
        val tip = center + axis * 7.dp.toPx()
        val tail = center - axis * 7.dp.toPx()
        val shoulder = tip - axis * 5.dp.toPx()
        drawLine(colors.onSurface, tail, tip, stroke, StrokeCap.Round)
        drawLine(colors.onSurface, shoulder + cross * 5.dp.toPx(), tip, stroke, StrokeCap.Round)
        drawLine(colors.onSurface, shoulder - cross * 5.dp.toPx(), tip, stroke, StrokeCap.Round)
    }
}
