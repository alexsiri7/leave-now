package net.interstellarai.leavenow.stops

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Saved stops must survive app updates: every version change needs a migration from the schemas in
 * `app/schemas`, never a destructive fallback.
 */
@Database(entities = [SavedStop::class], version = 1)
abstract class LeaveNowDatabase : RoomDatabase() {
    abstract fun savedStops(): SavedStopDao

    companion object {
        fun open(context: Context): LeaveNowDatabase =
            Room.databaseBuilder(context, LeaveNowDatabase::class.java, "leave-now.db").build()
    }
}
