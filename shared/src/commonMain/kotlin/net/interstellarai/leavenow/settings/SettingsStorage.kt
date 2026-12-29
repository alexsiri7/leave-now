package net.interstellarai.leavenow.settings

import kotlinx.coroutines.flow.Flow
import net.interstellarai.leavenow.storage.StorageCipherException

/** Where the phone keeps the settings. */
interface SettingsStorage {
    val settings: Flow<Settings>

    /**
     * Unless [keyChanged], the stored key is left alone: it may be one that [settings] could not read just now.
     *
     * @throws StorageCipherException when the phone cannot store a new key safely. Nothing is saved then.
     */
    suspend fun save(settings: Settings, keyChanged: Boolean)
}
