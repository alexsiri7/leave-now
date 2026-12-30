package net.interstellarai.leavenow.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.ic_walk
import net.interstellarai.leavenow.journey_walk
import net.interstellarai.leavenow.tfl.JourneyLeg
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.walk.wholeMinutes
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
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
fun sharedWidths(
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

sealed interface BarPart {
    val duration: Duration

    data class Walk(override val duration: Duration) : BarPart

    /** [mode] is null when TfL names no line. */
    data class Ride(override val duration: Duration, val name: String, val mode: TransportMode?) : BarPart
}

/** [firstWalk] is how long the walk before [legs] takes, if there is one. */
@Composable
fun LegBar(firstWalk: Duration?, legs: List<JourneyLeg>, modifier: Modifier = Modifier) = LegBar(
    listOfNotNull(firstWalk?.let(BarPart::Walk)) + legs.map { leg ->
        when (leg) {
            is JourneyLeg.Walk -> BarPart.Walk(leg.duration)
            is JourneyLeg.Ride -> BarPart.Ride(leg.duration, leg.name, leg.line?.mode)
        }
    },
    modifier,
)

/** The parts of a journey, each as wide as it takes long, but never too narrow for its name. */
@Composable
fun LegBar(journey: List<BarPart>, modifier: Modifier = Modifier) = Layout(
    {
        for (part in journey) {
            when (part) {
                is BarPart.Walk -> WalkPart(part)
                is BarPart.Ride -> RidePart(part)
            }
        }
    },
    modifier,
) { parts, constraints ->
    val width = constraints.maxWidth
    val gap = 4.dp.roundToPx()
    val weights = journey.map { it.duration.inWholeSeconds }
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
private fun WalkPart(walk: BarPart.Walk) {
    val minutes = written(wholeMinutes(walk.duration.inWholeSeconds.toInt()))
    val description = stringResource(Res.string.journey_walk, minutes)
    Part(MaterialTheme.colorScheme.surfaceVariant, Modifier.clearAndSetSemantics { contentDescription = description }) {
        val colour = MaterialTheme.colorScheme.onSurface
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(Res.drawable.ic_walk), contentDescription = null, Modifier.size(18.dp), colour)
            Text(minutes, color = colour, maxLines = 1, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun RidePart(ride: BarPart.Ride) {
    val colors = MaterialTheme.colorScheme
    val colours = ride.mode?.let { lineColours(it, ride.name) } ?: LineColours(colors.surfaceVariant, colors.onSurface)
    // As on a badge, whose darkest colours would merge into the dark theme's background.
    val border = if (isSystemInDarkTheme()) Modifier.border(1.dp, colors.outline, partShape) else Modifier
    Part(colours.background, border) {
        Text(
            ride.name,
            color = colours.text,
            fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}
