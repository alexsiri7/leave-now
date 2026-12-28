package net.interstellarai.leavenow.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import android.app.Application
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.stops.BoardState
import net.interstellarai.leavenow.stops.DepartureRow
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.Disruption
import net.interstellarai.leavenow.tfl.Line
import net.interstellarai.leavenow.tfl.LineStatus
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
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LineStatusNoticesTest {
    @get:Rule
    val shown = ShownTexts()

    private val victoria = Line(TransportMode.TUBE, "Victoria", "victoria")
    private val reason = "Victoria Line: Severe delays due to an earlier signal failure at Brixton."
    private val severeDelays = LineStatus.Reported(listOf(Disruption("Severe Delays", reason)))

    private fun string(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun noticesFor(status: LineStatus?): Set<String> {
        val statuses = status?.let { mapOf("victoria" to it) }.orEmpty()
        return shown { LineStatusNotices(listOf(victoria), statuses) }.keys
    }

    @Test
    fun `severe delays are shown with the line, and TfL's reason after a tap`() {
        val details = string(R.string.line_status_show_all)
        val nodes = shown.nodes { LineStatusNotices(listOf(victoria), mapOf("victoria" to severeDelays)) }
        val texts = nodes.flatMap { it.texts() }.toSet()
        assertEquals(setOf("Victoria", "Severe Delays", details), texts)

        nodes.first { it.config.getOrNull(SemanticsActions.OnClick) != null }.press()
        val after = shown.nodesAfter(100.milliseconds).flatMap { it.texts() }.toSet()
        assertEquals(setOf("Victoria", "Severe Delays", reason, string(R.string.line_status_show_less)), after)
    }

    @Test
    fun `a departure on a line with severe delays says so`() {
        val time = Instant.parse("2026-12-26T13:00:00Z")
        val departure = Departure(listOf("Victoria"), "Brixton", emptyList(), time, lineIds = listOf("victoria"))
        val texts = shown {
            DepartureRow(
                BoardState.Row(departure, secondsLeft = 420, catchable = true),
                TransportMode.TUBE,
                onStartAlarm = {},
                statuses = mapOf("victoria" to severeDelays),
            )
        }.keys

        assertTrue("$texts", "Severe Delays" in texts)
    }

    @Test
    fun `a line without an ID is unavailable, not good service`() = assertEquals(
        setOf("Victoria", string(R.string.line_status_unavailable)),
        shown { LineStatusNotices(listOf(victoria.copy(id = null)), emptyMap()) }.keys,
    )

    @Test
    fun `only good service shows nothing, not a status that is unavailable or not read yet`() {
        assertEquals(emptySet<String>(), noticesFor(LineStatus.Reported(emptyList())))
        assertEquals(
            setOf("Victoria", string(R.string.line_status_unavailable)),
            noticesFor(LineStatus.Unavailable),
        )
        assertEquals(setOf("Victoria", string(R.string.line_status_checking)), noticesFor(null))
    }
}
