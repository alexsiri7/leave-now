package net.interstellarai.leavenow.journey

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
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
import net.interstellarai.leavenow.alarm.Alarm
import net.interstellarai.leavenow.alarm.AlarmTime
import net.interstellarai.leavenow.alarm.alarmAt
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.TRAFALGAR_SQUARE
import net.interstellarai.leavenow.map.LondonMap
import net.interstellarai.leavenow.map.cameraAround
import net.interstellarai.leavenow.stops.Failure
import net.interstellarai.leavenow.stops.Field
import net.interstellarai.leavenow.stops.FixedPlace
import net.interstellarai.leavenow.stops.Freshness
import net.interstellarai.leavenow.stops.LeaveInButton
import net.interstellarai.leavenow.stops.RemoveButton
import net.interstellarai.leavenow.stops.SavedPlace
import net.interstellarai.leavenow.stops.SearchField
import net.interstellarai.leavenow.stops.StopRow
import net.interstellarai.leavenow.stops.Title
import net.interstellarai.leavenow.stops.TitleWithBack
import net.interstellarai.leavenow.stops.fixed
import net.interstellarai.leavenow.stops.label
import net.interstellarai.leavenow.stops.whyNoTime
import net.interstellarai.leavenow.tfl.AddressResult
import net.interstellarai.leavenow.tfl.ChosenTime
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.JourneyLeg
import net.interstellarai.leavenow.tfl.LineStatus
import net.interstellarai.leavenow.tfl.StopService
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.london
import net.interstellarai.leavenow.ui.LegBar
import net.interstellarai.leavenow.ui.LineBadges
import net.interstellarai.leavenow.ui.LineStatusNotices
import net.interstellarai.leavenow.ui.MapPanel
import net.interstellarai.leavenow.ui.MapPill
import net.interstellarai.leavenow.ui.RoundMapButton
import net.interstellarai.leavenow.ui.SideBySide
import net.interstellarai.leavenow.ui.clockTime
import net.interstellarai.leavenow.ui.dayUnlessToday
import net.interstellarai.leavenow.ui.leaveAtText
import net.interstellarai.leavenow.ui.mapBehindPanel
import net.interstellarai.leavenow.walk.wholeMinutes
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs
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
    onStartAlarm: (Alarm) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasSearch = (state.screen as? Screen.Searching)?.let { it.query.isNotEmpty() || it.search != null } == true
    BackHandler(enabled = state.screen.parent != null || hasSearch, onBack = viewModel::back)
    // A map reaches the edges.
    val margins = if (state.screen is Screen.Results) Modifier else Modifier.statusBarsPadding().padding(16.dp)
    Column(modifier.fillMaxSize().then(margins), Arrangement.spacedBy(12.dp)) {
        when (val screen = state.screen) {
            is Screen.GetTo -> GetTo(screen, state, viewModel, onOpenSettings)
            is Screen.PickPlace -> PickPlace(screen, state, viewModel, onOpenSettings)
            is Screen.FindAddress -> FindAddress(screen, viewModel)
            is Screen.EditPlace -> EditPlace(screen, viewModel)
            is Screen.Results -> Results(screen, state, viewModel, onOpenSettings, onStartAlarm)
        }
    }
}

@Composable
private fun ColumnScope.GetTo(
    screen: Screen.GetTo,
    state: JourneyState,
    viewModel: JourneyViewModel,
    onOpenSettings: () -> Unit,
) {
    val choose = choosingHidesKeyboard(viewModel)
    Search(
        screen,
        viewModel,
        onChoose = { name, address, coordinates -> choose(Place.Named(name, coordinates), address) },
        title = {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Title(stringResource(R.string.journey_get_to))
                IconButton(onOpenSettings) {
                    Icon(painterResource(R.drawable.ic_settings), stringResource(R.string.settings_title))
                }
            }
        },
        belowField = {
            TimeChooser(screen.time, viewModel) {
                Text(stringResource(R.string.journey_by), style = MaterialTheme.typography.titleMedium)
            }
        },
        whileTyping = { knownPlaces(state, screen.query, choose) },
        beforeSearch = {
            savedPlaces(state, viewModel, choose, canChange = true)
            recentPlaces(state.unsavedRecentPlaces, choose, onName = viewModel::nameRecent)
        },
    )
    Status(state.status, onOpenSettings)
}

