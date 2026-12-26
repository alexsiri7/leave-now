package net.interstellarai.leavenow.tfl

import kotlinx.serialization.Serializable

/** A line as its badge names it. [id] is null when TfL gives none, so that its status cannot be asked for. */
data class Line(val mode: TransportMode, val name: String, val id: String?)

/** Something other than good service on a line, in TfL's words. */
data class Disruption(val status: String, val reason: String?)

sealed interface LineStatus {
    /** Good service when [disruptions] is empty. */
    data class Reported(val disruptions: List<Disruption>) : LineStatus
    data object Unavailable : LineStatus
}

/** Null while it has not been read yet. */
internal fun Line.statusIn(statuses: Map<String, LineStatus>): LineStatus? =
    if (id == null) LineStatus.Unavailable else statuses[id]

private const val GOOD_SERVICE = 10

@Serializable
internal data class LineWithStatuses(val id: String, val lineStatuses: List<Status> = emptyList()) {
    @Serializable
    data class Status(val statusSeverity: Int, val statusSeverityDescription: String, val reason: String? = null)

    /** Empty for good service. Null when TfL gives the line no status at all. */
    fun toDisruptions(): List<Disruption>? = lineStatuses.ifEmpty { return null }
        .filter { it.statusSeverity != GOOD_SERVICE }
        .map { Disruption(it.statusSeverityDescription, it.reason?.trim()?.ifEmpty { null }) }
        .distinct()
}
