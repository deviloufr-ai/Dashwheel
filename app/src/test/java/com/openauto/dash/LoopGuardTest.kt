package com.openauto.dash

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LoopGuardTest {
    /** Runs [outcomes] in order (null: the run returns), then a cancel; the waits taken between. */
    private fun waits(vararg outcomes: Exception?, base: Long = 100, cap: Long = 1_000): List<Long> {
        val waits = ArrayList<Long>()
        var call = 0
        val cancelled = runCatching {
            runBlocking {
                guardedLoop(base, cap, onFailure = { _, _ -> }, pause = { waits += it }) {
                    val outcome = if (call < outcomes.size) outcomes[call] else CancellationException("done")
                    call++
                    if (outcome != null) throw outcome
                }
            }
        }.exceptionOrNull()
        assertTrue("the cancel goes through", cancelled is CancellationException)
        assertEquals(outcomes.size + 1, call)
        return waits
    }

    @Test
    fun aFailingRunIsRunAgainAfterAGrowingWait() {
        assertEquals(listOf(100L, 200L), waits(RuntimeException(), IllegalStateException(), null))
    }

    @Test
    fun aCancelIsNeverRetried() {
        assertEquals(emptyList<Long>(), waits())
    }

    @Test
    fun aRunThatReturnsStartsTheWaitsOver() {
        assertEquals(listOf(100L, 100L), waits(RuntimeException(), null, RuntimeException()))
    }

    @Test
    fun theWaitStopsAtItsCap() {
        assertEquals(listOf(100L, 200L, 400L, 800L, 1_000L, 1_000L), waits(*Array(6) { RuntimeException() }))
    }
}
