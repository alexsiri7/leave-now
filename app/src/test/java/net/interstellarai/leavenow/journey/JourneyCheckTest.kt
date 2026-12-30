package net.interstellarai.leavenow.journey

import net.interstellarai.leavenow.alarm.AlarmSession
import net.interstellarai.leavenow.alarm.Cause
import net.interstellarai.leavenow.alarm.Change
import net.interstellarai.leavenow.alarm.FollowedJourney
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.tfl.ChosenTime
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.Disruption
import net.interstellarai.leavenow.tfl.Journey
import net.interstellarai.leavenow.tfl.JourneyLeg
import net.interstellarai.leavenow.tfl.Line
import net.interstellarai.leavenow.tfl.LineRoute
import net.interstellarai.leavenow.tfl.Stop
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.TransportMode.BUS
import net.interstellarai.leavenow.tfl.TransportMode.OVERGROUND
import net.interstellarai.leavenow.tfl.TransportMode.TUBE
import net.interstellarai.leavenow.tfl.toLondonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** The scenarios of `openspec/specs/journey-following/spec.md` about checking, with their own times. */
class JourneyCheckTest {
    private val day = LocalDate.parse("2026-12-22")
    private fun at(time: String): Instant = day.atTime(LocalTime.parse(time)).toLondonInstant()

    private val by1900 = ChosenTime(ChosenTime.Kind.ArriveBy, day.atTime(19, 0))
    private val here = Coordinates(51.5, -0.1)
    private val work = Place.Named("Work", Coordinates(51.514, -0.139))
    private val alightAt = Stop(listOf("END"), "End")
    private fun stopOf(line: String) = Stop(listOf("STOP$line"), "Stop of $line")
    private fun modeOf(line: String) = if (line == "victoria") TUBE else if (line == "mildmay") OVERGROUND else BUS

    /** Six minutes on foot at the user's pace, also into a Tube station, and a minute of buffer. */
    private fun walk(mode: TransportMode) = JourneyLeg.Walk(
        "Walk", (360 - mode.defaultEntryOverheadSeconds) * briskSettings.activeMetresPerSecond, 9.minutes,
    )

    /** The walk and the buffer take 7 minutes, so that a bus at 18:11 is one to leave for at 18:04. */
    private fun way(line: String, leaveAt: String, arriveAt: String, timetabled: String? = null): Journey {
        val departsAt = at(leaveAt) + 7.minutes
        val mode = modeOf(line)
        val ride = JourneyLeg.Ride(
            line, departsAt, timetabled?.let(::at), at(arriveAt), stopOf(line), alightAt,
            Line(mode, line.replaceFirstChar(Char::uppercase), line), JourneyLeg.Service(mode, line, null),
        )
        return Journey(departsAt - 9.minutes, at(arriveAt), listOf(walk(mode), ride))
    }

    private fun live(line: String, time: String, vehicle: String = time, scheduled: String? = null) = Departure(
        listOf(line.replaceFirstChar(Char::uppercase)), "End", emptyList(), at(time), vehicleId = vehicle,
        scheduledTime = scheduled?.let(::at), destinationNaptanId = "END", lineIds = listOf(line),
    )

    private fun follow(way: Journey, now: String, chosen: ChosenTime? = null, minutesToGetOut: Int = 3, isPicked: Boolean = false): FollowedJourney {
        val option = way.judgedWith(briskSettings, live = null, chosen)
        val results = Screen.Results(
            Trip(to = work), listOf(way), at(now), chosen, position = here,
            chosenLines = way.takenLines, chosenLeaveAt = option.leaveAt.takeIf { isPicked },
        )
        return option.toFollow(results, "Work", minutesToGetOut.minutes, at(now))!!.start(at(now))!!
    }

    private val suspended = mapOf("victoria" to listOf(Disruption("Suspended", "No service.", stopsLine = true)))

    /** What TfL would answer. */
    private inner class Tfl(
        vararg val ways: Journey,
        val soonest: List<Journey> = ways.toList(),
        val disruptions: Map<String, List<Disruption>> = emptyMap(),
        val live: List<Departure> = emptyList(),
    )

