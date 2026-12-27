package net.interstellarai.leavenow.tfl

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import net.interstellarai.leavenow.location.Coordinates
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.time.Duration
import kotlin.time.Instant
import kotlin.time.toKotlinInstant

data class Journey(val startsAt: Instant, val arrivesAt: Instant, val legs: List<JourneyLeg>)

/** Where a leg goes. The [points] are only its two ends when TfL gives no path that can be read. */
data class LegPath(val points: List<Coordinates>, val isTfls: Boolean)

sealed interface JourneyLeg {
    /** TfL's wording, such as `Walk to Russell Square Station`. */
    val summary: String

    /** As TfL plans it. */
    val duration: Duration

    /** Null when TfL gives neither a path nor both ends. */
    val path: LegPath?

    /** [metres] are along the street. */
    data class Walk(
        override val summary: String,
        val metres: Double,
        override val duration: Duration,
        override val path: LegPath? = null,
    ) : JourneyLeg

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
        override val path: LegPath? = null,
    ) : JourneyLeg {
        override val duration get() = arrivesAt - departsAt
    }

    data class Service(
        val mode: TransportMode,
        val lineId: String,
        /** TfL's word for it, `Inbound` or `Outbound`. Null when TfL gives none. */
        val direction: String?,
    )
}

/** A walk along the streets, asked for [from] where the user was. */
data class StreetWalk(
    val from: Coordinates,
    val metres: Double,
    /** From the street nearest to [from]. Empty when TfL gives none that can be read. */
    val path: List<Coordinates>,
)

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

    /** Null unless it is a walk all the way, and TfL says how long. */
    fun toStreetWalk(from: Coordinates): StreetWalk? {
        if (legs.isEmpty() || legs.any { it.mode.id != WALKING }) return null
        val metres = legs.sumOf { it.distance ?: return null }
        val paths = legs.map { it.path?.toCoordinates().orEmpty() }
        return StreetWalk(from, metres, if (paths.any { it.isEmpty() }) emptyList() else paths.flatten())
    }
}

/** TfL's mode for a leg on foot. */
internal const val WALKING = "walking"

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
    val path: Path? = null,
) {
    @Serializable
    data class Identifier(val id: String, val name: String = "")

    @Serializable
    data class Instruction(val summary: String)

    /** [lineString] is itself JSON, a list of `[latitude, longitude]`. */
    @Serializable
    data class Path(val lineString: String? = null) {
        /** Empty when it cannot be read, or is no line. */
        fun toCoordinates(): List<Coordinates> {
            val points = try {
                tflJson.decodeFromString<List<List<Double>>>(lineString ?: return emptyList())
            } catch (_: SerializationException) {
                return emptyList()
            }
            if (points.size < 2 || points.any { it.size < 2 }) return emptyList()
            return points.map { (latitude, longitude) -> Coordinates(latitude, longitude) }
        }
    }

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
        val coordinates get() = if (lat != null && lon != null) Coordinates(lat, lon) else null

        fun toStop(mode: TransportMode?) = Stop(
            // For a bus, naptanId can be the group of stops. For a train, individualStopId is a platform.
            ids = when (mode) {
                TransportMode.BUS -> listOfNotNull(individualStopId)
                else -> listOfNotNull(naptanId, individualStopId?.let(::stationOfPlatform)).distinct()
            },
            name = stationName(commonName),
            coordinates = coordinates,
        )
    }

    private fun legPath(): LegPath? {
        val points = path?.toCoordinates().orEmpty()
        if (points.isNotEmpty()) return LegPath(points, isTfls = true)
        val ends = listOf(departurePoint.coordinates ?: return null, arrivalPoint.coordinates ?: return null)
        return LegPath(ends, isTfls = false)
    }

    fun toJourneyLeg(): JourneyLeg {
        val departsAt = londonTime(departureTime)
        val arrivesAt = londonTime(arrivalTime)
        if (mode.id == WALKING) {
            val metres = checkNotNull(distance) { "No distance" }
            return JourneyLeg.Walk(instruction.summary, metres, arrivesAt - departsAt, legPath())
        }
        val covered = TransportMode.entries.find { it.tflId == mode.id }
        val from = departurePoint.toStop(covered)
        val route = routeOptions.firstOrNull()
        val line = route?.lineIdentifier
        return JourneyLeg.Ride(
            instruction.summary,
            departsAt,
            scheduledDepartureTime?.let(::londonTime),
            arrivesAt,
            from,
            to = arrivalPoint.toStop(covered),
            line = if (covered != null && line != null && line.name.isNotBlank()) {
                Line(covered, line.name, line.id)
            } else {
                null
            },
            service = if (covered != null && line != null && from.ids.isNotEmpty()) {
                JourneyLeg.Service(covered, line.id, route.direction.ifBlank { null })
            } else {
                null
            },
            path = legPath(),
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
    data class Option(
        val parameterValue: String,
        val place: NamedPlace,
        /** Up to 1000. */
        val matchQuality: Int = 0,
    )

    @Serializable
    data class NamedPlace(
        val commonName: String,
        val naptanId: String? = null,
        val lat: Double? = null,
        val lon: Double? = null,
    ) {
        val coordinates get() = if (lat != null && lon != null) Coordinates(lat, lon) else null
    }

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
