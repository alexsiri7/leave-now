package net.interstellarai.leavenow

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import net.interstellarai.leavenow.alarm.ReadableAlarmApplication
import net.interstellarai.leavenow.alarm.journeyLeavingIn
import net.interstellarai.leavenow.alarm.otherWaysIntent
import net.interstellarai.leavenow.alarm.withGoal
import net.interstellarai.leavenow.ui.ShownTexts
import net.interstellarai.leavenow.ui.leaveAtText
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

@RunWith(RobolectricTestRunner::class)
@Config(application = ReadableAlarmApplication::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MainActivityTest {
    @get:Rule
    val shown = ShownTexts()

    private val app = ApplicationProvider.getApplicationContext<LeaveNowApplication>()

    @Test
    fun `the app opens on the followed journey, which fills the screen`() {
        val now = Clock.System.now()
        val journey = journeyLeavingIn(129.minutes, now)
        runBlocking { app.alarms.start(journey) }

        val texts = shown.textsOf(MainActivity::class.java).keys
        val expected = listOf(app.leaveAtText(journey.leaveAt, now), "Work", app.getString(R.string.alarm_stop_following))
        assertTrue("$texts", texts.containsAll(expected))
    }

    private val otherWays = otherWaysIntent(app)
    private val toWork = app.getString(R.string.journey_to_place, "Work")

    /** Without the permission for a location, so the app asks where to start. */
    @Test
    fun `Other ways plans the followed journey again, which goes on meanwhile`() {
        runBlocking { app.alarms.start(journeyLeavingIn(129.minutes, Clock.System.now()).withGoal()) }
        val stopFollowing = app.getString(R.string.alarm_stop_following)
        assertTrue(stopFollowing in shown.textsOf(MainActivity::class.java))

        val texts = shown.textsAfter(otherWays).keys
        assertTrue("$texts", toWork in texts)
        assertFalse("$texts", stopFollowing in texts)
        assertTrue(app.alarms.isStored)

        assertTrue("opened by it", toWork in shown.textsOf(MainActivity::class.java, otherWays))
    }

    @Test
    fun `Other ways leaves the button that stops a sounding alarm on the screen`() {
        runBlocking { app.alarms.start(journeyLeavingIn(0.minutes, Clock.System.now()).withGoal()) }
        shown.textsOf(MainActivity::class.java)

        val texts = shown.textsAfter(otherWays).keys
        assertTrue("$texts", app.getString(R.string.alarm_stop_alarm) in texts)
    }
}
