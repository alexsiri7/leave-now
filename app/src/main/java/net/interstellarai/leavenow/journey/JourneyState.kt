package net.interstellarai.leavenow.journey

import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.settings.Settings
import net.interstellarai.leavenow.stops.FixedPlace
import net.interstellarai.leavenow.stops.SavedPlace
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
    val savedPlaces: List<SavedPlace>? = null,
    /** Whether the database that holds them could not be unlocked. */
    val savedPlacesLocked: Boolean = false,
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

    data class Named(
        val name: String,
        val coordinates: Coordinates,
        /** The ID of the [SavedPlace] that it is, if any. */
        val savedId: String? = null,
    ) : Place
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

internal fun SavedPlace.toPlace() = Place.Named(name, Coordinates(latitude, longitude), savedId = id)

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

    /** Whether TfL answered both, or failed to. */
    val isFinished get() = stops != null && addresses != null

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

    /** With each chosen end that is a saved place as it is in [places], or not chosen when it is not there. */
    fun withSaved(places: List<SavedPlace>): Screen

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

        override fun withSaved(places: List<SavedPlace>): Endpoints {
            fun Place?.updated() =
                if (this is Place.Named && savedId != null) places.find { it.id == savedId }?.toPlace() else this
            return copy(from = from.updated(), to = to.updated())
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

    /** One where the user can search for a stop or an address. */
    sealed interface Searching : Screen {
        val query: String

        /** Null until the user searches. */
        val search: PlaceSearch?

        fun with(query: String = this.query, search: PlaceSearch? = this.search): Searching
    }

    /** Choosing a place for an end of the journey, or a step on the way to it. */
    sealed interface Picking : Screen {
        /** Where the user goes on once a saved place is changed. */
        val picker: PickPlace

        override fun withSaved(places: List<SavedPlace>): Picking
    }

    data class PickPlace(
        override val parent: Endpoints,
        val end: End,
        override val query: String = "",
        override val search: PlaceSearch? = null,
    ) : Searching, Picking {
        override val picker get() = this

        override fun with(query: String, search: PlaceSearch?) = copy(query = query, search = search)
        override fun withSaved(places: List<SavedPlace>) = copy(parent = parent.withSaved(places))
    }

    /** For the address of a saved place. */
    data class FindAddress(
        override val parent: Picking,
        /** The place to save with the address as soon as it is chosen, for the end being picked. */
        val fixed: FixedPlace? = null,
        override val query: String = "",
        override val search: PlaceSearch? = null,
        /** Whether [fixed] could not be saved, because the database is not encrypted. */
        val isRefused: Boolean = false,
    ) : Searching, Picking {
        override val picker get() = parent.picker

        override fun with(query: String, search: PlaceSearch?) = copy(query = query, search = search)
        override fun withSaved(places: List<SavedPlace>) = copy(parent = parent.withSaved(places))
    }

    data class EditPlace(
        override val parent: Picking,
        /** With the address on the screen, but its name from before it was edited. */
        val place: SavedPlace,
        /** Whether it is in the database, in whatever form. */
        val isSaved: Boolean,
        val name: String = place.name,
        val problem: Problem? = null,
    ) : Picking {
        override val picker get() = parent.picker

        override fun withSaved(places: List<SavedPlace>) = copy(parent = parent.withSaved(places))

        enum class Problem { NameMissing, NameTaken, NotEncrypted }
    }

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

        override fun withSaved(places: List<SavedPlace>) = copy(parent = parent.withSaved(places))

        fun liveFor(journey: Journey): Live? = live[journey.firstRide?.boardingStop]
    }
}
