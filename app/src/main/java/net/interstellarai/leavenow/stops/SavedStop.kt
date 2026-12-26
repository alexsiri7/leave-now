package net.interstellarai.leavenow.stops

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.tfl.TransportMode

@Entity(tableName = "saved_stop")
data class SavedStop(
    @PrimaryKey val naptanId: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val mode: TransportMode,
    val exactWalkSeconds: Int?,
    val entryOverheadSeconds: Int,
)

internal val SavedStop.place get() = Coordinates(latitude, longitude)

@Dao
interface SavedStopDao {
    @Query("SELECT * FROM saved_stop ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<SavedStop>>

    @Query("SELECT * FROM saved_stop WHERE naptanId = :naptanId")
    suspend fun find(naptanId: String): SavedStop?

    @Upsert
    suspend fun save(stop: SavedStop)

    /** Changes nothing else, and nothing at all once the stop is removed. */
    @Query("UPDATE saved_stop SET exactWalkSeconds = :seconds WHERE naptanId = :naptanId")
    suspend fun setExactWalk(naptanId: String, seconds: Int)

    @Query("DELETE FROM saved_stop WHERE naptanId = :naptanId")
    suspend fun remove(naptanId: String)
}