    /** Gives [decide] what it asks for until it has decided. [meanwhile] happens during the check. */
    private fun FollowedJourney.checked(
        now: String,
        tfl: Tfl,
        meanwhile: FollowedJourney.() -> FollowedJourney = { this },
    ): FollowedJourney {
        var answers = Answers(briskSettings, tfl.ways.toList(), disruptions = tfl.disruptions)
        repeat(20) {
            val decision = decide(this, answers, at(now))
            answers = when (val missing = decision.missing) {
                null -> return meanwhile().checked(decision.found, at(now), at(now))
                Decision.Missing.Soonest -> answers.copy(soonest = tfl.soonest)
                is Decision.Missing.Live -> {
                    val departures = tfl.live.filter { missing.stop.naptanId == "STOP${it.lineIds.single()}" }
                    val routes = departures.flatMap { it.lineIds }.associateWith {
                        listOf(LineRoute(it, listOf(stopOf(it), alightAt)))
                    }
                    answers.copy(live = answers.live + (missing.stop to LiveDepartures(departures, routes, at(now))))
                }
            }
        }
        throw AssertionError("decide still asks for more after 20 answers")
    }

    private fun assertSilent(journey: FollowedJourney) = assertNull(journey.change)

    @Test
    fun `The live bus appears`() {
        val planned = way("73", "18:04", "18:40")
        val followed = follow(planned, "17:45").checked("17:50", Tfl(planned, live = listOf(live("73", "18:14"))))

        assertEquals(at("18:07"), followed.leaveAt)
        assertEquals(at("18:43"), followed.arrivesAt)
        assertEquals(at("18:04"), followed.alarmAt)
        assertNotNull(followed.tracked)
        assertSilent(followed)
    }

    @Test
    fun `Another way becomes faster`() {
        val bus = way("73", "18:10", "18:50")
        val followed = follow(bus, "17:32", by1900)
            .checked("17:40", Tfl(way("victoria", "18:30", "18:55"), bus))

        assertEquals(listOf("73"), followed.takenLines)
        assertEquals(at("18:10"), followed.leaveAt)
        assertSilent(followed)
    }

    @Test
    fun `The very bus that the user chose is kept, though another of the way is better`() {
        val early = way("73", "18:04", "18:36")
        val late = way("73", "18:24", "18:56")
        for (chosen in listOf(by1900, ChosenTime(ChosenTime.Kind.LeaveAt, day.atTime(18, 0)))) {
            for (picked in listOf(early, late)) {
                val followed = follow(picked, "17:32", chosen, isPicked = true).checked("17:40", Tfl(early, late))
                assertEquals(picked.judgedWith(briskSettings, null, chosen).leaveAt, followed.leaveAt)
                assertSilent(followed)
            }
        }
        // One that would make the user late gives way to the other.
        val held = follow(late, "17:32", by1900, isPicked = true)
            .checked("17:50", Tfl(early, late, live = listOf(live("73", "18:37"), live("73", "18:11"))))
        assertEquals(at("18:04"), held.leaveAt)
    }

    @Test
    fun `One that was late from the start is kept until it is much later`() {
        val inTime = way("73", "18:04", "18:36")
        val late = way("73", "18:34", "19:06")
        val followed = follow(late, "17:32", by1900, isPicked = true)
        val checked = followed.checked("17:40", Tfl(inTime, late, live = listOf(live("73", "18:44"))))
        assertEquals(at("18:37"), checked.leaveAt)
        assertEquals(9, checked.minutesLate)
        assertSilent(checked)
    }

    @Test
    fun `The line is suspended, Tube to bus`() {
        val tube = way("victoria", "18:24", "18:50")
        val followed = follow(tube, "17:00", by1900)
            .checked("17:32", Tfl(tube, way("73", "18:04", "18:55"), way("14", "17:50", "18:45"), disruptions = suspended))

        assertEquals(listOf("73"), followed.takenLines)
        assertEquals(at("18:04"), followed.leaveAt)
        assertEquals(at("18:01"), followed.alarmAt)
        assertFalse(followed.isLate)
        val cause = Cause(Cause.Kind.Stopped, "Victoria", "Suspended")
        assertEquals(Change(Change.Kind.TakeOther, cause, leaveAtBefore = at("18:24")), followed.change)
    }

