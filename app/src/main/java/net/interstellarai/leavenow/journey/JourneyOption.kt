package net.interstellarai.leavenow.journey

import net.interstellarai.leavenow.alarm.AlarmSession
import net.interstellarai.leavenow.settings.Settings
import net.interstellarai.leavenow.stops.SavedStop
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.Journey
import net.interstellarai.leavenow.tfl.JourneyLeg
import net.interstellarai.leavenow.tfl.JourneyLeg.Ride
import net.interstellarai.leavenow.tfl.LineRoute
import net.interstellarai.leavenow.tfl.Stop
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.walk.Pace
import net.interstellarai.leavenow.walk.WalkDistance
import net.interstellarai.leavenow.walk.isCatchable
import net.interstellarai.leavenow.walk.savedStopWalkSeconds
import net.interstellarai.leavenow.walk.walkSeconds
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The stop whose live departures can bring back what TfL left out of a journey. */
data class BoardingStop(val naptanId: String, val mode: TransportMode)

/** What TfL last said about a [BoardingStop]. */
data class LiveDepartures(
    val departures: List<Departure>,
    /** For the trains of the journeys that board there. */
    val routes: Map<JourneyLeg.Service, List<LineRoute>>,
    val at: Instant,
)

/** One of TfL's journeys, judged with the user's own walk time. */
sealed interface JourneyOption {
    /** From TfL's start to its end, without the walks that [walkSeconds] replaces. */
    val legs: List<JourneyLeg>

    /** The first walk, or the way into the station for a journey that starts at one. */
    val walkSeconds: Int
    val leaveAt: Instant
    val arrivesAt: Instant

    data class WalkOnly(
        override val walkSeconds: Int,
        override val leaveAt: Instant,
    ) : JourneyOption {
        override val legs = emptyList<JourneyLeg>()
        override val arrivesAt = leaveAt + walkSeconds.seconds
    }

    data class Transit(
        /** The first that is not a walk, which every time here follows from. */
        val ride: Ride,
        override val legs: List<JourneyLeg>,
        override val arrivesAt: Instant,
        /** False when TfL's first leg was not a walk, so the user is taken to be at the stop already. */
        val startsWithWalk: Boolean,
        override val walkSeconds: Int,
        private val bufferSeconds: Int,
        private val live: LiveDepartures?,
    ) : JourneyOption {
        override val leaveAt get() = ride.departsAt - walkSeconds.seconds - bufferSeconds.seconds

        /** Whether the user can still walk to the departure that TfL chose. */
        fun isTflChoiceCatchable(now: Instant) = isCatchable(ride.departsAt - now)

        /** The departures that the user can catch before the one that TfL chose, soonest first. */
        fun earlier(now: Instant): List<Departure> = live?.departures.orEmpty()
            .filter { it.status == Departure.Status.Expected && it.time < ride.departsAt && !isTflChoice(it) }
            .filter { isCatchable(it.time - now) && ride.isServedBy(it, live?.routes?.get(ride.service).orEmpty()) }
            .sortedBy { it.time }

        /** Null once [departure] is no longer one of the [earlier] ones. */
        fun alarmFor(departure: Departure, now: Instant): AlarmSession? {
            if (departure !in earlier(now)) return null
            val stop = ride.boardingStop ?: return null
            return AlarmSession(
                startedAt = now,
                stop.naptanId,
                stop.mode,
                AlarmSession.Sighting(departure, readAt = live?.at ?: return null),
                walkSeconds,
                bufferSeconds,
            )
        }

        private fun isCatchable(timeLeft: Duration) = isCatchable(timeLeft, walkSeconds, bufferSeconds)

        /** Its live time can be earlier than the one in the journey. Only its timetabled time tells it for sure. */
        private fun isTflChoice(departure: Departure) =
            departure.scheduledTime != null && departure.scheduledTime == ride.scheduledDeparture
    }
}

internal val Ride.boardingStop get() = service?.let { BoardingStop(from.ids.first(), it.mode) }

internal val Journey.firstRide get() = legs.firstNotNullOfOrNull { it as? Ride }

internal fun Journey.judgedWith(settings: Settings, savedStops: List<SavedStop>, live: LiveDepartures?): JourneyOption {
    val pace = Pace(settings.activeMetresPerSecond)
    val walks = legs.takeWhile { it is JourneyLeg.Walk }.filterIsInstance<JourneyLeg.Walk>()
    val distance = WalkDistance.Street(walks.sumOf { it.metres })
    val ride = firstRide
        ?: return JourneyOption.WalkOnly(walkSeconds(distance, pace, entryOverheadSeconds = 0), startsAt)
    val saved = savedStops.find { it.naptanId in ride.from.ids && it.mode == ride.service?.mode }
    val overhead = saved?.entryOverheadSeconds ?: ride.service?.mode?.defaultEntryOverheadSeconds ?: 0
    return JourneyOption.Transit(
        ride,
        legs.drop(walks.size),
        arrivesAt,
        startsWithWalk = walks.isNotEmpty(),
        saved?.exactWalkSeconds ?: walkSeconds(distance, pace, overhead),
        settings.bufferSeconds,
        live,
    )
}

/** Whether [departure] takes the user where this leg does. [routes] are its line's, and unused for a bus. */
internal fun Ride.isServedBy(departure: Departure, routes: List<LineRoute>): Boolean = when {
    service == null || service.lineName !in departure.lines -> false
    // A bus stop serves one direction, so an unknown one is no reason to doubt it.
    service.mode == TransportMode.BUS ->
        departure.direction == null || service.direction == null ||
            departure.direction.equals(service.direction, ignoreCase = true)
    else -> departure.callsAt(to, after = from, routes)
}

/**
 * Direction does not tell: at Canary Wharf, DLR trains to Bank and to Stratford are both `inbound`. A train whose
 * destination or branch leaves any doubt does not count, because a wrong branch costs more than a missed train.
 */
private fun Departure.callsAt(stop: Stop, after: Stop, routes: List<LineRoute>): Boolean {
    val end = Stop(listOfNotNull(destinationNaptanId), destination?.substringBefore(VIA) ?: return false)
    val branch = destination.substringAfter(VIA, "").ifEmpty { null }?.let { branchNames[it] ?: it }
    val taken = routes.mapNotNull { route -> route.callsBetween(after, end)?.let { route to it } }
    val onBranch = taken.filter { (route, _) -> branch != null && route.name.endsWith(VIA + branch) }
    return taken.isNotEmpty() && onBranch.ifEmpty { taken }.all { (_, calls) -> calls.any(stop::isSamePlaceAs) }
}

private const val VIA = " via "

/** How the Northern line's departures shorten what its routes spell out. */
private val branchNames = mapOf("CX" to "Charing Cross")

/** The stops after [start] up to and including [end], or null when the route does not go from one to the other. */
private fun LineRoute.callsBetween(start: Stop, end: Stop): List<Stop>? {
    val from = stops.indexOfFirst(start::isSamePlaceAs)
    val to = stops.indexOfLast(end::isSamePlaceAs)
    return if (from in 0..<to) stops.subList(from + 1, to + 1) else null
}
