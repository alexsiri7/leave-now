package net.interstellarai.leavenow.alarm

import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

@RunWith(RobolectricTestRunner::class)
@Config(application = TripApplication::class)
class AlarmReceiverTest {
    private val app = ApplicationProvider.getApplicationContext<TripApplication>()
    private val directory get() = app.createDeviceProtectedStorageContext().noBackupFilesDir
    private val afterUnlock = listOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)

    /** The service that receiving [action] starts, if any. */
    private fun startedBy(action: String): String? {
        AlarmReceiver().onReceive(app, Intent(action))
        return shadowOf(app).nextStartedService?.component?.className
    }

    @Test
    fun `a restart or an update starts the alarm service for a stored journey, also before the unlock`() {
        runBlocking {
            journeyStore(directory, app.alarmCipher()).write(journeyLeavingIn(40.minutes, Clock.System.now()))
        }

        for (action in afterUnlock + Intent.ACTION_LOCKED_BOOT_COMPLETED) {
            assertEquals(action, AlarmService::class.java.name, startedBy(action))
        }
    }

    @Test
    fun `a stored trip waits for the unlock, and then starts the trip service`() {
        runBlocking { tripStore(directory, app.alarmCipher()).write(tripByBus(Clock.System.now())) }

        assertEquals(null, startedBy(Intent.ACTION_LOCKED_BOOT_COMPLETED))
        for (action in afterUnlock) {
            assertEquals(action, TripService::class.java.name, startedBy(action))
        }
    }

    @Test
    fun `with nothing stored, a restart or an update starts no service`() {
        for (action in afterUnlock + Intent.ACTION_LOCKED_BOOT_COMPLETED) {
            assertEquals(action, null, startedBy(action))
        }
    }
}
