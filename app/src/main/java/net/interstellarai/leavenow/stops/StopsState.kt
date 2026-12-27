package net.interstellarai.leavenow.stops

import net.interstellarai.leavenow.tfl.StopOption
import net.interstellarai.leavenow.tfl.StopSearchResult
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.TransportMode

/** For the exact walk time and the entry overhead alike. */
val ACCEPTED_WALK_SECONDS = 0..3600

data class StopsState(
    /** Null until the database has answered. */
    val savedStops: List<SavedStop>? = null,
    /** The database cannot be opened, so nothing that needs it may be offered. */
    val savedStopsLocked: Boolean = false,
    /** Null while the saved stops are closed. */
    val screen: Screen? = null,
)

sealed interface Screen {
    /** Where back leads; null when back closes the saved stops. */
    val parent: Screen?

    data object Saved : Screen {
        override val parent = null
    }

    /** The stop itself is in [StopsState.savedStops], so an edit shows at once. */
    data class Board(val naptanId: String) : Screen {
        override val parent = Saved
    }

    data class Search(val query: String = "", val status: Status = Status.Idle) : Screen {
        override val parent = Saved

        sealed interface Status {
            data object Idle : Status
            data object Loading : Status
            data class Failed(val failure: TflFailure) : Status

            /** Empty when nothing matched. */
            data class Results(val results: List<StopSearchResult>) : Status
        }
    }

    data class Choose(override val parent: Search, val stopName: String, val status: Status) : Screen {
        sealed interface Status {
            data object Loading : Status
            data class Failed(val failure: TflFailure) : Status

            /** Empty when the result has no stop the app covers. */
            data class Options(val options: List<StopOption>) : Status
        }
    }

    data class Edit(
        override val parent: Screen,
        private val stop: SavedStop,
        val direction: String?,
        /** Null for a stop that is not saved yet. */
        val savedMode: TransportMode?,
        val name: String = stop.name,
        val exactWalkSeconds: String = stop.exactWalkSeconds?.toString().orEmpty(),
        val entryOverheadSeconds: String = stop.entryOverheadSeconds.toString(),
        val showErrors: Boolean = false,
    ) : Screen {
        val naptanId get() = stop.naptanId
        val mode get() = stop.mode
        val nameIsValid get() = name.isNotBlank()
        val exactWalkIsValid get() = exactWalkSeconds.isBlank() || exactWalkSeconds.toSeconds() != null
        val entryOverheadIsValid get() = entryOverheadSeconds.toSeconds() != null

        /** The stop as edited, or null while a field is invalid. */
        fun toSavedStop(): SavedStop? {
            if (!nameIsValid || !exactWalkIsValid) return null
            return stop.copy(
                name = name.trim(),
                exactWalkSeconds = exactWalkSeconds.toSeconds(),
                entryOverheadSeconds = entryOverheadSeconds.toSeconds() ?: return null,
            )
        }

        private fun String.toSeconds(): Int? = trim().toIntOrNull()?.takeIf { it in ACCEPTED_WALK_SECONDS }
    }
}
