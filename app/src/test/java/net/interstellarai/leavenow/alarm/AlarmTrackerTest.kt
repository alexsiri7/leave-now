package net.interstellarai.leavenow.alarm

import android.app.Application
import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.fixture
import net.interstellarai.leavenow.tfl.respondJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AlarmTrackerTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val TestScope.now get() = alarmStart + currentTime.milliseconds
    private var answer: suspend () -> List<Departure> = { throw TflException(TflFailure.Unreachable) }

    /** Seconds since the start of the test. */
    private val requests = mutableListOf<Long>()

    private fun TestScope.tracked(): Alarms {
        val alarms = Alarms(alarmStore(folder.root), journeyStore(folder.root), tripStore(folder.root), { true }, { now })
        backgroundScope.launch {
            track(alarms, { _, _ ->
                requests += currentTime / 1000
                answer()
            }, { now })
        }
        return alarms
    }

    private fun TestScope.wait(time: Duration) {
        advanceTimeBy(time)
        runCurrent()
    }

    @Test
    fun `refreshes at once, then every 120, 60 and 30 seconds as the time to leave nears, and stops once it is reached`() =
        runTest {
            val session = alarmDueIn(18.minutes)
            answer = { listOf(session.followed.departure) }
            tracked().start(session.toJourney())
            wait(20.minutes)

            val leaveAt = 18 * 60L
            val every120 = listOf(0L, 120L)
            val every60 = (240L..840L step 60).toList()
            val every30 = (870L..leaveAt step 30).toList()
            assertEquals(every120 + every60 + every30, requests)
        }

    @Test
    fun `without a network the countdown runs on and the prediction shows its age, until a refresh succeeds`() = runTest {
        val session = alarmDueIn(4.minutes)
        val alarms = tracked()
        answer = { listOf(session.followed.departure) }
        alarms.start(session.toJourney())
        wait(15.seconds)
        answer = { throw TflException(TflFailure.Unreachable) }
        wait(30.seconds)

        val offline = alarms.session!!
        assertTrue(offline.isStale(now))
        assertEquals(45.seconds, offline.predictionAge(now))
        assertEquals(3.minutes + 15.seconds, offline.leaveIn(now))

        answer = { listOf(session.followed.departure) }
        wait(15.seconds)
        assertEquals(false, alarms.session!!.isStale(now))
    }

    @Test
    fun `settings that cannot be read fail a refresh, and tracking goes on`() = runTest {
        val session = alarmDueIn(4.minutes)
        val alarms = tracked()
        answer = { listOf(session.followed.departure) }
        alarms.start(session.toJourney())
        wait(15.seconds)
        val leaveAt = alarms.session!!.leaveAt

        answer = { throw IOException() }
        wait(30.seconds)
        assertTrue(alarms.session!!.lastRefreshFailed)
        assertEquals(leaveAt, alarms.session!!.leaveAt)

        answer = { listOf(session.followed.departure) }
        wait(15.seconds)
        assertEquals(false, alarms.session!!.lastRefreshFailed)
        assertEquals(listOf(0L, 30L, 60L), requests)
    }

    @Test
    fun `a rate limit longer than the interval is waited out`() = runTest {
        answer = { throw TflException(TflFailure.RateLimited(75)) }
        tracked().start(alarmDueIn(4.minutes).toJourney())
        wait(100.seconds)

        assertEquals(listOf(0L, 75L), requests)
    }

    @Test
    fun `an alarm that replaces another is refreshed at once, without the answer still awaited for the first`() = runTest {
        val alarms = tracked()
        answer = { CompletableDeferred<List<Departure>>().await() }
        alarms.start(alarmDueIn(20.minutes).toJourney())
        wait(10.seconds)

        val replacement = alarmDueIn(10.minutes, startedAt = now)
        answer = { listOf(replacement.arrivingLater(1.minutes)) }
        alarms.start(replacement.toJourney())
        runCurrent()

        assertEquals(listOf(0L, 10L), requests)
        assertEquals(replacement.leaveAt + 1.minutes, alarms.session?.leaveAt)
    }

    @Test
    fun `the requests of an alarm go only to TfL over HTTPS`() = runBlocking {
        val engine = MockEngine { respondJson(fixture("arrivals-bus")) }
        val alarms = Alarms(alarmStore(folder.root), journeyStore(folder.root), tripStore(folder.root), { true }, { alarmStart })
        alarms.start(alarmDueIn(6.minutes).toJourney())
        val started = alarms.current.value

        val tracking = launch { track(alarms, TflClient(engine)::departures) { alarmStart } }
        withTimeout(10_000) { alarms.current.first { it != started } }
        tracking.cancel()

        assertEquals(listOf("https" to "api.tfl.gov.uk"), engine.requestHistory.map { it.url.protocol.name to it.url.host })
    }

    @Test
    fun `the live departure of a journey is refreshed like that of an alarm, and moves the journey, until the time to leave`() =
        runTest {
            val session = alarmDueIn(6.minutes)
            answer = { listOf(session.arrivingLater(1.minutes)) }
            val alarms = tracked()
            alarms.start(journeyLeavingIn(6.minutes).withGoal().copy(tracked = session))
            wait(10.seconds)
            val journey = alarms.current.value as FollowedJourney
            assertEquals(alarmStart + 7.minutes, journey.leaveAt)
            assertEquals(alarmStart + 4.minutes, journey.soundsAt)

            wait(20.minutes)
            assertEquals(listOf(0L, 60L, 120L) + (180L..420L step 30).toList(), requests)
        }
}
