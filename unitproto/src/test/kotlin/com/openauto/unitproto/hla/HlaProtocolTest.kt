package com.openauto.unitproto.hla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class HlaProtocolTest {
    /** A decoder packet with its checksum. */
    private fun packet(type: Int, vararg data: Int): IntArray {
        val body = intArrayOf(type, data.size) + data
        return intArrayOf(HlaProtocol.HEAD) + body + ((body.sum() and 0xFF) xor 0xFF)
    }

    /** An MCU frame of [kind] around [data], with its sum. */
    private fun frame(kind: Int, data: IntArray): ByteArray {
        val body = intArrayOf(data.size + 2, 0x01, kind) + data
        return (intArrayOf(0xAA, 0x55) + body + (body.sum() and 0xFF)).map { it.toByte() }.toByteArray()
    }

    private fun hex(b: IntArray) = b.joinToString("") { "%02x".format(it) }

    @Test
    fun doors_areBitsOfTheFirstByte() {
        val d = HlaProtocol.doors(HlaProtocol.packet(hex(packet(0x08, 0x48, 0x00)))!!)!!
        assertTrue(d.frontLeft)
        assertTrue(d.tailgate)
        assertFalse(d.frontRight || d.rearLeft || d.rearRight || d.bonnet)
        val all = HlaProtocol.doors(HlaProtocol.packet(hex(packet(0x08, 0xFC)))!!)!!
        assertTrue(all.frontRight && all.rearLeft && all.rearRight && all.bonnet)
    }

    @Test
    fun headlights_areBit40OfTheThirdByte() {
        assertEquals(true, HlaProtocol.headlights(HlaProtocol.packet(hex(packet(0x7D, 0, 0, 0x40, 0)))!!))
        assertEquals(false, HlaProtocol.headlights(HlaProtocol.packet(hex(packet(0x7D, 0, 0, 0x01, 0)))!!))
        assertNull(HlaProtocol.headlights(HlaProtocol.packet(hex(packet(0x7D, 0)))!!))
    }

    @Test
    fun key_isCodeAndState_andCodeZeroIsNone() {
        assertEquals(HlaProtocol.Key(0x13, 1), HlaProtocol.key(HlaProtocol.packet(hex(packet(0x02, 0x13, 1)))!!))
        assertNull(HlaProtocol.key(HlaProtocol.packet(hex(packet(0x02, 0, 0)))!!))
    }

    @Test
    fun packet_withAWrongSum_isNone() {
        val p = packet(0x08, 0x40)
        p[p.size - 1] = p.last() xor 1
        assertNull(HlaProtocol.packet(hex(p)))
    }

    @Test
    fun logLine_givesItsPacket() {
        val line = "12-08 10:00:01.123 D/canbox(1234): canbox:ProtocolAnalyzer recv:${hex(packet(0x08, 0x40))}"
        assertEquals(0x08, HlaProtocol.fromLog(line)!!.type)
        assertNull(HlaProtocol.fromLog("something else"))
    }

    @Test
    fun stream_findsTwoPacketsInAFrame_acrossSplitReads() {
        val data = packet(0x08, 0x40) + packet(0x7D, 0, 0, 0x40) + intArrayOf(0xFF, 0xFF)
        val bytes = frame(0x00, intArrayOf(0x10)) + frame(HlaProtocol.KIND_CANBOX, data) + frame(0x11, intArrayOf(0x41, 0x42))
        for (chunk in listOf(1, 3, 7, bytes.size)) {
            val s = HlaProtocol.Stream()
            val got = bytes.toList().chunked(chunk).flatMap { s.feed(it.toByteArray()) }
            assertEquals("chunk $chunk", listOf(0x08, 0x7D), got.map { it.type })
            assertEquals(3L, s.frames)
            assertEquals(0L, s.badFrames)
        }
    }

    @Test
    fun stream_skipsAFalseStartInsideData() {
        val bytes = byteArrayOf(0xAA.toByte(), 0x55, 0x05, 0x01) + frame(HlaProtocol.KIND_CANBOX, packet(0x08, 0x10))
        val got = HlaProtocol.Stream().feed(bytes)
        assertEquals(1, got.size)
    }

    /** A recording from a unit, when one is given (-Dhla.serial=path): every frame checks out. */
    @Test
    fun recording_hasNoBadFrames() {
        val path = System.getProperty("hla.serial")
        assumeTrue(path != null && File(path).exists())
        val s = HlaProtocol.Stream()
        val bytes = File(path!!).readBytes()
        val packets = bytes.toList().chunked(64).flatMap { s.feed(it.toByteArray()) }
        println("hla recording: ${s.frames} frames, ${s.badFrames} bad, ${packets.size} packets, types ${packets.groupingBy { "%02x".format(it.type) }.eachCount()}")
        assertNotNull(packets.firstOrNull())
        assertEquals(0L, s.badFrames)
    }
}
