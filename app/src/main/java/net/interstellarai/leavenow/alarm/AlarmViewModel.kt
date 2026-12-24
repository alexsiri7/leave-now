package net.interstellarai.leavenow.alarm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import net.interstellarai.leavenow.storage.StorageException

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
}
