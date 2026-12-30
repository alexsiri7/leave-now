package net.interstellarai.leavenow.journey

import android.app.Application
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.toJavaLocalDateTime
import net.interstellarai.leavenow.alarm.Alarms
import net.interstellarai.leavenow.alarm.Cause
import net.interstellarai.leavenow.alarm.Change
import net.interstellarai.leavenow.alarm.FollowedJourney
import net.interstellarai.leavenow.alarm.Found
import net.interstellarai.leavenow.alarm.alarmDueIn
import net.interstellarai.leavenow.alarm.alarmStart
import net.interstellarai.leavenow.alarm.alarmStore
import net.interstellarai.leavenow.alarm.droppedAlarmDueIn
import net.interstellarai.leavenow.alarm.journeyLeavingIn
import net.interstellarai.leavenow.alarm.journeyStore
import net.interstellarai.leavenow.alarm.tripStore
import net.interstellarai.leavenow.alarm.toJourney
import net.interstellarai.leavenow.alarm.withGoal
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.storage.testCipher
import net.interstellarai.leavenow.tfl.ChosenTime
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.respondJson
import net.interstellarai.leavenow.tfl.toLondonInstant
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
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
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
    private var settingsFail = false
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

    private val cipher = testCipher()

    /** As in a new process, with what an earlier one stored. */
    private fun TestScope.newAlarms() =
        Alarms(alarmStore(folder.root, cipher), journeyStore(folder.root, cipher), tripStore(folder.root, cipher), { true }, { now })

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
        val settings = flow {
            if (settingsFail) throw IOException()
            emit(briskSettings)
        }
        val checker = JourneyChecker(TflClient(engine), settings, { now })
        val alarms = newAlarms()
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
    fun `for the very journey that the user chose it asks for the time that it leaves`() = runTest {
        val alarms = alarmsWithChecks()
        alarms.start(followed.withGoal(arriveBy = followed.arrivesAt + 20.minutes).run { copy(goal = goal!!.copy(isPicked = true)) })
        wait(1.minutes)
        assertEquals(List(4) { listOf("Departing", "20261222", "0758") }, asked.map { it.time() })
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
    fun `settings that cannot be read fail a check, which keeps the plan, and checking goes on`() = runTest {
        val alarms = alarmsWithChecks()
        alarms.start(followed)
        wait(1.minutes)
        val before = alarms.journey

        settingsFail = true
        wait(5.minutes)
        assertEquals(before.copy(triedAt = alarmStart + 5.minutes), alarms.journey)

        settingsFail = false
        wait(5.minutes)
        assertNull(alarms.journey.staleSince(now))
    }

    /** Checks that answer only once [answer] completes, and then move the time to leave to [newLeaveAt]. */
    private fun TestScope.heldChecks(newLeaveAt: Instant, answer: CompletableDeferred<Unit>): Alarms {
        val alarms = newAlarms()
        backgroundScope.launch {
            keepChecking(alarms, { journey ->
                answer.await()
                Found(
                    Found.Way(journey.rides, journey.walkSeconds, newLeaveAt, journey.planned!!, tracked = null),
                    Cause(Cause.Kind.Moved, "73"),
                    emptyList(),
                )
            }) { now }
        }
        return alarms
    }

    @Test
    fun `a time to get out that the user changes during a check is kept`() = runTest {
        val answer = CompletableDeferred<Unit>()
        val alarms = heldChecks(alarmStart + 44.minutes, answer)
        alarms.start(followed)
        runCurrent()

        alarms.changeTimeToGetOut(5)
        answer.complete(Unit)
        runCurrent()

        assertEquals(8, alarms.journey.minutesToGetOut)
        assertEquals(alarmStart + 44.minutes, alarms.journey.leaveAt)
        assertEquals(alarmStart + 36.minutes, alarms.journey.soundsAt)
    }

    @Test
    fun `a sound that the user stops during a check stays stopped`() = runTest {
        val answer = CompletableDeferred<Unit>()
        val alarms = heldChecks(alarmStart + 6.minutes, answer)
        alarms.start(journeyLeavingIn(5.minutes).withGoal())
        wait(2.minutes)
        alarms.tick()
        assertTrue(alarms.journey.isSounding)

        alarms.silence()
        answer.complete(Unit)
        runCurrent()

        assertEquals(FollowedJourney.Sound.Stopped, alarms.journey.sound)
        assertEquals(alarmStart + 6.minutes, alarms.journey.leaveAt)
        alarms.tick()
        assertFalse(alarms.journey.isSounding)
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
    fun `a run in the background lasts until the check that is due has changed the journey, or ends at once`() = runTest {
        val alarms = newAlarms()
        alarms.start(followed)
        backgroundScope.launch {
            keepChecking(alarms, {
                delay(8.seconds)
                Found(way = null, Cause(Cause.Kind.NotPlanned, "73"), emptyList())
            }) { now }
        }
        awaitDueCheck(alarms) { now }
        assertEquals(8, currentTime / 1000)
        assertTrue(alarms.journey.noWay)

        awaitDueCheck(alarms) { now }
        alarms.end()
        awaitDueCheck(alarms) { now }
        assertEquals(8, currentTime / 1000)
    }

    @Test
    fun `an answer for the old start that comes as the user turns out to have moved changes nothing`() = runTest {
        val alarms = newAlarms()
        alarms.start(followed)
        val checkedFrom = mutableListOf<Coordinates?>()
        backgroundScope.launch {
            keepChecking(alarms, { journey ->
                checkedFrom += journey.fromNewStart().goal?.start
                // Without giving [keepChecking] a chance to cancel this check.
                if (checkedFrom.size == 1) alarms.changeJourney(journey.startedAt) { it.openedAt(elsewhere, now) }
                Found(way = null, Cause(Cause.Kind.NotPlanned, "73"), emptyList())
            }) { now }
        }
        runCurrent()
        assertEquals(listOf(followed.goal?.start, elsewhere), checkedFrom)
        assertEquals(elsewhere, alarms.journey.goal?.start)
    }

    private fun bus(vehicle: String, at: Instant) = """{"lineId": "73", "lineName": "73", "naptanId": "STOP",
        "vehicleId": "$vehicle", "towards": "END", "destinationName": "END", "expectedArrival": "$at"}"""

    /** TfL's answer with the buses that leave at these times. */
    private fun busesAt(times: List<Instant>, walkMinutes: Int = 4) = times.joinToString(prefix = """{"journeys": [""", postfix = "]}") {
        journeysToLeaveFor(it - 5.minutes, walkMinutes = walkMinutes).substringAfter("[").substringBeforeLast("]")
    }

    /** [followed], with its bus live at 08:05 and TfL's plan for it as given. */
    private fun followedLive(plannedAt: Instant) = alarmDueIn(40.minutes).copy(naptanId = "STOP").let {
        followed.copy(
            tracked = it,
            planned = FollowedJourney.Planned(
                plannedAt - 12.minutes, plannedAt + 25.minutes, FollowedJourney.PlannedRide(plannedAt, plannedAt),
            ),
        )
    }

    @Test
    fun `a later departure that the user picked is kept from elsewhere, also when TfL plans a sooner one`() = runTest {
        val departs = followed.leaveAt + 5.minutes
        arrivals = listOf(bus("sooner", departs - 4.minutes), bus("LTZ1505", departs)).toString()
        journeysFor = { busesAt(listOf(departs - 4.minutes, departs)) }
        val alarms = alarmsWithChecks()
        alarms.start(followedLive(plannedAt = departs))
        openApp(alarms)
        wait(2.seconds)

        assertEquals(elsewhere, alarms.journey.goal?.start)
        assertEquals("LTZ1505", alarms.journey.tracked?.followed?.departure?.vehicleId)
        assertEquals(followed.leaveAt, alarms.journey.leaveAt)
        assertNull(alarms.journey.change)
    }

    @Test
    fun `a bus that runs far behind its plan is kept from elsewhere`() = runTest {
        val departs = followed.leaveAt + 5.minutes
        arrivals = listOf(bus("LTZ1505", departs)).toString()
        journeysFor = { busesAt(listOf(departs - 12.minutes)) }
        val alarms = alarmsWithChecks()
        alarms.start(followedLive(plannedAt = departs - 12.minutes))
        openApp(alarms)
        wait(2.seconds)

        assertEquals(elsewhere, alarms.journey.goal?.start)
        assertEquals("LTZ1505", alarms.journey.tracked?.followed?.departure?.vehicleId)
        assertEquals(followed.leaveAt, alarms.journey.leaveAt)
        assertNull(alarms.journey.change)
    }

    /** With a bus at 08:05 and every [every] before and after, of which TfL plans the first 3 after the time asked for. */
    private fun plansBusesEvery(every: Duration, walkMinutes: Int) {
        journeysFor = { url ->
            val (date, time) = url.time().drop(1).map { checkNotNull(it) }
            val asked = LocalDateTime.parse(date + time, DateTimeFormatter.ofPattern("yyyyMMddHHmm")).toLondonInstant()
            val buses = (-20..20).map { followed.leaveAt + 5.minutes + every * it }
            busesAt(buses.filter { it - (walkMinutes + 3).minutes >= asked }.take(3), walkMinutes)
        }
    }

    @Test
    fun `the same bus is left for earlier when the walk from elsewhere is longer, whatever time was chosen`() = runTest {
        plansBusesEvery(30.minutes, walkMinutes = 30)
        for (chosen in listOf(null, ChosenTime(ChosenTime.Kind.LeaveAt, followed.leaveAt.toLondonTime()))) {
            val alarms = alarmsWithChecks()
            alarms.start(followed.copy(goal = followed.goal!!.copy(chosen = chosen)))
            openApp(alarms)
            wait(2.seconds)
            assertEquals(followed.leaveAt - 26.minutes, alarms.journey.leaveAt)
            assertEquals(followed.arrivesAt, alarms.journey.arrivesAt)
            assertEquals(Change.Kind.LeaveEarlier, alarms.journey.change?.kind)

            wait(6.minutes)
            assertEquals("still so in the next check", followed.leaveAt - 26.minutes, alarms.journey.leaveAt)
            alarms.end()
        }
    }

    @Test
    fun `the same bus is left for later when the walk from elsewhere is shorter`() = runTest {
        plansBusesEvery(5.minutes, walkMinutes = 4)
        val alarms = alarmsWithChecks()
        alarms.start(
            followed.copy(
                leaveAt = followed.leaveAt - 26.minutes,
                planned = followed.planned!!.copy(startsAt = followed.leaveAt - 28.minutes),
            ),
        )
        openApp(alarms)
        wait(2.seconds)
        assertEquals(followed.leaveAt, alarms.journey.leaveAt)
        assertEquals(followed.arrivesAt, alarms.journey.arrivesAt)
    }

    @Test
    fun `a followed bus that runs early and is out of reach from elsewhere is not left for at its planned time`() = runTest {
        val departs = followed.leaveAt + 5.minutes
        arrivals = listOf(bus("LTZ1505", departs)).toString()
        journeysFor = { busesAt(listOf(departs + 3.minutes, departs + 30.minutes), walkMinutes = 45) }
        val alarms = alarmsWithChecks()
        alarms.start(followedLive(plannedAt = departs + 3.minutes))
        openApp(alarms)
        wait(2.seconds)

        assertEquals(departs + 30.minutes - 46.minutes, alarms.journey.leaveAt)
    }

    @Test
    fun `a journey to arrive by a time is asked for by that time from elsewhere too`() = runTest {
        journeysFor = { journeysToLeaveFor(planned, walkMinutes = 30) }
        val alarms = alarmsWithChecks()
        alarms.start(followed.withGoal(arriveBy = followed.arrivesAt))
        openApp(alarms)
        wait(2.seconds)

        assertEquals(setOf("Arriving"), askedFromElsewhere.map { it.parameters["timeIs"] }.toSet())
    }

    @Test
    fun `the time asked for from elsewhere is for the walk of the followed way, not of another`() = runTest {
        val departs = followed.leaveAt + 5.minutes
        fun way(line: String, walkMinutes: Int) = journeysToLeaveFor(departs - 5.minutes, line, walkMinutes = walkMinutes)
            .substringAfter("[").substringBeforeLast("]")
        journeysFor = { """{"journeys": [${way("73", 10)}, ${way("14", 30)}]}""" }
        val alarms = alarmsWithChecks()
        alarms.start(followed)
        openApp(alarms)
        wait(2.seconds)

        val toStop = 13.minutes // TfL's own time for the walk of 10.
        val expected = (departs - toStop).toLondonTime().toJavaLocalDateTime().format(DateTimeFormatter.ofPattern("HHmm"))
        assertEquals(expected, askedFromElsewhere.last().parameters["time"])
    }

    @Test
    fun `without a move, a check plans once, also for a picked later departure`() = runTest {
        val alarms = alarmsWithChecks()
        // Asked for from a little before its own start.
        alarms.start(followed.copy(planned = followed.planned!!.run { copy(startsAt = startsAt - 5.minutes) }))
        wait(2.seconds)
        assertEquals(4, asked.size)
    }

    @Test
    fun `a bus that dropped before the move is not taken again from elsewhere`() = runTest {
        val alarms = alarmsWithChecks()
        alarms.start(followed.copy(tracked = droppedAlarmDueIn(40.minutes).copy(naptanId = "STOP")))
        val drop = checkNotNull(alarms.journey.newlyDropped)
        openApp(alarms)
        wait(2.seconds)

        assertEquals(elsewhere, alarms.journey.goal?.start)
        assertEquals(listOf(drop), alarms.journey.ghosts.map { it.drop })
        assertTrue(alarms.journey.noWay)
    }

    @Test
    fun `opened elsewhere in a new process, it is checked from there once that has read the journey`() = runTest {
        newAlarms().start(followed)
        val alarms = alarmsWithChecks()
        backgroundScope.launch { openApp(alarms) }
        runCurrent()
        assertNull(alarms.current.value)

        alarms.restore()
        wait(2.seconds)
        assertEquals(elsewhere, alarms.journey.goal?.start)
    }

    @Test
    fun `the live bus that was followed from the old start gives way to the next one that can be reached`() = runTest {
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
        alarms.start(alarmDueIn(40.minutes).toJourney())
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
