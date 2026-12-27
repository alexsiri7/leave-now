package net.interstellarai.leavenow.devicetest

import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain

/** One test for each scenario of `openspec/specs/saved-places/spec.md`, by its name. */
class SavedPlacesTest {
    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(ExpectedToFailRule()).around(Phone.timeLimit())

    private val phone = Phone()
    private val trip = Trip(phone)
    private val planner = JourneyPlanner(phone)

    @Before
    fun startAfresh() {
        phone.startAfresh()
        phone.allowLocation()
        phone.setPosition(Position(51.4975, -0.1040))
        phone.openApp()
        planner.open()
    }

    @After
    fun stop() = phone.startAfresh()

    private fun reopenPlanner() {
        phone.restartApp()
        planner.open()
    }

    @Test
    fun settingHome() {
        planner.setPlaceAndGo("Home", Address.EXAMPLE_ROAD)
        reopenPlanner()

        planner.goToSavedPlace("Home")
        assertNear(Address.EXAMPLE_ROAD, planner.requests().last().to)
    }

    @Test
    fun anotherPlace() {
        planner.setPlaceAndGo("Home", Address.EXAMPLE_ROAD)
        planner.startAgain()
        planner.setPlaceAndGo("Work", Address.SAMPLE_STREET)
        planner.startAgain()
        planner.addPlace("Gym", Address.MOCK_LANE)

        phone.expect("Gym with Home and Work") {
            phone.wordsInList().takeIf { it.containsAll(listOf("Home", "Work", "Gym")) }
        }
    }

    @Test
    fun aNameThatIsTaken() {
        planner.tryToAddPlace("work", Address.MOCK_LANE)
        phone.expectWords(PlannerWords.nameIsTaken)
        reopenPlanner()

        val names = phone.expect("Home and Work") {
            phone.wordsInList().takeIf { "Home" in it && "Work" in it }
        }
        assertEquals("Places named Work", listOf("Work"), names.filter { it.equals("Work", ignoreCase = true) })
        // Expects to be asked for the address, so fails when Work got the one above.
        planner.setPlaceAndGo("Work", Address.SAMPLE_STREET)
    }

    @Test
    fun movingHouse() {
        planner.setPlaceAndGo("Home", Address.EXAMPLE_ROAD)
        planner.startAgain()
        planner.changeAddress("Home", Address.MOCK_LANE)
        reopenPlanner()

        planner.goToStop("Other Stop")
        planner.pick(PlannerWords.CHANGE_START)
        planner.goToSavedPlace("Home")
        assertNear(Address.MOCK_LANE, planner.requests().last().from)
    }

    @Test
    fun removingAPlace() {
        planner.addPlace("Gym", Address.MOCK_LANE)
        planner.removePlace("Gym")
        reopenPlanner()

        expectNoGym("the screen that opens the app")
        planner.goToStop("Other Stop")
        for (end in listOf(PlannerWords.CHANGE_START, PlannerWords.CHANGE_DESTINATION)) {
            planner.pick(end)
            expectNoGym(end)
            phone.goBack()
            phone.find(By.text("Plan again"))
        }
    }

    private fun expectNoGym(where: String) = phone.expect("the places without Gym, for $where") {
        phone.wordsInList().takeIf { "Home" in it && "Gym" !in it }
    }

    @Test
    fun openingTheApp() {
        trip.reopen()
        // Not in the order that they are listed in.
        trip.addPlace("Gym", Address.MOCK_LANE)
        trip.setPlace("Work", Address.SAMPLE_STREET)
        trip.setPlace("Home", Address.EXAMPLE_ROAD)

        val inOrder = listOf("Home", "Work", "Gym")
        phone.expect("Home, Work and Gym, in that order") {
            phone.wordsInList().filter { it in inOrder }.takeIf { it == inOrder }
        }
    }

    @Test
    @ExpectedToFail("#114")
    fun fromHomeToWork() {
        trip.reopen()
        trip.setPlace("Home", Address.EXAMPLE_ROAD)
        trip.setPlace("Work", Address.SAMPLE_STREET)
        val earlier = phone.requests().size

        trip.choose("Work")
        trip.startFrom("Home")
        phone.expect("options from asking TfL for journeys from Home to Work") {
            planner.requests().lastOrNull()?.takeIf {
                it.from.isNear(Address.EXAMPLE_ROAD.position) && it.to.isNear(Address.SAMPLE_STREET.position)
            }
        }
        trip.expectWayBy("Northern")
        assertEquals("Searches", 0, phone.requests().drop(earlier).count { it.isSearch })
    }

    @Test
    fun workIsNotSetYet() {
        planner.setPlaceAndGo("Work", Address.SAMPLE_STREET)
        assertNear(Address.SAMPLE_STREET, planner.requests().last().to)
        reopenPlanner()

        planner.goToSavedPlace("Work")
        assertNear(Address.SAMPLE_STREET, planner.requests().last().to)
    }

    private fun assertNear(address: Address, position: Position) =
        assertTrue("$position is not ${address.typed}", position.isNear(address.position))
}
