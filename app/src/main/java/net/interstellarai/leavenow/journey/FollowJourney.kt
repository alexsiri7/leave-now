package net.interstellarai.leavenow.journey

import net.interstellarai.leavenow.alarm.FollowedJourney
import net.interstellarai.leavenow.stops.EVERYWHERE_ELSE
import net.interstellarai.leavenow.stops.defaultMinutesToGetOut
import net.interstellarai.leavenow.tfl.ChosenTime
import net.interstellarai.leavenow.tfl.Departure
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

/**
 * This way as one to follow. Null when the user can no longer leave for it. [chosen] is the time that it was planned
 * for, and null for now.
 */
internal fun JourneyOption.toFollow(
    destination: String,
    timeToGetOut: Duration,
    chosen: ChosenTime?,
    now: Instant,
): FollowedJourney? {
    // A walk that leaves now can be left for at any time.
    val isWalkNow = this is JourneyOption.WalkOnly && chosen == null
    val firstDeparture = (this as? JourneyOption.Transit)?.tflChoice
    if (leaveAt < now && !isWalkNow) return null
    if (firstDeparture != null && firstDeparture.status != Departure.Status.Expected) return null
    return FollowedJourney(
        startedAt = now,
        destination,
        leaveAt,
        arrivesAt,
        alarmAt = leaveAt - timeToGetOut,
        walkSeconds,
        legs.filterIsInstance<Ride>().map { FollowedJourney.Ride(it.name, it.line?.mode) },
        leavesAnyTime = isWalkNow,
    )
}
