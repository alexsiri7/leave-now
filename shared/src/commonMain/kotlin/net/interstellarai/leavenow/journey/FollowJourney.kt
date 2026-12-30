package net.interstellarai.leavenow.journey

import net.interstellarai.leavenow.alarm.ActiveTrip
import net.interstellarai.leavenow.alarm.FollowedJourney
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.stops.DEFAULT_MINUTES_TO_GET_OUT
import net.interstellarai.leavenow.stops.EVERYWHERE_ELSE
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.JourneyLeg
import net.interstellarai.leavenow.tfl.JourneyLeg.Ride
import net.interstellarai.leavenow.tfl.toLondonTime
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** How far the current location can be from a saved place that the user is at. */
private const val AT_PLACE_METRES = 150.0

/** The ID of the saved place where the journey starts, or [EVERYWHERE_ELSE]. Worked out here, so nothing is sent. */
fun JourneyState.startId(results: Screen.Results): String {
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

/** How much later one that was late from the start can get before a check looks for another. */
private val LATER_THAN_ACCEPTED = 10.minutes

/** From hearing the alarm to being out of the door. */
fun JourneyState.minutesToGetOut(results: Screen.Results): Int =
    timesToGetOut[startId(results)] ?: DEFAULT_MINUTES_TO_GET_OUT

/**
 * This way of [results] as one to follow, with [departure] in place of the one that TfL chose if it is given. Null when the
 * user can no longer leave for it.
 */
fun JourneyOption.toFollow(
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
    val way = if (departure == null) this else (this as JourneyOption.Transit).startingWith(departure)
    return FollowedJourney(
        startedAt = now,
        destination,
        leaveAt,
        way.arrivesAt,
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
            isPicked = chosen != null && takenLines == results.chosenLines && leaveAt == results.chosenLeaveAt,
            acceptedArrival = chosen?.takeIf { minutesLate(it) != null }
                ?.copy(at = (arrivesAt + LATER_THAN_ACCEPTED).toLondonTime()),
        ),
        planned = way.planned(),
        checkedAt = results.plannedAt,
        tracked = tracked,
        steps = way.steps(),
    )
}

fun JourneyOption.followedRides(): List<FollowedJourney.Ride> =
    legs.filterIsInstance<Ride>().map { it.followed() }

fun Ride.followed() = FollowedJourney.Ride(name, line?.mode, line?.id)

/** From the door to the destination. The first walk is one, however many TfL makes of it. */
fun JourneyOption.steps(): List<FollowedJourney.Step> {
    val firstRide = legs.firstNotNullOfOrNull { it as? Ride }
    val walkPaths = walks.mapNotNull { it.path }
    val firstWalk = FollowedJourney.Step(null, leaveAt, leaveAt + walkSeconds.seconds, null, firstRide?.from?.nameWithLetter, walkPaths)
        .takeIf { walks.isNotEmpty() }
    var at = firstRide?.departsAt ?: leaveAt
    return listOfNotNull(firstWalk) + legs.mapIndexed { index, leg ->
        val paths = listOfNotNull(leg.path)
        val step = when (leg) {
            is Ride -> FollowedJourney.Step(
                leg.followed(), leg.departsAt, leg.arrivesAt, leg.from.nameWithLetter, leg.to.name, paths, leg.from.ids, leg.to.ids,
            )
            is JourneyLeg.Walk -> {
                val to = (legs.getOrNull(index + 1) as? Ride)?.from?.nameWithLetter
                FollowedJourney.Step(null, at, at + leg.duration, null, to, paths)
            }
        }
        at = step.endsAt
        step
    }
}

/** To start at once. [at] is where the [destination] is. */
fun JourneyOption.toTrip(destination: String, at: Coordinates, startsAtUser: Boolean, now: Instant): ActiveTrip {
    val steps = steps()
    // Of a way for later, only how long each part takes counts. A departure soon is one to wait for.
    val early = (steps.first().startsAt - now).takeIf { it > WAITS_AT_MOST } ?: Duration.ZERO
    return ActiveTrip(
        startedAt = now,
        destination,
        end = at,
        steps = steps.map { it.copy(startsAt = it.startsAt - early, endsAt = it.endsAt - early) },
        startsAtUser,
    )
}

fun JourneyOption.toTrip(results: Screen.Results, destination: String, now: Instant): ActiveTrip = toTrip(
    destination,
    results.trip.to.coordinates(results.position),
    startsAtUser = results.trip.from == Place.CurrentLocation,
    now,
)

private val WAITS_AT_MOST = 1.hours

/** For an option without live departures. */
fun JourneyOption.planned() = FollowedJourney.Planned(
    startsAt,
    arrivesAt,
    (this as? JourneyOption.Transit)?.ride?.let { FollowedJourney.PlannedRide(it.timetabledAt, it.departsAt) },
)

/** What tells it from others of its line. */
val Ride.timetabledAt: Instant get() = scheduledDeparture ?: departsAt

/** To plan it again, from where the user is now if it started at the current location. Null when that is not known. */
fun FollowedJourney.tripAgain(now: Instant): Trip? {
    val goal = goal ?: return null
    // One that has passed cannot be planned for.
    val chosen = goal.chosen?.takeUnless { it.hasPassed(now) }
    return Trip(
        from = goal.startName?.let { Place.Named(it, goal.start) } ?: Place.CurrentLocation,
        to = Place.Named(destination, goal.end),
        time = chosen?.let(::TimeForm) ?: TimeForm(),
    )
}
