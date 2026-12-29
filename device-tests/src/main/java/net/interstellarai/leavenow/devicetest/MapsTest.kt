package net.interstellarai.leavenow.devicetest

import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class MapsTest {
    @get:Rule
    val timeLimit = Phone.timeLimit()

    private val phone = Phone()

    @Before
    fun startAfresh() {
        phone.startAfresh()
        phone.allowNotifications()
        phone.allowExactAlarms()
    }

    @After
    fun stop() = phone.startAfresh()

    /**
     * "No network" of `openspec/specs/maps/spec.md`, on the map of a followed journey, because nothing opens the saved
     * stops any more. MapLibre's native code, which draws the map, runs on Android only.
     */
    @Test
    fun noNetwork() {
        // Before the app first opens, so that it cannot have stored a map from elsewhere.
        phone.useAirplaneMode()
        // Late enough for no alarm to get in the way.
        Trip(phone).followToWork(leaveInMinutes = 30)
        phone.loseNetwork()
        phone.restartApp()

        phone.expectOnMap("streets under the journey") { map ->
            // The journey is by bus, whose line is red.
            Unit.takeIf { map.isStreetMap() && map.showsRed() }
        }
    }
}
