package net.interstellarai.leavenow.stops

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class WalkRecordingTest {
    private val start = BootClockTime(bootCount = 7, sinceBoot = 2.hours)
    private val recording = WalkRecording("490000129D", start, walkSecondsAtStart = 200)

    private fun stoppedAfter(walked: Duration) =
        recording.stopped(start.copy(sinceBoot = start.sinceBoot + walked))!!

    @Test
    fun `the recorded time is rounded up to whole seconds`() {
        assertEquals(240, stoppedAfter(4.minutes).recordedSeconds)
        assertEquals(241, stoppedAfter(4.minutes + 1.milliseconds).recordedSeconds)
    }

    @Test
    fun `after a restart there is no time, even once the phone has been on for longer than before it`() {
        val afterRestart = BootClockTime(bootCount = 8, sinceBoot = 3.hours)

        assertNull(recording.elapsed(afterRestart))
        assertNull(recording.stopped(afterRestart))
    }

    @Test
    fun `only a time that can be typed as an exact walk time can be accepted`() {
        assertFalse(recording.canBeAccepted)
        assertTrue(stoppedAfter(3600.seconds).canBeAccepted)
        assertFalse(stoppedAfter(3601.seconds).canBeAccepted)
    }
}
