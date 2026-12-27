package net.interstellarai.leavenow.journey

import net.interstellarai.leavenow.alarm.FollowedJourney
import net.interstellarai.leavenow.stops.FixedPlace
import net.interstellarai.leavenow.stops.SavedPlace
import net.interstellarai.leavenow.stops.fixed
import net.interstellarai.leavenow.tfl.ChosenTime
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.JourneyLeg.Ride
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** From hearing the alarm to being out of the door. [savedPlaces] is null until read. */
internal fun timeToGetOut(from: Place, savedPlaces: List<SavedPlace>?): Duration {
    val home = savedPlaces?.find { it.fixed == FixedPlace.HOME }
    return if (home != null && from == home.toPlace()) 3.minutes else 10.minutes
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
