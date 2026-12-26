package net.interstellarai.leavenow.stops

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.alarm.AlarmSession
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.preciseLocationAllowed
import net.interstellarai.leavenow.map.LondonMap
import net.interstellarai.leavenow.map.MapMarker
import net.interstellarai.leavenow.map.cameraAround
import net.interstellarai.leavenow.tfl.StopSearchResult
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.ui.MapPanel
import net.interstellarai.leavenow.ui.lineColours

@Composable
fun StopsScreen(
    viewModel: StopsViewModel,
    board: BoardViewModel,
    walkRecording: WalkRecordingViewModel,
    onOpenSettings: () -> Unit,
    onStartAlarm: (AlarmSession) -> Unit,
    onPlanJourney: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsState()
    BackHandler(enabled = state.screen.parent != null, onBack = viewModel::back)
    // The map on the home screen reaches the edges.
    val margin = if (state.screen == Screen.Saved) 0.dp else 16.dp
    Column(modifier.fillMaxSize().padding(margin), Arrangement.spacedBy(12.dp)) {
        when (val screen = state.screen) {
            Screen.Saved -> SavedStops(state, viewModel, walkRecording, onOpenSettings, onPlanJourney)
            is Screen.Board -> state.savedStops?.find { it.naptanId == screen.naptanId }?.let { stop ->
                Board(
                    stop,
                    board,
                    walkRecording,
                    viewModel::back,
                    { viewModel.editSaved(stop) },
                    onOpenSettings,
                    onStartAlarm,
                )
            }
            is Screen.Search -> Search(screen, viewModel)
            is Screen.Choose -> Choose(screen, state.savedStops.orEmpty(), viewModel)
            is Screen.Edit -> Edit(screen, viewModel)
        }
    }
}

@Composable
private fun SavedStops(
    state: StopsState,
    viewModel: StopsViewModel,
    walkRecording: WalkRecordingViewModel,
    onOpenSettings: () -> Unit,
    onPlanJourney: () -> Unit,
) = Layout(
    {
        SavedStopsMap(state.savedStops.orEmpty())
        MapPanel { SavedStopsList(state, viewModel, walkRecording, onOpenSettings, onPlanJourney) }
    },
    Modifier.fillMaxSize(),
) { (map, panel), constraints ->
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    val panelTop = height * 2 / 5
    // The map goes on behind the panel's round corners.
    val mapPlaced = map.measure(Constraints.fixed(width, minOf(panelTop + 28.dp.roundToPx(), height)))
    val panelPlaced = panel.measure(Constraints.fixed(width, height - panelTop))
    layout(width, height) {
        mapPlaced.place(0, 0)
        panelPlaced.place(0, panelTop)
    }
}

@Composable
private fun SavedStopsMap(stops: List<SavedStop>) {
    val markers = remember(stops) {
        stops.map { MapMarker(Coordinates(it.latitude, it.longitude), lineColours(it.mode, line = "").background) }
    }
    LondonMap(
        camera = cameraAround(markers.map { it.at }),
        markers = markers,
        lines = emptyList(),
        description = stringResource(R.string.saved_map),
    )
}

@Composable
private fun SavedStopsList(
    state: StopsState,
    viewModel: StopsViewModel,
    walkRecording: WalkRecordingViewModel,
    onOpenSettings: () -> Unit,
    onPlanJourney: () -> Unit,
) {
    val locationAllowed = preciseLocationAllowed()
    LazyColumn {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                WalkRecordingStatus(walkRecording)
                Title(stringResource(R.string.saved_title))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!state.savedStopsLocked) {
                        Button(viewModel::openSearch) { Text(stringResource(R.string.search_stops)) }
                    }
                    Button(onPlanJourney) { Text(stringResource(R.string.journey_plan_title)) }
                    TextButton(onOpenSettings) { Text(stringResource(R.string.settings_title)) }
                }
                if (state.savedStopsLocked) Text(stringResource(R.string.saved_locked))
                if (state.savedStops?.isEmpty() == true) Text(stringResource(R.string.saved_empty))
            }
        }
        items(state.savedStops.orEmpty()) { stop ->
            val needsLocation = stop.exactWalkSeconds == null && !locationAllowed
            val details = listOfNotNull(
                stringResource(stop.mode.label),
                if (needsLocation) stringResource(R.string.saved_needs_location) else null,
            )
            StopRow(stop.name, details) { viewModel.openBoard(stop) }
        }
    }
}

@Composable
private fun Search(screen: Screen.Search, viewModel: StopsViewModel) {
    TitleWithBack(stringResource(R.string.search_stops), viewModel::back)
    SearchField(screen.query, viewModel::changeQuery, stringResource(R.string.search_label), viewModel::search)
    when (val status = screen.status) {
        Screen.Search.Status.Idle -> Unit
        Screen.Search.Status.Loading -> CircularProgressIndicator()
        is Screen.Search.Status.Failed -> Failure(status.failure)
        is Screen.Search.Status.Results -> {
            if (status.results.isEmpty()) Text(stringResource(R.string.search_no_matches))
            LazyColumn {
                items(status.results) { result ->
                    StopRow(result.name, result.details()) { viewModel.openResult(result) }
                }
            }
        }
    }
}

@Composable
internal fun SearchField(query: String, onQueryChange: (String) -> Unit, label: String, onSearch: () -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = {
            defaultKeyboardAction(ImeAction.Done)
            onSearch()
        }),
    )
    Button(onSearch) { Text(stringResource(R.string.search)) }
}

