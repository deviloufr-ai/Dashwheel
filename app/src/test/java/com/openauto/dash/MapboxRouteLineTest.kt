package com.openauto.dash

import org.junit.Assert.assertEquals
import org.junit.Test

/** The look of the route's line on the Mapbox map ([routeWidth], [routeEdge]). */
class MapboxRouteLineTest {

    @Test
    fun theLineIsAsWideAsChosenAndItsOutlineGoesPastItOnBothSides() {
        assertEquals("""["interpolate",["exponential",1.5],["zoom"],8,3.0,14,6.0,18,14.0]""", routeWidth(1.0))
        assertEquals("""["interpolate",["exponential",1.5],["zoom"],8,6.0,14,12.0,18,28.0]""", routeWidth(2.0))
        assertEquals("""["interpolate",["exponential",1.5],["zoom"],8,7.0,14,10.0,18,18.0]""", routeWidth(1.0, edge = 2.0))
    }

    @Test
    fun theOutlineStandsOutFromTheLine() {
        val dark = 0xFF14171C.toInt()
        val white = 0xFFFFFFFF.toInt()
        assertEquals(dark, routeEdge(MapboxLook.ROUTE_COLOUR))
        assertEquals(dark, routeEdge(0xFFFFEB3B.toInt()))
        assertEquals(white, routeEdge(0xFF1A237E.toInt()))
        assertEquals(white, routeEdge(0xFF000000.toInt()))
    }
}
