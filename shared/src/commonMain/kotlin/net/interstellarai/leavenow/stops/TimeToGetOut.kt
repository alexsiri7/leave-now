package net.interstellarai.leavenow.stops

import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

/** What the user changed it to for journeys from one saved place, or from everywhere else. */
@Entity(tableName = "time_to_get_out")
@Serializable
data class TimeToGetOut(
    /** That of a [SavedPlace], or [EVERYWHERE_ELSE]. */
    @PrimaryKey val placeId: String,
    val minutes: Int,
)

/** No saved place has this ID. Stored, so changing it loses what the user chose. */
const val EVERYWHERE_ELSE = "elsewhere"

val MINUTES_TO_GET_OUT = 0..60

/** Until the user changes it. */
const val DEFAULT_MINUTES_TO_GET_OUT = 3
