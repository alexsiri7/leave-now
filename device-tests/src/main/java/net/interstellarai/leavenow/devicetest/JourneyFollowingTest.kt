package net.interstellarai.leavenow.devicetest

import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * One test for each scenario of `openspec/specs/journey-following/spec.md` that the app has yet to build, by its name.
 * Those that it has are unit tests in `:app`, but for "Phone restarted", which is [AfterReboot]. Also "Tube to bus" of
 * `look-and-feel`.
 *
 * A scenario's clock times are as far from now here as from its own now, or closer where a test waits for them.
 */
class JourneyFollowingTest {
    private val phone = Phone()
    private val planner = JourneyPlanner(phone)
    private val trip = Trip(phone)

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(ExpectedToFailRule()).around(LondonClock(phone))
        .around(Phone.timeLimit(seconds = 1_500))

    /** Several kilometres from every saved place. */
    private val elsewhere = Position(51.4975, -0.1040)

    @Before
    fun startAfresh() {
        phone.startAfresh()
        phone.allowLocation()
        phone.allowNotifications()
        phone.allowExactAlarms()
        phone.setPosition(elsewhere)
    }

    @After
    fun stop() = phone.startAfresh()

    private fun now(): LocalDateTime = LocalDateTime.now(LONDON)

    private fun inMinutes(minutes: Long) = now().truncatedTo(ChronoUnit.MINUTES).plusMinutes(minutes)

    private fun openWithWork() {
        trip.open()
        trip.setPlace("Work", Address.SAMPLE_STREET)
    }

    /**
     * From the screen that opens the app, to Work from the current location. The first of [ways] is the one that the
     * app selects.
     */
    private fun followToWork(vararg ways: Way, arriveBy: LocalDateTime? = null) {
        phone.letWaysBe(*ways)
        arriveBy?.let(trip::arriveBy)
        trip.choose("Work")
        trip.expectSelected(ways.first())
        trip.follow()
    }

    private fun waitForJourney(what: String, isWanted: (JourneyRequest) -> Boolean) =
        phone.expect("a request for a journey $what") { planner.requests().find(isWanted) }

    private fun expectAlert() = phone.expect("an alert", CHECKED_WITHIN_MILLIS) { phone.alerts.firstOrNull() }

    /** Returns the best other way, which is by the 73 and leaves 20 minutes earlier. */
    private fun followTubeUntilSuspended(whenFollowed: () -> Unit = {}): Way {
        openWithWork()
        val tube = Way("victoria", leaveAt = inMinutes(52), arriveAt = inMinutes(75))
        val bus = Way("73", leaveAt = inMinutes(32), arriveAt = inMinutes(83))
        followToWork(tube, bus, arriveBy = inMinutes(88))
        whenFollowed()
        phone.suspendLine("victoria")
        return bus
    }

    @Test
    @ExpectedToFail("#120")
    fun movedSince() {
        openWithWork()
        followToWork(Way("73", leaveAt = inMinutes(70), arriveAt = inMinutes(100)))
        phone.goHome()
        val twoKilometresNorth = Position(elsewhere.latitude + 0.018, elsewhere.longitude)
        phone.setPosition(twoKilometresNorth)
        val leaveAt = inMinutes(62)
        phone.letWaysBe(Way("73", leaveAt, arriveAt = inMinutes(95)))

        trip.expectFollowed(leaveAt)
        waitForJourney("from the new position") { it.from.isNear(twoKilometresNorth) }
    }

    /** "Tube to bus" of `look-and-feel`. */
    @Test
    @ExpectedToFail("#119")
    fun tubeToBusFillsTheScreen() {
        lateinit var countdown: Picture
        val bus = followTubeUntilSuspended(whenFollowed = {
            phone.goHome()
            phone.openApp()
            phone.expectWords(TripWords.followed)
            countdown = phone.screenshot()
            phone.goHome()
        })
        val busLeavesAt = bus.leaveAt!!
        expectAlert()
        phone.openApp()

        phone.expectWords(containing("73"))
        // The old time is beside it.
        phone.expectWords(at(busLeavesAt.plusMinutes(20)))
        phone.expect("the new time to leave") { phone.nodes().find { it.says(leavingAt(busLeavesAt)) } }
        phone.expectWords(TripWords.stillInTime)
        phone.expect("a clearly different screen") { phone.screenshot().takeIf { it.changeSince(countdown) >= 0.3 } }

        phone.expect(By.text(TripWords.GOT_IT)).click()
        phone.expect("the countdown again") { Unit.takeIf { !phone.shows(TripWords.GOT_IT) } }
        trip.expectFollowed(busLeavesAt, line = "73")
    }

    private companion object {
        /** The app checks at least every 5 minutes in the last hour. */
        const val CHECKED_WITHIN_MILLIS = 330_000L
    }
}
