package net.interstellarai.leavenow.tfl

import net.interstellarai.leavenow.location.Coordinates

/** A place that TfL knows by an address, a postcode or a name. */
data class AddressResult(
    /** Without its [locality], such as `96 EUSTON ROAD` or `Buckingham Palace`. */
    val name: String,
    /** TfL's borough or district for it, such as `Camden Town (London)`. Null when TfL gives none. */
    val locality: String?,
    val kind: Kind,
    val coordinates: Coordinates,
    /** Whether it is where the full postcode in the searched text is. False too when nothing could check that. */
    val isAtPostcode: Boolean = false,
) {
    sealed interface Kind {
        /** [icsCode] as in [StopSearchResult]. TfL does not always name the [service], which is then empty. */
        data class Stop(val icsCode: String, val service: StopService) : Kind {
            /** Whether the trains that call here call at [stop] too. If TfL names none, [stop] must be a station. */
            fun isServedLike(stop: StopSearchResult): Boolean {
                val (modes, hasNationalRail) = service
                if (modes.isEmpty() && !hasNationalRail) return stop.service.isStation
                // A stop search leaves National Rail out for some Overground stations.
                val mayHaveNationalRail =
                    stop.service.hasNationalRail || TransportMode.OVERGROUND in stop.service.modes
                return stop.service.modes.containsAll(modes - TransportMode.BUS) &&
                    (mayHaveNationalRail || !hasNationalRail)
            }
        }
        data object Postcode : Kind
        data object Address : Kind
        data object Street : Kind
        data object Place : Kind
    }

    /** Not for a station and a bus stop beside it, to which TfL gives the same code. */
    fun isSamePlaceAs(stop: StopSearchResult) =
        kind is Kind.Stop && kind.icsCode == stop.icsCode && kind.isServedLike(stop)
}

/** Misspelt places scored 810 or more, a place with extra words 685, and text that names no place at most 495. */
private const val MIN_MATCH_QUALITY = 500

/** The places that the start of the journey could be, best first. */
internal fun DisambiguationResult.toAddresses(): List<AddressResult> =
    fromLocationDisambiguation?.disambiguationOptions.orEmpty()
        .filter { it.matchQuality >= MIN_MATCH_QUALITY }
        .mapNotNull { it.place.toAddressOrNull(isUnderstood = false) }

/** The place that TfL took the start of the journey for. */
internal fun ItineraryResult.toAddresses(): List<AddressResult> =
    listOfNotNull(journeys.firstOrNull()?.legs?.firstOrNull()?.departurePoint?.toAddressOrNull(isUnderstood = true))

/** TfL calls a place `, ` when it does not know a postcode, or knows only its start. */
private fun PlannedLeg.LegPoint.toAddressOrNull(isUnderstood: Boolean): AddressResult? {
    val coordinates = coordinates
    if (coordinates == null || commonName.none(Char::isLetterOrDigit)) return null
    val (name, locality) = nameAndLocality(isUnderstood)
    return AddressResult(name, locality, kindOf(name), coordinates)
}

/** The locality comes first, except in `96 EUSTON ROAD, Camden Town (London)` for a text that TfL understood. */
private fun PlannedLeg.LegPoint.nameAndLocality(isUnderstood: Boolean): Pair<String, String?> {
    if (SEPARATOR !in commonName) return commonName to null
    val first = commonName.substringBefore(SEPARATOR)
    val second = commonName.substringAfter(SEPARATOR)
    return if (isUnderstood && first.none(Char::isLowerCase)) first to second else second to first
}

private const val SEPARATOR = ", "

/** TfL writes streets in capitals, and names of places not. */
private fun PlannedLeg.LegPoint.kindOf(name: String): AddressResult.Kind = when {
    icsCode != null && icsCode != NO_STOP ->
        AddressResult.Kind.Stop(icsCode, modes.toStopService())
    postcode.matches(name) -> AddressResult.Kind.Postcode
    placeType == "PointOfInterest" || name.any(Char::isLowerCase) -> AddressResult.Kind.Place
    name.first().isDigit() -> AddressResult.Kind.Address
    else -> AddressResult.Kind.Street
}

/** TfL's `icsCode` for an understood place that is no stop. */
private const val NO_STOP = "99999997"

internal val postcode = Regex("\\b[A-Z]{1,2}\\d[A-Z\\d]?\\s*\\d[A-Z]{2}\\b", RegexOption.IGNORE_CASE)

internal fun isSamePostcode(one: String, other: String) =
    one.filterNot(Char::isWhitespace).equals(other.filterNot(Char::isWhitespace), ignoreCase = true)

private val number = Regex("\\b\\d+[A-Z]?\\b", RegexOption.IGNORE_CASE)

/** Also the others of a range, such as `96-98 Euston Road` or, once cleaned for the path, `96/98 Euston Road`. */
private val numberBeforeName =
    Regex("${number.pattern}(?=([\\s\\-–&]+${number.pattern})*\\s+\\w*[A-Z])", RegexOption.IGNORE_CASE)

private val numberedFlat = Regex(
    ",?\\s*\\b(flat|apartment|apt|unit|room|suite|studio|block|floor|level)s?\\.?\\s+" +
        "${number.pattern}([-–]${number.pattern})?",
    RegexOption.IGNORE_CASE,
)

/** Keeps a flat's number that can only be the house's, as in `Top Flat 96 Euston Road`. */
internal fun withoutFlat(address: String): String {
    val rest = address.replace(numberedFlat, "")
    val hasOnlyFlatNumbers = !number.containsMatchIn(rest)
    return if (hasOnlyFlatNumbers && numberBeforeName.containsMatchIn(address)) address else rest
}

/** Those that can be the house's, for an [address] without its flat. */
internal fun houseNumbers(address: String): List<MatchResult> =
    numberBeforeName.findAll(address).toList().ifEmpty { number.findAll(address).toList() }

internal fun AddressResult.hasAnyNumberOf(numbers: List<MatchResult>) =
    number.findAll(name).any { inName -> numbers.any { it.value.equals(inName.value, ignoreCase = true) } }
