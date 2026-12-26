package net.interstellarai.leavenow.stops

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.ui.LineBadges
import net.interstellarai.leavenow.ui.lineColours
import net.interstellarai.leavenow.walk.wholeMinutes
import kotlin.math.ceil

/** With less room than this, departures a few minutes apart would run together, so the line scrolls instead. */
private val roomPerMinute = 10.dp
private val barHeight = 8.dp
private val stemWidth = 2.dp
private val stemHeight = 12.dp
private val badgeGap = 4.dp
private const val BADGE_ROWS = 3

private class Upcoming(val lines: List<String>, val secondsLeft: Long, val catchable: Boolean?)

/**
 * The [rows] that are still to come and have a live time, along a line from now on. The first [walkSeconds] of it,
 * which include the buffer, are marked, unless they are unknown. Where departures are too close together, some have
 * only a mark without their badge.
 */
@Composable
internal fun TimeLine(rows: List<BoardState.Row>, mode: TransportMode, walkSeconds: Int?) {
    val departures = rows.mapNotNull { row ->
        row.secondsLeft?.takeIf { it >= 0 }?.let { Upcoming(row.departure.lines, it, row.catchable) }
    }
    if (departures.isEmpty()) return
    val last = departures.maxOf { it.secondsLeft }
    val description = description(departures, walkSeconds)
    BoxWithConstraints(Modifier.fillMaxWidth().semantics { contentDescription = description }) {
        // Not by the walk, which from abroad would be wider than Compose can lay out.
        val width = maxOf(maxWidth, roomPerMinute * minutesShown(last))
        Box(Modifier.horizontalScroll(rememberScrollState())) {
            Line(departures, mode, walkSeconds, minutesShown(maxOf(last, walkSeconds?.toLong() ?: 0)), Modifier.width(width))
        }
    }
}

/** A tenth more than [seconds], and at least one, in whole minutes. */
private fun minutesShown(seconds: Long): Int = ceil(seconds * 1.1 / 60).toInt().coerceAtLeast(1)

@Composable
private fun description(departures: List<Upcoming>, walkSeconds: Int?): String {
    val walk = walkSeconds?.let { stringResource(R.string.time_line_walk, wholeMinutes(it)) }
    val each = departures.map { departure ->
        val names = departure.lines.joinToString(" · ")
        val minutes = departure.secondsLeft / 60
        val arrival = if (minutes == 0L) {
            stringResource(R.string.time_line_due, names)
        } else {
            stringResource(R.string.time_line_departure, names, minutes)
        }
        val verdict = when (departure.catchable) {
            true -> R.string.time_line_catchable
            false -> R.string.time_line_too_soon
            null -> R.string.time_line_unjudged
        }
        stringResource(verdict, arrival)
    }
    return (listOfNotNull(walk) + each).joinToString(" ")
}

@Composable
private fun Line(departures: List<Upcoming>, mode: TransportMode, walkSeconds: Int?, minutes: Int, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val dark = isSystemInDarkTheme()
    Layout(
        listOf(
            {
                Bar(colors.primaryContainer)
                if (walkSeconds != null) Bar(colors.onSurface)
            },
            {
                for (departure in departures) {
                    // The darkest colours do not show on the dark theme's background.
                    val colour = if (dark) colors.outline else lineColours(mode, departure.lines.first()).background
                    Box(Modifier.background(colour))
                }
            },
            { for (departure in departures) LineBadges(departure.lines, mode, hollow = departure.catchable == false) },
            {
                Label(stringResource(R.string.time_line_now), colors.onSurface)
                Label(stringResource(R.string.board_minutes, minutes), colors.onSurfaceVariant)
                if (walkSeconds != null) {
                    Label(stringResource(R.string.board_minutes, wholeMinutes(walkSeconds)), colors.onSurface)
                }
            },
        ),
        modifier,
    ) { (bars, stems, badges, labels), constraints ->
        val width = constraints.maxWidth
        val loose = Constraints(maxWidth = width)
        fun xAt(seconds: Long) = (width * seconds / (minutes * 60L)).toInt()

        val shownBadges = badges.map { it.measure(loose) }
        val gap = badgeGap.roundToPx()
        val badgeStarts = shownBadges.mapIndexed { index, badge ->
            (xAt(departures[index].secondsLeft) - badge.width / 2).coerceIn(0, width - badge.width)
        }
        val badgeRows = rowsWithoutOverlap(badgeStarts.zip(shownBadges) { start, badge -> start until start + badge.width + gap })
        val rowHeight = shownBadges.maxOf { it.height }
        val rowsAbove = badgeRows.filterNotNull().max()
        val barTop = (rowHeight + gap) * rowsAbove + rowHeight + stemHeight.roundToPx()

        val stemsPlaced = stems.mapIndexed { index, stem ->
            val height = stemHeight.roundToPx() + (rowHeight + gap) * (badgeRows[index] ?: 0)
            stem.measure(Constraints.fixed(stemWidth.roundToPx(), height))
        }
        val walkEnd = walkSeconds?.let { xAt(it.toLong()) }
        val barsPlaced = bars.zip(listOfNotNull(width, walkEnd)) { bar, length ->
            bar.measure(Constraints.fixed(length, barHeight.roundToPx()))
        }
        val shownLabels = labels.map { it.measure(loose) }
        val labelTop = barTop + barHeight.roundToPx() + gap

        layout(width, labelTop + shownLabels.maxOf { it.height }) {
            barsPlaced.forEach { it.placeRelative(0, barTop) }
            stemsPlaced.forEachIndexed { index, stem ->
                val x = xAt(departures[index].secondsLeft) - stem.width / 2
                stem.placeRelative(x.coerceIn(0, width - stem.width), barTop - stem.height)
            }
            shownBadges.forEachIndexed { index, badge ->
                val row = badgeRows[index] ?: return@forEachIndexed
                val bottom = barTop - stemHeight.roundToPx() - (rowHeight + gap) * row
                badge.placeRelative(badgeStarts[index], bottom - badge.height)
            }
            val now = shownLabels[0]
            val end = shownLabels[1]
            val walk = shownLabels.getOrNull(2)
            now.placeRelative(0, labelTop)
            val afterNow = now.width + 2 * gap
            val walkStart = if (walk == null || walkEnd == null) {
                0
            } else {
                (walkEnd - walk.width / 2).coerceAtMost(width - walk.width).coerceAtLeast(afterNow)
            }
            walk?.placeRelative(walkStart, labelTop)
            val taken = if (walk == null) afterNow else walkStart + walk.width + 2 * gap
            if (width - end.width >= taken) end.placeRelative(width - end.width, labelTop)
        }
    }
}

@Composable
private fun Bar(colour: Color) = Box(Modifier.background(colour, RoundedCornerShape(barHeight / 2)))

@Composable
private fun Label(text: String, colour: Color) =
    Text(text, color = colour, maxLines = 1, style = MaterialTheme.typography.labelMedium)

/** For each of [spans] the lowest row, from 0, in which it covers none before it. Null when there is no such row. */
private fun rowsWithoutOverlap(spans: List<IntRange>): List<Int?> {
    val rows = List(BADGE_ROWS) { mutableListOf<IntRange>() }
    return spans.map { span ->
        val free = rows.indexOfFirst { row -> row.all { it.last < span.first || span.last < it.first } }
        if (free >= 0) rows[free] += span
        free.takeIf { it >= 0 }
    }
}
