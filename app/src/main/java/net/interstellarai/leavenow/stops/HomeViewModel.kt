package net.interstellarai.leavenow.stops

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.settings.Settings
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.REFRESH_EVERY
import net.interstellarai.leavenow.tfl.StreetWalk
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.keepRefreshing
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

data class HomeState(
    /** By the stop's `naptanId`. */
    val boards: Map<String, BoardState> = emptyMap(),
    /** Where the phone last was. Null while that is not known, or not allowed. */
    val position: Coordinates? = null,
) {
    fun boardOf(stop: SavedStop): BoardState = boards[stop.naptanId]?.showing(stop) ?: BoardState(stop)
}

/**
 * Of TfL's 50 requests a minute, those that may have gone out before this screen waits. The rest are for an alarm,
 * an open board, searches and journeys, which do not wait.
 */
private const val HOME_REQUESTS = 30

/** How many stops load at once, and so by how many the check of [HOME_REQUESTS] can be overrun. */
private const val LOADING_AT_ONCE = 4

class HomeViewModel(
    private val loadDepartures: suspend (naptanId: String, mode: TransportMode) -> List<Departure>,
    private val requestsInLastMinute: () -> Int,
    private val readLocation: suspend () -> LocationResult,
    /** What open stops have asked TfL for. This screen may not send the position to ask itself. */
    private val streetWalks: StateFlow<Map<String, StreetWalk>>,
    private val settings: Flow<Settings>,
    private val now: () -> Instant = Clock.System::now,
) : ViewModel() {
    private val mutableState = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = mutableState.asStateFlow()

    /** Keeps every stop up to date until cancelled, which the screen does as soon as it is not visible. */
    suspend fun show(stops: List<SavedStop>) = coroutineScope {
        // The user may have moved since. A failure stays, so that departures from before it do not pass for live.
        mutableState.update { shown ->
            shown.copy(boards = stops.associate { it.naptanId to shown.boardOf(it).copy(location = null) })
        }
        launch { settings.collect { latest -> updateBoards { it.copy(settings = latest) } } }
        launch {
            streetWalks.collect { walks -> updateBoards { it.copy(streetWalk = walks[it.stop.naptanId]) } }
        }
        launch {
            // Also when every stop has an exact walk time, because the map shows it.
            val location = readLocation()
            updateBoards { it.copy(location = location) }
            mutableState.update { it.copy(position = (location as? LocationResult.Found)?.coordinates) }
        }
        val turns = Semaphore(LOADING_AT_ONCE)
        for (stop in stops) {
            launch {
                delay(untilDue(state.value.boardOf(stop)))
                keepRefreshing {
                    turns.withPermit {
                        while (requestsInLastMinute() >= HOME_REQUESTS) delay(1.seconds)
                        load(stop)
                    }
                }
            }
        }
    }

    /** So that going back and forth between screens does not send a request for every stop each time. */
    private fun untilDue(board: BoardState): Duration {
        if (board.loaded == null || board.failure != null) return Duration.ZERO
        // The phone's clock can have been changed in between.
        return (REFRESH_EVERY - (now() - board.loaded.at)).coerceIn(Duration.ZERO, REFRESH_EVERY)
    }

    private suspend fun load(stop: SavedStop): TflFailure? {
        val departures = try {
            loadDepartures(stop.naptanId, stop.mode)
        } catch (e: TflException) {
            updateBoard(stop) { it.copy(failure = e.failure) }
            return e.failure
        }
        val at = now()
        updateBoard(stop) { it.answered(departures, at) }
        return null
    }

    private fun updateBoard(stop: SavedStop, change: (BoardState) -> BoardState) = mutableState.update { state ->
        state.copy(boards = state.boards + (stop.naptanId to change(state.boardOf(stop))))
    }

    private fun updateBoards(change: (BoardState) -> BoardState) = mutableState.update { state ->
        state.copy(boards = state.boards.mapValues { (_, board) -> change(board) })
    }
}
