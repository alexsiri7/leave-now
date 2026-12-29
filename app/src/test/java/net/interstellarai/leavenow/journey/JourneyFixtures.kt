package net.interstellarai.leavenow.journey

import kotlinx.datetime.toJavaLocalDateTime
import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.runBlocking
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.settings.PaceProfile
import net.interstellarai.leavenow.settings.Settings
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.Journey
import net.interstellarai.leavenow.tfl.LineRoute
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.fixture
import net.interstellarai.leavenow.tfl.respondJson
import net.interstellarai.leavenow.tfl.toLondonTime
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

val briskSettings = Settings(
    PaceProfile.entries.associateWith { it.defaultMetresPerSecond },
    PaceProfile.Brisk,
    bufferSeconds = 60,
    tflKey = null,
)

fun tflAnswering(fixture: String) = TflClient(MockEngine { respondJson(fixture(fixture)) })

fun recordedJourneys(fixture: String): List<Journey> = runBlocking {
    tflAnswering(fixture).journeys(Coordinates(51.5, -0.1), Coordinates(51.6, -0.1))
}

fun recordedRoutes(fixture: String): List<LineRoute> = runBlocking { tflAnswering(fixture).routes("line") }

/** For Tube and DLR. */
fun recordedDepartures(fixture: String): List<Departure> =
    runBlocking { tflAnswering(fixture).departures("ID1", TransportMode.TUBE) }

/**
 * TfL's answer with one way: a walk at the pace of [briskSettings], unless TfL starts [atStop], and then a ride, 25 minutes
 * long. [leaveAt] is for a walk of 4 minutes and a minute of buffer.
 */
fun journeysToLeaveFor(
    leaveAt: Instant,
    line: String = "73",
    mode: String = "bus",
    atStop: Boolean = false,
    walkMinutes: Int = 4,
): String {
    val departs = (leaveAt + 5.minutes).toLondonTime().toJavaLocalDateTime()
    val arrives = departs.plusMinutes(25)
    // TfL walks more slowly.
    val start = departs.minusMinutes(walkMinutes + 3L)
    fun point(id: String) = """{"commonName": "$id", "naptanId": "$id", "individualStopId": "$id"}"""
    val walk = """{"mode": {"id": "walking"}, "instruction": {"summary": "Walk"}, "distance": ${walkMinutes * 60 * 1.75},
         "departureTime": "$start", "arrivalTime": "$departs",
         "departurePoint": ${point("HERE")}, "arrivalPoint": ${point("STOP")}},""".takeUnless { atStop }.orEmpty()
    return """{"journeys": [{"startDateTime": "$start", "arrivalDateTime": "$arrives", "legs": [$walk
        {"mode": {"id": "$mode"}, "instruction": {"summary": "$line"},
         "routeOptions": [{"lineIdentifier": {"id": "$line", "name": "$line"}}],
         "departureTime": "$departs", "arrivalTime": "$arrives",
         "departurePoint": ${point("STOP")}, "arrivalPoint": ${point("END")}}]}]}"""
}
