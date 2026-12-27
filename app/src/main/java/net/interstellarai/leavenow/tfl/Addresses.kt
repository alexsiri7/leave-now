package net.interstellarai.leavenow.tfl

import net.interstellarai.leavenow.location.Coordinates

/** A place that TfL knows by an address, a postcode or a name. */
data class AddressResult(
    /** TfL's wording, such as `96 EUSTON ROAD, Camden Town (London)` or `City of Westminster, Buckingham Palace`. */
    val name: String,
    val coordinates: Coordinates,
    /** Set when it is a stop or station, by an ID that a stop search also uses. */
    val stopId: String?,
)

/** Misspelt places scored 810 or more, a place with extra words 685, and text that names no place at most 495. */
private const val MIN_MATCH_QUALITY = 500

/** The places that the start of the journey could be, best first. */
internal fun DisambiguationResult.toAddresses(): List<AddressResult> =
    fromLocationDisambiguation?.disambiguationOptions.orEmpty()
        .filter { it.matchQuality >= MIN_MATCH_QUALITY }
        .mapNotNull { (_, place) -> addressOrNull(place.commonName, place.coordinates, place.naptanId) }

/** The place that TfL took the start of the journey for. */
internal fun ItineraryResult.toAddresses(): List<AddressResult> {
    val start = journeys.firstOrNull()?.legs?.firstOrNull()?.departurePoint
    return listOfNotNull(start?.let { addressOrNull(it.commonName, it.coordinates, it.naptanId) })
}

/** TfL calls a place `, ` when it knows only the start of a postcode. */
private fun addressOrNull(name: String, coordinates: Coordinates?, stopId: String?) =
    if (coordinates == null || name.none(Char::isLetterOrDigit)) null else AddressResult(name, coordinates, stopId)

internal val postcode = Regex("\\b[A-Z]{1,2}\\d[A-Z\\d]?\\s*\\d[A-Z]{2}\\b", RegexOption.IGNORE_CASE)
internal val houseNumber = Regex("\\b\\d+[A-Z]?\\b", RegexOption.IGNORE_CASE)
