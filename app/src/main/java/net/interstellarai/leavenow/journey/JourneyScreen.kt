package net.interstellarai.leavenow.journey

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.alarm.AlarmSession
import net.interstellarai.leavenow.location.CompassPoint
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.TRAFALGAR_SQUARE
import net.interstellarai.leavenow.map.LondonMap
import net.interstellarai.leavenow.map.cameraAround
import net.interstellarai.leavenow.stops.Failure
import net.interstellarai.leavenow.stops.Freshness
import net.interstellarai.leavenow.stops.LeaveInButton
import net.interstellarai.leavenow.stops.SavedStop
import net.interstellarai.leavenow.stops.SearchField
import net.interstellarai.leavenow.stops.StopRow
import net.interstellarai.leavenow.stops.Title
import net.interstellarai.leavenow.stops.TitleWithBack
import net.interstellarai.leavenow.stops.clockTime
import net.interstellarai.leavenow.stops.details
import net.interstellarai.leavenow.stops.label
import net.interstellarai.leavenow.stops.whyNoTime
import net.interstellarai.leavenow.tfl.AddressResult
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.JourneyLeg
import net.interstellarai.leavenow.tfl.LineStatus
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.ui.LegBar
import net.interstellarai.leavenow.ui.LineBadges
import net.interstellarai.leavenow.ui.LineStatusNotices
import net.interstellarai.leavenow.ui.MapPanel
import net.interstellarai.leavenow.ui.MapPill
import net.interstellarai.leavenow.ui.RoundMapButton
import net.interstellarai.leavenow.ui.SideBySide
import net.interstellarai.leavenow.ui.mapBehindPanel
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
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
    // A map reaches the edges.
    val margins = if (state.screen is Screen.Results) Modifier else Modifier.statusBarsPadding().padding(16.dp)
    Column(modifier.fillMaxSize().then(margins), Arrangement.spacedBy(12.dp)) {
        when (val screen = state.screen) {
            is Screen.Endpoints -> Endpoints(screen, viewModel, onOpenSettings)
            is Screen.PickPlace -> PickPlace(screen, state.savedStops, viewModel)
            is Screen.Results -> Results(screen, state.options(screen), viewModel, onOpenSettings, onStartAlarm)
            null -> Unit
        }
    }
}

@Composable
private fun Endpoints(screen: Screen.Endpoints, viewModel: JourneyViewModel, onOpenSettings: () -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
        TitleWithBack(stringResource(R.string.journey_plan_title), viewModel::back)
        EndCard(stringResource(R.string.journey_from), label(screen.from)) { viewModel.pickPlace(End.From) }
        EndCard(stringResource(R.string.journey_to), label(screen.to)) { viewModel.pickPlace(End.To) }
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
            is Screen.Endpoints.Status.Failed -> {
                Failure(status.failure)
                if (status.failure == TflFailure.InvalidKey) SettingsButton(onOpenSettings)
            }
        }
    }
}

