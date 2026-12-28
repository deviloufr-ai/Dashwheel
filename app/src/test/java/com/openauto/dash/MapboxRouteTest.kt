package com.openauto.dash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.geojson.Point
import org.maplibre.navigation.core.models.DirectionsResponse

/** Routes asked of Mapbox, with the traffic ([drivingRoute]). */
class MapboxRouteTest {

    @Test
    fun theAddressAsksForADriveWithTrafficAndItsTurns() {
        val url = mapboxDirectionsUrl(Point.fromLngLat(2.3522, 48.8566), Point.fromLngLat(0.00001, -0.5), "fr", imperial = false, token = "pk.a+b")
        assertTrue(url.startsWith("https://api.mapbox.com/directions/v5/mapbox/driving-traffic/2.352200,48.856600;0.000010,-0.500000?"))
        assertTrue("geometries=polyline6" in url && "steps=true" in url && "voice_instructions=true" in url && "banner_instructions=true" in url)
        assertTrue("annotations=congestion" in url)
        assertTrue("voice_units=metric" in url && "language=fr" in url)
        assertTrue(url.endsWith("&access_token=pk.a%2Bb"))
        assertTrue("voice_units=imperial" in mapboxDirectionsUrl(Point.fromLngLat(0.0, 0.0), Point.fromLngLat(1.0, 1.0), "en", imperial = true, token = "t"))
    }

    /** Mapbox says more than Valhalla does (the usual time, its own ids): the route is read all the same. */
    @Test
    fun anAnswerOfMapboxIsRead() {
        val answer = """{"routes":[{"weight_typical":100.0,"duration_typical":90.0,"weight_name":"auto","weight":100.0,"duration":95.5,
            "distance":1200.3,"legs":[{"via_waypoints":[],"admins":[{"iso_3166_1_alpha3":"FRA","iso_3166_1":"FR"}],"weight_typical":100.0,
            "duration_typical":90.0,"weight":100.0,"duration":95.5,"steps":[],"distance":1200.3,"summary":"A1",
            "annotation":{"congestion":["low","heavy"]}}],"geometry":"_p~iF~ps|U_ulLnnqC","voiceLocale":"fr-FR"}],
            "waypoints":[{"distance":1.2,"name":"Rue","location":[2.35,48.85]}],"code":"Ok","uuid":"abc"}"""
        val route = DirectionsResponse.fromJson(answer).routes.single()
        assertEquals(95.5, route.duration, 0.01)
        assertEquals(1200.3, route.distance, 0.01)
        assertEquals("lh", World3DScript.traffic(route))
    }
}
