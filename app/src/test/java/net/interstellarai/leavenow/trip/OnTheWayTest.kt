package net.interstellarai.leavenow.trip

import net.interstellarai.leavenow.alarm.alarmDueIn
import net.interstellarai.leavenow.alarm.alarmStart
import net.interstellarai.leavenow.alarm.journeyLeavingIn
import net.interstellarai.leavenow.journey.JourneyOption
import net.interstellarai.leavenow.journey.Place
import net.interstellarai.leavenow.journey.Screen
import net.interstellarai.leavenow.journey.Trip
import net.interstellarai.leavenow.journey.briskSettings
import net.interstellarai.leavenow.journey.judgedWith
import net.interstellarai.leavenow.journey.toFollow
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.Journey
import net.interstellarai.leavenow.tfl.JourneyLeg
import net.interstellarai.leavenow.tfl.LegPath
import net.interstellarai.leavenow.tfl.Line
import net.interstellarai.leavenow.tfl.LineRoute
import net.interstellarai.leavenow.tfl.Stop
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.trip.Vibration.Moment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The logic of the scenarios in `openspec/specs/on-the-way`. Its times are those of London in winter. */
class OnTheWayTest {
    @get:Rule
    val expectedToFail = ExpectedToFailRule()

    private fun at(time: String) = Instant.parse("2026-12-28T$time:00Z")

    /** On one straight street, which the lines follow too. */
    private fun metresAlong(metres: Int) = Coordinates(51.53, -0.12 - metres / 69_170.0)

    private val start = metresAlong(-400)
    private val home = metresAlong(2_400)

    /** The 73's route, 400 metres between stops. */
    private val bus73Route = listOf(
        "King's Cross", "British Library", "Euston", "Warren Street", "Great Portland Street",
        "Oxford Circus", "Bond Street", "Marble Arch", "Hyde Park Corner", "Victoria",
    ).mapIndexed { index, name -> Stop(listOf("BUS$index"), name, metresAlong(index * 400)) }

    private val busStops = bus73Route.take(6)

    private val tubeStations = listOf("King's Cross" to 0, "Euston" to 600, "Warren Street" to 1_200, "Oxford Circus" to 2_000)
        .mapIndexed { index, (name, metres) -> Stop(listOf("TUBE$index"), name, metresAlong(metres)) }

    private fun walk(from: Coordinates, to: Coordinates) =
        JourneyLeg.Walk("Walk", 400.0, 6.minutes, LegPath(listOf(from, to), isTfls = true))

    private fun ride(mode: TransportMode, id: String, name: String, stops: List<Stop>, departsAt: Instant, arrivesAt: Instant) =
        JourneyLeg.Ride(
            "$name to ${stops.last().name}", departsAt, null, arrivesAt, stops.first(), stops.last(),
            Line(mode, name, id), JourneyLeg.Service(mode, id, null),
            LegPath(stops.map { it.coordinates!! }, isTfls = true),
        )

    private fun bus73(departsAt: Instant, arrivesAt: Instant, stops: List<Stop> = busStops) =
        ride(TransportMode.BUS, "73", "73", stops, departsAt, arrivesAt)

    private fun victoriaLine(departsAt: Instant, arrivesAt: Instant) =
        ride(TransportMode.TUBE, "victoria", "Victoria", tubeStations, departsAt, arrivesAt)

    private fun way(startsAt: Instant, arrivesAt: Instant, vararg legs: JourneyLeg): JourneyOption =
        Journey(startsAt, arrivesAt, legs.toList()).judgedWith(briskSettings, emptyList(), live = null)

    /** Home by the 73 at 08:10, at Oxford Circus at 08:22, and then on foot. */
    private val homeByBus = way(
        at("08:00"), at("08:28"),
        walk(start, busStops.first().coordinates!!),
        bus73(at("08:10"), at("08:22")),
        walk(busStops.last().coordinates!!, home),
    )

    private val homeByTube = way(
        at("08:30"), at("08:50"),
        walk(start, tubeStations.first().coordinates!!),
        victoriaLine(at("08:38"), at("08:44")),
        walk(tubeStations.last().coordinates!!, home),
    )

    private val routes = mapOf(
        "73" to listOf(
            LineRoute("73 to King's Cross", bus73Route.reversed()),
            LineRoute("73 to Victoria", bus73Route),
        ),
        "victoria" to listOf(
            LineRoute("Victoria northbound", tubeStations.reversed()),
            LineRoute("Victoria southbound", tubeStations),
        ),
    )

    @Test
    @ExpectedToFail("#135")
    fun `leaving right now`() {
        val trip = startTrip(homeByBus, at("08:01"), routes)

        assertEquals(listOf(null, "73", null), trip.steps)
        assertEquals(0, trip.current)
        assertNull(trip.alarmAt)
    }

    @Test
    @ExpectedToFail("#135")
    fun `from being told to leave`() {
        val results = Screen.Results(
            Trip(Place.CurrentLocation, Place.Named("Home", home)), emptyList(), at("07:50"), position = start,
        )
        val followed = homeByBus.toFollow(results, "Home", 3.minutes, at("07:50"))!!.start(at("07:50"))!!
        val stopped = followed.tick(followed.alarmAt).silenced(followed.alarmAt)!!.tick(followed.leaveAt)
        check(stopped.isTimeToLeave(followed.leaveAt))

        val trip = startTrip(stopped, followed.leaveAt)

        assertEquals(listOf(null, "73", null), trip.steps)
        assertEquals(0, trip.current)
    }

