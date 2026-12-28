package net.interstellarai.leavenow.devicetest

import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.regex.Pattern

class MapsTest {
    @get:Rule
    val timeLimit = Phone.timeLimit()

    private val phone = Phone()

    @Before
    fun startAfresh() {
        phone.startAfresh()
        phone.letBusArrive("73", inSeconds = 600)
    }

    @After
    fun stop() = phone.startAfresh()

    /** "No network" of `openspec/specs/maps/spec.md`. MapLibre's native code, which draws the map, runs on Android only. */
    @Test
    fun noNetwork() {
        // Before the app first opens, so that it cannot have stored a map from elsewhere.
        phone.useAirplaneMode()
        val trip = Trip(phone)
        trip.open()
        phone.saveTestStop(walkSeconds = 240)
        phone.loseNetwork()
        trip.reopen()
        phone.showSavedStops()

        phone.expectOnMap("streets around the stop", panel = Pattern.compile(Phone.TEST_STOP)) { map ->
            Unit.takeIf { map.isStreetMap() && map.showsStop() }
        }
    }
}
