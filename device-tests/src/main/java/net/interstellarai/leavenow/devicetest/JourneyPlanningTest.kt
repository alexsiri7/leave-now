package net.interstellarai.leavenow.devicetest

import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import net.interstellarai.leavenow.devicetest.Phone.Companion.waitFor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * One test for each scenario of `openspec/specs/journey-planning/spec.md`, by its name, but for those of
 * "The first walk uses the user's pace", "TfL is too cautious" and "Another line goes there too".
 *
 * At the app's own pace of 1.45 m/s, with its buffer of 60 seconds. Where a scenario leaves at 18:30 today, its test
 * leaves an hour from now, which has not passed whenever the test runs.
 */
class JourneyPlanningTest {
    private val phone = Phone()
    private val planner = JourneyPlanner(phone)
    private val trip = Trip(phone)

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(ExpectedToFailRule()).around(LondonClock(phone))
        .around(Phone.timeLimit())

    private val here = Position(51.4975, -0.1040)

    private val nineTomorrow = LocalDate.now(LONDON).plusDays(1).atTime(9, 0)
    private val inAnHour = thisMinute().plusHours(1)

    private fun thisMinute() = LocalDateTime.now(LONDON).truncatedTo(ChronoUnit.MINUTES)

    @Before
    fun startAfresh() {
        phone.startAfresh()
        phone.allowLocation()
        phone.setPosition(here)
    }

    @After
    fun stop() = phone.startAfresh()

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

    private fun openWith(vararg places: Pair<String, Address>) {
        trip.open()
        for ((name, address) in places) trip.setPlace(name, address)
    }

    /** After the first [earlier] requests. */
    private fun expectJourney(
        earlier: Int,
        to: Address,
        from: Position = here,
        isWanted: (JourneyRequest) -> Boolean,
    ) = phone.expect("a request for the journey to ${to.typed}") {
        planner.requests().drop(earlier).lastOrNull()
            ?.takeIf { it.from.isNear(from) && it.to.isNear(to.position) && isWanted(it) }
    }

    @Test
    @ExpectedToFail("#113")
    fun goingHomeNow() {
        openWith("Home" to Address.EXAMPLE_ROAD)
        val before = planner.requests().size
        trip.choose("Home")

        trip.expectWayBy("Northern")
        expectJourney(before, to = Address.EXAMPLE_ROAD) { it.leavesNow }
    }

    @Test
    @ExpectedToFail("#113")
    fun beingSomewhereByATime() {
        trip.open()
        trip.addPlace("Studio", Address.MOCK_LANE)
        val time = thisMinute().plusHours(3)
        trip.arriveBy(time)
        trip.choose("Studio")

        trip.expectWayBy("Northern")
        expectJourney(0, to = Address.MOCK_LANE) { it.arrivesBy(time) }
    }

    @Test
    @ExpectedToFail("#113")
    fun locationRefused() {
        openWith("Home" to Address.EXAMPLE_ROAD)
        trip.reopen(whileStopped = phone::refuseLocation)
        val before = planner.requests().size
        trip.choose("Home")
        phone.expectWords(TripWords.asksForStart)
        phone.expectWords(containing("Home"))
        trip.startAtStop("Other Stop")

        trip.expectWayBy("Northern")
        expectJourney(before, to = Address.EXAMPLE_ROAD, from = Position(51.503, -0.095)) { it.leavesNow }
    }

    @Test
    @ExpectedToFail("#115")
    fun locationOfACalendarEvent() {
        phone.openAsLocation("12 Example Rd, London NW5 9ZZ")

        trip.expectWayBy("Northern")
        expectJourney(0, to = Address.EXAMPLE_ROAD) { it.leavesNow }
    }

    @Test
    @ExpectedToFail("#115")
    fun moreThanOneMatch() {
        phone.openAsLocation("Mock Hill")
        phone.expect("a street in Camden and one in Croydon") {
            val nodes = phone.nodes()
            nodes.takeIf { listOf("Camden", "Croydon").all { borough -> nodes.any { it.says(containing(borough)) } } }
        }
        phone.expect(By.pkg(APP).text(containing("Croydon"))).click()

        trip.expectWayBy("Northern")
        expectJourney(0, to = Address.MOCK_HILL_IN_CROYDON) { it.leavesNow }
    }

