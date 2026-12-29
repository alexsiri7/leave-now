package net.interstellarai.leavenow.alarm

import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.tfl.LineRoute
import net.interstellarai.leavenow.tfl.Stop
import net.interstellarai.leavenow.tfl.TransportMode
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** A bus that TfL lists live, and the stop where the user takes it. */
data class AwaitedBus(val vehicleId: String, val stopId: String)

/** Null when TfL lists none, and for a train. */
val FollowedJourney.awaitedBus: AwaitedBus?
    get() {
        val session = tracked?.takeIf { !noWay && it.drop == null && it.mode == TransportMode.BUS } ?: return null
        return session.followed.departure.vehicleId?.let { AwaitedBus(it, session.naptanId) }
    }

/** About where a bus is. It is on its way along [hop], which is only the next stop when none before that is known. */
data class BusOnItsWay(val place: Coordinates, val stopsAway: Int, val hop: List<Coordinates>)

/** What TfL said of a bus at [readAt]: when it expects it at its next stops, by ID, and the [routes] of its line. */
data class BusCalls(
    val vehicleId: String,
    val expectedAt: Map<String, Instant>,
    val routes: List<LineRoute>,
    val readAt: Instant,
) {
    /** Null once the bus has passed that stop, and when nothing tells where the bus is. */
    fun onItsWayTo(stopId: String, now: Instant): BusOnItsWay? {
        if (now - readAt > FRESH_FOR) return null
        // TfL goes on listing a stop for up to a minute after the bus was due there.
        val ahead = expectedAt.filterValues { it >= now }
        val atUser = ahead[stopId] ?: return null
        val (nextId, nextAt) = ahead.minBy { it.value }
        val stops = routes.map { it.stops }.find { stops -> stops.any { nextId in it.ids } } ?: return null
        val index = stops.indexOfFirst { nextId in it.ids }
        val next = stops[index].coordinates ?: return null
        // By time and not by the route, because TfL leaves out closed stops, and a bus can turn round before the user's.
        val stopsAway = ahead.values.count { it < atUser }
        val previous = stops.getOrNull(index - 1)
        val from = previous?.coordinates ?: return BusOnItsWay(next, stopsAway, listOf(next))
        val leftAt = previous.expectedAt()?.takeIf { it < now }
            ?: (nextAt - (from.straightLineMetresTo(next) / BUS_METRES_PER_SECOND).seconds)
        val travelled = ((now - leftAt) / (nextAt - leftAt)).coerceIn(0.0, 1.0)
        return BusOnItsWay(between(from, next, travelled), stopsAway, listOf(from, next))
    }

    private fun Stop.expectedAt() = ids.firstNotNullOfOrNull { expectedAt[it] }
}

/** In a straight line, stops included: the middle of what TfL's own predictions gave between 206 pairs of stops. */
private const val BUS_METRES_PER_SECOND = 3.0

private fun between(from: Coordinates, to: Coordinates, travelled: Double) = Coordinates(
    from.latitude + (to.latitude - from.latitude) * travelled,
    from.longitude + (to.longitude - from.longitude) * travelled,
)
