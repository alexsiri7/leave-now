package net.interstellarai.leavenow.journey

import net.interstellarai.leavenow.alarm.FollowedJourney
import net.interstellarai.leavenow.stops.DEFAULT_MINUTES_TO_GET_OUT
import net.interstellarai.leavenow.stops.EVERYWHERE_ELSE
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.JourneyLeg
import net.interstellarai.leavenow.tfl.JourneyLeg.Ride
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** How far the current location can be from a saved place that the user is at. */
private const val AT_PLACE_METRES = 150.0

/** The ID of the saved place where the journey starts, or [EVERYWHERE_ELSE]. Worked out here, so nothing is sent. */
internal fun JourneyState.startId(results: Screen.Results): String {
    val places = savedPlaces.orEmpty()
    val start = when (val from = results.trip.from) {
        Place.CurrentLocation -> results.position?.let { here ->
            places.minByOrNull { here.straightLineMetresTo(it.coordinates) }
                ?.takeIf { here.straightLineMetresTo(it.coordinates) <= AT_PLACE_METRES }
        }
        // Two places can share a position, such as two flats of one postcode.
        is Place.Named -> places.find { it.toPlace() == from } ?: places.find { it.coordinates == from.coordinates }
    }
    return start?.id ?: EVERYWHERE_ELSE
}

/** From hearing the alarm to being out of the door. */
internal fun JourneyState.minutesToGetOut(results: Screen.Results): Int =
    timesToGetOut[startId(results)] ?: DEFAULT_MINUTES_TO_GET_OUT

/**
 * This way of [results] as one to follow, with [departure] in place of the one that TfL chose if it is given. Null when the
 * user can no longer leave for it.
 */
internal fun JourneyOption.toFollow(
    results: Screen.Results,
    destination: String,
    timeToGetOut: Duration,
    now: Instant,
    departure: Departure? = null,
): FollowedJourney? {
    val chosen = results.plannedFor
    val trip = results.trip
    val tracked = departure?.let { (this as? JourneyOption.Transit)?.alarmFor(it, now) ?: return null }
    if (tracked == null && !canLeave(chosen, now)) return null
    val leaveAt = tracked?.leaveAt ?: leaveAt
    val delay = departure?.let { (this as JourneyOption.Transit).delayWith(it) } ?: Duration.ZERO
    return FollowedJourney(
        startedAt = now,
        destination,
        leaveAt,
        arrivesAt + delay,
        alarmAt = leaveAt - timeToGetOut,
        walkSeconds,
        followedRides(),
        leavesAnyTime = leavesAnyTime(chosen),
        goal = FollowedJourney.Goal(
            (trip.from as? Place.Named)?.name,
            start = trip.from.coordinates(results.position),
            end = trip.to.coordinates(results.position),
            chosen,
            timeToGetOut.inWholeSeconds.toInt(),
        ),
        planned = planned().laterBy(delay, departure?.scheduledTime),
        checkedAt = results.plannedAt,
        tracked = tracked,
        steps = steps().map { it.copy(startsAt = it.startsAt + delay, endsAt = it.endsAt + delay) },
    )
}

/** TfL gives few journeys at a time, from the time asked for, so that is a little before the departure's own. */
private val ASKED_BEFORE = 5.minutes

/** The plan for a departure of the same line that comes this [delay] later. */
private fun FollowedJourney.Planned.laterBy(delay: Duration, timetabledAt: Instant?): FollowedJourney.Planned {
    if (delay == Duration.ZERO) return this
    return FollowedJourney.Planned(
        startsAt + (delay - ASKED_BEFORE).coerceAtLeast(Duration.ZERO),
        arrivesAt + delay,
        ride?.let { FollowedJourney.PlannedRide(timetabledAt ?: (it.timetabledAt + delay), it.departsAt + delay) },
    )
}

internal fun JourneyOption.followedRides(): List<FollowedJourney.Ride> =
    legs.filterIsInstance<Ride>().map { it.followed() }

internal fun Ride.followed() = FollowedJourney.Ride(name, line?.mode, line?.id)

/** From the door to the destination. The first walk is one, however many TfL makes of it. */
internal fun JourneyOption.steps(): List<FollowedJourney.Step> {
    val firstRide = legs.firstNotNullOfOrNull { it as? Ride }
    val firstWalk = FollowedJourney.Step(null, leaveAt, leaveAt + walkSeconds.seconds, null, firstRide?.from?.name)
        .takeIf { walks.isNotEmpty() }
    var at = firstRide?.departsAt ?: leaveAt
    return listOfNotNull(firstWalk) + legs.mapIndexed { index, leg ->
        val step = when (leg) {
            is Ride -> FollowedJourney.Step(leg.followed(), leg.departsAt, leg.arrivesAt, leg.from.name, leg.to.name)
            is JourneyLeg.Walk ->
                FollowedJourney.Step(null, at, at + leg.duration, null, (legs.getOrNull(index + 1) as? Ride)?.from?.name)
        }
        at = step.endsAt
        step
    }
}

/** For an option without live departures. */
internal fun JourneyOption.planned() = FollowedJourney.Planned(
    startsAt,
    arrivesAt,
    (this as? JourneyOption.Transit)?.ride?.let { FollowedJourney.PlannedRide(it.timetabledAt, it.departsAt) },
)

/** What tells it from others of its line. */
internal val Ride.timetabledAt: Instant get() = scheduledDeparture ?: departsAt

/** To plan it again, from where the user is now if it started at the current location. Null when that is not known. */
internal fun FollowedJourney.tripAgain(now: Instant): Trip? {
    val goal = goal ?: return null
    // One that has passed cannot be planned for.
    val chosen = goal.chosen?.takeUnless { it.hasPassed(now) }
    return Trip(
        from = goal.startName?.let { Place.Named(it, goal.start) } ?: Place.CurrentLocation,
        to = Place.Named(destination, goal.end),
        time = chosen?.let(::TimeForm) ?: TimeForm(),
    )
}
