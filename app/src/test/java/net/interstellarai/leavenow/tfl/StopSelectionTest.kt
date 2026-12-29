package net.interstellarai.leavenow.tfl

import net.interstellarai.leavenow.tfl.TransportMode.OVERGROUND
import org.junit.Assert.assertEquals
import org.junit.Test

class StopSelectionTest {
    @Test
    fun `the lines of a station are only its own, for the mode asked`() {
        val hub = tflJson.decodeFromString<StopPoint>(fixture("stop-point-liverpool-street-hub"))

        assertEquals(mapOf("weaver" to "Weaver"), hub.lineNamesFor("910GLIVST", OVERGROUND))
        assertEquals(emptyMap<String, String>(), hub.lineNamesFor("910GLIVSTLL", OVERGROUND))
    }
}
