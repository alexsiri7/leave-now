package net.interstellarai.leavenow.alarm

import android.os.UserManager
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.TransportMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@RunWith(RobolectricTestRunner::class)
@Config(application = TripApplication::class)
class LockedPhoneTest {
    private val app = ApplicationProvider.getApplicationContext<TripApplication>()
    private val user = shadowOf(app.getSystemService(UserManager::class.java))
    private val scope = MainScope()

    private val journey get() = app.alarms.current.value as FollowedJourney

    @After
    fun stopChecking() = scope.cancel()

    private fun departures(): List<Departure> =
        runBlocking { app.departuresForAlarm("490000001A", TransportMode.BUS) }

    @Test
    fun `before the first unlock nothing is sent and the plan is kept`() {
        user.setUserUnlocked(false)
        val followed = journeyLeavingIn(40.minutes, Clock.System.now()).withGoal()
        runBlocking { app.alarms.start(followed) }

        scope.launch { app.keepCheckingJourney() }
        waitUntil("the check to fail") { journey.lastCheckFailed }

        assertEquals(followed.leaveAt, journey.leaveAt)
        assertEquals(followed.soundsAt, journey.soundsAt)
        assertThrows(TflException::class.java) { departures() }
        assertEquals(emptyList<String>(), app.requests)

        user.setUserUnlocked(true)
        runBlocking { app.alarms.start(journeyLeavingIn(40.minutes, followed.startedAt + 1.seconds).withGoal()) }
        waitUntil("a request for journeys") { app.requests.any { "/Journey/" in it } }
        app.answers = mapOf("StopPoint/490000001A" to "[]")
        assertEquals(emptyList<Departure>(), departures())
    }
}
