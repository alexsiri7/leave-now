package net.interstellarai.leavenow.ui

import android.app.Application
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.flow.flowOf
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.journey.End
import net.interstellarai.leavenow.journey.JourneyScreen
import net.interstellarai.leavenow.journey.JourneyState
import net.interstellarai.leavenow.journey.JourneyViewModel
import net.interstellarai.leavenow.journey.RecentPlaces
import net.interstellarai.leavenow.journey.Lookup
import net.interstellarai.leavenow.journey.Place
import net.interstellarai.leavenow.journey.PlaceSearch
import net.interstellarai.leavenow.journey.PlanningStatus
import net.interstellarai.leavenow.journey.RecentPlace
import net.interstellarai.leavenow.journey.Screen
import net.interstellarai.leavenow.journey.TimeForm
import net.interstellarai.leavenow.journey.Trip
import net.interstellarai.leavenow.journey.briskSettings
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.stops.FixedPlace
import net.interstellarai.leavenow.stops.PlacesInMemory
import net.interstellarai.leavenow.stops.SaveResult
import net.interstellarai.leavenow.stops.SavedPlace
import net.interstellarai.leavenow.stops.SavedPlaces
import net.interstellarai.leavenow.tfl.AddressResult
import net.interstellarai.leavenow.tfl.ChosenTime
import net.interstellarai.leavenow.tfl.LineStatuses
import net.interstellarai.leavenow.tfl.StopSearchResult
import net.interstellarai.leavenow.tfl.StopService
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.respondJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w320dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlacePickerTest {
    @get:Rule
    val shown = ShownTexts()

    private fun string(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private val somewhere = Coordinates(51.5, -0.1)
    private val bus = StopService(listOf(TransportMode.BUS))
    private val stop = StopSearchResult("490000129D", "High Street", bus, null, somewhere)
    private val street = AddressResult("HIGH STREET", "Barnet", AddressResult.Kind.Street, somewhere)
    private val failed = Lookup.Failed(TflFailure.ServerError)

    private fun shownFor(search: PlaceSearch) = shown { Picker(search) }

    /** What each row says below its name, in order, for those that are served by bus. */
    private fun busDetails(search: PlaceSearch) = shown.nodes { Picker(search) }
        .mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.single()?.text }.filter { it.startsWith("Bus") }

    @Composable
    private fun Picker(search: PlaceSearch) =
        Journey(JourneyState(screen = picking.copy(query = "High Street", search = search)))

    private lateinit var shownModel: JourneyViewModel

    @Composable
    private fun Journey(state: JourneyState) {
        val viewModel = JourneyViewModel(
            TflClient(MockEngine { respondJson("[]") }),
            { LocationResult.Refused },
            flowOf(briskSettings),
            SavedPlaces(PlacesInMemory()) { true },
            RecentPlaces({ null }, {}),
            LineStatuses({ emptyMap() }),
        )
        shownModel = viewModel
        JourneyScreen(state, viewModel, {}, {})
    }

    private val picking =
        Screen.PickPlace(Screen.GetTo(), Trip(to = Place.Named("Tower", somewhere)), End.To)
    private val gym = SavedPlace("1", "Gym", "56 MOCK LANE, Lambeth (London)", 51.4613, -0.1157)

    private val work = gym.copy(id = FixedPlace.WORK.id, name = "Work", address = "34 SAMPLE STREET")

    /** Tall, because a list has only the rows that are on the screen. */
    @Test
    @Config(qualifiers = "w320dp-h1600dp-xhdpi")
    fun `the opening screen asks where to, then by when, then offers the places with Home and Work first`() {
        val state = JourneyState(savedPlaces = listOf(gym, work))
        val nodes = shown.nodes { Journey(state) }
        val texts = nodes.mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.single()?.text }

        val inOrder = listOf(
            string(R.string.journey_get_to),
            string(R.string.journey_search_label),
            string(R.string.journey_by),
            string(R.string.journey_as_soon_as_possible),
            "Home",
            string(R.string.place_not_set),
            "Work",
            work.address,
            "Gym",
            gym.address,
            string(R.string.place_add),
        )
        assertEquals(inOrder, texts.filter { it in inOrder })
        assertEquals(listOf("Edit Work", "Edit Gym"), editButtons(nodes))
    }

    private val museum = RecentPlace("British Museum", "British Museum, Camden Town (London)", 51.5187, -0.1249)

    @Test
    @Config(qualifiers = "w320dp-h1600dp-xhdpi")
    fun `the opening screen lists the recent places that are not saved, each to be named`() {
        val recentGym = RecentPlace("56 MOCK LANE", gym.address, gym.latitude, gym.longitude)
        val state = JourneyState(savedPlaces = listOf(gym), recentPlaces = listOf(recentGym, museum))
        val nodes = shown.nodes { Journey(state) }
        val texts = nodes.mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.single()?.text }

        val recent = listOf(
            string(R.string.places_recent), museum.name, museum.address, string(R.string.place_name_it),
        )
        assertEquals(recent, texts.dropWhile { it != recent.first() })
    }

    @Test
    @Config(qualifiers = "w320dp-h1600dp-xhdpi")
    fun `what the user types is looked for in the places first, and the time stays below`() {
        val state = JourneyState(savedPlaces = listOf(gym, work), recentPlaces = listOf(museum))
        fun rows(typed: String) = shown { Journey(state.copy(screen = Screen.GetTo(query = typed))) }.keys
            .intersect(setOf("Home", "Gym", "Work", museum.name, string(R.string.journey_by)))

        val toPick = shown { Journey(state.copy(screen = picking.copy(query = "mock"))) }.keys
        assertEquals(setOf("Gym"), toPick intersect setOf("Home", "Gym", museum.name))
        assertEquals(setOf(museum.name, string(R.string.journey_by)), rows("mus"))
        assertEquals(setOf("Gym", string(R.string.journey_by)), rows("Mock"))
        assertEquals(setOf(string(R.string.journey_by)), rows("ock"))
    }

    @Test
    fun `a chosen result is a recent place with its locality`() {
        val found = PlaceSearch(Lookup.Found(emptyList()), Lookup.Found(listOf(street)))
        shown.nodes { Picker(found) }.single { it.text == street.name }.press()

        assertEquals(listOf("HIGH STREET, Barnet"), shownModel.state.value.recentPlaces.map { it.address })
    }

    @Test
    fun `a recent place can be removed where it is named`() {
        fun offersRemoval(recent: RecentPlace?) = string(R.string.remove) in
            shown { Journey(JourneyState(screen = Screen.EditPlace(Screen.GetTo(), gym, isSaved = false, recent))) }

        assertTrue(offersRemoval(museum))
        assertFalse(offersRemoval(null))
    }

    @Test
    fun `the field stays on the screen while the user types, and makes room for what they searched for`() {
        fun showsField(isAsked: Boolean): Boolean {
            val stops = Lookup.Found(List(50) { stop.copy(name = "Stop $it") })
            return shown.nodes { Picker(PlaceSearch(stops, Lookup.Found(emptyList()), isAsked)) }
                .any { SemanticsActions.SetText in it.config }
        }

        assertTrue(showsField(isAsked = false))
        assertFalse(showsField(isAsked = true))
    }

    private fun editButtons(nodes: List<SemanticsNode>) =
        nodes.mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.single() }
            .filter { it.startsWith("Edit ") }

    @Test
    @Config(qualifiers = "w320dp-h1600dp-xhdpi")
    fun `for an end, the places come first and then the recent ones, and cannot be changed`() {
        val state = JourneyState(savedPlaces = listOf(gym, work), recentPlaces = listOf(museum), screen = picking)
        val nodes = shown.nodes { Journey(state) }
        val texts = nodes.mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.single()?.text }

        val current = string(R.string.journey_current_location)
        assertEquals(
            listOf(
                current,
                "Home",
                string(R.string.place_not_set),
                "Work",
                work.address,
                "Gym",
                gym.address,
                string(R.string.places_recent),
                museum.name,
                museum.address,
            ),
            texts.dropWhile { it != current },
        )
        assertEquals(emptyList<String>(), editButtons(nodes))
    }

    @Test
    fun `when the places cannot be read the app says so, and offers neither Home nor Work nor a new place`() {
        for (screen in listOf(Screen.GetTo(), picking)) {
            val texts = shown { Journey(JourneyState(savedPlacesLocked = true, screen = screen)) }.keys

            assertTrue("$texts", string(R.string.places_locked) in texts)
            assertEquals(emptySet<String>(), texts intersect setOf("Home", "Work", string(R.string.place_add)))
        }
    }

    @Test
    fun `why there is no journey is wholly on the screen, also with large text and many places`() {
        val places = List(20) { gym.copy(id = "$it", name = "Gym $it") }
        val reason = string(R.string.journey_time_unreadable)
        for (screen in listOf(Screen.GetTo(), picking)) {
            val state = JourneyState(savedPlaces = places, screen = screen, status = PlanningStatus.TimeUnreadable)
            val node = shown(fontScale = 2f) { Journey(state) }.getValue(reason)

            assertEquals(node.size.height.toFloat(), node.boundsInRoot.height)
        }
    }

    @Test
    fun `when only the start is missing, the app says where the journey goes and why it asks`() {
        val screen = picking.copy(end = End.From, locationProblem = PlanningStatus.LocationRefused)
        val texts = shown { Journey(JourneyState(screen = screen)) }.keys

        val expected = listOf(
            string(R.string.journey_where_from),
            "To Tower",
            string(R.string.journey_location_refused),
            string(R.string.settings_title),
        )
        assertTrue("$texts", texts.containsAll(expected))
    }

    @Test
    fun `back leaves the app from the opening screen, but clears a search first`() {
        fun takesBack(screen: Screen): Boolean {
            lateinit var dispatcher: OnBackPressedDispatcher
            shown {
                dispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
                Journey(JourneyState(screen = screen))
            }
            return dispatcher.hasEnabledCallbacks()
        }

        assertFalse(takesBack(Screen.GetTo()))
        assertTrue(takesBack(Screen.GetTo(query = "High Street")))
        assertTrue(takesBack(Screen.GetTo(search = PlaceSearch(Lookup.Found(listOf(stop)), failed))))
        assertTrue(takesBack(picking))
    }

    @Test
    fun `when the time has to be changed first, it can be changed where the app says so`() {
        val time = TimeForm(ChosenTime.Kind.LeaveAt, "22/12/2026", "07:30")
        val asking = picking.copy(trip = picking.trip.copy(time = time))
        fun canChangeTime(screen: Screen) =
            string(R.string.journey_time) in
                shown { Journey(JourneyState(screen = screen, status = PlanningStatus.TimePassed)) }

        assertFalse(canChangeTime(asking))
        assertTrue(canChangeTime(asking.copy(asksForTime = true)))
    }

    @Test
    fun `Home and Work cannot be renamed, unlike another place`() {
        fun canBeRenamed(place: SavedPlace) =
            shown.nodes { Journey(JourneyState(screen = Screen.EditPlace(picking, place, isSaved = true))) }
                .any { SemanticsActions.SetText in it.config }

        assertTrue(canBeRenamed(gym))
        for (fixed in FixedPlace.entries) {
            assertFalse(fixed.title, canBeRenamed(gym.copy(id = fixed.id, name = fixed.title)))
        }
    }

    @Test
    fun `a long list does not hide why the place was not saved, also with large text`() {
        val reasons =
            mapOf(SaveResult.NotEncrypted to R.string.place_not_encrypted, SaveResult.NotStored to R.string.place_not_stored)
        val results = PlaceSearch(Lookup.Found(List(50) { stop.copy(name = "Stop $it") }), Lookup.Found(emptyList()))
        for ((refusal, reason) in reasons) {
            val screen = Screen.FindAddress(picking, FixedPlace.HOME, "High Street", results, refusal)

            val node = shown(fontScale = 2f) { Journey(JourneyState(screen = screen)) }.getValue(string(reason))

            assertEquals(node.size.height.toFloat(), node.boundsInRoot.height)
        }
    }

    @Test
    fun `the page of a place says why it was not saved`() {
        val problem = Screen.EditPlace.Problem.NotEncrypted to R.string.place_not_encrypted
        val problems = mapOf(problem, Screen.EditPlace.Problem.NotStored to R.string.place_not_stored)
        fun reasonsFor(problem: Screen.EditPlace.Problem?): List<Int> {
            val screen = Screen.EditPlace(picking, gym, isSaved = true, problem = problem)
            val texts = shown { Journey(JourneyState(screen = screen)) }.keys
            return problems.values.filter { string(it) in texts }
        }

        assertEquals(emptyList<Int>(), reasonsFor(null))
        for ((of, reason) in problems) assertEquals(listOf(reason), reasonsFor(of))
    }

    @Test
    fun `a long list hides neither what is missing nor its own start, also with large text`() {
        val search = PlaceSearch(Lookup.Found(List(50) { stop.copy(name = "Stop $it") }), failed)
        val screens = listOf(picking, Screen.GetTo()).map { it.with("High Street", search) }
        for ((screen, fontScale) in screens.flatMap { listOf(it to 1f, it to 2f) }) {
            val texts = shown(fontScale) { Journey(JourneyState(screen = screen)) }

            for (text in listOf("Stop 0", string(R.string.search_addresses_failed), string(R.string.failure_server_error))) {
                val node = texts.getValue(text)
                assertEquals("$text at $fontScale", node.size.height.toFloat(), node.boundsInRoot.height)
            }
        }
    }

    @Test
    fun `while a lookup is awaited the search shows as running, and no address is above where stops will be`() {
        val stops = Lookup.Found(listOf(stop))
        val addresses = Lookup.Found(listOf(street))
        val rows = setOf(stop.name, street.name)
        // The indicator never stops moving, so frames must wait for the clock.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        for ((search, expected) in listOf(
            PlaceSearch() to emptySet(),
            PlaceSearch(null, addresses) to emptySet(),
            PlaceSearch(null, failed) to emptySet(),
            PlaceSearch(stops, null) to setOf(stop.name),
            PlaceSearch(failed, null) to emptySet(),
            PlaceSearch(stops, addresses) to rows,
        )) {
            val nodes = shown.nodes { Picker(search) }
            val texts = nodes.mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.single()?.text }
            val isRunning = nodes.any { SemanticsProperties.ProgressBarRangeInfo in it.config }

            assertEquals("$search", expected, texts.toSet() intersect rows)
            assertEquals("$search", search.stops == null || search.addresses == null, isRunning)
        }
    }

    @Test
    fun `stops that read the same say where they are, and those beside each other are one`() {
        fun road(id: String, latitude: Double, longitude: Double) =
            stop.copy(id, "Waterloo Road", coordinates = Coordinates(latitude, longitude))
        val search = PlaceSearch(
            Lookup.Found(
                listOf(
                    stop,
                    road("near", 51.50526, -0.11247),
                    road("beside", 51.50580, -0.11247),
                    road("north-west", 51.56976, -0.23712),
                    // 549 m apart, at the same distance from central London and in the same direction.
                    road("south", 51.43998, -0.16425),
                    road("also south", 51.43869, -0.15661),
                ),
            ),
            Lookup.Found(emptyList()),
        )

        assertEquals(
            listOf(
                "Bus",
                "Bus · 0.3 km south and 1.1 km east of central London",
                "Bus · 6.9 km north and 7.5 km west of central London",
                "Bus · 7.6 km south and 2.5 km west of central London",
                "Bus · 7.7 km south and 2.0 km west of central London",
            ),
            busDetails(search),
        )
    }

    @Test
    @Config(qualifiers = "de-rDE")
    fun `a distance has the decimal sign of the phone's language`() {
        val stops = listOf(stop, stop.copy("near", coordinates = Coordinates(51.50526, -0.11247)))

        val details = busDetails(PlaceSearch(Lookup.Found(stops), Lookup.Found(emptyList())))
        assertTrue("$details", details.last().endsWith("0,3 km south and 1,1 km east of central London"))
    }

    @Test
    fun `stops beside each other that differ in direction or in what calls there are all listed, and say so`() {
        val stops = listOf(
            stop.copy(towards = "Loughton"),
            stop.copy(towards = "Ponders End"),
            stop,
            stop.copy(service = StopService(listOf(TransportMode.BUS, TransportMode.TUBE))),
            stop.copy(service = bus.copy(hasNationalRail = true)),
        )

        assertEquals(
            listOf("Bus · Towards Loughton", "Bus · Towards Ponders End", "Bus", "Bus, Tube", "Bus, National Rail"),
            busDetails(PlaceSearch(Lookup.Found(stops), Lookup.Found(emptyList()))),
        )
    }

    @Test
    fun `a station among the addresses says that it has National Rail`() {
        val station = street.copy(kind = AddressResult.Kind.Stop("1000139", bus.copy(hasNationalRail = true)))

        assertEquals(
            listOf("Bus, National Rail · Barnet"),
            busDetails(PlaceSearch(Lookup.Found(emptyList()), Lookup.Found(listOf(station)))),
        )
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
