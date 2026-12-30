package com.openauto.dash

import com.openauto.dash.link.BuildingLook
import com.openauto.dash.link.LookSpot
import com.openauto.dash.link.PropSpot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorldLooksTest {
    private fun spot(facade: String = "#aa5533", material: String = "brick", lat: Double = 49.4) =
        LookSpot(lat, 2.1, BuildingLook("left", facade, "#333333", 2, "gabled", material, 2.5f))

    @Test
    fun `a sound spot becomes a line and an unsound one none`() {
        assertEquals("49.4,2.1,#aa5533,#333333,brick,2.5,2", WorldLooks.line(spot()))
        assertNull(WorldLooks.line(spot(facade = "red\"],[")))
        assertNull(WorldLooks.line(spot(material = "brick,1\n2")))
        assertNull(WorldLooks.line(spot(lat = 120.0)))
    }

    @Test
    fun `a sound prop becomes a line and an unsound one none`() {
        assertEquals("fence,49.4,2.1,90.0,5.5,3042122", WorldProps.line(PropSpot("fence", 49.4, 2.1, 90.0, 5.5, 3042122)))
        assertNull(WorldProps.line(PropSpot("wall,1", 49.4, 2.1)))
        assertNull(WorldProps.line(PropSpot("lamp", 49.4, 2.1, Double.NaN)))
    }

    @Test
    fun `parts add up in the file, and a new list takes its place`() {
        val f = java.io.File.createTempFile("props", ".txt")
        PhoneList.keep(f, listOf("a", "b"), after = false)
        PhoneList.keep(f, listOf("c"), after = true)
        assertEquals(listOf("a", "b", "c"), f.readLines())
        PhoneList.keep(f, listOf("d"), after = false)
        assertEquals(listOf("d"), f.readLines())
        f.delete()
    }

    @Test
    fun `only the props about the car go to the page`() {
        val p = "wall,49.40,2.10,0,5,0".split(',')
        assertEquals(true, WorldProps.near(p, null))
        assertEquals(true, WorldProps.near(p, 49.42 to 2.13))
        assertEquals(false, WorldProps.near(p, 49.46 to 2.10))
        assertEquals(false, WorldProps.near(p, 49.40 to 2.20))
        assertEquals(false, WorldProps.near("wall,4".split(','), 49.4 to 2.1))
    }

    @Test
    fun `a part is taken after those held, starts again from the first, and is left otherwise`() {
        assertEquals(0, PhoneList.fits(40, 40))
        assertEquals(1, PhoneList.fits(0, 40))
        assertEquals(-1, PhoneList.fits(30, 40))
        assertEquals(0, PhoneList.fits(0, 0))
    }
}
