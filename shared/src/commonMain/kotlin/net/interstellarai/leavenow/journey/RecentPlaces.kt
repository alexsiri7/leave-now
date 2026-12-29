package net.interstellarai.leavenow.journey

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.logWarning
import net.interstellarai.leavenow.storage.StorageException

/** One that the user searched for and chose. Do not log it: it shows where the user goes. */
@Serializable
data class RecentPlace(
    val name: String,
    /** With its locality, if TfL gave one. */
    val address: String,
    val latitude: Double,
    val longitude: Double,
) {
    val coordinates get() = Coordinates(latitude, longitude)
}

/** The latest first. [read] and [write] may throw a [StorageException]; the places are then kept until the app ends. */
class RecentPlaces(
    private val read: suspend () -> List<RecentPlace>?,
    private val write: suspend (List<RecentPlace>) -> Unit,
) {
    private val lock = Mutex()
    private var isRead = false
    private val current = MutableStateFlow<List<RecentPlace>?>(null)

    val all: Flow<List<RecentPlace>> = flow {
        lock.withLock { load() }
        emitAll(current.filterNotNull())
    }

    suspend fun add(place: RecentPlace) = lock.withLock {
        val places = load().filter { it.coordinates != place.coordinates }
        val changed = (listOf(place) + places).take(RECENT_PLACES_KEPT)
        current.value = changed
        store(changed)
    }

    /** Returns false when that could not be stored. It is still listed then, because it would come back. */
    suspend fun remove(place: RecentPlace): Boolean = lock.withLock {
        val changed = load() - place
        store(changed).also { isStored -> if (isStored) current.value = changed }
    }

    private suspend fun load(): List<RecentPlace> {
        val sinceStart = current.value.orEmpty()
        if (isRead) return sinceStart
        val places = try {
            val stored = read().orEmpty()
            isRead = true
            (sinceStart + stored).distinctBy { it.coordinates }.take(RECENT_PLACES_KEPT)
        } catch (e: StorageException) {
            logWarning("RecentPlaces", "Recent places cannot be read", e)
            sinceStart
        }
        current.value = places
        return places
    }

    /** Not over places that could not be read, which a later try may read. */
    private suspend fun store(places: List<RecentPlace>): Boolean {
        if (!isRead) return false
        return try {
            write(places)
            true
        } catch (e: StorageException) {
            logWarning("RecentPlaces", "Recent places cannot be stored", e)
            false
        }
    }
}

const val RECENT_PLACES_KEPT = 8
