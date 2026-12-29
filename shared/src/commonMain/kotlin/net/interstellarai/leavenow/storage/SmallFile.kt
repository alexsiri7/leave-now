package net.interstellarai.leavenow.storage

/**
 * Holds at most one text, which only this phone can read. For small ones: it is read and written at once. All but
 * [exists] may throw a [StorageException].
 */
interface SmallFile {
    fun exists(): Boolean

    /** Null when nothing is stored. */
    fun read(): String?

    fun write(text: String)

    fun delete()
}
