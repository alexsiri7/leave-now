package net.interstellarai.leavenow.ui

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.alarm.AlarmScreen
import net.interstellarai.leavenow.alarm.AlarmSession
import net.interstellarai.leavenow.alarm.Cause
import net.interstellarai.leavenow.alarm.Change
import net.interstellarai.leavenow.alarm.ChangedPlanScreen
import net.interstellarai.leavenow.alarm.FollowedJourneyScreen
import net.interstellarai.leavenow.alarm.TripScreen
import net.interstellarai.leavenow.alarm.alarmDueIn
import net.interstellarai.leavenow.alarm.droppedAlarmDueIn
import net.interstellarai.leavenow.alarm.journeyLeavingIn
import net.interstellarai.leavenow.alarm.tripByBus
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.stops.BoardState
import net.interstellarai.leavenow.stops.DepartureRow
import net.interstellarai.leavenow.stops.HomeRow
import net.interstellarai.leavenow.stops.SavedStop
import net.interstellarai.leavenow.stops.TimeLine
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.walk.wholeMinutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import kotlin.time.Duration.Companion.seconds

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LargeTextTest {
    @get:Rule
    val shown = ShownTexts()

    private fun string(id: Int, vararg values: Any) = RuntimeEnvironment.getApplication().getString(id, *values)

    private fun alarm(
        line: String,
        mode: TransportMode,
        destination: String = "Victoria",
    ): AlarmSession {
        val now = Clock.System.now()
        val session = alarmDueIn(6.minutes, now)
        val departure =
            session.followed.departure.copy(lines = listOf(line), destination = destination, time = now + 11.minutes + 30.seconds)
        return session.copy(mode = mode, followed = session.followed.copy(departure = departure))
    }

    private fun shownAlarm(session: AlarmSession, fontScale: Float = 1f, mayBeLate: Boolean = false) =
        shown(fontScale) { AlarmScreen(session, mayBeLate, board = null, {}, {}, {}) }

    @Test
    fun `no line's name breaks inside a word on the alarm screen`() {
        for (fontScale in listOf(1f, 1.15f, 1.3f, 2f)) {
            for ((mode, names) in lines) {
                for (line in names) {
                    val badge = shownAlarm(alarm(line, mode, destination = "Brixton"), fontScale).getValue(line)
                    assertEquals("at $fontScale", line, badge.linesOfText().joinToString(" "))
                }
            }
        }
    }

    private val SemanticsNode.isWholeInWindow get() = boundsInRoot.size == size.toSize() && size.height > 0

    private fun SemanticsNode.bottom() = positionInRoot.y + size.height

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun `a small phone shows when to leave, the age of the data and the button without scrolling`() {
        val session = alarm("73", TransportMode.BUS).copy(lastRefreshFailed = true)
        val texts = shownAlarm(session)

        for (start in listOf("Leave in ", "TfL data is", string(R.string.alarm_cancel))) {
            val node = texts.entries.single { it.key.startsWith(start) }.value
            assertTrue("$start is at ${node.boundsInRoot}", node.isWholeInWindow)
        }
    }

    private fun assertShowsTitleAboveButton() {
        for (fontScale in listOf(1f, 2f)) {
            for ((leaveIn, titleStart, endsAlarm) in listOf(
                Triple(6.minutes, "Leave in ", R.string.alarm_cancel),
                Triple(0.minutes, "Leave now", R.string.alarm_stop_alarm),
            )) {
                val session = alarmDueIn(leaveIn, Clock.System.now())
                val texts = shownAlarm(session.tick(session.startedAt), fontScale, mayBeLate = leaveIn > Duration.ZERO)

                val title = texts.entries.single { it.key.startsWith(titleStart) }.value
                assertTitleAboveButton("at $fontScale, $titleStart", title, texts.getValue(string(endsAlarm)))
            }
        }
    }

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

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun `a small phone shows when to leave above the button, also with large text`() = assertShowsTitleAboveButton()

    @Test
    @Config(qualifiers = "w320dp-h240dp-xhdpi")
    fun `a tiny window shows when to leave above the button, also with large text`() = assertShowsTitleAboveButton()

    /** With every warning in turn. */
    private fun assertShowsWalkBesideTitle() {
        val place = Coordinates(51.5362, -0.1033)
        val stop = SavedStop("490000129D", "Islington Green", place.latitude, place.longitude, TransportMode.BUS, 240, 0)
        val board = BoardState(stop, location = LocationResult.Found(Coordinates(51.5340, -0.1050)))
        val now = Clock.System.now()
        for (fontScale in listOf(1f, 2f)) {
            for (leaveIn in listOf(6.minutes, 0.minutes)) {
                val sound = alarmDueIn(leaveIn, now).tick(now)
                for ((session, warning) in listOf(
                    sound to null,
                    droppedAlarmDueIn(leaveIn, now).tick(now) to "73 to Victoria has dropped",
                    sound.copy(lastRefreshFailed = true) to "TfL data is",
                    sound to string(R.string.alarm_not_allowed),
                )) {
                    val mayBeLate = warning == string(R.string.alarm_not_allowed)
                    val nodes = shown.nodes(fontScale) {
                        CompositionLocalProvider(LocalInspectionMode provides true) {
                            AlarmScreen(session, mayBeLate, board, {}, {}, {})
                        }
                    }
                    fun starting(start: String) = nodes.first { node ->
                        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text.startsWith(start) } == true
                    }

                    val walk = string(R.string.board_map_with_walk, stop.name)
                    val map = nodes.single { it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf(walk) }
                    val title = starting(if (leaveIn > Duration.ZERO) "Leave in " else "Leave now")
                    val walkTime = starting(string(R.string.board_minutes, wholeMinutes(session.walkSeconds)))
                    val warned = warning?.let(::starting)
                    val description = "at $fontScale, $leaveIn, $warning: map ${map.boundsInRoot}, title " +
                        "${title.boundsInRoot}, walk time ${walkTime.boundsInRoot}, warning ${warned?.boundsInRoot}"
                    assertTrue(description, map.isWholeInWindow && title.isWholeInWindow)
                    // The end of a long warning may need scrolling, and so may what is below it with large text.
                    assertTrue(description, warned == null || warned.boundsInRoot.height > warned.size.height * 0.8f)
                    assertTrue(description, walkTime.isWholeInWindow || warned != null && fontScale > 1)
                    assertTrue(description, with(map.layoutInfo.density) { map.size.height.toDp() } >= 80.dp)
                    assertFalse(description, map.boundsInRoot.overlaps(title.boundsInRoot))
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h240dp-xhdpi")
    fun `a tiny window shows the walk beside when to leave, and any warning, also with large text`() =
        assertShowsWalkBesideTitle()

    @Test
    @Config(qualifiers = "w411dp-h400dp-xhdpi")
    fun `half of a split screen shows the walk beside when to leave, and any warning, also with large text`() =
        assertShowsWalkBesideTitle()

    private fun bus(line: String, secondsLeft: Long, catchable: Boolean) = BoardState.Row(
        Departure(listOf(line), "Victoria", emptyList(), Clock.System.now() + secondsLeft.seconds),
        secondsLeft,
        catchable,
        minutesToLeave = if (catchable) secondsLeft / 60 - 5 else null,
    )

    @Test
    fun `a departure row has its button beside the line, and below it with large text`() {
        fun isButtonBelow(fontScale: Float): Boolean {
            val texts = shown(fontScale) { DepartureRow(bus("73", 420, catchable = true), TransportMode.BUS, {}, emptyMap()) }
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
    fun `a departure under two lines has a badge for each on the line of time`() {
        val names = listOf("Metropolitan", "Hammersmith & City")
        val departure = Departure(names, "Barking", emptyList(), Clock.System.now() + 7.minutes)
        val texts = shown {
            TimeLine(listOf(BoardState.Row(departure, 420, catchable = true)), TransportMode.TUBE, walkSeconds = 300)
        }

        assertTrue("${texts.keys}", texts.keys.containsAll(names))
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
}
