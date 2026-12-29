package net.interstellarai.leavenow.tfl

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@Serializable
data class Departure(
    /** More than one when TfL lists the same train under several lines. */
    val lines: List<String>,
    /** Null when TfL does not know it. */
    val destination: String?,
    /** More than one when TfL lists the same train on several platforms; empty when TfL gives none. */
    val platforms: List<String>,
    /** The expected time, or the scheduled one unless [status] is [Status.Expected]. */
    val time: Instant,
    val status: Status = Status.Expected,
    /** Null when TfL does not tell this vehicle from others. Tube trains on other lines can share it. */
    val vehicleId: String? = null,
    /** TfL's word for it, such as `inbound`. Only bus, Tube and DLR have one, and not always. */
    val direction: String? = null,
    /** When it is timetabled to leave, which stays fixed while [time] moves. Overground and Elizabeth line only. */
    val scheduledTime: Instant? = null,
    /** Null for a bus, and when TfL does not know it. Left out of a stored alarm, which does not need it. */
    @Transient val destinationNaptanId: String? = null,
    /** TfL's IDs for [lines], such as `hammersmith-city`. Left out of a stored alarm, which does not need them. */
    @Transient val lineIds: List<String> = emptyList(),
) {
    enum class Status { Expected, NoEstimate, Cancelled }
}

/** [Departure.lines] with their IDs, or without when TfL left one out, as nothing then tells whose is missing. */
internal fun Departure.linesOf(mode: TransportMode): List<Line> =
    if (lines.size == lineIds.size) {
        lines.zip(lineIds) { name, id -> Line(mode, name, id) }
    } else {
        lines.map { Line(mode, it, id = null) }
    }

/** A row of Arrivals: bus, Tube and DLR. */
@Serializable
internal data class Prediction(
    val lineName: String,
    val expectedArrival: Instant,
    val lineId: String = "",
    val naptanId: String = "",
    val vehicleId: String = "",
    val platformName: String = "",
    val direction: String = "",
    val destinationNaptanId: String = "",
    val destinationName: String = "",
    /**
     * For the Tube, usually the destination with its route, such as `Morden via Bank`.
     * For a bus, where its stop's side of the road leads, which is often not where that bus goes.
     */
    val towards: String = "",
) {
    /** Null when TfL does not tell this vehicle from others. */
    val knownVehicle get() = vehicleId.takeUnless { it.isBlank() || it == "000" }
    val trainDestination
        get() = destinationLabel(towards).takeUnless { it in NOT_A_DESTINATION }
            ?: destinationLabel(destinationName).takeUnless { isDestinationHere }

    private val isDestinationHere get() = destinationNaptanId.isNotEmpty() && destinationNaptanId == naptanId

    val endsHere get() = isDestinationHere && !leavesAgain

    /**
     * For a train whose destination is this station. Near the end of its journey, [towards] can already name
     * the next one while the destination is still that of the old.
     */
    private val leavesAgain
        get() = when {
            // A Circle line train from Hammersmith passes here eastbound, goes round the circle and ends here,
            // so this is already its destination when it first calls.
            naptanId == EDGWARE_ROAD_CIRCLE && platformName.startsWith("Eastbound") -> true
            // Elsewhere a Circle line train ends its circle at Edgware Road, so it is leaving to start one.
            towards == CIRCLE_LINE -> naptanId != EDGWARE_ROAD_CIRCLE
            towards.isBlank() || towards in NOT_A_DESTINATION -> false
            else -> !towardsNamesDestination
        }

    /**
     * By the first word, because TfL spells one place in two ways: `Heathrow T4` and `Heathrow Terminal 4`,
     * `Battersea via CX` and `Battersea Power Station`, `Olympia` and `Kensington (Olympia)`.
     */
    private val towardsNamesDestination get() = towards.substringBefore(' ') in destinationName
}

private const val CIRCLE_LINE = "Circle Line"

/** When TfL expects a vehicle at one of its next stops. */
data class VehicleCall(val stopId: String, val lineId: String, val expectedAt: Instant)

/** What `towards` can hold for the Tube in place of a destination. */
private val NOT_A_DESTINATION = setOf("Check Front of Train", "Out Of Service", CIRCLE_LINE)

