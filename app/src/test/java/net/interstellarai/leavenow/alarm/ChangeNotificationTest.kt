package net.interstellarai.leavenow.alarm

import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class ChangeNotificationTest {
    private val notification = object : ChangeNotification {
        val all = mutableListOf<Pair<ChangeAlert, Boolean>>()
        var isShown = false

        override suspend fun showsChanged() = isShown

        override fun showChanged(alert: ChangeAlert, isNew: Boolean) {
            all += alert to isNew
            isShown = true
        }

        override fun hideChanged() {
            isShown = false
        }
    }
    private val words = object : Words {
        override fun text(text: StringResource, vararg values: Any) = text.key + values.joinToString()
        override fun clockTime(time: Instant) = "$time"
        override fun weekdayAndDate(time: Instant) = "$time"
    }
    private val TestScope.now get() = alarmStart + currentTime.milliseconds

    private suspend fun TestScope.changed(): Alarms {
        val alarms = Alarms(
            sessions = null,
            ValueInFile(FileInMemory(), FollowedJourney.serializer()),
            ValueInFile(FileInMemory(), ActiveTrip.serializer()),
            { true },
            { now },
        )
        backgroundScope.launch { notification.follow(alarms, { words }) { now } }
        alarms.start(journeyLeavingIn(60.minutes).withGoal())
        alarms.change { it.copy(change = Change(Change.Kind.TakeOther, Cause(Cause.Kind.Late, "Victoria"), it.leaveAt)) }
        runCurrent()
        return alarms
    }

    private suspend fun Alarms.change(change: (FollowedJourney) -> FollowedJourney) =
        changeJourney(current.value!!.startedAt, change)

    private val newOnes get() = notification.all.count { (_, isNew) -> isNew }

    @Test
    fun `the notification takes a new time to leave, without alerting again`() = runTest {
        val alarms = changed()
        assertEquals(1, newOnes)
        val leaveAt = alarmStart + 58.minutes
        alarms.change { it.copy(leaveAt = leaveAt) }
        advanceTimeBy(5.seconds)

        assertTrue("$leaveAt" in notification.all.last().first.text)
        assertEquals(1, newOnes)
    }

    @Test
    fun `one that the user dismissed stays away until another change`() = runTest {
        val alarms = changed()
        notification.isShown = false
        alarms.change { it.copy(leaveAt = alarmStart + 58.minutes) }
        advanceTimeBy(5.seconds)
        assertEquals(false, notification.isShown)

        alarms.change { it.copy(change = Change(Change.Kind.ArriveLate, Cause(Cause.Kind.Late, "73"), it.leaveAt)) }
        advanceTimeBy(5.seconds)
        assertEquals(2, newOnes)
        alarms.end()
        runCurrent()
        assertEquals(false, notification.isShown)
    }
}
