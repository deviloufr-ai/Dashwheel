package com.openauto.dash.companion

import org.junit.Assert.assertEquals
import org.junit.Test

class RoadMinutesTest {
    private fun RoadMinutes.at(now: Long) = add(now) { RoadMinute(now, 6, 100f, 170f, true, 0) }

    @Test
    fun `reads every second frame of thirty while cool, fewer as the phone heats`() {
        // The camera's frames come 33 ms apart: how many go by between two that are read.
        fun everyNth(heat: Int) = generateSequence(33L) { it + 33 }.first { it >= paceGapMs(heat) } / 33
        assertEquals(listOf(2L, 2L, 3L, 5L, 5L), listOf(0, 1, 2, 3, 6).map(::everyNth))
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
