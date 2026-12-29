package net.interstellarai.leavenow.alarm

import android.app.Application
import android.graphics.Canvas
import androidx.core.graphics.createBitmap
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.ui.ShownTexts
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
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AlarmScreenTest {
    @get:Rule
    val shown = ShownTexts()

    private val now = Clock.System.now()

    private fun string(id: Int, vararg values: Any) = RuntimeEnvironment.getApplication().getString(id, *values)

    private fun texts(session: AlarmSession, mayBeLate: Boolean = false): Set<String> =
        shown { AlarmScreen(session, mayBeLate, board = null, {}, {}, {}) }.keys

    private fun assertShows(texts: Set<String>, vararg expected: String) =
        assertTrue("$texts", texts.containsAll(expected.toList()))

    @Test
    fun `counting down, it says when to leave and what for, with a button that cancels`() {
        val texts = texts(alarmDueIn(6.minutes + 30.seconds, now))

        assertShows(texts, "Leave in 6 min", "73", "Victoria", "11 min", string(R.string.alarm_cancel))
        assertFalse("$texts", string(R.string.alarm_stop_alarm) in texts)
    }

    @Test
    fun `from the time to leave, it says so with the time to spare, and one button stops the alarm`() {
        val texts = texts(alarmDueIn(30.seconds, now - 30.seconds).tick(now))

        assertShows(texts, string(R.string.alarm_leave_now), string(R.string.alarm_to_spare_under_a_minute))
        val ends = listOf(R.string.alarm_stop_alarm, R.string.alarm_cancel, R.string.alarm_stop).map { string(it) }
        assertEquals(listOf(string(R.string.alarm_stop_alarm)), ends.filter { it in texts })
    }

    private fun pixels(session: AlarmSession): IntArray {
        texts(session)
        val window = shown.opened.window.decorView
        val picture = createBitmap(window.width, window.height).also { window.draw(Canvas(it)) }
        return IntArray(picture.width * picture.height)
            .also { picture.getPixels(it, 0, picture.width, 0, 0, picture.width, picture.height) }
    }

    /** Whether a colour channel differs by enough to be seen. */
    private fun looksDifferent(one: Int, other: Int) =
        listOf(0, 8, 16).any { abs((one shr it and 0xFF) - (other shr it and 0xFF)) > 40 }

    @Test
    fun `from the time to leave, the screen looks clearly different from the countdown`() {
        val countdown = pixels(alarmDueIn(6.minutes, now))
        val due = pixels(alarmDueIn(30.seconds, now - 30.seconds).tick(now))

        val changed = countdown.indices.count { looksDifferent(countdown[it], due[it]) } / countdown.size.toDouble()
        assertTrue("$changed", changed >= 0.3)
    }

    @Test
    fun `a dropped departure is reported with the next one, which can be followed, before and after the time to leave`() {
        for (session in listOf(droppedAlarmDueIn(6.minutes, now), droppedAlarmDueIn(Duration.ZERO, now).tick(now))) {
            assertShows(
                texts(session),
                "73 to Victoria has dropped",
                "Next: 73 to Victoria arrives in 14 min",
                string(R.string.alarm_follow_next),
            )
        }
    }

    @Test
    fun `a dropped departure without a next one is reported, with nothing to follow`() {
        val texts = texts(alarmDueIn(6.minutes, now).copy(state = AlarmSession.State.Dropped(next = null)))

        assertShows(texts, "73 to Victoria has dropped", string(R.string.alarm_dropped_no_next, "73"))
        assertFalse("$texts", string(R.string.alarm_follow_next) in texts)
    }

    @Test
    fun `an alarm that may be late says why, with the way to allow it`() = assertShows(
        texts(alarmDueIn(6.minutes, now), mayBeLate = true),
        string(R.string.alarm_needs_exact_alarms),
        string(R.string.alarm_open_exact_alarm_settings),
    )

    @Test
    fun `no time to spare is promised for a dropped departure, or once the walk no longer fits`() {
        val dropped = droppedAlarmDueIn(Duration.ZERO, now).tick(now)
        val tooLate = alarmDueIn(1.minutes, now - 3.minutes).tick(now)

        val promises = (0..60).map { string(R.string.alarm_to_spare, it) } + string(R.string.alarm_to_spare_under_a_minute)

        for (session in listOf(dropped, tooLate)) {
            val texts = texts(session)
            assertShows(texts, string(R.string.alarm_leave_now))
            assertFalse("$texts", texts.any(promises::contains))
        }
    }

    private fun barTexts(session: AlarmSession, mayBeLate: Boolean = false): Set<String> =
        shown { AlarmBar(session, mayBeLate) {} }.keys

    @Test
    fun `the way back to the alarm says what makes the countdown uncertain, and nothing when it is sound`() {
        val session = alarmDueIn(6.minutes + 30.seconds, now)
        assertEquals(setOf("Leave in 6 min", "73"), barTexts(session))

        val old = barTexts(session.copy(lastRefreshFailed = true))
        assertTrue("$old", old.any { it.startsWith("TfL data is") })
        assertShows(barTexts(session, mayBeLate = true), string(R.string.alarm_not_allowed))
        assertShows(barTexts(droppedAlarmDueIn(6.minutes, now)), "73 to Victoria has dropped")
    }
}
