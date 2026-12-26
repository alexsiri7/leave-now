package net.interstellarai.leavenow.ui

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import net.interstellarai.leavenow.journey.briskSettings
import net.interstellarai.leavenow.stops.BoardState
import net.interstellarai.leavenow.stops.DepartureRow
import net.interstellarai.leavenow.stops.SavedStop
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.TransportMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DepartureRowTest {
    @get:Rule
    val shown = ShownTexts()

    private val now = Instant.parse("2026-12-26T13:00:00Z")
    private val stop = SavedStop("490000129D", "Islington Green", 51.5, -0.1, TransportMode.BUS, 240, 0)

    /** How many alarms start when everything in the row that can be pressed is pressed once. */
    private fun alarmsFrom(away: Duration, status: Departure.Status = Departure.Status.Expected): Int {
        val departure = Departure(listOf("73"), "Victoria", emptyList(), now + away, status)
        val row = BoardState(stop, BoardState.Loaded(listOf(departure), now), settings = briskSettings).rows(now).single()
        var alarms = 0
        shown.nodes { DepartureRow(row, stop.mode, onStartAlarm = { alarms++ }, statuses = emptyMap()) }
            .mapNotNull { it.config.getOrNull(SemanticsActions.OnClick) }
            .forEach { it.action!!() }
        return alarms
    }

    @Test
    fun `a departure offers an alarm, also when it is too soon to catch`() {
        assertEquals(1, alarmsFrom(20.minutes))
        assertEquals(1, alarmsFrom(1.minutes))
    }

    @Test
    fun `a departure that is cancelled, has no estimate or has gone offers no alarm`() {
        assertEquals(0, alarmsFrom(20.minutes, Departure.Status.Cancelled))
        assertEquals(0, alarmsFrom(20.minutes, Departure.Status.NoEstimate))
        assertEquals(0, alarmsFrom((-1).minutes))
    }
}
