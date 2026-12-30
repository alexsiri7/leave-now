package net.interstellarai.leavenow.journey

import android.app.Application
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.stops.DatabaseLockedException
import net.interstellarai.leavenow.stops.FixedPlace
import net.interstellarai.leavenow.stops.PlacesInFile
import net.interstellarai.leavenow.stops.PlacesInMemory
import net.interstellarai.leavenow.stops.SaveResult
import net.interstellarai.leavenow.stops.SavedPlace
import net.interstellarai.leavenow.stops.SavedPlaceDao
import net.interstellarai.leavenow.stops.SavedPlaces
import net.interstellarai.leavenow.storage.FileInMemory
import net.interstellarai.leavenow.storage.StorageException
import net.interstellarai.leavenow.tfl.AddressResult
import net.interstellarai.leavenow.tfl.ChosenTime
import net.interstellarai.leavenow.tfl.LineStatuses
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.fixture
import net.interstellarai.leavenow.tfl.respondJson
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import java.util.TimeZone
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class JourneyViewModelTest {
    private val main = StandardTestDispatcher()
    private val start = Instant.parse("2026-12-22T07:25:00Z")
    private val requests = mutableListOf<Url>()
    private var location: LocationResult = LocationResult.Found(Coordinates(51.51927, 0.00095))
    private var locationReadings = 0
    private var places: SavedPlaceDao = PlacesInMemory()
    private var isEncrypted = true
    private val linesAskedFor = mutableListOf<Set<String>>()

    private var answer: suspend MockRequestHandleScope.(Url) -> HttpResponseData = { url ->
        respondJson(
            when {
                "/Journey/" in url.encodedPath -> fixture("journey-coordinates")
                "/Route/" in url.encodedPath -> fixture("route-sequence-northern-inbound")
                else -> "[]"
            },
        )
    }

    @Before
    fun setMain() = Dispatchers.setMain(main)

    @After
    fun resetMain() = Dispatchers.resetMain()

    private var recentPlaces = RecentPlaces({ null }, {})

    private fun TestScope.viewModel(start: Instant = this@JourneyViewModelTest.start): JourneyViewModel {
        val engine = MockEngine(
            MockEngineConfig().apply {
                dispatcher = main
                addHandler {
                    requests += it.url
                    answer(it.url)
                }
            },
        )
        return JourneyViewModel(
            TflClient(engine),
            readLocation = {
                locationReadings++
                location
            },
            flowOf(briskSettings),
            SavedPlaces(places) { isEncrypted },
            recentPlaces,
            LineStatuses({ ids ->
                linesAskedFor += ids
                emptyMap()
            }),
            now = { start + (currentTime / 1000).seconds },
        )
    }

    /** In one request, because the app asks for the start when it gets no location. */
    private fun TestScope.plan(journey: JourneyViewModel, from: Place, to: Place) {
        val known = location
        if (from != Place.CurrentLocation) location = LocationResult.Refused
        journey.choosePlace(to)
        runCurrent()
        location = known
        if (from == Place.CurrentLocation) return
        journey.choosePlace(from)
        runCurrent()
    }

    private fun TestScope.planned(from: Place, to: Place) = viewModel().also { plan(it, from, to) }

    private val tower = Place.Named("Tower", Coordinates(51.5078, -0.078))
    private val museum = Place.Named("Museum", Coordinates(51.5187, -0.1249))
    private val JourneyViewModel.screen get() = state.value.screen
    private val JourneyViewModel.status get() = state.value.status
    private val JourneyViewModel.results get() = screen as Screen.Results

    /** Planning a journey once takes four requests: for all modes, for bus, for rail and on foot, each alone. */
    private val requestsToPlan = 4

    /** What the [requestsToPlan] have in common. After them, an arrival also asks for later ones, but not on foot. */
    private fun List<Url>.oneJourney(): Url {
        val alike = groupBy { it.encodedPath to it.timeAskedFor() }.values
        val isArrival = first().parameters["timeIs"] == "Arriving"
        assertEquals(if (isArrival) listOf(requestsToPlan, 3) else listOf(requestsToPlan), alike.map { it.size })
        return alike.first().first()
    }

    @Test
    fun `choosing where to go plans at once from the current location, read once and not before`() = runTest(main) {
        val journey = viewModel()
        runCurrent()
        assertEquals(0, locationReadings)
        assertEquals(emptyList<Url>(), requests)

        journey.choosePlace(tower)
        assertEquals(PlanningStatus.Planning, journey.status)
        runCurrent()

        assertEquals(
            "/Journey/JourneyResults/51.519270,0.000950/to/51.507800,-0.078000",
            requests.oneJourney().encodedPath,
        )
        assertEquals(requestsToPlan, requests.map { it.parameters["mode"] }.distinct().size)
        assertTrue(requests.any { it.parameters["mode"] == "walking" })
        assertEquals(1, locationReadings)
        assertEquals(3, journey.state.value.options(journey.results).size)
        assertNull(journey.status)
    }

    @Test
    fun `without a location the destination and the time stay, and only the start is asked for`() = runTest(main) {
        for ((result, problem) in listOf(
            LocationResult.Refused to PlanningStatus.LocationRefused,
            LocationResult.Unavailable to PlanningStatus.LocationUnavailable,
        )) {
            location = result
            requests.clear()
            val journey = viewModel()
            journey.chooseTimeKind(ChosenTime.Kind.ArriveBy)
            journey.changeTime("09:00")
            val opening = journey.screen as Screen.GetTo
            val asking = Screen.PickPlace(opening, Trip(to = tower, time = opening.time), End.From, locationProblem = problem)
            journey.choosePlace(tower)
            runCurrent()
            assertEquals(asking, journey.screen)

            // Still without a location.
            journey.choosePlace(Place.CurrentLocation)
            runCurrent()
            assertEquals(asking, journey.screen)
            assertEquals(emptyList<Url>(), requests)

            journey.choosePlace(museum)
            runCurrent()
            assertEquals(Trip(museum, tower, opening.time), journey.results.trip)
            val asked = requests.oneJourney()
            assertEquals(listOf("51.518700,-0.124900", "to", "51.507800,-0.078000"), asked.segments.takeLast(3))
            assertEquals(listOf("20261222", "0900", "Arriving"), asked.timeAskedFor())
        }
    }

    @Test
    fun `without a location to go to, the user stays where they chose`() = runTest(main) {
        val journey = planned(tower, museum)
        journey.pickPlace(End.To)
        val picking = journey.screen
        location = LocationResult.Refused
        journey.choosePlace(Place.CurrentLocation)
        runCurrent()

        assertEquals(PlanningStatus.LocationRefused, journey.status)
        assertEquals(picking, journey.screen)
    }

    @Test
    fun `no journey and a failure are each reported where the user can choose again`() = runTest(main) {
        for ((code, status) in listOf(
            HttpStatusCode.NotFound to PlanningStatus.NoJourney,
            HttpStatusCode.BadGateway to PlanningStatus.Failed(TflFailure.ServerError),
        )) {
            val found = answer
            val journey = viewModel()
            answer = { respondError(code) }
            journey.choosePlace(tower)
            runCurrent()
            assertEquals(Screen.GetTo() to status, journey.screen to journey.status)

            answer = found
            journey.choosePlace(tower)
            runCurrent()
            journey.pickPlace(End.From)
            val picking = journey.screen
            answer = { respondError(code) }
            journey.choosePlace(museum)
            runCurrent()
            assertEquals(picking to status, journey.screen to journey.status)
            answer = found
        }
    }

    @Test
    fun `an end of the journey that is shown can be changed, and is planned at once for the same time`() =
        runTest(main) {
            val journey = plannedFor(ChosenTime.Kind.ArriveBy, "09:00")
            val time = journey.results.trip.time
            journey.pickPlace(End.From)
            journey.choosePlace(museum)
            runCurrent()
            assertEquals(Trip(museum, tower, time), journey.results.trip)

            journey.pickPlace(End.To)
            journey.choosePlace(Place.CurrentLocation)
            runCurrent()
            assertEquals(Trip(museum, Place.CurrentLocation, time), journey.results.trip)
            assertEquals(listOf("20261222", "0900", "Arriving"), requests.takeLast(requestsToPlan + 3).oneJourney().timeAskedFor())
        }

    @Test
    fun `leaving while TfL is asked drops the answer`() = runTest(main) {
        val journey = planned(tower, tower)
        val before = journey.screen
        journey.pickPlace(End.To)
        journey.choosePlace(museum)
        journey.back()
        runCurrent()

        assertEquals(before, journey.screen)
        assertNull(journey.status)
    }

    @Test
    fun `back leads from the journey to a new one that leaves as soon as possible, and first clears a search`() =
        runTest(main) {
            val journey = plannedFor(ChosenTime.Kind.ArriveBy, "09:00")
            journey.back()
            assertEquals(Screen.GetTo(), journey.screen)

            journey.chooseTimeKind(ChosenTime.Kind.LeaveAt)
            val opening = journey.screen
            journey.changeQuery("Museum")
            journey.search()
            runCurrent()
            journey.back()
            assertEquals(opening, journey.screen)
        }

    @Test
    fun `live departures refresh while the results are shown, and one failing stop does not slow another`() =
        runTest(main) {
            val journey = planned(tower, tower)
            val found = answer
            answer = { if ("940GZZLURSQ" in it.encodedPath) respondError(HttpStatusCode.BadGateway) else found(it) }
            requests.clear()

            val showing = backgroundScope.launch { journey.showResults() }
            advanceTimeBy(65.seconds)
            runCurrent()
            fun requestsFor(id: String) = requests.count { id in it.encodedPath }
            // At 0, 30 and 60 s, and at 0, 5, 15 and 35 s.
            assertEquals(listOf(3, 4), listOf(requestsFor("490003794O"), requestsFor("940GZZLURSQ")))

            val live = (journey.screen as Screen.Results).live
            assertNull(live.getValue(BoardingStop("490003794O", TransportMode.BUS)).failure)
            assertEquals(
                Screen.Results.Live(failure = TflFailure.ServerError),
                live[BoardingStop("940GZZLURSQ", TransportMode.TUBE)],
            )

            showing.cancelAndJoin()
            requests.clear()
            advanceTimeBy(5.minutes)
            assertEquals(emptyList<Url>(), requests)
        }

    @Test
    fun `the chosen way stays selected while live departures refresh, and planning again selects the first`() =
        runTest(main) {
            val journey = planned(Place.CurrentLocation, tower)
            fun ways() = journey.state.value.options(journey.results).waysAt(chosen = null, start)
            fun selected() = journey.results.selectedOf(ways())?.takenLines
            assertEquals(listOf(listOf("piccadilly"), listOf("14")), ways().map { it.takenLines })
            assertEquals(listOf("piccadilly"), selected())

            journey.select(ways()[1])
            backgroundScope.launch { journey.showResults() }
            runCurrent()
            assertTrue(journey.results.live.isNotEmpty())
            assertEquals(listOf("14"), selected())

            journey.planAgain()
            runCurrent()

            assertEquals(listOf("piccadilly"), selected())
        }

    @Test
    fun `ways for now are planned again each minute while they are shown, and what the user sees stays until then`() =
        runTest(main) {
            val journey = planned(Place.CurrentLocation, tower)
            val first = journey.results
            journey.select(journey.state.value.options(first).waysAt(chosen = null, start)[1])
            val section = LineSection("14", "A", "B")
            val others = answer
            answer = { if ("/Timetable/" in it.encodedPath) respondJson("{}") else others(it) }
            journey.loadTimetables(setOf(section))
            assertEquals(setOf(section), journey.results.timetables.keys)
            backgroundScope.launch { journey.showResults() }
            fun plans() = requests.count { "/Journey/" in it.encodedPath } / requestsToPlan
            advanceTimeBy(59.seconds)
            assertEquals(1, plans())

            val found = answer
            answer = { if ("/Journey/" in it.encodedPath) respondError(HttpStatusCode.BadGateway) else found(it) }
            advanceTimeBy(2.seconds)
            runCurrent()
            assertEquals(2, plans())
            assertEquals(first.plannedAt, journey.results.plannedAt)

            answer = found
            advanceTimeBy(60.seconds)
            runCurrent()
            assertEquals(3, plans())
            assertEquals(start + 2.minutes, journey.results.plannedAt)
            assertEquals(first.askedAt to listOf("14"), journey.results.askedAt to journey.results.chosenLines)
            assertTrue(journey.results.live.isNotEmpty())
            assertEquals(setOf(section), journey.results.timetables.keys)
        }

    private val Url.isForBusAlone get() = parameters["mode"] == "bus,walking"

    @Test
    fun `ways that cannot be looked up do not hide the others, and a kind of transport without any is not missing`() =
        runTest(main) {
            val found = answer
            for ((code, missing) in listOf(
                HttpStatusCode.BadGateway to TflFailure.ServerError,
                HttpStatusCode.NotFound to null,
            )) {
                answer = { if (it.isForBusAlone) respondError(code) else found(it) }
                val journey = planned(tower, museum)
                assertEquals(3, journey.results.journeys.size)
                assertEquals(missing, journey.results.missing)
                assertNull(journey.status)
            }
        }

    @Test
    fun `when only the later arrivals cannot be looked up, some ways are missing`() = runTest(main) {
        val found = answer
        answer = { if (it.parameters["time"] == "0915") respondError(HttpStatusCode.BadGateway) else found(it) }
        val journey = plannedFor(ChosenTime.Kind.ArriveBy, "9:00")

        assertTrue(journey.results.journeys.isNotEmpty())
        assertEquals(TflFailure.ServerError, journey.results.missing)
    }

    @Test
    fun `no journey is not claimed when some ways could not be looked up`() = runTest(main) {
        answer = {
            respondError(if (it.isForBusAlone) HttpStatusCode.BadGateway else HttpStatusCode.NotFound)
        }
        val journey = planned(tower, museum)

        assertEquals(PlanningStatus.Failed(TflFailure.ServerError), journey.status)
    }

    private fun bus(line: String, time: String) =
        """{"lineId":"$line","lineName":"$line","direction":"inbound","expectedArrival":"$time"}"""

    private fun JourneyViewModel.option(index: Int) =
        state.value.options(screen as Screen.Results)[index] as JourneyOption.Transit

    @Test
    fun `an earlier bus from the live departures can be followed by an alarm`() = runTest(main) {
        val found = answer
        // TfL chose the 14 at 07:38, 303 m away: 174 s of walk and 60 s of buffer.
        answer = { url ->
            if ("490003794O" in url.encodedPath) {
                respondJson("[${bus("14", "2026-12-22T07:30:00Z")}]")
            } else {
                found(url)
            }
        }
        val journey = planned(tower, tower)
        backgroundScope.launch { journey.showResults() }
        runCurrent()

        val option = journey.option(1)
        val alarm = option.alarmFor(option.earlier(start).single(), start)

        assertEquals(Instant.parse("2026-12-22T07:30:00Z") - 234.seconds, alarm?.leaveAt)
        assertEquals("490003794O", alarm?.naptanId)
    }

    /** From stop 490003794O to stop 490000212S1, as the 14 in TfL's journey. */
    private fun routeOf(line: String) = """{"lineId":"$line","stopPointSequences":[],"orderedLineRoutes":[
        {"name":"There","naptanIds":["490000001A","490003794O","490000212S1","490000002B"]}]}"""

    @Test
    fun `an earlier bus on another route that goes the same way can be followed by an alarm`() = runTest(main) {
        val found = answer
        answer = { url ->
            when {
                "490003794O" in url.encodedPath -> respondJson("[${bus("19", "2026-12-22T07:30:00Z")}]")
                "/Line/19/" in url.encodedPath -> respondJson(routeOf("19"))
                else -> found(url)
            }
        }
        val journey = planned(tower, tower)
        backgroundScope.launch { journey.showResults() }
        runCurrent()

        val option = journey.option(1)
        val alarm = option.alarmFor(option.earlier(start).single(), start)

        assertEquals(listOf("19"), alarm?.followed?.departure?.lines)
        assertEquals(1, requests.count { "/Line/19/" in it.encodedPath })
        // Every option's own line, and the earlier bus's.
        assertEquals(setOf("piccadilly", "14", "19"), linesAskedFor.last())
    }

    private val russellSquare = BoardingStop("940GZZLURSQ", TransportMode.TUBE)

    /** TfL chose the 07:46 from Russell Square to South Kensington. The user needs 480 s of walk and 60 s of buffer. */
    private fun train(line: String, time: String) = """{"lineId":"$line","lineName":"$line","expectedArrival":"$time",
        "naptanId":"940GZZLURSQ","towards":"Acton Town","destinationNaptanId":"940GZZLUACT"}"""

    private val piccadilly = """{"lineId":"piccadilly","stopPointSequences":[],"orderedLineRoutes":[
        {"name":"West","naptanIds":["940GZZLURSQ","940GZZLUSKS","940GZZLUACT"]}]}"""

    @Test
    fun `an earlier train is highlighted, and stays while a later refresh fails`() = runTest(main) {
        val found = answer
        var failing = false
        answer = { url ->
            when {
                failing -> respondError(HttpStatusCode.BadGateway)
                "940GZZLURSQ" in url.encodedPath -> respondJson("[${train("piccadilly", "2026-12-22T07:40:00Z")}]")
                "/Line/piccadilly/" in url.encodedPath -> respondJson(piccadilly)
                else -> found(url)
            }
        }
        val journey = planned(tower, tower)
        backgroundScope.launch { journey.showResults() }
        runCurrent()
        val earlier = journey.option(0).earlier(start)
        assertEquals(listOf(Instant.parse("2026-12-22T07:40:00Z")), earlier.map { it.time })

        failing = true
        advanceTimeBy(31.seconds)
        runCurrent()

        assertEquals(earlier, journey.option(0).earlier(start))
        assertEquals(TflFailure.ServerError, (journey.screen as Screen.Results).live.getValue(russellSquare).failure)
    }

    @Test
    fun `routes that cannot be read are reported, without losing the departures or the other routes`() =
        runTest(main) {
            val found = answer
            var other = HttpStatusCode.TooManyRequests
            answer = { url ->
                when {
                    "940GZZLURSQ" in url.encodedPath -> respondJson(
                        "[${train("piccadilly", "2026-12-22T07:40:00Z")},${train("other", "2026-12-22T07:41:00Z")}]",
                    )
                    "/Line/piccadilly/" in url.encodedPath -> respondJson(piccadilly)
                    "/Line/other/" in url.encodedPath ->
                        if (other == HttpStatusCode.OK) respondJson(piccadilly) else respondError(other)
                    else -> found(url)
                }
            }
            val journey = planned(tower, tower)
            fun live() = (journey.screen as Screen.Results).live.getValue(russellSquare)
            fun lines() = journey.option(0).earlier(start).flatMap { it.lines }
            backgroundScope.launch { journey.showResults() }
            runCurrent()

            assertEquals(listOf("piccadilly"), lines())
            assertEquals(TflFailure.RateLimited(null), live().failure)

            other = HttpStatusCode.OK
            advanceTimeBy(6.seconds)
            runCurrent()

            assertEquals(listOf("piccadilly", "other"), lines())
            assertNull(live().failure)
            assertEquals(1, requests.count { "/Line/piccadilly/" in it.encodedPath })
        }

    @Test
    fun `an earlier train stays highlighted when a later refresh cannot read the routes of a new line`() =
        runTest(main) {
            val found = answer
            var trains = train("known", "2026-12-22T07:41:00Z")
            answer = { url ->
                when {
                    "940GZZLURSQ" in url.encodedPath -> respondJson("[$trains]")
                    "/Line/new/" in url.encodedPath -> respondError(HttpStatusCode.BadGateway)
                    "/Line/" in url.encodedPath -> respondJson(piccadilly)
                    else -> found(url)
                }
            }
            val journey = planned(tower, tower)
            fun live() = (journey.screen as Screen.Results).live.getValue(russellSquare)
            fun lines() = journey.option(0).earlier(start).flatMap { it.lines }
            backgroundScope.launch { journey.showResults() }
            runCurrent()
            assertEquals(listOf("known"), lines())
            assertTrue(live().isComplete)

            // Due first, so that it is looked up before the known one would be.
            trains = train("new", "2026-12-22T07:40:00Z") + "," + trains
            advanceTimeBy(31.seconds)
            runCurrent()

            assertEquals(listOf("known"), lines())
            assertFalse(live().isComplete)
        }

    @Test
    fun `a train to Turnham Green is highlighted once the timetable says that it calls there`() = runTest(main) {
        val found = answer
        var timetable = HttpStatusCode.BadGateway
        answer = { url ->
            when {
                "/Journey/" in url.encodedPath ->
                    respondJson(fixture("journey-coordinates").replace("940GZZLUSKS", "940GZZLUTNG"))
                "940GZZLURSQ/Arrivals" in url.encodedPath ->
                    respondJson("[${train("piccadilly", "2026-12-22T07:40:00Z")}]")
                "/Timetable/" in url.encodedPath && timetable != HttpStatusCode.OK -> respondError(timetable)
                "/Timetable/" in url.encodedPath -> respondJson(
                    """{"timetable":{"routes":[{"stationIntervals":[{"id":"0","intervals":[
                        {"stopId":"940GZZLUTNG","timeToArrival":25.0}]}],
                        "schedules":[{"name":"Daily","knownJourneys":[
                            {"hour":"7","minute":"40","intervalId":0}]}]}]}}""",
                )
                "/Line/piccadilly/" in url.encodedPath ->
                    respondJson(piccadilly.replace("940GZZLUSKS", "940GZZLUTNG"))
                else -> found(url)
            }
        }
        val journey = planned(tower, tower)
        fun live() = (journey.screen as Screen.Results).live.getValue(russellSquare)
        backgroundScope.launch { journey.showResults() }
        runCurrent()
        assertEquals(0, journey.option(0).earlier(start).size)
        assertFalse(live().isComplete)

        timetable = HttpStatusCode.OK
        advanceTimeBy(40.seconds)
        runCurrent()

        assertEquals(1, journey.option(0).earlier(start).size)
        assertTrue(live().isComplete)
        assertEquals(
            listOf("/Line/piccadilly/Timetable/940GZZLURSQ/to/940GZZLUTNG"),
            requests.map { it.encodedPath }.filter { "/Timetable/" in it }.distinct(),
        )
        assertEquals(2, requests.count { "/Timetable/" in it.encodedPath })
    }

    @Test
    fun `an earlier train of another line is highlighted as soon as TfL's own train is known to be late`() =
        runTest(main) {
            val station = "910GCMDNRD"
            val end = "910GSTFD"
            fun train(planned: String, live: String) = """[{"destinationNaptanId":"$end","destinationName":"Stratford",
                "scheduledTimeOfDeparture":"2026-12-22T${planned}:00Z",
                "estimatedTimeOfDeparture":"2026-12-22T${live}:00Z"}]"""
            var mildmay = train(planned = "07:40", live = "07:48")
            answer = { url ->
                respondJson(
                    when {
                        "/Journey/" in url.encodedPath -> """{"journeys":[{
                            "startDateTime":"2026-12-22T07:40:00","arrivalDateTime":"2026-12-22T08:00:00","legs":[{
                            "departureTime":"2026-12-22T07:40:00","scheduledDepartureTime":"2026-12-22T07:40:00",
                            "arrivalTime":"2026-12-22T08:00:00","mode":{"id":"overground"},
                            "instruction":{"summary":"Mildmay line to Stratford"},
                            "departurePoint":{"naptanId":"$station","commonName":"Camden Road"},
                            "arrivalPoint":{"naptanId":"$end","commonName":"Stratford"},
                            "routeOptions":[{"lineIdentifier":{"id":"mildmay","name":"Mildmay"}}]}]}]}"""
                        "/Route/" in url.encodedPath -> """{"stopPointSequences":[],"orderedLineRoutes":[
                            {"name":"East","naptanIds":["$station","$end"]}]}"""
                        "ArrivalDepartures" in url.encodedPath ->
                            if (url.parameters["lineIds"] == "mildmay") mildmay else train("07:44", "07:44")
                        "/StopPoint/$station" in url.encodedPath -> """{"id":"$station","commonName":"Camden Road",
                            "lat":51.54,"lon":-0.14,"lineModeGroups":[
                            {"modeName":"overground","lineIdentifier":["mildmay","windrush"]}],
                            "lines":[{"id":"mildmay","name":"Mildmay"},{"id":"windrush","name":"Windrush"}]}"""
                        else -> "[]"
                    },
                )
            }
            fun JourneyViewModel.earlier() = option(0).earlier(start).map { it.lines.single() }

            val lateAtFirst = planned(tower, tower)
            backgroundScope.launch { lateAtFirst.showResults() }
            runCurrent()
            assertEquals(listOf("Windrush"), lateAtFirst.earlier())

            mildmay = train(planned = "07:40", live = "07:40")
            val lateAfterwards = planned(tower, tower)
            backgroundScope.launch { lateAfterwards.showResults() }
            runCurrent()
            assertEquals(emptyList<String>(), lateAfterwards.earlier())

            mildmay = train(planned = "07:40", live = "07:48")
            advanceTimeBy(31.seconds)
            runCurrent()
            assertEquals(listOf("Windrush"), lateAfterwards.earlier())
        }

    @Test
    fun `a stop with nothing loaded yet is not complete`() = assertFalse(Screen.Results.Live().isComplete)

    /** Its [stops] and [addresses] are answers, or null for a failure. */
    private fun TestScope.searched(text: String, stops: String?, addresses: String?): JourneyViewModel {
        val found = answer
        answer = { url ->
            fun answerWith(body: String?, status: HttpStatusCode) =
                if (body == null) respondError(HttpStatusCode.BadGateway) else respond(body, status)
            when {
                "/Search" in url.encodedPath -> answerWith(stops, HttpStatusCode.OK)
                text in url.segments -> answerWith(addresses, HttpStatusCode.MultipleChoices)
                else -> found(url)
            }
        }
        return viewModel().also {
            it.searchFor(text)
            runCurrent()
        }
    }

    @Test
    fun `what the user types is searched for once they pause, and what was found before stays until then`() =
        runTest(main) {
            val journey = searched("British Museum", museumStop, fixture("address-named-place"))
            journey.changeQuery("")
            assertNull((journey.screen as Screen.Searching).search)
            requests.clear()

            journey.changeQuery("Br")
            advanceTimeBy(5.seconds)
            assertEquals(0, requests.size)
            for (length in 3.."British Museum".length) {
                journey.changeQuery("British Museum".take(length))
                advanceTimeBy(100.milliseconds)
            }
            assertEquals(0, requests.size)
            advanceTimeBy(1.seconds)
            assertEquals(2, requests.size)
            assertEquals(listOf("490003794O"), journey.search.stops.results().map { it.id })
            assertFalse(journey.search.isAsked)

            journey.changeQuery("British Museum station")
            assertEquals(1, journey.search.stops.results().size)
            journey.back()
            advanceTimeBy(5.seconds)
            assertEquals(2, requests.size)
        }

    @Test
    fun `a place that was searched for and chosen is a recent one, until it is named and saved`() = runTest(main) {
        places = PlacesInMemory(gym)
        val journey = opened()
        journey.choosePlace(gym.toPlace())
        journey.back()
        // As TfL calls it.
        journey.choosePlace(gym.toPlace().copy(name = gym.address))
        journey.back()
        journey.open(ReceivedPlace.Position("Tower", tower.coordinates))
        runCurrent()
        assertEquals(emptyList<RecentPlace>(), journey.state.value.recentPlaces)
        journey.back()
        journey.choosePlace(Place.CurrentLocation)
        journey.back()
        journey.choosePlace(museum, "Museum, Camden")
        journey.back()
        runCurrent()
        val recent = RecentPlace("Museum", "Museum, Camden", 51.5187, -0.1249)
        assertEquals(listOf(recent), journey.state.value.unsavedRecentPlaces)

        journey.nameRecent(recent)
        journey.changeName("work")
        journey.savePlace()
        runCurrent()
        assertEquals(Screen.GetTo(), journey.screen)
        assertEquals(SavedPlace("work", "Work", "Museum, Camden", 51.5187, -0.1249), places.all().last())
        assertEquals(emptyList<RecentPlace>(), journey.state.value.unsavedRecentPlaces)

        journey.choosePlace(tower)
        journey.back()
        runCurrent()
        journey.nameRecent(journey.state.value.unsavedRecentPlaces.single())
        journey.removePlace()
        runCurrent()
        assertEquals(emptyList<RecentPlace>(), journey.state.value.unsavedRecentPlaces)
        assertEquals(2, places.all().size)
    }

    @Test
    fun `while other text is typed, what was found for the last is not taken for its answer`() = runTest(main) {
        answer = { url ->
            if ("/Search" !in url.encodedPath) delay(10.seconds)
            respondJson(museumStop)
        }
        val journey = viewModel()
        journey.searchFor("British Museum")
        runCurrent()
        journey.changeQuery("British Muse")

        assertFalse(journey.search.isAsked)
        assertFalse(journey.search.isFinished)
        assertEquals(1, journey.search.stops.results().size)
    }

    @Test
    fun `a late answer to the search for the destination is not shown where the start is asked for`() = runTest(main) {
        location = LocationResult.Refused
        answer = { url ->
            delay(10.seconds)
            respondJson(museumStop)
        }
        val journey = viewModel()
        journey.searchFor("British Museum")
        journey.choosePlace(museum)
        advanceTimeBy(20.seconds)

        assertNull((journey.screen as Screen.PickPlace).search)
    }

    @Test
    fun `a place cannot take the name of Work when that is set`() = runTest(main) {
        val work = SavedPlace("work", "Work", "56 MOCK LANE", 51.4613, -0.1157)
        places = PlacesInMemory(work)
        val journey = opened()
        journey.nameRecent(RecentPlace("Museum", "Museum, Camden", 51.5187, -0.1249))
        journey.changeName("work")
        journey.savePlace()
        runCurrent()

        assertEquals(Screen.EditPlace.Problem.NameTaken, (journey.screen as Screen.EditPlace).problem)
        assertEquals(listOf(work), places.all())
    }

    private fun JourneyViewModel.searchFor(text: String) {
        changeQuery(text)
        search()
    }

    private val JourneyViewModel.search get() = (screen as Screen.Searching).search!!

    private fun <T> Lookup<T>?.results() = (this as Lookup.Found).results

    /** The museum's bus stop, by another ID than the one that TfL's planner gives it. */
    private val museumStop = """{"matches":[{"id":"490003794O","icsId":"1003794","name":"British Museum",
        "modes":["bus"],"lat":51.5187,"lon":-0.1249}]}"""

    private val failed = Lookup.Failed(TflFailure.ServerError)

    @Test
    fun `a search lists a stop once, and a place beside it that is no stop`() = runTest(main) {
        val search = searched("British Museum", museumStop, fixture("address-named-place")).search

        assertEquals(listOf("490003794O"), search.stops.results().map { it.id })
        assertEquals(listOf("British Museum", "British Museum Cafe"), search.addresses.results().map { it.name })
        assertTrue(search.addresses.results().all { it.kind == AddressResult.Kind.Place })
    }

    private fun stationOption(vararg modes: String) = """{"fromLocationDisambiguation":{"disambiguationOptions":[
        {"matchQuality":1000,"place":{"commonName":"London Bridge, London Bridge Station","icsCode":"1000139",
        "modes":[${modes.joinToString { "\"$it\"" }}],"lat":51.5055,"lon":-0.087}}]}}"""

    private fun stopsAt(vararg stops: Pair<String, List<String>>) = stops.withIndex()
        .joinToString(prefix = """{"matches":[""", postfix = "]}") { (index, stop) ->
            val (name, modes) = stop
            """{"id":"$index","icsId":"1000139","name":"$name","modes":[${modes.joinToString { "\"$it\"" }}],
                "lat":51.505,"lon":-0.087}"""
        }

    @Test
    fun `a station is left out for itself, and not for a bus stop beside it`() = runTest(main) {
        val busStop = "London Bridge Station" to listOf("bus")
        val hub = "London Bridge" to listOf("bus", "tube", "national-rail")
        val tube = "London Bridge" to listOf("tube")
        val overground = "London Bridge" to listOf("overground")
        for ((modes, listed, isShown) in listOf(
            Triple(listOf("national-rail", "tube", "bus"), arrayOf(busStop), true),
            Triple(listOf("national-rail", "tube", "bus", "coach", "tram"), arrayOf(busStop, hub), false),
            Triple(listOf("national-rail", "bus"), arrayOf(busStop), true),
            Triple(listOf("national-rail", "tube"), arrayOf(tube), true),
            Triple(listOf("national-rail", "overground", "bus"), arrayOf(busStop, overground), false),
            Triple(listOf("tube", "bus"), arrayOf(tube), false),
            Triple(listOf("bus", "replacement-bus"), arrayOf(busStop), false),
            // TfL does not say, so it can be the station.
            Triple(emptyList(), arrayOf(busStop), true),
            Triple(emptyList(), arrayOf(hub), false),
        )) {
            val search = searched("London Bridge Station", stopsAt(*listed), stationOption(*modes.toTypedArray())).search
            assertEquals("$modes beside ${listed.toList()}", if (isShown) 1 else 0, search.addresses.results().size)
        }
    }

    @Test
    fun `stops are shown while the addresses are awaited`() = runTest(main) {
        answer = { url ->
            if ("/Search" !in url.encodedPath) delay(10.seconds)
            respondJson(museumStop)
        }
        val journey = viewModel()
        journey.searchFor("British Museum")
        runCurrent()

        assertEquals(1, journey.search.stops.results().size)
        assertNull(journey.search.addresses)
    }

    @Test
    fun `a search goes on while the time is changed and when no journey is found, and is cut short by leaving`() =
        runTest(main) {
            answer = { url ->
                when {
                    "/Search" in url.encodedPath -> respondJson(museumStop)
                    "British Museum" in url.segments -> {
                        delay(10.seconds)
                        respond(fixture("address-named-place"), HttpStatusCode.MultipleChoices)
                    }
                    else -> respondError(HttpStatusCode.NotFound)
                }
            }
            val journey = viewModel()
            journey.searchFor("British Museum")
            runCurrent()
            journey.chooseTimeKind(null)
            journey.choosePlace(museum)
            runCurrent()
            assertEquals(PlanningStatus.NoJourney, journey.status)
            advanceTimeBy(11.seconds)
            assertTrue(journey.search.isFinished)

            journey.search()
            runCurrent()
            location = LocationResult.Refused
            journey.choosePlace(museum)
            runCurrent()
            journey.back()
            assertEquals(Screen.GetTo(query = "British Museum"), journey.screen)
        }

    @Test
    fun `a late answer to an earlier search is not shown for a new one`() = runTest(main) {
        answer = { url ->
            val isEarlier = "British Museum" in url.segments || url.parameters["query"] == "British Museum"
            if (isEarlier) delay(10.seconds)
            when {
                "/Search" in url.encodedPath -> respondJson(if (isEarlier) museumStop else """{"matches":[]}""")
                else -> respond(
                    fixture(if (isEarlier) "address-named-place" else "address-streets"),
                    HttpStatusCode.MultipleChoices,
                )
            }
        }
        val journey = viewModel()
        journey.searchFor("British Museum")
        runCurrent()
        assertEquals(2, requests.size)

        journey.changeQuery("Wellington Street")
        journey.search()
        advanceTimeBy(11.seconds)
        runCurrent()

        assertEquals(0, journey.search.stops.results().size)
        assertEquals(setOf("WELLINGTON STREET"), journey.search.addresses.results().map { it.name }.toSet())
    }

    @Test
    fun `a stop that has no coordinates, and so cannot be chosen, does not hide its address`() = runTest(main) {
        val unplaced = museumStop.replace(""","lat":51.5187,"lon":-0.1249""", "")
        val search = searched("British Museum", unplaced, fixture("address-named-place")).search

        assertEquals(0, search.stops.results().size)
        assertEquals(3, search.addresses.results().size)
    }

    @Test
    fun `when one lookup fails, the other's results stay`() = runTest(main) {
        val withoutAddresses = searched("British Museum", museumStop, addresses = null).search
        assertEquals(1, withoutAddresses.stops.results().size)
        assertEquals(failed, withoutAddresses.addresses)

        val withoutStops = searched("British Museum", stops = null, fixture("address-named-place")).search
        assertEquals(failed, withoutStops.stops)
        assertEquals(3, withoutStops.addresses.results().size)
    }

    @Test
    fun `a chosen address is planned to by its coordinates, without another search`() = runTest(main) {
        val journey = searched("35 Wellington Street", """{"matches":[]}""", fixture("address-streets"))
        val address = journey.search.addresses.results().last()
        requests.clear()

        journey.choosePlace(Place.Named(address.name, address.coordinates))
        runCurrent()

        assertEquals("51.512044,-0.120760", requests.oneJourney().segments.last())
        assertTrue(journey.screen is Screen.Results)
    }

    private val house = "70 Whitehall, London SW1A 2AS"
    private val whitehall = "51.503649,-0.126639"

    /** TfL finds [house] at its postcode, once [isAnswered]. */
    private fun answerWithHouse(isAnswered: CompletableDeferred<Unit> = CompletableDeferred(Unit)) {
        val found = answer
        answer = { url ->
            when {
                "/Search" in url.encodedPath -> respondJson("""{"matches":[]}""")
                "SW1A 2AS" in url.segments -> respondJson(fixture("address-postcode"))
                house in url.segments -> {
                    isAnswered.await()
                    respondJson(fixture("address-house"))
                }
                else -> found(url)
            }
        }
    }

    @Test
    fun `a position from another app is planned to without a search, whatever was on the screen`() = runTest(main) {
        val journey = plannedFor(ChosenTime.Kind.ArriveBy, "09:00")
        requests.clear()
        journey.open(ReceivedPlace.Position("Tower", tower.coordinates))
        runCurrent()

        assertEquals(Trip(to = tower), journey.results.trip)
        val asked = requests.oneJourney()
        assertEquals("51.507800,-0.078000", asked.segments.last())
        assertEquals(listOf(null, null, null), asked.timeAskedFor())
    }

    @Test
    fun `a position from another app can be chosen again when planning fails`() = runTest(main) {
        val found = answer
        answer = { respondError(HttpStatusCode.BadGateway) }
        val journey = viewModel()
        journey.open(ReceivedPlace.Position("Tower", tower.coordinates))
        runCurrent()
        assertEquals(PlanningStatus.Failed(TflFailure.ServerError), journey.status)
        val listed = journey.search.addresses.results().single()
        assertEquals("Tower" to tower.coordinates, listed.name to listed.coordinates)

        answer = found
        journey.choosePlace(Place.Named(listed.name, listed.coordinates))
        runCurrent()
        assertEquals(tower, journey.results.trip.to)
    }

    @Test
    fun `the one match for an address from another app is only listed when no postcode confirms it`() = runTest(main) {
        answer = { url ->
            respondJson(if ("/Search" in url.encodedPath) """{"matches":[]}""" else fixture("address-house"))
        }
        val journey = viewModel()
        journey.open(ReceivedPlace.Text("70 Whitehall, London"))
        runCurrent()

        assertEquals(listOf("70 WHITEHALL"), journey.search.addresses.results().map { it.name })
        assertNull(journey.status)
        assertEquals(0, locationReadings)
    }

    @Test
    fun `an address from another app is only listed when a second postcode in the text was cut off`() = runTest(main) {
        answerWithHouse()
        val found = answer
        answer = { url ->
            if (url.segments.any { it.startsWith("$house ") }) respondJson(fixture("address-house")) else found(url)
        }
        val journey = viewModel()
        journey.open(receivedText("$house ${"or ".repeat(60)} 1000 Dockside Road, London E16 2QU")!!)
        runCurrent()

        val listed = journey.search.addresses.results().single()
        assertEquals("70 WHITEHALL" to true, listed.name to listed.isAtPostcode)
        assertNull(journey.status)
        assertEquals(0, locationReadings)
    }

    @Test
    fun `several matches at the postcode of an address from another app are only listed`() = runTest(main) {
        answerWithHouse()
        val found = answer
        fun option(name: String) =
            """{"matchQuality":1000,"place":{"commonName":"$name","lat":51.50365,"lon":-0.12664}}"""
        val options = """{"fromLocationDisambiguation":{"disambiguationOptions":[
            ${option("Westminster, 70 WHITEHALL")},${option("Westminster, 70A WHITEHALL")}]}}"""
        answer = { url ->
            if (house in url.segments) respond(options, HttpStatusCode.MultipleChoices) else found(url)
        }
        val journey = viewModel()
        journey.open(ReceivedPlace.Text(house))
        runCurrent()

        val listed = journey.search.addresses.results()
        assertEquals(listOf("70 WHITEHALL" to true, "70A WHITEHALL" to true), listed.map { it.name to it.isAtPostcode })
        assertNull(journey.status)
        assertEquals(0, locationReadings)
    }

    @Test
    fun `an address that the user types is listed and not planned to, even when its postcode confirms it`() =
        runTest(main) {
            answerWithHouse()
            val journey = viewModel()
            journey.searchFor(house)
            runCurrent()

            assertEquals(1, journey.search.addresses.results().size)
            assertEquals(0, locationReadings)
        }

    @Test
    fun `a late answer for an address from another app does not undo what the user has done since`() = runTest(main) {
        val found = answer
        val actions = mapOf<(JourneyViewModel) -> Unit, Place?>(
            { journey: JourneyViewModel -> journey.changeQuery("70 Whitehall") } to null,
            { journey: JourneyViewModel -> journey.chooseTimeKind(ChosenTime.Kind.ArriveBy) } to null,
            { journey: JourneyViewModel -> journey.choosePlace(tower) } to tower,
        )
        for ((act, destination) in actions) {
            val isAnswered = CompletableDeferred<Unit>()
            answer = found
            answerWithHouse(isAnswered)
            val journey = viewModel()
            journey.open(ReceivedPlace.Text(house))
            runCurrent()
            act(journey)
            isAnswered.complete(Unit)
            runCurrent()

            assertEquals(destination, (journey.screen as? Screen.Results)?.trip?.to)
            assertTrue(requests.none { whitehall in it.segments })
        }
    }

    @Test
    fun `without a location, an address from another app stays the destination`() = runTest(main) {
        location = LocationResult.Refused
        answerWithHouse()
        val journey = viewModel()
        journey.open(ReceivedPlace.Text(house))
        runCurrent()

        val asking = journey.screen as Screen.PickPlace
        assertEquals(End.From to PlanningStatus.LocationRefused, asking.end to asking.locationProblem)
        assertEquals("70 WHITEHALL", (asking.trip.to as Place.Named).name)
    }

    /** At 07:25, for [time] today. */
    private fun TestScope.plannedFor(kind: ChosenTime.Kind, time: String) = viewModel().also {
        it.chooseTimeKind(kind)
        it.changeTime(time)
        plan(it, tower, tower)
    }

    private fun Url.timeAskedFor() = listOf("date", "time", "timeIs").map { parameters[it] }

    @Test
    fun `a chosen time is London's on a phone in another time zone, and starts from London's date`() = runTest(main) {
        val before = TimeZone.getDefault()
        // Still the 21st there.
        TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Pago_Pago"))
        try {
            val journey = plannedFor(ChosenTime.Kind.ArriveBy, "9:00")

            assertEquals(listOf("20261222", "0900", "Arriving"), requests.oneJourney().timeAskedFor())
            assertEquals(listOf("20261222", "0915", "Arriving"), requests.last().timeAskedFor())
            val planned = ChosenTime(ChosenTime.Kind.ArriveBy, LocalDateTime.parse("2026-12-22T09:00"))
            assertEquals(planned, (journey.screen as Screen.Results).plannedFor)
        } finally {
            TimeZone.setDefault(before)
        }
    }

    @Test
    fun `old results are planned again until the minute of their time is over, and then the user can choose another`() =
        runTest(main) {
            val journey = plannedFor(ChosenTime.Kind.LeaveAt, "07:30")
            advanceTimeBy(5.minutes + 59.seconds)
            journey.planAgain()
            runCurrent()
            assertEquals(2 * requestsToPlan, requests.size)

            advanceTimeBy(1.seconds)
            runCurrent()
            journey.planAgain()
            runCurrent()

            assertEquals(2 * requestsToPlan, requests.size)
            assertEquals(PlanningStatus.TimePassed, journey.status)
            val time = TimeForm(ChosenTime.Kind.LeaveAt, "22/12/2026", "07:30")
            assertEquals(Trip(tower, tower, time), journey.results.trip)
        }

    @Test
    fun `a time that cannot be read is refused, and nothing is asked of TfL`() = runTest(main) {
        for (time in listOf("", "9", "24:00")) {
            assertEquals(PlanningStatus.TimeUnreadable, plannedFor(ChosenTime.Kind.LeaveAt, time).status)
        }
        val journey = plannedFor(ChosenTime.Kind.LeaveAt, "")
        journey.changeTime("09:00")
        assertNull(journey.status)
        journey.changeDate("29/02/2027")
        journey.choosePlace(tower)
        assertEquals(PlanningStatus.TimeUnreadable, journey.status)
        assertTrue(journey.screen is Screen.GetTo)
        assertEquals(emptyList<Url>(), requests)
    }

    @Test
    fun `a time that passes before the start is changed can be corrected there`() = runTest(main) {
        val journey = plannedFor(ChosenTime.Kind.LeaveAt, "07:30")
        journey.pickPlace(End.From)
        advanceTimeBy(6.minutes)
        journey.choosePlace(museum)
        assertEquals(PlanningStatus.TimePassed, journey.status)
        assertTrue((journey.screen as Screen.PickPlace).asksForTime)

        journey.changeTime("07:40")
        journey.choosePlace(museum)
        runCurrent()

        assertEquals(listOf("20261222", "0740", "Departing"), requests.last().timeAskedFor())
        assertEquals(museum, journey.results.trip.from)
    }

    @Test
    fun `planning again that fails keeps the journey that is shown, and says why`() = runTest(main) {
        val journey = planned(tower, tower)
        val before = journey.screen
        answer = { respondError(HttpStatusCode.BadGateway) }
        journey.planAgain()
        runCurrent()

        assertEquals(before, journey.screen)
        assertEquals(PlanningStatus.Failed(TflFailure.ServerError), journey.status)
    }

    @Test
    fun `no live departures are asked for with a chosen time`() = runTest(main) {
        val journey = plannedFor(ChosenTime.Kind.ArriveBy, "09:00")
        requests.clear()
        backgroundScope.launch { journey.showResults() }
        advanceTimeBy(65.seconds)

        assertEquals(emptyList<Url>(), requests)
    }

    @Test
    fun `changing the time on the results plans them again for it, once, after a pause in the typing`() =
        runTest(main) {
            val journey = plannedFor(ChosenTime.Kind.ArriveBy, "09:00")
            val before = journey.results
            val path = requests.oneJourney().encodedPath
            requests.clear()

            journey.changeDate("23/12/2026")
            for (typed in listOf("1", "18:3", "18:30")) {
                advanceTimeBy(900.milliseconds)
                journey.changeTime(typed)
            }
            advanceTimeBy(900.milliseconds)
            assertEquals(emptyList<Url>(), requests)
            assertNull(journey.status)
            assertEquals(before.journeys to before.plannedFor, journey.results.journeys to journey.results.plannedFor)

            advanceTimeBy(101.milliseconds)
            runCurrent()
            assertEquals(path, requests.oneJourney().encodedPath)
            assertEquals(listOf("20261223", "1830", "Arriving"), requests.oneJourney().timeAskedFor())
            val planned = ChosenTime(ChosenTime.Kind.ArriveBy, LocalDateTime.parse("2026-12-23T18:30"))
            assertEquals(planned, journey.results.plannedFor)
        }

    @Test
    fun `choosing another kind of time on the results plans them again at once, first for a time that is near`() =
        runTest(main) {
            val journey = planned(tower, museum)
            requests.clear()
            journey.chooseTimeKind(ChosenTime.Kind.LeaveAt)
            runCurrent()
            assertEquals(listOf("20261222", "0730", "Departing"), requests.oneJourney().timeAskedFor())

            journey.changeTime("18:30")
            advanceTimeBy(2.seconds)
            for ((kind, asked) in listOf(
                ChosenTime.Kind.ArriveBy to listOf("20261222", "1830", "Arriving"),
                null to listOf(null, null, null),
            )) {
                requests.clear()
                journey.chooseTimeKind(kind)
                runCurrent()
                assertEquals(asked, requests.oneJourney().timeAskedFor())
                assertEquals(kind, journey.results.plannedFor?.kind)
            }
        }

    @Test
    fun `a time to arrive by starts an hour ahead`() = runTest(main) {
        val journey = viewModel()
        journey.chooseTimeKind(ChosenTime.Kind.ArriveBy)

        assertEquals(TimeForm(ChosenTime.Kind.ArriveBy, "22/12/2026", "08:30"), (journey.screen as Screen.GetTo).time)
    }

    @Test
    fun `a suggested time after midnight is tomorrow's`() = runTest(main) {
        val journey = viewModel(start = Instant.parse("2026-12-22T23:57:00Z"))
        journey.chooseTimeKind(ChosenTime.Kind.LeaveAt)

        assertEquals(TimeForm(ChosenTime.Kind.LeaveAt, "23/12/2026", "00:00"), (journey.screen as Screen.GetTo).time)
    }

    @Test
    fun `a time that was entered on the results is planned for when the user comes back to them`() = runTest(main) {
        for ((enter, asked) in listOf<Pair<JourneyViewModel.() -> Unit, List<String>>>(
            Pair({ changeTime("18:30") }, listOf("20261222", "1830", "Arriving")),
            Pair({ chooseTimeKind(ChosenTime.Kind.LeaveAt) }, listOf("20261222", "0900", "Departing")),
        )) {
            val journey = plannedFor(ChosenTime.Kind.ArriveBy, "09:00")
            requests.clear()
            journey.enter()
            journey.pickPlace(End.From)
            advanceTimeBy(5.seconds)
            assertEquals(emptyList<Url>(), requests)

            journey.back()
            runCurrent()
            assertEquals(asked, requests.oneJourney().timeAskedFor())
            assertEquals(journey.results.trip.time.toChosenTime(), journey.results.plannedFor)

            // Nothing has changed since.
            requests.clear()
            journey.pickPlace(End.From)
            journey.back()
            advanceTimeBy(5.seconds)
            assertEquals(emptyList<Url>(), requests)
        }
    }

    @Test
    fun `leaving the results in the pause after typing a time plans nothing`() = runTest(main) {
        val journey = plannedFor(ChosenTime.Kind.ArriveBy, "09:00")
        requests.clear()
        journey.changeTime("10:00")
        journey.back()
        advanceTimeBy(5.seconds)

        assertEquals(emptyList<Url>(), requests)
        assertEquals(Screen.GetTo(), journey.screen)
    }

    @Test
    fun `changing the time while TfL is asked drops the answer`() = runTest(main) {
        val journey = viewModel()
        journey.chooseTimeKind(ChosenTime.Kind.LeaveAt)
        journey.changeTime("09:00")
        journey.choosePlace(tower)
        journey.changeTime("10:00")
        runCurrent()

        assertNull(journey.status)
        assertEquals(Screen.GetTo(TimeForm(ChosenTime.Kind.LeaveAt, "22/12/2026", "10:00")), journey.screen)
    }

    @Test
    fun `typing or starting another search while TfL is asked drops the answer, and keeps the time`() = runTest(main) {
        fun JourneyViewModel.typeMuseum() = changeQuery("Museum")
        for ((typedBefore, next) in listOf<Pair<Boolean, JourneyViewModel.() -> Unit>>(
            false to { typeMuseum() },
            true to { search() },
        )) {
            val journey = viewModel()
            journey.chooseTimeKind(ChosenTime.Kind.LeaveAt)
            journey.changeTime("09:00")
            if (typedBefore) journey.typeMuseum()
            journey.choosePlace(tower)
            journey.next()
            runCurrent()

            assertNull(journey.status)
            val opening = journey.screen as Screen.GetTo
            assertEquals("Museum" to "09:00", opening.query to opening.time.time)
        }
    }

    @Test
    fun `choosing another place while TfL is asked plans only to that one`() = runTest(main) {
        val found = answer
        // The answer for the first place would come last.
        answer = { url ->
            if (url.segments.last().startsWith("51.507800")) delay(10.seconds)
            found(url)
        }
        val journey = viewModel()
        journey.choosePlace(tower)
        runCurrent()
        journey.choosePlace(museum)
        advanceTimeBy(11.seconds)
        runCurrent()

        assertEquals(2 * requestsToPlan, requests.size)
        assertEquals(museum, journey.results.trip.to)
    }

    private val mockLane = Coordinates(51.4613, -0.1157)
    private val home = SavedPlace("home", "Home", "12 EXAMPLE ROAD", 51.5402, -0.1431)
    private val gym = SavedPlace("1", "Gym", "34 SAMPLE STREET", 51.5457, -0.0553)

    /** Once the saved places are read. */
    private fun TestScope.opened() = viewModel().also { runCurrent() }

    @Test
    fun `Work that is not set is saved with the chosen address, and is that end of the journey`() = runTest(main) {
        val journey = opened()
        journey.setFixed(FixedPlace.WORK)
        journey.chooseAddress("56 MOCK LANE", mockLane)
        runCurrent()

        assertEquals(listOf(SavedPlace("work", "Work", "56 MOCK LANE", 51.4613, -0.1157)), places.all())
        assertEquals(Trip(to = Place.Named("Work", mockLane)), journey.results.trip)

        journey.pickPlace(End.From)
        journey.setFixed(FixedPlace.HOME)
        journey.chooseAddress("34 SAMPLE STREET", museum.coordinates)
        runCurrent()

        val changed = Trip(Place.Named("Home", museum.coordinates), Place.Named("Work", mockLane))
        assertEquals(changed, journey.results.trip)
    }

    @Test
    fun `a refused address stays on the screen, with a search that still finishes`() = runTest(main) {
        isEncrypted = false
        val journey = opened()
        journey.setFixed(FixedPlace.HOME)
        val found = answer
        answer = {
            if ("/Journey/" in it.encodedPath) delay(5.seconds)
            found(it)
        }
        journey.changeQuery("Mock Lane")
        journey.search()
        runCurrent()
        journey.chooseAddress("56 MOCK LANE", mockLane)
        advanceTimeBy(6.seconds)
        runCurrent()

        val screen = journey.screen as Screen.FindAddress
        assertEquals(SaveResult.NotEncrypted, screen.refusal)
        assertTrue(screen.search!!.isFinished)
        assertEquals(emptyList<SavedPlace>(), places.all())
    }

    @Test
    fun `a new place that is refused stays on the screen as entered, and can be saved under another name`() =
        runTest(main) {
            places = PlacesInMemory(gym)
            val journey = opened()
            journey.chooseTimeKind(ChosenTime.Kind.ArriveBy)
            val opening = journey.screen
            journey.addPlace()
            journey.chooseAddress("56 MOCK LANE", mockLane)
            fun edit() = journey.screen as Screen.EditPlace
            fun saveAs(name: String) {
                journey.changeName(name)
                journey.savePlace()
                runCurrent()
            }

            saveAs(" ")
            assertEquals(Screen.EditPlace.Problem.NameMissing, edit().problem)
            saveAs("gym")
            assertEquals(Screen.EditPlace.Problem.NameTaken, edit().problem)
            isEncrypted = false
            saveAs("Pool")
            assertEquals(Screen.EditPlace.Problem.NotEncrypted, edit().problem)
            assertEquals("Pool" to "56 MOCK LANE", edit().name to edit().place.address)
            assertEquals(listOf(gym), places.all())

            isEncrypted = true
            saveAs(" Pool ")
            assertEquals(opening, journey.screen)
            assertEquals(listOf("Gym", "Pool"), places.all().map { it.name })
        }

    @Test
    fun `going back from a new place to a search that was cut short lets the user search again`() = runTest(main) {
        val journey = opened()
        journey.addPlace()
        journey.changeQuery("Mock Lane")
        journey.search()
        journey.chooseAddress("56 MOCK LANE", mockLane)
        journey.back()

        val screen = journey.screen as Screen.FindAddress
        assertEquals("Mock Lane", screen.query)
        assertNull(screen.search)
    }

    @Test
    fun `a journey goes to the new address of Home`() = runTest(main) {
        places = PlacesInMemory(home)
        val journey = opened()
        journey.editPlace(home)
        journey.changeAddress()
        journey.chooseAddress("56 MOCK LANE", mockLane)
        journey.savePlace()
        runCurrent()
        assertEquals(Screen.GetTo(), journey.screen)
        journey.choosePlace(journey.state.value.savedPlaces!!.single().toPlace())
        runCurrent()

        assertEquals("51.461300,-0.115700", requests.oneJourney().segments.last())
    }

    @Test
    fun `a removed place is no longer offered`() = runTest(main) {
        places = PlacesInMemory(gym)
        val journey = opened()
        journey.editPlace(gym)
        journey.removePlace()
        runCurrent()

        assertEquals(Screen.GetTo(), journey.screen)
        assertEquals(emptyList<SavedPlace>(), journey.state.value.savedPlaces)
    }

    @Test
    fun `places that cannot be unlocked are told from places that are not set`() = runTest(main) {
        places = object : SavedPlaceDao by places {
            override fun observeAll() = flow<List<SavedPlace>> { throw DatabaseLockedException(Exception()) }
        }
        val state = opened().state.value

        assertTrue(state.savedPlacesLocked)
        assertNull(state.savedPlaces)
    }

    @Test
    fun `places that cannot be stored leave the app open, with the reason where the user was`() = runTest(main) {
        val file = FileInMemory()
        places = PlacesInFile(file)
        places.put(gym)
        val journey = opened()
        file.isBroken = true

        journey.editPlace(gym)
        journey.changeName("Pool")
        journey.savePlace()
        runCurrent()
        assertEquals(Screen.EditPlace.Problem.NotStored, (journey.screen as Screen.EditPlace).problem)
        journey.changeName("Gym")
        journey.removePlace()
        runCurrent()
        assertEquals(Screen.EditPlace.Problem.NotStored, (journey.screen as Screen.EditPlace).problem)

        journey.back()
        journey.setFixed(FixedPlace.HOME)
        journey.chooseAddress("56 MOCK LANE", mockLane)
        runCurrent()
        assertEquals(SaveResult.NotStored, (journey.screen as Screen.FindAddress).refusal)

        assertEquals(listOf(gym), journey.state.value.savedPlaces)
        file.isBroken = false
        journey.chooseAddress("56 MOCK LANE", mockLane)
        runCurrent()
        assertEquals(listOf("Gym", "Home"), journey.state.value.savedPlaces!!.map { it.name })
    }

    @Test
    fun `a time to get out that cannot be stored stays as it was, and the page says so until one is stored`() = runTest(main) {
        val file = FileInMemory()
        places = PlacesInFile(file)
        val journey = planned(tower, museum)
        file.isBroken = true

        journey.changeTimeToGetOut(1)
        runCurrent()

        assertTrue(journey.results.timeToGetOutNotStored)
        assertEquals(emptyMap<String, Int>(), journey.state.value.timesToGetOut)

        val refusedAt = journey.results.plannedAt
        val showing = backgroundScope.launch { journey.showResults() }
        advanceTimeBy(61.seconds)
        runCurrent()
        assertTrue(journey.results.plannedAt > refusedAt)
        assertTrue(journey.results.timeToGetOutNotStored)
        showing.cancelAndJoin()

        file.isBroken = false
        journey.changeTimeToGetOut(1)
        runCurrent()
        assertFalse(journey.results.timeToGetOutNotStored)
        assertEquals(1, journey.state.value.timesToGetOut.size)
    }

    @Test
    fun `a recent place that cannot be removed is still there, and its page says why`() = runTest(main) {
        val recent = RecentPlace("56 MOCK LANE", "56 MOCK LANE", mockLane.latitude, mockLane.longitude)
        var isBroken = true
        recentPlaces = RecentPlaces({ listOf(recent) }, { if (isBroken) throw StorageException(Exception("test")) })
        val journey = opened()
        journey.nameRecent(recent)
        journey.removePlace()
        runCurrent()
        assertEquals(Screen.EditPlace.Problem.NotStored, (journey.screen as Screen.EditPlace).problem)
        assertEquals(listOf(recent), journey.state.value.recentPlaces)

        isBroken = false
        journey.removePlace()
        runCurrent()
        assertTrue(journey.screen is Screen.GetTo)
        assertEquals(emptyList<RecentPlace>(), journey.state.value.recentPlaces)
    }

    @Test
    fun `naming a recent place while the saved ones cannot be read says why it is not saved`() = runTest(main) {
        places = PlacesInFile(FileInMemory().apply { isBroken = true })
        val journey = opened()
        journey.nameRecent(RecentPlace("56 MOCK LANE", "56 MOCK LANE", mockLane.latitude, mockLane.longitude))
        journey.changeName("Cafe")
        journey.savePlace()
        runCurrent()

        assertEquals(Screen.EditPlace.Problem.NotStored, (journey.screen as Screen.EditPlace).problem)
    }
}
