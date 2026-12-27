package net.interstellarai.leavenow.devicetest

import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import net.interstellarai.leavenow.devicetest.Phone.Companion.waitFor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.regex.Pattern

/**
 * One test for each scenario of "Search finds addresses and stops", "Choose when to travel" and "Options are judged
 * against the chosen time" in `openspec/specs/journey-planning/spec.md`, and for its "Planned for later", by its name.
 *
 * At the app's own pace of 1.45 m/s, with its buffer of 60 seconds. Where a scenario leaves at 18:30 today, its test
 * leaves an hour from now, which has not passed whenever the test runs. The app shows times as the phone's clock does,
 * so that has 24 hours here.
 */
class JourneyPlanningTest {
    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(ExpectedToFailRule()).around(Phone.timeLimit())

    private val phone = Phone()
    private val planner = JourneyPlanner(phone)

    private val nineTomorrow = LocalDate.now(LONDON).plusDays(1).atTime(9, 0)
    private val inAnHour = thisMinute().plusHours(1)

    private val clockFormatBefore = phone.clockFormat

    private fun thisMinute() = LocalDateTime.now(LONDON).truncatedTo(ChronoUnit.MINUTES)

    @Before
    fun startAfresh() {
        phone.startAfresh()
        phone.clockFormat = "24"
        phone.allowLocation()
        phone.setPosition(Position(51.4975, -0.1040))
    }

    @After
    fun stop() {
        phone.clockFormat = clockFormatBefore
        phone.startAfresh()
    }

    private fun searchForEnd(text: String) {
        phone.openApp()
        planner.open()
        planner.startAtCurrentLocation()
        planner.pick("To")
        planner.search(text)
    }

    private fun chooseEnds() {
        phone.openApp()
        planner.open()
        planner.startAtCurrentLocation()
        planner.endAtStop("Other Stop")
    }

    @Test
    @ExpectedToFail("#98")
    fun searchingForAnAddress() {
        phone.openApp()
        planner.open()
        planner.startAtCurrentLocation()
        planner.endAtAddress(Address.EXAMPLE_ROAD)
        phone.expectWords(Address.EXAMPLE_ROAD.shown)

        planner.plan()
        val end = planner.requests().last().to
        assertTrue("$end", end.isNear(Address.EXAMPLE_ROAD.position))
    }

    @Test
    @ExpectedToFail("#98")
    fun oneNameAStationAndStreets() {
        searchForEnd("Example Hill")

        // Not by the word station, which the label of the search field has too.
        val station = Pattern.compile("(?is).*\\b(Tube|Underground)\\b.*")
        phone.expect("a Tube station, a street in Camden and one in Croydon") {
            val nodes = phone.nodes()
            nodes.takeIf {
                listOf(station, containing("Camden"), containing("Croydon")).all { kind -> nodes.any { it.says(kind) } }
            }
        }
    }

    @Test
    @ExpectedToFail("#98")
    fun nothingFound() {
        searchForEnd("Zzyzx")

        phone.expectWords(PlannerWords.nothingFound)
        val error = Pattern.compile("(?is).*(\\bcan.t\\b|\\bcannot\\b|\\bcould not\\b|\\bproblem\\b|\\berror\\b).*")
        assertShowsNo(error)
    }

    @Test
    @ExpectedToFail("#98")
    fun addressesCouldNotBeLookedUp() {
        phone.failAddressSearches()
        // One word, so that the name of the stop is only in the result.
        searchForEnd("Other")

        phone.expect(By.text("Other Stop"))
        phone.expectWords(PlannerWords.addressesNotLookedUp)
    }

    @Test
    @ExpectedToFail("#100")
    fun arrivingByATime() {
        // The option arrives at 08:30, so that only what the results were planned for is at 09:00.
        phone.letFirstWalkBe(metres = 435, firstBus = nineTomorrow.withHour(8).withMinute(20))
        chooseEnds()
        planner.planFor(PlannerWords.ARRIVE_BY, nineTomorrow)

        phone.expectWords(Pattern.compile("(?is)(?=.*\\barriv(e|es|ing)\\b)(?=.*\\b09:00\\b)(?=.*\\btomorrow\\b).*"))
    }

