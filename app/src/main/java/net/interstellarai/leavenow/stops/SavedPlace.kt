package net.interstellarai.leavenow.stops

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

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

    @Query("DELETE FROM saved_place WHERE id = :id")
    suspend fun remove(id: String)
}

enum class SaveResult { Saved, NameTaken, NotEncrypted }

class SavedPlaces(private val dao: SavedPlaceDao, private val isEncrypted: suspend () -> Boolean) {
    /** By name. */
    val all: Flow<List<SavedPlace>> get() = dao.observeAll()

    /** Adds [place], or replaces the one with its ID. */
    suspend fun save(place: SavedPlace): SaveResult {
        val isReserved = FixedPlace.entries.any { it.id != place.id && it.title.equals(place.name, ignoreCase = true) }
        return when {
            !isEncrypted() -> SaveResult.NotEncrypted
            isReserved || !dao.putIfNameIsFree(place) -> SaveResult.NameTaken
            else -> SaveResult.Saved
        }
    }

    suspend fun remove(id: String) = dao.remove(id)
}
