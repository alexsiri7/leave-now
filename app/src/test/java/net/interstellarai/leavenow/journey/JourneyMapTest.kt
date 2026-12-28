package net.interstellarai.leavenow.journey

import androidx.compose.ui.graphics.Color
import net.interstellarai.leavenow.alarm.FollowedJourney
import net.interstellarai.leavenow.alarm.alarmDueIn
import net.interstellarai.leavenow.alarm.alarmStart
import net.interstellarai.leavenow.alarm.journeyLeavingIn
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.map.MapLine
import net.interstellarai.leavenow.tfl.Journey
import net.interstellarai.leavenow.tfl.JourneyLeg.Ride
import net.interstellarai.leavenow.tfl.JourneyLeg.Walk
import net.interstellarai.leavenow.tfl.LegPath
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.ui.lineColours
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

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
    fun `every walk before the first ride is drawn`() {
        val second = LegPath(listOf(Coordinates(51.53, -0.107), Coordinates(51.531, -0.106)), isTfls = true)
        val walk = (journey.legs.first() as Walk).copy(path = second)
        val legs = listOf(journey.legs.first(), walk) + journey.legs.drop(1)

        val drawn = journey.copy(legs = legs).option().mapLines(walkColour).map { it.path }
        assertEquals(legs.map { it.path?.points }, drawn)
    }

    @Test
    fun `a followed journey is drawn in the colour of the line that the live departure is of`() {
        fun colourOf(vararg liveLines: String): Color {
            val ride = FollowedJourney.Ride("Circle", TransportMode.TUBE, "circle")
            val session = alarmDueIn(6.minutes)
            val departure = session.followed.departure.copy(lines = liveLines.toList(), lineIds = liveLines.map { it.lowercase() })
            val path = LegPath(listOf(place.coordinates, Coordinates(51.6, -0.1)), isTfls = true)
            return journeyLeavingIn(6.minutes).copy(
                rides = listOf(ride),
                tracked = session.copy(mode = TransportMode.TUBE, followed = session.followed.copy(departure = departure)),
                steps = listOf(FollowedJourney.Step(ride, alarmStart, alarmStart + 20.minutes, "A", "B", listOf(path))),
            ).mapLines(walkColour).single().colour
        }

        assertEquals(lineColours(TransportMode.TUBE, "Circle").background, colourOf("Circle"))
        val district = lineColours(TransportMode.TUBE, "District").background
        assertEquals(district, colourOf("District"))
        assertEquals(district, colourOf("District", "Hammersmith & City"))
    }

    @Test
    fun `only a ride in its line's colour has an edge`() {
        fun edges(journey: Journey) = journey.option().mapLines(walkColour).map { it.edge }
        val withoutLines = journey.copy(legs = journey.legs.map { if (it is Ride) it.copy(line = null) else it })

        assertEquals(listOf(null, Color.White, Color.White, null), edges(journey))
        assertEquals(listOf(null, null, null, null), edges(withoutLines))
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

    private val place = Place.Named("Somewhere", Coordinates(51.5, -0.1))

    private fun markers(from: Place, to: Place) =
        Screen.Results(Trip(from, to), listOf(journey), plannedAt = Instant.DISTANT_PAST).marks(journey.option(), walkColour)

    @Test
    fun `each station is named once, and an address is not`() {
        val markers = markers(place, place)

        // Bank's two are the platforms of the Northern line and the DLR.
        assertEquals(6, markers.size)
        assertEquals(listOf(null, "Angel", "Bank", null, "Canary Wharf", null), markers.map { it.name })
    }

    @Test
    fun `an end is marked unless it is where the user is`() {
        fun marks(from: Place, to: Place) = markers(from, to).map { it.at }
        val start = journey.legs.first().path!!.points.first()
        val end = journey.legs.last().path!!.points.last()

        val all = marks(place, place)
        assertEquals(listOf(start, end), listOf(all.first(), all.last()))
        assertEquals(all - start, marks(Place.CurrentLocation, place))
        assertEquals(all - end, marks(place, Place.CurrentLocation))
    }
}
