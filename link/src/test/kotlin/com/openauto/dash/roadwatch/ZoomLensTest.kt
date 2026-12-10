package com.openauto.dash.roadwatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ZoomLensTest {
    @Test
    fun aBoxComesBackWhereTheMainPictureHasIt() {
        // The zoom lens's whole picture is the main one's middle third or so.
        val all = ZoomLens.toMain(Box(0f, 0f, 1f, 1f), 0.345f)
        assertEquals(0.3275f, all.left, 1e-4f)
        assertEquals(0.6725f, all.bottom, 1e-4f)
        // The horizon, taken there and back.
        val y = ZoomLens.horizon(0.45f, 0.345f)!!
        assertEquals(0.45f, ZoomLens.toMain(Box(0.4f, y, 0.6f, y), 0.345f).top, 1e-4f)
    }

    @Test
    fun noLookWhenTheHorizonIsOutOfTheZoomLens() {
        assertNull(ZoomLens.horizon(0.3f, 0.345f))
        assertNull(ZoomLens.horizon(0.5f, 0f))
    }

    @Test
    fun aVehicleBothLooksFoundIsTheFarLooksOnce() {
        val far = Detection(Box(0.48f, 0.44f, 0.52f, 0.47f), VehicleKind.CAR, 0.7f)
        val same = Detection(Box(0.478f, 0.438f, 0.522f, 0.472f), VehicleKind.CAR, 0.5f)
        val near = Detection(Box(0.4f, 0.4f, 0.7f, 0.8f), VehicleKind.CAR, 0.9f)
        // The near car's box holds the far one: it stays.
        assertEquals(listOf(far, near), ZoomLens.merge(listOf(same, near), listOf(far)))
        assertEquals(listOf(same, near), ZoomLens.merge(listOf(same, near), emptyList()))
    }

    @Test
    fun aFarCarBothLooksPlaceALittleApartIsDrawnOnce() {
        // 100 m off: the main look's box most of a car aside of the far look's, too little overlap to count.
        val far = Detection(Box(0.500f, 0.450f, 0.512f, 0.459f), VehicleKind.CAR, 0.7f)
        val main = Detection(Box(0.509f, 0.452f, 0.523f, 0.462f), VehicleKind.CAR, 0.5f)
        val beside = Detection(Box(0.522f, 0.450f, 0.534f, 0.459f), VehicleKind.CAR, 0.6f)
        assertEquals(listOf(far), ZoomLens.merge(listOf(main), listOf(far)))
        // The car in the next lane is another one.
        assertEquals(listOf(far, beside), ZoomLens.merge(listOf(beside), listOf(far)))
    }
}
