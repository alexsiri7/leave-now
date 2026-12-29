package net.interstellarai.leavenow.ui

import android.app.Application
import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalInspectionMode
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.journey.JourneyScreen
import net.interstellarai.leavenow.journey.JourneyViewModel
import net.interstellarai.leavenow.journey.RecentPlaces
import net.interstellarai.leavenow.journey.Place
import net.interstellarai.leavenow.journey.briskSettings
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.stops.Board
import net.interstellarai.leavenow.stops.BoardViewModel
import net.interstellarai.leavenow.stops.BootClockTime
import net.interstellarai.leavenow.stops.PlacesInMemory
import net.interstellarai.leavenow.stops.SavedPlaces
import net.interstellarai.leavenow.stops.SavedStop
import net.interstellarai.leavenow.stops.SavedStopDao
import net.interstellarai.leavenow.stops.StreetWalks
import net.interstellarai.leavenow.stops.WalkRecording
import net.interstellarai.leavenow.stops.WalkRecordingViewModel
import net.interstellarai.leavenow.storage.EncryptedFile
import net.interstellarai.leavenow.storage.testCipher
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.Disruption
import net.interstellarai.leavenow.tfl.Line
import net.interstellarai.leavenow.tfl.LineStatuses
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.fixture
import net.interstellarai.leavenow.tfl.respondJson
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LineStatusOnScreensTest {
    @get:Rule
    val shown = ShownTexts()

    @get:Rule
    val folder = TemporaryFolder()

    private val severe = "Severe Delays"
    private val reason = "Severe delays due to an earlier signal failure at Brixton."
    private val stop = SavedStop("940GZZLUOXC", "Oxford Circus", 51.5, -0.1, TransportMode.TUBE, 200, 0)
    private val victoria = Line(TransportMode.TUBE, "Victoria", "victoria")
    private val train = Departure(
        listOf("Victoria"), "Brixton", emptyList(), Clock.System.now() + 7.minutes, lineIds = listOf("victoria"),
    )

    private val disrupted = LineStatuses({ ids -> ids.associateWith { listOf(Disruption(severe, reason)) } })
    private val failing = LineStatuses({ throw TflException(TflFailure.Unreachable) })

    private fun string(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private object NoDao : SavedStopDao {
        override fun observeAll(): Flow<List<SavedStop>> = flowOf(emptyList())
        override suspend fun find(naptanId: String): SavedStop? = null
        override suspend fun save(stop: SavedStop) = Unit
        override suspend fun setExactWalk(naptanId: String, seconds: Int) = Unit
        override suspend fun remove(naptanId: String) = Unit
    }

    private fun board(
        statuses: LineStatuses,
        departures: List<Departure>,
        lines: () -> List<Line> = { listOf(victoria) },
    ): Set<String> {
        val board = BoardViewModel(
            loadDepartures = { _, _ -> departures },
            loadLines = { _, _ -> lines() },
            readLocation = { LocationResult.Refused },
            StreetWalks { _, _ -> null },
            flowOf(briskSettings),
            statuses,
        )
        val file = EncryptedFile("walk", WalkRecording.serializer(), { folder.root }, testCipher())
        val recording = WalkRecordingViewModel(file, NoDao, flowOf(emptyList())) { BootClockTime(1, 1.hours) }
        return shown {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                Board(stop, board, recording, {}, {}, {}, {})
            }
        }.keys
    }

    private fun journeys(statuses: LineStatuses): Set<String> {
        val engine = MockEngine(
            MockEngineConfig().apply {
                dispatcher = Dispatchers.Main
                // Ahead, because the ways that it is too late for are not shown.
                val journeys = fixture("journey-coordinates").replace(Regex("""\b20\d\d-"""), "2096-")
                addHandler { respondJson(if ("/Journey/" in it.url.encodedPath) journeys else "[]") }
            },
        )
        val journey = JourneyViewModel(
            TflClient(engine),
            { LocationResult.Found(Coordinates(51.5, -0.1)) },
            flowOf(briskSettings),
            flowOf(emptyList()),
            SavedPlaces(PlacesInMemory()) { true },
            RecentPlaces({ null }, {}),
            statuses,
        )
        journey.choosePlace(Place.Named("Tower", Coordinates(51.5078, -0.078)))
        shadowOf(Looper.getMainLooper()).idle()
        return shown {
            // A fixed state would leave the progress indicator turning, and the test would never end.
            val state by journey.state.collectAsState()
            CompositionLocalProvider(LocalInspectionMode provides true) { JourneyScreen(state, journey, {}, {}) }
        }.keys
    }

    private val details get() = string(R.string.line_status_show_all)

    private fun assertShows(texts: Set<String>, vararg expected: String) =
        assertTrue("$texts", texts.containsAll(expected.toList()))

    @Test
    fun `a board shows severe delays, with TfL's reason behind a tap`() =
        assertShows(board(disrupted, listOf(train)), "Brixton", severe, details)

    @Test
    fun `a board gives the walk and the buffer in minutes`() =
        assertShows(board(disrupted, listOf(train)), "Walk time 4 min, plus 1 min buffer.")

    @Test
    fun `a board says that line status is unavailable when the status request fails`() =
        assertShows(board(failing, listOf(train)), "Brixton", string(R.string.line_status_unavailable))

    @Test
    fun `a board without departures shows the disruption of a line that serves the stop`() =
        assertShows(board(disrupted, emptyList()), string(R.string.board_empty), "Victoria", severe, details)

    @Test
    fun `a board says that status is unavailable for other lines when the lines at the stop cannot be read`() {
        val texts = board(disrupted, listOf(train), lines = { throw TflException(TflFailure.Unreachable) })
        assertShows(texts, severe, string(R.string.line_status_others_unavailable))
    }

    @Test
    fun `journeys show severe delays, with TfL's reason behind a tap`() = assertShows(journeys(disrupted), severe, details)

    @Test
    fun `journeys say that line status is unavailable when the status request fails`() =
        assertShows(journeys(failing), string(R.string.line_status_unavailable))
}
