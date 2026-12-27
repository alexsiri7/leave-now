package net.interstellarai.leavenow.stops

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.interstellarai.leavenow.storage.StorageCipher
import net.interstellarai.leavenow.storage.keystoreCipher
import java.io.File

/**
 * What the user saved must survive app updates: every version change needs a migration from the schemas in
 * `app/schemas`, never a destructive fallback.
 *
 * The file is encrypted. When it cannot be unlocked, using it throws [DatabaseLockedException]; it must never be
 * deleted or replaced for that.
 *
 * While the phone cannot encrypt the plain file of an earlier version, that one stays in use. Saved places may be
 * written only while [isEncrypted].
 */
@Database(
    entities = [SavedStop::class, SavedPlace::class, TimeToGetOut::class],
    version = 3,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3)],
)
abstract class LeaveNowDatabase : RoomDatabase() {
    abstract fun savedStops(): SavedStopDao
    abstract fun savedPlaces(): SavedPlaceDao

    /** Opens the database if need be. Stays the same until it is closed. */
    suspend fun isEncrypted(): Boolean = withContext(Dispatchers.IO) {
        // Not the open helper's name, which is the encrypted file's even while the plain one is in use.
        openHelper.writableDatabase.path?.let { File(it).name } == ENCRYPTED_NAME
    }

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
