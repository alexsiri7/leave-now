package net.interstellarai.leavenow.alarm

import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import net.interstellarai.leavenow.alarm.AlarmSession.Sighting
import net.interstellarai.leavenow.alarm.AlarmSession.State
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.Departure.Status
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.fixture
import net.interstellarai.leavenow.tfl.respondJson
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Later answers are mostly made by moving or removing departures in a recorded one. */
class AlarmSessionTest {
    private val stop = "490000129D"

    private fun at(time: String) = Instant.parse("2026-12-22T${time}Z")

    private fun recorded(name: String, mode: TransportMode): List<Departure> = runBlocking {
        TflClient(MockEngine { respondJson(fixture(name)) }).departures(stop, mode)
            // Not stored with an alarm, nor used by one.
            .map { it.copy(lineIds = emptyList()) }
    }

    private fun List<Departure>.later(by: Duration) = map { it.copy(time = it.time + by) }

    private fun List<Departure>.replacing(old: Departure, new: Departure) = map { if (it == old) new else it }

    private fun follow(departure: Departure, mode: TransportMode, now: Instant, walk: Int = 0, buffer: Int = 0) =
        AlarmSession(now, stop, mode, Sighting(departure, now), walk, buffer)

    private val buses = recorded("arrivals-bus", TransportMode.BUS)
    private val bus = buses.single { it.vehicleId == "LTZ1505" }
    private val nextBus = buses.single { it.vehicleId == "LTZ1484" }
    private val withoutBus = buses - bus
    private val sixMinutesBefore = bus.time - 6.minutes

    private fun followBus(now: Instant = sixMinutesBefore) = follow(bus, TransportMode.BUS, now)

    private fun droppedBus(departures: List<Departure> = withoutBus) = followBus()
        .refreshed(departures, sixMinutesBefore + 30.seconds)
        .refreshed(departures, sixMinutesBefore + 60.seconds)

    @Test
    fun `an alarm moves with a delayed bus`() {
        val now = bus.time - 11.minutes
        val session = follow(bus, TransportMode.BUS, now, walk = 240, buffer = 60)

        assertEquals(6.minutes, session.leaveIn(now))
        assertEquals(9.minutes, session.refreshed(buses.later(3.minutes), now).leaveIn(now))
    }

    @Test
    fun `the later of two trains that share the vehicle ID 000 is still followed`() {
        val trains = recorded("arrivals-tube-vehicle-000", TransportMode.TUBE)
        val train = trains.single { it.time == at("07:38:21") }
        val now = at("07:29:21")

        val session = follow(train, TransportMode.TUBE, now).refreshed(trains.later(70.seconds), now + 60.seconds)

        assertEquals(at("07:39:31"), session.followed.departure.time)
    }

    /** Two answers recorded 39 seconds apart, in which these trains were first due at the same second. */
    @Test
    fun `known vehicle IDs tell apart trains due at once`() {
        val first = recorded("arrivals-tube", TransportMode.TUBE)
        val second = recorded("line-arrivals-tube", TransportMode.TUBE)

        fun timeAfterRefresh(vehicleId: String) =
            follow(first.single { it.vehicleId == vehicleId }, TransportMode.TUBE, at("07:19:32"))
                .refreshed(second, at("07:20:11")).followed.departure.time

        assertEquals(at("07:23:22"), timeAfterRefresh("072"))
        assertEquals(at("07:22:22"), timeAfterRefresh("164"))
    }

    @Test
    fun `a DLR train without a vehicle ID is followed, and not replaced by the next when it vanishes`() {
        val trains = recorded("arrivals-dlr", TransportMode.DLR)
        val train = trains.single { it.destination == "Bank" && it.time == at("07:26:19") }
        val now = at("07:19:19")
        val session = follow(train, TransportMode.DLR, now, walk = 150, buffer = 60)

        val moved = session.refreshed(trains.later(40.seconds), now + 60.seconds)
        assertEquals(at("07:26:59"), moved.followed.departure.time)

        val dropped = session.refreshed(trains - train, now + 60.seconds).refreshed(trains - train, now + 120.seconds)
        val next = (dropped.state as State.Dropped).next?.departure
        assertEquals("Bank" to at("07:31:20"), next?.destination to next?.time)
    }

