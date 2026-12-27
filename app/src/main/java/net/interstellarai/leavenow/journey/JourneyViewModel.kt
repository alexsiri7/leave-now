package net.interstellarai.leavenow.journey

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.interstellarai.leavenow.journey.Screen.EditPlace
import net.interstellarai.leavenow.journey.Screen.Endpoints
import net.interstellarai.leavenow.journey.Screen.FindAddress
import net.interstellarai.leavenow.journey.Screen.PickPlace
import net.interstellarai.leavenow.journey.Screen.Results
import net.interstellarai.leavenow.journey.Screen.Searching
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.settings.Settings
import net.interstellarai.leavenow.stops.DatabaseLockedException
import net.interstellarai.leavenow.stops.FixedPlace
import net.interstellarai.leavenow.stops.SaveResult
import net.interstellarai.leavenow.stops.SavedPlace
import net.interstellarai.leavenow.stops.SavedPlaces
import net.interstellarai.leavenow.stops.SavedStop
import net.interstellarai.leavenow.tfl.ChosenTime
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.LineStatus
import net.interstellarai.leavenow.tfl.LineStatuses
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.keepRefreshing
import net.interstellarai.leavenow.tfl.london
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.time.toJavaInstant

/** Do not log its places: they show where the user is and lives. */
class JourneyViewModel(
    private val tfl: TflClient,
    private val readLocation: suspend () -> LocationResult,
    settings: Flow<Settings>,
    savedStops: Flow<List<SavedStop>>,
    private val savedPlaces: SavedPlaces,
    private val lineStatuses: LineStatuses,
    private val now: () -> Instant = Clock.System::now,
) : ViewModel() {
    private val mutableState = MutableStateFlow(JourneyState())
    val state: StateFlow<JourneyState> = mutableState.asStateFlow()

    /** As in [LineStatuses.state]. */
    val statuses: StateFlow<Map<String, LineStatus>> get() = lineStatuses.state

    private var request: Job? = null

    /** Apart from [request], because a search goes on when a place could not be saved. */
    private var saving: Job? = null

    init {
        viewModelScope.launch { settings.collect { latest -> mutableState.update { it.copy(settings = latest) } } }
        viewModelScope.launch { savedStops.collect { latest -> mutableState.update { it.copy(savedStops = latest) } } }
        viewModelScope.launch {
            try {
                savedPlaces.all.collect { latest -> mutableState.update { it.copy(savedPlaces = latest) } }
            } catch (e: DatabaseLockedException) {
                Log.w("JourneyViewModel", "Saved places cannot be unlocked", e)
                mutableState.update { it.copy(savedPlacesLocked = true) }
            }
        }
    }

    fun open() = show(Endpoints())

    /** From the first screen, closes journey planning. */
    fun back() = show(state.value.screen?.parent)

    fun pickPlace(end: End) {
        val endpoints = state.value.screen as? Endpoints ?: return
        show(PickPlace(endpoints.copy(status = Endpoints.Status.Idle), end))
    }

    fun changeQuery(query: String) = updateScreen<Searching> { it.with(query = query) }

    fun search() {
        val query = (state.value.screen as? Searching)?.query?.trim()
        if (query.isNullOrEmpty()) return
        request?.cancel()
        updateScreen<Searching> { it.with(search = PlaceSearch()) }
        request = viewModelScope.launch {
            // Apart, because addresses can take much longer than stops.
            launch {
                // One without coordinates cannot be chosen, so it must not hide an address.
                val stops = lookup { tfl.searchStops(query).filter { it.coordinates != null } }
                updateSearch { it.copy(stopsFound = stops) }
            }
            launch {
                val addresses = lookup { tfl.searchAddresses(query) }
                updateSearch { it.copy(addressesFound = addresses) }
            }
        }
    }

    private suspend fun <T> lookup(find: suspend () -> List<T>): Lookup<T> = try {
        Lookup.Found(find())
    } catch (e: TflException) {
        Lookup.Failed(e.failure)
    }

    private fun updateSearch(change: (PlaceSearch) -> PlaceSearch) =
        updateScreen<Searching> { it.with(search = it.search?.let(change)) }

    fun choosePlace(place: Place) {
        val picking = state.value.screen as? PickPlace ?: return
        show(picking.parent.with(picking.end, place))
    }

    /** Null to leave now. */
    fun chooseTimeKind(kind: ChosenTime.Kind?) = changeTimeForm {
        val today = now().toJavaInstant().atZone(london).toLocalDate()
        it.copy(kind = kind, date = if (kind == null) it.date else it.date.ifBlank { today.format(enteredDate) })
    }

    fun changeDate(date: String) = changeTimeForm { it.copy(date = date) }

    fun changeTime(time: String) = changeTimeForm { it.copy(time = time) }

    private fun changeTimeForm(change: (TimeForm) -> TimeForm) = when (val screen = state.value.screen) {
        // An answer that is under way would be for the time before.
        is Endpoints -> show(screen.copy(time = change(screen.time), status = Endpoints.Status.Idle))
        is Results -> updateScreen<Results> {
            it.copy(parent = it.parent.copy(time = change(it.parent.time)))
        }
        is Searching, is EditPlace, null -> Unit
    }

    /** Asks for its address first when it is not set. */
    fun chooseFixed(fixed: FixedPlace) {
        val picking = state.value.screen as? PickPlace ?: return
        val saved = state.value.savedPlaces?.find { it.id == fixed.id }
        if (saved != null) choosePlace(saved.toPlace()) else show(FindAddress(picking, picking, fixed))
    }

    fun addPlace() {
        val picking = state.value.screen as? PickPlace ?: return
        show(FindAddress(picking, picking))
    }

    fun editPlace(place: SavedPlace) {
        val picking = state.value.screen as? PickPlace ?: return
        show(EditPlace(picking, picking, place, isSaved = true))
    }

    fun changeAddress() {
        val edit = state.value.screen as? EditPlace ?: return
        show(FindAddress(edit, edit.picking))
    }

    /** [address] is what TfL calls it. */
    fun chooseAddress(address: String, coordinates: Coordinates) {
        val finding = state.value.screen as? FindAddress ?: return
        val (latitude, longitude) = coordinates
        val edit = finding.parent as? EditPlace
        when {
            finding.fixed != null -> {
                val place = SavedPlace(finding.fixed.id, finding.fixed.title, address, latitude, longitude)
                saveFixed(place, finding.picking)
            }
            edit != null -> show(
                edit.copy(
                    place = edit.place.copy(address = address, latitude = latitude, longitude = longitude),
                    problem = null,
                ),
            )
            else -> {
                // Leaving gives up on the search, so an unfinished one would never finish for a user who comes back.
                val parent = if (finding.search?.isFinished == true) finding else finding.copy(search = null)
                val place = SavedPlace(UUID.randomUUID().toString(), name = "", address, latitude, longitude)
                show(EditPlace(parent, finding.picking, place, isSaved = false))
            }
        }
    }

    private fun saveFixed(place: SavedPlace, picking: PickPlace) = launchSaving {
        when (savedPlaces.save(place)) {
            SaveResult.Saved -> show(picking.parent.with(picking.end, place.toPlace()))
            SaveResult.NotEncrypted -> updateScreen<FindAddress> { it.copy(isRefused = true) }
            SaveResult.NameTaken -> error("No other place can have the name of a fixed one")
        }
    }

    fun changeName(name: String) = updateScreen<EditPlace> { it.copy(name = name, problem = null) }

    fun savePlace() {
        val edit = state.value.screen as? EditPlace ?: return
        val place = edit.place.copy(name = edit.name.trim())
        fun refuse(problem: EditPlace.Problem) = updateScreen<EditPlace> { it.copy(problem = problem) }
        if (place.name.isEmpty()) return refuse(EditPlace.Problem.NameMissing)
        launchSaving {
            when (savedPlaces.save(place)) {
                SaveResult.Saved -> show(edit.picking.withSaved(place.id, place.toPlace()))
                SaveResult.NameTaken -> refuse(EditPlace.Problem.NameTaken)
                SaveResult.NotEncrypted -> refuse(EditPlace.Problem.NotEncrypted)
            }
        }
    }

    fun removePlace() {
        val edit = state.value.screen as? EditPlace ?: return
        launchSaving {
            savedPlaces.remove(edit.place.id)
            show(edit.picking.withSaved(edit.place.id, null))
        }
    }

    private fun PickPlace.withSaved(id: String, place: Place?) = copy(parent = parent.withSaved(id, place))

    private fun launchSaving(save: suspend () -> Unit) {
        saving?.cancel()
        saving = viewModelScope.launch { save() }
    }

    /** Also plans again from the results. */
    fun plan() = when (val screen = state.value.screen) {
        is Endpoints -> plan(screen)
        is Results -> plan(screen.parent)
        is Searching, is EditPlace, null -> Unit
    }

    fun select(index: Int) = updateScreen<Results> { it.copy(selected = index) }

    private fun plan(endpoints: Endpoints) {
        val from = endpoints.from ?: return
        val to = endpoints.to ?: return
        val time = endpoints.time.toChosenTime()
        if (time == null && endpoints.time.kind != null) {
            return show(endpoints.copy(status = Endpoints.Status.TimeUnreadable))
        }
        if (time?.hasPassed(now()) == true) return show(endpoints.copy(status = Endpoints.Status.TimePassed))
        show(endpoints.copy(status = Endpoints.Status.Planning))
        request = viewModelScope.launch {
            val next = screenAfterPlanning(endpoints, from, to, time)
            updateScreen<Endpoints> { next }
        }
    }

    private suspend fun screenAfterPlanning(
        endpoints: Endpoints,
        from: Place,
        to: Place,
        time: ChosenTime?,
    ): Screen {
        fun failed(status: Endpoints.Status) = endpoints.copy(status = status)

        var here: Coordinates? = null
        if (Place.CurrentLocation == from || Place.CurrentLocation == to) {
            here = when (val location = readLocation()) {
                is LocationResult.Found -> location.coordinates
                LocationResult.Refused -> return failed(Endpoints.Status.LocationRefused)
                LocationResult.Unavailable -> return failed(Endpoints.Status.LocationUnavailable)
            }
        }
        val journeys = try {
            tfl.journeys(from.coordinates(here), to.coordinates(here), time)
        } catch (e: TflException) {
            return failed(Endpoints.Status.Failed(e.failure))
        }
        if (journeys.isEmpty()) return failed(Endpoints.Status.NoJourney)
        return Results(endpoints.copy(status = Endpoints.Status.Idle), journeys, time, position = here)
    }

    /**
     * Keeps the live departures and line statuses up to date until cancelled, which the screen does as soon as it is
     * not visible.
     */
    suspend fun showResults() = coroutineScope {
        val results = state.value.screen as? Results ?: return@coroutineScope
        // Apart, so that a stop that fails does not hold up the others.
        for (stop in results.boardingStops) launch { keepRefreshing { load(stop) } }
        launch { lineStatuses.keepUpToDate(state.map(::lineIds)) }
    }

    private fun lineIds(state: JourneyState): Set<String> {
        val results = state.screen as? Results ?: return emptySet()
        val at = now()
        return state.options(results).flatMap { it.lines(at) }.mapNotNull { it.id }.toSet()
    }

    private suspend fun load(stop: BoardingStop): TflFailure? {
        val departures = try {
            tfl.departures(stop.naptanId, stop.mode)
        } catch (e: TflException) {
            updateLive(stop) { it.copy(failure = e.failure) }
            return e.failure
        }
        val (loaded, failure) = withCalls(stop, departures, now())
        updateLive(stop) { Results.Live(loaded, failure) }
        return failure
    }

    /**
     * With where the trains and buses call. Adds to what is already known, up to the first failure: after a rate limit
     * the others would fail too.
     */
    private suspend fun withCalls(
        stop: BoardingStop,
        departures: List<Departure>,
        at: Instant,
    ): Pair<LiveDepartures, TflFailure?> {
        val current = state.value
        val results = current.screen as? Results ?: return LiveDepartures(departures, emptyMap(), at) to null
        val known = results.live[stop]?.loaded
        var live = LiveDepartures(departures, known?.routes.orEmpty(), at, known?.timetables.orEmpty())
        fun options() = current.options(results.copy(live = mapOf(stop to Results.Live(live))))
            .filterIsInstance<JourneyOption.Transit>()
            .filter { it.ride.boardingStop == stop }
        val failure = try {
            while (true) {
                // Asked again after each line, because the routes of TfL's own train tell that it is late, and then
                // more departures are earlier ones.
                val line = options().flatMap { it.linesToLookUp(at) }.find { it !in live.routes } ?: break
                live = live.copy(routes = live.routes + (line to tfl.routes(line)))
            }
            for (start in options().mapNotNull { it.timetableToLookUp(at) }.toSet() - live.timetables.keys) {
                val timetable = tfl.timetable(PICCADILLY, start, TURNHAM_GREEN)
                live = live.copy(timetables = live.timetables + (start to timetable))
            }
            null
        } catch (e: TflException) {
            e.failure
        }
        return live to failure
    }

    private fun updateLive(stop: BoardingStop, change: (Results.Live) -> Results.Live) =
        updateScreen<Results> { it.copy(live = it.live + (stop to change(it.live[stop] ?: Results.Live()))) }

    /** Gives up on any request for the screen before, and on moving on once its place is saved. */
    private fun show(screen: Screen?) {
        request?.cancel()
        saving?.cancel()
        mutableState.update { it.copy(screen = screen) }
    }

    private inline fun <reified S : Screen> updateScreen(change: (S) -> Screen) =
        mutableState.update { state -> (state.screen as? S)?.let { state.copy(screen = change(it)) } ?: state }
}

/** Coordinates rather than an ID: TfL does not accept an interchange's, and leaves out the walk from a stop's. */
private fun Place.coordinates(here: Coordinates?): Coordinates = when (this) {
    Place.CurrentLocation -> checkNotNull(here) { "Location not read" }
    is Place.Named -> coordinates
}
