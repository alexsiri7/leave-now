package net.interstellarai.leavenow.tfl

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class LineStatusesTest {
    private val good = LineStatus.Reported(emptyList())
    private val lines = MutableStateFlow(setOf("victoria"))
    private var answer: suspend (Set<String>) -> Map<String, List<Disruption>> =
        { ids -> ids.associateWith { emptyList() } }

    /** What was asked for, by seconds since the start of the test. */
    private val requests = mutableListOf<Pair<Long, Set<String>>>()

    private fun TestScope.lineStatuses() = LineStatuses(
        load = {
            requests += currentTime / 1000 to it
            answer(it)
        },
        now = { Instant.fromEpochMilliseconds(currentTime) },
    )

    private fun TestScope.show(statuses: LineStatuses) =
        backgroundScope.launch { statuses.keepUpToDate(lines) }.also { runCurrent() }

    private fun TestScope.wait(seconds: Int) {
        advanceTimeBy(seconds.seconds)
        runCurrent()
    }

    @Test
    fun `a failure replaces good service until TfL answers again`() = runTest {
        val statuses = lineStatuses()
        show(statuses)
        assertEquals(mapOf("victoria" to good), statuses.state.value)

        val working = answer
        answer = { throw TflException(TflFailure.Unreachable) }
        wait(120)
        assertEquals(mapOf("victoria" to LineStatus.Unavailable), statuses.state.value)

        answer = working
        wait(5)
        assertEquals(mapOf("victoria" to good), statuses.state.value)
    }

    @Test
    fun `answers are reused for two minutes, also for fewer lines and when shown again`() = runTest {
        lines.value = setOf("victoria", "northern")
        val both = lines.value
        val statuses = lineStatuses()
        val showing = show(statuses)
        wait(30)
        lines.value = setOf("victoria")
        wait(30)
        showing.cancelAndJoin()
        show(statuses)
        assertEquals(listOf(0L to both), requests)

        wait(60)
        assertEquals(listOf(0L to both, 120L to setOf("victoria")), requests)
    }

    @Test
    fun `a new line is asked for at once`() = runTest {
        show(lineStatuses())
        wait(30)
        lines.value = setOf("victoria", "northern")
        runCurrent()

        assertEquals(listOf(0L to setOf("victoria"), 30L to setOf("victoria", "northern")), requests)
    }

    @Test
    fun `an old answer is not shown while a new one is awaited`() = runTest {
        val statuses = lineStatuses()
        show(statuses).cancelAndJoin()
        answer = { awaitCancellation() }
        wait(120)
        show(statuses)

        assertEquals(emptyMap<String, LineStatus>(), statuses.state.value)
    }

    @Test
    fun `a line that TfL leaves out is unavailable, and is not asked for again before the others`() = runTest {
        answer = { emptyMap() }
        val statuses = lineStatuses()
        show(statuses)
        wait(119)

        assertEquals(mapOf("victoria" to LineStatus.Unavailable), statuses.state.value)
        assertEquals(1, requests.size)
    }
}
