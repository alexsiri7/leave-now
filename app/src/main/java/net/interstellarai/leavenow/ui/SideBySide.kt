package net.interstellarai.leavenow.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp

/**
 * [end] takes the width it needs and [start] the rest. With large text, or where a word in [start] would not fit in
 * that rest, [end] goes below.
 */
@Composable
internal fun SideBySide(modifier: Modifier = Modifier, start: @Composable () -> Unit, end: @Composable () -> Unit) {
    Layout(listOf(start, end), modifier) { (startParts, endParts), constraints ->
        val width = constraints.maxWidth
        val endPlaced = endParts.map { it.measure(Constraints(maxWidth = width)) }
        val endWidth = endPlaced.maxOf { it.width }
        val endHeight = endPlaced.sumOf { it.height }

        val widthBesideEnd = width - endWidth - 12.dp.roundToPx()
        val longestWord = startParts.maxOf { it.minIntrinsicWidth(Constraints.Infinity) }
        val stacked = fontScale >= 1.5f || longestWord > widthBesideEnd

        val startPlaced = startParts.map { it.measure(Constraints(maxWidth = if (stacked) width else widthBesideEnd)) }
        val startHeight = startPlaced.sumOf { it.height }
        val belowStart = startHeight + 8.dp.roundToPx()
        // Compose centres a layout that reports more than its space, which would hide the top.
        val height = constraints.constrainHeight(if (stacked) belowStart + endHeight else maxOf(startHeight, endHeight))

        layout(width, height) {
            var startY = if (stacked) 0 else Alignment.CenterVertically.align(startHeight, height).coerceAtLeast(0)
            startPlaced.forEach {
                it.placeRelative(0, startY)
                startY += it.height
            }
            var endY = if (stacked) belowStart else Alignment.CenterVertically.align(endHeight, height)
            endPlaced.forEach {
                it.placeRelative(if (stacked) 0 else width - it.width, endY)
                endY += it.height
            }
        }
    }
}
