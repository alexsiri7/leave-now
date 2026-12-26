package net.interstellarai.leavenow

import android.content.ContentResolver
import android.provider.Settings
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.settings.DEFAULT_BUFFER_SECONDS
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val TEST_STOP = "490000129D"
private const val OTHER_STOP = "490000130X"

private class Place(val id: String, val name: String, val at: Coordinates)

private val stops = listOf(
    Place(TEST_STOP, "Test Stop", Coordinates(51.5, -0.1)),
    Place(OTHER_STOP, "Other Stop", Coordinates(51.503, -0.095)),
)

private val angel = Place("940GZZLUAGL", "Angel", Coordinates(51.5322, -0.1058))
private val bank = Place("940GZZLUBNK", "Bank", Coordinates(51.5133, -0.0886))
private val bankDlr = Place("940GZZDLBNK", "Bank", bank.at)
private val canaryWharf = Place("940GZZDLCAN", "Canary Wharf", Coordinates(51.5051, -0.0209))

/** The DLR's path goes by way of here, so that it differs from a straight line. */
private val dlrBend = Coordinates(51.52, -0.055)

/**
 * Answers for TfL with two stops, one journey, and the buses that the test asks for. It is told what to answer by
 * global settings, because the tests run outside the app's process.
 */
internal class FakeTfl(private val settings: ContentResolver) {
    /** Where the phone is, as `lat,lon` in the setting. */
    val position: Coordinates?
        get() = setting("position")?.split(",")?.map(String::toDouble)?.let { (lat, lon) -> Coordinates(lat, lon) }

    fun answer(url: Url): Pair<HttpStatusCode, String> {
        if (setting("offline") == "1") throw IOException("Offline")
        val path = url.encodedPath
        val stop = stops.find { "/${it.id}" in path }
        val told = stop?.let { setting("answer_${it.id}") }
        return when {
            path.endsWith("/Search") -> HttpStatusCode.OK to search()
            path.endsWith("/Arrivals") && told == "error" -> HttpStatusCode.InternalServerError to ""
            path.endsWith("/Arrivals") ->
                HttpStatusCode.OK to if (stop == null || told == "none") "[]" else arrivals(stop.id)
            path.startsWith("/Journey/") ->
                HttpStatusCode.OK to journey(walkOnly = url.parameters["mode"] == "walking")
            path.startsWith("/Line/") && path.endsWith("/Status") -> HttpStatusCode.OK to goodService(url.segments[1])
            // The routes of a line, which TfL may not know.
            path.startsWith("/Line/") -> HttpStatusCode.NotFound to ""
            else -> HttpStatusCode.OK to details(stop ?: stops.first())
        }
    }

    private fun setting(name: String): String? = Settings.Global.getString(settings, "leave_now_test_$name")

    private fun search() = stops.joinToString(prefix = """{"matches": [""", postfix = "]}") {
        """{"id": "${it.id}", "name": "${it.name}", "modes": ["bus"]}"""
    }

    private fun goodService(lineIds: String) = lineIds.split(",").joinToString(prefix = "[", postfix = "]") {
        """{"id": "$it", "lineStatuses": [{"statusSeverity": 10, "statusSeverityDescription": "Good Service"}]}"""
    }

    private fun details(stop: Place) = """
        {
            "id": "${stop.id}", "commonName": "${stop.name}", "modes": ["bus"],
            "lineModeGroups": [{"modeName": "bus", "lineIdentifier": ["73"]}],
            "lat": ${stop.at.latitude}, "lon": ${stop.at.longitude}
        }
    """

    /** Those in `buses`, as `line@time`. Without it one bus, which any of those replaces. */
    private fun arrivals(stopId: String): String {
        val buses = setting("buses")?.split(",")?.mapIndexed { index, bus ->
            val (line, millis) = bus.split("@")
            bus(stopId, "LTZ100$index", line, Instant.fromEpochMilliseconds(millis.toLong()))
        }
        return (buses ?: listOf(onlyBus(stopId))).joinToString(prefix = "[", postfix = "]")
    }

