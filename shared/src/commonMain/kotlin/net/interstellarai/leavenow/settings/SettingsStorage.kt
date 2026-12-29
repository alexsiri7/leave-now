package net.interstellarai.leavenow.settings

import kotlinx.coroutines.flow.Flow
import net.interstellarai.leavenow.storage.StorageCipherException
import net.interstellarai.leavenow.storage.StorageException

/** Where the phone keeps the settings. */
interface SettingsStorage {
    val settings: Flow<Settings>

    /**
     * Unless [keyChanged], the stored key is left alone: it may be one that [settings] could not read just now.
     *
     * @throws StorageCipherException when the phone cannot store a new key safely. Nothing is saved then.
     * @throws StorageException when the iPhone cannot store the settings, with or without a new key. Nothing is saved
     * then either. Android does not turn a failed write into this.
     */
    suspend fun save(settings: Settings, keyChanged: Boolean)
}
