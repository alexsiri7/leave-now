package net.interstellarai.leavenow.map

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapEdgesTest {
    private val named = ShownWithMarkers(hasLabels = false, hasNames = true)

    /** The map of the ways on an iPhone 17, whose status bar is higher than that of most Android phones. */
    @Test
    fun `the ends of a journey stay clear of what lies over the map, on a phone with a high status bar`() {
        val edges = Density(1f).mapEdges(named, coveredAbove = 146.dp, coveredBelow = 28.dp, width = 402, height = 325)

        assertTrue("${edges.top}", edges.top >= 146)
        assertTrue("${edges.bottom}", edges.bottom >= 28)
    }

    @Test
    fun `a low map keeps a third of its height for the journey`() {
        val edges = Density(1f).mapEdges(named, coveredAbove = 146.dp, coveredBelow = 28.dp, width = 800, height = 150)

        assertEquals(50f, 150f - edges.top - edges.bottom, 2f)
    }
}
