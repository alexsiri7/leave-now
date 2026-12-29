package net.interstellarai.leavenow.stops

/** The database cannot be opened without its key. Nothing was deleted, so a later start may succeed. */
class DatabaseLockedException(cause: Exception) : RuntimeException(cause)
