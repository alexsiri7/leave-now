package net.interstellarai.leavenow.alarm

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class CountdownTest {
    private val session = alarmDueIn(6.minutes)

    @Test
    fun `the 73 to Victoria arriving in 11 minutes, with 5 minutes of walk time and buffer, is to leave for in 6`() {
        val expected = Countdown(6, "73", "Victoria", 11, predictionAge = null, mayBeLate = false)

        assertEquals(expected, session.countdown(alarmStart, mayBeLate = false))
        assertEquals(
            expected.copy(minutesToLeave = 5, minutesToArrival = 10),
            session.countdown(alarmStart + 1.seconds, mayBeLate = false),
        )
    }

    @Test
    fun `after a failed refresh the countdown carries on and says how old the data is`() {
        val now = alarmStart + 45.seconds

        assertEquals(
            Countdown(5, "73", "Victoria", 10, 45.seconds, mayBeLate = false),
            session.refreshFailed(now).countdown(now, mayBeLate = false),
        )
    }

    @Test
    fun `once triggered it is time to leave, also if the departure is gone`() {
        val triggered = session.tick(alarmStart + 6.minutes)

        assertEquals(null, triggered.countdown(alarmStart + 6.minutes, mayBeLate = false).minutesToLeave)
        assertEquals(0L, triggered.countdown(alarmStart + 20.minutes, mayBeLate = false).minutesToArrival)
    }
}
