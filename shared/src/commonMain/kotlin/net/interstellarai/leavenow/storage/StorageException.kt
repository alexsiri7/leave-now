package net.interstellarai.leavenow.storage

/** The value could not be read or stored. What was stored before is still there, so a later try may succeed. */
class StorageException(cause: Exception) : Exception(cause)
