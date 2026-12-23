package net.interstellarai.leavenow

import android.provider.Settings
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlin.time.Instant

/** Answers for TfL with one stop, and one bus due when the test says. */
class DeviceTestApplication : LeaveNowApplication() {
    override fun httpEngine(): HttpClientEngine = MockEngine { request ->
        val path = request.url.encodedPath
        val answer = when {
            path.endsWith("/Search") -> """{"matches": [{"id": "490000129D", "name": "Test Stop", "modes": ["bus"]}]}"""
            path.endsWith("/Arrivals") -> arrivals()
            else -> """{"id": "490000129D", "commonName": "Test Stop", "lat": 51.5, "lon": -0.1, "modes": ["bus"]}"""
        }
        respond(answer, headers = headersOf(HttpHeaders.ContentType, "application/json"))
    }

    private fun arrivals(): String {
        val arrival = Instant.fromEpochMilliseconds(Settings.Global.getLong(contentResolver, "leave_now_test_arrival"))
        return """
            [{
                "vehicleId": "LTZ1505",
                "naptanId": "490000129D",
                "lineName": "73",
                "destinationName": "Victoria",
                "expectedArrival": "$arrival"
            }]
        """
    }
}
