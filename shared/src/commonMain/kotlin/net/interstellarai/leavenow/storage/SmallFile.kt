package net.interstellarai.leavenow.storage

/**
 * Holds at most one text, which only this phone can read. For small ones: it is read and written at once. Both may
 * throw a [StorageException].
 */
interface SmallFile {
    /** Null when nothing is stored. */
    fun read(): String?

    fun write(text: String)
}