    @Test
    fun `A little more time`() {
        val followed = follow(way("73", "18:24", "18:50"), "17:32")
            .checked("17:40", Tfl(way("73", "18:28", "18:54")))

        assertEquals(at("18:28"), followed.leaveAt)
        assertEquals(at("18:25"), followed.alarmAt)
        assertSilent(followed)
    }

    @Test
    fun `Too late to arrive in time`() {
        val followed = follow(way("victoria", "18:24", "18:50"), "17:32", by1900)
            .checked("18:00", Tfl(soonest = listOf(way("14", "18:01", "19:20"), way("73", "18:00", "19:08"))))

        assertEquals(listOf("73"), followed.takenLines)
        assertEquals(at("18:00"), followed.leaveAt)
        assertEquals(8, followed.minutesLate)
        assertEquals(Change.Kind.TakeOther, followed.change?.kind)
        assertEquals(Cause.Kind.NotPlanned, followed.change?.cause?.kind)
        assertTrue(followed.isSounding)
    }

    @Test
    fun `No way left, and the app goes on checking until the same way is back`() {
        val tube = way("victoria", "18:24", "18:50")
        val followed = follow(tube, "17:32", by1900)
        val lost = followed.checked("17:40", Tfl(tube, disruptions = suspended))

        assertTrue(lost.noWay)
        assertEquals(Change.Kind.NoWay, lost.change?.kind)
        assertEquals("the alarm still sounds", followed.alarmAt, lost.soundsAt)
        assertEquals(at("17:45"), lost.nextCheckAt(at("17:41")))
        val again = lost.checked("17:45", Tfl(tube, disruptions = suspended))
        assertEquals("told once", lost.change, again.change)

        val back = again.checked("17:50", Tfl(tube))
        assertFalse(back.noWay)
        assertSilent(back)
    }

    @Test
    fun `a followed way that can no longer be caught is told as missed, with another if there is one`() {
        val followed = follow(way("73", "18:04", "18:40"), "17:32")
        val gone = way("73", "17:50", "18:26")
        val missed = Cause(Cause.Kind.Missed, "73")

        val lost = followed.checked("17:55", Tfl(gone))
        assertTrue(lost.noWay)
        assertEquals(Change.Kind.NoWay to missed, lost.change?.kind to lost.change?.cause)

        val other = followed.checked("17:55", Tfl(gone, way("14", "18:00", "18:50")))
        assertEquals(listOf("14"), other.takenLines)
        assertEquals(Change.Kind.TakeOther to missed, other.change?.kind to other.change?.cause)
    }

    @Test
    fun `the lines at night, whose service is closed until morning, still count`() {
        val tube = way("victoria", "18:24", "18:50")
        val closed = mapOf("victoria" to listOf(Disruption("Service Closed", "Will resume later this morning.")))
        val followed = follow(tube, "17:32").checked("17:40", Tfl(tube, way("73", "18:10", "18:50"), disruptions = closed))

        assertEquals(listOf("victoria"), followed.takenLines)
    }

    @Test
    fun `a way that TfL no longer plans gives way to another, and one that arrives late to one in time`() {
        val bus = way("73", "18:04", "18:55")
        val gone = follow(way("victoria", "18:24", "18:50"), "17:32", by1900).checked("17:40", Tfl(bus))
        assertEquals(listOf("73") to Cause.Kind.NotPlanned, gone.takenLines to gone.change?.cause?.kind)

        val late = follow(way("14", "18:10", "18:55"), "17:32", by1900)
            .checked("17:50", Tfl(way("14", "18:10", "18:55"), bus, live = listOf(live("14", "18:25"), live("73", "18:11"))))
        assertEquals(listOf("73") to Cause.Kind.Late, late.takenLines to late.change?.cause?.kind)
    }

    @Test
    fun `a live bus far from the plan is another bus, and the planned time stands`() {
        val planned = way("73", "18:10", "18:50")
        for (time in listOf("17:47", "18:11", "18:35")) {
            val followed = follow(planned, "17:32").checked("17:35", Tfl(planned, live = listOf(live("73", time))))
            assertEquals(time, at("18:10"), followed.leaveAt)
            assertNull(time, followed.tracked)
        }
    }

