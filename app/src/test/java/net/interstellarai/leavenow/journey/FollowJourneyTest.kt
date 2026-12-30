package net.interstellarai.leavenow.journey

import net.interstellarai.leavenow.alarm.FollowedJourney
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.stops.EVERYWHERE_ELSE
import net.interstellarai.leavenow.stops.FixedPlace
import net.interstellarai.leavenow.stops.SavedPlace
import net.interstellarai.leavenow.tfl.ChosenTime
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.Journey
import net.interstellarai.leavenow.tfl.JourneyLeg
import net.interstellarai.leavenow.tfl.Line
import net.interstellarai.leavenow.tfl.LineRoute
import net.interstellarai.leavenow.tfl.Stop
import net.interstellarai.leavenow.tfl.TransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class FollowJourneyTest {
    private val now = Instant.parse("2026-12-22T07:20:00Z")
    private val home = SavedPlace(FixedPlace.HOME.id, "Home", "12 EXAMPLE ROAD", 51.5362, -0.1033)
    private val work = SavedPlace(FixedPlace.WORK.id, "Work", "34 SAMPLE STREET", 51.5140, -0.1390)

    private fun minutesToGetOut(
        from: Place,
        position: Coordinates? = null,
        places: List<SavedPlace>? = listOf(work, home),
        // Other than Home's 3, to tell where the journey starts.
        changed: Map<String, Int> = listOf(work.id, "1", EVERYWHERE_ELSE).associateWith { 10 },
    ): Int {
        val results = Screen.Results(Trip(from, to = Place.CurrentLocation), emptyList(), now, position = position)
        return JourneyState(savedPlaces = places, timesToGetOut = changed).minutesToGetOut(results)
    }

    /** From the current location, [degrees] north of Home. A ten thousandth is 11.1 metres. */
    private fun minutesNorthOfHome(degrees: Double) =
        minutesToGetOut(Place.CurrentLocation, Coordinates(home.latitude + degrees, home.longitude))

    @Test
    fun `the current location is at a saved place within 150 metres of it`() {
        assertEquals("40 m", 3, minutesNorthOfHome(0.00036))
        assertEquals("140 m", 3, minutesNorthOfHome(0.00126))
        assertEquals("160 m", 10, minutesNorthOfHome(0.00144))
        assertEquals("several kilometres", 10, minutesNorthOfHome(0.04))
    }

    @Test
    fun `the current location is at the nearer of two saved places`() {
        val cafe = SavedPlace("1", "Café", "56 MOCK LANE", home.latitude + 0.0010, home.longitude)
        fun minutes(north: Double) = minutesToGetOut(
            Place.CurrentLocation, Coordinates(home.latitude + north, home.longitude), listOf(cafe, home),
        )

        assertEquals(3, minutes(north = 0.0004))
        assertEquals(10, minutes(north = 0.0006))
    }

    @Test
    fun `a chosen start is a saved place only at its exact position`() {
        val position = home.toPlace().coordinates
        assertEquals(3, minutesToGetOut(home.toPlace()))
        assertEquals(3, minutesToGetOut(Place.Named("12 EXAMPLE ROAD", position)))
        assertEquals(10, minutesToGetOut(work.toPlace()))
        assertEquals(10, minutesToGetOut(Place.Named("Home", position.copy(latitude = position.latitude + 0.00036))))
        assertEquals("not read yet", 10, minutesToGetOut(home.toPlace(), places = null))
    }

    @Test
    fun `a chosen start is told by its name from a saved place at the same position`() {
        val neighbour = home.copy(id = "1", name = "Neighbour")
        for (places in listOf(listOf(home, neighbour), listOf(neighbour, home))) {
            assertEquals(3, minutesToGetOut(home.toPlace(), places = places))
            assertEquals(10, minutesToGetOut(neighbour.toPlace(), places = places))
        }
    }

    @Test
    fun `a changed time counts for its own start alone`() {
        val far = Coordinates(51.4613, -0.1157)
        fun minutes(changed: Map<String, Int>) =
            listOf(home.toPlace(), work.toPlace(), Place.CurrentLocation).map { minutesToGetOut(it, far, changed = changed) }

        assertEquals(listOf(3, 5, 3), minutes(mapOf(work.id to 5)))
        assertEquals(listOf(3, 3, 0), minutes(mapOf(EVERYWHERE_ELSE to 0)))
    }

    private val walk = JourneyLeg.Walk("Walk to King's Cross", 525.0, 15.minutes)
    private val stops = listOf(Stop(listOf("A"), "King's Cross"), Stop(listOf("B"), "Victoria"), Stop(listOf("C"), "Kent"))

    /** A walk of 5 minutes with 1 of buffer, the Mildmay in 12 minutes, and a train that TfL names no line of. */
    private fun byTrain(live: Departure.Status? = null): JourneyOption {
        val departsAt = now + 12.minutes
        val mildmay = JourneyLeg.Ride(
            "Mildmay line to Victoria", departsAt, departsAt, now + 20.minutes, stops[0], stops[1],
            Line(TransportMode.OVERGROUND, "Mildmay", "mildmay"),
            JourneyLeg.Service(TransportMode.OVERGROUND, "mildmay", null),
        )
        val train = JourneyLeg.Ride(
            "Southern to Kent", now + 25.minutes, null, now + 40.minutes, stops[1], stops[2], line = null, service = null,
        )
        val route = LineRoute("Mildmay", stops.take(2))
        val departures = listOfNotNull(live).map {
            Departure(
                listOf("Mildmay"), "Victoria", emptyList(), departsAt, it,
                scheduledTime = departsAt, destinationNaptanId = "B", lineIds = listOf("mildmay"),
            )
        }
        return Journey(now, now + 40.minutes, listOf(walk, mildmay, train))
            .judgedWith(briskSettings, LiveDepartures(departures, mapOf("mildmay" to listOf(route)), now))
    }

    /** To Work from the current location. */
    private fun results(chosen: ChosenTime? = null) =
        Screen.Results(Trip(to = work.toPlace()), emptyList(), now, chosen, position = Coordinates(51.4613, -0.1157))

    private fun JourneyOption.followed(at: Instant = now, chosen: ChosenTime? = null) =
        toFollow(results(chosen), "Work", 10.minutes, at)

    @Test
    fun `a way is followed with its times and its rides, one without a line by what TfL calls it`() {
        val followed = byTrain().followed()!!

        assertEquals(now + 6.minutes, followed.leaveAt)
        assertEquals(now + 40.minutes, followed.arrivesAt)
        assertEquals("Work", followed.destination)
        assertEquals(10.minutes, followed.leaveAt - followed.alarmAt)
        val rides = listOf(
            FollowedJourney.Ride("Mildmay", TransportMode.OVERGROUND, "mildmay"),
            FollowedJourney.Ride("Southern to Kent", null),
        )
        assertEquals(rides, followed.rides)
    }

    @Test
    fun `a trip by a way that leaves soon waits for its departures as planned`() {
        val trip = byTrain().toTrip("Work", work.toPlace().coordinates, startsAtUser = true, now)
        assertEquals(listOf(6, 12, 25).map { now + it.minutes }, trip.steps.map { it.startsAt })
        assertEquals(now + 40.minutes, trip.expectedArrival)
        assertEquals("to look them up", listOf(emptyList(), listOf("A"), listOf("B")), trip.steps.map { it.fromIds })
        assertEquals(listOf(emptyList(), listOf("B"), listOf("C")), trip.steps.map { it.toIds })
    }

    @Test
    fun `its steps lead from the door to the destination, and move with a late first ride`() {
        val followed = byTrain().followed()!!
        val steps = followed.stepsNow()

        assertEquals(listOf(null, "Mildmay", "Southern to Kent"), steps.map { it.ride?.name })
        assertEquals(listOf("King's Cross", "Victoria", "Kent"), steps.map { it.to })
        assertEquals(listOf(6, 12, 25).map { now + it.minutes }, steps.map { it.startsAt })
        assertEquals(now + 11.minutes, steps.first().endsAt)

        val late = followed.copy(leaveAt = followed.leaveAt + 4.minutes, arrivesAt = followed.arrivesAt + 4.minutes)
        assertEquals(listOf(10, 12, 29).map { now + it.minutes }, late.stepsNow().map { it.startsAt })
    }

    @Test
    fun `a way that cannot be left for any more, or whose first departure is cancelled, cannot be followed`() {
        assertNull(byTrain().followed(at = now + 6.minutes + 1.seconds))
        assertEquals(now + 6.minutes, byTrain(Departure.Status.Expected).followed()?.leaveAt)
        assertNull(byTrain(Departure.Status.Cancelled).followed())
    }

    private val walkOnly = Journey(now, now + 15.minutes, listOf(walk))

    @Test
    fun `a walk that leaves now leaves when it starts, however long a question held that up after the tap`() {
        val option = walkOnly.judgedWith(briskSettings, live = null)
        val start = now + 7.minutes
        val followed = option.followed(at = now + 2.minutes)!!.start(start)!!

        assertEquals(start, followed.leaveAt)
        assertEquals(start + option.walkSeconds.seconds, followed.arrivesAt)
        assertTrue(followed.isSounding)
        assertEquals(emptyList<FollowedJourney.Ride>(), followed.rides)
    }

    @Test
    fun `a walk for a chosen time is refused once that has passed`() {
        val chosen = ChosenTime(ChosenTime.Kind.LeaveAt, LocalDateTime.parse("2026-12-22T07:20"))
        val option = walkOnly.judgedWith(briskSettings, live = null, chosen)
        val followed = option.followed(chosen = chosen)!!

        assertNull(followed.start(now + 2.minutes))
        assertNull(option.followed(at = now + 2.minutes, chosen))
    }

    @Test
    fun `it keeps what it is for, to check it and to plan it again from where the user is then`() {
        val chosen = ChosenTime(ChosenTime.Kind.ArriveBy, LocalDateTime.parse("2026-12-22T09:05"))
        val followed = byTrain().followed(chosen = chosen)!!

        val goal = FollowedJourney.Goal(null, Coordinates(51.4613, -0.1157), work.toPlace().coordinates, chosen, 600)
        assertEquals(goal, followed.goal)
        assertEquals(now, followed.planned?.startsAt)
        val again = followed.tripAgain(now + 5.minutes)!!
        assertEquals(Trip(Place.CurrentLocation, work.toPlace(), again.time), again)
        assertEquals(chosen, again.time.toChosenTime())
    }

    @Test
    fun `a chosen time that has passed is planned again as soon as possible`() {
        for (kind in ChosenTime.Kind.entries) {
            val chosen = ChosenTime(kind, LocalDateTime.parse("2026-12-22T08:00"))
            val followed = byTrain().followed(chosen = chosen)!!

            assertEquals(chosen, followed.tripAgain(now)!!.time.toChosenTime())
            assertEquals("$kind", TimeForm(), followed.tripAgain(now + 1.hours)!!.time)
        }
    }

    @Test
    fun `one that arrives after the chosen time says so, and a check accepts that it is late`() {
        val chosen = ChosenTime(ChosenTime.Kind.ArriveBy, LocalDateTime.parse("2026-12-22T07:55"))
        val followed = byTrain().followed(chosen = chosen)!!
        assertEquals(chosen, followed.goal?.chosen)
        assertEquals(5, followed.minutesLate)
        val accepted = ChosenTime(ChosenTime.Kind.ArriveBy, LocalDateTime.parse("2026-12-22T08:10"))
        assertEquals(accepted, followed.goal?.judgedBy)
    }

    @Test
    fun `a sooner departure is followed with the whole trip, and its alarm can be moved`() {
        val planned = byTrain().legs.first() as JourneyLeg.Ride
        val sooner = Departure(
            listOf("Windrush"), "Victoria", emptyList(), now + 10.minutes,
            scheduledTime = now + 10.minutes, destinationNaptanId = "B", lineIds = listOf("windrush"),
        )
        val routes = mapOf("mildmay" to listOf(LineRoute("", stops.take(2))), "windrush" to listOf(LineRoute("", stops.take(2))))
        val option = Journey(now, now + 40.minutes, listOf(walk) + byTrain().legs)
            .judgedWith(briskSettings, LiveDepartures(listOf(sooner), routes, now))
        val followed = option.toFollow(results(), "Work", 3.minutes, now, sooner)!!.start(now)!!

        assertEquals(now + 4.minutes, followed.leaveAt)
        assertEquals(now + 1.minutes, followed.alarmAt)
        assertEquals(now + 2.minutes, followed.changeTimeToGetOut(-1, now).alarmAt)
        assertEquals(listOf("Windrush", "Southern to Kent"), followed.stepsNow().mapNotNull { it.ride?.name })
        assertEquals(now + 10.minutes, followed.stepsNow().first { it.ride != null }.startsAt)
        // To check it, TfL is asked for the way that it planned.
        assertEquals(planned.departsAt, followed.planned?.ride?.departsAt)
        assertEquals(listOf("mildmay", "Southern to Kent"), followed.takenLines)
        assertNull(option.toFollow(results(), "Work", 3.minutes, now + 5.minutes, sooner))
    }

    @Test
    fun `a departure after TfL's is followed with every time as much later, and its alarm before leaving`() {
        val later = Departure(
            listOf("Mildmay"), "Victoria", emptyList(), now + 28.minutes,
            scheduledTime = now + 28.minutes, destinationNaptanId = "B", lineIds = listOf("mildmay"),
        )
        val routes = mapOf("mildmay" to listOf(LineRoute("", stops.take(2))))
        val option = Journey(now, now + 40.minutes, listOf(walk) + byTrain().legs)
            .judgedWith(briskSettings, LiveDepartures(listOf(later), routes, now))
        val followed = option.toFollow(results(), "Work", 3.minutes, now, later)!!.start(now)!!

        assertEquals(now + 22.minutes, followed.leaveAt)
        assertEquals(now + 19.minutes, followed.alarmAt)
        assertEquals(now + 56.minutes, followed.arrivesAt)
        assertEquals(now + 28.minutes, followed.planned?.ride?.timetabledAt)
        assertEquals(now + 11.minutes, followed.planned?.startsAt)
        assertEquals(listOf(22, 28, 41).map { now + it.minutes }, followed.stepsNow().map { it.startsAt })
        assertEquals(followed.arrivesAt, followed.stepsNow().last().endsAt)
    }

    @Test
    fun `a later bus is followed as the ride that TfL is asked for again, and arrives when its row says`() {
        val ride = (byTrain().legs.first() as JourneyLeg.Ride).copy(
            scheduledDeparture = null, line = Line(TransportMode.BUS, "73", "73"),
            service = JourneyLeg.Service(TransportMode.BUS, "73", null),
        )
        val later = Departure(listOf("73"), "Victoria", emptyList(), now + 21.minutes, lineIds = listOf("73"))
        val option = Journey(now, now + 20.minutes, listOf(walk, ride))
            .judgedWith(briskSettings, LiveDepartures(listOf(later), emptyMap(), now)) as JourneyOption.Transit
        val followed = option.toFollow(results(), "Work", 3.minutes, now, later)!!

        assertEquals(FollowedJourney.PlannedRide(later.time, later.time), followed.planned?.ride)
        assertEquals(now + 29.minutes, followed.arrivesAt)
        assertEquals(option.startingWith(later).arrivesAt, followed.arrivesAt)
    }
}
