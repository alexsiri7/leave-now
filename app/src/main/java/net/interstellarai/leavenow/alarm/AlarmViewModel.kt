package net.interstellarai.leavenow.alarm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import net.interstellarai.leavenow.storage.StorageException
import kotlin.time.Instant

class AlarmViewModel(
    private val alarms: Alarms,
    private val missingPermissions: () -> Set<AlarmPermission>,
    private val startService: () -> Unit,
) : ViewModel() {
    /** Why the alarm that the user asked for is not set. */
    sealed interface Problem {
        data class NotAllowed(val requested: AlarmSession, val missing: Set<AlarmPermission>) : Problem
        data object NotStored : Problem
        data object DepartureGone : Problem
    }

    private val mutableProblem = MutableStateFlow<Problem?>(null)
    val problem: StateFlow<Problem?> = mutableProblem.asStateFlow()

    val session: StateFlow<AlarmSession?> get() = alarms.session
    val mayBeLate: StateFlow<Boolean> get() = alarms.mayBeLate

    /** An alarm as it was when the user went from its screen to the rest of the app. */
    data class Left(val startedAt: Instant, val isActive: Boolean)

    private val mutableLeft = MutableStateFlow<Left?>(null)

    /** Null while an alarm, if there is one, fills the screen. See [fillsScreen]. */
    val left: StateFlow<Left?> = mutableLeft.asStateFlow()

    /** Until everything it needs is allowed, only keeps the request. */
    fun start(requested: AlarmSession) {
        val missing = missingPermissions()
        if (missing.isNotEmpty()) {
            mutableProblem.value = Problem.NotAllowed(requested, missing)
            return
        }
        mutableProblem.value = null
        viewModelScope.launch {
            try {
                if (alarms.start(requested)) startService() else mutableProblem.value = Problem.DepartureGone
            } catch (_: StorageException) {
                mutableProblem.value = Problem.NotStored
            }
        }
    }

    /** Call when the user may have changed what is allowed. */
    fun checkPermissions() {
        (problem.value as? Problem.NotAllowed)?.let { start(it.requested) }
    }

    fun dismissProblem() {
        mutableProblem.value = null
    }

    fun end() {
        viewModelScope.launch { alarms.end() }
    }

    fun followNext() {
        viewModelScope.launch { alarms.followNext() }
    }

    /** Shows the rest of the app without ending the alarm. */
    fun leaveScreen() {
        mutableLeft.value = session.value?.asLeft()
    }

    fun openScreen() {
        mutableLeft.value = null
    }
}

private fun AlarmSession.asLeft() = AlarmViewModel.Left(startedAt, isActive)

/**
 * False only for the alarm that the user has [left]. Another alarm fills the screen again, and so does the same one
 * when it triggers, because the user then needs the button that stops the sound.
 */
internal fun AlarmSession.fillsScreen(left: AlarmViewModel.Left?): Boolean = asLeft() != left