    @Test
    fun `a train is told by its timetabled time, however late, and one that is cancelled is not taken`() {
        val train = way("mildmay", "18:04", "18:40", timetabled = "18:11")
        val followed = follow(train, "17:32")
        val next = live("mildmay", "18:19", scheduled = "18:19")

        val late = followed.checked("17:40", Tfl(train, live = listOf(live("mildmay", "18:25", scheduled = "18:11"), next)))
        assertEquals(at("18:18"), late.leaveAt)
        assertEquals("not listed", at("18:04"), followed.checked("17:40", Tfl(train, live = listOf(next))).leaveAt)

        val cancelled = live("mildmay", "18:11", scheduled = "18:11").copy(status = Departure.Status.Cancelled)
        val other = followed.checked("17:40", Tfl(train, way("73", "18:00", "18:50"), live = listOf(cancelled)))
        assertEquals(listOf("73") to Cause.Kind.Dropped, other.takenLines to other.change?.cause?.kind)
    }

    private val bus = way("73", "18:10", "18:50", timetabled = "18:15")

    /** The bus at 18:17 that is followed live is gone from the live ones, which show [others]. */
    private fun dropped(chosen: ChosenTime? = null, vararg others: Departure): FollowedJourney {
        val followed = follow(bus, "17:50", chosen).checked("17:55", Tfl(bus, live = listOf(live("73", "18:17", "A"))))
        assertEquals("A", followed.tracked?.followed?.departure?.vehicleId)
        return followed.refreshed(others.toList(), at("17:57")).refreshed(others.toList(), at("17:59"))
    }

    @Test
    fun `when the bus drops, the next one is followed, however much later`() {
        val next = live("73", "18:32", "B")
        val dropped = dropped(others = arrayOf(next))
        assertSilent(dropped)
        assertTrue("checked at once", dropped.nextCheckAt(at("17:59"))!! <= at("17:59"))

        val moved = dropped.checked("17:59", Tfl(bus, live = listOf(next)))
        assertEquals(next, moved.tracked?.followed?.departure)
        assertEquals(at("18:25"), moved.leaveAt)
        assertSilent(moved)
        assertEquals("not again", at("18:04"), moved.copy(tracked = null).nextCheckAt(at("17:59")))
    }

    @Test
    fun `a bus that dropped is not taken again because TfL still plans it`() {
        val earlier = way("73", "18:00", "18:40", timetabled = "18:05")
        val moved = dropped(by1900).checked("17:59", Tfl(earlier, bus))
        assertEquals(at("18:00"), moved.leaveAt)
        assertEquals(Change.Kind.LeaveEarlier to Cause.Kind.Dropped, moved.change?.kind to moved.change?.cause?.kind)

        assertEquals(at("18:00"), moved.checked("17:59", Tfl(earlier, bus)).leaveAt)
        assertEquals("it is back", at("18:10"), moved.checked("17:59", Tfl(bus, live = listOf(live("73", "18:17")))).leaveAt)
    }

    /** The bus at 18:32, that came in place of the one that dropped, is gone too, after a check at 17:59. */
    private fun droppedTwice(tfl: Tfl): FollowedJourney {
        val next = live("73", "18:32", "B")
        val moved = dropped(others = arrayOf(next)).checked("17:59", Tfl(*tfl.ways, live = listOf(next)))
        assertEquals(next, moved.tracked?.followed?.departure)
        return moved.refreshed(emptyList(), at("18:01")).refreshed(emptyList(), at("18:03"))
    }

    @Test
    fun `when the next bus drops too, that is checked at once, and it is not taken again either`() {
        val second = way("73", "18:24", "19:04", timetabled = "18:30")
        for (tfl in listOf(Tfl(bus), Tfl(bus, second), Tfl(second, bus))) {
            val dropped = droppedTwice(tfl)
            assertTrue("checked at once", dropped.nextCheckAt(at("18:03"))!! <= at("18:03"))

            val checked = dropped.checked("18:03", tfl)
            assertTrue(checked.noWay)
            assertEquals(Cause.Kind.Dropped, checked.change?.cause?.kind)
            assertEquals("once", at("18:08"), checked.nextCheckAt(at("18:03")))

            val third = live("73", "18:47", "C")
            assertEquals(at("18:40"), checked.checked("18:08", Tfl(*tfl.ways, live = listOf(third))).leaveAt)
        }
        assertTrue("planned only since", droppedTwice(Tfl(bus)).checked("18:03", Tfl(bus, second)).noWay)
    }

