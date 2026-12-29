package net.interstellarai.leavenow.stops

import androidx.room.Entity
import androidx.room.PrimaryKey
import net.interstellarai.leavenow.tfl.TransportMode

/** Nothing reads or writes it any more. Kept with its rows, so that no migration can lose saved places. */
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
