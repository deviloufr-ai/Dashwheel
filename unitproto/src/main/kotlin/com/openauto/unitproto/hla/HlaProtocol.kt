package com.openauto.unitproto.hla

/*
 * The Audi HLA units (model "audi_hla1920x720", MT8788, Android 9; on the Q7 4L,
 * confirmed 2026-12-09) and their CAN box decoder, the A611. The unit's MCU talks
 * on /dev/ttyS0 at 115200 and sends the decoder's packets there unasked:
 *
 *   MCU frame:  AA 55 | len | 01 | kind | data.. | sum
 *     len = bytes from the 01 to the end of the data; sum = low byte of the sum
 *     from len to the end of the data. Kind 0x50 carries decoder packets (one or
 *     two, padded with FF); 0x00 is a heartbeat, 0x11 the MCU's version text.
 *   Decoder packet:  2E | type | n | data (n bytes) | chk
 *     chk = low byte of the sum from type to the end of the data, XOR 0xFF.
 *
 * The stock launcher (AudiLauncher) holds the port while it runs, and then logs
 * every packet as "canbox:ProtocolAnalyzer recv:<hex>"; two readers on one tty
 * would split its bytes, so the port is read only while it doesn't run.
 */
object HlaProtocol {
    /** The board's model property; any HLA screen size. */
    const val MODEL_PREFIX = "audi_hla"
    /** The stock launcher, which reads the port itself while it runs. */
    const val LAUNCHER_PACKAGE = "com.touchus.aodilauncher"
    const val PORT = "/dev/ttyS0"

    const val KIND_CANBOX = 0x50
    const val HEAD = 0x2E

    const val TYPE_KEY = 0x02
    const val TYPE_CLIMATE = 0x03
    const val TYPE_DOORS = 0x08
    const val TYPE_LIGHTS = 0x7D

    /** In AudiLauncher's log, the hex of a packet follows this. */
    const val LOG_MARK = "canbox:ProtocolAnalyzer recv:"
    /** AudiLauncher's log line when the ignition comes on. */
    const val LOG_ACC_ON = "isAccOnOrOnff = true"

    /** One decoder packet: its [type] and its [data] bytes (0..255). */
    class Packet(val type: Int, val data: IntArray) {
        val hex: String get() = data.joinToString("") { "%02x".format(it) }
    }

    /** Doors, tailgate and bonnet, true for open. */
    data class Doors(
        val frontLeft: Boolean,
        val frontRight: Boolean,
        val rearLeft: Boolean,
        val rearRight: Boolean,
        val tailgate: Boolean,
        val bonnet: Boolean
    )

    /**
     * The first data byte of a [TYPE_DOORS] packet (Q7 4L, left-hand drive): 0x80 front right,
     * 0x40 front left, 0x20 rear right, 0x10 rear left, 0x08 tailgate, 0x04 bonnet.
     */
    fun doors(p: Packet): Doors? {
        if (p.type != TYPE_DOORS || p.data.isEmpty()) return null
        val b = p.data[0]
        return Doors(
            frontLeft = b and 0x40 != 0, frontRight = b and 0x80 != 0,
            rearLeft = b and 0x10 != 0, rearRight = b and 0x20 != 0,
            tailgate = b and 0x08 != 0, bonnet = b and 0x04 != 0
        )
    }

    /** [TYPE_LIGHTS]: the third data byte, bit 0x40 the headlights. */
    fun headlights(p: Packet): Boolean? =
        if (p.type == TYPE_LIGHTS && p.data.size >= 3) p.data[2] and 0x40 != 0 else null

    /** A wheel key: its code, and its state (1 down, 0 up, 2 still held). */
    data class Key(val code: Int, val state: Int)

    fun key(p: Packet): Key? =
        if (p.type == TYPE_KEY && p.data.size >= 2 && p.data[0] != 0) Key(p.data[0], p.data[1]) else null

    /** The packet in [hex] ("2e0801..."), or null when it is none or its checksum is wrong. */
    fun packet(hex: String): Packet? {
        if (hex.length < 8 || hex.length % 2 != 0) return null
        val b = IntArray(hex.length / 2)
        for (i in b.indices) {
            val hi = Character.digit(hex[2 * i], 16)
            val lo = Character.digit(hex[2 * i + 1], 16)
            if (hi < 0 || lo < 0) return null
            b[i] = hi shl 4 or lo
        }
        return packet(b, 0, b.size)
    }

    /** The packet at [from] in [b], exactly [n] bytes long, or null. */
    private fun packet(b: IntArray, from: Int, n: Int): Packet? {
        if (n < 4 || b[from] != HEAD || b[from + 2] != n - 4) return null
        var sum = 0
        for (i in from + 1 until from + n - 1) sum += b[i]
        if ((sum and 0xFF) xor 0xFF != b[from + n - 1]) return null
        return Packet(b[from + 1], b.copyOfRange(from + 3, from + n - 1))
    }

    /** The packet logged on an AudiLauncher [line], or null. */
    fun fromLog(line: String): Packet? {
        val at = line.indexOf(LOG_MARK)
        if (at < 0) return null
        val start = at + LOG_MARK.length
        var end = start
        while (end < line.length && Character.digit(line[end], 16) >= 0) end++
        return packet(line.substring(start, end))
    }

    /**
     * The port's bytes, as they come, to decoder packets. Keeps what is not complete yet for the next
     * [feed]; a false frame start (an AA 55 inside data) is skipped by its checksum.
     */
    class Stream {
        private var buf = IntArray(1024)
        private var size = 0
        var frames = 0L
            private set
        var badFrames = 0L
            private set

        fun feed(data: ByteArray, off: Int = 0, n: Int = data.size): List<Packet> {
            if (size + n > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, size + n))
            for (k in 0 until n) buf[size + k] = data[off + k].toInt() and 0xFF
            size += n
            val out = ArrayList<Packet>()
            var i = 0
            while (true) {
                while (i + 1 < size && !(buf[i] == 0xAA && buf[i + 1] == 0x55)) i++
                if (i + 3 > size) break
                val len = buf[i + 2]
                if (len < 2 || len > MAX_LEN) { i += 2; continue }
                val total = len + 4
                if (i + total > size) break
                var sum = 0
                for (k in i + 2 until i + total - 1) sum += buf[k]
                if (sum and 0xFF != buf[i + total - 1]) { badFrames++; i += 2; continue }
                frames++
                if (buf[i + 3] == 0x01 && buf[i + 4] == KIND_CANBOX) packets(i + 5, i + total - 1, out)
                i += total
            }
            // A lone AA at the end may start the next frame.
            if (i >= size && size > 0 && buf[size - 1] == 0xAA) i = size - 1
            buf.copyInto(buf, 0, i, size)
            size -= i
            return out
        }

        /** The packets in a frame's data [from, to), each checked by its own sum; padding is skipped. */
        private fun packets(from: Int, to: Int, out: MutableList<Packet>) {
            var k = from
            while (k + 3 < to) {
                if (buf[k] == HEAD) {
                    val n = buf[k + 2] + 4
                    if (k + n <= to) {
                        val p = packet(buf, k, n)
                        if (p != null) { out += p; k += n; continue }
                    }
                }
                k++
            }
        }

        private companion object {
            const val MAX_LEN = 250
        }
    }
}
