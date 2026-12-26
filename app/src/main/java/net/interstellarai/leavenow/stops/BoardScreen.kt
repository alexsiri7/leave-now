package net.interstellarai.leavenow.stops

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.alarm.AlarmSession
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.LineStatus
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.isRetried
import net.interstellarai.leavenow.tfl.linesOf
import net.interstellarai.leavenow.tfl.statusIn
import net.interstellarai.leavenow.ui.DisruptionLabels
import net.interstellarai.leavenow.ui.LineBadges
import net.interstellarai.leavenow.ui.LineStatusNotices
import net.interstellarai.leavenow.ui.SideBySide
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@Composable
internal fun Board(
    stop: SavedStop,
    viewModel: BoardViewModel,
    walkRecording: WalkRecordingViewModel,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onOpenSettings: () -> Unit,
    onStartAlarm: (AlarmSession) -> Unit,
) {
    var now by remember { mutableStateOf(Clock.System.now()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(stop, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch {
                while (true) {
                    now = Clock.System.now()
                    delay(1.seconds)
                }
            }
            viewModel.show(stop)
        }
    }
    val shown by viewModel.state.collectAsState()
    val state = shown?.showing(stop) ?: BoardState(stop)
    val statuses by viewModel.statuses.collectAsState()
    val recordingState by walkRecording.state.collectAsState()
    LazyColumn {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                WalkRecordingStatus(walkRecording)
                TitleWithBack(stop.name, onBack)
                FlowRow {
                    TextButton(onEdit) { Text(stringResource(R.string.edit_saved_title)) }
                    val walk = state.walk
                    // The recording is compared with the walk time known now, so not before that is worked out.
                    if (recordingState == WalkRecordingViewModel.State.None && walk != BoardState.Walk.WorkingOut) {
                        TextButton({ walkRecording.start(stop, (walk as? BoardState.Walk.Known)?.seconds) }) {
                            Text(stringResource(R.string.recording_start))
                        }
                    }
                }
                WalkTime(state, onOpenSettings)
                Freshness(state.loaded?.at, state.failure, now, onOpenSettings)
                LineStatusNotices(state.lines, statuses)
                if (state.served == null) {
                    val text =
                        if (state.servedFailed) R.string.line_status_others_unavailable else R.string.line_status_checking
                    Text(stringResource(text))
                }
                if (state.loaded?.departures?.isEmpty() == true) Text(stringResource(R.string.board_empty))
            }
        }
        items(state.rows(now)) { row ->
            DepartureRow(
                row,
                stop.mode,
                canStartAlarm = state.alarmFor(row.departure, now) != null,
                onStartAlarm = { state.alarmFor(row.departure, Clock.System.now())?.let(onStartAlarm) },
                statuses = statuses,
            )
        }
    }
}

@Composable
private fun WalkTime(state: BoardState, onOpenSettings: () -> Unit) {
    when (val walk = state.walk) {
        is BoardState.Walk.Known -> state.settings?.let {
            Text(stringResource(R.string.board_walk, walk.seconds, it.bufferSeconds))
        }
        BoardState.Walk.WorkingOut -> Text(stringResource(R.string.board_walk_working_out))
        BoardState.Walk.LocationRefused -> {
            Text(stringResource(R.string.board_location_refused))
            TextButton(onOpenSettings) { Text(stringResource(R.string.settings_title)) }
        }
        BoardState.Walk.LocationUnavailable -> Text(stringResource(R.string.board_location_unavailable))
    }
}

/** How old the departures below are, which were [loadedAt], and why they are not newer. */
@Composable
internal fun Freshness(loadedAt: Instant?, failure: TflFailure?, now: Instant, onOpenSettings: () -> Unit) {
    if (loadedAt == null && failure == null) CircularProgressIndicator()
    loadedAt?.let { Text(age(now - it)) }
    failure?.let {
        Failure(it)
        if (it.isRetried) Text(stringResource(R.string.board_retrying))
        if (it == TflFailure.InvalidKey) {
            TextButton(onOpenSettings) { Text(stringResource(R.string.settings_title)) }
        }
    }
}

@Composable
private fun age(age: Duration) =
    if (age.inWholeMinutes < 1) {
        stringResource(R.string.board_updated_seconds, age.inWholeSeconds)
    } else {
        stringResource(R.string.board_updated_minutes, age.inWholeMinutes)
    }

@Composable
internal fun DepartureRow(
    row: BoardState.Row,
    mode: TransportMode,
    canStartAlarm: Boolean,
    onStartAlarm: () -> Unit,
    statuses: Map<String, LineStatus>,
    catchableLabel: String = stringResource(R.string.board_catchable),
) {
    val departure = row.departure
    val color =
        if (row.catchable == false) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f) else Color.Unspecified
    SideBySide(
        Modifier.fillMaxWidth().padding(vertical = 12.dp),
        start = {
            val destination = departure.destination ?: stringResource(R.string.board_destination_unknown)
            Text(destination, color = color, style = MaterialTheme.typography.titleMedium)
            LineBadges(departure.lines, mode) {
                if (departure.platforms.isNotEmpty()) {
                    Text(
                        departure.platforms.joinToString(" · "),
                        color = color,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                DisruptionLabels(departure.linesOf(mode).map { it.statusIn(statuses) })
            }
            if (canStartAlarm) TextButton(onStartAlarm) { Text(stringResource(R.string.alarm_set)) }
        },
        end = {
            Text(countdown(row), color = color, style = MaterialTheme.typography.titleMedium)
            if (departure.status != Departure.Status.Expected) {
                Text(scheduled(departure.time), color = color, style = MaterialTheme.typography.bodyMedium)
            }
            if (row.catchable == true) {
                Text(catchableLabel, color = MaterialTheme.colorScheme.primary)
            }
        },
    )
    HorizontalDivider()
}

@Composable
private fun countdown(row: BoardState.Row): String {
    val secondsLeft = row.secondsLeft
    return when {
        row.departure.status == Departure.Status.Cancelled -> stringResource(R.string.board_cancelled)
        secondsLeft == null -> stringResource(R.string.board_no_estimate)
        secondsLeft < 0 -> stringResource(R.string.board_time_passed)
        secondsLeft < 60 -> stringResource(R.string.board_due)
        else -> stringResource(R.string.board_minutes, secondsLeft / 60)
    }
}

@Composable
private fun scheduled(time: Instant) = stringResource(R.string.board_scheduled, clockTime(time))

@Composable
internal fun clockTime(time: Instant): String =
    DateUtils.formatDateTime(LocalContext.current, time.toEpochMilliseconds(), DateUtils.FORMAT_SHOW_TIME)
