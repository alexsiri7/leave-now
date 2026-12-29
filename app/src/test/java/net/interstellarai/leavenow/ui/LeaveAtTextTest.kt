package net.interstellarai.leavenow.ui

import android.app.Application
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.time.Instant

/** What a notification says. [JourneyOptionCardTest] expects the same of the pages, which have their own copy of this. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LeaveAtTextTest {
    private val app = RuntimeEnvironment.getApplication()

    private fun textAt(now: String) = app.leaveAtText(Instant.parse("2027-01-05T08:14:00Z"), Instant.parse(now))

    @Test
    fun `a notification has the clock time to leave in London, with the day unless it is today`() {
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
        assertEquals("Leave at 08:14", textAt("2027-01-05T00:30:00Z"))
        assertEquals("Leave tomorrow at 08:14", textAt("2027-01-04T12:00:00Z"))
        val later = textAt("2027-01-02T12:00:00Z")
        assertTrue(later, later.startsWith("Leave Tue, Jan 5") && later.endsWith(" at 08:14"))
    }
}
