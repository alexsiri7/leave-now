package net.interstellarai.leavenow.tfl

import kotlinx.serialization.Serializable
import net.interstellarai.leavenow.location.Coordinates
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.time.Instant
import kotlin.time.toKotlinInstant

data class Journey(val startsAt: Instant, val arrivesAt: Instant, val legs: List<JourneyLeg>)

sealed interface JourneyLeg {
    /** TfL's wording, such as `Walk to Russell Square Station`. */
    val summary: String

    /** [metres] are along the street. */
    data class Walk(override val summary: String, val metres: Double) : JourneyLeg

    data class Ride(
        override val summary: String,
        val departsAt: Instant,
        /** From the timetable. Null when TfL gives none. */
        val scheduledDeparture: Instant?,
        val arrivesAt: Instant,
        val from: Stop,
        val to: Stop,
        /** Null when TfL names none. */
        val line: Line?,
        /** Null when the app cannot look up its live departures, such as for a mode it does not cover. */
        val service: Service?,
    ) : JourneyLeg

    data class Line(val mode: TransportMode, val name: String)

    data class Service(
        val mode: TransportMode,
        val lineId: String,
        /** TfL's word for it, `Inbound` or `Outbound`. Null when TfL gives none. */
        val direction: String?,
    )
}

/** TfL can know one station by several IDs, so two that share an ID or a name are the same place. */
data class Stop(
    /** The one that live departures accept comes first. Empty when TfL gives none. */
    val ids: List<String>,
    val name: String,
    /** Only for the ends of a leg. Null when TfL gives none. */
    val coordinates: Coordinates? = null,
) {
    fun isSamePlaceAs(other: Stop) = name == other.name || ids.any { it in other.ids }
}

/** The stops that some trains of a line call at, in order. */
data class LineRoute(val name: String, val stops: List<Stop>)

/** A place that TfL's planner accepts, when given [query]. */
data class PlaceMatch(val name: String, val query: String)

sealed interface JourneyAnswer {
    data class Planned(val journeys: List<Journey>) : JourneyAnswer

    /** Null for an end that TfL understood. Empty when it knows no such place. */
    data class Ambiguous(val from: List<PlaceMatch>?, val to: List<PlaceMatch>?) : JourneyAnswer

    data object None : JourneyAnswer
}

@Serializable
internal data class ItineraryResult(val journeys: List<PlannedJourney>)

@Serializable
internal data class PlannedJourney(
    val startDateTime: String,
    val arrivalDateTime: String,
    val legs: List<PlannedLeg>,
) {
    fun toJourney() = Journey(londonTime(startDateTime), londonTime(arrivalDateTime), legs.map { it.toJourneyLeg() })
}

@Serializable
internal data class PlannedLeg(
    val mode: Identifier,
    val instruction: Instruction,
    val departureTime: String,
    val arrivalTime: String,
    val scheduledDepartureTime: String? = null,
    val departurePoint: LegPoint,
    val arrivalPoint: LegPoint,
    val routeOptions: List<RouteOption> = emptyList(),
    val distance: Double? = null,
) {
    @Serializable
    data class Identifier(val id: String, val name: String = "")

    @Serializable
    data class Instruction(val summary: String)

    @Serializable
    data class RouteOption(val lineIdentifier: Identifier? = null, val direction: String = "")

    @Serializable
    data class LegPoint(
        val commonName: String,
        val naptanId: String? = null,
        val individualStopId: String? = null,
        val lat: Double? = null,
        val lon: Double? = null,
    ) {
        fun toStop(mode: TransportMode?) = Stop(
            // For a bus, naptanId can be the group of stops. For a train, individualStopId is a platform.
            ids = when (mode) {
                TransportMode.BUS -> listOfNotNull(individualStopId)
                else -> listOfNotNull(naptanId, individualStopId?.let(::stationOfPlatform)).distinct()
            },
            name = stationName(commonName),
            coordinates = if (lat != null && lon != null) Coordinates(lat, lon) else null,
        )
    }

    fun toJourneyLeg(): JourneyLeg {
        if (mode.id == "walking") return JourneyLeg.Walk(instruction.summary, checkNotNull(distance) { "No distance" })
        val covered = TransportMode.entries.find { it.tflId == mode.id }
        val from = departurePoint.toStop(covered)
        val route = routeOptions.firstOrNull()
        val line = route?.lineIdentifier
        return JourneyLeg.Ride(
            instruction.summary,
            londonTime(departureTime),
            scheduledDepartureTime?.let(::londonTime),
            londonTime(arrivalTime),
            from,
            to = arrivalPoint.toStop(covered),
            line = if (covered != null && line != null && line.name.isNotBlank()) {
                JourneyLeg.Line(covered, line.name)
            } else {
                null
            },
            service = if (covered != null && line != null && from.ids.isNotEmpty()) {
                JourneyLeg.Service(covered, line.id, route.direction.ifBlank { null })
            } else {
                null
            },
        )
    }
}

internal val london = ZoneId.of("Europe/London")

/** Journey times come without a zone, unlike every other time from TfL. */
private fun londonTime(time: String): Instant =
    LocalDateTime.parse(time).atZone(london).toInstant().toKotlinInstant()

private val platformId = Regex("(9[14]0)0(.*?)\\d?")

/** `9400ZZLUKSX2` is a platform of `940GZZLUKSX`. */
private fun stationOfPlatform(id: String) =
    platformId.matchEntire(id)?.destructured?.let { (area, station) -> "${area}G$station" }

@Serializable
internal data class DisambiguationResult(
    val fromLocationDisambiguation: Disambiguation? = null,
    val toLocationDisambiguation: Disambiguation? = null,
) {
    @Serializable
    data class Disambiguation(val matchStatus: String, val disambiguationOptions: List<Option> = emptyList()) {
        fun matches() = if (matchStatus == "identified") {
            null
        } else {
            disambiguationOptions.map { PlaceMatch(it.place.commonName, it.parameterValue) }
        }
    }

    @Serializable
    data class Option(val parameterValue: String, val place: NamedPlace)

    @Serializable
    data class NamedPlace(val commonName: String)

    fun toAnswer() =
        JourneyAnswer.Ambiguous(fromLocationDisambiguation?.matches(), toLocationDisambiguation?.matches())
}

@Serializable
internal data class RouteSequence(
    val orderedLineRoutes: List<OrderedRoute>,
    val stopPointSequences: List<StopPointSequence>,
) {
    @Serializable
    data class OrderedRoute(val name: String, val naptanIds: List<String>)

    @Serializable
    data class StopPointSequence(val stopPoint: List<NamedStop>)

    @Serializable
    data class NamedStop(val id: String, val name: String)

    fun toRoutes(): List<LineRoute> {
        val names = stopPointSequences.flatMap { it.stopPoint }.associate { it.id to stationName(it.name) }
        return orderedLineRoutes.map { route ->
            LineRoute(route.name.trim(), route.naptanIds.map { Stop(listOf(it), names[it] ?: it) })
        }
    }
}
