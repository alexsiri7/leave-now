package net.interstellarai.leavenow.devicetest

import android.net.Uri
import net.interstellarai.leavenow.devicetest.Phone.Companion.waitFor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import java.util.regex.Pattern
import kotlin.math.abs

/**
 * One test for each scenario of "The position is sent only for a walk or a journey" in
 * `openspec/specs/on-device-data/spec.md`, by its name.
 */
class OnDeviceDataTest {
    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(ExpectedToFailRule()).around(Phone.timeLimit())

    private val phone = Phone()

    /** Not where a stop is, because the app may send that. */
    private val position = Position(51.4975, -0.1040)

    @Before
    fun startAfresh() {
        phone.startAfresh()
        phone.letBusesArrive("73" to 600)
        phone.allowLocation()
        phone.setPosition(position)
    }

    @After
    fun stop() = phone.startAfresh()

    @Test
    @ExpectedToFail("#63")
    fun homeScreen() {
        phone.openApp()
        // An exact walk time would leave the app no reason to ask for the walk.
        phone.saveStop("Test Stop", walkSeconds = null)
        // Otherwise a position that this test cannot recognise would pass for one that is not sent.
        phone.planJourney()
        waitFor("the position to be noted in a request") { phone.requests().any { it.containsPosition() } }
        phone.goHome()
        phone.killApp()
        val earlier = phone.requests().size

        phone.openApp()
        val map = streetsOnMap()
        phone.swipeAcross(map)
        streetsOnMap()

        val sent = phone.requests().drop(earlier).filter { it.containsPosition() }
        assertEquals("Requests with the position", emptyList<Uri>(), sent)
    }

    private fun streetsOnMap() =
        phone.expectOnMap("streets", Pattern.compile("Test Stop")) { map -> map.area.takeIf { map.isStreetMap() } }

    /** However many decimals it has. */
    private fun Uri.containsPosition(): Boolean {
        val numbers = Regex("""-?\d+\.\d+""").findAll(Uri.decode(toString())).map { it.value.toDouble() }.toList()
        return listOf(position.latitude, position.longitude).all { part -> numbers.any { abs(it - part) < 0.001 } }
    }

    @Test
    @ExpectedToFail("#71")
    fun readingTheExplanation() {
        phone.openApp()
        phone.openLocationSettings()

        // The walk and the journey count only from the sentence that names TfL. An earlier one may say when the app reads
        // the position without sending it.
        val tflGetsIt = Pattern.compile(
            """(?is)(?=.*\b(where you are|current location)\b)(.*\.\s)?""" +
                """(?=[^.]*\bTfL\b)(?=.*\bwalk\b[^.]*\bstop\b)(?=.*\bjourney\b).*""",
        )
        phone.expectWords(tflGetsIt)
    }
}
