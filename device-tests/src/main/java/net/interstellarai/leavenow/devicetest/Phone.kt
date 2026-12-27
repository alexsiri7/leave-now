package net.interstellarai.leavenow.devicetest

import android.graphics.Bitmap
import android.graphics.Point
import android.graphics.Rect
import android.net.Uri
import android.os.ParcelFileDescriptor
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
import java.io.File
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.regex.Pattern
import kotlin.math.min

const val APP = "net.interstellarai.leavenow"

/**
 * What the redesign is taken to call what a screen reader must be able to find. An issue that builds one may choose
 * another name here, but not change what a test asserts.
 */
object Redesign {
    val map: Pattern = Pattern.compile("Map( of .+)?")
    const val MAP_INFORMATION = "Map information"

    /** For a walk and buffer of 5 minutes, a 38 in 3 minutes and a 73 in 7. */
    val lineOfTime: Pattern =
        Pattern.compile("(?s).*walk takes 5.*38 in 3.*too soon.*73 in 7.*caught.*")
}

/**
 * A journey by one line, for [Phone.letWaysBe]. [line] is a bus route or TfL's ID of a Tube line. The user must leave
 * at [leaveAt], with a walk of [walkMinutes] by the app's own reckoning and its buffer. Without [leaveAt] that is a few
 * seconds after each time TfL is asked. Times are London time.
 */
class Way(val line: String, val leaveAt: LocalDateTime?, val arriveAt: LocalDateTime, walkMinutes: Int = 5) {
    private val mode = if (line.first().isDigit()) "bus" else "tube"
    private val walkSeconds = walkMinutes * 60L

    /** When the ride leaves. */
    val departsAt: LocalDateTime? = leaveAt?.plusSeconds(walkSeconds + BUFFER_SECONDS)

    val setting: String
        get() {
            val departure = departsAt?.truncatedTo(ChronoUnit.SECONDS) ?: "+${walkSeconds + BUFFER_SECONDS + 20}"
            return "$mode/$line/$walkSeconds/$departure/${arriveAt.truncatedTo(ChronoUnit.SECONDS)}"
        }

    private companion object {
        const val BUFFER_SECONDS = 60L
    }
}

/** Drives the app from outside its process, and reads what Android itself reports about it. */
class Phone {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val density = instrumentation.context.resources.displayMetrics.density

    /** Asking with other flags than UiDevice does would disconnect it. */
    private val automation get() = instrumentation.getUiAutomation(Configurator.getInstance().uiAutomationFlags)

    val appProcess get() = shell("pidof $APP").trim()

    /** Pending in Android's alarm manager. */
    val systemAlarmIsSet get() = Regex("""Alarm\{.* ${Regex.escape(APP)}\}""") in shell("dumpsys alarm")
    val alarmServiceRuns get() = "ServiceRecord{" in shell("dumpsys activity services $APP/.alarm.AlarmService")
    val soundsAnAlarm
        get() = shell("dumpsys audio").lines().any { "usage=USAGE_ALARM" in it && "state:started" in it }

    /** By the ID of its notification. */
    val dropAlertIsShown get() = "|$APP|4|" in shell("cmd notification list")

    /**
     * What each of the app's alerts says: a notification that appears over what is on the screen, with sound and
     * vibration if the phone allows them. Unlike the shade, this has neither the app's name nor other notifications.
     */
    val alerts: List<String>
        get() = shell("dumpsys notification --noredact").split("NotificationRecord(").drop(1)
            .filter { ALERT_OF_APP.containsMatchIn(it.lineSequence().first()) }
            .map { alert ->
                NOTIFICATION_TEXT.findAll(alert.substringBefore("stats=")).joinToString("\n") { it.groupValues[1] }
            }

    val settingsAreOpen get() = isInFront("com.android.settings")

    private fun isInFront(app: String) =
        shell("dumpsys activity activities").lines().any { "topResumedActivity" in it && " $app/" in it }

    fun shell(command: String): String = device.executeShellCommand(command)

    /** Clearing the app's data also takes back what was allowed. An earlier test may have left the shade open. */
    fun startAfresh() {
        shell("pm clear $APP")
        shell("cmd statusbar collapse")
        for (setting in TEST_SETTINGS) shell("settings delete global leave_now_test_$setting")
        if (isInAirplaneMode) useAirplaneMode(false)
        useDarkTheme(false)
        useGreyscale(false)
        Thread.sleep(REMOVED_TASK_KILL_MILLIS)
    }

