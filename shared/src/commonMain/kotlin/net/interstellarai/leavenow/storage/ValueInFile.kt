package net.interstellarai.leavenow.storage

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

class ValueInFile<T : Any>(private val file: SmallFile, private val serializer: KSerializer<T>) : StoredValue<T> {
    override fun exists() = file.exists()

    override suspend fun read(): T? = file.read()?.let { decodeStored(serializer, it) }

    override suspend fun write(value: T) = file.write(Json.encodeToString(serializer, value))

    override suspend fun delete() = file.delete()
}
