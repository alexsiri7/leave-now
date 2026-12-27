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
    @ExpectedToFail("#99")
    fun settingHome() {
        planner.setPlaceAsEnd("Home", Address.EXAMPLE_ROAD)
        reopenPlanner()

        planner.startAtCurrentLocation()
        planner.chooseSavedPlace("To", "Home")
        planner.plan()
        assertNear(Address.EXAMPLE_ROAD, planner.requests().last().to)
    }

    @Test
    @ExpectedToFail("#99")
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
    @ExpectedToFail("#99")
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
    @ExpectedToFail("#99")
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
    @ExpectedToFail("#99")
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
    @ExpectedToFail("#99")
    fun fromHomeToWork() {
        planner.setPlaceAsEnd("Home", Address.EXAMPLE_ROAD)
        planner.setPlaceAsEnd("Work", Address.SAMPLE_STREET)
        reopenPlanner()
        val earlier = phone.requests().size

        planner.chooseSavedPlace("From", "Home")
        planner.chooseSavedPlace("To", "Work")
        planner.plan()
        val journey = planner.requests().last()
        assertNear(Address.EXAMPLE_ROAD, journey.from)
        assertNear(Address.SAMPLE_STREET, journey.to)
        assertEquals("Searches", 0, phone.requests().drop(earlier).count { it.isSearch })
    }

    @Test
    @ExpectedToFail("#99")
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
