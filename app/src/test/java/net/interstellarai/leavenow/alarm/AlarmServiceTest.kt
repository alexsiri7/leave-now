package net.interstellarai.leavenow.alarm

import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.media.RingtoneManager
import android.os.Looper
import android.os.VibratorManager
import androidx.test.core.app.ApplicationProvider
import net.interstellarai.leavenow.LeaveNowApplication
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.util.DataSource
import java.io.IOException
import java.time.Duration

/** With a stored alarm that cannot be read, since Robolectric has no Android Keystore. */
@RunWith(RobolectricTestRunner::class)
class AlarmServiceTest {
    private val app = ApplicationProvider.getApplicationContext<LeaveNowApplication>()
    private val vibrates
        get() = shadowOf(app.getSystemService(VibratorManager::class.java).defaultVibrator).isVibrating

    @Before
    fun haveNoAlarmSound() = ShadowMediaPlayer.addException(
        DataSource.toDataSource(app, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)),
        IOException(),
    )

    @Before
    fun storeUnreadableAlarm() =
        app.createDeviceProtectedStorageContext().noBackupFilesDir.resolve("alarm").writeText("not an alarm")

    private fun service(intent: Intent): ServiceController<AlarmService> =
        Robolectric.buildService(AlarmService::class.java, intent).create().startCommand(0, 1)

    /** The alarm is read on another thread, which the main looper's own clock does not wait for. */
    private fun passes(seconds: Int) = repeat(seconds) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        Thread.sleep(5)
    }

    private fun waitUntil(condition: () -> Boolean) {
        repeat(200) {
            if (condition()) return
            passes(seconds = 1)
        }
        throw AssertionError("Waited in vain")
    }

    @Test
    fun `an alarm that cannot be read sounds when Android's own goes off, until it is stopped`() {
        val service = service(Intent().setAction(ACTION_ALARM_DUE))
        waitUntil { vibrates }

        service.get().onStartCommand(AlarmService.endIntent(app), 0, 2)
        waitUntil { shadowOf(service.get()).isStoppedBySelf }
        service.destroy()
        assertFalse(vibrates)
        assertFalse(app.alarms.isStored)
    }

    @Test
    fun `an alarm that cannot be read does not sound before then, and is kept`() {
        val service = service(Intent())
        passes(seconds = 60)

        assertFalse(vibrates)
        assertTrue(app.alarms.isStored)
        service.destroy()
    }

    @Test
    fun `nobody stopping it, the alarm falls silent after five minutes and leaves a notification`() {
        val service = service(Intent().setAction(ACTION_ALARM_DUE))
        waitUntil { vibrates }
        passes(seconds = 290)
        assertTrue(vibrates)

        waitUntil { shadowOf(service.get()).isStoppedBySelf }
        assertFalse(vibrates)
        service.destroy()
        val left = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications
        assertTrue(left.any { it.flags and Notification.FLAG_AUTO_CANCEL != 0 })
    }
}