@Composable
private fun EndCard(end: String, place: String, onClick: () -> Unit) = Surface(
    onClick,
    Modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surfaceContainer,
) {
    Column(Modifier.padding(16.dp)) {
        Text(end, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Text(place, style = MaterialTheme.typography.titleMedium)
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
private fun ColumnScope.PickPlace(screen: Screen.PickPlace, savedStops: List<SavedStop>, viewModel: JourneyViewModel) {
    val title = when (screen.end) {
        End.From -> R.string.journey_from
        End.To -> R.string.journey_to
    }
    val keyboard = LocalSoftwareKeyboardController.current
    TitleWithBack(stringResource(title), viewModel::back)
    SearchField(
        screen.query,
        viewModel::changeQuery,
        stringResource(R.string.journey_search_label),
        onSearch = {
            // With large text it leaves no room for the results.
            keyboard?.hide()
            viewModel.search()
        },
    )
    val search = screen.search
    LazyColumn(Modifier.weight(1f, fill = false)) {
        if (search == null) {
            item {
                StopRow(stringResource(R.string.journey_current_location), emptyList()) {
                    viewModel.choosePlace(Place.CurrentLocation)
                }
            }
            items(savedStops) { stop ->
                StopRow(stop.name, listOf(stringResource(stop.mode.label))) {
                    viewModel.choosePlace(Place.Named(stop.name, Coordinates(stop.latitude, stop.longitude)))
                }
            }
        } else if (search.stops != null) {
            // Not before the stops, which would push them down.
            items(search.stops.found()) { stop ->
                val whereabouts = stop.coordinates?.takeIf { search.readsLikeAnother(stop) }?.let { whereabouts(it) }
                StopRow(stop.name, stop.details() + listOfNotNull(whereabouts)) {
                    stop.coordinates?.let { viewModel.choosePlace(Place.Named(stop.name, it)) }
                }
            }
            items(search.addresses.found()) { address ->
                StopRow(address.name, address.details()) {
                    viewModel.choosePlace(Place.Named(address.name, address.coordinates))
                }
            }
        }
    }
    // Below the list and not in it, where a long one would hide what is missing.
    if (search != null) SearchStatus(search)
}

private fun <T> Lookup<T>?.found(): List<T> = (this as? Lookup.Found)?.results.orEmpty()

private val Lookup<*>.isEmpty get() = this is Lookup.Found && results.isEmpty()

@Composable
private fun AddressResult.details(): List<String> {
    val label = when (val kind = kind) {
        is AddressResult.Kind.Stop -> {
            val nationalRail = R.string.mode_national_rail.takeIf { kind.hasNationalRail }
            (kind.modes.map { it.label } + listOfNotNull(nationalRail)).ifEmpty { listOf(R.string.place_stop) }
                .map { stringResource(it) }.joinToString()
        }
        AddressResult.Kind.Postcode -> stringResource(R.string.place_postcode)
        AddressResult.Kind.Address -> stringResource(R.string.place_address)
        AddressResult.Kind.Street -> stringResource(R.string.place_street)
        AddressResult.Kind.Place -> stringResource(R.string.place_other)
    }
    return listOfNotNull(label, locality)
}

/** From the middle of London, because the app may not know where the user is. */
@Composable
private fun whereabouts(place: Coordinates): String {
    val direction = when (TRAFALGAR_SQUARE.directionTo(place)) {
        CompassPoint.North -> R.string.direction_north
        CompassPoint.NorthEast -> R.string.direction_north_east
        CompassPoint.East -> R.string.direction_east
        CompassPoint.SouthEast -> R.string.direction_south_east
        CompassPoint.South -> R.string.direction_south
        CompassPoint.SouthWest -> R.string.direction_south_west
        CompassPoint.West -> R.string.direction_west
        CompassPoint.NorthWest -> R.string.direction_north_west
    }
    val kilometres = TRAFALGAR_SQUARE.straightLineMetresTo(place) / 1000
    return stringResource(R.string.place_whereabouts, kilometres, stringResource(direction))
}

/** What the search has not found, or not yet. */
@Composable
private fun SearchStatus(search: PlaceSearch) {
    val stops = search.stops
    val addresses = search.addresses
    if (stops is Lookup.Failed && addresses is Lookup.Failed) return Failure(stops.failure)
    if (stops is Lookup.Failed) {
        Text(stringResource(R.string.search_stops_failed))
        Failure(stops.failure)
        if (addresses?.isEmpty == true) Text(stringResource(R.string.search_no_addresses))
    }
    if (stops != null && addresses is Lookup.Failed) {
        if (stops.isEmpty) Text(stringResource(R.string.search_no_matches))
        Text(stringResource(R.string.search_addresses_failed))
        Failure(addresses.failure)
    }
    if (stops?.isEmpty == true && addresses?.isEmpty == true) Text(stringResource(R.string.search_nothing_found))
    if (stops == null || addresses == null) CircularProgressIndicator()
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
    val destination = label(screen.parent.to)
    Column(Modifier.fillMaxSize(), Arrangement.spacedBy(-mapBehindPanel)) {
        JourneyMap(screen, options.getOrNull(screen.selected), destination, viewModel::back, Modifier.weight(3f))
        MapPanel(Modifier.weight(4f)) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Title(destination)
                        FilledTonalButton(viewModel::plan) { Text(stringResource(R.string.journey_plan_again)) }
                    }
                }
                itemsIndexed(options) { index, option ->
                    OptionCard(
                        option,
                        isSelected = index == screen.selected,
                        live = screen.liveFor(option),
                        statuses,
                        now,
                        onSelect = { viewModel.select(index) },
                        onOpenSettings,
                        onStartAlarm,
                    )
                }
            }
        }
    }
}

/** Null when the app cannot look up live departures for the first ride. */
private fun Screen.Results.liveFor(option: JourneyOption): Screen.Results.Live? =
    (option as? JourneyOption.Transit)?.ride?.boardingStop?.let { live[it] ?: Screen.Results.Live() }

/** The way that [option] takes, under the buttons of the screen. */
@Composable
private fun JourneyMap(
    screen: Screen.Results,
    option: JourneyOption?,
    destination: String,
    onBack: () -> Unit,
    modifier: Modifier,
) = Box(modifier) {
    val colour = MaterialTheme.colorScheme.onSurface
    val lines = option?.mapLines(walkColour = colour).orEmpty()
    var controlsHeight by remember { mutableIntStateOf(0) }
    LondonMap(
        camera = cameraAround(lines.flatMap { it.path } + listOfNotNull(screen.position)),
        markers = option?.let { screen.marks(it, colour) }.orEmpty(),
        lines = lines,
        position = screen.position,
        description = stringResource(R.string.journey_map, destination),
        coveredAbove = with(LocalDensity.current) { controlsHeight.toDp() },
        coveredBelow = mapBehindPanel,
        onChoose = {},
        subject = screen.selected,
    )
    Row(
        Modifier
            .onSizeChanged { controlsHeight = it.height }
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        Arrangement.spacedBy(10.dp),
        Alignment.CenterVertically,
    ) {
        RoundMapButton(painterResource(R.drawable.ic_back), stringResource(R.string.back), onBack)
        MapPill(onBack, Modifier.weight(1f)) {
            Text(
                destination,
                Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium,
            )
            Icon(
                painterResource(R.drawable.ic_swap),
                stringResource(R.string.journey_change_ends),
                Modifier.size(20.dp),
            )
        }
    }
}