    fun loseNetwork() = shell("settings put global leave_now_test_offline 1")

    /** Unlike [loseNetwork], this also cuts off whatever does not go through the app's own client for TfL. */
    fun useAirplaneMode(on: Boolean = true) {
        shell("cmd connectivity airplane-mode ${if (on) "enable" else "disable"}")
        waitFor("airplane mode to change") { isInAirplaneMode == on }
    }

    private val isInAirplaneMode get() = shell("settings get global airplane_mode_on").trim() == "1"

    fun useDarkTheme(on: Boolean = true) = shell("cmd uimode night ${if (on) "yes" else "no"}")

    fun useGreyscale(on: Boolean = true) {
        if (on) shell("settings put secure accessibility_display_daltonizer 0") // Not a correction, but no colour.
        shell("settings put secure accessibility_display_daltonizer_enabled ${if (on) 1 else 0}")
    }

    /** At every stop, as a line and how many seconds away it is. */
    fun letBusesArrive(vararg buses: Pair<String, Int>) {
        val now = System.currentTimeMillis()
        val list = buses.joinToString(",") { (line, seconds) -> "$line@${now + seconds * 1000L}" }
        shell("settings put global leave_now_test_buses $list")
    }

    /** `error`, or `none` for no departures. */
    fun letOtherStopAnswer(answer: String) =
        shell("settings put global leave_now_test_answer_$OTHER_STOP_ID $answer")

    /** `walking` or `northern`. */
    fun leaveOutPathOf(leg: String) = shell("settings put global leave_now_test_no_path $leg")

    /**
     * Of every journey, by the 73 from `Test Stop` to `Other Stop`, or on foot all the way without [firstBus], which is
     * London time.
     */
    fun letFirstWalkBe(metres: Int, firstBus: LocalDateTime? = null) {
        shell("settings put global leave_now_test_walk_metres $metres")
        if (firstBus == null) {
            shell("settings delete global leave_now_test_first_bus")
        } else {
            shell("settings put global leave_now_test_first_bus $firstBus")
        }
    }

    /** For every journey, in TfL's order. TfL gives the first three that the modes asked for allow. */
    fun letWaysBe(vararg ways: Way) =
        shell("settings put global leave_now_test_ways ${ways.joinToString(",") { it.setting }}")

    /** By TfL's ID. */
    fun suspendLine(id: String) = shell("settings put global leave_now_test_suspended $id")

    /** When the user must leave for the journey followed before a restart of the phone, which keeps it. */
    var followedLeaveAt: LocalDateTime
        get() = LocalDateTime.parse(shell("settings get global leave_now_test_followed_leave_at").trim())
        set(time) {
            shell("settings put global leave_now_test_followed_leave_at $time")
        }

    fun failAddressSearches() = shell("settings put global leave_now_test_answer_addresses error")

    fun setPosition(position: Position) =
        shell("settings put global leave_now_test_position ${position.latitude},${position.longitude}")

    fun allowLocation() {
        shell("pm grant $APP android.permission.ACCESS_COARSE_LOCATION")
        shell("pm grant $APP android.permission.ACCESS_FINE_LOCATION")
    }

    /** The app must not run, because Android would kill it. */
    fun refuseLocation() {
        shell("pm revoke $APP android.permission.ACCESS_FINE_LOCATION")
        shell("pm revoke $APP android.permission.ACCESS_COARSE_LOCATION")
    }

    /** Opens [text] with this app as a calendar does with where an event is. Expects Android to offer that. */
    fun openAsLocation(text: String) {
        val intent = "-a android.intent.action.VIEW -d geo:0,0?q=${Uri.encode(text)}"
        assertOffered(intent)
        shell("am start -W $intent -p $APP")
    }

    /** Chooses this app for [text] that is selected in another one. Expects Android to offer that. */
    fun openSelectedText(text: String) {
        assertOffered("-a $PROCESS_TEXT -t text/plain")
        // A URI, because Android splits a command at every space.
        shell("am start -W intent:#Intent;action=$PROCESS_TEXT;type=text/plain;package=$APP;" +
            "S.android.intent.extra.PROCESS_TEXT=${Uri.encode(text)};end")
    }

    private fun assertOffered(intent: String) = assertTrue(
        "Android does not offer the app for $intent",
        "$APP/" in shell("cmd package query-activities --brief $intent"),
    )

