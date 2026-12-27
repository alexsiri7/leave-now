package net.interstellarai.leavenow.ui

import android.app.Application
import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.flow.flowOf
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.journey.End
import net.interstellarai.leavenow.journey.JourneyScreen
import net.interstellarai.leavenow.journey.JourneyState
import net.interstellarai.leavenow.journey.JourneyViewModel
import net.interstellarai.leavenow.journey.Lookup
import net.interstellarai.leavenow.journey.PlaceSearch
import net.interstellarai.leavenow.journey.Screen
import net.interstellarai.leavenow.journey.briskSettings
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.tfl.AddressResult
import net.interstellarai.leavenow.tfl.LineStatuses
import net.interstellarai.leavenow.tfl.StopSearchResult
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.respondJson
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w320dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlacePickerTest {
    @get:Rule
    val shown = ShownTexts()

    private fun string(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private val somewhere = Coordinates(51.5, -0.1)
    private val stop = StopSearchResult("490000129D", "High Street", listOf(TransportMode.BUS), null, somewhere)
    private val street = AddressResult("HIGH STREET", "Barnet", AddressResult.Kind.Street, somewhere)
    private val failed = Lookup.Failed(TflFailure.ServerError)

    private fun shownFor(search: PlaceSearch, fontScale: Float = 1f) = shown(fontScale) {
        val viewModel = JourneyViewModel(
            TflClient(MockEngine { respondJson("[]") }),
            { LocationResult.Refused },
            flowOf(briskSettings),
            flowOf(emptyList()),
            LineStatuses({ emptyMap() }),
        )
        val picking = Screen.PickPlace(Screen.Endpoints(), End.To, "High Street", search)
        JourneyScreen(JourneyState(screen = picking), viewModel, {}, {})
    }

    @Test
    fun `a long list hides neither what is missing nor its own start, also with large text`() {
        val search = PlaceSearch(Lookup.Found(List(50) { stop.copy(name = "Stop $it") }), failed)
        for (fontScale in listOf(1f, 2f)) {
            val texts = shownFor(search, fontScale)

            for (text in listOf("Stop 0", string(R.string.search_addresses_failed), string(R.string.failure_server_error))) {
                val node = texts.getValue(text)
                assertEquals("$text at $fontScale", node.size.height.toFloat(), node.boundsInRoot.height)
            }
        }
    }

    @Test
    fun `what neither, one or both of the lookups found is told apart`() {
        val none = Lookup.Found(emptyList<Nothing>())
        val stops = Lookup.Found(listOf(stop))
        val addresses = Lookup.Found(listOf(street))
        val address = "Street · Barnet"
        val nothing = string(R.string.search_nothing_found)
        val noStops = string(R.string.search_no_matches)
        val noAddresses = string(R.string.search_no_addresses)
        val stopsFailed = string(R.string.search_stops_failed)
        val addressesFailed = string(R.string.search_addresses_failed)
        val reason = string(R.string.failure_server_error)
        val told = setOf("Bus", address, nothing, noStops, noAddresses, stopsFailed, addressesFailed, reason)

        for ((search, expected) in listOf(
            PlaceSearch(stops, addresses) to setOf("Bus", address),
            PlaceSearch(none, addresses) to setOf(address),
            PlaceSearch(none, none) to setOf(nothing),
            PlaceSearch(stops, failed) to setOf("Bus", addressesFailed, reason),
            PlaceSearch(none, failed) to setOf(noStops, addressesFailed, reason),
            PlaceSearch(failed, addresses) to setOf(address, stopsFailed, reason),
            PlaceSearch(failed, none) to setOf(noAddresses, stopsFailed, reason),
            PlaceSearch(failed, failed) to setOf(reason),
        )) {
            assertEquals("$search", expected, shownFor(search).keys intersect told)
        }
    }
}
