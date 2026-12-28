package net.interstellarai.leavenow.devicetest

import android.os.SystemClock
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.regex.Pattern
import kotlin.math.ceil

class WalkRecordingTest {
    @get:Rule
    val timeLimit = Phone.timeLimit()

    private val phone = Phone()

    @Before
    fun startAfresh() = phone.startAfresh()

    @After
    fun stop() {
        phone.shell("pm clear $APP")
    }

    @Test
    fun aWalkIsTimedWhileTheProcessIsKilledAndBecomesTheExactWalkTime() {
        phone.openBoard(leaveInSeconds = 600, walkSeconds = 1800)
        val beforeStart = SystemClock.elapsedRealtime()
        phone.tap("Time this walk")
        phone.find(By.text("Stop timing"))
        val afterStart = SystemClock.elapsedRealtime()
        phone.goHome()
        phone.killApp()
        Thread.sleep(5_000)

        phone.openApp()
        phone.showSavedStops()
        phone.find(By.text("Stop timing"))
        val beforeStop = SystemClock.elapsedRealtime()
        phone.tap("Stop timing")
        val result = phone.find(By.text(Pattern.compile("Your walk to .* took \\d+ s\\."))).text
        val afterStop = SystemClock.elapsedRealtime()
        phone.find(By.text("Its walk time now is 1800 s."))

        val recorded = result.substringAfterLast("took ").substringBefore(" s.").toInt()
        val possible = seconds(beforeStop - afterStart)..seconds(afterStop - beforeStart)
        assertTrue("$recorded s is not in $possible", recorded in possible)

        phone.tap("Use as exact walk time")
        phone.find(By.textStartsWith("Test Stop")).click()
        phone.find(By.text("Walk time ${(recorded.toInt() + 59) / 60} min, plus 1 min buffer."))
    }

    private fun seconds(millis: Long) = ceil(millis / 1000.0).toInt()
}
