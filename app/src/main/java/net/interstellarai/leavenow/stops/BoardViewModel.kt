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
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.settings.Settings
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.TransportMode
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val REFRESH_EVERY = 30.seconds
private val FIRST_RETRY_AFTER = 5.seconds

class BoardViewModel(
    private val loadDepartures: suspend (naptanId: String, mode: TransportMode) -> List<Departure>,
    private val readLocation: suspend () -> LocationResult,
    private val settings: Flow<Settings>,
    private val now: () -> Instant = Clock.System::now,
) : ViewModel() {
    private val mutableState = MutableStateFlow<BoardState?>(null)

    /** Can still hold the stop shown before, until [show] is called for the next. */
    val state: StateFlow<BoardState?> = mutableState.asStateFlow()

    /** Keeps the board up to date until cancelled, which the screen does as soon as it is not visible. */
    suspend fun show(stop: SavedStop) = coroutineScope {
        // The user may have moved, or corrected a rejected key, since this stop was last shown.
        mutableState.update { shown ->
            shown?.showing(stop)?.copy(failure = null, location = null) ?: BoardState(stop)
        }
        launch { settings.collect { latest -> updateBoard { it.copy(settings = latest) } } }
        if (stop.exactWalkSeconds == null) {
            launch {
                val location = readLocation()
                updateBoard { it.copy(location = location) }
            }
        }
        refresh(stop)
    }

    private suspend fun refresh(stop: SavedStop) {
        var retryAfter = Duration.ZERO
        while (true) {
            val failure = load(stop)
            if (failure == null) {
                retryAfter = Duration.ZERO
                delay(REFRESH_EVERY)
            } else {
                updateBoard { it.copy(failure = failure) }
                if (!failure.isRetried) return
                retryAfter = nextRetry(retryAfter, failure)
                delay(retryAfter)
            }
        }
    }

    private suspend fun load(stop: SavedStop): TflFailure? {
        val departures = try {
            loadDepartures(stop.naptanId, stop.mode)
        } catch (e: TflException) {
            return e.failure
        }
        val at = now()
        // A train without an estimate can still be coming after its scheduled time.
        val upcoming = departures.filter { it.time >= at || it.status == Departure.Status.NoEstimate }
        updateBoard { it.copy(loaded = BoardState.Loaded(upcoming, at), failure = null) }
        return null
    }

    private fun updateBoard(change: (BoardState) -> BoardState) = mutableState.update { it?.let(change) }
}

internal val TflFailure.isRetried
    get() = when (this) {
        // Only the user can fix the key.
        TflFailure.InvalidKey -> false
        is TflFailure.RateLimited, TflFailure.ServerError, TflFailure.Unreachable, TflFailure.Unexpected -> true
    }

/** Always longer than [previous], which is zero for the first retry. */
internal fun nextRetry(previous: Duration, failure: TflFailure): Duration {
    val askedByTfl = (failure as? TflFailure.RateLimited)?.retryAfterSeconds?.seconds ?: Duration.ZERO
    return maxOf(previous * 2, FIRST_RETRY_AFTER, askedByTfl)
}