    @Test
    fun `a bus that dropped is not taken either when TfL first plans it in a later check`() {
        val second = way("73", "18:24", "19:04", timetabled = "18:30")
        // Now as close to the second bus as its own ride could be.
        val delayed = way("73", "18:16", "18:56", timetabled = "18:15")
        for (first in listOf(bus, delayed)) {
            val lost = droppedTwice(Tfl(bus)).checked("18:03", Tfl(first))
            assertTrue(lost.noWay)

            val checked = lost.checked("18:08", Tfl(first, second))
            assertTrue(checked.noWay)
            assertEquals("still told", lost.change, checked.change)
        }

        val tube = way("victoria", "18:20", "18:58")
        val byTube = droppedTwice(Tfl(bus)).checked("18:03", Tfl(bus, tube)).checked("18:08", Tfl(delayed, tube))
        assertEquals(listOf("victoria"), byTube.takenLines)
        assertTrue("after another way", byTube.checked("18:12", Tfl(delayed, second, tube, disruptions = suspended)).noWay)
    }

    @Test
    fun `after the next bus drops too, a later one that is only planned is taken`() {
        val third = way("73", "18:34", "19:14", timetabled = "18:40")
        val moved = droppedTwice(Tfl(bus)).checked("18:03", Tfl(bus, third))
        assertFalse(moved.noWay)
        assertEquals(at("18:34"), moved.leaveAt)

        val early = way("73", "18:30", "19:10", timetabled = "18:40")
        assertEquals("also once it is close to the second", at("18:30"), moved.checked("18:08", Tfl(bus, early)).leaveAt)
    }

    @Test
    fun `a bus that comes back later and drops again does not rule out the one after it`() {
        fun FollowedJourney.comesBack() = refreshed(listOf(live("73", "18:22", "A")), at("18:00"))
        val next = way("73", "18:17", "18:57", timetabled = "18:25")
        val after = dropped().checked("17:59", Tfl(bus)).comesBack()
        val during = dropped().checked("17:59", Tfl(bus)) { comesBack() }
        for (back in listOf(after, during)) {
            val again = back.refreshed(emptyList(), at("18:01")).refreshed(emptyList(), at("18:02"))
            assertEquals(at("18:17"), again.checked("18:02", Tfl(bus, next)).leaveAt)
        }
    }

    @Test
    fun `a train that comes back and drops again is checked at once again`() {
        val train = way("mildmay", "18:10", "18:50", timetabled = "18:17")
        val listed = live("mildmay", "18:17", scheduled = "18:17")
        val followed = follow(train, "17:50").checked("17:55", Tfl(train, live = listOf(listed)))
        fun FollowedJourney.dropped(at: String) = refreshed(emptyList(), at(at)).refreshed(emptyList(), at(at))

        val lost = followed.dropped("17:59")
        val checked = lost.checked("17:59", Tfl(train))
        assertEquals("answered", at("18:04"), checked.nextCheckAt(at("17:59")))
        val stillGone = checked.refreshed(emptyList(), at("18:00"))
        assertEquals("still answered", at("18:04"), stillGone.nextCheckAt(at("18:00")))

        val back = mapOf(
            "in a refresh" to checked.refreshed(listOf(listed), at("18:00")),
            "in a check" to checked.checked("18:00", Tfl(train, live = listOf(listed))),
            "during a check" to lost.checked("17:59", Tfl(train)) { refreshed(listOf(listed), at("18:00")) },
        )
        for ((how, train) in back) {
            assertTrue(how, train.dropped("18:02").nextCheckAt(at("18:02"))!! <= at("18:02"))
        }
    }

    @Test
    fun `a train that drops is not taken again after TfL planned only a later one, which can be`() {
        val train = way("mildmay", "18:10", "18:50", timetabled = "18:17")
        val later = way("mildmay", "18:25", "19:05", timetabled = "18:32")
        val live = listOf(live("mildmay", "18:17", scheduled = "18:17"))
        val followed = follow(train, "17:50").checked("17:52", Tfl(train, live = live)).checked("17:57", Tfl(later, live = live))
        assertEquals(at("18:10"), followed.leaveAt)

        val dropped = followed.refreshed(emptyList(), at("17:58")).refreshed(emptyList(), at("17:59"))
        assertEquals(at("18:25"), dropped.checked("17:59", Tfl(train, later)).leaveAt)
    }

