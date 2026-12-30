package net.interstellarai.leavenow.tfl

import org.junit.Assert.assertEquals
import org.junit.Test

class StopLetterTest {
    private fun name(letter: String?, mode: TransportMode) =
        PlannedLeg.LegPoint("Clissold Road", individualStopId = "490005108D", stopLetter = letter).toStop(mode).nameWithLetter

    @Test
    fun `a bus stop has the letter on its sign, but not what else TfL puts there`() {
        for (letter in listOf("D", "KA", "E1")) assertEquals("Clissold Road (Stop $letter)", name(letter, TransportMode.BUS))
        for (other in listOf(null, "", "->N", ">N", "before", "155")) assertEquals("Clissold Road", name(other, TransportMode.BUS))
        assertEquals("Clissold Road", name("D", TransportMode.TUBE))
    }
}
