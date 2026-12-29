package net.interstellarai.leavenow.screens

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.performClick
import net.interstellarai.leavenow.location.Coordinates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Scenarios of `openspec/specs/saved-places/spec.md`. */
class PlacesOnScreenTest : OnScreen() {
    @Before
    fun openApp() {
        letBusesArrive("73" to 600)
        allowLocation(nearTestStop)
        open()
    }

    private fun assertPlanned(from: Coordinates = nearTestStop, to: Coordinates) =
        journeyRequests().last().let { assertEquals(from to to, it.from to it.to) }

    @Test
    fun `setting home, and work that is not set yet - each is planned to at once, and again later without a search`() {
        for ((name, address) in listOf("Home" to Address.EXAMPLE_ROAD, "Work" to Address.SAMPLE_STREET)) {
            setPlaceAndGo(name, address)
            assertPlanned(to = address.at)

            open()
            val earlier = app.requests.size
            tap(name)
            find("Plan again")
            assertPlanned(to = address.at)
            assertFalse(app.requests.drop(earlier).any (address::isNamedIn))
            open()
        }
    }

    @Test
    fun `another place, and opening the app - Home, Work and Gym are listed in that order`() {
        // Not in the order that they are listed in.
        addPlace("Gym", Address.MOCK_LANE)
        setPlaceAndGo("Work", Address.SAMPLE_STREET)
        open()
        setPlaceAndGo("Home", Address.EXAMPLE_ROAD)
        open()

        find("Edit Gym")
        val inOrder = listOf("Edit Home", "Edit Work", "Edit Gym")
        assertEquals(inOrder, words().filter { it in inOrder })
        assertEquals(listOf("Home", "Work", "Gym"), words().filter { it in listOf("Home", "Work", "Gym") })
    }

    @Test
    fun `a name that is taken - the app says so and saves nothing`() {
        setPlaceAndGo("Work", Address.SAMPLE_STREET)
        open()

        tryToAddPlace("work", Address.MOCK_LANE)
        find(hasText("That name is taken. Choose another."))
        open()

        find("Home")
        find("Edit Work")
        assertEquals(listOf("Work"), words().filter { it.equals("work", ignoreCase = true) })
        assertEquals(listOf("Edit Work"), words().filter { it.startsWith("Edit ") })
        // Work keeps its address, and Home is the one still to set.
        findPart(Address.SAMPLE_STREET.shown)
        assertEquals(1, words().count { it == "Not set" })
    }

    @Test
    fun `moving house - journeys from Home then start at the new address`() {
        setPlaceAndGo("Home", Address.EXAMPLE_ROAD)
        open()
        tap("Edit Home")
        tap("Change address")
        chooseAddress(Address.MOCK_LANE)
        tap("Save")
        // "Edit Home" is also the title of the page being left, so it would not show that the address is saved.
        find("Get to")
        open()

        goToStop("Other Stop")
        change("start")
        tap("Home")
        find("From Home")
        assertPlanned(from = Address.MOCK_LANE.at, to = otherStop)
    }

    @Test
    fun `removing a place - it is no longer offered on the opening screen, or for either end of a journey`() {
        addPlace("Gym", Address.MOCK_LANE)
        // Otherwise a place that is never offered there would pass for one that is removed.
        assertOfferedForEnds(isGymOffered = true)

        tap("Edit Gym")
        tap("Remove")
        find("Remove this place?")
        find(saying("Remove") and hasAnyAncestor(isDialog())).performClick()
        waitFor("the opening screen without Gym") { "Get to" in words() && "Gym" !in words() }
        open()
        find("Home")
        assertFalse("Gym" in words())
        assertOfferedForEnds(isGymOffered = false)
    }

    /** From the opening screen, and back to it. */
    private fun assertOfferedForEnds(isGymOffered: Boolean) {
        goToStop("Other Stop")
        for (end in listOf("start", "destination")) {
            change(end)
            find("Home")
            assertEquals(end, isGymOffered, "Gym" in words())
            goBack()
            find("Plan again")
        }
        open()
        assertTrue("Home" in words())
    }
}
