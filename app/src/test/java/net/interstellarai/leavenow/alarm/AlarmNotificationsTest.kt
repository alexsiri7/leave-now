package net.interstellarai.leavenow.alarm

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import net.interstellarai.leavenow.ui.words
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AlarmNotificationsTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val fresh = journeyLeavingIn(6.minutes).withGoal()

    private fun shown(journey: FollowedJourney, now: Instant, mayBeLate: Boolean, vararg keys: String): String {
        val extras = AlarmNotifications(app).countdown(journey.notice(app.words(), now, mayBeLate)).extras
        return keys.joinToString { extras.getCharSequence(it)?.toString().orEmpty() }
    }

    @Test
    fun `the countdown shows the age of old data, and that Android may delay the alarm, but only then`() {
        val warnings = Notification.EXTRA_SUB_TEXT
        assertTrue(shown(fresh, alarmStart, mayBeLate = false, warnings).isEmpty())

        val stale = fresh.checkFailed(alarmStart + 1.seconds)
        assertTrue("Last checked 5 min ago" in shown(stale, alarmStart + 5.minutes, mayBeLate = false, warnings))
        assertTrue(
            "Last checked less than 1 min ago" in shown(stale, alarmStart + 45.seconds, mayBeLate = false, warnings),
        )

        val mayBeLate = shown(fresh, alarmStart, mayBeLate = true, warnings)
        assertTrue(mayBeLate.isNotEmpty())
        val both = shown(stale, alarmStart + 5.minutes, mayBeLate = true, warnings)
        assertTrue("Last checked 5 min ago" in both && mayBeLate in both)
        assertFalse("Last checked 5 min ago" in mayBeLate)
    }

    @Test
    fun `the notification channel for dropped departures from an earlier version is removed`() {
        val manager = app.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("dropped", "Departure dropped", NotificationManager.IMPORTANCE_HIGH))

        AlarmNotifications(app)

        assertNull(manager.getNotificationChannel("dropped"))
    }
}
