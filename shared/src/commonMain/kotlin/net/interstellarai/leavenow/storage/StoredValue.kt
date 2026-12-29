package net.interstellarai.leavenow.storage

/** Holds at most one value, which only this phone can read. All but [exists] may throw a [StorageException]. */
interface StoredValue<T : Any> {
    fun exists(): Boolean

    /** Null when nothing is stored. */
    suspend fun read(): T?

    suspend fun write(value: T)

    suspend fun delete()
}
