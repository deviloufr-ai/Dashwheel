package com.openauto.dash

import org.junit.Assert.assertEquals
import org.junit.Test

/** The map's view of the car by its speed ([speedBand]). */
class MapboxSpeedViewTest {

    @Test
    fun theViewChangesWithTheSpeedButNotAtEachWobbleAroundABound() {
        // Stopped, then through town: close until well past 50 km/h.
        assertEquals(0, speedBand(0, 0))
        assertEquals(0, speedBand(54, 0))
        assertEquals(1, speedBand(55, 0))
        // Slowing a little under the bound changes nothing; well under it does.
        assertEquals(1, speedBand(46, 1))
        assertEquals(0, speedBand(44, 1))
        // A first speed on the motorway, and a hard stop from it, cross every band at once.
        assertEquals(2, speedBand(130, 0))
        assertEquals(0, speedBand(0, 2))
        assertEquals(2, speedBand(86, 2))
        assertEquals(1, speedBand(84, 2))
    }

    @Test
    fun theZoomPutsTheCameraAsFarFromTheCarAsAsked() {
        // 720 dp tall at 49° north: 20 m away is zoom 21.4, and twice as far one zoom less.
        assertEquals(21.4, zoomAt(20.0, 49.0, 720.0), 0.05)
        assertEquals(zoomAt(20.0, 49.0, 720.0) - 1.0, zoomAt(40.0, 49.0, 720.0), 1e-9)
        // Never past what the map can show.
        assertEquals(22.0, zoomAt(1.0, 0.0, 2000.0), 0.0)
    }
}
