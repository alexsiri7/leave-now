package net.interstellarai.leavenow.devicetest

import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertTrue
import org.junit.rules.Timeout
import net.interstellarai.leavenow.FakeTflSettings
import java.time.LocalDateTime
import java.util.regex.Pattern
import kotlin.math.min

const val APP = "net.interstellarai.leavenow"

/** Drives the app from outside its process, and reads what Android itself reports about it. */
class Phone {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val density = instrumentation.context.resources.displayMetrics.density

    /** Asking with other flags than UiDevice does would disconnect it. */
    private val automation get() = instrumentation.getUiAutomation(Configurator.getInstance().uiAutomationFlags)

    private val appProcess get() = shell("pidof $APP").trim()

    /** Pending in Android's alarm manager. */
    val systemAlarmIsSet get() = Regex("""Alarm\{.* ${Regex.escape(APP)}\}""") in shell("dumpsys alarm")
    val alarmServiceRuns get() = "ServiceRecord{" in shell("dumpsys activity services $APP/.alarm.AlarmService")
    val soundsAnAlarm
        get() = shell("dumpsys audio").lines().any { "usage=USAGE_ALARM" in it && "state:started" in it }

    private fun isInFront(app: String) =
        shell("dumpsys activity activities").lines().any { "topResumedActivity" in it && " $app/" in it }

    fun shell(command: String): String = device.executeShellCommand(command)

    /** Clearing the app's data also takes back what was allowed. An earlier test may have left the shade open. */
    fun startAfresh() {
        shell("pm clear $APP")
        shell("cmd statusbar collapse")
        for (setting in TEST_SETTINGS) shell("settings delete global ${FakeTflSettings.key(setting)}")
        if (isInAirplaneMode) useAirplaneMode(false)
        Thread.sleep(REMOVED_TASK_KILL_MILLIS)
    }

    fun loseNetwork() = put(FakeTflSettings.OFFLINE, "1")

    /** Unlike [loseNetwork], this also cuts off whatever does not go through the app's own client for TfL. */
    fun useAirplaneMode(on: Boolean = true) {
        shell("cmd connectivity airplane-mode ${if (on) "enable" else "disable"}")
        waitFor("airplane mode to change") { isInAirplaneMode == on }
    }

    private val isInAirplaneMode get() = shell("settings get global airplane_mode_on").trim() == "1"

    private fun put(setting: String, value: String) =
        shell("settings put global ${FakeTflSettings.key(setting)} $value")

    /** At every stop. */
    fun letBusArrive(line: String, inSeconds: Int) =
        put(FakeTflSettings.BUSES, FakeTflSettings.buses(line to inSeconds))

    /** For every journey: by [bus] from `Test Stop`, with a walk of 5 minutes and the app's buffer. Times are London's. */
    fun letWayBe(bus: String, leaveAt: LocalDateTime, arriveAt: LocalDateTime) {
        val departsAt = leaveAt.plusSeconds(WALK_SECONDS + BUFFER_SECONDS)
        put(FakeTflSettings.WAY, FakeTflSettings.way(bus, WALK_SECONDS, departsAt, arriveAt))
    }

    /** When the user must leave for the journey followed before a restart of the phone, which keeps it. */
    var followedLeaveAt: LocalDateTime
        get() = LocalDateTime.parse(shell("settings get global ${FakeTflSettings.key("followed_leave_at")}").trim())
        set(time) {
            shell("settings put global ${FakeTflSettings.key("followed_leave_at")} $time")
        }

    fun setPosition(position: Position) =
        put(FakeTflSettings.POSITION, FakeTflSettings.position(position.latitude, position.longitude))

    fun allowLocation() {
        shell("pm grant $APP android.permission.ACCESS_COARSE_LOCATION")
        shell("pm grant $APP android.permission.ACCESS_FINE_LOCATION")
    }

    /** The URLs that the app has asked for since its data was cleared. */
    fun requests(): List<Uri> =
        shell("run-as $APP cat files/test-requests").lines().filter(String::isNotBlank).map(Uri::parse)

    fun openApp() = shell("am start -W -n $APP/.MainActivity")

    fun allowNotifications() = shell("pm grant $APP android.permission.POST_NOTIFICATIONS")

    fun allowExactAlarms() = shell("appops set $APP SCHEDULE_EXACT_ALARM allow")

    fun goHome() = device.pressHome()