/** What planning says, if anything. */
@Composable
private fun Status(status: PlanningStatus?, onOpenSettings: () -> Unit) = when (status) {
    null -> Unit
    PlanningStatus.Planning -> CircularProgressIndicator()
    PlanningStatus.TimeUnreadable -> Text(stringResource(R.string.journey_time_unreadable))
    PlanningStatus.TimePassed -> Text(stringResource(R.string.journey_time_passed))
    PlanningStatus.LocationRefused -> {
        Text(stringResource(R.string.journey_location_refused))
        SettingsButton(onOpenSettings)
    }
    PlanningStatus.LocationUnavailable -> Text(stringResource(R.string.journey_location_unavailable))
    PlanningStatus.NoJourney -> Text(stringResource(R.string.journey_none))
    is PlanningStatus.Failed -> {
        Failure(status.failure)
        if (status.failure == TflFailure.InvalidKey) SettingsButton(onOpenSettings) else Unit
    }
}

/** The keyboard could cover what planning says. */
@Composable
private fun choosingHidesKeyboard(viewModel: JourneyViewModel): (Place, address: String?) -> Unit {
    val keyboard = LocalSoftwareKeyboardController.current
    return { place, address ->
        keyboard?.hide()
        viewModel.choosePlace(place, address)
    }
}

@Composable
private fun TimeChooser(form: TimeForm, viewModel: JourneyViewModel, label: @Composable () -> Unit = {}) = Column {
    FlowRow(
        Modifier.selectableGroup(),
        Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        label()
        for ((kind, words) in listOf(
            null to R.string.journey_as_soon_as_possible,
            ChosenTime.Kind.LeaveAt to R.string.journey_leave_at,
            ChosenTime.Kind.ArriveBy to R.string.journey_arrive_by,
        )) {
            FilterChip(
                form.kind == kind,
                { viewModel.chooseTimeKind(kind) },
                { Text(stringResource(words)) },
                Modifier.semantics { role = Role.RadioButton },
            )
        }
    }
    if (form.kind == null) return@Column
    val date = @Composable { Field(form.date, viewModel::changeDate, stringResource(R.string.journey_date), null) }
    val time = @Composable {
        TimeWheels(form.enteredTimeOrNull() ?: LocalTime.MIDNIGHT) { viewModel.changeTime(it.toEntered()) }
    }
    if (LocalDensity.current.fontScale >= 1.5f) {
        date()
        time()
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f)) { date() }
            Box(Modifier.weight(1f)) { time() }
        }
    }
}

@Composable
private fun SettingsButton(onOpenSettings: () -> Unit) =
    TextButton(onOpenSettings) { Text(stringResource(R.string.settings_title)) }

@Composable
private fun label(place: Place) = when (place) {
    Place.CurrentLocation -> stringResource(R.string.journey_current_location)
    is Place.Named -> place.name
}

@Composable
private fun ColumnScope.PickPlace(
    screen: Screen.PickPlace,
    state: JourneyState,
    viewModel: JourneyViewModel,
    onOpenSettings: () -> Unit,
) {
    val choose = choosingHidesKeyboard(viewModel)
    Search(
        screen,
        viewModel,
        onChoose = { name, address, coordinates -> choose(Place.Named(name, coordinates), address) },
        title = {
            val title = when {
                screen.locationProblem != null -> R.string.journey_where_from
                screen.end == End.From -> R.string.journey_from
                else -> R.string.journey_to
            }
            TitleWithBack(stringResource(title), viewModel::back)
            if (screen.locationProblem != null) {
                Text(
                    stringResource(R.string.journey_to_place, label(screen.trip.to)),
                    style = MaterialTheme.typography.titleMedium,
                )
                Status(screen.locationProblem, onOpenSettings)
            }
        },
        belowField = { if (screen.asksForTime) TimeChooser(screen.trip.time, viewModel) },
        beforeSearch = {
            item {
                StopRow(stringResource(R.string.journey_current_location), emptyList()) {
                    choose(Place.CurrentLocation, null)
                }
            }
            savedPlaces(state, viewModel, choose, canChange = false)
            recentPlaces(state.unsavedRecentPlaces, choose)
        },
        whileTyping = { knownPlaces(state, screen.query, choose) },
    )
    Status(state.status, onOpenSettings)
}

