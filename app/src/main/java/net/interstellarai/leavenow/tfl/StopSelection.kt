package net.interstellarai.leavenow.tfl

import kotlinx.serialization.Serializable

/** A stop or station whose ID TfL's live departures accept, for one of its modes. */
data class StopOption(
    val naptanId: String,
    val stopName: String,
    val latitude: Double,
    val longitude: Double,
    val mode: TransportMode,
    /** Tells the bus stops of a group apart; null for stations. */
    val direction: String?,
)

@Serializable
internal data class StopPoint(
    val id: String,
    val commonName: String,
    val lat: Double,
    val lon: Double,
    val modes: List<String> = emptyList(),
    val stopLetter: String? = null,
    val additionalProperties: List<AdditionalProperty> = emptyList(),
    val children: List<StopPoint> = emptyList(),
)

@Serializable
internal data class AdditionalProperty(val key: String, val value: String = "")

/** TfL may answer with a parent of [requestedId], so only what is under that ID counts. */
internal fun StopPoint.optionsFor(requestedId: String): List<StopOption> =
    find(requestedId)?.selfAndDescendants().orEmpty().flatMap { it.options() }

private fun StopPoint.find(wantedId: String): StopPoint? =
    if (id == wantedId) this else children.firstNotNullOfOrNull { it.find(wantedId) }

private fun StopPoint.selfAndDescendants(): List<StopPoint> =
    listOf(this) + children.flatMap { it.selfAndDescendants() }

private fun StopPoint.options(): List<StopOption> {
    // By ID, not stopType: TfL labels some working bus stops NaptanRailAccessArea.
    val isStation = id.startsWith("940G") || id.startsWith("910G")
    val isBusStop = busStopId.matches(id)
    return TransportMode.entries
        .filter { it.tflId in modes && if (it == TransportMode.BUS) isBusStop else isStation }
        .map { StopOption(id, commonName, lat, lon, it, if (it == TransportMode.BUS) direction() else null) }
}

/**
 * A three-digit area code (490 is London), not followed by the G of a group.
 * 910 and 940 are not areas: they hold rail and Tube stations and platforms.
 */
private val busStopId = Regex("(?!910|940)\\d{3}[^G].*")

private fun StopPoint.direction(): String {
    // An unlettered stop can hold an arrow such as "->N" instead, which is not on the street.
    val letter = stopLetter?.takeUnless { it.startsWith("->") }?.let { "Stop $it" }
    val towards = property("Towards")?.let { "towards $it" }
    // Neighbouring stops can share a compass point, so on its own it does not tell them apart.
    val stopId = if (letter == null && towards == null) "ID $id" else null
    return listOfNotNull(letter, towards ?: compassHeadings[property("CompassPoint")], stopId).joinToString()
}

private fun StopPoint.property(key: String): String? =
    additionalProperties.firstOrNull { it.key == key }?.value?.ifBlank { null }

private val compassHeadings = mapOf(
    "N" to "northbound",
    "NE" to "north-eastbound",
    "E" to "eastbound",
    "SE" to "south-eastbound",
    "S" to "southbound",
    "SW" to "south-westbound",
    "W" to "westbound",
    "NW" to "north-westbound",
)
