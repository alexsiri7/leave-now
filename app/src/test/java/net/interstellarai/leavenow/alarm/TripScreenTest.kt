package net.interstellarai.leavenow.alarm

import android.Manifest
import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.tfl.LineRoute
import net.interstellarai.leavenow.tfl.Stop
import net.interstellarai.leavenow.tfl.london
import net.interstellarai.leavenow.ui.ShownTexts
import net.interstellarai.leavenow.ui.clockTime
import net.interstellarai.leavenow.ui.press
import net.interstellarai.leavenow.ui.text
import net.interstellarai.leavenow.ui.texts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TripScreenTest {
    @get:Rule
    val shown = ShownTexts()

    @get:Rule
    val folder = TemporaryFolder()

    private val now = Clock.System.now()
    private val app get() = RuntimeEnvironment.getApplication()
    private val alarms by lazy {
        Alarms(alarmStore(folder.root), journeyStore(folder.root), tripStore(folder.root), { true }, { now })
    }
    private val alarm by lazy { AlarmViewModel(alarms, { emptySet() }, {}) }

    private fun page(): List<SemanticsNode> {
        val trip = alarms.current.value as ActiveTrip
        return shown.nodes {
            CompositionLocalProvider(LocalInspectionMode provides true) { TripScreen(trip, alarm, emptyTripMap(), fix = null) }
        }
    }

    private fun List<SemanticsNode>.current() =
        single { it.config.getOrNull(SemanticsProperties.StateDescription) == app.getString(R.string.trip_current_step) }.texts()

    private fun List<SemanticsNode>.press(label: Int) = single { it.text == app.getString(label) }.press()

    /** On a phone, and in a window wide enough for two columns. */
    private fun assertFollowsTrip() {
        alarm.start(tripByBus(now))
        val walking = page()
        val texts = walking.mapNotNull { it.text }
        val arrival = "Expected arrival ${app.clockTime(now + 20.minutes, london)}"
        assertTrue("$texts", texts.containsAll(listOf("Walk to Angel, 5 min", "Off at Victoria", "Walk to Work", arrival)))
        assertTrue(walking.any { it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf("Map of the journey to Work by 73") })
        assertTrue("${walking.current()}", "Walk to Angel" in walking.current())

        walking.press(R.string.trip_next_step)
        val waiting = page()
        assertTrue(waiting.any { it.text == "73, off at Victoria" })
        assertTrue(waiting.any { it.text == "Leaves Angel at ${app.clockTime(now + 6.minutes, london)}" })
        assertTrue("${waiting.current()}", "Off at Victoria" in waiting.current())

        waiting.press(R.string.trip_step_back)
        assertTrue("Walk to Angel" in page().current())
        page().press(R.string.trip_end)
        assertNull(alarms.current.value)
    }

    @Test
    fun `it shows the current step among all, the map and the arrival, and its buttons change the step and end the trip`() =
        assertFollowsTrip()

    @Test
    @Config(qualifiers = "w1000dp-h600dp-mdpi")
    fun `a wide window does the same`() = assertFollowsTrip()

    @Test
    fun `without precise location it says so, with the way to allow it`() {
        alarm.start(tripByBus(now))
        val note = app.getString(R.string.trip_without_location)
        val without = page().mapNotNull { it.text }
        assertTrue("$without", note in without && app.getString(R.string.location_allow) in without)

        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        assertTrue(note !in page().mapNotNull { it.text })
    }

    @Test
    fun `it says how many stops away the bus is while the user waits, and not once they ride it`() {
        val stops = (0..5).map { Stop(listOf("STOP$it"), "$it", metresAlong(it * 400 - 1_200)) }.map {
            when (it.name) {
                "3" -> it.copy(name = "Angel")
                "5" -> it.copy(name = "Victoria")
                else -> it
            }
        }
        val route = listOf(LineRoute("73", stops))
        val calls = BusCalls("LTZ1505", stops.drop(1).withIndex().associate { (index, stop) -> stop.ids.single() to now + (index + 1).minutes }, route, now)
        val trip = tripByBus(now).copy(current = 1, routes = mapOf("73" to route), live = ActiveTrip.Live(1, now + 3.minutes, "LTZ1505"))
        fun texts(trip: ActiveTrip) = shown.nodes {
            CompositionLocalProvider(LocalInspectionMode provides true) { TripScreen(trip, null, calls, {}, {}, {}, {}) }
        }.flatMap { listOfNotNull(it.text) + it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }

        val withBus = "Map of the journey to Work by 73, with about where the bus is"
        val waiting = texts(trip)
        assertTrue("$waiting", "2 stops away" in waiting && withBus in waiting)
        val riding = texts(trip.copy(isRiding = true, live = null, vehicleId = "LTZ1505"))
        assertTrue("$riding", riding.none { "stops away" in it } && withBus in riding)
    }

    @Test
    fun `the way back to the trip says the step and the arrival`() {
        val texts = shown { AlarmBar(tripByBus(now), mayBeLate = false) {} }.keys
        assertEquals(setOf("Walk to Angel, 5 min", "Work, expected arrival ${app.clockTime(now + 20.minutes, london)}"), texts)
    }
}
