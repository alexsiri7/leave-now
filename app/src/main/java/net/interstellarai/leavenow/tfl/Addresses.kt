package net.interstellarai.leavenow.tfl

import net.interstellarai.leavenow.location.Coordinates

/** A place that TfL knows by an address, a postcode or a name. */
data class AddressResult(
    /** TfL's wording, such as `96 EUSTON ROAD, Camden Town (London)` or `City of Westminster, Buckingham Palace`. */
    val name: String,
    val coordinates: Coordinates,
    /** TfL's ID for it as a stop or station. Null when TfL gives none. */
    val stopId: String?,
)

/** Misspelt places scored 810 or more, a place with extra words 685, and text that names no place at most 495. */
private const val MIN_MATCH_QUALITY = 500

/** The places that the start of the journey could be, best first. */
internal fun DisambiguationResult.toAddresses(): List<AddressResult> =
    fromLocationDisambiguation?.disambiguationOptions.orEmpty()
        .filter { it.matchQuality >= MIN_MATCH_QUALITY }
        .mapNotNull { it.place.toAddressOrNull() }

/** The place that TfL took the start of the journey for. */
internal fun ItineraryResult.toAddresses(): List<AddressResult> =
    listOfNotNull(journeys.firstOrNull()?.legs?.firstOrNull()?.departurePoint?.toAddressOrNull())

/** TfL calls a place `, ` when it does not know a postcode, or knows only its start. */
private fun PlannedLeg.LegPoint.toAddressOrNull(): AddressResult? {
    val coordinates = coordinates
    if (coordinates == null || commonName.none(Char::isLetterOrDigit)) return null
    return AddressResult(commonName, coordinates, stopId)
}

internal val postcode = Regex("\\b[A-Z]{1,2}\\d[A-Z\\d]?\\s*\\d[A-Z]{2}\\b", RegexOption.IGNORE_CASE)

internal fun isSamePostcode(one: String, other: String) =
    one.filterNot(Char::isWhitespace).equals(other.filterNot(Char::isWhitespace), ignoreCase = true)

private val number = Regex("\\b\\d+[A-Z]?\\b", RegexOption.IGNORE_CASE)

/** Also the first of a range, such as `96-98 Euston Road`. */
private val numberBeforeName =
    Regex("${number.pattern}(?=(\\s*[-–]\\s*${number.pattern})?\\s+\\w*[A-Z])", RegexOption.IGNORE_CASE)

/** Those that can be the house's. A flat's usually has no name after it, as in `Flat 2, 96 Euston Road`. */
internal fun houseNumbers(address: String): List<MatchResult> =
    numberBeforeName.findAll(address).toList().ifEmpty { number.findAll(address).toList() }

internal fun AddressResult.hasAnyNumberOf(numbers: List<MatchResult>) =
    number.findAll(name).any { inName -> numbers.any { it.value.equals(inName.value, ignoreCase = true) } }
