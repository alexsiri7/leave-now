package net.interstellarai.leavenow.trip

import net.interstellarai.leavenow.alarm.FollowedJourney
import net.interstellarai.leavenow.journey.JourneyOption
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.LineRoute
import net.interstellarai.leavenow.tfl.Stop
import kotlin.time.Instant

/*
 * What OnTheWayTest asks of the app, in the app's present types. Nothing here is built yet. The issue that builds a
 * part calls its own code from here, whatever shape that has, and leaves the tests as they are.
 */

/** A trip that the user started. */
internal interface TripUnderTest {
    /** The line of each step, in order. Null for a walk. */
    val steps: List<String?>

    /** The place of the current one in [steps]. Null once the trip has ended. */
    val current: Int?

    /** When an alarm is set to sound. Null for none. */
    val alarmAt: Instant?

    /** Every one so far, for #136 to build. */
    val vibrations: List<Vibration>

    /**
     * What the app knows at [now]. The [position] is null when there is none, and [departures] is TfL's answer for the
     * stop of the next ride.
     */
    fun update(now: Instant, position: Coordinates?, departures: List<Departure> = emptyList())
}

/** [name] is what its notification names: the stop to get off at, or the line that is coming. */
internal data class Vibration(val moment: Moment, val name: String) {
    enum class Moment { GetOff, NextRide }
}

/**
 * The user starts [way] at once. [routes] are by line ID, with the position of every stop (`RouteSequence.toRoutes`
 * does not parse stop positions yet, so the connecting issue must parse them from TfL's response). For #135 to build.
 */
internal fun startTrip(way: JourneyOption, now: Instant, routes: Map<String, List<LineRoute>> = emptyMap()): TripUnderTest =
    notBuilt()

/** The user goes on with [followed] as a trip. For #135 to build. */
internal fun startTrip(followed: FollowedJourney, now: Instant): TripUnderTest = notBuilt()

/** Where the map shows a bus, and how many stops it is away from the user's. */
internal data class BusOnItsWay(val place: Coordinates, val stopsAway: Int)

/**
 * The bus that [followed] waits for, or null to show none. [route] has the position of every stop (which
 * `RouteSequence.toRoutes` does not parse yet, so #134 must parse them from TfL's response), and [expectedAt] is
 * when TfL expects that bus at each of its next ones, by stop ID. It is empty when TfL lists no bus. For #134 to build.
 */
internal fun busOnItsWay(
    followed: FollowedJourney,
    route: List<Stop>,
    expectedAt: Map<String, Instant>,
    now: Instant,
): BusOnItsWay? = notBuilt()

private fun notBuilt(): Nothing = throw AssertionError("Not built yet")
