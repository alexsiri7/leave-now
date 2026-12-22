package net.interstellarai.leavenow.location

import org.junit.Assert.assertEquals
import org.junit.Test

class CoordinatesTest {
    private val london = Coordinates(51.5, -0.1)

    @Test
    fun `a hundredth of a degree is longer going north than going east`() {
        assertEquals(1_112.0, london.straightLineMetresTo(Coordinates(51.51, -0.1)), 1.0)
        assertEquals(692.0, london.straightLineMetresTo(Coordinates(51.5, -0.09)), 1.0)
    }
}
