package com.openauto.dash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The arrow over the road at a turn of the route ([turnArrow]). */
class MapboxTurnArrowTest {
    private val m = 1 / 111_320.0

    @Test
    fun theArrowComesUpTheRoadAndPointsDownTheOneTurnedInto() {
        // 100 m north along the equator's meridian, then 100 m east: a right turn at (100 m north, 0).
        val line = listOf(0.0 to 0.0, 100 * m to 0.0, 100 * m to 100 * m)
        val ring = turnArrow(line, 100 * m, 0.0)!!
        assertEquals(ring.first(), ring.last())
        val north = ring.map { it.first / m }; val east = ring.map { it.second / m }
        // From 22 m before the turn, on the road coming up to it...
        assertEquals(78.0, north.min(), 0.1)
        // ...to its tip, 10 m past the turn and a head further, on the road gone into.
        assertEquals(15.0, east.max(), 0.1)
        assertEquals(100.0, north[east.indexOf(east.max())], 0.1)
        // As wide as its head, no wider, across the road gone into.
        assertTrue(north.max() <= 102.3 && east.min() >= -0.9)
    }

    @Test
    fun noArrowWhereThereIsNoRoadToLayItOn() {
        assertNull(turnArrow(listOf(0.0 to 0.0), 0.0, 0.0))
        assertNull(turnArrow(listOf(0.0 to 0.0, 2 * m to 0.0), 0.0, 0.0))
    }
}
