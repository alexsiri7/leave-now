package net.interstellarai.leavenow.stops

import android.app.Application
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import net.interstellarai.leavenow.storage.StorageCipher
import net.interstellarai.leavenow.storage.testSecretKey
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.fixture
import net.interstellarai.leavenow.tfl.respondJson
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.ProviderException
import java.util.concurrent.Executors

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class StopsViewModelTest {
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val secretKey = testSecretKey()
    private var keystoreFails = false
    private val cipher = StorageCipher { if (keystoreFails) throw ProviderException("Keystore failed") else secretKey }
    private lateinit var database: LeaveNowDatabase
    private lateinit var viewModel: StopsViewModel

    private val fixtures = mapOf(
        "/StopPoint/Search" to "search-canary-wharf",
        "/StopPoint/HUBCAW" to "stop-point-canary-wharf-hub",
        "/StopPoint/490000038F" to "stop-point-bus-stop",
        "/StopPoint/910GLIVST" to "stop-point-liverpool-street-hub",
    )
    private var engine = MockEngine { respondJson(fixture(fixtures.getValue(it.url.encodedPath))) }

    @Before
    fun start() {
        Dispatchers.setMain(main)
        launchApp()
    }

    @After
    fun stop() {
        quitApp()
        Dispatchers.resetMain()
        main.close()
    }

    private fun launchApp(wrapDao: (SavedStopDao) -> SavedStopDao = { it }) {
        database = LeaveNowDatabase.open(ApplicationProvider.getApplicationContext(), cipher) { CopyWithoutEncrypting }
        viewModel = StopsViewModel(wrapDao(database.savedStops()), TflClient(engine))
    }

    private fun quitApp() {
        runBlocking { viewModel.viewModelScope.coroutineContext.job.cancelAndJoin() }
        database.close()
    }

    private fun restart(wrapDao: (SavedStopDao) -> SavedStopDao = { it }) {
        quitApp()
        launchApp(wrapDao)
    }

    private fun act(action: StopsViewModel.() -> Unit) =
        runBlocking { withContext(Dispatchers.Main) { viewModel.action() } }

    private fun awaitState(condition: (StopsState) -> Boolean): StopsState =
        runBlocking { withTimeout(10_000) { viewModel.state.first(condition) } }

    private inline fun <reified S : Screen> awaitScreen(crossinline condition: (S) -> Boolean = { true }): S =
        awaitState { state -> (state.screen as? S)?.let { condition(it) } == true }.screen as S

    private fun awaitSaved(condition: (List<SavedStop>) -> Boolean): List<SavedStop> =
        awaitState { it.savedStops?.let(condition) == true }.savedStops!!

    private fun storedStops(): List<SavedStop> = runBlocking { database.savedStops().observeAll().first() }

    private fun search(query: String = "Canary Wharf"): Screen.Search {
        act {
            openSearch()
            changeQuery(query)
            search()
        }
        return awaitScreen { it.status is Screen.Search.Status.Results || it.status is Screen.Search.Status.Failed }
    }

    private fun openResult(id: String) {
        val results = search().status as Screen.Search.Status.Results
        act { openResult(results.results.first().copy(id = id)) }
    }

    private fun openOption(resultId: String, stopId: String, mode: TransportMode): Screen.Edit {
        openResult(resultId)
        val options = awaitScreen<Screen.Choose> { it.status is Screen.Choose.Status.Options }
            .status as Screen.Choose.Status.Options
        act { chooseOption(options.options.single { it.naptanId == stopId && it.mode == mode }) }
        return awaitScreen()
    }

    private fun saveHomeStop() {
        openResult("490000038F")
        awaitScreen<Screen.Edit>()
        act {
            changeName(" Home, southbound ")
            save()
        }
        awaitSaved { it.isNotEmpty() }
    }

    @Test
    fun `saving the home stop - it is listed under its name after a restart`() {
        saveHomeStop()

        restart()

        assertEquals(
            listOf(SavedStop("490000038F", "Home, southbound", 51.50547, -0.02091, TransportMode.BUS, null, 0)),
            awaitSaved { true },
        )
    }

    @Test
    fun `edits survive a restart, and the exact walk time can be cleared`() {
        saveHomeStop()
        act {
            editSaved(state.value.savedStops!!.single())
            changeName("Home")
            changeExactWalk("200")
            changeEntryOverhead("15")
            save()
        }
        awaitSaved { it.single().name == "Home" }

        restart()

        val edited = awaitSaved { true }.single()
        assertEquals(listOf("Home", 200, 15), listOf(edited.name, edited.exactWalkSeconds, edited.entryOverheadSeconds))

        act {
            editSaved(edited)
            changeExactWalk("")
            save()
        }
        assertNull(awaitSaved { it.single() != edited }.single().exactWalkSeconds)
    }

    @Test
    fun `a removed stop is gone after a restart`() {
        saveHomeStop()
        act {
            editSaved(state.value.savedStops!!.single())
            remove()
        }
        awaitSaved { it.isEmpty() }

        restart()

        assertEquals(emptyList<SavedStop>(), awaitSaved { true })
    }

    @Test
    fun `editing from the board returns to it, and removing returns to the list`() {
        saveHomeStop()
        val stop = viewModel.state.value.savedStops!!.single()
        val board = Screen.Board(stop.naptanId)
        fun screenAfter(action: StopsViewModel.() -> Unit): Screen? {
            act {
                openBoard(stop)
                editSaved(stop)
                action()
            }
            return viewModel.state.value.screen
        }

        assertEquals(board, screenAfter { back() })
        assertEquals(board, screenAfter { save() })
        assertEquals(Screen.Saved, screenAfter { remove() })
    }

    @Test
    fun `all five modes are saved with their default entry overhead`() {
        openOption("HUBCAW", "490016668K", TransportMode.BUS)
        act { save() }
        openOption("HUBCAW", "940GZZLUCYF", TransportMode.TUBE)
        act { save() }
        openOption("HUBCAW", "940GZZDLCAN", TransportMode.DLR)
        act { save() }
        openOption("HUBCAW", "910GCANWHRF", TransportMode.ELIZABETH_LINE)
        act { save() }
        openOption("910GLIVST", "910GLIVST", TransportMode.OVERGROUND)
        act { save() }
        awaitSaved { it.size == 5 }

        restart()

        assertEquals(
            mapOf(
                TransportMode.BUS to 0,
                TransportMode.TUBE to 90,
                TransportMode.DLR to 0,
                TransportMode.ELIZABETH_LINE to 0,
                TransportMode.OVERGROUND to 0,
            ),
            awaitSaved { true }.associate { it.mode to it.entryOverheadSeconds },
        )
    }

    @Test
    fun `choosing a stop that is already saved keeps its name and times, and takes the chosen mode`() {
        openOption("910GLIVST", "910GLIVST", TransportMode.OVERGROUND)
        act {
            changeName("Work")
            changeExactWalk("300")
            changeEntryOverhead("60")
            save()
        }
        awaitSaved { it.isNotEmpty() }

        val edit = openOption("910GLIVST", "910GLIVST", TransportMode.ELIZABETH_LINE)

        assertEquals(TransportMode.OVERGROUND, edit.savedMode)
        assertEquals(TransportMode.ELIZABETH_LINE, edit.mode)
        assertEquals(listOf("Work", "300", "60"), listOf(edit.name, edit.exactWalkSeconds, edit.entryOverheadSeconds))
    }

    @Test
    fun `a database that cannot be unlocked is reported, and closes a search opened before that was known`() {
        saveHomeStop()
        keystoreFails = true
        val searchIsOpen = CompletableDeferred<Unit>()

        restart { dao ->
            object : SavedStopDao by dao {
                override fun observeAll() = flow {
                    searchIsOpen.await()
                    emitAll(dao.observeAll())
                }
            }
        }
        act { openSearch() }
        searchIsOpen.complete(Unit)

        assertEquals(Screen.Saved, awaitState { it.savedStopsLocked }.screen)
    }

    @Test
    fun `a database that cannot be unlocked does not open the saved stops`() {
        saveHomeStop()
        keystoreFails = true
        restart()

        assertNull(awaitState { it.savedStopsLocked }.screen)
    }

    @Test
    fun `back from the saved stops closes them`() {
        act { open() }
        assertEquals(Screen.Saved, viewModel.state.value.screen)
        act { back() }
        assertNull(viewModel.state.value.screen)
    }

    /** The saved list never loads. */
    private class UnansweredList(dao: SavedStopDao) : SavedStopDao by dao {
        override fun observeAll(): Flow<List<SavedStop>> = flow { awaitCancellation() }
    }

    @Test
    fun `a stop being opened when the database turns out to be locked is abandoned`() {
        val lockedLookup = { dao: SavedStopDao ->
            object : SavedStopDao by UnansweredList(dao) {
                override suspend fun find(naptanId: String) =
                    throw DatabaseLockedException(ProviderException("Keystore failed"))
            }
        }

        restart(lockedLookup)
        openResult("490000038F") // Its only option is opened at once.
        assertEquals(Screen.Saved, awaitState { it.savedStopsLocked }.screen)

        restart(lockedLookup)
        openResult("HUBCAW")
        val options = awaitScreen<Screen.Choose> { it.status is Screen.Choose.Status.Options }
            .status as Screen.Choose.Status.Options
        act { chooseOption(options.options.first()) }
        assertEquals(Screen.Saved, awaitState { it.savedStopsLocked }.screen)
    }

    @Test
    fun `a saved stop opened from a search before the saved list has loaded keeps its name and times`() {
        saveHomeStop()
        openOption("910GLIVST", "910GLIVST", TransportMode.OVERGROUND)
        act {
            changeName("Work")
            changeExactWalk("300")
            changeEntryOverhead("60")
            save()
        }
        awaitSaved { it.size == 2 }

        restart(::UnansweredList)

        openResult("490000038F")
        val onlyOption = awaitScreen<Screen.Edit>()
        assertEquals("Home, southbound", onlyOption.name)
        assertEquals(TransportMode.BUS, onlyOption.savedMode)

        val chosen = openOption("910GLIVST", "910GLIVST", TransportMode.OVERGROUND)
        assertEquals(TransportMode.OVERGROUND, chosen.savedMode)
        assertEquals(
            listOf("Work", "300", "60"),
            listOf(chosen.name, chosen.exactWalkSeconds, chosen.entryOverheadSeconds),
        )
        assertNull(viewModel.state.value.savedStops)
    }

    @Test
    fun `two directions of one bus stop saved with their default names can be told apart`() {
        openOption("HUBCAW", "490016668K", TransportMode.BUS)
        act { save() }
        openOption("HUBCAW", "490016668L", TransportMode.BUS)
        act { save() }

        assertEquals(
            listOf(
                "Canary Wharf Station, Stop K, towards Limehouse",
                "Canary Wharf Station, Stop L, towards Island Gardens",
            ),
            awaitSaved { it.size == 2 }.map { it.name },
        )
    }

    @Test
    fun `an invalid field is not saved`() {
        saveHomeStop()
        val before = storedStops()
        val invalidEdits = listOf<StopsViewModel.() -> Unit>(
            { changeName("  ") },
            { changeExactWalk("3.5") },
            { changeExactWalk("-1") },
            { changeExactWalk("3601") },
            { changeEntryOverhead("") },
            { changeEntryOverhead("-1") },
            { changeEntryOverhead("3601") },
        )
        invalidEdits.forEach { edit ->
            act {
                editSaved(before.single())
                edit()
                save()
            }
            assertTrue((viewModel.state.value.screen as Screen.Edit).showErrors)
        }
        assertEquals(before, storedStops())
    }

    @Test
    fun `a rate-limited search says so, and searching again works`() {
        var limited = true
        engine = MockEngine {
            if (limited) {
                respond("{}", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "15"))
            } else {
                respondJson(fixture("search-canary-wharf"))
            }
        }
        restart()

        assertEquals(Screen.Search.Status.Failed(TflFailure.RateLimited(15)), search().status)

        limited = false
        assertTrue(search().status is Screen.Search.Status.Results)
    }

    /** A request that is never answered. */
    private class HangingRequest {
        private val started = CompletableDeferred<Unit>()
        private val cancelled = CompletableDeferred<Unit>()

        suspend fun hang(): Nothing {
            started.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                cancelled.complete(Unit)
            }
        }

        fun awaitStarted() = runBlocking { withTimeout(10_000) { started.await() } }

        fun awaitCancelled() = runBlocking { withTimeout(10_000) { cancelled.await() } }
    }

    @Test
    fun `going back abandons the request in flight`() {
        val request = HangingRequest()
        engine = MockEngine {
            if (it.url.encodedPath != "/StopPoint/Search") request.hang()
            respondJson(fixture("search-canary-wharf"))
        }
        restart()
        openResult("HUBCAW")
        request.awaitStarted()

        act { back() }

        request.awaitCancelled()
        assertTrue(viewModel.state.value.screen is Screen.Search)
    }

    @Test
    fun `closing abandons the request in flight, so that its answer opens nothing`() {
        val request = HangingRequest()
        engine = MockEngine {
            if (it.url.encodedPath != "/StopPoint/Search") request.hang()
            respondJson(fixture("search-canary-wharf"))
        }
        restart()
        openResult("HUBCAW")
        request.awaitStarted()

        act { close() }

        request.awaitCancelled()
        assertNull(viewModel.state.value.screen)
    }

    @Test
    fun `going back abandons the option being opened`() {
        val lookup = HangingRequest()
        restart { dao ->
            object : SavedStopDao by dao {
                override suspend fun find(naptanId: String) = lookup.hang()
            }
        }
        openResult("HUBCAW")
        val options = awaitScreen<Screen.Choose> { it.status is Screen.Choose.Status.Options }
            .status as Screen.Choose.Status.Options
        act { chooseOption(options.options.first()) }
        lookup.awaitStarted()

        act { back() }

        lookup.awaitCancelled()
        assertTrue(viewModel.state.value.screen is Screen.Search)
    }

    @Test
    fun `a new search abandons the one before it`() {
        val request = HangingRequest()
        engine = MockEngine {
            if (it.url.parameters["query"] == "Canary") request.hang()
            respondJson(fixture("search-canary-wharf"))
        }
        restart()
        act {
            openSearch()
            changeQuery("Canary")
            search()
        }
        request.awaitStarted()

        act {
            changeQuery("Canary Wharf")
            search()
        }

        request.awaitCancelled()
        awaitScreen<Screen.Search> { it.status is Screen.Search.Status.Results }
    }
}
