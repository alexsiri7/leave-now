package net.interstellarai.leavenow.alarm

import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.media.RingtoneManager
import android.os.Looper
import android.os.VibratorManager
import androidx.test.core.app.ApplicationProvider
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import net.interstellarai.leavenow.LeaveNowApplication
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.storage.testCipher
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.util.DataSource
import java.io.IOException
import java.time.Duration
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

/** Robolectric has no Android Keystore. */
class ReadableAlarmApplication : LeaveNowApplication() {
    private val cipher = testCipher()

    override fun alarmCipher() = cipher
    override fun httpEngine() = MockEngine { respondError(HttpStatusCode.ServiceUnavailable) }
}

/** With a stored alarm that cannot be read, except under [ReadableAlarmApplication]. */
@RunWith(RobolectricTestRunner::class)
class AlarmServiceTest {
    private val app = ApplicationProvider.getApplicationContext<LeaveNowApplication>()
    private val vibrates
        get() = shadowOf(app.getSystemService(VibratorManager::class.java).defaultVibrator).isVibrating

    private val missedNotice
        get() = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications
            .find { it.flags and Notification.FLAG_AUTO_CANCEL != 0 }

    @After
    fun resetPermission() = ShadowAlarmManager.setCanScheduleExactAlarms(false)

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
        assertNotNull(missedNotice)
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `nobody stopping an alarm that can be read, it is over after five minutes and the notification says for what`() {
        runBlocking { app.alarms.start(alarmDueIn(0.minutes, startedAt = Clock.System.now())) }
        val service = service(Intent())
        waitUntil { vibrates }
        passes(seconds = 290)
        assertTrue(vibrates)
        assertNull(missedNotice)

        waitUntil { shadowOf(service.get()).isStoppedBySelf }
        assertFalse(vibrates)
        assertFalse(app.alarms.isStored)
        assertTrue("Victoria" in missedNotice?.extras?.getCharSequence(Notification.EXTRA_TEXT).toString())
        service.destroy()
    }

    @Test
    @Config(application = ReadableAlarmApplication::class)
    fun `while Android does not allow the alarm, its notification says so`() {
        val warning = app.getString(R.string.alarm_not_allowed)
        val notifications = shadowOf(app.getSystemService(NotificationManager::class.java))
        fun Notification.warns() = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.contains(warning) == true
        fun countdownWarns() = notifications.getNotification(AlarmNotifications.COUNTDOWN_ID).warns()

        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        runBlocking { app.alarms.start(alarmDueIn(6.minutes, startedAt = Clock.System.now())) }
        val service = service(Intent())
        assertTrue(shadowOf(service.get()).lastForegroundNotification.warns())
        passes(seconds = 5)
        assertTrue(countdownWarns())

        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        waitUntil { !countdownWarns() }
        service.destroy()
    }
}
