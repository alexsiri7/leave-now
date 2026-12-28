package net.interstellarai.leavenow.alarm

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import net.interstellarai.leavenow.journey.isServedBy
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.Fix
import net.interstellarai.leavenow.location.PlaceOnPath
import net.interstellarai.leavenow.location.placeOf
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.JourneyLeg
import net.interstellarai.leavenow.tfl.Line
import net.interstellarai.leavenow.tfl.LineRoute
import net.interstellarai.leavenow.tfl.Stop
import net.interstellarai.leavenow.tfl.TransportMode
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * A way that the user is on, and the step that they are at. Do not log it: the start and the destination may be where
 * the user lives. It never holds the user's position when stored.
 */
@Serializable
data class ActiveTrip(
    override val startedAt: Instant,
    val destination: String,
    /** Where that is. */
    val end: Coordinates,
    /** As planned, and never empty. See [stepsNow]. */
    val steps: List<FollowedJourney.Step>,
    /** Whether the first step begins at the user's position rather than at a place they named. */
    val startsAtUser: Boolean,
    /** The place in [steps] of the one that the user is at. */
    val current: Int = 0,
    val movedBy: Mover = Mover.Position,
    /** For a ride: whether the user is on it, rather than waiting for it. */
    val isRiding: Boolean = false,
    /** False from when the user chose the [current] step until they are seen away from its end. */
    val hasLeftEnd: Boolean = true,
    /** Of the [current] step, while no [live] departure tells better. Below zero when it is early. */
    val delayMinutes: Long = 0,
    val live: Live? = null,
    /** That the user rides. Null when it is not known. */
    val vehicleId: String? = null,
    val hasEnded: Boolean = false,
    @Transient
    val elsewhere: Elsewhere? = null,
    /** By line ID, of those that have been looked up. */
    @Transient
    val routes: Map<String, List<LineRoute>> = emptyMap(),
) : Alarm {
    /** What made a step the current one. */
    @Serializable
    enum class Mover { Position, Times, Hand }

    /** The departure to take for the ride at [step] of [steps]. */
    @Serializable
    data class Live(val step: Int, val departsAt: Instant, val vehicleId: String?)

    /** The user seems to be at another [step] since that fix. */
    data class Elsewhere(val step: Int, val since: Fix)

    /** The ride at [step] of [steps], to look up at [stopId]. */
    data class NextRide(val step: Int, val stopId: String, val mode: TransportMode, val leg: JourneyLeg.Ride)

    override val soundsAt: Instant? get() = null
    override val isSounding get() = false
    override val tracked: AlarmSession? get() = null

    override fun start(now: Instant) =
        copy(startedAt = now).let { it.copy(delayMinutes = it.lateness(0, steps.first().startsAt, now).inWholeMinutes) }

    override fun tick(now: Instant) = this
    override fun refreshed(departures: List<Departure>, now: Instant) = this
    override fun refreshFailed(now: Instant) = this

    /** Also long after the planned arrival, so that a forgotten trip does not go on reading the location. */
    override fun isOver(now: Instant) = hasEnded || now >= steps.last().endsAt + ENDS_AFTER_PLANNED_ARRIVAL

    /** Whether a stored copy of either is the same. */
    fun isStoredAs(other: ActiveTrip) = withoutUnstored() == other.withoutUnstored()

    private fun withoutUnstored() = copy(elsewhere = null, routes = emptyMap())

    val step get() = steps[current]
    val isWaiting get() = step.ride != null && !isRiding
    val isAtLast get() = current == steps.lastIndex
    val lineIds get() = steps.mapNotNull { it.ride?.lineId }.distinct()

    /** The [steps] at the latest known times, from the [current] one on. */
    fun stepsNow(): List<FollowedJourney.Step> {
        val late = lateness()
        return steps.mapIndexed { index, step ->
            when {
                index < current -> step
                index == live?.step -> step.copy(startsAt = live.departsAt, endsAt = step.endsAt + late[index])
                else -> step.copy(startsAt = step.startsAt + late[index], endsAt = step.endsAt + late[index])
            }
        }
    }

    val expectedArrival get() = stepsNow().last().endsAt

    /** Of each step. A walk follows on the step before it, and a ride waits for its time. */
    private fun lateness(): List<Duration> {
        var late = delayMinutes.minutes
        return steps.mapIndexed { index, step ->
            when {
                index == live?.step -> late = live.departsAt - step.startsAt
                index > current -> late = step.notEarlyForRide(late - (step.startsAt - steps[index - 1].endsAt))
            }
            late
        }
    }

    /** Of the step at [index], which is [now] where the plan [expected] it at that time. */
    private fun lateness(index: Int, expected: Instant, now: Instant) = steps[index].notEarlyForRide(now - expected)

    private fun FollowedJourney.Step.notEarlyForRide(late: Duration) =
        if (ride == null) late else late.coerceAtLeast(Duration.ZERO)

    private fun movedTo(index: Int, by: Mover, late: Duration) = copy(
        current = index,
        movedBy = by,
        isRiding = false,
        hasLeftEnd = by != Mover.Hand,
        delayMinutes = late.inWholeMinutes,
        live = live?.takeIf { it.step >= index },
        vehicleId = null,
        elsewhere = null,
    )

    private fun boarded(): ActiveTrip {
        val taken = live?.takeIf { it.step == current }
        return copy(
            isRiding = true,
            vehicleId = taken?.vehicleId,
            delayMinutes = lateness()[current].inWholeMinutes,
            live = live.takeIf { taken == null },
        )
    }

    /** As the user moves to the next step by hand. */
    fun next(now: Instant): ActiveTrip =
        if (isAtLast) this else (current + 1).let { movedTo(it, Mover.Hand, lateness(it, steps[it].startsAt, now)) }

    /** As the user moves to the step before by hand. They are then on that one still. */
    fun back(now: Instant): ActiveTrip {
        if (current == 0) return this
        val before = steps[current - 1]
        val late = (now - before.endsAt).coerceAtLeast(Duration.ZERO)
        return movedTo(current - 1, Mover.Hand, late).copy(isRiding = before.ride != null)
    }

    /** Where the trip is at [now]. The last known [fix] decides while it is recent, and the expected times when it is not. */
    fun at(fix: Fix?, now: Instant): ActiveTrip {
        if (hasEnded) return this
        val recent = fix?.takeIf { it.isRecent(now) }
        val moved = if (recent != null) byPosition(recent, now) else byTimes(now)
        // By the times alone, the last step has to end some time.
        val isKnownToBeThere = recent != null || moved.movedBy == Mover.Hand && !moved.isAtLast
        return if (isKnownToBeThere && !moved.hasEnded) moved.stillOnStep(now) else moved
    }

    private fun byPosition(fix: Fix, now: Instant): ActiveTrip {
        var trip = if (hasLeftEnd || isAtEnd(fix)) this else copy(hasLeftEnd = true)
        while (trip.hasLeftEnd && trip.isAtEnd(fix)) {
            if (trip.isAtLast) return trip.copy(hasEnded = true)
            val next = trip.current + 1
            trip = trip.movedTo(next, Mover.Position, lateness(next, steps[next].startsAt, now))
        }
        return if (trip.current != current) trip else trip.lookingElsewhere(fix, now).boardedAt(fix)
    }

    private fun isAtEnd(fix: Fix): Boolean {
        val isTrain = step.ride != null && step.ride?.mode != TransportMode.BUS
        val ends = listOfNotNull(step.paths.lastOrNull()?.points?.last(), end.takeIf { isAtLast })
        return ends.any { it.straightLineMetresTo(fix.position) <= if (isTrain) AT_STATION_METRES else AT_PLACE_METRES }
    }

    /**
     * Moves to another step once the user has clearly been there for a while. That is an earlier one only if they were not
     * seen to leave it.
     */
    private fun lookingElsewhere(fix: Fix, now: Instant): ActiveTrip {
        val metresOff = step.placeOf(fix)?.metresOff
        val (index, place) = steps.indices
            .filter { it > current || it < current && movedBy != Mover.Position }
            .mapNotNull { index -> steps[index].placeOf(fix)?.let { index to it } }
            .filter { (_, place) -> place.metresOff <= ON_PATH_METRES }
            .minByOrNull { (_, place) -> place.metresOff }
            ?.takeIf { metresOff == null || metresOff >= CLEARLY_OFF_METRES }
            ?: return if (elsewhere == null) this else copy(elsewhere = null)
        val since = elsewhere?.takeIf { it.step == index }?.since ?: return copy(elsewhere = Elsewhere(index, fix))
        val time = fix.at - since.at
        if (time < SEEN_ELSEWHERE_FOR) return this
        val isRide = steps[index].ride != null
        val metresPerSecond = since.position.straightLineMetresTo(fix.position) / time.inWholeSeconds
        if (isRide && metresPerSecond < RIDES_AT_METRES_PER_SECOND) return copy(elsewhere = Elsewhere(index, fix))
        val late = lateness(index, steps[index].expectedAt(place), now)
        val moved = movedTo(index, Mover.Position, late)
        return if (isRide) moved.boarded().copy(delayMinutes = late.inWholeMinutes) else moved
    }

    private fun boardedAt(fix: Fix): ActiveTrip {
        val place = step.takeIf { isWaiting }?.placeOf(fix) ?: return this
        return if (place.metresOff <= RIDING_METRES_OFF && place.metresAlong >= RIDING_METRES_ALONG) boarded() else this
    }

    private fun byTimes(now: Instant): ActiveTrip {
        var trip = if (elsewhere == null) this else copy(elsewhere = null)
        if (movedBy != Mover.Hand) {
            val times = stepsNow()
            // Waiting for a ride is part of it.
            (steps.lastIndex downTo current + 1)
                .firstOrNull { now >= if (steps[it].ride != null) times[it - 1].endsAt else times[it].startsAt }
                ?.let { trip = trip.movedTo(it, Mover.Times, lateness()[it]) }
        }
        if (trip.isWaiting && now >= trip.stepsNow()[trip.current].startsAt) trip = trip.boarded()
        val isLongDone = trip.isAtLast && now >= trip.expectedArrival + ENDS_AFTER_EXPECTED_ARRIVAL
        return if (isLongDone) trip.copy(hasEnded = true) else trip
    }

    /** What is still to come cannot have been expected in the past. */
    private fun stillOnStep(now: Instant): ActiveTrip {
        val due = when {
            !isWaiting -> step.endsAt
            live?.step == current -> return this
            else -> step.startsAt
        }
        return copy(delayMinutes = maxOf(delayMinutes, (now - due).inWholeMinutes))
    }

    /** The ride that the user is on or takes next. Null after the last one. */
    val rideAhead: Int? get() = (current..steps.lastIndex).firstOrNull { steps[it].ride != null }

    /** The next ride to look up live. Null while it is far off, or its stop is not known. */
    fun nextRide(now: Instant): NextRide? {
        val index = (current..steps.lastIndex).firstOrNull { steps[it].ride != null && !(it == current && isRiding) }
        val step = stepsNow()[index ?: return null]
        val ride = step.ride ?: return null
        val mode = ride.mode ?: return null
        val lineId = ride.lineId ?: return null
        if (step.startsAt - now > LOOKED_UP_AHEAD) return null
        val (from, to) = stopsOf(index) ?: return null
        val leg = JourneyLeg.Ride(
            summary = ride.name,
            step.startsAt,
            scheduledDeparture = null,
            step.endsAt,
            from,
            to,
            Line(mode, ride.name, lineId),
            JourneyLeg.Service(mode, lineId, direction = null),
        )
        return NextRide(index, from.ids.first(), mode, leg)
    }

    /** [departures] is TfL's whole answer for the stop of [asked]. */
    fun withDepartures(asked: NextRide, departures: List<Departure>, now: Instant): ActiveTrip {
        // The user can have boarded it since.
        if (nextRide(now)?.step != asked.step) return this
        val fitting = departures.filter {
            it.status == Departure.Status.Expected && asked.leg.service?.lineId in it.lineIds && asked.leg.isServedBy(it, routes)
        }
        val isAtStop = asked.step == current
        val reachesStopAt = if (isAtStop) now else maxOf(now, stepsNow()[asked.step - 1].endsAt)
        val next = fitting.filter { it.time >= reachesStopAt }.minByOrNull { it.time }
            ?.let { Live(asked.step, it.time, it.vehicleId) }
        return copy(live = live?.takeIf { isAtStop && it.step == asked.step }?.stillComing(fitting, now) ?: next)
    }

    /** So that an answer as the vehicle leaves does not take the one after it. */
    private fun Live.stillComing(departures: List<Departure>, now: Instant): Live? {
        if (vehicleId == null) return null
        // The same bus can be listed again for its way back.
        val listed = departures.find { it.vehicleId == vehicleId && it.time - departsAt < SAME_CALL_WITHIN }
        return listed?.let { copy(departsAt = it.time) } ?: takeIf { now < departsAt + LEAVES_WITHIN }
    }

    /** That the user rides or is to take, and where it matters next. Null when TfL lists none, and for a train. */
    val bus: AwaitedBus?
        get() {
            val index = rideAhead?.takeIf { steps[it].ride?.mode == TransportMode.BUS } ?: return null
            val vehicleId = if (isRiding) vehicleId else live?.takeIf { it.step == index }?.vehicleId
            val (from, to) = stopsOf(index) ?: return null
            return vehicleId?.let { AwaitedBus(it, (if (isRiding) to else from).ids.first()) }
        }

    /** Where the ride at [index] is boarded and left, as the routes of its line have them. */
    private fun stopsOf(index: Int): Pair<Stop, Stop>? {
        val step = steps[index]
        val points = step.paths.flatMap { it.points }
        return routes[step.ride?.lineId].orEmpty().flatMap { route ->
            val boarded = route.stops.withIndex().mapNotNull { (at, stop) -> stop.metresFrom(step.from, points.firstOrNull())?.let { at to it } }
            val left = route.stops.withIndex().mapNotNull { (at, stop) -> stop.metresFrom(step.to, points.lastOrNull())?.let { at to it } }
            boarded.flatMap { (from, metresFrom) ->
                // The other side of the road has the same names, in the other order.
                left.filter { (to) -> to > from }.map { (to, metresTo) ->
                    (route.stops[from] to route.stops[to]) to metresFrom + metresTo
                }
            }
        }.minByOrNull { (_, metres) -> metres }?.first
    }
}

