package net.interstellarai.leavenow.alarm

import android.app.Application
import kotlinx.coroutines.test.runTest
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.storage.StorageException
import net.interstellarai.leavenow.storage.testCipher
import net.interstellarai.leavenow.tfl.LegPath
import org.junit.Assert.assertArrayEquals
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
import kotlin.time.Duration.Companion.minutes

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class StoredAlarmTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val cipher = testCipher()
    private val session = alarmDueIn(6.minutes)

    @Test
    fun `an alarm is read back by a later process until it is deleted, and its stop is not in plain text`() = runTest {
        alarmStore(folder.root, cipher).write(session)

        val later = alarmStore(folder.root, cipher)
        assertEquals(session, later.read())
        assertFalse(session.naptanId in folder.root.walk().filter { it.isFile }.joinToString { it.readText() })

        later.delete()
        assertFalse(later.exists())
        assertNull(later.read())
    }

    @Test
    fun `a train's destination ID and line IDs do not change what is stored`() = runTest {
        val followed = session.followed
        val departure = followed.departure.copy(destinationNaptanId = "940GZZLUMDN", lineIds = listOf("northern"))
        alarmStore(folder.root, cipher).write(session.copy(followed = followed.copy(departure = departure)))

        assertEquals(session, alarmStore(folder.root, cipher).read())
    }

    @Test
    fun `an alarm that cannot be read is reported and kept`() = runTest {
        alarmStore(folder.root, cipher).write(session)
        val file = folder.root.walk().single { it.isFile }
        val stored = file.readBytes()

        // Under another key, as when Android Keystore fails.
        val store = alarmStore(folder.root)
        assertTrue(runCatching { store.read() }.exceptionOrNull() is StorageException)
        assertArrayEquals(stored, file.readBytes())
    }

    @Test
    fun `a followed journey is read back by a later process, and its destination is not in plain text`() = runTest {
        val journey = journeyLeavingIn(40.minutes).copy(destination = "56 MOCK LANE")
        journeyStore(folder.root, cipher).write(journey)

        assertEquals(journey, journeyStore(folder.root, cipher).read())
        assertFalse(journey.destination in folder.root.walk().filter { it.isFile }.joinToString { it.readText() })
    }

    @Test
    fun `where a followed journey starts and ends is read back, and is not in plain text`() = runTest {
        val move = Change(Change.Kind.TakeOther, Cause(Cause.Kind.Late, "Victoria"), alarmStart, isTold = true)
        val journey = journeyLeavingIn(40.minutes).withGoal(arriveBy = alarmStart + 80.minutes).start(alarmStart)!!
            .copy(tracked = session, change = Change(Change.Kind.NoWay, Cause(Cause.Kind.Late, "73"), alarmStart, after = move))
        journeyStore(folder.root, cipher).write(journey)

        assertEquals(journey, journeyStore(folder.root, cipher).read())
        val stored = folder.root.walk().filter { it.isFile }.joinToString { it.readText() }
        val goal = journey.goal!!
        for (position in listOf(goal.start, goal.end)) assertFalse("${position.latitude}" in stored)
    }

    @Test
    fun `the paths of a followed journey are read back, and are not in plain text`() = runTest {
        val path = LegPath(listOf(Coordinates(51.4975, -0.104), Coordinates(51.5140, -0.1390)), isTfls = true)
        val step = FollowedJourney.Step(null, alarmStart, alarmStart + 5.minutes, null, null, listOf(path))
        val journey = journeyLeavingIn(40.minutes).copy(steps = listOf(step))
        journeyStore(folder.root, cipher).write(journey)

        assertEquals(journey, journeyStore(folder.root, cipher).read())
        val stored = folder.root.walk().filter { it.isFile }.joinToString { it.readText() }
        for (point in path.points) assertFalse("${point.latitude}" in stored)
    }

    @Test
    fun `a step stored before it had paths is read, without any`() = runTest {
        val stored = """{"startedAt":"2026-12-22T07:20:00Z","destination":"Work","leaveAt":"2026-12-22T08:00:00Z",
            "arrivesAt":"2026-12-22T08:30:00Z","alarmAt":"2026-12-22T07:57:00Z","walkSeconds":240,
            "rides":[{"name":"73","mode":"BUS"}],"steps":[{"ride":{"name":"73","mode":"BUS"},
            "startsAt":"2026-12-22T08:05:00Z","endsAt":"2026-12-22T08:30:00Z","from":"Angel","to":null}]}"""
        folder.root.resolve("followed_journey").writeBytes(cipher.encrypt(stored.encodeToByteArray()))

        val journey = journeyLeavingIn(40.minutes)
        val step = FollowedJourney.Step(
            journey.rides.single(), alarmStart + 45.minutes, alarmStart + 70.minutes, "Angel", null, paths = emptyList(),
        )
        assertEquals(journey.copy(steps = listOf(step)), journeyStore(folder.root, cipher).read())
    }

    @Test
    fun `a journey as the version before stored it is read, sounds when due, and is not checked`() = runTest {
        val stored = """{"startedAt":"2026-12-22T07:20:00Z","destination":"Work","leaveAt":"2026-12-22T08:00:00Z",
            "arrivesAt":"2026-12-22T08:30:00Z","alarmAt":"2026-12-22T07:57:00Z","walkSeconds":240,
            "rides":[{"name":"73","mode":"BUS"}]}"""
        folder.root.resolve("followed_journey").writeBytes(cipher.encrypt(stored.encodeToByteArray()))

        val journey = journeyStore(folder.root, cipher).read()!!
        assertEquals(journeyLeavingIn(40.minutes), journey)
        assertNull(journey.nextCheckAt(alarmStart))
        assertTrue(journey.tick(alarmStart + 37.minutes).isSounding)
    }
}
