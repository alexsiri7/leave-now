package net.interstellarai.leavenow.stops

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.interstellarai.leavenow.storage.EncryptedFile
import net.interstellarai.leavenow.storage.StorageException
import kotlin.time.Duration

/** Times one walk at a time. Nothing runs meanwhile: the time comes from when the walk started, which is stored. */
class WalkRecordingViewModel(
    private val file: EncryptedFile<WalkRecording>,
    private val dao: SavedStopDao,
    /** Null while they are loading or locked. */
    savedStops: Flow<List<SavedStop>?>,
    private val now: () -> BootClockTime,
) : ViewModel() {
    sealed interface State {
        /** It is not known yet whether there is a recording, or of which stop. */
        data object Loading : State

        /** A walk can be started. */
        data object None : State

        /** There is a recording, but this process could not read it. */
        data object Unreadable : State

        data class Shown(val recording: WalkRecording, val stop: SavedStop) : State {
            /** What accepting replaces, or else what the user was told when they left. Null if neither is known. */
            val currentWalkSeconds: Int? get() = stop.exactWalkSeconds ?: recording.walkSecondsAtStart
        }
    }

    private sealed interface Stored {
        data object Unread : Stored
        data object Nothing : Stored
        data object Unreadable : Stored
        data class Recording(val recording: WalkRecording) : Stored
    }

    private val mutex = Mutex()
    private val stored = MutableStateFlow<Stored>(Stored.Unread)
    private val mutableNotStored = MutableStateFlow(false)

    val state: StateFlow<State> = combine(stored, savedStops) { stored, stops ->
        when (stored) {
            Stored.Unread -> State.Loading
            Stored.Nothing -> State.None
            Stored.Unreadable -> State.Unreadable
            is Stored.Recording -> {
                val stop = stops?.find { it.naptanId == stored.recording.naptanId }
                if (stops != null && stop == null) dropRecordingOf(stored.recording.naptanId)
                stop?.let { State.Shown(stored.recording, it) } ?: State.Loading
            }
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, State.Loading)

    /** True when the walk that the user asked to time is not being timed. */
    val notStored: StateFlow<Boolean> = mutableNotStored.asStateFlow()

    init {
        change {
            stored.value = try {
                file.read()?.let(Stored::Recording) ?: Stored.Nothing
            } catch (e: StorageException) {
                Log.w("WalkRecordingViewModel", "The recording cannot be read", e)
                Stored.Unreadable
            }
        }
    }

    /** Null when the phone has restarted since [recording] started. */
    fun elapsed(recording: WalkRecording): Duration? = recording.elapsed(now())

    /** Does nothing while there is another recording. [walkSeconds] is null while unknown. */
    fun start(stop: SavedStop, walkSeconds: Int?) {
        val recording = WalkRecording(stop.naptanId, startedAt = now(), walkSeconds)
        change {
            if (stored.value != Stored.Nothing) return@change
            try {
                file.write(recording)
                stored.value = Stored.Recording(recording)
            } catch (e: StorageException) {
                Log.w("WalkRecordingViewModel", "The recording cannot be stored", e)
                mutableNotStored.value = true
            }
        }
    }

    fun dismissNotStored() {
        mutableNotStored.value = false
    }

    fun stop() {
        val at = now()
        change {
            val running = recording()?.takeIf { it.recordedSeconds == null } ?: return@change
            val stopped = running.stopped(at) ?: return@change
            try {
                file.write(stopped)
            } catch (e: StorageException) {
                Log.w("WalkRecordingViewModel", "A later process will find the walk still being timed", e)
            }
            stored.value = Stored.Recording(stopped)
        }
    }

    /** Makes the recorded time the stop's exact walk time, if it [can be][WalkRecording.canBeAccepted]. */
    fun accept() = change {
        val accepted = recording()?.takeIf { it.canBeAccepted } ?: return@change
        dao.setExactWalk(accepted.naptanId, accepted.recordedSeconds ?: return@change)
        end()
    }

    fun discard() = change { end() }

    private fun dropRecordingOf(removedNaptanId: String) = change {
        if (recording()?.naptanId == removedNaptanId) end()
    }

    private fun recording(): WalkRecording? = (stored.value as? Stored.Recording)?.recording

    private suspend fun end() {
        file.delete()
        stored.value = Stored.Nothing
    }

    /** One at a time, so that a second tap finds what the first one changed. */
    private fun change(change: suspend () -> Unit) {
        viewModelScope.launch { mutex.withLock { change() } }
    }
}
