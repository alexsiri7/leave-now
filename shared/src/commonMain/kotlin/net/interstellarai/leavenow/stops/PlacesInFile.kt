package net.interstellarai.leavenow.stops

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.interstellarai.leavenow.storage.SmallFile
import net.interstellarai.leavenow.storage.StorageException
import net.interstellarai.leavenow.storage.decodeStored

/**
 * Saved places without a database, for the iPhone. Not for use by two threads at once. What cannot be read is never
 * replaced: every use throws a [DatabaseLockedException] until it can be.
 */
class PlacesInFile(private val file: SmallFile) : SavedPlaceDao {
    @Serializable
    private data class Stored(
        val places: List<SavedPlace> = emptyList(),
        val timesToGetOut: List<TimeToGetOut> = emptyList(),
    )

    /** Null until it is read. */
    private val current = MutableStateFlow<Stored?>(null)

    private val stored: Stored
        get() = current.value ?: try {
            (file.read()?.let { decodeStored(Stored.serializer(), it) } ?: Stored()).also { current.value = it }
        } catch (e: StorageException) {
            throw DatabaseLockedException(e)
        }

    private fun change(change: (Stored) -> Stored) {
        val changed = change(stored)
        file.write(Json.encodeToString(changed))
        current.value = changed
    }

    private fun <T> observe(part: (Stored) -> T): Flow<T> = flow {
        stored
        emitAll(current.filterNotNull().map(part))
    }

    override fun observeAll() = observe { it.places.sortedBy { place -> place.name.lowercase() } }

    override suspend fun all() = stored.places

    override suspend fun put(place: SavedPlace) =
        change { it.copy(places = it.places.filter { other -> other.id != place.id } + place) }

    override suspend fun remove(id: String) = change {
        it.copy(
            places = it.places.filter { place -> place.id != id },
            timesToGetOut = it.timesToGetOut.filter { time -> time.placeId != id },
        )
    }

    override suspend fun deletePlace(id: String) =
        change { it.copy(places = it.places.filter { place -> place.id != id }) }

    override suspend fun deleteTimeToGetOut(placeId: String) =
        change { it.copy(timesToGetOut = it.timesToGetOut.filter { time -> time.placeId != placeId }) }

    override fun observeTimesToGetOut() = observe { it.timesToGetOut }

    override suspend fun minutesToGetOut(placeId: String) =
        stored.timesToGetOut.find { it.placeId == placeId }?.minutes

    override suspend fun put(time: TimeToGetOut) =
        change { it.copy(timesToGetOut = it.timesToGetOut.filter { other -> other.placeId != time.placeId } + time) }
}
