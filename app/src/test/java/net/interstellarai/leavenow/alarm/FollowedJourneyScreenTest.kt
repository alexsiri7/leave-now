package net.interstellarai.leavenow.alarm

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.alarm.FollowedJourney.Sound
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.tfl.LegPath
import net.interstellarai.leavenow.tfl.LineRoute
import net.interstellarai.leavenow.tfl.Stop
import net.interstellarai.leavenow.tfl.VehicleCall
import net.interstellarai.leavenow.tfl.london
import net.interstellarai.leavenow.ui.ShownTexts
import net.interstellarai.leavenow.ui.clockTime
import net.interstellarai.leavenow.ui.press
import net.interstellarai.leavenow.ui.text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FollowedJourneyScreenTest {
    @get:Rule
    val shown = ShownTexts()

    @get:Rule
    val folder = TemporaryFolder()

    private val now = Clock.System.now()
    private val app get() = RuntimeEnvironment.getApplication()
    private val stop = app.getString(R.string.alarm_stop_alarm)
    private val stopFollowing = app.getString(R.string.alarm_stop_following)
    private val done = app.getString(R.string.alarm_done)

    private fun texts(journey: FollowedJourney, mayBeLate: Boolean = false): Set<String> =
        shown { FollowedJourneyScreen(journey, mayBeLate, {}, {}, {}) }.keys

    @Test
    fun `the button stops the sound and keeps the journey, and then stops following it`() {
        val alarms = Alarms(alarmStore(folder.root), journeyStore(folder.root), tripStore(folder.root), { true }, { now })
        val alarm = AlarmViewModel(alarms, { emptySet() }, {})
        fun press(button: String) {
            val journey = alarms.current.value as FollowedJourney
            shown { FollowedJourneyScreen(journey, alarm, emptyTripMap()) }.getValue(button).press()
        }
        alarm.start(journeyLeavingIn(3.minutes, now))

        press(stop)
        assertEquals(Sound.Stopped, (alarms.current.value as FollowedJourney).sound)
        press(stopFollowing)
        assertNull(alarms.current.value)
    }

    private fun assertShows(texts: Set<String>, vararg expected: String) =
        assertTrue("$texts", texts.containsAll(expected.toList()))

    private fun assertOneButton(label: String, texts: Set<String>) =
        assertEquals(listOf(label), listOf(stop, stopFollowing, done).filter { it in texts })

    @Test
    fun `hours ahead, it says by the clock when to leave, and for where, without a countdown`() {
        val journey = journeyLeavingIn(129.minutes, now).start(now)!!
        val texts = texts(journey)

        val leaveAt = app.clockTime(journey.leaveAt, london)
        assertTrue("$texts", texts.any { it.startsWith("Leave ") && it.endsWith("at $leaveAt") })
        assertTrue("$texts", texts.none { it.startsWith("Leave in") })
        assertShows(texts, "Work", "73", "Alarm at ${app.clockTime(journey.leaveAt - 3.minutes, london)}")
        assertShows(texts, "Planned arrival ${app.clockTime(journey.arrivesAt, london)}")
        assertOneButton(stopFollowing, texts)
    }

    /** On a phone, and in a window wide enough for two columns. */
    private fun assertShowsTripAndAlarm() {
        val journey = journeyLeavingIn(40.minutes, now).start(now)!!
        val ride = journey.leaveAt + 5.minutes
        val steps = listOf(
            FollowedJourney.Step(null, journey.leaveAt, ride, null, "King's Cross"),
            FollowedJourney.Step(journey.rides.single(), ride, ride + 20.minutes, "King's Cross", "Victoria"),
            FollowedJourney.Step(null, ride + 20.minutes, ride + 25.minutes, null, null),
        )
        val texts = texts(journey.copy(steps = steps))
        assertShows(texts, "Walk to King's Cross", "73", "From King's Cross", "Off at Victoria", "Walk to Work", "20 min")
        assertShows(texts, app.clockTime(journey.leaveAt, london), app.clockTime(ride, london))
        assertShows(texts, "Alarm at ${app.clockTime(journey.leaveAt - 3.minutes, london)}")

        val sounded = texts(journey.copy(steps = steps, sound = Sound.Stopped))
        assertShows(sounded, "Alarm went off at ${app.clockTime(journey.alarmAt, london)}")
    }

    @Test
    fun `it shows every step of the trip with its time, and the alarm`() = assertShowsTripAndAlarm()

    @Test
    @Config(qualifiers = "w1000dp-h600dp-mdpi")
    fun `a wide window shows the same`() = assertShowsTripAndAlarm()

    private fun mapAndTexts(journey: FollowedJourney, bus: BusCalls?): List<String> = shown.nodes {
        CompositionLocalProvider(LocalInspectionMode provides true) {
            FollowedJourneyScreen(journey, false, {}, {}, {}, tripMap = TripMapState(bus = bus))
        }
    }.flatMap { listOfNotNull(it.text) + it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }

    /** On a phone, and in a window wide enough for two columns. */
    private fun assertShowsBusOnItsWay() {
        val stops = (0..5).map { Stop(listOf("STOP$it"), "$it", Coordinates(51.5 + it * 0.004, -0.1)) }
        val session = alarmDueIn(6.minutes, now).copy(naptanId = "STOP5")
        val ride = journeyLeavingIn(6.minutes, now).rides.single()
        val path = LegPath(stops.takeLast(2).map { it.coordinates!! }, isTfls = true)
        val journey = journeyLeavingIn(6.minutes, now).copy(
            tracked = session,
            steps = listOf(FollowedJourney.Step(ride, now + 11.minutes, now + 30.minutes, "5", null, listOf(path))),
        )
        val expectedAt = stops.drop(1).withIndex().associate { (index, stop) -> stop.ids.single() to now + (index * 2 + 1).minutes }
        val bus = BusCalls("LTZ1505", expectedAt, listOf(LineRoute("73", stops)), now)

        val live = mapAndTexts(journey, bus)
        assertTrue("$live", live.containsAll(listOf("4 stops away", "Map of the journey to Work by 73, with about where the bus is")))

        val without = listOf(
            mapAndTexts(journey, bus = null),
            mapAndTexts(journey, bus.copy(vehicleId = "LTZ1484")),
            mapAndTexts(journey.copy(tracked = null), bus),
        )
        for (withoutBus in without) {
            assertTrue("$withoutBus", "Map of the journey to Work by 73" in withoutBus)
            assertTrue("$withoutBus", withoutBus.none { "stops away" in it })
        }
        val noWay = mapAndTexts(journey.copy(noWay = true), bus)
        assertTrue("$noWay", noWay.none { it.startsWith("Map of") || "stops away" in it })
    }

    @Test
    fun `the trip is on a map with its live bus, and it says how many stops away that is`() = assertShowsBusOnItsWay()

    @Test
    @Config(qualifiers = "w1000dp-h600dp-mdpi")
    fun `a wide window shows the map and the bus too`() = assertShowsBusOnItsWay()

    private class Visibility : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }

    @Test
    fun `it asks for the bus and the position only while it is visible`() {
        var asked = 0
        var located = 0
        val tripMap = TripMapViewModel(
            loadCalls = { emptyList<VehicleCall>().also { asked++ } },
            loadRoutes = { emptyList() },
            requestsInLastMinute = { 0 },
            readLocation = { LocationResult.Unavailable.also { located++ } },
        )
        val alarms = Alarms(alarmStore(folder.root), journeyStore(folder.root), tripStore(folder.root), { true }, { now })
        val alarm = AlarmViewModel(alarms, { emptySet() }, {})
        val path = LegPath(listOf(Coordinates(51.5, -0.1), Coordinates(51.51, -0.1)), isTfls = true)
        val journey = journeyLeavingIn(6.minutes, now).let {
            val step = FollowedJourney.Step(it.rides.single(), now + 11.minutes, now + 30.minutes, "5", null, listOf(path))
            it.copy(tracked = alarmDueIn(6.minutes, now), steps = listOf(step))
        }
        val page = Visibility().apply { lifecycle.currentState = Lifecycle.State.CREATED }
        shown {
            CompositionLocalProvider(LocalInspectionMode provides true, LocalLifecycleOwner provides page) {
                FollowedJourneyScreen(journey, alarm, tripMap)
            }
        }
        fun assertRequests(expected: Int, state: Lifecycle.State) {
            page.lifecycle.currentState = state
            shown.nodesAfter(Duration.ZERO)
            assertEquals("$state", expected to expected, asked to located)
        }

        assertRequests(0, Lifecycle.State.CREATED)
        assertRequests(1, Lifecycle.State.STARTED)
        assertRequests(1, Lifecycle.State.CREATED)
        // So that one that went on would have asked again.
        shown.nodesAfter(Duration.ofMinutes(1))
        assertRequests(1, Lifecycle.State.CREATED)
        assertRequests(2, Lifecycle.State.STARTED)
    }

    @Test
    fun `within an hour it counts down`() {
        val texts = texts(journeyLeavingIn(59.minutes + 30.seconds, now).start(now)!!)

        assertShows(texts, "Leave in 60 min", "Work")
        assertOneButton(stopFollowing, texts)
    }

    @Test
    fun `while the alarm sounds before the time to leave, it still counts down, and its button stops the sound`() {
        val texts = texts(journeyLeavingIn(2.minutes + 30.seconds, now).copy(sound = Sound.Sounding))

        assertShows(texts, "Leave in 3 min")
        assertOneButton(stop, texts)
    }

    @Test
    fun `from the time to leave it says to leave now, with one button that ends it`() {
        for ((sound, button) in listOf(Sound.Sounding to stop, Sound.Stopped to done, Sound.Unanswered to done)) {
            val texts = texts(journeyLeavingIn(7.minutes, now - 8.minutes).copy(sound = sound))
            assertShows(texts, app.getString(R.string.alarm_leave_now), "Work")
            assertOneButton(button, texts)
        }
    }

    /** "From being told to leave" of `on-the-way`. */
    @Test
    fun `from the time to leave, once silent, the button goes on with the same way as a trip`() {
        val alarms = Alarms(alarmStore(folder.root), journeyStore(folder.root), tripStore(folder.root), { true }, { now })
        val alarm = AlarmViewModel(alarms, { emptySet() }, {})
        val steps = tripByBus(now).steps
        alarm.start(journeyLeavingIn(0.minutes, now).withGoal().copy(steps = steps))
        fun page(): Map<String, SemanticsNode> {
            val journey = alarms.current.value as FollowedJourney
            return shown {
                CompositionLocalProvider(LocalInspectionMode provides true) { FollowedJourneyScreen(journey, alarm, emptyTripMap()) }
            }
        }
        assertTrue(app.getString(R.string.trip_start) !in page())

        page().getValue(stop).press()
        assertTrue(done !in page())
        page().getValue(app.getString(R.string.trip_start)).press()
        val trip = alarms.current.value as ActiveTrip
        assertEquals(steps.map { it.ride?.name }, trip.steps.map { it.ride?.name })
        assertEquals(0, trip.current)
    }

    @Test
    fun `an alarm that may be late says why, with the way to allow it`() = assertShows(
        texts(journeyLeavingIn(40.minutes, now).start(now)!!, mayBeLate = true),
        app.getString(R.string.alarm_needs_exact_alarms),
        app.getString(R.string.alarm_open_exact_alarm_settings),
    )

    @Test
    fun `the way back to the journey says when to leave, by what and for where`() {
        val journey = journeyLeavingIn(40.minutes, now).start(now)!!
        assertEquals(setOf("Leave in 40 min", "Work", "73"), shown { AlarmBar(journey, mayBeLate = false) {} }.keys)
    }

    @Test
    fun `with no way left it says so in place of the time to leave, and keeps the alarm and its button`() {
        val journey = journeyLeavingIn(40.minutes, now).start(now)!!.copy(noWay = true)
        val texts = texts(journey)

        assertShows(texts, "No way left to get to Work", "Alarm at ${app.clockTime(journey.leaveAt - 3.minutes, london)}")
        assertTrue("$texts", texts.none { it.startsWith("Leave") || it == "73" })
        assertOneButton(stopFollowing, texts)
        assertEquals(setOf("No way left to get to Work"), shown { AlarmBar(journey, mayBeLate = false) {} }.keys)
    }

    @Test
    fun `it says how late the journey arrives, and how long ago it was checked when that fails`() {
        val journey = journeyLeavingIn(40.minutes, now).let { it.withGoal(arriveBy = it.arrivesAt - 8.minutes) }
            .copy(checkedAt = now - 12.minutes - 5.seconds, triedAt = now)
        val late = "Planned arrival ${app.clockTime(journey.arrivesAt, london)}, 8 min late"

        assertShows(texts(journey), late, "Last checked 12 min ago")
        assertShows(shown { AlarmBar(journey, mayBeLate = false) {} }.keys, late, "Last checked 12 min ago")
    }
}
