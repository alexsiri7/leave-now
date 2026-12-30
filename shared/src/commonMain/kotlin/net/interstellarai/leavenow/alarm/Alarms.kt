package net.interstellarai.leavenow.alarm

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.interstellarai.leavenow.logWarning
import net.interstellarai.leavenow.storage.StorageException
import net.interstellarai.leavenow.storage.StoredValue
import net.interstellarai.leavenow.tfl.Departure
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Owns the one alarm of this process, and keeps the stored copy and the phone's own alarm in step with it. Both live
 * tracking and the phone's alarm only [tick] it, so whichever comes first triggers it and the other changes nothing.
 */
class Alarms(
    /** Only what an earlier version of the app stored, if any did. Nothing is written to it. */
    private val sessions: StoredValue<AlarmSession>?,
    private val journeys: StoredValue<FollowedJourney>,
    private val trips: StoredValue<ActiveTrip>,
    /**
     * Has the phone itself keep an alarm for [Alarm.soundsAt] in place of any other, or none for null. Returns false if
     * the phone refuses.
     */
    private val setSystemAlarm: suspend (Alarm?) -> Boolean,
    private val now: () -> Instant = Clock.System::now,
    /** Replaces the time at which the phone wakes the app to check a followed journey; null for none. */
    private val setCheckAlarm: (Instant?) -> Unit = {},
) {
    private val mutex = Mutex()
    private val mutableCurrent = MutableStateFlow<Alarm?>(null)
    private val mutableMayBeLate = MutableStateFlow(false)
    private val mutableIsSet = MutableStateFlow(isStored)
    private var restored = false

    /** Null when there is no alarm, or [restore] has not read it yet. */
    val current: StateFlow<Alarm?> = mutableCurrent.asStateFlow()

    /** True while the phone refuses to keep the alarm, so only a process that keeps running can sound it. */
    val mayBeLate: StateFlow<Boolean> = mutableMayBeLate.asStateFlow()

    /** [current], but waits until [restore] has read it. Null when there is none. */
    suspend fun read(): Alarm? =
        combine(current, isSet) { alarm, isSet -> alarm to isSet }.first { (alarm, isSet) -> alarm != null || !isSet }.first

    /** Whether there is an alarm, including one that [restore] has not read yet. */
    val isSet: StateFlow<Boolean> = mutableIsSet.asStateFlow()

    val isStored: Boolean get() = sessions?.exists() == true || journeys.exists() || trips.exists()

    /** What is active, or what [restore] would take up if it has not read it yet. */
    enum class Kind { Journey, Trip }

    private enum class Inspection { Journey, Trip, Both, None }

    private fun inspect(): Inspection {
        when (current.value) {
            is FollowedJourney -> return Inspection.Journey
            is ActiveTrip -> return Inspection.Trip
            null -> if (restored) return Inspection.None
        }
        val hasTrip = trips.exists()
        val hasJourney = sessions?.exists() == true || journeys.exists()
        return when {
            hasTrip && hasJourney -> Inspection.Both
            hasTrip -> Inspection.Trip
            hasJourney -> Inspection.Journey
            else -> Inspection.None
        }
    }

    /**
     * What is active, or what [restore] would take up if it has not read it yet. Null when there is none, or when
     * both a journey and a trip are stored so that reading is needed to tell which is newer.
     */
    fun knownKind(): Kind? = when (inspect()) {
        Inspection.Journey -> Kind.Journey
        Inspection.Trip -> Kind.Trip
        Inspection.Both, Inspection.None -> null
    }

    /** Whether both a journey and a trip are stored and [restore] has not yet read which is newer. */
    val hasBothStored: Boolean get() = inspect() == Inspection.Both

    /**
     * What is active, or what [restore] would take up if it has not read it yet. Null when there is none.
     *
     * @throws StorageException when both a journey and a trip are stored and cannot be read now to tell which is newer.
     */
    suspend fun kind(): Kind? = when (inspect()) {
        Inspection.Journey -> Kind.Journey
        Inspection.Trip -> Kind.Trip
        Inspection.None -> current.value?.kind
        Inspection.Both -> mutex.withLock {
            when (inspect()) {
                Inspection.Journey -> Kind.Journey
                Inspection.Trip -> Kind.Trip
                Inspection.None -> null
                Inspection.Both -> stored()?.kind
            }
        }
    }

    private val Alarm.kind
        get() = when (this) {
            is FollowedJourney -> Kind.Journey
            is ActiveTrip -> Kind.Trip
        }

    // More than one is there if the process died while one replaced the other.
    private suspend fun stored(): Alarm? =
        listOfNotNull(sessions?.read()?.toJourney(), journeys.read(), trips.read()).maxByOrNull { it.startedAt }

    /**
     * Takes up the alarm of an earlier process, once in each process. If it is already over, it is cleared and
     * returned instead.
     *
     * @throws StorageException when it cannot be read now. Call again to retry.
     */
    suspend fun restore(): Alarm? = changing {
        if (restored) return@changing null
        val stored = stored()
        restored = true
        when {
            stored == null -> null
            stored.isOver(now()) -> stored.also { clear() }
            else -> {
                update(stored.tick(now()))
                null
            }
        }
    }

    /** As [restore], again and again until it can be read. */
    suspend fun restoreWhenReadable(): Alarm? {
        var failed = false
        while (true) {
            try {
                return restore()
            } catch (e: StorageException) {
                if (!failed) logWarning("Alarms", "What is stored cannot be read yet", e)
                failed = true
                delay(1.seconds)
            }
        }
    }

    /**
     * Replaces any alarm there was. Returns false, and changes nothing, if it is too late for it.
     *
     * @throws StorageException when it could not be stored, in which case nothing has changed.
     */
    suspend fun start(alarm: Alarm): Boolean = changing {
        val started = alarm.start(now()) ?: return@changing false
        store(started)
        restored = true
        publish(started)
        true
    }

    /**
     * Does nothing unless [startedAt] is still that of the departure that is [Alarm.tracked], so a late answer cannot
     * move a newer one.
     */
    suspend fun refreshed(startedAt: Instant, departures: List<Departure>) = changing {
        tracking(startedAt)?.let { update(it.refreshed(departures, now())) }
    }

    /** As [refreshed], when no answer came. */
    suspend fun refreshFailed(startedAt: Instant) = changing {
        tracking(startedAt)?.let { update(it.refreshFailed(now())) }
    }

    private fun tracking(startedAt: Instant) = current.value?.takeIf { it.tracked?.startedAt == startedAt }

    private val journey get() = current.value as? FollowedJourney

    /** Does nothing unless [startedAt] is still that of the followed journey. */
    suspend fun changeJourney(startedAt: Instant, change: (FollowedJourney) -> FollowedJourney) = changing {
        journey?.takeIf { it.startedAt == startedAt }?.let { update(change(it)) }
    }

    /** Does nothing unless [startedAt] is still that of the trip. Ends the trip if the [change] does. */
    suspend fun changeTrip(startedAt: Instant, change: (ActiveTrip) -> ActiveTrip) = changing {
        val trip = (current.value as? ActiveTrip)?.takeIf { it.startedAt == startedAt } ?: return@changing
        val changed = change(trip)
        when {
            changed.isOver(now()) -> clear()
            changed == trip -> {}
            else -> update(changed)
        }
    }

    /** Of the followed journey, until its alarm sounds. */
    suspend fun changeTimeToGetOut(byMinutes: Int) = changing {
        journey?.let { update(it.changeTimeToGetOut(byMinutes, now())) }
    }

    /** Stops the sound of a followed journey, which goes on. */
    suspend fun silence() = changing {
        journey?.let { update(it.silenced()) }
    }

    /** As [silence], when nobody has done so for long enough. */
    suspend fun soundTimedOut() = changing {
        journey?.let { update(it.unanswered()) }
    }

    /** Ends a followed journey that the user has not ended, and returns it. Null if there is none that is over. */
    suspend fun endIfOver(): FollowedJourney? = changing {
        journey?.takeIf { it.isOver(now()) }?.also { clear() }
    }

    suspend fun tick() = changing {
        val current = current.value ?: return@changing
        val ticked = current.tick(now())
        when {
            ticked != current -> update(ticked)
            // The user may have allowed it since.
            mayBeLate.value -> publish(current)
        }
    }

    /** Finds out whether the phone still keeps the alarm, for [mayBeLate]. */
    suspend fun setAgain() = changing {
        current.value?.let { publish(it) }
    }

    suspend fun end() = changing {
        restored = true
        clear()
    }

    private suspend fun clear() {
        sessions?.delete()
        journeys.delete()
        trips.delete()
        publish(null)
    }

    /** Writes before it deletes, so that there is always one to restore. */
    private suspend fun store(alarm: Alarm) = when (alarm) {
        is FollowedJourney -> {
            journeys.write(alarm)
            sessions?.delete()
            trips.delete()
        }
        is ActiveTrip -> {
            trips.write(alarm)
            sessions?.delete()
            journeys.delete()
        }
    }

    private suspend fun update(alarm: Alarm) {
        try {
            store(alarm)
        } catch (e: StorageException) {
            logWarning("Alarms", "The stored alarm is out of date until the next change", e)
        }
        publish(alarm)
    }

    private suspend fun publish(alarm: Alarm?) {
        mutableMayBeLate.value = !setSystemAlarm(alarm)
        setCheckAlarm((alarm as? FollowedJourney)?.wakesToCheckAt(now()))
        mutableCurrent.value = alarm
        mutableIsSet.value = alarm != null
    }

    /** One change at a time, and none left half done when the caller is cancelled. */
    private suspend fun <T> changing(change: suspend () -> T): T =
        mutex.withLock { withContext(NonCancellable) { change() } }
}