    private fun onlyBus(stopId: String): String {
        val beforeBuffer = checkNotNull(setting("arrival_before_buffer")) { "The test has set no bus" }.toLong()
        return bus(
            stopId, "LTZ1505", "73",
            Instant.fromEpochMilliseconds(beforeBuffer) + DEFAULT_BUFFER_SECONDS.seconds,
        )
    }

    private fun bus(stopId: String, vehicleId: String, line: String, arrival: Instant) = """
        {
            "vehicleId": "$vehicleId",
            "naptanId": "$stopId",
            "lineId": "$line",
            "lineName": "$line",
            "destinationName": "Victoria",
            "expectedArrival": "$arrival"
        }
    """

    /** From [position], to the test stop on foot or to Canary Wharf by Tube and DLR. */
    private fun journey(walkOnly: Boolean): String {
        val here = Place("", "Here", checkNotNull(position) { "The test has set no position" })
        val start = LocalDateTime.now(ZoneId.of("Europe/London")).truncatedTo(ChronoUnit.SECONDS).plusMinutes(10)
        val legs = if (walkOnly) {
            listOf(walk(here, stops.first(), start, minutes = 5))
        } else {
            // Long enough for the walk to Angel at the app's own pace.
            val atAngel = start.plusMinutes(60)
            listOf(
                walk(here, angel, start, minutes = 60),
                ride("tube", "northern", "Northern", angel, bank, atAngel, straight(angel, bank)),
                ride(
                    "dlr", "dlr", "DLR", bankDlr, canaryWharf, atAngel.plusMinutes(15),
                    listOf(bankDlr.at, dlrBend, canaryWharf.at),
                ),
            )
        }
        return """
            {"journeys": [{
                "startDateTime": "$start", "arrivalDateTime": "${start.plusMinutes(if (walkOnly) 5 else 85)}",
                "legs": $legs
            }]}
        """
    }

    private fun walk(from: Place, to: Place, start: LocalDateTime, minutes: Long) = leg(
        "walking", from, to, start, minutes, "Walk to ${to.name}", straight(from, to),
        """"distance": ${from.at.straightLineMetresTo(to.at)}""",
    )

    private fun ride(
        mode: String,
        lineId: String,
        lineName: String,
        from: Place,
        to: Place,
        start: LocalDateTime,
        path: List<Coordinates>,
    ) = leg(
        mode, from, to, start, 10, "$lineName line to ${to.name}", path,
        """"routeOptions": [{"lineIdentifier": {"id": "$lineId", "name": "$lineName"}, "direction": "Outbound"}]""",
        name = lineId,
    )

    /** Without its path when `no_path` in the settings is its [name]. */
    private fun leg(
        mode: String,
        from: Place,
        to: Place,
        start: LocalDateTime,
        minutes: Long,
        summary: String,
        path: List<Coordinates>,
        details: String,
        name: String = mode,
    ): String {
        // TfL sends the path's list of points as a string.
        val points = path.joinToString(prefix = "[", postfix = "]") { "[${it.latitude}, ${it.longitude}]" }
        val pathField = if (setting("no_path") == name) "" else """"path": {"lineString": "$points"},"""
        return """
            {
                "mode": {"id": "$mode"}, "instruction": {"summary": "$summary"}, $pathField $details,
                "departureTime": "$start", "arrivalTime": "${start.plusMinutes(minutes)}",
                "departurePoint": ${point(from)}, "arrivalPoint": ${point(to)}
            }
        """
    }

    private fun point(place: Place): String {
        val id = if (place.id.isEmpty()) "" else """"naptanId": "${place.id}","""
        return """
            {$id "commonName": "${place.name}", "lat": ${place.at.latitude}, "lon": ${place.at.longitude}}
        """
    }

    private fun straight(from: Place, to: Place) = listOf(
        from.at,
        Coordinates((from.at.latitude + to.at.latitude) / 2, (from.at.longitude + to.at.longitude) / 2),
        to.at,
    )
}
