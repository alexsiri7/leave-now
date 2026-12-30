package net.interstellarai.leavenow.alarm

import android.app.Application
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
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
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AlarmsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val cipher = testCipher()
    private val session = alarmDueIn(6.minutes)
    private val trackedJourney = session.toJourney()
    private var now = alarmStart
    private var systemAlarm: Instant? = null
    private var systemAlarmAllowed = true

    /** Each call stands for a new process. */
    private fun alarms(cipher: StorageCipher = this.cipher) =
        Alarms(alarmStore(folder.root, cipher), journeyStore(folder.root, cipher), tripStore(folder.root, cipher), ::setSystemAlarm, { now })

    private fun setSystemAlarm(alarm: Alarm?): Boolean {
        val at = alarm?.soundsAt
        systemAlarm = at.takeIf { systemAlarmAllowed }
        return at == null || systemAlarmAllowed
    }

    @Test
    fun `the system alarm follows each prediction`() = runTest {
        val alarms = alarms()
        alarms.start(trackedJourney)
        assertEquals(alarmStart + 6.minutes, systemAlarm)

        alarms.refreshed(session.startedAt, listOf(session.arrivingLater(3.minutes)))
        assertEquals(alarmStart + 9.minutes, systemAlarm)
    }

    @Test
    fun `whoever needs the alarm waits until it is read, and not for a later one when it is over`() = runTest {
        alarms().start(trackedJourney)
        val running = alarms()
        val read = async { running.read() }
        runCurrent()
        assertFalse(read.isCompleted)
        running.restore()
        assertEquals(trackedJourney.startedAt, read.await()?.startedAt)

        now += 1.days
        val over = alarms()
        val none = async { over.read() }
        runCurrent()
        assertFalse(none.isCompleted)
        over.restore()
        runCurrent()
        assertTrue(none.isCompleted)
        assertNull(none.await())
        assertNull(over.read())
    }

    @Test
    fun `it triggers once, whether live tracking or the system alarm gets there first`() = runTest {
        val alarms = alarms()
        alarms.start(trackedJourney)
        now += 6.minutes
        alarms.refreshed(session.startedAt, listOf(session.arrivingLater(0.minutes)))
        val triggered = alarms.current.value
        assertEquals(State.Triggered(), alarms.session?.state)
        assertTrue(triggered!!.isSounding)
        assertNull(systemAlarm)

        alarms.tick()
        assertEquals(triggered, alarms.current.value)
    }

    @Test
    fun `a later process takes up the alarm with its latest prediction`() = runTest {
        alarms().let {
            it.start(trackedJourney)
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
        alarms().start(trackedJourney)
        now += 7.minutes

        val alarms = alarms()
        assertNull(alarms.restore())
        assertEquals(State.Triggered(), alarms.session?.state)
        assertTrue(alarms.current.value!!.isSounding)
    }

    @Test
    fun `an alarm still sounding is taken up again, and an ended one is not`() = runTest {
        alarms().start(alarmDueIn(0.minutes).toJourney())
        assertTrue(alarms().apply { restore() }.current.value!!.isSounding)

        alarms().run {
            restore()
            end()
        }
        assertNull(alarms().apply { restore() }.current.value)
    }

    @Test
    fun `an alarm whose time to leave has passed is reported once instead of sounding`() = runTest {
        alarms().start(trackedJourney)
        val started = alarms().apply { restore() }.current.value
        now += 12.minutes + 1.seconds

        val alarms = alarms()
        assertEquals(started, alarms.restore())
        assertNull(alarms.current.value)
        assertNull(systemAlarm)
        assertNull(alarms().restore())
    }

    @Test
    fun `an alarm counts as set before a later process has read it, until it is over`() = runTest {
        val alarms = alarms()
        assertFalse(alarms.isSet.value)
        alarms.start(trackedJourney)
        assertTrue(alarms.isSet.value)

        val later = alarms()
        assertNull(later.current.value)
        assertTrue(later.isSet.value)
        now += 30.minutes
        later.restore()
        assertFalse(later.isSet.value)
    }

    @Test
    fun `an answer for a replaced alarm does not move the new one`() = runTest {
        val alarms = alarms()
        val replacement = alarmDueIn(10.minutes, startedAt = alarmStart + 1.seconds)
        alarms.start(trackedJourney)
        alarms.start(replacement.toJourney())

        alarms.refreshed(session.startedAt, listOf(replacement.arrivingLater(3.minutes)))
        alarms.refreshFailed(session.startedAt)

        assertEquals(replacement, alarms.session)
        assertEquals(replacement.leaveAt, systemAlarm)
    }

    @Test
    fun `an alarm that cannot be stored is not started`() = runTest {
        val alarms = alarms(StorageCipher { throw KeyStoreException() })

        assertTrue(runCatching { alarms.start(trackedJourney) }.exceptionOrNull() is StorageException)
        assertNull(alarms.current.value)
        assertNull(systemAlarm)
        assertFalse(alarms.isStored)
    }

    @Test
    fun `an alarm whose time to leave has passed is not started, and leaves the one there is`() = runTest {
        val alarms = alarms()
        val current = alarmDueIn(30.minutes, startedAt = alarmStart + 1.seconds)
        alarms.start(current.toJourney())
        now += 12.minutes + 1.seconds

        assertFalse(alarms.start(trackedJourney))
        assertEquals(current, alarms.session)
        assertEquals(current.leaveAt, systemAlarm)
        assertEquals(current, alarms().apply { restore() }.session)
    }

    @Test
    fun `an alarm still follows its prediction when that cannot be stored`() = runTest {
        val secretKey = testSecretKey()
        var available = true
        val alarms = alarms(StorageCipher { if (available) secretKey else throw KeyStoreException() })
        alarms.start(trackedJourney)
        available = false

        alarms.refreshed(session.startedAt, listOf(session.arrivingLater(3.minutes)))
        assertEquals(alarmStart + 9.minutes, alarms.session?.leaveAt)
        assertEquals(alarmStart + 9.minutes, systemAlarm)
    }

    @Test
    fun `while Android refuses its own alarm this one may be late, until it is allowed again`() = runTest {
        alarms().start(trackedJourney)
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
        alarms(flaky).start(trackedJourney)
        available = false

        val alarms = alarms(flaky)
        assertTrue(runCatching { alarms.restore() }.exceptionOrNull() is StorageException)
        available = true
        alarms.restore()
        assertEquals(session, alarms.session)
    }

    @Test
    fun `an alarm for a departure from an earlier version is taken up as a journey, moves with the bus, and sounds after it drops`() =
        runTest {
            alarmStore(folder.root, cipher).write(session)

            val alarms = alarms()
            assertTrue(alarms.isStored)
            assertEquals(Alarms.Kind.Journey, alarms.kind())
            assertNull(alarms.restore())
            assertEquals(session.leaveAt, systemAlarm)
            assertEquals(listOf("followed_journey"), folder.root.list()?.toList())

            alarms.refreshed(session.startedAt, listOf(session.arrivingLater(3.minutes)))
            assertEquals(session.leaveAt + 3.minutes, systemAlarm)
            assertEquals(
                session.followed.departure.time + 3.minutes,
                (alarms.current.value as FollowedJourney).arrivesAt,
            )

            // Dropped after two misses: still sounds at the last known time.
            alarms.refreshed(session.startedAt, emptyList())
            alarms.refreshed(session.startedAt, emptyList())
            assertEquals(session.leaveAt + 3.minutes, systemAlarm)

            val later = alarms().apply { restore() }
            now += 9.minutes
            later.tick()
            assertTrue(later.current.value!!.isSounding)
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
    fun `when the process died while one replaced the other, the later one is taken up`() = runTest {
        val oldJourney = journeyLeavingIn(40.minutes)
        val newTrip = tripByBus(startedAt = alarmStart + 1.minutes)
        journeyStore(folder.root, cipher).write(oldJourney)
        tripStore(folder.root, cipher).write(newTrip)

        val tripAlarms = alarms()
        assertEquals(Alarms.Kind.Trip, tripAlarms.kind())
        tripAlarms.restore()
        assertEquals(newTrip, tripAlarms.current.value)
        assertEquals(listOf("trip"), folder.root.list()?.toList())

        val newerJourney = journeyLeavingIn(40.minutes, startedAt = alarmStart + 2.minutes)
        journeyStore(folder.root, cipher).write(newerJourney)
        // Even before restore, kind() agrees with restore().
        val journeyAlarms = alarms()
        assertEquals(Alarms.Kind.Journey, journeyAlarms.kind())
        journeyAlarms.restore()
        assertEquals(newerJourney, journeyAlarms.current.value)
        assertEquals(listOf("followed_journey"), folder.root.list()?.toList())
    }

    @Test
    fun `kind follows the active alarm even when a stale file stays on disk`() = runTest {
        val secretKey = testSecretKey()
        var available = true
        val fileCipher = StorageCipher { secretKey }
        val alarms = alarms(StorageCipher { if (available) secretKey else throw KeyStoreException() })
        val oldTrip = tripByBus(startedAt = alarmStart)
        val newJourney = journeyLeavingIn(40.minutes, startedAt = alarmStart + 1.minutes)
        tripStore(folder.root, fileCipher).write(oldTrip)
        journeyStore(folder.root, fileCipher).write(newJourney)

        // When update() fails to write during restore, the old trip file stays behind, yet current is the journey.
        val restored = alarms(fileCipher)
        restored.restore()
        assertEquals(newJourney, restored.current.value)
        tripStore(folder.root, StorageCipher { secretKey }).write(oldTrip)
        assertEquals(Alarms.Kind.Journey, restored.kind())

        // And when storage cannot be read at all while both exist, kind() says so instead of guessing.
        available = false
        assertTrue(runCatching { alarms.kind() }.exceptionOrNull() is StorageException)
    }

    @Test
    fun `kind waits while restore is publishing so an active alarm is not reported as absent`() = runTest {
        journeyStore(folder.root, cipher).write(journeyLeavingIn(40.minutes))
        val gate = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        val publishing = Alarms(
            alarmStore(folder.root, cipher),
            journeyStore(folder.root, cipher),
            tripStore(folder.root, cipher),
            {
                entered.complete(Unit)
                gate.await()
                true
            },
            { now },
        )
        val restoring = async { publishing.restore() }
        entered.await()

        val kind = async { publishing.kind() }
        runCurrent()
        assertFalse(kind.isCompleted)

        gate.complete(Unit)
        restoring.await()
        assertEquals(Alarms.Kind.Journey, kind.await())

        now += 1.days
        val overGate = CompletableDeferred<Unit>()
        val overEntered = CompletableDeferred<Unit>()
        val over = Alarms(
            alarmStore(folder.root, cipher),
            journeyStore(folder.root, cipher),
            tripStore(folder.root, cipher),
            {
                overEntered.complete(Unit)
                overGate.await()
                true
            },
            { now },
        )
        journeyStore(folder.root, cipher).write(journeyLeavingIn(40.minutes, startedAt = alarmStart))
        val overRestoring = async { over.restore() }
        overEntered.await()

        val overKind = async { over.kind() }
        runCurrent()
        assertFalse(overKind.isCompleted)

        overGate.complete(Unit)
        overRestoring.await()
        assertNull(overKind.await())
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
    fun `a journey takes the place of a trip`() = runTest {
        val alarms = alarms()
        alarms.start(tripByBus())
        alarms.start(journeyLeavingIn(40.minutes))
        assertEquals(listOf("followed_journey"), folder.root.list()?.toList())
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
