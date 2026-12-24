package net.interstellarai.leavenow.alarm

import android.app.Application
import android.app.Notification
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.seconds

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AlarmNotificationsTest {
    private val fresh = Countdown(6, "73", "Victoria", 11, predictionAge = null, mayBeLate = false)

    private fun shown(countdown: Countdown, vararg keys: String): String {
        val extras = AlarmNotifications(ApplicationProvider.getApplicationContext()).countdown(countdown).extras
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
        assertTrue("45" in shown(fresh.copy(predictionAge = 45.seconds), warnings))

        val mayBeLate = shown(fresh.copy(mayBeLate = true), warnings)
        assertTrue(mayBeLate.isNotEmpty())
        val both = shown(fresh.copy(predictionAge = 45.seconds, mayBeLate = true), warnings)
        assertTrue("45" in both && mayBeLate in both)
        assertFalse("45" in mayBeLate)
    }
}
