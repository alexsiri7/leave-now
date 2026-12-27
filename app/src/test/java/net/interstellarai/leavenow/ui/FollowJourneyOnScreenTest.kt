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
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.alarm.AlarmViewModel
import net.interstellarai.leavenow.alarm.Alarms
import net.interstellarai.leavenow.alarm.FollowedJourney
import net.interstellarai.leavenow.alarm.FollowedJourneyScreen
import net.interstellarai.leavenow.alarm.alarmStore
import net.interstellarai.leavenow.alarm.journeyStore
import net.interstellarai.leavenow.journey.JourneyScreen
import net.interstellarai.leavenow.journey.End
import net.interstellarai.leavenow.journey.JourneyViewModel
import net.interstellarai.leavenow.journey.Place
import net.interstellarai.leavenow.journey.briskSettings
import net.interstellarai.leavenow.journey.toPlace
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.stops.FixedPlace
import net.interstellarai.leavenow.stops.PlacesInMemory
import net.interstellarai.leavenow.stops.SavedPlace
import net.interstellarai.leavenow.stops.SavedPlaces
import net.interstellarai.leavenow.tfl.ChosenTime
import net.interstellarai.leavenow.tfl.LineStatuses
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.tfl.fixture
import net.interstellarai.leavenow.tfl.london
import net.interstellarai.leavenow.tfl.respondJson
import org.junit.Assert.assertEquals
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
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.time.Duration.Companion.minutes

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h1600dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FollowJourneyOnScreenTest {
    @get:Rule
    val shown = ShownTexts()

    @get:Rule
    val folder = TemporaryFolder()

    private val tellMe = RuntimeEnvironment.getApplication().getString(R.string.journey_tell_me)
    private val alarms by lazy { Alarms(alarmStore(folder.root), journeyStore(folder.root), { true }) }
    private val alarm by lazy { AlarmViewModel(alarms, { emptySet() }, {}) }

    private val home = SavedPlace(FixedPlace.HOME.id, "Home", "12 EXAMPLE ROAD", 51.5362, -0.1033)

    /** To arrive by 08:05 tomorrow, as recorded: by the Piccadilly line at 08:00 or 08:05, or by the 14 at 08:04. */
    private val journey by lazy {
        val tomorrow = LocalDate.now(london).plusDays(1)
        val recorded = fixture("journey-coordinates").replace("2026-12-22T", "${tomorrow}T")
        val engine = MockEngine(
            MockEngineConfig().apply {
                dispatcher = Dispatchers.Main
                addHandler { respondJson(if ("/Journey/" in it.url.encodedPath) recorded else "[]") }
            },
        )
        JourneyViewModel(
            TflClient(engine),
            { LocationResult.Found(Coordinates(51.5, -0.1)) },
            flowOf(briskSettings),
            flowOf(emptyList()),
            SavedPlaces(PlacesInMemory(home)) { true },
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

    private fun ways(): List<SemanticsNode> = shown.nodes {
        val state by journey.state.collectAsState()
        CompositionLocalProvider(LocalInspectionMode provides true) {
            JourneyScreen(state, journey, {}, {}, alarm::start)
        }
    }

    private val SemanticsNode.text get() = config.getOrNull(SemanticsProperties.Text)?.single()?.text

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
        val texts = shown { FollowedJourneyScreen(followed, alarm) }.keys
        assertTrue("$texts", texts.containsAll(listOf(timeToLeave, "14", "Work")))
    }

    @Test
    fun `from the saved Home the alarm is 3 minutes before the time to leave, and from elsewhere 10`() {
        for ((from, before) in listOf(Place.CurrentLocation to 10.minutes, home.toPlace() to 3.minutes)) {
            journey.pickPlace(End.From)
            journey.choosePlace(from)
            settle()
            ways().single { it.text == tellMe }.press()

            val followed = alarms.current.value as FollowedJourney
            assertEquals("$from", followed.leaveAt - before, followed.soundsAt)
            alarm.end()
            settle()
        }
    }

    private fun SemanticsNode.texts(): List<String> = listOfNotNull(text) + children.flatMap { it.texts() }

    /** As much as the smallest phones leave between their bars. */
    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun `on a small phone the button leaves room for the first way`() {
        val nodes = ways()
        for (text in listOf(tellMe, "Piccadilly")) {
            val found = nodes.filter { it.text == text }
            val isShown = found.any { it.boundsInRoot.height > 0 && it.boundsInRoot.size == it.size.toSize() }
            val places = nodes.filter { it.text != null }.map { it.text to it.boundsInRoot }
            assertTrue("$text is not whole in $places", isShown)
        }
    }
}
