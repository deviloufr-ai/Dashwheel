package com.openauto.dash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The standard tiles in a tile too low for their usual size (reported on XDA, 2026-12-31). */
class LowTileTest {

    @Test
    fun aShortcutShrinksItsIconToKeepItsName() {
        assertEquals(1f, shortcutScale(200f, 1f), 0f)
        assertEquals(1f, shortcutScale(102f, 1f), 0.001f)
        for (room in listOf(70f, 84f, 101f)) for (font in listOf(1f, 1.15f)) {
            val scale = shortcutScale(room, font)
            assertTrue("$room dp at $font", scale < 1f && 64f * scale + 18f + 20f * font <= room + 0.01f)
        }
        // Never down to nothing.
        assertEquals(0.4f, shortcutScale(20f, 1f), 0f)
    }

    @Test
    fun aLowWeatherTileDropsItsHeaderThenItsWords() {
        assertEquals(WeatherRoom.FULL, weatherRoom(134f, 1f))
        assertEquals(WeatherRoom.NO_HEADER, weatherRoom(133f, 1f))
        assertEquals(WeatherRoom.NO_HEADER, weatherRoom(86f, 1f))
        assertEquals(WeatherRoom.ONE_LINE, weatherRoom(52f, 1f))
        // Larger text needs more height.
        assertEquals(WeatherRoom.NO_HEADER, weatherRoom(140f, 1.3f))
        assertEquals(WeatherRoom.ONE_LINE, weatherRoom(100f, 1.3f))
    }
}
