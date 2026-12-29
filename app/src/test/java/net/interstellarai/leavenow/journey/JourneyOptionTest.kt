package net.interstellarai.leavenow.journey

import kotlinx.coroutines.runBlocking
import net.interstellarai.leavenow.settings.PaceProfile
import net.interstellarai.leavenow.stops.SavedStop
import net.interstellarai.leavenow.tfl.ArrivalDeparture
import net.interstellarai.leavenow.tfl.ChosenTime
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.Journey
import net.interstellarai.leavenow.tfl.JourneyLeg
import net.interstellarai.leavenow.tfl.JourneyLeg.Ride
import net.interstellarai.leavenow.tfl.JourneyLeg.Walk
import net.interstellarai.leavenow.tfl.Line
import net.interstellarai.leavenow.tfl.LineRoute
import net.interstellarai.leavenow.tfl.Stop
import net.interstellarai.leavenow.tfl.Timetable
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.fixture
import net.interstellarai.leavenow.tfl.tflJson
import net.interstellarai.leavenow.tfl.toDepartures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.datetime.DayOfWeek
import java.time.LocalDateTime
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class JourneyOptionTest {
    private val now = Instant.parse("2026-12-22T07:20:00Z")
    private val stop = Stop(listOf("490000129D"), "King's Cross")
    private val busService = JourneyLeg.Service(TransportMode.BUS, "73", "Outbound")

    /** The 73 that TfL chose, 12 minutes away. */
    private val ride = Ride(
        "73 bus to Victoria",
        departsAt = now + 12.minutes,
        scheduledDeparture = now + 12.minutes,
        arrivesAt = now + 30.minutes,
        from = stop,
        to = Stop(listOf("490000248Z"), "Victoria"),
        line = Line(TransportMode.BUS, "73", "73"),
        service = busService,
    )

    /** 525 m at 1.75 m/s is 300 s, so with the buffer the user needs 6 minutes. */
    private val journey = journey(walk("Walk to King's Cross", 525.0), ride)

    /** TfL's duration, which the user's own walk time replaces. */
    private fun walk(summary: String, metres: Double) = Walk(summary, metres, duration = 15.minutes)

    private fun journey(vararg legs: JourneyLeg) = Journey(now, now + 30.minutes, legs.toList())

    private fun bus(away: Duration, line: String = "73", direction: String? = "outbound") =
        Departure(listOf(line), "Victoria", emptyList(), now + away, direction = direction, lineIds = listOf(line))

    private fun live(departures: List<Departure>, routes: Map<String, List<LineRoute>> = emptyMap()) =
        LiveDepartures(departures, routes, now)

    private fun Journey.transit(
        vararg departures: Departure,
        savedStops: List<SavedStop> = emptyList(),
        pace: PaceProfile = PaceProfile.Brisk,
        routes: Map<String, List<LineRoute>> = emptyMap(),
    ) = judgedWith(
        briskSettings.copy(activeProfile = pace),
        savedStops,
        live(departures.toList(), routes),
    ) as JourneyOption.Transit

    private fun route(vararg stopIds: String) = LineRoute("", stopIds.map { Stop(listOf(it), "Name of $it") })

    @Test
    fun `an option's lines are those of every ride and of the earlier departures, once each`() {
        val victoria = Line(TransportMode.TUBE, "Victoria", "victoria")
        val later = ride.copy(line = victoria, service = null)
        val option = journey(walk("Walk to King's Cross", 525.0), ride, later).transit(
            bus(8.minutes),
            bus(9.minutes, line = "390"),
            // Too soon to catch.
            bus(1.minutes, line = "17"),
            routes = listOf("390", "17").associateWith { listOf(route("490000129D", "490000248Z")) },
        )

        assertEquals(listOf("73", "victoria", "390"), option.lines(now).map { it.id })
    }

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
        assertEquals(400, journey(walk("Walk", 700.0), ride).transit().walkSeconds)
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
    fun `a bus on another route is highlighted only when all its routes go on to the leg's last stop`() {
        val other = bus(7.minutes, line = "390")
        fun earlier(vararg routes: LineRoute) =
            journey.transit(other, routes = mapOf("390" to routes.toList())).earlier(now)
        val there = route("490000001A", "490000129D", "490000002B", "490000248Z")
        val back = route("490000248Y", "490000001B")

        assertEquals(listOf(other), earlier(there, back))
        assertEquals(emptyList<Departure>(), earlier(there, route("490000129D", "490000002B")))
        assertEquals(emptyList<Departure>(), earlier(route("490000248Z", "490000129D")))
        assertEquals(emptyList<Departure>(), earlier(back))
        assertEquals(emptyList<Departure>(), earlier())
        // Across the road, where TfL's next leg may not start.
        val sameName = LineRoute("", listOf(stop, Stop(listOf("490000248Y"), "Victoria")))
        assertEquals(emptyList<Departure>(), earlier(sameName))
    }

    @Test
    fun `only the routes of lines that could bring an earlier departure are looked up`() {
        val option = journey.transit(
            bus(7.minutes),
            bus(7.minutes, line = "390"),
            bus(5.minutes, line = "too soon"),
            bus(13.minutes, line = "too late"),
        )

        assertEquals(setOf("390"), option.linesToLookUp(now))
        assertEquals(setOf("mildmay"), overground.transit().linesToLookUp(now))
    }

    private val mildmayRoutes = mapOf("mildmay" to listOf(route("A", "B", "C"), route("C", "B", "A")))

    /** The Mildmay train that TfL chose, 12 minutes away, after a walk of 300 s with 60 s of buffer. */
    private val overground = journey(
        walk("Walk to B", 525.0),
        ride.copy(
            from = Stop(listOf("B"), "Name of B"),
            to = Stop(listOf("C"), "Name of C"),
            service = JourneyLeg.Service(TransportMode.OVERGROUND, "mildmay", "Outbound"),
        ),
    )

    private fun mildmay(away: Duration, to: String = "C", scheduled: Duration = 12.minutes) = Departure(
        listOf("Mildmay"), "Name of $to", emptyList(), now + away,
        scheduledTime = now + scheduled, destinationNaptanId = to, lineIds = listOf("mildmay"),
    )

    /** Tube, bus and DLR departures have no timetabled time, so there it cannot be told. */
    @Test
    fun `an Overground train that TfL chose is not an earlier departure, even when it now leaves a little early`() {
        val before = mildmay(10.minutes, scheduled = 10.minutes)
        val option = overground.transit(mildmay(11.minutes), before, routes = mildmayRoutes)

        assertEquals(listOf(before), option.earlier(now))
    }

    @Test
    fun `what is earlier than an Overground train that TfL chose follows its live time`() {
        fun earlier(tflsAway: Duration, other: Departure) =
            overground.transit(mildmay(tflsAway), other, routes = mildmayRoutes).earlier(now)
        val afterThePlan = mildmay(14.minutes, scheduled = 14.minutes)
        val beforeThePlan = mildmay(11.minutes, scheduled = 11.minutes)

        assertEquals(listOf(afterThePlan), earlier(tflsAway = 17.minutes, afterThePlan))
        assertEquals(emptyList<Departure>(), earlier(tflsAway = 9.minutes, beforeThePlan))
    }

    @Test
    fun `whether TfL's choice can still be caught follows its live time, not that of a train the other way`() {
        val later = now + 8.minutes
        fun catchable(vararg departures: Departure) =
            overground.transit(*departures, routes = mildmayRoutes).isTflChoiceCatchable(later)

        assertFalse(catchable())
        assertTrue(catchable(mildmay(15.minutes)))
        assertFalse(catchable(mildmay(15.minutes, to = "A")))
        assertFalse(catchable(mildmay(15.minutes, to = "A"), mildmay(12.minutes)))
    }

    @Test
    fun `the time to leave follows the live time of TfL's choice`() {
        fun leaveIn(vararg departures: Departure) =
            overground.transit(*departures, routes = mildmayRoutes).leaveAt - now

        assertEquals(6.minutes, leaveIn())
        assertEquals(9.minutes, leaveIn(mildmay(15.minutes)))
    }

    @Test
    fun `TfL's distance is used for the first walk, even to a stop saved with an exact walk time`() {
        val saved = SavedStop("490000129D", "Home", 51.5, -0.1, TransportMode.BUS, exactWalkSeconds = 240, 0)
        val far = journey(walk("Walk to King's Cross", 1500.0), ride)

        assertEquals(858, far.transit(savedStops = listOf(saved)).walkSeconds)
        assertEquals(903, far.transit(savedStops = listOf(saved.copy(entryOverheadSeconds = 45))).walkSeconds)
        val tube = saved.copy(mode = TransportMode.TUBE, entryOverheadSeconds = 45)
        assertEquals(858, far.transit(savedStops = listOf(tube)).walkSeconds)
    }

    @Test
    fun `without a first walk from TfL a saved stop brings its exact walk time, or else its own overhead`() {
        val saved = SavedStop("490000129D", "Home", 51.5, -0.1, TransportMode.BUS, exactWalkSeconds = 240, 45)

        assertEquals(240, journey(ride).transit(savedStops = listOf(saved)).walkSeconds)
        assertEquals(45, journey(ride).transit(savedStops = listOf(saved.copy(exactWalkSeconds = null))).walkSeconds)
    }

    @Test
    fun `a station saved under another ID counts for the Elizabeth line, but not for the Tube`() {
        val leg = recordedJourneys("journey-no-naptan-id").single()
        // 52 m from the station that the leg's platform is in.
        val saved =
            SavedStop("910GLIVST", "Work", 51.518, -0.0815, TransportMode.ELIZABETH_LINE, exactWalkSeconds = null, 200)
        assertEquals(200, leg.transit(savedStops = listOf(saved)).walkSeconds)
        assertEquals(0, leg.transit(savedStops = listOf(saved.copy(latitude = 51.52))).walkSeconds)

        val tubeRide = leg.firstRide!!.run { copy(service = service!!.copy(mode = TransportMode.TUBE)) }
        val savedTube = saved.copy(naptanId = "940GZZLULVT", mode = TransportMode.TUBE)
        assertEquals(90, journey(tubeRide).transit(savedStops = listOf(savedTube)).walkSeconds)
    }

    @Test
    fun `a slower user may miss TfL's choice, and still sees when it arrives`() {
        val far = journey(walk("Walk", 800.0), ride)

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
        val option = journey(walk("Walk to the park", 700.0)).judgedWith(briskSettings, emptyList(), null)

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
        ride.copy(from = from, to = to, service = JourneyLeg.Service(mode, line.lowercase(), "Inbound"))

    @Test
    fun `on the Northern line only trains by the right branch count`() {
        val departures = recordedDepartures("line-arrivals-hampstead-northern")
        val routes = mapOf("northern" to recordedRoutes("route-sequence-northern-inbound"))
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
        val routes = mapOf("dlr" to recordedRoutes("route-sequence-dlr-inbound"))
        val leg = train(
            TransportMode.DLR,
            "DLR",
            Stop(listOf("940GZZDLCAN"), "Canary Wharf"),
            Stop(listOf("940GZZDLBNK"), "Bank"),
        )
        fun to(destination: String?, id: String?) = Departure(
            listOf("DLR"), destination, emptyList(), now, direction = "inbound", destinationNaptanId = id,
            lineIds = listOf("dlr"),
        )

        assertTrue(leg.isServedBy(to("Bank", "940GZZDLBNK"), routes))
        assertFalse(leg.isServedBy(to("Stratford", "940GZZDLSTD"), routes))
        assertFalse(leg.isServedBy(to(null, null), routes))
        assertFalse(leg.isServedBy(to("Bank", "940GZZDLBNK"), routes = emptyMap()))
    }

    @Test
    fun `an Elizabeth line train counts from a station that TfL's leg names only by its platform`() {
        val leg = recordedJourneys("journey-no-naptan-id").single().firstRide!!
        val routes = mapOf("elizabeth" to recordedRoutes("route-sequence-elizabeth-inbound"))
        fun to(destination: String, id: String) = Departure(
            listOf("Elizabeth line"), destination, emptyList(), now, destinationNaptanId = id,
            lineIds = listOf("elizabeth"),
        )

        assertTrue(leg.isServedBy(to("Abbey Wood", "910GABWDXR"), routes))
        assertFalse(leg.isServedBy(to("Shenfield", "910GSHENFLD"), routes))
    }

    @Test
    fun `an Overground train counts under another ID for its destination, but not if it ends too soon`() {
        val departures = tflJson.decodeFromString<List<ArrivalDeparture>>(fixture("departures-highbury-mildmay"))
            .toDepartures("mildmay", "Mildmay")
        val leg = train(
            TransportMode.OVERGROUND,
            "Mildmay",
            Stop(listOf("910GHGHI"), "Highbury & Islington"),
            Stop(listOf("910GCLPHMJC"), "Clapham Junction"),
        )

        val routes = mapOf("mildmay" to recordedRoutes("route-sequence-mildmay-outbound"))
        val served = departures.filter { leg.isServedBy(it, routes) }

        assertEquals(setOf("Clapham Junction"), served.map { it.destination }.toSet())
        assertTrue(served.any { it.destinationNaptanId == "910GCLPHMJ1" })
        assertTrue(departures.any { it.destination == "West Hampstead" })
    }

    private val kingsCross = Stop(listOf("940GZZLUKSX"), "King's Cross St. Pancras")
    private val liverpoolStreet = Stop(listOf("940GZZLULVT"), "Liverpool Street")

    @Test
    fun `trains of another line that go where the leg does are highlighted, once its routes are known`() {
        val at = Instant.parse("2026-12-22T07:19:00Z")
        val leg = train(TransportMode.TUBE, "Hammersmith-City", kingsCross, liverpoolStreet)
            .copy(departsAt = at + 11.minutes)
        val departures = recordedDepartures("arrivals-tube").toTypedArray()
        val metropolitan = mapOf("metropolitan" to recordedRoutes("route-sequence-metropolitan"))

        val earlier = journey(leg).transit(*departures, routes = metropolitan).earlier(at)

        assertEquals(
            listOf("2026-12-22T07:21:57Z", "2026-12-22T07:22:57Z").map(Instant::parse),
            earlier.map { it.time },
        )
        assertEquals(setOf("Aldgate"), earlier.map { it.destination }.toSet())
        assertEquals(emptyList<Departure>(), journey(leg).transit(*departures).earlier(at))
    }

    private fun named(name: String) = Stop(listOf(name), name)

    private fun route(names: List<String>) = LineRoute("", names.map(::named))

    private fun tubeTo(destination: String, line: String) = Departure(
        listOf(line), destination, emptyList(), now, destinationNaptanId = destination,
        lineIds = listOf(line.lowercase()),
    )

    /** As seen live on 2026-12-24: TfL marks the eastbound trains `inbound`, but its inbound route is westbound. */
    @Test
    fun `a Circle line train goes round the way that ends at its destination, whatever its direction`() {
        val stops =
            listOf("Hammersmith", "Edgware Road", "Euston Square", "King's Cross", "Liverpool Street", "Tower Hill")
        val routes = mapOf(
            "circle" to listOf(route(stops + "Edgware Road"), route(listOf("Edgware Road") + stops.reversed())),
        )
        val circle = Departure(
            listOf("Circle"), "Edgware Road", emptyList(), now, direction = "inbound",
            destinationNaptanId = "Edgware Road", lineIds = listOf("circle"),
        )
        fun countsFor(name: String) =
            train(TransportMode.TUBE, "Circle", Stop(listOf("King's Cross"), "King's Cross"), Stop(listOf(name), name))
                .isServedBy(circle, routes)

        assertTrue(countsFor("Liverpool Street"))
        assertFalse(countsFor("Euston Square"))
    }

    @Test
    fun `at Edgware Road a Circle line train that may be finishing its circle does not count`() {
        val circle = listOf(
            "Edgware Road", "High Street Kensington", "King's Cross", "Edgware Road", "Royal Oak", "Hammersmith",
        )
        val routes = mapOf(
            "circle" to listOf(route(circle), route(circle.reversed())),
            "district" to listOf(route(listOf("Edgware Road", "High Street Kensington", "Wimbledon"))),
        )
        fun counts(departure: Departure, to: String) =
            train(TransportMode.TUBE, "District", named("Edgware Road"), named(to)).isServedBy(departure, routes)

        assertTrue(counts(tubeTo("Wimbledon", "District"), to = "High Street Kensington"))
        assertTrue(counts(tubeTo("Edgware Road", "Circle"), to = "High Street Kensington"))
        assertFalse(counts(tubeTo("Hammersmith", "Circle"), to = "High Street Kensington"))
        assertFalse(counts(tubeTo("Hammersmith", "Circle"), to = "Royal Oak"))
    }

    private val turnhamGreen = Stop(listOf("940GZZLUTNG"), "Turnham Green")
    private val hammersmith = Stop(listOf("940GZZLUHSD"), "Hammersmith")
    private val actonTown = Stop(listOf("940GZZLUACT"), "Acton Town")

    private fun countsAt(time: String, line: String, from: Stop, to: Stop, known: Boolean = true): Boolean {
        val stops = listOf(hammersmith, turnhamGreen, actonTown, named("Uxbridge"))
        val tfl = tflAnswering("timetable-piccadilly-hammersmith")
        val timetable = runBlocking { tfl.timetable("piccadilly", "A", "B") }
        return train(TransportMode.TUBE, line, from, to).isServedBy(
            tubeTo("Uxbridge", "Piccadilly").copy(time = Instant.parse(time)),
            mapOf("piccadilly" to listOf(LineRoute("", stops.reversed()), LineRoute("", stops))),
            if (known) mapOf("940GZZLUHSD" to timetable) else emptyMap(),
        )
    }

    @Test
    fun `a Piccadilly line train counts to Turnham Green only when the timetable leaves no doubt that it calls`() {
        // A Wednesday. Trains run past from 06:55 to 22:23, and TfL's last before that calls at 06:51.
        for (line in listOf("District", "Piccadilly")) {
            fun counts(time: String) = countsAt("2026-12-23T${time}Z", line, hammersmith, turnhamGreen)

            assertEquals(
                listOf(true, false, false, false, false, true),
                // At 06:53 it could be the one that runs past at 06:55, two minutes early.
                listOf("06:40:00", "06:53:00", "06:55:00", "12:00:00", "22:30:00", "22:36:00").map(::counts),
            )
        }
        assertFalse(countsAt("2026-12-23T06:40:00Z", "District", hammersmith, turnhamGreen, known = false))
        assertTrue(countsAt("2026-12-23T12:00:00Z", "District", hammersmith, actonTown, known = false))
    }

    @Test
    fun `a District line train counts to Turnham Green without the Piccadilly line's timetable`() {
        val routes = mapOf("district" to listOf(route(listOf("Hammersmith", "Turnham Green", "Richmond"))))

        assertTrue(
            train(TransportMode.TUBE, "District", hammersmith, turnhamGreen)
                .isServedBy(tubeTo("Richmond", "District"), routes),
        )
    }

    /** As TfL had it from Ealing Common, Monday to Thursday, on 2026-12-25. */
    @Test
    fun `a train that ends before Turnham Green does not stop the next one that calls there from counting`() {
        val ealingCommon = named("Ealing Common")
        val wednesday = setOf(DayOfWeek.WEDNESDAY)
        val timetable = Timetable(
            listOf(
                Timetable.Train(wednesday, leavesAtMinute = 5 * 60 + 49, mapOf("940GZZLUACT" to 5)),
                Timetable.Train(wednesday, leavesAtMinute = 5 * 60 + 53, mapOf("940GZZLUACT" to 3, "940GZZLUTNG" to 6)),
            ),
        )

        assertTrue(
            train(TransportMode.TUBE, "Piccadilly", ealingCommon, turnhamGreen).isServedBy(
                tubeTo("Hammersmith", "Piccadilly").copy(time = Instant.parse("2026-12-23T05:53:00Z")),
                mapOf("piccadilly" to listOf(LineRoute("", listOf(ealingCommon, actonTown, turnhamGreen, hammersmith)))),
                mapOf("Ealing Common" to timetable),
            ),
        )
    }

    @Test
    fun `which Piccadilly line trains call at Turnham Green follows the day, in London time`() {
        fun counts(at: String) = countsAt(at, "District", hammersmith, turnhamGreen)

        // Sunday trains call until 07:46.
        assertTrue(counts("2026-12-20T07:30:00Z"))
        assertFalse(counts("2026-12-21T07:30:00Z"))
        assertFalse(counts("2026-07-22T06:40:00Z"))
        // After midnight, on Friday's timetable, and on Sunday's, which has none by then.
        assertTrue(counts("2026-12-19T02:29:00Z"))
        assertFalse(counts("2026-12-21T02:29:00Z"))
    }

    @Test
    fun `from Turnham Green a Piccadilly line train counts only when it calls there`() {
        fun counts(time: String) = countsAt("2026-12-23T${time}Z", "District", turnhamGreen, actonTown)

        // Four minutes after Hammersmith.
        assertEquals(
            listOf(true, false, false, true),
            listOf("06:45:00", "12:00:00", "22:36:00", "22:40:00").map(::counts),
        )
    }

    /** In winter, when London's clock is at UTC. */
    private fun leaveAt(time: String) = ChosenTime(ChosenTime.Kind.LeaveAt, LocalDateTime.parse("2026-12-22T$time"))
    private fun arriveBy(time: String) = ChosenTime(ChosenTime.Kind.ArriveBy, LocalDateTime.parse("2026-12-22T$time"))
    private fun at(time: String) = Instant.parse("2026-12-22T$time:00Z")

    /** 6 minutes away with the buffer. */
    private fun optionFor(chosen: ChosenTime, departs: String, arrives: String): JourneyOption {
        val bus = ride.copy(departsAt = at(departs), scheduledDeparture = null, arrivesAt = at(arrives))
        return Journey(at(departs), at(arrives), listOf(walk("Walk", 525.0), bus))
            .judgedWith(briskSettings, emptyList(), live = null, chosen)
    }

    @Test
    fun `an option that must be left for before the chosen time to leave is marked`() {
        val chosen = leaveAt("18:30")
        fun marks(departs: String) = optionFor(chosen, departs, "19:00").marks(chosen, at("12:00"))

        assertEquals(listOf(Mark.CannotCatch), marks("18:35"))
        assertEquals(emptyList<Mark>(), marks("18:36"))
    }

    @Test
    fun `an option for an arrival time is marked once its time to leave has passed`() {
        val chosen = arriveBy("09:00")
        val option = optionFor(chosen, departs = "08:32", arrives = "08:55")

        assertEquals(emptyList<Mark>(), option.marks(chosen, at("08:26")))
        assertEquals(listOf(Mark.CannotMake), option.marks(chosen, at("08:28")))
    }

    @Test
    fun `an option that arrives after the chosen time is marked as late, whatever else is wrong with it`() {
        val chosen = arriveBy("09:00")
        fun marks(arrives: String, now: String) =
            optionFor(chosen, departs = "08:32", arrives).marks(chosen, at(now))

        assertEquals(emptyList<Mark>(), marks("09:00", now = "08:00"))
        assertEquals(listOf(Mark.Late), marks("09:01", now = "08:00"))
        assertEquals(listOf(Mark.CannotMake, Mark.Late), marks("09:01", now = "08:30"))
    }

    @Test
    fun `a journey that is only a walk is timed back from the arrival time at the user's pace, without buffer`() {
        val chosen = arriveBy("09:00")
        val settings = briskSettings.copy(
            metresPerSecond = briskSettings.metresPerSecond + (PaceProfile.Brisk to 1.45),
        )
        val walk = Journey(at("08:44"), at("08:59"), listOf(walk("Walk", 870.0)))
        val option = walk.judgedWith(settings, emptyList(), live = null, chosen)

        assertEquals(at("08:50"), option.leaveAt)
        assertEquals(emptyList<Mark>(), option.marks(chosen, at("08:50")))
        assertEquals(at("08:44"), walk.judgedWith(settings, emptyList(), live = null, leaveAt("08:44")).leaveAt)
    }

    /** A way by [lines], whose first ride leaves 6 minutes after [leaves]. */
    private fun way(leaves: String, arrives: String, vararg lines: String): JourneyOption {
        val rides = lines.map { line ->
            ride.copy(
                departsAt = at(leaves) + 6.minutes,
                scheduledDeparture = null,
                arrivesAt = at(arrives),
                line = Line(TransportMode.BUS, line, line),
            )
        }
        return Journey(at(leaves), at(arrives), listOf(walk("Walk", 525.0)) + rides)
            .judgedWith(briskSettings, emptyList(), live = null)
    }

    private fun List<JourneyOption>.linesAt(chosen: ChosenTime?, now: String) =
        waysAt(chosen, at(now)).map { it.takenLines.joinToString() }

    @Test
    fun `the best way for an arrival time is the last to leave of those in time, and then come the late ones`() {
        val ways = listOf(
            way("18:30", "19:10", "leaves last of all"),
            way("18:04", "18:55", "leaves earlier"),
            way("18:20", "19:05", "less late"),
            way("17:50", "18:40", "first to arrive"),
            way("18:24", "18:50", "best"),
        )

        assertEquals(
            listOf("best", "leaves earlier", "first to arrive", "less late", "leaves last of all"),
            ways.linesAt(arriveBy("19:00"), now = "17:00"),
        )
        // It is too late to leave for the others.
        assertEquals(listOf("leaves last of all"), ways.linesAt(arriveBy("19:00"), now = "18:25"))
    }

    @Test
    fun `without an arrival time the first to arrive is best, what leaves too soon comes last, and what is gone is not shown`() {
        val ways = listOf(
            way("18:20", "19:00", "slow"),
            way("18:00", "18:40", "gone"),
            way("18:10", "18:50", "leaves earlier"),
            way("18:15", "18:50", "best"),
        )

        assertEquals(listOf("best", "leaves earlier", "slow"), ways.linesAt(chosen = null, now = "18:05"))
        assertEquals(listOf("best", "leaves earlier", "slow", "gone"), ways.linesAt(leaveAt("18:05"), now = "12:00"))
        assertEquals("slow", ways.linesAt(leaveAt("18:16"), now = "12:00").first())
    }

    @Test
    fun `a walk that leaves now can always be made, and a cancelled first departure cannot`() {
        val onFoot = Journey(now, now + 40.minutes, listOf(walk("Walk", 4200.0)))
            .judgedWith(briskSettings, emptyList(), live = null)
        val timetabled = bus(12.minutes).copy(scheduledTime = now + 12.minutes)
        val expected = journey.transit(timetabled)
        val cancelled = journey.transit(timetabled.copy(status = Departure.Status.Cancelled))

        fun rides(byBus: JourneyOption) =
            listOf(onFoot, byBus).waysAt(chosen = null, now + 1.minutes).map { it.takenLines }
        assertEquals(listOf(listOf("73"), emptyList()), rides(expected))
        assertEquals(listOf(emptyList<String>()), rides(cancelled))
    }

    @Test
    fun `a walk for now arrives later the later the user leaves, and is no longer first once another way is sooner`() {
        val onFoot = Journey(at("12:00"), at("12:19"), listOf(walk("Walk", 1995.0)))
            .judgedWith(briskSettings, emptyList(), live = null)
        val ways = listOf(onFoot, way("12:08", "12:22", "victoria"))
        fun waysAt(time: String) = ways.waysAt(chosen = null, at(time)).map { it.takenLines to it.arrivesAt }

        val byTube = listOf("victoria") to at("12:22")
        assertEquals(listOf(emptyList<String>() to at("12:19"), byTube), waysAt("12:00"))
        assertEquals(listOf(byTube, emptyList<String>() to at("12:24")), waysAt("12:05"))
    }

    @Test
    fun `the first way is selected until the user chooses one, which stays selected until it is gone`() {
        val ways = listOf(way("18:10", "18:40", "victoria"), way("18:20", "18:50", "73"))
        val untouched = Screen.Results(Trip(to = Place.CurrentLocation), emptyList(), plannedAt = now)
        val chosen = untouched.copy(chosenLines = listOf("73"))
        fun Screen.Results.selectedAt(time: String) = selectedOf(ways.waysAt(chosen = null, at(time)))?.takenLines

        assertEquals(listOf("victoria"), untouched.selectedAt("18:00"))
        assertEquals(listOf("73"), untouched.selectedAt("18:15"))
        assertEquals(listOf("73"), chosen.selectedAt("18:00"))
        assertNull(chosen.selectedAt("18:21"))
    }

    @Test
    fun `journeys by the same lines in the same order are one way, which the next stands for once the first is gone`() {
        val first = way("18:10", "18:40", "victoria")
        val next = way("18:14", "18:44", "victoria")
        val ways = listOf(
            first,
            next,
            way("18:10", "18:50", "victoria", "jubilee"),
            way("18:10", "18:55", "jubilee", "victoria"),
        )

        assertEquals(
            listOf("victoria", "victoria, jubilee", "jubilee, victoria"),
            ways.linesAt(chosen = null, now = "18:00"),
        )
        assertEquals(first, ways.waysAt(chosen = null, at("18:10")).first())
        assertEquals(next, ways.waysAt(chosen = null, at("18:12")).first())
    }

    @Test
    fun `the next departures are those of the line after TfL's too, with how often they come`() {
        val buses = listOf(3.minutes, 12.minutes, 20.minutes, 29.minutes).map { bus(it) }
        val option = journey.transit(*buses.toTypedArray(), bus(25.minutes, line = "390"))

        assertEquals(buses.drop(1), option.departures(now))
        assertEquals(9, option.everyMinutes(now))
        assertNull(journey.transit(*buses.take(2).toTypedArray()).everyMinutes(now))
        assertEquals(listOf(30, 38, 47).map { now + it.minutes }, buses.drop(1).map { option.startingWith(it).arrivesAt })
        assertEquals(now + 23.minutes, option.alarmFor(buses.last(), now)?.leaveAt)
    }

    @Test
    fun `ways can be on foot, by bus only or by train only, and one that mixes them is only among all`() {
        val tube = ride.copy(line = Line(TransportMode.TUBE, "Victoria", "victoria"))
        fun by(vararg legs: JourneyLeg) = journey(*legs).judgedWith(briskSettings, emptyList(), live = null)
        val shownBy = mapOf(
            by(walk("Walk", 525.0)) to WayFilter.Walk,
            by(ride) to WayFilter.Bus,
            // National Rail has no line.
            by(tube, ride.copy(line = null)) to WayFilter.Train,
            by(tube, ride) to null,
        )
        for ((way, filter) in shownBy) {
            assertEquals(listOfNotNull(WayFilter.All, filter), WayFilter.entries.filter { it.shows(way) })
        }
    }

    @Test
    fun `a way goes on with its next departure once it is too late for TfL's, with every time later`() {
        val buses = listOf(12.minutes, 20.minutes, 29.minutes).map { bus(it) }
        val ways = listOf(journey.transit(*buses.toTypedArray()))

        assertEquals(ways, ways.waysAt(chosen = null, now + 6.minutes))
        val way = ways.waysAt(chosen = null, now + 7.minutes).single()
        assertEquals(now + 14.minutes to now + 38.minutes, way.leaveAt to way.arrivesAt)
        assertTrue(way.canLeave(chosen = null, now + 7.minutes))
        assertEquals(emptyList<JourneyOption>(), ways.waysAt(chosen = null, now + 24.minutes))
    }

    @Test
    fun `the routes and the timetable are looked up for later trains too`() {
        val stations = listOf(Stop(listOf("H"), "Hammersmith"), Stop(listOf(TURNHAM_GREEN), "Turnham Green"))
        val leg = ride.copy(
            from = stations[0], to = stations[1], line = Line(TransportMode.TUBE, "Piccadilly", PICCADILLY),
            scheduledDeparture = null, service = JourneyLeg.Service(TransportMode.TUBE, PICCADILLY, "Outbound"),
        )
        val option = journey(walk("Walk", 100.0), leg)
            .transit(bus(22.minutes, line = PICCADILLY), routes = mapOf(PICCADILLY to listOf(LineRoute("", stations))))

        assertEquals("H", option.timetableToLookUp(now))
    }
}
