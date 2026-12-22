package net.interstellarai.leavenow.stops

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.interstellarai.leavenow.tfl.StopOption
import net.interstellarai.leavenow.tfl.StopSearchResult
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.TransportMode

data class StopsState(
    /** Null until the database has answered. */
    val savedStops: List<SavedStop>? = null,
    val screen: Screen = Screen.Saved,
)

sealed interface Screen {
    /** Where back leads; null when back leaves the app. */
    val parent: Screen?

    data object Saved : Screen {
        override val parent = null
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

        private fun String.toSeconds(): Int? = trim().toIntOrNull()?.takeIf { it >= 0 }
    }
}

class StopsViewModel(private val dao: SavedStopDao, private val tfl: TflClient) : ViewModel() {
    private val mutableState = MutableStateFlow(StopsState())
    val state: StateFlow<StopsState> = mutableState.asStateFlow()

    private var request: Job? = null

    init {
        viewModelScope.launch {
            dao.observeAll().collect { stops -> mutableState.update { it.copy(savedStops = stops) } }
        }
    }

    fun back() {
        val parent = state.value.screen.parent ?: return
        request?.cancel()
        show(parent)
    }

    fun openSearch() = show(Screen.Search())

    fun changeQuery(query: String) = updateScreen<Screen.Search> { it.copy(query = query) }

    fun search() {
        val query = (state.value.screen as? Screen.Search)?.query?.trim()
        if (query.isNullOrEmpty()) return
        request?.cancel()
        updateScreen<Screen.Search> { it.copy(status = Screen.Search.Status.Loading) }
        request = viewModelScope.launch {
            val status = try {
                Screen.Search.Status.Results(tfl.searchStops(query))
            } catch (e: TflException) {
                Screen.Search.Status.Failed(e.failure)
            }
            updateScreen<Screen.Search> { it.copy(status = status) }
        }
    }

    fun openResult(result: StopSearchResult) {
        val search = state.value.screen as? Screen.Search ?: return
        request?.cancel()
        show(Screen.Choose(search, result.name, Screen.Choose.Status.Loading))
        request = viewModelScope.launch {
            val status = try {
                val options = tfl.stopOptions(result.id)
                options.singleOrNull()?.let { return@launch show(editScreen(it, parent = search)) }
                Screen.Choose.Status.Options(options)
            } catch (e: TflException) {
                Screen.Choose.Status.Failed(e.failure)
            }
            updateScreen<Screen.Choose> { it.copy(status = status) }
        }
    }

    fun chooseOption(option: StopOption) = updateScreen<Screen.Choose> { editScreen(option, parent = it) }

    fun openSaved(stop: SavedStop) =
        show(Screen.Edit(Screen.Saved, stop, direction = null, savedMode = stop.mode))

    fun changeName(name: String) = updateScreen<Screen.Edit> { it.copy(name = name) }

    fun changeExactWalk(seconds: String) = updateScreen<Screen.Edit> { it.copy(exactWalkSeconds = seconds) }

    fun changeEntryOverhead(seconds: String) =
        updateScreen<Screen.Edit> { it.copy(entryOverheadSeconds = seconds) }

    fun save() {
        val stop = (state.value.screen as? Screen.Edit ?: return).toSavedStop()
        if (stop == null) {
            updateScreen<Screen.Edit> { it.copy(showErrors = true) }
            return
        }
        viewModelScope.launch { dao.save(stop) }
        show(Screen.Saved)
    }

    fun remove() {
        val edit = state.value.screen as? Screen.Edit ?: return
        viewModelScope.launch { dao.remove(edit.naptanId) }
        show(Screen.Saved)
    }

    /** An ID that is already saved keeps the user's name and times, since saving replaces that stop. */
    private fun editScreen(option: StopOption, parent: Screen): Screen.Edit {
        val saved = state.value.savedStops?.find { it.naptanId == option.naptanId }
        val stop = SavedStop(
            naptanId = option.naptanId,
            name = saved?.name ?: option.defaultName,
            latitude = option.latitude,
            longitude = option.longitude,
            mode = option.mode,
            exactWalkSeconds = saved?.exactWalkSeconds,
            entryOverheadSeconds = saved?.entryOverheadSeconds ?: option.mode.defaultEntryOverheadSeconds,
        )
        return Screen.Edit(parent, stop, option.direction, savedMode = saved?.mode)
    }

    /** The saved list shows only name and mode, so the name has to tell the directions apart. */
    private val StopOption.defaultName get() = listOfNotNull(stopName, direction).joinToString()

    private fun show(screen: Screen) = mutableState.update { it.copy(screen = screen) }

    private inline fun <reified S : Screen> updateScreen(change: (S) -> Screen) =
        mutableState.update { state -> (state.screen as? S)?.let { state.copy(screen = change(it)) } ?: state }
}