    @Test
    @ExpectedToFail("#100")
    fun leavingLater() {
        chooseEnds()
        planner.planFor(PlannerWords.LEAVE_AT, inAnHour)
    }

    @Test
    @ExpectedToFail("#100")
    fun theTimeHasPassed() {
        chooseEnds()
        val soon = thisMinute().plusMinutes(3)
        planner.planFor(PlannerWords.LEAVE_AT, soon)
        waitFor("the time to pass", millis = 240_000) { LocalDateTime.now(LONDON) > soon.plusMinutes(1) }
        val planned = planner.requests()

        phone.tap("Plan again")
        phone.expectWords(PlannerWords.timeHasPassed)
        assertEquals("Journeys that TfL was asked for", planned, planner.requests())

        planner.planFor(PlannerWords.LEAVE_AT, inAnHour)
    }

    @Test
    @ExpectedToFail("#100")
    fun phoneInAnotherTimeZone() = phone.inTimeZone("Europe/Paris") {
        chooseEnds()
        planner.planFor(PlannerWords.ARRIVE_BY, nineTomorrow)
    }

    @Test
    @ExpectedToFail("#100")
    fun tooEarlyToCatch() {
        // A walk of 7 minutes.
        phone.letFirstWalkBe(metres = 609, firstBus = inAnHour.plusMinutes(6))
        chooseEnds()
        planner.planFor(PlannerWords.LEAVE_AT, inAnHour)

        phone.expectWords(PlannerWords.cannotCatch)
    }

    @Test
    @ExpectedToFail("#100")
    fun timeToLeaveHasPassed() {
        chooseEnds()
        // A walk of 5 minutes. Only now, because getting here can take a slow emulator minutes.
        val now = thisMinute()
        phone.letFirstWalkBe(metres = 435, firstBus = now.plusMinutes(4))
        planner.planFor(PlannerWords.ARRIVE_BY, now.plusMinutes(32))

        phone.expectWords(PlannerWords.cannotMake)
    }

    @Test
    @ExpectedToFail("#100")
    fun timeToLeaveTomorrow() {
        // A walk of 5 minutes.
        phone.letFirstWalkBe(metres = 435, firstBus = nineTomorrow.withHour(8).withMinute(20))
        chooseEnds()
        planner.planFor(PlannerWords.ARRIVE_BY, nineTomorrow)

        phone.expectWords(containing("leave", "tomorrow", "08:14"))
    }

    @Test
    @ExpectedToFail("#100")
    fun onlyAWalk() {
        phone.letFirstWalkBe(metres = 870)
        chooseEnds()
        planner.planFor(PlannerWords.ARRIVE_BY, nineTomorrow)

        phone.expectWords(containing("leave", "08:50"))
    }

    @Test
    @ExpectedToFail("#100")
    fun plannedForLater() {
        // A walk of 2 minutes.
        phone.letFirstWalkBe(metres = 174, firstBus = inAnHour)
        phone.letBusesArrive("73" to 15 * 60)
        chooseEnds()
        planner.plan()
        // Otherwise a bus that the app would never highlight would pass for one that it rightly does not.
        val highlight = containing("earlier than TfL")
        waitFor("an earlier departure") {
            phone.nodes().any { it.says(highlight) } || phone.scroll(Direction.DOWN, 0.5f).let { false }
        }
        waitFor("the results to be at their top") { !phone.scroll(Direction.UP) }
        phone.find(By.text("Plan again"))

        phone.letFirstWalkBe(metres = 174, firstBus = nineTomorrow.withHour(8).withMinute(20))
        phone.letBusesArrive("73" to 7 * 60)
        planner.planFor(PlannerWords.ARRIVE_BY, nineTomorrow)
        phone.expectWords(containing("leave", "08:17"))
        Thread.sleep(LIVE_DEPARTURES_LOAD_MILLIS)

        do {
            assertShowsNo(PlannerWords.earlier)
        } while (phone.scroll(Direction.DOWN, 0.5f))
    }

    private fun assertShowsNo(words: Pattern) {
        val shown = phone.nodes().filter { it.says(words) }.flatMap { it.words }
        assertEquals("Words that match $words", emptyList<String>(), shown)
    }

    private companion object {
        /** Longer than the app takes to ask for them and show them. */
        const val LIVE_DEPARTURES_LOAD_MILLIS = 10_000L
    }
}
