package net.interstellarai.leavenow.tfl

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class KeepRefreshingTest {
    @Test
    fun `a rejected key is not retried`() = runTest {
        val requests = mutableListOf<Long>()
        val job = backgroundScope.launch {
            keepRefreshing {
                requests += currentTime / 1000
                TflFailure.InvalidKey
            }
        }
        advanceTimeBy(1000.seconds)
        runCurrent()

        assertEquals(listOf(0L), requests)
        assertTrue(job.isCompleted)
    }

    @Test
    fun `a rate limit is waited out, and success ends the backoff`() = runTest {
        val requests = mutableListOf<Long>()
        var answer: TflFailure? = TflFailure.RateLimited(15)
        backgroundScope.launch {
            keepRefreshing {
                requests += currentTime / 1000
                answer
            }
        }
        runCurrent()
        advanceTimeBy(15.seconds)
        runCurrent()
        assertEquals(listOf(0L, 15L), requests)

        answer = null
        advanceTimeBy(30.seconds)
        runCurrent()
        assertEquals(listOf(0L, 15L, 45L), requests)

        answer = TflFailure.Unreachable
        advanceTimeBy(35.seconds)
        runCurrent()
        assertEquals(listOf(0L, 15L, 45L, 75L, 80L), requests)
    }

    @Test
    fun `a retry never comes sooner than TfL asks, nor sooner than the one before`() {
        assertEquals(60.seconds, nextRetry(20.seconds, TflFailure.RateLimited(60)))
        assertTrue(nextRetry(60.seconds, TflFailure.RateLimited(15)) > 60.seconds)
    }
}
