package net.interstellarai.leavenow.alarm

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.tfl.LineRoute
import net.interstellarai.leavenow.tfl.REFRESH_EVERY
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.VehicleCall
import net.interstellarai.leavenow.tfl.keepRefreshing
import net.interstellarai.leavenow.tfl.waitForRoom
import java.io.IOException
import kotlin.time.Clock
import kotlin.time.Instant

/** What moves on the map of a followed journey. */
data class TripMapState(
    /** Null while that is not known, or not allowed. */
    val position: Coordinates? = null,
    /** The last answer about the bus, however old. */
    val bus: BusCalls? = null,
)

/** The page runs both functions only while it is visible. */
class TripMapViewModel(
    private val loadCalls: suspend (vehicleId: String) -> List<VehicleCall>,
    private val loadRoutes: suspend (lineId: String) -> List<LineRoute>,
    private val requestsInLastMinute: () -> Int,
    private val readLocation: suspend () -> LocationResult,
    private val now: () -> Instant = Clock.System::now,
) : ViewModel() {
    private val mutableState = MutableStateFlow(TripMapState())
    val state: StateFlow<TripMapState> = mutableState.asStateFlow()

    /** Reads the position again and again until cancelled, because the user may be walking. */
    suspend fun keepPosition() {
        // One from before the page was last hidden can be far away by now.
        mutableState.update { it.copy(position = null) }
        while (true) {
            when (val location = readLocation()) {
                is LocationResult.Found -> mutableState.update { it.copy(position = location.coordinates) }
                LocationResult.Refused -> mutableState.update { it.copy(position = null) }
                LocationResult.Unavailable -> {}
            }
            delay(REFRESH_EVERY)
        }
    }

    /** Asks about this bus until cancelled, and forgets any other. */
    suspend fun keepBus(vehicleId: String?) {
        mutableState.update { state -> state.copy(bus = state.bus?.takeIf { it.vehicleId == vehicleId }) }
        if (vehicleId == null) return
        keepRefreshing {
            waitForRoom(requestsInLastMinute)
            load(vehicleId)
        }
    }

    private suspend fun load(vehicleId: String): TflFailure? {
        val bus = try {
            val calls = loadCalls(vehicleId)
            val readAt = now()
            val routes = calls.map { it.lineId }.distinct().flatMap { loadRoutes(it) }
            val expectedAt = calls.groupBy({ it.stopId }, { it.expectedAt }).mapValues { (_, times) -> times.min() }
            BusCalls(vehicleId, expectedAt, routes, readAt)
        } catch (e: TflException) {
            return e.failure
        } catch (_: IOException) {
            // The settings with the key cannot be read.
            return TflFailure.Unreachable
        }
        mutableState.update { it.copy(bus = bus) }
        return null
    }
}
