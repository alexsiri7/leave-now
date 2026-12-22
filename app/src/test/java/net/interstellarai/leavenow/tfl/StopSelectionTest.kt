package net.interstellarai.leavenow.tfl

import kotlinx.serialization.json.Json
import net.interstellarai.leavenow.tfl.TransportMode.BUS
import net.interstellarai.leavenow.tfl.TransportMode.DLR
import net.interstellarai.leavenow.tfl.TransportMode.ELIZABETH_LINE
import net.interstellarai.leavenow.tfl.TransportMode.OVERGROUND
import net.interstellarai.leavenow.tfl.TransportMode.TUBE
import org.junit.Assert.assertEquals
import org.junit.Test

class StopSelectionTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun options(fixture: String, id: String) =
        json.decodeFromString<StopPoint>(fixture(fixture)).optionsFor(id)

    private fun summary(fixture: String, id: String) =
        options(fixture, id).map { Triple(it.naptanId, it.mode, it.direction) }

    @Test
    fun `a bus group inside a hub gives only its own stops, with their directions`() {
        assertEquals(
            listOf(
                StopOption(
                    "490013766G", "Trafalgar Square / Charing Cross Stn", 51.50864, -0.12623, BUS,
                    "Stop G, towards Aldwych",
                ),
                StopOption(
                    "490013766K", "Trafalgar Square / Charing Cross Stn", 51.50801, -0.12634, BUS,
                    "Stop K, towards Westminster",
                ),
            ),
            options("stop-point-trafalgar-square-hub", "490G000803"),
        )
    }

    @Test
    fun `a hub gives all its stations and bus stops`() {
        assertEquals(
            listOf(
                Triple("490016668K", BUS, "Stop K, towards Limehouse"),
                Triple("490016668L", BUS, "Stop L, towards Island Gardens"),
                Triple("910GCANWHRF", ELIZABETH_LINE, null),
                Triple("940GZZDLCAN", DLR, null),
                Triple("940GZZLUCYF", TUBE, null),
            ),
            summary("stop-point-canary-wharf-hub", "HUBCAW"),
        )
    }

    @Test
    fun `a station serving two covered modes is offered once for each`() {
        assertEquals(
            listOf(
                Triple("910GLIVST", OVERGROUND, null),
                Triple("910GLIVST", ELIZABETH_LINE, null),
            ),
            summary("stop-point-liverpool-street-hub", "910GLIVST"),
        )
    }

    @Test
    fun `platforms and entrances are left out, and the compass point stands in for a missing Towards`() {
        assertEquals(
            listOf(
                Triple("940GZZLULVT", TUBE, null),
                Triple("490000138N1", BUS, "Stop G, northbound"),
            ),
            summary("stop-point-liverpool-street-hub", "940GZZLULVT"),
        )
    }

    @Test
    fun `a bus stop that TfL labels a rail access area is still a bus stop, told apart by ID without a direction`() {
        assertEquals(
            listOf(Triple("490000333Z", BUS, "ID 490000333Z")),
            summary("stop-point-bus-stop-access-area", "490000333Z"),
        )
    }

    @Test
    fun `stops without a letter show no made-up one, and are told apart when they face the same way`() {
        assertEquals(
            listOf(
                Triple("490019793S", BUS, "Stop S, towards Stratford International"),
                Triple("490019793U", BUS, "Stop U, northbound"),
                Triple("490019793V", BUS, "northbound, ID 490019793V"),
                Triple("490019793Z", BUS, "northbound, ID 490019793Z"),
            ),
            summary("stop-point-stratford-city-bus-station", "490G00019793"),
        )
    }

    @Test
    fun `bus stops outside the 490 area are offered, but not their group, platforms or entrance`() {
        assertEquals(
            listOf(
                Triple("940GZZLULGN", TUBE, null),
                Triple("150042015006", BUS, "Stop C, towards Buckhurst Hill"),
                Triple("150042015007", BUS, "Stop A, towards Debden"),
                Triple("1500IM358", BUS, "Stop B, south-eastbound"),
            ),
            summary("stop-point-loughton-station", "940GZZLULGN"),
        )
    }
}
