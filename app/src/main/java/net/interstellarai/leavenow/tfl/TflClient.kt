package net.interstellarai.leavenow.tfl

import io.ktor.client.HttpClient
import io.ktor.client.call.NoTransformationFoundException
import io.ktor.client.call.body
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.appendPathSegments
import io.ktor.http.isSuccess
import io.ktor.serialization.ContentConvertException
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException

@Serializable
data class StopSearchResult(
    val id: String,
    val name: String,
    /** TfL's own mode IDs, which can include modes the app does not cover. */
    val modes: List<String> = emptyList(),
    val towards: String? = null,
)

/**
 * The only way the app reaches the network. Every failure is a [TflException].
 *
 * Do not install Ktor's Logging plugin: request URLs contain the user's app key.
 */
class TflClient(engine: HttpClientEngine, private val appKey: suspend () -> String? = { null }) {
    private val http = HttpClient(engine) {
        expectSuccess = false
        // A redirect could leave TfL or drop to plain HTTP.
        followRedirects = false
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        install(HttpTimeout) {
            // Broad searches can take over 15 seconds to answer; OkHttp alone gives up after 10.
            requestTimeoutMillis = 30_000
            socketTimeoutMillis = 30_000
        }
        defaultRequest { url("https://api.tfl.gov.uk/") }
    }

    suspend fun searchStops(query: String): List<StopSearchResult> =
        fetch<SearchResponse> {
            url { appendPathSegments("StopPoint", "Search") }
            parameter("query", query)
            parameter("modes", TransportMode.entries.joinToString(",") { it.tflId })
        }.matches

    /** Resolves any search result to the stops that live departures accept. */
    suspend fun stopOptions(id: String): List<StopOption> {
        // The ID comes from a response, and "../" in it would send the key to another endpoint.
        if (!STOP_ID.matches(id)) throw TflException(TflFailure.Unexpected)
        return fetch<StopPoint> {
            url { appendPathSegments("StopPoint", id, encodeSlash = true) }
        }.optionsFor(id)
    }

    private suspend inline fun <reified T> fetch(request: HttpRequestBuilder.() -> Unit): T {
        val key = appKey()?.ifBlank { null }
        val failure = try {
            val response = http.get {
                request()
                key?.let { parameter("app_key", it) }
            }
            response.failure(keySent = key != null) ?: return response.body<T>()
        } catch (_: IOException) {
            TflFailure.Unreachable
        } catch (_: ContentConvertException) {
            TflFailure.Unexpected
        } catch (_: NoTransformationFoundException) {
            TflFailure.Unexpected
        }
        throw TflException(failure)
    }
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
private data class SearchResponse(val matches: List<StopSearchResult>)
