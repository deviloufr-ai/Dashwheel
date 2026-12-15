package com.openauto.dash

import com.openauto.dash.vehicle.Indicators
import com.openauto.dash.vehicle.K
import com.openauto.dash.vehicle.Source
import com.openauto.dash.vehicle.SourceKind
import com.openauto.dash.vehicle.VehicleBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** SLCAN frames as a CANable sends them. */
class SlcanTest {
    @Test
    fun standardAndExtendedFramesAreRead() {
        assertEquals(CanFrame(0x408, false, listOf(0x14, 0x00, 0x3A)), Slcan.frame("t408314003A"))
        assertEquals(CanFrame(0x18DAF110, true, listOf(0x02, 0x10)), Slcan.frame("T18DAF11020210"))
        assertEquals(CanFrame(0x210, false, emptyList()), Slcan.frame("t2100"))
        assertEquals(CanFrame(0x7FF, false, List(8) { 0xFF }), Slcan.frame("t7FF8FFFFFFFFFFFFFFFF"))
    }

    @Test
    fun aTimeStampAfterTheDataIsReadPast() {
        assertEquals(CanFrame(0x200, false, listOf(0x02)), Slcan.frame("t200102ABCD"))
    }

    @Test
    fun anythingElseIsNoFrame() {
        assertNull(Slcan.frame(""))
        assertNull(Slcan.frame("r2100"))         // a remote request
        assertNull(Slcan.frame("V1013"))         // a version answer
        assertNull(Slcan.frame("t8001FF"))       // an 11-bit id past 7FF
        assertNull(Slcan.frame("t2009" + "00".repeat(9)))
        assertNull(Slcan.frame("t20020"))        // a byte short
        assertNull(Slcan.frame("t2001GG"))
    }

    @Test
    fun bitRatesHaveTheirCommands() {
        assertEquals("S6\r", Slcan.bitrateCommand(500_000))
        assertEquals("S4\r", Slcan.bitrateCommand(125_000))
        assertEquals("S8\r", Slcan.bitrateCommand(1_000_000))
        assertNull(Slcan.bitrateCommand(83_333))
    }

    @Test
    fun linesAreJoinedAcrossUsbPieces() {
        val r = SlcanLineReader()
        val first = r.feed("t2001".toByteArray())
        assertTrue(first.frames.isEmpty())
        val second = r.feed("02\rt21".toByteArray())
        assertEquals(listOf(CanFrame(0x200, false, listOf(0x02))), second.frames)
        val third = r.feed("03000080\r".toByteArray())
        assertEquals(listOf(CanFrame(0x210, false, listOf(0x00, 0x00, 0x80))), third.frames)
    }

    @Test
    fun answersAreCounted() {
        val r = SlcanLineReader()
        val ok = r.feed("\r".toByteArray())
        assertEquals(1, ok.oks)
        val refused = r.feed(byteArrayOf(7))
        assertEquals(1, refused.errors)
        // "z\r" answers a frame sent, and Dashwheel never sends one: left over or someone else's, not a yes.
        val z = r.feed("z\r".toByteArray())
        assertEquals(0, z.oks)
        assertEquals(1, z.others)
    }

    @Test
    fun onlyAnEmptyCrIsAnOk() {
        for (line in listOf("z", "V1013", "r2100", "00AB", "garbage")) {
            val read = SlcanLineReader().feed("$line\r".toByteArray())
            assertEquals(line, 0, read.oks)
            assertEquals(line, 1, read.others)
        }
    }

    @Test
    fun aFrameIsNotAnOk() {
        val read = SlcanLineReader().feed("t200102\r".toByteArray())
        assertEquals(1, read.frames.size)
        assertEquals(0, read.oks)
        assertEquals(0, read.others)
    }

    @Test
    fun noiseIsCounted() {
        val r = SlcanLineReader()
        assertTrue(r.feed(byteArrayOf(0x01, 0x7F)).noise > 0)
        val long = r.feed(("t" + "0".repeat(40) + "\r").toByteArray())
        assertTrue(long.noise > 0)
        assertEquals(0, long.oks)
    }

    @Test
    fun aPartialLineIsSeenUntilReset() {
        val r = SlcanLineReader()
        r.feed("t2001".toByteArray())
        assertTrue(r.partial)
        r.reset()
        assertFalse(r.partial)
    }
}

/** The listen-only open: "O" is only ever sent once the silent mode was surely taken. */
class SlcanOpenerTest {
    /** An adapter: answers per command, in order; [streaming] keeps frames coming whatever is sent. */
    private class Wire(val answers: Map<String, List<List<String>>>, val streaming: Boolean = false) : SlcanWire {
        val sent = ArrayList<String>()
        private val asked = HashMap<String, Int>()
        private val queue = ArrayDeque<String>()
        var clock = 0L

        override fun write(text: String) {
            sent += text
            val n = asked.merge(text, 1, Int::plus)!! - 1
            answers[text]?.getOrNull(n)?.let { queue.addAll(it) }
        }

