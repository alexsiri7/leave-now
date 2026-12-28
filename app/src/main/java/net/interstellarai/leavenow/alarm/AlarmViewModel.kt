package net.interstellarai.leavenow.alarm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import net.interstellarai.leavenow.storage.StorageException
import kotlin.time.Clock
import kotlin.time.Instant

class AlarmViewModel(
    private val alarms: Alarms,
    private val missingPermissions: () -> Set<AlarmPermission>,
    private val startService: () -> Unit,
) : ViewModel() {
    /** What is active already. */
    enum class Active { Departure, Journey, Trip }

    /** Why the alarm or trip that the user asked for is not started. */
    sealed interface Problem {
        data class NotAllowed(val requested: Alarm, val missing: Set<AlarmPermission>) : Problem

        /** Until the user agrees to replace what there is. */
        data class WouldReplace(val requested: Alarm, val active: Active) : Problem
        data class NotStored(val requested: Alarm) : Problem
        data object DepartureGone : Problem
        data object TimeToLeavePassed : Problem
    }

    private val mutableProblem = MutableStateFlow<Problem?>(null)
    val problem: StateFlow<Problem?> = mutableProblem.asStateFlow()

    val current: StateFlow<Alarm?> get() = alarms.current
    val mayBeLate: StateFlow<Boolean> get() = alarms.mayBeLate

    /** An alarm as it was when the user went from its screen to the rest of the app. */
    data class Left(val startedAt: Instant, val hasSounded: Boolean)

    private val mutableLeft = MutableStateFlow<Left?>(null)

    /** Null while an alarm, if there is one, fills the screen. See [fillsScreen]. */
    val left: StateFlow<Left?> = mutableLeft.asStateFlow()

    /** Until everything it needs is allowed, and the user has agreed to replace what there is, only keeps the request. */
    fun start(requested: Alarm) = start(requested, mayReplace = false)

    /** Starts what [Problem.WouldReplace] is about. */
    fun replace() {
        (problem.value as? Problem.WouldReplace)?.let { start(it.requested, mayReplace = true) }
    }

    /** Starts the [trip] of the followed journey in its place. */
    fun goOn(trip: ActiveTrip) = start(trip, mayReplace = true)

    private val active: Active?
        get() = when {
            alarms.followsTrip -> Active.Trip
            alarms.followsJourney -> Active.Journey
            alarms.isStored -> Active.Departure
            else -> null
        }

    private fun start(requested: Alarm, mayReplace: Boolean) {
        val missing = missingPermissions().filterTo(mutableSetOf()) { requested !is ActiveTrip || it != AlarmPermission.ExactAlarms }
        // One alarm for a departure replaces another without asking.
        val replaced = active?.takeUnless { mayReplace || it == Active.Departure && requested is AlarmSession }
        mutableProblem.value = when {
            missing.isNotEmpty() -> Problem.NotAllowed(requested, missing)
            replaced != null -> Problem.WouldReplace(requested, replaced)
            else -> null
        }
        if (mutableProblem.value != null) return
        viewModelScope.launch {
            try {
                if (alarms.start(requested)) startService() else mutableProblem.value = requested.tooLate
            } catch (_: StorageException) {
                mutableProblem.value = Problem.NotStored(requested)
            }
        }
    }

    private val Alarm.tooLate
        get() = when (this) {
            is AlarmSession -> Problem.DepartureGone
            // A trip can always start.
            is FollowedJourney, is ActiveTrip -> Problem.TimeToLeavePassed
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

    /** Stops the sound of a followed journey. */
    fun silence() {
        viewModelScope.launch { alarms.silence() }
    }

    /** Moves the [trip] a step on by hand. */
    fun nextStep(trip: ActiveTrip) {
        viewModelScope.launch { alarms.changeTrip(trip.startedAt) { it.next(Clock.System.now()) } }
    }

    /** Moves the [trip] a step back by hand. */
    fun stepBack(trip: ActiveTrip) {
        viewModelScope.launch { alarms.changeTrip(trip.startedAt) { it.back(Clock.System.now()) } }
    }

    /** Of the followed [journey], as the user has [seen] it. */
    fun confirmChange(journey: FollowedJourney, seen: Change) {
        viewModelScope.launch { alarms.changeJourney(journey.startedAt) { it.confirmed(seen) } }
    }

    /** How long before leaving the alarm of the followed journey sounds. */
    fun changeTimeToGetOut(byMinutes: Int) {
        viewModelScope.launch { alarms.changeTimeToGetOut(byMinutes) }
    }

    fun followNext() {
        viewModelScope.launch { alarms.followNext() }
    }

    /** Shows the rest of the app without ending the alarm. */
    fun leaveScreen() {
        mutableLeft.value = current.value?.asLeft()
    }

    fun openScreen() {
        mutableLeft.value = null
    }
}

private fun Alarm.asLeft() = AlarmViewModel.Left(startedAt, hasSounded = soundsAt == null)

/**
 * False only for the alarm that the user has [left]. Another alarm fills the screen again, and so does the same one
 * when it sounds, because the user then needs the button that stops the sound.
 */
internal fun Alarm.fillsScreen(left: AlarmViewModel.Left?): Boolean = asLeft() != left
