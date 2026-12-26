package net.interstellarai.leavenow.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import net.interstellarai.leavenow.tfl.TransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The names on badges, by mode. "Unknown" stands for one that TfL adds later. */
internal val lines = mapOf(
    TransportMode.BUS to listOf("73"),
    TransportMode.TUBE to listOf(
        "Bakerloo", "Central", "Circle", "District", "Hammersmith & City", "Jubilee", "Metropolitan", "Northern",
        "Piccadilly", "Victoria", "Waterloo & City", "Unknown",
    ),
    TransportMode.OVERGROUND to
        listOf("Liberty", "Lioness", "Mildmay", "Suffragette", "Weaver", "Windrush", "Unknown"),
    TransportMode.ELIZABETH_LINE to listOf("Elizabeth line"),
    TransportMode.DLR to listOf("DLR"),
)

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class LineColoursTest {
    @Test
    fun `the name of every line is readable on its colour`() {
        for (mode in TransportMode.entries) {
            for (line in lines.getValue(mode)) {
                val (background, text) = lineColours(mode, line)
                val contrast = ColorUtils.calculateContrast(text.toArgb(), background.toArgb())
                assertTrue("$mode $line has a contrast of $contrast", contrast >= 4.5)
            }
        }
    }

    @Test
    fun `TfL's colour is kept where text on it is readable, and darkened no further than that elsewhere`() {
        assertEquals(LineColours(Color(0xFFDC241F), Color.White), lineColours(TransportMode.BUS, "73"))
        assertEquals(LineColours(Color(0xFFFFC80A), ink), lineColours(TransportMode.TUBE, "Circle"))

        val (victoria, text) = lineColours(TransportMode.TUBE, "Victoria")
        assertEquals(Color.White, text)
        assertEquals(4.55, ColorUtils.calculateContrast(text.toArgb(), victoria.toArgb()), 0.05)
    }

    @Test
    fun `a line that TfL has renamed gets the colour of its mode`() {
        assertEquals(Color(0xFF0019A8), lineColours(TransportMode.TUBE, "Unknown").background)
        val overground = lineColours(TransportMode.OVERGROUND, "Unknown").background
        assertTrue("$overground is not orange", overground.red > overground.green && overground.green > overground.blue)
    }
}
