package net.interstellarai.leavenow.alarm

import android.app.AlarmManager
import android.app.Application
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** What brings the service back once the app's process has gone, through the receivers in the manifest. */
@RunWith(RobolectricTestRunner::class)
class SystemAlarmTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val scheduled get() = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms
    private val startedService: Intent? get() = shadowOf(app).nextStartedService

    @Test
    fun `Android keeps one alarm clock at the latest time, and going off it starts the service as due`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        assertTrue(SystemAlarm(app).set(alarmStart))
        assertTrue(SystemAlarm(app).set(alarmStart + 3.minutes))

        // Only an alarm clock is on time while the phone is idle.
        val alarm = scheduled.single()
        assertEquals((alarmStart + 3.minutes).toEpochMilliseconds(), alarm.alarmClockInfo?.triggerTime)

        shadowOf(app.getSystemService(AlarmManager::class.java)).fireAlarm(alarm)
        shadowOf(Looper.getMainLooper()).idle()
        val started = startedService
        assertEquals(AlarmService::class.java.name, started?.component?.className)
        assertEquals(ACTION_ALARM_DUE, started?.action)

        assertTrue(SystemAlarm(app).set(null))
        assertTrue(scheduled.isEmpty())
    }

    @Test
    fun `an alarm that Android does not allow is reported`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)

        assertFalse(SystemAlarm(app).set(alarmStart))
        assertTrue(scheduled.isEmpty())
    }

    private fun startedBy(event: String): Intent? {
        app.sendBroadcast(Intent(event))
        shadowOf(Looper.getMainLooper()).idle()
        return startedService
    }

    @Test
    fun `a restart and an update of the app start the trip's own service, but not before the phone is unlocked`() {
        val file = app.createDeviceProtectedStorageContext().noBackupFilesDir.resolve("trip")
        file.writeText("a trip")
        assertNull(startedBy(Intent.ACTION_LOCKED_BOOT_COMPLETED))
        for (event in listOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)) {
            assertEquals(event, TripService::class.java.name, startedBy(event)?.component?.className)
        }
        file.delete()
    }

    @Test
    fun `a restart and an update of the app start the service only if an alarm or a journey is stored`() {
        val events =
            listOf(Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)
        events.forEach { assertNull(it, startedBy(it)) }

        for (name in listOf("alarm", "followed_journey")) {
            val file = app.createDeviceProtectedStorageContext().noBackupFilesDir.resolve(name)
            file.writeText("an alarm")
            events.forEach { assertEquals(it, AlarmService::class.java.name, startedBy(it)?.component?.className) }
            file.delete()
        }
    }

    @Test
    fun `the alarm for a check is beside the one that sounds, wakes an idle phone, and starts the service without sound`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        SystemAlarm(app).set(alarmStart + 30.minutes)
        SystemAlarm(app).setCheck(alarmStart)
        SystemAlarm(app).setCheck(alarmStart + 5.minutes)

        val check = scheduled.single { it.alarmClockInfo == null }
        assertEquals(2, scheduled.size)
        assertEquals((alarmStart + 5.minutes).toEpochMilliseconds(), check.triggerAtMs)
        assertTrue(check.isAllowWhileIdle)

        val journey = app.createDeviceProtectedStorageContext().noBackupFilesDir.resolve("followed_journey")
        journey.writeText("a journey")
        shadowOf(app.getSystemService(AlarmManager::class.java)).fireAlarm(check)
        shadowOf(Looper.getMainLooper()).idle()
        val started = startedService
        assertEquals(AlarmService::class.java.name, started?.component?.className)
        assertNull(started?.action)
        journey.delete()

        SystemAlarm(app).setCheck(alarmStart)
        SystemAlarm(app).setCheck(null)
        assertEquals(alarmStart + 30.minutes, scheduled.single().alarmClockInfo?.triggerTime?.let(Instant::fromEpochMilliseconds))
    }
}
