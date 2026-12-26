package net.interstellarai.leavenow.stops

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.settings.PaceProfile
import net.interstellarai.leavenow.settings.Settings
import net.interstellarai.leavenow.stops.BoardState.ToLeave
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.StreetWalk
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.TransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
    private val start = Instant.parse("2026-12-22T07:20:00Z")
    private val settings = MutableStateFlow(
        Settings(PaceProfile.entries.associateWith { it.defaultMetresPerSecond }, PaceProfile.Normal, 60, null),
    )
    private val here = Coordinates(51.501, -0.1)
    private val streetWalks = MutableStateFlow(emptyMap<String, StreetWalk>())
    private val bus = Departure(listOf("87"), "Aldwych", emptyList(), start + 20.minutes)

    /** The milliseconds since the start of the test at which each request was sent. */
    private val requests = mutableListOf<Long>()
    private val failing = mutableSetOf<String>()

    private fun stop(id: String) = SavedStop(id, id, 51.5, -0.1, TransportMode.BUS, 240, 0)

    private fun TestScope.clock() = start + currentTime.milliseconds

    private fun TestScope.home() = HomeViewModel(
        loadDepartures = { id, _ ->
            requests += currentTime
            delay(300)
            if (id in failing) throw TflException(TflFailure.ServerError)
            listOf(bus)
        },
        requestsInLastMinute = { requests.count { currentTime - it < 60_000 } },
        readLocation = { LocationResult.Found(here) },
        streetWalks,
        settings,
        now = { clock() },
    )

    private fun TestScope.show(home: HomeViewModel, vararg stops: SavedStop): Job =
        backgroundScope.launch { home.show(stops.toList()) }.also { wait(1) }

    private fun TestScope.wait(seconds: Int) {
        advanceTimeBy(seconds.seconds)
        runCurrent()
    }

    @Test
    fun `25 stops all load, with at most 30 requests in any minute`() = runTest {
        val home = home()
        show(home, *Array(25) { stop("$it") })
        wait(5)
        assertTrue(home.state.value.boards.values.all { it.loaded != null })

        wait(600)
        val mostInAMinute = requests.maxOf { from -> requests.count { it in from until from + 60_000 } }
        assertTrue("$mostInAMinute requests in a minute", mostInAMinute <= 30)
        assertTrue(home.state.value.boards.values.all { clock() - it.loaded!!.at < 150.seconds })
    }

    @Test
    fun `nothing is sent while not shown, nor on return until departures are 30 seconds old`() = runTest {
        val home = home()
        val showing = show(home, stop("A"), stop("B"))
        assertEquals(2, requests.size)
        showing.cancelAndJoin()
        wait(9)

        val again = show(home, stop("A"), stop("B"))
        assertEquals(2, requests.size)
        wait(20)
        assertEquals(4, requests.size)

        again.cancelAndJoin()
        wait(1000)
        assertEquals(4, requests.size)
    }

    @Test
    fun `one stop's failure leaves the others their time to leave`() = runTest {
        val home = home()
        failing += "B"
        show(home, stop("A"), stop("B"))

        val state = home.state.value
        assertEquals(ToLeave.In(14, bus), state.boardOf(stop("A")).toLeave(clock()))
        assertEquals(ToLeave.Unread(TflFailure.ServerError), state.boardOf(stop("B")).toLeave(clock()))
    }

    @Test
    fun `departures from before a failure do not pass for live when shown again`() = runTest {
        val home = home()
        val showing = show(home, stop("A"))
        failing += "A"
        wait(31)
        showing.cancelAndJoin()

        backgroundScope.launch { home.show(listOf(stop("A"))) }
        runCurrent()

        assertTrue(home.state.value.boardOf(stop("A")).toLeave(clock()) is ToLeave.Old)
    }

    @Test
    fun `the position is known for the map even when every walk time is exact`() = runTest {
        val home = home()
        show(home, stop("A"))

        assertEquals(here, home.state.value.position)
    }

    @Test
    fun `the street walk that an open stop got from here also counts at home, but not one from elsewhere`() = runTest {
        val home = home()
        val measured = stop("A").copy(exactWalkSeconds = null)
        val elsewhere = Coordinates(51.502, -0.1)
        show(home, measured)
        // 111.19 m in a straight line, 139 m by street.
        assertEquals(BoardState.Walk.Known(96), home.state.value.boardOf(measured).walk)

        streetWalks.value = mapOf("A" to StreetWalk(here, 290.0, emptyList()))
        wait(1)
        assertEquals(BoardState.Walk.Known(200), home.state.value.boardOf(measured).walk)

        streetWalks.value = mapOf("A" to StreetWalk(elsewhere, 290.0, emptyList()))
        wait(1)
        assertEquals(BoardState.Walk.Known(96), home.state.value.boardOf(measured).walk)
    }
}
