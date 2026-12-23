package net.interstellarai.leavenow.walk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class WalkTimeTest {
    private val normal = Pace(1.45)
    private val brisk = Pace(1.75)
    private val leisurely = Pace(1.15)

    @Test
    fun `bus stop is distance divided by pace`() {
        assertEquals(200, walkSeconds(WalkDistance.Street(290.0), normal, entryOverheadSeconds = 0))
    }

    @Test
    fun `tube station adds its entry overhead`() {
        assertEquals(290, walkSeconds(WalkDistance.Street(290.0), normal, entryOverheadSeconds = 90))
    }

    @Test
    fun `exact walk time ignores pace, distance and overhead`() {
        for (pace in listOf(normal, brisk)) {
            assertEquals(240, savedStopWalkSeconds(240, WalkDistance.Street(290.0), pace, entryOverheadSeconds = 90))
        }
    }

    @Test
    fun `saved stop without an exact walk time is calculated`() {
        assertEquals(290, savedStopWalkSeconds(null, WalkDistance.Street(290.0), normal, entryOverheadSeconds = 90))
    }

    @Test
    fun `without a distance only an exact walk time is known`() {
        assertEquals(240, savedStopWalkSeconds(240, null, normal, entryOverheadSeconds = 0))
        assertNull(savedStopWalkSeconds(null, null, normal, entryOverheadSeconds = 0))
    }

    @Test
    fun `straight line of 400 metres is walked as 500 metres`() {
        assertEquals(500, walkSeconds(WalkDistance.StraightLine(400.0), Pace(1.0), entryOverheadSeconds = 0))
    }

    @Test
    fun `part of a second rounds up`() {
        assertEquals(201, walkSeconds(WalkDistance.Street(290.1), normal, entryOverheadSeconds = 0))
    }

    @Test
    fun `whole seconds are not rounded up by floating point error`() {
        assertEquals(60, walkSeconds(WalkDistance.Street(69.0), leisurely, entryOverheadSeconds = 0))
    }

    @Test
    fun `walk time too long for an Int is refused, not wrapped into a shorter one`() {
        assertThrows(ArithmeticException::class.java) {
            walkSeconds(WalkDistance.Street(1e12), normal, entryOverheadSeconds = 0)
        }
        assertThrows(ArithmeticException::class.java) {
            walkSeconds(WalkDistance.Street(290.0), normal, entryOverheadSeconds = Int.MAX_VALUE)
        }
    }

    @Test
    fun `negative entry overhead is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            walkSeconds(WalkDistance.Street(290.0), normal, entryOverheadSeconds = -1)
        }
    }

    @Test
    fun `pace of zero or less is rejected`() {
        assertThrows(IllegalArgumentException::class.java) { Pace(0.0) }
        assertThrows(IllegalArgumentException::class.java) { Pace(-1.45) }
    }
}
