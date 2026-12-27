package net.interstellarai.leavenow.journey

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
import net.interstellarai.leavenow.journey.Screen.Endpoints
import net.interstellarai.leavenow.journey.Screen.PickMatch
import net.interstellarai.leavenow.journey.Screen.PickPlace
import net.interstellarai.leavenow.journey.Screen.Results
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.location.toQuery
import net.interstellarai.leavenow.settings.Settings
import net.interstellarai.leavenow.stops.SavedStop
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.JourneyAnswer
import net.interstellarai.leavenow.tfl.LineStatus
import net.interstellarai.leavenow.tfl.LineStatuses
import net.interstellarai.leavenow.tfl.PlaceMatch
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.keepRefreshing
import kotlin.time.Clock
import kotlin.time.Instant

/** Do not log its places: they show where the user is and lives. */
class JourneyViewModel(
    private val tfl: TflClient,
    private val readLocation: suspend () -> LocationResult,
    settings: Flow<Settings>,
    savedStops: Flow<List<SavedStop>>,
    private val lineStatuses: LineStatuses,
    private val now: () -> Instant = Clock.System::now,
) : ViewModel() {
    private val mutableState = MutableStateFlow(JourneyState())
    val state: StateFlow<JourneyState> = mutableState.asStateFlow()

    /** As in [LineStatuses.state]. */
    val statuses: StateFlow<Map<String, LineStatus>> get() = lineStatuses.state

    private var request: Job? = null

    init {
        viewModelScope.launch { settings.collect { latest -> mutableState.update { it.copy(settings = latest) } } }
        viewModelScope.launch { savedStops.collect { latest -> mutableState.update { it.copy(savedStops = latest) } } }
    }

    fun open() = show(Endpoints())

    /** From the first screen, closes journey planning. */
    fun back() = show(state.value.screen?.parent)

    fun pickPlace(end: End) {
        val endpoints = state.value.screen as? Endpoints ?: return
        show(PickPlace(endpoints.copy(status = Endpoints.Status.Idle), end))
    }

    fun changeQuery(query: String) = updateScreen<PickPlace> { it.copy(query = query) }

    fun search() {
        val query = (state.value.screen as? PickPlace)?.query?.trim()
        if (query.isNullOrEmpty()) return
        request?.cancel()
        updateScreen<PickPlace> { it.copy(status = PickPlace.Status.Loading) }
        request = viewModelScope.launch {
            val status = try {
                PickPlace.Status.Results(
                    tfl.searchStops(query).mapNotNull { result ->
                        result.coordinates?.let { result to Place.Named(result.name, it.toQuery()) }
                    },
                )
            } catch (e: TflException) {
                PickPlace.Status.Failed(e.failure)
            }
            updateScreen<PickPlace> { it.copy(status = status) }
        }
    }

    fun choosePlace(place: Place) {
        val picking = state.value.screen as? PickPlace ?: return
        show(picking.parent.with(picking.end, place))
    }

    /** Plans at once, because that is what the user was doing when TfL asked which place was meant. */
    fun chooseMatch(match: PlaceMatch) {
        val picking = state.value.screen as? PickMatch ?: return
        plan(picking.parent.with(picking.end, Place.Named(match.name, match.query)))
    }

    /** Also plans again from the results. */
    fun plan() = when (val screen = state.value.screen) {
        is Endpoints -> plan(screen)
        is Results -> plan(screen.parent)
        is PickPlace, is PickMatch, null -> Unit
    }

    fun select(index: Int) = updateScreen<Results> { it.copy(selected = index) }

    private fun plan(endpoints: Endpoints) {
        val from = endpoints.from ?: return
        val to = endpoints.to ?: return
        show(endpoints.copy(status = Endpoints.Status.Planning))
        request = viewModelScope.launch {
            val next = screenAfterPlanning(endpoints, from, to)
            updateScreen<Endpoints> { next }
        }
    }

    private suspend fun screenAfterPlanning(endpoints: Endpoints, from: Place, to: Place): Screen {
        fun failed(status: Endpoints.Status) = endpoints.copy(status = status)

        var here: Coordinates? = null
        if (Place.CurrentLocation == from || Place.CurrentLocation == to) {
            here = when (val location = readLocation()) {
                is LocationResult.Found -> location.coordinates
                LocationResult.Refused -> return failed(Endpoints.Status.LocationRefused)
                LocationResult.Unavailable -> return failed(Endpoints.Status.LocationUnavailable)
            }
        }
        val answer = try {
            tfl.journeys(from.query(here), to.query(here))
        } catch (e: TflException) {
            return failed(Endpoints.Status.Failed(e.failure))
        }
        val idle = endpoints.copy(status = Endpoints.Status.Idle)
        return when (answer) {
            is JourneyAnswer.Planned ->
                if (answer.journeys.isEmpty()) {
                    failed(Endpoints.Status.NoJourney)
                } else {
                    Results(idle, answer.journeys, position = here)
                }
            JourneyAnswer.None -> failed(Endpoints.Status.NoJourney)
            is JourneyAnswer.Ambiguous -> {
                // One end at a time: if the other is unclear too, TfL says so again once this one is chosen.
                val (end, matches) = answer.from?.let { End.From to it } ?: (End.To to answer.to.orEmpty())
                if (matches.isEmpty()) failed(Endpoints.Status.UnknownPlace(end)) else PickMatch(idle, end, matches)
            }
        }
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

    /** Gives up on any request for the screen before. */
    private fun show(screen: Screen?) {
        request?.cancel()
        mutableState.update { it.copy(screen = screen) }
    }

    private inline fun <reified S : Screen> updateScreen(change: (S) -> Screen) =
        mutableState.update { state -> (state.screen as? S)?.let { state.copy(screen = change(it)) } ?: state }
}

/** Coordinates rather than an ID: TfL does not accept an interchange's, and leaves out the walk from a stop's. */
private fun Place.query(here: Coordinates?) = when (this) {
    Place.CurrentLocation -> checkNotNull(here) { "Location not read" }.toQuery()
    is Place.Named -> query
}
