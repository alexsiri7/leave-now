package net.interstellarai.leavenow.screens

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import net.interstellarai.leavenow.FakeTflSettings
import net.interstellarai.leavenow.FakeTown
import net.interstellarai.leavenow.map.darkMap
import net.interstellarai.leavenow.map.mapStyle
import net.interstellarai.leavenow.ui.ink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * Scenarios of `openspec/specs/look-and-feel/spec.md`. Buses come 50 seconds after the minute that a test names, so that
 * the app, which rounds down, shows that minute for long enough. A walk takes 5 minutes with the buffer.
 */
class StopsOnScreenTest : OnScreen() {
    /** Those of the row of a saved stop, which is one thing to tap. */
    private fun rowOf(stop: String) = nodes(saying(stop)).single { "Leave in" !in it.words }.words

    @Test
    fun `saved stops, and departures that cannot be read - each stop shows its minutes, or why it has none`() {
        open()
        openSavedStops()
        letBusesArrive("73" to 7 * 60 + 50)
        saveStop("Test Stop")
        tell(FakeTflSettings.answer(FakeTown.otherStop.id), "error")
        saveStop("Other Stop")
        // With nothing loaded before.
        open()
        openSavedStops()

        waitFor("the minutes to leave for Test Stop") { "2 min" in rowOf("Test Stop") }
        waitFor("why Other Stop has no minutes") { "Could not read departures from TfL" in rowOf("Other Stop") }

        tell(FakeTflSettings.answer(FakeTown.otherStop.id), "none")
        open()
        openSavedStops()
        waitFor("other words for Other Stop") { "No live departures." in rowOf("Other Stop") }
        assertFalse("Could not read departures from TfL" in rowOf("Other Stop"))
    }

    private fun openStopWithBuses(vararg buses: Pair<String, Int>) {
        open()
        openSavedStops()
        letBusesArrive(*buses)
        saveStop("Test Stop")
        tap("Test Stop")
    }

    private val lineOfTime = hasContentDescription(
        "Your walk takes 5 min with the buffer. 38 in 3 min, too soon. 73 in 7 min, can be caught.",
    )

    @Test
    fun `one too soon - on the line of time, the first bus is inside the marked walk and the second beyond it`() {
        openStopWithBuses("38" to 3 * 60 + 50, "73" to 7 * 60 + 50)

        val line = find(lineOfTime)
        val left = line.fetchSemanticsNode().boundsInWindow.left
        val walkEnd = left + line.captureToImage().asAndroidBitmap().endOfWalk()
        fun middleOf(bus: String) = badge(bus) { it < listTop() }
        assertTrue("The 38 is beyond the walk, which ends at $walkEnd", middleOf("38").center.x < walkEnd)
        assertTrue("The 73 is inside the walk, which ends at $walkEnd", middleOf("73").center.x > walkEnd)
    }

    /** The list of departures starts under the line of time. */
    private fun listTop() = nodes(lineOfTime).single().boundsInWindow.bottom

    private fun badge(line: String, isThere: (top: Float) -> Boolean) =
        smallNodes().single { it.words == listOf(line) && isThere(it.boundsInWindow.top) }.boundsInWindow

    /** Also those that a screen reader reads out as part of another. */
    private fun smallNodes(): List<SemanticsNode> =
        ui.onAllNodes(hasAnyWords, useUnmergedTree = true).fetchSemanticsNodes()

    /** The last pixel of the bar in the colour of the text, which starts where the line does. */
    private fun Bitmap.endOfWalk(): Int {
        val edge = 8
        val y = (0 until height).first { y -> (edge..edge * 4).all { x -> getPixel(x, y) == ink.toArgb() } }
        return (edge until width).takeWhile { getPixel(it, y) == ink.toArgb() }.last()
    }

    @Test
    fun `seen without colour - each line, and whether it can be caught, is told by words`() {
        openStopWithBuses("38" to 3 * 60 + 50, "73" to 10 * 60 + 50)
        find("Too soon")

        val lines = listOf("38", "73")
        fun top() = nodes(hasContentDescription("Your walk takes", substring = true)).single().boundsInWindow.bottom
        // The line of time has them too, and moves down while the page loads.
        waitFor("one badge for each line below the line of time") {
            lines.all { line -> smallNodes().count { it.words == listOf(line) && it.boundsInWindow.top >= top() } == 1 }
        }
        val top = top()
        val middles = lines.map { line -> badge(line) { it >= top }.center.y }
        val reach = (middles[1] - middles[0]) / 2
        val (tooSoon, catchable) = middles.map { middle ->
            nodes(hasAnyWords).filter { abs(it.boundsInWindow.center.y - middle) < reach }
                .flatMap { it.words }.map { it.replace(Regex("\\d+"), "#") }.sorted()
        }
        assertTrue("$tooSoon", "Too soon" in tooSoon)
        assertNotEquals(tooSoon, catchable)
    }

    @Test
    @Config(qualifiers = "w360dp-h1600dp-night-xhdpi")
    fun `dark theme - the map and the panel over it are dark`() {
        openStopWithBuses("73" to 7 * 60 + 50)
        goBack()

        assertEquals(mapStyle(darkMap), map("Map of your saved stops").styleJson)
        val row = find("Test Stop").captureToImage().asAndroidBitmap()
        val brightness = IntArray(row.width * row.height)
            .also { row.getPixels(it, 0, row.width, 0, 0, row.width, row.height) }
            .map { Color.luminance(it) }.sorted()
        assertTrue("${brightness[brightness.size / 2]}", brightness[brightness.size / 2] < 0.1)
    }
}