internal val TransportMode.label
    @StringRes get() = when (this) {
        TransportMode.BUS -> R.string.mode_bus
        TransportMode.TUBE -> R.string.mode_tube
        TransportMode.OVERGROUND -> R.string.mode_overground
        TransportMode.ELIZABETH_LINE -> R.string.mode_elizabeth_line
        TransportMode.DLR -> R.string.mode_dlr
    }

@Composable
internal fun StopSearchResult.details(): List<String> {
    val modeLabels = modes.map { stringResource(it.label) }.joinToString()
    return listOfNotNull(modeLabels, towards?.let { stringResource(R.string.towards, it) })
}

@Composable
private fun Choose(screen: Screen.Choose, savedStops: List<SavedStop>, viewModel: StopsViewModel) {
    TitleWithBack(screen.stopName, viewModel::back)
    when (val status = screen.status) {
        Screen.Choose.Status.Loading -> CircularProgressIndicator()
        is Screen.Choose.Status.Failed -> Failure(status.failure)
        is Screen.Choose.Status.Options -> {
            if (status.options.isEmpty()) Text(stringResource(R.string.choose_none))
            LazyColumn {
                items(status.options) { option ->
                    val saved = savedStops.find { it.naptanId == option.naptanId }
                    val details = listOfNotNull(
                        stringResource(option.mode.label),
                        option.direction,
                        saved?.let { stringResource(R.string.saved_as, it.name) },
                    )
                    StopRow(option.stopName, details) { viewModel.chooseOption(option) }
                }
            }
        }
    }
}

@Composable
private fun Edit(screen: Screen.Edit, viewModel: StopsViewModel) {
    val isSaved = screen.savedMode != null
    Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
        TitleWithBack(
            stringResource(if (isSaved) R.string.edit_saved_title else R.string.edit_new_title),
            viewModel::back,
        )
        Text(listOfNotNull(stringResource(screen.mode.label), screen.direction).joinToString(" · "))
        if (screen.savedMode != null && screen.savedMode != screen.mode) {
            Text(stringResource(R.string.mode_changes, stringResource(screen.savedMode.label), stringResource(screen.mode.label)))
        }
        EditFields(screen, viewModel)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(viewModel::save) { Text(stringResource(R.string.save)) }
            if (isSaved) RemoveButton(viewModel::remove)
        }
    }
}

@Composable
private fun EditFields(screen: Screen.Edit, viewModel: StopsViewModel) {
    Field(
        value = screen.name,
        onValueChange = viewModel::changeName,
        label = stringResource(R.string.name_label),
        error = stringResource(R.string.name_error).takeIf { screen.showErrors && !screen.nameIsValid },
    )
    Field(
        value = screen.exactWalkSeconds,
        onValueChange = viewModel::changeExactWalk,
        label = stringResource(R.string.exact_walk_label),
        error = stringResource(
            R.string.exact_walk_error,
            ACCEPTED_WALK_SECONDS.first,
            ACCEPTED_WALK_SECONDS.last,
        ).takeIf { screen.showErrors && !screen.exactWalkIsValid },
        keyboardType = KeyboardType.Number,
    )
    Field(
        value = screen.entryOverheadSeconds,
        onValueChange = viewModel::changeEntryOverhead,
        label = stringResource(R.string.entry_overhead_label),
        error = stringResource(
            R.string.entry_overhead_error,
            ACCEPTED_WALK_SECONDS.first,
            ACCEPTED_WALK_SECONDS.last,
        ).takeIf { screen.showErrors && !screen.entryOverheadIsValid },
        keyboardType = KeyboardType.Number,
    )
}

@Composable
private fun RemoveButton(onRemove: () -> Unit) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    TextButton({ confirming = true }) { Text(stringResource(R.string.remove)) }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.remove_question)) },
            confirmButton = { TextButton(onRemove) { Text(stringResource(R.string.remove)) } },
            dismissButton = {
                TextButton({ confirming = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun Field(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    error: String?,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        supportingText = error?.let { { Text(it) } },
        isError = error != null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
    )
}

@Composable
internal fun StopRow(name: String, details: List<String>, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp)) {
        Text(name, style = MaterialTheme.typography.titleMedium)
        if (details.isNotEmpty()) Text(details.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
    }
    HorizontalDivider()
}

@Composable
internal fun Failure(failure: TflFailure) {
    val message = when (failure) {
        is TflFailure.RateLimited -> failure.retryAfterSeconds
            ?.let { pluralStringResource(R.plurals.failure_rate_limited, it, it) }
            ?: stringResource(R.string.failure_rate_limited_no_wait)
        TflFailure.InvalidKey -> stringResource(R.string.failure_invalid_key)
        TflFailure.ServerError -> stringResource(R.string.failure_server_error)
        TflFailure.Unreachable -> stringResource(R.string.failure_unreachable)
        TflFailure.Unexpected -> stringResource(R.string.failure_unexpected)
    }
    Text(message, color = MaterialTheme.colorScheme.error)
}

@Composable
internal fun TitleWithBack(text: String, onBack: () -> Unit) {
    TextButton(onBack) { Text(stringResource(R.string.back)) }
    Title(text)
}

@Composable
private fun Title(text: String) = Text(text, style = MaterialTheme.typography.headlineSmall)