    @Test
    fun `when a bus drops, one of another line that is timetabled for the same minute is taken`() {
        val other = way("14", "18:09", "18:55", timetabled = "18:15")
        val moved = dropped().checked("17:59", Tfl(bus, other))
        assertEquals(listOf("14") to at("18:09"), moved.takenLines to moved.leaveAt)
    }

    @Test
    fun `a bus that dropped does not rule out one of its line from another stop`() {
        val second = way("73", "18:24", "19:04", timetabled = "18:30")
        val elsewhere = second.copy(
            legs = second.legs.map { if (it is JourneyLeg.Ride) it.copy(from = Stop(listOf("OTHER"), "Other stop")) else it },
        )
        val moved = droppedTwice(Tfl(bus)).checked("18:03", Tfl(bus, elsewhere))
        assertFalse(moved.noWay)
        assertEquals(at("18:24"), moved.leaveAt)
    }

    @Test
    fun `a bus that dropped is not taken when TfL plans it for the same minute as a ride of another line`() {
        val second = way("73", "18:24", "19:04", timetabled = "18:30")

        val tube = way("victoria", "18:23", "18:58", timetabled = "18:30")
        val byTube = droppedTwice(Tfl(bus)).checked("18:03", Tfl(bus, tube))
        assertEquals(listOf("victoria"), byTube.takenLines)
        assertTrue("the followed one", byTube.checked("18:08", Tfl(bus, second, tube, disruptions = suspended)).noWay)

        val other = way("14", "18:23", "19:03", timetabled = "18:30")
        val byOther = droppedTwice(Tfl(bus)).checked("18:03", Tfl(bus, other, live = listOf(live("14", "18:30", "D"))))
        assertEquals("D", byOther.tracked?.followed?.departure?.vehicleId)
        val lost = byOther.refreshed(emptyList(), at("18:05")).refreshed(emptyList(), at("18:06"))
        assertTrue("one that dropped too", lost.checked("18:06", Tfl(second, other)).noWay)
    }

    @Test
    fun `leaving later without an alert, then earlier, is measured from the later time`() {
        val later = follow(way("73", "18:24", "18:50"), "17:32").checked("17:40", Tfl(way("73", "18:28", "18:54")))
        assertSilent(later)

        val earlier = later.checked("17:45", Tfl(way("73", "18:25", "18:51")))
        assertEquals(Change.Kind.LeaveEarlier to at("18:28"), earlier.change?.run { kind to leaveAtBefore })
    }

    @Test
    fun `a refresh during the check is not lost`() {
        val planned = way("73", "18:10", "18:50")
        val tfl = Tfl(planned, live = listOf(live("73", "18:18", "A")))
        val followed = follow(planned, "17:50").checked("17:55", tfl)
        val answers = Answers(briskSettings, emptyList(), listOf(planned), disruptions = emptyMap())
        val found = decide(followed, answers, at("18:00")).found

        val refreshed = followed.refreshed(listOf(live("73", "18:20", "A")), at("18:00"))
        assertEquals(at("18:13"), refreshed.checked(found, at("18:00"), at("18:00")).leaveAt)
    }

    @Test
    fun `a live bus is not left for a later one that is only planned`() {
        val later = way("73", "18:20", "18:58")
        val planned = way("73", "18:10", "18:48")
        val followed = follow(planned, "17:50", by1900).checked("17:55", Tfl(planned, live = listOf(live("73", "18:17"))))
        assertEquals(at("18:10"), followed.checked("18:00", Tfl(later, planned)).leaveAt)
    }

    @Test
    fun `a live bus that makes the user late is not taken to be in time because TfL now plans only the next one`() {
        val bus = way("73", "18:04", "18:40")
        val followed = follow(bus, "17:30", by1900).checked("17:35", Tfl(bus, live = listOf(live("73", "18:14"))))
            .refreshed(listOf(live("73", "18:40", vehicle = "18:14")), at("17:40"))
            .checked("17:41", Tfl(way("73", "18:20", "18:56")))

        assertTrue(followed.isLate)
        assertEquals(Change.Kind.ArriveLate, followed.change?.kind)
    }

