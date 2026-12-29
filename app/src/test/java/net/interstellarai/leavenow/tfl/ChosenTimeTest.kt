package net.interstellarai.leavenow.tfl

import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class ChosenTimeTest {
    @Test
    fun `a journey followed before an update keeps its chosen time, so what is stored must not change`() {
        val stored = """{"kind":"ArriveBy","at":"2027-01-04T08:30"}"""
        val time = ChosenTime(ChosenTime.Kind.ArriveBy, LocalDateTime(2027, 1, 4, 8, 30))

        assertEquals(time, Json.decodeFromString<ChosenTime>(stored))
        assertEquals(stored, Json.encodeToString(time))
    }
}
