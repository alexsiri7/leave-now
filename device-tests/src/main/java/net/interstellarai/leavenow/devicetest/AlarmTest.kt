package net.interstellarai.leavenow.devicetest

import androidx.test.uiautomator.By
import net.interstellarai.leavenow.devicetest.Phone.Companion.waitFor
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.regex.Pattern

/** At a stop with an exact walk time, with location never allowed. */
class AlarmTest {
    @get:Rule
    val timeLimit = Phone.timeLimit()

    private val phone = Phone()

    @Before
    fun startAfresh() = phone.startAfresh()

    @After
    fun stop() {
        phone.shell("pm clear $APP")
        phone.shell("cmd audio set-ringer-mode NORMAL")
    }

    @Test
    fun soundsWithTheRingerSilentAfterTheProcessIsKilled() {
        phone.allowNotifications()
        phone.allowExactAlarms()
        phone.openBoard(leaveInSeconds = 60)
        phone.setAlarm()
        phone.find(By.text("Cancel alarm"))
        assertTrue(phone.systemAlarmIsSet)
        phone.goHome()
        phone.shell("cmd audio set-ringer-mode SILENT")
        phone.killApp()
        assertFalse(phone.soundsAnAlarm)

        waitFor("the alarm to sound", millis = 180_000) { phone.soundsAnAlarm }

        phone.tapInNotification(Pattern.compile("Leave now"), "Stop")
        waitFor("the alarm to stop") { !phone.soundsAnAlarm && !phone.alarmServiceRuns }
    }
}
