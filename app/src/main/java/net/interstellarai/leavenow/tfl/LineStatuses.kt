package net.interstellarai.leavenow.tfl

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private val REUSED_FOR = 2.minutes

/** What TfL last said about the lines on the screen. One for the whole app, so that screens share its answers. */
class LineStatuses(
    private val load: suspend (Set<String>) -> Map<String, List<Disruption>>,
    private val now: () -> Instant = Clock.System::now,
) {
    private val mutableState = MutableStateFlow(emptyMap<String, LineStatus>())

    /** By line ID. A line that is missing has not been read yet. */
    val state: StateFlow<Map<String, LineStatus>> = mutableState.asStateFlow()

    /** When TfL last answered, by line ID, also for a line that the answer left out. */
    private val readAt = ConcurrentHashMap<String, Instant>()

    /** Until cancelled, which a screen does as soon as it is not visible. */
    suspend fun keepUpToDate(lineIds: Flow<Set<String>>) = lineIds.distinctUntilChanged().collectLatest { ids ->
        if (ids.isEmpty()) return@collectLatest
        // Good service shows nothing, so an old answer would not look old.
        mutableState.update { statuses -> statuses.filter { (id, it) -> it !is LineStatus.Reported || isFresh(id) } }
        if (ids.all(::isFresh)) delay(ids.minOf(::freshFor))
        keepRefreshing(REUSED_FOR) { read(ids) }
    }

    private suspend fun read(ids: Set<String>): TflFailure? {
        val answer = try {
            load(ids)
        } catch (e: TflException) {
            ids.forEach(readAt::remove)
            mutableState.update { statuses -> statuses + ids.associateWith { LineStatus.Unavailable } }
            return e.failure
        }
        val at = now()
        ids.forEach { readAt[it] = at }
        mutableState.update { statuses ->
            statuses + ids.associateWith { id -> answer[id]?.let(LineStatus::Reported) ?: LineStatus.Unavailable }
        }
        return null
    }

    private fun isFresh(id: String) = freshFor(id) > Duration.ZERO

    /** Zero for an answer from the future too, which only a changed clock can give. */
    private fun freshFor(id: String): Duration {
        val age = now() - (readAt[id] ?: return Duration.ZERO)
        return if (age.isNegative()) Duration.ZERO else (REUSED_FOR - age).coerceAtLeast(Duration.ZERO)
    }
}
