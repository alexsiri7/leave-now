package net.interstellarai.leavenow.devicetest

import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** The one trip through the app on a device. */
class JourneyPlanningTest {
    @get:Rule
    val timeLimit = Phone.timeLimit()

    private val phone = Phone()
    private val here = Position(51.4975, -0.1040)

    @Before
    fun startAfresh() {
        phone.startAfresh()
        phone.allowLocation()
        phone.setPosition(here)
    }

    @After
    fun stop() = phone.startAfresh()

    /** "Going home now" of `openspec/specs/journey-planning/spec.md`. */
    @Test
    fun goingHomeNow() {
        val trip = Trip(phone)
        trip.open()
        trip.setPlace("Home", Address("12 Example Rd", "12 EXAMPLE ROAD"))
        val before = phone.requests().size
        trip.choose("Home")

        trip.expectWayByNorthernLine()
        phone.expect("a request for the journey from here to Home, leaving now") {
            phone.requests().drop(before).find { it.isJourney(here, Position(51.5402, -0.1431)) && it.leavesNow }
        }
    }
}
