package net.interstellarai.leavenow.stops

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.settings.Settings
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.Line
import net.interstellarai.leavenow.tfl.LineStatus
import net.interstellarai.leavenow.tfl.LineStatuses
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.keepRefreshing
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

class BoardViewModel(
    private val loadDepartures: suspend (naptanId: String, mode: TransportMode) -> List<Departure>,
    private val loadLines: suspend (naptanId: String, mode: TransportMode) -> List<Line>,
    private val readLocation: suspend () -> LocationResult,
    private val streetWalks: StreetWalks,
    private val settings: Flow<Settings>,
    private val lineStatuses: LineStatuses,
    private val now: () -> Instant = Clock.System::now,
) : ViewModel() {
    private val mutableState = MutableStateFlow<BoardState?>(null)

    /** Can still hold the stop shown before, until [show] is called for the next. */
    val state: StateFlow<BoardState?> = mutableState.asStateFlow()

    /** As in [LineStatuses.state]. */
    val statuses: StateFlow<Map<String, LineStatus>> get() = lineStatuses.state

    /** Keeps the board up to date until cancelled, which the screen does as soon as it is not visible. */
    suspend fun show(stop: SavedStop) = coroutineScope {
        // The user may have moved since. A failure stays, so that departures from before it do not pass for live.
        mutableState.update { shown ->
            shown?.showing(stop)?.copy(location = null, servedFailed = false) ?: BoardState(stop)
        }
        launch { settings.collect { latest -> updateBoard { it.copy(settings = latest) } } }
        launch {
            streetWalks.state.collect { walks -> updateBoard { it.copy(streetWalk = walks[stop.naptanId]) } }
        }
        launch {
            // Also for a stop with an exact walk time, because the map shows the walk.
            val location = readLocation()
            updateBoard { it.copy(location = location) }
            if (location is LocationResult.Found) streetWalks.read(stop, location.coordinates)
        }
        launch {
            lineStatuses.keepUpToDate(state.map { board -> board?.lines.orEmpty().mapNotNull { it.id }.toSet() })
        }
        // Once is enough: the lines at a stop do not change while it is shown.
        if (state.value?.served == null) launch { keepRefreshing(every = Duration.INFINITE) { loadServed(stop) } }
        keepRefreshing { load(stop) }
    }

    private suspend fun loadServed(stop: SavedStop): TflFailure? {
        val lines = try {
            loadLines(stop.naptanId, stop.mode)
        } catch (e: TflException) {
            updateBoard { it.copy(servedFailed = true) }
            return e.failure
        }
        updateBoard { it.copy(served = lines, servedFailed = false) }
        return null
    }

    private suspend fun load(stop: SavedStop): TflFailure? {
        val departures = try {
            loadDepartures(stop.naptanId, stop.mode)
        } catch (e: TflException) {
            updateBoard { it.copy(failure = e.failure) }
            return e.failure
        }
        val at = now()
        updateBoard { it.answered(departures, at) }
        return null
    }

    private fun updateBoard(change: (BoardState) -> BoardState) = mutableState.update { it?.let(change) }
}