    private val tubeTrain = recorded("arrivals-tube", TransportMode.TUBE).single { it.vehicleId == "072" }

    @Test
    fun `what TfL leaves out of one answer is kept from the one before`() {
        val train = tubeTrain.copy(lines = listOf("Metropolitan", "Hammersmith & City"))
        val now = train.time - 6.minutes
        val bare = train.copy(
            lines = listOf("Metropolitan"),
            destination = null,
            platforms = emptyList(),
            vehicleId = null,
            direction = null,
        )

        val session = follow(train, TransportMode.TUBE, now).refreshed(listOf(bare), now + 30.seconds)

        assertEquals(Sighting(train, now + 30.seconds), session.followed)
    }

    @Test
    fun `a train that differs in one thing that identifies it is not followed`() {
        fun stateAfter(followed: Departure, mode: TransportMode, other: Departure) =
            follow(followed, mode, followed.time - 6.minutes)
                .refreshed(listOf(other), followed.time - 5.minutes).state

        val withoutDestination = tubeTrain.copy(destination = null)
        val others = listOf(
            tubeTrain to tubeTrain.copy(lines = listOf("Victoria")),
            tubeTrain to tubeTrain.copy(vehicleId = "164"),
            tubeTrain to tubeTrain.copy(platforms = listOf("Northbound - Platform 7")),
            tubeTrain to tubeTrain.copy(destination = "Kennington via Bank"),
            withoutDestination to withoutDestination.copy(direction = "outbound"),
        )
        for ((followed, other) in others) {
            assertEquals("$other", State.Monitoring(missed = 1), stateAfter(followed, TransportMode.TUBE, other))
        }
        assertEquals(
            State.Monitoring(missed = 1),
            stateAfter(elizabethTrain, TransportMode.ELIZABETH_LINE, elizabethTrain.copy(destination = "Shenfield")),
        )
    }

    @Test
    fun `a known vehicle ID finds a train that moved far, even with an unidentified one closer`() {
        val now = tubeTrain.time - 6.minutes
        val session = follow(tubeTrain, TransportMode.TUBE, now)
        val delayed = tubeTrain.copy(time = tubeTrain.time + 5.minutes)
        val unidentified = tubeTrain.copy(vehicleId = null)

        assertEquals(delayed, session.refreshed(listOf(delayed), now).followed.departure)
        assertEquals(delayed, session.refreshed(listOf(unidentified, delayed), now).followed.departure)
    }

    @Test
    fun `a ghost bus is dropped after two refreshes and the alarm can move to the next one`() {
        val now = sixMinutesBefore + 60.seconds
        val next = nextBus.copy(time = now + 14.minutes)
        val departures = withoutBus.replacing(nextBus, next)

        val missedOnce = followBus().refreshed(departures, sixMinutesBefore + 30.seconds)
        assertEquals(State.Monitoring(missed = 1), missedOnce.state)

        val dropped = missedOnce.refreshed(departures, now)
        assertEquals(State.Dropped(Sighting(next, now)), dropped.state)

        val moved = dropped.followNext(now)!!
        assertEquals(State.Monitoring(), moved.state)
        assertEquals(14.minutes, moved.leaveIn(now))
    }

    @Test
    fun `a dropped bus that reappears is followed again`() {
        val session = droppedBus().refreshed(buses.later(1.minutes), sixMinutesBefore + 90.seconds)

        assertEquals(State.Monitoring(), session.state)
        assertEquals(bus.time + 1.minutes, session.followed.departure.time)
    }

    @Test
    fun `a dropped bus still triggers the alarm at its last known time`() {
        val dropped = droppedBus()

        assertEquals(dropped, dropped.tick(bus.time - 1.seconds))
        val triggered = dropped.tick(bus.time)
        assertEquals(State.Triggered(dropped.state as State.Dropped), triggered.state)
        assertEquals(dropped.followNext(bus.time), triggered.followNext(bus.time))
    }