    @Test
    @ExpectedToFail("#135")
    fun `on the bus`() {
        val trip = startTrip(homeByBus, at("08:01"), routes)
        trip.update(at("08:09"), metresAlong(0))
        for ((time, metres) in listOf("08:12" to 500, "08:15" to 1_000)) {
            trip.update(at(time), metresAlong(metres))
            assertEquals(time, 1, trip.current)
        }
        trip.update(at("08:24"), metresAlong(1_400))
        assertEquals("in traffic, after it was to arrive", 1, trip.current)
    }

    @Test
    @ExpectedToFail("#135")
    fun underground() {
        val trip = startTrip(homeByTube, at("08:31"), routes)
        trip.update(at("08:40"), position = null)
        assertEquals(1, trip.current)
    }

    @Test
    @ExpectedToFail("#135")
    fun arriving() {
        val trip = startTrip(homeByBus, at("08:01"), routes)
        trip.update(at("08:09"), metresAlong(0))
        trip.update(at("08:15"), metresAlong(1_000))
        trip.update(at("08:22"), metresAlong(2_000))
        trip.update(at("08:24"), metresAlong(2_200))
        assertEquals("on the last walk", 2, trip.current)

        trip.update(at("08:26"), home)
        assertNull(trip.current)
    }

    @Test
    @ExpectedToFail("#134")
    fun `waiting for the bus`() {
        val followed = journeyLeavingIn(3.minutes).copy(tracked = alarmDueIn(3.minutes))
        val stops = bus73Route.map {
            if (it.name == "Oxford Circus") it.copy(ids = listOf(followed.tracked!!.naptanId)) else it
        }
        val expectedAt = stops.drop(1).withIndex().associate { (index, stop) ->
            stop.ids.first() to alarmStart + 20.seconds + 115.seconds * index
        }

        val bus = busOnItsWay(followed, stops, expectedAt, alarmStart)!!

        assertEquals("British Library", stops.minBy { it.coordinates!!.straightLineMetresTo(bus.place) }.name)
        assertEquals(4, bus.stopsAway)
    }

    @Test
    @ExpectedToFail("#134")
    fun `not live yet`() {
        assertNull(busOnItsWay(journeyLeavingIn(85.minutes), bus73Route, expectedAt = emptyMap(), alarmStart))
    }

    @Test
    @ExpectedToFail("#136")
    fun `one stop before`() {
        val trip = startTrip(homeByBus, at("08:01"), routes)
        trip.update(at("08:09"), metresAlong(0))
        trip.update(at("08:13"), metresAlong(800))
        trip.update(at("08:15"), metresAlong(1_200))
        assertEquals(emptyList<Vibration>(), trip.vibrations)

        val getOff = listOf(Vibration(Moment.GetOff, "Oxford Circus"))
        trip.update(at("08:17"), metresAlong(1_600))
        assertEquals(getOff, trip.vibrations)
        trip.update(at("08:18"), metresAlong(1_800))
        trip.update(at("08:21"), metresAlong(1_950))
        assertEquals("once", getOff, trip.vibrations)
    }

    @Test
    @ExpectedToFail("#136")
    fun `on the Tube`() {
        val trip = startTrip(homeByTube, at("08:31"), routes)
        trip.update(at("08:39"), position = null)
        trip.update(at("08:41"), position = null)
        assertEquals(emptyList<Vibration>(), trip.vibrations)

        val getOff = listOf(Vibration(Moment.GetOff, "Oxford Circus"))
        trip.update(at("08:43"), position = null)
        assertEquals(getOff, trip.vibrations)
        trip.update(at("08:44"), position = null)
        assertEquals("once", getOff, trip.vibrations)
    }

    @Test
    @ExpectedToFail("#136")
    fun `changing to a bus`() {
        val onwards = bus73Route.drop(5)
        val change = way(
            at("08:30"), at("09:05"),
            walk(start, tubeStations.first().coordinates!!),
            victoriaLine(at("08:38"), at("08:44")),
            bus73(at("08:50"), at("09:05"), onwards),
        )
        val trip = startTrip(change, at("08:31"), routes)
        // Later than TfL planned it, with another line due sooner at the same stop.
        val otherBus = Departure(listOf("390"), "Victoria", emptyList(), at("08:50"), vehicleId = "LTZ1100", lineIds = listOf("390"))
        val bus = Departure(listOf("73"), "Victoria", emptyList(), at("08:54"), vehicleId = "LTZ1505", lineIds = listOf("73"))
        fun nextRides() = trip.vibrations.filter { it.moment == Moment.NextRide }
        trip.update(at("08:40"), position = null)
        trip.update(at("08:46"), metresAlong(2_000), listOf(otherBus, bus))
        trip.update(at("08:49"), metresAlong(2_000), listOf(otherBus, bus))
        assertEquals(emptyList<Vibration>(), nextRides())

        val coming = listOf(Vibration(Moment.NextRide, "73"))
        trip.update(at("08:52"), metresAlong(2_000), listOf(bus))
        assertEquals(coming, nextRides())
        trip.update(at("08:53"), metresAlong(2_000), listOf(bus))
        assertEquals("once", coming, nextRides())
    }
}
