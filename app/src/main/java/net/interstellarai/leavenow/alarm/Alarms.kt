package net.interstellarai.leavenow.alarm

import android.util.Log
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.interstellarai.leavenow.storage.EncryptedFile
import net.interstellarai.leavenow.storage.StorageException
import net.interstellarai.leavenow.tfl.Departure
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Owns the one alarm of this process, and keeps the stored copy and Android's own alarm in step with it. Both live
 * tracking and Android's alarm only [tick] it, so whichever comes first triggers it and the other changes nothing.
 */
class Alarms(
    private val store: EncryptedFile<AlarmSession>,
    /** Replaces the time at which Android wakes the app; null for none. Returns false if Android refuses. */
    private val setSystemAlarm: (Instant?) -> Boolean,
    private val now: () -> Instant = Clock.System::now,
) {
    private val mutex = Mutex()
    private val mutableSession = MutableStateFlow<AlarmSession?>(null)
    private val mutableMayBeLate = MutableStateFlow(false)
    private val mutableIsSet = MutableStateFlow(store.exists())
    private var restored = false

    /** Null when there is no alarm, or [restore] has not read it yet. */
    val session: StateFlow<AlarmSession?> = mutableSession.asStateFlow()

    /** True while Android refuses to wake the app for the alarm, so only a process that keeps running can sound it. */
    val mayBeLate: StateFlow<Boolean> = mutableMayBeLate.asStateFlow()

    /** Whether there is an alarm, including one that [restore] has not read yet. */
    val isSet: StateFlow<Boolean> = mutableIsSet.asStateFlow()

    val isStored: Boolean get() = store.exists()

    /**
     * Takes up the alarm of an earlier process, once in each process. If its departure has already gone, it is
     * cleared and returned instead.
     *
     * @throws StorageException when it cannot be read now. Call again to retry.
     */
    suspend fun restore(): AlarmSession? = changing {
        if (restored) return@changing null
        val stored = store.read()
        restored = true
        when {
            stored == null -> null
            stored.isGone(now()) -> stored.also { clear() }
            else -> {
                update(stored.tick(now()))
                null
            }
        }
    }

    /**
     * Replaces any alarm there was. Returns false, and changes nothing, if the departure has already gone.
     *
     * @throws StorageException when it could not be stored, in which case nothing has changed.
     */
    suspend fun start(session: AlarmSession): Boolean = changing {
        if (session.isGone(now())) return@changing false
        val started = session.tick(now())
        store.write(started)
        restored = true
        publish(started)
        true
    }

    /** Does nothing unless [startedAt] is still that of the alarm, so a late answer cannot move a newer one. */
    suspend fun refreshed(startedAt: Instant, departures: List<Departure>) = changing {
        session.value?.takeIf { it.startedAt == startedAt }?.let { update(it.refreshed(departures, now())) }
    }

    /** As [refreshed], when no answer came. */
    suspend fun refreshFailed(startedAt: Instant) = changing {
        session.value?.takeIf { it.startedAt == startedAt }?.let { update(it.refreshFailed(now())) }
    }

    /** Takes the departure offered after a drop. Does nothing without one, so an outdated tap moves no alarm. */
    suspend fun followNext() = changing {
        session.value?.followNext(now())?.let { update(it) }
    }

    suspend fun tick() = changing {
        val current = session.value ?: return@changing
        val ticked = current.tick(now())
        when {
            ticked != current -> update(ticked)
            // The user may have allowed it since.
            mayBeLate.value -> publish(current)
        }
    }

    suspend fun end() = changing {
        restored = true
        clear()
    }

    private suspend fun clear() {
        store.delete()
        publish(null)
    }

    private suspend fun update(session: AlarmSession) {
        try {
            store.write(session)
        } catch (e: StorageException) {
            Log.w("Alarms", "The stored alarm is out of date until the next change", e)
        }
        publish(session)
    }

    private fun publish(session: AlarmSession?) {
        mutableMayBeLate.value = !setSystemAlarm(session?.takeIf { it.isActive }?.leaveAt)
        mutableSession.value = session
        mutableIsSet.value = session != null
    }

    /** One change at a time, and none left half done when the caller is cancelled. */
    private suspend fun <T> changing(change: suspend () -> T): T =
        mutex.withLock { withContext(NonCancellable) { change() } }
}
