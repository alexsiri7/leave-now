package net.interstellarai.leavenow.devicetest

import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import java.time.Duration
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.regex.Pattern

/**
 * One test for each scenario of `openspec/specs/journey-following/spec.md`, by its name, but for "Phone restarted",
 * which is [AfterReboot]. Also those of other specs about a followed journey: "Following ends" of
 * `on-device-data`, and "A journey later today" and "Tube to bus" of `look-and-feel`.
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

    private fun openWithHomeAndWork() {
        trip.open()
        trip.setPlace("Home", Address.EXAMPLE_ROAD)
        trip.setPlace("Work", Address.SAMPLE_STREET)
    }

    /** From the screen that opens the app, to Work from the current location. */
    private fun planToWork(vararg ways: Way, arriveBy: LocalDateTime? = null) {
        phone.letWaysBe(*ways)
        arriveBy?.let(trip::arriveBy)
        trip.choose("Work")
    }

    /** As [planToWork]. The first of [ways] is the one that the app selects. */
    private fun followToWork(vararg ways: Way, arriveBy: LocalDateTime? = null) {
        planToWork(*ways, arriveBy = arriveBy)
        trip.expectSelected(ways.first())
        trip.follow()
    }

    private fun followFromHomeToWork(way: Way) {
        planToWork(way)
        trip.startFrom("Home")
        waitForJourney("from Home") { it.from.isNear(Address.EXAMPLE_ROAD.position) }
        trip.expectSelected(way)
        trip.follow()
    }

    private fun waitForJourney(what: String, isWanted: (JourneyRequest) -> Boolean) =
        phone.expect("a request for a journey $what") { planner.requests().find(isWanted) }

    /** Until the app has asked TfL again, by itself. */
    private fun expectCheck() {
        val before = planner.requests().size
        phone.expect("a check with TfL", CHECKED_WITHIN_MILLIS) { Unit.takeIf { planner.requests().size > before } }
    }

    /** One that says all of [words]. */
    private fun expectAlert(vararg words: Pattern) = expectAlert { words.toList() }

    /** One that says all of [words], which are worked out at each look, as minutes from now change while waiting. */
    private fun expectAlert(words: () -> List<Pattern>) =
        phone.expect("an alert that matches ${words()}", CHECKED_WITHIN_MILLIS) {
            phone.alerts.find { alert -> words().all { it.matcher(alert).matches() } }
        }

    /** For an app in the background. In front, one that alerts by mistake may not show it. */
    private fun assertNextCheckDoesNotAlert() {
        expectCheck()
        Thread.sleep(CHANGE_SHOWN_MILLIS)
        assertEquals("Alerts", emptyList<String>(), phone.alerts)
    }

    @Test
    @ExpectedToFail("#116")
    fun hoursAhead() {
        openWithWork()
        // The user's choice and not the app's, so that this also shows which way is followed.
        val best = Way("victoria", leaveAt = inMinutes(139), arriveAt = inMinutes(160))
        val chosen = Way("73", leaveAt = inMinutes(129), arriveAt = inMinutes(155))
        planToWork(best, chosen, arriveBy = inMinutes(165))
        trip.expectSelected(best)
        trip.select(chosen)
        trip.expectSelected(chosen)
        trip.follow()

        trip.expectFollowed(chosen.leaveAt!!)
    }

    /** That checking stops too is in [followingEnds]. */
    @Test
    @ExpectedToFail("#116")
    fun cancelling() {
        openWithWork()
        val leaveAt = now().plusSeconds(180)
        followToWork(Way("73", leaveAt, arriveAt = inMinutes(40)))
        cancelFromNotification()

        Thread.sleep(Duration.between(now(), leaveAt.plusSeconds(30)).toMillis().coerceAtLeast(0))
        assertFalse("An alarm sounds", phone.soundsAnAlarm)
        assertFalse("An alarm is set", phone.systemAlarmIsSet)
    }

    private fun cancelFromNotification() {
        phone.goHome()
        phone.tapInNotification(TripWords.followed, "Cancel")
        phone.expect("no alarm") { Unit.takeIf { !phone.systemAlarmIsSet } }
        phone.shell("cmd statusbar collapse")
    }

    @Test
    @ExpectedToFail("#118")
    fun theLiveBusAppears() {
        openWithWork()
        val planned = Way("73", leaveAt = inMinutes(20), arriveAt = inMinutes(60), walkMinutes = 6)
        followToWork(planned)
        phone.letBusesArrive("73" to Duration.between(now(), planned.departsAt!!.plusMinutes(3)).seconds.toInt())

        trip.expectFollowed(planned.leaveAt!!.plusMinutes(3), millis = CHECKED_WITHIN_MILLIS)
    }

    @Test
    @ExpectedToFail("#118")
    fun noNetwork() {
        openWithWork()
        val way = Way("73", leaveAt = inMinutes(45), arriveAt = inMinutes(70))
        followToWork(way)
        val lastChecked = now()
        phone.loseNetwork()
        expectCheck()
        // By now an app that also counts failed checks, of which there is one every 5 minutes, says less.
        Thread.sleep(Duration.between(now(), lastChecked.plusMinutes(8)).toMillis().coerceAtLeast(0))

        trip.expectFollowed(way.leaveAt!!)
        phone.expect("how long ago the app checked") {
            val minutes = ChronoUnit.MINUTES.between(lastChecked, now())
            phone.nodes().find { it.says(TripWords.checkedAgo(minutes - 1..minutes + 1)) }
        }
    }

    @Test
    @ExpectedToFail("#118")
    fun anotherWayBecomesFaster() {
        openWithWork()
        val bus = Way("73", leaveAt = inMinutes(40), arriveAt = inMinutes(70))
        followToWork(bus, arriveBy = inMinutes(80))
        phone.goHome()
        phone.letWaysBe(Way("victoria", leaveAt = inMinutes(52), arriveAt = inMinutes(75)), bus)

        assertNextCheckDoesNotAlert()
        trip.expectFollowed(bus.leaveAt!!, line = "73")
    }

    @Test
    @ExpectedToFail("#118")
    fun theLineIsSuspended() {
        val bus = followTubeUntilSuspended()

        trip.expectFollowed(bus.leaveAt!!, line = "73", millis = CHECKED_WITHIN_MILLIS)
    }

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
    @ExpectedToFail("#118")
    fun tubeToBus() {
        val bus = followTubeUntilSuspended()
        phone.goHome()

        expectAlert { listOf(containing("73"), leavingAt(bus.leaveAt!!), TripWords.stillInTime) }
    }

    @Test
    @ExpectedToFail("#118")
    fun aLittleMoreTime() {
        openWithWork()
        val leaveAt = inMinutes(40)
        followToWork(Way("73", leaveAt, arriveAt = inMinutes(70)))
        phone.goHome()
        phone.letWaysBe(Way("73", leaveAt.plusMinutes(4), arriveAt = inMinutes(74)))

        assertNextCheckDoesNotAlert()
        trip.expectFollowed(leaveAt.plusMinutes(4))
    }

    @Test
    @ExpectedToFail("#118")
    fun tooLateToArriveInTime() {
        openWithWork()
        val arriveBy = inMinutes(75)
        followToWork(Way("victoria", leaveAt = inMinutes(40), arriveAt = inMinutes(70)), arriveBy = arriveBy)
        phone.letWaysBe(Way("73", leaveAt = null, arriveAt = arriveBy.plusMinutes(8)))
        phone.goHome()

        expectAlert(containing("73"), TripWords.leaveNow, TripWords.minutesLate(8))
    }

    @Test
    @ExpectedToFail("#118")
    fun noWayLeft() {
        openWithWork()
        followToWork(Way("victoria", leaveAt = inMinutes(40), arriveAt = inMinutes(70)))
        phone.goHome()
        phone.suspendLine("victoria")

        expectAlert(TripWords.noWayLeft)
    }

    @Test
    @ExpectedToFail("#116")
    fun threeMinutesAtHome() {
        openWithHomeAndWork()
        // Long enough to follow it before the alarm is due.
        val leaveAt = now().plusMinutes(7)
        followFromHomeToWork(Way("73", leaveAt, arriveAt = inMinutes(40)))

        phone.assertSoundsAt(leaveAt.minusMinutes(3))
        trip.expectFollowed(leaveAt)
    }

    @Test
    @ExpectedToFail("#116")
    fun alreadyNearlyTime() {
        openWithHomeAndWork()
        val leaveAt = now().plusSeconds(175)
        followFromHomeToWork(Way("73", leaveAt, arriveAt = inMinutes(40)))

        phone.assertSoundsAt(leaveAt)
    }

    @Test
    @ExpectedToFail("#117")
    fun atAParty() {
        trip.open()
        trip.setPlace("Home", Address.EXAMPLE_ROAD)
        val leaveAt = inMinutes(40)
        phone.letWaysBe(Way("73", leaveAt, arriveAt = inMinutes(70)))
        trip.choose("Home")

        expectAlarmAt(leaveAt.minusMinutes(10))
    }

    /** On the page with the ways. */
    private fun expectAlarmAt(time: LocalDateTime) = phone.expect("an alarm at $time") {
        phone.nodes().find { it.says(alarmAt(time)) }
    }

    private fun alarmAt(time: LocalDateTime) = containing("alarm", at = time)

    @Test
    @ExpectedToFail("#117")
    fun currentLocationIsHome() {
        openWithHomeAndWork()
        val home = Address.EXAMPLE_ROAD.position
        val fortyMetresNorth = 0.00036
        phone.setPosition(Position(home.latitude + fortyMetresNorth, home.longitude))
        trip.reopen()
        val leaveAt = inMinutes(40)
        planToWork(Way("73", leaveAt, arriveAt = inMinutes(70)))

        expectAlarmAt(leaveAt.minusMinutes(3))
    }

    @Test
    @ExpectedToFail("#117")
    fun rememberedForAPlace() {
        openWithHomeAndWork()
        val leaveAt = inMinutes(40)
        phone.letWaysBe(Way("73", leaveAt, arriveAt = inMinutes(70)))
        trip.choose("Home")
        startFromWork()
        expectAlarmAt(leaveAt.minusMinutes(10))
        phone.expect("an alarm at 5 minutes before $leaveAt, by the button for less time") {
            phone.nodes().find { it.says(alarmAt(leaveAt.minusMinutes(5))) }
                ?: null.also { phone.tapDescriptionIfShown(TripWords.LESS_TIME_TO_GET_OUT) }
        }
        trip.reopen()
        trip.choose("Home")

        // Still from the current location, which is at no saved place.
        expectAlarmAt(leaveAt.minusMinutes(10))
        startFromWork()
        expectAlarmAt(leaveAt.minusMinutes(5))
    }

    private fun startFromWork() {
        val before = planner.requests().size
        trip.startFrom("Work")
        phone.expect("a request for a journey from Work") {
            planner.requests().drop(before).find { it.from.isNear(Address.SAMPLE_STREET.position) }
        }
    }

    @Test
    @ExpectedToFail("#116")
    fun processKilled() {
        openWithWork()
        val leaveAt = now().plusMinutes(13)
        followToWork(Way("73", leaveAt, arriveAt = inMinutes(50)))
        phone.goHome()
        phone.killApp()

        phone.assertSoundsAt(leaveAt.minusMinutes(10))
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

    /** `on-device-data`. */
    @Test
    @ExpectedToFail("#118")
    fun followingEnds() {
        trip.open()
        trip.setPlace("Home", Address.EXAMPLE_ROAD)
        val way = Way("73", leaveAt = inMinutes(50), arriveAt = inMinutes(80))
        phone.letWaysBe(way)
        trip.choose("Home")
        trip.expectSelected(way)
        trip.follow()
        // Otherwise an app that never checks would pass for one that has stopped.
        expectCheck()
        cancelFromNotification()
        val before = planner.requests().size

        Thread.sleep(CHECKED_WITHIN_MILLIS)
        val sent = planner.requests().drop(before).filter { it.to.isNear(Address.EXAMPLE_ROAD.position) }
        assertEquals("Requests with Home", emptyList<Any>(), sent)
    }

    /** `look-and-feel`. */
    @Test
    @ExpectedToFail("#116")
    fun aJourneyLaterToday() {
        openWithWork()
        val leaveAt = inMinutes(129)
        followToWork(Way("73", leaveAt, arriveAt = inMinutes(160)))
        phone.goHome()
        phone.openApp()

        phone.expectWords(containing("leave", at = leaveAt))
        phone.expectWords(containing("Work"))
        assertFalse("The journey leaves room for the first screen", phone.shows(TripWords.GET_TO))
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
        /**
         * The app checks at least every 5 minutes in the last hour. If the issue that builds this lets the app under
         * test check more often, this can be shorter too.
         */
        const val CHECKED_WITHIN_MILLIS = 330_000L

        /** Longer than the app takes to act on TfL's answer. */
        const val CHANGE_SHOWN_MILLIS = 10_000L
    }
}
