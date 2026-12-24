package net.interstellarai.leavenow.stops

import android.app.Application
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import kotlin.time.Duration.Companion.minutes

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class BootClockTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `the time that the phone sleeps counts`() {
        val asleep = bootClockTime(context)

        ShadowSystemClock.simulateDeepSleep(Duration.ofMinutes(4))

        assertEquals(4.minutes, bootClockTime(context).since(asleep))
    }

    @Test
    fun `a reading from before a restart cannot be compared`() {
        val beforeRestart = bootClockTime(context)

        Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, beforeRestart.bootCount + 1)

        assertNull(bootClockTime(context).since(beforeRestart))
    }
}
