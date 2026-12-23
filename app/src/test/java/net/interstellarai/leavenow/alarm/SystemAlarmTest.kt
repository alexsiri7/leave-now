package net.interstellarai.leavenow.alarm

import android.app.AlarmManager
import android.app.Application
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.After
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

/** What brings the service back once the app's process has gone, through the receivers in the manifest. */
@RunWith(RobolectricTestRunner::class)
class SystemAlarmTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val scheduled get() = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms
    private val startedService: Intent? get() = shadowOf(app).nextStartedService

    @After
    fun resetPermission() = ShadowAlarmManager.setCanScheduleExactAlarms(false)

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

    @Test
    fun `a restart and an update of the app start the service only if an alarm is stored`() {
        val events =
            listOf(Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)
        fun startedBy(event: String): Intent? {
            app.sendBroadcast(Intent(event))
            shadowOf(Looper.getMainLooper()).idle()
            return startedService
        }
        events.forEach { assertNull(it, startedBy(it)) }

        app.createDeviceProtectedStorageContext().noBackupFilesDir.resolve("alarm").writeText("an alarm")
        events.forEach { assertEquals(it, AlarmService::class.java.name, startedBy(it)?.component?.className) }
    }
}
