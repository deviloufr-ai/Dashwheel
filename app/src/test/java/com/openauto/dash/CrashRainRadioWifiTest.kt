package com.openauto.dash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pure rules of Crash SOS, the rain ahead, internet radio and the Wi-Fi OBD address. */
class CrashRainRadioWifiTest {

    @Test
    fun aHardKnockCountsOnlyWhileMoving() {
        assertTrue(CrashRule.isCrash(g = 5f, speedKmh = 50f))
        assertFalse(CrashRule.isCrash(g = 5f, speedKmh = 0f))
        assertFalse(CrashRule.isCrash(g = 2.5f, speedKmh = 90f))
        assertEquals("https://maps.google.com/?q=48.85660,2.35220", CrashRule.place(48.8566, 2.3522))
    }

    @Test
    fun rainIsToldForWhenTheCarGetsThere() {
        val dry = List(8) { 0.0 }
        // 60 km/h: 10 km is ten minutes away (the first quarter), 30 km the third.
        val wetLater = listOf(dry, dry, listOf(0.0, 0.0, 1.2, 0.0))
        assertEquals(30, RainAheadRule.firstRainKm(0.0, wetLater, stepKm = 10, speedKmh = 60.0))
        // Wet there now, dry again by the time the car arrives.
        assertNull(RainAheadRule.firstRainKm(0.0, listOf(dry, dry, listOf(1.2, 0.0, 0.0)), stepKm = 10, speedKmh = 60.0))
        // Already raining on the car: no news.
        assertNull(RainAheadRule.firstRainKm(0.5, wetLater, stepKm = 10, speedKmh = 60.0))
    }

    @Test
    fun onlyNamedHttpsStationsAreKeptOnce() {
        val json = """[
            {"name":" Jazz FM ","url_resolved":"https://a/stream","url":"http://a"},
            {"name":"jazz fm","url_resolved":"https://b/stream"},
            {"name":"Old AM","url_resolved":"http://c/stream"},
            {"name":"","url_resolved":"https://d/stream"},
            {"name":"Rock","url":"https://e/stream"}
        ]"""
        assertEquals(listOf(WebStation("Jazz FM", "https://a/stream"), WebStation("Rock", "https://e/stream")), WebRadioApi.parse(json))
    }

    @Test
    fun aWifiAddressIsAHostAndAPort() {
        assertEquals("192.168.0.10" to 35000, wifiEndpoint(" 192.168.0.10:35000 "))
        assertNull(wifiEndpoint("192.168.0.10"))
        assertNull(wifiEndpoint("192.168.0.10:99999"))
        assertNull(wifiEndpoint(":35000"))
    }
}