    @Test
    @ExpectedToFail("#115")
    fun notAnAddress() {
        phone.openSelectedText("Meeting room 3")

        phone.expect(By.clazz("android.widget.EditText").text("Meeting room 3"))
        phone.expectWords(PlannerWords.nothingFound)
    }

    @Test
    @ExpectedToFail("#114")
    fun comparingTubeAndBus() {
        openWith("Work" to Address.SAMPLE_STREET)
        val bus = Way("73", leaveAt = thisMinute().plusMinutes(17), arriveAt = thisMinute().plusMinutes(71))
        val tubes = listOf("victoria", "jubilee", "northern").mapIndexed { index, line ->
            Way(line, thisMinute().plusMinutes(22L + index), thisMinute().plusMinutes(50L + index))
        }
        phone.letWaysBe(*tubes.toTypedArray(), bus)
        trip.choose("Work")

        phone.expect("the 73 with its own time to leave and arrival") {
            val words = phone.wordsInList()
            Unit.takeIf {
                listOf(containing("73"), leavingAt(bus.leaveAt!!), at(bus.arriveAt))
                    .all { pattern -> words.any { pattern.matcher(it).matches() } }
            }
        }
    }

    @Test
    @ExpectedToFail("#114")
    fun theSameLinesTwice() {
        openWith("Work" to Address.SAMPLE_STREET)
        val now = thisMinute()
        val tube = Way("victoria", leaveAt = now.plusMinutes(20), arriveAt = now.plusMinutes(45))
        val nextTube = Way("victoria", leaveAt = now.plusMinutes(24), arriveAt = now.plusMinutes(49))
        val bus = Way("73", leaveAt = now.plusMinutes(15), arriveAt = now.plusMinutes(60))
        phone.letWaysBe(tube, nextTube, bus)
        trip.choose("Work")

        phone.expect("one way by the Victoria line, and one by the 73") {
            val words = phone.wordsInList()
            fun shows(way: Way) = words.any { at(way.arriveAt).matcher(it).matches() }
            Unit.takeIf { shows(bus) && shows(tube) != shows(nextTube) }
        }
    }

    @Test
    @ExpectedToFail("#114")
    fun theBestForAnArrivalTime() {
        openWith("Work" to Address.SAMPLE_STREET)
        val now = thisMinute()
        // Neither the first to arrive, nor the last to leave of all, nor TfL's first.
        val best = Way("victoria", leaveAt = now.plusMinutes(54), arriveAt = now.plusMinutes(85))
        val other = Way("73", leaveAt = now.plusMinutes(34), arriveAt = now.plusMinutes(80))
        val late = Way("jubilee", leaveAt = now.plusMinutes(59), arriveAt = now.plusMinutes(95))
        phone.letWaysBe(late, other, best)
        trip.arriveBy(now.plusMinutes(90))
        trip.choose("Work")

        trip.expectSelected(best)
        phone.expect("the best way above the other") {
            val words = phone.wordsInList()
            val (first, second) = listOf(best, other).map { way ->
                words.indexOfFirst { at(way.arriveAt).matcher(it).matches() }
            }
            Unit.takeIf { first in 0..<second }
        }
    }

    /** That the selected way is the one followed is in [JourneyFollowingTest.hoursAhead]. */
    @Test
    @ExpectedToFail("#114")
    fun choosingAnother() {
        openWith("Work" to Address.SAMPLE_STREET)
        val now = thisMinute()
        // The first to arrive, but neither the last to leave nor TfL's first.
        val first = Way("victoria", leaveAt = now.plusMinutes(15), arriveAt = now.plusMinutes(45))
        val second = Way("73", leaveAt = now.plusMinutes(20), arriveAt = now.plusMinutes(60))
        phone.letWaysBe(second, first)
        trip.choose("Work")
        trip.expectSelected(first)
        trip.select(second)

        trip.expectSelected(second)
        val chosen = phone.chosen().flatten()
        assertFalse("The first is still selected: $chosen", chosen.any { at(first.arriveAt).matcher(it).matches() })
    }

