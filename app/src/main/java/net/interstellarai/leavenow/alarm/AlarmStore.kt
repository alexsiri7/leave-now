package net.interstellarai.leavenow.alarm

import android.util.AtomicFile
import androidx.core.util.tryWrite
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import net.interstellarai.leavenow.storage.StorageCipher
import net.interstellarai.leavenow.storage.StorageCipherException
import java.io.File
import java.io.IOException

/** The alarm could not be read or stored. What was stored before is still there, so a later try may succeed. */
class AlarmStorageException(cause: Exception) : Exception(cause)

/** Holds at most one alarm, encrypted because its stop shows where the user lives. */
class AlarmStore(
    private val directory: () -> File,
    private val cipher: StorageCipher,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val file by lazy { AtomicFile(File(directory(), "alarm")) }

    fun exists(): Boolean = file.baseFile.exists()

    suspend fun read(): AlarmSession? = orStorageException {
        if (exists()) json.decodeFromString<AlarmSession>(cipher.decrypt(file.readFully()).decodeToString()) else null
    }

    suspend fun write(session: AlarmSession) = orStorageException {
        val encrypted = cipher.encrypt(json.encodeToString(session).encodeToByteArray())
        // AtomicFile only logs a failed sync or rename.
        file.tryWrite {
            it.write(encrypted)
            it.fd.sync()
        }
        if (!file.readFully().contentEquals(encrypted)) throw IOException("The alarm was not written")
    }

    suspend fun delete() = withContext(io) { file.delete() }

    private suspend fun <T> orStorageException(block: () -> T): T = withContext(io) {
        try {
            block()
        } catch (e: StorageCipherException) {
            throw AlarmStorageException(e)
        } catch (e: IOException) {
            throw AlarmStorageException(e)
        } catch (e: SerializationException) {
            throw AlarmStorageException(e)
        }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}
