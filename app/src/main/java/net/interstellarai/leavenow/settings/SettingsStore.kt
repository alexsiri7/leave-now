package net.interstellarai.leavenow.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

val Context.settingsDataStore by preferencesDataStore("settings")

class SettingsStore(private val dataStore: DataStore<Preferences>) {
    val settings: Flow<Settings> = dataStore.data.map { stored ->
        Settings(
            metresPerSecond = PaceProfile.entries.associateWith { profile ->
                stored[profile.metresPerSecondKey]?.takeIf { it in ACCEPTED_METRES_PER_SECOND }
                    ?: profile.defaultMetresPerSecond
            },
            activeProfile = PaceProfile.entries.find { it.storedId == stored[ACTIVE_PACE] } ?: PaceProfile.Normal,
            bufferSeconds = stored[BUFFER_SECONDS]?.takeIf { it in ACCEPTED_BUFFER_SECONDS } ?: DEFAULT_BUFFER_SECONDS,
            tflKey = stored[TFL_KEY]?.let(::TflKey),
        )
    }

    suspend fun save(settings: Settings) {
        dataStore.edit { stored ->
            settings.metresPerSecond.forEach { (profile, speed) -> stored[profile.metresPerSecondKey] = speed }
            stored[ACTIVE_PACE] = settings.activeProfile.storedId
            stored[BUFFER_SECONDS] = settings.bufferSeconds
            if (settings.tflKey == null) stored.remove(TFL_KEY) else stored[TFL_KEY] = settings.tflKey.value
        }
    }

    private val PaceProfile.metresPerSecondKey get() = doublePreferencesKey("pace_${storedId}_metres_per_second")

    private companion object {
        val ACTIVE_PACE = stringPreferencesKey("active_pace")
        val BUFFER_SECONDS = intPreferencesKey("buffer_seconds")
        val TFL_KEY = stringPreferencesKey("tfl_key")
    }
}
