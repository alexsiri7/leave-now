package net.interstellarai.leavenow.journey

import android.app.Application
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import net.interstellarai.leavenow.alarm.FollowedJourney
import net.interstellarai.leavenow.alarm.Found
import net.interstellarai.leavenow.alarm.alarmDueIn
import net.interstellarai.leavenow.alarm.alarmStart
import net.interstellarai.leavenow.alarm.alarmStore
import net.interstellarai.leavenow.alarm.journeyLeavingIn
import net.interstellarai.leavenow.alarm.journeyStore
import net.interstellarai.leavenow.alarm.withGoal
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.stops.SavedStop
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
    private var journeysFor: (Url) -> String = { journeysToLeaveFor(planned) }
    private var arrivals = "[]"
    private val planned by lazy { followed.leaveAt + plannedLater }
    private var plannedLater = Duration.ZERO
    private var hold: CompletableDeferred<Unit>? = null
    private var fails: (Url) -> Boolean = { false }
    private val TestScope.now get() = alarmStart + currentTime.milliseconds
    private val followed = journeyLeavingIn(40.minutes).withGoal()
        .run { copy(rides = listOf(rides.single().copy(lineId = "73"))) }

    private fun statuses(lines: List<String>) = lines.joinToString(prefix = "[", postfix = "]") {
        """{"id": "$it", "lineStatuses": [{"statusSeverity": ${if (it in suspended) 2 else 10},
            "statusSeverityDescription": "Suspended"}]}"""
    }

    private fun TestScope.alarmsWithChecks(): Alarms {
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
        val alarms = Alarms(alarmStore(folder.root), journeyStore(folder.root), { true }, { now })
        backgroundScope.launch { keepChecking(alarms, checker::check) { now } }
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
        assertEquals(List(4) { listOf("Departing", "20261222", "0758") }, asked.map { it.time() })
        assertTrue(asked.all { "51.497500,-0.104000" in it.segments && "51.514000,-0.139000" in it.segments })
        assertEquals(4, asked.map { it.parameters["mode"] }.distinct().size)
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
        assertEquals(List(4) { listOf("Arriving", "20261222", "0830") }, asked.map { it.time() })

        requests.clear()
        suspended = setOf("73")
        wait(5.minutes)
        assertEquals(List(4) { listOf(null, null, null) }, asked.drop(4).map { it.time() })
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
        journeysFor = { journeysToLeaveFor(planned, "victoria", "tube") }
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
        journeysFor = { journeysToLeaveFor(planned, "14") }
        suspended = setOf("73")
        val alarms = alarmsWithChecks()
        alarms.start(followed)
        wait(1.minutes)

        assertEquals(listOf("14"), alarms.journey.takenLines)
        assertEquals(Cause(Cause.Kind.Stopped, "73", "Suspended"), alarms.journey.change?.cause)
    }

    @Test
    fun `a suspended line that TfL plans only for as soon as possible is not taken`() = runTest {
        journeysFor = { if (it.parameters["timeIs"] == null) journeysToLeaveFor(planned, "14") else journeysToLeaveFor(planned) }
        suspended = setOf("73", "14")
        val alarms = alarmsWithChecks()
        alarms.start(followed.withGoal(arriveBy = followed.arrivesAt))
        wait(1.minutes)

        assertTrue(alarms.journey.noWay)
    }

    @Test
    fun `with a time to leave at still ahead, the other ways are for that time`() = runTest {
        journeysFor = { journeysToLeaveFor(planned, "14") }
        val chosen = ChosenTime(ChosenTime.Kind.LeaveAt, (followed.leaveAt - 10.minutes).toLondonTime())
        val alarms = alarmsWithChecks()
        alarms.start(followed.copy(goal = followed.goal!!.copy(chosen = chosen)))
        wait(1.minutes)

        assertEquals(List(4) { listOf("Departing", "20261222", "0750") }, asked.drop(4).map { it.time() })
    }

    @Test
    fun `the exact walk to a saved stop counts in a check too`() = runTest {
        journeysFor = { journeysToLeaveFor(planned, atStop = true) }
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

    /** 2 kilometres north of where [followed] starts. */
    private val elsewhere = Coordinates(51.5155, -0.104)
    private var here: LocationResult = LocationResult.Found(elsewhere)
    private var readings = 0
    private val askedFromElsewhere get() = asked.filter { "51.515500,-0.104000" in it.segments }
    private val muchLater = journeyLeavingIn(300.minutes).withGoal().copy(rides = followed.rides)

    /** One check asks for journeys by each of the 4 sets of modes. */
    private val checks get() = requests.filter { "/Journey/" in it.second.encodedPath }.map { it.first }.distinct()

    private suspend fun TestScope.openApp(alarms: Alarms) = noteWhereUserIs(alarms, { here.also { readings++ } }) { now }

    @Test
    fun `opened elsewhere, it is checked from there at once, however far ahead, and then as usual`() = runTest {
        plannedLater = 280.minutes
        val alarms = alarmsWithChecks()
        alarms.start(muchLater)
        wait(1.minutes)
        assertEquals("not due", emptyList<Url>(), asked)

        openApp(alarms)
        wait(2.seconds)
        assertEquals(4, askedFromElsewhere.size)
        assertEquals(elsewhere, alarms.journey.goal?.start)
        assertEquals(planned, alarms.journey.leaveAt)
        assertNull(alarms.journey.moved)

        // From then until 2 hours before the new time to leave, which is 320 minutes after the start.
        wait(198.minutes)
        assertEquals(4, asked.size)
        wait(2.minutes)
        assertEquals(8, askedFromElsewhere.size)
        assertEquals(1, readings)
    }

    @Test
    fun `a check from elsewhere that fails keeps the start and the plan, and is made again without a reading`() = runTest {
        plannedLater = 280.minutes
        val alarms = alarmsWithChecks()
        alarms.start(muchLater)
        wait(1.minutes)
        val before = alarms.journey
        fails = { true }
        openApp(alarms)
        wait(21.minutes)

        assertEquals(3, checks.size)
        assertEquals(listOf(10.minutes, 10.minutes), checks.zipWithNext { a, b -> (b - a).seconds })
        assertEquals(asked, askedFromElsewhere)
        assertEquals(before.goal, alarms.journey.goal)
        assertEquals(before.leaveAt, alarms.journey.leaveAt)
        assertEquals(alarmStart, alarms.journey.staleSince(now))

        fails = { false }
        wait(10.minutes)
        assertEquals(elsewhere, alarms.journey.goal?.start)
        assertEquals(planned, alarms.journey.leaveAt)
        assertEquals(1, readings)
    }

    @Test
    fun `with no way from elsewhere it goes on checking, however far ahead`() = runTest {
        journeysFor = { """{"journeys": []}""" }
        val alarms = alarmsWithChecks()
        alarms.start(muchLater)
        openApp(alarms)
        wait(21.minutes)

        assertTrue(alarms.journey.noWay)
        assertEquals(elsewhere, alarms.journey.goal?.start)
        assertEquals(listOf(0L, 600L, 1200L), checks)
    }

    @Test
    fun `a check under way from the old start gives way to one from elsewhere`() = runTest {
        val alarms = alarmsWithChecks()
        val fromOldStart = CompletableDeferred<Unit>().also { hold = it }
        alarms.start(followed)
        wait(1.seconds)
        assertEquals("under way", 4, asked.size)

        hold = null
        plannedLater = 20.minutes
        openApp(alarms)
        wait(2.seconds)
        assertEquals("without waiting for the old one", elsewhere, alarms.journey.goal?.start)
        fromOldStart.complete(Unit)
        wait(2.seconds)
        assertEquals(elsewhere, alarms.journey.goal?.start)
        assertEquals(planned, alarms.journey.leaveAt)
        assertEquals(4, askedFromElsewhere.size)
        assertEquals(8, asked.size)
    }

    @Test
    fun `an answer for the old start that comes as the user turns out to have moved changes nothing`() = runTest {
        val alarms = Alarms(alarmStore(folder.root), journeyStore(folder.root), { true }, { now })
        alarms.start(followed)
        val checkedFrom = mutableListOf<Coordinates?>()
        backgroundScope.launch {
            keepChecking(alarms, { journey ->
                checkedFrom += journey.goal?.start
                // Without giving [keepChecking] a chance to cancel this check.
                if (checkedFrom.size == 1) alarms.changeJourney(journey.startedAt) { it.openedAt(elsewhere, now) }
                Found(way = null, Cause(Cause.Kind.NotPlanned, "73"), emptyList())
            }) { now }
        }
        runCurrent()
        assertEquals(listOf(followed.goal?.start, elsewhere), checkedFrom)
        assertEquals(elsewhere, alarms.journey.goal?.start)
    }

    @Test
    fun `the live bus that was followed from the old start gives way to the next one that can be reached`() = runTest {
        fun bus(vehicle: String, at: Instant) = """{"lineId": "73", "lineName": "73", "naptanId": "STOP",
            "vehicleId": "$vehicle", "towards": "END", "destinationName": "END", "expectedArrival": "$at"}"""
        val first = alarmDueIn(10.minutes)
        val next = alarmStart + 24.minutes
        arrivals = listOf(bus("LTZ1505", first.followed.departure.time), bus("next", next)).toString()
        val alarms = alarmsWithChecks()
        // The stop is 4 minutes away from the old start, and 20 from the new one.
        journeysFor = { url ->
            if ("51.515500,-0.104000" in url.segments) {
                journeysToLeaveFor(next - 5.minutes, walkMinutes = 20)
            } else {
                journeysToLeaveFor(alarmStart + 10.minutes)
            }
        }
        val followedLive = journeyLeavingIn(10.minutes).withGoal()
            .copy(rides = followed.rides, tracked = first.copy(naptanId = "STOP"))
        alarms.start(followedLive)
        wait(2.seconds)
        assertEquals("LTZ1505", alarms.journey.tracked?.followed?.departure?.vehicleId)

        openApp(alarms)
        wait(2.seconds)
        assertFalse(alarms.journey.noWay)
        assertEquals("next", alarms.journey.tracked?.followed?.departure?.vehicleId)
        assertEquals(next - 21.minutes, alarms.journey.leaveAt)
    }

    @Test
    fun `the location is read only for a journey from the current location whose alarm has yet to sound`() = runTest {
        val alarms = alarmsWithChecks()
        openApp(alarms)
        alarms.start(alarmDueIn(40.minutes))
        openApp(alarms)
        alarms.start(followed.copy(goal = followed.goal!!.copy(startName = "Home")))
        openApp(alarms)
        alarms.start(followed)
        wait(37.minutes)
        alarms.tick()
        assertTrue(alarms.journey.isSounding)
        openApp(alarms)
        assertEquals(0, readings)
    }

    @Test
    fun `without a location it is checked from where it was planned`() = runTest {
        val alarms = alarmsWithChecks()
        alarms.start(followed)
        wait(1.minutes)
        val before = alarms.journey
        for (none in listOf(LocationResult.Refused, LocationResult.Unavailable)) {
            here = none
            openApp(alarms)
            assertEquals(before, alarms.journey)
        }
        assertEquals(2, readings)
    }
}