        override fun read(buffer: ByteArray, timeoutMs: Int): Int {
            val next = queue.removeFirstOrNull() ?: if (streaming) "t2001FF\r" else null
            if (next == null) {
                clock += timeoutMs
                return 0
            }
            clock += 5
            val bytes = next.toByteArray()
            bytes.copyInto(buffer)
            return bytes.size
        }

        override fun now() = clock
    }

    private fun open(wire: Wire) = SlcanOpener(wire, SlcanLineReader(), ByteArray(4096)).open(500_000)

    private val ok = listOf("\r")
    private val bel = listOf("\u0007")

    @Test
    fun aCanableOpensSilentThenPlain() {
        val wire = Wire(mapOf("C\r" to listOf(ok), "S6\r" to listOf(ok), "Z0\r" to listOf(ok), "L\r" to listOf(bel),
            "M1\r" to listOf(ok, ok), "O\r" to listOf(ok)))
        assertNull(open(wire))
        assertEquals(listOf("C\r", "S6\r", "Z0\r", "L\r", "M1\r", "M1\r", "O\r"), wire.sent)
    }

    @Test
    fun aLawicelAdapterOpensListenOnly() {
        val wire = Wire(mapOf("S6\r" to listOf(ok), "Z0\r" to listOf(bel), "L\r" to listOf(ok)))
        assertNull(open(wire))
        assertFalse("O\r" in wire.sent)
    }

    @Test
    fun aCrLfFirmwareStillOpens() {
        val crlf = listOf("\r", "\n")
        val wire = Wire(mapOf("S6\r" to listOf(crlf), "L\r" to listOf(bel), "M1\r" to listOf(crlf, crlf), "O\r" to listOf(crlf)))
        assertNull(open(wire))
    }

    @Test
    fun silentModeRefusedNeverOpens() {
        val wire = Wire(mapOf("S6\r" to listOf(ok), "L\r" to listOf(bel), "M1\r" to listOf(bel)))
        assertEquals(UsbCanState.NO_LISTEN_ONLY, open(wire))
        assertFalse("O\r" in wire.sent)
        assertEquals("C\r", wire.sent.last())
    }

    @Test
    fun aStrayCrBeforeTheRefusalNeverOpens() {
        val wire = Wire(mapOf("S6\r" to listOf(ok), "L\r" to listOf(bel), "M1\r" to listOf(listOf("\r", "\u0007"))))
        assertEquals(UsbCanState.NO_LISTEN_ONLY, open(wire))
        assertFalse("O\r" in wire.sent)
    }

    @Test
    fun aFramesTailOrARemoteRequestIsNoAnswer() {
        for (stray in listOf("00AB\r", "r2100\r", "z\r", "t2001FF\r")) {
            val wire = Wire(mapOf("S6\r" to listOf(ok), "L\r" to listOf(bel), "M1\r" to listOf(listOf(stray, "\u0007"))))
            assertEquals(stray, UsbCanState.NO_LISTEN_ONLY, open(wire))
            assertFalse(stray, "O\r" in wire.sent)
        }
    }

    @Test
    fun oneStrayCrCantAnswerBothSilentModes() {
        val wire = Wire(mapOf("S6\r" to listOf(ok), "L\r" to listOf(bel), "M1\r" to listOf(ok, bel)))
        assertEquals(UsbCanState.NO_LISTEN_ONLY, open(wire))
        assertFalse("O\r" in wire.sent)
    }

    @Test
    fun aBusThatNeverGoesQuietIsNotOpened() {
        val wire = Wire(mapOf("S6\r" to listOf(ok), "M1\r" to listOf(ok, ok)), streaming = true)
        assertEquals(UsbCanState.NOT_SLCAN, open(wire))
        assertFalse("O\r" in wire.sent)
        assertFalse("M1\r" in wire.sent)
    }

    @Test
    fun noAnswerToTheSpeedIsNoSlcan() {
        assertEquals(UsbCanState.NOT_SLCAN, open(Wire(emptyMap())))
    }
}

/** CAN readings in My readings, and what they show as in the car. */
class CanReadingsTest {
    private fun can(key: String, id: String, formula: String, feeds: ReadingFeed? = null) =
        MyReading(key, key, "", MyReadingKind.CAN, formula, id, feeds = feeds)

    @Test
    fun idsAreThreeOrEightHexDigits() {
        assertEquals(0x408, can("tank", "408", "A").canId)
        assertFalse(can("tank", "408", "A").canExtended)
        assertEquals(0x18DAF110, can("x", "18DAF110", "A").canId)
        assertTrue(can("x", "18DAF110", "A").canExtended)
        assertNull(can("x", "800", "A").canId)
        assertNull(can("x", "4080", "A").canId)
        assertNull(can("x", "3FFFFFFF", "A").canId)
    }

