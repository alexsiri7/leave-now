package net.interstellarai.leavenow

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import net.interstellarai.leavenow.alarm.Cause
import net.interstellarai.leavenow.alarm.Change
import net.interstellarai.leavenow.alarm.ReadableAlarmApplication
import net.interstellarai.leavenow.alarm.UNANSWERED_FOR
import net.interstellarai.leavenow.alarm.journeyLeavingIn
import net.interstellarai.leavenow.alarm.otherWaysIntent
import net.interstellarai.leavenow.alarm.withGoal
import net.interstellarai.leavenow.ui.ShownTexts
import net.interstellarai.leavenow.ui.entered
import net.interstellarai.leavenow.ui.leaveAtText
import net.interstellarai.leavenow.ui.press
import net.interstellarai.leavenow.ui.text
import net.interstellarai.leavenow.ui.words
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

        val texts = shown.nodesOf(MainActivity::class.java).texts()
        val expected = listOf(app.words().leaveAtText(journey.leaveAt, now), "Work", app.getString(R.string.alarm_stop_following))
        assertTrue("$texts", texts.containsAll(expected))
    }

    private fun List<SemanticsNode>.texts() = mapNotNull { it.text }

    private val gym = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=51.5,-0.1(The+Gym)"))
    private val toGym = app.getString(R.string.journey_to_place, "The Gym")

    /** Without the permission for a location, so the app asks where to start. */
    @Test
    fun `an address that arrives while a followed journey fills the screen is shown, and the journey goes on`() {
        runBlocking { app.alarms.start(journeyLeavingIn(129.minutes, Clock.System.now())) }
        val stopFollowing = app.getString(R.string.alarm_stop_following)
        assertTrue(stopFollowing in shown.nodesOf(MainActivity::class.java).texts())

        val texts = shown.nodesAfter(gym).texts()
        assertTrue("$texts", texts.containsAll(listOf(toGym, "Work")))
        assertFalse("$texts", stopFollowing in texts)
        assertTrue(app.alarms.isStored)
    }

    @Test
    fun `an address that arrives while the alarm sounds leaves the button that stops it on the screen`() {
        runBlocking { app.alarms.start(journeyLeavingIn(0.minutes, Clock.System.now())) }
        assertTrue(app.alarms.current.value!!.isSounding)
        shown.nodesOf(MainActivity::class.java)

        val texts = shown.nodesAfter(gym).texts()
        assertTrue("$texts", app.getString(R.string.alarm_stop_alarm) in texts)
        assertFalse("$texts", toGym in texts)
    }

    private val selected = Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain")
        .putExtra(Intent.EXTRA_PROCESS_TEXT, "Meeting room 3")

    @Test
    fun `selected text that the user has cleared does not come back when Android recreates the screen`() {
        val nodes = shown.nodesOf(MainActivity::class.java, selected)
        assertEquals(listOf("Meeting room 3"), nodes.entered())

        nodes.firstNotNullOf { it.config.getOrNull(SemanticsActions.SetText) }.action!!(AnnotatedString(""))
        assertEquals(listOf(""), shown.nodesAfterRecreating().entered())
    }

    @Test
    fun `selected text does not come back when the user returns to the app from the recent apps`() {
        val again = Intent(selected).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
        assertEquals(listOf(""), shown.nodesOf(MainActivity::class.java, again).entered())
    }

    @Test
    fun `an address that arrives closes the settings`() {
        val settings = app.getString(R.string.settings_title)
        shown.nodesOf(MainActivity::class.java)
            .single { it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf(settings) }.press()
        // They are read on another thread, which the main looper's own clock does not wait for.
        val isOpen = (1..2_000).any {
            Thread.sleep(5)
            settings in shown.nodesAfter(Duration.ZERO).texts()
        }
        assertTrue(isOpen)

        assertTrue(toGym in shown.nodesAfter(gym).texts())
    }

    private val otherWays = otherWaysIntent(app)
    private val toWork = app.getString(R.string.journey_to_place, "Work")

    /** Without the permission for a location, so the app asks where to start. */
    @Test
    fun `Other ways plans the followed journey again, which goes on meanwhile`() {
        runBlocking { app.alarms.start(journeyLeavingIn(129.minutes, Clock.System.now()).withGoal()) }
        val stopFollowing = app.getString(R.string.alarm_stop_following)
        assertTrue(stopFollowing in shown.nodesOf(MainActivity::class.java).texts())

        val texts = shown.nodesAfter(otherWays).texts()
        assertTrue("$texts", toWork in texts)
        assertFalse("$texts", stopFollowing in texts)
        assertTrue(app.alarms.isStored)

        assertTrue("opened by it", toWork in shown.nodesOf(MainActivity::class.java, otherWays).texts())
    }

    /** A process that did not run for a while still has it until the next second. */
    @Test
    fun `Other ways does not plan a journey that is over`() {
        runBlocking { app.alarms.start(journeyLeavingIn(129.minutes, Clock.System.now()).withGoal()) }
        shown.nodesOf(MainActivity::class.java)
        runBlocking {
            app.alarms.changeJourney(app.alarms.current.value!!.startedAt) { it.copy(leaveAt = Clock.System.now() - UNANSWERED_FOR) }
        }

        val texts = shown.nodesAfter(otherWays).texts()
        assertTrue(app.alarms.current.value != null)
        assertFalse("$texts", toWork in texts)
    }

    @Test
    fun `the app opens on a changed plan, which Other ways leaves unconfirmed`() {
        val now = Clock.System.now()
        val before = journeyLeavingIn(60.minutes, now).withGoal()
        val change = Change(Change.Kind.TakeOther, Cause(Cause.Kind.Stopped, "Victoria", "Suspended"), before.leaveAt)
        runBlocking { app.alarms.start(before.copy(leaveAt = before.leaveAt - 20.minutes, change = change)) }
        val take = app.getString(R.string.change_take_other, "73")
        val nodes = shown.nodesOf(MainActivity::class.java)
        assertTrue("${nodes.texts()}", take in nodes.texts())

        nodes.single { it.text == app.getString(R.string.journey_other_ways) }.press()
        val ways = shown.nodesAfter(Duration.ZERO)
        assertTrue("${ways.texts()}", toWork in ways.texts())
        assertFalse("${ways.texts()}", take in ways.texts())
        assertTrue(app.alarms.isStored)

        ways.first { it.text?.startsWith("Leave in ") == true }.press()
        assertTrue(take in shown.nodesAfter(Duration.ZERO).texts())
    }

    @Test
    fun `Other ways leaves the button that stops a sounding alarm on the screen`() {
        runBlocking { app.alarms.start(journeyLeavingIn(0.minutes, Clock.System.now()).withGoal()) }
        shown.nodesOf(MainActivity::class.java)

        val texts = shown.nodesAfter(otherWays).texts()
        assertTrue("$texts", app.getString(R.string.alarm_stop_alarm) in texts)
    }
}
