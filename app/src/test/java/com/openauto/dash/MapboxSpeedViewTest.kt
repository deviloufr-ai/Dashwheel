package com.openauto.dash

import org.junit.Assert.assertEquals
import org.junit.Test

/** The map's view of the car by its speed ([speedBand]). */
class MapboxSpeedViewTest {

    @Test
    fun theViewChangesWithTheSpeedButNotAtEachWobbleAroundABound() {
        // Stopped, then away: close until well past 15 km/h.
        assertEquals(0, speedBand(0, 0))
        assertEquals(0, speedBand(19, 0))
        assertEquals(1, speedBand(20, 0))
        // Slowing a little under the bound changes nothing; well under it does.
        assertEquals(1, speedBand(12, 1))
        assertEquals(0, speedBand(9, 1))
        // A first speed on the motorway, and a hard stop from it, cross every band at once.
        assertEquals(3, speedBand(130, 0))
        assertEquals(0, speedBand(0, 3))
        assertEquals(3, speedBand(86, 3))
        assertEquals(2, speedBand(84, 3))
    }
}
