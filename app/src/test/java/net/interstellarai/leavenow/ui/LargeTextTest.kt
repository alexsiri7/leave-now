package net.interstellarai.leavenow.ui

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.unit.toSize
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.alarm.Cause
import net.interstellarai.leavenow.alarm.Change
import net.interstellarai.leavenow.alarm.ChangedPlanScreen
import net.interstellarai.leavenow.alarm.FollowedJourneyScreen
import net.interstellarai.leavenow.alarm.TripScreen
import net.interstellarai.leavenow.alarm.journeyLeavingIn
import net.interstellarai.leavenow.alarm.tripByBus
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LargeTextTest {
    @get:Rule
    val shown = ShownTexts()

    private fun string(id: Int, vararg values: Any) = RuntimeEnvironment.getApplication().getString(id, *values)

    private val SemanticsNode.isWholeInWindow get() = boundsInRoot.size == size.toSize() && size.height > 0

    private fun SemanticsNode.bottom() = positionInRoot.y + size.height

    private fun assertShowsJourneyTitleAboveButton() {
        val now = Clock.System.now()
        val caption = string(R.string.journey_leave_at)
        for (fontScale in listOf(1f, 2f)) {
            for ((leaveIn, titleStart, button) in listOf(
                Triple(129.minutes, "Leave ", R.string.alarm_stop_following),
                Triple(40.minutes, "Leave in ", R.string.alarm_stop_following),
                Triple(39.minutes, "No way left", R.string.alarm_stop_following),
                Triple(0.minutes, "Leave now", R.string.alarm_stop_alarm),
            )) {
                val journey = journeyLeavingIn(leaveIn, now).start(now)!!.copy(noWay = titleStart == "No way left")
                val texts = shown(fontScale) {
                    FollowedJourneyScreen(journey, mayBeLate = leaveIn > Duration.ZERO, {}, {}, {})
                }
                // Not the caption, which the title replaces for a screen reader.
                val title = texts.entries.single { it.key.startsWith(titleStart) && it.key != caption }.value
                assertTitleAboveButton("at $fontScale, $titleStart", title, texts.getValue(string(button)))
            }
        }
    }

    private fun assertTitleAboveButton(description: String, title: SemanticsNode, button: SemanticsNode) {
        assertTrue("$description is at ${title.boundsInRoot}", title.isWholeInWindow)
        assertTrue("$description: its button is at ${button.boundsInRoot}", button.isWholeInWindow)
        assertTrue("$description: the button is over it", button.boundsInRoot.top >= title.bottom())
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun `a small phone shows when to leave for a journey above the button, also with large text`() =
        assertShowsJourneyTitleAboveButton()

    @Test
    @Config(qualifiers = "w320dp-h240dp-xhdpi")
    fun `a tiny window shows when to leave for a journey above the button, also with large text`() =
        assertShowsJourneyTitleAboveButton()

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun `a small phone shows the current step of a trip above the button, also with large text`() {
        for (fontScale in listOf(1f, 2f)) {
            val texts = shown(fontScale) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    TripScreen(tripByBus(Clock.System.now()), fix = null, calls = null, {}, {}, {}, {})
                }
            }
            assertTitleAboveButton("at $fontScale", texts.getValue("Walk to Angel, 5 min"), texts.getValue(string(R.string.trip_end)))
        }
    }

    private fun changedPlan(fontScale: Float): Map<String, SemanticsNode> {
        val now = Clock.System.now()
        val before = journeyLeavingIn(60.minutes, now)
        val change = Change(Change.Kind.TakeOther, Cause(Cause.Kind.Stopped, "Victoria", "Suspended"), before.leaveAt)
        val journey = before.copy(leaveAt = before.leaveAt - 20.minutes)
        return shown(fontScale) { ChangedPlanScreen(journey, change, now, mayBeLate = true, {}, {}, {}, {}) }
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun `a small phone shows what to take now above both buttons, also with large text`() {
        for (fontScale in listOf(1f, 2f)) {
            val texts = changedPlan(fontScale)
            val title = texts.getValue(string(R.string.change_take_other, "73"))
            for (button in listOf(R.string.change_got_it, R.string.journey_other_ways)) {
                assertTitleAboveButton("at $fontScale", title, texts.getValue(string(button)))
            }
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h240dp-xhdpi")
    fun `a tiny window shows both buttons of a changed plan, also with large text`() {
        for (fontScale in listOf(1f, 2f)) {
            val texts = changedPlan(fontScale)
            for (button in listOf(R.string.change_got_it, R.string.journey_other_ways)) {
                val node = texts.getValue(string(button))
                assertTrue("at $fontScale: ${node.boundsInRoot}", node.isWholeInWindow)
            }
        }
    }
}
