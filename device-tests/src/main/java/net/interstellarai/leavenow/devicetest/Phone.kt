package net.interstellarai.leavenow.devicetest

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.rules.Timeout
import java.util.regex.Pattern

const val APP = "net.interstellarai.leavenow"

/** Drives the app from outside its process, and reads what Android itself reports about it. */
class Phone {
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    val appProcess get() = shell("pidof $APP").trim()

    /** Pending in Android's alarm manager. */
    val systemAlarmIsSet get() = Regex("""Alarm\{.* ${Regex.escape(APP)}\}""") in shell("dumpsys alarm")
    val alarmServiceRuns get() = "ServiceRecord{" in shell("dumpsys activity services $APP/.alarm.AlarmService")
    val soundsAnAlarm
        get() = shell("dumpsys audio").lines().any { "usage=USAGE_ALARM" in it && "state:started" in it }

    /** By the ID of its notification. */
    val dropAlertIsShown get() = "|$APP|4|" in shell("cmd notification list")
    val settingsAreOpen
        get() = shell("dumpsys activity activities").lines()
            .any { "topResumedActivity" in it && "com.android.settings" in it }

    fun shell(command: String): String = device.executeShellCommand(command)

    /** Clearing the app's data also takes back what was allowed. An earlier test may have left the shade open. */
    fun startAfresh() {
        shell("pm clear $APP")
        shell("cmd statusbar collapse")
        shell("settings delete global leave_now_test_offline")
        shell("settings delete global leave_now_test_next_arrival")
        Thread.sleep(REMOVED_TASK_KILL_MILLIS)
    }

    fun loseNetwork() = shell("settings put global leave_now_test_offline 1")

    /** TfL no longer predicts the bus, but another one on its line. */
    fun replaceBusWithNext(arrivesInSeconds: Int) =
        shell("settings put global leave_now_test_next_arrival ${System.currentTimeMillis() + arrivesInSeconds * 1000L}")

    fun openApp() = shell("am start -W -n $APP/.MainActivity")

    fun allowNotifications() = shell("pm grant $APP android.permission.POST_NOTIFICATIONS")

    fun allowExactAlarms(allowed: Boolean = true) =
        shell("appops set $APP SCHEDULE_EXACT_ALARM ${if (allowed) "allow" else "deny"}")

    fun goHome() = device.pressHome()

    fun goBack() = device.pressBack()

    fun killApp() {
        val process = appProcess
        shell("run-as $APP kill -9 $process")
        waitFor("the app to be killed") { appProcess != process }
    }

    fun find(selector: BySelector, millis: Long = PATIENCE_MILLIS): UiObject2 =
        checkNotNull(device.wait(Until.findObject(selector), millis)) {
            val shown = device.findObjects(By.text(Pattern.compile("(?s).+"))).map { it.text }
            "Not on the screen: $selector. It shows $shown"
        }

    fun tap(text: String) = find(By.text(text)).click()

    /**
     * Taps until [next] is on the screen and returns it. Android drops a tap on a window that is shown but not ready
     * for touches yet.
     */
    private fun tapUntil(next: BySelector, button: BySelector): UiObject2 {
        repeat(PATIENCE_MILLIS.toInt() / 10_000) {
            try {
                device.findObject(button)?.click()
            } catch (_: StaleObjectException) {
                // The screen changed in between, perhaps to the one with [next].
            }
            device.wait(Until.findObject(next), 10_000)?.let { return it }
        }
        return find(next)
    }

    fun shows(text: String) = device.hasObject(By.text(text))

    fun openNotifications() = device.openNotification()

    /** By the button's description, because Android can show its text in capitals. */
    fun tapInNotification(title: Pattern, button: String) {
        device.openNotification()
        val shade = find(By.res("com.android.systemui", "notification_stack_scroller"))
        waitFor("a notification with $title") {
            device.hasObject(By.text(title)) || shade.scroll(Direction.DOWN, 0.5f).let { false }
        }
        // Android expands only the first notification by itself, and shows buttons only on an expanded one.
        if (!device.wait(Until.hasObject(By.desc(button)), 10_000)) tapDescription("Expand")
        tapDescription(button)
    }

    private fun tapDescription(description: String) = find(By.desc(description)).click()

    /** Leaves the board of a stop open where the only bus must be left for in [leaveInSeconds]. */
    fun openBoard(leaveInSeconds: Int, walkSeconds: Int = 60) {
        openApp()
        find(By.text("Search stops"))
        tapUntil(By.clazz("android.widget.EditText"), By.text("Search stops")).text = "Test"
        tapUntil(By.text("Test Stop"), By.text("Search"))
        tapUntil(By.text("Save stop"), By.text("Test Stop"))
        device.findObjects(By.clazz("android.widget.EditText"))[1].text = "$walkSeconds"
        tapUntil(By.text("Saved stops"), By.text("Save"))
        // Only now, because getting here can take a slow emulator minutes.
        val beforeBuffer = System.currentTimeMillis() + (leaveInSeconds + walkSeconds) * 1000L
        shell("settings put global leave_now_test_arrival_before_buffer $beforeBuffer")
        tapUntil(By.text("Set alarm"), By.textStartsWith("Test Stop"))
    }

    companion object {
        /** Says where a test is stuck. Android's shell commands have no time limit of their own. */
        fun timeLimit(): Timeout = Timeout.seconds(480)

        /** For an emulator without hardware acceleration. */
        private const val PATIENCE_MILLIS = 60_000L

        /**
         * Clearing an open app removes its task, and one second later Android may kill whatever process the app then
         * has. Killed while it starts, the app never opens and am start -W never returns. Twice that second.
         */
        private const val REMOVED_TASK_KILL_MILLIS = 2_000L

        fun waitFor(what: String, millis: Long = PATIENCE_MILLIS, condition: () -> Boolean) {
            val deadline = System.currentTimeMillis() + millis
            while (!condition()) {
                check(System.currentTimeMillis() < deadline) { "Waited in vain for $what" }
                Thread.sleep(500)
            }
        }
    }
}
