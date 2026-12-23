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
import kotlinx.io.readString
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

data class StopSearchResult(
    val id: String,
    val name: String,
    /** In [TransportMode] order; empty when the app covers none of the stop's modes. */
    val modes: List<TransportMode>,
    val towards: String?,
)

/**
 * The only way the app reaches the network. Every failure is a [TflException].
 *
 * Do not install Ktor's Logging plugin: request URLs contain the user's app key.
 */
class TflClient(engine: HttpClientEngine, private val appKey: suspend () -> String? = { null }) {
    /** By station. The lines at a station do not change while the app runs. */
    private val overgroundLineIds = ConcurrentHashMap<String, List<String>>()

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

    suspend fun searchStops(query: String): List<StopSearchResult> =
        fetch<SearchResponse, _>({ response -> response.matches.map { it.toSearchResult() } }) {
            url { appendPathSegments("StopPoint", "Search") }
            parameter("query", query)
            parameter("modes", TransportMode.entries.joinToString(",") { it.tflId })
        }

    /** Resolves any search result to the stops that live departures accept. */
    suspend fun stopOptions(id: String): List<StopOption> = stopPoint(id) { it.optionsFor(id) }

    /** Soonest first. Empty when TfL predicts none. */
    suspend fun departures(id: String, mode: TransportMode): List<Departure> = when (mode) {
        TransportMode.BUS, TransportMode.TUBE, TransportMode.DLR ->
            fetch<List<Prediction>, _>({ it.toDepartures(mode) }) { stopPointUrl(id, "Arrivals") }
        TransportMode.ELIZABETH_LINE -> arrivalDepartures(id, "elizabeth", lineName = "Elizabeth line")
        // One request per line, because the rows do not say which line they are for.
        TransportMode.OVERGROUND -> overgroundLineIds(id).flatMap { lineId ->
            arrivalDepartures(id, lineId, lineName = lineId.replaceFirstChar(Char::uppercase))
        }
    }.sortedBy { it.time }

    private suspend fun arrivalDepartures(id: String, lineId: String, lineName: String): List<Departure> =
        fetch<List<ArrivalDeparture>, _>({ it.toDepartures(lineName) }) {
            stopPointUrl(id, "ArrivalDepartures")
            parameter("lineIds", lineId)
        }

    private suspend fun overgroundLineIds(id: String): List<String> =
        overgroundLineIds[id] ?: stopPoint(id) { it.lineIdsFor(id, TransportMode.OVERGROUND) }
            .ifEmpty { throw TflException(TflFailure.Unexpected) }
            .also { overgroundLineIds[id] = it }

    private suspend fun <R> stopPoint(id: String, convert: (StopPoint) -> R): R =
        fetch<StopPoint, _>(convert) { stopPointUrl(id) }

    private fun HttpRequestBuilder.stopPointUrl(id: String, vararg endpoint: String) {
        // The ID comes from a response, and "../" in it would send the key to another endpoint.
        if (!STOP_ID.matches(id)) throw TflException(TflFailure.Unexpected)
        url { appendPathSegments("StopPoint", id, *endpoint, encodeSlash = true) }
    }

    private suspend inline fun <reified T, R> fetch(
        crossinline convert: (T) -> R,
        crossinline request: HttpRequestBuilder.() -> Unit,
    ): R {
        val key = appKey()?.ifBlank { null }
        val failure = try {
            return http.prepareGet {
                request()
                key?.let { parameter("app_key", it) }
            }.execute { response ->
                response.failure(keySent = key != null)?.let { throw TflException(it) }
                convert(tflJson.decodeFromString<T>(response.text()))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: TflException) {
            throw e
        } catch (_: IOException) {
            TflFailure.Unreachable
        } catch (_: Exception) {
            TflFailure.Unexpected
        // Decoding a stop recurses into its children.
        } catch (_: StackOverflowError) {
            TflFailure.Unexpected
        }
        throw TflException(failure)
    }
}

internal val tflJson = Json { ignoreUnknownKeys = true }

/** The largest hubs seen answer with under 250 kB. A bigger body than this could exhaust memory. */
private const val MAX_RESPONSE_BYTES = 2L * 1024 * 1024

private suspend fun HttpResponse.text(): String {
    val channel = bodyAsChannel()
    val text = channel.readBuffer(MAX_RESPONSE_BYTES).readString()
    check(channel.exhausted()) { "TfL's answer is over $MAX_RESPONSE_BYTES bytes" }
    return text
}

private val STOP_ID = Regex("[A-Za-z0-9]+")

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
internal data class MatchedStop(
    val id: String,
    val name: String,
    /** TfL's own mode IDs, which can include modes the app does not cover. */
    val modes: List<String> = emptyList(),
    val towards: String? = null,
)

internal fun MatchedStop.toSearchResult() =
    StopSearchResult(id, name, TransportMode.entries.filter { it.tflId in modes }, towards)
