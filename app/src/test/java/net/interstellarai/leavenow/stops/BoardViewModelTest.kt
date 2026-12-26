package net.interstellarai.leavenow.stops

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.settings.PaceProfile
import net.interstellarai.leavenow.settings.Settings
import net.interstellarai.leavenow.settings.SettingsStore
import net.interstellarai.leavenow.storage.testCipher
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.Line
import net.interstellarai.leavenow.tfl.LineStatus
import net.interstellarai.leavenow.tfl.LineStatuses
import net.interstellarai.leavenow.tfl.StreetWalk
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.nextRetry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class BoardViewModelTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val start = Instant.parse("2026-12-22T07:20:00Z")
    private val settings = MutableStateFlow(
        Settings(PaceProfile.entries.associateWith { it.defaultMetresPerSecond }, PaceProfile.Normal, 60, null),
    )
    private val home = SavedStop("490013766E", "Home", 51.5, -0.1, TransportMode.BUS, 200, 0)
    private val work = SavedStop("940GZZLUCYF", "Work", 51.5035, -0.0187, TransportMode.TUBE, null, 90)
    private val bus = departure(20)

    private var answer: suspend () -> List<Departure> = { listOf(bus) }
    private var location: LocationResult = LocationResult.Refused
    private var served: () -> List<Line> = { listOf(Line(TransportMode.BUS, "87", "87")) }
    private var locationReadings = 0

    private val here = Coordinates(51.501, -0.1)
    private var walkAnswer: () -> StreetWalk? = { StreetWalk(here, 290.0, emptyList()) }

    /** Seconds since the start of the test. */
    private val walkRequests = mutableListOf<Long>()

    /** Seconds since the start of the test. */
    private val requests = mutableListOf<Long>()
    private val linesAskedFor = mutableSetOf<Set<String>>()

    private fun departure(minutesAway: Int, status: Departure.Status = Departure.Status.Expected) =
        Departure(listOf("87"), "Aldwych", emptyList(), start + minutesAway.minutes, status)

    private fun failWith(failure: TflFailure) {
        answer = { throw TflException(failure) }
    }

    private fun TestScope.board() = BoardViewModel(
        loadDepartures = { _, _ ->
            requests += currentTime / 1000
            answer()
        },
        loadLines = { _, _ -> served() },
        readLocation = {
            locationReadings++
            location
        },
        StreetWalks { _, _ ->
            walkRequests += currentTime / 1000
            walkAnswer()
        },
        settings,
        LineStatuses({ ids ->
            linesAskedFor += ids
            throw TflException(TflFailure.ServerError)
        }),
        now = { start + (currentTime / 1000).seconds },
    )

    private fun TestScope.show(board: BoardViewModel, stop: SavedStop = home): Job =
        backgroundScope.launch { board.show(stop) }.also { runCurrent() }

    private fun TestScope.wait(seconds: Int) {
        advanceTimeBy(seconds.seconds)
        runCurrent()
    }

    @Test
    fun `refreshes every 30 seconds while shown, stops when not, and refreshes at once when shown again`() = runTest {
        val board = board()
        val showing = show(board)
        wait(65)
        assertEquals(listOf(0L, 30L, 60L), requests)

        showing.cancelAndJoin()
        wait(100)
        assertEquals(3, requests.size)

        show(board)
        assertEquals(165L, requests.last())
        assertEquals(4, requests.size)
    }

    @Test
    fun `the status of the departures' lines is asked for, and its failure leaves the departures`() = runTest {
        val onTwoLines = bus.copy(lines = listOf("87", "88"), lineIds = listOf("87", "88"))
        answer = { listOf(onTwoLines, bus.copy(lineIds = listOf("87"))) }
        val board = board()
        show(board)

        assertEquals(setOf(setOf("87", "88")), linesAskedFor)
        assertEquals(LineStatus.Unavailable, board.statuses.value["87"])
        assertEquals(BoardState.Loaded(answer(), start), board.state.value!!.loaded)
        assertNull(board.state.value!!.failure)
    }

    @Test
    fun `without departures the status of the lines that serve the stop is asked for, once those are read`() = runTest {
        answer = { emptyList() }
        val works = served
        served = { throw TflException(TflFailure.Unreachable) }
        val board = board()
        show(board)
        assertTrue(board.state.value!!.servedFailed)
        assertEquals(emptySet<Set<String>>(), linesAskedFor)

        served = works
        wait(5)
        assertEquals(setOf(setOf("87")), linesAskedFor)
        assertEquals(works(), board.state.value!!.lines)
        assertEquals(false, board.state.value!!.servedFailed)
    }

    @Test
    fun `while TfL is down the last departures and their load time stay, and each retry waits longer`() = runTest {
        val board = board()
        show(board)
        failWith(TflFailure.ServerError)
        wait(400)

        assertEquals(listOf(0L, 30L, 35L, 45L, 65L, 105L, 185L, 345L), requests)
        val state = board.state.value!!
        assertEquals(BoardState.Loaded(listOf(bus), start), state.loaded)
        assertEquals(TflFailure.ServerError, state.failure)
    }

    @Test
    fun `a rate limit is waited out, and success ends the backoff`() = runTest {
        val board = board()
        failWith(TflFailure.RateLimited(15))
        show(board)
        wait(15)
        assertEquals(listOf(0L, 15L), requests)

        answer = { emptyList() }
        wait(30)
        assertEquals(listOf(0L, 15L, 45L), requests)
        assertEquals(BoardState.Loaded(emptyList(), start + 45.seconds), board.state.value!!.loaded)
        assertNull(board.state.value!!.failure)

        failWith(TflFailure.Unreachable)
        wait(35)
        assertEquals(listOf(0L, 15L, 45L, 75L, 80L), requests)
    }

    @Test
    fun `a rejected key is not retried until the board is shown again`() = runTest {
        val board = board()
        failWith(TflFailure.InvalidKey)
        val showing = show(board)
        wait(1000)
        assertEquals(listOf(0L), requests)
        assertEquals(TflFailure.InvalidKey, board.state.value!!.failure)

        showing.cancelAndJoin()
        answer = { listOf(bus) }
        show(board)

        assertNull(board.state.value!!.failure)
        assertEquals(listOf(bus), board.state.value!!.loaded!!.departures)
    }

    @Test
    fun `location is read once per showing, also for an exact walk time`() = runTest {
        val board = board()
        show(board, home).cancelAndJoin()
        assertEquals(1, locationReadings)

        val showing = show(board, work)
        wait(100)
        assertEquals(2, locationReadings)

        showing.cancelAndJoin()
        show(board, work)
        assertEquals(3, locationReadings)
        assertEquals("the walk was asked for without a position", emptyList<Long>(), walkRequests)
    }

    private val measured = home.copy(exactWalkSeconds = null)

    @Test
    fun `until TfL gives the walk, the board has its departures and an estimate`() = runTest {
        location = LocationResult.Found(here)
        walkAnswer = { throw TflException(TflFailure.Unreachable) }
        val board = board()
        show(board, measured)

        val state = board.state.value!!
        assertEquals(listOf(bus), state.loaded!!.departures)
        assertNull(state.failure)
        // 111.19 m in a straight line, 139 m by street.
        assertEquals(BoardState.Walk.Known(96), state.walk)

        wait(5)
        walkAnswer = { StreetWalk(here, 290.0, emptyList()) }
        wait(100)
        assertEquals(listOf(0L, 5L, 15L), walkRequests)
        assertEquals(BoardState.Walk.Known(200), board.state.value!!.walk)
    }

    @Test
    fun `when TfL has no walk, it is not asked again until the stop is shown again`() = runTest {
        location = LocationResult.Found(here)
        walkAnswer = { null }
        val board = board()
        val showing = show(board, measured)
        wait(1000)
        assertEquals(listOf(0L), walkRequests)
        assertEquals(BoardState.Walk.Known(96), board.state.value!!.walk)

        showing.cancelAndJoin()
        show(board, measured)
        assertEquals(2, walkRequests.size)
    }

    @Test
    fun `another stop never shows the departures of the one before`() = runTest {
        val board = board()
        show(board, home).cancelAndJoin()
        failWith(TflFailure.Unreachable)

        show(board, work)

        assertEquals(work, board.state.value!!.stop)
        assertNull(board.state.value!!.loaded)
    }

    @Test
    fun `shown again or edited while TfL is unreachable, a stop keeps its last departures and their load time`() = runTest {
        val board = board()
        show(board).cancelAndJoin()
        failWith(TflFailure.Unreachable)

        for (stop in listOf(home, home.copy(name = "Home, southbound", exactWalkSeconds = 300))) {
            wait(40)
            val showing = show(board, stop)

            val state = board.state.value!!
            assertEquals(BoardState.Loaded(listOf(bus), start), state.loaded)
            assertEquals(TflFailure.Unreachable, state.failure)
            assertEquals(BoardState.Walk.Known(stop.exactWalkSeconds!!), state.walk)
            showing.cancelAndJoin()
        }
    }

    @Test
    fun `shown again after a failure, a stop keeps the failure until TfL answers`() = runTest {
        val board = board()
        val showing = show(board)
        failWith(TflFailure.Unreachable)
        wait(30)
        showing.cancelAndJoin()

        val reply = CompletableDeferred<List<Departure>>()
        answer = { reply.await() }
        show(board)
        assertEquals(BoardState.Loaded(listOf(bus), start), board.state.value!!.loaded)
        assertEquals(TflFailure.Unreachable, board.state.value!!.failure)

        reply.complete(listOf(bus))
        runCurrent()
        assertNull(board.state.value!!.failure)
    }

    @Test
    fun `departures already gone are dropped, but not a delayed train past its scheduled time`() = runTest {
        val delayed = departure(-2, Departure.Status.NoEstimate)
        answer = { listOf(departure(-3), delayed, departure(-1, Departure.Status.Cancelled), bus) }
        val board = board()
        show(board)

        assertEquals(listOf(delayed, bus), board.state.value!!.loaded!!.departures)
    }

    @Test
    fun `a changed buffer reaches the board while it is shown`() = runTest {
        val board = board()
        show(board)
        settings.value = settings.value.copy(bufferSeconds = 120)
        runCurrent()

        assertEquals(120, board.state.value!!.settings!!.bufferSeconds)
    }

    @Test
    fun `after a restart the board has the saved stop, judged with the changed pace`() = runBlocking {
        val cipher = testCipher()
        val stop = work.copy(entryOverheadSeconds = 0)

        suspend fun run(use: suspend (SavedStopDao, SettingsStore) -> Unit) {
            val database = LeaveNowDatabase.open(ApplicationProvider.getApplicationContext(), cipher) { CopyWithoutEncrypting }
            val storage = CoroutineScope(Dispatchers.IO + Job())
            val dataStore = PreferenceDataStoreFactory.create(scope = storage) {
                folder.root.resolve("settings.preferences_pb")
            }
            use(database.savedStops(), SettingsStore(dataStore, cipher))
            storage.coroutineContext[Job]!!.cancelAndJoin()
            database.close()
        }

        run { stops, store ->
            stops.save(stop)
            store.save(settings.value.copy(activeProfile = PaceProfile.Brisk), keyChanged = false)
        }
        run { stops, store ->
            // 111.19 m in a straight line, 139 m by street: 80 s at 1.75 m/s and 96 s at 1.45 m/s.
            val location = LocationResult.Found(Coordinates(stop.latitude + 0.001, stop.longitude))
            val board = BoardViewModel(
                loadDepartures = { _, _ -> emptyList() },
                loadLines = { _, _ -> emptyList() },
                readLocation = { location },
                StreetWalks { _, _ -> null },
                store.settings,
                LineStatuses({ emptyMap() }),
            )
            val showing = launch { board.show(stops.observeAll().first().single()) }

            val state = withTimeout(10_000) {
                board.state.filterNotNull().first { it.walk is BoardState.Walk.Known }
            }

            assertEquals(stop, state.stop)
            assertEquals(BoardState.Walk.Known(80), state.walk)
            showing.cancelAndJoin()
        }
    }

    @Test
    fun `a retry never comes sooner than TfL asks, nor sooner than the one before`() {
        assertEquals(60.seconds, nextRetry(20.seconds, TflFailure.RateLimited(60)))
        assertTrue(nextRetry(60.seconds, TflFailure.RateLimited(15)) > 60.seconds)
    }
}
