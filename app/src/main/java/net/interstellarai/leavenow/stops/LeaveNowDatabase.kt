package net.interstellarai.leavenow.stops

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import net.interstellarai.leavenow.storage.StorageCipher
import net.interstellarai.leavenow.storage.keystoreCipher

/**
 * Saved stops must survive app updates: every version change needs a migration from the schemas in
 * `app/schemas`, never a destructive fallback.
 *
 * The file is encrypted. When it cannot be unlocked, using it throws [DatabaseLockedException]; it must never be
 * deleted or replaced for that.
 */
@Database(entities = [SavedStop::class], version = 1)
abstract class LeaveNowDatabase : RoomDatabase() {
    abstract fun savedStops(): SavedStopDao

    companion object {
        /** Not the plain file's name: a version from before encryption would delete a file it cannot read. */
        private const val ENCRYPTED_NAME = "leave-now-encrypted.db"
        private const val PLAIN_NAME = "leave-now.db"

        fun open(
            context: Context,
            cipher: StorageCipher = keystoreCipher("saved_stops"),
            encryption: () -> DatabaseEncryption = { SqlCipherEncryption },
        ): LeaveNowDatabase =
            Room.databaseBuilder(context, LeaveNowDatabase::class.java, ENCRYPTED_NAME)
                .openHelperFactory(EncryptedOpenHelperFactory(PLAIN_NAME, cipher, encryption))
                .build()
    }
}