    /** The URLs that the app has asked for since its data was cleared. */
    fun requests(): List<Uri> =
        shell("run-as $APP cat files/test-requests").lines().filter(String::isNotBlank).map(Uri::parse)

    fun openApp() = shell("am start -W -n $APP/.MainActivity")

    fun allowNotifications() = shell("pm grant $APP android.permission.POST_NOTIFICATIONS")

    fun allowExactAlarms(allowed: Boolean = true) =
        shell("appops set $APP SCHEDULE_EXACT_ALARM ${if (allowed) "allow" else "deny"}")

    fun goHome() = device.pressHome()

    fun goBack() = device.pressBack()

    /** The app in front stops, and comes back as it was. */
    fun turnScreenOffAndOn() {
        device.sleep()
        waitFor("the app to stop") { "mStopped=true" in shell("dumpsys activity $APP/.MainActivity") }
        device.wakeUp()
        shell("wm dismiss-keyguard")
    }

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
    fun restartApp(whileStopped: () -> Unit = {}) {
        goHome()
        // The key press returns at once. A kill and a new start must not overtake the change to the home screen.
        waitFor("the app to leave the front") { !isInFront(APP) }
        killApp()
        whileStopped()
        openApp()
    }

    /** Without its key the app cannot read its database, as when Android Keystore fails for a while. */
    fun hideDatabaseKey() = moveInApp(DATABASE_KEY, HIDDEN_DATABASE_KEY)

    fun restoreDatabaseKey() = moveInApp(HIDDEN_DATABASE_KEY, DATABASE_KEY)

    private fun moveInApp(from: String, to: String) {
        shell("run-as $APP mv $from $to")
        check(shell("run-as $APP ls $to").trim() == to) { "$from was not moved to $to" }
    }

    /**
     * Before the app first opens, so that it cannot store a key and [installDatabase]'s stays as it is. Android replaces
     * an empty directory in the key's place, but not one with something in it.
     */
    fun preventDatabaseEncryption() {
        shell("run-as $APP mkdir -p $DATABASE_KEY/in-the-way")
        check(shell("run-as $APP ls $DATABASE_KEY").trim() == "in-the-way") { "The key's place was not taken" }
    }

    /** The app deletes the plain database once it has an encrypted one. */
    val databaseIsPlain get() = "leave-now.db" in shell("run-as $APP ls databases").lines()

    /** Before the app first opens. The database is of a version from before it was encrypted. */
    fun installDatabase(database: File) {
        shell("run-as $APP mkdir -p databases")
        val command = "run-as $APP dd of=databases/leave-now.db"
        val (output, input) = automation.executeShellCommandRw(command)
        ParcelFileDescriptor.AutoCloseOutputStream(input).use { it.write(database.readBytes()) }
        ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes() } // Ends when the command does.
        val size = shell("run-as $APP stat -c %s databases/leave-now.db").trim()
        check(size == "${database.length()}") { "The database was not copied: $size" }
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

    /** Runs [test] with the phone in another time zone. */
    fun inTimeZone(zone: String, test: () -> Unit) {
        val before = timeZone
        timeZone = zone
        try {
            test()
        } finally {
            timeZone = before.ifEmpty { "GMT" }
        }
    }

    /** Empty when the phone was never told one. */
    private var timeZone: String
        get() = shell("getprop persist.sys.timezone").trim()
        set(zone) {
            shell("cmd alarm set-timezone $zone")
            waitFor("the time zone to change") { timeZone == zone }
        }

    /** `12` or `24`. Null leaves it to the phone's language. */
    var clockFormat: String?
        get() = shell("settings get system time_12_24").trim().takeUnless { it == "null" }
        set(format) {
            shell(if (format == null) "settings delete system time_12_24" else "settings put system time_12_24 $format")
            check(clockFormat == format) { "The clock format was not changed to $format" }
        }

    /** For what works today. See [expect] for what does not yet. */
    fun find(selector: BySelector, millis: Long = PATIENCE_MILLIS): UiObject2 =
        checkNotNull(look(selector, millis)) { notShown(selector) }

    /** For what the test is there to prove: fails its assertion. */
    fun expect(selector: BySelector, millis: Long = EXPECTED_WITHIN_MILLIS): UiObject2 =
        look(selector, millis) ?: throw AssertionError(notShown(selector))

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

