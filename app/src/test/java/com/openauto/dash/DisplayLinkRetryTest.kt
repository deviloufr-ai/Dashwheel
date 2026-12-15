package com.openauto.dash

import org.junit.Assert.assertEquals
import org.junit.Test

/** How often the unit dials the second screen while none answers. */
class DisplayLinkRetryTest {
    @Test
    fun dialsSlowDownToHalfAMinuteWhileNoDisplayAnswers() {
        assertEquals(listOf(2_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 30_000L),
            listOf(0, 1, 2, 3, 4, 5, 500).map { DisplayLink.retryDelay(it) })
    }
}