    fun killApp() {
        val process = appProcess
        check(isKnownToAndroid(process)) { "Android does not list the app's process '$process'" }
        shell("run-as $APP kill -9 $process")
        // Android removes the dead app's screen a little later. A start before then brings that one forward, and so
        // leaves the app without a screen.
        waitFor("Android to handle the app's death") { !isKnownToAndroid(process) }
    }

    private fun isKnownToAndroid(process: String) =
        "PID #$process: ProcessRecord{" in shell("dumpsys activity processes $APP")

    /** Opens the app as if for the first time that day, with nothing loaded. */
    fun restartApp() {
        goHome()
        // The key press returns at once. A kill and a new start must not overtake the change to the home screen.
        waitFor("the app to leave the front") { !isInFront(APP) }
        killApp()
        openApp()
    }

    /** Fails its assertion unless the alarm starts to sound at [due]. */
    fun assertSoundsAt(due: LocalDateTime) {
        fun now() = LocalDateTime.now(LONDON)
        while (!soundsAnAlarm) {
            assertTrue("No alarm sounds at $due", now() < due.plusSeconds(60))
            Thread.sleep(500)
        }
        assertTrue("The alarm sounds at ${now()}, not at $due", now() >= due.minusSeconds(10))
    }

    fun find(selector: BySelector): UiObject2 = checkNotNull(look(selector, PATIENCE_MILLIS)) {
        "Not on the screen: $selector. It shows ${nodes(By.text(Pattern.compile("(?s).+"))).flatMap { it.words }}"
    }

    /** Null when it does not appear within [millis]. */
    private fun look(selector: BySelector, millis: Long): UiObject2? {
        val deadline = System.currentTimeMillis() + millis
        while (true) {
            forgetScreen()
            device.findObject(selector)?.let { return it }
            if (System.currentTimeMillis() >= deadline) return null
            Thread.sleep(100)
        }
    }

    /** [expect]s a text or a description in the app. */
    fun expectWords(words: Pattern) = expect("words that match $words") { nodes().find { it.says(words) } }

    /** [expect]s something to tap in the app's list, wherever that is scrolled to. */
    fun expectInList(selector: BySelector): UiObject2 = expect("$selector in the list") {
        findAll(selector).firstOrNull() ?: null.also { if (!scroll(Direction.DOWN, 0.5f)) scrollToTop() }
    }

    private fun scrollToTop() = waitFor("the list to be at its top") { !scroll(Direction.UP) }

    /**
     * Fails its assertion when [look] keeps finding nothing. What it finds, it finds again a while later, because
     * a map moves and lines change while the app is still loading.
     */
    fun <T : Any> expect(what: String, millis: Long = PATIENCE_MILLIS, look: () -> T?): T {
        val deadline = System.currentTimeMillis() + millis
        do {
            if (look() != null) {
                Thread.sleep(SETTLED_AFTER_MILLIS)
                look()?.let { return it }
            }
            Thread.sleep(500)
        } while (System.currentTimeMillis() < deadline)
        throw AssertionError("Not on the screen: $what. It shows ${nodes().flatMap { it.words }}")
    }

    /** What a screen reader reads out for one thing on the screen, and where that is. */
    class Node(val words: List<String>, val bounds: Rect) {
        fun says(pattern: Pattern) = words.any { pattern.matcher(it).matches() }
    }

    /** Of the app only, so without the clock in the status bar. */
    fun nodes(): List<Node> = nodes(By.pkg(APP))

    private fun nodes(selector: BySelector): List<Node> = read(selector) { shown ->
        val words = listOfNotNull(shown.text, shown.contentDescription).filter(String::isNotBlank)
        Node(words, shown.visibleBounds)
    }.filter { it.words.isNotEmpty() }

    private fun <T> read(selector: BySelector, convert: (UiObject2) -> T): List<T> {
        repeat(10) {
            forgetScreen()
            try {
                return device.findObjects(selector).map(convert)
            } catch (_: StaleObjectException) {
                // The screen changed in between.
            }
        }
        error("The screen keeps changing")
    }

    /**
     * Android keeps what it last read of the screen until the app reports a change, and the app does not report every
     * change. Setting the service's information again makes Android drop it.
     */
    private fun forgetScreen() {
        automation.serviceInfo = automation.serviceInfo
    }

    private fun screenshot(): Picture {
        val screen = checkNotNull(automation.takeScreenshot()) { "Android took no screenshot" }
            .copy(Bitmap.Config.ARGB_8888, false)
        val pixels = IntArray(screen.width * screen.height)
        screen.getPixels(pixels, 0, screen.width, 0, 0, screen.width, screen.height)
        return Picture(pixels, screen.width, density, Rect(0, 0, screen.width, screen.height))
    }

