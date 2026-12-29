package net.interstellarai.leavenow.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.journey.JourneyScreen
import net.interstellarai.leavenow.journey.JourneyViewModel
import net.interstellarai.leavenow.journey.RecentPlaces
import net.interstellarai.leavenow.journey.briskSettings
import net.interstellarai.leavenow.journey.receivedPlace
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.stops.PlacesInMemory
import net.interstellarai.leavenow.stops.SavedPlaces
import net.interstellarai.leavenow.tfl.LineStatuses
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.tfl.london
import net.interstellarai.leavenow.tfl.respondJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDateTime

/** The scenarios of "An address from another app". */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h2000dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AddressFromAnotherAppTest {
    @get:Rule
    val shown = ShownTexts()

    private fun string(id: Int, vararg args: Any) = RuntimeEnvironment.getApplication().getString(id, *args)

    /** A place that TfL calls [name]. */
    private class Known(val name: String, val latitude: Double, val longitude: Double) {
        val json = """"commonName":"$name","icsCode":"99999997","lat":$latitude,"lon":$longitude"""
    }

    private val requests = mutableListOf<Url>()

    /** By the Victoria line in half an hour, from [start]. */
    private fun journey(start: Known): String {
        val leaves = LocalDateTime.now(london).plusMinutes(30)
        return """{"journeys":[{"startDateTime":"$leaves","arrivalDateTime":"${leaves.plusMinutes(30)}","legs":[
            {"mode":{"id":"tube"},"instruction":{"summary":"Victoria line to B"},
             "departureTime":"$leaves","arrivalTime":"${leaves.plusMinutes(30)}",
             "departurePoint":{${start.json},"naptanId":"A1","individualStopId":"A1"},
             "arrivalPoint":{"commonName":"B","naptanId":"B1","individualStopId":"B1"},
             "routeOptions":[{"lineIdentifier":{"id":"victoria","name":"Victoria"}}]}]}]}"""
    }

    /** Opened by [intent] at 51.5,-0.1. TfL takes a text for [places]: for the one, or for any of several. */
    private fun opened(intent: Intent, places: Map<String, List<Known>> = emptyMap()): JourneyViewModel {
        val engine = MockEngine(
            MockEngineConfig().apply {
                dispatcher = Dispatchers.Main
                addHandler { request ->
                    requests += request.url
                    val start = request.url.segments.getOrNull(2)
                    val found = places[start].orEmpty()
                    when {
                        "/Search" in request.url.encodedPath -> respondJson("""{"matches":[]}""")
                        start == HERE -> respondJson(journey(Known("Here", 51.5, -0.1)))
                        found.size == 1 -> respondJson(journey(found.single()))
                        else -> respond(
                            """{"fromLocationDisambiguation":{"disambiguationOptions":[${
                                found.joinToString { """{"matchQuality":1000,"place":{${it.json}}}""" }
                            }]}}""",
                            HttpStatusCode.MultipleChoices,
                        )
                    }
                }
            },
        )
        return JourneyViewModel(
            TflClient(engine),
            { LocationResult.Found(Coordinates(51.5, -0.1)) },
            flowOf(briskSettings),
            flowOf(emptyList()),
            SavedPlaces(PlacesInMemory()) { true },
            RecentPlaces({ null }, {}),
            LineStatuses({ emptyMap() }),
        ).apply {
            open(intent.receivedPlace()!!)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun location(address: String) = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(address)}"))

    private fun nodes(journey: JourneyViewModel): List<SemanticsNode> = shown.nodes {
        val state by journey.state.collectAsState()
        CompositionLocalProvider(LocalInspectionMode provides true) { JourneyScreen(state, journey, {}, {}) }
    }

    private val journeysAskedFor get() = requests.filter { it.segments.getOrNull(2) == HERE }

    /** The ways from the current location to [name] at [position], leaving now. */
    private fun assertShowsWays(name: String, position: String, nodes: List<SemanticsNode>) {
        val texts = nodes.mapNotNull { it.text }
        val current = string(R.string.journey_from_place, string(R.string.journey_current_location))
        val expected = listOf(current, name, string(R.string.journey_leaving_now))
        assertTrue("$texts", texts.containsAll(expected))
        val way = nodes.single { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton }
        assertTrue("${way.texts()}", "Victoria" in way.texts())

        val asked = journeysAskedFor.map { listOf(it.segments.last(), it.parameters["date"], it.parameters["time"]) }
        assertEquals(setOf(listOf(position, null, null)), asked.toSet())
    }

    @Test
    fun `location of a calendar event - the ways there from here are shown, leaving now`() {
        val address = "12 Example Rd, London NW5 9ZZ"
        val journey = opened(
            location(address),
            mapOf(
                "NW5 9ZZ" to listOf(Known("NW5 9ZZ", 51.5402, -0.1431)),
                address to listOf(Known("12 EXAMPLE ROAD, Camden (London)", 51.5405, -0.1431)),
            ),
        )

        assertShowsWays("12 EXAMPLE ROAD", "51.540500,-0.143100", nodes(journey))
    }

    @Test
    fun `more than one match - both are listed, and choosing one shows the ways there`() {
        val hills = listOf(
            Known("Camden (London), MOCK HILL", 51.5533, -0.1501),
            Known("Croydon (London), MOCK HILL", 51.3801, -0.0912),
        )
        val journey = opened(location("Mock Hill"), mapOf("Mock Hill" to hills))
        val listed = nodes(journey)
        fun inBorough(borough: String) = listed.single { borough in it.text.orEmpty() }
        inBorough("Camden")
        assertEquals(emptyList<Url>(), journeysAskedFor)

        inBorough("Croydon").press()

        assertShowsWays("MOCK HILL", "51.380100,-0.091200", nodes(journey))
    }

    @Test
    fun `not an address - the search is shown with the text in it, and says that nothing was found`() {
        val selected = Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain")
            .putExtra(Intent.EXTRA_PROCESS_TEXT, "Meeting room 3")
        val nodes = nodes(opened(selected))

        assertEquals(listOf("Meeting room 3"), nodes.entered())
        assertTrue(nodes.any { it.text == string(R.string.search_nothing_found) })
    }

    private companion object {
        const val HERE = "51.500000,-0.100000"
    }
}