    @Test
    fun `leaving 1 minute earlier three times alerts once, at the third`() {
        var followed = follow(way("73", "18:24", "18:50"), "17:32")
        val changes = listOf("18:23", "18:22", "18:21", "18:20").mapIndexed { index, leaveAt ->
            followed = followed.checked("17:4$index", Tfl(way("73", leaveAt, "18:50")))
            followed.change
        }
        assertEquals(listOf(null, null, Change.Kind.LeaveEarlier, Change.Kind.LeaveEarlier), changes.map { it?.kind })
        assertEquals(changes[2], changes[3])
        assertEquals(at("18:24"), changes[2]?.leaveAtBefore)
    }

    @Test
    fun `with every way late, a walk that leaves now counts too`() {
        val metres = 60 * 60 * briskSettings.activeMetresPerSecond
        val walkAll = Journey(at("18:10"), at("19:20"), listOf(JourneyLeg.Walk("Walk", metres, 70.minutes)))
        val tube = way("victoria", "18:24", "18:50")
        val followed = follow(tube, "17:32", by1900)
            .checked("18:10", Tfl(tube, soonest = listOf(walkAll), disruptions = suspended))

        assertFalse(followed.noWay)
        assertEquals(emptyList<FollowedJourney.Ride>(), followed.rides)
        assertEquals(at("18:10"), followed.leaveAt)
        assertEquals(10, followed.minutesLate)
    }

    @Test
    fun `no way answers a live bus that makes the user late, who is told of that once the way is back`() {
        val planned = way("73", "18:14", "18:58")
        val late = follow(planned, "17:50", by1900).checked("17:55", Tfl(planned, live = listOf(live("73", "18:21", "A"))))
            .refreshed(listOf(live("73", "18:26", "A")), at("17:58"))
        val lost = late.checked("17:58", Tfl())
        assertTrue(lost.noWay)
        assertEquals(at("18:03"), lost.nextCheckAt(at("17:58")))

        assertEquals(Change.Kind.ArriveLate, lost.checked("18:03", Tfl(planned)).change?.kind)
    }

    @Test
    fun `an early live bus is told by the refresh, and one that makes the user late by the check that follows`() {
        val planned = way("73", "18:14", "18:58")
        val followed = follow(planned, "17:50", by1900).checked("17:55", Tfl(planned, live = listOf(live("73", "18:21", "A"))))

        val early = followed.refreshed(listOf(live("73", "18:18", "A")), at("17:56"))
        assertEquals(Change.Kind.LeaveEarlier, early.change?.kind)

        val late = followed.refreshed(listOf(live("73", "18:26", "A")), at("17:58"))
        assertTrue(late.isLate)
        assertSilent(late)
        assertTrue(late.nextCheckAt(at("17:58"))!! <= at("17:58"))
        val checked = late.checked("17:58", Tfl(planned))
        assertEquals(Change.Kind.ArriveLate to listOf("73"), checked.change?.kind to checked.takenLines)
        assertEquals(3, checked.minutesLate)
        assertEquals(late.tracked?.startedAt, checked.tracked?.startedAt)
        assertTrue(checked.tracked?.state is AlarmSession.State.Monitoring)
        assertEquals(at("18:19"), checked.leaveAt)
    }

    private fun leaveAt(time: String) = ChosenTime(ChosenTime.Kind.LeaveAt, day.atTime(LocalTime.parse(time)))

    @Test
    fun `a train that runs far behind gives way to the next one that arrives earlier, whatever time was chosen`() {
        val train = way("mildmay", "18:04", "18:40", timetabled = "18:11")
        val next = way("mildmay", "18:19", "18:55", timetabled = "18:26")
        val live = listOf(live("mildmay", "18:51", scheduled = "18:11"), live("mildmay", "18:26", scheduled = "18:26"))
        val delayedInPlan = way("mildmay", "18:44", "19:20", timetabled = "18:11")
        // From 18:50, both must be left for before the chosen time, as from a new start further away.
        for (chosen in listOf(null, leaveAt("18:00"), leaveAt("18:50"))) {
            val followed = follow(train, "17:32", chosen)
            for (tfl in listOf(Tfl(train, next, live = live), Tfl(delayedInPlan, next))) {
                val checked = followed.checked("17:40", tfl)
                assertEquals("$chosen", at("18:19") to at("18:55"), checked.leaveAt to checked.arrivesAt)
            }
        }
    }

