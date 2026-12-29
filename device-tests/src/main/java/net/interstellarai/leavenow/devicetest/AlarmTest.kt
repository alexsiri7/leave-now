package net.interstellarai.leavenow.devicetest

import androidx.test.uiautomator.By
import net.interstellarai.leavenow.devicetest.Phone.Companion.waitFor
import org.junit.After
import org.junit.Assert.assertEquals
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
    private val countdown = Pattern.compile("Leave in .*")

    @Before
    fun startAfresh() {
        phone.startAfresh()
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
        phone.setAlarm()
        phone.find(By.text("Cancel alarm"))
        assertTrue(phone.systemAlarmIsSet)
        phone.goHome()
    }

    @Test
    fun soundsWithTheRingerSilentAfterTheProcessIsKilled() {
        phone.allowNotifications()
        phone.allowExactAlarms()
        // It sounds 3 minutes before.
        Trip(phone).followToWork(leaveInMinutes = 5)
        phone.goHome()
        phone.shell("cmd audio set-ringer-mode SILENT")
        phone.killApp()
        assertFalse(phone.soundsAnAlarm)

        waitFor("the alarm to sound", millis = 180_000) { phone.soundsAnAlarm }

        phone.tapInNotification(countdown, "Stop")
        waitFor("the alarm to stop") { !phone.soundsAnAlarm }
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
    fun backShowsTheRestOfTheAppAndEveryWayBackShowsTheAlarm() {
        startAlarm(leaveInSeconds = 900)
        phone.openApp()

        leaveAlarmScreen()
        // With the unit, unlike the button of a departure.
        phone.find(By.text(Pattern.compile("Leave in \\d+ min"))).click()
        phone.find(By.text("Cancel alarm"))

        // As from its notification, while the rest of the app is in front.
        leaveAlarmScreen()
        phone.openApp()
        phone.find(By.text("Cancel alarm"))

        // Android gives the app no new intent for this.
        leaveAlarmScreen()
        phone.turnScreenOffAndOn()
        phone.find(By.text("Cancel alarm"))
    }

    private fun leaveAlarmScreen() {
        phone.find(By.text("Cancel alarm"))
        phone.goBack()
        phone.find(By.desc("Edit stop"))
        assertFalse(phone.shows("Cancel alarm"))
        assertTrue(phone.alarmServiceRuns && phone.systemAlarmIsSet)
    }

    @Test
    fun aGhostBusIsReportedAndOneTapMovesTheAlarmToTheNext() {
        startAlarm(leaveInSeconds = 240) // Six minutes before the bus.
        // Otherwise the tests that expect no alert, or what one says, would prove nothing.
        assertEquals(emptyList<String>(), phone.alerts)
        // TfL no longer predicts the bus, but another one on its line.
        phone.letBusesArrive("73" to 15 * 60)
        waitFor("the drop to be reported", millis = 180_000) { phone.dropAlertIsShown }
        assertTrue("${phone.alerts}", phone.alerts.any { "73 to Victoria has dropped" in it })

        phone.openNotifications()
        phone.find(By.text(Pattern.compile("Next: 73 to Victoria arrives in 1[0-4] min")))
        phone.tapInNotification(Pattern.compile("73 to Victoria has dropped"), "Follow next")
        waitFor("the alert to go") { !phone.dropAlertIsShown }
        phone.find(By.text(Pattern.compile("Leave in ([89]|1[0-2]) min")))
        assertTrue(phone.systemAlarmIsSet)
    }

    @Test
    fun aBusIsNotReportedAsDroppedInATunnel() {
        startAlarm(leaveInSeconds = 240)
        phone.loseNetwork()
        phone.openApp()
        // The app asks every 30 seconds, so by then a first refresh has failed, and 40 seconds later a second.
        phone.find(By.text("TfL data is 1 min old"), millis = 120_000)
        Thread.sleep(40_000)

        assertFalse(phone.dropAlertIsShown)
        assertTrue(phone.shows("Cancel alarm"))
    }

    @Test
    fun withoutExactAlarmsTheSettingIsOpenedAndNoAlarmIsSetUntilAllowed() {
        phone.allowNotifications()
        phone.openBoard(leaveInSeconds = 600)
        phone.setAlarm()
        phone.find(By.text("That alarm is not set"))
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
        phone.setAlarm()
        phone.find(By.text("That alarm is not set"))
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
