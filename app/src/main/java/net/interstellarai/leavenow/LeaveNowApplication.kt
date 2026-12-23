package net.interstellarai.leavenow

import android.app.Application
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.flow.first
import net.interstellarai.leavenow.settings.SettingsStore
import net.interstellarai.leavenow.settings.keystoreTflKeyCipher
import net.interstellarai.leavenow.settings.settingsDataStore
import net.interstellarai.leavenow.stops.LeaveNowDatabase
import net.interstellarai.leavenow.tfl.TflClient

class LeaveNowApplication : Application() {
    val database by lazy { LeaveNowDatabase.open(this) }
    val settings by lazy { SettingsStore(settingsDataStore, keystoreTflKeyCipher) }
    val tfl by lazy { tflClient(OkHttp.create(), settings) }
}

/** The key is read for every request, so saving or removing it takes effect at once. */
fun tflClient(engine: HttpClientEngine, settings: SettingsStore) =
    TflClient(engine) { settings.settings.first().tflKey?.value }