/**
 * Not even Home and Work until they are read, because they could be taken for not set. With [canChange], the user can
 * also edit them and add others.
 */
private fun LazyListScope.savedPlaces(
    state: JourneyState,
    viewModel: JourneyViewModel,
    onChoose: (Place, address: String?) -> Unit,
    canChange: Boolean,
) {
    if (state.savedPlacesLocked) {
        item { Text(stringResource(R.string.places_locked), Modifier.padding(vertical = 12.dp)) }
        return
    }
    val places = state.savedPlaces ?: return
    val onEdit = if (canChange) viewModel::editPlace else null
    items(FixedPlace.entries) { fixed ->
        val place = places.find { it.fixed == fixed }
        if (place != null) {
            SavedPlaceRow(place, onChoose, onEdit)
        } else {
            PlaceRow(fixed.title, stringResource(R.string.place_not_set)) { viewModel.setFixed(fixed) }
        }
    }
    items(places.filter { it.fixed == null }) { SavedPlaceRow(it, onChoose, onEdit) }
    if (canChange) item { PlaceRow(stringResource(R.string.place_add), null, onClick = viewModel::addPlace) }
}

@Composable
private fun SavedPlaceRow(
    place: SavedPlace,
    onChoose: (Place, address: String?) -> Unit,
    onEdit: ((SavedPlace) -> Unit)?,
) = PlaceRow(
    place.name,
    place.address,
    action = {
        if (onEdit != null) {
            IconButton({ onEdit(place) }) {
                Icon(painterResource(R.drawable.ic_edit), stringResource(R.string.place_edit, place.name))
            }
        }
    },
) { onChoose(place.toPlace(), place.address) }

/** Those that can be named and so saved, when there is [onName]. */
private fun LazyListScope.recentPlaces(
    places: List<RecentPlace>,
    onChoose: (Place, address: String?) -> Unit,
    onName: ((RecentPlace) -> Unit)? = null,
) {
    if (places.isEmpty()) return
    item {
        Text(
            stringResource(R.string.places_recent),
            Modifier.padding(top = 12.dp, bottom = 4.dp),
            style = MaterialTheme.typography.titleMedium,
        )
    }
    items(places) { RecentPlaceRow(it, onChoose, onName) }
}

@Composable
private fun RecentPlaceRow(
    place: RecentPlace,
    onChoose: (Place, address: String?) -> Unit,
    onName: ((RecentPlace) -> Unit)? = null,
) = PlaceRow(
    place.name,
    place.address.takeIf { it != place.name },
    action = {
        if (onName != null) {
            val description = stringResource(R.string.place_name_it_of, place.name)
            TextButton({ onName(place) }, Modifier.semantics { contentDescription = description }) {
                Text(stringResource(R.string.place_name_it))
            }
        }
    },
) { onChoose(Place.Named(place.name, place.coordinates), place.address) }

/** The saved and recent places that can be meant by what the user has [typed] so far, without asking TfL. */
private fun LazyListScope.knownPlaces(
    state: JourneyState,
    typed: String,
    onChoose: (Place, address: String?) -> Unit,
) {
    items(state.savedPlaces.orEmpty().filter { startsWord(typed, it.name, it.address) }) {
        SavedPlaceRow(it, onChoose, onEdit = null)
    }
    items(state.unsavedRecentPlaces.filter { startsWord(typed, it.name, it.address) }) { RecentPlaceRow(it, onChoose) }
}

