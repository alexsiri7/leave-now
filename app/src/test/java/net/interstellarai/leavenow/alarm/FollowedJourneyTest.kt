package net.interstellarai.leavenow.alarm

import net.interstellarai.leavenow.alarm.FollowedJourney.Sound
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class FollowedJourneyTest {
    private fun started(leaveIn: Duration) = journeyLeavingIn(leaveIn).start(alarmStart)!!

    @Test
    fun `the alarm is the time to get out before the time to leave, or at it with less than that left`() {
        assertEquals(alarmStart + 4.minutes, started(7.minutes).soundsAt)
        assertEquals(alarmStart + 2.minutes, started(2.minutes).soundsAt)
    }

    @Test
    fun `with exactly the time to get out left it sounds at once`() {
        assertTrue(started(3.minutes).isSounding)
    }

    @Test
    fun `it sounds once, 3 minutes before, and says so`() {
        val journey = started(7.minutes)
        assertFalse(journey.tick(alarmStart + 4.minutes - 1.seconds).isSounding)

        val due = alarmStart + 4.minutes
        val sounding = journey.tick(due)
        assertTrue(sounding.isSounding)
        assertNull(sounding.soundsAt)
        assertEquals(3, sounding.minutesToLeave(due))
        assertEquals(3, sounding.minutesToLeave(due + 1.seconds))

        val stopped = sounding.silenced(due)!!
        assertEquals(stopped, stopped.tick(stopped.leaveAt))
        assertEquals(Sound.Unanswered, sounding.unanswered().tick(sounding.leaveAt).sound)
    }

    @Test
    fun `the last minute counts as less than one`() {
        val journey = started(7.minutes)
        assertEquals(1, journey.minutesToLeave(journey.leaveAt - 60.seconds))
        assertEquals(0, journey.minutesToLeave(journey.leaveAt - 59.seconds))
    }

    @Test
    fun `the time to get out counts from when it starts, which can be long after the tap`() {
        val journey = journeyLeavingIn(7.minutes)
        val late = journey.start(alarmStart + 5.minutes)!!
        assertEquals(journey.leaveAt, late.soundsAt)
        assertEquals(alarmStart + 5.minutes, late.startedAt)
        assertNull(journey.start(alarmStart + 8.minutes + 1.seconds))
    }
}
