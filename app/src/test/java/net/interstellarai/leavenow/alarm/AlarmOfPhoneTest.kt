package net.interstellarai.leavenow.alarm

import android.app.Application
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.interstellarai.leavenow.storage.FileInMemory
import net.interstellarai.leavenow.storage.ValueInFile
import net.interstellarai.leavenow.ui.Words
import org.jetbrains.compose.resources.StringResource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AlarmOfPhoneTest {
    private val phone = object : PhoneAlarm {
        override var at: Instant? = null
        override var isAllowed = true
        var isFailing = false
        var timesSet = 0
        var title: String? = null
        var id: String? = null
        override var stopped: String? = null

        fun stop() {
            stopped = id
            at = null
        }

        override suspend fun set(id: String, at: Instant, title: String): Boolean {
            val isSet = isAllowed && !isFailing
            if (isSet) {
                this.at = at
                this.title = title
                this.id = id
            }
            timesSet++
            return isSet
        }

        override fun end() {
            at = null
        }
    }
    private val words = object : Words {
        override fun text(text: StringResource, vararg values: Any) = text.key + values.joinToString()
        override fun clockTime(time: Instant) = "$time"
        override fun weekdayAndDate(time: Instant) = "$time"
    }
    private var process: Job? = null
    private val journeyFile = FileInMemory()
    private val acceptedFile = FileInMemory()
    private val journey = journeyLeavingIn(20.minutes).withGoal()

    private val TestScope.now get() = alarmStart + currentTime.milliseconds

    /** The destinations, with whether alarms were allowed. */
    private val missed = mutableListOf<Pair<String, Boolean>>()

    /** The process goes on where it stood still. */
    private var resume: () -> Unit = {}

    /** Each call stands for a new process. */
    private fun TestScope.opened(): Alarms {
        val ofPhone = AlarmOfPhone(phone, words, ValueInFile(acceptedFile, AcceptedAlarm.serializer()), { now }) { journey, isAllowed ->
            missed += journey.destination to isAllowed
        }
        val alarms = Alarms(
            sessions = null,
            ValueInFile(journeyFile, FollowedJourney.serializer()),
            ValueInFile(FileInMemory(), ActiveTrip.serializer()),
            ofPhone::follow,
            { now },
        )
        process = backgroundScope.launch {
            ofPhone.restore(alarms)
            ofPhone.keepUp(alarms)
        }
        resume = { process = backgroundScope.launch { ofPhone.keepUp(alarms) } }
        runCurrent()
        return alarms
    }

    private val Alarms.sound get() = (current.value as? FollowedJourney)?.sound

    @Test
    fun `the phone's alarm moves with the time to get out, is set once for each time, and ends with the journey`() = runTest {
        val alarms = opened()
        alarms.start(journey)
        advanceTimeBy(1.minutes)
        assertEquals(journey.alarmAt, phone.at)
        assertEquals(1, phone.timesSet)

        alarms.changeTimeToGetOut(2)
        assertEquals(journey.alarmAt - 2.minutes, phone.at)

        alarms.end()
        assertNull(phone.at)
    }

    @Test
    fun `it goes on sounding until the user stops it on the phone or in the app, and the journey goes on`() = runTest {
        for (stop in listOf<suspend (Alarms) -> Unit>({ phone.stop() }, { it.silence() })) {
            val alarms = opened()
            alarms.start(journey.copy(leaveAt = now + 10.minutes, alarmAt = now + 7.minutes))
            advanceTimeBy(8.minutes)
            assertEquals(FollowedJourney.Sound.Sounding, alarms.sound)
            assertEquals(now - 1.minutes, phone.at)

            stop(alarms)
            advanceTimeBy(2.seconds)
            assertEquals(FollowedJourney.Sound.Stopped, alarms.sound)
            assertNull(phone.at)
            alarms.end()
        }
    }

    @Test
    fun `one that the user stopped while the app was closed does not sound again as it opens`() = runTest {
        opened().start(journey)
        process?.cancel()
        advanceTimeBy(18.minutes)
        phone.stop()

        val alarms = opened()
        advanceTimeBy(2.seconds)
        assertEquals(FollowedJourney.Sound.Stopped, alarms.sound)
        assertNull(phone.at)
    }

    @Test
    fun `it sounds at once when a change leaves less than the time to get out`() = runTest {
        val alarms = opened()
        alarms.start(journey)
        advanceTimeBy(5.minutes)
        alarms.changeJourney(alarms.current.value!!.startedAt) { it.copy(alarmAt = now).tick(now) }

        assertTrue(alarms.current.value!!.isSounding)
        assertEquals(now + 1.seconds, phone.at)
    }

    @Test
    fun `nobody stops it, so it ends by itself`() = runTest {
        val alarms = opened()
        alarms.start(journeyLeavingIn(20.minutes, timeToGetOut = 10.minutes).withGoal(10.minutes))
        advanceTimeBy(15.minutes + 2.seconds)

        assertEquals(FollowedJourney.Sound.Unanswered, alarms.sound)
        assertNull(phone.at)
    }

    @Test
    fun `the user is told when the phone refuses it`() = runTest {
        phone.isAllowed = false
        val alarms = opened()
        alarms.start(journey)
        assertTrue(alarms.mayBeLate.value)

        phone.isAllowed = true
        advanceTimeBy(2.seconds)
        assertFalse(alarms.mayBeLate.value)
        assertEquals(journey.alarmAt, phone.at)
    }

    @Test
    fun `while the phone refuses it, the journey does not count as stopped, and the user is told, also in a new process`() = runTest {
        phone.isAllowed = false
        opened().start(journey)
        advanceTimeBy(18.minutes)
        process?.cancel()

        val alarms = opened()
        advanceTimeBy(10.seconds)
        assertEquals(FollowedJourney.Sound.Sounding, alarms.sound)
        assertTrue(alarms.mayBeLate.value)

        phone.isAllowed = true
        advanceTimeBy(5.seconds)
        assertEquals(FollowedJourney.Sound.Sounding, alarms.sound)
        assertTrue("${phone.at}", phone.at!! in now - 5.seconds..now)
        assertFalse(alarms.mayBeLate.value)
    }

    @Test
    fun `one that the phone no longer allows does not count as stopped by the user`() = runTest {
        opened().start(journey)
        process?.cancel()
        phone.isAllowed = false
        phone.at = null

        val alarms = opened()
        advanceTimeBy(18.minutes)
        assertEquals(FollowedJourney.Sound.Sounding, alarms.sound)
        assertTrue(alarms.mayBeLate.value)
    }

    @Test
    fun `the user is told as soon as the phone no longer allows an alarm it had accepted, whether it keeps it or not`() = runTest {
        for (keepsIt in listOf(true, false)) {
            phone.isAllowed = true
            val alarms = opened()
            alarms.start(journeyLeavingIn(20.minutes, now).withGoal())
            advanceTimeBy(1.minutes)
            assertFalse(alarms.mayBeLate.value)

            phone.isAllowed = false
            if (!keepsIt) phone.at = null
            advanceTimeBy(2.seconds)
            assertTrue(alarms.mayBeLate.value)

            advanceTimeBy(18.minutes)
            assertEquals(FollowedJourney.Sound.Sounding, alarms.sound)
            assertTrue(alarms.mayBeLate.value)
            alarms.end()
            process?.cancel()
        }
    }

    @Test
    fun `one that the phone dropped while the app was closed does not count as stopped by the user`() = runTest {
        opened().start(journey)
        process?.cancel()
        advanceTimeBy(18.minutes)
        phone.isAllowed = false
        phone.at = null

        val alarms = opened()
        advanceTimeBy(5.seconds)
        assertEquals(FollowedJourney.Sound.Sounding, alarms.sound)
        assertTrue(alarms.mayBeLate.value)
    }

    @Test
    fun `one that the phone dropped sounds once the phone allows it again, whether the app was closed or not`() = runTest {
        for (isClosed in listOf(true, false)) {
            var alarms = opened()
            alarms.start(journeyLeavingIn(20.minutes, now).withGoal())
            if (isClosed) process?.cancel()
            advanceTimeBy(18.minutes)
            phone.at = null

            if (isClosed) alarms = opened()
            advanceTimeBy(5.seconds)
            assertEquals(FollowedJourney.Sound.Sounding, alarms.sound)
            assertTrue("${phone.at}", phone.at!! in now - 5.seconds..now)
            alarms.end()
            process?.cancel()
        }
    }

    @Test
    fun `a journey that runs out while the app stands still or is closed is told as missed, once`() = runTest {
        for (isClosed in listOf(true, false)) for (isAllowed in listOf(true, false)) {
            phone.isAllowed = true
            opened().start(journeyLeavingIn(20.minutes, now).withGoal())
            process?.cancel()
            phone.isAllowed = isAllowed
            phone.at = null
            advanceTimeBy(30.minutes)

            if (isClosed) opened() else resume()
            advanceTimeBy(10.seconds)
            process?.cancel()
            opened()
            advanceTimeBy(10.seconds)
            assertEquals("closed: $isClosed", listOf(journey.destination to isAllowed), missed)
            assertFalse(journeyFile.exists())
            missed.clear()
            process?.cancel()
        }
    }

    @Test
    fun `a journey is not told as missed if the user stopped its alarm on the phone or in the app`() = runTest {
        for (isClosed in listOf(true, false)) {
            opened().start(journeyLeavingIn(20.minutes, now).withGoal())
            process?.cancel()
            advanceTimeBy(18.minutes)
            phone.stop()
            advanceTimeBy(12.minutes)

            if (isClosed) opened() else resume()
            advanceTimeBy(10.seconds)
            assertEquals("closed: $isClosed", emptyList<Any>(), missed)
            assertFalse(journeyFile.exists())
            process?.cancel()
        }

        val alarms = opened()
        alarms.start(journeyLeavingIn(20.minutes, now).withGoal())
        advanceTimeBy(18.minutes)
        alarms.silence()
        advanceTimeBy(12.minutes)
        assertEquals(emptyList<Any>(), missed)
        assertFalse(journeyFile.exists())

        // The stop was of that journey alone.
        alarms.start(journeyLeavingIn(20.minutes, now).withGoal())
        advanceTimeBy(30.minutes)
        assertEquals(listOf(journey.destination to true), missed)
    }

    @Test
    fun `one that the phone dropped before its time is set again`() = runTest {
        val alarms = opened()
        alarms.start(journey)
        phone.at = null
        advanceTimeBy(2.seconds)

        assertEquals(journey.alarmAt, phone.at)
        assertFalse(alarms.mayBeLate.value)
    }

    @Test
    fun `one that the user stopped does not sound again when the phone tells so a little later`() = runTest {
        opened().start(journey)
        process?.cancel()
        advanceTimeBy(18.minutes)
        phone.at = null

        val alarms = opened()
        advanceTimeBy(2.seconds)
        phone.stop()
        advanceTimeBy(2.seconds)
        assertEquals(FollowedJourney.Sound.Stopped, alarms.sound)
        assertNull(phone.at)
        assertEquals(1, phone.timesSet)
    }

    @Test
    fun `one that the user stopped stays stopped when the phone no longer allows it`() = runTest {
        opened().start(journey)
        process?.cancel()
        advanceTimeBy(18.minutes)
        phone.stop()
        phone.isAllowed = false

        val alarms = opened()
        advanceTimeBy(2.seconds)
        assertEquals(FollowedJourney.Sound.Stopped, alarms.sound)
        assertFalse(alarms.mayBeLate.value)
    }

    @Test
    fun `that the user stopped an earlier alarm of the journey says nothing about its next one`() = runTest {
        val alarms = opened()
        alarms.start(journey)
        advanceTimeBy(18.minutes)
        phone.stop()
        advanceTimeBy(2.seconds)
        assertEquals(FollowedJourney.Sound.Stopped, alarms.sound)

        val again = now + 5.minutes
        alarms.changeJourney(alarms.current.value!!.startedAt) {
            it.copy(leaveAt = again + 3.minutes, alarmAt = again, sound = FollowedJourney.Sound.Waiting)
        }
        advanceTimeBy(6.minutes)
        assertEquals(FollowedJourney.Sound.Sounding, alarms.sound)
        assertEquals(again, phone.at)
    }

    @Test
    fun `one that the phone kept is no longer in doubt once the phone allows it again`() = runTest {
        val alarms = opened()
        alarms.start(journey)
        phone.isAllowed = false
        advanceTimeBy(2.seconds)
        phone.isAllowed = true
        advanceTimeBy(2.seconds)

        assertFalse(alarms.mayBeLate.value)
        assertEquals(journey.alarmAt, phone.at)
    }

    @Test
    fun `a journey that is due as it starts has its own alarm at once, also in place of one that sounds`() = runTest {
        val alarms = opened()
        alarms.start(journeyLeavingIn(3.minutes).withGoal())
        advanceTimeBy(1.minutes)
        assertEquals(FollowedJourney.Sound.Sounding, alarms.sound)
        assertEquals(alarmStart + 1.seconds, phone.at)

        val other = journeyLeavingIn(3.minutes, now).withGoal().copy(destination = "Kew")
        val startedAt = now
        alarms.start(other)
        advanceTimeBy(1.minutes)
        assertEquals(FollowedJourney.Sound.Sounding, alarms.sound)
        assertEquals(startedAt + 1.seconds, phone.at)
        assertEquals("alarm_leave_at_for${other.leaveAt}, Kew", phone.title)
    }

    @Test
    fun `the alarm of another journey does not go on when the phone refuses that of the new one`() = runTest {
        val alarms = opened()
        alarms.start(journey)
        phone.isAllowed = false
        advanceTimeBy(1.seconds)
        alarms.start(journey)

        assertNull(phone.at)
        assertTrue(alarms.mayBeLate.value)
    }

    @Test
    fun `when the phone refuses another time, its alarm at the earlier one stays, and the user is told`() = runTest {
        val alarms = opened()
        alarms.start(journey)
        phone.isAllowed = false
        alarms.changeTimeToGetOut(2)

        assertEquals(journey.alarmAt, phone.at)
        assertTrue(alarms.mayBeLate.value)
    }

    @Test
    fun `the alarm is set and ends as usual while what the phone accepted cannot be stored`() = runTest {
        acceptedFile.isBroken = true
        val alarms = opened()
        alarms.start(journey)
        assertEquals(journey.alarmAt, phone.at)
        assertFalse(alarms.mayBeLate.value)

        alarms.end()
        assertNull(phone.at)
        assertNull(alarms.current.value)
    }

    @Test
    fun `that the user stopped it is known as soon as what the phone accepted can be read`() = runTest {
        opened().start(journey)
        process?.cancel()
        advanceTimeBy(18.minutes)
        phone.stop()
        phone.isFailing = true
        acceptedFile.isBroken = true

        val alarms = opened()
        advanceTimeBy(5.seconds)
        assertEquals(FollowedJourney.Sound.Sounding, alarms.sound)

        acceptedFile.isBroken = false
        advanceTimeBy(5.seconds)
        assertEquals(FollowedJourney.Sound.Stopped, alarms.sound)
        assertFalse(alarms.mayBeLate.value)
    }

    @Test
    fun `the phone's alarm says when to leave and where to, until there is no way`() = runTest {
        val alarms = opened()
        alarms.start(journey)
        assertEquals("alarm_leave_at_for${journey.leaveAt}, ${journey.destination}", phone.title)

        alarms.changeJourney(alarms.current.value!!.startedAt) { it.copy(noWay = true) }
        assertEquals("journey_no_way${journey.destination}", phone.title)
        assertEquals(journey.alarmAt, phone.at)
    }

    @Test
    fun `a journey that nobody ends is over by itself`() = runTest {
        val alarms = opened()
        alarms.start(journey)
        advanceTimeBy(20.minutes + UNANSWERED_FOR - 1.seconds)
        assertTrue(alarms.current.value != null)

        advanceTimeBy(3.seconds)
        assertNull(alarms.current.value)
        assertNull(acceptedFile.content)
    }
}