/** [live] is null when the app cannot look up live departures for the first ride. */
@Composable
internal fun OptionCard(
    option: JourneyOption,
    isSelected: Boolean,
    live: Screen.Results.Live?,
    statuses: Map<String, LineStatus>,
    now: Instant,
    onSelect: () -> Unit,
    onOpenSettings: () -> Unit,
    onStartAlarm: (AlarmSession) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        isSelected,
        onSelect,
        Modifier.fillMaxWidth().semantics { role = Role.RadioButton },
        shape = MaterialTheme.shapes.medium,
        color = if (isSelected) colors.surface else colors.surfaceContainer,
        border = BorderStroke(2.dp, if (isSelected) colors.onSurface else colors.surfaceContainer),
    ) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
            SideBySide(start = { WhenToLeave(option, now) }, end = { Times(option) })
            LegBar(option.walkSeconds.seconds.takeIf { option.walks.isNotEmpty() }, option.legs)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FirstWalk(option)
                if (isSelected) option.legs.forEach { Leg(it) }
            }
            LineStatusNotices(option.lines(now), statuses)
            if (option is JourneyOption.Transit && live != null) {
                EarlierDepartures(option, live, now, onOpenSettings, onStartAlarm)
            }
        }
    }
}

@Composable
private fun WhenToLeave(option: JourneyOption, now: Instant) {
    val timeLeft = option.leaveAt - now
    val problem = (option as? JourneyOption.Transit)?.problem(now)
    Text(
        when {
            problem != null -> stringResource(problem)
            timeLeft < Duration.ZERO -> stringResource(R.string.alarm_leave_now)
            timeLeft < 1.minutes -> stringResource(R.string.alarm_leave_soon)
            else -> stringResource(R.string.alarm_leave_in, timeLeft.inWholeMinutes)
        },
        color = if (problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        style = if (problem != null) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
    )
}

/** Why there is no time to leave for the departure that TfL chose. */
@StringRes
private fun JourneyOption.Transit.problem(now: Instant): Int? =
    tflChoice?.status?.whyNoTime ?: R.string.journey_too_late.takeUnless { isTflChoiceCatchable(now) }

@Composable
private fun Times(option: JourneyOption) {
    if (option is JourneyOption.Transit && !option.isAsPlanned) return ChangedTimes(option)
    val leave = clockTime(option.leaveAt)
    val arrive = clockTime(option.arrivesAt)
    val description = stringResource(R.string.journey_times, leave, arrive)
    Text(
        stringResource(R.string.journey_time_range, leave, arrive),
        Modifier.semantics { contentDescription = description },
        style = MaterialTheme.typography.titleMedium,
    )
}

/** TfL's arrival is only the plan's here, as a late or early train can miss or make another connection. */
@Composable
private fun ChangedTimes(option: JourneyOption.Transit) = Column(horizontalAlignment = Alignment.End) {
    if (option.tflChoice?.status == Departure.Status.Expected) {
        val leave = clockTime(option.leaveAt)
        val description = stringResource(R.string.alarm_leave_at, leave)
        Text(
            leave,
            Modifier.semantics { contentDescription = description },
            style = MaterialTheme.typography.titleMedium,
        )
    }
    Text(
        stringResource(R.string.journey_planned_arrival, clockTime(option.arrivesAt)),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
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

@Composable
private fun EarlierDepartures(
    option: JourneyOption.Transit,
    live: Screen.Results.Live,
    now: Instant,
    onOpenSettings: () -> Unit,
    onStartAlarm: (AlarmSession) -> Unit,
) {
    val earlier = option.earlier(now)
    for (departure in earlier) {
        val alarm = option.alarmFor(departure, now) ?: continue
        SideBySide(
            Modifier.fillMaxWidth(),
            start = { EarlierDeparture(departure, alarm.mode, option.tflDepartsAt - departure.time) },
            end = {
                LeaveInButton(alarm.leaveIn(now).inWholeMinutes) {
                    option.alarmFor(departure, Clock.System.now())?.let(onStartAlarm)
                }
            },
        )
    }
    if (live.isComplete && earlier.isEmpty()) Text(stringResource(R.string.journey_no_earlier))
    Column { Freshness(live.loaded?.at, live.failure, now, onOpenSettings) }
}

@Composable
private fun EarlierDeparture(departure: Departure, mode: TransportMode, earlierBy: Duration) =
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LineBadges(departure.lines, mode) {
            Text(
                if (earlierBy < 1.minutes) {
                    stringResource(R.string.journey_under_a_minute_earlier)
                } else {
                    stringResource(R.string.journey_minutes_earlier, earlierBy.inWholeMinutes)
                },
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        val destination = departure.destination ?: stringResource(R.string.board_destination_unknown)
        Text(
            (listOf(destination) + departure.platforms).joinToString(" · "),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
