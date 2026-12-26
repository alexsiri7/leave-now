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
    val indicator: String? = null,
    val additionalProperties: List<AdditionalProperty> = emptyList(),
    val lineModeGroups: List<LineModeGroup> = emptyList(),
    val lines: List<NamedLine> = emptyList(),
    val children: List<StopPoint> = emptyList(),
)

@Serializable
internal data class LineModeGroup(val modeName: String, val lineIdentifier: List<String> = emptyList())

@Serializable
internal data class NamedLine(val id: String, val name: String)

@Serializable
internal data class AdditionalProperty(val key: String, val value: String = "")

/** TfL may answer with a parent of [requestedId], so only what is under that ID counts. */
internal fun StopPoint.optionsFor(requestedId: String): List<StopOption> {
    val stops = selfAndDescendants()
    val busStops = stops.filter { it.isBusStop }
    return stops.find { it.id == requestedId }?.selfAndDescendants().orEmpty().flatMap { it.options(busStops) }
}

/** Names by line ID. Finds the stop by [requestedId], for the same reason as [optionsFor]. */
internal fun StopPoint.lineNamesFor(requestedId: String, mode: TransportMode): Map<String, String> {
    val stop = selfAndDescendants().find { it.id == requestedId } ?: return emptyMap()
    val names = stop.lines.associate { it.id to it.name }
    return stop.lineModeGroups.filter { it.modeName == mode.tflId }
        .flatMap { it.lineIdentifier }
        .associateWith { id -> names[id] ?: id.replaceFirstChar(Char::uppercase) }
}

/** Naming compares every bus stop with every other. The largest hubs seen hold about 50 stops. */
private const val MAX_STOPS = 500

/** Parents before children, in TfL's order. */
private fun StopPoint.selfAndDescendants(): List<StopPoint> {
    val found = mutableListOf<StopPoint>()
    val pending = mutableListOf(this)
    while (pending.isNotEmpty()) {
        check(found.size < MAX_STOPS) { "More than $MAX_STOPS stops" }
        val stop = pending.removeAt(pending.lastIndex)
        found += stop
        pending += stop.children.asReversed()
    }
    return found
}

private fun StopPoint.options(busStops: List<StopPoint>): List<StopOption> {
    val isStation = id.startsWith("940G") || id.startsWith("910G")
    return TransportMode.entries
        .filter { it.tflId in modes && if (it == TransportMode.BUS) isBusStop else isStation }
        .map {
            StopOption(id, commonName, lat, lon, it, if (it == TransportMode.BUS) directionAmong(busStops) else null)
        }
}

/**
 * A three-digit area code (490 is London), not followed by the G of a group.
 * 910 and 940 are not areas: they hold rail and Tube stations and platforms.
 */
private val busStopId = Regex("(?!910|940)\\d{3}[^G].*")

/** By ID, not stopType: TfL labels some working bus stops NaptanRailAccessArea. */
private val StopPoint.isBusStop get() = TransportMode.BUS.tflId in modes && busStopId.matches(id)

/**
 * The shortest wording that no other stop of the same name in TfL's answer shares; the ID is the last resort.
 * TfL can return the two directions of a stop separately, so a stop without a letter always shows its heading.
 */
private fun StopPoint.directionAmong(busStops: List<StopPoint>): String {
    val sameName = busStops.filter { it.commonName == commonName && it.id != id }
    val wordings = listOf<StopPoint.() -> String>(
        { if (letter == null) fullWording else wording(letter, towards ?: heading) },
        { fullWording },
    )
    return wordings.firstOrNull { it().isNotEmpty() && sameName.none { other -> other.it() == it() } }?.invoke(this)
        ?: wording(fullWording.ifEmpty { null }, "ID $id")
}

private val StopPoint.fullWording get() = wording(letter, heading, towards)

private fun wording(vararg parts: String?) = listOfNotNull(*parts).joinToString()

/** `stopLetter` can also hold an arrow (`->N`, `>N`), a position (`before`) or a house number (`opp 155`). */
private val StopPoint.letter: String?
    get() = stopLetter
        ?.takeIf { it.matches(Regex("[A-Z0-9].*")) && indicator?.matches(Regex("(opp|o/s) .*")) != true }
        ?.let { "Stop $it" }

private val StopPoint.towards get() = property("Towards")?.let { "towards $it" }

private val StopPoint.heading get() = compassHeadings[property("CompassPoint")]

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
