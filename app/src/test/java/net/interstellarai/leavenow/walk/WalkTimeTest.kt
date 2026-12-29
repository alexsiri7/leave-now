package net.interstellarai.leavenow.walk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

class WalkTimeTest {
    private val normal = Pace(1.45)
    private val leisurely = Pace(1.15)

    @Test
    fun `bus stop is distance divided by pace`() {
        assertEquals(200, walkSeconds(290.0, normal, entryOverheadSeconds = 0))
    }

    @Test
    fun `tube station adds its entry overhead`() {
        assertEquals(290, walkSeconds(290.0, normal, entryOverheadSeconds = 90))
    }

    @Test
    fun `part of a second rounds up`() {
        assertEquals(201, walkSeconds(290.1, normal, entryOverheadSeconds = 0))
    }

    @Test
    fun `whole seconds are not rounded up by floating point error`() {
        assertEquals(60, walkSeconds(69.0, leisurely, entryOverheadSeconds = 0))
    }

    @Test
    fun `walk time too long for an Int is refused, not wrapped into a shorter one`() {
        assertThrows(ArithmeticException::class.java) {
            walkSeconds(1e12, normal, entryOverheadSeconds = 0)
        }
        assertThrows(ArithmeticException::class.java) {
            walkSeconds(290.0, normal, entryOverheadSeconds = Int.MAX_VALUE)
        }
    }

    @Test
    fun `negative entry overhead is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            walkSeconds(290.0, normal, entryOverheadSeconds = -1)
        }
    }

    @Test
    fun `pace of zero or less is rejected`() {
        assertThrows(IllegalArgumentException::class.java) { Pace(0.0) }
        assertThrows(IllegalArgumentException::class.java) { Pace(-1.45) }
    }

    @Test
    fun `a departure is catchable only with at least the walk time and the buffer left`() {
        assertTrue(isCatchable(260.seconds, walkSeconds = 200, bufferSeconds = 60))
        assertFalse(isCatchable(259.seconds, walkSeconds = 200, bufferSeconds = 60))
    }
}
