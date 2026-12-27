package net.interstellarai.leavenow.devicetest

import androidx.test.uiautomator.By
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import java.time.LocalDateTime

/**
 * Not tests by themselves: scripts/device-tests.sh restarts the phone after each. It then runs [AfterReboot] for
 * [followJourney], and checks that the alarm sounds for [startAlarm].
 */
class BeforeReboot {
    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(ExpectedToFailRule()).around(Phone.timeLimit())

    private val phone = Phone()

    @Before
    fun startAfresh() {
        phone.startAfresh()
        phone.allowNotifications()
        phone.allowExactAlarms()
    }

    /** "Phone restarted" of `openspec/specs/journey-following/spec.md`. */
    @Test
    @ExpectedToFail("#116")
    fun followJourney() {
        phone.allowLocation()
        phone.setPosition(Position(51.4975, -0.1040))
        val trip = Trip(phone)
        trip.open()
        trip.setPlace("Work", Address.SAMPLE_STREET)
        // The alarm is due 10 minutes before. Until then the phone has time to restart.
        val leaveAt = LocalDateTime.now(LONDON).plusMinutes(22)
        phone.followedLeaveAt = leaveAt
        phone.letWaysBe(Way("73", leaveAt, arriveAt = leaveAt.plusMinutes(30)))
        trip.choose("Work")
        trip.follow()
    }

    @Test
    fun startAlarm() {
        // With a walk this long the alarm still sounds, at once, if the phone takes over two minutes to restart.
        phone.openBoard(leaveInSeconds = 120, walkSeconds = 1800)
        phone.setAlarm()
        phone.find(By.text("Cancel alarm"))
    }
}
