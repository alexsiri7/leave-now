package net.interstellarai.leavenow.ui

import android.app.Application
import android.os.Looper
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.alarm.AlarmCard
import net.interstellarai.leavenow.alarm.AlarmSession
import net.interstellarai.leavenow.alarm.alarmDueIn
import net.interstellarai.leavenow.stops.BoardState
import net.interstellarai.leavenow.stops.DepartureRow
import net.interstellarai.leavenow.stops.HomeRow
import net.interstellarai.leavenow.stops.SavedStop
import net.interstellarai.leavenow.stops.TimeLine
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.TransportMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LargeTextTest {
    private var activity: ActivityController<ComponentActivity>? = null

    @After
    fun close() {
        activity?.close()
    }

    /** The texts on the screen, by what they say. */
    private fun shown(fontScale: Float = 1f, content: @Composable () -> Unit): Map<String, SemanticsNode> {
        close()
        RuntimeEnvironment.setFontScale(fontScale)
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).also { activity = it }
        controller.get().setTheme(android.R.style.Theme_Material_NoActionBar)
        controller.setup()
        controller.get().setContent { LeaveNowTheme(content) }
        shadowOf(Looper.getMainLooper()).idle()
        val composeView = controller.get().findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup
        return (composeView.getChildAt(0) as RootForTest).semanticsOwner
            .getAllSemanticsNodes(mergingEnabled = false)
            .mapNotNull { node -> node.config.getOrNull(SemanticsProperties.Text)?.let { it.single().text to node } }
            .toMap()
    }

    private fun string(id: Int, vararg values: Any) = RuntimeEnvironment.getApplication().getString(id, *values)

    private fun alarm(
        line: String,
        mode: TransportMode,
        destination: String? = "Victoria",
        arrivesIn: Duration = 11.minutes + 30.seconds,
    ): AlarmSession {
        val now = Clock.System.now()
        val session = alarmDueIn(6.minutes, now)
        val departure =
            session.followed.departure.copy(lines = listOf(line), destination = destination, time = now + arrivesIn)
        return session.copy(mode = mode, followed = session.followed.copy(departure = departure))
    }

    private fun shownAlarm(session: AlarmSession, fontScale: Float = 1f, mayBeLate: Boolean = false) =
        shown(fontScale) { AlarmCard(session, mayBeLate, onEnd = {}) }

    private fun SemanticsNode.linesOfText(): List<String> {
        val results = mutableListOf<TextLayoutResult>()
        config[SemanticsActions.GetTextLayoutResult].action!!(results)
        val layout = results.single()
        return (0 until layout.lineCount).map {
            layout.layoutInput.text.text.substring(layout.getLineStart(it), layout.getLineEnd(it)).trim()
        }
    }

    @Test
    fun `no line's name breaks inside a word on the alarm card`() {
        for (fontScale in listOf(1f, 1.15f, 1.3f, 2f)) {
            for ((mode, names) in lines) {
                for (line in names) {
                    val badge = shownAlarm(alarm(line, mode, destination = "Brixton"), fontScale).getValue(line)
                    assertEquals("at $fontScale", line, badge.linesOfText().joinToString(" "))
                }
            }
        }
    }

    @Test
    fun `the alarm card has its button beside the departure, and below it with large text`() {
        val session = alarm("73", TransportMode.BUS)
        fun isButtonBelow(fontScale: Float): Boolean {
            val texts = shownAlarm(session, fontScale)
            val departure = texts.getValue("to Victoria arrives in 11 min").boundsInRoot
            return texts.getValue(string(R.string.alarm_cancel)).boundsInRoot.top >= departure.bottom
        }

        assertEquals(listOf(false, false, true, true), listOf(1f, 1.3f, 1.5f, 2f).map(::isButtonBelow))
    }

    @Test
    @Config(qualifiers = "w320dp-h240dp-xhdpi")
    fun `an alarm card too tall for the window still shows when to leave, and a button beside it`() {
        for (fontScale in listOf(1f, 2f)) {
            val texts = shownAlarm(alarm("73", TransportMode.BUS), fontScale, mayBeLate = true)

            val title = texts.entries.single { it.key.startsWith("Leave in") }.value
            assertTrue("at $fontScale, the title is at ${title.positionInRoot}", title.positionInRoot.y >= 0)
            if (fontScale == 1f) {
                val button = texts.getValue(string(R.string.alarm_cancel))
                assertEquals(button.size.height.toFloat(), button.boundsInRoot.height)
            }
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h240dp-xhdpi")
    fun `an alarm card too tall for the window does not draw the button below over its texts`() {
        val texts = shownAlarm(alarm("73", TransportMode.BUS), fontScale = 2f, mayBeLate = true)

        val button = texts.getValue(string(R.string.alarm_cancel))
        for ((text, node) in texts - string(R.string.alarm_cancel)) {
            // Not boundsInRoot, which is cut off at the window.
            val bottom = node.positionInRoot.y + node.size.height
            assertTrue("$text ends at $bottom, the button is at ${button.positionInRoot}", button.positionInRoot.y >= bottom)
        }
    }

    private fun bus(line: String, secondsLeft: Long, catchable: Boolean) = BoardState.Row(
        Departure(listOf(line), "Victoria", emptyList(), Clock.System.now() + secondsLeft.seconds),
        secondsLeft,
        catchable,
        minutesToLeave = if (catchable) secondsLeft / 60 - 5 else null,
    )

    @Test
    fun `a departure row has its button beside the line, and below it with large text`() {
        fun isButtonBelow(fontScale: Float): Boolean {
            val texts = shown(fontScale) { DepartureRow(bus("73", 420, catchable = true), TransportMode.BUS, {}) }
            val button = texts.getValue(string(R.string.leave_in_short, 2)).boundsInRoot
            return button.top >= texts.getValue("73").boundsInRoot.bottom
        }

        assertEquals(listOf(false, false, true, true), listOf(1f, 1.3f, 1.5f, 2f).map(::isButtonBelow))
    }

    @Test
    fun `badges and labels on a crowded line of time do not overlap`() {
        val rows = List(40) { bus("N$it", secondsLeft = 120L + it * 20, catchable = it > 8) }
        for (fontScale in listOf(1f, 2f)) {
            val texts = shown(fontScale) { TimeLine(rows, TransportMode.BUS, walkSeconds = 300) }
                .filterValues { it.layoutInfo.isPlaced }

            val shownBadges = texts.keys.count { it.startsWith("N") && it != "Now" }
            assertTrue("$shownBadges badges at $fontScale", shownBadges in 5..39)
            val bounds = texts.mapValues { it.value.boundsInRoot }.toList()
            for ((index, one) in bounds.withIndex()) {
                for (other in bounds.drop(index + 1)) {
                    assertFalse("$one overlaps $other at $fontScale", one.second.overlaps(other.second))
                }
            }
        }
    }

    @Test
    fun `a line of time can be shown however far away the stop is`() {
        val texts = shown { TimeLine(listOf(bus("73", 420, catchable = false)), TransportMode.BUS, walkSeconds = 5_000_000) }

        assertTrue("73" in texts)
    }

    @Test
    fun `a saved stop has its minutes to leave beside its name, and below it with large text`() {
        val stop = SavedStop("490000129D", "Islington Green", 51.5, -0.1, TransportMode.BUS, 240, 0)
        val departure = Departure(listOf("73"), "Oxford Circus", emptyList(), Clock.System.now())
        fun areMinutesBelow(fontScale: Float): Boolean {
            val texts = shown(fontScale) { HomeRow(stop, BoardState.ToLeave.In(2, departure), {}) }
            val name = texts.getValue("Islington Green").boundsInRoot
            return texts.getValue(string(R.string.board_minutes, 2)).boundsInRoot.top >= name.bottom
        }

        assertEquals(listOf(false, false, true, true), listOf(1f, 1.3f, 1.5f, 2f).map(::areMinutesBelow))
    }

    @Test
    fun `beside its badge, the alarm card says where the departure goes and when it arrives, as far as known`() {
        fun assertSays(text: String, destination: String?, arrivesIn: Duration) {
            val texts = shownAlarm(alarm("73", TransportMode.BUS, destination, arrivesIn)).keys
            assertTrue("$text in $texts", text in texts)
        }

        assertSays("to Victoria arrives in 11 min", "Victoria", 11.minutes + 30.seconds)
        assertSays("to Victoria is due", "Victoria", 30.seconds)
        assertSays("arrives in 11 min", null, 11.minutes + 30.seconds)
        assertSays("is due", null, 30.seconds)
    }
}
