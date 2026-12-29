package net.interstellarai.leavenow.devicetest

import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Not tests by themselves: scripts/device-tests.sh restarts the phone after each. It then runs [AfterReboot] for
 * [followJourney], and checks that the alarm sounds for [startAlarm].
 */
class BeforeReboot {
    @get:Rule
    val timeLimit = Phone.timeLimit()

    private val phone = Phone()

    @Before
    fun startAfresh() {
        phone.startAfresh()
        phone.allowNotifications()
        phone.allowExactAlarms()
    }

    /** "Phone restarted" of `openspec/specs/journey-following/spec.md`. */
    @Test
    fun followJourney() {
        // The alarm is due 3 minutes before. Until then the phone has time to restart.
        phone.followedLeaveAt = Trip(phone).followToWork(leaveInMinutes = 15)
    }

    @Test
    fun startAlarm() {
        // The alarm is due 3 minutes before. It still sounds, at once, if the phone takes longer than that to restart.
        Trip(phone).followToWork(leaveInMinutes = 6)
    }
}
