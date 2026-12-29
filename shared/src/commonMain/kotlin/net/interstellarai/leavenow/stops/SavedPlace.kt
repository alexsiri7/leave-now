package net.interstellarai.leavenow.stops

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import net.interstellarai.leavenow.logWarning
import net.interstellarai.leavenow.storage.StorageException

/**
 * The places that are offered before they are set and cannot be renamed. Their titles are not string resources, because
 * no other place may have one as its name.
 */
enum class FixedPlace(val id: String, val title: String) {
    HOME("home", "Home"),
    WORK("work", "Work"),
}

/** An address under the user's name for it. Do not log it: it shows where the user is and lives. */
@Entity(tableName = "saved_place")
@Serializable
data class SavedPlace(
    /** That of a [FixedPlace], or a random one. */
    @PrimaryKey val id: String,
    val name: String,
    /** What TfL calls it. */
    val address: String,
    val latitude: Double,
    val longitude: Double,
)

val SavedPlace.fixed: FixedPlace? get() = FixedPlace.entries.find { it.id == id }

/** Only for [SavedPlaces], which keeps places out of a database that is not encrypted. */
@Dao
interface SavedPlaceDao {
    @Query("SELECT * FROM saved_place ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<SavedPlace>>

    @Query("SELECT * FROM saved_place")
    suspend fun all(): List<SavedPlace>

    @Upsert
    suspend fun put(place: SavedPlace)

    /** Compares names here, because SQLite ignores case only in ASCII. Returns whether [place] was stored. */
    @Transaction
    suspend fun putIfNameIsFree(place: SavedPlace): Boolean {
        val isFree = all().none { it.id != place.id && it.name.equals(place.name, ignoreCase = true) }
        if (isFree) put(place)
        return isFree
    }

    /** With its time to get out, because Home and Work keep their IDs when they are set again. */
    @Transaction
    suspend fun remove(id: String) {
        deletePlace(id)
        deleteTimeToGetOut(id)
    }

    @Query("DELETE FROM saved_place WHERE id = :id")
    suspend fun deletePlace(id: String)

    @Query("DELETE FROM time_to_get_out WHERE placeId = :placeId")
    suspend fun deleteTimeToGetOut(placeId: String)

    @Query("SELECT * FROM time_to_get_out")
    fun observeTimesToGetOut(): Flow<List<TimeToGetOut>>

    @Query("SELECT minutes FROM time_to_get_out WHERE placeId = :placeId")
    suspend fun minutesToGetOut(placeId: String): Int?

    @Upsert
    suspend fun put(time: TimeToGetOut)

    /** From what is stored, so that no tap of several is lost. */
    @Transaction
    suspend fun changeTimeToGetOut(placeId: String, byMinutes: Int) {
        val minutes = (minutesToGetOut(placeId) ?: DEFAULT_MINUTES_TO_GET_OUT) + byMinutes
        put(TimeToGetOut(placeId, minutes.coerceIn(MINUTES_TO_GET_OUT)))
    }
}

/**
 * [NotStored] when the iPhone could not read or write its file of places, or Android could not unlock its database.
 * What was stored before is still there. Android does not turn another failed write into this.
 */
enum class SaveResult { Saved, NameTaken, NotEncrypted, NotStored }

class SavedPlaces(private val dao: SavedPlaceDao, private val isEncrypted: suspend () -> Boolean) {
    /** By name. */
    val all: Flow<List<SavedPlace>> get() = dao.observeAll()

    /** Adds [place], or replaces the one with its ID. */
    suspend fun save(place: SavedPlace): SaveResult {
        val isReserved = FixedPlace.entries.any { it.id != place.id && it.title.equals(place.name, ignoreCase = true) }
        var result = SaveResult.Saved
        val isStored = store {
            result = when {
                !isEncrypted() -> SaveResult.NotEncrypted
                isReserved || !dao.putIfNameIsFree(place) -> SaveResult.NameTaken
                else -> SaveResult.Saved
            }
        }
        return if (isStored) result else SaveResult.NotStored
    }

    /** Returns false where [save] gives [SaveResult.NotStored]. */
    suspend fun remove(id: String): Boolean = store { dao.remove(id) }

    /** In minutes, by the ID of the place or [EVERYWHERE_ELSE]. Only those that the user changed. */
    val timesToGetOut: Flow<Map<String, Int>>
        get() = dao.observeTimesToGetOut().map { times -> times.associate { it.placeId to it.minutes } }

    /** Returns false where [save] gives [SaveResult.NotStored]. */
    suspend fun changeTimeToGetOut(placeId: String, byMinutes: Int): Boolean =
        store { dao.changeTimeToGetOut(placeId, byMinutes) }

    private suspend fun store(change: suspend () -> Unit): Boolean = try {
        change()
        true
    } catch (e: StorageException) {
        logWarning("SavedPlaces", "Not stored", e)
        false
    } catch (e: DatabaseLockedException) {
        logWarning("SavedPlaces", "Cannot be unlocked", e)
        false
    }
}
