package com.openauto.dash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class World3DTileTest {

    @Test
    fun aFixIsWrittenForTheScriptWhateverTheUnitsLanguage() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            assertEquals("dashwheel.fix(49.4465400,2.1520600,10.0,33.61)", World3DScript.fix(49.44654, 2.15206, 10f, 33.61f))
            assertEquals("dashwheel.fix(49.4465400,2.1520600,null,0.00)", World3DScript.fix(49.44654, 2.15206, null, 0f))
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun aRoutesLineKeepsItsBackslashes() {
        assertEquals("dashwheel.route(\"_p~\\\\iF`U\",\"lh\")", World3DScript.route("_p~\\iF`U", "lh"))
        assertEquals("dashwheel.route(null)", World3DScript.route(null))
    }

    @Test
    fun theViewsGoRound() {
        assertEquals("dashwheel.view('close')", World3DScript.view(0))
        assertEquals("dashwheel.view('close')", World3DScript.view(World3DScript.VIEWS.size))
    }

    @Test
    fun aSwipeIsWrittenWithPointsWhateverTheLanguage() {
        assertEquals("dashwheel.swipe(0.2500,-0.0313)", World3DScript.swipe(0.25f, -0.03130f))
    }

    @Test
    fun thePagesAnswerIsRead() {
        assertEquals(World3DState.READY, World3DScript.state("\"ready\""))
        assertEquals(World3DState.CANNOT, World3DScript.state("\"nogl\""))
        assertNull(World3DScript.state("null"))
        assertNull(World3DScript.state("\"\""))
    }

    @Test
    fun aWallIsKnownAgainAndItsNeighbourIsNot() {
        val held = listOf(WorldWalls.Wall("a_1", 49.44654, 2.15206, 350f, 9f, 6f, 200))
        fun seen(lat: Double = 49.44656, facing: Float = 8f, wide: Float = 10f) = WorldWalls.same(held, WorldWalls.Wall("b_2", lat, 2.15207, facing, wide, 6f, 300))
        assertEquals("a_1", seen()?.id)
        assertNull(seen(lat = 49.44664))
        assertNull(seen(facing = 90f))
        assertNull(seen(wide = 14f))
    }

    @Test
    fun aWallsNameIsNeverAPath() {
        assertTrue(WorldWalls.safe("7f3a_2"))
        assertFalse(WorldWalls.safe("../x"))
        assertFalse(WorldWalls.safe("a/b"))
        assertFalse(WorldWalls.safe(""))
    }

    @Test
    fun itIsAnExperimentAndNotForTheCluster() {
        assertFalse(BuiltinKind.WORLD_3D.offered)
        assertFalse(BuiltinKind.WORLD_3D in ClusterLayouts.KINDS)
        assertTrue(BuiltinKind.WORLD_3D in FRAMED_KINDS)
        assertEquals(setOf(WidgetSource.INTERNET), BuiltinKind.WORLD_3D.needs)
    }
}
