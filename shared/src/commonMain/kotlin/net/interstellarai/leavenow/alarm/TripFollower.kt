package net.interstellarai.leavenow.alarm

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.io.IOException
import net.interstellarai.leavenow.journey.liveDepartures
import net.interstellarai.leavenow.location.Fix
import net.interstellarai.leavenow.logWarning
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.LineRoute
import net.interstellarai.leavenow.tfl.REFRESH_EVERY
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.nextRetry
import net.interstellarai.leavenow.tfl.waitForRoom
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Follows a trip by the [position] and the time, and looks up its next ride and the routes of its lines. */
class TripFollower(
    private val alarms: Alarms,
    private val tfl: TflClient,
    /** The latest one. Null while there is none. */
    private val position: StateFlow<Fix?>,
    private val loadDepartures: suspend (naptanId: String, mode: TransportMode) -> List<Departure> = tfl::departures,
) {
    private var routes = emptyMap<String, List<LineRoute>>()

    private val trip get() = alarms.current.value as? ActiveTrip

    /** Until cancelled. */
    suspend fun run(): Unit = coroutineScope {
        launch { lookUpNextRide() }
        launch { lookUpRoutes() }
        launch { follow() }
    }

    private suspend fun follow() {
        while (true) {
            change { it.at(position.value, Clock.System.now(), routes) }
            delay(1.seconds)
        }
    }

    private suspend fun change(change: (ActiveTrip) -> ActiveTrip) {
        trip?.let { alarms.changeTrip(it.startedAt, change) }
    }

    private suspend fun lookUpNextRide() {
        var hasFailed = false
        while (true) {
            val ride = trip?.nextRide(Clock.System.now())
            if (ride == null) {
                delay(1.seconds)
                continue
            }
            val failure = failureOf {
                waitForRoom(tfl::requestsInLastMinute)
                val departures = loadDepartures(ride.stopId, ride.mode)
                // As the ways page and the check of a followed journey judge them.
                val answer = tfl.liveDepartures(departures, listOf(ride.leg), Clock.System.now())
                change { it.withDepartures(ride, answer, Clock.System.now()) }
            }
            if (failure != null && !hasFailed) logWarning("TripFollower", "No live departures: $failure")
            hasFailed = failure != null
            // Never longer after more failures, because no one opens a page again to start afresh.
            val retryAfter = failure?.let { nextRetry(previous = Duration.ZERO, it) } ?: Duration.ZERO
            delay(maxOf(REFRESH_EVERY, retryAfter))
        }
    }

    private suspend fun lookUpRoutes() {
        var hasFailed = false
        while (true) {
            val lineId = trip?.let { t -> t.rideAhead?.let { t.steps[it].ride?.lineId } }
            if (lineId == null || lineId in routes) {
                delay(1.seconds)
                continue
            }
            val failure = failureOf {
                waitForRoom(tfl::requestsInLastMinute)
                val found = tfl.routes(lineId)
                routes = routes + (lineId to found)
            }
            if (failure != null && !hasFailed) logWarning("TripFollower", "No line routes: $failure")
            hasFailed = failure != null
            if (failure != null) delay(maxOf(REFRESH_EVERY, nextRetry(previous = Duration.ZERO, failure)))
        }
    }

    private suspend fun failureOf(load: suspend () -> Unit): TflFailure? = try {
        load()
        null
    } catch (e: TflException) {
        e.failure
    } catch (_: IOException) { // The settings, which hold the TfL key, could not be read.
        TflFailure.Unreachable
    }
}
