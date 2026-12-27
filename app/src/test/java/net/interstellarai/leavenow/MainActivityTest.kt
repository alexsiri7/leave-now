package net.interstellarai.leavenow

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import net.interstellarai.leavenow.alarm.ReadableAlarmApplication
import net.interstellarai.leavenow.alarm.journeyLeavingIn
import net.interstellarai.leavenow.ui.ShownTexts
import net.interstellarai.leavenow.ui.leaveAtText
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
}
