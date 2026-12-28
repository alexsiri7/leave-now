package net.interstellarai.leavenow.journey

import android.app.Application
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.interstellarai.leavenow.alarm.Alarms
import net.interstellarai.leavenow.alarm.Cause
import net.interstellarai.leavenow.alarm.Change
import net.interstellarai.leavenow.alarm.FollowedJourney
import net.interstellarai.leavenow.alarm.alarmStart
import net.interstellarai.leavenow.alarm.alarmStore
import net.interstellarai.leavenow.alarm.journeyLeavingIn
import net.interstellarai.leavenow.alarm.journeyStore
import net.interstellarai.leavenow.alarm.withGoal
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.stops.SavedStop
import net.interstellarai.leavenow.storage.testCipher
import net.interstellarai.leavenow.tfl.ChosenTime
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.respondJson
import net.interstellarai.leavenow.tfl.toLondonTime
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
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** From 07:20, with a journey by the 73 to leave for at 08:00. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class JourneyCheckerTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val requests = mutableListOf<Pair<Long, Url>>()
    private val asked get() = requests.map { it.second }.filter { "/Journey/" in it.encodedPath }
    private var suspended = emptySet<String>()
    private var savedStops = emptyList<SavedStop>()
    private var journeysFor: (Url) -> String = { journeys(planned) }
    private var arrivals = "[]"
    private val planned by lazy { followed.leaveAt + plannedLater }
    private var plannedLater = Duration.ZERO
    private var hold: CompletableDeferred<Unit>? = null
    private val moved = MutableStateFlow<Moved?>(null)
    private var fails: (Url) -> Boolean = { false }
    private val TestScope.now get() = alarmStart + currentTime.milliseconds
    private val followed = journeyLeavingIn(40.minutes).withGoal()
        .run { copy(rides = listOf(rides.single().copy(lineId = "73"))) }

    /** A walk of 4 minutes at the user's pace, unless TfL starts [atStop], and by default the bus that [followed] is for. */
    private fun journeys(leaveAt: Instant, line: String = "73", mode: String = "bus", atStop: Boolean = false): String {
        val departs = (leaveAt + 5.minutes).toLondonTime()
        val arrives = departs.plusMinutes(25)
        val start = departs.minusMinutes(7)
        fun point(id: String) = """{"commonName": "$id", "naptanId": "$id", "individualStopId": "$id"}"""
        val walk = """{"mode": {"id": "walking"}, "instruction": {"summary": "Walk"}, "distance": ${240 * 1.75},
             "departureTime": "$start", "arrivalTime": "$departs",
             "departurePoint": ${point("HERE")}, "arrivalPoint": ${point("STOP")}},""".takeUnless { atStop }.orEmpty()
        return """{"journeys": [{"startDateTime": "$start", "arrivalDateTime": "$arrives", "legs": [$walk
            {"mode": {"id": "$mode"}, "instruction": {"summary": "$line"},
             "routeOptions": [{"lineIdentifier": {"id": "$line", "name": "$line"}}],
             "departureTime": "$departs", "arrivalTime": "$arrives",
             "departurePoint": ${point("STOP")}, "arrivalPoint": ${point("END")}}]}]}"""
    }

    private fun statuses(lines: List<String>) = lines.joinToString(prefix = "[", postfix = "]") {
        """{"id": "$it", "lineStatuses": [{"statusSeverity": ${if (it in suspended) 2 else 10},
            "statusSeverityDescription": "Suspended"}]}"""
    }

    private fun TestScope.alarmsWithChecks(
        alarms: Alarms = Alarms(alarmStore(folder.root), journeyStore(folder.root), { true }, { now }),
    ): Alarms {
        val engine = MockEngine(
            MockEngineConfig().apply {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler { request ->
                    val url = request.url
                    requests += currentTime / 1000 to url
                    hold?.await()
                    when {
                        fails(url) -> respondError(HttpStatusCode.ServiceUnavailable)
                        "/Journey/" in url.encodedPath -> respondJson(journeysFor(url))
                        "/Status" in url.encodedPath -> respondJson(statuses(url.segments[1].split(",")))
                        "/Route/" in url.encodedPath -> respondJson(
                            """{"stopPointSequences": [],
                                "orderedLineRoutes": [{"name": "There", "naptanIds": ["STOP", "END"]}]}""",
                        )
                        else -> respondJson(arrivals)
                    }
                }
            },
        )
        val checker = JourneyChecker(TflClient(engine), flowOf(briskSettings), { savedStops }, { now })
        backgroundScope.launch { keepChecking(alarms, checker::check, moved) { now } }
        return alarms
    }

    private fun TestScope.wait(time: Duration) {
        advanceTimeBy(time)
        runCurrent()
    }

    private val Alarms.journey get() = current.value as FollowedJourney

    private fun Url.time() = listOf("timeIs", "date", "time").map { parameters[it] }

    @Test
    fun `it asks for the followed way at its own start, with its lines and its stop, and again every 5 minutes`() = runTest {
        val alarms = alarmsWithChecks()
        alarms.start(followed)
        wait(1.minutes)

        // Two minutes before the user has to leave, as TfL planned it.
        assertEquals(List(3) { listOf("Departing", "20261222", "0758") }, asked.map { it.time() })
        assertTrue(asked.all { "51.497500,-0.104000" in it.segments && "51.514000,-0.139000" in it.segments })
        assertEquals(3, asked.map { it.parameters["mode"] }.distinct().size)
        val others = requests.map { it.second.encodedPath }.filterNot { "/Journey/" in it }
        assertEquals(listOf("/Line/73/Status", "/StopPoint/STOP/Arrivals"), others)
        assertEquals(followed.leaveAt, alarms.journey.leaveAt)
        assertFalse(alarms.journey.noWay)

        wait(10.minutes)
        assertEquals(listOf(0L, 300L, 600L), requests.map { it.first }.distinct())
    }

    @Test
    fun `to arrive by a time it asks for that, and for now only when no way is in time`() = runTest {
        val alarms = alarmsWithChecks()
        alarms.start(followed.withGoal(arriveBy = followed.arrivesAt))
        wait(1.minutes)
        assertEquals(List(3) { listOf("Arriving", "20261222", "0830") }, asked.map { it.time() })

        requests.clear()
        suspended = setOf("73")
        wait(5.minutes)
        assertEquals(List(3) { listOf(null, null, null) }, asked.drop(3).map { it.time() })
        assertTrue(alarms.journey.noWay)
    }

    @Test
    fun `No network, or a part of it, keeps the plan and tells its age, until a check succeeds`() = runTest {
        val alarms = alarmsWithChecks()
        alarms.start(followed)
        wait(1.minutes)
        val before = alarms.journey

        // The others would say that nothing goes there any more.
        suspended = setOf("73")
        fails = { "/Journey/" in it.encodedPath && it.parameters["mode"] == "bus,walking" }
        wait(11.minutes)
        assertEquals(before.copy(triedAt = alarmStart + 10.minutes), alarms.journey)
        assertEquals(12.minutes, now - alarms.journey.staleSince(now)!!)

        fails = { false }
        suspended = emptySet()
        wait(4.minutes)
        assertNull(alarms.journey.staleSince(now))
    }

    @Test
    fun `a train is followed live, by where the trains of its line call`() = runTest {
        journeysFor = { journeys(planned, "victoria", "tube") }
        fun train(vehicle: String, to: String, time: Instant) = """{"lineId": "victoria", "lineName": "Victoria",
            "naptanId": "STOP", "vehicleId": "$vehicle", "towards": "$to", "destinationNaptanId": "$to",
            "expectedArrival": "$time"}"""
        // TfL plans the one 5 minutes after the time to leave.
        val trains = listOf(train("1", "ELSEWHERE", planned + 5.minutes), train("2", "END", planned + 8.minutes))
        arrivals = trains.toString()
        val alarms = alarmsWithChecks()
        alarms.start(followed.copy(rides = listOf(FollowedJourney.Ride("victoria", TransportMode.TUBE, "victoria"))))
        wait(1.minutes)

        assertEquals("2", alarms.journey.tracked?.followed?.departure?.vehicleId)
        // With the walk of 4 minutes, a minute and a half into the station and a minute of buffer.
        assertEquals(planned + 8.minutes - 390.seconds, alarms.journey.leaveAt)
    }

    @Test
    fun `a followed line that is suspended is reported so, also once TfL plans without it`() = runTest {
        journeysFor = { journeys(planned, "14") }
        suspended = setOf("73")
        val alarms = alarmsWithChecks()
        alarms.start(followed)
        wait(1.minutes)

        assertEquals(listOf("14"), alarms.journey.takenLines)
        assertEquals(Cause(Cause.Kind.Stopped, "73", "Suspended"), alarms.journey.change?.cause)
    }

    @Test
    fun `a suspended followed line is still reported when no way leaves within two hours`() = runTest {
        journeysFor = { """{"journeys": []}""" }
        suspended = setOf("73")
        val alarms = alarmsWithChecks()
        alarms.start(followed)
        wait(1.minutes)

        assertTrue(alarms.journey.noWay)
        assertEquals(Cause(Cause.Kind.Stopped, "73", "Suspended"), alarms.journey.change?.cause)

        journeysFor = { journeys(planned + 150.minutes, "14") }
        wait(5.minutes)
        assertEquals(listOf("14"), alarms.journey.takenLines)
        assertEquals(Change.Kind.TakeOther, alarms.journey.change?.kind)
        assertEquals(Cause(Cause.Kind.Stopped, "73", "Suspended"), alarms.journey.change?.cause)
    }

    @Test
    fun `a suspended line that TfL plans only for as soon as possible is not taken`() = runTest {
        journeysFor = { if (it.parameters["timeIs"] == null) journeys(planned, "14") else journeys(planned) }
        suspended = setOf("73", "14")
        val alarms = alarmsWithChecks()
        alarms.start(followed.withGoal(arriveBy = followed.arrivesAt))
        wait(1.minutes)

        assertTrue(alarms.journey.noWay)
    }

    @Test
    fun `with a time to leave at still ahead, the other ways are for that time`() = runTest {
        journeysFor = { journeys(planned, "14") }
        val chosen = ChosenTime(ChosenTime.Kind.LeaveAt, (followed.leaveAt - 10.minutes).toLondonTime())
        val alarms = alarmsWithChecks()
        alarms.start(followed.copy(goal = followed.goal!!.copy(chosen = chosen)))
        wait(1.minutes)

        assertEquals(List(3) { listOf("Departing", "20261222", "0750") }, asked.drop(3).map { it.time() })
    }

    @Test
    fun `the exact walk to a saved stop counts in a check too`() = runTest {
        journeysFor = { journeys(planned, atStop = true) }
        savedStops = listOf(SavedStop("STOP", "Stop", 51.4975, -0.104, TransportMode.BUS, exactWalkSeconds = 600, 0))
        val alarms = alarmsWithChecks()
        alarms.start(followed)
        wait(1.minutes)

        assertEquals(600, alarms.journey.walkSeconds)
        assertEquals(planned + 5.minutes - 660.seconds, alarms.journey.leaveAt)
    }

    @Test
    fun `Following ends, and with it the requests with the position of the destination, also one under way`() = runTest {
        val alarms = alarmsWithChecks()
        alarms.start(followed)
        wait(1.minutes)
        hold = CompletableDeferred()
        wait(4.minutes + 5.seconds)
        val sent = requests.size
        assertEquals("under way", 300L, requests.last().first)

        alarms.end()
        runCurrent()
        hold!!.complete(Unit)
        wait(60.minutes)
        assertEquals(sent, requests.size)
    }

    private val there = Coordinates(51.5155, -0.104)
    private val fromThere get() = asked.filter { "51.515500,-0.104000" in it.segments }

    private suspend fun moveThere(alarms: Alarms) =
        findWhetherMoved(alarms, { LocationResult.Found(there) }, moved)

    @Test
    fun `Moved since`() = runTest {
        for (hours in listOf(1, 5)) {
            requests.clear()
            suspended = if (hours == 5) setOf("73") else emptySet()
            val alarms = alarmsWithChecks()
            val leaves = alarmStart + 60.minutes * hours + 3.minutes
            journeysFor = { journeys(if ("51.515500,-0.104000" in it.segments) leaves - 20.minutes else leaves) }
            val journey = journeyLeavingIn(leaves - now, now).withGoal().run { copy(rides = followed.rides) }
            alarms.start(journey)
            wait(1.minutes)
            requests.clear()

            moveThere(alarms)
            wait(5.seconds)
            assertEquals(3, fromThere.size)
            assertEquals(leaves - 20.minutes, alarms.journey.leaveAt)
            assertEquals(there, alarms.journey.goal?.start)
            assertEquals(leaves - 23.minutes, alarms.journey.soundsAt)
            assertEquals(listOf("73"), alarms.journey.takenLines)
            if (hours == 5) {
                assertTrue(requests.none { "/Status" in it.second.encodedPath })
                requests.clear()
                wait(30.minutes)
                assertTrue(requests.isEmpty())
            }
            alarms.end()
            runCurrent()
        }
    }

    @Test
    fun `an early check that finds no way goes on checking every ten minutes`() = runTest {
        suspended = setOf("victoria")
        val alarms = alarmsWithChecks()
        val startAt = now
        val leaves = startAt + 300.minutes
        val fromNew = startAt + 110.minutes
        journeysFor = {
            if ("51.515500,-0.104000" in it.segments) journeys(fromNew, "victoria", "tube")
            else journeys(leaves)
        }
        alarms.start(journeyLeavingIn(leaves - now, now).withGoal().run { copy(rides = followed.rides) })
        wait(1.minutes)

        moveThere(alarms)
        wait(5.seconds)
        assertTrue(alarms.journey.noWay)
        assertEquals(Change.Kind.NoWay, alarms.journey.change?.kind)
        requests.clear()

        wait(9.minutes)
        assertTrue(requests.isEmpty())

        wait(1.minutes)
        assertTrue(alarms.journey.noWay)
        assertEquals(6, fromThere.size)

        suspended = emptySet()
        wait(10.minutes)
        assertFalse(alarms.journey.noWay)
        assertEquals(listOf("victoria"), alarms.journey.takenLines)
        // With the walk of 4 minutes, 90 seconds into the station and a minute of buffer.
        assertEquals(fromNew - 90.seconds, alarms.journey.leaveAt)
    }

    @Test
    fun `a failed check from the new position keeps the plan, tells its age, and is retried`() = runTest {
        val alarms = alarmsWithChecks()
        plannedLater = 200.minutes
        alarms.start(followed.copy(leaveAt = planned, alarmAt = planned - 3.minutes))
        wait(1.minutes)
        assertEquals(0, requests.size)

        fails = { true }
        moveThere(alarms)
        wait(5.seconds)
        assertEquals(planned, alarms.journey.leaveAt)
        assertEquals(followed.goal!!.start, alarms.journey.goal?.start)
        assertTrue(alarms.journey.lastCheckFailed)
        assertEquals(alarmStart, alarms.journey.staleSince(now))
        assertEquals(3, fromThere.size)

        fails = { false }
        requests.clear()
        wait(9.minutes)
        assertEquals(0, requests.size)

        wait(1.minutes)
        assertEquals(3, fromThere.size)
        assertEquals(there, alarms.journey.goal?.start)
        assertNull(alarms.journey.staleSince(now))
    }

    @Test
    fun `an early move into the last two hours reads line statuses`() = runTest {
        suspended = setOf("victoria")
        val alarms = alarmsWithChecks()
        val leaves = alarmStart + 130.minutes
        journeysFor = { url ->
            if ("51.515500,-0.104000" in url.segments) {
                if (url.parameters["timeIs"] == null) journeys(leaves - 35.minutes, "14")
                else journeys(leaves - 30.minutes, "victoria", "tube")
            } else {
                journeys(leaves)
            }
        }
        alarms.start(journeyLeavingIn(leaves - now, now).withGoal().run { copy(rides = followed.rides) })
        wait(1.minutes)

        moveThere(alarms)
        wait(5.seconds)
        assertEquals(listOf("14"), alarms.journey.takenLines)
        assertEquals(leaves - 35.minutes, alarms.journey.leaveAt)
        assertTrue(requests.any { "/Status" in it.second.encodedPath })
    }

    @Test
    fun `an early move just before the two-hour window still reads statuses at two hours before leaving`() = runTest {
        val alarms = alarmsWithChecks()
        val leaves = alarmStart + 125.minutes
        journeysFor = { journeys(leaves) }
        alarms.start(journeyLeavingIn(leaves - now, now).withGoal().run { copy(rides = followed.rides) })
        wait(1.minutes)
        assertTrue(requests.isEmpty())

        moveThere(alarms)
        wait(5.seconds)
        assertEquals(there, alarms.journey.goal?.start)
        assertTrue(requests.none { "/Status" in it.second.encodedPath })

        wait(4.minutes)
        val firstStatus = requests.firstOrNull { "/Status" in it.second.encodedPath }?.first
        assertEquals(300L, firstStatus)
    }

    @Test
    fun `opening the app before the stored journey is restored still checks from the new position`() = runTest {
        val cipher = testCipher()
        val first = Alarms(alarmStore(folder.root, cipher), journeyStore(folder.root, cipher), { true }, { now })
        assertTrue(first.start(followed))
        val restored = alarmsWithChecks(
            Alarms(alarmStore(folder.root, cipher), journeyStore(folder.root, cipher), { true }, { now }),
        )
        backgroundScope.launch { moveThere(restored) }
        runCurrent()
        assertNull(restored.current.value)
        assertTrue(requests.isEmpty())

        restored.restore()
        wait(5.seconds)
        assertEquals(3, fromThere.size)
        assertEquals(there, restored.journey.goal?.start)
    }

    @Test
    fun `returning near the start drops a pending new position`() = runTest {
        val alarms = alarmsWithChecks()
        plannedLater = 200.minutes
        alarms.start(followed.copy(leaveAt = planned, alarmAt = planned - 3.minutes))
        wait(1.minutes)

        fails = { true }
        moveThere(alarms)
        wait(5.seconds)
        assertEquals(3, fromThere.size)
        assertEquals(followed.goal!!.start, alarms.journey.goal?.start)

        findWhetherMoved(alarms, { LocationResult.Found(followed.goal.start) }, moved)
        fails = { false }
        requests.clear()
        wait(10.minutes)
        assertTrue(fromThere.isEmpty())
        assertEquals(3, asked.size)
        assertTrue(asked.all { "51.497500,-0.104000" in it.segments })
    }

    @Test
    fun `a check from the old start under way at the move does not count`() = runTest {
        journeysFor = { journeys(if ("51.515500,-0.104000" in it.segments) planned - 10.minutes else planned + 5.minutes) }
        val alarms = alarmsWithChecks()
        hold = CompletableDeferred()
        alarms.start(followed)
        wait(1.seconds)
        assertTrue(asked.isNotEmpty() && fromThere.isEmpty())

        moveThere(alarms)
        runCurrent()
        assertEquals(3, fromThere.size)
        hold!!.complete(Unit)
        wait(5.seconds)
        assertEquals(planned - 10.minutes, alarms.journey.leaveAt)
        assertEquals(Change.Kind.LeaveEarlier, alarms.journey.change?.kind)
        assertEquals(planned, alarms.journey.change?.leaveAtBefore)

        requests.clear()
        wait(5.minutes)
        assertEquals(3, asked.size)
        assertEquals(3, fromThere.size)
    }

    @Test
    fun `the live departure from the old start is let go`() = runTest {
        fun bus(vehicle: String, time: Instant) =
            """{"lineId": "73", "lineName": "73", "naptanId": "STOP", "vehicleId": "$vehicle",
            "towards": "END", "destinationNaptanId": "END", "expectedArrival": "$time"}"""
        arrivals = listOf(bus("A", planned + 6.minutes), bus("B", planned + 26.minutes)).toString()
        journeysFor = { journeys(if ("51.515500,-0.104000" in it.segments) planned + 20.minutes else planned) }
        val alarms = alarmsWithChecks()
        alarms.start(followed)
        wait(1.minutes)
        assertEquals("A", alarms.journey.tracked?.followed?.departure?.vehicleId)

        moveThere(alarms)
        wait(5.seconds)
        assertEquals("B", alarms.journey.tracked?.followed?.departure?.vehicleId)
        assertEquals(planned + 21.minutes, alarms.journey.leaveAt)
    }

    @Test
    fun `nothing is sent from the time to leave`() = runTest {
        val alarms = alarmsWithChecks()
        alarms.start(followed)
        wait(60.minutes)
        assertEquals((0L..<40 * 60L step 300).toList(), requests.map { it.first }.distinct())
    }

    @Test
    fun `a check that is still under way at the time to leave asks for nothing more`() = runTest {
        val alarms = alarmsWithChecks()
        // So that a check begins just before.
        plannedLater = 10.seconds
        alarms.start(followed.copy(leaveAt = planned))
        wait(39.minutes)
        hold = CompletableDeferred()
        wait(1.minutes + 11.seconds)
        val sent = requests.size
        assertEquals("under way", 2400L, requests.last().first)
        hold!!.complete(Unit)
        wait(1.minutes)
        assertEquals(sent, requests.size)
    }
}
