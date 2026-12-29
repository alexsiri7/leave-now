package net.interstellarai.leavenow.settings

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import net.interstellarai.leavenow.logWarning
import net.interstellarai.leavenow.storage.SmallFile
import net.interstellarai.leavenow.storage.StorageCipherException
import net.interstellarai.leavenow.storage.StorageException

/** For the iPhone. Not for use by two threads at once. */
class SettingsInFile(private val file: SmallFile) : SettingsStorage {
    @Serializable
    private data class Stored(
        /** By [PaceProfile.storedId]. */
        val metresPerSecond: Map<String, Double> = emptyMap(),
        val activePace: String? = null,
        val bufferSeconds: Int? = null,
        val tflKey: String? = null,
    ) {
        // Or it would print the key.
        override fun toString() = "Stored(hidden)"
    }

    /** Null until it is read. */
    private val current = MutableStateFlow<Stored?>(null)

    override val settings: Flow<Settings> = flow {
        // The defaults while it cannot be read, and what is stored as soon as it can.
        if (current.value == null) current.value = readOrNull()
        emitAll(current.map { (it ?: Stored()).toSettings() })
    }

    override suspend fun save(settings: Settings, keyChanged: Boolean) {
        current.value = try {
            // Not over a key that cannot be read just now.
            val before = current.value ?: read()
            val changed = Stored(
                settings.metresPerSecond.mapKeys { (profile, _) -> profile.storedId },
                settings.activeProfile.storedId,
                settings.bufferSeconds,
                if (keyChanged) settings.tflKey?.value else before.tflKey,
            )
            file.write(json.encodeToString(changed))
            changed
        } catch (e: StorageException) {
            throw StorageCipherException(e)
        }
    }

    private fun readOrNull(): Stored? = try {
        read()
    } catch (e: StorageException) {
        logWarning("SettingsInFile", "Settings cannot be read", e)
        null
    }

    private fun read(): Stored = try {
        file.read()?.let { json.decodeFromString<Stored>(it) } ?: Stored()
    } catch (_: SerializationException) {
        // Nothing in it can be saved. Its message can quote the key, so it is not logged.
        Stored()
    }

    private fun Stored.toSettings() = Settings(
        metresPerSecond = PaceProfile.entries.associateWith { profile ->
            metresPerSecond[profile.storedId]?.takeIf { it in ACCEPTED_METRES_PER_SECOND }
                ?: profile.defaultMetresPerSecond
        },
        activeProfile = PaceProfile.entries.find { it.storedId == activePace } ?: PaceProfile.Normal,
        bufferSeconds = bufferSeconds?.takeIf { it in ACCEPTED_BUFFER_SECONDS } ?: DEFAULT_BUFFER_SECONDS,
        tflKey = tflKey?.let(::TflKey),
    )

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}
