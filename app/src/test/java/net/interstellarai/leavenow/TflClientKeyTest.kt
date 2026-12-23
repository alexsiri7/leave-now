package net.interstellarai.leavenow

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import net.interstellarai.leavenow.settings.SettingsStore
import net.interstellarai.leavenow.settings.TflKey
import net.interstellarai.leavenow.storage.testCipher
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.fixture
import net.interstellarai.leavenow.tfl.respondJson
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TflClientKeyTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `requests go without a key until one is saved, and again once it is removed`() = runBlocking {
        val settings = SettingsStore(
            PreferenceDataStoreFactory.create(scope = this) { folder.root.resolve("settings.preferences_pb") },
            testCipher(),
        )
        val engine = MockEngine {
            respondJson(fixture(if (it.url.encodedPath.endsWith("/Arrivals")) "arrivals-bus" else "search-canary-wharf"))
        }
        val tfl = tflClient(engine, settings)
        val defaults = settings.settings.first()
        suspend fun searchAndOpenBoard() {
            tfl.searchStops("Canary Wharf")
            tfl.departures("490013766E", TransportMode.BUS)
        }

        searchAndOpenBoard()
        settings.save(defaults.copy(tflKey = TflKey("example")), keyChanged = true)
        searchAndOpenBoard()
        settings.save(defaults.copy(tflKey = null), keyChanged = true)
        searchAndOpenBoard()

        assertEquals(
            listOf(null, null, "example", "example", null, null),
            engine.requestHistory.map { it.url.parameters["app_key"] },
        )
        coroutineContext.cancelChildren()
    }
}
