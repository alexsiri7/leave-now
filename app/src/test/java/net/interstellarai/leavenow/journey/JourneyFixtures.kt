package net.interstellarai.leavenow.journey

import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.runBlocking
import net.interstellarai.leavenow.settings.PaceProfile
import net.interstellarai.leavenow.settings.Settings
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.Journey
import net.interstellarai.leavenow.tfl.JourneyAnswer
import net.interstellarai.leavenow.tfl.LineRoute
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.fixture
import net.interstellarai.leavenow.tfl.respondJson

val briskSettings = Settings(
    PaceProfile.entries.associateWith { it.defaultMetresPerSecond },
    PaceProfile.Brisk,
    bufferSeconds = 60,
    tflKey = null,
)

private fun tflAnswering(fixture: String) = TflClient(MockEngine { respondJson(fixture(fixture)) })

fun recordedJourneys(fixture: String): List<Journey> = runBlocking {
    (tflAnswering(fixture).journeys("51.5,-0.1", "51.6,-0.1") as JourneyAnswer.Planned).journeys
}

fun recordedRoutes(fixture: String): List<LineRoute> = runBlocking { tflAnswering(fixture).routes("line", "Inbound") }

/** For Tube and DLR. */
fun recordedDepartures(fixture: String): List<Departure> =
    runBlocking { tflAnswering(fixture).departures("ID1", TransportMode.TUBE) }
