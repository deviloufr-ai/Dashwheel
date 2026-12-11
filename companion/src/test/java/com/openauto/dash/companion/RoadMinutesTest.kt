package com.openauto.dash.companion

import org.junit.Assert.assertEquals
import org.junit.Test

class RoadMinutesTest {
    private fun RoadMinutes.at(now: Long) = add(now) { RoadMinute(now, 6, 100f, 170f, true, 0) }

    @Test
    fun `reads every third frame of twenty-four, fewer once the phone is hot`() {
        // How many of the camera's frames go by between two that are read, at [fps] frames a second.
        fun everyNth(heat: Int, fps: Int) = (1..9).first { it * 1000 / fps >= paceGapMs(heat) }
        assertEquals(listOf(3, 3, 3, 4, 4), listOf(0, 1, 2, 3, 6).map { everyNth(it, ROAD_FPS) })
        // A camera that only gives 30: much the same rates.
        assertEquals(listOf(4, 4, 4, 5, 5), listOf(0, 1, 2, 3, 6).map { everyNth(it, 30) })
    }

    @Test
    fun `keeps one reading a minute`() {
        val minutes = RoadMinutes()
        minutes.at(0)
        minutes.at(59_999)
        minutes.at(60_000)
        assertEquals(listOf(0L, 60_000L), minutes.all().map { it.at })
    }

    @Test
    fun `drops the oldest past three hours`() {
        val minutes = RoadMinutes()
        for (m in 0L..180L) minutes.at(m * 60_000)
        assertEquals(180, minutes.all().size)
        assertEquals(60_000L, minutes.all().first().at)
    }
}