    /** What all of the app's list says, from its top to its end. */
    fun wordsInList(): List<String> {
        scrollToTop()
        val words = mutableSetOf<String>()
        do {
            words += nodes().flatMap { it.words }
        } while (scroll(Direction.DOWN, 0.5f))
        return words.toList()
    }

    fun scrollToTop() = waitFor("the list to be at its top") { !scroll(Direction.UP) }

    /** What each thing on the screen says that is marked as the chosen one. */
    fun chosen(): List<List<String>> {
        // Android has one mark for a tab and another for a radio button.
        val areas = listOf(By.pkg(APP).checked(true), By.pkg(APP).selected(true))
            .flatMap { marked -> read(marked) { it.visibleBounds } }
        val nodes = nodes()
        return areas.map { area -> nodes.filter { area.contains(it.bounds) }.flatMap { it.words } }
    }

    /**
     * Fails its assertion when [look] keeps finding nothing. What it finds, it finds again a while later, because
     * a map moves and lines change while the app is still loading.
     */
    fun <T : Any> expect(what: String, millis: Long = EXPECTED_WITHIN_MILLIS, look: () -> T?): T {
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

    private fun notShown(selector: BySelector) =
        "Not on the screen: $selector. It shows ${nodes(By.text(Pattern.compile("(?s).+"))).flatMap { it.words }}"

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

    fun screenshot(): Picture {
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
        expect(By.pkg(APP).desc(Redesign.map))
        return expect("$what on the map") { visibleMap(panel)?.let { look(screenshot().within(it)) } }
    }

    private fun visibleMap(panel: Pattern): Rect? {
        val shown = nodes()
        val map = shown.find { it.says(Redesign.map) }?.bounds ?: return null
        val panelTop = shown.filter { it.says(panel) }.maxOfOrNull { it.bounds.top } ?: return null
        return Rect(map.left, map.top, map.right, min(map.bottom, panelTop - dp(24))).takeIf { it.height() > 0 }
    }

    fun dp(length: Int) = (length * density).toInt()

    fun tapAt(point: Point) = device.click(point.x, point.y)

    fun swipeAcross(area: Rect) = device.swipe(
        area.centerX(), area.centerY(), area.left + area.width() / 5, area.centerY(), 20,
    )

    fun tap(text: String) = find(By.text(text)).click()

    /**
     * Taps until [next] is on the screen and returns it. Android drops a tap on a window that is shown but not ready
     * for touches yet.
     */
    fun tapUntil(next: BySelector, button: BySelector): UiObject2 = tapWhileMissing(next, button) ?: find(next)

    /** As [tapUntil], for what may not be built yet: fails its assertion. */
    fun expectAfterTapping(next: BySelector, button: BySelector): UiObject2 {
        expect(button)
        return tapWhileMissing(next, button) ?: expect(next)
    }

    private fun tapWhileMissing(next: BySelector, button: BySelector): UiObject2? {
        repeat(PATIENCE_MILLIS.toInt() / 10_000) {
            try {
                device.findObject(button)?.click()
            } catch (_: StaleObjectException) {
                // The screen changed in between, perhaps to the one with [next].
            }
            look(next, 10_000)?.let { return it }
        }
        return null
    }

    fun shows(text: String): Boolean {
        forgetScreen()
        return device.hasObject(By.text(text))
    }

    /**
     * The app's list, by [share] of its height. False when nothing moved: it is at its end, or all of it fits on the
     * screen. UiAutomator's own answer relies on scroll events, which Compose leaves out or sends with an old position.
     */
    fun scroll(direction: Direction, share: Float = 1f): Boolean {
        val before = nodes().map { it.bounds.top }
        findAll(By.pkg(APP).scrollable(true)).firstOrNull()?.scroll(direction, share)
        return nodes().map { it.bounds.top } != before
    }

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

    fun tapDescriptionIfShown(description: String) {
        findAll(By.desc(description)).firstOrNull()?.click()
    }

    private fun tapDescription(description: String) = find(By.desc(description)).click()

    /** Of the first departure on an open stop. A screen reader also hears when that means leaving. */
    private val setAlarmButton = By.desc(Pattern.compile("Set alarm.*"))

    fun setAlarm() = find(setAlarmButton).click()

    /** Leaves the board of a stop open where the only bus must be left for in [leaveInSeconds]. */
    fun openBoard(leaveInSeconds: Int, walkSeconds: Int = 60) {
        openApp()
        saveStop("Test Stop", walkSeconds)
        // Only now, because getting here can take a slow emulator minutes.
        val beforeBuffer = System.currentTimeMillis() + (leaveInSeconds + walkSeconds) * 1000L
        shell("settings put global leave_now_test_arrival_before_buffer $beforeBuffer")
        tapUntil(setAlarmButton, By.textStartsWith("Test Stop"))
    }

    /** Of the stop that is open: its name, its exact walk time and its extra time to get in. */
    fun savedFields(): List<String> {
        val field = By.clazz("android.widget.EditText")
        tapUntil(field, By.desc("Edit stop"))
        return findAll(field).map { it.text.orEmpty() }
    }

    fun findAll(selector: BySelector): List<UiObject2> {
        forgetScreen()
        return device.findObjects(selector)
    }

    /** From the screen that opens the app. Stays on the saved stops when they are open already. */
    fun showSavedStops() = tapUntil(By.text("Add stop"), By.text(TripWords.MY_STOPS))

    /**
     * From the screen that opens the app or the saved stops, to the saved stops. The test's TfL knows `Test Stop` and
     * `Other Stop`. Without [walkSeconds] the walk time depends on the position.
     */
    fun saveStop(name: String, walkSeconds: Int?) {
        showSavedStops()
        tapUntil(By.clazz("android.widget.EditText"), By.text("Add stop")).text = name.substringBefore(' ')
        tapUntil(By.text(name), By.text("Search"))
        tapUntil(By.text("Save stop"), By.text(name))
        val (nameField, walkField) = device.findObjects(By.clazz("android.widget.EditText"))
        nameField.text = name // The app proposes the stop's name with its direction.
        walkField.text = walkSeconds?.toString().orEmpty()
        tapUntil(By.text("Add stop"), By.text("Save"))
    }

    /** From the screen that opens the app or the saved stops. */
    fun openStop(name: String): UiObject2 {
        showSavedStops()
        return tapUntil(By.desc("Edit stop"), By.text(name))
    }

    /** From the screen that opens the app, to what settings say about location, which is at their end. */
    fun openLocationSettings() {
        tapUntil(By.text("Walking pace"), By.desc("Settings"))
        val settings = find(By.scrollable(true))
        waitFor("what settings say about location") {
            nodes().any { "Location" in it.words } || settings.scroll(Direction.DOWN, 1f).let { false }
        }
        settings.scroll(Direction.DOWN, 1f) // The text is below its title.
    }

    /** From the screen that opens the app, from where the phone is to Canary Wharf. */
    fun planJourney() {
        with(JourneyPlanner(this)) {
            open()
            goToStop("Canary Wharf")
        }
        find(By.textContains("Northern"))
    }

    /** The option is below the map, which may name the line too. */
    fun selectJourney() = device.findObjects(By.textContains("Northern")).maxBy { it.visibleBounds.top }.click()

    companion object {
        /** Says where a test is stuck. Android's shell commands have no time limit of their own. */
        fun timeLimit(seconds: Long = 480): Timeout = Timeout.seconds(seconds)

        private const val PROCESS_TEXT = "android.intent.action.PROCESS_TEXT"

        /** For an emulator without hardware acceleration. */
        private const val PATIENCE_MILLIS = 60_000L

        /** Shorter, because a test waits this long for each thing that is not built yet. */
        private const val EXPECTED_WITHIN_MILLIS = 30_000L
        private const val SETTLED_AFTER_MILLIS = 3_000L

        private const val OTHER_STOP_ID = "490000130X"
        private val TEST_SETTINGS = listOf(
            "offline", "arrival_before_buffer", "buses", "answer_$OTHER_STOP_ID", "answer_addresses", "position",
            "no_path", "walk_metres", "first_bus", "ways", "suspended", "followed_leave_at",
        )

        private val ALERT_OF_APP = Regex("""pkg=${Regex.escape(APP)} .* importance=[45] """)

        /** Among the extras of a notification, as `android.title=String (Leave at 18:04)`. Can have several lines. */
        private val NOTIFICATION_TEXT =
            Regex("""(?ims)^ +android\.[a-z.]*(?:title|text)[a-z.]*=\w+ \((.*?)\)\n(?= *(?:[\w.]+=|\}))""")

        private const val DATABASE_KEY = "no_backup/leave-now.key"
        private const val HIDDEN_DATABASE_KEY = "no_backup/hidden.key"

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
