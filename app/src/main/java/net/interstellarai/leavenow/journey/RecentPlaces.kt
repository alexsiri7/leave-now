package net.interstellarai.leavenow.journey

import android.util.Log
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import net.interstellarai.leavenow.location.Coordinates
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
    private val current = MutableStateFlow<List<RecentPlace>?>(null)

    val all: Flow<List<RecentPlace>> = flow {
        lock.withLock { load() }
        emitAll(current.filterNotNull())
    }

    suspend fun add(place: RecentPlace) = change { places ->
        (listOf(place) + places.filter { it.coordinates != place.coordinates }).take(RECENT_PLACES_KEPT)
    }

    suspend fun remove(place: RecentPlace) = change { it - place }

    private suspend fun change(change: (List<RecentPlace>) -> List<RecentPlace>) = lock.withLock {
        val changed = change(load())
        current.value = changed
        try {
            write(changed)
        } catch (e: StorageException) {
            Log.w("RecentPlaces", "Recent places cannot be stored", e)
        }
    }

    private suspend fun load(): List<RecentPlace> = current.value ?: stored().also { current.value = it }

    private suspend fun stored() = try {
        read().orEmpty()
    } catch (e: StorageException) {
        Log.w("RecentPlaces", "Recent places cannot be read", e)
        emptyList()
    }
}

internal const val RECENT_PLACES_KEPT = 8
