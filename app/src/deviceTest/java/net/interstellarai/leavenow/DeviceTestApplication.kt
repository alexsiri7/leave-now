package net.interstellarai.leavenow

import android.provider.Settings
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import net.interstellarai.leavenow.settings.DEFAULT_BUFFER_SECONDS
import java.io.IOException
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Answers for TfL with one stop and one bus, due when the test says. The test can replace that bus with the next one,
 * or take the network away.
 */
class DeviceTestApplication : LeaveNowApplication() {
    override fun httpEngine(): HttpClientEngine = MockEngine { request ->
        if (Settings.Global.getInt(contentResolver, "leave_now_test_offline", 0) == 1) throw IOException("Offline")
        val path = request.url.encodedPath
        val answer = when {
            path.endsWith("/Search") -> """{"matches": [{"id": "490000129D", "name": "Test Stop", "modes": ["bus"]}]}"""
            path.endsWith("/Arrivals") -> arrivals()
            else -> """{"id": "490000129D", "commonName": "Test Stop", "lat": 51.5, "lon": -0.1, "modes": ["bus"]}"""
        }
        respond(answer, headers = headersOf(HttpHeaders.ContentType, "application/json"))
    }

    private fun arrivals(): String {
        val beforeBuffer = Settings.Global.getLong(contentResolver, "leave_now_test_arrival_before_buffer")
        val arrival = Instant.fromEpochMilliseconds(beforeBuffer) + DEFAULT_BUFFER_SECONDS.seconds
        val next = Settings.Global.getLong(contentResolver, "leave_now_test_next_arrival", 0)
        return if (next == 0L) bus("LTZ1505", arrival) else bus("LTZ1484", Instant.fromEpochMilliseconds(next))
    }

    private fun bus(vehicleId: String, arrival: Instant) = """
            [{
                "vehicleId": "$vehicleId",
                "naptanId": "490000129D",
                "lineName": "73",
                "destinationName": "Victoria",
                "expectedArrival": "$arrival"
            }]
        """
}
