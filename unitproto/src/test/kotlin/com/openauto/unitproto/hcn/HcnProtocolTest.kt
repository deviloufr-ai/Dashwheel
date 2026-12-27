package com.openauto.unitproto.hcn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HcnProtocolTest {
    @Test
    fun doors_areUnknownUntilTheAppWroteThem() {
        assertNull(HcnProtocol.doors { null })
    }

    @Test
    fun doors_readTwoAsOpen_andAnythingElseAsClosed() {
        val props = mapOf("persist.vendor.cem.cardoor1" to "2", "persist.vendor.cem.cardoor2" to "1", "persist.vendor.cem.cardoor5" to "2")
        assertEquals(listOf(true, false, false, false, true), HcnProtocol.doors(props::get))
    }

    @Test
    fun log_givesTheDoorsOfAHiWorldFrame() {
        val frame = HcnProtocol.frameFromLog("D/CanService( 1234): rev: 5AA50A1200008000000000000000AA")!!
        assertEquals(0x12, frame.command)
        assertEquals("00008000000000000000", frame.hex)
        assertEquals(listOf(true, false, false, false, false), HcnProtocol.doors(frame))
        assertEquals(listOf(false, true, false, false, true), HcnProtocol.doors(HcnProtocol.frameFromLog("rev: 5AA50A1200004800000000000000AA")!!))
    }

    @Test
    fun log_otherLinesAndOtherFramesAreNoDoors() {
        assertNull(HcnProtocol.frameFromLog("D/CanService( 1234): send: 5AA5011200"))
        assertNull(HcnProtocol.frameFromLog("D/CanService( 1234): rev: 2E0102"))
        assertNull(HcnProtocol.frameFromLog("D/CanService( 1234): rev: 5AA5"))
        assertNull(HcnProtocol.doors(HcnProtocol.frameFromLog("rev: 5AA50A1100001101000000000000AA")!!))
    }
}
