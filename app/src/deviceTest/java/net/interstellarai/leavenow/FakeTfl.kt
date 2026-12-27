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
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val TEST_STOP = "490000129D"
private const val OTHER_STOP = "490000130X"

private class Place(val id: String, val name: String, val at: Coordinates)

private val testStop = Place(TEST_STOP, "Test Stop", Coordinates(51.5, -0.1))
private val otherStop = Place(OTHER_STOP, "Other Stop", Coordinates(51.503, -0.095))
private val stops = listOf(testStop, otherStop)

private val angel = Place("940GZZLUAGL", "Angel", Coordinates(51.5322, -0.1058))
private val bank = Place("940GZZLUBNK", "Bank", Coordinates(51.5133, -0.0886))
private val bankDlr = Place("940GZZDLBNK", "Bank", bank.at)
private val canaryWharf = Place("940GZZDLCAN", "Canary Wharf", Coordinates(51.5051, -0.0209))
private val exampleHill = Place("940GZZLUEXH", "Example Hill", Coordinates(51.55, -0.13))

/** What a search for a stop can find, by TfL's name for its mode. */
private val searched = stops.map { it to "bus" } + listOf(canaryWharf to "dlr", exampleHill to "tube")

/** What the planner knows by [text], under the [name] that it gives the place. The device tests know them too. */
private class Address(val text: String, val name: String, val at: Coordinates)

private val addresses = listOf(
    Address("12 Example Rd", "Camden, 12 EXAMPLE ROAD", Coordinates(51.5402, -0.1431)),
    Address("34 Sample St", "Hackney, 34 SAMPLE STREET", Coordinates(51.5457, -0.0553)),
    Address("56 Mock Ln", "Lambeth, 56 MOCK LANE", Coordinates(51.4613, -0.1157)),
    Address("Example Hill", "Camden, EXAMPLE HILL", Coordinates(51.5511, -0.1325)),
    Address("Example Hill", "Croydon, EXAMPLE HILL", Coordinates(51.3727, -0.0994)),
)

/** The DLR's path goes by way of here, so that it differs from a straight line. */
private val dlrBend = Coordinates(51.52, -0.055)

