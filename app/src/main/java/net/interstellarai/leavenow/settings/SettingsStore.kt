package net.interstellarai.leavenow.settings

import android.content.Context
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.byteArrayPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import net.interstellarai.leavenow.storage.StorageCipher
import net.interstellarai.leavenow.storage.StorageCipherException
import net.interstellarai.leavenow.storage.keystoreCipher

val keystoreTflKeyCipher = keystoreCipher("tfl_key")

val Context.settingsDataStore by preferencesDataStore(
    "settings",
    produceMigrations = { listOf(EncryptStoredTflKey(keystoreTflKeyCipher)) },
)

private val PLAIN_TFL_KEY = stringPreferencesKey("tfl_key")
private val ENCRYPTED_TFL_KEY = byteArrayPreferencesKey("tfl_key_encrypted")

class SettingsStore(private val dataStore: DataStore<Preferences>, private val cipher: StorageCipher) {
    val settings: Flow<Settings> = dataStore.data.map { stored ->
        Settings(
            metresPerSecond = PaceProfile.entries.associateWith { profile ->
                stored[profile.metresPerSecondKey]?.takeIf { it in ACCEPTED_METRES_PER_SECOND }
                    ?: profile.defaultMetresPerSecond
            },
            activeProfile = PaceProfile.entries.find { it.storedId == stored[ACTIVE_PACE] } ?: PaceProfile.Normal,
            bufferSeconds = stored[BUFFER_SECONDS]?.takeIf { it in ACCEPTED_BUFFER_SECONDS } ?: DEFAULT_BUFFER_SECONDS,
            tflKey = stored.tflKey(),
        )
    }.flowOn(Dispatchers.IO)

    /** Unless [keyChanged], the stored key is left alone: it may be one that [settings] could not read just now. */
    suspend fun save(settings: Settings, keyChanged: Boolean) {
        val newKey = settings.tflKey.takeIf { keyChanged }
        val encryptedKey = withContext(Dispatchers.IO) { newKey?.let { cipher.encrypt(it.value.encodeToByteArray()) } }
        dataStore.edit { stored ->
            settings.metresPerSecond.forEach { (profile, speed) -> stored[profile.metresPerSecondKey] = speed }
            stored[ACTIVE_PACE] = settings.activeProfile.storedId
            stored[BUFFER_SECONDS] = settings.bufferSeconds
            if (keyChanged) {
                stored.remove(PLAIN_TFL_KEY)
                if (encryptedKey == null) stored.remove(ENCRYPTED_TFL_KEY) else stored[ENCRYPTED_TFL_KEY] = encryptedKey
            }
        }
    }

    private fun Preferences.tflKey(): TflKey? {
        val encrypted = this[ENCRYPTED_TFL_KEY] ?: return this[PLAIN_TFL_KEY]?.let(::TflKey)
        return try {
            TflKey(cipher.decrypt(encrypted).decodeToString())
        } catch (_: StorageCipherException) {
            null
        }
    }

    private val PaceProfile.metresPerSecondKey get() = doublePreferencesKey("pace_${storedId}_metres_per_second")

    private companion object {
        val ACTIVE_PACE = stringPreferencesKey("active_pace")
        val BUFFER_SECONDS = intPreferencesKey("buffer_seconds")
    }
}

/** Encrypts a key that an earlier version stored as plain text. If that fails, it is tried again at the next start. */
class EncryptStoredTflKey(private val cipher: StorageCipher) : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences) = PLAIN_TFL_KEY in currentData

    override suspend fun migrate(currentData: Preferences): Preferences {
        val key = currentData[PLAIN_TFL_KEY] ?: return currentData
        val encrypted = try {
            cipher.encrypt(key.encodeToByteArray())
        } catch (_: StorageCipherException) {
            return currentData
        }
        return currentData.toMutablePreferences().apply {
            set(ENCRYPTED_TFL_KEY, encrypted)
            remove(PLAIN_TFL_KEY)
        }
    }

    override suspend fun cleanUp() {}
}
