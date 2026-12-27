package net.interstellarai.leavenow

import android.content.ContentResolver
import android.provider.Settings
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.settings.DEFAULT_BUFFER_SECONDS
import net.interstellarai.leavenow.settings.PaceProfile
import net.interstellarai.leavenow.tfl.TransportMode
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val TEST_STOP = "490000129D"
private const val OTHER_STOP = "490000130X"

/** TfL answers with a few journeys, so that one of another kind can be missing. */
private const val JOURNEYS_AT_ONCE = 3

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
    Address("Mock Hill", "Camden, MOCK HILL", Coordinates(51.5533, -0.1501)),
    Address("Mock Hill", "Croydon, MOCK HILL", Coordinates(51.3801, -0.0912)),
    Address("NW5 9ZZ", "NW5 9ZZ", Coordinates(51.5402, -0.1431)),
    Address("12 Example Rd, London NW5 9ZZ", "Camden, 12 EXAMPLE ROAD", Coordinates(51.5402, -0.1431)),
)

/** The DLR's path goes by way of here, so that it differs from a straight line. */
private val dlrBend = Coordinates(51.52, -0.055)

/**
 * Answers for TfL with a few stops and addresses, and the journeys and buses that the test asks for. It is told what to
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
            path.startsWith("/Line/") && path.endsWith("/Status") -> HttpStatusCode.OK to statuses(url.segments[1])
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

    /** Good service, except on the line in `suspended`. */
    private fun statuses(lineIds: String) = lineIds.split(",").joinToString(prefix = "[", postfix = "]") {
        val status = if (it == setting("suspended")) {
            """{"statusSeverity": 2, "statusSeverityDescription": "Suspended", "reason": "$it: No service."}"""
        } else {
            """{"statusSeverity": 10, "statusSeverityDescription": "Good Service"}"""
        }
        """{"id": "$it", "lineStatuses": [$status]}"""
    }

    private fun details(stop: Place) = """
        {
            "id": "${stop.id}", "commonName": "${stop.name}", "modes": ["bus"],
            "lineModeGroups": [{"modeName": "bus", "lineIdentifier": ["73"]}],
            "lat": ${stop.at.latitude}, "lon": ${stop.at.longitude}
        }
    """

    /** Those in `buses`, as `line@time`. Without it one bus, which any of those replaces, or none beside `ways`. */
    private fun arrivals(stopId: String): String {
        val buses = setting("buses")?.split(",")?.mapIndexed { index, bus ->
            val (line, millis) = bus.split("@")
            bus(stopId, "LTZ100$index", line, Instant.fromEpochMilliseconds(millis.toLong()))
        }
        // Built only when needed, because a test that sets `buses` need not set this one.
        val shown = buses ?: if (setting("ways") == null) listOf(onlyBus(stopId)) else emptyList()
        return shown.joinToString(prefix = "[", postfix = "]")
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

    /** Between two coordinates a journey, and for a text as the start the places that it can mean. */
    private fun journeyAnswer(url: Url): Pair<HttpStatusCode, String> {
        val from = url.segments[2]
        val start = from.toCoordinates()
        return when {
            start != null -> journeys(Place("", "Here", start), url)
            setting("answer_addresses") == "error" -> HttpStatusCode.InternalServerError to ""
            else -> HttpStatusCode.MultipleChoices to
                """{"fromLocationDisambiguation": {"disambiguationOptions": ${optionsFor(from)}}}"""
        }
    }

    private fun String.toCoordinates(): Coordinates? {
        val numbers = split(",").map { it.toDoubleOrNull() ?: return null }
        return if (numbers.size == 2) Coordinates(numbers[0], numbers[1]) else null
    }

    private fun optionsFor(text: String) = addresses.filter { it.text.equals(text, ignoreCase = true) }.map {
        """
            {
                "matchQuality": 1000,
                "place": {"commonName": "${it.name}", "lat": ${it.at.latitude}, "lon": ${it.at.longitude}}
            }
        """
    }

    private fun journeys(here: Place, url: Url): Pair<HttpStatusCode, String> {
        val journeys = setting("ways")?.let { ways(it, here, url) } ?: listOf(journey(here, url))
        if (journeys.isEmpty()) return HttpStatusCode.NotFound to ""
        val list = journeys.map { legs ->
            """
                {
                    "startDateTime": "${legs.first().start}", "arrivalDateTime": "${legs.last().end}",
                    "legs": ${legs.map { it.json }}
                }
            """
        }
        return HttpStatusCode.OK to """{"journeys": $list}"""
    }

    /**
     * The first of [ways] that the modes asked for allow, each as `mode/line/walkSeconds/departure/arrival`: a walk, as
     * long as the app reckons it, and then one ride. A departure of `+seconds` is that long after each time TfL is
     * asked.
     */
    private fun ways(ways: String, here: Place, url: Url): List<List<Leg>> {
        val modes = url.parameters["mode"]?.split(",")
        return ways.split(",").map { it.split("/") }
            .filter { (mode) -> modes == null || mode in modes }
            .take(JOURNEYS_AT_ONCE)
            .map { (mode, line, walkSeconds, departure, arrival) ->
                val departs = if (departure.startsWith("+")) {
                    londonNow().plusSeconds(departure.toLong())
                } else {
                    LocalDateTime.parse(departure)
                }
                val (from, to) = if (mode == TransportMode.BUS.tflId) testStop to otherStop else angel to bank
                val entrySeconds = TransportMode.entries.first { it.tflId == mode }.defaultEntryOverheadSeconds
                val metres = (walkSeconds.toInt() - entrySeconds) * PaceProfile.Normal.defaultMetresPerSecond
                // At 1 m/s, so TfL takes longer over the walk than the app does.
                val walkMinutes = (metres / 60).toLong() + 1
                val arrives = LocalDateTime.parse(arrival)
                val name = line.replaceFirstChar(Char::uppercase)
                listOf(
                    walk(here, from, departs.minusMinutes(walkMinutes), walkMinutes, metres),
                    ride(mode, line, name, from, to, departs, straight(from, to), arrives),
                )
            }
    }

    /**
     * To the test stop when only a walk is asked for. Otherwise by Tube and DLR to Canary Wharf, unless the test sets
     * the first walk: then to the other stop, by the 73 that leaves at `first_bus`, or on foot without one.
     */
    private fun journey(here: Place, url: Url): List<Leg> {
        val metres = setting("walk_metres")?.toDouble()
        val firstBus = setting("first_bus")?.let(LocalDateTime::parse)
        return when {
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
        val now = londonNow()
        val time = url.parameters["time"] ?: return now.plusMinutes(10)
        val date = url.parameters["date"] ?: now.format(DateTimeFormatter.BASIC_ISO_DATE)
        val asked = LocalDateTime.parse(date + time, DateTimeFormatter.ofPattern("yyyyMMddHHmm"))
        val isArrival = url.parameters["timeIs"].equals("Arriving", ignoreCase = true)
        return if (isArrival) asked.minusMinutes(minutes) else asked
    }

    private fun londonNow() = LocalDateTime.now(ZoneId.of("Europe/London")).truncatedTo(ChronoUnit.SECONDS)

    private class Leg(val start: LocalDateTime, val end: LocalDateTime, val json: String)

    private fun walk(
        from: Place,
        to: Place,
        start: LocalDateTime,
        minutes: Long,
        metres: Double = from.at.straightLineMetresTo(to.at),
    ) = leg(
        "walking", from, to, start, start.plusMinutes(minutes), "Walk to ${to.name}", straight(from, to),
        """"distance": $metres""",
    )

    private fun ride(
        mode: String,
        lineId: String,
        lineName: String,
        from: Place,
        to: Place,
        start: LocalDateTime,
        path: List<Coordinates>,
        end: LocalDateTime = start.plusMinutes(10),
    ) = leg(
        mode, from, to, start, end, "$lineName line to ${to.name}", path,
        """"routeOptions": [{"lineIdentifier": {"id": "$lineId", "name": "$lineName"}, "direction": "Outbound"}]""",
        name = lineId,
    )

    /** Without its path when `no_path` in the settings is its [name]. */
    private fun leg(
        mode: String,
        from: Place,
        to: Place,
        start: LocalDateTime,
        end: LocalDateTime,
        summary: String,
        path: List<Coordinates>,
        details: String,
        name: String = mode,
    ): Leg {
        // TfL sends the path's list of points as a string.
        val points = path.joinToString(prefix = "[", postfix = "]") { "[${it.latitude}, ${it.longitude}]" }
        val pathField = if (setting("no_path") == name) "" else """"path": {"lineString": "$points"},"""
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
