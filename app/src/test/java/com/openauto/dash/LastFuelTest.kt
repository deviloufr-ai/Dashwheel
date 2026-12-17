package com.openauto.dash

import com.openauto.dash.vehicle.Quality
import com.openauto.dash.vehicle.Sample
import com.openauto.dash.vehicle.Source
import com.openauto.dash.vehicle.SourceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which fuel level is kept for the next start. */
class LastFuelTest {
    private fun level(pct: Double, kind: SourceKind, quality: Quality = Quality.GOOD) =
        Sample(pct, Source("s", kind, "s"), 0L, quality)

    @Test
    fun keepsTheCarsLevel() {
        assertEquals(42, LastFuel.toKeep(level(42.4, SourceKind.CANBOX)))
        assertEquals(42, LastFuel.toKeep(level(42.0, SourceKind.LEARNED)))
        assertEquals(42, LastFuel.toKeep(level(42.0, SourceKind.OBD)))
    }

    @Test
    fun keepsNoEstimateNoDemoNoEmpty() {
        assertNull(LastFuel.toKeep(null))
        assertNull(LastFuel.toKeep(level(42.0, SourceKind.COMPUTED, Quality.ESTIMATED)))
        assertNull(LastFuel.toKeep(level(58.0, SourceKind.DEMO)))
        assertNull(LastFuel.toKeep(level(0.0, SourceKind.OBD)))
    }
}
