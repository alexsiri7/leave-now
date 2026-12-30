package net.interstellarai.leavenow.alarm

import android.os.Looper
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/**
 * For what another thread does, which the main looper's own clock does not wait for. Each round lets a second pass on
 * that clock, so their number is limited: without one, the looper would get past the time that an alarm sounds for.
 */
internal fun waitUntil(what: String = "the condition", condition: () -> Boolean) {
    repeat(380) { round ->
        if (condition()) return
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        // More patient once it is clear that the machine is busy: about 10 seconds in all.
        Thread.sleep(if (round < 200) 5 else 50)
    }
    throw AssertionError("Waited in vain for $what")
}
