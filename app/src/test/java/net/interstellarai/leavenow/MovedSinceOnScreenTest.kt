package net.interstellarai.leavenow

import androidx.test.core.app.ApplicationProvider
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import net.interstellarai.leavenow.alarm.FollowedJourney
import net.interstellarai.leavenow.alarm.journeyLeavingIn
import net.interstellarai.leavenow.alarm.withGoal
import net.interstellarai.leavenow.journey.journeysToLeaveFor
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.storage.testCipher
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.respondJson
import net.interstellarai.leavenow.ui.ShownTexts
import net.interstellarai.leavenow.ui.leaveAtText
import net.interstellarai.leavenow.ui.text
import net.interstellarai.leavenow.ui.words
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

class TravellingApplication : LeaveNowApplication() {
    private val cipher = testCipher()
    val journeyRequests = mutableListOf<Url>()
    var journeys = ""
    var location: suspend () -> LocationResult = { LocationResult.Unavailable }

    override fun alarmCipher() = cipher
    override suspend fun readLocation() = location()
    override fun httpEngine() = MockEngine(
        MockEngineConfig().apply {
            dispatcher = Dispatchers.Main
            addHandler { request ->
                val isForJourneys = "/Journey/" in request.url.encodedPath
                if (isForJourneys) journeyRequests += request.url
                respondJson(if (isForJourneys) journeys else "[]")
            }
        },
    )
}

@RunWith(RobolectricTestRunner::class)
@Config(application = TravellingApplication::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MovedSinceOnScreenTest {
    @get:Rule
    val shown = ShownTexts()

    private val app = ApplicationProvider.getApplicationContext<TravellingApplication>()

    /** Stands in for the service, which does not run here. */
    private val service = MainScope()

    @After
    fun stopService() = service.cancel()

    private val now = Clock.System.now()

    /** With the alarm an hour away, as just checked. */
    private val followed = journeyLeavingIn(63.minutes, now).withGoal()
        .copy(rides = listOf(FollowedJourney.Ride("73", TransportMode.BUS, "73")), triedAt = now)

    private fun shows(text: String) = shown.nodesAfter(Duration.ZERO).any { it.text == text }

    @Test
    fun `Moved since`() {
        val twoKilometresNorth = Coordinates(51.5155, -0.104)
        val leaveAt = now + 90.minutes
        // The bus leaves from right there, 5 minutes after the time given, so only the minute of buffer counts.
        app.journeys = journeysToLeaveFor(leaveAt - 4.minutes, atStop = true)
        app.location = { LocationResult.Found(twoKilometresNorth) }
        runBlocking { app.alarms.start(followed) }
        service.launch { app.keepCheckingJourney() }

        shown.nodesOf(MainActivity::class.java)
        // The settings are read on another thread, which the main looper's own clock does not wait for.
        val isNew = (1..2_000).any {
            Thread.sleep(5)
            shows(app.words().leaveAtText(leaveAt, now))
        }
        assertTrue("${shown.nodesAfter(Duration.ZERO).mapNotNull { it.text }}", isNew)
        assertTrue(app.journeyRequests.isNotEmpty())
        assertTrue("${app.journeyRequests}", app.journeyRequests.all { "51.515500,-0.104000" in it.segments })
    }

    @Test
    fun `the location is read each time the app is opened, and no longer once the user leaves it`() {
        val readings = mutableListOf<String>()
        app.location = {
            readings += "began"
            try {
                awaitCancellation()
            } catch (e: CancellationException) {
                readings += "cancelled"
                throw e
            }
        }
        runBlocking { app.alarms.start(followed) }
        shown.nodesOf(MainActivity::class.java)
        assertEquals(listOf("began"), readings)
        shown.leave()
        assertEquals(listOf("began", "cancelled"), readings)
        shown.comeBack()
        assertEquals(listOf("began", "cancelled", "began"), readings)
    }
}
