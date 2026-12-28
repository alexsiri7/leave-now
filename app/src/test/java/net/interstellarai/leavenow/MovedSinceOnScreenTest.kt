package net.interstellarai.leavenow

import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import net.interstellarai.leavenow.alarm.AlarmService
import net.interstellarai.leavenow.alarm.journeyLeavingIn
import net.interstellarai.leavenow.alarm.withGoal
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.storage.testCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

class MovingApplication : LeaveNowApplication() {
    var reads = 0
    var locationCancelled = 0
    var locationHold: CompletableDeferred<Unit>? = null
    val asked = CopyOnWriteArrayList<String>()
    private val cipher = testCipher()

    override fun alarmCipher() = cipher

    override suspend fun readLocation(): LocationResult {
        try {
            locationHold?.await()
        } catch (e: CancellationException) {
            locationCancelled++
            throw e
        }
        reads++
        return LocationResult.Found(Coordinates(51.5155, -0.104))
    }

    override fun httpEngine() = MockEngine {
        asked += it.url.toString()
        respondError(HttpStatusCode.ServiceUnavailable)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = MovingApplication::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MovedSinceOnScreenTest {
    private val app = ApplicationProvider.getApplicationContext<MovingApplication>()

    private fun advanceSeconds(seconds: Int = 60) = repeat(seconds) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        Thread.sleep(5)
    }

    @Test
    fun `opening asks from the new position, once per opening, and never after leaving`() {
        runBlocking { app.alarms.start(journeyLeavingIn(300.minutes, Clock.System.now()).withGoal()) }
        val service = Robolectric.buildService(AlarmService::class.java, Intent()).create().startCommand(0, 1)
        advanceSeconds()
        assertEquals(emptyList<String>(), app.asked.toList())
        assertEquals(0, app.reads)

        val activity = Robolectric.buildActivity(MainActivity::class.java).setup()
        advanceSeconds()
        assertTrue("${app.asked}", app.asked.any { "51.515500" in it && "Journey" in it })
        assertEquals(1, app.reads)

        activity.pause().stop()
        advanceSeconds()
        assertEquals(1, app.reads)

        activity.start().resume()
        advanceSeconds()
        assertEquals(2, app.reads)

        activity.close()
        service.destroy()
    }

    @Test
    fun `no location is read for a journey from a named place`() {
        val named = journeyLeavingIn(300.minutes, Clock.System.now()).withGoal()
            .let { it.copy(goal = it.goal!!.copy(startName = "Home")) }
        runBlocking { app.alarms.start(named) }
        val service = Robolectric.buildService(AlarmService::class.java, Intent()).create().startCommand(0, 1)
        advanceSeconds()

        val activity = Robolectric.buildActivity(MainActivity::class.java).setup()
        advanceSeconds()
        assertEquals(0, app.reads)
        assertEquals(emptyList<String>(), app.asked.toList())

        activity.close()
        service.destroy()
    }

    @Test
    fun `a location reading under way is cancelled when the user leaves`() {
        runBlocking { app.alarms.start(journeyLeavingIn(300.minutes, Clock.System.now()).withGoal()) }
        val service = Robolectric.buildService(AlarmService::class.java, Intent()).create().startCommand(0, 1)
        val hold = CompletableDeferred<Unit>()
        app.locationHold = hold

        val activity = Robolectric.buildActivity(MainActivity::class.java).setup()
        advanceSeconds(5)
        assertEquals(0, app.reads)
        assertEquals(0, app.locationCancelled)
        assertEquals(emptyList<String>(), app.asked.toList())

        activity.pause().stop()
        advanceSeconds(5)
        hold.complete(Unit)
        advanceSeconds(5)
        assertEquals(1, app.locationCancelled)
        assertEquals(0, app.reads)
        assertEquals(emptyList<String>(), app.asked.toList())

        app.locationHold = null
        activity.start().resume()
        advanceSeconds()
        assertEquals(1, app.reads)
        assertTrue("${app.asked}", app.asked.any { "51.515500" in it && "Journey" in it })

        activity.close()
        service.destroy()
    }
}
