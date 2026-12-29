package net.interstellarai.leavenow.trip

import net.interstellarai.leavenow.alarm.ActiveTrip
import net.interstellarai.leavenow.alarm.BusCalls
import net.interstellarai.leavenow.alarm.BusOnItsWay
import net.interstellarai.leavenow.alarm.FollowedJourney
import net.interstellarai.leavenow.alarm.awaitedBus
import net.interstellarai.leavenow.alarm.toTrip
import net.interstellarai.leavenow.journey.JourneyOption
import net.interstellarai.leavenow.journey.LiveDepartures
import net.interstellarai.leavenow.journey.steps
import net.interstellarai.leavenow.journey.toTrip
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.Fix
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.LineRoute
import net.interstellarai.leavenow.tfl.Stop
import kotlin.time.Instant

/*
 * What OnTheWayTest asks of the app, in the app's present types. The issue that builds a part calls its own code from
 * here, whatever shape that has, and leaves the tests as they are.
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
 * The user starts [way] at once. [routes] are by line ID, with the position of every stop.
 */
internal fun startTrip(way: JourneyOption, now: Instant, routes: Map<String, List<LineRoute>> = emptyMap()): TripUnderTest =
    way.toTrip("Home", way.steps().last().paths.last().points.last(), startsAtUser = true, now).start(now)
        .underTest(routes)

/** The user goes on with [followed] as a trip. */
internal fun startTrip(followed: FollowedJourney, now: Instant): TripUnderTest = followed.toTrip()!!.start(now).underTest(routes = emptyMap())

private fun ActiveTrip.underTest(routes: Map<String, List<LineRoute>>) = object : TripUnderTest {
    private var trip = this@underTest
    override val steps get() = trip.steps.map { it.ride?.name }
    override val current get() = trip.current.takeUnless { trip.hasEnded }
    override val alarmAt get() = trip.soundsAt
    override val vibrations get() = trip.alerts.map { alert ->
        val step = trip.steps[alert.step]
        when (alert.moment) {
            ActiveTrip.Alert.Moment.GetOff -> Vibration(Vibration.Moment.GetOff, step.to ?: trip.destination)
            ActiveTrip.Alert.Moment.NextRide -> Vibration(Vibration.Moment.NextRide, step.ride!!.name)
        }
    }

    override fun update(now: Instant, position: Coordinates?, departures: List<Departure>) {
        trip = trip.at(position?.let { Fix(it, now) }, now, routes)
        trip.nextRide(now)?.let { trip = trip.withDepartures(it, LiveDepartures(departures, routes, now), now) }
    }
}

/**
 * The bus that [followed] waits for, or null to show none. [route] has the position of every stop, and [expectedAt]
 * is when TfL expects that bus at each of its next ones, by stop ID. It is empty when TfL lists no bus.
 */
internal fun busOnItsWay(
    followed: FollowedJourney,
    route: List<Stop>,
    expectedAt: Map<String, Instant>,
    now: Instant,
): BusOnItsWay? = followed.awaitedBus?.let {
    BusCalls(it.vehicleId, expectedAt, listOf(LineRoute("", route)), now).onItsWayTo(it.stopId, now)
}
