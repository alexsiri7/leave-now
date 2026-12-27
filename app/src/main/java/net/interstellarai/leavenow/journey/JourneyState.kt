package net.interstellarai.leavenow.journey

import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.settings.Settings
import net.interstellarai.leavenow.stops.SavedStop
import net.interstellarai.leavenow.tfl.AddressResult
import net.interstellarai.leavenow.tfl.ChosenTime
import net.interstellarai.leavenow.tfl.Journey
import net.interstellarai.leavenow.tfl.StopSearchResult
import net.interstellarai.leavenow.tfl.TflFailure
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.util.Locale

data class JourneyState(
    val savedStops: List<SavedStop> = emptyList(),
    /** Null until read. */
    val settings: Settings? = null,
    /** Null while journey planning is closed. */
    val screen: Screen? = null,
) {
    /** In TfL's order. Empty until the settings are read. */
    fun options(results: Screen.Results): List<JourneyOption> = settings?.let { settings ->
        results.journeys.map { it.judgedWith(settings, savedStops, results.liveFor(it)?.loaded, results.plannedFor) }
    }.orEmpty()
}

enum class End { From, To }

sealed interface Place {
    data object CurrentLocation : Place

    data class Named(val name: String, val coordinates: Coordinates) : Place
}

/** When to travel, as the user enters it. [date] and [time] are London's, and count only with a [kind]. */
data class TimeForm(
    /** Null to leave now. */
    val kind: ChosenTime.Kind? = null,
    val date: String = "",
    val time: String = "",
) {
    /** Null to leave now, and when the [date] or the [time] cannot be read. */
    fun toChosenTime(): ChosenTime? {
        if (kind == null) return null
        return try {
            ChosenTime(kind, LocalDate.parse(date.trim(), enteredDate).atTime(LocalTime.parse(time.trim(), enteredTime)))
        } catch (_: DateTimeParseException) {
            null
        }
    }
}

internal val enteredDate = DateTimeFormatter.ofPattern("d/M/uuuu", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT)
private val enteredTime = DateTimeFormatter.ofPattern("H:mm", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT)

/** One search, of stops and of addresses. Each is null until TfL answers. */
data class PlaceSearch(
    private val stopsFound: Lookup<StopSearchResult>? = null,
    private val addressesFound: Lookup<AddressResult>? = null,
) {
    /** One of those that read the same and are beside each other, such as the bus stops of a station. */
    val stops: Lookup<StopSearchResult>? = if (stopsFound is Lookup.Found) {
        Lookup.Found(
            stopsFound.results.fold(emptyList()) { kept, stop ->
                if (kept.any { it.readsLike(stop) && it.isBeside(stop) }) kept else kept + stop
            },
        )
    } else {
        stopsFound
    }

    /** Without those that are the same place as a stop that TfL found. */
    val addresses: Lookup<AddressResult>? = if (stopsFound is Lookup.Found && addressesFound is Lookup.Found) {
        Lookup.Found(addressesFound.results.filterNot { address -> stopsFound.results.any(address::isSamePlaceAs) })
    } else {
        addressesFound
    }

    /** Whether only its position tells [stop] from another of the [stops]. */
    fun readsLikeAnother(stop: StopSearchResult) =
        stops is Lookup.Found && stops.results.count { it.readsLike(stop) } > 1
}

private fun StopSearchResult.readsLike(other: StopSearchResult) =
    name == other.name && service == other.service && towards == other.towards

private fun StopSearchResult.isBeside(other: StopSearchResult) = coordinates != null && other.coordinates != null &&
    coordinates.straightLineMetresTo(other.coordinates) <= BESIDE_METRES

/** Stops of one name at one station were up to 149 m apart, and those of different places 417 m or more. */
private const val BESIDE_METRES = 200.0

sealed interface Lookup<out T> {
    data class Found<T>(val results: List<T>) : Lookup<T>
    data class Failed(val failure: TflFailure) : Lookup<Nothing>
}

sealed interface Screen {
    /** Where back leads; null when back closes journey planning. */
    val parent: Screen?

    data class Endpoints(
        val from: Place? = null,
        val to: Place? = null,
        val time: TimeForm = TimeForm(),
        val status: Status = Status.Idle,
    ) : Screen {
        override val parent = null

        fun with(end: End, place: Place) = when (end) {
            End.From -> copy(from = place, status = Status.Idle)
            End.To -> copy(to = place, status = Status.Idle)
        }

        sealed interface Status {
            data object Idle : Status
            data object Planning : Status
            data object TimeUnreadable : Status
            data object TimePassed : Status
            data object LocationRefused : Status
            data object LocationUnavailable : Status
            data object NoJourney : Status
            data class Failed(val failure: TflFailure) : Status
        }
    }

    data class PickPlace(
        override val parent: Endpoints,
        val end: End,
        val query: String = "",
        /** Null until the user searches. */
        val search: PlaceSearch? = null,
    ) : Screen

    data class Results(
        override val parent: Endpoints,
        val journeys: List<Journey>,
        /** Null for now. The user may be changing the time in [parent] to plan again. */
        val plannedFor: ChosenTime? = null,
        /** Where the user was when it was planned. Null unless an end is [Place.CurrentLocation]. */
        val position: Coordinates? = null,
        /** The index of the one on the map. */
        val selected: Int = 0,
        val live: Map<BoardingStop, Live> = emptyMap(),
    ) : Screen {
        data class Live(
            /**
             * The last departures from TfL, kept while later requests fail. Null until the first.
             * Without the routes of some lines when [failure] is about those.
             */
            val loaded: LiveDepartures? = null,
            /** Why the latest request failed; null once one succeeds. */
            val failure: TflFailure? = null,
        ) {
            /** False while there may be an earlier departure that the app could not check. */
            val isComplete get() = loaded != null && failure == null
        }

        /** None for a chosen time, which live departures say nothing about. */
        val boardingStops: Set<BoardingStop>
            get() = if (plannedFor != null) emptySet() else journeys.mapNotNull { it.firstRide?.boardingStop }.toSet()

        fun liveFor(journey: Journey): Live? = live[journey.firstRide?.boardingStop]
    }
}
