package net.interstellarai.leavenow.ui

import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.NumberPicker
import android.provider.Settings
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
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.alarm.Alarm
import net.interstellarai.leavenow.alarm.FollowedJourney
import net.interstellarai.leavenow.journey.End
import net.interstellarai.leavenow.journey.JourneyScreen
import net.interstellarai.leavenow.journey.JourneyViewModel
import net.interstellarai.leavenow.journey.RecentPlaces
import net.interstellarai.leavenow.journey.Screen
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
import net.interstellarai.leavenow.tfl.london
import net.interstellarai.leavenow.tfl.respondJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** The scenarios of "Choose a way to get there" and "Change the journey where its ways are shown". */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h2000dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChooseWayOnScreenTest {
    @get:Rule
    val shown = ShownTexts()

    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun use24HourClock() {
        Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, "24")
    }

    /** So that no time passes, whenever the test runs. */
    private val tomorrow = LocalDate.now(london).plusDays(1)

    /** A journey of one ride. The user must leave at [leaves], with a walk and a buffer of 6 minutes together. */
    private class Way(
        val mode: String,
        val line: String,
        val leaves: String,
        val arrives: String,
        /** In minutes, on the way from the ride to the end. */
        val walkAfter: Int = 0,
    )

    private fun json(way: Way): String {
        // At 1.75 m/s, with 60 s of buffer, and 90 s to get into a Tube station.
        val metres = if (way.mode == "tube") 367.5 else 525.0
        val leaves = tomorrow.atTime(LocalTime.parse(way.leaves))
        val departs = leaves.plusMinutes(6)
        val arrives = tomorrow.atTime(LocalTime.parse(way.arrives))
        val alights = arrives.minusMinutes(way.walkAfter.toLong())
        val walkAfter = """,{"mode":{"id":"walking"},"instruction":{"summary":"Walk to work"},"distance":500.0,
             "departureTime":"$alights","arrivalTime":"$arrives","duration":${way.walkAfter},
             "departurePoint":{"commonName":"B"},"arrivalPoint":{"commonName":"Work"}}""".takeIf { way.walkAfter > 0 }.orEmpty()
        return """{"startDateTime":"$leaves","arrivalDateTime":"$arrives","legs":[
            {"mode":{"id":"walking"},"instruction":{"summary":"Walk to A"},"distance":$metres,
             "departureTime":"$leaves","arrivalTime":"$departs",
             "departurePoint":{"commonName":"Start"},"arrivalPoint":{"commonName":"A"}},
            {"mode":{"id":"${way.mode}"},"instruction":{"summary":"${way.line} to B"},
             "departureTime":"$departs","arrivalTime":"$alights",
             "departurePoint":{"commonName":"A","naptanId":"A1","individualStopId":"A1"},
             "arrivalPoint":{"commonName":"B","naptanId":"B1","individualStopId":"B1"},
             "routeOptions":[{"lineIdentifier":{"id":"${way.line}","name":"${way.line}"}}]}$walkAfter]}"""
    }

    private val here = Coordinates(51.5, -0.1)
    private val home = SavedPlace(FixedPlace.HOME.id, "Home", "12 EXAMPLE ROAD", 51.5402, -0.1431)
    private val work = SavedPlace(FixedPlace.WORK.id, "Work", "34 SAMPLE STREET", 51.5457, -0.0553)
    private val hereToWork = "51.500000,-0.100000/to/51.545700,-0.055300"
    private val homeToWork = "51.540200,-0.143100/to/51.545700,-0.055300"

    /** From A to B at 12 minutes past each hour and every 12 minutes from then. */
    private val timetable = (0..23).flatMap { hour -> (0..48 step 12).map { hour to it } }
        .joinToString { (hour, minute) -> """{"hour":"$hour","minute":"$minute","intervalId":0}""" }
        .let {
            """{"timetable":{"routes":[{"stationIntervals":[{"id":"0","intervals":[{"stopId":"B1","timeToArrival":9.0}]}],
                "schedules":[{"name":"Monday to Sunday","knownJourneys":[$it]}]}]}}"""
        }

    private val requests = mutableListOf<Url>()
    private val followed = mutableListOf<Alarm>()

    /** To Work for [time] tomorrow. TfL gives [waysFor] the ends and the modes of each request, or fails for null. */
    private fun planned(kind: ChosenTime.Kind, time: String, waysFor: (String, List<String>) -> List<Way>?): JourneyViewModel {
        val engine = MockEngine(
            MockEngineConfig().apply {
                dispatcher = Dispatchers.Main
                addHandler {
                    if ("/Timetable/" in it.url.encodedPath) return@addHandler respondJson(timetable)
                    requests += it.url
                    val ends = it.url.encodedPath.substringAfter("/JourneyResults/")
                    val ways = waysFor(ends, it.url.parameters["mode"]!!.split(","))
                    when {
                        ways == null -> respondError(HttpStatusCode.BadGateway)
                        ways.isEmpty() -> respondError(HttpStatusCode.NotFound)
                        else -> respondJson("""{"journeys":${ways.map(::json)}}""")
                    }
                }
            },
        )
        return JourneyViewModel(
            TflClient(engine),
            { LocationResult.Found(here) },
            flowOf(briskSettings),
            SavedPlaces(PlacesInMemory(home, work)) { true },
            RecentPlaces({ null }, {}),
            LineStatuses({ emptyMap() }),
        ).apply {
            chooseTimeKind(kind)
            changeDate(tomorrow.format(DateTimeFormatter.ofPattern("d/M/uuuu")))
            changeTime(time)
            choosePlace(work.toPlace())
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    /** As TfL does, which gives no more than three at once: the first of [ways] by the modes asked for. */
    private fun ranked(vararg ways: Way): (String, List<String>) -> List<Way>? =
        { _, modes -> ways.filter { it.mode in modes }.take(3) }

    private fun nodes(journey: JourneyViewModel): List<SemanticsNode> = shown.nodes {
        val state by journey.state.collectAsState()
        CompositionLocalProvider(LocalInspectionMode provides true) {
            JourneyScreen(state, journey, {}, { followed += it })
        }
    }

    private fun List<SemanticsNode>.cards() =
        filter { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton }

    private val SemanticsNode.isSelected get() = config[SemanticsProperties.Selected]

    private fun assertIsWay(way: Way, card: SemanticsNode) {
        val texts = card.texts()
        val expected = listOf("Leave tomorrow at ${way.leaves}", "${way.leaves} – ${way.arrives}", way.line)
        assertTrue("$texts", texts.containsAll(expected))
    }

    /** From the first down. Only the [selected] one is. */
    private fun assertWays(cards: List<SemanticsNode>, vararg ways: Way, selected: Way) {
        assertEquals("${cards.map { it.texts() }}", ways.size, cards.size)
        ways.toList().zip(cards).forEach { (way, card) -> assertIsWay(way, card) }
        assertEquals(ways.map { it == selected }, cards.map { it.isSelected })
    }

    private fun List<SemanticsNode>.press(text: String) = single { it.text == text }.press()

    @Test
    fun `comparing Tube and bus - the bus that TfL ranks after three Tube journeys is among the ways`() {
        val tubes = listOf(
            Way("tube", "victoria", "18:22", "18:50"),
            Way("tube", "jubilee", "18:23", "18:51"),
            Way("tube", "northern", "18:24", "18:52"),
        )
        val bus = Way("bus", "73", "18:17", "19:11")
        val journey = planned(ChosenTime.Kind.LeaveAt, "18:15", ranked(*tubes.toTypedArray(), bus))

        assertWays(nodes(journey).cards(), *tubes.toTypedArray(), bus, selected = tubes.first())
    }

    @Test
    fun `the same lines twice - two journeys by the Victoria line alone are one way`() {
        val tube = Way("tube", "victoria", "18:20", "18:45")
        val nextTube = Way("tube", "victoria", "18:24", "18:49")
        val bus = Way("bus", "73", "18:16", "19:00")
        val journey = planned(ChosenTime.Kind.LeaveAt, "18:15", ranked(tube, nextTube, bus))

        assertWays(nodes(journey).cards(), tube, bus, selected = tube)
    }

    @Test
    fun `a little late - a time just after the arrival can be chosen of the same way, and is followed as it is`() {
        val inTime = Way("tube", "victoria", "18:24", "18:50")
        val late = Way("tube", "victoria", "18:38", "19:04")
        val journey = planned(ChosenTime.Kind.ArriveBy, "19:00", ranked(inTime, late))
        assertWays(nodes(journey).cards(), inTime, selected = inTime)

        nodes(journey).press("18:38 – 19:04, 4 min late")

        val nodes = nodes(journey)
        assertWays(nodes.cards(), late, selected = late)
        assertTrue("Arrives 4 min after 19:00." in nodes.cards().single().texts())
        nodes.press(context.getString(R.string.journey_tell_me))
        val journeyFollowed = followed.single() as FollowedJourney
        assertEquals(4, journeyFollowed.minutesLate)
        assertTrue(journeyFollowed.goal!!.isPicked)
    }

    @Test
    fun `the selected way says how often its ride comes`() {
        val tube = Way("tube", "victoria", "18:24", "18:50")
        val journey = planned(ChosenTime.Kind.ArriveBy, "19:00", ranked(tube))
        nodes(journey)

        val texts = shown.nodesAfter(Duration.ofSeconds(1)).cards().single().texts()
        assertTrue("$texts", "About every 12 min" in texts)
    }

    @Test
    fun `every walk says how many minutes it takes`() {
        val card = nodes(planned(ChosenTime.Kind.ArriveBy, "19:00", { _, modes ->
            listOf(Way("tube", "victoria", "18:24", "18:50", walkAfter = 7)).filter { it.mode in modes }
        })).cards().single()
        assertTrue("${card.texts()}", "Walk to work, 7 min" in card.texts())
    }

    @Test
    fun `the best for an arrival time - the last to leave of those in time is first and selected`() {
        val best = Way("tube", "victoria", "18:24", "18:50")
        val other = Way("bus", "73", "18:04", "18:55")
        val firstToArrive = Way("bus", "24", "17:50", "18:40")
        // The last to leave of all, and TfL's first.
        val late = Way("tube", "jubilee", "18:29", "19:05")
        val journey = planned(ChosenTime.Kind.ArriveBy, "19:00", ranked(late, firstToArrive, other, best))

        assertWays(nodes(journey).cards(), best, other, firstToArrive, late, selected = best)
    }

    @Test
    fun `choosing another - the second is selected, and is the one that can be followed`() {
        val first = Way("tube", "victoria", "18:15", "18:45")
        val second = Way("bus", "73", "18:20", "19:00")
        val journey = planned(ChosenTime.Kind.LeaveAt, "18:15", ranked(second, first))
        assertWays(nodes(journey).cards(), first, second, selected = first)

        nodes(journey).cards()[1].press()

        val nodes = nodes(journey)
        assertWays(nodes.cards(), first, second, selected = second)
        nodes.press(context.getString(R.string.journey_tell_me))
        assertEquals(listOf("73"), (followed.single() as FollowedJourney).rides.map { it.name })
    }

    @Test
    fun `starting from somewhere else - the ways from Home to Work are shown for the same time, without a search`() {
        val fromHere = Way("tube", "victoria", "18:24", "18:50")
        val fromHome = Way("bus", "73", "18:04", "18:55")
        val journey = planned(ChosenTime.Kind.ArriveBy, "19:00") { ends, _ ->
            listOf(if (ends == homeToWork) fromHome else fromHere)
        }
        val before = nodes(journey)
        assertWays(before.cards(), fromHere, selected = fromHere)
        assertEquals(setOf(hereToWork), requests.map { it.encodedPath.substringAfter("/JourneyResults/") }.toSet())
        requests.clear()

        before.press("From Current location")
        nodes(journey).press("Home")

        val nodes = nodes(journey)
        assertWays(nodes.cards(), fromHome, selected = fromHome)
        val texts = nodes.mapNotNull { it.text }
        assertTrue("$texts", texts.containsAll(listOf("From Home", "Work", "Arriving by 19:00 tomorrow")))
        val asked = requests.map { url ->
            listOf(url.encodedPath.substringAfter("/JourneyResults/")) +
                listOf("date", "time", "timeIs").map { url.parameters[it] }
        }
        val date = tomorrow.format(DateTimeFormatter.BASIC_ISO_DATE)
        assertEquals(setOf("1900", "1915").map { listOf(homeToWork, date, it, "Arriving") }.toSet(), asked.toSet())
    }

    @Test
    fun `an answer for a kind of time that was tapped does not undo what the user has done since`() {
        val tube = Way("tube", "victoria", "18:24", "18:50")
        val journey = planned(ChosenTime.Kind.ArriveBy, "19:00", ranked(tube))
        fun settle() = shadowOf(Looper.getMainLooper()).idle()

        journey.chooseTimeKind(ChosenTime.Kind.LeaveAt)
        journey.changeTime("20:0")
        settle()
        assertEquals("20:0", (journey.state.value.screen as Screen.Results).trip.time.time)

        journey.chooseTimeKind(ChosenTime.Kind.ArriveBy)
        journey.pickPlace(End.From)
        settle()
        assertTrue(journey.state.value.screen is Screen.PickPlace)
    }

    @Test
    fun `the fields for the time stay open while the ways are planned again, until the user is done`() {
        val tube = Way("tube", "victoria", "18:24", "18:50")
        val journey = planned(ChosenTime.Kind.ArriveBy, "19:00", ranked(tube))
        val field = context.getString(R.string.journey_time)
        assertTrue(nodes(journey).none { it.text == field })

        // Which opens them.
        journey.changeTime("x")
        assertTrue(shown.nodesAfter(Duration.ofSeconds(2)).any { it.text == field })

        requests.clear()
        journey.changeTime("20:00")
        val planned = shown.nodesAfter(Duration.ofSeconds(2))
        assertEquals(setOf("2000", "2015"), requests.map { it.parameters["time"] }.toSet())
        assertTrue(planned.any { it.text == "Arriving by 20:00 tomorrow" })
        assertTrue(planned.any { it.text == field })

        planned.press(context.getString(R.string.journey_time_done))
        assertTrue(shown.nodesAfter(Duration.ZERO).none { it.text == field })
    }

    private fun wheels(view: View = shown.opened.window.decorView): List<NumberPicker> = when (view) {
        is NumberPicker -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { wheels(view.getChildAt(it)) }
        else -> emptyList()
    }

    @Test
    fun `the hour and the minute are on wheels, and the ways are planned for where they stop`() {
        val journey = planned(ChosenTime.Kind.ArriveBy, "19:05", ranked(Way("tube", "victoria", "18:24", "18:50")))
        nodes(journey)
        // Which opens them.
        journey.changeTime("x")
        shown.nodesAfter(Duration.ofSeconds(2))
        journey.changeTime("19:05")
        shown.nodesAfter(Duration.ofSeconds(2))
        val (hour, minute) = wheels()
        assertEquals(listOf(19, 5), listOf(hour.value, minute.value))

        requests.clear()
        shadowOf(hour).onValueChangeListener.onValueChange(hour, 19, 20)
        shown.nodesAfter(Duration.ZERO)
        shadowOf(minute).onValueChangeListener.onValueChange(minute, 5, 40)
        shown.nodesAfter(Duration.ofSeconds(2))
        assertEquals(setOf("2040", "2055"), requests.map { it.parameters["time"] }.toSet())
    }

    @Test
    fun `ways that could be looked up are shown, with a warning that others may be missing`() {
        val tube = Way("tube", "victoria", "18:24", "18:50")
        val warning = context.getString(R.string.journey_ways_missing)
        val journey = planned(ChosenTime.Kind.ArriveBy, "19:00") { _, modes ->
            listOf(tube).takeIf { "tube" in modes }
        }
        val nodes = nodes(journey)
        assertWays(nodes.cards(), tube, selected = tube)
        assertTrue(nodes.any { it.text == warning })

        val complete = nodes(planned(ChosenTime.Kind.ArriveBy, "19:00", ranked(tube)))
        assertWays(complete.cards(), tube, selected = tube)
        assertTrue(complete.none { it.text == warning })
    }

    @Test
    fun `only the kind of way that the user wants is shown, and what can be followed is one of those`() {
        val tube = Way("tube", "victoria", "18:24", "18:50")
        val bus = Way("bus", "73", "18:04", "18:55")
        val journey = planned(ChosenTime.Kind.ArriveBy, "19:00", ranked(tube, bus))
        nodes(journey).press("Bus only")

        val byBus = shown.nodesAfter(Duration.ZERO)
        assertWays(byBus.cards(), bus, selected = bus)
        byBus.press(context.getString(R.string.journey_tell_me))
        assertEquals(listOf("73"), (followed.single() as FollowedJourney).rides.map { it.name })

        byBus.press("Walk")
        val onFoot = shown.nodesAfter(Duration.ofSeconds(1))
        assertTrue(onFoot.cards().isEmpty())
        val texts = onFoot.mapNotNull { it.text }
        assertTrue("$texts", context.getString(R.string.journey_filter_none) in texts)
    }
}
