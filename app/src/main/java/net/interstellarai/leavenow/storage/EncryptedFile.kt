package net.interstellarai.leavenow.storage

import android.util.AtomicFile
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/**
 * Holds at most one value, encrypted because the stop in it shows where the user lives. What was stored is lost if the
 * [name] or the place changes.
 */
class EncryptedFile<T : Any>(
    private val name: String,
    private val serializer: KSerializer<T>,
    private val directory: () -> File,
    private val cipher: StorageCipher,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : StoredValue<T> {
    private val file by lazy { AtomicFile(File(directory(), name)) }

    override fun exists(): Boolean = file.baseFile.exists()

    override suspend fun read(): T? = orStorageException {
        if (exists()) decodeStored(serializer, cipher.decrypt(file.readFully()).decodeToString()) else null
    }

    override suspend fun write(value: T) = orStorageException {
        file.writeDurably(cipher.encrypt(Json.encodeToString(serializer, value).encodeToByteArray()))
    }

    override suspend fun delete() = withContext(io) { file.delete() }

    private suspend fun <R> orStorageException(block: () -> R): R = withContext(io) {
        try {
            block()
        } catch (e: StorageCipherException) {
            throw StorageException(e)
        } catch (e: IOException) {
            throw StorageException(e)
        }
    }
}
