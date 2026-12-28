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
import net.interstellarai.leavenow.tfl.LineRoute
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.VehicleCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class TripMapViewModelTest {
    private val call = VehicleCall("STOP", "73", alarmStart + 5.minutes)
    private val route = LineRoute("73", emptyList())
    private val here = Coordinates(51.501, -0.1)

    private var calls: () -> List<VehicleCall> = { listOf(call) }
    private var location: LocationResult = LocationResult.Found(here)
    private var requestsInLastMinute = 0
    private val asked = mutableListOf<String>()

    private val tripMap = TripMapViewModel(
        loadCalls = {
            asked += it
            calls()
        },
        loadRoutes = {
            asked += "route $it"
            listOf(route)
        },
        { requestsInLastMinute },
        readLocation = { location },
        now = { alarmStart },
    )
    private val bus get() = tripMap.state.value.bus
    private val position get() = tripMap.state.value.position

    private fun TestScope.running(run: suspend () -> Unit): Job = backgroundScope.launch { run() }.also { runCurrent() }

    private fun TestScope.pass(seconds: Int) {
        advanceTimeBy(seconds.seconds)
        runCurrent()
    }

    @Test
    fun `the bus is asked for every 30 seconds until the page is hidden`() = runTest {
        val shown = running { tripMap.keepBus("BUS1") }
        assertEquals(BusCalls("BUS1", mapOf("STOP" to call.expectedAt), listOf(route), alarmStart), bus)
        pass(29)
        assertEquals(1, asked.count { it == "BUS1" })
        pass(1)
        assertEquals(2, asked.count { it == "BUS1" })

        shown.cancelAndJoin()
        pass(300)
        assertEquals(2, asked.count { it == "BUS1" })
    }

    @Test
    fun `it waits while 30 requests went out in the last minute`() = runTest {
        requestsInLastMinute = 30
        running { tripMap.keepBus("BUS1") }
        pass(10)
        assertEquals(emptyList<String>(), asked)

        requestsInLastMinute = 29
        pass(1)
        assertEquals(listOf("BUS1", "route 73"), asked)
    }

    @Test
    fun `a failure keeps the last answer, and an empty one has no calls left`() = runTest {
        running { tripMap.keepBus("BUS1") }
        val first = bus
        calls = { throw TflException(TflFailure.Unreachable) }
        pass(30)
        assertEquals(first, bus)

        calls = { emptyList() }
        pass(5)
        assertEquals(emptyMap<String, Any>(), bus!!.expectedAt)
    }

    @Test
    fun `another bus, or none, removes the one before, and none is not asked for`() = runTest {
        running { tripMap.keepBus("BUS1") }.cancelAndJoin()
        calls = { throw TflException(TflFailure.Unreachable) }
        running { tripMap.keepBus("BUS2") }.cancelAndJoin()
        assertNull(bus)

        calls = { listOf(call) }
        running { tripMap.keepBus("BUS2") }.cancelAndJoin()
        asked.clear()
        running { tripMap.keepBus(null) }
        pass(60)
        assertNull(bus)
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun `the position follows the user, stays without a fix, and goes when refused or shown again without one`() = runTest {
        val shown = running { tripMap.keepPosition() }
        assertEquals(here, position)
        val moved = Coordinates(51.502, -0.1)
        for ((result, expected) in listOf(
            LocationResult.Found(moved) to moved,
            LocationResult.Unavailable to moved,
            LocationResult.Refused to null,
            LocationResult.Found(here) to here,
        )) {
            location = result
            pass(30)
            assertEquals("$result", expected, position)
        }

        shown.cancelAndJoin()
        location = LocationResult.Unavailable
        running { tripMap.keepPosition() }
        assertNull(position)
    }
}
