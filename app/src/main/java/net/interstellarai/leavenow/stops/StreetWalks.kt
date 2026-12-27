package net.interstellarai.leavenow.stops

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.tfl.StreetWalk
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.retryUntilLoaded

/**
 * TfL's last walk to each stop. Shared, so that the screen of saved stops, which may not send the position, has the
 * same time to leave as the open stop, and an active alarm the same walk. Never stored, because it shows where the user
 * was.
 */
class StreetWalks(private val load: suspend (from: Coordinates, to: Coordinates) -> StreetWalk?) {
    private val mutableState = MutableStateFlow(emptyMap<String, StreetWalk>())

    /** By the stop's `naptanId`. */
    val state: StateFlow<Map<String, StreetWalk>> = mutableState.asStateFlow()

    /** Sends the position to TfL, so only for a stop that is open or has an active alarm. Tries again until TfL answers. */
    suspend fun read(stop: SavedStop, from: Coordinates) {
        retryUntilLoaded {
            try {
                // Not by the stop's ID: TfL then ends the walk at another part of the interchange, up to 274 m away.
                load(from, stop.place)?.let { walk -> mutableState.update { it + (stop.naptanId to walk) } }
                null
            } catch (e: TflException) {
                e.failure
            }
        }
    }
}
