package net.interstellarai.leavenow.tfl

import net.interstellarai.leavenow.tfl.TransportMode.BUS
import net.interstellarai.leavenow.tfl.TransportMode.DLR
import net.interstellarai.leavenow.tfl.TransportMode.ELIZABETH_LINE
import net.interstellarai.leavenow.tfl.TransportMode.OVERGROUND
import net.interstellarai.leavenow.tfl.TransportMode.TUBE
import org.junit.Assert.assertEquals
import org.junit.Test

class StopSelectionTest {
    private fun options(fixture: String, id: String) =
        tflJson.decodeFromString<StopPoint>(fixture(fixture)).optionsFor(id)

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
    fun `the lines of a station are only its own, for the mode asked`() {
        val hub = tflJson.decodeFromString<StopPoint>(fixture("stop-point-liverpool-street-hub"))

        assertEquals(mapOf("weaver" to "Weaver"), hub.lineNamesFor("910GLIVST", OVERGROUND))
        assertEquals(emptyMap<String, String>(), hub.lineNamesFor("910GLIVSTLL", OVERGROUND))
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
    fun `stops going towards the same place are told apart by heading`() {
        assertEquals(
            listOf(
                Triple("490008169N", BUS, "northbound, towards Enfield Town Or Southgate"),
                Triple("490008169S", BUS, "southbound, towards Enfield Town Or Southgate"),
            ),
            summary("stop-point-highlands-avenue", "490G00008169"),
        )
    }

    @Test
    fun `two directions that TfL returns separately, without a letter, are told apart by heading`() {
        assertEquals(
            listOf(Triple("2400A035790A", BUS, "south-westbound, towards Bexley Village")),
            summary("stop-point-leyton-cross-south-west", "2400A035790A"),
        )
        assertEquals(
            listOf(Triple("2400A035800A", BUS, "north-eastbound, towards Bexley Village")),
            summary("stop-point-leyton-cross-north-east", "2400A035800A"),
        )
    }

    @Test
    fun `stops with the same heading and Towards are told apart by ID, also when opened on their own`() {
        assertEquals(
            listOf(
                Triple("490012953E", BUS, "eastbound, towards Hatch End"),
                Triple("490012953W", BUS, "westbound, towards Pinner, ID 490012953W"),
                Triple("490012953W1", BUS, "westbound, towards Pinner, ID 490012953W1"),
            ),
            summary("stop-point-st-thomas-drive", "490G00012953"),
        )
        assertEquals(
            listOf(Triple("490012953W", BUS, "westbound, towards Pinner, ID 490012953W")),
            summary("stop-point-st-thomas-drive", "490012953W"),
        )
    }

    @Test
    fun `only a letter on the street is shown as one`() {
        fun direction(stopLetter: String, indicator: String) =
            StopPoint("490000000A", "A", 51.5, -0.1, listOf("bus"), stopLetter, indicator)
                .optionsFor("490000000A").single().direction

        listOf("K" to "Stop K", "K" to "stop K", "D1" to "D1", "11-12" to "Stops 11-12", "Yard" to "The Yard")
            .forEach { (letter, indicator) -> assertEquals("Stop $letter", direction(letter, indicator)) }
        listOf(
            "->N" to "Stop ->N", ">SE" to ">SE", "before" to "just before", "after" to "just after",
            "155" to "opp 155", "72" to "o/s 72",
        ).forEach { (letter, indicator) -> assertEquals("ID 490000000A", direction(letter, indicator)) }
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
