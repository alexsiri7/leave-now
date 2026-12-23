package net.interstellarai.leavenow.alarm

import android.app.Application
import kotlinx.coroutines.test.runTest
import net.interstellarai.leavenow.alarm.AlarmSession.State
import net.interstellarai.leavenow.storage.StorageCipher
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

    /** Each call stands for a new process. */
    private fun alarms(cipher: StorageCipher = this.cipher) =
        Alarms(alarmStore(folder.root, cipher), { systemAlarm = it }, { now })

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
        val triggered = alarms.session.value
        assertEquals(State.Triggered(), triggered?.state)
        assertNull(systemAlarm)

        alarms.tick()
        assertEquals(triggered, alarms.session.value)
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
        assertEquals(alarmStart + 9.minutes, alarms.session.value?.leaveAt)
        assertEquals(alarmStart + 9.minutes, systemAlarm)
    }

    @Test
    fun `an alarm that came due while no process ran triggers when it is restored`() = runTest {
        alarms().start(session)
        now += 7.minutes

        val alarms = alarms()
        assertNull(alarms.restore())
        assertEquals(State.Triggered(), alarms.session.value?.state)
    }

    @Test
    fun `an alarm still sounding is taken up again, and an ended one is not`() = runTest {
        alarms().start(alarmDueIn(0.minutes))
        assertEquals(State.Triggered(), alarms().apply { restore() }.session.value?.state)

        alarms().run {
            restore()
            end()
        }
        assertNull(alarms().apply { restore() }.session.value)
    }

    @Test
    fun `an alarm whose departure has gone is reported once instead of sounding`() = runTest {
        alarms().start(session)
        now += 12.minutes + 1.seconds

        val alarms = alarms()
        assertEquals(session, alarms.restore())
        assertNull(alarms.session.value)
        assertNull(systemAlarm)
        assertNull(alarms().restore())
    }

    @Test
    fun `an answer for a replaced alarm does not move the new one`() = runTest {
        val alarms = alarms()
        val replacement = alarmDueIn(10.minutes, startedAt = alarmStart + 1.seconds)
        alarms.start(session)
        alarms.start(replacement)

        alarms.refreshed(session.startedAt, listOf(replacement.arrivingLater(3.minutes)))
        alarms.refreshFailed(session.startedAt)

        assertEquals(replacement, alarms.session.value)
        assertEquals(replacement.leaveAt, systemAlarm)
    }

    @Test
    fun `an alarm that cannot be stored is not started`() = runTest {
        val alarms = alarms(StorageCipher { throw KeyStoreException() })

        assertTrue(runCatching { alarms.start(session) }.exceptionOrNull() is AlarmStorageException)
        assertNull(alarms.session.value)
        assertNull(systemAlarm)
        assertFalse(alarms.isStored)
    }

    @Test
    fun `an alarm that could not be read is taken up once it can be`() = runTest {
        val secretKey = testSecretKey()
        var available = true
        val flaky = StorageCipher { if (available) secretKey else throw KeyStoreException() }
        alarms(flaky).start(session)
        available = false

        val alarms = alarms(flaky)
        assertTrue(runCatching { alarms.restore() }.exceptionOrNull() is AlarmStorageException)
        available = true
        alarms.restore()
        assertEquals(session, alarms.session.value)
    }
}