    @Test
    fun `a drop found when it is already time to leave is reported with the next bus`() {
        val now = bus.time - 390.seconds
        val next = nextBus.copy(time = now + 14.minutes)
        val departures = withoutBus.filterNot { "87" in it.lines } + next

        val session = follow(bus, TransportMode.BUS, now, walk = 360)
            .refreshed(departures, now + 10.seconds)
            .refreshed(departures, now + 40.seconds)

        assertEquals(State.Triggered(State.Dropped(Sighting(next, now + 40.seconds))), session.state)
    }

    @Test
    fun `a bus seen between two misses is not dropped`() {
        val session = followBus()
            .refreshed(withoutBus, sixMinutesBefore + 30.seconds)
            .refreshed(buses, sixMinutesBefore + 60.seconds)
            .refreshed(withoutBus, sixMinutesBefore + 90.seconds)

        assertEquals(State.Monitoring(missed = 1), session.state)
    }

    @Test
    fun `the bus offered after a drop is kept up to date`() {
        val now = sixMinutesBefore + 90.seconds
        val next = nextBus.copy(time = nextBus.time + 1.minutes)

        val session = droppedBus().refreshed(withoutBus.replacing(nextBus, next), now)

        assertEquals(State.Dropped(Sighting(next, now)), session.state)
    }

    @Test
    fun `nothing is offered when no other bus on the line is due`() {
        val dropped = droppedBus(withoutBus.filterNot { "87" in it.lines })

        assertEquals(State.Dropped(next = null), dropped.state)
        assertEquals(null, dropped.followNext(sixMinutesBefore))
    }

    @Test
    fun `a bus too close to catch is not offered`() {
        val now = bus.time - 12.minutes
        val departures = withoutBus.replacing(nextBus, nextBus.copy(time = now + 5.minutes))
        val dropped = follow(bus, TransportMode.BUS, now, walk = 360)
            .refreshed(departures, now + 30.seconds)
            .refreshed(departures, now + 60.seconds)

        assertEquals("LF67EYA", (dropped.state as State.Dropped).next?.departure?.vehicleId)
    }

    @Test
    fun `an offered bus that can no longer be caught is not followed`() {
        val dropped = droppedBus()

        assertEquals(nextBus, dropped.followNext(nextBus.time - 1.seconds)?.followed?.departure)
        assertEquals(null, dropped.followNext(nextBus.time + 1.seconds))
    }

    @Test
    fun `failed refreshes in a tunnel keep the countdown and drop nothing`() {
        val now = sixMinutesBefore + 45.seconds
        val session = followBus().refreshFailed(sixMinutesBefore + 15.seconds).refreshFailed(now)

        assertEquals(State.Monitoring(), session.state)
        assertEquals(true, session.lastRefreshFailed)
        assertEquals(5.minutes + 15.seconds, session.leaveIn(now))
        assertEquals(45.seconds, session.predictionAge(now))
        assertEquals(false, session.refreshed(buses, now).lastRefreshFailed)
    }

    @Test
    fun `a prediction that no refresh has renewed for 150 seconds is stale even if none failed`() {
        val session = followBus()

        assertEquals(false, session.isStale(sixMinutesBefore + 150.seconds))
        assertEquals(true, session.isStale(sixMinutesBefore + 151.seconds))
        assertEquals(true, session.refreshFailed(sixMinutesBefore + 1.seconds).isStale(sixMinutesBefore + 1.seconds))
    }

    @Test
    fun `a failed refresh between two misses does not reset them`() {
        val session = followBus()
            .refreshed(withoutBus, sixMinutesBefore + 30.seconds)
            .refreshFailed(sixMinutesBefore + 60.seconds)
            .refreshed(withoutBus, sixMinutesBefore + 90.seconds)

        assertEquals(State.Dropped(Sighting(nextBus, sixMinutesBefore + 90.seconds)), session.state)
    }

    @Test
    fun `a bus last seen a minute away or less is not reported as dropped`() {
        fun stateAfterTwoMisses(lastSeen: Duration) = followBus(bus.time - lastSeen)
            .refreshed(withoutBus, bus.time - 40.seconds)
            .refreshed(withoutBus, bus.time - 10.seconds).state

        assertEquals(State.Monitoring(missed = 2), stateAfterTwoMisses(lastSeen = 60.seconds))
        assertEquals(
            State.Dropped(Sighting(nextBus, bus.time - 10.seconds)),
            stateAfterTwoMisses(lastSeen = 61.seconds),
        )
    }