@Composable
private fun PlaceRow(name: String, detail: String?, action: @Composable () -> Unit = {}, onClick: () -> Unit) =
    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(
            onClick,
            Modifier.weight(1f),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(
                Modifier.heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                Arrangement.Center,
            ) {
                Text(name, style = MaterialTheme.typography.titleLarge)
                if (detail != null) {
                    Text(
                        detail,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        action()
    }

@Composable
private fun ColumnScope.FindAddress(screen: Screen.FindAddress, viewModel: JourneyViewModel) {
    val name = screen.fixed?.title ?: (screen.parent as? Screen.EditPlace)?.takeIf { it.isSaved }?.place?.name
    val title = name?.let { stringResource(R.string.place_address_of, it) }
    Search(
        screen,
        viewModel,
        onChoose = { _, address, coordinates -> viewModel.chooseAddress(address, coordinates) },
        title = { TitleWithBack(title ?: stringResource(R.string.place_address_of_new), viewModel::back) },
    )
    if (screen.isRefused) NotEncrypted()
}

@Composable
private fun NotEncrypted() =
    Text(stringResource(R.string.place_not_encrypted), color = MaterialTheme.colorScheme.error)

@Composable
private fun EditPlace(screen: Screen.EditPlace, viewModel: JourneyViewModel) {
    val keyboard = LocalSoftwareKeyboardController.current
    Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
        val title = if (screen.isSaved) {
            stringResource(R.string.place_edit, screen.place.name)
        } else {
            stringResource(R.string.place_add)
        }
        TitleWithBack(title, viewModel::back)
        if (screen.place.fixed == null) {
            Field(
                value = screen.name,
                onValueChange = viewModel::changeName,
                label = stringResource(R.string.name_label),
                error = when (screen.problem) {
                    Screen.EditPlace.Problem.NameMissing -> stringResource(R.string.name_error)
                    Screen.EditPlace.Problem.NameTaken -> stringResource(R.string.place_name_taken)
                    Screen.EditPlace.Problem.NotEncrypted, null -> null
                },
            )
        }
        Text(screen.place.address)
        TextButton(viewModel::changeAddress) { Text(stringResource(R.string.place_change_address)) }
        if (screen.problem == Screen.EditPlace.Problem.NotEncrypted) NotEncrypted()
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button({
                // It could cover why the place was not saved.
                keyboard?.hide()
                viewModel.savePlace()
            }) { Text(stringResource(R.string.save)) }
            if (screen.isSaved) RemoveButton(stringResource(R.string.place_remove_question), viewModel::removePlace)
            if (screen.recent != null) {
                RemoveButton(stringResource(R.string.place_forget_question), viewModel::removePlace)
            }
        }
    }
}

/**
 * The field and what was found, or [beforeSearch]. All of it scrolls, because large text leaves no room for a list
 * under the rest. [onChoose] gets the name of the place alone, then with its locality, which tells it from
 * others of that name. While the user types, [whileTyping] comes before what was found so far.
 */
@Composable
private fun ColumnScope.Search(
    screen: Screen.Searching,
    viewModel: JourneyViewModel,
    onChoose: (name: String, address: String, coordinates: Coordinates) -> Unit,
    title: @Composable () -> Unit,
    belowField: @Composable () -> Unit = {},
    beforeSearch: LazyListScope.() -> Unit = {},
    whileTyping: LazyListScope.() -> Unit = {},
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val search = screen.search
    val list = rememberLazyListState()
    val hasResults =
        search?.stops != null && (search.stops.found().isNotEmpty() || search.addresses.found().isNotEmpty())
    val isAsked = search?.isAsked == true
    LaunchedEffect(hasResults, isAsked) {
        // They could be below the screen. While the user types, the field has to stay on it.
        if (hasResults && isAsked) list.scrollToItem(1)
    }
    LazyColumn(Modifier.weight(1f, fill = false), list) {
        item {
            Column(Modifier.padding(bottom = 12.dp), Arrangement.spacedBy(12.dp)) {
                title()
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
                // It would leave no room for suggestions above the keyboard.
                if (!screen.isTyping) belowField()
            }
        }
        if (screen.isTyping) whileTyping() else if (search == null) beforeSearch()
        if (search?.stops != null) {
            // Not before the stops, which would push them down.
            items(search.stops.found()) { stop ->
                val whereabouts = stop.coordinates?.takeIf { search.readsLikeAnother(stop) }?.let { whereabouts(it) }
                val towards = stop.towards?.let { stringResource(R.string.towards, it) }
                StopRow(stop.name, listOfNotNull(stop.service.label(), towards, whereabouts)) {
                    stop.coordinates?.let { onChoose(stop.name, stop.name, it) }
                }
            }
            items(search.addresses.found()) { address ->
                StopRow(address.name, address.details()) {
                    val nameAndLocality = listOfNotNull(address.name, address.locality).joinToString()
                    onChoose(address.name, nameAndLocality, address.coordinates)
                }
            }
        }
        if (screen.isTyping) item { belowField() }
    }
    // Below the list and not in it, where a long one would hide what is missing.
    if (search != null) SearchStatus(search)
}

private val Lookup<*>.isEmpty get() = this is Lookup.Found && results.isEmpty()

@Composable
private fun AddressResult.details(): List<String> {
    val label = when (val kind = kind) {
        is AddressResult.Kind.Stop -> kind.service.label()
        AddressResult.Kind.Postcode -> stringResource(R.string.place_postcode)
        AddressResult.Kind.Address -> stringResource(R.string.place_address)
        AddressResult.Kind.Street -> stringResource(R.string.place_street)
        AddressResult.Kind.Place -> stringResource(R.string.place_other)
    }
    return listOfNotNull(label, locality)
}

@Composable
private fun StopService.label(): String {
    val nationalRail = R.string.mode_national_rail.takeIf { hasNationalRail }
    return (modes.map { it.label } + listOfNotNull(nationalRail)).ifEmpty { listOf(R.string.place_stop) }
        .map { stringResource(it) }.joinToString()
}

/**
 * From the middle of London, because the app may not know where the user is. Differs for any two places more than
 * 150 m apart, which one distance and a direction do not ensure.
 */
@Composable
private fun whereabouts(place: Coordinates): String {
    val north = TRAFALGAR_SQUARE.metresNorthTo(place) / 1000
    val east = TRAFALGAR_SQUARE.metresEastTo(place) / 1000
    return stringResource(
        R.string.place_whereabouts,
        abs(north),
        stringResource(if (north < 0) R.string.direction_south else R.string.direction_north),
        abs(east),
        stringResource(if (east < 0) R.string.direction_west else R.string.direction_east),
    )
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
    if (!search.isFinished) CircularProgressIndicator()
}

@Composable
private fun Results(
    screen: Screen.Results,
    state: JourneyState,
    viewModel: JourneyViewModel,
    onOpenSettings: () -> Unit,
    onStartAlarm: (Alarm) -> Unit,
) {
    val options = remember(state, screen) { state.options(screen) }
    val status = state.status
    var now by remember { mutableStateOf(Clock.System.now()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(screen.plannedAt, lifecycle) {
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
    var filter by rememberSaveable { mutableStateOf(WayFilter.All) }
    val allWays = options.waysAt(screen.plannedFor, now)
    val ways = allWays.filter(filter::shows)
    val selected = screen.selectedOf(ways)
    val statuses by viewModel.statuses.collectAsState()
    val destination = label(screen.trip.to)
    var choosingTime by remember { mutableStateOf(false) }
    LaunchedEffect(status) {
        if (status == PlanningStatus.TimeUnreadable || status == PlanningStatus.TimePassed) choosingTime = true
    }
    val minutesToGetOut = state.minutesToGetOut(screen)
    fun toFollow(at: Instant) = selected?.toFollow(screen, destination, minutesToGetOut.minutes, at)
    // Started, because less than the time to get out may be left.
    val followed = toFollow(now)?.start(now)
    val keyboard = LocalSoftwareKeyboardController.current
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    fun chooseTime() {
        choosingTime = true
        scope.launch { list.scrollToItem(0) }
    }
    Column(Modifier.fillMaxSize(), Arrangement.spacedBy(-mapBehindPanel)) {
        JourneyMap(screen, selected, destination, now, viewModel, onChangeTime = ::chooseTime, Modifier.weight(3f))
        MapPanel(Modifier.weight(5f)) {
            LazyColumn(Modifier.weight(1f, fill = false), list, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    Column {
                        FlowRow(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton({ viewModel.pickPlace(End.From) }) {
                                Text(stringResource(R.string.journey_from_place, label(screen.trip.from)))
                            }
                            TextButton({
                                // It could cover what planning says.
                                keyboard?.hide()
                                viewModel.planAgain()
                            }) {
                                Text(stringResource(R.string.journey_plan_again))
                            }
                        }
                        Filters(filter) { filter = it }
                        if (choosingTime) {
                            TimeChooser(screen.trip.time, viewModel)
                            TextButton({
                                keyboard?.hide()
                                choosingTime = false
                            }) { Text(stringResource(R.string.journey_time_done)) }
                        }
                        // Below the fields, which would move while the user types.
                        Status(status, onOpenSettings)
                        if (state.savedPlacesLocked) Text(stringResource(R.string.places_locked))
                        if (screen.missing != null) {
                            Text(stringResource(R.string.journey_ways_missing))
                            Status(PlanningStatus.Failed(screen.missing), onOpenSettings)
                        }
                        if (ways.isEmpty()) {
                            val why = when {
                                allWays.isNotEmpty() -> R.string.journey_filter_none
                                screen.plannedFor != null -> R.string.journey_all_gone
                                else -> R.string.journey_all_gone_now
                            }
                            Text(stringResource(why))
                        }
                    }
                }
                items(ways, key = { it.takenLines.joinToString("\n") }) { way ->
                    OptionCard(
                        way,
                        isSelected = way == selected,
                        live = screen.liveFor(way),
                        statuses,
                        now,
                        onSelect = { viewModel.select(way) },
                        onOpenSettings,
                        onFollow = { departure ->
                            way.toFollow(
                                screen, destination, minutesToGetOut.minutes, Clock.System.now(), departure,
                            )?.let(onStartAlarm)
                        },
                        screen.plannedFor,
                    ) {
                        if (way == selected && followed != null) {
                            AlarmTime(
                                minutesToGetOut,
                                followed.alarmAt,
                                isBeforeLeaving = followed.alarmAt < followed.leaveAt,
                                canLessen = state.savedPlaces != null,
                                canAdd = state.savedPlaces != null,
                                viewModel::changeTimeToGetOut,
                            )
                        }
                    }
                }
            }
            if (followed != null) {
                FlowRow(
                    Modifier.fillMaxWidth().padding(top = 12.dp),
                    Arrangement.spacedBy(8.dp),
                    Arrangement.spacedBy(8.dp),
                ) {
                    val button = Modifier.weight(1f).heightIn(min = 48.dp)
                    // Less than usual at the sides, so that both fit beside each other on a small phone.
                    val padding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    Button({ toFollow(Clock.System.now())?.let(onStartAlarm) }, button, contentPadding = padding) {
                        Text(stringResource(R.string.journey_tell_me))
                    }
                    FilledTonalButton(
                        { selected?.toTrip(screen, destination, Clock.System.now())?.let(onStartAlarm) },
                        button,
                        contentPadding = padding,
                    ) { Text(stringResource(R.string.trip_start)) }
                }
            }
        }
    }
}

/** On one line, which scrolls when it is too long, to leave room for the ways. */
@Composable
private fun Filters(chosen: WayFilter, onChoose: (WayFilter) -> Unit) = Row(
    Modifier.horizontalScroll(rememberScrollState()),
    Arrangement.spacedBy(8.dp),
) {
    for (filter in WayFilter.entries) {
        val label = when (filter) {
            WayFilter.All -> R.string.journey_filter_all
            WayFilter.Walk -> R.string.walk
            WayFilter.Bus -> R.string.journey_filter_bus
            WayFilter.Train -> R.string.journey_filter_train
        }
        FilterChip(filter == chosen, { onChoose(filter) }, { Text(stringResource(label)) })
    }
}

@Composable
private fun plannedFor(time: ChosenTime?, now: Instant): String {
    if (time == null) return stringResource(R.string.journey_leaving_now)
    val text = when (time.kind) {
        ChosenTime.Kind.LeaveAt -> R.string.journey_leaving_at
        ChosenTime.Kind.ArriveBy -> R.string.journey_arriving_by
    }
    val day = LocalContext.current.dayUnlessToday(time.instant, now) ?: stringResource(R.string.journey_today)
    return stringResource(text, clockTime(time.instant, london), day)
}

/** Null when the app does not look up live departures for the first ride. */
private fun Screen.Results.liveFor(option: JourneyOption): Screen.Results.Live? =
    (option as? JourneyOption.Transit)?.ride?.boardingStop?.takeIf { it in boardingStops }
        ?.let { live[it] ?: Screen.Results.Live() }

/** The way that [option] takes, under the buttons of the screen. */
@Composable
private fun JourneyMap(
    screen: Screen.Results,
    option: JourneyOption?,
    destination: String,
    now: Instant,
    viewModel: JourneyViewModel,
    onChangeTime: () -> Unit,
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
        subject = screen.askedAt to option?.takenLines,
    )
    Row(
        Modifier
            .onSizeChanged { controlsHeight = it.height }
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        Arrangement.spacedBy(10.dp),
        Alignment.CenterVertically,
    ) {
        RoundMapButton(painterResource(R.drawable.ic_back), stringResource(R.string.back), viewModel::back)
        ChangeTrip(
            destination,
            plannedFor(screen.plannedFor, now),
            viewModel::pickPlace,
            onChangeTime,
            Modifier.weight(1f),
        )
    }
}

@Composable
private fun ChangeTrip(
    destination: String,
    time: String,
    onChangeEnd: (End) -> Unit,
    onChangeTime: () -> Unit,
    modifier: Modifier,
) = Box(modifier) {
    var choosing by remember { mutableStateOf(false) }
    MapPill({ choosing = true }) {
        Column(Modifier.weight(1f)) {
            Text(
                destination,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(time, style = MaterialTheme.typography.bodyMedium)
        }
        Icon(
            painterResource(R.drawable.ic_swap),
            stringResource(R.string.journey_change_trip),
            Modifier.size(20.dp),
        )
    }
    DropdownMenu(choosing, { choosing = false }) {
        for ((end, words) in listOf(
            End.From to R.string.journey_change_start,
            End.To to R.string.journey_change_destination,
        )) {
            DropdownMenuItem({ Text(stringResource(words)) }, { onChangeEnd(end) })
        }
        DropdownMenuItem({ Text(stringResource(R.string.journey_change_time)) }, {
            choosing = false
            onChangeTime()
        })
    }
}

/**
 * [live] is null when the app does not look up live departures for the first ride. [chosen] is the time that the
 * journey was planned for, and null for now.
 */
@Composable
internal fun OptionCard(
    option: JourneyOption,
    isSelected: Boolean,
    live: Screen.Results.Live?,
    statuses: Map<String, LineStatus>,
    now: Instant,
    onSelect: () -> Unit,
    onOpenSettings: () -> Unit,
    onFollow: (Departure) -> Unit,
    chosen: ChosenTime? = null,
    timeToGetOut: @Composable () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    // The phone's own for a journey that leaves now.
    val zone = chosen?.let { london }
    Surface(
        isSelected,
        onSelect,
        Modifier.fillMaxWidth().semantics { role = Role.RadioButton },
        shape = MaterialTheme.shapes.medium,
        color = if (isSelected) colors.surface else colors.surfaceContainer,
        border = BorderStroke(2.dp, if (isSelected) colors.onSurface else colors.surfaceContainer),
    ) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
            if (chosen == null) {
                SideBySide(start = { WhenToLeave(option, now) }, end = { Times(option, zone) })
            } else {
                // Not side by side, where a day and a time would not fit.
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        LocalContext.current.leaveAtText(option.leaveAt, now),
                        color = colors.primary,
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Marks(option.marks(chosen, now), chosen)
                    Times(option, zone)
                }
            }
            LegBar(option.walkSeconds.seconds.takeIf { option.walks.isNotEmpty() }, option.legs)
            timeToGetOut()
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FirstWalk(option)
                if (isSelected) option.legs.forEach { Leg(it, zone) }
            }
            LineStatusNotices(option.lines(now), statuses)
            if (option is JourneyOption.Transit && live != null) {
                NextDepartures(option, isSelected, live, now, onOpenSettings, onFollow)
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
            timeLeft <= Duration.ZERO -> stringResource(R.string.alarm_leave_now)
            timeLeft < 1.minutes -> stringResource(R.string.alarm_leave_soon)
            else -> stringResource(R.string.alarm_leave_in, timeLeft.inWholeMinutes)
        },
        color = if (problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        style = if (problem != null) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
    )
}

@Composable
private fun Marks(marks: List<Mark>, chosen: ChosenTime) = marks.forEach { mark ->
    Text(
        when (mark) {
            Mark.CannotMake -> stringResource(R.string.journey_cannot_make)
            Mark.CannotCatch -> stringResource(R.string.journey_cannot_catch, clockTime(chosen.instant, london))
            Mark.Late -> stringResource(R.string.journey_late)
        },
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.titleMedium,
    )
}

/** Why there is no time to leave for the departure that TfL chose. */
@StringRes
private fun JourneyOption.Transit.problem(now: Instant): Int? =
    tflChoice?.status?.whyNoTime ?: R.string.journey_too_late.takeUnless { isTflChoiceCatchable(now) }

@Composable
private fun Times(option: JourneyOption, zone: ZoneId?) {
    if (option is JourneyOption.Transit && !option.isAsPlanned) return ChangedTimes(option)
    val leave = clockTime(option.leaveAt, zone)
    val arrive = clockTime(option.arrivesAt, zone)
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
        stringResource(R.string.journey_starts_at_stop, option.ride.from.name, wholeMinutes(option.walkSeconds))
    } else {
        stringResource(R.string.journey_walk, wholeMinutes(option.walkSeconds))
    },
)

