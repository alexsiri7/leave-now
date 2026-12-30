package net.interstellarai.leavenow.journey

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.format
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import net.interstellarai.leavenow.journey.Screen.EditPlace
import net.interstellarai.leavenow.journey.Screen.FindAddress
import net.interstellarai.leavenow.journey.Screen.GetTo
import net.interstellarai.leavenow.journey.Screen.PickPlace
import net.interstellarai.leavenow.journey.Screen.Results
import net.interstellarai.leavenow.journey.Screen.Searching
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.logWarning
import net.interstellarai.leavenow.settings.Settings
import net.interstellarai.leavenow.stops.DatabaseLockedException
import net.interstellarai.leavenow.stops.FixedPlace
import net.interstellarai.leavenow.stops.SaveResult
import net.interstellarai.leavenow.stops.SavedPlace
import net.interstellarai.leavenow.stops.SavedPlaces
import net.interstellarai.leavenow.tfl.AddressResult
import net.interstellarai.leavenow.tfl.ChosenTime
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.LineStatus
import net.interstellarai.leavenow.tfl.LineStatuses
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.keepRefreshing
import net.interstellarai.leavenow.tfl.toLondonTime
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.uuid.Uuid

/** Do not log its places: they show where the user is and lives. */
class JourneyViewModel(
    private val tfl: TflClient,
    private val readLocation: suspend () -> LocationResult,
    settings: Flow<Settings>,
    private val savedPlaces: SavedPlaces,
    private val recentPlaces: RecentPlaces,
    private val lineStatuses: LineStatuses,
    private val now: () -> Instant = Clock.System::now,
) : ViewModel() {
    private val mutableState = MutableStateFlow(JourneyState())
    val state: StateFlow<JourneyState> = mutableState.asStateFlow()

    /** As in [LineStatuses.state]. */
    val statuses: StateFlow<Map<String, LineStatus>> get() = lineStatuses.state

    /** Apart from each other, because a search goes on when no journey was found or a place could not be saved. */
    private var searching: Job? = null
    private var planning: Job? = null
    private var saving: Job? = null

    init {
        viewModelScope.launch { settings.collect { latest -> mutableState.update { it.copy(settings = latest) } } }
        viewModelScope.launch {
            recentPlaces.all.collect { latest -> mutableState.update { it.copy(recentPlaces = latest) } }
        }
        viewModelScope.launch {
            try {
                combine(savedPlaces.all, savedPlaces.timesToGetOut, ::Pair).collect { (places, times) ->
                    mutableState.update { it.copy(savedPlaces = places, timesToGetOut = times) }
                }
            } catch (e: DatabaseLockedException) {
                logWarning("JourneyViewModel", "Saved places cannot be unlocked", e)
                mutableState.update { it.copy(savedPlacesLocked = true) }
            }
        }
    }

    /** Clears a search first where there is nowhere to go back to. */
    fun back() {
        val screen = state.value.screen
        if (screen is GetTo) return show(GetTo(screen.time))
        val parent = screen.parent ?: return
        show(parent)
        // Leaving gave up on planning for the time that is entered there.
        if (parent is Results && !parent.isForEnteredTime) plan(parent.trip)
    }

    /** For the journey that is shown. */
    fun pickPlace(end: End) {
        val results = state.value.screen as? Results ?: return
        show(PickPlace(results, results.trip, end))
    }

    fun changeQuery(query: String) {
        // The journey under way would take the place of the search that is being typed.
        dropPlanning()
        searching?.cancel()
        val typed = query.trim()
        val isLongEnough = typed.length >= TYPED_ENOUGH
        // What was found for the text before stays until there is something for this one.
        updateScreen<Searching> { it.with(query, it.search?.takeIf { isLongEnough }?.soFar()) }
        if (!isLongEnough) return
        searching = viewModelScope.launch {
            delay(SEARCH_PAUSE)
            find(typed, isAsked = false)
        }
    }

    /** From another app: plans the way there from here, now, or searches for it when it could be more than one place. */
    fun open(received: ReceivedPlace) = when (received) {
        is ReceivedPlace.Text -> {
            show(GetTo(query = received.text))
            search(goIfCertain = !received.isCut)
        }
        is ReceivedPlace.Position -> {
            val (name, coordinates) = received
            // Listed, so that the user can choose it again when it could not be planned.
            val place = AddressResult(name, locality = null, AddressResult.Kind.Place, coordinates)
            show(GetTo(query = name, search = PlaceSearch(Lookup.Found(emptyList()), Lookup.Found(listOf(place)))))
            // Not a recent one, because the user did not search for it.
            goTo(Place.Named(name, coordinates))
        }
    }

    fun search() = search(goIfCertain = false)

    private fun search(goIfCertain: Boolean) {
        val query = (state.value.screen as? Searching)?.query?.trim()
        if (query.isNullOrEmpty()) return
        dropPlanning()
        searching?.cancel()
        updateScreen<Searching> { it.with(search = PlaceSearch()) }
        searching = viewModelScope.launch { find(query, isAsked = true, goIfCertain) }
    }

    private suspend fun find(query: String, isAsked: Boolean, goIfCertain: Boolean = false) {
        var found = PlaceSearch(isAsked = isAsked)
        fun add(change: (PlaceSearch) -> PlaceSearch) {
            found = change(found)
            // Until there are stops, what was found for the text before stays.
            if (!isAsked && found.stops == null) return
            // Planning can have opened another screen since, which asks for the start.
            updateScreen<Searching> { if (it.query.trim() == query) it.with(search = found) else it }
        }
        coroutineScope {
            // Apart, because addresses can take much longer than stops.
            launch {
                // One without coordinates cannot be chosen, so it must not hide an address.
                val stops = lookup { tfl.searchStops(query).filter { it.coordinates != null } }
                add { it.copy(stopsFound = stops) }
            }
            launch {
                val addresses = lookup { tfl.searchAddresses(query) }
                add { it.copy(addressesFound = addresses) }
                val only = addresses.found().singleOrNull()
                if (goIfCertain && only?.isAtPostcode == true && isUntouched(query)) {
                    val address = listOfNotNull(only.name, only.locality).joinToString()
                    choosePlace(Place.Named(only.name, only.coordinates), address)
                }
            }
        }
    }

    /** Whether the user has done nothing yet since the search for [query] opened. */
    private fun isUntouched(query: String): Boolean {
        val (screen, status) = state.value.let { it.screen to it.status }
        return screen is GetTo && screen.query == query && screen.time == TimeForm() && status == null
    }

    /** Plans [trip] at once, whatever is on the screen. */
    fun open(trip: Trip) {
        show(GetTo(trip.time))
        plan(trip)
    }

    /** Plans the journey at once. [address] is what TfL calls the place, if that is more than its name. */
    fun choosePlace(place: Place, address: String? = null) {
        val screen = state.value.screen
        if (place is Place.Named && (screen is GetTo || screen is PickPlace)) keepAsRecent(place, address)
        goTo(place)
    }

    private fun keepAsRecent(place: Place.Named, address: String?) {
        val (latitude, longitude) = place.coordinates
        if (state.value.savedPlaces.orEmpty().any { it.coordinates == place.coordinates }) return
        viewModelScope.launch {
            recentPlaces.add(RecentPlace(place.name, address ?: place.name, latitude, longitude))
        }
    }

    private fun goTo(place: Place) = when (val screen = state.value.screen) {
        is GetTo -> plan(Trip(to = place, time = screen.time))
        is PickPlace -> plan(screen.trip.with(screen.end, place))
        is FindAddress, is EditPlace, is Results -> Unit
    }

    /** Null to leave now. */
    fun chooseTimeKind(kind: ChosenTime.Kind?) = changeTimeForm(planAfter = null) {
        if (kind == null || it.time.isNotBlank()) return@changeTimeForm it.copy(kind = kind)
        val start = now().toLondonTime().soon(kind)
        TimeForm(kind, start.date.format(enteredDate), start.time.toEntered())
    }

    /** What the user starts from: the next five minutes, or an hour later to arrive by. */
    private fun LocalDateTime.soon(kind: ChosenTime.Kind): LocalDateTime {
        // On the clock, whatever the zone: as UTC, no hour is skipped or repeated.
        val next = LocalDateTime(year, month, day, hour, minute).toInstant(TimeZone.UTC) + (5 - minute % 5).minutes
        return (if (kind == ChosenTime.Kind.ArriveBy) next + 1.hours else next).toLocalDateTime(TimeZone.UTC)
    }

    fun changeDate(date: String) = changeTimeForm(TYPING_PAUSE) { it.copy(date = date) }

    fun changeTime(time: String) = changeTimeForm(TYPING_PAUSE) { it.copy(time = time) }

    /** Where the ways are shown, plans them again [planAfter] the last change, or at once for null. */
    private fun changeTimeForm(planAfter: Duration?, change: (TimeForm) -> TimeForm) {
        // An answer that is under way would be for the time before.
        dropPlanning()
        fun Trip.changed() = copy(time = change(time))
        mutableState.update {
            val screen = when (val screen = it.screen) {
                is GetTo -> screen.copy(time = change(screen.time))
                is PickPlace -> screen.copy(trip = screen.trip.changed())
                is Results -> screen.copy(trip = screen.trip.changed())
                is FindAddress, is EditPlace -> screen
            }
            it.copy(screen = screen)
        }
        val trip = (state.value.screen as? Results)?.trip ?: return
        // Not in a job of its own, which could take the place of the one that asks TfL and that must stay cancellable.
        if (planAfter == null) return plan(trip)
        planning = viewModelScope.launch {
            delay(planAfter)
            // Cancels this job, which has nothing left to do.
            plan(trip)
        }
    }

    /** Asks for the address of one that is not set, to choose it on the screen that is open. */
    fun setFixed(fixed: FixedPlace) {
        val screen = state.value.screen
        if (screen is GetTo || screen is PickPlace) show(FindAddress(screen, fixed))
    }

    fun addPlace() {
        val opening = state.value.screen as? GetTo ?: return
        show(FindAddress(opening))
    }

    fun editPlace(place: SavedPlace) {
        val opening = state.value.screen as? GetTo ?: return
        show(EditPlace(opening, place, isSaved = true))
    }

    /** Lets the user give [place] a name, which makes it a saved one. */
    fun nameRecent(place: RecentPlace) {
        val opening = state.value.screen as? GetTo ?: return
        val unnamed = SavedPlace(Uuid.random().toString(), "", place.address, place.latitude, place.longitude)
        show(EditPlace(opening, unnamed, isSaved = false, place))
    }

    fun changeAddress() {
        val edit = state.value.screen as? EditPlace ?: return
        show(FindAddress(edit))
    }

    /** [address] is what TfL calls it. */
    fun chooseAddress(address: String, coordinates: Coordinates) {
        val finding = state.value.screen as? FindAddress ?: return
        val (latitude, longitude) = coordinates
        val edit = finding.parent as? EditPlace
        when {
            finding.fixed != null -> {
                val place = SavedPlace(finding.fixed.id, finding.fixed.title, address, latitude, longitude)
                saveFixed(place, finding.parent)
            }
            edit != null -> show(
                edit.copy(
                    place = edit.place.copy(address = address, latitude = latitude, longitude = longitude),
                    problem = null,
                ),
            )
            else -> {
                val place = SavedPlace(Uuid.random().toString(), name = "", address, latitude, longitude)
                show(EditPlace(finding.left(), place, isSaved = false))
            }
        }
    }

    private fun saveFixed(place: SavedPlace, parent: Screen) = launchSaving {
        when (val result = savedPlaces.save(place)) {
            SaveResult.Saved -> {
                show(parent)
                goTo(place.toPlace())
            }
            SaveResult.NotEncrypted, SaveResult.NotStored -> updateScreen<FindAddress> { it.copy(refusal = result) }
            SaveResult.NameTaken -> error("No other place can have the name of a fixed one")
        }
    }

    fun changeName(name: String) = updateScreen<EditPlace> { it.copy(name = name, problem = null) }

    fun savePlace() {
        val edit = state.value.screen as? EditPlace ?: return
        val place = edit.place.copy(name = edit.name.trim()).let { if (edit.isSaved) it else it.asFixedIfFree() }
        fun refuse(problem: EditPlace.Problem) = updateScreen<EditPlace> { it.copy(problem = problem) }
        if (place.name.isEmpty()) return refuse(EditPlace.Problem.NameMissing)
        launchSaving {
            when (savedPlaces.save(place)) {
                SaveResult.Saved -> updateScreen<EditPlace> { it.opening }
                SaveResult.NameTaken -> refuse(EditPlace.Problem.NameTaken)
                SaveResult.NotEncrypted -> refuse(EditPlace.Problem.NotEncrypted)
                SaveResult.NotStored -> refuse(EditPlace.Problem.NotStored)
            }
        }
    }

    /** A new place that the user calls Home or Work is that one, unless it is set. */
    private fun SavedPlace.asFixedIfFree(): SavedPlace {
        val fixed = FixedPlace.entries.find { it.title.equals(name, ignoreCase = true) } ?: return this
        val isSet = state.value.savedPlaces?.any { it.id == fixed.id } != false
        return if (isSet) this else copy(id = fixed.id, name = fixed.title)
    }

    fun removePlace() {
        val edit = state.value.screen as? EditPlace ?: return
        launchSaving {
            val isRemoved = if (edit.recent == null) {
                savedPlaces.remove(edit.place.id)
            } else {
                recentPlaces.remove(edit.recent)
            }
            updateScreen<EditPlace> { if (isRemoved) it.opening else it.copy(problem = EditPlace.Problem.NotStored) }
        }
    }

    private fun launchSaving(save: suspend () -> Unit) {
        saving?.cancel()
        saving = viewModelScope.launch { save() }
    }

    /** Plans the journey that is shown again, for the time that is now entered. */
    fun planAgain() {
        val results = state.value.screen as? Results ?: return
        plan(results.trip)
    }

    fun select(way: JourneyOption) = updateScreen<Results> {
        if (it.chosenLines == way.takenLines) it else it.copy(chosenLines = way.takenLines, chosenLeaveAt = null)
    }

    /** Also selects the way that it takes. */
    fun selectTime(journey: JourneyOption) =
        updateScreen<Results> { it.copy(chosenLines = journey.takenLines, chosenLeaveAt = journey.leaveAt) }

    /** For how often each ride comes. A failure is not reported, because the journey is as good without. */
    suspend fun loadTimetables(sections: Set<LineSection>) {
        for (section in sections) {
            val timetable = try {
                tfl.timetable(section.lineId, section.from, section.to)
            } catch (e: TflException) {
                logWarning("JourneyViewModel", "No timetable for line ${section.lineId}", e)
                continue
            }
            updateScreen<Results> { it.copy(timetables = it.timetables + (section to timetable)) }
        }
    }

    /** For the start of the journey that is shown, now and later. */
    fun changeTimeToGetOut(byMinutes: Int) {
        val current = state.value
        val start = current.startId(current.screen as? Results ?: return)
        // Not in place of the one before, because each tap counts.
        viewModelScope.launch {
            val isStored = savedPlaces.changeTimeToGetOut(start, byMinutes)
            updateScreen<Results> { it.copy(timeToGetOutNotStored = !isStored) }
        }
    }

    /** Without a journey to show, the user stays where they chose, and can choose again. */
    private fun plan(trip: Trip) {
        dropPlanning()
        val time = trip.time.toChosenTime()
        if (time == null && trip.time.kind != null) return refuseTime(PlanningStatus.TimeUnreadable)
        if (time?.hasPassed(now()) == true) return refuseTime(PlanningStatus.TimePassed)
        mutableState.update { it.copy(status = PlanningStatus.Planning) }
        planning = viewModelScope.launch {
            val planned = stateAfterPlanning(trip, time)
            mutableState.update(planned)
        }
    }

    private fun refuseTime(problem: PlanningStatus) = mutableState.update {
        val screen = it.screen
        it.copy(status = problem, screen = if (screen is PickPlace) screen.copy(asksForTime = true) else screen)
    }

    private suspend fun stateAfterPlanning(trip: Trip, time: ChosenTime?): (JourneyState) -> JourneyState {
        fun failed(status: PlanningStatus) = { state: JourneyState -> state.copy(status = status) }

        var here: Coordinates? = null
        if (Place.CurrentLocation == trip.from || Place.CurrentLocation == trip.to) {
            here = when (val location = readLocation()) {
                is LocationResult.Found -> location.coordinates
                LocationResult.Refused -> return withoutLocation(trip, PlanningStatus.LocationRefused)
                LocationResult.Unavailable -> return withoutLocation(trip, PlanningStatus.LocationUnavailable)
            }
        }
        val from = trip.from.coordinates(here)
        val to = trip.to.coordinates(here)
        val (journeys, failure) = tfl.waysAround(from, to, time)
        if (journeys.isEmpty()) return failed(failure?.let(PlanningStatus::Failed) ?: PlanningStatus.NoJourney)
        val results = Results(trip, journeys, plannedAt = now(), time, position = here, missing = failure)
        return { it.copy(screen = results, status = null) }
    }

    /** Asks for the start if that is what is missing. */
    private fun withoutLocation(trip: Trip, problem: PlanningStatus) = { state: JourneyState ->
        if (trip.from == Place.CurrentLocation) {
            val screen = state.screen
            val parent = if (screen is PickPlace) screen.parent else screen.left()
            state.copy(screen = PickPlace(parent, trip, End.From, locationProblem = problem), status = null)
        } else {
            state.copy(status = problem)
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
        if (results.plannedFor == null) launch { keepPlanned(results) }
    }

    /**
     * Plans [shown] again, because ways for now soon leave without the user. What the user sees stays until TfL has
     * answered. The way that they chose stays after that too, and so does that a change could not be stored.
     */
    private suspend fun keepPlanned(shown: Results) {
        delay(shown.plannedAt + PLANNED_EVERY - now())
        while (true) {
            plannedAgain(shown.trip)?.let { latest ->
                updateScreen<Results> {
                    val isShown = it.plannedAt == shown.plannedAt && it.trip == shown.trip
                    if (!isShown) return@updateScreen it
                    latest.copy(
                        chosenLines = it.chosenLines,
                        chosenLeaveAt = it.chosenLeaveAt,
                        live = it.live,
                        timetables = it.timetables,
                        askedAt = it.askedAt,
                        timeToGetOutNotStored = it.timeToGetOutNotStored,
                    )
                }
            }
            delay(PLANNED_EVERY)
        }
    }

    /** For now. Null unless everything could be looked up. */
    private suspend fun plannedAgain(trip: Trip): Results? {
        val here = if (Place.CurrentLocation == trip.from || Place.CurrentLocation == trip.to) {
            (readLocation() as? LocationResult.Found)?.coordinates ?: return null
        } else {
            null
        }
        val (journeys, failure) = tfl.plannedWays(trip.from.coordinates(here), trip.to.coordinates(here), time = null)
        if (failure != null || journeys.isEmpty()) return null
        return Results(trip, journeys, plannedAt = now(), position = here)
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

    /** So that a late answer does not replace what the user has done since. */
    private fun dropPlanning() {
        planning?.cancel()
        mutableState.update { it.copy(status = null) }
    }

    /** Gives up on any request for the screen before, and on moving on once its place is saved. */
    private fun show(screen: Screen) {
        dropPlanning()
        searching?.cancel()
        saving?.cancel()
        mutableState.update { it.copy(screen = screen) }
    }

    private inline fun <reified S : Screen> updateScreen(change: (S) -> Screen) =
        mutableState.update { state -> (state.screen as? S)?.let { state.copy(screen = change(it)) } ?: state }
}

/** For ways that leave now. */
private val PLANNED_EVERY = 1.minutes

/** So that half a time is not planned for. */
private val TYPING_PAUSE = 1.seconds

/** Before what the user types is searched for, so that not every letter asks TfL. */
private val SEARCH_PAUSE = 600.milliseconds

/** Fewer letters say too little to search for. */
private const val TYPED_ENOUGH = 3

/** For a user who may come back. An unfinished search would never finish, because leaving gives up on it. */
private fun Screen.left() = if (this is Searching && search?.isFinished == false) with(search = null) else this

/** The screen that opened the app, as the user left it. */
private val Screen.opening: Screen get() = parent?.opening ?: this

/** Coordinates rather than an ID: TfL does not accept an interchange's, and leaves out the walk from a stop's. */
fun Place.coordinates(here: Coordinates?): Coordinates = when (this) {
    Place.CurrentLocation -> checkNotNull(here) { "Location not read" }
    is Place.Named -> coordinates
}
