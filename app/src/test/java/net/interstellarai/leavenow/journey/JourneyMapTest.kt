package net.interstellarai.leavenow.journey

import androidx.compose.ui.graphics.Color
import net.interstellarai.leavenow.map.MapLine
import net.interstellarai.leavenow.tfl.Journey
import net.interstellarai.leavenow.tfl.JourneyLeg.Ride
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.ui.lineColours
import org.junit.Assert.assertEquals
import org.junit.Test

class JourneyMapTest {
    /** A walk to Angel, the Northern line to Bank, the DLR to Canary Wharf and a walk. */
    private val journey = recordedJourneys("journey-paths").single()
    private val walkColour = Color.White

    private fun Journey.option() = judgedWith(briskSettings, emptyList(), live = null)

    private fun looks(journey: Journey) = journey.option().mapLines(walkColour).map { it.look }

    @Test
    fun `each leg is drawn in its line's colour, with walks looking different from rides`() {
        val lines = journey.option().mapLines(walkColour)

        assertEquals(
            listOf(MapLine.Look.Dots, MapLine.Look.Solid, MapLine.Look.Solid, MapLine.Look.Dots),
            lines.map { it.look },
        )
        val northern = lineColours(TransportMode.TUBE, "Northern").background
        val dlr = lineColours(TransportMode.DLR, "DLR").background
        assertEquals(listOf(walkColour, northern, dlr, walkColour), lines.map { it.colour })
        assertEquals(journey.legs.map { it.path?.points }, lines.map { it.path })
    }

    @Test
    fun `a leg without TfL's path is dashed, and one whose place is unknown is left out`() {
        fun withNorthern(change: Ride.() -> Ride) = journey.copy(
            legs = journey.legs.map { if (it is Ride && it.line?.name == "Northern") it.change() else it },
        )

        val dashed = withNorthern { copy(path = path!!.copy(isTfls = false)) }
        assertEquals(
            listOf(MapLine.Look.Dots, MapLine.Look.Dashes, MapLine.Look.Solid, MapLine.Look.Dots),
            looks(dashed),
        )
        assertEquals(
            listOf(MapLine.Look.Dots, MapLine.Look.Solid, MapLine.Look.Dots),
            looks(withNorthern { copy(path = null) }),
        )
    }

    @Test
    fun `an end is marked unless it is where the user is`() {
        val place = Place.Named("Somewhere", "Somewhere")
        fun marks(from: Place, to: Place) =
            Screen.Results(Screen.Endpoints(from, to), listOf(journey)).marks(journey.option())
        val start = journey.legs.first().path!!.points.first()
        val end = journey.legs.last().path!!.points.last()

        val all = marks(place, place)
        assertEquals(listOf(start, end), listOf(all.first(), all.last()))
        assertEquals(all - start, marks(Place.CurrentLocation, place))
        assertEquals(all - end, marks(place, Place.CurrentLocation))
    }
}
