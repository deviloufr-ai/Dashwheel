package com.openauto.dash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The car held on the road it drives when no route is guided ([RoadsNear]). One metre is about 0.000009 degree here, on the equator. */
class RoadsNearTest {
    private fun m(v: Double) = v / 111_320.0
    /** A road to the north, [x] metres east. */
    private fun north(x: Double, oneWay: Boolean = false) = NearRoad(listOf(m(-100.0) to m(x), m(100.0) to m(x)), oneWay)
    private fun roads(vararg r: NearRoad) = RoadsNear().apply { lines = r.toList() }

    @Test
    fun aFixBesideTheRoadIsPutOnIt() {
        val on = roads(north(5.0), north(12.0)).snap(0.0, 0.0, 10f)!!
        assertEquals(5.0, on.lon * 111_320.0, 0.01)
        assertEquals(0f, on.headingDeg, 0.1f)
    }

    @Test
    fun aRoadIsDrivenBothWaysUnlessOneWay() {
        assertEquals(180f, roads(north(5.0)).snap(0.0, 0.0, 170f)!!.headingDeg, 0.1f)
        assertNull(roads(north(5.0, oneWay = true)).snap(0.0, 0.0, 170f))
    }

    @Test
    fun aRoadTooFarOrCrossingIsLeft() {
        assertNull(roads(north(16.0)).snap(0.0, 0.0, 0f))
        assertNull(roads(north(5.0)).snap(0.0, 0.0, 90f))
        assertNull(roads(north(5.0)).snap(0.0, 0.0, null))
    }

    @Test
    fun theRoadsAreReadAgainFurtherOn() {
        val r = RoadsNear()
        assertTrue(r.wantsReading(0.0, 0.0))
        r.read(0.0, 0.0)
        assertTrue(r.wantsReading(0.0, 0.0))
        r.lines = listOf(north(5.0))
        assertTrue(!r.wantsReading(m(30.0), 0.0))
        assertTrue(r.wantsReading(m(50.0), 0.0))
    }
}
