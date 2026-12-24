package net.interstellarai.leavenow.journey

import net.interstellarai.leavenow.settings.PaceProfile
import net.interstellarai.leavenow.stops.SavedStop
import net.interstellarai.leavenow.tfl.ArrivalDeparture
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.Journey
import net.interstellarai.leavenow.tfl.JourneyLeg
import net.interstellarai.leavenow.tfl.JourneyLeg.Ride
import net.interstellarai.leavenow.tfl.JourneyLeg.Walk
import net.interstellarai.leavenow.tfl.Stop
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.fixture
import net.interstellarai.leavenow.tfl.tflJson
import net.interstellarai.leavenow.tfl.toDepartures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class JourneyOptionTest {
    private val now = Instant.parse("2026-12-22T07:20:00Z")
    private val stop = Stop(listOf("490000129D"), "King's Cross")
    private val busService = JourneyLeg.Service(TransportMode.BUS, "73", "73", "Outbound")

    /** The 73 that TfL chose, 12 minutes away. */
    private val ride = Ride(
        "73 bus to Victoria",
        departsAt = now + 12.minutes,
        scheduledDeparture = now + 12.minutes,
        arrivesAt = now + 30.minutes,
        from = stop,
        to = Stop(listOf("490000248Z"), "Victoria"),
        service = busService,
    )

    /** 525 m at 1.75 m/s is 300 s, so with the buffer the user needs 6 minutes. */
    private val journey = journey(Walk("Walk to King's Cross", 525.0), ride)

    private fun journey(vararg legs: JourneyLeg) = Journey(now, now + 30.minutes, legs.toList())

    private fun bus(away: Duration, line: String = "73", direction: String? = "outbound") =
        Departure(listOf(line), "Victoria", emptyList(), now + away, direction = direction)

    private fun live(vararg departures: Departure) = LiveDepartures(departures.toList(), emptyMap(), now)

    private fun Journey.transit(
        vararg departures: Departure,
        savedStops: List<SavedStop> = emptyList(),
        pace: PaceProfile = PaceProfile.Brisk,
    ) = judgedWith(briskSettings.copy(activeProfile = pace), savedStops, live(*departures)) as JourneyOption.Transit

    @Test
    fun `planning a trip lists the options with their legs and arrival times`() {
        val options = recordedJourneys("journey-coordinates").map { it.judgedWith(briskSettings, emptyList(), null) }

        assertEquals(
            listOf("2026-12-22T08:00:00Z", "2026-12-22T08:04:00Z", "2026-12-22T08:05:00Z").map(Instant::parse),
            options.map { it.arrivesAt },
        )
        assertEquals(
            listOf(
                listOf("Piccadilly line to South Kensington"),
                listOf("14 bus to South Kensington Station"),
                listOf("Piccadilly line to South Kensington"),
            ),
            options.map { option -> option.legs.map { it.summary } },
        )
        // 682 m at 1.75 m/s is 390 s, plus 90 s to get into a Tube station. TfL allows 15 minutes.
        assertEquals(480, options[0].walkSeconds)
        assertEquals(Instant.parse("2026-12-22T07:46:00Z") - 9.minutes, options[0].leaveAt)
    }

    @Test
    fun `brisk walker, 700 metres to a bus stop at 1,75 metres per second is shown as 400 seconds`() {
        assertEquals(400, journey(Walk("Walk", 700.0), ride).transit().walkSeconds)
    }

    @Test
    fun `TfL is too cautious, so the same route 7 minutes away is highlighted when 6 are needed`() {
        val earlier = bus(7.minutes)

        assertEquals(listOf(earlier), journey.transit(earlier, bus(12.minutes)).earlier(now))
    }

    @Test
    fun `only what is earlier than TfL's choice, catchable, and on the same route and side is highlighted`() {
        val catchable = bus(6.minutes)
        val unknownDirection = bus(8.minutes, direction = null)
        val option = journey.transit(
            unknownDirection,
            bus(6.minutes - 1.seconds),
            catchable,
            bus(13.minutes),
            bus(7.minutes, line = "390"),
            bus(7.minutes, direction = "inbound"),
            bus(7.minutes).copy(status = Departure.Status.NoEstimate),
        )

        assertEquals(listOf(catchable, unknownDirection), option.earlier(now))
    }

    @Test
    fun `TfL's own choice is not an earlier departure, even when it now leaves a little early`() {
        val chosen = bus(11.minutes).copy(scheduledTime = ride.scheduledDeparture)

        assertEquals(emptyList<Departure>(), journey.transit(chosen).earlier(now))
    }

    @Test
    fun `a saved boarding stop brings its exact walk time, or else its own overhead`() {
        val saved = SavedStop("490000129D", "Home", 51.5, -0.1, TransportMode.BUS, exactWalkSeconds = 200, 45)

        assertEquals(200, journey.transit(savedStops = listOf(saved)).walkSeconds)
        assertEquals(345, journey.transit(savedStops = listOf(saved.copy(exactWalkSeconds = null))).walkSeconds)
        assertEquals(300, journey.transit(savedStops = listOf(saved.copy(mode = TransportMode.TUBE))).walkSeconds)
    }

    @Test
    fun `a slower user may miss TfL's choice, and still sees when it arrives`() {
        val far = journey(Walk("Walk", 800.0), ride)

        assertTrue(far.transit().isTflChoiceCatchable(now))
        val slower = far.transit(pace = PaceProfile.Leisurely)
        assertFalse(slower.isTflChoiceCatchable(now))
        assertEquals(now + 30.minutes, slower.arrivesAt)
    }

    @Test
    fun `without a first walk only the way into the station counts`() {
        val option = recordedJourneys("journey-stop-to-stop").first().judgedWith(briskSettings, emptyList(), null)

        assertEquals(90, option.walkSeconds)
        assertFalse((option as JourneyOption.Transit).startsWithWalk)
    }

    @Test
    fun `walking all the way takes the user's time from TfL's start, without a buffer`() {
        val option = journey(Walk("Walk to the park", 700.0)).judgedWith(briskSettings, emptyList(), null)

        assertEquals(now to now + 400.seconds, option.leaveAt to option.arrivesAt)
    }

    @Test
    fun `an alarm on an earlier departure goes off when the walk and buffer still fit`() {
        val earlier = bus(7.minutes)
        val option = journey.transit(earlier)

        val alarm = option.alarmFor(earlier, now + 20.seconds)
        assertEquals(now + 1.minutes, alarm?.leaveAt)
        assertEquals("490000129D" to TransportMode.BUS, alarm?.naptanId to alarm?.mode)
        assertEquals(20.seconds, alarm?.predictionAge(now + 20.seconds))

        assertNull(option.alarmFor(earlier, now + 61.seconds))
    }

    private fun train(mode: TransportMode, line: String, from: Stop, to: Stop) =
        ride.copy(from = from, to = to, service = JourneyLeg.Service(mode, line.lowercase(), line, "Inbound"))

    @Test
    fun `on the Northern line only trains by the right branch count`() {
        val departures = recordedDepartures("line-arrivals-hampstead-northern")
        val routes = recordedRoutes("route-sequence-northern-inbound")
        val hampstead = Stop(listOf("940GZZLUHTD"), "Hampstead")
        fun destinationsTo(stop: Stop) = departures
            .filter { train(TransportMode.TUBE, "Northern", hampstead, stop).isServedBy(it, routes) }
            .map { it.destination }.toSet()

        assertEquals(setOf("Kennington via CX"), destinationsTo(Stop(listOf("940GZZLUCHX"), "Charing Cross")))
        assertEquals(setOf("Morden via Bank"), destinationsTo(Stop(listOf("940GZZLUBNK"), "Bank")))
        assertEquals(
            setOf("Kennington via CX", "Morden via Bank"),
            destinationsTo(Stop(listOf("940GZZLUCTN"), "Camden Town")),
        )
    }

    @Test
    fun `DLR trains with one direction and different destinations are told apart`() {
        val routes = recordedRoutes("route-sequence-dlr-inbound")
        val leg = train(
            TransportMode.DLR,
            "DLR",
            Stop(listOf("940GZZDLCAN"), "Canary Wharf"),
            Stop(listOf("940GZZDLBNK"), "Bank"),
        )
        fun to(destination: String?, id: String?) = Departure(
            listOf("DLR"), destination, emptyList(), now, direction = "inbound", destinationNaptanId = id,
        )

        assertTrue(leg.isServedBy(to("Bank", "940GZZDLBNK"), routes))
        assertFalse(leg.isServedBy(to("Stratford", "940GZZDLSTD"), routes))
        assertFalse(leg.isServedBy(to(null, null), routes))
        assertFalse(leg.isServedBy(to("Bank", "940GZZDLBNK"), routes = emptyList()))
    }

    @Test
    fun `an Elizabeth line train counts from a station that TfL's leg names only by its platform`() {
        val leg = recordedJourneys("journey-no-naptan-id").single().firstRide!!
        val routes = recordedRoutes("route-sequence-elizabeth-inbound")
        fun to(destination: String, id: String) =
            Departure(listOf("Elizabeth line"), destination, emptyList(), now, destinationNaptanId = id)

        assertTrue(leg.isServedBy(to("Abbey Wood", "910GABWDXR"), routes))
        assertFalse(leg.isServedBy(to("Shenfield", "910GSHENFLD"), routes))
    }

    @Test
    fun `an Overground train counts under another ID for its destination, but not if it ends too soon`() {
        val departures = tflJson.decodeFromString<List<ArrivalDeparture>>(fixture("departures-highbury-mildmay"))
            .toDepartures("Mildmay")
        val leg = train(
            TransportMode.OVERGROUND,
            "Mildmay",
            Stop(listOf("910GHGHI"), "Highbury & Islington"),
            Stop(listOf("910GCLPHMJC"), "Clapham Junction"),
        )

        val served = departures.filter { leg.isServedBy(it, recordedRoutes("route-sequence-mildmay-outbound")) }

        assertEquals(setOf("Clapham Junction"), served.map { it.destination }.toSet())
        assertTrue(served.any { it.destinationNaptanId == "910GCLPHMJ1" })
        assertTrue(departures.any { it.destination == "West Hampstead" })
    }
}
