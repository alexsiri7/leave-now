package net.interstellarai.leavenow.stops

import android.util.Log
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

class StopsViewModel(private val dao: SavedStopDao, private val tfl: TflClient) : ViewModel() {
    private val mutableState = MutableStateFlow(StopsState())
    val state: StateFlow<StopsState> = mutableState.asStateFlow()

    private var request: Job? = null

    init {
        launchReadingStops {
            dao.observeAll().collect { stops -> mutableState.update { it.copy(savedStops = stops) } }
        }
    }

    /** For everything that can be the first to use the database, and so find it locked. */
    private fun launchReadingStops(read: suspend () -> Unit): Job = viewModelScope.launch {
        try {
            read()
        } catch (e: DatabaseLockedException) {
            Log.w("StopsViewModel", "Saved stops cannot be unlocked", e)
            request?.cancel()
            // Leaves a search opened in the meantime, since choosing a stop reads the database.
            mutableState.update { it.copy(savedStopsLocked = true, screen = it.screen?.let { Screen.Saved }) }
        }
    }

    fun open() = show(Screen.Saved)

    /** From the saved stops themselves, closes them. */
    fun back() {
        request?.cancel()
        show(state.value.screen?.parent)
    }

    /** From wherever the user is. */
    fun close() {
        request?.cancel()
        show(null)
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
        request = launchReadingStops {
            val status = try {
                val options = tfl.stopOptions(result.id)
                options.singleOrNull()?.let { return@launchReadingStops show(editScreen(it, parent = search)) }
                Screen.Choose.Status.Options(options)
            } catch (e: TflException) {
                Screen.Choose.Status.Failed(e.failure)
            }
            updateScreen<Screen.Choose> { it.copy(status = status) }
        }
    }

    fun chooseOption(option: StopOption) {
        val choose = state.value.screen as? Screen.Choose ?: return
        request?.cancel()
        request = launchReadingStops { show(editScreen(option, parent = choose)) }
    }

    fun openBoard(stop: SavedStop) = show(Screen.Board(stop.naptanId))

    fun editSaved(stop: SavedStop) =
        show(Screen.Edit(Screen.Board(stop.naptanId), stop, direction = null, savedMode = stop.mode))

    fun changeName(name: String) = updateScreen<Screen.Edit> { it.copy(name = name) }

    fun changeExactWalk(seconds: String) = updateScreen<Screen.Edit> { it.copy(exactWalkSeconds = seconds) }

    fun changeEntryOverhead(seconds: String) =
        updateScreen<Screen.Edit> { it.copy(entryOverheadSeconds = seconds) }

    fun save() {
        val edit = state.value.screen as? Screen.Edit ?: return
        val stop = edit.toSavedStop()
        if (stop == null) {
            updateScreen<Screen.Edit> { it.copy(showErrors = true) }
            return
        }
        viewModelScope.launch { dao.save(stop) }
        show(edit.parent as? Screen.Board ?: Screen.Saved)
    }

    fun remove() {
        val edit = state.value.screen as? Screen.Edit ?: return
        viewModelScope.launch { dao.remove(edit.naptanId) }
        show(Screen.Saved)
    }

    private suspend fun editScreen(option: StopOption, parent: Screen): Screen.Edit {
        val saved = dao.find(option.naptanId)
        return Screen.Edit(parent, option.toSavedStop(saved), option.direction, savedMode = saved?.mode)
    }

    private fun show(screen: Screen?) = mutableState.update { it.copy(screen = screen) }

    private inline fun <reified S : Screen> updateScreen(change: (S) -> Screen) =
        mutableState.update { state -> (state.screen as? S)?.let { state.copy(screen = change(it)) } ?: state }
}