    @Test
    fun `a bus before the chosen time is not taken in place of the followed one after it`() {
        val before = way("73", "17:58", "18:34")
        val followed = way("73", "18:04", "18:40")
        assertEquals(at("18:04"), follow(followed, "17:32", leaveAt("18:00")).checked("17:40", Tfl(before, followed)).leaveAt)
    }

    @Test
    fun `the chosen time counts while the followed bus can be left for after it, also when a later one overtakes that`() {
        val followed = way("73", "18:10", "18:50", timetabled = "18:12")
        val overtakes = way("73", "18:06", "18:46", timetabled = "18:13")
        fun checked(chosen: ChosenTime?) = follow(followed, "17:32", chosen).checked("17:40", Tfl(followed, overtakes))
        assertEquals(at("18:10"), checked(leaveAt("18:08")).leaveAt)
        assertEquals("without a chosen time", at("18:06"), checked(null).leaveAt)
    }

    @Test
    fun `a bus or a train that dropped and is back is taken again, also when it leaves before the chosen time`() {
        val later = way("73", "18:24", "19:04", timetabled = "18:30")
        val train = way("mildmay", "18:10", "18:50", timetabled = "18:17")
        val laterTrain = way("mildmay", "18:24", "19:04", timetabled = "18:31")
        val lostTrain = follow(train, "17:50", leaveAt("18:15"))
            .checked("17:55", Tfl(train, live = listOf(live("mildmay", "18:17", scheduled = "18:17"))))
            .refreshed(emptyList(), at("17:57")).refreshed(emptyList(), at("17:59"))
        // As it was to run, and a minute earlier.
        for ((time, leaveAt) in listOf("18:17" to "18:10", "18:16" to "18:09")) {
            val bus = dropped(leaveAt("18:15")).checked("17:59", Tfl(bus, later, live = listOf(live("73", time, "A"))))
            assertEquals(at(leaveAt), bus.leaveAt)
            val back = Tfl(train, laterTrain, live = listOf(live("mildmay", time, scheduled = "18:17")))
            assertEquals(at(leaveAt), lostTrain.checked("17:59", back).leaveAt)
        }
        val noEstimate = live("mildmay", "18:17", scheduled = "18:17").copy(status = Departure.Status.NoEstimate)
        assertEquals(at("18:10"), lostTrain.checked("17:59", Tfl(train, laterTrain, live = listOf(noEstimate))).leaveAt)
    }

    @Test
    fun `a bus that comes in place of one that dropped is not left for before the chosen time`() {
        val later = way("73", "18:14", "18:54", timetabled = "18:21")
        // The bus that dropped was to be left for at 18:10, so before the second of these times itself.
        for ((chosen, time) in listOf("18:08" to "18:13", "18:12" to "18:13", "18:12" to "18:17", "18:12" to "18:18")) {
            val other = live("73", time, "B")
            val tfl = Tfl(bus, later, live = listOf(other, live("73", "18:21", "C")))
            val moved = dropped(leaveAt(chosen), other).checked("17:59", tfl)
            assertEquals("$chosen, $time", at("18:14"), moved.leaveAt)
        }
    }

    @Test
    fun `when the followed bus is left for before the chosen time, one timetabled before it is still not taken`() {
        val before = way("73", "18:05", "18:45", timetabled = "18:12")
        val later = way("73", "18:14", "18:54", timetabled = "18:21")
        fun checked(chosen: String, beforeAt: String, ownAt: String): FollowedJourney {
            val live = listOf(
                live("73", beforeAt, "before", scheduled = "18:12"),
                live("73", ownAt, "own", scheduled = "18:15"),
                live("73", "18:21", "later", scheduled = "18:21"),
            )
            return follow(bus, "17:50", leaveAt(chosen)).checked("17:55", Tfl(before, bus, later, live = live))
        }
        val early = checked("18:08", beforeAt = "18:12", ownAt = "18:14")
        assertEquals("own" to at("18:07"), early.tracked?.followed?.departure?.vehicleId to early.leaveAt)
        val justBehind = checked("18:12", beforeAt = "18:16", ownAt = "18:17")
        assertEquals("own" to at("18:10"), justBehind.tracked?.followed?.departure?.vehicleId to justBehind.leaveAt)
    }
}
