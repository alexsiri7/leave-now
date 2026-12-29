package net.interstellarai.leavenow.tfl

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.accept
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.appendPathSegments
import io.ktor.http.isSuccess
import io.ktor.utils.io.exhausted
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.io.IOException
import kotlinx.io.readString
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.TRAFALGAR_SQUARE
import net.interstellarai.leavenow.location.toQuery
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

data class StopSearchResult(
    val id: String,
    val name: String,
    val service: StopService,
    val towards: String?,
    val coordinates: Coordinates? = null,
    /** TfL's planner gives all the stops of an interchange the same one. Null when TfL gives none. */
    val icsCode: String? = null,
)

/** What calls at a stop. */
data class StopService(
    /** In [TransportMode] order; empty when the app covers none of the stop's modes. */
    val modes: List<TransportMode>,
    val hasNationalRail: Boolean = false,
) {
    /** False for a bus stop. */
    val isStation get() = hasNationalRail || modes.any { it != TransportMode.BUS }
}

/**
 * The only way the app reaches the network. Every failure is a [TflException].
 *
 * Do not install Ktor's Logging plugin: request URLs contain the user's app key.
 */
class TflClient(
    engine: HttpClientEngine,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val appKey: suspend () -> String? = { null },
) {
    /** When each request of the last minute was sent, oldest first. */
    private val sent = MutableStateFlow(emptyList<TimeMark>())

    /** Names by line ID, by stop and mode. The lines at a stop do not change while the app runs. */
    private val lineNames = MutableStateFlow(emptyMap<Pair<String, TransportMode>, Map<String, String>>())

    /** By line. A line's usual routes do not change while the app runs. */
    private val routes = MutableStateFlow(emptyMap<String, List<LineRoute>>())

    /** By line and stations. */
    private val timetables = MutableStateFlow(emptyMap<List<String>, Timetable>())

    private val http = HttpClient(engine) {
        expectSuccess = false
        // A redirect could leave TfL or drop to plain HTTP.
        followRedirects = false
        install(HttpTimeout) {
            // Broad searches can take over 15 seconds to answer; OkHttp alone gives up after 10.
            requestTimeoutMillis = 30_000
            socketTimeoutMillis = 30_000
        }
        defaultRequest {
            url("https://api.tfl.gov.uk/")
            accept(ContentType.Application.Json)
        }
    }

    /** What counts towards TfL's limit, whoever asked for it. */
    fun requestsInLastMinute(): Int =
        sent.updateAndGet { marks -> marks.dropWhile { it.elapsedNow() >= 1.minutes } }.size

    suspend fun searchStops(query: String): List<StopSearchResult> =
        fetch<SearchResponse, _>({ response -> response.matches.map { it.toSearchResult() } }) {
            url { appendPathSegments("StopPoint", "Search") }
            parameter("query", query)
            parameter("modes", TransportMode.entries.joinToString(",") { it.tflId })
        }

    /**
     * The places that [text] can mean, by address, postcode or name, best first. Empty when TfL knows none, or can
     * plan no journey from it.
     *
     * With a postcode that TfL knows, they are near it. Otherwise nothing checks where they are.
     */
    suspend fun searchAddresses(text: String): List<AddressResult> {
        val place = text.asPlace()
        if (place.none(Char::isLetterOrDigit)) return emptyList()
        val code = postcode.find(place) ?: return addressesOrStreet(place)
        // With two in the text, one of them says nothing about which place is meant.
        val isOnlyOne = postcode.findAll(place).all { isSamePostcode(it.value, code.value) }
        val there = addresses(code.value).firstOrNull { isSamePostcode(it.name, code.value) }
            ?.copy(isAtPostcode = isOnlyOne)
        val address = place.removeRange(code.range).trim(' ', ',')
        return when {
            address.none(Char::isLetterOrDigit) -> listOfNotNull(there)
            there == null -> addressesOrStreet(place, address)
            // TfL can take a full address for a station miles away.
            else -> addresses(place)
                .filter { it.coordinates.straightLineMetresTo(there.coordinates) <= NEAR_POSTCODE_METRES }
                .map { it.copy(isAtPostcode = isOnlyOne) }
                .ifEmpty { listOf(there) }
        }
    }

    /** The street of [address], which is [place] without its postcode, when TfL does not find the house. */
    private suspend fun addressesOrStreet(place: String, address: String = place): List<AddressResult> {
        val matches = addresses(place)
        val house = withoutFlat(address)
        val numbers = houseNumbers(house)
        if (matches.size > 1 || matches.any { it.hasAnyNumberOf(numbers) }) return matches
        val street = house.substring(numbers.lastOrNull()?.range?.last?.plus(1) ?: 0).trim(' ', ',')
        if (street == address || street.none(Char::isLetter)) return matches
        return addresses(street).ifEmpty { matches }
    }

    /** What TfL takes [place] for, as the start of a journey: it has no search for addresses. */
    private suspend fun addresses(place: String): List<AddressResult> = send(
        // TfL needs another end. It must never be where the user is.
        request = { journeyUrl(place, TRAFALGAR_SQUARE.toQuery(), JOURNEY_MODES) },
        alsoAccepted = setOf(HttpStatusCode.MultipleChoices, HttpStatusCode.NotFound),
    ) { response ->
        when (response.status) {
            HttpStatusCode.NotFound -> emptyList()
            HttpStatusCode.MultipleChoices ->
                tflJson.decodeFromString<DisambiguationResult>(response.text()).toAddresses()
            else -> tflJson.decodeFromString<ItineraryResult>(response.text()).toAddresses()
        }
    }

    /** Resolves any search result to the stops that live departures accept. */
    suspend fun stopOptions(id: String): List<StopOption> = stopPoint(id) { it.optionsFor(id) }

    /** Soonest first. Empty when TfL predicts none. */
    suspend fun departures(id: String, mode: TransportMode): List<Departure> = when (mode) {
        TransportMode.BUS, TransportMode.TUBE, TransportMode.DLR ->
            fetch<List<Prediction>, _>({ it.toDepartures(mode) }) { stopPointUrl(id, "Arrivals") }
        TransportMode.ELIZABETH_LINE -> arrivalDepartures(id, ELIZABETH_LINE_ID, ELIZABETH_LINE_NAME)
        // One request per line, because the rows do not say which line they are for.
        TransportMode.OVERGROUND -> lineNames(id, mode).flatMap { (lineId, lineName) ->
            arrivalDepartures(id, lineId, lineName)
        }
    }.sortedBy { it.time }

    /** When TfL expects a bus at its next stops, in no order. Empty when TfL lists it nowhere. */
    suspend fun vehicleCalls(vehicleId: String): List<VehicleCall> =
        fetch<List<Prediction>, _>({ rows -> rows.map { VehicleCall(it.naptanId, it.lineId, it.expectedArrival) } }) {
            // Like a stop's ID, this comes from a response.
            if (!STOP_OR_VEHICLE_ID.matches(vehicleId)) throw TflException(TflFailure.Unexpected)
            url { appendPathSegments("Vehicle", vehicleId, "Arrivals") }
        }

    /** Every line of [mode] that serves the stop, also one without departures. */
    suspend fun lines(id: String, mode: TransportMode): List<Line> = when (mode) {
        TransportMode.DLR -> mapOf("dlr" to "DLR")
        TransportMode.ELIZABETH_LINE -> mapOf(ELIZABETH_LINE_ID to ELIZABETH_LINE_NAME)
        TransportMode.BUS, TransportMode.TUBE, TransportMode.OVERGROUND -> lineNames(id, mode)
    }.map { (lineId, name) -> Line(mode, name, lineId) }

    /**
     * For now when [time] is null. The rides are only [by] these, and walks are always allowed. Empty when TfL finds
     * none, or cannot place an end.
     */
    suspend fun journeys(
        from: Coordinates,
        to: Coordinates,
        time: ChosenTime? = null,
        by: Collection<TransportMode> = TransportMode.entries,
    ): List<Journey> = send(
        request = {
            journeyUrl(from.toQuery(), to.toQuery(), by.map { it.tflId } + WALKING)
            time?.let { travelTime(it) }
        },
        alsoAccepted = setOf(HttpStatusCode.MultipleChoices, HttpStatusCode.NotFound),
    ) { response ->
        when (response.status) {
            HttpStatusCode.MultipleChoices, HttpStatusCode.NotFound -> emptyList()
            else -> tflJson.decodeFromString<ItineraryResult>(response.text()).journeys.map { it.toJourney() }
        }
    }

    /** Null when TfL has none, as for one of more than about 2 to 3 km. */
    suspend fun walk(from: Coordinates, to: Coordinates): StreetWalk? = send(
        request = { journeyUrl(from.toQuery(), to.toQuery(), listOf(WALKING)) },
        alsoAccepted = setOf(HttpStatusCode.NotFound),
    ) { response ->
        when (response.status) {
            HttpStatusCode.NotFound -> null
            else -> tflJson.decodeFromString<ItineraryResult>(response.text())
                .journeys.firstOrNull()?.toStreetWalk(from)
        }
    }

    private fun HttpRequestBuilder.journeyUrl(from: String, to: String, modes: List<String>) {
        url { appendPathSegments("Journey", "JourneyResults", from, "to", to, encodeSlash = true) }
        parameter("mode", modes.joinToString(","))
    }

    private fun HttpRequestBuilder.travelTime(time: ChosenTime) {
        parameter("date", time.at.date.toString().replace("-", ""))
        parameter("time", twoDigits(time.at.hour) + twoDigits(time.at.minute))
        parameter(
            "timeIs",
            when (time.kind) {
                ChosenTime.Kind.LeaveAt -> "Departing"
                ChosenTime.Kind.ArriveBy -> "Arriving"
            },
        )
    }

    /** The usual routes of a line, in both directions. Empty when TfL has none for it. */
    suspend fun routes(lineId: String): List<LineRoute> {
        // Like a stop's ID, this comes from a response.
        if (!LINE_ID.matches(lineId)) throw TflException(TflFailure.Unexpected)
        return routes.value[lineId] ?: send(
            request = {
                url { appendPathSegments("Line", lineId, "Route", "Sequence", "all") }
                parameter("serviceTypes", "Regular")
            },
            alsoAccepted = setOf(HttpStatusCode.NotFound),
        ) { response ->
            when (response.status) {
                HttpStatusCode.NotFound -> emptyList()
                else -> tflJson.decodeFromString<RouteSequence>(response.text()).toRoutes()
            }
        }.also { found -> routes.update { it + (lineId to found) } }
    }

    /** The trains from one station towards another, also those that do not call there. Empty when TfL has none. */
    suspend fun timetable(lineId: String, from: String, to: String): Timetable {
        if (!LINE_ID.matches(lineId) || !STOP_OR_VEHICLE_ID.matches(from) || !STOP_OR_VEHICLE_ID.matches(to)) {
            throw TflException(TflFailure.Unexpected)
        }
        val key = listOf(lineId, from, to)
        return timetables.value[key] ?: fetch<TimetableResponse, _>({ it.toTimetable() }) {
            url { appendPathSegments("Line", lineId, "Timetable", from, "to", to) }
        }.also { found -> timetables.update { it + (key to found) } }
    }

    /** By line ID; empty for good service. A line that TfL says nothing about is missing. */
    suspend fun disruptions(lineIds: Set<String>): Map<String, List<Disruption>> {
        val ids = lineIds.filter(LINE_ID::matches).sorted().ifEmpty { return emptyMap() }
        return send(
            request = { url { appendPathSegments("Line", ids.joinToString(","), "Status") } },
            // When TfL knows none of them. It leaves out an unknown one among others.
            alsoAccepted = setOf(HttpStatusCode.NotFound),
        ) { response ->
            when (response.status) {
                HttpStatusCode.NotFound -> emptyMap()
                else -> tflJson.decodeFromString<List<LineWithStatuses>>(response.text())
                    .mapNotNull { line -> line.toDisruptions()?.let { line.id to it } }
                    .toMap()
            }
        }
    }

    private suspend fun arrivalDepartures(id: String, lineId: String, lineName: String): List<Departure> =
        fetch<List<ArrivalDeparture>, _>({ it.toDepartures(lineId, lineName) }) {
            stopPointUrl(id, "ArrivalDepartures")
            parameter("lineIds", lineId)
        }

    private suspend fun lineNames(id: String, mode: TransportMode): Map<String, String> =
        lineNames.value[id to mode] ?: stopPoint(id) { it.lineNamesFor(id, mode) }
            .ifEmpty { throw TflException(TflFailure.Unexpected) }
            .also { found -> lineNames.update { it + ((id to mode) to found) } }

    private suspend fun <R> stopPoint(id: String, convert: (StopPoint) -> R): R =
        fetch<StopPoint, _>(convert) { stopPointUrl(id) }

    private fun HttpRequestBuilder.stopPointUrl(id: String, vararg endpoint: String) {
        // The ID comes from a response, and "../" in it would send the key to another endpoint.
        if (!STOP_OR_VEHICLE_ID.matches(id)) throw TflException(TflFailure.Unexpected)
        url { appendPathSegments("StopPoint", id, *endpoint, encodeSlash = true) }
    }

    private suspend inline fun <reified T, R> fetch(
        crossinline convert: (T) -> R,
        crossinline request: HttpRequestBuilder.() -> Unit,
    ): R = send({ request() }) { convert(tflJson.decodeFromString<T>(it.text())) }

    /** Fails for every status but success and [alsoAccepted], before [read]. */
    private suspend fun <R> send(
        request: HttpRequestBuilder.() -> Unit,
        alsoAccepted: Set<HttpStatusCode> = emptySet(),
        read: suspend (HttpResponse) -> R,
    ): R {
        val key = appKey()?.ifBlank { null }
        sent.update { it + timeSource.markNow() }
        val failure = try {
            return http.prepareGet {
                request()
                key?.let { parameter("app_key", it) }
            }.execute { response ->
                if (response.status !in alsoAccepted) {
                    response.failure(keySent = key != null)?.let { throw TflException(it) }
                }
                read(response)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: TflException) {
            throw e
        } catch (_: IOException) {
            TflFailure.Unreachable
        } catch (e: Throwable) {
            // Decoding a stop recurses into its children.
            if (e !is Exception && !e.isStackOverflow()) throw e
            TflFailure.Unexpected
        }
        throw TflException(failure)
    }
}

/** Native code has no such error to catch. */
expect fun Throwable.isStackOverflow(): Boolean

val tflJson = Json { ignoreUnknownKeys = true }

/** The largest answer seen, the routes of the N9 bus, is 666 kB. A bigger body than this could exhaust memory. */
private const val MAX_RESPONSE_BYTES = 2L * 1024 * 1024

private suspend fun HttpResponse.text(): String {
    val channel = bodyAsChannel()
    val text = channel.readBuffer(MAX_RESPONSE_BYTES).readString()
    check(channel.exhausted()) { "TfL's answer is over $MAX_RESPONSE_BYTES bytes" }
    return text
}

private const val ELIZABETH_LINE_ID = "elizabeth"
private const val ELIZABETH_LINE_NAME = "Elizabeth line"

private val STOP_OR_VEHICLE_ID = Regex("[A-Za-z0-9]+")
private val LINE_ID = Regex("[A-Za-z0-9-]+")

/** TfL answers 500 to some of these in a path, even when encoded. The others could change the path itself. */
private val refusedInPath = Regex("[:<>*%+\\\\/?#]")

private fun String.asPlace() = replace(refusedInPath, " ").trim()

private fun twoDigits(number: Int) = number.toString().padStart(2, '0')

private val JOURNEY_MODES = TransportMode.entries.map { it.tflId } + WALKING

/** The right houses were up to 83 m from their postcode, and the nearest wrong match 189 m. */
private const val NEAR_POSTCODE_METRES = 150.0

private fun HttpResponse.failure(keySent: Boolean): TflFailure? = when {
    status.isSuccess() -> null
    // TfL also answers 429 to a wrong key, but then without retry-after.
    status == HttpStatusCode.TooManyRequests -> {
        val retryAfterSeconds = headers[HttpHeaders.RetryAfter]?.toIntOrNull()
        if (keySent && retryAfterSeconds == null) TflFailure.InvalidKey else TflFailure.RateLimited(retryAfterSeconds)
    }
    status.value in 500..599 -> TflFailure.ServerError
    else -> TflFailure.Unexpected
}

@Serializable
private data class SearchResponse(val matches: List<MatchedStop>)

@Serializable
data class MatchedStop(
    val id: String,
    val name: String,
    /** TfL's own mode IDs, which can include modes the app does not cover. */
    val modes: List<String> = emptyList(),
    val towards: String? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    val icsId: String? = null,
)

fun MatchedStop.toSearchResult() = StopSearchResult(
    id,
    name,
    modes.toStopService(),
    towards,
    if (lat != null && lon != null) Coordinates(lat, lon) else null,
    icsId,
)

/** TfL's ID for a mode that the app does not cover, but that makes a stop a station. */
private const val NATIONAL_RAIL = "national-rail"

/** From TfL's own mode IDs. */
fun List<String>.toStopService() =
    StopService(TransportMode.entries.filter { it.tflId in this }, NATIONAL_RAIL in this)
