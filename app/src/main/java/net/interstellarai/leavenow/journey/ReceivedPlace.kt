package net.interstellarai.leavenow.journey

import android.content.Intent
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.toQuery
import java.net.URLDecoder

/** A place from another app, which can hold anything. Do not log it. */
sealed interface ReceivedPlace {
    /** To search for. */
    data class Text(val text: String) : ReceivedPlace

    data class Position(val name: String, val coordinates: Coordinates) : ReceivedPlace
}

/** Null when this opens the app for anything else. */
internal fun Intent.receivedPlace(): ReceivedPlace? = when (action) {
    Intent.ACTION_VIEW -> dataString?.let(::receivedLocation)
    Intent.ACTION_PROCESS_TEXT -> getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.let { receivedText(it.toString()) }
    else -> null
}

/** The longest text that is searched for. */
private const val MAX_RECEIVED_LENGTH = 200

/** Null when nothing is left. */
internal fun receivedText(text: String): ReceivedPlace.Text? =
    text.toOneLine().ifEmpty { null }?.let(ReceivedPlace::Text)

private fun String.toOneLine() = trim().take(MAX_RECEIVED_LENGTH).lines()
    .map { line -> line.replace(unprintable, " ").trim(' ', ',') }
    .filter(String::isNotEmpty)
    .joinToString()

private val unprintable = Regex("[\\p{Cc}\\p{Cs}\\p{Z}]+")

/** Null when [uri] names no place. */
internal fun receivedLocation(uri: String): ReceivedPlace? {
    if (!uri.startsWith("geo:", ignoreCase = true)) return null
    val path = uri.drop("geo:".length).substringBefore('?')
    val query = uri.substringAfter('?', "").split('&').find { it.startsWith("q=") }?.drop(2)?.decoded().orEmpty()
    val pin = positionWithLabel.matchEntire(query.trim())
    val label = receivedText(if (pin == null) query else pin.groupValues[3])?.text
    val position = pin?.let { position(it.groupValues[1], it.groupValues[2]) }
        ?: path.substringBefore(';').split(',').takeIf { it.size >= 2 }?.let { (lat, lon) -> position(lat, lon) }
    return when {
        position != null -> ReceivedPlace.Position(label ?: position.toQuery().replace(",", ", "), position)
        label != null -> ReceivedPlace.Text(label)
        else -> null
    }
}

private val positionWithLabel =
    Regex("([-+]?[0-9.]+)\\s*,\\s*([-+]?[0-9.]+)\\s*(?:\\((.*)\\))?", RegexOption.DOT_MATCHES_ALL)

/** Null for 0,0, which stands for no position. */
private fun position(latitude: String, longitude: String): Coordinates? {
    val lat = latitude.toDoubleOrNull()?.takeIf { it in -90.0..90.0 } ?: return null
    val lon = longitude.toDoubleOrNull()?.takeIf { it in -180.0..180.0 } ?: return null
    return if (lat == 0.0 && lon == 0.0) null else Coordinates(lat, lon)
}

private fun String.decoded() = try {
    URLDecoder.decode(this, Charsets.UTF_8.name())
} catch (_: IllegalArgumentException) {
    // Some apps do not encode it.
    this
}
