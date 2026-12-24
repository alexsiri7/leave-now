package net.interstellarai.leavenow.journey

import net.interstellarai.leavenow.settings.Settings
import net.interstellarai.leavenow.stops.SavedStop
import net.interstellarai.leavenow.tfl.Journey
import net.interstellarai.leavenow.tfl.JourneyLeg
import net.interstellarai.leavenow.tfl.PlaceMatch
import net.interstellarai.leavenow.tfl.StopSearchResult
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.TransportMode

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

    /** [query] is what TfL's planner is asked for: coordinates, or the text to look up as an address or a place. */
    data class Named(val name: String, val query: String) : Place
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

            /** TfL knows nothing like the place at this end. */
            data class UnknownPlace(val end: End) : Status
            data class Failed(val failure: TflFailure) : Status
        }
    }

    data class PickPlace(
        override val parent: Endpoints,
        val end: End,
        val query: String = "",
        val status: Status = Status.Idle,
    ) : Screen {
        sealed interface Status {
            data object Idle : Status
            data object Loading : Status
            data class Failed(val failure: TflFailure) : Status

            /** What each result stands for as a [Place]. Empty when nothing matched. */
            data class Results(val places: List<Pair<StopSearchResult, Place>>) : Status
        }
    }

    /** TfL found several places for what is at [end]. */
    data class PickMatch(override val parent: Endpoints, val end: End, val matches: List<PlaceMatch>) : Screen

    data class Results(
        override val parent: Endpoints,
        val journeys: List<Journey>,
        val live: Map<BoardingStop, Live> = emptyMap(),
    ) : Screen {
        data class Live(
            /** The last answer from TfL, kept while later requests fail. Null until the first. */
            val loaded: LiveDepartures? = null,
            /** Why the latest request failed; null once one succeeds. */
            val failure: TflFailure? = null,
        )

        /** Each with the trains whose routes are needed to judge what leaves there. */
        val boardingStops: Map<BoardingStop, Set<JourneyLeg.Service>>
            get() = journeys.mapNotNull { it.firstRide }
                .mapNotNull { ride -> ride.boardingStop?.let { it to ride.service } }
                .groupBy({ (stop, _) -> stop }, { (_, service) -> service })
                .mapValues { (_, services) -> services.filterNotNull().filter { it.mode != TransportMode.BUS }.toSet() }

        fun liveFor(journey: Journey): Live? = live[journey.firstRide?.boardingStop]
    }
}