/** Whether it still tells where the user is. */
internal fun Fix.isRecent(now: Instant) = now - at <= RECENT

/** Null when it is another place than the one of this [name] at this [point]. */
private fun Stop.metresFrom(name: String?, point: Coordinates?): Double? {
    val metres = coordinates?.let { point?.straightLineMetresTo(it) }
    return if (this.name == name) metres ?: 0.0 else metres?.takeIf { it <= AT_PLACE_METRES }
}

private fun FollowedJourney.Step.placeOf(fix: Fix): PlaceOnPath? = paths.flatMap { it.points }.placeOf(fix.position)

/** When the plan has the user at that [place] of this step. */
private fun FollowedJourney.Step.expectedAt(place: PlaceOnPath): Instant {
    val travelled = if (place.lengthMetres > 0) place.metresAlong / place.lengthMetres else 0.0
    return startsAt + (endsAt - startsAt) * travelled
}

/** The same way, to go on with from the time to leave. Null when there is none, or not enough is known of it. */
fun FollowedJourney.toTrip(): ActiveTrip? {
    val goal = goal?.takeIf { !noWay && steps.isNotEmpty() } ?: return null
    val departure = tracked?.takeIf { it.drop == null }?.followed?.departure
    val firstRide = steps.indexOfFirst { it.ride != null }
    return ActiveTrip(
        startedAt,
        destination,
        goal.end,
        stepsNow(),
        startsAtUser = goal.startName == null,
        live = departure?.takeIf { firstRide >= 0 }?.let { ActiveTrip.Live(firstRide, it.time, it.vehicleId) },
    )
}

