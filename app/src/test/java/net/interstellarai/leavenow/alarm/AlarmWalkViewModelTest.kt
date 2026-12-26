package net.interstellarai.leavenow.alarm

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.stops.BoardState
import net.interstellarai.leavenow.stops.DatabaseLockedException
import net.interstellarai.leavenow.stops.SavedStop
import net.interstellarai.leavenow.stops.StreetWalks
import net.interstellarai.leavenow.stops.place
import net.interstellarai.leavenow.tfl.StopOption
import net.interstellarai.leavenow.tfl.StreetWalk
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.TransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class AlarmWalkViewModelTest {
    private val id = "490000129D"
    private val saved = SavedStop(id, "Islington Green", 51.5, -0.1, TransportMode.BUS, 240, 0)
    private val option = StopOption(id, "Islington Green", 51.6, -0.2, TransportMode.BUS, "Stop D")
    private val here = Coordinates(51.501, -0.1)
    private val corner = Coordinates(51.5005, -0.101)

    private var findSaved: () -> SavedStop? = { saved }
    private var options: () -> List<StopOption> = { listOf(option) }
    private var location: LocationResult = LocationResult.Found(here)
    private var lookUps = 0
    private val walksFrom = mutableListOf<Coordinates>()

    private val walk = AlarmWalkViewModel(
        findSaved = { findSaved() },
        loadOptions = {
            lookUps++
            options()
        },
        readLocation = { location },
        StreetWalks { from, _ ->
            walksFrom += from
            StreetWalk(from, 290.0, listOf(corner))
        },
    )

    private fun TestScope.show(naptanId: String = id): Job =
        backgroundScope.launch { walk.show(naptanId, TransportMode.BUS) }.also { runCurrent() }

    @Test
    fun `a saved stop is shown with the walk there, without asking TfL for the stop`() = runTest {
        show()

        val state = walk.state.value!!
        assertEquals(saved, state.stop)
        assertEquals(BoardState.DrawnWalk(listOf(here, corner, saved.place), followsStreets = true), state.drawnWalk)
        assertEquals(0, lookUps)
    }

    @Test
    fun `a stop that is not saved is looked up, again after a failure`() = runTest {
        findSaved = { null }
        options = { throw TflException(TflFailure.Unreachable) }
        show()
        assertNull(walk.state.value)

        options = { listOf(option.copy(naptanId = "490000129E"), option) }
        advanceTimeBy(6.seconds)
        runCurrent()
        assertEquals(Coordinates(51.6, -0.2), walk.state.value!!.stop.place)
        assertEquals(listOf(here), walksFrom)
    }

    @Test
    fun `while saved stops cannot be unlocked, the stop is looked up`() = runTest {
        findSaved = { throw DatabaseLockedException(Exception()) }
        show()

        assertEquals(Coordinates(51.6, -0.2), walk.state.value!!.stop.place)
    }

    @Test
    fun `with location refused there is the stop but no walk, and none is asked for`() = runTest {
        location = LocationResult.Refused
        show()

        assertEquals(saved, walk.state.value!!.stop)
        assertNull(walk.state.value!!.drawnWalk)
        assertEquals(emptyList<Coordinates>(), walksFrom)
    }

    @Test
    fun `shown again, the walk starts where the user is by then, and the stop is not looked up again`() = runTest {
        findSaved = { null }
        show().cancelAndJoin()
        val moved = Coordinates(51.55, -0.15)
        location = LocationResult.Found(moved)
        show()

        assertEquals(moved, walk.state.value!!.drawnWalk!!.points.first())
        assertEquals(listOf(here, moved), walksFrom)
        assertEquals(1, lookUps)
    }

    @Test
    fun `an alarm at another stop does not show the one before`() = runTest {
        show().cancelAndJoin()
        findSaved = { null }
        options = { emptyList() }
        show("490000130X")

        assertNull(walk.state.value)
    }
}
