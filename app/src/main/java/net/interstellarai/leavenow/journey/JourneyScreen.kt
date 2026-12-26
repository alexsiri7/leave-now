package net.interstellarai.leavenow.journey

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.alarm.AlarmSession
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.toQuery
import net.interstellarai.leavenow.stops.BoardState
import net.interstellarai.leavenow.stops.DepartureRow
import net.interstellarai.leavenow.stops.Failure
import net.interstellarai.leavenow.stops.Freshness
import net.interstellarai.leavenow.stops.SavedStop
import net.interstellarai.leavenow.stops.SearchField
import net.interstellarai.leavenow.stops.StopRow
import net.interstellarai.leavenow.stops.TitleWithBack
import net.interstellarai.leavenow.stops.clockTime
import net.interstellarai.leavenow.stops.details
import net.interstellarai.leavenow.stops.label
import net.interstellarai.leavenow.stops.secondsLeft
import net.interstellarai.leavenow.tfl.JourneyLeg
import net.interstellarai.leavenow.tfl.LineStatus
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.ui.LineBadges
import net.interstellarai.leavenow.ui.LineStatusNotices
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@Composable
fun JourneyScreen(
    state: JourneyState,
    viewModel: JourneyViewModel,
    onOpenSettings: () -> Unit,
    onStartAlarm: (AlarmSession) -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = viewModel::back)
    Column(modifier.fillMaxSize().padding(16.dp), Arrangement.spacedBy(12.dp)) {
        when (val screen = state.screen) {
            is Screen.Endpoints -> Endpoints(screen, viewModel, onOpenSettings)
            is Screen.PickPlace -> PickPlace(screen, state.savedStops, viewModel)
            is Screen.PickMatch -> PickMatch(screen, viewModel)
            is Screen.Results -> Results(screen, state.options(screen), viewModel, onOpenSettings, onStartAlarm)
            null -> Unit
        }
    }
}

@Composable
private fun Endpoints(screen: Screen.Endpoints, viewModel: JourneyViewModel, onOpenSettings: () -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
        TitleWithBack(stringResource(R.string.journey_plan_title), viewModel::back)
        StopRow(stringResource(R.string.journey_from), listOf(label(screen.from))) { viewModel.pickPlace(End.From) }
        StopRow(stringResource(R.string.journey_to), listOf(label(screen.to))) { viewModel.pickPlace(End.To) }
        Button(viewModel::plan, enabled = screen.from != null && screen.to != null) {
            Text(stringResource(R.string.journey_plan))
        }
        when (val status = screen.status) {
            Screen.Endpoints.Status.Idle -> Unit
            Screen.Endpoints.Status.Planning -> CircularProgressIndicator()
            Screen.Endpoints.Status.LocationRefused -> {
                Text(stringResource(R.string.journey_location_refused))
                SettingsButton(onOpenSettings)
            }
            Screen.Endpoints.Status.LocationUnavailable -> Text(stringResource(R.string.journey_location_unavailable))
            Screen.Endpoints.Status.NoJourney -> Text(stringResource(R.string.journey_none))
            is Screen.Endpoints.Status.UnknownPlace -> Text(
                stringResource(
                    when (status.end) {
                        End.From -> R.string.journey_unknown_from
                        End.To -> R.string.journey_unknown_to
                    },
                ),
            )
            is Screen.Endpoints.Status.Failed -> {
                Failure(status.failure)
                if (status.failure == TflFailure.InvalidKey) SettingsButton(onOpenSettings)
            }
        }
    }
}

@Composable
private fun SettingsButton(onOpenSettings: () -> Unit) =
    TextButton(onOpenSettings) { Text(stringResource(R.string.settings_title)) }

@Composable
private fun label(place: Place?) = when (place) {
    Place.CurrentLocation -> stringResource(R.string.journey_current_location)
    is Place.Named -> place.name
    null -> stringResource(R.string.journey_choose_place)
}

@Composable
private fun PickPlace(screen: Screen.PickPlace, savedStops: List<SavedStop>, viewModel: JourneyViewModel) {
    val title = when (screen.end) {
        End.From -> R.string.journey_from
        End.To -> R.string.journey_to
    }
    TitleWithBack(stringResource(title), viewModel::back)
    SearchField(
        screen.query,
        viewModel::changeQuery,
        stringResource(R.string.journey_search_label),
        viewModel::search,
    )
    val typed = screen.query.trim()
    LazyColumn {
        if (typed.isNotEmpty()) {
            item {
                StopRow(stringResource(R.string.journey_use_text, typed), emptyList()) {
                    viewModel.choosePlace(Place.Named(typed, typed))
                }
            }
        }
        when (val status = screen.status) {
            Screen.PickPlace.Status.Idle -> {
                item {
                    StopRow(stringResource(R.string.journey_current_location), emptyList()) {
                        viewModel.choosePlace(Place.CurrentLocation)
                    }
                }
                items(savedStops) { stop ->
                    StopRow(stop.name, listOf(stringResource(stop.mode.label))) {
                        val query = Coordinates(stop.latitude, stop.longitude).toQuery()
                        viewModel.choosePlace(Place.Named(stop.name, query))
                    }
                }
            }
            Screen.PickPlace.Status.Loading -> item { CircularProgressIndicator() }
            is Screen.PickPlace.Status.Failed -> item { Failure(status.failure) }
            is Screen.PickPlace.Status.Results -> {
                if (status.places.isEmpty()) item { Text(stringResource(R.string.search_no_matches)) }
                items(status.places) { (result, place) ->
                    StopRow(result.name, result.details()) { viewModel.choosePlace(place) }
                }
            }
        }
    }
}

