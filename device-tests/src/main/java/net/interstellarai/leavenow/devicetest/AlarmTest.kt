package net.interstellarai.leavenow.devicetest

import androidx.test.uiautomator.By
import net.interstellarai.leavenow.devicetest.Phone.Companion.waitFor
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.regex.Pattern

/** At a stop with an exact walk time, with location never allowed. */
class AlarmTest {
    private val phone = Phone()
    private val countdown = Pattern.compile("Leave in .*")

    /** Clearing the app's data also takes back what was allowed. */
    @Before
    fun startAfresh() {
        phone.shell("pm clear $APP")
        phone.shell("cmd statusbar collapse")
        phone.allowExactAlarms(false)
    }

    @After
    fun stop() {
        phone.shell("pm clear $APP")
        phone.shell("cmd audio set-ringer-mode NORMAL")
    }

    private fun startAlarm(leaveInSeconds: Int) {
        phone.allowNotifications()
        phone.allowExactAlarms()
        phone.openBoard(leaveInSeconds)
        phone.tap("Set alarm")
        phone.find(By.text("Cancel alarm"))
        assertTrue(phone.systemAlarmIsSet)
        phone.goHome()
    }

    @Test
    fun soundsWithTheRingerSilentAfterTheProcessIsKilled() {
        startAlarm(leaveInSeconds = 60)
        phone.shell("cmd audio set-ringer-mode SILENT")
        phone.killApp()
        assertFalse(phone.soundsAnAlarm)

        waitFor("the alarm to sound", millis = 180_000) { phone.soundsAnAlarm }

        phone.tapInNotification(Pattern.compile("Leave now"), "Stop")
        waitFor("the alarm to stop") { !phone.soundsAnAlarm && !phone.alarmServiceRuns }
    }

    @Test
    fun cancellingFromTheNotificationEndsTheAlarm() {
        startAlarm(leaveInSeconds = 90)
        // Later than the alarm was due.
        val afterDue = System.currentTimeMillis() + 100_000
        assertTrue(phone.alarmServiceRuns)

        phone.tapInNotification(countdown, "Cancel")
        waitFor("the service to stop") { !phone.alarmServiceRuns }
        assertFalse(phone.systemAlarmIsSet)

        Thread.sleep((afterDue - System.currentTimeMillis()).coerceAtLeast(0))
        assertFalse(phone.soundsAnAlarm)
    }

    @Test
    fun withoutExactAlarmsTheSettingIsOpenedAndNoAlarmIsSetUntilAllowed() {
        phone.allowNotifications()
        phone.openBoard(leaveInSeconds = 600)
        phone.tap("Set alarm")
        phone.find(By.text("No alarm is set yet"))
        assertNoAlarm()

        phone.tap("Open alarm settings")
        waitFor("Android's settings") { phone.settingsAreOpen }
        assertNoAlarm()

        phone.allowExactAlarms()
        phone.goBack()
        phone.find(By.text("Cancel alarm"))
        assertTrue(phone.systemAlarmIsSet)
    }

    @Test
    fun withoutNotificationsTheSettingIsOpenedAndNoAlarmIsSet() {
        phone.allowExactAlarms()
        phone.openBoard(leaveInSeconds = 600)
        phone.tap("Set alarm")
        phone.find(By.text("No alarm is set yet"))
        phone.tap("Allow notifications")
        phone.find(By.res("com.android.permissioncontroller", "permission_deny_button")).click()
        assertNoAlarm()

        phone.tap("Open notification settings")
        waitFor("Android's settings") { phone.settingsAreOpen }
        assertNoAlarm()
    }

    private fun assertNoAlarm() {
        assertFalse(phone.systemAlarmIsSet)
        assertFalse(phone.alarmServiceRuns)
        assertFalse(phone.shows("Cancel alarm"))
    }
}
