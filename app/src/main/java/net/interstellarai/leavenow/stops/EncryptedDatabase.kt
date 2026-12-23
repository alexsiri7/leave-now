package net.interstellarai.leavenow.stops

import android.content.Context
import android.database.SQLException
import android.util.AtomicFile
import android.util.Log
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import net.interstellarai.leavenow.storage.StorageCipher
import net.interstellarai.leavenow.storage.StorageCipherException
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SQLiteNotADatabaseException
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.io.File
import java.io.IOException
import java.security.SecureRandom

/** The database cannot be opened without its key. Nothing was deleted, so a later start may succeed. */
class DatabaseLockedException(cause: Exception) : RuntimeException(cause)

/** Separate from [EncryptedOpenHelperFactory] because SQLCipher's native library loads only on Android. */
interface DatabaseEncryption {
    fun copyEncrypted(plain: File, encrypted: File, key: ByteArray)
    fun openHelperFactory(key: ByteArray): SupportSQLiteOpenHelper.Factory
}

object SqlCipherEncryption : DatabaseEncryption {
    init {
        System.loadLibrary("sqlcipher")
    }

    override fun copyEncrypted(plain: File, encrypted: File, key: ByteArray) {
        val noKey = ByteArray(0)
        // Without CREATE_IF_NECESSARY, ATTACH may not create the encrypted file either.
        SQLiteDatabase.openDatabase(plain.path, noKey, null, SQLiteDatabase.CREATE_IF_NECESSARY, null, null).use {
            // Bound, so that an SQL error cannot print the key.
            it.execSQL("ATTACH DATABASE ? AS encrypted KEY ?", arrayOf<Any>(encrypted.path, key.toRawKey()))
            it.rawQuery("SELECT sqlcipher_export('encrypted')", null).use { export -> export.moveToFirst() }
            // The export leaves out the version, without which Room would take the copy for a new database.
            it.execSQL("PRAGMA encrypted.user_version = ${it.version}")
            it.execSQL("DETACH DATABASE encrypted")
        }
    }

    override fun openHelperFactory(key: ByteArray) = SupportOpenHelperFactory(key.toRawKey().encodeToByteArray())

    /** SQLCipher uses a key in this form as it is, instead of deriving one from a passphrase. */
    private fun ByteArray.toRawKey() = "x'${toHexString()}'"
}

/**
 * Opens the encrypted database, converting the plain one of an earlier version first. All of it happens when the
 * database is first used, which Room does on a background thread.
 *
 * It can stop at any point without losing stops: a new key is written only while there is no encrypted database, and
 * the plain database is deleted only once the encrypted one has opened.
 */
class EncryptedOpenHelperFactory(
    private val plainName: String,
    private val cipher: StorageCipher,
    private val encryption: () -> DatabaseEncryption,
) : SupportSQLiteOpenHelper.Factory {
    override fun create(configuration: Configuration): SupportSQLiteOpenHelper =
        EncryptedOpenHelper(configuration, plainName, cipher, encryption)
}

private class EncryptedOpenHelper(
    private val configuration: Configuration,
    private val plainName: String,
    private val cipher: StorageCipher,
    private val encryption: () -> DatabaseEncryption,
) : SupportSQLiteOpenHelper {
    private val context: Context = configuration.context
    private val encryptedName = requireNotNull(configuration.name)
    private val encryptedFile = context.getDatabasePath(encryptedName)
    private val plainFile = context.getDatabasePath(plainName)

    private var writeAheadLogging = false
    private var opened: SupportSQLiteOpenHelper? = null

    override val databaseName get() = encryptedName
    override val writableDatabase get() = open()
    override val readableDatabase get() = open()

    @Synchronized
    override fun setWriteAheadLoggingEnabled(enabled: Boolean) {
        writeAheadLogging = enabled
        opened?.setWriteAheadLoggingEnabled(enabled)
    }

    @Synchronized
    override fun close() {
        opened?.close()
    }

    @Synchronized
    private fun open(): SupportSQLiteDatabase {
        opened?.let { return it.writableDatabase }
        return when {
            encryptedFile.exists() -> openEncrypted(orLocked(::storedKey))
            plainFile.exists() -> convertPlain()?.let(::openEncrypted) ?: openPlain()
            else -> openEncrypted(orLocked(::storeNewKey))
        }
    }

    private fun openEncrypted(key: ByteArray): SupportSQLiteDatabase {
        val database = try {
            open(encryption().openHelperFactory(key), encryptedName)
        } catch (e: SQLiteNotADatabaseException) { // How SQLCipher reports a wrong key.
            throw DatabaseLockedException(e)
        }
        context.deleteDatabase(plainName)
        return database
    }

    private fun openPlain() = open(FrameworkSQLiteOpenHelperFactory(), plainName)

    private fun open(factory: SupportSQLiteOpenHelper.Factory, name: String): SupportSQLiteDatabase {
        val helper = factory.create(
            Configuration.builder(context).name(name).callback(configuration.callback).build(),
        )
        helper.setWriteAheadLoggingEnabled(writeAheadLogging)
        return helper.writableDatabase.also { opened = helper }
    }

    /** Returns the key of the encrypted copy, or null if there is none and the plain database is still the one to use. */
    private fun convertPlain(): ByteArray? = try {
        val key = storeNewKey()
        val copyName = "$encryptedName.new"
        val copy = context.getDatabasePath(copyName)
        context.deleteDatabase(copyName)
        encryption().copyEncrypted(plainFile, copy, key)
        if (!copy.renameTo(encryptedFile)) throw IOException("Could not rename the encrypted copy")
        key
    } catch (e: StorageCipherException) {
        keepPlain(e)
    } catch (e: IOException) {
        keepPlain(e)
    } catch (e: SQLException) {
        keepPlain(e)
    }

    private fun keepPlain(cause: Exception): ByteArray? {
        Log.w("EncryptedDatabase", "Saved stops stay unencrypted until the next start", cause)
        return null
    }

    private val keyFile get() = AtomicFile(File(context.noBackupFilesDir, "leave-now.key"))

    private fun storedKey(): ByteArray = cipher.decrypt(keyFile.readFully())

    private fun storeNewKey(): ByteArray {
        val key = ByteArray(KEY_BYTES).also(SecureRandom()::nextBytes)
        val encryptedKey = cipher.encrypt(key)
        val file = keyFile
        val output = file.startWrite()
        try {
            output.write(encryptedKey)
            file.finishWrite(output)
        } catch (e: IOException) {
            file.failWrite(output)
            throw e
        }
        return key
    }

    private inline fun orLocked(key: () -> ByteArray): ByteArray = try {
        key()
    } catch (e: StorageCipherException) {
        throw DatabaseLockedException(e)
    } catch (e: IOException) {
        throw DatabaseLockedException(e)
    }

    private companion object {
        const val KEY_BYTES = 32
    }
}
