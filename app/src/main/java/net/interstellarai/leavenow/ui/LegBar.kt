package net.interstellarai.leavenow.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.tfl.JourneyLeg
import kotlin.time.Duration

/** Shares [width] by weight among parts that together have [total]. */
private class Scale(val width: Int, val total: Long) {
    fun widthOf(weight: Long) = (width * weight / total).toInt()
}

/** The one with which parts fill [width], when those that need more than their share get their [smallest]. */
private fun scaleToFill(width: Int, weights: List<Long>, smallest: List<Int>): Scale {
    var sharing = weights.indices.toSet()
    while (true) {
        val scale = Scale(width - (weights.indices - sharing).sumOf { smallest[it] }, sharing.sumOf { weights[it] })
        val short = sharing.filter { scale.widthOf(weights[it]) < smallest[it] }
        if (short.isEmpty()) return scale
        sharing = sharing - short.toSet()
    }
}

/**
 * How wide each part is in a bar of [rows], which hold the indices of the parts. All follow [weights] on one scale, so
 * a row can end before [width], but each gets at least its [smallest]. All of those in a row must fit in [width], with
 * a [gap] between them.
 */
internal fun sharedWidths(
    rows: List<List<Int>>,
    width: Int,
    gap: Int,
    weights: List<Long>,
    smallest: List<Int>,
): List<Int> {
    val counted = weights.map { it.coerceAtLeast(1) }
    val scale = rows
        .map { scaleToFill(width - gap * (it.size - 1), it.map(counted::get), it.map(smallest::get)) }
        .minByOrNull { it.width.toDouble() / it.total } ?: return emptyList()
    return counted.zip(smallest) { weight, needed -> maxOf(needed, scale.widthOf(weight)) }
}

/** As many as fit go in each row. */
private fun rowsOf(smallest: List<Int>, gap: Int, width: Int): List<List<Int>> {
    val rows = mutableListOf<MutableList<Int>>()
    var used = 0
    for ((index, needed) in smallest.withIndex()) {
        if (rows.isEmpty() || used + gap + needed > width) {
            rows += mutableListOf(index)
            used = needed
        } else {
            rows.last() += index
            used += gap + needed
        }
    }
    return rows
}

/**
 * The parts of a journey, each as wide as it takes long, but never too narrow for its name. [firstWalk] is how long the
 * walk before [legs] takes, if there is one.
 */
@Composable
internal fun LegBar(firstWalk: Duration?, legs: List<JourneyLeg>, modifier: Modifier = Modifier) = Layout(
    {
        if (firstWalk != null) WalkPart()
        for (leg in legs) {
            when (leg) {
                is JourneyLeg.Walk -> WalkPart()
                is JourneyLeg.Ride -> RidePart(leg)
            }
        }
    },
    modifier,
) { parts, constraints ->
    val width = constraints.maxWidth
    val gap = 4.dp.roundToPx()
    val weights = (listOfNotNull(firstWalk) + legs.map { it.duration }).map { it.inWholeSeconds }
    val smallest = parts.map { it.maxIntrinsicWidth(Constraints.Infinity).coerceAtMost(width) }
    val indices = rowsOf(smallest, gap, width)
    val widths = sharedWidths(indices, width, gap, weights, smallest)
    val rows = indices.map { row ->
        val height = row.maxOf { parts[it].minIntrinsicHeight(widths[it]) }
        row.map { parts[it].measure(Constraints.fixed(widths[it], height)) }
    }
    layout(width, rows.sumOf { it.first().height } + gap * (rows.size - 1).coerceAtLeast(0)) {
        var y = 0
        for (row in rows) {
            var x = 0
            for (part in row) {
                part.placeRelative(x, y)
                x += part.width + gap
            }
            y += row.first().height + gap
        }
    }
}

private val partShape = RoundedCornerShape(9.dp)

@Composable
private fun Part(colour: Color, modifier: Modifier = Modifier, content: @Composable () -> Unit) = Box(
    modifier.background(colour, partShape)
        .defaultMinSize(34.dp, 34.dp)
        .padding(horizontal = 6.dp, vertical = 4.dp),
    Alignment.Center,
) { content() }

@Composable
private fun WalkPart() = Part(MaterialTheme.colorScheme.surfaceVariant) {
    val colour = MaterialTheme.colorScheme.onSurface
    Icon(painterResource(R.drawable.ic_walk), stringResource(R.string.walk), Modifier.size(18.dp), colour)
}

@Composable
private fun RidePart(ride: JourneyLeg.Ride) {
    val colors = MaterialTheme.colorScheme
    val colours = ride.line?.let { lineColours(it.mode, it.name) } ?: LineColours(colors.surfaceVariant, colors.onSurface)
    // As on a badge, whose darkest colours would merge into the dark theme's background.
    val border = if (isSystemInDarkTheme()) Modifier.border(1.dp, colors.outline, partShape) else Modifier
    Part(colours.background, border) {
        Text(
            ride.line?.name ?: ride.summary,
            color = colours.text,
            fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}
