package com.openauto.dash

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A saved door / belt alert is not lost when the car source comes up after the start (#247). */
class RomPopupsTest {

    @Test
    fun theChoiceIsKeptOnceTheCarSays() = runBlocking {
        val has = MutableStateFlow(false)
        var result: Boolean? = null
        val job = launch { result = cameUp(has) { true } }
        yield()
        assertEquals(null, result)
        has.value = true
        job.join()
        assertEquals(true, result)
    }

    @Test
    fun turnedOffMeanwhileStaysOff() = runBlocking {
        assertFalse(cameUp(flowOf(false, true)) { false })
        assertTrue(cameUp(flowOf(true)) { true })
    }
}