private const val EDGWARE_ROAD_CIRCLE = "940GZZLUERC"

/** A row of ArrivalDepartures: Overground and Elizabeth line. */
@Serializable
internal data class ArrivalDeparture(
    val platformName: String = "",
    val destinationNaptanId: String = "",
    val destinationName: String = "",
    /** Absent for a train that ends here. */
    val scheduledTimeOfDeparture: Instant? = null,
    val estimatedTimeOfDeparture: Instant? = null,
    val departureStatus: String = "",
)

internal fun List<Prediction>.toDepartures(mode: TransportMode): List<Departure> =
    sortedBy { it.expectedArrival }.run {
        if (mode == TransportMode.BUS) map { it.toBusDeparture() } else toTrainDepartures()
    }

/** Without a platform: for a bus TfL puts the stop's own letter there, the same on every row. */
private fun Prediction.toBusDeparture() = Departure(
    listOf(lineName),
    destinationLabel(destinationName),
    platforms = emptyList(),
    expectedArrival,
    vehicleId = knownVehicle,
    direction = direction.ifBlank { null },
    lineIds = listOf(lineId).filter { it.isNotBlank() },
)

/** Takes them soonest first. */
private fun List<Prediction>.toTrainDepartures(): List<Departure> {
    val trains = mutableListOf<MutableList<Prediction>>()
    for (prediction in filterNot { it.endsHere }) {
        val train = trains.find { it.all(prediction::isSameTrainAs) }
        if (train == null) trains += mutableListOf(prediction) else train += prediction
    }
    return trains.map { train ->
        Departure(
            lines = train.map { it.lineName }.distinct(),
            destination = train.firstNotNullOfOrNull { it.trainDestination },
            platforms = train.mapNotNull { platformLabel(it.platformName) }.distinct().sorted(),
            time = train.first().expectedArrival,
            vehicleId = train.firstNotNullOfOrNull { it.knownVehicle },
            direction = train.firstNotNullOfOrNull { it.direction.ifBlank { null } },
            destinationNaptanId = train.map { it.destinationNaptanId }
                .firstOrNull { it.isNotBlank() && it != train.first().naptanId },
            lineIds = train.map { it.lineId }.filter { it.isNotBlank() }.distinct(),
        )
    }
}

internal fun List<ArrivalDeparture>.toDepartures(lineId: String, lineName: String) = mapNotNull { row ->
    val scheduled = row.scheduledTimeOfDeparture ?: return@mapNotNull null
    // In TfL's published schema, but not seen in a live answer.
    if (row.departureStatus == "NotStoppingAtStation") return@mapNotNull null
    val estimate = row.estimatedTimeOfDeparture
    val (time, status) = when {
        row.departureStatus == "Cancelled" -> scheduled to Departure.Status.Cancelled
        estimate == null -> scheduled to Departure.Status.NoEstimate
        else -> estimate to Departure.Status.Expected
    }
    Departure(
        listOf(lineName),
        destinationLabel(row.destinationName),
        listOfNotNull(platformLabel(row.platformName)),
        time,
        status,
        scheduledTime = scheduled,
        destinationNaptanId = row.destinationNaptanId.ifBlank { null },
        lineIds = listOf(lineId),
    )
}

/** Predictions for one train on several platforms, or under several lines, were seen up to 2 seconds apart. */
private val SAME_TRAIN_WITHIN = 5.seconds

private fun Prediction.isSameTrainAs(other: Prediction): Boolean {
    if ((expectedArrival - other.expectedArrival).absoluteValue > SAME_TRAIN_WITHIN) return false
    val samePlatform = platformName == other.platformName
    return if (lineName == other.lineName) {
        val vehiclesDiffer = knownVehicle != null && other.knownVehicle != null && knownVehicle != other.knownVehicle
        !samePlatform && trainDestination == other.trainDestination && !vehiclesDiffer
    } else {
        samePlatform && knownVehicle != null && knownVehicle == other.knownVehicle
    }
}

private val stationSuffix = Regex(" (Underground|DLR|Rail) Station$")

internal fun stationName(name: String) = name.replace(stationSuffix, "")

private fun destinationLabel(name: String) = stationName(name).ifBlank { null }

private fun platformLabel(name: String) = name.takeUnless { it.isBlank() || it == "Platform Unknown" }