@Composable
private fun PickMatch(screen: Screen.PickMatch, viewModel: JourneyViewModel) {
    val title = when (screen.end) {
        End.From -> R.string.journey_which_from
        End.To -> R.string.journey_which_to
    }
    TitleWithBack(stringResource(title), viewModel::back)
    LazyColumn {
        items(screen.matches) { match -> StopRow(match.name, emptyList()) { viewModel.chooseMatch(match) } }
    }
}

@Composable
private fun Results(
    screen: Screen.Results,
    options: List<JourneyOption>,
    viewModel: JourneyViewModel,
    onOpenSettings: () -> Unit,
    onStartAlarm: (AlarmSession) -> Unit,
) {
    var now by remember { mutableStateOf(Clock.System.now()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(screen.journeys, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch {
                while (true) {
                    now = Clock.System.now()
                    delay(1.seconds)
                }
            }
            viewModel.showResults()
        }
    }
    val statuses by viewModel.statuses.collectAsState()
    LazyColumn {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TitleWithBack(stringResource(R.string.journey_results_title), viewModel::back)
                Button(viewModel::plan) { Text(stringResource(R.string.journey_plan_again)) }
            }
        }
        items(options) { option ->
            Column(Modifier.padding(vertical = 12.dp), Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(R.string.journey_times, clockTime(option.leaveAt), clockTime(option.arrivesAt)),
                    style = MaterialTheme.typography.titleMedium,
                )
                FirstWalk(option)
                option.legs.forEach { Leg(it) }
                LineStatusNotices(option.lines(now), statuses)
                if (option is JourneyOption.Transit) {
                    val live = option.ride.boardingStop?.let { screen.live[it] ?: Screen.Results.Live() }
                    EarlierDepartures(option, live, statuses, now, onOpenSettings, onStartAlarm)
                }
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun FirstWalk(option: JourneyOption) = Text(
    if (option is JourneyOption.Transit && !option.startsWithWalk) {
        stringResource(R.string.journey_starts_at_stop, option.ride.from.name, option.walkSeconds)
    } else {
        stringResource(R.string.journey_walk, option.walkSeconds)
    },
)

@Composable
private fun Leg(leg: JourneyLeg) = when (leg) {
    is JourneyLeg.Walk -> Text(leg.summary)
    is JourneyLeg.Ride -> {
        val ride =
            stringResource(R.string.journey_ride, clockTime(leg.departsAt), clockTime(leg.arrivesAt), leg.summary)
        when (val line = leg.line) {
            null -> Text(ride)
            else -> LineBadges(listOf(line.name), line.mode) { Text(ride) }
        }
    }
}

/** [live] is null when the app cannot look up live departures for the first ride. */
@Composable
private fun EarlierDepartures(
    option: JourneyOption.Transit,
    live: Screen.Results.Live?,
    statuses: Map<String, LineStatus>,
    now: Instant,
    onOpenSettings: () -> Unit,
    onStartAlarm: (AlarmSession) -> Unit,
) {
    if (!option.isTflChoiceCatchable(now)) {
        Text(stringResource(R.string.journey_too_late), color = MaterialTheme.colorScheme.error)
    }
    val mode = option.ride.service?.mode
    if (live == null || mode == null) return
    val earlier = option.earlier(now)
    earlier.forEach { departure ->
        val minutesToLeave = option.alarmFor(departure, now)?.leaveIn(now)?.inWholeMinutes
        DepartureRow(
            BoardState.Row(departure, secondsLeft(departure, now), catchable = true, minutesToLeave),
            mode,
            onStartAlarm = { option.alarmFor(departure, Clock.System.now())?.let(onStartAlarm) },
            note = stringResource(R.string.journey_earlier),
            statuses = statuses,
        )
    }
    if (live.isComplete && earlier.isEmpty()) {
        Text(stringResource(R.string.journey_no_earlier))
    }
    Freshness(live.loaded?.at, live.failure, now, onOpenSettings)
}
