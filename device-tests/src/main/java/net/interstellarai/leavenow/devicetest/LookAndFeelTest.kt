package net.interstellarai.leavenow.devicetest

import android.graphics.Rect
import androidx.test.uiautomator.By
import net.interstellarai.leavenow.devicetest.Phone.Companion.waitFor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import java.util.regex.Pattern
import kotlin.math.abs
import kotlin.math.min

/**
 * One test for each scenario of `openspec/specs/look-and-feel/spec.md`, by its name, but for those about a followed
 * journey, which are in [JourneyFollowingTest]. Buses come 50 seconds after the
 * minute that a test names, so that the app, which rounds down, shows that minute for long enough.
 */
class LookAndFeelTest {
    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(ExpectedToFailRule()).around(Phone.timeLimit())

    private val phone = Phone()
    private val trip = Trip(phone)
    private val leaveInTwoMinutes = Pattern.compile("(?s)(Leave in )?2( min.*)?")

    @Before
    fun startAfresh() = phone.startAfresh()

    @After
    fun stop() = phone.startAfresh()

    /** Five minutes with the buffer of 60 seconds. */
    private fun saveStop(name: String) = phone.saveStop(name, walkSeconds = 240)

    @Test
    @ExpectedToFail("#113")
    fun savedStops() {
        trip.openSavedStops()
        saveStop("Test Stop")
        phone.letBusesArrive("73" to 7 * 60 + 50)
        trip.reopenSavedStops()

        phone.expectWords(leaveInTwoMinutes)
    }

    @Test
    @ExpectedToFail("#113")
    fun departuresCannotBeRead() {
        trip.openSavedStops()
        saveStop("Test Stop")
        saveStop("Other Stop")
        phone.letOtherStopAnswer("error")
        phone.letBusesArrive("73" to 7 * 60 + 50)
        trip.reopenSavedStops()
        phone.expect("minutes to leave for Test Stop") {
            rowOf("Test Stop").find { leaveInTwoMinutes.matcher(it).matches() }
        }
        val couldNotRead = Pattern.compile("(?i).*(TfL|\\bread\\b|reach|could ?n.t|could not|cannot).*")
        val unread = phone.expect("why Other Stop has no minutes") {
            rowOf("Other Stop").takeIf { row -> row.any { couldNotRead.matcher(it).matches() } }
        }

        phone.letOtherStopAnswer("none")
        trip.reopenSavedStops()
        phone.expect("other words for Other Stop than $unread") {
            rowOf("Other Stop").takeIf { it.size > 1 && it != unread }
        }
    }

    /** The words from the name of a saved stop down to the next one's. Empty when it is not on the screen. */
    private fun rowOf(name: String): List<String> {
        val nodes = phone.nodes()
        val tops = listOf("Test Stop", "Other Stop").associateWith { stop ->
            // The map may name it too, above the list.
            nodes.filter { stop in it.words }.maxOfOrNull { it.bounds.top }
        }
        val top = tops[name] ?: return emptyList()
        val end = tops.values.filterNotNull().filter { it > top }.minOrNull() ?: Int.MAX_VALUE
        return nodes.filter { it.bounds.centerY() in top until end }.flatMap { it.words }
    }

    @Test
    fun oneTooSoon() {
        phone.openApp()
        saveStop("Test Stop")
        phone.letBusesArrive("38" to 3 * 60 + 50, "73" to 7 * 60 + 50)
        phone.openStop("Test Stop")

        val line = phone.expect("a line of time") { phone.nodes().find { it.says(Redesign.lineOfTime) }?.bounds }
        val walkEnd = phone.expect("a walk marked on it") { phone.screenshot().within(line).markedWalkEnd() }
        fun middleOf(bus: String) = phone.expect("the $bus on the line of time") {
            phone.nodes().find { bus in it.words && line.contains(it.bounds) }?.bounds?.centerX()
        }
        val tooSoon = middleOf("38")
        val catchable = middleOf("73")
        assertTrue("The 38 at $tooSoon is beyond the walk, which ends at $walkEnd", tooSoon < walkEnd)
        assertTrue("The 73 at $catchable is inside the walk, which ends at $walkEnd", catchable > walkEnd)
    }

    /** Words do without colour, so each departure's own must tell what colour does. */
    @Test
    fun seenWithoutColour() {
        phone.useGreyscale()
        phone.openApp()
        saveStop("Test Stop")
        phone.letBusesArrive("38" to 3 * 60 + 50, "73" to 10 * 60 + 50)
        phone.openStop("Test Stop")

        val (tooSoon, catchable) = phone.expect("a row for the 38 and one for the 73", look = ::departureRows)
        assertNotEquals("Nothing but numbers tells which bus can be caught", tooSoon, catchable)
    }

    /** What the rows of the 38 and the 73 say, without the numbers, which differ anyway. Null unless both are shown. */
    private fun departureRows(): List<List<String>>? {
        val nodes = phone.nodes()
        val tops = listOf("38", "73").map { line ->
            // The line of time above the list may name the bus too.
            val name = nodes.filter { line in it.words }.maxOfOrNull { it.bounds.top } ?: return null
            val destination = nodes.filter { "Victoria" in it.words }.map { it.bounds.top }
                .minByOrNull { abs(it - name) } ?: return null
            min(name, destination)
        }
        val height = tops[1] - tops[0]
        return tops.map { top ->
            nodes.filter { it.bounds.centerY() in top until top + height }
                .flatMap { it.words }.map { it.replace(Regex("\\d+"), "#") }.sorted()
        }
    }

    @Test
    fun timeToLeave() {
        phone.allowNotifications()
        phone.allowExactAlarms()
        phone.openBoard(leaveInSeconds = 120)
        phone.setAlarm()
        phone.find(By.text("Cancel alarm"))
        phone.goHome()
        phone.openApp()
        phone.expectWords(Pattern.compile("(?s)Leave in.*"))
        assertFalse(
            "The alarm leaves room for the stop",
            phone.nodes().any { it.says(Pattern.compile("Edit stop")) },
        )
        val countdown = phone.screenshot()

        phone.expect(By.pkg(APP).text(Pattern.compile("(?i)leave\\s+now")), millis = 180_000)
        phone.expect("a clearly different screen") { phone.screenshot().takeIf { it.changeSince(countdown) >= 0.3 } }
        val endsAlarm = Pattern.compile("(?i)(stop|cancel)( alarm)?")
        assertEquals("Buttons that stop the alarm", 1, phone.nodes().count { it.says(endsAlarm) })
        phone.expect(By.pkg(APP).text(endsAlarm)).click()
        waitFor("the alarm to stop") { !phone.soundsAnAlarm && !phone.alarmServiceRuns }
    }

    @Test
    @ExpectedToFail("#113")
    fun darkTheme() {
        phone.useDarkTheme()
        trip.openSavedStops()
        saveStop("Test Stop")
        phone.letBusesArrive("73" to 7 * 60 + 50)
        trip.reopenSavedStops()

        phone.expectOnMap("dark colours", Pattern.compile("Test Stop")) { map -> map.takeIf { it.isDark() } }
        phone.expect("a dark panel around the stop") { panelAroundStop()?.takeIf { it.isDark() } }
    }

    private fun Picture.isDark() = medianBrightness() < 0.3

    private fun panelAroundStop(): Picture? {
        val name = phone.nodes().filter { "Test Stop" in it.words }.maxByOrNull { it.bounds.top }?.bounds ?: return null
        val screen = phone.screenshot()
        return screen.within(Rect(0, name.top - phone.dp(8), screen.area.right, name.bottom + phone.dp(24)))
    }
}
