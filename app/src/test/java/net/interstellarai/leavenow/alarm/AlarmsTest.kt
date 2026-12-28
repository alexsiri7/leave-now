package net.interstellarai.leavenow.alarm

import android.app.Application
import kotlinx.coroutines.test.runTest
import net.interstellarai.leavenow.alarm.AlarmSession.State
import net.interstellarai.leavenow.location.Fix
import net.interstellarai.leavenow.storage.StorageCipher
import net.interstellarai.leavenow.storage.StorageException
import net.interstellarai.leavenow.storage.testCipher
import net.interstellarai.leavenow.storage.testSecretKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.KeyStoreException
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AlarmsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val cipher = testCipher()
    private val session = alarmDueIn(6.minutes)
    private var now = alarmStart
    private var systemAlarm: Instant? = null
    private var systemAlarmAllowed = true

    /** Each call stands for a new process. */
    private fun alarms(cipher: StorageCipher = this.cipher) =
        Alarms(alarmStore(folder.root, cipher), journeyStore(folder.root, cipher), tripStore(folder.root, cipher), ::setSystemAlarm, { now })

    private fun setSystemAlarm(at: Instant?): Boolean {
        systemAlarm = at.takeIf { systemAlarmAllowed }
        return at == null || systemAlarmAllowed
    }

    @Test
    fun `the system alarm follows each prediction`() = runTest {
        val alarms = alarms()
        alarms.start(session)
        assertEquals(alarmStart + 6.minutes, systemAlarm)

        alarms.refreshed(session.startedAt, listOf(session.arrivingLater(3.minutes)))
        assertEquals(alarmStart + 9.minutes, systemAlarm)
    }

    @Test
    fun `it triggers once, whether live tracking or the system alarm gets there first`() = runTest {
        val alarms = alarms()
        alarms.start(session)
        now += 6.minutes
        alarms.refreshed(session.startedAt, listOf(session.arrivingLater(0.minutes)))
        val triggered = alarms.session
        assertEquals(State.Triggered(), triggered?.state)
        assertNull(systemAlarm)

        alarms.tick()
        assertEquals(triggered, alarms.session)
    }

    @Test
    fun `a later process takes up the alarm with its latest prediction`() = runTest {
        alarms().let {
            it.start(session)
            it.refreshed(session.startedAt, listOf(session.arrivingLater(3.minutes)))
        }
        systemAlarm = null

        val alarms = alarms()
        assertNull(alarms.restore())
        assertEquals(alarmStart + 9.minutes, alarms.session?.leaveAt)
        assertEquals(alarmStart + 9.minutes, systemAlarm)
    }

    @Test
    fun `an alarm that came due while no process ran triggers when it is restored`() = runTest {
        alarms().start(session)
        now += 7.minutes

        val alarms = alarms()
        assertNull(alarms.restore())
        assertEquals(State.Triggered(), alarms.session?.state)
    }

    @Test
    fun `an alarm still sounding is taken up again, and an ended one is not`() = runTest {
        alarms().start(alarmDueIn(0.minutes))
        assertEquals(State.Triggered(), alarms().apply { restore() }.session?.state)

        alarms().run {
            restore()
            end()
        }
        assertNull(alarms().apply { restore() }.session)
    }

    @Test
    fun `an alarm whose departure has gone is reported once instead of sounding`() = runTest {
        alarms().start(session)
        now += 12.minutes + 1.seconds

        val alarms = alarms()
        assertEquals(session, alarms.restore())
        assertNull(alarms.session)
        assertNull(systemAlarm)
        assertNull(alarms().restore())
    }

    @Test
    fun `an alarm counts as set before a later process has read it, until it is over`() = runTest {
        val alarms = alarms()
        assertFalse(alarms.isSet.value)
        alarms.start(session)
        assertTrue(alarms.isSet.value)

        val later = alarms()
        assertNull(later.session)
        assertTrue(later.isSet.value)
        now += 30.minutes
        later.restore()
        assertFalse(later.isSet.value)
    }

    @Test
    fun `an answer for a replaced alarm does not move the new one`() = runTest {
        val alarms = alarms()
        val replacement = alarmDueIn(10.minutes, startedAt = alarmStart + 1.seconds)
        alarms.start(session)
        alarms.start(replacement)

        alarms.refreshed(session.startedAt, listOf(replacement.arrivingLater(3.minutes)))
        alarms.refreshFailed(session.startedAt)

        assertEquals(replacement, alarms.session)
        assertEquals(replacement.leaveAt, systemAlarm)
    }

    @Test
    fun `following the next departure moves the system alarm`() = runTest {
        val alarms = alarms()
        val dropped = droppedAlarmDueIn(6.minutes)
        alarms.start(dropped)
        now += 10.seconds

        alarms.followNext()
        assertEquals(alarmStart + 9.minutes + 30.seconds, systemAlarm)
    }

    @Test
    fun `an alarm that cannot be stored is not started`() = runTest {
        val alarms = alarms(StorageCipher { throw KeyStoreException() })

        assertTrue(runCatching { alarms.start(session) }.exceptionOrNull() is StorageException)
        assertNull(alarms.session)
        assertNull(systemAlarm)
        assertFalse(alarms.isStored)
    }

    @Test
    fun `an alarm whose departure has gone is not started, and leaves the one there is`() = runTest {
        val alarms = alarms()
        val current = alarmDueIn(30.minutes, startedAt = alarmStart + 1.seconds)
        alarms.start(current)
        now += 12.minutes + 1.seconds

        assertFalse(alarms.start(session))
        assertEquals(current, alarms.session)
        assertEquals(current.leaveAt, systemAlarm)
        assertEquals(current, alarms().apply { restore() }.session)
    }

    @Test
    fun `an alarm still follows its prediction when that cannot be stored`() = runTest {
        val secretKey = testSecretKey()
        var available = true
        val alarms = alarms(StorageCipher { if (available) secretKey else throw KeyStoreException() })
        alarms.start(session)
        available = false

        alarms.refreshed(session.startedAt, listOf(session.arrivingLater(3.minutes)))
        assertEquals(alarmStart + 9.minutes, alarms.session?.leaveAt)
        assertEquals(alarmStart + 9.minutes, systemAlarm)
    }

    @Test
    fun `while Android refuses its own alarm this one may be late, until it is allowed again`() = runTest {
        alarms().start(session)
        systemAlarmAllowed = false

        val alarms = alarms()
        alarms.restore()
        assertTrue(alarms.mayBeLate.value)
        alarms.tick()
        assertTrue(alarms.mayBeLate.value)

        systemAlarmAllowed = true
        alarms.tick()
        assertFalse(alarms.mayBeLate.value)
        assertEquals(session.leaveAt, systemAlarm)
    }

    @Test
    fun `an alarm that could not be read is taken up once it can be`() = runTest {
        val secretKey = testSecretKey()
        var available = true
        val flaky = StorageCipher { if (available) secretKey else throw KeyStoreException() }
        alarms(flaky).start(session)
        available = false

        val alarms = alarms(flaky)
        assertTrue(runCatching { alarms.restore() }.exceptionOrNull() is StorageException)
        available = true
        alarms.restore()
        assertEquals(session, alarms.session)
    }

    @Test
    fun `Android's alarm for a followed journey is the time to get out before leaving, also in a later process`() = runTest {
        alarms().start(journeyLeavingIn(40.minutes))
        assertEquals(alarmStart + 37.minutes, systemAlarm)
        systemAlarm = null

        now += 2.minutes
        val later = alarms()
        assertNull(later.restore())
        assertEquals(alarmStart + 37.minutes, systemAlarm)
        assertEquals(alarmStart + 40.minutes, (later.current.value as FollowedJourney).leaveAt)
    }

    @Test
    fun `a journey and an alarm for a departure replace each other, and only the new one is stored`() = runTest {
        val journey = journeyLeavingIn(40.minutes)
        val alarms = alarms()
        alarms.start(session)
        alarms.start(journey)
        assertEquals(alarmStart + 37.minutes, systemAlarm)
        assertEquals(listOf("followed_journey"), folder.root.list()?.toList())

        alarms.start(session)
        assertEquals(session.leaveAt, systemAlarm)
        assertEquals(listOf("alarm"), folder.root.list()?.toList())
    }

    @Test
    fun `when the process died while one replaced the other, the later one is taken up`() = runTest {
        val old = journeyLeavingIn(40.minutes)
        val new = alarmDueIn(6.minutes, startedAt = alarmStart + 1.minutes)
        journeyStore(folder.root, cipher).write(old)
        alarmStore(folder.root, cipher).write(new)

        val alarms = alarms()
        alarms.restore()
        assertEquals(new, alarms.current.value)
        assertEquals(listOf("alarm"), folder.root.list()?.toList())
    }

    @Test
    fun `stopping the sound keeps the journey, without another alarm, also from the time to leave`() =
        runTest {
            val alarms = alarms()
            alarms.start(journeyLeavingIn(7.minutes))
            now += 4.minutes
            alarms.tick()
            assertTrue(alarms.current.value!!.isSounding)

            alarms.silence()
            now += 3.minutes
            alarms.tick()
            assertFalse(alarms.current.value!!.isSounding)
            assertNull(systemAlarm)
        }

    @Test
    fun `the sound of an alarm at the time to leave can be stopped without ending the journey`() = runTest {
        val alarms = alarms()
        alarms.start(journeyLeavingIn(7.minutes, timeToGetOut = 0.minutes))
        now += 7.minutes
        alarms.tick()
        assertTrue(alarms.current.value!!.isSounding)

        alarms.silence()
        assertEquals(FollowedJourney.Sound.Stopped, (alarms.current.value as FollowedJourney).sound)
        assertTrue(alarms.isStored)
    }

    @Test
    fun `a trip takes the place of a journey, without an alarm, and a later process takes it up at the same step`() = runTest {
        val alarms = alarms()
        alarms.start(journeyLeavingIn(40.minutes))
        alarms.start(tripByBus())
        assertNull(systemAlarm)
        assertEquals(listOf("trip"), folder.root.list()?.toList())

        alarms.changeTrip(alarmStart) { it.next(now) }
        val later = alarms().apply { restore() }
        assertEquals(1, (later.current.value as ActiveTrip).current)
    }

    @Test
    fun `an alarm or a journey takes the place of a trip`() = runTest {
        for ((name, alarm) in mapOf("alarm" to session, "followed_journey" to journeyLeavingIn(40.minutes))) {
            val alarms = alarms()
            alarms.start(tripByBus())
            alarms.start(alarm)
            assertEquals(listOf(name), folder.root.list()?.toList())
        }
    }

    @Test
    fun `a trip is gone once the user has arrived`() = runTest {
        val alarms = alarms()
        alarms.start(tripByBus().copy(current = 2))
        alarms.changeTrip(alarmStart) { it.at(Fix(metresAlong(2_400), now), now) }
        assertNull(alarms.current.value)
        assertFalse(alarms.isStored)
    }

    @Test
    fun `a journey ends by itself 5 minutes after the time to leave, and not before`() = runTest {
        val alarms = alarms()
        alarms.start(journeyLeavingIn(7.minutes))
        now += 11.minutes
        alarms.endIfOver()
        assertTrue(alarms.isStored)

        now += 1.minutes
        alarms.endIfOver()
        assertFalse(alarms.isStored)
    }
}
