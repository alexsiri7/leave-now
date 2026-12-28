package net.interstellarai.leavenow.alarm

import kotlinx.coroutines.runBlocking
import net.interstellarai.leavenow.journey.recordedRoutes
import net.interstellarai.leavenow.journey.tflAnswering
import net.interstellarai.leavenow.tfl.TransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** On the 73, as TfL answered on 2026-12-28. */
class BusOnItsWayTest {
    private fun at(time: String) = Instant.parse("2026-12-28T${time}Z")

    private val readAt = at("19:36:21")
    private val angel = "490000007X"
    private val tottenhamCourtRoad = "490000235C"
    private val routes = recordedRoutes("route-sequence-73")

    private fun calls(fixture: String) = runBlocking {
        val calls = tflAnswering(fixture).vehicleCalls("BUS").associate { it.stopId to it.expectedAt }
        BusCalls("BUS", calls, routes, readAt)
    }

    private val towardsAngel = calls("vehicle-arrivals-73")

    private fun BusCalls.metresTo(stopId: String, now: Instant) =
        routes.flatMap { it.stops }.first { stopId in it.ids }.coordinates!!
            .straightLineMetresTo(onItsWayTo(angel, now)!!.place)

    @Test
    fun `stops are counted by when TfL expects the bus there, though it leaves some out and lists two out of order`() {
        assertEquals(12, towardsAngel.onItsWayTo(angel, at("19:36:30"))!!.stopsAway)
        assertEquals(11, towardsAngel.onItsWayTo(angel, at("19:36:40"))!!.stopsAway)
    }

    @Test
    fun `a bus that turns round before the user's stop is that many stops away too`() {
        val turning = calls("vehicle-arrivals-73-turning").onItsWayTo("490012837K", at("19:37:00"))!!
        assertEquals(20, turning.stopsAway)
    }

    @Test
    fun `it moves from the stop that it left to its next one`() {
        // Expected at one stop at 19:36:33 and at the next, 148 metres on, at 19:39:19.
        val onItsWay = towardsAngel.copy(readAt = at("19:37:30"))
        assertEquals(148.0, onItsWay.metresTo(tottenhamCourtRoad, at("19:36:34")), 3.0)
        assertEquals(74.0, onItsWay.metresTo(tottenhamCourtRoad, at("19:37:56")), 3.0)
        assertEquals(0.0, onItsWay.metresTo(tottenhamCourtRoad, at("19:39:19") - 1.seconds), 3.0)
    }

    @Test
    fun `once TfL has dropped the stop that it left, it is as far from the next one as a bus runs in the time left`() {
        val next = towardsAngel.copy(expectedAt = towardsAngel.expectedAt - "490000235V", readAt = at("19:38:30"))
        assertEquals(90.0, next.metresTo(tottenhamCourtRoad, at("19:38:49")), 1.0)
    }

    @Test
    fun `there is none once it has passed the user's stop, without a call, or when the answer is old`() {
        val lastSeen = towardsAngel.copy(readAt = at("19:57:00"))
        assertNotNull(lastSeen.onItsWayTo(angel, at("19:57:00")))
        assertNull(lastSeen.onItsWayTo(angel, at("19:57:02")))
        assertNull(towardsAngel.copy(expectedAt = emptyMap()).onItsWayTo(angel, readAt))
        assertNotNull(towardsAngel.onItsWayTo(angel, readAt + 150.seconds))
        assertNull(towardsAngel.onItsWayTo(angel, readAt + 151.seconds))
    }

    @Test
    fun `only a live bus with a known vehicle that has not dropped is awaited`() {
        val journey = journeyLeavingIn(6.minutes)
        fun awaited(session: AlarmSession?) = journey.copy(tracked = session).awaitedBus
        val session = alarmDueIn(6.minutes)

        assertEquals(AwaitedBus("LTZ1505", "490000129D"), awaited(session))
        val sounded = awaited(session.tick(session.leaveAt))
        assertEquals("while the user walks to it", AwaitedBus("LTZ1505", "490000129D"), sounded)
        assertNull(awaited(null))
        assertNull(awaited(droppedAlarmDueIn(6.minutes)))
        assertNull(awaited(session.copy(mode = TransportMode.TUBE)))
        val unknown = session.followed.copy(departure = session.followed.departure.copy(vehicleId = null))
        assertNull(awaited(session.copy(followed = unknown)))
        assertNull(journey.copy(tracked = session, noWay = true).awaitedBus)
    }
}
