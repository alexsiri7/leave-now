package net.interstellarai.leavenow.alarm

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import net.interstellarai.leavenow.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AlarmNotificationsTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val onlyCancel = listOf(app.getString(R.string.alarm_cancel))
    private val fresh = Countdown(6, "73", "Victoria", 11, predictionAge = null, mayBeLate = false)

    private fun shown(countdown: Countdown, vararg keys: String): String {
        val extras = AlarmNotifications(app).countdown(countdown.notice(app.resources)).extras
        return keys.joinToString { extras.getCharSequence(it)?.toString().orEmpty() }
    }

    @Test
    fun `the countdown shows when to leave, for what, and when that arrives`() {
        assertTrue("6" in shown(fresh, Notification.EXTRA_TITLE))
        val departure = shown(fresh, Notification.EXTRA_TEXT)
        listOf("73", "Victoria", "11").forEach { assertTrue("$it in $departure", it in departure) }
    }

    @Test
    fun `the countdown shows the age of old data, and that Android may delay the alarm, but only then`() {
        val warnings = Notification.EXTRA_SUB_TEXT
        assertTrue(shown(fresh, warnings).isEmpty())
        assertTrue("5 min old" in shown(fresh.copy(predictionAge = 5.minutes), warnings))

        assertTrue("less than 1 min old" in shown(fresh.copy(predictionAge = 45.seconds), warnings))

        val mayBeLate = shown(fresh.copy(mayBeLate = true), warnings)
        assertTrue(mayBeLate.isNotEmpty())
        val both = shown(fresh.copy(predictionAge = 5.minutes, mayBeLate = true), warnings)
        assertTrue("5 min old" in both && mayBeLate in both)
        assertFalse("5 min old" in mayBeLate)
    }

    /** The text and the actions of the drop alert. */
    private fun shownDrop(session: AlarmSession, now: Instant): Pair<String, List<String>> {
        AlarmNotifications(app).showDropped(session.dropAlert(now)!!)
        val alert = shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(DROPPED_ID)
        return alert.extras.getCharSequence(Notification.EXTRA_TEXT).toString() to
            alert.actions.map { it.title.toString() }
    }

    @Test
    fun `without a next departure the drop alert says so and offers only to cancel`() {
        val session = alarmDueIn(6.minutes).copy(state = AlarmSession.State.Dropped(next = null))

        assertEquals(app.getString(R.string.alarm_dropped_no_next, "73") to onlyCancel, shownDrop(session, alarmStart))
    }

    @Test
    fun `once it is too late for the next departure the drop alert does not say that there is no other`() {
        val tooLate = app.getString(R.string.alarm_dropped_next_too_late, "73")

        assertEquals(tooLate to onlyCancel, shownDrop(droppedAlarmDueIn(6.minutes), alarmStart + 12.minutes))
    }
}
