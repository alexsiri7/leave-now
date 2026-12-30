package net.interstellarai.leavenow.journey

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.atTime
import kotlinx.datetime.format
import kotlinx.datetime.format.Padding
import kotlinx.datetime.format.char
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.settings.Settings
import net.interstellarai.leavenow.stops.FixedPlace
import net.interstellarai.leavenow.stops.SaveResult
import net.interstellarai.leavenow.stops.SavedPlace
import net.interstellarai.leavenow.stops.SavedPlaces
import net.interstellarai.leavenow.tfl.AddressResult
import net.interstellarai.leavenow.tfl.ChosenTime
import net.interstellarai.leavenow.tfl.Journey
import net.interstellarai.leavenow.tfl.StopSearchResult
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.Timetable
import kotlin.time.Instant

data class JourneyState(
    /** Null until read. */
    val savedPlaces: List<SavedPlace>? = null,
    /** Whether the database that holds them could not be unlocked. */
    val savedPlacesLocked: Boolean = false,
    /** The latest first. */
    val recentPlaces: List<RecentPlace> = emptyList(),
    /** As in [SavedPlaces.timesToGetOut]. Read with [savedPlaces]. */
    val timesToGetOut: Map<String, Int> = emptyMap(),
    /** Null until read. */
    val settings: Settings? = null,
    val screen: Screen = Screen.GetTo(),
    /** How planning from [screen] goes. Null when there is nothing to say. */
    val status: PlanningStatus? = null,
) {
    /** Without those that the user has saved since. */
    val unsavedRecentPlaces: List<RecentPlace>
        get() = recentPlaces.filter { recent -> savedPlaces.orEmpty().none { it.coordinates == recent.coordinates } }

    /**
     * Every journey in TfL's order, because another by the same lines can take over a way. [waysAt] gives what to show.
     * Empty until the settings are read.
     */
    fun options(results: Screen.Results): List<JourneyOption> = settings?.let { settings ->
        results.journeys.map { it.judgedWith(settings, results.liveFor(it)?.loaded, results.plannedFor) }
    }.orEmpty()
}

enum class End { From, To }

sealed interface Place {
    data object CurrentLocation : Place

    data class Named(val name: String, val coordinates: Coordinates) : Place
}

/** What to plan. */
data class Trip(val from: Place = Place.CurrentLocation, val to: Place, val time: TimeForm = TimeForm()) {
    fun with(end: End, place: Place) = when (end) {
        End.From -> copy(from = place)
        End.To -> copy(to = place)
    }
}

sealed interface PlanningStatus {
    data object Planning : PlanningStatus
    data object TimeUnreadable : PlanningStatus
    data object TimePassed : PlanningStatus
    data object LocationRefused : PlanningStatus
    data object LocationUnavailable : PlanningStatus
    data object NoJourney : PlanningStatus
    data class Failed(val failure: TflFailure) : PlanningStatus
}

/** When to travel, as the user enters it. [date] and [time] are London's, and count only with a [kind]. */
data class TimeForm(
    /** Null to leave now. */
    val kind: ChosenTime.Kind? = null,
    val date: String = "",
    val time: String = "",
) {
    constructor(chosen: ChosenTime) : this(
        chosen.kind,
        chosen.at.date.format(enteredDate),
        chosen.at.time.format(enteredTime),
    )

    /** Null to leave now, and when the [date] or the [time] cannot be read. */
    fun toChosenTime(): ChosenTime? {
        if (kind == null) return null
        val date = enteredDate.parseOrNull(date.trim()) ?: return null
        return ChosenTime(kind, date.atTime(enteredTimeOrNull() ?: return null))
    }
}

fun TimeForm.enteredTimeOrNull(): LocalTime? = enteredTime.parseOrNull(time.trim())

fun LocalTime.toEntered(): String = format(LocalTime.Format { hour(); char(':'); minute() })

val enteredDate = LocalDate.Format { day(Padding.NONE); char('/'); monthNumber(Padding.NONE); char('/'); year() }
private val enteredTime = LocalTime.Format { hour(Padding.NONE); char(':'); minute() }

val SavedPlace.coordinates get() = Coordinates(latitude, longitude)

fun SavedPlace.toPlace() = Place.Named(name, coordinates)

/** One search, of stops and of addresses. Each is null until TfL answers. */
data class PlaceSearch(
    private val stopsFound: Lookup<StopSearchResult>? = null,
    private val addressesFound: Lookup<AddressResult>? = null,
    /** False for one that the app makes by itself while the user types. */
    val isAsked: Boolean = true,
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

    /** What to show for other text until TfL answers for that. Null if TfL has not answered for this either. */
    fun soFar(): PlaceSearch? = if (stopsFound == null) null else copy(isAsked = false)

    /** Whether only its position tells [stop] from another of the [stops]. */
    fun readsLikeAnother(stop: StopSearchResult) =
        stops is Lookup.Found && stops.results.count { it.readsLike(stop) } > 1
}

/** Whether the user has typed something that they have not asked to search for. */
val Screen.Searching.isTyping get() = query.isNotBlank() && search?.isAsked != true

/** Whether a word in one of [texts] starts with [typed]. */
fun startsWord(typed: String, vararg texts: String): Boolean = texts.any { text ->
    text.indices.any { start ->
        (start == 0 || !text[start - 1].isLetterOrDigit()) && text.startsWith(typed.trim(), start, ignoreCase = true)
    }
}

