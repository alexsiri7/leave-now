package net.interstellarai.leavenow.devicetest

import androidx.test.uiautomator.By
import org.junit.Rule
import org.junit.Test

/** Not a test by itself: scripts/device-tests.sh restarts the phone after it and checks that the alarm sounds. */
class BeforeReboot {
    @get:Rule
    val timeLimit = Phone.timeLimit()

    @Test
    fun startAlarm() {
        val phone = Phone()
        phone.startAfresh()
        phone.allowNotifications()
        phone.allowExactAlarms()
        // With a walk this long the alarm still sounds, at once, if the phone takes over two minutes to restart.
        phone.openBoard(leaveInSeconds = 120, walkSeconds = 1800)
        phone.tap("Set alarm")
        phone.find(By.text("Cancel alarm"))
    }
}
