package net.interstellarai.leavenow.devicetest

import android.net.Uri
import androidx.test.uiautomator.By
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.regex.Pattern
import kotlin.math.abs

val LONDON: ZoneId = ZoneId.of("Europe/London")

/** An address that the test's TfL knows by [typed], and calls [shown] with its borough. */
class Address(val typed: String, val shown: String)

data class Position(val latitude: Double, val longitude: Double) {
    fun isNear(other: Position) =
        abs(latitude - other.latitude) < 0.001 && abs(longitude - other.longitude) < 0.001
}

/** Whether TfL was asked for the ways between these two. */
fun Uri.isJourney(from: Position, to: Position): Boolean {
    if (pathSegments.firstOrNull() != "Journey") return false
    val (_, _, start, _, end) = pathSegments
    return start.toPosition()?.isNear(from) == true && end.toPosition()?.isNear(to) == true
}

val Uri.leavesNow get() = listOf("timeIs", "date", "time").all { getQueryParameter(it) == null }

/** Null for a text to look up. */
private fun String.toPosition(): Position? {
    val numbers = split(",").map { it.toDoubleOrNull() ?: return null }
    return if (numbers.size == 2) Position(numbers[0], numbers[1]) else null
}

/** Matches a text with this whole [word] in it. */
fun containing(word: String): Pattern = Pattern.compile("(?is).*\\b${Pattern.quote(word)}\\b.*")

/** By the clock, or as the minutes from now, which an app can round either way. */
private fun leavingAt(time: LocalDateTime): Pattern {
    val minutes = ChronoUnit.MINUTES.between(LocalDateTime.now(LONDON), time)
    val clockTime = time.format(DateTimeFormatter.ofPattern("HH:mm"))
    return Pattern.compile("(?is).*\\b($clockTime|($minutes|${minutes + 1}) min(ute)?s?)\\b.*")
}

/** Gets somewhere on the app's screens. */
class Trip(private val phone: Phone) {
    fun open() {
        phone.openApp()
        findOpening()
    }

    /** As if for the first time that day. */
    fun reopen() {
        phone.restartApp()
        findOpening()
    }

    private fun findOpening() = phone.find(By.text(GET_TO))

    /** From the screen that opens the app, and back to it. [name] is `Home` or `Work`, and not set yet. */
    fun setPlace(name: String, address: Address) {
        choose(name)
        phone.find(By.text(Pattern.compile("Address of .*")))
        phone.find(By.clazz("android.widget.EditText")).text = address.typed
        phone.tap("Search")
        phone.find(By.pkg(APP).text(containing(address.shown))).click()
        // The place is now the destination too.
        expectWayByNorthernLine()
        reopen()
    }

    /** From the screen that opens the app. */
    fun choose(name: String) = phone.expectInList(By.text(name)).click()

    /** The test's TfL plans a journey by that and the DLR, unless the test sets the way. */
    fun expectWayByNorthernLine() = phone.expectInList(By.pkg(APP).textContains("Northern"))

    /** From anywhere, with location allowed from then on. Returns when the user must leave, to the minute or later. */
    fun followToWork(leaveInMinutes: Long): LocalDateTime {
        phone.allowLocation()
        phone.setPosition(Position(51.4975, -0.1040))
        open()
        setPlace("Work", Address("34 Sample St", "34 SAMPLE STREET"))
        // Only now, because getting here can take a slow emulator minutes.
        val leaveAt = LocalDateTime.now(LONDON).plusMinutes(leaveInMinutes)
        phone.letWayBe("73", leaveAt, arriveAt = leaveAt.plusMinutes(30))
        choose("Work")
        follow()
        return leaveAt
    }

    /** The selected way. */
    fun follow() {
        phone.find(By.text(TELL_ME)).click()
        phone.expect("a followed journey") { Unit.takeIf { phone.systemAlarmIsSet && !phone.shows(TELL_ME) } }
    }

    /** Opens the app, and expects it to follow a journey that must be left for at [leaveAt], by [line]. */
    fun expectFollowed(leaveAt: LocalDateTime, line: String) {
        phone.goHome()
        phone.openApp()
        phone.expect("a followed journey to leave for at $leaveAt") {
            val nodes = phone.nodes()
            nodes.takeIf {
                nodes.any { it.says(leavingAt(leaveAt)) } && nodes.any { it.says(containing(line)) } &&
                    nodes.none { it.says(Pattern.compile("$GET_TO|$TELL_ME")) }
            }
        }
    }

    private companion object {
        /** The title of the screen that opens the app. */
        const val GET_TO = "Get to"
        const val TELL_ME = "Tell me when to leave"
    }
}