// Provisional, until trips have shown what fits.

/** Reads come every 10 seconds, so this is several missed ones. */
private val RECENT = 60.seconds

/** As far as a position among tall buildings is often out. */
private const val AT_PLACE_METRES = 50.0

/** A station's exits are apart from its platforms. */
private const val AT_STATION_METRES = 150.0

private const val ON_PATH_METRES = 50.0

/** Further than any position that counts is out. */
private const val CLEARLY_OFF_METRES = 150.0

/** Longer than one wrong position lasts. */
private val SEEN_ELSEWHERE_FOR = 20.seconds

/** Faster than anyone walks along the bus's road. */
private const val RIDES_AT_METRES_PER_SECOND = 4.0

private const val RIDING_METRES_OFF = 60.0

/** Further than one waits from the stop. */
private const val RIDING_METRES_ALONG = 100.0

/** As far ahead as TfL predicts. */
private val LOOKED_UP_AHEAD = 30.minutes

/** For a bus that stands at the stop after it was due. */
private val LEAVES_WITHIN = 90.seconds

/** Less than a bus takes to turn round and come back. */
private val SAME_CALL_WITHIN = 10.minutes

private val ENDS_AFTER_EXPECTED_ARRIVAL = 10.minutes
private val ENDS_AFTER_PLANNED_ARRIVAL = 1.hours
