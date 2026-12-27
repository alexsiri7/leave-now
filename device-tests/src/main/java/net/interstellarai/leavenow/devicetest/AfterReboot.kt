package net.interstellarai.leavenow.devicetest

import org.junit.Rule
import org.junit.Test
import java.time.LocalDateTime

/** Not a test by itself: scripts/device-tests.sh runs it after [BeforeReboot.followJourney] and a restart. */
class AfterReboot {
    @get:Rule
    val timeLimit = Phone.timeLimit(seconds = 1_500)

    private val phone = Phone()

    /** "Phone restarted" of `openspec/specs/journey-following/spec.md`. */
    @Test
    fun journeyIsStillFollowed() {
        val leaveAt = phone.followedLeaveAt
        val alarmAt = leaveAt.minusMinutes(10)
        check(LocalDateTime.now(LONDON) < alarmAt) { "The phone took until after $alarmAt to restart" }

        // Before the app is opened, because that could set an alarm that the restart lost.
        phone.assertSoundsAt(alarmAt)
        Trip(phone).expectFollowed(leaveAt, line = "73")
        phone.expectWords(containing("Work"))
    }
}
