package net.interstellarai.leavenow.storage

/** The phone could not encrypt or decrypt stored data. */
class StorageCipherException(cause: Exception) : Exception(cause)
