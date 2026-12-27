package net.interstellarai.leavenow.journey

import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.settings.Settings
import net.interstellarai.leavenow.stops.SavedStop
import net.interstellarai.leavenow.tfl.AddressResult
import net.interstellarai.leavenow.tfl.Journey
import net.interstellarai.leavenow.tfl.StopSearchResult
import net.interstellarai.leavenow.tfl.TflFailure

data class JourneyState(
    val savedStops: List<SavedStop> = emptyList(),
    /** Null until read. */
    val settings: Settings? = null,
    /** Null while journey planning is closed. */
    val screen: Screen? = null,
) {
    /** In TfL's order. Empty until the settings are read. */
    fun options(results: Screen.Results): List<JourneyOption> = settings?.let { settings ->
        results.journeys.map { it.judgedWith(settings, savedStops, results.liveFor(it)?.loaded) }
    }.orEmpty()
}

enum class End { From, To }

sealed interface Place {
    data object CurrentLocation : Place

    data class Named(val name: String, val coordinates: Coordinates) : Place
}

/** One search, of stops and of addresses. Each is null until TfL answers. */
data class PlaceSearch(
    val stops: Lookup<StopSearchResult>? = null,
    private val addressesFound: Lookup<AddressResult>? = null,
) {
    /** Without those that are the same place as one of the [stops]. */
    val addresses: Lookup<AddressResult>? = if (stops is Lookup.Found && addressesFound is Lookup.Found) {
        Lookup.Found(addressesFound.results.filterNot { address -> stops.results.any(address::isSamePlaceAs) })
    } else {
        addressesFound
    }
}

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
        val status: Status = Status.Idle,
    ) : Screen {
        override val parent = null

        fun with(end: End, place: Place) = when (end) {
            End.From -> Endpoints(place, to)
            End.To -> Endpoints(from, place)
        }

        sealed interface Status {
            data object Idle : Status
            data object Planning : Status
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

        val boardingStops: Set<BoardingStop> get() = journeys.mapNotNull { it.firstRide?.boardingStop }.toSet()

        fun liveFor(journey: Journey): Live? = live[journey.firstRide?.boardingStop]
    }
}
