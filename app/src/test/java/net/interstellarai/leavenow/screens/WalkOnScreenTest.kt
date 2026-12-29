package net.interstellarai.leavenow.screens

import android.os.SystemClock
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ceil

class WalkOnScreenTest : OnScreen() {
    @Test
    fun `a walk is timed while the app is closed, and becomes the exact walk time`() {
        open()
        openSavedStops()
        letBusesArrive("73" to 45 * 60)
        saveStop("Test Stop", walkSeconds = 1800)
        tap("Test Stop")
        val beforeStart = SystemClock.elapsedRealtime()
        tap("Time this walk")
        find("Stop timing")
        val afterStart = SystemClock.elapsedRealtime()
        activity.close()
        passes(seconds = 5)

        open()
        openSavedStops()
        find("Stop timing")
        val beforeStop = SystemClock.elapsedRealtime()
        tap("Stop timing")
        findPart("Your walk to Test Stop took ")
        val afterStop = SystemClock.elapsedRealtime()
        find("Its walk time now is 1800 s.")

        val result = words().single { it.startsWith("Your walk to Test Stop took ") }
        val recorded = result.substringAfter("took ").substringBefore(" s.").toInt()
        val possible = seconds(beforeStop - afterStart)..seconds(afterStop - beforeStart)
        assertTrue("$recorded s is not in $possible", recorded in possible)

        tap("Use as exact walk time")
        tap("Test Stop")
        find("Walk time ${(recorded + 59) / 60} min, plus 1 min buffer.")
    }

    private fun seconds(millis: Long) = ceil(millis / 1000.0).toInt()
}