@Composable
private fun Leg(leg: JourneyLeg, zone: ZoneId?) = when (leg) {
    is JourneyLeg.Walk -> Text(leg.summary)
    is JourneyLeg.Ride -> {
        val departs = clockTime(leg.departsAt, zone)
        val ride = stringResource(R.string.journey_ride, departs, clockTime(leg.arrivesAt, zone), leg.summary)
        when (val line = leg.line) {
            null -> Text(ride)
            else -> LineBadges(listOf(line.name), line.mode) { Text(ride) }
        }
    }
}

/** As many as the user is likely to choose from. */
private const val DEPARTURES_SHOWN = 5

/** Those that the user can choose from when the way [isSelected], and else only when they come. */
@Composable
private fun NextDepartures(
    option: JourneyOption.Transit,
    isSelected: Boolean,
    live: Screen.Results.Live,
    now: Instant,
    onOpenSettings: () -> Unit,
    onFollow: (Departure) -> Unit,
) {
    val departures = option.departures(now).take(DEPARTURES_SHOWN)
    Column {
        if (departures.isNotEmpty()) {
            if (isSelected) {
                Text(stringResource(R.string.journey_next), style = MaterialTheme.typography.titleMedium)
            } else {
                val times = departures.map { clockTime(it.time) }
                Text(stringResource(R.string.journey_next_at, times.joinToString()))
            }
            option.everyMinutes(now)?.let { Text(stringResource(R.string.journey_every, it)) }
        } else if (live.isComplete) {
            Text(stringResource(R.string.journey_next_none))
        }
    }
    if (isSelected) {
        for (departure in departures) {
            val alarm = option.alarmFor(departure, now) ?: continue
            SideBySide(
                Modifier.fillMaxWidth(),
                start = { NextDeparture(departure, alarm.mode, option.startingWith(departure).arrivesAt) },
                end = { LeaveInButton(alarm.leaveIn(now).inWholeMinutes) { onFollow(departure) } },
            )
        }
    }
    Column { Freshness(live.loaded?.at, live.failure, now, onOpenSettings) }
}

@Composable
private fun NextDeparture(departure: Departure, mode: TransportMode, arrivesAt: Instant) =
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LineBadges(departure.lines, mode) {
            Text(
                stringResource(R.string.journey_comes_at, clockTime(departure.time)),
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
        Text(
            stringResource(R.string.journey_there_by, clockTime(arrivesAt)),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
