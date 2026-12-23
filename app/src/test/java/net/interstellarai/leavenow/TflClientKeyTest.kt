package net.interstellarai.leavenow

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import net.interstellarai.leavenow.settings.SettingsStore
import net.interstellarai.leavenow.settings.TflKey
import net.interstellarai.leavenow.settings.testCipher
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
    fun `a saved key is sent, and a removed one is not`() = runBlocking {
        val settings = SettingsStore(
            PreferenceDataStoreFactory.create(scope = this) { folder.root.resolve("settings.preferences_pb") },
            testCipher(),
        )
        val engine = MockEngine { respondJson(fixture("search-canary-wharf")) }
        val tfl = tflClient(engine, settings)
        val defaults = settings.settings.first()

        settings.save(defaults.copy(tflKey = TflKey("example")), keyChanged = true)
        tfl.searchStops("Canary Wharf")
        settings.save(defaults.copy(tflKey = null), keyChanged = true)
        tfl.searchStops("Canary Wharf")

        assertEquals(listOf("example", null), engine.requestHistory.map { it.url.parameters["app_key"] })
        coroutineContext.cancelChildren()
    }
}
