package net.interstellarai.leavenow.journey

import net.interstellarai.leavenow.alarm.AlarmSession
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.settings.Settings
import net.interstellarai.leavenow.stops.SavedStop
import net.interstellarai.leavenow.tfl.ChosenTime
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.Journey
import net.interstellarai.leavenow.tfl.JourneyLeg
import net.interstellarai.leavenow.tfl.JourneyLeg.Ride
import net.interstellarai.leavenow.tfl.Line
import net.interstellarai.leavenow.tfl.LineRoute
import net.interstellarai.leavenow.tfl.Stop
import net.interstellarai.leavenow.tfl.Timetable
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.linesOf
import net.interstellarai.leavenow.walk.Pace
import net.interstellarai.leavenow.walk.WalkDistance
import net.interstellarai.leavenow.walk.isCatchable
import net.interstellarai.leavenow.walk.walkSeconds
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The stop whose live departures can bring back what TfL left out of a journey. */
data class BoardingStop(val naptanId: String, val mode: TransportMode)

/** What TfL last said about a [BoardingStop]. */
data class LiveDepartures(
    val departures: List<Departure>,
    /** By line ID. A line that is missing has not been looked up. */
    val routes: Map<String, List<LineRoute>>,
    val at: Instant,
    /** The Piccadilly line's towards Turnham Green, by the station they start from. */
    val timetables: Map<String, Timetable> = emptyMap(),
)

/** One of TfL's journeys, judged with the user's own walk time. */
sealed interface JourneyOption {
    /** TfL's walks before the first ride, which [walkSeconds] replaces. */
    val walks: List<JourneyLeg.Walk>

    /** What follows the [walks], to TfL's end. */
    val legs: List<JourneyLeg>

    /** The first walk, or the way into the station for a journey that starts at one. */
    val walkSeconds: Int
    val leaveAt: Instant
    val arrivesAt: Instant

    /** As TfL plans it, at its own pace. */
    val startsAt: Instant

    data class WalkOnly(
        override val walks: List<JourneyLeg.Walk>,
        override val walkSeconds: Int,
        override val leaveAt: Instant,
        override val startsAt: Instant,
    ) : JourneyOption {
        override val legs = emptyList<JourneyLeg>()
        override val arrivesAt = leaveAt + walkSeconds.seconds
    }

