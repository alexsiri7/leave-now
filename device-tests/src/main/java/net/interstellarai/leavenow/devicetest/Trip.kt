package net.interstellarai.leavenow.devicetest

import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiObject2
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.regex.Pattern

/**
 * What the app is taken to call what getting to a place by a time needs. An issue that builds one may choose another
 * name here, and change how [Trip] operates it, but not change what a test asserts.
 */
object TripWords {
    /** The title of the screen that opens the app. */
    const val GET_TO = "Get to"
    const val MY_STOPS = "My stops"
    const val AS_SOON_AS_I_CAN = "As soon as I can"
    const val ADD_PLACE = "Add a place"
    const val TELL_ME = "Tell me when to leave"
    const val GOT_IT = "Got it"

    /** The description of a button. */
    const val LESS_TIME_TO_GET_OUT = "Less time to get out"

    /** The title of the search for the address of a saved place. */
    val addressOf: Pattern = Pattern.compile("Address of .*")
    val startHere: Pattern = Pattern.compile("(?i)(from )?current location")
    val asksForStart: Pattern = Pattern.compile("(?is).*\\b(from|start(s|ing)?)\\b.*")
    val leaveNow: Pattern = Pattern.compile("(?is).*\\bleave (now|at once|in less than 1 min)\\b.*")

    /** Not the app's own name, "Leave Now", which Android writes above a notification. */
    val followed: Pattern = Pattern.compile("(?s).*\\b[Ll]eave\\b(?! Now\\b).*")
    val stillInTime: Pattern = Pattern.compile("(?is).*\\b(in|on) time\\b.*")

    val noWayLeft: Pattern = Pattern.compile("(?is).*\\bno (other )?way\\b.*")

    fun minutesLate(minutes: Int): Pattern =
        Pattern.compile("(?is)(?=.*\\b$minutes min(ute)?s?\\b)(?=.*\\blate\\b).*")

    fun checkedAgo(minutes: LongRange): Pattern =
        Pattern.compile("(?is)(?=.*\\b(checked|ago|old)\\b).*\\b(${minutes.joinToString("|")}) min(ute)?s?\\b.*")
}

private val clock = DateTimeFormatter.ofPattern("HH:mm")

/** By a 24-hour clock in London. */
fun at(time: LocalDateTime): Pattern = containing(time.format(clock))

fun containing(word: String, at: LocalDateTime): Pattern = containing(word, at.format(clock))

/** By the clock, or as the minutes from now, which an app can round either way. */
fun leavingAt(time: LocalDateTime): Pattern {
    val minutes = ChronoUnit.MINUTES.between(LocalDateTime.now(LONDON), time)
    return Pattern.compile("(?is).*\\b(${time.format(clock)}|($minutes|${minutes + 1}) min(ute)?s?)\\b.*")
}

/** So that the app shows times as [at] writes them. */
class LondonClock(private val phone: Phone) : TestRule {
    override fun apply(base: Statement, description: Description) = object : Statement() {
        override fun evaluate() = phone.inTimeZone("Europe/London") {
            val clockFormat = phone.clockFormat
            phone.clockFormat = "24"
            try {
                base.evaluate()
            } finally {
                phone.clockFormat = clockFormat
            }
        }
    }
}

/** Gets somewhere on the app's screens. What is not built yet fails its assertion, as [Phone.expect] does. */
class Trip(private val phone: Phone) {
    private val planner = JourneyPlanner(phone)
    private val field = By.clazz("android.widget.EditText")

    fun open() {
        phone.openApp()
        expectOpening()
    }

    /** As if for the first time that day. */
    fun reopen(whileStopped: () -> Unit = {}) {
        phone.restartApp(whileStopped)
        expectOpening()
    }

    private fun expectOpening() = phone.expect(By.text(TripWords.GET_TO))

    /** From the screen that opens the app. */
    fun showSavedStops() {
        phone.expectAfterTapping(By.text("Add stop"), By.text(TripWords.MY_STOPS))
    }

    fun openSavedStops() {
        open()
        showSavedStops()
    }

    /** As [reopen]. */
    fun reopenSavedStops(whileStopped: () -> Unit = {}) {
        reopen(whileStopped)
        showSavedStops()
    }

    /** From the screen that opens the app, and back to it. [name] is `Home` or `Work`, and not set yet. */
    fun setPlace(name: String, address: Address) {
        choose(name)
        phone.expect(By.text(TripWords.addressOf))
        planner.chooseAddress(address)
        // The place is now the destination too.
        expectWayBy("Northern")
        reopen()
    }

    /** From the screen that opens the app, and back to it. */
    fun addPlace(name: String, address: Address) {
        choose(TripWords.ADD_PLACE)
        phone.expect(By.text(TripWords.addressOf))
        planner.chooseAddress(address)
        phone.expect(By.text("Save"))
        phone.expect(field).text = name
        phone.tap("Save")
        phone.expectInList(By.text(name))
    }

    /** From the screen that opens the app. */
    fun choose(name: String) = phone.expectInList(By.text(name)).click()

    /** On the screen that opens the app. */
    fun arriveBy(time: LocalDateTime) {
        phone.expect(By.text(TripWords.AS_SOON_AS_I_CAN)).click()
        planner.enterTime(PlannerWords.ARRIVE_BY, time)
    }

    /** From the page with the ways, which start at the current location. */
    fun startFrom(name: String) {
        phone.expect(By.text(TripWords.startHere)).click()
        phone.expectInList(By.text(name)).click()
    }

    /** When the app asks only for the start. */
    fun startAtStop(name: String) {
        val question = phone.expect(By.pkg(APP).text(TripWords.asksForStart))
        if (phone.findAll(field).isEmpty()) question.click()
        phone.expect(field)
        // Not the whole name, which would then be in the field as well as in the result.
        planner.search(name.substringBefore(' '))
        phone.expect(By.text(name)).click()
    }

    /** The test's TfL plans a journey by the Northern line and the DLR, unless the test sets the ways. */
    fun expectWayBy(line: String): UiObject2 = phone.expect(By.pkg(APP).textContains(line))

    fun select(way: Way) = phone.expectInList(By.pkg(APP).text(at(way.arriveAt))).click()

    fun expectSelected(way: Way) = phone.expect("the way that arrives at ${way.arriveAt} as the selected one") {
        phone.chosen().find { words -> words.any { at(way.arriveAt).matcher(it).matches() } }
    }

    /** The selected way. */
    fun follow() {
        phone.expect(By.text(TripWords.TELL_ME)).click()
        phone.expect("a followed journey") {
            Unit.takeIf { phone.systemAlarmIsSet && !phone.shows(TripWords.TELL_ME) }
        }
    }

    /** Opens the app, and expects it to follow a journey that must be left for at [leaveAt], by [line] if given. */
    fun expectFollowed(leaveAt: LocalDateTime, line: String? = null, millis: Long = 30_000) {
        phone.goHome()
        phone.openApp()
        phone.expect("a followed journey to leave for at $leaveAt", millis) {
            val nodes = phone.nodes()
            nodes.takeIf {
                nodes.any { it.says(leavingAt(leaveAt)) } &&
                    (line == null || nodes.any { it.says(containing(line)) }) &&
                    nodes.none { it.says(Pattern.compile("${TripWords.GET_TO}|${TripWords.TELL_ME}")) }
            }
        }
    }
}
