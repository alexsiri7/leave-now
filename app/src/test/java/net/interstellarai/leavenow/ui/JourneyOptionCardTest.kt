package net.interstellarai.leavenow.ui

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import net.interstellarai.leavenow.alarm.AlarmSession
import net.interstellarai.leavenow.journey.LiveDepartures
import net.interstellarai.leavenow.journey.OptionCard
import net.interstellarai.leavenow.journey.Screen
import net.interstellarai.leavenow.journey.briskSettings
import net.interstellarai.leavenow.journey.judgedWith
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.Journey
import net.interstellarai.leavenow.tfl.JourneyLeg
import net.interstellarai.leavenow.tfl.Line
import net.interstellarai.leavenow.tfl.Stop
import net.interstellarai.leavenow.tfl.TransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class JourneyOptionCardTest {
    @get:Rule
    val shown = ShownTexts()

    private val alarms = mutableListOf<AlarmSession>()

    /** After a walk of 5 minutes with 1 of buffer. Presses everything once, and gives the texts. */
    private fun shownWithBuses(tfls: Duration, earlier: Duration): List<String> {
        // Half a minute more, so that no minute passes during the test.
        val now = Clock.System.now() - 30.seconds
        val ride = JourneyLeg.Ride(
            "73 bus to Victoria", now + tfls, null, now + 40.minutes,
            Stop(listOf("490000129D"), "King's Cross"), Stop(listOf("490000248Z"), "Victoria"),
            Line(TransportMode.BUS, "73", "73"), JourneyLeg.Service(TransportMode.BUS, "73", "Outbound"),
        )
        val walk = JourneyLeg.Walk("Walk to King's Cross", 525.0, 15.minutes)
        val bus = Departure(listOf("73"), "Victoria", listOf("Stop D"), now + earlier, lineIds = listOf("73"))
        val live = LiveDepartures(listOf(bus), emptyMap(), now)
        val option = Journey(now, now + 40.minutes, listOf(walk, ride)).judgedWith(briskSettings, emptyList(), live)
        val nodes = shown.nodes {
            OptionCard(
                option, isSelected = false, Screen.Results.Live(live), statuses = emptyMap(), now,
                onSelect = {}, onOpenSettings = {}, onStartAlarm = { alarms += it },
            )
        }
        nodes.mapNotNull { it.config.getOrNull(SemanticsActions.OnClick) }.forEach { it.action!!() }
        return nodes.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
    }

    @Test
    fun `an option says when to leave, and how much earlier than TfL's choice another departure is, with one alarm`() {
        val texts = shownWithBuses(tfls = 12.minutes, earlier = 8.minutes)

        val expected = listOf("Leave in 6 min", "4 min earlier than TfL", "Victoria · Stop D", "Leave in 2")
        assertTrue("$texts", texts.containsAll(expected))
        assertEquals(listOf(listOf("73")), alarms.map { it.followed.departure.lines })
    }

    @Test
    fun `an option whose departure cannot be caught says so instead of when to leave`() {
        val texts = shownWithBuses(tfls = 3.minutes, earlier = 2.minutes)

        assertTrue("$texts", "You cannot catch this departure at your pace." in texts)
        assertTrue("$texts", texts.none { it.startsWith("Leave") })
        assertEquals(emptyList<AlarmSession>(), alarms)
    }
}
