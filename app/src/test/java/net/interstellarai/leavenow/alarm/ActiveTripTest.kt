package net.interstellarai.leavenow.alarm

import kotlinx.serialization.json.Json
import net.interstellarai.leavenow.location.Fix
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.LineRoute
import net.interstellarai.leavenow.tfl.Stop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class ActiveTripTest {
    private val stops = listOf("Angel" to 0, "Euston" to 1_000, "Victoria" to 2_000)
        .map { (name, metres) -> Stop(listOf("$name stop"), name, metresAlong(metres)) }

    /** The other side of the road first, which is the wrong one. */
    private val routes = mapOf(
        "73" to listOf(
            LineRoute("back", stops.reversed().map { it.copy(ids = listOf("${it.name} opposite")) }),
            LineRoute("there", stops),
        ),
    )
    private val trip = tripByBus().start(alarmStart).copy(routes = routes)

    private fun ActiveTrip.seenAt(metres: Int, after: Duration) = at(Fix(metresAlong(metres), alarmStart + after), alarmStart + after)

    private fun ActiveTrip.unseen(after: Duration) = at(null, alarmStart + after)

    @Test
    fun `a step chosen by hand holds against the expected times, and at the place where it ends`() {
        val waiting = trip.seenAt(0, 4.minutes)
        assertEquals(1, waiting.current)

        val back = waiting.back(alarmStart + 4.minutes)
        assertEquals(0, back.current)
        assertEquals(0, back.seenAt(10, 5.minutes).current)
        assertEquals(0, back.unseen(12.minutes).current)

        val ahead = trip.next(alarmStart + 1.minutes)
        assertEquals(1, ahead.current)
        assertEquals(1, ahead.unseen(17.minutes).current)
    }

    @Test
    fun `a step chosen by hand gives way once the user is clearly elsewhere, also on an earlier one`() {
        var ahead = trip.next(alarmStart).next(alarmStart)
        assertEquals(2, ahead.current)
        for (second in 0..30 step 10) ahead = ahead.seenAt(500 + second * 8, 8.minutes + second.seconds)
        assertEquals(1, ahead.current)
        assertTrue(ahead.isRiding)

        val back = trip.seenAt(0, 4.minutes).back(alarmStart + 4.minutes)
        assertEquals(1, back.seenAt(-100, 5.minutes).seenAt(0, 6.minutes).current)
    }

    @Test
    fun `walking along the bus's road does not count as riding it, and the bus does`() {
        fun ActiveTrip.along(metresPerSecond: Int) =
            (0..60 step 10).fold(this) { trip, second -> trip.seenAt(300 + second * metresPerSecond, 3.minutes + second.seconds) }
        assertEquals(0, trip.along(metresPerSecond = 1).current)

        val riding = trip.along(metresPerSecond = 8)
        assertEquals(1, riding.current)
        assertTrue(riding.isRiding)
    }

    @Test
    fun `one position elsewhere changes nothing`() {
        assertEquals(0, trip.seenAt(900, 1.minutes).seenAt(-300, 1.minutes + 10.seconds).seenAt(1_500, 1.minutes + 30.seconds).current)
    }

    @Test
    fun `at the stop the user waits, and once the bus has taken them away they ride`() {
        val waiting = trip.seenAt(0, 5.minutes)
        assertTrue(waiting.isWaiting)
        assertTrue(waiting.seenAt(40, 7.minutes).isWaiting)
        assertTrue(waiting.seenAt(300, 8.minutes).isRiding)
    }

    @Test
    fun `without a position the times go on through every step, and the trip ends some time after the last`() {
        val steps = listOf(4, 5, 6, 15, 16, 29).map { it to trip.unseen(it.minutes) }
        assertEquals(listOf(4 to 0, 5 to 1, 6 to 1, 15 to 1, 16 to 2, 29 to 2), steps.map { (minutes, trip) -> minutes to trip.current })
        assertEquals(listOf(false, false, true, true), steps.take(4).map { (_, trip) -> trip.isRiding })
        assertFalse(steps.last().second.hasEnded)
        assertTrue(trip.unseen(30.minutes).hasEnded)
    }

    @Test
    fun `an old position does not hold the times back`() {
        val old = Fix(metresAlong(-300), alarmStart + 5.minutes)
        assertEquals(0, trip.at(old, alarmStart + 6.minutes).current)
        assertEquals(1, trip.at(old, alarmStart + 6.minutes + 1.seconds).current)
    }

    @Test
    fun `a trip that nobody ends is over an hour after the planned arrival, also with a position`() {
        val there = trip.seenAt(-300, 79.minutes)
        assertFalse(there.isOver(alarmStart + 79.minutes))
        assertTrue(there.isOver(alarmStart + 80.minutes))
    }

    private fun bus(line: String, after: Duration, vehicleId: String) =
        Departure(listOf(line), "Victoria", emptyList(), alarmStart + after, vehicleId = vehicleId, lineIds = listOf(line))

    private fun ActiveTrip.told(after: Duration, vararg departures: Departure) =
        withDepartures(nextRide(alarmStart + after)!!, departures.toList(), alarmStart + after)

    @Test
    fun `the arrival moves with the bus that the user can reach, and other lines do not count`() {
        assertEquals("Angel stop", trip.nextRide(alarmStart)?.stopId)
        val told = trip.told(0.minutes, bus("73", 3.minutes, "EARLY"), bus("390", 7.minutes, "OTHER"), bus("73", 10.minutes, "MINE"))

        assertEquals(alarmStart + 10.minutes, told.stepsNow()[1].startsAt)
        assertEquals(alarmStart + 24.minutes, told.expectedArrival)
        assertEquals("only from the ride on", alarmStart + 5.minutes, told.stepsNow()[0].endsAt)
        assertEquals(AwaitedBus("MINE", "Angel stop"), told.bus)
        assertNull("in 30 minutes TfL lists none", trip.copy(steps = tripByBus(alarmStart + 60.minutes).steps).nextRide(alarmStart))
    }

    @Test
    fun `the bus stays the same as it leaves, and is the one that the user then rides`() {
        val mine = bus("73", 6.minutes, "MINE")
        val next = bus("73", 9.minutes, "NEXT")
        val waiting = trip.seenAt(0, 5.minutes).told(5.minutes, mine, next)
        val leaving = waiting.told(7.minutes, next)
        assertEquals("MINE", leaving.live?.vehicleId)

        val riding = leaving.seenAt(300, 7.minutes + 20.seconds)
        assertEquals(AwaitedBus("MINE", "Victoria stop"), riding.bus)
        assertNull("it has no next ride", riding.nextRide(alarmStart + 8.minutes))
        assertEquals("the user missed it", "NEXT", waiting.told(8.minutes, next).live?.vehicleId)
    }

    @Test
    fun `being late counts only as far as there is no time to spare`() {
        assertEquals(alarmStart + 20.minutes, tripByBus().start(alarmStart + 1.minutes).expectedArrival)
        assertEquals(alarmStart + 22.minutes, tripByBus().start(alarmStart + 3.minutes).expectedArrival)
        val slow = trip.seenAt(0, 5.minutes).seenAt(500, 8.minutes).seenAt(1_500, 19.minutes)
        assertEquals("in traffic", alarmStart + 23.minutes, slow.expectedArrival)
        assertEquals("quick on the last walk", alarmStart + 18.minutes, trip.seenAt(0, 5.minutes).seenAt(2_000, 14.minutes).expectedArrival)
    }

    @Test
    fun `the stored trip is at the same step, and holds no position`() {
        val seen = trip.seenAt(0, 5.minutes).seenAt(2_200, 6.minutes)
        assertEquals(Fix(metresAlong(2_200), alarmStart + 6.minutes), seen.elsewhere?.since)

        val stored = Json.encodeToString(ActiveTrip.serializer(), seen)
        val restored = Json.decodeFromString(ActiveTrip.serializer(), stored)
        assertTrue(restored.isStoredAs(seen))
        assertEquals(1, restored.current)
        assertNull(restored.elsewhere)
        assertFalse(stored, "${metresAlong(2_200).longitude}" in stored)
    }
}
