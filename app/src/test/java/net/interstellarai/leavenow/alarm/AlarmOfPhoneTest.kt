package net.interstellarai.leavenow.alarm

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
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class AlarmOfPhoneTest {
    private val phone = object : PhoneAlarm {
        override var at: Instant? = null
        var isAllowed = true
        var timesSet = 0

        override suspend fun set(at: Instant, title: String): Boolean {
            if (isAllowed) this.at = at
            timesSet++
            return isAllowed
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
    private val journey = journeyLeavingIn(20.minutes).withGoal()

    private val TestScope.now get() = alarmStart + currentTime.milliseconds

    /** Each call stands for a new process. */
    private fun TestScope.opened(): Alarms {
        val ofPhone = AlarmOfPhone(phone, words) { now }
        val alarms = Alarms(
            sessions = null,
            ValueInFile(journeyFile, FollowedJourney.serializer()),
            ValueInFile(FileInMemory(), ActiveTrip.serializer()),
            ofPhone::follow,
            { now },
        )
        process = backgroundScope.launch {
            alarms.restore()
            ofPhone.keepUp(alarms)
        }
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
        for (stop in listOf<suspend (Alarms) -> Unit>({ phone.at = null }, { it.silence() })) {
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
        phone.at = null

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
}
