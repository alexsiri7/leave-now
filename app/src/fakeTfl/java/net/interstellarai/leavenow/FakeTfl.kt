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

private val BUS = TransportMode.BUS.tflId

/** The stops and addresses that there are. The unit tests know them from here too. */
internal object FakeTown {
    class Place(val id: String, val name: String, val at: Coordinates)

    /** What the planner knows by [text], under the [name] that it gives the place. */
    class Address(val text: String, val name: String, val at: Coordinates)

    val testStop = Place("490000129D", "Test Stop", Coordinates(51.5, -0.1))
    val otherStop = Place("490000130X", "Other Stop", Coordinates(51.503, -0.095))
    val angel = Place("940GZZLUAGL", "Angel", Coordinates(51.5322, -0.1058))
    val bank = Place("940GZZLUBNK", "Bank", Coordinates(51.5133, -0.0886))
    val bankDlr = Place("940GZZDLBNK", "Bank", bank.at)
    val canaryWharf = Place("940GZZDLCAN", "Canary Wharf", Coordinates(51.5051, -0.0209))
    val exampleHill = Place("940GZZLUEXH", "Example Hill", Coordinates(51.55, -0.13))

    val exampleRoad = Address("12 Example Rd", "Camden, 12 EXAMPLE ROAD", Coordinates(51.5402, -0.1431))
    val sampleStreet = Address("34 Sample St", "Hackney, 34 SAMPLE STREET", Coordinates(51.5457, -0.0553))
    val mockLane = Address("56 Mock Ln", "Lambeth, 56 MOCK LANE", Coordinates(51.4613, -0.1157))

    /** The DLR's path goes by way of here, so that it differs from a straight line. */
    val dlrBend = Coordinates(51.52, -0.055)
}

private typealias Place = FakeTown.Place

private val testStop = FakeTown.testStop
private val otherStop = FakeTown.otherStop
private val stops = listOf(testStop, otherStop)

private val angel = FakeTown.angel
private val bank = FakeTown.bank
private val bankDlr = FakeTown.bankDlr
private val canaryWharf = FakeTown.canaryWharf
private val exampleHill = FakeTown.exampleHill

/** What a search for a stop can find, by TfL's name for its mode. */
private val searched = stops.map { it to BUS } + listOf(canaryWharf to "dlr", exampleHill to "tube")

private val addresses = listOf(
    FakeTown.exampleRoad,
    FakeTown.sampleStreet,
    FakeTown.mockLane,
    FakeTown.Address("Example Hill", "Camden, EXAMPLE HILL", Coordinates(51.5511, -0.1325)),
    FakeTown.Address("Example Hill", "Croydon, EXAMPLE HILL", Coordinates(51.3727, -0.0994)),
)

private val dlrBend = FakeTown.dlrBend

/**
 * Answers for TfL with a few stops and addresses, and the journey and buses that the test asks for. Both the unit tests
 * and `:device-tests` use it. It is told what to answer by global settings, because the latter run outside the app's
 * process.
 */
internal class FakeTfl(private val settings: ContentResolver) {
    /** Where the phone is, as `lat,lon` in the setting. */
    val position: Coordinates?
        get() = setting(FakeTflSettings.POSITION)?.split(",")?.map(String::toDouble)?.let { (lat, lon) -> Coordinates(lat, lon) }

    fun answer(url: Url): Pair<HttpStatusCode, String> {
        if (setting(FakeTflSettings.OFFLINE) == "1") throw IOException("Offline")
        val path = url.encodedPath
        val stop = stops.find { "/${it.id}" in path }
        val told = stop?.let { setting(FakeTflSettings.answer(it.id)) }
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

    private fun setting(name: String): String? = Settings.Global.getString(settings, FakeTflSettings.key(name))

    private fun search(query: String) = searched.filter { (stop, _) -> stop.name.contains(query, ignoreCase = true) }
        .joinToString(prefix = """{"matches": [""", postfix = "]}") { (stop, mode) ->
            """
                {
                    "id": "${stop.id}", "name": "${stop.name}", "modes": ["$mode"],
                    "lat": ${stop.at.latitude}, "lon": ${stop.at.longitude}
                }
            """
        }

    private fun statuses(lineIds: String) = lineIds.split(",").joinToString(prefix = "[", postfix = "]") {
        val status = """{"statusSeverity": 10, "statusSeverityDescription": "Good Service"}"""
        """{"id": "$it", "lineStatuses": [$status]}"""
    }

    private fun details(stop: Place) = """
        {
            "id": "${stop.id}", "commonName": "${stop.name}", "modes": ["bus"],
            "lineModeGroups": [{"modeName": "bus", "lineIdentifier": ["73"]}],
            "lat": ${stop.at.latitude}, "lon": ${stop.at.longitude}
        }
    """

    /** Those in `buses`, as `line@time`. Without it one bus, which any of those replaces, or none beside `way`. */
    private fun arrivals(stopId: String): String {
        val buses = setting(FakeTflSettings.BUSES)?.split(",")?.mapIndexed { index, bus ->
            val (line, millis) = bus.split("@")
            bus(stopId, "LTZ100$index", line, Instant.fromEpochMilliseconds(millis.toLong()))
        }
        // Built only when needed, because a test that sets `buses` need not set this one.
        val shown = buses ?: if (setting(FakeTflSettings.WAY) == null) listOf(onlyBus(stopId)) else emptyList()
        return shown.joinToString(prefix = "[", postfix = "]")
    }

    private fun onlyBus(stopId: String): String {
        val beforeBuffer = checkNotNull(setting(FakeTflSettings.ARRIVAL_BEFORE_BUFFER)) { "The test has set no bus" }.toLong()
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

    /**
     * By the bus in `way` alone, if that is set, so that no walk all the way takes its place. Otherwise on foot when only
     * a walk is asked for, and else by Tube and DLR.
     */
    private fun journeys(here: Place, url: Url): Pair<HttpStatusCode, String> {
        val way = setting(FakeTflSettings.WAY)
        val modes = url.parameters["mode"]?.split(",").orEmpty()
        val legs = when {
            way != null -> if (BUS in modes) byBus(way, here) else return HttpStatusCode.NotFound to ""
            modes == listOf("walking") -> listOf(walk(here, testStop, startAsked(url, minutes = 5), minutes = 5))
            else -> tubeAndDlr(here, startAsked(url, minutes = 85))
        }
        return HttpStatusCode.OK to """
            {"journeys": [{
                "startDateTime": "${legs.first().start}", "arrivalDateTime": "${legs.last().end}",
                "legs": ${legs.map { it.json }}
            }]}
        """
    }

    /** [way] is `line/walkSeconds/departure/arrival`, with the walk as long as the app reckons it. */
    private fun byBus(way: String, here: Place): List<Leg> {
        val (line, walkSeconds, departure, arrival) = way.split("/")
        val metres = walkSeconds.toInt() * PaceProfile.Normal.defaultMetresPerSecond
        // At 1 m/s, so TfL takes longer over the walk than the app does.
        val walkMinutes = (metres / 60).toLong() + 1
        val departs = LocalDateTime.parse(departure)
        return listOf(
            walk(here, testStop, departs.minusMinutes(walkMinutes), walkMinutes, metres),
            ride(
                BUS, line, line, testStop, otherStop, departs, straight(testStop, otherStop),
                LocalDateTime.parse(arrival),
            ),
        )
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
        val pathField = if (setting(FakeTflSettings.NO_PATH) == name) "" else """"path": {"lineString": "$points"},"""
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
