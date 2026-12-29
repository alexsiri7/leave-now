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
import kotlinx.coroutines.flow.flowOf
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.journey.JourneyScreen
import net.interstellarai.leavenow.journey.JourneyViewModel
import net.interstellarai.leavenow.journey.Place
import net.interstellarai.leavenow.journey.RecentPlaces
import net.interstellarai.leavenow.journey.briskSettings
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.stops.PlacesInMemory
import net.interstellarai.leavenow.stops.SavedPlaces
import net.interstellarai.leavenow.tfl.Disruption
import net.interstellarai.leavenow.tfl.LineStatuses
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.fixture
import net.interstellarai.leavenow.tfl.respondJson
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LineStatusOnScreensTest {
    @get:Rule
    val shown = ShownTexts()

    private val severe = "Severe Delays"
    private val reason = "Severe delays due to an earlier signal failure at Brixton."
    private val disrupted = LineStatuses({ ids -> ids.associateWith { listOf(Disruption(severe, reason)) } })
    private val failing = LineStatuses({ throw TflException(TflFailure.Unreachable) })

    private fun string(id: Int) = RuntimeEnvironment.getApplication().getString(id)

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
    fun `journeys show severe delays, with TfL's reason behind a tap`() = assertShows(journeys(disrupted), severe, details)

    @Test
    fun `journeys say that line status is unavailable when the status request fails`() =
        assertShows(journeys(failing), string(R.string.line_status_unavailable))
}