/**
 * Answers for TfL with a few stops and addresses, one journey, and the buses that the test asks for. It is told what to
 * answer by global settings, because the tests run outside the app's process.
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
            path.endsWith("/Search") -> HttpStatusCode.OK to search(url.parameters["query"].orEmpty())
            path.endsWith("/Arrivals") && told == "error" -> HttpStatusCode.InternalServerError to ""
            path.endsWith("/Arrivals") ->
                HttpStatusCode.OK to if (stop == null || told == "none") "[]" else arrivals(stop.id)
            path.startsWith("/Journey/") -> journeyAnswer(url)
            path.startsWith("/Line/") && path.endsWith("/Status") -> HttpStatusCode.OK to goodService(url.segments[1])
            // The routes of a line, which TfL may not know.
            path.startsWith("/Line/") -> HttpStatusCode.NotFound to ""
            else -> HttpStatusCode.OK to details(stop ?: stops.first())
        }
    }

    private fun setting(name: String): String? = Settings.Global.getString(settings, "leave_now_test_$name")

    private fun search(query: String) = searched.filter { (stop, _) -> stop.name.contains(query, ignoreCase = true) }
        .joinToString(prefix = """{"matches": [""", postfix = "]}") { (stop, mode) ->
            """
                {
                    "id": "${stop.id}", "name": "${stop.name}", "modes": ["$mode"],
                    "lat": ${stop.at.latitude}, "lon": ${stop.at.longitude}
                }
            """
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

    /** Between two coordinates a journey, and for text at either end the places that it can mean. */
    private fun journeyAnswer(url: Url): Pair<HttpStatusCode, String> {
        val (from, to) = url.segments.let { listOf(it[2], it[4]) }
        val start = from.toCoordinates()
        return when {
            start != null && to.toCoordinates() != null -> HttpStatusCode.OK to journey(Place("", "Here", start), url)
            setting("answer_addresses") == "error" -> HttpStatusCode.InternalServerError to ""
            else -> HttpStatusCode.MultipleChoices to """
                {"fromLocationDisambiguation": ${meaningOf(from)}, "toLocationDisambiguation": ${meaningOf(to)}}
            """
        }
    }

    private fun String.toCoordinates(): Coordinates? {
        val numbers = split(",").map { it.toDoubleOrNull() ?: return null }
        return if (numbers.size == 2) Coordinates(numbers[0], numbers[1]) else null
    }

    private fun meaningOf(end: String): String {
        if (end.toCoordinates() != null) return """{"matchStatus": "identified"}"""
        val options = addresses.filter { it.text.equals(end, ignoreCase = true) }.map {
            """
                {
                    "parameterValue": "${it.at.latitude},${it.at.longitude}", "matchQuality": 1000,
                    "place": {"commonName": "${it.name}", "lat": ${it.at.latitude}, "lon": ${it.at.longitude}}
                }
            """
        }
        return if (options.isEmpty()) {
            """{"matchStatus": "empty"}"""
        } else {
            """{"matchStatus": "list", "disambiguationOptions": $options}"""
        }
    }

    /**
     * To the test stop when only a walk is asked for. Otherwise by Tube and DLR to Canary Wharf, unless the test sets
     * the first walk: then to the other stop, by the 73 that leaves at `first_bus`, or on foot without one.
     */
    private fun journey(here: Place, url: Url): String {
        val metres = setting("walk_metres")?.toDouble()
        val firstBus = setting("first_bus")?.let(LocalDateTime::parse)
        val legs = when {
            url.parameters["mode"] == "walking" ->
                listOf(walk(here, testStop, startAsked(url, minutes = 5), minutes = 5))
            metres == null -> tubeAndDlr(here, startAsked(url, minutes = 85))
            // TfL takes longer over both walks than the app does at its own pace.
            firstBus == null -> listOf(walk(here, otherStop, startAsked(url, minutes = 15), minutes = 15, metres))
            else -> listOf(
                walk(here, testStop, firstBus.minusMinutes(12), minutes = 12, metres),
                ride("bus", "73", "73", testStop, otherStop, firstBus, straight(testStop, otherStop)),
            )
        }
        return """
            {"journeys": [{
                "startDateTime": "${legs.first().start}", "arrivalDateTime": "${legs.last().end}",
                "legs": ${legs.map { it.json }}
            }]}
        """
    }

    private fun tubeAndDlr(here: Place, start: LocalDateTime): List<Leg> {
        // Long enough for the walk to Angel at the app's own pace.
        val atAngel = start.plusMinutes(60)
        return listOf(
            walk(here, angel, start, minutes = 60),
            ride("tube", "northern", "Northern", angel, bank, atAngel, straight(angel, bank)),
            ride(
                "dlr", "dlr", "DLR", bankDlr, canaryWharf, atAngel.plusMinutes(15),
                listOf(bankDlr.at, dlrBend, canaryWharf.at),
            ),
        )
    }

    /** When a journey of [minutes] starts, for the time that the app asks for. */
    private fun startAsked(url: Url, minutes: Long): LocalDateTime {
        val now = LocalDateTime.now(ZoneId.of("Europe/London")).truncatedTo(ChronoUnit.SECONDS)
        val time = url.parameters["time"] ?: return now.plusMinutes(10)
        val date = url.parameters["date"] ?: now.format(DateTimeFormatter.BASIC_ISO_DATE)
        val asked = LocalDateTime.parse(date + time, DateTimeFormatter.ofPattern("yyyyMMddHHmm"))
        val isArrival = url.parameters["timeIs"].equals("Arriving", ignoreCase = true)
        return if (isArrival) asked.minusMinutes(minutes) else asked
    }

    private class Leg(val start: LocalDateTime, val end: LocalDateTime, val json: String)

    private fun walk(
        from: Place,
        to: Place,
        start: LocalDateTime,
        minutes: Long,
        metres: Double = from.at.straightLineMetresTo(to.at),
    ) = leg(
        "walking", from, to, start, minutes, "Walk to ${to.name}", straight(from, to), """"distance": $metres""",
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
    ): Leg {
        // TfL sends the path's list of points as a string.
        val points = path.joinToString(prefix = "[", postfix = "]") { "[${it.latitude}, ${it.longitude}]" }
        val pathField = if (setting("no_path") == name) "" else """"path": {"lineString": "$points"},"""
        val end = start.plusMinutes(minutes)
        val json = """
            {
                "mode": {"id": "$mode"}, "instruction": {"summary": "$summary"}, $pathField $details,
                "departureTime": "$start", "arrivalTime": "$end",
                "departurePoint": ${point(from)}, "arrivalPoint": ${point(to)}
            }
        """
        return Leg(start, end, json)
    }

    private fun point(place: Place): String {
        val id = if (place.id.isEmpty()) "" else """"naptanId": "${place.id}", "individualStopId": "${place.id}","""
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
