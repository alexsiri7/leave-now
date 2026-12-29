package net.interstellarai.leavenow.ui

import android.app.Application
import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.toSize
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.datetime.toJavaLocalDateTime
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.alarm.ActiveTrip
import net.interstellarai.leavenow.alarm.AlarmViewModel
import net.interstellarai.leavenow.alarm.Alarms
import net.interstellarai.leavenow.alarm.FollowedJourney
import net.interstellarai.leavenow.alarm.FollowedJourneyScreen
import net.interstellarai.leavenow.alarm.alarmStore
import net.interstellarai.leavenow.alarm.emptyTripMap
import net.interstellarai.leavenow.alarm.journeyStore
import net.interstellarai.leavenow.alarm.tripStore
import net.interstellarai.leavenow.journey.JourneyScreen
import net.interstellarai.leavenow.journey.End
import net.interstellarai.leavenow.journey.JourneyState
import net.interstellarai.leavenow.journey.JourneyViewModel
import net.interstellarai.leavenow.journey.RecentPlaces
import net.interstellarai.leavenow.journey.Place
import net.interstellarai.leavenow.journey.Screen
import net.interstellarai.leavenow.journey.Trip
import net.interstellarai.leavenow.journey.briskSettings
import net.interstellarai.leavenow.journey.toPlace
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.stops.EVERYWHERE_ELSE
import net.interstellarai.leavenow.stops.FixedPlace
import net.interstellarai.leavenow.stops.PlacesInMemory
import net.interstellarai.leavenow.stops.SavedPlace
import net.interstellarai.leavenow.stops.SavedPlaces
import net.interstellarai.leavenow.tfl.ChosenTime
import net.interstellarai.leavenow.tfl.Journey
import net.interstellarai.leavenow.tfl.JourneyLeg
import net.interstellarai.leavenow.tfl.LineStatuses
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.tfl.fixture
import net.interstellarai.leavenow.tfl.london
import net.interstellarai.leavenow.tfl.respondJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.toJavaInstant

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h1600dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FollowJourneyOnScreenTest {
    @get:Rule
    val shown = ShownTexts()

    @get:Rule
    val folder = TemporaryFolder()

    private val tellMe = RuntimeEnvironment.getApplication().getString(R.string.journey_tell_me)
    private val startTrip = RuntimeEnvironment.getApplication().getString(R.string.trip_start)
    private val atLeaving = RuntimeEnvironment.getApplication().getString(R.string.journey_alarm_at_leaving)
    private val less = "Less time to get out"
    private val more = "More time to get out"
    private val alarms by lazy { Alarms(alarmStore(folder.root), journeyStore(folder.root), tripStore(folder.root), { true }) }
    private val alarm by lazy { AlarmViewModel(alarms, { emptySet() }, {}) }

    private val home = SavedPlace(FixedPlace.HOME.id, "Home", "12 EXAMPLE ROAD", 51.5362, -0.1033)
    private val work = SavedPlace(FixedPlace.WORK.id, "Work", "34 SAMPLE STREET", 51.4941, -0.1738)
    private val places = PlacesInMemory(home, work)

    /** Several kilometres from every saved place, unless a test moves it. */
    private var position = Coordinates(51.5, -0.1)

    /** To arrive by 08:05 tomorrow, as recorded: by the Piccadilly line at 08:00 or 08:05, or by the 14 at 08:04. */
    private lateinit var journey: JourneyViewModel

    @Before
    fun open() {
        journey = openedJourney()
    }

    private fun openedJourney(): JourneyViewModel {
        val tomorrow = LocalDate.now(london).plusDays(1)
        val recorded = fixture("journey-coordinates").replace("2026-12-22T", "${tomorrow}T")
        val engine = MockEngine(
            MockEngineConfig().apply {
                dispatcher = Dispatchers.Main
                addHandler { respondJson(if ("/Journey/" in it.url.encodedPath) recorded else "[]") }
            },
        )
        return JourneyViewModel(
            TflClient(engine),
            { LocationResult.Found(position) },
            flowOf(briskSettings),
            SavedPlaces(places) { true },
            RecentPlaces({ null }, {}),
            LineStatuses({ emptyMap() }),
        ).apply {
            chooseTimeKind(ChosenTime.Kind.ArriveBy)
            changeDate(tomorrow.format(DateTimeFormatter.ofPattern("d/M/uuuu")))
            changeTime("08:05")
            choosePlace(Place.Named("Work", Coordinates(51.4941, -0.1738)))
            settle()
        }
    }

    private fun settle() = shadowOf(Looper.getMainLooper()).idle()

    /** As [fixed] has them, or else the journey itself. */
    private fun ways(fixed: JourneyState? = null): List<SemanticsNode> = shown.nodes {
        val state by journey.state.collectAsState()
        CompositionLocalProvider(LocalInspectionMode provides true) {
            JourneyScreen(fixed ?: state, journey, {}, alarm::start)
        }
    }

    private fun page(followed: FollowedJourney): List<SemanticsNode> = shown.nodes {
        CompositionLocalProvider(LocalInspectionMode provides true) {
            FollowedJourneyScreen(followed, alarm, emptyTripMap())
        }
    }

    @Test
    fun `one tap follows the way that the user selected, and shows its time to leave`() {
        val cards = ways().filter { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton }
        val chosen = cards.single { card -> card.texts().any { it == "14" } }
        assertEquals(false, chosen.config[SemanticsProperties.Selected])
        val timeToLeave = chosen.texts().single { it.startsWith("Leave tomorrow at ") }
        chosen.press()
        ways().single { it.text == tellMe }.press()

        val followed = alarms.current.value as FollowedJourney
        assertEquals(listOf("14"), followed.rides.map { it.name })
        val texts = page(followed).mapNotNull { it.text }
        assertTrue("$texts", texts.containsAll(listOf(timeToLeave, "14", "Work")))
        assertTrue("$texts", texts.any { it.startsWith("Off at ") } && texts.any { it.startsWith("Walk to ") })
        assertTrue("$texts", texts.any { it.startsWith("Alarm at ") })
    }

    @Test
    fun `the way that the user selected starts at once as a trip, from its first step and without an alarm`() {
        val chosen = ways().single { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton && "14" in it.texts() }
        chosen.press()
        ways().single { it.text == startTrip }.press()

        val trip = alarms.current.value as ActiveTrip
        assertEquals(listOf("14"), trip.steps.mapNotNull { it.ride?.name })
        assertEquals(0, trip.current)
        assertEquals(null, trip.soundsAt)
        // It is planned for tomorrow, but the user is off now.
        assertTrue("${trip.expectedArrival}", trip.expectedArrival - Clock.System.now() in 5.minutes..90.minutes)
    }

    private fun startFrom(place: Place) {
        journey.pickPlace(End.From)
        journey.choosePlace(place)
        settle()
    }

    private fun List<SemanticsNode>.alarmAt() = mapNotNull { it.text }.single { it.startsWith("Alarm at ") }.clockTime()

    /** Without AM or PM. */
    private fun String.clockTime() = Regex("""\d+:\d\d""").find(this)!!.value

    /** The button, whose description is on the icon within. */
    private fun List<SemanticsNode>.button(description: String) =
        single { it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf(description) }.parent!!

    private val SemanticsNode.isEnabled get() = SemanticsProperties.Disabled !in config

    private fun tapTimes(times: Int, description: String) {
        val button = ways().button(description)
        repeat(times) { button.press() }
        settle()
    }

    /** "Wherever the journey starts" and "Current location is a saved place" of `journey-following`. */
    @Test
    fun `the alarm is 3 minutes before the time to leave, and more time elsewhere does not count at Home`() {
        val nodes = ways()
        val selected = nodes.filter { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton }
            .single { it.config[SemanticsProperties.Selected] }
        assertEquals("7:42", selected.texts().single { it.startsWith("Leave tomorrow at ") }.clockTime())
        assertEquals("7:39", nodes.alarmAt())
        assertTrue(nodes.any { it.text == "3 min before leaving" })
        tapTimes(7, more)
        assertEquals("7:32", ways().alarmAt())

        position = Coordinates(home.latitude + 0.00036, home.longitude)
        startFrom(Place.CurrentLocation)
        assertEquals("7:39", ways().alarmAt())
    }

    /** "Remembered for a place" of `journey-following`. */
    @Test
    fun `a time changed to 5 minutes from Work is followed, and used for the next journey from Work alone`() {
        startFrom(work.toPlace())
        assertEquals("7:39", ways().alarmAt())
        tapTimes(2, more)
        assertEquals("7:37", ways().alarmAt())
        ways().single { it.text == tellMe }.press()
        val followed = alarms.current.value as FollowedJourney
        assertEquals(followed.leaveAt - 5.minutes, followed.soundsAt)

        journey = openedJourney()
        assertEquals("7:39", ways().alarmAt())
        startFrom(work.toPlace())
        assertEquals("7:37", ways().alarmAt())
    }

    /** "Changed while waiting" of `journey-following`. */
    @Test
    fun `the page of the followed journey moves its alarm, and the next journey keeps 3 minutes`() {
        ways().single { it.text == tellMe }.press()
        fun followed() = alarms.current.value as FollowedJourney
        fun page() = page(followed())
        assertTrue(page().any { it.text == "3 min before leaving" })

        repeat(2) { page().button(less).press() }
        settle()
        assertEquals(followed().leaveAt - 1.minutes, followed().soundsAt)
        assertTrue(page().any { it.text == "1 min before leaving" })
        assertEquals("7:39", ways().alarmAt())
    }

    @Test
    fun `the time to get out stays between 0 and 60 minutes`() {
        tapTimes(12, less)
        val least = ways()
        assertEquals("7:42", least.alarmAt())
        assertTrue(least.any { it.text == atLeaving })
        assertEquals(listOf(false, true), listOf(less, more).map { least.button(it).isEnabled })

        tapTimes(62, more)
        val most = ways()
        assertEquals("6:42", most.alarmAt())
        assertEquals(listOf(true, false), listOf(less, more).map { most.button(it).isEnabled })
    }

    @Test
    fun `with less left than the time to get out, the alarm is at the time to leave`() {
        val leaveAt = Clock.System.now() + 20.minutes
        val chosen = ChosenTime(ChosenTime.Kind.LeaveAt, leaveAt.toJavaInstant().atZone(london).toLocalDateTime())
        val walk = Journey(leaveAt, leaveAt + 15.minutes, listOf(JourneyLeg.Walk("Walk to Work", 525.0, 15.minutes)))
        val state = JourneyState(
            savedPlaces = emptyList(),
            timesToGetOut = mapOf(EVERYWHERE_ELSE to 45),
            settings = briskSettings,
            screen = Screen.Results(Trip(to = work.toPlace()), listOf(walk), Clock.System.now(), chosen, position),
        )

        val nodes = ways(state)
        assertEquals(chosen.at.toJavaLocalDateTime().format(DateTimeFormatter.ofPattern("h:mm")), nodes.alarmAt())
        assertTrue(nodes.any { it.text == atLeaving })
    }

    @Test
    fun `when it is too late for every way, the page says so`() {
        val leaveAt = Clock.System.now() - 20.minutes
        val chosen = ChosenTime(ChosenTime.Kind.LeaveAt, leaveAt.toJavaInstant().atZone(london).toLocalDateTime())
        val walk = Journey(leaveAt, leaveAt + 15.minutes, listOf(JourneyLeg.Walk("Walk to Work", 525.0, 15.minutes)))
        val screen = Screen.Results(Trip(to = work.toPlace()), listOf(walk), Clock.System.now(), chosen, position)

        val nodes = ways(JourneyState(savedPlaces = emptyList(), settings = briskSettings, screen = screen))
        val tooLate = RuntimeEnvironment.getApplication().getString(R.string.journey_all_gone)
        assertTrue(nodes.any { it.text == tooLate })
        assertTrue(nodes.none { it.text == tellMe })
    }

    @Test
    fun `while the saved places are locked, the time to get out cannot be changed`() {
        val locked = journey.state.value.copy(savedPlaces = null, savedPlacesLocked = true)
        val nodes = ways(locked)

        assertEquals(listOf(false, false), listOf(less, more).map { nodes.button(it).isEnabled })
        val why = RuntimeEnvironment.getApplication().getString(R.string.places_locked)
        assertTrue(nodes.any { it.text == why })
    }

    @Test
    fun `a time to get out that could not be stored is said beside its buttons`() {
        val why = RuntimeEnvironment.getApplication().getString(R.string.place_not_stored)
        assertTrue(ways().none { it.text == why })

        val results = journey.state.value.screen as Screen.Results
        val refused = journey.state.value.copy(screen = results.copy(timeToGetOutNotStored = true))
        assertTrue(ways(refused).any { it.text == why })
    }

    /** As much as the smallest phones leave between their bars. */
    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun `on a small phone the button leaves room for the first way`() {
        val nodes = ways()
        for (text in listOf(tellMe, startTrip, "Piccadilly")) {
            val found = nodes.filter { it.text == text }
            val isShown = found.any { it.boundsInRoot.height > 0 && it.boundsInRoot.size == it.size.toSize() }
            val places = nodes.filter { it.text != null }.map { it.text to it.boundsInRoot }
            assertTrue("$text is not whole in $places", isShown)
        }
    }
}