    @Test
    fun aCanReadingIsCheckedLikeARequest() {
        assertNull(MyReadingRules.problem(can("tank", "408", "A*100/80"), emptyList()))
        assertEquals(MyReadingProblem.BAD_CAN_ID, MyReadingRules.problem(can("tank", "", "A"), emptyList()))
        assertEquals(MyReadingProblem.BAD_CAN_ID, MyReadingRules.problem(can("tank", "1234", "A"), emptyList()))
        // Bytes mean nothing in a worked-out reading, still.
        val formula = MyReading("x", "x", "", MyReadingKind.FORMULA, "A + 1")
        assertEquals(MyReadingProblem.NO_BYTES, MyReadingRules.problem(formula, emptyList()))
    }

    @Test
    fun twoReadingsCantFeedOneElement() {
        val first = can("brake", "200", "bit(A, 1)", ReadingFeed.HANDBRAKE)
        val second = can("brake2", "201", "A", ReadingFeed.HANDBRAKE)
        assertEquals(MyReadingProblem.FEED_TAKEN, MyReadingRules.problem(second, listOf(first)))
        assertNull(MyReadingRules.problem(second.copy(feeds = null), listOf(first)))
    }

    @Test
    fun aFrameIsReadThroughTheFormula() {
        val pedal = can("pedal", "210", "C * 100 / 250")
        assertEquals(50.0, MyReadingRules.read(pedal, CanFrame(0x210, false, listOf(0, 0, 125))).value!!, 1e-9)
        val brake = can("brake", "200", "bit(A, 1)")
        assertEquals(1.0, MyReadingRules.read(brake, CanFrame(0x200, false, listOf(0x02))).value!!, 0.0)
        assertEquals(0.0, MyReadingRules.read(brake, CanFrame(0x200, false, listOf(0x00))).value!!, 0.0)
        // A byte the frame doesn't have: no value.
        assertNull(MyReadingRules.read(pedal, CanFrame(0x210, false, listOf(0))).value)
    }

    @Test
    fun canReadingsTakeTheirFramesValueAndKeepTheirFeedThroughJson() {
        val r = can("tank", "408", "A", ReadingFeed.FUEL_LEVEL)
        assertEquals(r, MyReading.fromJson(r.toJson()))
        val values = MyReadingRules.values(listOf(r), emptyMap(), mapOf("tank" to 40.0), emptyMap())
        assertEquals(40.0, values["tank"]!!, 0.0)
        assertEquals(mapOf(ReadingFeed.FUEL_LEVEL to 40.0), MyReadingRules.feeds(listOf(r), values))
    }

    @Test
    fun feedsAddUpToTheCarsKeys() {
        val v = ReadingFeedRules.values(
            mapOf(
                ReadingFeed.FUEL_LEVEL to 62.5,
                ReadingFeed.HANDBRAKE to 2.0,
                ReadingFeed.DOOR_FRONT_LEFT to 1.0,
                ReadingFeed.DOOR_FRONT_RIGHT to 0.0,
                ReadingFeed.INDICATOR_RIGHT to 1.0
            )
        )
        assertEquals(62.5, v[K.FUEL_LEVEL])
        assertEquals(true, v[K.HANDBRAKE])
        assertEquals(McuReader.DoorState(frontLeft = true), v[K.DOORS])
        assertEquals(Indicators(left = false, right = true), v[K.INDICATORS])
        assertFalse(K.REVERSE in v)
    }
}

/** The fed values on the bus: the driver's, so they win over the car's built-in ones. */
class ReadingFeedPublisherTest {
    private var t = 0L
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
    private val bus = VehicleBus({ t }, scope)
    private val car = bus.register(Source("unit.bus", SourceKind.CANBOX, "Unit bus"))
    private val feeds = ReadingFeedPublisher(bus.register(Source("mine", SourceKind.LEARNED, "My readings"))) { it + 2 }

    @After
    fun stop() = scope.cancel()

    @Test
    fun fedValuesOutrankTheCarsAndLeaveWhenTheReadingDoes() {
        car.put(K.HANDBRAKE, false)
        feeds.set(ReadingFeed.HANDBRAKE, 2.0)
        assertEquals(true, bus.now(K.HANDBRAKE))
        feeds.setAll(emptyMap())
        assertEquals(false, bus.now(K.HANDBRAKE))
    }

    @Test
    fun theSpeedIsCorrectedAsEveryCarSpeedIs() {
        feeds.set(ReadingFeed.SPEED, 50.0)
        assertEquals(52.0, bus.now(K.VEHICLE_SPEED)!!, 0.0)
    }

    @Test
    fun oneDoorHeardKeepsTheOthersItKnows() {
        feeds.setAll(mapOf(ReadingFeed.DOOR_FRONT_LEFT to 0.0, ReadingFeed.DOOR_FRONT_RIGHT to 1.0))
        feeds.set(ReadingFeed.DOOR_FRONT_LEFT, 1.0)
        assertEquals(McuReader.DoorState(frontLeft = true, frontRight = true), bus.now(K.DOORS))
        feeds.clear()
        assertNull(bus.now(K.DOORS))
    }
}
