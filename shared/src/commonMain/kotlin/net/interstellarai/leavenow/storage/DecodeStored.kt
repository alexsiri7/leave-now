package net.interstellarai.leavenow.storage

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

private val json = Json { ignoreUnknownKeys = true }

/** @throws StorageException without what went wrong, because that quotes the text, and the exception may be logged. */
fun <T> decodeStored(deserializer: DeserializationStrategy<T>, text: String): T = try {
    json.decodeFromString(deserializer, text)
} catch (_: SerializationException) {
    throw StorageException(Exception("What is stored makes no sense"))
}
