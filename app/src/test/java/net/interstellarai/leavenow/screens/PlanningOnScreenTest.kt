package net.interstellarai.leavenow.screens

import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.tfl.london
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/** Scenarios of `openspec/specs/journey-planning/spec.md`. */
class PlanningOnScreenTest : OnScreen() {
    private val thisMinute = LocalDateTime.now(london).truncatedTo(ChronoUnit.MINUTES)

    @Before
    fun haveBusAndPosition() {
        letBusesArrive("73" to 600)
        allowLocation(nearTestStop)
    }

    private fun assertAsked(request: JourneyRequest, to: Coordinates) =
        assertEquals(nearTestStop to to, request.from to request.to)

    @Test
    fun `being somewhere by a time - the ways that arrive at the saved place by then are shown`() {
        open()
        addPlace("Studio", Address.MOCK_LANE)
        val time = thisMinute.plusHours(3)
        enterTime("Arrive by", time)
        tap("Studio")

        findPart("Northern")
        findPart("Arriving by ${time.format("HH:mm")}")
        val request = journeyRequests().last()
        assertAsked(request, to = Address.MOCK_LANE.at)
        assertTrue(request.isFor("Arriving", time))
    }

    @Test
    fun `one name, a station and streets - all are in one list, and each can be told from the others`() {
        open()
        search("Example Hill")

        findPart("Croydon")
        val results = nodes(saying("Example Hill")) + nodes(saying("EXAMPLE HILL"))
        val told = results.map { it.words.drop(1).single() }
        assertEquals("$told", 3, told.size)
        for (kind in listOf("Tube", "Camden", "Croydon")) assertEquals("$told", 1, told.count { kind in it })
    }

    @Test
    fun `leaving later - TfL is asked for journeys that leave at the time chosen on the page with the ways`() {
        open()
        goToStop("Other Stop")
        val time = thisMinute.plusHours(1)
        planFor("Leave at", time)

        findPart("Leaving at ${time.format("HH:mm")}")
        val request = journeyRequests().last()
        assertAsked(request, to = otherStop)
        assertTrue(request.isFor("Departing", time))
    }

    private fun chooseTime(kind: String, time: LocalDateTime) {
        change("time")
        enterTime(kind, time)
        tap("Done")
    }

    private fun planFor(kind: String, time: LocalDateTime) {
        chooseTime(kind, time)
        tap("Plan again")
    }

    @Test
    fun `the time has passed - the page with the ways says so, and lets the user choose another`() {
        open()
        goToStop("Other Stop")
        val passed = thisMinute.minusDays(1)
        chooseTime("Leave at", passed)
        // Choosing "Leave at" has planned for a time near now already.
        val planned = app.requests.count { "/Journey/" in it.encodedPath }
        tap("Plan again")

        findPart("That time has passed")
        assertEquals(planned, app.requests.count { "/Journey/" in it.encodedPath })
        assertTrue(app.requests.none { it.parameters["date"] == passed.format("yyyyMMdd") })
        val time = thisMinute.plusHours(1)
        enterTime("Leave at", time)
        tap("Plan again")
        findPart("Leaving at ${time.format("HH:mm")}")
        assertTrue(journeyRequests().last().isFor("Departing", time))
    }
}
