package net.interstellarai.leavenow.settings

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.interstellarai.leavenow.logWarning
import net.interstellarai.leavenow.storage.StorageCipherException
import net.interstellarai.leavenow.storage.StorageException

class SettingsViewModel(private val store: SettingsStorage) : ViewModel() {
    private val mutableForm = MutableStateFlow<SettingsForm?>(null)

    /** Null while settings are closed. */
    val form: StateFlow<SettingsForm?> = mutableForm.asStateFlow()

    /** Held here because a saveable state would copy the key into the activity's saved state. */
    val key = TextFieldState()
    private var openedKey: TflKey? = null

    fun open() {
        viewModelScope.launch {
            val settings = store.settings.first()
            openedKey = settings.tflKey
            key.setTextAndPlaceCursorAtEnd(settings.tflKey?.value.orEmpty())
            mutableForm.value = SettingsForm(settings)
        }
    }

    fun changeSpeed(profile: PaceProfile, metresPerSecond: String) =
        updateForm { it.copy(metresPerSecond = it.metresPerSecond + (profile to metresPerSecond)) }

    fun activate(profile: PaceProfile) = updateForm { it.copy(activeProfile = profile) }

    fun changeBuffer(seconds: String) = updateForm { it.copy(bufferSeconds = seconds) }

    fun save() {
        val settings = (form.value ?: return).toSettings(key.text.toString())
        if (settings == null) {
            updateForm { it.copy(showErrors = true) }
            return
        }
        val keyChanged = settings.tflKey != openedKey
        viewModelScope.launch {
            try {
                store.save(settings, keyChanged)
            } catch (_: StorageCipherException) {
                updateForm { it.copy(keyNotStored = true, notStored = false) }
                return@launch
            } catch (e: StorageException) {
                logWarning("SettingsViewModel", "Settings not stored", e)
                updateForm { it.copy(keyNotStored = false, notStored = true) }
                return@launch
            }
            back()
        }
    }

    fun back() {
        mutableForm.value = null
        key.clearText()
        openedKey = null
    }

    private fun updateForm(change: (SettingsForm) -> SettingsForm) = mutableForm.update { it?.let(change) }
}