private fun StopSearchResult.readsLike(other: StopSearchResult) =
    name == other.name && service == other.service && towards == other.towards

private fun StopSearchResult.isBeside(other: StopSearchResult): Boolean {
    val (here, there) = (coordinates ?: return false) to (other.coordinates ?: return false)
    return here.straightLineMetresTo(there) <= BESIDE_METRES
}

/** Stops of one name at one station were up to 149 m apart, and those of different places 417 m or more. */
private const val BESIDE_METRES = 200.0

sealed interface Lookup<out T> {
    data class Found<T>(val results: List<T>) : Lookup<T>
    data class Failed(val failure: TflFailure) : Lookup<Nothing>
}

suspend fun <T> lookup(find: suspend () -> List<T>): Lookup<T> = try {
    Lookup.Found(find())
} catch (e: TflException) {
    Lookup.Failed(e.failure)
}

/** Empty unless TfL answered. */
fun <T> Lookup<T>?.found(): List<T> = (this as? Lookup.Found)?.results.orEmpty()

sealed interface Screen {
    /** Where back leads; null when back leaves the app. */
    val parent: Screen?

    /** One where the user can search for a stop or an address. */
    sealed interface Searching : Screen {
        val query: String

        /** Null until the user searches. */
        val search: PlaceSearch?

        fun with(query: String = this.query, search: PlaceSearch? = this.search): Searching
    }

    /** Opens the app. */
    data class GetTo(
        val time: TimeForm = TimeForm(),
        override val query: String = "",
        override val search: PlaceSearch? = null,
    ) : Searching {
        override val parent = null

        override fun with(query: String, search: PlaceSearch?) = copy(query = query, search = search)
    }

    /** For one end of [trip], which is planned as soon as the user chooses. */
    data class PickPlace(
        /** A [GetTo] or [Results]. */
        override val parent: Screen,
        val trip: Trip,
        val end: End,
        override val query: String = "",
        override val search: PlaceSearch? = null,
        /** Why the app has to ask for the start. Null when the user wanted to change [end]. */
        val locationProblem: PlanningStatus? = null,
        /** Whether the time of [trip] must be changed first. */
        val asksForTime: Boolean = false,
    ) : Searching {
        override fun with(query: String, search: PlaceSearch?) = copy(query = query, search = search)
    }

    /** For the address of a saved place. */
    data class FindAddress(
        /** Where the place is used once it is saved, or an [EditPlace]. */
        override val parent: Screen,
        /** The place to save with the address as soon as it is chosen, and to choose on [parent]. */
        val fixed: FixedPlace? = null,
        override val query: String = "",
        override val search: PlaceSearch? = null,
        /** Why [fixed] could not be saved. */
        val refusal: SaveResult? = null,
    ) : Searching {
        override fun with(query: String, search: PlaceSearch?) = copy(query = query, search = search)
    }

    data class EditPlace(
        override val parent: Screen,
        /** With the address on the screen, but its name from before it was edited. */
        val place: SavedPlace,
        /** Whether it is in the database, in whatever form. */
        val isSaved: Boolean,
        /** The one that this is made from, if any. */
        val recent: RecentPlace? = null,
        val name: String = place.name,
        val problem: Problem? = null,
    ) : Screen {
        enum class Problem { NameMissing, NameTaken, NotEncrypted, NotStored }
    }

    data class Results(
        /** Its time may have changed since, until it is planned again. */
        val trip: Trip,
        val journeys: List<Journey>,
        /** Tells these from the ones of planning again, which can be equal. */
        val plannedAt: Instant,
        /** Null for now. */
        val plannedFor: ChosenTime? = null,
        /** Where the user was when it was planned. Null unless an end is [Place.CurrentLocation]. */
        val position: Coordinates? = null,
        /** Why some ways could not be looked up. Null when all were. */
        val missing: TflFailure? = null,
        /** The [takenLines] of a way. Null until the user chooses one, while the first is selected. */
        val chosenLines: List<String>? = null,
        /** When the journey leaves that the user chose of that way. Null for its best. */
        val chosenLeaveAt: Instant? = null,
        val live: Map<BoardingStop, Live> = emptyMap(),
        /** Of the rides that the user has seen the details of. Without those that TfL has none for. */
        val timetables: Map<LineSection, Timetable> = emptyMap(),
        /** When the user had these planned, which stays the same while the app plans them again by itself. */
        val askedAt: Instant = plannedAt,
        /** Whether the phone could not store the user's last change of the time to get out. */
        val timeToGetOutNotStored: Boolean = false,
    ) : Screen {
        /** A new one, because every new journey leaves as soon as possible. */
        override val parent = GetTo()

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

        /** False once the user has entered another time than the ways were planned for, or one that cannot be read. */
        val isForEnteredTime: Boolean
            get() = trip.time.toChosenTime() == plannedFor && trip.time.kind == plannedFor?.kind

        /** The one on the map, of the [ways] that are shown. */
        fun selectedOf(ways: List<JourneyOption>): JourneyOption? =
            ways.find { it.takenLines == chosenLines } ?: ways.firstOrNull()

        /** The one of the [times] of the selected way that the user chose, or else its best, which is [way]. */
        fun chosenOf(times: List<JourneyOption>, way: JourneyOption): JourneyOption =
            times.find { it.takenLines == chosenLines && it.leaveAt == chosenLeaveAt } ?: way

        fun liveFor(journey: Journey): Live? = live[journey.firstRide?.boardingStop]
    }
}
