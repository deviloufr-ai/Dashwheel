package com.openauto.dash.companion

import org.junit.Assert.assertEquals
import org.junit.Test

class StreetLooksTest {
    @Test
    fun `one failure costs seconds, many in a row ten minutes at most, and an answer resets the pace`() {
        val usual = StreetLooks.nextWait(0, ok = true)
        assertEquals(6_000L, usual)
        assertEquals(12_000L, StreetLooks.nextWait(usual, ok = false))
        assertEquals(600_000L, (1..12).fold(usual) { wait, _ -> StreetLooks.nextWait(wait, ok = false) })
        assertEquals(usual, StreetLooks.nextWait(600_000L, ok = true))
    }
}
