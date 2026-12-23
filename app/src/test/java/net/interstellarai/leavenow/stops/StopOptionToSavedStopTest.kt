package net.interstellarai.leavenow.stops

import net.interstellarai.leavenow.tfl.StopOption
import net.interstellarai.leavenow.tfl.TransportMode
import org.junit.Assert.assertEquals
import org.junit.Test

class StopOptionToSavedStopTest {
    private val station =
        StopOption("940GZZLUCYF", "Canary Wharf", 51.5035, -0.0187, TransportMode.TUBE, direction = null)
    private val busStop =
        StopOption("490000038F", "Canary Wharf", 51.5047, -0.0155, TransportMode.BUS, direction = "Stop F, westbound")

    @Test
    fun `a new station takes its own name and its mode's default overhead`() {
        assertEquals(
            SavedStop(
                naptanId = "940GZZLUCYF",
                name = "Canary Wharf",
                latitude = 51.5035,
                longitude = -0.0187,
                mode = TransportMode.TUBE,
                exactWalkSeconds = null,
                entryOverheadSeconds = 90,
            ),
            station.toSavedStop(existing = null),
        )
    }

    @Test
    fun `a new bus stop is named with its direction`() {
        assertEquals("Canary Wharf, Stop F, westbound", busStop.toSavedStop(existing = null).name)
    }

    @Test
    fun `a stop that is already saved keeps its name and times, and takes the chosen mode and coordinates`() {
        val existing = SavedStop(
            naptanId = "940GZZLUCYF",
            name = "Work",
            latitude = 51.0,
            longitude = -1.0,
            mode = TransportMode.DLR,
            exactWalkSeconds = 240,
            entryOverheadSeconds = 0,
        )

        assertEquals(
            existing.copy(latitude = 51.5035, longitude = -0.0187, mode = TransportMode.TUBE),
            station.toSavedStop(existing),
        )
    }
}
