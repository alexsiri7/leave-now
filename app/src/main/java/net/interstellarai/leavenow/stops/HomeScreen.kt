package net.interstellarai.leavenow.stops

import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.alarm.dataAge
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.map.LondonMap
import net.interstellarai.leavenow.map.MapMarker
import net.interstellarai.leavenow.map.MarkerLabel
import net.interstellarai.leavenow.map.cameraAround
import net.interstellarai.leavenow.stops.BoardState.ToLeave
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.ui.LineBadges
import net.interstellarai.leavenow.ui.MapPanel
import net.interstellarai.leavenow.ui.RoundMapButton
import net.interstellarai.leavenow.ui.SideBySide
import net.interstellarai.leavenow.ui.TimeToLeave
import net.interstellarai.leavenow.ui.lineColours
import net.interstellarai.leavenow.ui.mapBehindPanel
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/** The saved stops on a map, over a panel with the same stops, each with the minutes until the user must leave. */
@Composable
internal fun Home(
    state: StopsState,
    viewModel: HomeViewModel,
    walkRecording: WalkRecordingViewModel,
    onOpenStop: (SavedStop) -> Unit,
    onAddStop: () -> Unit,
    onPlanJourney: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val stops = state.savedStops.orEmpty()
    var now by remember { mutableStateOf(Clock.System.now()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(stops, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch {
                while (true) {
                    now = Clock.System.now()
                    delay(1.seconds)
                }
            }
            viewModel.show(stops)
        }
    }
    val home by viewModel.state.collectAsState()
    val shown = stops.map { it to home.boardOf(it).toLeave(now) }
    Column(Modifier.fillMaxSize(), Arrangement.spacedBy(-mapBehindPanel)) {
        Box(Modifier.weight(4f)) {
            var controlsHeight by remember { mutableIntStateOf(0) }
            LondonMap(
                camera = cameraAround(stops.map { it.place }, home.position),
                markers = shown.map { (stop, toLeave) -> marker(stop, toLeave) },
                lines = emptyList(),
                position = home.position,
                description = stringResource(R.string.saved_map),
                coveredAbove = with(LocalDensity.current) { controlsHeight.toDp() },
                coveredBelow = mapBehindPanel,
                onChoose = { index -> stops.getOrNull(index)?.let(onOpenStop) },
            )
            MapControls(onPlanJourney, onOpenSettings, Modifier.onSizeChanged { controlsHeight = it.height })
        }
        MapPanel(Modifier.weight(3f)) {
            LazyColumn {
                item { PanelTop(state, walkRecording, onAddStop) }
                items(shown) { (stop, toLeave) -> HomeRow(stop, toLeave) { onOpenStop(stop) } }
            }
        }
    }
}

@Composable
private fun MapControls(onPlanJourney: () -> Unit, onOpenSettings: () -> Unit, modifier: Modifier) = Row(
    modifier.statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
    Arrangement.spacedBy(10.dp),
    Alignment.CenterVertically,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onPlanJourney,
        Modifier.weight(1f),
        shape = CircleShape,
        color = if (isSystemInDarkTheme()) colors.surfaceVariant else colors.surface,
        contentColor = colors.onSurface,
        shadowElevation = 4.dp,
    ) {
        Row(
            Modifier.heightIn(min = 52.dp).padding(horizontal = 18.dp, vertical = 8.dp),
            Arrangement.spacedBy(12.dp),
            Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_search), contentDescription = null, Modifier.size(21.dp))
            Text(
                stringResource(R.string.where_to),
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.titleMedium,
            )
        }
    }
    RoundMapButton(painterResource(R.drawable.ic_settings), stringResource(R.string.settings_title), onOpenSettings)
}

@Composable
private fun PanelTop(state: StopsState, walkRecording: WalkRecordingViewModel, onAddStop: () -> Unit) =
    Column(Modifier.padding(bottom = 12.dp), Arrangement.spacedBy(12.dp)) {
        WalkRecordingStatus(walkRecording)
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Title(stringResource(if (state.savedStops.isNullOrEmpty()) R.string.saved_title else R.string.leave_in_title))
            if (!state.savedStopsLocked) {
                FilledTonalButton(onAddStop) {
                    Icon(painterResource(R.drawable.ic_add), contentDescription = null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.add_stop))
                }
            }
        }
        if (state.savedStopsLocked) Text(stringResource(R.string.saved_locked))
        if (state.savedStops?.isEmpty() == true) Text(stringResource(R.string.saved_empty))
    }

@Composable
internal fun HomeRow(stop: SavedStop, toLeave: ToLeave, onOpen: () -> Unit) {
    HorizontalDivider()
    val line = @Composable {
        LineBadges(badgesOf(stop, toLeave), stop.mode) {
            Column(Modifier.weight(1f)) {
                Text(stop.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    destinationOrReason(toLeave),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
    Box(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).heightIn(min = 48.dp).padding(vertical = 12.dp),
        Alignment.CenterStart,
    ) {
        if (toLeave is ToLeave.In) SideBySide(start = line, end = { TimeToLeave(toLeave.minutes) }) else line()
    }
}

/** The lines of the departure to leave for, or what kind of stop it is. */
@Composable
private fun badgesOf(stop: SavedStop, toLeave: ToLeave): List<String> =
    (toLeave as? ToLeave.In)?.departure?.lines ?: listOf(stringResource(stop.mode.label))

@Composable
private fun destinationOrReason(toLeave: ToLeave): String = when (toLeave) {
    is ToLeave.In -> toLeave.departure.destination ?: stringResource(R.string.board_destination_unknown)
    is ToLeave.Unread -> stringResource(
        if (toLeave.failure == TflFailure.InvalidKey) R.string.failure_invalid_key else R.string.leave_in_unread,
    )
    ToLeave.LocationRefused -> stringResource(R.string.saved_needs_location)
    ToLeave.LocationUnavailable -> stringResource(R.string.leave_in_no_location)
    ToLeave.Loading -> stringResource(R.string.leave_in_loading)
    is ToLeave.Old -> LocalResources.current.dataAge(toLeave.age)
    ToLeave.NoDepartures -> stringResource(R.string.board_empty)
    ToLeave.NoneCatchable -> stringResource(R.string.leave_in_none_catchable)
}

@Composable
private fun marker(stop: SavedStop, toLeave: ToLeave): MapMarker {
    val badge = badgesOf(stop, toLeave).joinToString(" · ")
    val colours = lineColours(stop.mode, badge)
    val note = (toLeave as? ToLeave.In)?.minutes?.let { minutes ->
        if (minutes == 0L) {
            stringResource(R.string.leave_in_under_a_minute_on_map)
        } else {
            stringResource(R.string.leave_in_on_map, minutes)
        }
    }
    return MapMarker(stop.place, colours.background, MarkerLabel(badge, colours, note))
}

private val SavedStop.place get() = Coordinates(latitude, longitude)
