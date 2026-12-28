package net.interstellarai.leavenow.journey

import net.interstellarai.leavenow.alarm.FollowedJourney
import net.interstellarai.leavenow.stops.EVERYWHERE_ELSE
import net.interstellarai.leavenow.stops.defaultMinutesToGetOut
import net.interstellarai.leavenow.tfl.ChosenTime
import net.interstellarai.leavenow.tfl.JourneyLeg.Ride
import kotlin.time.Duration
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
internal fun JourneyState.minutesToGetOut(results: Screen.Results): Int {
    val start = startId(results)
    return timesToGetOut[start] ?: defaultMinutesToGetOut(start)
}

/** This way of [results] as one to follow. Null when the user can no longer leave for it. */
internal fun JourneyOption.toFollow(
    results: Screen.Results,
    destination: String,
    timeToGetOut: Duration,
    now: Instant,
): FollowedJourney? {
    val chosen = results.plannedFor
    val trip = results.trip
    if (!canLeave(chosen, now)) return null
    return FollowedJourney(
        startedAt = now,
        destination,
        leaveAt,
        arrivesAt,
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
        planned = planned(),
        checkedAt = results.plannedAt,
    )
}

internal fun JourneyOption.followedRides(): List<FollowedJourney.Ride> =
    legs.filterIsInstance<Ride>().map { FollowedJourney.Ride(it.name, it.line?.mode, it.line?.id) }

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
    // A time to leave at that has passed cannot be planned for. One to arrive by is what the user still wants.
    val chosen = goal.chosen?.takeUnless { it.kind == ChosenTime.Kind.LeaveAt && it.hasPassed(now) }
    return Trip(
        from = goal.startName?.let { Place.Named(it, goal.start) } ?: Place.CurrentLocation,
        to = Place.Named(destination, goal.end),
        time = chosen?.let(::TimeForm) ?: TimeForm(),
    )
}