    data class Transit(
        /** The first that is not a walk, which every time here follows from. */
        val ride: Ride,
        override val walks: List<JourneyLeg.Walk>,
        override val legs: List<JourneyLeg>,
        override val arrivesAt: Instant,
        override val startsAt: Instant,
        override val walkSeconds: Int,
        private val bufferSeconds: Int,
        private val live: LiveDepartures?,
    ) : JourneyOption {
        /** The departure that TfL chose, as last seen live. Null when it is not known which one that is. */
        val tflChoice: Departure? = live?.departures.orEmpty().find(::isTflChoice)

        /** When the departure that TfL chose leaves, by its live time when there is one. */
        val tflDepartsAt: Instant =
            tflChoice?.takeIf { it.status == Departure.Status.Expected }?.time ?: ride.departsAt

        /** False once live data says that TfL's plan no longer holds for the first ride. */
        val isAsPlanned: Boolean
            get() = tflChoice == null || tflChoice.status == Departure.Status.Expected &&
                (tflDepartsAt - ride.departsAt).absoluteValue < 1.minutes

        /** For the departure that TfL chose. */
        override val leaveAt: Instant get() = tflDepartsAt - walkSeconds.seconds - bufferSeconds.seconds

        /** False when TfL's first leg was not a walk, so the user is taken to be at the stop already. */
        val startsWithWalk get() = walks.isNotEmpty()

        /** Whether the user can still walk to the departure that TfL chose. */
        fun isTflChoiceCatchable(now: Instant) = leaveAt >= now

        /** The departures that the user can catch before the one that TfL chose, soonest first. */
        fun earlier(now: Instant): List<Departure> = catchableBeforeRide(now)
            .filter { isServed(it) && !isTflChoice(it) }
            .sortedBy { it.time }

        /**
         * Every departure that the user can catch, soonest first: the [earlier] ones, TfL's own, and those of the same
         * line after it.
         */
        fun departures(now: Instant): List<Departure> = candidates(now)
            .filter { isCatchable(it.time - now) && isServed(it) }
            .sortedBy { it.time }

        /** How often the line comes, on average. Null when too few are listed to tell. */
        fun everyMinutes(now: Instant): Int? {
            val times = candidates(now).filter { isOfOwnLine(it) && isServed(it) }.map { it.time }.sorted()
            if (times.size < 3) return null
            val average = (times.last() - times.first()) / (times.size - 1)
            return (average + 30.seconds).inWholeMinutes.toInt().coerceAtLeast(1)
        }

        /**
         * The same way with [departure] as its first, and every time later by as much. That is an estimate, because
         * other connections can come at other intervals. One that comes sooner leaves the rest as TfL plans it.
         */
        fun startingWith(departure: Departure): Transit {
            val delay = departure.time - ride.departsAt
            if (delay <= Duration.ZERO) return this
            fun Ride.later() = copy(
                departsAt = departsAt + delay,
                scheduledDeparture = scheduledDeparture?.plus(delay),
                arrivesAt = arrivesAt + delay,
            )
            val first = ride.later().copy(scheduledDeparture = departure.scheduledTime)
            return copy(
                ride = first,
                legs = listOf(first) + legs.drop(1).map { if (it is Ride) it.later() else it },
                arrivesAt = arrivesAt + delay,
                startsAt = startsAt + (delay - ASKED_BEFORE).coerceAtLeast(Duration.ZERO),
            )
        }

        /** The lines whose routes tell which of the [departures] go the user's way, the leg's own first. */
        fun linesToLookUp(now: Instant): Set<String> {
            val service = ride.service ?: return emptySet()
            val lines = setOf(service.lineId) + candidates(now).flatMap { it.lineIds }
            // The direction is enough for the leg's own bus route.
            return if (service.mode == TransportMode.BUS) lines - service.lineId else lines
        }

        /** The station whose timetable tells which of the [departures] go the user's way, if one is needed. */
        fun timetableToLookUp(now: Instant): String? {
            if (candidates(now).none { PICCADILLY in it.lineIds }) return null
            return ride.timetableStart(live?.routes?.get(PICCADILLY).orEmpty())
        }

        /** Null once [departure] is no longer one of the [departures]. */
        fun alarmFor(departure: Departure, now: Instant): AlarmSession? {
            if (departure !in departures(now)) return null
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

        /** Those that [departures] and [everyMinutes] judge, whose routes must be looked up for that. */
        private fun candidates(now: Instant) = live?.departures.orEmpty()
            .filter { it.status == Departure.Status.Expected && isOfOwnLine(it) } + catchableBeforeRide(now).filterNot(::isOfOwnLine)

        private fun isOfOwnLine(departure: Departure) = ride.service?.lineId in departure.lineIds

        private fun catchableBeforeRide(now: Instant) = live?.departures.orEmpty().filter {
            it.status == Departure.Status.Expected && it.time < tflDepartsAt && isCatchable(it.time - now)
        }

        private fun isServed(departure: Departure) =
            ride.isServedBy(departure, live?.routes.orEmpty(), live?.timetables.orEmpty())

        private fun isCatchable(timeLeft: Duration) = isCatchable(timeLeft, walkSeconds, bufferSeconds)

        /**
         * Its live time can differ from the one in the journey, so its timetabled time tells it. Tube, bus and DLR
         * departures have none, so there TfL's choice can pass for an earlier departure once it runs early.
         */
        private fun isTflChoice(departure: Departure) =
            departure.scheduledTime != null && departure.scheduledTime == ride.scheduledDeparture &&
                ride.service?.lineId in departure.lineIds && isServed(departure)
    }
}

/** Those of every ride, then those of the earlier departures. */
internal fun JourneyOption.lines(now: Instant): List<Line> {
    val ofRides = legs.filterIsInstance<Ride>().mapNotNull { it.line }
    val mode = (this as? JourneyOption.Transit)?.ride?.service?.mode ?: return ofRides.withoutRepeats()
    return (ofRides + earlier(now).flatMap { it.linesOf(mode) }).withoutRepeats()
}

private fun List<Line>.withoutRepeats() = distinctBy { it.id ?: it.name }

internal val Ride.boardingStop get() = service?.let { BoardingStop(from.ids.first(), it.mode) }

internal val Journey.firstRide get() = legs.firstNotNullOfOrNull { it as? Ride }

/** [chosen] is the time that it was planned for. Null means now. */
internal fun Journey.judgedWith(
    settings: Settings,
    savedStops: List<SavedStop>,
    live: LiveDepartures?,
    chosen: ChosenTime? = null,
): JourneyOption {
    val pace = Pace(settings.activeMetresPerSecond)
    val walks = legs.takeWhile { it is JourneyLeg.Walk }.filterIsInstance<JourneyLeg.Walk>()
    val distance = WalkDistance.Street(walks.sumOf { it.metres })
    val ride = firstRide
    if (ride == null) {
        val seconds = walkSeconds(distance, pace, entryOverheadSeconds = 0)
        val leaveAt = if (chosen?.kind == ChosenTime.Kind.ArriveBy) chosen.instant - seconds.seconds else startsAt
        return JourneyOption.WalkOnly(walks, seconds, leaveAt, startsAt)
    }
    val saved = savedStops.boardedBy(ride)
    // An exact time is from the user's usual door, so it stands only when TfL does not say how far the walk is.
    val exactWalkSeconds = saved?.exactWalkSeconds.takeIf { walks.isEmpty() }
    val overhead = saved?.entryOverheadSeconds ?: ride.service?.mode?.defaultEntryOverheadSeconds ?: 0
    return JourneyOption.Transit(
        ride,
        walks,
        legs.drop(walks.size),
        arrivesAt,
        startsAt,
        exactWalkSeconds ?: walkSeconds(distance, pace, overhead),
        settings.bufferSeconds,
        live,
    )
}

/** What is wrong with an option for a chosen time. */
enum class Mark {
    /** The time to leave has passed. */
    CannotMake,

