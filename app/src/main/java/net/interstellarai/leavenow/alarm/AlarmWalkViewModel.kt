package net.interstellarai.leavenow.alarm

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.stops.BoardState
import net.interstellarai.leavenow.stops.DatabaseLockedException
import net.interstellarai.leavenow.stops.SavedStop
import net.interstellarai.leavenow.stops.StreetWalks
import net.interstellarai.leavenow.stops.toSavedStop
import net.interstellarai.leavenow.tfl.StopOption
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.retryUntilLoaded

/** Finds the stop of an alarm, which holds only its ID, and the walk there. */
class AlarmWalkViewModel(
    private val findSaved: suspend (naptanId: String) -> SavedStop?,
    private val loadOptions: suspend (naptanId: String) -> List<StopOption>,
    private val readLocation: suspend () -> LocationResult,
    private val streetWalks: StreetWalks,
) : ViewModel() {
    private val mutableState = MutableStateFlow<BoardState?>(null)

    /** Has only what the map shows, so no departures or settings. Null until the stop is found. */
    val state: StateFlow<BoardState?> = mutableState.asStateFlow()

    /** Keeps the walk up to date until cancelled. Reads the position once. */
    suspend fun show(naptanId: String, mode: TransportMode) = coroutineScope {
        val known = state.value?.stop?.takeIf { it.naptanId == naptanId && it.mode == mode }
        if (known == null) mutableState.value = null
        val stop = known ?: find(naptanId, mode) ?: return@coroutineScope
        // Without the position from before, because the user may have moved since.
        mutableState.value = BoardState(stop)
        launch {
            streetWalks.state.collect { walks -> updateBoard { it.copy(streetWalk = walks[naptanId]) } }
        }
        val location = readLocation()
        updateBoard { it.copy(location = location) }
        if (location is LocationResult.Found) streetWalks.read(stop, location.coordinates)
    }

    /** Null when TfL does not know the stop, or refuses to say. */
    private suspend fun find(naptanId: String, mode: TransportMode): SavedStop? {
        val saved = try {
            findSaved(naptanId)
        } catch (_: DatabaseLockedException) {
            null
        }
        // A station can be saved for another of its modes, but is in the same place.
        return saved?.copy(mode = mode) ?: lookUp(naptanId, mode)
    }

    private suspend fun lookUp(naptanId: String, mode: TransportMode): SavedStop? {
        var found: SavedStop? = null
        retryUntilLoaded {
            try {
                found = loadOptions(naptanId)
                    .find { it.naptanId == naptanId && it.mode == mode }
                    ?.toSavedStop(existing = null)
                null
            } catch (e: TflException) {
                e.failure
            }
        }
        return found
    }

    private fun updateBoard(change: (BoardState) -> BoardState) = mutableState.update { it?.let(change) }
}
