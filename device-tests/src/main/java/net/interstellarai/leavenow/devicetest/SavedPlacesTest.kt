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
        planner.setPlaceAsEnd("Home", Address.EXAMPLE_ROAD)
        reopenPlanner()

        planner.startAtCurrentLocation()
        planner.chooseSavedPlace("To", "Home")
        planner.plan()
        assertNear(Address.EXAMPLE_ROAD, planner.requests().last().to)
    }

    @Test
    fun anotherPlace() {
        planner.setPlaceAsEnd("Home", Address.EXAMPLE_ROAD)
        planner.setPlaceAsEnd("Work", Address.SAMPLE_STREET)
        planner.pick("To")
        planner.addPlace("Gym", Address.MOCK_LANE)

        phone.expect("Gym with Home and Work") {
            listOf("Home", "Work", "Gym").takeIf { names -> names.all(phone::shows) }
        }
    }

    @Test
    fun aNameThatIsTaken() {
        planner.pick("To")
        planner.tryToAddPlace("work", Address.MOCK_LANE)
        phone.expectWords(PlannerWords.nameIsTaken)
        reopenPlanner()

        planner.pick("To")
        val names = phone.expect("Home and Work") {
            phone.nodes().flatMap { it.words }.takeIf { "Home" in it && "Work" in it }
        }
        assertEquals("Places named Work", listOf("Work"), names.filter { it.equals("Work", ignoreCase = true) })
        phone.goBack()
        phone.find(By.text("Plan"))
        // Expects to be asked for the address, so fails when Work got the one above.
        planner.setPlaceAsEnd("Work", Address.SAMPLE_STREET)
    }

    @Test
    fun movingHouse() {
        planner.setPlaceAsEnd("Home", Address.EXAMPLE_ROAD)
        planner.pick("To")
        planner.changeAddress("Home", Address.MOCK_LANE)
        reopenPlanner()

        planner.chooseSavedPlace("From", "Home")
        planner.endAtStop("Other Stop")
        planner.plan()
        assertNear(Address.MOCK_LANE, planner.requests().last().from)
    }

    @Test
    fun removingAPlace() {
        planner.pick("To")
        planner.addPlace("Gym", Address.MOCK_LANE)
        planner.removePlace("Gym")
        reopenPlanner()

        for (end in listOf("From", "To")) {
            planner.pick(end)
            phone.expect("the places without Gym, for $end") {
                Unit.takeIf { phone.shows("Home") && !phone.shows("Gym") }
            }
            phone.goBack()
            phone.find(By.text("Plan"))
        }
    }

    @Test
    @ExpectedToFail("#113")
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
        planner.startAtCurrentLocation()
        planner.setPlaceAsEnd("Work", Address.SAMPLE_STREET)
        planner.plan()
        assertNear(Address.SAMPLE_STREET, planner.requests().last().to)
        reopenPlanner()

        planner.startAtCurrentLocation()
        planner.chooseSavedPlace("To", "Work")
        planner.plan()
        assertNear(Address.SAMPLE_STREET, planner.requests().last().to)
    }

    private fun assertNear(address: Address, position: Position) =
        assertTrue("$position is not ${address.typed}", position.isNear(address.position))
}
