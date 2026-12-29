package net.interstellarai.leavenow.tfl

import kotlinx.serialization.Serializable

@Serializable
internal data class StopPoint(
    val id: String,
    val lineModeGroups: List<LineModeGroup> = emptyList(),
    val lines: List<NamedLine> = emptyList(),
    val children: List<StopPoint> = emptyList(),
)

@Serializable
internal data class LineModeGroup(val modeName: String, val lineIdentifier: List<String> = emptyList())

@Serializable
internal data class NamedLine(val id: String, val name: String)

/** Names by line ID. Finds the stop by [requestedId], because TfL may answer with a parent of it. */
internal fun StopPoint.lineNamesFor(requestedId: String, mode: TransportMode): Map<String, String> {
    val stop = selfAndDescendants().find { it.id == requestedId } ?: return emptyMap()
    val names = stop.lines.associate { it.id to it.name }
    return stop.lineModeGroups.filter { it.modeName == mode.tflId }
        .flatMap { it.lineIdentifier }
        .associateWith { id -> names[id] ?: id.replaceFirstChar(Char::uppercase) }
}

/** Bounds how many nodes a hub answer may hold. The largest hubs seen hold about 50 stops. */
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