    /**
     * What [look] finds on the part of the map that a panel with [panel] in it leaves free. The lowest words that match
     * are the panel's, because a marker on the map may say the same.
     */
    fun <T : Any> expectOnMap(what: String, panel: Pattern, look: (Picture) -> T?): T {
        find(By.pkg(APP).desc(MAP))
        return expect("$what on the map") { visibleMap(panel)?.let { look(screenshot().within(it)) } }
    }

    private fun visibleMap(panel: Pattern): Rect? {
        val shown = nodes()
        val map = shown.find { it.says(MAP) }?.bounds ?: return null
        val panelTop = shown.filter { it.says(panel) }.maxOfOrNull { it.bounds.top } ?: return null
        return Rect(map.left, map.top, map.right, min(map.bottom, panelTop - dp(24))).takeIf { it.height() > 0 }
    }

    private fun dp(length: Int) = (length * density).toInt()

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
            look(next, 10_000)?.let { return it }
        }
        return find(next)
    }

    fun shows(text: String): Boolean {
        forgetScreen()
        return device.hasObject(By.text(text))
    }

    /**
     * The app's list, by [share] of its height. False when nothing moved: it is at its end, or all of it fits on the
     * screen. UiAutomator's own answer relies on scroll events, which Compose leaves out or sends with an old position.
     */
    private fun scroll(direction: Direction, share: Float = 1f): Boolean {
        val before = nodes().map { it.bounds.top }
        // Not a row within it, such as the kinds of way.
        findAll(By.pkg(APP).scrollable(true)).maxByOrNull { it.visibleBounds.height() }?.scroll(direction, share)
        return nodes().map { it.bounds.top } != before
    }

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

    /** Of the first departure on an open stop. A screen reader also hears when that means leaving. */
    private val setAlarmButton = By.desc(Pattern.compile("Set alarm.*"))

    fun setAlarm() = find(setAlarmButton).click()

    /** Leaves the board of a stop open where the only bus must be left for in [leaveInSeconds]. */
    fun openBoard(leaveInSeconds: Int, walkSeconds: Int = 60) {
        openApp()
        saveTestStop(walkSeconds)
        // Only now, because getting here can take a slow emulator minutes.
        val beforeBuffer = System.currentTimeMillis() + (leaveInSeconds + walkSeconds) * 1000L
        put(FakeTflSettings.ARRIVAL_BEFORE_BUFFER, "$beforeBuffer")
        tapUntil(setAlarmButton, By.textStartsWith(TEST_STOP))
    }

    private fun findAll(selector: BySelector): List<UiObject2> {
        forgetScreen()
        return device.findObjects(selector)
    }

    /** From the screen that opens the app. */
    fun showSavedStops() = tapUntil(By.text("Add stop"), By.text("My stops"))

    /** From the screen that opens the app, to the saved stops. */
    fun saveTestStop(walkSeconds: Int) {
        showSavedStops()
        tapUntil(By.clazz("android.widget.EditText"), By.text("Add stop")).text = "Test"
        tapUntil(By.text(TEST_STOP), By.text("Search"))
        tapUntil(By.text("Save stop"), By.text(TEST_STOP))
        val (nameField, walkField) = device.findObjects(By.clazz("android.widget.EditText"))
        nameField.text = TEST_STOP // The app proposes the stop's name with its direction.
        walkField.text = walkSeconds.toString()
        tapUntil(By.text("Add stop"), By.text("Save"))
    }

    companion object {
        /** Says where a test is stuck. Android's shell commands have no time limit of their own. */
        fun timeLimit(seconds: Long = 480): Timeout = Timeout.seconds(seconds)

        /** For an emulator without hardware acceleration. */
        private const val PATIENCE_MILLIS = 60_000L
        private const val SETTLED_AFTER_MILLIS = 3_000L

        /** The one that the test's TfL knows. */
        const val TEST_STOP = "Test Stop"
        private const val WALK_SECONDS = 300L
        private const val BUFFER_SECONDS = 60L
        private val MAP = Pattern.compile("Map of .+")
        private val TEST_SETTINGS =
            with(FakeTflSettings) {
                listOf(OFFLINE, ARRIVAL_BEFORE_BUFFER, BUSES, POSITION, WAY, "followed_leave_at")
            }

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
