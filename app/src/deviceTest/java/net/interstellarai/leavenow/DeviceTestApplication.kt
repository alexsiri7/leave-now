package net.interstellarai.leavenow

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.location.hasPreciseLocation
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import kotlin.concurrent.thread

/** The app with [FakeTfl] in place of TfL and of the phone's position. It notes every request the app makes. */
class DeviceTestApplication : LeaveNowApplication() {
    private val fakeTfl by lazy { FakeTfl(contentResolver) }

    override fun onCreate() {
        super.onCreate()
        // A map library makes its own HTTP client, which never passes through httpEngine(). This sees only clients that
        // ask Java for a proxy, as OkHttp and HttpURLConnection do. A WebView and native code do not.
        ProxySelector.setDefault(object : ProxySelector() {
            override fun select(uri: URI): List<Proxy> {
                note(uri.toString())
                return listOf(Proxy.NO_PROXY)
            }

            override fun connectFailed(uri: URI, address: SocketAddress, failure: IOException) = Unit
        })
        thread { requestOutsideHttpEngine() }
    }

    /** Lets a test check that such a request is noted. No such host can exist. */
    private fun requestOutsideHttpEngine() {
        try {
            OkHttpClient().newCall(Request.Builder().url("https://outside-tfl.invalid/").build()).execute().close()
        } catch (_: IOException) {
            // As always, because the host does not exist.
        }
    }

    override fun httpEngine(): HttpClientEngine = MockEngine { request ->
        note(request.url.toString())
        val (status, body) = fakeTfl.answer(request.url)
        respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
    }

    override suspend fun readLocation(): LocationResult =
        if (hasPreciseLocation()) {
            fakeTfl.position?.let(LocationResult::Found) ?: LocationResult.Unavailable
        } else {
            LocationResult.Refused
        }

    @Synchronized
    private fun note(url: String) = filesDir.resolve("test-requests").appendText("$url\n")
}
