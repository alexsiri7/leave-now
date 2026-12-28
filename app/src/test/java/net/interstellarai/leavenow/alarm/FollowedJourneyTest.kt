package net.interstellarai.leavenow.alarm

import net.interstellarai.leavenow.alarm.FollowedJourney.Sound
import net.interstellarai.leavenow.location.Coordinates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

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

    private fun checkedJourney(leaveIn: Duration, timeToGetOut: Duration = 3.minutes) =
        journeyLeavingIn(leaveIn, timeToGetOut = timeToGetOut).withGoal(timeToGetOut).start(alarmStart)!!

    @Test
    fun `it is checked at once, or from 2 hours before, then every 10 minutes and every 5 in the last hour`() {
        val soon = checkedJourney(90.minutes)
        assertEquals(alarmStart - 30.minutes, soon.nextCheckAt(alarmStart))
        assertEquals(alarmStart + 30.minutes, checkedJourney(150.minutes).nextCheckAt(alarmStart))

        val leaveAt = soon.leaveAt
        fun afterCheck(before: Duration) = soon.checkFailed(began = leaveAt - before).nextCheckAt(leaveAt - before)
        assertEquals(leaveAt - 80.minutes, afterCheck(90.minutes))
        assertEquals("not 10 minutes into the last hour", leaveAt - 57.minutes, afterCheck(62.minutes))
        assertEquals(leaveAt - 45.minutes, afterCheck(50.minutes))
        assertNull(soon.nextCheckAt(leaveAt))
        assertNull("from an earlier version", started(90.minutes).nextCheckAt(alarmStart))
    }

    @Test
    fun `it is as old as the live departure when only that is not refreshed`() {
        val journey = checkedJourney(40.minutes).copy(triedAt = alarmStart, tracked = alarmDueIn(40.minutes))
        assertNull(journey.staleSince(alarmStart + 2.minutes))
        assertEquals("no answer", alarmStart, journey.refreshFailed(alarmStart + 1.minutes).staleSince(alarmStart + 1.minutes))
        assertEquals("a late one", alarmStart, journey.staleSince(alarmStart + 3.minutes))
    }

    @Test
    fun `confirming clears the change that the user saw, also once it is marked told, but not a later one`() {
        val seen = Change(Change.Kind.TakeOther, Cause(Cause.Kind.Stopped, "Victoria", "Suspended"), alarmStart + 60.minutes)
        val journey = started(40.minutes)

        assertEquals(journey, journey.copy(change = seen).confirmed(seen))
        assertEquals(journey, journey.copy(change = seen.copy(isTold = true)).confirmed(seen))
        val later = journey.copy(change = seen.copy(leaveAtBefore = journey.leaveAt))
        assertEquals(later, later.confirmed(seen))
    }

    private fun FollowedJourney.movedTo(leaveIn: Duration, now: Instant = alarmStart): FollowedJourney {
        val planned = FollowedJourney.Planned(alarmStart, alarmStart + leaveIn + 30.minutes, ride = null)
        val way = Found.Way(rides, walkSeconds, alarmStart + leaveIn, planned, tracked = null)
        return checked(Found(way, Cause(Cause.Kind.Moved, "73"), emptyList()), now, now)
    }

    @Test
    fun `the alarm moves with the time to leave, and sounds at once when that comes too close`() {
        val journey = checkedJourney(40.minutes, timeToGetOut = 10.minutes)
        assertEquals(alarmStart + 34.minutes, journey.movedTo(44.minutes).soundsAt)
        assertTrue(journey.movedTo(8.minutes).isSounding)
    }

    @Test
    fun `followed with less than the time to get out left, it still sounds at the time to leave when that moves`() {
        val journey = checkedJourney(8.minutes, timeToGetOut = 10.minutes)
        assertEquals(alarmStart + 7.minutes, journey.movedTo(7.minutes).soundsAt)
        assertEquals("with enough left again", alarmStart + 5.minutes, journey.movedTo(15.minutes).soundsAt)
    }

    @Test
    fun `the alarm can be changed until it sounds, and never sounds because of that`() {
        val journey = checkedJourney(12.minutes)
        assertEquals(alarmStart + 2.minutes, journey.changeTimeToGetOut(7, alarmStart).soundsAt)
        assertTrue(journey.canSoundEarlier(alarmStart))
        assertFalse(journey.canSoundEarlier(alarmStart + 8.minutes))
        assertEquals(journey.leaveAt, journey.changeTimeToGetOut(20, alarmStart).soundsAt)
        assertEquals(journey.leaveAt, journey.changeTimeToGetOut(-9, alarmStart).soundsAt)

        val sounding = journey.tick(alarmStart + 9.minutes)
        assertNull(sounding.minutesToGetOut)
        assertEquals(sounding, sounding.changeTimeToGetOut(-1, alarmStart + 9.minutes))
    }

    @Test
    fun `once it has sounded, a later time to leave does not make it sound again`() {
        val sounding = checkedJourney(40.minutes, timeToGetOut = 10.minutes).movedTo(8.minutes)
        val moved = sounding.silenced(alarmStart)!!.movedTo(30.minutes)
        assertEquals(Sound.Stopped, moved.tick(moved.leaveAt).sound)
    }

    @Test
    fun `the phone may sleep between checks, but not while one is due or a live departure is followed`() {
        val journey = checkedJourney(90.minutes)
        assertTrue(journey.needsAwake(alarmStart))
        val checked = journey.checkFailed(began = alarmStart)
        assertFalse(checked.needsAwake(alarmStart))
        assertEquals(alarmStart + 10.minutes, checked.wakesToCheckAt(alarmStart))
        assertTrue(checked.needsAwake(alarmStart + 10.minutes))
        assertTrue(checked.copy(tracked = alarmDueIn(90.minutes)).needsAwake(alarmStart))
    }

    @Test
    fun `a move is noticed only beyond 200 metres, for the current location, before the alarm sounds`() {
        val journey = checkedJourney(40.minutes)
        val within200m = Coordinates(51.499, -0.104)
        val beyond200m = Coordinates(51.500, -0.104)

        assertFalse(journey.hasMoved(within200m))
        assertTrue(journey.hasMoved(beyond200m))
        assertFalse(journey.copy(goal = journey.goal!!.copy(startName = "Home")).hasMoved(beyond200m))
        assertFalse(journey.tick(journey.alarmAt).hasMoved(beyond200m))
        assertFalse(journey.tick(journey.alarmAt).silenced(journey.alarmAt)!!.hasMoved(beyond200m))
        assertFalse(started(40.minutes).hasMoved(beyond200m))
    }

    @Test
    fun `starting at a new position keeps a dropped departure and lets go of a live one`() {
        val newStart = Coordinates(51.5155, -0.104)
        val live = checkedJourney(40.minutes).copy(tracked = alarmDueIn(40.minutes))
        val movedLive = live.startingAt(newStart)
        assertEquals(newStart, movedLive.goal?.start)
        assertNull(movedLive.tracked)
        assertEquals(live, live.startingAt(live.goal!!.start))

        val dropped = checkedJourney(40.minutes).copy(tracked = droppedAlarmDueIn(40.minutes))
        val movedDropped = dropped.startingAt(newStart)
        assertEquals(newStart, movedDropped.goal?.start)
        assertEquals(dropped.tracked, movedDropped.tracked)
    }

    @Test
    fun `a failed check more than two hours ahead is retried in ten minutes`() {
        val early = checkedJourney(180.minutes)
        assertEquals(alarmStart + 60.minutes, early.nextCheckAt(alarmStart))
        val failedAt = alarmStart + 1.minutes
        assertEquals(failedAt + 10.minutes, early.checkFailed(failedAt).nextCheckAt(failedAt))
    }

    @Test
    fun `a successful check before two hours ahead still checks again at two hours before`() {
        val early = checkedJourney(180.minutes)
        val at = alarmStart + 1.minutes
        val planned = FollowedJourney.Planned(at, early.arrivesAt, ride = null)
        val way = Found.Way(early.rides, early.walkSeconds, early.leaveAt, planned, tracked = null)
        val checked = early.checked(Found(way, Cause(Cause.Kind.Moved, "73"), emptyList()), at, at)
        assertEquals(alarmStart + 60.minutes, checked.nextCheckAt(at))
    }
}
