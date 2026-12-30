package net.interstellarai.leavenow.ui

import android.app.Application
import android.provider.Settings
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import net.interstellarai.leavenow.journey.LiveDepartures
import net.interstellarai.leavenow.journey.OptionCard
import net.interstellarai.leavenow.journey.Screen
import net.interstellarai.leavenow.journey.briskSettings
import net.interstellarai.leavenow.journey.judgedWith
import net.interstellarai.leavenow.tfl.ChosenTime
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.Journey
import net.interstellarai.leavenow.tfl.JourneyLeg
import net.interstellarai.leavenow.tfl.Line
import net.interstellarai.leavenow.tfl.LineRoute
import net.interstellarai.leavenow.tfl.Stop
import net.interstellarai.leavenow.tfl.TransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDateTime
import java.util.TimeZone
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class JourneyOptionCardTest {
    @get:Rule
    val shown = ShownTexts()

    private val followed = mutableListOf<Departure>()

    /** After a walk of 5 minutes with 1 of buffer. Presses everything once, and gives the texts. */
    private fun shownWithBuses(tfls: Duration, earlier: Duration): List<String> {
        // Half a minute more, so that no minute passes during the test.
        val now = Clock.System.now() - 30.seconds
        val ride = JourneyLeg.Ride(
            "73 bus to Victoria", now + tfls, null, now + 40.minutes,
            Stop(listOf("490000129D"), "King's Cross"), Stop(listOf("490000248Z"), "Victoria"),
            Line(TransportMode.BUS, "73", "73"), JourneyLeg.Service(TransportMode.BUS, "73", "Outbound"),
        )
        val bus = Departure(listOf("73"), "Victoria", listOf("Stop D"), now + earlier, lineIds = listOf("73"))
        val live = LiveDepartures(listOf(bus), emptyMap(), now)
        return shownWith(ride, live)
    }

    /** After the same walk. */
    private fun shownWith(ride: JourneyLeg.Ride, live: LiveDepartures, isSelected: Boolean = true, walks: Boolean = true): List<String> {
        val now = live.at
        val walk = JourneyLeg.Walk("Walk to ${ride.from.name}", 525.0, 15.minutes)
        val option = Journey(now, ride.arrivesAt, listOfNotNull(walk.takeIf { walks }, ride)).judgedWith(briskSettings, live)
        val nodes = shown.nodes {
            OptionCard(
                option, isSelected, Screen.Results.Live(live), statuses = emptyMap(), now,
                onSelect = {}, onOpenSettings = {}, onFollow = { followed += it },
            )
        }
        nodes.mapNotNull { it.config.getOrNull(SemanticsActions.OnClick) }.forEach { it.action!!() }
        return nodes.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
    }

    @Test
    fun `an option says when to leave, and when the next departure comes, which one tap follows`() {
        val texts = shownWithBuses(tfls = 12.minutes, earlier = 8.minutes)

        val expected = listOf("Leave in 6 min", "Next ones you can catch", "Victoria · Stop D", "Leave in 2", "Walk 5 min", "Updated just now")
        assertTrue("$texts", texts.containsAll(expected))
        assertTrue("$texts", texts.any { it.startsWith("Comes at ") } && texts.none { "TfL" in it })
        assertEquals(listOf(listOf("73")), followed.map { it.lines })
    }

    @Test
    @Config(qualifiers = "ar-rEG-w360dp-h800dp-xhdpi")
    fun `the numbers of an option are written as the phone's language does`() {
        val texts = shownWithBuses(tfls = 12.minutes, earlier = 8.minutes)

        assertTrue("$texts", texts.containsAll(listOf("Leave in ٦ min", "Leave in ٢", "Walk ٥ min")))
    }

    @Test
    fun `an option whose departure cannot be caught says so instead of when to leave`() {
        val texts = shownWithBuses(tfls = 3.minutes, earlier = 2.minutes)

        assertTrue("$texts", "You cannot catch this departure at your pace." in texts)
        assertTrue("$texts", texts.none { it.startsWith("Leave") })
        assertEquals(emptyList<Departure>(), followed)
    }

    /** A time on its own, such as `1:11 PM`. */
    private val clockTime = Regex("""\d{1,2}:\d{2}\D*""")

    /** TfL chose the Mildmay train in 12 minutes, which is now [tfls] away. */
    private fun shownWithTrains(tfls: Duration, status: Departure.Status, other: Duration? = null): List<String> {
        val now = Clock.System.now() - 30.seconds
        val ends = listOf(Stop(listOf("B"), "Camden Road"), Stop(listOf("C"), "Stratford"))
        val planned = now + 12.minutes
        val ride = JourneyLeg.Ride(
            "Mildmay line to Stratford", planned, planned, now + 40.minutes, ends[0], ends[1],
            Line(TransportMode.OVERGROUND, "Mildmay", "mildmay"),
            JourneyLeg.Service(TransportMode.OVERGROUND, "mildmay", "Outbound"),
        )
        val chosen = Departure(
            listOf("Mildmay"), "Stratford", emptyList(), now + tfls, status,
            scheduledTime = planned, destinationNaptanId = "C", lineIds = listOf("mildmay"),
        )
        val another = other?.let {
            chosen.copy(time = now + it, status = Departure.Status.Expected, scheduledTime = now + it)
        }
        val routes = mapOf("mildmay" to listOf(LineRoute("", ends)))
        return shownWith(ride, LiveDepartures(listOfNotNull(chosen, another), routes, now))
    }

    @Test
    fun `with TfL's train late, the times follow its live time, and a train before it is among the next ones`() {
        val texts = shownWithTrains(tfls = 17.minutes, Departure.Status.Expected, other = 14.minutes)

        assertTrue("$texts", texts.containsAll(listOf("Leave in 11 min", "Next ones you can catch")))
        assertTrue("$texts", texts.any { it.startsWith("Planned arrival") })
        assertTrue("$texts", texts.any(clockTime::matches))
        assertTrue("$texts", texts.none { " – " in it })
    }

    @Test
    fun `only with TfL's train on time does an option say when the journey starts and ends`() {
        val onTime = shownWithTrains(tfls = 12.minutes, Departure.Status.Expected)
        assertTrue("$onTime", onTime.any { " – " in it })
        assertTrue("$onTime", onTime.none { it.startsWith("Planned arrival") })

        val early = shownWithTrains(tfls = 10.minutes, Departure.Status.Expected)
        assertTrue("$early", early.none { " – " in it })
        assertTrue("$early", early.any { it.startsWith("Planned arrival") })
    }

    @Test
    fun `with TfL's train cancelled or without an estimate, an option says so instead of when to leave`() {
        val said = mapOf(
            Departure.Status.Cancelled to "Cancelled",
            Departure.Status.NoEstimate to "Delayed, no estimate",
        )
        for ((status, text) in said) {
            val texts = shownWithTrains(tfls = 12.minutes, status)

            assertTrue("$texts", text in texts)
            assertTrue("$texts", texts.any { it.startsWith("Planned arrival") })
            assertTrue("$texts", texts.none { it.startsWith("Leave") || " – " in it || clockTime.matches(it) })
        }
    }

    /** The texts for a bus at 08:20 and an arrival at 08:55 on 5 January, on a phone in Paris. */
    private fun shownFor(chosen: ChosenTime, now: String): List<String> {
        val before = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Paris"))
        Settings.System.putString(
            RuntimeEnvironment.getApplication().contentResolver, Settings.System.TIME_12_24, "24",
        )
        try {
            val stops = listOf(Stop(listOf("490000129D"), "King's Cross", letter = "D"), Stop(listOf("490000248Z"), "Victoria"))
            val ride = JourneyLeg.Ride(
                "73 bus to Victoria", Instant.parse("2027-01-05T08:20:00Z"), null,
                Instant.parse("2027-01-05T08:55:00Z"), stops[0], stops[1],
                Line(TransportMode.BUS, "73", "73"), JourneyLeg.Service(TransportMode.BUS, "73", "Outbound"),
            )
            val walk = JourneyLeg.Walk("Walk to King's Cross", 525.0, 15.minutes)
            val option = Journey(ride.departsAt, ride.arrivesAt, listOf(walk, ride))
                .judgedWith(briskSettings, live = null, chosen)
            return shown {
                OptionCard(
                    option, isSelected = true, live = null, statuses = emptyMap(), Instant.parse(now),
                    onSelect = {}, onOpenSettings = {}, onFollow = {}, chosen,
                )
            }.keys.toList()
        } finally {
            TimeZone.setDefault(before)
        }
    }

    private fun onTheFifth(kind: ChosenTime.Kind, time: String) =
        ChosenTime(kind, LocalDateTime.parse("2027-01-05T$time"))

    @Test
    fun `an option for a chosen time has the clock time to leave in London, with the day unless it is today`() {
        val chosen = onTheFifth(ChosenTime.Kind.ArriveBy, "09:00")
        val tomorrow = shownFor(chosen, now = "2027-01-04T12:00:00Z")

        val expected = listOf("Leave tomorrow at 08:14", "08:14 – 08:55", "08:20 to 08:55: 73 bus to Victoria", "From King's Cross (Stop D)")
        assertTrue("$tomorrow", tomorrow.containsAll(expected))
        assertTrue("$tomorrow", tomorrow.none { "earlier" in it || "cannot" in it || "late" in it })

        val today = shownFor(chosen, now = "2027-01-05T00:30:00Z")
        assertTrue("$today", "Leave at 08:14" in today)
        val later = shownFor(chosen, now = "2027-01-02T12:00:00Z")
        // With the year between them when that is not the current one.
        assertTrue("$later", later.any { it.startsWith("Leave Tue, Jan 5") && it.endsWith(" at 08:14") })
    }

    @Test
    fun `an option for a chosen time says all that is wrong with it beside the time to leave`() {
        val late = shownFor(onTheFifth(ChosenTime.Kind.ArriveBy, "08:50"), now = "2027-01-05T08:15:00Z")
        val expected =
            listOf("Leave at 08:14", "The time to leave has passed, so you cannot make this.", "Arrives 5 min after 08:50.")
        assertTrue("$late", late.containsAll(expected))

        val early = shownFor(onTheFifth(ChosenTime.Kind.LeaveAt, "08:15"), now = "2027-01-05T07:00:00Z")
        assertTrue("$early", "You cannot catch this if you leave at 08:15." in early)
    }

    private val tube = JourneyLeg.Ride(
        "Victoria line to Victoria", Clock.System.now() + 12.minutes, null, Clock.System.now() + 40.minutes,
        Stop(listOf("A"), "King's Cross"), Stop(listOf("B"), "Victoria"),
        Line(TransportMode.TUBE, "Victoria", "victoria"), JourneyLeg.Service(TransportMode.TUBE, "victoria", null),
    )

    @Test
    fun `the selected way offers its next five departures, and another only says when they come`() {
        val now = Clock.System.now() - 30.seconds
        val trains = (1..7).map {
            Departure(
                listOf("Victoria"), "Victoria", emptyList(), now + (it * 8).minutes,
                destinationNaptanId = "B", lineIds = listOf("victoria"),
            )
        }
        val live = LiveDepartures(trains, mapOf("victoria" to listOf(LineRoute("", listOf(tube.from, tube.to)))), now)

        val selected = shownWith(tube, live)
        assertEquals("$selected", 5, selected.count { it.startsWith("Comes at ") })
        assertEquals("$selected", 5, selected.count { it.startsWith("There by about ") })
        assertTrue("$selected", "About every 8 min" in selected)
        assertEquals(5, followed.size)

        followed.clear()
        val other = shownWith(tube, live, isSelected = false)
        assertTrue("$other", "About every 8 min" in other && other.any { it.startsWith("Next at ") })
        assertTrue("$other", other.none { it.startsWith("Comes at ") })
        assertEquals(emptyList<Departure>(), followed)

        val none = shownWith(tube, live.copy(departures = emptyList()))
        assertTrue("$none", "TfL lists no others that you can catch yet." in none)
    }

    @Test
    fun `a journey that starts at a station gives the way into it in minutes`() {
        val texts = shownWith(tube, LiveDepartures(emptyList(), emptyMap(), Clock.System.now()), walks = false)

        assertTrue("$texts", texts.any { it.startsWith("Starts at King's Cross, so only 2 min is counted") })
    }
}