    private val elizabethTrains = recorded("departures-elizabeth", TransportMode.ELIZABETH_LINE)
    private val elizabethTrain = elizabethTrains.single { it.scheduledTime == at("07:27:00") }

    @Test
    fun `an Elizabeth line train is followed by its scheduled time past the old time of the next`() {
        val now = at("07:19:00")

        val session = follow(elizabethTrain, TransportMode.ELIZABETH_LINE, now)
            .refreshed(elizabethTrains.later(7.minutes), now + 30.seconds)

        assertEquals(at("07:34:31"), session.followed.departure.time)
    }

    @Test
    fun `a train delayed without an estimate counts as seen and keeps its last prediction`() {
        val now = at("07:19:00")
        val delayed = elizabethTrain.copy(time = at("07:27:00"), status = Status.NoEstimate)

        val session = follow(elizabethTrain, TransportMode.ELIZABETH_LINE, now)
            .refreshed(elizabethTrains - elizabethTrain, now + 30.seconds)
            .refreshed(elizabethTrains.replacing(elizabethTrain, delayed), now + 60.seconds)

        assertEquals(State.Monitoring(missed = 0), session.state)
        assertEquals(Sighting(elizabethTrain, now), session.followed)
    }

    @Test
    fun `a cancelled train is dropped after two refreshes`() {
        val now = at("07:19:00")
        val cancelled = elizabethTrain.copy(time = at("07:27:00"), status = Status.Cancelled)
        val departures = elizabethTrains.replacing(elizabethTrain, cancelled)

        // Too far to walk for the 07:21 to Abbey Wood, now expected at 07:24:46.
        val session = follow(elizabethTrain, TransportMode.ELIZABETH_LINE, now, walk = 360)
            .refreshed(departures, now + 30.seconds)
            .refreshed(departures, now + 60.seconds)

        val next = (session.state as State.Dropped).next?.departure
        assertEquals("Abbey Wood" to at("07:33:00"), next?.destination to next?.scheduledTime)
    }

    @Test
    fun `an alarm triggers at zero, once, and then ignores what follows`() {
        val session = followBus()
        assertEquals(session, session.tick(bus.time - 1.seconds))
        val triggered = session.tick(bus.time)
        assertEquals(State.Triggered(), triggered.state)

        assertEquals(triggered, triggered.tick(bus.time + 1.minutes))
        assertEquals(triggered, triggered.refreshed(buses.later(5.minutes), bus.time))
        assertEquals(triggered, triggered.refreshFailed(bus.time))
        assertEquals(null, triggered.followNext(bus.time))
    }

    @Test
    fun `a refresh that brings the bus too close, or fails too late, triggers the alarm`() {
        assertEquals(State.Triggered(), followBus().refreshed(buses.later(-6.minutes), sixMinutesBefore).state)
        assertEquals(State.Triggered(), followBus().refreshFailed(bus.time).state)
    }

    @Test
    fun `refreshes come faster as the time to leave nears`() {
        fun interval(leaveIn: Duration) =
            follow(bus, TransportMode.BUS, sixMinutesBefore, walk = 240, buffer = 60)
                .refreshInterval(bus.time - 5.minutes - leaveIn)

        assertEquals(120.seconds, interval(15.minutes + 1.seconds))
        assertEquals(60.seconds, interval(15.minutes))
        assertEquals(60.seconds, interval(5.minutes))
        assertEquals(30.seconds, interval(5.minutes - 1.seconds))
    }

    @Test
    fun `a session survives being stored, in every state`() {
        val monitoring = followBus().refreshFailed(sixMinutesBefore)
        // Its destination's ID is not stored.
        val storedTrain = elizabethTrain.copy(destinationNaptanId = null)
        val train = follow(storedTrain, TransportMode.ELIZABETH_LINE, at("07:19:00"), walk = 360, buffer = 60)

        val dropped = droppedBus()
        val triggered = listOf(monitoring.tick(bus.time), dropped.tick(bus.time))

        for (session in triggered + listOf(monitoring, dropped, train)) {
            assertEquals(session, Json.decodeFromString<AlarmSession>(Json.encodeToString(session)))
        }
    }
}
