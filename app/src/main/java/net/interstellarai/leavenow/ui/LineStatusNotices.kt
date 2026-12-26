package net.interstellarai.leavenow.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.tfl.Disruption
import net.interstellarai.leavenow.tfl.Line
import net.interstellarai.leavenow.tfl.LineStatus
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.statusIn

/** TfL's reasons run to hundreds of characters, and the departures below matter more. */
private const val REASON_LINES = 3

/** One notice for all the lines with the same status, and none for good service. [statuses] are by line ID. */
@Composable
internal fun LineStatusNotices(lines: List<Line>, statuses: Map<String, LineStatus>) {
    for ((group, linesInGroup) in lines.groupBy { it.mode to it.statusIn(statuses) }) {
        val (mode, status) = group
        val names = linesInGroup.map { it.name }.distinct()
        when (status) {
            is LineStatus.Reported ->
                if (status.disruptions.isNotEmpty()) key(mode, names) { DisruptionNotice(names, mode, status) }
            LineStatus.Unavailable ->
                LineBadges(names, mode) { Text(stringResource(R.string.line_status_unavailable)) }
            null -> LineBadges(names, mode) { Text(stringResource(R.string.line_status_checking)) }
        }
    }
}

@Composable
private fun DisruptionNotice(lines: List<String>, mode: TransportMode, status: LineStatus.Reported) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val reasons = status.disruptions.mapNotNull(Disruption::reason).distinct()
    val onClickLabel = stringResource(if (expanded) R.string.line_status_show_less else R.string.line_status_show_all)
    Column(
        Modifier.fillMaxWidth()
            .clickable(enabled = reasons.isNotEmpty(), onClickLabel = onClickLabel) { expanded = !expanded },
        Arrangement.spacedBy(4.dp),
    ) {
        LineBadges(lines, mode) { DisruptionLabels(listOf(status)) }
        reasons.forEach {
            Text(
                it,
                maxLines = if (expanded) Int.MAX_VALUE else REASON_LINES,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** Says nothing about a status that is unavailable or not read yet, which [LineStatusNotices] does. */
@Composable
internal fun DisruptionLabels(statuses: List<LineStatus?>) =
    statuses.filterIsInstance<LineStatus.Reported>()
        .flatMap { it.disruptions }
        .map(Disruption::status).distinct()
        .forEach { WarningLabel(it) }
