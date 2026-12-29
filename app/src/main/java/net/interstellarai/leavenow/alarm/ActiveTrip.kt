package net.interstellarai.leavenow.alarm

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import net.interstellarai.leavenow.journey.LiveDepartures
import net.interstellarai.leavenow.journey.isServedBy
import net.interstellarai.leavenow.location.ACCEPTED_METRES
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
    /**
     * False from when the user chose the [current] step until they are seen away from its end, so that they are not moved
     * on at once. Always true of the last step, which has none after it.
     */
    val hasLeftEnd: Boolean = true,
    /** Of the [current] step, while no [live] departure tells better. Below zero when it is early. */
    val delayMinutes: Long = 0,
    val live: Live? = null,
    /** That the user rides. Null when it is not known. */
    val vehicleId: String? = null,
    val hasEnded: Boolean = false,
    @Transient
    val elsewhere: Elsewhere? = null,
    @Transient
    val alerts: Set<Alert> = emptySet(),
) : Alarm {
    /** An alert raised during this trip, once per [moment] and [step]. */
    data class Alert(val moment: Moment, val step: Int) {
        enum class Moment { GetOff, NextRide }
    }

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

    val step get() = steps[current]
    val isWaiting get() = step.ride != null && !isRiding
    val isAtLast get() = current == steps.lastIndex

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
        hasLeftEnd = by != Mover.Hand || index == steps.lastIndex,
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

    /** Whether [alert] still applies to where the trip is now. */
    fun isCurrent(alert: Alert): Boolean = !hasEnded && when (alert.moment) {
        Alert.Moment.GetOff -> current == alert.step && isRiding
        Alert.Moment.NextRide -> current < alert.step || current == alert.step && !isRiding
    }

    /** Where the trip is at [now]. The last known [fix] decides while it is recent, and the expected times when it is not. */
    fun at(fix: Fix?, now: Instant, routes: Map<String, List<LineRoute>> = emptyMap()): ActiveTrip {
        val moved = moved(fix, now)
        val due = moved.alertDue(fix?.takeIf { it.isRecent(now) }, now, routes) ?: return moved
        return if (due in moved.alerts) moved else moved.copy(alerts = moved.alerts + due)
    }

    private fun alertDue(recent: Fix?, now: Instant, routes: Map<String, List<LineRoute>>): Alert? {
        if (hasEnded) return null
        if (isRiding) return Alert(Alert.Moment.GetOff, current).takeIf { isTimeToGetOff(recent, now, routes) }
        val next = rideAhead ?: return null
        val isChange = steps.take(current).any { it.ride != null }
        return Alert(Alert.Moment.NextRide, next).takeIf { isChange && stepsNow()[next].startsAt - now <= NEXT_RIDE_WITHIN }
    }

    private fun isTimeToGetOff(recent: Fix?, now: Instant, routes: Map<String, List<LineRoute>>): Boolean {
        val place = recent?.let { step.placeOf(it.position) } ?: return stepsNow()[current].endsAt - now <= GET_OFF_BEFORE_ARRIVAL
        val before = stopBefore(routes)?.let { stop -> step.placeOf(stop) }
            ?: return step.endsAt - step.expectedAt(place) <= GET_OFF_BEFORE_ARRIVAL
        return place.metresAlong >= before.metresAlong - GET_OFF_BEFORE_STOP_METRES
    }

    /** Where the stop before the alighting one is, picking the route whose stop before is nearest the ride's end. */
    internal fun stopBefore(routes: Map<String, List<LineRoute>>): Coordinates? {
        val (from, to) = stopsOf(current) ?: return null
        val alighting = step.paths.flatMap { it.points }.lastOrNull() ?: return null
        return routes[step.ride?.lineId].orEmpty().mapNotNull { route ->
            val board = route.stops.firstMatching(from) ?: return@mapNotNull null
            val alight = route.stops.firstMatching(to, fromIndex = board + 1) ?: return@mapNotNull null
            route.stops[alight - 1].coordinates
        }.minByOrNull { it.straightLineMetresTo(alighting) }
    }

    private fun moved(fix: Fix?, now: Instant): ActiveTrip {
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
        return if (trip.current != current) trip else trip.lookingElsewhere(fix, now).waitingOrRidingAt(fix)
    }

    private fun isAtEnd(fix: Fix): Boolean {
        val ends = listOfNotNull(step.paths.lastOrNull()?.points?.last(), end.takeIf { isAtLast })
        return ends.any { fix.isAt(it) }
    }

    /** Whether it is at this [point] of the [current] step. */
    private fun Fix.isAt(point: Coordinates): Boolean {
        val isTrain = step.ride != null && step.ride?.mode != TransportMode.BUS
        return point.straightLineMetresTo(position) <= if (isTrain) AT_STATION_METRES else AT_PLACE_METRES
    }

    /**
     * Moves to another step once the user has clearly been there for a while. That is an earlier one only if they were not
     * seen to leave it.
     */
    private fun lookingElsewhere(fix: Fix, now: Instant): ActiveTrip {
        val metresOff = step.placeOf(fix.position)?.metresOff
        val (index, place) = steps.indices
            .filter { it > current || it < current && movedBy != Mover.Position }
            .mapNotNull { index -> steps[index].placeOf(fix.position)?.let { index to it } }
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

    private fun waitingOrRidingAt(fix: Fix): ActiveTrip {
        if (step.ride == null) return this
        val start = step.paths.firstOrNull()?.points?.first() ?: return this
        // First, because a path that bends can be far along while still near its start.
        if (fix.isAt(start)) return if (isRiding) waitingAgain() else this
        if (isRiding) return this
        val place = step.placeOf(fix.position) ?: return this
        return if (place.metresOff <= RIDING_METRES_OFF && place.metresAlong >= RIDING_METRES_ALONG) boarded() else this
    }

    /** Undoes [boarded], for the same vehicle as before. */
    private fun waitingAgain() = copy(
        isRiding = false,
        vehicleId = null,
        live = vehicleId?.let { Live(current, step.startsAt + delayMinutes.minutes, it) } ?: live,
    )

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

    /** [answer] is TfL's whole one for the stop of [asked]. */
    fun withDepartures(asked: NextRide, answer: LiveDepartures, now: Instant): ActiveTrip {
        // The user can have boarded it since.
        if (nextRide(now)?.step != asked.step) return this
        val fitting = answer.departures.filter {
            it.status == Departure.Status.Expected && asked.leg.service?.lineId in it.lineIds &&
                asked.leg.isServedBy(it, answer.routes, answer.timetables)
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

    /** Where the ride at [index] is boarded and left. */
    private fun stopsOf(index: Int): Pair<Stop, Stop>? {
        val step = steps[index]
        if (step.fromIds.isEmpty() || step.toIds.isEmpty()) return null
        return Stop(step.fromIds, step.from.orEmpty()) to Stop(step.toIds, step.to.orEmpty())
    }
}

private fun List<Stop>.firstMatching(target: Stop, fromIndex: Int = 0): Int? {
    val indices = fromIndex until size
    return indices.firstOrNull { i -> this[i].ids.any { it in target.ids } }
        ?: indices.firstOrNull { i -> target.isSamePlaceAs(this[i]) }
}

/** Whether it still tells where the user is. */
internal fun Fix.isRecent(now: Instant) = now - at <= RECENT

private fun FollowedJourney.Step.placeOf(position: Coordinates): PlaceOnPath? =
    paths.flatMap { it.points }.placeOf(position)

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
private const val CLEARLY_OFF_METRES = 1.5 * ACCEPTED_METRES

/** Longer than one wrong position lasts. */
private val SEEN_ELSEWHERE_FOR = 20.seconds

/** Faster than anyone walks along the bus's road. */
private const val RIDES_AT_METRES_PER_SECOND = 4.0

private const val RIDING_METRES_OFF = 60.0

/** Further than one waits from the stop, and than any position that counts is out. */
private const val RIDING_METRES_ALONG = CLEARLY_OFF_METRES

/** As far ahead as TfL predicts. */
private val LOOKED_UP_AHEAD = 30.minutes

/** For a bus that stands at the stop after it was due. */
private val LEAVES_WITHIN = 90.seconds

/** Less than a bus takes to turn round and come back. */
private val SAME_CALL_WITHIN = 10.minutes

private val ENDS_AFTER_EXPECTED_ARRIVAL = 10.minutes
private val ENDS_AFTER_PLANNED_ARRIVAL = 1.hours

/** As far short of the stop before the user's as counts as nearing it. */
private const val GET_OFF_BEFORE_STOP_METRES = 100.0

private val GET_OFF_BEFORE_ARRIVAL = 1.minutes
private val NEXT_RIDE_WITHIN = 2.minutes
