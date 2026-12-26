package net.interstellarai.leavenow.map

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import kotlin.math.ceil

/** Draws labels as images, because the map can place nothing else so that they move with it and keep apart. */
@Composable
internal fun markerLabelDrawing(): (MarkerLabel) -> Bitmap {
    val measurer = rememberTextMeasurer()
    val colors = MaterialTheme.colorScheme
    val textStyle = MaterialTheme.typography.labelLarge
    val density = LocalDensity.current
    val densityDpi = LocalResources.current.displayMetrics.densityDpi
    return { label ->
        val badgeStyle = textStyle.copy(color = label.badgeColours.text, fontWeight = FontWeight.ExtraBold)
        drawLabel(
            measurer.measure(label.badge, badgeStyle),
            label.badgeColours.background,
            label.note?.let { measurer.measure(it, textStyle.copy(color = colors.onSurface)) },
            colors.surface,
            colors.outline,
            density,
        // The map takes from this how many pixels of the image are one of its own.
        ).apply { this.density = densityDpi }
    }
}

private fun drawLabel(
    badge: TextLayoutResult,
    badgeColour: Color,
    note: TextLayoutResult?,
    panel: Color,
    edge: Color,
    density: Density,
): Bitmap = with(density) {
    val inset = 5.dp.toPx()
    val gap = 8.dp.toPx()
    val line = 1.dp.toPx()
    val badgeSize = Size(
        maxOf(badge.size.width + 16.dp.toPx(), 38.dp.toPx()),
        maxOf(badge.size.height + 8.dp.toPx(), 30.dp.toPx()),
    )
    val noteWidth = if (note == null) 0f else gap + note.size.width + 7.dp.toPx()
    val size = Size(inset + badgeSize.width + noteWidth + inset, inset + badgeSize.height + inset)
    val corner = CornerRadius(14.dp.toPx())

    val bitmap = createBitmap(ceil(size.width).toInt(), ceil(size.height).toInt())
    CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(bitmap.asImageBitmap()), size) {
        fun middle(text: TextLayoutResult) = (size.height - text.size.height) / 2
        drawRoundRect(panel, cornerRadius = corner)
        drawRoundRect(
            edge,
            Offset(line / 2, line / 2),
            Size(size.width - line, size.height - line),
            corner,
            Stroke(line),
        )
        drawRoundRect(badgeColour, Offset(inset, inset), badgeSize, CornerRadius(8.dp.toPx()))
        drawText(badge, topLeft = Offset(inset + (badgeSize.width - badge.size.width) / 2, middle(badge)))
        note?.let { drawText(it, topLeft = Offset(inset + badgeSize.width + gap, middle(it))) }
    }
    bitmap
}
