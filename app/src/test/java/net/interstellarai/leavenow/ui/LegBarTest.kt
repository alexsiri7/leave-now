package net.interstellarai.leavenow.ui

import android.app.Application
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import net.interstellarai.leavenow.tfl.JourneyLeg
import net.interstellarai.leavenow.tfl.Line
import net.interstellarai.leavenow.tfl.Stop
import net.interstellarai.leavenow.tfl.TransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w320dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LegBarTest {
    @get:Rule
    val shown = ShownTexts()

    private val at = Instant.parse("2026-12-26T13:00:00Z")

    private fun ride(mode: TransportMode, line: String, minutes: Int) = JourneyLeg.Ride(
        "$line to somewhere", at, null, at + minutes.minutes, Stop(emptyList(), "A"), Stop(emptyList(), "B"),
        Line(mode, line, line), service = null,
    )

    /** In one row of 100. */
    private fun widths(weights: List<Long>, smallest: List<Int>) =
        sharedWidths(listOf(weights.indices.toList()), 100, gap = 0, weights, smallest)

    @Test
    fun `widths follow the durations where there is room`() {
        assertEquals(listOf(25, 75), widths(listOf(10, 30), listOf(20, 20)))
    }

    @Test
    fun `a short leg keeps room for its name, and the others share what is left`() {
        assertEquals(listOf(40, 20, 40), widths(listOf(1, 10, 20), listOf(40, 10, 10)))
        // Sharing the rest again leaves another one short.
        assertEquals(listOf(50, 20, 30), widths(listOf(1, 10, 10), listOf(50, 10, 30)))
        assertEquals(listOf(60, 40), widths(listOf(0, 0), listOf(60, 40)))
    }

    @Test
    fun `a short leg alone in the last row stays narrower than a longer one in the row before`() {
        val rows = listOf(listOf(0, 1), listOf(2))

        assertEquals(
            listOf(30, 60, 20),
            sharedWidths(rows, 100, gap = 10, weights = listOf(10, 20, 2), smallest = listOf(20, 20, 20)),
        )
    }

    @Test
    fun `each part of the bar is as wide as its leg is long`() {
        val walk = JourneyLeg.Walk("Walk", 700.0, 10.minutes)
        val nodes = shown.nodes { LegBar(firstWalk = 10.minutes, listOf(ride(TransportMode.DLR, "DLR", 20), walk)) }
        assertEquals(2, nodes.count { it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf("Walk 10 min") })
        // What a part says is in its middle.
        val middles = nodes.filter {
            SemanticsProperties.ContentDescription in it.config || it.text == "DLR"
        }.map { it.boundsInRoot.center.x }.sorted()
        assertEquals(3, middles.size)

        // 640 pixels, less two gaps of 8, in the proportion 1 : 2 : 1.
        val first = middles[0] * 2
        val second = (middles[1] - first - 8) * 2
        val third = (middles[2] - first - second - 16) * 2
        assertEquals(156f, first, 2f)
        assertEquals(312f, second, 4f)
        assertEquals(156f, third, 6f)
    }

    @Test
    fun `no line's name breaks inside a word, however many legs there are`() {
        val walk = JourneyLeg.Walk("Walk", 100.0, 5.minutes)
        val rides = listOf(
            ride(TransportMode.TUBE, "Hammersmith & City", 1),
            ride(TransportMode.OVERGROUND, "Suffragette", 2),
            ride(TransportMode.ELIZABETH_LINE, "Elizabeth line", 40),
            ride(TransportMode.TUBE, "Metropolitan", 3),
        )
        val legs = rides.flatMap { listOf(it, walk) }.dropLast(1)
        assertEquals(7, legs.size)
        for (fontScale in listOf(1f, 2f)) {
            val texts = shown(fontScale) { LegBar(firstWalk = null, legs) }
            for (line in rides.map { it.line!!.name }) {
                val name = texts.getValue(line)
                assertEquals("at $fontScale", line, name.linesOfText().joinToString(" "))
                assertTrue("$line at $fontScale", name.boundsInRoot.right <= 640)
            }
        }
    }
}