    /** The user would have to leave before the time they chose. */
    CannotCatch,
    Late,
}

internal fun JourneyOption.marks(chosen: ChosenTime, now: Instant): List<Mark> = listOfNotNull(
    Mark.CannotMake.takeIf { leaveAt < now },
    when (chosen.kind) {
        ChosenTime.Kind.LeaveAt -> Mark.CannotCatch.takeIf { leaveAt < chosen.instant }
        ChosenTime.Kind.ArriveBy -> Mark.Late.takeIf { arrivesAt > chosen.instant }
    },
)

/** What makes two journeys the same way: the lines of every ride, in order. Empty for a walk. */
internal val JourneyOption.takenLines: List<String>
    get() = legs.takenLines

internal val Journey.takenLines: List<String>
    get() = legs.takenLines

private val List<JourneyLeg>.takenLines get() = filterIsInstance<Ride>().map { it.followed().taken }

/** Whether it can also be left for later than its [JourneyOption.leaveAt], and then arrives as much later. */
internal fun JourneyOption.leavesAnyTime(chosen: ChosenTime?) = this is JourneyOption.WalkOnly && chosen == null

/** Whether the user can still leave for it. [chosen] is the time that it was planned for, and null for now. */
internal fun JourneyOption.canLeave(chosen: ChosenTime?, now: Instant): Boolean {
    if (leavesAnyTime(chosen)) return true
    val firstDeparture = (this as? JourneyOption.Transit)?.tflChoice
    return leaveAt >= now && (firstDeparture == null || firstDeparture.status == Departure.Status.Expected)
}

/** Whether the user can leave for it, and need not do so before the time they chose. [chosen] is as in [canLeave]. */
internal fun JourneyOption.canBeMade(chosen: ChosenTime?, now: Instant): Boolean =
    canLeave(chosen, now) && (chosen == null || Mark.CannotCatch !in marks(chosen, now))

/** False without a chosen arrival. */
internal fun JourneyOption.isInTime(chosen: ChosenTime?): Boolean =
    chosen?.kind == ChosenTime.Kind.ArriveBy && arrivesAt <= chosen.instant

/**
 * Those that the user can still make, then those in time for a chosen arrival, the last to leave first, then the first
 * to arrive. [chosen] is as in [canLeave].
 */
internal fun bestFirst(chosen: ChosenTime?, now: Instant): Comparator<JourneyOption> =
    compareByDescending<JourneyOption> { it.canBeMade(chosen, now) }
        .thenByDescending { it.isInTime(chosen) }
        // Among those in time, how early they arrive does not count.
        .thenBy { if (it.isInTime(chosen)) null else it.arrivesAt }
        .thenByDescending { it.leaveAt }

/** TfL gives few journeys at a time, from the time asked for, so that is a little before the departure's own. */
private val ASKED_BEFORE = 5.minutes

/** Which ways the user wants to see. */
enum class WayFilter { All, Walk, Bus, Train }

/** Whether it is a way of this kind. One with both buses and trains is only among all of them. */
internal fun WayFilter.shows(option: JourneyOption): Boolean {
    val isBus = option.legs.filterIsInstance<Ride>().map { it.line?.mode == TransportMode.BUS }
    return when (this) {
        WayFilter.All -> true
        WayFilter.Walk -> isBus.isEmpty()
        WayFilter.Bus -> isBus.isNotEmpty() && isBus.all { it }
        WayFilter.Train -> isBus.isNotEmpty() && isBus.none { it }
    }
}

/** The way with the next departure in place of TfL's, which can no longer be caught. Null when there is none. */
private fun JourneyOption.withNextDeparture(now: Instant): JourneyOption? {
    if (this !is JourneyOption.Transit) return null
    val departures = departures(now)
    val next = departures.find { it.time > ride.departsAt } ?: return takeIf { departures.isNotEmpty() }
    return startingWith(next)
}

/**
 * The best journey of each way that the user can still leave for, best way first, as [bestFirst] says. A walk that can
 * be left for at any time leaves no earlier than [now], so that its arrival is compared with those of the others as it
 * is. A way that TfL gives no journey for any more goes on with its next live departure.
 */
internal fun List<JourneyOption>.waysAt(chosen: ChosenTime?, now: Instant): List<JourneyOption> {
    val (open, gone) = map { it.asOfNow(chosen, now) }.partition { it.canLeave(chosen, now) }
    val lines = open.map { it.takenLines }.toSet()
    val goingOn = gone.filter { it.takenLines !in lines }.mapNotNull { it.withNextDeparture(now) }
    return (open + goingOn).sortedWith(bestFirst(chosen, now)).distinctBy { it.takenLines }
}

internal fun JourneyOption.asOfNow(chosen: ChosenTime?, now: Instant): JourneyOption =
    if (this is JourneyOption.WalkOnly && leavesAnyTime(chosen)) copy(leaveAt = maxOf(leaveAt, now)) else this

private fun List<SavedStop>.boardedBy(ride: Ride): SavedStop? {
    val sameMode = filter { it.mode == ride.service?.mode }
    return sameMode.find { it.naptanId in ride.from.ids } ?: sameMode.sameStationAs(ride.from)
}

/** TfL lists some stations twice under different IDs, but only for these modes. */
private val modesWithRepeatedStations = setOf(TransportMode.OVERGROUND, TransportMode.ELIZABETH_LINE)

/**
 * From a leg's platform to its station under another ID was up to about 140 m. Different stations of these modes are
 * at least 229 m apart.
 */
private const val SAME_STATION_WITHIN_METRES = 150.0

private fun List<SavedStop>.sameStationAs(stop: Stop): SavedStop? {
    val platform = stop.coordinates ?: return null
    return filter { it.mode in modesWithRepeatedStations }
        .map { it to platform.straightLineMetresTo(Coordinates(it.latitude, it.longitude)) }
        .filter { (_, metres) -> metres <= SAME_STATION_WITHIN_METRES }
        .minByOrNull { (_, metres) -> metres }?.first
}

/** Whether [departure] takes the user where this leg does. [routes] and [timetables] are as in [LiveDepartures]. */
internal fun Ride.isServedBy(
    departure: Departure,
    routes: Map<String, List<LineRoute>>,
    timetables: Map<String, Timetable> = emptyMap(),
): Boolean {
    val service = service ?: return false
    if (service.mode == TransportMode.BUS && service.lineId in departure.lineIds) {
        // A bus stop serves one direction, so an unknown one is no reason to doubt it.
        return departure.direction == null || service.direction == null ||
            departure.direction.equals(service.direction, ignoreCase = true)
    }
    val linesRoutes = departure.lineIds.flatMap { routes[it] ?: return false }
    return if (service.mode == TransportMode.BUS) {
        linesRoutes.allGoOn(from, to)
    } else {
        departure.callsAt(to, after = from, linesRoutes) && callsAtTurnhamGreen(departure, routes, timetables)
    }
}

/**
 * True for a leg or a train that this does not concern. The Piccadilly line's routes and live departures list Turnham
 * Green all day, but most of its trains run past, and only the timetable tells which.
 */
private fun Ride.callsAtTurnhamGreen(
    departure: Departure,
    routes: Map<String, List<LineRoute>>,
    timetables: Map<String, Timetable>,
): Boolean {
    if (PICCADILLY !in departure.lineIds || TURNHAM_GREEN !in from.ids + to.ids) return true
    val timetable = timetables[timetableStart(routes[PICCADILLY].orEmpty())] ?: return false
    val minutesThere = timetable.trains.mapNotNull { it.calls[TURNHAM_GREEN] }.minOrNull() ?: return false
    val leaves = if (TURNHAM_GREEN in from.ids) departure.time - minutesThere.minutes else departure.time
    // Without the trains that end before it.
    val candidates = timetable.leavingBetween(leaves - LATE_BY_UP_TO, leaves + EARLY_BY_UP_TO)
        .filter { train -> train.calls.values.any { it >= minutesThere } }
    return candidates.isNotEmpty() && candidates.all { TURNHAM_GREEN in it.calls }
}

/** Where the user boards, or the stop before when that is Turnham Green. Null for a leg to and from elsewhere. */
internal fun Ride.timetableStart(piccadilly: List<LineRoute>): String? = piccadilly.firstNotNullOfOrNull { route ->
    val there = route.stops.indexOfFirst { TURNHAM_GREEN in it.ids }
    val board = route.stops.indexOfFirst(from::isSamePlaceAs)
    val alight = route.stops.indexOfLast(to::isSamePlaceAs)
    val start = if (board == there) there - 1 else board
    route.stops.getOrNull(start)?.ids?.first().takeIf { board in 0..<alight && (board == there || alight == there) }
}

/**
 * By ID, because a stop of the same name can be across the road, where TfL's next leg may not start. All of the
 * routes, because a bus does not say which one it is on.
 */
private fun List<LineRoute>.allGoOn(from: Stop, to: Stop): Boolean {
    fun Stop.isExactly(other: Stop) = ids.any { it in other.ids }
    val onwards = map { route -> route.stops.dropWhile { !it.isExactly(from) } }.filter { it.isNotEmpty() }
    return onwards.isNotEmpty() && onwards.all { stops -> stops.any(to::isExactly) }
}

/**
 * Direction does not tell: at Canary Wharf, DLR trains to Bank and to Stratford are both `inbound`, and TfL gives
 * some Circle line trains the wrong one. A train whose destination or branch leaves any doubt does not count,
 * because a wrong branch costs more than a missed train.
 */
private fun Departure.callsAt(stop: Stop, after: Stop, routes: List<LineRoute>): Boolean {
    val destination = destination ?: return false
    val end = Stop(listOfNotNull(destinationNaptanId), destination.substringBefore(VIA))
    val branch = destination.substringAfter(VIA, "").ifEmpty { null }?.let { branchNames[it] ?: it }
    val taken = routes.flatMap { route -> route.callsBetween(after, end).map { route to it } }
    val onBranch = taken.filter { (route, _) -> branch != null && route.name.endsWith(VIA + branch) }
    val possible = onBranch.ifEmpty { taken }
    // The Circle line passes Edgware Road one way round and ends there the other way.
    val endingThere = possible.filter { (route, _) -> route.stops.last().isSamePlaceAs(end) }
    return taken.isNotEmpty() && endingThere.ifEmpty { possible }.all { (_, calls) -> calls.any(stop::isSamePlaceAs) }
}

internal const val PICCADILLY = "piccadilly"
internal const val TURNHAM_GREEN = "940GZZLUTNG"

/**
 * Nothing links a live train to its timetabled one, so every one that it could be has to call. A wide window
 * misses real ones around 06:55 and 22:25, when trains stop and start calling; a narrow one lets through a train that
 * runs past. `docs/tfl-api.md` has what these cost.
 */
private val LATE_BY_UP_TO = 10.minutes
private val EARLY_BY_UP_TO = 2.minutes

private const val VIA = " via "

/** How the Northern line's departures shorten what its routes spell out. */
private val branchNames = mapOf("CX" to "Charing Cross")

/**
 * What a train to [end] calls at after each visit to [start], up to the next one, because nothing tells which visit
 * it is on. Empty when the route does not go from one to the other.
 */
private fun LineRoute.callsBetween(start: Stop, end: Stop): List<List<Stop>> {
    val to = stops.indexOfLast(end::isSamePlaceAs)
    return stops.indices.filter { it < to && stops[it].isSamePlaceAs(start) }
        .map { from -> stops.subList(from + 1, to + 1).takeWhile { !it.isSamePlaceAs(start) } }
}
