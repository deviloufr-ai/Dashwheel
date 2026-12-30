package com.openauto.dash

import org.junit.Assert.assertTrue
import org.junit.Test

/** The 3D car's address as given to Mapbox ([mapboxFileUrl]). */
class MapboxFileUrlTest {
    @Test
    fun `a file's address has the three slashes Mapbox's loader needs`() {
        val url = mapboxFileUrl(java.io.File("cars/my car/model.glb"))
        assertTrue(url, url.startsWith("file:///"))
        assertTrue(url, !url.startsWith("file:////"))
        assertTrue(url, url.endsWith("/cars/my%20car/model.glb"))
    }
}
