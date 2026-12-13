package com.openauto.dash.companion

import org.junit.Assert.assertEquals
import org.junit.Test

class RoadMinutesTest {
    private fun RoadMinutes.at(now: Long) = add(now) { RoadMinute(now, 6, 100f, 170f, true, 0) }

    @Test
    fun `reads every third frame of thirty, fewer once the phone is hot`() {
        // The camera's frames come 33 ms apart: how many go by between two that are read.
        fun everyNth(heat: Int) = generateSequence(33L) { it + 33 }.first { it >= paceGapMs(heat) } / 33
        assertEquals(listOf(3L, 3L, 3L, 5L, 5L), listOf(0, 1, 2, 3, 6).map(::everyNth))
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
    fun `a minute comes back from its line, and a broken line is left out`() {
        val minute = RoadMinute(1_000, 9, 6.5f, 28.7f, null, 3, 41.5f, charging = true, recording = true, dimmed = false)
        assertEquals(minute, RoadMinute.parse(minute.line()))
        assertEquals(minute.copy(gpu = true), RoadMinute.parse(minute.copy(gpu = true).line()))
        assertEquals(null, RoadMinute.parse("1000,9,6.5"))
    }

    @Test
    fun `an earlier run's minutes come before this run's`() {
        val minutes = RoadMinutes()
        minutes.at(120_000)
        minutes.load(listOf(RoadMinute(0, 6, 100f, 170f, true, 0), RoadMinute(60_000, 6, 100f, 170f, true, 0)))
        assertEquals(listOf(0L, 60_000L, 120_000L), minutes.all().map { it.at })
    }

    @Test
    fun `drops the oldest past three hours`() {
        val minutes = RoadMinutes()
        for (m in 0L..180L) minutes.at(m * 60_000)
        assertEquals(180, minutes.all().size)
        assertEquals(60_000L, minutes.all().first().at)
    }
}