    @Test
    @ExpectedToFail("#114")
    fun startingFromSomewhereElse() {
        openWith("Home" to Address.EXAMPLE_ROAD, "Work" to Address.SAMPLE_STREET)
        val time = inAnHour.plusHours(1)
        trip.arriveBy(time)
        trip.choose("Work")
        trip.expectWayBy("Northern")
        val before = planner.requests().size
        trip.startFrom("Home")

        expectJourney(before, to = Address.SAMPLE_STREET, from = Address.EXAMPLE_ROAD.position) { it.arrivesBy(time) }
        trip.expectWayBy("Northern")
    }

    @Test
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
    fun nothingFound() {
        searchForEnd("Zzyzx")

        phone.expectWords(PlannerWords.nothingFound)
        val error = Pattern.compile("(?is).*(\\bcan.t\\b|\\bcannot\\b|\\bcould not\\b|\\bproblem\\b|\\berror\\b).*")
        assertShowsNo(error)
    }

    @Test
    fun addressesCouldNotBeLookedUp() {
        phone.failAddressSearches()
        // One word, so that the name of the stop is only in the result.
        searchForEnd("Other")

        phone.expect(By.text("Other Stop"))
        phone.expectWords(PlannerWords.addressesNotLookedUp)
    }

    @Test
    fun arrivingByATime() {
        // The option arrives at 08:30, so that only what the results were planned for is at 09:00.
        phone.letFirstWalkBe(metres = 435, firstBus = nineTomorrow.withHour(8).withMinute(20))
        chooseEnds()
        planner.planFor(PlannerWords.ARRIVE_BY, nineTomorrow)

        phone.expectWords(Pattern.compile("(?is)(?=.*\\barriv(e|es|ing)\\b)(?=.*\\b09:00\\b)(?=.*\\btomorrow\\b).*"))
    }

    @Test
    fun leavingLater() {
        chooseEnds()
        planner.planFor(PlannerWords.LEAVE_AT, inAnHour)
    }

    @Test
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
    fun phoneInAnotherTimeZone() = phone.inTimeZone("Europe/Paris") {
        chooseEnds()
        planner.planFor(PlannerWords.ARRIVE_BY, nineTomorrow)
    }

    @Test
    fun tooEarlyToCatch() {
        // A walk of 7 minutes.
        phone.letFirstWalkBe(metres = 609, firstBus = inAnHour.plusMinutes(6))
        chooseEnds()
        planner.planFor(PlannerWords.LEAVE_AT, inAnHour)

        phone.expectWords(PlannerWords.cannotCatch)
    }

    @Test
    fun timeToLeaveHasPassed() {
        chooseEnds()
        // A walk of 5 minutes. Only now, because getting here can take a slow emulator minutes.
        val now = thisMinute()
        phone.letFirstWalkBe(metres = 435, firstBus = now.plusMinutes(4))
        planner.planFor(PlannerWords.ARRIVE_BY, now.plusMinutes(32))

        phone.expectWords(PlannerWords.cannotMake)
    }

    @Test
    fun timeToLeaveTomorrow() {
        // A walk of 5 minutes.
        phone.letFirstWalkBe(metres = 435, firstBus = nineTomorrow.withHour(8).withMinute(20))
        chooseEnds()
        planner.planFor(PlannerWords.ARRIVE_BY, nineTomorrow)

        phone.expectWords(containing("leave", "tomorrow", "08:14"))
    }

    @Test
    fun onlyAWalk() {
        phone.letFirstWalkBe(metres = 870)
        chooseEnds()
        planner.planFor(PlannerWords.ARRIVE_BY, nineTomorrow)

        phone.expectWords(containing("leave", "08:50"))
    }

    @Test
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
        phone.scrollToTop()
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
