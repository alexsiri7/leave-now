package net.interstellarai.leavenow.tfl

import kotlinx.serialization.Serializable
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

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
) {
    enum class Status { Expected, NoEstimate, Cancelled }
}

/** A row of Arrivals: bus, Tube and DLR. */
@Serializable
internal data class Prediction(
    val lineName: String,
    val expectedArrival: Instant,
    val naptanId: String = "",
    val vehicleId: String = "",
    val platformName: String = "",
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
        get() = destinationLabel(towards).takeUnless { it in NOT_A_DESTINATION } ?: destinationLabel(destinationName)

    /**
     * A Circle line train from Hammersmith passes Edgware Road eastbound, goes round the circle and ends there,
     * so that is already its destination when it first calls.
     */
    val endsHere
        get() = destinationNaptanId.isNotEmpty() && destinationNaptanId == naptanId &&
            !(naptanId == EDGWARE_ROAD_CIRCLE && platformName.startsWith("Eastbound"))
}

/** What `towards` can hold for the Tube in place of a destination. */
private val NOT_A_DESTINATION = setOf("Check Front of Train", "Out Of Service", "Circle Line")

private const val EDGWARE_ROAD_CIRCLE = "940GZZLUERC"

/** A row of ArrivalDepartures: Overground and Elizabeth line. */
@Serializable
internal data class ArrivalDeparture(
    val platformName: String = "",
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
private fun Prediction.toBusDeparture() =
    Departure(listOf(lineName), destinationLabel(destinationName), platforms = emptyList(), expectedArrival)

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
        )
    }
}

internal fun List<ArrivalDeparture>.toDepartures(lineName: String): List<Departure> = mapNotNull { row ->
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

private fun destinationLabel(name: String) = name.replace(stationSuffix, "").ifBlank { null }

private fun platformLabel(name: String) = name.takeUnless { it.isBlank() || it == "Platform Unknown" }
