package net.interstellarai.leavenow.stops

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.stops.WalkRecordingViewModel.State
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The walk being timed or waiting for a decision, if any, and that one could not be started. Not to be shown beside a
 * stop's form, since saving that would undo a walk time accepted meanwhile.
 */
@Composable
internal fun WalkRecordingStatus(viewModel: WalkRecordingViewModel) {
    val state by viewModel.state.collectAsState()
    val notStored by viewModel.notStored.collectAsState()
    when (val shown = state) {
        State.Loading, State.None -> Unit
        State.Unreadable -> Failed(stringResource(R.string.recording_unreadable), viewModel::discard)
        is State.Shown -> {
            val recordedSeconds = shown.recording.recordedSeconds
            if (recordedSeconds == null) Running(shown, viewModel) else Result(shown, recordedSeconds, viewModel)
        }
    }
    if (notStored) NotStored(viewModel::dismissNotStored)
}

@Composable
private fun Running(shown: State.Shown, viewModel: WalkRecordingViewModel) {
    var elapsed by remember(shown.recording) { mutableStateOf(viewModel.elapsed(shown.recording)) }
    LaunchedEffect(shown.recording) {
        while (true) {
            elapsed = viewModel.elapsed(shown.recording)
            delay(1.seconds)
        }
    }
    when (val time: Duration? = elapsed) {
        null -> Failed(stringResource(R.string.recording_restarted, shown.stop.name), viewModel::discard)
        else -> RecordingCard {
            Text(stringResource(R.string.recording_running, shown.stop.name))
            Text(DateUtils.formatElapsedTime(time.inWholeSeconds), style = MaterialTheme.typography.titleLarge)
            Button(viewModel::stop) { Text(stringResource(R.string.recording_stop)) }
        }
    }
}

@Composable
private fun Result(shown: State.Shown, recordedSeconds: Int, viewModel: WalkRecordingViewModel) = RecordingCard {
    Text(stringResource(R.string.recording_result, shown.stop.name, recordedSeconds))
    val current = shown.currentWalkSeconds
    Text(
        when {
            current == null -> stringResource(R.string.recording_no_current)
            shown.stop.exactWalkSeconds == null -> stringResource(R.string.recording_at_start, current)
            else -> stringResource(R.string.recording_current, current)
        },
    )
    if (shown.recording.canBeAccepted) {
        Button(viewModel::accept) { Text(stringResource(R.string.recording_accept)) }
    } else {
        Text(stringResource(R.string.recording_too_long, ACCEPTED_WALK_SECONDS.last))
    }
    Discard(viewModel::discard)
}

@Composable
private fun Failed(reason: String, onDiscard: () -> Unit) = RecordingCard {
    Text(reason)
    Discard(onDiscard)
}

@Composable
private fun Discard(onDiscard: () -> Unit) =
    TextButton(onDiscard) { Text(stringResource(R.string.recording_discard)) }

@Composable
private fun RecordingCard(content: @Composable () -> Unit) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
private fun NotStored(onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    text = { Text(stringResource(R.string.recording_not_stored)) },
    confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.close)) } },
)
